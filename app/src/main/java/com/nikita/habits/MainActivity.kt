package com.nikita.habits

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

        val repo = ItemRepository.get(this)
        Reminders.scheduleAll(this, repo.all())
        setContent { Theme { App(repo) } }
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
    Base("Расписание"),
    Inbox("Inbox"),
    ScreenTime("Экранное время"),
    Analytics("Аналитика"),
    Coach("Коуч"),
    Block("Блокировка"),
    Archive("Архив"),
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
        val s = items.filter { it.type == ItemType.HABIT && it.occursOn(day) }
        if (s.isNotEmpty()) {
            if (s.all { it.isDone(day) }) n++ else if (day != today) return n
        }
        day = day.minusDays(1)
    }
    return n
}

private fun hm(min: Long): String {
    val h = min / 60
    val m = min % 60
    return when {
        h == 0L -> "$m мин"
        m == 0L -> "$h ч"
        else -> "$h ч $m мин"
    }
}

// ---------- главный каркас с боковым меню ----------

@Composable
fun App(repo: ItemRepository) {
    val ctx = LocalContext.current
    var items by remember { mutableStateOf(repo.all()) }
    var screen by remember { mutableStateOf(Screen.Today) }
    var showEditor by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Item?>(null) }
    var toDelete by remember { mutableStateOf<Item?>(null) }
    var newType by remember { mutableStateOf(ItemType.HABIT) }
    var baseFilter by remember { mutableStateOf<ItemType?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    fun refresh() { items = repo.all() }
    val inboxCount = items.count { it.inInbox }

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
                            s.label + (if (s == Screen.Inbox && inboxCount > 0) "  $inboxCount" else ""), fontSize = 20.sp, fontWeight = FontWeight.Medium,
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
                    
                }
            },
            floatingActionButton = {
                if (screen == Screen.Today || screen == Screen.Base) {
                    FloatingActionButton(
                        onClick = {
                            editing = null
                            newType = if (screen == Screen.Base) baseFilter ?: ItemType.HABIT else ItemType.HABIT
                            showEditor = true
                        }, shape = RectangleShape,
                        containerColor = Color.White, contentColor = Color.Black
                    ) { Icon(Icons.Default.Add, contentDescription = "Добавить") }
                }
            }
        ) { pad ->
            when (screen) {
                Screen.Today -> TodayScreen(
                    items, tick, ctx, pad,
                    onToggle = { x -> repo.setDone(x.id, LocalDate.now(), !x.isDone()); refresh() },
                    onEdit = { editing = it; showEditor = true }
                )
                Screen.Base -> BaseScreen(items, pad, baseFilter, { baseFilter = it }, onEdit = { editing = it; showEditor = true })
                Screen.Inbox -> InboxScreen(
                    items, pad,
                    onAdd = { text ->
                        repo.create(Item(id = UUID.randomUUID().toString(), type = ItemType.TASK, title = text))
                        refresh()
                    },
                    onSchedule = { x, offset ->
                        repo.reschedule(x.id, LocalDate.now().plusDays(offset.toLong()).toString())
                        repo.find(x.id)?.let { Reminders.schedule(ctx, it) }
                        refresh()
                    },
                    onEdit = { editing = it; showEditor = true }
                )
                Screen.ScreenTime -> ScreenTimeScreen(ctx, tick, pad)
                Screen.Analytics -> Placeholder(pad, "Аналитика", "Нейросеть разберёт твою статистику и подскажет, где ты проседаешь.")
                Screen.Coach -> Placeholder(pad, "Коуч", "Чат с нейросетью. Там же можно будет добавлять задачи словами.")
                Screen.Block -> Placeholder(pad, "Блокировка", "Ограничения для отвлекающих приложений.")
                Screen.Archive -> ArchiveScreen(
                    items, pad,
                    onRestore = { x ->
                        repo.restore(x.id)
                        repo.find(x.id)?.let { Reminders.schedule(ctx, it) }
                        refresh()
                    },
                    onArchiveCompleted = { repo.archiveCompleted(); refresh() },
                    onEdit = { editing = it; showEditor = true }
                )
                Screen.Settings -> SettingsScreen(ctx, repo, pad, onChanged = { refresh() })
            }
        }
    }

    if (showEditor) ItemDialog(
        initial = editing,
        defaultType = newType,
        goals = items.filter { it.type == ItemType.GOAL && it.id != editing?.id },
        categories = items.map { it.category }.filter { it.isNotBlank() }.distinct(),
        onDismiss = { showEditor = false },
        onSave = { saved ->
            if (items.any { it.id == saved.id }) repo.update(saved) else repo.create(saved)
            refresh()
            Reminders.schedule(ctx, saved)   // пересоздаёт или снимает напоминание
            showEditor = false
        },
        onDelete = { showEditor = false; toDelete = it },
        onQuick = { act, x ->
            showEditor = false
            when (act) {
                QuickAction.TOMORROW -> repo.reschedule(x.id, LocalDate.now().plusDays(1).toString())
                QuickAction.POSTPONE -> repo.setStatus(x.id, ItemStatus.POSTPONED)
                QuickAction.RESTORE -> repo.setStatus(x.id, ItemStatus.ACTIVE)
                QuickAction.ARCHIVE -> repo.setStatus(x.id, ItemStatus.ARCHIVED)
            }
            repo.find(x.id)?.let { Reminders.schedule(ctx, it) }
            refresh()
        }
    )

    toDelete?.let { h ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Удалить «${h.title}»") },
            text = { Text("Запись и вся её история пропадут.") },
            confirmButton = {
                TextButton(onClick = {
                    Reminders.cancel(ctx, h)
                    items.filter { it.goalId == h.id }.forEach { repo.update(it.copy(goalId = null)) }
                    repo.delete(h.id)
                    refresh()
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
    val todays = items.filter { it.onToday(today) }
        .sortedWith(compareBy<Item>({ it.time == null }, { it.time }, { -it.priority }))
    val done = todays.count { it.isDone() }
    val next = nextUp(todays)
    val date = remember { today.format(DateTimeFormatter.ofPattern("EEE · dd.MM", Locale("ru"))) }
    val screenMin = remember(tick) { if (ScreenTime.hasAccess(ctx)) ScreenTime.today(ctx).sumOf { it.minutes } else -1L }
    val streak = dayStreak(items)

    LazyColumn(Modifier.padding(pad)) {
        item {
            Column(Modifier.padding(horizontal = 20.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("$done/${todays.size}", fontSize = 64.sp, fontWeight = FontWeight.Medium, letterSpacing = (-3).sp)
                    Column(horizontalAlignment = Alignment.End) {
                        Text(date, fontFamily = Mono, fontSize = 13.sp, color = Dim)
                        Text("осталось ${todays.size - done}", fontFamily = Mono, fontSize = 13.sp, color = Dim)
                    }
                }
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
                val meta = x.meta(x.type != ItemType.HABIT)
                if (meta.isNotEmpty()) Text(meta, fontFamily = Mono, fontSize = 11.sp, color = Dim)
                if (x.type == ItemType.HABIT) {
                    Spacer(Modifier.height(6.dp))
                    WeekDots(x.lastDays(7))
                }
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
            Text(hm(total), fontFamily = Mono, fontSize = 40.sp, fontWeight = FontWeight.Medium, letterSpacing = (-1.5).sp)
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
                            Text(hm(u.minutes), fontFamily = Mono, fontSize = 14.sp, color = Dim)
                        }
                        Spacer(Modifier.height(8.dp))
                        Segments(10, ((u.minutes.toFloat() / max) * 10).roundToInt().coerceIn(1, 10), height = 6.dp, gap = 3.dp)
                    }
                }
            }
        }
    }
}

// ---------- настройки: данные и особые разрешения ----------

@Composable
fun SettingsScreen(ctx: Context, repo: ItemRepository, pad: PaddingValues, onChanged: () -> Unit) {
    val pkg = Uri.parse("package:${ctx.packageName}")
    fun open(i: Intent) { runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    fun toast(t: String) { Toast.makeText(ctx, t, Toast.LENGTH_LONG).show() }
    var pendingImport by remember { mutableStateOf<String?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            val out = ctx.contentResolver.openOutputStream(uri)
            val ok = out != null && runCatching {
                out.use { it.write(repo.exportJson().toByteArray(Charsets.UTF_8)) }
            }.isSuccess
            toast(if (ok) "Резервная копия сохранена" else "Не удалось сохранить файл")
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val text = runCatching {
                ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            }.getOrNull()
            if (text == null) {
                toast("Не удалось прочитать файл")
            } else if (repo.previewImport(text) == null) {
                toast("Это не резервная копия Jarvis")
            } else {
                pendingImport = text
            }
        }
    }

    Column(Modifier.padding(pad).padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
        Text("Настройки", fontSize = 36.sp, fontWeight = FontWeight.Medium, letterSpacing = (-1.5).sp)
        Spacer(Modifier.height(20.dp))
        Text("данные", fontFamily = Mono, fontSize = 11.sp, color = Dim)
        PermRow("Сохранить резервную копию") { exportLauncher.launch("jarvis-backup-${LocalDate.now()}.json") }
        PermRow("Восстановить из копии") { importLauncher.launch(arrayOf("*/*")) }
        Spacer(Modifier.height(24.dp))
        Text("разрешения", fontFamily = Mono, fontSize = 11.sp, color = Dim)
        PermRow("Точные напоминания") {
            if (Build.VERSION.SDK_INT >= 31) open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg))
        }
        PermRow("Статистика использования") { open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        PermRow("Поверх других окон") { open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg)) }
        PermRow("Работа в фоне, батарея") { open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg)) }
        PermRow("Все разрешения приложения") { open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)) }
        Spacer(Modifier.height(40.dp))
    }

    pendingImport?.let { text ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("Восстановить из копии?") },
            text = {
                Text(
                    "Текущие данные (${repo.all().size} записей) будут заменены данными из файла " +
                        "(${repo.previewImport(text) ?: 0}). Копия текущих сохранится на устройстве."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val old = repo.all()
                    val r = repo.importJson(text)
                    pendingImport = null
                    if (r.isSuccess) {
                        old.forEach { Reminders.cancel(ctx, it) }
                        Reminders.scheduleAll(ctx, repo.all())
                        onChanged()
                        toast("Восстановлено записей: ${r.getOrNull()}")
                    } else {
                        toast("Не удалось восстановить")
                    }
                }) { Text("Заменить") }
            },
            dismissButton = { TextButton(onClick = { pendingImport = null }) { Text("Отмена") } }
        )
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

// ---------- общие элементы ----------

private val DAY_LABELS = listOf("пн", "вт", "ср", "чт", "пт", "сб", "вс")

@Composable
fun RowScope.Chip(label: String, selected: Boolean, size: androidx.compose.ui.unit.TextUnit = 11.sp, onClick: () -> Unit) {
    Box(
        Modifier.weight(1f).height(38.dp)
            .then(if (selected) Modifier.background(Color.White) else Modifier.border(1.dp, Color.White))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label, fontFamily = Mono, fontSize = size, softWrap = false, maxLines = 1,
            color = if (selected) Color.Black else Color.White
        )
    }
}

private fun typeName(t: ItemType) = when (t) {
    ItemType.HABIT -> "привычка"
    ItemType.EVENT -> "событие"
    ItemType.TASK -> "задача"
    ItemType.GOAL -> "цель"
}

private fun typePlural(t: ItemType) = when (t) {
    ItemType.HABIT -> "привычки"
    ItemType.EVENT -> "события"
    ItemType.TASK -> "задачи"
    ItemType.GOAL -> "цели"
}

private fun dateShort(iso: String) = LocalDate.parse(iso).format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))

private fun Item.summary(): String {
    val days = if (repeatDays.isEmpty()) null else repeatDays.sorted().joinToString(" ") { DAY_LABELS[it - 1] }
    val parts = mutableListOf<String>()
    when (type) {
        ItemType.HABIT -> parts.add(days ?: "каждый день")
        ItemType.EVENT -> parts.add(days ?: date?.let { dateShort(it) } ?: "без даты")
        ItemType.TASK -> parts.add(date?.let { "до " + dateShort(it) } ?: "без срока")
        ItemType.GOAL -> if (date != null) parts.add("до " + dateShort(date))
    }
    if (time != null) parts.add(time)
    when (status) {
        ItemStatus.DONE -> parts.add("выполнено")
        ItemStatus.POSTPONED -> parts.add(if (type == ItemType.HABIT) "на паузе" else "отложено")
        else -> {}
    }
    return parts.joinToString(" · ")
}

// ---------- экран «База»: всё в одном месте ----------

@Composable
fun BaseScreen(
    all: List<Item>, pad: PaddingValues,
    filter: ItemType?, onFilter: (ItemType?) -> Unit,
    onEdit: (Item) -> Unit
) {
    val shown = all.filter { it.status != ItemStatus.ARCHIVED && (filter == null || it.type == filter) }
        .sortedWith(compareBy<Item>({ it.type.ordinal }, { it.title.lowercase() }))

    Column(Modifier.padding(pad)) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text("Расписание", fontSize = 36.sp, fontWeight = FontWeight.Medium, letterSpacing = (-1.5).sp)
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Chip("все", filter == null, 10.sp) { onFilter(null) }
                ItemType.values().forEach { t -> Chip(typePlural(t), filter == t, 10.sp) { onFilter(t) } }
            }
            Spacer(Modifier.height(8.dp))
        }
        LazyColumn {
            items(shown, key = { it.id }) { x ->
                val goal = all.firstOrNull { it.id == x.goalId }
                Column(Modifier.clickable { onEdit(x) }) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp)) {
                        Text(typeName(x.type), fontFamily = Mono, fontSize = 11.sp, color = Dim)
                        Text(x.title, fontSize = 18.sp)
                        val sum = x.summary()
                        if (sum.isNotEmpty()) Text(sum, fontFamily = Mono, fontSize = 12.sp, color = Dim)
                        val m = x.meta(false)
                        if (m.isNotEmpty()) Text(m, fontFamily = Mono, fontSize = 12.sp, color = Dim)
                        if (x.type == ItemType.GOAL) {
                            Text("связано: ${all.count { it.goalId == x.id }}", fontFamily = Mono, fontSize = 12.sp, color = Dim)
                        }
                        if (goal != null) Text("цель: ${goal.title}", fontFamily = Mono, fontSize = 12.sp, color = Dim)
                    }
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 20.dp), color = Line, thickness = 0.5.dp)
                }
            }
            item {
                if (shown.isEmpty()) {
                    Text("Пока пусто. Нажми +, чтобы добавить.", color = Dim, modifier = Modifier.padding(20.dp))
                }
                Spacer(Modifier.height(80.dp))
            }
        }
    }
}

// ---------- мета-строка: приоритет, длительность, категория ----------

private fun Item.meta(includeType: Boolean): String {
    val parts = mutableListOf<String>()
    if (includeType) parts.add(typeName(type))
    if (priority > 0) parts.add("!".repeat(priority))
    if (durationMin != null) parts.add(hm(durationMin.toLong()))
    if (category.isNotBlank()) parts.add("#$category")
    return parts.joinToString(" · ")
}

@Composable
private fun SmallButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier.border(1.dp, Color.White).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp)
    ) { Text(label, fontFamily = Mono, fontSize = 11.sp) }
}

// ---------- Inbox ----------

@Composable
fun InboxScreen(
    all: List<Item>, pad: PaddingValues,
    onAdd: (String) -> Unit,
    onSchedule: (Item, Int) -> Unit,
    onEdit: (Item) -> Unit
) {
    val inbox = all.filter { it.inInbox }.sortedByDescending { it.createdAt }
    var text by remember { mutableStateOf("") }

    Column(Modifier.padding(pad)) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text("Inbox", fontSize = 36.sp, fontWeight = FontWeight.Medium, letterSpacing = (-1.5).sp)
            Spacer(Modifier.height(8.dp))
            Text("Всё, что пока не разложено по времени. Запиши, потом распредели.", color = Dim, fontSize = 13.sp)
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    text, { text = it }, placeholder = { Text("Новая мысль или задача") },
                    singleLine = true, modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.size(56.dp).background(Color.White)
                        .clickable(enabled = text.isNotBlank()) { onAdd(text.trim()); text = "" },
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Default.Add, contentDescription = "Добавить", tint = Color.Black) }
            }
            Spacer(Modifier.height(8.dp))
        }
        LazyColumn {
            items(inbox, key = { it.id }) { x ->
                Column(Modifier.clickable { onEdit(x) }) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(x.title, fontSize = 18.sp)
                            if (x.note.isNotBlank()) {
                                Text(x.note, fontSize = 12.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            val m = x.meta(false)
                            if (m.isNotEmpty()) Text(m, fontFamily = Mono, fontSize = 11.sp, color = Dim)
                        }
                        Spacer(Modifier.width(8.dp))
                        SmallButton("сегодня") { onSchedule(x, 0) }
                        Spacer(Modifier.width(6.dp))
                        SmallButton("завтра") { onSchedule(x, 1) }
                    }
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 20.dp), color = Line, thickness = 0.5.dp)
                }
            }
            item {
                if (inbox.isEmpty()) Text("Inbox пуст.", color = Dim, modifier = Modifier.padding(20.dp))
                Spacer(Modifier.height(40.dp))
            }
        }
    }
}

// ---------- Архив ----------

@Composable
fun ArchiveScreen(
    all: List<Item>, pad: PaddingValues,
    onRestore: (Item) -> Unit,
    onArchiveCompleted: () -> Unit,
    onEdit: (Item) -> Unit
) {
    val archived = all.filter { it.status == ItemStatus.ARCHIVED }.sortedByDescending { it.updatedAt }
    val completed = all.count { it.status == ItemStatus.DONE }

    Column(Modifier.padding(pad)) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text("Архив", fontSize = 36.sp, fontWeight = FontWeight.Medium, letterSpacing = (-1.5).sp)
            Spacer(Modifier.height(14.dp))
            if (completed > 0) {
                Button(
                    onClick = onArchiveCompleted,
                    shape = RectangleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)
                ) { Text("Архивировать выполненные ($completed)") }
            } else {
                Text("Выполненных записей для архива нет.", color = Dim, fontSize = 13.sp)
            }
            Spacer(Modifier.height(8.dp))
        }
        LazyColumn {
            items(archived, key = { it.id }) { x ->
                Column(Modifier.clickable { onEdit(x) }) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(typeName(x.type), fontFamily = Mono, fontSize = 11.sp, color = Dim)
                            Text(x.title, fontSize = 18.sp, color = Dim)
                            val sum = x.summary()
                            if (sum.isNotEmpty()) Text(sum, fontFamily = Mono, fontSize = 12.sp, color = Dim)
                        }
                        Spacer(Modifier.width(8.dp))
                        SmallButton("вернуть") { onRestore(x) }
                    }
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 20.dp), color = Line, thickness = 0.5.dp)
                }
            }
            item {
                if (archived.isEmpty()) Text("Архив пуст.", color = Dim, modifier = Modifier.padding(20.dp))
                Spacer(Modifier.height(40.dp))
            }
        }
    }
}

// ---------- редактор: все типы, приоритет, длительность, категория, быстрые действия ----------

enum class QuickAction { TOMORROW, POSTPONE, RESTORE, ARCHIVE }

@Composable
private fun CatChip(label: String, onClick: () -> Unit) {
    Box(
        Modifier.border(1.dp, Line).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp)
    ) { Text("#$label", fontFamily = Mono, fontSize = 12.sp) }
}

@Composable
fun ItemDialog(
    initial: Item?,
    defaultType: ItemType,
    goals: List<Item>,
    categories: List<String>,
    onDismiss: () -> Unit,
    onSave: (Item) -> Unit,
    onDelete: (Item) -> Unit,
    onQuick: (QuickAction, Item) -> Unit
) {
    val ctx = LocalContext.current
    var type by remember { mutableStateOf(initial?.type ?: defaultType) }
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var note by remember { mutableStateOf(initial?.note ?: "") }
    var category by remember { mutableStateOf(initial?.category ?: "") }
    var priority by remember { mutableStateOf(initial?.priority ?: 0) }
    var duration by remember { mutableStateOf(initial?.durationMin) }
    var time by remember { mutableStateOf(initial?.time) }
    var date by remember { mutableStateOf(initial?.date) }
    var days by remember { mutableStateOf(initial?.repeatDays ?: emptySet()) }
    var goalId by remember { mutableStateOf(initial?.goalId) }
    var goalMenu by remember { mutableStateOf(false) }

    // событие должно быть привязано к дате или к дням недели, иначе оно нигде не появится
    val canSave = title.isNotBlank() && (type != ItemType.EVENT || date != null || days.isNotEmpty())

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Новая запись" else "Изменить") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ItemType.values().forEach { t -> Chip(typeName(t), type == t, 10.sp) { type = t } }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    title, { title = it }, label = { Text("Название") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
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

                Spacer(Modifier.height(16.dp))
                Text("приоритет", fontFamily = Mono, fontSize = 11.sp, color = Dim)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("нет", "!", "!!", "!!!").forEachIndexed { i, l ->
                        Chip(l, priority == i, 12.sp) { priority = i }
                    }
                }

                if (type != ItemType.GOAL) {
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
                        if (time != null) TextButton(onClick = { time = null }) { Text("убрать") }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text("длительность, мин", fontFamily = Mono, fontSize = 11.sp, color = Dim)
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf<Int?>(null, 15, 30, 45, 60, 90, 120).forEach { v ->
                            Chip(v?.toString() ?: "нет", duration == v, 11.sp) { duration = v }
                        }
                    }
                }

                if (type != ItemType.HABIT) {
                    Spacer(Modifier.height(16.dp))
                    Text(
                        when (type) {
                            ItemType.TASK -> "срок (без срока задача попадёт в Inbox)"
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
                            shape = RectangleShape,
                            border = BorderStroke(1.dp, Color.White)
                        ) { Text(date?.let { dateShort(it) } ?: "не задана", fontFamily = Mono) }
                        if (date != null) TextButton(onClick = { date = null }) { Text("убрать") }
                    }
                }

                if (type == ItemType.HABIT || type == ItemType.EVENT) {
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
                        if (type == ItemType.HABIT) {
                            if (days.isEmpty() || days.size == 7) "каждый день" else "только по выбранным дням"
                        } else {
                            if (days.isEmpty()) "разовое: в указанную дату" else "повторяется по выбранным дням"
                        },
                        fontSize = 12.sp, color = Dim
                    )
                }

                if (type != ItemType.GOAL && goals.isNotEmpty()) {
                    Spacer(Modifier.height(16.dp))
                    Text("цель", fontFamily = Mono, fontSize = 11.sp, color = Dim)
                    Box {
                        OutlinedButton(
                            onClick = { goalMenu = true },
                            shape = RectangleShape,
                            border = BorderStroke(1.dp, Color.White)
                        ) { Text(goals.firstOrNull { it.id == goalId }?.title ?: "без цели", maxLines = 1) }
                        DropdownMenu(expanded = goalMenu, onDismissRequest = { goalMenu = false }) {
                            DropdownMenuItem(text = { Text("без цели") }, onClick = { goalId = null; goalMenu = false })
                            goals.forEach { g ->
                                DropdownMenuItem(text = { Text(g.title) }, onClick = { goalId = g.id; goalMenu = false })
                            }
                        }
                    }
                }

                if (initial != null) {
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
        },
        confirmButton = {
            TextButton(
                enabled = canSave,
                onClick = {
                    val base = initial ?: Item(id = UUID.randomUUID().toString(), title = "")
                    onSave(
                        base.copy(
                            type = type,
                            title = title.trim(),
                            note = note.trim(),
                            category = category.trim(),
                            priority = priority,
                            durationMin = if (type == ItemType.GOAL) null else duration,
                            time = if (type == ItemType.GOAL) null else time,
                            date = if (type == ItemType.HABIT) null else date,
                            repeatDays = when (type) {
                                ItemType.HABIT -> if (days.size == 7) emptySet() else days
                                ItemType.EVENT -> days
                                else -> emptySet()
                            },
                            goalId = if (type == ItemType.GOAL) null else goalId
                        )
                    )
                }
            ) { Text(if (initial == null) "Добавить" else "Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}
