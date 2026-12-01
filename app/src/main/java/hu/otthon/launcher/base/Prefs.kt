package hu.otthon.launcher.base

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream

object Prefs {
    /**
     * The button service runs in a process of its own; MULTI_PROCESS makes each process read the
     * file again when the other one changed it (the profile, the PIN, the sleep timer).
     */
    @Suppress("DEPRECATION")
    fun of(ctx: Context) = ctx.getSharedPreferences("launcher", Context.MODE_MULTI_PROCESS)

    /** Temporary time-of-day preview, valid for 10 minutes. */
    fun setPhaseOverride(ctx: Context, p: Phase?) {
        val e = of(ctx).edit()
        if (p == null) e.remove("phase").remove("phase_until")
        else e.putString("phase", p.key).putLong("phase_until", System.currentTimeMillis() + 10 * 60_000L)
        e.apply()
    }

    fun phaseOverride(ctx: Context): Phase? {
        val p = of(ctx)
        if (p.getLong("phase_until", 0L) < System.currentTimeMillis()) return null
        val k = p.getString("phase", null) ?: return null
        return Phase.values().firstOrNull { it.key == k }
    }
}
