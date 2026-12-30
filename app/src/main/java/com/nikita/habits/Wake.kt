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
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.File
import java.util.zip.ZipInputStream
import kotlinx.coroutines.*
import com.nikita.habits.jarvis.*

private fun modelDir(c:Context)=File(c.noBackupFilesDir,"ru022")
private suspend fun installModel(c:Context)=withContext(Dispatchers.IO){
    val tmp=File(c.cacheDir,"ru022.zip")
    val dest=modelDir(c)
    val part=File(c.noBackupFilesDir,"vosk-stage")
    try{
        val conn=java.net.URL("https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip").openConnection()
        conn.connectTimeout=20000
        conn.readTimeout=45000
        val digest=java.security.MessageDigest.getInstance("SHA-256")
        java.security.DigestInputStream(conn.getInputStream(),digest).use{input->
            tmp.outputStream().use{output->
                val buf=ByteArray(65536)
                var total=0
                while(true){
                    ensureActive()
                    val n=input.read(buf)
                    if(n<0)break
                    total+=n
                    require(total<=46_236_750)
                    output.write(buf,0,n)
                }
            }
        }
        require(digest.digest().joinToString(""){"%02x".format(it)}=="961d5ff98a17f4aa6de69864d0aa71fa5bac682301d2b5d17a3f24c5c99a46d4")
        part.deleteRecursively()
        ZipInputStream(tmp.inputStream().buffered()).use{z->
            while(true){
                ensureActive()
                val entry=z.nextEntry?:break
                if(entry.isDirectory)continue
                val out=File(part,entry.name.substringAfter('/'))
                require(out.canonicalPath.startsWith(part.canonicalPath+"/"))
                out.parentFile!!.mkdirs()
                out.outputStream().use{z.copyTo(it)}
            }
        }
        require(part.renameTo(dest))
    }finally{tmp.delete();part.deleteRecursively()}
}
@Composable fun WakeControls(){
    val c=LocalContext.current
    val scope=rememberCoroutineScope()
    var loading by remember{mutableStateOf(false)}
    var installed by remember{mutableStateOf(modelDir(c).isDirectory)}
    fun start(){
        if(c.getSharedPreferences("wake_policy",0).getBoolean("dialog",false) && !Models.voiceReady(c)){
            WakeService.status="Настрой Groq или Cloudflare или выключи сетевой диалог."
            return
        }
        runCatching{c.startForegroundService(Intent(c,WakeService::class.java))}.onFailure{WakeService.status="Система запретила запуск"}
    }
    val mic=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){if(it)start() else WakeService.status="Нет разрешения на микрофон"}
    val policy=remember{c.getSharedPreferences("wake_policy",0)}
    var online by remember{mutableStateOf(policy.getBoolean("dialog",false))}
    var follow by remember{mutableStateOf(policy.getBoolean("follow",true))}
    var cues by remember{mutableStateOf(policy.getBoolean("signals",true))}
    var privateRead by remember{mutableStateOf(policy.getBoolean("privateRead",false))}
    Text(WakeService.status,color=Look.ink,fontSize=18.sp)
    Text("Vosk определяет имя на телефоне. Скажи «Джарвис», дождись сигнала и задай вопрос. Микрофон работает до остановки через уведомление или здесь.",color=Dim)
    if(!WakeService.running){
        SwitchRow("Диалог после имени","После активации запись фразы уходит в выбранный сервис Whisper, текст и контекст — выбранной модели. Возможны ошибочные активации.",online){
            online=it;policy.edit().putBoolean("dialog",it).apply()
        }
        if(online){
            SwitchRow("Продолжать 10 секунд","После ответа можно задать следующий вопрос без имени. Скажи «хватит», чтобы вернуться к ожиданию.",follow){
                follow=it;policy.edit().putBoolean("follow",it).apply()
            }
        }
        SwitchRow("Расписание при блокировке","При подключённых наушниках разрешить чтение ближайших дел вслух. Изменения требуют разблокировки.",privateRead){
            privateRead=it;policy.edit().putBoolean("privateRead",it).apply()
        }
    } else Text(if(online)"Диалог с Jarvis · Whisper" else "Локальные команды · Vosk",color=Dim)
    if(!online)Text("Локально работают время, заряд, музыка, громкость, «что сейчас» и «что дальше».",color=Dim)
    SwitchRow("Звуковые сигналы","Начало и конец ожидания команды.",cues){
        cues=it;policy.edit().putBoolean("signals",it).apply()
    }
    if(WakeService.lastAnswer.isNotBlank())Text("Последний ответ · "+WakeService.lastAnswer,color=Dim)
    var feedback by remember{mutableStateOf(prefs(c).getString("wakeReply","yes")=="yes")}
    SwitchRow("Отвечать вслух","Использует системный голос. Учитывает тихий режим и общую озвучку.",feedback){
        feedback=it;prefs(c).edit().putString("wakeReply",if(it)"yes" else "no").apply()
    }
    if(!AiSettings(c).ttsEnabled || Modes.effective(c)==Mode.QUIET)Text("Сейчас голос отключён. Проверь режим и настройки озвучки.")
    if(!installed)Button({
        loading=true
        scope.launch{
            runCatching{installModel(c.applicationContext)}.onSuccess{installed=true;WakeService.status="Модель готова"}
                .onFailure{WakeService.status="Загрузка прервана. Проверь сеть и свободное место."}
            loading=false
        }
    },enabled=!loading){Text(if(loading)"Загрузка… Оставь экран открытым" else "Загрузить Vosk RU · 46 МБ")}
    else if(WakeService.running) Button({c.stopService(Intent(c,WakeService::class.java))}){Text("Остановить микрофон")}
    else Button({
        if(c.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)start()
        else mic.launch(Manifest.permission.RECORD_AUDIO)
    }){Text("Включить фоновый микрофон")}
}
class WakeService:Service(){
    companion object{
        var lastAnswer by mutableStateOf("")
        var running by mutableStateOf(false)
        var status by mutableStateOf("Отключено")
    }
    private val job=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val policy by lazy { getSharedPreferences("wake_policy",0) }
    private var online=false
    private lateinit var notice:Notification.Builder
    private var answering=false
    private var tone:android.media.ToneGenerator?=null
    private val standby="Ожидаю «Джарвис»"

    override fun onBind(i:Intent?)=null

    private fun show(value:String){
        if(!running || value==status)return
        status=value
        runCatching{getSystemService(NotificationManager::class.java).notify(805,notice.setContentText(value).build())}
    }

    private fun signal(done:Boolean=false){
        if(!policy.getBoolean("signals",true)||Modes.effective(this)==Mode.QUIET)return
        runCatching{
            if(tone==null)tone=android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC,30)
            tone?.startTone(if(done)android.media.ToneGenerator.TONE_PROP_BEEP2 else android.media.ToneGenerator.TONE_PROP_BEEP,90)
        }
    }

    override fun onStartCommand(i:Intent?,flags:Int,id:Int):Int{
        if(i?.action=="stop"){stopSelf();return START_NOT_STICKY}
        if(running)return START_NOT_STICKY
        online=policy.getBoolean("dialog",false)
        val stop=PendingIntent.getService(this,83,Intent(this,WakeService::class.java).setAction("stop"),PendingIntent.FLAG_IMMUTABLE)
        val open=PendingIntent.getActivity(this,84,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("wake","Голосовая активация",NotificationManager.IMPORTANCE_LOW))
        notice=Notification.Builder(this,"wake").setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(if(online)"Jarvis · голосовой диалог" else "Jarvis · локальные команды")
            .setContentIntent(open).setContentText("Запуск микрофона…").setOnlyAlertOnce(true).setOngoing(true)
            .addAction(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this,R.drawable.ic_stop),"Остановить",stop).build())
        try{startForeground(805,notice.build())}catch(e:Exception){status="Недоступно";stopSelf();return START_NOT_STICKY}
        running=true
        status="Запуск…"
        lastAnswer=""
        job.launch(Dispatchers.IO){
            try{
                org.vosk.Model(modelDir(this@WakeService).absolutePath).use{model->
                    org.vosk.Recognizer(model,16000f,localGrammar()).use{rec->runLoop(rec)}
                }
            }catch(e:CancellationException){throw e}
            catch(e:Throwable){
                Journal.record(this@WakeService,"Vosk",e)
                status="Ошибка микрофона или модели · "+e.javaClass.simpleName
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private val grammar="""["джарвис","джервис","громче","тише","пауза","включи музыку","следующий трек","предыдущий трек","заряд телефона","что дальше","что сейчас","который час","сколько времени","хватит","[unk]"]"""
    private fun localGrammar():String{
        if(online || Engine.level(this)==0)return grammar
        val commands=org.json.JSONArray(grammar)
        Rules.enabled(this).filter{it.trigger==Trigger.VOICE}.forEach{
            val phrase=norm(it.arg)
            if(phrase.length<=64 && phrase.matches(Regex("[а-я ]+")))commands.put(phrase)
        }
        return commands.toString()
    }
    private data class Input(val text:String="",val audio:ByteArray?=null,val restricted:Boolean=false,val waitMs:Int=0,val at:Long=voiceNow())

    private suspend fun runLoop(rec:org.vosk.Recognizer){
        var follow=false
        var failures=0
        while(currentCoroutineContext().isActive){
            if(!Microphone.enterBackground()){
                follow=false
                show("Пауза · микрофон занят приложением")
                delay(160)
                continue
            }
            val input=try{
                rec.reset()
                Microphone.read(this){capture(it,rec,follow)}
            }catch(e:IllegalStateException){
                if(++failures>3)throw e
                show("Повторное подключение микрофона")
                delay(350)
                null
            }finally{Microphone.leaveBackground()}
            follow=false
            if(input==null)continue
            failures=0
            if(input.audio==null && input.text.isEmpty()){
                signal(true)
                delay(240)
                continue
            }
            try{
                val trace=Timing(if(online)"После имени" else "Vosk",input.waitMs,input.at)
                val text=if(input.audio==null)input.text else {
                    show("Распознаю · Whisper")
                    val file=speechFile(this,input.audio)
                    trace.startRecognition()
                    try{Whisper.transcribe(this,file,dialog=true).getOrThrow()}finally{file.delete();trace.recognized()}
                }
                currentCoroutineContext().ensureActive()
                if(Microphone.manual)continue
                val normalized=JarvisCommands.normalize(text)
                if(!usableTranscript(normalized) || normalized=="джарвис"){
                    signal(true)
                    continue
                }
                if(JarvisCommands.parse(normalized)==JarvisCommand.STOP_DIALOGUE){
                    Speaker.stop()
                    signal(true)
                    delay(240)
                    continue
                }
                show("Jarvis обрабатывает запрос")
                val restricted=input.restricted || locked()
                val output=VoiceOutput(this,trace){
                    !Microphone.manual && !locked() && running && prefs(this).getString("wakeReply","yes")=="yes"
                }
                val answer=withContext(Dispatchers.Main.immediate){
                    if(restricted || locked())lockedAnswer(normalized)
                    else if(!online)SceneVoice.command(this@WakeService,normalized,true)?:quickAnswer(normalized)
                    else Conversation.get(this@WakeService).wake(text,output)
                }
                if(Microphone.manual)continue
                val safe=if(!restricted && locked())"Разблокируй телефон для просмотра ответа." else answer
                val personal=DeviceSkills.privateInput(normalized) || normalized.startsWith("прочитай сообщения")
                lastAnswer=if(!restricted && !personal)safe else ""
                if(JarvisCommands.parse(normalized)!=JarvisCommand.STOP_SPEAKING)
                    respond(safe,restricted && normalized in schedulePhrases,output.delivered || (online && personal),trace)
                trace.complete()
                follow=WakeWindow.afterReply(online,policy.getBoolean("follow",true),Microphone.manual)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                Journal.record(this,"Голосовая команда",e)
                lastAnswer=(e as? AiException)?.userMessage?:"Не удалось выполнить команду."
                if(!Microphone.manual)respond(lastAnswer,false)
            }
        }
    }

    private val schedulePhrases=setOf("что сейчас","что дальше","план на сегодня","сводка дня")
    private fun canRead()=policy.getBoolean("privateRead",false) && Speaker.headphonesConnected(this)
    private fun lockedAnswer(t:String):String{
        val command=JarvisCommands.parse(t)
        if(Engine.level(this)==0 && command!=JarvisCommand.BATTERY_LEVEL && command!=JarvisCommand.UNKNOWN)
            return "Управление телефоном отключено."
        if(t in schedulePhrases && canRead())return quickAnswer(t)
        if(t in listOf("который час","сколько времени") || command in setOf(
            JarvisCommand.VOLUME_DOWN,JarvisCommand.VOLUME_UP,JarvisCommand.MUSIC_NEXT,
            JarvisCommand.MUSIC_PAUSE,JarvisCommand.MUSIC_PLAY,JarvisCommand.MUSIC_PREVIOUS,
            JarvisCommand.BATTERY_LEVEL))return quickAnswer(t)
        return "Разблокируй телефон и повтори команду."
    }

    private fun quickAnswer(t:String)=localCommand(this,ItemRepository.get(this),t)?.text?:"Повтори команду."

    private suspend fun respond(answer:String,privateRead:Boolean,started:Boolean=false,trace:Timing?=null){
        if(prefs(this).getString("wakeReply","yes")!="yes" || !AiSettings(this).ttsEnabled ||
            Modes.effective(this)==Mode.QUIET || (privateRead && !canRead()))return
        show("Отвечаю…")
        answering=true
        try{
            if(!started)withContext(Dispatchers.Main.immediate){
                if(trace==null)Speaker.speak(this@WakeService,answer)
                else{
                    trace.requested()
                    Speaker.phrase(this@WakeService,answer,true,trace)
                }
            }
            while(Speaker.isSpeaking() && !Microphone.manual){
                if(privateRead && !canRead()){Speaker.stop();break}
                if(!privateRead && online && policy.getBoolean("follow",true) && option("voiceInterrupt",false) && Speaker.headphonesConnected(this))break
                delay(80)
            }
            if(!Speaker.isSpeaking())delay(if(Speaker.headphonesConnected(this))100L else 280L)
        }finally{answering=false}
    }

    /** Standby feeds Vosk only. A network clip starts after the activation cue. */
    private suspend fun capture(mic:AudioRecord,rec:org.vosk.Recognizer,follow:Boolean):Input?{
        val frame=ShortArray(512)
        val interrupt=option("voiceInterrupt",false)
        val gate=if(online)NeuralGate.from(this) else null
        try {
        val window=WakeWindow(follow)
        var restricted=locked()
        var muteUntil=0L
        var reads=0
        var speaking=Speaker.isSpeaking()
        fun arm(now:Long,seconds:Int){
            window.arm(now,seconds)
            restricted=locked()
            gate?.reset()
            rec.reset()
            show("Слушаю · $seconds с")
            if(prefs(this).getString("wakeReply","yes")=="yes")job.launch{Speaker.warm(this@WakeService)}
            signal()
            muteUntil=now+120
        }
        if(follow && !speaking)arm(android.os.SystemClock.elapsedRealtime(),10)
        else show(if(follow)"Отвечаю · можно перебить" else standby)
        var headset=false
        while(currentCoroutineContext().isActive && !Microphone.manual){
            val n=mic.read(frame,0,frame.size)
            check(n>0)
            if(reads++%12==0){
                gate?.route(mic.routedDevice)
                InputProfile.route=InputProfile.describe(mic.routedDevice)
                headset=Speaker.headphonesConnected(this)
            }
            val now=android.os.SystemClock.elapsedRealtime()
            if(now<muteUntil)continue
            val talking=Speaker.isSpeaking()
            gate?.barge=talking
            if(talking){
                speaking=true
                if(!window.waiting || !headset || !interrupt)continue
            }else if(speaking){
                speaking=false
                if(gate?.capturing!=true){
                    if(window.waiting)arm(now,10) else {rec.reset();muteUntil=now+350}
                    continue
                }
            }
            if(window.expired(now,gate?.capturing==true))return Input()
            if(online && window.waiting && gate!=null){
                val started=gate.capturing
                val audio=gate.feed(frame,n)
                if(!started && gate.capturing){
                    Speaker.stop()
                    show("Слышу команду")
                }
                if(started && !gate.capturing && audio==null)show("Слушаю…")
                if(audio!=null)return Input(audio=audio,restricted=restricted || locked(),waitMs=gate.lastWait)
                continue
            }
            val final=rec.acceptWaveForm(frame,n)
            if(!final && (!online || reads%5!=0))continue
            val result=if(final)rec.result else rec.partialResult
            val raw=org.json.JSONObject(result).optString(if(final)"text" else "partial").trim()
                .replaceFirst("джервис","джарвис")
            if(raw.isBlank())continue
            if(online){
                if(window.trigger(raw))arm(now,8)
            }else if(raw=="джарвис")arm(now,8)
            else if(window.acceptsLocal(raw))
                return Input(raw,restricted=locked())
        }
        return null
        }finally{gate?.close()}
    }

    override fun onDestroy(){
        job.cancel()
        running=false
        if(answering || online)Speaker.stop()
        tone?.release()
        tone=null
        if(!status.startsWith("Ошибка"))status="Отключено"
        super.onDestroy()
    }
}
