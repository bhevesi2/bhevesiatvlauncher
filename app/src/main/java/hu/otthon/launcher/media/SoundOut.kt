package hu.otthon.launcher.media

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import hu.otthon.launcher.base.Prefs

/**
 * Where the built-in player's Dolby and DTS sound is turned into plain sound (Settings › Library).
 *
 * Passed on as it is (bitstream), the sound is unpacked by what plays it: right for an amplifier
 * or soundbar on HDMI (e)ARC that says it knows the kind. Anything else (the TV's own speakers,
 * the optical output to a DAC, which carries no TrueHD and wants plain sound anyway) gets it
 * decoded here, by the TV's decoders or the player's own (FFmpeg: TrueHD, DTS, DTS-HD, Dolby):
 * in good quality (without Atmos' height), and the player keeps the picture and the sound together itself. The TV's sound chip
 * handed TrueHD lost the picture's pace and the sound's sync after an hour (the living room TCL,
 * 2026-12).
 */
object SoundOut {
    const val AUTO = "auto"
    const val DECODE = "decode"
    const val PASS = "pass"
    private const val PREF = "sound_out"

    val NAMES = listOf(
        AUTO to "Automatic",
        DECODE to "Always decoded on the TV",
        PASS to "Always passed on",
    )

    fun mode(ctx: Context): String = Prefs.of(ctx).getString(PREF, AUTO)?.takeIf { m -> NAMES.any { it.first == m } } ?: AUTO
    fun setMode(ctx: Context, mode: String) = Prefs.of(ctx).edit().putString(PREF, mode).commit()
    fun name(mode: String) = NAMES.firstOrNull { it.first == mode }?.second ?: "Automatic"

    private val HDMI = setOf(AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, 29 /* TYPE_HDMI_EARC */)

    /**
     * The HDMI output the film's sound goes to (an amplifier on (e)ARC, or the TV behind a box),
     * or null (the TV's speakers, optical, headphones…).
     */
    /** Several channels reach their own speakers: an amplifier on HDMI, and the sound goes there. */
    fun manyChannels(ctx: Context) = routedType(ctx) != AudioDeviceInfo.TYPE_LINE_DIGITAL && receiver(ctx) != null

    fun receiver(ctx: Context): AudioDeviceInfo? = try {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (Build.VERSION.SDK_INT >= 33) {
            val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()
            am.getAudioDevicesForAttributes(attrs).firstOrNull()?.let { routed ->
                am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type == routed.type && it.type in HDMI }
            }
        } else {
            // no way to ask where it goes: an amplifier on (e)ARC takes the sound when there is one
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_HDMI_ARC || it.type == 29 }
                ?: am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_HDMI }
                    ?.takeIf { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).none { d -> d.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER } }
        }
    } catch (e: Exception) { null }

    /** The kind of output the film's sound is routed to now (Android 13+), or null when it can't be told. */
    private fun routedType(ctx: Context): Int? = try {
        if (Build.VERSION.SDK_INT < 33) null else {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()
            am.getAudioDevicesForAttributes(attrs).firstOrNull()?.type
        }
    } catch (e: Exception) { null }

    /** Passed on as it is ([why] says where), or decoded here. */
    data class Choice(val passOn: Boolean, val why: String)

    fun choose(ctx: Context): Choice = when (mode(ctx)) {
        PASS -> Choice(true, "passed on (chosen)")
        DECODE -> Choice(false, "decoded here (chosen)")
        // the optical output (to a DAC such as the living room's Holo): plain sound, always
        else -> if (routedType(ctx) == AudioDeviceInfo.TYPE_LINE_DIGITAL) Choice(false, "decoded here (optical)") else receiver(ctx).let { r ->
            if (r != null) Choice(true, "passed on to HDMI ${r.type} ${r.productName}")
            else Choice(false, "decoded here (no amplifier on HDMI)")
        }
    }
}
