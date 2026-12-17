from __future__ import annotations

import re
import unicodedata
from pathlib import Path
from typing import Any

from .config import BUNDLE_DIR

_RE_PARENS = re.compile(r"\([^)]*\)|\[[^\]]*\]")
_RE_DASH_SUFFIX = re.compile(
    r"\s+-\s+(?:\d{4}\s+)?(?:remaster(?:ed)?|radio edit|single version|album version|live|mono|stereo|edit|remix|version|acoustic|deluxe|anniversary).*$",
    re.IGNORECASE,
)
_RE_FEAT = re.compile(r"\b(?:feat\.?|ft\.?|featuring|with|met|&|and|x|\+)\b.*$", re.IGNORECASE)
_RE_NON_ALNUM = re.compile(r"[^a-z0-9]+")


def _strip_accents(s: str) -> str:
    nfkd = unicodedata.normalize("NFD", s)
    return "".join(ch for ch in nfkd if unicodedata.category(ch) != "Mn")


def _norm(s: str) -> str:
    return _RE_NON_ALNUM.sub(" ", _strip_accents(s).lower()).strip()


def _clean_title(title: str) -> str:
    t = _RE_PARENS.sub(" ", title)
    t = _RE_DASH_SUFFIX.sub("", t)
    return _norm(t)


def _clean_artist(artist: str) -> str:
    a = _RE_FEAT.sub("", artist)
    n = _norm(a)
    if n.startswith("the "):
        n = n[4:]
    return n


class Top2000History:
    """Offline lookup of official NPO Radio 2 Top 2000 peak positions (1999-2026)."""

    def __init__(self) -> None:
        self._by_exact: dict[tuple[str, str], dict[str, Any]] = {}
        self._by_title: dict[str, list[tuple[str, dict[str, Any]]]] = {}
        self._load()

    def _load(self) -> None:
        candidates = [
            BUNDLE_DIR / "app" / "data" / "top2000_peaks.tsv",
            Path(__file__).resolve().parent / "data" / "top2000_peaks.tsv",
            BUNDLE_DIR / "android-app" / "app" / "src" / "main" / "assets" / "top2000_peaks.tsv",
        ]
        path = next((p for p in candidates if p.exists()), None)
        if path is None:
            return
        with path.open("r", encoding="utf-8") as f:
            for line in f:
                parts = line.rstrip("\n").split("\t")
                if len(parts) < 6:
                    continue
                try:
                    artist_raw, title_raw = parts[0], parts[1]
                    info = {
                        "best_position": int(parts[2]),
                        "best_year": int(parts[3]),
                        "appearances": int(parts[4]),
                        "last_year": int(parts[5]),
                    }
                except ValueError:
                    continue
                na = _clean_artist(artist_raw)
                nt = _clean_title(title_raw)
                if not nt:
                    continue
                key = (na, nt)
                prev = self._by_exact.get(key)
                if prev is None or info["best_position"] < prev["best_position"]:
                    self._by_exact[key] = info
                self._by_title.setdefault(nt, []).append((na, info))

    def lookup(self, artist: str, title: str) -> dict[str, Any] | None:
        if not title:
            return None
        na = _clean_artist(artist or "")
        nt = _clean_title(title)
        if not nt:
            return None
        hit = self._by_exact.get((na, nt))
        if hit is not None:
            return hit
        cands = self._by_title.get(nt)
        if not cands:
            return None
        if na:
            for ca, info in cands:
                if ca and (ca in na or na in ca):
                    return info
        if len(cands) == 1:
            return cands[0][1]
        return None


_cached_2026: list[dict[str, Any]] | None = None


def load_top2000_2026() -> list[dict[str, Any]]:
    """Load the official 2026 Top 2000 edition (2,000 tracks with broadcast day/hour and delta)."""
    global _cached_2026
    if _cached_2026 is not None:
        return _cached_2026

    candidates = [
        BUNDLE_DIR / "app" / "data" / "top2000_2026.tsv",
        Path(__file__).resolve().parent / "data" / "top2000_2026.tsv",
        BUNDLE_DIR / "android-app" / "app" / "src" / "main" / "assets" / "top2000_2026.tsv",
    ]
    path = next((p for p in candidates if p.exists()), None)
    if path is None:
        return []

    items: list[dict[str, Any]] = []
    with path.open("r", encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) < 8:
                continue
            try:
                pos = int(parts[0])
                prev = int(parts[1])
                bunix = int(parts[4])
            except ValueError:
                continue
            ptype = parts[2].strip()
            btime = parts[3].strip()
            artist = parts[5].strip()
            title = parts[6].strip()
            cover = parts[7].strip()

            day = 31
            if "-12-" in btime:
                try:
                    day = int(btime.split("-12-", 1)[1][:2])
                except ValueError:
                    day = 31
            hhmm = btime.split("T", 1)[1][:5] if "T" in btime else "00:00"
            try:
                hour = int(hhmm[:2])
            except ValueError:
                hour = 0

            items.append(
                {
                    "position": pos,
                    "previous": prev,
                    "delta": (prev - pos) if prev > 0 else 0,
                    "type": ptype,
                    "day": day,
                    "hour": hour,
                    "time": hhmm,
                    "unix": bunix,
                    "artist": artist,
                    "title": title,
                    "cover_url": cover,
                }
            )
    _cached_2026 = items
    return items

