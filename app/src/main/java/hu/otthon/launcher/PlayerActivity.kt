package hu.otthon.launcher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.media3.common.C as M3
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.AudioSink
import hu.otthon.launcher.core.Loudness
import hu.otthon.launcher.media.Levelling
import hu.otthon.launcher.media.LevelProcessor
import hu.otthon.launcher.media.SoundOut
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.media.FilmCache
import hu.otthon.launcher.media.FrameRate
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.media.LibraryDataSource
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.media.MediaLib
import hu.otthon.launcher.media.Mp4vExtractors
import hu.otthon.launcher.media.PlayerLog
import hu.otthon.launcher.media.PlayerScreen
import hu.otthon.launcher.media.FilmMenu
import hu.otthon.launcher.media.FilmSubtitles
import hu.otthon.launcher.media.FilmSound
import hu.otthon.launcher.media.DownmixProcessor
import hu.otthon.launcher.media.DelayProcessor
import hu.otthon.launcher.media.ShiftedSubtitles
import hu.otthon.launcher.media.SubtitleShift
import hu.otthon.launcher.media.WatchShare
import hu.otthon.launcher.core.Chapter
import hu.otthon.launcher.core.Chapters
import hu.otthon.launcher.core.Downmix
import hu.otthon.launcher.media.PlayerSession
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.media.SharePool
import hu.otthon.launcher.media.Sidecars
import hu.otthon.launcher.core.Streaming

/**
 * The library's player, in a process of its own (":player"): if a film is too much for the TV,
 * only the player closes, never the home screen. Dolby Vision, HDR10(+) and the TV's own
 * decoders come with Media3; sound that the TV cannot decode goes to the amplifier as it is.
 *
 * ◀ ▶ skip back 10 s / forward 30 s (held: faster; the presses add up and the film jumps once,
 * when they stop), OK pauses, ▲ sound, subtitles, chapters and picture, ▼ shows where it is (again:
 * the details), Back leaves (where it got to is kept, near the end counts as watched). At an
 * episode's credits a card offers the next one; it starts by itself when the file has run out.
 * What is drawn over the film is [PlayerScreen]'s, shared with the VLC player.
 *
 * While the film loads, a ring in the middle shows it, with how fast the NAS is read and how much
 * is ready. A network error is tried again (three times) from where it stopped. Where the TV has a
 * screen mode with the film's frame rate (24 Hz for a 23.976 fps film), it switches to it.
 *
 * A Dolby Vision decoder is given Dolby Vision only: the Sony's (MediaTek's) takes a plain film
 * too and never shows a picture. If the film still stops for good while loading (loaded but not
 * playing), the player starts again where it was, without the decoders it had.
 */
class PlayerActivity : Activity() {
    private lateinit var player: ExoPlayer
    private lateinit var view: PlayerView
    /** Everything drawn over the film. */
    internal lateinit var screen: PlayerScreen
    private var chapters: List<Chapter> = emptyList()
    private var mix: DownmixProcessor? = null
    private var delayed: DelayProcessor? = null
    private var subtitles: ShiftedSubtitles? = null
    private var queue = longArrayOf()
    /** Decoders not to use (they got stuck on this film), and how many times it started again so. */
    private var avoid = ArrayList<String>()
    private var recovered = 0
    /** Started again where it was with the same decoders (loading stuck after a seek, the NAS silent). */
    private var resumed = 0
    private var videoDecoder: String? = null
    private var audioDecoder: String? = null
    /** Started again in this process: its end must not end the process. */
    private var handedOver = false
    /**
     * AVI read through the mending layer (AviMpeg4.kt). Not at first: Media3's own reader plays
     * XviD on most TVs (the TCL); only when the TV's decoder gets stuck on an AVI, and then on
     * that TV from the start, once it has helped there.
     */
    private var mend = false
    /** Volume levelling in the sound path (Settings › Library, ▲): null when it is off. */
    private var level: LevelProcessor? = null
    private var levelMode = Loudness.OFF
    /** The built-in engine was chosen by hand for this film: no handing over to VLC by itself. */
    private var chosen = false
    private var index = 0
    private var item: MediaLib.Item? = null
    /**
     * The film the player really holds. [item] is the next one as soon as it is chosen, while the
     * player still has the one before (its subtitles are looked for first): the time read from the
     * player belongs to this one.
     */
    private var loadedId = -1L
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    /** The TV's media session and the TV's state in Home Assistant (a film here counts as a film). */
    private lateinit var session: PlayerSession

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        queue = intent.getLongArrayExtra("queue") ?: longArrayOf(intent.getLongExtra("id", -1))
        avoid = intent.getStringArrayListExtra("avoid") ?: ArrayList()
        recovered = intent.getIntExtra("recovered", 0)
        resumed = intent.getIntExtra("resumed", 0)
        chosen = intent.getBooleanExtra("chosen", false)
        mend = intent.getBooleanExtra("mend", Prefs.of(this).getBoolean("avi_mend", false))
        LowRam.init(this)
        index = intent.getIntExtra("index", 0).coerceIn(0, maxOf(0, queue.size - 1))

        val root = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        view = PlayerView(this).apply {
            useController = false
            setKeepContentOnPlayerReset(true)
            setShutterBackgroundColor(0xFF000000.toInt())
        }
        root.addView(view, FrameLayout.LayoutParams(-1, -1))
        screen = PlayerScreen(this, root) { ::player.isInitialized && player.isPlaying }
        view.subtitleView?.let { FilmSubtitles.dress(it) }
        setContentView(root)

        Mp4vExtractors.report = { m -> PlayerLog.w(applicationContext, m) }
        val skip = avoid.toSet()
        val selector = MediaCodecSelector { mime, secure, tunneling ->
            val all = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling)
            // the TV's own decoders first (Android's software MPEG-4 decoder cannot do XviD/DivX: Advanced
            // Simple Profile comes out blocky); AVI's MPEG-4 is mended for them (see AviMpeg4.kt)
            val fit = all.filter { c -> c.name !in skip && (mime == MimeTypes.VIDEO_DOLBY_VISION || !dolbyVisionDecoder(c.name)) }
            fit.ifEmpty { all.filter { it.name !in skip }.ifEmpty { all } }
        }
        // volume levelling: the sound decoded here (not passed on as Dolby/DTS) and levelled on its way out
        levelMode = Levelling.mode(this)
        val lv = if (levelMode != Loudness.OFF) LevelProcessor().also { it.night = levelMode == Loudness.NIGHT } else null
        level = lv
        // Dolby and DTS: passed on to an amplifier that knows them, else decoded here (SoundOut);
        // what the TV has no decoder for (TrueHD, DTS on most TVs), by the player's own (FFmpeg)
        val out = if (lv != null) SoundOut.Choice(false, "decoded here (volume levelling)") else SoundOut.choose(this)
        PlayerLog.w(this, "sound ${out.why}")
        // decoded here: surround folded into two channels as chosen (unless an amplifier takes it whole), and the sound's delay
        val fold = if (!out.passOn && !SoundOut.manyChannels(this) && FilmSound.mode(this) != Downmix.TV) DownmixProcessor(FilmSound.mode(this)) else null
        mix = fold
        val late = if (!out.passOn) DelayProcessor(FilmSound.delay(this)) else null
        delayed = late
        val path = listOfNotNull(lv, fold, late).toTypedArray<androidx.media3.common.audio.AudioProcessor>()
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                // with a context the sink asks the TV what it takes, and the capabilities given are
                // not used: decoded here, it is built without one (plain sound only)
                (if (out.passOn) DefaultAudioSink.Builder(context)
                 else @Suppress("DEPRECATION") DefaultAudioSink.Builder().setAudioCapabilities(AudioCapabilities.DEFAULT_AUDIO_CAPABILITIES))
                    .setAudioProcessors(path)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .build()

            override fun buildTextRenderers(context: Context, output: androidx.media3.exoplayer.text.TextOutput, outputLooper: android.os.Looper,
                                            extensionRendererMode: Int, out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>) {
                val own = java.util.ArrayList<androidx.media3.exoplayer.Renderer>()
                super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, own)
                for (r in own) out.add(ShiftedSubtitles(r).also { subtitles = it })
            }
        }.setEnableDecoderFallback(true).setMediaCodecSelector(selector)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        // a bigger buffer than the default for films from the NAS, as much as the player's memory allows,
        // and less on the TVs with less memory (the home screen must stay alive behind the film)
        val heap = Runtime.getRuntime().maxMemory()
        val most = when { LowRam.lite -> 64L shl 20; LowRam.on -> 110L shl 20; else -> 200L shl 20 }
        val bytes = (heap * 0.45).toLong().coerceIn(32L shl 20, most).toInt()
        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(30_000, 120_000, 2_000, 4_000)
            .setTargetBufferBytes(bytes)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
        PlayerLog.w(this, "start: buffer ${bytes shr 20} MB of ${heap shr 20} MB heap")
        player = ExoPlayer.Builder(this)
            .setRenderersFactory(renderers)
            .setLoadControl(load)
            .setReleaseTimeoutMs(2_000)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DataSource.Factory { LibraryDataSource(applicationContext) },
                if (mend) Mp4vExtractors else androidx.media3.extractor.DefaultExtractorsFactory()))
            .build()
        view.player = player
        session = PlayerSession(this, object : PlayerSession.Controls {
            override fun play() { resume(); show() }
            override fun pause() { player.pause(); show() }
            override fun stop() { save(); finish() }
            override fun seekTo(ms: Long) { player.seekTo(ms) }
        })
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
                videoDecoder = decoderName
                PlayerLog.w(this@PlayerActivity, "video decoder $decoderName")
            }
            override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
                audioDecoder = decoderName
                PlayerLog.w(this@PlayerActivity, "audio decoder $decoderName")
            }
            override fun onAudioInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: androidx.media3.common.Format, decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?) {
                PlayerLog.w(this@PlayerActivity, "sound ${format.sampleMimeType} ${format.channelCount} ch ${format.sampleRate} Hz at ${player.currentPosition} ms")
            }
            override fun onAudioUnderrun(eventTime: AnalyticsListener.EventTime, bufferSize: Int, bufferSizeMs: Long, elapsedSinceLastFeedMs: Long) {
                underruns++
            }
            override fun onAudioSinkError(eventTime: AnalyticsListener.EventTime, audioSinkError: Exception) {
                PlayerLog.w(this@PlayerActivity, "sound output error at ${player.currentPosition} ms: $audioSinkError")
            }
        })
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) ended()
                if (state == Player.STATE_READY) {
                    retries = 0
                    // the mending made this TV's decoder play an AVI: from now on, at once
                    if (mend && recovered > 0 && !Prefs.of(this@PlayerActivity).getBoolean("avi_mend", false)) {
                        Prefs.of(this@PlayerActivity).edit().putBoolean("avi_mend", true).apply()
                        PlayerLog.w(this@PlayerActivity, "the mended AVI plays: kept for this TV")
                    }
                }
                if (state == Player.STATE_BUFFERING) { bufferingSince = android.os.SystemClock.elapsedRealtime(); readAtBuffering = LibraryDataSource.consumed.get(); netAtBuffering = LibraryDataSource.read.get(); slowLogged = false }
                else {
                    if (bufferingSince > 0 && slowLogged) PlayerLog.w(this@PlayerActivity, "loaded after ${(android.os.SystemClock.elapsedRealtime() - bufferingSince) / 1000} s")
                    bufferingSince = 0L
                }
                loadingSoon(state == Player.STATE_BUFFERING)
                tell()
                tick()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying) { runEnds(); save(); show() } else hideSoon()
                screen.paused(!isPlaying && !player.playWhenReady && player.playbackState != Player.STATE_ENDED)
                if (!isPlaying && !player.playWhenReady) share()
                if (!isPlaying && player.playWhenReady && player.playbackState == Player.STATE_READY)
                    PlayerLog.w(this@PlayerActivity, "held at ${player.currentPosition} ms (${player.playbackSuppressionReason})")
                tell()
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { tell() }
            override fun onPlayerError(error: PlaybackException) {
                // of the film before, while the next one is on its way
                if (item != null && loaded() == null) return
                android.util.Log.w("OtthonPlayer", "can't play (${error.errorCodeName})", error)
                PlayerLog.w(this@PlayerActivity, "player error ${error.errorCodeName}: ${error.cause}" + (error.cause?.cause?.let { " / $it" } ?: ""))
                // deleted from its folder: out of the library, and said so (not tried again, not handed to VLC)
                if (MediaLib.gone(error)) { deleted(); return }
                // the network (2000–2999): again from where it stopped; the first time at once and
                // without a word (a blink in the network should not show), then with the message
                if (error.errorCode in 2000..2999 && retries < 5) {
                    retries++
                    if (retries >= 2) {
                        screen.loadingText(Lang.tr("Connecting again…"))
                        screen.loading(true)
                    }
                    main.postDelayed({ if (!isFinishing) player.prepare() }, if (retries == 1) 150L else 1000L * retries)
                    return
                }
                // not the network's: a file Media3 cannot play goes to the VLC engine
                if (Streaming.toVlc(error.errorCode) && !handedOver && !chosen) { toVlc("error ${error.errorCodeName}"); return }
                screen.loading(false)
                // 3003: a kind of file the player has no reader for (WMV, RealMedia…)
                val ext = item?.path?.substringAfterLast('.', "")?.lowercase() ?: ""
                screen.title = if (error.errorCode == 3003) Lang.tr("This kind of file can't be played") + (if (ext.isNotBlank()) " (.$ext)" else "")
                    else Lang.tr("Can't play this file") + " (" + error.errorCodeName + ")"
                show()
            }
            override fun onTracksChanged(tracks: Tracks) {
                // a picture or a sound the TV has no decoder for (DivX 3, DTS…): Media3 would play
                // it black or silent, the VLC engine decodes it itself
                val missing = unplayable(tracks)
                if (missing != null && !handedOver && !chosen) { toVlc("no decoder for the $missing"); return }
                wantedSubtitle?.let { w ->
                    // the one just downloaded, whatever its language
                    for (g in tracks.groups) if (g.type == M3.TRACK_TYPE_TEXT) for (i in 0 until g.length) if (g.getTrackFormat(i).label == w) {
                        wantedSubtitle = null
                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(M3.TRACK_TYPE_TEXT, false).setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i)).build()
                    }
                }
                describe(tracks); matchFrameRate(tracks)
            }
        })
        start(intent.getLongExtra("start", -1L))
        main.post(ticker)
    }

    /** Plays queue[index]; [startAt] -1 means where it got to last time. */
    private fun start(startAt: Long) {
        seekTarget = -1L
        val id = queue.getOrNull(index) ?: return finish()
        val it = MediaLib.item(this, id) ?: return cant("not in the library: $id", "This film is no longer in the library")
        item = it
        val src = MediaLib.sources(this).firstOrNull { s -> s.id == it.source }
            ?: return cant("no source ${it.source} for ${PlayerLog.file(it.path)} (sources: ${MediaLib.sources(this).joinToString { s -> s.id }})",
                "This film's folder is not set up on this TV")
        PlayerLog.w(this, "play ${src.kind} ${PlayerLog.file(it.path)} from ${if (startAt >= 0) startAt else it.position} ms")
        screen.title = titleOf(it)
        session.film(screen.title, it.duration)
        screen.clear()
        chapters = emptyList()
        show()
        PlayerScreen.fill(this, screen, queue, index, { !isFinishing && item?.id == id }) { list -> chapters = list }
        load(it, src, if (startAt >= 0) startAt else if (!it.watched && it.position > 30_000) it.position else 0L)
    }

    /** The film with its subtitle files into the player; [wanted]: the name of the subtitle to be shown. */
    private fun load(it: MediaLib.Item, src: MediaLib.Source, at: Long, wanted: String? = null) {
        val uri = LibraryDataSource.uriOf(src, it.path)
        // subtitle files next to the film with the same name (.srt, .hu.srt, .ass, .vtt): looked for first
        val levelled = level != null
        Bg.slow({ Sidecars.find(this, src, it.path) to (if (levelled) Levelling.gainFor(this, it.source, it.path) else null) }) { got ->
            if (isFinishing || item?.id != it.id) return@slow
            val found = got?.first
            // the film's own level when it was measured; else the levelling follows what it hears
            level?.film(got?.second)
            val subs = (found ?: emptyList()).map { f ->
                MediaItem.SubtitleConfiguration.Builder(f.uri).setMimeType(f.mime).setLanguage(f.language).setLabel(f.name)
                    .setSelectionFlags(if (f.name == wanted) M3.SELECTION_FLAG_DEFAULT else 0).build()
            }
            val media = MediaItem.Builder().setUri(uri).setSubtitleConfigurations(subs).build()
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setPreferredAudioLanguages("hu", "en").setPreferredTextLanguages("hu").build()
            wantedSubtitle = wanted
            subtitles?.ms = SubtitleShift.of(this, it.id)
            // where it got to: from the key frame before it, the picture comes at once
            player.setSeekParameters(SeekParameters.PREVIOUS_SYNC)
            loadedId = it.id
            modeSet = false   // the next film may have another frame rate
            player.setMediaItem(media, at)
            player.prepare()
            player.playWhenReady = true
        }
    }

    /** Plays on; after an error that stopped the film (the network gone too long) it is loaded again from where it was. */
    private fun resume() {
        if (player.playbackState == Player.STATE_IDLE && player.playerError != null && loaded() != null) {
            retries = 0
            item?.let { screen.title = titleOf(it) }
            player.prepare()
        }
        player.play()
    }

    private fun titleOf(it: MediaLib.Item) = if (it.series && it.season != null) "${it.title} · S${it.season}E${it.episode}" else it.title

    /** The film's file is no longer in its folder: it leaves the library now (the next scan would do it too). */
    private fun deleted() {
        val it = item ?: return
        PlayerLog.w(this, "deleted from its folder: ${PlayerLog.file(it.path)}")
        MediaLib.forget(this, it.id)
        cant("deleted: ${PlayerLog.file(it.path)}", "This film has been deleted from its folder")
    }

    /** Why a film cannot start: in the log, and on the screen (not a silent return to the library). */
    private fun cant(log: String, message: String) {
        PlayerLog.w(this, "can't start: $log")
        screen.loading(false)
        screen.title = Lang.tr(message)
        show()
    }

    /** What the levelling heard of the film: kept as its level when it heard enough. */
    private fun rememberLevel() {
        val lv = level ?: return
        val it = loaded() ?: return
        val (lufs, seconds) = lv.heard()
        val app = applicationContext
        try { writer.execute { Levelling.played(app, it.source, it.path, lufs, seconds) } } catch (e: Exception) { }
    }

    /** ▲ › Volume levelling: between night mode and not at once; on or off starts the film again where it is (the sound path changes). */
    private fun chooseLevelling() {
        val names = Levelling.NAMES.map { (m, n) -> (if (m == levelMode) "● " else "") + Lang.tr(n) }
        Popup.menu(this, Lang.tr("Volume levelling"), names) { which ->
            val mode = Levelling.NAMES.getOrNull(which)?.first ?: return@menu
            if (mode == levelMode) return@menu
            Levelling.setMode(this, mode)
            val lv = level
            if (lv != null && mode != Loudness.OFF) { lv.night = mode == Loudness.NIGHT; levelMode = mode; return@menu }
            restartHere()
        }
    }

    /** The same film from where it is, with the sound path built anew. */
    private fun restartHere() {
        rememberLevel()
        save()
        handedOver = true
        val at = stopForRestart()
        startActivity(Intent(this, PlayerActivity::class.java)
            .putExtra("queue", queue).putExtra("index", index).putExtra("start", at)
            .putStringArrayListExtra("avoid", avoid).putExtra("recovered", recovered).putExtra("mend", mend).putExtra("chosen", chosen))
        overridePendingTransition(0, 0)
        finish()
    }

    /** The film whose time the player tells; null while the next one is only being prepared. */
    private fun loaded(): MediaLib.Item? = item?.takeIf { it.id == loadedId }

    private fun ended() {
        // the one before ran out while the next was already chosen: that one is on its way
        if (loaded() == null) return
        rememberLevel()
        PlayerLog.w(this, "ended at ${player.currentPosition} of ${player.duration} ms")
        item?.let { store(it.id, player.duration, player.duration) }
        if (index + 1 < queue.size) advance(0L) else finish()
    }

    private fun save() {
        val it = loaded() ?: return
        val d = player.duration
        if (d > 0) store(it.id, player.currentPosition, d)
    }

    /**
     * Where it got to, written on a thread of its own (one at a time, in order): the database is
     * shared with the launcher, a scan there may hold it a moment, and that must never stop the film.
     */
    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor()

    private fun store(id: Long, position: Long, duration: Long) {
        val app = applicationContext
        try {
            writer.execute {
                try { MediaLib.savePosition(app, id, position, duration) } catch (e: Exception) { PlayerLog.w(app, "can't save the position: $e") }
            }
        } catch (e: Exception) { }
    }

    /** Where it was left, to the other TVs: at a pause, now and then while it plays, and on leaving. */
    private fun share() {
        val app = applicationContext
        lastShare = System.currentTimeMillis()
        try { writer.execute { sharer.execute { try { WatchShare.push(app) } catch (e: Exception) { PlayerLog.w(app, "not shared: $e") } } } } catch (e: Exception) { }
    }

    /** While it plays: to the Network Storage only, every minute (the TV's flash is written to at a pause and on leaving). */
    private fun sharePlaying() {
        lastShare = System.currentTimeMillis()
        val id = loaded()?.id ?: return
        val position = player.currentPosition
        val duration = player.duration
        if (duration <= 0) return
        val app = applicationContext
        try { sharer.execute { try { WatchShare.playing(app, id, position, duration) } catch (e: Exception) { PlayerLog.w(app, "not shared: $e") } } } catch (e: Exception) { }
    }

    /** After [writer] has written: the network may be slow, and that must not hold up the database. */
    private val sharer = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var lastShare = System.currentTimeMillis()

    private val ticker = object : Runnable {
        override fun run() {
            tick()
            val now = System.currentTimeMillis()
            if (player.isPlaying && now - lastShare > 60_000) sharePlaying()
            main.postDelayed(this, 500)
        }
    }

    private var lastRead = 0L
    private var lastReadAt = 0L
    private var speed = 0.0   // MB/s, smoothed
    /** What the film needs (MB/s): its size over its length; 0 when not known. */
    private var need = 0.0
    /** From the NAS, since loading began (the average speed while loading). */
    private var netAtBuffering = 0L

    private fun tick() {
        val now = android.os.SystemClock.elapsedRealtime()
        val r = LibraryDataSource.read.get()
        if (lastReadAt > 0 && now > lastReadAt) {
            val mbs = (r - lastRead) / 1048576.0 / ((now - lastReadAt) / 1000.0)
            speed = if (speed == 0.0) mbs else speed * 0.6 + mbs * 0.4
        }
        lastRead = r
        lastReadAt = now
        val d = player.duration
        val p = if (seekTarget >= 0) seekTarget else player.currentPosition
        val ahead = ((player.bufferedPosition - player.currentPosition) / 1000).coerceAtLeast(0)
        val net = String.format("%.1f MB/s", speed)
        screen.time(player.currentPosition, d, player.bufferedPosition, seekTarget)
        credits(p, d)
        // what the film needs (its size over its length) and how much of it is read ahead
        val cache = FilmCache.current
        need = if (cache != null && d > 0) cache.size / 1048576.0 / (d / 1000.0) else 0.0
        val onTv = cache?.ahead() ?: 0L
        val stored = if (cache != null) "   ·   " + Lang.tr("Read ahead: ${onTv shr 20} MB") else ""
        screen.reading(Lang.tr("Ready ahead: $ahead s") + "   ·   $net" + stored)
        if (bufferingSince > 0 && !slowLogged && now - bufferingSince > 5_000) {
            slowLogged = true
            val avg = (LibraryDataSource.read.get() - netAtBuffering) / 1048576.0 / ((now - bufferingSince) / 1000.0)
            PlayerLog.w(this, "loading over 5 s at ${player.currentPosition} ms: ${ahead} s ready, ${String.format("%.2f", avg)} MB/s on average (film needs ${String.format("%.1f", need)}), " +
                "${onTv shr 20} MB read ahead, loading ${player.isLoading}, ${(LibraryDataSource.consumed.get() - readAtBuffering) shr 10} kB taken since")
        }
        watch(now)
        frozen(now)
        health(now)
        if (screen.loading && retries < 2) {
            // slower than the film: said, with what it needs (the player waits, it does not give up)
            val slow = need > 0 && speed > 0 && speed < need * 0.9 && now - bufferingSince > 5_000
            screen.loadingText(Lang.tr("Loading…") + "\n$net" +
                (if (need > 0) "  ·  " + Lang.tr("the film needs ${String.format("%.1f", need)}") else "") +
                (if (slow) "\n" + Lang.tr("The Network Storage is slower than this film") else ""))
        }
    }

    // ---------- how smoothly it plays, written down ----------

    private var underruns = 0
    /** Since the last line: frames shown and dropped, how early they were ready, sound gaps. */
    private var sumShown = 0L
    private var sumDropped = 0L
    private var sumOffsetUs = 0L
    private var sumOffsetFrames = 0L
    private var sumUnderruns = 0
    private var badMinutes = 0
    private var lastDropped = 0
    private var lastShown = 0
    private var lastOffsetUs = 0L
    private var lastOffsetFrames = 0
    private var healthAt = 0L
    private var healthLogged = 0L
    /** When a line with bad minutes was last written (at most one every 5 minutes). */
    private var badLogged = 0L
    /** A stretch of unbroken playing: where it began, on the film and on the clock (5 s in, when the sound has settled). */
    private var runPos = -1L
    private var runWall = 0L
    private var playingSince = 0L
    private var driftLogged = 0L

    /** The stretch ends (a pause, however short: from the player's listener). */
    private fun runEnds() { runPos = -1L; playingSince = 0L; driftLogged = 0L }

    /**
     * Each minute the decoder's counters are taken: a minute with 10+ dropped frames, frames
     * late, sound gaps or the film's clock drifting 150 ms against the wall is a bad one. A line
     * is written at the first bad minute, then at most every 5 minutes while it stays bad, and
     * every 10 minutes anyway, with what happened since the last line (pauses included).
     */
    private fun health(now: Long) {
        val playing = player.isPlaying && seekTarget < 0 && player.playbackState == Player.STATE_READY
        val pos = player.currentPosition
        if (!playing) runEnds()
        else {
            if (playingSince == 0L) playingSince = now
            if (runPos < 0 && now - playingSince >= 5_000) { runPos = pos; runWall = now; driftLogged = 0L }
        }
        val drift = if (runPos >= 0) (pos - runPos) - (now - runWall) else 0L
        if (healthAt == 0L) { healthAt = now; healthLogged = now; return }
        if (now - healthAt < 60_000) return
        healthAt = now
        val c = player.videoDecoderCounters?.also { it.ensureUpdated() }
        // counted anew when the decoder starts again (a new track, a seek across periods)
        fun step(v: Long, last: Long) = if (v >= last) v - last else v
        val dropped = step((c?.droppedBufferCount ?: 0).toLong(), lastDropped.toLong())
        val shown = step((c?.renderedOutputBufferCount ?: 0).toLong(), lastShown.toLong())
        val offFrames = step((c?.videoFrameProcessingOffsetCount ?: 0).toLong(), lastOffsetFrames.toLong())
        val offUs = if ((c?.videoFrameProcessingOffsetCount ?: 0) >= lastOffsetFrames) (c?.totalVideoFrameProcessingOffsetUs ?: 0L) - lastOffsetUs else (c?.totalVideoFrameProcessingOffsetUs ?: 0L)
        lastDropped = c?.droppedBufferCount ?: 0
        lastShown = c?.renderedOutputBufferCount ?: 0
        lastOffsetFrames = c?.videoFrameProcessingOffsetCount ?: 0
        lastOffsetUs = c?.totalVideoFrameProcessingOffsetUs ?: 0L
        val gaps = underruns; underruns = 0
        sumShown += shown; sumDropped += dropped; sumOffsetUs += offUs; sumOffsetFrames += offFrames; sumUnderruns += gaps
        val early = if (offFrames > 0) offUs / offFrames / 1000 else 0L
        val bad = dropped >= 10 || (offFrames > 0 && early < -10) || gaps > 0 || Math.abs(drift - driftLogged) >= 150
        if (bad) badMinutes++
        val since = now - healthLogged
        val write = (badMinutes > 0 && (badLogged == 0L || now - badLogged >= 300_000)) || since >= 600_000
        if (!write) return
        if (badMinutes > 0) badLogged = now
        val minutes = Math.max(1L, since / 60_000)
        val avgEarly = if (sumOffsetFrames > 0) sumOffsetUs / sumOffsetFrames / 1000 else 0L
        val run = if (runPos >= 0) (now - runWall) / 60_000 else 0L
        PlayerLog.w(this, "$minutes min to $pos ms: $sumShown shown, $sumDropped dropped, frames ready $avgEarly ms early, " +
            "$sumUnderruns sound gaps, $badMinutes bad min; film clock ${if (drift >= 0) "+" else ""}$drift ms against the wall over $run min; " +
            "sound ${player.audioFormat?.sampleMimeType}, ${(Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) shr 20} MB used")
        healthLogged = now
        driftLogged = drift
        sumShown = 0; sumDropped = 0; sumOffsetUs = 0; sumOffsetFrames = 0; sumUnderruns = 0; badMinutes = 0
    }

    // ---------- a film that stops for good while loading ----------

    private var bufferingSince = 0L
    private var readAtBuffering = 0L

    /**
     * Loading that no longer loads (the player has stopped asking for data) for 12 s, or 30 s of
     * loading with 40 MB read and still no picture: a decoder that takes the film and gives
     * nothing back. Started again where it was, without that decoder (the second time without the
     * sound decoder too); twice at most, then the message.
     *
     * Not the decoders' fault when this player has already shown the film's picture: then it
     * starts again where it was with the same decoders (three times; what was read ahead stays in
     * memory). A slow or broken network is not a reason to start again: the film's cache asks for the
     * blocks again by itself, and the loading ring tells the speed.
     */
    private fun watch(now: Long) {
        if (bufferingSince == 0L || seekTarget >= 0 || !player.playWhenReady || handedOver) return
        val waited = now - bufferingSince
        // what the player itself took (the cache reads ahead on its own)
        val read = LibraryDataSource.consumed.get() - readAtBuffering
        // much taken and no picture: the decoder's fault, unless the network is slower than the film (then the 4 s it needs take long)
        val slowNet = need > 0 && speed < need
        val stuck = (waited > 12_000 && !player.isLoading) || (waited > 30_000 && read > (40L shl 20) && !slowNet)
        if (!stuck) return
        PlayerLog.w(this, "stuck loading ${waited / 1000} s, ${read shr 20} MB taken, loading ${player.isLoading}; video $videoDecoder, audio $audioDecoder")
        val shown = (player.videoDecoderCounters?.renderedOutputBufferCount ?: 0) > 0
        if (shown && resumed < 3) {
            PlayerLog.w(this, "started again with the same decoders (the picture was shown)")
            bufferingSince = 0L
            save()
            handedOver = true
            val at = stopForRestart()
            startActivity(Intent(this, PlayerActivity::class.java)
                .putExtra("queue", queue).putExtra("index", index).putExtra("start", at)
                .putStringArrayListExtra("avoid", avoid).putExtra("recovered", recovered).putExtra("resumed", resumed + 1)
                .putExtra("mend", mend).putExtra("chosen", chosen))
            overridePendingTransition(0, 0)
            finish()
            return
        }
        // what the video decoder was given and gave back
        player.videoDecoderCounters?.let { c ->
            PlayerLog.w(this, "video decoder: ${c.decoderInitCount} started, ${c.queuedInputBufferCount} frames in, ${c.renderedOutputBufferCount} shown, " +
                "${c.droppedBufferCount} dropped, ${c.skippedOutputBufferCount} skipped, ${c.skippedInputBufferCount} input skipped; format ${player.videoFormat?.let { "${it.sampleMimeType} ${it.codecs} ${it.width}x${it.height} ${it.frameRate}" }}")
        }
        if (recovered >= 3) {
            // the TV's decoders, one after the other, did not get it going: the VLC engine
            bufferingSince = 0L
            if (chosen) {
                screen.loading(false)
                screen.title = Lang.tr("This TV can't play this file")
                show()
            } else toVlc("stuck with every decoder")
            return
        }
        val avi = item?.path?.lowercase()?.let { it.endsWith(".avi") || it.endsWith(".divx") } == true
        val next = ArrayList(avoid)
        // an AVI on the TV's own decoder: first the same decoder with the mended stream, then another decoder
        val mendNext = mend || avi
        if (mend || !avi) {
            videoDecoder?.let { if (it !in next) next.add(it) }
            // the sound decoder too, the second time (not for an AVI: there the steps are the mending, then the picture's decoder)
            if (!avi && recovered >= 1) audioDecoder?.let { if (it !in next) next.add(it) }
        }
        save()
        handedOver = true
        val at = stopForRestart()
        startActivity(Intent(this, PlayerActivity::class.java)
            .putExtra("queue", queue).putExtra("index", index).putExtra("start", at)
            .putStringArrayListExtra("avoid", next).putExtra("recovered", recovered + 1).putExtra("mend", mendNext).putExtra("chosen", chosen))
        overridePendingTransition(0, 0)
        finish()
    }

    // ---------- a film that stands still while it should play ----------

    private var slowLogged = false
    private var stillAt = -1L
    private var stillSince = 0L

    /**
     * Ready, asked to play, nothing holding it back, and the film's time does not move for 10 s:
     * a decoder (or the sound's output) that stopped without a word, the picture frozen with no
     * loading ring. Logged with what the decoders did, and started again where it was: with the
     * same decoders first (three times), then as a decoder that got stuck ([watch]).
     */
    private fun frozen(now: Long) {
        val should = player.playbackState == Player.STATE_READY && player.playWhenReady && seekTarget < 0 && !handedOver &&
            player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
        val pos = player.currentPosition
        if (!should || pos != stillAt) { stillAt = pos; stillSince = now; return }
        if (now - stillSince < 10_000) return
        stillSince = now
        val ahead = (player.bufferedPosition - pos) / 1000
        PlayerLog.w(this, "frozen at $pos ms for 10 s: playing ${player.isPlaying}, $ahead s ready; video $videoDecoder, audio $audioDecoder")
        player.videoDecoderCounters?.let { c ->
            PlayerLog.w(this, "video decoder: ${c.queuedInputBufferCount} in, ${c.renderedOutputBufferCount} shown, ${c.droppedBufferCount} dropped")
        }
        player.audioDecoderCounters?.let { c -> PlayerLog.w(this, "audio decoder: ${c.queuedInputBufferCount} in, ${c.renderedOutputBufferCount} out") }
        save()
        handedOver = true
        stopForRestart()
        val next = ArrayList(avoid)
        val again = resumed < 3
        if (!again) videoDecoder?.let { if (it !in next) next.add(it) }
        PlayerLog.w(this, if (again) "started again with the same decoders (frozen)" else "started again without $videoDecoder (frozen)")
        startActivity(Intent(this, PlayerActivity::class.java)
            .putExtra("queue", queue).putExtra("index", index).putExtra("start", pos)
            .putStringArrayListExtra("avoid", next).putExtra("recovered", if (again) recovered else recovered + 1)
            .putExtra("resumed", if (again) resumed + 1 else resumed)
            .putExtra("mend", mend).putExtra("chosen", chosen))
        overridePendingTransition(0, 0)
        finish()
    }

    /**
     * Before the player starts again in this process: this one stops reading at once, so the two
     * never read the film side by side. Returns where it was.
     */
    private fun stopForRestart(): Long {
        val at = player.currentPosition
        try { player.stop() } catch (e: Exception) { }
        return at
    }

    /** "picture" or "sound" when the film has some but none of it can be decoded here, else null. */
    private fun unplayable(tracks: Tracks): String? {
        fun none(type: Int): Boolean {
            val groups = tracks.groups.filter { it.type == type }
            // a Dolby Vision picture over the decoder's stated limits still counts (the TCL's decoder
            // states less than it plays); other tracks over the limits go to the VLC engine as before
            return groups.isNotEmpty() && groups.none { g -> (0 until g.length).any { g.isTrackSupported(it, type == M3.TRACK_TYPE_VIDEO && g.getTrackFormat(it).sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION) } }
        }
        return when {
            none(M3.TRACK_TYPE_VIDEO) -> "picture"
            none(M3.TRACK_TYPE_AUDIO) -> "sound"
            else -> null
        }
    }

    /**
     * To the VLC engine, from where the film is: this file is played there from now on (it does
     * not stop here first again). The process stays: the next player is in it.
     */
    private fun toVlc(why: String) {
        val it = item ?: return
        val at = try { player.currentPosition } catch (e: Exception) { 0L }
        PlayerLog.w(this, "to VLC ($why): ${PlayerLog.file(it.path)}")
        markForVlc(this, it.source, it.path)
        save()
        handedOver = true
        stopForRestart()
        VlcPlayerActivity.open(this, queue, index, at)
        overridePendingTransition(0, 0)
        finish()
    }

    private fun dolbyVisionDecoder(name: String): Boolean {
        val n = name.lowercase()
        return n.contains("dolby.vision") || n.contains(".dvhe") || n.contains(".dvav") || n.contains(".dvh1") || n.contains("dovi")
    }

    // ---------- loading ----------

    private var retries = 0
    private val showLoading = Runnable { if (player.playbackState == Player.STATE_BUFFERING) { screen.loading(true); tick() } }

    /** The ring comes after a moment of loading (a short wait shows nothing) and goes at once. */
    private fun loadingSoon(buffering: Boolean) {
        main.removeCallbacks(showLoading)
        if (buffering) main.postDelayed(showLoading, 350) else if (retries < 2 || player.playbackState == Player.STATE_READY) screen.loading(false)
    }

    // ---------- the screen's frame rate ----------

    private var modeSet = false

    /**
     * A 23.976 fps film on a 60 Hz screen stutters on every slow pan: where the TV has a mode with
     * the same size and a refresh rate that is a whole multiple of the film's (24, 48, 120 Hz…),
     * the player asks for it (the lowest such). Back on leaving, as the window goes.
     */
    private fun matchFrameRate(tracks: Tracks) {
        if (modeSet) return
        var fps = -1f
        for (g in tracks.groups) if (g.type == M3.TRACK_TYPE_VIDEO) for (i in 0 until g.length) if (g.isTrackSelected(i)) fps = g.getTrackFormat(i).frameRate
        if (fps <= 1f) return
        modeSet = true
        try {
            @Suppress("DEPRECATION") val display = windowManager.defaultDisplay
            val cur = display.mode
            val same = display.supportedModes.filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
            val rate = FrameRate.pick(fps, same.map { it.refreshRate })
            val best = same.firstOrNull { it.refreshRate == rate }
            PlayerLog.w(this, "film ${fps} fps, screen ${cur.refreshRate} Hz, chosen ${best?.refreshRate}")
            if (best != null && best.modeId != cur.modeId) {
                window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
            } else if (best == null && window.attributes.preferredDisplayModeId != 0) {
                // the film before asked for a mode that does not suit this one: the TV's own again
                window.attributes = window.attributes.apply { preferredDisplayModeId = 0 }
            }
        } catch (e: Exception) { android.util.Log.w("OtthonPlayer", "frame rate", e) }
    }

    /** The picture's kind as badges: 4K, Dolby Vision, HDR10, and the sound. */
    private fun describe(tracks: Tracks) {
        val out = ArrayList<String>()
        for (g in tracks.groups) for (i in 0 until g.length) {
            if (!g.isTrackSelected(i)) continue
            val f = g.getTrackFormat(i)
            when (g.type) {
                M3.TRACK_TYPE_VIDEO -> {
                    if (f.height >= 2000) out.add("4K") else if (f.height >= 1000) out.add("1080p")
                    when {
                        f.sampleMimeType?.contains("dolby-vision") == true || f.codecs?.startsWith("dvh") == true -> out.add("Dolby Vision")
                        f.colorInfo?.colorTransfer == 6 -> out.add("HDR10")
                        f.colorInfo?.colorTransfer == 7 -> out.add("HLG")
                    }
                }
                M3.TRACK_TYPE_AUDIO -> out.add(audioName(f.sampleMimeType) + (if (f.channelCount > 2) " ${f.channelCount - 1}.1" else ""))
            }
        }
        screen.badges = out.joinToString("  ·  ")
    }

    private fun audioName(mime: String?): String = when {
        mime == null -> ""
        mime.contains("eac3-joc") -> "Dolby Atmos"
        mime.contains("eac3") -> "Dolby Digital+"
        mime.contains("ac3") -> "Dolby Digital"
        mime.contains("true-hd") -> "Dolby TrueHD"
        mime.contains("dts") -> "DTS"
        mime.contains("aac") -> "AAC"
        else -> mime.substringAfter('/').uppercase()
    }

    private fun show() = screen.show()
    private fun hideSoon() = screen.hideSoon()

    // ---------- the credits and the next episode ----------

    private fun credits(position: Long, duration: Long) {
        if (loaded() == null || item?.series != true || index + 1 >= queue.size) return
        screen.atCredits(duration > 0 && seekTarget < 0 && position >= Chapters.creditsAt(duration, chapters))
    }

    /** The next episode from its card: this one counts as seen. */
    private fun playNext() {
        val it = loaded() ?: return
        if (index + 1 >= queue.size) return
        rememberLevel()
        store(it.id, player.duration, player.duration)
        advance(0L)
    }

    /** To the one after it in the queue, in the engine it needs. */
    private fun advance(at: Long) {
        index++
        start(at)
    }

    // ---------- ▲: the settings of the film ----------

    private var wantedSubtitle: String? = null

    private fun menu() {
        val e = ArrayList<FilmMenu.Entry>()
        if (index + 1 < queue.size && item?.series == true) e.add(FilmMenu.Entry(Lang.tr("Next episode")) { rememberLevel(); save(); advance(0L) })
        e.add(FilmMenu.Entry(Lang.tr("Sound")) { soundMenu() })
        e.add(FilmMenu.Entry(Lang.tr("Subtitles")) { subtitleMenu() })
        if (chapters.size > 1) e.add(FilmMenu.Entry(Lang.tr("Chapters")) {
            FilmMenu.chapters(this, chapters, player.currentPosition, screen::time) { at -> player.setSeekParameters(SeekParameters.CLOSEST_SYNC); player.seekTo(at); show() }
        })
        e.add(FilmMenu.Entry(Lang.tr("Picture")) { pictureMenu() })
        FilmMenu.open(this, screen.title, e)
    }

    /** The tracks of a kind, each chosen with OK. */
    private fun tracks(type: Int): List<FilmMenu.Entry> {
        val out = ArrayList<FilmMenu.Entry>()
        for (g in player.currentTracks.groups) {
            if (g.type != type) continue
            for (i in 0 until g.length) {
                if (!g.isTrackSupported(i) && type == M3.TRACK_TYPE_TEXT) continue
                val f = g.getTrackFormat(i)
                val lang = f.label ?: f.language?.let { java.util.Locale(it).displayLanguage } ?: "?"
                val extra = if (type == M3.TRACK_TYPE_AUDIO) " · " + audioName(f.sampleMimeType) + (if (f.channelCount > 2) " ${f.channelCount - 1}.1" else "") else ""
                val group = g.mediaTrackGroup
                out.add(FilmMenu.Entry((if (g.isTrackSelected(i)) "● " else "") + lang + extra) {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(type, false).setOverrideForType(TrackSelectionOverride(group, i)).build()
                })
            }
        }
        return out
    }

    private fun soundMenu() {
        val e = ArrayList(tracks(M3.TRACK_TYPE_AUDIO))
        // passed on as it is: the amplifier has these in its hands
        if (delayed != null) {
            if (!SoundOut.manyChannels(this)) e.add(FilmMenu.Entry(FilmMenu.mixText(this)) {
                FilmMenu.mix(this) { m -> val now = mix; if (now != null && m != Downmix.TV) now.mode = m else restartHere() }
            })
            e.add(FilmMenu.Entry(FilmMenu.delayText(this)) {
                // heard from a jump on: to where it is
                FilmMenu.delay(this) { ms -> delayed?.ms = ms; player.setSeekParameters(SeekParameters.PREVIOUS_SYNC); player.seekTo(player.currentPosition) }
            })
        }
        e.add(FilmMenu.Entry(Lang.tr("Volume levelling") + ": " + Lang.tr(Levelling.name(levelMode))) { chooseLevelling() })
        FilmMenu.open(this, "Sound", e)
    }

    private fun subtitleMenu() {
        val it = loaded() ?: return
        val src = MediaLib.sources(this).firstOrNull { s -> s.id == it.source } ?: return
        val e = ArrayList(tracks(M3.TRACK_TYPE_TEXT))
        if (e.isNotEmpty()) e.add(FilmMenu.Entry(Lang.tr("Subtitles off")) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(M3.TRACK_TYPE_TEXT, true).build()
        })
        e.add(FilmMenu.Entry(Lang.tr("Download subtitles")) {
            FilmMenu.download(this, src, it) { name -> if (loaded()?.id == it.id) load(it, src, player.currentPosition, name) }
        })
        e.add(FilmMenu.Entry(FilmMenu.shiftText(subtitles?.ms ?: 0L)) { FilmMenu.shift(this, subtitles?.ms ?: 0L) { ms -> subtitles?.ms = ms; SubtitleShift.set(this, it.id, ms) } })
        e.addAll(FilmMenu.looks(this) { view.subtitleView?.let { v -> FilmSubtitles.dress(v) } })
        FilmMenu.open(this, "Subtitles", e)
    }

    private fun pictureMenu() = FilmMenu.open(this, "Picture", listOf(
        FilmMenu.Entry(Lang.tr("Details") + ": " + Lang.tr(if (screen.detailed) "On" else "Off")) { screen.details(!screen.detailed); show() },
        // the engine, by hand: this film plays with VLC's from now on
        FilmMenu.Entry(Lang.tr("Engine: built-in  ·  switch to VLC")) { toVlc("chosen by hand") },
    ))

    private var seekStep = 0
    /** Where the presses of ◀ ▶ have got to; the film jumps there once they stop (-1: none). */
    private var seekTarget = -1L
    private val seekNow = Runnable {
        if (seekTarget >= 0) {
            PlayerLog.w(this, "seek ${player.currentPosition} → $seekTarget ms")
            // to a key frame in the way it went: else the decoder works through every frame from
            // the one before (minutes of a 4K film where the MKV's key frames are far apart)
            player.setSeekParameters(if (seekTarget < player.currentPosition) SeekParameters.PREVIOUS_SYNC else SeekParameters.NEXT_SYNC)
            player.seekTo(seekTarget)
            seekTarget = -1L
            tick()
        }
    }

    /** A press on the next episode's card, until it is let go. */
    private var nextKey = false

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        if (down) screen.touched()
        if (screen.nextShown || nextKey) when (e.keyCode) {
            // the next episode's card is on: OK and Back are for it (their release too)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BACK -> {
                if (down && e.repeatCount == 0) { nextKey = true; if (e.keyCode == KeyEvent.KEYCODE_BACK) screen.dismissNext() else playNext() }
                else if (!down) nextKey = false
                return true
            }
        }
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> {
                if (down && e.repeatCount == 0) { if (player.isPlaying) player.pause() else resume(); show() }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { if (down) resume(); return true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (down) player.pause(); return true }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                val d = player.duration
                if (d <= 0) return true
                if (down) {
                    val back = e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || e.keyCode == KeyEvent.KEYCODE_MEDIA_REWIND
                    // held down: bigger and bigger steps
                    seekStep = if (e.repeatCount == 0) 0 else seekStep + 1
                    val step = when { seekStep > 24 -> 300_000L; seekStep > 8 -> 60_000L; back -> 10_000L; else -> 30_000L }
                    val from = if (seekTarget >= 0) seekTarget else player.currentPosition
                    seekTarget = (from + if (back) -step else step).coerceIn(0L, maxOf(0L, d - 3000))
                    main.removeCallbacks(seekNow)
                    tick()
                    show()
                } else {
                    // a pause between presses still adds up; the jump comes when they stop
                    main.removeCallbacks(seekNow)
                    main.postDelayed(seekNow, 650)
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP -> { if (down && e.repeatCount == 0) menu(); return true }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_INFO -> { if (down && e.repeatCount == 0) screen.down(); return true }
            KeyEvent.KEYCODE_MEDIA_NEXT -> { if (down && index + 1 < queue.size) { rememberLevel(); save(); advance(0L) }; return true }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                // the episode before; within its first 10 s, else back to its start
                if (down && e.repeatCount == 0) {
                    if (player.currentPosition < 10_000 && index > 0) { rememberLevel(); save(); index--; start(0L) } else { player.seekTo(0L); show() }
                }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_STOP -> { if (!down) { save(); finish() }; return true }
            KeyEvent.KEYCODE_BACK -> { if (!down) { save(); finish() }; return true }
        }
        return super.dispatchKeyEvent(e)
    }

    override fun onStop() {
        super.onStop()
        save()
        player.pause()
    }

    /** The player's state to the TV's media session and to Home Assistant. */
    private fun tell() {
        // starting again or handing over: the next player tells (no "paused" in between)
        if (handedOver) return
        val loading = player.playWhenReady && player.playbackState == Player.STATE_BUFFERING
        session.state(player.isPlaying, loading, player.currentPosition)
    }

    override fun onDestroy() {
        try { session.end(leaving = !handedOver) } catch (e: Exception) { }
        PlayerLog.w(this, "closed at ${try { player.currentPosition } catch (e: Exception) { -1 }} ms" + if (handedOver) " (started again)" else "")
        main.removeCallbacksAndMessages(null)
        save()
        if (!handedOver) rememberLevel()
        player.release()
        Thread { if (!handedOver) FilmCache.closeAll(); SharePool.closeAll() }.start()
        if (!handedOver) hu.otthon.launcher.media.Frames.playerEnds(this)
        // the last position is written before the process ends
        writer.shutdown()
        try { writer.awaitTermination(2, java.util.concurrent.TimeUnit.SECONDS) } catch (e: Exception) { }
        screen.close()
        // what is left is told to the other TVs by the library, which is on the screen after the film
        sharer.shutdown()
        super.onDestroy()
        // the player's process ends with the film: its memory goes back to the TV at once
        // (not when it has just started the film again in this process)
        if (!handedOver) {
            // what this process changed is on file before it ends
            hu.otthon.launcher.base.Prefs.of(this).flush()
            PlayerLog.end(this)
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }

    companion object {
        private const val VLC_FILES = "vlc_files"

        /**
         * Kept apart from the launcher's settings: the player's process writes it, the launcher's
         * only reads it, so neither can write back an old copy of the other's settings.
         */
        private fun vlcPrefs(ctx: Context) = ctx.getSharedPreferences("player", Context.MODE_MULTI_PROCESS)

        /** Does this file play in the VLC engine from the start (its kind, or it went there before)? */
        fun forVlc(ctx: Context, source: String, path: String): Boolean =
            Streaming.vlcFirst(path, vlcPrefs(ctx).getStringSet(VLC_FILES, null)?.contains(Streaming.key(source, path)) == true)

        /** The built-in engine chosen by hand for a file: it starts there from now on (unless Media3 cannot read its kind at all). */
        fun unmarkForVlc(ctx: Context, source: String, path: String) {
            val p = vlcPrefs(ctx)
            val set = HashSet(p.getStringSet(VLC_FILES, null) ?: emptySet())
            if (set.remove(Streaming.key(source, path))) p.edit().putStringSet(VLC_FILES, set).commit()
        }

        /** Straight to the built-in engine, chosen by hand (from the VLC player). */
        fun playBuiltIn(ctx: Context, queue: LongArray, index: Int, startAt: Long) {
            ctx.startActivity(Intent(ctx, PlayerActivity::class.java).putExtra("queue", queue).putExtra("index", index)
                .putExtra("start", startAt).putExtra("chosen", true))
        }

        fun markForVlc(ctx: Context, source: String, path: String) {
            val p = vlcPrefs(ctx)
            val set = HashSet(p.getStringSet(VLC_FILES, null) ?: emptySet())
            if (set.add(Streaming.key(source, path))) p.edit().putStringSet(VLC_FILES, set).commit()
        }

        fun play(ctx: Context, queue: LongArray, index: Int, startAt: Long = -1L) {
            // the library's background work (pictures from frames) stops: the network and the decoder are the film's
            hu.otthon.launcher.media.Frames.playerStarts(ctx)
            hu.otthon.launcher.music.FilmMusic.filmStarts(ctx)
            val it = queue.getOrNull(index)?.let { id -> try { MediaLib.item(ctx, id) } catch (e: Exception) { null } }
            if (it != null && forVlc(ctx, it.source, it.path)) { VlcPlayerActivity.open(ctx, queue, index, startAt); return }
            ctx.startActivity(Intent(ctx, PlayerActivity::class.java).putExtra("queue", queue).putExtra("index", index).putExtra("start", startAt))
        }
    }
}
