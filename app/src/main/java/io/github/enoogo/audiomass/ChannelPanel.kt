package io.github.enoogo.audiomass

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import audio.*
import kotlinx.coroutines.*
import java.util.Locale

internal fun Session.seekBoundary(forward:Boolean) {
    pause()
    cursor=project.neighbor(cursor,forward,range)
    if (cursor !in viewStart..viewStart+visible)
        viewStart=(cursor-visible/2).coerceIn(0,maxOf(0L,project.duration-visible))
}

internal fun Session.inspectChannels(mix:Boolean=false) {
    task(tr("声道与峰值")) {
        val (snapshot,span)=if(mix) {
            require(project.duration>0) { tr("请先打开音频") }
            project to (range ?: Span(0,project.duration))
        } else {
            val part=piece()
            // Keep absolute positions so peak navigation can go straight to the sample.
            val raw=clip!!.copy(gain=1f,fadeIn=0,fadeOut=0)
            Project(listOf(Track("",listOf(raw)))) to Span(part.start,part.end)
        }
        val report=withContext(Dispatchers.IO) {
            val job=coroutineContext.job
            Mixer(snapshot,DiskReader(dir)).use { it.inspect(span){job.ensureActive()} }
        }
        channels=report
        channelMix=mix
        commandSheet="声道与峰值"
    }
}

@Composable
internal fun ChannelPanel(s:Session,close:()->Unit) {
    val report=s.channels ?: return
    fun show(v:Double) = String.format(Locale.ROOT,"%.3f",v)
    fun db(v:Double) = if(v<=1e-8) "−∞" else show(dbfs(v))
    ToolSheet("声道与峰值",close) {
        Tools {
            FilterChip(!s.channelMix,{if(s.channelMix) s.inspectChannels()},{ Text(bilingual("原始片段","Source clip")) },enabled=s.clip!=null)
            FilterChip(s.channelMix,{if(!s.channelMix)s.inspectChannels(true)},{Text(bilingual("可听混音","Audible mix"))})
        }
        Text(if (s.channelMix) bilingual("包含推子、淡化和声像。","Includes faders, fades and pan.")
            else bilingual("测量所选片段的工作副本，不含片段增益、淡化或推子。","Working samples before clip gain, fades and faders."),
            style=MaterialTheme.typography.bodySmall)
        Text("48 kHz · Float32 · "+if(report.equal) bilingual("左右相同","Identical channels") else bilingual("左右不同","Different channels"))
        Text(bilingual("相位相关度  ","Correlation  ")+(report.correlation?.let(::show) ?: bilingual("无信号","No signal")))
        for ((n,r) in listOf(report.left,report.right).withIndex()) Card(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Text(if(n==0)bilingual("左声道 L","Left L") else bilingual("右声道 R","Right R"),
                    style=MaterialTheme.typography.titleMedium)
                Text(bilingual("峰值 ","Peak ")+db(r.peak.toDouble())+" dBFS    RMS "+db(r.rms)+" dBFS")
                Text(bilingual("满幅帧数 ","Full-scale frames ")+r.clipped+"    DC "+show(r.dc))
                TextButton({
                    s.pause()
                    s.cursor=r.frame
                    s.viewStart=(r.frame-s.visible/2).coerceIn(0,maxOf(0L,s.project.duration-s.visible))
                    close()
                },enabled=r.peak>0f) {
                    Text(bilingual("跳到峰值 ","Go to peak ")+time(r.frame)+" · "+r.frame+"f")
                }
            }
        }
        if(!s.channelMix) {
            Text(bilingual("直接处理当前片段或选区。要生成单声道文件，导出时另选单声道。",
                "Apply to the selected clip or range. Choose mono on export for a one-channel file."),
                style=MaterialTheme.typography.bodySmall)
            val actions=listOf(Effect.LEFT,Effect.RIGHT,Effect.SWAP,Effect.MONO,Effect.MATRIX)
            Choices(actions.map{it.title},cols=2) { label ->
                val fx=actions.first { it.title==label }
                close()
                if(fx==Effect.MATRIX) s.commandSheet="fx-"+fx.name else s.applyFx(fx,fx.initial)
            }
        }
    }
}
