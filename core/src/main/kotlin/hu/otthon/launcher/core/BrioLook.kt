package hu.otthon.launcher.core

/**
 * The colours of one theme of the Magnus apps, as this TV wears them. The theme belongs to the
 * profile and comes from the server by its [key]; only its colours are taken over, never its
 * drawings. A light theme gives its accent alone, made lighter: a TV in a dark room stays dark.
 */
class BrioLook private constructor(
    val key: String,
    /** The page, a panel, and a part standing on a panel. */ val back: Int, val panel: Int, val part: Int,
    /** Buttons, switches, marks; and words on it. */ val accent: Int, val onAccent: Int,
) {
    /** The filled part of a slider: the accent, dark enough for white words on it. */
    val fill: Int = darkUntil(accent, WHITE, 3.1)
    val fillDeep: Int = scale(fill, 0.7)
    /** The accent on the cursor's white. */
    val onLight: Int = darkUntil(accent, 0xFFEFD5B3.toInt(), 3.0)

    companion object {
        private const val WHITE = 0xFFF5F3EE.toInt()

        /** In the order of the Magnus apps: page, panel, part, accent, words on the accent. */
        private val ALL = listOf(
            look("dark", 0x121315, 0x1A1C1F, 0x23262A, 0xE9A94B, 0x1B1406),
            look("light", 0x121315, 0x1A1C1F, 0x23262A, 0xFF8F7D, 0x2B0A05),
            look("arctic", 0x121315, 0x1A1C1F, 0x23262A, 0x7CC8F2, 0x04182A),
            look("room", 0x0D211F, 0x15302C, 0x21443E, 0xF3B562, 0x2A1700),
            look("silver", 0x121315, 0x1A1C1F, 0x23262A, 0xFF9C74, 0x2B0E02),
            look("black", 0x17191A, 0x1F2223, 0x292D2E, 0xFFA24A, 0x221200),
            look("grand", 0x1D090C, 0x2B0D12, 0x43161D, 0xE6B95F, 0x2A1206),
            look("lacquer", 0x0A0A0B, 0x111112, 0x201E1A, 0xDDBC72, 0x171204),
            look("mirror", 0x0A1C52, 0x0D256B, 0x17358A, 0xFFBC8C, 0x2A1000),
            look("lake", 0x14222C, 0x1B2D39, 0x29414F, 0xF5AF8E, 0x2E1206),
            look("meter", 0x1D1B18, 0x292622, 0x3A362F, 0xFFE2A3, 0x2A2006),
            look("eosin", 0x1A1024, 0x231530, 0x372249, 0x86DDBB, 0x06251B),
            look("opart", 0x0D0B22, 0x17143C, 0x25205A, 0xFFB31A, 0x241400),
            look("print", 0xA81B09, 0x961406, 0x7D1104, 0xFFD92E, 0x1E0A02),
            look("ninety", 0x20212F, 0x2C2D40, 0x3B3D55, 0x35E23A, 0x03200A),
        ).associateBy { it.key }

        val keys: Set<String> get() = ALL.keys

        /** Null: nothing chosen yet, or a theme this launcher does not know. The launcher's own colours stay then. */
        fun of(key: String): BrioLook? = ALL[key]

        private fun look(key: String, back: Int, panel: Int, part: Int, accent: Int, on: Int): BrioLook {
            fun solid(c: Int) = c or (0xFF shl 24)
            return BrioLook(key, solid(back), solid(panel), solid(part), solid(accent), solid(on))
        }

        // ---------- colours ----------

        private fun light(c: Int): Double {
            fun part(v: Int) = (v / 255.0).let { if (it <= 0.03928) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
            return 0.2126 * part(c shr 16 and 255) + 0.7152 * part(c shr 8 and 255) + 0.0722 * part(c and 255)
        }

        /** How well words in one colour are read on the other: 1 (not at all) to 21. */
        fun contrast(a: Int, b: Int): Double {
            val x = light(a) + 0.05
            val y = light(b) + 0.05
            return if (x > y) x / y else y / x
        }

        private fun scale(c: Int, by: Double): Int {
            fun part(shift: Int) = ((c shr shift and 255) * by).toInt() shl shift
            return (0xFF shl 24) or part(16) or part(8) or part(0)
        }

        private fun darkUntil(c: Int, beside: Int, wanted: Double): Int {
            var by = 1.0
            while (by > 0.2 && contrast(scale(c, by), beside) < wanted) by -= 0.02
            return scale(c, by)
        }
    }
}
