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
    // v1 has no per-clip gain. Bake it into the exported copy, while still
    // sharing buffers for clips which use the same source at the same gain.
    val src=items.map { it.second.source to it.second.gain }.distinct()
    val indices=src.withIndex().associate { it.value to it.index }
    val ids=items.withIndex().associate { it.value.second.id to it.index }
    val links=items.mapIndexedNotNull { i,(track,c) ->
        val j=ids[c.crossTo] ?: return@mapIndexedNotNull null
        val other=items[j].second
        if(c.crossTo!=0L && items[j].first==track && c.start<other.start && c.end>other.start && c.end<other.end)
            i to j else null
    }
    val outgoing=links.map {it.first}.toSet()
    val incoming=links.map {it.second}.toSet()
    require(p.tracks.size in 1..4096 && items.size<=65534 && markers.size<=65536)
    DataOutputStream(file.outputStream().buffered(65536)).use { out ->
        with(out) {
            writeInt(MAGIC);writeByte(0)
            le16(p.tracks.size);le16(items.size);le16(src.size);le16(links.size)
            le16(p.view.track.takeIf {it in p.tracks.indices} ?: 65535);le16(ids[p.view.selected] ?: 65535)
            f(seconds(p.view.playhead).toFloat());f(seconds(p.view.marker).toFloat())
            f(p.view.pixelsPerSecond);f(p.view.rowHeight);f(p.master)
            for(t in p.tracks) {
                writeByte((if(t.mute)1 else 0)+(if(t.solo)2 else 0)+(if(t.armed)4 else 0))
                f(t.volume);f(t.pan);f(t.height);nameUtf(t.name)
            }
            for((i,entry) in src.withIndex()) {
                val s=entry.first
                require(s.length<=0xffffffffL)
                writeByte(2);le32(RATE);le32(s.length.toInt());nameUtf("Audio ${i+1}")
            }
            for((i,item) in items.withIndex()) {
                val (track,c)=item
                le16(track);le16(indices.getValue(c.source to c.gain))
                for(v in listOf(c.start,c.offset,c.offset+c.length,if(i in incoming)0L else c.fadeIn,if(i in outgoing)0L else c.fadeOut))
                    f(seconds(v).toFloat())
                nameUtf(c.name.ifBlank {p.tracks[track].name})
            }
            for((a,b) in links){le16(a);le16(b)}
            while(size()%4!=0) writeByte(0)
            val x=FloatArray(BLOCK*2)
            for((s,gain) in src) DiskReader(dir).use { reader ->
                for(ch in 0..1) {
                    var pos=0L
                    while(pos<s.length) {
                        checkCancel()
                        val n=min(s.length-pos,BLOCK.toLong()).toInt()
                        reader.read(s,pos,n,x)
                        for(j in 0 until n) {
                            val value=x[j*2+ch]*gain
                            require(value.isFinite()) { tr("无效的音频样本") }
                            f(value)
                        }
                        pos+=n
                    }
                }
            }
            writeInt(0x42504d00);f(p.bpm)
            writeInt(0x53494700);writeByte(p.beats);writeByte(p.beatUnit);le16(0)
            if(markers.isNotEmpty()) {
                writeInt(0x4d524b00);le32(markers.size);write(markers)
                repeat((4-markers.size%4)%4) { writeByte(0) }
            }
        }
    }
}

private data class Meta(val ch: Int,val rate: Int,val length: Long)
private data class Item(val track: Int,val src: Int,val times: List<Long>,val name:String)

fun loadAmss(file: File,dir: File,firstId: Long,checkCancel: ()->Unit): Pair<Project,ByteArray> {
    val sources=mutableListOf<Source>()
    try {
        return RandomAccessFile(file,"r").use { input ->
            with(input) {
                require(readInt()==MAGIC) { tr("不支持的工程版本") }
                readUnsignedByte()
                val nt=le16();val nc=le16();val na=le16();val nx=le16()
                require(nt in 1..4096 && na in 0..65534 && nc in 0..65534 && (nc==0 || na>0))
                val selectedTrack=le16()
                val selectedClip=le16()
                val view=ViewState(if(selectedTrack<nt)selectedTrack else -1,if(selectedClip<nc)firstId+selectedClip else -1,
                    frames(f().toDouble()),frames(f().toDouble()),f().coerceIn(.0001f,1000000f),f().coerceIn(64f,220f))
                val master=f()
                val tracks=List(nt) {
                    val flags=readUnsignedByte()
                    val volume=f();val pan=f();val height=f().coerceIn(.1f,10f)
                    Track(nameUtf(),emptyList(),volume,pan,flags and 1!=0,flags and 2!=0,flags and 4!=0,height)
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
                    Item(ti,si,times,nameUtf())
                }
                val xf=List(nx) {
                    val a=le16();val b=le16()
                    require(a<nc && b<nc)
                    a to b
                }
                var position=(filePointer+3)/4*4
                require(meta.sumOf { it.length*it.ch*4 }<=length()-position) { tr("工程数据被截断") }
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
                var bpm=120f
                var beats=4
                var unit=4
                while(length()-filePointer>=8) {
                    checkCancel()
                    val type=readInt()
                    val arg=le32()
                    if(type==0x42504d00) bpm=Float.fromBits(arg).takeIf { it in 1f..999f } ?: 120f
                    if(type==0x53494700) { beats=(arg and 255).coerceIn(1,64);unit=((arg ushr 8) and 255).coerceIn(1,64) }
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
                    Clip(firstId+i,source,t[0],t[1],end-t[1],t[3],t[4],name=item.name)
                }.toMutableList()
                for((a,b) in xf) {
                    val (i,j)=if(clips[a].start<=clips[b].start)a to b else b to a
                    val overlap=clips[i].end-clips[j].start
                    if(items[i].track==items[j].track && clips[i].start<clips[j].start &&
                        clips[i].end<clips[j].end && overlap>1) {
                        clips[i]=clips[i].copy(fadeOut=overlap-1,crossTo=clips[j].id)
                        clips[j]=clips[j].copy(fadeIn=overlap-1)
                    }
                }
                val groups=items.indices.groupBy { items[it].track }
                Project(tracks.mapIndexed { i,t -> t.copy(clips=groups[i].orEmpty().map { clips[it] }) },master,
                    bpm=bpm,beats=beats,beatUnit=unit,view=view) to markers
            }
        }
    } catch(e: Exception) {
        for(s in sources) for(ext in listOf(".pcm",".peaks")) File(dir,s.id+ext).delete()
        throw e
    }
}
