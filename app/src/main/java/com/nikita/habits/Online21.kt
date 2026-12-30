package com.nikita.habits

import android.content.Context
import android.net.Uri
import java.net.HttpURLConnection
import java.net.URL
import java.time.*
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import org.json.*
import kotlinx.coroutines.*

internal object FixedApi {
    private val hosts=setOf("ru.wikipedia.org","geocoding-api.open-meteo.com","api.open-meteo.com","generativelanguage.googleapis.com","openrouter.ai","api.groq.com")
    fun get(url:String,key:String=""):JSONObject{
        val u=URL(url)
        require(u.protocol=="https" && u.host in hosts && u.userInfo==null && u.port==-1)
        val c=u.openConnection() as HttpURLConnection
        return try{
            c.instanceFollowRedirects=false
            c.connectTimeout=5500;c.readTimeout=8500
            c.setRequestProperty("Accept","application/json")
            c.setRequestProperty("User-Agent","4LIFE/2.1 (https://github.com/Nixxx-dot/Habits)")
            if(key.isNotBlank()){
                require(u.host=="generativelanguage.googleapis.com" || u.host=="api.groq.com")
                if(u.host.startsWith("generative"))c.setRequestProperty("x-goog-api-key",key)
                else c.setRequestProperty("Authorization","Bearer "+key)
            }
            if(c.responseCode !in 200..299)throw AiException(when(c.responseCode){
                401,403->"Проверь ключ и регион."
                429->"Лимит запросов исчерпан."
                else->"Сервис недоступен · "+c.responseCode
            })
            c.inputStream.bufferedReader().use{r->
                val body=StringBuilder()
                val buf=CharArray(4096)
                while(true){
                    val n=r.read(buf)
                    if(n<0)break
                    require(body.length+n<3500000)
                    body.append(buf,0,n)
                }
                JSONObject(body.toString())
            }
        }finally{c.disconnect()}
    }
    suspend fun catalog(c:Context,id:String):List<String> = withContext(Dispatchers.IO){
        val google=id.startsWith("gemini")
        val key=if(google)Models.value(c,"key_gemini") else ""
        if(google && key.isBlank())throw AiException("Сначала вставь ключ Gemini.")
        val raw=if(google)get("https://generativelanguage.googleapis.com/v1beta/models?pageSize=200",key)
            else get("https://openrouter.ai/api/v1/models")
        val rows=raw.getJSONArray(if(google)"models" else "data")
        (0 until rows.length()).mapNotNull{j->
            val row=rows.getJSONObject(j)
            if(google){
                val name=row.optString("name").removePrefix("models/")
                name.takeIf{it.startsWith("gemini-") && "generateContent" in row.optJSONArray("supportedGenerationMethods")?.toString().orEmpty() &&
                    !Regex("image|tts|robotic|audio|embedding|live|computer-use").containsMatchIn(it)}
            }else row.optString("id").takeIf{it.endsWith(":free") && "tools" in row.optJSONArray("supported_parameters")?.toString().orEmpty()}
        }.distinct().sortedDescending()
    }
}

internal object Weather21 {
    private val trigger=Regex("""\b(погод[аыуе]|дождь|дожди|осадки|зонт|градусов|температура на улице|прогноз погоды)\b""")
    fun isQuery(t:String)=trigger.containsMatchIn(t) && !Regex("""^(добавь|запиши|запланируй|напомни|создай|запомни|удали|отложи|найди|когда я|если) """).containsMatchIn(t)
    fun city(t:String):String{
        val name=Regex("""(?:^| )(?:в городе|в|для) ([а-яa-z][а-яa-z -]*)""").find(t)?.groupValues?.get(1)?.split(Regex(""" (?:сегодня|завтра|послезавтра|сейчас|к |на |в |после|утром|вечером|днем|будет|ожидается)"""))?.first()?.trim().orEmpty()
        return when(name){
            "москве","москвы"->"Москва"
            "питере","санкт петербурге","петербурге","спб"->"Санкт-Петербург"
            "екатеринбурге","екб"->"Екатеринбург"
            "казани"->"Казань"
            "уфе"->"Уфа"
            "сочи"->"Сочи"
            "городе","двенадцать","семь","восемь","девять","десять","час"->""
            else->name
        }
    }
    suspend fun request(c:Context,place:String,t:String=place):String{
        val q=city(place).ifBlank{bridge(c).getString("city","").orEmpty()}
        val offset=when{"послезавтра" in t->2;"завтра" in t->1;else->0}
        val hour=Regex("""(?:к|в) (\d{1,2})\b""").find(t)?.groupValues?.get(1)?.toIntOrNull()?:when{
            "утром" in t->8;"вечером" in t->19;"днем" in t->14;"ночью" in t->1
            else->null
        }
        return forecast(c,q,null,hour,offset)
    }
    suspend fun forecast(c:Context,q:String,date:LocalDate?,hour:Int?,offset:Int=0):String{
        val p=bridge(c)
        if(!p.getBoolean("weather",false))return "Включи прогноз в Jarvis → Телефон и навыки. Достаточно города."
        if(hour!=null && hour !in 0..23)return "Уточни час от нуля до 23."
        return try{withContext(Dispatchers.IO){
            val pos=if(q.isBlank() && p.getBoolean("geo",false))Places.fix(c) else null
            val place=when{
                pos!=null->JSONObject().put("latitude",(pos.latitude*100).roundToInt()/100.0)
                    .put("longitude",(pos.longitude*100).roundToInt()/100.0).put("name","Здесь")
                q.length in 2..60 && q.matches(Regex("""[\p{L} -]+"""))->FixedApi.get("https://geocoding-api.open-meteo.com/v1/search?name="+Uri.encode(q)+"&language=ru&count=1")
                    .optJSONArray("results")?.optJSONObject(0)?:return@withContext "Не нашёл город. Укажи его в именительном падеже в настройках Jarvis."
                else->return@withContext "Укажи город в Jarvis → Телефон и навыки или дай доступ к свежей геопозиции."
            }
            ensureActive()
            if(!p.getBoolean("weather",false))return@withContext "Прогноз отключён."
            val url="https://api.open-meteo.com/v1/forecast?latitude="+place.getDouble("latitude")+"&longitude="+place.getDouble("longitude")+
                "&timezone=auto&forecast_days=7&current=temperature_2m,apparent_temperature&daily=temperature_2m_min,temperature_2m_max,precipitation_probability_max&hourly=temperature_2m,precipitation_probability"
            render(place.getString("name"),FixedApi.get(url),date,hour,offset)
        }}catch(e:CancellationException){throw e}
        catch(e:Exception){(e as? AiException)?.userMessage?:"Не получил прогноз Open-Meteo. Проверь подключение."}
    }
    fun render(label:String,r:JSONObject,date:LocalDate?,hour:Int?,offset:Int):String{
        val daily=r.getJSONObject("daily")
        val base=LocalDate.parse(daily.getJSONArray("time").getString(0))
        val target=date?:base.plusDays(offset.toLong())
        val i=(0 until daily.getJSONArray("time").length()).firstOrNull{daily.getJSONArray("time").getString(it)==target.toString()}?:return "Доступен прогноз на ближайшие семь дней."
        val title=label+", "+target.format(DateTimeFormatter.ofPattern("dd.MM"))
        val chance:Int
        val temp:String
        if(hour!=null){
            val h=r.getJSONObject("hourly")
            val times=h.getJSONArray("time")
            val j=(0 until times.length()).firstOrNull{times.getString(it)==target.toString()+"T"+minToHhmm(hour*60)}?:return "Для этого часа нет данных."
            chance=h.getJSONArray("precipitation_probability").optInt(j,-1)
            temp="к "+hour+" ч. "+h.getJSONArray("temperature_2m").getDouble(j).roundToInt()+"°"
        }else{
            chance=daily.getJSONArray("precipitation_probability_max").optInt(i,-1)
            temp=(if(i==0)"сейчас "+r.getJSONObject("current").getDouble("temperature_2m").roundToInt()+"°, " else "")+
                "от "+daily.getJSONArray("temperature_2m_min").getDouble(i).roundToInt()+" до "+daily.getJSONArray("temperature_2m_max").getDouble(i).roundToInt()+"°"
        }
        return title+" · "+temp+(if(chance in 0..100)", вероятность осадков "+chance+"%" else "")+
            (if(chance>=60)". Лучше захвати зонт." else ".")+" Open-Meteo."
    }
}
