package hu.otthon.launcher.base

import java.io.File

/** Small files the launcher needs at its start: written only when they are not what is there already, the TV's flash is spared. */
object Keep {
    fun text(f: File, text: String) {
        try { if (!f.exists() || f.readText() != text) f.writeText(text) } catch (e: Exception) { }
    }
}
