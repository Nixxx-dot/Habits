package com.nikita.habits

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.app.Notification
import java.time.LocalDateTime
import java.time.ZoneId

object Reminders {
    const val CHANNEL = "habits"

    fun scheduleAll(ctx: Context, habits: List<Habit>) = habits.forEach { schedule(ctx, it) }

    fun schedule(ctx: Context, h: Habit) {
        val t = h.time ?: return
        val (hh, mm) = t.split(":").map { it.toInt() }
        var at = LocalDateTime.now().withHour(hh).withMinute(mm).withSecond(0).withNano(0)
        if (!at.isAfter(LocalDateTime.now())) at = at.plusDays(1)
        val millis = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        ctx.getSystemService(AlarmManager::class.java)
            .setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pending(ctx, h))
    }

    fun cancel(ctx: Context, h: Habit) {
        ctx.getSystemService(AlarmManager::class.java).cancel(pending(ctx, h))
    }

    private fun pending(ctx: Context, h: Habit): PendingIntent {
        val i = Intent(ctx, ReminderReceiver::class.java)
            .putExtra("id", h.id).putExtra("title", h.title)
        return PendingIntent.getBroadcast(
            ctx, h.id.hashCode(), i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(Reminders.CHANNEL, "Напоминания", NotificationManager.IMPORTANCE_HIGH)
        )
        val title = intent.getStringExtra("title") ?: "Привычка"
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(ctx, Reminders.CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText("Пора. Отметь, когда сделаешь.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify(intent.getStringExtra("id").hashCode(), n)

        // запланировать на завтра
        val id = intent.getStringExtra("id")
        HabitStore(ctx).load().firstOrNull { it.id == id }?.let { Reminders.schedule(ctx, it) }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Reminders.scheduleAll(ctx, HabitStore(ctx).load())
    }
}
