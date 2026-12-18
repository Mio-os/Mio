#!/usr/bin/env python3
"""Track 13: Dynamic A11y Audit (official axe-core JS via Python Playwright) + Static DOM A11y Gate."""

from __future__ import annotations

import json
import subprocess
import time
from pathlib import Path
from typing import Any

from tools.qa_runners.common import REPO_ROOT, Anomaly, RunnerResult, write_json_atomic
from tools.qa_runners.playwright_helper import ManagedWebUI


def run(
    *,
    scope: str = "diff",
    tier: str = "T2",
    fast_mode: bool = False,
    out_dir: Path,
    seed: int | None = None,
) -> tuple[RunnerResult, str]:
    t0 = time.perf_counter()
    anomalies: list[Anomaly] = []
    logs: list[str] = []

    # 1. Static TSX DOM A11y Gate (6 rules)
    dom_proc = subprocess.run(
        ["node", str(REPO_ROOT / "desktop" / "scripts" / "dom-a11y-gate.mjs")],
        cwd=str(REPO_ROOT),
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=60,
        check=False,
    )
    logs.append(f"=== STATIC DOM-A11Y-GATE (rc={dom_proc.returncode}) ===\n{dom_proc.stdout}\n{dom_proc.stderr}")
    if dom_proc.returncode != 0:
        anomalies.append(
            Anomaly(
                id="T13_STATIC_DOM_A11Y_FAIL",
                severity="high",
                summary=f"dom-a11y-gate.mjs exited {dom_proc.returncode}",
                repro_command="node desktop/scripts/dom-a11y-gate.mjs",
                remediation_hint="Fix static TSX accessibility violations (aria-label, inert, keyboard focus) reported by dom-a11y-gate.mjs.",
                file_hint="desktop/src/",
            )
        )

    # 2. Dynamic axe-core runtime scan via Python Playwright (offline local axe.min.js)
    axe_js = REPO_ROOT / "desktop" / "node_modules" / "axe-core" / "axe.min.js"
    if not axe_js.is_file():
        raise FileNotFoundError(f"axe-core not installed at {axe_js}; run `cd desktop; pnpm add -D axe-core`")

    axe_summary: dict[str, Any] = {}
    with ManagedWebUI(viewport=(1440, 900)) as ui:
        assert ui.page is not None
        # Inject official Deque axe-core from local node_modules (zero CDN / offline safe)
        ui.page.add_script_tag(path=str(axe_js))
        axe_res = ui.page.evaluate(
            """async () => {
                const res = await window.axe.run(document, {
                    resultTypes: ['violations', 'passes']
                });
                return {
                    axeVersion: res.testEngine?.version || 'unknown',
                    passesCount: res.passes.length,
                    violations: res.violations.map(v => ({
                        id: v.id,
                        impact: v.impact,
                        help: v.help,
                        nodeCount: v.nodes.length
                    }))
                };
            }"""
        )
        axe_summary = axe_res
        logs.append("=== DYNAMIC AXE-CORE ===\n" + json.dumps(axe_res, indent=2, ensure_ascii=False))
        critical_violations = [v for v in axe_res.get("violations", []) if v.get("impact") == "critical"]
        for v in critical_violations[:8]:
            anomalies.append(
                Anomaly(
                    id=f"T13_AXE_CRITICAL_{v['id'].upper()}",
                    severity="high",
                    summary=f"axe-core critical violation '{v['id']}' ({v['nodeCount']} nodes): {v['help']}",
                    repro_command="python tools/qa_runners/run_track.py --track 13 --force",
                    remediation_hint="Add semantic ARIA attributes, button labels, or landmark roles in desktop/src/.",
                    file_hint="desktop/src/",
                )
            )

    axe_rules_checked = int(axe_summary.get("passesCount") or 0) + len(axe_summary.get("violations") or [])
    rep_path = out_dir / "axe_report.json"
    report = {
        "static_dom_a11y_rc": dom_proc.returncode,
        "axe_version": axe_summary.get("axeVersion"),
        "axe_rules_checked": axe_rules_checked,
        "axe_passes": axe_summary.get("passesCount", 0),
        "axe_violations_total": len(axe_summary.get("violations") or []),
        "axe_critical_count": sum(1 for v in (axe_summary.get("violations") or []) if v.get("impact") == "critical"),
        "violations": axe_summary.get("violations", []),
    }
    write_json_atomic(rep_path, report)
    dur = round(time.perf_counter() - t0, 2)
    res = RunnerResult(
        track_id=13,
        track_slug="a11y_semantics",
        scope=scope,
        tier=tier,
        fast_mode=fast_mode,
        status="PASS" if not anomalies else "FAIL",
        exit_code=0 if not anomalies else 2,
        duration_s=dur,
        cases_executed=axe_rules_checked + 1,
        passed=(axe_rules_checked + 1) - len(anomalies),
        failed=len(anomalies),
        repro_command="python tools/qa_runners/run_track.py --track 13 --force",
        metrics=report,
        anomalies=anomalies,
        evidence_files=[str(rep_path.resolve())],
    )
    return res, "\n".join(logs)
