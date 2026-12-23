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
            try {
                checkSpectral(dir,results)
            } catch (t: Throwable) {
                passed=false
                results.putString("spectral_failure",t.stackTraceToString().take(500))
            }
            val p=Project(listOf(Track("test",listOf(Clip(1,src)))))
            val engine=AndroidEngine(targetContext,dir,SpectrumFeed()){_,_->}
            for (folder in listOf("sd2","raw")) {
                for(name in context.assets.list(folder).orEmpty().filterNot { it.startsWith(".") || it.endsWith(".rsrc") }) {
                    try {
                        val file=File(dir,name)
                        context.assets.open("$folder/$name").use { input ->
                            file.outputStream().use { input.copyTo(it) }
                        }
                        val spec=if (folder=="sd2") {
                            val info=context.assets.open("sd2/legacy.rsrc").use { Sd2.read(it) }
                            check(info==Sd2(44100,1,24))
                            info.spec()
                        } else Spec(Format.PCM,channels=1,bits=16,rate=44100)
                        val out=ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY).use {
                            NativeAudio.readSound(it.fd,dir,spec){}!!
                        }
                        val x=FloatArray(BLOCK*2)
                        DiskReader(dir).use { it.read(out,12000,BLOCK,x) }
                        check(out.length==48000L && x.max() in .38f.. .41f)
                        check((2 until 2*BLOCK step 2).count {x[it-2]<=0 && x[it]>0} in 17..20)
                        results.putString(name,"OK  ${out.length} frames")
                    } catch(t:Throwable) {
                        passed=false
                        results.putString(name,t.stackTraceToString().take(400))
                    }
                }
            }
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
                    val allowed=(if(name=="test.voc") 17..22 else 17..20)
                    check(abs(src.length-RATE)<5000 && crossings in allowed) {
                        "Expected a 440 Hz tone, found $crossings crossings in $BLOCK samples and ${src.length} frames"
                    }
                    if(name=="test.voc") {
                        check(src.length==RATE.toLong()) { "VOC block headers leaked into PCM" }
                        val maxDelta=(2 until 2*BLOCK step 2).maxOf { abs(buf[it]-buf[it-2]) }
                        check(maxDelta<.01f) { "VOC discontinuity: $maxDelta" }
                    }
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
    private fun checkSpectral(dir: File, results: Bundle) {
        val source = StoreWriter(dir).use { w ->
            repeat(2*RATE+17) { i ->
                val x = .5f*sin(2*PI*432*i/RATE).toFloat()
                w.append(x,x*.5f)
            }
            w.commit()
        }
        val c = Clip(1,source,offset=8,length=source.length-8)
        val notes = listOf(
            Triple(Effect.PITCH,12f,864.0), Triple(Effect.PITCH,-12f,216.0),
            Triple(Effect.TUNE,100f,440.0), Triple(Effect.SPECTRAL,1.35f,432.0),
            Triple(Effect.SPECTRAL,.5f,432.0))
        for ((fx,value,expected) in notes) {
            val result = Spectral.render(dir,c,fx,value,Tuning()) {}
            val length = if (fx==Effect.SPECTRAL) (c.length/value.toDouble()).roundToLong() else c.length
            check(result.length==length)
            val x = FloatArray(BLOCK*2)
            var crossings = 0
            var previous = 0f
            var power = 0.0
            var right = 0.0
            DiskReader(dir).use { reader ->
                var pos = 10000L
                while (pos<10000+RATE) {
                    val n = min(BLOCK.toLong(),10000+RATE-pos).toInt()
                    reader.read(result,pos,n,x)
                    for (i in 0 until n) {
                        val l = x[2*i]
                        if (previous<=0 && l>0) crossings++
                        previous=l
                        power+=l*l
                        right+=x[2*i+1]*x[2*i+1]
                    }
                    pos+=n
                }
            }
            results.putString("$fx-$value","${result.length} frames, $crossings Hz, RMS=${sqrt(power/RATE)}")
            check(abs(crossings-expected)<4 && power/RATE in .025.. .35 && right/power in .16.. .36) {
                "Unexpected $fx $value: $crossings Hz, energy=$power, R=$right"
            }
        }
        val files = dir.list()!!.toSet()
        var step = 0
        try {
            Spectral.render(dir,c,Effect.PITCH,4f,Tuning()) {
                if (++step==22) throw java.util.concurrent.CancellationException()
            }
            error("Cancellation ignored")
        } catch (_: java.util.concurrent.CancellationException) {
            check(files==dir.list()!!.toSet())
            results.putString("spectral_cancel","OK")
        }
    }
}
