package com.kukifyjeff.safepatrol.data.db

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kukifyjeff.safepatrol.AppDatabase
import com.kukifyjeff.safepatrol.data.db.entities.InspectionRecordEntity
import com.kukifyjeff.safepatrol.data.db.entities.InspectionRecordItemEntity
import com.kukifyjeff.safepatrol.data.db.entities.InspectionSessionEntity
import com.kukifyjeff.safepatrol.data.db.entities.RouteEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class InspectionRetentionTest {
    @Test
    fun deletesOnlyRecordsOlderThan180DaysAndTheirItems() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val dao = db.inspectionDao()
            db.routeDao().upsertAll(listOf(RouteEntity("route", "route", null)))
            val now = TimeUnit.DAYS.toMillis(200)
            val cutoff = now - TimeUnit.DAYS.toMillis(180)
            val sessionId = dao.insertSession(InspectionSessionEntity(
                routeId = "route", routeName = "route", operatorId = "op", shiftId = "S1",
                startTime = now - TimeUnit.DAYS.toMillis(190)
            ))
            val emptyOldSessionId = dao.insertSession(InspectionSessionEntity(
                routeId = "route", routeName = "route", operatorId = "op", shiftId = "S1",
                startTime = now - TimeUnit.DAYS.toMillis(190)
            ))
            val emptyRecentSessionId = dao.insertSession(InspectionSessionEntity(
                routeId = "route", routeName = "route", operatorId = "op", shiftId = "S1",
                startTime = now
            ))
            suspend fun record(timestamp: Long, itemId: String): Long {
                val id = dao.insertRecord(InspectionRecordEntity(
                    sessionId = sessionId, pointId = "point", slotIndex = 1, timestamp = timestamp
                ))
                dao.insertItem(InspectionRecordItemEntity(
                    recordId = id, equipmentId = "equipment", itemId = itemId,
                    slotIndex = 1, value = "1", abnormal = false
                ))
                return id
            }
            val expiredId = record(cutoff - 1, "expired")
            val boundaryId = record(cutoff, "boundary")
            val recentId = record(now, "recent")

            assertEquals(1, InspectionRetention.deleteExpiredRecords(db, now))
            assertEquals(listOf(boundaryId, recentId),
                dao.getRecordsForPoint(sessionId, "point").map { it.recordId }.sorted())
            assertEquals(emptyList<InspectionRecordItemEntity>(), dao.getItemsForRecordIds(listOf(expiredId)))
            assertNull(dao.getLastRecordItemForItem("expired"))
            assertNotNull(dao.getLastRecordItemForItem("boundary"))
            assertNotNull(dao.getSessionById(sessionId))
            assertNull(dao.getSessionById(emptyOldSessionId))
            assertNotNull(dao.getSessionById(emptyRecentSessionId))
            assertEquals(1, db.routeDao().countRoutes())
            assertEquals(0, InspectionRetention.deleteExpiredRecords(db, now))
        } finally {
            db.close()
        }
    }
}
