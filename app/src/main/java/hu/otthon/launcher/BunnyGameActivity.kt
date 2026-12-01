package hu.otthon.launcher

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import android.view.Choreographer
import android.view.KeyEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random
import hu.otthon.launcher.games.BunnyGameView
import hu.otthon.launcher.base.CrashLog

/**
 * "Répakaland": a small platform game hidden in the launcher. The hero is the bunny of the home
 * screen's little visitors; it hops through three levels to its burrow, throwing carrots at the
 * foxes, the wolves and the bears (the bears carry a rifle and climb up and down their ladders).
 * The bunny and the bears are drawn by the same code as the visitors on the home screen; the fox
 * and the wolf are drawn here in the same style.
 *
 * Opened from Settings › About: press OK on the version number seven times.
 * On the remote: ◀ ▶ hop, OK or ▲ jump (held: higher), ▼ throw a carrot, Back pauses (Back again
 * leaves). Carrots picked up are thrown later; a fox or a wolf goes with one carrot or a jump on
 * its head, a bear needs two.
 */
class BunnyGameActivity : Activity() {
    private lateinit var game: BunnyGameView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        game = BunnyGameView(this) { finish() }
        setContentView(game)
        game.requestFocus()
    }

    override fun onResume() {
        super.onResume()
        CrashLog.entered(this)
        game.running = true
    }

    override fun onPause() {
        super.onPause()
        CrashLog.left(this)
        game.running = false
        game.pause()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = game.key(event) || super.dispatchKeyEvent(event)

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Back belongs to the game: pause, then leave
    }
}
