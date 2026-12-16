package io.github.enoogo.audiomass

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import audio.*
import androidx.compose.ui.graphics.Path
import kotlin.math.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.BufferOverflow

// Only the analyzer consumes these snapshots. Never wait for it on the audio thread.
class SpectrumFeed {
    @Volatile var active=false
    private var filled=0
    private val window=FloatArray(4096)
    val snapshots=Channel<FloatArray>(1,BufferOverflow.DROP_OLDEST)
    fun offer(samples:FloatArray,n:Int) {
        if(!active){filled=0;return}
        var p=0
        while(p<2*n) {
            val length=minOf(2*n-p,window.size-filled)
            samples.copyInto(window,filled,p,p+length)
            p+=length;filled+=length
            if(filled==window.size) {
                snapshots.trySend(window.copyOf());filled=0
            }
        }
    }
}

@Composable
fun LiveAnalysis(s:Session,close:()->Unit) {
    val cs=MaterialTheme.colorScheme
    var history by remember {mutableStateOf(emptyList<List<Float>>())}
    var mode by remember {mutableIntStateOf(0)}
    var linear by remember {mutableStateOf(false)}
    var channel by remember {mutableIntStateOf(-1)}
    var trace by remember {mutableStateOf(FloatArray(4096))}
    var frozen by remember {mutableStateOf(false)}
    var duration by remember {mutableIntStateOf(10)}
    var decay by remember {mutableFloatStateOf(.94f)}
    var smooth by remember {mutableFloatStateOf(.3f)}
    var peaks by remember {mutableStateOf(List(64){0f})}
    val heat=mode==1
    DisposableEffect(s) {
        s.analyzer.active=true
        onDispose {s.analyzer.active=false}
    }
    LaunchedEffect(s,linear,channel) {
        history=emptyList()
        peaks=List(64){0f}
        for(x in s.analyzer.snapshots) {
            if(frozen)continue
            trace=x
            val current=withContext(Dispatchers.Default){bands(x,2048,linear,channel)}
            val last=history.lastOrNull()
            val bins=if(last==null) current else List(64){last[it]*smooth+current[it]*(1-smooth)}
            peaks=List(64){max(bins[it],peaks[it]*decay)}
            history=(history+listOf(bins)).takeLast(96)
        }
    }
    ToolSheet("实时频谱",close) {
        listOf(tr("频率分布"),tr("频谱图"),bilingual("示波器","Oscilloscope"),bilingual("矢量示波器","Vectorscope"))
            .chunked(2).forEachIndexed { i,row ->
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    row.forEachIndexed {j,name -> FilterChip(mode==i*2+j,{mode=i*2+j},{Text(name)})}
                }
            }
        if(mode>=2) {
            Canvas(Modifier.fillMaxWidth().height(218.dp).background(cs.surfaceContainerHigh)) {
                val w=size.width
                val h=size.height
                val r=min(w,h)*.46f
                val grid=cs.outline.copy(.45f)
                for(i in 1..7) {
                    drawLine(grid,Offset(w*i/8,0f),Offset(w*i/8,h))
                    drawLine(grid,Offset(0f,h*i/8),Offset(w,h*i/8))
                }
                if(mode==2) {
                    val n=duration*48
                    val start=(1..min(512,2048-n)).firstOrNull {trace[2*it-2]<0 && trace[2*it]>=0} ?: 0
                    for(ch in 0..1) {
                        val path=Path()
                        for(i in 0 until n) {
                            val y=h*((1+2*ch)*.25f-.24f*trace[2*(start+i)+ch].coerceIn(-1f,1f))
                            if(i==0)path.moveTo(0f,y) else path.lineTo(i*w/(n-1),y)
                        }
                        drawPath(path,if(ch==0)cs.primary else cs.tertiary,style=androidx.compose.ui.graphics.drawscope.Stroke(3f))
                    }
                } else {
                    drawCircle(grid,r,style=androidx.compose.ui.graphics.drawscope.Stroke(2f))
                    val path=Path()
                    for(i in trace.indices step 2) {
                        val l=trace[i].coerceIn(-1f,1f)
                        val right=trace[i+1].coerceIn(-1f,1f)
                        val x=w/2+(right-l)*r/2
                        val y=h/2-(right+l)*r/2
                        if(i==0)path.moveTo(x,y) else path.lineTo(x,y)
                    }
                    drawPath(path,cs.primary.copy(.8f),style=androidx.compose.ui.graphics.drawscope.Stroke(2f))
                }
            }
            if(mode==2) Tools {
                Text("L ↑   R ↓")
                listOf(5,10,20,40).forEach { ms->FilterChip(ms==duration,{duration=ms},{Text("$ms ms")}) }
            } else {
                Text(bilingual("相位相关度","Phase correlation")+"  "+(correlation(trace)?.let {"%.3f".format(it)} ?: "—"))
                Text(bilingual("纵向为同相，横向为反相","Vertical = in phase  ·  Horizontal = out of phase"))
            }
        } else {
        Canvas(Modifier.fillMaxWidth().height(200.dp).background(cs.surfaceContainerHigh)) {
            val h=size.height
            fun amplitude(v:Float)=((dbfs(v.toDouble())+90)/90).toFloat().coerceIn(0f,1f)
            if(heat) {
                val w=size.width/96
                history.forEachIndexed { i,row ->
                    for(j in row.indices) drawRect(lerp(cs.surfaceContainerHigh,cs.primary,amplitude(row[j])),
                        Offset((96-history.size+i)*w,h*(63-j)/64),Size(w+1,h/64+1))
                }
            } else history.lastOrNull()?.let { row ->
                for(i in row.indices) {
                    val height=h*amplitude(row[i])
                    drawRect(cs.primary,Offset(size.width*i/64,h-height),Size(size.width/74,height))
                    drawRect(cs.tertiary,Offset(size.width*i/64,h*(1-amplitude(peaks[i]))),Size(size.width/74,3f))
                }
            }
        }
        Text(if(heat)bilingual("横轴为时间，纵轴为频率","Time →   Frequency ↑") else if(linear)
            "0           6 kHz           12 kHz           18 kHz           24 kHz" else "23 Hz       100 Hz       1 kHz       5 kHz       24 kHz")
        Tools {
            FilterChip(linear,{linear=!linear},{Text(if(linear)bilingual("线性","Linear") else bilingual("对数","Log"))})
            listOf("L+R","L","R").forEachIndexed {i,v-> FilterChip(channel==i-1,{channel=i-1},{Text(v)}) }
        }
        Adjust(bilingual("平滑","Smoothing"),smooth,0f..0.95f){smooth=it}
        if(!heat)Adjust(bilingual("峰值保持","Peak hold"),decay,.5f..1f){decay=it}
        }
        Tools {
            Button(s::toggle,enabled=s.project.duration>0){Text(if(s.playing)tr("暂停") else tr("播放"))}
            OutlinedButton({frozen=!frozen}){Text(if(frozen)bilingual("恢复显示","Resume display") else bilingual("冻结","Freeze"))}
        }
    }
}
