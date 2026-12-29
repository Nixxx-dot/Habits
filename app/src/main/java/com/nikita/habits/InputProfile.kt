package com.nikita.habits

import android.content.Context
import android.media.*
import kotlinx.coroutines.ensureActive
import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext

internal object InputProfile {
    var signal by mutableStateOf("Слушаю")
    var route by mutableStateOf("")
    fun source(c:Context)=if(prefs(c).getString("inputMode","")=="speech")
        MediaRecorder.AudioSource.VOICE_RECOGNITION else MediaRecorder.AudioSource.MIC

    fun preferred(c:Context):AudioDeviceInfo? {
        val mode=prefs(c).getString("inputRoute","auto")
        val devices=c.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_INPUTS)
        return when(mode){
            "phone" -> devices.firstOrNull{it.type==AudioDeviceInfo.TYPE_BUILTIN_MIC}
            "headset" -> devices.firstOrNull{it.type in listOf(AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_USB_HEADSET,AudioDeviceInfo.TYPE_BLUETOOTH_SCO,AudioDeviceInfo.TYPE_BLE_HEADSET)}
            else -> null
        }
    }
    fun describe(d:AudioDeviceInfo?)=when(d?.type){
        AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Телефон"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Проводная гарнитура"
        AudioDeviceInfo.TYPE_USB_HEADSET,AudioDeviceInfo.TYPE_USB_DEVICE -> "USB"
        else -> "Выбор Android"
    }
}

@Composable fun MicrophoneSettings(){
    val c=LocalContext.current
    val p=prefs(c)
    var target by remember{mutableStateOf(p.getString("inputRoute","auto"))}
    var speech by remember{mutableStateOf(p.getString("inputMode","")=="speech")}
    Fold("Микрофон и Live"){
        Text("Изменения применятся при следующем запуске записи. Android может выбрать другой вход.",color=Dim)
        for((id,title) in listOf("auto" to "Автоматически","phone" to "Телефон","headset" to "Гарнитура")){
            PermRow((if(id==target)"✓  " else "")+title){target=id;p.edit().putString("inputRoute",id).apply()}
        }
        SwitchRow("Обработка речи Android","Режим речи и доступное на устройстве подавление шума для Live и активации. Если пропадают слова, выключи.",speech){
            speech=it;p.edit().putString("inputMode",if(it)"speech" else "mic").apply()
        }
        var allow by remember{mutableStateOf(c.option("voiceInterrupt",false))}
        SwitchRow("Можно перебивать в наушниках","Live и диалог после имени будут слушать речь и во время ответа. На динамике микрофон всегда ждёт конца озвучки.",allow){
            allow=it
            p.edit().putString("voiceInterrupt",if(it)"on" else "off").apply()
        }
        Fold("Чувствительность · Silero"){
            Text("Фон оценивается на телефоне. Речь с телевизора и другие голоса тоже могут быть распознаны.",color=Dim)
            for((key,title) in listOf("sensitivity" to "Телефон","headsetSensitivity" to "Гарнитура")){
                var mode by remember(key){mutableStateOf(p.getString(key,p.getString("sensitivity","normal")))}
                Text(title,color=Look.ink)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                    for((id,label) in listOf("low" to "Шумно","normal" to "Обычно","high" to "Тихо")){
                        TextButton({mode=id;p.edit().putString(key,id).apply()}){Text((if(mode==id)"✓ " else "")+label)}
                    }
                }
            }
        }
        var accurate by remember{mutableStateOf(p.getString("whisper","")=="accurate")}
        SwitchRow("Точное распознавание","Whisper Large V3 вместо Turbo для всех сетевых режимов. Ответ может занять больше времени.",accurate){
            accurate=it
            p.edit().putString("whisper",if(it)"accurate" else "fast").apply()
        }
        if(accurate)Flag(c,"fastLive","Turbo для разговора","Оставить точную модель для диктовки и ускорить Live и диалог после имени.",false)
        PaceSettings(c)
        Meter(c)
        Text("Последний вход · "+InputProfile.route.ifBlank{"ещё нет записи"},color=Dim)
        TextButton({Speaker.speak(c,"Я здесь. Вечер свободен с 17:00 до 21:00.")}){Text("Проверить голос")}
        if(!AiSettings(c).ttsEnabled || Modes.effective(c)==Mode.QUIET)Text("Для голосовых ответов включи озвучку и выйди из тихого режима.")
        Fold("Задержки голоса"){TimingPanel()}
    }
}

@Composable
internal fun Flag(c:Context,id:String,title:String,note:String,default:Boolean=true){
    var value by remember(id){mutableStateOf(c.option(id,default))}
    SwitchRow(title,note,value){
        value=it
        prefs(c).edit().putString(id,if(it)"on" else "off").apply()
    }
}

@Composable internal fun PaceSettings(c:Context){
    var pause by remember{mutableIntStateOf(c.pauseMs())}
    fun save(ms:Int){
        pause=ms
        prefs(c).edit().putString("pauseMs",ms.toString()).apply()
    }
    Text("Пауза в конце фразы · $pause мс",color=Look.ink)
    ArtSlider(pause.toFloat(),{pause=(it/20).roundToInt()*20},200f..2200f){save(pause)}
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
        listOf(260 to "Быстро",440 to "Обычно",820 to "Спокойно").forEach{(n,t)->
            TextButton({save(n)}){Text(t,fontSize=13.sp)}
        }
    }
    Flag(c,"voiceAdaptive","Учитывать темп","Добавлять до 224 мс, если были паузы внутри фразы.")
    Flag(c,"voiceJoin","Склеивать реплики Live","Если ты продолжаешь мысль во время распознавания, Jarvis подождёт продолжения.")
    Flag(c,"voiceStream","Говорить по фразам","Начать озвучку до конца ответа. Отключи, если выбранный сервис не поддерживает поток.")
}

@Composable internal fun TimingPanel(){
    val samples=Delays.samples
    Text("От конца речи до сигнала запуска синтезатора. Звук в наушниках может запаздывать ещё немного. Хранятся только замеры текущего сеанса приложения.",color=Dim,fontSize=13.sp)
    if(samples.isEmpty())Text("Задай вопрос голосом и вернись сюда.")
    samples.forEachIndexed{i,s->
        fun ms(v:Long?)=if(v==null)"—" else "$v мс"
        Text("${s.mode} · ${s.path} · ${ms(s.total)}",color=Look.ink,modifier=Modifier.padding(top=10.dp))
        if(i==0){
            Text("Пауза · ${s.wait} мс\nWhisper · ${ms(s.recognition)}\nДо первой фразы после распознавания · ${ms(s.processing)}\nЗапуск голоса · ${ms(s.synth)}",fontSize=14.sp)
            Text("Прочерк означает, что этап пропущен или замер недоступен. Общее время включает ожидание очереди.",color=Dim,fontSize=12.sp)
        }
    }
    if(samples.isNotEmpty())TextButton({Delays.clear()}){Text("Сбросить замеры")}
}

@Composable
private fun Meter(c:Context){
    var active by remember{mutableStateOf(false)}
    var status by remember{mutableStateOf("")}
    var value by remember{mutableFloatStateOf(0f)}
    val owner=androidx.compose.ui.platform.LocalLifecycleOwner.current
    val token=remember{Any()}
    DisposableEffect(owner){
        val obs=androidx.lifecycle.LifecycleEventObserver{_,e->
            if(e==androidx.lifecycle.Lifecycle.Event.ON_STOP)active=false
        }
        owner.lifecycle.addObserver(obs)
        onDispose{owner.lifecycle.removeObserver(obs)}
    }
    val permission=androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ){if(it)active=true else status="Разреши доступ к микрофону."}
    LaunchedEffect(active){
        if(!active)return@LaunchedEffect
        if(!Microphone.claim(token)){
            status="Микрофон занят."
            active=false
            return@LaunchedEffect
        }
        try{
            status="Произнеси пару слов"
            var peak=0.0
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){
                Microphone.read(c){rec->
                    val frame=ShortArray(800)
                    repeat(120){
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        val n=rec.read(frame,0,frame.size)
                        check(n>0)
                        val rms=level(frame,n)
                        peak=maxOf(peak,rms)
                        value=(kotlin.math.sqrt(rms/3500.0)).toFloat().coerceIn(0f,1f)
                        InputProfile.route=InputProfile.describe(rec.routedDevice)
                    }
                }
            }
            status=when{
                peak<80 -> "Очень тихо. Проверь выбранный вход."
                peak<240 -> "Слабый сигнал. Попробуй настройку «Тихо»."
                else -> "Сигнал есть · "+InputProfile.route
            }
        }catch(e:kotlinx.coroutines.CancellationException){throw e}
        catch(e:Exception){status="Ошибка микрофона. Проверь разрешения."}
        finally{Microphone.release(token);active=false;value=0f}
    }
    if(active)LinearProgressIndicator(progress={value})
    if(status.isNotEmpty())Text(status,color=Dim)
    TextButton({
        if(active){active=false;status=""}
        else permission.launch(android.Manifest.permission.RECORD_AUDIO)
    }){Text(if(active)"Остановить тест" else "Проверить микрофон · 6 с")}
}
