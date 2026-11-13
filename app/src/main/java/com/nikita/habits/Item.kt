package com.nikita.habits

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** Четыре сущности ежедневника. Сейчас в интерфейсе создаются только привычки. */
enum class ItemType { EVENT, TASK, HABIT, GOAL }

/**
 * Единая модель для всех сущностей.
 *  - EVENT: событие: разовое (date) или постоянное (repeatDays), + time
 *  - TASK:  задача с дедлайном, date (+ time), отмечается выполненной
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
) {
    /** Выпадает ли запись на день d по расписанию. */
    fun occursOn(d: LocalDate): Boolean = when (type) {
        ItemType.HABIT -> repeatDays.isEmpty() || d.dayOfWeek.value in repeatDays
        ItemType.GOAL -> false
        // событие: либо по дням недели (постоянное), либо в конкретную дату (разовое)
        ItemType.EVENT -> if (repeatDays.isNotEmpty()) d.dayOfWeek.value in repeatDays else date == d.toString()
        ItemType.TASK -> date == d.toString()
    }

    /** Показывать ли на главном экране: плюс просроченные и бессрочные невыполненные задачи. */
    fun onToday(today: LocalDate): Boolean {
        if (occursOn(today)) return true
        if (type == ItemType.TASK) {
            val open = doneDates.isEmpty() || isDone(today)
            val dt = date
            val due = dt == null || dt < today.toString()
            return open && due
        }
        return false
    }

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

class ItemStore(context: Context) {
    private val prefs = context.getSharedPreferences("habits", Context.MODE_PRIVATE)

    fun load(): List<Item> {
        // новый формат, иначе старый список привычек (миграция), иначе стартовый набор
        val raw = prefs.getString("items", null) ?: prefs.getString("list", null)
        if (raw == null) return defaults().also { save(it) }
        val arr = JSONArray(raw)
        return (0 until arr.length()).map { parse(arr.getJSONObject(it)) }
    }

    fun save(list: List<Item>) {
        val arr = JSONArray()
        list.forEach { arr.put(toJson(it)) }
        prefs.edit().putString("items", arr.toString()).apply()
    }

    private fun parse(o: JSONObject): Item {
        fun str(k: String): String? = if (o.isNull(k)) null else o.getString(k)
        fun strings(k: String): List<String> =
            o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
        return Item(
            id = o.getString("id"),
            type = runCatching { ItemType.valueOf(o.optString("type", "HABIT")) }.getOrDefault(ItemType.HABIT),
            title = o.getString("title"),
            note = o.optString("note", ""),
            time = str("time"),
            date = str("date"),
            repeatDays = strings("days").map { it.toInt() }.toSet(),
            doneDates = strings("done").toSet(),
            goalId = str("goalId"),
        )
    }

    private fun toJson(i: Item) = JSONObject().apply {
        put("id", i.id)
        put("type", i.type.name)
        put("title", i.title)
        put("note", i.note)
        put("time", i.time ?: JSONObject.NULL)
        put("date", i.date ?: JSONObject.NULL)
        put("days", JSONArray(i.repeatDays.map { it.toString() }))
        put("done", JSONArray(i.doneDates.toList()))
        put("goalId", i.goalId ?: JSONObject.NULL)
    }

    private fun defaults() = listOf(
        Item("sleep", title = "Отбой", time = "23:00"),
        Item("wake", title = "Подъём", time = "07:00"),
        Item("study", title = "Учёба", time = "18:00"),
        Item("read", title = "Чтение", time = "21:00"),
        Item("workout", title = "Тренировка", time = "17:00"),
    )
}
