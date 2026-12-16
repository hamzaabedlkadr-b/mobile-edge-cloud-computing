package it.roadmapper

import kotlin.math.*

data class Hazard(val id: String, val lat: Double, val lon: Double, val label: String,
                  val status: String, val reports: Int, val confidence: Double) {
    init {
        require(lat in -90.0..90.0 && lon in -180.0..180.0)
        require(reports > 0 && confidence in 0.0..1.0)
    }
    val title get() = label.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

data class Direction(val east: Double, val north: Double, val up: Double) {
    val distance get() = hypot(east, north)
    val bearing get() = (Math.toDegrees(atan2(east, north)) + 360) % 360
}

data class Pixel(val x: Double, val y: Double)

// Local tangent plane for the 1 km query. Camera is approximately 1.5 m above the road.
fun Hazard.relativeTo(origin: Fix): Direction {
    val dLon = (lon - origin.lon + 540.0) % 360.0 - 180.0
    return Direction(6371000 * Math.toRadians(dLon) * cos(Math.toRadians((lat + origin.lat) / 2)),
        6371000 * Math.toRadians(lat - origin.lat), -1.5)
}

// Android's rotation matrix maps device coordinates to ENU. Apply its transpose.
// The rear camera looks down the negative device Z axis.
fun Direction.project(rotation: FloatArray, width: Int, height: Int, focalPx: Double): Pixel? {
    require(rotation.size == 9 && width > 0 && height > 0 && focalPx > 0)
    fun axis(i: Int) = east * rotation[i] + north * rotation[i+3] + up * rotation[i+6]
    val depth = -axis(2)
    if (depth <= 0.001) return null
    val x = width / 2.0 + focalPx * axis(0) / depth
    val y = height / 2.0 - focalPx * axis(1) / depth
    return Pixel(x, y).takeIf { x >= 0 && x < width && y >= 0 && y < height }
}

fun northLevelRotation(heading: Double, elevation: Double = 0.0): FloatArray {
    val h = Math.toRadians(heading)
    val p = Math.toRadians(elevation)
    return doubleArrayOf(
        cos(h), -sin(h)*sin(p), -sin(h)*cos(p),
        -sin(h), -cos(h)*sin(p), -cos(h)*cos(p),
        0.0, cos(p), -sin(p)
    ).map { it.toFloat() }.toFloatArray()
}
