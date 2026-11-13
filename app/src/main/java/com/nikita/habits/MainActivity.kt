package com.nikita.habits

import android.Manifest
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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

class MainActivity : ComponentActivity() {

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Все обычные (runtime) разрешения запрашиваем сразу, для удобства тестирования.
        val wanted = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            add(Manifest.permission.CAMERA)
            if (Build.VERSION.SDK_INT >= 33) {
                add(Manifest.permission.POST_NOTIFICATIONS)
                add(Manifest.permission.READ_MEDIA_IMAGES)
                add(Manifest.permission.READ_MEDIA_VIDEO)
                add(Manifest.permission.READ_MEDIA_AUDIO)
            } else {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (wanted.isNotEmpty()) permLauncher.launch(wanted.toTypedArray())

        val store = ItemStore(this)
        Reminders.scheduleAll(this, store.load())
        setContent { Theme { App(store) } }
    }
}

// ---------- тема: только чёрное, белое и серое ----------

private val Dim = Color(0xFF8A8A8A)
private val Line = Color(0xFF3A3A3A)
private val Mono = FontFamily.Monospace
private val Square = RoundedCornerShape(0.dp)

private val Scheme = darkColorScheme(
    primary = Color.White, onPrimary = Color.Black,
    background = Color.Black, onBackground = Color.White,
    surface = Color.Black, onSurface = Color.White,
    surfaceVariant = Color(0xFF111111), onSurfaceVariant = Dim,
    outline = Line,
    surfaceContainerHigh = Color(0xFF111111),
    surfaceContainerHighest = Color(0xFF1A1A1A),
)

@Composable
fun Theme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = Scheme,
    shapes = Shapes(Square, Square, Square, Square, Square),
    content = content
)

enum class Screen(val label: String) {
    Today("Сегодня"),
    ScreenTime("Экранное время"),
    Analytics("Аналитика"),
    Coach("Коуч"),
    Block("Блокировка"),
    Settings("Настройки"),
}

// ---------- помощники ----------

private fun toMin(t: String) = t.substring(0, 2).toInt() * 60 + t.substring(3, 5).toInt()

private fun nextUp(todays: List<Item>): Item? {
    val now = LocalTime.now().let { it.hour * 60 + it.minute }
    val pending = todays.filter { !it.isDone() && it.time != null }.sortedBy { toMin(it.time!!) }
    return pending.firstOrNull { toMin(it.time!!) >= now } ?: pending.firstOrNull()
}

/** Серия дней, в которые выполнено всё запланированное. Пустые дни пропускаются. */
private fun dayStreak(items: List<Item>): Int {
    val today = LocalDate.now()
    var day = today
    var n = 0
    repeat(730) {
        val s = items.filter { it.occursOn(day) }
        if (s.isNotEmpty()) {
            if (s.all { it.isDone(day) }) n++ else if (day != today) return n
        }
        day = day.minusDays(1)
    }
    return n
}

private fun hm(min: Long) = "${min / 60}:${(min % 60).toString().padStart(2, '0')}"

// ---------- главный каркас с боковым меню ----------

@Composable
fun App(store: ItemStore) {
    val ctx = LocalContext.current
    var items by remember { mutableStateOf(store.load()) }
    var screen by remember { mutableStateOf(Screen.Today) }
    var showEditor by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Item?>(null) }
    var toDelete by remember { mutableStateOf<Item?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    fun update(new: List<Item>) { items = new; store.save(new) }

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = Color.Black, drawerShape = RectangleShape) {
                Text(
                    "привычки", fontFamily = Mono, fontSize = 13.sp, color = Dim,
                    modifier = Modifier.padding(start = 20.dp, top = 28.dp, bottom = 20.dp)
                )
                Screen.values().forEach { s ->
                    val sel = s == screen
                    Box(
                        Modifier.fillMaxWidth()
                            .background(if (sel) Color.White else Color.Black)
                            .clickable { screen = s; scope.launch { drawer.close() } }
                            .padding(horizontal = 20.dp, vertical = 18.dp)
                    ) {
                        Text(
                            s.label, fontSize = 20.sp, fontWeight = FontWeight.Medium,
                            color = if (sel) Color.Black else Color.White
                        )
                    }
                }
            }
        }
    ) {
        Scaffold(
            containerColor = Color.Black,
            topBar = {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Icon(
                        Icons.Default.Menu, contentDescription = "Меню", tint = Color.White,
                        modifier = Modifier.size(28.dp).clickable { scope.launch { drawer.open() } }
                    )
                    Text(screen.label.lowercase(), fontFamily = Mono, fontSize = 13.sp, color = Dim)
                }
            },
            floatingActionButton = {
                if (screen == Screen.Today) {
                    FloatingActionButton(
                        onClick = { editing = null; showEditor = true }, shape = RectangleShape,
                        containerColor = Color.White, contentColor = Color.Black
                    ) { Icon(Icons.Default.Add, contentDescription = "Добавить") }
                }
            }
        ) { pad ->
            when (screen) {
                Screen.Today -> TodayScreen(
                    items, tick, ctx, pad,
                    onToggle = { x ->
                        val today = LocalDate.now().toString()
                        update(items.map {
                            if (it.id == x.id)
                                it.copy(doneDates = if (x.isDone()) it.doneDates - today else it.doneDates + today)
                            else it
                        })
                    },
                    onEdit = { editing = it; showEditor = true }
                )
                Screen.ScreenTime -> ScreenTimeScreen(ctx, tick, pad)
                Screen.Analytics -> Placeholder(pad, "Аналитика", "Нейросеть разберёт твою статистику и подскажет, где ты проседаешь.")
                Screen.Coach -> Placeholder(pad, "Коуч", "Чат с нейросетью. Там же можно будет добавлять задачи словами.")
                Screen.Block -> Placeholder(pad, "Блокировка", "Ограничения для отвлекающих приложений.")
                Screen.Settings -> SettingsScreen(ctx, pad)
            }
        }
    }

    if (showEditor) ItemDialog(
        initial = editing,
        onDismiss = { showEditor = false },
        onSave = { saved ->
            val exists = items.any { it.id == saved.id }
            update(if (exists) items.map { if (it.id == saved.id) saved else it } else items + saved)
            Reminders.schedule(ctx, saved)   // пересоздаёт или снимает напоминание
            showEditor = false
        },
        onDelete = { showEditor = false; toDelete = it }
    )

    toDelete?.let { h ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Удалить «${h.title}»") },
            text = { Text("Запись и вся её история пропадут.") },
            confirmButton = {
                TextButton(onClick = {
                    Reminders.cancel(ctx, h)
                    update(items.filter { it.id != h.id })
                    toDelete = null
                }) { Text("Удалить") }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Отмена") } }
        )
    }
}

// ---------- сегменты: общий визуальный язык ----------

@Composable
fun Segments(total: Int, filled: Int, height: Dp = 10.dp, gap: Dp = 4.dp, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
        repeat(total) { i ->
            Box(
                Modifier.weight(1f).height(height).then(
                    if (i < filled) Modifier.background(Color.White)
                    else Modifier.border(1.dp, Color.White)
                )
            )
        }
    }
}

@Composable
fun WeekDots(days: List<Boolean>) {
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        days.forEach { d ->
            Box(
                Modifier.width(14.dp).height(5.dp).then(
                    if (d) Modifier.background(Dim) else Modifier.border(1.dp, Line)
                )
            )
        }
    }
}

// ---------- экран «Сегодня» ----------

@Composable
fun TodayScreen(
    items: List<Item>, tick: Int, ctx: Context, pad: PaddingValues,
    onToggle: (Item) -> Unit, onEdit: (Item) -> Unit
) {
    val today = LocalDate.now()
    // по времени; записи без времени в конце
    val todays = items.filter { it.occursOn(today) }
        .sortedWith(compareBy<Item>({ it.time == null }, { it.time }))
    val done = todays.count { it.isDone() }
    val next = nextUp(todays)
    val date = remember { today.format(DateTimeFormatter.ofPattern("EEE · dd.MM", Locale("ru"))) }
    val screenMin = remember(tick) { if (ScreenTime.hasAccess(ctx)) ScreenTime.today(ctx).sumOf { it.minutes } else -1L }
    val streak = dayStreak(items)

    LazyColumn(Modifier.padding(pad)) {
        item {
            Column(Modifier.padding(horizontal = 20.dp)) {
                Text("Сегодня", fontSize = 46.sp, fontWeight = FontWeight.Medium, letterSpacing = (-2).sp)
                Text(date, fontFamily = Mono, fontSize = 13.sp, color = Dim)
                Spacer(Modifier.height(16.dp))
                Segments(todays.size, done)
                Spacer(Modifier.height(18.dp))
            }
        }
        item {
            Row(
                Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (next != null) {
                    Column {
                        Text("дальше", fontFamily = Mono, fontSize = 11.sp, color = Color.Black)
                        Text(next.title, fontSize = 20.sp, fontWeight = FontWeight.Medium, color = Color.Black)
                    }
                    Text(
                        next.time ?: "", fontFamily = Mono, fontSize = 34.sp,
                        fontWeight = FontWeight.Medium, color = Color.Black
                    )
                } else {
                    Text(
                        if (todays.isEmpty()) "на сегодня пусто" else "на сегодня всё",
                        fontSize = 20.sp, fontWeight = FontWeight.Medium, color = Color.Black
                    )
                }
            }
        }
        items(todays, key = { it.id }) { x ->
            Box(Modifier.padding(horizontal = 20.dp)) {
                ItemRow(x, onToggle = { onToggle(x) }, onEdit = { onEdit(x) })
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
fun ItemRow(x: Item, onToggle: () -> Unit, onEdit: () -> Unit) {
    val done = x.isDone()
    Column(Modifier.clickable(onClick = onEdit)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(24.dp).clickable(onClick = onToggle).then(
                    if (done) Modifier.background(Color.White) else Modifier.border(1.5.dp, Color.White)
                ),
                contentAlignment = Alignment.Center
            ) {
                if (done) Icon(Icons.Default.Check, contentDescription = "Готово", tint = Color.Black, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(x.title, fontSize = 18.sp, color = if (done) Dim else Color.White)
                if (x.note.isNotBlank()) {
                    Text(x.note, fontSize = 12.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(6.dp))
                WeekDots(x.lastDays(7))
            }
            Text(x.time ?: "—", fontFamily = Mono, fontSize = 15.sp, color = if (done || x.time == null) Dim else Color.White)
        }
        HorizontalDivider(color = Line, thickness = 0.5.dp)
    }
}

// ---------- экран «Экранное время» с иконками ----------

@Composable
fun ScreenTimeScreen(ctx: Context, tick: Int, pad: PaddingValues) {
    val allowed = remember(tick) { ScreenTime.hasAccess(ctx) }
    Column(Modifier.padding(pad).padding(horizontal = 20.dp)) {
        Text("Экранное время", fontSize = 36.sp, fontWeight = FontWeight.Medium, letterSpacing = (-1.5).sp)
        Spacer(Modifier.height(16.dp))
        if (!allowed) {
            Text("Нужен доступ к статистике использования.", color = Dim)
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = {
                    ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                },
                shape = RectangleShape,
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)
            ) { Text("Открыть настройки") }
        } else {
            val usage = remember(tick) { ScreenTime.today(ctx) }
            val total = usage.sumOf { it.minutes }
            Text("сегодня всего", fontFamily = Mono, fontSize = 11.sp, color = Dim)
            Text(hm(total), fontFamily = Mono, fontSize = 64.sp, fontWeight = FontWeight.Medium, letterSpacing = (-3).sp)
            Spacer(Modifier.height(20.dp))
            val max = (usage.firstOrNull()?.minutes ?: 1L).coerceAtLeast(1L)
            LazyColumn {
                items(usage.take(10), key = { it.pkg }) { u ->
                    val icon = remember(u.pkg) {
                        runCatching {
                            ctx.packageManager.getApplicationIcon(u.pkg).toBitmap(96, 96).asImageBitmap()
                        }.getOrNull()
                    }
                    Column(Modifier.padding(vertical = 10.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            if (icon != null) {
                                Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(32.dp))
                            } else {
                                Spacer(Modifier.size(32.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(u.name, fontSize = 16.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${u.minutes} мин", fontFamily = Mono, fontSize = 14.sp, color = Dim)
                        }
                        Spacer(Modifier.height(8.dp))
                        Segments(10, ((u.minutes.toFloat() / max) * 10).roundToInt().coerceIn(1, 10), height = 6.dp, gap = 3.dp)
                    }
                }
            }
        }
    }
}

// ---------- настройки: особые разрешения ----------

@Composable
fun SettingsScreen(ctx: Context, pad: PaddingValues) {
    val pkg = Uri.parse("package:${ctx.packageName}")
    fun open(i: Intent) { runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }

    Column(Modifier.padding(pad).padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
        Text("Настройки", fontSize = 36.sp, fontWeight = FontWeight.Medium, letterSpacing = (-1.5).sp)
        Spacer(Modifier.height(20.dp))
        Text("разрешения", fontFamily = Mono, fontSize = 11.sp, color = Dim)
        PermRow("Точные напоминания") {
            if (Build.VERSION.SDK_INT >= 31) open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg))
        }
        PermRow("Статистика использования") { open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        PermRow("Поверх других окон") { open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg)) }
        PermRow("Работа в фоне, батарея") { open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg)) }
        PermRow("Все разрешения приложения") { open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)) }
    }
}

@Composable
fun PermRow(label: String, onClick: () -> Unit) {
    Column(Modifier.clickable(onClick = onClick)) {
        Text(label, fontSize = 17.sp, modifier = Modifier.padding(vertical = 16.dp))
        HorizontalDivider(color = Line, thickness = 0.5.dp)
    }
}

// ---------- заглушки будущих разделов ----------

@Composable
fun Placeholder(pad: PaddingValues, title: String, text: String) {
    Column(Modifier.padding(pad).padding(horizontal = 20.dp)) {
        Text(title, fontSize = 36.sp, fontWeight = FontWeight.Medium, letterSpacing = (-1.5).sp)
        Spacer(Modifier.height(16.dp))
        Segments(5, 0)
        Spacer(Modifier.height(16.dp))
        Text("скоро", fontFamily = Mono, fontSize = 13.sp, color = Dim)
        Spacer(Modifier.height(8.dp))
        Text(text, color = Dim)
    }
}

// ---------- редактор: добавление и изменение ----------

private val DAY_LABELS = listOf("пн", "вт", "ср", "чт", "пт", "сб", "вс")

@Composable
fun ItemDialog(
    initial: Item?,
    onDismiss: () -> Unit,
    onSave: (Item) -> Unit,
    onDelete: (Item) -> Unit
) {
    val ctx = LocalContext.current
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var note by remember { mutableStateOf(initial?.note ?: "") }
    var time by remember { mutableStateOf(initial?.time) }
    var days by remember { mutableStateOf(initial?.repeatDays ?: emptySet()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Новая привычка" else "Изменить") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    title, { title = it }, label = { Text("Название") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    note, { note = it }, label = { Text("Примечание") },
                    minLines = 2, maxLines = 4, modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(16.dp))
                Text("время (необязательно)", fontFamily = Mono, fontSize = 11.sp, color = Dim)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        onClick = {
                            val cur = time ?: "08:00"
                            TimePickerDialog(
                                ctx, { _, h, m -> time = String.format("%02d:%02d", h, m) },
                                cur.substring(0, 2).toInt(), cur.substring(3, 5).toInt(), true
                            ).show()
                        },
                        shape = RectangleShape,
                        border = BorderStroke(1.dp, Color.White)
                    ) { Text(time ?: "не задано", fontFamily = Mono) }
                    if (time != null) {
                        TextButton(onClick = { time = null }) { Text("убрать") }
                    }
                }

                Spacer(Modifier.height(16.dp))
                Text("повтор", fontFamily = Mono, fontSize = 11.sp, color = Dim)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    DAY_LABELS.forEachIndexed { i, label ->
                        val d = i + 1
                        val on = d in days
                        Box(
                            Modifier.weight(1f).height(40.dp)
                                .then(if (on) Modifier.background(Color.White) else Modifier.border(1.dp, Color.White))
                                .clickable { days = if (on) days - d else days + d },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(label, fontFamily = Mono, fontSize = 12.sp, color = if (on) Color.Black else Color.White)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    if (days.isEmpty() || days.size == 7) "каждый день" else "только по выбранным дням",
                    fontSize = 12.sp, color = Dim
                )

                if (initial != null) {
                    Spacer(Modifier.height(12.dp))
                    TextButton(onClick = { onDelete(initial) }) { Text("Удалить") }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = title.isNotBlank(),
                onClick = {
                    val base = initial ?: Item(id = UUID.randomUUID().toString(), title = "")
                    onSave(
                        base.copy(
                            title = title.trim(),
                            note = note.trim(),
                            time = time,
                            repeatDays = if (days.size == 7) emptySet() else days
                        )
                    )
                }
            ) { Text(if (initial == null) "Добавить" else "Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}
