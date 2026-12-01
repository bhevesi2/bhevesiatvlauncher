package hu.otthon.launcher.apps

import android.content.Context
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.Prefs

object FavStore {
    private const val KEY = "favorites"

    fun get(ctx: Context, cfg: Config): MutableList<String> {
        val s = Prefs.of(ctx).getString(KEY, null) ?: return cfg.favorites.toMutableList()
        return s.split(',').filter { it.isNotBlank() }.toMutableList()
    }

    fun set(ctx: Context, list: List<String>) {
        Prefs.of(ctx).edit().putString(KEY, list.joinToString(",")).apply()
    }

    fun reset(ctx: Context) {
        Prefs.of(ctx).edit().remove(KEY).apply()
    }

    /** The favourites' apps, a folder's apps in its place (for the order of the recommendations). */
    fun apps(ctx: Context, cfg: Config): List<String> {
        val folders = Folders.all(ctx)
        return get(ctx, cfg).flatMap { t ->
            if (Folders.isToken(t)) folders.firstOrNull { it.id == Folders.idOf(t) }?.apps ?: emptyList() else listOf(t)
        }.distinct()
    }
}
