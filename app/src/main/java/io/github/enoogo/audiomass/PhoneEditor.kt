package io.github.enoogo.audiomass

import audio.tr
import audio.bilingual

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import audio.*
import kotlin.math.*

fun Session.moveTo(i:Int,at:Long) {
    val c=clip ?: error(tr("请先选择片段"))
    require(i in project.tracks.indices)
    if(index==i) editClip { it.copy(start=at) } else {
        val from=index
        val value=project.copy(tracks=project.tracks.mapIndexed { j,t -> when(j) {
            from -> t.copy(clips=t.clips-c)
            i -> t.copy(clips=t.clips+c.copy(start=at))
            else -> t
        } })
        commit(value)
        select(i,c.id)
    }
    cursor=at;range=null
}

@Composable
fun PhoneEditor(s:Session,multi:Boolean) {
    var mode by remember { mutableStateOf("选区") }
    val t=s.track
    val cs=MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val short=s.compact || maxHeight<400.dp
        val combined=short && maxWidth>=550.dp
        SideEffect {s.timelineDp=maxWidth.value.coerceAtLeast(1f)}
        Column(Modifier.fillMaxSize()) {
            if(t==null) {
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally) {
                    Text(if(multi)tr("开始多轨混音") else tr("开始波形编辑"),style=MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(18.dp))
                    ImportButton(s) {}
                    TextButton({s.demo()}) { Text(tr("加载双轨示例")) }
                }
            } else {
                if(short) Row(Modifier.fillMaxWidth().height(48.dp),verticalAlignment=Alignment.CenterVertically) {
                    listOf("选区","移动","平移").forEach { m-> LaneButton(m,mode==m){mode=m} }
                    val showDuration=combined
                    val readout by remember(s) { derivedStateOf { if(s.playing) s.cursor/4800*4800 else s.cursor } }
                    Text(time(readout)+if(showDuration)"  /  "+time(s.project.duration) else "",
                        Modifier.weight(1f).clickable {s.commandSheet="时间"},maxLines=1,
                        textAlign=androidx.compose.ui.text.style.TextAlign.Center,
                        style=MaterialTheme.typography.labelSmall,fontFamily=FontFamily.Monospace)
                    ZoomPair(s)
                } else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                        listOf("选区","移动","平移").forEach { m ->
                            FilterChip(mode==m,{mode=m},{Text(tr(m))},Modifier.padding(end=4.dp))
                        }
                    }
                    ZoomPair(s)
                }
                if(!short && s.rulers) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                    for(v in listOf(s.viewStart,s.viewStart+s.visible/2,s.viewStart+s.visible)) {
                        Text(s.project.rulerText(v,s.rulerMode),style=MaterialTheme.typography.labelSmall,
                            fontFamily=FontFamily.Monospace,modifier=Modifier.weight(1f),maxLines=1,
                            textAlign=when(v) {
                                s.viewStart -> androidx.compose.ui.text.style.TextAlign.Start
                                s.viewStart+s.visible -> androidx.compose.ui.text.style.TextAlign.End
                                else -> androidx.compose.ui.text.style.TextAlign.Center
                            })
                    }
                }
                LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    val indices=if(multi)s.project.tracks.indices.toList() else listOf(s.index)
                    items(indices,key={it}) { i ->
                        val tr=s.project.tracks.getOrNull(i) ?: return@items
                        Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(
                            if(i==s.index)cs.secondaryContainer.copy(.54f) else cs.surfaceContainerLow)) {
                            Row(Modifier.fillMaxWidth().height(48.dp),verticalAlignment=Alignment.CenterVertically) {
                                Text("${i+1}  "+tr.name,Modifier.weight(1f).clickable {s.select(i);s.commandSheet="混音"}.padding(10.dp),
                                    style=MaterialTheme.typography.titleSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
                                LaneButton(tr("静音"),tr.mute) {s.select(i);s.update(tr.copy(mute=!tr.mute))}
                                LaneButton(tr("独奏"),tr.solo) {s.select(i);s.update(tr.copy(solo=!tr.solo))}
                                if(multi)LaneButton(tr("待录"),tr.armed) {s.select(i);s.commit(s.project.copy(
                                    tracks=s.project.tracks.mapIndexed { j,r -> r.copy(armed=i==j && !tr.armed) }))}
                            }
                    Timeline(s,i,mode,!multi && !short)
                        }
                    }
                    item {
                        Tools {
                            ImportButton(s) {}
                            ImportButton(s,true) {}
                            TextButton({s.addLane()}) {Text(tr("空白轨"))}
                        }
                    }
                }
                if(!short) {
                    val caption=s.range?.let { bilingual("选区  ${time(it.start)} – ${time(it.end)}","Selection  ${time(it.start)} – ${time(it.end)}") } ?: when(mode) {
                        "移动" -> tr("拖动片段调整时间或移到其他轨道")
                        "平移" -> tr("双指缩放 · 单指平移")
                        else -> tr("拖动选区 · 轻触定位 · 双击选中片段")
                    }
                    Text(caption,style=MaterialTheme.typography.bodySmall,color=cs.onSurfaceVariant,
                        modifier=Modifier.fillMaxWidth().clickable {s.commandSheet="时间"}.padding(vertical=6.dp))
                    TransportReadout(s)
                }
            }
            HorizontalDivider()
            if (combined) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)){Transport(s)}
                    Box(Modifier.weight(1f)){MediaTools(s,false,true)}
                }
            } else {
                Transport(s)
                MediaTools(s,false,short)
            }
        }
    }
}

@Composable
private fun ZoomPair(s:Session) {
    IconButton({s.transform(.5f)}) { Symbol(R.drawable.ms_zoom_out,bilingual("缩小","Zoom out")) }
    IconButton({s.transform(2f)}) { Symbol(R.drawable.ms_zoom_in,bilingual("放大","Zoom in")) }
}

@Composable
private fun Transport(s:Session) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceEvenly) {
        IconButton({s.pause();s.cursor=s.range?.start ?: 0}){ Symbol(R.drawable.ms_skip_previous,tr("起点")) }
        IconButton({s.seek(s.cursor-5*RATE)}){ Symbol(R.drawable.ms_replay_5,bilingual("后退 5 秒","Back 5 seconds")) }
        FilledIconButton(s::toggle,enabled=s.project.duration>0) {
            androidx.compose.animation.Crossfade(s.playing,label="Play state") { playing ->
                if(playing) Symbol(R.drawable.ms_pause,tr("暂停")) else Symbol(R.drawable.ms_play_arrow,tr("播放"))
            }
        }
        IconButton({s.seek(s.cursor+5*RATE)}){ Symbol(R.drawable.ms_forward_5,bilingual("前进 5 秒","Forward 5 seconds")) }
        FilledTonalIconToggleButton(s.loop,{s.pause();s.loop=it}){ Symbol(R.drawable.ms_repeat,tr("循环")) }
        IconButton({s.commandSheet="录音"}) { Symbol(R.drawable.ms_mic,tr("录音"),tint=MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun TransportReadout(s:Session) {
    val shown by remember(s) { derivedStateOf { if(s.playing) s.cursor/4800*4800 else s.cursor } }
    Row(verticalAlignment=Alignment.CenterVertically) {
        Text(time(shown),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
        Slider(if(s.project.duration==0L) 0f else shown.toFloat()/s.project.duration,
            {s.pause();s.cursor=(s.project.duration.toDouble()*it).roundToLong()},Modifier.weight(1f))
        Text(time(s.project.duration),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.labelMedium)
    }
    val cs=MaterialTheme.colorScheme
    Canvas(Modifier.fillMaxWidth().height(4.dp)) {
        if(s.playing) for(ch in 0..1) {
            val v=s.levels[ch]
            val w=(size.width-4.dp.toPx())*.5f
            val offset=androidx.compose.ui.geometry.Offset((w+4.dp.toPx())*ch,0f)
            drawRect(cs.surfaceVariant,offset,androidx.compose.ui.geometry.Size(w,size.height))
            drawRect(if(v>=1f)cs.error else cs.primary,offset,androidx.compose.ui.geometry.Size(w*v.coerceIn(0f,1f),size.height))
        }
    }
}

@Composable
fun LaneButton(name:String,on:Boolean,click:()->Unit) {
    TextButton(click,Modifier.size(48.dp),contentPadding=PaddingValues(0.dp),colors=ButtonDefaults.textButtonColors(
        containerColor=if(on)MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent,
        contentColor=if(on)MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant)) {
        Text(tr(name),style=MaterialTheme.typography.labelMedium)
    }
}
internal fun Session.addLane() {
    commit(project.copy(tracks=project.tracks+Track(bilingual("音轨 ${project.tracks.size+1}","Track ${project.tracks.size+1}"),emptyList())))
    select(project.tracks.lastIndex)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolSheet(name:String,close:()->Unit,content:@Composable ColumnScope.()->Unit) {
    ModalBottomSheet(onDismissRequest=close,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal=18.dp).imePadding()) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(tr(name),Modifier.weight(1f),style=MaterialTheme.typography.headlineSmall)
                TextButton(close) {Text(tr("完成"))}
            }
            Column(Modifier.fillMaxWidth().weight(1f,fill=false).verticalScroll(rememberScrollState()).padding(bottom=20.dp),
                verticalArrangement=Arrangement.spacedBy(8.dp),content=content)
        }
    }
}

@Composable
fun Choices(names:List<String>,cols:Int=if(Copy.english)2 else 3,action:(String)->Unit) {
    for(row in names.chunked(cols)) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        for(name in row) FilledTonalButton({action(name)},Modifier.weight(1f).heightIn(min=48.dp),contentPadding=PaddingValues(4.dp)) {Text(tr(name))}
        repeat(cols-row.size) {Spacer(Modifier.weight(1f))}
    }
}

@Composable
fun StudioPanels(s:Session) {
    val sheet=s.commandSheet
    val close={s.commandSheet=""}
    if (sheet.startsWith("fx-")) {
        tools[sheet]?.fx?.let { EffectsSheet(s,close,it) }
        return
    }
    when(sheet) {
        "分轨导出" -> StemsPanel(s,close)
        "效果链" -> ChainSheet(s,close)
        "保存草稿" -> SaveDraftDialog(s,close=close)
        "片段属性" -> ClipInspector(s,close)
        "声道与峰值" -> ChannelPanel(s,close)
        "性能统计" -> StatsPanel(s,close)
        "采样点" -> SampleEditor(s,close)
        "时间" -> SelectionDialog(s,close)
        "效果" -> EffectsSheet(s,close)
        "分析" -> AnalysisSheet(s,close)
        "节拍" -> TempoSheet(s,close)
        "混音" -> ToolSheet("混音器",close) { MixerPanel(s) }
        "标记" -> ToolSheet(tr("时间标记"),close) { Markers(s) }
        "剪辑" -> ToolSheet("剪辑",close) {
            Text(s.clip?.let { bilingual("片段  ${time(it.start)} – ${time(it.end)}","Clip  ${time(it.start)} – ${time(it.end)}") } ?: tr("请轻触波形选择片段"))
            s.clip?.let { c ->
                var name by remember(c.id) {mutableStateOf(c.name.ifBlank {s.track?.name.orEmpty()})}
                OutlinedTextField(name,{name=it.take(65)},label={Text(tr("片段名称"))},singleLine=true,
                    trailingIcon={TextButton({ s.guard { s.editClip { it.copy(name=name) } } }) {Text(tr("改名"))}})
            }
            val edits=listOf("split","cut","copy","paste","delete","crop","properties","silence","duplicate","move",
                "crossfade","markers","zero","time","sample","selectClip","selectSong","clear","visible","openClip")
                .map(tools::getValue)
            Choices(edits.map { it.name }+listOf("淡入","淡出")) { cmd ->
                close()
                if(cmd=="淡入" || cmd=="淡出") s.applyFx(if(cmd=="淡入")Effect.IN else Effect.OUT,0f)
                else s.runEditorTool(edits.first { it.name==cmd })
            }
            if(s.clip!=null && s.project.tracks.size>1) {
                Text(tr("移至其他轨道"))
                for((i,t) in s.project.tracks.withIndex()) if(i!=s.index) {
                    OutlinedButton({s.guard {s.moveTo(i,s.clip!!.start)};close()},Modifier.fillMaxWidth()) {Text(t.name)}
                }
            }
        }
        "静音时长" -> ToolSheet("插入静音",close) {
            var secs by remember {mutableStateOf("1")}
            OutlinedTextField(secs,{secs=it},label={Text(tr("秒"))},singleLine=true)
            Button({s.guard {
                val length=frames(secs.toDouble())
                require(length in 1..RATE*3600L) {tr("请输入 0 到 3600 秒之间的时长")}
                val track=s.track ?: error(tr("请选择轨道"))
                val silence=Clip(s.id(),Source("silence",length),s.cursor)
                s.update(track.insert(s.cursor,length,silence,s::id))
                close()
            }}) { Text(tr("插入")) }
        }
        "实时频谱" -> LiveAnalysis(s,close)
        "视图设置" -> ToolSheet("视图设置",close) {
            DisposableEffect(s) { onDispose { s.saveView() } }
            ToggleRow(bilingual("紧凑视图","Compact view"),s.compact){s.compact=it}
            ToggleRow(bilingual("上左下右分色","L above, R below"),s.stereoColors){s.stereoColors=it}
            ToggleRow(tr("跟随播放指针"),s.follow){s.follow=it}
            ToggleRow(tr("显示时间标尺"),s.rulers){s.rulers=it}
            Text(bilingual("标尺单位","Ruler units"),style=MaterialTheme.typography.titleSmall)
            val modes=listOf(bilingual("时钟","Clock"),tr("秒"),bilingual("帧","Frames"),bilingual("小节","Bars"))
            Tools {
                Ruler.entries.forEachIndexed { i,r ->
                    FilterChip(s.rulerMode==r,{s.rulerMode=r},{Text(modes[i])})
                }
            }
            ToggleRow(tr("波形分隔线"),s.separators){s.separators=it}
            ToggleRow(bilingual("松手时吸附到过零点","Snap selection to zero crossings"),s.zeroSnap){
                s.zeroSnap=it
                s.preferences.edit().putBoolean("zeroSnap",it).apply()
            }
            ToggleRow(tr("按节拍吸附"),s.snap){s.snap=it}
            Text(bilingual("轨道高度  ${s.laneHeight} dp","Track height  ${s.laneHeight} dp"))
            Slider(s.laneHeight.toFloat(),{s.laneHeight=it.toInt()},valueRange=64f..220f)
        }
        "网址","标签" -> HomeExtras(s)
    }
}
@Composable
fun ToggleRow(name:String,checked:Boolean,change:(Boolean)->Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Text(tr(name),Modifier.weight(1f));Switch(checked,change)
    }
}
@Composable
private fun MixerPanel(s:Session) {
    var confirm by remember { mutableStateOf(false) }
    DisposableEffect(s){ onDispose {s.monitor(s.project)} }
    Row(verticalAlignment=Alignment.CenterVertically) {
        Button(s::toggle,enabled=s.project.duration>0){Text(if(s.playing)tr("暂停") else tr("播放"))}
        TextButton(s::undo,enabled=s.undoCount>0){Text(tr("撤销"))}
        TextButton(s::redo,enabled=s.redoCount>0){Text(tr("重做"))}
    }
    Adjust(tr("主音量"),s.project.master,0f..2f,{s.monitor(s.project.copy(master=it))}) {s.commit(s.project.copy(master=it))}
    if(s.project.tracks.isEmpty()) Text(tr("请先添加音轨"))
    for((i,t) in s.project.tracks.withIndex()) {
        Card {
            Column(Modifier.padding(12.dp)) {
                var name by remember(i,t.name) {mutableStateOf(t.name)}
                OutlinedTextField(name,{name=it.take(60)},singleLine=true,label={Text(bilingual("音轨 ${i+1}","Track ${i+1}"))},
                    trailingIcon={TextButton({s.select(i);s.update(t.copy(name=name))}) {Text(tr("改名"))}})
                val cs=MaterialTheme.colorScheme
                Canvas(Modifier.fillMaxWidth().height(8.dp).background(cs.surfaceVariant)) {
                    val peak=if(s.playing)s.lanePeaks.getOrElse(i){0f} else 0f
                    drawRect(if(peak>1f)cs.error else cs.primary,size=androidx.compose.ui.geometry.Size(size.width*peak.coerceIn(0f,1f),size.height))
                }
                Adjust(tr("音量"),t.volume,0f..2f,{s.monitor(s.project.replace(i,t.copy(volume=it)))}) {s.select(i);s.update(t.copy(volume=it))}
                Adjust(tr("声像"),t.pan,-1f..1f,{s.monitor(s.project.replace(i,t.copy(pan=it)))}) {s.select(i);s.update(t.copy(pan=it))}
                Adjust(tr("轨高倍数"),t.height,.5f..2f) {s.select(i);s.update(t.copy(height=it))}
                Tools {
                    LaneButton(tr("静音"),t.mute){s.select(i);s.update(t.copy(mute=!t.mute))}
                    LaneButton(tr("独奏"),t.solo){s.select(i);s.update(t.copy(solo=!t.solo))}
                    for(cmd in listOf("上移","下移")) LaneButton(cmd,false){s.select(i);s.command(cmd)}
                    LaneButton("删除",false){s.select(i);confirm=true}
                }
            }
        }
    }
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text(tr("删除轨道？"))},text={Text(s.track?.name ?: "")},
        confirmButton={TextButton({confirm=false;s.command("删除轨道")}){Text(tr("删除"))}},
        dismissButton={TextButton({confirm=false}){Text(tr("取消"))}})
}
@Composable
private fun Markers(s:Session) {
    val marks=s.project.markers.sortedBy {it.frame}
    FilledTonalButton({s.command("加标记")}) {Text(bilingual("在 ${time(s.cursor)} 添加","Add at ${time(s.cursor)}"))}
    for((i,m) in marks.withIndex()) key(m) {
        var name by remember(m){mutableStateOf(m.name)}
        fun change(to:Marker) {s.commit(s.project.copy(markers=s.project.markers.map {if(it==m)to else it}))}
        OutlinedTextField(name,{name=it.take(48)},label={Text(time(m.frame))},singleLine=true,
            trailingIcon={TextButton({change(m.copy(name=name))}){Text(tr("改名"))}})
        Tools {
            TextButton({s.pause();s.cursor=m.frame.coerceIn(0,s.project.duration);s.commandSheet=""}) {Text(tr("跳转"))}
            TextButton({
                val b=marks.drop(i+1).firstOrNull {it.frame>m.frame}?.frame ?: s.project.duration
                if(b>m.frame && b<=s.project.duration) {
                    s.pause();change(m.copy(loop=true));s.range=Span(m.frame,b);s.cursor=m.frame;s.loop=true;s.commandSheet=""
                }
            }) {Text(tr("循环到下一标记"))}
            TextButton({s.commit(s.project.copy(markers=s.project.markers-m))}){Text(tr("删除"))}
        }
        Row {
            for(hex in listOf("#EE9B48","#4199ED","#23B189","#D64268","#9163DA")) {
                TextButton({change(m.copy(color=hex))},Modifier.size(48.dp),contentPadding=PaddingValues(0.dp)) {
                    Symbol(if(m.color==hex)R.drawable.ms_radio_button_checked else R.drawable.ms_circle,hex,
                        tint=androidx.compose.ui.graphics.Color(android.graphics.Color.parseColor(hex)))
                }
            }
        }
    }
}
