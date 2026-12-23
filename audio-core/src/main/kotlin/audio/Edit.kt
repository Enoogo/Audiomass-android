package audio

import kotlin.math.*

fun Clip.overlap(span: Span): Span? {
    val a=max(start,span.start)
    val b=min(end,span.end)
    return if(a<b) Span(a,b) else null
}

fun Track.split(id: Long, at: Long, next: Long): Track {
    val c=clips.first { it.id==id }
    require(at>c.start && at<c.end) { tr("请将指针移到片段内部") }
    return copy(clips=clips.flatMap {
        if(it.id!=id) listOf(it) else listOf(c.slice(c.start,at),c.slice(at,c.end,next))
    })
}

// Ripple edits preserve any part of another overlapping clip outside the removed interval.
fun Track.remove(span: Span, ripple: Boolean, next: ()->Long): Track {
    val result=mutableListOf<Clip>()
    for(c in clips) {
        val part=c.overlap(span)
        val shift=if(ripple) span.length else 0
        if(part==null) {
            result+=if(c.start>=span.end) c.copy(start=c.start-shift) else c
            continue
        }
        if(c.start<part.start) result+=c.slice(c.start,part.start)
        if(part.end<c.end) result+=c.slice(part.end,c.end,next()).copy(start=part.end-shift)
    }
    return copy(clips=result)
}

fun Track.insert(at: Long, length: Long, item: Clip?, next: ()->Long): Track {
    require(at>=0 && length>0)
    val result=mutableListOf<Clip>()
    for (c in clips) when {
        c.start>=at -> result+=c.copy(start=Math.addExact(c.start,length))
        c.end<=at -> result+=c
        else -> {
            result+=c.slice(c.start,at)
            result+=c.slice(at,c.end,next()).copy(start=at+length)
        }
    }
    if(item!=null) result+=item.copy(start=at,id=next())
    return copy(clips=result.sortedBy { it.start })
}

fun Track.crossfade(id: Long): Track {
    val c=clips.first { it.id==id }
    val other=clips.firstOrNull { it.id!=id && it.start<c.end && it.end>c.start &&
        ((it.start<c.start && it.end<c.end) || (it.start>c.start && it.end>c.end)) }
        ?: error(tr("同轨两个片段需部分重叠"))
    val first=if(c.start<other.start)c else other
    val last=if(first==c)other else c
    val overlap=first.end-last.start
    require(overlap>=2) { tr("重叠过短") }
    return copy(clips=clips.map { when(it.id) {
        first.id -> if(first.crossTo==last.id) it.copy(fadeOut=0,crossTo=0) else it.copy(fadeOut=overlap-1,crossTo=last.id)
        last.id -> it.copy(fadeIn=if(first.crossTo==last.id) 0 else overlap-1)
        else -> it
    } })
}

class History(private val limit: Int=64) {
    private val previous=ArrayDeque<Project>()
    private val later=ArrayDeque<Project>()
    fun push(p: Project) {
        if(previous.size==limit) previous.removeFirst()
        previous.addLast(p); later.clear()
    }
    fun undo(p: Project): Project? = previous.removeLastOrNull()?.also { later.addLast(p) }
    fun redo(p: Project): Project? = later.removeLastOrNull()?.also { previous.addLast(p) }
    fun allProjects()=previous.toList()+later
    fun clear() { previous.clear(); later.clear() }
}
