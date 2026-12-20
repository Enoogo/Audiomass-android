package audio

import kotlin.math.*

data class BandControl(val threshold: Float = -20f, val ratio: Float = 3f, val makeup: Float = 0f) {
    init { require(threshold in -60f..0f && ratio in 1f..20f && makeup in -18f..18f) }
}

data class Dynamics(
    val lowHz: Float = 200f, val highHz: Float = 3200f,
    val bands: List<BandControl> = List(3) { BandControl() }
) {
    init { require(lowHz in 60f..800f && highHz in 1000f..12000f && bands.size == 3) }
}

/** Linkwitz-Riley fourth order, with phase compensation on the low path.
 * For a Butterworth pair, LP² + HP² equals an all-pass with reversed denominator. */
internal class Multiband(settings: Dynamics, attackMs: Float, releaseMs: Float) : StereoFx {
    private class Split(lowHz: Float, highHz: Float) {
        private val q = sqrt(.5f)
        private val filters = Array(8) { i ->
            Filter.band(if (i<4) lowHz else highHz, 0f, q, if (i and 2 == 0) 1 else 2)
        }
        private val phase = run {
            val w = 2*PI*highHz/RATE
            val alpha = sin(w)/(2*q)
            val a1 = -2*cos(w)/(1+alpha)
            val a2 = (1-alpha)/(1+alpha)
            Filter(a2, a1, 1.0, a1, a2)
        }
        private fun pair(i: Int, x: Double) = filters[i+1].sample(filters[i].sample(x))
        val band = DoubleArray(3)
        fun split(x: Double) {
            band[0] = phase.sample(pair(0,x))
            val upper = pair(2,x)
            band[1] = pair(4,upper)
            band[2] = pair(6,upper)
        }
    }

    private val left = Split(settings.lowHz,settings.highHz)
    private val right = Split(settings.lowHz,settings.highHz)
    private val threshold = DoubleArray(3) { 10.0.pow(settings.bands[it].threshold/20.0) }
    private val makeup = DoubleArray(3) { 10.0.pow(settings.bands[it].makeup/20.0) }
    private val exponent = DoubleArray(3) { 1.0/settings.bands[it].ratio-1.0 }
    private val envelope = DoubleArray(3)
    private val attack = 1-exp(-1000.0/(RATE*attackMs.coerceAtLeast(.1f)))
    private val release = 1-exp(-1000.0/(RATE*releaseMs.coerceAtLeast(1f)))

    override fun process(samples: FloatArray, frames: Int) {
        for (i in 0 until frames) {
            left.split(samples[2*i].toDouble())
            right.split(samples[2*i+1].toDouble())
            var l = 0.0
            var r = 0.0
            for (j in 0..2) {
                val peak = max(abs(left.band[j]),abs(right.band[j]))
                val step = if (peak>envelope[j]) attack else release
                envelope[j] += (peak-envelope[j])*step
                val gain = if (envelope[j]<=threshold[j]) makeup[j] else
                    makeup[j]*(envelope[j]/threshold[j]).pow(exponent[j])
                l += left.band[j]*gain
                r += right.band[j]*gain
            }
            samples[i*2] = l.toFloat()
            samples[i*2+1] = r.toFloat()
        }
    }
}
