package app.cerbere

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.cerbere.car.CarMediaService
import app.cerbere.service.GuardService
import app.cerbere.service.TriggerNotifications
import app.cerbere.widget.AlarmWidget

/**
 * Guest mode: the app is only the cameras' live view (someone who runs the alarm from Somfy's own app). No Somfy
 * account, hence no background service and no notification, and no widget nor car tiles to pick.
 * This only hides things: what a guest may do is enforced by the bridge, from the login typed in the settings.
 */
class GuestMode(private val app: CerbereApp) {
    private val prefs = app.getSharedPreferences("guest", Context.MODE_PRIVATE)

    var on by mutableStateOf(prefs.getBoolean(KEY, false))
        private set

    /** Turning it on also signs out of Somfy: the saved login must not stay on a guest's phone. */
    fun set(enabled: Boolean) {
        if (enabled == on) return
        prefs.edit().putBoolean(KEY, enabled).apply()
        on = enabled
        if (enabled) {
            GuardService.stop(app)
            if (app.alarm.state.value.loggedIn) app.alarm.logout()
            TriggerNotifications.cancel(app)
        }
        val state = if (enabled) PackageManager.COMPONENT_ENABLED_STATE_DISABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        listOf(AlarmWidget::class.java, CarMediaService::class.java).forEach {
            app.packageManager.setComponentEnabledSetting(ComponentName(app, it), state, PackageManager.DONT_KILL_APP)
        }
    }

    private companion object {
        const val KEY = "on"
    }
}
