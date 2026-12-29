package com.nikita.habits

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.AtomicFile
import androidx.compose.runtime.*
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.UUID

internal enum class Kind(val label:String){
    NOTE("Заметка"),IDEA("Идея"),PERSON("Человек"),PROJECT("Проект"),GOAL("Цель"),
    ROUTINE("Привычки"),LINK("Ссылка"),DOCUMENT("Документ"),MESSAGE("Из диалога")
}
internal data class Fact(
    val title:String,val body:String,val kind:Kind=Kind.NOTE,val source:String="Вручную",
    val tags:String="",val links:List<String> = emptyList(),val share:Boolean=false,
    val id:String=UUID.randomUUID().toString(),val time:Long=System.currentTimeMillis()
){
    fun date():LocalDate=Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate()
    fun label()=date().format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))+" · "+source
    fun json()=JSONObject().put("id",id).put("title",title).put("body",body).put("source",source)
        .put("tags",tags).put("kind",kind.name).put("time",time).put("share",share).put("links",JSONArray(links))
    fun validate(){
        require(title.isNotBlank() && title.length<=120 && body.isNotBlank() && body.length<=180000){"Нужны заголовок и текст до 180 000 знаков."}
        require(source.length<=180 && tags.length<=220 && id.matches(Regex("[a-zA-Z0-9-]{1,64}")) && time>0 &&
            links.size<=30 && links.all{it.length<=130} && id !in links){"Проверь метки и связи."}
    }
    companion object{
        fun from(o:JSONObject):Fact{
            val a=o.getJSONArray("links")
            require(a.length()<=30)
            return Fact(o.getString("title"),o.getString("body"),Kind.valueOf(o.getString("kind")),o.getString("source"),
                o.getString("tags"),List(a.length()){a.getString(it)},o.optBoolean("share"),o.getString("id"),o.getLong("time")).also{it.validate()}
        }
        fun classify(s:String):Kind{
            val t=norm(s)
            return when{
                Regex("""https?://\S+""",RegexOption.IGNORE_CASE).containsMatchIn(s)->Kind.LINK
                t.startsWith("цель ") || "хочу научиться" in t || "моя цель" in t->Kind.GOAL
                "проект" in t || "дедлайн" in t->Kind.PROJECT
                "идея" in t || "идею" in t || "что если" in t->Kind.IDEA
                Regex("""\b(друг|подруга|коллега|зовут|контакт|человек|брат|сестра)\b""").containsMatchIn(t)->Kind.PERSON
                "привыч" in t || "каждый день" in t || "режим" in t || "обычно" in t->Kind.ROUTINE
                else->Kind.NOTE
            }
        }
        fun note(text:String,source:String)=Fact(text.trim().lineSequence().firstOrNull{it.isNotBlank()}.orEmpty().take(62),
            text.trim(),classify(text),source)
    }
}
internal data class Hit(val fact:Fact,val fragment:String,val score:Double)
internal object Knowledge {
    private const val LIMIT=5*1024*1024
    private var cache:Pair<File,List<Fact>>?=null
    private val secret=Regex("""(?i)(?:\bsk-[a-z0-9_-]{9,}|gsk_[a-z0-9]+|AIza[0-9a-z_-]{24,}|[0-9a-z_-]{38,}|api[ _-]?key|парол|секретн.{0,8}ключ|код подтверждения|bearer\s|токен доступа)""",RegexOption.IGNORE_CASE)
    fun sensitive(text:String)=secret.containsMatchIn(text)
    fun settings(c:Context)=c.getSharedPreferences("private_library",0)
    var revision by mutableIntStateOf(0)
        private set
    var show by mutableStateOf(false)
    var openId by mutableStateOf<String?>(null)
    fun open(id:String?=null){openId=id;show=true}
    private fun file(c:Context)=File(c.noBackupFilesDir,"knowledge.v1.json")
    fun decode(a:JSONArray):List<Fact>{
        require(a.length()<=900 && a.toString().toByteArray().size<=LIMIT){"База знаний заполнена. Освободи место в памяти Jarvis."}
        val items=List(a.length()){Fact.from(a.getJSONObject(it))}
        require(items.distinctBy{it.id}.size==items.size)
        return items
    }
    @Synchronized fun all(c:Context):List<Fact>{
        val path=file(c)
        cache?.takeIf{it.first==path}?.let{return it.second}
        val data=AtomicFile(path)
        val rows=try{decode(JSONArray(data.openRead().use{it.limitedText(LIMIT)}))}catch(e:FileNotFoundException){emptyList()}
        cache=path to rows
        return rows
    }
    private fun store(c:Context,rows:List<Fact>){
        val serialized=JSONArray(rows.map{it.json()}).toString().toByteArray()
        require(rows.size<=900 && serialized.size<=LIMIT){"Достигнут предел базы (900 записей или 5 МБ). Удали лишние записи."}
        val path=file(c)
        val f=AtomicFile(path)
        val out=f.startWrite()
        try{out.write(serialized);f.finishWrite(out)}catch(t:Throwable){f.failWrite(out);throw t}
        cache=path to rows
        val ids=rows.associateBy{it.id}
        index.entries.removeAll{ids[it.key]!=it.value.fact}
        revision++
    }
    @Synchronized fun save(c:Context,f:Fact,previous:Fact?=null){
        f.validate()
        val rows=all(c)
        require(rows.find{it.id==f.id}==previous){"Запись уже изменилась. Открой её заново."}
        require(rows.none{it.id!=f.id && it.body==f.body && it.title==f.title}){"Это уже есть в базе знаний."}
        store(c,listOf(f)+rows.filterNot{it.id==f.id})
    }
    @Synchronized fun remove(c:Context,f:Fact){
        val rows=all(c)
        require(f in rows){"Запись уже изменилась."}
        store(c,rows.filterNot{it.id==f.id}.map{if(f.id in it.links)it.copy(links=it.links-f.id) else it})
    }
    @Synchronized fun restore(c:Context,rows:List<Fact>){
        store(c,rows.map{it.copy(share=false)})
        settings(c).edit().remove("sharing").apply()
    }
    fun export(c:Context)=JSONArray(all(c).map{it.json().put("share",false)})
    // The optional chronological archive is distinct from user-curated memories and never exported.
    private fun archiveFile(c:Context)=AtomicFile(File(c.noBackupFilesDir,"recollection.json"))
    @Synchronized fun archive(c:Context):List<Fact>{
        if(!settings(c).getBoolean("archive",false))return emptyList()
        return runCatching{decode(JSONArray(archiveFile(c).openRead().use{it.limitedText(LIMIT)}))}.getOrDefault(emptyList())
    }
    @Synchronized fun clearArchive(c:Context){
        settings(c).edit().putBoolean("archive",false).apply()
        archiveFile(c).delete()
        index.clear()
        revision++
    }
    @Synchronized fun rememberUtterance(c:Context,text:String){
        if(!settings(c).getBoolean("archive",false) || !ChatStore(c).enabled || text.length !in 10..1200 ||
            sensitive(text) || SceneVoice.redact(text)!=text || norm(text).startsWith("запомни"))return
        val rows=archive(c)
        if(rows.firstOrNull()?.body==text)return
        val f=Fact.note(text,"Моя реплика").copy(kind=Kind.MESSAGE)
        val data=JSONArray((listOf(f)+rows.take(399)).map{it.json()}).toString().toByteArray()
        if(data.size>LIMIT)return
        val file=archiveFile(c)
        val out=file.startWrite()
        try{out.write(data);file.finishWrite(out)}catch(t:Exception){file.failWrite(out)}
        revision++
    }
    private val concepts=listOf(
        "сон сна сном спать засып кроват ложусь ложи высп режимсна бессон",
        "спорт зал трениров фитнес упражнен пробеж бег качал",
        "учеб учен экзамен студент универ лекци курс обучен",
        "музык песн трек мелод аудио бит аранжировк композиц",
        "работ проект заказ работ задач дедлайн срок",
        "отдых выходн отпуск путешеств поездк каникул",
        "иде замысл концепт предложен придум",
        "покуп купит магазин приобрест",
        "денег деньг финанс бюджет расход трат накоп",
        "питан еда еду обед ужин завтрак рацион",
        "звон позвон созвон телефон набрат",
        "встре встреч увидет свидан",
        "утро подъем просып пробужд встава",
        "цел мечт желан стремл хочу"
    ).map{it.split(" ")}
    private val endings=Regex("""(?:иями|ами|ями|ыми|его|ого|ение|ания|ить|ать|ять|ется|ешь|ала|али|ому|ему|ую|ые|ой|ая|ый|ий|ет|ах|ях|ов|ев|ам|ям|ом|ем|ия|ию|ие|ии|а|у|е|и|ы|я|ю|ь)$""")
    private val stop=setOf("что","мне","тебе","это","мой","моя","моей","меня","нас","или","как","было","для","про","когда","какие","какой","говорил","говорила","рассказывал","обсуждали","помнишь","помню","найди","покажи","напомни","записи","записал","памяти","память","базе","знаний","вчера","сегодня","месяце","месяц","неделю","назад","прошлом","тот","там","есть","заметках","говорила","рассказывала","где","раньше","документах")
    private val word=Regex("""[\p{L}\d]+""")
    private fun normalize(s:String)=s.lowercase().replace('ё','е')
    private fun tokens(t:String)=word.findAll(normalize(t)).map{it.value}.filter{it.length>=2 && it !in stop}.map{if(it.length<5)it else it.replace(endings,"").take(22)}.toSet()
    private fun groups(words:Set<String>)=concepts.indices.filter{idx->concepts[idx].any{prefix->words.any{w->w.startsWith(prefix)}}}.toSet()
    private data class Part(val raw:String,val words:Set<String>,val concepts:Set<Int>)
    private data class Index(val fact:Fact,val title:Set<String>,val parts:List<Part>)
    private val index=object:LinkedHashMap<String,Index>(64,0.75f,true){
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<String,Index>)=size>900
    }
    @Synchronized private fun indexed(f:Fact):Index{
        index[f.id]?.takeIf{it.fact==f}?.let{return it}
        val header=tokens(f.title+" "+f.tags+" "+f.kind.label)
        val parts=f.body.windowed(650,560,true).map{raw->
            val w=tokens(raw)
            Part(raw,w,groups(w+header))
        }
        return Index(f,header,parts).also{index[f.id]=it}
    }
    fun search(rows:List<Fact>,q:String,limit:Int=20,today:LocalDate=LocalDate.now()):List<Hit>{
        val t=normalize(q.trim())
        val since=when{
            "месяц назад" in t->today.minusMonths(1).minusDays(5)..today.minusMonths(1).plusDays(5)
            "прошлом месяце" in t->today.minusMonths(1).withDayOfMonth(1)..today.withDayOfMonth(1).minusDays(1)
            "неделю назад" in t->today.minusDays(8)..today.minusDays(6)
            "вчера" in t->today.minusDays(1)..today.minusDays(1)
            "сегодня" in t->today..today
            else->null
        }
        val terms=tokens(t).take(16).toSet()
        val related=groups(terms)
        val results=mutableListOf<Hit>()
        for(f in rows){
            if(since!=null && f.date() !in since)continue
            if(terms.isEmpty()){
                results.add(Hit(f,f.body.take(260),1.0));continue
            }
            val doc=indexed(f)
            var best=0.0
            var excerpt=""
            for(p in doc.parts){
                var score=terms.sumOf{w->when{
                    w in doc.title->3.0
                    w in p.words->2.0
                    w.length>=4 && (doc.title.any{it.startsWith(w.take(5))} || p.words.any{it.startsWith(w.take(5))})->1.25
                    else->0.0
                }}
                score+=related.count{it in p.concepts}*0.85
                val raw=normalize(p.raw)
                if(t.length>3 && t in raw)score+=5
                if(score>best){
                    best=score
                    val at=terms.map{raw.indexOf(it)}.filter{it>=0}.minOrNull()?:0
                    val start=(at-85).coerceAtLeast(0)
                    excerpt=(if(start>0)"…" else "")+p.raw.drop(start).take(310).trim().replace(Regex("""\s+""")," ")
                }
            }
            if(best>0)results.add(Hit(f,excerpt,best))
        }
        return results.sortedWith(compareByDescending<Hit>{it.score}.thenByDescending{it.fact.time}).take(limit)
    }
    suspend fun expand(c:Context,query:String):String{
        require(Models.ready(c)){"Добавь ключ модели или используй обычный поиск."}
        val response=Models.provider(c,Lane.STUDY,setOf("memory")).chat(listOf(
            JSONObject().put("role","system").put("content","Верни только 5 коротких синонимов или связанных понятий для поиска по русским заметкам через пробел."),
            JSONObject().put("role","user").put("content",query.take(240))),null)
        return query+" "+response.text.orEmpty().take(128)
    }
    fun linked(c:Context,f:Fact)=all(c).filter{other->other!=f && (other.id in f.links || f.id in other.links ||
        f.tags.split(',').map{it.trim().lowercase()}.any{it.isNotBlank() && it in other.tags.split(',').map{v->v.trim().lowercase()}})}
    fun context(c:Context,query:String):List<Hit>{
        if(!settings(c).getBoolean("sharing",false) || c.locked() || tokens(query).isEmpty())return emptyList()
        return search(all(c).filter{it.share && !sensitive(it.title) && !sensitive(it.body)},query,3)
    }
    fun read(c:Context,uri:Uri):Fact{
        val resolver=c.contentResolver
        val name=runCatching{resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{
            if(it.moveToFirst())it.getString(0) else null
        }}.getOrNull()?.take(100)?:"Документ"
        val pdf=resolver.getType(uri)=="application/pdf" || name.endsWith(".pdf",true)
        val data=resolver.openInputStream(uri)?.buffered()?:error("Нет доступа к файлу.")
        val body=data.use{input->
            if(!pdf)input.limitedText(768*1024).removePrefix("\uFEFF").also{require('\u0000' !in it){"Нужен текст UTF-8 или UTF-16 с меткой."}}
            else{
                val file=File.createTempFile("read-", ".pdf",c.cacheDir)
                try{
                    file.outputStream().use{out->
                        val b=ByteArray(16384)
                        var total=0
                        while(true){
                            val n=input.read(b)
                            if(n<0)break
                            total+=n
                            require(total<=12*1024*1024){"PDF больше 12 МБ."}
                            out.write(b,0,n)
                        }
                    }
                    pdfText(c,file)
                }finally{file.delete()}
            }
        }.trim()
        require(body.isNotBlank()){"Нет текстового слоя. Для сканов требуется OCR."}
        require(body.length<=180000){"Документ длиннее 180 000 знаков. Выбери меньший фрагмент."}
        return Fact(name,body,Kind.DOCUMENT,"Файл · "+name)
    }
    fun pdfText(c:Context,file:File):String{
        PDFBoxResourceLoader.init(c.applicationContext)
        return PDDocument.load(file,MemoryUsageSetting.setupMixed(6L*1024*1024,48L*1024*1024).setTempDir(c.cacheDir)).use{doc->
            require(!doc.isEncrypted && doc.currentAccessPermission.canExtractContent()){"Этот PDF не допускает извлечение текста."}
            require(doc.numberOfPages<=120){"Лимит PDF — 120 страниц."}
            val buffer=object:Writer(){
                val text=StringBuilder()
                override fun write(chars:CharArray,offset:Int,length:Int){
                    require(length+text.length<=180000){"PDF длиннее 180 000 знаков."}
                    text.append(chars,offset,length)
                }
                override fun flush(){}
                override fun close(){}
            }
            PDFTextStripper().writeText(doc,buffer)
            buffer.text.toString()
        }
    }
}
