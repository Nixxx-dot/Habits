package com.nikita.habits
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import org.json.JSONObject

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class FoundationTest{
 @Test fun updateAndMigration(){
    val c=RuntimeEnvironment.getApplication()
    val repo=ItemRepository.get(c)
    val raw="""{"draft":false,"prerelease":false,"tag_name":"v1.0.22","assets":[{"name":"4LIFE.apk","size":1111}]}"""
    check(Updates.parse(raw).code==10022)
    for(bad in listOf(raw.replace("1111","0"),raw.replace("false","true"),raw.replace("4LIFE","other"),raw.replace("22","-1"))){
        check(runCatching{Updates.parse(bad)}.isFailure)
    }
    val ai=c.getSharedPreferences("ai",0)
    ai.edit().putString("key_groq","TEST_ONLY").putFloat("tts_volume",1f).apply()
    GigaPrefs.setPitch(c,1f)
    val old=repo.exportJson(SettingsBackup.export(c,false))
    check(!old.contains("TEST_ONLY") && repo.previewImport(old)==repo.all().size)
    val set=JSONObject(old).getJSONObject("settings")
    set.getJSONObject("ai").put("tts_volume",1)
    SettingsBackup.restore(c,set)
    check(ai.getFloat("tts_volume",0f)==1f && GigaPrefs.pitch(c)==1f)
    repeat(2){ Maintenance.save(c,repo,"daily") }
    check(Maintenance.list(c).count{it.name.startsWith("daily")}==1)
    val extra=repo.create(Item("new-test",title="Test"))
    check(repo.importJson(old).isSuccess && repo.find(extra.id)==null)
    val safe=Maintenance.list(c).first{it.name=="import.json"}.readText()
    check(!safe.contains("TEST_ONLY") && safe.contains(extra.id))
    val invalid=JSONObject(old).apply{getJSONArray("items").getJSONObject(0).put("interval",0)}
    check(repo.importJson(invalid.toString()).isFailure)
    check(repo.exportJson().contains(extra.id).not())
    check(runCatching{"abcd".byteInputStream().limitedText(2)}.isFailure)
    Journal.record(c,"test",Exception("TEST_ONLY"))
    check(!Journal.lines(c).joinToString().contains("TEST_ONLY"))
 }
}
