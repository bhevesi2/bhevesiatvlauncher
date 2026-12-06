package hu.otthon.launcher.kids

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import hu.otthon.launcher.R
import hu.otthon.launcher.apps.AppEntry
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.core.Lang

/**
 * The films tile of the kids profile: the launcher's own library, showing only the folders a
 * grown-up chose (Settings › Kids profile › Films and cartoons), e.g. a folder of cartoons on the
 * Network Storage. It stands among the allowed apps under a package name of its own, so it can
 * be put in order like them.
 */
object KidsLibrary {
    const val PKG = "hu.otthon.launcher.kids.library"

    /** The tile, when the kids have folders to watch from. */
    fun entry(ctx: Context, cfg: Config): AppEntry? {
        if (cfg.kids.library.isEmpty()) return null
        val icon = ctx.getDrawable(R.drawable.ic_clapper)!!.mutate().apply { setTint(0xFFFFFFFF.toInt()) }
        val back = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF7B61FF.toInt(), 0xFFFF7EB3.toInt()))
        val banner = LayerDrawable(arrayOf(back, ctx.getDrawable(R.drawable.ic_clapper)!!.mutate().apply { setTint(0xFFFFFFFF.toInt()) })).apply {
            // the clapper in the middle, a third of the tile's height
            setLayerGravity(1, android.view.Gravity.CENTER)
            val size = (56 * ctx.resources.displayMetrics.density).toInt()
            setLayerSize(1, size, size)
        }
        return AppEntry(PKG, Lang.tr("Films and cartoons"), banner, icon)
    }

    /** The photos tile: the albums a grown-up chose (Settings › Media › Photos), like the films tile. */
    const val PHOTOS = "hu.otthon.launcher.kids.photos"

    fun photos(ctx: Context): AppEntry? {
        if (!hu.otthon.launcher.photos.Photos.ready(ctx)) return null
        if (hu.otthon.launcher.core.Schema.photosKidsAlbums.get(hu.otthon.launcher.base.ConfigStore.read(ctx)).isEmpty()) return null
        val icon = ctx.getDrawable(R.drawable.ic_picture)!!.mutate().apply { setTint(0xFFFFFFFF.toInt()) }
        val back = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF2FB5A0.toInt(), 0xFF7BD389.toInt()))
        val banner = LayerDrawable(arrayOf(back, ctx.getDrawable(R.drawable.ic_picture)!!.mutate().apply { setTint(0xFFFFFFFF.toInt()) })).apply {
            setLayerGravity(1, android.view.Gravity.CENTER)
            val size = (56 * ctx.resources.displayMetrics.density).toInt()
            setLayerSize(1, size, size)
        }
        return AppEntry(PHOTOS, Lang.tr("Photos"), banner, icon)
    }

    /** The photos tile among the kids' apps while there are albums for them, at the end; off with the last album. */
    fun syncPhotos(ctx: Context, on: Boolean) {
        KidsStore.edit(ctx) { k ->
            val a = k.optJSONArray(hu.otthon.launcher.core.Schema.Kids.APPS) ?: org.json.JSONArray()
            val list = (0 until a.length()).map { a.optString(it, "") }.filter { it.isNotBlank() }.toMutableList()
            if (!on) list.remove(PHOTOS) else if (PHOTOS !in list) list.add(PHOTOS)
            k.put(hu.otthon.launcher.core.Schema.Kids.APPS, org.json.JSONArray().apply { list.forEach { put(it) } })
        }
    }
}
