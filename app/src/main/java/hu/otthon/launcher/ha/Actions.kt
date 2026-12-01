package hu.otthon.launcher.ha

import hu.otthon.launcher.base.HaItem

/** What pressing OK on an entity does. */
object Actions {
    enum class Kind { TOGGLE, RUN, SELECT, VACUUM, NONE }

    fun kind(item: HaItem): Kind = if (item.ro) Kind.NONE else when (item.domain) {
        "switch", "light", "input_boolean", "fan", "automation" -> Kind.TOGGLE
        "scene", "script", "button", "input_button" -> Kind.RUN
        "input_select", "select" -> Kind.SELECT
        "vacuum" -> Kind.VACUUM
        else -> Kind.NONE
    }

    /** Runs the default action for toggles and one-shot entities. Background thread only. */
    fun fire(client: HaApi, item: HaItem) {
        when (item.domain) {
            "scene", "script" -> client.call(item.domain, "turn_on", item.entity)
            "button", "input_button" -> client.call(item.domain, "press", item.entity)
            else -> client.call("homeassistant", "toggle", item.entity)
        }
    }
}
