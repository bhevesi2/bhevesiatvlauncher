package hu.otthon.launcher.photos

import android.content.Context
import android.content.Intent
import hu.otthon.launcher.PhotoViewerActivity
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.core.Immich
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.core.Schema
import hu.otthon.launcher.media.Reco
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/**
 * "On this day" among the home screen's recommendations: the photos taken on this day in earlier
 * years, newest years first. Finding them takes a few questions to the photo server, so the home
 * screen only reads what was found last ([row]); the finding is done on a slow thread, at most
 * every few hours, and the row shows the next time the home screen reads its rows.
 */
object PhotoReco {
    const val ROW = "photos/today"
    private const val MAX = 24

    private fun file(ctx: Context) = File(ctx.cacheDir, "photos/today.json")

    @Volatile private var finding = false

    /** The row, from what was found today; null when there is nothing (or it is off). Background thread, quick. */
    fun row(ctx: Context): Reco.Row? {
        if (!Photos.ready(ctx) || !Schema.photosHomeRow.get(ConfigStore.read(ctx))) return null
        val today = LocalDate.now().toString()
        val whose = Photos.whose(ctx)
        val kept = try { JSONObject(file(ctx).readText()) } catch (e: Exception) { null }
        val fresh = kept != null && kept.optString("date") == today && kept.optString("whose") == whose &&
            System.currentTimeMillis() - kept.optLong("at", 0L) < 6 * 3600_000L
        if (!fresh) findSoon(ctx, today, whose)
        if (kept == null || kept.optString("date") != today || kept.optString("whose") != whose) return null
        val items = kept.optJSONArray("items") ?: return null
        val programs = ArrayList<Reco.Program>()
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            val pic = o.optString("file", "").ifBlank { null } ?: continue
            if (!File(pic).exists()) continue
            // straight to the photo, among that day's ones (the viewer reads them from here)
            val open = Intent(ctx, PhotoViewerActivity::class.java).putExtra("today", o.optString("id"))
                .toUri(Intent.URI_INTENT_SCHEME)
            programs.add(Reco.Program(
                id = -1000L - i, pkg = ctx.packageName,
                title = Lang.tr(Immich.yearsAgo(o.optInt("ago", 1))),
                subtitle = o.optString("caption", ""),
                description = "", image = "file://$pic",
                aspect = o.optDouble("ratio", 1.5).toFloat().coerceIn(0.75f, 1.78f),
                intent = open, progress = 0f, weight = 0
            ))
        }
        if (programs.isEmpty()) return null
        return Reco.Row(ROW, ctx.packageName, "On this day", programs, null)
    }

    /** The photos of today's row, in its order, for the viewer. */
    fun assets(ctx: Context): List<Immich.Asset> {
        val items = try { JSONObject(file(ctx).readText()).optJSONArray("items") } catch (e: Exception) { null } ?: return emptyList()
        return (0 until items.length()).mapNotNull { i ->
            val o = items.optJSONObject(i) ?: return@mapNotNull null
            Immich.Asset(
                id = o.optString("id", "").ifBlank { null } ?: return@mapNotNull null,
                owner = o.optString("owner", ""),
                image = o.optBoolean("image", true),
                ratio = o.optDouble("ratio", 1.0).toFloat(),
                taken = try { java.time.LocalDateTime.parse(o.optString("taken", "")) } catch (e: Exception) { null },
                duration = o.optString("duration", "").ifBlank { null },
                city = o.optString("city", "").ifBlank { null },
                country = o.optString("country", "").ifBlank { null }
            )
        }
    }

    private fun findSoon(ctx: Context, today: String, whose: String) {
        if (finding) return
        finding = true
        val app = ctx.applicationContext
        Bg.slow({ find(app, today, whose) }) { finding = false }
    }

    /** Asks the server and keeps what it found, with the pictures already on the TV's storage. */
    private fun find(ctx: Context, today: String, whose: String) {
        val found = Photos.onThisDay(ctx, whose, LocalDate.parse(today))
        val names = Photos.names(ctx)
        val items = JSONArray()
        // a few from each year, the photos before the videos
        val picks = found.entries.flatMap { (ago, list) -> list.sortedBy { if (it.image) 0 else 1 }.take(6).map { ago to it } }.take(MAX)
        for ((ago, a) in picks) {
            val f = try { Photos.file(ctx, a.id, Immich.BIG) } catch (e: Exception) { null } ?: continue
            items.put(JSONObject()
                .put("id", a.id).put("ago", ago).put("file", f.path).put("ratio", a.ratio.toDouble())
                .put("owner", a.owner).put("image", a.image).put("taken", a.taken?.toString() ?: "")
                .put("duration", a.duration ?: "").put("city", a.city ?: "").put("country", a.country ?: "")
                .put("caption", Immich.caption(a, if (names.size > 1) names[a.owner] else null)))
        }
        val out = JSONObject().put("date", today).put("whose", whose).put("at", System.currentTimeMillis()).put("items", items)
        file(ctx).parentFile?.mkdirs()
        file(ctx).writeText(out.toString())
    }
}
