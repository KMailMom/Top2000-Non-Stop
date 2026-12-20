package nl.top2000.radio2skipper.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import nl.top2000.radio2skipper.MainActivity
import nl.top2000.radio2skipper.model.NewsStage
import nl.top2000.radio2skipper.model.OutputMode
import nl.top2000.radio2skipper.model.PlaybackMode
import nl.top2000.radio2skipper.model.RadioUiState
import nl.top2000.radio2skipper.net.WifiNetworkBinder

/**
 * Foreground mediaPlayback service so Radio 2 live detection and delayed streaming
 * continue reliably in the background with the screen turned off.
 */
class Radio2ForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var mediaSession: MediaSession? = null
    private var remoteVolumeProvider: VolumeProvider? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val engine = Radio2Engine.getInstance(this)

        when (intent?.action) {
            ACTION_STOP -> {
                engine.stopListening()
                releaseLocks()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_MODE -> {
                engine.toggleManualMode()
                return START_STICKY
            }
        }

        acquireLocks()
        val initialNotif = buildNotification(engine.uiState.value)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, initialNotif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, initialNotif)
        }

        engine.startListening()

        serviceScope.launch {
            engine.uiState
                .distinctUntilChangedBy {
                    listOf(
                        it.playbackMode,
                        it.newsStage,
                        it.isRunning,
                        it.settings.outputMode,
                        it.sonosVolume,
                        it.chromecastVolume,
                        it.spotifyConnectVolume,
                    )
                }
                .collect { st ->
                    if (!st.isRunning) {
                        releaseMediaSession()
                        releaseLocks()
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else {
                        syncRemoteVolumeSession(engine, st)
                        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                        nm.notify(NOTIF_ID, buildNotification(st))
                    }
                }
        }

        return START_STICKY
    }

    override fun onDestroy() {
        releaseMediaSession()
        releaseLocks()
        serviceScope.cancel()
        super.onDestroy()
    }

    /**
     * Exposes a remote [VolumeProvider] via [MediaSession] whenever an external Wi-Fi speaker
     * (Sonos, Chromecast, WiFi-speaker) is active so hardware Volume +/- buttons also work
     * from the lock screen or while using other apps.
     */
    private fun syncRemoteVolumeSession(engine: Radio2Engine, st: RadioUiState) {
        if (st.settings.outputMode == OutputMode.PHONE_BLUETOOTH) {
            releaseMediaSession()
            return
        }
        val currentVol = engine.getActiveSpeakerVolumePercent()
        if (mediaSession == null) {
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
            val session = MediaSession(this, "Top2000NonStopSpeakerSession").apply {
                setPlaybackToRemote(provider)
                setPlaybackState(
                    PlaybackState.Builder()
                        .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1.0f)
                        .setActions(PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP)
                        .build()
                )
                setCallback(object : MediaSession.Callback() {
                    override fun onStop() {
                        engine.stopListening()
                    }
                })
                isActive = true
            }
            remoteVolumeProvider = provider
            mediaSession = session
        } else {
            runCatching { remoteVolumeProvider?.currentVolume = currentVol }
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
    }

    private fun buildNotification(st: RadioUiState): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val toggleIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, Radio2ForegroundService::class.java).setAction(ACTION_TOGGLE_MODE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, Radio2ForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val targetName = when (st.settings.outputMode) {
            OutputMode.SONOS -> "Sonos (${st.settings.sonosSpeakerName.ifBlank { "Wi-Fi" }})"
            OutputMode.DLNA_SPOTIFY_CONNECT -> st.settings.dlnaDeviceName.ifBlank { "WiFi-speaker" }
            OutputMode.CHROMECAST -> "Chromecast (${st.settings.chromecastName.ifBlank { "Wi-Fi" }})"
            OutputMode.PHONE_BLUETOOTH -> "Telefoon / Bluetooth"
        }

        val statusTitle = when (st.playbackMode) {
            PlaybackMode.RADIO -> "NPO Radio 2 Live • $targetName"
            PlaybackMode.MANUAL_MUSIC -> "Eigen muziek (handmatig) • $targetName"
            PlaybackMode.COMMERCIAL -> when (st.newsStage) {
                NewsStage.NEWS_TRAFFIC -> "Nieuws & verkeer overslaan (1/2) • $targetName"
                NewsStage.SECOND_BLOCK -> "Reclame blok 2 -> Spotify • $targetName"
                NewsStage.NONE -> "Reclame -> Spotify • $targetName"
            }
        }

        val toggleLabel = if (st.playbackMode == PlaybackMode.RADIO) "Naar Spotify" else "Naar Radio 2"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(statusTitle)
            .setContentText("Live reclame-herkenning actief op de achtergrond")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, toggleLabel, toggleIntent)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "radio2_skipper_bg"
        private const val NOTIF_ID = 2000
        const val ACTION_START = "nl.top2000.radio2skipper.START"
        const val ACTION_STOP = "nl.top2000.radio2skipper.STOP"
        const val ACTION_TOGGLE_MODE = "nl.top2000.radio2skipper.TOGGLE_MODE"

        fun start(context: Context) {
            val intent = Intent(context, Radio2ForegroundService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, Radio2ForegroundService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}
