package it.roadmapper

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.*
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import java.util.concurrent.TimeUnit

internal const val CHANNEL = "road_hazards"
internal fun Context.alertPrefs() = getSharedPreferences("hazard-alerts", Context.MODE_PRIVATE)
internal fun Context.desiredTopics() = alertPrefs().getStringSet("wanted", emptySet()).orEmpty().toSet()

internal fun Context.alertsAllowed(): Boolean {
    val manager = getSystemService(NotificationManager::class.java)
    return (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED) && manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
}

internal fun Context.createAlertChannel() {
    getSystemService(NotificationManager::class.java).createNotificationChannel(
        NotificationChannel(CHANNEL, "Nearby road hazards", NotificationManager.IMPORTANCE_DEFAULT))
}

internal fun Context.setArea(topics: Set<String>, description: String) {
    alertPrefs().edit().putStringSet("wanted", topics).putString("area", description)
        .putString("sync", if (topics.isEmpty()) "Turning alerts off…" else "Connecting to Firebase…").apply()
    scheduleAreaSync()
}

internal fun Context.scheduleAreaSync() {
    if (FirebaseApp.getApps(this).isEmpty()) return
    val job = OneTimeWorkRequestBuilder<AreaWorker>()
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS).build()
    WorkManager.getInstance(this).enqueueUniqueWork("hazard-area", ExistingWorkPolicy.REPLACE, job)
}

class AreaWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val prefs = ctx.alertPrefs()
        val wanted = ctx.desiredTopics()
        val known = prefs.getStringSet("known", emptySet()).orEmpty().toSet()
        if (FirebaseApp.getApps(ctx).isEmpty()) return Result.success()
        return try {
            val client = FirebaseMessaging.getInstance()
            client.isAutoInitEnabled = wanted.isNotEmpty()
            // Keep a superset until all operations succeed so an interrupted update can be undone.
            prefs.edit().putStringSet("known", known + wanted).commit()
            val changes = (known - wanted).map { client.unsubscribeFromTopic(it) } +
                wanted.map { client.subscribeToTopic(it) }
            changes.forEach { it.await() }
            val status = if (wanted.isEmpty()) "Alerts off" else "Subscribed to ${wanted.size} cells"
            prefs.edit().putStringSet("known", wanted).putString("sync", status).apply()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            prefs.edit().putString("sync", "Firebase unavailable. Will retry.").apply()
            Result.retry()
        }
    }
}

internal object HazardAlerts {
    @Synchronized
    fun show(context: Context, key: String, title: String, body: String, test: Boolean = false): Boolean {
        context.createAlertChannel()
        if (!context.alertsAllowed()) return false
        val prefs = context.alertPrefs()
        val seen = prefs.getStringSet("seen", emptySet()).orEmpty()
        if (!test && key in seen) return false
        val intent = Intent(context, MainActivity::class.java).putExtra("showMap", true)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val tap = PendingIntent.getActivity(context, 1, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_hazard).setContentTitle(title.take(90)).setContentText(body.take(160))
            .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(tap)
            .setAutoCancel(true).setOnlyAlertOnce(!test).build()
        try {
            context.getSystemService(NotificationManager::class.java).notify(key, 1, notification)
        } catch (_: SecurityException) { return false }
        if (!test) prefs.edit().putStringSet("seen", seen.toList().takeLast(199).toSet() + key).apply()
        return true
    }

    fun receive(context: Context, source: String?, data: Map<String, String>, messageId: String?,
                title: String? = null, body: String? = null): Boolean {
        if (!acceptsAlert(context.desiredTopics(), source, data["status"],
                data["lat"] ?: data["latitude"], data["lon"] ?: data["longitude"])) return false
        val id = data["hazard_id"] ?: data["hazardId"] ?: data["id"] ?: messageId ?: return false
        val label = data["label"]?.replace('_', ' ') ?: "road hazard"
        return show(context, id, title ?: "Nearby hazard confirmed", body ?: "Reported nearby: $label")
    }
}

class HazardMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        if (desiredTopics().isNotEmpty()) scheduleAreaSync()
    }

    override fun onMessageReceived(message: RemoteMessage) {
        HazardAlerts.receive(this, message.from, message.data, message.messageId,
            message.notification?.title, message.notification?.body)
    }
}
