package com.nikita.habits

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.widget.Toast
import org.json.JSONObject
import kotlinx.coroutines.*
import android.content.Intent
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalTime
import kotlin.math.roundToInt

private val names=listOf("Утро","Работа","Вечер")
internal val blocks=linkedMapOf(
    "current" to "Главная карточка","summary" to "Сводка дня","list" to "Список дел",
    "stats" to "Экран и серия","tip" to "Совет Jarvis","progress" to "Выполнено",
    "free" to "Свободное время","inbox" to "Входящие"
)
internal val defaults=listOf("current,summary,list,stats","current,free,list","summary,current,progress,list,tip")
internal fun activeLayout(hour:Int)=when(hour){in 5..10->0;in 11..17->1;else->2}
internal fun layoutIndex(c:Context,hour:Int)=prefs(c).getString("profile","0")?.toIntOrNull()?.takeIf{it in 0..2}?:activeLayout(hour)

internal object Modules {
    private val extras=listOf(Screen.Inbox,Screen.Focus,Screen.Smart,Screen.Scenarios,Screen.Analytics,Screen.ScreenTime,Screen.Block,Screen.Archive,Screen.History)
    private var revision by mutableIntStateOf(0)
    fun changed(){revision++}
    fun enabled(c:Context,s:Screen):Boolean{
        revision
        return s !in extras || prefs(c).getString("module."+s.name,"on")!="off"
    }
    @Composable fun Controls(c:Context){
        Fold("Модули"){
            Text("Выбери разделы меню. При отключении Jarvis остановится голосовая активация. Записи и настройки сохранятся.",color=Dim)
            for(s in extras){
                val blocked=s==Screen.Focus && FocusLog.current(c)!=null
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text(if(blocked)"Фокус · заверши сеанс" else s.label,Modifier.weight(1f))
                    Switch(enabled(c,s),{on->
                        if(!on && s==Screen.Smart){
                            Conversation.get(c).stopLive()
                            c.stopService(Intent(c,WakeService::class.java))
                        }
                        prefs(c).edit().putString("module."+s.name,if(on)"on" else "off").apply()
                        if(s==Screen.Scenarios)Engine.reset(c,null)
                        revision++
                    },enabled=!blocked)
                }
            }
        }
    }
}

private fun layoutOrder(c:Context,index:Int)=prefs(c).getString("layout.$index",defaults[index])
    .orEmpty().split(',').filter{it in blocks}.distinct().ifEmpty{listOf("list")}

internal fun homeLayout(c:Context,hour:Int):List<String> = layoutOrder(c,layoutIndex(c,hour)).filter{
    when(it){
        "tip" -> Modules.enabled(c,Screen.Smart)
        "stats" -> Modules.enabled(c,Screen.ScreenTime)
        "inbox" -> Modules.enabled(c,Screen.Inbox)
        "summary" -> Look.value.small
        else -> true
    }
}.ifEmpty{listOf("list")}

internal fun blockSize(c:Context,index:Int,id:String)=prefs(c).getString("size.$index.$id","1")?.toIntOrNull()?.coerceIn(0,2)?:1
internal val LocalBlockSize=compositionLocalOf{1}
@Composable fun LayoutEditor(c:Context){
    Fold("Главный экран"){
        val p=prefs(c)
        var imported by remember{mutableIntStateOf(0)}
        var profile by remember(imported){mutableStateOf(p.getString("profile","0"))}
        var index by remember(imported){mutableIntStateOf(layoutIndex(c,LocalTime.now().hour))}
        val auto=profile=="auto"
        SwitchRow("Менять по времени","Утро с 05:00 · Работа с 11:00 · Вечер с 18:00",auto){
            profile=if(it)"auto" else index.toString()
            p.edit().putString("profile",profile).apply()
        }
        Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
            names.forEachIndexed{i,title->
                Chip(title,index==i,13.sp){
                    index=i
                    if(!auto){profile=i.toString();p.edit().putString("profile",profile).apply()}
                }
            }
        }
        val storage="layout.$index"
        var order by remember(index,imported){mutableStateOf(layoutOrder(c,index))}
        fun save(v:List<String>){order=v;p.edit().putString(storage,v.joinToString(",")).apply()}
        Text("Перетащи за ≡ или нажми ↑. Буква S, M или L меняет размер блока.",Modifier.padding(vertical=10.dp),color=Dim,fontSize=13.sp)
        if(!Look.value.small)Text("В этой теме «Сводка дня» скрыта. Включи малые блоки в оформлении.",color=Dim)
        var reset by remember{mutableIntStateOf(0)}
        for(id in order+(blocks.keys-order.toSet()))key(index,id,reset,imported){
            var size by remember{mutableIntStateOf(blockSize(c,index,id))}
            var height by remember{mutableIntStateOf(1)}
            var drag by remember{mutableFloatStateOf(0f)}
            val pos=order.indexOf(id)
            fun move(by:Int){
                val from=order.indexOf(id)
                if(from>=0 && from+by in order.indices)save(order.toMutableList().apply{removeAt(from);add(from+by,id)})
            }
            Row(Modifier.fillMaxWidth().onSizeChanged{height=it.height.coerceAtLeast(1)},verticalAlignment=Alignment.CenterVertically){
                if(pos>=0)Text("≡",Modifier.pointerInput(index,id){
                    detectDragGesturesAfterLongPress(onDragEnd={drag=0f},onDragCancel={drag=0f}){change,offset->
                        change.consume()
                        drag+=offset.y
                        if(kotlin.math.abs(drag)>height*0.65f){move(if(drag>0)1 else -1);drag=0f}
                    }
                }.padding(9.dp),color=Look.ink,fontSize=22.sp)
                Text(blocks.getValue(id),Modifier.weight(1f),fontSize=14.sp)
                if(pos>=0){
                    Text(listOf("S","M","L")[size],Modifier.clickable{
                        size=(size+1)%3
                        p.edit().putString("size.$index.$id",size.toString()).apply()
                    }.padding(12.dp),fontFamily=Mono,color=Look.ink)
                    if(pos>0)Text("↑",Modifier.clickable{move(-1)}.padding(9.dp),fontSize=18.sp)
                }
                Checkbox(pos>=0,{save(if(it)order+id else order-id)},enabled=pos<0||order.size>1)
            }
        }
        TextButton({
            save(defaults[index].split(','))
            val edit=p.edit()
            blocks.keys.forEach{edit.remove("size.$index.$it")}
            edit.apply()
            reset++
        }){Text("Вернуть исходный макет")}
        LayoutFiles(c){imported++}
    }
}

internal fun exportLayouts(c:Context):String{
    val data=JSONObject().put("format","4life-layout-1").put("profile",prefs(c).getString("profile","0"))
    for(i in names.indices){
        data.put("layout.$i",layoutOrder(c,i).joinToString(","))
        for(id in blocks.keys)data.put("size.$i.$id",blockSize(c,i,id))
    }
    return data.toString()
}

internal fun parseLayouts(text:String):Map<String,String>{
    val obj=JSONObject(text)
    require(obj.getString("format")=="4life-layout-1")
    val profile=obj.getString("profile")
    require(profile in listOf("0","1","2","auto"))
    val data=mutableMapOf("profile" to profile)
    for(i in names.indices){
        val order=obj.getString("layout.$i").split(',')
        require(order.distinct()==order && order.all{it in blocks})
        data["layout.$i"]=order.joinToString(",")
        for(id in blocks.keys){
            val key="size.$i.$id"
            val size=obj.getString(key)
            require(size in listOf("0","1","2"))
            data[key]=size
        }
    }
    return data
}

@Composable
private fun LayoutFiles(c:Context,refresh:()->Unit){
    var pending by remember{mutableStateOf<Map<String,String>?>(null)}
    val scope=rememberCoroutineScope()
    fun toast(s:String)=Toast.makeText(c,s,Toast.LENGTH_SHORT).show()
    val write=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")){uri->
        if(uri!=null)scope.launch{
            val ok=withContext(Dispatchers.IO){
                runCatching{requireNotNull(c.contentResolver.openOutputStream(uri,"wt")).use{it.write(exportLayouts(c).toByteArray())}}.isSuccess
            }
            toast(if(ok)"Сохранены три макета" else "Ошибка сохранения")
        }
    }
    val read=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null)scope.launch{
            pending=withContext(Dispatchers.IO){
                runCatching{requireNotNull(c.contentResolver.openInputStream(uri)).use{parseLayouts(it.limitedText(32*1024))}}.getOrNull()
            }
            if(pending==null)toast("Выбери файл макетов 4LIFE")
        }
    }
    Row{
        TextButton({write.launch("4life-layout.json")}){Text("Сохранить макеты")}
        TextButton({read.launch(arrayOf("*/*"))}){Text("Загрузить")}
    }
    pending?.let{data->
        AlertDialog(onDismissRequest={pending=null},title={Text("Заменить три макета?")},
            text={Text("Обновятся блоки, их размеры и выбор профиля. Тема, модули и дела сохранятся.")},
            confirmButton={TextButton({
                val e=prefs(c).edit()
                data.forEach{(k,v)->e.putString(k,v)}
                e.apply()
                pending=null
                refresh()
            }){Text("Применить")}},
            dismissButton={TextButton({pending=null}){Text("Отмена")}}
        )
    }
}
