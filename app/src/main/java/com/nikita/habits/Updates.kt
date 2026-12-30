package com.nikita.habits

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

internal data class ReleaseInfo(val version:String, val code:Int, val bytes:Long, val notes:String, val digest:String?)

internal object Updates {
    private val source = BuildConfig.SOURCE_REPO
    val page = "https://github.com/$source/releases"
    var latest by mutableStateOf<ReleaseInfo?>(null)
    var checking by mutableStateOf(false)
    var status by mutableStateOf("")
    private var downloading by mutableStateOf(false)
    val busy get() = downloading || checking
    private val scope = CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)

    private fun <T> fetch(link:String, read:(InputStream)->T):T {
        var url=URL(link)
        repeat(5) {
            require(url.protocol=="https" && url.port in listOf(-1,443) &&
                (url.host in setOf("api.github.com","github.com") || url.host.endsWith(".githubusercontent.com")))
            val conn=url.openConnection() as HttpsURLConnection
            try {
                conn.connectTimeout=12000
                conn.readTimeout=30000
                conn.instanceFollowRedirects=false
                conn.setRequestProperty("User-Agent","4LIFE-Android")
                when(conn.responseCode) {
                    301,302,303,307,308 -> url=URL(url,requireNotNull(conn.getHeaderField("Location")))
                    200 -> return conn.inputStream.use(read)
                    404 -> error("missing")
                    else -> error("network")
                }
            } finally { conn.disconnect() }
        }
        error("redirect")
    }

    internal fun parse(json:String):ReleaseInfo {
        val root=JSONObject(json)
        require(!root.getBoolean("draft") && !root.getBoolean("prerelease"))
        val tag=root.getString("tag_name")
        val run= requireNotNull(Regex("v1[.]0[.]([1-9][0-9]{0,9})").matchEntire(tag)).groupValues[1].toInt()
        require(run<=2000000000)
        val assets=root.getJSONArray("assets")
        val apk=(0 until assets.length()).map { assets.getJSONObject(it) }.single { it.getString("name")=="4LIFE.apk" }
        val size=apk.getLong("size")
        require(size in 1..160_000_000L)
        val digest=if(apk.isNull("digest")) null else apk.getString("digest").removePrefix("sha256:")
        require(digest==null || digest.matches(Regex("[a-f0-9]{64}")))
        return ReleaseInfo(tag.drop(1),10000+run,size,root.optString("body").take(1500),digest)
    }

    fun check(c:Context,auto:Boolean=false) {
        if(busy || source.isBlank()) return
        val p=c.getSharedPreferences("foundation",0)
        if(latest==null) latest=p.getString("release",null)?.let{ runCatching{parse(it)}.getOrNull() }
        val now=System.currentTimeMillis()
        if(auto && (!p.getBoolean("auto",true) || now-p.getLong("last",0) in 0L until 86400000L)) return
        p.edit().putLong("last",now).apply()
        checking=true
        status="Проверяю GitHub…"
        scope.launch {
            try {
                val r=withContext(Dispatchers.IO){
                    fetch("https://api.github.com/repos/$source/releases/latest"){ val raw=it.limitedText(1000000)
                        parse(raw).also{if(raw.length<64000)p.edit().putString("release",raw).apply()} }
                }
                latest=r
                status=if(r.code>BuildConfig.VERSION_CODE) "Доступно обновление" else "Установлена актуальная версия"
            } catch(e:Exception) {
                status=if(e.message=="missing") "Нет публичного релиза. Проверь доступность репозитория." else "Не удалось проверить релиз. Повтори позже."
                Journal.record(c,"GitHub",e)
            } finally { checking=false }
        }
    }

    private class DifferentSigner:Exception()
    private class ApkIssue(val hint:String):Exception()
    @Suppress("DEPRECATION")
    fun signerLabel(c:Context):String=runCatching{
        val flags=if(Build.VERSION.SDK_INT>=28)PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val current=c.packageManager.getPackageInfo(c.packageName,flags)
        val signatures=if(Build.VERSION.SDK_INT>=28)current.signingInfo?.apkContentsSigners else current.signatures
        requireNotNull(signatures).joinToString("\n"){sig->
            MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString(""){"%02x".format(it)}
        }
    }.getOrNull().orEmpty()

    @Suppress("DEPRECATION")
    private fun verify(c:Context,file:File,r:ReleaseInfo){
        val pm=c.packageManager
        val flags=if(Build.VERSION.SDK_INT>=28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        fun PackageInfo.signers()=if(Build.VERSION.SDK_INT>=28) signingInfo?.apkContentsSigners?.toSet() else signatures?.toSet()
        val current=pm.getPackageInfo(c.packageName,flags)
        val apk=pm.getPackageArchiveInfo(file.absolutePath,flags)
            ?:throw ApkIssue("Android не распознал загруженный APK. Скачай заново из Actions.")
        val code=if(Build.VERSION.SDK_INT>=28) apk.longVersionCode else apk.versionCode.toLong()
        if(apk.packageName!=c.packageName)throw ApkIssue("Это APK другого приложения.")
        if(code<=BuildConfig.VERSION_CODE)throw ApkIssue("Уже установлена эта или более новая сборка.")
        if(code!=r.code.toLong() || apk.versionName!=r.version)throw ApkIssue("Номер APK отличается от тега релиза. Обнови список.")
        if(current.signers().isNullOrEmpty() || apk.signers().isNullOrEmpty())
            throw ApkIssue("Android не вернул сертификат APK. Проверить подпись не удалось.")
        if(current.signers()!=apk.signers())throw DifferentSigner()
    }

    private fun load(c:Context,r:ReleaseInfo):File {
        val base="$page/download/v${r.version}/4LIFE.apk"
        val expected=r.digest ?: fetch("$base.sha256"){ it.limitedText(256).substringBefore(' ') }
        require(expected.matches(Regex("[a-f0-9]{64}")))
        val dir=File(c.cacheDir,"updates").apply { mkdirs() }
        val file=File(dir,"${r.code}.apk")
        if(file.length()!=r.bytes){
            file.delete()
            val tmp=File.createTempFile("update",".part",c.cacheDir)
            try {
                fetch(base){ input ->
                    tmp.outputStream().use { out ->
                        val buffer=ByteArray(65536)
                        var count=0L
                        while(true){
                            val n=input.read(buffer)
                            if(n<0) break
                            count+=n
                            require(count<=r.bytes)
                            out.write(buffer,0,n)
                        }
                        require(count==r.bytes)
                    }
                }
                check(tmp.renameTo(file))
            } finally { tmp.delete() }
        }
        try {
            val hash=MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer=ByteArray(65536)
                while(true){
                    val n=input.read(buffer)
                    if(n<0) break
                    hash.update(buffer,0,n)
                }
            }
            if(hash.digest().joinToString(""){"%02x".format(it)}!=expected)throw ApkIssue("Контрольная сумма APK не совпала. Повтори загрузку.")
            verify(c,file,r)
        } catch(e:Exception){ file.delete(); throw e }
        return file
    }

    suspend fun install(c:Context, repo:ItemRepository,r:ReleaseInfo){
        if(busy) return
        downloading=true
        status="Загрузка и проверка APK…"
        try {
            val file=withContext(Dispatchers.IO){ load(c,r) }
            if(!c.packageManager.canRequestPackageInstalls()){
                status="Разреши установку для 4LIFE, вернись и нажми кнопку ещё раз."
                c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:${c.packageName}")))
                return
            }
            status="Сохраняю резервную копию…"
            withContext(Dispatchers.IO){ Maintenance.save(c,repo,"update") }
            status="Открываю установщик Android…"
            val uri=FileProvider.getUriForFile(c,"${c.packageName}.updates",file)
            c.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            status="Подтверди обновление в системном окне."
        } catch(e:CancellationException){ status="Загрузка прервана"; throw e }
        catch(e:ApkIssue){status=e.hint}
        catch(e:DifferentSigner){
            status="У APK другой сертификат. Установка остановлена. Проверь ключ в Actions и сохрани внешнюю копию данных до переустановки."
        }
        catch(e:Exception){
            Journal.record(c,"APK",e)
            status=when{
                status.startsWith("Сохраняю")->"Не удалось сохранить копию. Установка остановлена."
                status.startsWith("Открываю")->"Установщик Android не открылся. Открой APK своего запуска Actions через «Файлы»."
                status.startsWith("Разреши")->"Разреши установку для 4LIFE в настройках телефона и повтори."
                e is java.io.IOException->"Загрузка APK прервана. Проверь соединение и место на телефоне."
                else->"Не удалось проверить файл релиза. Обнови список или скачай APK из своего запуска Actions."
            }
        } finally { downloading=false }
    }
}

@Composable internal fun UpdateSection(c:Context,repo:ItemRepository){
    val p=remember{c.getSharedPreferences("foundation",0)}
    val scope=rememberCoroutineScope()
    val r=Updates.latest
    val newer=r!=null && r.code>BuildConfig.VERSION_CODE
    Fold(if(newer) "Обновления · доступна ${r?.version}" else "Обновления"){
        Text("4LIFE 2.1 · Agency\nСборка ${BuildConfig.VERSION_NAME}  ·  ${BuildConfig.VERSION_CODE}")
        Fold("Подпись установленной версии"){
            val signature=remember{Updates.signerLabel(c)}
            Text("Сравни SHA-256 сертификата с certificate SHA-256 в шаге Sign and verify APK в Actions.",color=Dim)
            androidx.compose.foundation.text.selection.SelectionContainer{
                Text(signature.ifBlank{"Сертификат недоступен."},fontFamily=Mono)
            }
        }
        if(BuildConfig.SOURCE_REPO.isBlank()) Text("В этой локальной сборке репозиторий не задан.")
        else {
            var auto by remember{mutableStateOf(p.getBoolean("auto",true))}
            Text(Updates.status,color=Dim)
            if(r!=null && newer){
                Text(r.notes)
                Button({scope.launch{Updates.install(c,repo,r)}},enabled=!Updates.busy){
                    Text("Скачать и установить · ${(r.bytes+999999)/1000000} МБ")
                }
            }
            TextButton({Updates.check(c.applicationContext)},enabled=!Updates.busy){Text("Проверить сейчас")}
            Text("Проверять GitHub при открытии раз в сутки")
            Switch(auto,{auto=it;p.edit().putBoolean("auto",it).apply()})
            PermRow("Все релизы на GitHub ↗"){
                runCatching { c.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(Updates.page))) }
                    .onFailure{Updates.status="Не удалось открыть браузер"}
            }
        }
    }
}
