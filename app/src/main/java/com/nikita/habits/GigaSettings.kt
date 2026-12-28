package com.nikita.habits

import android.app.TimePickerDialog
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.time.LocalTime
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.sin

internal object GigaPrefs {
    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences("jarvis_giga", Context.MODE_PRIVATE)

    fun pitch(ctx: Context) = prefs(ctx).getFloat("pitch", 1f).coerceIn(0.7f, 1.3f)
    fun setPitch(ctx: Context, value: Float) {
        prefs(ctx).edit().putFloat("pitch", value).apply()
    }

    fun briefEnabled(ctx: Context, kind: String) =
        prefs(ctx).getBoolean("${kind}_enabled", true)

    fun setBriefEnabled(ctx: Context, kind: String, value: Boolean) {
        prefs(ctx).edit().putBoolean("${kind}_enabled", value).apply()
    }

    fun briefTime(ctx: Context, kind: String): LocalTime {
        val fallback = if (kind == "morning") 450 else 1290
        val min = prefs(ctx).getInt("${kind}_time", fallback).coerceIn(0, 1439)
        return LocalTime.of(min / 60, min % 60)
    }

    fun setBriefTime(ctx: Context, kind: String, time: LocalTime) {
        prefs(ctx).edit().putInt("${kind}_time", time.hour * 60 + time.minute).apply()
    }
}

@Composable
internal fun GigaBriefSettings(ctx: Context) {
    val dialogContext = LocalContext.current
    Text("Сводки", fontFamily = Mono)
    val storage=prefs(ctx)
    var tips by remember{mutableStateOf(storage.getString("briefTips","off")=="on")}
    var voice by remember{mutableStateOf(storage.getString("briefVoice","off")=="on")}
    SwitchRow("Совет на день","К утренней сводке добавится подсказка по делам за неделю.",tips){
        tips=it
        storage.edit().putString("briefTips",if(it)"on" else "off").apply()
    }
    SwitchRow("Читать сводки вслух","В фоновом режиме Jarvis с включённой озвучкой. Учитываются тихие часы и настройка наушников.",voice){
        voice=it
        storage.edit().putString("briefVoice",if(it)"on" else "off").apply()
    }
    listOf("morning" to "Утро", "evening" to "Вечер").forEach { (kind, label) ->
        key(kind) {
            var enabled by remember { mutableStateOf(GigaPrefs.briefEnabled(ctx, kind)) }
            var time by remember { mutableStateOf(GigaPrefs.briefTime(ctx, kind)) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f))
                TextButton(onClick = {
                    TimePickerDialog(dialogContext, { _, hour, minute ->
                        time = LocalTime.of(hour, minute)
                        GigaPrefs.setBriefTime(ctx, kind, time)
                        Brief.schedule(ctx)
                    }, time.hour, time.minute, true).show()
                }) { Text(time.toString(), fontFamily = Mono) }
                Switch(checked = enabled, onCheckedChange = {
                    enabled = it
                    GigaPrefs.setBriefEnabled(ctx, kind, it)
                    Brief.schedule(ctx)
                })
            }
            TextButton(onClick = { Brief.show(ctx, kind) }) { Text("Показать сейчас") }
        }
    }
}

@Composable
internal fun GigaPitchSettings(ctx: Context) {
    var pitch by remember { mutableFloatStateOf(GigaPrefs.pitch(ctx)) }
    Text("Высота голоса · ${(pitch * 100).toInt()}%", fontFamily = Mono)
    ArtSlider(
        value = pitch,
        onValueChange = { pitch = it },
        onValueChangeFinished = { GigaPrefs.setPitch(ctx, pitch) },
        valueRange = 0.7f..1.3f
    )
    TextButton(onClick = {
        pitch = 1f
        GigaPrefs.setPitch(ctx, pitch)
    }) { Text("Сбросить высоту") }
}

@Composable
internal fun GigaVoiceWave(active: Boolean) {
    var phase by remember { mutableIntStateOf(0) }
    LaunchedEffect(active) {
        phase = 0
        while (active) {
            delay(70)
            phase = (phase + 1) % 24
        }
    }
    Canvas(Modifier.fillMaxWidth().height(22.dp)) {
        val step = minOf(5.dp.toPx(), size.width / 22f)
        repeat(21) { i ->
            val envelope = 1f - abs(i - 10) / 11f
            val pulse = if (active) (1f + sin(i * 0.85f - phase * 0.52f)) / 2f else 0.1f
            val h = size.height * (0.1f + 0.7f * envelope * pulse)
            val x = size.width / 2f + (i - 10) * step
            drawLine(
                if (active) Color.White else Dim,
                Offset(x, (size.height - h) / 2f),
                Offset(x, (size.height + h) / 2f),
                strokeWidth = 2.dp.toPx()
            )
        }
    }
}