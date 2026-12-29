package hu.otthon.launcher.core

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/**
 * The small pictures of a film shown above its line while skipping: one for every [stepMs], as
 * JPEGs, in one file. An empty one could not be read. [whole]: none is missing at the end.
 */
class Previews(val stepMs: Long, val count: Int, val pictures: List<ByteArray>) {
    val whole get() = pictures.size >= count

    /** The picture for [at]: the nearest one there is, null when there is none near. */
    fun near(at: Long): Int? {
        if (stepMs <= 0 || pictures.isEmpty()) return null
        val i = ((at + stepMs / 2) / stepMs).toInt().coerceIn(0, count - 1)
        for (d in 0..2) for (k in intArrayOf(i - d, i + d)) if (k in pictures.indices && pictures[k].isNotEmpty()) return k
        return null
    }

    fun write(): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            d.writeInt(MAGIC); d.writeLong(stepMs); d.writeInt(count); d.writeInt(pictures.size)
            for (p in pictures) d.writeInt(p.size)
            for (p in pictures) d.write(p)
        }
        return out.toByteArray()
    }

    companion object {
        private const val MAGIC = 0x4F505631   // "OPV1"
        /** No film has more pictures than this. */
        const val MOST = 150

        /** null: not such a file, or cut short. */
        fun read(b: ByteArray): Previews? = try {
            DataInputStream(b.inputStream()).use { d ->
                if (d.readInt() != MAGIC) return null
                val step = d.readLong()
                val count = d.readInt()
                val n = d.readInt()
                if (step <= 0 || count !in 1..MOST || n !in 0..count) return null
                val sizes = IntArray(n) { d.readInt() }
                if (sizes.any { it < 0 } || sizes.sumOf { it.toLong() } > b.size) return null
                Previews(step, count, sizes.map { s -> ByteArray(s).also { d.readFully(it) } })
            }
        } catch (e: java.io.IOException) { null }

        /** How far apart: every 30 s of an episode, a minute or so of a film. */
        fun step(durationMs: Long): Long = when {
            durationMs <= 0 -> 0L
            durationMs <= 65 * 60_000L -> 30_000L
            else -> maxOf(60_000L, durationMs / (MOST - 1) + 1)
        }

        fun count(durationMs: Long): Int = step(durationMs).let { if (it <= 0) 0 else (durationMs / it + 1).toInt().coerceIn(1, MOST) }
    }
}
