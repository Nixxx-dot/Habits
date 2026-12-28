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

// ---------- аналитика ----------

@Composable
internal fun ActivityBars(days: List<DayPoint>, period: Int) {
    val step = if (period > 30) 7 else 1
    val values = days.chunked(step).map { c -> c.sumOf { it.done } }
    val labels = if (period == 7) days.map { DAY_LABELS[it.date.dayOfWeek.value - 1] } else emptyList()
    val max = (values.maxOrNull() ?: 0).coerceAtLeast(1)
    Row(
        Modifier.fillMaxWidth().height(96.dp),
        horizontalArrangement = Arrangement.spacedBy(if (values.size > 14) 2.dp else 6.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        values.forEach { v ->
            val h = if (v == 0) 2.dp else (92f * v / max).dp
            Box(Modifier.weight(1f).height(h).background(if (v == 0) Line else Look.ink))
        }
    }
    if (labels.isNotEmpty()) {
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            labels.forEach { l ->
                Text(
                    l, fontFamily = Mono, fontSize = 10.sp, color = Dim,
                    textAlign = TextAlign.Center, modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
fun AnalyticsScreen(all: List<Item>, pad: PaddingValues) {
    var period by remember { mutableStateOf(7) }
    val today = plannerClock().toLocalDate()
    val data = remember(all, period, today) { analytics(all, period,today) }
    val pct = if (data.scheduledTotal == 0) 0 else (data.doneTotal * 100f / data.scheduledTotal).roundToInt()
    val fmt = remember { DateTimeFormatter.ofPattern("dd.MM") }

    LazyColumn(Modifier.padding(pad)) {
        item {
            Column(Modifier.padding(horizontal = 20.dp)) {
                Text("Аналитика", fontSize = 36.sp, fontWeight = FontWeight.Medium, letterSpacing = (-1.5).sp)
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(7, 30, 90).forEach { n -> Chip("$n дн", period == n, 12.sp) { period = n } }
                }
                Spacer(Modifier.height(20.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    StatCell("выполнено", "${data.doneTotal}")
                    StatCell("выполнение", "$pct%")
                    StatCell("по плану", hm(data.doneMinutes))
                }
                Fold("План и факт по категориям"){TimeReport(all, period)}
                Spacer(Modifier.height(22.dp))
                Text(
                    if (period > 30) "активность по неделям" else "активность по дням",
                    fontFamily = Mono, fontSize = 11.sp, color = Dim
                )
                Spacer(Modifier.height(8.dp))
                ActivityBars(data.days, period)
                data.bestDay?.let {
                    Spacer(Modifier.height(10.dp))
                    Text("лучший день: ${it.date.format(fmt)} · ${it.done} дел", fontFamily = Mono, fontSize = 12.sp, color = Dim)
                }

                Spacer(Modifier.height(22.dp))
                Text("задачи", fontFamily = Mono, fontSize = 11.sp, color = Dim)
                Spacer(Modifier.height(4.dp))
                Text("выполнено ${data.tasksDone} · просрочено ${data.tasksOverdue}", fontSize = 16.sp)

                Spacer(Modifier.height(22.dp))
                Text("привычки", fontFamily = Mono, fontSize = 11.sp, color = Dim)
                if (data.habitRates.isEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text("Пока нет привычек.", color = Dim)
                }
            }
        }
        items(data.habitRates, key = { it.item.id }) { r ->
            Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(r.item.title, fontSize = 16.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (r.scheduled == 0) "—" else "${r.done}/${r.scheduled} · ${(r.done * 100f / r.scheduled).roundToInt()}%",
                        fontFamily = Mono, fontSize = 12.sp, color = Dim
                    )
                }
                Spacer(Modifier.height(6.dp))
                Segments(
                    10, if (r.scheduled == 0) 0 else (r.done * 10f / r.scheduled).roundToInt(),
                    height = 6.dp, gap = 3.dp
                )
            }
        }
        item { Spacer(Modifier.height(40.dp)) }
    }
}

