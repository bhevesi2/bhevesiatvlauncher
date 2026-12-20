package hu.otthon.launcher.base

import android.content.Context
import org.json.JSONObject
import java.io.File
import hu.otthon.launcher.core.CarryPack

/**
 * Carries a TV's settings across a reinstall (the launcher's signing key changed, so Android
 * will not take the new one as an update): the settings with their secrets, and the app's own
 * stored values (the kids' profile, the music player…), in one file.
 *
 * Over ADB: `am broadcast -n hu.otthon.launcher/.CarryReceiver -a hu.otthon.launcher.EXPORT`
 * writes it to the launcher's folder on the shared storage (carry.json); it is copied away, the
 * old launcher uninstalled, the new one installed and the file put back. The new launcher takes
 * it in the first time it reads its settings, and deletes it: the token in it goes back into the
 * app's own storage.
 */
object Carry {
    const val FILE = "carry.json"

    private fun file(ctx: Context): File? = ctx.getExternalFilesDir(null)?.let { File(it, FILE) }

    /** Writes the carried file (with the secrets). */
    fun export(ctx: Context): File? {
        val f = file(ctx) ?: return null
        // the Network Storage folders live in a file of their own: carried with the stored values
        val values = HashMap<String, Any?>(Prefs.of(ctx).all)
        values[hu.otthon.launcher.media.MediaLib.SOURCES] = hu.otthon.launcher.media.MediaLib.sourcesJson(ctx)
        val j = CarryPack.pack(ConfigStore.read(ctx), values)
        f.writeText(j.toString(1))
        return f
    }

    /**
     * Takes in a carried file, if there is one: the settings written again (their secrets go to
     * the app's own storage), the stored values put back, the file deleted. True when it did.
     */
    @Synchronized
    fun importIfAny(ctx: Context): Boolean {
        val f = file(ctx) ?: return false
        if (!f.exists()) return false
        return try {
            val j = JSONObject(f.readText())
            j.optJSONObject("config")?.let { ConfigStore.write(ctx, it) }
            val e = Prefs.of(ctx).edit()
            for (v in CarryPack.values(j)) {
                @Suppress("UNCHECKED_CAST")
                when (v.kind) {
                    "s" -> e.putString(v.key, v.value as String)
                    "b" -> e.putBoolean(v.key, v.value as Boolean)
                    "i" -> e.putInt(v.key, v.value as Int)
                    "l" -> e.putLong(v.key, v.value as Long)
                    "f" -> e.putFloat(v.key, v.value as Float)
                    "ss" -> e.putStringSet(v.key, v.value as Set<String>)
                }
            }
            e.commit()
            CarryPack.values(j).firstOrNull { it.key == hu.otthon.launcher.media.MediaLib.SOURCES && it.kind == "s" }
                ?.let { hu.otthon.launcher.media.MediaLib.takeSourcesJson(ctx, it.value as String) }
            true
        } catch (x: Exception) {
            CrashLog.note(x)
            false
        } finally {
            // never left lying on the shared storage: it holds the token
            f.delete()
        }
    }
}
