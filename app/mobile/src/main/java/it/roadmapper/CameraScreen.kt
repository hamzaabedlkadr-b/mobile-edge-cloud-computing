package it.roadmapper

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.view.Surface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.*
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private suspend fun ImageCapture.frame(executor: Executor): Bitmap =
    suspendCancellableCoroutine { continuation ->
        takePicture(executor, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                try {
                    if (!continuation.isActive) return
                    val pixels = image.toBitmap()
                    val scale = minOf(1f, 1600f / maxOf(pixels.width, pixels.height))
                    val matrix = Matrix().apply {
                        setScale(scale, scale)
                        postRotate(image.imageInfo.rotationDegrees.toFloat())
                    }
                    continuation.resume(Bitmap.createBitmap(pixels, 0, 0,
                        pixels.width, pixels.height, matrix, true))
                } catch (e: Exception) {
                    continuation.resumeWithException(e)
                } finally {
                    image.close()
                }
            }

            override fun onError(exception: ImageCaptureException) {
                continuation.resumeWithException(exception)
            }
        })
    }

@Composable
internal fun CameraScreen(event: Candidate?) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val permission = Manifest.permission.CAMERA
    var granted by remember { mutableStateOf(context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    val view = remember { PreviewView(context).also { it.implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    val camera = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build() }
    val worker = remember { java.util.concurrent.Executors.newSingleThreadExecutor() }
    DisposableEffect(worker) { onDispose { worker.shutdown() } }
    var ready by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var review by remember { mutableStateOf<ReviewedPhoto.Preview?>(null) }
    var approved by remember { mutableStateOf<ReviewedPhoto?>(null) }
    var attempt by remember { mutableIntStateOf(0) }

    fun process(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failure = true
            } catch (_: LinkageError) {
                failure = true
            } finally {
                busy = false
            }
        }
    }

    val preview = review
    val photo = approved
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            failure -> {
                Text("Photo unavailable", style = MaterialTheme.typography.titleLarge)
                Text("Camera or privacy processing failed. No photo was approved.")
                Button(onClick = { review = null; approved = null; attempt++; failure = false }) { Text("Retry") }
            }
            !granted -> {
                Text("Road photo", style = MaterialTheme.typography.titleLarge)
                ReportSummary()
                Text("Camera access is needed for capture. Only approved photos can be queued or sent.")
                Button(onClick = { request.launch(permission) }) { Text("Allow camera") }
            }
            photo != null -> {
                Text("Photo approved", style = MaterialTheme.typography.titleLarge)
                Text("JPEG · ${photo.sizeBytes / 1024} KiB")
                DetectionActions(photo, event)
                PhotoActions(photo, event)
                OutlinedButton(onClick = { approved = null }) { Text("Take another photo") }
            }
            preview != null -> {
                Text("Privacy review", style = MaterialTheme.typography.titleLarge)
                Text("Faces ${preview.faces}   ·   Text blocks ${preview.text}   ·   Added ${preview.extra}")
                Text("Check faces and plates. Tap any missed detail to blur it. Retake if unsure.")
                val ratio = preview.bitmap.width.toFloat() / preview.bitmap.height
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    Image(preview.bitmap.asImageBitmap(), "Processed road photo",
                        Modifier.width(minOf(maxWidth, 340.dp * ratio)).aspectRatio(ratio)
                            .pointerInput(preview, busy) {
                                detectTapGestures { point ->
                                    val x = point.x / size.width
                                    val y = point.y / size.height
                                    process { review = preview.mask(x, y) }
                                }
                            })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { process { approved = preview.approve(); review = null } },
                        enabled = !busy) { Text("Approve photo") }
                    OutlinedButton(onClick = { review = null }, enabled = !busy) { Text("Retake") }
                }
            }
            else -> {
                DisposableEffect(owner, attempt) {
                    val future = ProcessCameraProvider.getInstance(context)
                    val stream = Preview.Builder().build()
                    var provider: ProcessCameraProvider? = null
                    var disposed = false
                    future.addListener({
                        if (!disposed) {
                            try {
                                provider = future.get()
                                stream.setSurfaceProvider(view.surfaceProvider)
                                provider!!.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, stream, camera)
                                ready = true
                            } catch (_: Exception) { failure = true }
                        }
                    }, ContextCompat.getMainExecutor(context))
                    onDispose {
                        disposed = true
                        ready = false
                        provider?.unbind(stream, camera)
                    }
                }
                Text("Road photo", style = MaterialTheme.typography.titleLarge)
                ReportSummary()
                AndroidView(factory = { view }, modifier = Modifier.fillMaxWidth().height(340.dp))
                Button(onClick = {
                    camera.targetRotation = view.display?.rotation ?: Surface.ROTATION_0
                    process { review = ReviewedPhoto.Preview.scan(camera.frame(worker)) }
                }, enabled = ready && !busy, modifier = Modifier.fillMaxWidth()) {
                    Text(if (busy) "Checking photo…" else "Capture photo")
                }
                Text("Faces and text are blurred on this device. Review before approval.")
            }
        }
    }
}
