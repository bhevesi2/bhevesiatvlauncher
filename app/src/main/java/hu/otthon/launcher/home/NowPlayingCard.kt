package hu.otthon.launcher.home

import android.content.Intent
import android.graphics.Bitmap
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.IOException
import java.time.OffsetDateTime
import org.json.JSONObject
import hu.otthon.launcher.apps.Apps
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.Glow
import hu.otthon.launcher.base.Guard
import hu.otthon.launcher.ha.HaApi
import hu.otthon.launcher.HomeActivity
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.MaActivity
import hu.otthon.launcher.MusicActivity
import hu.otthon.launcher.music.MagnusServer
import hu.otthon.launcher.music.MagnusSource
import hu.otthon.launcher.music.MusicCommand
import hu.otthon.launcher.music.MusicSystem
import hu.otthon.launcher.music.NowPlaying
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.R
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.rounded

/** The now playing card: what plays where (Magnus, Music Assistant, a media player), its cover and progress, play and pause. Closed it is the cover ([OpeningCard]). */
class NowPlayingCard(h: HomeActivity) : HomePart(h) {
    internal var npPicture: String? = null

    fun buildNowPlaying() {
        if (!Guard.run(part) { buildNowPlayingUnguarded() }) standIns()
    }

    /** The card could not be built: empty stand-ins in its place, out of sight; the home screen works on without it. */
    private fun standIns() {
        with(h) {
            npCard = LinearLayout(this).apply { visibility = View.GONE }
            npCover = ImageView(this)
            npLabel = TextView(this)
            npTitle = TextView(this)
            npArtist = TextView(this)
            npProgressTrack = FrameLayout(this)
            npProgress = View(this)
            npButton = ImageView(this)
        }
    }

    private fun buildNowPlayingUnguarded() {
        with(h) {
            val card = OpeningCard(this)
            npCard = card.apply {
                background = Look.surface(h, dp(Look.R_TILE).toFloat())
                visibility = View.GONE
                // OK plays or pauses; holding OK opens the Music panel with every zone
                isFocusable = true
                isClickable = true
                isLongClickable = true
                contentDescription = "Play / pause. Hold for music zones"
                Glow.on(this, dp(Look.R_TILE).toFloat())
                setOnFocusChangeListener { v, f ->
                    paintNowPlaying(f)
                    Look.grow(v, f, 1.04f)
                    card.open(f)
                }
                setOnClickListener { togglePlay() }
                setOnLongClickListener {
                    val shown = npShown
                    if (npMagnus != null) openMusic(MusicSystem.MAGNUS)
                    else if (cfg.nowPlaying == null || (shown != null && shown != cfg.nowPlaying && shown in ownMa)) {
                        // Music Assistant: straight to its Now playing page, on the player the card shows
                        if (shown != null) Prefs.of(h).edit().putString("ma_player", shown).apply()
                        openMusic(MusicSystem.ASSISTANT)
                    } else open(MusicActivity::class.java)
                    true
                }
            }
            npCover = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = rounded(0xFF3C3489.toInt(), dp(5f).toFloat())
                clipToOutline = true
                outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            }
            val details = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(11f), 0, dp(11f), 0) }
            npLabel = label("", 10f, C.TEXT3)
            npTitle = label("", 14f, C.TEXT, bold = true).apply { maxLines = 1; setPadding(0, dp(2f), 0, 0) }
            npArtist = label("", 11f, C.TEXT2).apply { maxLines = 1; setPadding(0, dp(1f), 0, 0) }
            col.addView(npLabel); col.addView(npTitle); col.addView(npArtist)
            npProgressTrack = FrameLayout(this).apply { background = rounded(0x2EFFFFFF, dp(1f).toFloat()) }
            npProgress = View(this).apply { background = rounded(C.ACCENT, dp(1f).toFloat()) }
            npProgressTrack.addView(npProgress, FrameLayout.LayoutParams(0, dp(2f)))
            col.addView(npProgressTrack, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2f)).apply { topMargin = dp(6f) })
            details.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            npButton = ImageView(this).apply {
                // only shows the state now: the whole card is the button
                setImageResource(R.drawable.ic_pause)
                setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
                isFocusable = false
                background = rounded(0x33FFFFFF, dp(16f).toFloat())
                setColorFilter(C.TEXT)
            }
            details.addView(npButton, LinearLayout.LayoutParams(dp(32f), dp(32f)))
            card.fill(npCover, 54f, 54f, details)
    }
    }

    /** The Now playing page of the music system whose song the card shows. */
    private fun openMusic(system: MusicSystem) {
        with(h) {
            startActivity(Intent(h, MaActivity::class.java).putExtra("now", true).putExtra("system", system.key))
            overridePendingTransition(0, 0)
            awayOnOwnScreen = true
        }
    }

    fun paintNowPlaying(f: Boolean) {
        with(h) {
            npCard.background = if (f) Glow.lit(dp(Look.R_TILE).toFloat()) else Look.surface(this, dp(Look.R_TILE).toFloat())
            val dark = f
            npLabel.setTextColor(if (dark) C.DARK2 else C.TEXT3)
            npTitle.setTextColor(if (dark) C.DARK else C.TEXT)
            npArtist.setTextColor(if (dark) C.DARK2 else C.TEXT2)
            npProgress.background = rounded(if (dark) C.DARK else C.ACCENT, dp(1f).toFloat())
            npButton.background = rounded(if (dark) 0x26141413 else 0x33FFFFFF, dp(16f).toFloat())
            npButton.setColorFilter(if (dark) C.DARK else C.TEXT)
    }
    }

    /**
     * The player on the now-playing card: the one chosen in the settings (a Roon zone), or else
     * the Music Assistant player last used on this TV's Music screen.
     */
    fun npEntity(): String? {
        with(h) {
            if (h.kidsCtl.kidsOn) return null
            cfg.nowPlaying?.let { return it }
            val p = Prefs.of(this)
            return if (p.getBoolean("ma_present", true)) p.getString("ma_player", null) else null
    }
    }

    /** The player the card shows (the set one, or this TV's own Music Assistant player). */
    @Volatile internal var npShown: String? = null

    /** This TV's own Music Assistant players: by its address in the entity id, or in its room. */
    @Volatile internal var ownMa: List<String> = emptyList()

    @Volatile internal var ownMaAt = 0L

    /** Background thread. */
    fun findOwnMa(client: HaApi): List<String> {
        with(h) {
            val ip = Apps.localIp()?.replace('.', '_') ?: ""
            val adb = cfg.adbEntity ?: ""
            val t = "{% set ma = integration_entities('music_assistant') | select('match', 'media_player') | list %}" +
                "{% set a = area_id('$adb') if '$adb' else none %}" +
                "{% set byIp = (ma | select('search', '$ip') | list) if '$ip' else [] %}" +
                "{% set byRoom = (ma | select('in', area_entities(a)) | list) if a else [] %}" +
                "{{ (byIp + byRoom) | unique | list | tojson }}"
            return try {
                val arr = org.json.JSONArray(client.template(t).trim())
                (0 until arr.length()).map { arr.getString(it) }
            } catch (e: Exception) { emptyList() }
    }
    }

    /** What Magnus plays, when the card shows that and not a player of Home Assistant. */
    @Volatile internal var npMagnus: NowPlaying? = null

    /** Looks in a row at the Magnus server that got no answer. */
    @Volatile private var silent = 0

    /** There is something for the card to show. */
    fun shows(): Boolean = npMagnus != null || (h.cfg.haEnabled && npShown != null)

    /** What the card shows, wherever it comes from. */
    private class Shown(val label: String, val title: String, val line: String, val playing: Boolean, val progress: Double, val picture: String?, val load: (String, Int) -> Bitmap?)

    /** What was found: something of Magnus's, or a player of Home Assistant, or nothing. */
    private class Found(val magnus: NowPlaying?, val source: MagnusSource?, val player: Pair<String, JSONObject>?)

    fun refreshNowPlaying() = guard { refreshNowPlayingUnguarded() }

    private fun refreshNowPlayingUnguarded() {
        with(h) {
            if (h.kidsCtl.kidsOn) return
            val magnus = if (MusicSystem.current(this, cfg) == MusicSystem.MAGNUS) MusicSystem.MAGNUS.source(this, cfg) as? MagnusSource else null
            val client = if (cfg.haEnabled) ha else null
            if (magnus == null) npMagnus = null
            if (magnus == null && client == null) return
            val base = npEntity()
            val zone = MagnusServer.zone(this)
            Bg.run({
                val own = magnus?.let { ofMagnus(it, zone) }
                if (own?.playing == true) return@run Found(own, magnus, null)
                val player = try {
                    client?.let { ofHome(it, base) }
                } catch (e: IOException) {
                    // Home Assistant is away: what Magnus says still counts
                    if (magnus == null) throw e else null
                }
                // something that plays comes before something that only waits
                if (own != null && player?.second?.optString("state") != "playing") Found(own, magnus, null) else Found(null, magnus, player)
            }) { found ->
                if (found == null || !resumed) return@run
                npMagnus = found.magnus
                npShown = found.player?.first
                val shown = if (found.magnus != null && found.source != null) shown(found.magnus, found.source) else if (client != null) found.player?.let { shown(it, client) } else null
                if (shown == null) {
                    // nothing plays: no card. The Music panel is then reached from Settings › Home screen.
                    if (npCard.hasFocus()) h.focusMem.focusHome()
                    npCard.visibility = View.GONE
                } else show(shown)
            }
    }
    }

    /** Background thread. What Magnus plays or has paused; one lost answer or two change nothing. */
    private fun ofMagnus(source: MagnusSource, zone: String): NowPlaying? = try {
        source.now(zone, whole = false)?.takeIf { it.active }.also { silent = 0 }
    } catch (e: Exception) {
        if (++silent < 3) npMagnus else null
    }

    /** Background thread. The player of Home Assistant to show; [IOException] when it does not answer at all. */
    private fun ofHome(client: HaApi, base: String?): Pair<String, JSONObject>? {
        val now = System.currentTimeMillis()
        if (now - ownMaAt > 600_000L) { ownMa = findOwnMa(client); ownMaAt = now }
        // music played on this TV shows too, whichever player the card is set to
        val wanted = (listOfNotNull(base) + ownMa).distinct()
        var failed = 0
        val states = wanted.mapNotNull { e -> try { e to client.state(e) } catch (x: Exception) { failed++; null } }
        // no answer at all (the card stays as it is) is not "nothing plays"
        if (wanted.isNotEmpty() && failed == wanted.size) throw IOException("no answer")
        return states.firstOrNull { it.second.optString("state") == "playing" }
            ?: states.firstOrNull { it.second.optString("state") == "paused" && it.first == base }
            ?: states.firstOrNull { it.first == base }
    }

    private fun shown(n: NowPlaying, source: MagnusSource): Shown = Shown(
        "Now playing · " + MagnusServer.zoneName(h), n.title, n.line, n.playing,
        if (n.duration > 0) n.position() / n.duration else 0.0, n.picture) { url, width -> source.bitmap(url, width) }

    /** Null: it neither plays nor waits. */
    private fun shown(player: Pair<String, JSONObject>, client: HaApi): Shown? {
        val s = player.second
        val state = s.optString("state")
        val a = s.optJSONObject("attributes") ?: return null
        if (state != "playing" && state != "paused") return null
        val dur = a.optDouble("media_duration", 0.0)
        var pos = a.optDouble("media_position", 0.0)
        val upd = a.optString("media_position_updated_at", "")
        if (state == "playing" && upd.isNotBlank()) {
            try {
                pos += (System.currentTimeMillis() - OffsetDateTime.parse(upd).toInstant().toEpochMilli()) / 1000.0
            } catch (e: Exception) { }
        }
        return Shown(
            if (h.cfg.nowPlaying != null && player.first == h.cfg.nowPlaying) h.cfg.nowPlayingLabel
            else "Now playing · " + a.optString("friendly_name", "").trim(),
            a.optString("media_title", ""),
            listOf(a.optString("media_artist", ""), a.optString("media_album_name", "")).filter { it.isNotBlank() }.joinToString(" — "),
            state == "playing", if (dur > 0) pos / dur else 0.0, a.optString("entity_picture", "").ifBlank { null }) { url, width -> client.bitmap(url, width) }
    }

    private fun show(s: Shown) {
        with(h) {
            npCard.visibility = View.VISIBLE
            npLabel.text = s.label
            npTitle.text = s.title
            npArtist.text = s.line
            npButton.setImageResource(if (s.playing) R.drawable.ic_pause else R.drawable.ic_play)
            val frac = s.progress.coerceIn(0.0, 1.0)
            npProgressTrack.post {
                npProgress.layoutParams = npProgress.layoutParams.apply { width = (npProgressTrack.width * frac).toInt() }
            }
            val pic = s.picture
            if (pic != null && pic != npPicture) {
                npPicture = pic
                // a cover of a few thousand pixels for a 48 dp square: made small as it is read
                val size = dp(96f)
                Bg.run({ s.load(pic, size) }) { b ->
                    if (npPicture != pic) return@run          // a newer song's cover is on its way
                    if (b != null) npCover.setImageBitmap(b) else npPicture = null   // tried again next time
                }
            } else if (pic == null) {
                npPicture = null
                npCover.setImageResource(R.drawable.ic_disc)
                npCover.setPadding(dp(12f), dp(12f), dp(12f), dp(12f))
            }
            if (pic != null) npCover.setPadding(0, 0, 0, 0)
    }
    }

    fun togglePlay() {
        with(h) {
            val own = npMagnus
            if (own != null) {
                val magnus = MusicSystem.MAGNUS.source(this, cfg) ?: return
                val zone = MagnusServer.zone(this)
                Bg.run({ magnus.command(zone, MusicCommand.TOGGLE, own.playing) }) {
                    Bg.main.postDelayed({ refreshNowPlaying() }, 600)
                }
                return
            }
            val client = ha ?: return
            val entity = npShown ?: npEntity() ?: return
            Bg.run({ client.call("media_player", "media_play_pause", entity) }) {
                Bg.main.postDelayed({ refreshNowPlaying() }, 600)
            }
    }
    }
}
