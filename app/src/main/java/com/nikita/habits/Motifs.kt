package com.nikita.habits

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription

internal object SectionSearch {
    var route by mutableStateOf<Pair<Screen,String>?>(null)
    val terms=linkedMapOf(
        "Модули" to "меню разделы включить скрыть фокус архив входящие аналитика",
        "Модель и характер" to "имя api ключ ии нейросеть groq openai провайдер сервер gemini deepseek персона ollama cloudflare маршруты доступ лимит резерв токены",
        "Режимы и тишина" to "тихие часы ночь сон тишина беспокоить фоновый",
        "Голос и озвучка" to "tts голос скорость громкость чтение наушники движок речь звук тон",
        "Уведомления и сводки" to "карточка план утро вечер напоминания сводка",
        "Обновления" to "версия apk github установка сертификат подпись",
        "Резервная копия" to "сохранить бэкап импорт экспорт восстановление восстановить json backup",
        "Системные разрешения" to "доступ батарея фон статистика точные напоминания",
        "Диагностика" to "ошибки сбой журнал отчет",
        "Телефон и навыки" to "шар джарвис показ экран зрение контакты погода плеер музыка звонки telegram телеграм обучение доступ системный помощник",
        "Рабочий стол" to "джарвис мысли проекты личность развитие ночь обзор память полномочия жизненный журнал",
        "База знаний" to "заметки документы pdf память ссылки файл знания поиск",
        "Микрофон и Live" to "голос речь лайв пауза задержка диктовка гарнитура вход распознавание перебивание шум silero",
        "Планирование" to "рабочие часы распорядок день перерыв задача расписание",
        "Поведение Jarvis" to "юмор спор строгость инициатива краткость характер обращение",
        "Диалог и история" to "чат память очистить переписка",
        "Контекст и инициатива" to "место геолокация приложения экранное время подсказки частота",
        "Наблюдения" to "привычки статистика анализ тенденции",
        "Профиль и предпочтения" to "память цели проекты люди обо мне",
        "Команды телефона" to "камера музыка управление голос",
        "Сводка уведомлений" to "сообщения доступ",
        "Голосовая активация" to "wake воск vosk слушать фоновый джарвис голос"
    )
    private val shared=setOf("Модули","Уведомления и сводки","Обновления","Резервная копия","Системные разрешения","Диагностика")
    private val model=setOf("Модель и характер","Режимы и тишина","Голос и озвучка")
    fun screen(key:String)=if(key in shared || key in model)Screen.Settings else Screen.Smart
    fun visible(key:String,jarvis:Boolean)=jarvis || key in shared
    val local=compositionLocalOf{""}
    fun match(name:String,q:String):Boolean{
        val key=name.substringBefore(" · ")
        val words=(key+" "+terms[key].orEmpty()).lowercase().replace('ё','е')
        return q.lowercase().replace('ё','е').trim().split(' ').all{it in words}
    }
}
@Composable internal fun SectionFinder(screen:Screen,sections:@Composable (String)->Unit){
    var query by rememberSaveable(screen){mutableStateOf(SectionSearch.route?.takeIf{it.first==screen}?.second.orEmpty())}
    val focus=androidx.compose.ui.platform.LocalFocusManager.current
    val jarvis=Modules.enabled(androidx.compose.ui.platform.LocalContext.current,Screen.Smart)
    LaunchedEffect(screen){if(SectionSearch.route?.first==screen)SectionSearch.route=null}
    OutlinedTextField(query,{query=it.take(60)},singleLine=true,shape=Look.shape,
        placeholder={Text("Найти настройку",fontSize=15.sp)},modifier=Modifier.fillMaxWidth(),
        trailingIcon=if(query.isEmpty())null else {{TextButton({query="";focus.clearFocus()}){Text("Сброс")}}})
    if(query.isNotBlank()){
        val matches=SectionSearch.terms.keys.filter{n->
            SectionSearch.visible(n,jarvis) && SectionSearch.match(n,query)
        }
        val other=if(screen==Screen.Smart)Screen.Settings else Screen.Smart
        val jumps=matches.filter{SectionSearch.screen(it)==other}
        if(jumps.isNotEmpty())PermRow(other.label+" → "+jumps.joinToString(", ")){
            focus.clearFocus()
            SectionSearch.route=other to query
        }
        if(matches.isEmpty())
            Text("Такой настройки не нашёл. Попробуй одно слово.",Modifier.padding(vertical=12.dp),fontSize=14.sp,color=Dim)
    }
    CompositionLocalProvider(SectionSearch.local provides query.trim()){sections(query.trim())}
}

@Composable fun Fold(label:String,content:@Composable ()->Unit){
    val q=SectionSearch.local.current
    if(q.isNotEmpty() && !SectionSearch.match(label,q))return
    var open by rememberSaveable(q){mutableStateOf(q.isNotEmpty() && SectionSearch.terms.keys.count{SectionSearch.match(it,q)}==1)}
    Column(Modifier.fillMaxWidth()){
        Row(Modifier.fillMaxWidth().semantics{stateDescription=if(open)"Развёрнуто" else "Свёрнуто"}
            .clickable{open=!open}.padding(horizontal=8.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically){
            Text(label,Modifier.weight(1f),fontSize=16.sp,color=if(open)Look.ink else androidx.compose.ui.graphics.Color.White)
            Text(if(open)"−" else "+",color=Look.ink,fontSize=18.sp)
        }
        if(open)CompositionLocalProvider(SectionSearch.local provides ""){
            Column(Modifier.fillMaxWidth().padding(horizontal=6.dp).padding(bottom=14.dp)){content()}
        }
        HorizontalDivider(color=Line,thickness=.5.dp)
    }
}
/** Standard Slider handles gestures and accessibility. The drawing follows its value. */
@Composable fun ArtSlider(value:Float,onValueChange:(Float)->Unit,valueRange:ClosedFloatingPointRange<Float>,onValueChangeFinished:(()->Unit)?=null){
    val k=Look.value.design
    val c=Look.ink
    val f=((value-valueRange.start)/(valueRange.endInclusive-valueRange.start)).coerceIn(0f,1f)
    Box(Modifier.fillMaxWidth().height(48.dp)){
        androidx.compose.foundation.Canvas(Modifier.matchParentSize().padding(horizontal=10.dp)){
            val w=size.width;val h=size.height/2;val x=w*f
            val r=8.dp.toPx()
            fun line(a:Float,b:Float,y:Float,color:Color,t:Float)=drawLine(color,Offset(a,y),Offset(b,y),t.dp.toPx())
            line(0f,w,h,Color.DarkGray,2f)
            line(0f,x,h,c,if(k==3)5f else 2f)
            val at=Offset(x,h)
            when(k){
                0->{for(i in 0..24)line(i*w/24,i*w/24+1,h,Look.bg,6f);drawRect(c,Offset(x-r*.5f,h-r),Size(r,r*2))}
                1->{drawCircle(c,r,at);drawCircle(Look.bg,r*.5f,at)}
                2->{for(i in 0..10)drawCircle(if(i<=10*f)c else Dim,r*.28f,Offset(w*i/10,h));drawCircle(c,r,at)}
                3->{drawRect(c,Offset(x-r,h-r),Size(2*r,2*r));line(x-r*.5f,x+r*.5f,h,Look.bg,2f)}
                4->{drawCircle(c.copy(alpha=.22f),r*1.8f,at);drawCircle(c,r,at);drawCircle(Color.White,r*.32f,Offset(x-r*.28f,h-r*.28f))}
                5->{drawOval(c,Offset(x-r*1.4f,h-r*.76f),Size(r*2.8f,r*1.52f));line(x-r*.75f,x+r*.75f,h,Look.bg,1f)}
                else->{line(0f,x,h+r*.55f,c.copy(alpha=.45f),1f);drawPath(Path().apply{moveTo(x,h-r*1.4f);lineTo(x+r,h);lineTo(x,h+r*1.4f);lineTo(x-r,h);close()},c)}
            }
        }
        Slider(value=value,onValueChange=onValueChange,valueRange=valueRange,onValueChangeFinished=onValueChangeFinished,
            modifier=Modifier.fillMaxSize(),colors=SliderDefaults.colors(thumbColor=Color.Transparent,activeTrackColor=Color.Transparent,inactiveTrackColor=Color.Transparent))
    }
}
@Composable fun BoxScope.ThemeArt(k:Int){
    val c=Look.ink
    androidx.compose.foundation.Canvas(Modifier.matchParentSize()){
        val w=size.width;val h=size.height
        fun p(x:Float,y:Float)=Offset(x*w,y*h)
        val fine=.85.dp.toPx()
        clipRect{
            when(k){
                0->for(i in 0..15){
                    val a=.56f+.03f*i
                    drawLine(c.copy(alpha=.32f),p(a,1f),p(a+.20f,0f),if(i%4==0)fine*4 else fine)
                }
                1,4->for(i in 0..43){
                    val t=i/43f
                    val path=Path().apply{
                        moveTo(w*.43f,h*(1.12f-.24f*t))
                        if(k==1)cubicTo(w*.85f,h*(.78f+t*.3f),w*.76f,h*(.03f+t*.57f),w*1.08f,h*(-.2f+t*.6f))
                        else cubicTo(w*.82f,h*(1.0f-t),w*.83f,h*(.9f+t*.5f),w*1.04f,h*(-.5f+.8f*t))
                    }
                    drawPath(path,Color.White.copy(alpha=.06f+.54f*t*t*t),style=Stroke(fine*1.4f))
                    if(k==4)drawLine(c.copy(alpha=.09f),p(.68f+t*.37f,0f),p(.95f+t*.13f,1f),fine*2)
                }
                2->for(i in 1..16){
                    val t=i*.022f
                    drawPath(Path().apply{moveTo(w*(.56f+t),h*1.1f);cubicTo(w*(1.08f+t),h*.44f,w*(.42f+t),h*.22f,w*(.82f+t),-h*.13f)},c.copy(alpha=.6f),style=Stroke(fine))
                }
                3->{drawCircle(c,w*.205f,p(.97f,.46f));for(i in 0..11)drawLine(Look.panel,p(.73f,.47f+i*.052f),p(1f,.47f+i*.052f),fine*(1+i*.36f))}
                5->{
                    drawCircle(c.copy(alpha=.8f),minOf(h*.13f,w*.06f),p(.83f,.21f))
                    for(j in 0..3){
                        val ridge=Path().apply{
                            moveTo(w*.42f,h)
                            for(i in 0..110){
                                val x=.45f+i*.005f
                                val y=.93f-(x-.45f)*.96f+.115f*j+.074f*kotlin.math.sin(x*23+j*2)+.014f*kotlin.math.cos(x*173)
                                lineTo(w*x,h*y)
                            }
                            lineTo(w,h);close()
                        }
                        drawPath(ridge,androidx.compose.ui.graphics.lerp(c,Look.panel,.36f+j*.16f))
                    }
                }
                else->{
                    fun point(i:Int,j:Int):Offset{
                        val u=i/35f;val v=j/14f
                        return p(.44f+.59f*u+.10f*v,1.05f-.94f*u*u+.17f*kotlin.math.sin(8*u+v*2)+.53f*v)
                    }
                    for(i in 0..34)for(j in 0..13){
                        drawLine(c.copy(alpha=.55f),point(i,j),point(i+1,j),fine)
                        drawLine(c.copy(alpha=.35f),point(i,j),point(i,j+1),fine)
                    }
                }
            }
            drawRect(Brush.horizontalGradient(listOf(Look.panel,Look.panel.copy(alpha=.76f),Color.Transparent),startX=.45f*w,endX=w))
        }
    }
}
