package hu.otthon.launcher.media

import android.app.Activity
import android.content.Context
import android.widget.Toast
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.core.Chapter
import hu.otthon.launcher.core.Chapters
import hu.otthon.launcher.core.Downmix
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.ui.Popup

/** How much later (or earlier) a film's subtitles come, remembered for the last films it was set for. */
object SubtitleShift {
    private const val PREF = "sub_shift"
    private fun all(ctx: Context): LinkedHashMap<Long, Long> {
        val out = LinkedHashMap<Long, Long>()
        for (p in Prefs.of(ctx).getString(PREF, "").orEmpty().split(',')) {
            val (id, ms) = p.split(':').takeIf { it.size == 2 } ?: continue
            out[id.toLongOrNull() ?: continue] = ms.toLongOrNull() ?: continue
        }
        return out
    }
    fun of(ctx: Context, id: Long): Long = all(ctx)[id] ?: 0L
    fun set(ctx: Context, id: Long, ms: Long) {
        val m = all(ctx)
        m.remove(id)
        if (ms != 0L) m[id] = ms
        Prefs.of(ctx).edit().putString(PREF, m.entries.toList().takeLast(40).joinToString(",") { "${it.key}:${it.value}" }).commit()
    }
    /** What can be chosen: finer near none. */
    val STEPS: List<Long> = ((0L..2000L step 250) + (2500L..5000L step 500) + (6000L..15000L step 1000) + listOf(20_000L, 30_000L, 45_000L, 60_000L)).let { l -> l.reversed().map { -it } + l.drop(1) }
}

/** The lists both players open with ▲. A choice made in one closes it; Back too. */
object FilmMenu {
    class Entry(val text: String, val act: () -> Unit)

    fun open(act: Activity, title: String, entries: List<Entry>) =
        Popup.menu(act, Lang.tr(title), entries.map { it.text }) { i -> entries.getOrNull(i)?.act?.invoke() }

    fun toast(ctx: Context, text: String) = Toast.makeText(ctx, Lang.tr(text), Toast.LENGTH_LONG).show()

    private fun <T> pick(act: Activity, title: String, values: List<T>, now: T, name: (T) -> String, chosen: (T) -> Unit) =
        Popup.menu(act, Lang.tr(title), values.map(name), values.indexOf(now)) { i -> values.getOrNull(i)?.let { if (it != now) chosen(it) } }

    private fun seconds(ms: Long) = if (ms == 0L) Lang.tr("As in the film") else (if (ms > 0) "+" else "−") +
        String.format(if (ms % 1000 == 0L) "%.0f" else if (ms % 500 == 0L) "%.1f" else "%.2f", Math.abs(ms) / 1000.0) + " s"

    fun shiftText(ms: Long) = Lang.tr("Timing") + ": " + seconds(ms)
    fun shift(act: Activity, now: Long, chosen: (Long) -> Unit) =
        pick(act, "Subtitles later (+) or earlier (−)", SubtitleShift.STEPS, now, ::seconds, chosen)

    fun delayText(ctx: Context) = Lang.tr("Sound delay") + ": " + FilmSound.ms(FilmSound.delay(ctx))
    fun delay(act: Activity, chosen: (Int) -> Unit) =
        pick(act, "Sound later (+) or earlier (−)", (-Downmix.DELAY_MOST..Downmix.DELAY_MOST step Downmix.DELAY_STEP).toList(), FilmSound.delay(act), { FilmSound.ms(it) }) {
            FilmSound.setDelay(act, it); chosen(it)
        }

    fun mixText(ctx: Context) = Lang.tr("Surround in stereo") + ": " + Lang.tr(FilmSound.name(FilmSound.mode(ctx)))
    fun mix(act: Activity, chosen: (String) -> Unit) =
        pick(act, "Surround in stereo", FilmSound.NAMES.map { it.first }, FilmSound.mode(act), { Lang.tr(FilmSound.name(it)) }) { FilmSound.setMode(act, it); chosen(it) }

    /** The subtitles' size, place and plate; [changed] after each choice. */
    fun looks(act: Activity, changed: () -> Unit): List<Entry> = listOf(
        Entry(Lang.tr("Size") + ": " + Lang.tr(FilmSubtitles.SIZE_NAMES[FilmSubtitles.size(act)])) {
            pick(act, "Size", FilmSubtitles.SIZES.indices.toList(), FilmSubtitles.size(act), { Lang.tr(FilmSubtitles.SIZE_NAMES[it]) }) { FilmSubtitles.setSize(act, it); changed() }
        },
        Entry(Lang.tr("Place") + ": " + Lang.tr(FilmSubtitles.PLACE_NAMES[FilmSubtitles.place(act)])) {
            pick(act, "Place", FilmSubtitles.PLACES.indices.toList(), FilmSubtitles.place(act), { Lang.tr(FilmSubtitles.PLACE_NAMES[it]) }) { FilmSubtitles.setPlace(act, it); changed() }
        },
        Entry(Lang.tr("Dark background") + ": " + Lang.tr(if (FilmSubtitles.plate(act)) "On" else "Off")) { FilmSubtitles.setPlate(act, !FilmSubtitles.plate(act)); changed() },
    )

    fun chapters(act: Activity, list: List<Chapter>, at: Long, time: (Long) -> String, seek: (Long) -> Unit) =
        Popup.menu(act, Lang.tr("Chapters"), list.mapIndexed { i, c -> time(c.at) + "  " + c.name.ifBlank { Lang.tr("Chapter ${i + 1}") } }, Chapters.index(list, at)) { i ->
            list.getOrNull(i)?.let { seek(it.at) }
        }

    /** Looks for subtitles on OpenSubtitles, lets one be chosen, keeps it; [done] with its file's name. */
    fun download(act: Activity, src: MediaLib.Source, item: MediaLib.Item, done: (String) -> Unit) {
        val app = act.applicationContext
        if (!OpenSubtitles.ready(app)) { toast(act, "Set up OpenSubtitles first: Settings › Films"); return }
        toast(act, "Looking for subtitles…")
        fun <T> away(work: () -> T, then: (T) -> Unit) = Bg.slow({
            try { work() to null } catch (e: OpenSubtitles.Trouble) { null to e.message }
        }) { r ->
            if (act.isFinishing) return@slow
            val got = r?.first
            if (got != null) then(got) else toast(act, r?.second ?: "OpenSubtitles does not answer.")
        }
        val languages = if (Lang.hu) listOf("hu", "en") else listOf("en", "hu")
        away({ OpenSubtitles.search(app, src, item, MediaLib.tmdbOf(app, item.id), languages) }) { hits ->
            if (hits.isEmpty()) { toast(act, "No subtitles found for this film."); return@away }
            Popup.menu(act, Lang.tr("Download subtitles"), hits.map { h ->
                java.util.Locale(h.language).getDisplayLanguage(java.util.Locale(if (Lang.hu) "hu" else "en")) + (if (h.exact) " · " + Lang.tr("made for this file") else "") +
                    (if (h.ai) " · " + Lang.tr("machine translation") else "") + " · " + h.release
            }) { i ->
                val hit = hits.getOrNull(i) ?: return@menu
                toast(act, "Downloading…")
                away({ OpenSubtitles.download(app, src, item, hit) }) { (name, left) ->
                    if (left >= 0) toast(act, Lang.tr("Subtitle downloaded. Left today: ") + left) else toast(act, "Subtitle downloaded.")
                    done(name)
                }
            }
        }
    }
}
