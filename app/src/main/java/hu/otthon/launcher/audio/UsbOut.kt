package hu.otthon.launcher.audio

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import android.annotation.TargetApi
import hu.otthon.launcher.core.Pcm

/**
 * Bit-perfect playback to a USB DAC, as Android 14 offers it: the system mixer is set to pass
 * this player's samples through untouched (no resampling, no volume, no other sounds mixed in),
 * in a format the DAC takes. Only where the TV's audio system supports it.
 */
object UsbOut {
    val MUSIC: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    /** The USB DAC, if one is plugged in. */
    fun device(am: AudioManager): AudioDeviceInfo? = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        .firstOrNull { it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }

    fun layout(encoding: Int): Pcm.Out? = when (encoding) {
        AudioFormat.ENCODING_PCM_16BIT -> Pcm.Out.I16
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> Pcm.Out.I24
        AudioFormat.ENCODING_PCM_32BIT -> Pcm.Out.I32
        AudioFormat.ENCODING_PCM_FLOAT -> Pcm.Out.F32
        else -> null
    }

    /** The bit-perfect formats the DAC takes, as "44.1, 48, 96 kHz · 16/24/32 bit"; null when there are none. */
    fun describe(am: AudioManager, dac: AudioDeviceInfo): String? {
        if (Build.VERSION.SDK_INT < 34) return null
        val list = try { perfect(am, dac) } catch (e: Exception) { emptyList() }
        if (list.isEmpty()) return null
        val rates = list.map { it.format.sampleRate }.distinct().sorted()
            .joinToString(", ") { if (it % 1000 == 0) "${it / 1000}" else "%.1f".format(it / 1000.0) }
        val bits = list.mapNotNull { layout(it.format.encoding) }.map { if (it == Pcm.Out.F32) "float" else "${it.bits}" }.distinct()
        return "$rates kHz · ${bits.joinToString("/")} bit"
    }

    @TargetApi(34)
    private fun perfect(am: AudioManager, dac: AudioDeviceInfo): List<AudioMixerAttributes> =
        am.getSupportedMixerAttributes(dac).filter { it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT }

    /**
     * Sets the mixer to bit-perfect for [rate]/[channels]/[bits] and returns the format the track
     * must have (null when the DAC or the TV cannot do it). Mono may go out as stereo, the same
     * samples on both sides.
     */
    @TargetApi(34)
    fun open(am: AudioManager, dac: AudioDeviceInfo, rate: Int, channels: Int, bits: Int): AudioFormat? {
        val fits = perfect(am, dac).filter { it.format.sampleRate == rate }
        val same = fits.filter { it.format.channelCount == channels }
        val usable = same.ifEmpty { if (channels == 1) fits.filter { it.format.channelCount == 2 } else emptyList() }
        val layouts = usable.mapNotNull { a -> layout(a.format.encoding)?.let { it to a } }.toMap()
        val out = Pcm.choose(bits, layouts.keys) ?: return null
        if (!Pcm.exact(out, bits)) return null
        val chosen = layouts[out] ?: return null
        return if (am.setPreferredMixerAttributes(MUSIC, dac, chosen)) chosen.format else null
    }

    fun close(am: AudioManager, dac: AudioDeviceInfo?) {
        if (Build.VERSION.SDK_INT < 34 || dac == null) return
        try { am.clearPreferredMixerAttributes(MUSIC, dac) } catch (e: Exception) { }
    }
}
