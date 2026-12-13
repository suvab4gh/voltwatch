"""
VoltWatch device simulator.

Registers the devices from devices.json (if missing) and sends one reading
per device every 2 seconds. Use --fault to make one device misbehave.

Examples:
    python sim.py
    python sim.py --fault overheat Battery-03
    python sim.py --fault spike Inverter-01
    python sim.py --fault silent Node-07
    python sim.py --fault bad Node-05        (sends invalid data -> 400)
"""
import argparse
import json
import os
import random
import time
from datetime import datetime, timezone
from pathlib import Path

import requests

INTERVAL_S = 2
FAULTS = ["overheat", "spike", "silent", "bad"]


def parse_args():
    p = argparse.ArgumentParser(description="VoltWatch device simulator")
    p.add_argument("--url", default="http://localhost:8080/api/v1")
    p.add_argument("--key", default=os.environ.get("VOLTWATCH_API_KEY", "dev-key-change-me"))
    p.add_argument("--fault", nargs=2, metavar=("KIND", "DEVICE"),
                   help="one of: " + ", ".join(FAULTS))
    args = p.parse_args()
    if args.fault and args.fault[0] not in FAULTS:
        p.error("fault KIND must be one of: " + ", ".join(FAULTS))
    return args


def register_devices(url, headers, devices):
    """Returns {device name: id}, registering any device the API doesn't know yet."""
    existing = {d["name"]: d["id"] for d in requests.get(url + "/devices", timeout=5).json()}
    for d in devices:
        if d["name"] in existing:
            continue
        body = {k: d[k] for k in ("name", "type", "minVoltage", "maxVoltage", "maxTempC")}
        res = requests.post(url + "/devices", json=body, headers=headers, timeout=5)
        res.raise_for_status()
        existing[d["name"]] = res.json()["id"]
        print(f"registered {d['name']} -> id {existing[d['name']]}")
    return existing


def make_reading(device, fault, tick):
    """Normal value + small noise. A faulty device drifts according to the fault kind."""
    voltage = device["nominalV"] * (1 + random.uniform(-0.01, 0.01))
    current = device["nominalA"] * (1 + random.uniform(-0.05, 0.05))
    temp = device["nominalT"] + random.uniform(-0.5, 0.5)

    if fault == "overheat":
        temp += min(tick * 3, 60)           # climbs 3 °C per reading: crosses max_temp_c, too slow for RATE_OF_CHANGE
    elif fault == "spike" and tick % 10 == 5:
        temp += 15                          # sudden jump -> RATE_OF_CHANGE
    elif fault == "bad":
        temp = 999                          # outside -40..150 -> API returns 400

    return {
        "voltage": round(voltage, 2),
        "currentA": round(current, 2),
        "tempC": round(temp, 2),
        "recordedAt": datetime.now(timezone.utc).isoformat(timespec="seconds").replace("+00:00", "Z"),
    }


def main():
    args = parse_args()
    headers = {"X-API-KEY": args.key}
    devices = json.loads((Path(__file__).parent / "devices.json").read_text())

    fault_kind, fault_device = args.fault if args.fault else (None, None)
    if fault_device and fault_device not in {d["name"] for d in devices}:
        raise SystemExit(f"unknown device {fault_device}")

    try:
        ids = register_devices(args.url, headers, devices)
    except requests.RequestException as e:
        raise SystemExit(f"cannot reach the API at {args.url}: {e}\n"
                         "Is the API running? Start it first: cd api, then .\\mvnw.cmd spring-boot:run "
                         "(Linux/Mac: ./mvnw spring-boot:run)")

    print(f"sending readings every {INTERVAL_S} s (Ctrl+C to stop)")
    tick = 0
    while True:
        for d in devices:
            fault = fault_kind if d["name"] == fault_device else None
            if fault == "silent":
                continue
            body = make_reading(d, fault, tick)
            body["deviceId"] = ids[d["name"]]
            try:
                res = requests.post(args.url + "/readings", json=body, headers=headers, timeout=5)
                print(f"{d['name']:<12} {body['tempC']:>7.2f} °C  -> {res.status_code}")
            except requests.RequestException as e:
                print(f"{d['name']:<12} failed: {e}")
        tick += 1
        time.sleep(INTERVAL_S)


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        print("\nstopped")
