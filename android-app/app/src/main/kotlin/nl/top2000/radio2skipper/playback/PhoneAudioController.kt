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
import androidx.media3.exoplayer.ExoPlayer
import kotlin.math.cos
import kotlin.math.PI

/**
 * Plays the delayed NPO Radio 2 stream directly on the Android device (speaker, Bluetooth, earbuds, car)
 * via ExoPlayer with smooth volume fading, and switches to/from the user's music app (Spotify, YouTube Music, etc.)
 * using standard Android media controls (works for unlimited users without Spotify Developer API limits).
 */
class PhoneAudioController(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var player: ExoPlayer? = null
    @Volatile private var isRadioPlayerActive = false
    private var targetRadioVol = 0.9f
    private var currentRadioVol = 0f
    private var fadeRunnable: Runnable? = null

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

    fun fadeOutRadioOnly(fadeSeconds: Float) {
        mainHandler.post {
            val fadeMs = (fadeSeconds * 1000).toLong().coerceAtLeast(300L)
            animateRadioVolume(currentRadioVol, 0f, fadeMs) {
                player?.pause()
                isRadioPlayerActive = false
            }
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

    /** Explicitly pause Spotify (or active external music app) without touching Radio 2. */
    fun pauseExternalMusic() {
        mainHandler.post { sendMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE) }
    }

    /**
     * Returns true when an external music app (e.g. Spotify) is actively producing audio on the device
     * while our own Radio 2 ExoPlayer is paused/stopped. Uses standard zero-permission AudioManager API.
     */
    fun isExternalMusicPlaying(): Boolean {
        if (isRadioPlayerActive) return false
        return runCatching { audioManager.isMusicActive }.getOrDefault(false)
    }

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

    private fun findSpotifyPackage(): String? {
        for (pkg in listOf("com.spotify.music", "com.spotify.lite")) {
            val found = runCatching { context.packageManager.getLaunchIntentForPackage(pkg) != null }.getOrDefault(false)
            if (found) return pkg
        }
        return null
    }

    /**
     * Sends an explicit ACTION_MEDIA_BUTTON directly to Spotify's package so Android wakes/controls
     * Spotify instead of accidentally resuming YouTube, podcasts or WhatsApp voice messages.
     */
    private fun sendTargetedSpotifyKey(keyCode: Int): Boolean {
        val pkg = findSpotifyPackage() ?: return false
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

    private fun dispatchSystemMediaKey(keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
    }

    private fun sendMediaKey(keyCode: Int) {
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY -> {
                val targeted = sendTargetedSpotifyKey(keyCode)
                if (!targeted) {
                    dispatchSystemMediaKey(keyCode)
                } else {
                    // Fallback to active system MediaSession if Spotify's broadcast receiver didn't start audio
                    mainHandler.postDelayed({
                        if (!isRadioPlayerActive && !audioManager.isMusicActive) {
                            dispatchSystemMediaKey(keyCode)
                        }
                    }, 450L)
                }
            }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                val targeted = sendTargetedSpotifyKey(keyCode)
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
                } else if (!sendTargetedSpotifyKey(keyCode)) {
                    dispatchSystemMediaKey(keyCode)
                }
            }
        }
    }
}
