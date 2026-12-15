package it.roadmapper

import android.Manifest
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

    @Test fun liveSensorStops() {
        ui.onNodeWithText("Motion").performClick()
        ui.onNodeWithText("Live sensor").performScrollTo().performClick()
        ui.waitUntil(5000) {
            ui.onAllNodesWithText("GPS ready", substring = true).fetchSemanticsNodes().isNotEmpty() || ui.onAllNodesWithText("Waiting for GPS").fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("LIVE").assertExists()
        ui.onNodeWithText("Stop session").performScrollTo().performClick()
        ui.onNodeWithText("GPS inactive").assertExists()
    }
}
