package com.nikita.habits

import android.os.Handler
import android.os.Looper
import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.delay
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
import org.json.JSONObject
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle

data class Skin(val name:String, val color:Long, val base:Long, val tile:Long,
    val radius:Int=6,val font:Int=0,val size:Int=100,val pattern:Int=1,val gap:Int=10,
    val progress:Int=0,val speed:Int=200,val small:Boolean=true,val reverse:Boolean=false,
    val outline:Boolean=false,val icon:Int=24,val opacity:Int=100,val bold:Boolean=false,val shadow:Int=0,val picture:String="",val design:Int=0) {
    fun json()=JSONObject().put("design",design).put("name",name).put("color",color).put("base",base).put("tile",tile)
        .put("radius",radius).put("font",font).put("size",size).put("pattern",pattern)
        .put("gap",gap).put("progress",progress).put("speed",speed).put("small",small)
        .put("reverse",reverse).put("outline",outline).put("icon",icon).put("opacity",opacity).put("bold",bold).put("shadow",shadow).put("picture",picture).toString()
}
object Look {
    val presets=listOf(
        Skin("Mono",0xffffffff,0xff000000,0xff171717,0,pattern=0),
        Skin("Mint",0xffa4efc6,0xff050806,0xff17211c,14),
        Skin("Warm",0xffffba85,0xff100c09,0xff2a1e16,2,1),
        Skin("Red",0xffff735b,0xff070606,0xff201a19,0,pattern=2),
        Skin("Glass",0xffdbc5ff,0xff0f0b18,0xff322843,18),
        Skin("Zen",0xfff0d7ae,0xff100e09,0xff26221c,5,1,pattern=2),
        Skin("Cyber",0xff75eaff,0xff001014,0xff0b252c,3,2)).mapIndexed { i,v -> v.copy(pattern=3,design=i) }
    var value by mutableStateOf(presets.first())
    val ink get()=Color(value.color)
    val bg get()=Color(value.base)
    val panel get()=androidx.compose.ui.graphics.lerp(bg,Color(value.tile),value.opacity/100f)
    val shape get()=RoundedCornerShape(value.radius.dp)
    val family get()=listOf(FontFamily.SansSerif,FontFamily.Serif,FontFamily.Monospace)[value.font]
    fun parse(s:String):Skin {
        val o=JSONObject(s)
        fun n(k:String,l:Int,h:Int)=o.getInt(k).coerceIn(l,h)
        fun c(k:String,light:Boolean):Long {
            val x=o.getLong(k) or 0xff000000L
            val y=((x shr 16 and 255)*3+(x shr 8 and 255)*6+(x and 255))/10
            require(if(light) y>135 else y<85)
            return x and 0xffffffffL
        }
        // Old themes had no design id. Recover it from the preset name or palette.
        val inherited=presets.firstOrNull{it.name==o.optString("name")}
            ?:presets.firstOrNull{it.tile==o.optLong("tile")}
        val design=o.optInt("design",inherited?.design?:0).coerceIn(0,6)
        val pattern=if(!o.has("design") && inherited!=null && o.optString("picture").isEmpty()
            && o.optInt("pattern")==listOf(0,1,1,2,1,2,1)[design]) 3 else n("pattern",0,3)
        return Skin(o.getString("name").take(32),c("color",true),c("base",false),c("tile",false),
            n("radius",0,24),n("font",0,2),n("size",85,120),pattern,n("gap",3,20),
            n("progress",0,3),n("speed",0,600),o.getBoolean("small"),o.getBoolean("reverse"),
            o.getBoolean("outline"),n("icon",18,32),n("opacity",40,100),o.optBoolean("bold"),o.optInt("shadow").coerceIn(0,12),o.optString("picture").take(200000),design)
    }
    fun init(c:Context){value=runCatching{parse(prefs(c).getString("skin","")!!)}.getOrDefault(presets.first())}
    fun apply(c:Context,v:Skin){
        prefs(c).edit().putString("previousSkin",value.json()).putString("skin",v.json()).apply()
        value=v
    }
}
fun prefs(c:Context)=c.getSharedPreferences("card",0)
@Composable fun Theme(content:@Composable ()->Unit){
    val d=LocalDensity.current
    val shape=Look.shape
    CompositionLocalProvider(LocalDensity provides Density(d.density,d.fontScale*Look.value.size/100f)){
        MaterialTheme(colorScheme=darkColorScheme(primary=Look.ink,onPrimary=Look.bg,background=Look.bg,
            onBackground=Color.White,surface=Look.bg,onSurface=Color.White,surfaceVariant=Look.panel,
            onSurfaceVariant=Dim,outline=Line,surfaceContainerHigh=Look.panel,surfaceContainerHighest=Look.panel),
            shapes=Shapes(shape,shape,shape,shape,shape)){
            ProvideTextStyle(TextStyle(fontFamily=Look.family,fontWeight=if(Look.value.bold) FontWeight.Bold else FontWeight.Normal),content)
        }
    }
}
fun Modifier.tile()=shadow(Look.value.shadow.dp,Look.shape).clip(Look.shape).background(Look.panel)
    .then(if(Look.value.outline) Modifier.border(1.dp,Look.ink.copy(alpha=.45f),Look.shape) else Modifier)
@Composable fun Feature(title:String, note:String, caption:String, fraction:Float?, check:(()->Unit)?=null, action:(()->Unit)?=null){
    val v=Look.value
    val size=LocalBlockSize.current
    val inset=listOf(9,16,24)[size].dp
    Box(Modifier.fillMaxWidth().tile().then(if(action!=null)Modifier.clickable(onClick=action) else Modifier)){
        val image=remember(v.picture){if(v.picture.isEmpty()) null else runCatching{
            val b=android.util.Base64.decode(v.picture,0)
            val bounds=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true}
            android.graphics.BitmapFactory.decodeByteArray(b,0,b.size,bounds)
            require(bounds.outWidth in 1..900 && bounds.outHeight in 1..900)
            android.graphics.BitmapFactory.decodeByteArray(b,0,b.size)?.asImageBitmap()
        }.getOrNull()}
        if(image!=null)Image(image,null,Modifier.matchParentSize(),contentScale=androidx.compose.ui.layout.ContentScale.Crop,alpha=.27f)
        if(v.pattern==3) ThemeArt(v.design)
        else if(v.pattern!=0) androidx.compose.foundation.Canvas(Modifier.matchParentSize()){
            val w=this.size.width
            val h=this.size.height
            drawRect(Brush.horizontalGradient(listOf(Color.Transparent,Look.ink.copy(alpha=.14f))))
            for(i in 0..15){
                if(v.pattern==1){
                    val p=androidx.compose.ui.graphics.Path()
                    p.moveTo(w*.50f,h+i*6)
                    p.cubicTo(w*.82f,h*.86f+i*6,w*.84f,h*.04f+i*6,w*1.1f,h*.12f+i*6)
                    drawPath(p,Look.ink.copy(alpha=.22f),style=androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                }else drawCircle(Look.ink.copy(alpha=.22f),h*(.15f+.03f*i),Offset(w,h*.42f),style=androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
            }
        }
        if(check!=null)Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(44.dp).background(Look.panel.copy(alpha=.88f),Look.shape)){
            Checkbox(false,{check()},Modifier.align(Alignment.Center),colors=CheckboxDefaults.colors(uncheckedColor=Look.ink))
        }
        Column(Modifier.fillMaxWidth().padding(start=16.dp,top=inset,bottom=inset,end=if(check!=null)56.dp else if(v.pattern==3)48.dp else 16.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
            Text(caption,color=Look.ink,fontSize=13.sp,fontFamily=Mono)
            Text(title,fontSize=listOf(19,23,27)[size].sp,fontWeight=FontWeight.Bold,maxLines=if(size==0)1 else 2,overflow=TextOverflow.Ellipsis)
            if(note.isNotBlank()) Text(note,color=Color.LightGray,fontSize=14.sp,maxLines=listOf(1,2,5)[size],overflow=TextOverflow.Ellipsis)
            if(fraction!=null && v.progress!=3) {
                val f by androidx.compose.animation.core.animateFloatAsState(fraction.coerceIn(0f,1f),tween(v.speed),label="time")
                Spacer(Modifier.height(3.dp))
                when(v.progress){
                    0->Box(Modifier.fillMaxWidth().height(4.dp).background(Line)){Box(Modifier.fillMaxWidth(f).fillMaxHeight().background(Look.ink))}
                    1->Segments(16,(16*f).roundToInt(),6.dp)
                    else->CircularProgressIndicator(progress={f},modifier=Modifier.size(28.dp))
                }
            }
        }
    }
}
@Composable fun StudioPage(pad:PaddingValues){
    val compact=androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp<540
    Column(Modifier.padding(pad).padding(horizontal=16.dp).then(if(compact) Modifier.verticalScroll(rememberScrollState()) else Modifier)){
        Text("Оформление",fontSize=28.sp)
        Spacer(Modifier.height(10.dp))
        Feature("Работа над Jarvis","Собрать макет экрана","Сейчас · ещё 1 ч 20 мин",.33f)
        if(compact)StudioControls()
        else Column(Modifier.weight(1f).verticalScroll(rememberScrollState())){ StudioControls() }
    }
}
@Composable fun StudioControls(){
    val c=LocalContext.current
    val v=Look.value
    var name by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf(prefs(c).all.keys.filter{it.startsWith("style.")}) }
    fun set(x:Skin)=Look.apply(c,x)
    fun load(s:String){runCatching{set(Look.parse(s))}.onFailure{Toast.makeText(c,"Не удалось прочитать тему",0).show()}}
    val pick=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()){uri->
        if(uri!=null)runCatching{
            val opt=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true}
            c.contentResolver.openInputStream(uri)?.use{android.graphics.BitmapFactory.decodeStream(it,null,opt)}
            require(opt.outWidth>0 && opt.outHeight>0)
            opt.inJustDecodeBounds=false;opt.inSampleSize=1
            while(maxOf(opt.outWidth,opt.outHeight)/opt.inSampleSize>768)opt.inSampleSize*=2
            val bmp=requireNotNull(c.contentResolver.openInputStream(uri)?.use{android.graphics.BitmapFactory.decodeStream(it,null,opt)})
            val buf=java.io.ByteArrayOutputStream()
            bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG,65,buf)
            require(buf.size()<149000)
            set(v.copy(pattern=0,picture=android.util.Base64.encodeToString(buf.toByteArray(),2)))
        }.onFailure{Toast.makeText(c,"Попробуй другое изображение",0).show()}
    }
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")){uri->
        if(uri!=null)runCatching{requireNotNull(c.contentResolver.openOutputStream(uri)).bufferedWriter().use{it.write(v.json())}}.onFailure{Toast.makeText(c,"Ошибка записи",0).show()}
    }
    val importFile=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null)load(runCatching{requireNotNull(c.contentResolver.openInputStream(uri)).bufferedReader().use{val b=CharArray(208192);String(b,0,it.read(b))}}.getOrDefault(""))
    }
    @Composable fun choices(label:String,names:List<String>,selected:Int,change:(Int)->Unit){
        Text(label,Modifier.padding(top=14.dp,bottom=6.dp),color=Dim)
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
            names.forEachIndexed{i,n->Text(n,Modifier.tile().background(if(i==selected)Look.ink else Color.Transparent)
                .clickable{change(i)}.padding(12.dp),color=if(i==selected)Look.bg else Color.White)}
        }
    }
    @Composable fun slide(label:String,x:Int,l:Int,h:Int,change:(Int)->Unit){
        Text("$label  $x",Modifier.padding(top=9.dp))
        ArtSlider(x.toFloat(),{change(it.roundToInt())},valueRange=l.toFloat()..h.toFloat())
    }
    LayoutEditor(c)
    val ps=Look.presets
    Text("Тема · "+v.name,Modifier.padding(top=14.dp,bottom=8.dp),color=Dim)
    ps.chunked(4).forEach { group ->
        Row(Modifier.fillMaxWidth().padding(bottom=6.dp),horizontalArrangement=Arrangement.spacedBy(5.dp)){
            group.forEach{preset->
                val active=preset.design==v.design
                Box(Modifier.weight(1f).heightIn(min=46.dp).clip(RoundedCornerShape(preset.radius.dp))
                    .background(Color(preset.tile)).then(if(active)Modifier.border(1.dp,Color(preset.color),RoundedCornerShape(preset.radius.dp)) else Modifier)
                    .clickable{set(preset)},contentAlignment=Alignment.Center){
                    Text(preset.name,fontSize=13.sp,color=Color(preset.color))
                }
            }
        }
    }
    Fold("Цвет и рисунок"){
        choices("Акцент",ps.map{it.name},ps.indexOfFirst{it.color==v.color}){set(v.copy(color=ps[it].color))}
        choices("Фон",ps.map{it.name},ps.indexOfFirst{it.base==v.base}){set(v.copy(base=ps[it].base))}
        choices("Карточки",ps.map{it.name},ps.indexOfFirst{it.tile==v.tile}){set(v.copy(tile=ps[it].tile))}
        choices("Рисунок",listOf("По теме","Нет","Волны","Круги"),(v.pattern+1)%4){set(v.copy(pattern=(it+3)%4))}
        PermRow("Выбрать своё изображение"){pick.launch("image/*")}
        if(v.picture.isNotEmpty())PermRow("Убрать фото и вернуть рисунок"){set(v.copy(picture="",pattern=3))}
    }
    Fold("Текст и значки"){
        choices("Шрифт",listOf("Прямой","С засечками","Моно"),v.font){set(v.copy(font=it))}
        slide("Размер текста, %",v.size,85,120){set(v.copy(size=it))}
        slide("Значки",v.icon,18,32){set(v.copy(icon=it))}
        SwitchRow("Жирный текст","Основной стиль",v.bold){set(v.copy(bold=it))}
    }
    Fold("Форма карточек"){
        slide("Углы",v.radius,0,24){set(v.copy(radius=it))}
        slide("Тени",v.shadow,0,12){set(v.copy(shadow=it))}
        slide("Плотность фона, %",v.opacity,40,100){set(v.copy(opacity=it))}
        slide("Интервалы",v.gap,3,20){set(v.copy(gap=it))}
        SwitchRow("Рамки","На карточках",v.outline){set(v.copy(outline=it))}
    }
    Fold("Блоки и прогресс"){
        choices("Прогресс",listOf("Линия","Сегменты","Кольцо","Скрыть"),v.progress){set(v.copy(progress=it))}
        slide("Анимация прогресса, мс",v.speed,0,600){set(v.copy(speed=it))}
        SwitchRow("Малые блоки","Привычки и дальше",v.small){set(v.copy(small=it))}
        if(v.small)SwitchRow("Дальше слева","Поменять блоки местами",v.reverse){set(v.copy(reverse=it))}
    }
    Fold("Мои темы и обмен"){
        OutlinedTextField(name,{name=it.take(32)},label={Text("Название темы")})
        Button({val k="style."+name.trim();prefs(c).edit().putString(k,v.copy(name=name).json()).apply(); saved=(saved+k).distinct()},enabled=name.isNotBlank()){Text("Сохранить тему")}
        saved.forEach{k->PermRow(k.drop(6)){load(prefs(c).getString(k,"")!!)}}
        PermRow("Экспорт темы"){export.launch("4LIFE-theme.json")}
        PermRow("Импорт темы"){importFile.launch(arrayOf("*/*"))}
        PermRow("Вернуть Mono"){set(ps.first())}
    }
    Spacer(Modifier.height(80.dp))
}
