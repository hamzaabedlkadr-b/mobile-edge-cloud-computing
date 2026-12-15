package it.roadmapper

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class LocalEdgeTest {
    @Test fun replayRoundTrip() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("localEdge") == "true")
        runBlocking {
            assertEquals("edge", LocalEdge.health())
            val image = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
            image.eraseColor(Color.GRAY)
            val photo = ReviewedPhoto.Preview.scan(image).approve()
            val trip = Trip(true)
            val event = replaySamples().mapNotNull { (ms, value) ->
                trip.sample(ms, 1700000000000L + ms, value, replayFix)
            }.single()
            val prediction = LocalEdge.infer(photo)
            assertEquals("pothole", prediction.label)
            assertEquals("stub", prediction.model)
            assertEquals("edge", prediction.node)
            val first = LocalEdge.report(photo, event, prediction)
            assertTrue(first.created)
            val retry = LocalEdge.report(photo, event, prediction)
            assertFalse(retry.created)
            assertEquals(first.hazardId, retry.hazardId)
            assertEquals(first.status, LocalEdge.nearby()[first.hazardId])
            val denied = runCatching { LocalEdge.report(photo, event.copy(simulated = false), prediction) }
            assertTrue(denied.exceptionOrNull() is IllegalArgumentException)
        }
    }
}
