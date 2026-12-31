package hu.otthon.launcher.music

import hu.otthon.launcher.R

/** The signs of the Magnus apps, drawn the same: the players' own (chosen there by the listener) and the steps of the signal path. */
object Signs {
    private val PLACES = mapOf(
        "streamer" to R.drawable.place_streamer,
        "speaker" to R.drawable.place_speaker,
        "speakers" to R.drawable.place_speakers,
        "amplifier" to R.drawable.place_amplifier,
        "headphones" to R.drawable.place_headphones,
        "computer" to R.drawable.place_computer,
        "laptop" to R.drawable.place_laptop,
        "phone" to R.drawable.place_phone,
        "tablet" to R.drawable.place_tablet,
        "tv" to R.drawable.place_tv,
        "display" to R.drawable.place_display,
        "cast" to R.drawable.place_cast,
        "airplay" to R.drawable.place_airplay,
        "radio" to R.drawable.place_radio,
        "sofa" to R.drawable.place_sofa,
        "bed" to R.drawable.place_bed,
        "kitchen" to R.drawable.place_kitchen,
        "desk" to R.drawable.place_desk,
        "bath" to R.drawable.place_bath,
        "garden" to R.drawable.place_garden,
        "hifi" to R.drawable.place_hifi,
        "floor" to R.drawable.place_floor,
        "shelf" to R.drawable.place_shelf,
        "soundbar" to R.drawable.place_soundbar,
        "subwoofer" to R.drawable.place_subwoofer,
        "turntable" to R.drawable.place_turntable,
        "tubes" to R.drawable.place_tubes,
        "rack" to R.drawable.place_rack,
        "smart" to R.drawable.place_smart,
        "piano" to R.drawable.place_piano,
        "armchair" to R.drawable.place_armchair,
        "dining" to R.drawable.place_dining,
        "fireplace" to R.drawable.place_fireplace,
        "child" to R.drawable.place_child,
        "gym" to R.drawable.place_gym,
        "workshop" to R.drawable.place_workshop,
        "car" to R.drawable.place_car,
        "terrace" to R.drawable.place_terrace,
        "door" to R.drawable.place_door,
        "house" to R.drawable.place_house,
    )

    /** The sign of a player: the one chosen for it, else what it is. [id] "": the server's own streamer. */
    fun place(icon: String, id: String, kind: String, phone: Boolean): Int = PLACES[icon] ?: when {
        id.isEmpty() -> R.drawable.place_speaker
        kind == "cast" -> R.drawable.place_cast
        kind == "airplay" -> R.drawable.place_airplay
        phone -> R.drawable.place_phone
        else -> R.drawable.place_computer
    }

    /** The sign of a step of the signal path; [place]: the player's. */
    fun step(name: String, place: Int): Int = when (name) {
        "place" -> place
        "record" -> R.drawable.sign_record
        "server" -> R.drawable.sign_server
        "sliders" -> R.drawable.sign_sliders
        "cloud" -> R.drawable.sign_cloud
        "podcast" -> R.drawable.sign_podcast
        else -> PLACES[name] ?: R.drawable.place_speaker
    }
}
