package com.nikita.habits

import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.*
import kotlinx.coroutines.*
import java.time.*
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

@Composable internal fun DeskWindow(discuss:(String)->Unit){
    Dialog(onDismissRequest={Mind.visible=false},properties=DialogProperties(usePlatformDefaultWidth=false,
        securePolicy=SecureFlagPolicy.SecureOn)){
        DeskContent(discuss=discuss)
    }
}
@Composable private fun Hint19(text:String)=Text(text,color=Dim,fontSize=13.sp,lineHeight=18.sp)
@Composable private fun Heading19(text:String)=Text(text,color=Look.ink,fontSize=17.sp,fontWeight=FontWeight.Medium)
@Composable private fun Tile19(content:@Composable ColumnScope.()->Unit)=Column(Modifier.fillMaxWidth().tile().padding(horizontal=14.dp,vertical=12.dp),
    verticalArrangement=Arrangement.spacedBy(6.dp),content=content)

@Composable private fun Toggle19(id:String,label:String,note:String){
    val c=LocalContext.current
    val p=Mind.p(c)
    var value by remember(id,Mind.revision){mutableStateOf(p.getBoolean(id,false))}
    SwitchRow(label,note,value){v->
        p.edit().putBoolean(id,v).apply()
        if(id=="night")runCatching{NightJob.schedule(c)}.onFailure{
            p.edit().putBoolean("night",false).putString("lastNight","Не удалось включить ночной обзор").apply()
        }
        value=p.getBoolean(id,false)
        Mind.revision++
    }
}

@Composable private fun Status19(c:Context,items:List<Note19>,run:(()->Unit)->Unit){
    val p=Mind.p(c)
    val at=p.getLong("review",0)
    val stamp=if(at==0L)"Ещё не запускался" else Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM · HH:mm"))
    Feature("Обзор дня",Mind.summary(c),stamp,null,action={run{Mind.review(c)}})
    Spacer(Modifier.height(10.dp))
    Tile19{
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
            Heading19("Сейчас")
            Text(when{Microphone.manual -> InputProfile.signal;WakeService.running -> "Активация по имени";else -> "Микрофон свободен"},fontSize=12.sp,color=Dim)
        }
        for(lane in listOf(Lane.TALK,Lane.LIVE,Lane.STUDY)){
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                Text(lane.title,fontSize=14.sp)
                Text(Models.label(Models.chosen(c,lane)),color=Look.ink,fontSize=14.sp)
            }
        }
        Hint19(Models.latest(c))
        Hint19("Распознавание · "+Models.voiceIds(c).joinToString(" → "){Models.label(it)}.ifEmpty{"не настроено"})
        Hint19("Модели меняются в настройках, в «Модель и характер».")
    }
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Text("Активных записей · "+items.count{it.active()},Modifier.weight(1f),fontSize=14.sp)
        TextButton({run{Mind.review(c)}}){Text("Обновить обзор")}
    }
    Fold("Полномочия"){
        Hint19("Лимиты ограничивают действия через Jarvis. Ручное управление остаётся доступным. Удаление и применение настроек всегда требуют подтверждения.")
        for(a in Area.values()){
            var n by remember(a){mutableIntStateOf(Agency.get(c,a))}
            Text(a.label+" · "+n,color=Look.ink)
            ArtSlider(n.toFloat(),{n=it.roundToInt();Agency.set(c,a,n)},0f..a.max.toFloat())
            Hint19(Agency.levels[n])
        }
        Hint19("Уровень 4 разрешает подготовить первый шаг ночью только внутри порученного проекта. Уровень самостоятельности в «Поведении» также ограничивает календарь.")
        var level by remember{mutableIntStateOf(Engine.level(c))}
        Text("Телефон и сценарии · "+level,color=Look.ink)
        ArtSlider(level.toFloat(),{level=it.roundToInt()},0f..4f){Engine.level(c,level)}
        Hint19("Общий уровень сценариев. Отдельные разрешения Android и подтверждения продолжают действовать.")
    }
    Fold("Ночной цикл"){
        Toggle19("night","Ночной обзор","Раз в ночь с часа до шести на зарядке и безлимитном Wi-Fi, когда Android даст время. Без микрофона.")
        Hint19(p.getString("lastNight","Обзоров пока нет.").orEmpty())
        Toggle19("nightAi","Подключить модель","До одного запроса за ночь, максимум восемь отмеченных записей по 170 знаков. Для чата оставляем 30% заданного дневного бюджета.")
        if(!Mind.networkNight(c))Hint19("Для сетевого обзора нужны передача памяти в «Личности» и разрешения «Личные выдержки» и «Ночной анализ» у модели. Локальный обзор работает без них.")
        Hint19("На ночь выбрана модель "+Models.label(Models.chosen(c,Lane.NIGHT))+".")
    }
}

@Composable private fun Personality19(c:Context,items:List<Note19>,run:(()->Unit)->Unit){
    Toggle19("learn","Развиваться в разговоре","Сохранять на телефоне отдельные реплики о решениях, интересах и обещаниях, оценки и поправки. После повторных сигналов менять стиль. Записи попадут в резервную копию.")
    Toggle19("share","Учитывать журнал в ответах","Только отмеченные тобой записи и только для моделей с доступом к памяти. До четырёх записей в одном ответе.")
    Fold("Черты и изменения"){
        Hint19("Закрепи черту, чтобы Jarvis перестал её менять. Ручные значения из «Поведения» имеют приоритет.")
        for(t in Mind.traits){
            val index=Mind.effective(c,t)
            val manual=prefs(c).contains("trait."+t.name)
            SwitchRow(t.label,listOf(t.low,t.medium,t.high)[index]+if(manual)" · вручную" else if(Mind.frozen(c,t))" · закреплено" else " · меняется",
                if(manual)true else Mind.frozen(c,t)){
                if(manual && !it)prefs(c).edit().remove("trait."+t.name).apply()
                Mind.p(c).edit().putBoolean("lock."+t.name,it).apply()
                Mind.revision++
            }
        }
        val changes=items.filter{it.kind==Topic.CHANGE}
        val latest=changes.firstOrNull{!it.closed}
        if(changes.isEmpty())Hint19("Пока нет изменений характера.")
        changes.take(20).forEach{n->
            Text(n.text,fontSize=14.sp)
            Hint19(n.stamp()+" · "+n.source+if(n.closed)" · отменено" else "")
            if(latest==n)TextButton({run{Mind.undoTrait(c,n)}}){Text("Отменить изменение")}
        }
    }
    var clear by remember{mutableStateOf(false)}
    Fold("Управление журналом"){
        Hint19("До 600 записей. Временные записи истекают. «База знаний» и архив бесед хранятся отдельно.")
        TextButton({clear=true}){Text("Сбросить развитие и журнал")}
        if(clear)AlertDialog(onDismissRequest={clear=false},title={Text("Удалить журнал и проекты?")},
            text={Text("Сбросятся также изученные черты, передача памяти и ночной обзор. Старые резервные копии останутся.")},
            confirmButton={TextButton({clear=false;run{Mind.clear(c);NightJob.schedule(c)}}){Text("Удалить")}},
            dismissButton={TextButton({clear=false}){Text("Отмена")}})
    }
}

@Composable internal fun DeskContent(initial:Int=0,discuss:(String)->Unit={}){
    val c=LocalContext.current
    var tab by remember(initial){mutableIntStateOf(if(Mind.draft!=null)2 else initial)}
    val scope=rememberCoroutineScope()
    var notes by remember{mutableStateOf(emptyList<Note19>())}
    var activity by remember{mutableStateOf(emptyList<HistoryEntry>())}
    var status by remember{mutableStateOf("")}
    var query by remember(tab){mutableStateOf("")}
    var edited by remember{mutableStateOf<Note19?>(null)}
    var removed by remember{mutableStateOf<Note19?>(null)}
    var journal by remember{mutableStateOf(false)}
    var past by remember{mutableStateOf(false)}
    var loaded by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    val version=Mind.revision
    fun run(f:()->Unit){
        if(busy || c.locked())return
        busy=true
        status=""
        scope.launch{
            try{withContext(Dispatchers.IO){f()}}
            catch(e:CancellationException){throw e}
            catch(e:Exception){status=if(e is IllegalArgumentException)e.message?:"Проверь запись." else "Операция не выполнена. Проверь журнал."}
            finally{busy=false}
        }
    }
    LaunchedEffect(version){
        runCatching{withContext(Dispatchers.IO){Mind.notes(c) to Mind.history(c,90)}}.onSuccess{
            notes=it.first
            activity=it.second
            loaded=true
        }.onFailure{status="Не удалось прочитать журнал."}
    }
    val sections=listOf("Состояние","Мысли","Проекты","Личность")
    val matches=remember(notes,tab,journal,past,query){
        notes.filter{n->(past || n.active()) && (n.text.contains(query,true) || n.kind.title.contains(query,true)) && when(tab){
            1->if(journal)n.kind!=Topic.CHANGE else n.kind in Mind.thoughts
            2->n.kind==Topic.PROJECT
            3->n.kind !in Mind.thoughts && n.kind !in setOf(Topic.PROJECT,Topic.STEP,Topic.CHANGE)
            else->false
        }}
    }
    Surface(color=Look.bg,modifier=Modifier.fillMaxSize()){
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(horizontal=14.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text("Jarvis",fontFamily=Look.family,fontWeight=FontWeight.Medium,fontSize=28.sp,modifier=Modifier.weight(1f))
                TextButton({Mind.visible=false}){Text("Закрыть")}
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.SpaceBetween){
                sections.forEachIndexed{i,title->
                    Column(Modifier.clickable{tab=i}.padding(horizontal=5.dp).height(42.dp),verticalArrangement=Arrangement.Center){
                        Text(title,fontSize=14.sp,color=if(tab==i)Look.ink else Dim)
                        Spacer(Modifier.height(6.dp))
                        Box(Modifier.width(20.dp).height(2.dp).background(if(tab==i)Look.ink else Look.bg))
                    }
                }
            }
            if(status.isNotBlank())Hint19(status)
            if(!loaded || busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            key(tab){
                LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(vertical=12.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                    if(tab==0)item{Status19(c,notes,::run)}
                    if(tab==3)item{Personality19(c,notes,::run)}
                    if(tab==2){
                        item{Hint19("Создай проект, добавь шаги и отметь, где Jarvis может помогать. Прогресс считается по завершённым шагам.")}
                        Mind.draft?.let{draft->
                            item{Tile19{
                                Heading19("Черновик из чата")
                                Text(draft.text)
                                Row{
                                    TextButton({run{
                                        require(Agency.get(c,Area.PROJECTS)>=2){"Полномочия изменились."}
                                        require(draft.link.isEmpty() || Mind.notes(c).any{it.id==draft.link && it.active()}){"Проект уже закрыт."}
                                        Mind.add(c,draft)
                                        Mind.draft=null
                                    }}){Text("Сохранить")}
                                    TextButton({Mind.draft=null}){Text("Отменить")}
                                }
                            }}
                        }
                    }
                    if(tab==1)item{
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            SelChip("Наблюдения",!journal){journal=false}
                            SelChip("Журнал",journal){journal=true}
                        }
                        if(journal)Fold("Расписание за 90 дней"){
                            Hint19("Последние 30 событий. Время отметки может отличаться от времени выполнения.")
                            activity.take(30).forEach{Hint19(historyLabel(it)+" · "+it.title.take(90))}
                            if(activity.isEmpty())Hint19("Событий пока нет.")
                        }
                    }
                    if(tab>0)item{
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                            Heading19(when(tab){1->if(journal)"Жизненный журнал" else "К обсуждению";2->"Проекты";else->"Память"})
                            Spacer(Modifier.weight(1f))
                            TextButton({edited=Note19(when(tab){1->Topic.LOOP;2->Topic.PROJECT;else->Topic.FACT},"")}){Text("+ Добавить")}
                        }
                        if(notes.isNotEmpty()){
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                OutlinedTextField(query,{query=it},singleLine=true,modifier=Modifier.weight(1f),placeholder={Text("Найти запись")})
                                TextButton({past=!past}){Text(if(past)"Только активные" else "С архивом")}
                            }
                        }
                    }
                    if(tab>0 && loaded && matches.isEmpty())item{Tile19{
                        Heading19(if(query.isNotBlank())"Совпадений нет" else when(tab){1->"Здесь пока тихо";2->"Первый проект";else->"Что важно запомнить?"})
                        Hint19(when(tab){1->"Скажи «Отложи тему выбора микрофона» или запусти обзор во вкладке «Состояние»."
                            2->"Попробуй «Создай проект Обновление студии»."
                            else->"Например, «Запомни факт, я работаю вечером». Любую запись можно исправить."})
                    }}
                    items(matches,key={it.id}){n->
                        Card19(n,notes,::run,{edited=it},{removed=it},discuss)
                    }
                }
            }
        }
    }
    edited?.let{n->
        Editor19(n,notes.firstOrNull{it.id==n.id},close={edited=null}){new->
            val old=notes.firstOrNull{it.id==new.id}
            run{if(old==null)Mind.add(c,new) else Mind.replace(c,old,new)}
            edited=null
        }
    }
    removed?.let{n->AlertDialog(onDismissRequest={removed=null},title={Text("Удалить запись?")},
        text={Text("Связанные шаги, выводы и результаты тоже будут удалены.")},
        confirmButton={TextButton({removed=null;run{Mind.replace(c,n,null)}}){Text("Удалить")}},
        dismissButton={TextButton({removed=null}){Text("Отмена")}})}
}

@Composable private fun Card19(n:Note19,all:List<Note19>,run:(()->Unit)->Unit,edit:(Note19)->Unit,remove:(Note19)->Unit,discuss:(String)->Unit){
    val c=LocalContext.current
    val linked=if(n.link.isNotEmpty())all.find{it.id==n.link} else null
    val steps=Mind.projectSteps(all,n)
    val done=steps.count{it.closed}
    var detail by remember{mutableStateOf(false)}
    fun update(next:Note19)=run{Mind.replace(c,n,next)}
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(3.dp)){
        if(n.kind==Topic.PROJECT){
            Feature(n.text,steps.firstOrNull{!it.closed}?.text?:(if(steps.isEmpty())"Добавь первый шаг" else "Все шаги завершены"),
                (if(n.closed)"Закрыт" else if(n.delegated)"С Jarvis" else "Мой проект")+" · выполнено "+done+" из "+steps.size,
                if(steps.isNotEmpty())done.toFloat()/steps.size else null,action={detail=!detail})
        }else Tile19{
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                Text(n.kind.title,color=Look.ink,fontSize=14.sp)
                Hint19(n.stamp()+if(n.active())"" else " · архив")
            }
            if(linked!=null)Hint19("К записи «"+linked.text.take(120)+"»")
            Text(n.text,fontSize=16.sp,lineHeight=22.sp)
            Hint19(n.source+if(n.shared)" · отмечено для ИИ" else "")
            if(n.kind==Topic.GUESS && n.active())TextButton({update(n.copy(kind=Topic.FACT,confidence=100,source="Подтверждено",expires=0,shared=false))}){Text("Подтвердить как факт")}
            if(n.active() && n.kind in setOf(Topic.OPINION,Topic.IDEA)){
                Row{TextButton({run{Mind.feedback(c,n,true)}}){Text("Полезно")}
                    TextButton({run{Mind.feedback(c,n,false)}}){Text("Не подошло")}}
            }
            if(n.kind==Topic.DECISION){
                all.filter{it.link==n.id && it.kind==Topic.RESULT}.forEach{Hint19("Итог · "+it.text)}
                TextButton({edit(Note19(Topic.RESULT,"",link=n.id))}){Text("Добавить итог")}
            }
        }
        if(n.kind==Topic.PROJECT && !n.closed){
            for(step in steps){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Checkbox(step.closed,{v->run{Mind.replace(c,step,step.copy(closed=v))}})
                    Text(step.text,Modifier.weight(1f).clickable{edit(step)},color=if(step.closed)Dim else Look.ink)
                    TextButton({remove(step)}){Text("Убрать")}
                }
            }
            TextButton({edit(Note19(Topic.STEP,"",link=n.id))}){Text("+ Шаг")}
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
            TextButton({detail=!detail}){Text(if(detail)"Свернуть" else "Подробнее")}
            if(n.active())TextButton({discuss(Mind.discussion(n,steps))}){Text("В черновик чата →")}
        }
        if(detail){
            Hint19("Уверенность · "+n.confidence+" из 100. Актуальность · "+n.weight(System.currentTimeMillis())+" из 100. Оценки условные.")
            if(n.kind==Topic.PROJECT && n.active()){
                SwitchRow("Поручить Jarvis","Учитывать проект в обзорах в пределах полномочий.",n.delegated){update(n.copy(delegated=it))}
            }
            if(n.active())SwitchRow("Доступно модели","Передавать, только если включена передача журнала и у модели есть разрешение.",n.shared){
                update(n.copy(shared=it))
            }
            Row(Modifier.horizontalScroll(rememberScrollState())){
                TextButton({edit(n)}){Text("Править")}
                if(n.expires==0L || n.active())TextButton({update(n.copy(closed=!n.closed,shared=false,delegated=false))}){Text(if(n.closed)"Вернуть" else "Закрыть")}
                TextButton({remove(n)}){Text("Удалить")}
            }
        }
    }
}

@Composable private fun Editor19(note:Note19,old:Note19?,close:()->Unit,save:(Note19)->Unit){
    var body by remember(note){mutableStateOf(note.text)}
    var kind by remember(note){mutableStateOf(note.kind)}
    val fixed=old!=null || kind in listOf(Topic.STEP,Topic.PROJECT,Topic.RESULT)
    AlertDialog(onDismissRequest=close,title={Text(if(old==null)kind.title else "Изменить запись")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
            if(!fixed)Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                for(k in listOf(Topic.FACT,Topic.VIEW,Topic.INTENT,Topic.LOOP,Topic.PROMISE,Topic.INTEREST,Topic.DECISION,Topic.JOKE,Topic.TALK,Topic.TEMP))
                    SelChip(k.title,k==kind){kind=k}
            }
            OutlinedTextField(body,{if(it.length<=900)body=it},label={Text("Текст")},minLines=2,maxLines=8,modifier=Modifier.fillMaxWidth())
            if(Knowledge.sensitive(body))Hint19("Похоже на секретные данные. Убери их из текста.")
            if(kind==Topic.TEMP)Hint19("Запись действует сутки.")
            if(old?.shared==true)Hint19("После изменения отметку для передачи нужно поставить заново.")
        }
    },confirmButton={TextButton({save(note.copy(kind=kind,text=body.trim(),source="Вручную",shared=false,
        expires=if(kind==Topic.TEMP)System.currentTimeMillis()+86400000L else note.expires))},
        enabled=body.isNotBlank() && !Knowledge.sensitive(body)){Text("Сохранить")}},
        dismissButton={TextButton(close){Text("Отмена")}})
}
