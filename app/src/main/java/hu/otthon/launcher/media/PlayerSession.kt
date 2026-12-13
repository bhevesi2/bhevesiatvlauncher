package hu.otthon.launcher.media

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import hu.otthon.launcher.PopupService

/**
 * What the library's players are doing, told to the TV and to Home Assistant, so a film here
 * counts as a film there (the living room's movie lighting):
 *
 * - an active media session, as every streaming app has: Home Assistant's Android TV (ADB)
 *   integration and anything else that reads the TV's media sessions sees playing / paused;
 * - the launcher's own TV state: "watching" while the player is in front (it was "home", as the
 *   player is the launcher's own app), with a "player" attribute (playing / paused / loading).
 *
 * The film's name stays in the TV's session only: Home Assistant keeps its states' history.
 */
class PlayerSession(private val ctx: Context, private val controls: Controls) {
    interface Controls {
        fun play()
        fun pause()
        fun stop()
        fun seekTo(ms: Long)
    }

    private val session: MediaSession? = try {
        MediaSession(ctx, "OtthonPlayer").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = controls.play()
                override fun onPause() = controls.pause()
                override fun onStop() = controls.stop()
                override fun onSeekTo(pos: Long) = controls.seekTo(pos)
            })
            isActive = true
        }
    } catch (e: Exception) { PlayerLog.w(ctx, "no media session: $e"); null }

    private var told: String? = null

    /** The film now playing (its title and length, when known). */
    fun film(title: String, durationMs: Long) {
        try {
            session?.setMetadata(MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, title)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs.coerceAtLeast(0))
                .build())
        } catch (e: Exception) { }
    }

    /**
     * The player's state: [playing] the picture moves, else [loading] (buffering with play wanted)
     * or paused. Home Assistant hears of it only when it changes.
     */
    fun state(playing: Boolean, loading: Boolean, positionMs: Long) {
        val st = when { playing -> PlaybackState.STATE_PLAYING; loading -> PlaybackState.STATE_BUFFERING; else -> PlaybackState.STATE_PAUSED }
        try {
            session?.setPlaybackState(PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                    PlaybackState.ACTION_STOP or PlaybackState.ACTION_SEEK_TO)
                .setState(st, positionMs.coerceAtLeast(0), if (playing) 1f else 0f)
                .build())
        } catch (e: Exception) { }
        val word = when { playing -> "playing"; loading -> "loading"; else -> "paused" }
        if (word != told) { told = word; PopupService.player(ctx, word) }
    }

    /** The player leaves (not when it only starts again, or hands over to the other engine). */
    fun end(leaving: Boolean) {
        try {
            session?.setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_STOPPED, 0, 0f).build())
            session?.isActive = false
            session?.release()
        } catch (e: Exception) { }
        if (leaving) PopupService.player(ctx, "")
    }
}
