package com.kukifyjeff.safepatrol.ui.main

import android.util.Log
import androidx.room.withTransaction
import com.kukifyjeff.safepatrol.AppDatabase
import com.kukifyjeff.safepatrol.data.db.dao.FrequencyProgressSummary
import com.kukifyjeff.safepatrol.utils.ShiftUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.ZonedDateTime

data class HomeStatusSnapshot(
    override val windowStart: Long,
    val frequencies: List<Int>,
    val progressByFrequency: List<FrequencyProgressSummary>,
    override val asOf: Long,
    override val timeZoneId: String,
    override val nextRecordTimestamp: Long?
) : StatusSnapshot {
    fun progress(currentSlot: (Int) -> Int): RoundProgress {
        val completed = progressByFrequency.sumOf { summary ->
            when (currentSlot(summary.freqHours)) {
                1 -> summary.completed1
                2 -> if (summary.freqHours == 2 || summary.freqHours == 4) summary.completed2 else 0
                3 -> if (summary.freqHours == 2) summary.completed3 else 0
                4 -> if (summary.freqHours == 2) summary.completed4 else 0
                else -> 0
            }
        }
        return RoundProgress(completed, progressByFrequency.sumOf { it.total })
    }
}

class HomeStatusRepository(private val db: AppDatabase) {
    suspend fun load(routeId: String, now: ZonedDateTime = ZonedDateTime.now()): HomeStatusSnapshot =
        withContext(Dispatchers.IO) {
            val window = ShiftUtils.currentShiftWindowMillis(now)
            val nowMs = now.toInstant().toEpochMilli()
            val (frequencies, progress) = db.withTransaction {
                db.pointDao().getConfiguredFrequenciesByRoute(routeId) to
                    db.inspectionDao().getFrequencyProgressSummary(routeId, window.startMs, window.endMs, nowMs)
            }
            val unsupported = frequencies.toSet() - setOf(2, 4, 8)
            if (unsupported.isNotEmpty()) Log.w("HomeStatusRepository", "不支持的巡检频次：$unsupported")
            HomeStatusSnapshot(
                window.startMs, configuredRoundFrequencies(frequencies.map(::effectiveFrequency)), progress,
                nowMs, now.zone.id, progress.mapNotNull { it.nextTimestamp }.minOrNull()
            )
        }
}
