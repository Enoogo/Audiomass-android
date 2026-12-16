package audio

import java.io.*
import java.nio.*
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class RenderTest {
    @Test fun readAheadAndSeek() {
        val dir=Files.createTempDirectory("window").toFile()
        try {
            val src=StoreWriter(dir).use { w ->
                repeat(16600) {w.append(it.toFloat(),-it.toFloat())}
                w.commit()
            }
            DiskReader(dir).use { reader ->
                val data=FloatArray(BLOCK*2)
                repeat(32) { i->
                    reader.read(src,512L*i,512,data)
                    assertEquals((512*i).toFloat(),data.first(),0f)
                    assertEquals(-(512*i+511).toFloat(),data[1023],0f)
                }
                assertEquals(2,reader.diskReads)
                for(pos in listOf(16200L,0L,8111L,111L)) {
                    reader.read(src,pos,400,data)
                    assertEquals(pos.toFloat(),data[0],0f)
                    assertEquals(-(pos+399).toFloat(),data[799],0f)
                }
            }
        } finally { dir.listFiles()?.forEach {it.delete()};dir.delete() }
    }
    private val reader=object: Reader {
        override fun read(source: Source,first: Long,n: Int,buffer: FloatArray) {
            repeat(n) { buffer[it*2]=1f; buffer[it*2+1]=-1f }
        }
    }
    private val p=Project(listOf(Track("test",listOf(Clip(1,Source("sample",5000))))))
    private fun render(bits: Int,channels: Int): ByteBuffer {
        val out=ByteArrayOutputStream()
        wav(out,Mixer(p,reader),Span(50,3500),channels,bits,false) {}
        return ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.LITTLE_ENDIAN)
    }
    @Test fun wav16() {
        val b=render(16,2)
        assertEquals(3450*4,b.getInt(40))
        assertEquals(32767,b.getShort(44).toInt())
        assertEquals(-32768,b.getShort(46).toInt())
    }
    @Test fun wav24Mono() {
        val b=render(24,1)
        assertEquals(3450*3+44,b.capacity())
        for(i in 44 until b.capacity()) assertEquals(0,b[i].toInt())
    }
    @Test fun floatWave() {
        val b=render(32,2)
        assertEquals(3,b.getShort(20).toInt())
        assertEquals(3450,b.getInt(44))
        assertEquals(-1f,b.getFloat(60),0f)
    }
    @Test fun continuousFade() {
        val dsp=Processor(Effect.IN,0f,4)
        val a=FloatArray(4){1f}
        dsp.process(a,2);assertEquals(0f,a[0],0f)
        a.fill(1f);dsp.process(a,2);assertEquals(1f,a[3],0f)
    }
    @Test fun limiter() {
        val x=floatArrayOf(2f,-2f)
        Processor(Effect.LIMIT,0f,1).process(x,1)
        assertArrayEquals(floatArrayOf(1f,-1f),x,0f)
    }
    @Test fun effectsFinite() {
        for(e in Effect.entries) {
            val x=FloatArray(5000){if(it%2==0) .3f else -.6f}
            Processor(e,e.initial,2500).process(x,2500)
            assertTrue(e.name,x.all { it.isFinite() })
        }
    }
    @Test fun arrangementRoundTrip() {
        val dir=Files.createTempDirectory("arrangement").toFile()
        try {
            val src=Source("silence",4800)
            val t=Track("二重奏",listOf(Clip(1,src,name="上"),Clip(2,src,2400,name="下")),height=1.5f).crossfade(1)
            val project=Project(listOf(t),bpm=96f,beats=3,view=ViewState(0,2,1200,480,90f,112f))
            val file=File(dir,"transfer.amss")
            saveAmss(project,dir,file,byteArrayOf()){}
            val p=loadAmss(file,dir,10){}.first
            val track=p.tracks.single()
            assertEquals(1.5f,track.height,0f)
            assertEquals("下",track.clips.last().name)
            assertEquals(11L,track.clips.first().crossTo)
            assertEquals(11L,p.view.selected)
            assertEquals(1200L,p.view.playhead)
            assertEquals(96f,p.bpm,0f)
            assertEquals(3,p.beats)
            assertEquals(0L,track.crossfade(10).clips.first().fadeOut)
        } finally {dir.listFiles()?.forEach {it.delete()};dir.delete()}
    }
    @Test fun projectRoundTrip() {
        val dir=Files.createTempDirectory("am-test").toFile()
        try {
            val s=StoreWriter(dir).use { out ->
                repeat(4800) { out.append(it/4800f,-it/4800f) }
                out.commit()
            }
            val t=Track("轨道",listOf(Clip(1,s),Clip(2,s,4800)),pan=.25f)
            val f=File(dir,"out.amss")
            saveAmss(Project(listOf(t)),dir,f,"[]".toByteArray()) {}
            val (p,marks)=loadAmss(f,dir,100) {}
            assertEquals("[]",String(marks))
            assertEquals("轨道",p.tracks.single().name)
            val clips=p.tracks.single().clips
            assertEquals(clips[0].source,clips[1].source)
            assertEquals(9600L,p.duration)
            val x=FloatArray(2)
            DiskReader(dir).use { it.read(clips.first().source,2400,1,x) }
            assertArrayEquals(floatArrayOf(.5f,-.5f),x,0f)
            RandomAccessFile(f,"rw").use { it.setLength(150) }
            assertTrue(runCatching { loadAmss(f,dir,1) {} }.isFailure)
        } finally { dir.listFiles()?.forEach { it.delete() };dir.delete() }
    }
}
