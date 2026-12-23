package audio

import java.io.*

/** Creative Voice PCM streams may include many type-2 continuation headers.
 * Only send sample payloads to the resampler. Return null for unrelated files
 * and unsupported encodings so platform/codec fallback is still possible. */
fun readVoc(input:InputStream, directory:File, cancel:()->Unit):Source? {
    val src=DataInputStream(input.buffered(32768))
    val magic="Creative Voice File\u001a".toByteArray(Charsets.US_ASCII)
    for (byte in magic) if(src.read()!=byte.toInt())return null
    fun bad()=bilingual("VOC 音频块不完整或参数无效","Invalid or truncated VOC block")
    fun u8()=src.readUnsignedByte()
    fun u16()=u8() or (u8() shl 8)
    fun skip(size:Int) {
        var rest=size
        while(rest>0) {
            cancel()
            val n=src.skipBytes(minOf(rest,65536))
            if(n==0) { u8();rest-- } else rest-=n
        }
    }
    val first=u16()
    require(first>=26) {bad()}
    skip(first-22)
    var rate=0
    var channels=0
    var bits=0
    val scratch=ByteArray(BLOCK*4)
    StoreWriter(directory).use { writer ->
        var converter:Resampler?=null
        fun configure(hz:Int,ch:Int,width:Int) {
            require(hz in 8000..384000 && ch in 1..2 && width in setOf(8,16)) {bad()}
            if(rate!=hz) {
                converter?.finish()
                converter=Resampler(hz,writer::append)
                rate=hz
            }
            channels=ch
            bits=width
        }
        while(true) {
            cancel()
            val type=src.read()
            if(type<=0)break
            var bytes=u16() or (u8() shl 16)
            when(type) {
                1 -> {
                    require(bytes>=2){bad()}
                    val divisor=256-u8()
                    if(u8()!=0)return null
                    configure(1000000/divisor,1,8)
                    bytes-=2
                }
                2 -> require(converter!=null){bad()}
                3 -> {
                    require(bytes==3){bad()}
                    val length=u16()+1
                    val frequency=1000000/(256-u8())
                    val n=(length.toLong()*RATE+frequency/2)/frequency
                    converter?.finish()
                    converter=if(rate>0)Resampler(rate,writer::append) else null
                    for(i in 0 until n) {
                        if(i%BLOCK==0L)cancel()
                        writer.append(0f,0f)
                    }
                    continue
                }
                4,5 -> {skip(bytes);continue}
                9 -> {
                    require(bytes>=12){bad()}
                    val hz=u16() or (u16() shl 16)
                    val width=u8()
                    val ch=u8()
                    val code=u16()
                    if(!((width==16 && code==4)||(width==8 && code==0)))return null
                    skip(4)
                    configure(hz,ch,width)
                    bytes-=12
                }
                else -> return null
            }
            val resampler=checkNotNull(converter)
            val step=bits/8
            val stride=channels*step
            require(bytes%stride==0){bad()}
            while(bytes>0) {
                cancel()
                val size=minOf(bytes,BLOCK*stride)
                src.readFully(scratch,0,size)
                fun sample(j:Int):Float = if(step==1) ((scratch[j].toInt() and 255)-128)/128f
                    else ((scratch[j].toInt() and 255) or (scratch[j+1].toInt() shl 8))/32768f
                for(j in 0 until size step stride) {
                    val left=sample(j)
                    resampler.push(left,if(channels==1)left else sample(j+step))
                }
                bytes-=size
            }
        }
        converter?.finish()
        require(writer.count>0){bad()}
        return writer.commit()
    }
}
