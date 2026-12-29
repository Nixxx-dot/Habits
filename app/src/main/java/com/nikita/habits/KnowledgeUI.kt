package com.nikita.habits

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*

@Composable internal fun LibraryWindow(){
    if(!Knowledge.show)return
    val c=LocalContext.current
    val scope=rememberCoroutineScope()
    val disk=Knowledge.settings(c)
    var query by remember{mutableStateOf("")}
    var expandedQuery by remember{mutableStateOf("")}
    var kind by remember{mutableStateOf<Kind?>(null)}
    var loaded by remember{mutableStateOf(false)}
    var entries by remember{mutableStateOf(emptyList<Fact>())}
    var journal by remember{mutableStateOf(emptyList<Fact>())}
    var selected by remember{mutableStateOf<Fact?>(null)}
    var editing by remember{mutableStateOf<Fact?>(null)}
    var pending by remember{mutableStateOf<Fact?>(null)}
    var busy by remember{mutableStateOf(false)}
    var warning by remember{mutableStateOf("")}
    var archive by remember{mutableStateOf(disk.getBoolean("archive",false))}
    var askArchive by remember{mutableStateOf(false)}
    var sharing by remember{mutableStateOf(disk.getBoolean("sharing",false))}
    var discard by remember{mutableStateOf(false)}
    var results by remember{mutableStateOf(emptyList<Hit>())}
    var searching by remember{mutableStateOf(false)}
    var changed by remember{mutableStateOf(false)}
    fun runJob(job:suspend ()->Unit){
        if(busy)return
        busy=true
        warning=""
        scope.launch{
            try{job()}catch(e:CancellationException){throw e}
            catch(e:Exception){warning=(if(e is IllegalArgumentException || e is ImportIssue)e.message else null)?:"Не получилось прочитать или сохранить данные. Проверь файл и свободное место."}
            finally{busy=false}
        }
    }
    fun exit(){
        if(busy)return
        if(editing!=null){
            if(changed)discard=true else editing=null
        }else if(selected!=null)selected=null else{Knowledge.show=false;Knowledge.openId=null}
    }
    LaunchedEffect(Knowledge.revision,archive){
        runCatching{withContext(Dispatchers.IO){Knowledge.all(c) to Knowledge.archive(c)}}.onSuccess{(facts,history)->
            entries=facts;journal=history
            if(!loaded){
                selected=(facts+history).find{it.id==Knowledge.openId}
                if(Knowledge.openId!=null && selected==null)warning="Эта запись больше не доступна."
            }
            loaded=true
        }.onFailure{warning="Ошибка чтения базы. Восстанови свою копию."}
    }
    LaunchedEffect(entries,journal,query,expandedQuery,kind){
        searching=true
        if(query.isNotBlank())delay(180)
        results=withContext(Dispatchers.Default){
            val rows=(entries+journal).distinctBy{it.id}.filter{kind==null || it.kind==kind}
            Knowledge.search(rows,expandedQuery.ifBlank{query},rows.size)
        }
        searching=false
    }
    val launcher=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null)runJob{editing=withContext(Dispatchers.IO){Knowledge.read(c,uri)};changed=false}
    }
    Dialog(onDismissRequest={exit()},properties=DialogProperties(usePlatformDefaultWidth=false,dismissOnClickOutside=false)){
        Surface(color=Look.bg,modifier=Modifier.fillMaxSize()){
            Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(horizontal=16.dp)){
                val current=selected
                val draft=editing
                Row(verticalAlignment=Alignment.CenterVertically){
                    TextButton({exit()}){Text(if(draft!=null || current!=null)"‹ Назад" else "Закрыть")}
                    Spacer(Modifier.weight(1f))
                    if(draft!=null)Button({
                        runJob{
                            val item=draft.copy(title=draft.title.trim(),body=draft.body.trim(),share=draft.share && !Knowledge.sensitive(draft.title) && !Knowledge.sensitive(draft.body))
                            val old=entries.find{it.id==item.id}
                            withContext(Dispatchers.IO){Knowledge.save(c,item,old)}
                            editing=null;selected=item;changed=false
                        }
                    },enabled=!busy && draft.title.isNotBlank() && draft.body.isNotBlank()){Text("Сохранить")}
                    else if(current==null){
                        TextButton({launcher.launch(arrayOf("application/pdf","text/*","application/octet-stream"))},enabled=!busy){Text("Из файла")}
                        Button({editing=Fact("","");changed=false},enabled=!busy){Text("+ Запись")}
                    }else TextButton({
                        editing=if(current in journal)current.copy(id=java.util.UUID.randomUUID().toString(),source="Сохранено из чата") else current
                        changed=false
                    }){Text(if(current in journal)"Сохранить копию" else "Изменить")}
                }
                if(busy || searching)LinearProgressIndicator(Modifier.fillMaxWidth())
                if(warning.isNotBlank())Text(warning,Modifier.padding(vertical=8.dp),color=Look.ink)
                if(draft!=null){
                    FactForm(draft,entries){editing=it;changed=true}
                }else if(current!=null){
                    val pages=remember(current.body){current.body.chunked(2800)}
                    LazyColumn(state=key(current.id){androidx.compose.foundation.lazy.rememberLazyListState()},verticalArrangement=Arrangement.spacedBy(12.dp)){
                        item{
                            Text(current.kind.label+"  ·  "+current.label(),fontFamily=Mono,color=Dim,fontSize=12.sp)
                            Text(current.title,fontSize=24.sp)
                            Text(if(sharing && current.share)"По запросу доступно модели" else "Только на телефоне",fontSize=13.sp,color=Look.ink)
                            if(current.tags.isNotBlank())Text(current.tags,color=Dim)
                        }
                        if(current.kind==Kind.LINK){
                            val url=Regex("""https?://\S+""",RegexOption.IGNORE_CASE).find(current.body)?.value
                            if(url!=null)item{TextButton({Phone.open(c,Intent(Intent.ACTION_VIEW,Uri.parse(url)))}){Text("Открыть ссылку ↗")}}
                        }
                        items(pages){part->SelectionContainer{Text(part,lineHeight=23.sp)}}
                        val related=Knowledge.linked(c,current)
                        if(related.isNotEmpty())item{Text("Связанные записи",color=Look.ink)}
                        items(related){other->PermRow(other.title){selected=other}}
                        val tasks=ItemRepository.get(c).all().filter{"item:"+it.id in current.links}
                        items(tasks){x->Text(x.title+"  ·  "+(x.date?:"без даты"),color=Look.ink)}
                        if(current in entries)item{TextButton({pending=current}){Text("Удалить запись")}}
                        item{Spacer(Modifier.height(32.dp))}
                    }
                }else{
                    Text("База знаний",fontSize=27.sp)
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(query,{query=it.take(240);expandedQuery=""},Modifier.fillMaxWidth(),
                        singleLine=true,shape=Look.shape,placeholder={Text("Найти мысль, человека, тему…")})
                    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        (listOf<Kind?>(null)+Kind.entries).forEach{v->FilterChip(kind==v,{kind=v},{Text(v?.label?:"Все")})}
                    }
                    key(query,kind){
                        LazyColumn(verticalArrangement=Arrangement.spacedBy(10.dp)){
                            if(query.isBlank())item{
                                Fold("Память и приватность"){
                                    SwitchRow("Контекст для модели","Только отмеченные записи. До трёх отрывков на вопрос, без вложений.",sharing){
                                        sharing=it;disk.edit().putBoolean("sharing",it).apply()
                                    }
                                    SwitchRow("Хранить мои реплики","До 400 реплик на телефоне для поиска по датам. Без ответов Jarvis и резервного копирования. Фильтр личных данных может ошибаться.",archive){
                                        if(!it)askArchive=true
                                        else if(!ChatStore(c).enabled)warning="Сначала включи «Диалог и история» в Jarvis."
                                        else{disk.edit().putBoolean("archive",true).apply();archive=true}
                                    }
                                    Text("Сохранённые вручную записи входят в резервную копию. Расширенный поиск отправляет только текст запроса выбранной модели. PDF импортируется как текст.",fontSize=13.sp,color=Dim)
                                }
                            }else item{
                                TextButton({
                                    val original=query
                                    runJob{
                                        val value=Knowledge.expand(c,original)
                                        if(query==original)expandedQuery=value
                                    }
                                },enabled=!busy){Text("Расширить запрос через ИИ")}
                                Text(if(expandedQuery.isEmpty())"Модель получит только текст запроса при нажатии." else expandedQuery,color=Dim,fontSize=12.sp)
                            }
                            if(loaded && !searching && results.isEmpty())item{
                                Feature(if(query.isBlank() && kind==null)"Что запомнить?" else "Совпадений нет",
                                    if(entries.isEmpty())"Скажи «Запомни идею…» или добавь текстовый PDF, TXT либо Markdown." else "Попробуй другую формулировку или выбери «Все».",
                                    "ПАМЯТЬ JARVIS",null)
                            }
                            items(results,key={it.fact.id}){h->
                                val f=h.fact
                                Column(Modifier.fillMaxWidth().tile().clickable{selected=f;warning=""}.padding(14.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
                                    Text(f.kind.label+" · "+f.label(),fontSize=11.sp,fontFamily=Mono,color=Look.ink,maxLines=2)
                                    Text(f.title,fontSize=18.sp,maxLines=2)
                                    if(f.title!=f.body)Text(h.fragment,maxLines=3,color=Dim,fontSize=14.sp)
                                }
                            }
                            item{Spacer(Modifier.height(28.dp))}
                        }
                    }
                }
            }
        }
        if(discard || askArchive || pending!=null)AlertDialog(onDismissRequest={discard=false;askArchive=false;pending=null},
            title={Text(when{discard->"Выйти без сохранения?";askArchive->"Удалить архив реплик и выключить запись?";else->"Удалить «"+pending?.title+"»?"})},
            confirmButton={TextButton({
                if(discard){editing=null;changed=false}
                if(askArchive){Knowledge.clearArchive(c);archive=false}
                pending?.let{f->runJob{withContext(Dispatchers.IO){Knowledge.remove(c,f)};selected=null}}
                pending=null;discard=false;askArchive=false
            }){Text(if(discard)"Выйти" else "Удалить")}},
            dismissButton={TextButton({pending=null;discard=false;askArchive=false}){Text("Отмена")}})
    }
}
@Composable private fun FactForm(f:Fact,entries:List<Fact>,on:(Fact)->Unit){
    val c=LocalContext.current
    var query by remember{mutableStateOf("")}
    var autoKind by remember(f.id){mutableStateOf(f.body.isEmpty())}
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(9.dp)){
        Text(f.source,color=Dim,fontSize=12.sp)
        OutlinedTextField(f.title,{on(f.copy(title=it.take(120)))},Modifier.fillMaxWidth(),label={Text("Заголовок")},singleLine=true)
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            Kind.entries.forEach{k->FilterChip(k==f.kind,{autoKind=false;on(f.copy(kind=k))},{Text(k.label)})}
        }
        // A text field lays out every line even when maxLines clips it. Edit long imports in pages.
        var start by remember(f.id){mutableIntStateOf(0)}
        var end by remember(f.id){mutableIntStateOf(minOf(f.body.length,4500))}
        val page=f.body.substring(start,end)
        if(start>0 || end<f.body.length)Row(verticalAlignment=Alignment.CenterVertically){
            TextButton({end=start;start=(start-4500).coerceAtLeast(0)},enabled=start>0){Text("‹ Ранее")}
            Text((start+1).toString()+"–"+end+" из "+f.body.length,Modifier.weight(1f),fontSize=12.sp,color=Dim)
            TextButton({start=end;end=(end+4500).coerceAtMost(f.body.length)},enabled=end<f.body.length){Text("Далее ›")}
        }
        key(f.id,start){
            OutlinedTextField(page,{s->
                val body=f.body.replaceRange(start,end,s)
                if(body.length<=180000){
                    end=start+s.length
                    val kind=if(autoKind)Fact.classify(body.take(3000)) else f.kind
                    on(f.copy(body=body,kind=kind))
                }
            },Modifier.fillMaxWidth(),minLines=4,maxLines=10,label={Text("Текст или ссылка")})
        }
        OutlinedTextField(f.tags,{on(f.copy(tags=it.take(220)))},Modifier.fillMaxWidth(),label={Text("Метки через запятую")})
        Fold("Связи · "+f.links.size){
            OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),placeholder={Text("Найти запись, цель или дело")},singleLine=true)
            val choices=entries.filter{it.id!=f.id}.map{it.id to it.title}+
                ItemRepository.get(c).all().filter{it.status!=ItemStatus.ARCHIVED}.map{"item:"+it.id to it.title}
            choices.filter{it.first in f.links || it.second.contains(query,true)}.sortedByDescending{it.first in f.links}.take(35).forEach{(id,title)->
                PermRow((if(id in f.links)"✓  " else "+  ")+title){
                    on(f.copy(links=if(id in f.links)f.links-id else (f.links+id).take(30)))
                }
            }
        }
        if(Knowledge.sensitive(f.title) || Knowledge.sensitive(f.body))Text("Похоже на секретные данные. Их фрагменты не будут передаваться модели.",fontSize=13.sp,color=Dim)
        else SwitchRow("Разрешить фрагменты для ИИ","Только при включённом «Контексте для модели». Не включай для секретных данных.",f.share){
            on(f.copy(share=it))
        }
        Spacer(Modifier.height(28.dp))
    }
}
