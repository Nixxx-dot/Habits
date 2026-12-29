package com.nikita.habits

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.*

internal fun voiceNow()=SystemClock.elapsedRealtime()
internal fun Context.option(name:String,default:Boolean=true)=
    prefs(this).getString(name,if(default)"on" else "off")=="on"
internal fun Context.pauseMs()=prefs(this).getString("pauseMs","440")?.toIntOrNull()?.coerceIn(200,2200)?:440

internal data class VoiceSample(val mode:String,val wait:Int,val recognition:Long?,val processing:Long?,
                                val synth:Long?,val total:Long?,val path:String)
internal object Delays {
    private val last=mutableStateListOf<Pair<Long,VoiceSample>>()
    val samples get()=last.map{it.second}
    fun publish(id:Long,sample:VoiceSample){
        if(android.os.Looper.myLooper()!=android.os.Looper.getMainLooper()){
            android.os.Handler(android.os.Looper.getMainLooper()).post{publish(id,sample)}
            return
        }
        if(last.none{it.first==id})last.add(0,id to sample)
        else last[last.indexOfFirst{it.first==id}]=id to sample
        while(last.size>6)last.removeAt(last.lastIndex)
    }
    fun clear()=last.clear()
}

/** One utterance. Only durations enter the in-memory diagnostics. */
internal class Timing(val mode:String,val wait:Int=0,val captured:Long=voiceNow()){
    private val id=ids.incrementAndGet()
    private var start:Long?=null
    private var recognized:Long?=null
    private var requested:Long?=null
    private var spoken:Long?=null
    @Volatile private var ready:Long?=null
    var path="Локально"
    fun startRecognition(){start=voiceNow()}
    fun recognized(){recognized=voiceNow()}
    fun requested(){if(requested==null){requested=voiceNow();publish()}}
    fun started(time:Long){if(spoken==null){spoken=time;publish()}}
    fun complete(){if(ready==null){ready=voiceNow();publish()}}
    fun publish(){
        val end=requested?:ready
        val from=recognized?:captured
        Delays.publish(id,VoiceSample(mode,wait,
            start?.let{a->recognized?.minus(a)},end?.let{(it-from).coerceAtLeast(0)},
            requested?.let{spoken?.minus(it)},spoken?.let{it-captured+wait},path))
    }
    companion object{private val ids=java.util.concurrent.atomic.AtomicLong()}
}

internal class VoiceOutput(private val c:Context,val timing:Timing,private val allowed:()->Boolean){
    private val generation=Speaker.generation
    var delivered=false
        private set
    fun active()=allowed() && generation==Speaker.generation && Modes.effective(c)!=Mode.QUIET && AiSettings(c).ttsEnabled
    fun accept(phrase:String){
        if(phrase.isBlank() || !active())return
        timing.requested()
        Speaker.phrase(c,phrase,!delivered,timing)
        delivered=true
    }
}
