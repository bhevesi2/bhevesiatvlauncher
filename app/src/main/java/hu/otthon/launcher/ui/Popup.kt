package hu.otthon.launcher.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.BlurMaskFilter
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.FocusFinder
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Collections
import java.util.WeakHashMap
import hu.otthon.launcher.base.Lang
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.R

/** Floating popups in the launcher's own style. */
object Popup {
    private fun shell(act: Activity, title: String, widthDp: Float): Triple<Dialog, LinearLayout, FrameLayout> {
        val d = Dialog(act, android.R.style.Theme_Translucent_NoTitleBar)
        val root = FrameLayout(act)
        root.setBackgroundColor(0xB3000000.toInt())
        val panel = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = Look.panel(act)
            setPadding(act.dp(16f), act.dp(16f), act.dp(16f), act.dp(14f))
        }
        panel.addView(act.label(title, 15f, C.TEXT, bold = true).apply {
            setPadding(act.dp(4f), 0, act.dp(4f), act.dp(10f))
        })
        FocusGlide.install(panel)
        root.addView(panel, FrameLayout.LayoutParams(act.dp(widthDp), -2, Gravity.CENTER))
        d.setContentView(root)
        d.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        d.window?.setWindowAnimations(0)
        if (Motion.level != Motion.OFF) {
            val full = Motion.level == Motion.FULL
            panel.alpha = 0f
            if (full) {
                panel.scaleX = 0.95f
                panel.scaleY = 0.95f
            }
            d.setOnShowListener {
                panel.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(if (full) 180L else 120L)
                    .setInterpolator(DecelerateInterpolator(2f)).withLayer().start()
            }
        }
        return Triple(d, panel, root)
    }

    fun menu(act: Activity, title: String, items: List<String>, selected: Int = -1, onClose: (() -> Unit)? = null, onPick: (Int) -> Unit) {
        val (d, panel, _) = shell(act, title, 340f)
        if (onClose != null) d.setOnDismissListener { onClose() }
        val list = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        var first: View? = null
        items.forEachIndexed { i, s ->
            val row = RowView(act, s, null, if (selected >= 0) i == selected else null)
            row.setOnClickListener { d.dismiss(); onPick(i) }
            list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { if (i > 0) topMargin = act.dp(4f) })
            if (i == selected || first == null) first = row
        }
        val scroll = ColScroller(act).apply { addView(list) }
        val maxH = act.dp(360f)
        val wanted = items.size * act.dp(38f)
        panel.addView(scroll, LinearLayout.LayoutParams(-1, if (wanted > maxH) maxH else -2))
        d.show()
        first?.requestFocus()
    }

    fun text(act: Activity, title: String, initial: String, hint: String = "", onDone: (String) -> Unit) {
        val (d, panel, _) = shell(act, title, 460f)
        val edit = EditText(act).apply {
            setText(initial)
            setSelection(initial.length)
            this.hint = Lang.tr(hint)
            setHintTextColor(0x66FFFFFF)
            setTextColor(C.TEXT)
            textSize = 13f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_DONE
            setSingleLine(true)
            background = rounded(0x1FFFFFFF, act.dp(Look.R_SMALL).toFloat(), 1, C.BORDER)
            setPadding(act.dp(12f), act.dp(10f), act.dp(12f), act.dp(10f))
        }
        panel.addView(edit, LinearLayout.LayoutParams(-1, -2))
        val save = RowView(act, "Save")
        val cancel = RowView(act, "Cancel")
        save.setOnClickListener { d.dismiss(); onDone(edit.text.toString().trim()) }
        cancel.setOnClickListener { d.dismiss() }
        edit.setOnEditorActionListener { _, _, _ -> save.requestFocus(); true }
        panel.addView(save, LinearLayout.LayoutParams(-1, -2).apply { topMargin = act.dp(10f) })
        panel.addView(cancel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = act.dp(4f) })
        d.show()
        edit.requestFocus()
    }
}
