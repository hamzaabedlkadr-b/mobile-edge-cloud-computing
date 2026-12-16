package it.roadmapper

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.*

@Composable
internal fun HazardCamera(hazard: Hazard, observer: Fix) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val screen = LocalView.current
    val sensors = remember { context.getSystemService(SensorManager::class.java) }
    val sensor = remember { sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) }
    var rotation by remember { mutableStateOf<FloatArray?>(null) }
    var manual by remember { mutableStateOf(sensor == null) }
    var heading by remember { mutableFloatStateOf(0f) }
    val permission = Manifest.permission.CAMERA
    var granted by remember { mutableStateOf(context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    var failed by remember { mutableStateOf(false) }
    var size by remember { mutableStateOf(IntSize.Zero) }

    LifecycleResumeEffect(sensor, manual) {
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            override fun onSensorChanged(event: SensorEvent) {
                val matrix = FloatArray(9)
                SensorManager.getRotationMatrixFromVector(matrix, event.values)
                val (x, y) = when (screen.display?.rotation) {
                    Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
                    Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                    Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
                    else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
                }
                rotation = FloatArray(9).also { SensorManager.remapCoordinateSystem(matrix, x, y, it) }
            }
        }
        if (!manual && !sensors.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)) manual = true
        onPauseOrDispose { sensors.unregisterListener(listener) }
    }

    val ray = hazard.relativeTo(observer)
    val orientation = if (manual) northLevelRotation(heading.toDouble()) else rotation
    // Approximate 65 degree horizontal FOV. CameraX crops vary by lens and screen.
    val pixel = if (orientation != null && size.width > 0 && size.height > 0)
        ray.project(orientation, size.width, size.height, size.width / (2 * tan(Math.toRadians(32.5)))) else null
    Box(Modifier.fillMaxSize().background(Color(0xff183139)).onSizeChanged { size = it }) {
        if (granted && !failed) {
            val view = remember { PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
            AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
            DisposableEffect(owner, view) {
                val future = ProcessCameraProvider.getInstance(context)
                val preview = Preview.Builder().build()
                var provider: ProcessCameraProvider? = null
                var disposed = false
                future.addListener({
                    if (!disposed) try {
                        provider = future.get()
                        preview.setSurfaceProvider(view.surfaceProvider)
                        provider!!.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview)
                    } catch (_: Exception) { failed = true }
                }, ContextCompat.getMainExecutor(context))
                onDispose { disposed = true; provider?.unbind(preview) }
            }
        }
        if (pixel != null) {
            Canvas(Modifier.fillMaxSize()) {
                val center = androidx.compose.ui.geometry.Offset(pixel.x.toFloat(), pixel.y.toFloat())
                drawCircle(Color.White, 13.dp.toPx(), center)
                drawCircle(Color(hazard.tint), 10.dp.toPx(), center)
            }
            Text("${hazard.title} · ${ray.distance.roundToInt()} m",
                Modifier.offset { IntOffset((pixel.x.toInt() - 70.dp.roundToPx()).coerceIn(0,
                    (size.width - 155.dp.roundToPx()).coerceAtLeast(0)), (pixel.y.toInt() - 52.dp.roundToPx()).coerceAtLeast(0)) }
                    .background(Color(0xdd132c34)).padding(5.dp), color = Color.White)
        }
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Color(0xcc132c34)),
            verticalAlignment = Alignment.CenterVertically) {
            Text(when {
                failed -> "Camera unavailable"
                ray.distance < 1 -> "At viewpoint"
                orientation == null -> "Waiting for orientation"
                pixel == null -> "Face ${ray.bearing.roundToInt() % 360}° and tilt toward road"
                manual -> "Manual · ${heading.roundToInt()}°"
                else -> "Sensor · approximate"
            }, Modifier.weight(1f).padding(6.dp), color = Color.White, style = MaterialTheme.typography.labelMedium)
            if (sensor != null) TextButton(onClick = { manual = !manual }) {
                Text(if (manual) "Use sensor" else "Manual", color = Color.White)
            }
        }
        if (!granted) Button(onClick = { ask.launch(permission) }, modifier = Modifier.align(Alignment.Center)) {
            Text("Enable AR camera")
        }
        if (manual) Slider(heading, { heading = it }, valueRange = 0f..360f,
            modifier = Modifier.align(Alignment.BottomCenter).background(Color(0xbbffffff)).padding(horizontal = 10.dp))
    }
}
