package audio

import java.io.*

private fun RandomAccessFile.chunk()=String(ByteArray(4).also {readFully(it)})
fun readAiff(file:File,dir:File,cancel:()->Unit):Source=RandomAccessFile(file,"r").use { f ->
    require(f.chunk()=="FORM")
    val size=(f.readInt().toLong() and 0xffffffffL)+8
    val type=f.chunk()
    require(type=="AIFF" || type=="AIFC")
    var channels=0
    var count=0L
    var bits=0
    var rate=0
    var codec="NONE"
    var data=0L
    var dataEnd=0L
    require(size<=f.length())
    while(f.filePointer+8<=size) {
        cancel()
        val name=f.chunk()
        val n=f.readInt().toLong() and 0xffffffffL
        val end=f.filePointer+n
        require(end<=size)
        when(name) {
            "COMM" -> {
                require(n>=18)
                channels=f.readUnsignedShort()
                count=f.readInt().toLong() and 0xffffffffL
                bits=f.readUnsignedShort()
                val exp=f.readUnsignedShort()
                val hi=f.readInt().toLong() and 0xffffffffL
                f.readInt()
                rate=Math.scalb(hi.toDouble(),exp-16383-31).toInt()
                if(type=="AIFC") { require(n>=22);codec=f.chunk() }
            }
            "SSND" -> {
                require(n>=8)
                val off=f.readInt().toLong() and 0xffffffffL
                f.readInt()
                data=f.filePointer+off;dataEnd=end
            }
        }
        f.seek(end+n%2)
    }
    val fp=codec.equals("fl32",true)
    require((fp && bits==32) || (codec in listOf("NONE","twos","sowt") && bits in listOf(8,16,24,32))) {tr("不支持该 AIFF 编码")}
    require(channels in 1..2 && count>0 && data>0 && count*channels*(bits/8)<=dataEnd-data)
    file.inputStream().use { raw ->
        raw.channel.position(data)
        val input=DataInputStream(raw.buffered(65536))
        fun sample():Float {
            var x=0
            repeat(bits/8) {i->
                val b=input.readUnsignedByte()
                x=if(codec=="sowt")x or (b shl (i*8)) else (x shl 8) or b
            }
            return if(fp)Float.fromBits(x) else (x shl (32-bits))/2147483648f
        }
        StoreWriter(dir).use { writer ->
            val conv=Resampler(rate,writer::append)
            for(i in 0L until count) {
                if(i%4096==0L) cancel()
                val v=sample();conv.push(v,if(channels==1)v else sample())
            }
            conv.finish();writer.commit()
        }
    }
}
