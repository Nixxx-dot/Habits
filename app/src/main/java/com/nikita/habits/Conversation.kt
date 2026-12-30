package com.nikita.habits

import android.app.KeyguardManager
import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.material3.Text
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

/** All calls enter on the main thread. A service can outlive an activity. */
internal object Conversation {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    var open by mutableStateOf(false)
    private var instance: AssistantController? = null
    var revision by mutableIntStateOf(0)
        private set

    fun get(context: Context): AssistantController {
        instance?.let { return it }
        val app = context.applicationContext
        val repo = ItemRepository.get(app)
        return AssistantController(app, repo, scope, { revision++ }) { count ->
            repo.batch {
                repeat(count) {
                    val change = repo.undo() ?: return@repeat
                    val item = repo.find(change.itemId)
                    if (item == null) Reminders.cancel(app, Item(change.itemId, title = ""))
                    else Reminders.schedule(app, item)
                }
            }
            revision++
        }.also { instance = it }
    }
}

internal fun Context.locked() = getSystemService(KeyguardManager::class.java).isDeviceLocked

internal class ChatStore(ctx: Context) {
    // Separate from exported settings. Do not copy dialogue to JSON backups.
    private val disk = ctx.getSharedPreferences("private_dialog",0)
    var enabled: Boolean
        get() = disk.getBoolean("enabled",true)
        set(value) {
            disk.edit().putBoolean("enabled",value).apply()
            if(!value) clear()
        }
    fun clear(){ disk.edit().remove("lines").remove("turns").remove("provider").apply() }
    fun load(key:String):List<JSONObject> = runCatching {
        if(!enabled) return emptyList()
        val rows=JSONArray(disk.getString(key,"[]"))
        (0 until rows.length()).map{rows.getJSONObject(it)}
    }.getOrDefault(emptyList())

    fun provider()=disk.getString("provider","").orEmpty()
    fun save(lines:List<ChatLine>, turns:List<JSONObject>, provider:String){
        if(!enabled)return
        val visible=JSONArray()
        lines.takeLast(40).filterNot{it.privateLine}.forEach {
            visible.put(JSONObject().put("role",it.role.name).put("text",it.text.take(4000)))
        }
        val context=JSONArray(turns).toString()
        disk.edit().putString("lines",visible.toString())
            .putString("turns", if(context.length<160000)context else "[]")
            .putString("provider",provider).apply()
    }
}

@Composable fun ConversationSettings(ctx:Context){
    val a=remember{Conversation.get(ctx)}
    var saved by remember{mutableStateOf(a.store.enabled)}
    var confirm by remember{mutableStateOf(false)}
    Fold("Диалог и история"){
        SwitchRow("Запоминать диалог","До 40 сообщений на телефоне. Отключение стирает сохранённую историю с диска.",saved){
            saved=it
            a.store.enabled=it
            if(!it)Knowledge.clearArchive(ctx)
        }
        Text("Чат, диктовка, Live и голосовая активация используют один диалог. При смене провайдера контекст начинается заново.",color=Dim)
        androidx.compose.material3.TextButton({confirm=true},enabled=!a.busy){Text("Очистить диалог")}
        if(confirm)androidx.compose.material3.AlertDialog(
            onDismissRequest={confirm=false},title={Text("Удалить историю диалога?")},
            text={Text("Архив реплик удалится. Дела и вручную сохранённые записи останутся.")},
            confirmButton={androidx.compose.material3.TextButton({a.clearChat();confirm=false},enabled=!a.busy){Text("Удалить")}},
            dismissButton={androidx.compose.material3.TextButton({confirm=false}){Text("Отмена")}}
        )
    }
}
