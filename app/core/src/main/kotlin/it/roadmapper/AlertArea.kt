package it.roadmapper

// A five-character geohash interleaves 13 longitude bits and 12 latitude bits.
private const val alphabet = "0123456789bcdefghjkmnpqrstuvwxyz"
private const val columns = 8192
private const val rows = 4096

private fun topic(x: Int, y: Int): String {
    var hash = 0
    for (bit in 12 downTo 0) {
        hash = (hash shl 1) or ((x shr bit) and 1)
        if (bit > 0) hash = (hash shl 1) or ((y shr (bit - 1)) and 1)
    }
    return buildString {
        append("hazards_")
        for (shift in 20 downTo 0 step 5) append(alphabet[(hash shr shift) and 31])
    }
}

fun alertTopics(lat: Double, lon: Double): Set<String> {
    require(lat in -90.0..90.0 && lon in -180.0..180.0)
    val x = ((lon + 180) * columns / 360).toInt().coerceAtMost(columns - 1)
    val y = ((lat + 90) * rows / 180).toInt().coerceAtMost(rows - 1)
    return buildSet {
        add(topic(x, y))
        for (dy in -1..1) for (dx in -1..1) {
            if (y + dy in 0 until rows) add(topic((x + dx + columns) % columns, y + dy))
        }
    }
}

fun acceptsAlert(area: Set<String>, source: String?, status: String?, lat: String?, lon: String?): Boolean {
    if (area.isEmpty() || (status != null && status != "confirmed")) return false
    val sender = source?.removePrefix("/topics/")
    if (sender != null && sender.startsWith("hazards_") && sender !in area) return false
    if (lat == null && lon == null) return sender in area
    val y = lat?.toDoubleOrNull() ?: return false
    val x = lon?.toDoubleOrNull() ?: return false
    return y in -90.0..90.0 && x in -180.0..180.0 && alertTopics(y, x).first() in area
}
