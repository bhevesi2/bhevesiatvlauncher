package hu.otthon.launcher

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.games.Games
import hu.otthon.launcher.ui.IconView
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.ui.Mdi
import hu.otthon.launcher.ui.PanelActivity
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label

/**
 * A DOS game: DOSBox (WebAssembly, assets/dos) in a full-screen web view that only ever shows
 * the launcher's own page. The game, its settings and its saves are handed to the page from the
 * TV's files; the controller, the remote and a keyboard are turned into DOS keys here.
 * Back on the remote, the controller's Xbox button, or holding View opens the game's menu.
 */
class DosActivity : PanelActivity() {

    companion object {
        fun start(act: PanelActivity, g: Games.Game) {
            act.open(Intent(act, DosActivity::class.java).putExtra("game", g.toJson().toString()))
        }

        private const val HOST = "https://dos.otthon"
    }

    private lateinit var game: Games.Game
    private lateinit var web: WebView
    private lateinit var veil: LinearLayout
    private lateinit var status: TextView
    private val main = Handler(Looper.getMainLooper())

    private var zip: File? = null
    private var conf: String? = null
    private var currentRun: String? = null
    private var ready = false
    private var leaving = false
    private var paused = false
    private var muted = false
    private var menus = 0
    private var keys: Map<String, Int> = emptyMap()

    // a key may be held by two things at once (the stick and the cross): it is let go when both have
    private val holds = HashMap<Int, Int>()
    private var stickX = 0
    private var stickY = 0
    private var hatX = 0
    private var hatY = 0
    private var lt = false
    private var rt = false
    private var selectDown = 0L
    private val selectMenu = Runnable { selectDown = -1L; openMenu() }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        game = Games.Game.from(JSONObject(intent.getStringExtra("game") ?: "{}")) ?: run { finish(); return }
        keys = Games.mapping(this, game)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = FrameLayout(this)
        root.setBackgroundColor(0xFF000000.toInt())
        web = WebView(this)
        web.setBackgroundColor(0xFF000000.toInt())
        web.isFocusable = false
        web.isFocusableInTouchMode = false
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        // everything comes from the app and the game: no copies in the browser's cache
        web.settings.cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
        web.settings.mediaPlaybackRequiresUserGesture = false
        web.settings.allowFileAccess = false
        web.settings.allowContentAccess = false
        web.settings.setSupportZoom(false)
        web.addJavascriptInterface(Bridge(), "Otthon")
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? = serve(request.url.toString())
            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean = true
        }
        web.webChromeClient = object : android.webkit.WebChromeClient() {
            override fun onConsoleMessage(m: android.webkit.ConsoleMessage): Boolean {
                if (m.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR || m.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.WARNING)
                    android.util.Log.w("OtthonDos", "page: " + m.message().take(300))
                return true
            }
        }
        root.addView(web, FrameLayout.LayoutParams(-1, -1))
        veil = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xFF000000.toInt())
        }
        veil.addView(IconView(this, 46f).apply { icon = "mdi:gamepad-variant"; setTextColor(C.TEXT2) })
        veil.addView(label(game.title, 22f, C.TEXT, bold = true).apply { gravity = Gravity.CENTER; setPadding(0, dp(12f), 0, dp(6f)) })
        status = label("Preparing the game…", 12f, C.TEXT3).apply { gravity = Gravity.CENTER }
        veil.addView(status)
        veil.addView(label("Back, the Xbox button or holding View: the game's menu", 10.5f, 0x80FFFFFF.toInt()).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(26f), 0, 0)
        })
        root.addView(veil, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        Bg.slow({ Mdi.warm(applicationContext) }) { }
        prepare()
    }

    private fun prepare() {
        val app = applicationContext
        val g = game
        Bg.slow({
            try {
                val z = Games.prepare(app, g) { msg -> main.post { status.text = msg } }
                Triple(z, Games.ownConf(z), Games.programs(z))
            } catch (e: Exception) { e }
        }) { r ->
            if (isFinishing) return@slow
            @Suppress("UNCHECKED_CAST")
            val got = r as? Triple<File, Boolean, List<String>>
            if (got == null) {
                status.text = Lang.tr("The game could not be read from the Network Storage") + ": " + ((r as? Exception)?.message ?: "")
                return@slow
            }
            zip = got.first
            if (got.second) {
                conf = null
                boot()
                return@slow
            }
            val programs = got.third
            val run = Games.chosenProgram(this, g)?.takeIf { it in programs } ?: Games.guess(g, programs)
            if (run != null) {
                currentRun = run
                conf = Games.dosboxConf(run, Games.frameskip(this, g))
                boot()
            } else if (programs.isEmpty()) {
                status.text = Lang.tr("There is no program in this game to start (.exe, .com or .bat)")
            } else {
                Popup.menu(this, Lang.tr("Which one starts the game?"), programs, onClose = {
                    if (conf == null) main.postDelayed({ if (conf == null && !isFinishing) finish() }, 200)
                }) { i ->
                    Games.setProgram(this, g, programs[i])
                    currentRun = programs[i]
                    conf = Games.dosboxConf(programs[i], Games.frameskip(this, g))
                    boot()
                }
            }
        }
    }

    private fun boot() {
        status.text = Lang.tr("Starting DOS…")
        web.loadUrl("$HOST/index.html")
    }

    // ---------- the page and its files ----------

    private fun serve(url: String): WebResourceResponse? {
        if (!url.startsWith(HOST)) return notFound()
        val path = url.removePrefix(HOST).substringBefore('?')
        return try {
            when {
                path == "/" || path == "/index.html" -> asset("dos/index.html", "text/html")
                path == "/dos.js" -> asset("dos/dos.js", "application/javascript")
                path.startsWith("/emulators/") && !path.contains("..") -> {
                    val name = path.removePrefix("/emulators/")
                    asset("dos/emulators/$name", if (name.endsWith(".wasm")) "application/wasm" else "application/javascript")
                }
                path == "/game/game.zip" -> zip?.let { file(it, "application/zip") } ?: notFound()
                path == "/game/dosbox.conf" -> conf?.let { text(it) } ?: notFound()
                path == "/game/changes.zip" -> Games.changes(this, game).takeIf { it.exists() && it.length() > 0 }?.let { file(it, "application/zip") } ?: notFound()
                else -> notFound()
            }
        } catch (e: Exception) {
            notFound()
        }
    }

    private fun headers() = mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "no-store")

    private fun asset(name: String, mime: String) = WebResourceResponse(mime, "utf-8", 200, "OK", headers(), assets.open(name))
    private fun file(f: File, mime: String) = WebResourceResponse(mime, null, 200, "OK",
        headers() + mapOf("Content-Length" to f.length().toString()), f.inputStream().buffered())
    private fun text(s: String) = WebResourceResponse("text/plain", "utf-8", 200, "OK", headers(), ByteArrayInputStream(s.toByteArray()))
    private fun notFound() = WebResourceResponse("text/plain", "utf-8", 404, "Not Found", headers(), ByteArrayInputStream(ByteArray(0)))

    /** What the page tells the launcher. Called on the page's own thread. */
    private inner class Bridge {
        @JavascriptInterface
        fun ready() = main.post {
            android.util.Log.i("OtthonDos", "ready: ${game.title}")
            ready = true
            veil.animate().alpha(0f).setDuration(350).withEndAction { veil.visibility = View.GONE }.start()
            main.postDelayed(autosave, 5 * 60_000L)
        }

        @JavascriptInterface
        fun failed(msg: String) = main.post {
            veil.alpha = 1f
            veil.visibility = View.VISIBLE
            status.text = Lang.tr("DOS could not start") + ": " + msg
            android.util.Log.w("OtthonDos", "failed: $msg")
        }

        @JavascriptInterface
        fun exited() = main.post { saveAndLeave() }

        @JavascriptInterface
        fun saved(tag: String, data: String) {
            if (data.isNotEmpty()) synchronized(this@DosActivity) {
                try {
                    val bytes = Base64.decode(data, Base64.DEFAULT)
                    val f = Games.changes(this@DosActivity, game)
                    val tmp = File(f.parentFile, "changes.zip.part")
                    tmp.writeBytes(bytes)
                    if (!tmp.renameTo(f)) {
                        tmp.copyTo(f, overwrite = true)
                        tmp.delete()
                    }
                } catch (e: Exception) {
                    android.util.Log.w("OtthonDos", "save: $e")
                }
                Unit
            }
            if (tag == "leave") main.post { leaveNow() }
            if (tag == "restart") main.post { if (!isFinishing) boot() }
        }

        @JavascriptInterface
        fun log(msg: String) {
            android.util.Log.i("OtthonDos", msg.take(300))
        }
    }

    private val autosave = object : Runnable {
        override fun run() {
            if (!ready || leaving) return
            js("dosSave('auto')")
            main.postDelayed(this, 5 * 60_000L)
        }
    }

    private fun js(code: String) {
        try { web.evaluateJavascript(code, null) } catch (e: Exception) { }
    }

    /** Keeps what the game wrote, then closes; at most a few seconds' wait. */
    private fun saveAndLeave() {
        if (leaving) return
        leaving = true
        if (!ready) {
            leaveNow()
            return
        }
        veil.alpha = 1f
        veil.visibility = View.VISIBLE
        status.text = Lang.tr("Saving…")
        js("dosSave('leave')")
        main.postDelayed({ leaveNow() }, 4000)
    }

    private var gone = false
    private fun leaveNow() {
        if (gone) return
        gone = true
        main.removeCallbacksAndMessages(null)
        finish()
    }

    override fun onPause() {
        super.onPause()
        if (ready && !leaving) {
            js("dosSave('auto')")
            js("dosPause(true)")
        }
    }

    override fun onResume() {
        super.onResume()
        if (ready && !paused && menus == 0) js("dosPause(false)")
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        try {
            web.removeJavascriptInterface("Otthon")
            web.loadUrl("about:blank")
            web.destroy()
        } catch (e: Exception) { }
        super.onDestroy()
    }

    // ---------- the game's menu ----------

    private fun pause(p: Boolean) {
        if (ready) js("dosPause($p)")
    }

    private fun menu(title: String, items: List<String>, selected: Int = -1, pick: (Int) -> Unit) {
        menus++
        releaseAll()
        pause(true)
        Popup.menu(this, title, items, selected, onClose = {
            menus--
            main.postDelayed({ if (menus == 0 && !leaving && !paused) pause(false) }, 120)
        }, onPick = pick)
    }

    private fun openMenu() {
        if (!ready || leaving) {
            if (!ready) leaveNow()
            return
        }
        val skip = Games.frameskip(this, game)
        val items = listOf(Lang.tr("Continue"), Lang.tr("Controller buttons"), Lang.tr(if (muted) "Sound on" else "Sound off"),
            Lang.tr("Which program starts the game"),
            Lang.tr("Smoother when it lags: ") + Lang.tr(when (skip) { 0 -> "off"; 1 -> "every 2nd frame"; else -> "every 3rd frame" }),
            Lang.tr("Save and quit"))
        menu(game.title, items) { i ->
            when (i) {
                1 -> buttonsMenu()
                2 -> {
                    muted = !muted
                    js("dosMute($muted)")
                }
                3 -> programMenu()
                4 -> {
                    // fewer pictures drawn, more time for the game; DOSBox takes it at start, so the game starts again
                    Games.setFrameskip(this, game, (skip + 1) % 3)
                    restartWith(Games.chosenProgram(this, game) ?: currentRun ?: return@menu)
                }
                5 -> saveAndLeave()
            }
        }
    }

    private fun buttonsMenu() {
        val list = Games.BUTTONS.map { b -> "$b  →  " + Games.keyName(keys[b] ?: 0) } + Lang.tr("Back to the defaults")
        menu(Lang.tr("Controller buttons"), list) { i ->
            if (i == Games.BUTTONS.size) {
                Games.resetKeys(this, game)
                keys = Games.mapping(this, game)
                buttonsMenu()
                return@menu
            }
            val b = Games.BUTTONS[i]
            val cur = Games.KEYS.indexOfFirst { it.first == keys[b] }
            menu("$b  →  ?", Games.KEYS.map { it.second }, cur) { k ->
                Games.setKey(this, game, b, Games.KEYS[k].first)
                keys = Games.mapping(this, game)
                buttonsMenu()
            }
        }
    }

    private fun programMenu() {
        val z = zip ?: return
        val programs = try { Games.programs(z) } catch (e: Exception) { emptyList() }
        if (programs.isEmpty()) return
        val cur = programs.indexOf(Games.chosenProgram(this, game) ?: "")
        menu(Lang.tr("Which program starts the game"), programs, cur) { i ->
            Games.setProgram(this, game, programs[i])
            restartWith(programs[i])
        }
    }

    /** Starts the game again (after its writes are kept) with [run] and the current settings. */
    private fun restartWith(run: String) {
        if (conf == null) return   // a js-dos bundle brings its own settings
        currentRun = run
        conf = Games.dosboxConf(run, Games.frameskip(this, game))
        releaseAll()
        ready = false
        veil.alpha = 1f
        veil.visibility = View.VISIBLE
        status.text = Lang.tr("Starting DOS…")
        // started again once its writes are kept (the page answers "restart")
        js("dosSave('restart')")
    }

    // ---------- keys ----------

    private fun press(code: Int, down: Boolean) {
        if (code <= 0 || !ready) return
        val n = holds[code] ?: 0
        if (down) {
            holds[code] = n + 1
            if (n == 0) js("dosKey($code,true)")
        } else {
            if (n <= 0) return
            if (n == 1) {
                holds.remove(code)
                js("dosKey($code,false)")
            } else holds[code] = n - 1
        }
    }

    private fun releaseAll() {
        for (code in holds.keys.toList()) js("dosKey($code,false)")
        holds.clear()
        stickX = 0; stickY = 0; hatX = 0; hatY = 0; lt = false; rt = false
    }

    private fun button(name: String, down: Boolean) = press(keys[name] ?: 0, down)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        val down = event.action == KeyEvent.ACTION_DOWN
        if (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP) return true
        when (code) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_POWER,
            KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_SLEEP, KeyEvent.KEYCODE_WAKEUP -> return super.dispatchKeyEvent(event)
        }
        if (event.repeatCount > 0 && down) return true
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_BUTTON_MODE || code == KeyEvent.KEYCODE_MENU) {
            if (down) openMenu()
            return true
        }
        if (!ready) return true
        when (code) {
            KeyEvent.KEYCODE_BUTTON_A -> button("A", down)
            KeyEvent.KEYCODE_BUTTON_B -> button("B", down)
            KeyEvent.KEYCODE_BUTTON_X -> button("X", down)
            KeyEvent.KEYCODE_BUTTON_Y -> button("Y", down)
            KeyEvent.KEYCODE_BUTTON_L1 -> button("LB", down)
            KeyEvent.KEYCODE_BUTTON_R1 -> button("RB", down)
            KeyEvent.KEYCODE_BUTTON_L2 -> button("LT", down)
            KeyEvent.KEYCODE_BUTTON_R2 -> button("RT", down)
            KeyEvent.KEYCODE_BUTTON_START -> button("START", down)
            KeyEvent.KEYCODE_BUTTON_SELECT -> {
                // View: Esc when tapped, the menu when held
                if (down) {
                    selectDown = System.currentTimeMillis()
                    main.postDelayed(selectMenu, 800)
                } else {
                    main.removeCallbacks(selectMenu)
                    if (selectDown > 0) {
                        button("SELECT", true)
                        main.postDelayed({ button("SELECT", false) }, 90)
                    }
                    selectDown = 0L
                }
            }
            KeyEvent.KEYCODE_DPAD_UP -> press(265, down)
            KeyEvent.KEYCODE_DPAD_DOWN -> press(264, down)
            KeyEvent.KEYCODE_DPAD_LEFT -> press(263, down)
            KeyEvent.KEYCODE_DPAD_RIGHT -> press(262, down)
            KeyEvent.KEYCODE_DPAD_CENTER -> button("A", down)
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY -> if (down) {
                paused = !paused
                releaseAll()
                pause(paused)
            }
            else -> keyboard(code)?.let { press(it, down) }
        }
        return true
    }

    /** A keyboard's key (or the remote's digits) as a DOS key. */
    private fun keyboard(code: Int): Int? = when (code) {
        in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> 65 + (code - KeyEvent.KEYCODE_A)
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> 48 + (code - KeyEvent.KEYCODE_0)
        in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> 290 + (code - KeyEvent.KEYCODE_F1)
        in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> 320 + (code - KeyEvent.KEYCODE_NUMPAD_0)
        KeyEvent.KEYCODE_ENTER -> 257
        KeyEvent.KEYCODE_NUMPAD_ENTER -> 335
        KeyEvent.KEYCODE_SPACE -> 32
        KeyEvent.KEYCODE_ESCAPE -> 256
        KeyEvent.KEYCODE_TAB -> 258
        KeyEvent.KEYCODE_DEL -> 259
        KeyEvent.KEYCODE_FORWARD_DEL -> 261
        KeyEvent.KEYCODE_INSERT -> 260
        KeyEvent.KEYCODE_MOVE_HOME -> 268
        KeyEvent.KEYCODE_MOVE_END -> 269
        KeyEvent.KEYCODE_PAGE_UP -> 266
        KeyEvent.KEYCODE_PAGE_DOWN -> 267
        KeyEvent.KEYCODE_CTRL_LEFT -> 341
        KeyEvent.KEYCODE_CTRL_RIGHT -> 345
        KeyEvent.KEYCODE_ALT_LEFT -> 342
        KeyEvent.KEYCODE_ALT_RIGHT -> 346
        KeyEvent.KEYCODE_SHIFT_LEFT -> 340
        KeyEvent.KEYCODE_SHIFT_RIGHT -> 344
        KeyEvent.KEYCODE_CAPS_LOCK -> 280
        KeyEvent.KEYCODE_MINUS -> 45
        KeyEvent.KEYCODE_EQUALS -> 61
        KeyEvent.KEYCODE_LEFT_BRACKET -> 91
        KeyEvent.KEYCODE_RIGHT_BRACKET -> 93
        KeyEvent.KEYCODE_BACKSLASH -> 92
        KeyEvent.KEYCODE_SEMICOLON -> 59
        KeyEvent.KEYCODE_APOSTROPHE -> 39
        KeyEvent.KEYCODE_SLASH -> 47
        KeyEvent.KEYCODE_COMMA -> 44
        KeyEvent.KEYCODE_PERIOD -> 46
        KeyEvent.KEYCODE_GRAVE -> 96
        KeyEvent.KEYCODE_NUMPAD_ADD -> 334
        KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> 333
        KeyEvent.KEYCODE_NUMPAD_MULTIPLY -> 332
        KeyEvent.KEYCODE_NUMPAD_DIVIDE -> 331
        KeyEvent.KEYCODE_NUMPAD_DOT -> 330
        else -> null
    }

    /** The left stick and the cross (as axes) move like the arrows; the triggers are buttons. */
    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        val joystick = event.source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK
        if (!joystick || event.action != MotionEvent.ACTION_MOVE) return super.dispatchGenericMotionEvent(event)
        if (!ready || menus > 0) return true
        fun dir(v: Float, dead: Float) = if (v > dead) 1 else if (v < -dead) -1 else 0
        val sx = dir(event.getAxisValue(MotionEvent.AXIS_X), 0.45f)
        val sy = dir(event.getAxisValue(MotionEvent.AXIS_Y), 0.45f)
        val hx = dir(event.getAxisValue(MotionEvent.AXIS_HAT_X), 0.5f)
        val hy = dir(event.getAxisValue(MotionEvent.AXIS_HAT_Y), 0.5f)
        fun move(old: Int, new: Int, neg: Int, pos: Int) {
            if (old == new) return
            if (old == -1) press(neg, false)
            if (old == 1) press(pos, false)
            if (new == -1) press(neg, true)
            if (new == 1) press(pos, true)
        }
        move(stickX, sx, 263, 262)
        move(stickY, sy, 265, 264)
        move(hatX, hx, 263, 262)
        move(hatY, hy, 265, 264)
        stickX = sx; stickY = sy; hatX = hx; hatY = hy
        val l = maxOf(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE)) > 0.5f
        val r = maxOf(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS)) > 0.5f
        if (l != lt) { lt = l; button("LT", l) }
        if (r != rt) { rt = r; button("RT", r) }
        return true
    }
}
