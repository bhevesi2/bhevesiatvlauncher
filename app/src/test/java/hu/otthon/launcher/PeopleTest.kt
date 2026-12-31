package hu.otthon.launcher

import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as Sdk
import org.robolectric.shadows.ShadowDialog
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.Secrets
import hu.otthon.launcher.kids.KidsStore
import hu.otthon.launcher.kids.MagnusPeople
import hu.otthon.launcher.kids.Profile
import hu.otthon.launcher.music.MagnusServer
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import kotlin.concurrent.thread

/** The TV's profiles and those of a Magnus server (a stand-in with the rules of the real one). */
@RunWith(RobolectricTestRunner::class)
@Sdk(sdk = [28, 34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class PeopleTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private var socket: ServerSocket? = null

    private class Somebody(val id: Int, var name: String, var picture: String = "", var pin: String = "", var colour: Int = 0, var look: String? = null)

    private val people = CopyOnWriteArrayList<Somebody>()
    @Volatile private var mine = 1
    @Volatile private var away = false
    private val asked = CopyOnWriteArrayList<JSONObject>()

    private fun profiles() = JSONObject().put("ok", true).put("mine", mine).put("profiles", JSONArray(people.map {
        JSONObject().put("id", it.id).put("name", it.name).put("colour", it.colour).put("locked", it.pin.isNotEmpty()).put("picture", it.picture).put("look", it.look ?: JSONObject.NULL)
    }))

    private fun no(words: String) = JSONObject().put("ok", false).put("message", words)

    private fun answer(path: String, body: String): JSONObject? {
        if (path == "/api/hello") return JSONObject().put("ok", true).put("magnus", 1).put("name", "Magnus").put("id", "m1")
        if (path == "/api/pair") return JSONObject().put("ok", true).put("token", "key").put("id", "m1").put("name", "Magnus")
        if (path != "/api/do") return null
        val d = JSONObject(body).also { asked.add(it) }
        fun change(p: Somebody) {
            if (d.has("name")) p.name = d.getString("name")
            if (d.has("picture")) p.picture = d.getString("picture")
            if (d.has("data")) p.picture = "l" + "a1".repeat(12)
            if (d.has("colour")) p.colour = d.getInt("colour")
        }
        return when (d.getString("op")) {
            "profiles" -> profiles()
            "profile-use" -> {
                val p = people.firstOrNull { it.id == d.getInt("id") } ?: return no("This profile does not exist any more.")
                if (p.pin != d.optString("pin")) if (p.pin.isNotEmpty()) return no("Wrong PIN.")
                mine = p.id
                JSONObject().put("ok", true)
            }
            // only the listener's own profile, as on the server
            "profile-edit" -> { change(people.first { it.id == mine }); profiles().apply { remove("mine") } }
            "profile-add" -> { val p = Somebody(people.maxOf { it.id } + 1, ""); change(p); people.add(p); profiles().apply { remove("mine") }.put("id", p.id) }
            else -> JSONObject().put("ok", true)
        }
    }

    @Before
    fun start() {
        val s = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).also { socket = it }
        thread(isDaemon = true) {
            while (!s.isClosed) {
                val c = try { s.accept() } catch (e: Exception) { return@thread }
                try {
                    c.use {
                        if (away) return@use
                        val inp = c.getInputStream()
                        val head = StringBuilder()
                        while (!head.endsWith("\r\n\r\n")) { val b = inp.read(); if (b < 0) return@use; head.append(b.toChar()) }
                        val body = ByteArray(Regex("(?i)content-length: (\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0)
                        var at = 0
                        while (at < body.size) { val n = inp.read(body, at, body.size - at); if (n < 0) break; at += n }
                        val o = answer(head.split(" ")[1], String(body))?.toString()?.toByteArray()
                        c.getOutputStream().write("HTTP/1.1 ${if (o == null) 404 else 200} X\r\nContent-Length: ${o?.size ?: 0}\r\nConnection: close\r\n\r\n".toByteArray() + (o ?: ByteArray(0)))
                    }
                } catch (e: Exception) { }
            }
        }
        MagnusServer.find = { emptyList() }
        people.addAll(listOf(Somebody(1, "Dad", "fox"), Somebody(2, "Mum"), Somebody(3, "Bence", "dino", colour = 3)))
        KidsStore.edit(ctx) { it.put("enabled", true).put("name", "bence").put("limit", 45).put("bedtime", "20:00").put("apps", JSONArray(listOf("a.kids"))) }
        Secrets.put(ctx, "kids_pin", "1234")
        val url = "http://127.0.0.1:${s.localPort}"
        aside { MagnusServer.pair(ctx, MagnusServer.at(url), "123456", "TV") }
    }

    @After
    fun stop() {
        socket?.close()
        MagnusPeople.listeners.clear()
    }

    private fun <T> aside(work: () -> T): T {
        val t = FutureTask(work)
        thread { t.run() }
        return try { t.get() } catch (e: ExecutionException) { throw e.cause!! }
    }

    private fun until(what: String, met: () -> Boolean) {
        val end = System.nanoTime() + 15_000_000_000L
        while (System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            if (met()) return
            Thread.sleep(20)
        }
        fail("did not happen: $what")
    }

    private fun sync() = aside { MagnusPeople.sync(ctx) }
    private val kids get() = Config.load(ctx).kids
    private fun grown() = MagnusPeople.grown(ctx, kids).map { it.name }

    /** What the kids may do is the TV's alone. */
    private fun limitsStand() {
        assertTrue(kids.on)
        assertEquals(listOf("a.kids"), kids.apps)
        assertEquals(45, kids.limit)
        assertEquals("20:00", kids.bedtime)
        assertEquals("1234", hu.otthon.launcher.kids.KidsTime.pin(ctx, Config.load(ctx)))
    }

    @Test
    fun theSameChildOnBothSides() {
        sync()
        assertEquals("Bence", kids.name)
        assertEquals("magnus:3:dino", kids.avatar)
        assertEquals(listOf("Dad", "Mum"), grown())
        assertEquals("Dad", MagnusPeople.mainName(ctx, kids))
        limitsStand()
        // changed in Magnus
        people[2].name = "Beni"
        people[2].picture = ""
        sync()
        assertEquals("Beni", kids.name)
        assertEquals("", kids.avatar)
        assertEquals("nothing was changed on the server", 0, asked.count { it.getString("op") !in listOf("profiles") })
        limitsStand()
    }

    @Test
    fun theProfileBringsItsColours() {
        val cfg = { hu.otthon.launcher.base.Config.load(ctx) }
        aside { MagnusPeople.sync(ctx) }
        hu.otthon.launcher.ui.Skin.follow(ctx, cfg())
        val own = hu.otthon.launcher.ui.Skin.now
        // a theme chosen on the phone
        people[0].look = "arctic"
        aside { MagnusPeople.sync(ctx) }
        assertTrue(hu.otthon.launcher.ui.Skin.follow(ctx, cfg()))
        assertEquals(0xFF7CC8F2.toInt(), hu.otthon.launcher.ui.C.ACCENT)
        assertFalse(hu.otthon.launcher.ui.Skin.follow(ctx, cfg()))
        // one this launcher does not know, or the phone's own light and dark: the launcher's own again
        people[0].look = "system"
        aside { MagnusPeople.sync(ctx) }
        assertTrue(hu.otthon.launcher.ui.Skin.follow(ctx, cfg()))
        assertTrue(own === hu.otthon.launcher.ui.Skin.now)
    }

    @Test
    fun changedOnTheTv() {
        sync()
        KidsStore.edit(ctx) { it.put("name", "Benike").put("avatar", "emoji:🦊") }
        MagnusPeople.kidsChanged(ctx)
        until("the server has it") { people[2].name == "Benike" && people[2].picture == "fox" && mine == 1 }
        until("the TV knows") { !MagnusPeople.known(ctx).push && MagnusPeople.known(ctx).mine == 1 }
        assertEquals("Dad", people[0].name)
        // the TV keeps its own drawing, and nothing goes back and forth
        val before = asked.size
        sync()
        assertEquals("emoji:🦊", kids.avatar)
        assertEquals(before + 1, asked.size)
    }

    /** Going over to the kids' profile and back would need the PIN of the locked one: the change waits. */
    @Test
    fun aLockedProfileIsNotLeft() {
        people[0].pin = "4321"
        sync()
        KidsStore.edit(ctx) { it.put("name", "Benike") }
        MagnusPeople.kidsChanged(ctx)
        sync()
        assertEquals("Bence", people[2].name)
        assertEquals(1, mine)
        assertTrue(MagnusPeople.known(ctx).push)
        assertEquals("Benike", kids.name)
        // an open profile takes the place, and it goes
        aside { MagnusPeople.open(ctx, MagnusPeople.known(ctx).of(2)!!, "") { _, _ -> } }
        until("it went") { people[2].name == "Benike" && mine == 2 }
    }

    @Test
    fun withoutTheServer() {
        sync()
        away = true
        try { sync(); fail() } catch (e: IOException) { }
        assertEquals(listOf("Dad", "Mum"), grown())
        limitsStand()
        // Mum sits down: at once here, and the server hears of it later
        var opened: MagnusPeople.Opened? = null
        MagnusPeople.open(ctx, MagnusPeople.known(ctx).of(2)!!, "") { r, _ -> opened = r }
        assertEquals(MagnusPeople.Opened.YES, opened)
        assertEquals("Mum", MagnusPeople.mainName(ctx, kids))
        KidsStore.edit(ctx) { it.put("name", "Benike") }
        MagnusPeople.kidsChanged(ctx)
        assertEquals(1, mine)
        away = false
        sync()
        assertEquals(2, mine)
        assertEquals("Benike", people[2].name)
    }

    /** Whatever happens to the profile in Magnus, the kids profile and its limits stay. */
    @Test
    fun removedInMagnus() {
        sync()
        people.removeAt(2)
        sync()
        assertEquals("Bence", kids.name)
        assertEquals(0, MagnusPeople.known(ctx).kid)
        limitsStand()
        aside { MagnusPeople.addKid(ctx) }
        assertEquals("Bence", people[2].name)
        assertEquals(people[2].id, MagnusPeople.known(ctx).kid)
        // disconnected: the TV has its own two profiles again
        MagnusServer.forget(ctx)
        assertEquals(emptyList<String>(), grown())
        assertNull(MagnusPeople.current(ctx, kids))
        limitsStand()
    }

    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()

    /** No profile of Magnus is a way out of the kids profile without the PIN, a new one of the child's name neither. */
    @Test
    fun thePinStandsInFrontOfEveryone() {
        people.add(Somebody(4, "Bence 2"))
        sync()
        Profile.set(ctx, true)
        Profile.ask(ctx)
        val c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        val a = c.get()
        until("the picker") { a.picker.visibility == View.VISIBLE }
        fun tile(name: String) = all(a.picker).first { it.contentDescription == name }
        assertEquals(listOf("Dad", "Mum", "Bence 2", "Bence"), all(a.picker).mapNotNull { it.contentDescription?.toString() })
        for (n in listOf("Dad", "Mum", "Bence 2")) {
            ShadowDialog.reset()
            a.kidsCtl.pinAsked = false
            tile(n).performClick()
            until("the PIN for $n") { ShadowDialog.getLatestDialog()?.isShowing == true }
            assertTrue(Profile.kids(ctx, Config.load(ctx)))
            ShadowDialog.getLatestDialog().dismiss()
        }
        // Magnus tells of a change: the cursor stays on its profile
        tile("Mum").requestFocus()
        people[1].name = "Mother"
        sync()
        MagnusPeople.tell()
        assertTrue(tile("Mother").isFocused)
        people[1].name = "Mum"
        sync()
        MagnusPeople.tell()
        assertTrue(tile("Mum").isFocused)
        // asked for by the quick settings while the kids are in: nothing changes
        a.kidsCtl.switchPerson()
        assertFalse(a.kidsCtl.leavePicker())
        tile("Mum").performClick()
        until("the PIN") { ShadowDialog.getLatestDialog()?.isShowing == true }
        for (k in listOf(KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_4)) ShadowDialog.getLatestDialog().dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, k))
        until("in") { !Profile.kids(ctx, Config.load(ctx)) && mine == 2 }
        // the grown-up opens the picker and changes places without a PIN; Back would close it
        a.kidsCtl.switchPerson()
        assertEquals(View.VISIBLE, a.picker.visibility)
        ShadowDialog.reset()
        tile("Dad").performClick()
        until("Dad") { mine == 1 }
        assertNull(ShadowDialog.getLatestDialog())
        // the TV went to sleep with the picker open: the PIN is asked for again
        a.kidsCtl.switchPerson()
        Profile.onSleep(ctx, Config.load(ctx))
        assertFalse(a.kidsCtl.leavePicker())
        tile("Mum").performClick()
        until("the PIN again") { ShadowDialog.getLatestDialog()?.isShowing == true }
        assertEquals(1, mine)
        c.pause().stop().destroy()
    }
}
