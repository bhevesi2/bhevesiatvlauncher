package hu.otthon.launcher.kids

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.util.Base64
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.core.Household
import hu.otthon.launcher.core.Listener
import hu.otthon.launcher.core.Schema
import hu.otthon.launcher.music.MagnusClient
import hu.otthon.launcher.music.MagnusServer
import hu.otthon.launcher.music.MusicTrouble
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/**
 * The profiles of the Magnus server on this TV. Its listeners are the grown-ups to choose from; one
 * of them can be the kids profile, whose name and picture are then the same on both sides.
 *
 * What the kids may do (apps, films, time, PIN) never comes from the server and never goes there: a
 * profile that is not the TV's kids profile opens with the grown-ups' PIN, whoever it belongs to.
 *
 * Nothing here is needed: without a server, or while it cannot be reached, the TV goes on with its
 * own profiles and the last ones it heard of. All that is kept is written only when it changes.
 */
object MagnusPeople {
    private const val KEPT = "magnus_people"
    private const val SYNC = "magnus_profiles"
    private const val EVERY = 60_000L
    private const val LARGEST = 3 shl 20

    /** Things that show profiles; called on the main thread when something about them has changed. */
    val listeners = ArrayList<() -> Unit>()

    /** Switched on (as it is at first)? */
    fun wanted(ctx: Context): Boolean = Prefs.of(ctx).getBoolean(SYNC, true)
    fun setWanted(ctx: Context, on: Boolean) = Prefs.of(ctx).edit().putBoolean(SYNC, on).apply()
    fun on(ctx: Context): Boolean = wanted(ctx) && MagnusServer.paired(ctx)

    // ---------- what is known ----------

    fun known(ctx: Context): Household = Household.read(Prefs.of(ctx).getString(KEPT, "").orEmpty(), MagnusServer.id(ctx))

    private val keeping = Any()

    private fun keep(ctx: Context, change: (Household) -> Household): Household = synchronized(keeping) {
        val was = known(ctx)
        val now = change(was)
        if (now != was) Prefs.of(ctx).edit().putString(KEPT, now.json().toString()).apply()
        now
    }

    /** The profiles that are not the kids'; empty: the TV has its own grown-ups' profile only. */
    fun grown(ctx: Context, k: Kids): List<Listener> {
        if (!on(ctx)) return emptyList()
        val h = known(ctx)
        return if (k.on) h.people.filter { it.id != h.kid } else h.people
    }

    /** Whose profile the grown-ups' side is now, or null: the TV's own. */
    fun current(ctx: Context, k: Kids): Listener? = if (!on(ctx)) null else known(ctx).current?.takeIf { c -> grown(ctx, k).any { it.id == c.id } }

    fun name(l: Listener?, k: Kids): String = l?.name?.ifBlank { null } ?: k.mainName
    fun mainName(ctx: Context, k: Kids): String = name(current(ctx, k), k)

    fun avatar(ctx: Context, l: Listener?, k: Kids): Drawable = when {
        // a listener nobody has named yet is the TV's own grown-ups' profile
        l == null || (l.name.isBlank() && l.picture.isEmpty()) -> KidsLook.grownAvatar(ctx, k)
        else -> Avatars.magnus(ctx, l.colour, l.picture) ?: AvatarDrawable(name(l, k).take(1).uppercase(), Listener.colour(l.colour), Listener.colour(l.colour))
    }

    // ---------- keeping in step ----------

    /** One conversation with the server at a time. */
    private val talking = Any()
    @Volatile private var lastAt = 0L

    /** Asks the server in the background, once a minute at most (or now with [force]). */
    fun refresh(ctx: Context, force: Boolean = false) {
        if (!on(ctx)) return
        val now = SystemClock.elapsedRealtime()
        if (!force && lastAt != 0L && now - lastAt < EVERY) return
        lastAt = now
        val app = ctx.applicationContext
        Bg.slow({ watched(app) { sync(app) } }) { changed -> if (changed == true) tell() }
    }

    fun tell() = listeners.toList().forEach { it() }

    /** True when [work] changed something that is shown, also when it broke off half way. */
    private fun watched(ctx: Context, work: () -> Unit): Boolean {
        fun shown() = known(ctx) to Config.load(ctx).kids.let { it.name to it.avatar } to faces(ctx).list().orEmpty().toSet()
        val was = shown()
        try { work() } catch (e: IOException) { } catch (e: MusicTrouble) { }
        return shown() != was
    }

    /** Both sides made the same. Background thread; throws when the server cannot be reached. */
    fun sync(ctx: Context) {
        synchronized(talking) {
            if (!on(ctx)) return
            val server = MagnusServer.client(ctx) ?: return
            val answer = server.ask("profiles", readMs = 8000)
            keep(ctx) { it.heard(answer) }
            settle(ctx, server)
            kids(ctx, server)
            fetchFaces(ctx, server)
        }
    }

    /** The profile chosen on the TV while the server was away. A locked one is only opened with its PIN, by [open]. */
    private fun settle(ctx: Context, server: MagnusClient) {
        val h = known(ctx)
        val to = h.of(h.want) ?: return
        if (to.id != h.mine) {
            if (!to.locked) server.ask("profile-use", "id" to to.id, readMs = 8000)
            else { keep(ctx) { if (it.want == to.id) it.copy(want = 0) else it }; return }
        }
        keep(ctx) { it.copy(mine = to.id, want = if (it.want == to.id) 0 else it.want) }
    }

    private fun kids(ctx: Context, server: MagnusClient) {
        val k = Config.load(ctx).kids
        if (!k.on) return
        var h = known(ctx)
        // the same name on both sides: the same child
        if (h.kid == 0) Listener.named(h.people, k.name)?.let { twin -> h = keep(ctx) { it.copy(kid = twin.id, seen = null, push = false) } }
        val there = h.kidProfile ?: return
        val seen = h.seen
        if (seen == null) {
            // met just now: what the server knows counts; a picture only the TV has goes there
            val send = there.picture.isEmpty() && k.avatar.isNotEmpty()
            take(ctx, k, there, picture = !send)
            keep(ctx) { it.copy(seen = there, push = send) }
            if (send) send(ctx, server, there)
        } else if (h.push) send(ctx, server, there)
        else if (!there.looksLike(seen)) {
            take(ctx, k, there, picture = !there.samePicture(seen))
            keep(ctx) { it.copy(seen = there) }
        }
    }

    /** The kids' name and picture from the server: nothing else of the profile is touched. */
    private fun take(ctx: Context, k: Kids, from: Listener, picture: Boolean) {
        val name = from.name.ifBlank { k.name }
        val avatar = if (picture) from.avatar else k.avatar
        if (name == k.name && avatar == k.avatar) return
        KidsStore.edit(ctx) { Schema.Kids.name.put(it, name); Schema.Kids.avatar.put(it, avatar) }
        if (!avatar.startsWith("photo:")) Avatars.forget(ctx, kids = true)
    }

    /**
     * The kids' name and picture to the server. A device can only change the profile it listens
     * with, so the TV goes over for a moment and comes back; a locked profile on either side would
     * want a PIN for that, so the change then waits.
     */
    private fun send(ctx: Context, server: MagnusClient, there: Listener) {
        val h = known(ctx)
        val away = h.mine != there.id
        if (away) {
            if (there.locked || h.current?.locked != false) return
            // kept first: whatever happens in between, the next conversation brings the TV back
            keep(ctx) { it.copy(want = if (it.want != 0) it.want else it.mine) }
            server.ask("profile-use", "id" to there.id, readMs = 8000)
            keep(ctx) { it.copy(mine = there.id) }
        }
        try {
            val k = Config.load(ctx).kids
            val answer = server.ask("profile-edit", "name" to k.name, *picture(ctx, k.avatar, kids = true), readMs = 30_000)
            val later = Config.load(ctx).kids
            keep(ctx) { n ->
                val now = n.heard(answer.put("mine", there.id))
                now.copy(seen = now.kidProfile ?: n.seen, push = later.name != k.name || later.avatar != k.avatar)
            }
        } finally {
            if (away) settle(ctx, server)
        }
    }

    /** A picture of the TV's in the words of the server. */
    private fun picture(ctx: Context, avatar: String, kids: Boolean): Array<Pair<String, Any?>> {
        if (avatar.isEmpty()) return arrayOf("picture" to "")
        Listener.ofAvatar(avatar)?.let { (colour, key) -> return if (Listener.isOwn(key)) emptyArray() else arrayOf("picture" to key, "colour" to colour) }
        Listener.drawingOf(avatar.removePrefix("emoji:"))?.let { return arrayOf("picture" to it) }
        val b = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888)
        Avatars.drawable(ctx, avatar, "", kids).apply { setBounds(0, 0, 320, 320); draw(Canvas(b)) }
        val out = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.PNG, 100, out)
        return arrayOf("data" to Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
    }

    // ---------- choices made on the TV ----------

    enum class Opened { YES, WRONG_PIN, AWAY }

    /**
     * [who] sits down in front of the TV. Without a lock this never waits: the server hears of it
     * when it can. A locked profile needs the server, which knows its [pin].
     */
    fun open(ctx: Context, who: Listener, pin: String, then: (Opened, String) -> Unit) {
        val app = ctx.applicationContext
        if (!needsPin(app, who)) {
            if (known(app).current?.id != who.id) {
                keep(app) { it.copy(want = if (it.mine == who.id) 0 else who.id) }
                refresh(app, force = true)
            }
            return then(Opened.YES, "")
        }
        Bg.slow({
            try {
                synchronized(talking) {
                    val server = MagnusServer.client(app) ?: throw IOException("not connected")
                    server.ask("profile-use", "id" to who.id, "pin" to pin, readMs = 8000)
                    keep(app) { it.copy(mine = who.id, want = 0) }
                }
                Opened.YES to ""
            } catch (e: MusicTrouble) { Opened.WRONG_PIN to e.message.orEmpty() } catch (e: IOException) { Opened.AWAY to "The Magnus server does not answer." }
        }) { r -> if (r != null) then(r.first, r.second) else then(Opened.AWAY, "The Magnus server does not answer.") }
    }

    /** A locked profile this TV is not in yet. */
    fun needsPin(ctx: Context, who: Listener): Boolean = who.locked && known(ctx).let { it.mine != who.id || (it.want != 0 && it.want != who.id) }

    /** The kids' name or picture was changed on the TV. */
    fun kidsChanged(ctx: Context) {
        if (known(ctx).kid <= 0) return refresh(ctx, force = true)
        keep(ctx) { it.copy(push = true) }
        refresh(ctx, force = true)
    }

    /** Which profile of the server is the kids'; null: none. */
    fun setKid(ctx: Context, who: Listener?) {
        keep(ctx) { it.copy(kid = who?.id ?: Household.NOBODY, seen = null, push = false, want = if (it.want == who?.id) 0 else it.want) }
        refresh(ctx, force = true)
    }

    /** The TV's kids profile as a new one on the server. Background thread. */
    fun addKid(ctx: Context) = synchronized(talking) {
        val server = MagnusServer.client(ctx) ?: throw IOException("not connected")
        val k = Config.load(ctx).kids
        val answer = server.ask("profile-add", "name" to k.name, *picture(ctx, k.avatar, kids = true), readMs = 30_000)
        val id = answer.optInt("id")
        keep(ctx) { h -> h.heard(answer.put("mine", h.mine)).let { it.copy(kid = id, seen = it.of(id), push = false) } }
        try { fetchFaces(ctx, server) } catch (e: IOException) { }
    }

    /** The name ([name]) or picture ([avatar]) of the listener in front of the TV, changed on the server. Background thread. */
    fun change(ctx: Context, name: String?, avatar: String?) = synchronized(talking) {
        val server = MagnusServer.client(ctx) ?: throw IOException("not connected")
        settle(ctx, server)
        val words = if (avatar != null) picture(ctx, avatar, kids = false) else emptyArray()
        val answer = server.ask("profile-edit", "name" to name, *words, readMs = 30_000)
        keep(ctx) { it.heard(answer.put("mine", it.mine)) }
        try { fetchFaces(ctx, server) } catch (e: IOException) { }
    }

    // ---------- the pictures ----------

    private fun faces(ctx: Context) = File(ctx.filesDir, "faces")
    private val drawn = HashMap<String, Bitmap>()

    /** The picture [key], if it has come; read once. */
    @Synchronized
    fun face(ctx: Context, key: String): Bitmap? {
        if (!Listener.isPicture(key)) return null
        drawn[key]?.let { return it }
        val f = File(faces(ctx), key)
        if (!f.exists()) return null
        return BitmapFactory.decodeFile(f.path)?.also { drawn[key] = it }
    }

    /** Each picture is fetched once; those nobody has any more go. */
    private fun fetchFaces(ctx: Context, server: MagnusClient) {
        val need = (known(ctx).people.map { it.picture } + (Listener.ofAvatar(Config.load(ctx).kids.avatar)?.second ?: "")).filter { it.isNotEmpty() }.toSet()
        val dir = faces(ctx)
        for (f in dir.listFiles().orEmpty()) if (f.name !in need) f.delete()
        for (key in need) {
            val f = File(dir, key)
            if (f.exists()) continue
            // the drawings lie beside the server's page for televisions
            val data = server.bytes(if (Listener.isOwn(key)) "/api/picture/$key?s=320" else "/tv/faces/$key.webp", 10_000) ?: continue
            if (data.size > LARGEST || BitmapFactory.decodeByteArray(data, 0, data.size) == null) continue
            dir.mkdirs()
            val new = File(dir, "$key.new")
            new.writeBytes(data)
            new.renameTo(f)
        }
    }
}
