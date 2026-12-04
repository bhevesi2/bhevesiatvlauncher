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

    /**
     * The library's folders for the kids. The films tile comes and goes with them: it is added to
     * the end of the allowed apps with the first folder (then it can be moved like an app) and
     * taken off with the last.
     */
    fun setLibrary(ctx: Context, folders: List<String>, apps: List<String>) = edit(ctx) { k ->
        k.put(Schema.Kids.LIBRARY, JSONArray().apply { folders.forEach { put(it) } })
        val list = apps.toMutableList()
        if (folders.isEmpty()) list.remove(KidsLibrary.PKG) else if (KidsLibrary.PKG !in list) list.add(KidsLibrary.PKG)
        k.put(Schema.Kids.APPS, JSONArray().apply { list.forEach { put(it) } })
    }
}
