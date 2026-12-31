package hu.otthon.launcher.music

import android.content.Context
import android.graphics.Bitmap
import hu.otthon.launcher.core.Origin
import hu.otthon.launcher.audio.BuiltIn
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.ha.HaApi
import hu.otthon.launcher.media.MusicInfo
import org.json.JSONArray
import org.json.JSONObject

/** Music Assistant, through Home Assistant's services for it. */
class MaSource(private val ctx: Context, private val ha: HaApi, private val cfg: Config) : MusicSource {
    override val system = MusicSystem.ASSISTANT

    /** Music Assistant's config entry, found once. */
    @Volatile private var entry: String? = null

    /** The last one chosen here, this TV's own, or one in this TV's room. */
    override fun connect(): MusicPlayer? {
        // no answer is not "there is none": the way to this screen would be gone with it
        val e = ha.template(
            "{% set p = integration_entities('music_assistant') | select('match', 'media_player') | list %}" +
                "{{ config_entry_id(p[0]) if p else '' }}"
        ).trim()
        Prefs.of(ctx).edit().putBoolean("ma_present", e.isNotBlank()).apply()
        if (e.isBlank()) throw MusicTrouble("Music Assistant was not found in Home Assistant.")
        entry = e
        MusicInfo.prefetch(ctx, ha)
        val list = try { players() } catch (x: Exception) { return null }
        val saved = Prefs.of(ctx).getString("ma_player", null)
        val adbArea = cfg.adbEntity?.let { a -> try { ha.template("{{ area_id('$a') or '' }}").trim() } catch (x: Exception) { "" } } ?: ""
        val inRoom = if (adbArea.isNotBlank()) try {
            JSONArray(ha.template("{{ area_entities('$adbArea') | select('in', integration_entities('music_assistant')) | select('match', 'media_player') | list | tojson }}"))
        } catch (x: Exception) { JSONArray() } else JSONArray()
        val roomIds = (0 until inRoom.length()).map { inRoom.getString(it) }
        val here = if (BuiltIn.on(ctx) && BuiltIn.defaultHere(ctx)) list.firstOrNull { it.here } else null
        return here
            ?: list.firstOrNull { it.id == saved }
            ?: list.firstOrNull { it.id in roomIds }
            ?: list.firstOrNull { it.state == "playing" }
            ?: list.firstOrNull()
    }

    override fun home() = listOf(
        library("Recently played", "album", "last_played_desc", 20),
        library("Playlists", "playlist", "last_played_desc", 20),
        library("Radio", "radio", "name", 20),
        library("Artists you play most", "artist", "play_count_desc", 20),
        library("Recently added albums", "album", "timestamp_added_desc", 20)
    )

    override fun list(type: String, offset: Int) = library("", type, "name", 300, offset)

    private fun library(title: String, type: String, order: String, limit: Int, offset: Int = 0): MusicSection {
        val data = JSONObject()
            .put("config_entry_id", entry)
            .put("media_type", type)
            .put("order_by", order)
            .put("limit", limit)
        if (offset > 0) data.put("offset", offset)
        val arr = ha.callResponse("music_assistant", "get_library", data, 20000).optJSONArray("items")
        return MusicSection(title, parse(arr), more = arr != null && arr.length() == limit)
    }

    override fun search(text: String): List<MusicSection> {
        val r = ha.callResponse("music_assistant", "search", JSONObject()
            .put("config_entry_id", entry)
            .put("name", text)
            .put("limit", 16), 20000)
        return listOf("artists" to "Artists", "albums" to "Albums", "tracks" to "Songs", "playlists" to "Playlists", "radio" to "Radio")
            .map { (k, t) -> MusicSection(t, parse(r.optJSONArray(k))) }
    }

    private fun parse(arr: JSONArray?): List<MusicItem> {
        if (arr == null) return emptyList()
        val out = ArrayList<MusicItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val uri = o.optString("uri", "")
            if (uri.isBlank()) continue
            val type = o.optString("media_type", "")
            var by = artistsOf(o)
            // an album filed under "Various Artists" whose songs are all one artist's: shown as theirs
            if (type == "album" && MusicInfo.isVarious(by.substringBefore(",").trim())) {
                MusicInfo.albumArtist(ctx, uri)?.takeIf { it.isNotBlank() }?.let { by = it }
            }
            out.add(MusicItem(uri, type, o.optString("name", ""), by, imageOf(o)))
        }
        return out
    }

    private fun artistsOf(o: JSONObject): String {
        val artists = o.optJSONArray("artists")
        if (artists != null && artists.length() > 0) return (0 until artists.length()).mapNotNull { artists.optJSONObject(it)?.optString("name") }.joinToString(", ")
        return o.optJSONObject("album")?.optString("name", "") ?: ""
    }

    private fun imageOf(o: JSONObject): String? =
        o.optString("image", "").takeIf { it.isNotBlank() && it != "null" }
            ?: o.optJSONObject("album")?.optString("image", "")?.takeIf { it.isNotBlank() && it != "null" }

    // ---------- an album's songs, an artist's albums ----------

    override fun songs(item: MusicItem, player: String): Songs {
        val (songs, thumb) = browse(item, player)
        if (songs.isNotEmpty() || item.type != "album") return Songs(songs, thumb, null)
        // added to the library from a service whose songs are not there (Qobuz once): the same album
        // where Music Assistant can find it now (YouTube Music…), its songs and the way to play it
        val other = findElsewhere(item) ?: return Songs(songs, thumb, null)
        val (s2, t2) = browse(other, player)
        return if (s2.isEmpty()) Songs(songs, thumb, null) else Songs(s2, thumb ?: t2, other)
    }

    private fun findElsewhere(item: MusicItem): MusicItem? {
        val artist = item.sub.substringBefore(",").trim()
        val various = artist.isBlank() || MusicInfo.isVarious(artist)
        val name = MusicInfo.bare(item.name)
        val data = JSONObject().put("config_entry_id", entry).put("name", name)
            .put("media_type", JSONArray().put("album")).put("limit", 12)
        if (!various) data.put("artist", artist)
        val r = try { ha.callResponse("music_assistant", "search", data, 25000) } catch (e: Exception) { return null }
        val want = MusicInfo.norm(name)
        return parse(r.optJSONArray("albums")).firstOrNull { a ->
            !a.uri.startsWith("library://") && MusicInfo.norm(MusicInfo.bare(a.name)) == want &&
                (various || MusicInfo.norm(a.sub).contains(MusicInfo.norm(artist)) || MusicInfo.norm(artist).contains(MusicInfo.norm(a.sub.substringBefore(","))))
        }
    }

    private fun browse(item: MusicItem, player: String): Pair<List<Song>, String?> {
        val r = ha.callResponse("media_player", "browse_media", JSONObject()
            .put("entity_id", player)
            .put("media_content_id", item.uri)
            .put("media_content_type", item.type), 30000)
        val node = r.optJSONObject(player) ?: return emptyList<Song>() to null
        val kids = node.optJSONArray("children") ?: JSONArray()
        val out = ArrayList<Song>()
        for (i in 0 until minOf(kids.length(), 500)) {
            val k = kids.optJSONObject(i) ?: continue
            val uri = k.optString("media_content_id", "")
            if (uri.isBlank()) continue
            // the browser names a song "Artist - Title"
            val full = k.optString("title", "")
            val cut = full.indexOf(" - ")
            val (artist, title) = if (cut > 0) full.substring(0, cut) to full.substring(cut + 3) else "" to full
            out.add(Song(uri, title, artist))
        }
        val thumb = node.optString("thumbnail", "").takeIf { it.isNotBlank() && it != "null" }
            ?: kids.optJSONObject(0)?.optString("thumbnail", "")?.takeIf { it.isNotBlank() && it != "null" }
        return out to thumb
    }

    override fun albums(artist: MusicItem, player: String): List<MusicItem> {
        val r = ha.callResponse("media_player", "browse_media", JSONObject()
            .put("entity_id", player)
            .put("media_content_id", artist.uri)
            .put("media_content_type", "artist"), 30000)
        val kids = r.optJSONObject(player)?.optJSONArray("children") ?: JSONArray()
        return (0 until kids.length()).mapNotNull { i ->
            val k = kids.optJSONObject(i) ?: return@mapNotNull null
            val uri = k.optString("media_content_id", "")
            if (!uri.contains("album")) return@mapNotNull null
            val t = k.optString("title", "")
            val name = if (t.startsWith(artist.name + " - ")) t.substring(artist.name.length + 3) else t
            MusicItem(uri, "album", name, artist.name, k.optString("thumbnail", "").takeIf { it.isNotBlank() && it != "null" })
        }
    }

    // ---------- the players ----------

    /** The players, with their room. */
    override fun players(): List<MusicPlayer> {
        val text = ha.template(
            "{% set ns = namespace(o=[]) %}{% for e in integration_entities('music_assistant') | select('match', 'media_player') %}" +
                "{% if states(e) not in ['unavailable', 'unknown'] %}{% set ns.o = ns.o + [[e, state_attr(e, 'friendly_name') or e, states(e), area_name(e) or '']] %}{% endif %}" +
                "{% endfor %}{{ ns.o | tojson }}"
        )
        val arr = JSONArray(text)
        val mine = if (BuiltIn.on(ctx)) BuiltIn.name(ctx) else null
        return (0 until arr.length()).map { i ->
            val a = arr.getJSONArray(i)
            val area = a.optString(3, "")
            if (mine != null && a.getString(1).trim().equals(mine, true)) {
                MusicPlayer(a.getString(0), a.getString(1) + " · " + Lang.tr("this TV"), a.getString(2), here = true)
            } else {
                MusicPlayer(a.getString(0), if (area.isNotBlank() && !a.getString(1).contains(area, true)) "${a.getString(1)} · $area" else a.getString(1), a.getString(2))
            }
        }.sortedByDescending { it.here }
    }

    override fun choose(player: MusicPlayer) = Prefs.of(ctx).edit().putString("ma_player", player.id).apply()

    override fun transfer(from: String, to: String) =
        ha.call("music_assistant", "transfer_queue", JSONObject().put("entity_id", to).put("source_player", from).put("auto_play", true), 15000)

    // ---------- playing ----------

    override fun play(player: String, item: MusicItem, enqueue: String, radio: Boolean, shuffle: Boolean?) {
        val data = JSONObject()
            .put("entity_id", player)
            .put("media_id", item.uri)
            .put("enqueue", enqueue)
        if (item.type.isNotBlank()) data.put("media_type", item.type)
        if (radio) data.put("radio_mode", true)
        if (shuffle != null && enqueue == "replace") {
            try { ha.call("media_player", "shuffle_set", JSONObject().put("entity_id", player).put("shuffle", shuffle)) } catch (e: Exception) { }
        }
        ha.call("music_assistant", "play_media", data, 15000)
    }

    override fun playFrom(player: String, from: MusicItem, song: Song, index: Int) {
        try {
            ha.call("music_assistant", "play_media", JSONObject()
                .put("entity_id", player)
                .put("media_id", from.uri)
                .put("media_type", from.type)
                .put("enqueue", "replace")
                .put("start_item", song.uri), 15000)
        } catch (e: Exception) {
            // an older Music Assistant without "start item": just the song
            ha.call("music_assistant", "play_media", JSONObject()
                .put("entity_id", player).put("media_id", song.uri).put("media_type", "track").put("enqueue", "replace"), 15000)
        }
    }

    override fun command(player: String, command: MusicCommand, playing: Boolean) = ha.call("media_player", when (command) {
        MusicCommand.TOGGLE -> "media_play_pause"
        MusicCommand.NEXT -> "media_next_track"
        MusicCommand.PREVIOUS -> "media_previous_track"
        MusicCommand.VOLUME_UP -> "volume_up"
        MusicCommand.VOLUME_DOWN -> "volume_down"
    }, player)

    override fun seek(player: String, second: Double) = ha.call("media_player", "media_seek", JSONObject().put("entity_id", player).put("seek_position", second))

    /** The player's state, and its queue for the song, the quality and what comes next. */
    override fun now(player: String): NowPlaying? {
        val s = try { ha.state(player) } catch (e: Exception) { null }
        val q = try {
            ha.callResponse("music_assistant", "get_queue", JSONObject().put("entity_id", player)).optJSONObject(player)
        } catch (e: Exception) { null }
        val state = s?.optString("state") ?: ""
        val a = s?.optJSONObject("attributes") ?: JSONObject()
        val cur = q?.optJSONObject("current_item")
        val media = cur?.optJSONObject("media_item")
        val title = media?.optString("name")?.takeIf { it.isNotBlank() } ?: a.optString("media_title", "")
        if (title.isBlank() || state != "playing" && state != "paused") return null
        val artist = media?.let { artistsOf(it) }?.takeIf { it.isNotBlank() } ?: a.optString("media_artist", "")
        val albumObj = media?.optJSONObject("album")
        val album = albumObj?.optString("name", "") ?: a.optString("media_album_name", "")
        // the file type and sample rate
        val sd = cur?.optJSONObject("stream_details")
        val type = sd?.optString("content_type", "")?.uppercase() ?: ""
        val rate = sd?.optInt("sample_rate", 0) ?: 0
        val bits = sd?.optInt("bit_depth", 0) ?: 0
        val khz = java.lang.String.format(java.util.Locale.ROOT, "%.1f", rate / 1000.0).removeSuffix(".0")
        val next = q?.optJSONObject("next_item")?.optJSONObject("media_item")
        // the track may be known by its number in the list of everything: what sends the sound tells more
        val origin = if (media?.optString("media_type") == "radio") Origin.RADIO
            else Origin.of(sd?.optString("provider") ?: "") ?: Origin.of(media?.optString("uri")?.substringBefore("://", "") ?: "")
        return NowPlaying(
            playing = state == "playing",
            title = title,
            artist = artist,
            album = album,
            uri = media?.optString("uri"),
            albumItem = albumObj?.optString("uri")?.takeIf { it.isNotBlank() }?.let {
                MusicItem(it, "album", album, artist, imageOf(albumObj) ?: media.let { m -> imageOf(m) })
            },
            picture = media?.let { imageOf(it) } ?: a.optString("entity_picture", "").ifBlank { null },
            duration = cur?.optDouble("duration", 0.0) ?: a.optDouble("media_duration", 0.0),
            elapsed = q?.optDouble("elapsed_time", 0.0) ?: a.optDouble("media_position", 0.0),
            quality = if (type.isBlank()) "" else listOfNotNull(type, if (rate > 0) "$khz kHz" else null, if (bits > 0) "$bits bit" else null).joinToString(" · "),
            origin = origin,
            next = next?.let { n -> listOf(n.optString("name"), artistsOf(n)).filter { it.isNotBlank() }.joinToString(" · ") } ?: "",
        )
    }

    /**
     * Music Assistant's picture proxy only makes 80, 160, 256, 512 or 1024 pixel versions
     * (0 is the original), so the next size up is asked for; any other size is refused.
     */
    override fun bitmap(url: String, width: Int, readMs: Int): Bitmap? {
        val sized = if (url.contains("imageproxy") && url.contains("size=")) {
            val want = listOf(160, 256, 512, 1024).firstOrNull { it >= width } ?: 1024
            url.replace(Regex("size=\\d+"), "size=$want")
        } else url
        return ha.bitmap(sized, width, readMs)
    }
}
