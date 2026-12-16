package it.roadmapper

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import it.roadmapper.Letterbox.Companion.COLUMNS
import it.roadmapper.Letterbox.Companion.SIZE

internal object PhoneDetector {
    const val ASSET = "phone_int8.tflite"
    private fun buffer(bytes: Int) = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())

    internal fun input(image: Bitmap, box: Letterbox): ByteBuffer {
        val square = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(square)
        canvas.drawColor(Color.rgb(114, 114, 114))
        canvas.drawBitmap(image, null, Rect(box.x, box.y, box.x + box.w, box.y + box.h),
            Paint(Paint.FILTER_BITMAP_FLAG))
        val pixels = IntArray(SIZE * SIZE)
        square.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        square.recycle()
        val tensor = buffer(3 * pixels.size * 4)
        val floats = tensor.asFloatBuffer()
        for (shift in intArrayOf(16, 8, 0)) {
            for (pixel in pixels) floats.put(((pixel ushr shift) and 255) / 255f)
        }
        return tensor
    }

    suspend fun infer(context: Context, photo: ReviewedPhoto): Prediction = withContext(Dispatchers.Default) {
        val start = SystemClock.elapsedRealtime()
        val bytes = photo.jpeg()
        val image = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        val placement = Letterbox(image.width, image.height)
        val input = input(image, placement)
        image.recycle()
        val model = context.assets.open(ASSET).use { it.readBytes() }
        val weights = buffer(model.size).apply { put(model); rewind() }
        Interpreter(weights, Interpreter.Options().setNumThreads(2)).use { interpreter ->
            val source = interpreter.getInputTensor(0)
            val target = interpreter.getOutputTensor(0)
            check(source.dataType() == DataType.FLOAT32 && source.shape().contentEquals(intArrayOf(1, 3, SIZE, SIZE)))
            check(target.dataType() == DataType.FLOAT32 && target.shape().contentEquals(intArrayOf(1, 8, COLUMNS)))
            val output = buffer(target.numBytes())
            val before = SystemClock.elapsedRealtimeNanos()
            interpreter.run(input, output)
            val ms = (SystemClock.elapsedRealtimeNanos() - before) / 1e6
            output.rewind()
            val rows = FloatArray(8 * COLUMNS)
            output.asFloatBuffer().get(rows)
            check(rows.all { it.isFinite() })
            val detections = placement.decode(rows)
            val top = detections.firstOrNull()
            Prediction("phone", "phone_int8", top?.label, top?.confidence?.toDouble(), ms,
                SystemClock.elapsedRealtime() - start, null, detections)
        }
    }
}
