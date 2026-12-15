package it.roadmapper

import android.graphics.Bitmap
import android.graphics.Color
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.IOException
import java.util.UUID

class ReportStoreTest {
    private suspend fun ReportDatabase.withDb(block: suspend (ReportDatabase) -> Unit) {
        try { block(this) } finally { close() }
    }
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun replay() = Candidate(UUID.randomUUID(), System.currentTimeMillis(), 8.6f, replayFix, true)
    private suspend fun photo(): ReviewedPhoto {
        val bitmap = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.GRAY)
        return ReviewedPhoto.Preview.scan(bitmap).approve()
    }

    @Test fun reopenAfterOfflineAndLostResponse() = runBlocking {
        val name = "test-${UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(context, ReportDatabase::class.java, name).build()
        val candidate = replay()
        val id = candidate.id.toString()
        val approved = photo()
        try {
            open().withDb { db ->
                val store = db.reports()
                assertTrue(store.save(candidate, approved))
                assertFalse(store.save(candidate, approved))
                assertFalse(deliver(store, id) { _, _ -> throw IOException("offline") })
            }
            open().withDb { db ->
                val store = db.reports()
                assertEquals(listOf(id), store.pending())
                val received = mutableSetOf<UUID>()
                assertFalse(deliver(store, id) { image, event ->
                    assertArrayEquals(approved.jpeg(), image.jpeg())
                    assertEquals(candidate, event)
                    received.add(event.id)
                    throw IOException("acknowledgement lost")
                })
                assertEquals(2, store.find(id)!!.attempts)
                assertTrue(deliver(store, id) { _, event ->
                    assertFalse(received.add(event.id))
                    Receipt(false, "hazard", "pending")
                })
                assertTrue(deliver(store, id) { _, _ -> error("already delivered") })
                assertEquals("Sent", store.find(id)!!.state)
                assertTrue(store.parts(id).isEmpty())
                assertFalse(store.save(candidate, approved))
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test fun rejectLiveRetryBusyAndDiscardInvalid() = runBlocking {
        Room.inMemoryDatabaseBuilder(context, ReportDatabase::class.java).build().withDb { db ->
            val store = db.reports()
            val candidate = replay()
            val id = candidate.id.toString()
            val approved = photo()
            assertTrue(runCatching { store.save(candidate.copy(simulated = false), approved) }
                .exceptionOrNull() is IllegalArgumentException)
            assertTrue(store.save(candidate, approved))
            assertFalse(deliver(store, id) { _, _ -> throw ServiceError(503) })
            assertTrue(deliver(store, id) { _, _ -> throw ServiceError(400) })
            assertEquals("Failed", store.find(id)!!.state)
            store.discardFailed(id)
            assertTrue(store.parts(id).isEmpty())
        }
    }

    @Test fun seedDisconnectedDevice() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("seedOffline") == "true")
        runBlocking {
            val store = ReportDatabase.get(context).reports()
            val candidate = replay()
            assertTrue(store.save(candidate, photo()))
            ReportWorker.schedule(context, candidate.id.toString())
            assertTrue(store.pending().contains(candidate.id.toString()))
        }
    }
}
