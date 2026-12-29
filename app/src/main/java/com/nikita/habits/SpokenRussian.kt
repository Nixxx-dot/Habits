package com.nikita.habits

/** Applied only at the TTS boundary. Calendar values, IDs and chat stay unchanged. */
internal object SpokenRussian {
    private val clock="""([01]?\d|2[0-3]):([0-5]\d)"""
    private val period=Regex("""(?<![\p{L}\d:])(?:с\s+)?$clock\s*(?:[—–−-]|до)\s*$clock(?![\d:])""",RegexOption.IGNORE_CASE)
    private val instant=Regex("""(?<![\p{L}\d:])(?:(в|во|к|до|после|с|на)\s+)?$clock(?![\d:])""",RegexOption.IGNORE_CASE)
    private val duration=Regex("""(?<![\d.,:])(\d{1,3})\s*(мин(?:ут[уыа]?)?|ч(?:ас(?:а|ов)?)?|сек|мс|%)(?!\p{L})""",RegexOption.IGNORE_CASE)
    private val month="января февраля марта апреля мая июня июля августа сентября октября ноября декабря".split(' ')
    private val ordinal="первого второго третьего четвёртого пятого шестого седьмого восьмого девятого десятого одиннадцатого двенадцатого тринадцатого четырнадцатого пятнадцатого шестнадцатого семнадцатого восемнадцатого девятнадцатого двадцатого".split(' ')
    private val gen="двенадцати часа двух трёх четырёх пяти шести семи восьми девяти десяти одиннадцати".split(' ')
    private val dat="двенадцати часу двум трём четырём пяти шести семи восьми девяти десяти одиннадцати".split(' ')
    private val num="ноль один два три четыре пять шесть семь восемь девять десять одиннадцать двенадцать тринадцать четырнадцать пятнадцать шестнадцать семнадцать восемнадцать девятнадцать".split(' ')
    private val tens="0 10 двадцать тридцать сорок пятьдесят шестьдесят семьдесят восемьдесят девяносто".split(' ')
    private fun number(n:Int,fem:Boolean=false):String=when{
        fem && n==1->"одна"
        fem && n==2->"две"
        n<20->num[n]
        n>=100->n.toString()
        else -> tens[n/10]+if(n%10==0)"" else " "+number(n%10,fem)
    }
    private fun part(h:Int)=when(h){in 0..4 ->"ночи";in 5..11 ->"утра";in 12..16 ->"дня";else ->"вечера"}
    private fun hour(h:Int,m:Int,prep:String,suffix:Boolean=true):String{
        val of=prep in setOf("до","с","после")
        val towards=prep=="к"
        val after=if(suffix)" "+part(h) else ""
        val hour=h%12
        if(m==0){
            if(h==0)return when{of->"полуночи";towards->"полуночи";else->"полночь"}
            if(h==12)return when{of->"полудня";towards->"полудню";else->"полдень"}
            return when{of->gen[hour];towards->dat[hour];hour==1->"час";else->number(hour)}+after
        }
        if(m==15 && !towards)return (if(of)"четверти" else "четверть")+" "+ordinal[hour]+after
        if(m==30)return when{of->"половины";towards || prep=="в" || prep=="во"->"половине";prep=="на" -> "половину";else->"половина"}+" "+ordinal[hour]+after
        val main=when{of->gen[hour];towards->dat[hour];hour==1->"час";else->number(if(hour==0)12 else hour)}
        return main+" "+(if(m<10)"ноль " else "")+number(m)+after
    }
    private fun date(d:Int,m:Int,y:Int):String?{
        if(runCatching{java.time.LocalDate.of(y,m,d)}.isFailure)return null
        val day=when(d){in 1..20->ordinal[d-1];30->"тридцатого";31->"тридцать первого";else->"двадцать "+ordinal[d-21]}
        return day+" "+month[m-1]+" "+y+" года"
    }
    fun render(raw:String):String{
        var s=period.replace(raw){match->
            val (a,b,c,d)=match.destructured
            val h=a.toInt()
            val end=c.toInt()
            val same=part(h)==part(end) && h<end
            (if(match.value.startsWith("С"))"С " else "с ")+hour(h,b.toInt(),"с",!same)+" до "+hour(end,d.toInt(),"до")
        }
        s=instant.replace(s){
            val (prep,h,m)=it.destructured
            (if(prep.isEmpty())"" else "$prep ")+hour(h.toInt(),m.toInt(),prep.lowercase())
        }
        s=Regex("""\b(утра|дня|вечера|ночи)\s+\1\b""",RegexOption.IGNORE_CASE).replace(s){it.groupValues[1]}
        s=Regex("""(?<![\d.])(\d{4})-(\d{2})-(\d{2})(?!\d)""").replace(s){
            val (y,m,d)=it.destructured
            date(d.toInt(),m.toInt(),y.toInt())?:it.value
        }
        s=Regex("""(?<![\d.])(\d{1,2})\.(\d{1,2})\.(\d{4})(?!\d)""").replace(s){
            val (d,m,y)=it.destructured
            date(d.toInt(),m.toInt(),y.toInt())?:it.value
        }
        s=duration.replace(s){
            val n=it.groupValues[1].toInt()
            val unit=it.groupValues[2].lowercase()
            val minutes=unit.startsWith("мин")
            val forms=when{
                minutes -> listOf("минута","минуты","минут")
                unit.startsWith("ч")->listOf("час","часа","часов")
                unit=="сек"->listOf("секунда","секунды","секунд")
                unit=="мс"->listOf("миллисекунда","миллисекунды","миллисекунд")
                else -> listOf("процент","процента","процентов")
            }
            val i=when{n%100 in 11..14 -> 2;n%10==1 -> 0;n%10 in 2..4 -> 1;else->2}
            val female=forms[0].endsWith("а")
            val acc=female && n<100 && Regex("""\b(?:за|на|через) $""",RegexOption.IGNORE_CASE).containsMatchIn(s.take(it.range.first))
            when{
                minutes && n==15->"четверть часа"
                minutes && n==30->"полчаса"
                minutes && n==90->"полтора часа"
                acc && i==0->number(n,true).removeSuffix("а")+"у "+forms[0].dropLast(1)+"у"
                else->number(n,female)+" "+forms[i]
            }
        }
        return s.replace("Wi-Fi","вай-фай",true).replace(Regex("""\bИИ\b"""),"искусственный интеллект")
            .replace(Regex("""\bLive\b"""),"лайв").replace(Regex("""\bJarvis\b"""),"Джарвис")
            .replace("**","").replace(" · ",", ")
    }
}
