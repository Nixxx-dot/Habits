package com.nikita.habits

import android.content.Context
import androidx.compose.runtime.*
import org.json.JSONArray
import org.json.JSONObject

/** Russian shortcuts and a bounded setup conversation share the model's validated preview. */
internal class Tuning(private val c:Context){
    var proposal by mutableStateOf<ControlPlan?>(null)
        private set
    var stage by mutableIntStateOf(-1)
        private set
    private var question=""
    private var at=0L
    private val draft=linkedMapOf<String,String>()
    val active get()=stage>=0 || question!=""
    val waiting get()=active || proposal!=null
    private val questions=listOf(
        "Когда ложишься и когда встаёшь? Например, «с двух до десяти» или «23:30–07:00». Любой шаг можно пропустить.",
        "Как получать план после подъёма? «Только в наушниках», «вслух», «текстом» или «без сводки».",
        "В какие часы расставлять задачи? Начало с 0 до 14, конец с 15 до 23. Например, «с 9 до 18».",
        "Сколько минут на фокус и на перерыв между задачами в плане? Например, «45 и 10» или «без таймера».",
        "Как общаться? Например, «на ты, коротко, с юмором», «спокойно на вы» или «строже, спорь со мной».",
        "Как часто подсказывать? «По запросу», «только важное», «раз в день» или «каждые 4 часа».",
        "Что должно быть первым на главной? «Текущее дело», «свободное время», «список» или «сводка»."
    )
    val choices:List<String> get()=when(stage){
        0->listOf("23:00–07:00","02:00–10:00")
        1->listOf("Только в наушниках","Текстом","Без сводки","Вслух")
        2->listOf("09:00–18:00","10:00–20:00")
        3->listOf("25 и 5","45 и 10","Без таймера")
        4->listOf("Коротко, на ты","На вы, с юмором","Строго, спорь со мной")
        5->listOf("По запросу","Только важное","Раз в день","Каждые 4 часа")
        6->listOf("Текущее дело","Свободное время","Список","Сводка")
        else->when(question){"brief"->listOf("Только в наушниках","Вслух","Текстом")
            "night"->listOf("23:00–07:00","02:00–10:00")
            "pause"->listOf("300 мс","440 мс","600 мс")
            else->emptyList()}
    }
    fun clear(){proposal=null;question="";stage=-1;draft.clear()}
    fun expired()=waiting && voiceNow()-at !in 0L..600000L
    fun review(values:Map<String,String>):String{
        return try{
            val p=Controls.plan(c,values)
            clear()
            Agency.limit(c,Area.SETUP,p.describe())?.let{return it}
            proposal=p
            at=p.at
            val impacts=buildList{
                if(p.after["mode"]=="BACKGROUND")add("В фоновом режиме Jarvis может сам озвучивать напоминания.")
                if("briefVoice" in p.after)add("Озвучка общая для обеих сводок.")
                if("proactive_headphones_only" in p.after)add("Выбор наушников касается всех самостоятельных сообщений.")
                if("theme" in p.after)add("Оформление сменится целиком, включая рисунок.")
            }
            listOf("Предлагаю изменить",p.describe(),impacts.joinToString(" "),"Применить? Изменения можно отменить.").filter{it.isNotBlank()}.joinToString("\n")
        }catch(e:IllegalArgumentException){clear();e.message?:"Проверь настройки."}
    }
    fun decide(yes:Boolean):String{
        val p=proposal
        clear()
        if(!yes || p==null || Agency.get(c,Area.SETUP)<2)return "Оставил настройки как были."
        return runCatching{Controls.apply(c,p)}.getOrElse{it.message?:"Настройки не изменены."}
    }
    fun model(calls:List<ToolCall>):String{
        val values=linkedMapOf<String,String>()
        for(call in calls){
            val obj=JSONObject(call.args)
            if(call.name=="set_persona"){
                val style=obj.getString("style").trim()
                require(style.isNotBlank())
                values["persona"]=style
            }else{
                val changes=obj.getJSONArray("changes")
                require(changes.length() in 1..36)
                for(i in 0 until changes.length()){
                    val row=changes.getJSONObject(i)
                    val k=row.getString("key")
                    require(k !in values && k!="persona" && k!="name")
                    values[k]=row.getString("value")
                }
            }
        }
        return review(values)
    }
    private fun ask(id:String,text:String):String{at=voiceNow();question=id;return text}
    private fun timePair(raw:String):List<String>{
        val words=listOf("ноль","один одного","два двух две","три трех","четыре четырех","пять пяти","шесть шести","семь семи","восемь восьми","девять девяти","десять десяти","одиннадцать одиннадцати","двенадцать двенадцати")
        var t=raw.lowercase().replace('ё','е')
            .replace(Regex("""\b(\d{1,2}|один)\s+час(?:а|ов)?\b"""),"$1")
            .replace(Regex("""\b(в|с|до)\s+час(?:а)?\b"""),"$1 1")
        words.forEachIndexed{i,group->
            val alternatives=if(i==0)"ноль" else group.replace(" ","|")
            t=t.replace(Regex("""(?<![а-я0-9])(?:$alternatives)(?![а-я0-9])"""),i.toString())
        }
        return Regex("""(?<!\d)(\d{1,2})(?:[:. ](\d{2}))?(?!\d)(?:\s*(утра|вечера|ночи|дня))?""").findAll(t).mapNotNull{m->
            var h=m.groupValues[1].toInt()
            val min=m.groupValues[2].toIntOrNull()?:0
            if(h>23 || min>59)return@mapNotNull null
            if(h in 1..11 && m.groupValues[3] in listOf("дня","вечера"))h+=12
            if(h==12 && m.groupValues[3]=="ночи")h=0
            minToHhmm(h*60+min)
        }.toList()
    }
    private fun quiet(raw:String):Boolean{
        val hours=timePair(raw)
        if(hours.size<2 || hours[0]==hours[1])return false
        draft["quiet_on"]="on";draft["quiet_from"]=hours[0];draft["quiet_to"]=hours[1]
        return true
    }
    private fun morning(t:String):Boolean{
        if("без сводк" in t || "без план" in t || "не надо" in t){draft["morning_enabled"]="off";return true}
        val spoken="наушник" in t || "вслух" in t || "голос" in t
        if(!spoken && "текст" !in t && "уведомлен" !in t && "молча" !in t)return false
        draft["morning_enabled"]="on"
        draft["morning_time"]=minToHhmm(hhmmToMin(draft["quiet_to"]?:Controls.current(c,"quiet_to"))+5)
        draft["briefVoice"]=if(spoken)"on" else "off"
        if(spoken){
            draft["mode"]="BACKGROUND";draft["tts_on"]="on"
            draft["proactive_headphones_only"]=if("наушник" in t)"on" else "off"
        }
        return true
    }
    private fun taste(t:String):Map<String,String> = buildMap{
        if(Regex("короче|коротко|кратко|лаконич").containsMatchIn(t))put("trait.Detail","0")
        if("подробн" in t)put("trait.Detail","2")
        if("на ты" in t)put("trait.Style","0")
        if("на вы" in t)put("trait.Style","2")
        if("строг" in t || "строже" in t)put("trait.Tone","2")
        if("мягче" in t || "спокойн" in t)put("trait.Tone","0")
        if("не спорь" in t)put("trait.Debate","0") else if("спорь" in t || "возражай" in t)put("trait.Debate","2")
        if("без шуток" in t || "не шути" in t || "без юмора" in t)put("trait.Humor","0")
        else if("юмор" in t || "ирони" in t || "шути" in t)put("trait.Humor","2")
    }
    private fun frequency(t:String):Map<String,String> = when{
        "по запросу" in t || "без подсказок" in t || "не подсказывай" in t -> mapOf("trait.Initiative" to "0")
        "важн" in t ->mapOf("trait.Initiative" to "1")
        "раз в день" in t || "раз в сутки" in t->mapOf("trait.Initiative" to "2","initiativeGap" to "24")
        "кажд" in t || "раз в" in t->Regex("""\d+""").find(t)?.value?.let{mapOf("trait.Initiative" to "2","initiativeGap" to it)}?:emptyMap()
        else -> emptyMap()
    }
    private fun layout(t:String):Map<String,String>{
        val id=when{
            "свобод" in t->"free"
            "спис" in t->"list"
            "сводк" in t->"summary"
            "текущ" in t || "главн" in t->"current"
            else->return emptyMap()
        }
        val index=(draft["profile"]?:Controls.current(c,"profile")).toIntOrNull()
        return (if(index==null)listOf(0,1,2) else listOf(index)).associate{i->
            val key="layout."+i
            key to (listOf(id)+Controls.current(c,key).split(',')).distinct().joinToString(",")
        }
    }
    private fun setup(raw:String,t:String):String{
        val ns=Regex("""\d+""").findAll(t).mapNotNull{it.value.toIntOrNull()}.toList()
        val ok=if(t in listOf("пропусти","пропустить","дальше","оставь"))true else when(stage){
            0->quiet(raw)
            1->morning(t)
            2->{
                val hours=timePair(raw)
                if(hours.size==2 && hours[0].endsWith(":00") && hours[1].endsWith(":00") &&
                    hhmmToMin(hours[0])/60 in 0..14 && hhmmToMin(hours[1])/60 in 15..23){
                    draft["begin"]=(hhmmToMin(hours[0])/60).toString();draft["finish"]=(hhmmToMin(hours[1])/60).toString();true
                }else false
            }
            3->when{
                "без таймер" in t->{draft["focusMin"]="0";true}
                ns.size==2 && ns[0] in 1..240 && ns[1] in 0..60->{draft["focusMin"]=ns[0].toString();draft["break"]=ns[1].toString();true}
                else->false
            }
            else->{
                val entries=when(stage){4->taste(t);5->frequency(t);else->layout(t)}
                draft.putAll(entries)
                entries.isNotEmpty()
            }
        }
        if(!ok)return "Уточни, пожалуйста. "+questions[stage]
        stage++
        if(stage==questions.size){
            if(draft.isEmpty()){clear();return "Всё оставил как было."}
            return review(draft.toMap())
        }
        return questions[stage]
    }
    fun handle(raw:String):String?{
        val t=norm(raw)
        if(waiting && expired()){clear();return "Настройка устарела. Начнём заново по команде."}
        if(waiting && t in listOf("нет","отмена","отмени","не надо","не применяй","стоп настройка"))return decide(false)
        if(proposal!=null){
            if(t in listOf("да","давай","подтверждаю","согласен","примени","применить","применяй","сохрани","хорошо"))return decide(true)
            val delta=shortcuts(raw,t.removePrefix("лучше "))
            if(delta.isNotEmpty())return review(proposal!!.after+delta)
            return "Проверь изменения. Скажи «примени» или «отмена»."
        }
        if(c.locked())return null
        if(t in listOf("настрой себя","настрой джарвиса","настрой приложение под меня","настрой приложение под мой образ жизни","давай познакомимся")){
            clear();stage=0;at=voiceNow()
            return "Семь коротких вопросов. Ничего не изменю до подтверждения. "+questions[0]
        }
        if(stage>=0){at=voiceNow();return setup(raw,t)}
        if(question=="night"){
            if(!quiet(raw))return "Назови два разных времени, например с 23:00 до 07:00."
            return ask("brief","План через пять минут после подъёма. Читать в наушниках, вслух или прислать текстом?")
        }
        if(question=="brief"){
            if(!morning(t))return "Выбери «в наушниках», «текстом» или «вслух»."
            return review(draft.toMap())
        }
        if(question=="pause"){
            val ms=Regex("""\d+""").find(t)?.value
            if(ms==null || ms.toIntOrNull() !in 200..2200)return "Скажи число от 200 до 2200 мс."
            return review(mapOf("pauseMs" to ms))
        }
        if(t.startsWith("создай ") || t.startsWith("добавь ") || t.startsWith("запланируй ") ||
            t.startsWith("перенеси ") || t.startsWith("покажи расписание") || t.startsWith("сохрани заметку") ||
            t.startsWith("сохрани в память") || t.startsWith("найди ") || t.startsWith("помнишь ") ||
            t.startsWith("почему ") || t.startsWith("вспомни ") || t.startsWith("проверь "))return null
        if(t.startsWith("когда ") || t.startsWith("создай сценарий") || t.startsWith("измени сценарий") || t.startsWith("запомни") ||
            t.startsWith("напомни") || t.startsWith("ответь в ") || t.startsWith("напиши ") || SceneVoice.redact(raw)!=raw)return null
        if(t in setOf("хочу наладить режим сна","помоги наладить режим сна","помоги наладить режим","настрой режим сна","настрой ночь и утро") ||
            t.contains("ноч") && ("беспоко" in t || "тихо" in t || "тишин" in t) && ("утр" in t || "план" in t)){
            if(!quiet(raw))return ask("night","Во сколько обычно ложишься и просыпаешься?")
            if(morning(t))return review(draft.toMap())
            return ask("brief","Как рассказать план через пять минут после подъёма?")
        }
        if(t in setOf("какие у меня настройки","как ты настроен","мои настройки","настройки голоса","какая сейчас пауза","какая пауза")){
            return listOf("mode","pauseMs","voiceAdaptive","tts_rate","tts_volume","quiet_on","focusMin","trait.Initiative").joinToString("\n"){
                val spec=Controls.byKey.getValue(it)
                spec.title+" · "+spec.pretty(Controls.current(c,it))
            }
        }
        if(t.contains("долго ждешь") || "долгая пауза" in t || "перебиваешь меня" in t){
            val delta=if("перебиваешь" in t)160 else -140
            return review(mapOf("pauseMs" to (c.pauseMs()+delta).coerceIn(200,2200).toString()))
        }
        if(t.startsWith("почему") || t.startsWith("как ") || t.startsWith("что ") || t.startsWith("зачем "))return null
        if(("паузу" in t || "пауза live" in t) && Regex("""\d""").find(t)==null && t!="поставь музыку на паузу" && ("live" in t || "лайв" in t || "реч" in t))
            return ask("pause","Сейчас "+c.pauseMs()+" мс. Сколько миллисекунд ждать после фразы?")
        val fields=shortcuts(raw,t)
        if(fields.isEmpty())return null
        if("выключи" in t || "отключи" in t || "скрой" in t){
            if(Regex("""\b(включи|покажи|верни)\b""").containsMatchIn(t))return "Уточни по отдельности, что включить и что выключить. Пока ничего не менял."
        }
        return review(fields)
    }
    private fun shortcuts(raw:String,t:String):Map<String,String> = buildMap{
        val nums=Regex("""\d+""").findAll(t).map{it.value}.toList()
        val n=nums.firstOrNull()
        fun after(pattern:String)=Regex("(?:"+pattern+""")[а-я ]{0,26}(\d{1,4})""").find(t)?.groupValues?.get(1)?:if(nums.size==1)n else null
        val off=Regex("""(?:^| )(выключи|отключи|убери|скрой|запрети|без)(?: |$)""").containsMatchIn(t)
        val flag=if(off)"off" else "on"
        if("пауз" in t && "музык" !in t && ("лайв" in t || "live" in t || "реч" in t || "мс" in t || "миллисек" in t))
            after("пауз")?.let{put("pauseMs",it)}
        if("учет темпа" in t || "адаптаци" in t && "темп" in t)put("voiceAdaptive",flag)
        if("точное распознавание" in t)put("whisper",if(off)"fast" else "accurate")
        if("турбо" in t && ("лайв" in t || "диалог" in t)){put("whisper","accurate");put("fastLive",flag)}
        if("обработку речи" in t || "обработка речи" in t)put("inputMode",if(off)"mic" else "speech")
        if("перебив" in t)put("voiceInterrupt",if(off || "не перебив" in t)"off" else "on")
        if("чувствительност" in t || "тихий голос" in t)put(if("гарнитур" in t || "наушник" in t)"headsetSensitivity" else "sensitivity",if(off || "сниз" in t || "обычн" in t)"normal" else "high")
        if("склейку фраз" in t || "склеивать реплики" in t || "объединение фраз" in t)put("voiceJoin",flag)
        if("потоковую речь" in t || "озвучку по фразам" in t || "потоковую озвучку" in t)put("voiceStream",flag)
        if("приглушение музыки" in t)put("tts_duck",flag)
        if("микрофон" in t)when{
            "гарнитур" in t || "наушник" in t->put("inputRoute","headset")
            "телефон" in t->put("inputRoute","phone")
            "авто" in t->put("inputRoute","auto")
        }
        if("озвучк" in t && ("ключи" in t || "убери" in t) && "поток" !in t && "фразам" !in t)put("tts_on",flag)
        if(("озвуч" in t || "читай" in t) && "только в наушник" in t)put("proactive_headphones_only","on")
        if("громкость голоса" in t || "громкость джарвис" in t)after("громкость")?.let{put("tts_volume",it)}
        if("скорость речи" in t || "скорость голоса" in t)after("скорость")?.let{put("tts_rate",it)}
        if("высоту голоса" in t)after("высоту")?.let{put("pitch",it)}
        if(t.startsWith("говори быстрее") || t.startsWith("говори медленнее"))put("tts_rate",
            (Controls.current(c,"tts_rate").toInt()+if("быстрее" in t)10 else -10).coerceIn(50,200).toString())
        if("режим" in t && "не беспокоить" !in t)Mode.entries.firstOrNull{t.contains(it.label.lowercase()+" режим")}?.let{put("mode",it.name)}
        if("тихие часы" in t || "время тишины" in t || t.startsWith("не беспокой меня с ") || t.startsWith("не беспокой с ")){
            put("quiet_on",flag)
            if(!off && (n!=null || " с " in t)){
                val hours=timePair(raw)
                if(hours.size>=2){put("quiet_from",hours[0]);put("quiet_to",hours[1])}
                else throw IllegalArgumentException("Для тишины нужны два времени.")
            }
        }
        if("сводк" in t && ("ключи" in t || "утренн" in t || "вечерн" in t || "вслух" in t || "наушник" in t)){
            val times=timePair(raw)
            val id=if("вечер" in t)"evening" else "morning"
            put(id+"_enabled",flag)
            if(times.isNotEmpty() && !off && ("quiet_on" !in this || times.size>2))put(id+"_time",times.last())
            if(!off && ("наушник" in t || "вслух" in t)){
                put("briefVoice","on");put("mode","BACKGROUND");put("tts_on","on")
                put("proactive_headphones_only",if("наушник" in t)"on" else "off")
            }
        }
        if("часы планирования" in t || "рабочие часы" in t || t.startsWith("планируй с ")){
            val h=timePair(raw)
            require(h.size==2 && h.all{it.endsWith(":00")}){"Для планирования нужны два целых часа. Например, с 9 до 18."}
            put("begin",h[0].take(2).toInt().toString());put("finish",h[1].take(2).toInt().toString())
        }
        if("длительность фокуса" in t || "таймер фокуса" in t && "запусти" !in t || "фокус по умолчанию" in t)
            after("фокус")?.let{put("focusMin",it)}
        if("перерыв между задачами" in t)after("перерыв")?.let{put("break",it)}
        if("подсказывай" in t || "подсказ" in t || "инициатив" in t)putAll(frequency(t))
        if(Regex("""^(говори|общайся|отвечай|будь|давай на|обращайся|спорь|шути|не шути|возражай)""").containsMatchIn(t))putAll(taste(t))
        if("тему " in t || t.startsWith("тема ") || "акцент" in t){
            val alias=listOf("моно","мят","тепл","красн","стекл","дзен","кибер")
            val i=Look.presets.indices.firstOrNull{alias[it] in t || Look.presets[it].name.lowercase() in t}
            if(i!=null)put(if("акцент" in t)"accent" else "theme",Look.presets[i].name)
        }
        if(t.startsWith("зови меня ") || t.startsWith("называй меня ")){
            val name=raw.substringAfter("меня ",raw.substringAfter("Меня ","")).trim().trimEnd('.','!')
            if(name.isNotEmpty() && !Knowledge.sensitive(name))put("name",name)
        }
        if("расстояние между карточками" in t || "интервал карточек" in t)n?.let{put("gap",it)}
        if("размер текста" in t || "размер шрифта" in t)after("размер")?.let{put("size",it)}
        if("скруглен" in t)put("radius",if(off)"0" else after("скруглен")?:"14")
        if(("главн" in t || "экран" in t) && ("перв" in t || "наверх" in t))putAll(layout(t))
        if(("модуль " in t || "раздел " in t || "скрой " in t) && ("скрой" in t || "покажи" in t || "ключи" in t || "убери" in t)){
            for((id,word) in mapOf("Focus" to "фокус","Analytics" to "аналитик","History" to "истори","Inbox" to "входящ","Block" to "блокировк","ScreenTime" to "экранное время","Archive" to "архив"))
                if(word in t)put("module."+id,flag)
        }
    }
    companion object{
        val spec by lazy{JSONObject("""{"type":"function","function":{"name":"propose_settings","description":"Предложить один пакет настроек для просмотра. Только по просьбе. Не применять. Все значения строки.","parameters":{"type":"object","properties":{"changes":{"type":"array","items":{"type":"object","properties":{"key":{"type":"string"},"value":{"type":"string"}},"required":["key","value"]}}},"required":["changes"]}}}""")}
        fun relevant(t:String)=Regex("перебив|настро|уведомлен|микрофон|озвуч|частот|темп|поведен|подсказ|шрифт|главн|внешн|стиль|характер|автоматизац|интерфейс|самостоятельн|распознаван|параметр|сводк|просып|ложусь|режим сна|лайв|live|блоки|экран|галочк|пауз|наушник|сделай так чтобы|подстрой|голос|говори|функци").containsMatchIn(t)
    }
}
