package hu.otthon.launcher

import android.app.Activity
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.core.Chapter
import hu.otthon.launcher.core.Downmix
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.core.Previews
import hu.otthon.launcher.core.Watch
import hu.otthon.launcher.media.DelayProcessor
import hu.otthon.launcher.media.DownmixProcessor
import hu.otthon.launcher.media.MediaLib
import hu.otthon.launcher.media.OpenSubtitles
import hu.otthon.launcher.media.PlayerScreen
import hu.otthon.launcher.media.PosterCard
import hu.otthon.launcher.media.SubtitleShift
import hu.otthon.launcher.media.Tmdb
import hu.otthon.launcher.media.WatchShare
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Config as Sdk
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration

/** The film library's screens and what is drawn over a film, with a small invented library. With CINEMA_SHOTS set to a folder, pictures of them are kept there. */
@RunWith(RobolectricTestRunner::class)
@Sdk(sdk = [28], qualifiers = "w960dp-h540dp-land-television-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CinemaTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    private lateinit var nas: FolderShelf
    @org.junit.Before fun shelf() { nas = shelf(ctx) }
    @After fun english() { Lang.set("en"); hu.otthon.launcher.media.NasStore.shelf = null }

    private fun idle(ms: Long = 50) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun until(what: String, met: () -> Boolean) {
        val end = System.nanoTime() + 15_000_000_000L
        while (System.nanoTime() < end) { idle(); if (met()) return; Thread.sleep(20) }
        fail("did not happen: $what")
    }

    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun Activity.shown() = all(window.decorView).filter { it.isShown }
    private fun Activity.says(t: String) = shown().any { it is TextView && t in it.text }
    private fun Activity.press(vararg keys: Int) = keys.forEach { k ->
        for (a in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) window.decorView.rootView.let { dispatchKeyEvent(KeyEvent(a, k)) }
        idle(400)
    }

    private fun shot(v: View, name: String) {
        idle(700)
        v.viewTreeObserver.dispatchOnPreDraw()
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        val dir = System.getenv("CINEMA_SHOTS") ?: return
        File(dir).mkdirs()
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun theSettingsTellHowThePreviewsStand() {
        library()
        MediaLib.saveSources(ctx, listOf(MediaLib.Source("s1", "Films", "smb", "127.0.0.1", "films", "", "")))
        ConfigStore.edit(ctx) { it.put("language", "hu").put("performance", "high") }
        hu.otthon.launcher.base.LowRam.init(ctx)
        for ((page, words) in listOf("media" to listOf("Előnézeti kép kész", "A hálózati tárhely nem érhető el", "Előnézeti képek készítése most"), "storage" to listOf("A launcher adatai", " MB", "nas"))) {
            val c = Robolectric.buildActivity(SettingsActivity::class.java, android.content.Intent().putExtra("page", page)).setup()
            val a = c.get()
            until("$page: $words") { words.all { w -> all(a.window.decorView).any { it is TextView && w in it.text } } || (page == "storage" && a.window.decorView.let { r -> all(r).any { it is TextView && " MB" in it.text } }) }
            all(a.window.decorView).firstOrNull { it is TextView && words[0] in it.text }?.let { it.requestRectangleOnScreen(android.graphics.Rect(0, 0, it.width, 300), true) }
            shot(a.window.decorView, "settings-$page")
            c.pause().stop().destroy()
        }
        ConfigStore.edit(ctx) { it.remove("language"); it.remove("performance") }
    }

    // ---------- an invented library ----------

    private fun scene(w: Int, h: Int, hue: Float): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
        val c = Canvas(b)
        fun col(s: Float, v: Float, d: Float = 0f) = android.graphics.Color.HSVToColor(floatArrayOf((hue + d) % 360, s, v))
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, 0f, h.toFloat(), col(0.55f, 0.25f), col(0.5f, 0.85f, 40f), Shader.TileMode.CLAMP) })
        c.drawCircle(w * 0.7f, h * 0.45f, h * 0.12f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col(0.15f, 1f, 40f) })
        for (k in 0..2) c.drawPath(android.graphics.Path().apply {
            moveTo(0f, h * (0.62f + k * 0.12f))
            for (i in 0..8) lineTo(w * i / 8f, h * (0.62f + k * 0.12f) + h * 0.07f * Math.sin(i * 1.7 + k * 2 + hue).toFloat())
            lineTo(w.toFloat(), h.toFloat()); lineTo(0f, h.toFloat()); close()
        }, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col(0.6f, 0.38f - k * 0.12f) })
    }

    private fun picture(name: String, w: Int, h: Int, hue: Float): String {
        val f = nas.at("frames\\$name.jpg")
        if (!f.exists()) f.apply { parentFile!!.mkdirs() }.outputStream().use { scene(w, h, hue).compress(Bitmap.CompressFormat.JPEG, 85, it) }
        return "frame:$name.jpg"
    }

    private val names = listOf("The Silent Harbour", "Northern Lights", "A Winter Letter", "Copper Moon", "The Last Lighthouse", "Paper Boats", "Night Train East",
        "The Glass Garden", "Harbour Two", "Red Sand", "The Clockmaker", "Long Way Home", "Blue Hour", "The Orchard", "Second Summer", "Salt and Stone")

    private fun library() {
        MediaLib.saveSources(ctx, listOf(MediaLib.Source.from(JSONObject().put("id", "s1").put("kind", "usb").put("path", "/films").put("label", "Films"))!!))
        android.preference.PreferenceManager.getDefaultSharedPreferences(ctx)
        hu.otthon.launcher.base.Prefs.of(ctx).edit().putLong("media_scanned_at", System.currentTimeMillis()).commit()
        val db = MediaLib.Db.of(ctx).writableDatabase
        for (t in listOf("files", "titles", "episodes", "extras", "changed")) db.delete(t, null, null)
        val now = System.currentTimeMillis()
        fun film(id: Int, name: String, series: Boolean = false, season: Int? = null, episode: Int? = null, tmdb: Int = 100 + id, position: Long = 0) = db.insertOrThrow("files", null, ContentValues().apply {
            put("id", id); put("source", "s1"); put("path", "/films/$name${if (series) " S${season}E$episode" else ""}.mkv"); put("seen", 1)
            put("series", if (series) 1 else 0); put("title", name); put("tmdb", tmdb); put("added", now - id * 1000L)
            put("season", season); put("episode", episode); put("position", position); put("duration", 6_000_000L); put("watched", 0); put("uhd", id % 3 / 2); put("hdr", id % 2)
            if (position > 0) put("played", now - 5000)
        })
        fun title(tmdb: Int, name: String, series: Boolean = false, collection: Int = 0) {
            db.insertOrThrow("titles", null, ContentValues().apply {
                put("tmdb", tmdb); put("series", if (series) 1 else 0); put("title", name); put("original", name); put("year", 1985 + tmdb % 40); put("rating", 6.0 + tmdb % 30 / 10.0)
                put("overview", "A keeper of a remote harbour finds a letter that was never meant to arrive, and sets out over the winter sea to bring it to the one person who still waits for it.")
                put("genres", if (tmdb % 2 == 0) "Drama, Adventure" else "Comedy, Family"); put("cast_", "Anna Berg, Tom Reed"); put("runtime", 100)
                put("poster", picture("p$tmdb", 342, 513, tmdb * 47f % 360)); put("backdrop", picture("b$tmdb", 1280, 720, tmdb * 47f % 360)); put("fetched", now)
            })
            db.insertOrThrow("extras", null, ContentValues().apply {
                put("tmdb", tmdb); put("series", if (series) 1 else 0)
                put("people", """[{"n":"Anna Berg","p":"The keeper","f":""},{"n":"Tom Reed","p":"Captain","f":""},{"n":"Ida Holm","p":"The girl","f":""}]""")
                put("collection", collection); put("collection_name", if (collection > 0) "Harbour Collection" else "")
            })
        }
        names.forEachIndexed { i, n -> film(i + 1, n, position = if (i in 0..2) 2_600_000L + i * 900_000L else 0L); title(101 + i, n, collection = if (i == 0 || i == 8) 77 else 0) }
        for (e in 1..4) {
            film(50 + e, "Island Post", series = true, season = 1, episode = e, tmdb = 900)
            db.insertOrThrow("episodes", null, ContentValues().apply { put("show", 900); put("season", 1); put("episode", e); put("name", "Part $e of the tide"); put("overview", "The post boat is late again."); put("still", picture("e$e", 300, 169, e * 80f)) })
        }
        title(900, "Island Post", series = true)
    }

    // ---------- the library ----------

    @Test
    fun theLibrary() {
        ConfigStore.edit(ctx) { it.put("performance", "low"); it.put("language", if (System.getenv("CINEMA_SHOTS") != null) "hu" else "en") }
        Lang.set(if (System.getenv("CINEMA_SHOTS") != null) "hu" else "en")
        library()
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        val c = Robolectric.buildActivity(MediaActivity::class.java).setup()
        val a = c.get()
        fun focus() = a.window.decorView.findFocus()
        fun onText(t: String) = (focus() as? TextView)?.text?.contains(Lang.tr(t)) == true
        /** A button, by its words or (the header's icons) by its name. */
        fun open(t: String) = a.shown().first { it.isFocusable && ((it as? TextView)?.text?.contains(Lang.tr(t)) == true || it.contentDescription == Lang.tr(t)) }.performClick()
        /** The popup on top: its rows' words. */
        fun popup(): List<TextView> = org.robolectric.shadows.ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window?.decorView?.let { all(it).filterIsInstance<TextView>() } ?: emptyList()
        fun choose(t: String) { idle(300); val row = popup().first { t in it.text }.parent as View; row.performClick(); idle(300) }

        try { until("the offer") { onText("Continue") } } catch (e: AssertionError) { throw AssertionError("focus on ${focus()}; " + a.shown().filterIsInstance<TextView>().map { it.text }, e) }
        assertTrue(a.says("The Silent Harbour"))
        // the cursor glides between the buttons; the posters keep a frame of their own
        assertTrue(hu.otthon.launcher.ui.FocusGlide.covers(focus()!!))
        assertTrue(a.shown().filterIsInstance<PosterCard>().none { hu.otthon.launcher.ui.FocusGlide.covers(it) })
        until("pictures") { idle(300); true }
        repeat(20) { Thread.sleep(30); idle(100) }
        // the curtain is out of the way by itself; until then a button would only draw it aside
        // (its time runs from the first frame drawn, which nothing here draws by itself)
        shot(a.window.decorView, "library-curtain")
        until("the curtain gone") { all(a.window.decorView).none { it is hu.otthon.launcher.ui.Reveal } }
        shot(a.window.decorView, "library-offer")
        a.window.decorView.findFocus()
        // as a remote's arrow: first the screen's own views (a list scrolls within itself), then to the nearest
        fun move(d: Int) {
            if (a.window.decorView.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, if (d == View.FOCUS_UP) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN))) { idle(500); return }
            val f = focus(); val n = f.focusSearch(d); assertNotNull("somewhere to go", n); n.requestFocus(); idle(500)
        }
        move(View.FOCUS_DOWN)
        assertTrue("the row to continue from", (focus() as PosterCard).wide)
        move(View.FOCUS_DOWN)
        assertFalse((focus() as PosterCard).wide)
        repeat(20) { Thread.sleep(30); idle(100) }
        shot(a.window.decorView, "library-rows")
        // up again: the offer's button
        move(View.FOCUS_UP); move(View.FOCUS_UP)
        assertTrue("on ${(focus() as? TextView)?.text ?: focus()}; " + all(a.window.decorView).filter { it is TextView && "57" in it.text }.map { "$it ${it.isShown}" }, onText("Continue") || onText("What to watch?") || onText("About it"))

        // the filter
        open("Filter"); choose(Lang.tr("Genre")); choose(Lang.tr("Comedy"))
        until("the grid") { a.says("Comedy") }
        val comedies = a.shown().filterIsInstance<PosterCard>()
        assertTrue(comedies.isNotEmpty() && comedies.all { "Comedy" in it.title.genreList })
        org.robolectric.shadows.ShadowDialog.getLatestDialog().dismiss()
        repeat(20) { Thread.sleep(30); idle(100) }
        shot(a.window.decorView, "library-filter")
        a.press(KeyEvent.KEYCODE_BACK)
        until("everything again") { a.says(Lang.tr("Recently added")) && !a.isFinishing }

        // a collection opens its films, in their order
        a.shown().first { it is TextView && it.isFocusable && it.text == Lang.tr("Collections") }.performClick()
        idle(300)
        shot(a.window.decorView, "library-collections")
        all(a.window.decorView).filterIsInstance<PosterCard>().first { it.title.key == "c:77" }.performClick()
        idle(300)
        assertEquals(listOf("The Silent Harbour", "Harbour Two"), a.shown().filterIsInstance<PosterCard>().map { it.title.title })
        // back to the collections, then the films' own tab, by title
        a.press(KeyEvent.KEYCODE_BACK)
        assertTrue(a.shown().filterIsInstance<PosterCard>().all { it.title.key.startsWith("c:") })
        a.shown().first { it is TextView && it.isFocusable && it.text == Lang.tr("Films") }.performClick()
        idle(300)
        val some = a.shown().filterIsInstance<PosterCard>().map { it.title }
        assertTrue(some.isNotEmpty() && some.none { it.series })
        // by title, an article at the front left out
        val order = some.map { it.title.lowercase().removePrefix("the ").removePrefix("a ") }
        assertEquals(order.sorted(), order)
        shot(a.window.decorView, "library-films")
        a.shown().first { it is TextView && it.isFocusable && it.text == Lang.tr("Offer") }.performClick()
        idle(300)

        // tonight
        open("What to watch?"); choose("120")
        until("tonight's") { a.says(Lang.tr("For tonight")) }
        a.press(KeyEvent.KEYCODE_BACK)

        // a film's page and, from it, one like it
        all(a.window.decorView).filterIsInstance<PosterCard>().first { it.title.title == "The Silent Harbour" && !it.wide }.performClick()
        until("its page") { a.says(Lang.tr("Like this in the library")) && a.says("Ida Holm") }
        repeat(20) { Thread.sleep(30); idle(100) }
        shot(a.window.decorView, "film-page")
        a.press(KeyEvent.KEYCODE_BACK)
        assertFalse(a.isFinishing)
        all(a.window.decorView).filterIsInstance<PosterCard>().first { it.title.series }.performClick()
        until("the episodes") { a.says("Part 1 of the tide") }
        repeat(20) { Thread.sleep(30); idle(100) }
        shot(a.window.decorView, "series-page")
        a.press(KeyEvent.KEYCODE_BACK)
        a.press(KeyEvent.KEYCODE_BACK)
        assertTrue(a.isFinishing)
        c.pause().stop().destroy()
    }

    // ---------- over the film ----------

    @Test
    fun overTheFilm() {
        Lang.set(if (System.getenv("CINEMA_SHOTS") != null) "hu" else "en")
        library()
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val root = FrameLayout(a)
        root.addView(android.widget.ImageView(a).apply { setImageBitmap(scene(1920, 1080, 200f)); scaleType = android.widget.ImageView.ScaleType.CENTER_CROP }, FrameLayout.LayoutParams(-1, -1))
        var playing = true
        val s = PlayerScreen(a, root) { playing }
        a.setContentView(root)
        idle()
        s.title = "Island Post · S1E1"
        s.badges = "4K  ·  Dolby Vision  ·  Dolby Digital 5.1"
        s.reading(Lang.tr("Ready ahead: 60 s") + "   ·   12.0 MB/s")
        s.chapters(listOf(Chapter(0, "Start"), Chapter(900_000, "The storm"), Chapter(3_000_000, "The letter")))
        s.time(1_000_000, 6_000_000, 1_500_000, -1)
        s.show()
        idle(300)
        assertTrue(s.shown && !s.detailed)
        assertFalse(a.says("MB/s"))
        shot(root, "player-line")
        s.down()
        assertTrue(a.says("MB/s") && a.says("Dolby Vision"))
        shot(root, "player-details")
        idle(13_000)
        assertFalse("gone by itself", s.shown || s.detailed)

        // skipping: the place's picture and its chapter
        val pics = (0 until 101).map { i -> java.io.ByteArrayOutputStream().also { o -> scene(320, 180, i * 9f).compress(Bitmap.CompressFormat.JPEG, 72, o) }.toByteArray() }
        s.previews(Previews(60_000, 101, pics))
        s.show()
        s.time(1_000_000, 6_000_000, 1_500_000, 3_600_000)
        assertTrue(a.says("The letter") && a.says("→ 1:00:00"))
        shot(root, "player-skip")
        s.time(3_600_000, 6_000_000, 3_700_000, -1)
        assertFalse(a.says("The letter"))

        // paused: the page comes after some seconds, and goes at a button
        val items = MediaLib.items(ctx, MediaLib.titleOf(ctx, 51)!!)
        s.page(PlayerScreen.Page("Island Post", null, "1995  ·  ★ 7.2", PlayerScreen.name(items[0]), items[0].overview!!, "Anna Berg, Tom Reed"))
        playing = false
        s.paused(true)
        idle(2_000)
        assertFalse(s.pausePage)
        idle(4_500)
        assertTrue(s.pausePage && a.says("S1E1 · Part 1 of the tide"))
        s.time(3_600_000, 6_000_000, 3_700_000, -1)
        shot(root, "player-paused")
        s.touched()
        idle(400)
        assertFalse(s.pausePage)
        playing = true
        s.paused(false)
        idle(8_000)
        assertFalse("nothing over a film that plays", s.pausePage)

        // the credits
        s.next(PlayerScreen.Next("S1E2 · Part 2 of the tide", items[1].still))
        s.atCredits(false)
        assertFalse(s.nextShown)
        s.atCredits(true)
        assertTrue(s.nextShown && a.says("Part 2 of the tide"))
        repeat(10) { Thread.sleep(30); idle(100) }
        shot(root, "player-next")
        s.dismissNext()
        s.atCredits(true)
        assertFalse("not again", s.nextShown)
        s.atCredits(false)
        s.atCredits(true)
        assertTrue("after going back before the credits", s.nextShown)
        s.clear()
        assertFalse(s.nextShown)
        s.close()
    }

    // ---------- the sound ----------

    private fun shorts(vararg v: Int): ByteBuffer = ByteBuffer.allocateDirect(v.size * 2).order(ByteOrder.nativeOrder()).apply { for (x in v) putShort(x.toShort()); flip() }
    private fun ByteBuffer.list(): List<Int> { val s = order(ByteOrder.nativeOrder()).asShortBuffer(); return (0 until s.remaining()).map { s.get(it).toInt() } }

    @Test
    fun surroundIntoTwo() {
        val p = DownmixProcessor(Downmix.NATURAL)
        assertEquals(2, p.configure(AudioFormat(48000, 6, C.ENCODING_PCM_16BIT)).channelCount)
        p.flush()
        // only the centre sounds: the same in both ears
        p.queueInput(shorts(0, 0, 10000, 0, 0, 0))
        val quiet = p.output.list()
        assertEquals(2, quiet.size)
        assertTrue(quiet[0] == quiet[1] && quiet[0] > 1000)
        p.mode = Downmix.CLEARER
        p.queueInput(shorts(0, 0, 10000, 0, 0, 0))
        assertTrue("the voices are louder", p.output.list()[0] > quiet[0])
        // stereo passes by
        val q = DownmixProcessor(Downmix.NATURAL)
        q.configure(AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
        assertFalse(q.isActive)
    }

    @Test
    fun soundLaterAndEarlier() {
        val p = DelayProcessor(100)
        p.configure(AudioFormat(1000, 1, C.ENCODING_PCM_16BIT))
        p.flush()
        p.queueInput(shorts(5, 6))
        assertEquals(List(100) { 0 } + listOf(5, 6), p.output.list())
        p.queueInput(shorts(7))
        assertEquals(listOf(7), p.output.list())
        // earlier, from the next jump on
        p.ms = -50
        p.flush()
        p.queueInput(shorts(*IntArray(40) { 1 }))
        assertEquals(0, p.output.remaining())
        p.queueInput(shorts(*IntArray(20) { it }))
        assertEquals((10 until 20).toList(), p.output.list())
    }

    // ---------- what the TVs tell each other, and what comes from outside ----------

    @Test
    fun whatAnotherTvKnowsBetter() {
        library()
        val src = MediaLib.sources(ctx)
        val soon = System.currentTimeMillis() + 60_000
        assertTrue(WatchShare.take(ctx, src, mapOf("/films/the silent harbour.mkv" to Watch(5_000_000, 6_000_000, false, soon), "/films/copper moon.mkv" to Watch(0, 6_000_000, true, soon),
            "/films/northern lights.mkv" to Watch(1, 6_000_000, false, 5))))
        assertEquals(5_000_000L, MediaLib.item(ctx, 1)!!.position)
        assertTrue(MediaLib.item(ctx, 4)!!.watched)
        assertEquals("older news", 3_500_000L, MediaLib.item(ctx, 2)!!.position)
        assertFalse("told twice", WatchShare.take(ctx, src, mapOf("/films/the silent harbour.mkv" to Watch(5_000_000, 6_000_000, false, soon))))
    }

    @Test
    fun subtitlesFound() {
        fun one(id: Int, lang: String, n: Int, match: Boolean, ai: Boolean = false) = """{"attributes":{"language":"$lang","release":"R$id","download_count":$n,"moviehash_match":$match,"ai_translated":$ai,"files":[{"file_id":$id}]}}"""
        val j = JSONObject("""{"data":[${one(1, "en", 900, true)},${one(2, "hu", 5, false)},${one(3, "hu", 50, false)},${one(4, "hu", 1, true)},${one(5, "hu", 999, false, true)},{"attributes":{"files":[]}}]}""")
        assertEquals(listOf(4L, 3L, 2L, 5L, 1L), OpenSubtitles.hits(j, listOf("hu", "en")).map { it.file })
        SubtitleShift.set(ctx, 7, 1500); SubtitleShift.set(ctx, 8, -250); SubtitleShift.set(ctx, 7, 0)
        assertEquals(0L to -250L, SubtitleShift.of(ctx, 7) to SubtitleShift.of(ctx, 8))
        assertTrue(0L in SubtitleShift.STEPS && SubtitleShift.STEPS == SubtitleShift.STEPS.sorted())
    }

    @Test
    fun theDrawnTitle() {
        val j = JSONObject("""{"images":{"logos":[{"iso_639_1":"en","file_path":"/e.png","vote_average":5},{"iso_639_1":"hu","file_path":"/h.svg","vote_average":9},{"iso_639_1":null,"file_path":"/n.png"}]}}""")
        assertEquals("/e.png", Tmdb.logo(j, "hu-HU"))
    }
}
