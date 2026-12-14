package hu.otthon.launcher.media

import hu.otthon.launcher.tv.TvState

/**
 * The media parts' lines in the TV's state in Home Assistant: the recommendations' pictures, the
 * player's last log lines (without the films' names), the pictures from frames and the volume
 * levelling. Added by the launcher's own services when they start ([install]).
 */
object MediaReport {
    fun install() {
        TvState.extra("reco_images") { RecoDisk.sizeReport() }
        TvState.extra("player_log") { PlayerLog.tail(it, 20) }
        TvState.extra("frames") { Frames.status(it) }
        TvState.extra("levelling") { Levelling.status(it) }
    }
}
