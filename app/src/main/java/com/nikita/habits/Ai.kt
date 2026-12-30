package com.nikita.habits

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Ошибка, текст которой можно показать пользователю. */
class AiException(val userMessage: String,val retryable:Boolean=false) : Exception(userMessage)

data class ToolCall(val id: String, val name: String, val args: String,val extra:JSONObject?=null)
data class AiResult(val text: String?, val toolCalls: List<ToolCall>,val tokens:Int=0)

/** Всё, что касается нейросети, живёт здесь. Чтобы подключить другого провайдера, правится только этот файл. */
interface AiProvider {
    suspend fun chat(messages: List<JSONObject>, tools: JSONArray?, onPhrase:(suspend (String)->Unit)?=null): AiResult
}

/** Любой сервис с OpenAI-совместимым API: Groq, OpenRouter, Gemini (совместимый режим) и другие. */
class OpenAiCompatProvider(baseUrl:String,private val model:String,private val key:String,
    private val open:(URL)->HttpURLConnection={it.openConnection() as HttpURLConnection}
) : AiProvider {
    internal var reasoning=false
    internal var deep=false
    private val base = baseUrl.trim().trimEnd('/')

    override suspend fun chat(messages: List<JSONObject>, tools: JSONArray?, onPhrase:(suspend (String)->Unit)?): AiResult = withContext(Dispatchers.IO) {
        if (key.isBlank()) throw AiException("Не указан API-ключ.")
        if (base.isBlank() || model.isBlank()) throw AiException("Не указаны адрес API и модель.")
        val body = JSONObject()
            .put("model", model)
            .put("messages", JSONArray(messages))
            .put("temperature", 0.3)
        if (tools != null && tools.length() > 0) body.put("tools", tools).put("tool_choice", "auto")
        if (base=="https://api.groq.com/openai/v1" && model.startsWith("openai/gpt-oss"))
            body.put("reasoning_effort",if(deep)"high" else if(reasoning)"medium" else "low")

        if(onPhrase!=null)body.put("stream",true)
        try {
            post("$base/chat/completions",body,onPhrase)
        } catch(e:IOException){
            throw AiException("Нет связи с сервером. Проверь интернет.",true)
        } catch(e:org.json.JSONException){
            throw AiException("Неожиданный ответ модели.")
        }
    }

    private suspend fun post(url:String, body:JSONObject, onPhrase:(suspend (String)->Unit)?):AiResult {
        val c = open(URL(url))
        try {
            c.instanceFollowRedirects=false
            c.requestMethod = "POST"
            c.connectTimeout = 8000
            c.readTimeout = 60_000
            c.doOutput = true
            c.setRequestProperty("Authorization", "Bearer $key")
            c.setRequestProperty("Content-Type", "application/json")
            if(onPhrase!=null)c.setRequestProperty("Accept","text/event-stream")
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            if(code in 200..299){
                return c.inputStream.bufferedReader(Charsets.UTF_8).use{reader->
                    if(onPhrase!=null && c.contentType.orEmpty().contains("event-stream",true))
                        readChatStream(reader,onPhrase)
                    else parse(reader.readText())
                }
            }
            val text=c.errorStream?.bufferedReader()?.use{it.readText()}.orEmpty()
            // Retry only an explicit refusal of streaming, before any output or action.
            if(onPhrase!=null && code in listOf(400,406,422) && (code==406 || text.contains("stream",true))){
                body.remove("stream")
                c.disconnect()
                return post(url,body,null)
            }
            throw AiException(
                when (code) {
                    401 -> "Ключ не подошёл. Проверь его в настройках."
                    403 -> "Провайдер отказал в доступе. Проверь ключ, регион и доступ к модели."
                    404 -> "Адрес или модель не найдены. Проверь настройки."
                    429 -> "Исчерпан лимит запросов. Проверь минутную и суточную квоту."
                    in 500..599 -> "Сервер сейчас недоступен. Попробуй позже."
                    else -> "Модель отклонила запрос · $code"
                },code==429 || code==408 || code in 500..599
            )
        } finally {
            c.disconnect()
        }
    }

    private fun parse(raw: String): AiResult {
        val response=JSONObject(raw)
        val msg = response.getJSONArray("choices").getJSONObject(0).getJSONObject("message")
        val text = if (msg.isNull("content")) null else msg.getString("content")
        val calls = mutableListOf<ToolCall>()
        val arr = msg.optJSONArray("tool_calls")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val c = arr.getJSONObject(i)
                val f = c.getJSONObject("function")
                calls.add(ToolCall(c.optString("id", "call_$i"), f.getString("name"), f.optString("arguments", "{}"),c.optJSONObject("extra_content")))
            }
        }
        return AiResult(text, calls,response.optJSONObject("usage")?.optInt("total_tokens")?:0)
    }
}

data class AiPreset(val id: String, val label: String, val baseUrl: String, val model: String, val keyId: String)

object AiPresets {
    val all = listOf(
        AiPreset("groq120", "GPT-OSS 120B", "https://api.groq.com/openai/v1", "openai/gpt-oss-120b", "groq"),
        AiPreset("groq20", "GPT-OSS 20B", "https://api.groq.com/openai/v1", "openai/gpt-oss-20b", "groq"),
        AiPreset("gemini", "Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-3.8-flash", "gemini"),
        AiPreset("geminiLite", "Gemini Lite", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-3.5-flash-lite", "gemini"),
        AiPreset("ollama", "Ollama", "http://127.0.0.1:11434/v1", "qwen3:4b", "ollama"),
        AiPreset("router", "OpenRouter", "https://openrouter.ai/api/v1", "openrouter/free", "router"),
        AiPreset("custom", "Другой", "", "", "custom"),
    )
}

/** Настройки ассистента. Хранятся только на этом телефоне. */
class AiSettings(private val ctx: Context) {
    private val p = ctx.getSharedPreferences("ai", Context.MODE_PRIVATE)

    var presetId: String
        get() = p.getString("preset", "groq120") ?: "groq120"
        set(v) { p.edit().putString("preset", v).apply() }

    val preset: AiPreset
        get() = AiPresets.all.firstOrNull { it.id == presetId } ?: AiPresets.all[0]

    var userName: String
        get() = p.getString("name", "") ?: ""
        set(v) { p.edit().putString("name", v).apply() }

    var customBase: String
        get() = p.getString("custom_base", "") ?: ""
        set(v) { p.edit().putString("custom_base", v).apply() }

    var routerModel:String
        get()=p.getString("router_model","").orEmpty()
        set(value){p.edit().putString("router_model",value.trim()).apply()}

    var customModel: String
        get() = p.getString("custom_model", "") ?: ""
        set(v) { p.edit().putString("custom_model", v).apply() }

    fun key(): String = (p.getString("key_" + preset.keyId, "") ?: "").trim()

    fun setKey(v: String) { p.edit().putString("key_" + preset.keyId, v).apply() }

    /** Ключ для Groq Whisper. */
    fun groqKey(): String = (p.getString("key_groq", "") ?: "").trim()

    /** Манера речи ассистента. Пусто: адаптивный стиль. */
    var persona: String
        get() = p.getString("persona", "") ?: ""
        set(v) { p.edit().putString("persona", v).apply() }

    fun personaText(): String = persona.ifBlank { Personas.NATURAL }

    var ttsVolume: Float
        get() = p.getFloat("tts_volume", 1.0f)
        set(v) { p.edit().putFloat("tts_volume", v).apply() }

    var ttsRate: Float
        get() = p.getFloat("tts_rate", 1.0f)
        set(v) { p.edit().putFloat("tts_rate", v).apply() }

    /** true: музыка при озвучке приглушается, false: ставится на паузу. */
    var ttsDuck: Boolean
        get() = p.getBoolean("tts_duck", true)
        set(v) { p.edit().putBoolean("tts_duck", v).apply() }

    /** Сообщения, которые Jarvis говорит сам, только в наушниках. */
    var headphonesOnly: Boolean
        get() = p.getBoolean("proactive_headphones_only", true)
        set(v) { p.edit().putBoolean("proactive_headphones_only", v).apply() }

    var ttsEnabled: Boolean
        get() = p.getBoolean("tts_on", true)
        set(v) { p.edit().putBoolean("tts_on", v).apply() }

    /** Пакет выбранного движка синтеза речи. Пусто: системный по умолчанию. */
    var ttsEngine: String
        get() = p.getString("tts_engine", "") ?: ""
        set(v) { p.edit().putString("tts_engine", v).apply() }

    fun provider():AiProvider=Models.provider(ctx,Lane.TALK)

    suspend fun test():String=Models.check(ctx,presetId)

}

object Personas {
    const val NATURAL="Ты Джарвис из 4LIFE. Говори на ты, по-русски, живо и прямо. Подхватывай мысль, допускай короткие фразы, уместную шутку или паузу. Не копируй сленг и не играй роль. Учитывай поправки и реакцию собеседника. Без дежурных похвал, отчётов и навязчивых вопросов. Время в расписании пиши цифрами."
    const val BUTLER =
        "Ты Джарвис: личный дворецкий хозяина и ассистент его ежедневника 4LIFE. " +
        "Говори по-русски, на «вы», вежливо и с сухим, едва заметным остроумием. " +
        "Речь живая, а не канцелярский отчёт: «Будет сделано.», «Записал на завтра, пятнадцать ноль-ноль.», " +
        "«Боюсь, на это время уже назначена учёба, но я всё равно вас записал.» " +
        "Обращайся к хозяину по имени, но не в каждой фразе. Отвечай коротко: одна-две фразы."

    val presets: List<Pair<String, String>> = listOf(
        "По ходу общения" to NATURAL,
        "Дворецкий" to BUTLER,
        "Строгий" to "Ты ассистент ежедневника 4LIFE. Говори по-русски, на «вы», сухо и по делу, без шуток и вежливых вступлений. Одна короткая фраза, только суть.",
        "Друг" to "Ты ассистент ежедневника 4LIFE. Говори по-русски, на «ты», тепло и по-дружески, с лёгким юмором и поддержкой. Коротко: одна-две фразы.",
        "Спокойный" to "Ты Джарвис. Говори на ты, спокойно и доброжелательно. Предлагай один посильный следующий шаг.",
        "Ироничный" to "Ты Джарвис. На ты, с лёгкой иронией, без насмешек. Всегда начинай с ответа по делу.",
        "Кратко" to "Ты ассистент ежедневника 4LIFE. Говори по-русски максимально коротко: несколько слов, без лишних подробностей."
    )
}
