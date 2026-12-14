package it.roadmapper

import android.os.Bundle
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import java.util.Locale
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

private val Ink = Color(0xFF112E34)
private val Green = Color(0xFF006B5F)
private val Mint = Color(0xFF86F1C9)
private val Paper = Color(0xFFF2F6F5)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Green, background = Paper,
                surface = Color.White, onSurface = Ink, onBackground = Ink)) {
                RoadApp()
            }
        }
    }
}

@Composable
private fun RoadApp(model: RoadModel = viewModel()) {
    Scaffold { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Text("Road Mapper", Modifier.padding(20.dp),
                style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            var camera by remember { mutableStateOf(false) }
            TabRow(selectedTabIndex = if (camera) 1 else 0) {
                Tab(!camera, { camera = false }, text = { Text("Motion") })
                Tab(camera, { camera = true }, text = { Text("Camera") })
            }
            if (camera) CameraScreen() else MotionScreen(model)
        }
    }
}

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(22.dp), color = Ink, contentColor = Color.White) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content)
    }
}

@Composable
private fun Page(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
}

@Composable
private fun MotionScreen(model: RoadModel) = Page {
    val trace by model.trace.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { model.start(false) }
    LifecycleResumeEffect(model) { onPauseOrDispose { model.stop() } }
    Panel {
        Text(trace.source.uppercase(), color = Mint, style = MaterialTheme.typography.labelMedium)
        Text(if (trace.count == 1) "1 candidate bump" else "${trace.count} candidate bumps", style = MaterialTheme.typography.headlineSmall)
        Canvas(Modifier.fillMaxWidth().height(150.dp)) {
            fun y(v: Float) = size.height * (1 - v.coerceIn(0f, 12f) / 12)
            drawLine(Color(0xFFFFBC81), Offset(0f, y(6f)), Offset(size.width, y(6f)), 2f)
            trace.samples.zipWithNext().forEachIndexed { i, (a, b) ->
                val dx = size.width / 79f
                drawLine(Mint, Offset(i * dx, y(a)), Offset((i + 1) * dx, y(b)), 2.dp.toPx())
            }
        }
        Text("Linear acceleration   ·   threshold 6 m/s²", style = MaterialTheme.typography.bodySmall)
    }
    Text(trace.gps, color = Green)
    trace.last?.let { hit ->
        val position = hit.position
        val label = if (hit.simulated) "Simulated bump" else "Last bump"
        Text(label, fontWeight = FontWeight.Bold)
        Text(if (position == null) "No reliable location at detection" else
            String.format(Locale.US, "%.5f, %.5f  ·  ±%.1f m", position.lat, position.lon, position.accuracyM))
    }
    Text("Start a fresh session", style = MaterialTheme.typography.titleMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({
            if (context.hasGpsPermission()) model.start(false)
            else permission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_FINE_LOCATION))
        }, Modifier.weight(1f)) { Text("Live sensor") }
        OutlinedButton({ model.start(true) }, Modifier.weight(1f)) { Text("Replay bump") }
    }
    TextButton(onClick = model::stop) { Text("Stop session") }
    Text("Live mode uses precise GPS while this screen is active. Deny access to use motion alone. Replay uses simulated data. Nothing is saved or uploaded.")
}
