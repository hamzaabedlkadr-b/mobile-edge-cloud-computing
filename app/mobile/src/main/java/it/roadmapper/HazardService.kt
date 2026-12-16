package it.roadmapper

import android.os.SystemClock
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URI
import java.net.URL
import java.util.UUID

internal data class Prediction(
    val node: String, val model: String, val label: String?, val confidence: Double?,
    val inferenceMs: Double, val elapsedMs: Long, val forwardedBy: String?,
    val detections: List<Detection> = emptyList()
)

internal data class Receipt(val created: Boolean, val hazardId: String, val status: String)
internal class ServiceError(val code: Int) : IOException("HTTP $code")

internal class SignInRequired : IOException()
internal class NoDetection : IllegalArgumentException()

internal object Cloud : HazardService("https://34-111-184-186.sslip.io", Tier.Cloud)
internal val projectEdge = BuildConfig.EDGE_ORIGIN.takeIf { it.isNotBlank() }?.let {
    HazardService(it, Tier.Edge)
}

internal fun currentAccount() = try {
    FirebaseAuth.getInstance(FirebaseApp.getInstance()).currentUser
} catch (_: IllegalStateException) {
    null
}

private suspend fun firebaseToken(): String {
    val user = currentAccount() ?: throw SignInRequired()
    return user.getIdToken(false).await().token ?: throw SignInRequired()
}

internal data class Health(val node: String, val queued: Int, val capacity: Int)

internal open class HazardService(
    val BASE: String,
    private val destination: Tier? = null,
    private val token: suspend () -> String = ::firebaseToken,
    private val open: (URL) -> HttpURLConnection = {
        (if (destination == null) it.openConnection(Proxy.NO_PROXY) else it.openConnection()) as HttpURLConnection
    }
) {
    private val authenticated = destination != null

    init {
        val origin = URI(BASE)
        require(destination != Tier.Phone && origin.host != null && origin.rawUserInfo == null &&
            origin.rawQuery == null && origin.rawFragment == null && origin.rawPath.isEmpty() &&
            origin.port in -1..65535 && origin.port != 0)
        if (authenticated) require(origin.scheme == "https")
        else require(BASE in setOf("http://10.0.2.2:8080", "http://127.0.0.1:8080"))
    }

    private fun supported(model: String) = model == "detector" || (!authenticated && model == "stub")

    private suspend fun call(
        path: String, photo: ReviewedPhoto? = null, fields: Map<String, String> = emptyMap()
    ): JSONObject = withContext(Dispatchers.IO) {
        val bearer = if (authenticated && path != "/health") token() else null
        val url = URL(BASE + path)
        val connection = open(url)
        try {
            connection.connectTimeout = if (path == "/health") 1800 else 4000
            connection.readTimeout = if (path == "/health") 1800 else 15000
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            if (bearer != null) connection.setRequestProperty("Authorization", "Bearer $bearer")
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

    suspend fun health(): String = probe().node

    suspend fun probe(): Health {
        val response = call("/health")
        check(response.getString("status") == "ok" && supported(response.getString("model")))
        val role = (destination ?: Tier.Edge).name.lowercase()
        check(response.getString("role") == role)
        return Health(response.getString("node"), response.getInt("queue_length"),
            response.getInt("queue_capacity"))
    }

    suspend fun infer(photo: ReviewedPhoto): Prediction {
        val start = SystemClock.elapsedRealtime()
        val r = call("/v1/infer", photo)
        check(supported(r.getString("model")))
        if (destination == Tier.Cloud) check(r.getString("node") == "cloud" && r.isNull("forwarded_by"))
        val boxes = r.optJSONArray("detections")
        val detections = List(boxes?.length() ?: 0) { i ->
            val item = requireNotNull(boxes).getJSONObject(i)
            val box = item.getJSONArray("box")
            Detection(item.getString("label"), item.getDouble("confidence").toFloat(),
                box.getDouble(0).toFloat(), box.getDouble(1).toFloat(),
                box.getDouble(2).toFloat(), box.getDouble(3).toFloat())
        }
        return Prediction(r.getString("node"), r.getString("model"),
            if (r.isNull("label")) null else r.getString("label"),
            if (r.isNull("confidence")) null else r.getDouble("confidence"),
            r.getDouble("infer_ms"), SystemClock.elapsedRealtime() - start,
            if (r.isNull("forwarded_by")) null else r.getString("forwarded_by"), detections)
    }

    suspend fun report(photo: ReviewedPhoto, event: Candidate, result: Prediction): Receipt {
        val fix = requireNotNull(event.position)
        if (authenticated) {
            require(!event.simulated && fix.accuracyM > 0 && fix.accuracyM <= 15)
            require(result.model == "detector" || result.model == "phone_int8")
        } else {
            require(event.simulated && fix == replayFix && supported(result.model))
        }
        if (result.label == null || result.confidence == null) throw NoDetection()
        val fields = mapOf(
            "id" to event.id.toString(), "lat" to fix.lat.toString(),
            "lon" to fix.lon.toString(), "timestamp" to event.timestampMs.toString(),
            "peak_accel" to event.acceleration.toString(), "label" to result.label,
            "confidence" to result.confidence.toString()
        )
        val response = call("/v1/reports", photo, fields)
        val hazard = response.getJSONObject("hazard")
        return Receipt(response.getBoolean("created"), hazard.getString("id"), hazard.getString("status"))
    }

    suspend fun nearby() = hazards().associate { it.id to it.status }

    suspend fun hazards(location: Fix? = null): List<Hazard> {
        if (location != null) {
            require(authenticated && location.usableAt(SystemClock.elapsedRealtime()))
        }
        val center = location ?: replayFix
        val list = call("/v1/hazards?lat=${center.lat}&lon=${center.lon}&radius_m=1000")
            .getJSONArray("hazards")
        return List(list.length()) { i ->
            val h = list.getJSONObject(i)
            Hazard(h.getString("id"), h.getDouble("lat"), h.getDouble("lon"),
                h.getString("label"), h.getString("status"), h.getInt("reports"),
                h.getDouble("confidence"))
        }
    }
}
