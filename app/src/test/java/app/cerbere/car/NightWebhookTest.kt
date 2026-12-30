package app.cerbere.car

import app.cerbere.somfy.Level
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NightWebhookTest {
    @Test
    fun entersNightMode() {
        listOf(Level.DISARMED, Level.ARMED, null).forEach { assertEquals(ActionId.NIGHT_ON, ActionId.forChange(it, Level.PARTIAL)) }
    }

    @Test
    fun leavesNightMode() {
        listOf(Level.DISARMED, Level.ARMED).forEach { assertEquals(ActionId.NIGHT_OFF, ActionId.forChange(Level.PARTIAL, it)) }
    }

    @Test
    fun otherChangesCallNothing() {
        assertNull(ActionId.forChange(Level.PARTIAL, Level.PARTIAL))
        assertNull(ActionId.forChange(Level.DISARMED, Level.ARMED))
        assertNull(ActionId.forChange(Level.ARMED, Level.DISARMED))
        assertNull(ActionId.forChange(null, Level.DISARMED))
    }
}
