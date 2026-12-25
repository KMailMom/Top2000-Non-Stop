package nl.top2000.radio2skipper.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nl.top2000.radio2skipper.MainActivity
import nl.top2000.radio2skipper.R
import nl.top2000.radio2skipper.model.OutputMode
import nl.top2000.radio2skipper.model.PlaybackMode
import nl.top2000.radio2skipper.model.RadioUiState
import nl.top2000.radio2skipper.net.WifiNetworkBinder
import java.net.URL

/**
 * Foreground mediaPlayback service so Radio 2 live detection and delayed streaming
 * continue reliably in the background with the screen turned off.
 */
class Radio2ForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var mediaSession: MediaSession? = null
    private var observeJob: Job? = null
    private var artworkJob: Job? = null
    private var pauseTimeoutJob: Job? = null
    private var yieldJob: Job? = null
    private var artworkKey: Any? = null
    private var artwork: Bitmap? = null
    private var closing = false

    private val notificationManager by lazy { getSystemService(NotificationManager::class.java) }
    private val fallbackArtwork: Bitmap? by lazy {
        runCatching { BitmapFactory.decodeResource(resources, R.drawable.app_logo) }.getOrNull()
    }
    private var remoteVolumeProvider: VolumeProvider? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val engine = Radio2Engine.getInstance(this)
        when (intent?.action) {
            ACTION_START -> play(engine)
            ACTION_PAUSE -> engine.pauseListening()
            ACTION_TOGGLE_MODE -> if (engine.uiState.value.isRunning) engine.toggleManualMode()
            ACTION_NEXT -> engine.nextMusicTrack()
            ACTION_PREVIOUS -> engine.previousMusicTrack()
            ACTION_STOP -> {
                engine.stopListening()
                shutdown()
            }
        }
        // Without an observer nothing was started: a stale button must not leave an empty service behind
        if (observeJob == null) stopSelf()
        // Never restart by itself: the radio would start playing after the user closed the app
        return START_NOT_STICKY
    }

    /** Starts or resumes. Also the only place that promotes this service to the foreground. */
    private fun play(engine: Radio2Engine) {
        closing = false
        acquireLocks()
        engine.startListening()
        val st = engine.uiState.value
        renderSession(engine, st)
        val notification = buildNotification(st)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, notification)
        }
        engine.onYieldMediaSession = { yieldMediaSession(engine) }
        if (observeJob?.isActive == true) return
        observeJob = serviceScope.launch {
            engine.uiState
                .distinctUntilChangedBy {
                    listOf(
                        it.playbackMode,
                        it.newsStage,
                        it.isRunning,
                        it.isPaused,
                        it.settings.outputMode,
                        it.settings.musicService,
                        it.musicAppSleepingWarning,
                        it.streamStatus,
                        it.radioNowPlaying,
                        it.musicNowPlaying,
                        it.sonosVolume,
                        it.chromecastVolume,
                        it.spotifyConnectVolume,
                    )
                }
                .collect { onState(engine, it) }
        }
    }

    private fun onState(engine: Radio2Engine, st: RadioUiState) {
        if (closing) return
        if (!st.isRunning && !st.isPaused) {
            shutdown()
            return
        }
        if (st.isPaused) {
            releaseLocks()
            if (pauseTimeoutJob?.isActive != true) {
                pauseTimeoutJob = serviceScope.launch {
                    delay(PAUSE_TIMEOUT_MS)
                    engine.stopListening()
                }
            }
        } else {
            pauseTimeoutJob?.cancel()
        }
        // The music app no longer has to start, so our own player can return right away
        if (st.isPaused || st.playbackMode == PlaybackMode.RADIO) yieldJob?.cancel()
        loadArtwork(engine, st)
        render(engine, st)
        // Only alert when music never started; if it was paused later, the user did that.
        if (st.isRunning && st.musicAppSleepingWarning && !st.musicAppPrimed) {
            notificationManager.notify(ALERT_NOTIF_ID, buildSleepingAlert(st))
        } else {
            notificationManager.cancel(ALERT_NOTIF_ID)
        }
    }

    private fun render(engine: Radio2Engine, st: RadioUiState) {
        renderSession(engine, st)
        notificationManager.notify(NOTIF_ID, buildNotification(st))
    }

    /** The user swiped the app away in the recent apps overview: everything has to go silent. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        closing = true
        val speakerJob = Radio2Engine.getInstance(this).stopListening()
        serviceScope.launch {
            // Android may end the process as soon as the service stops, so first let the pause
            // command reach the speaker or the music app.
            withTimeoutOrNull(3_000L) { speakerJob?.join() }
            delay(400L)
            if (closing) shutdown()
        }
    }

    private fun shutdown() {
        closing = true
        releaseMediaSession()
        releaseLocks()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        Radio2Engine.getInstance(this).onYieldMediaSession = null
        notificationManager.cancel(ALERT_NOTIF_ID)
        releaseMediaSession()
        releaseLocks()
        serviceScope.cancel()
        super.onDestroy()
    }

    // ---------- Media session: lock screen player, headset buttons and speaker volume ----------

    /**
     * Android sends play keys to the session of the app that played audio last. While the music app is
     * being started that way, our own session must not exist. It returns once the music is playing.
     */
    private fun yieldMediaSession(engine: Radio2Engine) {
        releaseMediaSession()
        yieldJob?.cancel()
        yieldJob = serviceScope.launch {
            delay(SESSION_YIELD_MS)
            yieldJob = null
            onState(engine, engine.uiState.value)
        }
    }

    private fun renderSession(engine: Radio2Engine, st: RadioUiState) {
        if (yieldJob?.isActive == true) return
        val session = mediaSession ?: MediaSession(this, "Top2000NonStop").also {
            it.setCallback(sessionCallback(engine))
            it.setSessionActivity(openAppIntent())
            it.isActive = true
            mediaSession = it
        }
        syncVolume(engine, session, st)

        val card = MediaCard.from(st)
        val state = when (card.playState) {
            MediaCard.PlayState.PLAYING -> PlaybackState.STATE_PLAYING
            MediaCard.PlayState.BUFFERING -> PlaybackState.STATE_BUFFERING
            MediaCard.PlayState.PAUSED -> PlaybackState.STATE_PAUSED
        }
        var actions = PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or
            if (st.isRunning) PlaybackState.ACTION_PAUSE else PlaybackState.ACTION_PLAY
        if (card.canSkip) actions = actions or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        val playback = PlaybackState.Builder()
            .setState(state, PlaybackState.PLAYBACK_POSITION_UNKNOWN, if (st.isRunning) 1f else 0f)
            .setActions(actions)
        // Since Android 13 the system builds the buttons from this state instead of the notification
        if (st.isRunning) {
            playback.addCustomAction(ACTION_TOGGLE_MODE, card.toggleLabel, toggleIcon(card))
        }
        playback.addCustomAction(ACTION_STOP, "Stop", R.drawable.ic_player_stop)
        session.setPlaybackState(playback.build())
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, card.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, card.artist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, card.status)
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, artwork ?: fallbackArtwork)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, -1L) // live, so no progress bar
                .build()
        )
    }

    private fun sessionCallback(engine: Radio2Engine) = object : MediaSession.Callback() {
        override fun onPlay() {
            if (!engine.isOwnMediaKey()) play(engine)
        }

        override fun onPause() {
            if (!engine.isOwnMediaKey()) engine.pauseListening()
        }

        override fun onStop() {
            engine.stopListening()
        }

        override fun onSkipToNext() {
            if (!engine.isOwnMediaKey()) engine.nextMusicTrack()
        }

        override fun onSkipToPrevious() {
            if (!engine.isOwnMediaKey()) engine.previousMusicTrack()
        }

        override fun onCustomAction(action: String, extras: Bundle?) {
            when (action) {
                ACTION_TOGGLE_MODE -> if (engine.uiState.value.isRunning) engine.toggleManualMode()
                ACTION_STOP -> engine.stopListening()
            }
        }
    }

    /**
     * Exposes a remote [VolumeProvider] whenever an external Wi-Fi speaker (Sonos, Chromecast,
     * WiFi-speaker) is active so hardware Volume +/- buttons also work from the lock screen.
     */
    private fun syncVolume(engine: Radio2Engine, session: MediaSession, st: RadioUiState) {
        if (st.settings.outputMode == OutputMode.PHONE_BLUETOOTH) {
            if (remoteVolumeProvider != null) {
                session.setPlaybackToLocal(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                remoteVolumeProvider = null
            }
            return
        }
        val currentVol = engine.getActiveSpeakerVolumePercent()
        val existing = remoteVolumeProvider
        if (existing != null) {
            if (existing.currentVolume != currentVol) existing.currentVolume = currentVol
            return
        }
        val provider = object : VolumeProvider(VOLUME_CONTROL_ABSOLUTE, 100, currentVol) {
            override fun onAdjustVolume(direction: Int) {
                val delta = when {
                    direction > 0 -> 5
                    direction < 0 -> -5
                    else -> 0
                }
                if (delta != 0) {
                    engine.adjustActiveSpeakerVolume(delta)
                    currentVolume = engine.getActiveSpeakerVolumePercent()
                }
            }

            override fun onSetVolumeTo(volume: Int) {
                val clamped = volume.coerceIn(0, 100)
                if (engine.setActiveSpeakerVolume(clamped)) {
                    currentVolume = clamped
                }
            }
        }
        session.setPlaybackToRemote(provider)
        remoteVolumeProvider = provider
    }

    /** Loads the cover of the current track once; the app logo is shown until it arrives. */
    private fun loadArtwork(engine: Radio2Engine, st: RadioUiState) {
        val track = if (st.playbackMode == PlaybackMode.RADIO) st.radioNowPlaying else st.musicNowPlaying
        val key: Any? = track.artworkBitmap ?: track.artworkUrl.takeIf { it.startsWith("http") }
        if (key == artworkKey) return
        artworkKey = key
        artworkJob?.cancel()
        artwork = track.artworkBitmap
        if (key !is String) return
        artworkJob = serviceScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val conn = URL(key).openConnection().apply {
                        connectTimeout = 5_000
                        readTimeout = 5_000
                    }
                    conn.getInputStream().use { BitmapFactory.decodeStream(it) }
                }.getOrNull()
            }
            if (loaded == null || artworkKey != key) return@launch
            artwork = loaded
            if (!closing) render(engine, engine.uiState.value)
        }
    }

    private fun releaseMediaSession() {
        runCatching {
            mediaSession?.isActive = false
            mediaSession?.release()
        }
        mediaSession = null
        remoteVolumeProvider = null
    }

    private fun acquireLocks() {
        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Radio2Skipper::AudioDetectLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
        if (wifiLock == null) {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm.createWifiLock(mode, "Radio2Skipper::WifiLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
        WifiNetworkBinder.startTracking(this)
    }

    private fun releaseLocks() {
        WifiNetworkBinder.stopTracking(this)
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        wakeLock = null
        wifiLock = null
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Radio 2 Live Detectie",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Houdt NPO Radio 2 reclame-detectie actief op de achtergrond"
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(channel)
        nm.createNotificationChannel(
            NotificationChannel(
                ALERT_CHANNEL_ID,
                "Muziek-app start niet",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Waarschuwt als je muziek-app tijdens een reclameblok stil blijft"
                // A notification sound would come through the speaker in the middle of the break
                setSound(null, null)
            }
        )
    }

    /** The in-app dialog is invisible when the screen is off or another app is open. */
    private fun buildSleepingAlert(st: RadioUiState): Notification {
        val label = st.settings.musicService.label
        val wakeIntent = PendingIntent.getActivity(
            this,
            3,
            Intent(this, MainActivity::class.java)
                .setAction(MainActivity.ACTION_WAKE_MUSIC)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
            .setContentTitle("$label blijft stil")
            .setContentText("Tik om je afspeellijst te starten")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(wakeIntent)
            .build()
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun toggleIcon(card: MediaCard): Int =
        if (card.togglesToMusic) R.drawable.ic_player_music else R.drawable.ic_player_radio

    private fun serviceIntent(action: String): PendingIntent = PendingIntent.getService(
        this,
        0,
        Intent(this, Radio2ForegroundService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun buildNotification(st: RadioUiState): Notification {
        val card = MediaCard.from(st)
        val targetName = when (st.settings.outputMode) {
            OutputMode.SONOS -> st.settings.sonosSpeakerName.ifBlank { "Sonos" }
            OutputMode.DLNA_SPOTIFY_CONNECT -> st.settings.dlnaDeviceName.ifBlank { "WiFi-speaker" }
            OutputMode.CHROMECAST -> st.settings.chromecastName.ifBlank { "Chromecast" }
            OutputMode.PHONE_BLUETOOTH -> null
        }
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(card.title)
            .setContentText(card.artist)
            .setSubText(listOfNotNull(card.status, targetName).joinToString(" • "))
            .setSmallIcon(R.drawable.ic_player_radio)
            .setLargeIcon(artwork ?: fallbackArtwork)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setOngoing(st.isRunning)
            .setContentIntent(openAppIntent())
            .setDeleteIntent(serviceIntent(ACTION_STOP))

        var count = 0
        fun action(icon: Int, label: String, action: String): Int {
            builder.addAction(Notification.Action.Builder(Icon.createWithResource(this, icon), label, serviceIntent(action)).build())
            return count++
        }

        // Compact view (and the lock screen up to Android 12): play/pause and the source switch
        val compact = mutableListOf<Int>()
        if (card.canSkip) action(R.drawable.ic_player_previous, "Vorige", ACTION_PREVIOUS)
        compact += if (st.isRunning) {
            action(R.drawable.ic_player_pause, "Pauzeer", ACTION_PAUSE)
        } else {
            action(R.drawable.ic_player_play, "Speel af", ACTION_START)
        }
        if (card.canSkip) compact += action(R.drawable.ic_player_next, "Volgende", ACTION_NEXT)
        if (st.isRunning) compact += action(toggleIcon(card), card.toggleLabel, ACTION_TOGGLE_MODE)
        action(R.drawable.ic_player_stop, "Stop", ACTION_STOP)

        val style = Notification.MediaStyle().setShowActionsInCompactView(*compact.toIntArray())
        mediaSession?.let { style.setMediaSession(it.sessionToken) }
        return builder.setStyle(style).build()
    }

    companion object {
        private const val CHANNEL_ID = "radio2_skipper_bg"
        private const val ALERT_CHANNEL_ID = "radio2_skipper_alert"
        private const val NOTIF_ID = 2000
        private const val ALERT_NOTIF_ID = 2001

        /** After this long the paused player disappears, so the service does not linger all day. */
        private const val PAUSE_TIMEOUT_MS = 10 * 60_000L
        private const val SESSION_YIELD_MS = 2_500L
        const val ACTION_START = "nl.top2000.radio2skipper.START"
        const val ACTION_STOP = "nl.top2000.radio2skipper.STOP"
        const val ACTION_PAUSE = "nl.top2000.radio2skipper.PAUSE"
        const val ACTION_NEXT = "nl.top2000.radio2skipper.NEXT"
        const val ACTION_PREVIOUS = "nl.top2000.radio2skipper.PREVIOUS"
        const val ACTION_TOGGLE_MODE = "nl.top2000.radio2skipper.TOGGLE_MODE"

        fun start(context: Context) {
            val intent = Intent(context, Radio2ForegroundService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun pause(context: Context) {
            context.startService(Intent(context, Radio2ForegroundService::class.java).setAction(ACTION_PAUSE))
        }
    }
}
