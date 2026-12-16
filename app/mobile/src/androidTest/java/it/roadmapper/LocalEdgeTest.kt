package it.roadmapper

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.Rule
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule

class LocalEdgeTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun replayRoundTrip() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("localEdge") == "true")
        val stub = runBlocking {
            assertEquals("edge", LocalEdge.health())
            val image = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
            image.eraseColor(Color.GRAY)
            val photo = ReviewedPhoto.Preview.scan(image).approve()
            val trip = Trip(true)
            val event = replaySamples().mapNotNull { (ms, value) ->
                trip.sample(ms, 1700000000000L + ms, value, replayFix)
            }.single()
            val prediction = LocalEdge.infer(photo)
            if (prediction.model == "detector") {
                assertNull(prediction.label)
                assertNull(prediction.confidence)
                return@runBlocking false
            }
            assertEquals("stub", prediction.model)
            assertEquals("pothole", prediction.label)
            assertEquals("edge", prediction.node)
            val first = LocalEdge.report(photo, event, prediction)
            assertTrue(first.created)
            val retry = LocalEdge.report(photo, event, prediction)
            assertFalse(retry.created)
            assertEquals(first.hazardId, retry.hazardId)
            assertEquals(first.status, LocalEdge.nearby()[first.hazardId])
            val marker = LocalEdge.hazards().single { it.id == first.hazardId }
            assertEquals("pothole", marker.label)
            assertEquals(first.status, marker.status)
            assertTrue(marker.relativeTo(replayFix).distance < 1)
            val denied = runCatching { LocalEdge.report(photo, event.copy(simulated = false), prediction) }
            assertTrue(denied.exceptionOrNull() is IllegalArgumentException)
            true
        }
        if (!stub) return
        ui.onNodeWithText("Map").performClick()
        ui.waitUntil(10000) {
            ui.onAllNodesWithText("Pothole · 40 m · 0°").fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("Local edge").assertExists()
        ui.onNodeWithText("Refresh").performClick()
        ui.onNodeWithText("Pothole").assertExists()
    }
}
