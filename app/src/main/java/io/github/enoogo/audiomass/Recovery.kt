package io.github.enoogo.audiomass

import android.net.Uri
import android.os.Bundle
import android.util.AtomicFile
import androidx.compose.runtime.*
import audio.*
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

internal const val MAX_SESSION_BYTES=32L*1024*1024

/** Small result state only. Never marshal PCM or the project through Binder. */
internal data class ExportRequest(val spec: Spec, val input: Uri?, val take: Source?) {
    fun bundle()=Bundle().apply {
        putString("format",spec.format.name)
        putInt("channels",spec.channels)
        putInt("bits",spec.bits)
        putBoolean("dither",spec.dither)
        putInt("quality",spec.quality)
        putInt("compression",spec.compression)
        putBoolean("selection",spec.selection)
        putInt("rate",spec.rate)
        putInt("vbr",spec.vbr)
        putBoolean("big",spec.bigEndian)
        putBoolean("int32",spec.integer32)
        putString("uri",input?.toString())
        putString("source",take?.id)
        putLong("frames",take?.length ?: 0L)
    }
    companion object {
        fun from(b: Bundle): ExportRequest? = runCatching {
            val spec=Spec(Format.valueOf(requireNotNull(b.getString("format"))),b.getInt("channels"),
                b.getInt("bits"),b.getBoolean("dither"),b.getInt("quality"),b.getInt("compression"),
                b.getBoolean("selection"),b.getInt("rate"),b.getInt("vbr"),b.getBoolean("big"),b.getBoolean("int32"))
            require(spec.channels in 1..2 && spec.rate in spec.format.rates)
            ExportRequest(spec,b.getString("uri")?.let(Uri::parse),b.getString("source")?.let { Source(it,b.getLong("frames")) })
        }.getOrNull()
    }
}

/** The newest immutable project and its viewport replace the previous checkpoint.
 * Writes are serialized even if cancellation arrives during a blocking file sync. */
internal class Recovery(private val session: Session, private val scope: CoroutineScope) {
    private val file=AtomicFile(File(session.app.filesDir,"workspace-v1.json"))
    private val gate=Mutex()
    private val loaded=CompletableDeferred<Unit>()
    private var started=false
    private var scheduled: Job?=null
    var ready by mutableStateOf(false)
        private set
    var failed=false
        private set

    fun start() {
        if(started) return
        started=true
        scope.launch {
            try {
                val restored=withContext(Dispatchers.IO) {
                    if(!file.baseFile.isFile) return@withContext null
                    check(file.baseFile.length()<=MAX_SESSION_BYTES)
                    val data=JSONObject(file.openRead().bufferedReader().use { it.readText() })
                    session.parseProject(data) to data
                }
                if(restored!=null) with(session) {
                    val (p,data)=restored
                    reset(p)
                    select(data.optInt("track",0),data.optLong("clip",-1))
                    cursor=data.optLong("cursor",0).coerceIn(0,p.duration)
                    val a=data.optLong("from",-1)
                    val b=data.optLong("to",-1)
                    range=if(a>=0 && b>a && b<=p.duration) Span(a,b) else null
                    zoom=data.optDouble("zoom",1.0).toFloat().coerceIn(1f,8192f)
                    viewStart=data.optLong("scroll",0).coerceIn(0,maxOf(0L,p.duration-visible))
                }
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                failed=true
                session.status=bilingual("上次工作区无法恢复，请打开手动草稿","Cannot restore the previous workspace. Open a saved draft.")
            } finally {
                ready=true
                loaded.complete(Unit)
            }
        }
    }

    fun afterLoad(action: ()->Unit) {
        if(ready) action() else scope.launch { loaded.await(); action() }
    }

    fun schedule(immediate:Boolean=false) {
        if(!ready || (failed && session.project.tracks.isEmpty()))return
        scheduled?.cancel()
        scheduled=scope.launch {
            if(!immediate) delay(250)
            try {
                write()
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                session.status=bilingual("自动保存失败，请检查空间并手动备份","Auto-save failed. Check storage and save a backup.")
            }
        }
    }

    suspend fun flush() {
        scheduled?.cancelAndJoin()
        write()
    }

    private suspend fun write() {
        val p=session.project
        val view=JSONObject().put("track",session.index).put("clip",session.selected)
            .put("cursor",session.cursor).put("from",session.range?.start ?: -1)
            .put("to",session.range?.end ?: -1).put("zoom",session.zoom.toDouble()).put("scroll",session.viewStart)
        gate.withLock {
            withContext(Dispatchers.IO) {
                val data=p.json()
                for (key in view.keys()) data.put(key,view.get(key))
                val bytes=data.toString().toByteArray()
                check(bytes.size<=MAX_SESSION_BYTES) { bilingual("工程索引过大，请导出分轨","Workspace index too large. Export stems.") }
                ensureActive()
                val output=file.startWrite()
                try {
                    output.write(bytes)
                    file.finishWrite(output)
                } catch(e:Throwable) {
                    file.failWrite(output)
                    throw e
                }
            }
        }
        failed=false
    }
}
