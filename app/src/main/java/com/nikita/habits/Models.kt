package com.nikita.habits

import android.content.Context
import org.json.*
import kotlinx.coroutines.*
import java.io.*
import java.net.*
import java.time.LocalDate
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.input.PasswordVisualTransformation

internal enum class Lane(val title:String){
    TALK("Беседа"), LIVE("Live и голос"), STUDY("Разбор и планирование"),
    SCENE("Сценарии"), NIGHT("Ночной обзор")
}
internal object Models {
    val permissions=linkedMapOf("day" to "Расписание и инструменты","memory" to "Личные выдержки и профиль",
        "conditions" to "Условия устройства","settings" to "Значения настроек","scene" to "Текст сценариев",
        "night" to "Ночной анализ")
    fun ai(c:Context)=c.getSharedPreferences("ai",0)
    fun policy(c:Context)=c.getSharedPreferences("network19",0)
    fun value(c:Context,k:String,default:String="")=ai(c).getString(k,default).orEmpty().trim()
    private fun preset(id:String)=AiPresets.all.firstOrNull{it.id==id}?:throw AiException("Выбери модель в настройках.")
    fun label(id:String)=AiPresets.all.firstOrNull{it.id==id}?.label?:if(id=="cloudflare")"Cloudflare" else "Groq"
    fun lane(input:String,voice:Boolean)=when{
        input.length>400 || Regex("подумай|поглубже|подробно|сравни|продумай|обоснуй|разбери|проанализируй|объясни|составь план|почему ты|поспорь|исследуй",RegexOption.IGNORE_CASE).containsMatchIn(input)->Lane.STUDY
        voice->Lane.LIVE
        else->Lane.TALK
    }
    fun chosen(c:Context,lane:Lane)=policy(c).getString("lane."+lane.name,null)?.takeIf{it.isNotBlank()}?:AiSettings(c).preset.id
    fun allow(c:Context,id:String,kind:String):Boolean{
        val key=preset(id).keyId
        val legacy=key==AiSettings(c).preset.keyId && key in listOf("groq","router","custom") && kind!="night"
        return policy(c).getBoolean("$key.$kind",legacy)
    }
    fun identity(c:Context):String{
        val cfg=AiSettings(c)
        return cfg.preset.keyId+"|"+cfg.customBase+"|"+value(c,"ollama_base")+
            "|"+policy(c).getLong("generation",0)
    }
    fun update(c:Context,block:android.content.SharedPreferences.Editor.()->Unit){
        val p=policy(c)
        p.edit().apply(block).putLong("generation",p.getLong("generation",0)+1).apply()
    }
    fun endpoint(base:String,local:Boolean):Boolean=runCatching {
        val u=URI(base)
        !u.host.isNullOrBlank() && u.userInfo==null && u.query==null && u.fragment==null &&
            (u.scheme=="https" || (local && u.scheme=="http" && u.host in setOf("127.0.0.1","localhost")))
    }.getOrDefault(false)
    private fun client(c:Context,id:String):AiProvider{
        val p=preset(id)
        val base=when(id){"custom","ollama"->value(c,id+"_base",p.baseUrl);else->p.baseUrl}
        val model=if(id.startsWith("groq"))p.model else value(c,id+"_model",p.model)
        val key=value(c,"key_"+p.keyId).ifBlank{if(id=="ollama")"ollama" else ""}
        if(!endpoint(base,id=="ollama"))throw AiException("Нужен адрес HTTPS. Для Ollama по USB подойдёт http://127.0.0.1:11434/v1.")
        if(model.isBlank() || key.isBlank())throw AiException("Проверь ключ и модель · "+p.label)
        return OpenAiCompatProvider(base,model,key)
    }
    fun ready(c:Context)=Lane.values().any{lane->runCatching{client(c,chosen(c,lane))}.isSuccess}
    fun choices(c:Context,lane:Lane,requires:Set<String>):List<String>{
        val first=chosen(c,lane)
        val alt=policy(c).getString("backup",null)
        return listOfNotNull(first,alt?.takeIf{it.isNotEmpty() && lane!=Lane.NIGHT && lane!=Lane.SCENE})
            .distinct().filter{id->AiPresets.all.any{it.id==id} && requires.all{allow(c,id,it)}}
    }
    private fun stats(c:Context)=c.getSharedPreferences("jarvis_usage19",0)
    private fun bucket(id:String)=when{ id.startsWith("groq")->"groq";id.startsWith("gemini")->"gemini";else->id }
    private fun prefix(id:String)=bucket(id)+"."
    private fun today(c:Context,id:String)=stats(c).getString(prefix(id)+"day",null)==LocalDate.now().toString()
    private fun used(c:Context,id:String,key:String)=if(today(c,id))stats(c).getLong(prefix(id)+key,0) else 0L
    fun usage(c:Context,id:String):String{
        val p=stats(c)
        val latency=p.getLong(prefix(id)+"ms",-1)
        return "Сегодня · "+used(c,id,"calls")+" запр. · "+(if(used(c,id,"approx")>0)"≈" else "")+used(c,id,"tokens")+" ток."+
            if(latency<0)"" else "\nПоследний · "+p.getString(prefix(id)+"result","")+" · $latency мс"
    }
    fun latest(c:Context)=stats(c).getString("model","Пока нет запросов").orEmpty()
    @Synchronized private fun claim(c:Context,id:String,lane:Lane,tokens:Long){
        val p=prefix(id)
        val count=used(c,id,"calls")
        val n=used(c,id,"tokens")
        val cap=value(c,"budget_"+bucket(id)).toLongOrNull()?.coerceIn(0,100000000)?:0
        if(cap>0 && n+tokens>if(lane==Lane.NIGHT)cap*7/10 else cap)
            throw AiException("Дневной бюджет для "+label(id)+" исчерпан.",true)
        val approx=used(c,id,"approx")
        stats(c).edit().putString(p+"day",LocalDate.now().toString()).putLong(p+"calls",count+1)
            .putLong(p+"tokens",n+tokens).putLong(p+"approx",approx).apply()
    }
    @Synchronized fun finish(c:Context,id:String,ms:Long,status:String,delta:Long=0,estimate:Boolean=false){
        val p=prefix(id)
        val e=stats(c).edit().putLong(p+"ms",ms).putString(p+"result",status)
        if(today(c,id))e.putLong(p+"tokens",(used(c,id,"tokens")+delta).coerceAtLeast(0))
            .putLong(p+"approx",used(c,id,"approx")+if(estimate)1 else 0)
        if(id !in setOf("groqVoice","cloudflare"))e.putString("model",label(id)+" · $status · $ms мс")
        e.apply()
    }
    private fun approx(value:String):Long=(value.length+2L)/3L
    // Keep an entire tool exchange on one endpoint, even if a later request fails.
    fun provider(c:Context,lane:Lane,needs:Set<String> = emptySet(),single:String?=null,
        factory:(String)->AiProvider={client(c,it)}):AiProvider=object:AiProvider{
        private var bound:String?=null
        private val initial=identity(c)
        override suspend fun chat(messages:List<JSONObject>,tools:JSONArray?,onPhrase:(suspend(String)->Unit)?):AiResult{
            val ids=if(single!=null)listOf(single) else choices(c,lane,needs).filter{bound==null || it==bound}
            var last:AiException?=null
            val input=approx(messages.toString()+tools)
            for(id in ids){
                currentCoroutineContext().ensureActive()
                if(initial!=identity(c))throw AiException("Доступ изменился. Повтори запрос.")
                var emitted=false
                var claimed=false
                val start=voiceNow()
                try{
                    val transport=factory(id)
                    if(transport is OpenAiCompatProvider){
                        val request=messages.lastOrNull{it.optString("role")=="user"}?.optString("content").orEmpty().take(2000)
                        val effort=policy(c).getString("effort","auto")
                        transport.deep=effort=="high" || (effort=="auto" && (lane==Lane.STUDY ||
                            Regex("подумай|поглубже|тщательно|не спеши",RegexOption.IGNORE_CASE).containsMatchIn(request)))
                        transport.reasoning=effort=="medium" || (effort=="auto" && (lane==Lane.NIGHT || request.length>220))
                    }
                    claim(c,id,lane,input)
                    claimed=true
                    val cb:(suspend (String)->Unit)?=if(onPhrase==null || (id.startsWith("gemini") && tools!=null))null else {s->emitted=true;onPhrase(s)}
                    val result=transport.chat(messages,tools,cb)
                    bound=id
                    val exact=result.tokens>0
                    finish(c,id,voiceNow()-start,"готово",if(exact)result.tokens-input else approx(result.text.orEmpty()+result.toolCalls),!exact)
                    return result
                }catch(e:Exception){
                    if(claimed)finish(c,id,voiceNow()-start,"прервано",-input)
                    if(e !is AiException || !e.retryable || emitted || bound!=null)throw e
                    last=e
                }
            }
            throw last?:AiException("Для этого запроса закрыт доступ к данным. Проверь «Маршруты и доступ».")
        }
    }
    suspend fun check(c:Context,id:String):String=try{
        val begin=voiceNow()
        val r=provider(c,Lane.TALK,single=id).chat(listOf(JSONObject().put("role","user").put("content","Ответь словом ок")),null)
        if(r.text.isNullOrBlank())"Нет текста" else "На связи · "+(voiceNow()-begin)+" мс"
    }catch(e:CancellationException){throw e}
     catch(e:Exception){(e as? AiException)?.userMessage?:"Ошибка соединения"}

    fun voiceIds(c:Context):List<String>{
        val pair=listOf("groqVoice","cloudflare")
        val p=policy(c)
        val first=p.getString("voice","groqVoice")?:"groqVoice"
        return (listOf(first)+if(p.getBoolean("voiceBackup",false))pair else emptyList()).distinct().filter{
            when(it){
                "groqVoice"->AiSettings(c).groqKey().isNotBlank()
                "cloudflare"->value(c,"key_cloudflare").isNotBlank() && value(c,"cf_account").matches(Regex("[a-fA-F0-9]{32}"))
                else->false
            }
        }
    }
    fun voiceReady(c:Context)=voiceIds(c).isNotEmpty()
    suspend fun recognize(c:Context,file:File,dialog:Boolean,groq:()->String):String{
        val ids=voiceIds(c)
        if(ids.isEmpty())throw AiException("Настрой распознавание в «Маршруты и доступ».")
        val first=ids.first()
        for((i,id) in (if(ids.size>1)ids else ids+first).withIndex()){
            currentCoroutineContext().ensureActive()
            if(id !in voiceIds(c))throw AiException("Настройки голоса изменились.")
            val start=voiceNow()
            claim(c,id,Lane.LIVE,0)
            try{
                val text=if(id=="groqVoice")groq() else cloudflare(c,file,dialog)
                finish(c,id,voiceNow()-start,"готово")
                return text
            }catch(e:Exception){
                finish(c,id,voiceNow()-start,"прервано")
                if(i>0 || e !is IOException && (e !is AiException || !e.retryable || ids.size==1))throw e
                delay(240)
            }
        }
        throw AiException("Не удалось распознать речь.")
    }
    private fun cloudflare(c:Context,file:File,dialog:Boolean):String{
        if(file.length()>8_000_000)throw AiException("Раздели длинную диктовку на части.")
        val account=value(c,"cf_account")
        val url="https://api.cloudflare.com/client/v4/accounts/$account/ai/run/@cf/openai/whisper-large-v3-turbo"
        val http=URL(url).openConnection() as HttpURLConnection
        try{
            http.instanceFollowRedirects=false
            http.connectTimeout=6000
            http.readTimeout=if(dialog)16000 else 40000
            http.requestMethod="POST"
            http.doOutput=true
            http.setRequestProperty("Authorization","Bearer "+value(c,"key_cloudflare"))
            http.setRequestProperty("Content-Type","application/json")
            val audio=android.util.Base64.encodeToString(file.readBytes(),android.util.Base64.NO_WRAP)
            http.outputStream.bufferedWriter().use{it.write(JSONObject().put("audio",audio).put("language","ru").toString())}
            val status=http.responseCode
            if(status !in 200..299)throw AiException("Cloudflare · ошибка $status",status==429 || status>=500)
            val root=http.inputStream.bufferedReader().use{JSONObject(it.readText())}
            return root.getJSONObject("result").getString("text").trim()
        }finally{http.disconnect()}
    }
}

@Composable private fun ApiField(c:Context,key:String,label:String,default:String="",secret:Boolean=false){
    var value by remember(key){mutableStateOf(Models.value(c,key,default))}
    OutlinedTextField(value,{raw->
        value=if(key.startsWith("budget_"))raw.filter(Char::isDigit).take(8) else raw
        Models.ai(c).edit().putString(key,value.trim()).apply()
        if(key.endsWith("_base"))Models.update(c){}
    },label={Text(label)},singleLine=true,modifier=Modifier.fillMaxWidth(),
        visualTransformation=if(secret)PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None)
}
@Composable internal fun ModelFields(c:Context,id:String){
    if(id.startsWith("gemini") || id=="router"){ModelPicker21(c,id);return}
    if(id!="ollama")return
    val p=AiPresets.all.first{it.id==id}
    if(id=="ollama"){
        ApiField(c,"ollama_base","Адрес · с /v1",p.baseUrl)
        Text("По USB на компьютере выполни adb reverse tcp:11434 tcp:11434. Для удалённого компьютера нужен HTTPS. Скорость зависит от модели и процессора.",fontSize=13.sp,color=Dim)
    }
    ApiField(c,id+"_model","Модель с поддержкой инструментов",p.model)
}
@Composable internal fun ModelPanel(c:Context){
    val p=Models.policy(c)
    val ids=AiPresets.all.map{it.id}
    @Composable fun chooser(key:String,title:String,options:List<String>,default:String="",empty:String="Основная"){
        var current by remember(key){mutableStateOf(p.getString(key,default))}
        Text(title,color=Look.ink,modifier=Modifier.padding(top=10.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
            for(id in options)SelChip(if(id.isBlank())empty else Models.label(id),current==id){
                current=id;Models.update(c){putString(key,id)}
            }
        }
    }
    @Composable fun toggle(key:String,title:String,initial:Boolean,note:String=""){
        var value by remember(key){mutableStateOf(p.getBoolean(key,initial))}
        SwitchRow(title,note,value){value=it;Models.update(c){putBoolean(key,it)}}
    }
    Fold("Маршруты и доступ"){
        Text("Если ничего не менять, все задачи останутся у основной модели. Текст запроса и выбранный стиль получает каждая назначенная модель.",color=Dim,fontSize=13.sp)
        var effort by remember{mutableStateOf(p.getString("effort","auto"))}
        Text("GPT-OSS · глубина размышлений",color=Look.ink)
        Row(Modifier.horizontalScroll(rememberScrollState())){
            for((k,v) in mapOf("auto" to "Авто","low" to "Быстро","medium" to "Средне","high" to "Глубоко"))
                SelChip(v,effort==k){effort=k;Models.update(c){putString("effort",k)}}
        }
        Text("В авто скажи «Подумай поглубже», чтобы дать модели больше времени.",color=Dim,fontSize=13.sp)
        for(lane in Lane.values())chooser("lane."+lane.name,lane.title,listOf("")+ids)
        chooser("backup","Резерв для чата и голоса",listOf("")+ids,empty="Без резерва")
        Text("Резерв получает тот же запрос и разрешённый контекст при сбое связи или исчерпании лимита. После начала ответа переключения нет.",color=Dim,fontSize=13.sp)
        Fold("Распознавание голоса"){
            chooser("voice","Сервис Whisper",listOf("groqVoice","cloudflare"),"groqVoice")
            if(AiSettings(c).preset.keyId!="groq")ApiField(c,"key_groq","Ключ Groq",secret=true)
            ApiField(c,"cf_account","Cloudflare · Account ID")
            ApiField(c,"key_cloudflare","Токен Workers AI",secret=true)
            toggle("voiceBackup","Резерв для аудио",false,"Разрешить отправить запись второму сервису при сбое или отсутствии ключа.")
            for(id in listOf("groqVoice","cloudflare"))Text(Models.label(id)+" · "+Models.usage(c,id).replace(Regex(""" · ≈?\d+ ток\.""") ,""),color=Dim)
        }
        Fold("Данные и расход"){
            Text("Проверка отправляет один короткий запрос. Лимит в токенах ограничивает старт запросов, ответ может превысить его. Пустое поле снимает ограничение. Знак ≈ означает оценку по длине текста.",fontSize=13.sp,color=Dim)
            val scope=rememberCoroutineScope()
            for(m in AiPresets.all.distinctBy{it.keyId}){
                val id=if(m.keyId==AiSettings(c).preset.keyId)AiSettings(c).presetId else m.id
                Fold(if(m.keyId=="groq")"Groq · обе модели" else m.label){
                    var status by remember{mutableStateOf("")}
                    Text(Models.usage(c,id),color=Look.ink)
                    TextButton({status="Проверяю…";scope.launch{status=Models.check(c,id)}},enabled=status!="Проверяю…"){Text(status.ifEmpty{"Проверить связь"})}
                    ApiField(c,"budget_"+m.keyId,"Мягкий лимит токенов в сутки")
                    for((kind,title) in Models.permissions)toggle(m.keyId+"."+kind,title,Models.allow(c,id,kind))
                    Text("Для личной памяти, условий и ночного анализа нужно также включить передачу в самом разделе. Если расписание закрыто, модель видит только текущую реплику.",fontSize=13.sp,color=Dim)
                }
            }
        }
    }
}
