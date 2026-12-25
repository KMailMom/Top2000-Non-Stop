package nl.top2000.radio2skipper.model

import kotlinx.serialization.Serializable

@Serializable
enum class OutputMode {
    SONOS,
    PHONE_BLUETOOTH,
    DLNA_SPOTIFY_CONNECT,
    CHROMECAST,
}

/** Music source that plays during commercial breaks. */
@Serializable
enum class MusicService(val label: String) {
    SPOTIFY("Spotify"),
    YOUTUBE_MUSIC("YouTube Music");

    /**
     * Chromecast and WiFi (DLNA) speakers are driven through the Spotify Connect Web API. YouTube Music
     * has no public equivalent, so only outputs controlled via Sonos or this phone are supported.
     */
    fun supports(output: OutputMode): Boolean = when (this) {
        SPOTIFY -> true
        YOUTUBE_MUSIC -> output == OutputMode.PHONE_BLUETOOTH || output == OutputMode.SONOS
    }
}

/** WAVEFORM = geluidsgolf (nieuw), CLASSIC = klankpatroon (oud). */
@Serializable
enum class DetectionMethod {
    WAVEFORM,
    CLASSIC,
}

enum class PlaybackMode {
    RADIO,
    COMMERCIAL,
    MANUAL_MUSIC,
}

enum class NewsStage {
    NONE,
    NEWS_TRAFFIC,
    SECOND_BLOCK,
}

enum class StreamStatus {
    STOPPED,
    CONNECTING,
    LIVE,
    RECONNECTING,
    ERROR,
}

@Serializable
data class AppSettings(
    val setupCompleted: Boolean = false,
    val outputMode: OutputMode = OutputMode.SONOS,
    val musicService: MusicService = MusicService.SPOTIFY,
    val streamUrl: String = "https://icecast.omroep.nl/radio2-bb-mp3",
    val detectionMethod: DetectionMethod = DetectionMethod.WAVEFORM,
    val introThreshold: Float = 0.45f,
    val outroThreshold: Float = 0.44f,
    val delaySeconds: Float = 4.0f,
    val crossfadeSeconds: Float = 2.0f,
    val safetyTimeoutMinutes: Float = 8.0f,
    val skipNewsAndTraffic: Boolean = true,
    val resumeTrackEachBreak: Boolean = true,
    val savedBlocksSkipped: Int = 0,
    val savedCommercialSeconds: Int = 0,
    val sonosSpeakerIp: String = "",
    val sonosSpeakerName: String = "",
    val sonosFavoriteTitle: String = DEFAULT_PLAYLIST_NAME,
    val sonosUseDelayedStream: Boolean = true,
    val phoneRadioVolume: Float = 0.9f,
    val phoneSpotifyPlaylistUrl: String = DEFAULT_PLAYLIST_URL,
    val phoneSpotifyPlaylistName: String = DEFAULT_PLAYLIST_NAME,
    // YouTube Music settings. ytmPackage is blank for automatic detection (official or patched app).
    val ytmPlaylistId: String = DEFAULT_YTM_PLAYLIST_ID,
    val ytmPlaylistName: String = DEFAULT_YTM_PLAYLIST_NAME,
    val ytmFirstVideoId: String = DEFAULT_YTM_FIRST_VIDEO_ID,
    val ytmPackage: String = "",
    val sonosYtmFavoriteTitle: String = "",
    // DLNA + Spotify Connect settings
    val dlnaDeviceName: String = "",
    val dlnaDeviceIp: String = "",
    val dlnaAvTransportUrl: String = "",
    val dlnaRenderingUrl: String = "",
    val dlnaManufacturer: String = "",
    val spotifyClientId: String = "",
    val spotifyConnectDeviceId: String = "",
    val spotifyConnectDeviceName: String = "",
    val spotifyConnectPlaylistUri: String = DEFAULT_PLAYLIST_URI,
    val spotifyConnectPlaylistName: String = DEFAULT_PLAYLIST_NAME,
    // Chromecast (Google Cast) settings
    val chromecastName: String = "",
    val chromecastIp: String = "",
    val chromecastPort: Int = 8009,
    val chromecastModel: String = "",
) {
    /** Sonos favorite for the active music service (each service remembers its own choice). */
    val activeSonosFavorite: String
        get() = if (musicService == MusicService.YOUTUBE_MUSIC) sonosYtmFavoriteTitle else sonosFavoriteTitle

    fun withSonosFavorite(title: String): AppSettings =
        if (musicService == MusicService.YOUTUBE_MUSIC) copy(sonosYtmFavoriteTitle = title) else copy(sonosFavoriteTitle = title)

    /** Playlist name shown for the current service + output combination. */
    val activePlaylistName: String
        get() = when {
            outputMode == OutputMode.SONOS -> activeSonosFavorite
            musicService == MusicService.YOUTUBE_MUSIC -> ytmPlaylistName
            outputMode == OutputMode.PHONE_BLUETOOTH -> phoneSpotifyPlaylistName
            else -> spotifyConnectPlaylistName
        }

    companion object {
        const val DEFAULT_PLAYLIST_ID = "3nHt0eHClQi5TXfNTMonAu"
        const val DEFAULT_PLAYLIST_URI = "spotify:playlist:$DEFAULT_PLAYLIST_ID"
        const val DEFAULT_PLAYLIST_URL = "https://open.spotify.com/playlist/$DEFAULT_PLAYLIST_ID"
        const val DEFAULT_PLAYLIST_NAME = "Verdwenen uit de Top 2000 (2026)"

        // Public playlist containing the complete 2026 edition (2,000 tracks)
        const val DEFAULT_YTM_PLAYLIST_ID = "PLozZ4t6mZt1ruVsmayu_Cky05XX_3vqU2"
        const val DEFAULT_YTM_PLAYLIST_NAME = "Top 2000 van NPO Radio 2 - editie 2026"
        const val DEFAULT_YTM_FIRST_VIDEO_ID = "fJ9rUzIMcZQ"
    }
}

/** An installed YouTube Music variant (official, Morphe, ReVanced, ...). */
data class MusicAppInfo(
    val packageName: String,
    val label: String,
)

enum class PlaylistLinkStatus { IDLE, CHECKING, OK, UNVERIFIED, INVALID }

/** Result of the last pasted or shared playlist link, shown directly below the input field. */
data class PlaylistLinkFeedback(
    val status: PlaylistLinkStatus = PlaylistLinkStatus.IDLE,
    val message: String = "",
)

data class DlnaDeviceInfo(
    val name: String,
    val manufacturer: String,
    val ip: String,
    val avTransportUrl: String,
    val renderingControlUrl: String,
)

data class ChromecastDeviceInfo(
    val name: String,
    val model: String,
    val ip: String,
    val port: Int = 8009,
    val uuid: String = "",
)

data class SpotifyDeviceInfo(
    val id: String,
    val name: String,
    val type: String,
    val isActive: Boolean,
    val volumePercent: Int,
)

data class SpotifyPlaylistInfo(
    val uri: String,
    val name: String,
    val trackCount: Int,
)

data class Top2000PeakInfo(
    val bestPosition: Int,
    val bestYear: Int,
    val appearances: Int,
    val lastYear: Int,
)

data class NowPlayingInfo(
    val source: String = "", // "NPO Radio 2" | "Spotify" | "Sonos"
    val title: String = "",
    val artist: String = "",
    val artworkUrl: String = "",
    val artworkBitmap: android.graphics.Bitmap? = null,
    val top2000Peak: Top2000PeakInfo? = null,
)

data class SonosSpeakerInfo(
    val name: String,
    val ip: String,
    val groupLabel: String,
    val volume: Int,
)

data class SonosFavoriteInfo(
    val title: String,
    val uri: String,
    val metaData: String,
    val isSpotify: Boolean,
)

data class JingleInfo(
    val kind: String, // "intro" or "outro"
    val name: String,
    val durationSeconds: Float,
    val isCustom: Boolean = false,
)

data class LogEntry(
    val time: String,
    val type: String, // "intro" | "outro" | "safety" | "manual" | "info" | "error"
    val message: String,
)

data class UpdateInfo(
    val latestVersion: String,
    val downloadUrl: String,
    val releasePageUrl: String,
)

data class ScorePoint(
    val intro: Float,
    val outro: Float,
)

data class RadioUiState(
    val isRunning: Boolean = false,
    /** Paused by the user: nothing plays, but the lock screen player stays available to resume. */
    val isPaused: Boolean = false,
    val playbackMode: PlaybackMode = PlaybackMode.RADIO,
    val newsStage: NewsStage = NewsStage.NONE,
    val streamStatus: StreamStatus = StreamStatus.STOPPED,
    val streamError: String = "",
    val bufferedSeconds: Float = 0f,
    val introScore: Float = 0f,
    val introMatchName: String = "",
    val outroScore: Float = 0f,
    val outroMatchName: String = "",
    val peakIntroScore: Float = 0f,
    val peakOutroScore: Float = 0f,
    val audioLevel: Float = 0f,
    val safetyRemainingSeconds: Int? = null,
    val blocksSkipped: Int = 0,
    val totalCommercialSeconds: Int = 0,
    val scoreHistory: List<ScorePoint> = emptyList(),
    val events: List<LogEntry> = emptyList(),
    val jingles: List<JingleInfo> = emptyList(),
    val sonosSpeakers: List<SonosSpeakerInfo> = emptyList(),
    val sonosFavorites: List<SonosFavoriteInfo> = emptyList(),
    val isScanningSonos: Boolean = false,
    val sonosVolume: Int = 25,
    val dlnaDevices: List<DlnaDeviceInfo> = emptyList(),
    val isScanningDlna: Boolean = false,
    val chromecastDevices: List<ChromecastDeviceInfo> = emptyList(),
    val isScanningChromecast: Boolean = false,
    val chromecastVolume: Int = 50,
    val spotifyLoggedIn: Boolean = false,
    val spotifyUserName: String = "",
    val spotifyDevices: List<SpotifyDeviceInfo> = emptyList(),
    val spotifyPlaylists: List<SpotifyPlaylistInfo> = emptyList(),
    val isLoadingSpotify: Boolean = false,
    val spotifyConnectVolume: Int = 50,
    val radioNowPlaying: NowPlayingInfo = NowPlayingInfo(),
    val musicNowPlaying: NowPlayingInfo = NowPlayingInfo(),
    /** True when Android allows us to read/control other apps' media sessions (notification access). */
    val mediaAccessGranted: Boolean = false,
    val ytmApps: List<MusicAppInfo> = emptyList(),
    val spotifyInstalled: Boolean = true,
    val playlistLink: PlaylistLinkFeedback = PlaylistLinkFeedback(),
    val musicAppSleepingWarning: Boolean = false,
    val musicAppPrimed: Boolean = false,
    val musicAppWakeSkipped: Boolean = false,
    val showCommercialStartSuggestion: Boolean = false,
    val availableUpdate: UpdateInfo? = null,
    val lastSwitchError: String = "",
    val settings: AppSettings = AppSettings(),
)
