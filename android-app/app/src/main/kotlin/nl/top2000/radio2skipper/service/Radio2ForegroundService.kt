package nl.top2000.radio2skipper.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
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

/**
 * Foreground mediaPlayback service so Radio 2 live detection and delayed streaming
 * continue reliably in the background with the screen turned off.
 */
class Radio2ForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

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
                .distinctUntilChangedBy { Triple(it.playbackMode, it.newsStage, it.isRunning) }
                .collect { st ->
                    if (!st.isRunning) {
                        releaseLocks()
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else {
                        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                        nm.notify(NOTIF_ID, buildNotification(st))
                    }
                }
        }

        return START_STICKY
    }

    override fun onDestroy() {
        releaseLocks()
        serviceScope.cancel()
        super.onDestroy()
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
    }

    private fun releaseLocks() {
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
