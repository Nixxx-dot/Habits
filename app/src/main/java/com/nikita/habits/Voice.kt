package com.nikita.habits

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.IBinder
import android.speech.tts.UtteranceProgressListener
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/** Запись голоса с микрофона во временный файл. */
class VoiceRecorder(private val ctx: Context) {
    private var rec: MediaRecorder? = null
    private var file = File(ctx.cacheDir, "voice.m4a")
    private var startedAt = 0L

    suspend fun start(): Boolean {
        stop()?.delete()
        if(!Microphone.claim(this))return false
        return try {
            file=File.createTempFile("utterance-",".m4a",ctx.cacheDir)
            @Suppress("DEPRECATION")
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else MediaRecorder()
            rec=r
            r.setAudioSource(InputProfile.source(ctx))
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(16000)
            r.setAudioEncodingBitRate(64000)
            r.setOutputFile(file.absolutePath)
            r.setMaxDuration(120_000)
            r.prepare()
            InputProfile.preferred(ctx)?.let{runCatching{r.setPreferredDevice(it)}}
            r.start()
            InputProfile.route=InputProfile.describe(r.routedDevice)
            rec = r
            startedAt = System.currentTimeMillis()
            true
        } catch (e: Exception) {
            runCatching{rec?.release()}
            file.delete()
            Microphone.release(this)
            rec = null
            false
        }
    }

    /** Останавливает запись. Возвращает файл или null, если запись слишком короткая или не удалась. */
    fun stop(): File? {
        val r = rec ?: return null
        rec = null
        val ok = try { r.stop(); true } catch (e: Exception) { false }
        runCatching { r.release() }
        Microphone.release(this)
        if(ok && System.currentTimeMillis()-startedAt>300 && file.length()>1000)return file
        file.delete()
        return null
    }
}

/** Распознавание по выбранному голосовому маршруту. */
object Whisper {
    suspend fun transcribe(ctx: Context, file: File,dialog:Boolean=false): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            Models.recognize(ctx,file,dialog){
            val key = AiSettings(ctx).groqKey()
            if (key.isBlank()) throw AiException("Добавь ключ Groq в «Настройки → Модель и характер».")
            val boundary = "----habits" + System.currentTimeMillis()
            val c = URL("https://api.groq.com/openai/v1/audio/transcriptions").openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects=false
                c.requestMethod = "POST"
                c.connectTimeout = 6000
                c.readTimeout = if(dialog)16000 else 40000
                c.doOutput = true
                c.setRequestProperty("Authorization", "Bearer $key")
                c.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                c.outputStream.use { out ->
                    fun field(name: String, value: String) {
                        out.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray())
                    }
                    field("model", if(prefs(ctx).getString("whisper","")=="accurate" && !(dialog && ctx.option("fastLive",false)))"whisper-large-v3" else "whisper-large-v3-turbo")
                    field("language", "ru")
                    field("response_format", "json")
                    field("temperature", "0")
                    out.write(
                        ("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"${file.name}\"\r\n" +
                            "Content-Type: ${if (file.name.endsWith(".wav")) "audio/wav" else "audio/mp4"}\r\n\r\n").toByteArray()
                    )
                    file.inputStream().use { it.copyTo(out) }
                    out.write("\r\n--$boundary--\r\n".toByteArray())
                }
                val code = c.responseCode
                val body = (if (code in 200..299) c.inputStream else c.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                if (code !in 200..299) {
                    throw AiException(
                        when (code) {
                            401, 403 -> "Ключ Groq не подошёл."
                            429 -> "Лимит запросов, подожди минуту."
                            else -> "Ошибка распознавания: $code"
                        },code==429 || code>=500
                    )
                }
                JSONObject(body).optString("text", "").trim()
            } finally {
                c.disconnect()
            }
            }
        }.recoverCatching { e ->
            if (e is IOException) throw AiException("Нет связи с сервером.") else throw e
        }
    }
}

/** Приоритет фразы в очереди озвучки. */
enum class SpeechPriority { REPLY, IMPORTANT, NORMAL }

private class Utterance(var text: String, val priority: SpeechPriority, val expiresAt: Long,
                        val timing:Timing?=null,val continuation:Boolean=false,val privateAudio:Boolean=false,val headsetOnly:Boolean=false)

/**
 * Озвучка через системный Android TTS (Silero/RuVoice, Piper, встроенный).
 * Слой берёт на себя очередь по приоритетам, аудиофокус (музыка приглушается или ставится на паузу),
 * громкость и скорость, правило «сообщения сами, только в наушниках» и работу из фона через короткую службу.
 */
object Speaker {
    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var tts: TextToSpeech? = null
    private var ready = false
    private var wanted: String? = null      // выбранный движок, null: системный по умолчанию
    private var fellBack = false
    private val queue = ArrayDeque<Utterance>()
    private val audible=androidx.compose.runtime.mutableStateOf(false)
    val voicing get()=audible.value
    @Volatile private var current: Utterance? = null
        set(value){field=value;audible.value=value!=null}
    private var currentId: String? = null
    private var counter = 0
    private var focus: AudioFocusRequest? = null
    private var serviceUp = false

    /** Выставляется из MainActivity: пока приложение на экране, фоновая служба не нужна. */
    @Volatile var appVisible = false

    private val attrs: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    @Volatile var generation=0L
        private set

    /** Warm-up alone must not mute the microphone. */
    fun warm(ctx:Context){
        if(!AiSettings(ctx).ttsEnabled || Modes.effective(ctx)==Mode.QUIET)return
        val a=ctx.applicationContext
        app=a
        if(tts==null)ensureEngine(a)
    }

    internal fun phrase(ctx:Context,text:String,first:Boolean,trace:Timing){
        val a=ctx.applicationContext
        app=a
        val s=clean(text)
        if(s.isNotBlank())enqueue(a,Utterance(s,SpeechPriority.REPLY,System.currentTimeMillis()+180000L,trace,!first))
    }

    /** Ответ на реплику хозяина: идёт сразу и перебивает остальное. */
    fun speak(ctx: Context, text: String) = say(ctx, text, SpeechPriority.REPLY, proactive = false)

    /**
     * Фраза в очередь. proactive = true для сообщений, которые Jarvis говорит сам:
     * они проходят только в фоновом режиме и (по настройке) только в наушниках.
     */
    fun say(ctx: Context, text: String, priority: SpeechPriority = SpeechPriority.NORMAL, proactive: Boolean = true, ttlMs: Long = 5 * 60_000L, privateAudio:Boolean=false,headsetOnly:Boolean=false) {
        val a = ctx.applicationContext
        app = a
        val s = AiSettings(a)
        if (!s.ttsEnabled) return
        if (proactive) {
            if (!Modules.enabled(a,Screen.Smart) || !Modes.canSpeakProactively(a)) return
            if (s.headphonesOnly && !headphonesConnected(a)) return
        }
        val clean = clean(text)
        if (clean.isBlank()) return
        val u = Utterance(clean, priority, System.currentTimeMillis() + ttlMs,privateAudio=privateAudio,headsetOnly=headsetOnly)
        if(Looper.myLooper()==Looper.getMainLooper())enqueue(a,u) else main.post{enqueue(a,u)}
    }

    /** Замолкает сразу и очищает очередь. */
    fun stop() {
        fun stopOnMain(){
            generation++
            queue.clear()
            preparing=false
            currentId = null
            current = null
            tts?.stop()
            finishAll()
        }
        if(Looper.myLooper()==Looper.getMainLooper())stopOnMain() else main.post{stopOnMain()}
    }

    @Volatile private var preparing=false
    fun isSpeaking(): Boolean = current != null || preparing

    /** Подключены ли наушники: проводные, Bluetooth или USB. */
    fun headphonesConnected(ctx: Context): Boolean {
        val am = ctx.getSystemService(AudioManager::class.java)
        return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
            when (it.type) {
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_USB_HEADSET -> true
                else -> Build.VERSION.SDK_INT >= 31 && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            }
        }
    }

    // ---------- очередь ----------

    private fun enqueue(a: Context, u: Utterance) {
        if(u.continuation){
            val last=queue.lastOrNull{it.timing===u.timing}
            if(last!=null && last.text.length+u.text.length<1500){
                last.text=last.text+" "+u.text
                return
            }
        }
        if (u.priority == SpeechPriority.REPLY && !u.continuation) {
            if(u.timing==null)generation++
            queue.clear()
            preparing=false
            currentId = null
            current = null
            tts?.stop()
        }
        if (!u.continuation && queue.any { it.text == u.text }) return
        val idx = queue.indexOfFirst { it.priority.ordinal > u.priority.ordinal }
        if (idx < 0) queue.addLast(u) else queue.add(idx, u)
        while (queue.size > 8) queue.removeLast()
        preparing=true
        ensureEngine(a)
    }

    private fun ensureEngine(a: Context) {
        val want = AiSettings(a).ttsEngine.ifBlank { null }
        if (tts != null && want != wanted) shutdown()
        if (tts == null) {
            wanted = want
            fellBack = false
            create(a, want)
        } else if (ready) {
            pump()
        }
    }

    private fun pump() {
        val a = app ?: return
        val t = tts ?: return
        if (!ready || current != null) return
        preparing=false
        val now = System.currentTimeMillis()
        var next = queue.removeFirstOrNull()
        while (next != null && (next.expiresAt < now || (next.privateAudio && a.locked()) || (next.headsetOnly && !Alerts.canRead(a)) || (next.priority!=SpeechPriority.REPLY &&
            (!Modules.enabled(a,Screen.Smart) || !Modes.canSpeakProactively(a) ||
             (AiSettings(a).headphonesOnly && !headphonesConnected(a))))))next=queue.removeFirstOrNull()
        if (next == null) {
            finishAll()
            return
        }
        if (focus == null && !requestFocus(a) && next.priority != SpeechPriority.REPLY) {
            pump()      // фокус занят (звонок): пропускаем неважное и пробуем следующее
            return
        }
        if (!appVisible) startService(a)
        val s = AiSettings(a)
        t.setSpeechRate(s.ttsRate.coerceIn(0.5f, 2f))
        t.setPitch(GigaPrefs.pitch(a))
        current = next
        val id = "habits-${++counter}"
        currentId = id
        val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, s.ttsVolume.coerceIn(0.1f, 1f)) }
        val result=runCatching{t.speak(SpokenRussian.render(next.text),TextToSpeech.QUEUE_FLUSH,params,id)}.getOrDefault(TextToSpeech.ERROR)
        if(next.privateAudio){
            val headset=next.headsetOnly || s.headphonesOnly
            fun guard(){
                if(currentId!=id)return
                if(a.locked() || (headset && !headphonesConnected(a)) || (current?.headsetOnly==true && !Alerts.canRead(a))){
                    t.stop()
                    finished(id)
                }else main.postDelayed({guard()},120)
            }
            guard()
        }
        if(result==TextToSpeech.ERROR) finished(id)
        else main.postDelayed({
            if(currentId==id){
                t.stop()
                finished(id)
            }
        },(8000L+next.text.length*180L).coerceIn(12000L,120000L))
    }

    private fun finished(id: String?) {
        if (id != currentId) return
        val pause=if(queue.firstOrNull()?.continuation==true && current?.text?.lastOrNull() in listOf('.','!','?','…'))85L else 0L
        current = null
        currentId = null
        if(pause==0L)pump() else{
            val stamp=generation
            preparing=true
            main.postDelayed({if(stamp==generation && current==null)pump()},pause)
        }
    }

    private fun finishAll() {
        preparing=false
        abandonFocus()
        stopService()
    }

    // ---------- аудиофокус и служба ----------

    private fun requestFocus(a: Context): Boolean {
        val am = a.getSystemService(AudioManager::class.java)
        val gain = if (AiSettings(a).ttsDuck) AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
        else AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
        val req = AudioFocusRequest.Builder(gain)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener { change ->
                // звонок или другое важное аудио: замолкаем
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) stop()
            }
            .build()
        focus = req
        return am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonFocus() {
        val f = focus ?: return
        app?.getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(f)
        focus = null
    }

    private fun startService(a: Context) {
        if (serviceUp) return
        serviceUp = runCatching { a.startForegroundService(Intent(a, SpeakService::class.java)) }.isSuccess
    }

    private fun stopService() {
        val a = app ?: return
        if (!serviceUp) return
        runCatching { a.stopService(Intent(a, SpeakService::class.java)) }
        serviceUp = false
    }

    // ---------- движок ----------

    private val listener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            val at=voiceNow()
            main.post{if(utteranceId==currentId)current?.timing?.started(at)}
        }
        override fun onDone(utteranceId: String?) { main.post { finished(utteranceId) } }
        @Suppress("OVERRIDE_DEPRECATION")
        override fun onError(utteranceId: String?) { main.post { finished(utteranceId) } }
        override fun onStop(utteranceId: String?, interrupted: Boolean) { main.post { finished(utteranceId) } }
    }

    private fun create(a: Context, pkg: String?) {
        preparing=queue.isNotEmpty()
        val generation=++engineGeneration
        tts=TextToSpeech(a,TextToSpeech.OnInitListener{status->main.post{
            if(engineGeneration==generation)onInit(a,status)
        }},pkg)
        main.postDelayed({
            if(engineGeneration==generation && !ready){queue.clear();shutdown();finishAll()}
        },8000)
    }

    private fun onInit(a: Context, status: Int) {
        val t = tts ?: return
        if (status != TextToSpeech.SUCCESS) {
            if (wanted != null && !fellBack) {
                // выбранный движок не запустился, пробуем системный; очередь сохраняется
                fellBack = true
                t.shutdown()
                tts = null
                create(a, null)
                toast(a, "Выбранный голос не запустился, использую системный")
            } else {
                queue.clear()
                shutdown()
                toast(a, "Озвучка недоступна")
            }
            return
        }
        val r = t.setLanguage(Locale("ru"))
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            queue.clear()
            shutdown()
            toast(a, "У этого движка нет русского голоса")
            return
        }
        t.setAudioAttributes(attrs)
        t.setOnUtteranceProgressListener(listener)
        ready = true
        pump()
    }

    private var engineGeneration=0
    private fun shutdown() {
        engineGeneration++
        preparing=false
        tts?.stop()
        tts?.shutdown()
        tts = null
        ready = false
        current = null
        currentId = null
    }

    private fun toast(a: Context, s: String) {
        Toast.makeText(a, s, Toast.LENGTH_LONG).show()
    }

    private fun clean(t: String): String =
        t.replace(Regex("[*_#`]"), "").replace("«", "").replace("»", "").trim()

    /** Установленные на телефоне движки синтеза речи: (пакет, название). */
    suspend fun listEngines(ctx: Context): List<Pair<String, String>> = suspendCoroutine { cont ->
        var t: TextToSpeech? = null
        var done = false
        t = TextToSpeech(ctx.applicationContext, TextToSpeech.OnInitListener {
            main.post {
                if (!done) {
                    done = true
                    val list = t?.engines?.map { it.name to it.label.toString() } ?: emptyList()
                    t?.shutdown()
                    cont.resume(list)
                }
            }
        })
    }
}

/**
 * Короткая служба переднего плана: пока Jarvis говорит из фона, процесс не усыпляют.
 * Запускается и останавливается слоем Speaker. На всякий случай сама выключается через две минуты.
 */
class SpeakService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("speak", "Озвучка", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "speak")
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Говорю…")
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1002, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(1002, n)
        }
        Handler(Looper.getMainLooper()).postDelayed({ stopSelf() }, 120_000)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY
}

/** Capture never waits for a network request. */
internal class LiveListener(
    private val ctx: Context,
    private val scope: CoroutineScope,
    private val onSpeechStart: () -> Unit,
    private val onHearing: (Boolean) -> Unit,
    private val replyInProgress: () -> Boolean,
    private val onFailure: (String) -> Unit,
    private val onUtterance: (File,Timing) -> Unit
) {
    @Volatile private var job: Job? = null
    private val main=Handler(Looper.getMainLooper())

    fun start():Boolean {
        if(job?.isActive==true)return true
        if(ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)return false
        job=scope.launch(Dispatchers.IO){
            try{
                check(Microphone.claim(this@LiveListener))
                Microphone.read(ctx){rec->
                    val frame=ShortArray(512)
                    val interrupt=ctx.option("voiceInterrupt",false)
                    NeuralGate.from(ctx).use { gate->
                    var headphones=false
                    var count=0
                    var cooldown=0
                    while(isActive){
                        val n=rec.read(frame,0,frame.size)
                        check(n>0)
                        if(count++%12==0){
                            val before=gate.capturing
                            gate.route(rec.routedDevice)
                            if(before && !gate.capturing)main.post{if(job!=null)onHearing(false)}
                            InputProfile.route=InputProfile.describe(rec.routedDevice)
                            headphones=Speaker.headphonesConnected(ctx)
                        }
                        val speaking=Speaker.isSpeaking() || replyInProgress()
                        gate.barge=speaking
                        if(speaking && (!headphones || !interrupt))cooldown=if(headphones)4 else 9
                        if(cooldown>0){
                            cooldown--
                            if(gate.capturing)main.post{if(job!=null)onHearing(false)}
                            gate.reset()
                            InputProfile.signal="Ответ"
                            continue
                        }
                        val active=gate.capturing
                        val pcm=gate.feed(frame,n)
                        InputProfile.signal=gate.status
                        if(active!=gate.capturing){
                            val hearing=gate.capturing
                            main.post{if(job!=null){onHearing(hearing);if(hearing)onSpeechStart()}}
                        }
                        if(pcm!=null){
                            val timing=Timing("Live",gate.lastWait)
                            val file=speechFile(ctx,pcm)
                            if(isActive)onUtterance(file,timing) else file.delete()
                        }
                    }
                }
                }
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                Journal.record(ctx,"Live",e)
                val message=if(e.message=="Silero" || e is ai.onnxruntime.OrtException)
                    "Не удалось запустить Silero на этом устройстве. Для диктовки нажми микрофон."
                    else "Микрофон Live недоступен. Проверь вход в Jarvis."
                main.post{if(job!=null)onFailure(message)}
            }finally{Microphone.release(this@LiveListener)}
        }
        return true
    }
    fun stop(){
        job?.cancel()
        job=null
        onHearing(false)
    }
}
