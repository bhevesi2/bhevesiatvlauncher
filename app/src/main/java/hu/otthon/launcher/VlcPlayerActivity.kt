package hu.otthon.launcher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.FrameLayout
import org.videolan.libvlc.util.VLCVideoLayout
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.media.FrameRate
import hu.otthon.launcher.media.Frames
import hu.otthon.launcher.media.LibraryDataSource
import hu.otthon.launcher.media.MediaLib
import hu.otthon.launcher.core.Loudness
import hu.otthon.launcher.media.Levelling
import hu.otthon.launcher.media.PlayerLog
import hu.otthon.launcher.media.PlayerScreen
import hu.otthon.launcher.media.FilmMenu
import hu.otthon.launcher.media.FilmSubtitles
import hu.otthon.launcher.media.FilmSound
import hu.otthon.launcher.media.SubtitleShift
import hu.otthon.launcher.media.WatchShare
import hu.otthon.launcher.core.Chapter
import hu.otthon.launcher.core.Chapters
import hu.otthon.launcher.media.PlayerSession
import hu.otthon.launcher.media.FilmCache
import hu.otthon.launcher.media.SharePool
import hu.otthon.launcher.media.Sidecars
import hu.otthon.launcher.media.VlcEngine
import hu.otthon.launcher.ui.Popup

/**
 * The library's second player: VLC's engine, for the films the first ([PlayerActivity], Media3)
 * cannot play. It takes over by itself when Media3 stops on a file (or never gets a picture or
 * a sound out of it), and a file it has played once starts here from then on, as do the kinds
 * Media3 has no reader for (WMV, RealMedia…). The same screen and the same buttons as the first:
 * OK pauses, ◀ ▶ skip, ▲ sound and subtitles, Back leaves; where it got to is kept the same way.
 * In the player's own process; the next episode goes back to the first player when it can.
 */
class VlcPlayerActivity : Activity() {
    private var engine: VlcEngine? = null
    /** Everything drawn over the film. */
    private lateinit var screen: PlayerScreen
    private var chapters: List<Chapter> = emptyList()
    private var queue = longArrayOf()
    private var index = 0
    private var item: MediaLib.Item? = null
    /** The film the engine really holds: [item] is already the next one while that is being prepared. */
    private var loadedId = -1L
    private var handedOver = false
    private var modeSet = false
    private var pictureShown = false
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    /** The TV's media session and the TV's state in Home Assistant (a film here counts as a film). */
    private var session: PlayerSession? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        LowRam.init(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        queue = intent.getLongArrayExtra("queue") ?: longArrayOf()
        index = intent.getIntExtra("index", 0).coerceIn(0, maxOf(0, queue.size - 1))

        val root = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        val layout = VLCVideoLayout(this)
        root.addView(layout, FrameLayout.LayoutParams(-1, -1))
        screen = PlayerScreen(this, root) { engine?.playing == true }
        screen.loadingText(Lang.tr("Loading…"))
        setContentView(root)

        engine = try {
            // the levelling as the first film needs it (VLC's own gain, normaliser and compressor)
            val first = queue.getOrNull(index)?.let { id -> MediaLib.item(this, id) }
            val mode = Levelling.mode(this)
            val gain = if (mode != Loudness.OFF && first != null) Levelling.gainFor(this, first.source, first.path) else null
            VlcEngine(this, layout, VlcEngine.levelling(mode, gain), FilmSubtitles.vlc(this)) { e -> main.post { onEngine(e) } }
        } catch (e: Throwable) {
            // the engine's native part could not be loaded on this TV
            PlayerLog.w(this, "VLC engine can't start: $e")
            null
        }
        if (engine == null) { cant("This TV can't play this file"); return }
        session = PlayerSession(this, object : PlayerSession.Controls {
            override fun play() { engine?.resume(); show() }
            override fun pause() { engine?.pause(); show() }
            override fun stop() { save(); finish() }
            override fun seekTo(ms: Long) { engine?.seek(ms) }
        })
        start(intent.getLongExtra("start", -1L))
        main.post(ticker)
    }

    private fun start(startAt: Long) {
        val e = engine ?: return
        val id = queue.getOrNull(index) ?: return finish()
        val it = MediaLib.item(this, id) ?: return cant("This film is no longer in the library")
        item = it
        val src = MediaLib.sources(this).firstOrNull { s -> s.id == it.source } ?: return cant("This film's folder is not set up on this TV")
        screen.title = if (it.series && it.season != null) "${it.title} · S${it.season}E${it.episode}" else it.title
        screen.badges = "VLC"
        pictureShown = false
        screen.loading(true)
        session?.film(screen.title, it.duration)
        session?.state(playing = false, loading = true, positionMs = startAt.coerceAtLeast(0))
        screen.clear()
        chapters = emptyList()
        show()
        PlayerScreen.fill(this, screen, queue, index, { !isFinishing && item?.id == id }) { list -> chapters = list }
        val at = if (startAt >= 0) startAt else if (!it.watched && it.position > 30_000) it.position else 0L
        PlayerLog.w(this, "VLC plays ${src.kind} ${PlayerLog.file(it.path)} from $at ms")
        load(e, it, src, at)
    }

    private fun load(e: VlcEngine, it: MediaLib.Item, src: MediaLib.Source, at: Long, wanted: String? = null) {
        Bg.slow({ Sidecars.find(this, src, it.path) }) { found ->
            if (isFinishing || item?.id != it.id) return@slow
            val subs = (found ?: emptyList()).map { f -> f.uri to f.name }
            try {
                loadedId = it.id
                modeSet = false   // the next film may have another frame rate
                e.play(LibraryDataSource.uriOf(src, it.path), it.path, at, subs, wanted)
            } catch (x: Throwable) {
                PlayerLog.w(this, "VLC can't open it: $x")
                cant("This TV can't play this file")
            }
        }
    }

    private fun cant(message: String) {
        screen.loading(false)
        screen.title = Lang.tr(message)
        show()
    }

    private fun onEngine(e: VlcEngine.Event) {
        if (isFinishing) return
        when (e) {
            is VlcEngine.Event.Playing -> { screen.loading(false); delays(); screen.paused(false); hideSoon(); badges(); session?.state(true, false, engine?.position ?: 0L) }
            is VlcEngine.Event.Paused -> { save(); share(); show(); screen.paused(true); session?.state(false, false, engine?.position ?: 0L) }
            is VlcEngine.Event.Ended -> ended()
            is VlcEngine.Event.Error -> {
                PlayerLog.w(this, "VLC error on ${item?.path?.let { p -> PlayerLog.file(p) }}")
                cant("This TV can't play this file")
                // or is it gone from its folder? Then out of the library
                val it = item ?: return
                val src = MediaLib.sources(this).firstOrNull { s -> s.id == it.source } ?: return
                Bg.slow({ !MediaLib.exists(this, src, it.path) }) { gone ->
                    if (gone == true && !isFinishing) {
                        PlayerLog.w(this, "deleted from its folder: ${PlayerLog.file(it.path)}")
                        MediaLib.forget(this, it.id)
                        cant("This film has been deleted from its folder")
                    }
                }
            }
            is VlcEngine.Event.PictureReady -> { pictureShown = true; matchFrameRate(); badges() }
            is VlcEngine.Event.Buffering -> screen.loading(e.percent < 100f && engine?.playing != true)
        }
    }

    private fun badges() {
        val h = engine?.height() ?: 0
        screen.badges = listOfNotNull(if (h >= 2000) "4K" else if (h >= 1000) "1080p" else if (h > 0) "${h}p" else null, "VLC").joinToString("  ·  ")
    }

    /** As the first player does: the screen to the film's frame rate, where the TV has such a mode. */
    private fun matchFrameRate() {
        if (modeSet) return
        val fps = engine?.frameRate() ?: 0f
        if (fps <= 1f) return
        modeSet = true
        try {
            @Suppress("DEPRECATION") val display = windowManager.defaultDisplay
            val cur = display.mode
            val same = display.supportedModes.filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
            val rate = FrameRate.pick(fps, same.map { it.refreshRate })
            val best = same.firstOrNull { it.refreshRate == rate }
            PlayerLog.w(this, "VLC: film $fps fps, screen ${cur.refreshRate} Hz, chosen ${best?.refreshRate}")
            if (best != null && best.modeId != cur.modeId) window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
            else if (best == null && window.attributes.preferredDisplayModeId != 0) window.attributes = window.attributes.apply { preferredDisplayModeId = 0 }
        } catch (x: Exception) { }
    }

    private fun ended() {
        val e = engine ?: return
        val it = item ?: return finish()
        // the one before ran out while the next was already chosen: that one is on its way
        if (it.id != loadedId) return
        PlayerLog.w(this, "VLC ended at ${e.position} of ${e.duration} ms")
        store(it.id, e.duration, e.duration)
        if (index + 1 >= queue.size) { finish(); return }
        advance()
    }

    /** The next episode with the first player, unless it is one for this one too. */
    private fun advance() {
        index++
        val next = MediaLib.item(this, queue[index])
        if (next != null && !PlayerActivity.forVlc(this, next.source, next.path)) {
            handedOver = true
            PlayerActivity.play(this, queue, index, 0L)
            overridePendingTransition(0, 0)
            finish()
        } else start(0L)
    }

    /** The next episode from its card: this one counts as seen. */
    private fun playNext() {
        val e = engine ?: return
        val it = item?.takeIf { it.id == loadedId } ?: return
        if (index + 1 >= queue.size) return
        store(it.id, e.duration, e.duration)
        advance()
    }

    /** The sound's and the subtitles' delay: the engine takes them once it plays. */
    private fun delays() {
        try { engine?.delays(FilmSound.delay(this).toLong(), SubtitleShift.of(this, item?.id ?: -1L)) } catch (x: Throwable) { PlayerLog.w(this, "VLC delays: $x") }
    }

    // ---------- where it got to ----------

    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor()

    private fun store(id: Long, position: Long, duration: Long) {
        val app = applicationContext
        try { writer.execute { try { MediaLib.savePosition(app, id, position, duration) } catch (e: Exception) { } } } catch (e: Exception) { }
    }

    private fun save() {
        val e = engine ?: return
        val it = item?.takeIf { it.id == loadedId } ?: return
        if (e.duration > 0) store(it.id, e.position, e.duration)
    }

    private val sharer = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var lastShare = System.currentTimeMillis()

    /** Where it was left, to the other TVs (see [PlayerActivity]). */
    private fun share() {
        val app = applicationContext
        lastShare = System.currentTimeMillis()
        try { writer.execute { sharer.execute { try { WatchShare.push(app) } catch (e: Exception) { } } } } catch (e: Exception) { }
    }

    /** While it plays: to the Network Storage only (see [PlayerActivity]). */
    private fun sharePlaying() {
        lastShare = System.currentTimeMillis()
        val e = engine ?: return
        val id = item?.takeIf { it.id == loadedId }?.id ?: return
        val position = e.position
        val duration = e.duration
        if (duration <= 0) return
        val app = applicationContext
        try { sharer.execute { try { WatchShare.playing(app, id, position, duration) } catch (x: Exception) { } } } catch (x: Exception) { }
    }

    private val ticker = object : Runnable {
        override fun run() {
            tick()
            val now = System.currentTimeMillis()
            if (engine?.playing == true && now - lastShare > 60_000) sharePlaying()
            main.postDelayed(this, 500)
        }
    }

    private fun tick() {
        val e = engine ?: return
        val d = e.duration
        val p = if (seekTarget >= 0) seekTarget else e.position
        if (d <= 0) return
        screen.time(e.position, d, p, seekTarget)
        if (item?.id == loadedId && item?.series == true && index + 1 < queue.size)
            screen.atCredits(seekTarget < 0 && p >= Chapters.creditsAt(d, chapters))
    }

    private fun show() = screen.show()
    private fun hideSoon() = screen.hideSoon()

    /** ▲: sound, subtitles, chapters and picture, as in the first player. */
    private fun menu() {
        val e = engine ?: return
        val l = ArrayList<FilmMenu.Entry>()
        if (index + 1 < queue.size && item?.series == true) l.add(FilmMenu.Entry(Lang.tr("Next episode")) { save(); advance() })
        l.add(FilmMenu.Entry(Lang.tr("Sound")) {
            val mode = Levelling.mode(this)
            FilmMenu.open(this, "Sound", e.soundTracks().map { t -> FilmMenu.Entry((if (t.on) "● " else "") + t.name, t.choose) } + listOf(
                FilmMenu.Entry(FilmMenu.delayText(this)) { FilmMenu.delay(this) { delays() } },
                FilmMenu.Entry(Lang.tr("Volume levelling") + ": " + Lang.tr(Levelling.name(mode))) { chooseLevelling(mode) }))
        })
        l.add(FilmMenu.Entry(Lang.tr("Subtitles")) { subtitleMenu(e) })
        if (chapters.size > 1) l.add(FilmMenu.Entry(Lang.tr("Chapters")) { FilmMenu.chapters(this, chapters, e.position, screen::time) { at -> e.seek(at); show() } })
        l.add(FilmMenu.Entry(Lang.tr("Picture")) {
            // the engine, by hand: back to the built-in one, for this film from now on
            FilmMenu.open(this, "Picture", listOf(
                FilmMenu.Entry(Lang.tr("Details") + ": " + Lang.tr(if (screen.detailed) "On" else "Off")) { screen.details(!screen.detailed); show() },
                FilmMenu.Entry(Lang.tr("Engine: VLC  ·  switch to built-in")) { toBuiltIn() }))
        })
        FilmMenu.open(this, screen.title, l)
    }

    private fun subtitleMenu(e: VlcEngine) {
        val it = item?.takeIf { it.id == loadedId } ?: return
        val src = MediaLib.sources(this).firstOrNull { s -> s.id == it.source } ?: return
        val tracks = e.subtitleTracks()
        val shift = SubtitleShift.of(this, it.id)
        val l = ArrayList(tracks.map { t -> FilmMenu.Entry((if (t.on) "● " else "") + t.name, t.choose) })
        if (tracks.isNotEmpty()) l.add(FilmMenu.Entry(Lang.tr("Subtitles off")) { e.subtitlesOff() })
        l.add(FilmMenu.Entry(Lang.tr("Download subtitles")) {
            FilmMenu.download(this, src, it) { name -> if (item?.id == it.id) load(e, it, src, e.position, name) }
        })
        l.add(FilmMenu.Entry(FilmMenu.shiftText(shift)) { FilmMenu.shift(this, shift) { ms -> SubtitleShift.set(this, it.id, ms); delays() } })
        // VLC takes their looks when it starts
        l.addAll(FilmMenu.looks(this) { restartHere() })
        FilmMenu.open(this, "Subtitles", l)
    }

    private fun restartHere() {
        save()
        handedOver = true
        open(this, queue, index, engine?.position ?: 0L)
        overridePendingTransition(0, 0)
        finish()
    }

    /** ▲ › Volume levelling: the film starts again where it is, with the new setting (VLC takes it at the start). */
    private fun chooseLevelling(now: String) {
        val names = Levelling.NAMES.map { (m, n) -> (if (m == now) "● " else "") + Lang.tr(n) }
        Popup.menu(this, Lang.tr("Volume levelling"), names) { which ->
            val mode = Levelling.NAMES.getOrNull(which)?.first ?: return@menu
            if (mode == now) return@menu
            Levelling.setMode(this, mode)
            restartHere()
        }
    }

    private fun toBuiltIn() {
        val it = item ?: return
        val at = engine?.position ?: 0L
        PlayerLog.w(this, "to the built-in engine (chosen by hand): ${PlayerLog.file(it.path)}")
        PlayerActivity.unmarkForVlc(this, it.source, it.path)
        save()
        handedOver = true
        PlayerActivity.playBuiltIn(this, queue, index, at)
        overridePendingTransition(0, 0)
        finish()
    }

    private var seekStep = 0
    private var seekTarget = -1L
    private val seekNow = Runnable {
        if (seekTarget >= 0) {
            engine?.seek(seekTarget)
            seekTarget = -1L
            tick()
        }
    }

    /** A press on the next episode's card, until it is let go. */
    private var nextKey = false

    override fun dispatchKeyEvent(ev: KeyEvent): Boolean {
        val e = engine ?: return super.dispatchKeyEvent(ev)
        val down = ev.action == KeyEvent.ACTION_DOWN
        if (down) screen.touched()
        if (screen.nextShown || nextKey) when (ev.keyCode) {
            // the next episode's card is on: OK and Back are for it (their release too)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BACK -> {
                if (down && ev.repeatCount == 0) { nextKey = true; if (ev.keyCode == KeyEvent.KEYCODE_BACK) screen.dismissNext() else playNext() }
                else if (!down) nextKey = false
                return true
            }
        }
        when (ev.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> {
                if (down && ev.repeatCount == 0) { if (e.playing) e.pause() else e.resume(); show() }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { if (down) e.resume(); return true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (down) e.pause(); return true }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                val d = e.duration
                if (d <= 0) return true
                if (down) {
                    val back = ev.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || ev.keyCode == KeyEvent.KEYCODE_MEDIA_REWIND
                    seekStep = if (ev.repeatCount == 0) 0 else seekStep + 1
                    val step = when { seekStep > 24 -> 300_000L; seekStep > 8 -> 60_000L; back -> 10_000L; else -> 30_000L }
                    val from = if (seekTarget >= 0) seekTarget else e.position
                    seekTarget = (from + if (back) -step else step).coerceIn(0L, maxOf(0L, d - 3000))
                    main.removeCallbacks(seekNow)
                    tick()
                    show()
                } else {
                    main.removeCallbacks(seekNow)
                    main.postDelayed(seekNow, 650)
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP -> { if (down && ev.repeatCount == 0) menu(); return true }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_INFO -> { if (down && ev.repeatCount == 0) screen.down(); return true }
            KeyEvent.KEYCODE_MEDIA_NEXT -> { if (down && index + 1 < queue.size) { save(); advance() }; return true }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                if (down && ev.repeatCount == 0) {
                    if (e.position < 10_000 && index > 0) { save(); index--; start(0L) } else { e.seek(0L); show() }
                }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_STOP -> { if (!down) { save(); finish() }; return true }
            KeyEvent.KEYCODE_BACK -> { if (!down) { save(); finish() }; return true }
        }
        return super.dispatchKeyEvent(ev)
    }

    override fun onStop() {
        super.onStop()
        save()
        engine?.pause()
    }

    override fun onDestroy() {
        try { session?.end(leaving = !handedOver) } catch (e: Exception) { }
        PlayerLog.w(this, "VLC closed at ${engine?.position ?: -1} ms" + if (handedOver) " (handed over)" else "")
        main.removeCallbacksAndMessages(null)
        save()
        try { engine?.close() } catch (e: Throwable) { }
        engine = null
        screen.close()
        Thread { if (!handedOver) FilmCache.closeAll(); SharePool.closeAll() }.start()
        writer.shutdown()
        try { writer.awaitTermination(2, java.util.concurrent.TimeUnit.SECONDS) } catch (e: Exception) { }
        sharer.shutdown()
        if (!handedOver) Frames.playerEnds(this)
        super.onDestroy()
        // as the first player: the process ends with the film, its memory back to the TV at once
        if (!handedOver) {
            // what this process changed is on file before it ends
            hu.otthon.launcher.base.Prefs.of(this).flush()
            PlayerLog.end(this)
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }

    companion object {
        fun open(ctx: Context, queue: LongArray, index: Int, startAt: Long) {
            ctx.startActivity(Intent(ctx, VlcPlayerActivity::class.java).putExtra("queue", queue).putExtra("index", index).putExtra("start", startAt))
        }
    }
}
