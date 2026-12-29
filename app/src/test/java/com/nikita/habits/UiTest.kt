package com.nikita.habits
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.util.concurrent.TimeUnit
import android.os.Looper
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="w360dp-h720dp-xhdpi")
class UiTest{
 @Test fun screens(){
  val controller=Robolectric.buildActivity(ComponentActivity::class.java).setup()
  val a=controller.get()
  val items=ItemRepository.get(a).all()
  for(v in Look.presets){
    Look.apply(a,v)
    check(Look.parse(v.json())==v)
    a.setContent{Theme{ Surface(Modifier.fillMaxSize()){StudioPage(PaddingValues(0.dp))} }}
    Shadows.shadowOf(Looper.getMainLooper()).idleFor(160,TimeUnit.MILLISECONDS)
  }
  for(i in 0..11){
    a.setContent{Theme{ Surface(Modifier.fillMaxSize()){
        val p=PaddingValues(0.dp)
        when(i){
            0->FocusPage(items,p)
            1->SmartPage(p,items){}
            2->SettingsScreen(a,ItemRepository.get(a),p){}
            3->GridDay(items,java.time.LocalDate.now(),{},{},{_,_->},{})
            4->Column{PaceSettings(a);TimingPanel()}
            5->ScenarioPage(p)
            6->RuleEditor(p,Rules.templates()[2],false){}
            7,8->{
                val assistant=androidx.compose.runtime.remember(i){
                    AssistantController(a,ItemRepository.get(a),kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),{},{}).apply{
                        full=i==8;expanded=true
                        repeat(12){messages.add(ChatLine(ChatRole.User,"Когда следующая встреча?"))}
                        send("Настрой себя")
                    }
                }
                TodayScreen(items,0,a,p,assistant,{},{},{})
            }
            9->{androidx.compose.runtime.LaunchedEffect(Unit){Knowledge.open()};LibraryWindow()}
            10->{androidx.compose.runtime.LaunchedEffect(Unit){Knowledge.show=false};Column{SectionFinder(Screen.Smart){MicrophoneSettings()}}}
            else->App(ItemRepository.get(a))
        }
    }}}
    Shadows.shadowOf(Looper.getMainLooper()).idleFor(160,TimeUnit.MILLISECONDS)
  }
  controller.pause().stop().destroy()
 }
}
