package it.roadmapper

import kotlin.test.*

class AlertAreaTest {
    private val rome = alertTopics(41.8902, 12.4922)

    @Test fun matchingService() {
        assertEquals("hazards_sr2yk", rome.first())
        assertEquals(9, rome.size)
        assertEquals(6, rome.intersect(alertTopics(41.8902, 12.4922 + 360.0 / 8192)).size)
    }
    @Test fun boundaries() {
        assertTrue(alertTopics(0.0, -179.999).first() in alertTopics(0.0, 179.999))
        assertEquals(6, alertTopics(90.0, 0.0).size)
        assertFailsWith<IllegalArgumentException> { alertTopics(Double.NaN, 0.0) }
    }
    @Test fun onlyConfirmedNearby() {
        assertTrue(acceptsAlert(rome, "/topics/hazards_sr2yk", "confirmed", "41.8902", "12.4922"))
        assertTrue(acceptsAlert(rome, rome.last(), null, null, null))
        assertFalse(acceptsAlert(rome, rome.first(), "pending", null, null))
        assertFalse(acceptsAlert(rome, rome.first(), "confirmed", "0", "0"))
        assertFalse(acceptsAlert(rome, "hazards_00000", null, null, null))
        assertFalse(acceptsAlert(emptySet(), rome.first(), null, null, null))
        assertFalse(acceptsAlert(rome, rome.first(), null, "NaN", "1"))
    }
}
