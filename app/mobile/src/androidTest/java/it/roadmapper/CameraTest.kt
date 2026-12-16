package it.roadmapper

import android.Manifest
import android.graphics.*
import android.media.ExifInterface
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.rule.GrantPermissionRule
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayInputStream

class CameraTest {
    @get:Rule val permission: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun captureReviewApproveAndDiscard() {
        ui.onNodeWithText("Camera").performClick()
        ui.waitUntil(15000) {
            ui.onAllNodes(hasText("Capture photo") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("Capture photo").performScrollTo().performClick()
        ui.waitUntil(45000) {
            ui.onAllNodesWithText("Privacy review").fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithContentDescription("Processed road photo").performTouchInput { click(center) }
        ui.waitUntil(10000) {
            ui.onAllNodesWithText("Added 1", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("Approve photo").performScrollTo().performClick()
        ui.waitUntil(10000) {
            ui.onAllNodesWithText("Photo approved").fetchSemanticsNodes().isNotEmpty()
        }
        val args = InstrumentationRegistry.getArguments()
        if (args.getString("phoneModel") == "true") {
            ui.onNodeWithText("Run on phone").performScrollTo().performClick()
            ui.waitUntil(30000) {
                ui.onAllNodesWithText("phone · ", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
        }
        if (args.getString("signedOut") == "true") {
            check(com.google.firebase.auth.FirebaseAuth.getInstance().currentUser == null)
            if (args.getString("phoneModel") == "true") {
                ui.onNodeWithText("Auto · allow remote inference").performScrollTo().performClick()
                ui.waitUntil(30000) {
                    ui.onAllNodesWithText("Local processing selected.", substring = true).fetchSemanticsNodes().isNotEmpty()
                }
            }
            ui.onNodeWithText("Send to cloud for inference").performScrollTo().performClick()
            ui.waitUntil(10000) {
                ui.onAllNodesWithText("Sign in under Account to use the cloud.").fetchSemanticsNodes().isNotEmpty()
            }
        }
        ui.onNodeWithText("Take another photo").performScrollTo().performClick()
        ui.onNodeWithText("Capture photo").assertExists()
    }
}

class RedactionTest {
    private fun sample(): Bitmap {
        val image = Bitmap.createBitmap(800, 400, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        canvas.drawColor(Color.WHITE)
        canvas.drawText("AB 123 CD", 80f, 230f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 110f
            isFakeBoldText = true
        })
        return image
    }

    @Test fun offlineOcrAndMetadata() = runBlocking {
        val source = sample()
        val preview = ReviewedPhoto.Preview.scan(source)
        assertTrue(preview.text > 0)
        assertFalse(preview.bitmap.sameAs(source))
        val bytes = preview.approve().jpeg()
        val exif = ExifInterface(ByteArrayInputStream(bytes))
        assertNull(exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        assertNull(exif.getAttribute(ExifInterface.TAG_MAKE))
        assertNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
    }

    @Test fun faceAndTextBoxesClippedAtEdges() = runBlocking {
        val source = sample()
        val (output, regions) = processRegions(source) {
            Regions(listOf(Rect(-10, 0, 200, 300)), listOf(Rect(430, 100, 800, 420)))
        }
        assertEquals(1, regions.faces.size)
        assertEquals(1, regions.text.size)
        assertEquals(source.getPixel(320, 390), output.getPixel(320, 390))
        for (x in listOf(100, 450)) {
            assertTrue((x..x+100).any { output.getPixel(it, 200) != source.getPixel(it, 200) })
        }
    }

    @Test fun manualMaskChangesApprovedJpeg() = runBlocking {
        val source = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(source)
        canvas.drawColor(Color.WHITE)
        canvas.drawCircle(200f, 200f, 12f, Paint().apply { color = Color.BLACK })
        val preview = ReviewedPhoto.Preview.scan(source)
        assertEquals(0, preview.faces + preview.text)
        val masked = preview.mask(0.5f, 0.5f)
        val bytes = masked.approve().jpeg()
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertTrue(Color.red(decoded.getPixel(200, 200)) > 150)
        assertEquals(Color.BLACK, source.getPixel(200, 200))
    }

    @Test fun detectorFailureProducesNoPreview() {
        assertThrows(IllegalStateException::class.java) {
            runBlocking { processRegions(sample()) { error("Unavailable") } }
        }
    }
}
