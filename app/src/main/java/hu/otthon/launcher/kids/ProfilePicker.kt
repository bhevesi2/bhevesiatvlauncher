package hu.otthon.launcher.kids

import hu.otthon.launcher.ui.HasPane
import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.core.Listener
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label

/**
 * "Who's watching?": the profiles as big round avatars, shown when the TV wakes up or starts.
 * The grown-ups are the profiles of the Magnus server when the TV is connected to one ([MagnusPeople]).
 * The grown-ups' profile asks for the PIN; the kids' opens straight away. Back does nothing here.
 */
class ProfilePicker(private val act: Activity, private val onPick: (kids: Boolean, person: Listener?) -> Unit) : FrameLayout(act) {
    private val row = LinearLayout(act)
    private val items = ArrayList<View>()
    private val note: TextView

    /** The whole screen behind one sheet of glass, once the home screen's background has been copied. */
    private val glass = (act as? HasPane)?.pane?.under(this, 0f)?.apply { depth = 0x99 }
    private val dark = android.graphics.drawable.GradientDrawable(
        android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(0xF2070910.toInt(), 0xE60E1220.toInt(), 0xF2070910.toInt())
    )

    private companion object {
        const val KID = -1
    }

    init {
        isClickable = true
        isFocusable = false
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        col.addView(act.label("Who's watching?", 34f, C.TEXT, light = true).apply { gravity = Gravity.CENTER; letterSpacing = -0.01f })
        row.orientation = LinearLayout.VERTICAL
        row.gravity = Gravity.CENTER
        row.clipChildren = false
        col.addView(row, LinearLayout.LayoutParams(-2, -2).apply { topMargin = act.dp(44f) })
        note = act.label("", 13f, C.TEXT3).apply { gravity = Gravity.CENTER; alpha = 0f }
        col.addView(note, LinearLayout.LayoutParams(-2, -2).apply { topMargin = act.dp(30f) })
        addView(col, LayoutParams(-2, -2, Gravity.CENTER))
        clipChildren = false
        col.clipChildren = false
    }

    /** What is on the screen: the same is not built again. */
    private var shown: Any? = null

    /** The profiles, after something about them has changed; the cursor stays on the same one. */
    fun update(k: Kids) {
        if (visibility != View.VISIBLE) return
        if (shown != what(k)) fill(k)
        // the screen under it may have been built again, and taken the cursor
        if (items.none { it.isFocused }) (items.firstOrNull { it.tag == at } ?: items.firstOrNull())?.requestFocus()
    }

    /** The profile the cursor was on last. */
    private var at: Any? = null

    private fun what(k: Kids) = listOf(k, MagnusPeople.grown(act, k), MagnusPeople.grown(act, k).map { MagnusPeople.face(act, it.picture) != null })

    /** The grown-ups (the profiles of the Magnus server, when there is one), then the kids. */
    private fun fill(k: Kids) {
        shown = what(k)
        row.removeAllViews()
        items.clear()
        val people = MagnusPeople.grown(act, k).ifEmpty { listOf(null) }
        val count = people.size + if (k.on) 1 else 0
        // up to three stand wide apart; more of them come closer, and into several rows
        val size = if (count <= 3) Size(136f, 180f, 64f, 3) else if (count <= 6) Size(104f, 132f, 12f, 6) else Size(80f, 116f, 6f, 7)
        val all = people.map { p -> item(MagnusPeople.avatar(act, p, k), MagnusPeople.name(p, k), p?.id ?: 0, size) { onPick(false, p) } } +
            if (k.on) listOf(item(KidsLook.kidAvatar(act, k), k.name, KID, size) { onPick(true, null) }) else emptyList()
        for (line in all.chunked(size.across)) {
            val r = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; clipChildren = false }
            line.forEachIndexed { i, v -> r.addView(v, LinearLayout.LayoutParams(-2, -2).apply { if (i > 0) leftMargin = act.dp(size.gap) }) }
            row.addView(r, LinearLayout.LayoutParams(-2, -2).apply { if (row.childCount > 0) topMargin = act.dp(18f) })
        }
    }

    private class Size(val picture: Float, val name: Float, val gap: Float, val across: Int)

    fun show(k: Kids, kidsLast: Boolean) {
        fill(k)
        background = glass?.takeIf { it.picture != null } ?: dark
        visibility = View.VISIBLE
        alpha = 0f
        animate().alpha(1f).setDuration(260).start()
        row.translationY = act.dp(16f).toFloat()
        row.animate().translationY(0f).setDuration(420).setInterpolator(Motion.EASE).start()
        val last = if (kidsLast) KID else MagnusPeople.current(act, k)?.id
        (items.firstOrNull { it.tag == last } ?: items.firstOrNull())?.requestFocus()
    }

    fun hide() {
        animate().alpha(0f).setDuration(200).withEndAction { visibility = View.GONE }.start()
    }

    /**
     * The cursor stays on the profiles: nothing under the picker (the home screen's apps) can be
     * reached while a profile is being chosen, or while the PIN is asked for.
     */
    override fun focusSearch(focused: View?, direction: Int): View? =
        android.view.FocusFinder.getInstance().findNextFocus(this, focused, direction) ?: focused

    fun owns(v: View?): Boolean {
        var p: View? = v
        while (p != null) {
            if (p === this) return true
            p = p.parent as? View
        }
        return false
    }

    fun focusFirst() {
        items.firstOrNull()?.requestFocus()
    }

    fun say(text: String) {
        note.text = text
        note.animate().cancel()
        note.alpha = 1f
        note.animate().alpha(0f).setStartDelay(2600).setDuration(400).start()
    }

    private fun item(avatar: Drawable, name: String, id: Int, size: Size, click: () -> Unit): LinearLayout {
        val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; clipChildren = false }
        val ring = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setStroke(act.dp(4f), Color.WHITE)
        }
        val img = ImageView(act).apply {
            setImageDrawable(avatar)
            isFocusable = true
            isClickable = true
            contentDescription = name
            tag = id
            setPadding(act.dp(8f), act.dp(8f), act.dp(8f), act.dp(8f))
            setOnClickListener { click() }
        }
        val label = act.label(name, if (size.across == 3) 18f else 15f, C.TEXT3).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; gravity = Gravity.CENTER; setPadding(0, act.dp(16f), 0, 0) }
        img.setOnFocusChangeListener { v, f ->
            if (f) at = id
            v.foreground = if (f) ring else null
            val s = if (f) 1.1f else 1f
            v.animate().scaleX(s).scaleY(s).setDuration(if (f) 320 else 180)
                .setInterpolator(if (f && Motion.level == Motion.FULL) OvershootInterpolator(1.8f) else Motion.EASE).start()
            label.setTextColor(if (f) C.TEXT else C.TEXT3)
            label.typeface = if (f) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.create("sans-serif", Typeface.NORMAL)
        }
        box.addView(img, LinearLayout.LayoutParams(act.dp(size.picture), act.dp(size.picture)))
        box.addView(label, LinearLayout.LayoutParams(act.dp(size.name), -2))
        items.add(img)
        return box
    }
}
