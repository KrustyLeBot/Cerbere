package app.cerbere.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import java.time.Instant
import java.util.concurrent.TimeUnit

data class Camera(
    val id: String, val name: String, val online: Boolean?, val asleep: Boolean?, val battery: Int?, val charging: Boolean?,
    val snapshot: String?,
    /** Motion detection switch as last read on the camera (null: camera without PIR or never read). */
    val pir: Pir? = null,
)

data class Pir(val enabled: Boolean, val readAt: Instant?)

/** One detection: the photo arrives first, the MP4 ([video]) a few seconds later (null until then). */
data class Clip(val id: String, val time: Instant, val photo: String?, val video: String?, val videoSize: Long)

/** Live view: fragmented MP4 streamed by the bridge, always [stream] "main" (full quality). */
data class LiveStream(val path: String, val stream: String)

/** The default position: the camera goes back to it by itself after [timeout] s when [enabled]. Not [valid]: never set. */
data class Guard(val enabled: Boolean, val timeout: Int, val valid: Boolean)

/** Auto-tracking; not [supported] when the camera (or neolink, for a battery one) does not offer the switch. */
data class Track(val supported: Boolean, val on: Boolean)

/** What a camera can do, read once it is awake (during a live view). [online] false = asleep, ask again. */
data class Controls(
    val online: Boolean, val ptz: Boolean, val light: Boolean?, val lightSupported: Boolean, val talk: Boolean,
    val guard: Guard?,
)

/**
 * A notification from the bridge. [kind]: motion, test (with [event]: the photo, and the clip once it arrived),
 * unreachable, reachable, battery.
 */
data class BridgeNotification(
    val seq: Long, val time: Instant, val kind: String, val camera: String, val title: String, val text: String,
    val eventId: String?, val photo: String?, val video: String?,
) {
    companion object {
        fun parse(o: JSONObject): BridgeNotification {
            val e = o.optJSONObject("event")
            fun JSONObject.str(k: String) = if (!has(k) || isNull(k)) null else optString(k).ifBlank { null }
            return BridgeNotification(
                seq = o.getLong("seq"), time = Instant.ofEpochMilli(o.optLong("time")), kind = o.optString("kind"),
                camera = o.optString("camera"), title = o.optString("title"), text = o.optString("text"),
                eventId = e?.str("id"), photo = e?.str("photo"), video = e?.str("video"),
            )
        }
    }
}

/** [code]: the HTTP status when the bridge answered with an error, else 0. */
class BridgeException(message: String, val code: Int = 0) : IOException(message)

/**
 * Client of reolink-bridge. Every request carries the two Cloudflare Access service-token headers and
 * the bridge's HTTP Basic login. The same [client] feeds ExoPlayer, so videos and the live view authenticate identically.
 */
class BridgeApi(base: OkHttpClient, private val config: () -> BridgeConfig) {
    val client: OkHttpClient = base.newBuilder()
        .readTimeout(30, TimeUnit.SECONDS)
        // A redirect here means Cloudflare Access sending us to its login page: report it instead of following it.
        .followRedirects(false)
        .followSslRedirects(false)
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
                pir = o.optJSONObject("pir")?.let { parsePir(it) },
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

    /** Reads the motion detection switch on the camera itself (wakes it, up to ~25 s). Live view only. */
    suspend fun pir(cameraId: String): Pir = parsePir(JSONObject(getText("/api/cameras/${enc(cameraId)}/pir", slow = true)))

    /** Writes the switch; returns what the camera holds afterwards. */
    suspend fun setPir(cameraId: String, enabled: Boolean): Pir =
        parsePir(JSONObject(postJson("/api/cameras/${enc(cameraId)}/pir", JSONObject().put("enabled", enabled), slow = true)))

    private fun parsePir(o: JSONObject) = Pir(
        enabled = o.optBoolean("enabled"),
        readAt = if (o.has("readAt") && !o.isNull("readAt")) Instant.ofEpochMilli(o.getLong("readAt")) else null,
    )

    /** For calls that wake a camera: the bridge may take ~25 s before answering. */
    private val slowClient: OkHttpClient by lazy { client.newBuilder().readTimeout(45, TimeUnit.SECONDS).callTimeout(50, TimeUnit.SECONDS).build() }

    suspend fun controls(cameraId: String): Controls {
        val o = JSONObject(getText("/api/cameras/${enc(cameraId)}/controls", slow = true))
        val light = o.optJSONObject("light")
        val guard = o.optJSONObject("guard")
        return Controls(
            online = o.optBoolean("online", true), ptz = o.optBoolean("ptz"),
            light = light?.let { if (it.isNull("on")) null else it.optBoolean("on") }, lightSupported = light != null,
            talk = o.optBoolean("talk"),
            guard = guard?.let { Guard(it.optBoolean("enabled"), it.optInt("timeout", 60), it.optBoolean("valid", true)) },
        )
    }

    suspend fun track(cameraId: String): Track =
        JSONObject(getText("/api/cameras/${enc(cameraId)}/track", slow = true)).let { Track(it.optBoolean("supported"), it.optBoolean("on")) }

    /** The cameras' journal, newest first. Next page: pass the last [JournalEntry.id] as [before]. */
    suspend fun journal(limit: Int, before: Long? = null): List<JournalEntry> {
        val arr = JSONObject(getText("/api/journal?limit=$limit" + (before?.let { "&before=$it" } ?: ""))).getJSONArray("entries")
        return (0 until arr.length()).map { JournalEntry.parse(arr.getJSONObject(it)) }
    }

    /** POST /api/cameras/{id}/{action} with a JSON body: ptz, light, guard, track. */
    suspend fun command(cameraId: String, action: String, body: JSONObject) {
        postJson("/api/cameras/${enc(cameraId)}/$action", body, slow = true)
    }

    private suspend fun postJson(path: String, body: JSONObject, slow: Boolean = false): String = withContext(Dispatchers.IO) {
        config().missing?.let { throw BridgeException(it) }
        val request = Request.Builder().url(resolve(path))
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        try {
            (if (slow) slowClient else client).newCall(request).execute().use { r ->
                val text = r.body?.string().orEmpty()
                if (!r.isSuccessful) throw BridgeException(errorMessage(r.code, text), r.code)
                text
            }
        } catch (e: BridgeException) {
            throw e
        } catch (e: IOException) {
            throw BridgeException("Bridge injoignable (${e.javaClass.simpleName})")
        }
    }

    fun errorFor(code: Int, body: String = "") = errorMessage(code, body)

    // --- alarm profiles, health, notifications (the bridge's "guard") ---

    suspend fun guard(): GuardState = GuardState.parse(JSONObject(getText("/api/guard")))

    /** POST /api/guard: any of "level", "profiles" (all cameras), "set" (only those named). Returns the new state. */
    suspend fun updateGuard(body: JSONObject): GuardState = GuardState.parse(JSONObject(postJson("/api/guard", body)))

    suspend fun setProfile(cameraId: String, profile: Map<ProfileSwitch, Setting>): GuardState =
        updateGuard(JSONObject().put("set", JSONObject().put(cameraId, profileJson(profile))))

    /** The notifications sent after [seq] (the bridge keeps its last 100). */
    suspend fun notificationsAfter(seq: Long): List<BridgeNotification> {
        val arr = JSONObject(getText("/api/notifications?after=$seq")).getJSONArray("notifications")
        return (0 until arr.length()).map { BridgeNotification.parse(arr.getJSONObject(it)) }
    }

    /**
     * The bridge sends one notification as a test: [kind] "motion" (with the camera's latest clip, like a
     * detection), "battery" or "unreachable". Nothing else changes.
     */
    suspend fun testNotification(cameraId: String, kind: String) {
        postJson("/api/cameras/${enc(cameraId)}/test", JSONObject().put("kind", kind))
    }

    /** The event websocket, through the same client (Cloudflare headers + login on the handshake). */
    fun eventsRequest(): Request = Request.Builder().url(resolve("/api/events")).build()

    suspend fun image(path: String): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            client.newCall(Request.Builder().url(resolve(path)).build()).execute().use { r ->
                if (!r.isSuccessful) null else r.body?.byteStream()?.let { BitmapFactory.decodeStream(it) }
            }
        }.getOrNull()
    }

    /** The settings' "Tester la connexion": one full round trip (DNS, Cloudflare, bridge login, JSON), explained. */
    suspend fun test(guest: Boolean): String {
        val list = cameras()
        // Which rights this login has: a mix-up between the two is invisible otherwise. Null: a bridge from before guests.
        val role = try {
            JSONObject(getText("/api/me")).optString("role")
        } catch (e: BridgeException) {
            if (e.code == 404) null else throw e
        }
        val account = when {
            role == "guest" && !guest -> "\nAttention : c'est le compte invité, les clips et les réglages seront refusés."
            role == "guest" -> "\nCompte invité ✓"
            guest && role == "admin" -> "\nAttention : c'est un compte administrateur. Mets ici le compte invité du bridge."
            guest -> "\nAttention : le bridge est trop ancien pour limiter un invité, mets à jour son conteneur."
            else -> ""
        }
        return cameraCount(list) + account
    }

    private fun cameraCount(list: List<Camera>): String {
        return when (list.size) {
            0 -> "Connexion OK, mais aucune caméra sur le bridge"
            1 -> "Connexion OK : 1 caméra (${list[0].name})"
            else -> "Connexion OK : ${list.size} caméras"
        }
    }

    private suspend fun getText(path: String, slow: Boolean = false): String = withContext(Dispatchers.IO) {
        val c = config()
        c.missing?.let { throw BridgeException(it) }
        val url = resolve(path)
        val host = url.toHttpUrlOrNull()?.host ?: throw BridgeException("Adresse du bridge invalide")
        try {
            (if (slow) slowClient else client).newCall(Request.Builder().url(url).build()).execute().use { r ->
                val body = r.body?.string().orEmpty()
                if (r.isRedirect) {
                    val to = r.header("Location").orEmpty()
                    throw BridgeException(
                        if ("cloudflareaccess.com" in to || "/cdn-cgi/access" in to)
                            "Cloudflare Access refuse le service token : vérifie le Client-Id, le Client-Secret et la policy « Service Auth » de l'application Access"
                        else "Redirection inattendue (HTTP ${r.code}) vers ${to.take(80)}",
                    )
                }
                if (!r.isSuccessful) throw BridgeException(errorMessage(r.code, body), r.code)
                if (!body.trimStart().startsWith("{")) {
                    throw BridgeException("Réponse inattendue (pas du JSON) : l'adresse mène-t-elle bien au bridge ?")
                }
                body
            }
        } catch (e: BridgeException) {
            throw e
        } catch (e: UnknownHostException) {
            throw BridgeException("Nom introuvable : « $host ». Vérifie l'adresse, et que ce nom existe dans Cloudflare (nom d'hôte public de la route du tunnel).")
        } catch (e: SSLException) {
            throw BridgeException("Connexion sécurisée impossible avec $host (${e.message})")
        } catch (e: SocketTimeoutException) {
            throw BridgeException("Pas de réponse de $host (délai dépassé)")
        } catch (e: ConnectException) {
            throw BridgeException("Connexion refusée par $host")
        } catch (e: IOException) {
            throw BridgeException("Bridge injoignable (${e.javaClass.simpleName}${e.message?.let { " : $it" } ?: ""})")
        }
    }

    private fun errorMessage(code: Int, body: String): String {
        val detail = runCatching { JSONObject(body).optString("error") }.getOrNull().orEmpty()
        return when {
            detail.isNotBlank() -> detail
            code == 401 -> "Identifiant ou mot de passe du bridge refusé"
            code == 403 -> "Refusé (HTTP 403) : Cloudflare Access n'accepte pas le service token, vérifie les deux en-têtes et la policy « Service Auth »"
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
