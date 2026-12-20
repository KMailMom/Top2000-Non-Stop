package nl.top2000.radio2skipper.service

import nl.top2000.radio2skipper.model.NewsStage
import nl.top2000.radio2skipper.model.PlaybackMode
import kotlin.math.max

/**
 * Pure, deterministic state-machine decision engine for commercial/news/fail-safe switching.
 * Free of Android framework dependencies so every transition can be unit-tested in milliseconds.
 */
data class SwitchPolicyConfig(
    val introThreshold: Float = 0.45f,
    val outroThreshold: Float = 0.48f,
    val skipNewsAndTraffic: Boolean = true,
    val safetyTimeoutMinutes: Float = 8.0f,
    val delaySeconds: Float = 4.0f,
    val crossfadeSeconds: Float = 2.0f,
    val isExternalNetworkSpeaker: Boolean = false,
)

data class DetectionTickInput(
    val nowMs: Long,
    val hourOfDay: Int,
    val minuteOfHour: Int,
    val introScore: Float,
    val introName: String,
    val outroScore: Float,
    val outroName: String,
    val spotPauses60s: Int,
)

sealed class SwitchAction {
    data object None : SwitchAction()
    data class SwitchToMode(
        val newMode: PlaybackMode,
        val reason: String,
        val eventType: String,
        val fadeDelayMs: Long,
    ) : SwitchAction()
    data class UpdateNewsStage(
        val stage: NewsStage,
        val eventType: String,
        val message: String,
    ) : SwitchAction()
}

class SwitchStateMachine {
    var playbackMode: PlaybackMode = PlaybackMode.RADIO
        private set
    var newsStage: NewsStage = NewsStage.NONE
        private set
    var commercialStartedAtMs: Long? = null
        private set
    var phaseStartedAtMs: Long? = null
        private set
    var newsStartedAtMs: Long? = null
        private set
    var lastSwitchAtMs: Long = 0L
        private set
    var lastIntroHeardAtMs: Long = 0L
        private set
    var lastOutroHeardAtMs: Long = 0L
        private set
    var outrosHeardInBreak: Int = 0
        private set

    fun reset() {
        playbackMode = PlaybackMode.RADIO
        newsStage = NewsStage.NONE
        commercialStartedAtMs = null
        phaseStartedAtMs = null
        newsStartedAtMs = null
        lastSwitchAtMs = 0L
        lastIntroHeardAtMs = 0L
        lastOutroHeardAtMs = 0L
        outrosHeardInBreak = 0
    }

    /** Record an accepted mode switch (automatic, manual, or simulated) and return commercial ms elapsed if leaving COMMERCIAL. */
    fun commitModeSwitch(newMode: PlaybackMode, nowMs: Long): Long {
        var closedCommercialMs = 0L
        if (playbackMode == PlaybackMode.COMMERCIAL && commercialStartedAtMs != null) {
            closedCommercialMs = max(0L, nowMs - (commercialStartedAtMs ?: nowMs))
            commercialStartedAtMs = null
            phaseStartedAtMs = null
            newsStartedAtMs = null
            outrosHeardInBreak = 0
        }
        if (newMode == PlaybackMode.MANUAL_MUSIC) {
            newsStartedAtMs = null
            outrosHeardInBreak = 0
        }
        if (newMode == PlaybackMode.COMMERCIAL) {
            commercialStartedAtMs = nowMs
            phaseStartedAtMs = nowMs
            lastIntroHeardAtMs = nowMs
            newsStartedAtMs = null
            outrosHeardInBreak = 0
        }
        playbackMode = newMode
        newsStage = NewsStage.NONE
        lastSwitchAtMs = nowMs
        return closedCommercialMs
    }

    fun evaluateDetection(input: DetectionTickInput, cfg: SwitchPolicyConfig): SwitchAction {
        val now = input.nowMs
        val effectiveIntro = effectiveIntroThreshold(cfg.introThreshold, input.hourOfDay, input.minuteOfHour)
        val sinceSwitchSec = (now - lastSwitchAtMs) / 1000f

        if (playbackMode == PlaybackMode.RADIO) {
            // Require introScore to beat outroScore slightly so an outro cross-bleed never triggers as an intro
            val introDominates = input.introScore >= input.outroScore + 0.03f || input.introScore >= cfg.introThreshold
            if (input.introScore >= effectiveIntro && introDominates && sinceSwitchSec >= 12f) {
                val fadeDelayMs = if (cfg.isExternalNetworkSpeaker) {
                    0L
                } else {
                    (max(0f, cfg.delaySeconds - cfg.crossfadeSeconds) * 1000f).toLong()
                }
                return SwitchAction.SwitchToMode(
                    newMode = PlaybackMode.COMMERCIAL,
                    reason = "Reclame-intro herkend (${input.introName}, ${(input.introScore * 100).toInt()}%) -> eigen muziek",
                    eventType = "intro",
                    fadeDelayMs = fadeDelayMs,
                )
            }
            return SwitchAction.None
        }

        // COMMERCIAL or MANUAL_MUSIC: watch for Block 2 intro, spot-pauses, or Outro
        val canDetectIntro2 = (
            (newsStage == NewsStage.NEWS_TRAFFIC && (now - lastOutroHeardAtMs) >= 15_000L) ||
                (cfg.skipNewsAndTraffic && newsStage == NewsStage.NONE && sinceSwitchSec >= 150f && input.minuteOfHour in 2..12)
            )

        if (canDetectIntro2 && input.introScore >= effectiveIntro && input.introScore > input.outroScore + 0.05f) {
            outrosHeardInBreak = max(1, outrosHeardInBreak)
            newsStartedAtMs = null
            phaseStartedAtMs = now
            lastIntroHeardAtMs = now
            newsStage = NewsStage.SECOND_BLOCK
            return SwitchAction.UpdateNewsStage(
                stage = NewsStage.SECOND_BLOCK,
                eventType = "intro",
                message = "2e reclame-intro herkend (${(input.introScore * 100).toInt()}%) na nieuws/verkeer — blijft op Spotify tot 2e outro",
            )
        }

        if (
            newsStage == NewsStage.NEWS_TRAFFIC &&
            (now - lastOutroHeardAtMs) >= 90_000L &&
            input.spotPauses60s >= 7
        ) {
            outrosHeardInBreak = max(1, outrosHeardInBreak)
            newsStartedAtMs = null
            phaseStartedAtMs = now
            newsStage = NewsStage.SECOND_BLOCK
            return SwitchAction.UpdateNewsStage(
                stage = NewsStage.SECOND_BLOCK,
                eventType = "intro",
                message = "2e reclameblok bevestigd via spot-pauzes (${input.spotPauses60s} pauzes/min na nieuws) — blijft op Spotify tot 2e outro",
            )
        }

        // Require >= 20s in the active commercial phase (Block 1 or Block 2) and >= 10s since
        // any intro match so the tail of an intro jingle (which shares the STER melody and can
        // score ~50% on outro 1s later) NEVER triggers a premature return to Radio 2.
        // For MANUAL_MUSIC (user started mid-commercial), keep a short 5s guard.
        val minPhaseMs = if (playbackMode == PlaybackMode.COMMERCIAL) 20_000L else 5_000L
        val phaseBaseMs = phaseStartedAtMs ?: lastSwitchAtMs
        if (
            input.outroScore >= cfg.outroThreshold &&
            sinceSwitchSec >= 5f &&
            (now - phaseBaseMs) >= minPhaseMs &&
            (now - lastIntroHeardAtMs) >= 10_000L &&
            (now - lastOutroHeardAtMs) >= 10_000L
        ) {
            val fadeDelayMs = if (cfg.isExternalNetworkSpeaker) {
                0L
            } else {
                (max(0f, cfg.delaySeconds - cfg.crossfadeSeconds * 0.6f) * 1000f).toLong()
            }
            return evaluateOutro(
                nowMs = now,
                minuteOfHour = input.minuteOfHour,
                score = input.outroScore,
                jingleName = input.outroName,
                fadeDelayMs = fadeDelayMs,
                cfg = cfg,
                isSimulation = false,
            )
        }

        return SwitchAction.None
    }

    fun evaluateOutro(
        nowMs: Long,
        minuteOfHour: Int,
        score: Float,
        jingleName: String,
        fadeDelayMs: Long,
        cfg: SwitchPolicyConfig,
        isSimulation: Boolean,
    ): SwitchAction {
        val prefix = if (isSimulation) "Test-simulatie: " else ""
        val inNewsWindow = if (isSimulation) true else isTopOfHourNewsWindow(minuteOfHour)

        if (cfg.skipNewsAndTraffic && outrosHeardInBreak == 0 && inNewsWindow) {
            outrosHeardInBreak = 1
            lastOutroHeardAtMs = nowMs
            newsStartedAtMs = nowMs
            phaseStartedAtMs = nowMs
            newsStage = NewsStage.NEWS_TRAFFIC
            return SwitchAction.UpdateNewsStage(
                stage = NewsStage.NEWS_TRAFFIC,
                eventType = "outro",
                message = "${prefix}Outro 1/2 rond heel uur herkend ($jingleName, ${(score * 100).toInt()}%) — nieuws & verkeer overslaan",
            )
        }

        val reason = if (cfg.skipNewsAndTraffic && outrosHeardInBreak == 0 && !inNewsWindow) {
            "Outro buiten nieuws-venster (:58-:02) herkend ($jingleName, ${(score * 100).toInt()}%) -> Radio 2"
        } else {
            val label = if (cfg.skipNewsAndTraffic && outrosHeardInBreak >= 1) "Outro 2/2" else "Reclame-outro"
            "${prefix}$label herkend ($jingleName, ${(score * 100).toInt()}%) -> Radio 2"
        }

        lastOutroHeardAtMs = nowMs
        return SwitchAction.SwitchToMode(
            newMode = PlaybackMode.RADIO,
            reason = reason,
            eventType = "outro",
            fadeDelayMs = fadeDelayMs,
        )
    }

    fun evaluateSafetyNet(nowMs: Long, safetyTimeoutMinutes: Float): SwitchAction {
        if (playbackMode != PlaybackMode.COMMERCIAL || commercialStartedAtMs == null) return SwitchAction.None
        if (newsStage == NewsStage.NEWS_TRAFFIC && newsStartedAtMs != null) {
            if (nowMs - (newsStartedAtMs ?: nowMs) >= 300_000L) {
                return SwitchAction.SwitchToMode(
                    newMode = PlaybackMode.RADIO,
                    reason = "Geen 2e reclameblok binnen 5 min na outro 1 -> automatisch terug naar Radio 2",
                    eventType = "safety",
                    fadeDelayMs = 0L,
                )
            }
            return SwitchAction.None
        }
        val timeoutMs = (safetyTimeoutMinutes * 60_000f).toLong()
        val base = phaseStartedAtMs ?: commercialStartedAtMs ?: nowMs
        if (timeoutMs > 0L && nowMs - base >= timeoutMs) {
            return SwitchAction.SwitchToMode(
                newMode = PlaybackMode.RADIO,
                reason = "Automatisch teruggeschakeld na $safetyTimeoutMinutes min naar Radio 2",
                eventType = "safety",
                fadeDelayMs = 0L,
            )
        }
        return SwitchAction.None
    }

    fun computeSafetyRemainingSec(nowMs: Long, safetyTimeoutMinutes: Float): Int? {
        if (playbackMode != PlaybackMode.COMMERCIAL || commercialStartedAtMs == null) return null
        if (newsStage == NewsStage.NEWS_TRAFFIC && newsStartedAtMs != null) {
            return max(0L, (300_000L - (nowMs - (newsStartedAtMs ?: nowMs))) / 1000L).toInt()
        }
        val timeoutMs = (safetyTimeoutMinutes * 60_000f).toLong()
        val base = phaseStartedAtMs ?: commercialStartedAtMs ?: nowMs
        return max(0L, (timeoutMs - (nowMs - base)) / 1000L).toInt()
    }

    companion object {
        fun isTopOfHourNewsWindow(minute: Int): Boolean = minute >= 58 || minute <= 2

        fun isCommercialWindow(minute: Int): Boolean = minute >= 54 || minute <= 12

        fun isNightQuietHours(hourOfDay: Int): Boolean = hourOfDay in 0..5

        /**
         * Adaptive intro threshold calibrated on 10 day+night NPO Radio 2 replays:
         * - Daytime/evening (06:00-23:59) inside :54-:12: base - 8% (min 36%), catching softer/talked-over intros (e.g. 37.9%)
         * - Overnight (00:00-05:59) or mid-hour (:13-:53): base + 5% (max 65%), keeping false positives at 0%.
         */
        fun effectiveIntroThreshold(base: Float, hourOfDay: Int, minuteOfHour: Int): Float =
            if (!isNightQuietHours(hourOfDay) && isCommercialWindow(minuteOfHour)) {
                (base - 0.08f).coerceAtLeast(0.36f)
            } else {
                (base + 0.05f).coerceAtMost(0.65f)
            }
    }
}
