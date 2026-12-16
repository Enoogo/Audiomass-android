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
    var heat by remember {mutableStateOf(false)}
    DisposableEffect(s) {
        s.analyzer.active=true
        onDispose {s.analyzer.active=false}
    }
    LaunchedEffect(s) {
        for(x in s.analyzer.snapshots) {
            val bins=withContext(Dispatchers.Default){bands(x,2048)}
            history=(history+listOf(bins)).takeLast(96)
        }
    }
    ToolSheet("实时频谱",close) {
        Tools {
            FilterChip(!heat,{heat=false},{Text(tr("频率分布"))})
            FilterChip(heat,{heat=true},{Text(tr("频谱图"))})
        }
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
                }
            }
        }
        Text(if(heat)tr("横轴为时间，纵轴从 23 Hz 到 24 kHz") else "23 Hz       100 Hz       1 kHz       5 kHz       24 kHz")
        Button(s::toggle,enabled=s.project.duration>0){Text(if(s.playing)tr("暂停") else tr("播放"))}
    }
}
