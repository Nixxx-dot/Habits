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
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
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
    private val file = File(ctx.cacheDir, "voice.m4a")
    private var startedAt = 0L

    fun start(): Boolean {
        stop()
        return try {
            file.delete()
            @Suppress("DEPRECATION")
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(16000)
            r.setAudioEncodingBitRate(64000)
            r.setOutputFile(file.absolutePath)
            r.setMaxDuration(120_000)
            r.prepare()
            r.start()
            rec = r
            startedAt = System.currentTimeMillis()
            true
        } catch (e: Exception) {
            rec?.release()
            rec = null
            false
        }
    }

    /** Останавливает запись. Возвращает файл или null, если запись слишком короткая или не удалась. */
    fun stop(): File? {
        val r = rec ?: return null
        rec = null
        val ok = try { r.stop(); true } catch (e: Exception) { false }
        r.release()
        return if (ok && System.currentTimeMillis() - startedAt > 700 && file.length() > 2000) file else null
    }
}

/** Распознавание речи: Whisper на Groq, тот же ключ, что и у ассистента. */
object Whisper {
    suspend fun transcribe(ctx: Context, file: File): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val key = AiSettings(ctx).groqKey()
            if (key.isBlank()) throw AiException("Для голосового ввода нужен ключ Groq: Настройки, раздел «ассистент».")
            val boundary = "----habits" + System.currentTimeMillis()
            val c = URL("https://api.groq.com/openai/v1/audio/transcriptions").openConnection() as HttpURLConnection
            try {
                c.requestMethod = "POST"
                c.connectTimeout = 15_000
                c.readTimeout = 60_000
                c.doOutput = true
                c.setRequestProperty("Authorization", "Bearer $key")
                c.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                c.outputStream.use { out ->
                    fun field(name: String, value: String) {
                        out.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray())
                    }
                    field("model", "whisper-large-v3-turbo")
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
                        }
                    )
                }
                JSONObject(body).optString("text", "").trim()
            } finally {
                c.disconnect()
            }
        }.recoverCatching { e ->
            if (e is IOException) throw AiException("Нет связи с сервером.") else throw e
        }
    }
}

/** Приоритет фразы в очереди озвучки. */
enum class SpeechPriority { REPLY, IMPORTANT, NORMAL }

private class Utterance(val text: String, val priority: SpeechPriority, val expiresAt: Long)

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
    @Volatile private var current: Utterance? = null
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

    /** Ответ на реплику хозяина: идёт сразу и перебивает остальное. */
    fun speak(ctx: Context, text: String) = say(ctx, text, SpeechPriority.REPLY, proactive = false)

    /**
     * Фраза в очередь. proactive = true для сообщений, которые Jarvis говорит сам:
     * они проходят только в фоновом режиме и (по настройке) только в наушниках.
     */
    fun say(ctx: Context, text: String, priority: SpeechPriority = SpeechPriority.NORMAL, proactive: Boolean = true, ttlMs: Long = 5 * 60_000L) {
        val a = ctx.applicationContext
        app = a
        val s = AiSettings(a)
        if (!s.ttsEnabled) return
        if (proactive) {
            if (!Modes.canSpeakProactively(a)) return
            if (s.headphonesOnly && !headphonesConnected(a)) return
        }
        val clean = clean(text)
        if (clean.isBlank()) return
        val u = Utterance(clean, priority, System.currentTimeMillis() + ttlMs)
        main.post { enqueue(a, u) }
    }

    /** Замолкает сразу и очищает очередь. */
    fun stop() {
        main.post {
            queue.clear()
            currentId = null
            current = null
            tts?.stop()
            finishAll()
        }
    }

    fun isSpeaking(): Boolean = current != null || tts?.isSpeaking == true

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
        if (u.priority == SpeechPriority.REPLY) {
            queue.clear()
            currentId = null
            current = null
            tts?.stop()
        }
        if (queue.any { it.text == u.text }) return
        val idx = queue.indexOfFirst { it.priority.ordinal > u.priority.ordinal }
        if (idx < 0) queue.addLast(u) else queue.add(idx, u)
        while (queue.size > 8) queue.removeLast()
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
        val now = System.currentTimeMillis()
        var next = queue.removeFirstOrNull()
        while (next != null && next.expiresAt < now) next = queue.removeFirstOrNull()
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
        t.speak(next.text, TextToSpeech.QUEUE_FLUSH, params, id)
    }

    private fun finished(id: String?) {
        if (id != currentId) return
        current = null
        currentId = null
        pump()
    }

    private fun finishAll() {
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
        override fun onStart(utteranceId: String?) {}
        override fun onDone(utteranceId: String?) { main.post { finished(utteranceId) } }
        @Suppress("OVERRIDE_DEPRECATION")
        override fun onError(utteranceId: String?) { main.post { finished(utteranceId) } }
        override fun onStop(utteranceId: String?, interrupted: Boolean) { main.post { finished(utteranceId) } }
    }

    private fun create(a: Context, pkg: String?) {
        tts = TextToSpeech(a, TextToSpeech.OnInitListener { status -> main.post { onInit(a, status) } }, pkg)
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
                toast(a, "Озвучка недоступна")
            }
            return
        }
        val r = t.setLanguage(Locale("ru"))
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            queue.clear()
            toast(a, "У этого движка нет русского голоса")
            return
        }
        t.setAudioAttributes(attrs)
        t.setOnUtteranceProgressListener(listener)
        ready = true
        pump()
    }

    private fun shutdown() {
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

/**
 * Режим live: микрофон слушает непрерывно, речь выделяется по громкости.
 * Когда начинаешь говорить, onSpeechStart сразу останавливает озвучку (перебивание).
 * Законченная фраза уходит в onUtterance как WAV-файл.
 * Для подавления эха от динамика используется источник VOICE_COMMUNICATION и системное эхоподавление, во время озвучки порог выше.
 */
class LiveListener(
    private val ctx: Context,
    private val scope: CoroutineScope,
    private val onSpeechStart: () -> Unit,
    private val onHearing: (Boolean) -> Unit,
    private val onUtterance: (File) -> Unit
) {
    private var job: Job? = null
    private val main = Handler(Looper.getMainLooper())

    fun start(): Boolean {
        if (job?.isActive == true) return true
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return false
        job = scope.launch(kotlinx.coroutines.Dispatchers.IO) { loop(this) }
        return true
    }

    fun stop() {
        job?.cancel()
        job = null
        main.post { onHearing(false) }
    }

    @SuppressLint("MissingPermission")
    private fun loop(cs: CoroutineScope) {
        val rate = 16000
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) return
        val rec = AudioRecord(
            android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, rate * 2)
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return }
        val aec = runCatching {
            if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(rec.audioSessionId)?.also { it.setEnabled(true) } else null
        }.getOrNull()
        val ns = runCatching {
            if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(rec.audioSessionId)?.also { it.setEnabled(true) } else null
        }.getOrNull()

        try {
            rec.startRecording()
            val frame = ShortArray(rate / 50)                 // кадр 20 мс
            val pre = ArrayDeque<ShortArray>()               // предзапись 200 мс, чтобы не обрезать начало фразы
            val pcm = ByteArrayOutputStream()
            var noise = 300.0
            var loud = 0
            var quiet = 0
            var frames = 0
            var capturing = false

            while (cs.isActive) {
                val n = rec.read(frame, 0, frame.size)
                if (n <= 0) continue
                var sum = 0.0
                for (i in 0 until n) sum += frame[i].toDouble() * frame[i]
                val rms = sqrt(sum / n)
                val speaking = Speaker.isSpeaking()
                val thr = if (speaking) maxOf(noise * 5, 1800.0) else maxOf(noise * 3, 600.0)

                if (!capturing) {
                    if (rms < thr) noise = noise * 0.98 + rms * 0.02
                    pre.addLast(frame.copyOf(n))
                    if (pre.size > 10) pre.removeFirst()
                    if (rms > thr) loud++ else loud = 0
                    val need = if (speaking) 15 else 6        // 300 мс при озвучке, 120 мс в тишине
                    if (loud >= need) {
                        capturing = true
                        quiet = 0
                        frames = 0
                        pcm.reset()
                        pre.forEach { writeShorts(pcm, it) }
                        pre.clear()
                        main.post { onHearing(true); onSpeechStart() }
                    }
                } else {
                    writeShorts(pcm, frame.copyOf(n))
                    frames++
                    if (rms > thr * 0.6) quiet = 0 else quiet++
                    if (quiet >= 45 || frames > 1500) {       // 0,9 с тишины или 30 с речи
                        capturing = false
                        loud = 0
                        main.post { onHearing(false) }
                        if ((frames - quiet) * 20 >= 400) {
                            val f = File(ctx.cacheDir, "live_${System.currentTimeMillis()}.wav")
                            writeWav(f, pcm.toByteArray(), rate)
                            onUtterance(f)
                        }
                        pcm.reset()
                    }
                }
            }
        } finally {
            runCatching { rec.stop() }
            rec.release()
            aec?.release()
            ns?.release()
        }
    }

    private fun writeShorts(out: ByteArrayOutputStream, s: ShortArray) {
        val b = ByteArray(s.size * 2)
        for (i in s.indices) {
            b[2 * i] = (s[i].toInt() and 0xFF).toByte()
            b[2 * i + 1] = ((s[i].toInt() shr 8) and 0xFF).toByte()
        }
        out.write(b)
    }

    private fun writeWav(file: File, pcm: ByteArray, rate: Int) {
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()); h.putInt(36 + pcm.size); h.put("WAVE".toByteArray())
        h.put("fmt ".toByteArray()); h.putInt(16); h.putShort(1); h.putShort(1)
        h.putInt(rate); h.putInt(rate * 2); h.putShort(2); h.putShort(16)
        h.put("data".toByteArray()); h.putInt(pcm.size)
        file.outputStream().use { it.write(h.array()); it.write(pcm) }
    }
}
