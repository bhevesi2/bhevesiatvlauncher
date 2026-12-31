package hu.otthon.launcher.music

import android.content.Context
import android.graphics.Bitmap
import hu.otthon.launcher.R
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.core.LibraryMap
import hu.otthon.launcher.core.MapAlbum
import hu.otthon.launcher.core.Origin
import hu.otthon.launcher.core.SignalPath
import hu.otthon.launcher.core.Station
import hu.otthon.launcher.core.Tower
import org.json.JSONObject

/** One thing in the music library. [type]: album, artist, playlist, radio or track; [data]: what its source needs to play it. */
class MusicItem(
    val uri: String,
    val type: String,
    val name: String,
    val sub: String,
    val image: String?,
    val data: JSONObject? = null,
    /** The picture only stands in for a better one (an artist's album cover for the photo). */
    val standIn: Boolean = false,
    /** The streaming service it comes from, when it is not in the library. */
    val from: String = "",
    /** The picture of the player it was heard on; 0: not told. */
    val sign: Int = 0,
) {
    /** The line under its name. */
    val under: String get() = listOf(sub, from).filter { it.isNotBlank() }.joinToString(" · ")
}

/** A titled row or grid; [more]: the library has further ones after these. */
class MusicSection(val title: String, val items: List<MusicItem>, val more: Boolean = false)

/** A song in an album or a playlist. */
class Song(val uri: String, val title: String, val artist: String, val data: JSONObject? = null)

/** The songs of an album or a playlist; [elsewhere]: the same album in a music service, when the library has none of its songs. */
class Songs(val songs: List<Song>, val thumb: String?, val elsewhere: MusicItem?)

/** Where music can play; [here] is this TV's built-in player, [sign] its picture. */
class MusicPlayer(val id: String, val name: String, val state: String, val here: Boolean = false, val sign: Int = R.drawable.ic_speaker)

/** Music on one of the listener's own devices that can go on at the TV. [at]: when it was heard there last (seconds), 0: not known. */
class Elsewhere(val zone: String, val sign: Int, val tablet: Boolean, val playing: Boolean, val at: Long, val title: String, val artist: String, val picture: String?) {
    /** "On your phone, 12 min ago" */
    fun said(now: Long = System.currentTimeMillis() / 1000): String {
        val where = if (tablet) "tablet" else "phone"
        if (playing) return "Playing on your $where"
        val min = (now - at) / 60
        return if (at <= 0) "Paused on your $where" else if (min < 1) "On your $where, just now" else if (min < 60) "On your $where, $min min ago" else "On your $where, ${min / 60} h ago"
    }
}

/** The AI DJ of one player: [on] it chooses the music, [paused] other music took its place, [busy] it is thinking; [said]: its last words. */
class Dj(val on: Boolean, val paused: Boolean, val busy: Boolean, val title: String, val said: String)

/** A song waiting in the queue. */
class Waiting(val id: String, val title: String, val artist: String)

/** What a player plays now. */
class NowPlaying(
    val playing: Boolean,
    val title: String,
    val artist: String,
    val album: String,
    val uri: String?,
    val albumItem: MusicItem?,
    val picture: String?,
    val duration: Double,
    val elapsed: Double,
    /** "FLAC · 96 kHz · 24 bit" */
    val quality: String = "",
    /** What is done to it on the way: "Bit-perfect", "To DSD256". */
    val way: String = "",
    /** The same in all its steps; null: the system does not tell. */
    val path: SignalPath? = null,
    /** Where it comes from; null: that is not known. */
    val origin: Origin? = null,
    val next: String = "",
    /** The track's peaks for the progress line, empty when they are not known. */
    val wave: FloatArray = FloatArray(0),
    /** The player has a volume of its own. */
    val volume: Boolean = true,
    /** False: stopped, only waiting where it was left. */
    val active: Boolean = true,
    /** Why the music stopped, in the system's words. */
    val trouble: String = "",
    /** When this was read, by this TV's clock. */
    val at: Long = System.currentTimeMillis(),
) {
    /** Artist and album on one line. */
    val line: String get() = listOf(artist, album).filter { it.isNotBlank() }.distinct().joinToString(" — ")

    /** Seconds into the song now, carried on from when it was read. */
    fun position(now: Long = System.currentTimeMillis()): Double {
        val s = if (playing) elapsed + (now - at).coerceAtLeast(0L) / 1000.0 else elapsed
        return if (duration > 0) s.coerceIn(0.0, duration) else s.coerceAtLeast(0.0)
    }
}

enum class MusicCommand { TOGGLE, NEXT, PREVIOUS, VOLUME_UP, VOLUME_DOWN }

/** Something to tell the listener, in these words (translated where they are shown). */
class MusicTrouble(message: String) : Exception(message)

/** The stations a music system knows, for the radio's page ([RadioPage]). Background threads only. */
interface RadioDesk {
    /** What is on the air in [town]; empty: in the town chosen last. */
    fun air(town: String): Tower
    /** The listener's favourite stations. */
    fun kept(): List<Station>
    fun keep(station: Station, on: Boolean): List<Station>

    class Found(val stations: List<Station>, /** Where the next part begins. */ val next: Int, val more: Boolean)
    /** The directory's stations, the most heard first. [country]: "HU", empty: everywhere. */
    fun search(text: String, country: String, kind: String, from: Int): Found
    /** Two-letter codes of the countries, the one with the most stations first. */
    fun countries(): List<String>
    /** Some sentences about a station, empty when nothing is known. */
    fun about(station: Station, language: String): String
    fun item(station: Station): MusicItem
    fun stop(player: String)
}

/**
 * A music system the music screen can steer: Music Assistant (through Home Assistant) or Magnus.
 * The screen is the same for both. Every call but the plain values runs on a background thread
 * and may throw; [sorry] gives the words for that.
 */
interface MusicSource {
    val system: MusicSystem

    /** Finds the system and the player to start with. A [MusicTrouble] says why it cannot be used. */
    fun connect(): MusicPlayer?

    /** The home tab's rows. */
    fun home(): List<MusicSection>

    /** A tab of the library ("playlist", "album", "artist", "radio"), from item [offset] on. */
    fun list(type: String, offset: Int): MusicSection

    /** The ways the albums can be put in order: the system's word for it and its name; empty: only the system's own. */
    val albumOrders: List<Pair<String, String>> get() = emptyList()
    /** The albums' genres, the largest first; empty when the system cannot pick by them. */
    fun albumGenres(): List<String> = emptyList()
    /** As [list] of the albums, of one genre ("": all) and in one of [albumOrders]. */
    fun albumList(genre: String, order: String, offset: Int): MusicSection = list("album", offset)

    /** The system can tell of every album its genre and year: the whole library can be drawn (see [DiscoverPage]). */
    val hasMap: Boolean get() = false
    fun map(): LibraryMap = LibraryMap(emptyList(), emptyList())
    fun itemOf(album: MapAlbum): MusicItem = MusicItem("", "album", album.title, album.artist, null)

    /** The system's radio with its scale; null: its stations are only covers in the library. */
    val radio: RadioDesk? get() = null

    fun search(text: String): List<MusicSection>
    fun songs(item: MusicItem, player: String): Songs
    fun albums(artist: MusicItem, player: String): List<MusicItem>

    fun players(): List<MusicPlayer>
    /** The player chosen on this TV: kept for the next time and for the home screen's card. */
    fun choose(player: MusicPlayer)
    fun transfer(from: String, to: String)

    /** [enqueue]: "replace", "next" or "add"; [radio]: more like it, on and on. */
    fun play(player: String, item: MusicItem, enqueue: String, radio: Boolean, shuffle: Boolean?)
    /** The whole album or playlist, beginning with [song], its [index]th. */
    fun playFrom(player: String, from: MusicItem, song: Song, index: Int)
    fun command(player: String, command: MusicCommand, playing: Boolean)

    /** Null: nothing there. */
    fun now(player: String): NowPlaying?

    /** The system measured how loud its songs are along their time (see [hu.otthon.launcher.core.Levels]). */
    val hasLevels: Boolean get() = false
    fun levels(uri: String): String = ""

    /** The system can show and jump about in what comes next. */
    val hasQueue: Boolean get() = false
    fun queue(player: String): List<Waiting> = emptyList()
    fun jump(player: String, to: Waiting) {}

    /** To this second of the song that plays. */
    fun seek(player: String, second: Double)

    /** Songs can be marked as favourites here. */
    val hasFavourites: Boolean get() = false
    /** It has a page of favourites, and of what was heard on every device ([marked]); albums can be favourites too. */
    val hasMarks: Boolean get() = false
    fun marked(): List<MusicSection> = emptyList()
    /** The addresses of the favourite songs (and albums, with [hasMarks]). */
    fun favourites(): Set<String> = emptySet()
    fun favourite(uri: String, on: Boolean) {}

    /** Music can be asked for in one's own words ("quiet piano for the evening"). */
    val hasWish: Boolean get() = false
    /** The songs chosen for a wish, with the name of the choice; [language]: "hu", "en". */
    fun wish(text: String, language: String): MusicSection = throw MusicTrouble("This did not work.")
    /** Plays these songs one after the other, from the [index]th. */
    fun playSongs(player: String, songs: List<MusicItem>, index: Int) {}

    /** Its AI DJ at this player; null: it has none. */
    fun dj(player: String): Dj? = null
    /** Tells the DJ what should come; it answers by itself after a while. [language]: "hu", "en". */
    fun djSay(player: String, text: String, language: String) {}
    fun djEnd(player: String) {}
    /** Goes on where it was when other music came. */
    fun djBack(player: String) {}

    /** A cover or an artist's picture, also from the internet, about [width] pixels wide. */
    fun bitmap(url: String, width: Int, readMs: Int = 10_000): Bitmap?

    fun sorry(e: Exception?): String = (e as? MusicTrouble)?.message ?: "${system.title} did not answer."
}

/** The music systems, and which of them this TV's music screen steers. */
enum class MusicSystem(val key: String, val title: String) {
    ASSISTANT("ma", "Music Assistant"),
    MAGNUS("magnus", "Magnus");

    fun source(ctx: Context, cfg: Config): MusicSource? = when (this) {
        ASSISTANT -> cfg.client()?.let { MaSource(ctx.applicationContext, it, cfg) }
        MAGNUS -> MagnusServer.client(ctx)?.let { MagnusSource(ctx.applicationContext, it) }
    }

    companion object {
        private const val PREF = "music_system"

        /** Those that are set up here. (Music Assistant counts until it was looked for and not found.) */
        fun available(ctx: Context, cfg: Config): List<MusicSystem> = listOfNotNull(
            ASSISTANT.takeIf { cfg.haEnabled && Prefs.of(ctx).getBoolean("ma_present", true) },
            MAGNUS.takeIf { MagnusServer.paired(ctx) },
        )

        /** The chosen one while it is there, else the one that is. */
        fun current(ctx: Context, cfg: Config): MusicSystem? {
            val there = available(ctx, cfg)
            val chosen = Prefs.of(ctx).getString(PREF, null)
            return there.firstOrNull { it.key == chosen } ?: there.firstOrNull()
        }

        fun choose(ctx: Context, system: MusicSystem) = Prefs.of(ctx).edit().putString(PREF, system.key).apply()
    }
}
