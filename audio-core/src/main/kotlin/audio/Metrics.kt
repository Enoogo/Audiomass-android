package audio

/** Numbers only. No file names, paths or audio are retained. */
class Metrics(private val capacity: Int = 1024) {
    init { require(capacity in 1..16384) }

    data class Snapshot(
        val count: Long, val samples: Int, val p50: Long, val p95: Long, val p99: Long,
        val worst: Long, val underruns: Long, val complete: Long, val cancelled: Long,
        val failures: Long, val timeouts: Long, val lastTaskMs: Long
    )
    enum class Outcome { COMPLETE, CANCELLED, FAILURE, TIMEOUT }

    private val times = LongArray(capacity)
    private var blocks = 0L
    private var underruns = 0L
    private val tasks = LongArray(Outcome.entries.size)
    private var elapsed = 0L

    @Synchronized fun render(nanos: Long, starved: Int) {
        times[(blocks%capacity).toInt()] = nanos
        blocks++
        underruns += starved.coerceAtLeast(0)
    }
    @Synchronized fun finish(outcome: Outcome, elapsedMs: Long) {
        tasks[outcome.ordinal]++
        elapsed = elapsedMs
    }
    @Synchronized fun reset() {
        blocks = 0
        underruns = 0
        tasks.fill(0)
        elapsed = 0
    }
    fun snapshot(): Snapshot {
        val sample: LongArray
        val count: Long
        val stalls: Long
        val results: LongArray
        val last: Long
        synchronized(this) {
            count = blocks
            sample = times.copyOf(minOf(count,capacity.toLong()).toInt())
            stalls = underruns
            results = tasks.copyOf()
            last = elapsed
        }
        sample.sort()
        fun quantile(percent: Int) = if (sample.isEmpty()) 0L else sample[(percent*sample.size-1)/100]
        return Snapshot(count,sample.size,quantile(50),quantile(95),quantile(99),quantile(100),
            stalls,results[0],results[1],results[2],results[3],last)
    }
}
