package io.github.enoogo.audiomass

import audio.tr
import audio.bilingual

import android.media.*
import android.os.SystemClock
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.dp
import audio.*
import kotlinx.coroutines.*
import kotlin.math.*

internal val effectGroups get()=listOf(
    tr("音量和动态") to listOf(Effect.GAIN,Effect.IN,Effect.OUT,Effect.AUTOMATE,Effect.COMPRESS,Effect.MULTIBAND,Effect.LIMIT,Effect.NORMAL,Effect.RMS,Effect.LUFS),
    tr("修复与降噪") to listOf(Effect.VOICE,Effect.DC,Effect.DECLICK,Effect.REPAIR,Effect.NOTCH,Effect.GATE,Effect.SILENCE,Effect.TRIM),
    tr("均衡和空间") to listOf(Effect.PARAMETRIC,Effect.GRAPHIC,Effect.LOW,Effect.HIGH,Effect.CHORUS,Effect.PHASER,Effect.CRUSH,Effect.DELAY,Effect.PINGPONG,Effect.REVERB,Effect.DRIVE),
    bilingual("时间和音高","Time and pitch") to listOf(Effect.STRETCH,Effect.SPECTRAL,Effect.SPEED,Effect.PITCH,Effect.TUNE,Effect.LOOP),
    bilingual("方向和声道","Direction and channels") to listOf(Effect.REVERSE,Effect.INVERT,Effect.MATRIX,Effect.MONO,Effect.SWAP,Effect.LEFT,Effect.RIGHT)
)
@Composable
fun EffectsSheet(s:Session,close:()->Unit,initial:Effect?=null) {
    var pick by remember(initial) { mutableStateOf(initial) }
    fun back() { if(initial!=null) close() else pick=null }
    val fx=pick
    if(fx==null) {
        ToolSheet(tr("片段效果"),close) {
            for((title,items) in effectGroups) {
                Text(title,style=MaterialTheme.typography.titleMedium)
                Choices(items.map {it.title}) { name -> pick=items.first {it.title==name} }
            }
        }
        return
    }
    val prefs=remember { s.app.getSharedPreferences("effects",0) }
    var value by remember(fx){mutableFloatStateOf(prefs.getFloat(fx.name,fx.initial))}
    var bands by remember(fx){mutableStateOf(if(fx==Effect.PARAMETRIC) listOf(EqBand(1000f,3f))
        else graphicFrequencies.map { EqBand(it.toFloat(),0f,2f) })}
    var count by remember(fx){mutableIntStateOf(10)}
    var selected by remember(fx){mutableIntStateOf(0)}
    var extra by remember(fx){mutableFloatStateOf(if(fx==Effect.LUFS)-1f else 0f)}
    var repeats by remember(fx){mutableIntStateOf(1)}
    var knobs by remember(fx){mutableStateOf(if(fx==Effect.MATRIX)Knobs(points=listOf(1f,0f,0f,1f)) else Knobs())}
    var dynamics by remember(fx) { mutableStateOf(Dynamics()) }
    var tuning by remember(fx) { mutableStateOf(Tuning()) }
    var hold by remember(fx) { mutableIntStateOf(4) }
    val settings=FxSettings(if(fx==Effect.GRAPHIC && count==10) bands.filterIndexed {i,_->i%2==0}.map {it.copy(q=1.4f)} else bands,
        extra,extra,repeats,knobs=knobs,dynamics=dynamics,tuning=tuning,hold=hold)
    var audition by remember(fx){mutableStateOf(false)}
    var original by remember(fx){mutableStateOf(false)}
    var preparing by remember(fx){mutableStateOf(false)}
    var error by remember(fx){mutableStateOf("")}
    val active by androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    LaunchedEffect(audition,fx,original,if(original)null else settings,if(original)0f else value,active) {
        if (!audition)return@LaunchedEffect
        if (!active.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
            audition=false
            return@LaunchedEffect
        }
        error=""
        preparing=true
        s.pause()
        delay(180)
        try {
            withTimeout(120000) { s.audition(fx,value,settings,original){preparing=false} }
        } catch(e:TimeoutCancellationException) {
            error=bilingual("试听超时","Preview timed out")
        } catch(e:CancellationException) {
            throw e
        } catch(e:Exception) {
            error=e.message ?: tr("播放失败")
        }
        audition=false
    }
    ToolSheet(fx.title,::back) {
        Text(tr("试听选段开头最多 8 秒，应用后可撤销。"),style=MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            OutlinedButton(::back,Modifier.weight(1f)){Text(tr("返回"))}
            FilledTonalButton({audition=!audition},Modifier.weight(1f)){
                Text(if(audition)bilingual("停止","Stop") else tr("试听"))
            }
            Button({prefs.edit().putFloat(fx.name,value).apply();close();s.applyFx(fx,value,settings)},Modifier.weight(1f)){Text(tr("应用"))}
        }
        if(audition) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                FilterChip(original,{original=true},{Text(bilingual("原声","Original"))})
                FilterChip(!original,{original=false},{Text(bilingual("处理后","Processed"))})
                if(preparing) CircularProgressIndicator(Modifier.size(22.dp),strokeWidth=2.dp)
            }
            Text(bilingual("调整参数后从选段开头重新试听，切换原声可做对比。","Changing parameters restarts the preview. Switch to Original to compare."),style=MaterialTheme.typography.bodySmall)
        }
        if(error.isNotBlank()) Text(error,color=MaterialTheme.colorScheme.error)
        if(fx.min<fx.max) {
            val label=when(fx) {
                Effect.TUNE -> bilingual("校正强度","Correction")
                Effect.PITCH -> bilingual("移调","Transpose")
                Effect.PHASER -> bilingual("扫频速度","Sweep rate")
                Effect.CRUSH -> bilingual("量化精度","Resolution")
                Effect.COMPRESS -> bilingual("阈值","Threshold")
                Effect.DELAY,Effect.PINGPONG -> bilingual("延迟时间","Delay time")
                Effect.REVERB -> bilingual("湿声","Wet mix")
                Effect.SPEED -> bilingual("起止速度","Start and end speed")
                else -> ""
            }
            Text(label+"  "+"%.2f".format(value)+" "+fx.unit)
            Slider(value,{value=if(fx==Effect.CRUSH) it.roundToInt().toFloat() else it},
                valueRange=fx.min..fx.max,steps=if(fx==Effect.CRUSH)13 else 0)
            if(fx==Effect.PITCH) Tools {
                for(n in listOf(-12,-7,-5,-2,0,2,5,7,12)) {
                    FilterChip(value==n.toFloat(),{value=n.toFloat()},{Text(if(n>0)"+$n" else "$n")})
                }
            }
        }
        when(fx) {
            Effect.LUFS -> Adjust(tr("上限 dBTP"),extra,-6f..0f){extra=it}
            Effect.PITCH,Effect.TUNE,Effect.SPECTRAL -> TuningPanel(fx,tuning){tuning=it}
            Effect.CRUSH,Effect.PHASER -> {
                if(fx==Effect.CRUSH) {
                    Text(bilingual("每 $hold 帧采样一次","Sample every $hold frames"))
                    Slider(hold.toFloat(),{hold=it.roundToInt()},valueRange=1f..64f,steps=62)
                } else Adjust(bilingual("反馈 %","Feedback %"),knobs.feedback*100,-90f..90f){knobs=knobs.copy(feedback=it/100)}
                Adjust(bilingual("湿声 %","Wet mix %"),knobs.wet*100,0f..100f){knobs=knobs.copy(wet=it/100)}
            }
            Effect.COMPRESS,Effect.MULTIBAND -> {
                if(fx==Effect.MULTIBAND) MultibandPanel(dynamics){dynamics=it}
                else {
                Adjust(bilingual("压缩比","Ratio"),knobs.ratio,1f..20f){knobs=knobs.copy(ratio=it)}
                Adjust(bilingual("拐点 dB","Knee (dB)"),knobs.knee,0f..36f){knobs=knobs.copy(knee=it)}
                }
                Adjust(bilingual("启动 ms","Attack (ms)"),knobs.attack,.1f..200f){knobs=knobs.copy(attack=it)}
                Adjust(bilingual("释放 ms","Release (ms)"),knobs.release,5f..1000f){knobs=knobs.copy(release=it)}
            }
            Effect.MATRIX -> {
                Text(bilingual("输入 → 输出 · 负值反转极性","Input → output · negative values invert polarity"))
                listOf("L → L","R → L","L → R","R → R").forEachIndexed {i,label ->
                    Adjust(label,knobs.points[i],-2f..2f){v->
                        knobs=knobs.copy(points=knobs.points.toMutableList().apply {set(i,v)})
                    }
                }
                Tools {
                    TextButton({knobs=knobs.copy(points=listOf(1f,0f,0f,1f))}){Text(bilingual("复位","Reset"))}
                    TextButton({knobs=knobs.copy(points=listOf(.5f,.5f,.5f,-.5f))}){Text("Mid / Side")}
                    TextButton({knobs=knobs.copy(points=listOf(.5f,-.5f,-.5f,.5f))}){Text(bilingual("消除中央","Cancel center"))}
                }
            }
            Effect.CHORUS -> Adjust(bilingual("湿声 %","Wet mix %"),knobs.wet*100,0f..100f){knobs=knobs.copy(wet=it/100)}
            Effect.DELAY,Effect.PINGPONG -> {
                Adjust(bilingual("反馈 %","Feedback %"),knobs.feedback*100,0f..95f){knobs=knobs.copy(feedback=it/100)}
                Adjust(bilingual("湿声 %","Wet mix %"),knobs.wet*100,0f..100f){knobs=knobs.copy(wet=it/100)}
            }
            Effect.REVERB -> {
                Adjust(bilingual("时长 s","Time (s)"),knobs.time,.1f..10f){knobs=knobs.copy(time=it)}
                Adjust(bilingual("高频衰减","Damping"),knobs.decay,0f..10f){knobs=knobs.copy(decay=it)}
            }
            Effect.SPEED,Effect.AUTOMATE -> {
                val gain=fx==Effect.AUTOMATE
                if(gain)Adjust(tr("结束 dB"),extra,-60f..18f){extra=it}
                val end=if(gain)extra else value
                val color=MaterialTheme.colorScheme.primary
                Canvas(Modifier.fillMaxWidth().height(72.dp).background(MaterialTheme.colorScheme.surfaceVariant)) {
                    val pts=listOf(value)+knobs.points+end
                    fun point(i:Int)=Offset(size.width*i/(pts.size-1),size.height*(1-(pts[i]-fx.min)/(fx.max-fx.min)))
                    for(i in 1 until pts.size)drawLine(color,point(i-1),point(i),4f)
                }
                knobs.points.forEachIndexed {i,v->
                    Adjust("${100*(i+1)/(knobs.points.size+1)}% · "+if(gain)"dB" else "×",v,fx.min..fx.max) { level ->
                        knobs=knobs.copy(points=knobs.points.toMutableList().apply {set(i,level)})
                    }
                }
                Row {
                    TextButton({knobs=knobs.copy(points=knobs.points+(value+end)*.5f)},enabled=knobs.points.size<12){Text(bilingual("添加节点","Add point"))}
                    TextButton({knobs=knobs.copy(points=knobs.points.dropLast(1))},enabled=knobs.points.isNotEmpty()){Text(bilingual("移除末点","Remove last"))}
                }
            }
            Effect.LOOP -> {
                Text(bilingual("重复 $repeats 次","Repeats: $repeats"))
                Slider(repeats.toFloat(),{repeats=it.roundToInt()},valueRange=1f..12f,steps=10)
            }
            Effect.GRAPHIC -> {
                Tools {
                    for(n in listOf(10,20)) FilterChip(count==n,{count=n},{Text(bilingual("$n 段","$n bands"))})
                    TextButton({bands=bands.map {it.copy(gain=0f)}}) {Text(tr("归零"))}
                }
                for((i,b) in bands.withIndex()) if(count==20 || i%2==0) {
                    Adjust("${b.frequency.toInt()} Hz",b.gain,-18f..18f) {v->
                        bands=bands.toMutableList().apply{set(i,b.copy(gain=v))}
                    }
                }
            }
            Effect.PARAMETRIC -> {
                val b=bands[selected]
                fun change(v:EqBand){bands=bands.toMutableList().apply {set(selected,v)}}
                Tools {
                    bands.indices.forEach {i->FilterChip(selected==i,{selected=i},{Text(bilingual("段 ${i+1}","Band ${i+1}"))})}
                    if(bands.size<12)TextButton({bands=bands+EqBand(500f,0f);selected=bands.lastIndex}) { Text(tr("添加")) }
                    if(bands.size>1)TextButton({bands=bands.filterIndexed {i,_->i!=selected}; selected=0}) {Text(tr("移除"))}
                }
                Tools {
                    listOf(tr("峰值"),tr("低通"),tr("高通"),bilingual("带通","Band-pass"),bilingual("带阻","Notch")).forEachIndexed { i,n ->
                        FilterChip(b.type==i,{change(b.copy(type=i))},{Text(n)})
                    }
                }
                Text(bilingual("中心频率  ${b.frequency.toInt()} Hz","Frequency  ${b.frequency.toInt()} Hz"))
                Slider(log10(b.frequency),{change(b.copy(frequency=10f.pow(it)))},valueRange=log10(20f)..log10(20000f))
                if(b.type==0)Adjust(tr("增益 dB"),b.gain,-24f..24f) {change(b.copy(gain=it))}
                Adjust("Q",b.q,.2f..12f){change(b.copy(q=it))}
            }
            Effect.VOICE -> Text(tr("RNNoise 逐声道处理，适用于含环境噪声的语音。"))
            Effect.STRETCH -> {
                Text(tr("1.5 倍会缩短时长，并尽量保留原始音高。"))
                Adjust(bilingual("颗粒 ms","Grain ms"),knobs.points.firstOrNull() ?: 40f,5f..40f) {
                    knobs=knobs.copy(points=listOf(it))
                }
            }
            Effect.SILENCE -> Text(tr("移除持续至少 0.2 秒且低于阈值的静音。"))
            else -> Unit
        }
        var preset by remember {mutableStateOf("")}
        var names by remember {mutableStateOf(prefs.getStringSet("names_"+fx.name,emptySet()).orEmpty().toList())}
        OutlinedTextField(preset,{preset=it.take(28)},singleLine=true,label={Text(tr("自定义预设"))},
            trailingIcon={TextButton({
                if(preset.isNotBlank()) {
                    names=(names+preset).distinct()
                    val text=Preset(value,extra,repeats,count,bands,knobs,tuning,dynamics,hold).encode()
                    prefs.edit().putStringSet("names_"+fx.name,names.toSet()).putString(fx.name+"_"+preset,text).apply()
                }
            }){Text(tr("保存"))}})
        for(name in names) Row(verticalAlignment=Alignment.CenterVertically) {
            TextButton({
                val p=runCatching { Preset.decode(fx,prefs.getString(fx.name+"_"+name,null).orEmpty()) }.getOrNull()
                if (p==null) {
                    android.widget.Toast.makeText(s.app,bilingual("预设损坏，已保留当前参数","Invalid preset. Settings unchanged."),android.widget.Toast.LENGTH_SHORT).show()
                    return@TextButton
                }
                selected=0
                knobs=p.knobs
                value=p.value
                extra=p.extra
                repeats=p.repeats
                count=p.bandCount
                bands=p.bands
                dynamics=p.dynamics
                tuning=p.tuning
                hold=p.hold
                preset=name
            },Modifier.weight(1f)) {Text(name)}
            TextButton({names=names-name;prefs.edit().remove(fx.name+"_"+name).putStringSet("names_"+fx.name,names.toSet()).apply()}){Text(tr("删除"))}
        }
    }
}

@Composable
fun AnalysisSheet(s:Session,close:()->Unit) {
    val a=s.report ?: return
    val cs=MaterialTheme.colorScheme
    var heat by remember { mutableStateOf(false) }
    fun show(v:Double)=if(!v.isFinite() || v<=-155)"−∞" else "%.1f".format(v)
    ToolSheet(tr("选区与混音分析"),close) {
        Text(bilingual("积分响度  ${show(a.lufs)} LUFS     真峰值  ${show(dbfs(a.truePeak))} dBTP","Integrated  ${show(a.lufs)} LUFS\nTrue peak  ${show(dbfs(a.truePeak))} dBTP"))
        Text(bilingual("峰值  ${show(dbfs(a.peak))} dBFS     RMS  ${show(dbfs(a.rms))} dBFS","Peak  ${show(dbfs(a.peak))} dBFS     RMS  ${show(dbfs(a.rms))} dBFS"))
        Tools {
            FilterChip(!heat,{heat=false},{Text(tr("频率分布"))})
            FilterChip(heat,{heat=true},{Text(tr("频谱图"))})
        }
        Canvas(Modifier.fillMaxWidth().height(200.dp).background(cs.surfaceContainerHigh)) {
            val h=size.height
            fun amp(v:Float)=((dbfs(v.toDouble())+90)/90).toFloat().coerceIn(0f,1f)
            if(heat) {
                val w=size.width/a.spectrogram.size
                a.spectrogram.forEachIndexed { i,b ->
                    for(j in b.indices)drawRect(lerp(cs.surfaceContainerHigh,cs.primary,amp(b[j])),
                        Offset(i*w,h*(63-j)/64),Size(w+1,h/64+1))
                }
            } else {
                val w=size.width/64
                for((i,y) in a.spectrum.withIndex()) drawRect(cs.primary,Offset(i*w,h*(1-amp(y))),Size(w*.83f,h*amp(y)))
            }
        }
        Text(if(heat)tr("横轴为时间，纵轴从 23 Hz 到 24 kHz") else "23 Hz       100 Hz       1 kHz       5 kHz       24 kHz",
            style=MaterialTheme.typography.labelMedium)
        if(a.bpm>0)Button({s.commit(s.project.copy(bpm=a.bpm.toFloat()));s.commandSheet="节拍"}) {Text(bilingual("采用估计速度 ${a.bpm} BPM","Use detected tempo · ${a.bpm} BPM"))}
        else Text(tr("未找到稳定节拍"))
    }
}

@Composable
fun TempoSheet(s:Session,close:()->Unit) {
    var bpm by remember {mutableStateOf(s.project.bpm.roundToInt().toString())}
    var beats by remember {mutableIntStateOf(s.project.beats)}
    var unit by remember {mutableIntStateOf(s.project.beatUnit)}
    var click by remember {mutableStateOf(false)}
    var taps by remember {mutableStateOf(listOf<Long>())}
    val speed=bpm.toIntOrNull()?.coerceIn(30,300) ?: 120
    LaunchedEffect(click,speed,beats,unit) {
        if(click) withContext(Dispatchers.IO) {
            val tone=ToneGenerator(AudioManager.STREAM_MUSIC,55)
            try {
                val start=SystemClock.elapsedRealtime()
                var n=0
                while(isActive) {
                    tone.startTone(if(n%beats==0)ToneGenerator.TONE_PROP_BEEP2 else ToneGenerator.TONE_PROP_BEEP,55)
                    n++
                    delay(max(1L,start+n*240000L/speed/unit-SystemClock.elapsedRealtime()))
                }
            } finally {tone.release()}
        }
    }
    ToolSheet(tr("节拍工具"),close) {
        OutlinedTextField(bpm,{bpm=it.filter(Char::isDigit).take(3)},singleLine=true,label={Text(tr("速度 BPM"))})
        Slider(speed.toFloat(),{bpm=it.roundToInt().toString()},valueRange=30f..300f)
        Tools {
            for(sig in listOf(2 to 4,3 to 4,4 to 4,6 to 8,7 to 8)) FilterChip(sig==Pair(beats,unit),{beats=sig.first;unit=sig.second},{Text("${sig.first}/${sig.second}")})
        }
        Choices(listOf("点击打拍",if(click)"关节拍器" else "开节拍器","自动估算")) {
            when(it) {
                "点击打拍" -> {
                    val now=SystemClock.elapsedRealtime()
                    taps=if(taps.isEmpty() || now-taps.last()>2000)listOf(now) else (taps+now).takeLast(10)
                    if(taps.size>1)bpm=(60000.0*(taps.size-1)/max(1L,now-taps.first())).roundToInt().coerceIn(30,300).toString()
                }
                "自动估算" -> if(s.project.duration>0){click=false;s.measure()}
                else -> click=!click
            }
        }
        ToggleRow(tr("按节拍吸附"),s.snap){s.snap=it;s.saveView()}
        Button({s.commit(s.project.copy(bpm=speed.toFloat(),beats=beats,beatUnit=unit));close()}){Text(tr("应用到工程"))}
    }
}
