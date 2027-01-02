package hu.otthon.launcher.core

/**
 * The "Metro" home screen's wall, without Android: which tiles there are, in which group and how
 * large, where each one stands, and where an arrow leads from it.
 *
 * In the settings it is a list of words: `#group`, then the tiles of that group as `id|size`; a
 * tile taken off the wall has a `-` after its size. A tile the settings do not know (an app just
 * made a favourite) goes to the end of its own group; one that is not there now (Home Assistant
 * is off) keeps its place for later.
 *
 * The groups stand in the order of the list. One with a name of its own is `#group=Name`; the
 * ones made by hand have the keys g1, g2, …; `#-group` says that one of the first four was deleted.
 */
object Metro {
    /** Small tiles above each other in a group. */
    const val ROWS = 4
    /** Between two groups, in small tiles. */
    const val GROUP_GAP = 0.3f

    const val APPS = "apps"
    const val NOW = "now"
    const val HOME = "home"
    const val CONTENT = "content"
    val GROUPS = listOf(APPS, NOW, HOME, CONTENT)

    /** The name over a group. */
    fun title(group: String) = when (group) { APPS -> "Apps"; NOW -> "Now"; HOME -> "Home"; CONTENT -> "Content"; else -> "New group" }

    enum class Size(val code: Char, val w: Int, val h: Int) {
        SMALL('s', 1, 1), BANNER('b', 2, 1), MEDIUM('m', 2, 2), WIDE('w', 4, 2);

        fun next() = values()[(ordinal + 1) % values().size]

        companion object { fun of(c: Char?) = values().firstOrNull { it.code == c } }
    }

    data class Tile(val id: String, val size: Size, val hidden: Boolean = false)
    /** [name]: the one it was given; empty: the one it came with. */
    data class Group(val key: String, val tiles: List<Tile>, val name: String = "") {
        val title: String get() = name.ifBlank { title(key) }
    }
    /** A tile that can be on the wall now, and where and how large it is until it is arranged. */
    data class Offer(val id: String, val group: String, val size: Size)
    /** A tile's place: [col] and [row] in its group, [x] from the wall's left edge, all in small tiles. */
    data class Place(val id: String, val group: Int, val size: Size, val col: Int, val row: Int, val x: Float)

    fun read(saved: List<String>, offers: List<Offer>): List<Group> {
        val groups = LinkedHashMap<String, ArrayList<Tile>>()
        val names = HashMap<String, String>()
        val deleted = HashSet<String>()
        fun group(key: String) = groups.getOrPut(key) { ArrayList() }
        val seen = HashSet<String>()
        var into: ArrayList<Tile>? = null
        for (word in saved) {
            if (word.startsWith("#-")) { deleted.add(word.drop(2)); continue }
            if (word.startsWith("#")) {
                val key = word.drop(1).substringBefore('=')
                if (key in GROUPS || MADE.matches(key)) {
                    into = group(key)
                    names[key] = word.substringAfter('=', "").trim()
                }
                continue
            }
            val id = word.substringBeforeLast('|')
            val how = word.substringAfterLast('|', "")
            val size = Size.of(how.firstOrNull()) ?: continue
            if (id.isNotEmpty() && seen.add(id)) (into ?: group(APPS).also { into = it }).add(Tile(id, size, how.endsWith("-")))
        }
        for (g in GROUPS) if (g !in deleted || groups.isEmpty()) group(g)
        for (o in offers) if (seen.add(o.id)) (groups[o.group] ?: groups.values.first()).add(Tile(o.id, o.size))
        return groups.map { Group(it.key, it.value, names[it.key].orEmpty()) }
    }

    private val MADE = Regex("g\\d+")

    fun write(groups: List<Group>): List<String> {
        // one made by hand ends with its last tile
        val kept = groups.filter { it.tiles.isNotEmpty() || it.key in GROUPS }
        return kept.flatMap { g ->
            listOf("#" + g.key + if (g.name.isBlank()) "" else "=" + g.name) + g.tiles.map { it.id + "|" + it.size.code + if (it.hidden) "-" else "" }
        } + GROUPS.filter { k -> kept.none { it.key == k } }.map { "#-$it" }
    }

    // ---------- the groups ----------

    fun of(groups: List<Group>, id: String): Group? = groups.firstOrNull { g -> g.tiles.any { it.id == id } }

    fun rename(groups: List<Group>, key: String, name: String) =
        groups.map { if (it.key == key) it.copy(name = name.trim().take(40).let { n -> if (n == title(key)) "" else n }) else it }

    /** The group that stands before ([by] -1) or after (1) this one on the wall. */
    fun beside(groups: List<Group>, there: Set<String>, key: String, by: Int): Group? {
        val shown = groups.filter { g -> g.key == key || g.tiles.any { !it.hidden && it.id in there } }
        return shown.getOrNull(shown.indexOfFirst { it.key == key } + by)
    }

    /** The group changes places with the one beside it. */
    fun shift(groups: List<Group>, there: Set<String>, key: String, by: Int): List<Group> {
        val other = beside(groups, there, key, by) ?: return groups
        val rest = groups.filter { it.key != key }.toMutableList()
        rest.add(rest.indexOf(other) + if (by > 0) 1 else 0, groups.first { it.key == key })
        return rest
    }

    /** A new group after the one [id] is in, with that tile in it. */
    fun split(groups: List<Group>, id: String, name: String): List<Group> {
        val from = of(groups, id) ?: return groups
        val n = groups.mapNotNull { g -> g.key.takeIf { MADE.matches(it) }?.drop(1)?.toIntOrNull() }.maxOrNull() ?: 0
        return groups.flatMap { g ->
            if (g !== from) listOf(g)
            else listOf(g.copy(tiles = g.tiles.filter { it.id != id }), Group("g${n + 1}", g.tiles.filter { it.id == id }, name.trim().take(40)))
        }
    }

    /** The group goes, its tiles stand in the one before it (the first one's in the one after). */
    fun delete(groups: List<Group>, there: Set<String>, key: String): List<Group> {
        val into = beside(groups, there, key, -1) ?: beside(groups, there, key, 1) ?: return groups
        val gone = groups.first { it.key == key }
        return groups.filter { it !== gone }.map { if (it.key == into.key) it.copy(tiles = it.tiles + gone.tiles) else it }
    }

    /** The places of the tiles that are on the wall: each in the first free spot of its group, column by column. */
    fun places(groups: List<Group>, there: Set<String>): List<Place> {
        val out = ArrayList<Place>()
        var x = 0f
        var n = 0
        for (g in groups) {
            val tiles = g.tiles.filter { !it.hidden && it.id in there }
            if (tiles.isEmpty()) continue
            val taken = HashSet<Int>()
            var wide = 0
            for (t in tiles) {
                var col = 0
                var row = 0
                fun free() = row + t.size.h <= ROWS && (0 until t.size.w).all { c -> (0 until t.size.h).all { r -> (col + c) * ROWS + row + r !in taken } }
                while (!free()) if (++row >= ROWS) { row = 0; col++ }
                for (c in 0 until t.size.w) for (r in 0 until t.size.h) taken.add((col + c) * ROWS + row + r)
                wide = maxOf(wide, col + t.size.w)
                out.add(Place(t.id, n, t.size, col, row, x + col))
            }
            x += wide + GROUP_GAP
            n++
        }
        return out
    }

    enum class Way { LEFT, RIGHT, UP, DOWN }

    /** The tile an arrow leads to from [id]; null at the edge of the wall. */
    fun next(places: List<Place>, id: String, way: Way): String? {
        val a = places.firstOrNull { it.id == id } ?: return null
        val across = way == Way.LEFT || way == Way.RIGHT
        var best: String? = null
        var least = Float.MAX_VALUE
        for (b in places) {
            if (b.id == id) continue
            val far = when (way) {
                Way.RIGHT -> b.x - a.x - a.size.w
                Way.LEFT -> a.x - b.x - b.size.w
                Way.DOWN -> (b.row - a.row - a.size.h).toFloat()
                Way.UP -> (a.row - b.row - b.size.h).toFloat()
            }
            if (far < -0.01f) continue
            // how much it is out of line, and how far its edge is from this one's
            val aside = if (across) apart(a.row.toFloat(), a.size.h, b.row.toFloat(), b.size.h) else apart(a.x, a.size.w, b.x, b.size.w)
            if (!across && aside > 0f) continue
            val edge = Math.abs(if (across) (b.row - a.row).toFloat() else b.x - a.x)
            val cost = far + aside * 4f + edge * 0.3f
            if (cost < least) { least = cost; best = b.id }
        }
        return best
    }

    /** 0 when the two stretches share some of their length. */
    private fun apart(a: Float, al: Int, b: Float, bl: Int): Float {
        val gap = maxOf(b - a - al, a - b - bl)
        return if (gap < -0.01f) 0f else gap + 0.05f
    }

    private fun edit(groups: List<Group>, id: String, how: (Tile) -> Tile) =
        groups.map { g -> g.copy(tiles = g.tiles.map { if (it.id == id) how(it) else it }) }

    fun resize(groups: List<Group>, id: String) = edit(groups, id) { it.copy(size = it.size.next()) }
    fun hide(groups: List<Group>, id: String, hidden: Boolean) = edit(groups, id) { it.copy(hidden = hidden) }

    /** [id] moved one tile that [way]; the same groups when there is nothing there. */
    fun move(groups: List<Group>, there: Set<String>, id: String, way: Way): List<Group> {
        val now = places(groups, there)
        val at = now.firstOrNull { it.id == id } ?: return groups
        val beside = next(now, id, way) ?: return groups
        val from = groups.first { g -> g.tiles.any { it.id == id } }
        val to = groups.first { g -> g.tiles.any { it.id == beside } }
        val tile = from.tiles.first { it.id == id }
        val on = way == Way.RIGHT || way == Way.DOWN
        if (from !== to) {
            // into the next group at the neighbour's place, into the one before after it
            val rest = to.tiles.toMutableList()
            rest.add(rest.indexOfFirst { it.id == beside } + if (on) 0 else 1, tile)
            return groups.map { g -> if (g === from) g.copy(tiles = g.tiles - tile) else if (g === to) g.copy(tiles = rest) else g }
        }
        // past the neighbour; further on while the tile would still stand where it stood
        val rest = from.tiles - tile
        val start = from.tiles.indexOfFirst { it.id == beside }
        val tries = if (on) (start..rest.size).toList() else (start downTo 0).toList()
        for (i in tries) {
            val moved = groups.map { g -> if (g === from) g.copy(tiles = rest.toMutableList().apply { add(i.coerceAtMost(size), tile) }) else g }
            val p = places(moved, there).first { it.id == id }
            if (p.col != at.col || p.row != at.row) return moved
        }
        return groups
    }

    /** A tile's colour: [c], dark enough for white words on it. */
    fun shade(c: Int): Int {
        var k = 1.0
        while (k > 0.1 && light(c, k) > 0.183) k -= 0.03
        fun ch(s: Int) = (((c shr s) and 0xFF) * k).toInt() shl s
        return (0xFF shl 24) or ch(16) or ch(8) or ch(0)
    }

    /** Relative luminance (WCAG) of [c] made [k] times as bright; white reads at 4.5 : 1 up to 0.183. */
    private fun light(c: Int, k: Double): Double {
        fun ch(s: Int): Double {
            val v = ((c shr s) and 0xFF) / 255.0 * k
            return if (v <= 0.04045) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * ch(16) + 0.7152 * ch(8) + 0.0722 * ch(0)
    }
}
