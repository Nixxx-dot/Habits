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

// ---------- ассистент на главном экране ----------

@Composable
internal fun ChatBubble(m: ChatLine, onUndo: () -> Unit) {
    if (m.role == ChatRole.User) {
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.End) {
            Box(Modifier.widthIn(max = 280.dp).border(1.dp, Look.ink).padding(horizontal = 12.dp, vertical = 8.dp)) {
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
internal fun ConfirmCard(p: PendingAction, onYes: () -> Unit, onNo: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).border(1.dp, Look.ink).padding(14.dp)) {
        Text("Удалить «${p.title}»?", fontSize = 16.sp)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.background(Look.ink).clickable(onClick = onYes).padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text("Да, удалить", fontFamily = Mono, fontSize = 12.sp, color = Look.bg)
            }
            SmallButton("Нет") { onNo() }
        }
    }
}

@Composable
fun AssistantHero(a: AssistantController, name: String, remaining: Int, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val owner = LocalLifecycleOwner.current
    var input by remember { mutableStateOf("") }
    var starting by remember { mutableStateOf(false) }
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
    LaunchedEffect(a.expanded,a.messages.lastOrNull(), a.busy, a.pending,a.review) { scroll.animateScrollTo(scroll.maxValue) }
    // live не должен слушать, когда приложение свёрнуто или экран закрыт
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) {
            a.stopLive()
            recorder.stop()?.delete()
            recording=false
        } }
        owner.lifecycle.addObserver(obs)
        onDispose {
            owner.lifecycle.removeObserver(obs)
            recorder.stop()?.delete()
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
        if(starting || a.liveOn)return
        starting=true
        Speaker.stop()
        Speaker.warm(ctx)
        scope.launch{
            try {
                recording=recorder.start()
                if(!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)){
                    recorder.stop()?.delete()
                    recording=false
                }else if(!recording)toast("Микрофон занят. Попробуй ещё раз.")
            }finally{starting=false}
        }
    }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRecording() else toast("Без разрешения на микрофон голос не работает")
    }
    val livePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) a.startLive() else toast("Без разрешения на микрофон live не работает")
    }

    fun stopAndSend() {
        recording = false
        val trace=Timing("Диктовка")
        val file = recorder.stop()
        if (file == null) {
            toast("Слишком коротко, попробуй ещё раз")
            return
        }
        transcribing = true
        scope.launch {
            trace.startRecognition()
            val r=try{Whisper.transcribe(ctx,file)}finally{file.delete();transcribing=false}
            trace.recognized()
            r.onSuccess { text ->
                if (!usableTranscript(text)) toast("Не расслышал, повтори") else a.submit(text,trace)
            }.onFailure { e -> toast(e.message ?: "Ошибка распознавания") }
        }
    }

    fun onMic() {
        if ((a.busy && !recording) || transcribing || starting) return
        when {
            recording -> stopAndSend()
            ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> startRecording()
            else -> micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun toggleLive() {
        if(starting)return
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
        starting -> "Подключаю микрофон…"
        recording -> "● "+InputProfile.route+" · нажми ещё раз для отправки"
        transcribing || a.liveWorking -> "распознаю…"
        a.liveOn && a.liveHearing -> "● слышу"
        a.liveOn && a.busy -> "думаю…"
        a.liveOn -> "● Live · "+InputProfile.route+" · слушаю"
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
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                input, { input = it },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = Look.panel,
                    unfocusedContainerColor = Look.panel,
                    unfocusedBorderColor = Color.Transparent,
                    focusedBorderColor = Dim
                ),
                placeholder = { Text("Спроси или поручи Jarvis",maxLines=1,overflow=TextOverflow.Ellipsis) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submit() }),
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.size(52.dp).background(Look.ink,Look.shape).clickable {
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
                    tint = Look.bg, modifier = Modifier.size(Look.value.icon.dp)
                )
            }
        }
        if (!a.expanded || (a.messages.isEmpty() && !a.busy && a.pending == null)) {
            Spacer(Modifier.height(2.dp))
        } else Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)) {
            a.messages.forEachIndexed { i, msg -> ChatBubble(msg) { a.undoLine(i) } }
            if (a.busy && !a.liveOn) Text("думаю…", fontFamily = Mono, fontSize = 12.sp, color = Dim)
            if(Engine.draft!=null || Engine.requests.isNotEmpty() || Alerts.reply!=null)
                OutlinedButton({a.stopLive();Engine.navigate=true}){Text("Проверить в сценариях →")}
            a.review?.let { label ->
                Text(label,color=Look.ink)
                Row{
                    TextButton({a.confirmReview(true)},enabled=!a.busy){Text("Применить")}
                    TextButton({a.confirmReview(false)},enabled=!a.busy){Text("Отмена")}
                }
            }
            a.pending?.let { p -> ConfirmCard(p, onYes = { a.resolve(true) }, onNo = { a.resolve(false) }) }
        }

        if (status != null) {
            Text(status, fontFamily = Mono, fontSize = 12.sp, color = Dim, modifier = Modifier.padding(vertical = 4.dp))
            GigaVoiceWave(recording || a.liveHearing)
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if(a.messages.isEmpty())Text("Осталось · $remaining", fontFamily = Mono, fontSize = 12.sp, color = Dim)
            else Text(if(a.expanded)"Свернуть чат" else "Чат · "+a.messages.size,Modifier.clickable{a.expanded=!a.expanded}.padding(vertical=11.dp),color=Look.ink,fontSize=13.sp)
            Text(if (a.liveOn) "Остановить диалог" else "Голосовой диалог",Modifier.clickable{toggleLive()}.padding(vertical=10.dp),fontSize=13.sp,color=Look.ink)

        }
    }
}

