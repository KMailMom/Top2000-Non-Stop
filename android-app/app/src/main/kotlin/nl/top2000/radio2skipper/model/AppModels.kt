package nl.top2000.radio2skipper.model

import kotlinx.serialization.Serializable

@Serializable
enum class OutputMode {
    SONOS,
    PHONE_BLUETOOTH,
    DLNA_SPOTIFY_CONNECT,
    CHROMECAST,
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
    companion object {
        const val DEFAULT_PLAYLIST_ID = "3nHt0eHClQi5TXfNTMonAu"
        const val DEFAULT_PLAYLIST_URI = "spotify:playlist:$DEFAULT_PLAYLIST_ID"
        const val DEFAULT_PLAYLIST_URL = "https://open.spotify.com/playlist/$DEFAULT_PLAYLIST_ID"
        const val DEFAULT_PLAYLIST_NAME = "Verdwenen uit de Top 2000 (2026)"
    }
}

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
    val spotifySleepingWarning: Boolean = false,
    val phoneSpotifyPrimed: Boolean = false,
    val phoneSpotifyWakeSkipped: Boolean = false,
    val showCommercialStartSuggestion: Boolean = false,
    val availableUpdate: UpdateInfo? = null,
    val lastSwitchError: String = "",
    val settings: AppSettings = AppSettings(),
)
