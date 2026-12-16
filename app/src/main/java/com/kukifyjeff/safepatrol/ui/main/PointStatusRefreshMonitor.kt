package com.kukifyjeff.safepatrol.ui.main

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.room.InvalidationTracker
import com.kukifyjeff.safepatrol.AppDatabase
import com.kukifyjeff.safepatrol.utils.ShiftUtils
import com.kukifyjeff.safepatrol.utils.SlotUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

internal enum class ClockChange { NONE, ROUND, RELOAD }

internal class PointStatusClock {
    private var lastTime: Long? = null
    private var lastElapsed: Long = 0
    private var lastZone: String? = null
    private var lastWindowStart: Long? = null
    private var lastSlots: List<Int> = emptyList()
    var nextRecordTimestamp: Long? = null

    fun tick(now: Long, elapsed: Long, zone: ZoneId): ClockChange {
        val windowStart = ShiftUtils.currentShiftWindowMillis(Instant.ofEpochMilli(now).atZone(zone)).startMs
        val slots = listOf(2, 4, 8).map { SlotUtils.getSlotIndex(it, now) }
        val previousTime = lastTime
        val reload = previousTime != null && (
            zone.id != lastZone || windowStart != lastWindowStart ||
                abs((now - previousTime) - (elapsed - lastElapsed)) > 2_000 ||
                now < previousTime ||
                (nextRecordTimestamp?.let { now >= it } == true)
            )
        val roundChanged = previousTime != null && slots != lastSlots
        lastTime = now
        lastElapsed = elapsed
        lastZone = zone.id
        lastWindowStart = windowStart
        lastSlots = slots
        if (reload) nextRecordTimestamp = null
        return when {
            reload -> ClockChange.RELOAD
            roundChanged -> ClockChange.ROUND
            else -> ClockChange.NONE
        }
    }
}

internal class PointStatusRefreshMonitor(
    private val context: Context,
    db: AppDatabase,
    private val scope: CoroutineScope,
    private val refresh: () -> Unit,
    private val render: (Long) -> Unit
) {
    private val tracker = db.invalidationTracker
    private var clock = PointStatusClock()
    private var active = false
    private val timeChangeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (active) refresh()
        }
    }
    private val observer = object : InvalidationTracker.Observer(
        "points", "equipments", "check_items", "inspection_records"
    ) {
        override fun onInvalidated(tables: Set<String>) {
            scope.launch {
                if (active) refresh()
            }
        }
    }

    fun start() {
        active = true
        clock = PointStatusClock()
        tick(System.currentTimeMillis())
        tracker.addObserver(observer)
        ContextCompat.registerReceiver(
            context, timeChangeReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            },
            ContextCompat.RECEIVER_EXPORTED
        )
        refresh()
    }

    fun stop() {
        active = false
        tracker.removeObserver(observer)
        context.unregisterReceiver(timeChangeReceiver)
    }

    fun tick(now: Long) {
        when (clock.tick(now, SystemClock.elapsedRealtime(), ZoneId.systemDefault())) {
            ClockChange.RELOAD -> refresh()
            ClockChange.ROUND -> render(now)
            ClockChange.NONE -> Unit
        }
    }

    fun accept(snapshot: StatusSnapshot): Boolean {
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        if (zone.id != snapshot.timeZoneId || now < snapshot.asOf ||
            ShiftUtils.currentShiftWindowMillis(Instant.ofEpochMilli(now).atZone(zone)).startMs != snapshot.windowStart ||
            (snapshot.nextRecordTimestamp?.let { now >= it } == true)
        ) return false
        clock.nextRecordTimestamp = snapshot.nextRecordTimestamp
        return true
    }
}
