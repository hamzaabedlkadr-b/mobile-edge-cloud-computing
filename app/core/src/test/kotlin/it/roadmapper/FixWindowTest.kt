package it.roadmapper

import kotlin.test.*

class FixWindowTest {
    private val gps = Reading("gps", replayFix)
    private val initial = FixWindow().add(gps)

    @Test fun delayedMotionUsesNewestValidEarlierReading() {
        val fused = Reading("fused", replayFix.copy(elapsedMs = 1800))
        val history = initial.add(fused).add(Reading("network", replayFix.copy(accuracyM = 60f, elapsedMs = 1900)))
        assertEquals(gps, history.at(1700))
        assertEquals(fused, history.at(2000))
        assertNull(history.at(4801))
        assertEquals(gps, history.without("fused").at(2000))
    }

    @Test fun outOfOrderCallbacksAndEqualTimestamps() {
        val better = Reading("network", replayFix.copy(accuracyM = 3f))
        val old = Reading("fused", replayFix.copy(elapsedMs = 800))
        assertEquals(better, initial.add(better).add(gps).add(old).at(1600))
        assertNull(initial.without("gps").at(1000))
    }

    @Test fun diagnosesAgeAccuracyAndClockWithoutCoordinates() {
        val fix = replayFix.copy(accuracyM = 7.2f)
        val window = FixWindow().add(Reading("fused", fix))
        assertTrue(window.describe(4000, "").startsWith("GPS ready"))
        assertTrue(window.describe(4001, "").contains("too old"))
        assertTrue(window.describe(999, "").contains("ahead"))
        assertFalse(window.describe(4001, "").contains(fix.lat.toString()))
        assertTrue(FixWindow().add(Reading("gps", fix.copy(accuracyM = 16f)))
            .describe(2000, "").contains("15 m"))
        assertEquals("Pending", FixWindow().describe(2000, "Pending"))
    }
}
