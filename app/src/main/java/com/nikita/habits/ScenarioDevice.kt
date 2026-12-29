package com.nikita.habits

import android.Manifest
import android.annotation.SuppressLint
import android.app.*
import android.app.usage.*
import android.content.*
import android.content.pm.PackageManager
import android.hardware.camera2.*
import android.location.*
import android.media.*
import android.net.Uri
import android.os.*
import android.provider.AlarmClock
import android.provider.Settings
import androidx.compose.runtime.*
import com.nikita.habits.jarvis.*
import org.json.JSONObject

internal object Phone{
    fun apps(c:Context):List<Pair<String,String>>{
        val pm=c.packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)
            .filter{it.activityInfo.exported && it.activityInfo.packageName!=c.packageName}
            .map{it.activityInfo.packageName to it.loadLabel(pm).toString()}.distinctBy{it.first}.sortedBy{it.second.lowercase()}
    }
    fun label(c:Context,pkg:String)=runCatching{c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(pkg,0)).toString()}.getOrDefault(pkg)
    fun aliases(c:Context,pkg:String)=device(c).getString("alias."+pkg,"").orEmpty()
    fun resolve(c:Context,text:String):String?{
        val n=norm(text)
        if(n.isBlank())return null
        val apps=apps(c)
        val alias=apps.filter{(pkg,_)->aliases(c,pkg).split(',').any{norm(it)==n}}
        if(alias.isNotEmpty())return alias.singleOrNull()?.first
        return apps.singleOrNull{(pkg,name)->norm(name)==n || pkg==text}?.first
    }
    fun open(c:Context,intent:Intent):Boolean=runCatching{
        if(c.locked())return false
        c.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }.getOrDefault(false)
    fun run(c:Context,s:Step):String{
        if(!prefs(c).getBoolean("phone",true))throw ActionError("команды телефона выключены")
        if(c.locked() && (s.act.screen || s.act.sensitive))throw ActionError("разблокируй телефон")
        val n=s.value.toIntOrNull()?:0
        val on=s.value=="on"
        val audio=c.getSystemService(AudioManager::class.java)
        val intent=when(s.act){
            Act.PLAY,Act.PAUSE,Act.NEXT,Act.BACK->{
                val cmd=when(s.act){
                    Act.PLAY->JarvisCommand.MUSIC_PLAY
                    Act.PAUSE->JarvisCommand.MUSIC_PAUSE
                    Act.NEXT->JarvisCommand.MUSIC_NEXT
                    else->JarvisCommand.MUSIC_PREVIOUS
                }
                return JarvisPhoneActions(c).execute(cmd)?:"Плеер недоступен"
            }
            Act.VOLUME->{
                if(audio.isVolumeFixed)throw ActionError("громкость фиксирована")
                val stream=AudioManager.STREAM_MUSIC
                audio.setStreamVolume(stream,(audio.getStreamMaxVolume(stream)*n+50)/100,0)
                return "Громкость · "+n+" %"
            }
            Act.LIGHT->{
                if(c.checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)
                    throw ActionError("открой «Действия» и разреши доступ к камере")
                val m=c.getSystemService(CameraManager::class.java)
                val id=m.cameraIdList.firstOrNull{
                    val info=m.getCameraCharacteristics(it)
                    info.get(CameraCharacteristics.FLASH_INFO_AVAILABLE)==true &&
                        info.get(CameraCharacteristics.LENS_FACING)==CameraCharacteristics.LENS_FACING_BACK
                }?:throw ActionError("вспышка недоступна")
                m.setTorchMode(id,on)
                return s.display()
            }
            Act.BRIGHT->{
                if(!Settings.System.canWrite(c))throw ActionError("нужен доступ к изменению настроек")
                if(!Settings.System.putInt(c.contentResolver,Settings.System.SCREEN_BRIGHTNESS_MODE,Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                    || !Settings.System.putInt(c.contentResolver,Settings.System.SCREEN_BRIGHTNESS,maxOf(5,n*255/100)))throw ActionError("отказ системы")
                return "Ручная яркость · "+n+" %"
            }
            Act.DND->{
                val m=c.getSystemService(NotificationManager::class.java)
                if(!m.isNotificationPolicyAccessGranted)throw ActionError("дай доступ к «Не беспокоить»")
                m.setInterruptionFilter(if(on)NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL)
                return s.display()
            }
            Act.WIFI->Intent(Settings.ACTION_WIFI_SETTINGS)
            Act.BT->Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            Act.OPEN->c.packageManager.getLaunchIntentForPackage(s.value)?:throw ActionError("приложение не найдено")
            Act.DIAL->Intent(Intent.ACTION_DIAL,Uri.fromParts("tel",s.value,null))
            Act.SMS->Intent(Intent.ACTION_SENDTO,Uri.fromParts("smsto",s.value,null)).putExtra("sms_body",s.note)
            Act.ALARM->Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR,hhmmToMin(s.value)/60)
                .putExtra(AlarmClock.EXTRA_MINUTES,hhmmToMin(s.value)%60).putExtra(AlarmClock.EXTRA_SKIP_UI,false)
            Act.TIMER->Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH,n*60).putExtra(AlarmClock.EXTRA_SKIP_UI,false)
            else->throw ActionError("нет обработчика")
        }
        if(!Speaker.appVisible || !open(c,intent))throw ActionError("не удалось открыть на этом телефоне")
        return "Запрос передан системе"
    }
}

internal object Places{
    fun names(c:Context)=device(c).all.keys.filter{it.startsWith("place.")}.map{it.removePrefix("place.")}.sorted()
    @SuppressLint("MissingPermission")
    fun fix(c:Context):Location?{
        if(c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED)return null
        val m=c.getSystemService(LocationManager::class.java)
        return runCatching{m.getProviders(true).mapNotNull{runCatching{m.getLastKnownLocation(it)}.getOrNull()}
            .filter{it.hasAccuracy() && it.accuracy<=1000 && SystemClock.elapsedRealtimeNanos()-it.elapsedRealtimeNanos in 0..300000000000L}
            .minByOrNull{it.accuracy}}.getOrNull()
    }
    fun save(c:Context,name:String,radius:Int):String{
        if(name.isBlank() || name.length>48)return "Укажи название до 48 знаков"
        val l=fix(c)?:return "Нет свежего положения. Открой карты и повтори."
        if(l.accuracy>radius)return "Точность ниже выбранного радиуса"
        device(c).edit().putString("place."+name,JSONObject().put("lat",l.latitude).put("lon",l.longitude).put("r",radius).toString()).apply()
        return "Место сохранено на телефоне"
    }
    fun matches(c:Context,name:String):Boolean{
        val l=fix(c)?:return false
        return runCatching{
            val p=JSONObject(device(c).getString("place."+name,"")!!)
            val d=FloatArray(1)
            Location.distanceBetween(l.latitude,l.longitude,p.getDouble("lat"),p.getDouble("lon"),d)
            d[0]<=p.getInt("r") && l.accuracy<=p.getInt("r")
        }.getOrDefault(false)
    }
}

/** Opt-in visible monitor. No microphone or accessibility access. The first snapshot is a baseline. */
class ScenarioMonitor:Service(){
    companion object{var running by mutableStateOf(false)}
    private var power:Boolean?=null
    private var pct:Int?=null
    private var headset=false
    private val handler=Handler(Looper.getMainLooper())
    private var cursor=0L
    private var foreground=""
    private val battery=object:BroadcastReceiver(){
        override fun onReceive(c:Context,i:Intent){
            val on=i.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)>0
            val n=i.getIntExtra(BatteryManager.EXTRA_LEVEL,-1)*100/i.getIntExtra(BatteryManager.EXTRA_SCALE,100).coerceAtLeast(1)
            val old=pct
            val prev=power
            power=on
            if(prev!=null && prev!=on)Engine.signal(c,if(on)Trigger.POWER else Trigger.BATTERY)
            if(n in 0..100){
                pct=n
                if(old!=null && n<old)Engine.signal(c,Trigger.LOW,n.toString(),old)
            }
        }
    }
    private fun devices(){
        val connected=Speaker.headphonesConnected(this)
        if(headset==connected)return
        headset=connected
        Engine.signal(this,if(connected)Trigger.HEADSET else Trigger.UNPLUG)
    }
    private val audio=object:AudioDeviceCallback(){
        override fun onAudioDevicesAdded(devices:Array<out AudioDeviceInfo>){this@ScenarioMonitor.devices()}
        override fun onAudioDevicesRemoved(devices:Array<out AudioDeviceInfo>){this@ScenarioMonitor.devices()}
    }
    private val poll=object:Runnable{
        override fun run(){
            val c=this@ScenarioMonitor
            if(!running)return
            val now=System.currentTimeMillis()
            val awake=getSystemService(PowerManager::class.java).isInteractive && !locked()
            if(awake && Rules.enabled(c).any{it.trigger==Trigger.OPEN} && ScreenTime.hasAccess(c)){
                runCatching{
                    val events=getSystemService(UsageStatsManager::class.java).queryEvents(maxOf(cursor,now-6500),now)
                    val e=UsageEvents.Event()
                    var last=foreground
                    while(events.hasNextEvent()){
                        events.getNextEvent(e)
                        @Suppress("DEPRECATION")
                        if(e.eventType==UsageEvents.Event.MOVE_TO_FOREGROUND)last=e.packageName.orEmpty()
                    }
                    if(last!=foreground){foreground=last;Engine.signal(c,Trigger.OPEN,last)}
                }
            }
            cursor=now
            handler.postDelayed(this,if(awake)3000L else 12000L)
        }
    }
    override fun onStartCommand(i:Intent?,flags:Int,id:Int):Int{
        if(i?.action=="stop"){stopSelf();return START_NOT_STICKY}
        if(running)return START_NOT_STICKY
        val channel="scene_monitor"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel,"Датчики сценариев",NotificationManager.IMPORTANCE_LOW))
        val stop=PendingIntent.getService(this,123,Intent(this,ScenarioMonitor::class.java).setAction("stop"),PendingIntent.FLAG_IMMUTABLE)
        val n=Notification.Builder(this,channel).setSmallIcon(R.drawable.ic_mic).setOngoing(true)
            .setContentTitle("4LIFE · Датчики сценариев").setContentText("Наушники, питание и выбранные приложения")
            .addAction(Notification.Action.Builder(null,"Остановить",stop).build()).build()
        try{
            startForeground(53108,n)
            headset=Speaker.headphonesConnected(this)
            getSystemService(AudioManager::class.java).registerAudioDeviceCallback(audio,handler)
            val f=IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            if(Build.VERSION.SDK_INT>=33)registerReceiver(battery,f,RECEIVER_NOT_EXPORTED) else registerReceiver(battery,f)
            running=true
            cursor=System.currentTimeMillis()
            handler.post(poll)
        }catch(e:Exception){Engine.log(this,"Датчики","Система не разрешила запуск");stopSelf()}
        return START_NOT_STICKY
    }
    override fun onDestroy(){
        running=false
        handler.removeCallbacksAndMessages(null)
        runCatching{unregisterReceiver(battery)}
        runCatching{getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(audio)}
        super.onDestroy()
    }
    override fun onBind(i:Intent?)=null
}

class AssistEntry:Activity(){
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        if(intent.action!=Intent.ACTION_ASSIST || locked() || !Modules.enabled(this,Screen.Smart)){finish();return}
        AlertDialog.Builder(this).setTitle("Jarvis").setMessage("Начать голосовой диалог в 4LIFE?")
            .setPositiveButton("Начать"){_,_->if(!locked())startActivity(VoiceRequest.intent(this));finish()}
            .setNegativeButton("Отмена"){_,_->finish()}.setOnCancelListener{finish()}.show()
    }
}
