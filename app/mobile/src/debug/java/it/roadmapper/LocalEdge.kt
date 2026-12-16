package it.roadmapper

import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.util.UUID

internal data class Prediction(
    val node: String, val model: String, val label: String?, val confidence: Double?,
    val inferenceMs: Double, val elapsedMs: Long, val forwardedBy: String?
)

internal data class Receipt(val created: Boolean, val hazardId: String, val status: String)
internal class ServiceError(val code: Int) : IOException("HTTP $code")

/** Development fixture. No Firebase credentials or live locations go over this connection. */
internal object LocalEdge {
    val BASE = if (android.os.Build.FINGERPRINT.contains("generic") ||
        android.os.Build.MODEL.contains("sdk_gphone") || android.os.Build.HARDWARE in setOf("ranchu", "goldfish"))
        "http://10.0.2.2:8080" else "http://127.0.0.1:8080"

    private suspend fun call(
        path: String, photo: ReviewedPhoto? = null, fields: Map<String, String> = emptyMap()
    ): JSONObject = withContext(Dispatchers.IO) {
        val connection = URL(BASE + path).openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            connection.connectTimeout = 4000
            connection.readTimeout = 15000
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            if (photo != null) {
                val boundary = UUID.randomUUID().toString()
                val body = ByteArrayOutputStream()
                fun line(value: String) = body.write((value + "\r\n").toByteArray())
                for ((name, value) in fields) {
                    line("--$boundary")
                    line("Content-Disposition: form-data; name=\"$name\"")
                    line("")
                    line(value)
                }
                val key = if (path == "/v1/infer") "image" else "photo"
                line("--$boundary")
                line("Content-Disposition: form-data; name=\"$key\"; filename=\"reviewed.jpg\"")
                line("Content-Type: image/jpeg")
                line("")
                body.write(photo.jpeg())
                line("")
                line("--$boundary--")
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                connection.setFixedLengthStreamingMode(body.size())
                connection.outputStream.use { body.writeTo(it) }
            }
            val code = connection.responseCode
            if (code !in 200..299) throw ServiceError(code)
            connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
        } finally {
            connection.disconnect()
        }
    }

    suspend fun health(): String {
        val response = call("/health")
        check(response.getString("status") == "ok" && response.getString("model") == "stub")
        return response.getString("node")
    }

    suspend fun infer(photo: ReviewedPhoto): Prediction {
        val start = SystemClock.elapsedRealtime()
        val r = call("/v1/infer", photo)
        return Prediction(r.getString("node"), r.getString("model"),
            if (r.isNull("label")) null else r.getString("label"),
            if (r.isNull("confidence")) null else r.getDouble("confidence"),
            r.getDouble("infer_ms"), SystemClock.elapsedRealtime() - start,
            if (r.isNull("forwarded_by")) null else r.getString("forwarded_by"))
    }

    suspend fun report(photo: ReviewedPhoto, event: Candidate, result: Prediction): Receipt {
        require(event.simulated && event.position == replayFix && result.model == "stub")
        val fields = mapOf(
            "id" to event.id.toString(), "lat" to replayFix.lat.toString(),
            "lon" to replayFix.lon.toString(), "timestamp" to event.timestampMs.toString(),
            "peak_accel" to event.acceleration.toString(), "label" to requireNotNull(result.label),
            "confidence" to requireNotNull(result.confidence).toString()
        )
        val response = call("/v1/reports", photo, fields)
        val hazard = response.getJSONObject("hazard")
        return Receipt(response.getBoolean("created"), hazard.getString("id"), hazard.getString("status"))
    }

    suspend fun nearby() = hazards().associate { it.id to it.status }

    suspend fun hazards(): List<Hazard> {
        val list = call("/v1/hazards?lat=${replayFix.lat}&lon=${replayFix.lon}&radius_m=1000")
            .getJSONArray("hazards")
        return List(list.length()) { i ->
            val h = list.getJSONObject(i)
            Hazard(h.getString("id"), h.getDouble("lat"), h.getDouble("lon"),
                h.getString("label"), h.getString("status"), h.getInt("reports"),
                h.getDouble("confidence"))
        }
    }
}

internal suspend fun fetchHazards(): List<Hazard> = LocalEdge.hazards()
internal const val edgeAvailable = true
