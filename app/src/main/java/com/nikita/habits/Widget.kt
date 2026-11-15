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

/** Виджет «Сегодня»: ближайшие невыполненные дела, квадратик слева отмечает дело выполненным. */
object TodayWidget {
    private val rows = intArrayOf(R.id.w_row1, R.id.w_row2, R.id.w_row3, R.id.w_row4, R.id.w_row5)
    private val chks = intArrayOf(R.id.w_chk1, R.id.w_chk2, R.id.w_chk3, R.id.w_chk4, R.id.w_chk5)
    private val txts = intArrayOf(R.id.w_txt1, R.id.w_txt2, R.id.w_txt3, R.id.w_txt4, R.id.w_txt5)

    fun build(ctx: Context): RemoteViews {
        val today = LocalDate.now()
        val todays = itemsOnDay(ItemRepository.get(ctx).all(), today, today)
        val done = todays.count { it.isDone() }
        val pending = todays.filter { !it.isDone() }
            .sortedWith(compareBy<Item>({ it.startMin() == null }, { it.startMin() }))

        val v = RemoteViews(ctx.packageName, R.layout.widget_today)
        v.setTextViewText(R.id.w_title, "Сегодня  $done/${todays.size}")
        for (i in rows.indices) {
            val x = pending.getOrNull(i)
            if (x == null) {
                v.setViewVisibility(rows[i], View.GONE)
            } else {
                v.setViewVisibility(rows[i], View.VISIBLE)
                v.setTextViewText(txts[i], (x.time?.let { "$it  " } ?: "") + x.title)
                v.setOnClickPendingIntent(chks[i], Reminders.actionIntent(ctx, Reminders.ACTION_DONE, x.id))
            }
        }
        v.setViewVisibility(R.id.w_empty, if (pending.isEmpty()) View.VISIBLE else View.GONE)
        v.setTextViewText(R.id.w_empty, if (todays.isEmpty()) "На сегодня пусто" else "Всё сделано")

        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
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
