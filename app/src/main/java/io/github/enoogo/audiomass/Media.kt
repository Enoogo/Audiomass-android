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
    MP3("mp3","audio/mpeg"), AIFF("aiff","audio/aiff"), OGG("ogg","audio/ogg"),
    OPUS("opus","audio/ogg"), PCM("pcm","application/octet-stream"), CAF("caf","audio/x-caf"),
    AU("au","audio/basic"), W64("w64","application/octet-stream"), AMSS("amss","application/x-audiomass-session");
    fun available()=this!=M4A || runCatching {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any {
            it.isEncoder && it.supportedTypes.contains(mime)
        }
    }.getOrDefault(false)
    val rates get()=when(this) {
        M4A,OPUS -> listOf(RATE)
        MP3 -> listOf(32000,44100,RATE)
        OGG -> listOf(8000,16000,22050,32000,44100,RATE)
        else -> listOf(8000,11025,12000,16000,22050,24000,32000,44100,RATE,88200,96000,192000)
    }
}
data class Spec(val format: Format=Format.WAV,val channels: Int=2,val bits: Int=16,val dither: Boolean=false,
                val quality: Int=192,val compression: Int=5,val selection: Boolean=false,
                val rate:Int=RATE,val vbr:Int=6,val bigEndian:Boolean=false,val integer32:Boolean=false) {
    // libsndfile major format and subtype codes from sndfile.h
    fun encoding():Int {
        val sub=when(bits){8->1;16->2;24->3;32->if(integer32)4 else 6;else->error(tr("位深不支持"))}
        return when(format) {
            Format.WAV -> 0x010000 or sub
            Format.AIFF -> 0x020000 or sub
            Format.AU -> 0x030000 or sub
            Format.PCM -> 0x040000 or sub or (if(bigEndian)0x20000000 else 0x10000000)
            Format.W64 -> 0x0B0000 or sub
            Format.FLAC -> 0x170000 or sub
            Format.CAF -> 0x180000 or sub
            Format.OGG -> 0x200060
            Format.OPUS -> 0x200064
            else -> error(format.name)
        }
    }
}

internal fun Sd2.spec()=Spec(Format.PCM,channels,bits,rate=rate,bigEndian=true,integer32=bits==32)

internal fun encode(file: File,spec: Spec,mixer: Mixer,span: Span,progress: (Long)->Unit) {
    val type=spec.format
    if(type==Format.MP3) return NativeAudio.mp3(file,spec,mixer,span,progress)
    if(type==Format.WAV && spec.rate==RATE && span.length*spec.channels*(spec.bits/8)<0xffffff00L) {
        file.outputStream().buffered().use { wav(it,mixer,span,spec.channels,spec.bits,spec.dither,progress) }
        return
    }
    if(type!=Format.M4A) {
        require(type!=Format.WAV || span.length.toDouble()*spec.rate/RATE*spec.channels*(spec.bits/8)<0xffffff00L) {
            bilingual("超过 WAV 容量，请选择 W64","WAV size exceeded. Choose W64.")
        }
        return NativeAudio.writeSound(file,spec,mixer,span,progress)
    }
    val fmt=MediaFormat.createAudioFormat(type.mime,RATE,spec.channels)
    fmt.setInteger(MediaFormat.KEY_BIT_RATE,spec.quality*1000)
    fmt.setInteger(MediaFormat.KEY_AAC_PROFILE,MediaCodecInfo.CodecProfileLevel.AACObjectLC)
    val encoder=MediaCodec.createEncoderByType(type.mime)
    var muxer: MediaMuxer?=null
    try {
        muxer=MediaMuxer(file.path,MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        encoder.configure(fmt,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoder.start()
        val info=MediaCodec.BufferInfo()
        val x=FloatArray(BLOCK*2)
        // AAC-LC consumes 1024-frame access units. Some encoders drop a partial
        // input at EOS, so pad the tail and tell the muxer its actual duration.
        val padded=(span.length+1023)/1024*1024
        var pos=0L
        var eof=false
        var trackId=-1
        var lastPts=-1L
        var packets=0
        var idle=0
        while (true) {
            progress(min(pos,span.length))
            check(idle++<1600) { tr("编码器超时") }
            if(!eof) {
                val idx=encoder.dequeueInputBuffer(5000)
                if(idx>=0) {
                    val b=encoder.getInputBuffer(idx)!!
                    b.clear()
                    val n=minOf(BLOCK.toLong(),padded-pos,b.capacity().toLong()/(2*spec.channels)).toInt()
                    eof=pos==padded
                    if(!eof) {
                        check(n>0)
                        val real=min(n.toLong(),(span.length-pos).coerceAtLeast(0)).toInt()
                        if(real>0)mixer.render(span.start+pos,real,x)
                        if(real<n)x.fill(0f,real*2,n*2)
                        encodePcm(x,n,spec.channels,16,false,b)
                    }
                    encoder.queueInputBuffer(idx,0,n*2*spec.channels,pos*1000000/RATE,
                        if(eof)MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                    pos+=n;idle=0
                }
            }
            val idx=encoder.dequeueOutputBuffer(info,5000)
            if(idx==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                trackId=muxer.addTrack(encoder.outputFormat)
                muxer.start()
            } else if(idx>=0) {
                idle=0
                try {
                    val conf=info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG!=0
                    if(info.size>0) {
                        val buf=encoder.getOutputBuffer(idx)!!
                        buf.limit(info.offset+info.size);buf.position(info.offset)
                        if(!conf) {
                            muxer.writeSampleData(trackId,buf,info)
                            lastPts=info.presentationTimeUs
                            packets++
                        }
                    }
                } finally { encoder.releaseOutputBuffer(idx,false) }
                if(info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM!=0) break
            }
        }
        require(packets>0) { tr("编码器未生成音频") }
        // Set the final AAC sample duration instead of deriving it from the previous packet.
        val endUs=span.length*1_000_000/RATE
        if(endUs>lastPts) {
            info.set(0,0,endUs,MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            muxer.writeSampleData(trackId,ByteBuffer.allocateDirect(1),info)
        }
        muxer.stop()
    } finally {
        encoder.release()
        muxer?.release()
    }
}

fun Session.export(uri: Uri,spec: Spec,inputUri:Uri?=null,recordedTake:Source?=null) = task(tr("准备导出")) {
    require(inputUri==null || inputUri!=uri)
    val converted=inputUri?.let {engine.decode(it)}
    val isolated=converted ?: recordedTake
    val p=if(isolated!=null) Project(listOf(Track("",listOf(Clip(1,isolated))))) else project.copy(view=ViewState(index,selected,cursor,range?.start ?: cursor,
        (timelineDp/seconds(visible)).toFloat(),laneHeight.toFloat()))
    require(p.duration>0) { tr("请先打开音频") }
    val span=if(spec.selection)requireNotNull(range) { tr("请先设置选区") } else Span(0,p.duration)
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
        } finally {
            temp.delete()
            if(converted!=null) {
                File(dir,converted.id+".pcm").delete()
                File(dir,converted.id+".peaks").delete()
            }
        }
    }
    sharedFile=uri
    shareMime=if(spec.format==Format.M4A)"audio/mp4" else spec.format.mime
    status=bilingual("已导出 ${spec.format.extension.uppercase()}，可在项目页分享","Exported ${spec.format.extension.uppercase()}. Share it from Projects.")
}

private data class CaptureDisplay(val frames:Long, val peak:Float, val wave:FloatArray, val device:String)

@SuppressLint("MissingPermission")
fun Session.record() {
    if(busy.isNotEmpty() || recording) return
    val armed=project.tracks.indexOfFirst { it.armed }
    val start=cursor
    val cue=if(!independent && backing && start<project.duration)
        project.backingMix(armed,monitorGain) else null
    val trim=if(cue==null)0 else compensationMs
    cueMessage=if(cue==null) "" else bilingual("正在播放伴奏","Playing backing tracks")
    recordPaused=false
    recordRoute=""
    val channels=if(recordStereo)2 else 1
    val mask=if(recordStereo)AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
    val gain=recordGain
    recording=true
    inputPeak=0f
    recordingWave=FloatArray(120)
    recorded=0
    task(tr("麦克风录音"),timeoutMs=null) {
        val latest=kotlinx.coroutines.channels.Channel<CaptureDisplay>(kotlinx.coroutines.channels.Channel.CONFLATED)
        // The capture thread must never wait for UI work.
        val display=kotlinx.coroutines.CoroutineScope(currentCoroutineContext()).launch {
            for (sample in latest) {
                recorded=sample.frames
                inputPeak=sample.peak
                recordingWave=sample.wave
                recordRoute=sample.device
            }
        }
        try {
            val result=withContext(Dispatchers.IO) {
                var mic: AudioRecord?=null
                try {
                    val selectedDevice=if(recordDevice==0)null else app.getSystemService(AudioManager::class.java)
                        .getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.id==recordDevice }
                        ?: error(bilingual("输入设备已断开","Input disconnected"))
                    val suggested=(selectedDevice?.sampleRates ?: intArrayOf()).filter { it in 8000..192000 }
                    val rates=(listOf(RATE,44100).filter { suggested.isEmpty() || it in suggested }+
                        suggested.sortedBy { abs(it-RATE) }+listOf(RATE,44100)).distinct()
                    for(rate in rates) {
                        val n=AudioRecord.getMinBufferSize(rate,mask,AudioFormat.ENCODING_PCM_16BIT)
                        if(n<=0) continue
                        val r=runCatching {
                            AudioRecord(MediaRecorder.AudioSource.MIC,rate,mask,
                                AudioFormat.ENCODING_PCM_16BIT,max(n*2,8192))
                        }.getOrNull() ?: continue
                        if(r.state==AudioRecord.STATE_INITIALIZED && (selectedDevice==null || r.setPreferredDevice(selectedDevice))) {
                            mic=r
                            break
                        }
                        r.release()
                    }
                    val input=mic ?: error(tr("麦克风不可用"))
                    val device=selectedDevice
                    StoreWriter(dir).use { out ->
                        val conversion=Resampler(input.sampleRate,out::append)
                        val block=ShortArray(1024)
                        input.startRecording()
                        check(input.recordingState==AudioRecord.RECORDSTATE_RECORDING) { tr("无法开始录音") }
                        val wave=FloatArray(120)
                        var label=""
                        var reads=0
                        var tick=0
                        var peak=0f
                        var lastRead=android.os.SystemClock.elapsedRealtime()
                        var monitor:Job?=null
                        var waiting=true
                        try {
                        while(recording) {
                            ensureActive()
                            if(cue!=null && recordPaused!=waiting) {
                                waiting=recordPaused
                                monitor?.cancelAndJoin()
                                val at=start+out.count
                                if(!waiting && at<cue.duration) monitor=launch {
                                    try {
                                        engine.play(cue,Span(at,cue.duration),false) {}
                                        withContext(Dispatchers.Main) { cueMessage=bilingual("伴奏结束，继续录音","Backing finished. Still recording.") }
                                    } catch(e:CancellationException) { throw e }
                                    catch(e:Exception) {
                                        withContext(Dispatchers.Main) {
                                            cueMessage=bilingual("伴奏已停止，录音仍在继续","Backing stopped. Still recording.")
                                        }
                                    }
                                }
                            }
                            val n=input.read(block,0,block.size,AudioRecord.READ_NON_BLOCKING)
                            check(n>=0) { tr("录音已中断") }
                            val now=android.os.SystemClock.elapsedRealtime()
                            if(n==0) {
                                check(now-lastRead<3000) { bilingual("录音设备响应超时","Audio input stalled") }
                                delay(4)
                                continue
                            }
                            lastRead=now
                            if(reads++%16==0) {
                                val route=input.routedDevice
                                check(device==null || route?.id==device.id) {
                                    bilingual("系统未使用指定的麦克风","The selected input is unavailable")
                                }
                                label="${route?.productName ?: ""} · ${input.sampleRate} Hz · $channels ch"
                            }
                            if(recordPaused)continue
                            for(i in 0..n-channels step channels) {
                                val l=block[i]*gain/32768f
                                val r=block[i+channels-1]*gain/32768f
                                conversion.push(l,r)
                                peak=maxOf(peak,abs(l),abs(r))
                            }
                            if(++tick%3==0) {
                                val count=out.count
                                wave.copyInto(wave,0,1,wave.size)
                                wave[wave.lastIndex]=peak
                                val snapshot=wave.copyOf()
                                val level=peak
                                peak=0f
                                latest.trySend(CaptureDisplay(count,level,snapshot,label))
                            }
                        }
                        } finally { monitor?.cancel() }
                        ensureActive()
                        input.stop();conversion.finish();out.commit()
                    }
                } finally { mic?.release() }
            }
            if(independent) {
                val label=bilingual("独立录音","Recording")
                writeDraft(label,Project(listOf(Track(label,listOf(Clip(id(),result))))))
                take=result
                commandSheet="导出"
                return@task
            }
            val item=result.recordedClip(id(),start,trim)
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
        } finally {
            latest.close()
            display.cancel()
            recording=false
        }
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
