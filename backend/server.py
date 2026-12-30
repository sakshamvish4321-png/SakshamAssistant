"""
Cailin AI Call Assistant Backend
Starlette ASGI + Exotel AgentStream (8 kHz PCM WebSocket) + Gemini Live BidiGenerateContent + Flash-Lite Summary.
Pure-Python Termux & cloud compatible (Python 3.10-3.14, zero Rust/C++ deps).
"""

import array
import asyncio
import base64
import contextlib
import json
import math
import os
import time
import wave
from typing import Any, Dict, List, Optional

import httpx
import websockets
from starlette.applications import Starlette
from starlette.requests import Request
from starlette.responses import JSONResponse
from starlette.routing import Route, WebSocketRoute
from starlette.websockets import WebSocket, WebSocketDisconnect

from config import settings
from db import CallDatabase
from prompts import SUMMARY_SYSTEM_PROMPT, build_screening_prompt

GEMINI_LIVE_WS_URL = (
    "wss://generativelanguage.googleapis.com/ws/"
    "google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
)
GEMINI_GENERATE_URL = (
    "https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent"
)

db = CallDatabase()

# Active app WebSockets keyed by device_id
app_sockets: Dict[str, WebSocket] = {}
# Active call control queues keyed by call_id
active_call_commands: Dict[str, asyncio.Queue] = {}


def check_auth(request: Request) -> Optional[JSONResponse]:
    if not settings.api_token:
        return None
    expected = f"Bearer {settings.api_token}"
    if request.headers.get("authorization") != expected:
        return JSONResponse({"detail": "Unauthorized"}, status_code=401)
    return None


def last_10_digits(raw: str) -> str:
    digits = "".join(ch for ch in raw if ch.isdigit())
    return digits[-10:] if len(digits) > 10 else digits


def resample_8k_to_16k(pcm_8k: bytes) -> bytes:
    """Upsamples 8 kHz 16-bit mono PCM to 16 kHz PCM using linear interpolation."""
    n = len(pcm_8k) // 2
    if n == 0:
        return b""
    samples = array.array("h")
    samples.frombytes(pcm_8k[: n * 2])
    out = array.array("h")
    for i in range(n - 1):
        s0 = samples[i]
        s1 = samples[i + 1]
        out.append(s0)
        out.append((s0 + s1) // 2)
    last = samples[-1]
    out.append(last)
    out.append(last)
    return out.tobytes()


def resample_24k_to_8k(pcm_24k: bytes) -> bytes:
    """Downsamples 24 kHz 16-bit mono PCM to 8 kHz PCM using 3-sample box averaging."""
    n = len(pcm_24k) // 2
    usable = (n // 3) * 3
    if usable == 0:
        return b""
    samples = array.array("h")
    samples.frombytes(pcm_24k[: usable * 2])
    out = array.array("h")
    for i in range(0, usable, 3):
        avg = (samples[i] + samples[i + 1] + samples[i + 2]) // 3
        out.append(avg)
    return out.tobytes()


def pcm16_rms(pcm: bytes) -> float:
    """Computes normalized RMS energy (0.0..1.0) for 16-bit signed PCM."""
    n = len(pcm) // 2
    if n == 0:
        return 0.0
    samples = array.array("h")
    samples.frombytes(pcm[: n * 2])
    sq_sum = 0
    for s in samples:
        sq_sum += s * s
    return min(1.0, math.sqrt(sq_sum / n) / 32768.0)


async def push_to_app(device_id: str, event: Dict[str, Any]) -> None:
    ws = app_sockets.get(device_id)
    if ws is None:
        return
    try:
        await ws.send_text(json.dumps(event))
    except Exception:
        app_sockets.pop(device_id, None)


async def summarize_call(transcript: List[Dict[str, Any]]) -> Dict[str, str]:
    """Uses Gemini REST generateContent to summarize and categorize the call."""
    if not transcript:
        return {"caller_name": "", "tag": "other", "summary": "No conversation captured."}
    if not settings.gemini_api_key:
        joined = " ".join(item.get("text", "") for item in transcript if item.get("speaker") == "caller")
        return {"caller_name": "", "tag": "other", "summary": joined[:220] or "Call screened."}

    try:
        dialogue = "\n".join(f"{t['speaker']}: {t['text']}" for t in transcript)
        url = GEMINI_GENERATE_URL.format(model=settings.gemini_summary_model)
        async with httpx.AsyncClient(timeout=15.0) as client:
            resp = await client.post(
                url,
                params={"key": settings.gemini_api_key},
                json={
                    "contents": [
                        {"parts": [{"text": f"{SUMMARY_SYSTEM_PROMPT}\n\nTranscript:\n{dialogue}"}]}
                    ]
                },
            )
            resp.raise_for_status()
            data = resp.json()
        raw_text = (
            data.get("candidates", [{}])[0]
            .get("content", {})
            .get("parts", [{}])[0]
            .get("text", "")
        )
        raw = raw_text.strip().strip("`").replace("json\n", "", 1)
        parsed = json.loads(raw)
        return {
            "caller_name": str(parsed.get("caller_name", "")),
            "tag": str(parsed.get("tag", "other")).lower(),
            "summary": str(parsed.get("summary", "Call screened.")),
        }
    except Exception:
        return {"caller_name": "", "tag": "other", "summary": "Call screened (summary fallback)."}


@contextlib.asynccontextmanager
async def lifespan(app: Starlette):
    db.purge_expired_recordings()
    yield


async def health(request: Request) -> JSONResponse:
    return JSONResponse(
        {
            "ok": True,
            "service": "cailin-call-assistant",
            "live_model": settings.gemini_live_model,
            "summary_model": settings.gemini_summary_model,
            "max_call_seconds": settings.default_max_call_seconds,
            "gemini_configured": bool(settings.gemini_api_key),
        }
    )


async def receive_pre_call_signal(request: Request) -> JSONResponse:
    auth_err = check_auth(request)
    if auth_err is not None:
        return auth_err
    body = await request.json()
    call_id = str(body.get("call_id", "")).strip()
    device_id = str(body.get("device_id", "")).strip()
    if not call_id or not device_id:
        return JSONResponse({"detail": "call_id and device_id are required"}, status_code=400)

    caller_number = str(body.get("caller_number", ""))
    digits = str(body.get("caller_digits", "")) or last_10_digits(caller_number)
    ts_ms = int(body.get("timestamp_ms", 0) or 0)
    if ts_ms <= 0:
        ts_ms = int(time.time() * 1000)

    payload = {
        "call_id": call_id,
        "device_id": device_id,
        "caller_number": caller_number,
        "caller_digits": digits,
        "timestamp_ms": ts_ms,
        "user_name": str(body.get("user_name", "")),
        "language": str(body.get("language", "auto")),
        "max_duration_sec": int(body.get("max_duration_sec", settings.default_max_call_seconds)),
        "auto_mute_promo": bool(body.get("auto_mute_promo", True)),
        "allow_address_with_permission": bool(body.get("allow_address_with_permission", True)),
        "custom_instructions": str(body.get("custom_instructions", "")),
        "gemini_live_model": str(body.get("gemini_live_model", "")).strip(),
    }
    db.save_signal(payload)
    return JSONResponse({"ok": True, "call_id": call_id, "matched_digits": digits})


async def delete_call(request: Request) -> JSONResponse:
    auth_err = check_auth(request)
    if auth_err is not None:
        return auth_err
    call_id = request.path_params["call_id"]
    deleted = db.delete_call_record(call_id)
    return JSONResponse({"ok": True, "deleted": deleted})


async def app_live_socket(ws: WebSocket) -> None:
    device_id = ws.path_params["device_id"]
    if settings.api_token:
        auth_header = ws.headers.get("authorization")
        if auth_header != f"Bearer {settings.api_token}":
            await ws.close(code=1008)
            return
    await ws.accept()
    app_sockets[device_id] = ws
    try:
        while True:
            raw = await ws.receive_text()
            msg = json.loads(raw)
            call_id = msg.get("call_id", "")
            q = active_call_commands.get(call_id)
            if q is not None:
                await q.put(msg)
    except WebSocketDisconnect:
        app_sockets.pop(device_id, None)


async def _open_gemini_live(system_prompt: str, live_model_override: str = "") -> Optional[Any]:
    if not settings.gemini_api_key:
        return None
    model = (live_model_override or settings.gemini_live_model).strip() or settings.gemini_live_model
    if not model.startswith("models/"):
        model = f"models/{model}"
    url = f"{GEMINI_LIVE_WS_URL}?key={settings.gemini_api_key}"
    gemini_ws = await websockets.connect(url, max_size=4 * 1024 * 1024)
    setup_payload = {
        "setup": {
            "model": model,
            "generationConfig": {
                "responseModalities": ["AUDIO"],
                "speechConfig": {
                    "voiceConfig": {
                        "prebuiltVoiceConfig": {"voiceName": settings.voice_name}
                    }
                },
            },
            "systemInstruction": {"parts": [{"text": system_prompt}]},
            "realtimeInputConfig": {
                "automaticActivityDetection": {
                    "disabled": False,
                    "silenceDurationMs": 320,
                }
            },
            "inputAudioTranscription": {},
            "outputAudioTranscription": {},
        }
    }
    await gemini_ws.send(json.dumps(setup_payload))
    for _ in range(10):
        raw = await asyncio.wait_for(gemini_ws.recv(), timeout=8.0)
        if isinstance(raw, bytes):
            raw = raw.decode("utf-8", errors="ignore")
        msg = json.loads(raw)
        if "setupComplete" in msg:
            break
    greet_turn = {
        "clientContent": {
            "turns": [
                {
                    "role": "user",
                    "parts": [
                        {
                            "text": (
                                "A new unknown caller just connected. Deliver your mandatory "
                                "AI disclosure greeting in polite Hinglish right now and ask "
                                "their name and reason for calling."
                            )
                        }
                    ],
                }
            ],
            "turnComplete": True,
        }
    }
    await gemini_ws.send(json.dumps(greet_turn))
    return gemini_ws


async def exotel_agentstream_ws(ws: WebSocket) -> None:
    """
    Exotel AgentStream Voicebot bidirectional WebSocket endpoint:
    - Receives start/media/stop JSON frames with 8 kHz base64 PCM audio.
    - Matches caller number + timestamp against /api/v1/call-signal.
    - Bridges audio bidirectionally with Gemini Live, enforces max_duration_sec,
      pushes live transcript & waveform to /ws/app-live/{device_id}, and saves summary on close.
    """
    await ws.accept()
    call_id = f"exo_{int(time.time() * 1000)}"
    device_id = "unmatched"
    caller_number = ""
    max_duration = settings.default_max_call_seconds
    transcript: List[Dict[str, Any]] = []
    cmd_queue: asyncio.Queue = asyncio.Queue()
    started_at = time.time()
    rec_frames = bytearray()
    stream_sid = ""
    gemini_ws: Optional[Any] = None
    gemini_reader_task: Optional[asyncio.Task] = None
    stop_event = asyncio.Event()

    async def pump_gemini_to_exotel() -> None:
        nonlocal transcript
        assert gemini_ws is not None
        try:
            async for raw in gemini_ws:
                if stop_event.is_set():
                    break
                if isinstance(raw, bytes):
                    raw = raw.decode("utf-8", errors="ignore")
                msg = json.loads(raw)
                server_content = msg.get("serverContent")
                if not isinstance(server_content, dict):
                    continue

                in_tx = server_content.get("inputTranscription", {})
                if isinstance(in_tx, dict) and in_tx.get("text"):
                    txt = str(in_tx["text"]).strip()
                    if txt:
                        transcript.append({"speaker": "caller", "text": txt})
                        await push_to_app(
                            device_id, {"type": "transcript", "speaker": "caller", "text": txt}
                        )

                out_tx = server_content.get("outputTranscription", {})
                if isinstance(out_tx, dict) and out_tx.get("text"):
                    txt = str(out_tx["text"]).strip()
                    if txt:
                        transcript.append({"speaker": "ai", "text": txt})
                        await push_to_app(
                            device_id, {"type": "transcript", "speaker": "ai", "text": txt}
                        )

                model_turn = server_content.get("modelTurn", {})
                parts = model_turn.get("parts", []) if isinstance(model_turn, dict) else []
                for part in parts:
                    inline = part.get("inlineData") if isinstance(part, dict) else None
                    if not isinstance(inline, dict):
                        continue
                    b64_24k = inline.get("data", "")
                    if not b64_24k:
                        continue
                    pcm_24k = base64.b64decode(b64_24k)
                    pcm_8k = resample_24k_to_8k(pcm_24k)
                    if pcm_8k and stream_sid:
                        await ws.send_text(
                            json.dumps(
                                {
                                    "event": "media",
                                    "streamSid": stream_sid,
                                    "media": {"payload": base64.b64encode(pcm_8k).decode("ascii")},
                                }
                            )
                        )
                        await push_to_app(
                            device_id,
                            {"type": "audio_level", "level": min(1.0, pcm16_rms(pcm_8k) * 3.0)},
                        )
        except Exception:
            pass

    try:
        while not stop_event.is_set():
            if time.time() - started_at >= max_duration:
                await push_to_app(
                    device_id,
                    {
                        "type": "transcript",
                        "speaker": "ai",
                        "text": "Maximum call duration reached. Thank you, goodbye!",
                    },
                )
                break

            while not cmd_queue.empty():
                cmd = cmd_queue.get_nowait()
                ctype = cmd.get("type")
                if ctype == "quick_reply":
                    reply_text = cmd.get("text", "")
                    transcript.append({"speaker": "user", "text": reply_text})
                    if gemini_ws is not None:
                        await gemini_ws.send(
                            json.dumps(
                                {
                                    "clientContent": {
                                        "turns": [
                                            {
                                                "role": "user",
                                                "parts": [
                                                    {
                                                        "text": f"[QUICK_REPLY] Immediately tell the caller politely: {reply_text}"
                                                    }
                                                ],
                                            }
                                        ],
                                        "turnComplete": True,
                                    }
                                }
                            )
                        )
                    else:
                        await push_to_app(
                            device_id, {"type": "transcript", "speaker": "ai", "text": reply_text}
                        )
                elif ctype == "takeover":
                    await push_to_app(
                        device_id,
                        {
                            "type": "classification",
                            "tag": "personal",
                            "reason": "Takeover requested — bridge to owner phone",
                        },
                    )
                    stop_event.set()
                    break
                elif ctype == "hangup":
                    stop_event.set()
                    break

            if stop_event.is_set():
                break

            raw = await asyncio.wait_for(ws.receive_text(), timeout=1.0)
            frame = json.loads(raw)
            event = frame.get("event")

            if event == "start":
                start_meta = frame.get("start", {})
                stream_sid = start_meta.get("streamSid", "")
                caller_number = start_meta.get("from", "") or start_meta.get("caller", "")
                matched = db.match_recent_signal(last_10_digits(caller_number))
                matched_model = ""
                if matched:
                    call_id = matched["call_id"]
                    device_id = matched["device_id"]
                    max_duration = int(matched.get("max_duration_sec", settings.default_max_call_seconds))
                    matched_model = str(matched.get("gemini_live_model", "") or "").strip()
                    system_prompt = build_screening_prompt(
                        user_name=matched.get("user_name", ""),
                        language=matched.get("language", "auto"),
                        custom_instructions=matched.get("custom_instructions", ""),
                        allow_address_with_permission=bool(matched.get("allow_address_with_permission", 1)),
                        max_duration_sec=max_duration,
                    )
                else:
                    system_prompt = build_screening_prompt("", "auto", "", True, max_duration)

                active_call_commands[call_id] = cmd_queue
                try:
                    gemini_ws = await _open_gemini_live(system_prompt, matched_model)
                except Exception:
                    gemini_ws = None

                if gemini_ws is not None:
                    gemini_reader_task = asyncio.create_task(pump_gemini_to_exotel())
                else:
                    greeting = "Namaste! Main Cailin AI assistant bol rahi hoon aur yeh call record ho rahi hai. Aapka naam aur call karne ki wajah bataiye?"
                    transcript.append({"speaker": "ai", "text": greeting})
                    await push_to_app(device_id, {"type": "transcript", "speaker": "ai", "text": greeting})

            elif event == "media":
                b64_payload = frame.get("media", {}).get("payload", "")
                if b64_payload:
                    pcm_8k = base64.b64decode(b64_payload)
                    rec_frames.extend(pcm_8k)
                    rms = pcm16_rms(pcm_8k)
                    await push_to_app(device_id, {"type": "audio_level", "level": min(1.0, rms * 3.0)})
                    if gemini_ws is not None:
                        pcm_16k = resample_8k_to_16k(pcm_8k)
                        if pcm_16k:
                            await gemini_ws.send(
                                json.dumps(
                                    {
                                        "realtimeInput": {
                                            "audio": {
                                                "mimeType": "audio/pcm;rate=16000",
                                                "data": base64.b64encode(pcm_16k).decode("ascii"),
                                            }
                                        }
                                    }
                                )
                            )

            elif event == "stop":
                break

    except (asyncio.TimeoutError, WebSocketDisconnect):
        pass
    finally:
        stop_event.set()
        if gemini_reader_task is not None:
            gemini_reader_task.cancel()
            with contextlib.suppress(Exception):
                await gemini_reader_task
        if gemini_ws is not None:
            with contextlib.suppress(Exception):
                await gemini_ws.close()

        active_call_commands.pop(call_id, None)
        duration_sec = max(1, int(time.time() - started_at))
        rec_path = ""
        if rec_frames:
            rec_path = os.path.join(settings.recordings_dir, f"{call_id}.wav")
            with wave.open(rec_path, "wb") as wf:
                wf.setnchannels(1)
                wf.setsampwidth(2)
                wf.setframerate(8000)
                wf.writeframes(bytes(rec_frames))

        summary_info = await summarize_call(transcript)
        db.save_call_record(
            call_id=call_id,
            device_id=device_id,
            caller_number=caller_number,
            caller_name=summary_info["caller_name"],
            tag=summary_info["tag"],
            summary=summary_info["summary"],
            transcript=transcript,
            recording_path=rec_path,
            duration_sec=duration_sec,
        )
        await push_to_app(
            device_id,
            {
                "type": "call_ended",
                "call_id": call_id,
                "tag": summary_info["tag"],
                "summary": summary_info["summary"],
                "duration_sec": duration_sec,
            },
        )


app = Starlette(
    routes=[
        Route("/health", health, methods=["GET"]),
        Route("/api/v1/call-signal", receive_pre_call_signal, methods=["POST"]),
        Route("/api/v1/calls/{call_id}", delete_call, methods=["DELETE"]),
        WebSocketRoute("/ws/app-live/{device_id}", app_live_socket),
        WebSocketRoute("/ws/exotel-stream", exotel_agentstream_ws),
    ],
    lifespan=lifespan,
)
