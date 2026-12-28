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

// ---------- экран «Сегодня» ----------

@Composable
fun TodayScreen(
    items: List<Item>, tick: Int, ctx: Context, pad: PaddingValues, assistant: AssistantController, navigate: (Screen) -> Unit,
    onToggle: (DayEntry) -> Unit, onEdit: (Item) -> Unit
) {
    val clock = plannerClock()
    val today = clock.toLocalDate()
    val now = clock.hour * 60 + clock.minute
    val todays = dayEntries(items, today).filter { !it.continued || it.activeAt(now) || (it.item.needsCheck && !it.done) }
    val checkable = todays.filter { !it.continued && it.item.needsCheck }
    val done = checkable.count { it.done }
    val pending = todays.filter { it.start != null && !it.done }
    val current = pending.lastOrNull { it.activeAt(now) }
    val next = current ?: pending.firstOrNull { it.start!! > now }
        ?: pending.firstOrNull { it.item.needsCheck }
    val date = remember(today) { today.format(DateTimeFormatter.ofPattern("EEE · dd.MM", Locale("ru"))) }
    val screenMin = remember(tick,today) { if (ScreenTime.hasAccess(ctx)) ScreenTime.today(ctx).sumOf { it.minutes } else -1L }
    val streak = remember(items, today) { dayStreak(items) }
    val name = remember(tick) { AiSettings(ctx).userName }

    LazyColumn(Modifier.padding(pad)) {
        item {
            AssistantHero(
                assistant, name, date,
                remaining = checkable.size - done,
                modifier = if (assistant.messages.isEmpty() && !assistant.busy && assistant.pending == null)
                    Modifier else Modifier.fillParentMaxHeight(0.72f)
            )
        }
        item {
            Dashboard(next, current != null, pending.firstOrNull { it.start!! > now && it != next },
                todays, now, navigate, onEdit)
        }
        items(todays, key = { it.key }) { x ->
            Box(Modifier.padding(horizontal = 20.dp)) {
                ItemRow(x, onToggle = { onToggle(x) }, onEdit = { onEdit(x.item) })
            }
        }
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 20.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("экранное время", fontFamily = Mono, fontSize = 11.sp, color = Dim)
                    Text(
                        if (screenMin >= 0) hm(screenMin) else "—",
                        fontFamily = Mono, fontSize = 20.sp, fontWeight = FontWeight.Medium
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("серия", fontFamily = Mono, fontSize = 11.sp, color = Dim)
                    Text("$streak дн", fontFamily = Mono, fontSize = 20.sp, fontWeight = FontWeight.Medium)
                }
            }
            Spacer(Modifier.height(80.dp))
        }
    }
}

@Composable
fun ItemRow(entry: DayEntry, onToggle: () -> Unit, onEdit: () -> Unit) {
    val x = entry.item
    val done = entry.done
    val boxColor by animateColorAsState(if (done) Look.ink else Color.Transparent, tween(Look.value.speed), label = "check")
    Column(Modifier.clickable(onClick = onEdit)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(72.dp)) {
                Text(
                    x.time ?: "—", fontFamily = Mono, fontSize = 15.sp,
                    color = if (done || x.time == null) Dim else Look.ink
                )
                if (x.time != null && x.durationMin != null) {
                    Text(if (entry.continued) minToHhmm(entry.end!!) else x.endLabel(), fontFamily = Mono, fontSize = 12.sp, color = Dim)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(x.title, fontSize = 18.sp, color = if (done) Dim else Look.ink)
                if (x.note.isNotBlank()) {
                    Text(x.note, fontSize = 12.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(6.dp))
                val meta = listOfNotNull(
                    if (entry.overdue) "просрочено" else if (entry.continued) "со вчера" else null,
                    x.durationMin?.let { hm(it.toLong()) },
                    x.meta(x.type != ItemType.HABIT, includeEnd = false).ifEmpty { null }
                ).joinToString(" · ")
                if (meta.isNotEmpty()) Text(meta, fontFamily = Mono, fontSize = 11.sp, color = Dim)
                if (x.type == ItemType.HABIT && x.needsCheck) {
                    Spacer(Modifier.height(6.dp))
                    WeekDots(x.lastDays(7))
                }
            }
            Spacer(Modifier.width(12.dp))
            if (x.needsCheck) {
                Box(
                    Modifier.size(32.dp).clickable(onClick = onToggle).background(boxColor).border(1.5.dp, Look.ink),
                    contentAlignment = Alignment.Center
                ) {
                    if (done) Icon(Icons.Default.Check, contentDescription = "Готово", tint = Look.bg, modifier = Modifier.size(22.dp))
                }
            } else {
                Spacer(Modifier.size(32.dp))
            }
        }
        HorizontalDivider(color = Line, thickness = 0.5.dp)
    }
}

