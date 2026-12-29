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

// ---------- редактор: все типы, периодичность, приоритет, длительность, категория, быстрые действия ----------

enum class QuickAction { TOMORROW, POSTPONE, RESTORE, ARCHIVE }

private enum class RepeatMode { DAILY, DAYS, INTERVAL }

@Composable
internal fun CatChip(label: String, onClick: () -> Unit) {
    Box(
        Modifier.border(1.dp, Line).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp)
    ) { Text("#$label", fontFamily = Mono, fontSize = 12.sp) }
}

@Composable
fun ItemDialog(
    initial: Item?,
    defaultType: ItemType,
    defaultDate: String?,
    goals: List<Item>,
    categories: List<String>,
    onDismiss: () -> Unit,
    onSave: (Item) -> Unit,
    onDelete: (Item) -> Unit,
    onQuick: (QuickAction, Item) -> Unit,
    onStats: (Item) -> Unit
) {
    val ctx = LocalContext.current
    var type by remember { mutableStateOf(initial?.type ?: defaultType) }
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var note by remember { mutableStateOf(initial?.note ?: "") }
    var category by remember { mutableStateOf(initial?.category ?: "") }
    var priority by remember { mutableStateOf(initial?.priority ?: 0) }
    var endTime by remember {
        mutableStateOf(initial?.takeIf { it.durationMin != null && it.time != null }?.let { minToHhmm(it.endMin() ?: 0) })
    }
    var time by remember { mutableStateOf(initial?.time) }
    var date by remember { mutableStateOf(if (initial == null) defaultDate else initial.date) }
    var days by remember { mutableStateOf(initial?.repeatDays ?: emptySet()) }
    var goalId by remember { mutableStateOf(initial?.goalId) }
    var goalMenu by remember { mutableStateOf(false) }
    var repeatMode by remember {
        mutableStateOf(
            when {
                initial?.intervalDays != null -> RepeatMode.INTERVAL
                initial != null && initial.type == ItemType.HABIT && initial.repeatDays.isNotEmpty() -> RepeatMode.DAYS
                else -> RepeatMode.DAILY
            }
        )
    }
    var interval by remember { mutableStateOf(initial?.intervalDays ?: 2) }
    var needsCheck by remember { mutableStateOf(initial?.needsCheck ?: (defaultType != ItemType.EVENT)) }
    var checkTouched by remember { mutableStateOf(false) }
    var remindMin by remember { mutableStateOf(initial?.remindMin) }
    var remindAt by remember { mutableStateOf(initial?.remindAt) }

    // событие должно быть привязано к дате или к дням недели, иначе оно нигде не появится
    val t0 = time
    val e0 = endTime
    val span = if (t0 != null && e0 != null) durationBetween(t0, e0) else null
    val endOk = e0 == null || t0 == null || span != null
    val canSave = title.isNotBlank() && endOk && (type != ItemType.EVENT || date != null || days.isNotEmpty())
    val showDate = type != ItemType.HABIT || repeatMode == RepeatMode.INTERVAL

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Новая запись" else "Изменить") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ItemType.values().forEach { t ->
                        Chip(typeName(t), type == t, 10.sp) {
                            type = t
                            if (!checkTouched && initial == null) needsCheck = (t != ItemType.EVENT)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    title, { title = it }, label = { Text("Название") },shape=Look.shape,
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                if(type==ItemType.EVENT && date==null && days.isEmpty())
                    Text("Для события выбери дату или дни недели.",Modifier.padding(top=6.dp),color=Look.ink,fontSize=13.sp)
        Fold("Подробности и отметка"){
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    note, { note = it }, label = { Text("Примечание") },
                    minLines = 2, maxLines = 4, modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    category, { category = it }, label = { Text("Категория") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                val suggestions = categories.filter { it != category }.take(8)
                if (suggestions.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        suggestions.forEach { c -> CatChip(c) { category = c } }
                    }
                }

                if (type != ItemType.GOAL) {
                    Spacer(Modifier.height(16.dp))
                    Text("отметка", fontFamily = Mono, fontSize = 11.sp, color = Dim)
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Chip("нужна галочка", needsCheck, 11.sp) { needsCheck = true; checkTouched = true }
                        Chip("фиксированное", !needsCheck, 11.sp) { needsCheck = false; checkTouched = true }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (needsCheck) "Нужно сделать и отметить: идёт в счётчик и статистику."
                        else "Просто стоит в расписании: без галочки, в статистику не входит.",
                        fontSize = 12.sp, color = Dim
                    )
                }
                if (type == ItemType.TASK) {
                Spacer(Modifier.height(16.dp))
                Text("приоритет", fontFamily = Mono, fontSize = 11.sp, color = Dim)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("нет", "!", "!!", "!!!").forEachIndexed { i, l ->
                        Chip(l, priority == i, 12.sp) { priority = i }
                    }
                }
                }
        }

                if (type != ItemType.GOAL) {
                    Spacer(Modifier.height(16.dp))
                    Text("Начало",fontSize=14.sp,color=Dim)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            onClick = {
                                val cur = time ?: "08:00"
                                TimePickerDialog(
                                    ctx, { _, h, m -> time = minToHhmm(h * 60 + m) },
                                    cur.substring(0, 2).toInt(), cur.substring(3, 5).toInt(), true
                                ).show()
                            },
                            shape = Look.shape,
                            border = BorderStroke(1.dp, Look.ink)
                        ) { Text(time ?: "Указать", fontFamily = Mono) }
                        if (time != null) TextButton(onClick = { time = null; endTime = null }) { Text("Сбросить") }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text("Окончание",fontSize=14.sp,color=Dim)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            onClick = {
                                val st = time
                                val cur = endTime ?: st?.let { minToHhmm(hhmmToMin(it) + 60) } ?: "09:00"
                                TimePickerDialog(
                                    ctx, { _, h, m -> endTime = minToHhmm(h * 60 + m) },
                                    cur.substring(0, 2).toInt(), cur.substring(3, 5).toInt(), true
                                ).show()
                            },
                            enabled = time != null,
                            shape = Look.shape,
                            border = BorderStroke(1.dp, Look.ink)
                        ) { Text(endTime ?: "Указать", fontFamily = Mono) }
                        if (endTime != null) TextButton(onClick = { endTime = null }) { Text("Сбросить") }
                    }
                    if (time == null) {
                        Text("Без времени дело появится в списке на день.",fontSize=12.sp,color=Dim)
                    } else if (!endOk) {
                        Text("Начало и окончание совпадают", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    } else if (span != null && t0 != null && e0 != null) {
                        val suffix = if (hhmmToMin(e0) < hhmmToMin(t0)) " · окончание на следующий день" else ""
                        Text("Длительность · "+hm(span.toLong())+suffix,Modifier.fillMaxWidth().tile().padding(10.dp),fontSize=14.sp,color=Look.ink)
                    }
                }

                if (type != ItemType.GOAL) {
        Fold("Напоминание"){
                    if(!ctx.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled())
                        NotificationAccess(ctx)
                    Spacer(Modifier.height(16.dp))
                    Text("напоминание", fontFamily = Mono, fontSize = 11.sp, color = Dim)
                    Spacer(Modifier.height(6.dp))
                    listOf(
                        listOf<Pair<Int?, String>>(null to "обычное", -1 to "нет", 0 to "в начале", 5 to "за 5", 10 to "за 10"),
                        listOf<Pair<Int?, String>>(15 to "за 15", 30 to "за 30", 60 to "за 1 ч", 120 to "за 2 ч", 1440 to "за 1 д")
                    ).forEach { rowOptions ->
                        Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            rowOptions.forEach { (v, l) ->
                                Chip(l, remindAt == null && remindMin == v, 10.sp) { remindMin = v; remindAt = null }
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("или в точное время дня", fontFamily = Mono, fontSize = 11.sp, color = Dim)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            onClick = {
                                val cur = remindAt ?: time ?: "09:00"
                                TimePickerDialog(
                                    ctx, { _, h, m -> remindAt = minToHhmm(h * 60 + m); remindMin = null },
                                    cur.substring(0, 2).toInt(), cur.substring(3, 5).toInt(), true
                                ).show()
                            },
                            shape = Look.shape,
                            border = BorderStroke(1.dp, Look.ink)
                        ) { Text(remindAt ?: "не задано", fontFamily = Mono) }
                        if (remindAt != null) TextButton(onClick = { remindAt = null }) { Text("Сбросить") }
                    }
                    val st = time
                    val rm = remindMin
                    Text(
                        when {
                            remindAt != null -> "напомнит в $remindAt в день дела"
                            rm == -1 -> "напоминаний не будет"
                            st == null -> "нет времени начала: напомнить можно только в точное время дня"
                            rm == null -> if (needsCheck) "обычное: в момент начала" else "обычное: за 10 минут до начала"
                            rm == 0 -> "в момент начала"
                            else -> "за ${Reminders.leadText(rm)} до начала"
                        },
                        fontSize = 12.sp, color = Dim
                    )
        }
                }

                if (showDate) {
                    Spacer(Modifier.height(16.dp))
                    Text(
                        when (type) {
                            ItemType.HABIT -> "начало отсчёта (по умолчанию сегодня)"
                            ItemType.TASK -> "срок (без срока задача попадёт во «Входящие»)"
                            ItemType.GOAL -> "срок (необязательно)"
                            else -> "дата"
                        },
                        fontFamily = Mono, fontSize = 11.sp, color = Dim
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            onClick = {
                                val cur = date?.let { LocalDate.parse(it) } ?: LocalDate.now()
                                DatePickerDialog(
                                    ctx, { _, y, m, d -> date = LocalDate.of(y, m + 1, d).toString() },
                                    cur.year, cur.monthValue - 1, cur.dayOfMonth
                                ).show()
                            },
                            shape = Look.shape,
                            border = BorderStroke(1.dp, Look.ink)
                        ) { Text(date?.let { dateShort(it) } ?: "не задана", fontFamily = Mono) }
                        if (date != null) TextButton(onClick = { date = null }) { Text("Сбросить") }
                    }
                }

                if (type == ItemType.HABIT) {
                    Spacer(Modifier.height(16.dp))
                    Text("периодичность", fontFamily = Mono, fontSize = 11.sp, color = Dim)
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Chip("каждый день", repeatMode == RepeatMode.DAILY, 10.sp) { repeatMode = RepeatMode.DAILY }
                        Chip("по дням", repeatMode == RepeatMode.DAYS, 10.sp) { repeatMode = RepeatMode.DAYS }
                        Chip("каждые N дн", repeatMode == RepeatMode.INTERVAL, 10.sp) { repeatMode = RepeatMode.INTERVAL }
                    }
                    if (repeatMode == RepeatMode.DAYS) {
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            DAY_LABELS.forEachIndexed { i, label ->
                                val d = i + 1
                                Chip(label, d in days, 12.sp) { days = if (d in days) days - d else days + d }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (days.isEmpty()) "выбери дни, иначе привычка будет каждый день" else "только по выбранным дням",
                            fontSize = 12.sp, color = Dim
                        )
                    }
                    if (repeatMode == RepeatMode.INTERVAL) {
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf(2, 3, 4, 5, 7, 10, 14).forEach { n ->
                                Chip("$n", interval == n, 12.sp) { interval = n }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "раз в $interval дн, начиная с " + (date?.let { dateShort(it) } ?: "сегодня"),
                            fontSize = 12.sp, color = Dim
                        )
                    }
                }

                if (type == ItemType.EVENT) {
                    Spacer(Modifier.height(16.dp))
                    Text("повтор по дням", fontFamily = Mono, fontSize = 11.sp, color = Dim)
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        DAY_LABELS.forEachIndexed { i, label ->
                            val d = i + 1
                            Chip(label, d in days, 12.sp) { days = if (d in days) days - d else days + d }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (days.isEmpty()) "разовое: в указанную дату" else "повторяется по выбранным дням",
                        fontSize = 12.sp, color = Dim
                    )
                }

                if (type != ItemType.GOAL && goals.isNotEmpty()) {
        Fold("Связать с целью"){
                    Spacer(Modifier.height(16.dp))
                    Text("цель", fontFamily = Mono, fontSize = 11.sp, color = Dim)
                    Box {
                        OutlinedButton(
                            onClick = { goalMenu = true },
                            shape = Look.shape,
                            border = BorderStroke(1.dp, Look.ink)
                        ) { Text(goals.firstOrNull { it.id == goalId }?.title ?: "без цели", maxLines = 1) }
                        DropdownMenu(expanded = goalMenu, onDismissRequest = { goalMenu = false }) {
                            DropdownMenuItem(text = { Text("без цели") }, onClick = { goalId = null; goalMenu = false })
                            goals.forEach { g ->
                                DropdownMenuItem(text = { Text(g.title) }, onClick = { goalId = g.id; goalMenu = false })
                            }
                        }
                    }
        }
                }

                if (initial != null) {
        Fold("Действия с записью"){
                    Spacer(Modifier.height(12.dp))
                    val canTomorrow = (initial.type == ItemType.TASK) ||
                        (initial.type == ItemType.EVENT && initial.repeatDays.isEmpty())
                    Row {
                        if (canTomorrow) TextButton(onClick = { onQuick(QuickAction.TOMORROW, initial) }) { Text("На завтра") }
                        if (initial.status == ItemStatus.POSTPONED) {
                            TextButton(onClick = { onQuick(QuickAction.RESTORE, initial) }) { Text("Вернуть") }
                        } else {
                            TextButton(onClick = { onQuick(QuickAction.POSTPONE, initial) }) {
                                Text(if (initial.type == ItemType.HABIT) "Пауза" else "Отложить")
                            }
                        }
                        if (initial.type == ItemType.HABIT) {
                            TextButton(onClick = { onStats(initial) }) { Text("Статистика") }
                        }
                    }
                    Row {
                        if (initial.status == ItemStatus.ARCHIVED) {
                            TextButton(onClick = { onQuick(QuickAction.RESTORE, initial) }) { Text("Из архива") }
                        } else {
                            TextButton(onClick = { onQuick(QuickAction.ARCHIVE, initial) }) { Text("В архив") }
                        }
                        TextButton(onClick = { onDelete(initial) }) { Text("Удалить") }
                    }
        }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSave,
                onClick = {
                    val base = initial ?: Item(id = UUID.randomUUID().toString(), title = "")
                    val tS = time
                    val tE = endTime
                    val durationOut: Int? = when {
                        type == ItemType.GOAL -> null
                        tS != null && tE != null -> span
                        tS != null -> null
                        else -> initial?.takeIf { it.time == null }?.durationMin
                    }
                    val habitInterval = type == ItemType.HABIT && repeatMode == RepeatMode.INTERVAL
                    onSave(
                        base.copy(
                            type = type,
                            title = title.trim(),
                            note = note.trim(),
                            category = category.trim(),
                            priority = if (type == ItemType.TASK) priority else 0,
                            needsCheck = if (type == ItemType.GOAL) true else needsCheck,
                            remindMin = if (type == ItemType.GOAL) null else remindMin,
                            remindAt = if (type == ItemType.GOAL) null else remindAt,
                            durationMin = durationOut,
                            time = if (type == ItemType.GOAL) null else time,
                            date = when {
                                type == ItemType.HABIT -> if (habitInterval) (date ?: LocalDate.now().toString()) else null
                                else -> date
                            },
                            repeatDays = when (type) {
                                ItemType.HABIT -> if (repeatMode == RepeatMode.DAYS && days.size < 7) days else emptySet()
                                ItemType.EVENT -> days
                                else -> emptySet()
                            },
                            intervalDays = if (habitInterval) interval else null,
                            goalId = if (type == ItemType.GOAL) null else goalId
                        )
                    )
                }
            ) { Text(if (initial == null) "Добавить" else "Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}
