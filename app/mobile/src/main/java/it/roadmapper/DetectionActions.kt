package it.roadmapper

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.FileNotFoundException

@Composable
internal fun DetectionActions(photo: ReviewedPhoto, event: Candidate?) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val runner = remember(photo) { Offloader(context) }
    var deadline by remember { mutableIntStateOf(150) }
    var truth by remember(photo) { mutableStateOf("unknown") }
    var started by remember(photo) { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var busy by remember(photo) { mutableStateOf(false) }
    var message by remember(photo) { mutableStateOf("") }
    var prediction by remember(photo) { mutableStateOf<Prediction?>(null) }
    var sent by remember(event?.id) { mutableStateOf(false) }
    fun request(target: Tier = Tier.Cloud, action: suspend () -> String) {
        if (busy) return
        busy = true
        message = "Working…"
        scope.launch {
            try {
                message = action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: FileNotFoundException) {
                message = "Phone model missing. Add phone_int8.tflite and rebuild."
            } catch (_: SignInRequired) {
                message = "Sign in under Account to use the ${target.name.lowercase()}."
            } catch (e: ServiceError) {
                message = if (e.code == 401 || e.code == 403) "Sign in again under Account."
                    else "$target request failed (HTTP ${e.code})."
            } catch (_: Exception) {
                message = "Request failed. Check the model or connection and retry."
            } finally {
                busy = false
            }
        }
    }

    val bitmap = remember(photo) {
        val bytes = photo.jpeg()
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size).asImageBitmap()
    }
    val result = prediction
    Image(bitmap, "Approved road photo and detection boxes",
        Modifier.fillMaxWidth().aspectRatio(bitmap.width.toFloat() / bitmap.height).drawWithContent {
            drawContent()
            result?.detections?.forEachIndexed { index, box ->
                drawRect(if (index == 0) Color.Yellow else Color.Cyan,
                    Offset(box.left * size.width, box.top * size.height),
                    Size((box.right - box.left) * size.width, (box.bottom - box.top) * size.height),
                    style = Stroke(3.dp.toPx()))
            }
        })
    Text("Run on phone keeps the photo offline. Auto may upload the approved JPEG to the project edge or cloud without GPS. The edge can forward it to the cloud.")
    Text("Runs save timing and labels locally. Export CSV in Offloading.", style = MaterialTheme.typography.bodySmall)
    Box {
        OutlinedButton(enabled = !started, onClick = { menu = true }) {
            Text("Ground truth · " + truth.replace('_', ' '))
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            listOf("unknown", "none", "pothole", "longitudinal_crack", "transverse_crack", "alligator_crack").forEach { label ->
                DropdownMenuItem(text = { Text(label.replace('_', ' ')) }, onClick = {
                    truth = label
                    menu = false
                })
            }
        }
    }
    Text("Camera deadline · $deadline ms")
    Slider(value = deadline.toFloat(), onValueChange = { deadline = it.toInt() },
        enabled = !busy, valueRange = 50f..1000f)
    fun run(tier: Tier?) {
        started = true
        request(tier ?: Tier.Cloud) {
            prediction = null
            val run = runner.run(photo, tier, deadline, truth)
            prediction = run.result
            val row = run.trial
            val route = row.decision
            buildString {
                append("${route.tier} estimated ${route.estimates.getValue(route.tier).toInt()} ms · ")
                append("actual ${row.totalMs.toInt()} ms · ")
                append(if (row.totalMs > deadline) "deadline missed" else "within budget")
                if (tier == null) append("\n" + if (route.estimates.size == 1)
                    "Local processing selected. No upload." else route.reason)
                if (row.outcome != "ok") append("\nRemote unavailable. Ran on phone.")
                run.result.forwardedBy?.let { append("\nForwarded by $it") }
                if (!run.recorded) append("\nCould not save this measurement.")
            }
        }
    }
    Button(enabled = !busy, onClick = { run(null) }) { Text("Auto · allow remote inference") }
    OutlinedButton(enabled = !busy, onClick = { run(Tier.Phone) }) { Text("Run on phone") }
    if (projectEdge != null) {
        OutlinedButton(enabled = !busy, onClick = { run(Tier.Edge) }) { Text("Send to edge for inference") }
    }
    OutlinedButton(enabled = !busy, onClick = { run(Tier.Cloud) }) { Text("Send to cloud for inference") }
    if (message.isNotBlank()) Text(message)
    if (result != null) {
        Text("${result.node} · ${result.label?.replace('_', ' ') ?: "No detection"}")
        Text("Inference ${result.inferenceMs.toInt()} ms")
        result.confidence?.let { Text("Top confidence ${(it * 100).toInt()}% · ${result.detections.size} boxes") }
        val fix = event?.position
        if (result.label != null && fix != null && !event.simulated) {
            Text("Report shares this photo, detection, bump time, acceleration and GPS (${fix.lat}, ${fix.lon}).")
            fun submit(service: HazardService, tier: Tier) {
                request(tier) {
                    val receipt = service.report(photo, event, result)
                    sent = true
                    "Report ${if (receipt.created) "saved" else "already received"} · ${receipt.status}"
                }
            }
            Button(enabled = !busy && !sent, onClick = { submit(Cloud, Tier.Cloud) }) {
                Text("Submit report to cloud")
            }
            projectEdge?.let { edge ->
                Text("The edge can sync reports to the cloud.")
                OutlinedButton(enabled = !busy && !sent, onClick = { submit(edge, Tier.Edge) }) {
                    Text("Submit report to edge")
                }
            }
        } else if (result.label != null) {
            Text("Reports require a live bump with GPS in Motion.")
        }
    }
    HorizontalDivider()
}
