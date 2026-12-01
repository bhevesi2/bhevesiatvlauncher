package hu.otthon.launcher.kids

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.core.Schema

/** Writes the kids profile part of config.json. */
object KidsStore {
    fun edit(ctx: Context, block: (JSONObject) -> Unit) = ConfigStore.edit(ctx) { r -> block(ConfigStore.obj(r, Schema.KIDS)) }

    fun setApps(ctx: Context, apps: List<String>) = edit(ctx) { k -> k.put(Schema.Kids.APPS, JSONArray().apply { apps.forEach { put(it) } }) }
}
