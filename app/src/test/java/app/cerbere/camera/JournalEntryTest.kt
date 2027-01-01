package app.cerbere.camera

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JournalEntryTest {
    private fun entry(fields: String) = JournalEntry.parse(JSONObject("""{"id":1,"time":1000,"camera":"Garden",$fields}"""))

    @Test
    fun whoAndWhat() {
        val e = entry(""""user":"user","guest":true,"action":"light","value":true""")
        assertEquals("user", e.user)
        assertTrue(e.guest)
        assertEquals("Lumière allumée", e.text)
        assertNull(entry(""""user":null,"guest":false,"action":"unreachable"""").user)
    }

    @Test
    fun durations() {
        assertEquals("Direct regardé · en cours", entry(""""action":"live","open":true""").text)
        assertEquals("Direct regardé · 3 min 12 s", entry(""""action":"live","seconds":192""").text)
        assertEquals("Direct regardé", entry(""""action":"live"""").text)
    }

    @Test
    fun automaticReturn() {
        assertEquals("Retour automatique activé (30 s)", entry(""""action":"home_return","value":true,"timeout":30""").text)
        assertEquals("Retour automatique désactivé", entry(""""action":"home_return","value":false,"timeout":30""").text)
    }
}
