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
    val analyzer=SpectrumFeed()
    val engine: AudioEngine = AndroidEngine(app,dir,analyzer) { values,lanes ->
        viewModelScope.launch(Dispatchers.Main.immediate) { levels=values;lanePeaks=lanes }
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
    var undoCount by mutableIntStateOf(0)
    var redoCount by mutableIntStateOf(0)
    var zoom by mutableFloatStateOf(1f)
    var viewStart by mutableLongStateOf(0)
    val visible get() = max(1L, (project.duration/zoom.toDouble()).roundToLong())
    fun reserveIds(): Long { seq+=65536; return seq-65535 }
    var cursor by mutableLongStateOf(0)
    var range by mutableStateOf<Span?>(null)
    var loop by mutableStateOf(false)
    var snap by mutableStateOf(false)
    var follow by mutableStateOf(true)
    var rulers by mutableStateOf(true)
    var separators by mutableStateOf(true)
    var laneHeight by mutableIntStateOf(100)
    var timelineDp=360f
    var activePage by mutableStateOf("项目")
    var commandSheet by mutableStateOf("")
    var report by mutableStateOf<Report?>(null)
    var tagEdit by mutableStateOf<TagEdit?>(null)
    var pendingExport=Spec()
    var browserTree by mutableStateOf<Uri?>(null)
    var conversion by mutableStateOf<Uri?>(null)
    var independent=false
    var take by mutableStateOf<Source?>(null)
    var recordDevice by mutableIntStateOf(0)
    var recordStereo by mutableStateOf(false)
    var recordGain by mutableFloatStateOf(1f)
    var recordPaused by mutableStateOf(false)
    var recordRoute by mutableStateOf("")
    var compact by mutableStateOf(false)
    var stereoColors by mutableStateOf(true)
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
        override fun onReceive(context: Context?, intent: Intent?) { pause() }
    }
    init {
        androidx.core.content.ContextCompat.registerReceiver(app,noisy,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
    }
    override fun onCleared() {
        app.unregisterReceiver(noisy)
        super.onCleared()
    }
    fun task(label: String, action: suspend ()->Unit) {
        if (busy.isNotEmpty()) return
        pause()
        busy=label
        work=viewModelScope.launch {
            try { action() }
            catch (e: CancellationException) { status=tr("操作已取消") }
            catch (e: Exception) { status=e.message ?: tr("无法完成操作") }
            finally { busy="" }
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
                engine.play(snapshot,Span(begin,span.end),loop,{livePlan}) { frame ->
                    viewModelScope.launch(Dispatchers.Main.immediate) {
                        if(token==generation) {
                            cursor=frame
                            if(follow && frame !in viewStart until viewStart+visible) {
                                viewStart=(frame-visible/5).coerceIn(0,max(0L,project.duration-visible))
                            }
                        }
                    }
                }
                if(token==generation) cursor=span.start
            } catch (_: CancellationException) {
            } catch(e: Exception) { status=e.message ?: tr("播放失败") }
            finally { if(token==generation) playing=false }
        }
    }
}
