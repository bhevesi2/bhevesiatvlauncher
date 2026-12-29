package hu.otthon.launcher.music

import android.content.Context
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.Prefs

/**
 * Between the films and Magnus: the music in a chosen place stops when a film starts here, and
 * one button in the library starts it again afterwards; and a film's music is looked for in a
 * Magnus app of the owner's choice, not on the TV: the request goes to the server, which passes it on.
 */
object FilmMusic {
    private const val ZONE = "film_pause_zone"
    private const val ZONE_NAME = "film_pause_name"
    private const val HELD = "film_paused_at"
    private const val DEVICE = "magnus_device"

    /** Whether a place's music stops for films on this TV; off until a place is chosen (another room's music is not this TV's affair). */
    fun on(ctx: Context) = Prefs.of(ctx).contains(ZONE)
    fun zone(ctx: Context): String = Prefs.of(ctx).getString(ZONE, "").orEmpty()
    fun zoneName(ctx: Context): String = Prefs.of(ctx).getString(ZONE_NAME, "").orEmpty()
    fun setZone(ctx: Context, zone: MusicPlayer?) {
        val e = Prefs.of(ctx).edit()
        if (zone == null) e.remove(ZONE).remove(ZONE_NAME) else e.putString(ZONE, zone.id).putString(ZONE_NAME, zone.name)
        e.remove(HELD).apply()
    }

    /** A film starts: the music that plays in the chosen place waits. Returns at once. */
    fun filmStarts(ctx: Context) {
        val app = ctx.applicationContext
        if (!on(app)) return
        val zone = zone(app)
        Bg.run({
            val server = MagnusServer.client(app) ?: return@run
            val playing = server.ask("state", "zone" to zone, readMs = 5_000).optString("state") == "playing"
            if (playing) {
                server.ask("pause", "zone" to zone, readMs = 5_000)
                Prefs.of(app).edit().putLong(HELD, System.currentTimeMillis()).apply()
            }
        }) { }
    }

    /** Music waits since a film started here (today: older than that, nobody misses it). */
    fun waiting(ctx: Context): Boolean = on(ctx) && System.currentTimeMillis() - Prefs.of(ctx).getLong(HELD, 0L) in 0..12 * 3600_000L

    fun forget(ctx: Context) = Prefs.of(ctx).edit().remove(HELD).apply()

    /** Goes on where it stopped. Background thread. */
    fun goOn(ctx: Context) {
        val server = MagnusServer.client(ctx) ?: return
        server.ask("resume", "zone" to zone(ctx))
        forget(ctx)
    }

    /** Is it still only paused? Started, or stopped, meanwhile from elsewhere: nothing waits any more. Background thread. */
    fun check(ctx: Context): Boolean {
        if (!waiting(ctx)) return false
        val state = try { MagnusServer.client(ctx)?.ask("state", "zone" to zone(ctx), readMs = 5_000)?.optString("state") } catch (e: Exception) { return false }
        if (state == "paused") return true
        forget(ctx)
        return false
    }

    // ---------- the film's music in a Magnus app ----------

    /** A Magnus app that can be sent something to show. */
    class Device(val id: String, val name: String, val online: Boolean)

    /** The app chosen last. */
    fun device(ctx: Context): String = Prefs.of(ctx).getString(DEVICE, "").orEmpty()
    fun setDevice(ctx: Context, id: String) = Prefs.of(ctx).edit().putString(DEVICE, id).apply()

    /** Background thread. A server from before this says "unknown command": then the words say what to do. */
    fun devices(ctx: Context): List<Device> {
        val server = MagnusServer.client(ctx) ?: throw MusicTrouble("Magnus is not connected.")
        val a = try { server.ask("devices", readMs = 8_000).optJSONArray("devices") } catch (e: MusicTrouble) {
            throw if (e.message.orEmpty().contains("unknown command", true)) MusicTrouble("The Magnus server needs an update for this.") else e
        } ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { !it.optBoolean("here") }
            .map { Device(it.optString("id"), it.optString("name"), it.optBoolean("online")) }.sortedByDescending { it.online }
    }

    /** Opens the search with [text] in that app. False: it is not open now, and shows it when it is opened next. Background thread. */
    fun show(ctx: Context, device: String, text: String): Boolean {
        val server = MagnusServer.client(ctx) ?: throw MusicTrouble("Magnus is not connected.")
        return server.ask("show", "device" to device, "page" to "search", "text" to text.take(400), readMs = 10_000).optBoolean("shown")
    }

    /** What is looked for: the film's own title finds its album best ("Interstellar soundtrack" would leave out most). */
    fun words(title: String, original: String): String = original.ifBlank { title }
}
