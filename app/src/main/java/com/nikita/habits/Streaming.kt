package com.nikita.habits

import java.io.BufferedReader
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

/** Reassemble text and function arguments separately. Never execute an incomplete call. */
internal class ChatStream {
    private class Call {
        var id=""
        val name=StringBuilder()
        val args=StringBuilder()
    }
    private val calls=sortedMapOf<Int,Call>()
    private val answer=StringBuilder()
    private var finish:String?=null
    private var ended=false
    private var tokens=0
    fun accept(data:String):String {
        if(data=="[DONE]"){ended=true;return ""}
        val obj=JSONObject(data)
        if(obj.has("error"))throw AiException("Провайдер прервал генерацию.")
        val usage=obj.optJSONObject("usage")?:obj.optJSONObject("x_groq")?.optJSONObject("usage")
        if(usage!=null)tokens=usage.optInt("total_tokens",0)
        val part=obj.optJSONArray("choices")?.optJSONObject(0)?:return ""
        if(part.optInt("index",0)!=0)return ""
        if(!part.isNull("finish_reason"))finish=part.getString("finish_reason")
        val delta=part.optJSONObject("delta")?:return ""
        val pieces=delta.optJSONArray("tool_calls")
        if(pieces!=null)for(i in 0 until pieces.length()){
            val piece=pieces.getJSONObject(i)
            val index=piece.optInt("index",i)
            require(index in 0..31)
            val call=calls.getOrPut(index){Call()}
            if(!piece.isNull("id"))call.id=piece.getString("id")
            val fn=piece.optJSONObject("function")?:continue
            if(!fn.isNull("name"))call.name.append(fn.getString("name"))
            if(!fn.isNull("arguments"))call.args.append(fn.getString("arguments"))
            require(call.args.length<=65536 && call.name.length<=100)
        }
        val s=if(delta.isNull("content"))"" else delta.getString("content")
        answer.append(s)
        require(answer.length<=100000)
        return if(calls.isEmpty())s else ""
    }
    fun result():AiResult{
        if(finish=="length" || finish=="content_filter" || (!ended && finish==null))
            throw AiException("Ответ оборвался. Проверь историю перед повтором.")
        if(calls.isNotEmpty() && finish !in listOf("tool_calls","stop"))
            throw AiException("Модель не завершила поручение.")
        val actions=calls.map{(index,call)->
            val args=call.args.toString().ifBlank{"{}"}
            require(call.name.isNotBlank())
            JSONObject(args)
            ToolCall(call.id.ifBlank{"call_$index"},call.name.toString(),args)
        }
        if(actions.isEmpty() && answer.isBlank())throw AiException("Модель вернула пустой ответ.")
        return AiResult(answer.toString(),actions,tokens)
    }
}

/** Small, pronounceable chunks. Keep decimals and times together. */
internal class Phrases {
    private val pending=StringBuilder()
    fun push(s:String):List<String>{
        pending.append(s)
        val out=mutableListOf<String>()
        while(true){
            val end=(1 until pending.length).firstOrNull{ i->
                pending[i].isWhitespace() && (pending[i-1] in ".?!…\n" ||
                    pending[i]=='\n' || (i>=65 && pending[i-1] in ",:;") || i>=150)
            }?:break
            val phrase=pending.substring(0,end).trim()
            if(phrase.isNotEmpty())out.add(phrase)
            pending.delete(0,end+1)
        }
        return out
    }
    fun rest()=pending.toString().trim()
}

internal suspend fun readChatStream(reader:BufferedReader,onPhrase:suspend(String)->Unit):AiResult{
    val events=ChatStream()
    val phrases=Phrases()
    var total=0
    while(true){
        currentCoroutineContext().ensureActive()
        val line=reader.readLine()?:break
        total+=line.length
        require(total<8_000_000)
        if(!line.startsWith("data:"))continue
        val data=line.drop(5).trim()
        if(data.isEmpty())continue
        val s=events.accept(data)
        if(data=="[DONE]")break
        if(s.isNotEmpty())for(phrase in phrases.push(s))onPhrase(phrase)
    }
    val result=events.result()
    if(result.toolCalls.isEmpty() && phrases.rest().isNotBlank())onPhrase(phrases.rest())
    return result
}
