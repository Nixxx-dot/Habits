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
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); VoiceRequest.check(intent); AddRequest.check(intent); scenes(intent) }
    private fun scenes(i:Intent?){
        if(i?.action=="com.nikita.habits.SCENARIOS"){i.action=null;Engine.navigate=true}
    }
    override fun onStart() { super.onStart(); Speaker.appVisible = true; Maintenance.onOpen(applicationContext, ItemRepository.get(this)) }
    override fun onStop() { super.onStop(); Speaker.appVisible = false }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) VoiceRequest.check(intent)
        if (savedInstanceState == null) AddRequest.check(intent)

        if(savedInstanceState==null)scenes(intent)
        Look.init(this)
        val repo = ItemRepository.get(this)
        Reminders.scheduleAll(this, repo.all())
        TodayCard.refresh(this)
        Brief.schedule(this)
        Engine.schedule(this)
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


enum class Screen(val label: String) {
    Today("Сегодня"),
    Base("Расписание"),
    Inbox("Входящие"),
    Search("Поиск"),
    ScreenTime("Экранное время"),
    Analytics("Аналитика"),
    Studio("Оформление"), Focus("Фокус"), Smart("Jarvis"), Scenarios("Сценарии"), Block("Блокировка"),
    Archive("Архив"),
    History("История"),
    Settings("Настройки"),
}

// ---------- помощники ----------

@Composable
internal fun plannerClock(): java.time.LocalDateTime {
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    val clock by produceState(java.time.LocalDateTime.now(), lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED){
        while (true) {
            value = java.time.LocalDateTime.now()
            delay(60000L - System.currentTimeMillis() % 60000L)
        }
    }
    }
    return clock
}

/** Серия дней, в которые выполнено всё запланированное. Пустые дни пропускаются. */
internal fun dayStreak(items: List<Item>): Int {
    val today = LocalDate.now()
    val habits = items.filter { it.type == ItemType.HABIT && it.needsCheck }.associateWith { it.firstDay() }
    var day = today
    var n = 0
    repeat(730) {
        val s = habits.filter { (x, first) -> day >= first && x.occursOn(day) }.keys
        if (s.isNotEmpty()) {
            if (s.all { it.isDone(day) }) n++ else if (day != today) return n
        }
        day = day.minusDays(1)
    }
    return n
}

internal fun hm(min: Long): String {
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
    var scheduleMode by remember { mutableStateOf(ScheduleMode.Grid) }
    var selectedDate by remember { mutableStateOf(LocalDate.now()) }
    val realDay = plannerClock().toLocalDate()
    var lastDay by remember { mutableStateOf(realDay) }
    LaunchedEffect(realDay) {
        if (selectedDate == lastDay) selectedDate = realDay
        lastDay = realDay
    }
    var newDate by remember { mutableStateOf<String?>(null) }
    var statsFor by remember { mutableStateOf<Item?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    androidx.activity.compose.BackHandler(screen!=Screen.Today && drawer.isClosed && !showEditor){screen=Screen.Today}

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) { tick++; items = repo.all() } }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    fun refresh() { items = repo.all() }
    val inboxCount = items.count { it.inInbox }
    LaunchedEffect(Engine.navigate){
        if(Engine.navigate){
            Engine.navigate=false
            if(Modules.enabled(ctx,Screen.Scenarios)){
                Engine.openCount++
                screen=Screen.Scenarios
                showEditor=false
                if(drawer.isOpen)drawer.close()
            }
        }
    }
    LaunchedEffect(Engine.revision){refresh()}
    val assistant = remember { Conversation.get(ctx) }
    LaunchedEffect(Conversation.open){
        if(Conversation.open){
            Conversation.open=false
            if(Modules.enabled(ctx,Screen.Smart)){
                screen=Screen.Today;showEditor=false
                assistant.expanded=true;assistant.full=true
                if(drawer.isOpen)drawer.close()
            }
        }
    }
    LaunchedEffect(VoiceRequest.pending) {
        if (VoiceRequest.pending) {
            if(!Modules.enabled(ctx,Screen.Smart)){
                VoiceRequest.pending=false
                Toast.makeText(ctx,"Включи Jarvis в настройках модулей",0).show()
            }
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

    LaunchedEffect(Conversation.revision){refresh()}
    LaunchedEffect(SectionSearch.route){SectionSearch.route?.let{screen=it.first}}

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = Look.bg, drawerShape = RectangleShape) {
                Text(
                    "4LIFE", fontFamily = Mono, fontSize = 18.sp, color = Look.ink,
                    modifier = Modifier.padding(start = 20.dp, top = 22.dp, bottom = 14.dp)
                )
                Column(Modifier.verticalScroll(rememberScrollState())) {
                
                @Composable fun entry(s:Screen){
                    if(!Modules.enabled(ctx,s))return
                    val sel = s == screen
                    Box(
                        Modifier.fillMaxWidth()
                            .padding(horizontal=10.dp,vertical=1.dp).background(if (sel) Look.ink else Look.bg,Look.shape)
                            .clickable { screen = s; scope.launch { drawer.close() } }
                            .padding(horizontal = 12.dp, vertical = 12.dp)
                    ) {
                        Text(
                            s.label + (if(s==Screen.Settings && (Updates.latest?.code?:0)>BuildConfig.VERSION_CODE)"  •" else "") + (if (s == Screen.Inbox && inboxCount > 0) "  $inboxCount" else ""), fontSize = 17.sp, fontWeight = FontWeight.Medium,
                            color = if (sel) Look.bg else Color.White
                        )
                    }
                }
                listOf(Screen.Today,Screen.Base,Screen.Inbox,Screen.Focus,Screen.Smart,Screen.Scenarios).forEach{entry(it)}
                if(Modules.enabled(ctx,Screen.Analytics)||Modules.enabled(ctx,Screen.ScreenTime))Fold("Статистика"){entry(Screen.Analytics);entry(Screen.ScreenTime)}
                if(listOf(Screen.Block,Screen.Archive,Screen.History).any{Modules.enabled(ctx,it)})Fold("Управление"){entry(Screen.Block);entry(Screen.Archive);entry(Screen.History)}
                entry(Screen.Studio)
                entry(Screen.Settings)
                }
            }
        }
    ) {
        Scaffold(
            containerColor = Look.bg,
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                val keyboard=WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current)>0
                if(!(screen==Screen.Today && assistant.expanded && Modules.enabled(ctx,Screen.Smart) && (assistant.full || keyboard)))Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Icon(
                        Icons.Default.Menu, contentDescription = "Меню", tint = Look.ink,
                        modifier = Modifier.size(48.dp).clickable { scope.launch { drawer.open() } }.padding((48-Look.value.icon).dp/2)
                    )
                    if (screen == Screen.Today) {
                        Text(realDay.format(DateTimeFormatter.ofPattern("EEE, d MMMM",Locale("ru"))),
                            modifier=Modifier.weight(1f),color=Dim,fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                    } else {
                        TextButton({screen=Screen.Today}){Text("Сегодня",fontSize=14.sp)}
                        Spacer(Modifier.weight(1f))
                    }
                    if (screen != Screen.Search) IconButton(onClick={screen=Screen.Search}) {
                        Icon(Icons.Default.Search,contentDescription="Поиск",tint=Look.ink,modifier=Modifier.size(Look.value.icon.dp))
                    }
                    if (screen == Screen.Today || screen == Screen.Base) {
                        IconButton(onClick = {
                            editing = null
                            val inPlanner = screen == Screen.Base && scheduleMode != ScheduleMode.All
                            newType = if (screen == Screen.Base) (if (inPlanner) ItemType.EVENT else baseFilter ?: ItemType.HABIT) else ItemType.HABIT
                            newDate = if (inPlanner) selectedDate.toString() else null
                            showEditor = true
                        }) {
                            Icon(Icons.Default.Add,contentDescription="Добавить",tint=Look.ink,modifier=Modifier.size((Look.value.icon+4).dp))
                        }
                    }
                }
            }
        ) { pad ->
            when (screen) {
                Screen.Today -> TodayScreen(
                    items, tick, ctx, pad, assistant, { if(it==Screen.Base){selectedDate=LocalDate.now();scheduleMode=ScheduleMode.Grid};screen=it },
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
                    onStretch = { x ->
                        repo.update(x)?.let { Reminders.schedule(ctx,it) }
                        refresh()
                        toastUndo("Длительность изменена")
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
                Screen.Block -> BlockPage(pad)
                Screen.Studio -> StudioPage(pad)
                Screen.Focus -> FocusPage(items, pad)
                Screen.Scenarios -> ScenarioPage(pad)
                Screen.Smart -> SmartPage(pad, items) { assistant.send(it); screen = Screen.Today }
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

    LibraryWindow()
    if(Mind.visible)DeskWindow{prompt->
        if(!ctx.locked()){
            assistant.draftInput=listOf(assistant.draftInput,prompt).filter{it.isNotBlank()}.joinToString("\n")
            assistant.expanded=true
            screen=Screen.Today
            Mind.visible=false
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
                if (i < filled) Look.ink else Color.Transparent, tween(Look.value.speed), label = "segment"
            )
            Box(Modifier.weight(1f).height(height).background(bg).border(1.dp, Look.ink))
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

// ---------- экран «Экранное время» с иконками ----------

@Composable
fun ScreenTimeScreen(ctx: Context, tick: Int, pad: PaddingValues) {
    val allowed = remember(tick) { ScreenTime.hasAccess(ctx) }
    Column(Modifier.padding(pad).padding(horizontal = 20.dp)) {
        Text("Экранное время", fontSize = 28.sp, fontWeight = FontWeight.Medium, letterSpacing = (-.8).sp)
        Spacer(Modifier.height(16.dp))
        if (!allowed) {
            Text("Нужен доступ к статистике использования.", color = Dim)
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = {
                    ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                },
                shape = Look.shape,
                colors = ButtonDefaults.buttonColors(containerColor = Look.ink, contentColor = Look.bg)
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
    val ioScope=rememberCoroutineScope()
    var restoring by remember { mutableStateOf(false) }
    var importNotice by remember{mutableStateOf("")}
    var preview by remember { mutableIntStateOf(0) }
    var pendingImport by remember { mutableStateOf<String?>(null) }
    var askKeys by remember { mutableStateOf(false) }
    var includeKeys by rememberSaveable { mutableStateOf(false) }
    var restoreTick by remember { mutableIntStateOf(0) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            ioScope.launch {
                val ok=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){
                    runCatching {
                        val bytes=repo.exportJson(SettingsBackup.export(ctx,includeKeys)).toByteArray()
                        require(bytes.size<=BACKUP_LIMIT)
                        requireNotNull(ctx.contentResolver.openOutputStream(uri,"wt")).use{it.write(bytes)}
                    }.onFailure{Journal.record(ctx,"Экспорт",it)}.isSuccess
                }
                toast(if(ok)"Резервная копия сохранена" else "Ошибка записи или размер больше 24 МБ")
            }
        }
    }
    fun prepare(read:()->String){
        ioScope.launch{
            val result=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){
                runCatching{prepareBackup(read(),repo)}
            }
            result.onSuccess{data->
                preview=data.count
                importNotice=data.notice
                pendingImport=data.json
            }.onFailure{error->
                Journal.record(ctx,"Импорт",error)
                toast(when(error){
                    is ImportIssue->error.message
                    is org.json.JSONException->"Неполный или повреждённый JSON."
                    is java.nio.charset.CharacterCodingException->"Файл должен быть в UTF-8 или UTF-16 с меткой."
                    else->"Не удалось открыть файл. Сохрани копию в «Загрузки» и повтори."
                })
            }
        }
    }
    val importLauncher=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri ->
        if(uri!=null)prepare{requireNotNull(ctx.contentResolver.openInputStream(uri)).use{it.limitedText()}}
    }

    Column(Modifier.padding(pad).padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
        Text("Настройки", fontSize = 28.sp, fontWeight = FontWeight.Medium, letterSpacing = (-.8).sp)
        Spacer(Modifier.height(12.dp))
        SectionFinder(Screen.Settings){
        Spacer(Modifier.height(6.dp))
        Modules.Controls(ctx)
        key(restoreTick) {
            if(Modules.enabled(ctx,Screen.Smart)){
            Fold("Модель и характер"){AssistantSettingsSection(ctx)}
            Fold("Режимы и тишина"){ModeSettingsSection(ctx)}
            Fold("Голос и озвучка"){VoiceSettingsSection(ctx)}
            }
            Fold("Уведомления и сводки"){NotificationAccess(ctx);CardSettingsSection(ctx)}
        }
        UpdateSection(ctx,repo)
        Fold("Резервная копия"){
        BackupList(ctx) { raw -> prepare { raw } }
        PermRow("Сохранить резервную копию") { askKeys = true }
        PermRow("Восстановить из копии") { importLauncher.launch(arrayOf("*/*")) }
        }
        Fold("Системные разрешения"){
        if(Build.VERSION.SDK_INT >= 31) PermRow("Точные напоминания") {
            if (Build.VERSION.SDK_INT >= 31) open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg))
        }
        PermRow("Статистика использования") { open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        PermRow("Работа в фоне, батарея") { open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        PermRow("Все разрешения приложения") { open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)) }
        }
        Fold("Диагностика"){ Diagnostics(ctx) }
        }
        Spacer(Modifier.height(40.dp))
    }

    if (askKeys) {
        val fileName = "4LIFE-backup-${LocalDate.now()}.json"
        AlertDialog(
            onDismissRequest = { askKeys = false },
            title = { Text("Резервная копия") },
            text = {
                Text(
                    "В JSON войдут дела, история изменений, настройки и база знаний с текстом документов. Архив разговоров останется на телефоне. " +
                        "Файл не зашифрован. Храни его в надёжном месте."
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
            onDismissRequest = { if(!restoring) pendingImport = null },
            title = { Text("Восстановить из копии?") },
            text = {
                val (hasSettings, hasKeys) = remember(text){SettingsBackup.info(text)}
                Text(
                    "Текущие данные (${repo.all().size} записей) будут заменены данными из файла " +
                        "($preview).$importNotice" +
                        (if (hasSettings) " Настройки и база знаний из файла заменят соответствующие данные" +
                            (if (hasKeys) " вместе с API-ключами." else ", ключи останутся прежними.") else "") +
                        " Открывай только свои копии. Текущие записи сохранятся на устройстве без ключей.",modifier=Modifier.verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                TextButton(enabled=!restoring,onClick = {
                    restoring=true
                    ioScope.launch(kotlinx.coroutines.NonCancellable){
                    val old = repo.all()
                    val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){repo.importJson(text)}
                    restoring=false
                    pendingImport = null
                    if (r.isSuccess) {
                        old.forEach { Reminders.cancel(ctx, it) }
                        Reminders.scheduleAll(ctx, repo.all())
                        onChanged()
                        val nSet = runCatching{
                            SettingsBackup.restore(ctx,org.json.JSONObject(text).optJSONObject("settings"))
                        }.getOrElse{Journal.record(ctx,"Настройки из копии",it);-1}
                        if(!Modules.enabled(ctx,Screen.Smart))ctx.stopService(Intent(ctx,WakeService::class.java))
                        Brief.schedule(ctx)
                        restoreTick++
                        if(nSet<0)toast("Дела восстановлены. Базу знаний и настройки восстановить полностью не удалось.")
                        else toast("Восстановлено записей: ${r.getOrNull()}" + if (nSet > 0) ", настроек: $nSet" else "")
                    } else {
                        toast("Не удалось восстановить")
                    }
                }}) { Text(if(restoring)"Восстанавливаю…" else "Заменить") }
            },
            dismissButton = { TextButton(enabled=!restoring,onClick = { pendingImport = null }) { Text("Отмена") } }
        )
    }
}

@Composable
fun PermRow(label: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.fillMaxWidth().heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically){
            Text(label, fontSize=15.sp,modifier=Modifier.weight(1f).padding(vertical=10.dp))
            Text("›",fontSize=20.sp,color=Look.ink,modifier=Modifier.padding(horizontal=6.dp))
        }
        HorizontalDivider(color = Line, thickness = 0.5.dp)
    }
}

// ---------- заглушки будущих разделов ----------

@Composable
fun Placeholder(pad: PaddingValues, title: String, text: String) {
    Column(Modifier.padding(pad).padding(horizontal = 20.dp)) {
        Text(title, fontSize = 28.sp, fontWeight = FontWeight.Medium, letterSpacing = (-.8).sp)
        Spacer(Modifier.height(16.dp))
        Segments(5, 0)
        Spacer(Modifier.height(16.dp))
        Text("скоро", fontFamily = Mono, fontSize = 13.sp, color = Dim)
        Spacer(Modifier.height(8.dp))
        Text(text, color = Dim)
    }
}

// ---------- общие элементы ----------

internal val DAY_LABELS = listOf("пн", "вт", "ср", "чт", "пт", "сб", "вс")

@Composable
fun RowScope.Chip(label: String, selected: Boolean, size: androidx.compose.ui.unit.TextUnit = 11.sp, onClick: () -> Unit) {
    Box(
        Modifier.weight(1f).heightIn(min=40.dp)
            .background(if(selected)Look.ink else Look.panel, Look.shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label, fontSize = size, textAlign=TextAlign.Center,maxLines = 2,overflow=TextOverflow.Ellipsis,
            color = if (selected) Look.bg else Look.ink
        )
    }
}

internal fun typeName(t: ItemType) = when (t) {
    ItemType.HABIT -> "привычка"
    ItemType.EVENT -> "событие"
    ItemType.TASK -> "задача"
    ItemType.GOAL -> "цель"
}

internal fun typePlural(t: ItemType) = when (t) {
    ItemType.HABIT -> "привычки"
    ItemType.EVENT -> "события"
    ItemType.TASK -> "задачи"
    ItemType.GOAL -> "цели"
}

internal fun dateShort(iso: String) = LocalDate.parse(iso).format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))

internal fun Item.summary(): String {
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

internal fun Item.meta(includeType: Boolean, includeEnd: Boolean = true): String {
    val parts = mutableListOf<String>()
    if (includeType) parts.add(typeName(type))
    if (priority > 0 && type == ItemType.TASK) parts.add("!".repeat(priority))
    if (includeEnd && durationMin != null) parts.add(if (time != null) "до " + endLabel() else hm(durationMin.toLong()))
    if (category.isNotBlank()) parts.add("#$category")
    return parts.joinToString(" · ")
}

@Composable
internal fun SmallButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier.background(Look.panel,Look.shape).clickable(onClick = onClick).padding(horizontal = 11.dp, vertical = 12.dp)
    ) { Text(label, fontSize = 13.sp,color=Look.ink) }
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
            Text("Входящие", fontSize = 28.sp, fontWeight = FontWeight.Medium, letterSpacing = (-.8).sp)
            Spacer(Modifier.height(8.dp))
            Text("Задачи без срока", color = Dim, fontSize = 13.sp)
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    text, { text = it }, placeholder = { Text("Новая мысль или задача") },
                    singleLine = true, modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.size(56.dp).background(Look.ink)
                        .clickable(enabled = text.isNotBlank()) { onAdd(text.trim()); text = "" },
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Default.Add, contentDescription = "Добавить", tint = Look.bg) }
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
                        Box {
                            var pick by remember { mutableStateOf(false) }
                            TextButton({pick=true}) { Text("Назначить") }
                            DropdownMenu(expanded=pick,onDismissRequest={pick=false}){
                                fun choose(d:LocalDate){pick=false;onSchedule(x,d.toString())}
                                DropdownMenuItem(text={Text("Сегодня")},onClick={choose(LocalDate.now())})
                                DropdownMenuItem(text={Text("Завтра")},onClick={choose(LocalDate.now().plusDays(1))})
                                DropdownMenuItem(text={Text("Выбрать дату")},onClick={
                                    pick=false
                                    val now=LocalDate.now()
                                    val dlg=DatePickerDialog(ctx,{_,y,m,d->choose(LocalDate.of(y,m+1,d))},
                                        now.year,now.monthValue-1,now.dayOfMonth)
                                    dlg.datePicker.minDate=System.currentTimeMillis()-1000
                                    dlg.show()
                                })
                            }
                        }
                    }
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 20.dp), color = Line, thickness = 0.5.dp)
                }
            }
            item {
                if (inbox.isEmpty()) Text("Нет задач без срока.", color = Dim, modifier = Modifier.padding(20.dp))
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
            Text("Архив", fontSize = 28.sp, fontWeight = FontWeight.Medium, letterSpacing = (-.8).sp)
            Spacer(Modifier.height(14.dp))
            if (completed > 0) {
                Button(
                    onClick = onArchiveCompleted,
                    shape = Look.shape,
                    colors = ButtonDefaults.buttonColors(containerColor = Look.ink, contentColor = Look.bg)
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

internal fun goalLine(gp: GoalProgress): String {
    val parts = mutableListOf("${(gp.fraction * 100).roundToInt()}%")
    if (gp.tasksTotal > 0) parts.add("задачи ${gp.tasksDone}/${gp.tasksTotal}")
    val hr = gp.habitRate
    if (hr != null) parts.add("привычки ${(hr * 100).roundToInt()}%")
    if (gp.tasksTotal == 0 && hr == null) parts.add("ничего не привязано")
    return parts.joinToString(" · ")
}

// ---------- статистика привычки ----------

@Composable
internal fun StatCell(label: String, value: String) {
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
                                        1 -> Modifier.background(Look.ink)
                                        0 -> Modifier.border(1.dp, Look.ink)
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

// ---------- поиск ----------

@Composable
internal fun SelChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .then(if (selected) Modifier.background(Look.ink) else Modifier.background(Look.panel,Look.shape))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) { Text(label, fontFamily = Mono, fontSize = 11.sp, color = if (selected) Look.bg else Look.ink) }
}

@Composable
fun SearchScreen(all: List<Item>, pad: PaddingValues, onEdit: (Item) -> Unit) {
    var q by remember { mutableStateOf(SearchQuery()) }
    val results = search(all, q)
    val categories = all.map { it.category }.filter { it.isNotBlank() }.distinct().sorted()

    LazyColumn(Modifier.padding(pad)) {
        item {
            Column(Modifier.padding(horizontal = 20.dp)) {
                Text("Поиск", fontSize = 28.sp, fontWeight = FontWeight.Medium, letterSpacing = (-.8).sp)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    q.text, { q = q.copy(text = it) },
                    placeholder = { Text("Название, заметка, категория") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )

                val changed = q.copy(text="") != SearchQuery()
                Fold(if(changed)"Фильтры и сортировка · выбраны" else "Фильтры и сортировка"){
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
                if(changed)TextButton({q=SearchQuery(text=q.text)}){Text("Сбросить фильтры")}
                }
                Spacer(Modifier.height(10.dp))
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
                    Text(x.title, fontSize = 18.sp, color = if (x.status == ItemStatus.ARCHIVED) Dim else Look.ink)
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

internal fun historyLabel(e: HistoryEntry): String {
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
            Text("История", fontSize = 28.sp, fontWeight = FontWeight.Medium, letterSpacing = (-.8).sp)
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = onUndo,
                enabled = entries.any { !it.reverted && it.action in undoable },
                shape = Look.shape,
                colors = ButtonDefaults.buttonColors(containerColor = Look.ink, contentColor = Look.bg)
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
                                color = if (e.reverted) Dim else Look.ink
                            )
                        }
                        Text(
                            e.title.ifBlank { "—" }, fontSize = 16.sp,
                            color = if (e.reverted) Dim else Look.ink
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

    var visible by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {

        delay(350)
        visible = false
        delay(350)
        onDone()
    }
    AnimatedVisibility(visible = visible, exit = fadeOut(tween(300))) {
        Box(Modifier.fillMaxSize().background(Look.bg), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.size(156.dp), tint=Look.ink)
                Text("4LIFE", fontFamily = Mono, fontSize = 14.sp, color = Dim)
            }
        }
    }
}

// ---------- график экранного времени за неделю ----------

@Composable
internal fun ScreenTimeChart(ctx: Context, tick: Int) {
    val days = remember(tick) { ScreenTime.lastDays(ctx, 7) }
    val maxMin = (days.maxOfOrNull { it.second } ?: 0L).coerceAtLeast(1L)
    val avg = if (days.isEmpty()) 0L else days.sumOf { it.second } / days.size
    Text("последние 7 дней · в среднем ${hm(avg)}", fontFamily = Mono, fontSize = 11.sp, color = Dim)
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth().height(70.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
        days.forEach { (_, m) ->
            val h = if (m == 0L) 2.dp else (66f * m / maxMin).dp
            Box(Modifier.weight(1f).height(h).background(if (m == 0L) Line else Look.ink))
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
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        AiPresets.all.forEach { p ->
            SelChip(p.label, preset == p.id) {
                preset = p.id
                settings.presetId = p.id
                key = settings.key()
                status = null
            }
        }
    }
    ModelFields(ctx,preset)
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
        label = { Text(if(preset.startsWith("groq"))"Ключ Groq · чат и голос" else if(preset=="ollama")"Ключ прокси · необязательно" else "Ключ выбранного провайдера") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(8.dp))
    if(!preset.startsWith("groq")){
        Text("Распознавание голоса выбирается отдельно в разделе «Маршруты и доступ».",color=Dim,fontSize=13.sp)
    }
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
            shape = Look.shape,
            colors = ButtonDefaults.buttonColors(containerColor = Look.ink, contentColor = Look.bg)
        ) { Text("Проверить связь") }
        Spacer(Modifier.width(12.dp))
        status?.let { Text(it, fontFamily = Mono, fontSize = 12.sp, color = Dim, modifier = Modifier.weight(1f)) }
    }

    Spacer(Modifier.height(20.dp))
    ModelPanel(ctx)
    Text("характер", fontFamily = Mono, fontSize = 11.sp, color = Dim)
    Spacer(Modifier.height(6.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Personas.presets.forEach { (label, text) ->
            SelChip(label, persona == text) { persona = text; settings.persona = text }
        }
    }
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        persona, { persona = it; settings.persona = it },
        label = { Text("Как должен говорить ассистент") },
        minLines = 3, maxLines = 8, modifier = Modifier.fillMaxWidth()
    )
    TextButton(onClick = { persona = Personas.NATURAL; settings.persona = "" }) { Text("Вернуть адаптивный стиль") }
    Text("Манеру можно поменять и словами: «Джарвис, говори короче».", fontSize = 12.sp, color = Dim)
}

@Composable
internal fun SelRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(20.dp).then(if (selected) Modifier.background(Look.ink) else Modifier.border(1.5.dp, Look.ink)),
            contentAlignment = Alignment.Center
        ) {
            if (selected) Icon(Icons.Default.Check, contentDescription = null, tint = Look.bg, modifier = Modifier.size(16.dp))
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
            shape = Look.shape,
            colors = ButtonDefaults.buttonColors(containerColor = Look.ink, contentColor = Look.bg)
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
            Text("Текущее и следующее дело в шторке уведомлений.", fontSize = 12.sp, color = Dim)
        }
        Switch(checked = on, onCheckedChange = { on = it; TodayCard.setEnabled(ctx, it) })
    }
}

// ---------- режим работы и настройка озвучки ----------

@Composable
internal fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp)
            Text(subtitle, fontSize = 12.sp, color = Dim)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
internal fun TimeButton(label: String, value: String, onPick: (String) -> Unit) {
    val ctx = LocalContext.current
    OutlinedButton(
        onClick = {
            TimePickerDialog(
                ctx, { _, h, m -> onPick(minToHhmm(h * 60 + m)) },
                value.substring(0, 2).toInt(), value.substring(3, 5).toInt(), true
            ).show()
        },
        shape = Look.shape,
        border = BorderStroke(1.dp, Look.ink)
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
    ArtSlider(value = vol, onValueChange = { vol = it; s.ttsVolume = it }, valueRange = 0.2f..1f)
    Text("скорость речи", fontFamily = Mono, fontSize = 11.sp, color = Dim)
    ArtSlider(value = rate, onValueChange = { rate = it; s.ttsRate = it }, valueRange = 0.7f..1.5f)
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
        shape = Look.shape,
        colors = ButtonDefaults.buttonColors(containerColor = Look.ink, contentColor = Look.bg)
    ) { Text("Проверить через 10 секунд") }
}

