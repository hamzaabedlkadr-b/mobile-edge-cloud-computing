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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.*
import kotlin.math.roundToInt

private val Ink = Color(0xFF112E34)
private val Green = Color(0xFF006B5F)
private val Mint = Color(0xFF86F1C9)
private val Paper = Color(0xFFF2F6F5)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createAlertChannel()
        val openMap = intent.getBooleanExtra("showMap", false) || intent.hasExtra("hazard_id") || intent.hasExtra("google.message_id")
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Green, background = Paper,
                surface = Color.White, onSurface = Ink, onBackground = Ink)) {
                RoadApp(openMap)
            }
        }
    }
}

@Composable
private fun RoadApp(openMap: Boolean, model: RoadModel = viewModel()) {
    val nav = rememberNavController()
    RecoverReports()
    LaunchedEffect(openMap) { if (openMap) nav.navigate("map") { launchSingleTop = true } }
    val current by nav.currentBackStackEntryAsState()
    val tabs = listOf("routing", "motion", "camera", "map", "alerts", "account")
    Scaffold { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Road Mapper", style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("ROAD HAZARDS", color = Green, style = MaterialTheme.typography.labelMedium)
            }
            ScrollableTabRow(edgePadding = 0.dp, selectedTabIndex = tabs.indexOf(current?.destination?.route).coerceAtLeast(0)) {
                tabs.forEach { route ->
                    Tab(selected = current?.destination?.route == route,
                        onClick = {
                            nav.navigate(route) {
                                popUpTo("routing")
                                launchSingleTop = true
                            }
                        },
                        text = { Text(if (route == "routing") "Offloading" else route.replaceFirstChar { it.uppercase() }) })
                }
            }
            NavHost(nav, startDestination = "routing", modifier = Modifier.weight(1f)) {
                composable("routing") {
                    val state by model.scenario.collectAsStateWithLifecycle()
                    RoutingScreen(state, model::configure)
                }
                composable("camera") {
                    val motion by model.trace.collectAsStateWithLifecycle()
                    CameraScreen(motion.last)
                }
                composable("map") { HazardScreen() }
                composable("alerts") { AlertSettings() }
                composable("account") { AccountScreen(viewModel()) }
                composable("motion") { MotionScreen(model) }
            }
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
private fun Options(title: String, labels: List<String>, index: Int, select: (Int) -> Unit) {
    Text(title, fontWeight = FontWeight.SemiBold)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        labels.forEachIndexed { i, label ->
            val colors = if (index == i) ButtonDefaults.buttonColors()
                else ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Ink)
            Button({ select(i) }, Modifier.weight(1f), colors = colors,
                contentPadding = PaddingValues(horizontal = 1.dp)) { Text(label) }
        }
    }
}

@Composable
private fun RoutingScreen(s: Scenario, change: (Scenario) -> Unit) = Page {
    val d = s.decision()
    Panel {
        Text("ESTIMATED ROUTE", color = Mint, style = MaterialTheme.typography.labelMedium)
        Text(d.tier.name, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
        Text(d.reason)
        Text(if (d.meetsDeadline) "Within the ${s.deadline} ms budget" else "Over the ${s.deadline} ms budget",
            color = if (d.meetsDeadline) Mint else Color(0xFFFFBC81))
    }
    Text("Estimated latency", fontWeight = FontWeight.Bold)
    val max = d.estimates.values.max().toFloat()
    Tier.entries.forEach { tier ->
        val time = d.estimates[tier]
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tier.name, Modifier.width(64.dp))
            LinearProgressIndicator(progress = { (time?.toFloat() ?: 0f) / max },
                modifier = Modifier.weight(1f).height(7.dp),
                color = if (tier == d.tier) Green else Color(0xFF749B99))
            Text(time?.let { "${it.roundToInt()} ms" } ?: "Offline", Modifier.padding(start = 12.dp))
        }
    }
    val modes = listOf(null) + Tier.entries
    Options("Processing mode", modes.map { it?.name ?: "Auto" }, modes.indexOf(s.forced)) {
        change(s.copy(forced = modes[it]))
    }
    Options("Network scenario", listOf("Online", "Offline", "HTTP 503"), s.network.ordinal) {
        change(s.copy(network = Network.entries[it]))
    }
    Text("Image size   ·   ${s.sizeKb} kB", fontWeight = FontWeight.SemiBold)
    Slider(s.sizeKb.toFloat(), { change(s.copy(sizeKb = it.roundToInt())) }, valueRange = 20f..500f)
    Text("Deadline   ·   ${s.deadline} ms", fontWeight = FontWeight.SemiBold)
    Slider(s.deadline.toFloat(), { change(s.copy(deadline = it.roundToInt())) }, valueRange = 50f..500f)
    Text("Simulation only. Phone compute 200 ms. Edge 10 Mbps + 10 ms RTT + 20 ms compute. Cloud 20 Mbps + 60 ms RTT + 15 ms compute. No images are sent.",
        style = MaterialTheme.typography.bodySmall)
    TextButton(onClick = { change(Scenario()) }) { Text("Reset scenario") }
    HorizontalDivider()
    TrialControls()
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
        Text(if (position == null) trace.lastGpsIssue ?: "No reliable location at detection" else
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
