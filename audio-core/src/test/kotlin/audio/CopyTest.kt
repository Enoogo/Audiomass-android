package audio

import org.junit.Test
import org.junit.Assert.*

class CopyTest {
    @Test fun languageSwitchPreservesEffectIds() {
        val ids=Effect.entries.map { it.name }
        try {
            Copy.english=true
            val han=Regex("[一-龥]")
            assertTrue(Copy.translations.values.all { it.isNotBlank() && !han.containsMatchIn(it) })
            assertEquals("Change tempo",Effect.STRETCH.title)
            assertEquals("Change speed & pitch",Effect.SPEED.title)
            assertTrue(Effect.entries.all { !han.containsMatchIn(it.title + it.unit) })
            assertEquals(Effect.entries.size,Effect.entries.map {it.title}.distinct().size)
            assertTrue(tagNames.values.all { !han.containsMatchIn(tr(it)) })
            assertEquals("Move to playhead",tr("移到指针"))
            Copy.english=false
            assertEquals("保调变速",Effect.STRETCH.title)
            assertEquals(ids,Effect.entries.map {it.name})
        } finally { Copy.english=false }
    }
}
