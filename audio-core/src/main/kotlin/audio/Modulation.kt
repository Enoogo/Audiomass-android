package audio

import kotlin.math.*

internal fun interface StereoFx {
    fun process(samples: FloatArray, frames: Int)
}

/** Quantization with a sample-and-hold clock shared by the two channels. */
internal class Crusher(bits: Int, private val hold: Int, private val wet: Float) : StereoFx {
    init { require(bits in 2..16 && hold in 1..64 && wet in 0f..1f) }
    private val steps = (1 shl (bits-1)).toFloat()
    private val last = FloatArray(2)
    private var remaining = 0
    override fun process(samples: FloatArray, frames: Int) {
        for (i in 0 until frames) {
            for (ch in 0..1) {
                val k = 2*i+ch
                val x = samples[k]
                if (remaining == 0) last[ch] = round(x*steps).coerceIn(-steps,steps-1)/steps
                samples[k] = (1-wet)*x + wet*last[ch]
            }
            if (remaining-- == 0) remaining = hold-1
        }
    }
}

/** Six cascaded first-order all-pass sections. LFO sweeps 220..3520 Hz.
 * Interpolate the coefficient over 32 samples to avoid trig at sample rate. */
internal class Phaser(rate: Float, private val feedback: Float, private val wet: Float) : StereoFx {
    init { require(rate in .05f..8f && abs(feedback)<=.9f && wet in 0f..1f) }
    private val stages = Array(2) { FloatArray(6) }
    private val returned = FloatArray(2)
    private val delta = 2*PI*rate*32/RATE
    private var phase = 0.0
    private var steps = 0
    private var coefficient = at(0.0)
    private var increment = 0f
    private fun at(angle: Double): Float {
        val g = tan(PI*880*4.0.pow(sin(angle))/RATE)
        return ((1-g)/(1+g)).toFloat()
    }
    override fun process(samples: FloatArray, frames: Int) {
        for (i in 0 until frames) {
            if (steps == 0) {
                phase = (phase+delta)%(2*PI)
                increment = (at(phase)-coefficient)/32
                steps = 32
            }
            for (ch in 0..1) {
                val k = 2*i+ch
                val original = samples[k]
                var x = original+feedback*returned[ch]
                val state = stages[ch]
                for (s in state.indices) {
                    val y = state[s]-coefficient*x
                    state[s] = x+coefficient*y
                    x = y
                }
                returned[ch] = x
                samples[k] = original*(1-wet) + x*wet
            }
            coefficient += increment
            steps--
        }
    }
}
