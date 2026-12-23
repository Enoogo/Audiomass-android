package io.github.enoogo.audiomass

import audio.tr
import audio.bilingual

import android.content.Context
import android.media.*
import android.net.Uri
import audio.*
import java.io.File
import java.nio.*
import kotlinx.coroutines.*
import kotlin.math.*

interface AudioEngine {
    suspend fun decode(uri: Uri): Source
    suspend fun play(project: Project, range: Span, loop: Boolean, live:(()->MixPlan)?=null,position: (Long)->Unit)
}

class AndroidEngine(private val context: Context, private val directory: File,private val analyzer:SpectrumFeed,
                    private val metrics: Metrics=Metrics(),
                    private val meter:(FloatArray,FloatArray)->Unit) : AudioEngine {
    override suspend fun decode(uri: Uri): Source = withContext(Dispatchers.IO) {
        // Prefer full resolution PCM and lossless decoders. MP3/AAC and video go to Android.
        val job=coroutineContext.job
        context.contentResolver.openInputStream(uri)?.use { stream ->
            readVoc(stream,directory){job.ensureActive()}?.let { return@withContext it }
        }
        runCatching { context.contentResolver.openFileDescriptor(uri,"r") }.getOrNull()?.use { fd ->
            NativeAudio.readSound(fd.fd,directory,null){job.ensureActive()}?.let { return@withContext it }
        }
        val ex = MediaExtractor()
        var temporary: File? = null
        try {
            val aiff=runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val bytes=ByteArray(12)
                    java.io.DataInputStream(input).readFully(bytes)
                    String(bytes,0,4)=="FORM" && String(bytes,8,4) in listOf("AIFF","AIFC")
                }
            }.getOrNull()==true
            if(aiff) {
                val tmp=File.createTempFile("aiff",".tmp",context.cacheDir)
                temporary=tmp
                context.contentResolver.openInputStream(uri)!!.use { input ->
                    tmp.outputStream().use { output ->
                        val buf=ByteArray(65536)
                        while(true) {
                            ensureActive()
                            val n=input.read(buf)
                            if(n<0)break
                            check(tmp.usableSpace>16777216) { tr("存储空间不足") }
                            output.write(buf,0,n)
                        }
                    }
                }
                val job=coroutineContext.job
                return@withContext readAiff(tmp,directory) { job.ensureActive() }
            }
            try {
                ex.setDataSource(context,uri,null)
            } catch (e: Exception) {
                val tmp = File.createTempFile("import", ".tmp",context.cacheDir)
                temporary = tmp
                context.contentResolver.openInputStream(uri)!!.use { input ->
                    tmp.outputStream().use { out ->
                        val buf=ByteArray(65536)
                        while (true) {
                            ensureActive()
                            val n=input.read(buf)
                            if (n < 0) break
                            check(tmp.usableSpace > 16777216) { tr("存储空间不足") }
                            out.write(buf,0,n)
                        }
                    }
                }
                android.os.ParcelFileDescriptor.open(tmp,android.os.ParcelFileDescriptor.MODE_READ_ONLY).use {
                    NativeAudio.readSound(it.fd,directory,null){job.ensureActive()}?.let { src -> return@withContext src }
                }
                ex.setDataSource(tmp.path)
            }
            val index = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/")==true
            } ?: error(tr("文件中没有可读取的音轨"))
            ex.selectTrack(index)
            val format = ex.getTrackFormat(index)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            StoreWriter(directory).use { writer ->
                var resampler: Resampler? = null
                var rate = 0
                var decoded = 0L
                val aacDuration=if(mime==MediaFormat.MIMETYPE_AUDIO_AAC && format.containsKey(MediaFormat.KEY_TRACK_ID) &&
                    format.containsKey(MediaFormat.KEY_DURATION))
                    format.getLong(MediaFormat.KEY_DURATION) else 0L
                fun consume(data: ByteBuffer, fmt: MediaFormat) {
                    val sampleRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    val channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    require(channels in 1..2) { tr("仅支持单声道和立体声") }
                    if (rate != sampleRate) {
                        resampler?.finish()
                        resampler = Resampler(sampleRate, writer::append)
                        rate = sampleRate
                    }
                    val enc = if (fmt.containsKey(MediaFormat.KEY_PCM_ENCODING))
                        fmt.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                    val bytes = when(enc) {
                        AudioFormat.ENCODING_PCM_FLOAT -> 4
                        AudioFormat.ENCODING_PCM_16BIT -> 2
                        AudioFormat.ENCODING_PCM_8BIT -> 1
                        else -> error(tr("设备返回了不支持的 PCM 精度"))
                    }
                    data.order(ByteOrder.LITTLE_ENDIAN)
                    fun sample() = when(bytes) {
                        4 -> data.float
                        2 -> data.short / 32768f
                        else -> ((data.get().toInt() and 255)-128) / 128f
                    }
                    // Respect the container's end timestamp for a partial AAC access unit.
                    val end=if(aacDuration>0)(aacDuration/1_000_000.0*sampleRate).roundToLong() else Long.MAX_VALUE
                    while (data.remaining() >= channels*bytes && decoded<end) {
                        decoded++
                        val l = sample()
                        resampler!!.push(l,if (channels==1) l else sample())
                    }
                }
                if (mime == MediaFormat.MIMETYPE_AUDIO_RAW) {
                    val buffer = ByteBuffer.allocateDirect(1024*1024)
                    while (true) {
                        ensureActive()
                        buffer.clear()
                        val n = ex.readSampleData(buffer,0)
                        if (n < 0) break
                        buffer.position(0); buffer.limit(n)
                        consume(buffer,format)
                        if(!ex.advance()) break
                    }
                } else {
                    val codec = MediaCodec.createDecoderByType(mime)
                    try {
                        codec.configure(format,null,null,0)
                        codec.start()
                        val info = MediaCodec.BufferInfo()
                        var eof = false
                        var idle = 0
                        while (true) {
                            ensureActive()
                            check(idle++ < 1500) { tr("解码器超时") }
                            if (!eof) {
                                val i = codec.dequeueInputBuffer(5000)
                                if (i>=0) {
                                    val input = codec.getInputBuffer(i)!!
                                    input.clear()
                                    val count = ex.readSampleData(input,0)
                                    val pts=max(0,ex.sampleTime)
                                    eof=count<0 || !ex.advance()
                                    codec.queueInputBuffer(i,0,max(count,0),pts,
                                        if (eof) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                                    idle = 0
                                }
                            }
                            val i = codec.dequeueOutputBuffer(info,5000)
                            if (i>=0) {
                                try {
                                    if (info.size>0) {
                                        val data = codec.getOutputBuffer(i)!!
                                        data.limit(info.offset+info.size); data.position(info.offset)
                                        consume(data,codec.getOutputFormat(i))
                                    }
                                } finally { codec.releaseOutputBuffer(i,false) }
                                idle=0
                                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                            }
                        }
                    } finally { codec.release() }
                }
                resampler?.finish()
                writer.commit()
            }
        } finally { ex.release(); temporary?.delete() }
    }

    override suspend fun play(project: Project, range: Span, loop: Boolean,live:(()->MixPlan)?, position: (Long)->Unit) =
        withContext(Dispatchers.IO) {
            val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
            val manager = context.getSystemService(AudioManager::class.java)
            val job = coroutineContext.job
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attributes).setOnAudioFocusChangeListener { if (it < 0) job.cancel() }.build()
            check(manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { tr("无法获取音频焦点") }
            try {
                val size = max(AudioTrack.getMinBufferSize(RATE,AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT),8192)
                val track = AudioTrack.Builder().setAudioAttributes(attributes)
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(size).build()
                try {
                    Mixer(project,DiskReader(directory)).use { mixer ->
                        val block = FloatArray(1024)
                        val pcm = ShortArray(1024)
                        var cursor = range.start
                        var written = 0L
                        var last = -1L
                        var underruns=0
                        var stalledSince=0L
                        var peakLeft=0f
                        var peakRight=0f
                        track.play()
                        do {
                            ensureActive()
                            val n = min(512L,range.end-cursor).toInt()
                            mixer.live=live?.invoke()?.takeIf {it.project.tracks.size==project.tracks.size}
                            val start=System.nanoTime()
                            mixer.render(cursor,n,block)
                            val elapsed=System.nanoTime()-start
                            val now=track.underrunCount
                            metrics.render(elapsed,now-underruns)
                            underruns=now
                            analyzer.offer(block,n)
                            for (i in 0 until n) {
                                val left=block[2*i]
                                val right=block[2*i+1]
                                peakLeft=max(peakLeft,abs(left))
                                peakRight=max(peakRight,abs(right))
                                pcm[2*i]=(left.coerceIn(-1f,1f)*32767).roundToInt().toShort()
                                pcm[2*i+1]=(right.coerceIn(-1f,1f)*32767).roundToInt().toShort()
                            }
                            var k=0
                            while (k<n*2) {
                                ensureActive()
                                val sent=track.write(pcm,k,n*2-k,AudioTrack.WRITE_NON_BLOCKING)
                                check(sent>=0) { tr("播放设备已断开") }
                                if (sent==0) {
                                    val time=android.os.SystemClock.elapsedRealtime()
                                    if (stalledSince==0L) stalledSince=time
                                    check(time-stalledSince<2000) { bilingual("播放设备写入超时","Audio output stalled") }
                                    delay(3)
                                } else {
                                    stalledSince=0
                                    k+=sent
                                }
                            }
                            written+=n
                            cursor+=n
                            val head=track.playbackHeadPosition.toLong() and 0xffffffffL
                            if (head-last>=1200) {
                                last=head
                                meter(floatArrayOf(peakLeft,peakRight),mixer.takePeaks())
                                peakLeft=0f
                                peakRight=0f
                                position(range.start+head%range.length)
                            }
                            if (cursor==range.end && loop) cursor=range.start
                        } while (cursor<range.end)
                        check(withTimeoutOrNull(2000) {
                            while ((track.playbackHeadPosition.toLong() and 0xffffffffL)<written) delay(10)
                            true
                        }==true) { bilingual("等待播放结束超时","Audio drain timed out") }
                        position(range.start)
                    }
                } finally {
                    runCatching { track.pause(); track.flush() }
                    track.release()
                }
            } finally { manager.abandonAudioFocusRequest(request) }
        }
}
