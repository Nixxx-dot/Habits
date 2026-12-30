package com.nikita.habits

import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import androidx.compose.runtime.*

internal data class ReplyDraft(val pkg:String,val key:String,val time:Long,val title:String,val text:String,
    val created:Long=SystemClock.elapsedRealtime()){
    fun expired()=SystemClock.elapsedRealtime()-created !in 0L..120000L
}

internal object Alerts{
    var reply by mutableStateOf<ReplyDraft?>(null)
    private data class Recent(val pkg:String,val key:String,val time:Long,val title:String,val at:Long=voiceNow())
    private var last:Recent?=null
    private var voiceDraft:ReplyDraft?=null
    private fun remember(n:StatusBarNotification){
        val fresh=Recent(n.packageName,n.key,n.postTime,title(n))
        if(last?.key!=fresh.key || last?.time!=fresh.time)voiceDraft=null
        last=fresh
    }
    private fun recent(c:Context):StatusBarNotification?{
        val d=last?:return null
        if(voiceNow()-d.at !in 0L..90000L || !phoneReady(c) || d.pkg !in chosen(c))return null
        return runCatching{LocalAlerts.service?.activeNotifications?.singleOrNull{
            it.key==d.key && it.postTime==d.time && it.packageName==d.pkg && title(it)==d.title && eligible(c,it)
        }}.getOrNull()
    }
    fun digest(c:Context,spoken:Boolean):String{
        last=null;voiceDraft=null
        if(spoken && !canRead(c))return summary(c)+" Для чтения вслух подключи наушники и разреши озвучку."
        if(chosen(c).isEmpty())return "Выбери мессенджеры в «Сценарии → Действия → Уведомления и ответы»."
        val service=LocalAlerts.service?:return "Дай 4LIFE доступ к уведомлениям."
        val list=runCatching{service.activeNotifications.filter{n->
            n.packageName in chosen(c) && eligible(c,n) && n.notification.category==Notification.CATEGORY_MESSAGE &&
                body(n).isNotBlank() && title(n).isNotBlank() && (!device(c).getBoolean("importantOnly",false) || important(c,n))
        }.sortedByDescending{it.postTime}.take(3)}.getOrDefault(emptyList())
        list.singleOrNull()?.let{remember(it)}
        return list.joinToString(". "){Phone.label(c,it.packageName)+", "+title(it).take(48)+" пишет — "+body(it).take(150)}
            .ifBlank{"Нет доступных сообщений."}
    }
    fun openLast(c:Context):String{
        val d=recent(c)?:return "Нужен один недавний чат из уведомлений."
        return DeviceSkills.offer(c, "Открыть чат · "+title(d),Phone.label(c,d.packageName),false){
            val n=recent(c)
            val action=n?.notification?.contentIntent
            if(action==null || n.key!=d.key || action.creatorPackage!=d.packageName)"Чат изменился."
            else{action.send(); "Передал переход мессенджеру."}
        }
    }
    private fun trusted(c:Context,n:StatusBarNotification)=canRead(c) && bridge(c).getBoolean("voiceReply",false) &&
        n.packageName=="org.telegram.messenger" && norm(title(n)) in bridge(c).getString("trust","").orEmpty().split(",").map{norm(it)} &&
        title(n).isNotBlank() && targets(c,n.packageName).count{title(it)==title(n)}==1
    fun contextReply(c:Context,text:String):String{
        reply=null;voiceDraft=null
        val n=recent(c)?:return "Нет однозначного сообщения. Скажи «Ответь в телегу текст …» или открой нужный чат."
        if(text.isBlank() || text.length>400 || !clean(text) || action(n)==null)return "Проверь текст и наличие кнопки ответа в уведомлении."
        val draft=ReplyDraft(n.packageName,n.key,n.postTime,title(n),text)
        reply=draft
        Engine.notice(c)
        if(runCatching{trusted(c,n)}.getOrDefault(false)){
            voiceDraft=draft
            return "Для "+title(n).take(50)+" — «"+text+"». Для отправки скажи «Подтверждаю ответ»."
        }
        return "Ответ подготовлен. Подтверди в чате 4LIFE."
    }
    fun confirmVoice(c:Context):String{
        val d=voiceDraft?:return "Нет голосового подтверждения."
        voiceDraft=null
        val n=recent(c)?:return "Проверь сообщение вручную."
        if(Engine.level(c)<2 || d!==reply || d.key!=n.key || d.time!=n.postTime || voiceNow()-d.created !in 0..20000L ||
            !runCatching{trusted(c,n)}.getOrDefault(false))return "Уведомление или доступ изменились. Проверь вручную."
        return send(c,d)
    }
    private val seen=linkedMapOf<String,Long>()
    private val financial=Regex("банк|bank|сбер|sber|тинькофф|tinkoff|tinkov|tbank|т-?банк|wallet|кошел[её]к|pay|финанс|finance|alfa|альфа|втб|vtb|qiwi|money|кредит|credit|бинанс|binance|crypto|authenticat|парол|password|otp",RegexOption.IGNORE_CASE)
    private val secret=Regex("""код|парол|подтвер[жд]|вход|секрет|авторизац|смс|otp|code|pin\b|pass(word)?|login|verif|security|auth|списан|перевод|баланс|рубл|[₽$€]|(?:\p{Nd}[\s.\-]*){3}""",RegexOption.IGNORE_CASE)
    fun allowed(pkg:String,label:String)=!financial.containsMatchIn(pkg+" "+label)
    fun clean(s:String)=!secret.containsMatchIn(s)
    fun chosen(c:Context)=device(c).getStringSet("allowed",emptySet()).orEmpty()
    private fun title(n:StatusBarNotification)=n.notification.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
    private fun body(n:StatusBarNotification)=n.notification.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
    private fun eligible(c:Context,n:StatusBarNotification):Boolean{
        val pkg=n.packageName
        if(pkg==c.packageName || n.isOngoing || n.notification.flags and Notification.FLAG_GROUP_SUMMARY!=0 ||
            n.notification.visibility==Notification.VISIBILITY_SECRET || !allowed(pkg,Phone.label(c,pkg)))return false
        val b=n.notification.extras?:return false
        return clean(title(n)+" "+body(n)+" "+b.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()+" "+
            b.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()+" "+b.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString(" ").orEmpty())
    }
    fun summary(c:Context,important:Boolean=false):String{
        if(c.locked())return "Разблокируй телефон."
        val service=LocalAlerts.service?:return "Дай доступ к уведомлениям."
        val only=chosen(c)
        return runCatching{
            val list=service.activeNotifications.filter{n->
                (only.isEmpty() || n.packageName in only) && eligible(c,n) && (!important || important(c,n))
            }.groupingBy{it.packageName}.eachCount()
            list.entries.sortedByDescending{it.value}.take(8).joinToString(", "){Phone.label(c,it.key)+" — "+it.value}
                .ifBlank{"Нет подходящих уведомлений."}
        }.getOrDefault("Уведомления временно недоступны.")
    }
    private fun important(c:Context,n:StatusBarNotification)=n.packageName in device(c).getStringSet("priority",emptySet()).orEmpty() ||
        n.notification.category in listOf(Notification.CATEGORY_CALL,Notification.CATEGORY_ALARM,Notification.CATEGORY_REMINDER)
    fun posted(c:Context,n:StatusBarNotification){
        if(!Modules.enabled(c,Screen.Scenarios) || Engine.level(c)==0 || n.packageName !in chosen(c))return
        if(!eligible(c,n) || seen[n.key]==n.postTime)return
        seen[n.key]=n.postTime
        if(seen.size>96)seen.remove(seen.keys.first())
        Engine.signal(c,Trigger.ALERT,n.packageName)
        if(!canRead(c) || n.notification.category!=Notification.CATEGORY_MESSAGE || body(n).isBlank())return
        if(device(c).getBoolean("importantOnly",false) && !important(c,n))return
        if(!Modes.canSpeakProactively(c) || !AiSettings(c).ttsEnabled || !Modules.enabled(c,Screen.Smart))return
        remember(n)
        Speaker.say(c,Phone.label(c,n.packageName)+". "+title(n).take(60)+". "+body(n).take(220),
            ttlMs=15000L,privateAudio=true,headsetOnly=true)
    }
    fun canRead(c:Context)=device(c).getBoolean("read",false) && Engine.level(c)>0 &&
        Modules.enabled(c,Screen.Scenarios) && !c.locked() && Speaker.headphonesConnected(c)
    private fun action(n:StatusBarNotification)=n.notification.actions?.firstOrNull{a->
        a.actionIntent?.creatorPackage==n.packageName && a.remoteInputs?.any{it.allowFreeFormInput}==true
    }
    private fun targets(c:Context,pkg:String):List<StatusBarNotification>{
        if(c.locked() || pkg !in chosen(c))return emptyList()
        return LocalAlerts.service?.activeNotifications.orEmpty().filter{
            it.packageName==pkg && it.notification.category==Notification.CATEGORY_MESSAGE &&
                eligible(c,it) && title(it).isNotBlank() && action(it)!=null
        }
    }
    fun prepare(c:Context,pkg:String,text:String):String{
        reply=null
        if(text.isBlank() || text.length>400 || !clean(text))return "Проверь текст ответа. Коды и платёжные данные исключены."
        val n=runCatching{targets(c,pkg).singleOrNull()}.getOrNull()
            ?:return "Нужно одно активное сообщение с кнопкой ответа из выбранного приложения. Проверь «Сценарии → Действия»."
        reply=ReplyDraft(pkg,n.key,n.postTime,title(n),text)
        Engine.notice(c)
        return "Проверь получателя и текст в «Сценариях». Отправка только по кнопке."
    }
    fun send(c:Context,d:ReplyDraft):String{
        if(reply!==d || d.expired() || c.locked() || Engine.level(c)==0 || !Modules.enabled(c,Screen.Scenarios) ||
            !prefs(c).getBoolean("phone",true))return "Отправка недоступна."
        reply=null;last=null;voiceDraft=null
        return runCatching{
            val n=targets(c,d.pkg).single{it.key==d.key && it.postTime==d.time && title(it)==d.title}
            val a=action(n)!!
            val input=a.remoteInputs.first{it.allowFreeFormInput}
            val i=Intent()
            RemoteInput.addResultsToIntent(arrayOf(input),i,Bundle().apply{putCharSequence(input.resultKey,d.text)})
            a.actionIntent.send(c,0,i)
            "Ответ передан приложению."
        }.getOrDefault("Уведомление изменено или ответ недоступен. Проверь в приложении.")
    }
}
