package com.nikita.habits

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

internal data class ImportPreview(val json:String,val count:Int,val notice:String)
internal class ImportIssue(override val message:String):IllegalArgumentException(message)

/** Normalize before preview. The exact previewed JSON is used for the subsequent import. */
internal fun prepareBackup(text:String,repo:ItemRepository):ImportPreview{
    fun parse(s:String):Any{
        val tok=JSONTokener(s.trim().removePrefix("\uFEFF"))
        val result=tok.nextValue()
        if(tok.nextClean()!='\u0000')throw ImportIssue("Лишние данные после конца файла.")
        return result
    }
    val raw=parse(text)
    val root=when(val value=if(raw is String)parse(raw) else raw){
        is JSONObject->value
        is JSONArray->JSONObject().put("items",value)
        else->throw ImportIssue("Выбери JSON с записями Habits или 4LIFE.")
    }
    if(root.has("version") && root.optInt("version",-1) !in 1..ItemRepository.SCHEMA)
        throw ImportIssue("Версия копии не поддерживается.")
    val section=root.opt("items")?:root.opt("habits")?:root.opt("list")
    val rows=(if(section is String)parse(section) else section) as? JSONArray
        ?:throw ImportIssue("В файле нет списка записей. Проверь, что выбрана копия данных, а не тема.")
    if(rows.length()==0 && !root.has("version"))throw ImportIssue("В старом файле нет записей.")
    val ids=mutableSetOf<String>()
    var fixed=0
    var replaced=0
    for(i in 0 until rows.length()){
        fun issue(key:String):Nothing=throw ImportIssue("Запись №${i+1} · проверь поле $key. Данные не изменены.")
        val item=rows.optJSONObject(i)?:issue("запись")
        if(item.opt("title") !is String)issue("title")
        if(item.has("type") && ItemType.values().none{it.name==item.optString("type")})issue("type")
        val id=if(item.isNull("id"))"" else item.optString("id")
        if(id.isBlank()||!ids.add(id)){
            val newId=UUID.randomUUID().toString()
            ids.add(newId)
            item.put("id",newId)
            replaced++
        }
        for(k in listOf("time","remindAt","date","duration","remind","interval")){
            if(item.isNull(k))continue
            val v=item.getString(k).trim()
            if(v.isEmpty() || v=="null" || (k=="interval" && v=="0")){
                item.remove(k)
                fixed++
                continue
            }
            if(k=="date"){
                val date=runCatching{ LocalDate.parse(v) }.getOrNull()?:issue(k)
                item.put(k,date.toString())
            }else if(k=="time" || k=="remindAt"){
                val short=if(v.count{it==':'}==2 && v.endsWith(":00"))v.dropLast(3) else v
                val time=runCatching{LocalTime.parse(short.padStart(5,'0'))}.getOrNull()?:issue(k)
                if(time.second!=0 || time.nano!=0)issue(k)
                if(time.toString()!=v)fixed++
                item.put(k,time.toString())
            }else{
                val number=v.toIntOrNull()?:issue(k)
                if(k=="interval" && number<1)issue(k)
                item.put(k,number)
            }
        }
        if(item.isNull("done") && item.optJSONArray("doneDates")!=null)item.put("done",item.getJSONArray("doneDates"))
        for(k in listOf("days","done"))if(!item.isNull(k)&&item.optJSONArray(k)==null)issue(k)
        val read=runCatching{itemFromJson(item)}.getOrNull()?:issue("days")
        if(read.repeatDays.any{it !in 1..7})issue("days")
    }
    val result=JSONObject().put("version",ItemRepository.SCHEMA).put("items",rows)
    var skipped=0
    val history=JSONArray()
    val old=root.optJSONArray("history")
    if(old!=null)for(i in 0 until old.length()){
        val h=old.optJSONObject(i)
        if(h!=null && h.opt("a") is String && h.optString("t").toLongOrNull()!=null)history.put(h)
        else skipped++
    }else if(!root.isNull("history"))skipped++
    result.put("history",history)
    val settings=root.optJSONObject("settings")
    var omitted=0
    if(settings!=null){
        for(name in listOf("ai","card","jarvis_giga")){
            if(!settings.has(name))continue
            val group=settings.optJSONObject(name)
            if(group==null){settings.remove(name);omitted++;continue}
            for(k in group.keys().asSequence().toList()){
                val single=JSONObject().put(name,JSONObject().put(k,group.get(k)))
                if(runCatching{SettingsBackup.validate(single)}.isFailure){
                    group.remove(k)
                    omitted++
                }
            }
        }
        if(settings.has("mind19"))runCatching{Mind.validate(settings.getJSONObject("mind19"))}.getOrElse{
            throw ImportIssue("Журнал Jarvis в копии повреждён. Данные не изменены.")
        }
        if(settings.has("knowledge17"))runCatching{Knowledge.decode(settings.getJSONArray("knowledge17"))}.getOrElse{
            throw ImportIssue("База знаний в копии повреждена. Данные не изменены.")
        }
        result.put("settings",settings)
    }else if(!root.isNull("settings"))omitted++
    val json=result.toString()
    val count=repo.previewImport(json)?:throw ImportIssue("Неверная структура записей или истории.")
    val notice=buildString{
        if(fixed>0)append(" Исправлено полей — $fixed.")
        if(replaced>0)append(" Новых ID — $replaced. Проверь связи с целями.")
        if(skipped>0)append(" Пропущено строк истории — $skipped.")
        if(omitted>0)append(" Пропущено несовместимых настроек — $omitted.")
    }
    return ImportPreview(json,count,notice)
}
