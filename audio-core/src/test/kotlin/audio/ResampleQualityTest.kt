package audio

import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class ResampleQualityTest {
    @Test fun toneAndAliasRejection() {
        fun rms(rate:Int,hz:Int):Double {
            var frames=0
            var sum=0.0
            val processor=Resampler(rate) { l,r ->
                if(frames in 200 until RATE-200) sum+=l*l
                assertEquals(-l,r,1e-6f)
                frames++
            }
            repeat(rate) {
                val v=sin(it*(2*PI*hz/rate)).toFloat()
                processor.push(v,-v)
            }
            processor.finish()
            assertEquals(RATE,frames)
            return sqrt(sum/(RATE-400))
        }
        for(rate in listOf(96000,192000,384000)) {
            val tone=rms(rate,1000)
            val rejected=rms(rate,32000)
            println("input=$rate Hz, 1000 Hz RMS=$tone, 32000 Hz alias RMS=$rejected")
            assertEquals(sqrt(.5),tone,.002)
            assertTrue(rejected<.0002)
        }
        assertEquals(sqrt(.5),rms(44100,14000),.003)
    }

    @Test fun edgePaddingLengthAndClock() {
        for(rate in listOf(8000,11025,22050,24000,44100,48000,96000,192000,384000)) {
            for(len in listOf(0,1,4,97,2047,2049)) {
                var frames=0
                val r=Resampler(rate){l,v ->
                    assertEquals(.8f,l,1e-7f)
                    assertEquals(-.2f,v,1e-7f)
                    frames++
                }
                repeat(len){r.push(.8f,-.2f)}
                r.finish()
                r.finish()
                assertEquals((len*RATE+rate-1)/rate,frames)
            }
        }
    }

    @Test fun unchangedClockBitExact() {
        val rng=kotlin.random.Random(390)
        val data=FloatArray(96000){rng.nextFloat()*2-1}
        var k=0
        val r=Resampler(RATE){l,v->
            assertEquals(data[k++],l,0f)
            assertEquals(data[k++],v,0f)
        }
        for(i in data.indices step 2)r.push(data[i],data[i+1])
        r.finish()
        assertEquals(data.size,k)
    }

    @Test fun boundedLoudnessGating() {
        val ordinary=GateEnergies(20000)
        val limited=GateEnergies(300)
        val rng=kotlin.random.Random(74)
        repeat(19000) {
            val energy=10.0.pow(rng.nextDouble(-9.0,0.0))
            ordinary.add(energy)
            limited.add(energy)
        }
        assertEquals(ordinary.integrated(),limited.integrated(),.02)
        val silent=GateEnergies(8)
        repeat(100000){silent.add(0.0)}
        assertEquals(Double.NEGATIVE_INFINITY,silent.integrated(),0.0)
        val stable=GateEnergies(1)
        repeat(150000){stable.add(.1)}
        assertEquals(-10.691,stable.integrated(),1e-6)
    }
}
