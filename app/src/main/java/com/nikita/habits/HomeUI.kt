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

// ---------- экран «Сегодня» ----------

@Composable
fun TodayScreen(
    items: List<Item>, tick: Int, ctx: Context, pad: PaddingValues, assistant: AssistantController, navigate: (Screen) -> Unit,
    onToggle: (DayEntry) -> Unit, onEdit: (Item) -> Unit
) {
    val clock = plannerClock()
    val today = clock.toLocalDate()
    val now = clock.hour * 60 + clock.minute
    val todays = dayEntries(items, today).filter { !it.continued || it.activeAt(now) || (it.item.needsCheck && !it.done) }
    val checkable = todays.filter { !it.continued && it.item.needsCheck }
    val done = checkable.count { it.done }
    val pending = todays.filter { it.start != null && !it.done }
    val current = pending.lastOrNull { it.activeAt(now) }
    val next = current ?: pending.firstOrNull { it.start!! > now }
        ?: pending.firstOrNull { it.item.needsCheck }

    Controls.revision;FocusLog.revision
    val layout=homeLayout(ctx,clock.hour)
    val profile=layoutIndex(ctx,clock.hour)
    val jarvis=Modules.enabled(ctx,Screen.Smart)
    val sizes=layout.associateWith{blockSize(ctx,profile,it)}
    val screenMin = if("stats" !in layout) -1L else remember(tick,today) { if (ScreenTime.hasAccess(ctx)) ScreenTime.today(ctx).sumOf { it.minutes } else -1L }
    val streak = remember(items, today) { dayStreak(items) }
    val name = remember(tick,Controls.revision) { AiSettings(ctx).userName }

    val open=jarvis && (assistant.expanded || assistant.liveOn)
    val keyboard=WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current)>0
    val full=assistant.full || keyboard || androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp<540
    val feed=androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(open){if(open)feed.scrollToItem(0)}
    LazyColumn(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).imePadding(),state=feed,userScrollEnabled=!open) {
        if(!jarvis)item{Text("Сегодня",Modifier.padding(horizontal=20.dp,vertical=10.dp),fontSize=30.sp)}
        else item(key="assistant") {
            AssistantHero(
                assistant, name,
                remaining = checkable.size - done,
                modifier = if (!open) Modifier else Modifier.fillParentMaxHeight(if(full)1f else .79f)
            )
        }
        if(open && full)return@LazyColumn
        if(jarvis && !open)item(key="initiative"){
            InitiativeCard(ctx,items,clock){assistant.send(it)}
        }
        if(FocusLog.current(ctx)!=null)item {
            Dashboard("focus",next,false,null,todays,now,navigate,onEdit,onToggle)
        }
        for(section in layout){
        val size=sizes.getValue(section)
        val inset=listOf(8,15,22)[size].dp
        when(section){
        "progress","free","inbox" -> item(key=section){
            val caption=when(section){
                "free"->{
                    val gap=freeGaps(todays).firstOrNull{it.to-maxOf(it.from,now)>=15}
                    if(gap==null)"Нет окон от 15 минут" else "Свободно · "+minToHhmm(maxOf(gap.from,now))+" – "+minToHhmm(gap.to)
                }
                "inbox"->"Входящие · "+items.count{it.inInbox}
                else->"Выполнено · $done из ${checkable.size}"
            }
            Column(Modifier.padding(horizontal=18.dp,vertical=6.dp).fillMaxWidth().tile().clickable{
                navigate(if(section=="inbox")Screen.Inbox else Screen.Base)
            }.padding(inset)){
                Text(caption,fontSize=listOf(15,18,21)[size].sp,color=Look.ink)
                if(section=="progress" && checkable.isNotEmpty()){
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(progress={done.toFloat()/checkable.size},modifier=Modifier.fillMaxWidth())
                }
            }
        }
        "tip" -> item { Text(remember(items,today){advice(items)},Modifier.padding(18.dp).tile().padding(inset)) }
        "current","summary" -> item(key="widget-$section") {
            CompositionLocalProvider(LocalBlockSize provides size){Dashboard(section,next, current != null, pending.firstOrNull { it.start!! > now && it != next },
                todays, now, navigate, onEdit, onToggle)}
        }
        "list" -> items(todays.filter{(it!=next || "current" !in layout) && (it.item.needsCheck || (it.end?:1440)>now)}, key = { it.key }) { x ->
            Box(Modifier.padding(horizontal = 20.dp)) {
                CompositionLocalProvider(LocalBlockSize provides size){ItemRow(x, onToggle = { onToggle(x) }, onEdit = { onEdit(x.item) })}
            }
        }
        "stats" -> item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = inset),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("экранное время", fontFamily = Mono, fontSize = 11.sp, color = Dim)
                    Text(
                        if (screenMin >= 0) hm(screenMin) else "—",
                        fontFamily = Mono, fontSize = 20.sp, fontWeight = FontWeight.Medium
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("серия", fontFamily = Mono, fontSize = 11.sp, color = Dim)
                    Text("$streak дн", fontFamily = Mono, fontSize = 20.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
        }
        }
        item { Spacer(Modifier.height(80.dp)) }
    }
}

@Composable
fun ItemRow(entry: DayEntry, onToggle: () -> Unit, onEdit: () -> Unit) {
    val x = entry.item
    val done = entry.done
    val boxColor by animateColorAsState(if (done) Look.ink else Color.Transparent, tween(Look.value.speed), label = "check")
    Column(Modifier.clickable(onClick = onEdit)) {
        Row(Modifier.fillMaxWidth().padding(vertical = listOf(6,14,22)[LocalBlockSize.current].dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(72.dp)) {
                Text(
                    x.time ?: "—", fontFamily = Mono, fontSize = 15.sp,
                    color = if (done || x.time == null) Dim else Look.ink
                )
                if (x.time != null && x.durationMin != null) {
                    Text(if (entry.continued) minToHhmm(entry.end!!) else x.endLabel(), fontFamily = Mono, fontSize = 12.sp, color = Dim)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(x.title, fontSize = 18.sp, color = if (done) Dim else Look.ink)
                if (x.note.isNotBlank()) {
                    Text(x.note, fontSize = 12.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val meta = listOfNotNull(
                    if (entry.overdue) "просрочено" else if (entry.continued) "со вчера" else null,
                    x.durationMin?.let { hm(it.toLong()) },
                    x.meta(x.type != ItemType.HABIT, includeEnd = false).ifEmpty { null }
                ).joinToString(" · ")
                if (meta.isNotEmpty()) Text(meta, modifier = Modifier.padding(top=4.dp), fontFamily = Mono, fontSize = 11.sp, color = Dim)
            }
            Spacer(Modifier.width(12.dp))
            if (x.needsCheck) {
                Box(
                    Modifier.size(46.dp).clickable(onClick = onToggle).padding(10.dp).background(boxColor).border(1.dp, if(done) Look.ink else Dim),
                    contentAlignment = Alignment.Center
                ) {
                    if (done) Icon(Icons.Default.Check, contentDescription = "Готово", tint = Look.bg, modifier = Modifier.size(22.dp))
                }
            } else {
                Spacer(Modifier.size(32.dp))
            }
        }
        HorizontalDivider(color = Line, thickness = 0.5.dp)
    }
}

