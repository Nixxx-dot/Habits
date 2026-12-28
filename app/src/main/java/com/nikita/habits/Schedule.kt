package com.nikita.habits

import java.time.LocalDate
import java.util.Locale

const val DAY_START = 7 * 60
const val DAY_END = 23 * 60
const val DAY_MIN = 1440
private const val DEFAULT_MIN = 15
private const val MIN_GAP = 30

fun hhmmToMin(t: String): Int = t.substring(0, 2).toInt() * 60 + t.substring(3, 5).toInt()

fun minToHhmm(m: Int): String {
    val x = Math.floorMod(m, DAY_MIN)
    return String.format(Locale.ROOT, "%02d:%02d", x / 60, x % 60)
}

// Одинаковые часы неоднозначны. Не превращаем их молча в сутки.
fun durationBetween(start: String, end: String): Int? =
    Math.floorMod(hhmmToMin(end) - hhmmToMin(start), DAY_MIN).takeIf { it > 0 }

fun Item.startMin(): Int? = time?.let { hhmmToMin(it) }
fun Item.endMin(): Int? = startMin()?.let { it + (durationMin ?: DEFAULT_MIN) }
fun Item.endLabel(): String {
    val end = endMin() ?: return ""
    return minToHhmm(end) + if (end >= DAY_MIN) " +${end / DAY_MIN}" else ""
}

fun weekStart(d: LocalDate): LocalDate = d.minusDays((d.dayOfWeek.value - 1).toLong())

/** Проекция на день. Редактируется исходная запись, отметка относится к дате начала. */
data class DayEntry(val item: Item, val origin: LocalDate, val continued: Boolean = false, val overdue:Boolean=false) {
    val key get() = "${item.id}@$origin"
    val start = if(overdue)null else item.startMin()?.let { if (continued) 0 else it }
    val end = if(overdue)null else item.endMin()?.let { if (continued) it - DAY_MIN else minOf(it, DAY_MIN) }
    val done get() = item.isDone(origin) || item.status == ItemStatus.DONE
    fun activeAt(minute: Int) = start != null && end != null && minute >= start && minute < end
    val timeLabel get() = if(overdue) "просрочено" else if (continued) "до " + minToHhmm(end!!) else item.time.orEmpty()
}

fun dayEntries(all: List<Item>, d: LocalDate, today: LocalDate = LocalDate.now()): List<DayEntry> {
    val yesterday = d.minusDays(1)
    val result = mutableListOf<DayEntry>()
    for (x in all) {
        if (x.type == ItemType.GOAL) continue
        val carry = (x.endMin() ?: 0) > DAY_MIN && x.occursOn(yesterday)
        if (carry) result.add(DayEntry(x, yesterday, true))
        // Просроченная ночная задача уже представлена утренним отрезком.
        if (x.occursOn(d)) result.add(DayEntry(x,d))
        else if (!carry && d==today && x.onToday(d)) result.add(DayEntry(x,d,overdue=true))
    }
    return result.sortedWith(compareBy<DayEntry>({ it.start ?: DAY_MIN }, { !it.continued }, { -it.item.priority }))
}

data class Conflict(val a: DayEntry, val b: DayEntry)

fun conflicts(day: List<DayEntry>): List<Conflict> {
    val timed = day.filter { it.start != null }.sortedBy { it.start }
    val out = mutableListOf<Conflict>()
    for (i in timed.indices) {
        for (j in i + 1 until timed.size) {
            if (timed[j].start!! >= timed[i].end!!) break
            out.add(Conflict(timed[i], timed[j]))
        }
    }
    return out
}

data class Gap(val from: Int, val to: Int)

/** Объединяем занятые интервалы, чтобы пересечения не удваивали нагрузку. */
fun occupied(day: List<DayEntry>): List<Gap> {
    val merged = mutableListOf<Gap>()
    for (entry in day.sortedBy { it.start }) {
        val start = entry.start ?: continue
        val end = entry.end ?: continue
        val last = merged.lastOrNull()
        if (last == null || start > last.to) merged.add(Gap(start, end))
        else merged[merged.lastIndex] = Gap(last.from, maxOf(last.to, end))
    }
    return merged
}

fun freeGaps(day: List<DayEntry>): List<Gap> {
    val gaps = mutableListOf<Gap>()
    var cur = DAY_START
    for ((s, e) in occupied(day)) {
        val cap = s.coerceAtMost(DAY_END)
        if (cap - cur >= MIN_GAP) gaps.add(Gap(cur, cap))
        if (e > cur) cur = e
    }
    if (DAY_END - cur >= MIN_GAP) gaps.add(Gap(cur, DAY_END))
    return gaps
}

/** Only unscheduled or missed tasks. Keep the entire original calendar occupied. */
fun suggestPlan(all:List<Item>,date:LocalDate,today:LocalDate,now:Int,recover:Boolean,
                begin:Int=540,finish:Int=1260,pause:Int=10):List<Item>{
    val day=dayEntries(all,date,today)
    val from=maxOf(begin,if(date==today) ((now+9)/5)*5 else 0)
    val busy=occupied(day).toMutableList()
    val tasks=all.filter{x->
        x.type==ItemType.TASK && x.status==ItemStatus.ACTIVE && x.doneDates.isEmpty() &&
        (x.date==null || (x.date==date.toString() && (x.time==null || (recover && (x.endMin()?:0)<=now))) ||
            (recover && x.date<date.toString() && day.none{it.item.id==x.id && it.activeAt(now)}))
    }.sortedWith(compareByDescending<Item>{it.priority}.thenBy{it.date?: "9999"})
    return tasks.mapNotNull{x->
        val length=x.durationMin?:30
        if(length !in 1..1440)return@mapNotNull null
        var start=from
        for(g in busy.sortedBy{it.from}){
            if(start+length<=g.from)break
            if(start<g.to)start=g.to
        }
        if(start+length>finish)return@mapNotNull null
        busy.add(Gap(start,start+length+pause))
        x.copy(date=date.toString(),time=minToHhmm(start),durationMin=length)
    }
}
