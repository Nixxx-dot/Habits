package com.nikita.habits

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import java.time.*
import kotlin.math.roundToInt

internal object Awareness{
    private fun disk(c:Context)=c.getSharedPreferences("initiative",0)
    private fun consent(c:Context)=Knowledge.settings(c)
    fun trend(all:List<Item>,today:LocalDate):String?{
        val changes=all.asSequence().filter{it.type==ItemType.HABIT && it.needsCheck && it.status==ItemStatus.ACTIVE}
            .mapNotNull{h->
                fun week(start:Long)=(start until start+7).map{today.minusDays(it)}.filter{it>=h.anchorDate() && h.occursOn(it)}
                val a=week(8)
                val b=week(1)
                if(a.size<3 || b.size<3)return@mapNotNull null
                val x=a.count{h.isDone(it)}
                val y=b.count{h.isDone(it)}
                val delta=y.toDouble()/b.size-x.toDouble()/a.size
                if(kotlin.math.abs(delta)<.3)return@mapNotNull null
                kotlin.math.abs(delta) to ("«"+h.title.take(65)+"» · отметок за последние 7 полных дней "+y+" из "+b.size+
                    ", неделей раньше "+x+" из "+a.size+".")
            }
        return changes.maxByOrNull{it.first}?.second
    }
    fun glance(c:Context,all:List<Item>,now:LocalDateTime=LocalDateTime.now()):String{
        val min=now.hour*60+now.minute
        val day=dayEntries(all,now.toLocalDate()).filter{!it.done}
        val focus=FocusLog.current(c)
        val current=day.lastOrNull{it.activeAt(min)}
        val next=day.firstOrNull{(it.start?:0)>min}
        val free=freeGaps(day).firstOrNull{it.from<=min && it.to>min}
        return listOfNotNull(
            if(focus!=null)"Идёт фокус · "+focus.optString("title").take(75) else null,
            if(current!=null)"Сейчас по плану «"+current.item.title.take(90)+"»."
            else if(free!=null)"Свободно ещё "+hm((free.to-min).toLong())+"." else "Сейчас нет активного события.",
            next?.let{"В "+it.timeLabel+" — "+it.item.title.take(90)+"."},
            "Открытых дел на сегодня — "+day.count{it.item.needsCheck}+"."
        ).joinToString(" ")
    }
    suspend fun details(c:Context,repo:ItemRepository,forAi:Boolean):String=withContext(Dispatchers.IO){
        if(c.locked())return@withContext ""
        val p=consent(c)
        if(forAi && !p.getBoolean("sendContext",false))return@withContext ""
        val rows=repo.all()
        val out=mutableListOf(glance(c,rows),"Режим Jarvis · "+Modes.effective(c).label+
            (if(Speaker.headphonesConnected(c))", наушники подключены." else ", без наушников."))
        if(p.getBoolean("places",false)){
            val place=Places.names(c).firstOrNull{Places.matches(c,it)}
            out+=if(place==null)"Место не определено." else "Метка места · "+place.take(48)
        }
        if(p.getBoolean("usage",false)){
            val top=runCatching{if(ScreenTime.hasAccess(c))ScreenTime.today(c).firstOrNull() else null}.getOrNull()
            out+=if(top!=null)"Чаще всего на экране сегодня · "+top.name.take(45)+" ("+hm(top.minutes)+")." else "Нет статистики приложений."
        }
        if(Insights.enabled(c) && (!forAi || prefs(c).getBoolean("shareMemoryV2",false))){
            trend(rows,LocalDate.now())?.let{out+=it}
            if(!forAi)out.addAll(Insights.list(c,repo).take(2).map{it.note})
        }
        out.joinToString("\n").take(900)
    }
    fun allowed(c:Context,now:Long=System.currentTimeMillis()):Boolean{
        val p=disk(c)
        val gap=(prefs(c).getString("initiativeGap","6")?.toIntOrNull()?:6).coerceIn(1,72)*3600000L
        return c.trait(Trait.Initiative)>0 && Modules.enabled(c,Screen.Smart) && !c.locked() &&
            Modes.effective(c)!=Mode.QUIET && FocusLog.current(c)==null && !Microphone.manual &&
            p.getString("hidden","")!=LocalDate.now().toString() && now-p.getLong("last",0) !in 0L until gap
    }
    fun mark(c:Context,s:Suggestion){
        disk(c).edit().putLong("last",System.currentTimeMillis()).putString("lastKind",s.command).apply()
    }
    // Keep only an item id, local clock and reason. No notification text or titles on disk.
    @Synchronized fun recordReminder(c:Context,id:String,reason:String,at:LocalDateTime=LocalDateTime.now()){
        val p=c.getSharedPreferences("private_diag",0)
        val log=runCatching{org.json.JSONArray(p.getString("reminders","[]"))}.getOrDefault(org.json.JSONArray())
        log.put(org.json.JSONObject().put("id",id).put("at",at.withSecond(0).withNano(0).toString()).put("why",reason))
        while(log.length()>32)log.remove(0)
        p.edit().putString("reminders",log.toString()).apply()
    }
    fun reminderStatus(c:Context,t:String):String{
        val log=runCatching{org.json.JSONArray(c.getSharedPreferences("private_diag",0).getString("reminders","[]"))}.getOrDefault(org.json.JSONArray())
        val day=when{
            "вчера" in t ->LocalDate.now().minusDays(1)
            "сегодня" in t ->LocalDate.now()
            else->null
        }
        val repo=ItemRepository.get(c)
        val named=repo.all().filter{norm(it.title).let{n->n.length>=3 && n in t}}.maxByOrNull{it.title.length}
        for(i in log.length()-1 downTo 0){
            val row=log.optJSONObject(i)?:continue
            val id=row.optString("id")
            if(named!=null && id!=named.id)continue
            val at=row.optString("at")
            if(day!=null && !at.startsWith(day.toString()))continue
            val label=repo.find(id)?.title?.take(64)
            return "Последняя запись о напоминании"+(label?.let{" «"+it+"»"}?:"")+" · "+at.replace("T"," ")+" · "+row.optString("why")+"."
        }
        return "Подходящего срабатывания в последних 32 записях нет. Причину прошлого сбоя подтвердить не могу."
    }
    fun explain(c:Context,t:String):String{
        val m=c.getSystemService(NotificationManager::class.java)
        val p=AiSettings(c)
        val reasons=mutableListOf<String>()
        val scenarios="сценари" in t || "автоматиз" in t
        val voice="голос" in t || "озвуч" in t || "говор" in t || "молч" in t || "слыши" in t || "джарвис" in t
        if(scenarios){
            val list=Rules.all(c)
            val named=list.firstOrNull{norm(it.name) in t}
            val rules=if(named!=null)listOf(named) else list.filter{it.enabled}
            if(!Modules.enabled(c,Screen.Scenarios) || Engine.level(c)==0)reasons+="Раздел или запуски выключены."
            if(rules.isEmpty())reasons+="Нет включённых сценариев."
            if(rules.any{!it.enabled})reasons+="Сценарий выключен."
            if(rules.any{it.trigger.monitor} && !ScenarioMonitor.running)reasons+="Датчики не запущены. Сценарии → Мои → Датчики."
            if(rules.any{it.trigger==Trigger.OPEN} && !ScreenTime.hasAccess(c))reasons+="Не разрешена статистика приложений."
            if(rules.any{it.trigger==Trigger.ALERT && (LocalAlerts.service==null || it.arg !in Alerts.chosen(c))})reasons+="Проверь доступ и выбранные приложения для уведомлений."
            if(Engine.level(c) in 1..2 || rules.any{!it.auto})reasons+="Проверь режим подтверждения в «Сценариях»."
            if(Engine.requests.isNotEmpty())reasons+="Есть ожидающие действия во вкладке «Мои»."
            rules.take(4).forEach{r->Engine.issue(c,r)?.let{reasons+=r.name+" · "+it}}
            Engine.history(c).firstOrNull{named==null || it.contains(named.name)}?.let{reasons+="Последняя запись в журнале · "+it}
        }
        if(voice || !scenarios){
            if(!p.ttsEnabled)reasons+="Озвучка выключена."
            if(Modes.effective(c)==Mode.QUIET)reasons+="Действует тишина. Проверь режим Jarvis, тихие часы и «Не беспокоить»."
            else if(!Modes.canSpeakProactively(c))reasons+="Самостоятельная озвучка работает только в фоновом режиме."
            if(p.headphonesOnly && !Speaker.headphonesConnected(c))reasons+="Разрешено чтение только в наушниках, они не подключены."
            if(("сводк" in t) && !c.option("briefVoice",false))reasons+="Чтение сводок выключено."
            if("микрофон" in t || "лайв" in t || "live" in t || "слыш" in t){
                if(c.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=android.content.pm.PackageManager.PERMISSION_GRANTED)reasons+="Микрофон не разрешён."
                if(!Models.voiceReady(c))reasons+="Для Live настрой Groq или Cloudflare."
                reasons+="Последний вход · "+InputProfile.route.ifBlank{"не определён"}+". Пауза "+c.pauseMs()+" мс."
            }
        }
        if(!m.areNotificationsEnabled())reasons+="Уведомления 4LIFE заблокированы в Android."
        if(Build.VERSION.SDK_INT>=31 && !c.getSystemService(AlarmManager::class.java).canScheduleExactAlarms())reasons+="Точные сигналы недоступны, возможна задержка."
        if("напом" in t || "уведом" in t){
            reasons+=reminderStatus(c,t)
        }
        return if(reasons.isEmpty())"Сейчас явных ограничений не вижу. Причину прошлого сбоя без записи установить не могу."
            else "Проверка текущего состояния\n"+reasons.distinct().joinToString("\n")
    }
    @Composable fun Options(c:Context){
        val p=consent(c)
        fun flag(k:String,on:Boolean){p.edit().putBoolean(k,on).apply()}
        Fold("Контекст и инициатива"){
            Text("По команде «Что сейчас важно?» учитываю план и фокус. Для дополнительных данных выбери источники.",color=Dim,fontSize=13.sp)
            for((k,n,note) in listOf(
                Triple("places","Знакомые места","Только название метки из «Сценарии → Действия», если доступна свежая позиция."),
                Triple("usage","Экранное время","Название и время самого используемого приложения за день. Нужен доступ к статистике."),
                Triple("sendContext","Учитывать контекст в ИИ","Передавать модели режим, фокус, подключение наушников и выбранные выше данные. Координаты не передаются."))){
                var enabled by remember(k){mutableStateOf(p.getBoolean(k,false))}
                SwitchRow(n,note,enabled){flag(k,it);enabled=it}
            }
            var h by remember{mutableIntStateOf(Controls.current(c,"initiativeGap").toIntOrNull()?.coerceIn(1,72)?:6)}
            Text("Перерыв между подсказками · "+h+" ч")
            ArtSlider(h.toFloat(),{h=it.roundToInt();prefs(c).edit().putString("initiativeGap",h.toString()).apply()},1f..72f)
            Text("Интенсивность меняется в «Поведении». Во время фокуса, тихих часов и записи голоса подсказок нет.",fontSize=13.sp,color=Dim)
        }
    }
}
