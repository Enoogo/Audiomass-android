package io.github.enoogo.audiomass

import android.app.Instrumentation
import android.os.Bundle
import android.net.Uri
import android.os.ParcelFileDescriptor
import audio.*
import java.io.File
import kotlin.math.*
import kotlinx.coroutines.runBlocking

/** On-device integration check. Only touches a new temporary cache directory. */
class CodecCheck:Instrumentation() {
    override fun onCreate(arguments: Bundle?) {super.onCreate(arguments);start()}
    override fun onStart() {
        val dir=java.nio.file.Files.createTempDirectory(targetContext.cacheDir.toPath(),"audioCheck").toFile()
        val results=Bundle()
        var passed=true
        try {
            val src=StoreWriter(dir).use { store ->
                repeat(RATE) {i ->
                    store.append(.4f*sin(2*PI*i*440/RATE).toFloat(),.2f*sin(2*PI*i*880/RATE).toFloat())
                }
                store.commit()
            }
            val p=Project(listOf(Track("test",listOf(Clip(1,src)))))
            val engine=AndroidEngine(targetContext,dir,SpectrumFeed()){_,_->}
            for(name in context.assets.list("tones").orEmpty()) {
                val file=File(dir,name)
                context.assets.open("tones/$name").use { input ->
                    file.outputStream().use {input.copyTo(it)}
                }
                try {
                    val src=runBlocking {engine.decode(Uri.fromFile(file))}
                    val buf=FloatArray(2*BLOCK)
                    DiskReader(dir).use { it.read(src,12000,BLOCK,buf) }
                    val crossings=(2 until 2*BLOCK step 2).count {buf[it-2]<=0 && buf[it]>0}
                    check(abs(src.length-RATE)<5000 && crossings in 17..20)
                    results.putString(name,"OK  ${src.length} frames")
                } catch(t:Throwable) {
                    passed=false
                    results.putString(name,t.stackTraceToString().take(350))
                }
            }
            for(type in Format.entries.filter {it!=Format.AMSS && it.available()}) {
                for(ch in 1..2) {
                    val label="$type-$ch"
                    try {
                        val file=File(dir,"$label."+type.extension)
                        val rate=if(ch==1 && 44100 in type.rates)44100 else RATE
                        val bits=when(type) {
                            Format.FLAC,Format.AIFF,Format.W64 -> 24
                            Format.CAF,Format.PCM -> 32
                            else -> 16
                        }
                        val spec=Spec(type,ch,bits,rate=rate,bigEndian=ch==1)
                        Mixer(p,DiskReader(dir)).use { encode(file,spec,it,Span(0,RATE.toLong())){} }
                        if(type==Format.M4A) {
                            val ex=android.media.MediaExtractor()
                            try {
                                ex.setDataSource(file.path)
                                ex.selectTrack(0)
                                var packets=0
                                var last=0L
                                while(ex.sampleTime>=0) {
                                    last=ex.sampleTime;packets++
                                    if(!ex.advance())break
                                }
                                results.putString("aac$ch","$packets packets, last PTS $last us")
                            } finally { ex.release() }
                        }
                        val out=if(type==Format.PCM)ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY).use {
                            NativeAudio.readSound(it.fd,dir,spec){}!!
                        } else runBlocking {engine.decode(Uri.fromFile(file))}
                        check(abs(out.length-RATE)<1024){"unexpected duration ${out.length}"}
                        val buf=FloatArray(2*BLOCK)
                        DiskReader(dir).use {it.read(out,12000,BLOCK,buf)}
                        fun tone(channel:Int,hz:Int):Double {
                            var re=0.0;var im=0.0
                            repeat(BLOCK) {i->
                                val a=2*PI*hz*i/RATE
                                re+=buf[2*i+channel]*cos(a)
                                im+=buf[2*i+channel]*sin(a)
                            }
                            return 2*hypot(re,im)/BLOCK
                        }
                        check(tone(0,440)>.13 && tone(1,880)>.06){"invalid levels"}
                        if(ch==2)check(tone(0,880)<.04 && tone(1,440)<.04)
                        results.putString(label,"OK  ${file.length()} bytes  ${out.length} frames")
                    }catch(t:Throwable) {
                        passed=false
                        results.putString(label,t.stackTraceToString().take(450))
                    }
                }
            }
        } finally {dir.deleteRecursively()}
        finish(if(passed)-1 else 0,results)
    }
}
