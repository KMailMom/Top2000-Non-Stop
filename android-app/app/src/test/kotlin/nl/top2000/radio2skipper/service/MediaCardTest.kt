package nl.top2000.radio2skipper.service

import nl.top2000.radio2skipper.model.AppSettings
import nl.top2000.radio2skipper.model.MusicService
import nl.top2000.radio2skipper.model.NowPlayingInfo
import nl.top2000.radio2skipper.model.PlaybackMode
import nl.top2000.radio2skipper.model.RadioUiState
import nl.top2000.radio2skipper.model.StreamStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaCardTest {

    private val radio = RadioUiState(
        isRunning = true,
        streamStatus = StreamStatus.LIVE,
        radioNowPlaying = NowPlayingInfo(title = "Bohemian Rhapsody", artist = "Queen"),
        musicNowPlaying = NowPlayingInfo(title = "Roller Coaster", artist = "Danny Vera"),
        settings = AppSettings(musicService = MusicService.YOUTUBE_MUSIC),
    )

    @Test
    fun radioShowsTrackAndSwitchToMusic() {
        val card = MediaCard.from(radio)
        assertEquals("Bohemian Rhapsody", card.title)
        assertEquals("Queen", card.artist)
        assertEquals("Naar YouTube Music", card.toggleLabel)
        assertEquals(MediaCard.PlayState.PLAYING, card.playState)
        assertFalse(card.canSkip)
    }

    @Test
    fun commercialShowsMusicTrackWithSkipAndWayBack() {
        val card = MediaCard.from(radio.copy(playbackMode = PlaybackMode.COMMERCIAL))
        assertEquals("Roller Coaster", card.title)
        assertEquals("Reclame overslaan", card.status)
        assertEquals("Naar Radio 2", card.toggleLabel)
        assertTrue(card.canSkip)
    }

    @Test
    fun pausedPlayerCanOnlyResume() {
        val card = MediaCard.from(radio.copy(isRunning = false, isPaused = true, streamStatus = StreamStatus.STOPPED))
        assertEquals(MediaCard.PlayState.PAUSED, card.playState)
        assertEquals("Gepauzeerd", card.status)
        assertFalse(card.canSkip)
    }

    @Test
    fun connectingShowsBufferingAndFallbackTitle() {
        val card = MediaCard.from(
            radio.copy(streamStatus = StreamStatus.CONNECTING, radioNowPlaying = NowPlayingInfo())
        )
        assertEquals(MediaCard.PlayState.BUFFERING, card.playState)
        assertEquals("NPO Radio 2", card.title)
    }
}
