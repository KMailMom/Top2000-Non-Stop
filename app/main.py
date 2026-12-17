from __future__ import annotations

import asyncio
import logging
import os
from contextlib import asynccontextmanager
from typing import Any

from fastapi import FastAPI, HTTPException, Response, WebSocket, WebSocketDisconnect
from fastapi.responses import FileResponse, StreamingResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel

from .config import STATIC_DIR
from .sonos_controller import get_local_ip_for_target
from .stream_manager import RadioStreamManager
from .top2000_history import load_top2000_2026

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s [%(levelname)s] %(name)s: %(message)s",
)

manager = RadioStreamManager()


@asynccontextmanager
async def lifespan(app: FastAPI):
    await manager.start()
    yield
    await manager.stop()


app = FastAPI(title="NPO Radio 2 Reclame-Vervanger", lifespan=lifespan)


@app.middleware("http")
async def disable_static_cache(request, call_next):
    response = await call_next(request)
    if request.url.path in ("/", "/callback") or request.url.path.startswith("/static/"):
        response.headers["Cache-Control"] = "no-store, no-cache, must-revalidate"
        response.headers["Pragma"] = "no-cache"
    return response


app.mount("/static", StaticFiles(directory=str(STATIC_DIR)), name="static")


class ModeRequest(BaseModel):
    mode: str


class SonosVolumeRequest(BaseModel):
    speaker_ip: str
    volume: int


class SonosSpeakerRequest(BaseModel):
    speaker_ip: str


@app.get("/")
@app.get("/callback")
async def serve_index():
    return FileResponse(str(STATIC_DIR / "index.html"))


PUBLIC_WEB_MODE = os.environ.get("PUBLIC_WEB_MODE", "").lower() in ("1", "true", "yes")


@app.get("/api/state")
async def get_state():
    snap = manager.get_snapshot()
    snap["public_web_mode"] = PUBLIC_WEB_MODE
    return snap


@app.get("/api/config")
async def get_config():
    cfg = dict(manager.config)
    cfg["public_web_mode"] = PUBLIC_WEB_MODE
    return cfg


@app.post("/api/config")
async def update_config(payload: dict[str, Any]):
    updated = manager.update_config(payload)
    return {"ok": True, "config": updated}


@app.get("/api/jingles")
async def list_jingles():
    return manager.detector.list_jingles()


@app.post("/api/jingles/reload")
async def reload_jingles():
    try:
        info = manager.load_jingles()
        return {"ok": True, "jingles": info}
    except Exception as exc:
        raise HTTPException(status_code=500, detail=str(exc))


@app.post("/api/mode")
async def set_mode(req: ModeRequest):
    try:
        snapshot = manager.set_manual_mode(req.mode)
        return {"ok": True, "state": snapshot}
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc))


@app.post("/api/simulate/{kind}")
async def simulate(kind: str):
    try:
        snapshot = manager.simulate_detection(kind)
        return {"ok": True, "state": snapshot}
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc))


@app.post("/api/stream/restart")
async def restart_stream():
    await manager.restart_stream()
    return {"ok": True}


@app.get("/api/sonos/discover")
async def sonos_discover(manual_ip: str = ""):
    speakers = await asyncio.to_thread(manager.sonos.discover_speakers, manual_ip)
    lan_ip = ""
    if speakers:
        try:
            lan_ip = get_local_ip_for_target(speakers[0]["ip"])
        except Exception:
            pass
    return {"speakers": speakers, "lan_ip": lan_ip, "port": manager.server_port}


@app.get("/api/sonos/favorites")
async def sonos_favorites(speaker_ip: str):
    if not speaker_ip:
        raise HTTPException(status_code=400, detail="speaker_ip ontbreekt")
    try:
        favs = await asyncio.to_thread(manager.sonos.list_favorites, speaker_ip)
        return {"favorites": favs}
    except Exception as exc:
        raise HTTPException(status_code=500, detail=str(exc))


@app.post("/api/sonos/start")
async def sonos_start():
    try:
        res = await manager.start_sonos_playback()
        return {"ok": True, "result": res, "sonos_active": manager.sonos_active}
    except Exception as exc:
        raise HTTPException(status_code=400, detail=str(exc))


@app.post("/api/sonos/stop")
async def sonos_stop():
    await manager.stop_sonos_playback()
    return {"ok": True, "sonos_active": manager.sonos_active}


@app.post("/api/sonos/volume")
async def sonos_volume(req: SonosVolumeRequest):
    try:
        vol = await asyncio.to_thread(manager.sonos.set_volume, req.speaker_ip, req.volume)
        return {"ok": True, "volume": vol}
    except Exception as exc:
        raise HTTPException(status_code=400, detail=str(exc))


@app.post("/api/sonos/next")
async def sonos_next(req: SonosSpeakerRequest):
    try:
        await asyncio.to_thread(manager.sonos.next_track, req.speaker_ip)
        await asyncio.sleep(0.6)
        np = await manager.poll_sonos_now_playing_once()
        return {"ok": True, "now_playing": np}
    except Exception as exc:
        raise HTTPException(status_code=400, detail=str(exc))


@app.post("/api/sonos/previous")
async def sonos_previous(req: SonosSpeakerRequest):
    try:
        await asyncio.to_thread(manager.sonos.previous_track, req.speaker_ip)
        await asyncio.sleep(0.6)
        np = await manager.poll_sonos_now_playing_once()
        return {"ok": True, "now_playing": np}
    except Exception as exc:
        raise HTTPException(status_code=400, detail=str(exc))


@app.get("/api/top2000/lookup")
async def top2000_lookup(artist: str = "", title: str = ""):
    return {"peak": manager.top2000.lookup(artist, title)}


@app.get("/api/top2000/2026")
async def top2000_edition_2026():
    return {"tracks": load_top2000_2026()}


@app.head("/api/radio-stream")
async def radio_stream_head():
    return Response(
        status_code=200,
        media_type="audio/mpeg",
        headers={
            "Cache-Control": "no-store, no-cache, must-revalidate",
            "Pragma": "no-cache",
            "icy-name": "NPO Radio 2 (Reclame-Vervanger)",
        },
    )


@app.get("/api/radio-stream")
async def radio_stream():
    """Serve the delayed high-quality NPO Radio 2 MP3 stream to browser and Sonos."""
    async def generator():
        async for chunk in manager.audio_buffer.stream_delayed(
            lambda: manager.config.get("delay_seconds", 4.0)
        ):
            yield chunk

    return StreamingResponse(
        generator(),
        media_type="audio/mpeg",
        headers={
            "Cache-Control": "no-store, no-cache, must-revalidate",
            "Pragma": "no-cache",
            "X-Content-Type-Options": "nosniff",
            "icy-name": "NPO Radio 2 (Reclame-Vervanger)",
        },
    )


@app.websocket("/ws")
async def websocket_endpoint(ws: WebSocket):
    await ws.accept()
    q = manager.register_ws()
    try:
        snap = manager.get_snapshot()
        snap["config"] = {**snap["config"], "public_web_mode": PUBLIC_WEB_MODE}
        await ws.send_json(snap)
        while True:
            msg = await q.get()
            await ws.send_json(msg)
    except WebSocketDisconnect:
        pass
    except asyncio.CancelledError:
        pass
    except Exception:
        pass
    finally:
        manager.unregister_ws(q)
