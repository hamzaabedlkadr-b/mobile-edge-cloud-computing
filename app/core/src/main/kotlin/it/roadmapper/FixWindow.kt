package it.roadmapper

data class Reading(val provider: String, val fix: Fix)

/** Session-only history. Accelerometer callbacks can lag behind location callbacks. */
data class FixWindow(private val readings: List<Reading> = emptyList()) {
    fun add(reading: Reading) = FixWindow((listOf(reading) + readings).take(16))
    fun without(provider: String) = FixWindow(readings.filterNot { it.provider == provider })

    fun at(ms: Long): Reading? = readings.filter { it.fix.usableAt(ms) }
        .maxWithOrNull(compareBy<Reading> { it.fix.elapsedMs }.thenBy { -it.fix.accuracyM })

    fun describe(ms: Long, waiting: String): String {
        val valid = at(ms)
        val reading = valid ?: readings.firstOrNull() ?: return waiting
        val fix = reading.fix
        val age = ms - fix.elapsedMs
        val reason = when {
            valid != null -> "GPS ready"
            fix.elapsedMs < 0 || age < 0 -> "Location timestamp ahead of sample"
            age > 3000 -> "Location too old"
            fix.accuracyM > 15f -> "Need accuracy within 15 m"
            else -> "Invalid location"
        }
        return "$reason · ${reading.provider} · ±${fix.accuracyM} m · ${age} ms"
    }
}
