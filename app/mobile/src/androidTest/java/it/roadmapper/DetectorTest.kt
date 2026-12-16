package it.roadmapper

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.UUID

class DetectorTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun enabled(key: String) = InstrumentationRegistry.getArguments().getString(key) == "true"

    @Test fun rgbPlanesAndGreyPadding() {
        val image = Bitmap.createBitmap(640, 320, Bitmap.Config.ARGB_8888)
        image.eraseColor(Color.rgb(255, 0, 64))
        val tensor = PhoneDetector.input(image, Letterbox(640, 320)).asFloatBuffer()
        val center = 320 * 640 + 320
        assertEquals(114f / 255, tensor[0], .001f)
        assertEquals(1f, tensor[center], .001f)
        assertEquals(0f, tensor[640 * 640 + center], .001f)
        assertEquals(64f / 255, tensor[2 * 640 * 640 + center], .001f)
    }

    @Test fun trainedPhoneOnBlankPhoto() {
        assumeTrue(enabled("phoneModel"))
        runBlocking {
            val image = Bitmap.createBitmap(480, 640, Bitmap.Config.ARGB_8888)
            image.eraseColor(Color.GRAY)
            val photo = ReviewedPhoto.Preview.scan(image).approve()
            val result = PhoneDetector.infer(context, photo)
            assertEquals("phone_int8", result.model)
            assertTrue(result.inferenceMs > 0)
            assertNull(result.label)
            assertNull(result.confidence)
            assertTrue(result.detections.isEmpty())
        }
    }

    @Test fun cloudHealth() {
        assumeTrue(enabled("cloudHealth"))
        runBlocking { assertEquals("cloud", Cloud.health()) }
    }

    @Test fun rejectsReplayAndMissingDetectionsBeforeUpload() {
        val photo = ReviewedPhoto.restore(byteArrayOf(-1, -40, -1, -39))
        val event = Candidate(UUID.randomUUID(), 1, 10f, replayFix, true)
        val result = Prediction("cloud", "detector", "pothole", .8, 1.0, 2, null)
        runBlocking {
            assertTrue(runCatching { Cloud.report(photo, event, result) }.exceptionOrNull() is IllegalArgumentException)
            val empty = result.copy(label = null, confidence = null)
            assertTrue(runCatching { LocalEdge.report(photo, event, empty) }.exceptionOrNull() is NoDetection)
        }
    }
}
