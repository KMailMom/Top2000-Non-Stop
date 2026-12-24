package nl.top2000.radio2skipper.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSettingsTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun settingsFromOlderVersionsStayOnSpotify() {
        val old = json.decodeFromString<AppSettings>("""{"setupCompleted":true,"outputMode":"SONOS","sonosFavoriteTitle":"Mijn lijst"}""")
        assertEquals(MusicService.SPOTIFY, old.musicService)
        assertEquals("Mijn lijst", old.activePlaylistName)
        assertEquals(AppSettings.DEFAULT_YTM_PLAYLIST_ID, old.ytmPlaylistId)
    }

    @Test
    fun youTubeMusicOnlySupportsPhoneAndSonos() {
        assertTrue(MusicService.YOUTUBE_MUSIC.supports(OutputMode.PHONE_BLUETOOTH))
        assertTrue(MusicService.YOUTUBE_MUSIC.supports(OutputMode.SONOS))
        assertFalse(MusicService.YOUTUBE_MUSIC.supports(OutputMode.CHROMECAST))
        assertFalse(MusicService.YOUTUBE_MUSIC.supports(OutputMode.DLNA_SPOTIFY_CONNECT))
        assertTrue(OutputMode.entries.all { MusicService.SPOTIFY.supports(it) })
    }

    @Test
    fun eachServiceRemembersItsOwnSonosFavorite() {
        val s = AppSettings(musicService = MusicService.SPOTIFY).withSonosFavorite("A")
            .copy(musicService = MusicService.YOUTUBE_MUSIC).withSonosFavorite("B")
        assertEquals("B", s.activeSonosFavorite)
        assertEquals("A", s.copy(musicService = MusicService.SPOTIFY).activeSonosFavorite)
    }
}
