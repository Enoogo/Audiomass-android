package audio

import java.io.*
import java.nio.*
import kotlin.math.*

const val RATE = 48000
const val BLOCK = 2048
fun seconds(frames: Long) = frames.toDouble() / RATE
fun frames(seconds: Double) = (seconds * RATE).roundToLong()
data class Span(val start: Long, val end: Long) {
    init { require(start >= 0 && end > start) }
    val length get() = end-start
}

data class Source(val id: String, val length: Long) {
    init { require(length in 1..Long.MAX_VALUE/8) }
}
data class Clip(
    val id: Long, val source: Source, val start: Long = 0,
    val offset: Long = 0, val length: Long = source.length,
    val fadeIn: Long = 0, val fadeOut: Long = 0, val gain: Float = 1f,
    val name:String="",val crossTo:Long=0L
) {
    init {
        require(start >= 0 && length > 0 && start <= Long.MAX_VALUE-length)
        require(offset >= 0 && offset <= source.length-length && gain.isFinite())
    }
    val end get() = start + length
    fun slice(from: Long, until: Long, newId: Long = id): Clip {
        require(from >= start && until <= end && from < until)
        return copy(id = newId, start = from, offset = offset + (from-start), length = until-from,
            fadeIn = (fadeIn-(from-start)).coerceIn(0,until-from),
            fadeOut = (fadeOut-(end-until)).coerceIn(0,until-from))
    }
    fun level(i: Long): Float {
        val a = if (fadeIn > 0) (i.toDouble()/fadeIn).coerceIn(0.0,1.0) else 1.0
        val b = if (fadeOut > 0) ((length-1-i).toDouble()/fadeOut).coerceIn(0.0,1.0) else 1.0
        return (gain*a*b).toFloat()
    }
}
data class Track(val name: String, val clips: List<Clip>, val volume: Float = 1f, val pan: Float = 0f,
                 val mute: Boolean = false, val solo: Boolean = false, val armed: Boolean = false,val height:Float=1f) {
    init { require(height in .1f..10f) }
    init { require(pan in -1f..1f && volume.isFinite() && volume >= 0) }
}
data class Marker(val frame: Long, val name: String,val color:String="#EE9B48",val loop:Boolean=false)
data class ViewState(val track:Int=-1,val selected:Long=-1,val playhead:Long=0,val marker:Long=0,
                     val pixelsPerSecond:Float=86f,val rowHeight:Float=100f)
data class Project(val tracks: List<Track> = emptyList(), val master: Float = 1f,
                   val markers: List<Marker> = emptyList(),val bpm:Float=120f,val beats:Int=4,val beatUnit:Int=4,
                   val view:ViewState=ViewState()) {
    init { require(bpm in 1f..999f && beats in 1..64 && beatUnit in 1..64) }
    init { require(master.isFinite() && master >= 0 && tracks.count { it.armed } <= 1) }
    val duration = tracks.maxOfOrNull { t -> t.clips.maxOfOrNull { it.end } ?: 0L } ?: 0L
    fun replace(index: Int, track: Track) = copy(tracks = tracks.toMutableList().apply { set(index,track) })
}
interface Reader : Closeable {
    fun read(source: Source, first: Long, n: Int, buffer: FloatArray)
    override fun close() {}
}
class DiskReader(private val directory: File) : Reader {
    // One read-ahead window per active source. Bound both descriptors and memory.
    private class Window(val file: RandomAccessFile) {
        val pcm = ByteBuffer.allocate(BLOCK*4*8).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        var start = -1L
        var end = -1L
    }
    private val files = object:LinkedHashMap<String,Window>(32,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<String,Window>):Boolean {
            if(size<=32)return false
            eldest.value.file.close()
            return true
        }
    }
    private val data = ByteBuffer.allocate(BLOCK*4*8).order(ByteOrder.LITTLE_ENDIAN)
    private val floats = data.asFloatBuffer()
    internal var diskReads=0
        private set
    override fun read(source: Source, first: Long, n: Int, buffer: FloatArray) {
        require(n in 0..BLOCK && first >= 0 && first <= source.length-n)
        if(n==0 || source.id=="silence") { buffer.fill(0f,0,n*2);return }
        val f = files.getOrPut(source.id) {
            require(source.id.matches(Regex("[a-zA-Z0-9-]+")))
            Window(RandomAccessFile(File(directory,source.id+".pcm"),"r"))
        }
        if(first<f.start || first+n>f.end) {
            val count=min(source.length-first,BLOCK*4L).toInt()
            if(f.end!=first)f.file.seek(first*8)
            f.file.readFully(data.array(),0,count*8)
            diskReads++
            floats.clear();floats.limit(count*2)
            f.pcm.clear();f.pcm.put(floats)
            f.start=first;f.end=first+count
        }
        f.pcm.position(((first-f.start)*2).toInt())
        f.pcm.get(buffer,0,n*2)
    }
    override fun close() { files.values.forEach { it.file.close() }; files.clear() }
}

class MixPlan(val project: Project) {
    private val solo = project.tracks.any { it.solo }
    class Lane(val track:Track,val index:Int) {
        val left=track.volume*(1-max(track.pan,0f))
        val right=track.volume*(1+min(track.pan,0f))
    }
    val audible=project.tracks.mapIndexedNotNull { i,t ->
        if(t.mute || (solo && !t.solo))null else Lane(t,i)
    }
    fun sameTimeline(other:Project):Boolean = project.tracks.size==other.tracks.size &&
        project.tracks.indices.all { project.tracks[it].clips===other.tracks[it].clips }
}

/** Skip only clips proven to be outside the requested half-open interval.
 * A long clip can overlap many short clips, so searching individual end times
 * would miss it. Unsorted lanes retain their original summation order. */
private class ClipIndex(private val clips: List<Clip>) {
    val sorted = (1 until clips.size).all { clips[it-1].start <= clips[it].start }
    private val ends = if (sorted && clips.size > 1) {
        var last = 0L
        LongArray(clips.size) { i -> max(last, clips[i].end).also { last=it } }
    } else LongArray(0)

    fun first(start: Long): Int {
        var lo = 0
        var hi = ends.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (ends[mid] <= start) lo = mid + 1 else hi = mid
        }
        return lo
    }
}

class Mixer(val project: Project, private val reader: Reader) : Closeable {
    private val work = FloatArray(BLOCK*2)
    private val laneBuffer=FloatArray(BLOCK*2)
    private val fixed=MixPlan(project)
    private val indexes = project.tracks.map { ClipIndex(it.clips) }
    private val peaks=FloatArray(project.tracks.size)
    fun takePeaks()=peaks.copyOf().also {peaks.fill(0f)}
    var live:MixPlan?=null
    fun render(start: Long, n: Int, out: FloatArray) {
        require(n in 0..BLOCK && start >= 0 && start <= Long.MAX_VALUE-n)
        out.fill(0f,0,n*2)
        val plan=live ?: fixed
        for (lane in plan.audible) {
            val left=lane.left
            val right=lane.right
            val target=if(live!=null)laneBuffer else out
            if(target===laneBuffer)target.fill(0f,0,n*2)
            val clips = lane.track.clips
            val index = indexes[lane.index].takeIf { clips === project.tracks[lane.index].clips }
            for (i in (index?.first(start) ?: 0) until clips.size) {
                val clip = clips[i]
                if (clip.start >= start+n && index?.sorted == true) break
                val a = max(start,clip.start)
                val b = min(start+n,clip.end)
                if (a >= b) continue
                val count = (b-a).toInt()
                reader.read(clip.source,clip.offset+(a-clip.start),count,work)
                var k = ((a-start)*2).toInt()
                if (clip.fadeIn == 0L && clip.fadeOut == 0L) {
                    for (j in 0 until count) {
                        target[k++] += work[j*2]*clip.gain*left
                        target[k++] += work[j*2+1]*clip.gain*right
                    }
                } else for (j in 0 until count) {
                    val gain = clip.level(a-clip.start+j)
                    target[k++] += work[j*2]*gain*left
                    target[k++] += work[j*2+1]*gain*right
                }
            }
            if(target===laneBuffer) {
                var peak=peaks[lane.index]
                for(j in 0 until n*2) {
                    out[j]+=target[j]
                    peak=max(peak,abs(target[j]))
                }
                peaks[lane.index]=peak
            }
        }
        for (j in 0 until n*2) {
            out[j] *= plan.project.master
            require(out[j].isFinite()) { tr("无效的音频样本") }
        }
    }
    override fun close() = reader.close()
}

// Rational streaming resampler. Phase is expressed as an exact numerator over RATE.
class Resampler(private val rate: Int, private val emit: (Float,Float)->Unit) {
    init { require(rate in 8000..384000) }
    private var consumed = 0L
    private var next = 0L
    private var l = 0f
    private var r = 0f
    private val alpha = if (rate > RATE) (1-exp(-2*Math.PI*20000/rate)).toFloat() else 1f
    fun push(left: Float, right: Float) {
        require(left.isFinite() && right.isFinite())
        val x = if (consumed == 0L || alpha == 1f) left else l + alpha*(left-l)
        val y = if (consumed == 0L || alpha == 1f) right else r + alpha*(right-r)
        while (next <= consumed*RATE) {
            val f = 1f-(consumed*RATE-next).toFloat()/RATE
            if (f == 1f) emit(x,y) else emit(l+(x-l)*f, r+(y-r)*f)
            next += rate
        }
        l = x; r = y; consumed++
    }
    fun finish() {
        while (next < consumed*RATE) { emit(l,r); next += rate }
    }
}

class StoreWriter(private val directory: File, val id: String = java.util.UUID.randomUUID().toString()) : Closeable {
    private val file = File(directory,"$id.pcm")
    private val stream = file.outputStream().buffered(65536)
    private val peaks = File(directory,"$id.peaks")
    private val levels = DataOutputStream(peaks.outputStream().buffered())
    private var peakL=0f
    private var peakR=0f
    private val block = ByteBuffer.allocate(BLOCK*8).order(ByteOrder.LITTLE_ENDIAN)
    private var saved = false
    var count = 0L
        private set
    fun append(l: Float,r: Float) {
        require(l.isFinite() && r.isFinite())
        if (count % (BLOCK*256) == 0L) check(directory.usableSpace > 16*1024*1024) { tr("存储空间不足") }
        block.putFloat(l).putFloat(r)
        peakL=max(peakL,abs(l));peakR=max(peakR,abs(r))
        count++
        if(count%256==0L) saveLevel()
        if (!block.hasRemaining()) flush()
    }
    private fun flush() {
        stream.write(block.array(),0,block.position())
        block.clear()
    }
    private var peaksWritten=0L
    private fun saveLevel() {
        // A NaN header distinguishes L/R absolute peaks from legacy min/max.
        if(peaksWritten++==0L) levels.writeFloat(Float.NaN)
        levels.writeFloat(peakL);levels.writeFloat(peakR)
        peakL=0f;peakR=0f
    }
    fun commit(): Source {
        check(count > 0) { tr("没有可用音频") }
        if(count%256!=0L) saveLevel()
        levels.close()
        flush(); stream.close(); saved = true
        return Source(id,count)
    }
    override fun close() { try { levels.close(); stream.close() } finally { if (!saved) { file.delete(); peaks.delete() } } }
}
