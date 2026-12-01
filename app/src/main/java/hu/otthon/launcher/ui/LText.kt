package hu.otthon.launcher.ui

import android.content.Context
import android.widget.TextView
import java.time.format.DateTimeFormatter
import java.util.Locale
import hu.otthon.launcher.base.Lang

/** A TextView that shows its text in the launcher's language, also when it is set later. */
class LText(ctx: Context) : TextView(ctx) {
    /**
     * Set once this view has really taken a text. Until then nothing is skipped: TextView makes
     * the text it measures and draws only in setText, and a label made with "" (the same as the
     * empty text TextView starts with) would otherwise never get one and crash when measured.
     */
    private var taken = false

    override fun setText(text: CharSequence?, type: BufferType?) {
        val t = if (text is String) Lang.tr(text) else text
        // the same words again (a live state that did not change): no new layout for the whole screen
        val cur: CharSequence? = getText()
        if (taken && t is String && cur != null && cur !is android.text.Spanned && cur.length == t.length && cur.toString() == t) return
        super.setText(t, type)
        taken = true
    }
}
