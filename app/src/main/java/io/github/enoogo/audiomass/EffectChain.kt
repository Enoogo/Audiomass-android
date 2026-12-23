package io.github.enoogo.audiomass

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import audio.*
import java.io.File
import kotlinx.coroutines.*

internal data class ChainStep(val effect:Effect,val value:Float=effect.initial,val opts:FxSettings=FxSettings())

internal fun Session.applyChain(steps:List<ChainStep>) = task(tr("应用效果链")) {
    require(steps.isNotEmpty()) { tr("请至少添加一个效果") }
    val original=clip ?: error(tr("请先选择片段"))
    val base=piece()
    val created=mutableListOf<Source>()
    var current=base
    var final:Source?=null
    try {
        for(step in steps) {
            val source=withContext(Dispatchers.IO) { renderFx(current,step.effect,step.value,step.opts,coroutineContext.job) }
            created+=source
            current=current.copy(source=source,offset=0,length=source.length,gain=1f,fadeIn=0,fadeOut=0)
        }
        final=current.source
        val result=Clip(id(),final,base.start,fadeIn=base.fadeIn,fadeOut=base.fadeOut,gain=base.gain,name=base.name)
        val delta=result.length-base.length
        val items=mutableListOf<Clip>()
        for(item in track!!.clips) {
            if(item==original) {
                if(base.start>original.start)items+=original.slice(original.start,base.start)
                items+=result
                if(base.end<original.end)items+=original.slice(base.end,original.end,id()).copy(start=result.end)
            } else if(item.start>=base.end)items+=item.copy(start=item.start+delta) else items+=item
        }
        update(track!!.copy(clips=items.sortedBy {it.start}))
        select(index,result.id);range=Span(result.start,result.end);cursor=result.start
        status=bilingual("已应用 ${steps.size} 个效果，可撤销","Applied ${steps.size} effects. Tap Undo to revert.")
    } finally {
        withContext(NonCancellable+Dispatchers.IO) {
            created.filter {it.id!=final?.id}.forEach {source ->
                File(dir,source.id+".pcm").delete();File(dir,source.id+".peaks").delete()
            }
        }
    }
}

@Composable
internal fun ChainSheet(s:Session,close:()->Unit) {
    val available=listOf(Effect.GAIN,Effect.IN,Effect.OUT,Effect.COMPRESS,Effect.MULTIBAND,Effect.PARAMETRIC,Effect.GRAPHIC,
        Effect.DELAY,Effect.REVERB,Effect.DRIVE,Effect.MONO,Effect.SWAP,Effect.REVERSE,Effect.INVERT,Effect.NORMAL)
    var steps by remember { mutableStateOf(listOf<ChainStep>()) }
    var adding by remember { mutableStateOf(false) }
    ToolSheet("效果链",close) {
        Text(bilingual("多个效果在一个临时渲染中按顺序应用，最后只提交一次。中途取消不会改变当前片段。","Apply several effects in one render and commit once. Cancelling leaves the clip unchanged."),style=MaterialTheme.typography.bodySmall)
        for((i,step) in steps.withIndex()) Card(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(8.dp),verticalAlignment=Alignment.CenterVertically) {
                Text("${i+1}. ${step.effect.title}",Modifier.weight(1f))
                IconButton({steps=steps.toMutableList().apply {removeAt(i)}}){Symbol(R.drawable.ms_delete,tr("删除"))}
            }
            if(step.effect.min<step.effect.max)Slider(step.value,{v->steps=steps.toMutableList().apply{set(i,step.copy(value=v))}},valueRange=step.effect.min..step.effect.max)
        }
        OutlinedButton({adding=!adding},Modifier.fillMaxWidth()){Text(if(adding)tr("关闭效果列表") else tr("添加效果"))}
        if(adding) Choices(available.map {it.title},cols=2) {name -> available.firstOrNull {it.title==name}?.let {steps=steps+ChainStep(it)}}
        Button({close();s.applyChain(steps)},Modifier.fillMaxWidth(),enabled=steps.isNotEmpty()){Text(tr("应用效果链"))}
    }
}
