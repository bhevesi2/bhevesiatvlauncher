package hu.otthon.launcher.media

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.nio.ByteOrder
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.core.Loudness

/**
 * Volume levelling between films (Settings › Library, ▲ in the player): every film brought to
 * the same loudness, measured as broadcasting does it ([Loudness]).
 *
 * How loud a film is comes from two places, kept per file on the TV (a table of the library's
 * database): the background run listens to a few short parts of each film before it is played
 * ("sampled", the same rules as the pictures from frames: home network, never while something
 * plays, a limited read per film), and the player measures what it plays ("played", the more
 * exact one, kept after five minutes of a film). A film measured neither way is levelled as it
 * plays, slowly following what is heard.
 */
object Levelling {
    private const val PREF = "volume_levelling"
    /** How much of a film the background may read for its level (its sound is interleaved with the picture). */
    const val BUDGET = 96L shl 20

    fun mode(ctx: Context): String = Prefs.of(ctx).getString(PREF, Loudness.OFF)?.takeIf { it in Loudness.MODES } ?: Loudness.OFF
    fun setMode(ctx: Context, mode: String) = Prefs.of(ctx).edit().putString(PREF, mode).commit()
    fun on(ctx: Context) = mode(ctx) != Loudness.OFF

    /** The choices with their names, as the settings and the player show them. */
    val NAMES = listOf(
        Loudness.OFF to "Off",
        Loudness.FILMS to "Between films",
        Loudness.NIGHT to "Between films + night mode",
    )

    fun name(mode: String) = NAMES.firstOrNull { it.first == mode }?.second ?: "Off"

    // ---------- what is known ----------

    @Volatile private var tableMade = false

    private fun db(ctx: Context) = MediaLib.Db.of(ctx).writableDatabase.also {
        if (!tableMade) {
            it.execSQL("CREATE TABLE IF NOT EXISTS loudness (source TEXT NOT NULL, path TEXT NOT NULL, lufs REAL, how TEXT NOT NULL, at INTEGER NOT NULL, PRIMARY KEY (source, path))")
            tableMade = true
        }
    }

    /** A file's loudness (LUFS) and how it was found; lufs null: it could not be measured. */
    data class Known(val lufs: Double?, val how: String)

    fun get(ctx: Context, source: String, path: String): Known? = try {
        db(ctx).rawQuery("SELECT lufs, how FROM loudness WHERE source = ? AND path = ?", arrayOf(source, path)).use { c ->
            if (c.moveToFirst()) Known(if (c.isNull(0)) null else c.getDouble(0), c.getString(1)) else null
        }
    } catch (e: Exception) { null }

    fun put(ctx: Context, source: String, path: String, lufs: Double?, how: String) {
        try {
            db(ctx).execSQL("INSERT OR REPLACE INTO loudness (source, path, lufs, how, at) VALUES (?, ?, ?, ?, ?)",
                arrayOf<Any?>(source, path, lufs, how, System.currentTimeMillis()))
        } catch (e: Exception) { }
    }

    /** The gain (dB) for a file, when its level is known. */
    fun gainFor(ctx: Context, source: String, path: String): Double? = get(ctx, source, path)?.lufs?.let { Loudness.gainDb(it) }

    /** What the player measured: kept when it heard enough (five minutes), over a background sample. */
    fun played(ctx: Context, source: String, path: String, lufs: Double?, seconds: Double) {
        if (lufs == null || seconds < 300.0) return
        put(ctx, source, path, lufs, "played")
    }

    /** For the TV's state in Home Assistant. */
    fun status(ctx: Context): String {
        if (!on(ctx)) return "off"
        return try {
            db(ctx).rawQuery("SELECT how, lufs IS NULL, COUNT(*) FROM loudness GROUP BY how, lufs IS NULL", null).use { c ->
                val parts = ArrayList<String>()
                while (c.moveToNext()) parts.add("${c.getInt(2)} ${c.getString(0)}" + if (c.getInt(1) == 1) " (unmeasurable)" else "")
                mode(ctx) + ": " + parts.ifEmpty { listOf("none measured yet") }.joinToString(", ")
            }
        } catch (e: Exception) { mode(ctx) }
    }

    // ---------- measured in the background ----------

    @Volatile var pending = false
        private set

    /**
     * Listens to the films not measured yet, newest first, for at most [budgetMs]; stops as soon
     * as something plays. Returns how many were measured. Background thread.
     */
    fun measureSome(ctx: Context, budgetMs: Long = 4 * 60_000L): Int {
        if (!on(ctx)) { pending = false; return 0 }
        val until = System.currentTimeMillis() + budgetMs
        var done = 0
        var cut = false
        Frames.stop = false
        val sources = MediaLib.sources(ctx)
        loop@ for (t in MediaLib.titles(ctx, raw = true)) {
            for (item in MediaLib.items(ctx, t)) {
                if (get(ctx, item.source, item.path) != null) continue
                if (Frames.stop || System.currentTimeMillis() > until || Frames.busy(ctx)) { cut = true; break@loop }
                val src = sources.firstOrNull { it.id == item.source } ?: continue
                val lufs = try { sampled(ctx, src, item) } catch (e: Frames.Unreachable) {
                    android.util.Log.w("OtthonMedia", "levelling: ${e.message}")
                    cut = true
                    break@loop
                } catch (e: Throwable) {
                    android.util.Log.w("OtthonMedia", "levelling: no level for ${item.path}: $e")
                    null
                }
                // a film starting cut it short: not this file's fault, measured another time
                if (Frames.stop) { cut = true; break@loop }
                put(ctx, item.source, item.path, lufs, "sampled")
                done++
            }
        }
        pending = cut
        return done
    }

    /** A few short parts of the file's first sound track, decoded by the TV, measured. null: no sound or no decoder. */
    private fun sampled(ctx: Context, src: MediaLib.Source, item: MediaLib.Item): Double? {
        val ex = MediaExtractor()
        var smb: SmbMediaSource? = null
        var codec: MediaCodec? = null
        try {
            if (src.kind == "usb") ex.setDataSource(item.path)
            else {
                val share = try { MediaLib.openShare(ctx, src) } catch (e: Exception) { throw Frames.Unreachable("can't reach ${src.host}: $e") }
                val source = try { SmbMediaSource(share, item.path, BUDGET * 2) { Frames.stop } } catch (e: Exception) {
                    share.close()
                    if (e.toString().contains("NOT_FOUND", true) || e.toString().contains("ACCESS_DENIED", true)) throw e
                    throw Frames.Unreachable("can't open the file: $e")
                }
                smb = source
                ex.setDataSource(source)
            }
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return null
            val format = ex.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            var durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            if (durationUs <= 0) durationUs = (0 until ex.trackCount).maxOfOrNull { i ->
                ex.getTrackFormat(i).let { f -> if (f.containsKey(MediaFormat.KEY_DURATION)) f.getLong(MediaFormat.KEY_DURATION) else 0L }
            } ?: 0L
            val c = try { MediaCodec.createDecoderByType(mime) } catch (e: Exception) { return null }
            codec = c
            c.configure(format, null, null, 0)
            c.start()
            ex.selectTrack(track)
            var meter: Loudness.Meter? = null
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var float = false
            var samples = FloatArray(0)
            val info = MediaCodec.BufferInfo()
            for (at in Loudness.sampleTimes(durationUs / 1000)) {
                if (Frames.stop || (smb?.read ?: 0L) > BUDGET) break
                ex.seekTo(at * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                c.flush()
                meter?.gap()
                val until = at * 1000 + Loudness.SAMPLE_MS * 1000
                var inputDone = false
                var turns = 0
                while (turns++ < 20_000 && !Frames.stop) {
                    if (!inputDone) {
                        val ii = c.dequeueInputBuffer(10_000)
                        if (ii >= 0) {
                            val buf = c.getInputBuffer(ii) ?: break
                            val n = ex.readSampleData(buf, 0)
                            val t = ex.sampleTime
                            if (n < 0 || t > until) {
                                c.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                c.queueInputBuffer(ii, 0, n, t, 0)
                                ex.advance()
                            }
                        }
                    }
                    val oi = c.dequeueOutputBuffer(info, 10_000)
                    if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val of = c.outputFormat
                        channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        float = of.containsKey(MediaFormat.KEY_PCM_ENCODING) && of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        if (meter == null || meter.rate != rate || meter.channels != channels) meter = Loudness.Meter(rate, channels)
                    } else if (oi >= 0) {
                        val ob = c.getOutputBuffer(oi)
                        if (ob != null && info.size > 0) {
                            val m = meter ?: Loudness.Meter(rate, channels).also { meter = it }
                            ob.position(info.offset)
                            ob.limit(info.offset + info.size)
                            val o = ob.slice().order(ByteOrder.nativeOrder())
                            val count = if (float) info.size / 4 else info.size / 2
                            if (samples.size < count) samples = FloatArray(count)
                            if (float) o.asFloatBuffer().get(samples, 0, count)
                            else { val sb = o.asShortBuffer(); for (k in 0 until count) samples[k] = sb.get(k) / 32768f }
                            m.feed(samples, count / channels)
                        }
                        c.releaseOutputBuffer(oi, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
            return meter?.integrated()
        } finally {
            try { codec?.stop() } catch (e: Exception) { }
            try { codec?.release() } catch (e: Exception) { }
            try { ex.release() } catch (e: Exception) { }
            smb?.let { android.util.Log.i("OtthonMedia", "level of a film: ${it.read shr 20} MB read") }
            try { smb?.close() } catch (e: Exception) { }
        }
    }
}
