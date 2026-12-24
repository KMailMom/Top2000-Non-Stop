package nl.top2000.radio2skipper.data

import nl.top2000.radio2skipper.data.PlaylistLinks.Parsed
import nl.top2000.radio2skipper.model.MusicService.SPOTIFY
import nl.top2000.radio2skipper.model.MusicService.YOUTUBE_MUSIC
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaylistLinksTest {
    private val ytId = "PLozZ4t6mZt1ruVsmayu_Cky05XX_3vqU2"

    @Test
    fun parsesYouTubeMusicLinksInAllForms() {
        val expected = Parsed(YOUTUBE_MUSIC, ytId)
        listOf(
            "https://music.youtube.com/playlist?list=$ytId&si=AbC_123",
            "https://music.youtube.com/watch?v=fJ9rUzIMcZQ&list=$ytId",
            "https://www.youtube.com/playlist?list=$ytId",
            "https://youtu.be/fJ9rUzIMcZQ?list=$ytId",
            "https://music.youtube.com/browse/VL$ytId",
            "Luister naar deze lijst: https://music.youtube.com/playlist?list=$ytId",
            " $ytId ",
        ).forEach { assertEquals(it, expected, PlaylistLinks.parse(it)) }
    }

    @Test
    fun parsesAlbumLinks() {
        assertEquals(
            Parsed(YOUTUBE_MUSIC, "OLAK5uy_kAbCdEfGhIjKlMnOp"),
            PlaylistLinks.parse("https://music.youtube.com/playlist?list=OLAK5uy_kAbCdEfGhIjKlMnOp"),
        )
    }

    @Test
    fun parsesSpotifyLinks() {
        val expected = Parsed(SPOTIFY, "3nHt0eHClQi5TXfNTMonAu")
        listOf(
            "https://open.spotify.com/playlist/3nHt0eHClQi5TXfNTMonAu?si=abc",
            "https://open.spotify.com/intl-nl/playlist/3nHt0eHClQi5TXfNTMonAu",
            "spotify:playlist:3nHt0eHClQi5TXfNTMonAu",
        ).forEach { assertEquals(it, expected, PlaylistLinks.parse(it)) }
    }

    @Test
    fun rejectsLinksWithoutPlaylist() {
        listOf(
            "",
            "hallo",
            "https://music.youtube.com/watch?v=fJ9rUzIMcZQ",
            "https://open.spotify.com/track/3nHt0eHClQi5TXfNTMonAu",
            "https://example.com/?list=$ytId",
        ).forEach { assertNull(it, PlaylistLinks.parse(it)) }
    }

    @Test
    fun playUrlStartsAtFirstTrackWhenKnown() {
        assertEquals("https://music.youtube.com/watch?v=abc&list=PL1", PlaylistLinks.youtubeMusicPlayUrl("PL1", "abc"))
        assertEquals("https://music.youtube.com/watch?list=PL1", PlaylistLinks.youtubeMusicPlayUrl("PL1", ""))
    }

    @Test
    fun readsFirstVideoFromThumbnail() {
        assertEquals("fJ9rUzIMcZQ", PlaylistLinks.firstVideoIdFromThumbnail("https://i.ytimg.com/vi/fJ9rUzIMcZQ/hqdefault.jpg"))
        assertEquals("", PlaylistLinks.firstVideoIdFromThumbnail("https://i.ytimg.com/pl_c/PLx/studio_square_thumbnail.jpg"))
    }
}
