package com.kukifyjeff.safepatrol.ui.main

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kukifyjeff.safepatrol.AppDatabase
import com.kukifyjeff.safepatrol.data.db.entities.CheckItemEntity
import com.kukifyjeff.safepatrol.data.db.entities.EquipmentEntity
import com.kukifyjeff.safepatrol.data.db.entities.InspectionRecordEntity
import com.kukifyjeff.safepatrol.data.db.entities.InspectionSessionEntity
import com.kukifyjeff.safepatrol.data.db.entities.PointEntity
import com.kukifyjeff.safepatrol.data.db.entities.RouteEntity
import com.kukifyjeff.safepatrol.utils.ShiftUtils
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZonedDateTime
import java.util.Collections
import java.util.concurrent.Executor

@RunWith(AndroidJUnit4::class)
class PointStatusRepositoryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun aggregatesRoutePointsAndRespectsWindowAndFutureRecords() = runBlocking {
        val queries = Collections.synchronizedList(mutableListOf<String>())
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .setQueryCallback({ sql, _ -> queries.add(sql) }, Executor { it.run() })
            .build()
        try {
            db.routeDao().upsertAll(listOf(RouteEntity("route", "route", null), RouteEntity("other", "other", null)))
            val points = (0 until 36).map { PointEntity("p$it", "point$it", "", "route", "tag$it") }
            db.pointDao().upsertAll(points + PointEntity("other", "other", "", "other", "other"))
            val equipments = (0 until 35).map { EquipmentEntity("e$it", "equipment", "p$it") }
            db.equipmentDao().upsertAll(equipments)
            db.checkItemDao().upsertAll(equipments.flatMapIndexed { index, equipment ->
                (0 until 10).map {
                    CheckItemEntity("i$index-$it", equipment.equipmentId, "item", "BOOLEAN",
                        null, true, false, null, null, when (index) {
                            1 -> 4
                            2 -> 8
                            3 -> if (it == 0) 1 else 4
                            else -> if (it == 0) 2 else 4
                        })
                }
            })
            val session = db.inspectionDao().insertSession(InspectionSessionEntity(
                routeId = "route", routeName = "route", operatorId = "op", shiftId = "S1"
            ))
            val now = ZonedDateTime.parse("2026-12-01T10:30:00+08:00[Asia/Shanghai]")
            val nowMs = now.toInstant().toEpochMilli()
            val window = ShiftUtils.currentShiftWindowMillis(now)
            suspend fun record(point: String, slot: Int, timestamp: Long) {
                db.inspectionDao().insertRecord(InspectionRecordEntity(
                    sessionId = session, pointId = point, slotIndex = slot, timestamp = timestamp
                ))
            }
            record("p0", 1, window.startMs)
            record("p0", 1, nowMs - 1_000)
            record("p0", 2, nowMs)
            record("p0", 2, nowMs + 1_000)
            record("p0", 3, nowMs - 2_000)
            record("p0", 4, nowMs - 2_000)
            record("p1", 1, window.startMs - 1)
            record("p1", 1, window.endMs)
            record("p1", 2, nowMs)
            record("p2", 1, nowMs)
            record("p2", 2, nowMs)
            record("p3", 1, nowMs)
            record("p35", 1, nowMs)
            record("other", 1, nowMs)
            queries.clear()
            val home = HomeStatusRepository(db).load("route", now)
            val homeQueries = synchronized(queries) {
                queries.filter {
                    it.contains("FROM points", ignoreCase = true) ||
                        it.contains("FROM inspection_records", ignoreCase = true)
                }
            }
            assertEquals(2, homeQueries.size)
            assertTrue(homeQueries.none { it.contains("latestTimestamp", ignoreCase = true) })
            assertEquals(listOf(2, 4, 8), home.frequencies)
            assertEquals(nowMs + 1_000, home.nextRecordTimestamp)
            queries.clear()
            val snapshot = PointStatusRepository(context, db).load("route", now)
            assertEquals(3, synchronized(queries) {
                queries.count {
                    it.contains("FROM points", ignoreCase = true) ||
                        it.contains("FROM inspection_records", ignoreCase = true)
                }
            })
            assertEquals(36, snapshot.points.size)
            assertEquals(listOf(2, 4, 8), snapshot.frequencies)
            assertEquals(nowMs + 1_000, snapshot.nextRecordTimestamp)
            val p0 = snapshot.points.single { it.equipmentId == "p0" }
            assertEquals(2, p0.freqHours)
            assertTrue(p0.slots[0].done)
            assertTrue(p0.slots[1].done)
            assertEquals(8, snapshot.points.single { it.equipmentId == "p3" }.freqHours)
            assertFalse(snapshot.points.single { it.equipmentId == "p1" }.slots[0].done)
            assertEquals(8, snapshot.points.single { it.equipmentId == "p35" }.freqHours)
            for (slot in 1..4) {
                val slotForFrequency: (Int) -> Int = { frequency ->
                    when (frequency) {
                        2 -> slot
                        4 -> (slot + 1) / 2
                        else -> 1
                    }
                }
                assertEquals(currentRoundProgress(snapshot.points, slotForFrequency), home.progress(slotForFrequency))
            }
            assertEquals(RoundProgress(4, 36), home.progress { 1 })
            val afterFuture = now.plusSeconds(1)
            val laterHome = HomeStatusRepository(db).load("route", afterFuture)
            val laterDetails = PointStatusRepository(context, db).load("route", afterFuture)
            assertEquals(null, laterHome.nextRecordTimestamp)
            assertEquals(
                currentRoundProgress(laterDetails.points) { if (it == 2 || it == 4) 2 else 1 },
                laterHome.progress { if (it == 2 || it == 4) 2 else 1 }
            )
            val empty = HomeStatusRepository(db).load("missing", now)
            assertEquals(emptyList<Int>(), empty.frequencies)
            assertEquals(RoundProgress(0, 0), empty.progress { 1 })
            val records = db.inspectionDao().getPointSlotTimestamps("route", window.startMs, window.endMs, nowMs)
            assertEquals(nowMs - 1_000, records.single { it.pointId == "p0" && it.slotIndex == 1 }.latestTimestamp)
            assertTrue(records.none { it.pointId == "other" || (it.pointId == "p1" && it.slotIndex == 1) })
        } finally {
            db.close()
        }
    }

    @Test
    fun monitorRefreshesWhenRelevantTablesChange() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            db.routeDao().upsertAll(listOf(RouteEntity("route", "route", null)))
            val changed = CompletableDeferred<Unit>()
            var refreshCount = 0
            val monitor = PointStatusRefreshMonitor(context, db, scope, {
                refreshCount++
                if (refreshCount > 1) changed.complete(Unit)
            }, {})
            withContext(Dispatchers.Main) { monitor.start() }
            db.pointDao().upsertAll(listOf(PointEntity("p", "point", "", "route", "tag")))
            withTimeout(5_000) { changed.await() }
            withContext(Dispatchers.Main) {
                assertTrue(refreshCount > 1)
                monitor.stop()
            }
        } finally {
            scope.cancel()
            db.close()
        }
    }

    @Test
    fun migrationAddsIndexWithoutLosingRecords() = runBlocking {
        val name = "point-status-migration-test.db"
        context.deleteDatabase(name)
        try {
            val initial = Room.databaseBuilder(context, AppDatabase::class.java, name).build()
            val session = initial.inspectionDao().insertSession(InspectionSessionEntity(
                routeId = "route", routeName = "route", operatorId = "op", shiftId = "S1"
            ))
            initial.inspectionDao().insertRecord(InspectionRecordEntity(
                sessionId = session, pointId = "p0", slotIndex = 1, timestamp = 123
            ))
            initial.close()
            SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use {
                it.execSQL("DROP INDEX index_inspection_records_pointId_timestamp")
                it.version = 1
            }
            val migrated = Room.databaseBuilder(context, AppDatabase::class.java, name)
                .addMigrations(AppDatabase.MIGRATION_1_2).build()
            try {
                assertEquals(123L, migrated.inspectionDao().getLatestRecordTimestamp())
                migrated.openHelper.readableDatabase.query(
                    "SELECT name FROM sqlite_master WHERE type='index' AND name='index_inspection_records_pointId_timestamp'"
                ).use { assertTrue(it.moveToFirst()) }
            } finally {
                migrated.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
