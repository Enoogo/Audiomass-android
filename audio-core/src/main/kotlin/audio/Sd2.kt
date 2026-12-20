package audio

import java.io.InputStream
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/** Sound Designer II stores parameters separately from its big-endian PCM.
 * Accept both an extracted resource fork and AppleDouble entry 2. */
data class Sd2(val rate: Int, val channels: Int, val bits: Int) {
    init { require(rate in 8000..384000 && channels in 1..2 && bits in setOf(8,16,24,32)) }

    companion object {
        private const val LIMIT=1024*1024
        fun read(input: InputStream): Sd2 {
            val bytes=ByteArray(LIMIT+1)
            var n=0
            while(n<bytes.size) {
                val count=input.read(bytes,n,bytes.size-n)
                if(count<0)break
                require(count>0)
                n+=count
            }
            require(n in 32..LIMIT)
            val data=ByteBuffer.wrap(bytes,0,n)
            fun ushort(i:Int)=data.getShort(i).toInt() and 65535
            fun offset(i:Int)=data.getInt(i).also { require(it in 0..n) }
            var base=0
            var end=n
            if(data.getInt(0)==0x51607) {
                val count=ushort(24)
                require(count in 1..1024 && 26+12*count<=n)
                val entry=(0 until count).firstOrNull { data.getInt(26+it*12)==2 }
                    ?: error("No resource fork")
                base=offset(30+entry*12)
                end=base+offset(34+entry*12)
                require(base+16<=end && end<=n)
            }
            val values=base+offset(base)
            val map=base+offset(base+4)
            val dataEnd=values+offset(base+8)
            val mapEnd=map+offset(base+12)
            require(dataEnd<=end && map+28<=mapEnd && mapEnd<=end)
            val types=map+ushort(map+24)
            require(types+2<=mapEnd)
            val count=ushort(types)+1
            require(types+2+8*count<=mapEnd)
            val strings=(0 until count).map { types+2+it*8 }
                .firstOrNull { data.getInt(it)==0x53545220 } ?: error("No STR resources")
            val num=ushort(strings+4)+1
            val refs=types+ushort(strings+6)
            require(refs+num*12<=mapEnd)
            val fields=IntArray(3)
            for(i in 0 until num) {
                val ref=refs+i*12
                val id=ushort(ref)-1000
                if(id !in 0..2) continue
                val pos=values+(data.getInt(ref+4) and 0xffffff)
                require(pos+5<=dataEnd)
                val size=offset(pos)
                val length=data.get(pos+4).toInt() and 255
                require(length in 1..32 && length<size && pos+4+size<=dataEnd)
                val number=String(bytes,pos+5,length,Charsets.US_ASCII).trim().toDouble()
                require(number.isFinite() && number in 1.0..384000.0)
                fields[id]=number.roundToInt()
            }
            if(fields[0]>4 && fields[1] in 1..4) return Sd2(fields[0],fields[2],fields[1]*8)
            return Sd2(fields[1],fields[2],fields[0]*8)
        }
    }
}
