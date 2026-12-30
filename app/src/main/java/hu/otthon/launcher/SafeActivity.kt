package hu.otthon.launcher

import hu.otthon.launcher.ui.Edge
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.base.Guard
import hu.otthon.launcher.kids.KidsTime
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.kids.PinPad
import hu.otthon.launcher.kids.Profile
import hu.otthon.launcher.base.SafeMode
import hu.otthon.launcher.base.StockHome
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label

/**
 * The home screen in safe mode ([SafeMode]): the basics only, made of Android's own plain views,
 * so it works when the launcher's own parts do not. The apps, the TV's settings, the TV's own
 * home screen, and a button to try the normal home screen again. In the kids profile only the
 * kids' apps are here, and everything else asks for the PIN.
 */
class SafeActivity : Activity() {
    private var kidsApps: List<String>? = null
    private var pin = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        readKids()
        build()
    }

    /** The kids profile, if the settings can be read at all (they may be what is broken). */
    private fun readKids() {
        Guard.run("SafeKids") {
            val cfg = Config.load(this)
            if (Profile.kids(this, cfg)) {
                kidsApps = cfg.kids.apps
                pin = KidsTime.pin(this, cfg)
            }
        }
    }

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    private fun text(s: String, size: Float, color: Int) = TextView(this).apply {
        text = Lang.tr(s)
        textSize = size
        setTextColor(color)
    }

    private fun button(s: String, onClick: () -> Unit) = text(s, 16f, Color.WHITE).apply {
        isFocusable = true
        setPadding(dp(18f), dp(10f), dp(18f), dp(10f))
        gravity = Gravity.CENTER
        background = shape(0x33FFFFFF)
        setOnFocusChangeListener { v, f -> v.background = shape(if (f) 0xCC2F6FED.toInt() else 0x33FFFFFF) }
        setOnClickListener { onClick() }
    }

    private fun shape(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(10f).toFloat()
    }

    private fun build() {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(Edge.SIDE), dp(32f), dp(Edge.SIDE), dp(24f))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF1B2633.toInt(), 0xFF0B0F14.toInt()))
        }
        col.addView(text("Safe mode", 30f, Color.WHITE))
        col.addView(text("The home screen stopped twice in a short time, so it started with the basics only.", 15f, 0xFFB9C2CC.toInt()).apply {
            setPadding(0, dp(6f), 0, 0)
        })
        SafeMode.reason(this).takeIf { it.isNotBlank() }?.let { r ->
            col.addView(TextView(this).apply {
                text = r
                textSize = 12f
                setTextColor(0xFF8A96A3.toInt())
                maxLines = 2
                setPadding(0, dp(4f), 0, dp(4f))
            })
        }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(14f), 0, dp(18f))
        }
        fun add(v: View) = actions.addView(v, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(12f) })
        val retry = button("Try the normal home screen") { grownUp { SafeMode.leave(this); CrashLog.restartNow(this) } }
        add(retry)
        add(button("TV settings") { grownUp { startActivity(Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } })
        if (StockHome.intent(this) != null) add(button("The TV's own home screen") { grownUp { StockHome.open(this) } })
        col.addView(actions)
        col.addView(text(if (kidsApps != null) "Kids' apps" else "Apps", 18f, Color.WHITE))
        val grid = GridLayout(this).apply {
            columnCount = 5
            setPadding(0, dp(8f), 0, 0)
        }
        for ((pkg, label) in apps()) {
            grid.addView(button(label) { launch(pkg) }.apply { maxLines = 2 }, GridLayout.LayoutParams().apply {
                width = dp(200f)
                setMargins(0, 0, dp(12f), dp(12f))
            })
        }
        col.addView(ScrollView(this).apply { addView(grid) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(col)
        retry.requestFocus()
    }

    /** The TV's apps for the remote, by name; in the kids profile the kids' apps only. */
    private fun apps(): List<Pair<String, String>> {
        val pm = packageManager
        val seen = LinkedHashMap<String, String>()
        for (cat in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
            val found = try { pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(cat), 0) } catch (e: Exception) { emptyList() }
            for (ri in found) {
                val pkg = ri.activityInfo.packageName
                if (pkg == packageName || pkg in seen) continue
                seen[pkg] = try { ri.loadLabel(pm).toString() } catch (e: Exception) { pkg }
            }
        }
        val kids = kidsApps
        return seen.entries.filter { kids == null || it.key in kids }.map { it.key to it.value }.sortedBy { it.second.lowercase() }
    }

    private fun launch(pkg: String) {
        val pm = packageManager
        val i = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg) ?: return
        try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
    }

    /** In the kids profile, what is not for the kids asks for the PIN first (and with no way to ask, is not done). */
    private fun grownUp(ok: () -> Unit) {
        if (kidsApps == null || pin.isBlank()) {
            ok()
            return
        }
        Guard.run("SafePin") {
            PinPad.ask(this, "PIN", null) { entered -> if (entered == pin) ok() }
        }
    }

    // the home screen: Back has nowhere to go
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {}
}
