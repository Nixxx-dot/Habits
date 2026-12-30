package com.nikita.habits

import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import java.io.File
import kotlinx.coroutines.*
import org.json.JSONObject

/** Android speech service. Never forwards another app's microphone data to a cloud endpoint. */
class JarvisRecognition:RecognitionService(){
    private var job:Job?=null
    private val worker=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    @Volatile private var stopRequested=false
    override fun onStartListening(request:Intent,listener:Callback){
        val dir=File(noBackupFilesDir,"ru022")
        if(locked() || !dir.isDirectory || !Modules.enabled(this,Screen.Smart)){
            listener.error(SpeechRecognizer.ERROR_CLIENT);return
        }
        if(job?.isActive==true){listener.error(SpeechRecognizer.ERROR_RECOGNIZER_BUSY);return}
        stopRequested=false
        job=worker.launch{
            val token=Any()
            try{
                if(!Microphone.claim(token)){listener.error(SpeechRecognizer.ERROR_RECOGNIZER_BUSY);return@launch}
                org.vosk.Model(dir.absolutePath).use{model->
                    org.vosk.Recognizer(model,16000f).use{recognizer->
                        ensureActive()
                        val text=Microphone.read(this@JarvisRecognition){mic->
                            listener.readyForSpeech(Bundle())
                            val frame=ShortArray(512)
                            val end=voiceNow()+12000
                            var final=""
                            while(isActive && !stopRequested && voiceNow()<end && !locked()){
                                val n=mic.read(frame,0,frame.size)
                                if(n<=0)break
                                if(recognizer.acceptWaveForm(frame,n)){
                                    final=JSONObject(recognizer.result).optString("text")
                                    if(final.isNotBlank())break
                                }
                            }
                            final.ifBlank{JSONObject(recognizer.finalResult).optString("text")}
                        }
                        ensureActive()
                        if(locked() || text.isBlank())listener.error(SpeechRecognizer.ERROR_NO_MATCH)
                        else listener.results(Bundle().apply{putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION,arrayListOf(text))})
                    }
                }
            }catch(e:CancellationException){throw e}
            catch(e:Exception){runCatching{listener.error(SpeechRecognizer.ERROR_AUDIO)}}
            finally{Microphone.release(token)}
        }
    }
    override fun onStopListening(listener:Callback){stopRequested=true}
    override fun onCancel(listener:Callback){job?.cancel()}
    override fun onDestroy(){worker.cancel();super.onDestroy()}
}
