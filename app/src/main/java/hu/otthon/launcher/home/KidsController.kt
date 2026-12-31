package hu.otthon.launcher.home

import hu.otthon.launcher.kids.KidsLibrary
import hu.otthon.launcher.MediaActivity
import android.view.View
import hu.otthon.launcher.tv.Adb
import hu.otthon.launcher.apps.Apps
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.HomeActivity
import hu.otthon.launcher.core.Listener
import hu.otthon.launcher.kids.KidsTime
import hu.otthon.launcher.kids.MagnusPeople
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.kids.PinGuard
import hu.otthon.launcher.kids.PinPad
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.kids.Profile
import hu.otthon.launcher.ui.label

/** The kids profile on the home screen: switching profiles, the time left and bedtime, sending the TV to sleep, the PIN. */
class KidsController(h: HomeActivity) : HomePart(h) {
    internal var kidsOn = false

    internal var kidsAsleepSince = 0L

    internal var kidsSentToSleep = ""

    internal val onProfile: () -> Unit = { guard {
        h.signature = ""
        if (h.resumed) {
            h.reload()
            h.critters?.setCount(h.cfg.critters, h.cfg.christmas)
            h.recos.loadReco()
            h.topBar.onMinute()
        }
    } }

    fun bindKids() = guard { bindKidsUnguarded() }

    private fun bindKidsUnguarded() {
        with(h) {
            // the films tile stands among the apps, where a grown-up put it
            val apps = cfg.kids.apps.mapNotNull {
                when (it) {
                    KidsLibrary.PKG -> KidsLibrary.entry(this, cfg)
                    KidsLibrary.PHOTOS -> KidsLibrary.photos(this)
                    else -> Apps.one(this, it)
                }
            }
            kidsHome.bind(cfg, apps) { app ->
                if (app.pkg == KidsLibrary.PKG) MediaActivity.open(this)
                else if (app.pkg == KidsLibrary.PHOTOS) hu.otthon.launcher.PhotosActivity.open(this)
                else if (!Apps.launch(this, app.pkg)) kidsHome.say("${app.label} does not open 🙈")
            }
            kidsHome.reco.onHold = null
            kidsHome.firstTile()?.requestFocus() ?: kidsHome.avatar.requestFocus()
            updateKids(force = true)
    }
    }

    fun updateKids(force: Boolean) = guard { updateKidsUnguarded(force) }

    /** Time left and the sleep screen; Home Assistant's helpers are read at most once a minute. */
    private fun updateKidsUnguarded(force: Boolean) {
        with(h) {
            val c = cfg
            val app = applicationContext
            Bg.run({
                KidsTime.refresh(c, force)
                KidsTime.status(app, c)
            }) { st ->
                if (st == null || !kidsOn) return@run
                kidsHome.showStatus(st)
                sleepTvLater(st)
            }
    }
    }

    /**
     * Ten minutes after the sleep screen came up for bedtime or the end of the day's time, the TV
     * goes to sleep too (once a day, through Home Assistant's ADB connection).
     */
    fun sleepTvLater(st: KidsTime.Status) {
        with(h) {
            val r = st.blocked
            if (r != KidsTime.Reason.BEDTIME && r != KidsTime.Reason.USED_UP) {
                kidsAsleepSince = 0L
                return
            }
            val now = System.currentTimeMillis()
            if (kidsAsleepSince == 0L) kidsAsleepSince = now
            val today = java.time.LocalDate.now().toString() + r.name
            if (now - kidsAsleepSince >= 10 * 60_000L && kidsSentToSleep != today && cfg.haEnabled) {
                kidsSentToSleep = today
                Adb.run(this, cfg, "input keyevent KEYCODE_SLEEP") { }
            }
    }
    }

    /** The avatar on the kids screen: back to the grown-ups' profile, with the PIN. */
    fun leaveKids() {
        with(h) {
            // several grown-ups: which of them, then the PIN
            if (MagnusPeople.grown(this, cfg.kids).size > 1) {
                Profile.ask(this)
                askProfile()
            } else withPin({ kidsHome.say("That's not the PIN 🔒") }) { Profile.set(this, false) }
    }
    }

    /**
     * Asks for the PIN (Home Assistant's newest one, read first) and runs [ok] when it is right.
     * Without a PIN [ok] runs straight away.
     */
    /** The sleep screen's "More time": a grown-up's PIN, then how much. Only on this TV. */
    fun moreKidsTime() {
        with(h) {
            withPin({ kidsHome.say("That's not the PIN") }, Lang.tr("More time")) {
                val minutes = listOf(15, 30, 60)
                Popup.menu(this, Lang.tr("More time"), listOf("+15 min", "+30 min", "+1 h")) { i ->
                    KidsTime.grant(this, minutes[i])
                    updateKids(force = false)
                    kidsHome.say("🎁 +" + (if (minutes[i] == 60) "1 h" else "${minutes[i]} min"))
                }
            }
    }
    }

    fun withPin(wrong: () -> Unit, ok: () -> Unit) = with(h) {
        withPin(wrong, null, ok)
    }

    fun withPin(wrong: () -> Unit, title: String?, ok: () -> Unit) {
        with(h) {
            // one PIN question at a time; one left open by a failure does not block the next for long
            val now = android.os.SystemClock.uptimeMillis()
            if (pinAsked && now - pinAskedAt < 20_000L) return
            // too many wrong tries: a while before the next one (a 4-digit PIN is not to be guessed)
            val wait = PinGuard.waitSeconds(this)
            if (wait > 0) {
                val text = Lang.tr("Too many wrong tries: try again in") + " " + (if (wait >= 60) "${(wait + 59) / 60} min" else "$wait s")
                if (kidsOn) kidsHome.say(text) else picker.say(text)
                return
            }
            pinAsked = true
            pinAskedAt = now
            val c = cfg
            val app = applicationContext
            val kept = try { KidsTime.pin(this, c) } catch (e: Exception) { CrashLog.note(e); "" }
            val head = title ?: "${MagnusPeople.mainName(this, c.kids)}'s profile"
            // The PIN Home Assistant has now: asked in the background while the PIN is typed (a slow
            // Home Assistant must not keep the question from coming up).
            fun fresh(then: (String?) -> Unit) = Bg.run({ KidsTime.refresh(c, true); KidsTime.pin(app, c) }) { p -> then(p) }
            fun ask(pin: String) {
                try {
                    var latest: String? = null
                    fresh { p -> latest = p?.takeIf { it.isNotBlank() } }
                    PinPad.ask(this, head, "Enter the PIN", closed = { pinAsked = false }) { entered ->
                        fun right() { PinGuard.right(this); ok() }
                        fun bad() { PinGuard.wrong(this); wrong() }
                        when {
                            // the PIN kept on this TV counts until Home Assistant's newest is in
                            entered == latest || (latest == null && entered == pin) -> right()
                            // changed in Home Assistant this moment: asked once more before it counts as wrong
                            else -> fresh { p -> if (p != null && p.isNotBlank() && entered == p) right() else bad() }
                        }
                    }
                } catch (e: Exception) {
                    // the question could not come up: nothing is left waiting for it
                    pinAsked = false
                    CrashLog.note(e)
                }
            }
            if (kept.isNotBlank()) {
                ask(kept)
                return
            }
            // no PIN kept on this TV yet: Home Assistant may have one, so it is asked first
            fresh { p ->
                val pin = p ?: ""
                if (pin.isBlank() || isFinishing) {
                    pinAsked = false
                    if (pin.isBlank() && !isFinishing) ok()
                    return@fresh
                }
                ask(pin)
            }
    }
    }

    internal var pinAsked = false

    internal var pinAskedAt = 0L

    fun askProfile() = guard { askProfileUnguarded() }

    /** Shows "Who's watching?" when the TV has just woken up or started. */
    private fun askProfileUnguarded() {
        with(h) {
            val asked = Profile.askPending(this, cfg)
            if (asked || kidsOn) switching = false
            if (!asked && !switching) {
                if (picker.visibility == View.VISIBLE && !cfg.kids.on) picker.visibility = View.GONE
                return
            }
            if (picker.visibility == View.VISIBLE) return
            critters?.paused = true
            picker.show(cfg.kids, kidsOn)
            MagnusPeople.refresh(this)
    }
    }

    /** The picker was opened by a grown-up from the quick settings, not by the TV waking up: Back closes it. */
    private var switching = false

    fun switchPerson() {
        if (kidsOn) return
        switching = true
        askProfile()
    }

    /** Back on the picker: true when it may simply be closed. */
    fun leavePicker(): Boolean = with(h) {
        if (!switching || Profile.askPending(this, cfg)) return false
        switching = false
        picker.hide()
        critters?.paused = recos.expanded
        true
    }

    /** What the Magnus server said about its profiles has changed. */
    internal val onPeople: () -> Unit = { guard {
        if (h.resumed && !h.reskin()) {
            h.reload()
            h.picker.update(h.cfg.kids)
        }
    } }

    private var opening = false

    /** The profile [person] of the Magnus server; a locked one asks for its own PIN too. Without an answer the TV opens all the same. */
    private fun openPerson(person: Listener, done: () -> Unit) {
        with(h) {
            fun go(pin: String) {
                if (opening) return
                opening = true
                MagnusPeople.open(this, person, pin) { r, words ->
                    opening = false
                    if (isFinishing) return@open
                    when (r) {
                        MagnusPeople.Opened.YES -> done()
                        MagnusPeople.Opened.WRONG_PIN -> picker.say(words)
                        MagnusPeople.Opened.AWAY -> {
                            android.widget.Toast.makeText(this, Lang.tr(words), android.widget.Toast.LENGTH_LONG).show()
                            done()
                        }
                    }
                }
            }
            if (!MagnusPeople.needsPin(this, person)) go("")
            else Popup.text(this, MagnusPeople.name(person, cfg.kids), "", "PIN of the Magnus profile", secret = true) { pin -> if (pin.isNotBlank()) go(pin.trim()) }
        }
    }

    fun pick(kids: Boolean, person: Listener?) {
        with(h) {
            fun done() {
                switching = false
                Profile.clearAsk(this)
                picker.hide()
                critters?.paused = h.recos.expanded
                if (kids != kidsOn) Profile.set(this, kids)
                // the profile brings its own colours
                h.reskin()
            }
            fun enter() = if (person == null) done() else openPerson(person) { done() }
            // a grown-up who is already in needs no PIN to change places; whoever woke the TV does
            val free = !cfg.kids.on || (switching && !kidsOn && !Profile.askPending(this, cfg))
            if (kids) done()
            else if (free) enter()
            else withPin({ picker.say("That's not the PIN") }, person?.let { "${MagnusPeople.name(it, cfg.kids)}'s profile" }) { enter() }
    }
    }
}
