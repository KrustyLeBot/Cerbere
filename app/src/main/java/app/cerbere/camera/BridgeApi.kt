package app.cerbere.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit

data class Camera(
    val id: String, val name: String, val online: Boolean?, val asleep: Boolean?, val battery: Int?, val charging: Boolean?,
    val snapshot: String?,
)

/** One detection: the photo arrives first, the MP4 ([video]) a few seconds later (null until then). */
data class Clip(val id: String, val time: Instant, val photo: String?, val video: String?, val videoSize: Long)

/** Live view: fragmented MP4 streamed by the bridge, [stream] "main" (full quality) or "sub" (fallback). */
data class LiveStream(val path: String, val stream: String)

class BridgeException(message: String) : IOException(message)

/**
 * Client of reolink-bridge. Every request carries the two Cloudflare Access service-token headers and
 * the bridge's HTTP Basic login. The same [client] feeds ExoPlayer, so videos and the live view authenticate identically.
 */
class BridgeApi(base: OkHttpClient, private val config: () -> BridgeConfig) {
    val client: OkHttpClient = base.newBuilder()
        .readTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val c = config()
            chain.proceed(
                chain.request().newBuilder()
                    .header("CF-Access-Client-Id", c.cfClientId)
                    .header("CF-Access-Client-Secret", c.cfClientSecret)
                    .header("Authorization", Credentials.basic(c.user, c.password, Charsets.UTF_8))
                    .build(),
            )
        }
        .build()

    /** A bridge-relative path ("/api/…") or an absolute URL, resolved against the configured root. */
    fun resolve(path: String): String = if (path.startsWith("http")) path else config().root + (if (path.startsWith("/")) path else "/$path")

    suspend fun cameras(): List<Camera> {
        val arr = JSONObject(getText("/api/cameras")).getJSONArray("cameras")
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Camera(
                id = o.getString("id"), name = o.optString("name").ifBlank { o.getString("id") },
                online = o.boolOrNull("online"), asleep = o.boolOrNull("asleep"),
                battery = if (o.isNull("battery")) null else o.optInt("battery"), charging = o.boolOrNull("charging"),
                snapshot = o.stringOrNull("snapshot"),
            )
        }
    }

    /** Newest first. Next page: pass the oldest [Clip.time] as [before]. */
    suspend fun clips(cameraId: String, limit: Int = 50, before: Instant? = null): List<Clip> {
        val query = "limit=$limit" + (before?.let { "&before=${it.toEpochMilli()}" } ?: "")
        val arr = JSONObject(getText("/api/cameras/${enc(cameraId)}/events?$query")).getJSONArray("events")
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Clip(
                id = o.getString("id"), time = Instant.ofEpochMilli(o.getLong("time")),
                photo = o.stringOrNull("photo"), video = o.stringOrNull("video"), videoSize = o.optLong("videoSize"),
            )
        }
    }

    /** No round trip: the player opens this URL directly, the bridge wakes the camera and streams as soon as it answers. */
    fun live(cameraId: String, stream: String = "main") = LiveStream("/api/cameras/${enc(cameraId)}/live.mp4?stream=$stream", stream)

    fun errorFor(code: Int, body: String = "") = errorMessage(code, body)

    suspend fun image(path: String): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            client.newCall(Request.Builder().url(resolve(path)).build()).execute().use { r ->
                if (!r.isSuccessful) null else r.body?.byteStream()?.let { BitmapFactory.decodeStream(it) }
            }
        }.getOrNull()
    }

    private suspend fun getText(path: String): String = withContext(Dispatchers.IO) {
        if (!config().isConfigured) throw BridgeException("Réglages du bridge incomplets")
        val request = Request.Builder().url(resolve(path)).build()
        try {
            client.newCall(request).execute().use { r ->
                val body = r.body?.string().orEmpty()
                if (!r.isSuccessful) throw BridgeException(errorMessage(r.code, body))
                body
            }
        } catch (e: BridgeException) {
            throw e
        } catch (e: IOException) {
            throw BridgeException("Bridge injoignable (${e.javaClass.simpleName})")
        }
    }

    private fun errorMessage(code: Int, body: String): String {
        val detail = runCatching { JSONObject(body).optString("error") }.getOrNull().orEmpty()
        return when {
            detail.isNotBlank() -> detail
            code == 401 -> "Identifiant ou mot de passe du bridge refusé"
            code == 403 -> "Refusé par Cloudflare : vérifie les deux en-têtes du service token"
            code == 404 -> "Introuvable sur le bridge"
            code == 502 -> "Le composant live du bridge ne répond pas"
            code == 503 -> "La caméra ne s'est pas réveillée"
            else -> "Erreur du bridge (HTTP $code)"
        }
    }

    private fun JSONObject.boolOrNull(k: String) = if (!has(k) || isNull(k)) null else optBoolean(k)
    private fun JSONObject.stringOrNull(k: String) = if (!has(k) || isNull(k)) null else optString(k).ifBlank { null }

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
}
