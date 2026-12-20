package nl.top2000.radio2skipper.data

import android.content.Context
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import nl.top2000.radio2skipper.model.AppSettings

class SettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("radio2_skipper_prefs", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun load(): AppSettings {
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return AppSettings()
        val loaded = runCatching { json.decodeFromString<AppSettings>(raw) }.getOrDefault(AppSettings())
        var result = loaded.copy(
            phoneSpotifyPlaylistUrl = loaded.phoneSpotifyPlaylistUrl.ifBlank { AppSettings.DEFAULT_PLAYLIST_URL },
            phoneSpotifyPlaylistName = loaded.phoneSpotifyPlaylistName.ifBlank { AppSettings.DEFAULT_PLAYLIST_NAME },
            spotifyConnectPlaylistUri = loaded.spotifyConnectPlaylistUri.ifBlank { AppSettings.DEFAULT_PLAYLIST_URI },
            spotifyConnectPlaylistName = loaded.spotifyConnectPlaylistName.ifBlank { AppSettings.DEFAULT_PLAYLIST_NAME },
        )
        // One-time migration to optimal thresholds (45% intro, 48% outro for live Android decoding)
        if (!prefs.getBoolean(KEY_CALIBRATED_V3, false)) {
            result = result.copy(
                introThreshold = 0.45f,
                outroThreshold = 0.44f,
            )
            prefs.edit()
                .putBoolean(KEY_CALIBRATED_V3, true)
                .putBoolean(KEY_CALIBRATED_V4, true)
                .apply()
            save(result)
        } else if (!prefs.getBoolean(KEY_CALIBRATED_V4, false)) {
            // Migrate untouched 48% outro default to 44% (validated 10/10 on replays + catches 47% live outros)
            if (kotlin.math.abs(result.outroThreshold - 0.48f) < 0.005f) {
                result = result.copy(outroThreshold = 0.44f)
                save(result)
            }
            prefs.edit().putBoolean(KEY_CALIBRATED_V4, true).apply()
        }
        return result
    }

    fun save(settings: AppSettings) {
        prefs.edit().putString(KEY_SETTINGS, json.encodeToString(settings)).apply()
    }

    companion object {
        private const val KEY_SETTINGS = "app_settings_json"
        private const val KEY_CALIBRATED_V3 = "thresholds_calibrated_v3"
        private const val KEY_CALIBRATED_V4 = "thresholds_calibrated_v4"
    }
}
