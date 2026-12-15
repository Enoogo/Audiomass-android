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
        if(c.source.id=="silence")continue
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
    fun frame(x: Float,w: Int)=s.grid((s.viewStart+s.visible.toDouble()*x.coerceIn(0f,w.toFloat())/w).roundToLong()).coerceIn(0,s.project.duration)
    fun pick(at: Long) {
        val hit=t.clips.lastOrNull { at in it.start until it.end }
        s.select(i,hit?.id ?: -1)
    }
    var destination by remember { mutableIntStateOf(i) }
    fun lane(j:Int)=(s.laneHeight*s.project.tracks[j].height).coerceIn(56f,380f)
    Canvas(Modifier.fillMaxWidth().height(if(tall) (s.laneHeight+80).dp else lane(i).dp)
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
        .pointerInput(mode,t,i,tall) {
            if(mode=="平移") detectTransformGestures { center,pan,zoom,_ ->
                s.transform(zoom,center.x/size.width,pan.x/size.width)
            } else coroutineScope {
                var anchor=0L
                var origin=0L
                var dy=0f
                var edge=0
                var scrolling:Job?=null
                var x=0f
                fun applyDrag() {
                    val at=frame(x,size.width)
                    if(mode=="移动") {
                        if(!tall) {
                            var distance=abs(dy)
                            val step=if(dy>0)1 else -1
                            var dest=i
                            while(dest+step in s.project.tracks.indices) {
                                val spacing=(52f+(lane(dest)+lane(dest+step))*.5f).dp.toPx()
                                if(distance<spacing*.5f)break
                                distance-=spacing;dest+=step
                            }
                            destination=dest
                        }
                        if(s.clip!=null) preview=s.grid(max(0L,origin+at-anchor))
                    } else if(at!=anchor) {
                        s.range=Span(min(anchor,at),max(at,anchor))
                        s.cursor=min(anchor,at)
                    }
                }
                detectDragGestures(onDragStart={ p ->
                    x=p.x
                    anchor=frame(x,size.width); s.pause()
                    dy=0f;destination=i
                    val sel=s.range
                    val tolerance=s.visible*22.dp.toPx()/size.width
                    edge=if(mode!="选区" || sel==null) 0 else when {
                        abs(anchor-sel.start)<=tolerance -> 1
                        abs(anchor-sel.end)<=tolerance -> 2
                        else -> 0
                    }
                    if(edge!=0 && sel!=null) anchor=if(edge==1)sel.end else sel.start else pick(anchor)
                    origin=s.clip?.start ?: 0L
                    s.range=null
                    scrolling=launch {
                        delay(180)
                        while(isActive) {
                            val dir=when {
                                x<20.dp.toPx() -> -1
                                x>size.width-20.dp.toPx() -> 1
                                else -> 0
                            }
                            if(dir!=0 && s.zoom>1f) {
                                val delta=dir*max(1L,s.visible/60)
                                s.viewStart=(s.viewStart+delta).coerceIn(0,max(0L,s.project.duration-s.visible))
                                applyDrag()
                            }
                            delay(48)
                        }
                    }
                },onDragEnd={
                    scrolling?.cancel()
                    val dest=preview
                    if(dest!=null) s.guard { s.moveTo(destination,dest) }
                    preview=null
                },onDragCancel={ scrolling?.cancel();preview=null }) { change,drag ->
                    change.consume()
                    x=change.position.x;dy+=drag.y;applyDrag()
                }
            }
        }) {
        fun px(frame: Long)=((frame-from).toDouble()/width*size.width).toFloat().coerceIn(-size.width,size.width*2)
        val mid=size.height/2
        drawRect(cs.surfaceContainerHigh)
        if(s.separators) for(k in 1..7) drawLine(cs.outlineVariant.copy(.5f),Offset(k*size.width/8,0f),Offset(k*size.width/8,size.height))
        if(s.snap) {
            val step=RATE*60.0/s.project.bpm*4/s.project.beatUnit
            val count=(width/step).toInt()
            val interval=max(1,count/100)
            val first=(from/step).toLong()
            for(k in 0..count+1 step interval) {
                val col=px(((first+k)*step).roundToLong())
                drawLine(cs.outline.copy(if((first+k)%s.project.beats==0L).7f else .35f),Offset(col,0f),Offset(col,size.height))
            }
        }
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
        for(m in s.project.markers) {
            val color=runCatching { Color(android.graphics.Color.parseColor(m.color)) }.getOrDefault(cs.secondary)
            drawLine(color,Offset(px(m.frame),0f),Offset(px(m.frame),size.height),2f)
            drawCircle(color,5.dp.toPx(),Offset(px(m.frame),4.dp.toPx()))
        }
        s.range?.let { span ->
            for(point in listOf(span.start,span.end)) {
                val col=px(point)
                drawLine(cs.primary,Offset(col,0f),Offset(col,size.height),2.dp.toPx())
                drawCircle(cs.primary,6.dp.toPx(),Offset(col,if(point==span.start)6.dp.toPx() else size.height-6.dp.toPx()))
            }
        }
        val x=px(s.cursor)
        drawLine(cs.tertiary,Offset(x,0f),Offset(x,size.height),2.dp.toPx())
        drawPath(Path().apply { moveTo(x-10,0f); lineTo(x+10,0f);lineTo(x,16f);close() },cs.tertiary)
    }
    if(preview!=null) Text("移动到第 ${destination+1} 轨   ${time(preview!!)}",color=cs.primary)
}

@Composable
fun Tools(content: @Composable RowScope.()->Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp),content=content)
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
