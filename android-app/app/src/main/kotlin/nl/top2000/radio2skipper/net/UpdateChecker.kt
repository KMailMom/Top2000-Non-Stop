package nl.top2000.radio2skipper.net

import nl.top2000.radio2skipper.model.UpdateInfo
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Lightweight, privacy-friendly GitHub Releases update checker.
 * Performs a single read-only GET to the public GitHub Releases API; zero tracking, zero extra permissions.
 */
object UpdateChecker {
    // Points to this fork: the original project's APK is signed with a different key (so it cannot be
    // installed as an update) and does not support YouTube Music.
    private const val LATEST_RELEASE_API = "https://api.github.com/repos/KMailMom/Top2000-Non-Stop/releases/latest"
    private const val FALLBACK_RELEASE_URL = "https://github.com/KMailMom/Top2000-Non-Stop/releases/latest"

    fun checkLatestRelease(currentVersion: String): UpdateInfo? = runCatching {
        val conn = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 4000
            readTimeout = 5000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Top2000NonStop-Android/$currentVersion")
        }
        try {
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name", "").trim()
            if (tag.isBlank() || !isNewerVersion(currentVersion, tag)) return null

            val htmlUrl = json.optString("html_url", "").ifBlank { FALLBACK_RELEASE_URL }
            var apkUrl = ""
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name", "")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        apkUrl = asset.optString("browser_download_url", "")
                        if (apkUrl.isNotBlank()) break
                    }
                }
            }
            UpdateInfo(
                latestVersion = tag.removePrefix("v").removePrefix("V"),
                downloadUrl = apkUrl.ifBlank { htmlUrl },
                releasePageUrl = htmlUrl,
            )
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    fun isNewerVersion(current: String, latest: String): Boolean {
        val curParts = parseVersion(current)
        val latParts = parseVersion(latest)
        val maxLen = maxOf(curParts.size, latParts.size)
        for (i in 0 until maxLen) {
            val c = curParts.getOrElse(i) { 0 }
            val l = latParts.getOrElse(i) { 0 }
            if (l > c) return true
            if (l < c) return false
        }
        return false
    }

    private fun parseVersion(raw: String): List<Int> =
        raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .split('.')
            .map { it.trim().toIntOrNull() ?: 0 }
}
