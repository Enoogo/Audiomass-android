package io.github.enoogo.audiomass

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import audio.*
import kotlinx.coroutines.*
import kotlin.math.*

@Composable
fun SampleEditor(s:Session,close:()->Unit) {
    val c=s.clip ?: return
    var address by remember { mutableStateOf(s.cursor.coerceIn(c.start,c.end-1).toString()) }
    val frame=address.toLongOrNull()?.takeIf {it in c.start until c.end}
    val cs=MaterialTheme.colorScheme
    ToolSheet(tr("采样点"),close) {
        Text(bilingual("48 kHz · 工程帧号 · 增益前","48 kHz · project frame · before gain"))
        OutlinedTextField(address,{address=it.take(18)},singleLine=true,isError=frame==null,
            label={Text("${c.start} – ${c.end-1}")})
        if(frame!=null) key(frame) {
            val first=max(c.start,frame-16)
            val n=min(c.end,frame+17).minus(first).toInt()
            var samples by remember {mutableStateOf<FloatArray?>(null)}
            var l by remember {mutableStateOf("")}
            var r by remember {mutableStateOf("")}
            LaunchedEffect(frame) {
                try {
                    val x=withContext(Dispatchers.IO) {
                        FloatArray(n*2).also { DiskReader(s.dir).use {rd->rd.read(c.source,c.offset+first-c.start,n,it)} }
                    }
                    samples=x
                    val i=2*(frame-first).toInt()
                    l=x[i].toString();r=x[i+1].toString()
                } catch(e:java.io.IOException) { close();s.status=e.message.orEmpty() }
            }
            samples?.let { x ->
                Canvas(Modifier.fillMaxWidth().height(144.dp).background(cs.surfaceContainerHigh)
                    .pointerInput(frame){detectTapGestures {address=(first+((n-1)*it.x/size.width).roundToInt().coerceIn(0,n-1)).toString()}}) {
                    val w=size.width/max(1,n-1)
                    val focus=(frame-first)*w
                    drawLine(cs.outline,Offset(focus,0f),Offset(focus,size.height),3f)
                    for(ch in 0..1) {
                        val color=if(ch==0)cs.primary else cs.tertiary
                        fun point(i:Int)=Offset(w*i,size.height*(.25f+ch*.5f-.21f*x[2*i+ch].coerceIn(-1f,1f)))
                        repeat(n){i->
                            if(i>0)drawLine(color,point(i-1),point(i),2f)
                            drawCircle(color,if(first+i==frame)7f else 3f,point(i))
                        }
                    }
                }
                Tools {
                    OutlinedButton({address=(frame-1).toString()},enabled=frame>c.start){Text("−1")}
                    OutlinedButton({address=(frame+1).toString()},enabled=frame<c.end-1){Text("+1")}
                    TextButton({l="0";r="0"}){Text(tr("归零"))}
                }
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(l,{l=it},Modifier.weight(1f),singleLine=true,label={Text("L")})
                    OutlinedTextField(r,{r=it},Modifier.weight(1f),singleLine=true,label={Text("R")})
                }
                val left=l.toFloatOrNull()
                val right=r.toFloatOrNull()
                Tools {
                    OutlinedButton({s.range=Span(frame,frame+1);s.cursor=frame;close()}) {
                        Text(bilingual("选中此帧","Select frame"))
                    }
                    Button({
                        close()
                        s.task(tr("采样点")) {
                            val result=withContext(Dispatchers.IO) {
                                val job=coroutineContext.job
                                replaceFrame(s.dir,c,frame,left!!,right!!){job.ensureActive()}
                            }
                            s.editClip {result}
                            s.range=Span(frame,frame+1);s.cursor=frame
                        }
                    },enabled=left?.isFinite()==true && right?.isFinite()==true) {Text(tr("应用"))}
                }
            }
        }
    }
}
