package audio

import kotlin.math.*

enum class Ruler { CLOCK, SECONDS, FRAMES, BARS }

fun Project.backingMix(armed:Int,level:Float):Project {
    require(level in 0f..1f && (armed==-1 || armed in tracks.indices))
    val audible=tracks.mapIndexed { i,t ->
        if(i==armed)t.copy(mute=true,solo=false,armed=false) else t
    }
    return copy(tracks=audible,master=master*level)
}

fun Source.recordedClip(id:Long,start:Long,trimMs:Int):Clip {
    require(trimMs in 0..500)
    val wanted=trimMs*(RATE/1000L)
    val skip=if(wanted<length) wanted else 0L
    return Clip(id,this,start,offset=skip,length=length-skip)
}

fun Project.rulerText(frame:Long, mode:Ruler):String {
    require(frame>=0)
    return when(mode) {
        Ruler.CLOCK -> {
            val ms=frame/(RATE/1000)
            val min=(ms/60000).toString().padStart(2,'0')
            val sec=(ms/1000%60).toString().padStart(2,'0')
            "$min:$sec."+(ms%1000).toString().padStart(3,'0')
        }
        Ruler.SECONDS -> {
            val ms=frame/(RATE/1000)
            "${ms/1000}."+(ms%1000).toString().padStart(3,'0')+" s"
        }
        Ruler.FRAMES -> frame.toString()
        Ruler.BARS -> {
            val beat=frame.toDouble()*bpm*beatUnit/(RATE*240.0)
            val ticks=round(beat*960).toLong()
            "${ticks/960/beats+1}.${ticks/960%beats+1}."+(ticks%960).toString().padStart(3,'0')
        }
    }
}

/** Seconds, mm:ss, hh:mm:ss, or a frame index with the f suffix. */
fun parseTime(value:String):Long {
    val text=value.trim().replace(',','.')
    if (text.endsWith('f',true)) return text.dropLast(1).trim().toLong().also { require(it>=0) }
    val parts=text.split(':')
    require(parts.size in 1..3)
    var sum=0.0
    for((index,field) in parts.withIndex()) {
        val number=if(index==parts.lastIndex) field.toDouble() else field.toLong().toDouble()
        require(number.isFinite() && number>=0 && (index==0 || number<60))
        sum=sum*60+number
    }
    require(sum<Long.MAX_VALUE.toDouble()/RATE)
    return frames(sum)
}

fun Project.neighbor(frame:Long, forward:Boolean, selection:Span?):Long {
    var result=if(forward) duration else 0L
    fun consider(point:Long) {
        if(forward && point>frame && point<result || !forward && point<frame && point>result) result=point
    }
    for(marker in markers) consider(marker.frame)
    if(selection!=null) {
        consider(selection.start)
        consider(selection.end)
    }
    return result
}

/** Render only the requested frames. This preserves clipped fades, overlaps,
 * muted tracks and trailing silence without exposing trimmed source material. */
fun Project.mixRange(dir:java.io.File,span:Span,cancel:()->Unit):Source {
    require(span.end<=duration)
    Mixer(this,DiskReader(dir)).use { mix ->
        StoreWriter(dir).use { out ->
            renderAt(mix,span,RATE,{cancel()}) { x,n ->
                repeat(n) { out.append(x[it*2],x[it*2+1]) }
            }
            return out.commit()
        }
    }
}

fun Project.markersIn(span:Span) = markers.mapNotNull {
    if (it.frame in span.start until span.end) it.copy(frame=it.frame-span.start) else null
}

data class ChannelReadout(val peak:Float,val frame:Long,val rms:Double,val clipped:Long,val dc:Double)
data class ChannelReport(val left:ChannelReadout,val right:ChannelReadout,val correlation:Double?,val equal:Boolean)

private class ChannelAccumulator {
    var max=0f
    var where=0L
    var clipped=0L
    var energy=0.0
    var sum=0.0
    fun add(value:Float,frame:Long) {
        val amp=abs(value)
        if(amp>max) { max=amp;where=frame }
        if(amp>=1f)clipped++
        energy+=value.toDouble()*value
        sum+=value
    }
    fun read(span:Span)=ChannelReadout(max,if(max==0f)span.start else where,sqrt(energy/span.length),clipped,sum/span.length)
}

fun Mixer.inspect(span:Span,cancel:()->Unit):ChannelReport {
    val left=ChannelAccumulator()
    val right=ChannelAccumulator()
    val samples=FloatArray(BLOCK*2)
    var cross=0.0
    var equal=true
    var pos=span.start
    while(pos<span.end) {
        cancel()
        val n=min(BLOCK.toLong(),span.end-pos).toInt()
        render(pos,n,samples)
        for(i in 0 until n) {
            val l=samples[2*i]
            val r=samples[2*i+1]
            left.add(l,pos+i)
            right.add(r,pos+i)
            if(l!=r) equal=false
            cross+=l.toDouble()*r
        }
        pos+=n
    }
    val norm=sqrt(left.energy*right.energy)
    return ChannelReport(left.read(span),right.read(span),if(norm>1e-14)(cross/norm).coerceIn(-1.0,1.0) else null,equal)
}
