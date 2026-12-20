package audio

import kotlin.math.ceil
import java.lang.management.ManagementFactory

/** Keep machine speed out of assertions. Inject the same deterministic signal on every run. */
object RenderBenchmark {
    private const val HOP = 512
    private const val FRAMES = 48000L * 600
    private val signal = FloatArray(HOP*2) { ((it*17)%1000 - 500)/2000f }
    private val reader = object: Reader {
        override fun read(source: Source, first: Long, n: Int, buffer: FloatArray) {
            signal.copyInto(buffer, endIndex = n*2)
        }
    }

    @JvmStatic fun main(args: Array<String>) {
        println("JVM ${System.getProperty("java.version")}  |  ${Runtime.getRuntime().availableProcessors()} CPUs")
        for (count in listOf(1, 1500)) {
            val width = FRAMES / count
            val tracks = List(4) { t ->
                Track("Lane $t", List(count) { n ->
                    Clip((t*count+n).toLong(), Source("s$t",width), n*width)
                }, volume=.25f)
            }
            val p = Project(tracks)
            val mixer = Mixer(p, reader)
            mixer.live = MixPlan(p)
            val buf = FloatArray(HOP*2)
            for (stride in listOf(1L, 7919L)) {
                var sum = 0.0
                val times = LongArray(20000)
                val gc = ManagementFactory.getGarbageCollectorMXBeans()
                fun collections() = gc.sumOf { it.collectionCount }
                val before = collections()
                for (i in -8000 until times.size) {
                    val pos = ((i+8000L)*stride%(FRAMES/HOP))*HOP
                    val start = System.nanoTime()
                    mixer.render(pos,HOP,buf)
                    val time = System.nanoTime()-start
                    sum += buf[(i+8000)%buf.size]
                    if (i>=0) times[i] = time
                }
                times.sort()
                fun at(q:Double) = times[ceil(times.size*q).toInt()-1]
                println("clips=$count stride=$stride ns/block p50=${at(.5)} p95=${at(.95)} p99=${at(.99)} max=${times.last()} GC=${collections()-before} sum=$sum")
            }
        }
    }
}
