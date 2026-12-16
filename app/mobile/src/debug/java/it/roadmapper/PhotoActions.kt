package it.roadmapper

import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun PhotoActions(photo: ReviewedPhoto, event: Candidate?) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var busy by remember(photo) { mutableStateOf(false) }
    var prediction by remember(photo) { mutableStateOf<Prediction?>(null) }
    var message by remember(photo) { mutableStateOf("") }
    var saved by remember(photo) { mutableStateOf(false) }

    fun runRequest(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = "Connecting…"
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ServiceError) {
                message = if (e.code == 503) "Service busy. Try Run on phone."
                    else "Service returned HTTP ${e.code}. Check the local service."
            } catch (_: Exception) {
                message = "Could not verify the result. Check the local service and retry."
            } finally {
                busy = false
            }
        }
    }

    Text("Local test · ${LocalEdge.BASE}")
    Text("Use only test images. The stub returns a fixed prediction. Queueing saves the approved JPEG privately on this device and sends it with replay coordinates to the local service when connected.")
    val result = prediction
    if (result == null) {
        Button(enabled = !busy, onClick = {
            runRequest {
                LocalEdge.health()
                prediction = LocalEdge.infer(photo)
                message = ""
            }
        }) { Text("Send photo for test inference") }
    } else {
        Text("${result.node} · ${result.model} · ${result.label ?: "No detection"}")
        result.confidence?.let { Text("Confidence ${(it * 100).toInt()}%") }
        Text("Inference ${result.inferenceMs} ms · Round trip ${result.elapsedMs} ms")
        result.forwardedBy?.let { Text("Forwarded by $it") }
    }
    if (event?.simulated == true && event.position == replayFix) {
        Button(enabled = !busy && !saved && (result == null || result.label != null), onClick = {
            runRequest {
                val store = ReportDatabase.get(context).reports()
                val inserted = store.save(event, photo)
                ReportWorker.schedule(context, event.id.toString())
                saved = true
                message = if (inserted) "Saved for sync. Retaking does not cancel delivery." else "Replay already recorded. Start a new replay for another report."
            }
        }) { Text("Queue replay for automatic sync") }
        ReportSummary()
    } else {
        Text("For a test report, replay a bump in Motion before capturing a photo.")
    }
    if (message.isNotBlank()) Text(message)
}

// Recover an interrupted enqueue after a process exit between the two database writes.
@Composable
internal fun RecoverReports() {
    val context = LocalContext.current.applicationContext
    LaunchedEffect(context) {
        ReportDatabase.get(context).reports().pending().forEach { ReportWorker.schedule(context, it) }
    }
}

@Composable
internal fun ReportSummary() {
    val context = LocalContext.current.applicationContext
    val store = remember(context) { ReportDatabase.get(context).reports() }
    val rows by remember(store) { store.observe() }.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    var nearby by remember { mutableStateOf("") }
    if (rows.isEmpty()) return
    val sent = rows.count { it.state == "Sent" }
    val queued = rows.count { it.state == "Queued" }
    Text("Replay reports · $queued queued · $sent sent · ${rows.size - sent - queued} failed")
    rows.firstOrNull { it.state == "Queued" }?.let {
        Text(it.detail ?: "Waiting for sync")
    }
    rows.firstOrNull { it.state == "Failed" }?.let { row ->
        Text(row.detail ?: "Delivery failed")
        TextButton(onClick = { scope.launch { store.discardFailed(row.id) } }) {
            Text("Delete failed report and photo")
        }
    }
    if (sent > 0) {
        TextButton(onClick = {
            scope.launch {
                nearby = try {
                    val results = LocalEdge.nearby()
                    val matches = rows.mapNotNull { it.hazardId }.distinct().count { it in results }
                    "${results.size} nearby · $matches matching saved hazards"
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) { "Local service unavailable" }
            }
        }) { Text("Check nearby hazards") }
        if (nearby.isNotEmpty()) Text(nearby)
    }
}
