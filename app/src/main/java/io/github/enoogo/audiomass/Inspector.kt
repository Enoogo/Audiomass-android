package io.github.enoogo.audiomass

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import audio.*
import kotlin.math.*

@Composable
internal fun ClipInspector(s:Session,close:()->Unit) {
    val c=s.clip ?: return
    var start by remember(c) { mutableStateOf(seconds(c.start).toString()) }
    var from by remember(c) { mutableStateOf(seconds(c.offset).toString()) }
    var to by remember(c) { mutableStateOf(seconds(c.offset+c.length).toString()) }
    var fadeIn by remember(c) { mutableStateOf(seconds(c.fadeIn).toString()) }
    var fadeOut by remember(c) { mutableStateOf(seconds(c.fadeOut).toString()) }
    var gain by remember(c) { mutableFloatStateOf(dbfs(abs(c.gain.toDouble())).coerceIn(-80.0,24.0).toFloat()) }
    var error by remember(c) { mutableStateOf(false) }
    var levelEdited by remember(c) { mutableStateOf(false) }
    fun parse(text:String):Long {
        val value=text.trim().replace(',','.').toDouble()
        require(value.isFinite() && value>=0)
        return frames(value)
    }
    ToolSheet(tr("片段属性"),close) {
        Text(bilingual("素材长 ${time(c.source.length)}。入点和出点相对素材，位置相对工程。单位为秒。",
            "Source ${time(c.source.length)}. In/out are source times. Position is on the timeline. All times in seconds."))
        OutlinedTextField(start,{start=it.take(22)},Modifier.fillMaxWidth(),label={Text(bilingual("时间线位置","Position"))},singleLine=true)
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(from,{from=it.take(22)},Modifier.weight(1f),label={Text(bilingual("入点","In"))},singleLine=true)
            OutlinedTextField(to,{to=it.take(22)},Modifier.weight(1f),label={Text(bilingual("出点","Out"))},singleLine=true)
        }
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(fadeIn,{fadeIn=it.take(22)},Modifier.weight(1f),label={Text(tr("淡入"))},singleLine=true)
            OutlinedTextField(fadeOut,{fadeOut=it.take(22)},Modifier.weight(1f),label={Text(tr("淡出"))},singleLine=true)
        }
        Adjust(tr("增益 dB"),gain,-80f..24f) { gain=it;levelEdited=true }
        if(error) Text(bilingual("请检查起止位置和淡化长度。入点要早于出点，淡化不能超过片段。",
            "Check the in/out points and fades. Keep each fade within the clip."),color=MaterialTheme.colorScheme.error)
        Row {
            TextButton({
                from="0";to=seconds(c.source.length).toString()
                fadeIn="0";fadeOut="0";gain=0f;levelEdited=true
            }) {Text(bilingual("恢复整段","Full source"))}
            Spacer(Modifier.weight(1f))
            Button({
                val updated=runCatching {
                    val a=parse(from)
                    val b=parse(to)
                    val fi=parse(fadeIn)
                    val fo=parse(fadeOut)
                    require(a<b && b<=c.source.length && fi<=b-a && fo<=b-a)
                    val linear=when {
                        !levelEdited -> c.gain
                        gain<=-80f -> 0f
                        else -> 10.0.pow(gain/20.0).toFloat() * if(c.gain<0) -1 else 1
                    }
                    val pos=parse(start)
                    require(pos<=RATE*60L*60*24*365)
                    c.copy(start=pos,offset=a,length=b-a,fadeIn=fi,fadeOut=fo,gain=linear,crossTo=0L)
                }.getOrNull()
                if(updated==null) error=true else {
                    val t=s.track!!
                    s.update(t.copy(clips=t.clips.map {
                        when {
                            it.id==updated.id -> updated
                            it.crossTo==updated.id -> it.copy(crossTo=0)
                            else -> it
                        }
                    }))
                    s.range=Span(updated.start,updated.end)
                    s.cursor=updated.start
                    s.viewStart=(s.cursor-s.visible/5).coerceIn(0,max(0,s.project.duration-s.visible))
                    close()
                }
            }) {Text(tr("应用"))}
        }
    }
}

@Composable
internal fun StatsPanel(s:Session,close:()->Unit) {
    var data by remember { mutableStateOf(s.metrics.snapshot()) }
    LaunchedEffect(s) {
        while(true) {
            kotlinx.coroutines.delay(750)
            data=s.metrics.snapshot()
        }
    }
    fun us(value:Long)="%.1f".format(value/1000.0)+" µs"
    ToolSheet("性能统计",close) {
        Text(bilingual("最近 ${data.samples} 块 · 仅计读取和混音","Last ${data.samples} blocks · read and mix only"),
            style=MaterialTheme.typography.titleMedium)
        listOf("P50" to data.p50,"P95" to data.p95,"P99" to data.p99,bilingual("最慢","Max") to data.worst).forEach { (key,value) ->
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                Text(key)
                Text(us(value))
            }
        }
        HorizontalDivider()
        Text(bilingual("播放块数 ${data.count} · 欠载 ${data.underruns}","Blocks ${data.count} · Underruns ${data.underruns}"))
        Text(bilingual("任务成功 ${data.complete} · 取消 ${data.cancelled} · 失败 ${data.failures} · 超时 ${data.timeouts}",
            "Completed ${data.complete} · Cancelled ${data.cancelled} · Failed ${data.failures} · Timed out ${data.timeouts}"))
        Text(bilingual("上次任务 ${data.lastTaskMs} 毫秒","Last task ${data.lastTaskMs} ms"))
        Text(bilingual("每块最多 512 帧，48 kHz 下为 10.67 毫秒。只在本次会话统计，不上传。",
            "Up to 512 frames per block, 10.67 ms at 48 kHz. Local session only, no uploads."),
            style=MaterialTheme.typography.bodySmall)
        OutlinedButton({s.metrics.reset();data=s.metrics.snapshot()}) {Text(tr("归零"))}
    }
}

@Composable
internal fun SaveDraftDialog(s:Session,initial:String=tr("我的工程"),close:()->Unit) {
    var name by remember { mutableStateOf(initial) }
    var kind by remember { mutableStateOf(DraftKind.PROJECT) }
    AlertDialog(onDismissRequest=close,title={Text(tr("保存草稿"))},
        text={ DraftForm(s,name,{name=it.take(50)},kind){kind=it} },
        confirmButton={Button({close();s.saveDraft(name,kind)}) {Text(tr("保存"))}},
        dismissButton={TextButton(close) {Text(tr("取消"))}})
}
