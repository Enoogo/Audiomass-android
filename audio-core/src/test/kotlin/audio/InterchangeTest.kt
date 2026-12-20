package audio

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class InterchangeTest {
    @Test fun audioMassAndAndroid() {
        val dir=Files.createTempDirectory("amss").toFile()
        try {
            val source=StoreWriter(dir).use { writer ->
                repeat(4800) {writer.append(.25f,-.5f)}
                writer.commit()
            }
            val one=Clip(1,source,name="a")
            val two=Clip(2,source,start=2400,gain=.5f,name="b")
            val track=Track("人声",listOf(one,two)).crossfade(1)
            val p=Project(listOf(track,Track("音乐",listOf(one.copy(id=3)),armed=true)),master=.75f,
                bpm=123f,beats=6,beatUnit=8,view=ViewState(0,2))
            val file=File(dir,"android.amss")
            val marks="""[{"id":"m1","name":"第一拍","time":0}]""".toByteArray()
            saveAmss(p,dir,file,marks){}
            val (loaded,markers)=loadAmss(file,dir,10){}
            assertArrayEquals(marks,markers)
            assertEquals(loaded.tracks[0].clips[0].source,loaded.tracks[1].clips[0].source)
            val buf=FloatArray(BLOCK*2)
            DiskReader(dir).use { reader ->
                reader.read(loaded.tracks[0].clips[1].source,0,1,buf)
                assertEquals(.125f,buf[0],0f)
                assertEquals(-.25f,buf[1],0f)
                reader.read(source,0,1,buf)
                assertEquals(.25f,buf[0],0f)
            }
            val upstream=System.getenv("AUDIOMASS_WEB_CODEC") ?: return
            val web=File(dir,"web.amss")
            val proc=ProcessBuilder("node","../tools/amss-check.mjs",upstream,file.path,web.path)
                .redirectErrorStream(true).start()
            try {
                assertTrue(proc.waitFor(30,java.util.concurrent.TimeUnit.SECONDS))
                val result=proc.inputStream.bufferedReader().use { it.readText() }
                println(result)
                assertEquals(result,0,proc.exitValue())
            } finally { proc.destroy() }
            val (back,m)=loadAmss(web,dir,100){}
            assertEquals(87f,back.bpm,0f)
            assertEquals(101L,back.tracks.first().clips.first().crossTo)
            assertEquals("网页改名",back.tracks.first().clips.last().name)
            assertEquals(.25f,back.tracks.first().volume,0f)
            assertEquals(101L,back.view.selected)
            assertArrayEquals(marks,m)
            val extra=back.tracks[1].clips.last()
            assertEquals(48000L,extra.length)
            DiskReader(dir).use { it.read(extra.source,1000,1,buf) }
            assertEquals(.5f,buf[0],1e-6f)
            assertEquals(buf[0],buf[1],0f)
            println("AudioMass encoder -> Android OK")
        } finally { dir.deleteRecursively() }
    }
    @Test fun snapBothSidesAndRespectOffsets() {
        val c=Clip(1,Source("test",1200),start=2000,offset=100,length=800)
        val reader=object:Reader {
            override fun read(source:Source,first:Long,n:Int,buffer:FloatArray) {
                for(i in 0 until n) {
                    buffer[2*i]=if((first+i)%100==0L)0f else .5f
                    buffer[2*i+1]=1f
                }
            }
        }
        assertEquals(Span(2100,2500),reader.snapSelection(c,Span(2142,2466)))
        assertEquals(Span(2201,2202),reader.snapSelection(c,Span(2201,2202)))
        assertEquals(Span(1800,2900),reader.snapSelection(c,Span(1800,2900)))
        assertEquals(2100L,reader.zeroCrossing(c,2150))
        assertEquals(2150L,reader.zeroCrossing(c,2150,1))
        assertEquals(2800L,reader.zeroCrossing(c,2800))
    }
    @Test fun percentilesUseOnlyLastWindow() {
        val metrics=Metrics(100)
        repeat(10){metrics.render(5000,1)}
        repeat(100){metrics.render(it+1L,0)}
        metrics.finish(Metrics.Outcome.TIMEOUT,1000)
        val snap=metrics.snapshot()
        assertEquals(110L,snap.count)
        assertEquals(99L,snap.p99)
        assertEquals(50L,snap.p50)
        assertEquals(100L,snap.worst)
        assertEquals(10L,snap.underruns)
        assertEquals(1L,snap.timeouts)
        metrics.reset()
        assertEquals(0L,metrics.snapshot().p99)
    }
}
