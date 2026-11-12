package com.nikita.habits
 
import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        val store = HabitStore(this)
        Reminders.scheduleAll(this, store.load())
        setContent { Theme { App(store) } }
    }
}
 
// ---------- тема: только чёрное, белое и серое ----------
 
private val Dim = Color(0xFF8A8A8A)
private val Line = Color(0xFF3A3A3A)
private val Mono = FontFamily.Monospace
 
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
    shapes = Shapes(
        small = RoundedCornerShape(0.dp),
        medium = RoundedCornerShape(0.dp),
        large = RoundedCornerShape(0.dp),
        extraSmall = RoundedCornerShape(0.dp),
        extraLarge = RoundedCornerShape(0.dp)
    ),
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
 
private fun nextUp(habits: List<Habit>): Habit? {
    val now = LocalTime.now().let { it.hour * 60 + it.minute }
    val pending = habits.filter { !it.isDoneToday() && it.time != null }.sortedBy { toMin(it.time!!) }
    return pending.firstOrNull { toMin(it.time!!) >= now } ?: pending.firstOrNull()
}
 
private fun dayStreak(habits: List<Habit>): Int {
    if (habits.isEmpty()) return 0
    fun allDone(d: LocalDate) = habits.all { d.toString() in it.doneDates }
    var day = LocalDate.now()
    if (!allDone(day)) day = day.minusDays(1)
    var n = 0
    while (allDone(day)) { n++; day = day.minusDays(1) }
    return n
}
 
private fun hm(min: Long) = "${min / 60}:${(min % 60).toString().padStart(2, '0')}"
 
// ---------- главный каркас с боковым меню ----------
 
@Composable
fun App(store: HabitStore) {
    val ctx = LocalContext.current
    var habits by remember { mutableStateOf(store.load()) }
    var screen by remember { mutableStateOf(Screen.Today) }
    var showAdd by remember { mutableStateOf(false) }
    var toDelete by remember { mutableStateOf<Habit?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
 
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
 
    fun update(new: List<Habit>) { habits = new; store.save(new) }
 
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
                        onClick = { showAdd = true }, shape = RectangleShape,
                        containerColor = Color.White, contentColor = Color.Black
                    ) { Icon(Icons.Default.Add, contentDescription = "Добавить") }
                }
            }
        ) { pad ->
            when (screen) {
                Screen.Today -> TodayScreen(
                    habits, tick, ctx, pad,
                    onToggle = { h ->
                        val today = LocalDate.now().toString()
                        update(habits.map {
                            if (it.id == h.id)
                                it.copy(doneDates = if (h.isDoneToday()) it.doneDates - today else it.doneDates + today)
                            else it
                        })
                    },
                    onLongPress = { toDelete = it }
                )
                Screen.ScreenTime -> ScreenTimeScreen(ctx, tick, pad)
                Screen.Analytics -> Placeholder(pad, "Аналитика", "Нейросеть разберёт твою статистику и подскажет, где ты проседаешь.")
                Screen.Coach -> Placeholder(pad, "Коуч", "Чат с нейросетью о привычках. Там же можно будет добавлять задачи словами.")
                Screen.Block -> Placeholder(pad, "Блокировка", "Ограничения для отвлекающих приложений.")
                Screen.Settings -> Placeholder(pad, "Настройки", "Выбор нейросети и ключ доступа.")
            }
        }
    }
 
    if (showAdd) AddDialog(
        onDismiss = { showAdd = false },
        onAdd = { title, time ->
            val h = Habit(UUID.randomUUID().toString(), title, time)
            update(habits + h)
            Reminders.schedule(ctx, h)
            showAdd = false
        }
    )
 
    toDelete?.let { h ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Удалить «${h.title}»") },
            text = { Text("Привычка и вся её история пропадут.") },
            confirmButton = {
                TextButton(onClick = {
                    Reminders.cancel(ctx, h)
                    update(habits.filter { it.id != h.id })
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
    habits: List<Habit>, tick: Int, ctx: Context, pad: PaddingValues,
    onToggle: (Habit) -> Unit, onLongPress: (Habit) -> Unit
) {
    val done = habits.count { it.isDoneToday() }
    val next = nextUp(habits)
    val date = remember { LocalDate.now().format(DateTimeFormatter.ofPattern("EEE · dd.MM", Locale("ru"))) }
    val screenMin = remember(tick) { if (ScreenTime.hasAccess(ctx)) ScreenTime.today(ctx).sumOf { it.second } else -1L }
    val streak = dayStreak(habits)
 
    LazyColumn(Modifier.padding(pad)) {
        item {
            Column(Modifier.padding(horizontal = 20.dp)) {
                Text("Сегодня", fontSize = 46.sp, fontWeight = FontWeight.Medium, letterSpacing = (-2).sp)
                Text(date, fontFamily = Mono, fontSize = 13.sp, color = Dim)
                Spacer(Modifier.height(16.dp))
                Segments(habits.size, done)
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
                        if (habits.isEmpty()) "добавь первую привычку" else "на сегодня всё",
                        fontSize = 20.sp, fontWeight = FontWeight.Medium, color = Color.Black
                    )
                }
            }
        }
        items(habits, key = { it.id }) { h ->
            Box(Modifier.padding(horizontal = 20.dp)) {
                HabitRow(h, onToggle = { onToggle(h) }, onLongPress = { onLongPress(h) })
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
fun HabitRow(h: Habit, onToggle: () -> Unit, onLongPress: () -> Unit) {
    val done = h.isDoneToday()
    Column(Modifier.pointerInput(h.id) { detectTapGestures(onLongPress = { onLongPress() }) }) {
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
                Text(h.title, fontSize = 18.sp, color = if (done) Dim else Color.White)
                Spacer(Modifier.height(6.dp))
                WeekDots(h.lastDays(7))
            }
            Text(h.time ?: "", fontFamily = Mono, fontSize = 15.sp, color = if (done) Dim else Color.White)
        }
        HorizontalDivider(color = Line, thickness = 0.5.dp)
    }
}
 
// ---------- экран «Экранное время» ----------
 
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
            val total = usage.sumOf { it.second }
            Text("сегодня всего", fontFamily = Mono, fontSize = 11.sp, color = Dim)
            Text(hm(total), fontFamily = Mono, fontSize = 64.sp, fontWeight = FontWeight.Medium, letterSpacing = (-3).sp)
            Spacer(Modifier.height(20.dp))
            val max = (usage.firstOrNull()?.second ?: 1L).coerceAtLeast(1L)
            LazyColumn {
                items(usage.take(10)) { (name, min) ->
                    Column(Modifier.padding(vertical = 10.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(name, fontSize = 16.sp)
                            Text("$min мин", fontFamily = Mono, fontSize = 14.sp, color = Dim)
                        }
                        Spacer(Modifier.height(8.dp))
                        Segments(10, ((min.toFloat() / max) * 10).roundToInt().coerceIn(1, 10), height = 6.dp, gap = 3.dp)
                    }
                }
            }
        }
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
 
// ---------- диалог добавления ----------
 
private val TIME = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")
 
@Composable
fun AddDialog(onDismiss: () -> Unit, onAdd: (String, String?) -> Unit) {
    var title by remember { mutableStateOf("") }
    var time by remember { mutableStateOf("") }
    val timeOk = time.isEmpty() || TIME.matches(time)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Новая привычка") },
        text = {
            Column {
                OutlinedTextField(title, { title = it }, label = { Text("Название") }, singleLine = true)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    time, { time = it }, label = { Text("Время, ЧЧ:ММ") },
                    singleLine = true, isError = !timeOk
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = title.isNotBlank() && timeOk,
                onClick = { onAdd(title.trim(), time.ifEmpty { null }) }
            ) { Text("Добавить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}
