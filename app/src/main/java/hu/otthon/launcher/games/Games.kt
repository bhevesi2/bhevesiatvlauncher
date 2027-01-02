package hu.otthon.launcher.games

import hu.otthon.launcher.core.Scan
import android.content.Context
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.EnumSet
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.core.GameCovers
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.media.MediaLib
import hu.otthon.launcher.media.Nas
import hu.otthon.launcher.media.NasStore
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.ui.label

/**
 * DOS games from the NAS: a "Games" folder at the top of a share the film library already reads
 * (\\NAS\share\Games). One game per folder, or per .zip / .jsdos file; a picture beside it or
 * in it (cover.jpg) is its cover. A game is copied to the TV once (as one zip) and runs in
 * [DosActivity] (or RetroArch, or Prehistorik 2 in its own engine, [Pre2Native]); what the game
 * writes (saves, settings) is kept on the TV, apart from the game.
 */
object Games {
    data class Game(val id: String, val title: String, val source: String, val path: String, val kind: String,
                    val size: Long, val modified: Long, val cover: String?) {
        fun toJson(): JSONObject = JSONObject().put("id", id).put("title", title).put("source", source).put("path", path)
            .put("kind", kind).put("size", size).put("modified", modified).put("cover", cover ?: "")

        companion object {
            fun from(o: JSONObject): Game? {
                val id = o.optString("id").ifBlank { return null }
                return Game(id, o.optString("title"), o.optString("source"), o.optString("path"), o.optString("kind", "dir"),
                    o.optLong("size"), o.optLong("modified"), o.optString("cover").ifBlank { null })
            }
        }
    }

    private val FOLDERS = setOf("games", "jatekok", "játékok", "dos")
    private val IMAGES = setOf("jpg", "jpeg", "png", "webp")

    fun dir(ctx: Context) = File(ctx.filesDir, "games").apply { mkdirs() }
    fun gameDir(ctx: Context, g: Game) = File(dir(ctx), g.id).apply { mkdirs() }

    fun list(ctx: Context): List<Game> = try {
        val a = JSONArray(File(dir(ctx), "list.json").readText())
        (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(Game::from) }
    } catch (e: Exception) { emptyList() }

    /** Whether the last look found any game (the home screen's button shows then). */
    fun found(ctx: Context) = Prefs.of(ctx).getBoolean("games_found", false)

    /** Once a day, quietly, from the home screen: so the button comes when the folder does. */
    fun refreshDaily(ctx: Context) {
        val p = Prefs.of(ctx)
        val now = System.currentTimeMillis()
        // daily once games were found; until then every half hour, so a new folder shows up soon
        val every = if (found(ctx)) 24 * 3600_000L else 30 * 60_000L
        if (now - p.getLong("games_scanned", 0L) < every) return
        if (place(ctx) == null && MediaLib.sources(ctx).none { it.kind == "smb" }) return
        p.edit().putLong("games_scanned", now).apply()
        val app = ctx.applicationContext
        Bg.slow({ scan(app) }) { }
    }

    /** "GRAND.THEFT.AUTO", "Prehistorik_2 (1993).zip" → "GRAND THEFT AUTO", "Prehistorik 2". */
    internal fun cleanTitle(name: String, isDir: Boolean): String {
        var t = if (!isDir && name.contains('.')) name.substringBeforeLast('.') else name
        t = t.replace('_', ' ')
        if (!t.contains(' ')) t = t.replace('.', ' ')
        t = t.replace(Regex("\\s*[(\\[][^)\\]]*[)\\]]"), "").replace(Regex("\\s+"), " ").trim()
        return t.ifBlank { name }
    }

    private fun idOf(source: String, path: String): String {
        val base = path.substringAfterLast('\\').lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(24)
        return base + "-" + Integer.toHexString((source + "|" + path.lowercase()).hashCode())
    }

    // ---------- where the games are ----------

    private const val SOURCE = "games_source"
    const val SOURCE_ID = "games"

    /** The games folder set by hand in Settings (its own network path and sign-in), or null: found by itself. */
    fun place(ctx: Context): MediaLib.Source? = try {
        Prefs.of(ctx).getString(SOURCE, null)?.let { MediaLib.Source.from(JSONObject(it)) }
    } catch (e: Exception) { null }

    fun setPlace(ctx: Context, src: MediaLib.Source?, password: String?) {
        val p = Prefs.of(ctx).edit()
        if (src == null) {
            p.remove(SOURCE)
            MediaLib.setPassword(ctx, SOURCE_ID, "")
        } else {
            p.putString(SOURCE, src.copy(id = SOURCE_ID).toJson().toString())
            if (password != null) MediaLib.setPassword(ctx, SOURCE_ID, password)
        }
        p.putLong("games_scanned", 0L).apply()
    }

    /** Where a game's files are read from: the folder set by hand, or the library's share it was found on. */
    private fun sourceOf(ctx: Context, g: Game): MediaLib.Source? {
        if (g.source == SOURCE_ID) return place(ctx)
        val (id, share) = g.source.split('|').let { Pair(it[0], it.getOrNull(1)) }
        val src = MediaLib.sources(ctx).firstOrNull { it.id == id } ?: return null
        return if (share != null) src.copy(share = share, path = "") else src
    }

    /** In words, for Settings: where the games are looked for. */
    fun placeLabel(ctx: Context): String = place(ctx)?.label ?: Lang.tr("Found by itself: a Games share or folder on the library's Network Storage")

    /**
     * Looks for the games: in the folder set in Settings, or else in a share named Games on the
     * library's NAS, or a Games folder at the top of a share the library reads. Background thread.
     */
    fun scan(ctx: Context): List<Game> {
        val out = ArrayList<Game>()
        var reached = false
        val set = place(ctx)
        if (set != null) {
            try {
                MediaLib.openShare(ctx, set).use { s ->
                    reached = true
                    games(s, set.path.replace('/', '\\'), SOURCE_ID, out)
                }
            } catch (e: Exception) {
                android.util.Log.w("OtthonGames", "can't look in ${set.label}: $e")
            }
        } else {
            val seenShares = HashSet<String>()
            val seenHosts = HashSet<String>()
            for (src in MediaLib.sources(ctx)) {
                if (src.kind != "smb") continue
                // a share of its own: \\NAS\Games
                if (seenHosts.add(src.host.lowercase() + "|" + src.user)) {
                    for (name in listOf("Games", "Jatekok", "Játékok")) {
                        if (name.equals(src.share, true)) continue
                        try {
                            MediaLib.openShare(ctx, src.copy(share = name, path = "")).use { s ->
                                reached = true
                                games(s, "", src.id + "|" + name, out)
                            }
                            break
                        } catch (e: Exception) { }
                    }
                }
                // a folder at the top of a library share: \\NAS\share\Games
                if (!seenShares.add(src.host.lowercase() + "/" + src.share.lowercase())) continue
                try {
                    MediaLib.openShare(ctx, src).use { s ->
                        reached = true
                        if (FOLDERS.any { it.equals(src.share, true) }) {
                            games(s, "", src.id + "|" + src.share, out)
                            return@use
                        }
                        val root = s.share.list("").firstOrNull { f ->
                            (f.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L && f.fileName.lowercase() in FOLDERS
                        } ?: return@use
                        games(s, root.fileName, src.id, out)
                    }
                } catch (e: Exception) {
                    android.util.Log.w("OtthonGames", "can't look in ${src.label}: $e")
                }
            }
        }
        if (!reached) return list(ctx)
        out.sortBy { it.title.lowercase() }
        hu.otthon.launcher.base.Keep.text(File(dir(ctx), "list.json"), JSONArray(out.map { it.toJson() }).toString())
        Prefs.of(ctx).edit().putBoolean("games_found", out.isNotEmpty()).putLong("games_scanned", System.currentTimeMillis()).apply()
        return out
    }

    /** The games in [folder] of an open share ("" for its top): folders, .zip and .jsdos files. */
    private fun games(s: MediaLib.SmbShare, folder: String, source: String, out: MutableList<Game>) {
        fun join(a: String, b: String) = if (a.isEmpty()) b else "$a\\$b"
        val entries = s.share.list(folder)
        val pictures = entries.filter { it.fileName.substringAfterLast('.', "").lowercase() in IMAGES }
            .associateBy { it.fileName.substringBeforeLast('.').lowercase() }
        for (f in entries) {
            val name = f.fileName
            if (name == "." || name == ".." || name.startsWith(".") || name.startsWith("@") || name.startsWith("#") || name.startsWith("$")) continue
            val isDir = (f.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L
            val ext = name.substringAfterLast('.', "").lowercase()
            val path = join(folder, name)
            val base = (if (isDir) name else name.substringBeforeLast('.')).lowercase()
            if (isDir) {
                var cover = pictures[base]?.let { join(folder, it.fileName) }
                var newest = f.lastWriteTime.toEpochMillis()
                try {
                    val inside = s.share.list(path)
                    for (x in inside) newest = maxOf(newest, x.lastWriteTime.toEpochMillis())
                    if (cover == null) {
                        val pics = inside.filter { it.fileName.substringAfterLast('.', "").lowercase() in IMAGES }
                        val pick = pics.firstOrNull { it.fileName.lowercase().startsWith("cover") } ?: pics.firstOrNull()
                        cover = pick?.let { "$path\\${it.fileName}" }
                    }
                } catch (e: Exception) { }
                out.add(Game(idOf(source, path), cleanTitle(name, true), source, path, "dir", 0L, newest, cover))
            } else if (ext == "zip" || ext == "jsdos") {
                out.add(Game(idOf(source, path), cleanTitle(name, false), source, path, "zip", f.endOfFile,
                    f.lastWriteTime.toEpochMillis(), pictures[base]?.let { join(folder, it.fileName) }))
            }
        }
    }

    /** The game on the TV, as one zip: copied from the NAS the first time and when it changed there. Background thread. */
    private val preparing = HashMap<String, Any>()

    /** One copy of a game at a time (the list and the player may ask together). */
    private fun lockOf(id: String): Any = synchronized(preparing) { preparing.getOrPut(id) { Any() } }

    /** The built-in DOS's copy of the game, on the TV (copied from the NAS first when it is not there, or changed). */
    fun prepare(ctx: Context, g: Game, progress: (String) -> Unit): File =
        prepareInto(ctx, g, localZip(ctx, g), File(gameDir(ctx, g), "stamp"), progress)

    /** The built-in DOS's copy, where it is (whether or not it is there now). */
    fun localZip(ctx: Context, g: Game) = File(gameDir(ctx, g), "game.zip")

    /** What the NAS has of the game now: a copy with another stamp is old. */
    private fun want(g: Game) = "${g.kind}|${g.size}|${g.modified}"

    /** Whether [zip], stamped in [stamp], is the game as the NAS has it now. */
    fun current(g: Game, zip: File, stamp: File): Boolean =
        zip.exists() && zip.length() > 0 && (try { stamp.readText() } catch (e: Exception) { "" }) == want(g)

    /**
     * The game as one zip at [zip] (stamped in [stamp]), copied once: from the TV's other copy when
     * that one is current (no NAS needed), else straight from the NAS. One copy of a game at a time.
     */
    fun prepareInto(ctx: Context, g: Game, zip: File, stamp: File, progress: (String) -> Unit): File = synchronized(lockOf(g.id)) {
        prepareNow(ctx, g, zip, stamp, progress)
    }

    private fun prepareNow(ctx: Context, g: Game, zip: File, stamp: File, progress: (String) -> Unit): File {
        val want = want(g)
        if (current(g, zip, stamp)) return zip
        val tmp = File(zip.parentFile, zip.name + ".part")
        // the built-in DOS's copy, when current, is closer than the NAS
        val local = localZip(ctx, g)
        if (local != zip && current(g, local, File(gameDir(ctx, g), "stamp"))) {
            local.inputStream().use { inp -> tmp.outputStream().use { out -> copy(inp, out, local.length(), progress) } }
            zip.delete()
            if (!tmp.renameTo(zip)) throw IllegalStateException("The game could not be copied")
            stamp.writeText(want)
            return zip
        }
        val src = sourceOf(ctx, g) ?: throw IllegalStateException("The Network Storage of this game is not set up")
        MediaLib.openShare(ctx, src).use { s ->
            if (g.kind == "zip") {
                s.share.openFile(g.path, EnumSet.of(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null).use { f ->
                    f.inputStream.use { inp -> tmp.outputStream().use { out -> copy(inp, out, g.size, progress) } }
                }
            } else {
                var total = 0L
                ZipOutputStream(tmp.outputStream().buffered()).use { z ->
                    fun walk(dir: String, rel: String, depth: Int) {
                        if (depth > 8) return
                        for (f in s.share.list(dir)) {
                            val name = f.fileName
                            if (name == "." || name == "..") continue
                            val full = "$dir\\$name"
                            val inZip = if (rel.isEmpty()) name else "$rel/$name"
                            if ((f.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L) {
                                z.putNextEntry(ZipEntry("$inZip/"))
                                z.closeEntry()
                                walk(full, inZip, depth + 1)
                            } else {
                                total += f.endOfFile
                                if (total > 700L * 1024 * 1024) throw IllegalStateException("The game is too big for the TV")
                                z.putNextEntry(ZipEntry(inZip).apply { time = f.lastWriteTime.toEpochMillis() })
                                s.share.openFile(full, EnumSet.of(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null).use { rf ->
                                    rf.inputStream.use { inp -> copy(inp, z, -1, null) }
                                }
                                z.closeEntry()
                                progress(Lang.tr("Copying from the Network Storage…") + "  " + (total / 1024 / 1024) + " MB")
                            }
                        }
                    }
                    walk(g.path, "", 0)
                }
            }
        }
        zip.delete()
        if (!tmp.renameTo(zip)) {
            tmp.copyTo(zip, overwrite = true)
            tmp.delete()
        }
        stamp.writeText(want)
        return zip
    }

    /**
     * Takes the game's copies off the TV (the built-in DOS's and RetroArch's), keeping its saves,
     * cover and buttons: the next start copies it again. The space freed, in bytes.
     */
    fun removeCopies(ctx: Context, g: Game): Long = synchronized(lockOf(g.id)) {
        var freed = 0L
        for (f in listOf(localZip(ctx, g), File(gameDir(ctx, g), "game.zip.part")) + RetroArch.copies(ctx, g)) {
            if (f.exists()) {
                val n = f.length()
                if (f.delete()) freed += n
            }
        }
        // the data files taken out of the zip for the game's own engine
        for (own in Pre2Native.dataDirs(ctx, g)) {
            if (own.exists()) {
                val n = own.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                if (own.deleteRecursively()) freed += n
            }
        }
        File(gameDir(ctx, g), "stamp").delete()
        RetroArch.forgetCopy(ctx, g)
        freed
    }

    /** How much the game's copies take on the TV, in bytes. */
    fun copiesSize(ctx: Context, g: Game): Long =
        (listOf(localZip(ctx, g)) + RetroArch.copies(ctx, g)).filter { it.exists() }.sumOf { it.length() } +
            Pre2Native.dataDirs(ctx, g).sumOf { d -> if (d.exists()) d.walkTopDown().filter { it.isFile }.sumOf { it.length() } else 0L }

    private fun copy(inp: java.io.InputStream, out: java.io.OutputStream, size: Long, progress: ((String) -> Unit)?) {
        val buf = ByteArray(64 * 1024)
        var done = 0L
        var shown = 0L
        while (true) {
            val n = inp.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            done += n
            if (progress != null && done - shown > 1024 * 1024) {
                shown = done
                progress(Lang.tr("Copying from the Network Storage…") + "  " + (done / 1024 / 1024) + (if (size > 0) " / ${size / 1024 / 1024}" else "") + " MB")
            }
        }
    }

    /** What the zip holds that DOS can start: .exe, .com and .bat files, setup tools left out. */
    fun programs(zip: File): List<String> {
        val skip = Regex("^(setup|install|instal|config|setsound|sound|sndsetup|setblast|uninst|unins\\d*|readme|catalog|dos4gw|pkunzip|lha|cwsdpmi|order|keyhelp)\\b", RegexOption.IGNORE_CASE)
        ZipFile(zip).use { z ->
            val all = z.entries().asSequence().filter { !it.isDirectory }.map { it.name.replace('\\', '/') }.toList()
            return all.filter { n ->
                val ext = n.substringAfterLast('.', "").lowercase()
                ext in setOf("exe", "com", "bat") && n.count { it == '/' } <= 2 && !skip.containsMatchIn(n.substringAfterLast('/'))
            }.sortedWith(compareBy({ it.count { c -> c == '/' } }, { it.lowercase() }))
        }
    }

    /** Whether the game brings its own DOSBox settings (a js-dos bundle). */
    fun ownConf(zip: File): Boolean = try {
        ZipFile(zip).use { z -> z.getEntry(".jsdos/dosbox.conf") != null }
    } catch (e: Exception) { false }

    /** The program to start: chosen once by hand, or the one that matches the game's name. */
    fun chosenProgram(ctx: Context, g: Game): String? = Prefs.of(ctx).getString("game_run_" + g.id, null)

    fun setProgram(ctx: Context, g: Game, path: String) {
        Prefs.of(ctx).edit().putString("game_run_" + g.id, path).apply()
    }

    fun guess(g: Game, programs: List<String>): String? {
        if (programs.size == 1) return programs[0]
        val key = g.title.lowercase().replace(Regex("[^a-z0-9]"), "")
        fun score(p: String): Int {
            val n = p.substringAfterLast('/').substringBeforeLast('.').lowercase()
            return when {
                key.isNotEmpty() && n == key -> 100
                key.isNotEmpty() && n.length >= 3 && key.startsWith(n) -> 80
                key.isNotEmpty() && n.length >= 3 && (n.startsWith(key.take(4))) -> 60
                n in setOf("start", "go", "run", "play", "game") -> 50
                else -> 0
            } - p.count { it == '/' } * 5 + (if (p.endsWith(".bat", true)) 2 else 0)
        }
        val best = programs.maxByOrNull { score(it) } ?: return null
        return if (score(best) >= 50) best else null
    }

    /** DOSBox's settings for a game: a fast machine with Sound Blaster, the game started, and the end marked. */
    fun frameskip(ctx: Context, g: Game) = Prefs.of(ctx).getInt("game_frameskip_" + g.id, 0)
    fun setFrameskip(ctx: Context, g: Game, n: Int) = Prefs.of(ctx).edit().putInt("game_frameskip_" + g.id, n).apply()

    fun dosboxConf(run: String, frameskip: Int = 0): String {
        val dir = run.substringBeforeLast('/', "").replace('/', '\\')
        val prog = run.substringAfterLast('/')
        return buildString {
            append("[sdl]\nautolock=false\n\n")
            append("[dosbox]\nmachine=svga_s3\nmemsize=16\n\n")
            append("[render]\nframeskip=$frameskip\n\n")
            append("[cpu]\ncore=auto\ncputype=auto\ncycles=auto\n\n")
            append("[mixer]\nrate=44100\nblocksize=1024\nprebuffer=40\n\n")
            append("[sblaster]\nsbtype=sb16\nsbbase=220\nirq=7\ndma=1\nhdma=5\noplmode=auto\n\n")
            append("[autoexec]\n@echo off\nmount c .\nc:\n")
            if (dir.isNotEmpty()) append("cd \\$dir\n")
            append(if (prog.endsWith(".bat", true)) "call $prog\n" else "$prog\n")
            append("rem OTTHON-GAME-ENDED\nexit\n")
        }
    }

    fun changes(ctx: Context, g: Game) = File(gameDir(ctx, g), "changes.zip")

    /** Forgets what the game wrote (its saves): it starts as new. */
    fun forgetSaves(ctx: Context, g: Game) {
        changes(ctx, g).delete()
    }

    // ---------- buttons ----------

    /** The controller's buttons a game can use, in the order the settings list them. */
    val BUTTONS = listOf("A", "B", "X", "Y", "LB", "RB", "LT", "RT", "START", "SELECT")

    /** DOS keys (DOSBox codes) a button can press, with their names. */
    val KEYS: List<Pair<Int, String>> = listOf(
        32 to "Space", 257 to "Enter", 256 to "Esc", 341 to "Ctrl", 342 to "Alt", 340 to "Shift", 258 to "Tab",
        265 to "↑", 264 to "↓", 263 to "←", 262 to "→", 259 to "Backspace",
        89 to "Y", 78 to "N", 80 to "P", 83 to "S", 76 to "L", 81 to "Q", 90 to "Z", 88 to "X", 67 to "C", 86 to "V", 65 to "A", 68 to "D", 87 to "W",
        49 to "1", 50 to "2", 51 to "3", 52 to "4", 53 to "5",
        290 to "F1", 291 to "F2", 292 to "F3", 293 to "F4", 294 to "F5", 295 to "F6", 296 to "F7", 297 to "F8", 298 to "F9", 299 to "F10",
        0 to "—"
    )

    private val DEFAULT = mapOf("A" to 32, "B" to 341, "X" to 342, "Y" to 257, "LB" to 89, "RB" to 78,
        "LT" to 290, "RT" to 291, "START" to 257, "SELECT" to 256)

    fun keyName(code: Int) = KEYS.firstOrNull { it.first == code }?.second ?: code.toString()

    fun mapping(ctx: Context, g: Game): Map<String, Int> {
        val m = HashMap(DEFAULT)
        try {
            val o = JSONObject(Prefs.of(ctx).getString("game_keys_" + g.id, "{}") ?: "{}")
            for (k in o.keys()) m[k] = o.optInt(k)
        } catch (e: Exception) { }
        return m
    }

    fun setKey(ctx: Context, g: Game, button: String, code: Int) {
        val p = Prefs.of(ctx)
        val o = try { JSONObject(p.getString("game_keys_" + g.id, "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        o.put(button, code)
        p.edit().putString("game_keys_" + g.id, o.toString()).apply()
    }

    fun resetKeys(ctx: Context, g: Game) {
        Prefs.of(ctx).edit().remove("game_keys_" + g.id).apply()
    }

    // ---------- covers ----------

    /**
     * The cover: beside the game on the NAS, or else its box in RetroArch's collection, or else
     * Wikipedia's picture of the game (the found one is then kept on the NAS too). Background thread.
     */
    fun cover(ctx: Context, g: Game): ByteArray? {
        try {
            if (g.cover != null) sourceOf(ctx, g)?.let { src -> MediaLib.openShare(ctx, src).use { s -> Nas.read(s, g.cover) } }?.takeIf { it.isNotEmpty() }?.let { return it }
            NasStore.read(ctx, NasStore.COVERS, kept(g))?.let { return it }
            if (NasStore.has(ctx, NasStore.COVERS, none(g)) || !asked.add(g.id)) return null
        } catch (e: Exception) {
            android.util.Log.w("OtthonGames", "cover of ${g.title}: $e")
            return null
        }
        // only a search in which every source answered may say that there is no picture
        var answered = true
        for (source in listOf(::boxPicture, ::wikiPicture)) {
            try {
                val b = source(g) ?: continue
                asked.remove(g.id)
                NasStore.later(ctx, NasStore.COVERS, kept(g), b)
                return b
            } catch (e: Exception) {
                answered = false
                android.util.Log.w("OtthonGames", "cover of ${g.title}: $e")
            }
        }
        if (answered) NasStore.later(ctx, NasStore.COVERS, none(g), byteArrayOf(0)) else asked.remove(g.id)
        return null
    }

    /** The found picture goes, and that there was none: it is looked for again. Background thread. */
    fun forgetCover(ctx: Context, g: Game) {
        NasStore.delete(ctx, NasStore.COVERS, kept(g))
        NasStore.delete(ctx, NasStore.COVERS, none(g))
        asked.remove(g.id)
    }

    private fun kept(g: Game) = "${g.id}.img"
    /** Not ".none": up to build 260 that was also written when the internet was away. */
    private fun none(g: Game) = "${g.id}.nopicture"

    /** Games no source had a picture of, since the launcher started. */
    private val asked = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** What an address answers; null: there is no such thing (404). Anything else that fails is thrown. */
    internal var fetch: (String) -> ByteArray? = { url ->
        val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        try {
            c.connectTimeout = 8000
            c.readTimeout = 15000
            c.setRequestProperty("User-Agent", "OtthonLauncher/1.0 (Android TV)")
            when (val code = c.responseCode) {
                200 -> c.inputStream.use { Scan.read(it) }
                404 -> null
                else -> throw java.io.IOException("$code from ${c.url.host}")
            }
        } finally { c.disconnect() }
    }

    private fun encoded(name: String) = java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20")

    /** The collection's list: read when a game without a picture is met, and let go when memory is short. */
    private var boxes = java.lang.ref.SoftReference<GameCovers>(null)
    private var boxesFailed = 0L

    internal fun forgetBoxes() = synchronized(this) { boxes.clear(); boxesFailed = 0L }

    @Synchronized private fun boxes(): GameCovers {
        boxes.get()?.let { return it }
        // a server that is away is not waited for again with every game
        if (System.currentTimeMillis() - boxesFailed in 0 until 60_000L) throw java.io.IOException("the covers' list was away a moment ago")
        try {
            val all = GameCovers(GameCovers.files(fetch(GameCovers.FOLDER)?.toString(Charsets.UTF_8) ?: ""))
            if (all.size == 0) throw java.io.IOException("no covers in the list")
            boxes = java.lang.ref.SoftReference(all)
            return all
        } catch (e: Exception) {
            boxesFailed = System.currentTimeMillis()
            throw e
        }
    }

    private fun boxPicture(g: Game): ByteArray? {
        val year = GameCovers.yearOf(g.path.substringAfterLast('\\'))
        for (file in boxes().find(GameCovers.fullName(g.title, g.path), year)) {
            val b = fetch(GameCovers.FOLDER + encoded(file)) ?: continue
            // some files of the collection only name another one
            if (isPicture(b)) return b
        }
        return null
    }

    private fun isPicture(b: ByteArray) = b.size > 100 &&
        (b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() || b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte())

    /** The picture of the game's English Wikipedia article: "<title> (video game)" first. */
    private fun wikiPicture(g: Game): ByteArray? {
        val title = GameCovers.fullName(g.title, g.path)
        for (name in listOf("$title (video game)", title)) {
            val o = JSONObject((fetch("https://en.wikipedia.org/api/rest_v1/page/summary/" + encoded(name.replace(' ', '_'))) ?: continue).toString(Charsets.UTF_8))
            val about = (o.optString("description") + " " + o.optString("extract")).lowercase()
            if (!about.contains("game")) continue
            val img = o.optJSONObject("thumbnail")?.optString("source") ?: o.optJSONObject("originalimage")?.optString("source")
            if (!img.isNullOrBlank()) fetch(img)?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        return null
    }
}
