package hu.otthon.launcher.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.text.style.ReplacementSpan
import android.view.Gravity
import android.widget.TextView

/**
 * Material Design Icons, the icon set of Home Assistant ("mdi:sofa"), from the font in the assets
 * (assets/mdi, Pictogrammers Free License). The names are read once, on first use, off the main
 * thread if [warm] was called in time.
 */
object Mdi {
    @Volatile private var face: Typeface? = null
    @Volatile private var names: HashMap<String, Int>? = null

    fun typeface(ctx: Context): Typeface {
        face?.let { return it }
        synchronized(this) {
            face?.let { return it }
            val t = try { Typeface.createFromAsset(ctx.applicationContext.assets, "mdi/mdi.ttf") } catch (e: Exception) { Typeface.DEFAULT }
            face = t
            return t
        }
    }

    /** Loads the font and the names; call from a background thread before the first icon is drawn. */
    fun warm(ctx: Context) {
        typeface(ctx)
        map(ctx)
    }

    private fun map(ctx: Context): HashMap<String, Int> {
        names?.let { return it }
        synchronized(this) {
            names?.let { return it }
            val m = HashMap<String, Int>(9000)
            try {
                ctx.applicationContext.assets.open("mdi/names.txt").bufferedReader().useLines { lines ->
                    for (l in lines) {
                        val sp = l.indexOf(' ')
                        if (sp > 0) m[l.substring(0, sp)] = l.substring(sp + 1).toInt(16)
                    }
                }
            } catch (e: Exception) { }
            names = m
            return m
        }
    }

    /** The character for "mdi:name" (or "name"); null when the set has no such icon. */
    fun glyph(ctx: Context, icon: String?): String? {
        if (icon.isNullOrBlank()) return null
        val i = icon.trim()
        // "hass:" is the old name of the same set; phu:, si: and other sets are not in the font
        val n = i.removePrefix("mdi:").removePrefix("hass:")
        if (i.contains(':') && !i.startsWith("mdi:") && !i.startsWith("hass:")) return null
        val cp = map(ctx)[n] ?: return null
        return String(Character.toChars(cp))
    }
}

/** A round icon in the Home Assistant font: a TextView, so it takes a colour like text. */
class IconView(ctx: Context, sizeSp: Float) : TextView(ctx) {
    init {
        typeface = Mdi.typeface(ctx)
        textSize = sizeSp
        includeFontPadding = false
        gravity = Gravity.CENTER
        setTextColor(C.TEXT)
    }

    var icon: String? = null
        set(v) {
            if (v == field) return
            field = v
            text = Mdi.glyph(context, v) ?: Mdi.glyph(context, "mdi:help-circle-outline") ?: ""
        }
}

/** An icon inside running text (markdown's <ha-icon>): drawn in the icon font, centred on the line. */
class IconSpan(private val face: Typeface, private val glyph: String, private val scale: Float = 1.15f) : ReplacementSpan() {
    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        val p = TextPaint(paint)
        p.typeface = face
        p.textSize = paint.textSize * scale
        return Math.ceil(p.measureText(glyph).toDouble()).toInt()
    }

    override fun draw(c: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val p = TextPaint(paint)
        p.typeface = face
        p.textSize = paint.textSize * scale
        val fmText = paint.fontMetrics
        val fmIcon = p.fontMetrics
        // the icon's middle on the middle of the letters
        val mid = y + (fmText.ascent + fmText.descent) / 2f
        c.drawText(glyph, x, mid - (fmIcon.ascent + fmIcon.descent) / 2f, p)
    }
}
