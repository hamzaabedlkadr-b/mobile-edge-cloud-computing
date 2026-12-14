package it.roadmapper

import java.util.UUID

/** Times share Android's elapsed realtime clock, including deep sleep. */
data class Fix(val lat: Double, val lon: Double, val accuracyM: Float, val elapsedMs: Long) {
    fun usableAt(ms: Long): Boolean =
        lat in -90.0..90.0 && lon in -180.0..180.0 &&
            accuracyM > 0 && accuracyM <= 15f && elapsedMs >= 0 && ms - elapsedMs in 0L..3000L
}

data class Candidate(
    val id: UUID,
    val timestampMs: Long,
    val acceleration: Float,
    val position: Fix?,
    val simulated: Boolean
)

class Trip(private val simulated: Boolean) {
    private val detector = Bumps()

    fun sample(elapsedMs: Long, epochMs: Long, acceleration: Float, fix: Fix?): Candidate? {
        if (!detector.sample(elapsedMs, acceleration)) return null
        return Candidate(UUID.randomUUID(), epochMs, acceleration,
            fix?.takeIf { it.usableAt(elapsedMs) }, simulated)
    }
}

val replayFix = Fix(41.8902, 12.4922, 5f, 1000L)
