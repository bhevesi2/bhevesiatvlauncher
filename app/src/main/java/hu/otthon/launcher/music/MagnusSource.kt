package hu.otthon.launcher.music

import android.content.Context
import android.graphics.Bitmap
import hu.otthon.launcher.base.Pictures
import hu.otthon.launcher.core.LibraryMap
import hu.otthon.launcher.core.Magnus
import hu.otthon.launcher.core.MapAlbum
import hu.otthon.launcher.core.Origin
import hu.otthon.launcher.core.SignalPath
import hu.otthon.launcher.core.Station
import hu.otthon.launcher.core.Tower
import hu.otthon.launcher.core.Wave
import hu.otthon.launcher.media.MusicInfo
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Magnus, the house's own music server, asked directly: its library, the streaming services and
 * radio stations it knows, and every place where it plays (the streamer at the DAC, computers,
 * phones, Chromecast and AirPlay).
 */
class MagnusSource(private val ctx: Context, private val server: MagnusClient) : MusicSource {
    override val system = MusicSystem.MAGNUS
    override val hasQueue = true

    private companion object {
        const val PAGE = 300
        const val TRACK = "magnus:track/"
        /** So many tracks at most for "play this artist". */
        const val MOST = 500
        const val STEP = 4
        /** So many stations come at a time. */
        const val STATIONS = 60
        const val DAY = 86_400L
    }

    /** The places with a volume of their own (Chromecast, AirPlay): the others play at full level into the amplifier. */
    @Volatile private var wireless: Set<String> = emptySet()

    override fun connect(): MusicPlayer? {
        val list = players()
        val saved = MagnusServer.zone(ctx)
        return list.firstOrNull { it.id == saved } ?: list.firstOrNull { it.state == "playing" } ?: list.firstOrNull()
    }

    // ---------- the library ----------

    private fun JSONObject.all(key: String): List<JSONObject> {
        val arr = optJSONArray(key) ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    private fun art(album: Int, stamp: String): String? = if (album > 0) "/api/art/$album?v=$stamp" else null

    private fun album(o: JSONObject): MusicItem {
        val id = o.optInt("id")
        val uri = "magnus:album/$id"
        var by = o.optString("artist")
        // an album filed under "Various Artists" whose songs are all one artist's: shown as theirs
        if (MusicInfo.isVarious(by)) MusicInfo.albumArtist(ctx, uri)?.takeIf { it.isNotBlank() }?.let { by = it }
        return MusicItem(uri, "album", o.optString("title"), by, art(id, o.optString("art")), JSONObject().put("album", id))
    }

    private fun artist(o: JSONObject) = MusicItem("magnus:artist/" + o.optString("name"), "artist", o.optString("name"), "",
        art(o.optInt("album"), o.optString("art")), JSONObject().put("album", o.optInt("album")), standIn = true)

    private fun playlist(o: JSONObject) = MusicItem("magnus:playlist/${o.optInt("id")}", "playlist", o.optString("name"), "",
        art(o.optInt("album"), o.optString("art")), JSONObject().put("playlist", o.optInt("id")))

    private fun station(o: JSONObject) = MusicItem("magnus:radio/" + o.optString("url"), "radio", o.optString("name"), o.optString("country"),
        icon(o), JSONObject().put("station", o))

    private fun icon(o: JSONObject): String? = o.optString("icon").takeIf { it.isNotBlank() }?.let { "/api/picture/$it" }

    /** An album, a playlist or an artist of a streaming service. */
    private fun offer(o: JSONObject) = MusicItem("magnus:service/" + o.optString("uri"), o.optString("kind"), o.optString("title"),
        if (o.optString("kind") == "artist") "" else o.optString("artist"), icon(o),
        JSONObject().put("service", JSONObject().put("uri", o.optString("uri")).put("kind", o.optString("kind"))), from = o.optString("service"))

    private fun uriOf(track: JSONObject) = TRACK + track.optString("path")

    private fun pictureOf(track: JSONObject): String? = icon(track) ?: art(track.optInt("album_id"), track.optString("art"))

    private fun track(o: JSONObject, sign: Int = 0) = MusicItem(uriOf(o), "track", o.optString("title"), o.optString("artist"), pictureOf(o), o, from = o.optString("service"), sign = sign)

    override fun home(): List<MusicSection> {
        val home = server.ask("home")
        val most = server.ask("most", "days" to 365)
        return listOf(
            MusicSection("Recently played", home.all("lately").take(20).map(::album)),
            MusicSection("Picked for today", home.all("picks").map(::album)),
            MusicSection("Playlists", server.ask("playlists").all("playlists").take(20).map(::playlist)),
            MusicSection("Favourite songs", try { server.ask("liked", "limit" to 30).all("tracks").map { track(it) } } catch (e: MusicTrouble) { emptyList() }),
            MusicSection("Radio", stations()),
            MusicSection("Artists you play most", most.all("artists").map(::artist)),
            MusicSection("Recently added albums", home.all("new").take(20).map(::album)),
        )
    }

    /** The kept stations, then the ones heard lately. The internet part of the server may be off: then there are none. */
    private fun stations(): List<MusicItem> = try {
        val r = server.ask("radio")
        (r.all("kept") + r.all("lately")).distinctBy { it.optString("url") }.map(::station)
    } catch (e: MusicTrouble) { emptyList() }

    override fun list(type: String, offset: Int): MusicSection = when (type) {
        "album", "artist" -> {
            val r = server.ask(type + "s", "offset" to offset, "limit" to PAGE)
            val got = r.all(type + "s")
            MusicSection("", got.map { if (type == "album") album(it) else artist(it) }, more = got.isNotEmpty() && offset + got.size < r.optInt("total"))
        }
        "playlist" -> MusicSection("", server.ask("playlists").all("playlists").map(::playlist))
        else -> MusicSection("", stations())
    }

    override val albumOrders = listOf("artist" to "By artist", "title" to "By title", "new" to "Newest here first", "year" to "By year", "played" to "Most played first")

    override fun albumGenres(): List<String> = server.ask("genres").all("genres").sortedByDescending { it.optInt("albums") }.map { it.optString("name") }.filter { it.isNotBlank() }

    override fun albumList(genre: String, order: String, offset: Int): MusicSection {
        val r = server.ask("albums", "genre" to genre, "order" to order, "offset" to offset, "limit" to PAGE)
        val got = r.all("albums")
        return MusicSection("", got.map(::album), more = got.isNotEmpty() && offset + got.size < r.optInt("total"))
    }

    // ---------- the radio ----------

    override val radio = object : RadioDesk {
        private fun read(o: JSONObject) = Station(
            o.optString("url"), o.optString("name"), o.optString("icon"), o.optString("detail"), o.optString("country"), o.optString("code"), o.optString("city"),
            genre = o.optString("genre").ifBlank { o.optString("tags").substringBefore(',').trim() },
            lon = o.optDouble("lon").takeIf { it in -180.0..180.0 },
            guess = o.optBoolean("guess"),
            fm = o.all("fm").map { it.optDouble("mhz", 0.0) to it.optString("place") }.filter { it.first > 0 },
            data = o,
        )
        private fun Station.json() = data as? JSONObject ?: JSONObject().put("url", url).put("name", name)
        private fun JSONObject.stations(key: String) = all(key).map(::read).filter { it.url.isNotEmpty() }

        override fun air(town: String): Tower {
            val r = server.ask("radio-dial", "place" to town, readMs = 40_000)
            val towns = r.optJSONArray("places")
            return Tower(r.optString("place"), (0 until (towns?.length() ?: 0)).map { towns!!.optString(it) }, r.all("stations").map { w ->
                val s = w.optJSONObject("station")?.let(::read)?.takeIf { it.url.isNotEmpty() }
                Wave(w.optDouble("mhz", 0.0), w.optString("name").ifBlank { s?.name ?: "" }, w.optString("icon").ifBlank { s?.icon ?: "" }, s)
            }.filter { it.mhz in 60.0..110.0 })
        }

        override fun kept() = server.ask("radio").stations("kept")
        override fun keep(station: Station, on: Boolean) = server.ask("radio-keep", "station" to station.json(), "on" to on).stations("kept")

        override fun search(text: String, country: String, kind: String, from: Int): RadioDesk.Found {
            val r = server.ask("radio-search", "text" to text, "country" to country, "tag" to kind, "offset" to from, readMs = 40_000)
            val got = r.stations("stations")
            return RadioDesk.Found(got, from + STATIONS, r.optBoolean("more") && got.isNotEmpty())
        }

        override fun countries() = server.ask("radio-countries", readMs = 40_000).all("countries").map { it.optString("code") }.filter { it.length == 2 }
        override fun about(station: Station, language: String) =
            server.ask("radio-about", "station" to station.json(), "lang" to language, readMs = 40_000).optJSONObject("about")?.optString("text").orEmpty()
        override fun item(station: Station) = station(station.json())
        override fun stop(player: String) { server.ask("stop", "zone" to player) }
    }

    // ---------- the whole library as a picture ----------

    override val hasMap = true

    override fun itemOf(album: MapAlbum) = MusicItem("magnus:album/${album.id}", "album", album.title, album.artist,
        art(album.id, album.art), JSONObject().put("album", album.id))

    /** All parts of a long list. */
    private fun every(op: String, key: String, vararg values: Pair<String, Any?>, part: (JSONObject) -> Unit = {}): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        while (true) {
            val r = server.ask(op, *values, "offset" to out.size, "limit" to 1000)
            if (out.isEmpty()) part(r)
            val got = r.all(key)
            out.addAll(got)
            if (got.isEmpty() || out.size >= r.optInt("total")) return out
        }
    }

    /**
     * Every album with its genre and year. The server's "sky" knows the genres; one that does not
     * tell the years there, or does not know "sky" at all (before 1.15), is asked in the older ways.
     */
    override fun map(): LibraryMap {
        var heard: List<Int> = emptyList()
        val sky = try {
            every("sky", "albums") { r -> r.optJSONArray("heard")?.let { a -> heard = (0 until a.length()).map { a.optInt(it) } } }
        } catch (e: MusicTrouble) { null }
        val genres = HashMap<Int, String>()
        if (sky != null) {
            for (o in sky) genres[o.optInt("id")] = o.optString("genre")
        } else {
            // the genre with the most albums comes first, and an album stays where it was seen first
            val names = server.ask("genres").all("genres").sortedByDescending { it.optInt("albums") }.map { it.optString("name") }.take(60)
            for (g in names) for (o in every("albums", "albums", "genre" to g)) genres.putIfAbsent(o.optInt("id"), g)
            heard = server.ask("home").all("lately").map { it.optInt("id") }
        }
        val all = if (sky != null && sky.all { it.has("year") }) sky else every("albums", "albums")
        return LibraryMap(all.distinctBy { it.optInt("id") }.map {
            MapAlbum(it.optInt("id"), it.optString("title"), it.optString("artist"), it.optString("art"), genres[it.optInt("id")] ?: "", it.optInt("year"))
        }, heard)
    }

    /** The own library first; what the streaming services and the radio directory know follows, when they answer in time. */
    override fun search(text: String): List<MusicSection> {
        val pool = Executors.newFixedThreadPool(2)
        try {
            val services = pool.submit(Callable { server.ask("services-search", "text" to text, readMs = 12_000) })
            val radio = pool.submit(Callable { server.ask("radio-search", "text" to text, readMs = 12_000).all("stations").take(16) })
            val own = server.ask("search", "text" to text)
            val more = try { services.get(12, TimeUnit.SECONDS) } catch (e: Exception) { JSONObject() }
            val stations = try { radio.get(6, TimeUnit.SECONDS) } catch (e: Exception) { emptyList() }
            return listOf(
                MusicSection("Artists", own.all("artists").map(::artist) + more.all("artists").map(::offer)),
                MusicSection("Albums", own.all("albums").take(30).map(::album) + more.all("albums").map(::offer)),
                MusicSection("Songs", own.all("tracks").take(30).map { track(it) } + more.all("tracks").map { track(it) }),
                MusicSection("Playlists", more.all("playlists").map(::offer)),
                MusicSection("Radio", stations.map(::station)),
            )
        } finally {
            pool.shutdownNow()
        }
    }

    override fun songs(item: MusicItem, player: String): Songs {
        val d = item.data ?: return Songs(emptyList(), null, null)
        val service = d.optJSONObject("service")
        val r = when {
            service != null -> server.ask("services-open", "uri" to service.optString("uri"), "kind" to service.optString("kind"), readMs = 50_000)
            d.has("playlist") -> server.ask("playlist", "id" to d.optInt("playlist"))
            else -> server.ask("album", "album" to d.optInt("album"))
        }
        val tracks = r.all("tracks")
        return Songs(tracks.map { Song(uriOf(it), it.optString("title"), it.optString("artist"), it) }, tracks.firstOrNull()?.let(::pictureOf), null)
    }

    override fun albums(artist: MusicItem, player: String): List<MusicItem> {
        val service = artist.data?.optJSONObject("service")
            ?: return server.ask("albums", "artist" to artist.name, "order" to "year", "limit" to 1000).all("albums").map(::album)
        return server.ask("services-artist", "uri" to service.optString("uri"), readMs = 50_000).all("albums").map(::offer)
    }

    // ---------- the players ----------

    override fun players(): List<MusicPlayer> {
        val zones = server.ask("zones").all("zones")
        wireless = zones.filter { it.optString("kind").isNotEmpty() }.map { it.optString("id") }.toSet()
        return zones.filter { it.optBoolean("on") && it.optBoolean("available") }
            .map {
                val id = it.optString("id")
                MusicPlayer(id, it.optString("name").ifBlank { if (id.isEmpty()) Magnus.STREAMER else it.optString("device") }, it.optString("state"),
                    sign = sign(it))
            }
    }

    override fun choose(player: MusicPlayer) = MagnusServer.setZone(ctx, player.id, player.name)

    override fun transfer(from: String, to: String) {
        server.ask("zone-move", "from" to from, "to" to to)
    }

    // ---------- playing ----------

    /** What the server's "play" and "add" want for [item]. */
    private fun what(item: MusicItem): Array<Pair<String, Any?>> {
        val d = item.data ?: JSONObject()
        val path = d.optString("path")
        return when {
            d.has("station") -> arrayOf("station" to d.optJSONObject("station"))
            d.has("service") && !d.has("path") -> arrayOf("service" to d.optJSONObject("service"))
            path.startsWith("service:") -> arrayOf("service" to JSONObject().put("uri", path.removePrefix("service:")).put("kind", "track"))
            path.isNotEmpty() -> arrayOf("paths" to JSONArray().put(path))
            d.has("playlist") -> arrayOf("playlist" to d.optInt("playlist"))
            item.type == "artist" -> arrayOf("paths" to JSONArray(pathsOf(item)))
            else -> arrayOf("album" to d.optInt("album"))
        }
    }

    /** An artist's own tracks: whole albums of theirs, and only their songs from the albums of others. */
    private fun pathsOf(artist: MusicItem): List<String> {
        val out = ArrayList<String>()
        for (a in server.ask("albums", "artist" to artist.name, "order" to "year", "limit" to 200).all("albums")) {
            val own = a.optString("artist").contains(artist.name, true)
            server.ask("album", "album" to a.optInt("id")).all("tracks")
                .filter { own || it.optString("artist").contains(artist.name, true) }.mapTo(out) { it.optString("path") }
            if (out.size >= MOST) break
        }
        if (out.isEmpty()) throw MusicTrouble("There is nothing to play in it.")
        return out.take(MOST)
    }

    override fun play(player: String, item: MusicItem, enqueue: String, radio: Boolean, shuffle: Boolean?) {
        val service = item.data?.optJSONObject("service")
        if (item.type == "artist" && service != null && !radio) return playOffered(player, service, enqueue)
        val what: Array<Pair<String, Any?>> = if (radio) {
            // music like an album: the one the song is on, or the first of the artist
            val album = item.data?.let { if (it.has("album_id")) it.optInt("album_id") else it.optInt("album") } ?: 0
            if (album <= 0) throw MusicTrouble("This works only with the music of your own library.")
            arrayOf("similar" to album)
        } else what(item)
        if (enqueue == "replace") server.ask("play", *what, "shuffle" to (if (shuffle == true) "all" else false), "zone" to player, readMs = 60_000)
        else server.ask("add", *what, "where" to (if (enqueue == "next") "next" else null), "zone" to player, readMs = 60_000)
    }

    /** What is heard most of an artist of a streaming service. The server takes such songs one by one. */
    private fun playOffered(player: String, artist: JSONObject, enqueue: String) {
        val tracks = server.ask("services-artist", "uri" to artist.optString("uri"), readMs = 50_000).all("tracks").map { track(it) }
        if (tracks.isEmpty()) throw MusicTrouble("There is nothing to play in it.")
        // "next" puts each one straight after what plays: the last one first keeps their order
        if (enqueue == "next") tracks.reversed().forEach { play(player, it, "next", false, null) }
        else tracks.forEachIndexed { i, t -> play(player, t, if (i == 0) enqueue else "add", false, null) }
    }

    override fun playFrom(player: String, from: MusicItem, song: Song, index: Int) {
        server.ask("play", *what(from), "index" to index, "shuffle" to false, "zone" to player, readMs = 60_000)
    }

    override fun command(player: String, command: MusicCommand, playing: Boolean) {
        when (command) {
            MusicCommand.TOGGLE -> server.ask(if (playing) "pause" else "resume", "zone" to player)
            MusicCommand.NEXT -> server.ask("next", "zone" to player)
            MusicCommand.PREVIOUS -> server.ask("previous", "zone" to player)
            MusicCommand.VOLUME_UP, MusicCommand.VOLUME_DOWN -> {
                if (player !in wireless) return
                val level = server.ask("volume", "zone" to player).optInt("volume")
                val by = if (command == MusicCommand.VOLUME_UP) STEP else -STEP
                server.ask("volume", "zone" to player, "level" to (level + by).coerceIn(0, 100))
            }
        }
    }

    override fun seek(player: String, second: Double) {
        server.ask("seek", "second" to second, "zone" to player)
    }

    // ---------- favourites and wishes ----------

    override val hasFavourites = true

    private val TRACK = "magnus:track/"

    private val ALBUM = "magnus:album/"

    override fun favourites(): Set<String> {
        val r = server.ask("favourites")
        fun all(key: String, start: String) = r.optJSONArray(key)?.let { a -> (0 until a.length()).map { start + a.optString(it) } }.orEmpty()
        return (all("tracks", TRACK) + all("albums", ALBUM)).toHashSet()
    }

    override fun favourite(uri: String, on: Boolean) {
        if (uri.startsWith(ALBUM)) server.ask("favourite", "kind" to "album", "ref" to uri.removePrefix(ALBUM).toInt(), "on" to on)
        else server.ask("favourite", "kind" to "track", "ref" to uri.removePrefix(TRACK), "on" to on)
    }

    override val hasMarks = true

    override fun marked(): List<MusicSection> {
        val albums = server.ask("albums", "favourites" to true, "order" to "marked", "limit" to 60).all("albums")
        val lists = server.ask("playlists").all("playlists")
        // the internet part of the server may be off: then there are no stations
        val kept = try { server.ask("radio").all("kept") } catch (e: MusicTrouble) { emptyList() }
        val liked = server.ask("liked", "limit" to 60).all("tracks")
        val signs = server.ask("zones").all("zones").associate { it.optString("id") to sign(it) }
        val heard = server.ask("history", "limit" to 100).all("tracks")
        return listOf(
            MusicSection("Favourite albums", albums.map(::album)),
            MusicSection("Your lists and favourite stations", lists.map(::playlist) + kept.map(::station)),
            MusicSection("Favourite songs", liked.map { track(it) }),
            // a server up to 1.29 does not tell where: then the covers are without the sign
            MusicSection("Heard lately, on every device", heard.distinctBy { it.optString("path") }.take(60).map { t ->
                track(t, if (t.has("zone") && !t.isNull("zone")) signs[t.optString("zone")] ?: 0 else 0)
            }),
        )
    }

    // ---------- from the phone to the TV ----------

    private fun sign(zone: JSONObject) = Signs.place(zone.optString("icon"), zone.optString("id"), zone.optString("kind"), zone.optBoolean("phone"))

    /**
     * What [listener] heard last on a phone or a tablet and could hear on at [here]; null: nothing.
     * Something that only waits counts for a day. Another listener's music is theirs.
     */
    fun elsewhere(here: String, listener: Int?): Elsewhere? {
        val now = System.currentTimeMillis() / 1000
        val there = server.ask("zones").all("zones").filter { z ->
            val t = z.optJSONObject("track")
            z.optBoolean("phone") && z.optString("id") != here && t != null && (listener == null || t.optInt("profile", 1) == listener) &&
                (z.optString("state") == "playing" || (!z.optBoolean("live") && z.optDouble("second", 0.0) >= 1))
        }
        if (there.isEmpty()) return null
        // a server up to 1.29 does not say when a player was heard; the history knows it of a song
        val heard = if (there.all { it.has("at") }) emptyList() else server.ask("history", "limit" to 100).all("tracks")
        fun at(z: JSONObject): Long {
            if (z.has("at")) return z.optLong("at")
            val t = z.getJSONObject("track")
            val counted = heard.firstOrNull { it.optString("path") == t.optString("path") }?.optLong("at") ?: return 0
            // it is counted half a minute into the song
            return minOf(now, counted + maxOf(0, z.optDouble("second", 0.0).toLong() - 30))
        }
        return there.map { z ->
            val t = z.getJSONObject("track")
            val live = z.optBoolean("live")
            Elsewhere(z.optString("id"), sign(z), z.optString("icon") == "tablet", z.optString("state") == "playing", at(z),
                if (live) z.optString("title").ifBlank { t.optString("title") } else t.optString("title"),
                if (live && z.optString("title").isNotBlank()) t.optString("title") else if (live) "" else t.optString("artist"), pictureOf(t)) to z.optString("state")
        }.filter { (e, state) -> e.playing || (if (e.at > 0) now - e.at < DAY else state == "paused") }
            .map { it.first }.maxWithOrNull(compareBy({ it.playing }, { it.at }))
    }

    /** [what] goes on at the player [here], from the same second, also when it had been stopped. */
    fun bring(what: Elsewhere, here: String) {
        transfer(what.zone, here)
        if (!what.playing) server.ask("resume", "zone" to here)
    }

    override val hasWish = true

    /** The server's AI turns the wish into rules, the server chooses by them from the own library. It may think for a minute. */
    override fun wish(text: String, language: String): MusicSection {
        val r = server.ask("wish", "text" to text, "lang" to language, readMs = 75_000)
        return MusicSection(r.optString("title").ifBlank { text }, r.all("tracks").map { track(it) }.distinctBy { it.uri })
    }

    override fun playSongs(player: String, songs: List<MusicItem>, index: Int) {
        val paths = JSONArray(songs.mapNotNull { it.data?.optString("path")?.ifBlank { null } })
        server.ask("play", "paths" to paths, "index" to index, "shuffle" to false, "zone" to player, readMs = 60_000)
    }

    // ---------- the AI DJ ----------

    /** Whether streaming services may be asked as well; looked up once. */
    @Volatile private var services: Boolean? = null

    override fun dj(player: String): Dj? {
        val o = server.ask("dj", "zone" to player, readMs = 6000)
        // no AI is set up on the server, or it is too old to have a DJ
        if (!o.optBoolean("there")) return null
        val last = o.all("talk").lastOrNull()?.takeIf { it.optString("who") != "me" }
        return Dj(o.optBoolean("on"), o.optBoolean("paused"), o.optBoolean("busy"), o.optString("title"), last?.optString("text").orEmpty())
    }

    override fun djSay(player: String, text: String, language: String) {
        val more = services ?: (try { server.ask("services").all("offered").isNotEmpty() } catch (e: MusicTrouble) { false }).also { services = it }
        server.ask("dj-say", "zone" to player, "text" to text, "lang" to language, "elsewhere" to more)
    }

    override fun djEnd(player: String) { server.ask("dj-end", "zone" to player) }
    override fun djBack(player: String) { server.ask("dj-back", "zone" to player, readMs = 40_000) }

    // ---------- what plays ----------

    private var queueOf = ""
    private var queued: List<JSONObject> = emptyList()

    /** The queue, read again only when the server says that it changed. */
    @Synchronized
    private fun waiting(player: String, version: Long): List<JSONObject> {
        val key = "$player|$version"
        if (queueOf != key) {
            val r = server.ask("queue", "zone" to player)
            queued = r.all("tracks")
            queueOf = "$player|${r.optLong("queue_version", version)}"
        }
        return queued
    }

    private var waveOf = ""
    private var wave = FloatArray(0)

    @Synchronized
    private fun waveOf(path: String): FloatArray {
        if (path.startsWith("radio:") || path.startsWith("service:")) return FloatArray(0)
        if (waveOf != path) {
            wave = try { Magnus.wave(server.ask("wave", "path" to path).optString("wave")) } catch (e: MusicTrouble) { FloatArray(0) }
            waveOf = path
        }
        return wave
    }

    override val hasLevels get() = true
    override fun levels(uri: String): String = server.ask("levels", "path" to uri.removePrefix(TRACK)).optString("levels")

    override fun now(player: String): NowPlaying? = now(player, whole = true)

    /** [whole] false: without the next song and the track's peaks, for the home screen's card. */
    fun now(player: String, whole: Boolean): NowPlaying? {
        val s = server.ask("state", "zone" to player)
        // its "second" is of this moment, not of when the questions below are answered too
        val read = System.currentTimeMillis()
        val t = s.optJSONObject("track") ?: return null
        val live = s.optBoolean("live")
        // a station says what it plays; its own name takes the artist's place then
        val said = if (live) s.optString("title") else ""
        val id = t.optInt("album_id")
        val next = if (whole) Magnus.next(s, waiting(player, s.optLong("queue_version"))) else null
        return NowPlaying(
            playing = s.optString("state") == "playing",
            title = said.ifBlank { t.optString("title") },
            artist = if (live) (if (said.isBlank()) "" else t.optString("title")) else t.optString("artist"),
            album = if (live) "" else t.optString("album"),
            uri = uriOf(t),
            albumItem = if (id > 0 && !live) MusicItem("magnus:album/$id", "album", t.optString("album"), t.optString("artist"), pictureOf(t), JSONObject().put("album", id)) else null,
            picture = pictureOf(t),
            duration = if (live) 0.0 else t.optDouble("length", 0.0),
            elapsed = s.optDouble("second", 0.0),
            quality = Magnus.quality(t),
            way = Magnus.way(s),
            path = if (whole) SignalPath.of(s, MagnusServer.zoneName(ctx), player.isEmpty()) else null,
            origin = Origin.ofMagnus(t.optString("path"), t.optString("service")),
            next = next?.let { n -> listOf(n.optString("title"), n.optString("artist")).filter { it.isNotBlank() }.joinToString(" · ") } ?: "",
            wave = if (whole) waveOf(t.optString("path")) else FloatArray(0),
            volume = player in wireless,
            trouble = s.optString("error"),
            active = s.optString("state") == "playing" || s.optString("state") == "paused",
            at = read,
        )
    }

    override fun queue(player: String): List<Waiting> {
        val s = server.ask("state", "zone" to player)
        val at = s.optInt("index")
        return waiting(player, s.optLong("queue_version")).drop(at + 1).take(100)
            .map { Waiting(it.optLong("qid").toString(), it.optString("title"), it.optString("artist")) }
    }

    override fun jump(player: String, to: Waiting) {
        server.ask("jump", "qid" to to.id.toLong(), "zone" to player)
    }

    override fun bitmap(url: String, width: Int, readMs: Int): Bitmap? =
        if (url.startsWith("http")) Pictures.web(url, width, readMs) else server.picture(url, width, readMs)
}
