package it.roadmapper

import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun PhotoActions(photo: ReviewedPhoto, event: Candidate?) {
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
                message = if (e.code == 503) "Service busy. Phone model required but unavailable."
                    else "Service returned HTTP ${e.code}. Check the local service."
            } catch (_: Exception) {
                message = "Could not verify the result. Check the local stub and retry."
            } finally {
                busy = false
            }
        }
    }

    Text("Emulator test · ${LocalEdge.BASE}")
    Text("Use only test images. The local service returns a fixed prediction. Saving a report stores the photo and simulated position on the computer.")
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
        if (event?.simulated == true && event.position == replayFix && result.model == "stub" &&
            result.label != null && result.confidence != null) {
            Button(enabled = !busy && !saved, onClick = {
                runRequest {
                    val receipt = LocalEdge.report(photo, event, result)
                    val nearby = LocalEdge.nearby()
                    val status = checkNotNull(nearby[receipt.hazardId])
                    saved = true
                    val state = if (receipt.created) "Report saved" else "Report already saved"
                    message = "$state · $status · ${nearby.size} nearby"
                }
            }) { Text("Save replay report locally") }
        } else {
            Text("For a test report, replay a bump in Motion before capturing a photo.")
        }
    }
    if (message.isNotBlank()) Text(message)
}
