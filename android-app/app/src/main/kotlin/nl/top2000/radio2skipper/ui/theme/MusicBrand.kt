package nl.top2000.radio2skipper.ui.theme

import androidx.compose.ui.graphics.Color
import nl.top2000.radio2skipper.model.MusicService

/**
 * Colors per music service. YouTube Music deliberately gets a white accent instead of its brand red:
 * red already means "Radio 2" everywhere in this app, and the active source must be clear at a glance.
 */
data class MusicBrand(
    val shortLabel: String,
    val accent: Color,
    val onAccent: Color,
    /** Readable accent tint for text on the dark background. */
    val highlight: Color,
    /** Ambient background while no album art is available. */
    val glow: Color,
)

private val SpotifyBrand = MusicBrand(
    shortLabel = "Spotify",
    accent = SpotifyGreen,
    onAccent = Color(0xFF041D0C),
    highlight = Color(0xFF9DF5BC),
    glow = Color(0xFF14833B),
)

private val YouTubeMusicBrand = MusicBrand(
    shortLabel = "YT Music",
    accent = Color(0xFFF4F4F6),
    onAccent = Color(0xFF16161A),
    highlight = Color(0xFFE3E0F5),
    glow = Color(0xFF5B3F9E),
)

val MusicService.brand: MusicBrand
    get() = when (this) {
        MusicService.SPOTIFY -> SpotifyBrand
        MusicService.YOUTUBE_MUSIC -> YouTubeMusicBrand
    }
