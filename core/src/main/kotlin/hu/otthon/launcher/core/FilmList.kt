package hu.otthon.launcher.core

import kotlin.math.abs

/** What the library needs to know of a title to sort, filter and recommend it. */
data class Film(
    val key: String, val title: String, val series: Boolean = false, val year: Int? = null, val rating: Double = 0.0,
    val genres: List<String> = emptyList(), val cast: List<String> = emptyList(), val minutes: Int = 0,
    val added: Long = 0, val played: Long = 0, val watched: Boolean = false, val started: Boolean = false,
    val leftMinutes: Int = 0, val uhd: Boolean = false, val hdr: Boolean = false, val collection: Long = 0,
)

enum class FilmSort { ADDED, TITLE, RATING, YEAR, LENGTH }

/** What the library shows: null or false says nothing about it. */
data class FilmFilter(
    val series: Boolean? = null, val unwatched: Boolean = false, val genre: String? = null, val decade: Int? = null,
    val uhd: Boolean = false, val hdr: Boolean = false, val longest: Int? = null, val collection: Long? = null,
    val sort: FilmSort = FilmSort.ADDED,
) {
    /** It leaves something out (the order alone does not). */
    val on get() = copy(sort = FilmSort.ADDED) != FilmFilter()
}

object FilmList {
    private val collator = java.text.Collator.getInstance(java.util.Locale("hu", "HU"))

    /** The title as it is put in order: without the article before it. */
    fun sortName(t: String): String = t.replace(Regex("^(?i)(the|a|an|az)\\s+(?=\\S)"), "").trim()

    fun apply(all: List<Film>, f: FilmFilter): List<Film> {
        val some = all.filter { t ->
            (f.series == null || t.series == f.series) &&
                (!f.unwatched || !t.watched) &&
                (f.genre == null || f.genre in t.genres) &&
                (f.decade == null || t.year?.let { it / 10 * 10 == f.decade } == true) &&
                (!f.uhd || t.uhd) && (!f.hdr || t.hdr) &&
                (f.longest == null || t.minutes in 1..f.longest) &&
                (f.collection == null || t.collection == f.collection)
        }
        // the films of a collection in the order they came out
        if (f.collection != null) return some.sortedBy { it.year ?: 9999 }
        val byName = Comparator<Film> { a, b -> collator.compare(sortName(a.title), sortName(b.title)) }
        return when (f.sort) {
            FilmSort.ADDED -> some.sortedByDescending { it.added }
            FilmSort.TITLE -> some.sortedWith(byName)
            FilmSort.RATING -> some.sortedWith(compareByDescending<Film> { it.rating }.then(byName))
            FilmSort.YEAR -> some.sortedWith(compareByDescending<Film> { it.year ?: 0 }.then(byName))
            // the ones whose length is not known last
            FilmSort.LENGTH -> some.sortedWith(compareBy<Film> { if (it.minutes > 0) it.minutes else Int.MAX_VALUE }.then(byName))
        }
    }

    /** The genres there are, the one with the most titles first. */
    fun genres(all: List<Film>): List<String> = all.flatMap { it.genres }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }

    fun decades(all: List<Film>): List<Int> = all.mapNotNull { it.year }.map { it / 10 * 10 }.distinct().sortedDescending()

    /** The collections with at least two films here, by id. */
    fun collections(all: List<Film>): Map<Long, List<Film>> =
        all.filter { it.collection > 0 && !it.series }.groupBy { it.collection }.filterValues { it.size > 1 }

    /** How alike two titles are: the same collection, genres, cast, about the same time. */
    fun alike(a: Film, b: Film): Double {
        var s = 0.0
        if (a.collection > 0 && a.collection == b.collection) s += 5.0
        val g = a.genres.intersect(b.genres.toSet()).size
        val all = a.genres.union(b.genres).size
        if (all > 0) s += 4.0 * g / all
        s += 1.5 * a.cast.intersect(b.cast.toSet()).size.coerceAtMost(3)
        if (s == 0.0) return 0.0
        if (a.series == b.series) s += 0.5
        val ya = a.year; val yb = b.year
        if (ya != null && yb != null) s += 0.8 * (1.0 - (abs(ya - yb) / 25.0).coerceAtMost(1.0))
        return s + b.rating / 20.0
    }

    fun similar(to: Film, all: List<Film>, max: Int = 12): List<Film> = all.filter { it.key != to.key }
        .map { it to alike(to, it) }.filter { it.second >= 1.8 }.sortedByDescending { it.second }.take(max).map { it.first }

    /**
     * What to watch in [minutes] (null: any length): films not seen yet that fit, or series by the
     * length of an episode, the better and the more like what was watched lately the likelier.
     * Another [seed], another choice.
     */
    fun tonight(all: List<Film>, minutes: Int?, seed: Long, max: Int = 6): List<Film> {
        val lately = all.filter { it.played > 0 }.sortedByDescending { it.played }.take(8)
        val dice = java.util.Random(seed)
        return all.filter { !it.watched && (minutes == null || (if (it.started && it.leftMinutes > 0) it.leftMinutes else it.minutes) in 1..minutes) }
            .map { t ->
                val taste = lately.filter { it.key != t.key }.maxOfOrNull { alike(it, t) } ?: 0.0
                val use = if (minutes == null || t.series) 0.0 else t.minutes.toDouble() / minutes   // a film that fills the time
                t to (if (t.rating > 0) t.rating else 5.5) * 0.6 + taste * 0.5 + use + dice.nextDouble() * 3.0
            }.sortedByDescending { it.second }.take(max).map { it.first }
    }
}
