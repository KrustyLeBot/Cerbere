package app.cerbere.camera

import org.json.JSONObject
import java.time.Instant

/** One line of the bridge's journal. [user] null: the bridge itself (health alerts). */
data class JournalEntry(
    val id: Long, val time: Instant, val camera: String, val user: String?, val guest: Boolean, val text: String,
) {
    companion object {
        fun parse(o: JSONObject) = JournalEntry(
            id = o.getLong("id"), time = Instant.ofEpochMilli(o.getLong("time")), camera = o.optString("camera"),
            user = if (o.isNull("user")) null else o.optString("user"), guest = o.optBoolean("guest"), text = describe(o),
        )

        /** The bridge sends codes, the sentences are here. An unknown code (newer bridge) is shown as it is. */
        private fun describe(o: JSONObject): String {
            val on = o.optBoolean("value")
            return when (val action = o.optString("action")) {
                "live" -> "Direct regardé" + lasted(o)
                "talk" -> "A parlé dans le haut-parleur" + lasted(o)
                "move" -> "Caméra déplacée"
                "home" -> "Retour à la position par défaut"
                "home_set" -> "Nouvelle position par défaut"
                "home_return" -> when {
                    !o.has("value") -> "Retour automatique réglé sur ${o.optInt("timeout")} s"
                    !on -> "Retour automatique désactivé"
                    o.has("timeout") -> "Retour automatique activé (${o.optInt("timeout")} s)"
                    else -> "Retour automatique activé"
                }
                "light" -> if (on) "Lumière allumée" else "Lumière éteinte"
                "pir" -> if (on) "Détection de mouvement activée" else "Détection de mouvement désactivée"
                "track" -> if (on) "Suivi automatique activé" else "Suivi automatique désactivé"
                "preset" -> "Déplacée vers une position enregistrée"
                "preset_save" -> "Position « ${o.optString("value")} » enregistrée"
                "patrol" -> if (on) "Ronde lancée" else "Ronde arrêtée"
                "unreachable" -> "Caméra injoignable"
                "reachable" -> "Caméra de nouveau joignable"
                "battery" -> "Batterie faible (${o.optInt("value")} %)"
                else -> action
            }
        }

        private fun lasted(o: JSONObject): String {
            if (o.optBoolean("open")) return " · en cours"
            if (!o.has("seconds")) return ""
            val s = o.optInt("seconds")
            return if (s < 60) " · $s s" else " · ${s / 60} min" + (if (s % 60 > 0) " ${s % 60} s" else "")
        }
    }
}
