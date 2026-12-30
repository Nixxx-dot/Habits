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
import androidx.activity.compose.BackHandler
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.material.icons.filled.Close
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ChatBubble(m:ChatLine, onSave:()->Unit={}, onUndo:()->Unit) {
    val mine=m.role==ChatRole.User
    val clip=LocalClipboardManager.current
    var menu by remember(m){mutableStateOf(false)}
    Row(Modifier.fillMaxWidth().padding(vertical=5.dp),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=if(mine)Arrangement.End else Arrangement.Start){
        Box(Modifier.weight(1f,fill=!mine)){
            Column(Modifier.then(if(mine)Modifier.background(Look.panel,Look.shape) else Modifier)
                .combinedClickable(onClickLabel="Действия с сообщением",onLongClick={menu=true},onClick={menu=true})
                .padding(horizontal=if(mine)14.dp else 2.dp,vertical=if(mine)10.dp else 5.dp)){
                Text(m.text,fontSize=16.sp,lineHeight=22.sp)
                m.actions.forEach{ Text("· "+it,fontSize=13.sp,color=Dim) }
                if(m.sources.isNotEmpty())Row(Modifier.horizontalScroll(rememberScrollState())){
                    m.sources.distinct().forEachIndexed{i,id->
                        TextButton({Knowledge.open(id)}){Text(if(m.sources.size==1)"Открыть запись" else "Источник "+(i+1))}
                    }
                }
                if(m.undoCount>0) TextButton(onClick=onUndo){Text("Отменить действие")}
            }
            DropdownMenu(expanded=menu,onDismissRequest={menu=false}){
                DropdownMenuItem(text={Text("Копировать")},onClick={menu=false;clip.setText(AnnotatedString(m.text))})
                DropdownMenuItem(text={Text("В базу знаний")},onClick={menu=false;onSave()})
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AssistantHero(a: AssistantController, name: String, remaining: Int, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val owner = LocalLifecycleOwner.current
    val input=a.draftInput
    val focus=LocalFocusManager.current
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
        if (input.isNotBlank() && !a.busy && !starting && !recording && !transcribing) {
            a.stopLive()
            a.interruptSpeech()
            a.send(input.trim())
            a.draftInput = ""
        }
    }

    fun startRecording() {
        if(starting || a.liveOn || a.busy || recording || transcribing)return
        starting=true
        a.expanded=true
        a.interruptSpeech()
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
        if (VoiceRequest.pending) {
            VoiceRequest.pending=false
            if(!a.liveOn)toggleLive()
        }
    }
    val speaking=Speaker.voicing
    val open=a.expanded || a.liveOn
    val status=when {
        starting -> "Подключаю микрофон…"
        recording -> "Идёт запись · нажми ■ для отправки"
        transcribing || a.liveWorking -> "Распознаю…"
        a.liveOn && a.liveHearing -> "Слышу тебя"
        speaking -> "Говорю"
        a.busy -> "Думаю…"
        a.liveOn -> InputProfile.signal+" · "+InputProfile.route
        else -> null
    }
    fun close(){
        focus.clearFocus()
        a.stopLive()
        if(recording){recorder.stop()?.delete();recording=false}
        a.expanded=false
        a.full=false
    }
    BackHandler(enabled=open && !Knowledge.show && !Mind.visible){close()}
    LaunchedEffect(Knowledge.show,Mind.visible){if(Knowledge.show || Mind.visible){focus.clearFocus();a.stopLive()}}
    Column(modifier.fillMaxWidth().padding(horizontal=if(open)14.dp else 18.dp)){
        if(!open){
            var mode by remember(Controls.revision){ mutableStateOf(Modes.selected(ctx)) }
            Row(Modifier.fillMaxWidth().padding(top=6.dp,bottom=10.dp),verticalAlignment=Alignment.CenterVertically){
                Text(greeting+if(name.isNotBlank())", "+name else "",Modifier.weight(1f),fontSize=25.sp,
                    fontWeight=FontWeight.Medium,letterSpacing=(-.8).sp)
                SmallButton(mode.short){
                    val next=Modes.next(mode)
                    mode=next
                    Modes.set(ctx,next)
                    toast("Режим · "+next.label.lowercase())
                }
            }
        }else{
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                IconButton({close()},enabled=!starting){Icon(Icons.Default.Close,"Свернуть чат",tint=Look.ink)}
                Text("Jarvis",Modifier.weight(1f),fontSize=21.sp,fontWeight=FontWeight.Medium,maxLines=1)
                TextButton({a.full=!a.full}){Text(if(a.full)"Компактно" else "На весь экран",fontSize=13.sp)}
            }
            HorizontalDivider(color=Line,thickness=.5.dp)
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(vertical=8.dp)){
                if(a.messages.isEmpty() && !a.busy){
                    Text(if(remaining>0)"Дел на сегодня · "+remaining else "С чего начнём?",fontSize=20.sp,modifier=Modifier.padding(vertical=8.dp))
                    listOf("Настрой себя","Распланируй завтра","Что ты обо мне знаешь?").forEach{q->
                        TextButton({a.send(q)}){Text(q)}
                    }
                }
                a.messages.forEachIndexed{i,msg->ChatBubble(msg,{a.saveMessage(msg)}){a.undoLine(i)}}
                ActionCards21(ctx)
                if(Engine.draft!=null || Engine.requests.isNotEmpty() || Alerts.reply!=null)
                    OutlinedButton({a.stopLive();Engine.navigate=true}){Text("Проверить в сценариях →")}
                a.review?.let{label->
                    Text(label,color=Look.ink)
                    Row{
                        Button({a.confirmReview(true)},enabled=!a.busy){Text("Применить")}
                        TextButton({a.confirmReview(false)},enabled=!a.busy){Text("Отмена")}
                    }
                }
                a.pending?.let{p->ConfirmCard(p,{a.resolve(true)},{a.resolve(false)})}
                when{
                    a.tuning.proposal!=null->Row{
                        Button({a.tune(true)},enabled=!a.busy){Text("Применить")}
                        TextButton({a.tune(false)},enabled=!a.busy){Text("Отмена")}
                    }
                    a.tuning.active->{
                        FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            a.tuning.choices.forEach{q->OutlinedButton({a.send(q)},enabled=!a.busy,shape=Look.shape,contentPadding=PaddingValues(horizontal=14.dp,vertical=8.dp)){Text(q)}}
                        }
                        Row{
                            if(a.tuning.stage>=0)TextButton({a.send("Пропустить")},enabled=!a.busy){Text("Пропустить")}
                            TextButton({a.cancelGuide()},enabled=!a.busy){Text("Отмена")}
                        }
                    }
                    a.lastKind=="settings" && Controls.saved(ctx)->TextButton({a.undoControl()},enabled=!a.busy){Text("Вернуть прежние настройки")}
                }
            }
            LaunchedEffect(scroll.maxValue,scroll.viewportSize,a.messages.lastOrNull(),a.pending,a.review){
                if(scroll.maxValue!=Int.MAX_VALUE)scroll.scrollTo(scroll.maxValue)
            }
            Row(Modifier.fillMaxWidth().heightIn(min=38.dp),verticalAlignment=Alignment.CenterVertically){
                Text(status?:if(a.messages.size in 1..4)"Нажми на реплику для меню" else "",Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=13.sp,color=Dim)
                if(speaking)TextButton({a.interruptSpeech()}){Text("Прервать")}
                TextButton({toggleLive()},enabled=a.liveOn || (!starting && !recording && !transcribing && !a.busy)){
                    Text(if(a.liveOn)"Стоп Live" else "Live")
                }
            }
            if(recording || a.liveHearing)GigaVoiceWave(true)
        }
        // Keep this row mounted across expand/collapse so the IME keeps its focus.
        Row(Modifier.fillMaxWidth().padding(bottom=if(open)8.dp else 0.dp),verticalAlignment=Alignment.CenterVertically){
            OutlinedTextField(
                input,{a.draftInput=it},shape=Look.shape,
                colors=OutlinedTextFieldDefaults.colors(focusedContainerColor=Look.panel,unfocusedContainerColor=Look.panel,
                    unfocusedBorderColor=Color.Transparent,focusedBorderColor=Dim),
                placeholder={Text(if(open)"Сообщение" else "Спроси или поручи Jarvis",maxLines=1,overflow=TextOverflow.Ellipsis)},
                maxLines=if(open)3 else 1,
                keyboardOptions=KeyboardOptions(imeAction=ImeAction.Send),
                keyboardActions=KeyboardActions(onSend={submit()}),
                modifier=Modifier.weight(1f).onFocusChanged{if(it.isFocused)a.expanded=true}
            )
            Spacer(Modifier.width(8.dp))
            val send=input.isNotBlank() && !recording
            val stop=recording || (a.liveOn && !send)
            val canAct=stop || (!starting && !transcribing && !a.busy)
            Box(Modifier.size(52.dp).background(if(canAct)Look.ink else Dim,Look.shape).clickable(enabled=canAct){
                when{
                    send->submit()
                    a.liveOn->a.stopLive()
                    else->onMic()
                }
            },contentAlignment=Alignment.Center){
                Icon(painterResource(when{stop->R.drawable.ic_stop;send->R.drawable.ic_send;else->R.drawable.ic_mic}),
                    when{recording->"Отправить запись";stop->"Остановить Live";send->"Отправить";else->"Микрофон"},
                    tint=Look.bg,modifier=Modifier.size(Look.value.icon.dp))
            }
        }
        if(!open)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
            TextButton({a.expanded=true}){Text("Открыть чат",fontSize=13.sp)}
            TextButton({toggleLive()}){Text("Голосовой диалог",fontSize=13.sp)}
        }
    }
}
