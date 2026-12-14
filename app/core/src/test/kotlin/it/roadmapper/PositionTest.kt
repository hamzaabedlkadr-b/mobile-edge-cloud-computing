package it.roadmapper

import kotlin.test.*

class PositionTest {
    @Test fun replayHasOneLocatedCandidate() {
        val trip = Trip(true)
        val hit = replaySamples().mapNotNull { (ms, value) ->
            trip.sample(ms, 1700000000000L + ms, value, replayFix)
        }.single()
        assertTrue(hit.simulated)
        assertEquals(1700000001800L, hit.timestampMs)
        assertEquals(replayFix, hit.position)
        assertEquals(8.6f, hit.acceleration)
    }

    @Test fun rejectUnreliableCoordinates() {
        for (fix in listOf(null, replayFix.copy(lat = Double.NaN), replayFix.copy(lon = 181.0),
                replayFix.copy(accuracyM = 0f), replayFix.copy(accuracyM = 15.1f))) {
            val hit = Trip(false).sample(2000, 12345, 7f, fix)!!
            assertNull(hit.position)
            assertFalse(hit.simulated)
        }
    }

    @Test fun clockBoundaries() {
        assertFalse(replayFix.usableAt(999))
        assertTrue(replayFix.usableAt(1000))
        assertTrue(replayFix.copy(accuracyM = 15f).usableAt(4000))
        assertFalse(replayFix.usableAt(4001))
    }

    @Test fun laterFixCannotRelocateAnEarlierEvent() {
        val trip = Trip(false)
        val first = trip.sample(100, 10000, 7f, null)!!
        assertNull(trip.sample(300, 10200, 0f, null))
        val next = trip.sample(2200, 12100, 8f, replayFix)!!
        assertNotEquals(first.id, next.id)
        assertNull(first.position)
        assertEquals(replayFix, next.position)
    }
}
