"""Geluidsgolf-herkenning: vergelijkt de Radio 2-golfvorm rechtstreeks met de jingle-opnames.

De STER-jingles zijn bij elke uitzending exact dezelfde opname. Daarom geeft een genormaliseerde
kruiscorrelatie op de golfvorm zelf een veel scherpere piek dan het spectrale patroon in detector.py.
De 1-op-1 Kotlin-versie staat in WaveformJingleDetector.kt: houd beide gelijk.
"""
from __future__ import annotations

import logging
from dataclasses import dataclass
from typing import Any

import numpy as np

SAMPLE_RATE = 8000
WINDOW = 2 * SAMPLE_RATE  # elk zoekvenster duurt 2 seconden
HOP = 1600  # analyse per 0,2 seconde
N_FFT = 32768
PRE_EMPHASIS = 0.95

# Vastgelegd op ~15 uur en daarna gecontroleerd op 17 andere uren (24-12-2026):
# zwakste duidelijke jingle 0.42, sterkste valse piek 0.28; lead-geluid 0.65 tegen 0.24.
JINGLE_THRESHOLD = 0.35
LEAD_THRESHOLD = 0.40
REFRACTORY_HOPS = 8

logger = logging.getLogger(__name__)


@dataclass
class _Window:
    kind: str  # "lead" | "intro" | "outro"
    name: str
    spectrum: np.ndarray
    norm: float


def _pre_emphasis(x: np.ndarray) -> np.ndarray:
    y = np.empty(len(x), dtype=np.float64)
    y[0] = x[0]
    y[1:] = x[1:] - PRE_EMPHASIS * x[:-1]
    return y


def template_windows(kind: str, n_samples: int) -> list[tuple[str, int]]:
    """Kies (soort, startsample) van de zoekvensters binnen een jingle-opname."""
    dur = n_samples / SAMPLE_RATE
    if n_samples < WINDOW:
        return []
    if kind == "intro" and 7.0 <= dur <= 7.8:
        # 0-2s: voorgeluidje dat alleen voor blok 1 klinkt. 4-6s: de intro-melodie zelf.
        return [("lead", 0), ("intro", 4 * SAMPLE_RATE)]
    if kind == "outro" and 3.6 <= dur <= 4.3:
        return [("outro", SAMPLE_RATE)]
    return [(kind, (n_samples - WINDOW) // 2)]


class WaveformJingleDetector:
    def __init__(self) -> None:
        self._windows: list[_Window] = []
        self.reset_stream_state()

    def clear_templates(self) -> None:
        self._windows = []

    def add_template(self, kind: str, name: str, pcm: np.ndarray) -> int:
        """Voeg een (op stilte bijgesneden) jingle toe; geeft het aantal zoekvensters terug."""
        spec = template_windows(kind, len(pcm))
        added = 0
        for win_kind, start in spec:
            w = _pre_emphasis(pcm[start : start + WINDOW])
            w -= w.mean()
            norm = float(np.sqrt(np.sum(w * w)))
            if norm < 1e-4:
                continue
            self._windows.append(_Window(win_kind, name, np.conj(np.fft.rfft(w, N_FFT)), norm))
            added += 1
        return added

    def reset_stream_state(self) -> None:
        self._incoming = np.empty(0, dtype=np.float32)
        self._history = np.zeros(WINDOW + HOP, dtype=np.float32)  # 1 extra sample voor pre-emphasis
        self._filled = 0
        self._pending: tuple[float, str, str] | None = None
        self._jingle_wait = 0
        self._lead_wait = 0
        self._last = {"lead": 0.0, "intro": 0.0, "outro": 0.0}

    def process_pcm(self, pcm: np.ndarray) -> dict[str, Any]:
        """Verwerk 8 kHz mono PCM (elke bloklengte). `events` bevat alleen bevestigde herkenningen."""
        self._incoming = np.concatenate([self._incoming, pcm])
        events: list[dict[str, Any]] = []
        peaks: dict[str, float] | None = None
        while len(self._incoming) >= HOP:
            block, self._incoming = self._incoming[:HOP], self._incoming[HOP:]
            hop_scores = self._process_hop(block, events)
            if peaks is None:
                peaks = hop_scores
            else:
                peaks = {k: max(peaks[k], hop_scores[k]) for k in peaks}
        if peaks is not None:
            self._last = peaks
        return {**self._last, "events": events}

    def _process_hop(self, block: np.ndarray, events: list[dict[str, Any]]) -> dict[str, float]:
        self._history = np.concatenate([self._history[HOP:], block])
        self._filled = min(self._filled + HOP, WINDOW + HOP)
        scores = {"lead": 0.0, "intro": 0.0, "outro": 0.0}
        names = {"lead": "", "intro": "", "outro": ""}
        if self._windows and self._filled >= WINDOW + HOP:
            y = _pre_emphasis(self._history)[1:]  # WINDOW + HOP - 1 samples -> HOP posities
            cs = np.concatenate([[0.0], np.cumsum(y * y)])
            energy = cs[WINDOW:] - cs[:HOP]
            loud = energy > 1e-6
            if loud.any():
                spec = np.fft.rfft(y, N_FFT)
                denom = np.sqrt(np.maximum(energy, 1e-6))
                for w in self._windows:
                    corr = np.fft.irfft(spec * w.spectrum, N_FFT)[:HOP] / (denom * w.norm)
                    best = float(np.max(np.where(loud, corr, 0.0)))
                    if best > scores[w.kind]:
                        scores[w.kind] = min(1.0, best)
                        names[w.kind] = w.name

        if self._lead_wait > 0:
            self._lead_wait -= 1
        elif scores["lead"] >= LEAD_THRESHOLD:
            events.append({"kind": "lead", "score": scores["lead"], "name": names["lead"]})
            self._lead_wait = REFRACTORY_HOPS

        # Intro en outro delen een stuk melodie en pieken dus samen: wacht tot de piek voorbij is
        # (0,2 s) en laat dan de hoogste van de twee winnen.
        kind = "intro" if scores["intro"] > scores["outro"] else "outro"
        top = scores[kind]
        if self._jingle_wait > 0:
            self._jingle_wait -= 1
        elif self._pending is not None and top <= self._pending[0]:
            p_score, p_kind, p_name = self._pending
            events.append({"kind": p_kind, "score": p_score, "name": p_name})
            self._pending = None
            self._jingle_wait = REFRACTORY_HOPS
        elif top >= JINGLE_THRESHOLD:
            self._pending = (top, kind, names[kind])
        return scores
