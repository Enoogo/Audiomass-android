package audio

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import kotlin.math.*

class AnalysisTest {
    private val tone=FloatArray(BLOCK*2) { (.1*sin(2*PI*1000*(it/2)/RATE)).toFloat() }

    @Test fun stereoLoudness() {
        val m=Loudness()
        val data=FloatArray(960*2) { (.1*sin(2*PI*1000*(it/2)/RATE)).toFloat() }
        repeat(100) {m.add(data,960)}
        val report=m.finish()
        assertEquals(-20.0,report.lufs,.15)
        assertEquals(.1,report.truePeak,.002)
        assertEquals(-23.01,dbfs(report.rms),.05)
        assertEquals(2f,loudnessGain(report,-14f,-1f),.05f)
        assertEquals(1f,loudnessGain(report,-8f,-20f),.03f)
    }
    @Test fun silentGainIsSafe() {
        val m=Loudness()
        repeat(20) {m.add(FloatArray(4096),2048)}
        assertEquals(1f,loudnessGain(m.finish(),-14f,-1f),0f)
    }
    @Test fun fftBin() {
        val a=bands(tone,BLOCK)
        val i=a.indices.maxBy { a[it] }
        assertTrue(i in 33..36)
    }
    @Test fun detect120() {
        val m=Onsets()
        for(i in 0..399)m.add(FloatArray(960){ if(i%50==0)1f else 0f },480)
        assertEquals(120,m.bpm())
    }
    @Test fun bandGain() {
        val f=Filter.band(1000f,6f,1f)
        var v=0.0
        repeat(4800) { v=max(v,abs(f.sample(sin(2*PI*1000*it/RATE)))) }
        assertEquals(2.0,v,.03)
    }
    @Test fun offlineEffects() {
        val dir=Files.createTempDirectory("audio-fx").toFile()
        try {
            val source=StoreWriter(dir).use { w ->
                repeat(RATE) { i ->
                    val v=sin(2*PI*400*i/RATE).toFloat()
                    w.append(v,-v)
                }
                w.commit()
            }
            val clip=Clip(1,source)
            fun process(f:Effect,v:Float=f.initial,o:FxSettings=FxSettings())=studioEffect(dir,clip,f,v,o){}
            val fast=process(Effect.STRETCH,1.5f)
            assertEquals(32000L,fast.length)
            val buf=FloatArray(BLOCK*2)
            DiskReader(dir).use { reader ->
                reader.read(fast,6000,BLOCK,buf)
                val rising=(1 until BLOCK).count { buf[2*it-2]<0 && buf[2*it]>=0 }
                assertTrue(rising in 16..18)
                val left=process(Effect.LEFT)
                reader.read(left,0,BLOCK,buf)
                for(i in 0 until BLOCK)assertEquals(buf[2*i],buf[2*i+1],0f)
            }
            assertEquals(91200L,process(Effect.LOOP,50f,FxSettings(repeatCount=2)).length)
            for(f in listOf(Effect.DECLICK,Effect.SILENCE,Effect.REPAIR,Effect.LUFS,Effect.AUTOMATE))
                assertEquals(48000L,process(f).length)
        } finally {dir.listFiles()?.forEach { it.delete() };dir.delete()}
    }
}
