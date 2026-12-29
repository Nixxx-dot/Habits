package com.nikita.habits

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class ChatTransportTest{
    private class Response(val code:Int,val body:String,val type:String):HttpURLConnection(URL("https://example.invalid")){
        val payload=ByteArrayOutputStream()
        var closed=false
        override fun connect(){}
        override fun disconnect(){closed=true}
        override fun usingProxy()=false
        override fun getResponseCode()=code
        override fun getOutputStream()=payload
        override fun getContentType()=type
        override fun getInputStream()=body.byteInputStream()
        override fun getErrorStream()=body.byteInputStream()
    }

    @Test fun unsupportedStreamingFallsBackOnce()=runBlocking{
        val first=Response(400,"stream is not supported","application/json")
        val second=Response(200,"""{"choices":[{"message":{"content":"Ответ"}}]}""","application/json")
        val requests=ArrayDeque(listOf(first,second))
        val provider=OpenAiCompatProvider("https://example.invalid","test","dummy"){ requests.removeFirst() }
        val reply=provider.chat(emptyList(),null){error("unexpected partial")}
        check(reply.text=="Ответ" && first.closed && second.closed)
        check(JSONObject(first.payload.toString()).getBoolean("stream"))
        check(!JSONObject(second.payload.toString()).has("stream"))
    }

    @Test fun oneStreamAndNoRetryAfterPartial()=runBlocking{
        val data="""data: {"choices":[{"delta":{"content":"Сейчас свободно. Дальше"}}]}

data: {"choices":[{"delta":{"content":" учёба."},"finish_reason":"stop"}]}

data: [DONE]
"""
        for(fail in listOf(false,true)){
            val response=Response(200,if(fail)data.substringBefore("\n\n") else data,"text/event-stream; charset=utf-8")
            var n=0
            val provider=OpenAiCompatProvider("https://example.invalid","test","dummy"){n++;response}
            val heard=mutableListOf<String>()
            val result=runCatching{provider.chat(emptyList(),null){heard.add(it)}}
            check(n==1 && response.closed && heard.first()=="Сейчас свободно.")
            if(fail)check(result.isFailure && heard.size==1)
            else check(result.getOrThrow().text=="Сейчас свободно. Дальше учёба." && heard.size==2)
        }
    }
}
