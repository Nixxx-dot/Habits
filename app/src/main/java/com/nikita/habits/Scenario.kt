package com.nikita.habits

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.*
import java.util.UUID

internal enum class Trigger(val label:String, val default:String=""){
    VOICE("Фраза"), TIME("По времени","08:00"), HEADSET("Подключены наушники"),
    UNPLUG("Отключены наушники"), POWER("На зарядке"), BATTERY("Снято с зарядки"),
    LOW("Заряд ниже, %","20"), START("Начало события"), END("Конец события"),
    OPEN("Открыто приложение"), ALERT("Уведомление"), FOCUS("Начало фокуса"), FINISH("Конец фокуса");
    val monitor get()=this in listOf(HEADSET,UNPLUG,POWER,BATTERY,LOW,OPEN)
    val timed get()=this==TIME || this==START || this==END
}
internal enum class Act(val label:String, val initial:String="",val resource:String=""){
    SAY("Произнести"), PLAN("Оставшиеся дела"), REPORT("Итоги дня"), SUMMARY("Сводка уведомлений"),
    AI("Спросить модель"), MODE("Режим Jarvis","BACKGROUND","mode"), TASK("Создать задачу"),
    REMIND("Напомнить через…","15"), FOCUS("Начать фокус","25","focus"),
    PLAY("Воспроизвести","","player"), PAUSE("Пауза","","player"), NEXT("Следующий трек","","player"),
    BACK("Предыдущий трек","","player"), VOLUME("Громкость, %","35","sound"), OPEN("Открыть приложение","","screen"),
    LIGHT("Фонарик","on","light"), BRIGHT("Яркость, %","50","bright"), DND("Не беспокоить","on","dnd"),
    WIFI("Настройки Wi-Fi","","screen"), BT("Настройки Bluetooth","","screen"),
    TIMER("Таймер, мин","10","screen"), ALARM("Будильник","07:00","screen"),
    DIAL("Набрать номер","","screen"), SMS("Подготовить SMS","","screen"),
    WAIT("Подождать, мин","5");
    val system get()=resource.isNotBlank() && resource !in listOf("mode","focus")
    val sensitive get()=this in listOf(DIAL,SMS,BRIGHT,DND,ALARM,TIMER,AI)
    val screen get()=resource=="screen"
    val spoken get()=this in listOf(SAY,PLAN,REPORT,SUMMARY,AI)
}

internal data class Step(val act:Act,val value:String=act.initial,val note:String=""){
    fun valid():Boolean{
        if(value.length>400 || note.length>400)return false
        return when(act){
            Act.SAY,Act.TASK,Act.AI,Act.OPEN->value.isNotBlank()
            Act.FOCUS,Act.WAIT,Act.TIMER,Act.REMIND -> value.toIntOrNull() in 1..1440 && (act!=Act.REMIND || note.isNotBlank())
            Act.BRIGHT,Act.VOLUME -> value.toIntOrNull() in 0..100
            Act.DIAL,Act.SMS -> value.matches(Regex("""\+?\d{3,15}""")) && (act!=Act.SMS || note.isNotBlank())
            Act.ALARM -> clockOk(value)
            Act.DND,Act.LIGHT -> value in listOf("on","off")
            Act.MODE -> Mode.entries.any{it.name==value}
            else -> true
        }
    }
    fun display()=act.label + when(act){
        Act.MODE -> " · "+Mode.valueOf(value).label
        Act.DND,Act.LIGHT -> if(value=="on")" · вкл" else " · выкл"
        Act.FOCUS,Act.WAIT,Act.REMIND -> " · "+value+" мин"+if(note.isNotBlank())" · "+note else ""
        Act.SMS -> " · "+value+" · "+note
        else -> if(value.isBlank())"" else " · "+value
    }
}
private fun clockOk(t:String)=t.matches(Regex("""(?:[01]\d|2[0-3]):[0-5]\d"""))
internal data class Rule(
    val id:String=UUID.randomUUID().toString(),val name:String="",val trigger:Trigger=Trigger.VOICE,val arg:String="",
    val steps:List<Step> = listOf(Step(Act.PLAN)),val enabled:Boolean=true,val auto:Boolean=false,
    val days:Int=127,val from:String="00:00",val until:String="00:00",val headset:Int=0,
    val lock:Int=0,val charging:Int=0,val mode:String="",val tasks:Boolean=false,val place:String="",
    val cooldown:Int=1,val adaptive:Boolean=false
){
    fun issue():String?=when{
        !id.matches(Regex("[a-zA-Z0-9-]{1,64}")) || name.isBlank() || name.length>56->"Укажи название до 56 знаков"
        arg.length>150 || place.length>48 ->"Сократи условие"
        trigger==Trigger.VOICE && norm(arg).isBlank()->"Укажи фразу запуска"
        trigger in listOf(Trigger.OPEN,Trigger.ALERT) && arg.isBlank()->"Выбери приложение"
        trigger==Trigger.TIME && !clockOk(arg)->"Укажи время"
        trigger==Trigger.LOW && arg.toIntOrNull() !in 1..100 -> "Порог от 1 до 100"
        days !in 1..127 ->"Выбери дни недели"
        !clockOk(from) || !clockOk(until) || cooldown !in 0..1440 ||
            listOf(lock,headset,charging).any{it !in 0..2} || (mode!="" && Mode.entries.none{it.name==mode}) -> "Проверь условия"
        steps.size !in 1..12 ->"Добавь от 1 до 12 действий"
        steps.any{!it.valid()} -> "Проверь действие №"+(steps.indexOfFirst{!it.valid()}+1)
        steps.last().act==Act.WAIT ->"После паузы нужно действие"
        trigger in listOf(Trigger.FOCUS,Trigger.FINISH) && steps.any{it.act==Act.FOCUS}->"Фокус не может запускать сам себя"
        trigger==Trigger.OPEN && steps.any{it.act==Act.OPEN}->"Исключи повторный запуск приложений"
        else ->null
    }
    fun caption():String{
        val suffix=if(arg.isEmpty())"" else " · "+arg
        return trigger.label+suffix+if(from==until)"" else " · "+from+"–"+until
    }
    // A Monday window 22:00–06:00 includes the early hours of Tuesday.
    fun matchesTime(now:LocalDateTime):Boolean{
        val m=now.hour*60+now.minute
        val a=hhmmToMin(from)
        val b=hhmmToMin(until)
        val origin=if(a>b && m<b)now.minusDays(1) else now
        return days and (1 shl (origin.dayOfWeek.value-1))!=0 &&
            (a==b || if(a<b)m in a until b else m>=a || m<b)
    }
    fun due(after:Long,all:List<Item>,zone:ZoneId=ZoneId.systemDefault()):Long?{
        val date=Instant.ofEpochMilli(after).atZone(zone).toLocalDate()
        var best:Long?=null
        fun tryTime(t:LocalDateTime){
            val ms=t.atZone(zone).toInstant().toEpochMilli()
            if(ms>after && matchesTime(t) && ms<(best?:Long.MAX_VALUE))best=ms
        }
        if(trigger==Trigger.TIME){
            for(i in 0L..7L)tryTime(date.plusDays(i).atTime(LocalTime.parse(arg)))
        }else if(trigger==Trigger.START || trigger==Trigger.END){
            for(x in all){
                if(x.type!=ItemType.EVENT || x.time==null || !norm(x.title).contains(norm(arg)))continue
                val offset=if(trigger==Trigger.START)x.startMin()!! else x.endMin()!!
                fun checkDay(d:LocalDate){
                    if(x.occursOn(d))tryTime(d.atStartOfDay().plusMinutes(offset.toLong()))
                }
                if(x.repeatDays.isEmpty())runCatching{checkDay(LocalDate.parse(x.date))}
                else for(i in -1L..7L)checkDay(date.plusDays(i))
            }
        }
        return best
    }
    fun json()=JSONObject().put("id",id).put("name",name).put("trigger",trigger.name).put("arg",arg)
        .put("enabled",enabled).put("auto",auto).put("from",from).put("until",until).put("days",days)
        .put("headset",headset).put("lock",lock).put("charging",charging).put("mode",mode)
        .put("tasks",tasks).put("place",place).put("cooldown",cooldown).put("adaptive",adaptive)
        .put("steps",JSONArray().also{a->steps.forEach{a.put(JSONArray(listOf(it.act.name,it.value,it.note)))}})
    companion object{
        fun fromJson(o:JSONObject):Rule{
            val a=o.getJSONArray("steps")
            require(a.length() in 1..12)
            val s=List(a.length()){i->a.getJSONArray(i).let{Step(Act.valueOf(it.getString(0)),it.getString(1),it.getString(2))}}
            return Rule(o.getString("id"),o.getString("name"),Trigger.valueOf(o.getString("trigger")),o.getString("arg"),
                s,o.getBoolean("enabled"),o.getBoolean("auto"),o.getInt("days"),o.getString("from"),o.getString("until"),
                o.getInt("headset"),o.getInt("lock"),o.getInt("charging"),o.getString("mode"),o.getBoolean("tasks"),
                o.getString("place"),o.getInt("cooldown"),o.optBoolean("adaptive")).also{require(it.issue()==null)}
        }
    }
}
internal fun norm(s:String)=com.nikita.habits.jarvis.JarvisCommands.normalize(s)
internal fun device(c:Context)=c.getSharedPreferences("sceneDevice",0)

internal object Rules{
    const val KEY="scenarios.v1"
    fun encode(rules:List<Rule>)=JSONArray(rules.map{it.json()}).toString()
    fun decode(raw:String):List<Rule>{
        require(raw.length<=900000)
        val a=JSONArray(raw)
        require(a.length()<=64)
        val result=List(a.length()){Rule.fromJson(a.getJSONObject(it))}
        require(result.distinctBy{it.id}.size==result.size && result.distinctBy{norm(it.name)}.size==result.size)
        return result
    }
    private var cache:Pair<String,List<Rule>>?=null
    @Synchronized fun all(c:Context):List<Rule>{
        val raw=prefs(c).getString(KEY,null)?:return emptyList()
        cache?.takeIf{it.first==raw}?.let{return it.second}
        val rules=runCatching{decode(raw)}.getOrDefault(emptyList())
        cache=raw to rules
        return rules
    }
    fun enabled(c:Context)=if(Modules.enabled(c,Screen.Scenarios))all(c).filter{it.enabled} else emptyList()
    fun save(c:Context,r:Rule,remove:Boolean=false):String?{
        if(!remove)r.issue()?.let{return it}
        val items=all(c).toMutableList()
        val i=items.indexOfFirst{it.id==r.id}
        if(remove)items.removeAll{it.id==r.id}
        else{
            val other=items.filterNot{it.id==r.id}
            if(other.size>=64)return "Максимум 64 сценария"
            if(norm(r.name).isBlank() || other.any{norm(it.name)==norm(r.name)})return "Выбери другое название"
            if(r.enabled && r.trigger==Trigger.VOICE && other.any{it.enabled && it.trigger==Trigger.VOICE && norm(it.arg)==norm(r.arg)})
                return "Эта фраза уже занята"
            if(i<0)items.add(r) else items[i]=r
        }
        val raw=encode(items)
        if(raw.length>900000)return "Сократи список сценариев"
        prefs(c).edit().putString(KEY,raw).apply()
        Engine.reset(c,r.id)
        return null
    }
    fun templates()=listOf(
        Rule(name="Утро",trigger=Trigger.BATTERY,from="06:00",until="10:00",cooldown=120,
            steps=listOf(Step(Act.MODE),Step(Act.SAY,"Доброе утро! Вот что у нас сегодня."),Step(Act.PLAN),Step(Act.PLAY))),
        Rule(name="Учёба",trigger=Trigger.START,arg="учёб",adaptive=true,
            steps=listOf(Step(Act.FOCUS,"45"),Step(Act.MODE,"QUIET"))),
        Rule(name="В наушниках",trigger=Trigger.HEADSET,headset=1,
            steps=listOf(Step(Act.MODE),Step(Act.SUMMARY),Step(Act.SAY,"Скажи «включи музыку», если хочешь продолжить."))),
        Rule(name="Сон",arg="я спать",
            steps=listOf(Step(Act.MODE),Step(Act.REPORT),Step(Act.SAY,"Во сколько тебя разбудить? Можно сказать «будильник на семь утра»."),Step(Act.WAIT,"1"),Step(Act.MODE,"QUIET"))),
        Rule(name="Беречь заряд",trigger=Trigger.LOW,arg="15",charging=2,steps=listOf(Step(Act.BRIGHT,"20"))),
        Rule(name="Работа",arg="время работать",steps=listOf(Step(Act.PAUSE),Step(Act.FOCUS,"25"),
            Step(Act.WAIT,"25"),Step(Act.SAY,"Время отдохнуть.")))
    )
}
