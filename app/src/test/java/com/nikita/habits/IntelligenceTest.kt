package com.nikita.habits

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import org.json.*
import kotlinx.coroutines.*
import java.time.*
import android.app.KeyguardManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class IntelligenceTest{
    private val c get()=RuntimeEnvironment.getApplication()
    private val today=LocalDate.of(2026,12,28)

    @Test fun timingAndAdaptation(){
        val quiet=ShortArray(320)
        val speech=ShortArray(320){1000}
        fun end(ms:Int,auto:Boolean,inner:Int,words:Int=25):Int{
            val g=SpeechGate(false,ms,auto)
            repeat(words){g.feed(speech,320)}
            repeat(inner){check(g.feed(quiet,320)==null)}
            repeat(5){g.feed(speech,320)}
            for(i in 1..120){
                val result=g.feed(quiet,320)
                if(result!=null){
                    check(g.lastWait==i*20)
                    check(result.size==(words+inner+5+if(auto)6 else i)*640)
                    return g.lastWait
                }
            }
            error("gate stuck")
        }
        check(end(1,false,0)==200)
        check(end(440,true,0)==440)
        check(end(440,true,9)>440)
        check(end(440,true,0,6)>440)
        check(end(3500,true,0)==2200)
        check(c.pauseMs()==440)
        prefs(c).edit().putString("pauseMs","1100").apply()
        check(c.pauseMs()==1100)
        check(incomplete("Перенеси на...") && !incomplete("Поставь на завтра."))
        check(joinSpeech("Хочу в.","кино")=="Хочу в кино")
        check(usableTranscript("Да!"))
    }

    private fun chunk(d:JSONObject,reason:String?=null):String{
        val part=JSONObject().put("delta",d).put("finish_reason",reason?:JSONObject.NULL)
        return "data: "+JSONObject().put("choices",JSONArray().put(part))+"\n\n"
    }
    @Test fun speechBeforeEnd()=runBlocking{
        val source=": keep-alive\n"+chunk(JSONObject().put("reasoning","private"))+
            chunk(JSONObject().put("content","В 17:30."))+
            chunk(JSONObject().put("content"," Есть "))+
            chunk(JSONObject().put("content","1.5 часа."),"stop")+"data: [DONE]\n"
        val parts=mutableListOf<String>()
        val r=readChatStream(source.reader().buffered()){parts.add(it)}
        check(parts==listOf("В 17:30.","Есть 1.5 часа."))
        check(r.text==parts.joinToString(" ") && r.toolCalls.isEmpty())
        check(runCatching{readChatStream(chunk(JSONObject().put("content","Неполно")).reader().buffered()){} }.isFailure)
    }

    @Test fun streamedTools()=runBlocking{
        fun tool(n:Int,id:String?,name:String?,args:String):JSONObject{
            val fn=JSONObject().put("name",name).put("arguments",args)
            return JSONObject().put("index",n).put("id",id).put("function",fn)
        }
        val a=chunk(JSONObject().put("tool_calls",JSONArray()
            .put(tool(0,"id0","update_","{\"id\":")).put(tool(1,"id1","get_schedule","{"))))
        val b=chunk(JSONObject().put("tool_calls",JSONArray()
            .put(tool(1,null,null,"}")).put(tool(0,null,"item","\"x\"}"))),"tool_calls")
        val r=readChatStream((a+b+"data: [DONE]\n").reader().buffered()){error("Spoke tool arguments")}
        check(r.toolCalls.map{it.name}==listOf("update_item","get_schedule"))
        check(r.toolCalls[0].args=="""{"id":"x"}""")
        check(runCatching{readChatStream((a+"data: [DONE]\n").reader().buffered()){} }.isFailure)
    }

    @Test fun recoveryProtectsCalendar(){
        val now=today.atTime(8,0)
        val fixed=Item("a",ItemType.EVENT,"Пары",time="09:00",durationMin=150,date=today.toString())
        val sleep=fixed.copy(id="night",title="Сон",time="23:00",date=today.minusDays(1).toString(),durationMin=570)
        val missed=Item("b",ItemType.TASK,"Пропущено",date=today.toString(),time="07:00",priority=3)
        val overdue=missed.copy(id="c",date=today.minusDays(1).toString(),priority=2)
        val inbox=Item("d",ItemType.TASK,"Входящие")
        val locked=inbox.copy(id="e",needsCheck=false)
        val all=listOf(inbox,missed,fixed,overdue,sleep,locked)
        val p=draftPlan(all,now,PlanRequest(false,true,true),420,780,10)
        check(p.changes.map{it.id}==listOf("b","c"))
        check(p.changes.map{it.time}==listOf("11:40","12:20"))
        check(canRemind(today.toString(),"10:00",30,now))
        check(!canRemind(today.toString(),"08:15",30,now))
        check(p.left==1 && p.valid(all,now.plusMinutes(2)))
        check(!p.valid(all.dropLast(1),now))
        check(!p.valid(all,now.plusMinutes(11)))
        check(planRequest("Я проспал на два часа. Разберись с расписанием.")?.recover==true)
        check(planRequest("Я проспал и теперь грущу")==null)
    }

    @Test fun actualConversation(){
        Shadows.shadowOf(c.getSystemService(KeyguardManager::class.java)).setIsDeviceLocked(false)
        val repo=ItemRepository.get(c)
        val tomorrow=LocalDate.now().plusDays(1)
        // The demo repository includes daily namesakes, remove only the sample entries.
        repo.delete("study")
        repo.delete("workout")
        repo.create(Item("school",ItemType.EVENT,"Учёба",date=tomorrow.toString(),time="13:00",durationMin=150))
        repo.create(Item("next",ItemType.EVENT,"Автобус",date=tomorrow.toString(),time="15:45",durationMin=15))
        val a=AssistantController(c,repo,CoroutineScope(Dispatchers.Unconfined),{},{})
        val n=repo.all().size
        a.send("Поставь тренировку на завтра.")
        check(a.messages.last().text.contains("Во сколько")){a.messages.last().text}
        a.send("После учёбы.")
        check(a.messages.last().text.contains("16:10") && a.review!=null && repo.all().size==n){a.messages.last().text}
        a.send("Давай, и напомни за полчаса.")
        val saved=repo.all().last()
        check(saved.title=="Тренировка" && saved.remindMin==30 && saved.time=="16:10" && saved.date==tomorrow.toString()){a.messages.last().text}
        a.send("Перенеси её на 18:30")
        check(a.review!=null && repo.find(saved.id)?.time=="16:10")
        a.confirmReview(true)
        check(repo.find(saved.id)?.time=="18:30")
        a.send("Напомни за час")
        check(repo.find(saved.id)?.remindMin==60 && a.review==null)
        prefs(c).edit().putString("trait.Autonomy","0").apply()
        a.send("Напомни за полчаса")
        check(a.review!=null)
        repo.update(repo.find(saved.id)!!.copy(title="Новое название"))
        a.confirmReview(true)
        check(repo.find(saved.id)?.remindMin==60)
        check(a.messages.last().text.contains("устарело"))
    }

    @Test fun memoryControls(){
        val date=today.atTime(8,0)
        val zone=ZoneId.of("UTC")
        val history=(0..4).map{
            val at=date.minusDays(it.toLong())
            HistoryEntry(at.atZone(zone).toInstant().toEpochMilli(),"done","wake","Подъём",null,null,"${at.toLocalDate()}:true","user")
        }
        val item=Item("wake",title="Подъём",doneDates=history.map{it.detail!!.substringBefore(':')}.toSet())
        val notes=observe(history,listOf(item),today,zone)
        check(notes.map{it.key}==listOf("peak","rise"))
        check(observe(history.map{it.copy(reverted=true)},listOf(item),today,zone).isEmpty())
        val repo=ItemRepository.get(c)
        check(!Insights.enabled(c) && Insights.list(c,repo).isEmpty())
        Insights.enable(c,true)
        repeat(3){Insights.voted(c,true)}
        check(Insights.list(c,repo).any{it.key=="votes"})
        Insights.change(c,"votes","private_override")
        check(!SettingsBackup.export(c,true).toString().contains("private_override"))
        check(Insights.list(c,repo).any{it.note=="private_override"})
        Insights.change(c,"votes","")
        check(Insights.list(c,repo).none{it.key=="votes"})
        Insights.enable(c,false)
        check(Insights.list(c,repo).isEmpty())
    }

    @Test fun planDecisionAndControls(){
        Shadows.shadowOf(c.getSystemService(KeyguardManager::class.java)).setIsDeviceLocked(false)
        val repo=ItemRepository.get(c)
        val task=repo.create(Item("candidate",ItemType.TASK,"Почта",priority=3))
        val a=AssistantController(c,repo,CoroutineScope(Dispatchers.Unconfined),{},{})
        a.send("Распланируй завтра")
        check(a.review!=null && repo.find(task.id)==task)
        a.send("Нет.")
        check(a.review==null && repo.find(task.id)==task)
        a.send("Распланируй завтра")
        a.confirmReview(true)
        check(repo.find(task.id)?.date==LocalDate.now().plusDays(1).toString())
        check(suggestNow(listOf(task),today.atTime(8,0),0,emptyList())==null)
        check(suggestNow(listOf(task),today.atTime(8,0),2,emptyList())!=null)
    }

    @Test fun daysAndShortcuts(){
        val busy=Item("m",ItemType.EVENT,"Пары",time="10:00",durationMin=120,date=today.toString())
        val meeting=busy.copy(id="n",title="Практика",time="11:00",durationMin=90)
        val week=weekWindows(listOf(busy,meeting),today.atTime(9,30),today,540,1260)
        check(week.length()==7 && week.getJSONObject(0).getInt("conflicts")==1)
        check(week.getJSONObject(0).getInt("free_min")==540 && week.getJSONObject(0).getString("longest")=="12:30–21:00")
        check(week.getJSONObject(1).getInt("free_min")==720)
        val call=ToolCall("test","create_item","{}")
        val response="""{"ok":true,"conflicts_with":[]}"""
        val actions=listOf("Добавлено · Чтение")
        check(quickReceipt("Добавь чтение",call,response,actions)=="Добавлено, Чтение.")
        check(quickReceipt("Добавь чтение и поход",call,response,actions)==null)
        check(quickReceipt("Добавь чтение",call,response.replace("[]","[1]"),actions)==null)
        check(quickReceipt("Добавь чтение",call,"{}",actions)==null)
    }

    @Test fun noAccidentalSlot(){
        check(SlotQuestion.parse("Поставь будильник на завтра",today)==null)
        check(SlotQuestion.parse("Запланируй тренировку в 17:00 завтра",today)==null)
        val q=SlotQuestion("Чтение",today)
        val x=Item("a",ItemType.EVENT,"Учёба",time="09:00",durationMin=60,date=today.toString())
        check(q.after("учёбы",listOf(x,x.copy(id="b")),today.atTime(7,0),10,1260).second==null)
        check(q.after("учёбы",listOf(x.copy(durationMin=null)),today.atTime(7,0),10,1260).second==null)
    }

    @Test fun stableBackground(){
        val g=SpeechGate(false,440,true)
        val background=ShortArray(320){300}
        repeat(1600){check(g.feed(background,320)==null)}
        check(!g.capturing)
        repeat(15){check(g.feed(ShortArray(320){1400},320)==null)}
        check(g.capturing)
        var n=0
        repeat(30){if(g.feed(background,320)!=null)n++}
        check(n==1)
    }

    @Test fun timingsAreEphemeral(){
        Delays.clear()
        val trace=Timing("Live",440)
        trace.startRecognition()
        trace.recognized()
        trace.requested()
        trace.started(voiceNow()+80)
        trace.complete()
        val sample=Delays.samples.single()
        check(sample.total!!>=520 && sample.synth!!>=80)
        repeat(10){Timing("Test").complete()}
        check(Delays.samples.size==6)
        Delays.clear()
        check(Delays.samples.isEmpty())
    }
}
