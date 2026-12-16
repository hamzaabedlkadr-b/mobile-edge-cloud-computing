package it.roadmapper

import android.Manifest
import android.app.Application
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Point
import android.view.MotionEvent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withTimeoutOrNull
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.ScaleBarOverlay
import java.io.File
import kotlin.math.*

// Stand south of the replay event so the camera has a nonzero viewing direction.
private val romeObserver = replayFix.copy(lat = replayFix.lat - .00036)
private val examples = listOf(
    Hazard("a", replayFix.lat, replayFix.lon, "pothole", "confirmed", 2, .92),
    Hazard("b", 41.89058, 12.49135, "longitudinal_crack", "pending", 1, .84),
    Hazard("c", 41.88953, 12.49334, "alligator_crack", "confirmed", 3, .88)
)

private val Hazard.point get() = GeoPoint(lat, lon)
internal val Hazard.tint get() = if (status == "confirmed") 0xffc33e26.toInt() else 0xffa56500.toInt()

private enum class Search { Rome, Nearby, Idle }

@Composable
internal fun HazardScreen(
    cloudQuery: suspend (Fix?) -> List<Hazard> = Cloud::hazards,
    signedIn: () -> Boolean = { currentAccount() != null }
) {
    var source by remember { mutableStateOf(if (edgeAvailable) "Local edge" else "Sample hazards") }
    var refresh by remember { mutableIntStateOf(0) }
    var hazards by remember { mutableStateOf(emptyList<Hazard>()) }
    var selected by remember { mutableStateOf<Hazard?>(null) }
    var note by remember { mutableStateOf("") }
    var ar by remember { mutableStateOf(false) }
    var streets by remember { mutableStateOf(false) }

    val app = LocalContext.current.applicationContext as Application
    val remote: (suspend (Fix?) -> List<Hazard>)? = when (source) {
        "Cloud" -> cloudQuery
        "Project edge" -> requireNotNull(projectEdge)::hazards
        else -> null
    }
    var location by remember(source) { mutableStateOf<Fix?>(null) }
    val observer = location ?: romeObserver
    var search by remember(source) { mutableStateOf(Search.Rome) }
    val locating = search == Search.Nearby
    var confirm by remember(source) { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (app.hasGpsPermission()) search = Search.Nearby
        else note = "Precise location is required for Near me. View unchanged."
    }
    if (confirm && remote != null) {
        AlertDialog(onDismissRequest = { confirm = false },
            title = { Text("Search near me?") },
            text = { Text("Send one fresh location to $source to find hazards within 1 km. Street tiles stay off unless you enable them.") },
            confirmButton = { TextButton(onClick = {
                confirm = false
                if (!signedIn()) note = "Sign in under Account to load remote hazards."
                else if (app.hasGpsPermission()) search = Search.Nearby
                else permission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.ACCESS_FINE_LOCATION))
            }) { Text("Search once") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
    }
    LifecycleResumeEffect(source) {
        onPauseOrDispose {
            if (search == Search.Nearby) {
                search = Search.Idle
                note = "Location search stopped."
            }
        }
    }

    LaunchedEffect(source, refresh, search) {
        if (search == Search.Idle) return@LaunchedEffect
        val fix = if (locating) {
            note = "Waiting for a fresh location…"
            withTimeoutOrNull(30000) {
                app.gpsUpdates().mapNotNull { it.fixAt(SystemClock.elapsedRealtime()) }.firstOrNull()
            } ?: run {
                note = "No fresh location within 15 m. Try outdoors."
                search = Search.Idle
                return@LaunchedEffect
            }
        } else null
        note = "Loading hazards…"
        try {
            val results = when {
                remote != null -> remote(fix)
                source == "Local edge" -> fetchHazards()
                else -> examples
            }
            if (fix != null) {
                streets = false
                ar = false
            }
            location = fix
            hazards = results.sortedBy { it.relativeTo(fix ?: romeObserver).distance }
            if (hazards.isEmpty()) ar = false
            selected = hazards.find { it.id == selected?.id } ?: hazards.firstOrNull()
            note = if (hazards.isEmpty()) "No nearby reports. Try samples."
                else "${hazards.size} hazards · ${hazards.count { it.status == "confirmed" }} confirmed"
        } catch (e: CancellationException) {
            throw e
        } catch (_: SignInRequired) {
            note = "Sign in under Account to load remote hazards."
        } catch (_: Exception) {
            note = if (hazards.isEmpty()) "$source unavailable. Retry or use samples."
                else "$source unavailable. Showing previous results."
        } finally {
            if (locating && search == Search.Nearby) search = Search.Idle
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(source, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (source != "Sample hazards" && location == null && !locating) TextButton(onClick = { search = Search.Rome; refresh++ }) { Text("Refresh") }
            fun switchTo(next: String) {
                hazards = emptyList()
                selected = null
                ar = false
                streets = false
                source = next
            }
            if (source != "Project edge" && projectEdge != null)
                TextButton(onClick = { switchTo("Project edge") }) { Text("Edge") }
            if (source != "Cloud") TextButton(onClick = { switchTo("Cloud") }) { Text("Cloud") }
            if (source != "Local edge" && edgeAvailable)
                TextButton(onClick = { switchTo("Local edge") }) { Text("Use edge") }
            if (source != "Sample hazards")
                TextButton(onClick = { switchTo("Sample hazards") }) { Text("Samples") }
        }
        Text(note, style = MaterialTheme.typography.bodyMedium)
        if (remote != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { confirm = true }, enabled = !locating) { Text("Near me") }
                if (location != null || locating) {
                    TextButton(onClick = {
                        location = null
                        search = Search.Rome
                        streets = false
                        hazards = emptyList()
                        selected = null
                        ar = false
                        refresh++
                    }) { Text("Use Rome") }
                }
            }
        }
        Text(if (location == null) "Rome · simulated viewpoint · 40 m south of replay"
            else "Location snapshot · ±${observer.accuracyM} m · 1 km radius",
            style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selected = ar, onClick = { ar = !ar }, enabled = selected != null,
                label = { Text(if (ar) "Back to map" else "AR view") })
            if (!ar) {
                Spacer(Modifier.width(10.dp))
                FilterChip(selected = streets, onClick = { streets = !streets },
                    label = { Text(if (streets) "Hide streets" else "Streets · online") })
            }
        }
        Box(Modifier.fillMaxWidth().weight(1.45f)) {
            if (ar) selected?.let { HazardCamera(it, observer) }
            else key(observer) { HazardMap(observer, hazards, selected, streets) { selected = it } }
        }
        if (!ar) Text(if (streets) "© OpenStreetMap contributors · openstreetmap.org/copyright"
            else "North up · Blue = viewpoint · Pinch to zoom", style = MaterialTheme.typography.labelSmall)
        val active = selected
        if (active != null) {
            val vector = active.relativeTo(observer)
            Text("${active.title} · ${vector.distance.roundToInt()} m · ${vector.bearing.roundToInt() % 360}°",
                style = MaterialTheme.typography.titleMedium)
            Text("${active.status} · ${active.reports} report(s) · ${(active.confidence * 100).roundToInt()}% confidence",
                style = MaterialTheme.typography.bodySmall)
        }
        LazyColumn(Modifier.weight(.65f)) {
            items(hazards, key = { it.id }) { h ->
                TextButton(onClick = { selected = h }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (h == active) "● " else "○ ", color = androidx.compose.ui.graphics.Color(h.tint))
                    Text(h.title, Modifier.weight(1f))
                    Text("${h.relativeTo(observer).distance.roundToInt()} m · ${h.status}")
                }
            }
        }
    }
}

@Composable
private fun HazardMap(observer: Fix, data: List<Hazard>, selected: Hazard?, streets: Boolean, choose: (Hazard) -> Unit) {
    val context = LocalContext.current
    val current by rememberUpdatedState(choose)
    val map = remember {
        Configuration.getInstance().apply {
            userAgentValue = "RoadMapper/0.1 (it.roadmapper)"
            osmdroidBasePath = File(context.cacheDir, "map")
            osmdroidTileCache = File(osmdroidBasePath, "tiles")
        }
        MapView(context).apply {
            setUseDataConnection(streets)
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            minZoomLevel = 13.0
            maxZoomLevel = 19.0
            controller.setZoom(17.0)
            controller.setCenter(GeoPoint(observer.lat, observer.lon))
        }
    }
    LifecycleResumeEffect(map) { map.onResume(); onPauseOrDispose { map.onPause() } }
    DisposableEffect(map) { onDispose { map.onDetach() } }
    val overlay = remember(data, selected, streets) {
        object : Overlay() {
            private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
            private val density = context.resources.displayMetrics.density
            private fun pixel(p: GeoPoint): Point = map.projection.toPixels(p, null)
            override fun draw(canvas: Canvas, mapView: MapView, shadow: Boolean) {
                if (shadow) return
                val center = pixel(GeoPoint(observer.lat, observer.lon))
                if (!streets) {
                    canvas.drawColor(0xffe6f0ed.toInt())
                    brush.style = Paint.Style.STROKE
                    brush.strokeWidth = density
                    brush.color = 0xffb7d3cb.toInt()
                    val step = mapView.projection.metersToPixels(50f).coerceAtLeast(16 * density)
                    var x = (center.x % step + step) % step
                    while (x < canvas.width) {
                        canvas.drawLine(x, 0f, x, canvas.height.toFloat(), brush)
                        x += step
                    }
                    var y = (center.y % step + step) % step
                    while (y < canvas.height) {
                        canvas.drawLine(0f, y, canvas.width.toFloat(), y, brush)
                        y += step
                    }
                }
                fun dot(p: Point, color: Int, radius: Float) {
                    brush.style = Paint.Style.FILL
                    brush.color = android.graphics.Color.WHITE
                    canvas.drawCircle(p.x.toFloat(), p.y.toFloat(), (radius + 2)*density, brush)
                    brush.color = color
                    canvas.drawCircle(p.x.toFloat(), p.y.toFloat(), radius*density, brush)
                }
                dot(center, 0xff1751af.toInt(), 6f)
                data.forEach { dot(pixel(it.point), it.tint, 7f) }
                selected?.let { dot(pixel(it.point), it.tint, 12f) }
            }
            override fun onSingleTapConfirmed(e: MotionEvent, mapView: MapView): Boolean {
                fun distance(h: Hazard) = pixel(h.point).let { hypot(it.x - e.x, it.y - e.y) }
                val hit = data.minByOrNull(::distance) ?: return false
                if (distance(hit) > 24*density) return false
                current(hit)
                return true
            }
        }
    }
    DisposableEffect(map, overlay) {
        val scale = ScaleBarOverlay(map)
        map.setUseDataConnection(streets)
        map.overlays.add(overlay)
        map.overlays.add(scale)
        map.invalidate()
        onDispose { map.overlays.remove(overlay); map.overlays.remove(scale) }
    }
    LaunchedEffect(map, selected) { selected?.let { map.controller.setCenter(it.point) } }
    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { map }, modifier = Modifier.fillMaxSize())
        FilledTonalButton(onClick = {
            map.controller.setZoom(17.0)
            map.controller.setCenter(GeoPoint(observer.lat, observer.lon))
        }, modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)) { Text("Recenter") }
    }
}
