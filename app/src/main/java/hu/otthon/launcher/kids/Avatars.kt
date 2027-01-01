package hu.otthon.launcher.kids

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import java.io.File
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.core.Listener
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.R
import hu.otthon.launcher.ui.Glass
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.rounded

/**
 * The profiles' pictures. A choice is kept in config.json as text:
 *  - "" : the name's first letter on a candy gradient (as before)
 *  - "emoji:🦊" : an animal (or other picture) on its own gradient
 *  - "photo:person.anna" : a Home Assistant person's picture, kept in the app's own storage
 *  - "magnus:3:fox" : colour and picture of a profile on the Magnus server ([MagnusPeople])
 */
object Avatars {
    /** Emoji every TV here can draw (Android 8 has all of these). */
    val EMOJI = listOf(
        "🦊", "🐻", "🐼", "🐨", "🐯", "🦁", "🐸", "🐵",
        "🐶", "🐱", "🐰", "🦄", "🐧", "🐙", "🦖", "🐝",
        "🚀", "⚽", "🎸", "🌈", "⭐", "🍓", "🎨", "🏰"
    )

    fun isValid(choice: String): Boolean =
        choice.isEmpty() || choice.removePrefix("emoji:").let { choice.startsWith("emoji:") && it in EMOJI } ||
            (choice.startsWith("photo:") && choice.length > 6) || Listener.ofAvatar(choice) != null

    /** The gradient for an emoji: its own candy colour, so neighbouring choices differ. */
    fun colorOf(emoji: String): Int {
        val i = EMOJI.indexOf(emoji).coerceAtLeast(0)
        return KidsLook.CANDY[i % KidsLook.CANDY.size]
    }

    private fun file(ctx: Context, kids: Boolean) = File(ctx.filesDir, if (kids) "avatar_kids.png" else "avatar_main.png")

    private val cache = HashMap<String, Pair<Long, Bitmap>>()

    /** The saved photo, read once while the file stays the same. */
    @Synchronized
    private fun photo(ctx: Context, kids: Boolean): Bitmap? {
        val f = file(ctx, kids)
        if (!f.exists()) return null
        val key = f.name
        cache[key]?.let { (stamp, b) -> if (stamp == f.lastModified()) return b }
        val b = BitmapFactory.decodeFile(f.path) ?: return null
        cache[key] = f.lastModified() to b
        return b
    }

    /** The drawable for [choice]; the letter avatar when the choice can't be drawn. */
    fun drawable(ctx: Context, choice: String, name: String, kids: Boolean): Drawable {
        if (choice.startsWith("emoji:")) {
            val e = choice.removePrefix("emoji:")
            if (e in EMOJI) return AvatarDrawable(e, colorOf(e), emoji = true)
        }
        if (choice.startsWith("photo:")) photo(ctx, kids)?.let { return PhotoAvatarDrawable(it) }
        Listener.ofAvatar(choice)?.let { (colour, key) -> magnus(ctx, colour, key)?.let { return it } }
        return letter(name, kids)
    }

    /** A picture of a Magnus profile, or null while it has not come: a photo fills the circle, a drawing stands on the profile's colour. */
    fun magnus(ctx: Context, colour: Int, key: String): Drawable? =
        MagnusPeople.face(ctx, key)?.let { b -> if (b.hasAlpha()) PhotoAvatarDrawable(b, Listener.colour(colour)) else PhotoAvatarDrawable(b) }

    fun letter(name: String, kids: Boolean): Drawable =
        if (kids) AvatarDrawable(name.take(1).uppercase(), KidsLook.CANDY[0])
        else AvatarDrawable(name.take(1).uppercase(), KidsLook.GROWN, KidsLook.GROWN2)

    /** A Home Assistant person with a picture. */
    data class Person(val id: String, val name: String, val picture: String)

    /** The people in Home Assistant who have a picture. Background thread. */
    fun people(cfg: Config): List<Person> {
        val client = cfg.client() ?: return emptyList()
        val text = try {
            client.template(
                "{% for p in states.person %}{% if p.attributes.entity_picture %}" +
                    "{{ p.entity_id }}\t{{ p.name }}\t{{ p.attributes.entity_picture }}\n{% endif %}{% endfor %}"
            )
        } catch (e: Exception) { return emptyList() }
        return parsePeople(text)
    }

    fun parsePeople(text: String): List<Person> = text.lines().mapNotNull { line ->
        val parts = line.split('\t')
        if (parts.size < 3) return@mapNotNull null
        val id = parts[0].trim()
        val pic = parts[2].trim()
        if (!id.startsWith("person.") || pic.isEmpty()) null else Person(id, parts[1].trim().ifEmpty { id }, pic)
    }

    /**
     * Fetches the person's picture from Home Assistant, cuts the middle square and keeps it in the
     * app's own storage (not on the shared storage). Background thread.
     */
    fun savePhoto(ctx: Context, cfg: Config, person: Person, kids: Boolean): Boolean {
        val client = cfg.client() ?: return false
        val b = try { client.bitmap(person.picture, 512) } catch (e: Exception) { null } ?: return false
        val side = minOf(b.width, b.height)
        val sq = Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side)
        val out = if (side > 320) Bitmap.createScaledBitmap(sq, 320, 320, true) else sq
        val f = file(ctx, kids)
        val tmp = File(f.path + ".tmp")
        tmp.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return tmp.renameTo(f)
    }

    fun forget(ctx: Context, kids: Boolean) {
        file(ctx, kids).delete()
    }

    /**
     * The picture chooser: the letter, the built-in pictures and Home Assistant's people, as a
     * grid of round pictures. The cursor stays in the grid; Back closes it unchanged.
     */
    fun choose(act: Activity, cfg: Config, kids: Boolean, done: (choice: String, person: Person?) -> Unit) {
        val k = cfg.kids
        val who = if (kids) null else MagnusPeople.current(act, k)
        val name = if (kids) k.name else MagnusPeople.name(who, k)
        val now = if (kids) k.avatar else who?.avatar ?: k.mainAvatar
        // a drawing of Magnus that is one of these too
        val current = Listener.ofAvatar(now)?.let { (_, key) -> EMOJI.firstOrNull { Listener.drawingOf(it) == key } }?.let { "emoji:$it" } ?: now
        val d = Dialog(act, android.R.style.Theme_Translucent_NoTitleBar)
        val root = FrameLayout(act).apply { setBackgroundColor(Popup.SHADE) }
        val panel = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(act.dp(26f), act.dp(20f), act.dp(26f), act.dp(22f))
        }
        panel.addView(act.label("$name – picture", 16f, C.TEXT, bold = true))
        val grid = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
        panel.addView(grid, LinearLayout.LayoutParams(-2, -2).apply { topMargin = act.dp(14f) })
        val people = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
        panel.addView(people, LinearLayout.LayoutParams(-2, -2))
        Glass.under(panel, act)
        root.addView(panel, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        d.setContentView(root)
        d.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        var first: View? = null
        fun cell(pic: Drawable, desc: String, chosen: Boolean, pick: () -> Unit): View {
            val ring = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(act.dp(3f), Color.WHITE) }
            val mark = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(act.dp(2f), C.TEXT3) }
            return ImageView(act).apply {
                setImageDrawable(pic)
                isFocusable = true
                isClickable = true
                contentDescription = desc
                setPadding(act.dp(5f), act.dp(5f), act.dp(5f), act.dp(5f))
                foreground = if (chosen) mark else null
                setOnFocusChangeListener { v, f ->
                    v.foreground = if (f) ring else if (chosen) mark else null
                    Look.grow(v, f, 1.12f)
                }
                setOnClickListener { d.dismiss(); pick() }
                if (chosen || first == null) first = this
            }
        }
        val per = 9
        fun rowOf(parent: LinearLayout, cells: List<View>) {
            cells.chunked(per).forEach { chunk ->
                val r = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
                chunk.forEach { r.addView(it, LinearLayout.LayoutParams(act.dp(76f), act.dp(76f)).apply { setMargins(act.dp(5f), act.dp(5f), act.dp(5f), act.dp(5f)) }) }
                parent.addView(r)
            }
        }
        val cells = ArrayList<View>()
        cells.add(cell(letter(name, kids), "Letter", current.isEmpty()) { done("", null) })
        EMOJI.forEach { e ->
            cells.add(cell(AvatarDrawable(e, colorOf(e), emoji = true), e, current == "emoji:$e") { done("emoji:$e", null) })
        }
        rowOf(grid, cells)

        // Home Assistant's people, with their own pictures, when there are any
        if (cfg.haEnabled) {
            val wait = act.label("Looking for pictures in Home Assistant…", 11f, C.TEXT3).apply { setPadding(act.dp(5f), act.dp(12f), 0, 0) }
            people.addView(wait)
            Bg.run({
                people(cfg).mapNotNull { p ->
                    val b = try { cfg.client()?.bitmap(p.picture, 160) } catch (e: Exception) { null }
                    b?.let { p to it }
                }
            }) { found ->
                if (!d.isShowing) return@run
                people.removeAllViews()
                if (found.isNullOrEmpty()) {
                    people.addView(act.label("A person's picture from Home Assistant (Settings › People) can be used here too.", 11f, C.TEXT3).apply { setPadding(act.dp(5f), act.dp(12f), 0, 0) })
                    return@run
                }
                people.addView(act.label("From Home Assistant", 12f, C.TEXT2).apply { setPadding(act.dp(5f), act.dp(12f), 0, act.dp(2f)) })
                val pcells = found.map { (p, b) ->
                    cell(PhotoAvatarDrawable(b), p.name, current == "photo:${p.id}") { done("photo:${p.id}", p) }
                }
                rowOf(people, pcells)
            }
        }
        d.setOnShowListener { first?.requestFocus() }
        d.show()
    }
}

/** A round photo, cut to a circle, or a drawing on a round ground. */
class PhotoAvatarDrawable(
    private val bitmap: Bitmap,
    /** For a drawing without a background: this colour, made light, under it. 0: the picture fills the circle. */
    ground: Int = 0
) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val m = Matrix()
    private val under = if (ground == 0) null else Paint(Paint.ANTI_ALIAS_FLAG).apply {
        fun light(v: Int) = (v + (255 - v) * 0.6f).toInt()
        color = Color.rgb(light(Color.red(ground)), light(Color.green(ground)), light(Color.blue(ground)))
    }

    init {
        if (under == null) p.shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    }

    override fun draw(c: Canvas) {
        val b = bounds
        val size = minOf(b.width(), b.height()).toFloat()
        val side = minOf(bitmap.width, bitmap.height).toFloat()
        under?.let { c.drawCircle(b.exactCenterX(), b.exactCenterY(), size / 2f, it) }
        val s = size / side * (if (under != null) 0.72f else 1f)
        m.reset()
        m.setScale(s, s)
        m.postTranslate(b.exactCenterX() - bitmap.width * s / 2f, b.exactCenterY() - bitmap.height * s / 2f)
        if (under != null) return c.drawBitmap(bitmap, m, p)
        p.shader.setLocalMatrix(m)
        c.drawCircle(b.exactCenterX(), b.exactCenterY(), size / 2f, p)
    }

    override fun setAlpha(alpha: Int) { p.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { p.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
