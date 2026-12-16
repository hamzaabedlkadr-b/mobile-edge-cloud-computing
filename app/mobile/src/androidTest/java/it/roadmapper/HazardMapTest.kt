package it.roadmapper

import android.Manifest
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.rule.GrantPermissionRule
import org.junit.Rule
import org.junit.Test

class HazardMapTest {
    @get:Rule val permission: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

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
