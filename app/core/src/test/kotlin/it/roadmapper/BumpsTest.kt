package it.roadmapper

import kotlin.test.*

class BumpsTest {
    @Test fun demoTrace() {
        val detector = Bumps()
        val hits = replaySamples().filter { (ms, value) -> detector.sample(ms, value) }
        assertEquals(listOf(1800L), hits.map { it.first })
    }

    @Test fun smoothRoad() {
        val detector = Bumps()
        repeat(100) { assertFalse(detector.sample(it * 50L, 1.2f)) }
    }

    @Test fun oneEventPerImpact() {
        val detector = Bumps()
        assertTrue(detector.sample(0, 7f))
        assertFalse(detector.sample(100, 0f))
        assertFalse(detector.sample(200, -8f))
        assertFalse(detector.sample(1700, -8f))
        assertFalse(detector.sample(1800, 0f))
        assertTrue(detector.sample(1900, -6f))
    }
}
