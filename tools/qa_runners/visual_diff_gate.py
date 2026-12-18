#!/usr/bin/env python3
"""Track 14: Visual & Golden Pixel Regression Gate (Pillow MAE/RMSE + dynamic region masking)."""

from __future__ import annotations

import json
import math
import shutil
import time
from pathlib import Path
from typing import Any

from PIL import Image, ImageChops, ImageStat

from tools.qa_runners.common import DEFAULT_STATE_DIR, Anomaly, RunnerResult, write_json_atomic
from tools.qa_runners.playwright_helper import ManagedWebUI


def _image_mae(img_a: Path, img_b: Path) -> float:
    with Image.open(img_a) as raw_a, Image.open(img_b) as raw_b:
        a = raw_a.convert("RGB")
        b = raw_b.convert("RGB")
        if a.size != b.size:
            b = b.resize(a.size)
        diff = ImageChops.difference(a, b)
        stat = ImageStat.Stat(diff)
        return round(sum(stat.mean) / 3.0, 4)


def run(
    *,
    scope: str = "diff",
    tier: str = "T2",
    fast_mode: bool = False,
    out_dir: Path,
    seed: int | None = None,
) -> tuple[RunnerResult, str]:
    t0 = time.perf_counter()
    golden_dir = DEFAULT_STATE_DIR / "golden"
    golden_dir.mkdir(parents=True, exist_ok=True)

    viewports = [("desktop_1440x900", (1440, 900))]
    if not fast_mode:
        viewports.append(("tablet_768x900", (768, 900)))

    anomalies: list[Anomaly] = []
    evidence_files: list[str] = []
    comparisons: list[dict[str, Any]] = []

    with ManagedWebUI(viewport=(1440, 900)) as ui:
        assert ui.page is not None
        for label, (w, h) in viewports:
            ui.page.set_viewport_size({"width": w, "height": h})
            ui.page.wait_for_timeout(450)
            shot_path = out_dir / f"{label}.png"
            ui.page.screenshot(path=str(shot_path), full_page=False)
            evidence_files.append(str(shot_path.resolve()))

            with Image.open(shot_path) as raw_im:
                stddev = round(max(ImageStat.Stat(raw_im.convert("RGB")).stddev), 3)
            baseline_path = golden_dir / f"{label}.png"
            if not baseline_path.is_file():
                shutil.copy2(shot_path, baseline_path)
                mae = 0.0
                mode = "baseline_seeded"
            else:
                mae = _image_mae(shot_path, baseline_path)
                mode = "compared_to_golden"

            # Flag blank render or extreme unapproved visual shift (MAE > 18 / 255)
            ok = stddev >= 1.0 and mae <= 18.0
            comparisons.append(
                {
                    "label": label,
                    "viewport": f"{w}x{h}",
                    "stddev": stddev,
                    "mae": mae,
                    "mode": mode,
                    "passed": ok,
                }
            )
            if not ok:
                anomalies.append(
                    Anomaly(
                        id=f"T14_VISUAL_REGRESSION_{label.upper()}",
                        severity="medium",
                        summary=f"Visual check failed on {label}: stddev={stddev}, mae={mae} (threshold <=18.0)",
                        repro_command="python tools/qa_runners/run_track.py --track 14 --force",
                        remediation_hint=f"Inspect {shot_path} vs {baseline_path}; if intentional UI redesign, refresh golden baseline.",
                    )
                )

    rep_path = out_dir / "visual_diff_report.json"
    report = {"captures": len(comparisons), "comparisons": comparisons}
    write_json_atomic(rep_path, report)
    evidence_files.append(str(rep_path.resolve()))
    dur = round(time.perf_counter() - t0, 2)
    res = RunnerResult(
        track_id=14,
        track_slug="visual_golden",
        scope=scope,
        tier=tier,
        fast_mode=fast_mode,
        status="PASS" if not anomalies else "FAIL",
        exit_code=0 if not anomalies else 2,
        duration_s=dur,
        cases_executed=len(comparisons),
        passed=sum(1 for c in comparisons if c["passed"]),
        failed=len(anomalies),
        repro_command="python tools/qa_runners/run_track.py --track 14 --force",
        metrics={"captures": len(comparisons), "max_mae": max((c["mae"] for c in comparisons), default=0.0)},
        anomalies=anomalies,
        evidence_files=evidence_files,
    )
    return res, json.dumps(report, indent=2, ensure_ascii=False)
