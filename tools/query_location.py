#!/usr/bin/env python3
from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
import time
import urllib.parse
import urllib.request
from math import cos, pi, sin, sqrt
from typing import Any

DEFAULT_BASE_URL = os.getenv("LOCATION_BRIDGE_URL", "http://127.0.0.1:8083")
DEFAULT_TOKEN = os.getenv("LOCATION_BRIDGE_TOKEN", "")
DEFAULT_DEVICE_ID = os.getenv("LOCATION_BRIDGE_DEVICE_ID", "")

_A = 6378245.0
_EE = 0.00669342162296594323
_PI = pi


def http_json(method: str, url: str, token: str, payload: dict[str, Any] | None = None) -> dict[str, Any]:
    data = None
    headers = {"Authorization": f"Bearer {token}"}
    if payload is not None:
        data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        headers["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    with urllib.request.urlopen(req, timeout=20) as resp:
        return json.loads(resp.read().decode("utf-8"))


def _out_of_china(lon: float, lat: float) -> bool:
    return not (73.66 < lon < 135.05 and 3.86 < lat < 53.55)


def _transform_lat(lon: float, lat: float) -> float:
    ret = -100.0 + 2.0 * lon + 3.0 * lat + 0.2 * lat * lat + 0.1 * lon * lat + 0.2 * sqrt(abs(lon))
    ret += (20.0 * sin(6.0 * lon * _PI) + 20.0 * sin(2.0 * lon * _PI)) * 2.0 / 3.0
    ret += (20.0 * sin(lat * _PI) + 40.0 * sin(lat / 3.0 * _PI)) * 2.0 / 3.0
    ret += (160.0 * sin(lat / 12.0 * _PI) + 320.0 * sin(lat * _PI / 30.0)) * 2.0 / 3.0
    return ret


def _transform_lon(lon: float, lat: float) -> float:
    ret = 300.0 + lon + 2.0 * lat + 0.1 * lon * lon + 0.1 * lon * lat + 0.1 * sqrt(abs(lon))
    ret += (20.0 * sin(6.0 * lon * _PI) + 20.0 * sin(2.0 * lon * _PI)) * 2.0 / 3.0
    ret += (20.0 * sin(lon * _PI) + 40.0 * sin(lon / 3.0 * _PI)) * 2.0 / 3.0
    ret += (150.0 * sin(lon / 12.0 * _PI) + 300.0 * sin(lon / 30.0 * _PI)) * 2.0 / 3.0
    return ret


def wgs84_to_gcj02(lat: float, lon: float) -> tuple[float, float]:
    if _out_of_china(lon, lat):
        return lat, lon
    dlat = _transform_lat(lon - 105.0, lat - 35.0)
    dlon = _transform_lon(lon - 105.0, lat - 35.0)
    rad_lat = lat / 180.0 * _PI
    magic = sin(rad_lat)
    magic = 1 - _EE * magic * magic
    sqrt_magic = sqrt(magic)
    dlat = (dlat * 180.0) / (((_A * (1 - _EE)) / (magic * sqrt_magic)) * _PI)
    dlon = (dlon * 180.0) / ((_A / sqrt_magic) * cos(rad_lat) * _PI)
    return lat + dlat, lon + dlon


def reverse_with_didi(lat: float, lon: float) -> dict[str, Any] | None:
    key = os.getenv("DIDI_MCP_KEY")
    if not key:
        return None
    gcj_lat, gcj_lon = wgs84_to_gcj02(lat, lon)
    cmd = [
        "mcporter",
        "call",
        f"https://mcp.didichuxing.com/mcp-servers?key={key}",
        "maps_regeocode",
        "--args",
        json.dumps({"location": f"{gcj_lon},{gcj_lat}"}, ensure_ascii=False),
    ]
    try:
        proc = subprocess.run(cmd, check=True, capture_output=True, text=True, timeout=30)
        raw = proc.stdout.strip()
        parsed = None
        try:
            parsed = json.loads(raw)
        except json.JSONDecodeError:
            parsed = None
        return {
            "input_wgs84": {"lat": lat, "lon": lon},
            "converted_gcj02": {"lat": gcj_lat, "lon": gcj_lon},
            "parsed": parsed,
            "raw": raw,
        }
    except Exception as exc:  # noqa: BLE001
        return {
            "input_wgs84": {"lat": lat, "lon": lon},
            "converted_gcj02": {"lat": gcj_lat, "lon": gcj_lon},
            "error": str(exc),
        }


def latest(base_url: str, token: str, device_id: str) -> dict[str, Any]:
    query = urllib.parse.urlencode({"device_id": device_id}) if device_id else ""
    url = f"{base_url.rstrip('/')}/api/location/latest"
    if query:
        url += f"?{query}"
    return http_json("GET", url, token)


def request_precise(base_url: str, token: str, device_id: str, timeout_ms: int, min_accuracy: float) -> dict[str, Any]:
    url = f"{base_url.rstrip('/')}/api/location/request"
    return http_json(
        "POST",
        url,
        token,
        {
            "device_id": device_id,
            "mode": "precise",
            "timeout_ms": timeout_ms,
            "min_accuracy": min_accuracy,
            "reason": "assistant-cli",
        },
    )


def devices(base_url: str, token: str) -> dict[str, Any]:
    return http_json("GET", f"{base_url.rstrip('/')}/api/devices", token)


def wait_for_fresh_location(base_url: str, token: str, device_id: str, timeout_sec: int, min_accuracy: float) -> dict[str, Any]:
    start = time.time()
    while time.time() - start < timeout_sec:
        try:
            data = latest(base_url, token, device_id)
            item = data["latest"]
            accuracy = item.get("accuracy")
            age_ms = int(time.time() * 1000) - int(item.get("timestamp") or 0)
            if age_ms <= 30000 and accuracy is not None and float(accuracy) <= min_accuracy:
                return data
            if age_ms <= 15000 and accuracy is not None and float(accuracy) <= 25:
                return data
        except Exception:
            pass
        time.sleep(2)
    return latest(base_url, token, device_id)


def main() -> int:
    parser = argparse.ArgumentParser(description="Query OpenClaw location bridge")
    parser.add_argument("action", choices=["devices", "latest", "request"])
    parser.add_argument("--base-url", default=DEFAULT_BASE_URL)
    parser.add_argument("--token", default=DEFAULT_TOKEN)
    parser.add_argument("--device-id", default=DEFAULT_DEVICE_ID)
    parser.add_argument("--timeout-sec", type=int, default=35)
    parser.add_argument("--timeout-ms", type=int, default=25000)
    parser.add_argument("--min-accuracy", type=float, default=12.0)
    parser.add_argument("--reverse", action="store_true")
    args = parser.parse_args()

    if not args.token:
        print("missing token: set LOCATION_BRIDGE_TOKEN or pass --token", file=sys.stderr)
        return 2

    if args.action == "devices":
        print(json.dumps(devices(args.base_url, args.token), ensure_ascii=False, indent=2))
        return 0

    if not args.device_id:
        print("--device-id required for latest/request", file=sys.stderr)
        return 2

    if args.action == "latest":
        data = latest(args.base_url, args.token, args.device_id)
    else:
        request_precise(args.base_url, args.token, args.device_id, args.timeout_ms, args.min_accuracy)
        data = wait_for_fresh_location(args.base_url, args.token, args.device_id, args.timeout_sec, args.min_accuracy)

    if args.reverse:
        item = data.get("latest") or {}
        lat = item.get("lat")
        lon = item.get("lon")
        if lat is not None and lon is not None:
            data["reverse"] = reverse_with_didi(float(lat), float(lon))

    print(json.dumps(data, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
