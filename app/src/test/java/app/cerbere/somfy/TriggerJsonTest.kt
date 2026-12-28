package app.cerbere.somfy

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TriggerJsonTest {
    private val devices = TriggerJson.devices(
        """{"items":[
            {"device_id":"d1","label":"Salon","device_definition":{"label":"Myfox Security Infrared Sensor"}},
            {"device_id":"d2","label":"Cuisine","device_definition":{"label":"Somfy Smoke Detector"}}]}"""
    )

    @Test
    fun `an intrusion gives the sensor and the time`() {
        val event = TriggerJson.event(
            """{"site_id":"s1","type":"alarm","key":"alarm.trespass","device_id":"d1","device_type":"pir","start_at":"2022-03-14T17:17:12.000000Z"}"""
        ) as AlarmEvent.Started
        assertEquals("s1", event.site)
        assertEquals(Trigger(TriggerKind.INTRUSION, listOf("d1"), "Détecteur de mouvement", 1647278232000), event.trigger)
        assertEquals("Salon (détecteur de mouvement)", TriggerJson.source(event.trigger.deviceIds, devices))
    }

    @Test
    fun `smoke comes with a list of devices`() {
        val event = TriggerJson.event("""{"site_id":"s1","key":"alarm.domestic.fire","devices":["d2"],"end_at":"None"}""", now = 5) as AlarmEvent.Started
        assertEquals(Trigger(TriggerKind.FIRE, listOf("d2"), "Détecteur de fumée", 5), event.trigger)
        assertEquals("Cuisine (détecteur de fumée)", TriggerJson.source(event.trigger.deviceIds, devices))
    }

    @Test
    fun `an SOS has null devices, not the text null`() {
        val event = TriggerJson.event("""{"site_id":"s1","key":"alarm.panic","device_id":null,"device_type":null}""", now = 5) as AlarmEvent.Started
        assertEquals(Trigger(TriggerKind.SOS, emptyList(), "", 5), event.trigger)
    }

    @Test
    fun `ends name the kinds they stop`() {
        assertEquals(AlarmEvent.Ended("s1", setOf(TriggerKind.INTRUSION, TriggerKind.SOS)), TriggerJson.event("""{"site_id":"s1","key":"alarm.end"}"""))
        assertEquals(AlarmEvent.Ended("s1", setOf(TriggerKind.FIRE)), TriggerJson.event("""{"site_id":"s1","key":"alarm.domestic.fire.end"}"""))
    }

    @Test
    fun `other messages and unknown devices are ignored`() {
        assertNull(TriggerJson.event("""{"site_id":"s1","key":"device.status"}"""))
        assertNull(TriggerJson.event("not json"))
        assertNull(TriggerJson.source(listOf("gone"), devices))
    }

    @Test
    fun `a trigger survives being saved`() {
        val t = Trigger(TriggerKind.FIRE, listOf("d2"), "Cuisine", 5, 9)
        assertEquals(t, Trigger.parse(JSONObject(t.toJson().toString())))
        assertNull(Trigger.parse(JSONObject(t.copy(endedAt = null).toJson().toString()))!!.endedAt)
    }
}
