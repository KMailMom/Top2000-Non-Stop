package nl.top2000.radio2skipper.playback

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import nl.top2000.radio2skipper.data.NowPlayingFetcher
import nl.top2000.radio2skipper.data.PlaylistLinks
import nl.top2000.radio2skipper.model.AppSettings
import nl.top2000.radio2skipper.model.MusicAppInfo
import nl.top2000.radio2skipper.model.MusicService

/** Finds and opens the installed music app that belongs to the chosen [MusicService]. */
object MusicApps {

    val SPOTIFY_PACKAGES = listOf("com.spotify.music", "com.spotify.lite")

    /**
     * Known YouTube Music variants, in order of preference. Patched builds that work without root have
     * their own package name; someone who installed one wants to use that rather than the preinstalled app.
     */
    private val KNOWN_YTM_PACKAGES = listOf(
        "app.morphe.android.apps.youtube.music",
        "app.revanced.android.apps.youtube.music",
        "app.rvx.android.apps.youtube.music",
        "com.google.android.apps.youtube.music",
    )

    fun findYouTubeMusicApps(context: Context): List<MusicAppInfo> {
        val pm = context.packageManager
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://music.youtube.com/"))
        // MATCH_ALL also returns apps that are not the default handler for these links. This catches
        // builds with an unknown package name; the name filter drops browsers.
        val discovered = runCatching {
            pm.queryIntentActivities(probe, android.content.pm.PackageManager.MATCH_ALL)
                .map { it.activityInfo.packageName }
                .filter { it.contains("youtube.music", ignoreCase = true) }
        }.getOrDefault(emptyList())
        return (KNOWN_YTM_PACKAGES + discovered).distinct()
            .filter { runCatching { pm.getLaunchIntentForPackage(it) != null }.getOrDefault(false) }
            .map { pkg ->
                val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }
                    .getOrDefault(MusicService.YOUTUBE_MUSIC.label)
                MusicAppInfo(pkg, label)
            }
    }

    fun isSpotifyInstalled(context: Context): Boolean = findSpotifyPackage(context) != null

    private fun findSpotifyPackage(context: Context): String? = SPOTIFY_PACKAGES.firstOrNull {
        runCatching { context.packageManager.getLaunchIntentForPackage(it) != null }.getOrDefault(false)
    }

    /** Package to control for the active service, or null when no matching app is installed. */
    fun resolvePackage(context: Context, settings: AppSettings): String? = when (settings.musicService) {
        MusicService.SPOTIFY -> findSpotifyPackage(context)
        MusicService.YOUTUBE_MUSIC -> {
            val installed = findYouTubeMusicApps(context).map { it.packageName }
            settings.ytmPackage.takeIf { it in installed } ?: installed.firstOrNull()
        }
    }

    /** Opens the chosen playlist and starts playing it. Returns false when no app could be opened. */
    fun openPlaylist(context: Context, settings: AppSettings): Boolean {
        if (settings.musicService == MusicService.SPOTIFY) {
            NowPlayingFetcher.openSpotifyApp(context, settings.phoneSpotifyPlaylistUrl, autoPlay = true)
            return true
        }
        val pkg = resolvePackage(context, settings)
        if (pkg == null) {
            Toast.makeText(context, "YouTube Music is niet gevonden op dit toestel.", Toast.LENGTH_LONG).show()
            return false
        }
        val url = PlaylistLinks.youtubeMusicPlayUrl(settings.ytmPlaylistId, settings.ytmFirstVideoId)
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .setPackage(pkg)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opened = runCatching { context.startActivity(view) }.isSuccess || runCatching {
            context.startActivity(
                context.packageManager.getLaunchIntentForPackage(pkg)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.isSuccess
        val message = if (opened) {
            "Lijst start! Zet zo nodig 🔀 Shuffle aan en ga terug. Wij pauzeren vanzelf."
        } else {
            "Kon YouTube Music niet openen."
        }
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        return opened
    }
}
