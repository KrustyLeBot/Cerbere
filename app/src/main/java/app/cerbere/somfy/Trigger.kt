package app.cerbere.somfy

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/** What set the alarm off. [label] is the notification's title. */
enum class TriggerKind(val raw: String, val label: String) {
    INTRUSION("intrusion", "Intrusion détectée"),
    SOS("sos", "SOS déclenché"),
    FIRE("fire", "Fumée détectée"),
    /** Another `alarm.domestic.*` alert than fire: never observed, shown rather than dropped. */
    DOMESTIC("domestic", "Alerte domestique");

    companion object {
        fun of(raw: String?): TriggerKind? = entries.firstOrNull { it.raw == raw }
    }
}

/** A device of the installation, as the user named it. */
data class Device(val id: String, val label: String, val type: String)

/**
 * The alarm going off, as pushed by Somfy. The message only has the devices' ids; [source] is their
 * names once known, the kind of device until then, empty when Somfy names none (SOS from the app).
 */
data class Trigger(
    val kind: TriggerKind,
    val deviceIds: List<String> = emptyList(),
    val source: String = "",
    /** Epoch ms. */
    val startedAt: Long,
    val endedAt: Long? = null,
) {
    val active: Boolean get() = endedAt == null

    /** Same event again (Somfy can deliver a message twice). */
    fun sameAs(other: Trigger) = kind == other.kind && startedAt == other.startedAt && deviceIds == other.deviceIds

    fun toJson(): JSONObject = JSONObject().put("kind", kind.raw).put("devices", JSONArray(deviceIds))
        .put("source", source).put("start", startedAt).put("end", endedAt ?: 0L)

    companion object {
        fun parse(o: JSONObject): Trigger? {
            val devices = o.optJSONArray("devices") ?: JSONArray()
            return Trigger(
                kind = TriggerKind.of(o.optString("kind")) ?: return null,
                deviceIds = List(devices.length()) { devices.getString(it) },
                source = o.optString("source"),
                startedAt = o.optLong("start"),
                endedAt = o.optLong("end").takeIf { it > 0 },
            )
        }
    }
}

/** An `alarm.*` websocket message. */
sealed interface AlarmEvent {
    val site: String

    data class Started(override val site: String, val trigger: Trigger) : AlarmEvent
    data class Ended(override val site: String, val kinds: Set<TriggerKind>) : AlarmEvent
}

/** Pure reading of the alarm messages and the device list, unit-tested like [SomfyJson]. */
object TriggerJson {
    fun event(message: String, now: Long = System.currentTimeMillis()): AlarmEvent? {
        val o = runCatching { JSONObject(message) }.getOrNull() ?: return null
        val site = o.text("site_id") ?: return null
        val key = o.optString("key")
        val kind = when {
            key == "alarm.end" -> return AlarmEvent.Ended(site, setOf(TriggerKind.INTRUSION, TriggerKind.SOS))
            key == "alarm.trespass" -> TriggerKind.INTRUSION
            key == "alarm.panic" -> TriggerKind.SOS
            key.startsWith("alarm.domestic.fire") -> TriggerKind.FIRE
            key.startsWith("alarm.domestic.") -> TriggerKind.DOMESTIC
            else -> return null
        }
        if (key.endsWith(".end")) return AlarmEvent.Ended(site, setOf(kind))
        // Intrusions carry `device_id`, smoke a `devices` list.
        val list = o.optJSONArray("devices")
        val ids = if (list != null) List(list.length()) { list.optString(it) }.filter { it.isNotBlank() } else listOfNotNull(o.text("device_id"))
        val fallback = typeLabel(o.text("device_type")) ?: if (kind == TriggerKind.FIRE) "Détecteur de fumée" else ""
        val start = o.text("start_at")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: now
        return AlarmEvent.Started(site, Trigger(kind, ids, fallback, start))
    }

    fun devices(body: String): List<Device> {
        val items = JSONObject(body).optJSONArray("items") ?: return emptyList()
        return List(items.length()) { items.getJSONObject(it) }.mapNotNull { o ->
            Device(
                id = o.text("device_id") ?: return@mapNotNull null,
                label = o.text("label").orEmpty(),
                type = o.optJSONObject("device_definition")?.let { it.text("label") ?: it.text("type") }.orEmpty(),
            )
        }
    }

    /** "Salon (détecteur de mouvement)", several separated by commas; null when none of [ids] is known. */
    fun source(ids: List<String>, devices: List<Device>): String? =
        ids.mapNotNull { id -> devices.firstOrNull { it.id == id } }.mapNotNull { d ->
            val type = typeLabel(d.type)
            when {
                d.label.isBlank() -> type
                type == null || d.label.equals(type, ignoreCase = true) -> d.label
                else -> "${d.label} (${type.lowercase()})"
            }
        }.joinToString(", ").ifBlank { null }

    /** French name of a `device_type` ("pir") or a device definition label ("Myfox Security Infrared Sensor"). */
    fun typeLabel(raw: String?): String? {
        val t = raw?.lowercase() ?: return null
        return when {
            "smoke" in t -> "Détecteur de fumée"
            "pir" in t || "infrared" in t || "motion" in t -> "Détecteur de mouvement"
            "tag" in t -> "Détecteur d'ouverture"
            "camera" in t || "somfy one" in t -> "Caméra"
            "siren" in t -> "Sirène"
            "fob" in t -> "Badge"
            else -> null
        }
    }

    /** optString turns a JSON null into the text "null". */
    private fun JSONObject.text(name: String): String? = if (isNull(name)) null else optString(name).ifBlank { null }
}
