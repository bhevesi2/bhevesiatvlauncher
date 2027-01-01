package hu.otthon.launcher

import android.graphics.Bitmap
import android.os.Looper
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.base.Pictures
import hu.otthon.launcher.ha.HaClient
import hu.otthon.launcher.ha.LiveStates
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as Sdk
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** What the launcher does to ask, read and keep less. */
@RunWith(RobolectricTestRunner::class)
@Sdk(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SavingsTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    private fun until(what: String, met: () -> Boolean) {
        val end = System.nanoTime() + 15_000_000_000L
        while (System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100))
            if (met()) return
            Thread.sleep(20)
        }
        fail("did not happen: $what")
    }

    private fun head(i: InputStream): String? {
        val s = StringBuilder()
        while (!s.endsWith("\r\n\r\n")) { val b = i.read(); if (b < 0) return null; s.append(b.toChar()) }
        return s.toString()
    }

    @Test
    fun oneConnectionForManyQuestions() {
        val connections = AtomicInteger()
        ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { server ->
            thread(isDaemon = true) {
                while (true) {
                    val c = try { server.accept() } catch (e: Exception) { return@thread }
                    connections.incrementAndGet()
                    thread(isDaemon = true) {
                        try {
                            while (true) {
                                val h = head(c.getInputStream()) ?: break
                                val missing = "gone" in h
                                val body = if (missing) "{}" else """{"state":"on"}"""
                                c.getOutputStream().write("HTTP/1.1 ${if (missing) 404 else 200} X\r\nContent-Length: ${body.length}\r\n\r\n$body".toByteArray())
                            }
                        } catch (e: Exception) { }
                    }
                }
            }
            val ha = HaClient("http://127.0.0.1:${server.localPort}", "t")
            repeat(5) { assertEquals("on", ha.state("light.a").optString("state")) }
            assertEquals(1, connections.get())
            // one that failed is not used again, and the next question is answered all the same
            try { ha.state("light.gone"); fail("404 is an error") } catch (e: IllegalStateException) { }
            assertEquals("on", ha.state("light.a").optString("state"))
        }
    }

    /** Home Assistant's WebSocket, as far as one subscription needs it. */
    private class Line(val s: Socket) {
        fun say(j: String) {
            val b = j.toByteArray()
            val o = ByteArrayOutputStream()
            o.write(0x81)
            if (b.size < 126) o.write(b.size) else { o.write(126); o.write(b.size shr 8); o.write(b.size and 255) }
            o.write(b)
            s.getOutputStream().write(o.toByteArray())
        }
        fun hear(): JSONObject {
            val i = java.io.DataInputStream(s.getInputStream())
            i.readByte()
            var n = i.readByte().toInt() and 127
            if (n == 126) n = i.readUnsignedShort()
            val mask = ByteArray(4).also { i.readFully(it) }
            val b = ByteArray(n).also { i.readFully(it) }
            for (k in b.indices) b[k] = (b[k].toInt() xor mask[k % 4].toInt()).toByte()
            return JSONObject(String(b))
        }
    }

    @Test
    fun statesComeByThemselvesAndOldOnesAreNotTrusted() {
        ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { server ->
            val lines = java.util.concurrent.LinkedBlockingQueue<Pair<Line, Int>>()
            thread(isDaemon = true) {
                while (true) try {
                    val l = Line(server.accept())
                    head(l.s.getInputStream())
                    l.s.getOutputStream().write("HTTP/1.1 101 X\r\n\r\n".toByteArray())
                    l.say("""{"type":"auth_required"}""")
                    l.hear()
                    l.say("""{"type":"auth_ok"}""")
                    var m = l.hear()
                    while (m.optString("type") != "subscribe_entities") m = l.hear()
                    lines.add(l to m.getInt("id"))
                } catch (e: Exception) { if (server.isClosed) return@thread }
            }
            val live = LiveStates("http://127.0.0.1:${server.localPort}", "t").start()
            try {
                live.watch(listOf("light.a", "light.b"))
                assertNull(live.of("light.a"))
                var (l, id) = lines.take()
                l.say("""{"id":$id,"type":"event","event":{"a":{"light.a":{"s":"on","a":{"brightness":9},"lc":1}}}}""")
                until("the first state") { live.of("light.a")?.optString("state") == "on" }
                assertEquals(9, live.of("light.a")!!.getJSONObject("attributes").getInt("brightness"))
                assertNull(live.of("light.b"))
                l.say("""{"id":$id,"type":"event","event":{"c":{"light.a":{"+":{"s":"off","lc":2}}}}}""")
                until("the change") { live.of("light.a")?.optString("state") == "off" }
                // the line drops: the caller has to ask again until the new one has told the state
                l.s.close()
                until("the drop") { live.of("light.a") == null }
                val (l2, id2) = lines.take()
                shadowOf(Looper.getMainLooper()).idle()
                assertNull(live.of("light.a"))
                l2.say("""{"id":$id2,"type":"event","event":{"a":{"light.a":{"s":"on","a":{},"lc":3}}}}""")
                until("the state on the new line") { live.of("light.a")?.optString("state") == "on" }
            } finally {
                live.stop()
            }
        }
    }

    private fun png(w: Int, h: Int): ByteArray = ByteArrayOutputStream().also {
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
    }.toByteArray()

    @Test
    fun picturesAreNoLargerThanNeededAndNeverTooSmall() {
        // the worst case before: just under twice the size, four times the memory
        val cover = Pictures.decode(png(1000, 1000), 501)!!
        assertEquals(576, cover.width)
        assertEquals(576, cover.height)
        // not square, and may be cut to a square: its shorter side is not brought below the size
        val wide = Pictures.decode(png(1000, 900), 600)!!
        assertEquals(690, wide.height)
        assertEquals(767, wide.width)
        // near enough, smaller, or asked for whole: left as it is
        assertEquals(320, Pictures.decode(png(320, 320), 300)!!.width)
        assertEquals(100, Pictures.decode(png(100, 100), 300)!!.width)
        assertEquals(1000, Pictures.decode(png(1000, 1000), 0)!!.width)
        assertNull(Pictures.decode(byteArrayOf(1, 2, 3), 300))
    }

    @Test
    fun settingsReadAgainOnlyWhenChanged() {
        ConfigStore.edit(ctx) { it.put("ha_url", "http://a:1").put("ha_token", "one") }
        val first = Config.current(ctx)
        assertSame(first, Config.current(ctx))
        Thread.sleep(20)
        ConfigStore.edit(ctx) { it.put("ha_url", "http://b:1") }
        val second = Config.current(ctx)
        assertNotSame(first, second)
        assertEquals("http://b:1", second.haUrl)
        // the token lives in another file
        ConfigStore.edit(ctx) { it.put("ha_token", "two") }
        assertEquals("two", Config.current(ctx).haToken)
    }

    @Test
    fun bitPerfectSoundMayBeAskedFor() {
        val asked = ctx.packageManager.getPackageInfo(ctx.packageName, android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions!!.toList()
        assertTrue("android.permission.MODIFY_AUDIO_SETTINGS" in asked)
    }

    @Test
    fun musicPageLeftBeforeItsRefresh() {
        hu.otthon.launcher.base.Secrets.put(ctx, "magnus_token", "t")
        hu.otthon.launcher.base.Prefs.of(ctx).edit().putString("magnus_url", "http://127.0.0.1:1").commit()
        val c = org.robolectric.Robolectric.buildActivity(MaActivity::class.java)
        val a = c.create().get()
        MaActivity::class.java.getDeclaredField("target").apply { isAccessible = true }.set(a, "x")
        MaActivity::class.java.getDeclaredField("source").apply { isAccessible = true }.let { f ->
            f.set(a, hu.otthon.launcher.music.MusicSystem.MAGNUS.source(ctx, Config.load(ctx))!!)
        }
        c.destroy()
        MaActivity::class.java.getDeclaredMethod("refreshNow").apply { isAccessible = true }.invoke(a)
    }
}
