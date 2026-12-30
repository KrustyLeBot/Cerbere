package app.cerbere.camera

import android.content.Context
import app.cerbere.somfy.Level
import org.json.JSONObject
import java.time.Instant

/**
 * The cameras' alarm profiles, held by the bridge (which switches the cameras when the alarm level changes)
 * and edited here or on the bridge's web page. Each switch is "always" on, or on/off per alarm level.
 */
sealed interface Setting {
    data object Always : Setting
    data class PerLevel(val disarmed: Boolean, val night: Boolean, val armed: Boolean) : Setting {
        operator fun get(level: GuardLevel) = when (level) {
            GuardLevel.DISARMED -> disarmed
            GuardLevel.NIGHT -> night
            GuardLevel.ARMED -> armed
        }

        fun toggled(level: GuardLevel): PerLevel = when (level) {
            GuardLevel.DISARMED -> copy(disarmed = !disarmed)
            GuardLevel.NIGHT -> copy(night = !night)
            GuardLevel.ARMED -> copy(armed = !armed)
        }
    }

    fun isOn(level: GuardLevel) = this is Always || (this as PerLevel)[level]

    /** The three levels; an "always" written before the matrix lost its column reads as on everywhere. */
    fun perLevel(): PerLevel = this as? PerLevel ?: PerLevel(disarmed = true, night = true, armed = true)

    fun toJson(): Any = when (this) {
        Always -> "always"
        is PerLevel -> JSONObject().put("disarmed", disarmed).put("night", night).put("armed", armed)
    }

    companion object {
        val NEVER = PerLevel(false, false, false)

        fun parse(v: Any?): Setting? = when {
            v == "always" -> Always
            v == "never" -> NEVER
            v is JSONObject -> PerLevel(v.optBoolean("disarmed"), v.optBoolean("night"), v.optBoolean("armed"))
            else -> null
        }
    }
}

/** The bridge's names for the alarm levels (Somfy's "partial" is night mode). */
enum class GuardLevel(val raw: String, val label: String) {
    DISARMED("disarmed", "Désactivée"),
    NIGHT("night", "Nuit"),
    ARMED("armed", "Activée");

    companion object {
        fun of(level: Level) = when (level) {
            Level.DISARMED -> DISARMED
            Level.PARTIAL -> NIGHT
            Level.ARMED -> ARMED
        }

        fun of(raw: String?) = entries.firstOrNull { it.raw == raw }
    }
}

/** The switches of a profile; null = not managed (the bridge leaves that switch alone). */
enum class ProfileSwitch(val key: String, val label: String, val default: Setting) {
    PIR("pir", "Détection (PIR)", Setting.PerLevel(disarmed = false, night = true, armed = true)),
    PRIVACY("privacy", "Mode privé", Setting.NEVER),
    NOTIFY("notify", "Notifications", Setting.PerLevel(disarmed = false, night = true, armed = true)),

    /** The bridge's health check: off for a camera often switched off (not woken, never "unreachable"). */
    HEALTH("health", "Contrôle toutes les 3 h", Setting.PerLevel(disarmed = true, night = true, armed = true)),
}

data class Features(val pir: Boolean?, val privacy: Boolean?, val battery: Boolean?)

data class Health(val reachable: Boolean?, val lastContact: Instant?, val checkedAt: Instant?, val error: String?, val battery: Int?)

data class CameraGuard(val features: Features?, val profile: Map<ProfileSwitch, Setting>, val health: Health?) {
    /** The rows to show: a switch the camera is known not to have is left out (privacy only once known). */
    val switches: List<ProfileSwitch>
        get() = ProfileSwitch.entries.filter {
            when (it) {
                ProfileSwitch.PIR -> features?.pir != false
                ProfileSwitch.PRIVACY -> features?.privacy == true
                ProfileSwitch.NOTIFY, ProfileSwitch.HEALTH -> true
            }
        }

    fun setting(s: ProfileSwitch) = profile[s] ?: s.default

    /** A battery to test the low-battery notification with: known from the health check. */
    val hasBattery: Boolean get() = features?.battery == true || health?.battery != null
}

data class GuardState(
    val level: GuardLevel?,
    /** null: the bridge received no profile since it started (the app then sends its saved copy back). */
    val profilesAt: Instant?,
    val cameras: Map<String, CameraGuard>,
    val lowBattery: Int,
) {
    companion object {
        fun parse(o: JSONObject): GuardState {
            val cams = o.optJSONObject("cameras") ?: JSONObject()
            val map = cams.keys().asSequence().associateWith { id -> camera(cams.getJSONObject(id)) }
            return GuardState(
                level = GuardLevel.of(o.optString("level")),
                profilesAt = o.instant("profilesAt"),
                cameras = map,
                lowBattery = o.optInt("lowBattery", 20),
            )
        }

        private fun camera(o: JSONObject): CameraGuard {
            val f = o.optJSONObject("features")
            val p = o.optJSONObject("profile")
            val h = o.optJSONObject("health")
            return CameraGuard(
                features = f?.let { Features(it.bool("pir"), it.bool("privacy"), it.bool("battery")) },
                profile = ProfileSwitch.entries.mapNotNull { s -> Setting.parse(p?.opt(s.key))?.let { s to it } }.toMap(),
                health = h?.let { Health(it.bool("reachable"), it.instant("lastContact"), it.instant("checkedAt"), if (it.isNull("error")) null else it.optString("error").ifBlank { null }, if (it.isNull("battery") || !it.has("battery")) null else it.optInt("battery")) },
            )
        }

        private fun JSONObject.bool(k: String) = if (!has(k) || isNull(k)) null else optBoolean(k)
        private fun JSONObject.instant(k: String) = if (!has(k) || isNull(k)) null else Instant.ofEpochMilli(getLong(k))
    }
}

/** One camera's profile as the bridge wants it in POST /api/guard. */
fun profileJson(profile: Map<ProfileSwitch, Setting>): JSONObject =
    JSONObject().apply { profile.forEach { (s, v) -> put(s.key, v.toJson()) } }

/**
 * The phone's copy of the profiles, so a restarted bridge (it keeps nothing on disk) gets them back, and
 * the last notification seen, to fetch only what was missed. Not secret: plain preferences.
 */
class GuardStore(context: Context) {
    private val prefs = context.getSharedPreferences("camera_guard", Context.MODE_PRIVATE)

    /** { camera: { notify, pir, privacy, health } }, as last read from the bridge; null if never. */
    var profiles: JSONObject?
        get() = prefs.getString("profiles", null)?.let { runCatching { JSONObject(it) }.getOrNull() }
        set(v) { prefs.edit().putString("profiles", v?.toString()).apply() }

    var lastSeq: Long
        get() = prefs.getLong("last_seq", 0)
        set(v) { prefs.edit().putLong("last_seq", v).apply() }

    fun remember(state: GuardState) {
        if (state.profilesAt == null) return // the bridge has none: keep ours
        profiles = JSONObject().apply { state.cameras.forEach { (id, c) -> if (c.profile.isNotEmpty()) put(id, profileJson(c.profile)) } }
    }
}
