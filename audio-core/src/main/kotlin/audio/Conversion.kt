package audio

import kotlin.math.*

/** Render a selection with a phase table of windowed sinc filters. Clamp the
 * convolution at both edges so adjacent clips cannot bleed into the export. */
fun renderAt(mixer:Mixer, span:Span, rate:Int, progress:(Long)->Unit, send:(FloatArray,Int)->Unit) {
    require(rate in 8000..192000)
    val output=FloatArray(2*BLOCK)
    if(rate==RATE) {
        var pos=0L
        while(pos<span.length) {
            progress(pos)
            val n=min(BLOCK.toLong(),span.length-pos).toInt()
            mixer.render(span.start+pos,n,output)
            send(output,n)
            pos+=n
        }
        return
    }
    val phases=SincTable(RATE,rate)
    val radius=phases.radius
    val window=FloatArray(2*BLOCK)
    var base=-1L
    val frames=max(1L,(span.length*rate+RATE/2)/RATE)
    var used=0
    for(i in 0 until frames) {
        val center=i*RATE/rate
        val first=center-radius+1
        if(base<0 || center+radius>=base+BLOCK) {
            base=max(0,first)
            mixer.render(span.start+base,min(BLOCK.toLong(),span.length-base).toInt(),window)
            progress(base)
        }
        val w=phases[(((i*RATE%rate)*1024+rate/2)/rate).toInt()]
        var l=0.0
        var r=0.0
        for(j in w.indices) {
            val k=2*((first+j).coerceIn(0,span.length-1)-base).toInt()
            l+=window[k]*w[j]
            r+=window[k+1]*w[j]
        }
        output[2*used]=l.toFloat()
        output[2*used+1]=r.toFloat()
        if(++used==BLOCK) {send(output,used);used=0}
    }
    if(used>0)send(output,used)
}

/** Copy on write keeps other instances, fades and undo history intact. */
fun replaceFrame(dir:java.io.File,clip:Clip,frame:Long,left:Float,right:Float,cancel:()->Unit):Clip {
    require(frame in clip.start until clip.end && left.isFinite() && right.isFinite())
    DiskReader(dir).use { input ->
        StoreWriter(dir).use { out ->
            val x=FloatArray(BLOCK*2)
            while(out.count<clip.length) {
                cancel()
                val n=min(BLOCK.toLong(),clip.length-out.count).toInt()
                input.read(clip.source,clip.offset+out.count,n,x)
                repeat(n) {i->
                    if(out.count==frame-clip.start) out.append(left,right)
                    else out.append(x[i*2],x[i*2+1])
                }
            }
            return clip.copy(source=out.commit(),offset=0)
        }
    }
}
