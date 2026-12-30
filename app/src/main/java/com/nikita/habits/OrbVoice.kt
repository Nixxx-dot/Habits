package com.nikita.habits

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.*
import kotlinx.coroutines.*

/** A short-lived foreground microphone session. The accessibility service never records audio. */
class OrbVoice:Activity(){
    private val job=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var recorded=false
    private var running=false
    private var waitingPermission=false
    private lateinit var status:TextView
    private lateinit var pkg:String
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        pkg=intent.getStringExtra("source").orEmpty()
        if(pkg.isBlank() || !Lens.running || pkg !in Lens.allowed(this) || !phoneReady(this)){finish();return}
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window.setGravity(Gravity.BOTTOM)
        window.setBackgroundDrawableResource(android.R.color.transparent)
        val dp=resources.displayMetrics.density
        val box=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL
            val pad=(18*dp).toInt()
            setPadding(pad,pad,pad,pad)
            background=GradientDrawable().apply{setColor(0xff17191c.toInt());cornerRadius=24*dp}
        }
        status=TextView(this).apply{text="Jarvis  /  Подключаю микрофон";setTextColor(Look.value.color.toInt());textSize=18f}
        box.addView(status)
        box.addView(Button(this).apply{
            text="Отмена";isAllCaps=false;setTextColor(Color.WHITE);setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener{job.cancel();finish()}
        })
        setContentView(box)
        window.setLayout((resources.displayMetrics.widthPixels*.90).toInt(),-2)
    }
    override fun onResume(){
        super.onResume()
        if(isFinishing || running)return
        if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
            waitingPermission=true;running=true
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),91)
            return
        }
        record()
    }
    override fun onRequestPermissionsResult(code:Int,p:Array<out String>,results:IntArray){
        super.onRequestPermissionsResult(code,p,results)
        if(code==91){
            waitingPermission=false
            if(results.firstOrNull()==PackageManager.PERMISSION_GRANTED){running=false;if(hasWindowFocus())record()} else finish()
        }
    }
    private fun record(){
        if(running)return
        running=true
        val c=applicationContext
        val a=Conversation.get(c)
        if(!Models.voiceReady(c) || a.busy || a.liveOn){
            status.text=if(!Models.voiceReady(c))"Настрой распознавание в 4LIFE" else "Jarvis сейчас занят"
            return
        }
        Speaker.stop()
        job.launch{
            try{
                if(!Microphone.claim(this@OrbVoice)){status.text="Микрофон занят";return@launch}
                val clip=try{withContext(Dispatchers.IO){
                    NeuralGate.from(c).use{gate->
                        Microphone.read(c){mic->
                            val frame=ShortArray(512)
                            gate.route(mic.routedDevice)
                            withContext(Dispatchers.Main){status.text="Jarvis  /  Слушаю…"}
                            val deadline=voiceNow()+18000L
                            var pcm:ByteArray?=null
                            while(isActive && voiceNow()<deadline && pcm==null && Lens.running && !c.locked()){
                                val n=mic.read(frame,0,frame.size)
                                if(n<=0)break
                                pcm=gate.feed(frame,n)
                            }
                            pcm?.let{it to Timing("Шар",gate.lastWait)}
                        }
                    }
                }}finally{Microphone.release(this@OrbVoice)}
                if(clip==null || !Lens.running || c.locked()){status.text="Не расслышал";delay(700);finish();return@launch}
                status.text="Распознаю…"
                val timing=clip.second
                timing.startRecognition()
                val file=speechFile(c,clip.first)
                val heard=try{Whisper.transcribe(c,file,true).getOrThrow()}finally{file.delete()}
                timing.recognized()
                ensureActive()
                if(!usableTranscript(heard) || !Lens.running || !phoneReady(c)){finish();return@launch}
                recorded=true
                finish()
                Lens.service?.afterVoice(pkg,heard,timing)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){status.text=(e as? AiException)?.userMessage?:"Не удалось распознать речь. Проверь микрофон и ключ.";delay(2200);finish()}
        }
    }
    override fun onStop(){if(!recorded && !waitingPermission){job.cancel();finish()};super.onStop()}
    override fun onDestroy(){job.cancel();super.onDestroy()}
}
