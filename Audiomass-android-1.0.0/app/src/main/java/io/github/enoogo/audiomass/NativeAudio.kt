package io.github.enoogo.audiomass

import audio.tr
import audio.bilingual

import audio.*
import java.io.File
import kotlin.math.min

internal object NativeAudio {
    init { System.loadLibrary("audiomass") }
    private external fun openEncoder(channels: Int, kbps: Int, rate: Int): Long
    private external fun encode(handle: Long, pcm: FloatArray, frames: Int, result: ByteArray): Int
    private external fun closeEncoder(handle: Long)
    private external fun finalHeader(handle: Long,data:ByteArray):Int
    private external fun openDenoiser(): Long
    private external fun denoise(handle: Long, pcm: FloatArray)
    private external fun closeDenoiser(handle: Long)

    private external fun openSound(fd:Int,write:Boolean,params:IntArray,quality:Double):Long
    private external fun transfer(ptr:Long,pcm:FloatArray,count:Int,write:Boolean):Int
    private external fun closeSound(ptr:Long):Int

    fun readSound(fd:Int,dir:File,raw:Spec?,cancel:()->Unit):Source? {
        val params=raw?.let { intArrayOf(it.rate,it.channels,it.encoding()) } ?: IntArray(3)
        val ptr=openSound(fd,false,params,0.0)
        if(ptr==0L)return null
        try {
            StoreWriter(dir).use { dest ->
                val samples=FloatArray(2*BLOCK)
                val convert=Resampler(params[0],dest::append)
                while(true) {
                    cancel()
                    val n=transfer(ptr,samples,BLOCK,false)
                    check(n>=0){bilingual("音频数据损坏","Invalid audio data")}
                    if(n==0)break
                    repeat(n) { i ->
                        convert.push(samples[i*params[1]],samples[(i+1)*params[1]-1])
                    }
                }
                convert.finish()
                return dest.commit()
            }
        } finally { closeSound(ptr) }
    }

    fun writeSound(file:File,spec:Spec,mixer:Mixer,span:Span,progress:(Long)->Unit) {
        android.os.ParcelFileDescriptor.open(file,android.os.ParcelFileDescriptor.MODE_READ_WRITE or
            android.os.ParcelFileDescriptor.MODE_CREATE or android.os.ParcelFileDescriptor.MODE_TRUNCATE).use { fd ->
            val params=intArrayOf(spec.rate,spec.channels,spec.encoding())
            val quality=if(spec.format==Format.FLAC)spec.compression/8.0 else spec.vbr/10.0
            val ptr=openSound(fd.fd,true,params,quality)
            check(ptr!=0L){bilingual("编码参数不可用","Unsupported encoder settings")}
            try {
                renderAt(mixer,span,spec.rate,progress) { pcm,n ->
                    if(spec.dither && spec.bits==16 && spec.format==Format.WAV) {
                        repeat(2*n){pcm[it]+=(kotlin.random.Random.nextFloat()-kotlin.random.Random.nextFloat())/32768}
                    }
                    check(transfer(ptr,pcm,n,true)==n){tr("无法写入所选位置")}
                }
            } finally { check(closeSound(ptr)==0){tr("无法写入所选位置")} }
        }
    }

    fun mp3(file: File, spec: Spec, mixer: Mixer, span: Span, progress: (Long)->Unit) {
        val handle=openEncoder(spec.channels,spec.quality,spec.rate)
        check(handle!=0L) { tr("MP3 编码器初始化失败") }
        try {
            val pcm=FloatArray(BLOCK*2)
            val bytes=ByteArray(12288)
            file.outputStream().buffered().use { stream ->
                var frame=span.start
                while(true) {
                    progress(frame-span.start)
                    val count=min(BLOCK.toLong(),span.end-frame).toInt()
                    if(count>0) mixer.render(frame,count,pcm)
                    val n=encode(handle,pcm,count,bytes)
                    check(n>=0) { tr("MP3 编码出错") }
                    stream.write(bytes,0,n)
                    if(count==0) break
                    frame+=count
                }
            }
            val n=finalHeader(handle,bytes)
            check(n>0 && file.length()>=n) { tr("无法写入 MP3 延迟与填充信息") }
            java.io.RandomAccessFile(file,"rw").use { it.write(bytes,0,n) }
        } finally { closeEncoder(handle) }
    }

    fun voice(dir: File, c: Clip, cancel: ()->Unit): Source {
        val handles=LongArray(2) { openDenoiser() }
        try {
            check(handles.none { it==0L })
            DiskReader(dir).use { reader ->
                StoreWriter(dir).use { writer ->
                    val pcm=FloatArray(960)
                    val x=Array(2) { FloatArray(480) }
                    var pos=0L
                    // RNNoise has one frame of analysis latency. Flush with a padded frame.
                    while(pos<c.length+480) {
                        cancel()
                        val n=(c.length-pos).coerceIn(0,480).toInt()
                        pcm.fill(0f)
                        if(n>0) reader.read(c.source,c.offset+pos,n,pcm)
                        for(k in 0..1) {
                            for(i in 0..479) x[k][i]=pcm[i*2+k]*32768f
                            denoise(handles[k],x[k])
                        }
                        if(pos>=480) repeat(min(480L,c.length-writer.count).toInt()) { i ->
                            writer.append(x[0][i]/32768f,x[1][i]/32768f)
                        }
                        pos+=480
                    }
                    return writer.commit()
                }
            }
        } finally { handles.forEach { closeDenoiser(it) } }
    }
}
