package hu.otthon.launcher.core

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

/** A radio station. [data]: how its source knows it. [guess]: the town is only assumed. */
class Station(
    val url: String,
    val name: String,
    val icon: String = "",
    /** "MP3 128 kbps" */
    val detail: String = "",
    val country: String = "",
    /** "HU" */
    val code: String = "",
    val city: String = "",
    /** One word, "jazz"; empty when it is not known. */
    val genre: String = "",
    val lon: Double? = null,
    val guess: Boolean = false,
    /** Where it is on the air: megahertz and town. */
    val fm: List<Pair<Double, String>> = emptyList(),
    val data: Any? = null,
)

/** On the air in a town. [station] null: nobody knows its stream on the internet. */
class Wave(val mhz: Double, val name: String, val icon: String, val station: Station?)

/** What is on the air in [place]; [places]: the other towns that are known. */
class Tower(val place: String, val places: List<String>, val waves: List<Wave>)

/** A station on the scale, at [x] (in dp). [place]: what stands under it; stations of one place stand together. */
class Spot(val name: String, val icon: String, val station: Station?, val mhz: Double, val place: String, val lon: Double?, val x: Float) {
    val key: String get() = station?.url ?: "$mhz $name"
}

/**
 * The scale of a radio. What is on the air stands at its frequency ([air]); a station of the
 * internet has none, so it stands at its place on the earth, from west to east. Who has neither
 * stands at the end.
 */
class Strip private constructor(val spots: List<Spot>, val air: Boolean) {
    /** First and last of the stations of one place. */
    val groups: List<IntRange> = ArrayList<IntRange>().apply {
        var i = 0
        while (i < spots.size) {
            var j = i
            while (j + 1 < spots.size && spots[j + 1].place == spots[i].place) j++
            add(i..j)
            i = j + 1
        }
    }

    fun find(url: String): Int = spots.indexOfFirst { it.station?.url == url }
    /** The same station can be known under two addresses: over the air its name tells. */
    fun find(s: Station): Int {
        val i = find(s.url)
        if (i >= 0 || !air || !(s.code == "HU" || s.code.isEmpty() && (s.country.isEmpty() || s.country == "Hungary"))) return i
        return spots.indexOfFirst { Radio.same(it.name, s.name) }
    }
    fun nearest(x: Float): Int = spots.indices.minByOrNull { abs(spots[it].x - x) } ?: -1

    /** On which of [rows] heights every station stands so that they do not touch; [bare]: there was no room for its name. */
    class Heights(val row: IntArray, val bare: BooleanArray)

    /** [wide]: the width of a station with its name, [logo]: without it. */
    fun heights(rows: Int, logo: Float, gap: Float, wide: (Int) -> Float): Heights {
        val row = IntArray(spots.size)
        val bare = BooleanArray(spots.size)
        val ends = FloatArray(rows) { -1e9f }
        for (i in spots.indices) {
            val half = wide(i) / 2
            val x = spots[i].x
            // neighbours start on different heights, so the scale looks filled
            val at = (0 until rows).map { (i * 2 + it) % rows }.firstOrNull { x - half >= ends[it] + gap }
            bare[i] = at == null
            row[i] = at ?: ends.indices.minByOrNull { ends[it] }!!
            ends[row[i]] = x + if (at == null) logo / 2 else half
        }
        return Heights(row, bare)
    }

    companion object {
        /** So many dp to a megahertz. */
        const val MHZ = 118f
        const val LOW = 87.5
        val EMPTY = Strip(emptyList(), false)

        fun xOf(mhz: Double): Float = ((mhz - LOW) * MHZ).toFloat()

        fun of(t: Tower) = Strip(t.waves.sortedBy { it.mhz }.map { Spot(it.name, it.icon, it.station, it.mhz, t.place, null, xOf(it.mhz)) }, true)

        /** [nowhere]: what stands for a place that nobody knows; [country]: the country's name for the listener, empty where it says nothing. */
        fun of(all: List<Station>, nowhere: String, country: (Station) -> String): Strip {
            val placed = all.distinctBy { it.url }.map { it to it.city.ifEmpty { country(it) }.ifEmpty { nowhere } }
            // one place has one longitude, also when its stations differ by some streets
            val lon = placed.filter { it.first.lon != null }.groupBy({ it.second }, { it.first.lon!! }).mapValues { it.value.average() }
            val out = ArrayList<Spot>()
            var x = 0f
            for ((s, place) in placed.sortedWith(compareBy({ lon[it.second] ?: 999.0 }, { it.second }, { it.first.name.lowercase() }))) {
                val was = out.lastOrNull()
                // the oceans are pressed together, and a crowded town gets the room it needs
                if (was != null) x += if (was.place == place) 128f
                    else (60 + 22 * sqrt(((lon[place] ?: 200.0) - (was.lon ?: 200.0)).toFloat().coerceAtLeast(0f) * 6)).coerceIn(150f, 330f)
                out += Spot(s.name, s.icon, s, 0.0, place, lon[place], x)
            }
            return Strip(out, false)
        }
    }
}

object Radio {
    /** The kinds the directory of stations can be asked for: its word and the listener's. */
    val KINDS = listOf("" to "All kinds", "classical" to "Classical", "jazz" to "Jazz", "blues" to "Blues", "rock" to "Rock", "pop" to "Pop",
        "electronic" to "Electronic", "dance" to "Dance", "soul" to "Soul", "folk" to "Folk", "world music" to "World music", "ambient" to "Ambient",
        "oldies" to "Oldies", "news" to "News", "talk" to "Talk", "hip hop" to "Hip hop", "reggae" to "Reggae", "metal" to "Metal", "country" to "Country music",
        "latin" to "Latin", "opera" to "Opera", "soundtrack" to "Soundtrack", "children" to "Children", "religious" to "Religious", "comedy" to "Comedy",
        "christmas" to "Christmas")

    /** The listener's word for a kind; one that is not on the list stays as it is. */
    fun kind(genre: String): String = KINDS.firstOrNull { it.first == genre && genre.isNotEmpty() }?.second ?: genre

    private fun bare(s: String) = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD).filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }

    fun same(a: String, b: String): Boolean = bare(a) == bare(b)

    /** The typed words are in the name, whatever its accents and capitals. */
    fun named(name: String, text: String): Boolean {
        val n = bare(name)
        return bare(text).split(' ').all { it in n }
    }

    /** "Bartók Rádió": BR. Stands where there is no logo. */
    fun initials(name: String): String =
        name.split(' ', '-', '.').filter { it.firstOrNull()?.isLetterOrDigit() == true }.take(2).joinToString("") { it.take(1).uppercase() }.ifEmpty { "?" }

    fun mhz(v: Double): String = String.format(Lang.locale, "%.1f", v)

    /** A long text up to a sentence's end, about [most] letters. */
    fun shorten(text: String, most: Int): String {
        val t = text.trim()
        if (t.length <= most) return t
        val end = t.lastIndexOf(". ", most)
        return if (end > most / 3) t.substring(0, end + 1) else t.substring(0, most).substringBeforeLast(' ') + "…"
    }
}
