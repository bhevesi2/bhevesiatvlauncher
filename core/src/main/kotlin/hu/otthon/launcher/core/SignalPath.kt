package hu.otthon.launcher.core

import org.json.JSONObject

/** The way of the sound from the file to the loudspeaker, in the same steps and words as in the Magnus apps. */
data class SignalPath(
    /** In a few words: what became of the sound. */ val verdict: String,
    val exact: Boolean,
    /** The verdict in a sentence. */ val about: String,
    val steps: List<Step>,
    /** What went wrong on the way. */ val troubles: List<String> = emptyList(),
) {
    /** [sign]: a name of an icon; "place" is the one of the player itself. */
    data class Step(val sign: String, val title: String, val text: String)

    companion object {
        /** From the server's "state"; null while nothing plays. [place]: the player's name, [streamer]: it is the server's own. */
        fun of(state: JSONObject, place: String, streamer: Boolean): SignalPath? {
            val p = state.optJSONObject("path") ?: return null
            val track = state.optJSONObject("track") ?: JSONObject()
            val live = state.optBoolean("live")
            val file = track.optString("path")
            val podcast = file.startsWith("podcast:")
            val streamed = !podcast && (file.startsWith("service:") || track.optString("service").isNotEmpty())
            val work = p.optString("work")
            val exact = p.optBoolean("exact")
            val shape = p.optJSONObject("shape")
            val hq = p.optString("engine") == "hqplayer"
            val phone = p.optBoolean("phone")
            val cast = p.optBoolean("cast")
            val up = p.optBoolean("up")
            val dsd = work.startsWith("To DSD")
            val verdict = when {
                exact -> "Bit-perfect"
                shape != null -> "Changed as you set it"
                hq -> "Played by HQPlayer"
                dsd -> "Upsampled to DSD"
                up -> "Upsampled"
                work.isNotEmpty() -> "Converted for the device"
                phone -> "Played by Android"
                cast -> "Played by the device"
                live -> "Internet radio"
                streamed -> "Streaming service"
                else -> "Not bit-perfect"
            }
            val about = when {
                exact && live -> "Nothing changes the music between the station and the DAC."
                exact && podcast -> "Nothing changes the sound between the podcast and the DAC."
                exact && streamed -> "Nothing changes the music between the streaming service and the DAC."
                exact -> "Nothing changes the music between the file and the DAC."
                shape != null -> "Volume normalization or the equalizer is on. Turn them off for bit-perfect playback."
                hq -> "HQPlayer converts the music as it is set there, before it goes to the DAC."
                phone -> "Android mixes all its sounds, so this is never bit-perfect. The best sound comes from the streamer or from a computer."
                cast -> "The device plays the music in its own way, so this is not bit-perfect for certain. The best sound comes from the streamer or from a computer."
                work.isNotEmpty() && !dsd && !up -> "The sound device does not take this file as it is, so the server converts it."
                up -> "The server raises the sample rate before the music goes to the DAC."
                dsd -> "The server turns the music into DSD before it goes to the DAC."
                live -> "The sound is as good as the station sends it. Nothing else changes it."
                podcast -> "The sound is as good as the podcast sends it. Nothing else changes it."
                streamed -> "The sound is as good as the service sends it. Nothing else changes it."
                else -> "This file is not a lossless recording, or its numbers had to be converted."
            }
            val steps = ArrayList<Step>()
            steps += when {
                live -> Step("radio", "Station", p.optString("source"))
                podcast -> Step("podcast", "Podcast", p.optString("source"))
                streamed -> Step("cloud", "Streaming service", p.optString("source"))
                else -> Step("record", "File", p.optString("source"))
            }
            steps += Step("server", "Magnus Brio on the server", workWords(work).ifEmpty { if (exact) "Unpacked, every bit unchanged" else "Unpacked" })
            if (shape != null) {
                val gain = if (shape.isNull("gain") || !shape.has("gain")) null else shape.optDouble("gain")
                val eq = shape.optString("equalizer")
                steps += Step("sliders", "Normalization and equalizer", listOfNotNull(
                    gain?.let { Lang.tr("Normalization: ${if (it > 0) "+" else ""}${number(it)} dB") }, eq.takeIf { it.isNotEmpty() }?.let { "Equalizer: $it" }).joinToString(". "))
            } else if (p.optBoolean("untouched")) steps += Step("sliders", "Normalization and equalizer", "DSD passes untouched")
            when (p.optString("pack")) {
                "opus" -> steps += Step("phone", "On the way to the phone", "Opus, ${p.optInt("kbits")} kbit/s, to save mobile data")
                "flac" -> steps += Step("phone", "On the way to the phone", "FLAC, every bit unchanged")
            }
            if (streamer) steps += Step("place", "Magnus Bridge on the streamer", "The DAC sets the pace")
            else if (!cast) steps += Step("place", "Magnus Brio on $place", if (phone) "Through the mixer of Android" else "Past the mixer of the computer, which leaves the sound device to the app")
            val dac = p.optString("dac").replace("S16_LE", "16 bit").replace("S24_3LE", "24 bit").replace("S32_LE", Lang.tr("in 32-bit words"))
            steps += Step(if (cast) "place" else "speaker", if (streamer) "DAC" else if (cast) place else "Sound device", if (dac.isBlank()) "" else "Receives $dac")
            val lost = p.optInt("underruns")
            return SignalPath(verdict, exact, about, steps, if (lost > 0) listOf("The sound stopped $lost times since the music started.") else emptyList())
        }

        private fun number(d: Double) = if (d == Math.rint(d)) d.toInt().toString() else d.toString()

        /** What the server did to the music ("To DSD256: linear phase, CLANS, 8th order, -3 dB"), in the launcher's language. */
        private fun workWords(work: String): String {
            if (!Lang.hu || !work.startsWith("To ")) return work
            val how = WORK.fold(work.substringAfter(": ", "")) { t, (en, hu) -> t.replace(en, hu, ignoreCase = true) }
            return "Átalakítva: " + work.removePrefix("To ").substringBefore(": ") + if (how.isEmpty()) "" else ", $how"
        }

        /** The longer names first. */
        private val WORK = listOf(
            "Apodizing, linear phase" to "apodizáló, lineáris fázis",
            "Apodizing, minimum phase" to "apodizáló, minimálfázis",
            "Linear phase, steep" to "lineáris fázis, meredek",
            "Linear phase, gentle" to "lineáris fázis, lágy",
            "Linear phase, longest" to "lineáris fázis, leghosszabb",
            "Linear phase" to "lineáris fázis",
            "Intermediate phase" to "köztes fázis",
            "Minimum phase, steep" to "minimálfázis, meredek",
            "Minimum phase, gentle" to "minimálfázis, lágy",
            "Minimum phase" to "minimálfázis",
            "CLANS, 8th order" to "CLANS, nyolcadrendű",
            "CLANS, 7th order" to "CLANS, hetedrendű",
            "CLANS, 6th order" to "CLANS, hatodrendű",
            "CLANS, 5th order" to "CLANS, ötödrendű",
            "CLANS, 4th order" to "CLANS, negyedrendű",
            "Standard, 8th order" to "hagyományos, nyolcadrendű",
            "Standard, 7th order" to "hagyományos, hetedrendű",
            "Standard, 6th order" to "hagyományos, hatodrendű",
            "Standard, 5th order" to "hagyományos, ötödrendű",
            "Standard, 4th order" to "hagyományos, negyedrendű",
            "same level" to "változatlan hangerő",
        )
    }
}
