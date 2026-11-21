package com.nikita.habits

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import java.time.LocalDate
import java.time.LocalTime

/** Дела на сегодня, которые ещё актуальны: с отметкой невыполненные и фиксированные, которые не закончились. */
fun relevantToday(all: List<Item>): List<Item> {
    val today = LocalDate.now()
    val nowMin = LocalTime.now().let { it.hour * 60 + it.minute }
    return itemsOnDay(all, today, today)
        .filter { x -> if (x.needsCheck) !x.isDone(today) else (x.endMin() ?: Int.MAX_VALUE) > nowMin }
        .sortedWith(compareBy<Item>({ it.startMin() == null }, { it.startMin() }))
}

/**
 * Необязательная закреплённая карточка «Сегодня» в стиле медиаплеера:
 * стрелки листают дела, кнопки отмечают и переносят. Включается в настройках.
 */
object TodayCard {
    private const val CHANNEL = "today_card"
    private const val ID = 424242

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("card", Context.MODE_PRIVATE)

    fun isEnabled(ctx: Context) = prefs(ctx).getBoolean("on", false)

    fun setEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("on", on).apply()
        refresh(ctx)
    }

    fun move(ctx: Context, delta: Int) {
        prefs(ctx).edit().putInt("idx", prefs(ctx).getInt("idx", 0) + delta).apply()
        refresh(ctx)
    }

    fun refresh(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (!isEnabled(ctx)) { nm.cancel(ID); return }
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Карточка «Сегодня»", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val b = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(open)

        val list = relevantToday(ItemRepository.get(ctx).all())
        if (list.isEmpty()) {
            b.setContentTitle("На сегодня всё").setContentText("Дел больше нет")
            nm.notify(ID, b.build())
            return
        }

        val n = list.size
        val idx = ((prefs(ctx).getInt("idx", 0) % n) + n) % n
        prefs(ctx).edit().putInt("idx", idx).apply()
        val x = list[idx]

        fun action(res: Int, label: String, act: String, id: String): Notification.Action =
            Notification.Action.Builder(
                Icon.createWithResource(ctx, res), label, Reminders.actionIntent(ctx, act, id)
            ).build()

        val acts = mutableListOf<Notification.Action>()
        val compact = mutableListOf<Int>()
        acts.add(action(R.drawable.ic_prev, "Назад", Reminders.ACTION_PREV, "-")); compact.add(acts.lastIndex)
        if (x.needsCheck) {
            acts.add(action(R.drawable.ic_check, "Готово", Reminders.ACTION_DONE, x.id)); compact.add(acts.lastIndex)
        }
        acts.add(action(R.drawable.ic_next, "Дальше", Reminders.ACTION_NEXT, "-")); compact.add(acts.lastIndex)
        val oneOff = x.type == ItemType.TASK || (x.type == ItemType.EVENT && x.repeatDays.isEmpty())
        if (x.needsCheck && oneOff) {
            acts.add(action(R.drawable.ic_tomorrow, "Завтра", Reminders.ACTION_TOMORROW, x.id))
        }

        val line = listOfNotNull(
            x.time,
            x.durationMin?.let { "до ${minToHhmm(x.endMin() ?: 0)}" },
            if (x.needsCheck) null else "фиксированное"
        ).joinToString(" · ")

        b.setContentTitle(x.title)
            .setContentText(line.ifBlank { "в течение дня" })
            .setSubText("${idx + 1} из $n")
            .setStyle(Notification.MediaStyle().setShowActionsInCompactView(*compact.toIntArray()))
        acts.forEach { b.addAction(it) }
        nm.notify(ID, b.build())
    }
}
