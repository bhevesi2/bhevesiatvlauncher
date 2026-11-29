package hu.otthon.launcher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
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

/**
 * The DOS games of the NAS's "Games" folder, as covers. OK starts one ([DosActivity]); Hold OK
 * offers the rest: which program starts it, forgetting its saves, copying it again.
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
            if (shown.isEmpty()) showMessage("Looking in the NAS's Games folder…")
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
        val shares = MediaLib.sources(this).filter { it.kind == "smb" }.map { "\\\\${it.host}\\${it.share}\\Games" }.distinct()
        showMessage(if (shares.isEmpty()) Lang.tr("The games are read from the film library's NAS: set up a network folder in Settings › Library first.")
            else Lang.tr("No games yet. Put them into the Games folder: one folder or .zip file per game, a picture beside it as its cover.") +
                "\n\n" + shares.joinToString("\n"))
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
        for (g in list) {
            val card = card(g)
            grid.addView(card)
            if (g.id == focusedId) refocus = card
        }
        afterEnter { (refocus ?: grid.getChildAt(0))?.requestFocus() }
    }

    private fun card(g: Games.Game): View {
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
        box.clickable({ DosActivity.start(this, g) }, { more(g) })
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

    private fun more(g: Games.Game) {
        val items = listOf("Play", "Which program starts the game", "Forget the saves", "Copy again from the NAS")
        Popup.menu(this, g.title, items.map { Lang.tr(it) }) { i ->
            when (i) {
                0 -> DosActivity.start(this, g)
                1 -> {
                    val app = applicationContext
                    Bg.slow({ try { Games.programs(Games.prepare(app, g) { }) } catch (e: Exception) { null } }) { programs ->
                        if (programs.isNullOrEmpty()) {
                            Popup.menu(this, g.title, listOf(Lang.tr("There is no program in this game to start (.exe, .com or .bat)"))) { }
                            return@slow
                        }
                        Popup.menu(this, Lang.tr("Which one starts the game?"), programs, programs.indexOf(Games.chosenProgram(this, g) ?: "")) { k ->
                            Games.setProgram(this, g, programs[k])
                        }
                    }
                }
                2 -> Popup.menu(this, Lang.tr("Forget the saves") + "?", listOf(Lang.tr("Yes"), Lang.tr("Cancel"))) { k ->
                    if (k == 0) Games.forgetSaves(this, g)
                }
                3 -> {
                    File(Games.gameDir(this, g), "stamp").delete()
                    File(Games.gameDir(this, g), "cover.img").delete()
                    File(Games.gameDir(this, g), "cover.none").delete()
                    fill(shown)
                }
            }
        }
    }
}
