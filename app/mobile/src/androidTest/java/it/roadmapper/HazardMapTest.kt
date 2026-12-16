package it.roadmapper

import android.Manifest
import androidx.activity.compose.setContent
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.rule.GrantPermissionRule
import org.junit.Rule
import org.junit.Test

class HazardMapTest {
    @get:Rule val permission: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun nearbyRequiresExplicitChoiceOnRemoteSource() {
        ui.onNodeWithText("Map").performClick()
        ui.onNodeWithText("Near me").assertDoesNotExist()
        ui.onNodeWithText("Cloud").performClick()
        ui.onNodeWithText("Near me").performClick()
        ui.onNodeWithText("Search near me?").assertExists()
        ui.onNodeWithText("Cancel").performClick()
        ui.onNodeWithText("Rome · simulated viewpoint", substring = true).assertExists()
        if (currentAccount() == null) {
            ui.onNodeWithText("Near me").performClick()
            ui.onNodeWithText("Search once").performClick()
            ui.onNodeWithText("Sign in under Account to load remote hazards.").assertExists()
        }
        ui.onNodeWithText("Samples").performClick()
        ui.onNodeWithText("Near me").assertDoesNotExist()
    }

    @Test fun selectHazardAndReturnFromCamera() {
        ui.onNodeWithText("Map").performClick()
        ui.onNodeWithText("Samples").performClick()
        ui.waitUntil(10000) {
            ui.onAllNodesWithText("3 hazards · 2 confirmed").fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("Longitudinal crack").performClick()
        ui.onNodeWithText("pending · 1 report(s) · 84% confidence").assertExists()
        ui.onNodeWithText("AR view").performClick()
        ui.onNodeWithText("Back to map").assertExists()
        if (ui.onAllNodesWithText("Manual").fetchSemanticsNodes().isNotEmpty()) {
            ui.onNodeWithText("Manual").performClick()
        }
        ui.onNodeWithText("Pothole").performClick()
        ui.onNodeWithText("Pothole · 40 m").assertExists()
        ui.onNodeWithText("Back to map").performClick()
        ui.onNodeWithText("Streets · online").assertExists()
    }
}

class NearbyViewTest {
    @get:Rule val permission = GrantPermissionRule.grant(Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.CAMERA)
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun liveSearchAndArUseTheSameSnapshot() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("freshLocation") == "true")
        var requests = 0
        ui.runOnUiThread {
            ui.activity.setContent {
                HazardScreen(signedIn = { true }, cloudQuery = { fix ->
                    if (fix == null) emptyList() else {
                        requests++
                        listOf(Hazard("test", fix.lat + .00054, fix.lon, "pothole", "confirmed", 2, .95))
                    }
                })
            }
        }
        ui.onNodeWithText("Cloud").performClick()
        ui.onNodeWithText("Near me").performClick()
        ui.onNodeWithText("Search once").performClick()
        ui.waitUntil(35000) {
            ui.onAllNodesWithText("Location snapshot", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("Pothole · 60 m · 0°").assertExists()
        ui.onNodeWithText("AR view").performClick()
        if (ui.onAllNodesWithText("Manual").fetchSemanticsNodes().isNotEmpty()) {
            ui.onNodeWithText("Manual").performClick()
        }
        ui.onNodeWithText("Pothole · 60 m").assertExists()
        ui.onNodeWithText("Use Rome").performClick()
        ui.onNodeWithText("Rome · simulated viewpoint", substring = true).assertExists()
        ui.onNodeWithText("Pothole · 60 m").assertDoesNotExist()
        ui.runOnIdle { org.junit.Assert.assertEquals(1, requests) }
    }
}
