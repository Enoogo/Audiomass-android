package audio

import java.io.*
import kotlin.math.*

// AudioMass version 1 stores interleaved metadata followed by planar Float32 audio.
private const val MAGIC=0x01414d53
private fun DataOutputStream.le16(n: Int) { writeByte(n);writeByte(n shr 8) }
private fun DataOutputStream.le32(n: Int) = writeInt(Integer.reverseBytes(n))
private fun DataOutputStream.f(v: Float)=le32(v.toBits())
private fun DataOutputStream.nameUtf(value: String) {
    var s=value.take(255)
    while(s.toByteArray().size>255) s=s.dropLast(1)
    val bytes=s.toByteArray()
    writeByte(bytes.size);write(bytes)
}
private fun DataInput.le16()=readUnsignedByte()+readUnsignedByte()*256
private fun DataInput.le32()=Integer.reverseBytes(readInt())
private fun DataInput.f()=Float.fromBits(le32()).also { require(it.isFinite()) }
private fun DataInput.nameUtf()=String(ByteArray(readUnsignedByte()).also { readFully(it) },Charsets.UTF_8)

fun saveAmss(p: Project,dir: File,file: File,markers: ByteArray,checkCancel: ()->Unit) {
    val items=p.tracks.flatMapIndexed { i,t -> t.clips.map { i to it } }
    val src=items.map { it.second.source }.distinct()
    val indices=src.withIndex().associate { it.value to it.index }
    require(p.tracks.size<=4096 && items.size<=65534 && markers.size<=65536)
    DataOutputStream(file.outputStream().buffered(65536)).use { out ->
        with(out) {
            writeInt(MAGIC);writeByte(0)
            le16(p.tracks.size);le16(items.size);le16(src.size);le16(0)
            le16(65535);le16(65535)
            f(0f);f(0f);f(100f);f(96f);f(p.master)
            for(t in p.tracks) {
                writeByte((if(t.mute)1 else 0)+(if(t.solo)2 else 0)+(if(t.armed)4 else 0))
                f(t.volume);f(t.pan);f(1f);nameUtf(t.name)
            }
            for((i,s) in src.withIndex()) {
                require(s.length<=0xffffffffL)
                writeByte(2);le32(RATE);le32(s.length.toInt());nameUtf("Audio ${i+1}")
            }
            for((track,c) in items) {
                le16(track);le16(indices.getValue(c.source))
                for(v in listOf(c.start,c.offset,c.offset+c.length,c.fadeIn,c.fadeOut)) f(seconds(v).toFloat())
                nameUtf(p.tracks[track].name)
            }
            while(size()%4!=0) writeByte(0)
            val x=FloatArray(BLOCK*2)
            for(s in src) DiskReader(dir).use { reader ->
                for(ch in 0..1) {
                    var pos=0L
                    while(pos<s.length) {
                        checkCancel()
                        val n=min(s.length-pos,BLOCK.toLong()).toInt()
                        reader.read(s,pos,n,x)
                        for(j in 0 until n) f(x[j*2+ch])
                        pos+=n
                    }
                }
            }
            writeInt(0x42504d00);f(120f)
            writeInt(0x53494700);writeInt(0x04040000)
            if(markers.isNotEmpty()) {
                writeInt(0x4d524b00);le32(markers.size);write(markers)
                repeat((4-markers.size%4)%4) { writeByte(0) }
            }
        }
    }
}

private data class Meta(val ch: Int,val rate: Int,val length: Long)
private data class Item(val track: Int,val src: Int,val times: List<Long>)

fun loadAmss(file: File,dir: File,firstId: Long,checkCancel: ()->Unit): Pair<Project,ByteArray> {
    val sources=mutableListOf<Source>()
    try {
        return RandomAccessFile(file,"r").use { input ->
            with(input) {
                require(readInt()==MAGIC) { "不支持的工程版本" }
                readUnsignedByte()
                val nt=le16();val nc=le16();val na=le16();val nx=le16()
                require(nt in 1..4096 && na in 1..65534 && nc in 1..65534)
                le16();le16()
                repeat(4) { f() }
                val master=f()
                val tracks=List(nt) {
                    val flags=readUnsignedByte()
                    val volume=f();val pan=f();f()
                    Track(nameUtf(),emptyList(),volume,pan,flags and 1!=0,flags and 2!=0,flags and 4!=0)
                }
                val meta=List(na) {
                    val ch=readUnsignedByte()
                    val rate=le32()
                    val len=le32().toLong() and 0xffffffffL
                    nameUtf()
                    require(ch in 1..2 && rate in 8000..384000 && len>0)
                    Meta(ch,rate,len)
                }
                val items=List(nc) {
                    val ti=le16();val si=le16()
                    require(ti<nt && si<na)
                    val times=List(5) { frames(f().also { require(it in 0f..8640000f) }.toDouble()) }
                    nameUtf()
                    Item(ti,si,times)
                }
                val xf=List(nx) {
                    val a=le16();val b=le16()
                    require(a<nc && b<nc)
                    a to b
                }
                var position=(filePointer+3)/4*4
                require(meta.sumOf { it.length*it.ch*4 }<=length()-position) { "工程数据被截断" }
                for(m in meta) {
                    val writer=StoreWriter(dir)
                    writer.use {
                        fun stream(ch: Int): DataInputStream {
                            val data=file.inputStream()
                            data.channel.position(position+m.length*4*ch)
                            return DataInputStream(data.buffered(65536))
                        }
                        val conversion=Resampler(m.rate,writer::append)
                        stream(0).use { l ->
                            (if(m.ch==2)stream(1) else null)?.let { right ->
                                right.use {
                                    for(frame in 0L until m.length) {
                                        if(frame%4096==0L)checkCancel()
                                        conversion.push(l.f(),right.f())
                                    }
                                }
                            } ?: run {
                                for(frame in 0L until m.length) {
                                    if(frame%4096==0L)checkCancel()
                                    val v=l.f();conversion.push(v,v)
                                }
                            }
                        }
                        conversion.finish()
                        sources.add(writer.commit())
                    }
                    position+=m.length*4*m.ch
                }
                seek(position)
                var markers=byteArrayOf()
                while(length()-filePointer>=8) {
                    val type=readInt()
                    val arg=le32()
                    if(type==0x4d524b00) {
                        require(arg in 0..65536)
                        markers=ByteArray(arg).also { readFully(it) }
                        seek((filePointer+3)/4*4)
                    }
                }
                val clips=items.mapIndexed { i,item ->
                    val t=item.times
                    val source=sources[item.src]
                    val end=min(t[2],source.length)
                    require(end>t[1])
                    Clip(firstId+i,source,t[0],t[1],end-t[1],t[3],t[4])
                }.toMutableList()
                for((a,b) in xf) {
                    val (i,j)=if(clips[a].start<=clips[b].start)a to b else b to a
                    val overlap=clips[i].end-clips[j].start
                    if(overlap>1) {
                        clips[i]=clips[i].copy(fadeOut=overlap-1)
                        clips[j]=clips[j].copy(fadeIn=overlap-1)
                    }
                }
                val groups=items.indices.groupBy { items[it].track }
                Project(tracks.mapIndexed { i,t -> t.copy(clips=groups[i].orEmpty().map { clips[it] }) },master) to markers
            }
        }
    } catch(e: Exception) {
        for(s in sources) for(ext in listOf(".pcm",".peaks")) File(dir,s.id+ext).delete()
        throw e
    }
}
