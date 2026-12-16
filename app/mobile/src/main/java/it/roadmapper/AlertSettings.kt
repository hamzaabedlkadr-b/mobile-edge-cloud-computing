package it.roadmapper

import android.Manifest
import android.app.Application
import android.content.SharedPreferences
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.google.firebase.FirebaseApp
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun AlertSettings() {
    val app = LocalContext.current.applicationContext as Application
    val prefs = remember { app.alertPrefs() }
    var status by remember { mutableStateOf("") }
    var enabled by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var locating by remember { mutableStateOf(false) }
    var next by remember { mutableStateOf("") }
    fun update() {
        enabled = app.desiredTopics().isNotEmpty()
        status = listOfNotNull(prefs.getString("area", null), prefs.getString("sync", "Alerts off"))
            .filter { it.isNotEmpty() }.joinToString(" · ")
    }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> update() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        update()
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    LifecycleResumeEffect(app) {
        app.createAlertChannel()
        onPauseOrDispose { locating = false }
    }
    val gps = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (app.hasGpsPermission()) locating = true else message = "Precise location permission is required."
    }
    fun act(action: String) {
        message = ""
        when (action) {
            "test" -> message = if (HazardAlerts.show(app, "local-test", "Road Mapper test",
                "Sample pothole near the Rome replay point. Tap to open Map.", true))
                "Local notification posted." else "Allow notifications in Android settings."
            "rome" -> app.setArea(alertTopics(replayFix.lat, replayFix.lon), "Rome replay")
            "gps" -> if (app.hasGpsPermission()) locating = true else
                gps.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) act(next) else message = "Notifications are off. Allow them in Android settings."
    }
    fun request(action: String) {
        next = action
        if (app.alertsAllowed()) act(action)
        else if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        else message = "Allow notifications in Android settings."
    }
    LaunchedEffect(locating) {
        if (locating) {
            val fix = withTimeoutOrNull(20000) {
                app.gpsUpdates().mapNotNull { it.fixAt(SystemClock.elapsedRealtime()) }.firstOrNull()
            }
            if (fix != null) app.setArea(alertTopics(fix.lat, fix.lon), "Selected GPS area")
            else message = "No fresh GPS fix. Try outside with location enabled."
            locating = false
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Nearby alerts", style = MaterialTheme.typography.headlineSmall)
        Text(status, color = MaterialTheme.colorScheme.primary)
        Text("Subscribe to confirmed hazards in one area and its eight neighboring cells. Firebase receives approximate area codes. Select again to change area.")
        if (FirebaseApp.getApps(app).isNotEmpty()) {
            Button(onClick = { request("rome") }, enabled = !locating) { Text("Use Rome replay area") }
            OutlinedButton(onClick = { request("gps") }, enabled = !locating) {
                Text(if (locating) "Waiting for GPS…" else "Use current GPS area")
            }
            if (enabled) TextButton(onClick = {
                locating = false
                message = ""
                app.setArea(emptySet(), "")
            }) { Text("Turn off alerts") }
        } else Text("Firebase configuration missing. Local testing is available.")
        HorizontalDivider()
        Text("Check this device", style = MaterialTheme.typography.titleMedium)
        Text("The test stays on this device and does not subscribe you.")
        OutlinedButton(onClick = { request("test") }) { Text("Test notification") }
        if (message.isNotBlank()) Text(message)
    }
}
