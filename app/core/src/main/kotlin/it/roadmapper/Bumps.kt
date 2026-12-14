package it.roadmapper

import kotlin.math.abs

/** Input is gravity-compensated acceleration in m/s², timestamped by a monotonic clock. */
class Bumps {
    private var lastHit: Long? = null
    private var armed = true

    fun sample(ms: Long, acceleration: Float): Boolean {
        require(ms >= 0 && acceleration.isFinite())
        if (abs(acceleration) < 2f) armed = true
        if (!armed || abs(acceleration) < 6f) return false
        armed = false
        if (lastHit?.let { ms - it < 1500 } == true) return false
        lastHit = ms
        return true
    }
}

fun replaySamples(): List<Pair<Long, Float>> {
    val bump = listOf(2f, 4f, 8.6f, 6.4f, 1f, 7f, 3f)
    return List(80) { i -> i * 50L to (bump.getOrNull(i - 34) ?: (i * 13 % 11) / 10f) }
}
