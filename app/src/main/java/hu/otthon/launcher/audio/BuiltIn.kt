package hu.otthon.launcher.audio

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.Prefs
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom

/**
 * The built-in music player: this TV as a Music Assistant player of its own (a Squeezelite one),
 * playing through its own sound output, bit-perfect to a USB DAC on Android 14. Its settings live
 * in the shared preferences, read by the player's own process too.
 */
object BuiltIn {
    private const val ON = "builtin_on"
    private const val NAME = "builtin_name"
    private const val SERVER = "builtin_server"
    private const val BIT_PERFECT = "builtin_bitperfect"
    private const val DEFAULT_HERE = "builtin_default"
    private const val MAC = "builtin_mac"
    private const val STATUS = "builtin_status.json"

    fun on(ctx: Context) = Prefs.of(ctx).getBoolean(ON, false)
    fun bitPerfect(ctx: Context) = Prefs.of(ctx).getBoolean(BIT_PERFECT, true)
    fun defaultHere(ctx: Context) = Prefs.of(ctx).getBoolean(DEFAULT_HERE, false)

    /** The name Music Assistant shows: the TV's own name with "hi-fi" after it, unless set. */
    fun name(ctx: Context): String = Prefs.of(ctx).getString(NAME, null)?.ifBlank { null }
        ?: ((try { Settings.Global.getString(ctx.contentResolver, "device_name") } catch (e: Exception) { null })
            ?.ifBlank { null } ?: Build.MODEL) + " hi-fi"

    /** Music Assistant's address: as set, or Home Assistant's (the add-on runs there). */
    fun server(ctx: Context): String? = Prefs.of(ctx).getString(SERVER, null)?.ifBlank { null }
        ?: try { android.net.Uri.parse(Config.load(ctx).haUrl ?: "").host } catch (e: Exception) { null }

    fun serverSet(ctx: Context) = Prefs.of(ctx).getString(SERVER, null).orEmpty()

    fun set(ctx: Context, on: Boolean? = null, name: String? = null, server: String? = null, bitPerfect: Boolean? = null, defaultHere: Boolean? = null) {
        val e = Prefs.of(ctx).edit()
        on?.let { e.putBoolean(ON, it) }
        name?.let { e.putString(NAME, it.trim()) }
        server?.let { e.putString(SERVER, it.trim()) }
        bitPerfect?.let { e.putBoolean(BIT_PERFECT, it) }
        defaultHere?.let { e.putBoolean(DEFAULT_HERE, it) }
        e.commit()
        apply(ctx, restart = name != null || server != null || bitPerfect != null)
    }

    /** The player's own MAC-like id, made once: Music Assistant knows the player by it. */
    fun mac(ctx: Context): ByteArray {
        val p = Prefs.of(ctx)
        p.getString(MAC, null)?.let { s ->
            val parts = s.split(':').mapNotNull { it.toIntOrNull(16)?.toByte() }
            if (parts.size == 6) return parts.toByteArray()
        }
        val b = ByteArray(6).also { SecureRandom().nextBytes(it) }
        b[0] = ((b[0].toInt() and 0xFC) or 0x02).toByte() // locally administered, unicast
        p.edit().putString(MAC, b.joinToString(":") { "%02x".format(it.toInt() and 0xFF) }).commit()
        return b
    }

    /** Starts or stops the player's service as the settings say; [restart] reconnects it with new settings. */
    fun apply(ctx: Context, restart: Boolean = false) {
        val i = Intent(ctx, SlimService::class.java)
        try {
            if (on(ctx)) {
                if (restart) i.putExtra(SlimService.RESTART, true)
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            } else {
                ctx.stopService(i)
                status(ctx, JSONObject().put("state", "off"))
            }
        } catch (e: Exception) { }
    }

    @Volatile private var told = ""

    /** What the player is doing, for the settings page (written by the player's process). */
    fun status(ctx: Context, s: JSONObject) {
        // asked for every five seconds, written only when something changed
        val text = s.toString()
        if (text == told) return
        told = text
        try {
            val f = File(ctx.filesDir, STATUS)
            val tmp = File(ctx.filesDir, "$STATUS.tmp")
            tmp.writeText(s.put("at", System.currentTimeMillis()).toString())
            tmp.renameTo(f)
        } catch (e: Exception) { }
    }

    fun status(ctx: Context): JSONObject = try {
        JSONObject(File(ctx.filesDir, STATUS).readText())
    } catch (e: Exception) { JSONObject() }
}
