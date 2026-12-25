"""Start het gebouwde programma en controleer pagina, jingles en livestream.

Gebruik: python packaging/smoke_test.py <pad-naar-programma>
"""
import json
import os
import subprocess
import sys
import time
import urllib.request

PORT = "8765"
BASE = f"http://127.0.0.1:{PORT}"


def get(path: str) -> bytes:
    with urllib.request.urlopen(BASE + path, timeout=5) as resp:
        return resp.read()


def main() -> None:
    env = {**os.environ, "TOP2000_PORT": PORT, "TOP2000_NO_BROWSER": "1"}
    proc = subprocess.Popen([sys.argv[1]], env=env, stdin=subprocess.DEVNULL)
    state: dict = {}
    try:
        deadline = time.time() + 75
        while time.time() < deadline:
            if proc.poll() is not None:
                sys.exit(f"Programma stopte zelf met code {proc.returncode}")
            try:
                state = json.loads(get("/api/state"))
                if state["stream_status"] == "live" and state["audio_level"] > 0:
                    break
            except OSError:
                pass
            time.sleep(1)
        else:
            sys.exit(f"Geen live geluid binnen 75 s: {state.get('stream_status')} {state.get('stream_error')}")

        assert b'id="guideOverlay"' in get("/"), "uitleg ontbreekt in de pagina"
        jingles = json.loads(get("/api/jingles"))
        assert jingles["intro"] and jingles["outro"] and not jingles["errors"], jingles
        assert json.loads(get("/api/top2000/2026")), "Top 2000-lijst ontbreekt"
        print("OK: pagina, uitleg, jingles, Top 2000-lijst en live geluid werken")
    finally:
        if sys.platform == "win32":
            subprocess.run(["taskkill", "/F", "/T", "/PID", str(proc.pid)], check=False)
        else:
            proc.terminate()
        proc.wait(timeout=15)


if __name__ == "__main__":
    main()
