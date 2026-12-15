package io.github.enoogo.audiomass

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.dp
import audio.*
import java.io.File
import kotlinx.coroutines.*
import org.json.*
import kotlin.math.*

fun writeSession(p: Project,dir: File,file: File,checkCancel: ()->Unit) {
    val markers=JSONArray()
    p.markers.forEachIndexed { i,m ->
        markers.put(JSONObject().put("id","m${i+1}").put("time",seconds(m.frame)).put("name",m.name))
    }
    saveAmss(p,dir,file,markers.toString().toByteArray(),checkCancel)
}
fun Session.load(uri: Uri)=task("导入多轨工程") {
    val first=reserveIds()
    val p=withContext(Dispatchers.IO) {
        val temp=File.createTempFile("session",".tmp",app.cacheDir)
        try {
            app.contentResolver.openInputStream(uri)!!.use { input ->
                temp.outputStream().use { out ->
                    val buf=ByteArray(65536)
                    while(true) {
                        ensureActive()
                        val count=input.read(buf)
                        if(count<0) break
                        out.write(buf,0,count)
                    }
                }
            }
            val job=coroutineContext.job
            val (project,bytes)=loadAmss(temp,dir,first) { job.ensureActive() }
            val markers=if(bytes.isEmpty()) JSONArray() else JSONArray(String(bytes))
            project.copy(markers=List(markers.length()) { i ->
                val m=markers.getJSONObject(i)
                Marker(frames(m.getDouble("time")).coerceIn(0,project.duration),m.optString("name","标记"))
            })
        } finally { temp.delete() }
    }
    commit(p);select(0);cursor=0;range=null;zoom=1f;viewStart=0
    status="工程已打开"
}

private fun Session.applyFx(effect: Effect,value: Float,preview: Boolean) = task(if(preview)"效果试听" else "正在应用效果") {
    val orig=clip ?: error("请先选择片段")
    val t=track!!
    val part=piece()
    val c=if(preview) part.copy(length=min(part.length,8L*RATE)) else part
    val source=withContext(Dispatchers.IO) {
        val job=coroutineContext.job
        processClip(dir,c,effect,value) { job.ensureActive() }
    }
    val result=Clip(id(),source,c.start,fadeIn=c.fadeIn,fadeOut=c.fadeOut,gain=c.gain)
    if(preview) {
        try {
            val tmp=Project(listOf(Track("试听",listOf(result.copy(start=0)))))
            engine.play(tmp,Span(0,source.length),false) {}
        } finally {
            File(dir,source.id+".pcm").delete()
            File(dir,source.id+".peaks").delete()
        }
    } else {
        val delta=result.length-c.length
        val items=mutableListOf<Clip>()
        for(item in t.clips) {
            if(item==orig) {
                if(c.start>orig.start) items+=orig.slice(orig.start,c.start)
                items+=result
                if(c.end<orig.end)items+=orig.slice(c.end,orig.end,id()).copy(start=result.end)
            } else if(item.start>=c.end) items+=item.copy(start=item.start+delta)
            else items+=item
        }
        update(t.copy(clips=items))
        select(index,result.id)
        range=Span(result.start,result.end)
        cursor=result.start
        status="已应用${effect.title}，可撤销"
    }
}

private fun Session.measure()=task("分析电平") {
    val span=range ?: Span(0,project.duration)
    val m=withContext(Dispatchers.IO) {
        val meter=Meter()
        val x=FloatArray(BLOCK*2)
        Mixer(project,DiskReader(dir)).use { mix ->
            var pos=span.start
            while(pos<span.end) {
                ensureActive()
                val n=min(span.end-pos,BLOCK.toLong()).toInt()
                mix.render(pos,n,x);meter.measure(x,n);pos+=n
            }
        }
        meter
    }
    fun db(x: Float)=if(x<1e-7f)"−∞" else "%.1f".format(20*log10(x))
    status="峰值 ${db(m.peak)} dBFS    RMS ${db(m.rms)} dBFS"
}

@Composable
fun MediaTools(s: Session,home: Boolean) {
    val permission=rememberLauncherForActivityResult(RequestPermission()) {
        if(it) s.record() else s.status="未获得麦克风权限，原工程未改变"
    }
    val load=rememberLauncherForActivityResult(OpenDocument()) { if(it!=null)s.load(it) }
    var effect by remember { mutableStateOf(false) }
    var export by remember { mutableStateOf(false) }
    var spec by remember { mutableStateOf(Spec()) }
    val target=rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) {
        if(it!=null) s.export(it,spec)
    }
    Tools {
        FilledTonalButton({permission.launch(android.Manifest.permission.RECORD_AUDIO)}) {
            Text(if(s.project.tracks.any { it.armed }) "录入待录轨" else "录音",color=MaterialTheme.colorScheme.error)
        }
        if(!home) OutlinedButton({effect=true},enabled=s.clip!=null) {Text("效果器")}
        if(s.project.duration>0) Button({export=true}) {Text("导出")}
        if(home) {
            OutlinedButton({load.launch(arrayOf("*/*"))}) {Text("打开 .amss")}
        } else OutlinedButton({s.measure()},enabled=s.project.duration>0) {Text("电平分析")}
    }
    if(home) TextButton({s.demo()}) {Text("加入双轨示例")}
    if(effect) EffectPanel(s) {effect=false}
    if(export) ExportPanel(s,{export=false}) { name,v ->
        spec=v
        export=false
        target.launch(name+"."+v.format.extension)
    }
}

@Composable
private fun EffectPanel(s: Session,close: ()->Unit) {
    var fx by remember { mutableStateOf(Effect.GAIN) }
    val prefs=remember { s.app.getSharedPreferences("effects",0) }
    var value by remember(fx) { mutableFloatStateOf(prefs.getFloat(fx.name,fx.initial)) }
    AlertDialog(onDismissRequest=close,title={Text("片段效果")},text={
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("作用于所选片段与选区重合的部分，试听最多 8 秒。",style=MaterialTheme.typography.bodySmall)
            Effect.entries.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    for(item in row) FilterChip(fx==item,{fx=item},{Text(item.title)},Modifier.weight(1f))
                }
            }
            if(fx.min<fx.max) {
                Text(fx.title+"  "+"%.2f".format(value)+" "+fx.unit)
                Slider(value,{value=it},valueRange=fx.min..fx.max)
                TextButton({value=fx.initial}) {Text("恢复默认值")}
            }
        }
    },confirmButton={
        TextButton({s.applyFx(fx,value,true)}) {Text("试听")}
        Button({prefs.edit().putFloat(fx.name,value).apply(); close(); s.applyFx(fx,value,false)}) {Text("应用")}
    },dismissButton={TextButton(close){Text("关闭")}})
}

@Composable
private fun ExportPanel(s: Session,close: ()->Unit,save: (String,Spec)->Unit) {
    var spec by remember { mutableStateOf(Spec(selection=s.range!=null)) }
    var name by remember { mutableStateOf("AudioMass") }
    val types=remember { Format.entries.filter { it.available() } }
    AlertDialog(onDismissRequest=close,title={Text("导出")},text={
        Column(Modifier.verticalScroll(rememberScrollState())) {
            OutlinedTextField(name,{name=it.take(80)},singleLine=true,label={Text("文件名")})
            Text("格式",Modifier.padding(top=12.dp))
            types.chunked(3).forEach { row ->
                Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                    row.forEach { fmt ->
                        FilterChip(spec.format==fmt,{spec=spec.copy(format=fmt)},{ Text(fmt.name) })
                    }
                }
            }
            if(spec.format==Format.AMSS) Text("保存完整多轨工程及素材，支持继续编辑。")
            else {
                Text("48 kHz · 包含所有可听轨道")
                Tools {
                    listOf(1,2).forEach { ch ->
                        FilterChip(spec.channels==ch,{spec=spec.copy(channels=ch)},{ Text(if(ch==1)"单声道" else "立体声") })
                    }
                }
                if(s.range!=null) Row(verticalAlignment=Alignment.CenterVertically) {
                    Checkbox(spec.selection,{spec=spec.copy(selection=it)});Text("只导出选区")
                }
                when(spec.format) {
                    Format.WAV -> {
                        Tools { for(b in listOf(16,24,32)) FilterChip(spec.bits==b,{spec=spec.copy(bits=b)},{ Text(if(b==32)"32 浮点" else "$b 位") }) }
                        if(spec.bits==16) Row(verticalAlignment=Alignment.CenterVertically) {
                            Checkbox(spec.dither,{spec=spec.copy(dither=it)});Text("TPDF 抖动")
                        }
                    }
                    Format.FLAC -> {
                        Text("压缩等级 ${spec.compression}")
                        Slider(spec.compression.toFloat(),{spec=spec.copy(compression=it.roundToInt())},valueRange=0f..8f,steps=7)
                    }
                    else -> {
                        Text("码率（kbps）")
                        Tools { for(b in listOf(128,192,256)) FilterChip(spec.quality==b,{spec=spec.copy(quality=b)},{Text("$b")}) }
                    }
                }
                if(Format.MP3 !in types) Text("此设备未提供 MP3 编码器",style=MaterialTheme.typography.bodySmall)
            }
        }
    },confirmButton={Button({save(name.trim().replace('/','_').ifEmpty { "AudioMass" },spec)}) {Text("保存到…")}},
        dismissButton={TextButton(close) {Text("取消")}})
}
