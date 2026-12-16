package it.roadmapper

/** Development fixture. No Firebase credentials or live locations go over this connection. */
internal object LocalEdge : HazardService(if (android.os.Build.FINGERPRINT.contains("generic") ||
        android.os.Build.MODEL.contains("sdk_gphone") || android.os.Build.HARDWARE in setOf("ranchu", "goldfish"))
        "http://10.0.2.2:8080" else "http://127.0.0.1:8080")

internal suspend fun fetchHazards(): List<Hazard> = LocalEdge.hazards()
internal const val edgeAvailable = true
