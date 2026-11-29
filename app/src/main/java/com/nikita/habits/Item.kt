package com.nikita.habits

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Четыре сущности ежедневника. */
enum class ItemType { EVENT, TASK, HABIT, GOAL }

/** Статус записи. ARCHIVED скрывает запись везде, кроме архива. */
enum class ItemStatus { ACTIVE, DONE, POSTPONED, ARCHIVED }

/**
 * Единая модель для всех сущностей.
 *  - EVENT: событие: разовое (date) или постоянное (repeatDays), + time
 *  - TASK:  задача со сроком (date), отмечается выполненной
 *  - HABIT: регулярная, repeatDays (1=пн .. 7=вс), пусто = каждый день
 *  - GOAL:  цель, к ней привязываются другие через goalId
 */
data class Item(
    val id: String,
    val type: ItemType = ItemType.HABIT,
    val title: String,
    val note: String = "",
    val time: String? = null,               // "HH:mm" или null
    val date: String? = null,               // ISO-дата для событий, задач, целей
    val repeatDays: Set<Int> = emptySet(),
    val doneDates: Set<String> = emptySet(),
    val goalId: String? = null,
    val status: ItemStatus = ItemStatus.ACTIVE,
    val priority: Int = 0,                  // 0 нет, 1 низкий, 2 средний, 3 высокий
    val category: String = "",
    val durationMin: Int? = null,
    val intervalDays: Int? = null,         // привычка «каждые N дней», отсчёт от date (или от даты создания)
    val needsCheck: Boolean = true,        // true: нужно сделать и отметить; false: фиксированное дело, просто стоит в расписании
    val remindMin: Int? = null,             // за сколько минут до начала напомнить: null обычное, -1 не напоминать, 0 в начале
    val remindAt: String? = null,           // «HH:mm»: напомнить в это время дня (работает и без времени начала)
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
) {
    /** Выпадает ли запись на день d по расписанию. */
    fun occursOn(d: LocalDate): Boolean {
        if (status == ItemStatus.ARCHIVED || status == ItemStatus.POSTPONED) return false
        return when (type) {
            ItemType.HABIT -> {
                val n = intervalDays
                if (n != null) {
                    val a = anchorDate()
                    !d.isBefore(a) && ChronoUnit.DAYS.between(a, d) % n == 0L
                } else {
                    repeatDays.isEmpty() || d.dayOfWeek.value in repeatDays
                }
            }
            ItemType.GOAL -> false
            ItemType.EVENT -> if (repeatDays.isNotEmpty()) d.dayOfWeek.value in repeatDays else date == d.toString()
            ItemType.TASK -> date == d.toString()
        }
    }

    /** Показывать ли на главном экране: плюс просроченные невыполненные задачи со сроком. */
    fun onToday(today: LocalDate): Boolean {
        if (status == ItemStatus.ARCHIVED || status == ItemStatus.POSTPONED) return false
        if (occursOn(today)) return true
        if (type == ItemType.TASK) {
            val dt = date ?: return false
            return dt < today.toString() && (doneDates.isEmpty() || isDone(today))
        }
        return false
    }

    /** Inbox: задача без срока, которую ещё не разложили по времени. */
    val inInbox: Boolean
        get() = type == ItemType.TASK && date == null && status == ItemStatus.ACTIVE

    /** Точка отсчёта для привычек с интервалом. */
    fun anchorDate(): LocalDate =
        date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: Instant.ofEpochMilli(createdAt).atZone(ZoneId.systemDefault()).toLocalDate()

    fun isDone(d: LocalDate = LocalDate.now()) = d.toString() in doneDates

    /** Серия подряд выполненных дней; дни, когда привычки нет по расписанию, пропускаются. */
    fun streak(): Int {
        val today = LocalDate.now()
        var day = today
        var n = 0
        repeat(730) {
            if (occursOn(day)) {
                if (isDone(day)) n++ else if (day != today) return n
            }
            day = day.minusDays(1)
        }
        return n
    }

    /** Последние n дней, от старого к сегодняшнему. */
    fun lastDays(n: Int): List<Boolean> =
        (n - 1 downTo 0).map { isDone(LocalDate.now().minusDays(it.toLong())) }
}

// ---------- JSON ----------

/** withDone = false для снимков в истории: история выполнения там не нужна и сильно раздувает файл. */
fun Item.toJson(withDone: Boolean = true): JSONObject = JSONObject().apply {
    put("id", id)
    put("type", type.name)
    put("title", title)
    put("note", note)
    put("time", time ?: JSONObject.NULL)
    put("date", date ?: JSONObject.NULL)
    put("days", JSONArray(repeatDays.map { it.toString() }))
    if (withDone) put("done", JSONArray(doneDates.toList()))
    put("goalId", goalId ?: JSONObject.NULL)
    put("status", status.name)
    put("priority", priority)
    put("category", category)
    put("duration", durationMin ?: JSONObject.NULL)
    put("interval", intervalDays ?: JSONObject.NULL)
    put("check", needsCheck)
    put("remind", remindMin ?: JSONObject.NULL)
    put("remindAt", remindAt ?: JSONObject.NULL)
    put("created", createdAt)
    put("updated", updatedAt)
}

/** Читает и новый формат, и записи из старых версий приложения (недостающие поля получают значения по умолчанию). */
fun itemFromJson(o: JSONObject): Item {
    fun str(k: String): String? = if (o.isNull(k)) null else o.getString(k)
    fun strings(k: String): List<String> =
        o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
    val created = o.optLong("created", System.currentTimeMillis())
    val t = runCatching { ItemType.valueOf(o.optString("type", "HABIT")) }.getOrDefault(ItemType.HABIT)
    return Item(
        id = o.getString("id"),
        type = t,
        title = o.getString("title"),
        note = o.optString("note", ""),
        time = str("time"),
        date = str("date"),
        repeatDays = strings("days").map { it.toInt() }.toSet(),
        doneDates = strings("done").toSet(),
        goalId = str("goalId"),
        status = runCatching { ItemStatus.valueOf(o.optString("status", "ACTIVE")) }.getOrDefault(ItemStatus.ACTIVE),
        priority = o.optInt("priority", 0),
        category = o.optString("category", ""),
        durationMin = if (o.isNull("duration")) null else o.getInt("duration"),
        intervalDays = if (o.isNull("interval")) null else o.getInt("interval"),
        // старые записи без признака: события считаем фиксированными, остальное с отметкой
        needsCheck = if (o.has("check")) o.getBoolean("check") else (t != ItemType.EVENT),
        remindMin = if (o.isNull("remind")) null else o.getInt("remind"),
        remindAt = str("remindAt"),
        createdAt = created,
        updatedAt = o.optLong("updated", created),
    )
}
