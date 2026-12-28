package com.nikita.habits
import com.nikita.habits.jarvis.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import org.json.JSONObject
import kotlinx.coroutines.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class VoiceUpdateTest{
 @Test fun wakeAfterReply(){
    val standby=WakeWindow()
    check(!standby.acceptsLocal("пауза"))
    check(standby.trigger("джарвис") && standby.acceptsLocal("джарвис громче"))
    check(!standby.trigger("что там джарвис") && !standby.acceptsLocal("джарвис [unk]"))
    standby.arm(20,8)
    check(standby.acceptsLocal("пауза") && !standby.expired(8019,false))
    check(standby.expired(8020,false) && !standby.expired(8020,true))
    check(!WakeWindow.afterReply(false,true,false) && !WakeWindow.afterReply(true,false,false))
    check(!WakeWindow.afterReply(true,true,true))
    val follow=WakeWindow(WakeWindow.afterReply(true,true,false))
    check(follow.waiting && !follow.expired(100000,false))
    follow.arm(100000,10)
    check(!follow.expired(109999,false) && follow.expired(110000,false))
    check(!WakeWindow().waiting)
 }
 @Test fun exportedLayouts(){
    val c=RuntimeEnvironment.getApplication()
    prefs(c).edit().putString("profile","auto").putString("layout.2","free,current").putString("size.2.free","2").putString("memory","personal").apply()
    val json=exportLayouts(c)
    check(!json.contains("personal"))
    val data=parseLayouts(json)
    check(data["profile"]=="auto" && data["size.2.free"]=="2" && data["layout.2"]=="free,current")
    check(runCatching{parseLayouts(json.replace("free,current","other"))}.isFailure)
    check(runCatching{parseLayouts(JSONObject(json).put("size.1.list",999).toString())}.isFailure)
 }
 @Test fun gateAndFile(){
    val c=RuntimeEnvironment.getApplication()
    val gate=SpeechGate(false,1000)
    val quiet=ShortArray(320){20}
    val voice=ShortArray(320){1000}
    repeat(100){check(gate.feed(quiet,320)==null)}
    check(!gate.capturing)
    repeat(10){check(gate.feed(voice,320)==null)}
    check(gate.capturing)
    repeat(49){check(gate.feed(quiet,320)==null)}
    val pcm=checkNotNull(gate.feed(quiet,320))
    check(!gate.capturing && pcm.size==74*640)
    val file=speechFile(c,pcm)
    try{
       val bytes=file.readBytes()
       check(bytes.size==44+pcm.size && String(bytes,0,4)=="RIFF" && String(bytes,8,4)=="WAVE")
       check(bytes.copyOfRange(44,bytes.size).contentEquals(pcm))
    }finally{file.delete()}
    check(!usableTranscript("Спасибо за просмотр.") && usableTranscript("Да!") && usableTranscript("Хватит."))
    check(JarvisCommands.parse("хватит")==JarvisCommand.STOP_DIALOGUE)
 }
 @Test fun microphone()=runBlocking{
    val token=Any()
    check(Microphone.enterBackground())
    val job=async(start=CoroutineStart.UNDISPATCHED){Microphone.claim(token)}
    check(Microphone.manual && !Microphone.enterBackground() && !Microphone.claim(Any()))
    Microphone.leaveBackground()
    check(job.await())
    Microphone.release(Any())
    check(!Microphone.enterBackground())
    Microphone.release(token)
    check(Microphone.enterBackground())
    val waiting=launch(start=CoroutineStart.UNDISPATCHED){Microphone.claim(token)}
    waiting.cancelAndJoin()
    check(!Microphone.manual)
    Microphone.leaveBackground()
 }
 @Test fun importAndSafety(){
    val c=RuntimeEnvironment.getApplication()
    val repo=ItemRepository.get(c)
    val old="""{"version":1,"habits":[{"title":"Утро","id":"a","time":"8:00","interval":0,"doneDates":["2025-01-03"]},{"title":"Обед","id":"a"}],"settings":{"card":{"old":true,"memory":"тест"}}}"""
    val p=prepareBackup(old,repo)
    val items=JSONObject(p.json).getJSONArray("items")
    check(p.count==2 && items.getJSONObject(0).getString("time")=="08:00")
    check(items.getJSONObject(0).getJSONArray("done").getString(0)=="2025-01-03")
    check(items.getJSONObject(1).getString("id")!="a" && p.notice.isNotEmpty())
    check(prepareBackup(items.toString(),repo).count==2)
    check(prepareBackup(old.toByteArray(Charsets.UTF_16).inputStream().limitedText(2048),repo).count==2)
    check(runCatching{prepareBackup(old.replace("8:00","25:10"),repo)}.isFailure)
    check(runCatching{prepareBackup(old+"wrong",repo)}.isFailure)
    check(runCatching{prepareBackup("""{"version":99,"items":[]}""",repo)}.isFailure)
    val x=repo.create(Item("keep-it",title="Test"))
    val res=AssistantTools(c,repo).execute("delete_item",JSONObject().put("id",x.id).toString())
    check(res.pending?.itemId==x.id && repo.find(x.id)!=null)
 }
 @Test fun modulesAndMemory(){
    val c=RuntimeEnvironment.getApplication()
    val repo=ItemRepository.get(c)
    val p=prefs(c)
    p.edit().putString("profile","auto").putString("layout.0","inbox,tip,progress,progress,other").putString("module.Inbox","off").apply()
    check(listOf(4,5,10,11,17,18,23).map{layoutIndex(c,it)}==listOf(2,0,0,1,1,2,2))
    check(homeLayout(c,6)==listOf("tip","progress"))
    p.edit().putString("module.Smart","off").apply()
    check(homeLayout(c,6)==listOf("progress"))
    val store=ChatStore(c)
    store.enabled=true
    store.save((1..50).map{ChatLine(ChatRole.User,"private-text-$it")},listOf(JSONObject().put("id","abc")),"test")
    check(store.load("lines").size==40 && store.load("turns").size==1)
    check(!SettingsBackup.export(c,true).toString().contains("private-text"))
    store.enabled=false
    store.enabled=true
    check(store.load("lines").isEmpty() && store.load("turns").isEmpty())
    check(localCommand(c,repo,"Запомни цель выучить испанский")!=null)
    check(contextNotes(c).contains("Цели") && contextNotes(c).contains("испанский"))
    check(localCommand(c,repo,"Итоги дня")!=null && localCommand(c,repo,"План на завтра")!=null)
 }
}
