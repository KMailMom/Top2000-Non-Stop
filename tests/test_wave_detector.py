"""Draaien vanuit de projectmap: python -m unittest discover -s tests"""
import sys
import unittest
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from app.detector import SAMPLE_RATE, decode_audio_file, trim_silence  # noqa: E402
from app.wave_detector import WaveformJingleDetector  # noqa: E402

ROOT = Path(__file__).resolve().parent.parent
PCM = {k: trim_silence(decode_audio_file(ROOT / "jingles" / k / f"{k}.mp4")) for k in ("intro", "outro")}


def hits(seconds: int, noise: float, *parts: tuple[int, str]) -> list[dict]:
    x = np.random.default_rng(7).uniform(-0.5, 0.5, seconds * SAMPLE_RATE).astype(np.float32) * noise
    for start, kind in parts:
        x[start * SAMPLE_RATE :][: len(PCM[kind])] += PCM[kind] * 0.5
    det = WaveformJingleDetector()
    for kind, pcm in PCM.items():
        det.add_template(kind, kind, pcm)
    return [e for i in range(0, len(x), 1700) for e in det.process_pcm(x[i : i + 1700])["events"]]


class WaveformDetectorTest(unittest.TestCase):
    def test_finds_lead_intro_and_outro_once_in_order(self):
        found = hits(30, 0.05, (4, "intro"), (18, "outro"))
        self.assertEqual([e["kind"] for e in found], ["lead", "intro", "outro"])
        self.assertTrue(all(e["score"] > 0.7 for e in found), found)

    def test_noise_and_silence_give_no_hits(self):
        self.assertEqual(hits(30, 0.6), [])
        self.assertEqual(hits(10, 0.0), [])


if __name__ == "__main__":
    unittest.main()
