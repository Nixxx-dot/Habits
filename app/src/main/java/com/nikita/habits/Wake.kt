package com.nikita.habits

import android.os.Handler
import android.os.Looper
import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.delay
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.File
import java.util.zip.ZipInputStream
import kotlinx.coroutines.*
import com.nikita.habits.jarvis.*

private fun modelDir(c:Context)=File(c.noBackupFilesDir,"ru022")
private suspend fun installModel(c:Context)=withContext(Dispatchers.IO){
    val tmp=File(c.cacheDir,"ru022.zip")
    val dest=modelDir(c)
    val part=File(c.noBackupFilesDir,"vosk-stage")
    try{
        val conn=java.net.URL("https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip").openConnection()
        conn.connectTimeout=20000
        conn.readTimeout=45000
        val digest=java.security.MessageDigest.getInstance("SHA-256")
        java.security.DigestInputStream(conn.getInputStream(),digest).use{input->
            tmp.outputStream().use{output->
                val buf=ByteArray(65536)
                var total=0
                while(true){
                    ensureActive()
                    val n=input.read(buf)
                    if(n<0)break
                    total+=n
                    require(total<=46_236_750)
                    output.write(buf,0,n)
                }
            }
        }
        require(digest.digest().joinToString(""){"%02x".format(it)}=="961d5ff98a17f4aa6de69864d0aa71fa5bac682301d2b5d17a3f24c5c99a46d4")
        part.deleteRecursively()
        ZipInputStream(tmp.inputStream().buffered()).use{z->
            while(true){
                ensureActive()
                val entry=z.nextEntry?:break
                if(entry.isDirectory)continue
                val out=File(part,entry.name.substringAfter('/'))
                require(out.canonicalPath.startsWith(part.canonicalPath+"/"))
                out.parentFile!!.mkdirs()
                out.outputStream().use{z.copyTo(it)}
            }
        }
        require(part.renameTo(dest))
    }finally{tmp.delete();part.deleteRecursively()}
}
@Composable fun WakeControls(){
    val c=LocalContext.current
    val scope=rememberCoroutineScope()
    var loading by remember{mutableStateOf(false)}
    var installed by remember{mutableStateOf(modelDir(c).isDirectory)}
    fun start(){
        runCatching{c.startForegroundService(Intent(c,WakeService::class.java))}.onFailure{WakeService.status="Система запретила запуск"}
    }
    val mic=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){if(it)start() else WakeService.status="Нет разрешения на микрофон"}
    Text("Фраза «Джарвис» · эксперимент",fontSize=22.sp)
    Text("Vosk слушает непрерывно на телефоне. Звук не сохраняется и не отправляется. Расход батареи не измерен. Скажи «Джарвис», после паузы — «громче», «пауза», «следующий трек», «заряд телефона» или «что дальше». Для ответа вслух включи озвучку. При блокировке доступны только музыка и заряд.",color=Dim)
    Text(WakeService.status,color=Look.ink)
    if(!installed)Button({
        loading=true
        scope.launch{
            runCatching{installModel(c.applicationContext)}.onSuccess{installed=true;WakeService.status="Модель готова"}
                .onFailure{WakeService.status="Загрузка прервана. Проверь сеть и свободное место."}
            loading=false
        }
    },enabled=!loading){Text(if(loading)"Загрузка… Оставь экран открытым" else "Загрузить Vosk RU · 46 МБ")}
    else if(WakeService.running) Button({c.stopService(Intent(c,WakeService::class.java))}){Text("Остановить микрофон")}
    else Button({
        if(c.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)start()
        else mic.launch(Manifest.permission.RECORD_AUDIO)
    }){Text("Включить фоновый микрофон")}
}
class WakeService:Service(){
    companion object{
        var running by mutableStateOf(false)
        var status by mutableStateOf("Отключено")
    }
    private val job=CoroutineScope(SupervisorJob()+Dispatchers.Main)
    override fun onBind(i:Intent?)=null
    override fun onStartCommand(i:Intent?,flags:Int,id:Int):Int{
        if(i?.action=="stop"){stopSelf();return START_NOT_STICKY}
        if(running)return START_NOT_STICKY
        val stop=PendingIntent.getService(this,83,Intent(this,WakeService::class.java).setAction("stop"),PendingIntent.FLAG_IMMUTABLE)
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("wake","Голосовая активация",NotificationManager.IMPORTANCE_LOW))
        val note=Notification.Builder(this,"wake").setSmallIcon(R.drawable.ic_mic).setContentTitle("Jarvis · микрофон включён")
            .setContentText("Локальное распознавание").setOngoing(true)
            .addAction(Notification.Action.Builder(R.drawable.ic_stop,"Остановить",stop).build()).build()
        try{startForeground(805,note)}catch(e:Exception){status="Недоступно";stopSelf();return START_NOT_STICKY}
        running=true
        status="Запуск…"
        job.launch{
            try{withContext(Dispatchers.IO){listen()}}
            catch(e:CancellationException){throw e}
            catch(e:Throwable){status="Ошибка микрофона или модели: "+e.javaClass.simpleName;stopSelf()}
        }
        return START_NOT_STICKY
    }
    @android.annotation.SuppressLint("MissingPermission")
    private suspend fun listen(){
        val grammar="""["джарвис","джервис","громче","тише","пауза","включи музыку","следующий трек","предыдущий трек","заряд телефона","что дальше","[unk]"]"""
        org.vosk.Model(modelDir(this).absolutePath).use{model->
            org.vosk.Recognizer(model,16000f,grammar).use{rec->
                val fmt=AudioFormat.ENCODING_PCM_16BIT
                val ch=AudioFormat.CHANNEL_IN_MONO
                val mic=AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,16000,ch,fmt,maxOf(16000,AudioRecord.getMinBufferSize(16000,ch,fmt)))
                try{
                    currentCoroutineContext().ensureActive()
                    mic.startRecording()
                    status="Ожидаю «Джарвис»"
                    val data=ShortArray(1600)
                    var until=0L
                    while(currentCoroutineContext().isActive){
                        val n=mic.read(data,0,data.size)
                        check(n>0)
                        if(Speaker.isSpeaking()){rec.reset();continue}
                        val now=android.os.SystemClock.elapsedRealtime()
                        if(until>0 && now>until){until=0;status="Ожидаю «Джарвис»"}
                        if(!rec.acceptWaveForm(data,n))continue
                        val raw=org.json.JSONObject(rec.result).optString("text").trim()
                        if(raw.isBlank()||raw.contains("[unk]"))continue
                        val phrase=raw.replaceFirst("джервис","джарвис")
                        if(phrase=="джарвис"){until=now+8000;status="Жду команду · 8 с";continue}
                        if(now>until && !phrase.startsWith("джарвис "))continue
                        until=0
                        withContext(Dispatchers.Main){
                            val c=this@WakeService
                            val answer=if(phrase.endsWith("что дальше")){
                                if(getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked)"Разблокируй телефон"
                                else{
                                    val m=LocalTime.now().toSecondOfDay()/60
                                    dayEntries(ItemRepository.get(c).all(),LocalDate.now()).firstOrNull{!it.done && (it.start?:0)>m}
                                        ?.let{"${it.timeLabel} ${it.item.title}"}?:"Больше нет дел со временем."
                                }
                            }else if(prefs(c).getBoolean("phone",true))JarvisPhoneActions(c).execute(JarvisCommands.parse(phrase)) else null
                            status=answer?:"Ожидаю «Джарвис»"
                            if(answer!=null && Modes.effective(c)!=Mode.QUIET)Speaker.speak(c,answer)
                        }
                    }
                }finally{runCatching{mic.stop()};mic.release()}
            }
        }
    }
    override fun onDestroy(){
        job.cancel()
        running=false
        if(!status.startsWith("Ошибка"))status="Отключено"
        super.onDestroy()
    }
}
