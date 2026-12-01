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

/** A turning arc: the film is loading. */
class Spinner(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val r = android.graphics.RectF()
    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        p.strokeWidth = w * 0.09f
        val inset = p.strokeWidth
        r.set(inset, inset, w - inset, height - inset)
        p.color = 0x33FFFFFF
        c.drawArc(r, 0f, 360f, false, p)
        val t = android.os.SystemClock.uptimeMillis()
        p.color = 0xFFFAC775.toInt()
        c.drawArc(r, (t % 1000) * 0.36f, 90f + 60f * Math.sin(t / 400.0).toFloat(), false, p)
        if (isShown) postInvalidateOnAnimation()
    }
}

/** The thin line under the film: what is played, what is loaded. */
class ProgressLine(ctx: Context) : View(ctx) {
    private var played = 0f
    private var loaded = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    fun set(played: Float, loaded: Float) { this.played = played.coerceIn(0f, 1f); this.loaded = loaded.coerceIn(0f, 1f); invalidate() }
    override fun onDraw(c: Canvas) {
        val r = height / 2f
        p.color = 0x33FFFFFF
        c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p)
        p.color = 0x55FFFFFF
        c.drawRoundRect(0f, 0f, width * loaded, height.toFloat(), r, r, p)
        p.color = 0xFFFAC775.toInt()
        c.drawRoundRect(0f, 0f, width * played, height.toFloat(), r, r, p)
        c.drawCircle((width * played).coerceAtLeast(r), r, r * 1.6f, p)
    }
}
