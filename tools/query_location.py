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
from typing import Any

DEFAULT_BASE_URL = os.getenv("LOCATION_BRIDGE_URL", "http://127.0.0.1:8083")
DEFAULT_TOKEN = os.getenv("LOCATION_BRIDGE_TOKEN", "")
DEFAULT_DEVICE_ID = os.getenv("LOCATION_BRIDGE_DEVICE_ID", "")


def http_json(method: str, url: str, token: str, payload: dict[str, Any] | None = None) -> dict[str, Any]:
    data = None
    headers = {"Authorization": f"Bearer {token}"}
    if payload is not None:
        data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        headers["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    with urllib.request.urlopen(req, timeout=20) as resp:
        return json.loads(resp.read().decode("utf-8"))


def reverse_with_didi(lat: float, lon: float) -> dict[str, Any] | None:
    key = os.getenv("DIDI_MCP_KEY")
    if not key:
        return None
    cmd = [
        "mcporter",
        "call",
        f"https://mcp.didichuxing.com/mcp-servers?key={key}",
        "maps_regeocode",
        "--args",
        json.dumps({"location": f"{lon},{lat}"}, ensure_ascii=False),
    ]
    try:
        proc = subprocess.run(cmd, check=True, capture_output=True, text=True, timeout=30)
        return {"raw": proc.stdout.strip()}
    except Exception as exc:  # noqa: BLE001
        return {"error": str(exc)}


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
