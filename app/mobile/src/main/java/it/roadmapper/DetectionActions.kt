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
    var busy by remember(photo) { mutableStateOf(false) }
    var message by remember(photo) { mutableStateOf("") }
    var prediction by remember(photo) { mutableStateOf<Prediction?>(null) }
    var sent by remember(event?.id) { mutableStateOf(false) }
    fun request(action: suspend () -> String) {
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
                message = "Sign in under Account to use the cloud."
            } catch (e: ServiceError) {
                message = if (e.code == 401 || e.code == 403) "Sign in again under Account."
                    else "Cloud request failed (HTTP ${e.code})."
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
    Text("Phone runs offline. Cloud inference sends this approved JPEG without GPS.")
    Button(enabled = !busy, onClick = {
        request {
            prediction = null
            prediction = PhoneDetector.infer(context, photo)
            ""
        }
    }) { Text("Run on phone") }
    OutlinedButton(enabled = !busy, onClick = {
        request {
            prediction = null
            try {
                prediction = Cloud.infer(photo)
                ""
            } catch (e: ServiceError) {
                if (e.code != 503) throw e
                prediction = PhoneDetector.infer(context, photo)
                "Cloud busy. Ran on phone."
            }
        }
    }) { Text("Send to cloud for inference") }
    if (message.isNotBlank()) Text(message)
    if (result != null) {
        Text("${result.node} · ${result.label?.replace('_', ' ') ?: "No detection"}")
        Text("Inference ${result.inferenceMs.toInt()} ms · Total ${result.elapsedMs} ms")
        result.confidence?.let { Text("Top confidence ${(it * 100).toInt()}% · ${result.detections.size} boxes") }
        val fix = event?.position
        if (result.label != null && fix != null && !event.simulated) {
            Text("Report shares this photo, detection, bump time, acceleration and GPS (${fix.lat}, ${fix.lon}).")
            Button(enabled = !busy && !sent, onClick = {
                request {
                    val receipt = Cloud.report(photo, event, result)
                    sent = true
                    "Report ${if (receipt.created) "saved" else "already received"} · ${receipt.status}"
                }
            }) { Text("Submit report to cloud") }
        } else if (result.label != null) {
            Text("Cloud reports require a live bump with GPS in Motion.")
        }
    }
    HorizontalDivider()
}
