package com.nikita.habits

import android.content.Context
import com.nikita.habits.jarvis.JarvisCommand
import com.nikita.habits.jarvis.JarvisCommands

/** Local grammar. Only a user-reviewed draft can become a recurring automation. */
internal object SceneVoice{
    private val hours=listOf("ноль","час","два","три","четыре","пять","шесть","семь","восемь","девять","десять","одиннадцать","двенадцать")
    private val after=listOf("нуля","часа","двух","трех","четырех","пяти","шести","семи","восьми","девяти","десяти","одиннадцати","двенадцати")
    private val confidential=Regex("""^(ответь в |напиши (?:смс |sms |на номер |[0-9])|позвони |набери (?:на номер |[0-9])|отправь (?:смс|sms|сообщение) )""")
    fun redact(text:String)=if(confidential.containsMatchIn(norm(text)) || DeviceSkills.privateInput(norm(text)))"Личная команда для телефона" else text
    private fun time(raw:String):String?{
        val p=raw.split(" ")
        var h=p.first().toIntOrNull()?:maxOf(hours.indexOf(p.first()),after.indexOf(p.first()))
        val m=p.getOrNull(1)?.toIntOrNull()?:0
        if(h !in 0..23 || m !in 0..59)return null
        if((p.contains("вечера") || p.contains("дня")) && h in 1..11)h+=12
        if(p.contains("ночи") && h==12)h=0
        return minToHhmm(h*60+m)
    }
    fun parseRule(text:String,old:Rule?=null):Rule?{
        val t=norm(text)
        val start=Regex("""(?:^| )(?:каждый день |ежедневно |по будням )?в (\S+(?: \d{2})?(?: (?:утра|вечера|ночи|дня))?)""").find(t)
        val hour=start?.groupValues?.get(1)?.let{time(it)}
        val trigger=when{
            "наушник" in t -> if("отключ" in t || "сним" in t)Trigger.UNPLUG else Trigger.HEADSET
            "с зарядки" in t || "от зарядки" in t->Trigger.BATTERY
            "на зарядк" in t || "к зарядк" in t->Trigger.POWER
            "заряд" in t && "ниже" in t->Trigger.LOW
            Regex("""(законч|заверш)\w* фокус""").containsMatchIn(t)->Trigger.FINISH
            Regex("""(нач|запущ)[а-я]* фокус""").containsMatchIn(t) && t.contains("когда")->Trigger.FOCUS
            hour!=null->Trigger.TIME
            old!=null->old.trigger
            else->return null
        }
        val arg=when(trigger){
            Trigger.TIME->hour?:old?.arg?:return null
            Trigger.LOW->Regex("""ниже (\d+)""").find(t)?.groupValues?.get(1)?:return null
            else->if(trigger==old?.trigger)old.arg else ""
        }
        val since=Regex("""после (\S+(?: \d{2})?(?: (?:утра|вечера|дня))?)""").find(t)?.groupValues?.get(1)?.let{time(it)}
        if("после " in t && since==null)return null
        val steps=mutableListOf<Pair<Int,Step>>()
        fun action(pattern:String,a:Act){Regex(pattern).find(t)?.let{steps.add(it.range.first to Step(a))}}
        action("включ(и|ай) музыку|продолж(и|ай) музыку",Act.PLAY)
        action("паузу|выключ(и|ай) музыку",Act.PAUSE)
        action("расписани|дела остал|осталось дел|план на|осталось на сегодня|оставшиеся дела",Act.PLAN)
        action("итоги дня",Act.REPORT)
        action("сводк[ау] уведомлений",Act.SUMMARY)
        action("фоновый режим",Act.MODE)
        for((regex,a) in listOf("""громкость (?:на )?(\d+)""" to Act.VOLUME,"""фокус на (\d+)""" to Act.FOCUS,
            """подожди (\d+)""" to Act.WAIT,"""(?:скажи|говори) (.+)""" to Act.SAY)){
            Regex(regex).find(t)?.let{steps.add(it.range.first to Step(a,it.groupValues[1]))}
        }
        if(steps.isEmpty() && old==null)return null
        val base=old?:Rule(name=when(trigger){
            Trigger.TIME->"Каждый день в "+arg
            Trigger.HEADSET->"Наушники"
            else->trigger.label
        })
        return base.copy(trigger=trigger,arg=arg,from=since?:base.from,
            days=when{ "по будням" in t ->31; "выходным" in t->96; else->base.days },
            steps=if(steps.isEmpty())base.steps else steps.sortedBy{it.first}.map{it.second},auto=false)
    }
    private fun offer(c:Context,r:Rule):String{
        val autoSpeech=r.trigger==Trigger.HEADSET && r.steps.any{it.act.spoken} && r.steps.none{it.act==Act.MODE} &&
            r.steps.size<12 && Rules.all(c).none{it.id==r.id}
        Engine.draft=if(autoSpeech)r.copy(headset=1,steps=listOf(Step(Act.MODE))+r.steps) else r
        Engine.notice(c)
        return "Черновик «"+r.name+"». Проверь условия и действия в «Сценариях» и нажми «Сохранить»."
    }
    fun command(c:Context,text:String,voice:Boolean=false):String?{
        val t=norm(text)
        if(t.isBlank())return null
        if(!Modules.enabled(c,Screen.Scenarios)){
            if(confidential.containsMatchIn(t))return "Включи модуль «Сценарии»."
            return null
        }
        val rules=Rules.all(c)
        val phrase=rules.firstOrNull{it.enabled && it.trigger==Trigger.VOICE && norm(it.arg)==t}
        val direct=Regex("""^(включи|выключи|отключи|измени|запусти) сценарий (.+)""").matchEntire(t)
        val create=t.startsWith("создай сценарий") || t.startsWith("добавь сценарий") ||
            (t.startsWith("когда ") || t.startsWith("каждый день ") || t.startsWith("по будням ")) && Regex("наушник|зарядк|фокус|заряд ниже|каждый день|по будням").containsMatchIn(t) &&
            Regex("включ|постав|расска|прочи|скажи|громкост|говори|итоги|паузу").containsMatchIn(t)
        val personal=confidential.containsMatchIn(t)
        val legacy=JarvisCommands.parse(t)
        val phone=Regex("^(поставь |установи |включи |выключи |открой |запусти |сделай )?(громкость|яркость|таймер|будильник|фонарик|не беспокоить|режим не беспокоить|wifi|вай фай|bluetooth|блютуз)( |$)").containsMatchIn(t) ||
            t.startsWith("открой ") || t.startsWith("запусти ") || t.startsWith("включи навигатор")
        if(t=="мои сценарии")return rules.joinToString(", "){it.name+if(it.enabled)"" else " выключен"}.ifBlank{"Сценариев ещё нет."}
        if(t=="важные уведомления" || t=="пропущенные уведомления")return Alerts.summary(c,t.startsWith("важные"))
        if(!phone && !personal && !create && direct==null && phrase==null){
            if(legacy in listOf(JarvisCommand.UNKNOWN,JarvisCommand.STOP_DIALOGUE,JarvisCommand.STOP_SPEAKING,JarvisCommand.BATTERY_LEVEL))return null
            if(Engine.level(c)==0)return "Команды телефона выключены."
            return null
        }
        if(c.locked())return "Сначала разблокируй телефон."
        if(Engine.level(c)==0)return "Сценарии и управление телефоном отключены."
        if(create)return parseRule(text)?.let{offer(c,it)}?:"Уточни условие и действие. Например, «Когда подключаю наушники, включай музыку»."
        if(phrase!=null)return launch(c,phrase,voice)
        if(direct!=null){
            val verb=direct.groupValues[1]
            val name=direct.groupValues[2]
            val r=rules.sortedByDescending{it.name.length}.firstOrNull{norm(it.name)==name ||
                verb=="измени" && name.startsWith(norm(it.name)+" ")}?:return "Не нашёл такой сценарий."
            if(verb=="запусти")return launch(c,r,voice)
            if(verb=="измени")return offer(c,parseRule(name.removePrefix(norm(r.name)).trim(),r)?:r.copy(auto=false))
            val enable=verb=="включи"
            if(Engine.level(c)==4 && r.auto && !r.steps.any{it.act.sensitive}){
                return Rules.save(c,r.copy(enabled=enable))?:if(enable)"Сценарий включён." else "Сценарий выключен."
            }
            return offer(c,r.copy(enabled=enable))
        }
        if(!prefs(c).getBoolean("phone",true))return "Команды телефона выключены."
        if(personal){
            val raw=text.replaceFirst(Regex("""^\s*(?:джарвис[, ]+)?""",RegexOption.IGNORE_CASE),"").trim().trimEnd('.')
            if(t.startsWith("ответь в ")){
                val match=Regex("""ответь в (.+?)(?:\s+текст\s*[: ]\s*|[:,]\s*)(.+)""",RegexOption.IGNORE_CASE).matchEntire(raw)
                    ?:return "Скажи «Ответь в телегу текст буду через час»."
                val pkg=Phone.resolve(c,match.groupValues[1])?:return "Уточни псевдоним приложения."
                return Alerts.prepare(c,pkg,match.groupValues[2])
            }
            val match=Regex("""(позвони|набери|напиши(?: (?:смс|sms))?|отправь (?:смс|sms|сообщение))(?: на номер)?\s+(\+?\d[\d ()\-]*)(?:[,: ]+\s*(?:текст )?(.+))?""",RegexOption.IGNORE_CASE).matchEntire(raw)
                ?:return "Назови номер цифрами и при необходимости текст."
            val number=match.groupValues[2].replace(Regex("""[ ()\-]"""),"")
            val s=if(t.startsWith("позвони") || t.startsWith("набери"))Step(Act.DIAL,number)
                else Step(Act.SMS,number,match.groupValues[3])
            return submit(c,s)
        }
        val n=Regex("""\d+""").find(t)?.value
        val s=when{
            t=="запусти музыку"->(Phone.resolve(c,"музыку")?:Phone.resolve(c,"музыка"))?.let{Step(Act.OPEN,it)}?:Step(Act.PLAY)
            t=="запусти таймер фокуса" || t=="запусти фокус" ->Step(Act.FOCUS)
            t.startsWith("запусти фокус на ")->Step(Act.FOCUS,n?:return "Уточни длительность в минутах.")
            "фонарик" in t->Step(Act.LIGHT,if("выключ" in t)"off" else "on")
            "не беспокоить" in t->Step(Act.DND,if("выключ" in t)"off" else "on")
            "громкость" in t && n!=null->Step(Act.VOLUME,n)
            "яркость" in t && n!=null->Step(Act.BRIGHT,n)
            "таймер" in t->{
                val min=n?.toIntOrNull()?:return "Назови число минут."
                if("секунд" in t || min !in 1..1440)return "Для таймера укажи от 1 до 1440 минут."
                Step(Act.TIMER,(if("час" in t)min*60 else min).toString())
            }
            "будильник" in t && (" на " in t || " в " in t)->Step(Act.ALARM,time(t.substringAfterLast(" на ").substringAfterLast(" в "))?:return "Уточни время будильника.")
            "вай фай" in t || "wifi" in t->Step(Act.WIFI)
            "блютуз" in t || "bluetooth" in t->Step(Act.BT)
            legacy!=JarvisCommand.UNKNOWN->return null
            t.startsWith("открой ") || t.startsWith("запусти ") || t.startsWith("включи навигатор")->{
                val name=t.substringAfter(" ")
                val pkg=Phone.resolve(c,name)?:if(name=="музыку")Phone.resolve(c,"музыка") else null
                if(pkg==null)return "Уточни название приложения. Если нужно, я могу запомнить его в «Сценариях»."
                Step(Act.OPEN,pkg)
            }
            else ->return null
        }
        return submit(c,s)
    }
    fun submit(c:Context,s:Step,manual:Boolean=false):String{
        if(!s.valid())return "Проверь параметры действия."
        return Engine.request(c,Rule(name=s.act.label,arg="команда",steps=listOf(s)),direct=true,manual=manual)
    }
    private fun launch(c:Context,r:Rule,voice:Boolean):String{
        if(!voice)return Engine.request(c,r)
        val spoken=mutableListOf<String>()
        Engine.turnSpeech=spoken
        val status=try{Engine.request(c,r)}finally{Engine.turnSpeech=null}
        return if(spoken.isEmpty())status else spoken.joinToString(". ")
    }
}
