package nl.top2000.radio2skipper.playback

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import nl.top2000.radio2skipper.data.YouTubeTitleCleaner
import nl.top2000.radio2skipper.model.MusicService
import nl.top2000.radio2skipper.model.NowPlayingInfo

/**
 * Talks directly to the media session of one specific music app: play, pause, skip, state and metadata.
 * Unlike a global media key this never ends up at a podcast or video app that happened to play last.
 */
class MusicSessionBridge(private val context: Context) {

    private val component = ComponentName(context, MediaAccessService::class.java)
    private val sessionManager = context.getSystemService(MediaSessionManager::class.java)

    fun hasAccess(): Boolean =
        context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

    fun controllerFor(packageName: String?): MediaController? {
        if (packageName == null || !hasAccess()) return null
        return runCatching {
            sessionManager.getActiveSessions(component).firstOrNull { it.packageName == packageName }
        }.getOrNull()
    }

    fun nowPlaying(packageName: String?, service: MusicService): NowPlayingInfo? {
        val meta = controllerFor(packageName)?.metadata ?: return null
        val rawTitle = meta.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
        val rawArtist = (meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST))?.trim().orEmpty()
        if (rawTitle.isBlank()) return null
        val (artist, title) = if (service == MusicService.YOUTUBE_MUSIC) {
            YouTubeTitleCleaner.clean(rawArtist, rawTitle)
        } else {
            rawArtist to rawTitle
        }
        return NowPlayingInfo(
            source = service.label,
            title = title,
            artist = artist,
            artworkBitmap = meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: meta.getBitmap(MediaMetadata.METADATA_KEY_ART),
        )
    }

    companion object {
        fun isPlaying(controller: MediaController): Boolean = when (controller.playbackState?.state) {
            PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING -> true
            else -> false
        }

        /** Opens the exact settings page for notification access (or the general list on older devices). */
        fun openAccessSettings(context: Context) {
            val component = ComponentName(context, MediaAccessService::class.java)
            val list = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val target = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            } else {
                list
            }
            try {
                context.startActivity(target)
            } catch (_: ActivityNotFoundException) {
                runCatching { context.startActivity(list) }
            }
        }
    }
}
