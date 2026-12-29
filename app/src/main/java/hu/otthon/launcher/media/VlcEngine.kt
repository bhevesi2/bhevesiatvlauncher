package hu.otthon.launcher.media

import android.content.Context
import android.net.Uri
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout

/**
 * VLC's engine for the films Media3 cannot play: its own decoders for the old formats (DivX 3,
 * XviD, WMV, RealMedia, MPEG-1/2, DTS, WMA, MP2…), the TV's hardware for the rest. The files come
 * through [LocalStream]; the picture goes into a [VLCVideoLayout]. Only the player's process uses
 * it, and only when a film needs it (the engine is loaded then, not before).
 */
class VlcEngine(ctx: Context, val layout: VLCVideoLayout, private val audio: List<String> = emptyList(), looks: List<String> = emptyList(), private val events: (Event) -> Unit) : java.io.Closeable {
    /** What the screen needs to know, on the main thread. */
    sealed class Event {
        object Playing : Event()
        object Paused : Event()
        object Ended : Event()
        object Error : Event()
        object PictureReady : Event()
        class Buffering(val percent: Float) : Event()
    }

    private val app = ctx.applicationContext
    private val options = arrayListOf(
        "--http-reconnect",
        "--audio-time-stretch",
        // the TVs' own decoders for what they can (H.264, HEVC…), VLC's for the rest
        "--codec=mediacodec_ndk,mediacodec_jni,all",
        "--subsdec-encoding=Windows-1250",
        "-v"
    ) + audio
    // the subtitles' looks are not worth a film that does not start: without them, if the engine does not take one
    private val vlc = try { LibVLC(app, options + looks) } catch (e: RuntimeException) { LibVLC(app, options) }
    private val player = MediaPlayer(vlc)
    val stream = LocalStream(app)

    init {
        player.attachViews(layout, null, true, false)
        player.setEventListener(MediaPlayer.EventListener { e ->
            when (e.type) {
                MediaPlayer.Event.Playing -> events(Event.Playing)
                MediaPlayer.Event.Paused -> events(Event.Paused)
                MediaPlayer.Event.EndReached -> events(Event.Ended)
                MediaPlayer.Event.EncounteredError -> events(Event.Error)
                MediaPlayer.Event.Vout -> if (e.getVoutCount() > 0) events(Event.PictureReady)
                MediaPlayer.Event.Buffering -> events(Event.Buffering(e.getBuffering()))
            }
        })
    }

    /** Plays [file] (a library address) from [at] ms, with the subtitle files beside it. */
    fun play(file: Uri, name: String, at: Long, subtitles: List<Pair<Uri, String>>, wanted: String? = null) {
        val m = Media(vlc, Uri.parse(stream.url(file, name)))
        m.setHWDecoderEnabled(true, false)
        m.addOption(":network-caching=3000")
        m.addOption(":file-caching=3000")
        if (at > 0) m.addOption(":start-time=" + (at / 1000.0))
        // the levelling's options for this film too (the gain differs film by film)
        for (o in audio) m.addOption(":" + o.removePrefix("--"))
        player.setMedia(m)
        m.release()
        // 0: a subtitle file (IMedia.Slave.Type.Subtitle)
        for ((uri, subName) in subtitles) player.addSlave(0, Uri.parse(stream.url(uri, subName)), subName == wanted)
        player.play()
    }

    companion object {
        /**
         * VLC's own levelling for a film: its gain when its level is known, else VLC's volume
         * normaliser; night mode adds VLC's compressor.
         */
        fun levelling(mode: String, gainDb: Double?): List<String> {
            if (mode == hu.otthon.launcher.core.Loudness.OFF) return emptyList()
            val filters = ArrayList<String>()
            if (mode == hu.otthon.launcher.core.Loudness.NIGHT) filters.add("compressor")
            if (gainDb == null) filters.add("normvol")
            val out = ArrayList<String>()
            if (gainDb != null) out.add("--gain=" + "%.3f".format(java.util.Locale.US, hu.otthon.launcher.core.Loudness.linear(gainDb).coerceIn(0.1, 8.0)))
            if (filters.isNotEmpty()) out.add("--audio-filter=" + filters.joinToString(":"))
            return out
        }
    }

    val playing get() = player.isPlaying()
    val position: Long get() = player.getTime().coerceAtLeast(0L)
    val duration: Long get() = player.getLength().coerceAtLeast(0L)

    fun pause() = player.pause()
    fun resume() = player.play()
    fun seek(ms: Long) { player.setTime(ms) }

    /** The picture's frame rate (0 when not known yet). */
    fun frameRate(): Float {
        val v = try { player.getCurrentVideoTrack() } catch (e: Throwable) { null } ?: return 0f
        return if (v.frameRateDen > 0) v.frameRateNum.toFloat() / v.frameRateDen else 0f
    }

    /** The picture's height (0 when not known yet). */
    fun height(): Int = try { player.getCurrentVideoTrack()?.height ?: 0 } catch (e: Throwable) { 0 }

    /** A sound track or a subtitle: its name, whether it is on, and how to choose it. */
    class Track(val name: String, val on: Boolean, val choose: () -> Unit)

    fun soundTracks(): List<Track> {
        val now = player.getAudioTrack()
        return (player.getAudioTracks() ?: emptyArray()).filter { it.id >= 0 }.map { t -> Track(t.name, t.id == now) { player.setAudioTrack(t.id) } }
    }

    fun subtitleTracks(): List<Track> {
        val now = player.getSpuTrack()
        return (player.getSpuTracks() ?: emptyArray()).filter { it.id >= 0 }.map { t -> Track(t.name, t.id == now) { player.setSpuTrack(t.id) } }
    }

    /** The sound and the subtitles later (or earlier, below nought) than the film says, in ms. */
    fun delays(sound: Long, subtitles: Long) {
        player.setAudioDelay(sound * 1000)
        player.setSpuDelay(subtitles * 1000)
    }

    fun subtitlesOff() { player.setSpuTrack(-1) }

    override fun close() {
        try { player.setEventListener(null) } catch (e: Throwable) { }
        try { player.stop() } catch (e: Throwable) { }
        try { player.detachViews() } catch (e: Throwable) { }
        try { player.release() } catch (e: Throwable) { }
        try { vlc.release() } catch (e: Throwable) { }
        stream.close()
    }
}
