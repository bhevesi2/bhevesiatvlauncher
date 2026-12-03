package hu.otthon.launcher.core

/**
 * The library's two players: Media3 (the TV's own decoders: Dolby Vision, HDR, the sound passed
 * to the amplifier) first, and VLC's engine for what it cannot play: the old formats with no
 * decoder on the TV. Which goes first for a file, when to hand a film over, and the byte ranges
 * VLC asks of the TV's own little HTTP server.
 */
object Streaming {
    /** Kinds of file Media3 has no reader for: VLC from the start. */
    val VLC_ONLY = setOf("wmv", "asf", "rm", "rmvb", "flv", "ogm", "3gp", "f4v")

    /** A file plays in VLC from the start: of a kind Media3 cannot read, or one it could not play before. */
    fun vlcFirst(path: String, known: Boolean): Boolean =
        known || path.substringAfterLast('.', "").lowercase() in VLC_ONLY

    /**
     * Media3 stopped with [code]: does VLC get the film? A network error (2000–2999) or a time-out
     * is not the file's, tried again by Media3 itself; everything else is a file it cannot play.
     */
    fun toVlc(code: Int): Boolean = code !in 2000..2999 && code != TIMEOUT && code != BEHIND_LIVE

    /** Media3's "it took too long" and "behind the live window": not the file's fault either. */
    private const val TIMEOUT = 1003
    private const val BEHIND_LIVE = 1002

    /** A file's key among the ones VLC plays: its folder's id and path. */
    fun key(source: String, path: String) = "$source|$path"

    /** An HTTP Range header ("bytes=a-b", "bytes=a-", "bytes=-n") as the first and the last byte. */
    fun range(header: String?, size: Long): Pair<Long, Long> {
        val last = maxOf(0L, size - 1)
        val spec = header?.substringAfter("bytes=", "")?.substringBefore(',')?.trim() ?: return 0L to last
        if (spec.isEmpty()) return 0L to last
        val a = spec.substringBefore('-').trim()
        val b = spec.substringAfter('-', "").trim()
        return if (a.isEmpty() && b.isNotEmpty()) maxOf(0L, size - (b.toLongOrNull() ?: 0L)) to last
        else (a.toLongOrNull() ?: 0L) to minOf(last, b.toLongOrNull() ?: last)
    }
}
