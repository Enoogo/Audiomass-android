package audio

import java.io.*
import kotlin.math.*
import kotlin.random.Random

enum class Effect(private val caption: String,private val suffix: String="",val min: Float=0f,val max: Float=0f,val initial: Float=0f) {
    CRUSH("降位失真","bit",2f,16f,8f), PHASER("移相器","Hz",.05f,8f,.45f), MULTIBAND("三段压缩"),
    PITCH("独立变调","半音",-12f,12f,2f), TUNE("音高校正","%",0f,100f,85f),
    SPECTRAL("频谱伸缩","倍",.5f,2f,1.2f),
    VOICE("语音降噪"), LUFS("响度归一化","LUFS",-36f,-5f,-14f), GRAPHIC("图示均衡"), PARAMETRIC("参数均衡"),
    STRETCH("保调变速","倍",.5f,2f,1.25f), LOOP("无缝循环","ms",5f,500f,50f),
    DECLICK("去咔嗒","阈值",.03f,.9f,.3f), REPAIR("接缝修复","阈值",.015f,.8f,.18f),
    SILENCE("移除静音","dB",-80f,-20f,-48f), AUTOMATE("增益包络","起始 dB",-60f,18f,-12f),
    MATRIX("声道矩阵"), DC("去直流偏移"), CHORUS("合唱","Hz",.1f,5f,.8f),
    PINGPONG("乒乓延迟","ms",20f,800f,250f),
    LEFT("仅取左声道"), RIGHT("仅取右声道"),
    GAIN("增益","dB",-36f,18f,3f), IN("淡入"), OUT("淡出"), NORMAL("峰值归一化","dB",-12f,0f,-1f),
    RMS("RMS 归一化","dB",-36f,-6f,-18f), COMPRESS("压缩","dB",-48f,0f,-18f),
    LIMIT("硬限幅","dB",-24f,0f,-3f), REVERSE("反转"), INVERT("极性反转"),
    DELAY("延迟","ms",20f,800f,250f), REVERB("混响","%",0f,100f,35f),
    DRIVE("失真","倍",1f,20f,5f), LOW("低频均衡","dB",-18f,18f,5f),
    HIGH("高频均衡","dB",-18f,18f,4f), NOTCH("工频陷波","Hz",49f,61f,50f),
    GATE("噪声门","dB",-70f,-15f,-42f), SPEED("变速变调","倍",0.5f,2f,1.25f),
    MONO("合成单声道"), SWAP("交换左右声道"), TRIM("移除首尾静音","dB",-80f,-20f,-52f);
    val title get()=tr(caption)
    val unit get()=tr(suffix)
}

class Processor(private val effect: Effect, value: Float, val length: Long, private val normalization: Float=1f,
                private val knobs:Knobs=Knobs()) {
    private val scale=10.0.pow(value/20.0).toFloat()
    private val strength=value
    private val line=FloatArray(2*when(effect) {
        Effect.CHORUS -> RATE/20
        Effect.DELAY,Effect.PINGPONG -> max(1,(value*RATE/1000).toInt())
        else -> 1
    })
    private val matrix=knobs.points.takeIf {it.size==4} ?: listOf(1f,0f,0f,1f)
    private val attack=(1-exp(-1000.0/(RATE*knobs.attack.coerceAtLeast(.1f)))).toFloat()
    private val release=(1-exp(-1000.0/(RATE*knobs.release.coerceAtLeast(1f)))).toFloat()
    private val room=if(effect==Effect.REVERB)Room(knobs) else null
    private fun gainReduction():Float {
        val over=dbfs(envelope.toDouble())-strength
        val k=knobs.knee
        val amount=when {
            over<=-k/2 -> return 1f
            over>=k/2 -> over
            else -> (over+k/2).pow(2)/(2*k)
        }
        return 10.0.pow(-amount*(1-1/knobs.ratio)/20).toFloat()
    }
    private val low=FloatArray(2)
    private val x1=FloatArray(2)
    private val x2=FloatArray(2)
    private val y1=FloatArray(2)
    private val y2=FloatArray(2)
    private val cosine=cos(2*Math.PI*value/RATE).toFloat()
    private var position=0L
    private var envelope=0f
    fun process(x: FloatArray,n: Int) {
        for(i in 0 until n) {
            val left=x[i*2]
            val right=x[i*2+1]
            val peak=max(abs(left),abs(right))
            if(effect==Effect.COMPRESS)envelope+=(peak-envelope)*(if(peak>envelope)attack else release)
            if(effect==Effect.GATE)envelope+=(peak-envelope)*(if(peak>envelope).025f else .0004f)
            val compression=if(effect==Effect.COMPRESS)gainReduction() else 1f
            val f=position.toDouble()/max(1L,length-1)
            val base=((position*2)%line.size).toInt()
            val echoL=line[base]
            val echoR=line[base+1]
            for(ch in 0..1) {
                val v=x[i*2+ch]
                val j=((position*2+ch)%line.size).toInt()
                x[i*2+ch]=when(effect) {
                    Effect.GAIN -> v*scale
                    Effect.IN -> v*f.toFloat()
                    Effect.OUT -> v*(1-f).toFloat()
                    Effect.NORMAL, Effect.RMS -> v*normalization
                    Effect.COMPRESS -> v*compression
                    Effect.LIMIT -> v.coerceIn(-scale,scale)
                    Effect.INVERT -> -v
                    Effect.REVERB -> v*(1f-strength*.01f)+room!!.tick(ch,v)*strength*.01f
                    Effect.MATRIX -> left*matrix[2*ch]+right*matrix[2*ch+1]
                    Effect.DC -> {
                        val y=v-x1[ch]+.9987f*y1[ch]
                        x1[ch]=v;y1[ch]=y
                        y
                    }
                    Effect.PINGPONG -> {
                        line[j]=if(ch==0)(left+right)*.5f+echoR*knobs.feedback else echoL*knobs.feedback
                        v*(1-knobs.wet)+(if(ch==0)echoL else echoR)*knobs.wet
                    }
                    Effect.CHORUS -> {
                        val delay=RATE*(.017+.004*sin(2*PI*strength*position/RATE+ch*PI/2))
                        val k=(j+line.size-2*delay.toInt())%line.size
                        val t=(delay-delay.toInt()).toFloat()
                        val delayed=line[k]*(1-t)+line[(k+line.size-2)%line.size]*t
                        line[j]=v
                        v*(1-knobs.wet)+delayed*knobs.wet
                    }
                    Effect.DELAY -> {
                        val delayed=line[j]
                        line[j]=v+delayed*knobs.feedback
                        v*(1f-knobs.wet)+delayed*knobs.wet
                    }
                    Effect.DRIVE -> tanh(v*strength)
                    Effect.LOW,Effect.HIGH -> {
                        low[ch]+=(v-low[ch])*(if(effect==Effect.LOW) .031f else .38f)
                        v+(scale-1)*(if(effect==Effect.LOW) low[ch] else v-low[ch])
                    }
                    Effect.NOTCH -> {
                        val r=.9992f
                        val y=v-2*cosine*x1[ch]+x2[ch]+2*r*cosine*y1[ch]-r*r*y2[ch]
                        x2[ch]=x1[ch]; x1[ch]=v; y2[ch]=y1[ch]; y1[ch]=y
                        y
                    }
                    Effect.GATE -> v*min(1f,envelope/scale)
                    Effect.MONO -> (left+right)*.5f
                    Effect.SWAP -> if(ch==0)right else left
                    else -> v
                }
            }
            position++
        }
    }
}

private class Room(k:Knobs) {
    private val lines=Array(8) {i->FloatArray(intArrayOf(1423,1687,1867,2131)[i%4]+(i/4)*43)}
    private val heads=IntArray(8)
    private val damping=FloatArray(8)
    private val feedback=FloatArray(8) { i->.001.pow(lines[i].size/(RATE*k.time.coerceAtLeast(.1f)).toDouble()).toFloat()}
    private val alpha=(1/(1+k.decay*.28f))
    fun tick(ch:Int,x:Float):Float {
        var output=0f
        for(i in ch*4 until ch*4+4) {
            val l=lines[i];val h=heads[i]
            val v=l[h]
            damping[i]+=alpha*(v-damping[i])
            l[h]=x+damping[i]*feedback[i]
            heads[i]=if(h+1==l.size)0 else h+1
            output+=v
        }
        return output*.25f
    }
}

class Meter {
    var peak=0f
    var energy=0.0
    var samples=0L
    val rms get()=sqrt(energy/max(1L,samples)).toFloat()
    fun measure(x: FloatArray,n: Int) {
        for(i in 0 until n*2) {
            val v=x[i]
            peak=max(peak,abs(v)); energy+=v.toDouble()*v
        }
        samples+=n*2
    }
}

fun processClip(dir: File,c: Clip,effect: Effect,value: Float,knobs:Knobs=Knobs(),checkCancel: ()->Unit): Source {
    val x=FloatArray(BLOCK*2)
    DiskReader(dir).use { src ->
        var start=0L
        var end=c.length
        var gain=1f
        if(effect==Effect.NORMAL || effect==Effect.RMS || effect==Effect.TRIM) {
            val meter=Meter()
            val threshold=10.0.pow(value/20.0).toFloat()
            var first=c.length
            var last=0L
            var pos=0L
            while(pos<c.length) {
                checkCancel()
                val n=min(BLOCK.toLong(),c.length-pos).toInt()
                src.read(c.source,c.offset+pos,n,x)
                meter.measure(x,n)
                if(effect==Effect.TRIM) for(i in 0 until n) {
                    if(max(abs(x[i*2]),abs(x[i*2+1]))>=threshold) {
                        first=min(first,pos+i); last=pos+i+1
                    }
                }
                pos+=n
            }
            if(effect==Effect.TRIM) {
                require(first<last) { tr("选区均为静音") }
                start=first; end=last
            } else {
                val base=if(effect==Effect.RMS)meter.rms else meter.peak
                gain=if(base>1e-8f) min(threshold/base,1f/meter.peak) else 1f
            }
        }
        StoreWriter(dir).use { dest ->
            val dsp=Processor(effect,value,end-start,gain,knobs)
            var nextPos=0.0
            var lastLeft=0f;var lastRight=0f
            val resample=if(effect==Effect.SPEED) Resampler((RATE*value).roundToInt(),dest::append) else null
            var pos=start
            while(pos<end) {
                checkCancel()
                val n=min(BLOCK.toLong(),end-pos).toInt()
                val rev=effect==Effect.REVERSE
                src.read(c.source,c.offset+if(rev) end-pos-n else pos,n,x)
                dsp.process(x,n)
                for(i in 0 until n) {
                    val j=if(rev) n-i-1 else i
                    val l=x[j*2];val r=x[j*2+1]
                    if(resample!=null && knobs.points.isNotEmpty()) {
                        val frame=pos+i
                        while(nextPos<=frame) {
                            val f=(frame-nextPos).toFloat()
                            dest.append(l+(lastLeft-l)*f,r+(lastRight-r)*f)
                            nextPos+=knobs.interpolate(value,value,nextPos/max(1L,c.length-1)).coerceIn(.5,2.0)
                        }
                        lastLeft=l;lastRight=r
                    } else if(resample!=null)resample.push(l,r) else dest.append(l,r)
                }
                pos+=n
            }
            resample?.finish()
            return dest.commit()
        }
    }
}

fun encodePcm(x: FloatArray,n: Int,channels: Int,bits: Int,dither: Boolean,bytes: java.nio.ByteBuffer) {
    bytes.clear()
    bytes.order(java.nio.ByteOrder.LITTLE_ENDIAN)
    for(i in 0 until n) for(ch in 0 until channels) {
        val v=if(channels==1)(x[i*2]+x[i*2+1])*.5f else x[i*2+ch]
        require(v.isFinite())
        when(bits) {
            16 -> {
                val noise=if(dither)Random.nextFloat()-Random.nextFloat() else 0f
                bytes.putShort((v.coerceIn(-1f,1f)*32768+noise).roundToInt().coerceIn(-32768,32767).toShort())
            }
            24 -> {
                val q=(v.coerceIn(-1f,1f)*8388608).roundToInt().coerceIn(-8388608,8388607)
                bytes.put(q.toByte()).put((q shr 8).toByte()).put((q shr 16).toByte())
            }
            32 -> bytes.putFloat(v)
            else -> error(tr("位深不支持"))
        }
    }
    bytes.flip()
}

fun wav(out: OutputStream,mixer: Mixer,span: Span,channels: Int,bits: Int,dither: Boolean,progress: (Long)->Unit) {
    require(bits in listOf(16,24,32) && channels in 1..2)
    val align=channels*bits/8
    val header=if(bits==32)56 else 44
    require(span.length<=(0xffffffffL-header+8)/align) { tr("WAV 超过 4 GiB，请缩短选区") }
    val length=(span.length*align).toInt()
    val buf=java.nio.ByteBuffer.allocate(BLOCK*8).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    fun tag(s: String) { buf.put(s.toByteArray()) }
    tag("RIFF"); buf.putInt(length+header-8);tag("WAVE");tag("fmt ")
    buf.putInt(16).putShort(if(bits==32)3 else 1).putShort(channels.toShort())
    buf.putInt(RATE).putInt(align*RATE).putShort(align.toShort()).putShort(bits.toShort())
    if(bits==32) { tag("fact");buf.putInt(4).putInt(span.length.toInt()) }
    tag("data"); buf.putInt(length)
    out.write(buf.array(),0,header)
    val x=FloatArray(BLOCK*2)
    var pos=span.start
    while(pos<span.end) {
        progress(pos-span.start)
        val n=min(BLOCK.toLong(),span.end-pos).toInt()
        mixer.render(pos,n,x)
        encodePcm(x,n,channels,bits,dither,buf)
        out.write(buf.array(),0,n*align)
        pos+=n
    }
}
