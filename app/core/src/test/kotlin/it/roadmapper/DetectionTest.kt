package it.roadmapper

import kotlin.test.*

class DetectionTest {
    private val output = FloatArray(8 * Letterbox.COLUMNS)
    private fun candidate(i: Int, cls: Int, score: Float, cy: Float = .5f) {
        listOf(.5f, cy, .5f, .5f).forEachIndexed { row, v -> output[row * Letterbox.COLUMNS + i] = v }
        output[(4 + cls) * Letterbox.COLUMNS + i] = score
    }

    @Test fun removesBordersAndSuppressesOnlySameClass() {
        candidate(0, 3, .35f)
        candidate(1, 3, .9f)
        candidate(8399, 0, .35f)
        candidate(2, 1, .349f)
        val boxes = Letterbox(800, 400).decode(output)
        assertEquals(listOf("pothole", "longitudinal_crack"), boxes.map { it.label })
        assertEquals(Detection("pothole", .9f, .25f, 0f, .75f, 1f), boxes.first())
        assertEquals(Detection("pothole", .9f, 0f, .25f, 1f, .75f), Letterbox(400, 800).decode(output).first())
    }

    @Test fun emptyOrPaddingOnly() {
        val box = Letterbox(800, 200)
        assertTrue(box.decode(output).isEmpty())
        candidate(0, 2, .99f, 0f)
        assertTrue(box.decode(output).isEmpty())
    }
}
