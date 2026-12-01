package hu.otthon.launcher

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import hu.otthon.launcher.scenery.Backdrop
import hu.otthon.launcher.scenery.Backgrounds
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.ColScroller
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.ui.FocusGlide
import hu.otthon.launcher.ui.IconView
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.ui.Mdi
import hu.otthon.launcher.media.MediaLib
import hu.otthon.launcher.ui.PanelActivity
import hu.otthon.launcher.ui.RowView
import hu.otthon.launcher.storage.Storage
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label

/**
 * A simple file manager for the places in [Storage]: the NAS folders and the USB drives. It looks,
 * it does not change anything: folders open, the library's films play, pictures show (◀ ▶ step
 * through the folder's pictures). Back goes up a folder, then back to the list of places.
 */
class FilesActivity : PanelActivity() {
    private lateinit var backdrop: Backdrop
    private lateinit var title: TextView
    private lateinit var where: TextView
    private lateinit var list: LinearLayout
    private lateinit var scroll: ColScroller
    private lateinit var viewer: FrameLayout
    private lateinit var picture: ImageView
    private lateinit var pictureName: TextView

    /** The place being looked at (null: the list of places) and the folder in it. */
    private var place: Storage.Place? = null
    private var dir = ""
    private var entries: List<Storage.Entry> = emptyList()
    /** The folders gone into, with the row that was focused in each: Back returns to it. */
    private val trail = ArrayList<Pair<String, Int>>()
    private var openedOn: String? = null
    private var shownPicture = -1
    private var loading = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this)
        backdrop = Backdrop(this)
        root.addView(backdrop, FrameLayout.LayoutParams(-1, -1))
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Look.panel(this@FilesActivity)
            setPadding(dp(26f), dp(20f), dp(26f), 0)
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(IconView(this, 20f).apply { icon = "mdi:folder-network-outline"; setTextColor(C.TEXT) },
            LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(10f) })
        title = label("Files", 18f, C.TEXT, bold = true)
        head.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(label("OK: open   ·   Back: up", 10.5f, C.TEXT3))
        panel.addView(head)
        where = label("", 11f, C.TEXT3).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.START
            setPadding(0, dp(6f), 0, 0)
        }
        panel.addView(where)
        scroll = ColScroller(this).apply {
            clipToPadding = false
            setPadding(0, dp(12f), 0, dp(24f))
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(14f))
        }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        FocusGlide.install(list)
        scroll.addView(list)
        panel.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(panel, FrameLayout.LayoutParams(-1, -1).apply {
            leftMargin = dp(30f); rightMargin = dp(30f); topMargin = dp(24f); bottomMargin = dp(24f)
        })

        // a picture, full screen, over everything
        viewer = FrameLayout(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            visibility = View.GONE
            isClickable = true
        }
        picture = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        viewer.addView(picture, FrameLayout.LayoutParams(-1, -1))
        pictureName = label("", 12f, C.TEXT).apply {
            setShadowLayer(dp(4f).toFloat(), 0f, 0f, 0xCC000000.toInt())
            setPadding(dp(24f), 0, dp(24f), dp(18f))
        }
        viewer.addView(pictureName, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START))
        root.addView(viewer, FrameLayout.LayoutParams(-1, -1))

        setContentView(root)
        animateIn(panel)
        openedOn = intent.getStringExtra("place")
        val app = applicationContext
        Bg.slow({ Mdi.warm(app); true }) {
            val key = openedOn
            val p = key?.let { Storage.find(this, it) }
            if (p != null) enter(p) else showPlaces()
        }
    }

    override fun onStart() {
        super.onStart()
        val cfg = Config.load(this)
        backdrop.setDim(cfg.dim)
        backdrop.show(cfg.background, Backgrounds.phase(this, cfg), false)
    }

    // ---------- the list ----------

    private fun row(icon: String, name: String, value: String?, click: () -> Unit): RowView {
        val r = RowView(this, name, value)
        val i = IconView(this, 15f).apply { this.icon = icon; setTextColor(C.TEXT2) }
        r.addView(i, 0, LinearLayout.LayoutParams(dp(22f), -2).apply { rightMargin = dp(10f) })
        val before = r.onFocusChangeListener
        r.setOnFocusChangeListener { v, f ->
            before?.onFocusChange(v, f)
            i.setTextColor(if (f) C.DARK else C.TEXT2)
        }
        r.setOnClickListener { click() }
        list.addView(r, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4f) })
        return r
    }

    private fun message(text: String) {
        list.addView(label(text, 12f, C.TEXT2).apply { setPadding(dp(4f), dp(10f), dp(4f), dp(4f)) })
    }

    private fun showPlaces() {
        place = null
        dir = ""
        trail.clear()
        title.text = Lang.tr("Files")
        where.text = ""
        list.removeAllViews()
        val all = Storage.all(this)
        if (all.isEmpty()) {
            message("No places yet. They are added in Settings › Storage.")
            return
        }
        for (p in all) {
            row(if (p.smb) "mdi:folder-network-outline" else "mdi:usb-flash-drive-outline", p.label, Lang.tr(p.use.word)) { enter(p) }
        }
        list.getChildAt(0)?.requestFocus()
    }

    private fun enter(p: Storage.Place) {
        place = p
        trail.clear()
        title.text = p.src.name.ifBlank { Lang.tr(p.use.word) }
        open(if (p.smb) p.src.path.replace('/', '\\') else "", 0)
    }

    /** Shows [d] of the current place; [focus] is the row to put the cursor on. */
    private fun open(d: String, focus: Int) {
        val p = place ?: return
        dir = d
        where.text = if (p.smb) "\\\\${p.src.host}\\${p.src.share}" + (if (d.isEmpty()) "" else "\\$d") else d.ifEmpty { "USB" }
        list.removeAllViews()
        message(Lang.tr("Reading…"))
        val ticket = ++loading
        val app = applicationContext
        Bg.slow({
            try { Result.success(Storage.list(app, p, d)) } catch (e: Exception) { Result.failure(e) }
        }) { r ->
            if (ticket != loading || isFinishing) return@slow
            list.removeAllViews()
            val got = r?.getOrNull()
            if (got == null) {
                entries = emptyList()
                message(Storage.check(app, p)?.let { Lang.tr(it) } ?: Lang.tr("Couldn't read the folder"))
                return@slow
            }
            entries = got
            if (got.isEmpty()) message(Lang.tr("This folder is empty"))
            val fmt = java.text.SimpleDateFormat("yyyy.MM.dd", java.util.Locale.US)
            val cap = if (LowRam.on) 300 else 1000
            for ((i, e) in got.take(cap).withIndex()) {
                val icon = when {
                    e.dir -> "mdi:folder-outline"
                    Storage.kind(e.name) == "video" -> "mdi:movie-outline"
                    Storage.kind(e.name) == "picture" -> "mdi:image-outline"
                    else -> "mdi:file-outline"
                }
                val value = if (e.dir) (if (e.modified > 0) fmt.format(java.util.Date(e.modified)) else null)
                    else Storage.size(e.size) + (if (e.modified > 0) "  ·  " + fmt.format(java.util.Date(e.modified)) else "")
                row(icon, e.name, value) { choose(i) }
            }
            if (got.size > cap) message(Lang.tr("Only the first") + " $cap " + Lang.tr("are shown"))
            list.getChildAt(focus.coerceIn(0, maxOf(0, list.childCount - 1)))?.requestFocus()
            scroll.post { scroll.scrollTo(0, 0) }
        }
    }

    private fun choose(i: Int) {
        val p = place ?: return
        val e = entries.getOrNull(i) ?: return
        if (e.dir) {
            trail.add(dir to i)
            open(e.path, 0)
            return
        }
        when (Storage.kind(e.name)) {
            "video" -> {
                val id = if (p.use == Storage.Use.LIBRARY) MediaLib.idOf(this, if (p.smb) p.src.id else "usb", e.path) else null
                if (id != null) PlayerActivity.play(this, longArrayOf(id), 0)
                else toast(if (p.use == Storage.Use.LIBRARY) "Not in the library yet: Settings › Media › Look through the folders now" else "Films play from the library's folders")
            }
            "picture" -> showPicture(i)
            else -> toast("This kind of file can't be opened here")
        }
    }

    // ---------- pictures ----------

    private fun showPicture(i: Int) {
        val p = place ?: return
        val e = entries.getOrNull(i) ?: return
        shownPicture = i
        viewer.visibility = View.VISIBLE
        pictureName.text = e.name
        picture.setImageDrawable(null)
        val app = applicationContext
        val maxW = resources.displayMetrics.widthPixels
        val maxH = resources.displayMetrics.heightPixels
        Bg.slow({
            // a picture is read whole before it is made smaller: not too big on a TV short of memory
            val max = if (LowRam.on) 12L shl 20 else 40L shl 20
            val bytes = try { Storage.read(app, p, e.path, max) } catch (x: Exception) { null } ?: return@slow null
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            var sample = 1
            while (o.outWidth / (sample * 2) >= maxW && o.outHeight / (sample * 2) >= maxH) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        }) { b ->
            if (shownPicture != i || viewer.visibility != View.VISIBLE) return@slow
            if (b == null) toast("Couldn't show the picture") else picture.setImageBitmap(b)
        }
    }

    private fun stepPicture(by: Int) {
        var j = shownPicture + by
        while (j in entries.indices) {
            if (!entries[j].dir && Storage.kind(entries[j].name) == "picture") {
                showPicture(j)
                return
            }
            j += by
        }
    }

    private fun closePicture() {
        viewer.visibility = View.GONE
        picture.setImageDrawable(null)
        // the cursor on the picture's row
        list.getChildAt(shownPicture.coerceAtLeast(0))?.requestFocus()
        shownPicture = -1
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (viewer.visibility == View.VISIBLE) {
            if (event.action == KeyEvent.ACTION_DOWN) when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> stepPicture(-1)
                KeyEvent.KEYCODE_DPAD_RIGHT -> stepPicture(1)
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> closePicture()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val p = place
        if (p != null && trail.isNotEmpty()) {
            val (d, f) = trail.removeAt(trail.size - 1)
            open(d, f)
            return
        }
        // above the folder the place was opened at: its share's top, then the list of places
        if (p != null && p.smb && dir.isNotEmpty() && openedOn == null) {
            val up = dir.substringBeforeLast('\\', "")
            open(up, 0)
            return
        }
        if (p != null && openedOn == null) {
            showPlaces()
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    private fun toast(msg: String) = android.widget.Toast.makeText(this, Lang.tr(msg), android.widget.Toast.LENGTH_SHORT).show()

    companion object {
        fun open(ctx: Context, placeKey: String? = null) {
            val i = Intent(ctx, FilesActivity::class.java)
            placeKey?.let { i.putExtra("place", it) }
            ctx.startActivity(i)
        }
    }
}
