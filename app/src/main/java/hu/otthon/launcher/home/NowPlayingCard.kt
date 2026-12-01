package hu.otthon.launcher.home

import android.content.Intent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.time.OffsetDateTime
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
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.R
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.rounded

/** The now playing card: what plays where (Music Assistant, a media player), its cover and progress, play and pause. */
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
            npCard = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(9f), dp(9f), dp(11f), dp(9f))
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
                    Glow.move(v, f, 1.04f)
                }
                setOnClickListener { togglePlay() }
                setOnLongClickListener {
                    val shown = npShown
                    if (cfg.nowPlaying == null || (shown != null && shown != cfg.nowPlaying && shown in ownMa)) {
                        // Music Assistant: straight to its Now playing page, on the player the card shows
                        if (shown != null) Prefs.of(h).edit().putString("ma_player", shown).apply()
                        startActivity(Intent(h, MaActivity::class.java).putExtra("now", true))
                        overridePendingTransition(0, 0)
                        awayOnOwnScreen = true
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
            npCard.addView(npCover, LinearLayout.LayoutParams(dp(48f), dp(48f)))
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(11f), 0, dp(11f), 0) }
            npLabel = label("", 10f, C.TEXT3)
            npTitle = label("", 14f, C.TEXT, bold = true).apply { maxLines = 1; setPadding(0, dp(2f), 0, 0) }
            npArtist = label("", 11f, C.TEXT2).apply { maxLines = 1; setPadding(0, dp(1f), 0, 0) }
            col.addView(npLabel); col.addView(npTitle); col.addView(npArtist)
            npProgressTrack = FrameLayout(this).apply { background = rounded(0x2EFFFFFF, dp(1f).toFloat()) }
            npProgress = View(this).apply { background = rounded(C.TEXT, dp(1f).toFloat()) }
            npProgressTrack.addView(npProgress, FrameLayout.LayoutParams(0, dp(2f)))
            col.addView(npProgressTrack, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2f)).apply { topMargin = dp(6f) })
            npCard.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            npButton = ImageView(this).apply {
                // only shows the state now: the whole card is the button
                setImageResource(R.drawable.ic_pause)
                setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
                isFocusable = false
                background = rounded(0x33FFFFFF, dp(16f).toFloat())
                setColorFilter(C.TEXT)
            }
            npCard.addView(npButton, LinearLayout.LayoutParams(dp(32f), dp(32f)))
    }
    }

    fun paintNowPlaying(f: Boolean) {
        with(h) {
            npCard.background = if (f) Glow.lit(npCard, dp(Look.R_TILE).toFloat()) else Look.surface(this, dp(Look.R_TILE).toFloat())
            val dark = f && !Glow.glows(npCard)
            npLabel.setTextColor(if (dark) C.DARK2 else C.TEXT3)
            npTitle.setTextColor(if (dark) C.DARK else C.TEXT)
            npArtist.setTextColor(if (dark) C.DARK2 else C.TEXT2)
            npProgress.background = rounded(if (dark) C.DARK else C.TEXT, dp(1f).toFloat())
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

    fun refreshNowPlaying() = guard { refreshNowPlayingUnguarded() }

    private fun refreshNowPlayingUnguarded() {
        with(h) {
            val client = ha ?: return
            if (h.kidsCtl.kidsOn || !cfg.haEnabled) return
            val base = npEntity()
            Bg.run({
                val now = System.currentTimeMillis()
                if (now - ownMaAt > 600_000L) { ownMa = findOwnMa(client); ownMaAt = now }
                // music played on this TV shows too, whichever player the card is set to
                val wanted = (listOfNotNull(base) + ownMa).distinct()
                var failed = 0
                val states = wanted.mapNotNull { e -> try { e to client.state(e) } catch (x: Exception) { failed++; null } }
                // Home Assistant not answering at all: no answer (the card stays as it is), not "nothing plays"
                if (wanted.isNotEmpty() && failed == wanted.size) throw java.io.IOException("no answer")
                // in a list of one: an empty answer (nothing to show) is told apart from no answer (Home Assistant away)
                listOf(states.firstOrNull { it.second.optString("state") == "playing" }
                    ?: states.firstOrNull { it.second.optString("state") == "paused" && it.first == base }
                    ?: states.firstOrNull { it.first == base })
            }) { answer ->
                if (answer == null || !resumed) return@run
                val picked = answer[0]
                if (picked == null) {
                    // nothing to follow any more (this TV's player stopped and none is set): no card
                    npShown = null
                    if (npCard.hasFocus()) h.focusMem.focusHome()
                    npCard.visibility = View.GONE
                    return@run
                }
                npShown = picked.first
                val s = picked.second
                val state = s.optString("state")
                val a = s.optJSONObject("attributes")
                val active = (state == "playing" || state == "paused") && a != null
                if (!active) {
                    // nothing playing: no card. The Music panel is then reached from Settings › Home screen.
                    if (npCard.hasFocus()) h.focusMem.focusHome()
                    npCard.visibility = View.GONE
                    return@run
                }
                npCard.visibility = View.VISIBLE
                npLabel.text = if (cfg.nowPlaying != null && npShown == cfg.nowPlaying) cfg.nowPlayingLabel
                    else "Now playing · " + s.optJSONObject("attributes")?.optString("friendly_name", "").orEmpty().trim()
                npTitle.text = a!!.optString("media_title", "")
                val artist = a.optString("media_artist", "")
                val album = a.optString("media_album_name", "")
                npArtist.text = listOf(artist, album).filter { it.isNotBlank() }.joinToString(" — ")
                npButton.setImageResource(if (state == "playing") R.drawable.ic_pause else R.drawable.ic_play)
                val dur = a.optDouble("media_duration", 0.0)
                var pos = a.optDouble("media_position", 0.0)
                val upd = a.optString("media_position_updated_at", "")
                if (state == "playing" && upd.isNotBlank()) {
                    try {
                        pos += (System.currentTimeMillis() - OffsetDateTime.parse(upd).toInstant().toEpochMilli()) / 1000.0
                    } catch (e: Exception) { }
                }
                val frac = if (dur > 0) (pos / dur).coerceIn(0.0, 1.0) else 0.0
                npProgressTrack.post {
                    npProgress.layoutParams = npProgress.layoutParams.apply { width = (npProgressTrack.width * frac).toInt() }
                }
                val pic = a.optString("entity_picture", "")
                if (pic.isNotBlank() && pic != npPicture) {
                    npPicture = pic
                    // a cover of a few thousand pixels for a 48 dp square: made small as it is read
                    val size = dp(96f)
                    Bg.run({ client.bitmap(pic, size) }) { b ->
                        if (npPicture != pic) return@run          // a newer song's cover is on its way
                        if (b != null) npCover.setImageBitmap(b) else npPicture = null   // tried again next time
                    }
                } else if (pic.isBlank()) {
                    npPicture = null
                    npCover.setImageResource(R.drawable.ic_disc)
                    npCover.setPadding(dp(12f), dp(12f), dp(12f), dp(12f))
                }
                if (pic.isNotBlank()) npCover.setPadding(0, 0, 0, 0)
            }
    }
    }

    fun togglePlay() {
        with(h) {
            val client = ha ?: return
            val entity = npShown ?: npEntity() ?: return
            Bg.run({ client.call("media_player", "media_play_pause", entity) }) {
                Bg.main.postDelayed({ refreshNowPlaying() }, 600)
            }
    }
    }
}
