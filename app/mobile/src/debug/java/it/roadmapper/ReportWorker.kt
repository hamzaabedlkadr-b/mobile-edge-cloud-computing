package it.roadmapper

import android.content.Context
import androidx.work.*
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.util.concurrent.TimeUnit

internal class ReportWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getString("id") ?: return Result.failure()
        val store = ReportDatabase.get(applicationContext).reports()
        return if (deliver(store, id)) Result.success() else Result.retry()
    }

    companion object {
        fun schedule(context: Context, id: String) {
            val request = OneTimeWorkRequestBuilder<ReportWorker>()
                .setInputData(workDataOf("id" to id))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("replay-$id", ExistingWorkPolicy.KEEP, request)
        }
    }
}

/** A lost response can repeat the HTTP request. The event UUID stays the same. */
internal suspend fun deliver(
    store: ReportStore, id: String,
    send: suspend (ReviewedPhoto, Candidate) -> Receipt = { photo, event ->
        LocalEdge.health()
        val prediction = LocalEdge.infer(photo)
        LocalEdge.report(photo, event, prediction)
    }
): Boolean {
    val row = store.find(id) ?: return true
    if (row.state != "Queued") return true
    try {
        val receipt = send(store.photo(id), row.event())
        store.delivered(id, receipt)
        return true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        val retry = when (e) {
            is ServiceError -> e.code in listOf(408, 429) || e.code in 500..599
            is IOException -> true
            else -> false
        }
        val reason = when (e) {
            is ServiceError -> "HTTP ${e.code}"
            is NoDetection -> "No detection. No report sent."
            is IOException -> "Waiting for local service"
            else -> "Check saved photo and edge configuration"
        }
        store.recordError(id, if (retry) "Queued" else "Failed", reason)
        return !retry
    }
}
