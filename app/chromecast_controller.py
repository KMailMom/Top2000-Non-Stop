from __future__ import annotations

import json
import logging
import socket
import ssl
import struct
import threading
import time
import urllib.request
from typing import Any

from .sonos_controller import get_local_ip_for_target

logger = logging.getLogger(__name__)

SENDER_ID = "sender-0"
RECEIVER_ID = "receiver-0"
NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
NS_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
NS_RECEIVER = "urn:x-cast:com.google.cast.receiver"
NS_MEDIA = "urn:x-cast:com.google.cast.media"
NS_SPOTIFY = "urn:x-cast:com.spotify.chromecast.secure.v1"

DEFAULT_MEDIA_RECEIVER_APP_ID = "CC1AD845"
SPOTIFY_CAST_APP_ID = "CC32E753"


# ---------- Lightweight CASTV2 Protobuf Codec (zero external dependencies) ----------
def _encode_varint(value: int) -> bytes:
    v = value & 0xFFFFFFFFFFFFFFFF
    out = bytearray()
    while True:
        if (v & ~0x7F) == 0:
            out.append(v)
            return bytes(out)
        out.append((v & 0x7F) | 0x80)
        v >>= 7


def _decode_varint(buf: bytes, pos: int) -> tuple[int, int]:
    result = 0
    shift = 0
    n = len(buf)
    while pos < n and shift < 64:
        b = buf[pos]
        pos += 1
        result |= (b & 0x7F) << shift
        if (b & 0x80) == 0:
            return result, pos
        shift += 7
    raise ValueError("Truncated protobuf varint")


def encode_cast_message(
    source_id: str,
    destination_id: str,
    namespace: str,
    payload_utf8: str,
    protocol_version: int = 0,
    payload_type: int = 0,
) -> bytes:
    out = bytearray()
    # field 1: protocol_version (varint)
    out.extend(_encode_varint((1 << 3) | 0))
    out.extend(_encode_varint(protocol_version))
    # field 2..4: source_id, destination_id, namespace (UTF-8 strings)
    for field_num, text in ((2, source_id), (3, destination_id), (4, namespace)):
        raw = text.encode("utf-8")
        out.extend(_encode_varint((field_num << 3) | 2))
        out.extend(_encode_varint(len(raw)))
        out.extend(raw)
    # field 5: payload_type (varint, 0 = STRING)
    out.extend(_encode_varint((5 << 3) | 0))
    out.extend(_encode_varint(payload_type))
    # field 6: payload_utf8
    if payload_type == 0:
        raw = payload_utf8.encode("utf-8")
        out.extend(_encode_varint((6 << 3) | 2))
        out.extend(_encode_varint(len(raw)))
        out.extend(raw)
    return bytes(out)


def decode_cast_message(buf: bytes) -> dict[str, Any]:
    msg: dict[str, Any] = {
        "protocol_version": 0,
        "source_id": "",
        "destination_id": "",
        "namespace": "",
        "payload_type": 0,
        "payload_utf8": "",
    }
    pos = 0
    n = len(buf)
    while pos < n:
        tag, pos = _decode_varint(buf, pos)
        field_num = tag >> 3
        wire_type = tag & 0x07
        if wire_type == 0:
            val, pos = _decode_varint(buf, pos)
            if field_num == 1:
                msg["protocol_version"] = val
            elif field_num == 5:
                msg["payload_type"] = val
        elif wire_type == 2:
            size, pos = _decode_varint(buf, pos)
            if size < 0 or pos + size > n:
                raise ValueError("Invalid protobuf length")
            chunk = buf[pos : pos + size]
            pos += size
            if field_num == 2:
                msg["source_id"] = chunk.decode("utf-8", errors="replace")
            elif field_num == 3:
                msg["destination_id"] = chunk.decode("utf-8", errors="replace")
            elif field_num == 4:
                msg["namespace"] = chunk.decode("utf-8", errors="replace")
            elif field_num == 6:
                msg["payload_utf8"] = chunk.decode("utf-8", errors="replace")
        elif wire_type == 1:
            pos += 8
        elif wire_type == 5:
            pos += 4
        else:
            raise ValueError(f"Unsupported wire type {wire_type}")
    return msg


def _recv_exact(sock: socket.socket, length: int) -> bytes | None:
    chunks = bytearray()
    while len(chunks) < length:
        data = sock.recv(length - len(chunks))
        if not data:
            return None
        chunks.extend(data)
    return bytes(chunks)


def _write_framed(sock: socket.socket, source_id: str, destination_id: str, namespace: str, payload: dict[str, Any]) -> None:
    raw = encode_cast_message(source_id, destination_id, namespace, json.dumps(payload, separators=(",", ":")))
    sock.sendall(struct.pack(">I", len(raw)) + raw)


def _read_framed(sock: socket.socket) -> dict[str, Any] | None:
    hdr = _recv_exact(sock, 4)
    if not hdr:
        return None
    (frame_len,) = struct.unpack(">I", hdr)
    if frame_len <= 0 or frame_len > 1024 * 1024:
        raise ValueError(f"Invalid CASTV2 frame length {frame_len}")
    body = _recv_exact(sock, frame_len)
    if not body:
        return None
    return decode_cast_message(body)


# ---------- Lightweight Pure-Python mDNS Discovery for _googlecast._tcp.local. ----------
def _encode_dns_name(name: str) -> bytes:
    parts = [p.encode("utf-8") for p in name.strip(".").split(".") if p]
    return b"".join(bytes([len(p)]) + p for p in parts) + b"\x00"


def _decode_dns_name(packet: bytes, offset: int) -> tuple[str, int]:
    labels: list[str] = []
    jumped = False
    orig_next = offset
    seen: set[int] = set()
    n = len(packet)
    while offset < n:
        if offset in seen:
            break
        seen.add(offset)
        length = packet[offset]
        if length == 0:
            offset += 1
            break
        if (length & 0xC0) == 0xC0:
            if offset + 1 >= n:
                break
            ptr = ((length & 0x3F) << 8) | packet[offset + 1]
            if not jumped:
                orig_next = offset + 2
                jumped = True
            offset = ptr
        else:
            offset += 1
            labels.append(packet[offset : offset + length].decode("utf-8", errors="replace"))
            offset += length
    return ".".join(labels), (orig_next if jumped else offset)


def _build_mdns_ptr_query(service: str = "_googlecast._tcp.local.") -> bytes:
    # Header: ID=0, Flags=0, QDCOUNT=1, AN=0, NS=0, AR=0
    header = struct.pack(">HHHHHH", 0, 0, 1, 0, 0, 0)
    # Question: QNAME + QTYPE=PTR(12) + QCLASS=IN(1) with unicast-response bit (0x8001)
    q = _encode_dns_name(service) + struct.pack(">HH", 12, 0x8001)
    return header + q


def _parse_mdns_packet(
    packet: bytes,
    srv_map: dict[str, tuple[str, int]],
    txt_map: dict[str, dict[str, str]],
    a_map: dict[str, str],
) -> None:
    if len(packet) < 12:
        return
    _, _, qdcount, ancount, nscount, arcount = struct.unpack(">HHHHHH", packet[:12])
    pos = 12
    for _ in range(qdcount):
        _, pos = _decode_dns_name(packet, pos)
        pos += 4
        if pos > len(packet):
            return
    total_rr = ancount + nscount + arcount
    for _ in range(total_rr):
        if pos >= len(packet):
            break
        name, pos = _decode_dns_name(packet, pos)
        if pos + 10 > len(packet):
            break
        rtype, _, _, rdlength = struct.unpack(">HHIH", packet[pos : pos + 10])
        pos += 10
        rdata_start = pos
        rdata_end = pos + rdlength
        if rdata_end > len(packet):
            break

        if rtype == 33 and rdlength >= 6:  # SRV
            _, _, port = struct.unpack(">HHH", packet[rdata_start : rdata_start + 6])
            target, _ = _decode_dns_name(packet, rdata_start + 6)
            srv_map[name.lower()] = (target.lower(), port)
        elif rtype == 16:  # TXT
            kv: dict[str, str] = {}
            p = rdata_start
            while p < rdata_end:
                ln = packet[p]
                p += 1
                if p + ln > rdata_end:
                    break
                entry = packet[p : p + ln].decode("utf-8", errors="replace")
                p += ln
                if "=" in entry:
                    k, v = entry.split("=", 1)
                    kv[k] = v
            if kv:
                txt_map[name.lower()] = kv
        elif rtype == 1 and rdlength == 4:  # A
            ip = socket.inet_ntoa(packet[rdata_start:rdata_end])
            a_map[name.lower()] = ip
        pos = rdata_end


# ---------- Chromecast Controller ----------
class ChromecastController:
    """Pure-Python Google Cast (CASTV2) controller for PC Web App and standalone .exe."""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._req_id = 1
        self._last_session_id = ""
        self._ssl_ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        self._ssl_ctx.check_hostname = False
        self._ssl_ctx.verify_mode = ssl.CERT_NONE

    def _next_req_id(self) -> int:
        with self._lock:
            val = self._req_id
            self._req_id += 1
            return val

    def discover_devices(self, manual_ip: str = "", timeout: float = 3.0) -> list[dict[str, Any]]:
        if manual_ip.strip():
            dev = self.probe_manual_ip(manual_ip.strip())
            return [dev] if dev else []

        srv_map: dict[str, tuple[str, int]] = {}
        txt_map: dict[str, dict[str, str]] = {}
        a_map: dict[str, str] = {}

        query = _build_mdns_ptr_query("_googlecast._tcp.local.")
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP)
        try:
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            sock.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_TTL, 2)
            sock.settimeout(0.45)
            # Send two queries to catch slow-responding speakers
            for _ in range(2):
                sock.sendto(query, ("224.0.0.251", 5353))
                time.sleep(0.12)

            deadline = time.monotonic() + timeout
            while time.monotonic() < deadline:
                try:
                    data, _ = sock.recvfrom(4096)
                    _parse_mdns_packet(data, srv_map, txt_map, a_map)
                except socket.timeout:
                    continue
                except Exception:
                    break
        except Exception as exc:
            logger.warning("Chromecast mDNS discovery fout: %s", exc)
        finally:
            try:
                sock.close()
            except Exception:
                pass

        devices: list[dict[str, Any]] = []
        seen: set[tuple[str, int]] = set()
        for svc_name, (target_host, port) in srv_map.items():
            if "_googlecast._tcp" not in svc_name:
                continue
            ip = a_map.get(target_host, "")
            if not ip:
                continue
            key = (ip, port)
            if key in seen:
                continue
            seen.add(key)
            txt = txt_map.get(svc_name, {})
            friendly = (txt.get("fn") or svc_name.split(".")[0]).strip()
            model = (txt.get("md") or "Chromecast").strip()
            uuid = (txt.get("id") or f"{ip}:{port}").strip()
            vol = 50
            try:
                vol = self.get_volume(ip, port)
            except Exception:
                pass
            devices.append(
                {
                    "uuid": uuid,
                    "name": friendly,
                    "model": model,
                    "ip": ip,
                    "port": port,
                    "volume": vol,
                }
            )
        devices.sort(key=lambda d: d["name"].lower())
        return devices

    def probe_manual_ip(self, ip: str, port: int = 8009) -> dict[str, Any] | None:
        friendly = ""
        model = "Chromecast"
        try:
            with urllib.request.urlopen(f"http://{ip}:8008/setup/eureka_info?options=detail", timeout=2.5) as resp:
                info = json.loads(resp.read().decode("utf-8", errors="replace"))
                friendly = str(info.get("name") or "").strip()
        except Exception:
            pass
        try:
            vol = self.get_volume(ip, port)
        except Exception:
            return None
        return {
            "uuid": f"{ip}:{port}",
            "name": friendly or f"Chromecast ({ip})",
            "model": model,
            "ip": ip,
            "port": port,
            "volume": vol,
        }

    def _open_socket(self, host: str, port: int = 8009) -> ssl.SSLSocket:
        raw = socket.create_connection((host, int(port)), timeout=5.0)
        sock = self._ssl_ctx.wrap_socket(raw)
        sock.settimeout(4.0)
        return sock

    def _send_and_wait(
        self,
        sock: ssl.SSLSocket,
        dest: str,
        namespace: str,
        payload: dict[str, Any],
        expected_type: str,
        timeout: float = 6.0,
        predicate=None,
    ) -> dict[str, Any] | None:
        body = dict(payload)
        body["requestId"] = self._next_req_id()
        _write_framed(sock, SENDER_ID, dest, namespace, body)
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            try:
                msg = _read_framed(sock)
            except socket.timeout:
                continue
            if msg is None:
                return None
            if msg["namespace"] == NS_HEARTBEAT:
                try:
                    hb = json.loads(msg["payload_utf8"])
                    if hb.get("type") == "PING":
                        _write_framed(sock, SENDER_ID, msg["source_id"] or RECEIVER_ID, NS_HEARTBEAT, {"type": "PONG"})
                except Exception:
                    pass
                continue
            if msg["payload_type"] != 0 or not msg["payload_utf8"]:
                continue
            try:
                data = json.loads(msg["payload_utf8"])
            except Exception:
                continue
            if data.get("type") == expected_type:
                if predicate is None or predicate(data):
                    return data
        return None

    @staticmethod
    def _find_app(status: dict[str, Any] | None, app_id: str) -> dict[str, Any] | None:
        apps = (status or {}).get("status", {}).get("applications") or []
        for a in apps:
            if a.get("appId") == app_id:
                return a
        return None

    @staticmethod
    def _find_any_session_id(status: dict[str, Any] | None) -> str:
        apps = (status or {}).get("status", {}).get("applications") or []
        for a in apps:
            sid = str(a.get("sessionId") or "")
            if sid:
                return sid
        return ""

    def get_volume(self, host: str, port: int = 8009) -> int:
        with self._open_socket(host, port) as sock:
            _write_framed(sock, SENDER_ID, RECEIVER_ID, NS_CONNECTION, {"type": "CONNECT"})
            status = self._send_and_wait(sock, RECEIVER_ID, NS_RECEIVER, {"type": "GET_STATUS"}, "RECEIVER_STATUS", 3.5)
            lvl = float((status or {}).get("status", {}).get("volume", {}).get("level", 0.5))
            return max(0, min(100, round(lvl * 100)))

    def set_volume(self, host: str, port: int, volume: int) -> int:
        clamped = max(0, min(100, int(volume)))
        with self._open_socket(host, port) as sock:
            _write_framed(sock, SENDER_ID, RECEIVER_ID, NS_CONNECTION, {"type": "CONNECT"})
            self._send_and_wait(
                sock,
                RECEIVER_ID,
                NS_RECEIVER,
                {"type": "SET_VOLUME", "volume": {"level": clamped / 100.0, "muted": False}},
                "RECEIVER_STATUS",
                2.5,
            )
        return clamped

    def play_radio(
        self,
        host: str,
        port: int,
        server_port: int,
        use_delayed_stream: bool,
        direct_stream_url: str,
        device_name: str = "Chromecast",
    ) -> dict[str, Any]:
        if use_delayed_stream:
            lan_ip = get_local_ip_for_target(host)
            stream_url = f"http://{lan_ip}:{server_port}/api/radio-stream?t={int(time.time())}"
            stream_label = f"Vertraagde stream ({lan_ip})"
        else:
            stream_url = direct_stream_url
            stream_label = "Directe NPO Radio 2 stream"

        with self._open_socket(host, port) as sock:
            _write_framed(sock, SENDER_ID, RECEIVER_ID, NS_CONNECTION, {"type": "CONNECT"})
            status = self._send_and_wait(
                sock,
                RECEIVER_ID,
                NS_RECEIVER,
                {"type": "LAUNCH", "appId": DEFAULT_MEDIA_RECEIVER_APP_ID},
                "RECEIVER_STATUS",
                timeout=8.0,
                predicate=lambda d: self._find_app(d, DEFAULT_MEDIA_RECEIVER_APP_ID) is not None,
            )
            app = self._find_app(status, DEFAULT_MEDIA_RECEIVER_APP_ID)
            if not app or not app.get("transportId"):
                raise RuntimeError("Chromecast opende de media-ontvanger niet op tijd")

            transport_id = str(app["transportId"])
            self._last_session_id = str(app.get("sessionId") or "")
            _write_framed(sock, SENDER_ID, transport_id, NS_CONNECTION, {"type": "CONNECT"})
            self._send_and_wait(
                sock,
                transport_id,
                NS_MEDIA,
                {
                    "type": "LOAD",
                    "autoplay": True,
                    "media": {
                        "contentId": stream_url,
                        "streamType": "LIVE",
                        "contentType": "audio/mpeg",
                        "metadata": {
                            "metadataType": 3,
                            "title": "NPO Radio 2 Live",
                            "artist": "Top 2000 Non-Stop",
                        },
                    },
                },
                "MEDIA_STATUS",
                timeout=8.0,
            )
        return {"device": device_name, "stream_label": stream_label}

    def fade_out_and_stop(self, host: str, port: int = 8009, fade_seconds: float = 1.5) -> None:
        with self._open_socket(host, port) as sock:
            _write_framed(sock, SENDER_ID, RECEIVER_ID, NS_CONNECTION, {"type": "CONNECT"})
            status = self._send_and_wait(sock, RECEIVER_ID, NS_RECEIVER, {"type": "GET_STATUS"}, "RECEIVER_STATUS", 3.0)
            start_level = float((status or {}).get("status", {}).get("volume", {}).get("level", 0.5))
            sid = self._find_any_session_id(status) or self._last_session_id

            steps = 5
            sleep_s = max(0.08, min(0.45, float(fade_seconds) / steps))
            for i in range(1, steps + 1):
                lvl = max(0.02, start_level * (1.0 - i / steps))
                _write_framed(
                    sock,
                    SENDER_ID,
                    RECEIVER_ID,
                    NS_RECEIVER,
                    {"type": "SET_VOLUME", "volume": {"level": lvl}, "requestId": self._next_req_id()},
                )
                time.sleep(sleep_s)

            if sid:
                _write_framed(
                    sock,
                    SENDER_ID,
                    RECEIVER_ID,
                    NS_RECEIVER,
                    {"type": "STOP", "sessionId": sid, "requestId": self._next_req_id()},
                )
                time.sleep(0.25)
            self._last_session_id = ""
            _write_framed(
                sock,
                SENDER_ID,
                RECEIVER_ID,
                NS_RECEIVER,
                {"type": "SET_VOLUME", "volume": {"level": start_level, "muted": False}, "requestId": self._next_req_id()},
            )

    def stop(self, host: str, port: int = 8009) -> None:
        with self._open_socket(host, port) as sock:
            _write_framed(sock, SENDER_ID, RECEIVER_ID, NS_CONNECTION, {"type": "CONNECT"})
            status = self._send_and_wait(sock, RECEIVER_ID, NS_RECEIVER, {"type": "GET_STATUS"}, "RECEIVER_STATUS", 3.0)
            sid = self._find_any_session_id(status) or self._last_session_id
            if sid:
                _write_framed(
                    sock,
                    SENDER_ID,
                    RECEIVER_ID,
                    NS_RECEIVER,
                    {"type": "STOP", "sessionId": sid, "requestId": self._next_req_id()},
                )
                time.sleep(0.2)
            self._last_session_id = ""

    def wake_spotify_app(self, host: str, port: int, access_token: str) -> bool:
        """Best-effort launch of Spotify Cast App (CC32E753) + addUser handshake."""
        if not access_token:
            return False
        try:
            with self._open_socket(host, port) as sock:
                _write_framed(sock, SENDER_ID, RECEIVER_ID, NS_CONNECTION, {"type": "CONNECT"})
                status = self._send_and_wait(
                    sock,
                    RECEIVER_ID,
                    NS_RECEIVER,
                    {"type": "LAUNCH", "appId": SPOTIFY_CAST_APP_ID},
                    "RECEIVER_STATUS",
                    timeout=8.0,
                    predicate=lambda d: self._find_app(d, SPOTIFY_CAST_APP_ID) is not None,
                )
                app = self._find_app(status, SPOTIFY_CAST_APP_ID)
                if not app or not app.get("transportId"):
                    return False

                transport_id = str(app["transportId"])
                _write_framed(sock, SENDER_ID, transport_id, NS_CONNECTION, {"type": "CONNECT"})
                _write_framed(
                    sock,
                    SENDER_ID,
                    transport_id,
                    NS_SPOTIFY,
                    {
                        "type": "getInfo",
                        "payload": {"remoteName": "Top 2000 Non-Stop", "deviceAPI_isGroup": False},
                    },
                )

                # Wait briefly for getInfoResponse
                deadline = time.monotonic() + 3.5
                while time.monotonic() < deadline:
                    try:
                        msg = _read_framed(sock)
                    except socket.timeout:
                        continue
                    if not msg:
                        break
                    if msg["namespace"] == NS_SPOTIFY:
                        try:
                            if json.loads(msg["payload_utf8"]).get("type") == "getInfoResponse":
                                break
                        except Exception:
                            pass

                _write_framed(
                    sock,
                    SENDER_ID,
                    transport_id,
                    NS_SPOTIFY,
                    {"type": "addUser", "payload": {"blob": access_token, "tokenType": "accesstoken"}},
                )

                deadline = time.monotonic() + 4.5
                while time.monotonic() < deadline:
                    try:
                        msg = _read_framed(sock)
                    except socket.timeout:
                        continue
                    if not msg:
                        break
                    if msg["namespace"] == NS_SPOTIFY:
                        try:
                            t = json.loads(msg["payload_utf8"]).get("type")
                            if t == "addUserResponse":
                                return True
                            if t == "addUserError":
                                return False
                        except Exception:
                            pass
                return False
        except Exception as exc:
            logger.warning("Spotify Cast wake fout: %s", exc)
            return False
