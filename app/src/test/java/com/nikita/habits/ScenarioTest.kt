package com.nikita.habits

import android.os.Looper
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import java.time.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class ScenarioTest{
    private val c get()=RuntimeEnvironment.getApplication()
    private fun idle(){Shadows.shadowOf(Looper.getMainLooper()).idle()}
    private fun save(r:Rule){check(Rules.save(c,r)==null)}
    private val marker="тест сценария "+java.util.UUID.randomUUID()
    @org.junit.Before fun fresh(){
        prefs(c).edit().remove(Rules.KEY).apply()
        Engine.level(c,2)
        Engine.clearHistory(c)
    }
    private fun work()=Rule(name="Проверка",arg="я дома",auto=true,steps=listOf(Step(Act.TASK,marker)))
    private fun count()=ItemRepository.get(c).all().count{it.title==marker}

    @Test fun allTemplatesAndBounds(){
        val items=Rules.templates()
        check(items.size==6 && items.all{it.issue()==null})
        check(Rules.decode(Rules.encode(items))==items)
        check(runCatching{Rules.decode(Rules.encode(items+items.first()))}.isFailure)
        check(work().copy(steps=listOf(Step(Act.WAIT))).issue()!=null)
        check(work().copy(trigger=Trigger.OPEN,steps=listOf(Step(Act.OPEN,"org.example"))).issue()!=null)
        check(!Step(Act.VOLUME,"105").valid() && !Step(Act.DIAL,"*123#").valid())
        check(!Step(Act.REMIND,"-1","no").valid() && !Step(Act.ALARM,"24:99").valid())
        check(work().copy(trigger=Trigger.FINISH,steps=listOf(Step(Act.FOCUS))).issue()!=null)
    }
    @Test fun midnightAndDayMask(){
        val r=work().copy(days=1,from="22:00",until="06:00")
        val monday=LocalDate.of(2026,12,28)
        check(!r.matchesTime(monday.atTime(3,0)))
        check(r.matchesTime(monday.atTime(22,0)))
        check(r.matchesTime(monday.plusDays(1).atTime(5,59)))
        check(!r.matchesTime(monday.plusDays(1).atTime(6,0)))
        check(!r.matchesTime(monday.plusDays(1).atTime(22,0)))
    }
    @Test fun schedulerResolvesNightAndDistantEvents(){
        val monday=LocalDate.of(2026,12,28)
        val zone=ZoneId.of("Asia/Yekaterinburg")
        fun at(day:Long,h:Int)=monday.plusDays(day).atTime(h,0).atZone(zone).toInstant().toEpochMilli()
        val r=work().copy(trigger=Trigger.END,arg="сон")
        val item=Item("night",ItemType.EVENT,"Сон",time="23:00",durationMin=480,repeatDays=setOf(1))
        check(r.due(at(1,2),listOf(item),zone)==at(1,7))
        check(r.due(at(1,7),listOf(item),zone)==at(8,7))
        check(r.copy(trigger=Trigger.START).due(at(0,22),listOf(item),zone)==at(0,23))
        check(r.due(at(0,22),listOf(item.copy(status=ItemStatus.ARCHIVED)),zone)==null)
        check(r.due(at(0,22),listOf(item.copy(repeatDays=emptySet(),date=monday.plusDays(60).toString())),zone)==at(61,7))
        check(r.copy(trigger=Trigger.TIME,arg="07:00",days=1).due(at(0,7),emptyList(),zone)==at(7,7))
    }
    @Test fun voiceIsPreviewOnly(){
        val t="Джарвис, когда я подключаю наушники после шести вечера, включай музыку и рассказывай, какие дела остались."
        check(SceneVoice.command(c,t)!!.contains("Черновик"))
        val r=Engine.draft!!
        check(r.from=="18:00" && r.trigger==Trigger.HEADSET && !r.auto)
        check(r.steps.map{it.act}==listOf(Act.MODE,Act.PLAY,Act.PLAN))
        check(Rules.all(c).isEmpty())
        save(r)
        SceneVoice.command(c,"измени сценарий Наушники после 19:30")
        check(Engine.draft!!.from=="19:30" && Rules.all(c).single().from=="18:00")
        check(SceneVoice.command(c,"что дальше")==null)
        check(SceneVoice.command(c,"напиши короткий рассказ")==null)
    }
    @Test fun oneShotApprovalAndDisabledRule(){
        val r=work()
        save(r)
        check(Engine.level(c)==2)
        Engine.request(c,r)
        Engine.request(c,r)
        check(Engine.requests.size==1 && count()==0)
        val p=Engine.requests.single()
        Engine.approve(c,p,true)
        Engine.approve(c,p,true)
        idle()
        check(count()==1)
        save(r.copy(enabled=false))
        Engine.request(c,r)
        idle()
        check(count()==1 && Engine.requests.isEmpty())
    }
    @Test fun automaticAndSensitive(){
        Engine.level(c,4)
        val r=work()
        save(r)
        SceneVoice.command(c,"я дома")
        SceneVoice.command(c,"я дома")
        idle()
        check(count()==1)
        SceneVoice.command(c,"поставь будильник на семь утра")
        check(Engine.requests.single().rule.steps.single()==Step(Act.ALARM,"07:00"))
        SceneVoice.command(c,"позвони +7 999 123 45 67")
        check(Engine.requests.last().rule.steps.single()==Step(Act.DIAL,"+79991234567"))
        check(Engine.history(c).none{it.contains("999")})
        Engine.level(c,0)
        check(Engine.requests.isEmpty())
        check(SceneVoice.command(c,"включи фонарик")!!.contains("отключены"))
    }
    @Test fun backupsNeverRearm(){
        val r=work()
        save(r)
        device(c).edit().putString("place.home","private-location").apply()
        val data=SettingsBackup.export(c,false)
        check(!data.toString().contains("private-location"))
        SettingsBackup.restore(c,data)
        check(Rules.all(c).single()==r.copy(enabled=false,auto=false))
        val bad=JSONObject(data.toString())
        bad.getJSONObject("card").put(Rules.KEY,"[{}]")
        check(runCatching{SettingsBackup.restore(c,bad)}.isFailure)
        check(!Rules.all(c).single().enabled)
    }
    @Test fun lowBatteryEdge(){
        Engine.level(c,3)
        val r=work().copy(trigger=Trigger.LOW,arg="20")
        save(r)
        Engine.signal(c,Trigger.LOW,"18",19)
        idle()
        check(count()==0)
        Engine.signal(c,Trigger.LOW,"19",20)
        idle()
        check(count()==1)
    }
    @Test fun delayOnceAndCancel(){
        Engine.level(c,3)
        val r=work().copy(steps=listOf(Step(Act.WAIT,"2"))+work().steps)
        save(r)
        Engine.request(c,r)
        idle()
        val p=c.getSharedPreferences("sceneRuns",0)
        val k="wait."+r.id
        check(p.contains(k) && count()==0)
        p.edit().putLong(k,System.currentTimeMillis()-500).apply()
        Engine.tick(c)
        Engine.tick(c)
        idle()
        check(count()==1 && !p.contains(k))
        Engine.request(c,r,manual=true)
        idle()
        check(p.contains(k))
        save(r.copy(enabled=false))
        check(!p.contains(k))
    }
    @Test fun conflictingStepsHaveStableWinner(){
        Engine.level(c,3)
        val first=work().copy(trigger=Trigger.POWER,steps=listOf(Step(Act.MODE,"BACKGROUND")))
        val second=first.copy(id="second",name="Другое правило",steps=listOf(Step(Act.MODE,"QUIET")))
        save(first);save(second)
        Engine.signal(c,Trigger.POWER)
        idle()
        check(Modes.selected(c)==Mode.BACKGROUND)
        check(Engine.history(c).any{"одновременно" in it})
    }
    @Test fun focusAndModeRestore(){
        Engine.level(c,4)
        val r=Rules.templates()[1].copy(auto=true)
        save(r)
        Engine.request(c,r,manual=true)
        idle()
        check(FocusLog.current(c)!!.optLong("until")>System.currentTimeMillis())
        check(Modes.selected(c)==Mode.QUIET)
        FocusLog.stop(c,true)
        check(Modes.selected(c)==Mode.ACTIVE)
        Engine.request(c,r,manual=true)
        idle()
        Modes.set(c,Mode.BACKGROUND)
        FocusLog.stop(c,true)
        check(Modes.selected(c)==Mode.BACKGROUND)
    }
    @Test fun notificationProtection(){
        check(!Alerts.allowed("com.some.app","Мой Банк"))
        check(!Alerts.allowed("org.example.wallet","Приложение"))
        check(!Alerts.clean("Подтверждение входа") && !Alerts.clean("1 2 3 4 5"))
        check(Alerts.clean("Буду через час") && Alerts.clean(""))
        check(!Alerts.canRead(c))
        check(SceneVoice.redact("Ответь в телегу текст личное")=="Личная команда для телефона")
        SceneVoice.command(c,"ответь в телегу текст привет")
        check(Alerts.reply==null)
    }

    @Test fun delayedSensitiveStepStillAsks(){
        Engine.level(c,4)
        val r=work().copy(steps=listOf(Step(Act.WAIT,"1"),Step(Act.DIAL,"12345")))
        save(r)
        Engine.request(c,r)
        idle()
        c.getSharedPreferences("sceneRuns",0).edit().putLong("wait."+r.id,System.currentTimeMillis()-1000).apply()
        Engine.tick(c)
        check(Engine.requests.single().index==1)
        save(r.copy(enabled=false))
        check(Engine.requests.isEmpty())
    }
    @Test fun actualAlarmAndNoReplay(){
        Engine.level(c,3)
        val now=LocalDateTime.now().withSecond(0).withNano(0)
        val r=work().copy(trigger=Trigger.TIME,arg=minToHhmm(now.hour*60+now.minute))
        save(r)
        val key="due."+r.id
        val s=c.getSharedPreferences("sceneRuns",0)
        check(s.getLong(key,0L)>System.currentTimeMillis())
        s.edit().putLong(key,now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()).apply()
        Engine.tick(c)
        Engine.tick(c)
        idle()
        check(count()==1 && s.getLong(key,0L)>System.currentTimeMillis())
    }
    @Test fun privateCommandsNeverSendAutomatically(){
        Engine.level(c,4)
        val msg="Напиши смс +79991234567 текст буду через час"
        SceneVoice.command(c,msg)
        check(Engine.requests.single().rule.steps.single()==Step(Act.SMS,"+79991234567","буду через час"))
        check(!SceneVoice.redact(msg).contains("999"))
        check(!Engine.history(c).toString().contains("через час"))
        check(Engine.approve(c,Engine.requests.single(),false)=="Отменено.")
        check(Engine.requests.isEmpty())
        check(SceneVoice.command(c,"яркость 45 процентов")!!.contains("подтверждение"))
        check(Engine.requests.single().rule.steps.single()==Step(Act.BRIGHT,"45"))
    }
}
