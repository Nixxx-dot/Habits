package com.nikita.habits

import android.app.*
import android.content.*
import android.os.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import java.time.*
import java.time.format.DateTimeFormatter
import org.json.JSONArray
import org.json.JSONObject

internal data class ReviewRun(val rule:Rule,val index:Int=0,val direct:Boolean=false,val manual:Boolean=false,
    val created:Long=SystemClock.elapsedRealtime())

internal object Engine{
    var revision by mutableIntStateOf(0)
    var navigate by mutableStateOf(false)
    var openCount by mutableIntStateOf(0)
    var draft by mutableStateOf<Rule?>(null)
    val requests=mutableStateListOf<ReviewRun>()
    var turnSpeech:MutableList<String>?=null
    var result by mutableStateOf("")
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val active=mutableSetOf<String>()
    private val claims=mutableMapOf<String,Pair<String,Long>>()
    private const val NOTICE=53106
    private fun state(c:Context)=c.getSharedPreferences("sceneRuns",0)
    fun level(c:Context)=device(c).getInt("level",2)
    fun level(c:Context,value:Int){
        device(c).edit().putInt("level",value.coerceIn(0,4)).apply()
        reset(c,null)
    }
    fun reset(c:Context,id:String?){
        val s=state(c)
        val edit=s.edit()
        for(key in s.all.keys)if(key!="history" && (id==null || key.endsWith("."+id)))edit.remove(key)
        edit.apply()
        requests.removeAll{it.rule.id==id || id==null}
        if(id==null){
            draft=null
            DeviceSkills.clear()
            if(level(c)==0)Lens.stop()
            Alerts.reply=null
            result=""
            claims.clear()
        }
        if(requests.isEmpty() && draft==null && Alerts.reply==null)cancelNotice(c)
        revision++
        if(level(c)==0 || Rules.enabled(c).none{it.trigger.monitor})c.stopService(Intent(c,ScenarioMonitor::class.java))
        schedule(c)
    }
    fun cancelNotice(c:Context){c.getSystemService(NotificationManager::class.java).cancel(NOTICE)}
    fun notice(c:Context){
        if(Speaker.appVisible && navigate)return
        runCatching{
            val m=c.getSystemService(NotificationManager::class.java)
            val id="scene_review"
            m.createNotificationChannel(NotificationChannel(id,"Предложения сценариев",NotificationManager.IMPORTANCE_LOW))
            val intent=Intent(c,MainActivity::class.java).setAction("com.nikita.habits.SCENARIOS")
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val tap=PendingIntent.getActivity(c,NOTICE,intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            m.notify(NOTICE,Notification.Builder(c,id).setSmallIcon(R.drawable.ic_mic)
                .setContentTitle("4LIFE · Сценарии").setContentText("Открой, чтобы проверить предложение Jarvis")
                .setContentIntent(tap).setVisibility(Notification.VISIBILITY_SECRET).setAutoCancel(true).setTimeoutAfter(300000).build())
        }
    }
    fun log(c:Context,name:String,msg:String){
        val a=JSONArray(state(c).getString("history","[]"))
        a.put(LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd.MM HH:mm"))+"  ·  "+name+"\n"+msg)
        while(a.length()>80)a.remove(0)
        state(c).edit().putString("history",a.toString()).apply()
        revision++
    }
    fun history(c:Context):List<String>{
        val a=JSONArray(state(c).getString("history","[]"))
        return List(a.length()){a.getString(a.length()-it-1)}
    }
    fun clearHistory(c:Context){state(c).edit().remove("history").apply();revision++}
    fun issue(c:Context,r:Rule,now:LocalDateTime=LocalDateTime.now()):String?{
        if(!r.matchesTime(now))return "Вне выбранных дней или часов"
        fun miss(i:Int,b:Boolean)=i!=0 && (i==1)!=b
        if(miss(r.lock,c.locked()))return "Условие блокировки"
        if(r.headset!=0 && miss(r.headset,Speaker.headphonesConnected(c)))return "Условие наушников"
        if(r.charging!=0 && miss(r.charging,c.getSystemService(BatteryManager::class.java).isCharging))return "Условие зарядки"
        if(r.mode!="" && Modes.effective(c).name!=r.mode)return "Другой режим Jarvis"
        if(r.tasks && ItemRepository.get(c).all().none{it.type==ItemType.TASK && it.status==ItemStatus.ACTIVE && it.doneDates.isEmpty()})return "Нет открытых задач"
        if(r.place!="" && !Places.matches(c,r.place))return "Место не подтверждено"
        return null
    }
    fun signal(c:Context,t:Trigger,arg:String="",previous:Int=101){
        if(level(c)==0)return
        for(r in Rules.enabled(c).filter{it.trigger==t}){
            val match=when(t){
                Trigger.OPEN,Trigger.ALERT->arg==r.arg
                Trigger.LOW->previous>=r.arg.toInt() && (arg.toIntOrNull()?:101)<r.arg.toInt()
                Trigger.VOICE->norm(r.arg)==norm(arg)
                else ->true
            }
            if(match)request(c,r)
        }
    }
    fun prune(){
        requests.removeAll{SystemClock.elapsedRealtime()-it.created !in 0L..300000L}
        if(Alerts.reply?.expired()==true)Alerts.reply=null
    }
    fun request(c:Context,r:Rule,manual:Boolean=false,direct:Boolean=false,index:Int=0):String{
        val l=level(c)
        if(!Modules.enabled(c,Screen.Scenarios) || l==0)return "Сценарии выключены."
        if(!direct && (!r.enabled || r !in Rules.enabled(c)))return "Сценарий выключен или изменён."
        r.issue()?.let{return it}
        prune()
        val s=state(c)
        val now=System.currentTimeMillis()
        if(!direct && index==0){
            if(!manual)issue(c,r)?.let{log(c,r.name,it);return it}
            if(s.contains("wait."+r.id) || r.id in active)return "Сценарий уже запущен."
            if(!manual && now-s.getLong("last."+r.id,0L) in 0L until maxOf(3000L,r.cooldown*60000L))return "Недавно уже запускался."
            s.edit().putLong("last."+r.id,now).apply()
        }
        if(requests.any{it.rule.id==r.id || direct && it.direct && it.rule.steps==r.steps})return "Уже ждёт проверки в «Сценариях»."
        val pending=ReviewRun(r,index,direct,manual)
        val actions=r.steps.drop(index).takeWhile{it.act!=Act.WAIT}
        val privileged=actions.any{it.act.sensitive || it.act.screen && !Speaker.appVisible}
        val locked=c.locked() && actions.any{it.act !in listOf(Act.MODE,Act.PAUSE,Act.FOCUS,Act.VOLUME,Act.LIGHT)}
        // A confirmed chain continues after a wait. Every sensitive segment is reviewed separately.
        if(locked || privileged || index==0 && !manual && (l<=2 || !direct && !r.auto)){
            if(requests.size>=8){log(c,r.name,"Очередь предложений заполнена");return "Разбери предложения в «Сценариях»."}
            requests.add(pending)
            notice(c)
            val msg=if(l==1)"Предложение" else "Нужно подтверждение"
            log(c,r.name,msg)
            return msg+" в разделе «Сценарии»."
        }
        return execute(c.applicationContext,pending)
    }
    fun approve(c:Context,p:ReviewRun,yes:Boolean):String{
        prune()
        if(p !in requests)return "Предложение устарело."
        if(yes && c.locked())return "Сначала разблокируй телефон."
        requests.remove(p)
        if(requests.isEmpty() && draft==null && Alerts.reply==null)cancelNotice(c)
        if(!yes){log(c,p.rule.name,"Отклонено");return "Отменено."}
        if(!p.direct){
            if(p.rule !in Rules.enabled(c))return "Сценарий изменён."
            // A lock-triggered suggestion can only be approved after unlocking.
            if(!p.manual && p.index==0)issue(c,p.rule.copy(lock=0))?.let{return it}
        }
        return execute(c.applicationContext,p)
    }
    private fun execute(c:Context,p:ReviewRun):String{
        val r=p.rule
        if(level(c)==0 || !Modules.enabled(c,Screen.Scenarios))return "Сценарии выключены."
        if(!active.add(r.id))return "Сценарий уже запущен."
        val now=SystemClock.elapsedRealtime()
        val resources=r.steps.drop(p.index).takeWhile{it.act!=Act.WAIT}.map{it.act.resource}.filter{it.isNotBlank()}
        if(!p.manual && !p.direct && resources.any{key->claims[key]?.let{it.first!=r.id && now-it.second in 0..2500}==true}){
            active.remove(r.id)
            log(c,r.name,"Пропуск · одновременно запущено другое правило с тем же действием")
            return "Другое правило уже изменило эту настройку."
        }
        resources.forEach{claims[it]=r.id to now}
        var response="Выполняю «"+r.name+"»."
        scope.launch{
            val done=mutableListOf<String>()
            try{
                for(i in p.index until r.steps.size){
                    val step=r.steps[i]
                    if(!p.direct && r !in Rules.enabled(c) || level(c)==0)break
                    try{
                        if(step.act==Act.WAIT){
                            state(c).edit().putLong("wait."+r.id,System.currentTimeMillis()+step.value.toLong()*60000L)
                                .putInt("index."+r.id,i+1).apply()
                            schedule(c)
                            done.add("Пауза · "+step.value+" мин")
                            break
                        }
                        done.add(perform(c,r,step))
                    }catch(e:Exception){
                        done.add(step.act.label+" · "+if(e is ActionError)e.message else "недоступно")
                        break
                    }
                }
                response=done.joinToString(" · ").ifEmpty{"Отменено."}
                log(c,r.name,response)
            }finally{active.remove(r.id)}
        }
        return response
    }
    private suspend fun perform(c:Context,r:Rule,s:Step):String{
        val a=s.act
        if(a.system)return Phone.run(c,s)
        val repo=ItemRepository.get(c)
        val now=LocalDateTime.now()
        if(a.spoken){
            if(c.locked())throw ActionError("телефон заблокирован")
            if(!Modules.enabled(c,Screen.Smart))throw ActionError("Jarvis выключен")
            val text=when(a){
                Act.SAY->s.value
                Act.PLAN->dayEntries(repo.all(),now.toLocalDate()).filter{!it.done && (it.end?:1440)>now.hour*60+now.minute}
                    .sortedByDescending{it.item.priority}.take(6).joinToString(". "){it.timeLabel+" "+it.item.title}.ifBlank{"На сегодня всё."}
                Act.REPORT->localCommand(c,repo,"итоги дня")!!.text
                Act.SUMMARY->LocalAlerts.summary(c)
                Act.AI->{
                    if(!Models.ready(c))throw ActionError("добавь ключ модели")
                    val t=withTimeoutOrNull(45000){
                        Models.provider(c,Lane.SCENE,setOf("scene")).chat(listOf(JSONObject().put("role","user").put("content",s.value)),null).text
                    }?.take(1200)?:throw ActionError("нет ответа")
                    if(c.locked() || r !in Rules.enabled(c) || level(c)==0)throw ActionError("ответ отменён")
                    result=t
                    t
                }
                else->""
            }
            if(!AiSettings(c).ttsEnabled || !Modes.canSpeakProactively(c) ||
                AiSettings(c).headphonesOnly && !Speaker.headphonesConnected(c))return a.label+" (без озвучки по настройкам)"
            turnSpeech?.add(text)?:Speaker.say(c,text,privateAudio=true)
            return a.label+" в очереди"
        }
        when(a){
            Act.MODE->{
                if(!Modules.enabled(c,Screen.Smart))throw ActionError("Jarvis выключен")
                val next=Mode.valueOf(s.value)
                val run=FocusLog.current(c)
                if(r.adaptive && run?.optString("owner")==r.id){
                    run.put("previous",Modes.selected(c).name).put("applied",next.name)
                    c.getSharedPreferences("runtime",0).edit().putString("focus",run.toString()).apply()
                }
                Modes.set(c,next)
            }
            Act.TASK,Act.REMIND ->{
                val whenAt=if(a==Act.REMIND)now.plusMinutes(s.value.toLong()).let{if(it.second>0)it.plusMinutes(1) else it} else null
                val item=repo.create(Item(java.util.UUID.randomUUID().toString(),ItemType.TASK,
                    if(whenAt!=null)s.note else s.value,date=whenAt?.toLocalDate()?.toString(),
                    time=whenAt?.format(DateTimeFormatter.ofPattern("HH:mm")),remindMin=if(whenAt==null)-1 else 0),"scenario")
                Reminders.schedule(c,item)
                revision++
            }
            Act.FOCUS->{
                if(!Modules.enabled(c,Screen.Focus) || FocusLog.current(c)!=null)throw ActionError("фокус идёт или модуль выключен")
                val current=dayEntries(repo.all(),now.toLocalDate()).firstOrNull{it.item.type==ItemType.EVENT &&
                    it.activeAt(now.hour*60+now.minute) && (r.trigger!=Trigger.START || norm(it.item.title).contains(norm(r.arg)))}
                val end=if(level(c)==4 && r.adaptive && current!=null)
                    current.origin.atStartOfDay().plusMinutes(current.item.endMin()!!.toLong()) else now.plusMinutes(s.value.toLong())
                FocusLog.start(c,current?.item,r.id,end.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
                schedule(c)
            }
            else -> throw ActionError("нет обработчика")
        }
        return a.label
    }
    fun afterFocus(c:Context,session:JSONObject){
        if(session.optString("applied")==Modes.selected(c).name){
            runCatching{Modes.set(c,Mode.valueOf(session.getString("previous")))}
        }
        schedule(c)
        signal(c,Trigger.FINISH)
    }
    private fun alarm(c:Context)=PendingIntent.getBroadcast(c,53107,Intent(c,ScenarioClock::class.java),PendingIntent.FLAG_IMMUTABLE)
    fun schedule(c:Context,force:Boolean=false){
        val now=System.currentTimeMillis()
        if(!prefs(c).contains(Rules.KEY) && FocusLog.current(c)?.optLong("until").let{it==null || it==0L} && !state(c).contains("scheduled"))return
        var nearest=FocusLog.current(c)?.optLong("until")?.takeIf{it>0}
        val s=state(c)
        val edit=s.edit()
        if(level(c)>0){
            val rules=Rules.enabled(c)
            val items=if(rules.any{it.trigger.timed})ItemRepository.get(c).all() else emptyList()
            for(r in rules){
                val key="due."+r.id
                if(r.trigger.timed){
                    val old=s.getLong(key,0L)
                    val due=if(!force && old in (now-600000L)..now)old else r.due(now,items)
                    if(due==null)edit.remove(key) else{
                        edit.putLong(key,due)
                        nearest=minOf(nearest?:Long.MAX_VALUE,due)
                    }
                }
                val wait=s.getLong("wait."+r.id,0L)
                if(wait>0)nearest=minOf(nearest?:Long.MAX_VALUE,wait)
            }
        }
        if(nearest==null)edit.remove("scheduled") else edit.putLong("scheduled",nearest)
        edit.apply()
        runCatching{
            if(nearest==null)c.getSystemService(AlarmManager::class.java).cancel(alarm(c))
            else Reminders.setAlarm(c,maxOf(now+200,nearest),alarm(c))
        }.onFailure{Journal.record(c,"Сценарии",it)}
    }
    fun tick(c:Context){
        val now=System.currentTimeMillis()
        val s=state(c)
        val session=FocusLog.current(c)
        if(session!=null && session.optLong("until") in 1..now)FocusLog.stop(c,true)
        for(r in Rules.enabled(c)){
            for(prefix in listOf("wait.","due.")){
                val at=s.getLong(prefix+r.id,0L)
                if(at !in 1..now)continue
                if(prefix=="due." && r.due(at-1L,ItemRepository.get(c).all())!=at){
                    s.edit().remove(prefix+r.id).apply()
                    continue
                }
                val i=if(prefix=="wait.")s.getInt("index."+r.id,0) else 0
                s.edit().remove(prefix+r.id).apply()
                if(now-at>600000L)log(c,r.name,"Пропущено · задержка системы больше 10 мин")
                else if(i!=0 && (r.headset!=0 || r.place.isNotBlank() || r.lock!=0 || r.charging!=0) &&
                    issue(c,r.copy(days=127,from="00:00",until="00:00",mode="",tasks=false))!=null)
                    log(c,r.name,"После паузы изменились условия устройства")
                else request(c,r,index=i)
            }
        }
        schedule(c)
    }
}
internal class ActionError(message:String):Exception(message)
class ScenarioClock:BroadcastReceiver(){
    override fun onReceive(c:Context,intent:Intent){
        if(intent.action==null)Engine.tick(c) else Engine.schedule(c,true)
    }
}
