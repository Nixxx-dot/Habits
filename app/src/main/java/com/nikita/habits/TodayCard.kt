package com.nikita.habits

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

object TodayCard {
    private const val CHANNEL = "today_card"
    private const val ID = 424242

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("card", Context.MODE_PRIVATE)

    fun isEnabled(ctx: Context) = prefs(ctx).getBoolean("on", false)

    fun setEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("on", on).apply()
        refresh(ctx)
    }

    /** Листания больше нет; этот вызов служит таймером обновления карточки. */
    fun move(ctx: Context, delta: Int) = refresh(ctx)

    fun refresh(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (!isEnabled(ctx)) { nm.cancel(ID); return }
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Карточка «Сегодня»", NotificationManager.IMPORTANCE_LOW)
        )
        val all = ItemRepository.get(ctx).all()
        val today = LocalDate.now()
        val now = LocalTime.now().let { it.hour * 60 + it.minute }
        val timed = dayEntries(all, today, today).filter { it.start != null }
        val current = timed.lastOrNull { it.activeAt(now) }
        val shown = current ?: timed.lastOrNull { it.start!! <= now }
        val next = timed.firstOrNull { it.start!! > now }

        val v = RemoteViews(ctx.packageName, R.layout.card_today)
        val label = if (current != null) "СЕЙЧАС" else if (shown != null) "БЫЛО" else "СЕГОДНЯ"
        v.setTextViewText(R.id.c_time, listOfNotNull(label, shown?.timeLabel).joinToString(" · "))
        v.setTextViewText(R.id.c_title, shown?.item?.title ?: if (next != null) "Свободно" else "На сегодня всё")
        v.setTextViewText(R.id.c_next, next?.let { "дальше ${it.timeLabel} ${it.item.title}" } ?: "")
        if (shown != null && shown.item.needsCheck) {
            val done = shown.done
            v.setViewVisibility(R.id.c_check, View.VISIBLE)
            v.setTextViewText(R.id.c_check, if (done) "■" else "□")
            if (!done) v.setOnClickPendingIntent(R.id.c_check, Reminders.actionIntent(ctx, Reminders.ACTION_DONE, shown.item.id, shown.origin))
        } else {
            v.setViewVisibility(R.id.c_check, View.GONE)
        }

        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        nm.notify(
            ID,
            Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(open)
                .setStyle(Notification.DecoratedCustomViewStyle())
                .setCustomContentView(v)
                .setCustomBigContentView(v)
                .build()
        )

        // обновить в начале или конце ближайшего дела, иначе после полуночи
        val edge = timed.flatMap { listOf(it.start!!, it.end!!) }
            .filter { it > now && it < 1440 }.minOrNull()
        val at = if (edge != null) today.atTime(edge / 60, edge % 60) else today.plusDays(1).atStartOfDay()
        ctx.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
            AlarmManager.RTC, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
            Reminders.actionIntent(ctx, Reminders.ACTION_PREV, "-")
        )
    }
}