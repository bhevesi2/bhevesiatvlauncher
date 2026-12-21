package hu.otthon.launcher

import android.app.Activity
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.core.Schema
import hu.otthon.launcher.games.Games
import hu.otthon.launcher.games.Pre2Native
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.IconView
import hu.otthon.launcher.ui.Mdi
import hu.otthon.launcher.ui.PanelActivity
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label

/**
 * Prehistorik 2, The Blues Brothers or Jukebox Adventure with its own engine ([Pre2Native.Kind]),
 * in a process of its own (":pre2"): if the game breaks, only the game closes. The picture is 16:9 wide (more of the level shows) or the
 * original 4:3, scaled up on the GPU with "sharp bilinear": every pixel stays a sharp square,
 * only its edges are softened by less than a TV pixel, so it neither blurs nor shimmers at 4K.
 *
 * Controller: the stick or the cross moves, A (or up) jumps, B or X swings the club, Start
 * starts. Remote: the arrows, up jumps, OK swings. Back, the Xbox button or holding View opens
 * the menu (picture, sound, lives, quit); Play/Pause pauses.
 */
class Pre2Activity : Activity() {

    companion object {
        const val REQUEST = 4702
        /** The result when the game is to start again (its picture or lives changed): [GamesActivity] starts it. */
        const val RESULT_AGAIN = 2

        fun start(act: PanelActivity, g: Games.Game, kind: Pre2Native.Kind) {
            act.open(Intent(act, Pre2Activity::class.java).putExtra("game", g.toJson().toString()).putExtra("kind", kind.id), REQUEST)
        }

        /** A DOS pixel is 1.2 times taller than wide: 320×200 filled a 4:3 screen. */
        private const val PIXEL_ASPECT = 1.2f
    }

    private lateinit var game: Games.Game
    private lateinit var kind: Pre2Native.Kind
    private lateinit var root: FrameLayout
    private lateinit var veil: LinearLayout
    private lateinit var status: TextView
    private var view: GLSurfaceView? = null
    private val main = Handler(Looper.getMainLooper())

    private var started = false
    private var leaving = false
    // read by the sound thread too
    @Volatile private var resumed = false
    @Volatile private var held = false     // paused by Play/Pause
    @Volatile private var menus = 0
    @Volatile private var muted = false
    @Volatile private var playing = true
    private var sound: Thread? = null

    // a key can be held by two things at once (the stick and the cross, A and up): let go when both are
    private val holds = IntArray(16)
    private var stickX = 0
    private var stickY = 0
    private var hatX = 0
    private var hatY = 0
    private var triggerLook = false
    private var selectDown = 0L
    private val selectMenu = Runnable { selectDown = -1L; openMenu() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        // the language, in this process too (only read: the home screen's process owns the settings)
        try { Lang.set(Schema.language.get(ConfigStore.read(this))) } catch (e: Exception) { }
        game = Games.Game.from(JSONObject(intent.getStringExtra("game") ?: "{}")) ?: run { finish(); return }
        kind = Pre2Native.Kind.of(intent.getStringExtra("kind")) ?: Pre2Native.Kind.PRE2
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        root = FrameLayout(this)
        root.setBackgroundColor(0xFF000000.toInt())
        veil = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xFF000000.toInt())
        }
        veil.addView(IconView(this, 46f).apply { icon = "mdi:gamepad-variant"; setTextColor(C.TEXT2) })
        veil.addView(label(game.title, 22f, C.TEXT, bold = true).apply { gravity = Gravity.CENTER; setPadding(0, dp(12f), 0, dp(6f)) })
        status = label("Preparing the game…", 12f, C.TEXT3).apply { gravity = Gravity.CENTER }
        veil.addView(status)
        veil.addView(label(kind.controls, 11f, C.TEXT2).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(26f), 0, 0)
        })
        veil.addView(label("Back, the Xbox button or holding View: the game's menu", 10.5f, 0x80FFFFFF.toInt()).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(6f), 0, 0)
        })
        root.addView(veil, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        Bg.slow({ Mdi.warm(applicationContext) }) { }
        prepare()
    }

    /** The game from the NAS (or the TV's copy), its data files taken out, then the engine. */
    private fun prepare() {
        val app = applicationContext
        val g = game
        val k = kind
        Bg.slow({
            try {
                if (!Pre2Native.load(k)) throw IllegalStateException("The game's engine is not in this build")
                val zip = Games.prepare(app, g) { msg -> main.post { status.text = msg } }
                main.post { status.text = Lang.tr("Unpacking…") }
                Pre2Native.extract(app, g, zip, k)
                    ?: throw IllegalStateException(Lang.tr("The game's DOS data files are missing") + ": " + k.marker)
            } catch (e: Exception) { e }
        }) { r ->
            if (isFinishing) return@slow
            val dir = r as? File
            if (dir == null) {
                failed(((r as? Exception)?.message ?: "").let { Lang.tr(it) })
                return@slow
            }
            begin(dir)
        }
    }

    private fun begin(dir: File) {
        val (w, h) = Pre2Native.size(Pre2Native.wide(this, kind))
        val cheats = if (Pre2Native.easy(this, kind)) kind.easyCheats else 0
        if (Pre2Native.start(dir.path, w, h, cheats) != 0) {
            failed(Lang.tr("The game could not start"))
            return
        }
        started = true
        android.util.Log.i("OtthonPre2", "started ${game.title}: ${Pre2Native.width()}x${Pre2Native.height()}, cheats $cheats")
        val gl = GLSurfaceView(this)
        gl.setEGLContextClientVersion(2)
        gl.preserveEGLContextOnPause = true
        gl.setRenderer(Screen(Pre2Native.width(), Pre2Native.height()))
        gl.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        gl.isFocusable = false
        view = gl
        root.addView(gl, 0, FrameLayout.LayoutParams(-1, -1))
        if (!resumed) gl.onPause()
        startSound()
        syncPause()
        veil.animate().alpha(0f).setStartDelay(250).setDuration(350).withEndAction { veil.visibility = View.GONE }.start()
    }

    private fun failed(msg: String) {
        android.util.Log.w("OtthonPre2", "failed: $msg")
        veil.animate().cancel()
        veil.alpha = 1f
        veil.visibility = View.VISIBLE
        status.text = Lang.tr("The game could not start") + ": " + msg
    }

    /** The engine ended: quit by the menu, or an error of its own (shown, then Back leaves). */
    private fun ended() {
        val err = try { Pre2Native.error() } catch (e: Throwable) { "" }
        if (leaving || err.isEmpty()) {
            leave()
            return
        }
        started = false
        failed(err)
    }

    private fun leave(again: Boolean = false) {
        if (leaving && !again) return
        leaving = true
        playing = false
        if (started) try { Pre2Native.quit() } catch (e: Throwable) { }
        if (again) setResult(RESULT_AGAIN)
        finish()
    }

    // ---------- pausing ----------

    private fun syncPause() {
        if (started) Pre2Native.pause(!resumed || held || menus > 0)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        view?.onResume()
        syncPause()
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        releaseAll()
        syncPause()
        view?.onPause()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        playing = false
        if (started) try { Pre2Native.quit() } catch (e: Throwable) { }
        try { sound?.join(500) } catch (e: Exception) { }
        super.onDestroy()
        // the engine runs once per process: the game's process ends with the game
        hu.otthon.launcher.base.Prefs.of(this).flush()
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    // ---------- sound ----------

    private fun startSound() {
        sound = Thread({
            val chunk = 1024 * 2   // 1024 samples, 46 ms
            val min = AudioTrack.getMinBufferSize(Pre2Native.RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val track = try {
                AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(Pre2Native.RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(maxOf(min, chunk * 3))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            } catch (e: Exception) {
                android.util.Log.w("OtthonPre2", "no sound: $e")
                return@Thread
            }
            val buf = ByteBuffer.allocateDirect(chunk).order(ByteOrder.nativeOrder())
            try {
                track.play()
                var quiet = false
                while (playing) {
                    if (!resumed || held || menus > 0) {
                        if (!quiet) { track.pause(); track.flush(); quiet = true }
                        Thread.sleep(30)
                        continue
                    }
                    if (quiet) { track.play(); quiet = false }
                    buf.clear()
                    Pre2Native.audio(buf, chunk)
                    if (muted) { buf.clear(); for (i in 0 until chunk) buf.put(i, 0.toByte()) }
                    buf.position(0)
                    track.write(buf, chunk, AudioTrack.WRITE_BLOCKING)
                }
            } catch (e: Exception) {
                android.util.Log.w("OtthonPre2", "sound: $e")
            } finally {
                try { track.stop() } catch (e: Exception) { }
                track.release()
            }
        }, "pre2-sound")
        sound?.start()
    }

    // ---------- the picture ----------

    /** Draws the newest frame, scaled up sharp, at the right shape, black around it. GL thread. */
    private inner class Screen(private val w: Int, private val h: Int) : GLSurfaceView.Renderer {
        private val frame = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        private val quad: FloatBuffer = ByteBuffer.allocateDirect(4 * 4 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            // x, y, u, v: the frame's first row at the top
            put(floatArrayOf(-1f, -1f, 0f, 1f, 1f, -1f, 1f, 1f, -1f, 1f, 0f, 0f, 1f, 1f, 1f, 0f))
            position(0)
        }
        private var program = 0
        private var tex = 0
        private var aPos = 0
        private var aUv = 0
        private var uSize = 0
        private var uScale = 0
        private var uTex = 0
        private var vw = 1
        private var vh = 1
        private var over = false

        private val vertex = """
            attribute vec2 aPos;
            attribute vec2 aUv;
            varying vec2 vUv;
            void main() { vUv = aUv; gl_Position = vec4(aPos, 0.0, 1.0); }
        """.trimIndent()

        // sharp bilinear: inside a pixel its own colour, across its edge a blend narrower than one
        // screen pixel (the texture is sampled linearly, the coordinate pulled to the pixel's centre)
        private val fragment = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            uniform sampler2D uTex;
            uniform vec2 uSize;
            uniform vec2 uScale;
            varying vec2 vUv;
            void main() {
                vec2 texel = vUv * uSize;
                vec2 base = floor(texel);
                vec2 c = fract(texel) - 0.5;
                vec2 range = 0.5 - 0.5 / uScale;
                vec2 f = (c - clamp(c, -range, range)) * uScale + 0.5;
                gl_FragColor = vec4(texture2D(uTex, (base + f) / uSize).rgb, 1.0);
            }
        """.trimIndent()

        private fun shader(type: Int, src: String): Int {
            val s = GLES20.glCreateShader(type)
            GLES20.glShaderSource(s, src)
            GLES20.glCompileShader(s)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) android.util.Log.w("OtthonPre2", "shader: " + GLES20.glGetShaderInfoLog(s))
            return s
        }

        override fun onSurfaceCreated(unused: GL10?, config: EGLConfig?) {
            program = GLES20.glCreateProgram()
            GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER, vertex))
            GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER, fragment))
            GLES20.glLinkProgram(program)
            aPos = GLES20.glGetAttribLocation(program, "aPos")
            aUv = GLES20.glGetAttribLocation(program, "aUv")
            uSize = GLES20.glGetUniformLocation(program, "uSize")
            uScale = GLES20.glGetUniformLocation(program, "uScale")
            uTex = GLES20.glGetUniformLocation(program, "uTex")
            val t = IntArray(1)
            GLES20.glGenTextures(1, t, 0)
            tex = t[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 4)
            // the last frame again (a new surface after a pause: a still menu would stay black)
            frame.position(0)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, frame)
        }

        override fun onSurfaceChanged(unused: GL10?, width: Int, height: Int) {
            vw = maxOf(1, width)
            vh = maxOf(1, height)
        }

        override fun onDrawFrame(unused: GL10?) {
            val r = Pre2Native.takeFrame(frame, 0)
            if (r == 1) {
                frame.position(0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
                GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, frame)
            } else if (r == -1 && !over) {
                over = true
                main.post { ended() }
            }
            GLES20.glViewport(0, 0, vw, vh)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            // the game's shape (wide: 1.8, original: 4:3); within 2% of the screen's, it fills it
            val shape = w / (h * PIXEL_ASPECT)
            val screen = vw.toFloat() / vh
            var dw = vw
            var dh = vh
            if (screen > shape * 1.02f) dw = Math.round(vh * shape)
            else if (screen < shape / 1.02f) dh = Math.round(vw / shape)
            GLES20.glViewport((vw - dw) / 2, (vh - dh) / 2, dw, dh)
            GLES20.glUseProgram(program)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
            GLES20.glUniform1i(uTex, 0)
            GLES20.glUniform2f(uSize, w.toFloat(), h.toFloat())
            GLES20.glUniform2f(uScale, maxOf(1f, dw.toFloat() / w), maxOf(1f, dh.toFloat() / h))
            quad.position(0)
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, quad)
            GLES20.glEnableVertexAttribArray(aPos)
            quad.position(2)
            GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 16, quad)
            GLES20.glEnableVertexAttribArray(aUv)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }
    }

    // ---------- the menu ----------

    private fun menu(title: String, items: List<String>, selected: Int = -1, pick: (Int) -> Unit) {
        menus++
        releaseAll()
        syncPause()
        Popup.menu(this, title, items, selected, onClose = {
            menus--
            main.postDelayed({ syncPause() }, 120)
        }, onPick = pick)
    }

    private fun openMenu() {
        if (!started) {
            leave()
            return
        }
        if (leaving) return
        val wide = Pre2Native.wide(this, kind)
        val lives = Pre2Native.easy(this, kind)
        val items = listOf(
            Lang.tr("Continue"),
            Lang.tr("Picture: ") + Lang.tr(if (wide) "wide (16:9)" else "original (4:3)"),
            Lang.tr(if (muted) "Sound on" else "Sound off"),
            Lang.tr(kind.easy + if (lives) ": on" else ": off"),
            Lang.tr("Quit the game"))
        menu(game.title, items) { i ->
            when (i) {
                1 -> again(Lang.tr("Start the game again with the other picture?")) { Pre2Native.setWide(this, kind, !wide) }
                2 -> muted = !muted
                3 -> again(Lang.tr(kind.easy + if (lives) ": off" else ": on") + "  ·  " + Lang.tr("Start the game again?")) {
                    Pre2Native.setEasy(this, kind, !lives)
                }
                4 -> leave()
            }
        }
    }

    /** A setting the engine takes at its start: asked, then the game starts again (from its menu). */
    private fun again(question: String, change: () -> Unit) {
        menu(question, listOf(Lang.tr("Yes, start again"), Lang.tr("Cancel"))) { k ->
            if (k == 0) {
                change()
                leave(again = true)
            }
        }
    }

    // ---------- keys ----------

    private fun press(key: Int, down: Boolean) {
        if (!started || key <= 0 || key >= holds.size) return
        if (down) {
            if (holds[key]++ == 0) Pre2Native.key(key, true)
        } else if (holds[key] > 0) {
            if (--holds[key] == 0) Pre2Native.key(key, false)
        }
    }

    private fun releaseAll() {
        for (k in holds.indices) {
            if (holds[k] > 0 && started) Pre2Native.key(k, false)
            holds[k] = 0
        }
        stickX = 0; stickY = 0; hatX = 0; hatY = 0; triggerLook = false
    }

    /** Prehistorik 2's look ahead (numpad 5 in the original): both directions held at once, which the
     * engine reads as looking ahead while the player stands still. */
    private fun look(down: Boolean) {
        if (kind != Pre2Native.Kind.PRE2) return
        press(Pre2Native.LEFT, down)
        press(Pre2Native.RIGHT, down)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        val down = event.action == KeyEvent.ACTION_DOWN
        when (code) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_POWER,
            KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_SLEEP, KeyEvent.KEYCODE_WAKEUP -> return super.dispatchKeyEvent(event)
        }
        if (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP) return true
        if (event.repeatCount > 0 && down) return true
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_BUTTON_MODE || code == KeyEvent.KEYCODE_MENU ||
            code == KeyEvent.KEYCODE_ESCAPE) {
            if (down) openMenu()
            return true
        }
        // the code screen takes hex digits: the remote's numbers, a keyboard's 0-9 and a-f
        hexDigit(code)?.let { c -> if (started) Pre2Native.key(Pre2Native.HEX + c.code, down) }
        when (code) {
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_W -> press(Pre2Native.UP, down)
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_L1 -> press(Pre2Native.SPACE, down)
            KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> press(Pre2Native.SPACE, down)
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_S -> press(Pre2Native.DOWN, down)
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_A -> press(Pre2Native.LEFT, down)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_D -> press(Pre2Native.RIGHT, down)
            KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_NUMPAD_1 -> press(Pre2Native.DIGIT1, down)
            KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_NUMPAD_2 -> press(Pre2Native.DIGIT2, down)
            KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_NUMPAD_3 -> press(Pre2Native.DIGIT3, down)
            KeyEvent.KEYCODE_NUMPAD_5, KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2,
            KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR -> look(down)
            KeyEvent.KEYCODE_BUTTON_SELECT -> {
                // View: the menu when held
                if (down) {
                    selectDown = System.currentTimeMillis()
                    main.postDelayed(selectMenu, 800)
                } else {
                    main.removeCallbacks(selectMenu)
                    selectDown = 0L
                }
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY -> if (down) {
                held = !held
                releaseAll()
                syncPause()
            }
        }
        return true
    }

    private fun hexDigit(code: Int): Char? = when (code) {
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> '0' + (code - KeyEvent.KEYCODE_0)
        in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> '0' + (code - KeyEvent.KEYCODE_NUMPAD_0)
        in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_F -> 'a' + (code - KeyEvent.KEYCODE_A)
        else -> null
    }

    /** The left stick and the cross (as axes) move like the arrows; up on either jumps. */
    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        val joystick = event.source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK
        if (!joystick || event.action != MotionEvent.ACTION_MOVE) return super.dispatchGenericMotionEvent(event)
        if (!started || menus > 0) return true
        fun dir(v: Float, dead: Float) = if (v > dead) 1 else if (v < -dead) -1 else 0
        val sx = dir(event.getAxisValue(MotionEvent.AXIS_X), 0.45f)
        val sy = dir(event.getAxisValue(MotionEvent.AXIS_Y), 0.55f)
        val hx = dir(event.getAxisValue(MotionEvent.AXIS_HAT_X), 0.5f)
        val hy = dir(event.getAxisValue(MotionEvent.AXIS_HAT_Y), 0.5f)
        fun move(old: Int, new: Int, neg: Int, pos: Int) {
            if (old == new) return
            if (old == -1) press(neg, false)
            if (old == 1) press(pos, false)
            if (new == -1) press(neg, true)
            if (new == 1) press(pos, true)
        }
        move(stickX, sx, Pre2Native.LEFT, Pre2Native.RIGHT)
        move(stickY, sy, Pre2Native.UP, Pre2Native.DOWN)
        move(hatX, hx, Pre2Native.LEFT, Pre2Native.RIGHT)
        move(hatY, hy, Pre2Native.UP, Pre2Native.DOWN)
        stickX = sx; stickY = sy; hatX = hx; hatY = hy
        // the triggers (as axes, on controllers that do not send them as keys) look ahead
        val trigger = maxOf(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_RTRIGGER),
            event.getAxisValue(MotionEvent.AXIS_BRAKE), event.getAxisValue(MotionEvent.AXIS_GAS)) > 0.5f
        if (trigger != triggerLook) {
            triggerLook = trigger
            look(trigger)
        }
        return true
    }
}
