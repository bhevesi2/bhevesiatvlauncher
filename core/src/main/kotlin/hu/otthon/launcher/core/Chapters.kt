package hu.otthon.launcher.core

/** A chapter of a film: where it begins (ms) and its name, "" when it has none. */
data class Chapter(val at: Long, val name: String)

/** Reads a part of a file: up to [size] bytes from [at], fewer at its end, empty past it. */
fun interface Reads { fun at(at: Long, size: Int): ByteArray }

/**
 * The chapters of a Matroska file (.mkv, .webm), read from its index and the Chapters part only:
 * a few kilobytes of a film of many gigabytes. A file made otherwise, or broken, has none.
 */
object Chapters {
    private const val EBML = 0x1A45DFA3L
    private const val SEGMENT = 0x18538067L
    private const val SEEK_HEAD = 0x114D9B74L
    private const val SEEK = 0x4DBBL
    private const val SEEK_ID = 0x53ABL
    private const val SEEK_AT = 0x53ACL
    private const val CLUSTER = 0x1F43B675L
    private const val CHAPTERS = 0x1043A770L
    private const val EDITION = 0x45B9L
    private const val EDITION_HIDDEN = 0x45BDL
    private const val EDITION_DEFAULT = 0x45DBL
    private const val ATOM = 0xB6L
    private const val ATOM_START = 0x91L
    private const val ATOM_HIDDEN = 0x98L
    private const val DISPLAY = 0x80L
    private const val NAME = 0x85L
    private const val LANGUAGE = 0x437CL

    /** An element: its id, where its contents begin, how long they are (-1: not told). */
    private class El(val id: Long, val at: Long, val size: Long) { val end get() = at + size }

    fun mkv(file: Reads, language: String = "hun"): List<Chapter> = try { read(file, language) } catch (e: IndexOutOfBoundsException) { emptyList() }

    private fun read(file: Reads, language: String): List<Chapter> {
        val head = element(file, 0) ?: return emptyList()
        if (head.id != EBML || head.size < 0) return emptyList()
        val seg = element(file, head.end) ?: return emptyList()
        if (seg.id != SEGMENT) return emptyList()
        // the parts before the first picture: the chapters themselves, or the index that tells where they are
        var at = seg.at
        var told = -1L
        for (n in 0 until 40) {
            val e = element(file, at) ?: break
            if (e.id == CHAPTERS) return chapters(file, e, language)
            if (e.id == CLUSTER || e.size < 0) break
            if (e.id == SEEK_HEAD && e.size in 1..65_536) place(file.at(e.at, e.size.toInt()))?.let { told = seg.at + it }
            at = e.end
        }
        val e = (if (told > 0) element(file, told) else null) ?: return emptyList()
        return if (e.id == CHAPTERS) chapters(file, e, language) else emptyList()
    }

    /** From the index: where the Chapters part is, counted from the segment's contents. */
    private fun place(b: ByteArray): Long? {
        for (s in children(b, 0, b.size)) if (s.id == SEEK) {
            val c = children(b, s.at.toInt(), s.end.toInt())
            val id = c.firstOrNull { it.id == SEEK_ID } ?: continue
            if (number(b, id) == CHAPTERS) return c.firstOrNull { it.id == SEEK_AT }?.let { number(b, it) }
        }
        return null
    }

    private fun chapters(file: Reads, e: El, language: String): List<Chapter> {
        if (e.size !in 1..(4L shl 20)) return emptyList()
        val b = file.at(e.at, e.size.toInt())
        if (b.size < e.size) return emptyList()
        val editions = children(b, 0, b.size).filter { it.id == EDITION }
            .map { it to children(b, it.at.toInt(), it.end.toInt()) }
            .filter { (_, c) -> c.none { it.id == EDITION_HIDDEN && number(b, it) == 1L } }
        val chosen = (editions.firstOrNull { (_, c) -> c.any { it.id == EDITION_DEFAULT && number(b, it) == 1L } } ?: editions.firstOrNull())?.second ?: return emptyList()
        val out = ArrayList<Chapter>()
        for (a in chosen) if (a.id == ATOM) {
            val c = children(b, a.at.toInt(), a.end.toInt())
            if (c.any { it.id == ATOM_HIDDEN && number(b, it) == 1L }) continue
            val start = c.firstOrNull { it.id == ATOM_START }?.let { number(b, it) } ?: continue
            val names = c.filter { it.id == DISPLAY }.map { d ->
                val parts = children(b, d.at.toInt(), d.end.toInt())
                val lang = parts.firstOrNull { it.id == LANGUAGE }?.let { text(b, it) } ?: "eng"
                lang to (parts.firstOrNull { it.id == NAME }?.let { text(b, it) } ?: "")
            }
            out.add(Chapter(start / 1_000_000, (names.firstOrNull { it.first == language } ?: names.firstOrNull())?.second?.trim() ?: ""))
        }
        return out.sortedBy { it.at }.distinctBy { it.at }
    }

    private fun element(file: Reads, at: Long): El? {
        val b = file.at(at, 12)
        if (b.size < 2) return null
        val i = idLength(b[0]); if (i == 0 || b.size < i + 1) return null
        val s = sizeLength(b[i]); if (s == 0 || b.size < i + s) return null
        return El(raw(b, 0, i), at + i + s, size(b, i, s))
    }

    private fun children(b: ByteArray, from: Int, to: Int): List<El> {
        val out = ArrayList<El>()
        var p = from
        while (p < to) {
            val i = idLength(b[p]); if (i == 0 || p + i >= to) break
            val s = sizeLength(b[p + i]); if (s == 0 || p + i + s > to) break
            val size = size(b, p + i, s)
            val at = p + i + s
            if (size < 0 || at + size > to) break
            out.add(El(raw(b, p, i), at.toLong(), size))
            p = (at + size).toInt()
        }
        return out
    }

    private fun idLength(b: Byte): Int { val n = Integer.numberOfLeadingZeros(b.toInt() and 0xFF) - 24 + 1; return if (n in 1..4) n else 0 }
    private fun sizeLength(b: Byte): Int { val n = Integer.numberOfLeadingZeros(b.toInt() and 0xFF) - 24 + 1; return if (n in 1..8) n else 0 }

    private fun raw(b: ByteArray, at: Int, n: Int): Long { var v = 0L; for (k in 0 until n) v = (v shl 8) or (b[at + k].toLong() and 0xFF); return v }

    /** A length without its marker bit; -1 when all its bits are set ("not known"). */
    private fun size(b: ByteArray, at: Int, n: Int): Long {
        val mask = (1L shl (7 * n)) - 1
        val v = raw(b, at, n) and mask
        return if (v == mask) -1 else v
    }

    private fun number(b: ByteArray, e: El): Long = if (e.size in 1..8) raw(b, e.at.toInt(), e.size.toInt()) else 0L
    private fun text(b: ByteArray, e: El) = String(b, e.at.toInt(), e.size.toInt(), Charsets.UTF_8).trimEnd('\u0000')

    // ---------- the credits ----------

    private val CREDITS = Regex("(?i)\\b(end(ing)? ?(credits?|titles?)|credits?|outro|closing|ending|abspann)\\b|stáblista|vége ?főcím|főcím vége")

    /** Where the credits begin: a chapter that says so in the last third, else near the end (a minute or two before it, by the length). */
    fun creditsAt(durationMs: Long, chapters: List<Chapter>): Long {
        if (durationMs <= 0) return Long.MAX_VALUE
        chapters.lastOrNull { it.at > durationMs * 2 / 3 && it.at < durationMs - 5_000 && CREDITS.containsMatchIn(it.name) }?.let { return it.at }
        return durationMs - (durationMs * 35 / 1000).coerceIn(20_000L, 120_000L)
    }

    /** The chapter [at] falls in, -1 before the first. */
    fun index(chapters: List<Chapter>, at: Long): Int = chapters.indexOfLast { it.at <= at }
}
