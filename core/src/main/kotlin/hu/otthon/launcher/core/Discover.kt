package hu.otthon.launcher.core

import java.text.Collator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * The whole music library as a picture: where every album stands in the river of years and in the
 * sky of genres, and where an arrow of the remote leads from it. Only numbers here; the drawing is
 * in the app (package music).
 */

/** An album in few words. [genre] may be empty, [year] 0: not known. */
class MapAlbum(val id: Int, val title: String, val artist: String, val art: String, val genre: String, val year: Int)

/** All albums, and the ids of those heard lately, the last one first. */
class LibraryMap(val albums: List<MapAlbum>, val heard: List<Int>)

enum class Way(val dx: Int, val dy: Int) { LEFT(-1, 0), RIGHT(1, 0), UP(0, -1), DOWN(0, 1) }

object Discover {
    /** A number between 0 and 1 that is always the same for [n]. */
    fun noise(n: Int): Float { val v = sin(n * 127.1f + 11.7f) * 43758.547f; return v - floor(v) }

    /** The largest [most] genres (the rest together as [other]), the largest first. */
    fun genres(albums: List<MapAlbum>, most: Int, other: String, none: String): List<Pair<String, List<MapAlbum>>> {
        val by = albums.groupBy { it.genre }.entries
            .sortedWith(compareByDescending<Map.Entry<String, List<MapAlbum>>> { it.value.size }.thenBy { it.key })
            .map { (g, all) -> g.ifEmpty { none } to all }
        return if (by.size <= most) by else (by.take(most - 1) + (other to by.drop(most - 1).flatMap { it.second })).sortedByDescending { it.second.size }
    }

    /**
     * Where [way] leads from ([x], [y]): the nearest of [count] places on that side, those straight
     * ahead before those aside; -1: there is none.
     */
    inline fun nearest(count: Int, x: Float, y: Float, way: Way, px: (Int) -> Float, py: (Int) -> Float): Int {
        var best = -1
        var least = Float.MAX_VALUE
        for (i in 0 until count) {
            val dx = px(i) - x
            val dy = py(i) - y
            val ahead = dx * way.dx + dy * way.dy
            val aside = abs(dx * way.dy) + abs(dy * way.dx)
            if (ahead <= .01f || aside > ahead * 1.8f) continue
            val far = ahead + aside * 1.6f
            if (far < least) { least = far; best = i }
        }
        return best
    }

    /** By artist as they are filed ("The Beatles" under B), then by year. */
    fun byArtist(albums: List<MapAlbum>): List<MapAlbum> = byName(albums) { it.artist }

    fun byName(albums: List<MapAlbum>, name: (MapAlbum) -> String): List<MapAlbum> {
        val c = Collator.getInstance(Lang.locale).apply { strength = Collator.SECONDARY }
        val keys = albums.associate { it.id to c.getCollationKey(filed(name(it))) }
        return albums.sortedWith(Comparator<MapAlbum> { a, b -> keys[a.id]!!.compareTo(keys[b.id]!!) }.thenBy { it.year }.thenBy { it.title })
    }

    fun filed(name: String): String = name.trim().replace(Regex("^(the|a|az) (?=.)", RegexOption.IGNORE_CASE), "")

    /** The letter an artist is filed under. */
    fun letter(artist: String): String = filed(artist).firstOrNull()?.uppercaseChar()?.let { if (it.isLetter()) "$it" else "#" } ?: "#"
}

/**
 * The library as a river: time runs from left to right, every genre is a current, wide where there
 * is much of it, and the albums float in the current of their genre at their year. The albums of a
 * year stand in columns; one unit is the distance of two columns, and across one album's room.
 */
class River(library: List<MapAlbum>, other: String, none: String, currents: Int = 8) {
    class Current(val name: String, /** Its place among the genres by size: its colour. */ val rank: Int)
    /** Where a year stands; the year 0 is for the albums without one. */
    class Year(val year: Int, val from: Float, val to: Float)

    /** From above to below. */
    val currents: List<Current>
    val albums: List<MapAlbum>
    /** The place of every album, and its current. */
    val x: FloatArray
    val y: FloatArray
    val current: IntArray
    val years: List<Year>
    val length: Float
    /** The river's greatest width. */
    val width: Float

    /** The columns, with one that is empty before and after them, and how wide each current is there. */
    private val at: FloatArray
    private val size: Array<FloatArray>

    init {
        val ranked = Discover.genres(library, currents, other, none)
        // the largest in the middle, the small ones at the banks
        val order = ArrayList<Int>()
        for (k in ranked.indices) if (k % 2 == 0) order.add(k) else order.add(0, k)
        this.currents = order.map { Current(ranked[it].first, it) }
        val streamOf = HashMap<Int, Int>()
        order.forEachIndexed { n, k -> for (a in ranked[k].second) streamOf[a.id] = n }

        val per = if (library.size > 900) 4 else 3
        val placed = ArrayList<MapAlbum>()
        val cols = ArrayList<List<MapAlbum>>()
        val places = ArrayList<Float>()
        val marks = ArrayList<Year>()
        var at = 0f
        var before = 0
        for ((year, all) in library.groupBy { it.year.coerceAtLeast(0) }.toSortedMap()) {
            // years without an album take a little room, so that time can be felt
            if (marks.isNotEmpty()) at += .3f + if (before > 0) min(1.2f, (year - before - 1) * .16f) else .6f
            before = year
            // each genre is spread evenly over its year, then cut into columns
            val mixed = all.groupBy { streamOf[it.id]!! }.flatMap { (s, own) ->
                own.sortedWith(compareBy({ it.artist }, { it.title })).mapIndexed { i, a -> Triple((i + .5f) / own.size, s, a) }
            }.sortedWith(compareBy({ it.first }, { it.second })).map { it.third }
            val from = at
            val many = ceil(mixed.size / per.toFloat()).toInt()
            for (c in 0 until many) {
                cols.add(mixed.subList(c * mixed.size / many, (c + 1) * mixed.size / many).sortedBy { streamOf[it.id] })
                places.add(at + .5f)
                at += 1f
            }
            marks.add(Year(year, from, at))
        }
        years = marks
        length = at

        val n = cols.size
        this.at = FloatArray(n + 2) { if (it == 0) -2.5f else if (it > n) at + 2.5f else places[it - 1] }
        val held = Array(n + 2) { c -> IntArray(order.size).also { h -> if (c in 1..n) for (a in cols[c - 1]) h[streamOf[a.id]!!]++ } }
        size = Array(n + 2) { c ->
            FloatArray(order.size) { k ->
                val beside = (if (c > 0) held[c - 1][k] else 0) + (if (c <= n) held[c + 1][k] else 0)
                .1f + max(held[c][k] * .95f, held[c][k] * .6f + beside * .2f)
            }
        }
        width = max(1f, size.maxOf { it.sum() })

        val total = cols.sumOf { it.size }
        x = FloatArray(total); y = FloatArray(total); current = IntArray(total)
        for ((c, col) in cols.withIndex()) {
            val s = size[c + 1]
            var top = -s.sum() / 2
            for (k in order.indices) {
                val own = col.filter { streamOf[it.id] == k }
                own.forEachIndexed { j, a ->
                    val i = placed.size
                    placed.add(a)
                    // a little out of line, as things float
                    x[i] = this.at[c + 1] + (Discover.noise(a.id) - .5f) * .16f
                    y[i] = top + s[k] * (j + .5f) / own.size
                    current[i] = k
                }
                top += s[k]
            }
        }
        albums = placed
    }

    fun indexOf(id: Int): Int = albums.indexOfFirst { it.id == id }

    /** The upper edge of every current at [px], and the lower one of the last: from above, the river's middle at 0. */
    fun edges(px: Float, out: FloatArray) {
        var hi = at.binarySearch(px)
        if (hi < 0) hi = -hi - 1
        hi = hi.coerceIn(1, at.size - 1)
        val f = ((px - at[hi - 1]) / (at[hi] - at[hi - 1])).coerceIn(0f, 1f)
        val s = f * f * (3 - 2 * f)
        var sum = 0f
        for (k in currents.indices) { out[k + 1] = size[hi - 1][k] * (1 - s) + size[hi][k] * s; sum += out[k + 1] }
        out[0] = -sum / 2
        for (k in currents.indices) out[k + 1] += out[k]
    }

    /** Where an arrow leads; -1: nowhere. Up and down stay near the same time. */
    fun step(from: Int, way: Way): Int {
        if (from !in albums.indices) return -1
        if (way == Way.UP || way == Way.DOWN) {
            var best = -1
            var least = Float.MAX_VALUE
            for (i in around(from, 1.6f)) {
                val ahead = (y[i] - y[from]) * way.dy
                if (ahead < .3f) continue
                val far = ahead + abs(x[i] - x[from]) * 1.3f
                if (far < least) { least = far; best = i }
            }
            return best
        }
        // the next column on that side, there the one at about the same height
        var best = -1
        var least = Float.MAX_VALUE
        for (i in around(from, 4.5f)) {
            val ahead = (x[i] - x[from]) * way.dx
            if (ahead < .5f) continue
            val far = ahead * 3 + abs(y[i] - y[from])
            if (far < least) { least = far; best = i }
        }
        return best
    }

    /** The first album of the year before or after; the same album when there is none. */
    fun yearFrom(from: Int, by: Int): Int {
        val now = years.indexOfFirst { x[from] >= it.from && x[from] < it.to }
        if (now < 0) return from
        val to = (now + by).coerceIn(0, years.size - 1)
        if (to == now) return from
        return albums.indices.first { x[it] >= years[to].from && x[it] < years[to].to }
    }

    /** Those within [far] of an album: they stand in the order of time. */
    private fun around(from: Int, far: Float): IntRange {
        var a = from
        var b = from
        while (a > 0 && x[a - 1] > x[from] - far) a--
        while (b < albums.size - 1 && x[b + 1] < x[from] + far) b++
        return a..b
    }
}

/**
 * The library as a sky, as Magnus Brio draws it: a genre is a constellation, an album is a star.
 * The same library always makes the same sky.
 */
class Sky(library: LibraryMap, other: String, none: String, most: Int = 24) {
    /** [from] until [to]: its stars. */
    class Constellation(val name: String, val from: Int, val to: Int, val x: Float, val y: Float, val r: Float, val top: Float, val rank: Int)

    val albums: List<MapAlbum>
    val x: FloatArray
    val y: FloatArray
    /** For each star the earlier one it is joined to, -1 for the first of a constellation. */
    val links: IntArray
    val genres: List<Constellation>
    /** What was heard lately, the oldest first. */
    val heard: List<Int>
    val left: Float
    val top: Float
    val right: Float
    val bottom: Float

    init {
        val all = ArrayList<MapAlbum>()
        val n = library.albums.size
        x = FloatArray(n); y = FloatArray(n); links = IntArray(n)
        val made = ArrayList<Constellation>()
        val step = max(20f, sqrt(n.toFloat()) * APART * .03f)
        for ((k, g) in Discover.genres(library.albums, most, other, none).withIndex()) {
            val (name, own) = g
            val r = APART * sqrt(own.size.toFloat()) + 95f
            // the largest in the middle, each next one at the first free place of a spiral around it
            var cx = 0f
            var cy = 0f
            var t = 0f
            while (made.any { hypot(it.x - cx, it.y - cy) < it.r + r }) { t += .3f; val s = step * t / 3f; cx = cos(t + k) * s * 1.5f; cy = sin(t + k) * s * .8f }
            val from = all.size
            for ((i, a) in own.withIndex()) {
                val loose = if (i == 0) 0f else 24f
                val far = APART * sqrt(i.toFloat())
                val turn = i * GOLDEN + k
                x[from + i] = cx + cos(turn) * far + (Discover.noise(a.id) - .5f) * 2 * loose
                y[from + i] = cy + sin(turn) * far + (Discover.noise(a.id + 5000) - .5f) * 2 * loose
                all.add(a)
                // joined to the nearest one before it; in this spiral that is one of a few
                links[from + i] = (if (i < 40) (0 until i).toList() else NEIGHBOURS.map { i - it }.filter { it >= 0 })
                    .minByOrNull { hypot(x[from + it] - x[from + i], y[from + it] - y[from + i]) }?.let { from + it } ?: -1
            }
            made.add(Constellation(name, from, all.size, cx, cy, r, (from until all.size).minOf { y[it] }, k))
        }
        albums = all
        genres = made
        val at = HashMap<Int, Int>().also { m -> all.forEachIndexed { i, a -> m[a.id] = i } }
        heard = library.heard.mapNotNull { at[it] }.distinct().take(9).reversed()
        left = made.minOfOrNull { it.x - it.r } ?: -300f
        right = made.maxOfOrNull { it.x + it.r } ?: 300f
        top = made.minOfOrNull { min(it.y - it.r, it.top - 90f) } ?: -300f
        bottom = made.maxOfOrNull { it.y + it.r } ?: 300f
    }

    fun indexOf(id: Int): Int = albums.indexOfFirst { it.id == id }
    fun genreOf(star: Int): Int = genres.indexOfFirst { star >= it.from && star < it.to }

    fun stepGenre(from: Int, way: Way): Int = genres[from].let { g -> Discover.nearest(genres.size, g.x, g.y, way, { genres[it].x }, { genres[it].y }) }
    fun step(from: Int, way: Way): Int = Discover.nearest(albums.size, x[from], y[from], way, { x[it] }, { y[it] })

    companion object {
        /** Half the width of an album, and the distances of the stars: they are about 1.7 times this far from each other. */
        const val STAR = 34f
        const val APART = 100f
        /** The rings of the songs around an album. */
        const val INNER = 54f
        const val OUTER = 118f
        const val GOLDEN = 2.399963f
        const val TURN = 2 * PI.toFloat()
        private val NEIGHBOURS = listOf(1, 2, 3, 5, 8, 13, 21, 34, 55, 89, 144, 233)
    }
}

/** The albums around the rim of the record. A long row closes into a ring, a short one has two ends. */
class Rim(val albums: List<MapAlbum>) {
    val ring = albums.size >= 24

    fun step(from: Int, by: Int): Int = when {
        albums.isEmpty() -> -1
        ring -> Math.floorMod(from + by, albums.size)
        else -> (from + by).coerceIn(0, albums.size - 1)
    }

    /** The first album of the next or the previous letter. */
    fun letterFrom(from: Int, by: Int): Int {
        if (albums.isEmpty()) return -1
        val now = Discover.letter(albums[from].artist)
        var i = from
        repeat(albums.size) {
            val to = step(i, by)
            if (to == i) return i
            i = to
            val l = Discover.letter(albums[i].artist)
            if (l != now) {
                // backwards it would be the last one of its letter: on to the first
                if (by < 0) while (step(i, -1).let { it != i && it != from && Discover.letter(albums[it].artist) == l }) i = step(i, -1)
                return i
            }
        }
        return from
    }

    /** How far [i] is from the turning place [turn], the short way round. */
    fun apart(i: Int, turn: Float): Float {
        val d = i - turn
        return if (ring) d - Math.round(d / albums.size) * albums.size else d
    }
}

/** The library as one row of covers, in an order of the listener's choice. */
class Flip(library: List<MapAlbum>, val order: Order, seed: Int) {
    enum class Order(val title: String) { RANDOM("In random order"), ARTIST("By artist"), TITLE("By title"), YEAR("By year") }

    val albums: List<MapAlbum> = when (order) {
        Order.RANDOM -> library.shuffled(kotlin.random.Random(seed))
        Order.ARTIST -> Discover.byArtist(library)
        Order.TITLE -> Discover.byName(library) { it.title }
        // the newest first, those without a year at the end
        Order.YEAR -> Discover.byArtist(library).sortedByDescending { it.year }
    }

    /** What the albums beside each other have in common: the letter or the year; empty in the random order. */
    fun mark(i: Int): String = albums.getOrNull(i)?.let {
        when (order) {
            Order.RANDOM -> ""
            Order.ARTIST -> plain(it.artist)
            Order.TITLE -> plain(it.title)
            Order.YEAR -> if (it.year > 0) "${it.year}" else "–"
        }
    } ?: ""

    private fun plain(name: String) = java.text.Normalizer.normalize(Discover.letter(name), java.text.Normalizer.Form.NFD).take(1)

    fun step(from: Int, by: Int): Int = if (albums.isEmpty()) -1 else (from + by).coerceIn(0, albums.size - 1)

    /** A long way at once: to the first album of the next or the previous letter or year; in the random order ten covers. */
    fun jump(from: Int, by: Int): Int {
        if (albums.isEmpty() || order == Order.RANDOM) return step(from, by * 10)
        val now = mark(from)
        var i = from
        while (i in albums.indices && mark(i) == now) i += by
        if (i !in albums.indices) return step(i, 0)
        if (by < 0) { val m = mark(i); while (i > 0 && mark(i - 1) == m) i-- }
        return i
    }
}
