package audio

import kotlin.math.*

class Filter(private val b0:Double,private val b1:Double,private val b2:Double,
             private val a1:Double,private val a2:Double) {
    private var z1=0.0
    private var z2=0.0
    fun sample(x:Double):Double {
        val out=b0*x+z1
        z1=b1*x-a1*out+z2
        z2=b2*x-a2*out
        return out
    }
    companion object {
        fun band(hz:Float,db:Float,q:Float,kind:Int=0):Filter {
            val w=2*PI*hz.coerceIn(15f,22000f)/RATE
            val c=cos(w)
            val a=sin(w)/(2*q.coerceIn(.2f,16f))
            val gain=10.0.pow(db/40.0)
            val d=if(kind==0)1+a/gain else 1+a
            return when(kind) {
                1 -> Filter((1-c)/2/d,(1-c)/d,(1-c)/2/d,-2*c/d,(1-a)/d)
                3 -> Filter(a/d,0.0,-a/d,-2*c/d,(1-a)/d)
                4 -> Filter(1/d,-2*c/d,1/d,-2*c/d,(1-a)/d)
                2 -> Filter((1+c)/2/d,-(1+c)/d,(1+c)/2/d,-2*c/d,(1-a)/d)
                else -> Filter((1+a*gain)/d,-2*c/d,(1-a*gain)/d,-2*c/d,(1-a/gain)/d)
            }
        }
    }
}

data class Report(val lufs:Double,val peak:Double,val truePeak:Double,val rms:Double,
                  val spectrum:List<Float>,val spectrogram:List<List<Float>>,val bpm:Int)
fun dbfs(v:Double)=20*log10(max(v,1e-8))
/** Retain exact block energies for up to an hour, then convert once to
 * a bounded 0.01 dB histogram. Bins keep true sums, not rounded powers. */
internal class GateEnergies(private val exactLimit:Int=36000) {
    private val absolute=10.0.pow((-70+.691)/10)
    private var exact=DoubleArray(min(256,exactLimit))
    private var count=0L
    private var sum=0.0
    private var bins=DoubleArray(0)
    private var sizes=LongArray(0)

    private fun addToBin(e:Double) {
        val k=((10*log10(e)+69.309)*100).toInt().coerceIn(0,bins.lastIndex)
        sizes[k]++
        bins[k]+=e
    }

    fun add(e:Double) {
        if(e<absolute)return
        if(count<exactLimit) {
            if(count==exact.size.toLong())exact=exact.copyOf(min(exact.size*2,exactLimit))
            exact[count.toInt()]=e
        } else {
            if(bins.isEmpty()) {
                bins=DoubleArray(88001)
                sizes=LongArray(bins.size)
                exact.forEach(::addToBin)
                exact=DoubleArray(0)
            }
            addToBin(e)
        }
        count++
        sum+=e
    }

    fun integrated():Double {
        if(count==0L)return Double.NEGATIVE_INFINITY
        val threshold=max(absolute,sum/count/10)
        var valid=0L
        var energy=0.0
        if(bins.isEmpty()) {
            for(i in 0 until count.toInt()) if(exact[i]>=threshold) {
                valid++
                energy+=exact[i]
            }
        } else {
            for(i in bins.indices) if(sizes[i]>0 && bins[i]>=threshold*sizes[i]) {
                valid+=sizes[i]
                energy+=bins[i]
            }
        }
        return if(valid==0L) Double.NEGATIVE_INFINITY else -.691+10*log10(energy/valid)
    }
}

class Loudness {
    // BS.1770 K-weighting, fixed 48 kHz working rate.
    private val shelf=Array(2){Filter(1.53512485958697,-2.69169618940638,1.19839281085285,-1.69065929318241,.73248077421585)}
    private val high=Array(2){Filter(1.0,-2.0,1.0,-1.99004745483398,.99007225036621)}
    private val window=DoubleArray(4)
    private val energies=GateEnergies()
    private var hop=0
    private var total=0L
    private var sum=0.0
    private var energy=0.0
    var peak=0.0
        private set
    private var interp=0.0
    private val tail=Array(2){DoubleArray(12)}
    private val weights=Array(3){ k ->
        val w=DoubleArray(12){ j ->
            val d=j-5-(k+1)*.25
            sin(PI*d)/(PI*d)*(.5+.5*cos(PI*d/6))
        }
        val norm=w.sum()
        DoubleArray(12){w[it]/norm}
    }
    private var ptr=0
    private fun trueSample(v: Double,ch:Int) {
        val buf=tail[ch]
        buf[ptr]=v
        for(w in weights) {
            var j=ptr
            var value=0.0
            for(k in 0..11) { value+=buf[j]*w[k]; if(--j<0)j=11 }
            interp=max(interp,abs(value))
        }
    }
    fun add(x:FloatArray,n:Int) {
        for(i in 0 until n) {
            for(ch in 0..1) {
                val v=x[i*2+ch].toDouble()
                total++;sum+=v*v;peak=max(peak,abs(v))
                trueSample(v,ch)
                val y=high[ch].sample(shelf[ch].sample(v))
                energy+=y*y
            }
            ptr=(ptr+1)%12
            if(total%9600==0L) {
                window[hop%4]=energy;energy=0.0;hop++
                if(hop>=4) energies.add(window.sum()/19200)
            }
        }
    }
    fun finish():Report {
        repeat(12) { trueSample(0.0,0);trueSample(0.0,1);ptr=(ptr+1)%12 }
        if(hop<4) energies.add((window.sum()+energy)/19200)
        val integrated=energies.integrated()
        return Report(integrated,peak,max(peak,interp),sqrt(sum/max(1,total)),emptyList(),emptyList(),0)
    }
}

fun bands(x:FloatArray,n:Int,linear:Boolean=false,channel:Int=-1):List<Float> {
    val size=2048
    val real=DoubleArray(size)
    val imag=DoubleArray(size)
    for(i in 0 until min(n,size)) {
        val j=Integer.reverse(i) ushr 21
        real[j]=(if(channel in 0..1) x[i*2+channel]*2 else x[i*2]+x[i*2+1])*.25*(1-cos(2*PI*i/size))
    }
    var len=2
    while(len<=size) {
        for(k in 0 until len/2) {
            val angle=-2*PI*k/len
            val c=cos(angle);val s=sin(angle)
            for(j in k until size step len) {
                val b=j+len/2
                val r=real[b]*c-imag[b]*s
                val im=real[b]*s+imag[b]*c
                real[b]=real[j]-r;imag[b]=imag[j]-im
                real[j]+=r;imag[j]+=im
            }
        }
        len*=2
    }
    return List(64) { i ->
        val a=if(linear)i*16 else 2.0.pow(i/6.4).toInt()
        val b=if(linear)a+16 else max(a+1,2.0.pow((i+1)/6.4).toInt())
        (a until b).maxOf { hypot(real[it],imag[it])*4/size }.toFloat()
    }
}

class Onsets {
    private var sum=0.0
    private var frames=0
    private var last=0.0
    private val hits=ArrayList<Double>()
    fun add(x:FloatArray,n:Int) {
        if(hits.size>=18000)return
        for(i in 0 until n) {
            sum+=abs(x[i*2])+abs(x[i*2+1])
            if(++frames==480) {
                hits.add(max(0.0,sum-last))
                last=sum;sum=0.0;frames=0
            }
        }
    }
    fun bpm():Int {
        if(hits.size<120 || hits.sum()<1e-6)return 0
        fun score(lag:Int):Double {
            var v=0.0
            for(i in lag until hits.size)v+=hits[i]*hits[i-lag]
            return v
        }
        val best=(30..100).maxBy { score(it)+.35*score(2*it) }
        return if(score(best)>0)(6000.0/best).roundToInt() else 0
    }
}

fun analyze(mix:Mixer,span:Span,cancel:()->Unit):Report {
    val levels=Loudness()
    val tempo=Onsets()
    val x=FloatArray(BLOCK*2)
    val results=mutableListOf<List<Float>>()
    val sum=DoubleArray(64)
    val stride=max(1L,span.length/(BLOCK*128L))
    var pos=0L
    while(pos<span.length) {
        cancel()
        val n=min(BLOCK.toLong(),span.length-pos).toInt()
        mix.render(span.start+pos,n,x)
        levels.add(x,n);tempo.add(x,n)
        if(pos/BLOCK%stride==0L) {
            val b=bands(x,n)
            results+=b
            for(i in sum.indices)sum[i]+=b[i]*b[i]
        }
        pos+=n
    }
    return levels.finish().copy(spectrum=sum.map { sqrt(it/results.size).toFloat() },
        spectrogram=results,bpm=tempo.bpm())
}

fun correlation(stereo:FloatArray):Double? {
    var ll=0.0;var rr=0.0;var lr=0.0
    for(i in stereo.indices step 2) {
        val l=stereo[i].toDouble()
        val r=stereo[i+1].toDouble()
        ll+=l*l;rr+=r*r;lr+=l*r
    }
    if(ll*rr<1e-24)return null
    return (lr/sqrt(ll*rr)).coerceIn(-1.0,1.0)
}
