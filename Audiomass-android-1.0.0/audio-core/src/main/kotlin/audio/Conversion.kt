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
    val radius=ceil(24.0*max(1.0,RATE.toDouble()/rate)).toInt()
    val cutoff=.94*min(1.0,rate.toDouble()/RATE)
    val phases=Array(1025) { phase ->
        val weights=DoubleArray(2*radius) { i ->
            val x=i-radius+1-phase/1024.0
            val a=PI*x/radius
            (if(abs(x)<1e-10) cutoff else sin(PI*x*cutoff)/(PI*x))*
                (.42+.5*cos(a)+.08*cos(2*a))
        }
        val sum=weights.sum()
        FloatArray(weights.size){(weights[it]/sum).toFloat()}
    }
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
        var l=0f
        var r=0f
        for(j in w.indices) {
            val k=2*((first+j).coerceIn(0,span.length-1)-base).toInt()
            l+=window[k]*w[j]
            r+=window[k+1]*w[j]
        }
        output[2*used]=l
        output[2*used+1]=r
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
