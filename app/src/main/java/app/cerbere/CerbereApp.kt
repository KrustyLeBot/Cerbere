package app.cerbere

import android.app.Application
import app.cerbere.camera.BridgeApi
import app.cerbere.camera.BridgeConfigStore
import app.cerbere.car.ActionId
import app.cerbere.car.WebhookClient
import app.cerbere.car.WebhookStore
import app.cerbere.security.Vault
import app.cerbere.service.GuardService
import app.cerbere.service.Notifications
import app.cerbere.somfy.AlarmRepository
import app.cerbere.somfy.Level
import app.cerbere.somfy.SomfyApi
import app.cerbere.suite.SuiteUpdater
import app.cerbere.widget.AlarmWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class CerbereApp : Application() {
    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }
    val api by lazy { SomfyApi(http, Vault(this)) }
    val bridgeConfig by lazy { BridgeConfigStore(Vault(this, "bridge")) }
    val bridge by lazy { BridgeApi(http) { bridgeConfig.load() } }
    val alarm by lazy {
        AlarmRepository(this, api, onSwitched = ::fireNightWebhook) { state ->
            AlarmWidget.update(this, state)
            Notifications.show(this, state)
        }
    }
    val guest by lazy { GuestMode(this) }
    val updater by lazy { SuiteUpdater(this, "KrustyLeBot/Cerbere", "$packageName.fileprovider") }

    /** For work that outlives a screen: widget taps, notification actions, the reminder. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private fun fireNightWebhook(from: Level?, to: Level) {
        val id = ActionId.forChange(from, to) ?: return
        val store = WebhookStore(this)
        val config = store.load(id)
        if (config.isConfigured) WebhookClient.fire(config) { store.setLastResult(id, it.message) }
    }

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
        if (alarm.state.value.loggedIn) GuardService.start(this)
    }
}
