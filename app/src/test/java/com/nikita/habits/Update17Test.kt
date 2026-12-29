package com.nikita.habits

import android.app.KeyguardManager
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import kotlinx.coroutines.*
import org.json.*
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import java.io.File
import java.time.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class Update17Test {
    private val c get()=RuntimeEnvironment.getApplication()
    private val lock get()=Shadows.shadowOf(c.getSystemService(KeyguardManager::class.java))
    private fun assistant()=AssistantController(c,ItemRepository.get(c),CoroutineScope(Dispatchers.Unconfined),{},{})
    @Before fun init(){lock.setIsDeviceLocked(false);Look.init(c)}

    @Test fun guideAndUndo(){
        val a=assistant()
        a.send("Джарвис, настрой себя!")
        check(a.tuning.stage==0)
        val answers=listOf("С двух до десяти","Только в наушниках","09:00–18:00","45 и 5",
            "На вы, с юмором","Каждые 4 часа","Свободное время")
        for((i,phrase) in answers.withIndex()){
            check(a.tuning.stage==i){a.messages.last().text}
            a.send(phrase)
        }
        check(a.tuning.proposal!=null){a.messages.last().text}
        check(!Modes.quietHoursOn(c))
        a.send("примени")
        check(a.messages.last().text.startsWith("Готово.")){a.messages.last().text}
        check(Modes.quietFrom(c)=="02:00" && Modes.quietTo(c)=="10:00")
        check(GigaPrefs.briefTime(c,"morning")==LocalTime.of(10,5))
        check(Modes.selected(c)==Mode.BACKGROUND && c.option("briefVoice",false))
        check(c.trait(Trait.Style)==2 && c.trait(Trait.Humor)==2)
        check(prefs(c).getString("focusMin","")=="45" && prefs(c).getInt("break",0)==5)
        check(homeLayout(c,8).first()=="free")
        check(a.store.load("lines").isEmpty())
        a.send("Верни как было")
        check(!Modes.quietHoursOn(c) && !Controls.saved(c))
        check(!c.option("briefVoice",false) && c.trait(Trait.Initiative)==0)
    }
    @Test fun quietDialogAndCancellation(){
        val t=Tuning(c)
        check(t.handle("Не беспокой меня ночью, а утром рассказывай план")!!.contains("сколько"))
        check(t.handle("23:30–07:10")!!.contains("план",true))
        t.handle("текстом")
        val plan=checkNotNull(t.proposal)
        check(plan.after["morning_time"]=="07:15")
        t.handle("отмена")
        check(!t.waiting && !Modes.quietHoursOn(c))
        check(t.handle("Напомни про ночную сводку в 9")==null)
        check(t.handle("Что я говорил про микрофон телефона?")==null)
    }
    @Test fun safeSettings(){
        for(v in listOf(mapOf("key_groq" to "unsafe"),mapOf("trait.Autonomy" to "2"),
            mapOf("sharing" to "on"),mapOf("module.Smart" to "off"),mapOf("layout.0" to "free,free"),
            mapOf("pauseMs" to "150"),mapOf("quiet_to" to "25:60"),
            mapOf("quiet_on" to "on","briefVoice" to "on","mode" to "BACKGROUND","morning_time" to "06:00")))
            check(runCatching{Controls.plan(c,v)}.isFailure)
        val p=Controls.plan(c,mapOf("pauseMs" to "300"))
        check(runCatching{Controls.apply(c,p.copy(at=p.at-601000))}.isFailure)
        lock.setIsDeviceLocked(true)
        check(runCatching{Controls.apply(c,p)}.isFailure)
        lock.setIsDeviceLocked(false)
        prefs(c).edit().putString("pauseMs","380").apply()
        check(runCatching{Controls.apply(c,p)}.isFailure)
        check(c.pauseMs()==380)
    }
    @Test fun mixedChangesAndManualOverride(){
        val p=Controls.plan(c,mapOf("theme" to "Mint","size" to "110","radius" to "10",
            "inputRoute" to "phone","pauseMs" to "320","tts_rate" to "110","tts_volume" to "70","pitch" to "95"))
        val old=Look.value
        Controls.apply(c,p)
        check(Look.value.name=="Mint" && Look.value.size==110 && Look.value.radius==10)
        check(AiSettings(c).ttsRate==1.1f && AiSettings(c).ttsVolume==.7f && GigaPrefs.pitch(c)==.95f)
        check(c.pauseMs()==320)
        SettingsBackup.validate(SettingsBackup.export(c,false))
        Controls.undo(c)
        check(Look.value==old && c.pauseMs()==440)
        Controls.apply(c,p)
        prefs(c).edit().putString("pauseMs","290").apply()
        check("Позже" in Controls.undo(c) && c.pauseMs()==290)
    }
    @Test fun localVoiceShortcutAndFocus(){
        val a=assistant()
        a.send("Поставь паузу в Live на 320 мс")
        check(a.tuning.proposal?.after?.get("pauseMs")=="320"){a.messages.last().text}
        a.tune(true)
        check(c.pauseMs()==320)
        a.send("Таймер фокуса на 25 минут")
        a.tune(true)
        FocusLog.start(c,null)
        val f=checkNotNull(FocusLog.current(c))
        check(f.getLong("until")-f.getLong("start") in 1499000..1500000)
        check(runCatching{Controls.plan(c,mapOf("module.Focus" to "off"))}.isFailure)
        check(!Awareness.allowed(c))
        FocusLog.stop(c,false)
    }
    @Test fun memorySourceAndSharing(){
        val f=Fact.note("Идея для тренировок в зале","Диалог").copy(share=true)
        val g=Fact.note("Моя цель — пробежать марафон","Вручную").copy(links=listOf(f.id))
        check(f.kind==Kind.IDEA && g.kind==Kind.GOAL)
        Knowledge.save(c,f);Knowledge.save(c,g)
        check(Knowledge.linked(c,f).single()==g)
        check(Knowledge.context(c,"тренировка").isEmpty())
        Knowledge.settings(c).edit().putBoolean("sharing",true).apply()
        check(Knowledge.context(c,"фитнес").single().fact==f)
        lock.setIsDeviceLocked(true)
        check(Knowledge.context(c,"фитнес").isEmpty())
        lock.setIsDeviceLocked(false)
        val backup=SettingsBackup.export(c,false)
        Knowledge.remove(c,f)
        check(Knowledge.all(c).single().links.isEmpty())
        SettingsBackup.restore(c,JSONObject(backup.toString()))
        check(Knowledge.all(c).size==2 && Knowledge.all(c).none{it.share})
        check(!Knowledge.settings(c).getBoolean("sharing",false))
        check(Knowledge.linked(c,g).single()==f.copy(share=false))
        check(runCatching{Knowledge.remove(c,f)}.isFailure)
        check(runCatching{Knowledge.decode(JSONArray().put(f.json()).put(f.json()))}.isFailure)
    }
    @Test fun chronologicalAndDocumentSearch(){
        val today=LocalDate.of(2026,1,7)
        val timestamp=today.minusMonths(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val f=Fact.note("Люблю писать музыку","Чат").copy(time=timestamp)
        val doc=Fact("План","Введение ".repeat(1200)+"Хронометраж записи 4 минуты.",Kind.DOCUMENT)
        val rows=listOf(doc,f)
        check(Knowledge.search(rows,"Что я говорил месяц назад",today=today).single().fact==f)
        check(Knowledge.search(rows,"мелодия").first().fact==f)
        check("4 минуты" in Knowledge.search(rows,"хронометраж").first().fragment)
        check(Knowledge.search(rows,"вчера",today=today).isEmpty())
    }
    @Test fun archiveIsOptionalAndSeparate(){
        val text="Я люблю прогуливаться по вечерам"
        Knowledge.rememberUtterance(c,text)
        check(Knowledge.archive(c).isEmpty())
        Knowledge.settings(c).edit().putBoolean("archive",true).apply()
        Knowledge.rememberUtterance(c,"мой пароль 123456")
        Knowledge.rememberUtterance(c,text)
        Knowledge.rememberUtterance(c,text)
        check(Knowledge.archive(c).single().body==text)
        check(text !in SettingsBackup.export(c,false).toString())
        Knowledge.clearArchive(c)
        check(Knowledge.archive(c).isEmpty())
    }
    @Test fun habitsContextAndDiagnostics(){
        val now=LocalDate.now()
        val habit=Item("h",title="Бег",createdAt=1L,doneDates=(1L..7L).map{now.minusDays(it).toString()}.toSet())
        check(Awareness.trend(listOf(habit),now)?.contains("7 из 7")==true)
        val sleep=Item("s",ItemType.EVENT,"Сон",time="23:30",durationMin=480,date=now.minusDays(1).toString(),needsCheck=false)
        check("Сон" in Awareness.glance(c,listOf(sleep),now.atTime(3,0)))
        val a=assistant()
        a.send("Почему Live меня не слышит?")
        check("Groq" in a.messages.last().text)
        check(SectionSearch.match("Микрофон и Live","пауза"))
        check(SectionSearch.match("Обновления · доступна 1.0.52","apk"))
        check(!SectionSearch.match("Резервная копия","микрофон"))
    }
    @Test fun textLayerOfPdf(){
        val file=File(c.cacheDir,"text.pdf")
        PDFBoxResourceLoader.init(c)
        PDDocument().use{doc->
            val page=PDPage()
            doc.addPage(page)
            PDPageContentStream(doc,page).use{content->
                content.beginText()
                content.setFont(PDType1Font.HELVETICA,12f)
                content.newLineAtOffset(25f,500f)
                content.showText("Life test")
                content.endText()
            }
            doc.save(file)
        }
        check("Life test" in Knowledge.pdfText(c,file))
        file.delete()
    }
    @Test fun undoInConversationGuardsLaterUserEdits(){
        val repo=ItemRepository.get(c)
        val a=AssistantController(c,repo,CoroutineScope(Dispatchers.Unconfined),{}, {n->repeat(n){repo.undo()}})
        val count=repo.all().size
        a.send("Поставь прогулку на завтра")
        a.send("В 16:00")
        a.send("Давай")
        check(repo.all().size==count+1){a.messages.last().text}
        a.send("Верни как было")
        check(repo.all().size==count){a.messages.last().text}
        a.send("Поставь прогулку на завтра")
        a.send("В 16:00")
        a.send("Давай")
        val item=repo.all().last()
        repo.update(item.copy(title="Моя правка"))
        a.send("Верни как было")
        check(repo.find(item.id)?.title=="Моя правка" && "История" in a.messages.last().text)
    }
    @Test fun languageAndWorkingHours(){
        val t=Tuning(c)
        t.handle("Не беспокой меня с двух до десяти")
        check(t.proposal?.after?.get("quiet_from")=="02:00")
        t.decide(false)
        t.handle("Поставь рабочие часы с 10 часов до 19 часов")
        check(t.proposal?.after?.get("begin")=="10")
        check(t.proposal?.after?.get("finish")=="19")
        t.decide(true)
        t.handle("Включи обработку речи и тихий голос")
        check(t.proposal?.after?.get("inputMode")=="speech")
        check(t.proposal?.after?.get("sensitivity")=="high")
        t.decide(false)
        check(t.handle("Создай задачу проверить микрофон телефона")==null)
        val message=t.handle("Включи озвучку и отключи точное распознавание")
        check(!t.waiting && message?.contains("Уточни")==true)
    }
    @Test fun aiSuggestionsUseTheSamePreview(){
        val t=Tuning(c)
        val call=ToolCall("123","propose_settings","""{"changes":[{"key":"pauseMs","value":"320"},{"key":"trait.Debate","value":"2"}]}""")
        t.model(listOf(call))
        check(t.proposal!=null && c.pauseMs()==440)
        t.handle("лучше пауза Live 360 мс")
        t.decide(true)
        check(c.pauseMs()==360 && c.trait(Trait.Debate)==2)
        val locked=ToolCall("124","propose_settings","""{"changes":[{"key":"shareMemoryV2","value":"on"}]}""")
        runCatching{t.model(listOf(locked))}
        check(!t.waiting && !prefs(c).getBoolean("shareMemoryV2",false))
    }
    @Test fun datedReminderEvidence(){
        val repo=ItemRepository.get(c)
        repo.create(Item("a",title="Английский",note="secret text"))
        repo.create(Item("b",title="Кино"))
        Awareness.recordReminder(c,"a","наушники",LocalDateTime.now().minusDays(1))
        Awareness.recordReminder(c,"b","тишина")
        val past=Awareness.reminderStatus(c,"вчера английский")
        check("наушники" in past && "Кино" !in past && "secret text" !in past)
        check("не могу" in Awareness.reminderStatus(c,"сегодня английский"))
        repeat(33){Awareness.recordReminder(c,"b","сработало")}
        check("не могу" in Awareness.reminderStatus(c,"вчера"))
        val log=c.getSharedPreferences("private_diag",0).getString("reminders","")!!
        check("secret text" !in log && "Кино" !in log && JSONArray(log).length()==32)
    }
    @Test fun shorterSocialTurnsKeepTheLatestMessage(){
        check(AssistantController.casualReply("привет как дела"))
        check(!AssistantController.casualReply("давай обсудим расписание на завтра"))
        val data=List(12){i->JSONObject().put("role",if(i%2==0)"user" else "assistant").put("content","x".repeat(900))}
        val current=JSONObject().put("role","user").put("content","привет")
        val tool=JSONObject().put("role","tool").put("content","calendar data")
        val short=AssistantController.conciseTurns(data+tool+current)
        check(short.size==9 && short.last()==current && tool !in short)
        check(short.first().getString("content").length==800 && data.first().getString("content").length==900)
    }
    @Test fun roundTripThroughBackupImporter(){
        val repo=ItemRepository.get(c)
        val f=Fact.note("Идея нового проекта","Диалог")
        Knowledge.save(c,f)
        val json=repo.exportJson(SettingsBackup.export(c,false))
        val preview=prepareBackup(json,repo)
        val source=JSONObject(preview.json).getJSONObject("settings")
        check(Knowledge.decode(source.getJSONArray("knowledge17")).single()==f)
        val legacy=JSONObject(source.toString()).also{it.remove("knowledge17")}
        SettingsBackup.restore(c,legacy)
        check(Knowledge.all(c).single()==f)
        val bad=JSONObject(json)
        bad.getJSONObject("settings").put("knowledge17",JSONArray().put("invalid"))
        check(runCatching{prepareBackup(bad.toString(),repo)}.isFailure)
        check(Knowledge.all(c).single()==f)
    }
}
