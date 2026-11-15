package com.nikita.habits

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

object Reminders {
    const val CHANNEL = "habits"
    const val ACTION_DONE = "com.nikita.habits.action.DONE"
    const val ACTION_SNOOZE = "com.nikita.habits.action.SNOOZE"
    const val ACTION_TOMORROW = "com.nikita.habits.action.TOMORROW"
    private const val SNOOZE_MIN = 30

    fun scheduleAll(ctx: Context, items: List<Item>) = items.forEach { schedule(ctx, it) }

    /** Ближайший момент срабатывания с учётом дней недели, интервала или даты; null, если напоминать не нужно. */
    private fun nextTrigger(item: Item): Long? {
        val t = item.time ?: return null
        val (hh, mm) = t.split(":").map { it.toInt() }
        val now = LocalDateTime.now()
        var day = LocalDate.now()
        repeat(366) {
            if (item.occursOn(day)) {
                val at = day.atTime(hh, mm)
                if (at.isAfter(now)) return at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            }
            day = day.plusDays(1)
        }
        return null
    }

    private fun setAlarm(ctx: Context, at: Long, p: PendingIntent) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
        }
    }

    fun schedule(ctx: Context, item: Item) {
        val p = pending(ctx, item)
        val at = nextTrigger(item)
        if (at == null) ctx.getSystemService(AlarmManager::class.java).cancel(p) else setAlarm(ctx, at, p)
    }

    /** Повторное напоминание через несколько минут, расписание привычки не меняется. */
    fun snooze(ctx: Context, item: Item, minutes: Int = SNOOZE_MIN) {
        setAlarm(ctx, System.currentTimeMillis() + minutes * 60_000L, snoozePending(ctx, item.id))
    }

    fun cancel(ctx: Context, item: Item) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        am.cancel(pending(ctx, item))
        am.cancel(snoozePending(ctx, item.id))
    }

    private fun reminderIntent(ctx: Context, id: String) =
        Intent(ctx, ReminderReceiver::class.java).putExtra("id", id)

    private fun pending(ctx: Context, item: Item): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, item.id.hashCode(), reminderIntent(ctx, item.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun snoozePending(ctx: Context, id: String): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, ("snooze:$id").hashCode(), reminderIntent(ctx, id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    /** Кнопки уведомления и виджета: «Готово», «+30 мин», «Завтра». */
    fun actionIntent(ctx: Context, action: String, id: String): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, (action + id).hashCode(),
            Intent(ctx, ActionReceiver::class.java).setAction(action).putExtra("id", id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
}

@Suppress("DEPRECATION")
private fun notifAction(ctx: Context, label: String, action: String, id: String): Notification.Action =
    Notification.Action.Builder(0, label, Reminders.actionIntent(ctx, action, id)).build()

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getStringExtra("id") ?: return
        val item = ItemRepository.get(ctx).find(id) ?: return

        // если уже отмечено сегодня, не беспокоим
        if (!item.isDone()) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(Reminders.CHANNEL, "Напоминания", NotificationManager.IMPORTANCE_HIGH)
            )
            val open = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
            )
            val b = Notification.Builder(ctx, Reminders.CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(item.title)
                .setContentText(item.note.ifBlank { "Пора. Отметь, когда сделаешь." })
                .setContentIntent(open)
                .setAutoCancel(true)
                .addAction(notifAction(ctx, "Готово", Reminders.ACTION_DONE, id))
                .addAction(notifAction(ctx, "+30 мин", Reminders.ACTION_SNOOZE, id))
            val oneOff = item.type == ItemType.TASK || (item.type == ItemType.EVENT && item.repeatDays.isEmpty())
            if (oneOff) b.addAction(notifAction(ctx, "Завтра", Reminders.ACTION_TOMORROW, id))
            nm.notify(id.hashCode(), b.build())
        }
        Reminders.schedule(ctx, item)   // следующее срабатывание
    }
}

/** Обрабатывает кнопки уведомлений и виджета, не открывая приложение. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getStringExtra("id") ?: return
        val repo = ItemRepository.get(ctx)
        val item = repo.find(id)
        if (item != null) {
            when (intent.action) {
                Reminders.ACTION_DONE -> repo.setDone(id, LocalDate.now(), true)
                Reminders.ACTION_SNOOZE -> Reminders.snooze(ctx, item)
                Reminders.ACTION_TOMORROW -> {
                    repo.reschedule(id, LocalDate.now().plusDays(1).toString())
                    repo.find(id)?.let { Reminders.schedule(ctx, it) }
                }
            }
        }
        ctx.getSystemService(NotificationManager::class.java).cancel(id.hashCode())
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Reminders.scheduleAll(ctx, ItemRepository.get(ctx).all())
    }
}
