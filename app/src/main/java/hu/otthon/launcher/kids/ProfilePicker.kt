package hu.otthon.launcher.kids

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label

/**
 * "Who's watching?": the profiles as big round avatars, shown when the TV wakes up or starts.
 * The grown-ups' profile asks for the PIN; the kids' opens straight away. Back does nothing here.
 */
class ProfilePicker(private val act: Activity, private val onPick: (kids: Boolean) -> Unit) : FrameLayout(act) {
    private val row = LinearLayout(act)
    private val items = ArrayList<View>()
    private val note: TextView

    init {
        isClickable = true
        isFocusable = false
        background = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xF2070910.toInt(), 0xE60E1220.toInt(), 0xF2070910.toInt())
        )
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        col.addView(act.label("Who's watching?", 34f, C.TEXT, light = true).apply { letterSpacing = -0.01f })
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER
        row.clipChildren = false
        col.addView(row, LinearLayout.LayoutParams(-2, -2).apply { topMargin = act.dp(44f) })
        note = act.label("", 13f, C.TEXT3).apply { gravity = Gravity.CENTER; alpha = 0f }
        col.addView(note, LinearLayout.LayoutParams(-2, -2).apply { topMargin = act.dp(30f) })
        addView(col, LayoutParams(-2, -2, Gravity.CENTER))
        clipChildren = false
        col.clipChildren = false
    }

    fun show(k: Kids, kidsLast: Boolean) {
        row.removeAllViews()
        items.clear()
        val grown = item(KidsLook.grownAvatar(act, k), k.mainName) { onPick(false) }
        val kid = item(KidsLook.kidAvatar(act, k), k.name) { onPick(true) }
        row.addView(grown)
        row.addView(kid, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = act.dp(64f) })
        visibility = View.VISIBLE
        alpha = 0f
        animate().alpha(1f).setDuration(260).start()
        row.translationY = act.dp(16f).toFloat()
        row.animate().translationY(0f).setDuration(420).setInterpolator(Motion.EASE).start()
        (if (kidsLast) kid else grown).getChildAt(0).requestFocus()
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

    private fun item(avatar: Drawable, name: String, click: () -> Unit): LinearLayout {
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
            setPadding(act.dp(8f), act.dp(8f), act.dp(8f), act.dp(8f))
            setOnClickListener { click() }
        }
        val label = act.label(name, 18f, C.TEXT3).apply { gravity = Gravity.CENTER; setPadding(0, act.dp(16f), 0, 0) }
        img.setOnFocusChangeListener { v, f ->
            v.foreground = if (f) ring else null
            val s = if (f) 1.1f else 1f
            v.animate().scaleX(s).scaleY(s).setDuration(if (f) 320 else 180)
                .setInterpolator(if (f && Motion.level == Motion.FULL) OvershootInterpolator(1.8f) else Motion.EASE).start()
            label.setTextColor(if (f) C.TEXT else C.TEXT3)
            label.typeface = if (f) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.create("sans-serif", Typeface.NORMAL)
        }
        box.addView(img, LinearLayout.LayoutParams(act.dp(136f), act.dp(136f)))
        box.addView(label, LinearLayout.LayoutParams(act.dp(180f), -2))
        items.add(img)
        return box
    }
}
