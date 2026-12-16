package io.github.enoogo.audiomass

import audio.tr
import audio.bilingual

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
        markers.put(JSONObject().put("id","m${i+1}").put("time",seconds(m.frame)).put("name",m.name).put("color",m.color).put("loop",m.loop))
    }
    saveAmss(p,dir,file,markers.toString().toByteArray(),checkCancel)
}
fun Session.load(uri: Uri)=task(tr("导入多轨工程")) {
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
                Marker(frames(m.getDouble("time")).coerceIn(0,project.duration),m.optString("name",bilingual("标记","Marker")),
                    m.optString("color","#EE9B48"),m.optBoolean("loop",false))
            })
        } finally { temp.delete() }
    }
    commit(p)
    val selectedTrack=p.tracks.indexOfFirst { t -> t.clips.any { it.id==p.view.selected } }
    select(if(selectedTrack>=0)selectedTrack else p.view.track,p.view.selected.takeIf {selectedTrack>=0})
    range=null
    cursor=p.view.playhead.coerceIn(0,p.duration)
    laneHeight=p.view.rowHeight.roundToInt()
    zoom=(seconds(p.duration)*p.view.pixelsPerSecond/timelineDp).toFloat().coerceIn(1f,8192f)
    viewStart=(cursor-visible/2).coerceIn(0,max(0L,p.duration-visible))
    status=tr("工程已打开")
}

fun Session.applyFx(effect: Effect,value: Float,preview: Boolean,opts: FxSettings=FxSettings()) = task(if(preview)tr("效果试听") else tr("正在应用效果")) {
    val orig=clip ?: error(tr("请先选择片段"))
    val t=track!!
    val part=piece()
    val c=if(preview) part.copy(length=min(part.length,8L*RATE)) else part
    val source=withContext(Dispatchers.IO) {
        val job=coroutineContext.job
        when(effect) {
            Effect.VOICE -> NativeAudio.voice(dir,c) { job.ensureActive() }
            Effect.GRAPHIC, Effect.PARAMETRIC, Effect.LUFS, Effect.STRETCH, Effect.SILENCE, Effect.LOOP,
            Effect.DECLICK, Effect.REPAIR, Effect.AUTOMATE, Effect.LEFT, Effect.RIGHT ->
                studioEffect(dir,c,effect,value,opts) { job.ensureActive() }
            else -> processClip(dir,c,effect,value,opts.knobs) { job.ensureActive() }
        }
    }
    val result=Clip(id(),source,c.start,fadeIn=c.fadeIn,fadeOut=c.fadeOut,gain=c.gain,name=c.name)
    if(preview) {
        try {
            val tmp=Project(listOf(Track(tr("试听"),listOf(result.copy(start=0)))))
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
        status=bilingual("已应用${effect.title}，可撤销","Applied: ${effect.title}. Tap Undo to revert.")
    }
}

fun Session.measure() = task(tr("正在计算响度与频谱")) {
    val span=range ?: Span(0,project.duration)
    val snapshot=project
    report=withContext(Dispatchers.IO) {
        val job=coroutineContext.job
        Mixer(snapshot,DiskReader(dir)).use { mix -> analyze(mix,span) { job.ensureActive() } }
    }
    commandSheet="分析"
}

@Composable
fun MediaTools(s: Session,home: Boolean) {
    val permission=rememberLauncherForActivityResult(RequestPermission()) {
        if(it) s.record() else s.status=tr("未获得麦克风权限，原工程未改变")
    }
    val load=rememberLauncherForActivityResult(OpenDocument()) { if(it!=null)s.load(it) }

    val target=rememberLauncherForActivityResult(StartActivityForResult()) { result ->
        if(result.resultCode==android.app.Activity.RESULT_OK) result.data?.data?.let { s.export(it,s.pendingExport) }
    }
    if(home) {
        Tools {
            FilledTonalButton({permission.launch(android.Manifest.permission.RECORD_AUDIO)}) { Text(tr("录音")) }
            OutlinedButton({load.launch(arrayOf("*/*"))}) {Text(tr("打开工程"))}
            TextButton({s.demo()}) {Text(tr("双轨示例"))}
        }
        Tools {
            OutlinedButton({s.commandSheet="网址"}) {Text(tr("从网址导入"))}
            OutlinedButton({s.commandSheet="标签"}) {Text(tr("ID3 标签"))}
            if(s.project.duration>0) TextButton({s.commandSheet="导出"}) {Text(tr("导出"))}
        }
        HomeExtras(s)
    } else {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            listOf("剪辑","效果","混音","更多").forEach { name ->
                TextButton({s.commandSheet=name},Modifier.weight(1f),enabled=name!="效果" || s.clip!=null,
                    contentPadding=PaddingValues(0.dp)) {Text(tr(name))}
            }
            TextButton({s.commandSheet="导出"},Modifier.weight(1f),enabled=s.project.duration>0,contentPadding=PaddingValues(0.dp)) {Text(tr("导出"))}
        }
        StudioPanels(s)
    }
    if(s.commandSheet=="导出") ExportPanel(s,{s.commandSheet=""}) { name,v ->
        s.pendingExport=v
        s.commandSheet=""
        val mime=if(v.format==Format.M4A)"audio/mp4" else v.format.mime
        val suffix="."+v.format.extension
        val fileName=if(name.endsWith(suffix,true))name else name+suffix
        target.launch(android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(android.content.Intent.CATEGORY_OPENABLE)
            type=mime
            putExtra(android.content.Intent.EXTRA_TITLE,fileName)
        })
    }
}

@Composable
private fun ExportPanel(s: Session,close: ()->Unit,save: (String,Spec)->Unit) {
    var spec by remember { mutableStateOf(Spec(selection=s.range!=null)) }
    var name by remember { mutableStateOf("AudioMass") }
    val types=remember { Format.entries.filter { it.available() } }
    AlertDialog(onDismissRequest=close,title={Text(tr("导出"))},text={
        Column(Modifier.verticalScroll(rememberScrollState())) {
            OutlinedTextField(name,{name=it.take(80)},singleLine=true,label={Text(tr("文件名"))})
            Text(tr("格式"),Modifier.padding(top=12.dp))
            types.chunked(3).forEach { row ->
                Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                    row.forEach { fmt ->
                        FilterChip(spec.format==fmt,{spec=spec.copy(format=fmt)},{ Text(fmt.name) })
                    }
                }
            }
            if(spec.format==Format.AMSS) Text(tr("保存完整多轨工程及素材，支持继续编辑。"))
            else {
                Text(tr("48 kHz · 包含所有可听轨道"))
                Tools {
                    listOf(1,2).forEach { ch ->
                        FilterChip(spec.channels==ch,{spec=spec.copy(channels=ch)},{ Text(if(ch==1)tr("单声道") else tr("立体声")) })
                    }
                }
                if(s.range!=null) Row(verticalAlignment=Alignment.CenterVertically) {
                    Checkbox(spec.selection,{spec=spec.copy(selection=it)});Text(tr("只导出选区"))
                }
                when(spec.format) {
                    Format.WAV -> {
                        Tools { for(b in listOf(16,24,32)) FilterChip(spec.bits==b,{spec=spec.copy(bits=b)},{ Text(if(b==32)tr("32 浮点") else bilingual("$b 位","${b}-bit")) }) }
                        if(spec.bits==16) Row(verticalAlignment=Alignment.CenterVertically) {
                            Checkbox(spec.dither,{spec=spec.copy(dither=it)});Text(tr("TPDF 抖动"))
                        }
                    }
                    Format.FLAC -> {
                        Text(bilingual("压缩等级 ${spec.compression}","Compression level ${spec.compression}"))
                        Slider(spec.compression.toFloat(),{spec=spec.copy(compression=it.roundToInt())},valueRange=0f..8f,steps=7)
                    }
                    else -> {
                        Text(tr("码率（kbps）"))
                        Tools { for(b in listOf(128,192,256)) FilterChip(spec.quality==b,{spec=spec.copy(quality=b)},{Text("$b")}) }
                    }
                }
                if(Format.MP3 !in types) Text(tr("此设备未提供 MP3 编码器"),style=MaterialTheme.typography.bodySmall)
            }
        }
    },confirmButton={Button({save(name.trim().replace('/','_').ifEmpty { "AudioMass" },spec)}) {Text(tr("保存到…"))}},
        dismissButton={TextButton(close) {Text(tr("取消"))}})
}
