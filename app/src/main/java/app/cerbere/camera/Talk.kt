package app.cerbere.camera

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import java.util.concurrent.TimeUnit

/**
 * Two-way talk: the phone's microphone to the camera's speaker, through the bridge's WebSocket
 * `/api/cameras/{id}/talk` (same Cloudflare headers and Basic login as everything else). Protocol: one text message
 * {"sampleRate": 16000}, then binary raw PCM, 16-bit signed little-endian, mono, ~40 ms per message, until closed.
 * The bridge closes with 4000-4002 and a reason ("talk busy", "talk unsupported", "camera offline").
 * [onState] is called on the main thread: true = talking, false = stopped, with an error text if it failed.
 */
class TalkSession(private val api: BridgeApi, private val cameraId: String, private val onState: (Boolean, String?) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    private var socket: WebSocket? = null
    private var recorder: AudioRecord? = null

    @SuppressLint("MissingPermission") // The caller checks RECORD_AUDIO first.
    fun start() {
        if (running) return
        running = true
        val client = api.client.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).pingInterval(15, TimeUnit.SECONDS).build()
        val request = Request.Builder().url(api.resolve("/api/cameras/${java.net.URLEncoder.encode(cameraId, "UTF-8")}/talk")).build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("{\"sampleRate\":$RATE}")
                main.post { onState(true, null) }
                Thread({ pump(webSocket) }, "cerbere-talk").start()
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                finish(if (code in 4000..4099) talkError(reason) else null)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                finish(
                    when (response?.code) {
                        null -> "Micro : connexion au bridge perdue (${t.javaClass.simpleName})"
                        else -> "Micro : " + api.errorFor(response.code, "")
                    },
                )
            }
        })
    }

    fun stop() {
        if (!running) return
        socket?.close(1000, null)
        finish(null)
    }

    private fun finish(error: String?) {
        val wasRunning = running
        running = false
        if (wasRunning || error != null) main.post { onState(false, error) }
    }

    @SuppressLint("MissingPermission")
    private fun pump(ws: WebSocket) {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        // VOICE_COMMUNICATION turns on the phone's echo canceller: the live sound coming out of the speaker isn't sent back.
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, CHUNK * 4))
        } catch (e: Exception) {
            ws.close(1000, null); finish("Micro indisponible (${e.javaClass.simpleName})"); return
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release(); ws.close(1000, null); finish("Micro indisponible"); return
        }
        recorder = rec
        val buf = ByteArray(CHUNK)
        try {
            rec.startRecording()
            while (running) {
                val n = rec.read(buf, 0, buf.size)
                if (n > 0) ws.send(buf.toByteString(0, n))
            }
        } finally {
            runCatching { rec.stop() }
            rec.release()
            recorder = null
        }
    }

    private fun talkError(reason: String) = when {
        "busy" in reason -> "Micro : quelqu'un parle déjà à cette caméra"
        "unsupported" in reason -> "Micro : cette caméra n'a pas de haut-parleur"
        "offline" in reason -> "Micro : caméra injoignable"
        else -> "Micro : ${reason.ifBlank { "arrêté par le bridge" }}"
    }

    private companion object {
        const val RATE = 16_000
        const val CHUNK = RATE * 2 * 40 / 1000 // 40 ms of 16-bit mono
    }
}
