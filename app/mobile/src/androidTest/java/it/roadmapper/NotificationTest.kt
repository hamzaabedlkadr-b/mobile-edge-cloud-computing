package it.roadmapper

import android.Manifest
import android.app.NotificationManager
import android.os.Build
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.rule.GrantPermissionRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class NotificationTest {
    @get:Rule val permission: GrantPermissionRule = if (Build.VERSION.SDK_INT >= 33)
        GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS) else GrantPermissionRule.grant()
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun localPreviewPostsWithoutSubscription() {
        val ctx = ui.activity
        val before = ctx.desiredTopics()
        val manager = ctx.getSystemService(NotificationManager::class.java)
        ui.onNodeWithText("Alerts").performScrollTo().performClick()
        ui.onNodeWithText("Test notification").performScrollTo().performClick()
        ui.waitUntil(5000) { manager.activeNotifications.any { it.tag == "local-test" } }
        val posted = manager.activeNotifications.first { it.tag == "local-test" }
        assertEquals(CHANNEL, posted.notification.channelId)
        assertNotNull(posted.notification.contentIntent)
        assertEquals(before, ctx.desiredTopics())
        manager.cancel("local-test", 1)
    }

    @Test fun receivedDataFiltersDuplicatesAndOtherAreas() {
        val ctx = ui.activity
        val manager = ctx.getSystemService(NotificationManager::class.java)
        val prefs = ctx.alertPrefs()
        val old = ctx.desiredTopics()
        val seen = prefs.getStringSet("seen", emptySet()).orEmpty().toSet()
        val id = UUID.randomUUID().toString()
        val data = mapOf("hazard_id" to id, "label" to "pothole", "status" to "confirmed")
        val source = "/topics/hazards_sr2yk"
        try {
            prefs.edit().putStringSet("wanted", alertTopics(replayFix.lat, replayFix.lon)).commit()
            assertFalse(HazardAlerts.receive(ctx, source, data + ("status" to "pending"), "1"))
            assertFalse(HazardAlerts.receive(ctx, "/topics/hazards_00000", data, "2"))
            assertTrue(HazardAlerts.receive(ctx, source, data, "3"))
            assertFalse(HazardAlerts.receive(ctx, source, data, "4"))
            ui.waitUntil(5000) { manager.activeNotifications.count { it.tag == id } == 1 }
            prefs.edit().remove("wanted").commit()
            assertFalse(HazardAlerts.receive(ctx, source, data + ("hazard_id" to "next"), "5"))
        } finally {
            manager.cancel(id, 1)
            prefs.edit().putStringSet("wanted", old).putStringSet("seen", seen).commit()
        }
    }
}
