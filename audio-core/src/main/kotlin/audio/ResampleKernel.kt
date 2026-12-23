package audio

import kotlin.math.*

/** Normalized Blackman-windowed sinc. Exact integer phase accumulator is
 * external to the table. Allocate only phases actually used by this ratio. */
internal class SincTable(input: Int, output: Int) {
    val radius=ceil(24.0*max(1.0,input.toDouble()/output)).toInt()
    private val cutoff=.94*min(1.0,output.toDouble()/input)
    private val weights=arrayOfNulls<DoubleArray>(1025)
    operator fun get(phase:Int):DoubleArray {
        weights[phase]?.let { return it }
        val taps=DoubleArray(radius*2) { i ->
            val x=i-radius+1-phase/1024.0
            val a=PI*x/radius
            val sinc=if(abs(x)<1e-10) cutoff else sin(PI*x*cutoff)/(PI*x)
            sinc*(.42+.5*cos(a)+.08*cos(2*a))
        }
        val norm=taps.sum()
        for(i in taps.indices)taps[i]/=norm
        weights[phase]=taps
        return taps
    }
}

/** Causal feed with a finite lookahead. Mirror the ring for contiguous tap access.
 * Padding repeats the two edge frames, never samples outside the selection. */
class Resampler(private val rate:Int,private val emit:(Float,Float)->Unit) {
    init { require(rate in 8000..384000) }
    private val table=if(rate==RATE)null else SincTable(rate,RATE)
    private val radius=table?.radius ?: 0
    private val size=radius*2
    private val ring=FloatArray(size*4)
    private var consumed=0L
    private var next=0L
    private var finished=false
    private var lastL=0f
    private var lastR=0f

    fun push(left:Float,right:Float) {
        check(!finished)
        require(left.isFinite() && right.isFinite())
        if(table==null) {emit(left,right);return}
        if(consumed==0L) {
            for(i in 0 until size*2) {
                ring[2*i]=left
                ring[2*i+1]=right
            }
        }
        lastL=left
        lastR=right
        feed(left,right,Long.MAX_VALUE)
    }

    private fun feed(l:Float,r:Float,limit:Long) {
        val slot=(consumed%size).toInt()*2
        ring[slot]=l
        ring[slot+1]=r
        ring[slot+size*2]=l
        ring[slot+size*2+1]=r
        consumed++
        while(next<limit && next/RATE+radius<consumed) {
            val center=next/RATE
            val phase=((next%RATE*1024+RATE/2)/RATE).toInt()
            val taps=table!![phase]
            var j=((center+size-radius+1)%size).toInt()*2
            var a=0.0
            var b=0.0
            for(tap in taps) {
                a+=ring[j++]*tap
                b+=ring[j++]*tap
            }
            emit(a.toFloat(),b.toFloat())
            next+=rate
        }
    }

    fun finish() {
        if(finished)return
        finished=true
        if(table==null || consumed==0L)return
        val limit=consumed*RATE
        repeat(radius) {feed(lastL,lastR,limit)}
    }
}
