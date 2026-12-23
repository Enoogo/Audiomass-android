package io.github.enoogo.audiomass

import audio.tr
import audio.bilingual

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import audio.*
import java.io.*
import kotlin.math.*
import kotlinx.coroutines.*

private data class WaveTile(val image:ImageBitmap,val start:Long,val span:Long)

private val waveformDispatcher = Dispatchers.IO.limitedParallelism(2)

private suspend fun waveform(dir: File, t: Track, from: Long, width: Long, bins:Int, stereo:Boolean):WaveTile = withContext(waveformDispatcher) {
    val points=FloatArray(bins*2)
    val dense=width>=bins*256L
    val stride=if(dense) 256 else 1
    val data=ByteArray(65536)
    val bytes=java.nio.ByteBuffer.wrap(data).order(if(dense) java.nio.ByteOrder.BIG_ENDIAN else java.nio.ByteOrder.LITTLE_ENDIAN)
    for(c in t.clips) {
        if(c.source.id=="silence")continue
        val a=max(from,c.start)
        val b=min(from+width,c.end)
        if(b<=a) continue
        val first=c.offset+(a-c.start)
        val last=c.offset+(b-c.start)
        val file=File(dir,c.source.id+if(dense) ".peaks" else ".pcm")
        var pos=first/stride*stride
        RandomAccessFile(file,"r").use { input ->
            val split=dense && input.readFloat().isNaN()
            input.seek(pos/stride*8+if(split)4 else 0)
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
                    val level=abs(c.level(max(pos,first)-c.offset))
                    val both=max(abs(l),abs(r))
                    val upper=if(stereo && (!dense || split))abs(l) else both
                    val lower=if(stereo && (!dense || split))abs(r) else both
                    for(j in left until right) {
                        points[j*2]=min(points[j*2],-lower*level)
                        points[j*2+1]=max(points[j*2+1],upper*level)
                    }
                    pos+=stride
                }
            }
        }
    }
    ensureActive()
    // Rasterize once per visible region. Scrolling and playback reuse this texture.
    val image=android.graphics.Bitmap.createBitmap(bins,192,android.graphics.Bitmap.Config.ARGB_8888)
    val lines=FloatArray(bins*4)
    var count=0
    for(i in 0 until bins) {
        val hi=points[2*i+1].coerceIn(0f,1f)
        val lo=points[2*i].coerceIn(-1f,0f)
        if(hi==0f && lo==0f)continue
        lines[count++]=i+.5f;lines[count++]=96-hi*91-.5f
        lines[count++]=i+.5f;lines[count++]=96-lo*91+.5f
    }
    android.graphics.Canvas(image).drawLines(lines,0,count,android.graphics.Paint().apply {
        color=android.graphics.Color.WHITE;strokeWidth=1f
    })
    image.prepareToDraw()
    WaveTile(image.asImageBitmap(),from,width)
}

@Composable
fun Timeline(s: Session, i: Int, mode: String, tall: Boolean) {
    val t=s.project.tracks.getOrNull(i) ?: return
    val from=s.viewStart
    val width=s.visible
    val cs=MaterialTheme.colorScheme
    val half=maxOf(1L,width/2)
    val start=maxOf(0L,from/half*half-half/2)
    val span=minOf(width*2,s.project.duration-start).coerceAtLeast(1)
    val stereo=s.stereoColors
    val tile by key(t.clips,stereo) {
        produceState<WaveTile?>(null,start,span,width) {
            delay(24)
            val bins=(1024.0*span/width).roundToInt().coerceIn(1024,2048)
            try { value=waveform(s.dir,t,start,span,bins,stereo) } catch (_: IOException) { value=null }
        }
    }
    val waveColor=if(t.mute)cs.outline else cs.primary
    val tint=remember(waveColor) { ColorFilter.tint(waveColor) }
    val lower=if(stereo && !t.mute)ColorFilter.tint(cs.tertiary) else tint
    var preview by remember(t.clips) { mutableStateOf<Long?>(null) }
    fun frame(x: Float,w: Int)=s.grid((s.viewStart+s.visible.toDouble()*x.coerceIn(0f,w.toFloat())/w).roundToLong()).coerceIn(0,s.project.duration)
    fun pick(at: Long) {
        val hit=t.clips.lastOrNull { at in it.start until it.end }
        s.select(i,hit?.id ?: -1)
    }
    var destination by remember { mutableIntStateOf(i) }
    fun lane(j:Int)=(s.laneHeight*s.project.tracks[j].height).coerceIn(56f,380f)
    Box(Modifier.fillMaxWidth().height(if(tall) (s.laneHeight+80).dp else lane(i).dp).clipToBounds()) {
    Canvas(Modifier.matchParentSize().graphicsLayer()
        .semantics { contentDescription=bilingual("轨道 ${t.name}，从 ${time(from)} 到 ${time(from+width)}","Track ${t.name}, from ${time(from)} to ${time(from+width)}") }
        .pointerInput(from,width,t) {
            detectTapGestures(onTap={ p ->
                val at=frame(p.x,size.width)
                pick(at); s.range=null; s.seek(at)
            },onLongPress={p->
                val at=frame(p.x,size.width)
                s.pause();pick(at);s.cursor=at;s.range=null
                s.commandSheet="剪辑"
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
                    else if(mode=="选区" && s.zeroSnap && s.range!=null) s.snapZero()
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
        tile?.let { cached ->
            val left=((cached.start-from).toDouble()*size.width/width).roundToInt()
            val w=(cached.span.toDouble()*size.width/width).roundToInt()
            if(w in 1..65535)for(ch in 0..1)drawImage(cached.image,
                srcOffset=IntOffset(0,ch*96),srcSize=IntSize(cached.image.width,96),
                dstOffset=IntOffset(left,ch*mid.roundToInt()),dstSize=IntSize(w,mid.roundToInt()),
                colorFilter=if(ch==0)tint else lower)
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
    }
    // Playback only translates this narrow layer. The waveform never reads the playhead.
    var pixels by remember { mutableIntStateOf(0) }
    Spacer(Modifier.matchParentSize().onSizeChanged { pixels=it.width })
    Canvas(Modifier.width(12.dp).fillMaxHeight().graphicsLayer {
        translationX=((s.cursor-from).toDouble()/width*pixels).toFloat()-size.width/2
    }) {
        val x=size.width/2
        drawLine(cs.tertiary,Offset(x,0f),Offset(x,size.height),2.dp.toPx())
        drawPath(Path().apply { moveTo(0f,0f); lineTo(size.width,0f);lineTo(x,x);close() },cs.tertiary)
    }
    }
    if(preview!=null) Text(bilingual("移动到第 ${destination+1} 轨   ${time(preview!!)}","Move to track ${destination+1}   ${time(preview!!)}"),color=cs.primary)
}

@Composable
fun Tools(content: @Composable RowScope.()->Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp),content=content)
}


@Composable
fun Adjust(label: String, original: Float, limits: ClosedFloatingPointRange<Float>, monitor:((Float)->Unit)?=null,apply: (Float)->Unit) {
    var value by remember(original) { mutableFloatStateOf(original) }
    Row(verticalAlignment=Alignment.CenterVertically) {
        Text("$label  "+String.format(java.util.Locale.ROOT,"%.2f",value),Modifier.width(134.dp))
        Slider(value,{value=it;monitor?.invoke(it)},valueRange=limits,onValueChangeFinished={apply(value)})
    }
}

@Composable
fun SelectionDialog(s: Session, close: ()->Unit) {
    var a by remember { mutableStateOf(seconds(s.range?.start ?: s.cursor).toString()) }
    var b by remember { mutableStateOf(seconds(s.range?.end ?: s.project.duration).toString()) }
    var error by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest=close,title={Text(tr("精确选区"))},text={Column(Modifier.verticalScroll(rememberScrollState())) {
        Text(bilingual("输入秒数、分:秒、时:分:秒，或在帧号后加 f，例如 96000f。","Enter seconds, mm:ss, hh:mm:ss, or a frame index such as 96000f."),style=MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(a,{a=it.take(32);error=false},label={Text(bilingual("开始位置","Start"))},singleLine=true)
        OutlinedTextField(b,{b=it.take(32);error=false},label={Text(bilingual("结束位置","End"))},singleLine=true)
        if(error) Text(tr("请输入有效起止时间"),color=MaterialTheme.colorScheme.error)
    }},confirmButton={TextButton({
        runCatching {
            val span=Span(parseTime(a),parseTime(b))
            require(span.end<=s.project.duration)
            s.pause(); s.range=span; s.cursor=span.start; close()
        }.onFailure { error=true }
    }) {Text(tr("确定"))}},dismissButton={TextButton(close){Text(tr("取消"))}})
}
