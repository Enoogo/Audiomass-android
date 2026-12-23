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
import kotlinx.coroutines.sync.withLock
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
    // Opening an exchange file must not strand the user's unsaved session.
    commit(p)
    clipboard=null
    val selectedTrack=p.tracks.indexOfFirst { t -> t.clips.any { it.id==p.view.selected } }
    select(if(selectedTrack>=0)selectedTrack else p.view.track,p.view.selected.takeIf {selectedTrack>=0})
    range=null
    cursor=p.view.playhead.coerceIn(0,p.duration)
    laneHeight=p.view.rowHeight.roundToInt()
    zoom=(seconds(p.duration)*p.view.pixelsPerSecond/timelineDp).toFloat().coerceIn(1f,8192f)
    viewStart=(cursor-visible/2).coerceIn(0,max(0L,p.duration-visible))
    status=tr("工程已打开")
}

internal fun Session.renderFx(c:Clip,effect:Effect,value:Float,opts:FxSettings,job:Job):Source {
    return when(effect) {
        Effect.SPECTRAL, Effect.PITCH, Effect.TUNE ->
            Spectral.render(dir,c,effect,value,opts.tuning) { job.ensureActive() }
        Effect.VOICE -> NativeAudio.voice(dir,c) { job.ensureActive() }
        Effect.PHASER, Effect.CRUSH, Effect.MULTIBAND,
        Effect.GRAPHIC, Effect.PARAMETRIC, Effect.LUFS, Effect.STRETCH, Effect.SILENCE, Effect.LOOP,
        Effect.DECLICK, Effect.REPAIR, Effect.AUTOMATE, Effect.LEFT, Effect.RIGHT ->
            studioEffect(dir,c,effect,value,opts) { job.ensureActive() }
        else -> processClip(dir,c,effect,value,opts.knobs) { job.ensureActive() }
    }
}

private val previewLock=kotlinx.coroutines.sync.Mutex()

/** Serialize previews, including cleanup when a new slider value arrives. */
internal suspend fun Session.audition(fx:Effect,value:Float,opts:FxSettings,dry:Boolean,ready:()->Unit) {
    val part=piece()
    val c=part.slice(part.start,part.start+min(part.length,8L*RATE))
    previewLock.withLock {
        var temporary:Source?=null
        try {
            val material=if(dry) c else {
                withContext(Dispatchers.IO) {
                    temporary=renderFx(c,fx,value,opts,coroutineContext.job)
                }
                val rendered=checkNotNull(temporary)
                c.copy(source=rendered,offset=0,length=rendered.length)
            }
            val tmp=Project(listOf(Track(tr("试听"),listOf(material.copy(start=0)))))
            ready()
            engine.play(tmp,Span(0,material.length),false) {}
        } finally {
            temporary?.let { source ->
                withContext(NonCancellable+Dispatchers.IO) {
                    File(dir,source.id+".pcm").delete()
                    File(dir,source.id+".peaks").delete()
                }
            }
        }
    }
}

fun Session.applyFx(effect: Effect,value: Float,opts: FxSettings=FxSettings()) = task(tr("正在应用效果")) {
    val orig=clip ?: error(tr("请先选择片段"))
    val t=track!!
    val c=piece()
    val source=previewLock.withLock {
        withContext(Dispatchers.IO) { renderFx(c,effect,value,opts,coroutineContext.job) }
    }
    val result=Clip(id(),source,c.start,fadeIn=c.fadeIn,fadeOut=c.fadeOut,gain=c.gain,name=c.name)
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
fun MediaTools(s: Session,home: Boolean,compact:Boolean=false) {
    val permission=rememberLauncherForActivityResult(RequestPermission()) {
        if(it) s.record() else s.status=tr("未获得麦克风权限，原工程未改变")
    }
    val load=rememberLauncherForActivityResult(OpenDocument()) { if(it!=null)s.load(it) }

    val convert=rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if(uri!=null){ s.pause();s.conversion=uri;s.commandSheet="导出" }
    }
    val activity=androidx.compose.ui.platform.LocalContext.current as MainActivity
    if(home) {
        val items=listOf(
            Triple("打开工程",R.drawable.ms_folder_zip, {load.launch(arrayOf("*/*"))}),
            Triple("双轨示例",R.drawable.ms_library_music, {s.demo()}),
            Triple("从网址导入",R.drawable.ms_link, {s.commandSheet="网址"}),
            Triple("格式转换",R.drawable.ms_transform, {convert.launch(arrayOf("*/*"))}),
            Triple("导入裸 PCM",R.drawable.ms_settings_input_component, {s.commandSheet="PCM"}),
            Triple("ID3 标签",R.drawable.ms_sell, {s.commandSheet="标签"})
        )
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
            for(row in items.chunked(3)) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                for((title,icon,action) in row) Surface(onClick=action,
                    modifier=Modifier.weight(1f).fillMaxHeight(),shape=MaterialTheme.shapes.large,
                    color=MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.heightIn(min=78.dp).padding(horizontal=4.dp,vertical=10.dp),
                        verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally) {
                        Symbol(icon,tint=MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(6.dp))
                        Text(tr(title),style=MaterialTheme.typography.labelLarge,
                            textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
            }
        }
        FolderBrowser(s)
        HomeExtras(s)
    } else {
        val add=rememberLauncherForActivityResult(OpenMultipleDocuments()) { items ->
            if (items.isNotEmpty()) s.importShared(items)
        }
        val append=rememberLauncherForActivityResult(OpenMultipleDocuments()) { items ->
            if (items.isNotEmpty()) s.importShared(items,true)
        }
        fun dispatch(tool:Tool) {
            when(tool.id) {
                "open" -> load.launch(arrayOf("*/*"))
                "convert" -> convert.launch(arrayOf("*/*"))
                "append" -> append.launch(arrayOf("*/*"))
                "import" -> add.launch(arrayOf("*/*"))
                else -> s.runEditorTool(tool)
            }
        }
        EditorDock(s,compact,::dispatch)
        if (s.commandSheet=="工具") ToolDrawer(s,::dispatch)
        StudioPanels(s)
    }
    if(s.commandSheet=="PCM") RawPanel(s)
    if(s.commandSheet=="录音") RecorderPanel(s){permission.launch(android.Manifest.permission.RECORD_AUDIO)}
    if(s.commandSheet=="导出") ExportPanel(s,{s.commandSheet="";s.conversion=null;s.take=null}) { name,v ->
        s.commandSheet=""
        val mime=if(v.format==Format.M4A)"audio/mp4" else v.format.mime
        val suffix="."+v.format.extension
        val fileName=if(name.endsWith(suffix,true))name else name+suffix
        activity.saveAs(android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(android.content.Intent.CATEGORY_OPENABLE)
            type=mime
            putExtra(android.content.Intent.EXTRA_TITLE,fileName)
        },ExportRequest(v,s.conversion,s.take))
    }
}

@Composable
private fun ExportPanel(s: Session,close: ()->Unit,save: (String,Spec)->Unit) {
    val convert=s.conversion!=null || s.take!=null
    var spec by remember { mutableStateOf(Spec(channels=if(s.take!=null && !s.recordStereo)1 else 2,selection=!convert && s.range!=null)) }
    var name by remember { mutableStateOf("AudioMass") }
    val types=remember { Format.entries.filter { it.available() && (!convert || it!=Format.AMSS) } }
    AlertDialog(onDismissRequest=close,title={Text(if(s.take!=null)bilingual("导出录音","Export recording") else if(convert)bilingual("格式转换","Convert file") else tr("导出"))},text={
        Column(Modifier.verticalScroll(rememberScrollState())) {
            OutlinedTextField(name,{name=it.take(80)},singleLine=true,label={Text(tr("文件名"))})
            Text(tr("格式"),Modifier.padding(top=12.dp))
            types.chunked(3).forEach { row ->
                Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                    row.forEach { fmt ->
                        FilterChip(spec.format==fmt,{spec=spec.copy(format=fmt,bits=if(fmt==Format.FLAC)16 else spec.bits,rate=spec.rate.takeIf {it in fmt.rates} ?: RATE)},{ Text(fmt.name) })
                    }
                }
            }
            if(spec.format==Format.AMSS) Text(tr("保存完整多轨工程及素材，支持继续编辑。"))
            else {
                Text(if(s.take!=null)bilingual("录音已另存为草稿","Recording saved as a separate draft") else if(convert)bilingual("单文件转换，当前工程保持不变","Single file · project unchanged")
                    else bilingual("包含所有可听轨道","All audible tracks"))
                RateChooser(spec){spec=it}
                Tools {
                    listOf(1,2).forEach { ch ->
                        FilterChip(spec.channels==ch,{spec=spec.copy(channels=ch)},{ Text(if(ch==1)tr("单声道") else tr("立体声")) })
                    }
                }
                if(!convert && s.range!=null) Row(verticalAlignment=Alignment.CenterVertically) {
                    Checkbox(spec.selection,{spec=spec.copy(selection=it)});Text(tr("只导出选区"))
                }
                when(spec.format) {
                    Format.WAV,Format.PCM,Format.AIFF,Format.AU,Format.CAF,Format.W64 -> {
                        Tools { for(b in listOf(16,24,32)) FilterChip(spec.bits==b,{spec=spec.copy(bits=b)},{ Text(if(b==32)tr("32 浮点") else bilingual("$b 位","${b}-bit")) }) }
                        if(spec.format==Format.PCM) ToggleRow(bilingual("大端字节序","Big endian"),spec.bigEndian){spec=spec.copy(bigEndian=it)}
                        if(spec.bits==16 && spec.format==Format.WAV) Row(verticalAlignment=Alignment.CenterVertically) {
                            Checkbox(spec.dither,{spec=spec.copy(dither=it)});Text(tr("TPDF 抖动"))
                        }
                    }
                    Format.OGG,Format.OPUS -> {
                        Text((if(spec.format==Format.OGG)"Vorbis" else "Opus")+bilingual(" 音质"," quality")+"  ${spec.vbr}/10")
                        Slider(spec.vbr.toFloat(),{spec=spec.copy(vbr=it.roundToInt())},valueRange=0f..10f,steps=9)
                    }
                    Format.FLAC -> {
                        Tools { for(b in listOf(16,24)) FilterChip(spec.bits==b,{spec=spec.copy(bits=b)},{Text("$b bit")}) }
                        Text(bilingual("压缩等级 ${spec.compression}","Compression level ${spec.compression}"))
                        Slider(spec.compression.toFloat(),{spec=spec.copy(compression=it.roundToInt())},valueRange=0f..8f,steps=7)
                    }
                    else -> {
                        Text(tr("码率（kbps）"))
                        Tools { for(b in if(spec.format==Format.MP3)listOf(64,96,128,160,192,224,256,320) else listOf(128,192,256)) FilterChip(spec.quality==b,{spec=spec.copy(quality=b)},{Text("$b")}) }
                    }
                }
                if(Format.MP3 !in types) Text(tr("此设备未提供 MP3 编码器"),style=MaterialTheme.typography.bodySmall)
            }
        }
    },confirmButton={Button({save(name.trim().replace('/','_').ifEmpty { "AudioMass" },spec)}) {Text(tr("保存到…"))}},
        dismissButton={TextButton(close) {Text(tr("取消"))}})
}

@Composable
private fun RateChooser(spec:Spec,change:(Spec)->Unit) {
    var menu by remember {mutableStateOf(false)}
    Box {
        OutlinedButton({menu=true},enabled=spec.format.rates.size>1) {
            Text(bilingual("采样率","Sample rate")+"   ${spec.rate} Hz")
            Symbol(R.drawable.ms_arrow_drop_down)
        }
        DropdownMenu(menu,{menu=false}) {
            spec.format.rates.forEach { rate ->
                DropdownMenuItem({Text("$rate Hz")},{change(spec.copy(rate=rate));menu=false})
            }
        }
    }
}

@Composable
private fun RawPanel(s:Session) {
    var spec by remember {mutableStateOf(Spec(Format.PCM))}
    var fork by remember { mutableStateOf("") }
    val metadata=rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if(uri!=null) s.task(bilingual("读取 SD2 参数","Read SD2 parameters")) {
            val parsed=withContext(Dispatchers.IO) {
                val data=checkNotNull(s.app.contentResolver.openInputStream(uri))
                try { data.use { Sd2.read(it) } }
                catch(e:Exception) { null }
            }
            if(parsed!=null) {
                spec=parsed.spec()
                fork=bilingual("已载入 SD2 参数。请选择配对的声音文件。","SD2 parameters loaded. Choose the matching audio file.")
            } else fork=bilingual("无法读取资源分支，请检查文件或手动设置参数。","Invalid resource fork. Check the file or enter settings manually.")
        }
    }
    val open=rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if(uri!=null) {
            s.commandSheet=""
            s.task(tr("正在解码")) {
                val source=withContext(Dispatchers.IO) {
                    val job=coroutineContext.job
                    s.app.contentResolver.openFileDescriptor(uri,"r")?.use {
                        NativeAudio.readSound(it.fd,s.dir,spec){job.ensureActive()}
                    } ?: error(bilingual("无法读取 PCM 文件","Cannot read raw PCM"))
                }
                val clip=Clip(s.id(),source)
                s.commit(s.project.copy(tracks=s.project.tracks+Track("PCM",listOf(clip))))
                s.select(s.project.tracks.lastIndex)
                s.cursor=0;s.range=null;s.openEditor=true
            }
        }
    }
    ToolSheet(bilingual("导入裸 PCM","Import raw PCM"),{s.commandSheet=""}) {
        RateChooser(spec){spec=it}
        Tools { for(n in 1..2)FilterChip(n==spec.channels,{spec=spec.copy(channels=n)},{Text(if(n==1)tr("单声道") else tr("立体声"))}) }
        Tools {
            for(b in listOf(8,16,24,32)) FilterChip(b==spec.bits && !spec.integer32,
                {spec=spec.copy(bits=b,integer32=false)},{Text(if(b==32)tr("32 浮点") else "$b bit")})
            FilterChip(spec.integer32,{spec=spec.copy(bits=32,integer32=true)},{Text("32 int")})
        }
        ToggleRow(bilingual("大端字节序","Big endian"),spec.bigEndian){spec=spec.copy(bigEndian=it)}
        Text(bilingual("整数使用有符号 PCM。SD2 可先读取配套的资源分支文件，或自行设置大端格式。",
            "Use signed PCM. For SD2, load the resource fork first or set big-endian parameters manually."),
            style=MaterialTheme.typography.bodySmall)
        OutlinedButton({metadata.launch(arrayOf("*/*"))}) {Text(bilingual("读取 SD2 资源分支","Load SD2 resource fork"))}
        if(fork.isNotEmpty())Text(fork)
        Button({open.launch(arrayOf("*/*"))}){Text(bilingual("选取声音文件","Choose audio data"))}
    }
}

@Composable
private fun RecorderPanel(s:Session,start:()->Unit) {
    var separate by remember {mutableStateOf(s.activePage=="项目")}
    val devices=remember {
        s.app.getSystemService(android.media.AudioManager::class.java)
            .getDevices(android.media.AudioManager.GET_DEVICES_INPUTS)
            .filter { it.type in listOf(3,7,11,12,15,22,26) }
    }
    val close={s.commandSheet=""}
    ToolSheet(tr("录音"),close) {
        ToggleRow(bilingual("独立录音 · 另存草稿","Separate recording · save draft"),separate){separate=it}
        if(!separate && s.cursor<s.project.duration) {
            ToggleRow(bilingual("边听伴奏边录音","Play backing tracks while recording"),s.backing){s.backing=it}
            if(s.backing) {
                Text(bilingual("从指针播放其他可听轨道，建议戴耳机。提前补偿只裁去录入开头，不移动原轨。",
                    "Other audible tracks play from the cursor. Use headphones. Compensation trims the start of the take only."),
                    style=MaterialTheme.typography.bodySmall)
                Adjust(bilingual("伴奏音量","Backing gain"),s.monitorGain,0f..1f){s.monitorGain=it}
                Text(bilingual("提前补偿 ${s.compensationMs} ms","Latency trim ${s.compensationMs} ms"))
                Slider(s.compensationMs.toFloat(),{s.compensationMs=it.roundToInt()},valueRange=0f..500f,
                    onValueChangeFinished={s.preferences.edit().putInt("compensation",s.compensationMs).apply()})
            }
        }
        Text(bilingual("输入设备 · 连接 USB 麦克风后重新打开","Input · reopen after connecting a USB mic"))
        FilterChip(s.recordDevice==0,{s.recordDevice=0},{Text(bilingual("跟随系统","System default"))})
        for(device in devices) {
            val type=when(device.type) {
                11,12,22 -> "USB"
                7,26 -> "Bluetooth"
                15 -> bilingual("内置","Built-in")
                else -> bilingual("耳机","Headset")
            }
            FilterChip(s.recordDevice==device.id,{s.recordDevice=device.id},{Text("$type · "+device.productName)})
        }
        ToggleRow(tr("立体声"),s.recordStereo){s.recordStereo=it}
        Adjust(bilingual("输入增益 ×","Input gain ×"),s.recordGain,.1f..4f){s.recordGain=it}
        Text(bilingual("录音时请保持前台。设备须支持所选通道。","Keep the app open. The device must support the selected channels."))
        Button({s.independent=separate;close();start()},enabled=s.recordDevice==0 || devices.any {it.id==s.recordDevice}) {
            Text(bilingual("开始录音","Start recording"))
        }
    }
}
