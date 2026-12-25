package nl.top2000.radio2skipper.service

import nl.top2000.radio2skipper.model.NewsStage
import nl.top2000.radio2skipper.model.PlaybackMode
import nl.top2000.radio2skipper.model.RadioUiState
import nl.top2000.radio2skipper.model.StreamStatus

/** What the media player in the notification shade and on the lock screen shows for a given state. */
data class MediaCard(
    val title: String,
    val artist: String,
    val status: String,
    val playState: PlayState,
    val canSkip: Boolean,
    val toggleLabel: String,
    val togglesToMusic: Boolean,
) {
    enum class PlayState { PLAYING, BUFFERING, PAUSED }

    companion object {
        fun from(st: RadioUiState): MediaCard {
            val onRadio = st.playbackMode == PlaybackMode.RADIO
            val musicLabel = st.settings.musicService.label
            val track = if (onRadio) st.radioNowPlaying else st.musicNowPlaying
            val connecting = st.streamStatus == StreamStatus.CONNECTING || st.streamStatus == StreamStatus.RECONNECTING
            val source = when (st.playbackMode) {
                PlaybackMode.RADIO -> "NPO Radio 2"
                PlaybackMode.MANUAL_MUSIC -> musicLabel
                PlaybackMode.COMMERCIAL -> when (st.newsStage) {
                    NewsStage.NEWS_TRAFFIC -> "Nieuws & verkeer overslaan"
                    NewsStage.SECOND_BLOCK -> "Reclameblok 2 overslaan"
                    NewsStage.NONE -> "Reclame overslaan"
                }
            }
            return MediaCard(
                title = track.title.ifBlank { if (onRadio) "NPO Radio 2" else musicLabel },
                artist = track.artist.ifBlank { "Top 2000 Non-Stop" },
                status = when {
                    st.isPaused -> "Gepauzeerd"
                    st.isRunning && st.streamStatus == StreamStatus.RECONNECTING -> "Verbinding herstellen..."
                    else -> source
                },
                playState = when {
                    !st.isRunning -> PlayState.PAUSED
                    onRadio && connecting -> PlayState.BUFFERING
                    else -> PlayState.PLAYING
                },
                canSkip = st.isRunning && !onRadio,
                toggleLabel = if (onRadio) "Naar $musicLabel" else "Naar Radio 2",
                togglesToMusic = onRadio,
            )
        }
    }
}
