package it.roadmapper

import kotlin.test.*

class RoutingTest {
    private val edge = Remote(10.0, 10.0, 20.0)
    private val cloud = Remote(20.0, 60.0, 15.0)
    private fun decide(bytes: Int = 100_000, deadline: Int = 120, forced: Tier? = null) =
        chooseTier(bytes, deadline, 200.0, edge, cloud, forced)

    @Test fun decimalBandwidth() = assertEquals(110.0, edge.latencyMs(100_000))
    @Test fun nearbyNodeWins() = assertEquals(Tier.Edge, decide().tier)
    @Test fun moreBandwidthWins() = assertEquals(Tier.Cloud, decide(150_000).tier)
    @Test fun avoidUploadAtDeadline() = assertEquals(Tier.Phone, decide(deadline = 200).tier)
    @Test fun manualOverride() = assertEquals(Tier.Cloud, decide(forced = Tier.Cloud).tier)
    @Test fun missedDeadlineIsVisible() = assertFalse(decide(deadline = 50).meetsDeadline)
    @Test fun offlineOverride() = assertEquals(Tier.Phone,
        chooseTier(1, 200, 150.0, null, null, Tier.Edge).tier)
    @Test fun overloadOverridesManual() = assertEquals(Tier.Phone,
        chooseTier(1, 100, 150.0, edge, cloud, Tier.Cloud, 503).tier)
    @Test fun invalidInputs() {
        assertFailsWith<IllegalArgumentException> { Remote(0.0, 10.0, 1.0) }
        assertFailsWith<IllegalArgumentException> { decide(-1) }
        assertFailsWith<IllegalArgumentException> { decide(deadline = 0) }
    }
}
