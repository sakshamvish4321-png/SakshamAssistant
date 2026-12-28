# Cailin AI Call Assistant Backend (Python + Pipecat + Exotel AgentStream)

This server pairs with the Cailin Android app (`com.cailin.assistant`) to answer forwarded unknown calls over Exotel AgentStream using Gemini Live (`gemini-4-live`) and summarize calls with `gemini-3.5-flash-lite`.

## Why This Server Exists
1. Android apps cannot directly read cellular call audio -> unknown calls are forwarded via carrier **"When busy"** or **"When unanswered"** forwarding to an Indian Exotel DID.
2. DoT (15 April 2024) disabled USSD call forwarding -> users set forwarding via Phone Settings, MyJio, or Airtel Thanks.
3. Exotel's `ForwardedFrom` parameter is deprecated -> the Cailin app sends a pre-call signal (`POST /api/v1/call-signal`) with `caller_number` + `timestamp_ms` right before rejecting/silencing, so this server matches the incoming Exotel call to the right user.

## Quick Start (India Region Server)
```bash
cd backend
python3 -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt

export GEMINI_API_KEY="your-paid-tier-gemini-key"
export CAILIN_API_TOKEN="choose-a-strong-secret-token"
export MAX_CALL_SECONDS=180
export RECORDING_RETENTION_DAYS=7

uvicorn server:app --host 0.0.0.0 --port 8080
```

## Endpoints
- `GET /health` — Health check tested from the Cailin app's Setup tab.
- `POST /api/v1/call-signal` — Pre-call matching signal sent by `CailinCallScreeningService`.
- `WS /ws/exotel-stream` — Point your Exotel **Voicebot / AgentStream** applet (`wss://your-domain/ws/exotel-stream`) here (8 kHz PCM bidirectional audio).
- `WS /ws/app-live/{device_id}` — Streams live transcript, waveform amplitude, category tag, and summary to the Cailin Android app; receives `quick_reply`, `takeover`, and `hangup` commands.
- `DELETE /api/v1/calls/{call_id}` — DPDP-compliant immediate recording & transcript deletion.

## Production Notes (India / DPDP)
- Host in an India region (e.g., Mumbai `ap-south-1` / `asia-south1`) for `< 1s` conversational latency.
- Use a **paid Gemini API tier** for real users so call audio/transcripts are not used for product training.
- For Exotel KYC, keep PAN + GST / Shop & Establishment ready and request Voicebot / AgentStream applet activation from Exotel support.
- If Gemini Hindi phone-audio recognition feels weak on 8 kHz telephony audio, wire `SARVAM_API_KEY` into Pipecat's Sarvam STT/TTS services.
