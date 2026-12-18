#!/usr/bin/env python3
"""Productized Android hardware `dumpsys gfxinfo framestats` profiler (dynamic ADB discovery & screen-proportional swipes)."""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import time
from pathlib import Path
from typing import Any

PKG = "com.mine.mio"


def discover_adb_device(explicit_serial: str | None = None) -> str | None:
    if explicit_serial:
        return explicit_serial
    try:
        proc = subprocess.run(["adb", "devices"], capture_output=True, text=True, timeout=10, check=False)
    except Exception:
        return None
    for line in proc.stdout.splitlines()[1:]:
        parts = line.strip().split()
        if len(parts) >= 2 and parts[1] == "device":
            return parts[0]
    return None


def _adb(serial: str, *args: str, timeout: int = 20) -> str:
    proc = subprocess.run(
        ["adb", "-s", serial, *args],
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=timeout,
        check=False,
    )
    return proc.stdout


def get_screen_size(serial: str) -> tuple[int, int]:
    out = _adb(serial, "shell", "wm", "size")
    m = re.search(r"(\d+)x(\d+)", out)
    if m:
        return int(m.group(1)), int(m.group(2))
    return 720, 1600


def parse_gfxinfo(raw: str) -> dict[str, Any]:
    """Parse Android `dumpsys gfxinfo <pkg> framestats` PROFILEDATA (Flags==0) into ms percentiles."""
    total_ms: list[float] = []
    in_profile = False
    for line in raw.splitlines():
        s = line.strip()
        if s == "---PROFILEDATA---":
            in_profile = not in_profile
            continue
        if not in_profile or not s or s.startswith("Flags,"):
            continue
        cols = s.split(",")
        if len(cols) < 14:
            continue
        try:
            flags = int(cols[0])
            if flags != 0:
                continue
            intended_vsync = int(cols[1])
            frame_completed = int(cols[13])
            if frame_completed > intended_vsync:
                total_ms.append((frame_completed - intended_vsync) / 1_000_000.0)
        except ValueError:
            continue

    def pct(arr: list[float], p: float) -> float:
        if not arr:
            return 0.0
        sa = sorted(arr)
        idx = min(len(sa) - 1, max(0, int(round((p / 100.0) * (len(sa) - 1)))))
        return round(sa[idx], 2)

    janky = sum(1 for x in total_ms if x > 16.67)
    severe = sum(1 for x in total_ms if x > 33.33)
    return {
        "frames": len(total_ms),
        "p50_ms": pct(total_ms, 50),
        "p90_ms": pct(total_ms, 90),
        "p95_ms": pct(total_ms, 95),
        "p99_ms": pct(total_ms, 99),
        "max_ms": round(max(total_ms), 2) if total_ms else 0.0,
        "janky_frames": janky,
        "jank_ratio_pct": round((janky / len(total_ms)) * 100.0, 2) if total_ms else 0.0,
        "severe_gt33ms": severe,
    }


def run_live_smoke_gfx(serial: str) -> dict[str, Any]:
    """Non-destructive hardware gfxinfo smoke: launches Mio, performs screen-proportional flings, reads framestats."""
    w, h = get_screen_size(serial)
    _adb(serial, "shell", "input", "keyevent", "KEYCODE_WAKEUP")
    _adb(serial, "shell", "monkey", "-p", PKG, "-c", "android.intent.category.LAUNCHER", "1")
    time.sleep(1.5)
    _adb(serial, "shell", "dumpsys", "gfxinfo", PKG, "reset")
    time.sleep(0.3)

    cx = w // 2
    y_top = int(h * 0.28)
    y_bot = int(h * 0.76)
    for _ in range(4):
        _adb(serial, "shell", "input", "swipe", str(cx), str(y_bot), str(cx), str(y_top), "220")
        time.sleep(0.35)
    for _ in range(4):
        _adb(serial, "shell", "input", "swipe", str(cx), str(y_top), str(cx), str(y_bot), "220")
        time.sleep(0.35)

    raw = _adb(serial, "shell", "dumpsys", "gfxinfo", PKG, "framestats")
    stats = parse_gfxinfo(raw)
    stats["serial"] = serial
    stats["screen"] = f"{w}x{h}"
    return stats


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Productized Android hardware gfxinfo profiler")
    parser.add_argument("--serial", default=None)
    parser.add_argument("--out-json", default="")
    args = parser.parse_args(argv)

    serial = discover_adb_device(args.serial)
    if not serial:
        print(json.dumps({"online": False, "reason": "No ADB device detected"}))
        return 1
    stats = run_live_smoke_gfx(serial)
    if args.out_json:
        Path(args.out_json).write_text(json.dumps(stats, indent=2), encoding="utf-8")
    print(json.dumps(stats, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
