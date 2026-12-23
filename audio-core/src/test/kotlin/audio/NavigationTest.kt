package audio

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.CancellationException

class NavigationTest {
    private val clip=Clip(1,Source("s",500000))
    private val p=Project(listOf(Track("tone",listOf(clip))),markers=listOf(
        Marker(32000,"C"),Marker(4000,"A"),Marker(16000,"B"),Marker(32000,"D")))
    @Test fun selectWithMixedUnits() {
        assertEquals(96000L,parseTime("2.000"))
        assertEquals(96000L,parseTime("02,0"))
        assertEquals(96000L,parseTime("96000F"))
        assertEquals(96000L,parseTime("0:02"))
        assertEquals(174000000L,parseTime("01:00:25"))
        for(text in listOf("NaN","infinity","-0.1","-1f","12:60","1::20","4:0:0:0","0.3:1"))
            assertTrue(text,runCatching {parseTime(text)}.isFailure)
    }
    @Test fun backingExcludesArmedTrackAndDoesNotChangeProject() {
        val source=p.copy(tracks=listOf(p.tracks[0].copy(solo=true,armed=true),Track("music",listOf(clip.copy(id=2)))))
        val backing=source.backingMix(0,.4f)
        assertEquals(listOf(1),MixPlan(backing).audible.map {it.index})
        assertEquals(listOf(0),MixPlan(source).audible.map {it.index})
        assertEquals(.4f,backing.master,0f)
        val take=Source("mic",48000)
        val trimmed=take.recordedClip(3,12000,120)
        assertEquals(5760L,trimmed.offset)
        assertEquals(42240L,trimmed.length)
        assertEquals(12000L,trimmed.start)
        assertEquals(0L,Source("short",100).recordedClip(5,0,120).offset)
    }
    @Test fun rulerClocksAndTempo() {
        assertEquals("01:12.500",p.rulerText(3480000,Ruler.CLOCK))
        assertEquals("72.500 s",p.rulerText(3480000,Ruler.SECONDS))
        assertEquals("48001",p.rulerText(48001,Ruler.FRAMES))
        assertEquals("2.1.000",p.rulerText(96000,Ruler.BARS))
        assertEquals("2.2.480",p.copy(beats=6,beatUnit=8).rulerText(90000,Ruler.BARS))
    }
    @Test fun markerSearchWorksInBothDirections() {
        val span=Span(8000,20000)
        assertEquals(4000L,p.neighbor(0,true,span))
        assertEquals(8000L,p.neighbor(4000,true,span))
        assertEquals(16000L,p.neighbor(20000,false,span))
        assertEquals(20000L,p.neighbor(32000,false,span))
        assertEquals(p.duration,p.neighbor(32000,true,span))
        assertEquals(0L,p.neighbor(0,false,null))
        assertEquals(listOf(0L,12000L),p.markersIn(Span(4000,32000)).map { it.frame })
    }
    @Test fun meterUsesAbsoluteFrameAndFirstTie() {
        val reader=object:Reader {
            override fun read(source:Source,first:Long,n:Int,buffer:FloatArray) {
                for(i in 0 until n) {
                    buffer[2*i]=if(first+i in 2600L..2601L) -1.1f else .1f
                    buffer[2*i+1]=if(first+i==2400L) .9f else 0f
                }
            }
        }
        val report=Mixer(p,reader).inspect(Span(300,4100)){}
        assertEquals(2600L,report.left.frame)
        assertEquals(2400L,report.right.frame)
        assertEquals(2L,report.left.clipped)
        assertEquals(0L,report.right.clipped)
        assertFalse(report.equal)
        assertEquals(.9f,report.right.peak,0f)
        assertEquals(.9/kotlin.math.sqrt(3800.0),report.right.rms,1e-8)
        assertThrows(CancellationException::class.java) {
            Mixer(p,reader).inspect(Span(100,300)){throw CancellationException()}
        }
    }
    @Test fun selectionMixIncludesOriginalFadeAndTrailingSilence() {
        val dir=Files.createTempDirectory("draft").toFile()
        try {
            val src=StoreWriter(dir).use { w -> repeat(4000){w.append(.5f,-.25f)};w.commit() }
            val project=Project(listOf(
                Track("a",listOf(Clip(1,src,fadeIn=2000)),volume=.5f),
                Track("b",listOf(Clip(2,src,start=3000)),mute=true)),master=.8f)
            val s=project.mixRange(dir,Span(1000,6000)){}
            assertEquals(5000L,s.length)
            val data=FloatArray(4)
            DiskReader(dir).use { reader ->
                reader.read(s,0,1,data)
                assertEquals(.1f,data[0],1e-6f)
                assertEquals(-.05f,data[1],1e-6f)
                reader.read(s,2999,2,data)
                assertArrayEquals(floatArrayOf(.2f,-.1f,0f,0f),data,1e-6f)
            }
            val before=dir.list()!!.toSet()
            assertThrows(CancellationException::class.java) {
                project.mixRange(dir,Span(0,7000)){throw CancellationException()}
            }
            assertEquals(before,dir.list()!!.toSet())
        } finally {dir.deleteRecursively()}
    }
}
