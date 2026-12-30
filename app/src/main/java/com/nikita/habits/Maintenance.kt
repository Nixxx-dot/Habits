package com.nikita.habits

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.AtomicFile
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import java.io.File
import java.io.InputStream
import java.time.*
import java.time.format.DateTimeFormatter

internal const val BACKUP_LIMIT=24*1024*1024
internal fun InputStream.limitedText(limit:Int=BACKUP_LIMIT):String {
    val result=java.io.ByteArrayOutputStream()
    val b=ByteArray(16384)
    while(true){
        val n=read(b)
        if(n<0) break
        if(result.size()+n>limit)throw ImportIssue("Размер файла превышает лимит ${limit/1048576} МБ.")
        result.write(b,0,n)
    }
    val data=result.toByteArray()
    val charset=if(data.size>=2 && ((data[0].toInt()==-1 && data[1].toInt()==-2) ||
        (data[0].toInt()==-2 && data[1].toInt()==-1)))Charsets.UTF_16 else Charsets.UTF_8
    return charset.newDecoder().decode(java.nio.ByteBuffer.wrap(data)).toString()
}

class LifeApp:Application(){
    override fun onCreate(){
        super.onCreate()
        if(Mind.p(this).getBoolean("night",false))runCatching{NightJob.schedule(this)}
        val previous=Thread.getDefaultUncaughtExceptionHandler() ?: return
        Thread.setDefaultUncaughtExceptionHandler { thread,error ->
            try { Journal.record(this,"Сбой",error) } finally { previous.uncaughtException(thread,error) }
        }
    }
}

internal object Journal{
    private fun file(c:Context)=File(c.noBackupFilesDir,"events.log")
    @Synchronized fun record(c:Context,source:String,t:Throwable) {
        runCatching {
            val f=file(c)
            val frame=t.stackTrace.firstOrNull{it.className.startsWith("com.nikita.habits.")}
            val place=frame?.let{"${it.fileName}:${it.lineNumber}"}.orEmpty()
            val now=LocalDateTime.now().withNano(0)
            val line="$now · ${BuildConfig.VERSION_NAME} · $source · ${t.javaClass.simpleName} $place"
            f.writeText((listOf(line)+lines(c)).take(30).joinToString("\n"))
        }
    }
    @Synchronized fun lines(c:Context)=runCatching{file(c).readLines()}.getOrDefault(emptyList())
    @Synchronized fun clear(c:Context){file(c).delete()}
}

internal object Maintenance {
    private val worker=CoroutineScope(Dispatchers.IO+SupervisorJob())
    private fun folder(c:Context)=File(c.noBackupFilesDir,"snapshots")
    fun list(c:Context)=folder(c).listFiles().orEmpty().filter{it.extension=="json"}.sortedByDescending{it.lastModified()}
    fun onOpen(c:Context,repo:ItemRepository){
        Updates.check(c,true)
        worker.launch{
            try {
                save(c,repo,"daily")
                File(c.cacheDir,"updates").listFiles()?.filter{ (it.nameWithoutExtension.toIntOrNull()?:Int.MAX_VALUE)<=BuildConfig.VERSION_CODE }?.forEach{it.delete()}
            }catch(e:Exception){Journal.record(c,"Автокопия",e)}
        }
    }

    // Always take the repository lock before the file lock.
    fun save(c:Context,repo:ItemRepository,kind:String)=synchronized(repo){
        val dir=folder(c).apply{mkdirs()}
        val file=File(dir,if(kind=="daily") "$kind-${LocalDate.now()}.json" else "$kind.json")
        if(kind=="daily" && file.length()>0L) return@synchronized
        val data=repo.exportJson(SettingsBackup.export(c,false)).toByteArray()
        require(data.size<=BACKUP_LIMIT)
        val atomic=AtomicFile(file)
        val out=atomic.startWrite()
        try {
            out.write(data)
            atomic.finishWrite(out)
        }catch(e:Exception){atomic.failWrite(out);throw e}
        check(file.length()==data.size.toLong())
        list(c).filter{it.name.startsWith("daily-")}.drop(7).forEach{it.delete()}
    }
}

@Composable internal fun BackupList(c:Context,choose:(String)->Unit){
    val scope=rememberCoroutineScope()
    Text("При первом открытии за день сохраняется копия без API-ключей. Хранятся 7 дней использования и отдельные копии перед импортом и встроенной установкой. Удаление приложения удалит их. Для переноса сохрани файл отдельно.",color=Dim)
    Fold("Локальные копии"){
        val files=remember{Maintenance.list(c)}
        if(files.isEmpty()) Text("Пока нет копий")
        files.forEach{ f ->
            val label=when(f.name){"update.json"->"До обновления";"import.json"->"До импорта";else->"Авто"}
            val time=Instant.ofEpochMilli(f.lastModified()).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM.yy HH:mm"))
            PermRow("$label · $time"){
                scope.launch{
                    val text=withContext(Dispatchers.IO){runCatching{
                        val raw=f.inputStream().use{it.limitedText()}
                        raw
                    }.getOrNull()}
                    if(text!=null)choose(text) else Toast.makeText(c,"Копия повреждена",1).show()
                }
            }
        }
    }
}

@Composable internal fun NotificationAccess(c:Context){
    val request=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ok ->
        if(ok) TodayCard.refresh(c) else Toast.makeText(c,"Разрешение можно дать в настройках Android",1).show()
    }
    PermRow("Уведомления и напоминания"){
        if(Build.VERSION.SDK_INT>=33 && !c.getSystemService(NotificationManager::class.java).areNotificationsEnabled())
            request.launch(Manifest.permission.POST_NOTIFICATIONS)
        else runCatching{c.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,c.packageName))}
    }
}

@Composable internal fun Diagnostics(c:Context){
    fun flag(on:Boolean)=if(on)"да" else "нет"
    val notif=c.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
    val exact=Build.VERSION.SDK_INT<31 || c.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
    Text("4LIFE 2.1 · ${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.RELEASE}\n"+
        "Уведомления: ${flag(notif)}\nТочные напоминания: ${flag(exact)}\n"+
        "Микрофон разрешён: ${flag(c.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==0)}\n"+
        "Статистика: ${flag(ScreenTime.hasAccess(c))}\nМодель Vosk: ${flag(File(c.noBackupFilesDir,"ru022").isDirectory)}\n"+
        "Установка обновлений разрешена: ${flag(c.packageManager.canRequestPackageInstalls())}\n"+
        "Свободно: ${c.filesDir.usableSpace/1048576} МБ")
    PermRow("Открыть настройки Android"){
        runCatching{c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:${c.packageName}")))}
    }
    Fold("Журнал ошибок"){
        var entries by remember{mutableStateOf(Journal.lines(c))}
        Text("До 30 записей на устройстве. Текст задач и запросов не записывается.",color=Dim)
        if(entries.isEmpty())Text("Ошибок нет")
        else {
            Text(entries.joinToString("\n\n"))
            TextButton({Journal.clear(c); entries=Journal.lines(c)}){Text("Очистить")}
        }
    }
}
