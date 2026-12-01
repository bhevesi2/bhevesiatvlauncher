package hu.otthon.launcher.settings

import hu.otthon.launcher.base.Guard
import hu.otthon.launcher.SettingsActivity

/**
 * One part of the settings: its page in the left-hand menu ([root]) and the pages one level down
 * ([sub]). A part builds its rows with the screen's tools (rows, toggles, lists, [SettingsActivity.edit])
 * inside `with(ui)`, and keeps its own state; it knows nothing of the other parts but their names.
 */
abstract class SettingsPart(protected val ui: SettingsActivity) {
    /** The part's name, in the log and for [Guard]. */
    val part: String = javaClass.simpleName

    /** Builds a page of this part behind its wall; false when it failed (the rest of the settings work on). */
    fun build(page: () -> Unit): Boolean = Guard.run(part, page)

    /** The part's page in the menu. */
    abstract fun root()

    /** A page one level down by key, as (title, build); null: not one of this part's. */
    open fun sub(key: String): Pair<String, () -> Unit>? = null
}
