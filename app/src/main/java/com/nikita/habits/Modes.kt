package com.nikita.habits

import android.app.NotificationManager
import android.content.Context
import java.time.LocalTime

/** Режимы работы ассистента. Выбор хранится вместе с остальными настройками (попадает в резервную копию). */
enum class Mode(val label: String, val short: String, val description: String) {
    ACTIVE("Активный", "актив", "Говорит вслух только в ответ на твои реплики. Напоминания приходят обычными уведомлениями."),
    BACKGROUND("Фоновый", "фон", "Сам озвучивает важное, например напоминания, если подключены наушники. Брифинги и сводки появятся в следующих обновлениях."),
    QUIET("Тихий", "тихо", "Ничего не озвучивает сам, уведомления приходят без звука и вибрации. Диалог голосом по твоей инициативе работает."),
}

object Modes {
    private fun p(ctx: Context) = ctx.getSharedPreferences("ai", Context.MODE_PRIVATE)

    fun selected(ctx: Context): Mode =
        runCatching { Mode.valueOf(p(ctx).getString("mode", "ACTIVE") ?: "ACTIVE") }.getOrDefault(Mode.ACTIVE)

    fun set(ctx: Context, m: Mode) { p(ctx).edit().putString("mode", m.name).apply() }

    fun next(m: Mode): Mode = Mode.values()[(m.ordinal + 1) % Mode.values().size]

    fun respectDnd(ctx: Context) = p(ctx).getBoolean("respect_dnd", true)
    fun setRespectDnd(ctx: Context, v: Boolean) { p(ctx).edit().putBoolean("respect_dnd", v).apply() }

    fun quietHoursOn(ctx: Context) = p(ctx).getBoolean("quiet_on", false)
    fun quietFrom(ctx: Context) = p(ctx).getString("quiet_from", "23:00") ?: "23:00"
    fun quietTo(ctx: Context) = p(ctx).getString("quiet_to", "07:00") ?: "07:00"
    fun setQuietHoursOn(ctx: Context, v: Boolean) { p(ctx).edit().putBoolean("quiet_on", v).apply() }
    fun setQuietFrom(ctx: Context, v: String) { p(ctx).edit().putString("quiet_from", v).apply() }
    fun setQuietTo(ctx: Context, v: String) { p(ctx).edit().putString("quiet_to", v).apply() }

    private fun minutes(t: String) = t.substring(0, 2).toInt() * 60 + t.substring(3, 5).toInt()

    private fun inQuietHours(ctx: Context): Boolean {
        val now = LocalTime.now().let { it.hour * 60 + it.minute }
        val from = minutes(quietFrom(ctx))
        val to = minutes(quietTo(ctx))
        return if (from <= to) now in from until to else now >= from || now < to
    }

    /** Режим с учётом «Не беспокоить» и ночных часов: в них всегда тихий. */
    fun effective(ctx: Context): Mode {
        if (respectDnd(ctx)) {
            val f = ctx.getSystemService(NotificationManager::class.java).currentInterruptionFilter
            if (f != NotificationManager.INTERRUPTION_FILTER_ALL && f != NotificationManager.INTERRUPTION_FILTER_UNKNOWN) return Mode.QUIET
        }
        if (quietHoursOn(ctx) && inQuietHours(ctx)) return Mode.QUIET
        return selected(ctx)
    }

    /** Можно ли озвучивать самому, без запроса хозяина. Ответы на его реплики этим не ограничиваются. */
    fun canSpeakProactively(ctx: Context): Boolean = effective(ctx) == Mode.BACKGROUND
}
