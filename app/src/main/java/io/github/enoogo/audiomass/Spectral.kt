package io.github.enoogo.audiomass

import audio.*
import java.io.File
import kotlin.math.*

/** One native context per render. Always advance by integral input hops and
 * round the accumulated output clock, not individual hops. */
internal object Spectral {
    init { System.loadLibrary("audiomass") }
    private external fun create(latency: IntArray): Long
    private external fun process(handle: Long, pcm: FloatArray, read: Int, written: Int,
                                 shift: Float, formants: Float, preserve: Boolean, fundamental: Float): Boolean
    private external fun destroy(handle: Long)

    fun render(dir: File, c: Clip, fx: Effect, value: Float, tuning: Tuning, cancel: () -> Unit): Source {
        require(fx == Effect.PITCH || fx == Effect.TUNE || fx == Effect.SPECTRAL)
        require(value in fx.min..fx.max)
        val speed = if (fx == Effect.SPECTRAL) value.toDouble() else 1.0
        val frames = max(1L, (c.length/speed).roundToLong())
        val latency = IntArray(2)
        val handle = create(latency)
        check(handle != 0L) { bilingual("无法初始化频谱处理器", "Cannot initialize spectral processor") }
        try {
            val skip = (latency[0]/speed).roundToLong()+latency[1]
            val hop = BLOCK/2
            val detector = Fundamental()
            val analysis = FloatArray(BLOCK*2)
            val pcm = FloatArray(BLOCK*2)
            val response = if (tuning.responseMs == 0f) 1f else
                (1-exp(-1000.0*hop/(RATE*tuning.responseMs))).toFloat()
            var shift = if (fx==Effect.PITCH) value else 0f
            var input = 0L
            var output = 0L
            DiskReader(dir).use { reader ->
                StoreWriter(dir).use { writer ->
                    while (writer.count < frames) {
                        cancel()
                        var hz = 0f
                        if (fx==Effect.TUNE && c.length>=BLOCK) {
                            val start = (input+hop/2-latency[0]-BLOCK/2).coerceIn(0,c.length-BLOCK)
                            reader.read(c.source,c.offset+start,BLOCK,analysis)
                            hz = detector.estimate(analysis)
                            val target = tuning.shift(hz)*value*.01f
                            shift = if (input==0L || hz==0f) target else shift+(target-shift)*response
                        }
                        val n = (c.length-input).coerceIn(0,hop.toLong()).toInt()
                        if (n>0) reader.read(c.source,c.offset+input,n,pcm)
                        if (n<hop) pcm.fill(0f,n*2,hop*2)
                        input += hop
                        val next = (input/speed).roundToLong()
                        val count = (next-output).toInt()
                        check(process(handle,pcm,hop,count,shift,tuning.formants,tuning.preserve,hz)) {
                            bilingual("频谱处理失败", "Spectral processing failed")
                        }
                        val first = (skip-output).coerceIn(0,count.toLong()).toInt()
                        val end = min(count.toLong(),first+frames-writer.count).toInt()
                        for (j in first until end) writer.append(pcm[2*j],pcm[2*j+1])
                        output = next
                    }
                    return writer.commit()
                }
            }
        } finally {
            destroy(handle)
        }
    }
}
