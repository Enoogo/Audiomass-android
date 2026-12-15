package io.github.enoogo.audiomass

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import audio.*
import kotlin.math.*

fun Session.moveTo(i:Int,at:Long) {
    val c=clip ?: error("请先选择片段")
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
    val mic=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if(it)s.record() else s.status="需要麦克风权限才能录音"
    }
    val t=s.track
    val cs=MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val short=maxHeight<400.dp
        SideEffect {s.timelineDp=maxWidth.value.coerceAtLeast(1f)}
        Column(Modifier.fillMaxSize()) {
            if(t==null) {
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally) {
                    Text(if(multi)"开始多轨混音" else "开始波形编辑",style=MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(18.dp))
                    ImportButton(s) {}
                    TextButton({s.demo()}) { Text("加载双轨示例") }
                }
            } else {
                if(short) Row(Modifier.fillMaxWidth().height(48.dp),verticalAlignment=Alignment.CenterVertically) {
                    listOf("选区","移动","平移").forEach { m-> LaneButton(m,mode==m){mode=m} }
                    Spacer(Modifier.weight(1f))
                    Text(time(s.cursor)+"  /  "+time(s.project.duration),
                        Modifier.clickable {s.commandSheet="时间"},style=MaterialTheme.typography.labelMedium,fontFamily=FontFamily.Monospace)
                    Spacer(Modifier.weight(1f))
                    LaneButton("−",false){s.transform(.5f)}
                    LaneButton("＋",false){s.transform(2f)}
                } else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    listOf("选区","移动","平移").forEach { m ->
                        FilterChip(mode==m,{mode=m},{Text(m)},Modifier.padding(end=4.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton({s.transform(.5f)},Modifier.size(48.dp),contentPadding=PaddingValues(0.dp)) { Text("−",style=MaterialTheme.typography.titleLarge) }
                    TextButton({s.transform(2f)},Modifier.size(48.dp),contentPadding=PaddingValues(0.dp)) { Text("＋",style=MaterialTheme.typography.titleLarge) }
                }
                if(!short && s.rulers) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                    for(v in listOf(s.viewStart,s.viewStart+s.visible/2,s.viewStart+s.visible)) {
                        Text(time(v),style=MaterialTheme.typography.labelSmall,fontFamily=FontFamily.Monospace)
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
                                LaneButton("静音",tr.mute) {s.select(i);s.update(tr.copy(mute=!tr.mute))}
                                LaneButton("独奏",tr.solo) {s.select(i);s.update(tr.copy(solo=!tr.solo))}
                                if(multi)LaneButton("待录",tr.armed) {s.select(i);s.commit(s.project.copy(
                                    tracks=s.project.tracks.mapIndexed { j,r -> r.copy(armed=i==j && !tr.armed) }))}
                            }
                    Timeline(s,i,mode,!multi && !short)
                        }
                    }
                    item {
                        Tools {
                            ImportButton(s) {}
                            ImportButton(s,true) {}
                            TextButton({s.addLane()}) {Text("空白轨")}
                        }
                    }
                }
                if(!short) {
                    val caption=s.range?.let { "选区  ${time(it.start)} – ${time(it.end)}" } ?: when(mode) {
                        "移动" -> "拖动片段调整时间或移到其他轨道"
                        "平移" -> "双指缩放 · 单指平移"
                        else -> "拖动选区 · 轻触定位 · 双击选中片段"
                    }
                    Text(caption,style=MaterialTheme.typography.bodySmall,color=cs.onSurfaceVariant,
                        modifier=Modifier.fillMaxWidth().clickable {s.commandSheet="时间"}.padding(vertical=6.dp))
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text(time(s.cursor),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.labelMedium,color=cs.primary)
                        Slider(if(s.project.duration==0L) 0f else s.cursor.toFloat()/s.project.duration,
                            {s.pause();s.cursor=(s.project.duration.toDouble()*it).roundToLong()},Modifier.weight(1f))
                        Text(time(s.project.duration),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.labelMedium)
                    }
                    if(s.playing) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                        s.levels.forEach { v ->
                            LinearProgressIndicator(progress={v.coerceIn(0f,1f)},modifier=Modifier.weight(1f),
                                color=if(v>=1f)cs.error else cs.primary)
                        }
                    }
                }
            }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
                LaneButton("起点",false) {s.pause();s.cursor=s.range?.start ?: 0}
                LaneButton("−5s",false) {s.seek(s.cursor-5*RATE)}
                Button(s::toggle,enabled=s.project.duration>0,contentPadding=PaddingValues(horizontal=16.dp)) {Text(if(s.playing)"暂停" else "播放")}
                LaneButton("+5s",false) {s.seek(s.cursor+5*RATE)}
                LaneButton("循环",s.loop) {s.pause();s.loop=!s.loop}
                TextButton({mic.launch(Manifest.permission.RECORD_AUDIO)},Modifier.width(48.dp),contentPadding=PaddingValues(0.dp)) {Text("录音",color=cs.error)}
            }
            MediaTools(s,false)
        }
    }
}

@Composable
fun LaneButton(name:String,on:Boolean,click:()->Unit) {
    TextButton(click,Modifier.size(48.dp),contentPadding=PaddingValues(0.dp),colors=ButtonDefaults.textButtonColors(
        containerColor=if(on)MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent,
        contentColor=if(on)MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant)) {
        Text(name,style=MaterialTheme.typography.labelMedium)
    }
}
private fun Session.addLane() {
    commit(project.copy(tracks=project.tracks+Track("音轨 ${project.tracks.size+1}",emptyList())))
    select(project.tracks.lastIndex)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolSheet(name:String,close:()->Unit,content:@Composable ColumnScope.()->Unit) {
    ModalBottomSheet(onDismissRequest=close,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal=18.dp).imePadding()) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(name,Modifier.weight(1f),style=MaterialTheme.typography.headlineSmall)
                TextButton(close) {Text("完成")}
            }
            Column(Modifier.fillMaxWidth().weight(1f,fill=false).verticalScroll(rememberScrollState()).padding(bottom=20.dp),
                verticalArrangement=Arrangement.spacedBy(8.dp),content=content)
        }
    }
}

@Composable
fun Choices(names:List<String>,cols:Int=3,action:(String)->Unit) {
    for(row in names.chunked(cols)) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        for(name in row) FilledTonalButton({action(name)},Modifier.weight(1f).heightIn(min=48.dp),contentPadding=PaddingValues(4.dp)) {Text(name)}
        repeat(cols-row.size) {Spacer(Modifier.weight(1f))}
    }
}

@Composable
fun StudioPanels(s:Session) {
    val sheet=s.commandSheet
    val close={s.commandSheet=""}
    when(sheet) {
        "时间" -> SelectionDialog(s,close)
        "效果" -> EffectsSheet(s,close)
        "分析" -> AnalysisSheet(s,close)
        "节拍" -> TempoSheet(s,close)
        "混音" -> ToolSheet("混音器",close) { MixerPanel(s) }
        "标记" -> ToolSheet("时间标记",close) { Markers(s) }
        "剪辑" -> ToolSheet("剪辑",close) {
            Text(s.clip?.let { "片段  ${time(it.start)} – ${time(it.end)}" } ?: "请轻触波形选择片段")
            s.clip?.let { c ->
                var name by remember(c.id) {mutableStateOf(c.name.ifBlank {s.track?.name.orEmpty()})}
                OutlinedTextField(name,{name=it.take(65)},label={Text("片段名称")},singleLine=true,
                    trailingIcon={TextButton({ s.guard { s.editClip { it.copy(name=name) } } }) {Text("改名")}})
            }
            Choices(listOf("分割","剪切","复制","粘贴","删除","保留选区","插入静音","复制片段","移到指针","交叉淡化","标记","过零点","时间","全选片段","取消选区")) { cmd ->
                close()
                when(cmd) {
                    "标记","时间" -> s.commandSheet=cmd
                    "过零点" -> s.snapZero()
                    "全选片段" -> s.clip?.let {s.pause();s.range=Span(it.start,it.end);s.cursor=it.start}
                    "取消选区" -> s.range=null
                    "插入静音" -> s.commandSheet="静音时长"
                    else -> s.command(cmd)
                }
            }
            if(s.clip!=null && s.project.tracks.size>1) {
                Text("移至其他轨道")
                for((i,t) in s.project.tracks.withIndex()) if(i!=s.index) {
                    OutlinedButton({s.guard {s.moveTo(i,s.clip!!.start)};close()},Modifier.fillMaxWidth()) {Text(t.name)}
                }
            }
        }
        "静音时长" -> ToolSheet("插入静音",close) {
            var secs by remember {mutableStateOf("1")}
            OutlinedTextField(secs,{secs=it},label={Text("秒")},singleLine=true)
            Button({s.guard {
                val length=frames(secs.toDouble())
                require(length in 1..RATE*3600L) {"请输入 0 到 3600 秒之间的时长"}
                val track=s.track ?: error("请选择轨道")
                val silence=Clip(s.id(),Source("silence",length),s.cursor)
                s.update(track.insert(s.cursor,length,silence,s::id))
                close()
            }}) { Text("插入") }
        }
        "更多" -> ToolSheet("工具与视图",close) {
            Choices(listOf("电平频谱","节拍","标记","全览","居中","精确选区","空白轨","网址","标签")) { item ->
                close()
                when(item) {
                    "电平频谱" -> if(s.project.duration>0)s.measure() else s.status="请先打开音频"
                    "全览" -> s.transform(0f)
                    "居中" -> s.viewStart=(s.cursor-s.visible/2).coerceIn(0,max(0L,s.project.duration-s.visible))
                    "精确选区" -> s.commandSheet="时间"
                    "空白轨" -> s.addLane()
                    else -> s.commandSheet=item
                }
            }
            ToggleRow("跟随播放指针",s.follow){s.follow=it}
            ToggleRow("显示时间标尺",s.rulers){s.rulers=it}
            ToggleRow("波形分隔线",s.separators){s.separators=it}
            ToggleRow("按节拍吸附",s.snap){s.snap=it}
            Text("轨道高度  ${s.laneHeight} dp")
            Slider(s.laneHeight.toFloat(),{s.laneHeight=it.toInt()},valueRange=64f..220f)
        }
        "网址","标签" -> HomeExtras(s)
    }
}
@Composable
fun ToggleRow(name:String,checked:Boolean,change:(Boolean)->Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Text(name,Modifier.weight(1f));Switch(checked,change)
    }
}
@Composable
private fun MixerPanel(s:Session) {
    var confirm by remember { mutableStateOf(false) }
    Adjust("主音量",s.project.master,0f..2f) {s.commit(s.project.copy(master=it))}
    if(s.project.tracks.isEmpty()) Text("请先添加音轨")
    for((i,t) in s.project.tracks.withIndex()) {
        Card {
            Column(Modifier.padding(12.dp)) {
                var name by remember(i,t.name) {mutableStateOf(t.name)}
                OutlinedTextField(name,{name=it.take(60)},singleLine=true,label={Text("音轨 ${i+1}")},
                    trailingIcon={TextButton({s.select(i);s.update(t.copy(name=name))}) {Text("改名")}})
                Adjust("音量",t.volume,0f..2f) {s.select(i);s.update(t.copy(volume=it))}
                Adjust("声像",t.pan,-1f..1f) {s.select(i);s.update(t.copy(pan=it))}
                Adjust("轨高倍数",t.height,.5f..2f) {s.select(i);s.update(t.copy(height=it))}
                Tools {
                    LaneButton("静音",t.mute){s.select(i);s.update(t.copy(mute=!t.mute))}
                    LaneButton("独奏",t.solo){s.select(i);s.update(t.copy(solo=!t.solo))}
                    for(cmd in listOf("上移","下移")) LaneButton(cmd,false){s.select(i);s.command(cmd)}
                    LaneButton("删除",false){s.select(i);confirm=true}
                }
            }
        }
    }
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("删除轨道？")},text={Text(s.track?.name ?: "")},
        confirmButton={TextButton({confirm=false;s.command("删除轨道")}){Text("删除")}},
        dismissButton={TextButton({confirm=false}){Text("取消")}})
}
@Composable
private fun Markers(s:Session) {
    val marks=s.project.markers.sortedBy {it.frame}
    FilledTonalButton({s.command("加标记")}) {Text("在 ${time(s.cursor)} 添加")}
    for((i,m) in marks.withIndex()) key(m) {
        var name by remember(m){mutableStateOf(m.name)}
        fun change(to:Marker) {s.commit(s.project.copy(markers=s.project.markers.map {if(it==m)to else it}))}
        OutlinedTextField(name,{name=it.take(48)},label={Text(time(m.frame))},singleLine=true,
            trailingIcon={TextButton({change(m.copy(name=name))}){Text("改名")}})
        Tools {
            TextButton({s.pause();s.cursor=m.frame.coerceIn(0,s.project.duration);s.commandSheet=""}) {Text("跳转")}
            TextButton({
                val b=marks.drop(i+1).firstOrNull {it.frame>m.frame}?.frame ?: s.project.duration
                if(b>m.frame && b<=s.project.duration) {
                    s.pause();change(m.copy(loop=true));s.range=Span(m.frame,b);s.cursor=m.frame;s.loop=true;s.commandSheet=""
                }
            }) {Text("循环到下一标记")}
            TextButton({s.commit(s.project.copy(markers=s.project.markers-m))}){Text("删除")}
        }
        Row {
            for(hex in listOf("#EE9B48","#4199ED","#23B189","#D64268","#9163DA")) {
                TextButton({change(m.copy(color=hex))},Modifier.size(48.dp),contentPadding=PaddingValues(0.dp)) {
                    Text(if(m.color==hex)"◉" else "●",color=androidx.compose.ui.graphics.Color(android.graphics.Color.parseColor(hex)),
                        style=MaterialTheme.typography.headlineSmall)
                }
            }
        }
    }
}
