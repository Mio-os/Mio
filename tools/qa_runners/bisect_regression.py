#!/usr/bin/env python3
"""G5 Automated Regression Bisect Runner: invokes `git bisect run` using a track's repro_command."""

from __future__ import annotations

import argparse
import json
import shlex
import subprocess
import sys
from pathlib import Path
from typing import Any

_REPO_ROOT = Path(__file__).resolve().parent.parent.parent
if str(_REPO_ROOT) not in sys.path:
    sys.path.insert(0, str(_REPO_ROOT))

from tools.qa_runners.common import REPO_ROOT, run_git, utc_now_iso, write_json_atomic


def count_commits_between(good_ref: str, bad_ref: str, repo: Path = REPO_ROOT) -> int:
    out = run_git(["rev-list", "--count", f"{good_ref}..{bad_ref}"], repo)
    return int(out) if out.isdigit() else 0


def run_bisect(
    good_ref: str,
    bad_ref: str,
    repro_command: str,
    *,
    repo: Path = REPO_ROOT,
    dry_run: bool = False,
    out_path: Path | None = None,
) -> dict[str, Any]:
    """Identify the exact culprit commit between good_ref and bad_ref.

    Safety: refuses to mutate a dirty primary repo unless dry_run=True (callers in live evolution
    should pass an isolated worktree path as `repo`).
    """
    commits_between = count_commits_between(good_ref, bad_ref, repo)
    report: dict[str, Any] = {
        "timestamp": utc_now_iso(),
        "good_ref": good_ref,
        "bad_ref": bad_ref,
        "commits_between": commits_between,
        "repro_command": repro_command,
        "dry_run": dry_run,
        "culprit_sha": None,
        "status": "SKIPPED",
    }

    if commits_between <= 1:
        report["status"] = "SINGLE_COMMIT_NO_BISECT_NEEDED"
        report["culprit_sha"] = run_git(["rev-parse", bad_ref], repo)
        if out_path:
            write_json_atomic(out_path, report)
        return report

    if dry_run:
        report["status"] = "DRY_RUN_READY"
        report["planned_steps"] = [
            f"git bisect start {bad_ref} {good_ref}",
            f"git bisect run {repro_command}",
            "git bisect reset",
        ]
        if out_path:
            write_json_atomic(out_path, report)
        return report

    if run_git(["status", "--porcelain"], repo):
        report["status"] = "REFUSED_DIRTY_WORKTREE"
        if out_path:
            write_json_atomic(out_path, report)
        return report

    try:
        subprocess.run(["git", "bisect", "start", bad_ref, good_ref], cwd=str(repo), check=True, capture_output=True)
        cmd = ["git", "bisect", "run", *shlex.split(repro_command, posix=False)]
        proc = subprocess.run(cmd, cwd=str(repo), capture_output=True, text=True, encoding="utf-8", errors="replace", check=False)
        first_bad = ""
        for line in proc.stdout.splitlines():
            if "is the first bad commit" in line:
                first_bad = line.split()[0]
                break
        report["culprit_sha"] = first_bad or None
        report["status"] = "FOUND" if first_bad else "INCONCLUSIVE"
        report["output_tail"] = (proc.stdout + "\n" + proc.stderr)[-1500:]
    finally:
        subprocess.run(["git", "bisect", "reset"], cwd=str(repo), capture_output=True, check=False)

    if out_path:
        write_json_atomic(out_path, report)
    return report


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="G5 Automated Regression Bisect")
    parser.add_argument("--good", required=True, help="Last known green commit SHA")
    parser.add_argument("--bad", default="HEAD", help="Failing commit SHA")
    parser.add_argument("--repro", default="", help="Command that exits 0 on pass and non-zero on failure")
    parser.add_argument("--result-json", default="", help="Extract repro_command from a RunnerResult JSON")
    parser.add_argument("--repo", default=str(REPO_ROOT), help="Isolated git worktree path")
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--out", default="")
    args = parser.parse_args(argv)

    repro = args.repro
    if not repro and args.result_json:
        data = json.loads(Path(args.result_json).read_text(encoding="utf-8"))
        repro = str(data.get("repro_command") or "")
    if not repro:
        print("ERROR: provide --repro or --result-json with repro_command")
        return 1

    rep = run_bisect(
        args.good,
        args.bad,
        repro,
        repo=Path(args.repo),
        dry_run=args.dry_run,
        out_path=Path(args.out) if args.out else None,
    )
    print(json.dumps(rep, indent=2, ensure_ascii=False))
    return 0 if rep["status"] in {"FOUND", "SINGLE_COMMIT_NO_BISECT_NEEDED", "DRY_RUN_READY"} else 2


if __name__ == "__main__":
    raise SystemExit(main())
