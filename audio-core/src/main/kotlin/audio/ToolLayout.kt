package audio

/** Stable IDs are distinct from translated captions. Reload also picks up commands
 * introduced by a newer release, without resetting the user's existing order. */
class ToolLayout private constructor(private val rows: List<List<String>>) {
    operator fun get(level: Int): List<String> = rows[level-1]
    fun level(id: String): Int = rows.indexOfFirst { id in it }+1

    fun place(id: String, level: Int, position: Int = Int.MAX_VALUE): ToolLayout {
        require(level in 1..3 && level(id)>0)
        return ToolLayout(rows.mapIndexed { i,row ->
            val next = row-id
            if (level==i+1) next.toMutableList().apply { add(position.coerceIn(0,size),id) }
            else next
        })
    }

    fun encode(): String = rows.joinToString("|") { it.joinToString(",") }

    companion object {
        fun restore(defaults: List<List<String>>, encoded: String?): ToolLayout {
            require(defaults.size==3)
            val known = defaults.flatten().toSet()
            require(known.size==defaults.sumOf { it.size } && known.all { it.isNotEmpty() && ',' !in it && '|' !in it })
            val saved = encoded?.takeIf { it.length<=32768 }?.split('|')?.takeIf { it.size==3 }
            val seen = mutableSetOf<String>()
            val rows = List(3) { i ->
                saved?.get(i)?.split(',').orEmpty().filter { it in known && seen.add(it) }.toMutableList()
            }
            defaults.forEachIndexed { i,ids -> rows[i].addAll(ids.filter { seen.add(it) }) }
            return ToolLayout(rows)
        }
    }
}
