package io.github.enoogo.audiomass

import audio.tr
import audio.bilingual

import android.annotation.SuppressLint
import android.media.*
import android.net.Uri
import audio.*
import java.io.*
import java.nio.*
import kotlinx.coroutines.*
import kotlin.math.*

enum class Format(val extension: String,val mime: String) {
    WAV("wav","audio/wav"), FLAC("flac","audio/flac"), M4A("m4a","audio/mp4a-latm"),
    MP3("mp3","audio/mpeg"), AMSS("amss","application/x-audiomass-session");
    fun available()=this==WAV || this==AMSS || this==MP3 || runCatching {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any {
            it.isEncoder && it.supportedTypes.contains(mime)
        }
    }.getOrDefault(false)
}
data class Spec(val format: Format=Format.WAV,val channels: Int=2,val bits: Int=16,val dither: Boolean=false,
                val quality: Int=192,val compression: Int=5,val selection: Boolean=false)

private fun encode(file: File,spec: Spec,mixer: Mixer,span: Span,progress: (Long)->Unit) {
    val type=spec.format
    if(type==Format.MP3) return NativeAudio.mp3(file,spec,mixer,span,progress)
    if(type==Format.WAV) {
        file.outputStream().buffered().use { wav(it,mixer,span,spec.channels,spec.bits,spec.dither,progress) }
        return
    }
    val fmt=MediaFormat.createAudioFormat(type.mime,RATE,spec.channels)
    if (type==Format.FLAC) fmt.setInteger(MediaFormat.KEY_FLAC_COMPRESSION_LEVEL,spec.compression)
    else fmt.setInteger(MediaFormat.KEY_BIT_RATE,spec.quality*1000)
    if(type==Format.M4A) fmt.setInteger(MediaFormat.KEY_AAC_PROFILE,MediaCodecInfo.CodecProfileLevel.AACObjectLC)
    val encoder=MediaCodec.createEncoderByType(type.mime)
    var muxer: MediaMuxer?=null
    var output: BufferedOutputStream?=null
    try {
        if(type==Format.M4A) muxer=MediaMuxer(file.path,MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        else output=file.outputStream().buffered()
        encoder.configure(fmt,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoder.start()
        val info=MediaCodec.BufferInfo()
        val x=FloatArray(BLOCK*2)
        var pos=0L
        var eof=false
        var trackId=-1
        var header=false
        var packets=0
        var idle=0
        while (true) {
            progress(pos)
            check(idle++<1600) { tr("编码器超时") }
            if(!eof) {
                val idx=encoder.dequeueInputBuffer(5000)
                if(idx>=0) {
                    val b=encoder.getInputBuffer(idx)!!
                    b.clear()
                    val n=minOf(BLOCK.toLong(),span.length-pos,b.capacity().toLong()/(2*spec.channels)).toInt()
                    eof=pos==span.length
                    if(!eof) {
                        check(n>0)
                        mixer.render(span.start+pos,n,x)
                        encodePcm(x,n,spec.channels,16,false,b)
                    }
                    encoder.queueInputBuffer(idx,0,n*2*spec.channels,pos*1000000/RATE,
                        if(eof)MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                    pos+=n;idle=0
                }
            }
            val idx=encoder.dequeueOutputBuffer(info,5000)
            if(idx==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if(muxer!=null) {
                    trackId=muxer.addTrack(encoder.outputFormat)
                    muxer.start()
                } else if(type==Format.FLAC && !header) {
                    encoder.outputFormat.getByteBuffer("csd-0")?.let { b ->
                        val bytes=ByteArray(b.remaining());b.get(bytes)
                        if(bytes.size>=42 && String(bytes,0,4)=="fLaC") { output!!.write(bytes);header=true }
                    }
                }
            } else if(idx>=0) {
                idle=0
                try {
                    val conf=info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG!=0
                    if(info.size>0) {
                        val buf=encoder.getOutputBuffer(idx)!!
                        buf.limit(info.offset+info.size);buf.position(info.offset)
                        if(muxer!=null) {
                            if(!conf) muxer.writeSampleData(trackId,buf,info)
                        } else if(!conf || (type==Format.FLAC && !header)) {
                            val bytes=ByteArray(info.size);buf.get(bytes)
                            if(type==Format.FLAC && !header) {
                                require(bytes.size>=4 && String(bytes,0,4)=="fLaC") { tr("设备未提供 FLAC 流头") }
                                header=true
                            }
                            output!!.write(bytes)
                        }
                        if(!conf) packets++
                    }
                } finally { encoder.releaseOutputBuffer(idx,false) }
                if(info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM!=0) break
            }
        }
        require(packets>0) { tr("编码器未生成音频") }
        muxer?.stop()
    } finally {
        encoder.release()
        muxer?.release()
        output?.close()
    }
}

fun Session.export(uri: Uri,spec: Spec) = task(tr("准备导出")) {
    val p=project.copy(view=ViewState(index,selected,cursor,range?.start ?: cursor,
        (timelineDp/seconds(visible)).toFloat(),laneHeight.toFloat()))
    val span=if(spec.selection)range!! else Span(0,p.duration)
    withContext(Dispatchers.IO) {
        val job=coroutineContext.job
        var last=-1
        fun progress(n: Long) {
            job.ensureActive()
            val percent=(100.0*n/span.length).toInt()
            if(last!=percent) {
                last=percent
                launch(Dispatchers.Main) { busy=bilingual("正在导出  $percent%","Exporting  $percent%") }
            }
        }
        val temp=File.createTempFile("render-",".tmp",app.cacheDir)
        try {
            if(spec.format==Format.AMSS) writeSession(p,dir,temp) { job.ensureActive() }
            else Mixer(p,DiskReader(dir)).use { encode(temp,spec,it,span,::progress) }
            ensureActive()
            require(temp.length()>0)
            app.contentResolver.openOutputStream(uri,"wt")?.use { target ->
                temp.inputStream().use { input ->
                    val bytes=ByteArray(65536)
                    while(true) {
                        ensureActive()
                        val n=input.read(bytes)
                        if(n<0) break
                        target.write(bytes,0,n)
                    }
                }
            } ?: error(tr("无法写入所选位置"))
        } finally { temp.delete() }
    }
    sharedFile=uri
    shareMime=if(spec.format==Format.M4A)"audio/mp4" else spec.format.mime
    status=bilingual("已导出 ${spec.format.extension.uppercase()}，可在项目页分享","Exported ${spec.format.extension.uppercase()}. Share it from Projects.")
}

@SuppressLint("MissingPermission")
fun Session.record() {
    if(busy.isNotEmpty() || recording) return
    val armed=project.tracks.indexOfFirst { it.armed }
    val start=cursor
    recording=true
    inputPeak=0f
    recordingWave=FloatArray(120)
    recorded=0
    task(tr("麦克风录音")) {
        try {
            val result=withContext(Dispatchers.IO) {
                var mic: AudioRecord?=null
                try {
                    for(rate in listOf(RATE,44100)) {
                        val n=AudioRecord.getMinBufferSize(rate,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT)
                        if(n<=0) continue
                        val r=runCatching {
                            AudioRecord(MediaRecorder.AudioSource.MIC,rate,AudioFormat.CHANNEL_IN_MONO,
                                AudioFormat.ENCODING_PCM_16BIT,max(n*2,8192))
                        }.getOrNull() ?: continue
                        if(r.state==AudioRecord.STATE_INITIALIZED) { mic=r;break }
                        r.release()
                    }
                    val input=mic ?: error(tr("麦克风不可用"))
                    StoreWriter(dir).use { out ->
                        val conversion=Resampler(input.sampleRate,out::append)
                        val block=ShortArray(1024)
                        input.startRecording()
                        check(input.recordingState==AudioRecord.RECORDSTATE_RECORDING) { tr("无法开始录音") }
                        val wave=FloatArray(120)
                        var tick=0
                        var peak=0f
                        while(recording) {
                            ensureActive()
                            val n=input.read(block,0,block.size)
                            check(n>0) { tr("录音已中断") }
                            for(i in 0 until n) { val v=block[i]/32768f; conversion.push(v,v);peak=max(peak,abs(v)) }
                            if(++tick%3==0) {
                                val count=out.count
                                wave.copyInto(wave,0,1,wave.size)
                                wave[wave.lastIndex]=peak
                                val snapshot=wave.copyOf()
                                val level=peak
                                peak=0f
                                launch(Dispatchers.Main) { recorded=count;inputPeak=level;recordingWave=snapshot }
                            }
                        }
                        ensureActive()
                        input.stop();conversion.finish();out.commit()
                    }
                } finally { mic?.release() }
            }
            val item=Clip(id(),result,start)
            if(armed<0) {
                commit(project.copy(tracks=project.tracks+Track(bilingual("录音 ${project.tracks.size+1}","Recording ${project.tracks.size+1}"),listOf(item))))
                select(project.tracks.lastIndex)
            } else {
                val t=project.tracks[armed]
                commit(project.replace(armed,t.copy(clips=t.clips+item)))
                select(armed,item.id)
            }
            range=null
            status=bilingual("已录制 ${time(result.length)}","Recorded ${time(result.length)}")
        } finally { recording=false }
    }
}

fun Session.demo() = task(tr("生成示例")) {
    val parts=withContext(Dispatchers.IO) {
        List(2) { part ->
            StoreWriter(dir).use { store ->
                val melody=if(part==0) listOf(261.63,329.63,392.0,493.88,440.0,392.0,329.63,293.66)
                    else listOf(130.81,130.81,164.81,164.81,110.0,110.0,98.0,98.0)
                repeat(RATE*8) { i ->
                    val beat=i/(RATE/2)
                    val f=melody[beat%8]
                    val t=seconds((i%(RATE/2)).toLong())
                    val phase=2*PI*f*t
                    val v=(.29*(sin(phase)+.22*sin(phase*2))*min(t*160,1.0)*exp(-6*t)*min(1.0,(.5-t)*80)).toFloat()
                    store.append(v,v)
                }
                store.commit()
            }
        }
    }
    val added=parts.mapIndexed { i,source -> Track(if(i==0)tr("示例 · 旋律") else tr("示例 · 低音"),listOf(Clip(id(),source))) }
    commit(project.copy(tracks=project.tracks+added));select(project.tracks.size-2)
    cursor=0;range=null
    status=tr("已加入两条示例音轨")
}
