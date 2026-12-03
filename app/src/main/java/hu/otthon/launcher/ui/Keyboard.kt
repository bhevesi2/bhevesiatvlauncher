package hu.otthon.launcher.ui

import android.content.Context
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText

/**
 * The on-screen keyboard of a text field. On a TV it covers half the screen and does not go by
 * itself when the typing is done: it is put away when Done/Enter is pressed (the focus going on
 * to [next], the button to press) and whenever the field loses the focus.
 */
object Keyboard {
    fun hide(v: View) {
        try {
            (v.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0)
        } catch (e: Exception) { }
    }

    fun putAwayOnDone(edit: EditText, next: () -> View?) {
        edit.setOnEditorActionListener { _, _, _ ->
            hide(edit)
            next()?.requestFocus()
            true
        }
        edit.setOnFocusChangeListener { _, has -> if (!has) hide(edit) }
    }
}
