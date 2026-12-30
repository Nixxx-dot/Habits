package com.nikita.habits

import android.app.KeyguardManager
import android.app.SearchManager
import android.content.ComponentName
import android.content.pm.PackageManager
import android.provider.MediaStore
import java.time.*
import kotlinx.coroutines.*
import org.json.*
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class AgencyTest {
    private val c get()=RuntimeEnvironment.getApplication()
    private fun assistant()=AssistantController(c,ItemRepository.get(c),CoroutineScope(Dispatchers.Unconfined),{},{})
    @Before fun init(){
        Shadows.shadowOf(c.getSystemService(KeyguardManager::class.java)).setIsDeviceLocked(false)
        Look.init(c)
        DeviceSkills.clear()
    }
    @After fun reset(){DeviceSkills.clear();Lens.stop()}
    @Test fun appNames(){
        val apps=listOf("org.telegram.messenger" to "Telegram","ru.yandex.music" to "Яндекс Музыка","com.sample.spotify" to "Spotify")
        for(q in listOf("телегу","тг","Телеграмм","telegran","телеграм","telegram"))
            check(AppMatch.single(AppMatch.rank(q,apps))==apps.first().first){q}
        check(AppMatch.single(AppMatch.rank("яндекс музыку",apps))=="ru.yandex.music")
        check(AppMatch.single(AppMatch.rank("спотифай",apps))==apps.last().first)
        check(AppMatch.single(AppMatch.rank("тг",apps+("duplicate" to "Telegram")))==null)
        check(AppMatch.rank(" ",apps).isEmpty())
    }
    @Test fun clockDates(){
        val now=LocalDateTime.of(2026,12,31,20,0)
        val morning=Clocks.target("поставь будильник на завтра в семь тридцать",now,emptyList())!!
        check(morning==LocalDateTime.of(2027,1,1,7,30))
        check(Clocks.nearest(morning,now))
        check(!Clocks.nearest(morning,now.minusHours(16)))
        check(Clocks.target("разбуди меня завтра в 06 05",now,emptyList())==morning.minusMinutes(85))
        check(Clocks.parse("7 вечера")==LocalTime.of(19,0))
        check(Clocks.parse("25:10")==null)
        check(Clocks.parse("18:65")==null)
        check(Clocks.minutes("таймер на 1 час 20 минут")==80)
    }
    @Test fun beforeEventAndNight(){
        val now=LocalDateTime.of(2026,7,5,21,0)
        val item=Item("a",ItemType.EVENT,"Поезд",date="2026-07-06",time="00:20")
        val early=Clocks.target("разбуди завтра за 45 минут до первого дела",now,listOf(item))!!
        check(early==now.toLocalDate().atTime(23,35))
        check(Clocks.nearest(early,now))
        check(Clocks.target("разбуди завтра за час до первого дела",now,emptyList())==null)
    }
    @Test fun musicFollowUp(){
        val a=assistant()
        a.send("Джарвис, включи Дрейка")
        check(a.messages.last().text.contains("вперемешку")){a.messages.last().text}
        check(DeviceSkills.pending==null)
        a.send("Альбом Iceman")
        check(DeviceSkills.pending?.title=="Музыка · Drake Iceman"){a.messages.last().text}
        a.send("отмена")
        check(DeviceSkills.pending==null)
        val i=MusicQuery("A","Test").intent("example.player")
        check(i.getStringExtra(SearchManager.QUERY)=="A Test")
        check(i.getStringExtra(MediaStore.EXTRA_MEDIA_ALBUM)=="Test")
        check(i.getStringExtra(MediaStore.EXTRA_MEDIA_ARTIST)=="A")
        check(i.`package`=="example.player")
    }
    @Test fun pausedActions(){
        var invoked=0
        DeviceSkills.offer(c,"Пример","",true){invoked++;"да"}
        val d=DeviceSkills.pending!!
        DeviceSkills.decide(c,d,true)
        DeviceSkills.decide(c,d,true)
        check(invoked==1)
        DeviceSkills.offer(c,"Пример","",true){invoked++;"да"}
        val waiting=DeviceSkills.pending!!
        Shadows.shadowOf(c.getSystemService(KeyguardManager::class.java)).setIsDeviceLocked(true)
        DeviceSkills.decide(c,waiting,true)
        check(invoked==1 && DeviceSkills.pending==null)
    }
    @Test fun privateLocal(){
        val a=assistant()
        a.send("Ответь, хорошо, зайду")
        check(Alerts.reply==null)
        check(a.store.load("turns").isEmpty())
        check(!a.store.load("lines").toString().contains("зайду"))
        check(!SceneVoice.redact("Позвони маме").contains("маме"))
        check(People21.key("маме")=="мама")
        a.send("Позвони +7 900 000 00 01")
        check(DeviceSkills.pending?.detail=="+79000000001"){a.messages.last().text+" / "+DeviceSkills.pending?.detail}
        check(!a.store.load("lines").toString().contains("7900"))
        check(Alerts.confirmVoice(c).contains("Нет"))
    }
    @Test fun lessonsRoundTrip(){
        val lesson=Lesson21("org.example.player","Моя музыка",listOf(Tap21("Поиск","org.example.player:id/search"),Tap21("Альбом",variable=true)))
        check(lesson.valid())
        check(Lessons21.save(c,listOf(lesson)) && Lessons21.all(c)==listOf(lesson))
        check(!Lessons21.save(c,listOf(lesson,lesson)))
        check(lesson.withValue("Избранное")?.steps?.last()?.title=="Избранное")
        check(lesson.withValue("Отправить")==null)
        check(!lesson.steps.first().same(Tap21("Поиск","other")))
        check(Lens.allowed(c).isEmpty())
        check(!SettingsBackup.export(c,false).toString().contains("org.example.player"))
    }
    @Test fun rejectRiskyLabels(){
        for(s in listOf("Оплатить","Код 1234","Войти","Позвонить","Share","Подтвердить","Купить","Отправить","Удалить","Пароль","ОК\nПеревод","")){
            check(!Tap21(s).safe()){s}
        }
        check(!Tap21("Далее","x:id/submit").safe())
        check(!Lens.canChoose("com.android.settings","Параметры"))
        check(!Lens.canChoose("app.example.bank","Счёт"))
        check(!Lens.running)
    }
    @Test fun weatherData(){
        val r=JSONObject("""{"daily":{"time":["2026-06-05","2026-06-06"],"temperature_2m_min":[5,7],"temperature_2m_max":[20,21],"precipitation_probability_max":[70,20]},"hourly":{"time":["2026-06-06T19:00"],"temperature_2m":[15.4],"precipitation_probability":[80]},"current":{"temperature_2m":12.3}}""")
        check("зонт" in Weather21.render("Пример",r,null,null,0))
        check("15°" in Weather21.render("Пример",r,null,19,1))
        check("21°" in Weather21.render("Пример",r,null,null,1))
        check("семь дней" in Weather21.render("Пример",r,null,null,10))
        check(Weather21.city("погода в москве завтра")=="Москва")
        check(!Weather21.isQuery("напомни взять зонт"))
        val a=assistant()
        a.send("Нужен ли завтра зонт?")
        check("Включи прогноз" in a.messages.last().text)
    }
    @Test fun registration(){
        fun service(type:Class<*>)=c.packageManager.getServiceInfo(ComponentName(c,type),PackageManager.GET_META_DATA)
        check(service(ShowMe::class.java).permission=="android.permission.BIND_ACCESSIBILITY_SERVICE")
        check(service(ShowMe::class.java).metaData.getInt("android.accessibilityservice")==R.xml.show_me)
        check(service(FocusGuard::class.java).metaData.getInt("android.accessibilityservice")==R.xml.focus_guard)
        check(service(SystemJarvis::class.java).metaData.getInt("android.voice_interaction")==R.xml.assistant21)
        check(service(JarvisSession::class.java).permission=="android.permission.BIND_VOICE_INTERACTION")
        check(service(JarvisRecognition::class.java).permission=="android.permission.BIND_SPEECH_RECOGNITION_SERVICE")
    }
    @Test fun chainSafety()=runBlocking{
        bridge(c).edit().putBoolean("tools",true).apply()
        fun tool(k:String,v:String)=ToolCall("id"+v,"phone_action",JSONObject().put("kind",k).put("value",v).toString())
        val steps=listOf(tool("volume","30"),tool("timer","10"))
        DeviceSkills.propose(c,steps,"громкость и таймер")
        check(DeviceSkills.pending!=null && DeviceSkills.queue.size==1)
        DeviceSkills.decide(c,DeviceSkills.pending!!,false)
        check(DeviceSkills.queue.isEmpty())
        DeviceSkills.propose(c,steps+tool("volume","300"),"ошибка в конце")
        check(DeviceSkills.pending==null && DeviceSkills.queue.isEmpty())
        DeviceSkills.propose(c,steps+steps.last(),"дубль")
        check(DeviceSkills.pending==null && DeviceSkills.queue.isEmpty())
    }
    @Test fun followUp(){
        val a=assistant()
        a.send("Поставь мне будильник на завтра")
        check("Во сколько" in a.messages.last().text)
        a.send("В семь утра")
        check(DeviceSkills.pending?.title?.contains("07:00")==true){a.messages.last().text}
        DeviceSkills.clear()
        a.send("Включи перебивание")
        check(a.tuning.proposal?.after?.get("voiceInterrupt")=="on")
    }
    @Test fun suggestionsLocalOnly(){
        val p=Repetition21()
        val path=listOf(Tap21("Моя музыка"),Tap21("Альбомы"))
        path.forEach{p.add(it)}
        check(p.candidate.isEmpty())
        p.add(Tap21("Назад"))
        path.forEach{p.add(it)}
        check(p.candidate==path)
        p.clear()
        check(p.candidate.isEmpty() && Lessons21.all(c).isEmpty())
    }
    @Test fun modelSafety()=runBlocking{
        val s=AiSettings(c)
        s.presetId="gemini";s.setKey("test-only-gemini")
        check(!Models.allow(c,"gemini","day"))
        check(s.preset.model=="gemini-3.8-flash")
        s.presetId="geminiLite"
        check(s.key()=="test-only-gemini")
        check(Models.lane("Подумай поглубже",true)==Lane.STUDY)
        val a=JSONObject().put("kind","volume").put("value","50")
        DeviceSkills.model(c,a,"сделай потише")
        check(DeviceSkills.pending==null)
        bridge(c).edit().putBoolean("tools",true).apply()
        DeviceSkills.model(c,a,"измени громкость")
        check(DeviceSkills.pending!=null)
        DeviceSkills.clear()
        DeviceSkills.model(c,a.put("kind","call"),"позвони")
        check(DeviceSkills.pending==null)
        check(!SettingsBackup.export(c,false).toString().contains("test-only-gemini"))
    }
}
