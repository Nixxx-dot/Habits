package com.nikita.habits

import android.os.Handler
import android.os.Looper
import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.delay
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

// ---------- расписание: день, неделя, все ----------

enum class ScheduleMode(val label: String) { Day("список"), Grid("блоки"), Week("неделя"), All("все") }

private sealed class Slot {
    class Entry(val value: DayEntry) : Slot()
    class Free(val gap: Gap) : Slot()
}

@Composable
fun ScheduleScreen(
    all: List<Item>, pad: PaddingValues,
    mode: ScheduleMode, onMode: (ScheduleMode) -> Unit,
    date: LocalDate, onDate: (LocalDate) -> Unit,
    filter: ItemType?, onFilter: (ItemType?) -> Unit,
    onEdit: (Item) -> Unit,
    onChangeTime: (Item, String?) -> Unit,
    onStretch: (Item) -> Unit,
    onMoveDay: (Item, String) -> Unit
) {
    Column(Modifier.padding(pad)) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text("Расписание", fontSize = 28.sp, fontWeight = FontWeight.Medium, letterSpacing = (-.8).sp)
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth().background(Look.panel,Look.shape).padding(3.dp)) {
                ScheduleMode.values().forEach { m ->
                    val selected = mode == m
                    Box(Modifier.weight(1f).height(40.dp)
                        .background(if (selected) Look.ink else Color.Transparent,Look.shape)
                        .clickable { onMode(m) }, contentAlignment = Alignment.Center) {
                        Text(m.label, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                            color = if (selected) Look.bg else Color.LightGray)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        when (mode) {
            ScheduleMode.Grid -> GridDay(all,date,onDate,onEdit,onChangeTime,onStretch)
            ScheduleMode.Day -> DayView(all, date, onDate, onEdit, onChangeTime, onMoveDay)
            ScheduleMode.Week -> WeekView(all, date, onDate) { d -> onDate(d); onMode(ScheduleMode.Grid) }
            ScheduleMode.All -> BaseScreen(all, PaddingValues(0.dp), filter, onFilter, onEdit)
        }
    }
}

@Composable
fun DayView(
    all: List<Item>, date: LocalDate, onDate: (LocalDate) -> Unit,
    onEdit: (Item) -> Unit,
    onChangeTime: (Item, String?) -> Unit,
    onMoveDay: (Item, String) -> Unit
) {
    val ctx = LocalContext.current
    val clock = plannerClock()
    val today = clock.toLocalDate()
    val now = if (today == date) clock.hour * 60 + clock.minute else -1
    val day = dayEntries(all, date, today)
    val conf = conflicts(day)
    val gaps = freeGaps(day)
    var expanded by remember(date) { mutableStateOf<String?>(null) }
    val fmt = remember { DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale("ru")) }
    val untimed = day.filter { it.start == null }
    val entries = mutableListOf<Pair<Int, Slot>>()
    day.forEach { e -> e.start?.let { entries.add(it to Slot.Entry(e)) } }
    gaps.forEach { entries.add(it.from to Slot.Free(it)) }
    entries.sortBy { it.first }

    @Composable
    fun renderEntry(e: DayEntry) {
        val others = conf.mapNotNull { (a, b) ->
            when (e) { a -> b.item; b -> a.item; else -> null }
        }
        DayRow(e, e.activeAt(now), others, expanded == e.key,
            onToggle = { expanded = if (expanded == e.key) null else e.key },
            onEdit = { onEdit(e.item) },
            onChangeTime = { t -> onChangeTime(e.item, t) },
            onMoveDay = { d -> onMoveDay(e.item, d) })
    }

    Column {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            SmallButton("‹") { onDate(date.minusDays(1)) }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    date.format(fmt), fontFamily = Mono, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.clickable {
                        DatePickerDialog(
                            ctx, { _, y, m, d -> onDate(LocalDate.of(y, m + 1, d)) },
                            date.year, date.monthValue - 1, date.dayOfMonth
                        ).show()
                    }
                )
                if (date != today) {
                    Spacer(Modifier.height(4.dp))
                    SmallButton("сегодня") { onDate(today) }
                }
            }
            SmallButton("›") { onDate(date.plusDays(1)) }
        }
        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            DayTrack(day, now, true)
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                val busy = occupied(day).sumOf { it.to - it.from }
                Text("занято  " + hm(busy.toLong()), fontFamily = Mono, fontSize = 12.sp)
                Text(if (conf.isEmpty()) "окон от 30 мин  ${gaps.size}" else "пересечений  ${conf.size}",
                    color = if (conf.isEmpty()) Dim else Look.ink, fontFamily = Mono, fontSize = 11.sp)
            }
        }
        val listState = androidx.compose.foundation.lazy.rememberLazyListState()
        LaunchedEffect(date) { listState.scrollToItem(0) }
        LazyColumn(state = listState) {
            items(entries) { (_, slot) ->
                when (slot) {
                    is Slot.Entry -> renderEntry(slot.value)
                    is Slot.Free -> {
                        val gap = slot.gap
                        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(minToHhmm(gap.from), fontFamily = Mono, fontSize = 13.sp,
                                color = Dim, modifier = Modifier.width(72.dp))
                            Text("свободно до ${minToHhmm(gap.to)}", fontSize = 13.sp, color = Color.LightGray)
                            HorizontalDivider(Modifier.weight(1f).padding(horizontal = 10.dp), color = Line)
                            Text(hm((gap.to - gap.from).toLong()), fontFamily = Mono, fontSize = 12.sp, color = Dim)
                        }
                    }
                }
            }
            if (untimed.isNotEmpty()) {
                item {
                    Text("без времени", fontFamily = Mono, fontSize = 12.sp, color = Dim,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp))
                }
                items(untimed, key = { it.key }) { renderEntry(it) }
            }
            item {
                if (day.isEmpty()) Text("На этот день ничего нет.", color = Dim, modifier = Modifier.padding(20.dp))
                Spacer(Modifier.height(90.dp))
            }
        }
    }
}

@Composable
internal fun DayTrack(day: List<DayEntry>, now: Int, labels: Boolean) {
    val busy = occupied(day)
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(if (labels) 18.dp else 10.dp)) {
        fun pos(min: Int) = size.width * min / DAY_MIN
        val h = if (labels) 8.dp.toPx() else 5.dp.toPx()
        val top = (size.height - h) / 2
        fun bar(left: Float, width: Float, color: Color) {
            drawRect(color, androidx.compose.ui.geometry.Offset(left, top),
                androidx.compose.ui.geometry.Size(width, h))
        }
        bar(0f, size.width, Color(0xFF292929))
        for (g in busy) bar(pos(g.from), pos(g.to - g.from).coerceAtLeast(1f), Color(0xFFCDCDCD))
        for (hour in 1..23) bar(pos(hour * 60), 1.dp.toPx(), Look.bg)
        if (now >= 0) {
            val x = pos(now)
            drawLine(Look.bg, androidx.compose.ui.geometry.Offset(x, 0f),
                androidx.compose.ui.geometry.Offset(x, size.height), 4.dp.toPx())
            drawLine(Look.ink, androidx.compose.ui.geometry.Offset(x, 0f),
                androidx.compose.ui.geometry.Offset(x, size.height), 2.dp.toPx())
        }
    }
    if (labels) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf("00", "06", "12", "18", "24").forEach {
            Text(it, color = Dim, fontFamily = Mono, fontSize = 10.sp)
        }
    }
}

@Composable
internal fun DayRow(
    entry: DayEntry,
    active: Boolean,
    conflictWith: List<Item>,
    expanded: Boolean,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
    onChangeTime: (String?) -> Unit,
    onMoveDay: (String) -> Unit
) {
    val ctx = LocalContext.current
    val x = entry.item
    val start = entry.start
    val done = entry.done
    val oneOff = x.type == ItemType.TASK || (x.type == ItemType.EVENT && x.repeatDays.isEmpty())
    val live = active && !done
    val ink = if (live) Look.bg else if (done) Dim else Look.ink
    val secondary = if (live) Color.DarkGray else Dim
    Column(Modifier.padding(horizontal = 12.dp, vertical = 3.dp).background(Look.panel)) {
        Row(Modifier.fillMaxWidth().background(if (live) Look.ink else Color.Transparent)
            .clickable(onClick = onToggle).padding(horizontal = 8.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(72.dp)) {
                Text(if (entry.overdue) "срок" else if (entry.continued) "00:00" else x.time ?: "—", fontFamily = Mono,
                    fontWeight = FontWeight.Medium, fontSize = 15.sp, color = ink)
                if (x.durationMin != null && start != null) {
                    Text(if (entry.continued) minToHhmm(entry.end!!) else x.endLabel(),
                        fontFamily = Mono, fontSize = 12.sp, color = secondary)
                }
            }
            Box(Modifier.width(2.dp).height(36.dp).background(if (live) ink else Line))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                if (live) Text("сейчас", fontFamily = Mono, fontSize = 11.sp, color = secondary)
                Text(x.title, fontSize = 18.sp, fontWeight = FontWeight.Medium, color = ink)
                val details = listOfNotNull(
                    if (entry.overdue) "просрочено" else if (entry.continued) "со вчера, с ${x.time}" else x.meta(true, false),
                    x.durationMin?.let { (if (entry.continued) "всего " else "") + hm(it.toLong()) }
                )
                Text(details.joinToString(" · "), fontSize = 12.sp, color = secondary)
                if (conflictWith.isNotEmpty()) Text("Совпадает с «" + conflictWith.joinToString("», «") { it.title } + "»",
                    fontSize = 13.sp, color = ink, fontWeight = FontWeight.Medium)
            }
            Text(if (done) "✓" else if (expanded) "−" else "›", fontSize = 16.sp, color = secondary)
        }
        if (expanded) {
            Column(
                Modifier.fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (start != null) {
                        if (start >= 15) SmallButton("−15") { onChangeTime(minToHhmm(start - 15)) }
                        if (start + 15 < DAY_MIN) SmallButton("+15") { onChangeTime(minToHhmm(start + 15)) }
                    }
                    SmallButton("время") {
                        val cur = x.time ?: "08:00"
                        TimePickerDialog(
                            ctx, { _, h, m -> onChangeTime(minToHhmm(h * 60 + m)) },
                            cur.substring(0, 2).toInt(), cur.substring(3, 5).toInt(), true
                        ).show()
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (oneOff) {
                        SmallButton("день") {
                            val cur = x.date?.let { LocalDate.parse(it) } ?: LocalDate.now()
                            DatePickerDialog(
                                ctx, { _, y, m, d -> onMoveDay(LocalDate.of(y, m + 1, d).toString()) },
                                cur.year, cur.monthValue - 1, cur.dayOfMonth
                            ).show()
                        }
                    }
                    SmallButton("изменить") { onEdit() }
                }
            }
        }
        HorizontalDivider(modifier = Modifier.padding(horizontal = 20.dp), color = Line, thickness = 0.5.dp)
    }
}

@Composable
fun WeekView(all: List<Item>, date: LocalDate, onDate: (LocalDate) -> Unit, onOpenDay: (LocalDate) -> Unit) {
    val clock = plannerClock()
    val today = clock.toLocalDate()
    val start = weekStart(date)
    val fmt = remember { DateTimeFormatter.ofPattern("EEE dd.MM", Locale("ru")) }
    val rangeFmt = remember { DateTimeFormatter.ofPattern("dd.MM") }

    Column {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            SmallButton("‹") { onDate(date.minusDays(7)) }
            Text(
                "${start.format(rangeFmt)} – ${start.plusDays(6).format(rangeFmt)}",
                fontFamily = Mono, fontSize = 15.sp, fontWeight = FontWeight.Medium
            )
            SmallButton("›") { onDate(date.plusDays(7)) }
        }
        HorizontalDivider(color = Line, thickness = 0.5.dp)
        LazyColumn {
            items(7) { i ->
                val d = start.plusDays(i.toLong())
                val day = dayEntries(all, d, today)
                val conf = conflicts(day).size
                val load = occupied(day).sumOf { it.to - it.from }
                val info = listOfNotNull(
                    if (day.isNotEmpty()) "${day.size} зап." else null,
                    if (load > 0) hm(load.toLong()) else null,
                    if (conf > 0) "пересечений: $conf" else null
                ).joinToString(" · ")

                Column(Modifier.clickable { onOpenDay(d) }.padding(horizontal = 20.dp, vertical = 12.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Box(
                            Modifier.then(if (d == today) Modifier.background(Look.ink) else Modifier)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                d.format(fmt), fontFamily = Mono, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                                color = if (d == today) Look.bg else Look.ink
                            )
                        }
                        Text(info, fontFamily = Mono, fontSize = 11.sp, color = Dim,
                            modifier = Modifier.weight(1f), textAlign = TextAlign.End)
                    }
                    Spacer(Modifier.height(6.dp))
                    DayTrack(day, if (d == today) clock.hour * 60 + clock.minute else -1, false)
                    Spacer(Modifier.height(6.dp))
                    if (day.isEmpty()) Text("пусто", fontSize = 13.sp, color = Dim)
                    day.take(5).forEach { e ->
                        val x = e.item
                        Row(Modifier.padding(vertical = 1.dp)) {
                            val range = when {
                                e.continued -> "до ${minToHhmm(e.end!!)}"
                                x.time == null -> "—"
                                x.durationMin == null -> x.time
                                else -> "${x.time}–${x.endLabel()}"
                            }
                            Text(range, fontFamily = Mono, fontSize = 12.sp, color = Color.LightGray, modifier = Modifier.width(112.dp))
                            Text(
                                x.title, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = if (e.done) Dim else Look.ink
                            )
                        }
                    }
                    if (day.size > 5) Text("ещё ${day.size - 5}", fontFamily = Mono, fontSize = 11.sp, color = Dim)
                }
                HorizontalDivider(modifier = Modifier.padding(horizontal = 20.dp), color = Line, thickness = 0.5.dp)
            }
            item { Spacer(Modifier.height(90.dp)) }
        }
    }
}

