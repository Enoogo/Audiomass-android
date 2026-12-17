package audio

import org.junit.Assert.*
import org.junit.Test

class EditTest {
    val clip=Clip(1,Source("a",200),10,20,100)
    val track=Track("A",listOf(clip))
    @Test fun splitPreservesOffsets() {
        val parts=track.split(1,35,2).clips
        assertEquals(25L,parts.first().length)
        assertEquals(45L,parts.last().offset)
        assertEquals(110L,parts.last().end)
    }
    @Test fun cutAndPaste() {
        var seq=10L
        val cut=track.remove(Span(40,60),true) { seq++ }
        assertEquals(90L,cut.clips.last().end)
        val pasted=cut.insert(40,20,clip.slice(40,60)) { seq++ }
        assertEquals(listOf(20L,50L,70L),pasted.clips.map { it.offset })
        assertEquals(110L,pasted.clips.last().end)
    }
    @Test fun silence() {
        val t=track.insert(35,100,null) { 5 }
        assertEquals(135L,t.clips.last().start)
        assertEquals(45L,t.clips.last().offset)
    }
    @Test fun complementaryFades() {
        val t=track.copy(clips=listOf(clip,clip.copy(id=2,start=90))).crossfade(1)
        for(i in 0L..19) assertEquals(1f,t.clips[0].level(80+i)+t.clips[1].level(i),0.00001f)
    }
    @Test fun historyBranch() {
        val h=History()
        val a=Project()
        val b=Project(listOf(track))
        h.push(a)
        assertEquals(a,h.undo(b))
        assertEquals(b,h.redo(a))
        h.undo(b); h.push(a)
        assertNull(h.redo(b))
    }
    @Test(expected=IllegalArgumentException::class) fun splitAtEnd() { track.split(1,110,2) }
    @Test(expected=IllegalArgumentException::class) fun onlyOneArmed() {
        Project(listOf(track.copy(armed=true),track.copy(armed=true)))
    }
}
