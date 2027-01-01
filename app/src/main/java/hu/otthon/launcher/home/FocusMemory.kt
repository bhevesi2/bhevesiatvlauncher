package hu.otthon.launcher.home

import android.view.View
import android.view.ViewGroup
import hu.otthon.launcher.HomeActivity

/** Where the focus goes back to on the home screen: the tile or button left last, after a screen closes or the screen is rebuilt. */
class FocusMemory(h: HomeActivity) : HomePart(h) {
    /** The cursor's place on the home screen: a favourite, or with the row hidden the first button at the bottom. */
    /** The button ("slot:id", "scene:i") the cursor goes to after the screen is rebuilt for a change made on it. */
    internal var focusTag: String? = null

    /** The cursor's place before an app came to the front ([onPause]); used once, when the TV comes back. */
    internal var returnTo: String? = null

    fun focusHome(fav: Int = 0) = guard { focusHomeUnguarded(fav) }

    private fun focusHomeUnguarded(fav: Int) {
        with(h) {
            focusTag?.let { t ->
                focusTag = null
                rootView.findViewWithTag<View>(t)?.let { if (it.requestFocus()) return }
            }
            returnTo?.let { t -> rootView.findViewWithTag<View>(t)?.let { if (it.requestFocus()) return } }
            if (metro.on && metro.first()?.requestFocus() == true) return
            if (cfg.favoritesRow && favRow.childCount > 0) {
                val v = favRow.getChildAt(fav.coerceIn(0, favRow.childCount - 1))
                if (v.isFocusable && v.requestFocus()) return
            }
            fun first(v: View): View? {
                if (v.visibility != View.VISIBLE) return null
                if (v.isFocusable) return v
                if (v is ViewGroup) for (i in 0 until v.childCount) first(v.getChildAt(i))?.let { return it }
                return null
            }
            (first(bottom) ?: first(topButtons))?.requestFocus()
    }
    }
}
