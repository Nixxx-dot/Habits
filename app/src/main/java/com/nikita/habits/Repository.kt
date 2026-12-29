package com.nikita.habits

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/** Запись журнала. Через неё отменяются действия и видно, кто что менял (пользователь или, позже, ИИ). */
data class HistoryEntry(
    val time: Long,
    val action: String,          // create, update, delete, done, import
    val itemId: String,
    val title: String,
    val before: JSONObject?,
    val after: JSONObject?,
    val detail: String?,         // для done: "2026-11-13:true"
    val source: String,          // "user", позже "ai"
    val reverted: Boolean = false,
)

/**
 * Единственный источник данных. Интерфейс, уведомления и (позже) ИИ работают только через эти функции.
 * Хранение: один файл jarvis_data.json с атомарной записью и резервной копией предыдущей версии.
 */
class ItemRepository private constructor(private val ctx: Context) {

    companion object {
        const val SCHEMA = 2
        private const val MAX_HISTORY = 1000

        @Volatile
        private var instance: ItemRepository? = null

        // A newly created Application must use its own data file and snapshot directory.
        fun get(ctx: Context): ItemRepository {
            val app=ctx.applicationContext
            instance?.takeIf{it.ctx===app}?.let{return it}
            return synchronized(this){
                instance?.takeIf{it.ctx===app}?:ItemRepository(app).also{instance=it}
            }
        }
    }

    private val file = AtomicFile(File(ctx.filesDir, "jarvis_data.json"))
    private var items: MutableList<Item> = mutableListOf()
    private var history: MutableList<HistoryEntry> = mutableListOf()

    private var ready = false

    init { load(); ready = true }

    // ---------- чтение ----------

    @Synchronized fun all(): List<Item> = items.toList()

    @Synchronized fun find(id: String): Item? = items.firstOrNull { it.id == id }

    @Synchronized fun history(limit: Int = 100): List<HistoryEntry> = history.takeLast(limit).reversed()

    // ---------- изменение ----------

    @Synchronized fun create(item: Item, source: String = "user"): Item {
        val now = System.currentTimeMillis()
        val x = item.copy(createdAt = now, updatedAt = now)
        items.add(x)
        log("create", x, null, x.toJson(false), null, source)
        persist()
        return x
    }

    @Synchronized fun update(item: Item, source: String = "user", action: String = "update"): Item? {
        val i = items.indexOfFirst { it.id == item.id }
        if (i < 0) return null
        val old = items[i]
        val x = item.copy(createdAt = old.createdAt, updatedAt = System.currentTimeMillis())
        items[i] = x
        log(action, x, old.toJson(false), x.toJson(false), null, source)
        persist()
        return x
    }

    @Synchronized fun delete(id: String, source: String = "user"): Boolean {
        val i = items.indexOfFirst { it.id == id }
        if (i < 0) return false
        val old = items.removeAt(i)
        log("delete", old, old.toJson(true), null, null, source)
        persist()
        return true
    }

    @Synchronized fun setDone(id: String, date: LocalDate, done: Boolean, source: String = "user"): Item? {
        val i = items.indexOfFirst { it.id == id }
        if (i < 0) return null
        val old = items[i]
        val d = date.toString()
        val x = old.copy(
            doneDates = if (done) old.doneDates + d else old.doneDates - d,
            status = statusAfterDone(old, done),
            updatedAt = System.currentTimeMillis()
        )
        items[i] = x
        log("done", x, null, null, "$d:$done", source)
        persist()
        return x
    }

    @Synchronized fun setStatus(id: String, status: ItemStatus, source: String = "user"): Item? {
        val x = find(id) ?: return null
        return update(x.copy(status = status), source, "status")
    }

    fun archive(id: String, source: String = "user") = setStatus(id, ItemStatus.ARCHIVED, source)
    fun restore(id: String, source: String = "user") = setStatus(id, ItemStatus.ACTIVE, source)

    /** Перенос на другую дату. Отложенная запись при переносе снова становится активной. История хранит старую и новую дату. */
    @Synchronized fun reschedule(id: String, newDate: String, source: String = "user"): Item? {
        val x = find(id) ?: return null
        val st = if (x.status == ItemStatus.POSTPONED) ItemStatus.ACTIVE else x.status
        return update(x.copy(date = newDate, status = st), source, "reschedule")
    }

    /** Отправляет в архив все выполненные записи. Возвращает их число. */
    @Synchronized fun archiveCompleted(source: String = "user"): Int {
        val ids = items.filter { it.status == ItemStatus.DONE }.map { it.id }
        batch { ids.forEach { setStatus(it, ItemStatus.ARCHIVED, source) } }
        return ids.size
    }

    /** Разовые записи (задачи, события без повтора) при выполнении получают статус DONE, при отмене отметки возвращаются в ACTIVE. */
    private fun statusAfterDone(x: Item, done: Boolean): ItemStatus {
        val oneOff = x.type == ItemType.TASK || (x.type == ItemType.EVENT && x.repeatDays.isEmpty())
        return when {
            !oneOff -> x.status
            done -> ItemStatus.DONE
            x.status == ItemStatus.DONE -> ItemStatus.ACTIVE
            else -> x.status
        }
    }

    /** Отменяет последнее ещё не отменённое действие. Возвращает запись журнала или null, если отменять нечего. */
    @Synchronized fun undo(): HistoryEntry? {
        val idx = history.indexOfLast { !it.reverted && it.action in setOf("create", "update", "reschedule", "status", "delete", "done") }
        if (idx < 0) return null
        val e = history[idx]
        val now = System.currentTimeMillis()
        when (e.action) {
            "create" -> items.removeAll { it.id == e.itemId }
            "delete" -> {
                val b = e.before
                if (b != null && items.none { it.id == e.itemId }) items.add(itemFromJson(b))
            }
            "update", "reschedule", "status" -> {
                val i = items.indexOfFirst { it.id == e.itemId }
                val b = e.before
                if (i >= 0 && b != null) {
                    val cur = items[i]
                    items[i] = itemFromJson(b).copy(doneDates = cur.doneDates, createdAt = cur.createdAt, updatedAt = now)
                }
            }
            "done" -> {
                val parts = e.detail?.split(":")
                val i = items.indexOfFirst { it.id == e.itemId }
                if (parts != null && parts.size == 2 && i >= 0) {
                    val wasDone = parts[1] == "true"
                    val cur = items[i]
                    items[i] = cur.copy(
                        doneDates = if (wasDone) cur.doneDates - parts[0] else cur.doneDates + parts[0],
                        status = statusAfterDone(cur, !wasDone),
                        updatedAt = now
                    )
                }
            }
        }
        history[idx] = e.copy(reverted = true)
        persist()
        return e
    }

    // ---------- резервная копия ----------

    /** Копия данных; settings (если передан) кладётся в файл отдельным разделом. */
    @Synchronized fun exportJson(settings: JSONObject? = null): String =
        snapshot().apply { if (settings != null) put("settings", settings) }.toString(2)

    /** Проверяет файл копии, ничего не меняя. Возвращает число записей или null, если это не копия Jarvis. */
    fun previewImport(text: String): Int? = runCatching {
        val root = JSONObject(text)
        checked(root).first.size
    }.getOrNull()

    private fun checked(root:JSONObject):Pair<MutableList<Item>,MutableList<HistoryEntry>> {
        require(root.getInt("version") in 1..SCHEMA)
        if(root.has("settings")) SettingsBackup.validate(root.getJSONObject("settings"))
        val pair=readRoot(root)
        val ids=hashSetOf<String>()
        for(x in pair.first){
            require(x.id.isNotBlank() && ids.add(x.id))
            require((x.intervalDays?:1)>0 && x.repeatDays.all{it in 1..7})
            for(time in listOfNotNull(x.time,x.remindAt)){
                require(time.length==5)
                java.time.LocalTime.parse(time)
            }
            x.date?.let { LocalDate.parse(it) }
        }
        return pair
    }

    @Synchronized fun importJson(text: String): Result<Int> = runCatching {
        val (newItems,newHistory)=checked(JSONObject(text))
        Maintenance.save(ctx,this,"import")
        val prevItems=items
        val prevHistory=history
        items = newItems
        history = newHistory
        log("import", null, null, null, "${newItems.size}", "user")
        try { persist(strict=true) } catch(e:Exception) {
            items=prevItems
            history=prevHistory
            throw e
        }
        items.size
    }

    // ---------- хранение ----------

    private fun load() {
        val text = try {
            if (file.baseFile.exists()) String(file.readFully(), Charsets.UTF_8) else null
        } catch (e: Exception) { null }

        if (text != null) {
            val ok = runCatching {
                val (its, hs) = readRoot(JSONObject(text))
                items = its
                history = hs
                true
            }.getOrDefault(false)
            if (ok) return
            // файл повреждён: сохраняем его рядом для ручного разбора
            runCatching { File(ctx.filesDir, "jarvis_data.corrupt.json").writeText(text) }
        }
        migrateFromPrefs()
    }

    /** Первый запуск после обновления: забираем данные из старого хранилища (оно остаётся нетронутым). */
    private fun migrateFromPrefs() {
        val prefs = ctx.getSharedPreferences("habits", Context.MODE_PRIVATE)
        val raw = prefs.getString("items", null) ?: prefs.getString("list", null)
        items = if (raw != null) {
            runCatching {
                val a = JSONArray(raw)
                (0 until a.length()).map { itemFromJson(a.getJSONObject(it)) }.toMutableList()
            }.getOrDefault(defaults())
        } else defaults()
        history = mutableListOf()
        persist()
    }

    private var batchDepth=0
    private var dirty=false
    @Synchronized fun batch(block:()->Unit) {
        batchDepth++
        try { block() } finally {
            batchDepth--
            if(batchDepth==0 && dirty){dirty=false;persist()}
        }
    }

    private fun persist(strict:Boolean=false) {
        if(batchDepth>0){dirty=true;return}
        val out = file.startWrite()
        try {
            out.write(snapshot().toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            Journal.record(ctx,"Запись",e)
            if(strict)throw e
        }
        // после каждого изменения обновляем виджет (пока идёт загрузка, не трогаем)
        if (ready) {
            if(prefs(ctx).contains(Rules.KEY))runCatching{Engine.schedule(ctx)}
            runCatching { TodayWidget.refresh(ctx) }
            runCatching { TodayCard.refresh(ctx) }
        }
    }

    private fun snapshot() = JSONObject().apply {
        put("version", SCHEMA)
        put("exportedAt", System.currentTimeMillis())
        put("items", JSONArray().also { a -> items.forEach { a.put(it.toJson()) } })
        put("history", JSONArray().also { a -> history.forEach { a.put(entryToJson(it)) } })
    }

    private fun readRoot(root: JSONObject): Pair<MutableList<Item>, MutableList<HistoryEntry>> {
        val a = root.getJSONArray("items")
        val its = (0 until a.length()).map { itemFromJson(a.getJSONObject(it)) }.toMutableList()
        val h = root.optJSONArray("history") ?: JSONArray()
        val hs = (0 until h.length()).map { entryFromJson(h.getJSONObject(it)) }.toMutableList()
        return its to hs
    }

    private fun log(action: String, item: Item?, before: JSONObject?, after: JSONObject?, detail: String?, source: String) {
        history.add(
            HistoryEntry(
                System.currentTimeMillis(), action, item?.id ?: "", item?.title ?: "",
                before, after, detail, source
            )
        )
        if (history.size > MAX_HISTORY) history = history.takeLast(MAX_HISTORY).toMutableList()
    }

    private fun entryToJson(e: HistoryEntry) = JSONObject().apply {
        put("t", e.time)
        put("a", e.action)
        put("id", e.itemId)
        put("title", e.title)
        put("b", e.before ?: JSONObject.NULL)
        put("af", e.after ?: JSONObject.NULL)
        put("d", e.detail ?: JSONObject.NULL)
        put("s", e.source)
        put("r", e.reverted)
    }

    private fun entryFromJson(o: JSONObject) = HistoryEntry(
        time = o.getLong("t"),
        action = o.getString("a"),
        itemId = o.optString("id", ""),
        title = o.optString("title", ""),
        before = o.optJSONObject("b"),
        after = o.optJSONObject("af"),
        detail = if (o.isNull("d")) null else o.getString("d"),
        source = o.optString("s", "user"),
        reverted = o.optBoolean("r", false),
    )

    private fun defaults(): MutableList<Item> = mutableListOf(
        Item("sleep", title = "Отбой", time = "23:00"),
        Item("wake", title = "Подъём", time = "07:00"),
        Item("study", title = "Учёба", time = "18:00"),
        Item("read", title = "Чтение", time = "21:00"),
        Item("workout", title = "Тренировка", time = "17:00"),
    )
}
