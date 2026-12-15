package io.github.enoogo.audiomass

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import audio.*
import java.io.*
import kotlin.math.*
import kotlinx.coroutines.*

private suspend fun waveform(dir: File, t: Track, from: Long, width: Long): FloatArray = withContext(Dispatchers.IO) {
    val bins=1024
    val points=FloatArray(bins*2)
    val dense=width>=bins*256L
    val stride=if(dense) 256 else 1
    for(c in t.clips) {
        val a=max(from,c.start)
        val b=min(from+width,c.end)
        if(b<=a) continue
        val first=c.offset+(a-c.start)
        val last=c.offset+(b-c.start)
        val file=File(dir,c.source.id+if(dense) ".peaks" else ".pcm")
        val data=ByteArray(65536)
        val bytes=java.nio.ByteBuffer.wrap(data).order(if(dense) java.nio.ByteOrder.BIG_ENDIAN else java.nio.ByteOrder.LITTLE_ENDIAN)
        var pos=first/stride*stride
        RandomAccessFile(file,"r").use { input ->
            input.seek(pos/stride*8)
            while(pos<last) {
                ensureActive()
                val n=min(8192L,(last-pos+stride-1)/stride).toInt()
                input.readFully(data,0,n*8)
                bytes.clear()
                repeat(n) {
                    val l=bytes.float
                    val r=bytes.float
                    val x=max(pos,first)-first+(a-from)
                    val left=(x.toDouble()*bins/width).toInt().coerceIn(0,bins-1)
                    val right=((x+stride).toDouble()*bins/width).toInt().coerceIn(left+1,bins)
                    val level=c.level(max(pos,first)-c.offset)
                    for(j in left until right) {
                        points[j*2]=min(points[j*2],min(l,r)*level)
                        points[j*2+1]=max(points[j*2+1],max(l,r)*level)
                    }
                    pos+=stride
                }
            }
        }
    }
    points
}

@Composable
fun Timeline(s: Session, i: Int, mode: String, tall: Boolean) {
    val t=s.project.tracks.getOrNull(i) ?: return
    val from=s.viewStart
    val width=s.visible
    val cs=MaterialTheme.colorScheme
    val peaks by produceState(FloatArray(0),t.clips,from,width) {
        delay(35)
        try { value=waveform(s.dir,t,from,width) } catch (_: IOException) { value=FloatArray(0) }
    }
    var preview by remember(t.clips) { mutableStateOf<Long?>(null) }
    fun frame(x: Float,w: Int)=(from+width.toDouble()*x/w).roundToLong().coerceIn(0,s.project.duration)
    fun pick(at: Long) {
        val hit=t.clips.lastOrNull { at in it.start until it.end }
        s.select(i,hit?.id ?: -1)
    }
    Canvas(Modifier.fillMaxWidth().height(if(tall) 164.dp else 90.dp)
        .semantics { contentDescription="轨道 ${t.name}，从 ${time(from)} 到 ${time(from+width)}" }
        .pointerInput(from,width,t) {
            detectTapGestures(onTap={ p ->
                val at=frame(p.x,size.width)
                pick(at); s.range=null; s.seek(at)
            },onDoubleTap={ p ->
                val at=frame(p.x,size.width)
                pick(at); s.pause()
                s.clip?.let { s.range=Span(it.start,it.end); s.cursor=it.start }
            })
        }
        .pointerInput(mode,t,if(mode=="平移") 0L else from,if(mode=="平移") 0L else width) {
            if(mode=="平移") detectTransformGestures { center,pan,zoom,_ ->
                s.transform(zoom,center.x/size.width,pan.x/size.width)
            } else {
                var anchor=0L
                var origin=0L
                detectDragGestures(onDragStart={ p ->
                    anchor=frame(p.x,size.width); s.pause(); pick(anchor)
                    origin=s.clip?.start ?: 0L
                    s.range=null
                },onDragEnd={
                    val dest=preview
                    if(dest!=null) s.guard { s.editClip { it.copy(start=dest) }; s.cursor=dest }
                    preview=null
                },onDragCancel={ preview=null }) { change,_ ->
                    change.consume()
                    val at=frame(change.position.x,size.width)
                    if(mode=="移动") {
                        if(s.clip!=null) preview=max(0L,origin+at-anchor)
                    } else if(at!=anchor) {
                        s.range=Span(min(anchor,at),max(at,anchor))
                        s.cursor=min(anchor,at)
                    }
                }
            }
        }) {
        fun px(frame: Long)=((frame-from).toDouble()/width*size.width).toFloat().coerceIn(-size.width,size.width*2)
        val mid=size.height/2
        drawRect(cs.surfaceContainerHigh)
        for(k in 1..7) drawLine(cs.outlineVariant.copy(.5f),Offset(k*size.width/8,0f),Offset(k*size.width/8,size.height))
        for(c in t.clips) {
            if (c.end<=from || c.start>=from+width) continue
            val rect=Size(max(1f,px(c.end)-px(c.start)),size.height)
            val active=i==s.index && c.id==s.selected
            drawRect(cs.primary.copy(if(active) .13f else .05f),Offset(px(c.start),0f),rect)
            drawRect(if(active)cs.primary else cs.outline,Offset(px(c.start),0f),rect,style=androidx.compose.ui.graphics.drawscope.Stroke(if(active)4f else 2f))
            if(active && preview!=null) drawRect(cs.tertiary.copy(.4f),Offset(px(preview!!),0f),rect)
        }
        s.range?.let { drawRect(cs.secondaryContainer.copy(.8f),Offset(px(it.start),0f),Size(max(0f,px(it.end)-px(it.start)),size.height)) }
        drawLine(cs.outline,Offset(0f,mid),Offset(size.width,mid))
        val bars=peaks
        for(j in 0 until bars.size/2) {
            val x=j*size.width/1024
            val hi=bars[j*2+1].coerceIn(0f,1f)
            val lo=bars[j*2].coerceIn(-1f,0f)
            if (hi>0 || lo<0) drawLine(if(t.mute) cs.outline else cs.primary,
                Offset(x,mid-hi*mid*.95f),Offset(x,mid-lo*mid*.95f),max(1f,size.width/1024))
        }
        for(m in s.project.markers) drawLine(cs.secondary,Offset(px(m.frame),0f),Offset(px(m.frame),size.height),2f)
        val x=px(s.cursor)
        drawLine(cs.tertiary,Offset(x,0f),Offset(x,size.height),2.dp.toPx())
        drawPath(Path().apply { moveTo(x-10,0f); lineTo(x+10,0f);lineTo(x,16f);close() },cs.tertiary)
    }
}

@Composable
fun Tools(content: @Composable RowScope.()->Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp),content=content)
}

@Composable
fun WaveEditor(s: Session,multi: Boolean) {
    if(s.project.tracks.isEmpty()) return
    var mode by remember { mutableStateOf("选区") }
    var precise by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    Tools {
        listOf("选区","移动","平移").forEach { v -> FilterChip(mode==v,{mode=v},{Text(v)}) }
        TextButton({s.transform(2f)}) { Text("放大") }
        TextButton({s.transform(.5f)}) { Text("缩小") }
        TextButton({s.transform(0f)}) { Text("全览") }
        TextButton({ s.viewStart=(s.cursor-s.visible/2).coerceIn(0,max(0,s.project.duration-s.visible)) }) { Text("居中") }
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
        listOf(s.viewStart,s.viewStart+s.visible/2,s.viewStart+s.visible).forEach {
            Text(time(it),style=MaterialTheme.typography.labelSmall)
        }
    }
    for((i,t) in s.project.tracks.withIndex()) {
        if(!multi && i!=s.index) continue
        key(i) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text("${i+1} · "+t.name,Modifier.weight(1f).clickable { s.select(i) }.padding(vertical=8.dp),
                    maxLines=1,overflow=TextOverflow.Ellipsis,color=if(i==s.index)MaterialTheme.colorScheme.primary else LocalContentColor.current)
                TextButton({s.select(i); s.update(t.copy(mute=!t.mute))}) {Text(if(t.mute)"已静音" else "静音")}
                TextButton({s.select(i); s.update(t.copy(solo=!t.solo))}) {Text(if(t.solo)"已独奏" else "独奏")}
                if(multi) TextButton({ s.select(i); s.commit(s.project.copy(tracks=s.project.tracks.mapIndexed { j,x ->
                    x.copy(armed=i==j && !t.armed)
                })) }) {Text(if(t.armed)"待录中" else "待录")}
            }
            Timeline(s,i,mode,!multi)
        }
    }
    Text(s.range?.let { "选区  ${time(it.start)} — ${time(it.end)}" } ?: when(mode) {
        "移动" -> "拖动片段调整起点，双击选中整段"
        "平移" -> "双指缩放，单指平移"
        else -> "拖动选择范围，轻触定位，双击选中片段"
    },style=MaterialTheme.typography.bodySmall)
    Tools {
        TextButton({precise=true}) {Text("精确选区")}
        TextButton({s.pause(); s.range=s.clip?.let { Span(it.start,it.end) }; s.cursor=s.range?.start ?: 0}) {Text("全选片段")}
        TextButton({s.range=null}) {Text("取消选区")}
        TextButton(s::snapZero) {Text("过零点")}
        TextButton({s.command("加标记")}) {Text("加标记")}
    }
    Tools {
        listOf("分割","剪切","复制","粘贴","删除","保留选区","插入静音","复制片段","移到指针","交叉淡化").forEach {
            OutlinedButton({s.command(it)}) {Text(if(it=="插入静音")"插入静音 1 秒" else it)}
        }
    }
    if (s.project.markers.isNotEmpty()) Tools {
        s.project.markers.forEach { mark ->
            InputChip(false,{s.seek(mark.frame)},label={Text(mark.name+" "+time(mark.frame))},
                trailingIcon={TextButton({ s.commit(s.project.copy(markers=s.project.markers-mark)) }) {Text("移除")}})
        }
    }
    val t=s.track ?: return
    var editName by remember(t.name) { mutableStateOf(t.name) }
    OutlinedTextField(editName,{ editName=it.take(60) },singleLine=true,label={Text("轨道名称")},
        trailingIcon={TextButton({s.update(t.copy(name=editName))}) {Text("改名")}})
    Adjust("轨道音量",t.volume,0f..2f) { s.update(t.copy(volume=it)) }
    Adjust("左右声像",t.pan,-1f..1f) { s.update(t.copy(pan=it)) }
    Adjust("主音量",s.project.master,0f..2f) {s.commit(s.project.copy(master=it))}
    Tools {
        listOf("上移","下移").forEach { n -> TextButton({s.command(n)}) {Text(n)} }
        TextButton({ confirm=true }) { Text("删除轨道",color=MaterialTheme.colorScheme.error) }
    }
    if(precise) SelectionDialog(s) { precise=false }
    if(confirm) AlertDialog(onDismissRequest={confirm=false},title={Text("删除整条轨道？")},text={Text(t.name)},
        confirmButton={TextButton({s.command("删除轨道");confirm=false}) {Text("删除")}},
        dismissButton={TextButton({confirm=false}) {Text("取消")}})
}

@Composable
fun Adjust(label: String, original: Float, limits: ClosedFloatingPointRange<Float>, apply: (Float)->Unit) {
    var value by remember(original) { mutableFloatStateOf(original) }
    Row(verticalAlignment=Alignment.CenterVertically) {
        Text("$label  "+String.format(java.util.Locale.ROOT,"%.2f",value),Modifier.width(134.dp))
        Slider(value,{value=it},valueRange=limits,onValueChangeFinished={apply(value)})
    }
}

@Composable
fun SelectionDialog(s: Session, close: ()->Unit) {
    var a by remember { mutableStateOf(seconds(s.range?.start ?: s.cursor).toString()) }
    var b by remember { mutableStateOf(seconds(s.range?.end ?: s.project.duration).toString()) }
    var error by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest=close,title={Text("精确选区")},text={Column {
        OutlinedTextField(a,{a=it},label={Text("开始时间（秒）")},singleLine=true)
        OutlinedTextField(b,{b=it},label={Text("结束时间（秒）")},singleLine=true)
        if(error) Text("请输入有效起止时间",color=MaterialTheme.colorScheme.error)
    }},confirmButton={TextButton({
        runCatching {
            val span=Span(frames(a.toDouble()),frames(b.toDouble()))
            require(span.end<=s.project.duration)
            s.pause(); s.range=span; s.cursor=span.start; close()
        }.onFailure { error=true }
    }) {Text("确定")}},dismissButton={TextButton(close){Text("取消")}})
}
