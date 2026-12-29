package com.nikita.habits

import android.content.Context
import org.json.JSONObject

/**
 * Настройки приложения для резервной копии: ассистент (нейросеть, имя, характер, озвучка) и карточка «Сегодня».
 * Секретные значения (API-ключи, имена начинаются с key_) попадают в копию только по выбору пользователя.
 */
object SettingsBackup {
    private val FILES = listOf("ai", "card", "jarvis_giga")

    private fun secret(key: String) = key.startsWith("key_")

    private val decimals=setOf("tts_volume","tts_rate","pitch")
    private val flags=setOf("on","phone","shareMemory","shareMemoryV2","morning_enabled","evening_enabled",
        "respect_dnd","quiet_on","tts_duck","tts_on","proactive_headphones_only")
    private val numbers=setOf("begin","finish","break","zoom","morning_time","evening_time")
    fun validate(settings:JSONObject?){
        if(settings==null)return
        if(settings.has("mind19"))Mind.validate(settings.getJSONObject("mind19"))
        if(settings.has("knowledge17"))Knowledge.decode(settings.getJSONArray("knowledge17"))
        for(f in FILES){
            if(!settings.has(f))continue
            val obj=settings.getJSONObject(f)
            for(k in obj.keys()){
                val v=obj.get(k)
                when(k){
                    Rules.KEY -> {require(v is String); Rules.decode(v)}
                    in decimals -> require(v is Number && v.toFloat().isFinite())
                    in flags -> require(v is Boolean)
                    in numbers -> require(v is Int && v in 0..1440)
                    "quiet_from","quiet_to" -> {require(v is String && v.length==5); java.time.LocalTime.parse(v)}
                    else -> require(v is String)
                }
            }
        }
    }

    fun export(ctx: Context, includeKeys: Boolean): JSONObject {
        val root = JSONObject()
        for (f in FILES) {
            val o = JSONObject()
            ctx.getSharedPreferences(f, Context.MODE_PRIVATE).all.forEach { (k, v) ->
                if (v == null) return@forEach
                if (!includeKeys && secret(k)) return@forEach
                when (v) {
                    is String, is Boolean, is Int, is Long -> o.put(k, v)
                    is Float -> o.put(k, v.toDouble())
                }
            }
            root.put(f, o)
        }
        root.put("knowledge17",Knowledge.export(ctx))
        root.put("mind19",Mind.export(ctx))
        return root
    }

    /** Применяет настройки из копии. Значения, которых в копии нет (например, ключи), остаются как были. Возвращает число применённых. */
    fun restore(ctx: Context, settings: JSONObject?): Int {
        if (settings == null) return 0
        validate(settings)
        var n = 0
        settings.optJSONArray("knowledge17")?.let{a->Knowledge.restore(ctx,Knowledge.decode(a));n+=a.length()}
        for (f in FILES) {
            val o = settings.optJSONObject(f) ?: continue
            val pref=ctx.getSharedPreferences(f, Context.MODE_PRIVATE)
            val e=pref.edit()
            for (k in o.keys()) {
                // Never send an existing key to an address from an imported file.
                if(k in setOf("custom_base","ollama_base") && !o.has("key_"+k.substringBefore("_")) && !pref.getString("key_"+k.substringBefore("_"),"").isNullOrBlank()
                    && o.getString(k)!=pref.getString(k,"")) continue
                if(k==Rules.KEY)e.putString(k,Rules.encode(Rules.decode(o.getString(k)).map{it.copy(enabled=false,auto=false)}))
                else if(k in decimals) e.putFloat(k,o.getDouble(k).toFloat())
                else when (val v = o.get(k)) {
                    is String -> e.putString(k, v)
                    is Boolean -> e.putBoolean(k, v)
                    is Int -> e.putInt(k, v)
                    is Long -> e.putLong(k, v)
                    is Double -> e.putFloat(k, v.toFloat())
                    else -> continue
                }
                n++
            }
            e.apply()
        }
        settings.optJSONObject("mind19")?.let{
            Mind.restore(ctx,it)
            Mind.draft=null
            NightJob.schedule(ctx)
            n+=it.getJSONArray("items").length()
        }
        Controls.forget(ctx)
        Engine.reset(ctx,null)
        Look.init(ctx)
        TodayCard.refresh(ctx)
        return n
    }

    /** Есть ли в файле настройки и ключи: (настройки, ключи). */
    fun info(text: String): Pair<Boolean, Boolean> = runCatching {
        val s = JSONObject(text).optJSONObject("settings")
        if (s == null) {
            false to false
        } else {
            val keys = FILES.any { f -> s.optJSONObject(f)?.keys()?.asSequence()?.any { secret(it) } == true }
            true to keys
        }
    }.getOrDefault(false to false)
}
