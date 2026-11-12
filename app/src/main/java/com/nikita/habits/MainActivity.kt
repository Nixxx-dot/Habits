package com.nikita.habits

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.time.LocalDate
import java.util.UUID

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

private val Dark = darkColorScheme(
    background = Color(0xFF0B0B0D),
    surface = Color(0xFF16161A),
    primary = Color(0xFF8AB4F8),
    onPrimary = Color(0xFF0B0B0D),
    onBackground = Color(0xFFECECEC),
    onSurface = Color(0xFFECECEC),
)

@Composable
fun Theme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = Dark, content = content)

private val TIME = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")

@Composable
fun App(store: HabitStore) {
    val ctx = LocalContext.current
    var habits by remember { mutableStateOf(store.load()) }
    var showAdd by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }

    // обновляем экранное время, когда возвращаемся в приложение
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    fun update(new: List<Habit>) { habits = new; store.save(new) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            FloatingActionButton(onClick = { showAdd = true }, containerColor = MaterialTheme.colorScheme.primary) {
                Icon(Icons.Default.Add, contentDescription = "Добавить")
            }
        }
    ) { pad ->
        LazyColumn(
            modifier = Modifier.padding(pad).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Spacer(Modifier.height(24.dp))
                Text("Сегодня", style = MaterialTheme.typography.headlineLarge)
                Text(LocalDate.now().toString(), color = Color.Gray)
                Spacer(Modifier.height(8.dp))
            }
            items(habits, key = { it.id }) { h ->
                HabitCard(
                    h,
                    onToggle = {
                        val today = LocalDate.now().toString()
                        update(habits.map {
                            if (it.id == h.id)
                                it.copy(doneDates = if (h.isDoneToday()) it.doneDates - today else it.doneDates + today)
                            else it
                        })
                    },
                    onDelete = {
                        Reminders.cancel(ctx, h)
                        update(habits.filter { it.id != h.id })
                    }
                )
            }
            item { ScreenTimeCard(ctx, tick) }
            item { Spacer(Modifier.height(88.dp)) }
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
}

@Composable
fun HabitCard(h: Habit, onToggle: () -> Unit, onDelete: () -> Unit) {
    val done = h.isDoneToday()
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledIconToggleButton(checked = done, onCheckedChange = { onToggle() }) {
                Icon(Icons.Default.Check, contentDescription = "Готово")
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(h.title, style = MaterialTheme.typography.titleMedium)
                val sub = listOfNotNull(h.time, h.streak().takeIf { it > 0 }?.let { "серия $it" })
                if (sub.isNotEmpty()) Text(sub.joinToString(" · "), color = Color.Gray)
            }
            IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, contentDescription = "Удалить", tint = Color.Gray) }
        }
    }
}

@Composable
fun ScreenTimeCard(ctx: Context, tick: Int) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("Экранное время", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            val allowed = remember(tick) { ScreenTime.hasAccess(ctx) }
            if (!allowed) {
                Text("Нужен доступ к статистике использования.", color = Color.Gray)
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                    ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }) { Text("Открыть настройки") }
            } else {
                val usage = remember(tick) { ScreenTime.today(ctx) }
                val total = usage.sumOf { it.second }
                Text("Всего: ${total / 60} ч ${total % 60} мин", color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(6.dp))
                usage.take(6).forEach { (name, min) ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(name); Text("$min мин", color = Color.Gray)
                    }
                }
            }
        }
    }
}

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
                    time, { time = it }, label = { Text("Время напоминания, ЧЧ:ММ") },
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
