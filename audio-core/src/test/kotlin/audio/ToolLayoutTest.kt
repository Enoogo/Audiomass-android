package audio

import org.junit.Assert.*
import org.junit.Test

class ToolLayoutTest {
    private val defaults = listOf(listOf("edit","mix"),listOf("copy","cut"),listOf("fx-pitch"))
    @Test fun promoteDemoteAndReorder() {
        val layout = ToolLayout.restore(defaults,null)
            .place("fx-pitch",1,0).place("mix",3).place("cut",2,0)
        assertEquals(listOf("fx-pitch","edit"),layout[1])
        assertEquals(listOf("cut","copy"),layout[2])
        assertEquals(3,layout.level("mix"))
        assertEquals(layout.encode(),ToolLayout.restore(defaults,layout.encode()).encode())
    }
    @Test fun surviveStaleIdsDuplicatesAndNewFeatures() {
        val layout = ToolLayout.restore(defaults,"deleted,cut|cut,mix,unknown|edit")
        assertEquals("cut|mix,copy|edit,fx-pitch",layout.encode())
        assertEquals("edit,mix|copy,cut|fx-pitch",ToolLayout.restore(defaults,"bad").encode())
        assertThrows(IllegalArgumentException::class.java) { layout.place("deleted",1) }
    }
}
