package audio
import org.junit.Test
import org.junit.Assert.*

class MixTest {
    private val a = Track("A",listOf(Clip(1,Source("a",4))))
    private val b = Track("B",listOf(Clip(2,Source("b",3),2)))
    private val reader = object: Reader {
        override fun read(source: Source, first: Long, n: Int, buffer: FloatArray) {
            for (i in 0 until n) {
                val x = when (source.id) { "a" -> 0.5f; "b" -> 0.25f; else -> first.toFloat()+i }
                buffer[i*2] = x; buffer[i*2+1] = x
            }
        }
    }
    private fun render(vararg tracks: Track, start: Long = 1) =
        FloatArray(8).also { Mixer(Project(tracks.toList()),reader).render(start,4,it) }
    @Test fun overlap() = assertArrayEquals(floatArrayOf(.5f,.5f,.75f,.75f,.75f,.75f,.25f,.25f),render(a,b),0f)
    @Test fun mute() = assertArrayEquals(floatArrayOf(.5f,.5f,.5f,.5f,.5f,.5f,0f,0f),render(a,b.copy(mute=true)),0f)
    @Test fun soloMuted() = assertArrayEquals(FloatArray(8),render(a,b.copy(solo=true,mute=true)),0f)
    @Test fun soloPan() = assertArrayEquals(floatArrayOf(0f,0f,0f,.25f,0f,.25f,0f,.25f),render(a,b.copy(solo=true,pan=1f)),0f)
    @Test fun empty() = assertArrayEquals(FloatArray(8),render(),0f)
    @Test fun offsetAndEnd() {
        val t=Track("x",listOf(Clip(3,Source("x",10),2,7,2)))
        assertArrayEquals(floatArrayOf(0f,0f,7f,7f,8f,8f,0f,0f),render(t),0f)
    }
    @Test fun indexPreservesOverlapsOrderAndSeeks() {
        val random = kotlin.random.Random(91)
        val clips = List(300) { i ->
            val length = if (i == 0) 3000L else random.nextLong(1,130)
            Clip(i.toLong(),Source("a",length),i*10L,fadeIn=i%5L,fadeOut=i%7L,gain=random.nextFloat())
        }
        for (order in listOf(clips,clips.shuffled(random))) {
            val mixer = Mixer(Project(listOf(Track("index",order))),reader)
            val out = FloatArray(78)
            repeat(1000) {
                val start = random.nextLong(0,3200)
                mixer.render(start,39,out)
                repeat(39) { j ->
                    val pos = start+j
                    var expected = 0f
                    for (c in order) if (pos >= c.start && pos < c.end) expected += .5f*c.level(pos-c.start)
                    assertEquals(expected, out[2*j], 0f)
                    assertEquals(expected, out[2*j+1], 0f)
                }
            }
        }
    }
    @Test fun longStart() {
        val pos=Int.MAX_VALUE.toLong()+50
        val t=Track("x",listOf(Clip(1,Source("a",4),pos)))
        assertEquals(.5f,render(t,start=pos)[0],0f)
    }
    @Test(expected = IllegalArgumentException::class) fun invalidRange() { Clip(1,Source("a",2),0,1,2) }
    @Test fun resample() {
        var n=0
        val r=Resampler(44100) { l,v -> assertEquals(l,v,0f); assertEquals(1f,l,0f); n++ }
        repeat(44100) { r.push(1f,1f) }; r.finish()
        assertEquals(48000,n)
    }
}
