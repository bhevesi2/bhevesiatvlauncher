package hu.otthon.launcher.kids

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import hu.otthon.launcher.apps.AppColors
import hu.otthon.launcher.apps.AppEntry
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.ColScroller
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.ui.FocusGlide
import hu.otthon.launcher.base.Lang
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.media.RecoPanel
import hu.otthon.launcher.ui.RowScroller
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.rounded

/**
 * A big, friendly app tile: the app's banner in a rounded candy-coloured frame, its name below.
 * It bounces up when the cursor arrives.
 */
class KidTile(ctx: Context, val app: AppEntry, candy: Int) : LinearLayout(ctx) {
    val card = FrameLayout(ctx)
    private val name: TextView

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        clipChildren = false
        clipToPadding = false
        val radius = ctx.dp(20f).toFloat()
        card.isFocusable = true
        card.isClickable = true
        card.clipToOutline = true
        card.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        card.background = rounded(0xFF20222A.toInt(), radius, ctx.dp(3f), candy)
        card.setPadding(ctx.dp(3f), ctx.dp(3f), ctx.dp(3f), ctx.dp(3f))
        card.contentDescription = app.label
        FocusGlide.shape(card, radius, 0f)
        FocusGlide.glow(card, AppColors.of(app))
        val banner = app.banner
        if (banner != null) {
            card.addView(ImageView(ctx).apply {
                setImageDrawable(banner)
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
                background = rounded(0xFF20222A.toInt(), radius - ctx.dp(3f))
            }, FrameLayout.LayoutParams(-1, -1))
        } else {
            card.addView(ImageView(ctx).apply { setImageDrawable(app.icon) }, FrameLayout.LayoutParams(ctx.dp(56f), ctx.dp(56f), Gravity.CENTER))
        }
        addView(card, LayoutParams(-1, 0, 1f))
        name = ctx.label(app.label, 15f, C.TEXT).apply {
            typeface = KidsLook.headline
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setShadowLayer(ctx.dp(3f).toFloat(), 0f, ctx.dp(1f).toFloat(), 0x99000000.toInt())
            setPadding(0, ctx.dp(10f), 0, 0)
        }
        addView(name, LayoutParams(-1, -2))
        card.setOnFocusChangeListener { v, f ->
            name.setTextColor(if (f) candy else C.TEXT)
            val s = if (f) 1.1f else 1f
            val a = v.animate().scaleX(s).scaleY(s).setDuration(if (f) 380 else 200)
            a.interpolator = if (f && Motion.level == Motion.FULL) OvershootInterpolator(2.4f) else Motion.EASE
            a.start()
            name.animate().translationY(if (f) context.dp(6f).toFloat() else 0f).setDuration(220).start()
            if (f && Motion.level == Motion.FULL) wiggle(v)
        }
    }

    private fun wiggle(v: View) {
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 520
            addUpdateListener {
                val t = it.animatedFraction
                v.rotation = sin(t * Math.PI.toFloat() * 3f) * 2.4f * (1f - t)
            }
            start()
        }
    }
}

/**
 * The kids home screen: a big clock and a hello, the time left, the allowed apps as big tiles,
 * and below them what those apps recommend. [onAvatar] opens the profile switch.
 */
class KidsHome(private val act: Activity, private val onBonus: () -> Unit = {}, private val onAvatar: () -> Unit) : FrameLayout(act) {
    private val main = LinearLayout(act)
    val clock: TextView
    private val hello: TextView
    private val timePill: TextView
    val avatar: ImageView
    val tiles = LinearLayout(act)
    private val tileScroll = RowScroller(act)
    val reco = RecoPanel(act)
    private val recoScroll = ColScroller(act)
    private val empty: TextView
    private val bubble: TextView
    val sleep: SleepView
    private var kids: Kids? = null

    init {
        clipChildren = false
        val side = act.dp(56f)
        main.orientation = LinearLayout.VERTICAL
        main.clipChildren = false
        main.setPadding(0, act.dp(30f), 0, act.dp(16f))
        addView(main, LayoutParams(-1, -1))

        val top = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        clock = act.label("--:--", 54f, C.TEXT).apply { typeface = KidsLook.headline; letterSpacing = -0.01f }
        hello = act.label("", 22f, KidsLook.CANDY[1]).apply {
            typeface = KidsLook.headline
            setShadowLayer(act.dp(4f).toFloat(), 0f, act.dp(1f).toFloat(), 0x80000000.toInt())
        }
        col.addView(clock)
        col.addView(hello)
        top.addView(col)
        top.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))
        timePill = act.label("", 15f, C.DARK).apply {
            typeface = KidsLook.headline
            setPadding(act.dp(16f), act.dp(8f), act.dp(16f), act.dp(8f))
            visibility = View.GONE
        }
        // room for the avatar, which sits on top of everything (also over the sleep screen)
        top.addView(timePill, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = act.dp(14f + 52f) })
        avatar = ImageView(act).apply {
            isFocusable = true
            isClickable = true
            contentDescription = "Profiles"
            FocusGlide.shape(this, -1f)
            setOnClickListener { onAvatar() }
            setOnFocusChangeListener { v, f -> v.animate().scaleX(if (f) 1.12f else 1f).scaleY(if (f) 1.12f else 1f).setDuration(180).start() }
        }
        main.addView(top, LinearLayout.LayoutParams(-1, -2).apply { leftMargin = side; rightMargin = side })

        main.addView(View(act), LinearLayout.LayoutParams(1, 0, 0.6f))

        tileScroll.setPadding(side, act.dp(14f), side, act.dp(14f))
        tiles.orientation = LinearLayout.HORIZONTAL
        tiles.clipChildren = false
        tileScroll.addView(tiles, FrameLayout.LayoutParams(-2, act.dp(170f)))
        main.addView(tileScroll, LinearLayout.LayoutParams(-1, -2))
        empty = act.label("A grown-up can choose the apps in Settings › Kids profile.", 16f, C.TEXT).apply {
            typeface = KidsLook.headline
            visibility = View.GONE
        }
        main.addView(empty, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = side; topMargin = act.dp(10f) })

        // rows scrolled up stay inside the rows' own area: they must not be drawn over the tiles
        recoScroll.clipToPadding = false
        recoScroll.clipChildren = true
        recoScroll.setPadding(0, act.dp(10f), 0, act.dp(10f))
        recoScroll.addView(reco, FrameLayout.LayoutParams(-1, -2))
        recoScroll.anchor = { v -> reco.scrollFor(v) }
        main.addView(recoScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        bubble = act.label("", 17f, C.DARK).apply {
            typeface = KidsLook.headline
            background = rounded(0xF5FFF4D6.toInt(), act.dp(22f).toFloat())
            setPadding(act.dp(20f), act.dp(10f), act.dp(20f), act.dp(10f))
            alpha = 0f
            elevation = act.dp(8f).toFloat()
        }
        addView(bubble, LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = act.dp(26f) })

        sleep = SleepView(act) { onBonus() }
        sleep.visibility = View.GONE
        addView(sleep, LayoutParams(-1, -1))
        // the avatar stays above the sleep screen: a grown-up can still switch profiles
        addView(avatar, LayoutParams(act.dp(52f), act.dp(52f), Gravity.TOP or Gravity.END).apply {
            topMargin = act.dp(44f)
            rightMargin = side
        })
    }

    fun bind(cfg: Config, apps: List<AppEntry>, launch: (AppEntry) -> Unit) {
        val k = cfg.kids
        kids = k
        hello.text = "Hi, ${k.name}!"
        avatar.setImageDrawable(KidsLook.kidAvatar(act, k))
        tiles.removeAllViews()
        val w = act.dp(250f)
        apps.forEachIndexed { i, app ->
            val t = KidTile(act, app, KidsLook.CANDY[i % KidsLook.CANDY.size])
            t.card.setOnClickListener { launch(app) }
            tiles.addView(t, LinearLayout.LayoutParams(w, -1).apply { if (i > 0) leftMargin = act.dp(22f) })
        }
        empty.visibility = if (apps.isEmpty()) View.VISIBLE else View.GONE
    }

    fun firstTile(): View? = (tiles.getChildAt(0) as? KidTile)?.card

    /** The time-left pill, and the sleep screen when nothing may be watched now. */
    fun showStatus(s: KidsTime.Status) {
        val k = kids ?: return
        val left = s.left
        if (s.bonusUntil != null) {
            timePill.visibility = View.VISIBLE
            val at = java.time.Instant.ofEpochMilli(s.bonusUntil).atZone(java.time.ZoneId.systemDefault()).toLocalTime()
            timePill.text = "🎁 " + Lang.tr("Extra time until") + " " + String.format("%d:%02d", at.hour, at.minute)
            timePill.background = rounded(KidsLook.CANDY[3], act.dp(20f).toFloat())
        } else if (s.blocked == null && left != null) {
            timePill.visibility = View.VISIBLE
            timePill.text = if (left >= 60) "⏱ ${left / 60} h ${left % 60} min left" else "⏱ $left min left"
            val c = when {
                left <= 5 -> 0xFFFF8F8F.toInt()
                left <= 15 -> KidsLook.CANDY[1]
                else -> KidsLook.CANDY[2]
            }
            timePill.background = rounded(c, act.dp(20f).toFloat())
        } else if (s.blocked == null && s.bedtime != null) {
            timePill.visibility = View.VISIBLE
            timePill.text = "🌙 Until ${s.bedtime}"
            timePill.background = rounded(KidsLook.CANDY[4], act.dp(20f).toFloat())
        } else {
            timePill.visibility = View.GONE
        }
        val asleep = s.blocked != null
        if (asleep) {
            val (title, sub) = KidsTime.describe(s, k.name)
            sleep.set(title, sub, s.blocked == KidsTime.Reason.EARLY)
        }
        if (asleep != (sleep.visibility == View.VISIBLE)) {
            sleep.visibility = if (asleep) View.VISIBLE else View.GONE
            main.descendantFocusability = if (asleep) ViewGroup.FOCUS_BLOCK_DESCENDANTS else ViewGroup.FOCUS_AFTER_DESCENDANTS
            if (asleep) sleep.more.requestFocus() else firstTile()?.requestFocus()
        }
    }

    val asleep: Boolean get() = sleep.visibility == View.VISIBLE

    /** A friendly note at the top, for a few seconds: why an app did not open. */
    fun say(text: String) {
        bubble.text = text
        bubble.animate().cancel()
        bubble.translationY = -act.dp(20f).toFloat()
        bubble.animate().alpha(1f).translationY(0f).setDuration(260).setInterpolator(OvershootInterpolator(1.6f)).withEndAction {
            bubble.animate().alpha(0f).setStartDelay(3200).setDuration(400).start()
        }.start()
    }

    /** Everything the reindeer and bears may walk on. */
    fun places(): List<View> {
        val out = ArrayList<View>()
        for (i in 0 until tiles.childCount) (tiles.getChildAt(i) as? KidTile)?.let { out.add(it.card) }
        out.add(avatar)
        if (timePill.visibility == View.VISIBLE) out.add(timePill)
        return out
    }
}
