package it.roadmapper

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.*
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal data class Run(val result: Prediction, val trial: Trial, val recorded: Boolean)

internal class Offloader(
    private val context: Context,
    private val edge: HazardService? = projectEdge,
    private val cloud: HazardService = Cloud,
    private val signedIn: () -> Boolean = { currentAccount() != null },
    private val uplink: () -> Double? = {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        manager.getNetworkCapabilities(manager.activeNetwork)?.let {
            // Android's advertised upstream capacity is an estimate, not measured goodput.
            it.linkUpstreamBandwidthKbps.takeIf { kbps -> kbps > 0 }?.div(1000.0) ?: 10.0
        }
    },
    private val local: suspend (ReviewedPhoto) -> Prediction = { PhoneDetector.infer(context, it) },
    private val record: suspend (Trial) -> Unit = { TrialLog.append(context, it) }
) {
    private val imageId = UUID.randomUUID().toString()
    private val repeats = mutableMapOf<Tier?, Int>()
    private val estimates = ConcurrentHashMap(mapOf(Tier.Phone to 200.0, Tier.Edge to 20.0, Tier.Cloud to 15.0))
    private val rtts = ConcurrentHashMap(mapOf(Tier.Edge to 10.0, Tier.Cloud to 60.0))

    private fun since(start: Long) = (SystemClock.elapsedRealtimeNanos() - start) / 1e6

    private suspend fun available(tier: Tier, service: HazardService, speed: Double): Remote? {
        val start = SystemClock.elapsedRealtimeNanos()
        return try {
            val health = service.probe()
            val latency = since(start)
            rtts[tier] = latency
            if (health.queued >= health.capacity) null
            else Remote(speed, latency, estimates.getValue(tier) * (1 + health.queued))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    suspend fun run(photo: ReviewedPhoto, requested: Tier?, deadline: Int, truth: String): Run {
        val start = SystemClock.elapsedRealtimeNanos()
        val phone = estimates.getValue(Tier.Phone)
        val speed = if (requested == Tier.Phone) null else uplink()
        val remotes = buildMap<Tier, Remote> {
            if (requested != null && requested != Tier.Phone) {
                if (requested == Tier.Edge) requireNotNull(edge)
                put(requested, Remote(speed ?: 10.0, rtts.getValue(requested), estimates.getValue(requested)))
            } else if (requested == null && phone > deadline && speed != null && signedIn()) {
                coroutineScope {
                    val edgeProbe = edge?.let { async { available(Tier.Edge, it, speed) } }
                    val cloudProbe = async { available(Tier.Cloud, cloud, speed) }
                    edgeProbe?.await()?.let { put(Tier.Edge, it) }
                    cloudProbe.await()?.let { put(Tier.Cloud, it) }
                }
            }
        }
        val probeMs = since(start)
        val decision = chooseTier(photo.sizeBytes, deadline, phone, remotes[Tier.Edge], remotes[Tier.Cloud], requested)
        val tier = decision.tier
        val repeat = repeats.getOrDefault(requested, 0) + 1
        repeats[requested] = repeat
        var outcome = "ok"
        fun trial(result: Prediction?) = Trial(imageId, repeat, truth, requested, decision, remotes[tier],
            photo.sizeBytes, result, since(start), outcome, probeMs, Build.HARDWARE in setOf("ranchu", "goldfish"))
        suspend fun save(row: Trial): Boolean = try {
            record(row)
            true
        } catch (_: IOException) {
            false
        }
        val prediction = try {
            if (tier == Tier.Phone) local(photo)
            else {
                val service = if (tier == Tier.Cloud) cloud else requireNotNull(edge)
                try {
                    service.infer(photo)
                } catch (e: IOException) {
                    when {
                        e is SignInRequired -> throw e
                        e is ServiceError && e.code == 503 -> outcome = "fallback_503"
                        e is ServiceError || requested != null -> throw e
                        else -> outcome = "fallback_network"
                    }
                    currentCoroutineContext().ensureActive()
                    local(photo)
                }
            }
        } catch (e: Exception) {
            outcome = when (e) {
                is CancellationException -> "cancelled"
                is SignInRequired -> "signed_out"
                is ServiceError -> "http_${e.code}"
                else -> "failed"
            }
            val row = trial(null)
            withContext(NonCancellable) { save(row) }
            throw e
        }
        val row = trial(prediction)
        if (outcome == "ok" && prediction.forwardedBy == null) {
            val measured = if (tier == Tier.Phone) prediction.elapsedMs.toDouble() else prediction.inferenceMs
            estimates[tier] = estimates.getValue(tier) * .5 + measured * .5
        }
        return Run(prediction, row, save(row))
    }
}
