package hu.otthon.launcher.lovelace

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.IconSpan
import hu.otthon.launcher.ui.Mdi

/**
 * The markdown of Home Assistant's markdown card, as far as a TV needs it: headings, bold and
 * italics, lists, quotes, simple tables, line breaks, and <ha-icon> icons inside the text.
 */
object LoveMarkdown {
    private val ICON = Regex("<ha-icon[^>]*icon=[\"']([^\"']+)[\"'][^>]*>(?:\\s*</ha-icon>)?", RegexOption.IGNORE_CASE)
    private val BR = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
    private val BOLD_TAG = Regex("</?(b|strong)>", RegexOption.IGNORE_CASE)
    private val ITALIC_TAG = Regex("</?(i|em)>", RegexOption.IGNORE_CASE)
    private val TAG = Regex("</?[a-zA-Z][^>]*>")
    private val LINK = Regex("\\[([^\\]]*)]\\([^)]*\\)")
    private const val ICON_MARK = ''

    fun render(ctx: Context, src: String): CharSequence {
        val icons = ArrayList<String>()
        var s = src.replace("\r", "")
        s = ICON.replace(s) { m -> icons.add(m.groupValues[1]); ICON_MARK.toString() }
        s = BR.replace(s, "\n")
        s = BOLD_TAG.replace(s, "**")
        s = ITALIC_TAG.replace(s, "*")
        s = TAG.replace(s, "")
        s = LINK.replace(s) { it.groupValues[1] }
        s = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")

        val out = SpannableStringBuilder()
        var blank = false
        for (raw in s.split('\n')) {
            val line = raw.trimEnd()
            if (line.isBlank()) {
                if (out.isNotEmpty()) blank = true
                continue
            }
            if (out.isNotEmpty()) out.append(if (blank) "\n\n" else "\n")
            blank = false
            var text = line.trimStart()
            var size = 1f
            var bold = false
            var faint = false
            when {
                text.startsWith("#### ") || text.startsWith("##### ") || text.startsWith("###### ") -> { text = text.trimStart('#').trim(); bold = true }
                text.startsWith("### ") -> { text = text.substring(4); size = 1.12f; bold = true }
                text.startsWith("## ") -> { text = text.substring(3); size = 1.32f; bold = true }
                text.startsWith("# ") -> { text = text.substring(2); size = 1.6f; bold = true }
                text.startsWith("- ") || text.startsWith("* ") || text.startsWith("+ ") -> text = "•  " + text.substring(2)
                text.startsWith(">") -> { text = text.trimStart('>').trim(); faint = true }
                text.matches(Regex("^[-*_]{3,}$")) -> text = "──────────"
                text.startsWith("|") -> {
                    if (text.matches(Regex("^\\|?[\\s:|-]+\\|?$"))) continue
                    text = text.trim('|').split('|').joinToString("     ") { it.trim() }
                }
            }
            val start = out.length
            inline(out, text)
            val end = out.length
            if (size != 1f) out.setSpan(RelativeSizeSpan(size), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (bold) out.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (faint) out.setSpan(ForegroundColorSpan(C.TEXT3), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        // the icons, in the order they were found
        if (icons.isNotEmpty()) {
            val face = Mdi.typeface(ctx)
            var k = 0
            for (i in 0 until out.length) {
                if (out[i] != ICON_MARK) continue
                val g = Mdi.glyph(ctx, icons.getOrNull(k++)) ?: continue
                out.setSpan(IconSpan(face, g), i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return out
    }

    /** **bold**, __bold__, *italic*, ~~struck~~, `code`. */
    private fun inline(out: SpannableStringBuilder, text: String) {
        var i = 0
        val open = HashMap<String, Int>()
        while (i < text.length) {
            val two = if (i + 1 < text.length) text.substring(i, i + 2) else ""
            val one = text[i].toString()
            val mark = when {
                two == "**" || two == "__" || two == "~~" -> two
                one == "*" || one == "`" -> one
                else -> null
            }
            if (mark != null && (open.containsKey(mark) || text.indexOf(mark, i + mark.length) > 0)) {
                val at = open.remove(mark)
                if (at == null) {
                    open[mark] = out.length
                } else {
                    val span: Any = when (mark) {
                        "**", "__" -> StyleSpan(Typeface.BOLD)
                        "~~" -> StrikethroughSpan()
                        "`" -> TypefaceSpan("monospace")
                        else -> StyleSpan(Typeface.ITALIC)
                    }
                    if (out.length > at) out.setSpan(span, at, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                i += mark.length
                continue
            }
            out.append(text[i])
            i++
        }
    }
}
