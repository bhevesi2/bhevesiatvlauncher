package hu.otthon.launcher

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import hu.otthon.launcher.tv.AmpVolume
import hu.otthon.launcher.tv.AutoOff
import hu.otthon.launcher.tv.ButtonWatch
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.tv.ColorKeys
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.base.Guard
import hu.otthon.launcher.kids.KidsGuard
import hu.otthon.launcher.kids.KidsTime
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.kids.Profile
import hu.otthon.launcher.home.QuickPanel
import hu.otthon.launcher.tv.SettingsKey
import hu.otthon.launcher.tv.SleepTimer
import hu.otthon.launcher.tv.TvState
import hu.otthon.launcher.tv.VolumeWatch

/**
 * Sees the remote's colour buttons in every app, before the app does, and runs their actions.
 * Buttons without an action pass through untouched (teletext, the programme guide …).
 *
 * It also keeps the kids profile safe: it sees every app that comes to the front and sends the
 * TV back to the kids home screen when it is not one of the allowed apps (or the TV time is
 * over), counts the minutes spent in the allowed apps, and switches to the kids profile when the
 * TV goes to sleep, if it is set to start with it.
 */
class KeyService : AccessibilityService() {
    companion object {
        /** True inside the service's own process while it is bound. */
        @Volatile var bound = false

        /**
         * True while the TV has the service bound. It runs in a process of its own (":keys"), so
         * the launcher asks the TV's accessibility manager instead of reading a flag.
         */
        fun isOn(ctx: Context): Boolean {
            if (bound) return true
            // asked on every button press: the answer of the last few seconds will do, the
            // question itself is a trip to the system (slow on the Sony)
            val now = android.os.SystemClock.uptimeMillis()
            if (now - onAt < 3000) return onLast
            val on = try {
                val am = ctx.getSystemService(Context.ACCESSIBILITY_SERVICE) as android.view.accessibility.AccessibilityManager
                am.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                    .any { it.resolveInfo?.serviceInfo?.let { si -> si.packageName == ctx.packageName && si.name.endsWith("KeyService") } == true }
            } catch (e: Exception) {
                false
            }
            onLast = on
            onAt = now
            return on
        }

        @Volatile private var onLast = false
        @Volatile private var onAt = -10_000L
    }

    private var cfg: Config? = null
    private var cfgAt = 0L
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var lastCount = 0L

    private val volumeWatch by lazy { VolumeWatch(this) { config() } }

    private fun config(): Config? {
        val now = System.currentTimeMillis()
        return cfg?.takeIf { now - cfgAt < 5000 } ?: try {
            Config.current(this).also { cfg = it; cfgAt = now }
        } catch (e: Exception) {
            null
        }
    }

    private val screenOff = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context?, i: android.content.Intent?) {
            SleepTimer.screenOff(this@KeyService)
            val c = config() ?: return
            // ready for whoever comes next: the profile picker (or the kids profile) on the home screen
            if (Profile.onSleep(this@KeyService, c)) {
                try {
                    startActivity(android.content.Intent(this@KeyService, HomeActivity::class.java)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        .putExtra("wake", true))
                } catch (e: Exception) { }
            }
        }
    }

    /** Twice a minute: is the time over, and one more minute watched? */
    private val tick = object : Runnable {
        override fun run() {
            handler.postDelayed(this, 30_000L)
            SleepTimer.check(this@KeyService)
            val c = config() ?: return
            if (!Profile.kids(this@KeyService, c)) return
            val front = KidsGuard.front ?: return
            val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            if (!pm.isInteractive) return
            val app = applicationContext
            Bg.run({
                KidsTime.refresh(c)
                val now = System.currentTimeMillis()
                if (KidsGuard.front == front && KidsGuard.watching(packageName, c) && now - lastCount >= 59_000L) {
                    lastCount = now
                    KidsTime.countMinute(app, c)
                }
                KidsTime.status(app, c)
            }) { st ->
                if (st != null && KidsGuard.front == front && !KidsGuard.allowed(app, c, front, st)) {
                    KidsGuard.bounce(app, front, st.blocked)
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        CrashLog.install(this)
        bound = true
        ButtonWatch.hold(this)
        // the window changes too, not only the keys: the kids profile needs to see which app is in front
        serviceInfo = serviceInfo?.apply {
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        }
        try { registerReceiver(screenOff, android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF)) } catch (e: Exception) { }
        AutoOff.listen(this)
        volumeWatch.start()
        handler.postDelayed(tick, 30_000L)
        config()?.let { Profile.checkBoot(this, it) }
    }

    override fun onDestroy() {
        bound = false
        ButtonWatch.letGo()
        handler.removeCallbacks(tick)
        try { unregisterReceiver(screenOff) } catch (e: Exception) { }
        volumeWatch.stop()
        AutoOff.stop(this)
        super.onDestroy()
    }

    /** The app last told to the main process, so each change is passed on once. */
    private var lastFront: String? = null
    /** The launcher's own screen last in front was one of the library's players (another app over it changes nothing). */
    private var wasInPlayer = false

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        QuickPanel.onAppChanged(pkg, packageName)
        val cls = event.className?.toString()
        // the library's player gone from the front without saying so (it broke): the TV no longer counts as watching
        if (pkg == packageName && TvState.counts(pkg, cls, packageName)) {
            val inPlayer = cls == "$packageName.PlayerActivity" || cls == "$packageName.VlcPlayerActivity"
            if (wasInPlayer && !inPlayer) PopupService.player(this, "")
            wasInPlayer = inPlayer
        }
        if (TvState.counts(pkg, cls, packageName) && pkg != lastFront) {
            lastFront = pkg
            // kept, so a main process that starts again later still knows it
            Prefs.of(this).edit().putString("front_app", pkg).apply()
            PopupService.front(this, pkg)
        }
        if (!KidsGuard.relevant(this, pkg)) return
        KidsGuard.front = pkg
        KidsGuard.screen(pkg, cls, packageName)
        val c = config() ?: return
        if (!Profile.kids(this, c) || (pkg == packageName && !KidsGuard.inLibrary)) return
        val st = KidsTime.status(this, c)
        if (!KidsGuard.allowed(this, c, pkg, st)) KidsGuard.bounce(this, pkg, if (pkg == packageName || pkg in c.kids.apps) st.blocked else null)
    }

    override fun onInterrupt() {}

    /**
     * Every button of the remote, in every app, comes here first. Whatever goes wrong in here, the
     * button goes on to the TV: an error lets it through, and after a few the service only
     * watches until it starts again ([Guard]). A remote that stops working is the worst that
     * could happen here.
     */
    override fun onKeyEvent(event: KeyEvent): Boolean = filter(event)

    /** The button behind the service's wall: true only when it was handled here (also for the tests). */
    internal fun filter(event: KeyEvent): Boolean = Guard.get("KeyService", { false }) { key(event) }

    private fun key(event: KeyEvent): Boolean {
        // Home Assistant's "nobody here" warning is on screen: any button keeps the TV on
        if (AutoOff.key(this, event)) return true
        if (SettingsKey.isKey(event.keyCode)) {
            val c = config() ?: return false
            if (event.action == KeyEvent.ACTION_DOWN) android.util.Log.i("OtthonQuick", "gear seen by the button service, mode ${c.settingsKey}")
            // no settings for the kids: the button stays with the TV (which, without Google TV home, ignores it)
            if (Profile.kids(this, c)) return false
            return SettingsKey.handle(this, c, event)
        }
        if (AmpVolume.isKey(event.keyCode)) {
            val c = config() ?: return false
            return AmpVolume.handle(this, c, event)
        }
        if (ColorKeys.key(event.keyCode) == null) return false
        // the settings are read again at most every few seconds, not on every key
        val c = config() ?: return false
        if (!c.colorKeysEverywhere || Profile.kids(this, c)) return false
        return ColorKeys.handle(this, c, event)
    }
}
