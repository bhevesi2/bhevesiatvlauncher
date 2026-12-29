package hu.otthon.launcher.media

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import hu.otthon.launcher.base.Prefs

/** How subtitles look on this TV: their size, how high they stand, and a dark plate behind them. */
object FilmSubtitles {
    /** The parts of the picture's height a letter takes. */
    val SIZES = listOf(0.042f, 0.053f, 0.066f, 0.082f)
    val SIZE_NAMES = listOf("Small", "Normal", "Large", "Very large")
    val PLACES = listOf(0.03f, 0.08f, 0.16f)
    val PLACE_NAMES = listOf("Low, at the edge", "Normal", "Higher")

    fun size(ctx: Context) = Prefs.of(ctx).getInt("sub_size", 1).coerceIn(SIZES.indices)
    fun place(ctx: Context) = Prefs.of(ctx).getInt("sub_place", 1).coerceIn(PLACES.indices)
    fun plate(ctx: Context) = Prefs.of(ctx).getBoolean("sub_plate", false)
    fun setSize(ctx: Context, v: Int) = Prefs.of(ctx).edit().putInt("sub_size", v).commit()
    fun setPlace(ctx: Context, v: Int) = Prefs.of(ctx).edit().putInt("sub_place", v).commit()
    fun setPlate(ctx: Context, v: Boolean) = Prefs.of(ctx).edit().putBoolean("sub_plate", v).commit()

    fun dress(view: SubtitleView) {
        val ctx = view.context
        view.setApplyEmbeddedFontSizes(false)
        view.setFractionalTextSize(SIZES[size(ctx)])
        view.setBottomPaddingFraction(PLACES[place(ctx)])
        view.setStyle(CaptionStyleCompat(0xFFF7F5F0.toInt(), if (plate(ctx)) 0xA6000000.toInt() else Color.TRANSPARENT, Color.TRANSPARENT,
            CaptionStyleCompat.EDGE_TYPE_OUTLINE, 0xFF000000.toInt(), Typeface.create("sans-serif-medium", Typeface.NORMAL)))
    }

    /** The same for VLC's engine, which takes them when it starts. */
    fun vlc(ctx: Context): List<String> = listOf(
        // the letter's size as one part of so many of the picture's height
        "--freetype-rel-fontsize=" + Math.round(1f / SIZES[size(ctx)]),
        "--sub-margin=" + (PLACES[place(ctx)] * 540).toInt(),
        "--freetype-background-opacity=" + (if (plate(ctx)) 166 else 0),
    )
}

/** The subtitles shown later (or earlier) than the film says: their own part of the player sees another time. */
class ShiftedSubtitles(inner: Renderer) : ForwardingRenderer(inner) {
    /** ms; later when positive. */
    @Volatile var ms = 0L
    override fun render(positionUs: Long, elapsedRealtimeUs: Long) = super.render(positionUs - ms * 1000, elapsedRealtimeUs)
    // the film's end does not wait for a subtitle moved past it
    override fun isEnded() = super.isEnded() || (isCurrentStreamFinal && hasReadStreamToEnd())
}
