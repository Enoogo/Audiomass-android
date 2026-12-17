package audio

import java.io.*

const val MAX_TAG=16*1024*1024
val tagNames=mapOf("TIT2" to "标题","TPE1" to "艺术家","TALB" to "专辑","TPE2" to "专辑艺术家",
    "TRCK" to "曲目","TCON" to "风格","TYER" to "年份","TCOM" to "作曲","COMM" to "备注")
data class TagFrame(val key:String,val flags:Int,val data:ByteArray)
data class Tags(val version:Int,val offset:Int,val fields:Map<String,String>,val picture:ByteArray?,
                val other:List<TagFrame>)

private fun DataInputStream.number(sync:Boolean):Int {
    if(!sync)return readInt()
    var size=0
    repeat(4) { val b=readUnsignedByte();require(b<128);size=(size shl 7) or b }
    return size
}
private fun DataOutputStream.number(n:Int,sync:Boolean) {
    if(!sync)writeInt(n)
    else for(shift in 21 downTo 0 step 7)writeByte((n ushr shift) and 127)
}
private fun terminator(data:ByteArray,start:Int,step:Int):Int {
    for(i in start..data.size-step step step) if(data[i].toInt()==0 && (step==1 || data[i+1].toInt()==0))return i+step
    return data.size
}
fun readTags(input:InputStream):Tags {
    val stream=DataInputStream(input)
    val magic=ByteArray(3).also {stream.readFully(it)}
    if(String(magic)!="ID3") {
        require(magic[0].toInt()==-1 && (magic[1].toInt() and 224)==224) { tr("未识别到 MP3 帧") }
        return Tags(3,0,emptyMap(),null,emptyList())
    }
    val version=stream.readUnsignedByte()
    stream.readUnsignedByte()
    require(version in 3..4 && stream.readUnsignedByte()==0) { tr("此 ID3 版本或扩展标志暂不支持编辑") }
    val size=stream.number(true)
    require(size in 0..MAX_TAG) { tr("标签超过 16 MiB") }
    val body=DataInputStream(ByteArrayInputStream(ByteArray(size).also {stream.readFully(it)}))
    val fields=linkedMapOf<String,String>()
    var picture:ByteArray?=null
    val other=mutableListOf<TagFrame>()
    var frames=0
    while(body.available()>=10) {
        require(++frames<=8192)
        val id=String(ByteArray(4).also {body.readFully(it)})
        if(id[0]=='\u0000')break
        val n=body.number(version==4)
        val flags=body.readUnsignedShort()
        require(n in 0..body.available())
        val bytes=ByteArray(n).also {body.readFully(it)}
        val key=if(id=="TDRC")"TYER" else id
        if(flags==0 && n>0 && (key in tagNames || key=="APIC")) {
            val enc=bytes[0].toInt()
            val cs=when(enc){0->Charsets.ISO_8859_1;1->Charsets.UTF_16;2->Charsets.UTF_16BE;3->Charsets.UTF_8;else->error(tr("无效标签字符集"))}
            val step=if(enc in 1..2)2 else 1
            if(key=="APIC") {
                val start=terminator(bytes,terminator(bytes,1,1)+1,step)
                if(start<n)picture=bytes.copyOfRange(start,n)
            } else {
                val from=if(key=="COMM")terminator(bytes,4,step) else 1
                fields[key]=String(bytes,from,n-from,cs).trimEnd('\u0000')
            }
        } else other+=TagFrame(id,flags,bytes)
    }
    return Tags(version,10+size,fields,picture,other)
}
fun writeTags(input:InputStream,out:OutputStream,tags:Tags,cancel:()->Unit={}) {
    val tmp=ByteArrayOutputStream()
    val body=DataOutputStream(tmp)
    val v4=tags.version==4
    fun frame(id:String,data:ByteArray,flags:Int=0) {
        require(data.size+body.size()+10<=MAX_TAG)
        body.writeBytes(id);body.number(data.size,v4);body.writeShort(flags);body.write(data)
    }
    for(item in tags.other)frame(item.key,item.data,item.flags)
    for((key,text) in tags.fields) if(text.isNotBlank() && key in tagNames) {
        val prefix=if(key=="COMM")byteArrayOf(1,101,110,103,-1,-2,0,0) else byteArrayOf(1)
        frame(if(key=="TYER" && v4)"TDRC" else key,prefix+text.toByteArray(Charsets.UTF_16))
    }
    tags.picture?.let { data ->
        val mime=if(data.firstOrNull()==0x89.toByte()) "image/png" else "image/jpeg"
        frame("APIC",byteArrayOf(0)+mime.toByteArray()+byteArrayOf(0,3,0)+data)
    }
    val output=DataOutputStream(out)
    output.writeBytes("ID3");output.writeByte(tags.version);output.writeShort(0)
    output.number(tmp.size(),true);tmp.writeTo(out)
    var left=tags.offset
    val block=ByteArray(65536)
    while(left>0) {
        val n=input.read(block,0,minOf(left,block.size))
        require(n>0);left-=n
    }
    while(true) {
        cancel()
        val n=input.read(block)
        if(n<0)break
        output.write(block,0,n)
    }
}
