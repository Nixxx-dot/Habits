package com.nikita.habits

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import java.time.LocalDate

/** Виджет «Сегодня»: ближайшие дела, квадратик слева отмечает дело выполненным (у фиксированных дел его нет). */
object TodayWidget {
    private val rows = intArrayOf(R.id.w_row1, R.id.w_row2, R.id.w_row3, R.id.w_row4, R.id.w_row5)
    private val chks = intArrayOf(R.id.w_chk1, R.id.w_chk2, R.id.w_chk3, R.id.w_chk4, R.id.w_chk5)
    private val txts = intArrayOf(R.id.w_txt1, R.id.w_txt2, R.id.w_txt3, R.id.w_txt4, R.id.w_txt5)

    fun build(ctx: Context): RemoteViews {
        val all = ItemRepository.get(ctx).all()
        val today = LocalDate.now()
        val todays = dayEntries(all, today, today)
        val checkable = todays.filter { !it.continued && it.item.needsCheck }
        val done = checkable.count { it.done }
        val now = java.time.LocalTime.now().let { it.hour * 60 + it.minute }
        val list = todays.filter {
            if (it.item.needsCheck) !it.done && (!it.continued || it.activeAt(now))
            else (it.end ?: Int.MAX_VALUE) > now
        }.sortedByDescending { it.activeAt(now) }

        val v = RemoteViews(ctx.packageName, R.layout.widget_today)
        v.setTextViewText(R.id.w_title, "Сегодня  $done/${checkable.size}")
        for (i in rows.indices) {
            val x = list.getOrNull(i)
            if (x == null) {
                v.setViewVisibility(rows[i], View.GONE)
            } else {
                v.setViewVisibility(rows[i], View.VISIBLE)
                v.setTextViewText(txts[i], (x.timeLabel + "  " + x.item.title).trim())
                if (x.item.needsCheck) {
                    v.setViewVisibility(chks[i], View.VISIBLE)
                    v.setOnClickPendingIntent(chks[i], Reminders.actionIntent(ctx, Reminders.ACTION_DONE, x.item.id, x.origin))
                } else {
                    v.setViewVisibility(chks[i], View.INVISIBLE)
                }
            }
        }
        v.setViewVisibility(R.id.w_empty, if (list.isEmpty()) View.VISIBLE else View.GONE)
        v.setTextViewText(R.id.w_empty, if (todays.isEmpty()) "На сегодня пусто" else "Всё сделано")

        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        v.setOnClickPendingIntent(R.id.w_voice, VoiceRequest.pendingIntent(ctx))
        v.setOnClickPendingIntent(R.id.w_add, AddRequest.pendingIntent(ctx))
        v.setOnClickPendingIntent(R.id.w_root, open)
        return v
    }

    /** Обновляет все размещённые виджеты. Вызывается при каждом изменении данных. */
    fun refresh(ctx: Context) {
        val mgr = AppWidgetManager.getInstance(ctx)
        val ids = mgr.getAppWidgetIds(ComponentName(ctx, TodayWidgetProvider::class.java))
        if (ids.isEmpty()) return
        val views = build(ctx)
        ids.forEach { mgr.updateAppWidget(it, views) }
    }
}

class TodayWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { appWidgetManager.updateAppWidget(it, TodayWidget.build(context)) }
    }
}
