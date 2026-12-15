package it.roadmapper

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow
import java.io.ByteArrayOutputStream
import java.util.UUID

@Entity(tableName = "replay_reports")
internal data class ReplayReport(
    @PrimaryKey val id: String,
    val timestamp: Long,
    val acceleration: Float,
    val state: String = "Queued",
    val attempts: Int = 0,
    val hazardId: String? = null,
    val detail: String? = null
) {
    fun event() = Candidate(UUID.fromString(id), timestamp, acceleration, replayFix, true)
}

// Separate rows keep individual cursor reads small, even for an 8 MiB JPEG.
@Entity(tableName = "reviewed_parts", primaryKeys = ["reportId", "part"],
    foreignKeys = [ForeignKey(entity = ReplayReport::class, parentColumns = ["id"],
        childColumns = ["reportId"], onDelete = ForeignKey.CASCADE)])
internal data class PhotoPart(val reportId: String, val part: Int, val jpeg: ByteArray)

@Dao
internal abstract class ReportStore {
    @Query("SELECT * FROM replay_reports ORDER BY timestamp DESC")
    abstract fun observe(): Flow<List<ReplayReport>>

    @Query("SELECT * FROM replay_reports WHERE id = :id")
    abstract suspend fun find(id: String): ReplayReport?

    @Query("SELECT id FROM replay_reports WHERE state = 'Queued'")
    abstract suspend fun pending(): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insert(report: ReplayReport): Long

    @Insert
    protected abstract suspend fun insertPart(part: PhotoPart)

    @Query("SELECT jpeg FROM reviewed_parts WHERE reportId = :id ORDER BY part")
    abstract suspend fun parts(id: String): List<ByteArray>

    @Query("DELETE FROM reviewed_parts WHERE reportId = :id")
    protected abstract suspend fun removePhoto(id: String)

    @Query("UPDATE replay_reports SET state='Sent', hazardId=:hazard, detail=:detail WHERE id=:id")
    protected abstract suspend fun markSent(id: String, hazard: String, detail: String)

    @Query("UPDATE replay_reports SET attempts=attempts+1, state=:state, detail=:detail WHERE id=:id AND state='Queued'")
    abstract suspend fun recordError(id: String, state: String, detail: String)

    @Query("DELETE FROM replay_reports WHERE id=:id AND state='Failed'")
    abstract suspend fun discardFailed(id: String)

    @Transaction
    open suspend fun save(event: Candidate, photo: ReviewedPhoto): Boolean {
        require(event.simulated && event.position == replayFix)
        val id = event.id.toString()
        if (insert(ReplayReport(id, event.timestampMs, event.acceleration)) == -1L) return false
        val bytes = photo.jpeg()
        val block = 256 * 1024
        for (start in bytes.indices step block) {
            insertPart(PhotoPart(id, start / block, bytes.copyOfRange(start, minOf(bytes.size, start + block))))
        }
        return true
    }

    @Transaction
    open suspend fun delivered(id: String, receipt: Receipt) {
        markSent(id, receipt.hazardId, receipt.status)
        removePhoto(id)
    }

    suspend fun photo(id: String): ReviewedPhoto {
        val stream = ByteArrayOutputStream()
        parts(id).forEach { stream.write(it) }
        return ReviewedPhoto.restore(stream.toByteArray())
    }
}

@Database(entities = [ReplayReport::class, PhotoPart::class], version = 1)
internal abstract class ReportDatabase : RoomDatabase() {
    abstract fun reports(): ReportStore

    companion object {
        @Volatile private var instance: ReportDatabase? = null
        fun get(context: Context): ReportDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, ReportDatabase::class.java,
                "replay-reports.db").build().also { instance = it }
        }
    }
}
