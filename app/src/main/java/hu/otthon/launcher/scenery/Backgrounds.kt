package hu.otthon.launcher.scenery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.InputStream
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.ui.FocusGlide
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.storage.NasWallpapers
import hu.otthon.launcher.core.Phase
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.core.Schema
import hu.otthon.launcher.core.Sun

/**
 * Background sets:
 *  "alpine", "hills"       – built-in vector landscapes
 *  "asset:<name>"          – photo set bundled in the APK (assets/backgrounds/<name>/)
 *  "foto:<name>"           – photo set in files/backgrounds/<name>/ on the TV
 *  "nas"                   – the pictures in a folder of a Windows share ([NasWallpapers])
 */
object Backgrounds {
    init { LowRam.register(alsoWhenLow = false) { trim() } }

    data class Option(val key: String, val title: String, val subtitle: String)

    private val EXT = listOf("jpg", "jpeg", "png", "webp")
    // the last photo, key and picture together: read on a background thread, let go on the main one
    @Volatile private var cache: Pair<String, Bitmap>? = null

    /** Forgets the decoded photo; the one on screen stays with its view. */
    fun trim() { cache = null }

    fun normalize(k: String): String = Schema.backgroundKey(k)

    fun phase(ctx: Context, cfg: Config): Phase =
        Prefs.phaseOverride(ctx) ?: Sun.phase(System.currentTimeMillis(), cfg.lat, cfg.lon)

    fun options(ctx: Context): List<Option> {
        val list = ArrayList<Option>()
        try {
            ctx.assets.list("backgrounds")?.sorted()?.forEach { name ->
                val n = files(ctx, "asset:$name").size
                list.add(Option("asset:$name", title(name), if (n > 4) "$n photos, a new one every hour" else "Photos"))
            }
        } catch (e: Exception) { }
        ctx.getExternalFilesDir("backgrounds")?.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name }?.forEach {
            val n = files(ctx, "foto:${it.name}").size
            list.add(Option("foto:${it.name}", title(it.name), if (n > 4) "Your photos: $n, a new one every hour" else "Your photos"))
        }
        if (Config.load(ctx).nas != null) list.add(Option(NasWallpapers.KEY, "Wallpapers (Network Storage)", NasWallpapers.describe(ctx)))
        list.add(Option(LIVE, "Live recommendations", "Follows the focused app, like Google TV"))
        list.add(Option("alpine", "Alpine lake", "Illustration"))
        list.add(Option("hills", "Rolling hills", "Illustration"))
        return list
    }

    private fun title(name: String) = name.replace('_', ' ').replace('-', ' ').replaceFirstChar { it.uppercase() }

    /** Google TV's background: a dark gradient that follows the focused app and its recommendations ([LiveRecoView]). */
    const val LIVE = "live_reco"

    fun isPhoto(key: String) = key.startsWith("asset:") || key.startsWith("foto:") || key == NasWallpapers.KEY

    private const val OFFSET = "bg_offset"

    /** Which of [count] pictures is on now: a new one every hour, Next wallpaper skips ahead. */
    fun turn(ctx: Context, count: Int): Int {
        if (count <= 0) return 0
        val zone = java.util.TimeZone.getDefault()
        val now = System.currentTimeMillis()
        val hours = (now + zone.getOffset(now)) / 3_600_000L
        val skip = Prefs.of(ctx).getInt(OFFSET, 0)
        return (((hours + skip) % count + count) % count).toInt()
    }

    /** Next wallpaper: the next picture of the set, now. */
    fun next(ctx: Context) {
        val p = Prefs.of(ctx)
        p.edit().putInt(OFFSET, p.getInt(OFFSET, 0) + 1).apply()
    }

    private val listings = HashMap<String, Pair<Long, List<String>>>()

    /** File names in a set's folder. Bundled sets never change; folders on the TV are re-read every minute. */
    @Synchronized
    private fun files(ctx: Context, key: String): List<String> {
        val now = System.currentTimeMillis()
        val cached = listings[key]
        if (cached != null && (key.startsWith("asset:") || now - cached.first < 60_000L)) return cached.second
        val list: List<String> = try {
            when {
                key.startsWith("asset:") -> ctx.assets.list("backgrounds/" + key.removePrefix("asset:"))?.toList()
                key.startsWith("foto:") -> File(ctx.getExternalFilesDir("backgrounds"), key.removePrefix("foto:")).list()?.toList()
                else -> null
            } ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        listings[key] = Pair(now, list)
        return list
    }

    /**
     * The picture to show for a phase right now, or null if the set has none for it. A set may
     * hold several per phase (hajnal.jpg, hajnal2.jpg, hajnal3.jpg ...); they take turns, a new
     * one every hour.
     */
    fun variant(ctx: Context, key: String, phase: Phase): String? {
        if (key == NasWallpapers.KEY) return NasWallpapers.pick(ctx, phase, FocusGlide.festive)?.path
        val match = Regex("^" + phase.key + "[-_]?(\\d*)\\.(jpg|jpeg|png|webp)$")
        val names = files(ctx, key).filter { match.matches(it.lowercase()) }
            .sortedWith(compareBy({ match.find(it.lowercase())?.groupValues?.get(1)?.toIntOrNull() ?: 0 }, { it }))
        if (names.isEmpty()) return null
        return names[turn(ctx, names.size)]
    }

    /** Loads the photo for a phase, or null if the set has no such image. Call off the main thread. */
    @Synchronized
    fun photo(ctx: Context, key: String, phase: Phase, w: Int = 1920, h: Int = 1080): Bitmap? {
        if (key == NasWallpapers.KEY) {
            // the folder is looked at again every half hour; only the picture on screen is fetched
            val cfg = Config.load(ctx)
            NasWallpapers.refreshIfStale(ctx, cfg)
            val pic = NasWallpapers.pick(ctx, phase, FocusGlide.festive) ?: return null
            if (NasWallpapers.file(ctx, cfg, pic) == null) return null
        }
        val name = variant(ctx, key, phase) ?: return null
        val ck = "$key/$name"
        cache?.let { if (it.first == ck) return it.second }
        val opener: (() -> InputStream)? = when {
            key.startsWith("asset:") -> {
                { ctx.assets.open("backgrounds/" + key.removePrefix("asset:") + "/" + name) }
            }
            key.startsWith("foto:") -> {
                { File(File(ctx.getExternalFilesDir("backgrounds"), key.removePrefix("foto:")), name).inputStream() }
            }
            key == NasWallpapers.KEY -> {
                val pic = NasWallpapers.pictures(ctx).firstOrNull { it.path == name } ?: return null
                val f = NasWallpapers.file(ctx, Config.load(ctx), pic) ?: return null
                ({ f.inputStream() })
            }
            else -> null
        }
        if (opener == null) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        opener().use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= w && bounds.outHeight / (sample * 2) >= h) sample *= 2
        val bmp = opener().use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })
        }
        if (bmp != null) cache = ck to bmp
        return bmp
    }
}
