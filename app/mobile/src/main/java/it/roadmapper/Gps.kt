package it.roadmapper

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow

fun Context.hasGpsPermission() =
    checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

data class Gps(val status: String, val fix: Fix? = null)

fun Application.gpsUpdates() = callbackFlow {
    if (!hasGpsPermission()) {
        trySend(Gps("Precise location unavailable. Motion only."))
        close()
        return@callbackFlow
    }
    val manager = getSystemService(LocationManager::class.java)
    val provider = LocationManager.GPS_PROVIDER
    val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val fix = Fix(location.latitude, location.longitude, location.accuracy,
                location.elapsedRealtimeNanos / 1_000_000)
            trySend(Gps("GPS", fix))
        }
        override fun onProviderDisabled(provider: String) { trySend(Gps("GPS is off")) }
        override fun onProviderEnabled(provider: String) { trySend(Gps("Waiting for GPS")) }
        @Deprecated("Required on Android 8 and 9")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }
    try {
        trySend(Gps(if (manager.isProviderEnabled(provider)) "Waiting for GPS" else "GPS is off"))
        manager.requestLocationUpdates(provider, 1000L, 0f, listener, Looper.getMainLooper())
    } catch (_: SecurityException) {
        trySend(Gps("Precise location unavailable. Motion only."))
        close()
    } catch (_: IllegalArgumentException) {
        trySend(Gps("No GPS provider. Motion only."))
        close()
    }
    awaitClose { manager.removeUpdates(listener) }
}
