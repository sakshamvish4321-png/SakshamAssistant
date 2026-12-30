"""Database layer for call signals, screened call records, and DPDP retention cleanup."""

import contextlib
import json
import os
import sqlite3
import time
from typing import Any, Dict, List, Optional

from config import settings


class CallDatabase:
    """SQLite-backed store with Postgres-compatible schema for solo & beta deployment."""

    def __init__(self, db_path: str = "./cailin_calls.db") -> None:
        self.db_path = db_path
        os.makedirs(settings.recordings_dir, exist_ok=True)
        self._init_schema()

    def _connect(self) -> sqlite3.Connection:
        conn = sqlite3.connect(self.db_path)
        conn.row_factory = sqlite3.Row
        return conn

    def _init_schema(self) -> None:
        with self._connect() as conn:
            conn.executescript(
                """
                CREATE TABLE IF NOT EXISTS pre_call_signals (
                    call_id TEXT PRIMARY KEY,
                    device_id TEXT NOT NULL,
                    caller_number TEXT NOT NULL,
                    caller_digits TEXT NOT NULL,
                    timestamp_ms INTEGER NOT NULL,
                    user_name TEXT DEFAULT '',
                    language TEXT DEFAULT 'auto',
                    max_duration_sec INTEGER DEFAULT 180,
                    auto_mute_promo INTEGER DEFAULT 1,
                    allow_address_with_permission INTEGER DEFAULT 1,
                    custom_instructions TEXT DEFAULT '',
                    gemini_live_model TEXT DEFAULT '',
                    consumed INTEGER DEFAULT 0
                );
                CREATE INDEX IF NOT EXISTS idx_signals_digits_ts
                    ON pre_call_signals (caller_digits, timestamp_ms);

                CREATE TABLE IF NOT EXISTS screened_calls (
                    call_id TEXT PRIMARY KEY,
                    device_id TEXT NOT NULL,
                    caller_number TEXT NOT NULL,
                    caller_name TEXT DEFAULT '',
                    tag TEXT DEFAULT 'other',
                    summary TEXT DEFAULT '',
                    transcript_json TEXT DEFAULT '[]',
                    recording_path TEXT DEFAULT '',
                    duration_sec INTEGER DEFAULT 0,
                    created_at_ms INTEGER NOT NULL
                );
                """
            )
            with contextlib.suppress(sqlite3.OperationalError):
                conn.execute("ALTER TABLE pre_call_signals ADD COLUMN gemini_live_model TEXT DEFAULT ''")

    def save_signal(self, payload: Dict[str, Any]) -> None:
        with self._connect() as conn:
            conn.execute(
                """
                INSERT OR REPLACE INTO pre_call_signals (
                    call_id, device_id, caller_number, caller_digits, timestamp_ms,
                    user_name, language, max_duration_sec, auto_mute_promo,
                    allow_address_with_permission, custom_instructions, gemini_live_model, consumed
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
                """,
                (
                    payload["call_id"],
                    payload["device_id"],
                    payload.get("caller_number", ""),
                    payload.get("caller_digits", ""),
                    int(payload.get("timestamp_ms", int(time.time() * 1000))),
                    payload.get("user_name", ""),
                    payload.get("language", "auto"),
                    int(payload.get("max_duration_sec", settings.default_max_call_seconds)),
                    1 if payload.get("auto_mute_promo", True) else 0,
                    1 if payload.get("allow_address_with_permission", True) else 0,
                    payload.get("custom_instructions", ""),
                    payload.get("gemini_live_model", ""),
                ),
            )

    def match_recent_signal(self, caller_digits: str, now_ms: Optional[int] = None) -> Optional[Dict[str, Any]]:
        now = now_ms or int(time.time() * 1000)
        window_ms = settings.signal_match_window_sec * 1000
        min_ts = now - window_ms
        with self._connect() as conn:
            row = conn.execute(
                """
                SELECT * FROM pre_call_signals
                WHERE caller_digits = ? AND timestamp_ms >= ? AND consumed = 0
                ORDER BY timestamp_ms DESC LIMIT 1
                """,
                (caller_digits, min_ts),
            ).fetchone()
            if not row:
                return None
            conn.execute("UPDATE pre_call_signals SET consumed = 1 WHERE call_id = ?", (row["call_id"],))
            return dict(row)

    def save_call_record(
        self,
        call_id: str,
        device_id: str,
        caller_number: str,
        caller_name: str,
        tag: str,
        summary: str,
        transcript: List[Dict[str, Any]],
        recording_path: str,
        duration_sec: int,
    ) -> None:
        with self._connect() as conn:
            conn.execute(
                """
                INSERT OR REPLACE INTO screened_calls (
                    call_id, device_id, caller_number, caller_name, tag,
                    summary, transcript_json, recording_path, duration_sec, created_at_ms
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    call_id,
                    device_id,
                    caller_number,
                    caller_name,
                    tag,
                    summary,
                    json.dumps(transcript),
                    recording_path,
                    duration_sec,
                    int(time.time() * 1000),
                ),
            )

    def delete_call_record(self, call_id: str) -> bool:
        with self._connect() as conn:
            row = conn.execute(
                "SELECT recording_path FROM screened_calls WHERE call_id = ?", (call_id,)
            ).fetchone()
            if row and row["recording_path"] and os.path.exists(row["recording_path"]):
                os.remove(row["recording_path"])
            cur = conn.execute("DELETE FROM screened_calls WHERE call_id = ?", (call_id,))
            return cur.rowcount > 0

    def purge_expired_recordings(self) -> int:
        days = settings.recording_retention_days
        if days <= 0:
            cutoff_ms = int(time.time() * 1000)
        else:
            cutoff_ms = int(time.time() * 1000) - days * 86_400_000
        deleted = 0
        with self._connect() as conn:
            rows = conn.execute(
                "SELECT call_id, recording_path FROM screened_calls WHERE created_at_ms < ?",
                (cutoff_ms,),
            ).fetchall()
            for r in rows:
                path = r["recording_path"]
                if path and os.path.exists(path):
                    os.remove(path)
                conn.execute("DELETE FROM screened_calls WHERE call_id = ?", (r["call_id"],))
                deleted += 1
        return deleted
