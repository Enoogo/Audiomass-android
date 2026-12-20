package audio

import kotlin.math.*
import java.nio.file.Files
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class AdvancedFxTest {
    private fun tone(hz: Double, n: Int=BLOCK) = FloatArray(n*2) {
        (.7*sin(2*PI*hz*(it/2)/RATE)*(if (it%2==0) 1 else -1)).toFloat()
    }

    @Test fun oldAndNewPresets() {
        val old = Preset.decode(Effect.GAIN,"3,0,1,10|1000,0,1,0|5,100,4,6,.34,.45,1.8,2")
        assertEquals(3f,old.value,0f)
        val current = old.copy(tuning=Tuning(Scale.MINOR,9,442f,33f,true,3f),hold=11,
            dynamics=Dynamics(95f,4600f,List(3){BandControl(-30f+it,3f+it,1f)}))
        assertEquals(current,Preset.decode(Effect.GAIN,current.encode()))
        for (bad in listOf("0|4000,2",old.encode().replaceFirst("3.0","NaN"),"truncated")) {
            assertTrue(runCatching { Preset.decode(Effect.GAIN,bad) }.isFailure)
        }
    }

    @Test fun pitchEstimator() {
        val detector = Fundamental()
        assertEquals(0f,detector.estimate(FloatArray(BLOCK*2)),0f)
        assertEquals(0f,detector.estimate(FloatArray(BLOCK*2){.3f}),0f)
        val random = kotlin.random.Random(17)
        assertEquals(0f,detector.estimate(FloatArray(BLOCK*2){random.nextFloat()-.5f}),0f)
        for (f in listOf(64.0,110.0,224.0,432.0,440.0,980.0)) {
            val detected = detector.estimate(tone(f))
            assertEquals(f, detected.toDouble(), f*.004)
        }
    }

    @Test fun correctionInSemitones() {
        assertEquals(0f, Tuning().shift(0f), 0f)
        assertEquals(.3177f, Tuning().shift(432f), .001f)
        assertEquals(0f, Tuning(concertA=432f).shift(432f), 1e-5f)
        assertEquals(-.863f, Tuning(Scale.MAJOR,0).shift(275f), .015f)
        assertEquals(0f, Tuning(Scale.MINOR,9).shift(440f), .001f)
    }

    @Test fun heldStereoSamples() {
        val fx = Crusher(3,3,1f)
        val x = floatArrayOf(.45f,-.44f, .01f,.02f, .1f,.3f, 1f,-1.1f)
        fx.process(x,4)
        assertArrayEquals(floatArrayOf(.5f,-.5f, .5f,-.5f, .5f,-.5f, .75f,-1f),x,0f)
    }

    @Test fun stateSurvivesArbitraryChunks() {
        val x = tone(335.7,12345)
        for (build in listOf<()->StereoFx>({ Phaser(3f,.87f,.4f) }, { Crusher(4,17,.84f) },
            { Multiband(Dynamics(),3f,150f) })) {
            val reference=x.copyOf()
            build().process(reference, x.size/2)
            val fx=build()
            for (j in x.indices step 654) {
                val block = x.copyOfRange(j,min(j+654,x.size))
                fx.process(block,block.size/2)
                for (i in block.indices) {
                    assertEquals(reference[j+i],block[i],0f)
                    if (i%2==0) assertEquals(-block[i],block[i+1],.00001f)
                }
            }
            assertFalse(x.contentEquals(reference))
            assertTrue(reference.all { it.isFinite() && abs(it)<3f })
        }
    }

    @Test fun crossoverPowerAndIsolation() {
        val bypass = BandControl(ratio=1f)
        val clean = Dynamics(bands=List(3){bypass})
        val lowOnly = clean.copy(bands=listOf(BandControl(-40f,10f),bypass,bypass))
        fun ratio(freq: Double, d: Dynamics): Double {
            val x=tone(freq,RATE)
            Multiband(d,3f,100f).process(x,RATE)
            return sqrt(x.takeLast(RATE).sumOf { it.toDouble()*it }/RATE*2)/.7
        }
        for (f in listOf(60.0,200.0,500.0,3200.0,10000.0)) assertEquals(1.0,ratio(f,clean),.0001)
        assertTrue(ratio(70.0,lowOnly)<.1)
        assertTrue(ratio(6000.0,lowOnly)>.99)
    }

    @Test fun cancellationDoesNotCommitPartialFiles() {
        val dir=Files.createTempDirectory("cancel-render").toFile()
        try {
            for (fx in listOf(Effect.CRUSH,Effect.PHASER,Effect.MULTIBAND)) {
                var blocks=0
                assertThrows(CancellationException::class.java) {
                    studioEffect(dir,Clip(1,Source("silence",48000)),fx,fx.initial,FxSettings()) {
                        if (++blocks==6) throw CancellationException()
                    }
                }
                assertEquals(0,dir.listFiles()!!.size)
            }
        } finally { dir.delete() }
    }
}
