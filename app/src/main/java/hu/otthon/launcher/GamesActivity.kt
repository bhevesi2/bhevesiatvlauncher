package hu.otthon.launcher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.content.Intent
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executors
import hu.otthon.launcher.scenery.Backdrop
import hu.otthon.launcher.scenery.Backgrounds
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.ColScroller
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.lovelace.EvenGrid
import hu.otthon.launcher.lovelace.FocusBox
import hu.otthon.launcher.ui.FocusGlide
import hu.otthon.launcher.core.GameEngine
import hu.otthon.launcher.games.Games
import hu.otthon.launcher.ui.IconView
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.ui.Mdi
import hu.otthon.launcher.media.MediaLib
import hu.otthon.launcher.ui.PanelActivity
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.games.RetroArch
import hu.otthon.launcher.games.Pre2Native
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.pill
import hu.otthon.launcher.ui.rounded

/**
 * The DOS games of the NAS's "Games" folder, as covers. OK starts one, built in ([DosActivity]),
 * in RetroArch, or in the game's own engine ([Pre2Activity]: Prehistorik 2, the Blues Brothers
 * games), as [RetroArch.engine] says
 * (written under the cover); Hold OK offers the rest: which way it runs, which program starts it,
 * the picture, forgetting its saves, copying it again.
 */
class GamesActivity : PanelActivity() {
    private lateinit var backdrop: Backdrop
    private lateinit var grid: EvenGrid
    private lateinit var message: TextView
    private val pictures = Executors.newSingleThreadExecutor()
    private var shown: List<Games.Game> = emptyList()
    private var scanned = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this)
        backdrop = Backdrop(this)
        root.addView(backdrop, FrameLayout.LayoutParams(-1, -1))
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Look.panel(this@GamesActivity)
            setPadding(dp(26f), dp(20f), dp(26f), 0)
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(IconView(this, 20f).apply { icon = "mdi:gamepad-variant"; setTextColor(C.TEXT) }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(10f) })
        head.addView(label("Games", 18f, C.TEXT, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(label("OK: play   ·   Hold OK: more", 10.5f, C.TEXT3))
        // the controllers: connected ones, batteries, pairing, a button test
        val pads = pill("Controllers", R.drawable.ic_gamepad) { open(Intent(this, ControllersActivity::class.java)) }
        head.addView(pads, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(16f) })
        panel.addView(head)
        message = label("", 12f, C.TEXT2).apply { setPadding(0, dp(16f), 0, 0); visibility = View.GONE }
        panel.addView(message)
        val scroll = ColScroller(this).apply {
            clipToPadding = false
            setPadding(0, dp(14f), 0, dp(24f))
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(14f))
        }
        grid = EvenGrid(this, 5, square = false)
        FocusGlide.install(grid)
        scroll.addView(grid)
        panel.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(panel, FrameLayout.LayoutParams(-1, -1).apply {
            leftMargin = dp(30f); rightMargin = dp(30f); topMargin = dp(24f); bottomMargin = dp(24f)
        })
        setContentView(root)
        animateIn(panel)
        val app = applicationContext
        Bg.slow({ Mdi.warm(app); Games.list(app) }) { list -> fill(list ?: emptyList()) }
    }

    override fun onStart() {
        super.onStart()
        val cfg = Config.load(this)
        backdrop.setDim(cfg.dim)
        backdrop.show(cfg.background, Backgrounds.phase(this, cfg), false)
        if (!scanned) {
            scanned = true
            if (shown.isEmpty()) showMessage("Looking in the Games folder on the Network Storage…")
            val app = applicationContext
            Bg.slow({ Games.scan(app) }) { list ->
                if (list != null && list.map { it.toJson().toString() } != shown.map { it.toJson().toString() }) fill(list)
                else if (shown.isEmpty()) empty()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        pictures.shutdownNow()
    }

    private fun showMessage(text: String) {
        message.text = Lang.tr(text)
        message.visibility = View.VISIBLE
    }

    private fun empty() {
        val shares = listOf(Games.placeLabel(this))
        showMessage(if (Games.place(this) == null && MediaLib.sources(this).none { it.kind == "smb" }) Lang.tr("Set the games folder in Settings › Library › Games folder.")
            else Lang.tr("No games yet. Put them into the Games folder: one folder or .zip file per game, a picture beside it as its cover.") +
                "\n\n" + shares.joinToString("\n") + "\n" + Lang.tr("Settings › Library › Games folder"))
    }

    private fun fill(list: List<Games.Game>) {
        shown = list
        val focusedId = (currentFocus?.tag as? String)
        grid.removeAllViews()
        if (list.isEmpty()) {
            if (scanned) empty()
            return
        }
        message.visibility = View.GONE
        var refocus: View? = null
        // the one for every game, read once for the whole list
        val all = RetroArch.allEngine(this)
        val fast = RetroArch.installed(this)
        for (g in list) {
            val card = card(g, if (fast || RetroArch.native(g)) RetroArch.engine(this, g, all) else null)
            grid.addView(card)
            if (g.id == focusedId) refocus = card
        }
        afterEnter { (refocus ?: grid.getChildAt(0))?.requestFocus() }
    }

    /** A game's cover, its name, and under it the way it runs ([engine]; null: no RetroArch, so no choice to show). */
    private fun card(g: Games.Game, engine: String?): View {
        val box = FocusBox(this, dp(10f).toFloat(), 0x14FFFFFF)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(6f), dp(6f), dp(6f), dp(8f))
        box.tag = g.id
        val frame = FrameLayout(this).apply {
            background = rounded(0xFF1B1E26.toInt(), dp(7f).toFloat())
            clipToOutline = true
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        }
        val icon = IconView(this, 30f).apply { icon = "mdi:gamepad-variant"; setTextColor(0x55FFFFFF) }
        frame.addView(icon, FrameLayout.LayoutParams(-1, -1))
        val img = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        frame.addView(img, FrameLayout.LayoutParams(-1, -1))
        box.addView(frame, LinearLayout.LayoutParams(-1, dp(112f)))
        val name = box.ink(label(g.title, 11.5f, C.TEXT, bold = true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(2f), dp(7f), dp(2f), 0)
        }, 1)
        box.addView(name)
        if (engine != null) {
            box.addView(box.ink(label(engineName(engine), 10f, if (engine == GameEngine.BUILTIN) C.TEXT3 else C.ON).apply {
                setPadding(dp(2f), dp(2f), dp(2f), 0)
            }, 2))
        }
        box.clickable({ play(g) }, { more(g) })
        val app = applicationContext
        val w = dp(200f)
        try {
            pictures.execute {
                val f = Games.cover(app, g) ?: return@execute
                val b = decode(f, w) ?: return@execute
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    img.setImageBitmap(b)
                    icon.visibility = View.GONE
                }
            }
        } catch (e: Exception) { }
        return box
    }

    private fun decode(f: File, w: Int): Bitmap? = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var sample = 1
        while (o.outWidth / (sample * 2) >= w) sample *= 2
        BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.RGB_565 })
    } catch (e: Exception) { null }

    /** Built in, the fast way (RetroArch) for the heavy games, or the game's own engine (Prehistorik 2). */
    private fun play(g: Games.Game) {
        val engine = RetroArch.engine(this, g)
        android.util.Log.i("OtthonGames", "play ${g.title}: $engine, RetroArch ${RetroArch.pkg(this) ?: "not seen"}")
        when (engine) {
            GameEngine.RETROARCH -> playFast(g)
            GameEngine.NATIVE -> {
                val kind = RetroArch.nativeKind(g) ?: return DosActivity.start(this, g)
                ownGame = g
                ownKind = kind
                Pre2Activity.start(this, g, kind)
            }
            else -> DosActivity.start(this, g)
        }
    }

    /** The game in its own engine: started again when its picture or lives changed there. */
    private var ownGame: Games.Game? = null
    private var ownKind: Pre2Native.Kind? = null

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val g = ownGame
        val kind = ownKind
        if (requestCode == Pre2Activity.REQUEST && resultCode == Pre2Activity.RESULT_AGAIN && g != null && kind != null) {
            // the game's process ends with it: a moment, so the new one is not started in the old
            grid.postDelayed({ if (!isFinishing) Pre2Activity.start(this, g, kind) }, 700)
        }
    }

    private var busy = false

    private fun playFast(g: Games.Game) {
        if (!RetroArch.coreReady(this)) {
            coreSetup(g)
            return
        }
        if (busy) return
        busy = true
        showMessage(Lang.tr("Preparing the game…") + "  " + g.title)
        val app = applicationContext
        Bg.slow({
            try {
                // one copy, straight where RetroArch reads it
                RetroArch.prepare(app, g) { msg -> runOnUiThread { message.text = g.title + "  ·  " + msg } }
            } catch (e: Exception) { e }
        }) { r ->
            busy = false
            val f = r as? File
            if (f == null) {
                showMessage(Lang.tr("The game could not be read from the Network Storage") + ": " + ((r as? Exception)?.message?.let { Lang.tr(it) } ?: ""))
                return@slow
            }
            message.visibility = View.GONE
            if (!RetroArch.launch(this, f)) showMessage("RetroArch would not start")
        }
    }

    /** Once: RetroArch's DOSBox Pure core must be downloaded in RetroArch itself. */
    private fun coreSetup(g: Games.Game?) {
        val items = listOf("I have it: play", "Open RetroArch to download it", "Play with the built-in DOS instead")
        Popup.menu(this, Lang.tr("Once: in RetroArch, Online Updater › Core Downloader › DOS (DOSBox-Pure)"), items.map { Lang.tr(it) }) { i ->
            when (i) {
                0 -> {
                    RetroArch.setCoreReady(this, true)
                    if (g != null) playFast(g)
                }
                1 -> if (!RetroArch.openApp(this)) showMessage("RetroArch would not start")
                2 -> if (g != null) {
                    RetroArch.setEngine(this, g, GameEngine.BUILTIN)
                    DosActivity.start(this, g)
                }
            }
        }
    }

    private fun engineName(engine: String) = Lang.tr(when (engine) {
        GameEngine.RETROARCH -> "RetroArch"
        GameEngine.NATIVE -> "Own engine"
        else -> "Built-in DOS"
    })

    /** Which way this game runs: as for every game (the settings), its own engine (Prehistorik 2), or its own way. */
    private fun chooseEngine(g: Games.Game) {
        val all = RetroArch.allEngine(this)
        val native = RetroArch.native(g)
        val fast = RetroArch.installed(this)
        val own = RetroArch.ownEngine(this, g)
        // what each line sets: null follows the one for every game (or the game's own engine)
        val choices = ArrayList<Pair<String, String?>>()
        if (native) choices.add(Lang.tr("Own engine: no DOS, wide picture") to null)
        else choices.add(Lang.tr("As for every game") + "  ·  " + engineName(GameEngine.pick(null, all, true, RetroArch.heavy(g))) to null)
        if (fast) choices.add(Lang.tr("RetroArch (fast, for the heavy games)") to GameEngine.RETROARCH)
        choices.add(Lang.tr("Built-in DOS") to GameEngine.BUILTIN)
        val now = choices.indexOfFirst { it.second == own }.coerceAtLeast(0)
        Popup.menu(this, Lang.tr("Run with") + "  ·  " + g.title, choices.map { it.first }, now) { k ->
            RetroArch.setEngine(this, g, choices.getOrNull(k)?.second)
            fill(shown)
        }
    }

    private fun more(g: Games.Game) {
        val fast = RetroArch.installed(this)
        val engine = RetroArch.engine(this, g)
        val app = applicationContext
        // what each line does, so the lines can come and go
        val acts = ArrayList<Pair<String, () -> Unit>>()
        acts.add(Lang.tr("Play") to { play(g) })
        if (fast || RetroArch.native(g)) acts.add(Lang.tr("Run with") + ": " + engineName(engine) to { chooseEngine(g) })
        val kind = RetroArch.nativeKind(g)
        if (engine == GameEngine.NATIVE && kind != null) {
            val wide = Pre2Native.wide(this, kind)
            acts.add(Lang.tr("Picture: ") + Lang.tr(if (wide) "wide (16:9)" else "original (4:3)") to {
                Pre2Native.setWide(this, kind, !wide)
                more(g)
            })
            val lives = Pre2Native.easy(this, kind)
            acts.add(Lang.tr(kind.easy + if (lives) ": on" else ": off") to {
                Pre2Native.setEasy(this, kind, !lives)
                more(g)
            })
        }
        if (engine != GameEngine.NATIVE) acts.add(Lang.tr("Which program starts the game") to {
            // the copy of the way it runs: no second one just to look into it
            Bg.slow({
                try {
                    Games.programs(if (engine == GameEngine.RETROARCH) RetroArch.prepare(app, g) { } else Games.prepare(app, g) { })
                } catch (e: Exception) { null }
            }) { programs ->
                if (programs.isNullOrEmpty()) {
                    Popup.menu(this, g.title, listOf(Lang.tr("There is no program in this game to start (.exe, .com or .bat)"))) { }
                    return@slow
                }
                Popup.menu(this, Lang.tr("Which one starts the game?"), programs, programs.indexOf(Games.chosenProgram(this, g) ?: "")) { k ->
                    Games.setProgram(this, g, programs[k])
                }
            }
        })
        if (engine != GameEngine.NATIVE) acts.add(Lang.tr("Forget the saves") to {
            Popup.menu(this, Lang.tr("Forget the saves") + "?", listOf(Lang.tr("Yes"), Lang.tr("Cancel"))) { k ->
                if (k == 0) Games.forgetSaves(this, g)
            }
        })
        acts.add(Lang.tr("Copy again from the Network Storage") to {
            File(Games.gameDir(this, g), "stamp").delete()
            RetroArch.forgetCopy(this, g)
            File(Games.gameDir(this, g), "cover.img").delete()
            File(Games.gameDir(this, g), "cover.none").delete()
            fill(shown)
        })
        val size = Games.copiesSize(this, g)
        if (size > 0) acts.add(Lang.tr("Remove from the TV") + "  ·  " + mb(size) to { removeCopies(g) })
        if (fast) acts.add(Lang.tr("RetroArch's DOSBox Pure core") to { coreSetup(null) })
        Popup.menu(this, g.title, acts.map { it.first }) { i -> acts.getOrNull(i)?.second?.invoke() }
    }

    private fun mb(bytes: Long) = if (bytes >= 1024L * 1024 * 1024) "%.1f GB".format(bytes / 1073741824.0) else "${(bytes + 524288) / 1048576} MB"

    /** Takes the game's copies off the TV; its saves, cover and buttons stay, and the next start copies it again. */
    private fun removeCopies(g: Games.Game) {
        Popup.menu(this, Lang.tr("Remove from the TV") + "?", listOf(Lang.tr("Yes"), Lang.tr("Cancel"))) { k ->
            if (k != 0) return@menu
            val app = applicationContext
            Bg.slow({ Games.removeCopies(app, g) }) { freed ->
                showMessage(Lang.tr("Removed from the TV: ") + mb(freed ?: 0L) + "  ·  " + Lang.tr("the saves stay, the next start copies it again"))
            }
        }
    }
}
