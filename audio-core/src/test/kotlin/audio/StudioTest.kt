package audio

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class StudioTest {
    @Test fun liveMixKeepsExportFrozen() {
        val a=Track("A",listOf(Clip(1,Source("A",100))))
        val b=Track("B",listOf(Clip(2,Source("B",100))))
        val p=Project(listOf(a,b))
        val reader=object:Reader {
            override fun read(source:Source,first:Long,n:Int,buffer:FloatArray) {
                buffer.fill(if(source.id=="A").25f else .5f)
            }
        }
        val mixer=Mixer(p,reader)
        val out=FloatArray(16)
        mixer.live=MixPlan(p)
        mixer.render(0,8,out)
        assertArrayEquals(floatArrayOf(.25f,.5f),mixer.takePeaks(),0f)
        val changed=p.replace(0,a.copy(solo=true,volume=.8f,pan=1f)).copy(master=.5f)
        assertTrue(mixer.live!!.sameTimeline(changed))
        assertFalse(mixer.live!!.sameTimeline(Project(listOf(b,a))))
        mixer.live=MixPlan(changed)
        mixer.render(8,8,out)
        assertEquals(.1f,out[1],.00001f)
        assertEquals(0f,out[0],0f)
        assertArrayEquals(floatArrayOf(.2f,0f),mixer.takePeaks(),.00001f)
        mixer.live=null
        mixer.render(8,8,out)
        assertEquals(.75f,out[0],0f)
    }
    @Test fun customCurveAndPreset() {
        val k=Knobs(knee=0f,wet=1f,points=listOf(-12f,-6f))
        assertEquals(k,Knobs.decode(k.encode()))
        assertEquals(Knobs(),Knobs.decode(null))
        assertEquals(-12.0,k.interpolate(0f,-3f,1.0/3),1e-6)
        assertEquals(-9.0,k.interpolate(0f,-3f,.5),1e-6)
        assertEquals(-3.0,k.interpolate(0f,-3f,1.0),1e-6)
    }
    @Test fun compressorRatio() {
        val x=FloatArray(9600){1f}
        Processor(Effect.COMPRESS,-12f,4800,knobs=Knobs(attack=.1f,knee=0f,ratio=4f)).process(x,4800)
        assertEquals(-9.0,dbfs(x.last().toDouble()),.01)
    }
    @Test fun feedbackAcrossBlocks() {
        val dsp=Processor(Effect.DELAY,20f,1921,knobs=Knobs(feedback=.5f,wet=1f))
        val x=FloatArray(1920)
        x[0]=1f
        dsp.process(x,960)
        assertEquals(0f,x[0],0f)
        dsp.process(x,960)
        assertEquals(1f,x[0],0f)
        x.fill(0f);dsp.process(x,1)
        assertEquals(.5f,x[0],0f)
    }
}
