package it.roadmapper

import android.Manifest
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.rule.GrantPermissionRule
import org.junit.Rule
import org.junit.Test

class MotionScreenTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun replayOneLocatedBump() {
        ui.onNodeWithText("Motion").performClick()
        ui.onNodeWithText("Replay bump").performScrollTo().performClick()
        ui.waitUntil(10000) {
            ui.onAllNodesWithText("REPLAY COMPLETE").fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("1 candidate bump").assertExists()
        ui.onNodeWithText("Simulated bump").assertExists()
        ui.onNodeWithText("41.89020, 12.49220", substring = true).assertExists()
    }

    @Test fun leavingScreenStopsReplay() {
        ui.onNodeWithText("Motion").performClick()
        ui.onNodeWithText("Replay bump").performScrollTo().performClick()
        ui.onNodeWithText("REPLAY").assertExists()
        ui.onNodeWithText("Offloading").performClick()
        ui.onNodeWithText("Motion").performClick()
        ui.onNodeWithText("STOPPED").assertExists()
        ui.onNodeWithText("GPS inactive").assertExists()
    }
}

class LiveMotionTest {
    @get:Rule val permission: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun freshLocationWhileLive() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("freshLocation") == "true")
        ui.onNodeWithText("Motion").performClick()
        ui.onNodeWithText("Live sensor").performScrollTo().performClick()
        ui.waitUntil(30000) {
            ui.onAllNodesWithText("GPS ready", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("Stop session").performScrollTo().performClick()
        ui.onNodeWithText("GPS inactive").assertExists()
    }

    @Test fun liveSensorStops() {
        ui.onNodeWithText("Motion").performClick()
        ui.onNodeWithText("Live sensor").performScrollTo().performClick()
        ui.waitUntil(5000) {
            listOf("GPS ready", "Waiting for GPS", "Location too old", "Need accuracy", "Location timestamp").any {
                ui.onAllNodesWithText(it, substring = true).fetchSemanticsNodes().isNotEmpty()
            }
        }
        ui.onNodeWithText("LIVE").assertExists()
        ui.onNodeWithText("Stop session").performScrollTo().performClick()
        ui.onNodeWithText("GPS inactive").assertExists()
    }
}
