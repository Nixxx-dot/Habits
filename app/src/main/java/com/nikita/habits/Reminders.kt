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

    fun scheduleAll(ctx: Context, items: List<Item>) = items.forEach { schedule(ctx, it) }

    /** Ближайший момент срабатывания с учётом дней недели или даты; null, если напоминать не нужно. */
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

    fun schedule(ctx: Context, item: Item) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val p = pending(ctx, item)
        val at = nextTrigger(item)
        if (at == null) { am.cancel(p); return }
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
        }
    }

    fun cancel(ctx: Context, item: Item) {
        ctx.getSystemService(AlarmManager::class.java).cancel(pending(ctx, item))
    }

    private fun pending(ctx: Context, item: Item): PendingIntent {
        val i = Intent(ctx, ReminderReceiver::class.java).putExtra("id", item.id)
        return PendingIntent.getBroadcast(
            ctx, item.id.hashCode(), i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getStringExtra("id") ?: return
        val item = ItemStore(ctx).load().firstOrNull { it.id == id } ?: return

        // если уже отмечено сегодня, не беспокоим
        if (!item.isDone()) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(Reminders.CHANNEL, "Напоминания", NotificationManager.IMPORTANCE_HIGH)
            )
            val open = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
            )
            val n = Notification.Builder(ctx, Reminders.CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(item.title)
                .setContentText(item.note.ifBlank { "Пора. Отметь, когда сделаешь." })
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            nm.notify(id.hashCode(), n)
        }
        Reminders.schedule(ctx, item)   // следующее срабатывание
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Reminders.scheduleAll(ctx, ItemStore(ctx).load())
    }
}
