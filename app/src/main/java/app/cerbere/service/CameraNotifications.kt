package app.cerbere.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.core.app.NotificationCompat
import app.cerbere.MainActivity
import app.cerbere.R
import app.cerbere.camera.BridgeNotification

/**
 * What the bridge notifies: detections (with the photo; a tap opens the clip) on a loud channel, and the
 * cameras' health (no answer, low battery) on a normal one. The user can tune each in Android's settings.
 */
object CameraNotifications {
    const val CH_MOTION = "camera_motion"
    const val CH_HEALTH = "camera_health"
    const val EXTRA_CAMERA = "app.cerbere.camera"
    const val EXTRA_EVENT = "app.cerbere.event"

    fun createChannels(nm: NotificationManager) {
        nm.createNotificationChannel(
            NotificationChannel(CH_MOTION, "Détections des caméras", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Un mouvement filmé par une caméra, avec la photo. Selon le profil de chaque caméra et l'état de l'alarme."
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_HEALTH, "État des caméras", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Une caméra qui ne répond plus, ou dont la batterie est faible."
            }
        )
    }

    fun show(context: Context, n: BridgeNotification, photo: Bitmap?) {
        val detection = n.kind == "motion" || n.kind == "test"
        val open = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(EXTRA_CAMERA, n.camera)
            .apply { if (detection && n.eventId != null) putExtra(EXTRA_EVENT, n.eventId) }
        val id = (n.seq % Int.MAX_VALUE).toInt()
        val tap = PendingIntent.getActivity(context, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val builder = NotificationCompat.Builder(context, if (detection) CH_MOTION else CH_HEALTH)
            .setSmallIcon(R.drawable.ic_stat_cerbere)
            .setColor(context.getColor(R.color.accent))
            .setContentTitle(n.title)
            .setContentText(n.text)
            .setWhen(n.time.toEpochMilli())
            .setShowWhen(true)
            .setAutoCancel(true)
            .setContentIntent(tap)
            .setCategory(if (detection) NotificationCompat.CATEGORY_EVENT else NotificationCompat.CATEGORY_STATUS)
            .setPriority(if (detection) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
        if (photo != null) {
            builder.setLargeIcon(photo)
                .setStyle(NotificationCompat.BigPictureStyle().bigPicture(photo).bigLargeIcon(null as Bitmap?).setSummaryText(n.text))
        } else {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(n.text))
        }
        runCatching { context.getSystemService(NotificationManager::class.java).notify(TAG, id, builder.build()) }
    }

    private const val TAG = "camera"
}
