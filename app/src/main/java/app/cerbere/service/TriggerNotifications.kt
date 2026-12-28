package app.cerbere.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import androidx.core.app.NotificationCompat
import app.cerbere.MainActivity
import app.cerbere.R
import app.cerbere.somfy.Level
import app.cerbere.somfy.Trigger
import app.cerbere.somfy.TriggerKind
import java.text.DateFormat
import java.util.Date

/**
 * The alarm went off: what (intrusion, smoke, SOS), which sensor, when. Uses the phone's alarm sound and
 * volume, so it is heard with the ringer off. One notification per kind, updated in place without a
 * sound when the sensor's name arrives and when the alert ends.
 */
object TriggerNotifications {
    private const val CHANNEL = "alarm_triggered"
    private const val TAG = "trigger"
    private const val TEST_ID = 100
    const val EXTRA_ALARM = "app.cerbere.alarm"

    fun createChannel(nm: NotificationManager) {
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Alarme déclenchée", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Intrusion, fumée ou SOS, avec le capteur concerné. Sonne au volume des alarmes."
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                )
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 600, 300, 600, 300, 600)
                lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
            }
        )
    }

    /** [alert]: a new event, which must ring; false for an update of the one shown. */
    fun show(context: Context, trigger: Trigger, level: Level?, alert: Boolean) =
        post(context, trigger.kind.ordinal, trigger, level, alert, trigger.kind.label)

    fun test(context: Context) = post(
        context, TEST_ID, Trigger(TriggerKind.INTRUSION, source = "Salon (détecteur de mouvement)", startedAt = System.currentTimeMillis()),
        level = null, alert = true, title = "Test : ${TriggerKind.INTRUSION.label.lowercase()}",
    )

    fun cancel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        TriggerKind.entries.forEach { nm.cancel(TAG, it.ordinal) }
    }

    fun time(at: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(at))

    private fun post(context: Context, id: Int, trigger: Trigger, level: Level?, alert: Boolean, title: String) {
        val open = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra(EXTRA_ALARM, true)
        val tap = PendingIntent.getActivity(context, 1000 + id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val text = listOfNotNull(
            trigger.source.ifBlank { null },
            "à ${time(trigger.startedAt)}",
            trigger.endedAt?.let { "terminé à ${time(it)}" },
        ).joinToString(" · ").replaceFirstChar { it.uppercase() }
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_cerbere)
            .setColor(context.getColor(R.color.accent))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setWhen(trigger.startedAt)
            .setShowWhen(true)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(!alert)
            .setAutoCancel(true)
            .setContentIntent(tap)
        val stoppable = trigger.kind == TriggerKind.INTRUSION || trigger.kind == TriggerKind.SOS
        if (trigger.active && stoppable && level != null && level != Level.DISARMED) {
            builder.addAction(0, "Désactiver", ActionReceiver.intent(context, Level.DISARMED))
        }
        runCatching { context.getSystemService(NotificationManager::class.java).notify(TAG, id, builder.build()) }
    }
}
