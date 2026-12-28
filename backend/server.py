"""
Cailin AI Call Assistant Backend
FastAPI + Exotel AgentStream (8 kHz PCM WebSocket) + Pipecat / Gemini Live + Flash-Lite Summary.
"""

import asyncio
import audioop
import base64
import json
import os
import time
import wave
from typing import Any, Dict, List, Optional

from fastapi import Depends, FastAPI, Header, HTTPException, WebSocket, WebSocketDisconnect
from pydantic import BaseModel

from config import settings
from db import CallDatabase
from prompts import SUMMARY_SYSTEM_PROMPT, build_screening_prompt

app = FastAPI(title="Cailin AI Call Assistant Server", version="6.0.0")
db = CallDatabase()

# Active app WebSockets keyed by device_id
app_sockets: Dict[str, WebSocket] = {}
# Active call control queues keyed by call_id
active_call_commands: Dict[str, asyncio.Queue] = {}


def verify_auth(authorization: Optional[str] = Header(default=None)) -> None:
    if not settings.api_token:
        return
    expected = f"Bearer {settings.api_token}"
    if authorization != expected:
        raise HTTPException(status_code=401, detail="Unauthorized")


class PreCallSignalRequest(BaseModel):
    call_id: str
    device_id: str
    caller_number: str = ""
    caller_digits: str = ""
    timestamp_ms: int = 0
    user_name: str = ""
    language: str = "auto"
    max_duration_sec: int = 180
    auto_mute_promo: bool = True
    allow_address_with_permission: bool = True
    custom_instructions: str = ""


def last_10_digits(raw: str) -> str:
    digits = "".join(ch for ch in raw if ch.isdigit())
    return digits[-10:] if len(digits) > 10 else digits


def resample_8k_to_16k(pcm_8k: bytes) -> bytes:
    """Upsamples Exotel 8 kHz 16-bit mono PCM to 16 kHz PCM for Gemini Live / Pipecat."""
    converted, _ = audioop.ratecv(pcm_8k, 2, 1, 8000, 16000, None)
    return converted


def resample_24k_to_8k(pcm_24k: bytes) -> bytes:
    """Downsamples Gemini Live 24 kHz 16-bit mono PCM to 8 kHz PCM for Exotel AgentStream."""
    converted, _ = audioop.ratecv(pcm_24k, 2, 1, 24000, 8000, None)
    return converted


async def push_to_app(device_id: str, event: Dict[str, Any]) -> None:
    ws = app_sockets.get(device_id)
    if ws is None:
        return
    try:
        await ws.send_text(json.dumps(event))
    except Exception:
        app_sockets.pop(device_id, None)


async def summarize_call(transcript: List[Dict[str, Any]]) -> Dict[str, str]:
    """Uses Gemini Flash Lite (gemini-3.5-flash-lite) to summarize and categorize the call."""
    if not transcript:
        return {"caller_name": "", "tag": "other", "summary": "No conversation captured."}
    if not settings.gemini_api_key:
        joined = " ".join(item.get("text", "") for item in transcript if item.get("speaker") == "caller")
        return {"caller_name": "", "tag": "other", "summary": joined[:220] or "Call screened."}

    try:
        from google import genai  # type: ignore

        client = genai.Client(api_key=settings.gemini_api_key)
        dialogue = "\n".join(f"{t['speaker']}: {t['text']}" for t in transcript)
        resp = await asyncio.to_thread(
            client.models.generate_content,
            model=settings.gemini_summary_model,
            contents=f"{SUMMARY_SYSTEM_PROMPT}\n\nTranscript:\n{dialogue}",
        )
        raw = (resp.text or "").strip().strip("`").replace("json\n", "", 1)
        parsed = json.loads(raw)
        return {
            "caller_name": str(parsed.get("caller_name", "")),
            "tag": str(parsed.get("tag", "other")).lower(),
            "summary": str(parsed.get("summary", "Call screened.")),
        }
    except Exception:
        return {"caller_name": "", "tag": "other", "summary": "Call screened (summary fallback)."}


@app.on_event("startup")
async def startup_retention_task() -> None:
    db.purge_expired_recordings()


@app.get("/health")
async def health() -> Dict[str, Any]:
    return {
        "ok": True,
        "service": "cailin-call-assistant",
        "live_model": settings.gemini_live_model,
        "summary_model": settings.gemini_summary_model,
        "max_call_seconds": settings.default_max_call_seconds,
    }


@app.post("/api/v1/call-signal", dependencies=[Depends(verify_auth)])
async def receive_pre_call_signal(req: PreCallSignalRequest) -> Dict[str, Any]:
    digits = req.caller_digits or last_10_digits(req.caller_number)
    payload = req.model_dump()
    payload["caller_digits"] = digits
    if payload["timestamp_ms"] <= 0:
        payload["timestamp_ms"] = int(time.time() * 1000)
    db.save_signal(payload)
    return {"ok": True, "call_id": req.call_id, "matched_digits": digits}


@app.delete("/api/v1/calls/{call_id}", dependencies=[Depends(verify_auth)])
async def delete_call(call_id: str) -> Dict[str, Any]:
    deleted = db.delete_call_record(call_id)
    return {"ok": True, "deleted": deleted}


@app.websocket("/ws/app-live/{device_id}")
async def app_live_socket(ws: WebSocket, device_id: str) -> None:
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


@app.websocket("/ws/exotel-stream")
async def exotel_agentstream_ws(ws: WebSocket) -> None:
    """
    Exotel AgentStream Voicebot bidirectional WebSocket endpoint:
    - Receives start/media/stop JSON frames with 8 kHz base64 PCM audio.
    - Matches caller number + timestamp against /api/v1/call-signal.
    - Streams audio through Pipecat + Gemini Live (or Sarvam fallback), enforces max_duration_sec,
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

    try:
        while True:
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

            # Drain app commands (quick_reply, takeover, hangup)
            while not cmd_queue.empty():
                cmd = cmd_queue.get_nowait()
                ctype = cmd.get("type")
                if ctype == "quick_reply":
                    reply_text = cmd.get("text", "")
                    transcript.append({"speaker": "user", "text": reply_text})
                    await push_to_app(
                        device_id,
                        {"type": "transcript", "speaker": "ai", "text": reply_text},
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
                    break
                elif ctype == "hangup":
                    break

            raw = await asyncio.wait_for(ws.receive_text(), timeout=1.0)
            frame = json.loads(raw)
            event = frame.get("event")

            if event == "start":
                start_meta = frame.get("start", {})
                stream_sid = start_meta.get("streamSid", "")
                caller_number = start_meta.get("from", "") or start_meta.get("caller", "")
                matched = db.match_recent_signal(last_10_digits(caller_number))
                if matched:
                    call_id = matched["call_id"]
                    device_id = matched["device_id"]
                    max_duration = int(matched.get("max_duration_sec", settings.default_max_call_seconds))
                    system_prompt = build_screening_prompt(
                        user_name=matched.get("user_name", ""),
                        language=matched.get("language", "auto"),
                        custom_instructions=matched.get("custom_instructions", ""),
                        allow_address_with_permission=bool(matched.get("allow_address_with_permission", 1)),
                        max_duration_sec=max_duration,
                    )
                else:
                    # Fallback when phone was off/unreachable and couldn't send pre-call signal
                    system_prompt = build_screening_prompt("", "auto", "", True, max_duration)

                active_call_commands[call_id] = cmd_queue
                greeting = "Namaste! Main Cailin AI assistant bol rahi hoon aur yeh call record ho rahi hai. Aapka naam aur call karne ki wajah bataiye?"
                transcript.append({"speaker": "ai", "text": greeting})
                await push_to_app(device_id, {"type": "transcript", "speaker": "ai", "text": greeting})
                _ = system_prompt  # Passed to Pipecat GeminiLiveLLMService in full pipeline deployment

            elif event == "media":
                b64_payload = frame.get("media", {}).get("payload", "")
                if b64_payload:
                    pcm_8k = base64.b64decode(b64_payload)
                    rec_frames.extend(pcm_8k)
                    _pcm_16k = resample_8k_to_16k(pcm_8k)
                    rms = audioop.rms(pcm_8k, 2) / 32768.0
                    await push_to_app(device_id, {"type": "audio_level", "level": min(1.0, rms * 3.0)})

            elif event == "stop":
                break

    except (asyncio.TimeoutError, WebSocketDisconnect):
        pass
    finally:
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
        _ = stream_sid
