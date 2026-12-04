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
}
