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
import com.nikita.habits.jarvis.*
import android.service.notification.NotificationListenerService
import android.app.KeyguardManager
import java.time.LocalDateTime

class LocalAlerts:NotificationListenerService(){
    companion object{
        var service:LocalAlerts? by mutableStateOf(null)
        fun summary(c:Context):String{
            if(c.getSystemService(KeyguardManager::class.java).isDeviceLocked)return "Разблокируй телефон."
            val s=service?:return "Дай доступ к уведомлениям в разделе Jarvis."
            return runCatching{
                val list=s.activeNotifications.filter{!it.isOngoing && it.packageName!=c.packageName && it.notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY == 0}
                    .groupingBy{it.packageName}.eachCount()
                list.entries.sortedByDescending{it.value}.take(8).joinToString(", "){(pkg,n)->
                    val label=runCatching{c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(pkg,0)).toString()}.getOrDefault(pkg)
                    "$label — $n"
                }.ifBlank{"Нет отдельных уведомлений."}
            }.getOrDefault("Уведомления временно недоступны.")
        }
    }
    override fun onListenerConnected(){service=this}
    override fun onListenerDisconnected(){service=null}
    override fun onDestroy(){if(service===this)service=null;super.onDestroy()}
}

fun memory(c:Context)=prefs(c).getString("memory","").orEmpty().take(1200)
private val sections=mapOf("memory" to "Предпочтения","projects" to "Проекты","goals" to "Цели","routine" to "Режим дня")
fun contextNotes(c:Context)=sections.mapNotNull{(k,title)->
    prefs(c).getString(k,"").orEmpty().take(1200).takeIf{it.isNotBlank()}?.let{"$title · $it"}
}.joinToString("\n")
fun advice(all:List<Item>):String{
    val a=analytics(all,7)
    if(a.scheduledTotal==0 && a.tasksOverdue==0)return "Здесь можно распределить задачи, настроить память и голосовые команды."
    val slow=a.habitRates.filter{it.scheduled>=2}.minByOrNull{it.done.toFloat()/it.scheduled}
    return "За неделю выполнено ${a.doneTotal} из ${a.scheduledTotal}. "+when{
        a.tasksOverdue>0->"Просрочено задач: ${a.tasksOverdue}. Начни с самой приоритетной или перестрой день."
        slow!=null && slow.done<slow.scheduled->"«${slow.item.title}» — ${slow.done} из ${slow.scheduled}. Попробуй выделить для этой привычки первое свободное окно."
        else->"Оставь небольшой перерыв между делами."
    }
}
data class LocalReply(val text:String,val count:Int=0)
fun localCommand(c:Context,repo:ItemRepository,text:String):LocalReply? {
    val t=JarvisCommands.normalize(text)
    val p=prefs(c)
    val cmd=JarvisCommands.parse(t)
    fun reply(s:String)=LocalReply(s)
    if(cmd==JarvisCommand.STOP_SPEAKING){Speaker.stop();return reply("Озвучка остановлена.")}
    if(cmd!=JarvisCommand.UNKNOWN){
        if(!p.getBoolean("phone",true))return reply("Команды телефона выключены.")
        JarvisPhoneActions(c).execute(cmd)?.let{return reply(it)}
    }
    if(t in setOf("сколько времени","который час"))return reply(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")))
    if(t in setOf("что сейчас","что дальше","что у меня дальше","что у меня сейчас")){
        val now=LocalTime.now().toSecondOfDay()/60
        val day=dayEntries(repo.all(),LocalDate.now()).filter{!it.done}
        val current=t.endsWith("сейчас")
        val item=if(current)day.lastOrNull{it.activeAt(now)} else day.firstOrNull{(it.start?:0)>now}
        return reply(item?.let{it.timeLabel+" "+it.item.title}?:if(current)"Сейчас свободное время." else "Больше нет дел со временем.")
    }
    if(t in listOf("мои уведомления","какие уведомления","уведомления"))return reply(LocalAlerts.summary(c))
    if(t=="моя память" || t=="что ты помнишь")return reply(contextNotes(c).ifEmpty{"Память пуста."})
    if(t=="итоги дня"){
        val checks=dayEntries(repo.all(),LocalDate.now()).filter{!it.continued && it.item.needsCheck}
        return reply(if(checks.isEmpty())"Сегодня не было дел с отметкой." else "За сегодня выполнено ${checks.count{it.done}} из ${checks.size}.")
    }
    if(t in setOf("сводка дня","план на сегодня","план на завтра")){
        val tomorrow=t.endsWith("завтра")
        val date=LocalDate.now().plusDays(if(tomorrow)1L else 0L)
        val day=dayEntries(repo.all(),date).filter{!it.done}
        return reply(day.take(6).joinToString(". "){it.timeLabel+" "+it.item.title}.ifBlank{if(tomorrow)"На завтра дел нет." else "На сегодня дел нет."})
    }
    if(t=="мои предпочтения")return reply(memory(c).ifEmpty{"Память пуста."})
    if(t=="очисти память"){val e=p.edit();sections.keys.forEach{e.remove(it)};e.apply();return reply("Память очищена.")}
    if(t.startsWith("запомни ")){
        val note=text.substringAfter("запомни",text.substringAfter("Запомни","")).trim(' ',':',',','.')
        if(note.isBlank())return reply("Скажи «запомни» и предпочтение.")
        val k=when(t.substringAfter("запомни ").substringBefore(" ")){
            "проект"->"projects"
            "цель"->"goals"
            "режим"->"routine"
            else->"memory"
        }
        val m=(p.getString(k,"").orEmpty()+"\n"+note).trim()
        if(m.length>1200)return reply("Память заполнена. Отредактируй её в разделе Jarvis.")
        p.edit().putString(k,m).apply()
        return reply("Сохранено · "+sections[k])
    }
    if(t=="отмени оформление"){
        val old=p.getString("previousSkin",null)?:return reply("Нет предыдущей темы.")
        runCatching{Look.apply(c,Look.parse(old))}.getOrElse{return reply("Тема недоступна.")}
        return reply("Вернул прежнее оформление.")
    }
    if((t.contains("тему ") || t.startsWith("тема ") || t.contains("скруглен")||t.contains("акцент")||t.contains("интерфейс")) && !t.contains("задач") && !t.contains("событи")){
        val names=listOf("моно","мят","тепл","красн","стекл","дзен","кибер")
        val i=Look.presets.indices.firstOrNull{t.contains(names[it])||t.contains(Look.presets[it].name.lowercase())}
        var v=Look.value
        if(i!=null)v=if("акцент" in t)v.copy(color=Look.presets[i].color) else Look.presets[i]
        if("бордов" in t)v=v.copy(color=0xffff94aa)
        if("темнее" in t)v=v.copy(base=0xff000000,opacity=60)
        if("скруглен" in t)v=v.copy(radius=if("убер" in t || "без " in t || "убир" in t)0 else 16)
        if(v!=Look.value){Look.apply(c,v);return reply("Оформление изменено. Для отмены скажи «отмени оформление».")}
    }
    if(t in listOf("моя продуктивность","анализ недели","итоги недели"))return reply(advice(repo.all()))
    val recover=t.startsWith("перестрой день") || t.startsWith("я проспал") || t=="восстанови день"
    if(recover || t in listOf("распланируй день","распланируй завтра","распланируй сегодня","распланируй завтрашний день","распланируй мне завтрашний день")){
        val now=LocalDateTime.now()
        val today=now.toLocalDate()
        val date=if("завтра" in t)today.plusDays(1) else today
        val changes=suggestPlan(repo.all(),date,today,now.hour*60+now.minute,recover,
            p.getInt("begin",9)*60,p.getInt("finish",21)*60,p.getInt("break",10))
        if(changes.isEmpty())return reply("Нет подходящих задач или свободных окон. Расписание сохранено.")
        repo.batch{changes.forEach{repo.update(it,"ai","reschedule")}}
        changes.forEach{Reminders.schedule(c,it)}
        return LocalReply("План на $date\n"+changes.joinToString("\n"){"${it.time}  ${it.title}"},changes.size)
    }
    return null
}
@Composable fun SmartPage(pad:PaddingValues,all:List<Item>,send:(String)->Unit){
    val c=LocalContext.current
    val p=prefs(c)

    var phone by remember{mutableStateOf(p.getBoolean("phone",true))}
    var share by remember{mutableStateOf(p.getBoolean("shareMemoryV2",false))}
    var summary by remember{mutableStateOf("")}
    Column(Modifier.padding(pad).padding(horizontal=18.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
        Text("Jarvis",fontSize=34.sp)
        Text(remember(all){advice(all)},Modifier.tile().padding(14.dp))
        
        Fold("Планирование"){
        Text("Расставляет задачи без времени на выбранную дату и из «Входящих» по приоритету. По умолчанию 30 минут. Перестройка включает пропущенные задачи. Встречи остаются на месте.",color=Dim)
        @Composable fun limit(k:String,label:String,default:Int,min:Int,max:Int){
            var x by remember{mutableIntStateOf(p.getInt(k,default))}
            Text("$label  $x")
            ArtSlider(x.toFloat(),{x=it.roundToInt();p.edit().putInt(k,x).apply()},valueRange=min.toFloat()..max.toFloat())
        }
        limit("begin","С какого часа",9,0,14)
        limit("finish","До какого часа",21,15,24)
        limit("break","Перерыв между задачами, мин",10,0,60)
        listOf("Распланируй день","Распланируй завтра","Перестрой день").forEach{t->PermRow(t){send(t)}}
        }
        
        ConversationSettings(c)
        Fold("Память"){
        Text("«Запомни цель — выучить английский», «запомни проект — ремонт», «что ты помнишь».",color=Dim)
        sections.forEach{(k,title)->
            Fold(title){
                var value by remember(k){mutableStateOf(p.getString(k,"").orEmpty())}
                OutlinedTextField(value,{value=it.take(1200)},modifier=Modifier.fillMaxWidth())
                Row{
                    Button({p.edit().putString(k,value).apply();Toast.makeText(c,"Сохранено",0).show()}){Text("Сохранить")}
                    TextButton({value="";p.edit().remove(k).apply()}){Text("Очистить")}
                }
            }
        }
        SwitchRow("Учитывать в ИИ","Передавать все разделы памяти провайдеру при запросах. Они также входят в резервную копию.",share){share=it;p.edit().putBoolean("shareMemoryV2",it).apply()}
        }
        
        Fold("Команды телефона"){
        SwitchRow("Телефон","«Громче», «пауза», «открой камеру», «открой Wi-Fi», «заряд телефона»",phone){phone=it;p.edit().putBoolean("phone",it).apply()}
        Text("«Запомни, я люблю читать вечером», «включи тему Mint», «убери скругления», «отмени оформление».",color=Dim)
        }
        
        Fold("Сводка уведомлений"){
        Text("После выдачи доступа Android служба сможет видеть уведомления. Сводка использует только названия приложений и количество, без хранения и отправки в ИИ.",color=Dim)
        PermRow("Доступ к уведомлениям"){c.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))}
        Button({summary=LocalAlerts.summary(c)}){Text("Мои уведомления")}
        Text(summary)
        }
        MicrophoneSettings()
        Fold("Голосовая активация"){
        WakeControls()
        }
        Spacer(Modifier.height(80.dp))
    }
}
