package it.roadmapper

import kotlin.math.round

data class Detection(
    val label: String, val confidence: Float,
    val left: Float, val top: Float, val right: Float, val bottom: Float
) {
    private val area get() = (right - left) * (bottom - top)

    fun overlaps(other: Detection): Boolean {
        val w = minOf(right, other.right) - maxOf(left, other.left)
        val h = minOf(bottom, other.bottom) - maxOf(top, other.top)
        return w > 0 && h > 0 && w * h > .5f * (area + other.area - w * h)
    }
}

/** Flavio's export uses normalized coordinates on the padded square. */
class Letterbox(width: Int, height: Int) {
    companion object {
        const val SIZE = 640
        const val COLUMNS = 8400
        private val labels = listOf("longitudinal_crack", "transverse_crack", "alligator_crack", "pothole")
    }

    private val scale = SIZE.toDouble() / maxOf(width, height)
    val w = round(width * scale).toInt().coerceAtLeast(1)
    val h = round(height * scale).toInt().coerceAtLeast(1)
    val x = (SIZE - w) / 2
    val y = (SIZE - h) / 2

    private fun horizontal(value: Float) = ((value * SIZE - x) / w).coerceIn(0f, 1f)
    private fun vertical(value: Float) = ((value * SIZE - y) / h).coerceIn(0f, 1f)

    fun decode(output: FloatArray): List<Detection> {
        require(output.size == 8 * COLUMNS)
        val candidates = mutableListOf<Detection>()
        for (i in 0 until COLUMNS) {
            fun row(r: Int) = output[r * COLUMNS + i]
            val cls = labels.indices.maxBy { row(4 + it) }
            val score = row(4 + cls)
            if (score !in .35f..1f) continue
            val dx = row(2) / 2
            val dy = row(3) / 2
            val box = Detection(labels[cls], score,
                horizontal(row(0) - dx), vertical(row(1) - dy),
                horizontal(row(0) + dx), vertical(row(1) + dy))
            if (box.left < box.right && box.top < box.bottom) candidates.add(box)
        }
        val kept = mutableListOf<Detection>()
        for (box in candidates.sortedByDescending { it.confidence }) {
            if (kept.none { it.label == box.label && it.overlaps(box) }) kept.add(box)
        }
        return kept
    }
}
