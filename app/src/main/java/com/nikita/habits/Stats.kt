package com.nikita.habits

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Статистика одной привычки. grid: 28 дней от старого к сегодняшнему; 1 сделано, 0 пропущено, -1 не по расписанию. */
data class HabitStats(
    val streak: Int,
    val best: Int,
    val total: Int,
    val done30: Int,
    val scheduled30: Int,
    val grid: List<Int>
) {
    val rate30: Float get() = if (scheduled30 == 0) 0f else done30.toFloat() / scheduled30
}

fun Item.firstDay(): LocalDate {
    val created = Instant.ofEpochMilli(createdAt).atZone(ZoneId.systemDefault()).toLocalDate()
    val firstDone = doneDates.mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }.minOrNull()
    return if (firstDone != null && firstDone.isBefore(created)) firstDone else created
}

fun Item.stats(today: LocalDate = LocalDate.now()): HabitStats {
    val first = firstDay()
    fun state(d: LocalDate): Int = when {
        d.isBefore(first) || !occursOn(d) -> -1
        isDone(d) -> 1
        d == today -> -1            // сегодняшний день ещё не считается пропуском
        else -> 0
    }

    var run = 0
    var best = 0
    var day = first
    var n = 0
    while (!day.isAfter(today) && n < 1500) {
        when (state(day)) {
            1 -> { run++; if (run > best) best = run }
            0 -> run = 0
            else -> {}
        }
        day = day.plusDays(1)
        n++
    }

    val grid = (27 downTo 0).map { state(today.minusDays(it.toLong())) }
    var done30 = 0
    var sched30 = 0
    for (i in 0 until 30) {
        val st = state(today.minusDays(i.toLong()))
        if (st == 1) { done30++; sched30++ } else if (st == 0) sched30++
    }
    return HabitStats(streak(), best, doneDates.size, done30, sched30, grid)
}

/** Прогресс цели: задачи считаются по выполнению, привычки по доле выполнения за 30 дней. */
data class GoalProgress(
    val fraction: Float,
    val tasksDone: Int,
    val tasksTotal: Int,
    val habitRate: Float?,
    val habitCount: Int
)

fun goalProgress(goal: Item, all: List<Item>): GoalProgress {
    val linked = all.filter { it.goalId == goal.id }
    val oneOff = linked.filter { it.needsCheck && (it.type == ItemType.TASK || (it.type == ItemType.EVENT && it.repeatDays.isEmpty())) }
    val habits = linked.filter { it.needsCheck && it.type == ItemType.HABIT && it.status != ItemStatus.ARCHIVED }
    val tasksDone = oneOff.count { it.status == ItemStatus.DONE || (it.status == ItemStatus.ARCHIVED && it.doneDates.isNotEmpty()) }
    val rates = habits.map { it.stats().rate30 }
    val parts = oneOff.size + habits.size
    val fraction = if (parts == 0) 0f else (tasksDone + rates.sum()) / parts
    return GoalProgress(
        fraction.coerceIn(0f, 1f), tasksDone, oneOff.size,
        if (rates.isEmpty()) null else rates.average().toFloat(), habits.size
    )
}
