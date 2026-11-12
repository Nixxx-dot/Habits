package com.nikita.habits
 
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
 
data class Habit(
    val id: String,
    val title: String,
    val time: String?,              // "HH:mm" или null, если без напоминания
    val doneDates: Set<String> = emptySet()
) {
    fun isDoneToday() = LocalDate.now().toString() in doneDates
 
    fun streak(): Int {
        var day = LocalDate.now()
        if (day.toString() !in doneDates) day = day.minusDays(1)
        var n = 0
        while (day.toString() in doneDates) { n++; day = day.minusDays(1) }
        return n
    }
 
    /** Последние n дней, от старого к сегодняшнему. */
    fun lastDays(n: Int): List<Boolean> =
        (n - 1 downTo 0).map { LocalDate.now().minusDays(it.toLong()).toString() in doneDates }
}
 
class HabitStore(context: Context) {
    private val prefs = context.getSharedPreferences("habits", Context.MODE_PRIVATE)
 
    fun load(): List<Habit> {
        val raw = prefs.getString("list", null) ?: return defaults().also { save(it) }
        val arr = JSONArray(raw)
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            val dates = o.getJSONArray("done")
            Habit(
                id = o.getString("id"),
                title = o.getString("title"),
                time = if (o.isNull("time")) null else o.getString("time"),
                doneDates = (0 until dates.length()).map { i -> dates.getString(i) }.toSet()
            )
        }
    }
 
    fun save(list: List<Habit>) {
        val arr = JSONArray()
        list.forEach { h ->
            arr.put(JSONObject().apply {
                put("id", h.id)
                put("title", h.title)
                put("time", h.time ?: JSONObject.NULL)
                put("done", JSONArray(h.doneDates.toList()))
            })
        }
        prefs.edit().putString("list", arr.toString()).apply()
    }
 
    private fun defaults() = listOf(
        Habit("sleep", "Отбой", "23:00"),
        Habit("wake", "Подъём", "07:00"),
        Habit("study", "Учёба", "18:00"),
        Habit("read", "Чтение", "21:00"),
        Habit("workout", "Тренировка", "17:00"),
    )
}
