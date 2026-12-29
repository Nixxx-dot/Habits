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
    const val QUIET_CHANNEL = "habits_quiet"
    const val ACTION_DONE = "com.nikita.habits.action.DONE"
    const val ACTION_TOMORROW = "com.nikita.habits.action.TOMORROW"
    const val ACTION_PREV = "com.nikita.habits.action.PREV"
    const val ACTION_NEXT = "com.nikita.habits.action.NEXT"
    private const val LEAD_MIN = 10L   // фиксированные дела напоминают за 10 минут до начала

    fun scheduleAll(ctx: Context, items: List<Item>) = items.forEach { schedule(ctx, it) }

    /** За сколько минут до начала напоминать; для напоминания в точное время дня 0. */
    fun leadMinutes(item: Item): Long {
        val custom = item.remindMin
        return when {
            item.remindAt != null -> 0L
            custom != null -> custom.toLong().coerceAtLeast(0)
            item.needsCheck -> 0L
            else -> LEAD_MIN
        }
    }

    fun leadText(min: Int): String = when {
        min % 1440 == 0 -> "${min / 1440} дн"
        min % 60 == 0 -> "${min / 60} ч"
        else -> "$min мин"
    }

    /** Ближайший момент срабатывания; null, если напоминать не нужно. */
    private fun nextTrigger(item: Item): Pair<Long, LocalDate>? {
        if (item.remindMin == -1 || item.type==ItemType.GOAL || item.status==ItemStatus.ARCHIVED || item.status==ItemStatus.POSTPONED) return null
        val base = item.remindAt ?: item.time ?: return null
        val clock = runCatching { java.time.LocalTime.parse(base) }.getOrNull() ?: return null
        val lead = leadMinutes(item)
        val now = LocalDateTime.now()
        var day = LocalDate.now()
        if(item.type==ItemType.TASK || (item.type==ItemType.EVENT && item.repeatDays.isEmpty())){
            val date=runCatching{ LocalDate.parse(item.date) }.getOrNull() ?: return null
            val at=date.atTime(clock).minusMinutes(lead)
            return if(at.isAfter(now)) at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() to date else null
        }
        repeat(366) {
            if (item.occursOn(day)) {
                val at = day.atTime(clock).minusMinutes(lead)
                if (at.isAfter(now)) return at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() to day
            }
            day = day.plusDays(1)
        }
        return null
    }

    internal fun setAlarm(ctx: Context, at: Long, p: PendingIntent) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
            try { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p) }
            catch(e:SecurityException){ am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p) }
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
        }
    }

    fun schedule(ctx: Context, item: Item) {
        val trigger = nextTrigger(item)
        if (trigger == null) cancel(ctx, item)
        else setAlarm(ctx, trigger.first, pending(ctx, item, trigger.second))
    }

    fun cancel(ctx: Context, item: Item) {
        ctx.getSystemService(AlarmManager::class.java).cancel(pending(ctx, item))
    }

    private fun pending(ctx: Context, item: Item, origin: LocalDate? = null): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, item.id.hashCode(),
            Intent(ctx, ReminderReceiver::class.java).putExtra("id", item.id).putExtra("origin", origin?.toString()),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    /** Кнопки уведомлений, карточки и виджета. Для действий без записи id = "-". */
    fun actionIntent(ctx: Context, action: String, id: String, origin: LocalDate? = null): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, (action + id + (origin?.toString() ?: "")).hashCode(),
            Intent(ctx, ActionReceiver::class.java).setAction(action).putExtra("id", id)
                .putExtra("origin", origin?.toString()),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
}

@Suppress("DEPRECATION")
private fun notifAction(label: String, p: PendingIntent): Notification.Action =
    Notification.Action.Builder(0, label, p).build()

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getStringExtra("id") ?: return
        val item = ItemRepository.get(ctx).find(id) ?: return
        val origin = intent.getStringExtra("origin")?.let { LocalDate.parse(it) } ?: LocalDate.now()
        if (!(item.needsCheck && item.isDone(origin))) show(ctx, item, origin)
        else Awareness.recordReminder(ctx,item.id,"дело уже было отмечено")
        Reminders.schedule(ctx, item)   // следующее срабатывание
        TodayCard.refresh(ctx)
    }

    private fun show(ctx: Context, item: Item, origin: LocalDate) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(Reminders.CHANNEL, "Напоминания", NotificationManager.IMPORTANCE_HIGH)
        )
        nm.createNotificationChannel(
            NotificationChannel(Reminders.QUIET_CHANNEL, "Напоминания без звука", NotificationManager.IMPORTANCE_LOW)
        )
        // в тихом режиме (в том числе по «Не беспокоить» и ночью) уведомление приходит без звука и вибрации
        val channel = if (Modes.effective(ctx) == Mode.QUIET) Reminders.QUIET_CHANNEL else Reminders.CHANNEL
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val details = listOfNotNull(
            item.time,
            item.durationMin?.takeIf { item.time != null }?.let { "до ${item.endLabel()}" },
            item.category.takeIf { it.isNotBlank() }?.let { "#$it" }
        ).joinToString(" · ")
        val body = listOf(details, item.note).filter { it.isNotBlank() }.joinToString("\n")
        val lead = Reminders.leadMinutes(item)
        val early = lead > 0 && item.remindAt == null
        val title = if (early) "Скоро: ${item.title}" else item.title
        val short = when {
            early -> "Через ${Reminders.leadText(lead.toInt())} · ${item.time ?: ""}"
            item.needsCheck -> item.note.ifBlank { details.ifBlank { "Пора. Отметь, когда сделаешь." } }
            else -> "Напоминание · ${item.time ?: ""}".trim()
        }

        val b = Notification.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(short)
            .setStyle(Notification.BigTextStyle().bigText(if (body.isBlank()) short else body))
            .setSubText("4LIFE")
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .setAutoCancel(true)

        val oneOff = item.type == ItemType.TASK || (item.type == ItemType.EVENT && item.repeatDays.isEmpty())
        if (item.needsCheck) b.addAction(notifAction("Готово", Reminders.actionIntent(ctx, Reminders.ACTION_DONE, item.id, origin)))
        if (item.needsCheck && oneOff) {
            b.addAction(notifAction("Завтра", Reminders.actionIntent(ctx, Reminders.ACTION_TOMORROW, item.id)))
        }
        b.addAction(notifAction("Голосом в Jarvis", VoiceRequest.pendingIntent(ctx)))
        val why=when{
            !nm.areNotificationsEnabled()->"уведомления выключены"
            nm.getNotificationChannel(channel)?.importance==NotificationManager.IMPORTANCE_NONE->"канал отключён"
            !Modules.enabled(ctx,Screen.Smart)->"Jarvis выключен"
            !AiSettings(ctx).ttsEnabled->"озвучка отключена"
            !Modes.canSpeakProactively(ctx)->"режим не разрешал озвучку"
            AiSettings(ctx).headphonesOnly && !Speaker.headphonesConnected(ctx)->"не было наушников"
            else->"запрос на озвучку передан, воспроизведение не подтверждено"
        }
        try{
            nm.notify(item.id.hashCode(), b.build())
            Awareness.recordReminder(ctx,item.id,why)
        }catch(e:SecurityException){
            Awareness.recordReminder(ctx,item.id,"Android не разрешил показать уведомление")
        }
        // в фоновом режиме озвучиваем сами (в наушниках, по настройке)
        Speaker.say(
            ctx,
            if (early) "Скоро: ${item.title}. Через ${Reminders.leadText(lead.toInt())}."
            else item.title + (if (item.needsCheck) ". Пора." else "."),
            SpeechPriority.IMPORTANT, proactive = true
        )
    }
}

/** Кнопки уведомлений, закреплённой карточки и виджета: работают, не открывая приложение. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            Reminders.ACTION_PREV -> { TodayCard.move(ctx, -1); TodayWidget.refresh(ctx); return }
            Reminders.ACTION_NEXT -> { TodayCard.move(ctx, 1); return }
        }
        val id = intent.getStringExtra("id") ?: return
        val repo = ItemRepository.get(ctx)
        val item = repo.find(id)
        if (item != null) {
            when (intent.action) {
                Reminders.ACTION_DONE -> repo.setDone(id, intent.getStringExtra("origin")?.let { LocalDate.parse(it) } ?: LocalDate.now(), true)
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
        TodayCard.refresh(ctx)
        Brief.schedule(ctx)
        Engine.schedule(ctx)
    }
}
