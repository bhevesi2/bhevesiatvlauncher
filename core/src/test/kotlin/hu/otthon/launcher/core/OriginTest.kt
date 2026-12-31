package hu.otthon.launcher.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OriginTest {
    @Test
    fun theTracksOfMagnus() {
        fun of(path: String, service: String = "") = Origin.ofMagnus(path, service)?.name
        assertEquals("Own library", of("nas/a/1.flac"))
        assertEquals("Radio", of("radio:http://r/x"))
        assertEquals("Podcast", of("podcast:http://p/x"))
        assertEquals("Qobuz", of("service:qobuz://track/12"))
        // the service's own name, not the sign-in's
        assertEquals("YouTube Music", of("service:ytmusic://track/12", "YouTube Music [somebody]"))
        // only a number in Music Assistant's list: the server's word for it
        assertEquals("Tidal", of("service:library://track/3", "Tidal"))
        assertNull(of("service:library://track/3"))
        assertNull(of(""))
    }

    @Test
    fun theSourcesOfMusicAssistant() {
        assertEquals("Own library", Origin.of("filesystem_smb--aB12")?.name)
        assertEquals("Qobuz", Origin.of("qobuz--aB12")?.name)
        assertEquals("Radio", Origin.of("radiobrowser")?.name)
        assertEquals("Some Service", Origin.of("some_service")?.name)
        assertNull(Origin.of("builtin"))
        assertNull(Origin.of("library"))
    }
}
