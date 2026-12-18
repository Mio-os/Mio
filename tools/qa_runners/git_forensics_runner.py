#!/usr/bin/env python3
"""Track 19: Git History & Bugfix Forensics (Churn x Complexity Hotspots, Fix-of-Fix Clusters, Temporal Coupling, Aged Debt)."""

from __future__ import annotations

import collections
import math
import re
import subprocess
import time
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

from tools.qa_runners.common import (
    REPO_ROOT,
    Anomaly,
    RunnerResult,
    run_git,
    write_json_atomic,
)

PROD_EXTS = {".rs", ".kt", ".ts", ".tsx"}
PROD_PREFIXES = ("core-rs/crates/", "core-rs/platforms/", "core/", "feature/", "client/", "platform/", "desktop/src/")
TEST_SKIP_MARKERS = ("/tests/", "/test/", "/jvmTest/", "/androidTest/", "desktop/src/api/generated/", ".test.", ".spec.")
EXEMPT_DEBT_PREFIXES = (
    "client/renderengine/src/main/java/org/intellij/markdown/",
    "client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/color/",
)
FIX_COMMIT_RE = re.compile(r"\b(?:fix|bug|hotfix|regression|revert|crash|leak|race|repair|drift|parity)\b", re.IGNORECASE)
DEBT_COMMENT_RE = re.compile(r"(?://|/\*|\*)\s*\b(FIXME|HACK|XXX)\b")


def _is_prod_code(rel: str) -> bool:
    if not rel.startswith(PROD_PREFIXES):
        return False
    if any(m in rel for m in TEST_SKIP_MARKERS):
        return False
    return Path(rel).suffix.lower() in PROD_EXTS


def _layer_of(rel: str) -> str:
    if rel.startswith("core-rs/"):
        return "rust"
    if rel.startswith("core/"):
        return "jvm_core"
    if rel.startswith(("feature/", "client/", "platform/", "app/")):
        return "android"
    if rel.startswith("desktop/"):
        return "desktop"
    if rel.startswith("docs/"):
        return "docs"
    return "other"


def _blame_age_days(rel: str, lineno: int) -> float:
    try:
        proc = subprocess.run(
            ["git", "blame", "--porcelain", "-L", f"{lineno},{lineno}", "--", rel],
            cwd=str(REPO_ROOT),
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=10,
            check=False,
        )
        for line in proc.stdout.splitlines():
            if line.startswith("committer-time "):
                ts = int(line.split()[1])
                age = (time.time() - ts) / 86400.0
                return round(max(0.0, age), 1)
    except Exception:
        pass
    return 0.0


def run(
    *,
    scope: str = "full",
    tier: str = "T2",
    fast_mode: bool = False,
    out_dir: Path,
    seed: int | None = None,
) -> tuple[RunnerResult, str]:
    t0 = time.perf_counter()
    max_commits = 120 if fast_mode else 250
    raw_log = run_git(["log", f"-n{max_commits}", "--pretty=format:===%h|%ct|%s", "--numstat"])

    commits: list[dict[str, Any]] = []
    cur: dict[str, Any] | None = None
    for line in raw_log.splitlines():
        if line.startswith("==="):
            if cur is not None:
                commits.append(cur)
            parts = line[3:].split("|", 2)
            sha = parts[0] if len(parts) > 0 else ""
            ts = int(parts[1]) if len(parts) > 1 and parts[1].isdigit() else 0
            subj = parts[2] if len(parts) > 2 else ""
            cur = {
                "sha": sha,
                "ts": ts,
                "subject": subj,
                "is_fix": bool(FIX_COMMIT_RE.search(subj)),
                "is_revert": "revert" in subj.lower(),
                "files": [],
                "touched_tests": False,
            }
        elif cur is not None and "\t" in line:
            cols = line.split("\t")
            if len(cols) >= 3:
                fpath = cols[2].strip().replace("\\", "/")
                if " => " in fpath:
                    fpath = fpath.split(" => ")[-1].strip("{}")
                adds = int(cols[0]) if cols[0].isdigit() else 0
                dels = int(cols[1]) if cols[1].isdigit() else 0
                cur["files"].append((fpath, adds + dels))
                if any(m in fpath for m in ("/tests/", "/test/", ".test.", ".spec.")):
                    cur["touched_tests"] = True
    if cur is not None:
        commits.append(cur)

    now_ts = time.time()
    total_touches: collections.Counter[str] = collections.Counter()
    fix_touches: collections.Counter[str] = collections.Counter()
    fix_no_test_14d: collections.Counter[str] = collections.Counter()
    churn_lines: collections.Counter[str] = collections.Counter()
    pair_cochange: collections.Counter[tuple[str, str]] = collections.Counter()
    reverts: list[dict[str, Any]] = []

    for c in commits:
        if c["is_revert"]:
            reverts.append({"sha": c["sha"], "subject": c["subject"]})
        prod_in_commit: list[str] = []
        for fpath, delta in c["files"]:
            if not _is_prod_code(fpath):
                continue
            prod_in_commit.append(fpath)
            total_touches[fpath] += 1
            churn_lines[fpath] += delta
            if c["is_fix"]:
                fix_touches[fpath] += 1
                if (now_ts - c["ts"]) <= 14 * 86400 and not c["touched_tests"]:
                    fix_no_test_14d[fpath] += 1
        # Temporal coupling across distinct architectural layers (skip massive refactor commits > 25 files)
        unique_prod = sorted(set(prod_in_commit))
        if 2 <= len(unique_prod) <= 25:
            for i in range(len(unique_prod)):
                for j in range(i + 1, len(unique_prod)):
                    a, b = unique_prod[i], unique_prod[j]
                    if _layer_of(a) != _layer_of(b):
                        pair_cochange[(a, b)] += 1

    # Rank Churn x Complexity Hotspots (existing prod files)
    hotspots: list[dict[str, Any]] = []
    for fpath, touches in total_touches.items():
        p = REPO_ROOT / fpath
        if not p.is_file():
            continue
        loc = len(p.read_text(encoding="utf-8", errors="ignore").splitlines())
        fixes = fix_touches[fpath]
        score = round((fixes * 3.0 + touches) * math.log2(loc + 2), 2)
        hotspots.append(
            {
                "file": fpath,
                "layer": _layer_of(fpath),
                "loc": loc,
                "commits": touches,
                "fix_commits": fixes,
                "fix_ratio": round(fixes / max(1, touches), 2),
                "churn_lines": churn_lines[fpath],
                "hotspot_score": score,
            }
        )
    hotspots.sort(key=lambda x: x["hotspot_score"], reverse=True)
    top_hotspots = hotspots[:20]

    fix_clusters = [
        {"file": f, "untested_fixes_14d": cnt, "total_fixes": fix_touches[f]}
        for f, cnt in fix_no_test_14d.most_common(15)
        if cnt >= 3 and (REPO_ROOT / f).is_file()
    ]

    temporal_couplings: list[dict[str, Any]] = []
    for (a, b), co_cnt in pair_cochange.most_common(30):
        if co_cnt < 4:
            continue
        denom = min(total_touches[a], total_touches[b])
        ratio = round(co_cnt / max(1, denom), 2)
        if ratio >= 0.55 and (REPO_ROOT / a).is_file() and (REPO_ROOT / b).is_file():
            temporal_couplings.append(
                {"file_a": a, "file_b": b, "co_changes": co_cnt, "coupling_ratio": ratio}
            )

    # Aged FIXME / HACK / XXX markers in non-exempt Mio production files
    tracked = [f.strip().replace("\\", "/") for f in run_git(["ls-files"]).splitlines() if f.strip()]
    aged_debt: list[dict[str, Any]] = []
    for rel in tracked:
        if not _is_prod_code(rel) or any(rel.startswith(ex) for ex in EXEMPT_DEBT_PREFIXES):
            continue
        p = REPO_ROOT / rel
        if not p.is_file():
            continue
        text = p.read_text(encoding="utf-8", errors="ignore")
        if p.suffix.lower() == ".rs" and "#[cfg(test)]" in text:
            text = text.split("#[cfg(test)]", 1)[0]
        for lineno, line in enumerate(text.splitlines(), 1):
            m = DEBT_COMMENT_RE.search(line)
            if m:
                age_d = _blame_age_days(rel, lineno)
                aged_debt.append(
                    {
                        "tag": m.group(1),
                        "file": rel,
                        "line": lineno,
                        "age_days": age_d,
                        "snippet": line.strip()[:120],
                    }
                )

    anomalies: list[Anomaly] = []
    for item in aged_debt:
        if item["age_days"] >= 30.0:
            anomalies.append(
                Anomaly(
                    id=f"T19_AGED_{item['tag']}",
                    severity="medium",
                    summary=f"Aged {item['tag']} ({item['age_days']}d) in {item['file']}:{item['line']}",
                    repro_command="python tools/qa_runners/run_track.py --track 19 --force",
                    remediation_hint=f"Resolve or convert aged {item['tag']} in {item['file']}:{item['line']} into a tracked ExecPlan/test.",
                    file_hint=f"{item['file']}:{item['line']}",
                )
            )

    report = {
        "generated_at": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "commits_analyzed": len(commits),
        "fix_commits_count": sum(1 for c in commits if c["is_fix"]),
        "reverts": reverts,
        "hotspots": top_hotspots,
        "fix_clusters": fix_clusters,
        "temporal_couplings": temporal_couplings[:15],
        "aged_debt": aged_debt,
    }
    rep_path = out_dir / "git_forensics_report.json"
    write_json_atomic(rep_path, report)

    dur = round(time.perf_counter() - t0, 2)
    status = "PASS" if not anomalies else "FAIL"
    res = RunnerResult(
        track_id=19,
        track_slug="git_forensics",
        scope=scope,
        tier=tier,
        fast_mode=fast_mode,
        status=status,
        exit_code=0 if not anomalies else 2,
        duration_s=dur,
        cases_executed=max(1, len(commits)),
        passed=max(1, len(commits)) - len(anomalies),
        failed=len(anomalies),
        repro_command="python tools/qa_runners/run_track.py --track 19 --force",
        metrics={
            "commits_analyzed": len(commits),
            "fix_commits": report["fix_commits_count"],
            "reverts_count": len(reverts),
            "hotspots_count": len(top_hotspots),
            "top_hotspot": top_hotspots[0]["file"] if top_hotspots else "",
            "fix_clusters_count": len(fix_clusters),
            "temporal_couplings_count": len(temporal_couplings),
            "aged_debt_count": len(aged_debt),
        },
        anomalies=anomalies,
        evidence_files=[str(rep_path.resolve())],
    )
    log_lines = [
        f"Git forensics analyzed {len(commits)} commits ({report['fix_commits_count']} fixes, {len(reverts)} reverts).",
        "Top 10 Churn x Complexity Hotspots:",
        *[f"  #{i+1} score={h['hotspot_score']} fixes={h['fix_commits']}/{h['commits']} loc={h['loc']} {h['file']}" for i, h in enumerate(top_hotspots[:10])],
        f"Untested 14d fix clusters (>=3): {len(fix_clusters)}",
        f"Cross-layer temporal couplings (>=4, >=0.55): {len(temporal_couplings)}",
        f"Aged FIXME/HACK/XXX markers: {len(aged_debt)}",
    ]
    return res, "\n".join(log_lines) + "\n"
