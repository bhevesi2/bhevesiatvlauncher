package hu.otthon.launcher.music

import hu.otthon.launcher.core.Scan
import android.content.Context
import android.graphics.Bitmap
import hu.otthon.launcher.base.Net
import hu.otthon.launcher.base.Pictures
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.base.Secrets
import hu.otthon.launcher.core.Magnus
import org.json.JSONObject
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.net.URL

/**
 * The Magnus server this TV is connected to. The connection is made once in Settings › Music with
 * a code from the server's web page; the server then knows this TV by a key of its own, kept with
 * the other secrets. The rest (address, name, id, player) is an ordinary stored value.
 */
object MagnusServer {
    private const val TOKEN = "magnus_token"
    private const val URL_ = "magnus_url"
    private const val ID = "magnus_id"
    private const val NAME = "magnus_name"
    private const val ZONE = "magnus_zone"
    private const val ZONE_NAME = "magnus_zone_name"

    class Found(val url: String, val name: String, val id: String)

    /** Asks the home network. Tests replace it. */
    @Volatile var find: () -> List<Found> = { broadcast() }

    fun paired(ctx: Context): Boolean = Prefs.of(ctx).getString(URL_, "").orEmpty().isNotEmpty() && Secrets.get(ctx, TOKEN).isNotEmpty()
    fun name(ctx: Context): String = Prefs.of(ctx).getString(NAME, "").orEmpty().ifBlank { "Magnus" }
    /** The server's own number, the same at every address. */
    fun id(ctx: Context): String = Prefs.of(ctx).getString(ID, "").orEmpty()
    fun address(ctx: Context): String = Prefs.of(ctx).getString(URL_, "").orEmpty().removePrefix("http://")

    fun client(ctx: Context): MagnusClient? {
        val token = Secrets.get(ctx, TOKEN)
        return if (paired(ctx)) MagnusClient(ctx.applicationContext, token) else null
    }

    internal fun url(ctx: Context) = Prefs.of(ctx).getString(URL_, "").orEmpty()

    /** The player chosen on this TV: "" is the streamer. */
    fun zone(ctx: Context): String = Prefs.of(ctx).getString(ZONE, "").orEmpty()
    fun zoneName(ctx: Context): String = Prefs.of(ctx).getString(ZONE_NAME, "").orEmpty().ifBlank { Magnus.STREAMER }
    fun setZone(ctx: Context, id: String, name: String) = Prefs.of(ctx).edit().putString(ZONE, id).putString(ZONE_NAME, name).apply()

    // ---------- connecting (background thread) ----------

    /** The server at an address typed by hand. */
    fun at(typed: String): Found {
        val tries = Magnus.addresses(typed)
        if (tries.isEmpty()) throw MusicTrouble("Enter an address, for example 192.168.1.20.")
        for (url in tries) {
            val o = try { Magnus.hello(String(get("$url/api/hello", "", 5000) ?: continue)) } catch (e: IOException) { null } ?: continue
            return found(url, o)
        }
        throw MusicTrouble("There is no Magnus server at this address.")
    }

    /** Lets this TV in with the [code] on the server's web page. */
    fun pair(ctx: Context, to: Found, code: String, device: String) {
        val r = try {
            JSONObject(post("${to.url}/api/pair", JSONObject().put("code", code).put("name", device), "", 10_000).second)
        } catch (e: Exception) {
            throw MusicTrouble("The Magnus server does not answer.")
        }
        val token = r.optString("token")
        if (!r.optBoolean("ok") || token.isEmpty()) throw MusicTrouble(r.optString("message").ifBlank { "This did not work." })
        Secrets.put(ctx, TOKEN, token)
        Prefs.of(ctx).edit().putString(URL_, to.url).putString(ID, r.optString("id").ifBlank { to.id })
            .putString(NAME, r.optString("name").ifBlank { to.name }).putString(ZONE, "").putString(ZONE_NAME, "").apply()
        // just connected: it is the one wanted
        MusicSystem.choose(ctx, MusicSystem.MAGNUS)
    }

    /** Forgets the server; with [token] only if that is still the key in use. */
    fun forget(ctx: Context, token: String? = null) {
        if (token == null || Secrets.get(ctx, TOKEN) == token) Secrets.put(ctx, TOKEN, "")
    }

    @Volatile private var lookedAt = 0L

    /** The server may have a new address: the same server (by its id) is looked for, once a minute at most. True: found elsewhere. */
    internal fun moved(ctx: Context): Boolean {
        val now = System.currentTimeMillis()
        synchronized(this) {
            if (now - lookedAt in 0 until 60_000L) return false
            lookedAt = now
        }
        val id = Prefs.of(ctx).getString(ID, "").orEmpty()
        val there = find().firstOrNull { it.id == id && id.isNotEmpty() } ?: return false
        if (there.url == url(ctx)) return false
        Prefs.of(ctx).edit().putString(URL_, there.url).apply()
        return true
    }

    private fun found(url: String, o: JSONObject) = Found(url, o.optString("name").ifBlank { "Magnus" }, o.optString("id"))

    /** Every server that answers on the home network within a second and a half. */
    private fun broadcast(): List<Found> {
        val out = LinkedHashMap<String, Found>()
        try {
            DatagramSocket().use { s ->
                s.broadcast = true
                s.soTimeout = 300
                val ask = Magnus.FIND_WORD.toByteArray()
                val to = NetworkInterface.getNetworkInterfaces().toList()
                    .filter { try { it.isUp && !it.isLoopback } catch (e: Exception) { false } }
                    .flatMap { it.interfaceAddresses }.mapNotNull { it.broadcast } + InetAddress.getByName("255.255.255.255")
                val part = ByteArray(4096)
                repeat(2) {                       // a packet may be lost
                    for (a in to.distinct()) try { s.send(DatagramPacket(ask, ask.size, a, Magnus.FIND_PORT)) } catch (e: IOException) { }
                    val until = System.nanoTime() + 750_000_000L
                    while (System.nanoTime() < until) {
                        val p = DatagramPacket(part, part.size)
                        try { s.receive(p) } catch (e: SocketTimeoutException) { continue }
                        val o = Magnus.hello(String(p.data, 0, p.length)) ?: continue
                        val port = o.optInt("port").takeIf { it in 1..65535 } ?: Magnus.PORTS[0]
                        // a machine with two network cards answers twice: once is enough
                        val f = found("http://${p.address.hostAddress ?: continue}:$port", o)
                        out.putIfAbsent(f.id.ifEmpty { f.url }, f)
                    }
                }
            }
        } catch (e: Exception) {
            // no network: nobody was found
        }
        return out.values.toList()
    }

    // ---------- plain HTTP ----------

    private fun open(url: String, token: String, readMs: Int) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 3000
        readTimeout = readMs
        useCaches = false
        // the key goes to the server only, wherever something else at its address may point
        instanceFollowRedirects = false
        if (token.isNotEmpty()) setRequestProperty("Authorization", "Bearer $token")
    }

    internal fun get(url: String, token: String, readMs: Int): ByteArray? {
        val c = open(url, token, readMs)
        var whole = false
        try {
            return if (c.responseCode == 200) c.inputStream.use { Scan.read(it) }.also { whole = true } else null
        } finally {
            Net.done(c, whole)
        }
    }

    /** Nobody took the call: the command was not given. */
    internal class Unreachable(e: IOException) : IOException(e)

    /** Code and text of the answer. */
    internal fun post(url: String, body: JSONObject, token: String, readMs: Int): Pair<Int, String> {
        val c = open(url, token, readMs)
        var whole = false
        try {
            val data = body.toString().toByteArray()
            c.requestMethod = "POST"
            c.doOutput = true
            c.setFixedLengthStreamingMode(data.size)
            c.setRequestProperty("Content-Type", "application/json")
            try { c.connect() } catch (e: IOException) { throw Unreachable(e) }
            c.outputStream.use { it.write(data) }
            val code = c.responseCode
            val from = if (code < 400) c.inputStream else c.errorStream
            return code to (from?.use { String(Scan.read(it)) } ?: "").also { whole = from != null }
        } finally {
            Net.done(c, whole)
        }
    }
}

/** Asks the connected server. Background threads only. */
class MagnusClient(private val ctx: Context, private val token: String) {
    /** A command to the server; its "no" is a [MusicTrouble] with the server's words, no answer an [IOException]. */
    fun ask(op: String, vararg values: Pair<String, Any?>, readMs: Int = 20_000): JSONObject {
        val body = JSONObject().put("op", op)
        for ((k, v) in values) if (v != null) body.put(k, v)
        val (code, text) = try {
            MagnusServer.post(MagnusServer.url(ctx) + "/api/do", body, token, readMs)
        } catch (e: MagnusServer.Unreachable) {
            // nobody at this address any more: tried once at the new one
            if (!MagnusServer.moved(ctx)) throw e
            MagnusServer.post(MagnusServer.url(ctx) + "/api/do", body, token, readMs)
        }
        if (code == 401) {
            MagnusServer.forget(ctx, token)
            throw MusicTrouble("This TV was removed on the Magnus server. Connect it again in Settings › Music.")
        }
        val o = try { JSONObject(text) } catch (e: Exception) { throw IOException("not an answer: $code") }
        if (!o.optBoolean("ok")) throw MusicTrouble(o.optString("message").ifBlank { "This did not work." })
        return o
    }

    /** A small file of the server's, or null: it has none. */
    fun bytes(path: String, readMs: Int): ByteArray? = MagnusServer.get(MagnusServer.url(ctx) + path, token, readMs)

    /** One of the server's pictures: "/api/art/12?v=stamp", "/api/picture/id". */
    fun picture(path: String, width: Int, readMs: Int): Bitmap? {
        // the server keeps two sizes
        val size = if (width <= 320) 320 else 1000
        val url = MagnusServer.url(ctx) + path + (if ('?' in path) "&" else "?") + "s=$size"
        return MagnusServer.get(url, token, readMs)?.let { Pictures.decode(it, width) }
    }
}
