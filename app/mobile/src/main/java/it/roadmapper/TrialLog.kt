package it.roadmapper

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.OutputStream

internal data class Trial(
    val imageId: String, val repeat: Int, val truth: String,
    val requested: Tier?, val decision: Decision, val network: Remote?,
    val payload: Int, val prediction: Prediction?, val totalMs: Double,
    val outcome: String, val probeMs: Double, val emulator: Boolean
) {
    companion object {
        const val HEADER = "image_id,repeat,tier,truth,prediction,bytes_sent,mbps,rtt_ms,expected_compute_ms," +
            "inference_ms,total_ms,deadline_ms,requested,selected,node,model,confidence,forwarded_by," +
            "outcome,estimated_ms,deadline_missed,jpeg_bytes,probe_ms,device"
    }

    fun csv(): String {
        val p = prediction
        val selected = decision.tier
        val actual = when {
            p == null -> null
            p.forwardedBy != null -> Tier.Cloud
            p.model == "phone_int8" -> Tier.Phone
            else -> selected
        }
        // Only completed remote responses prove the JPEG reached the service.
        val sent = when {
            selected == Tier.Phone || outcome == "signed_out" -> 0
            outcome == "ok" || outcome == "fallback_503" -> payload
            else -> null
        }
        val fields = listOf(imageId, repeat, actual?.name?.lowercase(), truth,
            if (p == null) null else p.label ?: "none", sent, network?.mbps ?: 0,
            network?.roundTripMs ?: 0, network?.computeMs ?: decision.estimates[Tier.Phone],
            p?.inferenceMs, totalMs, decision.deadlineMs, requested?.name?.lowercase() ?: "auto",
            selected.name.lowercase(), p?.node, p?.model, p?.confidence, p?.forwardedBy,
            outcome, decision.estimates[selected], totalMs > decision.deadlineMs, payload, probeMs,
            if (emulator) "emulator" else "device")
        // Keep remote values single-line and inert in spreadsheet readers.
        return fields.joinToString(",") { value ->
            val cell = value?.toString().orEmpty()
            if (cell.matches(Regex("[a-zA-Z0-9_][a-zA-Z0-9_.-]*|"))) cell else "invalid"
        }
    }
}

internal object TrialLog {
    private val lock = Mutex()
    private fun file(context: Context) = File(context.noBackupFilesDir, "trials-v1.csv")

    suspend fun append(context: Context, trial: Trial) = withContext(Dispatchers.IO) {
        lock.withLock { file(context).appendText(trial.csv() + "\n") }
    }

    suspend fun export(context: Context, output: OutputStream) = withContext(Dispatchers.IO) {
        lock.withLock {
            output.write((Trial.HEADER + "\n").toByteArray())
            val rows = file(context)
            if (rows.exists()) rows.inputStream().use { it.copyTo(output) }
        }
    }

    suspend fun clear(context: Context) = withContext(Dispatchers.IO) {
        lock.withLock { file(context).writeText("") }
    }
}

@Composable
internal fun TrialControls() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch {
            message = try {
                withContext(Dispatchers.IO) {
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use {
                        TrialLog.export(context, it)
                    }
                }
                "CSV exported."
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                "Could not save CSV."
            }
        }
    }
    Text("Camera measurements", style = MaterialTheme.typography.titleMedium)
    Text("Includes timing, labels and routing outcomes. Photos, coordinates and credentials are excluded.")
    OutlinedButton(onClick = { export.launch("road-trials.csv") }) { Text("Export measurements CSV") }
    TextButton(onClick = { confirm = true }) { Text("Clear measurements") }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text("Clear all saved measurements?") },
        confirmButton = { TextButton(onClick = {
            confirm = false
            scope.launch {
                message = try {
                    TrialLog.clear(context)
                    "Measurements cleared."
                } catch (_: java.io.IOException) { "Could not clear measurements." }
            }
        }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
    if (message.isNotEmpty()) Text(message)
}
