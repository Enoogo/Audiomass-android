package audio

import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class ConversionTest {
    private fun render(rate:Int,hz:Int,first:Long=100,end:Long=48100):List<Float> {
        val reader=object:Reader {
            override fun read(source:Source,start:Long,n:Int,buffer:FloatArray) {
                assertTrue(start>=first && start+n<=end)
                repeat(n){
                    val v=if(hz==0).375f else sin(2*PI*hz*(start+it)/RATE).toFloat()
                    buffer[2*it]=v;buffer[2*it+1]=-v
                }
            }
        }
        val result=mutableListOf<Float>()
        val p=Project(listOf(Track("s",listOf(Clip(1,Source("x",end+64))))))
        Mixer(p,reader).use {
            renderAt(it,Span(first,end),rate,{}){x,n->
                repeat(n){i->
                    assertEquals(x[2*i],-x[2*i+1],.00001f)
                    result.add(x[2*i])
                }
            }
        }
        return result
    }

    @Test fun durationAndDc() {
        for(rate in listOf(8000,11025,22050,44100,48000,96000,192000)) {
            val out=render(rate,0)
            assertEquals(rate,out.size)
            assertTrue(out.all {abs(it-.375f)<.00001f})
            assertTrue(render(rate,0,200,201).isNotEmpty())
        }
    }

    @Test fun suppressAliases() {
        fun rms(f:Int)=sqrt(render(16000,f).drop(100).dropLast(100).map {it*it}.average())
        assertTrue(rms(1000)>.69)
        assertTrue(rms(12000)<.001)
    }

    @Test fun singleFrameCopyOnWrite() {
        val dir=Files.createTempDirectory("sample").toFile()
        try {
            val source=StoreWriter(dir).use { w->repeat(5000){w.append(.25f,-.5f)};w.commit() }
            val clip=Clip(17,source,200,5,4020,7,9)
            val out=replaceFrame(dir,clip,2248,-.125f,.75f){}
            assertEquals(clip.copy(source=out.source,offset=0),out)
            val x=FloatArray(6)
            DiskReader(dir).use {
                it.read(out.source,2047,3,x)
                assertArrayEquals(floatArrayOf(.25f,-.5f,-.125f,.75f,.25f,-.5f),x,0f)
                it.read(source,2053,1,x)
                assertEquals(.25f,x[0],0f)
            }
        } finally {dir.deleteRecursively()}
    }

    @Test fun matrixAndPhase() {
        val x=floatArrayOf(.5f,.5f,-.25f,-.25f)
        assertEquals(1.0,correlation(x)!!,1e-8)
        Processor(Effect.MATRIX,0f,2,knobs=Knobs(points=listOf(1f,0f,0f,-1f))).process(x,2)
        assertEquals(-1.0,correlation(x)!!,1e-8)
        assertNull(correlation(FloatArray(4)))
        assertArrayEquals(floatArrayOf(.5f,-.5f,-.25f,.25f),x,0f)
    }

    @Test fun separateAnalysisOfOppositeChannels() {
        val x=FloatArray(4096){ i->(sin(2*PI*64*(i/2)/2048)*(if(i%2==0)1 else -1)).toFloat()}
        assertEquals(0f,bands(x,2048).max(),0f)
        assertTrue(bands(x,2048,true,1)[4]>.95)
    }

    @Test fun alternatingDelayAcrossCalls() {
        val dsp=Processor(Effect.PINGPONG,20f,3000,knobs=Knobs(wet=1f,feedback=.5f))
        val block=FloatArray(1920)
        block[0]=1f;block[1]=1f
        dsp.process(block,960)
        assertTrue(block.all{it==0f})
        dsp.process(block,960)
        assertEquals(1f,block[0],0f)
        assertEquals(0f,block[1],0f)
        block.fill(0f)
        dsp.process(block,960)
        assertEquals(.5f,block[1],0f)
    }
}
