package it.roadmapper

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable

@Composable
internal fun PhotoActions(photo: ReviewedPhoto, event: Candidate?) {
    Text("Local preview only. Leaving this screen discards the photo.")
}

@Composable
internal fun RecoverReports() = Unit

@Composable
internal fun ReportSummary() = Unit

internal suspend fun fetchHazards(): List<Hazard> = emptyList()
internal const val edgeAvailable = false
