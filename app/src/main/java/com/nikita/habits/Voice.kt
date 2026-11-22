package com.nikita.habits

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

/**
 * Озвучка через системный Android TTS. Подходит любой установленный движок:
 * Silero (RuVoice), Piper, встроенный. Какой использовать, выбирается в настройках.
 */
object Speaker {
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var wanted: String? = null      // выбранный движок, null: системный по умолчанию
    private var fellBack = false
    private var queued: String? = null

    fun speak(ctx: Context, text: String) {
        val s = AiSettings(ctx)
        if (!s.ttsEnabled) return
        val clean = clean(text)
        if (clean.isBlank()) return
        val want = s.ttsEngine.ifBlank { null }
        if (tts == null || want != wanted) {
            shutdown()
            wanted = want
            fellBack = false
            queued = clean
            create(ctx.applicationContext, want)
        } else if (ready) {
            say(clean)
        } else {
            queued = clean
        }
    }

    fun stop() { tts?.stop() }

    fun isSpeaking(): Boolean = tts?.isSpeaking == true

    private fun create(app: Context, pkg: String?) {
        tts = TextToSpeech(app, TextToSpeech.OnInitListener { status -> main.post { onInit(app, status) } }, pkg)
    }

    private fun onInit(app: Context, status: Int) {
        val t = tts ?: return
        if (status != TextToSpeech.SUCCESS) {
            if (wanted != null && !fellBack) {
                // выбранный движок не запустился, пробуем системный
                fellBack = true
                val q = queued
                t.shutdown()
                tts = null
                create(app, null)
                queued = q
                toast(app, "Выбранный голос не запустился, использую системный")
            } else {
                toast(app, "Озвучка недоступна")
            }
            return
        }
        val r = t.setLanguage(Locale("ru"))
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            toast(app, "У этого движка нет русского голоса")
            return
        }
        ready = true
        queued?.let { say(it) }
        queued = null
    }

    private fun say(text: String) {
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "habits")
    }

    private fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        ready = false
    }

    private fun toast(app: Context, s: String) {
        Toast.makeText(app, s, Toast.LENGTH_LONG).show()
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
