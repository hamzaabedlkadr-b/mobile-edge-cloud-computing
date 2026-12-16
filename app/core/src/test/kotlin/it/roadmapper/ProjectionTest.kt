package it.roadmapper

import kotlin.math.*
import kotlin.test.*

class ProjectionTest {
    @Test fun lecture16Polaris() {
        val latitude = Math.toRadians(42.0)
        val star = Direction(0.0, cos(latitude), sin(latitude))
        val pixel = star.project(northLevelRotation(0.0, 30.0), 1080, 1920, 1000.0)!!
        assertEquals(540, pixel.x.roundToInt())
        assertEquals(747, pixel.y.roundToInt())
    }
    @Test fun behindOrOutsideView() {
        val r = northLevelRotation(0.0)
        for (north in listOf(-12.0, 0.0, 1.0)) {
            assertNull(Direction(5.0, north, 0.0).project(r, 800, 600, 700.0))
        }
    }
    @Test fun eastFacingCamera() {
        val pixel = Direction(100.0, 0.0, -1.5).project(northLevelRotation(90.0), 800, 600, 600.0)!!
        assertEquals(400, pixel.x.roundToInt())
        assertEquals(309, pixel.y.roundToInt())
    }
    @Test fun distanceAndBearing() {
        val h = Hazard("h", replayFix.lat + 0.001, replayFix.lon, "pothole", "pending", 1, .9)
        assertEquals(111.195, h.relativeTo(replayFix).distance, .01)
        assertEquals(90.0, h.copy(lat = replayFix.lat, lon = replayFix.lon + .001).relativeTo(replayFix).bearing, .01)
    }
}
