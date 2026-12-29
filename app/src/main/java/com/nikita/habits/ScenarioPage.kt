package com.nikita.habits

import android.Manifest
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay

private fun Context.hint(s:String){Toast.makeText(this,s,Toast.LENGTH_SHORT).show()}
@Composable private fun Note(text:String){Text(text,color=Dim,fontSize=13.sp,lineHeight=18.sp)}
@Composable private fun Label(text:String){Text(text,fontFamily=Mono,color=Look.ink,fontSize=13.sp)}
@Composable private fun Panel(content:@Composable ColumnScope.()->Unit){
    Column(Modifier.fillMaxWidth().tile().padding(horizontal=14.dp,vertical=12.dp),
        verticalArrangement=Arrangement.spacedBy(7.dp),content=content)
}
@Composable private fun Field(label:String,s:String,max:Int=400,on:(String)->Unit){
    OutlinedTextField(s,{on(it.take(max))},Modifier.fillMaxWidth(),label={Text(label)},singleLine=max<200,shape=Look.shape)
}
@Composable private fun Options(title:String,options:List<String>,current:Int,on:(Int)->Unit){
    var open by remember{mutableStateOf(false)}
    OutlinedButton({open=true},Modifier.fillMaxWidth(),shape=Look.shape){
        Text(title+options.getOrNull(current).orEmpty(),Modifier.weight(1f))
        Text(" ▾")
    }
    if(open)AlertDialog(onDismissRequest={open=false},text={
        LazyColumn{items(options.size){i->PermRow((if(i==current)"✓  " else "")+options[i]){open=false;on(i)}}}
    },confirmButton={TextButton({open=false}){Text("Закрыть")}})
}
@Composable private fun AppPick(pkg:String,on:(String)->Unit){
    val c=LocalContext.current
    var open by remember{mutableStateOf(false)}
    OutlinedButton({open=true},Modifier.fillMaxWidth()){
        Text(if(pkg.isBlank())"Выбрать приложение" else Phone.label(c,pkg)+"  ▾")
    }
    if(open){
        var query by remember{mutableStateOf("")}
        val apps=remember{Phone.apps(c)}
        AlertDialog(onDismissRequest={open=false},title={Field("Найти приложение",query,60){query=it}},text={
            LazyColumn{
                items(apps.filter{it.second.contains(query,true) || it.first.contains(query,true)}){(p,n)->
                    Column(Modifier.fillMaxWidth().clickable{open=false;on(p)}.padding(vertical=10.dp)){
                        Text(n);Note(p)
                    }
                }
            }
        },confirmButton={TextButton({open=false}){Text("Закрыть")}})
    }
}
@Composable internal fun ScenarioPage(pad:PaddingValues){
    val c=LocalContext.current
    val owner=LocalLifecycleOwner.current
    var tab by rememberSaveable{mutableIntStateOf(0)}
    var edit by remember{mutableStateOf<Rule?>(null)}
    var tick by remember{mutableIntStateOf(0)}
    DisposableEffect(owner){
        val o=LifecycleEventObserver{_,ev->if(ev==Lifecycle.Event.ON_RESUME){Engine.prune();tick++}}
        owner.lifecycle.addObserver(o)
        onDispose{owner.lifecycle.removeObserver(o)}
    }
    val rules=remember(Engine.revision,tick){Rules.all(c)}
    val level=remember(Engine.revision,tick){Engine.level(c)}
    LaunchedEffect(Engine.openCount){
        if(Engine.openCount>0 && (Engine.draft!=null || Engine.requests.isNotEmpty() || Alerts.reply!=null))tab=0
    }
    LaunchedEffect(tab,Engine.requests.size,Engine.draft,Alerts.reply){
        if(tab==0)Engine.cancelNotice(c)
    }
    val editing=edit
    if(editing!=null){
        key(editing.id){RuleEditor(pad,editing,rules.any{it.id==editing.id}){saved->
            if(Engine.draft?.id==editing.id && saved)Engine.draft=null
            edit=null
            if(saved)tab=0
        }}
        return
    }
    LaunchedEffect(Engine.requests.size,Alerts.reply){
        while(Engine.requests.isNotEmpty() || Alerts.reply!=null){delay(5000);Engine.prune()}
    }
    Column(Modifier.padding(pad).padding(horizontal=16.dp)){
        Row(verticalAlignment=Alignment.CenterVertically){
            Text("Сценарии",fontSize=28.sp,modifier=Modifier.weight(1f))
            TextButton({edit=Rule()}){Text("+ Создать")}
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
            listOf("Мои","Готовые","Действия","История").forEachIndexed{i,n->
                Text(n,Modifier.background(if(tab==i)Look.ink else Look.bg,Look.shape).clickable{tab=i}
                    .padding(horizontal=9.dp,vertical=11.dp),fontSize=13.sp,color=if(tab==i)Look.bg else Look.ink)
            }
        }
        key(tab){
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical=12.dp),
                verticalArrangement=Arrangement.spacedBy(12.dp)){
                if(tab==0){
                    Proposals{edit=it}
                    if(rules.isEmpty()){
                        Feature("С чего начать?","Выбери готовый сценарий и измени его под себя.","КОГДА  →  ЕСЛИ  →  ТОГДА",null,action={tab=1})
                        Label("Попробуй с Jarvis")
                        Text("«Когда я подключаю наушники после шести вечера, включай музыку и рассказывай, какие дела остались»",fontSize=18.sp)
                        Note("Jarvis подготовит черновик. Ты проверишь шаги и решишь, когда их запускать.")
                        OutlinedButton({tab=1},Modifier.fillMaxWidth()){Text("Посмотреть шаблоны  →")}
                    }else{
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Text("Включено "+rules.count{it.enabled}+" из "+rules.size,Modifier.weight(1f))
                            TextButton({tab=2}){Text("Уровень "+level+"  ›")}
                        }
                        if(level==0)Note("Запуски выключены. Выбери уровень во вкладке «Действия».")
                        if(rules.any{it.enabled && it.trigger.monitor})Sensors(rules,level)
                        for(r in rules)key(r.id){
                            Panel{
                                SwitchRow(r.name,r.caption(),r.enabled){Rules.save(c,r.copy(enabled=it))?.let{c.hint(it)}}
                                Label(if(!r.enabled || level==0)"Выключено" else if(r.auto && level>=3)"Автоматически · с ограничениями" else if(level==1)"Предложение" else "С подтверждением")
                                Text(r.steps.joinToString("  →  "){it.act.label},fontSize=15.sp)
                                Row{
                                    TextButton({edit=r}){Text("Изменить")}
                                    TextButton({c.hint(Engine.request(c,r,manual=true))},enabled=r.enabled && level>0){Text("Запустить")}
                                }
                            }
                        }
                        Note("Кнопка «Запустить» выполняет действия сейчас, без проверки условий. Чувствительные действия требуют подтверждения.")
                    }
                }else if(tab==1){
                    Note("Выбери карточку. Пока ты не сохранишь сценарий, он не запустится.")
                    val templates=remember{Rules.templates()}
                    templates.forEach{r->
                        Feature(r.name,r.steps.joinToString("  →  "){it.act.label},r.caption(),null,action={edit=r.copy(id=java.util.UUID.randomUUID().toString())})
                    }
                }else if(tab==2)DeviceControls(level,rules,tick)
                else{
                    val history=remember(Engine.revision){Engine.history(c)}
                    if(history.isEmpty())Note("Здесь будут запуски и причины пропусков. Текст сообщений в историю не попадает.")
                    else{
                        TextButton({Engine.clearHistory(c)}){Text("Очистить историю")}
                        history.forEach{
                            Label(it.substringBefore('\n'));Text(it.substringAfter('\n'),fontSize=15.sp);HorizontalDivider(color=Line)
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable private fun Proposals(edit:(Rule)->Unit){
    val c=LocalContext.current
    Engine.draft?.let{r->Panel{
        Label("Черновик Jarvis");Text(r.name,fontSize=20.sp);Note(r.caption())
        Row{
            Button({edit(r)}){Text("Проверить")}
            TextButton({Engine.draft=null}){Text("Отмена")}
        }
    }}
    Alerts.reply?.let{d->Panel{
        Label("Личный ответ · "+Phone.label(c,d.pkg));Text(d.title,fontSize=18.sp)
        Text(d.text)
        Row{
            Button({c.hint(Alerts.send(c,d))}){Text("Отправить ответ")}
            TextButton({Alerts.reply=null}){Text("Отмена")}
        }
    }}
    Engine.requests.toList().forEach{p->key(p.created,p.rule.id){Panel{
        val idea=Engine.level(c)==1
        Label(if(idea)"Предложение" else "Подтверждение · 5 минут")
        Text(p.rule.name,fontSize=20.sp)
        for(s in p.rule.steps.drop(p.index).takeWhile{it.act!=Act.WAIT}){
            Text(s.display())
            if(s.act==Act.AI)Note("Этот текст получит выбранная модель.")
            if(s.act==Act.BRIGHT)Note("Автоматическая яркость будет выключена.")
        }
        if(p.rule.steps.drop(p.index).any{it.act==Act.WAIT})
            Note("Дальше · "+p.rule.steps.drop(p.index).dropWhile{it.act!=Act.WAIT}.joinToString(" → "){it.display()})
        Row{
            if(!idea || p.manual)Button({c.hint(Engine.approve(c,p,true))}){Text("Подтвердить")}
            else if(!p.direct)TextButton({edit(p.rule)}){Text("Посмотреть")}
            TextButton({Engine.approve(c,p,false)}){Text(if(idea)"Закрыть" else "Отмена")}
        }
        if(idea && !p.manual)Note("Для запуска вручную закрой предложение и воспользуйся кнопкой запуска или вкладкой «Действия».")
    }}}
    if(Engine.result.isNotBlank())Panel{
        Label("Ответ модели");Text(Engine.result);TextButton({Engine.result=""}){Text("Закрыть")}
    }
}

@Composable internal fun RuleEditor(pad:PaddingValues,initial:Rule,existing:Boolean,close:(Boolean)->Unit){
    val c=LocalContext.current
    var r by remember{mutableStateOf(initial)}
    var delete by remember{mutableStateOf(false)}
    var discard by remember{mutableStateOf(false)}
    fun back(){if(r!=initial)discard=true else close(false)}
    BackHandler{back()}
    if(delete || discard)AlertDialog(onDismissRequest={delete=false;discard=false},
        title={Text(if(delete)"Удалить сценарий?" else "Выйти без сохранения?")},
        confirmButton={TextButton({if(delete)Rules.save(c,r,true);close(delete)}){Text(if(delete)"Удалить" else "Выйти")}},
        dismissButton={TextButton({delete=false;discard=false}){Text("Остаться")}})
    Column(Modifier.padding(pad).padding(horizontal=16.dp).imePadding()){
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
            TextButton({back()}){Text("‹  Назад")}
            Button({
                val error=Rules.save(c,r.copy(name=r.name.trim()))
                if(error!=null)c.hint(error) else{c.hint("Сценарий сохранён");close(true)}
            }){Text("Сохранить")}
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical=10.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
            Field("Название",r.name,56){r=r.copy(name=it)}
            Panel{
                Label("01    КОГДА")
                Options("",Trigger.entries.map{it.label},r.trigger.ordinal){val t=Trigger.entries[it];r=r.copy(trigger=t,arg=t.default)}
                when(r.trigger){
                    Trigger.VOICE->Field("Фраза без «Джарвис»",r.arg,150){r=r.copy(arg=it)}
                    Trigger.START,Trigger.END->Field("Часть названия или любое",r.arg,150){r=r.copy(arg=it)}
                    Trigger.TIME->TimeButton("В",r.arg){r=r.copy(arg=it)}
                    Trigger.LOW->Field("Порог, %",r.arg,3){r=r.copy(arg=it)}
                    Trigger.OPEN,Trigger.ALERT->AppPick(r.arg){r=r.copy(arg=it)}
                    else->Unit
                }
                if(r.trigger.monitor)Note(if(r.trigger==Trigger.OPEN)"Нужны датчики и доступ к статистике приложений." else "После сохранения включи датчики во вкладке «Мои».")
                if(r.trigger==Trigger.ALERT)Note("Разреши это приложение в «Действия → Уведомления».")
            }
            Panel{
                Label("02    ЕСЛИ")
                Fold(if(r.from==r.until && r.days==127)"Любое время" else r.from+" – "+r.until+" · дни"){
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                        TimeButton("С",r.from){r=r.copy(from=it)}
                        TimeButton("До",r.until){r=r.copy(until=it)}
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState())){
                        listOf("Пн","Вт","Ср","Чт","Пт","Сб","Вс").forEachIndexed{i,n->
                            val mask=1 shl i
                            Text(n,Modifier.background(if(r.days and mask!=0)Look.ink else Look.bg,Look.shape)
                                .clickable{r=r.copy(days=r.days xor mask)}.padding(9.dp),color=if(r.days and mask==0)Look.ink else Look.bg,fontSize=13.sp)
                        }
                    }
                    Note("Равные часы означают весь день. Ночной интервал относится ко дню начала.")
                }
                Fold("Состояние телефона и дела"){
                    val choices=listOf("любое","да","нет")
                    Options("Наушники · ",choices,r.headset){r=r.copy(headset=it)}
                    Options("На зарядке · ",choices,r.charging){r=r.copy(charging=it)}
                    Options("Заблокирован · ",choices,r.lock){r=r.copy(lock=it)}
                    Options("Режим · ",listOf("любой")+Mode.entries.map{it.label},Mode.entries.indexOfFirst{it.name==r.mode}+1){
                        r=r.copy(mode=Mode.entries.getOrNull(it-1)?.name.orEmpty())
                    }
                    SwitchRow("Есть задачи","Среди всех открытых задач",r.tasks){r=r.copy(tasks=it)}
                    val places=(listOf("")+Places.names(c)+r.place).distinct()
                    Options("Место · ",places.map{it.ifBlank{"любое"}},places.indexOf(r.place)){r=r.copy(place=places[it])}
                    Note("Места добавляются во вкладке «Действия». Без свежих координат правило с местом пропускается.")
                }
            }
            Label("03    ТОГДА")
            r.steps.forEachIndexed{i,s->key(i,s.act){
                Panel{
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Label("Шаг "+(i+1))
                        Spacer(Modifier.weight(1f))
                        if(i>0)TextButton({r=r.copy(steps=r.steps.toMutableList().apply{add(i-1,removeAt(i))})}){Text("↑ Выше")}
                        if(r.steps.size>1)TextButton({r=r.copy(steps=r.steps.filterIndexed{j,_->j!=i})}){Text("Убрать")}
                    }
                    StepInput(s){next->r=r.copy(steps=r.steps.toMutableList().apply{set(i,next)})}
                }
            }}
            if(r.steps.size<12)OutlinedButton({r=r.copy(steps=r.steps+Step(Act.SAY))},Modifier.fillMaxWidth()){Text("+ Ещё действие")}
            if(r.steps.any{it.act.spoken})Note("Для озвучки включи голос и фоновый режим Jarvis. Учитываются тихие часы и настройка наушников.")
            SwitchRow("Включён","Выключение отменит ожидающие шаги",r.enabled){r=r.copy(enabled=it)}
            SwitchRow("Автозапуск","С уровня 3. Чувствительные шаги всё равно требуют подтверждения.",r.auto){r=r.copy(auto=it)}
            if(r.steps.any{it.act==Act.FOCUS})SwitchRow("Привязать к занятию","Вернуть режим при остановке фокуса. На уровне 4 таймер подстроится под конец текущего события.",r.adaptive){r=r.copy(adaptive=it)}
            Fold("Защита от повторов"){
                Text("Повторять не чаще чем раз в "+r.cooldown+" мин")
                ArtSlider(r.cooldown.toFloat(),{r=r.copy(cooldown=it.toInt())},0f..180f)
                Note("Ноль оставляет защиту от случайного дубля в течение трёх секунд.")
            }
            if(existing)TextButton({delete=true}){Text("Удалить сценарий")}
            Spacer(Modifier.height(32.dp))
        }
    }
}
@Composable private fun StepInput(s:Step,direct:Boolean=false,on:(Step)->Unit){
    val actions=if(direct)Act.entries.filter{it.system} else Act.entries
    Options("",actions.map{it.label},actions.indexOf(s.act)){on(Step(actions[it]))}
    when(s.act){
        Act.OPEN->AppPick(s.value){on(s.copy(value=it))}
        Act.MODE->Options("",Mode.entries.map{it.label},Mode.valueOf(s.value).ordinal){on(s.copy(value=Mode.entries[it].name))}
        Act.LIGHT,Act.DND->Options("",listOf("Включить","Выключить"),if(s.value=="on")0 else 1){on(s.copy(value=if(it==0)"on" else "off"))}
        Act.BRIGHT,Act.VOLUME->{
            Text(s.value+" %")
            ArtSlider(s.value.toFloat(),{on(s.copy(value=it.toInt().toString()))},0f..100f)
        }
        Act.ALARM->TimeButton("В",s.value){on(s.copy(value=it))}
        Act.DIAL,Act.SMS->Field("Номер с кодом страны",s.value,16){on(s.copy(value=it))}
        Act.SAY,Act.TASK,Act.AI->Field(if(s.act==Act.TASK)"Название задачи" else "Текст",s.value){on(s.copy(value=it))}
        Act.WAIT,Act.TIMER,Act.FOCUS,Act.REMIND->Field("Минуты · 1–1440",s.value,4){on(s.copy(value=it))}
        else->Unit
    }
    if(s.act==Act.REMIND || s.act==Act.SMS)Field("Текст",s.note){on(s.copy(note=it))}
    if(s.act==Act.AI)Note("Только этот запрос передаётся модели после подтверждения. Ответ не запускает команды.")
    if(s.act==Act.SMS || s.act==Act.DIAL)Note("Откроется системное приложение. Отправка или звонок вручную.")
}

@Composable private fun Sensors(rules:List<Rule>,level:Int){
    val c=LocalContext.current
    val enabled=ScenarioMonitor.running
    val needed=rules.any{it.enabled && it.trigger.monitor}
    SwitchRow("Датчики",if(enabled)"Включены до остановки службы" else "Наушники, питание и запуск приложений. Без микрофона.",enabled){
        if(!it)c.stopService(Intent(c,ScenarioMonitor::class.java))
        else if(!needed || level==0)c.hint("Включи сценарий с датчиком и уровень от 1")
        else runCatching{c.startForegroundService(Intent(c,ScenarioMonitor::class.java))}.onFailure{c.hint("Система ограничила запуск")}
    }
    if(rules.any{it.enabled && it.trigger==Trigger.OPEN} && !ScreenTime.hasAccess(c))
        TextButton({Phone.open(c,Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))}){Text("Разрешить статистику приложений")}
}

@Composable private fun DeviceControls(level:Int,rules:List<Rule>,tick:Int){
    val c=LocalContext.current
    val p=device(c)
    val perm=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){res->
        c.hint(if(res.values.any{it})"Доступ обновлён" else "Без доступа эта функция ограничена")
    }
    val levels=listOf("Выключено","Только предлагать","После подтверждения","Автозапуск","Адаптивный")
    val explain=listOf("Сценарии и новые команды устройства выключены.",
        "Показывать предложение. Для запуска используй кнопки вручную.",
        "Перед запуском проверь шаги во вкладке «Мои».",
        "Самостоятельно выполнять прямые команды и правила с разрешённым автозапуском.",
        "Дополнительно подстраивать фокус под занятие и переключать разрешённые правила голосом.")
    Panel{
        Label("САМОСТОЯТЕЛЬНОСТЬ")
        Text(levels[level],fontSize=22.sp,fontWeight=FontWeight.Medium)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            for(i in 0..4)Box(Modifier.weight(1f).background(if(level==i)Look.ink else Look.bg,Look.shape)
                .clickable{if(level!=i)Engine.level(c,i)}.padding(vertical=11.dp),contentAlignment=Alignment.Center){
                Text(i.toString(),color=if(level==i)Look.bg else Look.ink)
            }
        }
        Note(explain[level])
        Note("Смена уровня сбросит предложения и паузы. Модель, яркость, «Не беспокоить», будильники, таймеры и связь всегда требуют подтверждения.")
    }
    Sensors(rules,level)
    Fold("Выполнить действие"){
        var s by remember{mutableStateOf(Step(Act.VOLUME))}
        StepInput(s,true){s=it}
        Button({c.hint(SceneVoice.submit(c,s,true))},Modifier.fillMaxWidth(),enabled=level>0){Text("Выполнить")}
    }
    Fold("Приложения и псевдонимы"){
        var pkg by rememberSaveable{mutableStateOf("")}
        AppPick(pkg){pkg=it}
        if(pkg.isNotEmpty()){
            var aliases by remember(pkg){mutableStateOf(Phone.aliases(c,pkg))}
            Field("Псевдонимы через запятую",aliases,120){aliases=it}
            TextButton({
                p.edit().putString("alias."+pkg,aliases.trim()).apply()
                c.hint("Сохранено")
            }){Text("Сохранить имена")}
        }
        Note("Назови Telegram «телега, телегу». Скажи «открой телегу». Если имя подходит нескольким приложениям, Jarvis попросит уточнение.")
    }
    Fold("Уведомления и ответы"){AlertControls()}
    Fold("Места"){
        var name by remember{mutableStateOf("")}
        var radius by remember{mutableIntStateOf(500)}
        var names by remember{mutableStateOf(Places.names(c))}
        Note("На устройстве сохраняется метка с координатами. Берём известную системе позицию не старше 5 минут. В фоне она может быть недоступна.")
        TextButton({perm.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION,Manifest.permission.ACCESS_FINE_LOCATION))}){Text("Разрешить при использовании")}
        Field("Название места",name,48){name=it}
        Text("Радиус · "+radius+" м")
        ArtSlider(radius.toFloat(),{radius=(it.toInt()/50)*50},100f..2000f)
        Button({c.hint(Places.save(c,name.trim(),radius));names=Places.names(c)}){Text("Запомнить здесь")}
        names.forEach{n->Row(verticalAlignment=Alignment.CenterVertically){
            Text(n,Modifier.weight(1f))
            TextButton({p.edit().remove("place."+n).apply();names=Places.names(c)}){Text("Удалить")}
        }}
    }
    Fold("Системный помощник"){
        Note("Если прошивка поддерживает выбор помощника, назначь Jarvis. Системный жест откроет запрос на голосовой диалог.")
        PermRow("Выбрать помощника Android"){
            val role=if(Build.VERSION.SDK_INT>=29)runCatching{
                val m=c.getSystemService(RoleManager::class.java)
                if(m.isRoleAvailable(RoleManager.ROLE_ASSISTANT) && !m.isRoleHeld(RoleManager.ROLE_ASSISTANT))
                    m.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT) else null
            }.getOrNull() else null
            if((role==null || !Phone.open(c,role)) && !Phone.open(c,Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)))
                Phone.open(c,Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        }
    }
    Fold("Доступы Android"){
        fun settings(action:String,uri:Boolean=false){
            val i=Intent(action)
            if(uri)i.data=Uri.parse("package:"+c.packageName)
            if(!Phone.open(c,i))c.hint("Открой системные настройки вручную")
        }
        Note("Выдавай доступ только для выбранных действий.")
        PermRow("Фонарик · камера"){perm.launch(arrayOf(Manifest.permission.CAMERA))}
        if(Build.VERSION.SDK_INT>=33)PermRow("Показывать предложения"){perm.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))}
        key(tick){
            PermRow("Яркость"+if(Settings.System.canWrite(c))"  ✓" else ""){settings(Settings.ACTION_MANAGE_WRITE_SETTINGS,true)}
            PermRow("Не беспокоить"+if(c.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted)"  ✓" else ""){
                settings(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)}
            PermRow("Статистика приложений"+if(ScreenTime.hasAccess(c))"  ✓" else ""){settings(Settings.ACTION_USAGE_ACCESS_SETTINGS)}
            if(Build.VERSION.SDK_INT>=31)PermRow("Точные сигналы"){settings(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,true)}
        }
        PermRow("Служба уведомлений"){settings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)}
    }
}

@Composable private fun AlertControls(){
    val c=LocalContext.current
    val p=device(c)
    var selected by remember{mutableStateOf(Alerts.chosen(c).toSet())}
    var priority by remember{mutableStateOf(p.getStringSet("priority",emptySet()).orEmpty().toSet())}
    var read by remember{mutableStateOf(p.getBoolean("read",false))}
    var important by remember{mutableStateOf(p.getBoolean("importantOnly",false))}
    var pkg by remember{mutableStateOf("")}
    var summary by remember{mutableStateOf("")}
    Note("Пустой список оставляет только общую сводку по количеству. Для сценариев, чтения и ответов выбери доверенные приложения. Фильтр банков и кодов может ошибаться.")
    PermRow(if(LocalAlerts.service==null)"Дать доступ к уведомлениям" else "Доступ включён  ✓"){Phone.open(c,Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))}
    AppPick(pkg){
        if(Alerts.allowed(it,Phone.label(c,it))){
            pkg=it
            selected=selected+it
            p.edit().putStringSet("allowed",selected).apply()
        }else c.hint("Финансовые приложения и коды исключены")
    }
    selected.forEach{app->Row(verticalAlignment=Alignment.CenterVertically){
        Text(Phone.label(c,app),Modifier.weight(1f))
        TextButton({
            priority=if(app in priority)priority-app else priority+app
            p.edit().putStringSet("priority",priority).apply()
        }){Text(if(app in priority)"★ Важно" else "☆ Важно")}
        TextButton({
            selected=selected-app
            priority=priority-app
            p.edit().putStringSet("allowed",selected).putStringSet("priority",priority).apply()
            if(pkg==app)pkg=""
            if(Alerts.reply?.pkg==app)Alerts.reply=null
            Speaker.stop()
        }){Text("Убрать")}
    }}
    SwitchRow("Читать сообщения","Только в фоновом режиме, при разблокировке и подключённых наушниках. Используется системная озвучка.",read){
        read=it;p.edit().putBoolean("read",it).apply();if(!it)Speaker.stop()
    }
    if(read)SwitchRow("Только важные","По звёздочкам выше",important){important=it;p.edit().putBoolean("importantOnly",it).apply()}
    Row{
        TextButton({summary=Alerts.summary(c)}){Text("Сводка")}
        TextButton({summary=Alerts.summary(c,true)}){Text("Важные")}
    }
    if(summary.isNotEmpty())Text(summary)
    Note("«Ответь в телегу текст буду через час». Нужен один активный диалог с быстрым ответом. Проверь имя и нажми «Отправить ответ» во вкладке «Мои».")
}
