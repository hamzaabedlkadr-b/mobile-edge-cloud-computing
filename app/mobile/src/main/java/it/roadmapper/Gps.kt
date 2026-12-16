package it.roadmapper

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow

fun Context.hasGpsPermission() =
    checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

data class Gps(val status: String = "Waiting for GPS", val history: FixWindow = FixWindow()) {
    fun fixAt(ms: Long) = history.at(ms)?.fix
    fun describe(ms: Long) = history.describe(ms, status)
}

fun Application.gpsUpdates() = callbackFlow {
    if (!hasGpsPermission()) {
        trySend(Gps("Precise location unavailable. Motion only."))
        close()
        return@callbackFlow
    }
    val manager = getSystemService(LocationManager::class.java)
    val providers = buildList {
        add(LocationManager.GPS_PROVIDER)
        if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
    }
    val listeners = mutableListOf<LocationListener>()
    val enabled = mutableSetOf<String>()
    var history = FixWindow()
    fun publish() {
        val message = when {
            listeners.isEmpty() -> "No location provider available. Motion only."
            enabled.isEmpty() -> "Location is off. Enable it in Android settings."
            else -> "Waiting for GPS · try an open area"
        }
        trySend(Gps(message, history))
    }
    for (source in providers) {
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (source !in enabled) return
                val fix = Fix(location.latitude, location.longitude, location.accuracy,
                    location.elapsedRealtimeNanos / 1_000_000)
                history = history.add(Reading(source, fix))
                publish()
            }
            override fun onProviderDisabled(provider: String) {
                enabled.remove(source)
                history = history.without(source)
                publish()
            }
            override fun onProviderEnabled(provider: String) {
                enabled.add(source)
                publish()
            }
            @Deprecated("Required on Android 8 and 9")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
        try {
            val active = manager.isProviderEnabled(source)
            manager.requestLocationUpdates(source, 1000L, 0f, listener, Looper.getMainLooper())
            listeners.add(listener)
            if (active) enabled.add(source)
        } catch (_: IllegalArgumentException) {
            // Some devices omit a provider.
        } catch (_: SecurityException) {
            // A restricted provider must not disable the other sources.
        }
    }
    publish()
    awaitClose { listeners.forEach { manager.removeUpdates(it) } }
}
