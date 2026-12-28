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

class MainActivity : ComponentActivity() {

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); VoiceRequest.check(intent); AddRequest.check(intent) }
    override fun onStart() { super.onStart(); Speaker.appVisible = true }
    override fun onStop() { super.onStop(); Speaker.appVisible = false }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) VoiceRequest.check(intent)
        if (savedInstanceState == null) AddRequest.check(intent)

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
        TodayCard.refresh(this)
        Brief.schedule(this)
        setContent {
            Theme {
                var splash by rememberSaveable { mutableStateOf(true) }
                Box(Modifier.fillMaxSize()) {
                    App(repo)
                    if (splash) SplashOverlay { splash = false }
                }
            }
        }
    }
}

// ---------- тема: только чёрное, белое и серое ----------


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
    Search("Поиск"),
    ScreenTime("Экранное время"),
    Analytics("Аналитика"),
    Block("Блокировка"),
    Archive("Архив"),
    History("История"),
    Settings("Настройки"),
}

// ---------- помощники ----------

@Composable
private fun plannerClock(): java.time.LocalDateTime {
    val clock by produceState(java.time.LocalDateTime.now(), LocalLifecycleOwner.current) {
        while (true) {
            value = java.time.LocalDateTime.now()
            delay(60000L - System.currentTimeMillis() % 60000L)
        }
    }
    return clock
}

/** Серия дней, в которые выполнено всё запланированное. Пустые дни пропускаются. */
private fun dayStreak(items: List<Item>): Int {
    val today = LocalDate.now()
    var day = today
    var n = 0
    repeat(730) {
        val s = items.filter { it.type == ItemType.HABIT && it.needsCheck && it.occursOn(day) }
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
    var scheduleMode by remember { mutableStateOf(ScheduleMode.Day) }
    var selectedDate by remember { mutableStateOf(LocalDate.now()) }
    var newDate by remember { mutableStateOf<String?>(null) }
    var statsFor by remember { mutableStateOf<Item?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) { tick++; items = repo.all() } }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    fun refresh() { items = repo.all() }
    val inboxCount = items.count { it.inInbox }
    LaunchedEffect(VoiceRequest.pending) {
        if (VoiceRequest.pending) {
            screen = Screen.Today
            showEditor = false
            if (drawer.isOpen) drawer.close()
        }
    }
    LaunchedEffect(AddRequest.pending) {
        if (AddRequest.pending) {
            AddRequest.pending = false
            screen = Screen.Today
            editing = null
            newType = ItemType.TASK
            newDate = LocalDate.now().toString()
            showEditor = true
        }
    }
    val snackbar = remember { SnackbarHostState() }

    /** Отменяет последнее действие из журнала и приводит напоминания в порядок. */
    fun undoLast() {
        val e = repo.undo() ?: return
        val x = repo.find(e.itemId)
        if (x != null) Reminders.schedule(ctx, x) else Reminders.cancel(ctx, Item(id = e.itemId, title = ""))
        refresh()
    }

    fun toastUndo(msg: String, undoable: Boolean = true) {
        scope.launch {
            val r = snackbar.showSnackbar(
                msg, actionLabel = if (undoable) "Отменить" else null, duration = SnackbarDuration.Short
            )
            if (r == SnackbarResult.ActionPerformed) undoLast()
        }
    }

    val assistant = remember {
        AssistantController(
            ctx, repo, scope,
            onDataChanged = { refresh() },
            onUndo = { n -> repeat(n) { undoLast() } }
        )
    }

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = Color.Black, drawerShape = RectangleShape) {
                Text(
                    "habits", fontFamily = Mono, fontSize = 13.sp, color = Dim,
                    modifier = Modifier.padding(start = 20.dp, top = 28.dp, bottom = 20.dp)
                )
                Screen.values().filter { it != Screen.Search }.forEach { s ->
                    val sel = s == screen
                    Box(
                        Modifier.fillMaxWidth()
                            .background(if (sel) Color.White else Color.Black)
                            .clickable { screen = s; scope.launch { drawer.close() } }
                            .padding(horizontal = 20.dp, vertical = 14.dp)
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
            snackbarHost = { SnackbarHost(snackbar) },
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
                    Icon(
                        Icons.Default.Search, contentDescription = "Поиск", tint = Color.White,
                        modifier = Modifier.size(28.dp).clickable { screen = Screen.Search }
                    )
                    
                }
            },
            floatingActionButton = {
                if (screen == Screen.Today || screen == Screen.Base) {
                    FloatingActionButton(
                        onClick = {
                            editing = null
                            val inPlanner = screen == Screen.Base && scheduleMode != ScheduleMode.All
                            newType = if (screen == Screen.Base) (if (inPlanner) ItemType.EVENT else baseFilter ?: ItemType.HABIT) else ItemType.HABIT
                            newDate = if (inPlanner) selectedDate.toString() else null
                            showEditor = true
                        }, shape = RectangleShape,
                        containerColor = Color.White, contentColor = Color.Black
                    ) { Icon(Icons.Default.Add, contentDescription = "Добавить") }
                }
            }
        ) { pad ->
            when (screen) {
                Screen.Today -> TodayScreen(
                    items, tick, ctx, pad, assistant,
                    onToggle = { e -> repo.setDone(e.item.id, e.origin, !e.done); refresh() },
                    onEdit = { editing = it; showEditor = true }
                )
                Screen.Base -> ScheduleScreen(
                    items, pad,
                    mode = scheduleMode, onMode = { scheduleMode = it },
                    date = selectedDate, onDate = { selectedDate = it },
                    filter = baseFilter, onFilter = { baseFilter = it },
                    onEdit = { editing = it; showEditor = true },
                    onChangeTime = { x, t ->
                        repo.update(x.copy(time = t))
                        toastUndo("Время изменено")
                        repo.find(x.id)?.let { Reminders.schedule(ctx, it) }
                        refresh()
                    },
                    onMoveDay = { x, d ->
                        repo.reschedule(x.id, d)
                        toastUndo("Перенесено")
                        repo.find(x.id)?.let { Reminders.schedule(ctx, it) }
                        refresh()
                    }
                )
                Screen.Inbox -> InboxScreen(
                    items, pad,
                    onAdd = { text ->
                        repo.create(Item(id = UUID.randomUUID().toString(), type = ItemType.TASK, title = text))
                        refresh()
                    },
                    onSchedule = { x, date ->
                        repo.reschedule(x.id, date)
                        toastUndo("Перенесено в расписание")
                        repo.find(x.id)?.let { Reminders.schedule(ctx, it) }
                        refresh()
                    },
                    onEdit = { editing = it; showEditor = true }
                )
                Screen.ScreenTime -> ScreenTimeScreen(ctx, tick, pad)
                Screen.Analytics -> AnalyticsScreen(items, pad)
                Screen.Block -> Placeholder(pad, "Блокировка", "Ограничения для отвлекающих приложений.")
                Screen.Search -> SearchScreen(items, pad, onEdit = { editing = it; showEditor = true })
                Screen.History -> HistoryScreen(repo, items, pad, onUndo = { undoLast() })
                Screen.Archive -> ArchiveScreen(
                    items, pad,
                    onRestore = { x ->
                        repo.restore(x.id)
                        toastUndo("Возвращено из архива")
                        repo.find(x.id)?.let { Reminders.schedule(ctx, it) }
                        refresh()
                    },
                    onArchiveCompleted = { val n = repo.archiveCompleted(); refresh(); toastUndo("В архиве: $n", false) },
                    onEdit = { editing = it; showEditor = true }
                )
                Screen.Settings -> SettingsScreen(ctx, repo, pad, onChanged = { refresh() })
            }
        }
    }

    if (showEditor) ItemDialog(
        initial = editing,
        defaultType = newType,
        defaultDate = newDate,
        onStats = { showEditor = false; statsFor = it },
        goals = items.filter { it.type == ItemType.GOAL && it.id != editing?.id },
        categories = items.map { it.category }.filter { it.isNotBlank() }.distinct(),
        onDismiss = { showEditor = false },
        onSave = { saved ->
            val existed = items.any { it.id == saved.id }
            if (existed) repo.update(saved) else repo.create(saved)
            refresh()
            toastUndo(if (existed) "Сохранено" else "Добавлено")
            Reminders.schedule(ctx, saved)   // пересоздаёт или снимает напоминание
            showEditor = false
        },
        onDelete = { showEditor = false; toDelete = it },
        onQuick = { act, x ->
            showEditor = false
            when (act) {
                QuickAction.TOMORROW -> { repo.reschedule(x.id, LocalDate.now().plusDays(1).toString()); toastUndo("Перенесено на завтра") }
                QuickAction.POSTPONE -> { repo.setStatus(x.id, ItemStatus.POSTPONED); toastUndo(if (x.type == ItemType.HABIT) "На паузе" else "Отложено") }
                QuickAction.RESTORE -> { repo.setStatus(x.id, ItemStatus.ACTIVE); toastUndo("Возвращено") }
                QuickAction.ARCHIVE -> { repo.setStatus(x.id, ItemStatus.ARCHIVED); toastUndo("В архиве") }
            }
            repo.find(x.id)?.let { Reminders.schedule(ctx, it) }
            refresh()
        }
    )

    statsFor?.let { StatsDialog(it) { statsFor = null } }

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
                    toastUndo("Удалено: ${h.title}")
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
            val bg by animateColorAsState(
                if (i < filled) Color.White else Color.Transparent, tween(300), label = "segment"
            )
            Box(Modifier.weight(1f).height(height).background(bg).border(1.dp, Color.White))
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
    items: List<Item>, tick: Int, ctx: Context, pad: PaddingValues, assistant: AssistantController,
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
    val screenMin = remember(tick) { if (ScreenTime.hasAccess(ctx)) ScreenTime.today(ctx).sumOf { it.minutes } else -1L }
    val streak = dayStreak(items)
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
            Column(Modifier.padding(horizontal = 20.dp)) {
                
                Spacer(Modifier.height(16.dp))
                Segments(checkable.size, done)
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
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(when {
                            current != null -> "сейчас"
                            next.start!! < now -> "осталось"
                            else -> "дальше"
                        }, fontFamily = Mono, fontSize = 11.sp, color = Color.Black)
                        Text(next.item.title, fontSize = 20.sp, fontWeight = FontWeight.Medium, color = Color.Black,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    val showEnd = current != null && next.item.durationMin != null
                    Text(
                        if (showEnd) "до " + minToHhmm(next.item.endMin()!!) else next.timeLabel,
                        fontFamily = Mono, fontSize = if (showEnd) 22.sp else 30.sp,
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
    val boxColor by animateColorAsState(if (done) Color.White else Color.Transparent, tween(200), label = "check")
    Column(Modifier.clickable(onClick = onEdit)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(72.dp)) {
                Text(
                    x.time ?: "—", fontFamily = Mono, fontSize = 15.sp,
                    color = if (done || x.time == null) Dim else Color.White
                )
                if (x.time != null && x.durationMin != null) {
                    Text(if (entry.continued) minToHhmm(entry.end!!) else x.endLabel(), fontFamily = Mono, fontSize = 12.sp, color = Dim)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(x.title, fontSize = 18.sp, color = if (done) Dim else Color.White)
                if (x.note.isNotBlank()) {
                    Text(x.note, fontSize = 12.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(6.dp))
                val meta = listOfNotNull(
                    if (entry.continued) "со вчера" else null,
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
                    Modifier.size(32.dp).clickable(onClick = onToggle).background(boxColor).border(1.5.dp, Color.White),
                    contentAlignment = Alignment.Center
                ) {
                    if (done) Icon(Icons.Default.Check, contentDescription = "Готово", tint = Color.Black, modifier = Modifier.size(22.dp))
                }
            } else {
                Spacer(Modifier.size(32.dp))
            }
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
            ScreenTimeChart(ctx, tick)
            Spacer(Modifier.height(16.dp))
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
    var askKeys by remember { mutableStateOf(false) }
    var includeKeys by remember { mutableStateOf(false) }
    var restoreTick by remember { mutableIntStateOf(0) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            val out = ctx.contentResolver.openOutputStream(uri)
            val ok = out != null && runCatching {
                out.use { it.write(repo.exportJson(SettingsBackup.export(ctx, includeKeys)).toByteArray(Charsets.UTF_8)) }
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
                toast("Это не резервная копия Habits")
            } else {
                pendingImport = text
            }
        }
    }

    Column(Modifier.padding(pad).padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
        Text("Настройки", fontSize = 36.sp, fontWeight = FontWeight.Medium, letterSpacing = (-1.5).sp)
        Spacer(Modifier.height(20.dp))
        key(restoreTick) {
            AssistantSettingsSection(ctx)
            Spacer(Modifier.height(24.dp))
            ModeSettingsSection(ctx)
            Spacer(Modifier.height(24.dp))
            VoiceSettingsSection(ctx)
            Spacer(Modifier.height(24.dp))
            CardSettingsSection(ctx)
        }
        Spacer(Modifier.height(24.dp))
        Text("данные", fontFamily = Mono, fontSize = 11.sp, color = Dim)
        PermRow("Сохранить резервную копию") { askKeys = true }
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

    if (askKeys) {
        val fileName = "habits-backup-${LocalDate.now()}.json"
        AlertDialog(
            onDismissRequest = { askKeys = false },
            title = { Text("Резервная копия") },
            text = {
                Text(
                    "В копию попадут записи, история и все настройки: ассистент, характер, озвучка, карточка. " +
                        "API-ключи можно не включать. Файл с ключами храни как пароль."
                )
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { askKeys = false }) { Text("Отмена") }
                    TextButton(onClick = { includeKeys = false; askKeys = false; exportLauncher.launch(fileName) }) { Text("Без ключей") }
                    TextButton(onClick = { includeKeys = true; askKeys = false; exportLauncher.launch(fileName) }) { Text("С ключами") }
                }
            }
        )
    }

    pendingImport?.let { text ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("Восстановить из копии?") },
            text = {
                val (hasSettings, hasKeys) = SettingsBackup.info(text)
                Text(
                    "Текущие данные (${repo.all().size} записей) будут заменены данными из файла " +
                        "(${repo.previewImport(text) ?: 0})." +
                        (if (hasSettings) " Настройки приложения тоже будут заменены" +
                            (if (hasKeys) " вместе с API-ключами." else ", ключи останутся прежними.") else "") +
                        " Копия текущих записей сохранится на устройстве."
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
                        val nSet = SettingsBackup.restore(ctx, runCatching { org.json.JSONObject(text).optJSONObject("settings") }.getOrNull())
                        restoreTick++
                        toast("Восстановлено записей: ${r.getOrNull()}" + if (nSet > 0) ", настроек: $nSet" else "")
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
        ItemType.HABIT -> parts.add(if (intervalDays != null) "каждые $intervalDays дн" else (days ?: "каждый день"))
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
    val rm = remindMin
    if (rm == -1) parts.add("без напоминания")
    else if (remindAt != null) parts.add("напом. в $remindAt")
    else if (rm != null) parts.add(if (rm == 0) "напом. в начале" else "напом. за ${Reminders.leadText(rm)}")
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
                            val gp = goalProgress(x, all)
                            Spacer(Modifier.height(6.dp))
                            Segments(10, (gp.fraction * 10).roundToInt(), height = 6.dp, gap = 3.dp)
                            Spacer(Modifier.height(4.dp))
                            Text(goalLine(gp), fontFamily = Mono, fontSize = 12.sp, color = Dim)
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

private fun Item.meta(includeType: Boolean, includeEnd: Boolean = true): String {
    val parts = mutableListOf<String>()
    if (includeType) parts.add(typeName(type))
    if (priority > 0 && type == ItemType.TASK) parts.add("!".repeat(priority))
    if (includeEnd && durationMin != null) parts.add(if (time != null) "до " + endLabel() else hm(durationMin.toLong()))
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
    onSchedule: (Item, String) -> Unit,
    onEdit: (Item) -> Unit
) {
    val inbox = all.filter { it.inInbox }.sortedByDescending { it.createdAt }
    var text by remember { mutableStateOf("") }
    val ctx = LocalContext.current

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
                        SmallButton("сегодня") { onSchedule(x, LocalDate.now().toString()) }
                        Spacer(Modifier.width(6.dp))
                        SmallButton("завтра") { onSchedule(x, LocalDate.now().plusDays(1).toString()) }
                        Spacer(Modifier.width(6.dp))
                        SmallButton("дата") {
                            val now = LocalDate.now()
                            val dlg = DatePickerDialog(
                                ctx, { _, y, m, d -> onSchedule(x, LocalDate.of(y, m + 1, d).toString()) },
                                now.year, now.monthValue - 1, now.dayOfMonth
                            )
                            dlg.datePicker.minDate = System.currentTimeMillis() - 1000
                            dlg.show()
                        }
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

// ---------- прогресс цели ----------

private fun goalLine(gp: GoalProgress): String {
    val parts = mutableListOf("${(gp.fraction * 100).roundToInt()}%")
    if (gp.tasksTotal > 0) parts.add("задачи ${gp.tasksDone}/${gp.tasksTotal}")
    val hr = gp.habitRate
    if (hr != null) parts.add("привычки ${(hr * 100).roundToInt()}%")
    if (gp.tasksTotal == 0 && hr == null) parts.add("ничего не привязано")
    return parts.joinToString(" · ")
}

// ---------- статистика привычки ----------

@Composable
private fun StatCell(label: String, value: String) {
    Column {
        Text(label, fontFamily = Mono, fontSize = 11.sp, color = Dim)
        Text(value, fontFamily = Mono, fontSize = 20.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun StatsDialog(x: Item, onDismiss: () -> Unit) {
    val st = remember(x) { x.stats() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(x.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    StatCell("серия", "${st.streak} дн")
                    StatCell("рекорд", "${st.best} дн")
                    StatCell("за 30 дней", if (st.scheduled30 == 0) "—" else "${(st.rate30 * 100).roundToInt()}%")
                }
                Spacer(Modifier.height(16.dp))
                Text("последние 4 недели", fontFamily = Mono, fontSize = 11.sp, color = Dim)
                Spacer(Modifier.height(6.dp))
                st.grid.chunked(7).forEach { week ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        week.forEach { v ->
                            Box(
                                Modifier.weight(1f).height(18.dp).then(
                                    when (v) {
                                        1 -> Modifier.background(Color.White)
                                        0 -> Modifier.border(1.dp, Color.White)
                                        else -> Modifier.border(1.dp, Line)
                                    }
                                )
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("выполнено всего: ${st.total}", fontSize = 12.sp, color = Dim)
                Text("залито: сделано, рамка: пропущено, тусклая рамка: не по расписанию", fontSize = 11.sp, color = Dim)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } }
    )
}

// ---------- расписание: день, неделя, все ----------

enum class ScheduleMode(val label: String) { Day("день"), Week("неделя"), All("все") }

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
    onMoveDay: (Item, String) -> Unit
) {
    Column(Modifier.padding(pad)) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text("Расписание", fontSize = 36.sp, fontWeight = FontWeight.Medium, letterSpacing = (-1.5).sp)
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth().background(Color(0xFF171717)).padding(3.dp)) {
                ScheduleMode.values().forEach { m ->
                    val selected = mode == m
                    Box(Modifier.weight(1f).height(40.dp)
                        .background(if (selected) Color.White else Color.Transparent)
                        .clickable { onMode(m) }, contentAlignment = Alignment.Center) {
                        Text(m.label, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                            color = if (selected) Color.Black else Color.LightGray)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        when (mode) {
            ScheduleMode.Day -> DayView(all, date, onDate, onEdit, onChangeTime, onMoveDay)
            ScheduleMode.Week -> WeekView(all, date, onDate) { d -> onDate(d); onMode(ScheduleMode.Day) }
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
                    color = if (conf.isEmpty()) Dim else Color.White, fontFamily = Mono, fontSize = 11.sp)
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
private fun DayTrack(day: List<DayEntry>, now: Int, labels: Boolean) {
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
        for (hour in 1..23) bar(pos(hour * 60), 1.dp.toPx(), Color.Black)
        if (now >= 0) {
            val x = pos(now)
            drawLine(Color.Black, androidx.compose.ui.geometry.Offset(x, 0f),
                androidx.compose.ui.geometry.Offset(x, size.height), 4.dp.toPx())
            drawLine(Color.White, androidx.compose.ui.geometry.Offset(x, 0f),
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
private fun DayRow(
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
    val start = x.startMin()
    val done = entry.done
    val oneOff = x.type == ItemType.TASK || (x.type == ItemType.EVENT && x.repeatDays.isEmpty())
    val live = active && !done
    val ink = if (live) Color.Black else if (done) Dim else Color.White
    val secondary = if (live) Color.DarkGray else Color(0xFFAAAAAA)
    Column(Modifier.padding(horizontal = 12.dp, vertical = 3.dp).background(Color(0xFF121212))) {
        Row(Modifier.fillMaxWidth().background(if (live) Color.White else Color.Transparent)
            .clickable(onClick = onToggle).padding(horizontal = 8.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(72.dp)) {
                Text(if (entry.continued) "00:00" else x.time ?: "—", fontFamily = Mono,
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
                    if (entry.continued) "со вчера, с ${x.time}" else x.meta(true, false),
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
                            Modifier.then(if (d == today) Modifier.background(Color.White) else Modifier)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                d.format(fmt), fontFamily = Mono, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                                color = if (d == today) Color.Black else Color.White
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
                                color = if (e.done) Dim else Color.White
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

// ---------- поиск ----------

@Composable
private fun SelChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .then(if (selected) Modifier.background(Color.White) else Modifier.border(1.dp, Color.White))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) { Text(label, fontFamily = Mono, fontSize = 11.sp, color = if (selected) Color.Black else Color.White) }
}

@Composable
fun SearchScreen(all: List<Item>, pad: PaddingValues, onEdit: (Item) -> Unit) {
    var q by remember { mutableStateOf(SearchQuery()) }
    val results = search(all, q)
    val categories = all.map { it.category }.filter { it.isNotBlank() }.distinct().sorted()

    LazyColumn(Modifier.padding(pad)) {
        item {
            Column(Modifier.padding(horizontal = 20.dp)) {
                Text("Поиск", fontSize = 36.sp, fontWeight = FontWeight.Medium, letterSpacing = (-1.5).sp)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    q.text, { q = q.copy(text = it) },
                    placeholder = { Text("Название, заметка, категория") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(14.dp))
                Text("тип", fontFamily = Mono, fontSize = 11.sp, color = Dim)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Chip("все", q.type == null, 10.sp) { q = q.copy(type = null) }
                    ItemType.values().forEach { t -> Chip(typePlural(t), q.type == t, 10.sp) { q = q.copy(type = t) } }
                }

                Spacer(Modifier.height(12.dp))
                Text("статус", fontFamily = Mono, fontSize = 11.sp, color = Dim)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    StatusFilter.values().forEach { f -> Chip(f.label, q.status == f, 10.sp) { q = q.copy(status = f) } }
                }

                if (categories.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text("категория", fontFamily = Mono, fontSize = 11.sp, color = Dim)
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        SelChip("все", q.category == null) { q = q.copy(category = null) }
                        categories.forEach { c ->
                            SelChip("#$c", q.category == c) { q = q.copy(category = if (q.category == c) null else c) }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Text("сортировка", fontFamily = Mono, fontSize = 11.sp, color = Dim)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SortMode.values().forEach { m -> Chip(m.label, q.sort == m, 10.sp) { q = q.copy(sort = m) } }
                }

                Spacer(Modifier.height(14.dp))
                Text("найдено: ${results.size}", fontFamily = Mono, fontSize = 12.sp, color = Dim)
                Spacer(Modifier.height(6.dp))
            }
            HorizontalDivider(color = Line, thickness = 0.5.dp)
        }
        items(results, key = { it.id }) { x ->
            Column(Modifier.clickable { onEdit(x) }) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp)) {
                    Text(
                        typeName(x.type) + if (x.status == ItemStatus.ARCHIVED) " · в архиве" else "",
                        fontFamily = Mono, fontSize = 11.sp, color = Dim
                    )
                    Text(x.title, fontSize = 18.sp, color = if (x.status == ItemStatus.ARCHIVED) Dim else Color.White)
                    if (x.note.isNotBlank()) {
                        Text(x.note, fontSize = 12.sp, color = Dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    val sum = x.summary()
                    if (sum.isNotEmpty()) Text(sum, fontFamily = Mono, fontSize = 12.sp, color = Dim)
                    val m = x.meta(false)
                    if (m.isNotEmpty()) Text(m, fontFamily = Mono, fontSize = 12.sp, color = Dim)
                }
                HorizontalDivider(modifier = Modifier.padding(horizontal = 20.dp), color = Line, thickness = 0.5.dp)
            }
        }
        item {
            if (results.isEmpty()) Text("Ничего не найдено.", color = Dim, modifier = Modifier.padding(20.dp))
            Spacer(Modifier.height(40.dp))
        }
    }
}

// ---------- история действий ----------

private fun historyLabel(e: HistoryEntry): String {
    val base = when (e.action) {
        "create" -> "создано"
        "update" -> "изменено"
        "reschedule" -> "перенесено"
        "status" -> "статус"
        "delete" -> "удалено"
        "done" -> if (e.detail?.endsWith("true") == true) "отмечено" else "отметка снята"
        "import" -> "восстановление из копии"
        else -> e.action
    }
    return base + (if (e.source != "user") " · ИИ" else "") + (if (e.reverted) " · отменено" else "")
}

@Composable
fun HistoryScreen(repo: ItemRepository, items: List<Item>, pad: PaddingValues, onUndo: () -> Unit) {
    val entries = remember(items) { repo.history(100) }
    val fmt = remember { DateTimeFormatter.ofPattern("dd.MM HH:mm") }
    val undoable = setOf("create", "update", "reschedule", "status", "delete", "done")

    Column(Modifier.padding(pad)) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text("История", fontSize = 36.sp, fontWeight = FontWeight.Medium, letterSpacing = (-1.5).sp)
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = onUndo,
                enabled = entries.any { !it.reverted && it.action in undoable },
                shape = RectangleShape,
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)
            ) { Text("Отменить последнее действие") }
            Spacer(Modifier.height(8.dp))
        }
        LazyColumn {
            items(entries) { e ->
                val time = java.time.Instant.ofEpochMilli(e.time).atZone(java.time.ZoneId.systemDefault()).format(fmt)
                Column {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
                        Row {
                            Text(time, fontFamily = Mono, fontSize = 11.sp, color = Dim, modifier = Modifier.width(88.dp))
                            Text(
                                historyLabel(e), fontFamily = Mono, fontSize = 11.sp,
                                color = if (e.reverted) Dim else Color.White
                            )
                        }
                        Text(
                            e.title.ifBlank { "—" }, fontSize = 16.sp,
                            color = if (e.reverted) Dim else Color.White
                        )
                    }
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 20.dp), color = Line, thickness = 0.5.dp)
                }
            }
            item {
                if (entries.isEmpty()) Text("Пока пусто.", color = Dim, modifier = Modifier.padding(20.dp))
                Spacer(Modifier.height(40.dp))
            }
        }
    }
}

// ---------- заставка ----------

@Composable
fun SplashOverlay(onDone: () -> Unit) {
    var step by remember { mutableIntStateOf(0) }
    var visible by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        repeat(5) { delay(130); step++ }
        delay(350)
        visible = false
        delay(350)
        onDone()
    }
    AnimatedVisibility(visible = visible, exit = fadeOut(tween(300))) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.width(220.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    repeat(5) { i ->
                        val bg by animateColorAsState(
                            if (i < step) Color.White else Color.Transparent, tween(150), label = "splash"
                        )
                        Box(Modifier.weight(1f).height(18.dp).background(bg).border(1.dp, Color.White))
                    }
                }
                Spacer(Modifier.height(20.dp))
                Text("habits", fontFamily = Mono, fontSize = 14.sp, color = Dim)
            }
        }
    }
}

// ---------- график экранного времени за неделю ----------

@Composable
private fun ScreenTimeChart(ctx: Context, tick: Int) {
    val days = remember(tick) { ScreenTime.lastDays(ctx, 7) }
    val maxMin = (days.maxOfOrNull { it.second } ?: 0L).coerceAtLeast(1L)
    val avg = if (days.isEmpty()) 0L else days.sumOf { it.second } / days.size
    Text("последние 7 дней · в среднем ${hm(avg)}", fontFamily = Mono, fontSize = 11.sp, color = Dim)
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth().height(70.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
        days.forEach { (_, m) ->
            val h = if (m == 0L) 2.dp else (66f * m / maxMin).dp
            Box(Modifier.weight(1f).height(h).background(if (m == 0L) Line else Color.White))
        }
    }
    Spacer(Modifier.height(4.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        days.forEach { (d, _) ->
            Text(
                DAY_LABELS[d.dayOfWeek.value - 1], fontFamily = Mono, fontSize = 10.sp, color = Dim,
                textAlign = TextAlign.Center, modifier = Modifier.weight(1f)
            )
        }
    }
}

// ---------- аналитика ----------

@Composable
private fun ActivityBars(days: List<DayPoint>, period: Int) {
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
            Box(Modifier.weight(1f).height(h).background(if (v == 0) Line else Color.White))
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
    val data = remember(all, period) { analytics(all, period) }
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
                    StatCell("время дел", hm(data.doneMinutes))
                }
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

// ---------- ассистент на главном экране ----------

@Composable
private fun ChatBubble(m: ChatLine, onUndo: () -> Unit) {
    if (m.role == ChatRole.User) {
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.End) {
            Box(Modifier.widthIn(max = 280.dp).border(1.dp, Color.White).padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(m.text, fontSize = 15.sp)
            }
        }
    } else {
        Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
            Text(m.text, fontSize = 15.sp)
            m.actions.forEach { Text("· $it", fontFamily = Mono, fontSize = 12.sp, color = Dim) }
            if (m.undoCount > 0) {
                Spacer(Modifier.height(6.dp))
                SmallButton("отменить") { onUndo() }
            }
        }
    }
}

@Composable
private fun ConfirmCard(p: PendingAction, onYes: () -> Unit, onNo: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).border(1.dp, Color.White).padding(14.dp)) {
        Text("Удалить «${p.title}»?", fontSize = 16.sp)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.background(Color.White).clickable(onClick = onYes).padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text("Да, удалить", fontFamily = Mono, fontSize = 12.sp, color = Color.Black)
            }
            SmallButton("Нет") { onNo() }
        }
    }
}

@Composable
fun AssistantHero(a: AssistantController, name: String, date: String, remaining: Int, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val owner = LocalLifecycleOwner.current
    var input by remember { mutableStateOf("") }
    var recording by remember { mutableStateOf(false) }
    var transcribing by remember { mutableStateOf(false) }
    val recorder = remember { VoiceRecorder(ctx) }
    val scroll = rememberScrollState()
    val hour = LocalTime.now().hour
    val greeting = when (hour) {
        in 5..11 -> "Доброе утро"
        in 12..17 -> "Добрый день"
        in 18..22 -> "Добрый вечер"
        else -> "Доброй ночи"
    }
    LaunchedEffect(a.messages.size, a.busy, a.pending) { scroll.animateScrollTo(scroll.maxValue) }
    // live не должен слушать, когда приложение свёрнуто или экран закрыт
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) a.stopLive() }
        owner.lifecycle.addObserver(obs)
        onDispose {
            owner.lifecycle.removeObserver(obs)
            recorder.stop()
            a.stopLive()
        }
    }

    fun toast(s: String) { Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show() }

    fun submit() {
        if (input.isNotBlank() && !a.busy) {
            a.send(input.trim())
            input = ""
        }
    }

    fun startRecording() {
        Speaker.stop()
        recording = recorder.start()
        if (!recording) toast("Не удалось включить микрофон")
    }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRecording() else toast("Без разрешения на микрофон голос не работает")
    }
    val livePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) a.startLive() else toast("Без разрешения на микрофон live не работает")
    }

    fun stopAndSend() {
        recording = false
        val file = recorder.stop()
        if (file == null) {
            toast("Слишком коротко, попробуй ещё раз")
            return
        }
        transcribing = true
        scope.launch {
            val r = Whisper.transcribe(ctx, file)
            transcribing = false
            r.onSuccess { text ->
                if (text.isBlank()) toast("Не расслышала, повтори") else a.send(text, spoken = true)
            }.onFailure { e -> toast(e.message ?: "Ошибка распознавания") }
        }
    }

    fun onMic() {
        if (a.busy || transcribing) return
        when {
            recording -> stopAndSend()
            ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> startRecording()
            else -> micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun toggleLive() {
        when {
            a.liveOn -> a.stopLive()
            recording || transcribing -> toast("Сначала закончи обычную запись")
            ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> a.startLive()
            else -> livePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(VoiceRequest.pending) {
        if (VoiceRequest.pending) { VoiceRequest.pending = false; if (!a.liveOn) toggleLive() }
    }
    val status = when {
        recording -> "● слушаю… нажми ещё раз, чтобы отправить"
        transcribing || a.liveWorking -> "распознаю…"
        a.liveOn && a.liveHearing -> "● слышу"
        a.liveOn && a.busy -> "думаю…"
        a.liveOn -> "● live: говори, я слушаю"
        else -> null
    }

    Column(modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(8.dp))
        var mode by remember { mutableStateOf(Modes.selected(ctx)) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Text(
                greeting + if (name.isNotBlank()) ", $name" else "",
                fontSize = 26.sp, fontWeight = FontWeight.Medium, letterSpacing = (-1).sp,
                modifier = Modifier.weight(1f)
            )
            SmallButton(mode.short) {
                val next = Modes.next(mode)
                mode = next
                Modes.set(ctx, next)
                toast("Режим: " + next.label.lowercase())
            }
        }
        if (a.messages.isEmpty()) {
            Text("С чего начнём?", fontSize = 26.sp, color = Dim, letterSpacing = (-1).sp)
        }
        Spacer(Modifier.height(8.dp))

        if (a.messages.isEmpty() && !a.busy && a.pending == null) {
            Spacer(Modifier.height(18.dp))
        } else Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)) {
            a.messages.forEachIndexed { i, msg -> ChatBubble(msg) { a.undoLine(i) } }
            if (a.busy && !a.liveOn) Text("думаю…", fontFamily = Mono, fontSize = 12.sp, color = Dim)
            a.pending?.let { p -> ConfirmCard(p, onYes = { a.resolve(true) }, onNo = { a.resolve(false) }) }
        }

        if (status != null) {
            Text(status, fontFamily = Mono, fontSize = 12.sp, color = Dim, modifier = Modifier.padding(vertical = 4.dp))
            GigaVoiceWave(recording || a.liveHearing)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                input, { input = it },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = Color(0xFF171717),
                    unfocusedContainerColor = Color(0xFF171717),
                    unfocusedBorderColor = Color.Transparent,
                    focusedBorderColor = Dim
                ),
                placeholder = { Text("Спроси или поручи") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submit() }),
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.size(52.dp).background(Color.White).clickable {
                    when {
                        a.liveOn -> a.stopLive()
                        recording || input.isBlank() -> onMic()
                        else -> submit()
                    }
                },
                contentAlignment = Alignment.Center
            ) {
                val icon = when {
                    a.liveOn || recording -> R.drawable.ic_stop
                    input.isBlank() -> R.drawable.ic_mic
                    else -> R.drawable.ic_send
                }
                Icon(
                    painterResource(icon),
                    contentDescription = if (a.liveOn || recording) "Остановить" else if (input.isBlank()) "Микрофон" else "Отправить",
                    tint = Color.Black, modifier = Modifier.size(24.dp)
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("осталось  $remaining", fontFamily = Mono, fontSize = 12.sp, color = Dim)
            SmallButton(if (a.liveOn) "live: стоп" else "live") { toggleLive() }
            Text(date, fontFamily = Mono, fontSize = 12.sp, color = Dim)
        }
    }
}

// ---------- настройки ассистента ----------

@Composable
fun AssistantSettingsSection(ctx: Context) {
    val settings = remember { AiSettings(ctx) }
    val scope = rememberCoroutineScope()
    var preset by remember { mutableStateOf(settings.presetId) }
    var key by remember { mutableStateOf(settings.key()) }
    var name by remember { mutableStateOf(settings.userName) }
    var base by remember { mutableStateOf(settings.customBase) }
    var model by remember { mutableStateOf(settings.customModel) }
    var persona by remember { mutableStateOf(settings.personaText()) }
    var status by remember { mutableStateOf<String?>(null) }

    Text("ассистент", fontFamily = Mono, fontSize = 11.sp, color = Dim)
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        AiPresets.all.forEach { p ->
            Chip(p.label, preset == p.id, 11.sp) {
                preset = p.id
                settings.presetId = p.id
                key = settings.key()
                status = null
            }
        }
    }
    if (preset == "custom") {
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            base, { base = it; settings.customBase = it },
            label = { Text("Адрес API (OpenAI-совместимый)") }, singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            model, { model = it; settings.customModel = it },
            label = { Text("Модель") }, singleLine = true, modifier = Modifier.fillMaxWidth()
        )
    }
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        key, { key = it; settings.setKey(it) },
        label = { Text("API-ключ") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        name, { name = it; settings.userName = it },
        label = { Text("Как к тебе обращаться") }, singleLine = true, modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(10.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Button(
            onClick = {
                status = "проверяю…"
                scope.launch { status = settings.test() }
            },
            shape = RectangleShape,
            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)
        ) { Text("Проверить связь") }
        Spacer(Modifier.width(12.dp))
        status?.let { Text(it, fontFamily = Mono, fontSize = 12.sp, color = Dim, modifier = Modifier.weight(1f)) }
    }

    Spacer(Modifier.height(20.dp))
    Text("характер", fontFamily = Mono, fontSize = 11.sp, color = Dim)
    Spacer(Modifier.height(6.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Personas.presets.forEach { (label, text) ->
            Chip(label, persona == text, 10.sp) { persona = text; settings.persona = text }
        }
    }
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        persona, { persona = it; settings.persona = it },
        label = { Text("Как должен говорить ассистент") },
        minLines = 3, maxLines = 8, modifier = Modifier.fillMaxWidth()
    )
    TextButton(onClick = { persona = Personas.BUTLER; settings.persona = "" }) { Text("Сбросить к стандартному") }
    Text("Манеру можно поменять и словами: «Джарвис, говори короче».", fontSize = 12.sp, color = Dim)
}

@Composable
private fun SelRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(20.dp).then(if (selected) Modifier.background(Color.White) else Modifier.border(1.5.dp, Color.White)),
            contentAlignment = Alignment.Center
        ) {
            if (selected) Icon(Icons.Default.Check, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(14.dp))
        Text(label, fontSize = 16.sp)
    }
}

@Composable
fun VoiceSettingsSection(ctx: Context) {
    val settings = remember { AiSettings(ctx) }
    var enabled by remember { mutableStateOf(settings.ttsEnabled) }
    var engine by remember { mutableStateOf(settings.ttsEngine) }
    var engines by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    LaunchedEffect(Unit) { engines = Speaker.listEngines(ctx) }

    Text("озвучка", fontFamily = Mono, fontSize = 11.sp, color = Dim)
    Spacer(Modifier.height(6.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Chip("включена", enabled, 11.sp) { enabled = true; settings.ttsEnabled = true }
        Chip("выключена", !enabled, 11.sp) { enabled = false; settings.ttsEnabled = false; Speaker.stop() }
    }
    if (enabled) {
        Spacer(Modifier.height(8.dp))
        Text("Говорит вслух, когда ты обращаешься голосом. Движок выбери из установленных на телефоне (Silero, Piper, встроенный).", fontSize = 12.sp, color = Dim)
        Spacer(Modifier.height(4.dp))
        SelRow("Системный по умолчанию", engine.isBlank()) { engine = ""; settings.ttsEngine = "" }
        val list = engines
        if (list == null) {
            Text("ищу движки…", fontFamily = Mono, fontSize = 12.sp, color = Dim)
        } else {
            list.forEach { (pkg, label) ->
                SelRow(label, engine == pkg) { engine = pkg; settings.ttsEngine = pkg }
            }
            if (list.isEmpty()) Text("Установленные движки не найдены.", fontSize = 12.sp, color = Dim)
        }
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = { Speaker.speak(ctx, "Добрый вечер. Завтра в пятнадцать ноль-ноль у вас математика на один час.") },
            shape = RectangleShape,
            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)
        ) { Text("Проверить голос") }
        VoiceTuning(ctx)
    }
}

@Composable
fun CardSettingsSection(ctx: Context) {
    var on by remember { mutableStateOf(TodayCard.isEnabled(ctx)) }
    GigaBriefSettings(ctx)
    Text("уведомления", fontFamily = Mono, fontSize = 11.sp, color = Dim)
    Spacer(Modifier.height(6.dp))
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text("Закреплённая карточка «Сегодня»", fontSize = 16.sp)
            Text("Листай дела стрелками прямо в шторке, отмечай и переноси кнопками.", fontSize = 12.sp, color = Dim)
        }
        Switch(checked = on, onCheckedChange = { on = it; TodayCard.setEnabled(ctx, it) })
    }
}

// ---------- режим работы и настройка озвучки ----------

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp)
            Text(subtitle, fontSize = 12.sp, color = Dim)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun TimeButton(label: String, value: String, onPick: (String) -> Unit) {
    val ctx = LocalContext.current
    OutlinedButton(
        onClick = {
            TimePickerDialog(
                ctx, { _, h, m -> onPick(minToHhmm(h * 60 + m)) },
                value.substring(0, 2).toInt(), value.substring(3, 5).toInt(), true
            ).show()
        },
        shape = RectangleShape,
        border = BorderStroke(1.dp, Color.White)
    ) { Text("$label $value", fontFamily = Mono) }
}

@Composable
fun ModeSettingsSection(ctx: Context) {
    val settings = remember { AiSettings(ctx) }
    var mode by remember { mutableStateOf(Modes.selected(ctx)) }
    var dnd by remember { mutableStateOf(Modes.respectDnd(ctx)) }
    var night by remember { mutableStateOf(Modes.quietHoursOn(ctx)) }
    var from by remember { mutableStateOf(Modes.quietFrom(ctx)) }
    var to by remember { mutableStateOf(Modes.quietTo(ctx)) }
    var phones by remember { mutableStateOf(settings.headphonesOnly) }

    Text("режим работы", fontFamily = Mono, fontSize = 11.sp, color = Dim)
    Spacer(Modifier.height(6.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Mode.values().forEach { m -> Chip(m.label, mode == m, 11.sp) { mode = m; Modes.set(ctx, m) } }
    }
    Spacer(Modifier.height(6.dp))
    Text(mode.description, fontSize = 12.sp, color = Dim)
    Spacer(Modifier.height(6.dp))
    SwitchRow("Уважать «Не беспокоить»", "Пока он включён в системе, режим всегда тихий", dnd) { dnd = it; Modes.setRespectDnd(ctx, it) }
    SwitchRow("Ночью тихо", "В выбранные часы режим тихий", night) { night = it; Modes.setQuietHoursOn(ctx, it) }
    if (night) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TimeButton("с", from) { from = it; Modes.setQuietFrom(ctx, it) }
            TimeButton("до", to) { to = it; Modes.setQuietTo(ctx, it) }
        }
    }
    SwitchRow("Сам говорю только в наушниках", "Напоминания вслух не прозвучат из динамика на людях", phones) { phones = it; settings.headphonesOnly = it }
}

@Composable
fun VoiceTuning(ctx: Context) {
    val s = remember { AiSettings(ctx) }
    var vol by remember { mutableFloatStateOf(s.ttsVolume) }
    var rate by remember { mutableFloatStateOf(s.ttsRate) }
    var duck by remember { mutableStateOf(s.ttsDuck) }

    Spacer(Modifier.height(14.dp))
    Text("громкость озвучки", fontFamily = Mono, fontSize = 11.sp, color = Dim)
    Slider(value = vol, onValueChange = { vol = it; s.ttsVolume = it }, valueRange = 0.2f..1f)
    Text("скорость речи", fontFamily = Mono, fontSize = 11.sp, color = Dim)
    Slider(value = rate, onValueChange = { rate = it; s.ttsRate = it }, valueRange = 0.7f..1.5f)
    GigaPitchSettings(ctx)
    Text("музыка и видео во время озвучки", fontFamily = Mono, fontSize = 11.sp, color = Dim)
    Spacer(Modifier.height(6.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Chip("приглушать", duck, 11.sp) { duck = true; s.ttsDuck = true }
        Chip("пауза", !duck, 11.sp) { duck = false; s.ttsDuck = false }
    }
    Spacer(Modifier.height(10.dp))
    Button(
        onClick = {
            Toast.makeText(ctx, "Сверни приложение, включи музыку: фраза прозвучит через 10 секунд", Toast.LENGTH_LONG).show()
            Handler(Looper.getMainLooper()).postDelayed(
                { Speaker.speak(ctx, "Проверка звука. Музыка должна стать тише, а голос звучать в наушниках.") },
                10_000
            )
        },
        shape = RectangleShape,
        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)
    ) { Text("Проверить через 10 секунд") }
}

// ---------- редактор: все типы, периодичность, приоритет, длительность, категория, быстрые действия ----------

enum class QuickAction { TOMORROW, POSTPONE, RESTORE, ARCHIVE }

private enum class RepeatMode { DAILY, DAYS, INTERVAL }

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

                if (type != ItemType.GOAL) {
                    Spacer(Modifier.height(16.dp))
                    Text("время (необязательно)", fontFamily = Mono, fontSize = 11.sp, color = Dim)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            onClick = {
                                val cur = time ?: "08:00"
                                TimePickerDialog(
                                    ctx, { _, h, m -> time = minToHhmm(h * 60 + m) },
                                    cur.substring(0, 2).toInt(), cur.substring(3, 5).toInt(), true
                                ).show()
                            },
                            shape = RectangleShape,
                            border = BorderStroke(1.dp, Color.White)
                        ) { Text(time ?: "не задано", fontFamily = Mono) }
                        if (time != null) TextButton(onClick = { time = null; endTime = null }) { Text("убрать") }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text("время окончания (необязательно)", fontFamily = Mono, fontSize = 11.sp, color = Dim)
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
                            shape = RectangleShape,
                            border = BorderStroke(1.dp, Color.White)
                        ) { Text(endTime ?: "не задано", fontFamily = Mono) }
                        if (endTime != null) TextButton(onClick = { endTime = null }) { Text("убрать") }
                    }
                    if (time == null) {
                        Text("сначала укажи время начала", fontSize = 12.sp, color = Dim)
                    } else if (!endOk) {
                        Text("Начало и окончание совпадают", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    } else if (span != null && t0 != null && e0 != null) {
                        val suffix = if (hhmmToMin(e0) < hhmmToMin(t0)) " · окончание на следующий день" else ""
                        Text(hm(span.toLong()) + suffix, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }

                if (type != ItemType.GOAL) {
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
                            shape = RectangleShape,
                            border = BorderStroke(1.dp, Color.White)
                        ) { Text(remindAt ?: "не задано", fontFamily = Mono) }
                        if (remindAt != null) TextButton(onClick = { remindAt = null }) { Text("убрать") }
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

                if (showDate) {
                    Spacer(Modifier.height(16.dp))
                    Text(
                        when (type) {
                            ItemType.HABIT -> "начало отсчёта (по умолчанию сегодня)"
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
