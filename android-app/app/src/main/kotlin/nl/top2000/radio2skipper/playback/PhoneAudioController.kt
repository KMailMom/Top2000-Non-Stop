package nl.top2000.radio2skipper.playback

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import kotlin.math.cos
import kotlin.math.PI

/**
 * Plays the delayed NPO Radio 2 stream directly on the Android device (speaker, Bluetooth, earbuds, car)
 * via ExoPlayer with smooth volume fading, and switches to/from the user's music app (Spotify, YouTube Music, etc.)
 * using standard Android media controls (works for unlimited users without Spotify Developer API limits).
 */
class PhoneAudioController(
    private val context: Context,
    private val bridge: MusicSessionBridge,
    private val getMusicPackage: () -> String?,
    /** Asks our own media session to step aside, see [dispatchSystemMediaKey]. */
    private val onBeforeSystemPlayKey: () -> Unit,
) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var player: ExoPlayer? = null
    @Volatile private var isRadioPlayerActive = false
    private var targetRadioVol = 0.9f
    private var currentRadioVol = 0f
    private var fadeRunnable: Runnable? = null
    @Volatile private var lastSystemKeyAtMs = 0L

    fun startRadio(localPort: Int, volume: Float, fadeSeconds: Float = 1.0f) {
        targetRadioVol = volume.coerceIn(0f, 1f)
        mainHandler.post {
            val p = ensurePlayer()
            val url = "http://127.0.0.1:$localPort/radio.mp3?t=${System.currentTimeMillis()}"
            p.setMediaItem(MediaItem.fromUri(url))
            p.volume = 0f
            currentRadioVol = 0f
            p.prepare()
            p.play()
            isRadioPlayerActive = true
            animateRadioVolume(0f, targetRadioVol, (fadeSeconds * 1000).toLong())
        }
    }

    fun switchToMusicApp(resumeTrack: Boolean, fadeSeconds: Float) {
        mainHandler.post {
            val fadeMs = (fadeSeconds * 1000).toLong().coerceAtLeast(300L)
            animateRadioVolume(currentRadioVol, 0f, fadeMs) {
                player?.pause()
                isRadioPlayerActive = false
            }
            // Start / resume Spotify (or active music app) right as Radio 2 fades down
            sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
            if (!resumeTrack) {
                mainHandler.postDelayed({ sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT) }, 350L)
            }
        }
    }

    fun switchBackToRadio(localPort: Int, volume: Float, fadeSeconds: Float) {
        targetRadioVol = volume.coerceIn(0f, 1f)
        mainHandler.post {
            sendMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
            val p = ensurePlayer()
            if (!p.isPlaying) {
                val url = "http://127.0.0.1:$localPort/radio.mp3?t=${System.currentTimeMillis()}"
                p.setMediaItem(MediaItem.fromUri(url))
                p.volume = 0f
                currentRadioVol = 0f
                p.prepare()
                p.play()
            }
            isRadioPlayerActive = true
            animateRadioVolume(currentRadioVol, targetRadioVol, (fadeSeconds * 1000).toLong().coerceAtLeast(300L))
        }
    }

    fun setRadioVolume(volume: Float) {
        targetRadioVol = volume.coerceIn(0f, 1f)
        mainHandler.post {
            if (player?.isPlaying == true) {
                currentRadioVol = targetRadioVol
                player?.volume = currentRadioVol
            }
        }
    }

    fun nextTrack() {
        mainHandler.post { sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT) }
    }

    fun previousTrack() {
        mainHandler.post { sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
    }

    /** One more attempt to get the music app going, used when it stays silent after a switch. */
    fun retryPlay() {
        mainHandler.post {
            if (isRadioPlayerActive) return@post
            sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
            val pkg = getMusicPackage()
            if (pkg !in MusicApps.SPOTIFY_PACKAGES) sendTargetedMusicAppKey(pkg, KeyEvent.KEYCODE_MEDIA_PLAY)
        }
    }

    /** Explicitly pause Spotify (or active external music app) without touching Radio 2. */
    fun pauseExternalMusic() {
        mainHandler.post { sendMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE) }
    }

    /** Pauses one specific app, for example the previous one right after switching music service. */
    fun pausePackage(pkg: String?) {
        mainHandler.post { sendMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE, pkg) }
    }

    /**
     * Returns true when an external music app (e.g. Spotify) is actively producing audio on the device
     * while our own Radio 2 ExoPlayer is paused/stopped. Uses standard zero-permission AudioManager API.
     */
    fun isExternalMusicPlaying(): Boolean {
        if (isRadioPlayerActive) return false
        // The app's own session is authoritative: isMusicActive is also true for games, videos, etc.
        bridge.controllerFor(getMusicPackage())?.let { return MusicSessionBridge.isPlaying(it) }
        return runCatching { audioManager.isMusicActive }.getOrDefault(false)
    }

    /** Only looks at the music app itself, so this also works while Radio 2 is playing. */
    fun isMusicAppSessionPlaying(): Boolean =
        bridge.controllerFor(getMusicPackage())?.let { MusicSessionBridge.isPlaying(it) } ?: false

    fun stopAll() {
        mainHandler.post {
            cancelFade()
            isRadioPlayerActive = false
            runCatching { player?.stop() }
            runCatching { player?.release() }
            player = null
            currentRadioVol = 0f
            sendMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
        }
    }

    private fun ensurePlayer(): ExoPlayer {
        val existing = player
        if (existing != null) return existing
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        return ExoPlayer.Builder(context)
            .setAudioAttributes(attrs, /* handleAudioFocus = */ false)
            // The local server hands over a few seconds at once, so there is no need to wait for 2.5s
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(
                        DefaultLoadControl.DEFAULT_MIN_BUFFER_MS,
                        DefaultLoadControl.DEFAULT_MAX_BUFFER_MS,
                        /* bufferForPlaybackMs = */ 1_000,
                        /* bufferForPlaybackAfterRebufferMs = */ 2_000,
                    )
                    .build()
            )
            .build()
            .also { player = it }
    }

    private fun cancelFade() {
        fadeRunnable?.let { mainHandler.removeCallbacks(it) }
        fadeRunnable = null
    }

    private fun animateRadioVolume(
        from: Float,
        to: Float,
        durationMs: Long,
        onComplete: (() -> Unit)? = null,
    ) {
        cancelFade()
        val dur = durationMs.coerceAtLeast(150L)
        val start = SystemClock.uptimeMillis()

        val step = object : Runnable {
            override fun run() {
                val elapsed = SystemClock.uptimeMillis() - start
                val p = (elapsed.toFloat() / dur).coerceIn(0f, 1f)
                val ease = (0.5 - 0.5 * cos(PI * p)).toFloat()
                val v = (from + (to - from) * ease).coerceIn(0f, 1f)
                currentRadioVol = v
                player?.volume = v
                if (p < 1f) {
                    mainHandler.postDelayed(this, 32L)
                } else {
                    fadeRunnable = null
                    onComplete?.invoke()
                }
            }
        }
        fadeRunnable = step
        mainHandler.post(step)
    }

    /**
     * Sends an explicit ACTION_MEDIA_BUTTON directly to the music app's package so Android wakes/controls
     * that app instead of accidentally resuming YouTube, podcasts or WhatsApp voice messages.
     */
    private fun sendTargetedMusicAppKey(pkg: String?, keyCode: Int): Boolean {
        if (pkg == null) return false
        val now = SystemClock.uptimeMillis()
        return runCatching {
            val down = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
                setPackage(pkg)
                putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            }
            val up = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
                setPackage(pkg)
                putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(now, now + 15L, KeyEvent.ACTION_UP, keyCode, 0))
            }
            context.sendBroadcast(down)
            context.sendBroadcast(up)
            true
        }.getOrDefault(false)
    }

    /**
     * Android routes these keys to the app that played audio last. While Radio 2 plays that is this app,
     * so a play key would come straight back to our own media session instead of starting the music app.
     */
    private fun dispatchSystemMediaKey(keyCode: Int) {
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY) {
            onBeforeSystemPlayKey()
            mainHandler.postDelayed({ sendSystemMediaKey(keyCode) }, 150L)
        } else {
            sendSystemMediaKey(keyCode)
        }
    }

    /** True when a media key that reaches our session was most likely sent by this class itself. */
    fun sentSystemKeyRecently(): Boolean = SystemClock.uptimeMillis() - lastSystemKeyAtMs < 500L

    private fun sendSystemMediaKey(keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        lastSystemKeyAtMs = now
        audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
    }

    /** Sends the command through the app's own media session. Returns false when that is unavailable. */
    private fun sendViaSession(pkg: String?, keyCode: Int): Boolean {
        val controller = bridge.controllerFor(pkg) ?: return false
        return runCatching {
            val controls = controller.transportControls
            when (keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY -> controls.play()
                KeyEvent.KEYCODE_MEDIA_PAUSE -> controls.pause()
                KeyEvent.KEYCODE_MEDIA_NEXT -> controls.skipToNext()
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> controls.skipToPrevious()
                else -> return false
            }
        }.isSuccess
    }

    private fun sendMediaKey(keyCode: Int, pkg: String? = getMusicPackage()) {
        if (sendViaSession(pkg, keyCode)) return
        // Only Spotify is known to accept targeted media buttons. For other apps a broadcast can vanish
        // unnoticed (leaving music playing over Radio 2), so go through Android's own media key routing,
        // which reaches the app that played last.
        if (pkg !in MusicApps.SPOTIFY_PACKAGES) {
            dispatchSystemMediaKey(keyCode)
            return
        }
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY -> {
                val targeted = sendTargetedMusicAppKey(pkg, keyCode)
                if (!targeted) {
                    dispatchSystemMediaKey(keyCode)
                } else {
                    // Fallback to active system MediaSession if the app's broadcast receiver didn't start audio
                    mainHandler.postDelayed({
                        if (!isRadioPlayerActive && !audioManager.isMusicActive) {
                            dispatchSystemMediaKey(keyCode)
                        }
                    }, 450L)
                }
            }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                val targeted = sendTargetedMusicAppKey(pkg, keyCode)
                if (!targeted) {
                    dispatchSystemMediaKey(keyCode)
                } else {
                    // Safety net: if external audio is still playing 200ms later, pause the active MediaSession too
                    mainHandler.postDelayed({
                        if (!isRadioPlayerActive && audioManager.isMusicActive) {
                            dispatchSystemMediaKey(keyCode)
                        }
                    }, 200L)
                }
            }
            else -> {
                if (audioManager.isMusicActive) {
                    dispatchSystemMediaKey(keyCode)
                } else if (!sendTargetedMusicAppKey(pkg, keyCode)) {
                    dispatchSystemMediaKey(keyCode)
                }
            }
        }
    }
}
