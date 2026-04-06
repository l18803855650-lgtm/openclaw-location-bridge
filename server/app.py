from __future__ import annotations

import json
import os
import threading
import uuid
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Literal, Optional

from fastapi import Depends, FastAPI, Header, HTTPException, Query
from pydantic import BaseModel, Field

BRIDGE_AUTH_TOKEN = os.getenv("BRIDGE_AUTH_TOKEN", "").strip()
ALLOW_INSECURE_NO_AUTH = os.getenv("ALLOW_INSECURE_NO_AUTH", "0") == "1"
DEFAULT_DATA_FILE = Path(__file__).resolve().parent / "data" / "location-bridge-state.json"
DATA_FILE = Path(os.getenv("LOCATION_DATA_FILE", str(DEFAULT_DATA_FILE)))
DATA_FILE.parent.mkdir(parents=True, exist_ok=True)
LOCK = threading.Lock()
app = FastAPI(title="OpenClaw Location Bridge API", version="0.1.0")


class LocationIn(BaseModel):
    lat: float = Field(..., description="Latitude")
    lon: float = Field(..., description="Longitude")
    accuracy: Optional[float] = Field(None, description="Accuracy in meters")
    timestamp: Optional[int] = Field(None, description="Unix ms timestamp")
    device_id: str = Field(..., min_length=1)
    provider: Optional[str] = Field(None, description="gps/network/passive")
    source: Optional[str] = Field(None, description="native-precise/native-background/etc")
    is_mock: Optional[bool] = None
    battery_pct: Optional[float] = None
    speed_mps: Optional[float] = None
    bearing: Optional[float] = None
    altitude: Optional[float] = None
    address: Optional[str] = None
    note: Optional[str] = None


class LocationRequestIn(BaseModel):
    device_id: str = Field(..., min_length=1)
    mode: Literal["light", "precise"] = "precise"
    timeout_ms: int = Field(25000, ge=3000, le=120000)
    min_accuracy: float = Field(12.0, ge=1.0, le=500.0)
    reason: str = Field("assistant-request", min_length=1, max_length=120)


class CommandCompleteIn(BaseModel):
    status: Literal["done", "error"]
    detail: Optional[str] = None


class DevicePollOut(BaseModel):
    ok: bool = True
    now_ms: int
    commands: list[dict[str, Any]]


def now_ms() -> int:
    return int(datetime.now(timezone.utc).timestamp() * 1000)


def utc_iso() -> str:
    return datetime.now(timezone.utc).isoformat()


def _default_state() -> dict[str, Any]:
    return {"locations": [], "commands": [], "devices": {}}


def _read_state() -> dict[str, Any]:
    if not DATA_FILE.exists():
        return _default_state()
    try:
        data = json.loads(DATA_FILE.read_text(encoding="utf-8") or "{}")
    except json.JSONDecodeError:
        return _default_state()
    state = _default_state()
    state.update({k: v for k, v in data.items() if k in state})
    if not isinstance(state["locations"], list):
        state["locations"] = []
    if not isinstance(state["commands"], list):
        state["commands"] = []
    if not isinstance(state["devices"], dict):
        state["devices"] = {}
    return state


def _write_state(state: dict[str, Any]) -> None:
    tmp = DATA_FILE.with_suffix(".tmp")
    tmp.write_text(json.dumps(state, ensure_ascii=False, indent=2), encoding="utf-8")
    tmp.replace(DATA_FILE)


def _prune_state(state: dict[str, Any]) -> None:
    state["locations"] = state["locations"][-1000:]
    state["commands"] = state["commands"][-400:]


def _latest_location(state: dict[str, Any], device_id: Optional[str]) -> Optional[dict[str, Any]]:
    items = state["locations"]
    if device_id:
        for item in reversed(items):
            if item.get("device_id") == device_id:
                return item
        return None
    return items[-1] if items else None


def _device_snapshot(state: dict[str, Any]) -> list[dict[str, Any]]:
    snapshots: list[dict[str, Any]] = []
    for device_id, meta in state["devices"].items():
        latest = _latest_location(state, device_id)
        snapshots.append(
            {
                "device_id": device_id,
                "last_seen_ms": meta.get("last_seen_ms"),
                "last_seen_at": meta.get("last_seen_at"),
                "latest": latest,
            }
        )
    snapshots.sort(key=lambda x: x.get("last_seen_ms") or 0, reverse=True)
    return snapshots


def _require_auth(authorization: str | None = Header(default=None)) -> None:
    if ALLOW_INSECURE_NO_AUTH:
        return
    if not BRIDGE_AUTH_TOKEN:
        raise HTTPException(status_code=500, detail="BRIDGE_AUTH_TOKEN not configured")
    if not authorization or not authorization.startswith("Bearer "):
        raise HTTPException(status_code=401, detail="missing bearer token")
    supplied = authorization.split(" ", 1)[1].strip()
    if supplied != BRIDGE_AUTH_TOKEN:
        raise HTTPException(status_code=401, detail="invalid bearer token")


@app.get("/health")
def health():
    with LOCK:
        state = _read_state()
    return {
        "ok": True,
        "name": "openclaw-location-bridge",
        "version": app.version,
        "auth": "disabled" if ALLOW_INSECURE_NO_AUTH else ("configured" if BRIDGE_AUTH_TOKEN else "missing"),
        "devices": len(state["devices"]),
        "locations": len(state["locations"]),
        "commands": len(state["commands"]),
    }


@app.post("/api/location/update")
def post_location_update(payload: LocationIn, _: None = Depends(_require_auth)):
    record = payload.model_dump()
    record["received_at"] = utc_iso()
    record["uploaded_at_ms"] = now_ms()
    if record["timestamp"] is None:
        record["timestamp"] = record["uploaded_at_ms"]

    with LOCK:
        state = _read_state()
        state["locations"].append(record)
        state["devices"][payload.device_id] = {
            "last_seen_ms": record["uploaded_at_ms"],
            "last_seen_at": record["received_at"],
        }
        _prune_state(state)
        _write_state(state)

    return {"ok": True, "saved": record}


@app.get("/api/location/latest")
def get_latest_location(device_id: Optional[str] = Query(default=None), _: None = Depends(_require_auth)):
    with LOCK:
        state = _read_state()
        latest = _latest_location(state, device_id)
    if not latest:
        raise HTTPException(status_code=404, detail="no location data yet")
    return {"ok": True, "latest": latest}


@app.get("/api/devices")
def list_devices(_: None = Depends(_require_auth)):
    with LOCK:
        state = _read_state()
        devices = _device_snapshot(state)
    return {"ok": True, "devices": devices}


@app.post("/api/location/request")
def request_location(payload: LocationRequestIn, _: None = Depends(_require_auth)):
    command = {
        "id": uuid.uuid4().hex,
        "device_id": payload.device_id,
        "type": "locate_now",
        "mode": payload.mode,
        "timeout_ms": payload.timeout_ms,
        "min_accuracy": payload.min_accuracy,
        "reason": payload.reason,
        "created_at_ms": now_ms(),
        "created_at": utc_iso(),
        "delivered_at_ms": None,
        "delivered_at": None,
        "completed_at_ms": None,
        "completed_at": None,
        "status": "pending",
        "detail": None,
    }
    with LOCK:
        state = _read_state()
        state["commands"].append(command)
        _prune_state(state)
        _write_state(state)
    return {"ok": True, "command": command}


@app.get("/api/device/commands", response_model=DevicePollOut)
def poll_device_commands(device_id: str = Query(..., min_length=1), _: None = Depends(_require_auth)):
    with LOCK:
        state = _read_state()
        commands: list[dict[str, Any]] = []
        for item in state["commands"]:
            if item.get("device_id") != device_id:
                continue
            if item.get("status") != "pending":
                continue
            item["status"] = "delivered"
            item["delivered_at_ms"] = now_ms()
            item["delivered_at"] = utc_iso()
            commands.append(item)
        if commands:
            _write_state(state)
    return DevicePollOut(now_ms=now_ms(), commands=commands)


@app.post("/api/device/commands/{command_id}/complete")
def complete_command(command_id: str, payload: CommandCompleteIn, _: None = Depends(_require_auth)):
    with LOCK:
        state = _read_state()
        for item in state["commands"]:
            if item.get("id") != command_id:
                continue
            item["status"] = payload.status
            item["detail"] = payload.detail
            item["completed_at_ms"] = now_ms()
            item["completed_at"] = utc_iso()
            _write_state(state)
            return {"ok": True, "command": item}
    raise HTTPException(status_code=404, detail="command not found")
