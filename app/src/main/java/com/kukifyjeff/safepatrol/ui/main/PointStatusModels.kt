package com.kukifyjeff.safepatrol.ui.main

data class SlotStatus(
    val name: String,           // "第一次" / "第二次" / "本班"
    val done: Boolean,          // 是否完成
    val timeText: String? = null // 完成时间，例如 "09:12"
)

data class PointStatusUi(
    val equipmentId: String,
    val name: String,
    val location: String,
    val freqHours: Int,         //2， 4 或 8
    val slots: List<SlotStatus>
)

enum class PointFilter { ALL, SHIFT_PENDING, ROUND_PENDING }

fun slotIndexText(index: Int): String =
    listOf("一", "二", "三", "四").getOrElse(index - 1) { index.toString() }

fun PointStatusUi.slotNamesForDisplay(currentSlot: Int, futureName: (Int) -> String): List<String> =
    slots.mapIndexed { index, slot ->
        if (index < currentSlot) slot.name else futureName(index + 1)
    }

fun configuredRoundFrequencies(frequencies: Iterable<Int>): List<Int> =
    frequencies.filter { it == 2 || it == 4 || it == 8 }.distinct().sorted()

fun effectiveFrequency(frequency: Int): Int = when (frequency) {
    2, 4, 8 -> frequency
    else -> 8
}

data class RoundProgress(val completed: Int, val total: Int) {
    val percentage: Int get() = if (total == 0) 0 else completed * 100 / total
}

fun PointStatusUi.isPending(filter: PointFilter, currentSlot: Int): Boolean {
    val elapsedSlots = slots.take(currentSlot.coerceIn(0, slots.size))
    return when (filter) {
        PointFilter.ALL -> true
        PointFilter.SHIFT_PENDING -> elapsedSlots.any { !it.done }
        PointFilter.ROUND_PENDING -> elapsedSlots.lastOrNull()?.done == false
    }
}

fun currentRoundProgress(points: List<PointStatusUi>, currentSlot: (Int) -> Int): RoundProgress {
    val completed = points.count { it.slots.getOrNull(currentSlot(it.freqHours) - 1)?.done == true }
    return RoundProgress(completed, points.size)
}