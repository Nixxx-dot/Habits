package com.nikita.habits

import android.Manifest
import android.app.SearchManager
import android.content.*
import android.content.pm.PackageManager
import android.media.MediaMetadata
import android.media.session.*
import android.net.Uri
import android.os.*
import android.provider.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import org.json.*
import java.time.*
import java.time.format.DateTimeFormatter
import kotlin.math.*

internal fun bridge(c:Context)=c.getSharedPreferences("jarvis21_local",0)
internal fun phoneReady(c:Context)=!c.locked() && Modules.enabled(c,Screen.Smart) && Modules.enabled(c,Screen.Scenarios) &&
    Engine.level(c)>0 && prefs(c).getBoolean("phone",true)

/** Match launcher labels and package words locally. A tie always needs a choice. */
internal object AppMatch {
    private val roots=mapOf(
        "telegram" to "тг телега телегу телеге телеграмм телеграм телеграме tg",
        "whatsapp" to "ватсап вацап вотсап ватсапп вацапп",
        "youtube" to "ютуб ютюб ютьюб ютубчик",
        "vk" to "вк вконтакте контакт",
        "yandexmusic" to "яндексмузыка яндексмузыку ямузыка ямузыку",
        "chrome" to "хром гуглхром",
        "maps" to "карты картыгугл гуглкарты",
        "clock" to "часы будильники",
        "spotify" to "спотифай споти"
    )
    private val letters="абвгдежзийклмнопрстуфхцчшщъыьэюя".toList().zip("a b v g d e zh z i i k l m n o p r s t u f h ts ch sh sh _ y _ e yu ya".split(" ")).toMap()
    private fun latin(s:String)=norm(s).map{letters[it]?:it.toString()}.joinToString("").replace("_","").replace(" ","")
    private fun dist(a:String,b:String):Int{
        if(abs(a.length-b.length)>2)return 3
        val row=IntArray(b.length+1){it}
        for(i in a.indices){
            var diag=row[0]
            row[0]++
            for(j in b.indices){
                val old=row[j+1]
                row[j+1]=minOf(old+1,row[j]+1,diag+if(a[i]==b[j])0 else 1)
                diag=old
            }
        }
        return row.last()
    }
    fun rank(q:String,apps:List<Pair<String,String>>):List<Pair<String,Int>>{
        val n=norm(q).removePrefix("приложение ").replace(" ","")
        if(n.isBlank() || n.length>70)return emptyList()
        val key=roots.entries.firstOrNull{n in it.value.split(" ")}?.key?:latin(n)
        return apps.mapNotNull{(pkg,name)->
            val actual=latin(name)
            val parts=pkg.lowercase().split('.').filter{it.length>3}
            val target=when{
                pkg=="ru.yandex.music"->"yandexmusic"
                pkg.startsWith("org.telegram.") && "telegram" in actual->"telegram"
                "deskclock" in parts->"clock"
                else->actual
            }
            val score=when{
                q==pkg || n==norm(name).replace(" ","")->110
                key==target || key==actual->100
                key.length>3 && key in parts->92
                key.length>=4 && target.startsWith(key)->80
                key.length>=4 && dist(key,target)==1->75
                key.length>=7 && dist(key,target)==2->65
                else->return@mapNotNull null
            }
            pkg to score
        }.sortedByDescending{it.second}
    }
    fun single(r:List<Pair<String,Int>>):String?=r.firstOrNull()?.takeIf{it.second>=75 && it.second-(r.getOrNull(1)?.second?:0)>=10}?.first
}

internal object Clocks {
    private val words=listOf("ноль","час","два","три","четыре","пять","шесть","семь","восемь","девять","десять","одиннадцать","двенадцать")
    private val gen=listOf("нуля","часа","двух","трех","четырех","пяти","шести","семи","восьми","девяти","десяти","одиннадцати","двенадцати")
    private val tens=mapOf("пятнадцать" to 15,"двадцать" to 20,"тридцать" to 30,"сорок" to 40,"сорок пять" to 45,"пятьдесят" to 50)
    fun num(s:String)=s.toIntOrNull()?:tens[s]?:when(s){"один","одну","одна"->1;"две"->2;else->max(words.indexOf(s),gen.indexOf(s))}
    fun minutes(t:String):Int?{
        val cleaned=t.replace(Regex("""\b(на|за|через) час\b"""),"1 час").replace(Regex("""\bполчаса\b"""),"30 минут")
        val m=Regex("""(\d+|[а-я]+) (час[а-я]*|мин[а-я]*)""").findAll(cleaned).toList()
        if(m.isEmpty())return null
        var total=0
        for(k in m){
            val n=num(k.groupValues[1])
            if(n !in 0..1440)return null
            total+=n*if(k.groupValues[2].startsWith("час"))60 else 1
        }
        return total.takeIf{it in 1..1440}
    }
    fun parse(s:String):LocalTime?{
        val t=norm(s).replace(Regex("""\b(на|в|завтра|сегодня|послезавтра|утром|вечером|утра|вечера|ночи|дня|час|часа|часов|минут|минуты)\b""")," ").trim().replace(Regex(" +")," ")
        val h0=if(t.isBlank() && "час" in s)1 else num(t.substringBefore(' '))
        val h=when{
            h0 in 1..11 && Regex("вечер|дня").containsMatchIn(s)->h0+12
            h0==12 && "ночи" in s->0
            else->h0
        }
        val m=num(t.substringAfter(" ","0"))
        return if(h in 0..23 && m in 0..59)LocalTime.of(h,m) else null
    }
    fun target(s:String,now:LocalDateTime,items:List<Item>):LocalDateTime?{
        val day=when{"послезавтра" in s->2;"завтра" in s->1;"сегодня" in s->0;else->-1}
        val date=now.toLocalDate().plusDays(day.coerceAtLeast(0).toLong())
        if("до перв" in s || "перед перв" in s){
            val offset=minutes(s)?:if("за час" in s)60 else return null
            return items.filter{it.occursOn(date) && !it.isDone(date) && it.type!=ItemType.HABIT && it.time!=null}
                .mapNotNull{runCatching{date.atTime(LocalTime.parse(it.time!!))}.getOrNull()}.minOrNull()?.minusMinutes(offset.toLong())
        }
        val raw=s.substringAfter("будильник",s.substringAfter("разбуди")).removePrefix(" меня").trim()
        val at=parse(raw)?:return null
        return date.atTime(at).plusDays(if(day<0 && !at.isAfter(now.toLocalTime()))1 else 0)
    }
    fun nearest(at:LocalDateTime,now:LocalDateTime):Boolean=at.isAfter(now) &&
        at.toLocalDate()==now.toLocalDate().plusDays(if(at.toLocalTime().isAfter(now.toLocalTime()))0 else 1)
    fun alarm(c:Context,at:LocalDateTime):String{
        val now=LocalDateTime.now()
        if(!at.isAfter(now))return "Это время уже прошло. На какой день поставить?"
        val label=at.format(DateTimeFormatter.ofPattern("dd.MM · HH:mm"))
        if(!nearest(at,now))return DeviceSkills.offer(c,"Открыть часы · "+label,"Выбери дату вручную. Ближайшее такое время приходится на другой день.",true){
            launch(c,Intent(AlarmClock.ACTION_SHOW_ALARMS),"Открыл часы. Выбери "+label+".")
        }
        return DeviceSkills.offer(c,"Будильник · "+label,"Проверь время в системных часах.",true){
            if(!nearest(at,LocalDateTime.now()))"Время изменилось. Повтори команду."
            else launch(c,Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR,at.hour)
                .putExtra(AlarmClock.EXTRA_MINUTES,at.minute).putExtra(AlarmClock.EXTRA_SKIP_UI,false),"Передал время в часы. Проверь будильник.")
        }
    }
}

internal fun launch(c:Context,i:Intent,ok:String)=if(Phone.open(c,i))ok else "Телефон не открыл этот запрос."

internal data class MusicQuery(val artist:String="",val album:String="",val track:String="",val mix:Boolean=false){
    val text get()=listOf(artist,album,track).filter{it.isNotBlank()}.joinToString(" ")
    fun intent(pkg:String)=Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).setPackage(pkg)
        .putExtra(SearchManager.QUERY,text).putExtra(MediaStore.EXTRA_MEDIA_FOCUS,when{
            album.isNotEmpty()->MediaStore.Audio.Albums.ENTRY_CONTENT_TYPE
            track.isNotEmpty()->"vnd.android.cursor.item/audio"
            else->MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE
        }).apply{
            if(artist.isNotEmpty())putExtra(MediaStore.EXTRA_MEDIA_ARTIST,artist)
            if(album.isNotEmpty())putExtra(MediaStore.EXTRA_MEDIA_ALBUM,album)
            if(track.isNotEmpty())putExtra(MediaStore.EXTRA_MEDIA_TITLE,track)
            if(mix)putExtra("android.intent.extra.shuffle",true)
        }
    fun play(c:Context):String{
        val pkg=bridge(c).getString("player","ru.yandex.music").orEmpty()
        if(text.isBlank() || text.length>140)return "Уточни, что включить."
        val name=Phone.label(c,pkg)
        return DeviceSkills.offer(c,"Музыка · "+text,name+if(mix)" · вперемешку" else "",false){
            val session=controller(c,pkg)
            val args=intent(pkg)
            val fallback=c.packageManager.getLaunchIntentForPackage(pkg)
            when{
                session!=null && (session.playbackState?.actions?:0L) and PlaybackState.ACTION_PLAY_FROM_SEARCH!=0L->{
                    session.transportControls.playFromSearch(text,args.extras)
                    "Передал запрос плееру. Спроси «Что играет», чтобы проверить."
                }
                Phone.open(c,args)->"Передал запрос в "+name+"."
                Phone.open(c,Intent(Intent.ACTION_SEARCH).setPackage(pkg).putExtra(SearchManager.QUERY,text))->"Открыл поиск. Выбери результат в плеере."
                fallback!=null && Phone.open(c,fallback)->"Плеер открылся, но команду поиска не принял. Найди «"+text+"» вручную."
                else->"Не получилось открыть плеер. Выбери его в Jarvis → Телефон и навыки."
            }
        }
    }
    companion object{
        fun controller(c:Context,pkg:String?=null)=runCatching{
            val list=c.getSystemService(MediaSessionManager::class.java).getActiveSessions(ComponentName(c,LocalAlerts::class.java))
            if(pkg!=null)list.firstOrNull{it.packageName==pkg} else list.firstOrNull{it.playbackState?.state==PlaybackState.STATE_PLAYING}?:list.firstOrNull()
        }.getOrNull()
        fun status(c:Context,queue:Boolean):String{
            val player=controller(c)?:return "Не вижу плеер. Проверь доступ к уведомлениям."
            if(queue)return player.queue.orEmpty().take(5).joinToString(", "){it.description.title.toString()}.ifBlank{"Плеер не показывает очередь."}
            val meta=player.metadata?:return "Плеер не передал название."
            val title=listOf(MediaMetadata.METADATA_KEY_ARTIST,MediaMetadata.METADATA_KEY_TITLE,MediaMetadata.METADATA_KEY_ALBUM).mapNotNull{meta.getString(it)}.joinToString(" · ")
            return (if(player.playbackState?.state==PlaybackState.STATE_PLAYING)"Играет " else "В плеере ")+title.ifBlank{Phone.label(c,player.packageName)}
        }
        fun artist(q:String)=when(norm(q)){"дрейк","дрейка","дреика","drake"->"Drake";else->q}
    }
}

internal data class PendingPhone(val title:String,val detail:String,val run:()->String,val start:Long=voiceNow(),val model:Boolean=false)
internal data class Person21(val name:String,val number:String)
internal object People21 {
    private val phone=ContactsContract.CommonDataKinds.Phone.CONTENT_URI
    fun key(q:String)=when(val t=norm(q).removePrefix("контакту ")){
        "маме","маму","мамочке"->"мама"
        "папе","папу"->"папа"
        else->t
    }
    fun lookup(c:Context,query:String):List<Person21>{
        val q=key(query)
        val alias=bridge(c).getString("person."+q,null)?:q
        val results=mutableListOf<Person21>()
        c.contentResolver.query(phone,arrayOf("display_name","data1"),null,null,"display_name ASC")?.use{rows->
            while(rows.moveToNext()){
                val name=rows.getString(0)?:continue
                val number=rows.getString(1)?.replace(Regex("""[\s()–-]"""),"")?:continue
                if(norm(name).split(" ").contains(alias) || norm(name)==alias || (alias.length>=3 && norm(name).startsWith(alias+" "))){
                    if(number.matches(Regex("""\+?\d{5,15}""")))results.add(Person21(name,number))
                }
            }
        }
        val matches=results.distinctBy{it.number}
        return matches.filter{norm(it.name)==alias}.ifEmpty{matches}.take(8)
    }
    fun prepare(c:Context,p:Person21,sms:String?):String{
        val direct=sms==null && c.checkSelfPermission(Manifest.permission.CALL_PHONE)==PackageManager.PERMISSION_GRANTED && bridge(c).getBoolean("direct",false)
        val verb=if(sms!=null)"Черновик SMS" else if(direct)"Позвонить" else "Открыть набор"
        return DeviceSkills.offer(c,verb+" · "+p.name,p.number+(sms?.let{"\n"+it}?:""),true){
            val i=if(sms!=null)Intent(Intent.ACTION_SENDTO,Uri.fromParts("smsto",p.number,null)).putExtra("sms_body",sms)
            else Intent(if(direct && bridge(c).getBoolean("direct",false))Intent.ACTION_CALL else Intent.ACTION_DIAL,Uri.fromParts("tel",p.number,null))
            launch(c,i,if(sms==null)"Передал запрос телефону." else "Открыл черновик. Отправка вручную.")
        }
    }
}

internal object DeviceSkills {
    var pending by mutableStateOf<PendingPhone?>(null)
    var queue by mutableStateOf<List<PendingPhone>>(emptyList())
        private set
    private var assembling:MutableList<PendingPhone>?=null
    fun stillValid(d:PendingPhone)=voiceNow()-d.start in 0L..120000L
    fun dismiss(){pending=null;queue=emptyList()}
    fun advance(c:Context){
        if(pending!=null || queue.isEmpty())return
        if(!phoneReady(c) || !stillValid(queue.first()) || !bridge(c).getBoolean("tools",false)){
            dismiss();result="Срок плана истёк или доступ закрыт.";return
        }
        pending=queue.first();queue=queue.drop(1)
    }
    var result by mutableStateOf("")
    var options by mutableStateOf<List<Person21>>(emptyList())
    private var sms:String?=null
    private var optionAt=0L
    private var pendingTime:String?=null
    private var pendingCity:String?=null
    var article by mutableStateOf<Pair<String,String>?>(null)
    private var performer=""
    private var since=0L
    private var appQuestion:Pair<String,List<String>>?=null
    private var planned=false
    fun clear(){
        article=null;dismiss();options=emptyList();sms=null;appQuestion=null;performer="";pendingTime=null;pendingCity=null;pause?.cancel();pause=null;result="";Alerts.reply=null
    }
    fun offer(c:Context,title:String,detail:String,confirm:Boolean,action:()->String):String{
        if(!phoneReady(c))return "Проверь разблокировку и доступ к командам телефона."
        if(Engine.level(c)==1)return "Только предложение · "+title+". Измени уровень в «Сценариях», чтобы выполнить."
        if(pending?.let{stillValid(it)}==true || queue.firstOrNull()?.let{stillValid(it)}==true)return "Сначала проверь предыдущее действие в чате."
        assembling?.let{it.add(PendingPhone(title,detail,action,model=true));return title}
        dismiss();result=""
        if(!planned && !confirm && Engine.level(c)>=3 && Speaker.appVisible)return runCatching(action).getOrDefault("Телефон отклонил запрос.")
        pending=PendingPhone(title,detail,action,model=planned)
        return "Проверь действие в чате. "+title+"."
    }
    fun decide(c:Context,d:PendingPhone,yes:Boolean){
        if(pending!==d)return
        pending=null
        if(!yes)queue=emptyList()
        result=when{
            !yes->"Отменено."
            !phoneReady(c) || Engine.level(c)<2 || d.model && !bridge(c).getBoolean("tools",false) || voiceNow()-d.start !in 0L..120000L->"Запрос истёк или доступ закрыт."
            else->runCatching(d.run).getOrDefault("Не удалось выполнить. Проверь разрешения.")
        }
        Engine.log(c,"Jarvis",if(yes)"Проверка действия · "+d.title.substringBefore(" · ") else "Отменено")
    }
    fun pick(c:Context,i:Int):String{
        val p=options.getOrNull(i)
        options=emptyList()
        val body=sms
        sms=null
        if(p==null || voiceNow()-optionAt !in 0..90000L)return "Выбор закрыт."
        return People21.prepare(c,p,body)
    }
    private suspend fun call(c:Context,q:String,message:String?):String{
        val number=q.replace(Regex("""[\s()–-]"""),"")
        if(number.matches(Regex("""\+?\d{5,15}""")))return People21.prepare(c,Person21("Телефон",number),message)
        if(c.checkSelfPermission(Manifest.permission.READ_CONTACTS)!=PackageManager.PERMISSION_GRANTED)return "Разреши контакты в Jarvis → Телефон и навыки."
        val found=withContext(Dispatchers.IO){runCatching{People21.lookup(c,q)}.getOrDefault(emptyList())}
        if(!phoneReady(c))return "Доступ закрыт."
        if(found.isEmpty())return "Не нашёл. Назови контакт как в записной книжке или задай короткое имя."
        if(found.size==1)return People21.prepare(c,found.first(),message)
        options=found;sms=message;optionAt=voiceNow()
        return "Есть несколько номеров. Выбери в чате."
    }
    private fun openApp(c:Context,q:String,saveAs:String?=null):String?{
        val pkg=Phone.resolve(c,q)
        if(pkg==null){
            val apps=Phone.apps(c)
            val hits=AppMatch.rank(q,apps).take(4).map{it.first}
            if(hits.isEmpty())return null
            appQuestion=q to hits;since=voiceNow()
            return "Какое приложение? "+hits.mapIndexed{i,k->(i+1).toString()+". "+Phone.label(c,k)}.joinToString(", ")
        }
        return offer(c,"Открыть · "+Phone.label(c,pkg),pkg+(saveAs?.let{"\nЗапомнить «"+it+"»"}?:""),saveAs!=null){
            val i=c.packageManager.getLaunchIntentForPackage(pkg)
            if(i!=null && Phone.open(c,i)){
                if(saveAs!=null)device(c).edit().putString("alias."+pkg,(Phone.aliases(c,pkg).split(',')+saveAs).filter{it.isNotBlank()}.distinct().takeLast(12).joinToString(", ")).apply()
                "Запрос передан приложению."
            }else "Приложение недоступно."
        }
    }
    private fun play(c:Context,q:String):String{
        if(q.startsWith("альбом "))return MusicQuery(album=q.removePrefix("альбом ")).play(c)
        if(q.startsWith("трек ") || q.startsWith("песню "))return MusicQuery(track=q.substringAfter(" ")).play(c)
        performer=MusicQuery.artist(q);since=voiceNow()
        return performer+" — конкретный альбом, трек или вперемешку?"
    }
    fun privateInput(t:String)=Regex("""^(?:позвони|набери|ответь|отправь|напиши смс|напиши sms|что (?:на экране|мне написали)|прочитай уведомления|кто (?:мне )?написал|что ты видишь|что играет|что в очереди|открой чат|покажи на экране|запусти навык|подтверждаю ответ)( |$)""").containsMatchIn(t)
    suspend fun handle(c:Context,repo:ItemRepository,text:String,spoken:Boolean):String?{
        val t=norm(text)
        val raw=text.trim().replaceFirst(Regex("""^джарвис[,\s]+""",RegexOption.IGNORE_CASE),"").trimEnd('.','?','!')
        if(t in listOf("останови наблюдение","скрой шар","стоп все","останови все")){
            Lens.stop();clear();Speaker.stop()
            return "Шар выключен. Предложения телефона сброшены."
        }
        if(t in setOf("отмена","нет","не надо","отмени") && (pending!=null || queue.isNotEmpty() || pendingTime!=null || pendingCity!=null || performer.isNotBlank() || options.isNotEmpty() || Alerts.reply!=null || appQuestion!=null)){
            clear();return "Отменил."
        }
        if(!phoneReady(c))return if(privateInput(t))"Разблокируй телефон и проверь модуль «Сценарии» и команды телефона." else null
        if(voiceNow()-since !in 0..120000L){performer="";appQuestion=null;pendingTime=null;pendingCity=null}
        pendingTime?.let{day->
            pendingTime=null
            if(Clocks.parse(t)!=null){
                val whenDay=if(t.contains("сегодня") || t.contains("завтра"))"" else day
                val at=Clocks.target("будильник "+whenDay+" "+t,LocalDateTime.now(),repo.all())
                if(at!=null)return Clocks.alarm(c,at)
            }
        }
        pendingCity?.let{old->
            pendingCity=null
            if(t.matches(Regex("""[а-яa-z-]+( [а-яa-z-]+)?""")) && !privateInput(t) &&
                !Regex("открой|запусти|таймер|будильник|включи|выключи|создай|поставь|погода|расскажи").containsMatchIn(t)){
                return Weather21.request(c,"в "+t.removePrefix("в ")+if("завтра" in old)" завтра" else " сегодня",old)
            }
        }
        appQuestion?.let{(q,pkgs)->
            appQuestion=null
            val i=when(t){"первое","первый","один"->0;"второй","второе","два"->1;else->(t.toIntOrNull()?:0)-1}
            val pkg=pkgs.getOrNull(i)?:pkgs.singleOrNull{norm(Phone.label(c,it))==t}
            if(pkg!=null)return openApp(c,pkg,q)
        }
        if(performer.isNotBlank()){
            val who=performer
            performer=""
            when{
                t.startsWith("альбом ")->return MusicQuery(who,album=raw.substringAfter(" ")).play(c)
                t.startsWith("трек ") || t.startsWith("песню ")->return MusicQuery(who,track=raw.substringAfter(" ")).play(c)
                t in listOf("джем","микс","просто джем","просто музыку","вперемешку","что угодно","случайные треки","просто джем треков")->return MusicQuery(who,mix=true).play(c)
                t in listOf("альбом","трек")-> {performer=who;return "Скажи «"+t+"» и название."}
            }
        }
        if(t=="подтверждаю ответ")return if(spoken)Alerts.confirmVoice(c) else "Проверь текст в карточке."
        if(t=="ответь")return "Что ответить? Скажи «Ответь» и текст."
        if(t.startsWith("ответь ") && !t.startsWith("ответь в ")){
            val body=raw.replaceFirst(Regex("""^ответь[,: —\s]+""",RegexOption.IGNORE_CASE),"").trim()
            return Alerts.contextReply(c,body)
        }
        if(t in setOf("что мне написали","кто мне написал","кто написал","прочитай уведомления","прочитай сообщения","последние сообщения"))
            return Alerts.digest(c,spoken)
        if(t in setOf("открой чат","открой сообщение","открой этот чат"))return Alerts.openLast(c)
        if(t.startsWith("открой чат ") || t.startsWith("открой телеграм ") && "@" in text){
            val username=Regex("""@([A-Za-z][A-Za-z0-9_]{3,31})$""").find(raw)?.groupValues?.get(1)?:return "Укажи @имя Telegram или скажи «Открой этот чат» после уведомления."
            return offer(c,"Telegram · @"+username,"Открыть чат",false){
                launch(c,Intent(Intent.ACTION_VIEW,Uri.parse("tg://resolve?domain="+username)).setPackage(Phone.resolve(c,"телеграм")?:"org.telegram.messenger"),"Передал имя в Telegram.")
            }
        }
        Regex("""^(?:позвони|набери)\s+(?:на номер\s+)?(.+)""",RegexOption.IGNORE_CASE).matchEntire(raw)?.let{return call(c,it.groupValues[1],null)}
        Regex("""^(?:напиши|отправь) (?:смс|sms) (.+?)(?:\s+текст\s+|[:,]\s*)(.+)""",RegexOption.IGNORE_CASE).matchEntire(raw)?.let{return call(c,it.groupValues[1],it.groupValues[2].take(400))}
        if(t in listOf("что на экране","что ты видишь","что открыто","что здесь","опиши экран"))return Lens.describe()
        if(t.startsWith("покажи на экране "))return Lens.point(t.removePrefix("покажи на экране "))
        if(t.startsWith("запусти навык "))return Lens.replay(t.removePrefix("запусти навык "))
        if(t=="покажи шар" || t=="включи шар")return "В Jarvis → Телефон и навыки выбери приложения и начни сеанс."
        if(t in listOf("что играет","что сейчас играет","что за трек","что в очереди"))return MusicQuery.status(c,"очеред" in t)
        if(Regex("""^(поставь |установи |заведи |включи )?(мне )?(будильник|разбуди)( |$)""").containsMatchIn(t)){
            if(t in listOf("будильник","будильники"))return null
            val at=Clocks.target(t,LocalDateTime.now(),repo.all())
            if(at==null){
                if("перв" in t)return "Не вижу подходящего первого дела с указанным временем. Назови время будильника."
                pendingTime=when{"послезавтра" in t->"послезавтра";"завтра" in t->"завтра";"сегодня" in t->"сегодня";else->""}
                since=voiceNow()
                return "Во сколько разбудить? Например, в семь тридцать."
            }
            return Clocks.alarm(c,at)
        }
        if("фокус" !in t && Regex("""^(поставь |установи |запусти |включи )?таймер """).containsMatchIn(t)){
            val min=Clocks.minutes(t)
            val sec=Regex("""(\d+) секунд""").find(t)?.groupValues?.get(1)?.toIntOrNull()
            if(sec!=null && sec in 1..86400 && min==null)return offer(c,"Таймер · "+sec+" с","Системные часы",true){
                launch(c,Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH,sec).putExtra(AlarmClock.EXTRA_SKIP_UI,false),"Передал в часы.")
            }
            if(min!=null && sec==null)return SceneVoice.submit(c,Step(Act.TIMER,min.toString()))
            return "Укажи длительность в минутах или секундах."
        }
        if(t.startsWith("поставь музыку на паузу через ") || t.startsWith("выключи музыку через ")){
            val min=Clocks.minutes(t)?:return "Уточни, через сколько минут."
            return offer(c,"Пауза через "+min+" мин","Только для текущего плеера, пока работает процесс 4LIFE",false){
                val player=MusicQuery.controller(c)
                if(player==null)"Сейчас нет активного плеера." else {
                    pause?.cancel()
                    pause=CoroutineScope(Dispatchers.Main).launch{
                        delay(min*60000L)
                        if(phoneReady(c) && MusicQuery.controller(c,player.packageName)?.sessionToken==player.sessionToken)
                            runCatching{player.transportControls.pause()}
                    }
                    "Поставлю музыку на паузу через "+min+" минут, если телефон разблокирован."
                }
            }
        }
        if(t=="отмени таймер музыки"){pause?.cancel();pause=null;return "Таймер плеера отменён."}
        if(!Tuning.relevant(t) && (t.startsWith("включи ") || t.startsWith("поставь трек ") || t.startsWith("поставь альбом "))){
            val q=t.substringAfter(" ")
            if(!Regex("""^(сценарий|таймер|фокус|звук|яркость|громкость|телевизор|блютуз|bluetooth|фонарик|режим|не беспокоить|навига|навигатор|вай фай|wifi|напоминани|музыку$|музык[аи]$|интернет|микрофон|лайв|live|тему|темн|светл|экран|уведомлен|голос|вибра|планирован|память|джарвис|приложение|будильник)""").containsMatchIn(q)){
                if(Phone.resolve(c,q)!=null)return openApp(c,q)
                return play(c,q.removePrefix("музыку ").removePrefix("исполнителя "))
            }
        }
        if(t.startsWith("найди в википедии ") || t.startsWith("поищи в википедии ") || t.startsWith("википедия ")){
            article=null
            val q=t.substringAfter("википедии ").removePrefix("википедия ").trim()
            if(!bridge(c).getBoolean("wiki",false))return "Включи поиск по Википедии в Jarvis → Телефон и навыки → Интернет и текст."
            if(q.length !in 2..120 || !Alerts.clean(q))return "Уточни тему коротко, без личных данных."
            return try{
                val item=withContext(Dispatchers.IO){
                    val url="https://ru.wikipedia.org/w/api.php?action=query&generator=search&gsrlimit=1&gsrnamespace=0&format=json&formatversion=2&prop=extracts&exintro=1&explaintext=1&exchars=650&gsrsearch="+Uri.encode(q)
                    FixedApi.get(url).optJSONObject("query")?.optJSONArray("pages")?.optJSONObject(0)
                }?:return "Не нашёл статью."
                if(!phoneReady(c))return "Доступ закрыт."
                val title=item.getString("title").take(120)
                val page=item.getLong("pageid")
                require(page>0)
                article=title to "https://ru.wikipedia.org/?curid="+page
                "Википедия · "+title+". "+item.optString("extract").take(650)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){"Не удалось получить статью. Скажи «Найди в интернете» и тему."}
        }
        if(t.startsWith("найди в интернете ") || t.startsWith("поищи в интернете ") || t.startsWith("загугли ") || t.startsWith("покажи на карте ") || t.startsWith("проложи маршрут до ")){
            val map="карте " in t || t.startsWith("проложи")
            val q=if(map)t.substringAfter("карте ").substringAfter("маршрут до ") else t.substringAfter("интернете ").removePrefix("загугли ")
            return search(c,q,map)
        }
        if(t in setOf("открой файлы","открой документы","покажи файлы","открой загрузки","открой скачанные файлы")){
            return offer(c,"Файлы","Системный список загрузок",false){
                launch(c,Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS),"Открываю загрузки.")
            }
        }
        val naming=Regex("""^называй приложение (.+?) (?:словом|как) (.+)$""").matchEntire(t)
        if(naming!=null){
            val q=naming.groupValues[1];val alias=naming.groupValues[2]
            if(alias.length>36 || Phone.resolve(c,alias)!=null)return "Выбери другое короткое имя."
            return openApp(c,q,alias)?:"Не нашёл такое приложение."
        }
        if(t.startsWith("открой ") || t.startsWith("запусти ")){
            val q=t.substringAfter(" ")
            if(!Regex("""^(сценарий|фокус|таймер|будильник|блютуз|настройки|камера|камеру|вай фай|wifi|bluetooth)""").containsMatchIn(q))openApp(c,q)?.let{return it}
        }
        if(Weather21.isQuery(t)){
            val p=bridge(c)
            if(p.getBoolean("weather",false) && Weather21.city(t).isBlank() && p.getString("city","").isNullOrBlank() && !p.getBoolean("geo",false)){
                since=voiceNow();pendingCity=t
                return "В каком городе?"
            }
            return Weather21.request(c,t)
        }
        return null
    }
    private var pause:Job?=null
    private fun search(c:Context,q:String,map:Boolean)=offer(c,if(map)"Карты" else "Веб-поиск",q,true){
        launch(c,Intent(Intent.ACTION_VIEW,Uri.parse((if(map)"geo:0,0?q=" else "https://www.google.com/search?q=")+Uri.encode(q))),"Передал запрос.")
    }

    val domains=listOf("open_app","weather","album","track","artist","alarm","timer","volume","focus","map","search","flashlight","wifi","bluetooth","scenarios","skill")
    val spec:JSONObject get(){
        val props=JSONObject()
        fun field(k:String,h:String)=JSONObject().put("type","string").put("description",h).also{props.put(k,it)}
        field("kind","Тип запроса").put("enum",JSONArray(domains))
        field("value","Имя приложения, город, название, время HH:mm, число минут, громкость 0–100, on/off или название навыка")
        field("artist","Исполнитель для трека или альбома")
        field("date","YYYY-MM-DD для будильника или прогноза")
        val params=JSONObject().put("type","object").put("properties",props).put("required",JSONArray(listOf("kind","value")))
        return JSONObject().put("type","function").put("function",JSONObject().put("name","phone_action")
            .put("description","Погода по указанному пользователем городу или предложение действия на телефоне. Одна команда за вызов. Перед действием уточняй неоднозначные параметры.")
            .put("parameters",params))
    }
    suspend fun propose(c:Context,calls:List<ToolCall>,input:String):String{
        val args=runCatching{calls.map{JSONObject(it.args)}}.getOrNull()?:return "Уточни параметры действия."
        if(args.size==1)return model(c,args.first(),input)
        if(args.size !in 2..5 || args.any{it.optString("kind") !in domains || it.optString("kind") in setOf("artist","weather","skill")})
            return "Составь запрос из двух–пяти действий. Погоду и показ проверим отдельно."
        if(queue.isNotEmpty() || pending!=null)return "Сначала закончи предыдущую проверку."
        val steps=mutableListOf<PendingPhone>()
        assembling=steps
        try{
            for((index,item) in args.withIndex()){
                val status=model(c,item,input)
                if(steps.size!=index+1)return "Остановился на шаге "+(index+1)+". "+status
            }
        }finally{assembling=null}
        if(steps.distinctBy{it.title to it.detail}.size!=steps.size)return "В плане есть повторы. Уточни действия."
        queue=steps.drop(1)
        pending=steps.first()
        result=""
        return "Шагов в плане — "+steps.size+". Проверь каждый в чате."
    }
    suspend fun model(c:Context,a:JSONObject,input:String):String{
        if(!phoneReady(c) || !bridge(c).getBoolean("tools",false))return "Доступ к действиям закрыт."
        val kind=a.optString("kind")
        val v=a.optString("value").trim()
        val by=a.optString("artist").take(80)
        if(kind !in domains || v.length>140 || v.any{it.isISOControl()})return "Уточни параметры."
        val date=a.optString("date").takeIf{it.isNotBlank()}?.let{runCatching{LocalDate.parse(it)}.getOrNull()?:return "Уточни дату."}
        if(kind=="weather"){
            if(v.isBlank() || !norm(input).contains(norm(v)) || !Weather21.isQuery(norm(input)))return "Уточни город в запросе."
            return Weather21.forecast(c,v,date,null)
        }
        planned=true
        return try{
            when(kind){
                "open_app"->openApp(c,v)?:"Не нашёл программу. Как она называется на телефоне?"
                "album"->MusicQuery(by,album=v).play(c)
                "track"->MusicQuery(by,track=v).play(c)
                "artist"->play(c,v)
                "alarm"->{
                    val at=Clocks.parse(v)?:return "Нужно время ЧЧ:ММ."
                    val now=LocalDateTime.now()
                    Clocks.alarm(c,(date?:now.toLocalDate().plusDays(if(at.isAfter(now.toLocalTime()))0 else 1)).atTime(at))
                }
                "search","map"->search(c,v,kind=="map")
                "skill"->offer(c,"Показать навык · "+v,"Нажатия подтверждаются отдельно",true){Lens.replay(v)}
                "scenarios"->offer(c,"Сценарии","Открыть в 4LIFE",true){Engine.navigate=true;"Открываю."}
                else->{
                    val step=when(kind){
                        "timer"->Step(Act.TIMER,v)
                        "volume"->Step(Act.VOLUME,v)
                        "focus"->Step(Act.FOCUS,v)
                        "flashlight"->Step(Act.LIGHT,v)
                        "wifi"->Step(Act.WIFI)
                        "bluetooth"->Step(Act.BT)
                        else->return "Уточни действие."
                    }
                    if(!step.valid())"Не подходят параметры."
                    else offer(c,step.display(),"Проверь действие на телефоне",true){
                        if(step.act==Act.FOCUS)SceneVoice.submit(c,step,true) else Phone.run(c,step)
                    }
                }
            }
        }finally{planned=false}
    }
}
