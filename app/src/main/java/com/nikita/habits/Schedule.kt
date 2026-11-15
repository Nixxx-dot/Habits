package com.nikita.habits

import java.time.LocalDate

/** Рабочее окно дня для поиска свободного времени. */
const val DAY_START = 7 * 60
const val DAY_END = 23 * 60
private const val DEFAULT_MIN = 15      // запись со временем, но без длительности, занимает 15 минут
private const val MIN_GAP = 30          // окна короче 30 минут не показываем

fun hhmmToMin(t: String): Int = t.substring(0, 2).toInt() * 60 + t.substring(3, 5).toInt()

fun minToHhmm(m: Int): String {
    val x = m.coerceIn(0, 1439)
    return String.format("%02d:%02d", x / 60, x % 60)
}

fun Item.startMin(): Int? = time?.let { hhmmToMin(it) }
fun Item.endMin(): Int? = startMin()?.let { it + (durationMin ?: DEFAULT_MIN) }

fun weekStart(d: LocalDate): LocalDate = d.minusDays((d.dayOfWeek.value - 1).toLong())

/** Записи, которые попадают на день d. Для сегодняшнего дня добавляются просроченные задачи. */
fun itemsOnDay(all: List<Item>, d: LocalDate, today: LocalDate = LocalDate.now()): List<Item> =
    all.filter { it.type != ItemType.GOAL && (if (d == today) it.onToday(today) else it.occursOn(d)) }

data class Conflict(val a: Item, val b: Item)

/** Пары записей одного дня, чьё время пересекается. */
fun conflicts(day: List<Item>): List<Conflict> {
    val timed = day.filter { it.startMin() != null }.sortedBy { it.startMin() }
    val out = mutableListOf<Conflict>()
    for (i in timed.indices) {
        for (j in i + 1 until timed.size) {
            if ((timed[j].startMin() ?: 0) >= (timed[i].endMin() ?: 0)) break
            out.add(Conflict(timed[i], timed[j]))
        }
    }
    return out
}

data class Gap(val from: Int, val to: Int)

/** Свободные окна в рабочем промежутке дня. */
fun freeGaps(day: List<Item>): List<Gap> {
    val busy = day.mapNotNull { x ->
        val s = x.startMin()
        val e = x.endMin()
        if (s != null && e != null) s to e else null
    }.sortedBy { it.first }
    val gaps = mutableListOf<Gap>()
    var cur = DAY_START
    for ((s, e) in busy) {
        val cap = s.coerceAtMost(DAY_END)
        if (s > cur && cap - cur >= MIN_GAP) gaps.add(Gap(cur, cap))
        if (e > cur) cur = e
    }
    if (DAY_END - cur >= MIN_GAP) gaps.add(Gap(cur, DAY_END))
    return gaps
}
