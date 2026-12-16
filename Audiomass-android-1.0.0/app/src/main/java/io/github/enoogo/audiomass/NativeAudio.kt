package io.github.enoogo.audiomass

import audio.tr
import audio.bilingual

import audio.*
import java.io.File
import kotlin.math.min

internal object NativeAudio {
    init { System.loadLibrary("audiomass") }
    private external fun openEncoder(channels: Int, kbps: Int): Long
    private external fun encode(handle: Long, pcm: FloatArray, frames: Int, result: ByteArray): Int
    private external fun closeEncoder(handle: Long)
    private external fun finalHeader(handle: Long,data:ByteArray):Int
    private external fun openDenoiser(): Long
    private external fun denoise(handle: Long, pcm: FloatArray)
    private external fun closeDenoiser(handle: Long)

    fun mp3(file: File, spec: Spec, mixer: Mixer, span: Span, progress: (Long)->Unit) {
        val handle=openEncoder(spec.channels,spec.quality)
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
