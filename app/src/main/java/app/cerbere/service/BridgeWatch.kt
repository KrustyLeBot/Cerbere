package app.cerbere.service

import android.util.Log
import app.cerbere.CerbereApp
import app.cerbere.camera.BridgeNotification
import app.cerbere.camera.GuardLevel
import app.cerbere.camera.GuardState
import app.cerbere.camera.GuardStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * The guard service's second connection: the bridge's event websocket. Through it the bridge sends the
 * notifications (detections filtered by each camera's profile, health alerts), and the app tells the bridge
 * the alarm level, which is what makes the bridge switch the cameras. On each connection:
 * - the level is sent again, and the saved profiles too when the bridge restarted without any;
 * - the notifications missed while disconnected are fetched, and shown if still recent.
 * Runs only while the bridge is configured; reconnects with a backoff of 5 s to a minute.
 */
class BridgeWatch(private val app: CerbereApp, private val scope: CoroutineScope) {
    private val store = GuardStore(app)
    private var socket: WebSocket? = null
    private var reconnectJob: Job? = null
    private var attempts = 0
    private var started = false

    fun start() {
        if (started) return
        started = true
        scope.launch { connect() }
        // Every change of the alarm goes to the bridge, which switches the cameras.
        scope.launch {
            app.alarm.state.map { it.level }.distinctUntilChanged().collect { level ->
                if (level != null && socket != null) sendLevel(GuardLevel.of(level))
            }
        }
    }

    fun stop() {
        started = false
        reconnectJob?.cancel()
        socket?.close(1000, null)
        socket = null
    }

    /** Back online, or the settings changed: reconnect now rather than after the backoff. */
    fun kick() {
        if (!started || socket != null) return
        attempts = 0
        reconnectJob?.cancel()
        scope.launch { connect() }
    }

    private fun connect() {
        if (!started || socket != null) return
        if (!app.bridgeConfig.load().isConfigured) return // nothing to watch; kick() when the settings change
        val request = runCatching { app.bridge.eventsRequest() }.getOrNull() ?: return
        socket = app.bridge.client.newBuilder().pingInterval(25, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).build()
            .newWebSocket(request, Listener())
    }

    private fun scheduleReconnect() {
        if (!started || reconnectJob?.isActive == true) return
        val wait = (5_000L shl attempts.coerceAtMost(4)).coerceAtMost(60_000L)
        attempts++
        reconnectJob = scope.launch {
            delay(wait)
            connect()
        }
    }

    private fun dropped(ws: WebSocket) {
        if (socket !== ws) return
        socket = null
        scheduleReconnect()
    }

    private suspend fun sendLevel(level: GuardLevel) {
        try {
            store.remember(app.bridge.updateGuard(JSONObject().put("level", level.raw)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "bridge: level not sent (${e.message})")
        }
    }

    /** Right after connecting: level (+ profiles if the bridge lost them), then what was missed. */
    private suspend fun sync(hello: JSONObject) {
        try {
            val body = JSONObject()
            app.alarm.state.value.level?.let { body.put("level", GuardLevel.of(it).raw) }
            val current = app.bridge.guard()
            val saved = store.profiles
            if (current.profilesAt == null && saved != null && saved.length() > 0) body.put("profiles", saved)
            val state = if (body.length() > 0) app.bridge.updateGuard(body) else current
            store.remember(state)
            guardState.value = state
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "bridge: sync failed (${e.message})")
        }
        val last = store.lastSeq
        if (last == 0L) {
            // first connection ever: start from now, nothing old to replay
            store.lastSeq = hello.optLong("lastNotification")
            return
        }
        runCatching { app.bridge.notificationsAfter(last) }.getOrNull()?.forEach { n ->
            if (Duration.between(n.time, Instant.now()) < MISSED_MAX) deliver(n) else store.lastSeq = maxOf(store.lastSeq, n.seq)
        }
    }

    private suspend fun deliver(n: BridgeNotification) {
        if (n.seq <= store.lastSeq) return
        store.lastSeq = n.seq
        val photo = n.photo?.let { withTimeoutOrNull(10_000) { app.bridge.image(it) } }
        CameraNotifications.show(app, n, photo)
    }

    private inner class Listener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            scope.launch { attempts = 0 }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val o = runCatching { JSONObject(text) }.getOrNull() ?: return
            scope.launch {
                when (o.optString("type")) {
                    "hello" -> sync(o)
                    "notification" -> o.optJSONObject("notification")?.let { deliver(BridgeNotification.parse(it)) }
                    "guard" -> o.optJSONObject("guard")?.let { GuardState.parse(it) }?.let { store.remember(it); guardState.value = it }
                }
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            scope.launch { dropped(webSocket) }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            Log.w(TAG, "bridge event stream failed: ${t.javaClass.simpleName}${response?.code?.let { " HTTP $it" } ?: ""}")
            scope.launch { dropped(webSocket) }
        }
    }

    companion object {
        private const val TAG = "Cerbere"
        /** Older missed notifications are not worth a sound: only their seq is recorded. */
        private val MISSED_MAX: Duration = Duration.ofMinutes(15)

        /** The last state the bridge sent, for the settings screen. */
        val guardState = MutableStateFlow<GuardState?>(null)
        val state: StateFlow<GuardState?> get() = guardState
    }
}
