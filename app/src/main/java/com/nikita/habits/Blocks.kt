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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom

@Composable fun Dashboard(section:String,next:DayEntry?,active:Boolean,after:DayEntry?,day:List<DayEntry>,now:Int,
    navigate:(Screen)->Unit, edit:(Item)->Unit, toggle:(DayEntry)->Unit){
    val v=Look.value
    val hh=day.filter{!it.continued && it.item.type==ItemType.HABIT && it.item.needsCheck}
    val ctx=LocalContext.current
    val focus=FocusLog.current(ctx)
    var habits by remember{mutableStateOf(false)}
    Column(Modifier.padding(horizontal=18.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(v.gap.dp)){
        if(section=="current"){
        if(next!=null){
            val x=next.item
            val left=(x.endMin()!! - now - if(next.continued) DAY_MIN else 0)
            val label=if(active)"Сейчас · ещё "+hm(left.toLong()) else if(next.start!!<now)"Осталось выполнить" else "Дальше · "+next.timeLabel
            Feature(x.title,x.note,label,if(active)1f-left.toFloat()/(x.durationMin?:15) else null, check=if(x.needsCheck)({toggle(next)}) else null){edit(x)}
        }else Feature("Свободное время","Открыть расписание","Сегодня",null){navigate(Screen.Base)}
        }
        if(section=="summary" && v.small)Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(v.gap.dp)){
            for(i in 0..1){
                val habit=(i==0)!=v.reverse
                Column(Modifier.weight(1f).fillMaxHeight().tile().clickable{if(habit)habits=true else navigate(Screen.Base)}.padding(listOf(8,12,18)[LocalBlockSize.current].dp)){
                    Text(if(habit)"Привычки" else "Затем",color=Dim,fontSize=13.sp)
                    Text(if(habit) (if(hh.isEmpty())"—" else "${hh.count{it.done}} из ${hh.size}") else after?.timeLabel?:"—",color=Look.ink,fontSize=22.sp)
                    if(habit){Spacer(Modifier.height(6.dp));if(hh.isEmpty()) Text("Нет на сегодня",fontSize=13.sp) else Segments(hh.size,hh.count{it.done},6.dp)}
                    else Text(after?.item?.title?:"Свободно",maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=13.sp)
                }
            }
        }
        if(section=="focus" && focus!=null)Text("●  Фокус идёт · "+focus.optString("title"),Modifier.fillMaxWidth().clickable{navigate(Screen.Focus)}.padding(8.dp),color=Look.ink)
        if(habits)AlertDialog(onDismissRequest={habits=false},title={Text("Привычки")},text={
            Column(Modifier.verticalScroll(rememberScrollState())){
                if(hh.isEmpty())Text("Сегодня привычек нет")
                hh.forEach{ e->
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f).clickable{habits=false;edit(e.item)}.padding(vertical=10.dp)){
                            Text(e.item.title)
                            Spacer(Modifier.height(6.dp))
                            WeekDots(e.item.lastDays(7))
                        }
                        Checkbox(e.done,{toggle(e)})
                    }
                }
            }
        },confirmButton={TextButton({habits=false}){Text("Закрыть")}})
    }
}
@Composable fun GridDay(all:List<Item>,date:LocalDate,onDate:(LocalDate)->Unit,edit:(Item)->Unit,move:(Item,String?)->Unit,stretch:(Item)->Unit){
    val clock=plannerClock()
    val today=clock.toLocalDate()
    val now=if(today==date)clock.hour*60+clock.minute else -1
    val day=remember(all,date,today){dayEntries(all,date,today)}
    val groups=mutableListOf<MutableList<DayEntry>>()
    for(e in day.filter{it.start!=null}){
        val g=groups.lastOrNull()
        if(g==null || g.maxOf{it.end!!}<=e.start!!)groups.add(mutableListOf(e)) else g.add(e)
    }
    val ctx=LocalContext.current
    var scale by rememberSaveable{mutableIntStateOf(prefs(ctx).getInt("zoom",1).coerceIn(0,2))}
    fun setZoom(n:Int){scale=n.coerceIn(0,2);prefs(ctx).edit().putInt("zoom",scale).apply()}
    var past by remember(date){mutableStateOf(false)}
    val old=groups.takeWhile{g->g.all{it.end!!<=now}}
    val shown=if(past)groups else groups.drop(old.size)
    var opened by remember(date){mutableStateOf<String?>(null)}
    Column(Modifier.padding(horizontal=16.dp)){
        Row(Modifier.fillMaxWidth().padding(bottom=6.dp),verticalAlignment=Alignment.CenterVertically){
            SmallButton("‹"){onDate(date.minusDays(1))}
            Text(date.format(DateTimeFormatter.ofPattern("EEE, d MMM",Locale("ru"))),Modifier.weight(1f).clickable{onDate(today)}.padding(vertical=12.dp),
                textAlign=TextAlign.Center,fontSize=15.sp)
            SmallButton("›"){onDate(date.plusDays(1))}
            Spacer(Modifier.width(10.dp))
            Box{
                var show by remember{mutableStateOf(false)}
                val names=listOf("Обзор","Обычный","Подробно")
                Text(names[scale]+" ▾",Modifier.clickable{show=true}.padding(vertical=12.dp),fontSize=13.sp,color=Look.ink)
                DropdownMenu(expanded=show,onDismissRequest={show=false}){
                    names.forEachIndexed{i,t->DropdownMenuItem(text={Text(t)},onClick={setZoom(i);show=false})}
                }
            }
        }
        key(date){
            LazyColumn(Modifier.pointerInput(Unit){
                awaitEachGesture{
                    awaitFirstDown(false)
                    var factor=1f
                    do {
                        val ev=awaitPointerEvent()
                        if(ev.changes.count{it.pressed}>=2){
                            factor*=ev.calculateZoom()
                            ev.changes.forEach{it.consume()}
                            if(factor>1.3f || factor<.77f){setZoom(scale+if(factor>1)1 else -1);factor=1f}
                        }
                    }while(ev.changes.any{it.pressed})
                }
            },verticalArrangement=Arrangement.spacedBy((if(scale==0)3 else Look.value.gap).dp)){
                if(old.isNotEmpty())item{PermRow(if(past)"Свернуть прошедшие" else "Ранее · ${old.sumOf{it.size}}  ↓"){past=!past}}
                shown.forEachIndexed{i,g->
                    val from=if(i==0) (if(past)DAY_START else maxOf(DAY_START,now)) else shown[i-1].maxOf{it.end!!}
                    val gap=g.first().start!!-from
                    if(gap>=30 && scale!=0)item{Text("свободно · "+hm(gap.toLong()),color=Dim,fontFamily=Mono,fontSize=12.sp)}
                    item{
                        if(g.size>1)Text("пересечение",color=Look.ink,fontSize=11.sp)
                        g.chunked(2).forEach{pair->
                            Row(Modifier.fillMaxWidth().padding(bottom=2.dp),horizontalArrangement=Arrangement.spacedBy(5.dp)){
                                pair.forEach{e->
                                    val x=e.item
                                    val live=e.activeAt(now)
                                    val full=opened==e.key
                                    val minutes=e.end!!-e.start!!
                                    val height=when{scale==0->36; e.continued||e.end<=now->52;else->(minutes.coerceIn(20,130)*scale/2+45).coerceAtMost(164)}
                                    var steps by remember(e.key,x.time,x.durationMin){mutableIntStateOf(0)}
                                    var resize by remember(e.key){mutableStateOf(false)}
                                    val drag=Modifier.pointerInput(e.key,x.time,x.durationMin){
                                        var dy=0f
                                        detectDragGesturesAfterLongPress(
                                            onDragStart={pos->dy=0f;resize=pos.y>size.height*.72f},
                                            onDragCancel={steps=0},
                                            onDragEnd={
                                                val delta=steps*15
                                                steps=0
                                                if(delta!=0){
                                                    if(resize)stretch(x.copy(durationMin=((x.durationMin?:15)+delta).coerceIn(1,1439)))
                                                    else move(x,minToHhmm((x.startMin()!!+delta).coerceIn(0,1439)))
                                                }
                                            },
                                            onDrag={change,offset->change.consume();dy+=offset.y;steps=(dy/18.dp.toPx()).roundToInt()}
                                        )
                                    }
                                    Column(Modifier.weight(1f).heightIn(min=height.dp).then(if(e.continued)Modifier else drag).tile()
                                        .background(if(live)Look.ink else Color.Transparent)
                                        .clickable{opened=if(full)null else e.key}.padding(if(scale==0)6.dp else 10.dp)){
                                        val ink=if(live)Look.bg else Look.ink
                                        Text(if(e.continued)"со вчера · "+e.timeLabel else e.timeLabel+if(x.durationMin!=null)" — "+x.endLabel() else "",color=ink,fontFamily=Mono,fontSize=12.sp)
                                        Text((if(e.done)"✓ " else "")+x.title,color=if(live)Look.bg else Color.White,fontWeight=FontWeight.Medium,maxLines=if(full)10 else 2,overflow=TextOverflow.Ellipsis)
                                        if(x.note.isNotBlank()&&(full||scale==2||live))Text(x.note,fontSize=13.sp,color=if(live)Look.bg else Color.LightGray,maxLines=if(full)30 else 2)
                                        if(live)Text("Сейчас · "+hm((e.end-now).toLong()),color=ink,fontSize=12.sp)
                                        if(steps!=0)Text(if(resize)"Длительность · "+hm(((x.durationMin?:15)+steps*15).coerceIn(1,1439).toLong())
                                            else "Начало · "+minToHhmm((x.startMin()!!+steps*15).coerceIn(0,1439)),color=ink)
                                        if(full && !e.continued)Text("Удерживай и тяни вверх или вниз. Нижний край меняет длительность.",color=ink,fontSize=11.sp)
                                        if(full)Text("Изменить ↗",Modifier.clickable{edit(x)}.padding(vertical=10.dp),color=ink)
                                    }
                                }
                            }
                        }
                    }
                }
                items(day.filter{it.start==null}){e->PermRow((if(e.overdue)"Просрочено · " else "Без времени · ")+e.item.title){edit(e.item)}}
                if(day.isEmpty())item{Text("День свободен",color=Dim)}
                item{Spacer(Modifier.height(96.dp))}
            }
        }
    }
}
