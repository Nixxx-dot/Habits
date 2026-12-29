package com.nikita.habits

import android.content.Context
import com.nikita.habits.jarvis.JarvisCommands
import org.json.JSONObject
import java.time.*

internal data class PlanRequest(val tomorrow:Boolean,val recover:Boolean,val preview:Boolean)
internal fun planRequest(input:String):PlanRequest? {
    val t=JarvisCommands.normalize(input)
    if(t in setOf("предложи план","предложи план на сегодня","предложи план на завтра"))
        return PlanRequest(t.endsWith("завтра"),!t.endsWith("завтра"),true)
    if(t in setOf("распланируй день","распланируй завтра","распланируй сегодня","распланируй завтрашний день","распланируй мне завтрашний день"))
        return PlanRequest(t.contains("завтра"),false,false)
    if(t in setOf("перестрой день","восстанови день","перепланируй день","перестрой мой день") ||
       t.matches(Regex("""я проспал[аи]?( на .{1,20}(час|часа|часов|минут|минуты))?( (разберись с расписанием|перестрой день))?""")))
        return PlanRequest(false,true,false)
    return null
}

internal data class Draft(val snapshot:List<Item>,val date:LocalDate,val changes:List<Item>,
                          val left:Int,val made:LocalDateTime,val recovery:Boolean){
    fun valid(all:List<Item>,now:LocalDateTime):Boolean {
        if(snapshot!=all || made.toLocalDate()!=now.toLocalDate() || now.isBefore(made) || now>made.plusMinutes(10))return false
        return date>now.toLocalDate() || changes.all{(it.startMin()?:-1)>now.toLocalTime().toSecondOfDay()/60}
    }
    fun description():String=buildString{
        append(if(recovery)"Перестройка дня" else "План на ${dateShort(date.toString())}")
        append(". Встречи и привычки остаются на месте.")
        val old=snapshot.associateBy{it.id}
        for(item in changes){
            val before=old.getValue(item.id)
            val label=when{
                before.date==null->"Входящие"
                before.date!=date.toString()->dateShort(before.date)
                else ->before.time?:"Без времени"
            }
            append("\n${item.title} · $label → ${item.time}–${item.endLabel()}")
        }
        if(left>0)append("\nОсталось без места · $left")
    }
    fun spoken():String{
        val day=if(date==made.toLocalDate())"сегодня" else "завтра"
        val first=changes.take(3).joinToString(". "){"${it.title} в ${it.time}"}
        return "Предлагаю на $day. $first."+(if(changes.size>3)" И ещё ${changes.size-3}. Проверь весь план на экране." else "")+
            (if(left>0)" Без места осталось $left." else "")+" Применить план?"
    }
}

/** Move only active flexible tasks. Do not disturb ongoing work or the calendar. */
internal fun draftPlan(all:List<Item>,now:LocalDateTime,r:PlanRequest,begin:Int,finish:Int,rest:Int):Draft{
    val today=now.toLocalDate()
    val minute=now.toLocalTime().toSecondOfDay()/60
    val date=if(r.tomorrow)today.plusDays(1) else today
    val recovery=r.recover && !r.tomorrow
    val day=dayEntries(all,date,today)
    val occupied=occupied(day).toMutableList()
    val start=maxOf(begin,if(r.tomorrow)0 else ((minute+9)/5)*5)
    val candidates=all.filter{x->
        x.type==ItemType.TASK && x.needsCheck && x.status==ItemStatus.ACTIVE && x.doneDates.isEmpty() &&
        (x.date==null || (x.date==date.toString() && (x.time==null || (recovery && (x.endMin()?:0)<=minute))) ||
            (recovery && x.date<date.toString() && day.none{it.item.id==x.id && it.activeAt(minute)}))
    }.sortedWith(compareByDescending<Item>{it.priority}.thenBy{it.date?:"9999"}.thenBy{it.createdAt})
    val changes=mutableListOf<Item>()
    for(x in candidates){
        val len=x.durationMin?:30
        if(len !in 1..1440 || changes.size>=20)continue
        var at=start
        for(g in occupied.sortedBy{it.from}){
            if(at+len+rest<=g.from)break
            if(at<g.to+rest)at=g.to+rest
        }
        if(at+len>finish)continue
        occupied.add(Gap(at,at+len))
        changes.add(x.copy(date=date.toString(),time=minToHhmm(at),durationMin=len))
    }
    return Draft(all,date,changes,candidates.size-changes.size,now,recovery)
}

internal fun Context.makePlan(repo:ItemRepository,request:PlanRequest):Draft {
    val p=prefs(this)
    return draftPlan(repo.all(),LocalDateTime.now(),request,p.getInt("begin",9).coerceIn(0,14)*60,
        p.getInt("finish",21).coerceIn(15,24)*60,p.getInt("break",10).coerceIn(0,60))
}

internal fun freeAnswer(all:List<Item>,now:LocalDateTime,tomorrow:Boolean):String {
    val date=if(tomorrow)now.toLocalDate().plusDays(1) else now.toLocalDate()
    val current=if(tomorrow)0 else now.toLocalTime().toSecondOfDay()/60
    val free=freeGaps(dayEntries(all,date,now.toLocalDate())).mapNotNull{gap->
        val from=maxOf(gap.from,current)
        if(gap.to-from>=30)"с ${minToHhmm(from)} до ${minToHhmm(gap.to)}" else null
    }
    return if(free.isEmpty())"До 23:00 нет свободных получасовых окон." else "Свободно "+free.take(4).joinToString(", ")+"."
}

/** Keep an unambiguous local calendar reference for short follow-ups. */
internal data class Reference(val id:String,val origin:LocalDate,val time:Long=voiceNow()){
    fun resolve(repo:ItemRepository)=repo.find(id)?.takeIf{voiceNow()-time in 0L..300000L && it.status==ItemStatus.ACTIVE}
}

internal fun followUp(raw:String,x:Item):ToolCall?{
    val text=raw.lowercase().replace('ё','е').trim().trimEnd('.','!','?').removePrefix("и ").removePrefix("а ")
    val a=JSONObject().put("id",x.id)
    when{
        text.matches(Regex("""напомни( мне)?( об этом)? за (полчаса|час|четверть часа|[0-9]{1,3} минут[уы]?)"""))->{
            val m=when(val value=text.substringAfter("за ")){
                "полчаса"->30
                "час"->60
                "четверть часа"->15
                else->value.substringBefore(" ").toInt()
            }
            a.put("remind_before_min",m)
        }
        text.matches(Regex("""перенеси (ее |его |это )?(на |в )([01]?\d|2[0-3]):[0-5]\d"""))->{
            a.put("time",text.substringAfterLast(" ").padStart(5,'0'))
        }
        else->return null
    }
    return ToolCall("local","update_item",a.toString())
}

internal fun previewCalls(calls:List<ToolCall>,repo:ItemRepository):String=calls.joinToString("\n"){call->
    val json=JSONObject(call.args)
    val title=repo.find(json.optString("id"))?.title?:json.optString("title","")
    val verb=when(call.name){
        "create_item"->"Добавить"
        "archive_item"->"В архив"
        "set_done"->if(json.optBoolean("done",true))"Отметить" else "Снять отметку"
        "set_persona"->"Изменить стиль"
        else->"Изменить"
    }
    val fields=mapOf("date" to "дата","time" to "время","end_time" to "до","remind_before_min" to "напомнить за мин",
        "duration_min" to "минут","remind_at" to "напоминание","repeat_days" to "дни","interval_days" to "интервал",
        "priority" to "приоритет","needs_check" to "нужна отметка","category" to "категория","title" to "название",
        "note" to "заметка","type" to "тип","style" to "стиль")
    val meta=fields.mapNotNull{(k,v)->if(json.has(k))"$v ${json.optString(k).ifBlank{"сбросить"}}" else null}
    listOf("$verb «$title»",meta.joinToString(", ")).filter{it.isNotBlank()}.joinToString(" · ")
}

/** One pass for comparisons. No titles or notes in the week summary. */
internal fun weekWindows(all:List<Item>,now:LocalDateTime,first:LocalDate,begin:Int,finish:Int):org.json.JSONArray{
    val days=org.json.JSONArray()
    for(i in 0..6){
        val date=first.plusDays(i.toLong())
        val day=dayEntries(all,date,now.toLocalDate())
        val start=if(date==now.toLocalDate())maxOf(begin,now.toLocalTime().toSecondOfDay()/60) else begin
        var cursor=start
        val gaps=mutableListOf<Gap>()
        for(range in occupied(day)){
            val until=minOf(finish,range.from)
            if(until-cursor>=15)gaps.add(Gap(cursor,until))
            cursor=maxOf(cursor,range.to)
        }
        if(finish-cursor>=15)gaps.add(Gap(cursor,finish))
        val longest=gaps.maxByOrNull{it.to-it.from}
        days.put(JSONObject().put("date",date.toString()).put("free_min",gaps.sumOf{it.to-it.from})
            .put("longest",longest?.let{minToHhmm(it.from)+"–"+if(it.to==DAY_MIN)"24:00" else minToHhmm(it.to)}?:"")
            .put("remaining",day.count{it.item.needsCheck && !it.done && !it.continued})
            .put("conflicts",conflicts(day).size))
    }
    return days
}

internal fun Context.week(all:List<Item>,now:LocalDateTime,first:LocalDate):org.json.JSONArray{
    val p=prefs(this)
    return weekWindows(all,now,first,p.getInt("begin",9).coerceIn(0,14)*60,p.getInt("finish",21).coerceIn(15,24)*60)
}

internal fun quickReceipt(input:String,call:ToolCall,result:String,actions:List<String>):String?{
    if(call.name !in setOf("create_item","update_item","set_done","archive_item") || actions.size!=1)return null
    val t=JarvisCommands.normalize(input)
    if(t.length>105 || !Regex("""^(добавь|перенеси|отметь|создай|поставь|архивируй) """).containsMatchIn(t))return null
    if(Regex("""\b(и|или|потом|также|еще|затем|если|когда|почему|объясни|напомни|повтори)\b""").containsMatchIn(t))return null
    val data=JSONObject(result)
    if(!data.optBoolean("ok") || (data.optJSONArray("conflicts_with")?.length()?:0)>0)return null
    return actions.single().replace(" · ",", ")+"."
}

internal fun canRemind(date:String?,time:String,lead:Int,now:LocalDateTime):Boolean {
    if(date==null)return false
    val target=LocalDate.parse(date).atTime(LocalTime.parse(time))
    return target.minusMinutes(lead.toLong()).isAfter(now)
}
