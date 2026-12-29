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
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

object FocusLog {
    fun current(c:Context):JSONObject? = runCatching{ JSONObject(c.getSharedPreferences("runtime",0).getString("focus","")!!) }.getOrNull()
    var revision by mutableIntStateOf(0)
    fun start(c:Context,x:Item?,owner:String="",until:Long=0L){
        if(current(c)!=null)return
        val length=if(owner.isEmpty())prefs(c).getString("focusMin","0")?.toIntOrNull()?.coerceIn(0,240)?:0 else 0
        val deadline=if(length>0)System.currentTimeMillis()+length*60000L else until
        val session=JSONObject().put("title",x?.title?:"Свободный фокус")
            .put("category",x?.category?.takeIf{it.isNotBlank()}?:"Без категории")
            .put("start",System.currentTimeMillis()).put("owner",owner).put("until",deadline)
        c.getSharedPreferences("runtime",0).edit().putString("focus",session.toString()).apply()
        revision++
        if(deadline>0)Engine.schedule(c)
        Engine.signal(c,Trigger.FOCUS)
    }
    fun entries(c:Context)=runCatching{JSONArray(prefs(c).getString("sessions","[]")!!)}.getOrDefault(JSONArray())
    fun stop(c:Context,save:Boolean){
        val x=current(c)?:return
        if(save){
            val a=entries(c)
            val end=x.optLong("until").takeIf{it>0}?:Long.MAX_VALUE
            a.put(x.put("end",minOf(end,System.currentTimeMillis())))
            while(a.length()>1000)a.remove(0)
            prefs(c).edit().putString("sessions",a.toString()).apply()
        }
        c.getSharedPreferences("runtime",0).edit().remove("focus").apply()
        revision++
        Engine.afterFocus(c,x)
    }
    fun totals(c:Context,days:Int):Map<String,Long>{
        val zone=ZoneId.systemDefault()
        val from=LocalDate.now().minusDays(days-1L).atStartOfDay(zone).toInstant().toEpochMilli()
        val a=entries(c)
        val out=mutableMapOf<String,Long>()
        for(i in 0 until a.length()){
            val o=a.optJSONObject(i)?:continue
            val key=o.optString("category")
            val diff=minOf(System.currentTimeMillis(),o.optLong("end"))-maxOf(from,o.optLong("start"))
            if(diff>0)out[key]=(out[key]?:0L)+diff
        }
        return out
    }
}
@Composable fun FocusPage(all:List<Item>,pad:PaddingValues){
    val c=LocalContext.current
    var tick by remember{mutableLongStateOf(System.currentTimeMillis())}
    var run by remember(FocusLog.revision){mutableStateOf(FocusLog.current(c))}
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(run,lifecycle){
        if(run!=null) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED){
            while(true){tick=System.currentTimeMillis();delay(1000)}
        }
    }
    val now=plannerClock()
    val choices=dayEntries(all,now.toLocalDate()).filter{!it.done}
    var selected by rememberSaveable{mutableStateOf(choices.lastOrNull{it.activeAt(now.toLocalTime().toSecondOfDay()/60)}?.key)}
    val x=choices.find{it.key==selected}?.item
    var picker by remember{mutableStateOf(false)}
    var message by rememberSaveable{mutableStateOf("")}
    var discard by remember{mutableStateOf(false)}
    val guard=Modules.enabled(c,Screen.Block) && c.getSharedPreferences("runtime",0).getBoolean("guard",false)
    Column(Modifier.padding(pad).padding(horizontal=20.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(14.dp)){
        Text("Фокус",fontSize=28.sp)
        val active=run
        if(active==null){
            var duration by remember(Controls.revision){mutableIntStateOf(prefs(c).getString("focusMin","0")?.toIntOrNull()?.coerceIn(0,240)?:0)}
            Text("Выбери одно дело. Таймер запишет фактическое время в аналитику.",color=Dim)
            Fold(if(duration==0)"Таймер без ограничения" else "Завершить через "+duration+" мин"){
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    for(n in listOf(0,25,45,60))FilterChip(duration==n,{duration=n;prefs(c).edit().putString("focusMin",n.toString()).apply()},
                        {Text(if(n==0)"Без лимита" else n.toString()+" мин")})
                }
                ArtSlider(duration.toFloat(),{duration=it.roundToInt();prefs(c).edit().putString("focusMin",duration.toString()).apply()},0f..240f)
            }
            Column(Modifier.fillMaxWidth().tile().clickable{picker=true}.padding(16.dp)){
                Text("Чем займёшься?",color=Dim,fontSize=13.sp)
                Text((x?.title?:"Без привязки к делу")+"  ▾",fontSize=21.sp)
                x?.category?.takeIf{it.isNotBlank()}?.let{Text(it,color=Dim)}
            }
            Button({FocusLog.start(c,x);run=FocusLog.current(c);tick=System.currentTimeMillis();message=""},Modifier.fillMaxWidth()){Text(if(duration==0)"Начать фокус" else "Начать на "+duration+" мин")}
            if(message.isNotEmpty())Text(message,color=Look.ink)
            if(picker)AlertDialog(onDismissRequest={picker=false},title={Text("Выбери дело")},text={
                Column(Modifier.verticalScroll(rememberScrollState())){
                    PermRow("Без привязки к делу"){selected=null;picker=false}
                    choices.forEach{e->PermRow(e.timeLabel+"  "+e.item.title){selected=e.key;picker=false}}
                }
            },confirmButton={TextButton({picker=false}){Text("Закрыть")}})
        }else{
            val sec=((tick-active.optLong("start"))/1000).coerceAtLeast(0)
            Column(Modifier.fillMaxWidth().tile().padding(16.dp)){
                Text("●  Идёт отсчёт",color=Look.ink)
                if(active.optLong("until")>0)Text("Автозавершение в "+Instant.ofEpochMilli(active.getLong("until")).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm")),color=Dim)
                Text(active.optString("title"),fontSize=22.sp)
                Text(String.format("%02d:%02d:%02d",sec/3600,sec/60%60,sec%60),fontFamily=Mono,fontSize=34.sp)
            }
            Text(if(active.optLong("until")>0)"Можно свернуть приложение. Таймер сохранится автоматически." else "Можно свернуть приложение и остановить таймер позже.",color=Dim)
            Button({FocusLog.stop(c,true);run=null;message="Записано: "+(if(sec<60)"меньше минуты" else hm(sec/60))+". Отметить дело выполненным можно на главной."},Modifier.fillMaxWidth()){Text("Остановить и сохранить")}
            TextButton({discard=true}){Text("Не сохранять сеанс")}
            if(discard)AlertDialog(onDismissRequest={discard=false},title={Text("Удалить текущий замер?")},confirmButton={TextButton({FocusLog.stop(c,false);run=null;discard=false}){Text("Удалить")}},dismissButton={TextButton({discard=false}){Text("Продолжить")}})
        }
        Text(if(guard)"Ограничения включены. Для блокировки нужна служба 4LIFE в специальных возможностях." else "Блокировка приложений выключена.",color=Dim,fontSize=13.sp)
        Fold("Итоги за сегодня"){TimeReport(all,1)}
        Fold("Последние сеансы"){
            val log=FocusLog.entries(c)
            if(log.length()==0)Text("Здесь появятся сохранённые замеры.")
            repeat(minOf(20,log.length())){i->
                log.optJSONObject(log.length()-1-i)?.let{o->
                    val whenText=Instant.ofEpochMilli(o.optLong("start")).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM HH:mm"))
                    val min=(o.optLong("end")-o.optLong("start"))/60000
                    Text(whenText+"  "+o.optString("title")+" · "+if(min<1)"< 1 мин" else hm(min),Modifier.padding(vertical=6.dp))
                }
            }
        }
        Spacer(Modifier.height(36.dp))
    }
}
@Composable fun TimeReport(all:List<Item>,days:Int){
    val c=LocalContext.current
    val date=LocalDate.now()
    val plan=remember(all,days,date){
        val result=mutableMapOf<String,Long>()
        repeat(days){n->
            for(e in dayEntries(all,date.minusDays(n.toLong()),date)){
                val x=e.item
                if(x.durationMin==null || e.start==null)continue
                val cat=x.category.ifBlank{"Без категории"}
                result[cat]=(result[cat]?:0L)+e.end!!-e.start
            }
        }
        result
    }
    val actual=FocusLog.totals(c,days)
    Column(Modifier.padding(vertical=12.dp).fillMaxWidth().tile().padding(14.dp)){
        Text("План и факт · ${days} дн",fontSize=19.sp)
        Text("План по записям · факт по завершённым таймерам",color=Dim,fontSize=12.sp)
        for(cat in plan.keys+actual.keys){
            val a=plan[cat]?:0L
            val b=(actual[cat]?:0L)/60000
            Text(cat,Modifier.padding(top=10.dp))
            val fact=if(b==0L && actual.containsKey(cat))"< 1 мин" else hm(b)
            Text(hm(a)+"  /  "+fact,fontFamily=Mono,color=Look.ink)
            LinearProgressIndicator(progress={ (b.toFloat()/maxOf(1L,a,b)) },modifier=Modifier.fillMaxWidth())
        }
    }
}
class FocusGuard:AccessibilityService(){
    override fun onAccessibilityEvent(e:AccessibilityEvent?){
        val pkg=e?.packageName?.toString()?:return
        if(pkg==packageName || pkg=="com.android.settings" || pkg=="com.android.systemui")return
        val settings=getSharedPreferences("runtime",0)
        if(!Modules.enabled(this,Screen.Block)||!Modules.enabled(this,Screen.Focus))return
        if(!settings.getBoolean("guard",false)||pkg !in settings.getStringSet("apps",emptySet())!!)return
        if(FocusLog.current(this)!=null && !getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked)
            performGlobalAction(GLOBAL_ACTION_HOME)
    }
    override fun onInterrupt(){}
}
@Composable fun BlockPage(pad:PaddingValues){
    val c=LocalContext.current
    val p=c.getSharedPreferences("runtime",0)
    var enabled by remember{mutableStateOf(p.getBoolean("guard",false))}
    var selected by remember{mutableStateOf(p.getStringSet("apps",emptySet())!!.toSet())}
    val apps=remember{
        val pm=c.packageManager
        val skip=pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),0).map{it.activityInfo.packageName}+
            listOf(c.packageName,"com.android.settings","com.android.systemui",c.getSystemService(android.telecom.TelecomManager::class.java)?.defaultDialerPackage)
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)
            .filter{it.activityInfo.packageName !in skip && (it.activityInfo.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM)==0}
            .map{it.activityInfo.packageName to it.loadLabel(pm).toString()}.distinctBy{it.first}.sortedBy{it.second}
    }
    LazyColumn(Modifier.padding(pad).padding(horizontal=18.dp)){
        item{
            Text("Блокировка",fontSize=30.sp)
            Text("Во время фокуса служба специальных возможностей возвращает домой при открытии выбранных приложений. Проверяется имя пакета, содержимое экрана не читается. Можно отключить в любой момент.",color=Dim)
            SwitchRow("Ограничивать","Только при запущенном таймере",enabled){enabled=it;p.edit().putBoolean("guard",it).apply()}
            PermRow("Спецвозможности → 4LIFE"){c.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))}
        }
        items(apps){(pkg,name)->SwitchRow(name,pkg,pkg in selected){
            selected=if(it)selected+pkg else selected-pkg
            p.edit().putStringSet("apps",selected).apply()
        }}
    }
}
