"""Configuration for Cailin AI Call Assistant Pipecat + Exotel backend (India region)."""

import os
from dataclasses import dataclass


@dataclass(frozen=True)
class Settings:
    host: str = os.getenv("CAILIN_HOST", "0.0.0.0")
    port: int = int(os.getenv("CAILIN_PORT", "8080"))
    api_token: str = os.getenv("CAILIN_API_TOKEN", "")
    gemini_api_key: str = os.getenv("GEMINI_API_KEY", "")
    gemini_live_model: str = os.getenv("GEMINI_LIVE_MODEL", "models/gemini-3.1-flash-live-preview")
    gemini_summary_model: str = os.getenv("GEMINI_SUMMARY_MODEL", "gemini-2.5-flash-lite")
    voice_name: str = os.getenv("CAILIN_VOICE_NAME", "Kore")
    sarvam_api_key: str = os.getenv("SARVAM_API_KEY", "")
    database_url: str = os.getenv("DATABASE_URL", "sqlite:///./cailin_calls.db")
    recordings_dir: str = os.getenv("RECORDINGS_DIR", "./recordings")
    default_max_call_seconds: int = int(os.getenv("MAX_CALL_SECONDS", "180"))
    recording_retention_days: int = int(os.getenv("RECORDING_RETENTION_DAYS", "7"))
    signal_match_window_sec: int = int(os.getenv("SIGNAL_MATCH_WINDOW_SEC", "90"))
    exotel_takeover_number: str = os.getenv("EXOTEL_TAKEOVER_NUMBER", "")


settings = Settings()
