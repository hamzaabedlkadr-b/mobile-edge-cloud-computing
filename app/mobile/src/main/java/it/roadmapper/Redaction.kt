package it.roadmapper

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.io.ByteArrayOutputStream

internal data class Regions(val faces: List<Rect>, val text: List<Rect>)

private suspend fun detect(image: Bitmap): Regions {
    val input = InputImage.fromBitmap(image, 0)
    val options = FaceDetectorOptions.Builder()
        .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
        .setMinFaceSize(0.05f).build()
    val faces = FaceDetection.getClient(options).use { detector ->
        detector.process(input).await().map { it.boundingBox }
    }
    // Cover every detected block, including partial plate text. Don't retain OCR strings.
    val text = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).use { detector ->
        detector.process(input).await().textBlocks.map { requireNotNull(it.boundingBox) }
    }
    return Regions(faces, text)
}

private fun obscure(image: Bitmap, areas: List<Rect>): Bitmap {
    check(OpenCVLoader.initLocal())
    val frame = Mat()
    val tiny = Mat()
    try {
        Utils.bitmapToMat(image, frame)
        for (area in areas) {
            require(!area.isEmpty)
            val box = Rect(area)
            box.inset(-maxOf(8, area.width() / 4), -maxOf(8, area.height() / 3))
            require(box.intersect(0, 0, image.width, image.height))
            val patch = frame.submat(box.top, box.bottom, box.left, box.right)
            try {
                // Remove fine detail before blurring, even for large close-up faces.
                Imgproc.resize(patch, tiny, Size(3.0, 3.0), 0.0, 0.0, Imgproc.INTER_AREA)
                Imgproc.GaussianBlur(tiny, tiny, Size(3.0, 3.0), 1.0)
                Imgproc.resize(tiny, patch, patch.size(), 0.0, 0.0, Imgproc.INTER_LINEAR)
            } finally {
                patch.release()
            }
        }
        return Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888)
            .also { Utils.matToBitmap(frame, it) }.copy(Bitmap.Config.ARGB_8888, false)
    } finally {
        tiny.release()
        frame.release()
    }
}

internal suspend fun processRegions(
    source: Bitmap, detector: suspend (Bitmap) -> Regions
): Pair<Bitmap, Regions> = withContext(Dispatchers.Default) {
    val regions = detector(source)
    obscure(source, regions.faces + regions.text) to regions
}

/** Only an explicitly approved preview can produce a JPEG for the future report client. */
internal class ReviewedPhoto private constructor(private val bytes: ByteArray) {
    companion object {
        /** Rehydrate only the approved JPEG stored by the private report queue. */
        internal fun restore(jpeg: ByteArray): ReviewedPhoto {
            require(jpeg.size in 4..8 * 1024 * 1024)
            require(jpeg[0] == 0xff.toByte() && jpeg[1] == 0xd8.toByte())
            require(jpeg[jpeg.lastIndex - 1] == 0xff.toByte() && jpeg.last() == 0xd9.toByte())
            return ReviewedPhoto(jpeg.copyOf())
        }
    }
    fun jpeg(): ByteArray = bytes.copyOf()
    val sizeBytes get() = bytes.size

    class Preview private constructor(
        val bitmap: Bitmap, val faces: Int, val text: Int, val extra: Int
    ) {
        companion object {
            suspend fun scan(source: Bitmap): Preview {
                val (image, regions) = processRegions(source, ::detect)
                return Preview(image, regions.faces.size, regions.text.size, 0)
            }
        }

        suspend fun mask(x: Float, y: Float) = withContext(Dispatchers.Default) {
            require(x in 0f..1f && y in 0f..1f)
            val cx = (x * bitmap.width).toInt()
            val cy = (y * bitmap.height).toInt()
            val r = maxOf(12, minOf(bitmap.width, bitmap.height) / 10)
            val region = Rect(cx - r, cy - r, cx + r, cy + r)
            Preview(obscure(bitmap, listOf(region)), faces, text, extra + 1)
        }

        suspend fun approve() = withContext(Dispatchers.Default) {
            val stream = ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, stream))
            check(stream.size() in 1..8 * 1024 * 1024)
            ReviewedPhoto(stream.toByteArray())
        }
    }
}
