package com.kukifyjeff.safepatrol.ui.main

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.kukifyjeff.safepatrol.AppDatabase
import com.kukifyjeff.safepatrol.R
import com.kukifyjeff.safepatrol.utils.ShiftUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.time.ZonedDateTime
import java.util.Date
import java.util.Locale

interface StatusSnapshot {
    val windowStart: Long
    val asOf: Long
    val timeZoneId: String
    val nextRecordTimestamp: Long?
}

data class PointStatusSnapshot(
    override val windowStart: Long,
    val points: List<PointStatusUi>,
    val frequencies: List<Int>,
    override val asOf: Long,
    override val timeZoneId: String,
    override val nextRecordTimestamp: Long?
) : StatusSnapshot

class PointStatusRepository(private val context: Context, private val db: AppDatabase) {
    suspend fun load(routeId: String, now: ZonedDateTime = ZonedDateTime.now()): PointStatusSnapshot =
        withContext(Dispatchers.IO) {
            val window = ShiftUtils.currentShiftWindowMillis(now)
            val nowMs = now.toInstant().toEpochMilli()
            val (routePoints, pointFrequencies, records) = db.withTransaction {
                Triple(
                    db.pointDao().getByRoute(routeId),
                    db.pointDao().getFrequenciesByRoute(routeId),
                    db.inspectionDao().getPointSlotTimestamps(routeId, window.startMs, window.endMs, nowMs)
                )
            }
            val frequenciesByPoint = pointFrequencies.groupBy { it.pointId }
            val recordsByPoint = records.groupBy { it.pointId }
            val configuredFrequencies = pointFrequencies.map { it.freqHours }.toSet()
            val formatter = SimpleDateFormat("HH:mm", Locale.getDefault())
            val points = routePoints.map { point ->
                val frequency = effectiveFrequency(frequenciesByPoint[point.pointId]?.minOf { it.freqHours } ?: 8)
                val slotCount = when (frequency) {
                    2 -> 4
                    4 -> 2
                    else -> 1
                }
                val timestamps = recordsByPoint[point.pointId].orEmpty().associate { it.slotIndex to it.latestTimestamp }
                val slots = (1..slotCount).map { index ->
                    val timestamp = timestamps[index]
                    val indexText = slotIndexText(index)
                    val title = if (timestamp != null) {
                        val time = formatter.format(Date(timestamp))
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
            PointStatusSnapshot(
                window.startMs, points,
                configuredRoundFrequencies(configuredFrequencies.map(::effectiveFrequency)),
                nowMs, now.zone.id, records.mapNotNull { it.nextTimestamp }.minOrNull()
            )
        }
}
