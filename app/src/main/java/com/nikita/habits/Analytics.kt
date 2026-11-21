package com.nikita.habits

import java.time.LocalDate

data class DayPoint(val date: LocalDate, val done: Int, val scheduled: Int)

data class HabitRate(val item: Item, val done: Int, val scheduled: Int)

data class AnalyticsData(
    val days: List<DayPoint>,
    val doneTotal: Int,
    val scheduledTotal: Int,
    val habitRates: List<HabitRate>,
    val tasksDone: Int,
    val tasksOverdue: Int,
    val doneMinutes: Long,
    val bestDay: DayPoint?
)

/**
 * Статистика за последние period дней. Сегодняшний невыполненный пункт пропуском не считается.
 * Время дел считается по длительности выполненных записей (если она указана).
 */
fun analytics(all: List<Item>, period: Int, today: LocalDate = LocalDate.now()): AnalyticsData {
    val items = all.filter { it.type != ItemType.GOAL && it.needsCheck }
    val first = items.associate { it.id to it.firstDay() }

    fun scheduledOn(x: Item, d: LocalDate): Boolean {
        val done = d.toString() in x.doneDates
        if (d.isBefore(first[x.id] ?: d)) return done
        return done || (x.occursOn(d) && d != today)
    }

    val days = (period - 1 downTo 0).map { k ->
        val d = today.minusDays(k.toLong())
        val ds = d.toString()
        val done = items.count { ds in it.doneDates }
        val sched = items.count { scheduledOn(it, d) }
        DayPoint(d, done, maxOf(sched, done))
    }

    val habits = items
        .filter { it.type == ItemType.HABIT && it.status != ItemStatus.ARCHIVED }
        .map { h ->
            var done = 0
            var sched = 0
            for (k in 0 until period) {
                val d = today.minusDays(k.toLong())
                if (d.toString() in h.doneDates) { done++; sched++ } else if (scheduledOn(h, d)) sched++
            }
            HabitRate(h, done, sched)
        }
        .sortedByDescending { if (it.scheduled == 0) -1f else it.done.toFloat() / it.scheduled }

    val periodDates = (0 until period).map { today.minusDays(it.toLong()).toString() }.toSet()
    val tasks = items.filter { it.type == ItemType.TASK }
    val tasksDone = tasks.count { t -> t.doneDates.any { it in periodDates } }
    val overdue = tasks.count { t ->
        t.status == ItemStatus.ACTIVE && t.doneDates.isEmpty() && (t.date?.let { it < today.toString() } == true)
    }
    val minutes = items.sumOf { x -> (x.durationMin ?: 0).toLong() * x.doneDates.count { it in periodDates } }

    return AnalyticsData(
        days = days,
        doneTotal = days.sumOf { it.done },
        scheduledTotal = days.sumOf { it.scheduled },
        habitRates = habits,
        tasksDone = tasksDone,
        tasksOverdue = overdue,
        doneMinutes = minutes,
        bestDay = days.maxByOrNull { it.done }?.takeIf { it.done > 0 }
    )
}
