package com.nikita.habits

import android.annotation.SuppressLint
import android.content.Context
import android.media.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** One audio input at a time. Manual input has priority over background detection. */
internal object Microphone {
    @Volatile private var owner:Any?=null
    @Volatile private var background=false
    val manual get()=owner!=null

    @Synchronized fun enterBackground():Boolean {
        if(manual || background)return false
        background=true
        return true
    }
    @Synchronized fun leaveBackground(){background=false}
    @Synchronized fun release(token:Any){ if(owner===token)owner=null }
    suspend fun claim(token:Any):Boolean {
        synchronized(this){
            if(owner!=null)return false
            owner=token
        }
        try {
            repeat(80){
                if(!background)return true
                delay(25)
            }
        } catch(e:CancellationException){release(token);throw e}
        release(token)
        return false
    }

    @SuppressLint("MissingPermission")
    suspend fun <T> read(c:Context,block:suspend (AudioRecord)->T):T {
        val ch=AudioFormat.CHANNEL_IN_MONO
        val fmt=AudioFormat.ENCODING_PCM_16BIT
        val size=AudioRecord.getMinBufferSize(16000,ch,fmt)
        check(size>0)
        val rec=AudioRecord(InputProfile.source(c),16000,ch,fmt,maxOf(32000,size))
        var denoiser:android.media.audiofx.NoiseSuppressor?=null
        try {
            check(rec.state==AudioRecord.STATE_INITIALIZED)
            if(prefs(c).getString("inputMode","")=="speech"){
                denoiser=runCatching{
                    if(android.media.audiofx.NoiseSuppressor.isAvailable())
                        android.media.audiofx.NoiseSuppressor.create(rec.audioSessionId) else null
                }.getOrNull()
                runCatching{denoiser?.setEnabled(true)}
            }
            InputProfile.preferred(c)?.let{runCatching{rec.setPreferredDevice(it)}}
            currentCoroutineContext().ensureActive()
            rec.startRecording()
            check(rec.recordingState==AudioRecord.RECORDSTATE_RECORDING)
            InputProfile.route=InputProfile.describe(rec.routedDevice)
            return block(rec)
        }finally{
            runCatching{rec.stop()}
            runCatching{denoiser?.release()}
            rec.release()
        }
    }
}

internal fun level(frame:ShortArray,n:Int):Double {
    var sum=0.0
    for(i in 0 until n)sum+=frame[i].toDouble()*frame[i]
    return sqrt(sum/n.coerceAtLeast(1))
}

/** 20 ms frames, 360 ms pre-roll inside the active listening window. */
internal class SpeechGate(private val sensitive:Boolean, pauseMs:Int,private val adaptive:Boolean=false) {
    private val endFrames=pauseMs.coerceIn(200,2200)/20
    private val onset=if(sensitive)3 else 4
    private val pre=ArrayDeque<ShortArray>()
    private val pcm=ByteArrayOutputStream()
    private var noise=70.0
    private var loud=0
    private var quiet=0
    private var frames=0
    private var hesitation=0
    private var lastLevel=0.0
    private var stable=0
    private var spoken=0
    var lastWait=0
        private set
    var capturing=false
        private set
    fun reset(){
        pre.clear()
        pcm.reset()
        capturing=false
        loud=0
        quiet=0
        frames=0
        hesitation=0
        spoken=0
        lastLevel=0.0
        stable=0
    }
    private fun append(s:ShortArray,n:Int){
        for(i in 0 until n){
            pcm.write(s[i].toInt())
            pcm.write(s[i].toInt() shr 8)
        }
    }
    fun feed(s:ShortArray,n:Int):ByteArray? {
        val rms=level(s,n)
        val threshold=if(sensitive)maxOf(78.0,noise*1.85) else maxOf(160.0,noise*2.35)
        if(!capturing){
            if(rms<threshold)noise=noise*0.97+rms*0.03
            pre.addLast(s.copyOf(n))
            if(pre.size>18)pre.removeFirst()
            loud=if(rms>threshold)loud+1 else 0
            if(loud>=onset){
                capturing=true
                pre.forEach{append(it,it.size)}
                pre.clear()
            }
            return null
        }
        append(s,n)
        frames++
        // A persistent, nearly flat level is often ventilation. Re-estimate
        // the floor instead of uploading thirty seconds of steady sound.
        if(adaptive && rms>=threshold*0.68){
            stable=if(kotlin.math.abs(lastLevel-rms)<=rms*0.12)stable+1 else 0
            lastLevel=rms
            if(stable>=38){
                noise=rms
                if(spoken<=stable+2){reset();return null}
            }
        }else stable=0
        if(rms>threshold*0.68 && stable<38){
            if(quiet>=6)hesitation=maxOf(hesitation,quiet)
            spoken++
            quiet=0
        }else quiet++
        // A speaker who has already paused inside a sentence gets more room.
        val extra=when{
            !adaptive -> 0
            spoken<15 -> 8
            hesitation>0 -> minOf(14,hesitation/2+3)
            else -> 0
        }
        if(quiet<minOf(110,endFrames+extra) && frames<1500)return null
        lastWait=quiet*20
        val result=if(spoken+onset>=7){
            val bytes=pcm.toByteArray()
            // Keep a short tail. Long silence adds upload bytes and no speech.
            if(adaptive && quiet>6)bytes.copyOf((bytes.size-(quiet-6)*640).coerceAtLeast(0)) else bytes
        }else null
        reset()
        return result
    }
    companion object{
        fun from(c:Context)=SpeechGate(prefs(c).getString("sensitivity","")=="high",
            c.pauseMs(), c.option("voiceAdaptive"))
    }
}

internal fun speechFile(c:Context,pcm:ByteArray):File{
    val header=ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply{
        put("RIFF".toByteArray()); putInt(36+pcm.size); put("WAVEfmt ".toByteArray())
        putInt(16); putShort(1); putShort(1); putInt(16000); putInt(32000)
        putShort(2); putShort(16); put("data".toByteArray()); putInt(pcm.size)
    }
    val file=File.createTempFile("utterance-", ".wav",c.cacheDir)
    try { file.outputStream().use{it.write(header.array());it.write(pcm)} }
    catch(e:Exception){file.delete();throw e}
    return file
}

internal fun usableTranscript(text:String):Boolean {
    val t=text.trim().lowercase().trimEnd('.','!','?')
    if(t in setOf("да","нет","не","угу","ага","ок","ну","эй","стоп"))return true
    if(t.count{it.isLetterOrDigit()}<2 || t.matches(Regex("""[\[(]?(?:музыка|шум|смех|тишина|аплодисменты|music|noise)[\])]?""")) ||
        t.matches(Regex("""(\S{1,20})(?:[ ,.!]+\1){3,}""")))return false
    return listOf("субтитр","продолжение следует","спасибо за просмотр","подписывайтесь").none{it in t}
}

/** One listening window per turn. Its clock starts after the cue, not during playback. */
internal class WakeWindow(follow:Boolean=false){
    var waiting=follow
        private set
    private var deadline=0L
    fun arm(now:Long,seconds:Int){
        waiting=true
        deadline=now+seconds*1000L
    }
    fun expired(now:Long,recording:Boolean)=waiting && deadline!=0L && now>=deadline && !recording
    fun trigger(raw:String)=raw=="джарвис" || raw.startsWith("джарвис ")
    fun acceptsLocal(raw:String)=raw.isNotBlank() && "[unk]" !in raw && (waiting || trigger(raw))
    companion object{
        fun afterReply(online:Boolean,followEnabled:Boolean,manual:Boolean)=online && followEnabled && !manual
    }
}

internal fun incomplete(text:String):Boolean{
    val t=text.trimEnd()
    return t.endsWith(",") || t.endsWith("…") || t.endsWith("...") ||
        com.nikita.habits.jarvis.JarvisCommands.normalize(t).substringAfterLast(" ") in
        setOf("в","к","на","из","и","или","но","чтобы","после","когда","если","для","потому","за","через","про","что-то")
}
internal fun joinSpeech(first:String?,next:String):String =
    if(first.isNullOrBlank())next.trim() else first.trimEnd().trimEnd('.')+" "+next.trim()
