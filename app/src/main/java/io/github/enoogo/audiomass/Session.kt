package io.github.enoogo.audiomass

import audio.tr
import audio.bilingual

import android.app.Application
import android.content.*
import android.media.AudioManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.*
import androidx.lifecycle.*
import audio.*
import java.io.File
import java.util.Locale
import kotlinx.coroutines.*
import kotlin.math.*

fun time(value: Long): String {
    val ms = value/48
    return (ms/60000).toString().padStart(2,'0')+":"+(ms/1000%60).toString().padStart(2,'0')+"."+(ms%1000).toString().padStart(3,'0')
}

class Session(val app: Application) : AndroidViewModel(app) {
    val dir = File(app.filesDir,"sources").apply { mkdirs() }
    var singleClip=false
    val preferences=app.getSharedPreferences("settings",0)
    var dynamicColors by mutableStateOf(preferences.getBoolean("dynamic",false))
    var toolLayout by mutableStateOf(ToolLayout.restore(defaultTools,preferences.getString("tools",null)))
        private set
    fun configure(layout:ToolLayout) {
        toolLayout=layout
        preferences.edit().putString("tools",layout.encode()).apply()
    }

    val metrics=Metrics()
    val analyzer=SpectrumFeed()
    private data class Meters(val levels:FloatArray, val lanes:FloatArray)
    @Volatile private var latest=Meters(FloatArray(2),FloatArray(0))
    val engine: AudioEngine = AndroidEngine(app,dir,analyzer,metrics) { values,lanes ->
        latest=Meters(values,lanes)
    }
    var recording by mutableStateOf(false)
    var recorded by mutableLongStateOf(0)
    var inputPeak by mutableFloatStateOf(0f)
    var recordingWave by mutableStateOf(FloatArray(120))
    var lanePeaks by mutableStateOf(FloatArray(0))
    @Volatile private var livePlan=MixPlan(Project())
    fun monitor(p:Project) {
        if(playing && livePlan.sameTimeline(p))livePlan=MixPlan(p)
    }
    var openEditor by mutableStateOf(false)
    var sharedFile by mutableStateOf<Uri?>(null)
    var shareMime="audio/*"
    var draftRevision by mutableIntStateOf(0)
    var project by mutableStateOf(Project())
        private set
    var index by mutableIntStateOf(0)
    var selected by mutableLongStateOf(-1)
    var clipboard by mutableStateOf<Clip?>(null)
    private val history=History()
    internal fun projectsInMemory()=history.allProjects()+project
    var undoCount by mutableIntStateOf(0)
    var redoCount by mutableIntStateOf(0)
    var zoom by mutableFloatStateOf(1f)
    var viewStart by mutableLongStateOf(0)
    val visible get() = max(1L, (project.duration/zoom.toDouble()).roundToLong())
    fun reserveIds(): Long { seq+=65536; return seq-65535 }
    var cursor by mutableLongStateOf(0)
    var range by mutableStateOf<Span?>(null)
    var loop by mutableStateOf(false)
    var rulerMode by mutableStateOf(Ruler.entries.getOrNull(preferences.getInt("rulerMode",0)) ?: Ruler.CLOCK)
    var channels by mutableStateOf<ChannelReport?>(null)
    var channelMix by mutableStateOf(false)
    var snap by mutableStateOf(preferences.getBoolean("beatSnap",false))
    var zeroSnap by mutableStateOf(preferences.getBoolean("zeroSnap",false))
    var follow by mutableStateOf(preferences.getBoolean("follow",true))
    var rulers by mutableStateOf(preferences.getBoolean("rulers",true))
    var separators by mutableStateOf(preferences.getBoolean("separators",true))
    var laneHeight by mutableIntStateOf(preferences.getInt("laneHeight",100).coerceIn(64,220))
    var timelineDp=360f
    var activePage by mutableStateOf("项目")
    var commandSheet by mutableStateOf("")
    var report by mutableStateOf<Report?>(null)
    var tagEdit by mutableStateOf<TagEdit?>(null)
    internal val recovery=Recovery(this,viewModelScope)
    internal var pendingExport: ExportRequest?=null
    var browserTree by mutableStateOf<Uri?>(null)
    var conversion by mutableStateOf<Uri?>(null)
    var independent=false
    var take by mutableStateOf<Source?>(null)
    var recordDevice by mutableIntStateOf(0)
    var recordStereo by mutableStateOf(false)
    var backing by mutableStateOf(false)
    var cueMessage by mutableStateOf("")
    var monitorGain by mutableFloatStateOf(.6f)
    var compensationMs by mutableIntStateOf(preferences.getInt("compensation",0).coerceIn(0,500))
    var recordGain by mutableFloatStateOf(1f)
    var recordPaused by mutableStateOf(false)
    var recordRoute by mutableStateOf("")
    var compact by mutableStateOf(preferences.getBoolean("compact",false))
    var stereoColors by mutableStateOf(preferences.getBoolean("stereo",true))
    fun saveView() {
        preferences.edit().putBoolean("compact",compact).putBoolean("stereo",stereoColors)
            .putBoolean("follow",follow).putBoolean("rulers",rulers).putBoolean("separators",separators)
            .putInt("rulerMode",rulerMode.ordinal).putBoolean("beatSnap",snap).putInt("laneHeight",laneHeight).apply()
    }
    var levels by mutableStateOf(floatArrayOf(0f,0f))
    fun grid(frame:Long):Long {
        if(!snap)return frame
        val step=RATE*60.0/project.bpm*4/project.beatUnit
        return ((frame/step).roundToLong()*step).roundToLong().coerceAtLeast(0)
    }
    var playing by mutableStateOf(false)
    var busy by mutableStateOf("")
    var status by mutableStateOf("")
    val track get() = project.tracks.getOrNull(index)
    val clip get() = track?.clips?.find { it.id == selected }
    private var player: Job? = null
    private var work: Job? = null
    private var generation=0
    private var seq=System.currentTimeMillis()*1000
    fun id()=++seq
    private val noisy = object: BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            pause()
            if(recording && backing && !independent) recordPaused=true
        }
    }
    init {
        androidx.core.content.ContextCompat.registerReceiver(app,noisy,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
    }
    override fun onCleared() {
        app.unregisterReceiver(noisy)
        super.onCleared()
    }
    fun task(label: String, timeoutMs: Long? = 2*60*60*1000L, action: suspend ()->Unit) {
        if (busy.isNotEmpty()) {
            status=bilingual("请先完成或取消当前操作","Finish or cancel the current operation first")
            return
        }
        pause()
        busy=label
        work=viewModelScope.launch {
            val start=android.os.SystemClock.elapsedRealtime()
            var result=Metrics.Outcome.COMPLETE
            try {
                if (timeoutMs==null) action() else withTimeout(timeoutMs) { action() }
            } catch (e: TimeoutCancellationException) {
                result=Metrics.Outcome.TIMEOUT
                status=bilingual("操作超时，请缩短选区或检查设备","Operation timed out. Check the device or shorten the selection.")
            } catch (e: CancellationException) {
                result=Metrics.Outcome.CANCELLED
                status=tr("操作已取消")
                throw e
            } catch (e: Exception) {
                result=Metrics.Outcome.FAILURE
                status=e.message?.takeIf { it.isNotBlank() } ?: tr("无法完成操作")
            } finally {
                metrics.finish(result,android.os.SystemClock.elapsedRealtime()-start)
                busy=""
            }
        }
    }
    fun cancel() { work?.cancel() }
    fun select(i: Int, clipId: Long?=null) {
        index = i.coerceIn(0,max(0,project.tracks.lastIndex))
        selected=clipId ?: track?.clips?.firstOrNull()?.id ?: -1L
    }
    fun commit(value: Project, remember: Boolean=true) {
        if(playing && livePlan.sameTimeline(value))livePlan=MixPlan(value) else pause()
        if(remember && project!=value) {
            history.push(project)
            undoCount=min(undoCount+1,64)
            redoCount=0
        }
        project=value
        viewStart=viewStart.coerceIn(0,max(0,project.duration-visible))
        cursor=min(cursor,value.duration)
        range=range?.takeIf { it.end<=value.duration }
        select(index,selected.takeIf { clip!=null })
        recovery.schedule()
    }
    fun undo() {
        history.undo(project)?.let { commit(it,false); undoCount--; redoCount++ }
    }
    fun redo() {
        history.redo(project)?.let { commit(it,false); undoCount++; redoCount-- }
    }
    fun reset(value: Project=Project()) {
        commit(value,false)
        history.clear()
        undoCount=0; redoCount=0
        cursor=0; range=null; clipboard=null
        zoom=1f; viewStart=0
        select(0)
    }
    fun update(t: Track) { commit(project.replace(index,t)) }
    fun importShared(items:List<Uri>,append:Boolean=false)=task(tr("导入分享的音频")) {
        require(items.size<=64){bilingual("一次最多导入 64 个文件","Select up to 64 files at a time.")}
        val added=items.mapIndexed { i,uri ->
            busy=bilingual("正在导入 ${i+1} / ${items.size}","Importing ${i+1} of ${items.size}…")
            val source=engine.decode(uri)
            val name=withContext(Dispatchers.IO) {
                runCatching {app.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
                    if(it.moveToFirst())it.getString(0) else null
                }}.getOrNull()
            } ?: bilingual("音频 ${i+1}","Audio ${i+1}")
            Track(name,listOf(Clip(id(),source)))
        }
        val current=track
        if(append && current!=null) {
            var pos=current.clips.maxOfOrNull {it.end} ?: 0L
            val more=added.map { t->t.clips.single().copy(name=t.name,start=pos).also { pos=it.end } }
            update(current.copy(clips=current.clips+more))
            select(index,more.first().id)
            cursor=more.first().start
        } else {
            val i=project.tracks.size
            commit(project.copy(tracks=project.tracks+added))
            select(i);cursor=0
        }
        range=null;openEditor=true
    }
    fun openAudio(uri: Uri, append: Boolean, done: ()->Unit) = task(tr("正在解码")) {
        val source=engine.decode(uri)
        val name=withContext(Dispatchers.IO) {
            runCatching { app.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            } }.getOrNull() ?: bilingual("音频 ${project.tracks.size+1}","Audio ${project.tracks.size+1}")
        }
        val clip=Clip(id(),source,if(append) track?.clips?.maxOfOrNull { it.end } ?: 0 else 0,name=name)
        if (append && track!=null) {
            update(track!!.copy(clips=track!!.clips+clip))
            select(index,clip.id)
        } else {
            commit(project.copy(tracks=project.tracks+Track(name,listOf(clip))))
            select(project.tracks.lastIndex)
        }
        range=null
        cursor=clip.start
        status=bilingual("已导入 $name","Imported $name")
        done()
    }
    fun pause() { generation++; player?.cancel(); playing=false }
    fun seek(frame: Long) {
        val wasPlaying=playing
        pause()
        cursor=frame.coerceIn(0,project.duration)
        if(wasPlaying) toggle()
    }
    fun toggle() {
        if(playing) { pause(); return }
        if (project.duration<=0 || busy.isNotEmpty()) return
        val span=range ?: Span(0,project.duration)
        val begin=if (cursor in span.start until span.end && !loop) cursor else span.start
        val token=++generation
        val snapshot=project
        livePlan=MixPlan(snapshot)
        val old=player
        playing=true
        player=viewModelScope.launch {
            try {
                old?.join()
                val positions=kotlinx.coroutines.channels.Channel<Long>(kotlinx.coroutines.channels.Channel.CONFLATED)
                val display=launch {
                    for (frame in positions) {
                        if(token==generation) {
                            val sample=latest
                            levels=sample.levels
                            lanePeaks=sample.lanes
                            cursor=frame
                            if(follow && frame !in viewStart until viewStart+visible) {
                                viewStart=(frame-visible/5).coerceIn(0,max(0L,project.duration-visible))
                            }
                        }
                    }
                }
                try {
                    engine.play(snapshot,Span(begin,span.end),loop,{livePlan}) { positions.trySend(it) }
                } finally {
                    positions.close()
                    display.cancel()
                }
                if(token==generation) cursor=span.start
            } catch (_: CancellationException) {
            } catch(e: Exception) { status=e.message ?: tr("播放失败") }
            finally { if(token==generation) playing=false }
        }
    }
}
