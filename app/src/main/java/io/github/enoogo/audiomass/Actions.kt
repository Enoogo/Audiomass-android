package io.github.enoogo.audiomass

import audio.tr
import audio.bilingual

import audio.*
import java.io.File
import kotlin.math.*
import org.json.*
import kotlinx.coroutines.*

fun Session.guard(block: ()->Unit) {
    try { block() } catch (e: Exception) { status=e.message ?: tr("无法完成编辑") }
}
fun Session.piece(): Clip {
    val c=clip ?: error(tr("请先选择片段"))
    val span=range ?: return c
    val x=c.overlap(span) ?: error(tr("选区未覆盖所选片段"))
    return c.slice(x.start,x.end)
}
fun Session.editClip(change: (Clip)->Clip) {
    val t=track ?: error(tr("请先选择轨道"))
    val c=clip ?: error(tr("请先选择片段"))
    val new=change(c)
    update(t.copy(clips=t.clips.map { if(it.id==c.id)new else it }))
    select(index,new.id)
}
fun Session.command(name: String) = guard {
    val t=track ?: error(tr("请先选择轨道"))
    when(name) {
        "分割" -> {
            val key=id()
            update(t.split(selected,cursor,key)); select(index,key)
        }
        "复制","剪切","删除" -> {
            val part=piece()
            if(name!="删除") { clipboard=part; status=bilingual("已复制 ${time(part.length)}","Copied ${time(part.length)}") }
            if(name!="复制") {
                val cut=t.copy(clips=listOf(clip!!)).remove(Span(part.start,part.end),false,::id)
                val others=t.clips.filter { it.id!=selected }
                val rest=if (name=="剪切") others.map {
                    if(it.start>=part.end)it.copy(start=it.start-part.length) else it
                } else others
                val parts=cut.clips.map { if(name=="剪切" && it.start>=part.end)it.copy(start=it.start-part.length) else it }
                update(t.copy(clips=(rest+parts).sortedBy { it.start }))
                cursor=min(part.start,project.duration)
            }
        }
        "保留选区" -> {
            require(range!=null) { tr("请先设置选区") }
            val part=piece()
            editClip { part.copy(start=it.start) }
            cursor=clip!!.start
        }
        "粘贴" -> {
            val p=clipboard ?: error(tr("剪贴板为空"))
            val where=cursor
            update(t.insert(where,p.length,p,::id))
            select(index,track!!.clips.first { it.start==where }.id)
        }
        "插入静音" -> update(t.insert(cursor,RATE.toLong(),null,::id))
        "移到指针" -> editClip { it.copy(start=cursor) }
        "复制片段" -> {
            val c=piece().copy(id=id(),start=clip!!.end)
            update(t.copy(clips=t.clips+c)); select(index,c.id)
        }
        "交叉淡化" -> update(t.crossfade(selected))
        "加标记" -> commit(project.copy(markers=project.markers+Marker(cursor,bilingual("标记 ${project.markers.size+1}","Marker ${project.markers.size+1}"))))
        "上移","下移" -> {
            val to=index+if(name=="上移") -1 else 1
            require(to in project.tracks.indices) { tr("已到边界") }
            val key=selected
            commit(project.copy(tracks=project.tracks.toMutableList().apply { add(to,removeAt(index)) }))
            select(to,key)
        }
        "删除轨道" -> {
            commit(project.copy(tracks=project.tracks.filterIndexed { i,_ -> i!=index }))
            select(index)
        }
    }
    range=null
}
fun Session.transform(factor: Float, anchor: Float=0.5f, shift: Float=0f) {
    val old=visible
    zoom=(zoom*factor).coerceIn(1f, max(1f,min(8192f,project.duration/48f)))
    viewStart=(viewStart+(old-visible).toDouble()*anchor-visible.toDouble()*shift).roundToLong()
        .coerceIn(0,max(0L,project.duration-visible))
}
fun Session.snapZero() {
    val c=clip ?: run { status=tr("请先选择片段");return }
    val selection=range
    if (selection==null && cursor !in c.start until c.end) { status=tr("指针不在片段上");return }
    val center=cursor
    task(tr("查找过零点")) {
        val result=withContext(Dispatchers.IO) {
            DiskReader(dir).use { reader ->
                val snapped=selection?.let { reader.snapSelection(c,it) }
                (snapped?.start ?: reader.zeroCrossing(c,center)) to snapped
            }
        }
        cursor=result.first
        range=result.second
    }
}

internal fun Project.json(): JSONObject {
    val data=JSONObject().put("version",1).put("master",master.toDouble())
    val ts=JSONArray()
    for(t in tracks) {
        val cs=JSONArray()
        for(c in t.clips) cs.put(JSONArray(listOf(c.id,c.source.id,c.source.length,c.start,c.offset,c.length,c.fadeIn,c.fadeOut,c.gain,c.name,c.crossTo)))
        ts.put(JSONObject().put("name",t.name).put("volume",t.volume.toDouble()).put("pan",t.pan.toDouble())
            .put("mute",t.mute).put("solo",t.solo).put("arm",t.armed).put("clips",cs).put("height",t.height.toDouble()))
    }
    return data.put("tracks",ts).put("bpm",bpm.toDouble()).put("beats",beats).put("unit",beatUnit)
        .put("markers",JSONArray(markers.map { JSONArray(listOf(it.frame,it.name,it.color,it.loop)) }))
}
val Session.drafts get()=File(app.filesDir,"drafts").apply { mkdirs() }
fun Session.saveDraft(title: String,kind: DraftKind=DraftKind.PROJECT) = task(tr("保存草稿")) {
    val snapshot=project
    val output=when(kind) {
        DraftKind.PROJECT -> snapshot
        DraftKind.TRACK -> {
            val t=checkNotNull(track) { tr("请先选择轨道") }.copy(mute=false,solo=false,armed=false)
            val end=t.clips.maxOfOrNull {it.end} ?: error(tr("请先选择片段"))
            snapshot.copy(tracks=listOf(t),markers=snapshot.markers.filter { it.frame<=end },view=ViewState())
        }
        DraftKind.SELECTION,DraftKind.CLIPBOARD -> {
            val fromClipboard=kind==DraftKind.CLIPBOARD
            val item=if(fromClipboard) checkNotNull(clipboard) {tr("剪贴板为空")} else null
            val material=if(item!=null)Project(listOf(Track("",listOf(item.copy(start=0))))) else snapshot
            val span=if(item!=null)Span(0,item.length) else checkNotNull(range) {tr("请先设置选区")}
            val source=withContext(Dispatchers.IO) {
                val job=coroutineContext.job
                material.mixRange(dir,span){job.ensureActive()}
            }
            val newTrack=Track(title.ifBlank {tr("我的工程")},listOf(Clip(id(),source)))
            snapshot.copy(tracks=listOf(newTrack),markers=material.markersIn(span),master=1f,view=ViewState())
        }
    }
    writeDraft(title,output)
}

suspend fun Session.writeDraft(title:String,p:Project) {
    val safe=title.trim().replace(Regex("[^a-zA-Z0-9一-龥 _-]"),"_").take(50).ifBlank { tr("工程") }
    withContext(Dispatchers.IO) {
        val file=File(drafts,"$safe-${System.currentTimeMillis()}.json")
        val tmp=File(drafts,"draft.tmp")
        try {
            val bytes=p.json().toString().toByteArray()
            require(bytes.size<=MAX_SESSION_BYTES) { tr("保存失败") }
            tmp.writeBytes(bytes)
            ensureActive()
            check(tmp.renameTo(file)) { tr("保存失败") }
        } finally { tmp.delete() }
    }
    draftRevision++
    status=tr("草稿已保存")
}
internal fun Session.parseProject(data: JSONObject): Project {
        require(data.getInt("version")==1)
        val tracks=data.getJSONArray("tracks")
        val marks=data.getJSONArray("markers")
        require(tracks.length()<=4096 && marks.length()<=65536)
        return Project(List(tracks.length()) { i ->
            val t=tracks.getJSONObject(i)
            val cs=t.getJSONArray("clips")
            Track(t.getString("name"),List(cs.length()) { j ->
                val c=cs.getJSONArray(j)
                val source=Source(c.getString(1),c.getLong(2))
                require(source.id=="silence" || File(dir,source.id+".pcm").length()==source.length*8) { tr("素材缺失") }
                Clip(c.getLong(0),source,c.getLong(3),c.getLong(4),c.getLong(5),c.getLong(6),c.getLong(7),c.getDouble(8).toFloat(),c.optString(9,""),c.optLong(10,0))
            },t.getDouble("volume").toFloat(),t.getDouble("pan").toFloat(),t.getBoolean("mute"),t.getBoolean("solo"),t.getBoolean("arm"),t.optDouble("height",1.0).toFloat())
        },data.getDouble("master").toFloat(),List(marks.length()) {
            val m=marks.getJSONArray(it)
            Marker(m.getLong(0),m.getString(1),m.optString(2,"#EE9B48"),m.optBoolean(3,false))
        },data.optDouble("bpm",120.0).toFloat(),data.optInt("beats",4),data.optInt("unit",4))
}

fun Session.restoreDraft(file: File) = task(tr("打开草稿")) {
    val loaded=withContext(Dispatchers.IO) {
        require(file.length()<=MAX_SESSION_BYTES) { tr("无法完成操作") }
        parseProject(JSONObject(file.readText()))
    }
    commit(loaded); select(0); range=null; cursor=0; zoom=1f; viewStart=0
    status=tr("已打开草稿，可撤销恢复原工程")
}
