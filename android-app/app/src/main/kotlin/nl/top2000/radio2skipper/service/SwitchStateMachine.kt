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
    val outroThreshold: Float = 0.44f,
    val skipNewsAndTraffic: Boolean = true,
    val safetyTimeoutMinutes: Float = 8.0f,
    val delaySeconds: Float = 4.0f,
    val crossfadeSeconds: Float = 2.0f,
    val isExternalNetworkSpeaker: Boolean = false,
    /** Scores are already confirmed detections: skip the time-of-day adjustment of the intro threshold. */
    val scoresAreConfirmed: Boolean = false,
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
    var startedMidCommercial: Boolean = false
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
        startedMidCommercial = false
    }

    /**
     * Record an accepted mode switch (automatic, manual, mid-break suggestion, or simulated)
     * and return commercial ms elapsed if leaving COMMERCIAL.
     *
     * When entering COMMERCIAL or MANUAL_MUSIC between :02 and :12 (i.e. already after the
     * top-of-hour news), immediately mark the break as SECOND_BLOCK so the next outro
     * always returns directly to Radio 2 and the Block-2 fallback can never misfire on an outro.
     */
    fun commitModeSwitch(
        newMode: PlaybackMode,
        nowMs: Long,
        minuteOfHour: Int = -1,
        isMidBreakStart: Boolean = false,
    ): Long {
        var closedCommercialMs = 0L
        if (playbackMode == PlaybackMode.COMMERCIAL && commercialStartedAtMs != null) {
            closedCommercialMs = max(0L, nowMs - (commercialStartedAtMs ?: nowMs))
            commercialStartedAtMs = null
            phaseStartedAtMs = null
            newsStartedAtMs = null
            outrosHeardInBreak = 0
        }
        val alreadyAfterNews = minuteOfHour in 2..12
        var targetNewsStage = NewsStage.NONE

        if (newMode == PlaybackMode.MANUAL_MUSIC) {
            newsStartedAtMs = null
            startedMidCommercial = true
            if (alreadyAfterNews) {
                outrosHeardInBreak = 1
                targetNewsStage = NewsStage.SECOND_BLOCK
            } else {
                outrosHeardInBreak = 0
            }
        }
        if (newMode == PlaybackMode.COMMERCIAL) {
            commercialStartedAtMs = nowMs
            phaseStartedAtMs = nowMs
            startedMidCommercial = isMidBreakStart
            if (!isMidBreakStart) {
                lastIntroHeardAtMs = nowMs
            }
            newsStartedAtMs = null
            if (alreadyAfterNews) {
                outrosHeardInBreak = 1
                targetNewsStage = NewsStage.SECOND_BLOCK
            } else {
                outrosHeardInBreak = 0
            }
        }
        if (newMode == PlaybackMode.RADIO) {
            startedMidCommercial = false
        }
        playbackMode = newMode
        newsStage = targetNewsStage
        lastSwitchAtMs = nowMs
        return closedCommercialMs
    }

    fun evaluateDetection(input: DetectionTickInput, cfg: SwitchPolicyConfig): SwitchAction {
        val now = input.nowMs
        val effectiveIntro = if (cfg.scoresAreConfirmed) {
            cfg.introThreshold
        } else {
            effectiveIntroThreshold(cfg.introThreshold, input.hourOfDay, input.minuteOfHour)
        }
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

        // COMMERCIAL or MANUAL_MUSIC: watch for Block 2 intro, spot-pauses, or Outro.
        // Only update lastIntroHeardAtMs when actually transitioning into Block 2 (never mid-Block 2,
        // because the front of a real Outro 2 can briefly score ~47% on intro 1s before Outro 2 peaks!).
        val isStrongIntro = input.introScore >= cfg.introThreshold && input.introScore > input.outroScore + 0.05f
        val inNewsBlock2 = newsStage == NewsStage.NEWS_TRAFFIC && (now - lastOutroHeardAtMs) >= 15_000L
        val fallbackBlock2 = cfg.skipNewsAndTraffic && newsStage == NewsStage.NONE && sinceSwitchSec >= 150f && input.minuteOfHour in 2..12
        val intro2Qualifies = (inNewsBlock2 && input.introScore >= effectiveIntro && input.introScore > input.outroScore + 0.05f) ||
            (fallbackBlock2 && isStrongIntro)

        if (intro2Qualifies) {
            outrosHeardInBreak = max(1, outrosHeardInBreak)
            newsStartedAtMs = null
            phaseStartedAtMs = now
            lastIntroHeardAtMs = now
            newsStage = NewsStage.SECOND_BLOCK
            return SwitchAction.UpdateNewsStage(
                stage = NewsStage.SECOND_BLOCK,
                eventType = "intro",
                message = "2e reclame-intro herkend (${(input.introScore * 100).toInt()}%) na nieuws/verkeer — muziek speelt door tot 2e outro",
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
                message = "2e reclameblok bevestigd via spot-pauzes (${input.spotPauses60s} pauzes/min na nieuws) — muziek speelt door tot 2e outro",
            )
        }

        // Require >= 20s in the active commercial phase (Block 1 or Block 2) and >= 10s since
        // any intro match so the tail of an intro jingle (which shares the STER melody and can
        // score ~50% on outro 1s later) NEVER triggers a premature return to Radio 2.
        // For MANUAL_MUSIC or mid-break suggestion starts, keep a short 5s guard so an imminent
        // outro is still caught cleanly.
        val minPhaseMs = if (playbackMode == PlaybackMode.COMMERCIAL && !startedMidCommercial) 20_000L else 5_000L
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
        val elapsedSec = if (commercialStartedAtMs != null) {
            max(0L, nowMs - (commercialStartedAtMs ?: nowMs)) / 1000f
        } else {
            max(0L, nowMs - lastSwitchAtMs) / 1000f
        }
        val inNewsWindow = if (isSimulation) true else isTopOfHourNewsWindow(minuteOfHour, elapsedSec)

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
            "Outro buiten nieuws-venster (:57-:04) herkend ($jingleName, ${(score * 100).toInt()}%) -> Radio 2"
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
        /**
         * Top-of-hour news window:
         * - :57..:02 always counts as top-of-hour news start.
         * - :03..:04 also counts when a late Block 1 has been running < 5.5 min (e.g. 14:00:42 -> 14:04:22),
         *   while a break already running >= 5.5 min at :04 is treated as Outro 2 -> return to Radio 2.
         */
        fun isTopOfHourNewsWindow(minute: Int, commercialElapsedSec: Float = 0f): Boolean =
            minute >= 57 || minute <= 2 || (minute in 3..4 && commercialElapsedSec < 330f)

        fun isCommercialWindow(minute: Int): Boolean = minute >= 54 || minute <= 12

        fun isNightQuietHours(hourOfDay: Int): Boolean = hourOfDay in 0..5

        /**
         * Suggest switching to Spotify immediately when the user presses Play during daytime/evening
         * inside the hourly commercial window (never overnight 00:00-05:59).
         */
        fun shouldSuggestCommercialSwitch(
            hourOfDay: Int,
            minuteOfHour: Int,
            skipNewsAndTraffic: Boolean,
        ): Boolean {
            if (isNightQuietHours(hourOfDay)) return false
            return if (skipNewsAndTraffic) {
                minuteOfHour >= 57 || minuteOfHour <= 7
            } else {
                minuteOfHour >= 57 || minuteOfHour == 0 || minuteOfHour in 3..7
            }
        }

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
