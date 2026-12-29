package com.nikita.habits

import ai.onnxruntime.*
import android.content.Context
import android.media.AudioDeviceInfo
import java.io.ByteArrayOutputStream
import java.nio.FloatBuffer
import java.nio.LongBuffer

/** Silero VAD 16 kHz, MIT. Only the small recurrent state belongs to this stream. */
internal class Silero(bytes: ByteArray) : AutoCloseable {
    private val env=OrtEnvironment.getEnvironment()
    private val session=OrtSession.SessionOptions().use {
        it.setInterOpNumThreads(1)
        it.setIntraOpNumThreads(1)
        env.createSession(bytes,it)
    }
    private val signal=FloatArray(576)
    private val state=FloatArray(256)
    fun clear(){signal.fill(0f);state.fill(0f)}
    fun score(samples:ShortArray):Float{
        for(i in 0..511) signal[64+i]=samples[i]/32768f
        val score=OnnxTensor.createTensor(env,FloatBuffer.wrap(signal),longArrayOf(1,576)).use { x->
            OnnxTensor.createTensor(env,FloatBuffer.wrap(state),longArrayOf(2,1,128)).use { h->
                OnnxTensor.createTensor(env,LongBuffer.wrap(longArrayOf(16000)),longArrayOf()).use { sr->
                    session.run(mapOf("input" to x,"state" to h,"sr" to sr)).use { result->
                        (result[1] as OnnxTensor).floatBuffer.get(state)
                        (result[0] as OnnxTensor).floatBuffer.get(0)
                    }
                }
            }
        }
        signal.copyInto(signal,0,512,576)
        return score
    }
    override fun close()=session.close()
}

/** One 32 ms inference per frame. An RMS peak alone can never start a recording. */
internal class NeuralGate(
    private val model:Silero,private val pause:Int,private val adaptive:Boolean,
    private val phone:String,private val headset:String
):AutoCloseable {
    private val frame=ShortArray(512)
    private var used=0
    private val pre=ArrayDeque<ShortArray>()
    private val pcm=ByteArrayOutputStream()
    private var floor=45.0
    private var route=-1
    private var quiet=0
    private var onset=0
    private var strong=0
    private var speech=0
    private var hesitation=0
    private var elapsed=0
    var barge=false
    var lastWait=0
        private set
    var capturing=false
        private set
    var status="Тишина"
        private set
    fun route(d:AudioDeviceInfo?){
        val id=d?.id?:0
        if(route!=id){
            reset()
            floor=45.0
            route=id
        }
        profile=if(d==null || d.type==AudioDeviceInfo.TYPE_BUILTIN_MIC)phone else headset
    }
    private var profile=phone
    fun reset(){
        pre.clear()
        pcm.reset()
        used=0;quiet=0;onset=0;strong=0;speech=0;hesitation=0;elapsed=0
        capturing=false
        model.clear()
        status="Тишина"
    }
    fun feed(s:ShortArray,n:Int):ByteArray?{
        var i=0
        var result:ByteArray?=null
        while(i<n){
            val count=minOf(512-used,n-i)
            s.copyInto(frame,used,i,i+count)
            used+=count
            i+=count
            if(used==512){used=0;result=process(model.score(frame),level(frame,512))}
        }
        return result
    }
    private val bytes=ByteArray(1024)
    private fun append(f:ShortArray){
        for(i in f.indices){bytes[i*2]=f[i].toByte();bytes[i*2+1]=(f[i].toInt() shr 8).toByte()}
        pcm.write(bytes)
    }
    private fun process(p:Float,rms:Double):ByteArray?{
        val high=profile=="high"
        val strict=profile=="low"
        val cutoff=when{barge -> .82f; strict -> .76f;high -> .43f;else -> .60f}
        val minLevel=when{high -> 14.0;strict -> 70.0;else -> 32.0}
        if(!capturing){
            if(p<.19)floor+=.04*(rms.coerceAtMost(2200.0)-floor)
            pre.addLast(frame.copyOf())
            if(pre.size>12)pre.removeFirst()
            val audible=rms>maxOf(minLevel,minOf(if(high)100.0 else 340.0,floor*(if(strict)1.42 else 1.05)))
            onset=if(p>=cutoff && audible)onset+1 else 0
            strong=when{onset==0->0;p>=.93f->strong+1;else->strong}
            status=when{onset>0 -> "Возможно, речь";rms>maxOf(88.0,floor*1.6) -> "Фоновый шум";else -> "Тишина"}
            // A quick «да» can leave only three high-probability frames.
            // Never shorten the barge-in threshold during the assistant's reply.
            if(onset>=when{barge -> 6;high -> 2;strict && strong<2 -> 4;else -> 3}){
                pre.forEach(::append)
                pre.clear()
                speech=onset
                capturing=true
                status="Речь"
            }
            return null
        }
        append(frame)
        elapsed++
        if(p>cutoff*.56 && rms>minLevel*.55){
            if(quiet>=4)hesitation=maxOf(quiet,hesitation)
            quiet=0
            if(p>=.93f)strong++
            speech++
        }else quiet++
        val extra=if(adaptive && hesitation>0)minOf(224,hesitation*16+32) else 0
        if(quiet*32<minOf(2200,pause+extra) && elapsed<926)return null
        lastWait=quiet*32
        val result=if(speech>=4 || speech==3 && (high || strong>=2))pcm.toByteArray().let{
            it.copyOf((it.size-maxOf(0,quiet-5)*1024).coerceAtLeast(0))
        }else null
        reset()
        return result
    }
    override fun close(){model.close()}
    companion object{
        fun from(c:Context):NeuralGate{
            val p=prefs(c)
            val phone=p.getString("sensitivity","normal")?:"normal"
            val headset=p.getString("headsetSensitivity",phone)?:phone
            val model=try {Silero(c.assets.open("silero.onnx").use{it.readBytes()})}
                catch(e:LinkageError){throw IllegalStateException("Silero",e)}
            return NeuralGate(model,c.pauseMs(),c.option("voiceAdaptive"),phone,headset)
        }
    }
}
