package com.nikita.habits

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.*
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.*
import androidx.compose.runtime.*
import org.json.*
import kotlin.math.*

/** The Focus service is never used for observation. No input values, coordinates or raw events on disk. */
internal data class Tap21(val title:String,val id:String="",val variable:Boolean=false){
    fun safe()=title.length in 1..64 && title.none{it.isISOControl()} && id.length<=160 &&
        id.matches(Regex("""[a-zA-Z0-9._:/-]*""")) && Alerts.clean(title) && !danger.containsMatchIn(title+" "+id)
    fun same(other:Tap21)=norm(title)==norm(other.title) && (id.isEmpty() || id==other.id)
    fun json()=JSONObject().put("label",title).put("id",id).put("variable",variable)
    companion object{
        val danger=Regex("""оплат|платеж|платёж|покуп|купи|заказ|удал|разреш|выход|войти|отправ|отключ|сброс|позвон|вызов|подпис|доступ|соглас|опублик|поделит|переслать|сообщени|установ|авториз|встав|копир|вывести|изменить|заплат|pay|buy|delete|remove|send|post\b|publish|share|submit|accept|confirm|allow|agree|sign.in|install|call|subscribe|checkout|transfer|permission|password|login|reset""",RegexOption.IGNORE_CASE)
    }
}
internal data class Lesson21(val pkg:String,val name:String,val steps:List<Tap21>){
    fun valid()=pkg.matches(Regex("""[A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+)+""")) && name.length in 1..40 && norm(name).isNotBlank() &&
        name.none{it.isISOControl()} && steps.size in 1..16 && steps.all{it.safe()} && steps.count{it.variable}<=1
    fun json()=JSONObject().put("app",pkg).put("name",name).put("steps",JSONArray(steps.map{it.json()}))
    fun withValue(value:String):Lesson21?{
        if(steps.none{it.variable})return this
        return copy(steps=steps.map{if(it.variable)Tap21(value.trim(),it.id) else it}).takeIf{it.valid()}
    }
}
internal object Lessons21 {
    var version by mutableIntStateOf(0)
    fun parse(raw:String):List<Lesson21>{
        require(raw.length<=150000)
        val a=JSONArray(raw)
        require(a.length()<=32)
        return List(a.length()){i->
            val row=a.getJSONObject(i)
            val steps=row.getJSONArray("steps")
            require(steps.length() in 1..16)
            Lesson21(row.getString("app"),row.getString("name"),List(steps.length()){j->
                val k=steps.getJSONObject(j)
                Tap21(k.getString("label"),k.optString("id"),k.optBoolean("variable"))
            }).also{require(it.valid())}
        }.also{require(it.distinctBy{l->l.pkg to norm(l.name)}.size==it.size)}
    }
    fun all(c:Context)=runCatching{parse(bridge(c).getString("lessons","[]")!!)}.getOrDefault(emptyList())
    fun save(c:Context,list:List<Lesson21>):Boolean{
        val s=JSONArray(list.map{it.json()}).toString()
        if(runCatching{parse(s)}.getOrNull()!=list)return false
        bridge(c).edit().putString("lessons",s).apply()
        version++
        return true
    }
}
/** Only enabled for the current foreground app. Suggestions are never executable until saved. */
internal class Repetition21{
    private val recent=mutableListOf<Tap21>()
    var candidate:List<Tap21> = emptyList()
        private set
    fun clear(){recent.clear();candidate=emptyList()}
    fun add(tap:Tap21){
        if(!tap.safe())return
        recent.add(tap)
        if(recent.size>24)recent.removeAt(0)
        for(n in min(6,recent.size/2) downTo 2){
            val pattern=recent.takeLast(n)
            if(pattern.distinct().size<2)continue
            val start=recent.size-n
            if((0..start-n).any{recent.subList(it,it+n)==pattern}){
                candidate=pattern;return
            }
        }
    }
}
internal object Lens {
    var service by mutableStateOf<ShowMe?>(null)
    var running by mutableStateOf(false)
    var active by mutableStateOf("")
    fun allowed(c:Context)=bridge(c).getStringSet("watch",emptySet()).orEmpty()
    fun canChoose(pkg:String,title:String)=Alerts.allowed(pkg,title) &&
        !Regex("""settings|installer|permission|security|systemui|launcher|inputmethod|keyboard|keychain|keyguard|passkey|keepass|bitwarden|vault|auth|gms|browser|chrome|firefox|банкинг|браузер|клавиатур|безопасност|настройки|менеджер парол""",RegexOption.IGNORE_CASE).containsMatchIn(pkg+" "+title)
    fun stop(){service?.end();running=false;active=""}
    fun describe()=service?.describeNow()?:"Сеанс выключен. Открой Jarvis → Телефон и навыки."
    fun point(q:String)=service?.point(q)?:"Сначала включи шар."
    fun replay(q:String)=service?.startReplay(q)?:"Сначала включи шар."
}

/** Explicit session, foreground allowlist, local-only semantic nodes. No general gesture capability. */
class ShowMe:AccessibilityService(){
    private val ui=Handler(Looper.getMainLooper())
    private val wm by lazy{getSystemService(WindowManager::class.java)}
    private val d get()=resources.displayMetrics.density
    private fun dp(i:Int)=(i*d).roundToInt()
    private val ink get()=Look.value.color.toInt()
    private var orb:View?=null
    private var panel:View?=null
    private var mark:View?=null
    private var watching=""
    private var recording=false
    private val steps=mutableListOf<Tap21>()
    private val patterns=Repetition21()
    private var ignoreTapsUntil=0L
    private var replay:Lesson21?=null
    private var stage=0
    private var note=""
    private var started=0L
    private val asleep=object:BroadcastReceiver(){override fun onReceive(c:Context,i:Intent){end()}}
    private val guard=object:Runnable{
        override fun run(){
            if(!Lens.running)return
            if(!phoneReady(this@ShowMe) || voiceNow()-started>1800000L || !getSystemService(PowerManager::class.java).isInteractive){end();return}
            if(orb!=null && panel==null && current()==null)leave()
            orb?.invalidate()
            ui.postDelayed(this,800)
        }
    }
    override fun onServiceConnected(){
        super.onServiceConnected()
        Lens.service=this
        if(Build.VERSION.SDK_INT>=33)registerReceiver(asleep,IntentFilter(Intent.ACTION_SCREEN_OFF),RECEIVER_NOT_EXPORTED)
        else registerReceiver(asleep,IntentFilter(Intent.ACTION_SCREEN_OFF))
        end()
    }
    override fun onInterrupt(){end()}
    override fun onDestroy(){
        end()
        runCatching{unregisterReceiver(asleep)}
        if(Lens.service===this)Lens.service=null
        super.onDestroy()
    }
    private fun listen(on:Boolean){
        val cfg=serviceInfo?:return
        cfg.eventTypes=if(on)AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_VIEW_CLICKED else 0
        serviceInfo=cfg
    }
    internal fun begin():String{
        end()
        if(!phoneReady(this))return "Проверь команды телефона и модуль «Сценарии»."
        if(Lens.allowed(this).isEmpty())return "Сначала выбери приложение."
        started=voiceNow()
        return runCatching{
            listen(true)
            Lens.running=true
            ui.post(guard)
            "Открой выбранное приложение. Сеанс завершится при блокировке или через 30 минут."
        }.getOrElse{end();"Система не включила наблюдение."}
    }
    internal fun end(){
        Lens.running=false
        ui.removeCallbacksAndMessages(null)
        leave()
        runCatching{listen(false)}
    }
    private fun detach(v:View?){if(v!=null)runCatching{wm.removeViewImmediate(v)}}
    private fun close(){detach(panel);panel=null}
    private fun leave(){
        close();detach(mark);mark=null;detach(orb);orb=null
        watching="";Lens.active="";recording=false;steps.clear();patterns.clear();replay=null;stage=0;note=""
    }
    override fun onAccessibilityEvent(e:AccessibilityEvent?){
        if(!Lens.running || e==null)return
        if(!phoneReady(this)){end();return}
        val pkg=e.packageName?.toString().orEmpty()
        if(e.eventType==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED){
            if(pkg==packageName && panel!=null && e.className?.toString()?.contains("Activity")!=true)return
            if(pkg!=watching)leave()
            if(pkg.isEmpty() || pkg !in Lens.allowed(this) || pkg==packageName || !Lens.canChoose(pkg,Phone.label(this,pkg)))return
            if(orb==null){
                watching=pkg
                if(!attachOrb()){end();return}
                Lens.active=pkg
            }
            return
        }
        val suggesting=bridge(this).getBoolean("patterns",false) && replay==null && voiceNow()>=ignoreTapsUntil
        if((!recording && !suggesting) || pkg!=watching || e.eventType!=AccessibilityEvent.TYPE_VIEW_CLICKED || e.isPassword || current()==null)return
        val node=e.source?:return
        if(node.packageName?.toString()!=watching || !node.isEnabled || !node.isVisibleToUser || !node.isClickable)return
        val tapped=label(node)?:return
        if(!recording){patterns.add(tapped);orb?.invalidate();return}
        if(steps.size>=16){recording=false;note="Предел в 16 шагов";orb?.invalidate();return}
        steps.add(tapped)
        orb?.invalidate()
    }
    private fun visible()=Lens.running && watching.isNotEmpty() && watching in Lens.allowed(this) && phoneReady(this) &&
        orb?.isShown==true && orb?.isAttachedToWindow==true && orb?.windowVisibility==View.VISIBLE
    private fun current():AccessibilityNodeInfo?{
        if(!visible())return null
        return runCatching{rootInActiveWindow?.takeIf{it.packageName?.toString()==watching && !it.isPassword}}.getOrNull()
    }
    private fun blocked(n:AccessibilityNodeInfo):Boolean=n.isPassword || n.isEditable || n.packageName?.toString()!=watching ||
        n.className?.toString()?.contains("EditText")==true || (Build.VERSION.SDK_INT>=34 && n.isAccessibilityDataSensitive)
    private fun label(n:AccessibilityNodeInfo):Tap21?{
        if(blocked(n))return null
        val title=(n.contentDescription?.toString()?.takeIf{it.isNotBlank()}?:n.text?.toString())?.trim()?:return null
        return Tap21(title,n.viewIdResourceName.orEmpty()).takeIf{it.safe()}
    }
    private fun nodes(click:Boolean=false):List<Pair<Tap21,AccessibilityNodeInfo>>{
        val queue=java.util.ArrayDeque<AccessibilityNodeInfo>()
        queue.add(current()?:return emptyList())
        val result=mutableListOf<Pair<Tap21,AccessibilityNodeInfo>>()
        var budget=160
        while(queue.isNotEmpty() && budget-->0){
            val node=queue.removeFirst()
            if(blocked(node))continue
            if(node.isVisibleToUser && (!click || node.isEnabled && node.isClickable))label(node)?.let{result.add(it to node)}
            for(i in 0 until node.childCount.coerceAtMost(32))if(queue.size<160)node.getChild(i)?.let{queue.addLast(it)}
        }
        return result
    }
    internal fun describeNow():String{
        val labels=nodes().map{it.first.title}.distinct().take(12)
        return if(labels.isEmpty())"Не вижу доступных подписей в выбранном приложении."
        else Phone.label(this,watching)+" · "+labels.joinToString(", ").take(430)
    }
    private fun params(w:Int,h:Int,focus:Boolean=false)=WindowManager.LayoutParams(w,h,WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_SECURE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            (if(focus)0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE),PixelFormat.TRANSLUCENT).apply{
                gravity=Gravity.TOP or Gravity.LEFT
            }
    private fun outline(rect:Rect){
        detach(mark);mark=null
        if(rect.isEmpty)return
        val v=View(this)
        v.background=GradientDrawable().apply{setStroke(dp(3),ink);cornerRadius=dp(10).toFloat()}
        val lp=params(rect.width(),rect.height())
        lp.flags=lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        lp.x=rect.left;lp.y=rect.top
        runCatching{wm.addView(v,lp);mark=v}
        ui.postDelayed({if(mark===v){detach(v);mark=null}},2200)
    }
    internal fun point(q:String):String{
        val matches=nodes().filter{norm(it.first.title)==norm(q)}
        val n=matches.singleOrNull()?.second?:return "Не нашёл единственный элемент «"+q+"»."
        outline(Rect().also{n.getBoundsInScreen(it)})
        return "Выделил «"+q+"»."
    }
    internal fun startReplay(q:String):String{
        if(!visible() || recording || steps.isNotEmpty())return "Сначала заверши показ в выбранном приложении."
        val name=q.substringBefore(" для ")
        val value=q.substringAfter(" для ","")
        val item=Lessons21.all(this).singleOrNull{it.pkg==watching && norm(it.name)==norm(name)}?:return "Нет такого навыка для этого приложения."
        replay=item.withValue(value)?:return "Укажи подпись после слова «для»."
        stage=0;note="";close()
        ui.postDelayed({if(visible())showPanel()},180)
        return "Проверь первый шаг в шаре."
    }
    private fun next(onlyPoint:Boolean){
        val task=replay?:return
        val index=stage
        val pkg=watching
        val tap=task.steps.getOrNull(index)?:return
        close()
        ui.postDelayed({
            if(replay!==task || index!=stage || !visible() || pkg!=watching)return@postDelayed
            val node=nodes(true).singleOrNull{tap.same(it.first)}?.second
            if(node==null || !node.refresh() || label(node)?.let{tap.same(it)}!=true || !node.isVisibleToUser || !node.isClickable ||
                !node.isEnabled || current()?.windowId!=node.windowId){
                note="Подпись изменилась или неоднозначна. Открой нужный экран и повтори."
                showPanel();return@postDelayed
            }
            if(onlyPoint){
                outline(Rect().also{node.getBoundsInScreen(it)})
                return@postDelayed
            }
            ignoreTapsUntil=voiceNow()+1500
            if(!node.performAction(AccessibilityNodeInfo.ACTION_CLICK)){
                note="Приложение отклонило нажатие."
            }else{
                stage++
                if(stage==task.steps.size){
                    note="Нажатия переданы. Проверь результат в приложении."
                    replay=null
                    Engine.log(this,"Навыки","Переданы нажатия · "+stage)
                }else note="Сверь следующий шаг."
            }
            ui.postDelayed({if(visible() && watching==pkg && panel==null)showPanel()},550)
        },220)
    }

    private fun attachOrb():Boolean{
        val size=dp(54)
        val lp=params(size,size)
        val metrics=resources.displayMetrics
        lp.x=bridge(this).getInt("ballX",metrics.widthPixels-size-dp(10)).coerceIn(0,max(0,metrics.widthPixels-size))
        lp.y=bridge(this).getInt("ballY",metrics.heightPixels/3).coerceIn(0,max(0,metrics.heightPixels-size-dp(64)))
        val v=object:View(this){
            val paint=Paint(Paint.ANTI_ALIAS_FLAG)
            override fun onDraw(canvas:Canvas){
                val a=width/2f
                val color=when{recording->0xffff746a.toInt();replay!=null || patterns.candidate.isNotEmpty()->0xffffca65.toInt();else->ink}
                paint.style=Paint.Style.FILL;paint.color=0xee101216.toInt()
                canvas.drawCircle(a,a,a-d*2,paint)
                paint.style=Paint.Style.STROKE;paint.strokeWidth=1.6f*d;paint.color=color
                canvas.drawCircle(a,a,a-3*d,paint)
                canvas.drawOval(a-13*d,a-8*d,a+13*d,a+8*d,paint)
                paint.style=Paint.Style.FILL
                if(recording){
                    paint.textAlign=Paint.Align.CENTER;paint.textSize=11*d
                    canvas.drawText(steps.size.toString(),a,a+4*d,paint)
                    canvas.drawCircle(a+16*d,a-16*d,5*d,paint)
                }else canvas.drawCircle(a,a,if(Speaker.isSpeaking())7*d else 4*d,paint)
            }
        }
        v.contentDescription="Jarvis видит экран. Меню по удержанию."
        val gestures=GestureDetector(this,object:GestureDetector.SimpleOnGestureListener(){
            override fun onDown(e:MotionEvent)=true
            override fun onSingleTapConfirmed(e:MotionEvent):Boolean{
                if(orb!==v || !visible())return true
                if(panel!=null){close();return true}
                if(recording || steps.isNotEmpty() || replay!=null)showPanel()
                else if(Speaker.isSpeaking())Speaker.stop()
                else mic(false)
                return true
            }
            override fun onDoubleTap(e:MotionEvent):Boolean{
                if(orb===v && visible() && !recording)mic(true)
                return true
            }
            override fun onLongPress(e:MotionEvent){if(orb===v && visible()){if(panel!=null)close() else showPanel()}}
        })
        var x=0f;var y=0f;var dx=0f;var dy=0f
        var drag=false
        v.setOnTouchListener{_,event->
            when(event.actionMasked){
                MotionEvent.ACTION_DOWN->{x=event.rawX;y=event.rawY;dx=lp.x-x;dy=lp.y-y;drag=false}
                MotionEvent.ACTION_MOVE->{
                    if(!drag && hypot(event.rawX-x,event.rawY-y)>dp(10)){
                        drag=true
                        MotionEvent.obtain(event).also{it.action=MotionEvent.ACTION_CANCEL;gestures.onTouchEvent(it);it.recycle()}
                    }
                    if(drag){
                        lp.x=(event.rawX+dx).roundToInt().coerceIn(0,max(0,metrics.widthPixels-size))
                        lp.y=(event.rawY+dy).roundToInt().coerceIn(0,max(0,metrics.heightPixels-size-dp(54)))
                        runCatching{wm.updateViewLayout(v,lp)}
                    }
                }
                MotionEvent.ACTION_UP->if(drag){
                    if(event.rawY>metrics.heightPixels-dp(80)){end();return@setOnTouchListener true}
                    bridge(this).edit().putInt("ballX",lp.x).putInt("ballY",lp.y).apply()
                }
            }
            if(!drag)gestures.onTouchEvent(event)
            true
        }
        return runCatching{wm.addView(v,lp);orb=v;true}.getOrDefault(false)
    }
    private fun mic(live:Boolean){
        close()
        if(!visible())return
        val i=if(live)VoiceRequest.intent(this) else Intent(this,OrbVoice::class.java).putExtra("source",watching)
        if(!Phone.open(this,i))Toast.makeText(this,"Открой голос из 4LIFE",Toast.LENGTH_SHORT).show()
    }
    internal fun afterVoice(pkg:String,text:String,timing:Timing){
        val deadline=voiceNow()+2500L
        ui.postDelayed(object:Runnable{
            override fun run(){
                if(!Lens.running || !phoneReady(this@ShowMe))return
                if(!visible() || watching!=pkg || current()==null){
                    if(voiceNow()<deadline)ui.postDelayed(this,120)
                    else Toast.makeText(this@ShowMe,"Команда отменена. Активное приложение сменилось.",Toast.LENGTH_SHORT).show()
                    return
                }
                val a=Conversation.get(this@ShowMe)
                if(!a.busy && !a.liveOn){
                    a.submit(text,timing)
                    ui.postDelayed(object:Runnable{
                        override fun run(){
                            if(!visible() || watching!=pkg)return
                            if(a.busy){ui.postDelayed(this,350);return}
                            if(DeviceSkills.pending!=null || DeviceSkills.options.isNotEmpty() || Alerts.reply!=null || Engine.requests.isNotEmpty()){
                                note="Действие ждёт подтверждения в 4LIFE."
                                showPanel()
                            }else if(!AiSettings(this@ShowMe).ttsEnabled && panel==null){
                                note=a.messages.lastOrNull()?.text.orEmpty().take(360)
                                showPanel()
                            }
                        }
                    },250)
                }
            }
        },180)
    }
    private fun showPanel(){
        close()
        if(!visible())return
        val pkg=watching
        val box=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL
            setPadding(dp(13),dp(10),dp(13),dp(12))
        }
        val root=ScrollView(this).apply{
            background=GradientDrawable().apply{setColor(0xfa14161a.toInt());cornerRadius=dp(22).toFloat();setStroke(dp(1),ink)}
            addView(box)
        }
        val metrics=resources.displayMetrics
        val lp=params(min(dp(310),metrics.widthPixels-dp(24)),min(dp(416),metrics.heightPixels-dp(140)))
        lp.gravity=Gravity.CENTER
        fun caption(s:String,bold:Boolean=false){
            box.addView(TextView(this).apply{
                text=s;textSize=if(bold)16f else 14f;setTextColor(if(bold)ink else Color.WHITE)
                setPadding(dp(6),dp(6),dp(5),dp(6))
            })
        }
        fun tap(s:String,run:()->Unit){
            box.addView(Button(this).apply{
                text=s;isAllCaps=false;textSize=14f;setTextColor(ink)
                setBackgroundColor(0x12ffffff)
                minHeight=dp(46);filterTouchesWhenObscured=true
                setOnClickListener{if(panel===root && watching==pkg && visible())run()}
            },LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(4)})
        }
        fun field(h:String):EditText{
            val edit=EditText(this).apply{
                hint=h;setHintTextColor(Color.LTGRAY);setTextColor(Color.WHITE)
                textSize=15f;setSingleLine(true);isFocusableInTouchMode=true
                setOnTouchListener{_,e->
                    if(e.action==MotionEvent.ACTION_DOWN){
                        lp.flags=lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
                        runCatching{wm.updateViewLayout(root,lp)}
                    }
                    false
                }
            }
            box.addView(edit)
            return edit
        }
        caption("Jarvis    /    "+Phone.label(this,pkg),true)
        tap("Остановить и убрать шар"){end()}
        if(note.isNotEmpty())caption(note)
        if(DeviceSkills.pending!=null || DeviceSkills.options.isNotEmpty() || Alerts.reply!=null || Engine.requests.isNotEmpty()){
            tap("Проверить в чате"){
                close()
                Conversation.open=true
                Phone.open(this,Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }
        }
        val task=replay
        when{
            task!=null->{
                caption(task.name+"    "+(stage+1)+" из "+task.steps.size,true)
                caption("Следующая кнопка — «"+task.steps[stage].title+"»")
                tap("Показать на экране"){next(true)}
                tap("Нажать один раз"){next(false)}
                tap("Прервать навык"){replay=null;stage=0;note="";close()}
            }
            recording || steps.isNotEmpty()->{
                caption("Показ · "+steps.size+" из 16",true)
                caption(steps.joinToString("\n"){it.title}.ifBlank{"Нажимай подписанные кнопки. Поля ввода пропускаются."})
                if(steps.isNotEmpty()){
                    val name=field("Название навыка")
                    tap("Сохранить на телефоне"){
                        val lesson=Lesson21(pkg,name.text.toString().trim(),steps.toList())
                        val all=Lessons21.all(this)
                        if(lesson.valid() && Lessons21.save(this,all+lesson)){
                            note="Сохранил «"+lesson.name+"»";steps.clear();recording=false;showPanel()
                        }else name.error="Нужно уникальное имя до 40 знаков. До 32 навыков."
                    }
                    tap("Убрать последний шаг"){steps.removeAt(steps.lastIndex);showPanel()}
                }
                tap("Продолжить показ"){recording=true;close()}
                tap("Сбросить показ"){recording=false;steps.clear();note="";close()}
            }
            else->{
                caption("Вижу подписи кнопок. Видео и звук не записываются.")
                tap("Что на экране?"){
                    close()
                    ui.postDelayed({if(visible() && watching==pkg){note=describeNow();showPanel()}},180)
                }
                if(patterns.candidate.isNotEmpty()){
                    caption("Ты повторил путь · "+patterns.candidate.joinToString(" → "){it.title})
                    tap("Проверить и назвать"){
                        steps.clear();steps.addAll(patterns.candidate);patterns.clear();showPanel()
                    }
                    tap("Забыть повтор"){patterns.clear();showPanel()}
                }
                tap("Научить по показу"){
                    recording=true;patterns.clear();steps.clear();note="";orb?.invalidate();close()
                    Toast.makeText(this,"Нажимай кнопки, затем коснись шара",Toast.LENGTH_SHORT).show()
                }
                val all=Lessons21.all(this).filter{it.pkg==pkg}
                val entry=field("Команда или подпись кнопки")
                tap("Найти и подсветить"){
                    val q=entry.text.toString()
                    close()
                    ui.postDelayed({if(visible() && watching==pkg)Toast.makeText(this,point(q),Toast.LENGTH_SHORT).show()},150)
                }
                tap("Спросить Jarvis"){
                    val text=entry.text.toString().take(500)
                    if(text.isNotBlank()){
                        val a=Conversation.get(this)
                        if(!a.busy){
                            close();a.send(text)
                            ui.postDelayed(object:Runnable{
                                override fun run(){
                                    if(!visible() || watching!=pkg || panel!=null)return
                                    if(a.busy){ui.postDelayed(this,450);return}
                                    note=a.messages.lastOrNull()?.text.orEmpty().take(420);showPanel()
                                }
                            },300)
                        }
                    }
                }
                if(all.isNotEmpty())caption("Навыки · для переменного шага введи подпись выше")
                for(item in all)tap("▷  "+item.name){
                    val value=entry.text.toString().trim()
                    val chosen=item.withValue(value)
                    if(chosen==null)entry.error="Введи безопасную подпись"
                    else{replay=chosen;stage=0;note="";showPanel()}
                }
                tap("Открыть чат 4LIFE"){
                    close()
                    Conversation.open=true
                    Phone.open(this,Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                }
            }
        }
        tap("Свернуть меню"){close()}
        runCatching{wm.addView(root,lp);panel=root}.onFailure{end()}
    }
}
