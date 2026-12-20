package audio

import kotlin.math.*

enum class Scale(val degrees: Set<Int>) {
    CHROMATIC((0..11).toSet()),
    MAJOR(setOf(0,2,4,5,7,9,11)),
    MINOR(setOf(0,2,3,5,7,8,10)),
    PENTATONIC(setOf(0,2,4,7,9))
}

/** Targets are in concert pitch, root 0 = C. A zero estimate denotes unvoiced audio. */
data class Tuning(
    val scale: Scale = Scale.CHROMATIC,
    val root: Int = 0,
    val concertA: Float = 440f,
    val responseMs: Float = 55f,
    val preserve: Boolean = false,
    val formants: Float = 0f
) {
    init {
        require(root in 0..11 && concertA in 400f..480f && responseMs in 0f..500f && formants in -12f..12f)
    }
    fun shift(hz: Float): Float {
        if (hz !in 50f..1500f) return 0f
        val midi = 69 + 12*log2(hz.toDouble()/concertA)
        val center = midi.roundToInt()
        var best = 12.0
        for (note in center-3..center+3) {
            val offset = note-midi
            if (abs(offset)<abs(best) && (note-root+12)%12 in scale.degrees) best = offset
        }
        return best.toFloat()
    }
}

/**
 * YIN difference and cumulative mean normalization on a 42.7 ms frame.
 * Select the louder channel before decimating, including for anti-phase stereo.
 * State is local to an effect render. No audio is retained beyond this frame.
 */
class Fundamental {
    private val input = DoubleArray(BLOCK/4)
    private val difference = DoubleArray(202)
    fun estimate(stereo: FloatArray): Float {
        require(stereo.size >= 2*BLOCK)
        var l = 0.0
        var r = 0.0
        for (i in 0 until BLOCK) {
            l += stereo[2*i].toDouble()*stereo[2*i]
            r += stereo[2*i+1].toDouble()*stereo[2*i+1]
        }
        if (max(l,r)<BLOCK*1e-8) return 0f
        val ch = if (l>=r) 0 else 1
        var sum = 0.0
        var energy = 0.0
        for (i in input.indices) {
            val j = i*8+ch
            val x = .25*(stereo[j]+stereo[j+2]+stereo[j+4]+stereo[j+6])
            input[i] = x
            sum += x
            energy += x*x
        }
        if (energy-sum*sum/input.size < input.size*1e-8) return 0f
        var total = 0.0
        val width = input.size-difference.size
        for (lag in 1..difference.lastIndex) {
            var d = 0.0
            for (j in 0 until width) {
                val delta = input[j]-input[j+lag]
                d += delta*delta
            }
            total += d
            difference[lag] = if (total>1e-14) d*lag/total else 1.0
            val k = lag-1
            if (k<10) continue
            val a = difference[k-1]
            val b = difference[k]
            val c = difference[k+1]
            if (b<.14 && b<=a && b<c) {
                val delta = (.5*(a-c)/(a-2*b+c)).coerceIn(-.5,.5)
                return (RATE/4.0/(k+delta)).toFloat()
            }
        }
        return 0f
    }
}
