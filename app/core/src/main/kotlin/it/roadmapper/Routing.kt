package it.roadmapper

enum class Tier { Phone, Edge, Cloud }

data class Remote(val mbps: Double, val roundTripMs: Double, val computeMs: Double) {
    init {
        require(mbps.isFinite() && mbps > 0)
        require(listOf(roundTripMs, computeMs).all { it.isFinite() && it >= 0 })
    }

    fun latencyMs(bytes: Int): Double {
        require(bytes >= 0)
        return bytes * 8.0 / (1000 * mbps) + roundTripMs + computeMs
    }
}

data class Decision(
    val tier: Tier,
    val estimates: Map<Tier, Double>,
    val deadlineMs: Int,
    val reason: String
) {
    val meetsDeadline get() = estimates.getValue(tier) <= deadlineMs
}

fun chooseTier(
    bytes: Int,
    deadlineMs: Int,
    phoneMs: Double,
    edge: Remote?,
    cloud: Remote?,
    requested: Tier? = null,
    status: Int? = null
): Decision {
    require(bytes > 0 && deadlineMs > 0 && phoneMs.isFinite() && phoneMs >= 0)
    val times = buildMap {
        put(Tier.Phone, phoneMs)
        edge?.let { put(Tier.Edge, it.latencyMs(bytes)) }
        cloud?.let { put(Tier.Cloud, it.latencyMs(bytes)) }
    }
    val (tier, why) = when {
        status == 503 -> Tier.Phone to "Service busy (503). Processing stays on this phone."
        requested != null && requested !in times -> Tier.Phone to "Requested node offline. Using phone."
        requested != null -> requested to "Manual selection for comparison."
        times.size == 1 -> Tier.Phone to "Offline. No upload required."
        phoneMs <= deadlineMs -> Tier.Phone to "Phone meets the deadline without an upload."
        else -> times.minBy { it.value }.key to "Fastest available estimate."
    }
    return Decision(tier, times, deadlineMs, why)
}
