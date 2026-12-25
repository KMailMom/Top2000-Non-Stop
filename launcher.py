from __future__ import annotations

import multiprocessing
import os
import socket
import sys
import threading
import time
import webbrowser

import uvicorn

from app.config import BASE_DIR, CONFIG_PATH, IS_FROZEN, find_lan_ip
from app.main import app as fastapi_app

PORT = int(os.environ.get("TOP2000_PORT", "8000"))
URL = f"http://127.0.0.1:{PORT}"
NO_BROWSER = os.environ.get("TOP2000_NO_BROWSER", "").lower() in ("1", "true", "yes")


def _port_in_use(host: str, port: int) -> bool:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.settimeout(0.5)
        return s.connect_ex((host, port)) == 0


def _open_browser_when_ready() -> None:
    for _ in range(30):
        if _port_in_use("127.0.0.1", PORT):
            break
        time.sleep(0.25)
    try:
        webbrowser.open(URL)
    except Exception:
        pass


def main() -> None:
    multiprocessing.freeze_support()
    print("=" * 62)
    print("   Top 2000 Non-Stop  |  NPO Radio 2 Reclame-Vervanger")
    print("=" * 62)
    print(f"  Webinterface : {URL}")
    if IS_FROZEN:
        print(f"  Instellingen : {CONFIG_PATH}")
        print(f"  Gegevensmap  : {BASE_DIR}")
    print()
    print("  ZO GEBRUIK JE HET")
    print("  1. Je browser opent vanzelf. Gebeurt dat niet? Open dan zelf:")
    print(f"     {URL}")
    lan_ip = find_lan_ip()
    if lan_ip:
        print("     Op je telefoon (zelfde wifi, handig bij Sonos):")
        print(f"     http://{lan_ip}:{PORT}")
    print("  2. Volg daar de uitleg en de korte instelhulp.")
    print("  3. Klik op Play. Bij reclame schakelt de app vanzelf over.")
    print()
    print("  Laat dit venster open en je computer aan zolang je luistert.")
    print("  Stoppen? Sluit dit venster (of druk op Ctrl+C).")
    print("=" * 62)
    print()

    if _port_in_use("127.0.0.1", PORT):
        print(f"Poort {PORT} is al in gebruik — ik open {URL} direct in je browser.")
        webbrowser.open(URL)
        time.sleep(3)
        return

    if not NO_BROWSER:
        threading.Thread(target=_open_browser_when_ready, daemon=True).start()

    try:
        uvicorn.run(
            fastapi_app,
            host="0.0.0.0",
            port=PORT,
            log_level="info",
            access_log=False,
        )
    except KeyboardInterrupt:
        print("\nTop 2000 Non-Stop gestopt.")
    except Exception as exc:
        print(f"\nFout bij starten: {exc}")
        if IS_FROZEN:
            try:
                input("\nDruk op Enter om dit venster te sluiten...")
            except EOFError:
                pass
        sys.exit(1)


if __name__ == "__main__":
    main()
