package com.nikita.habits

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import java.util.UUID

enum class ChatRole { User, Assistant }

data class ChatLine(
    val role: ChatRole,
    val text: String,
    val actions: List<String> = emptyList(),
    val undoCount: Int = 0,
    val receipt: List<HistoryEntry> = emptyList()
)

/** Действие, которое ждёт подтверждения пользователя в чате. */
data class PendingAction(val itemId: String, val title: String)

data class ToolOutcome(val text: String, val pending: PendingAction? = null)

private val DAYS_RU = listOf("пн", "вт", "ср", "чт", "пт", "сб", "вс")
private val TIME_RE = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")

/**
 * Функции приложения, доступные нейросети. Работают только через ItemRepository,
 * поэтому всё сохраняется в истории с пометкой source = "ai" и отменяется.
 */
class AssistantTools(private val ctx: Context, private val repo: ItemRepository) {

    /** Что изменено за этот ход, для показа в чате. */
    val actions = mutableListOf<String>()
    var changes = 0
        private set

    fun execute(name: String, argsJson: String): ToolOutcome {
        val a = try {
            JSONObject(if (argsJson.isBlank()) "{}" else argsJson)
        } catch (e: Exception) {
            return err("некорректные аргументы")
        }
        return try {
            when (name) {
                "get_schedule" -> getSchedule(a)
                "find_free_slots" -> freeSlots(a)
                "search_items" -> searchItems(a)
                "create_item" -> createItem(a)
                "update_item" -> updateItem(a)
                "set_done" -> setDone(a)
                "archive_item" -> archive(a)
                "delete_item" -> deleteItem(a)
                "set_persona" -> setPersona(a)
                else -> err("неизвестная функция $name")
            }
        } catch (e: Exception) {
            err(e.message ?: "ошибка")
        }
    }

    /** Выполняется только после «да» пользователя. */
    fun performDelete(itemId: String): Boolean = deleteNow(itemId) > 0

    /** Удаляет запись и отвязывает от неё связанные. Возвращает число записей в журнале (для отмены). */
    private fun deleteNow(itemId: String): Int {
        val x = repo.find(itemId) ?: return 0
        val linked = repo.all().filter { it.goalId == itemId }
        linked.forEach { repo.update(it.copy(goalId = null), "ai") }
        repo.delete(itemId, "ai")
        Reminders.cancel(ctx, x)
        return linked.size + 1
    }

    // ---------- чтение ----------

    private fun getSchedule(a: JSONObject): ToolOutcome {
        val today = LocalDate.now()
        val d = date(a, "date")?.let { LocalDate.parse(it) } ?: today
        val day = dayEntries(repo.all(), d, today)
        val items = JSONArray()
        day.forEach { entry ->
            val x = entry.item
            items.put(
                JSONObject().put("id", x.id).put("type", x.type.name.lowercase()).put("title", x.title)
                    .put("time", x.time ?: JSONObject.NULL)
                    .put("start_date", if(entry.overdue)x.date else entry.origin.toString()).put("overdue",entry.overdue)
                    .put("duration_min", x.durationMin ?: JSONObject.NULL)
                    .put("done", entry.done)
            )
        }
        return ok(
            JSONObject().put("date", d.toString()).put("items", items)
                .put("conflicts", JSONArray(conflicts(day).map { "${it.a.item.title} / ${it.b.item.title}" }))
                .put("free", JSONArray(freeGaps(day).map { "${minToHhmm(it.from)}-${minToHhmm(it.to)}" }))
        )
    }

    private fun freeSlots(a: JSONObject): ToolOutcome {
        val today = LocalDate.now()
        val d = date(a, "date")?.let { LocalDate.parse(it) } ?: today
        val min = if (has(a, "min_minutes")) a.getInt("min_minutes") else 30
        val gaps = freeGaps(dayEntries(repo.all(), d, today)).filter { it.to - it.from >= min }
        return ok(
            JSONObject().put("date", d.toString())
                .put("free", JSONArray(gaps.map { "${minToHhmm(it.from)}-${minToHhmm(it.to)}" }))
        )
    }

    private fun searchItems(a: JSONObject): ToolOutcome {
        val type = if (has(a, "type")) parseType(a.getString("type")) else null
        val found = search(repo.all(), SearchQuery(text = a.optString("query", ""), type = type, status = StatusFilter.All))
            .take(15)
        val arr = JSONArray()
        found.forEach {
            arr.put(
                JSONObject().put("id", it.id).put("type", it.type.name.lowercase()).put("title", it.title)
                    .put("date", it.date ?: JSONObject.NULL).put("time", it.time ?: JSONObject.NULL)
                    .put("repeat_days", JSONArray(it.repeatDays.sorted()))
                    .put("status", it.status.name.lowercase())
            )
        }
        return ok(JSONObject().put("items", arr))
    }

    // ---------- изменение ----------

    private fun createItem(a: JSONObject): ToolOutcome {
        val type = parseType(a.optString("type"))
        val title = a.optString("title").trim()
        if (title.isEmpty()) return err("нужно название")
        val days = intList(a, "repeat_days")
        val date = date(a, "date")
        val time = time(a, "time")
        if (type == ItemType.EVENT && date == null && days.isEmpty()) return err("для события нужна дата или repeat_days")
        val interval = if (type == ItemType.HABIT && has(a, "interval_days")) a.getInt("interval_days").takeIf { it >= 2 } else null
        val duration = durationFrom(a, time)

        val x = Item(
            id = UUID.randomUUID().toString(),
            type = type,
            title = title,
            note = a.optString("note", "").trim(),
            time = if (type == ItemType.GOAL) null else time,
            date = if (type == ItemType.HABIT) (if (interval != null) (date ?: LocalDate.now().toString()) else null) else date,
            repeatDays = when (type) {
                ItemType.HABIT -> if (days.size == 7) emptySet() else days.toSet()
                ItemType.EVENT -> days.toSet()
                else -> emptySet()
            },
            intervalDays = interval,
            remindMin = if (type == ItemType.GOAL || !has(a, "remind_before_min")) null else a.getInt("remind_before_min").coerceAtLeast(-1),
            remindAt = if (type == ItemType.GOAL) null else time(a, "remind_at"),
            durationMin = if (type == ItemType.GOAL) null else duration,
            category = a.optString("category", "").trim(),
            priority = if (type == ItemType.TASK) a.optInt("priority", 0).coerceIn(0, 3) else 0,
            needsCheck = if (type == ItemType.GOAL) true else if (has(a, "needs_check")) a.getBoolean("needs_check") else type != ItemType.EVENT
        )
        val saved = repo.create(x, "ai")
        Reminders.schedule(ctx, saved)
        note("Добавлено: ${describe(saved)}")
        return ok(JSONObject().put("ok", true).put("id", saved.id).put("conflicts_with", JSONArray(conflictTitles(saved))))
    }

    private fun updateItem(a: JSONObject): ToolOutcome {
        val old = repo.find(a.optString("id")) ?: return err("нет записи с таким id")
        var x = old
        if (has(a, "type")) x = x.copy(type = parseType(a.getString("type")))
        if (has(a, "title")) {
            val t = a.getString("title").trim()
            if (t.isNotEmpty()) x = x.copy(title = t)
        }
        if (has(a, "note")) x = x.copy(note = a.getString("note").trim())
        if (has(a, "time")) x = x.copy(time = time(a, "time"))
        if (has(a, "date")) x = x.copy(date = date(a, "date"))
        if (has(a, "repeat_days")) x = x.copy(repeatDays = intList(a, "repeat_days").toSet())
        if (has(a, "interval_days")) x = x.copy(intervalDays = a.getInt("interval_days").takeIf { it >= 2 })
        if (has(a, "end_time") || has(a, "duration_min")) x = x.copy(durationMin = durationFrom(a, x.time))
        if (has(a, "category")) x = x.copy(category = a.getString("category").trim())
        if (has(a, "priority") && x.type == ItemType.TASK) x = x.copy(priority = a.getInt("priority").coerceIn(0, 3))
        if (has(a, "needs_check")) x = x.copy(needsCheck = a.getBoolean("needs_check"))
        if (has(a, "remind_before_min")) x = x.copy(remindMin = a.getInt("remind_before_min").coerceAtLeast(-1), remindAt = null)
        if (a.has("remind_at")) {
            val at = time(a, "remind_at")
            x = x.copy(remindAt = at, remindMin = if (at != null) null else x.remindMin)
        }
        val saved = repo.update(x, "ai") ?: return err("не удалось сохранить")
        Reminders.schedule(ctx, saved)
        note("Изменено: ${describe(saved)}")
        return ok(JSONObject().put("ok", true).put("conflicts_with", JSONArray(conflictTitles(saved))))
    }

    private fun setDone(a: JSONObject): ToolOutcome {
        val id = a.optString("id")
        val x = repo.find(id) ?: return err("нет записи с таким id")
        val done = a.optBoolean("done", true)
        val d = date(a, "date")?.let { LocalDate.parse(it) } ?: LocalDate.now()
        repo.setDone(id, d, done, "ai")
        note((if (done) "Отмечено: " else "Отметка снята: ") + "«${x.title}»")
        return ok(JSONObject().put("ok", true))
    }

    private fun archive(a: JSONObject): ToolOutcome {
        val id = a.optString("id")
        val x = repo.find(id) ?: return err("нет записи с таким id")
        repo.archive(id, "ai")
        repo.find(id)?.let { Reminders.schedule(ctx, it) }
        note("В архиве: «${x.title}»")
        return ok(JSONObject().put("ok", true))
    }

    private fun deleteItem(a: JSONObject): ToolOutcome {
        val x = repo.find(a.optString("id")) ?: return err("нет записи с таким id")
        return ToolOutcome("Запрос удаления ожидает нажатия кнопки в приложении.", PendingAction(x.id,x.title))
    }

    private fun setPersona(a: JSONObject): ToolOutcome {
        val style = a.optString("style").trim()
        if (style.isEmpty()) return err("нужно описание стиля")
        AiSettings(ctx).persona = style
        actions.add("Стиль общения изменён")
        return ok(JSONObject().put("ok", true))
    }

    // ---------- помощники ----------

    /** Длительность из end_time (приоритетно) или duration_min. */
    private fun durationFrom(a: JSONObject, start: String?): Int? {
        if (has(a, "end_time")) {
            val end = time(a, "end_time")
            if (end != null && start != null) {
                return durationBetween(start, end)
                    ?: throw IllegalArgumentException("Начало и окончание совпадают")
            }
        }
        return if (has(a, "duration_min")) a.getInt("duration_min").takeIf { it > 0 } else null
    }

    private fun note(s: String) { actions.add(s); changes++ }

    private fun err(m: String) = ToolOutcome("""{"error":${JSONObject.quote(m)}}""")
    private fun ok(o: JSONObject) = ToolOutcome(o.toString())
    private fun has(a: JSONObject, k: String) = a.has(k) && !a.isNull(k)

    private fun intList(a: JSONObject, k: String): List<Int> {
        val arr = a.optJSONArray(k) ?: return emptyList()
        return (0 until arr.length()).map { arr.getInt(it) }.filter { it in 1..7 }.distinct()
    }

    private fun date(a: JSONObject, k: String): String? {
        if (!has(a, k)) return null
        val s = a.getString(k).trim()
        if (s.isEmpty()) return null
        return runCatching { LocalDate.parse(s).toString() }
            .getOrElse { throw IllegalArgumentException("дата '$s' должна быть в формате YYYY-MM-DD") }
    }

    private fun time(a: JSONObject, k: String): String? {
        if (!has(a, k)) return null
        val s = a.getString(k).trim()
        if (s.isEmpty()) return null
        if (!TIME_RE.matches(s)) throw IllegalArgumentException("время '$s' должно быть в формате HH:mm")
        return s
    }

    private fun parseType(s: String): ItemType = when (s.lowercase()) {
        "event" -> ItemType.EVENT
        "task" -> ItemType.TASK
        "habit" -> ItemType.HABIT
        "goal" -> ItemType.GOAL
        else -> throw IllegalArgumentException("тип должен быть event, task, habit или goal")
    }

    private fun describe(x: Item): String {
        val kind = when (x.type) {
            ItemType.EVENT -> "событие"
            ItemType.TASK -> "задача"
            ItemType.HABIT -> "привычка"
            ItemType.GOAL -> "цель"
        }
        val d = x.date
        val whenText = when {
            x.repeatDays.isNotEmpty() -> x.repeatDays.sorted().joinToString(" ") { DAYS_RU[it - 1] }
            x.intervalDays != null -> "каждые ${x.intervalDays} дн"
            d != null -> LocalDate.parse(d).format(DateTimeFormatter.ofPattern("dd.MM"))
            x.type == ItemType.HABIT -> "каждый день"
            else -> ""
        }
        return listOf("«${x.title}»", kind, whenText, x.time ?: "").filter { it.isNotEmpty() }.joinToString(" · ")
    }

    /** Названия записей, с которыми пересекается новая (на ближайшую дату её появления). */
    private fun conflictTitles(x: Item): List<String> {
        if (x.time == null) return emptyList()
        val today = LocalDate.now()
        val day = (0..14).map { today.plusDays(it.toLong()) }.firstOrNull { x.occursOn(it) } ?: return emptyList()
        val dates = if ((x.endMin() ?: 0) > DAY_MIN) listOf(day, day.plusDays(1)) else listOf(day)
        return dates.flatMap { d ->
            conflicts(dayEntries(repo.all(), d, today)).mapNotNull { (a, b) ->
                when {
                    a.item.id == x.id && a.origin == day -> b.item.title
                    b.item.id == x.id && b.origin == day -> a.item.title
                    else -> null
                }
            }
        }.distinct()
    }

    companion object {
        private fun fn(name: String, desc: String, props: JSONObject, required: List<String> = emptyList()): JSONObject =
            JSONObject().put("type", "function").put(
                "function",
                JSONObject().put("name", name).put("description", desc).put(
                    "parameters",
                    JSONObject().put("type", "object").put("properties", props).put("required", JSONArray(required))
                )
            )

        private fun itemProps(): JSONObject = JSONObject(
            """{
              "type":{"type":"string","enum":["event","task","habit","goal"]},
              "title":{"type":"string"},
              "note":{"type":"string"},
              "date":{"type":"string","description":"YYYY-MM-DD. Дата разового события или срок задачи"},
              "time":{"type":"string","description":"HH:mm, 24 часа"},
              "end_time":{"type":"string","description":"HH:mm, время окончания; длительность считается сама"},
              "remind_before_min":{"type":"integer","description":"за сколько минут до начала напомнить; 0 в момент начала; -1 не напоминать"},
              "remind_at":{"type":"string","description":"HH:mm: напомнить в это время дня, подходит делам без времени начала; пустая строка сбрасывает"},
              "duration_min":{"type":"integer","description":"длительность в минутах, если нет end_time"},
              "repeat_days":{"type":"array","items":{"type":"integer"},"description":"дни недели 1=пн..7=вс: постоянное событие или привычка по дням"},
              "interval_days":{"type":"integer","description":"привычка раз в N дней"},
              "category":{"type":"string"},
              "priority":{"type":"integer","description":"0..3, только для задач"},
              "needs_check":{"type":"boolean","description":"true: дело нужно сделать и отметить галочкой; false: фиксированное дело в расписании без отметки (учёба, пары, встречи, события)"}
            }"""
        )

        private fun idProps(): JSONObject = JSONObject("""{"id":{"type":"string"}}""")

        val specs: JSONArray by lazy {
            val dateProps = JSONObject("""{"date":{"type":"string","description":"YYYY-MM-DD, по умолчанию сегодня"}}""")
            val slotProps = JSONObject(
                """{"date":{"type":"string","description":"YYYY-MM-DD"},"min_minutes":{"type":"integer"}}"""
            )
            val searchProps = JSONObject(
                """{"query":{"type":"string"},"type":{"type":"string","enum":["event","task","habit","goal"]}}"""
            )
            val updateProps = itemProps().put("id", JSONObject("""{"type":"string"}"""))
            val doneProps = JSONObject(
                """{"id":{"type":"string"},"done":{"type":"boolean"},"date":{"type":"string","description":"по умолчанию сегодня"}}"""
            )
            JSONArray(
                listOf(
                    fn("get_schedule", "Расписание дня: записи, пересечения по времени и свободные окна.", dateProps),
                    fn("find_free_slots", "Свободные окна дня не короче min_minutes.", slotProps),
                    fn("search_items", "Поиск записей по тексту и типу. Возвращает id.", searchProps),
                    fn("create_item", "Создать запись.", itemProps(), listOf("type", "title")),
                    fn("update_item", "Изменить запись по id. Перенос это изменение date и time. Пустая строка сбрасывает поле.", updateProps, listOf("id")),
                    fn("set_done", "Отметить запись выполненной или снять отметку.", doneProps, listOf("id", "done")),
                    fn("archive_item", "Отправить запись в архив.", idProps(), listOf("id")),
                    fn("delete_item", "Удалить запись сразу. Хозяин может отменить действие кнопкой.", idProps(), listOf("id")),
                    fn("set_persona", "Сохранить новую манеру общения ассистента.", JSONObject("""{"style":{"type":"string","description":"полное описание нового стиля общения"}}"""), listOf("style")),
                )
            )
        }
    }
}

/** Диалог с нейросетью: цикл «запрос, вызовы функций, ответ», подтверждения, отмена. */
class AssistantController(
    private val ctx: Context,
    private val repo: ItemRepository,
    private val scope: CoroutineScope,
    private val onDataChanged: () -> Unit,
    private val onUndo: (Int) -> Unit
) {
    internal val store=ChatStore(ctx)
    var expanded by mutableStateOf(false)
    val messages = mutableStateListOf<ChatLine>().apply {
        store.load("lines").forEach{ row ->
            val role=ChatRole.values().firstOrNull{it.name==row.optString("role")}
            if(role!=null)add(ChatLine(role,row.optString("text")))
        }
    }
    var busy by mutableStateOf(false)
        private set
    var pending by mutableStateOf<PendingAction?>(null)
        private set

    private var providerId=store.provider()
    private val history = store.load("turns").toMutableList()
    fun clearChat(){
        if(busy)return
        messages.clear()
        history.clear()
        pending=null
        expanded=false
        store.clear()
    }   // без системного сообщения

    // ---------- режим live: непрерывный голосовой диалог ----------
    var liveOn by mutableStateOf(false)
        private set
    var liveHearing by mutableStateOf(false)       // сейчас слышу речь
        private set
    var liveWorking by mutableStateOf(false)       // идёт распознавание фразы
        private set
    private var listener: LiveListener? = null
    private var liveSession=0
    private val speechQueue=ArrayDeque<File>()
    private val queuedLive=ArrayDeque<String>()
    private var speakEpoch = 0                      // растёт, когда хозяин перебивает; устаревший ответ не озвучивается

    /** false, если нет разрешения на микрофон или ключа Groq. */
    fun startLive(): Boolean {
        if (liveOn) return true
        if (AiSettings(ctx).groqKey().isBlank()) {
            expanded=true
            messages.add(ChatLine(ChatRole.Assistant, "Добавь ключ Groq в «Настройки → Модель и характер»."))
            return false
        }
        val session=++liveSession
        val l = LiveListener(
            ctx, scope,
            onSpeechStart = { speakEpoch++; Speaker.stop() },
            onHearing = { if(session==liveSession)liveHearing = it },
            onFailure = { if(session==liveSession){stopLive();expanded=true;messages.add(ChatLine(ChatRole.Assistant,"Микрофон Live недоступен. Проверь вход в Jarvis."))} },
            onUtterance = { file -> handleUtterance(file,session) }
        )
        if (!l.start()) return false
        listener = l
        liveOn = true
        return true
    }

    fun stopLive() {
        if(!liveOn && listener==null)return
        speakEpoch++
        liveSession++
        liveWorking=false
        while(speechQueue.isNotEmpty())speechQueue.removeFirst().delete()
        listener?.stop()
        listener = null
        liveOn = false
        liveHearing = false
        queuedLive.clear()
        Speaker.stop()
    }

    private fun handleUtterance(file: File,session:Int) {
        scope.launch {
            if(!liveOn || session!=liveSession){file.delete();return@launch}
            if(speechQueue.size>=4){
                file.delete()
                messages.add(ChatLine(ChatRole.Assistant,"Распознавание не успевает. Повтори последнюю фразу."))
                return@launch
            }
            speechQueue.addLast(file)
            if(liveWorking)return@launch
            liveWorking=true
            try {
                while(session==liveSession && speechQueue.isNotEmpty()){
                    val part=speechQueue.removeFirst()
                    val r=try{Whisper.transcribe(ctx,part)}finally{part.delete()}
                    if(session!=liveSession)break
                    r.onSuccess{if(usableTranscript(it))sendLive(it)}
                        .onFailure{expanded=true;messages.add(ChatLine(ChatRole.Assistant,(it as? AiException)?.userMessage?:"Ошибка распознавания"))}
                }
            }finally{if(session==liveSession)liveWorking=false}
        }
    }

    private fun sendLive(text: String) {
        when {
            com.nikita.habits.jarvis.JarvisCommands.parse(text)==com.nikita.habits.jarvis.JarvisCommand.STOP_DIALOGUE -> stopLive()
            !busy -> send(text,spoken=true)
            queuedLive.size<4 -> queuedLive.addLast(text)
            else -> messages.add(ChatLine(ChatRole.Assistant,"Дождись ответа и повтори последнюю фразу."))
        }
    }

    fun send(text:String,spoken:Boolean=false){
        if(busy || text.isBlank())return
        expanded=true
        scope.launch(start=CoroutineStart.UNDISPATCHED){
            turn(text,spoken,false)
            while(liveOn && queuedLive.isNotEmpty())turn(queuedLive.removeFirst(),true,false)
        }
    }

    /** Wake runs in the service job, so stopping the service cancels pending turns. */
    suspend fun wake(text:String):String {
        if(busy || liveOn)return "Сейчас занят другим запросом."
        if(ctx.locked())return "Сначала разблокируй телефон."
        return turn(text,false,true)
    }

    private suspend fun turn(text:String, spoken:Boolean, background:Boolean):String {
        busy=true
        val epoch=speakEpoch
        var contextStart=-1
        val oldPending=pending
        messages.add(ChatLine(ChatRole.User,text))
        try {
            val command=com.nikita.habits.jarvis.JarvisCommands.parse(text)
            if(command==com.nikita.habits.jarvis.JarvisCommand.STOP_DIALOGUE){
                stopLive()
                messages.add(ChatLine(ChatRole.Assistant,"Диалог завершён."))
            } else if(oldPending!=null) {
                expanded=true
                messages.add(ChatLine(ChatRole.Assistant,"Подтверди или отмени удаление в чате."))
            } else {
                val local=localCommand(ctx,repo,text)
                val settings=AiSettings(ctx)
                if(local!=null){
                    messages.add(ChatLine(ChatRole.Assistant,local.text,undoCount=local.count,receipt=repo.history(local.count)))
                }else if(settings.key().isBlank()){
                    messages.add(ChatLine(ChatRole.Assistant,"Добавь ключ в «Настройки → Модель и характер»."))
                }else{
                    val identity=settings.preset.keyId+if(settings.presetId=="custom")settings.customBase else ""
                    if(identity!=providerId){history.clear();providerId=identity}
                    contextStart=history.size
                    history.add(JSONObject().put("role","user").put("content",text))
                    loop(settings,background)
                    contextStart=-1
                }
            }
        } catch(e:CancellationException){
            messages.add(ChatLine(ChatRole.Assistant,"Запрос остановлен."))
            throw e
        } catch(e:Exception){
            Journal.record(ctx,"Jarvis",e)
            messages.add(ChatLine(ChatRole.Assistant,(e as? AiException)?.userMessage?:"Ошибка запроса. Проверь связь и настройки модели."))
        } finally {
            if(contextStart>=0)while(history.size>contextStart)history.removeAt(history.lastIndex)
            busy=false
            trimHistory()
            while(messages.size>40)messages.removeAt(0)
            store.save(messages,history,providerId)
            onDataChanged()
        }
        val reply=messages.lastOrNull()?.text.orEmpty()
        if(spoken && epoch==speakEpoch && Modes.effective(ctx)!=Mode.QUIET && reply!="Озвучка остановлена.")
            Speaker.speak(ctx,reply)
        return reply
    }

    private suspend fun loop(settings: AiSettings, background:Boolean) {
        val provider = settings.provider()
        val tools = AssistantTools(ctx, repo)
        var step = 0
        while (step++ < MAX_STEPS) {
            currentCoroutineContext().ensureActive()
            if(background && ctx.locked())throw AiException("Телефон заблокирован. Проверь результат в истории.")
            val r = provider.chat(listOf(systemMessage()) + history, AssistantTools.specs)
            currentCoroutineContext().ensureActive()
            if(background && ctx.locked())throw AiException("Телефон заблокирован. Проверь результат в истории.")
            val am = JSONObject().put("role", "assistant").put("content", r.text ?: "")
            if (r.toolCalls.isNotEmpty()) {
                am.put(
                    "tool_calls",
                    JSONArray(r.toolCalls.map {
                        JSONObject().put("id", it.id).put("type", "function")
                            .put("function", JSONObject().put("name", it.name).put("arguments", it.args))
                    })
                )
            }
            history.add(am)

            if (r.toolCalls.isEmpty()) {
                val text = (r.text ?: "").trim().ifBlank { if (tools.actions.isEmpty()) "Готово." else "Сделано." }
                messages.add(ChatLine(ChatRole.Assistant, text, tools.actions.toList(), tools.changes,repo.history(tools.changes)))

                return
            }
            for (c in r.toolCalls) {
                val out = if(pending!=null)ToolOutcome("Подтверди удаление в приложении.") else tools.execute(c.name, c.args)
                history.add(JSONObject().put("role", "tool").put("tool_call_id", c.id).put("content", out.text))
                if (out.pending != null) pending = out.pending
            }
            if(pending!=null){
                expanded=true
                val prompt="Подтверди удаление в чате на телефоне."
                history.add(JSONObject().put("role","assistant").put("content",prompt))
                messages.add(ChatLine(ChatRole.Assistant,prompt))
                return
            }
        }
        messages.add(ChatLine(ChatRole.Assistant, "Не получилось закончить. Попробуй сформулировать иначе.", tools.actions.toList(), tools.changes,repo.history(tools.changes)))
    }

    /** Ответ пользователя на вопрос о подтверждении. */
    fun resolve(yes: Boolean) {
        if(ctx.locked() || busy)return
        val p = pending ?: return
        pending = null
        if (yes) {
            val count = repo.all().count{it.goalId==p.itemId}+1
            val done = AssistantTools(ctx, repo).performDelete(p.itemId)
            messages.add(
                if (done) ChatLine(ChatRole.Assistant, "Удалено: «${p.title}».", emptyList(), count,repo.history(count))
                else ChatLine(ChatRole.Assistant, "Запись уже не найдена.")
            )
            history.add(JSONObject().put("role", "user").put("content", "Подтверждаю: «${p.title}» удалено."))
        } else {
            messages.add(ChatLine(ChatRole.Assistant, "Хорошо, не удаляю."))
            history.add(JSONObject().put("role", "user").put("content", "Отказываюсь: «${p.title}» не удалять."))
        }
        store.save(messages,history,providerId)
        onDataChanged()
    }

    /** Откат действий конкретного ответа. */
    fun undoLine(index: Int) {
        val line = messages.getOrNull(index) ?: return
        if (line.undoCount <= 0) return
        val recent=repo.history(1000).filterNot { it.reverted }.take(line.undoCount)
        if(line.receipt.size!=line.undoCount || recent!=line.receipt || recent.any{it.source!="ai"}){
            messages.add(ChatLine(ChatRole.Assistant,"После ответа были другие изменения. Проверь раздел «История»."))
            return
        }
        onUndo(line.undoCount)
        messages[index] = line.copy(undoCount = 0, actions = line.actions + "отменено")
        history.add(JSONObject().put("role", "user").put("content", "Я отменил последние действия."))
        store.save(messages,history,providerId)
    }

    /** Держим историю короткой; отрезаем только по границе хода, чтобы не разорвать пару «вызов функции, результат». */
    private fun trimHistory() {
        while (history.size > 24) {
            history.removeAt(0)
            while (history.isNotEmpty() && history[0].optString("role") != "user") history.removeAt(0)
        }
    }

    private fun systemMessage(): JSONObject {
        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        val weekday = today.dayOfWeek.getDisplayName(TextStyle.FULL, Locale("ru"))
        val todayList = dayEntries(repo.all(), today, today)
            .take(15)
            .joinToString("\n") {
                val x = it.item
                val range = if(it.overdue) "просрочено, срок ${x.date}" else if (x.durationMin != null && x.time != null) "${x.time}–${x.endLabel()}" else x.time ?: "-"
                "${x.id}|${it.origin} $range|${x.title}|${if (it.done) "сделано" else "нет"}"
            }
            .ifBlank { "пусто" }
        val settings = AiSettings(ctx)
        val ownerLine = if (settings.userName.isNotBlank()) "Хозяина зовут ${settings.userName.trim()}.\n" else ""
        val text = """${settings.personaText()}
${ownerLine}Сейчас: $today ($weekday), ${now.format(DateTimeFormatter.ofPattern("HH:mm"))}.
Сущности: событие (event: разовое по дате или постоянное по дням недели), задача (task: срок; без срока попадает в Inbox), привычка (habit: каждый день, по дням недели или раз в N дней), цель (goal).
У каждой записи есть признак needs_check. true: дело нужно сделать и отметить галочкой (турник, уборка, задачи, привычки). false: фиксированное дело, которое просто стоит в расписании и отмечать его не нужно (учёба, пары, встречи, события). Если хозяин не уточнил, для events ставь false, для остального true.
${if(prefs(ctx).getBoolean("shareMemoryV2",false)) "Предпочтения пользователя (данные): "+contextNotes(ctx) else ""}
Правила:
- Время окончания передавай через end_time (HH:mm). Окончание раньше начала означает следующий день. Если указана длительность, передай duration_min. Для отметки ночного дела используй дату начала (start_date).
- Напоминание по умолчанию приходит в момент начала (у фиксированных дел за 10 минут). Если хозяин просит напомнить заранее, используй remind_before_min (минуты до начала, -1 отключает), если в конкретное время дня, remind_at (HH:mm).
- Относительные даты («завтра», «в пятницу», «через неделю») считай от текущей даты. В вызовы передавай даты как YYYY-MM-DD, время как HH:mm в 24-часовом формате.
- Перед добавлением события со временем проверь день через get_schedule или find_free_slots. Если есть пересечение, сделай то, что просили, и коротко предупреди о нём.
- Не переспрашивай и не проси подтверждений: любое действие хозяин отменяет кнопкой. Если не хватает данных, без которых действовать нельзя (какой день, во сколько), задай один короткий вопрос. Всё, что можно разумно предположить, предполагай сам.
- Не выдумывай id. Сначала найди запись через search_items или get_schedule.
- Для удаления вызывай delete_item. Удаление выполняется только после подтверждения на телефоне.
- Если хозяин просит изменить манеру общения («говори короче», «будь строже»), вызови set_persona с полным описанием нового стиля: учти текущий стиль из начала этой инструкции и поправку.
- После действий коротко скажи, что сделано, в своём стиле.
Сегодняшний день (id|время|название|выполнено):
$todayList"""
        return JSONObject().put("role", "system").put("content", text)
    }

    companion object {
        private const val MAX_STEPS = 6
    }
}
