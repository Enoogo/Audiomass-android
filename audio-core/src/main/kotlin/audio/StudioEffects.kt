package audio

import java.io.File
import kotlin.math.*

data class EqBand(val frequency:Float,val gain:Float,val q:Float=1f,val type:Int=0)
data class FxSettings(val bands:List<EqBand> = emptyList(),val ceiling:Float=-1f,
                      val endGain:Float=0f,val repeatCount:Int=1,val channel:Int=0,
                      val knobs:Knobs=Knobs(), val tuning:Tuning=Tuning(),
                      val dynamics:Dynamics=Dynamics(), val hold:Int=4)
data class Knobs(val attack:Float=5f,val release:Float=100f,val ratio:Float=4f,val knee:Float=6f,
                 val feedback:Float=.34f,val wet:Float=.45f,val time:Float=1.8f,val decay:Float=2f,
                 val points:List<Float> = emptyList()) {
    fun encode()= (listOf(attack,release,ratio,knee,feedback,wet,time,decay)+points).joinToString(",")
    companion object {
        fun decode(raw:String?):Knobs {
            val v=raw?.split(",")?.map { it.toFloat() } ?: return Knobs()
            require(v.size in 8..40 && v.all { it.isFinite() })
            return Knobs(v[0],v[1],v[2],v[3],v[4],v[5],v[6],v[7],v.drop(8))
        }
    }
    fun interpolate(start:Float,end:Float,fraction:Double):Double {
        val index=fraction.coerceIn(0.0,1.0)*(points.size+1)
        val lo=index.toInt().coerceAtMost(points.size)
        val a=if(lo==0)start else points[lo-1]
        val b=if(lo==points.size)end else points[lo]
        return a+(b-a)*(index-lo)
    }
}
val graphicFrequencies=listOf(31,44,63,88,125,177,250,354,500,707,1000,1414,2000,2828,4000,5657,8000,11314,16000,20000)

fun loudnessGain(report:Report,target:Float,ceiling:Float):Float {
    if(!report.lufs.isFinite())return 1f
    return 10.0.pow(min(target-report.lufs,ceiling-dbfs(report.truePeak))/20).toFloat()
}

fun studioEffect(dir:File,c:Clip,fx:Effect,value:Float,opts:FxSettings,cancel:()->Unit):Source {
    StoreWriter(dir).use { dest ->
        DiskReader(dir).use { reader ->
            val x=FloatArray(BLOCK*2)
            fun read(start:Long,n:Int,to:FloatArray=x) {
                require(start>=0 && start+n<=c.length)
                reader.read(c.source,c.offset+start,n,to)
            }
            fun chunks(action:(Long,Int)->Unit) {
                var pos=0L
                while(pos<c.length) {
                    cancel()
                    val n=min(BLOCK.toLong(),c.length-pos).toInt()
                    read(pos,n);action(pos,n);pos+=n
                }
            }
            when(fx) {
                Effect.PHASER, Effect.CRUSH, Effect.MULTIBAND -> {
                    val k = opts.knobs
                    val processor = when (fx) {
                        Effect.PHASER -> Phaser(value,k.feedback,k.wet)
                        Effect.CRUSH -> Crusher(value.roundToInt(),opts.hold,k.wet)
                        else -> Multiband(opts.dynamics,k.attack,k.release)
                    }
                    chunks { _,n ->
                        processor.process(x,n)
                        repeat(n) { dest.append(x[it*2],x[it*2+1]) }
                    }
                }
                Effect.STRETCH -> stretch(c.length,value,opts.knobs.points.firstOrNull() ?: 40f,::read,dest,cancel)
                Effect.LOOP -> {
                    val fade=frames(value/1000.0).coerceIn(1,max(1,c.length/3))
                    require(c.length>=6) { tr("片段过短") }
                    val y=FloatArray(BLOCK*2)
                    repeat(opts.repeatCount) {
                        var pos=fade
                        while(pos<c.length) {
                            cancel()
                            val blending=pos>=c.length-fade
                            val to=if(blending)c.length else c.length-fade
                            val n=min(BLOCK.toLong(),to-pos).toInt()
                            read(pos,n)
                            if(blending)read(pos-(c.length-fade),n,y)
                            for(j in 0 until n) {
                                val a=if(blending) ((pos+j-(c.length-fade)).toDouble()/max(1,fade-1)).toFloat() else 0f
                                dest.append(x[2*j]*(1-a)+y[2*j]*a,x[2*j+1]*(1-a)+y[2*j+1]*a)
                            }
                            pos+=n
                        }
                    }
                }
                Effect.SILENCE -> {
                    val threshold=10.0.pow(value/20.0)
                    var quiet=0L
                    var original=0L
                    val gap=FloatArray(BLOCK*2)
                    fun flush() {
                        if(quiet< RATE/5) {
                            var pos=original-quiet
                            while(pos<original) {
                                val count=min(BLOCK.toLong(),original-pos).toInt()
                                read(pos,count,gap)
                                repeat(count){dest.append(gap[it*2],gap[it*2+1])}
                                pos+=count
                            }
                        }
                        quiet=0
                    }
                    chunks { _,n ->
                        for(i in 0 until n) {
                            val l=x[2*i];val r=x[2*i+1]
                            if(max(abs(l),abs(r))<threshold) quiet++
                            else { if(quiet>0)flush();dest.append(l,r) }
                            original++
                        }
                    }
                    flush()
                    check(dest.count>0) { tr("所选片段全部低于阈值") }
                }
                Effect.DECLICK, Effect.REPAIR -> {
                    val previous=FloatArray(2)
                    val after=FloatArray(2)
                    chunks { pos,n ->
                        if(pos+n<c.length)read(pos+n,1,after)
                        for(i in 0 until n) {
                            for(ch in 0..1) {
                                val k=i*2+ch
                                val v=x[k]
                                val a=previous[ch]
                                val b=if(i==n-1)after[ch] else x[k+2]
                                if(pos+i>0 && pos+i<c.length-1) {
                                    if(fx==Effect.DECLICK && abs(v-(a+b)*.5f)>value && abs(a-b)<value*.5f) x[k]=(a+b)*.5f
                                    if(fx==Effect.REPAIR && abs(v-a)>value) x[k]=a+(v-a)*.22f
                                }
                                previous[ch]=x[k]
                            }
                            dest.append(x[i*2],x[i*2+1])
                        }
                    }
                }
                else -> {
                    val gain=if(fx==Effect.LUFS) {
                        val meter=Loudness()
                        chunks { _,n -> meter.add(x,n) }
                        loudnessGain(meter.finish(),value,opts.ceiling)
                    } else 1f
                    val filters=Array(2) { opts.bands.filter { it.type!=0 || it.gain!=0f }.map {
                        Filter.band(it.frequency,it.gain,it.q,it.type)
                    } }
                    chunks { pos,n ->
                        for(i in 0 until n) {
                            val k=i*2
                            when(fx) {
                                Effect.GRAPHIC,Effect.PARAMETRIC -> for(ch in 0..1) {
                                    var y=x[k+ch].toDouble()
                                    for(f in filters[ch]) y=f.sample(y)
                                    x[k+ch]=y.toFloat()
                                }
                                Effect.AUTOMATE -> {
                                    val f=(pos+i).toDouble()/max(1,c.length-1)
                                    val a=10.0.pow(opts.knobs.interpolate(value,opts.endGain,f)/20).toFloat()
                                    x[k]*=a;x[k+1]*=a
                                }
                                Effect.LEFT -> x[k+1]=x[k]
                                Effect.RIGHT -> x[k]=x[k+1]
                                else -> Unit
                            }
                            dest.append(x[k]*gain,x[k+1]*gain)
                        }
                    }
                }
            }
            return dest.commit()
        }
    }
}

// Overlap-add 5–40 ms grains. Search near each nominal analysis hop using a normalized stereo correlation.
private fun stretch(length:Long,rate:Float,grainMs:Float,read:(Long,Int,FloatArray)->Unit,out:StoreWriter,cancel:()->Unit) {
    require(rate in .5f..2f)
    val hop=min((grainMs.coerceIn(5f,40f)*RATE/2000).roundToLong(),length/2).toInt()
    require(hop>=16) { tr("片段过短") }
    val search=min(240,hop/2)
    val target=(length/rate.toDouble()).roundToLong()
    val tail=FloatArray(hop*2)
    val grain=FloatArray(BLOCK*2)
    val buffer=FloatArray((hop+2*search)*2)
    while(out.count<target) {
        cancel()
        val desired=min((out.count*rate.toDouble()).roundToLong(),length-hop)
        var chosen=desired
        if(out.count>0) {
            val begin=max(0,desired-search)
            val end=min(length-hop,desired+search)
            read(begin,(end-begin+hop).toInt(),buffer)
            var best=Double.NEGATIVE_INFINITY
            for(offset in 0..(end-begin).toInt() step 2) {
                var corr=0.0
                var power=1e-12
                for(i in 0 until hop step 8) {
                    val v=buffer[2*(offset+i)].toDouble()
                    val u=buffer[2*(offset+i)+1].toDouble()
                    corr+=tail[2*i]*v+tail[2*i+1]*u
                    power+=v*v+u*u
                }
                val score=corr/sqrt(power)-abs(begin+offset-desired)*1e-6
                if(score>best) { best=score;chosen=begin+offset }
            }
        }
        val n=min(length-chosen,hop*2L).toInt()
        read(chosen,n,grain)
        val first=out.count==0L
        repeat(min(hop.toLong(),target-out.count).toInt()) { i ->
            val a=if(first)1f else i.toFloat()/hop
            val j=2*i
            out.append(tail[j]*(1-a)+grain[j]*a,tail[j+1]*(1-a)+grain[j+1]*a)
        }
        for(i in 0 until hop) {
            val j=(i+hop)%n
            tail[2*i]=grain[2*j];tail[2*i+1]=grain[2*j+1]
        }
    }
}
