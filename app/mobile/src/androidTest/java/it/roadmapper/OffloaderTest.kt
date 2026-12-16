package it.roadmapper

import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

class OffloaderTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val photo = ReviewedPhoto.restore(byteArrayOf(-1, -40, -1, -39))
    private val rows = mutableListOf<Trial>()
    private val phone = Prediction("phone", "phone_int8", null, null, 2.0, 40, null)

    // No requests leave the process. Exercise the actual multipart writer and parser.
    private class Response(url: URL, val status: Int, val json: String) : HttpURLConnection(url) {
        val body = ByteArrayOutputStream()
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getOutputStream() = body
        override fun getInputStream() = json.byteInputStream()
        override fun getResponseCode(): Int {
            if (status == 0) throw IOException("Offline")
            return status
        }
    }

    private val calls = mutableListOf<Response>()
    private fun service(tier: Tier, full: Boolean = false, code: Int = 200, forwarded: Boolean = false): HazardService {
        val role = tier.name.lowercase()
        val node = if (forwarded) "cloud" else role
        val via = if (forwarded) "\"edge\"" else "null"
        return HazardService("https://$role.invalid", tier, { "test-only" }) { url ->
            val response = when (url.path) {
                "/health" -> Response(url, 200, """{"role":"$role","node":"$role","model":"detector","status":"ok","queue_length":${if (full) 8 else 0},"queue_capacity":8}""")
                "/v1/infer" -> Response(url, code, """{"model":"detector","node":"$node","label":"pothole","confidence":0.9,"infer_ms":5,"forwarded_by":$via}""")
                "/v1/reports" -> Response(url, 201, """{"created":true,"hazard":{"id":"a","status":"pending"}}""")
                "/v1/hazards" -> Response(url, 200, """{"hazards":[]}""")
                else -> error("Unexpected URL")
            }
            synchronized(calls) { calls.add(response) }
            response
        }
    }

    private fun runner(edge: HazardService?, cloud: HazardService, speed: Double? = 10.0) =
        Offloader(context, edge, cloud, { true }, { speed }, { phone }, { rows.add(it) })

    @Test fun autoUsesAuthenticatedEdgeWhenCloudIsFull() {
        runBlocking {
            val edge = service(Tier.Edge)
            val r = runner(edge, service(Tier.Cloud, full = true)).run(photo, null, 100, "pothole")
            assertEquals(Tier.Edge, r.trial.decision.tier)
            assertEquals("edge", r.result.node)
            val event = Candidate(UUID.randomUUID(), 100, 8f, replayFix, false)
            assertTrue(edge.report(photo, event, r.result).created)
            assertTrue(edge.hazards().isEmpty())
            assertEquals(5, calls.size)
            for (call in calls) {
                assertFalse(call.instanceFollowRedirects)
                if (call.url.path == "/health") assertNull(call.getRequestProperty("Authorization"))
                else assertEquals("Bearer test-only", call.getRequestProperty("Authorization"))
            }
            assertTrue(calls.single { it.url.path == "/v1/reports" }.body.toString().contains(event.id.toString()))
            assertTrue(calls.single { it.url.path == "/v1/infer" }.body.toString().contains("name=\"image\""))
        }
    }

    @Test fun autoCloudAndLocalOnlyCases() {
        runBlocking {
            val cloud = service(Tier.Cloud)
            assertEquals("cloud", runner(null, cloud).run(photo, null, 100, "unknown").result.node)
            calls.clear()
            assertEquals(phone, runner(null, cloud, null).run(photo, null, 100, "unknown").result)
            assertEquals(phone, runner(null, cloud).run(photo, null, 500, "unknown").result)
            assertTrue(calls.isEmpty())
        }
    }

    @Test fun recordsFallbackAndFailedAuthSeparately() {
        runBlocking {
            for (code in listOf(0, 503)) {
                val r = runner(null, service(Tier.Cloud, code = code)).run(photo, null, 100, "none")
                assertEquals(phone, r.result)
                assertEquals(Tier.Cloud, r.trial.decision.tier)
                assertTrue(r.trial.outcome.startsWith("fallback_"))
            }
            val denied = runner(null, service(Tier.Cloud, code = 401))
            assertTrue(runCatching { denied.run(photo, null, 100, "none") }.exceptionOrNull() is ServiceError)
            assertEquals("http_401", rows.last().outcome)
            assertNull(rows.last().prediction)
        }
    }

    @Test fun exportsPairedTrialsWithoutSecretsAndDistinguishesForwarding() {
        val dir = File(context.cacheDir, UUID.randomUUID().toString()).apply { mkdir() }
        val isolated = object : ContextWrapper(context) {
            override fun getNoBackupFilesDir() = dir
        }
        runBlocking {
            val runner = runner(service(Tier.Edge, forwarded = true), service(Tier.Cloud))
            for (tier in Tier.entries) runner.run(photo, tier, 100, "none")
            assertEquals(1, rows.map { it.imageId }.distinct().size)
            assertTrue(rows.all { it.repeat == 1 })
            rows.forEach { TrialLog.append(isolated, it) }
            val out = ByteArrayOutputStream()
            TrialLog.export(isolated, out)
            val csv = out.toString()
            assertFalse(csv.contains("test-only"))
            val lines = csv.trim().lines()
            assertEquals(4, lines.size)
            val fields = lines.first().split(",").zip(lines[2].split(",")).toMap()
            assertEquals("edge", fields["selected"])
            assertEquals("cloud", fields["tier"])
            assertEquals("edge", fields["forwarded_by"])
            assertEquals("4", fields["bytes_sent"])
            assertEquals("0", lines[1].split(",")[5])
            TrialLog.clear(isolated)
            out.reset()
            TrialLog.export(isolated, out)
            assertEquals(Trial.HEADER, out.toString().trim())
        }
    }

    @Test fun nearbyUsesFreshLocationOnlyWithAuthenticatedService() {
        runBlocking {
            val cloud = service(Tier.Cloud)
            val fix = Fix(45.1, 9.2, 5f, android.os.SystemClock.elapsedRealtime())
            cloud.hazards(fix)
            assertEquals("lat=45.1&lon=9.2&radius_m=1000", calls.single().url.query)
            assertEquals("Bearer test-only", calls.single().getRequestProperty("Authorization"))
            for (bad in listOf(fix.copy(elapsedMs = fix.elapsedMs - 3001), fix.copy(accuracyM = 16f))) {
                assertTrue(runCatching { cloud.hazards(bad) }.exceptionOrNull() is IllegalArgumentException)
            }
            assertTrue(runCatching { LocalEdge.hazards(fix) }.exceptionOrNull() is IllegalArgumentException)
            assertEquals(1, calls.size)
        }
    }

    @Test fun rejectsUnsafeOrigins() {
        for (origin in listOf("http://edge.invalid", "https://user@edge.invalid", "https://edge.invalid/path")) {
            assertThrows(IllegalArgumentException::class.java) { HazardService(origin, Tier.Edge) }
        }
    }
}
