package com.nikita.habits

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

object Brief {
    fun schedule(ctx: Context) {
        set(ctx, "morning", GigaPrefs.briefTime(ctx, "morning"))
        set(ctx, "evening", GigaPrefs.briefTime(ctx, "evening"))
    }

    private fun set(ctx: Context, kind: String, time: LocalTime) {
        var at = LocalDate.now().atTime(time)
        if (!at.isAfter(LocalDateTime.now())) at = at.plusDays(1)
        val p = PendingIntent.getBroadcast(
            ctx, kind.hashCode(),
            Intent(ctx, BriefReceiver::class.java).putExtra("kind", kind),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val am = ctx.getSystemService(AlarmManager::class.java)
        if (!GigaPrefs.briefEnabled(ctx, kind)) {
            am.cancel(p)
            return
        }
        am.setAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), p
        )
    }

    fun show(ctx: Context, kind: String) {
        val all = ItemRepository.get(ctx).all()
        val today = LocalDate.now()
        val morning = kind == "morning"
        val day = if (morning) today else today.plusDays(1)
        val plan = dayEntries(all, day, today)
        val lines = mutableListOf<String>()
        if (!morning) {
            val check = dayEntries(all, today, today).filter { !it.continued && it.item.needsCheck }
            lines.add("Сделано ${check.count { it.done }} из ${check.size}")
            lines.add("Завтра:")
        }
        if (plan.isEmpty()) lines.add("Дел нет")
        plan.take(5).forEach { lines.add((it.timeLabel + " " + it.item.title).trim()) }
        if (plan.size > 5) lines.add("и ещё ${plan.size - 5}")
        freeGaps(plan).mapNotNull { gap ->
            val now = LocalTime.now()
            val from = if (morning) maxOf(gap.from, now.hour * 60 + now.minute) else gap.from
            if (gap.to - from >= 30) Gap(from, gap.to) else null
        }.maxByOrNull { it.to - it.from }?.let {
            lines.add("Свободно ${minToHhmm(it.from)}–${minToHhmm(it.to)}")
        }
        val jarvis=Modules.enabled(ctx,Screen.Smart)
        if(morning && jarvis && prefs(ctx).getString("briefTips","off")=="on" && all.isNotEmpty()){
            val week=analytics(all,7)
            if(week.scheduledTotal>0 || week.tasksOverdue>0)lines.add(advice(all))
        }
        if(jarvis && ctx.trait(Trait.Initiative)>0 && Modes.effective(ctx)!=Mode.QUIET){
            val suggestion=suggestNow(all,LocalDateTime.now(),ctx.trait(Trait.Initiative),Insights.list(ctx,ItemRepository.get(ctx)))
            if(suggestion!=null)lines.add(suggestion.text)
        }
        if(jarvis && prefs(ctx).getString("briefVoice","off")=="on" && !Microphone.manual){
            val intro=if(morning)"Доброе утро. " else "Итоги дня. "
            Speaker.say(ctx,intro+lines.joinToString(". "){it.trimEnd('.',':')},ttlMs=60000L)
        }
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("brief", "Сводки", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        nm.notify(
            if (morning) 424243 else 424244,
            Notification.Builder(ctx, "brief")
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(if (morning) "План на день" else "Итоги дня")
                .setContentText(lines.first())
                .setStyle(Notification.BigTextStyle().bigText(lines.joinToString("\n")))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        )
    }
}

class BriefReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val kind = intent.getStringExtra("kind") ?: return
        if (kind != "morning" && kind != "evening") return
        Brief.schedule(ctx)
        if (GigaPrefs.briefEnabled(ctx, kind)) Brief.show(ctx, kind)
    }
}