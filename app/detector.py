from __future__ import annotations

import logging
import subprocess
from dataclasses import dataclass
from pathlib import Path
from typing import Any

import numpy as np

from .config import AUDIO_EXTENSIONS, INTRO_DIR, OUTRO_DIR, ensure_bundled_jingles, find_ffmpeg
from .wave_detector import WaveformJingleDetector

try:
    import av  # type: ignore
except ImportError:
    av = None

logger = logging.getLogger(__name__)

SAMPLE_RATE = 8000
N_FFT = 512
HOP_LENGTH = 256  # 32 ms per frame (31.25 fps)
N_BANDS = 32
F_MIN = 120.0
F_MAX = 3800.0


def _hz_to_mel(hz: np.ndarray | float) -> np.ndarray | float:
    return 2595.0 * np.log10(1.0 + np.asarray(hz) / 700.0)


def _mel_to_hz(mel: np.ndarray | float) -> np.ndarray | float:
    return 700.0 * (10.0 ** (np.asarray(mel) / 2595.0) - 1.0)


def build_mel_filterbank(
    sample_rate: int = SAMPLE_RATE,
    n_fft: int = N_FFT,
    n_bands: int = N_BANDS,
    f_min: float = F_MIN,
    f_max: float = F_MAX,
) -> np.ndarray:
    """Create a (n_fft//2 + 1, n_bands) triangular Mel filterbank matrix."""
    n_freqs = n_fft // 2 + 1
    fft_freqs = np.linspace(0.0, sample_rate / 2.0, n_freqs)

    mel_points = np.linspace(_hz_to_mel(f_min), _hz_to_mel(f_max), n_bands + 2)
    hz_points = _mel_to_hz(mel_points)

    fb = np.zeros((n_freqs, n_bands), dtype=np.float32)
    for i in range(n_bands):
        left, center, right = hz_points[i], hz_points[i + 1], hz_points[i + 2]
        up = (fft_freqs - left) / max(center - left, 1e-6)
        down = (right - fft_freqs) / max(right - center, 1e-6)
        fb[:, i] = np.maximum(0.0, np.minimum(up, down))

    # Normalize each band by its area so bands contribute evenly
    band_sums = fb.sum(axis=0, keepdims=True)
    fb = np.where(band_sums > 0, fb / np.maximum(band_sums, 1e-8), 0.0)
    return fb.astype(np.float32)


MEL_FB = build_mel_filterbank()
HANN_WINDOW = np.hanning(N_FFT).astype(np.float32)


def compute_log_mel_frames(samples: np.ndarray) -> np.ndarray:
    """Convert 1D float32 mono audio at SAMPLE_RATE into (n_frames, N_BANDS) log-mel features."""
    if len(samples) < N_FFT:
        return np.empty((0, N_BANDS), dtype=np.float32)

    n_frames = 1 + (len(samples) - N_FFT) // HOP_LENGTH
    if n_frames <= 0:
        return np.empty((0, N_BANDS), dtype=np.float32)

    # Zero-copy strided frame view
    stride = samples.strides[0]
    frames = np.lib.stride_tricks.as_strided(
        samples,
        shape=(n_frames, N_FFT),
        strides=(HOP_LENGTH * stride, stride),
    )
    windowed = frames * HANN_WINDOW
    spectrum = np.fft.rfft(windowed, axis=1)
    power = (spectrum.real ** 2 + spectrum.imag ** 2).astype(np.float32)
    mel_energy = power @ MEL_FB
    log_mel = np.log1p(mel_energy * 200.0)
    return log_mel.astype(np.float32)


def normalize_patch(patch: np.ndarray) -> tuple[np.ndarray, float]:
    """Per-band temporal mean subtraction + global L2 normalization (EQ & volume invariant)."""
    centered = patch - patch.mean(axis=0, keepdims=True)
    norm = float(np.linalg.norm(centered))
    if norm < 1e-5:
        return np.zeros_like(centered), 0.0
    return (centered / norm).astype(np.float32), norm


def decode_audio_file(path: Path, ffmpeg_bin: str | None = None) -> np.ndarray:
    """Decode any audio/video file to 8 kHz mono float32 PCM (in-process via PyAV, FFmpeg fallback)."""
    if av is not None:
        chunks: list[np.ndarray] = []
        resampler = av.AudioResampler(format="flt", layout="mono", rate=SAMPLE_RATE)
        with av.open(str(path)) as container:
            audio_streams = [s for s in container.streams if s.type == "audio"]
            if not audio_streams:
                raise RuntimeError(f"Geen audiospoor gevonden in {path.name}")
            stream = audio_streams[0]
            for frame in container.decode(stream):
                for rframe in resampler.resample(frame):
                    arr = rframe.to_ndarray().reshape(-1).astype(np.float32, copy=False)
                    if len(arr):
                        chunks.append(arr.copy())
            for rframe in resampler.resample(None):
                arr = rframe.to_ndarray().reshape(-1).astype(np.float32, copy=False)
                if len(arr):
                    chunks.append(arr.copy())
        if not chunks:
            return np.empty(0, dtype=np.float32)
        return np.concatenate(chunks).astype(np.float32, copy=False)

    ff = ffmpeg_bin or find_ffmpeg()
    cmd = [
        ff,
        "-hide_banner",
        "-loglevel",
        "error",
        "-i",
        str(path),
        "-vn",
        "-ac",
        "1",
        "-ar",
        str(SAMPLE_RATE),
        "-f",
        "f32le",
        "pipe:1",
    ]
    proc = subprocess.run(cmd, capture_output=True, check=False)
    if proc.returncode != 0:
        err = proc.stderr.decode("utf-8", errors="replace").strip()
        raise RuntimeError(f"FFmpeg fout bij {path.name}: {err}")
    audio = np.frombuffer(proc.stdout, dtype=np.float32).copy()
    return audio


def trim_silence(audio: np.ndarray, threshold_ratio: float = 0.015, pad_seconds: float = 0.08) -> np.ndarray:
    """Trim leading and trailing near-silence from a jingle recording."""
    if len(audio) == 0:
        return audio
    peak = float(np.max(np.abs(audio)))
    if peak < 1e-5:
        return audio
    mask = np.abs(audio) >= (peak * threshold_ratio)
    indices = np.flatnonzero(mask)
    if len(indices) == 0:
        return audio
    pad = int(pad_seconds * SAMPLE_RATE)
    start = max(0, int(indices[0]) - pad)
    end = min(len(audio), int(indices[-1]) + 1 + pad)
    return audio[start:end]


@dataclass
class JingleTemplate:
    kind: str  # "intro" or "outro"
    name: str
    path: Path
    duration_seconds: float
    pattern: np.ndarray  # shape (T, N_BANDS), already normalized
    n_frames: int
    is_core: bool = False

    def to_dict(self) -> dict[str, Any]:
        return {
            "kind": self.kind,
            "name": self.name,
            "duration_seconds": round(self.duration_seconds, 2),
            "frames": self.n_frames,
        }


class JingleDetector:
    """Real-time sliding-window spectral template matcher for intro & outro jingles."""

    def __init__(self) -> None:
        self.intro_templates: list[JingleTemplate] = []
        self.outro_templates: list[JingleTemplate] = []
        self.wave = WaveformJingleDetector()
        self._pcm_tail = np.empty(0, dtype=np.float32)
        self._frame_buffer = np.empty((0, N_BANDS), dtype=np.float32)
        self._energy_buffer = np.empty(0, dtype=np.float32)
        self._max_frames = 400  # updated on reload
        self.load_errors: list[str] = []

    def reload_templates(self) -> dict[str, Any]:
        """Load all audio/video files from jingles/intro and jingles/outro."""
        ensure_bundled_jingles()

        ffmpeg_bin = None if av is not None else find_ffmpeg()
        self.load_errors = []
        intros: list[JingleTemplate] = []
        outros: list[JingleTemplate] = []
        wave = WaveformJingleDetector()

        for kind, folder, target in (
            ("intro", INTRO_DIR, intros),
            ("outro", OUTRO_DIR, outros),
        ):
            files = sorted(
                p for p in folder.iterdir()
                if p.is_file() and p.suffix.lower() in AUDIO_EXTENSIONS
            )
            for path in files:
                try:
                    raw = decode_audio_file(path, ffmpeg_bin)
                    trimmed = trim_silence(raw)
                    duration = len(trimmed) / SAMPLE_RATE
                    wave.add_template(kind, path.name, trimmed)
                    # For longer intro jingles (>= 5.2s, like the 7.4s Radio 2 STER intro),
                    # extract the clean central melody (2.5s .. len - 1.4s). This removes both
                    # leading DJ talk-over and the trailing fade-to-silence that otherwise causes
                    # false positives on song endings and gaps between commercial spots.
                    use_audio = trimmed
                    use_name = path.name
                    if kind == "intro" and duration >= 5.2:
                        core_start = int(2.5 * SAMPLE_RATE)
                        core_end = len(trimmed) - int(1.4 * SAMPLE_RATE)
                        if core_end - core_start >= int(2.4 * SAMPLE_RATE):
                            use_audio = trimmed[core_start:core_end]
                            use_name = f"{path.name} (kern)"

                    frames = compute_log_mel_frames(use_audio)
                    if len(frames) < 10:
                        self.load_errors.append(f"{path.name}: te kort om te analyseren")
                        continue
                    pattern, norm = normalize_patch(frames)
                    if norm < 1e-4:
                        self.load_errors.append(f"{path.name}: geen hoorbaar geluid gevonden")
                        continue
                    use_duration = len(use_audio) / SAMPLE_RATE
                    target.append(
                        JingleTemplate(
                            kind=kind,
                            name=use_name,
                            path=path,
                            duration_seconds=use_duration,
                            pattern=pattern,
                            n_frames=len(frames),
                            is_core=False,
                        )
                    )
                    logger.info(
                        "Jingle geladen: [%s] %s (%.2fs, %d frames)",
                        kind,
                        use_name,
                        use_duration,
                        len(frames),
                    )
                except Exception as exc:
                    msg = f"{path.name}: {exc}"
                    logger.warning("Kon jingle niet laden: %s", msg)
                    self.load_errors.append(msg)

        self.intro_templates = intros
        self.outro_templates = outros
        self.wave = wave
        longest = max(
            [t.n_frames for t in (intros + outros)] or [250]
        )
        self._max_frames = longest + 160  # keep ~5s extra headroom
        self.reset_stream_state()
        return self.list_jingles()

    def reset_stream_state(self) -> None:
        self._pcm_tail = np.empty(0, dtype=np.float32)
        self._frame_buffer = np.empty((0, N_BANDS), dtype=np.float32)
        self._energy_buffer = np.empty(0, dtype=np.float32)
        self.wave.reset_stream_state()

    def list_jingles(self) -> dict[str, Any]:
        return {
            "intro": [t.to_dict() for t in self.intro_templates if not t.is_core],
            "outro": [t.to_dict() for t in self.outro_templates if not t.is_core],
            "errors": list(self.load_errors),
        }

    def process_pcm(self, pcm_chunk: np.ndarray) -> dict[str, Any]:
        """Run both detection methods; the stream manager decides which one may switch."""
        result = self._process_classic(pcm_chunk)
        result["wave"] = self.wave.process_pcm(pcm_chunk)
        return result

    def _process_classic(self, pcm_chunk: np.ndarray) -> dict[str, Any]:
        """Feed a chunk of 8 kHz mono float32 samples and return peak intro/outro scores."""
        if len(pcm_chunk) == 0:
            return {
                "intro_score": 0.0,
                "intro_full_score": 0.0,
                "intro_core_score": 0.0,
                "intro_name": "",
                "outro_score": 0.0,
                "outro_full_score": 0.0,
                "outro_core_score": 0.0,
                "outro_name": "",
                "audio_level": 0.0,
                "min_rms": 0.0,
                "silence_ms": 0,
                "spectral_flux": 0.0,
                "crest": 0.0,
            }

        combined = np.concatenate([self._pcm_tail, pcm_chunk])
        new_frames = compute_log_mel_frames(combined)
        n_new = len(new_frames)

        if n_new > 0:
            consumed = n_new * HOP_LENGTH
            self._pcm_tail = combined[consumed:]

            # Compute per-frame RMS energy for silence gating
            stride = combined.strides[0]
            frame_views = np.lib.stride_tricks.as_strided(
                combined,
                shape=(n_new, N_FFT),
                strides=(HOP_LENGTH * stride, stride),
            )
            frame_rms = np.sqrt(np.mean(frame_views ** 2, axis=1)).astype(np.float32)

            if len(self._frame_buffer) == 0:
                self._frame_buffer = new_frames
                self._energy_buffer = frame_rms
            else:
                self._frame_buffer = np.vstack([self._frame_buffer, new_frames])
                self._energy_buffer = np.concatenate([self._energy_buffer, frame_rms])

            if len(self._frame_buffer) > self._max_frames:
                excess = len(self._frame_buffer) - self._max_frames
                self._frame_buffer = self._frame_buffer[excess:]
                self._energy_buffer = self._energy_buffer[excess:]
        else:
            self._pcm_tail = combined

        audio_level = float(np.sqrt(np.mean(pcm_chunk ** 2)))
        peak_amp = float(np.max(np.abs(pcm_chunk)))
        crest = peak_amp / max(audio_level, 1e-5) if audio_level > 1e-4 else 0.0
        buf_len = len(self._frame_buffer)

        # Evaluate at every newly added frame alignment so we always capture the exact peak
        if n_new <= 0:
            return {
                "intro_score": 0.0,
                "intro_full_score": 0.0,
                "intro_core_score": 0.0,
                "intro_name": "",
                "outro_score": 0.0,
                "outro_full_score": 0.0,
                "outro_core_score": 0.0,
                "outro_name": "",
                "audio_level": min(1.0, audio_level * 4.0),
                "min_rms": round(audio_level, 4),
                "silence_ms": 0,
                "spectral_flux": 0.0,
                "crest": round(crest, 2),
            }

        silence_ms = int(np.sum(frame_rms < 0.015)) * int(round(HOP_LENGTH * 1000.0 / SAMPLE_RATE))
        min_rms = float(np.min(frame_rms))
        if n_new >= 2:
            diffs = np.diff(new_frames, axis=0)
            spectral_flux = float(np.mean(np.linalg.norm(diffs, axis=1)))
        else:
            spectral_flux = 0.0

        end_positions = list(range(max(0, buf_len - n_new), buf_len))

        intro_score, intro_name, intro_full, intro_core = self._score_group(self.intro_templates, end_positions)
        outro_score, outro_name, outro_full, outro_core = self._score_group(self.outro_templates, end_positions)

        return {
            "intro_score": round(intro_score, 4),
            "intro_full_score": round(intro_full, 4),
            "intro_core_score": round(intro_core, 4),
            "intro_name": intro_name,
            "outro_score": round(outro_score, 4),
            "outro_full_score": round(outro_full, 4),
            "outro_core_score": round(outro_core, 4),
            "outro_name": outro_name,
            "audio_level": round(min(1.0, audio_level * 2.2), 3),
            "min_rms": round(min_rms, 4),
            "silence_ms": silence_ms,
            "spectral_flux": round(spectral_flux, 3),
            "crest": round(crest, 2),
        }

    def _score_group(
        self, templates: list[JingleTemplate], end_positions: list[int]
    ) -> tuple[float, str, float, float]:
        best_score = 0.0
        best_name = ""
        best_full = 0.0
        best_core = 0.0
        buf = self._frame_buffer
        eng = self._energy_buffer

        for tpl in templates:
            t_len = tpl.n_frames
            tpl_best = 0.0
            for end_idx in end_positions:
                end_exclusive = end_idx + 1
                start_idx = end_exclusive - t_len
                if start_idx < 0:
                    continue

                # Skip near-silent windows to avoid amplifying background noise
                mean_rms = float(np.mean(eng[start_idx:end_exclusive]))
                if mean_rms < 0.003:
                    continue

                window = buf[start_idx:end_exclusive]
                centered = window - window.mean(axis=0, keepdims=True)
                norm = float(np.linalg.norm(centered))
                if norm < 1e-4:
                    continue

                score = float(np.sum(centered * tpl.pattern) / norm)
                if score > tpl_best:
                    tpl_best = score

            if tpl.is_core:
                if tpl_best > best_core:
                    best_core = tpl_best
            else:
                if tpl_best > best_full:
                    best_full = tpl_best

            if tpl_best > best_score:
                best_score = tpl_best
                best_name = tpl.name

        return (
            max(0.0, min(1.0, best_score)),
            best_name,
            max(0.0, min(1.0, best_full)),
            max(0.0, min(1.0, best_core)),
        )
