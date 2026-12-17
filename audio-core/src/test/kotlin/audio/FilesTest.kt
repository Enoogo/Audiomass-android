package audio

import java.io.*
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class FilesTest {
    @Test fun tagVersionsAndArt() {
        for(version in 3..4) {
            val tags=Tags(version,0,mapOf("TIT2" to "山河","TYER" to "2026","COMM" to "第二轨"),
                byteArrayOf(0x89.toByte(),2,3),listOf(TagFrame("PRIV",0,ByteArray(240) {it.toByte()})))
            val payload=byteArrayOf(1,2,3,4,5)
            val out=ByteArrayOutputStream()
            writeTags(payload.inputStream(),out,tags)
            val saved=readTags(out.toByteArray().inputStream())
            assertEquals(tags.fields,saved.fields)
            assertEquals(version,saved.version)
            assertArrayEquals(tags.picture,saved.picture)
            assertArrayEquals(tags.other.single().data,saved.other.single().data)
            val copy=ByteArrayOutputStream()
            writeTags(out.toByteArray().inputStream(),copy,saved.copy(picture=null))
            assertNull(readTags(copy.toByteArray().inputStream()).picture)
            assertArrayEquals(payload,copy.toByteArray().takeLast(5).toByteArray())
        }
    }
    @Test fun rejectMalformedTag() {
        val malformed=byteArrayOf(73,68,51,3,0,0,127,127,127,127)
        assertTrue(runCatching { readTags(malformed.inputStream()) }.isFailure)
    }
    @Test fun aiffPcm() {
        val dir=Files.createTempDirectory("aiff-test").toFile()
        try {
            val f=File(dir,"sample.aif")
            DataOutputStream(f.outputStream()).use {
                it.writeBytes("FORM");it.writeInt(50);it.writeBytes("AIFFCOMM")
                it.writeInt(18);it.writeShort(1);it.writeInt(2);it.writeShort(16)
                it.writeShort(16398);it.writeInt(0xbb800000.toInt());it.writeInt(0)
                it.writeBytes("SSND");it.writeInt(12);it.writeLong(0)
                it.writeShort(16384);it.writeShort(-16384)
            }
            val s=readAiff(f,dir){}
            val x=FloatArray(4)
            DiskReader(dir).use {it.read(s,0,2,x)}
            assertArrayEquals(floatArrayOf(.5f,.5f,-.5f,-.5f),x,0f)
        } finally {dir.listFiles()?.forEach{it.delete()};dir.delete()}
    }
    @Test fun virtualSilence() {
        val a=FloatArray(16){1f}
        DiskReader(File(".")).use {it.read(Source("silence",10),2,8,a)}
        assertArrayEquals(FloatArray(16),a,0f)
    }
}
