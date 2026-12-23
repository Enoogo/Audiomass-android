package audio

import java.io.*
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class VocTest {
    private fun stream()=ByteArrayOutputStream().apply {
        write("Creative Voice File\u001a".toByteArray())
        write(byteArrayOf(26,0,20,1,31,17))
        write(byteArrayOf(9,16,0,0,0x80.toByte(),0xbb.toByte(),0,0,16,2,4,0,0,0,0,0,0,64,0,-64))
        write(byteArrayOf(5,3,0,0,97,98,99))
        write(byteArrayOf(2,8,0,0,0,32,0,-32,0,16,0,-16))
        write(0)
    }.toByteArray()
    @Test fun skipsContinuationHeadersAndMetadata() {
        val dir=Files.createTempDirectory("voc").toFile()
        try {
            val source=readVoc(stream().inputStream(),dir){}!!
            assertEquals(3L,source.length)
            val x=FloatArray(6)
            DiskReader(dir).use { it.read(source,0,3,x) }
            assertArrayEquals(floatArrayOf(.5f,-.5f,.25f,-.25f,.125f,-.125f),x,0f)
        } finally {dir.deleteRecursively()}
    }
    @Test fun noPartialOutputOnFailureOrCancellation() {
        val dir=Files.createTempDirectory("voc").toFile()
        try {
            val data=stream()
            assertNull(readVoc("RIFF1234".byteInputStream(),dir){})
            assertThrows(EOFException::class.java) { readVoc(data.copyOf(data.size-4).inputStream(),dir){} }
            var count=0
            assertThrows(InterruptedIOException::class.java) {
                readVoc(data.inputStream(),dir){if(++count==4)throw InterruptedIOException()}
            }
            assertEquals(0,dir.listFiles()!!.size)
        } finally {dir.deleteRecursively()}
    }
}
