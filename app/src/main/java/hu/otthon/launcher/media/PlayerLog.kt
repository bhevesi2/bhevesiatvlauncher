package hu.otthon.launcher.media

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.common.C as M3
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import java.io.RandomAccessFile
import java.util.EnumSet
import hu.otthon.launcher.ui.C

/**
 * The player's own log of network trouble, in the launcher's folder on the TV's storage
 * (/sdcard/Android/data/hu.otthon.launcher/files/player.log, readable over ADB): the system log
 * of a TV turns over in minutes.
 */
object PlayerLog {
    private val fmt = java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS", java.util.Locale.US)

    fun w(ctx: Context, msg: String) {
        android.util.Log.w("OtthonPlayer", msg)
        try {
            val dir = ctx.getExternalFilesDir(null) ?: return
            val f = java.io.File(dir, "player.log")
            if (f.length() > 256 * 1024) f.renameTo(java.io.File(dir, "player.old.log"))
            synchronized(this) { f.appendText(fmt.format(java.util.Date()) + " " + msg + "\n") }
        } catch (e: Exception) { }
    }
}

object FrameRate {
    /**
     * A refresh rate that is a whole multiple (1–5×) of [fps], within 0.25%: an exact one first
     * (59.94 Hz for 29.97 fps rather than 30 Hz), then the lowest. Null if none.
     */
    fun pick(fps: Float, rates: List<Float>): Float? = rates
        .map { r -> val k = r / fps; val n = Math.round(k); Triple(r, n, Math.abs(k - n) / Math.max(n, 1)) }
        .filter { (_, n, err) -> n in 1..5 && err < 0.0025f }
        .minWithOrNull(compareBy<Triple<Float, Int, Float>>({ if (it.third < 0.0005f) 0 else 1 }, { it.first }))
        ?.first
}
