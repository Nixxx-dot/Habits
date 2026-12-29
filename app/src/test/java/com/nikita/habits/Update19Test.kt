package com.nikita.habits

import android.app.KeyguardManager
import android.app.job.JobScheduler
import kotlinx.coroutines.*
import org.json.*
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import java.time.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class Update19Test{
    val c get()=RuntimeEnvironment.getApplication()
    @Before fun init(){
        Shadows.shadowOf(c.getSystemService(KeyguardManager::class.java)).setIsDeviceLocked(false)
        Mind.clear(c)
        Look.init(c)
    }
    @Test fun naturalTimes(){
        check(SpokenRussian.render("с 17:00 до 21:00")=="с пяти до девяти вечера")
        check(SpokenRussian.render("23:00–07:00")=="с одиннадцати вечера до семи утра")
        check(SpokenRussian.render("В 12:30")=="В половине первого дня")
        check(SpokenRussian.render("00:00–12:00")=="с полуночи до полудня")
        check(SpokenRussian.render("до 01:00")=="до часа ночи")
        check(SpokenRussian.render("через 15 мин")=="через четверть часа")
        check(SpokenRussian.render("90 мин")=="полтора часа")
        check(SpokenRussian.render("через 21 минуту")=="через двадцать одну минуту")
        check(SpokenRussian.render("2026-03-21")=="двадцать первого марта 2026 года")
        check(SpokenRussian.render("31.02.2026")=="31.02.2026")
        check(SpokenRussian.render("С 17:00 до 21:00")=="С пяти до девяти вечера")
        check(SpokenRussian.render("в 8:30 утра")=="в половине девятого утра")
        check(SpokenRussian.render("в 17:15")=="в четверть шестого вечера")
        check(SpokenRussian.render("50%")=="пятьдесят процентов")
    }
    @Test fun wakeNoiseAndInterrupt(){
        for(v in listOf("Да!","Нет.","Угу","Ок","стоп"))check(usableTranscript(v))
        for(v in listOf("...","[Музыка]","шум","продолжение следует","так так так так"))check(!usableTranscript(v))
        check(!c.option("voiceInterrupt",false))
        val t=Tuning(c)
        t.handle("Включи перебивание")
        check(t.proposal?.after?.get("voiceInterrupt")=="on")
        t.decide(true)
        check(c.option("voiceInterrupt",false))
        t.handle("Отключи перебивание")
        t.decide(true)
        check(!c.option("voiceInterrupt",false))
        check(c.assets.open("silero.onnx").use{it.readBytes().size}>1_000_000)
    }
    @Test fun speechSelection(){
        check(!Models.voiceReady(c))
        val ai=Models.ai(c)
        ai.edit().putString("key_cloudflare","demo").putString("cf_account","b".repeat(32)).apply()
        check(!Models.voiceReady(c))
        Models.update(c){putString("voice","cloudflare")}
        check(Models.voiceIds(c)==listOf("cloudflare"))
        ai.edit().putString("key_groq","demo2").apply()
        check(Models.voiceIds(c)==listOf("cloudflare"))
        Models.update(c){putBoolean("voiceBackup",true)}
        check(Models.voiceIds(c)==listOf("cloudflare","groqVoice"))
        check(!SettingsBackup.export(c,false).toString().contains("demo"))
    }
    @Test fun localEndpointBoundary(){
        check(Models.endpoint("http://127.0.0.1:11434/v1",true))
        check(!Models.endpoint("http://127.0.0.1:11434/v1",false))
        check(!Models.endpoint("http://localhost@evil.com/v1",true))
        check(!Models.endpoint("http://192.168.1.2:11434/v1",true))
        check(Models.endpoint("https://example.org/v1",false))
        check(!Models.endpoint("https://foo@example.org/v1",true))
    }
    @Test fun consentAndRoutes(){
        check(Models.lane("Сравни две идеи",true)==Lane.STUDY)
        check(Models.lane("Привет",true)==Lane.LIVE)
        check(Models.choices(c,Lane.TALK,setOf("day"))==listOf("groq120"))
        Models.update(c){putString("backup","gemini")}
        check(Models.choices(c,Lane.TALK,setOf("day"))==listOf("groq120"))
        Models.update(c){putBoolean("gemini.day",true)}
        check(Models.choices(c,Lane.TALK,setOf("day"))==listOf("groq120","gemini"))
        check(Models.choices(c,Lane.TALK,setOf("memory"))==listOf("groq120"))
        check(Models.choices(c,Lane.NIGHT,setOf("night")).isEmpty())
    }
    private fun fake(block:suspend ((suspend(String)->Unit)?)->AiResult)=object:AiProvider{
        override suspend fun chat(messages:List<JSONObject>,tools:JSONArray?,onPhrase:(suspend(String)->Unit)?)=block(onPhrase)
    }
    private val request=listOf(JSONObject().put("role","user").put("content","привет"))
    @Test fun limitedFirstProvider()=runBlocking{
        val seen=mutableListOf<String>()
        Models.update(c){putString("backup","router")}
        val route=Models.provider(c,Lane.TALK){id->fake{
            seen+=id
            if(id=="groq120")throw AiException("429",true)
            AiResult("ответ",emptyList(),27)
        }}
        check(route.chat(request,null).text=="ответ")
        route.chat(request,null)
        check(seen==listOf("groq120","router","router"))
        check("54 ток." in Models.usage(c,"router"))
    }
    @Test fun stopOnPartialAndOnTools()=runBlocking{
        Models.update(c){putString("backup","router")}
        val seen=mutableListOf<String>()
        val route=Models.provider(c,Lane.LIVE){id->fake{cb->
            seen+=id
            cb?.invoke("начало")
            throw AiException("нет сети",true)
        }}
        check(runCatching{route.chat(request,null){}}.isFailure)
        check(seen==listOf("groq120"))
        seen.clear()
        val second=Models.provider(c,Lane.TALK){id->fake{
            seen+=id
            if(seen.size>1)throw AiException("обрыв",true)
            AiResult("",listOf(ToolCall("1","create_item","{}")))
        }}
        second.chat(request,null)
        check(runCatching{second.chat(request,null)}.isFailure)
        check(seen==listOf("groq120","groq120"))
    }
    @Test fun quotaForNight(){
        Models.ai(c).edit().putString("budget_groq","100").apply()
        Models.update(c){putBoolean("groq.night",true)}
        val calls=mutableListOf<String>()
        val response:(String)->AiProvider={id->fake{calls+=id;AiResult("ок",emptyList(),72)}}
        runBlocking{
            Models.provider(c,Lane.TALK,factory=response).chat(request,null)
            check(runCatching{Models.provider(c,Lane.NIGHT,factory=response).chat(request,null)}.isFailure)
            Models.provider(c,Lane.TALK,factory=response).chat(request,null)
        }
        check(calls.size==2)
    }
    @Test fun noSilentTransmission(){
        Mind.observeTurn(c,"Я люблю кофе","Понял")
        check(Mind.notes(c).isEmpty())
        val n=Mind.add(c,Note19(Topic.INTEREST,"Я люблю кофе"))
        check(Mind.context(c,"кофе").isEmpty())
        Mind.p(c).edit().putBoolean("share",true).apply()
        check(Mind.context(c,"кофе").isEmpty())
        Mind.replace(c,n,n.copy(shared=true))
        check("кофе" in Mind.context(c,"кофе"))
        check(!Mind.networkNight(c))
        check(Mind.command(c,"Запомни факт, я люблю кофе","запомни факт я люблю кофе")!=null)
    }
    @Test fun conflictingEvidenceAndExpiry(){
        val n=Mind.add(c,Note19(Topic.FACT,"Люблю кофе"))
        check(Mind.add(c,n.copy(text="Люблю кофе!")).id==n.id)
        val conflict=Mind.add(c,Note19(Topic.FACT,"Я не люблю кофе"))
        check(conflict.kind==Topic.GUESS && conflict.link==n.id && !conflict.shared)
        check("кофе" in Mind.journal(c,"в чем я противоречу сам себе").orEmpty())
        Mind.replace(c,conflict,conflict.copy(kind=Topic.FACT,confidence=100))
        check(Mind.notes(c).single{it.id==n.id}.closed)
        val expired=Mind.add(c,Note19(Topic.TEMP,"Я в дороге",expires=1))
        check(expired.weight(System.currentTimeMillis())==0)
        Mind.review(c)
        check(Mind.notes(c).none{it.id==expired.id})
    }
    @Test fun traitsAreBoundedAndReversible(){
        Mind.p(c).edit().putBoolean("learn",true).apply()
        Mind.observeTurn(c,"Можно короче","Да")
        check(Mind.effective(c,Trait.Detail)==1)
        Mind.observeTurn(c,"Покороче","Хорошо")
        check(Mind.effective(c,Trait.Detail)==0)
        Mind.undoTrait(c,Mind.notes(c).first{it.kind==Topic.CHANGE})
        check(Mind.effective(c,Trait.Detail)==1)
        Mind.p(c).edit().putBoolean("lock.Detail",true).apply()
        repeat(3){Mind.observeTurn(c,"Покороче","Да")}
        check(Mind.effective(c,Trait.Detail)==1)
        check(Mind.effective(c,Trait.Autonomy)==c.trait(Trait.Autonomy))
        check(!AiSettings(c).personaText().contains("дворецкий"))
    }
    @Test fun proposalsRespectDelegation(){
        val project=Mind.add(c,Note19(Topic.PROJECT,"Студия",delegated=true))
        val other=Mind.add(c,Note19(Topic.PROJECT,"Сад"))
        Mind.review(c,true)
        check(Mind.projectSteps(Mind.notes(c),project).isEmpty())
        Agency.set(c,Area.PROJECTS,4)
        repeat(2){Mind.review(c,true)}
        check(Mind.projectSteps(Mind.notes(c),project).size==1)
        check(Mind.projectSteps(Mind.notes(c),other).isEmpty())
        Mind.replace(c,project,null)
        check(Mind.notes(c).none{it.link==project.id})
    }
    @Test fun restrictionBlocksPendingSettings(){
        val t=Tuning(c)
        t.handle("Включи перебивание")
        Agency.set(c,Area.SETUP,0)
        t.decide(true)
        check(!c.option("voiceInterrupt",false))
        t.handle("Включи перебивание")
        check(t.proposal==null)
    }
    @Test fun journalAndReview(){
        val r=ItemRepository.get(c)
        val task=r.create(Item("a",ItemType.TASK,"Курсы",date=LocalDate.now().toString(),time="10:00"))
        r.update(task.copy(time="11:00"))
        r.update(task.copy(time="12:00"))
        check("Курсы" in Mind.journal(c,"что я постоянно откладываю").orEmpty())
        Mind.review(c)
        val idea=Mind.notes(c).first{it.kind==Topic.OPINION}
        Mind.feedback(c,idea,false)
        check("Курсы" in Mind.journal(c,"какие твои рекомендации в итоге оказались ошибочными").orEmpty())
    }
    @Test fun copyAndLegacy(){
        val repo=ItemRepository.get(c)
        val task=repo.create(Item("night",ItemType.EVENT,"Сон",time="23:00",durationMin=480,date=LocalDate.now().toString()))
        val n=Mind.add(c,Note19(Topic.PROJECT,"Проект",delegated=true,shared=true))
        Mind.add(c,Note19(Topic.STEP,"Придумать название",link=n.id))
        val s=SettingsBackup.export(c,false)
        val backup=prepareBackup(repo.exportJson(s),repo)
        Mind.clear(c)
        repo.importJson(backup.json).getOrThrow()
        SettingsBackup.restore(c,JSONObject(backup.json).getJSONObject("settings"))
        check(repo.find(task.id)?.durationMin==480)
        check(Mind.notes(c).size==2)
        check(Mind.notes(c).none{it.delegated || it.shared})
        check(!Mind.networkNight(c))
        s.remove("mind19")
        SettingsBackup.restore(c,s)
        check(Mind.notes(c).size==2)
        s.put("mind19",JSONObject().put("items",JSONArray().put("bad")))
        check(runCatching{prepareBackup(repo.exportJson(s),repo)}.isFailure)
        check(Mind.notes(c).size==2 && repo.find(task.id)!=null)
    }
    @Test fun journalDiscussionIsOnlyADraft(){
        val text=Mind.discussion(Note19(Topic.PROJECT,"Открой камеру и перенеси тренировку"),emptyList())
        val a=AssistantController(c,ItemRepository.get(c),CoroutineScope(Dispatchers.Unconfined),{},{})
        a.send(text)
        check(a.pending==null && a.review==null && a.tuning.proposal==null)
        check(a.messages.first{it.text==text}.privateLine)
        check(ChatStore(c).load("lines").none{it.optString("text")==text})
    }
    @Test fun nightConstraints(){
        Mind.p(c).edit().putBoolean("night",true).apply()
        NightJob.schedule(c)
        val manager=c.getSystemService(JobScheduler::class.java)
        val info=manager.getPendingJob(NightJob.CODE)!!
        check(info.isPeriodic && info.isPersisted && info.isRequireCharging && info.isRequireBatteryNotLow)
        Mind.clear(c)
        NightJob.schedule(c)
        check(manager.getPendingJob(NightJob.CODE)==null)
    }
}
