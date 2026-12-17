package audio

import kotlin.math.abs
import kotlin.system.measureNanoTime
import org.junit.Test
import org.junit.Assert.*

class LoadTest {
    @Test fun fourTracksTenMinutes() {
        val duration=RATE*600L
        val project=Project(List(4) { index ->
            Track("Track $index",listOf(Clip(index.toLong(),Source("tone",duration))),volume=.25f)
        })
        val reader=object: Reader {
            override fun read(source: Source, first: Long,n: Int,buffer: FloatArray) {
                for(i in 0 until n) {
                    val value=(((i+first)%240)-120)/240f
                    buffer[i*2]=value; buffer[i*2+1]=value
                }
            }
        }
        val mixer=Mixer(project,reader)
        val buf=FloatArray(1024)
        var pos=0L
        var count=0
        var sum=0.0
        val elapsed=measureNanoTime {
            while(pos<duration) {
                mixer.render(pos,512,buf)
                sum+=abs(buf[0]);pos+=512;count++
            }
        }
        assertEquals(56250,count)
        assertTrue(sum>0)
        assertEquals(duration,pos)
        println("Synthetic four tracks: $count blocks, $pos frames, ${elapsed/1000000} ms")
    }
}
