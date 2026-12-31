package hu.otthon.launcher.core

/** Where the music that plays comes from: the listener's own files, a streaming service, the radio. */
class Origin(val kind: Kind, val name: String) {
    enum class Kind { OWN, SERVICE, RADIO, PODCAST }

    companion object {
        val OWN = Origin(Kind.OWN, "Own library")
        val RADIO = Origin(Kind.RADIO, "Radio")
        val PODCAST = Origin(Kind.PODCAST, "Podcast")

        /** What the services call themselves, by the name Music Assistant has for them. */
        private val NAMES = mapOf(
            "qobuz" to "Qobuz", "tidal" to "Tidal", "ytmusic" to "YouTube Music", "youtube" to "YouTube", "spotify" to "Spotify",
            "deezer" to "Deezer", "apple_music" to "Apple Music", "soundcloud" to "SoundCloud", "bandcamp" to "Bandcamp",
            "plex" to "Plex", "jellyfin" to "Jellyfin", "emby" to "Emby", "opensubsonic" to "Subsonic", "audible" to "Audible",
            "audiobookshelf" to "Audiobookshelf", "nugs" to "nugs.net", "ibroadcast" to "iBroadcast",
        )
        private val STATIONS = setOf("radiobrowser", "tunein", "siriusxm", "radioparadise")

        /** A track of Magnus by its path; [service]: what the server calls the service. */
        fun ofMagnus(path: String, service: String = ""): Origin? = when {
            path.isBlank() -> null
            path.startsWith("radio:") -> RADIO
            path.startsWith("podcast:") -> PODCAST
            path.startsWith("service:") -> of(path.removePrefix("service:").substringBefore("://", "")) ?: service.takeIf { it.isNotBlank() }?.let { Origin(Kind.SERVICE, it) }
            else -> OWN
        }

        /** What Music Assistant names as the source ("qobuz", or a sign-in of it: "qobuz--x1Y2"); null: that tells nothing. */
        fun of(provider: String): Origin? {
            val p = provider.substringBefore("--").trim().lowercase()
            return when {
                p.startsWith("filesystem") -> OWN
                p in STATIONS -> RADIO
                p in NAMES -> Origin(Kind.SERVICE, NAMES.getValue(p))
                p.startsWith("podcast") || p == "gpodder" || p == "itunes_podcasts" -> PODCAST
                // Music Assistant itself: its list of everything, its own stations and lists
                p.isEmpty() || p == "library" || p == "builtin" -> null
                else -> Origin(Kind.SERVICE, p.split('_').joinToString(" ") { it.replaceFirstChar(Char::uppercase) })
            }
        }
    }
}
