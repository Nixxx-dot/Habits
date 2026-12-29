package com.nikita.habits

import java.time.*
import com.nikita.habits.jarvis.JarvisCommands
import org.json.JSONObject

/** A short-lived question on the current device. No edits while choosing the slot. */
internal data class SlotQuestion(val title:String,val date:LocalDate,val created:Long=voiceNow()){
    companion object{
        private val request=Regex("""(?:поставь|запланируй) (?:мне )?(.{2,55}) (?:на )?(завтра|сегодня)(?: после (.{2,40}))?""")
        fun parse(text:String,today:LocalDate):Pair<SlotQuestion,String>?{
            val m=request.matchEntire(JarvisCommands.normalize(text))?:return null
            val name=m.groupValues[1].removeSuffix(" на")
            if(Regex("""\d|\b(кажд\w*|потом|или|после|перед|через|утром|вечером|час\w*|минут\w*|на|в|до|за|и|к|задачу|напоминание|цель|привычку|таймер|будильник|событие)\b""").containsMatchIn(name))return null
            val title=when(name){
                "тренировку"->"Тренировка"
                "встречу"->"Встреча"
                "прогулку"->"Прогулка"
                "уборку"->"Уборка"
                "пробежку"->"Пробежка"
                else->name.replaceFirstChar{it.uppercase()}
            }
            val day=if(m.groupValues[2]=="завтра")today.plusDays(1) else today
            return SlotQuestion(title,day) to m.groupValues[3]
        }
    }
    fun after(which:String,all:List<Item>,now:LocalDateTime,gap:Int,end:Int):Pair<String,ToolCall?>{
        val day=dayEntries(all,date,now.toLocalDate()).filter{!it.overdue}
        fun stem(t:String)=JarvisCommands.normalize(t).split(" ").joinToString(" "){
            if(it.length>=5)it.removeSuffix("ы").removeSuffix("а").removeSuffix("и").removeSuffix("у") else it
        }
        val candidates=day.filter{e->
            val normalized=stem(e.item.title)
            normalized==stem(which) || normalized.split(" ").contains(stem(which))
        }
        if(candidates.size>1)return "В этот день несколько совпадений. Назови точное время." to null
        val base=candidates.singleOrNull()
        val until=base?.end?:return "Не нашёл однозначного времени окончания. Назови время, например 16:30." to null
        if(base.item.durationMin==null)return "У «${base.item.title}» нет длительности. Во сколько начать?" to null
        val minute=if(date==now.toLocalDate())now.toLocalTime().toSecondOfDay()/60+5 else 0
        var start=maxOf(until+gap,minute)
        for(busy in occupied(day)){
            if(start+30<=busy.from)break
            if(start<busy.to)start=busy.to+gap
        }
        if(start+30>end)return "После этого дела не нашёл получаса до конца рабочего дня. Назови другое время." to null
        return "«${base.item.title}» до ${minToHhmm(until)}. С учётом перерыва предлагаю ${minToHhmm(start)}." to create(start)
    }

    fun create(start:Int,remind:Int?=null):ToolCall{
        val a=JSONObject().put("type","task").put("title",title).put("time",minToHhmm(start))
            .put("date",date.toString()).put("duration_min",30)
        if(remind!=null)a.put("remind_before_min",remind)
        return ToolCall("localSlot","create_item",a.toString())
    }
    fun explicit(text:String):Int?{
        val m=Regex("""(?:в |на )?([01]?\d|2[0-3])[: ]([0-5]\d)""").matchEntire(text.lowercase().trim().trimEnd('.','!'))?:return null
        return m.groupValues[1].toInt()*60+m.groupValues[2].toInt()
    }
}
