package hu.otthon.launcher.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/** Reading what came from outside without taking more memory than it needs. */
object Scan {
    /**
     * Every place [pattern] is found in [text]. Not Kotlin's findAll: that one makes Android copy
     * the whole text anew for each place found, which for a long list is gigabytes (it stopped the
     * launcher on the Sony). Here the text is copied once.
     */
    fun each(pattern: Regex, text: String, found: (java.util.regex.MatchResult) -> Unit) {
        val m = pattern.toPattern().matcher(text)
        while (m.find()) found(m)
    }

    /** The most an answer from the network may be: nothing the launcher asks for comes near it. */
    const val MOST = 32 shl 20

    /** The stream to its end; more than [most] bytes is an error instead of all of the TV's memory. */
    fun read(from: InputStream, most: Int = MOST): ByteArray {
        val out = ByteArrayOutputStream(maxOf(8192, minOf(from.available(), most)))
        val part = ByteArray(16384)
        while (true) {
            val n = from.read(part)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > most) throw IOException("an answer of more than ${most shr 20} MB")
            out.write(part, 0, n)
        }
    }
}
