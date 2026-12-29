package com.nikita.habits

import android.content.Context
import androidx.compose.runtime.*
import org.json.JSONObject
import java.time.LocalTime
import kotlin.math.roundToInt

// Only these typed fields may be proposed in conversation. Access grants, credentials,
// network endpoints, sharing choices and the global autonomy level stay outside this registry.
internal data class Dial(val key:String,val title:String,val fallback:Any,val file:String="card",
    val range:IntRange?=null,val labels:Map<String,String> = emptyMap(),val clock:Boolean=false,
    val percent:Boolean=false,val free:Int=0){
    fun read(c:Context):String{
        val value=c.getSharedPreferences(file,0).all[key]?:fallback
        return when{
            percent->((value as Number).toFloat()*100).roundToInt().toString()
            clock && value is Int->minToHhmm(value)
            value is Boolean->if(value)"on" else "off"
            else->value.toString()
        }
    }
    fun valid(s:String):Boolean=when{
        clock->s.matches(Regex("""(?:[01]\d|2[0-3]):[0-5]\d"""))
        range!=null->s.toIntOrNull() in range
        labels.isNotEmpty()->s in labels
        free>0->s.length<=free && s.none{it.code<32 && it!='\n'}
        else->s=="off" || s=="on"
    }
    fun raw(s:String):Any=when{
        percent->s.toInt()/100f
        clock && fallback is Int->hhmmToMin(s)
        fallback is Boolean->s=="on"
        fallback is Int->s.toInt()
        else->s
    }
    fun desc()=when{
        clock->"HH:mm"
        range!=null->range.toString()
        labels.isNotEmpty()->labels.keys.joinToString("/")
        free>0->"текст до "+free
        else->"on/off"
    }
    fun pretty(s:String)=labels[s]?:when{
        key.startsWith("layout.") ->s.split(',').joinToString(" → "){blocks[it]?:it}
        s.isBlank()->"по умолчанию"
        s=="on"->"вкл"
        s=="off"->"выкл"
        percent->s+"%"
        else->s
    }
}
internal data class ControlPlan(val before:Map<String,String>,val after:Map<String,String>,
    val guard:Map<String,String>,val oldLook:String,val newLook:String,val at:Long=voiceNow()){
    fun describe()=after.keys.joinToString("\n"){k->
        val spec=Controls.byKey.getValue(k)
        spec.title+"  ·  "+spec.pretty(before.getValue(k))+" → "+spec.pretty(after.getValue(k))
    }
    fun json()=JSONObject().put("before",JSONObject(before)).put("after",JSONObject(after))
        .put("oldLook",oldLook).put("newLook",newLook)
}
internal object Controls {
    private const val AI="ai"
    private const val BR="jarvis_giga"
    private val styles=Look.presets.associate{it.name to it.name}
    private val profile=mapOf("0" to "Утро","1" to "Работа","2" to "Вечер","auto" to "По времени")
    val options=buildList{
        add(Dial("pauseMs","Пауза Live, мс","440",range=200..2200))
        add(Dial("voiceAdaptive","Учёт темпа","on"))
        add(Dial("voiceJoin","Соединять фразы","on"))
        add(Dial("voiceStream","Потоковая речь","on"))
        add(Dial("whisper","Распознавание","fast",labels=mapOf("fast" to "Turbo","accurate" to "Точное")))
        add(Dial("fastLive","Turbo в диалоге","off"))
        add(Dial("inputRoute","Микрофон","auto",labels=mapOf("auto" to "Система","phone" to "Телефон","headset" to "Гарнитура")))
        add(Dial("inputMode","Обработка речи Android","mic",labels=mapOf("mic" to "Обычная","speech" to "Для речи")))
        add(Dial("voiceInterrupt","Перебивание в наушниках","off"))
        for(key in listOf("sensitivity","headsetSensitivity")) add(Dial(key,"Чувствительность "+if(key=="sensitivity")"телефона" else "гарнитуры","normal",labels=mapOf("low" to "Низкая","normal" to "Обычная","high" to "Высокая")))
        add(Dial("tts_on","Озвучка",true,AI))
        add(Dial("tts_rate","Скорость голоса",1f,AI,50..200,percent=true))
        add(Dial("tts_volume","Громкость Jarvis",1f,AI,10..100,percent=true))
        add(Dial("pitch","Высота голоса",1f,BR,70..130,percent=true))
        add(Dial("tts_duck","Приглушать музыку",true,AI))
        add(Dial("proactive_headphones_only","Самостоятельная озвучка только в наушниках",true,AI))
        add(Dial("mode","Режим Jarvis","ACTIVE",AI,labels=Mode.entries.associate{it.name to it.label}))
        add(Dial("quiet_on","Тихие часы",false,AI))
        add(Dial("quiet_from","Тишина с","23:00",AI,clock=true))
        add(Dial("quiet_to","Тишина до","07:00",AI,clock=true))
        for((id,title) in listOf("morning" to "Утренняя","evening" to "Вечерняя")){
            add(Dial(id+"_time",title+" сводка в",if(id=="morning")450 else 1290,BR,clock=true))
            add(Dial(id+"_enabled",title+" сводка",true,BR))
        }
        add(Dial("briefVoice","Читать сводки","off"))
        add(Dial("briefTips","Советы в сводке","off"))
        add(Dial("begin","Планировать с, ч",9,range=0..14))
        add(Dial("finish","Планировать до, ч",21,range=15..24))
        add(Dial("break","Перерыв, мин",10,range=0..60))
        add(Dial("focusMin","Фокус, мин (0 без лимита)","0",range=0..240))
        add(Dial("initiativeGap","Между подсказками, ч","6",range=1..72))
        for(t in Trait.entries.filter{it!=Trait.Autonomy})add(Dial("trait."+t.name,t.label,t.initial.toString(),
            labels=mapOf("0" to t.low,"1" to t.medium,"2" to t.high)))
        add(Dial("name","Обращение по имени","",AI,free=48))
        add(Dial("persona","Манера речи","",AI,free=900))
        add(Dial("profile","Главный экран","0",labels=profile))
        add(Dial("theme","Тема","Mono","visual",labels=styles))
        add(Dial("size","Размер текста, %","100","visual",85..120))
        add(Dial("radius","Скругление","0","visual",0..24))
        add(Dial("gap","Интервал карточек","10","visual",3..20))
        add(Dial("accent","Акцент","Mono","visual",labels=styles))
        for(i in 0..2)add(Dial("layout."+i,"Блоки · "+profile[i.toString()],defaults[i],free=120))
        for(s in listOf(Screen.Inbox,Screen.Focus,Screen.History,Screen.Analytics,Screen.Archive,Screen.ScreenTime,Screen.Block))
            add(Dial("module."+s.name,"Раздел «"+s.label+"»","on"))
    }
    val byKey=options.associateBy{it.key}
    var revision by mutableIntStateOf(0)
        private set
    fun current(c:Context,key:String):String{
        val v=Look.value
        return when(key){
            "theme"->v.name
            "size"->v.size.toString()
            "radius"->v.radius.toString()
            "gap"->v.gap.toString()
            "accent"->Look.presets.firstOrNull{it.color==v.color}?.name?:"свой"
            else->byKey.getValue(key).read(c)
        }
    }
    fun schema(c:Context)=options.filter{it.key!="persona" && it.key!="name"}.joinToString("\n"){
        it.key+" "+it.title+" "+it.desc()+" = "+current(c,it.key).take(100)
    }+"\nlayout.0/1/2: список через запятую из "+blocks.keys.joinToString()
    private val linked=listOf("quiet_on","quiet_from","quiet_to","morning_enabled","morning_time","evening_enabled","evening_time","briefVoice","mode","tts_on")
    private fun silence(t:String,from:String,to:String)=if(from<to)t>=from && t<to else t>=from || t<to
    fun plan(c:Context,values:Map<String,String>):ControlPlan{
        require(values.size in 1..36){"Нужны конкретные настройки."}
        var skin=Look.value
        val changes=linkedMapOf<String,String>()
        val guards=mutableSetOf<String>()
        val before=mutableMapOf<String,String>()
        for((key,raw) in values.entries.sortedBy{if(it.key=="theme")0 else 1}){
            val spec=byKey[key]?:throw IllegalArgumentException("Этот параметр недоступен через чат.")
            val value=raw.trim()
            require(spec.valid(value)){"Проверь «"+spec.title+"». Допустимо "+spec.desc()+"."}
            if(key.startsWith("layout.")){
                val order=value.split(',')
                require(order.distinct().size==order.size && order.all{it in blocks}){"Проверь порядок блоков."}
            }
            if(key=="module.Focus" && value=="off")require(FocusLog.current(c)==null){"Сначала заверши фокус."}
            if(key in linked)guards.addAll(linked)
            val old=current(c,key)
            if(key=="theme")skin=Look.presets.first{it.name==value}
            if(key=="size")skin=skin.copy(size=value.toInt())
            if(key=="gap")skin=skin.copy(gap=value.toInt())
            if(key=="radius")skin=skin.copy(radius=value.toInt())
            if(key=="accent")skin=skin.copy(color=Look.presets.first{it.name==value}.color)
            if(old==value && !(spec.file=="visual" && (key=="theme" && skin!=Look.value || "theme" in values)))continue
            before[key]=old
            changes[key]=value
        }
        require(changes.isNotEmpty()){"Уже так настроено."}
        fun after(k:String)=values[k]?:current(c,k)
        if(guards.isNotEmpty() && after("quiet_on")=="on"){
            val from=after("quiet_from")
            val to=after("quiet_to")
            require(from!=to){"Укажи разные часы начала и окончания тишины."}
            if(after("briefVoice")=="on")for(k in listOf("morning","evening")){
                if(after(k+"_enabled")=="on" && silence(after(k+"_time"),from,to) &&
                    changes.keys.any{it.startsWith(k) || it=="briefVoice" || it.startsWith("quiet_")})
                    throw IllegalArgumentException("Сводка в "+after(k+"_time")+" попадает в тихие часы. Измени время или отключи чтение.")
            }
        }
        if(after("briefVoice")=="on" && changes["briefVoice"]=="on")
            require(after("mode")=="BACKGROUND" && after("tts_on")=="on"){"Для чтения сводок нужны озвучка и фоновый режим."}
        val visual=skin!=Look.value
        return ControlPlan(before,changes,guards.associateWith{current(c,it)},
            if(visual)Look.value.json() else "",if(visual)skin.json() else "")
    }
    private fun ledger(c:Context)=c.getSharedPreferences("private_control",0)
    fun forget(c:Context){ledger(c).edit().clear().apply();revision++}
    fun saved(c:Context)=ledger(c).contains("receipt")
    fun hasVisualUndo(c:Context)=runCatching{JSONObject(ledger(c).getString("receipt","{}")!!).optString("newLook").isNotBlank()}.getOrDefault(false)
    private fun write(c:Context,fields:Map<String,String>,look:String){
        val editors=mutableMapOf<String,android.content.SharedPreferences.Editor>()
        val skin=look.takeIf{it.isNotBlank()}?.let{Look.parse(it)}
        for((k,v) in fields){
            val spec=byKey.getValue(k)
            if(spec.file=="visual")continue
            val e=editors.getOrPut(spec.file){c.getSharedPreferences(spec.file,0).edit()}
            when(val x=spec.raw(v)){
                is Boolean->e.putBoolean(k,x)
                is Int->e.putInt(k,x)
                is Float->e.putFloat(k,x)
                is String->e.putString(k,x)
            }
        }
        editors.values.forEach{it.apply()}
        if(skin!=null)Look.apply(c,skin)
        if(fields.keys.any{it.startsWith("morning_") || it.startsWith("evening_")})Brief.schedule(c)
        revision++
        Modules.changed()
    }
    fun apply(c:Context,p:ControlPlan):String{
        check(!c.locked() && voiceNow()-p.at in 0..600000L){"Разблокируй телефон и запроси новый вариант."}
        check((p.guard+p.before).all{current(c,it.key)==it.value} && (p.oldLook.isBlank() || p.oldLook==Look.value.json())){"Настройки изменились. Подготовь новый вариант."}
        val validated=plan(c,p.after)
        check(p.after==validated.after && p.newLook==validated.newLook){"Проверь параметры заново."}
        try{write(c,p.after,p.newLook)}catch(e:Exception){
            runCatching{write(c,p.before,p.oldLook)}
            error("Не удалось применить настройки. Проверь системные разрешения.")
        }
        ledger(c).edit().putString("receipt",p.json().toString()).putLong("time",System.currentTimeMillis()).apply()
        val voice=p.after.keys.any{it.startsWith("voice") || it in listOf("pauseMs","sensitivity","inputRoute","inputMode","whisper","fastLive")}
        return "Готово. Изменено настроек — "+p.after.size+"."+
            if(voice)" Новые параметры микрофона заработают со следующего запуска записи." else ""
    }
    fun undo(c:Context):String{
        check(!c.locked()){"Разблокируй телефон."}
        val o=JSONObject(ledger(c).getString("receipt",null)?:return "Нет сохранённых изменений настроек.")
        fun fields(k:String)=o.getJSONObject(k).let{obj->obj.keys().asSequence().associateWith{obj.getString(it)}}
        val after=fields("after")
        val before=fields("before")
        val newLook=o.getString("newLook")
        if(after.any{byKey[it.key]?.file!="visual" && current(c,it.key)!=it.value} ||
            newLook.isNotBlank() && Look.value.json()!=newLook)return "Позже ты изменил эти параметры. Оставил их как есть."
        if(before["module.Focus"]=="off" && FocusLog.current(c)!=null)return "Сначала заверши фокус."
        write(c,before,o.getString("oldLook"))
        forget(c)
        return "Вернул прежние настройки."
    }
    fun lastTime(c:Context)=ledger(c).getLong("time",0)
}
