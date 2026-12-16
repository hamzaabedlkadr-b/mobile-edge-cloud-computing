package it.roadmapper

import android.app.Application
import android.os.SystemClock
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlin.math.sqrt

enum class Network { Online, Offline, Busy }

data class Scenario(
    val sizeKb: Int = 100,
    val deadline: Int = 150,
    val forced: Tier? = null,
    val network: Network = Network.Online
) {
    fun decision(): Decision {
        val connected = network != Network.Offline
        return chooseTier(sizeKb * 1000, deadline, 200.0,
            Remote(10.0, 10.0, 20.0).takeIf { connected },
            Remote(20.0, 60.0, 15.0).takeIf { connected },
            forced, if (network == Network.Busy && forced != Tier.Phone) 503 else null)
    }
}

data class Trace(val samples: List<Float> = emptyList(), val count: Int = 0, val source: String = "Idle",
    val gps: String = "GPS inactive", val last: Candidate? = null, val lastGpsIssue: String? = null)

private fun SensorManager.motion(sensor: Sensor) = callbackFlow {
    val listener = object : SensorEventListener {
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        override fun onSensorChanged(event: SensorEvent) {
            val (x, y, z) = event.values
            trySend(event.timestamp / 1_000_000 to sqrt(x*x + y*y + z*z))
        }
    }
    if (!registerListener(listener, sensor, 50_000)) close()
    awaitClose { unregisterListener(listener) }
}

class RoadModel(app: Application) : AndroidViewModel(app) {
    private val sensors = app.getSystemService(SensorManager::class.java)
    private val scenarioState = MutableStateFlow(Scenario())
    val scenario = scenarioState.asStateFlow()
    fun configure(value: Scenario) { scenarioState.value = value }

    private val traceState = MutableStateFlow(Trace())
    val trace = traceState.asStateFlow()
    private val appContext = app
    private var job: Job? = null

    fun stop() {
        job?.cancel()
        job = null
        traceState.update { it.copy(source = "Stopped", gps = "GPS inactive") }
    }

    fun start(replay: Boolean) {
        stop()
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        if (!replay && sensor == null) {
            traceState.value = Trace(source = "Sensor unavailable. Try replay.")
            return
        }
        val stream = if (replay) flow {
            replaySamples().forEach { sample ->
                emit(sample)
                delay(50)
            }
        } else sensors.motion(requireNotNull(sensor))
        traceState.value = Trace(source = if (replay) "Replay" else "Live")
        job = viewModelScope.launch {
            val trip = Trip(replay)
            var gps = Gps()
            val updates = if (replay) null else launch {
                launch { appContext.gpsUpdates().collect { gps = it } }
                while (true) {
                    val status = gps.describe(SystemClock.elapsedRealtime())
                    traceState.update { it.copy(gps = status) }
                    delay(500)
                }
            }
            val start = System.currentTimeMillis() - if (replay) 0L else SystemClock.elapsedRealtime()
            stream.collect { (ms, value) ->
                val fix = if (replay) replayFix else gps.fixAt(ms)
                val candidate = trip.sample(ms, start + ms, value, fix)
                traceState.update {
                    it.copy(samples = (it.samples + value).takeLast(80),
                        count = it.count + if (candidate == null) 0 else 1,
                        gps = if (replay) "Simulated GPS" else it.gps, last = candidate ?: it.last,
                        lastGpsIssue = when {
                            candidate == null -> it.lastGpsIssue
                            replay || candidate.position != null -> null
                            else -> gps.describe(ms)
                        })
                }
            }
            updates?.cancel()
            traceState.update { it.copy(source = if (replay) "Replay complete" else "Sensor unavailable",
                gps = if (replay) "Simulated GPS" else "GPS inactive") }
        }
    }
}
