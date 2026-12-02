package com.kukifyjeff.safepatrol.ui.main

import android.content.Context
import android.util.Log
import com.kukifyjeff.safepatrol.AppDatabase
import com.kukifyjeff.safepatrol.R
import com.kukifyjeff.safepatrol.utils.ShiftUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.time.ZonedDateTime
import java.util.Date
import java.util.Locale

data class PointStatusSnapshot(
    val windowStart: Long,
    val points: List<PointStatusUi>,
    val frequencies: List<Int>
)

class PointStatusRepository(private val context: Context, private val db: AppDatabase) {
    suspend fun load(routeId: String, now: ZonedDateTime = ZonedDateTime.now()): PointStatusSnapshot =
        withContext(Dispatchers.IO) {
            val window = ShiftUtils.currentShiftWindowMillis(now)
            val recordsByPoint = db.inspectionDao().getRecordsInWindow(window.startMs, window.endMs)
                .filter { it.timestamp >= window.startMs && it.timestamp <= now.toInstant().toEpochMilli() && it.timestamp < window.endMs }
                .groupBy { it.pointId }
            val configuredFrequencies = mutableSetOf<Int>()
            val points = db.pointDao().getByRoute(routeId).map { point ->
                val items = db.equipmentDao().getByPoint(point.pointId).flatMap {
                    db.checkItemDao().getByEquipment(it.equipmentId)
                }
                configuredFrequencies.addAll(items.map { it.freqHours })
                val frequency = items.minOfOrNull { it.freqHours } ?: 8
                val slotCount = when (frequency) {
                    2 -> 4
                    4 -> 2
                    else -> 1
                }
                val timestamps = recordsByPoint[point.pointId].orEmpty()
                    .groupBy { it.slotIndex }
                    .mapValues { (_, records) -> records.maxOf { it.timestamp } }
                val slots = (1..slotCount).map { index ->
                    val timestamp = timestamps[index]
                    val indexText = listOf("一", "二", "三", "四").getOrElse(index - 1) { index.toString() }
                    val title = if (timestamp != null) {
                        val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestamp))
                        context.getString(R.string.point_slot_status_done, indexText, time)
                    } else {
                        context.getString(R.string.point_slot_status_pending, indexText)
                    }
                    SlotStatus(title, timestamp != null, null)
                }
                PointStatusUi(point.pointId, point.name, point.location, frequency, slots)
            }
            val unsupported = configuredFrequencies - setOf(2, 4, 8)
            if (unsupported.isNotEmpty()) Log.w("PointStatusRepository", "不支持的巡检频次：$unsupported")
            PointStatusSnapshot(window.startMs, points, configuredRoundFrequencies(configuredFrequencies))
        }
}
