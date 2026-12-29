package com.nikita.habits

import android.content.Context
import java.time.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

internal enum class Trait(val label:String,val low:String,val medium:String,val high:String,val initial:Int=1){
    Initiative("Инициатива","По запросу","Важное","Больше подсказок",0),
    Autonomy("Самостоятельность","Всегда спрашивать","Согласовать план","Планировать сразу"),
    Detail("Подробность","Кратко","По ситуации","Подробно"),
    Tone("Строгость","Мягко","По ситуации","Требовательно"),
    Humor("Юмор","Без шуток","По ситуации","Иронично"),
    Style("Обращение","На ты","Как в профиле","На вы"),
    Debate("Готовность возражать","Без споров","По делу","Проверять идеи")
}
internal fun Context.trait(t:Trait)=prefs(this).getString("trait."+t.name,null)?.toIntOrNull()?.coerceIn(0,2)?:t.initial
internal fun behavior(c:Context):String=buildString{
    append("Манера общения. Эти настройки уточняют стиль выше. ")
    for(t in Trait.values()){
        val i=Mind.effective(c,t)
        if(t!=Trait.Autonomy && (i!=1 || t==Trait.Initiative))
            append(t.label+" — "+listOf(t.low,t.medium,t.high)[i]+". ")
    }
    append(when(c.trait(Trait.Initiative)){
        0->"Не добавляй предложений без запроса."
        1->"Предупреждай о существенных конфликтах."
        else->"Если это уместно, предложи одно следующее действие, объяснив пользу."
    })
    append(" Даже при мягком стиле исправляй фактические ошибки.")
}

internal data class Observation(val key:String,val note:String)
internal fun observe(history:List<HistoryEntry>,all:List<Item>,today:LocalDate,zone:ZoneId=ZoneId.systemDefault()):List<Observation>{
    val start=today.minusDays(13)
    fun HistoryEntry.stamp()=Instant.ofEpochMilli(time).atZone(zone)
    val entries=history.filter{!it.reverted && it.stamp().toLocalDate() in start..today}
    val notes=mutableListOf<Observation>()
    val byId=all.filter{it.status!=ItemStatus.ARCHIVED}.associateBy{it.id}
    val changes=entries.filter{it.action in setOf("reschedule","update") && it.before!=null && it.after!=null &&
        (it.before.optString("date")!=it.after.optString("date") || it.before.optString("time")!=it.after.optString("time"))}
    val shifted=changes.filter{byId[it.itemId]?.let{item->item.type==ItemType.TASK && item.status==ItemStatus.ACTIVE}==true}
        .groupBy{it.itemId}.maxByOrNull{it.value.size}
    if(shifted!=null && shifted.value.size>=2){
        notes.add(Observation("shift","За 14 дней задачу «${byId.getValue(shifted.key).title.take(60)}» переносили ${shifted.value.size} раза."))
    }
    val marks=entries.filter{it.action=="done" && it.detail?.endsWith(":true")==true &&
        it.detail.substringBefore(':')==it.stamp().toLocalDate().toString() &&
        byId[it.itemId]?.doneDates?.contains(it.detail.substringBefore(':'))==true}.distinctBy{it.itemId to it.detail}
    val periods=marks.groupBy{it.stamp().hour/4}
    val peak=periods.maxByOrNull{it.value.size}
    Awareness.trend(all,today)?.let{notes.add(Observation("trend",it))}
    if(peak!=null && peak.value.size>=4 && peak.value.size*2>marks.size && peak.value.map{it.stamp().toLocalDate()}.distinct().size>=3){
        notes.add(Observation("peak","За 14 дней ${peak.value.size} из ${marks.size} отметок сделаны с ${peak.key*4}:00 до ${peak.key*4+4}:00."))
    }
    val mornings=marks.filter{byId[it.itemId]?.title?.lowercase()?.replace('ё','е') in setOf("подъем","пробуждение","встать","проснуться") && it.stamp().hour in 3..12}
        .distinctBy{it.stamp().toLocalDate()}.map{it.stamp().toLocalTime().toSecondOfDay()/60}.sorted()
    if(mornings.size>=3)notes.add(Observation("rise","Обычно подъём отмечен около ${minToHhmm(mornings[mornings.size/2])}. Дней с отметкой за две недели — ${mornings.size}."))
    return notes
}

/** Derive from local records on demand. Corrections and hidden categories never go into the data backup. */
internal object Insights {
    private fun disk(c:Context)=c.getSharedPreferences("private_observations",0)
    var revision by mutableIntStateOf(0)
        private set
    fun enabled(c:Context)=disk(c).getBoolean("enabled",false)
    fun enable(c:Context,on:Boolean){
        val edit=disk(c).edit()
        if(!on)edit.clear()
        edit.putBoolean("enabled",on).apply()
        revision++
    }
    fun voted(c:Context,yes:Boolean){
        if(!enabled(c))return
        val p=disk(c)
        val k=if(yes)"yes" else "no"
        p.edit().putInt(k,p.getInt(k,0)+1).apply()
        revision++
    }
    fun list(c:Context,repo:ItemRepository):List<Observation>{
        if(!enabled(c))return emptyList()
        val p=disk(c)
        val notes=observe(repo.history(1000),repo.all(),LocalDate.now()).toMutableList()
        val yes=p.getInt("yes",0)
        val no=p.getInt("no",0)
        if(yes+no>=3)notes.add(Observation("votes","С начала наблюдений принято планов — $yes, отклонено — $no."))
        return listOf("shift","peak","rise","votes","trend").mapNotNull{key->
            val value=p.getString(key,null)?:notes.find{it.key==key}?.note
            value?.takeIf{it.isNotBlank()}?.let{Observation(key,it)}
        }
    }
    fun change(c:Context,key:String,value:String){
        disk(c).edit().putString(key,value.trim().take(360)).apply()
        revision++
    }
    fun reset(c:Context){
        disk(c).edit().clear().putBoolean("enabled",enabled(c)).apply()
        revision++
    }
}

internal data class Suggestion(val text:String,val action:String,val command:String)
internal fun suggestNow(all:List<Item>,now:LocalDateTime,level:Int,notes:List<Observation>):Suggestion?{
    if(level==0)return null
    val date=now.toLocalDate()
    val minute=now.toLocalTime().toSecondOfDay()/60
    val day=dayEntries(all,date,date).filter{!it.done}
    val conflict=conflicts(day).firstOrNull{minOf(it.a.end!!,it.b.end!!)>minute}
    if(conflict!=null)return Suggestion("Сегодня пересекаются «${conflict.a.item.title}» и «${conflict.b.item.title}».","Показать окна","Когда я свободен")
    val overdue=day.count{it.overdue}
    if(overdue>0)return Suggestion("Просрочено задач — $overdue. Могу подобрать свободные окна на сегодня.","Посмотреть план","Предложи план на сегодня")
    val late=notes.firstOrNull{it.key=="shift"}
    if(late!=null)return Suggestion(late.note,"Подобрать время","Предложи план на сегодня")
    if(level<2)return null
    notes.firstOrNull{it.key=="trend"}?.let{return Suggestion(it.note,"Показать неделю","Итоги недели")}
    val tomorrow=dayEntries(all,date.plusDays(1),date)
    if(occupied(tomorrow).sumOf{it.to-it.from}>=480 && minute>=16*60)
        return Suggestion("Завтра занято не менее восьми часов. Проверь, где останется время на перерыв.","Посмотреть","План на завтра")
    val count=all.count{it.inInbox && it.doneDates.isEmpty()}
    if(count>0 && freeGaps(day).any{it.to-maxOf(it.from,minute)>=30})
        return Suggestion("Есть свободные полчаса. Задач во входящих — $count.","Подобрать время","Предложи план на сегодня")
    return null
}

@Composable
internal fun InitiativeCard(c:Context,all:List<Item>,now:LocalDateTime,send:(String)->Unit){
    Controls.revision;FocusLog.revision
    val level=c.trait(Trait.Initiative)
    if(level==0 || Modes.effective(c)==Mode.QUIET)return
    val today=now.toLocalDate().toString()
    val disk=c.getSharedPreferences("initiative",0)
    var dismissed by remember(today){mutableStateOf(disk.getString("hidden","")==today)}
    if(dismissed || FocusLog.current(c)!=null || Microphone.manual || c.locked())return
    val canShow=remember(today,now.hour,level,Controls.revision){Awareness.allowed(c)}
    if(!canShow)return
    val s=remember(all,level,now.toLocalDate(),now.hour,now.minute/5,Insights.revision){
        suggestNow(all,now,level,Insights.list(c,ItemRepository.get(c)))
    }?:return
    LaunchedEffect(s){Awareness.mark(c,s)}
    fun hide(){dismissed=true;disk.edit().putString("hidden",today).apply()}
    Column(Modifier.fillMaxWidth().padding(horizontal=18.dp,vertical=5.dp).tile().padding(13.dp)){
        Text(s.text,fontSize=15.sp)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
            TextButton({hide();send(s.command)}){Text(s.action,color=Look.ink)}
            TextButton({hide()}){Text("Скрыть на день",color=Dim)}
        }
    }
}

@Composable internal fun BehaviorControls(c:Context){
    Fold("Поведение Jarvis"){
        Text("Инициатива управляет подсказками на главной и в сводках. Автоматически менять дела без поручения Jarvis не будет.",color=Dim,fontSize=13.sp)
        Trait.values().forEach{t->
            var value by remember(t){mutableIntStateOf(c.trait(t))}
            Text(t.label+" · "+listOf(t.low,t.medium,t.high)[value],fontSize=15.sp)
            ArtSlider(value.toFloat(),{
                value=it.roundToInt()
                prefs(c).edit().putString("trait."+t.name,value.toString()).apply()
            },0f..2f)
        }
        Text("«Планировать сразу» применяется только к прямой команде планирования. Удаление всегда требует нажатия на экране.",color=Dim,fontSize=13.sp)
    }
}

@Composable internal fun ObservationControls(c:Context,all:List<Item>){
    Fold("Наблюдения"){
        var enabled by remember{mutableStateOf(Insights.enabled(c))}
        SwitchRow("Замечать закономерности","По журналу за 14 дней и ответам на планы. Время отметки может отличаться от времени выполнения. Выключение удалит правки и счётчики.",enabled){
            enabled=it
            Insights.enable(c,it)
        }
        if(enabled){
            val notes=remember(all,Insights.revision){Insights.list(c,ItemRepository.get(c))}
            Text("При включённом «Учитывать в ИИ» видимые наблюдения передаются модели вместе с памятью. Удаление скрывает категорию до сброса.",color=Dim,fontSize=13.sp)
            if(notes.isEmpty())Text("Пока мало повторяющихся действий.")
            for(note in notes)key(note){
                var value by remember{mutableStateOf(note.note)}
                OutlinedTextField(value,{value=it.take(360)},modifier=Modifier.fillMaxWidth())
                Row{
                    TextButton({Insights.change(c,note.key,value)}){Text("Исправить")}
                    TextButton({Insights.change(c,note.key,"")}){Text("Удалить")}
                }
            }
            TextButton({Insights.reset(c)}){Text("Сбросить правки и пересчитать")}
        }
    }
}
