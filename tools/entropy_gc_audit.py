#!/usr/bin/env python3
"""Periodic architectural entropy & garbage-collection scanner for Mio (Layer 5.2).

Scans the entire monorepo for creeping structural entropy before it breaks hard caps:
  1. Production files over 85% of hard line limits (Rust >680/800, Kotlin/TS/TSX/CSS >510/600).
  2. Production `TODO` / `FIXME` / `HACK` / `XXX` technical debt markers.
  3. Exact 100% surface coverage stats (`docs/specs/full_surface_registry.json`).
  4. Optional `--write` refreshes `docs/exec-plans/tech-debt-tracker.md` atomically.
"""

from __future__ import annotations

import argparse
import datetime
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TRACKER = ROOT / "docs" / "exec-plans" / "tech-debt-tracker.md"
REGISTRY = ROOT / "docs" / "specs" / "full_surface_registry.json"

RUST_TEST_MOD_RE = re.compile(r"#\[cfg\((?:test|all\([^)]*\btest\b[^)]*\))\)\]")
DEBT_TAG_RE = re.compile(r"(?://|#|/\*)\s*(TODO|FIXME|HACK|XXX)\b", re.I)

PROD_ROOTS = (
    "core-rs/crates",
    "core-rs/platforms",
    "core",
    "feature",
    "app",
    "client",
    "platform",
    "server",
    "desktop/src",
)
EXEMPT_PREFIXES = (
    "client/renderengine/src/main/java/org/intellij/markdown/",
    "client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/color/",
    "desktop/src/api/generated/",
)


def _is_test_path(rel: str) -> bool:
    return any(
        seg in rel
        for seg in ("/test/", "/tests/", "/androidTest/", "/jvmTest/", ".test.ts", ".test.tsx", "_test.rs")
    )


def scan_entropy(root: Path = ROOT) -> dict:
    near_cap: list[dict] = []
    over_cap: list[dict] = []
    debt_markers: dict[str, int] = {"TODO": 0, "FIXME": 0, "HACK": 0, "XXX": 0}
    debt_hotspots: list[tuple[str, int]] = []
    scanned_files = 0

    for base in PROD_ROOTS:
        d = root / base
        if not d.is_dir():
            continue
        for p in sorted(d.rglob("*")):
            if not p.is_file():
                continue
            suf = p.suffix.lower()
            if suf not in (".rs", ".kt", ".ts", ".tsx", ".css"):
                continue
            rel = p.relative_to(root).as_posix()
            if any(seg in rel.split("/") for seg in ("build", "target", "node_modules", "dist", ".cxx", ".gradle")):
                continue
            if any(rel.startswith(ex) for ex in EXEMPT_PREFIXES) or _is_test_path(rel):
                continue

            scanned_files += 1
            raw = p.read_text(encoding="utf-8", errors="ignore")
            lines = raw.splitlines()

            if suf == ".rs":
                prod_lines = len(lines)
                for idx, line in enumerate(lines):
                    if RUST_TEST_MOD_RE.search(line):
                        prod_lines = idx
                        break
                cap, warn = 800, 680
            else:
                prod_lines = len(lines)
                cap, warn = 600, 510

            if prod_lines > cap:
                over_cap.append({"file": rel, "lines": prod_lines, "cap": cap})
            elif prod_lines > warn:
                near_cap.append({"file": rel, "lines": prod_lines, "cap": cap})

            file_tags = 0
            for line in lines[:prod_lines]:
                m = DEBT_TAG_RE.search(line)
                if m:
                    tag = m.group(1).upper()
                    debt_markers[tag] = debt_markers.get(tag, 0) + 1
                    file_tags += 1
            if file_tags > 0:
                debt_hotspots.append((rel, file_tags))

    near_cap.sort(key=lambda x: (-x["lines"] / x["cap"], x["file"]))
    over_cap.sort(key=lambda x: (-x["lines"], x["file"]))
    debt_hotspots.sort(key=lambda x: (-x[1], x[0]))

    reg_summary = {}
    reg_path = root / "docs" / "specs" / "full_surface_registry.json"
    if reg_path.is_file():
        reg_summary = json.loads(reg_path.read_text(encoding="utf-8")).get("summary", {})

    return {
        "generatedAt": datetime.datetime.now().strftime("%Y-%m-%d %H:%M"),
        "scannedProdFiles": scanned_files,
        "overCapCount": len(over_cap),
        "overCapFiles": over_cap,
        "nearCapCount": len(near_cap),
        "nearCapTop15": near_cap[:15],
        "debtMarkers": debt_markers,
        "debtHotspotsTop10": [{"file": f, "count": c} for f, c in debt_hotspots[:10]],
        "surfaceCoverage": reg_summary,
    }


def render_markdown_section(report: dict) -> str:
    sc = report.get("surfaceCoverage") or {}
    lines = [
        f"- **巡检时间**：{report['generatedAt']} · **扫描生产文件**：{report['scannedProdFiles']} 个",
        f"- **超硬门文件（必须归零）**：{report['overCapCount']} 个",
        f"- **超 85% 行数预警区文件（下一批拆薄候选）**：{report['nearCapCount']} 个",
        (
            f"- **生产代码债务标记**：TODO={report['debtMarkers'].get('TODO', 0)} · "
            f"FIXME={report['debtMarkers'].get('FIXME', 0)} · "
            f"HACK={report['debtMarkers'].get('HACK', 0)} · "
            f"XXX={report['debtMarkers'].get('XXX', 0)}"
        ),
    ]
    if sc:
        lines.append(
            f"- **契约覆盖基线**：Rust DTO {sc.get('totalRustModelTypes', 0)}（TS 自动生成 {sc.get('wireTypesGeneratedToTs', 0)}，Kotlin 核验 {sc.get('kotlinMappedTypes', 0)}）· "
            f"HTTP 路由 {sc.get('totalRustRoutes', 0)}（双核互通 {sc.get('sharedDualCoreRoutes', 0)}）"
        )
    if report["nearCapTop15"]:
        lines.append("")
        lines.append("### 行数超 85% 预警热点（Top 15）")
        lines.append("")
        lines.append("| 文件 | 当前行数 | 硬上限 | 占比 |")
        lines.append("|---|---:|---:|---:|")
        for item in report["nearCapTop15"]:
            pct = item["lines"] * 100.0 / item["cap"]
            lines.append(f"| `{item['file']}` | {item['lines']} | {item['cap']} | {pct:.1f}% |")
    return "\n".join(lines)


def update_tracker(report: dict, tracker_path: Path = TRACKER) -> None:
    start_mark = "<!-- ENTROPY_GC_REPORT_START -->"
    end_mark = "<!-- ENTROPY_GC_REPORT_END -->"
    body = render_markdown_section(report)
    txt = tracker_path.read_text(encoding="utf-8")
    if start_mark in txt and end_mark in txt:
        pre, rest = txt.split(start_mark, 1)
        _, post = rest.split(end_mark, 1)
        new_txt = f"{pre}{start_mark}\n{body}\n{end_mark}{post}"
        tracker_path.write_text(new_txt, encoding="utf-8")


def main() -> int:
    parser = argparse.ArgumentParser(description="Mio architectural entropy & GC audit.")
    parser.add_argument("--write", action="store_true", help="Refresh docs/exec-plans/tech-debt-tracker.md")
    parser.add_argument("--json", action="store_true", help="Emit JSON output")
    args = parser.parse_args()

    report = scan_entropy(ROOT)
    if args.write:
        update_tracker(report, TRACKER)

    if args.json:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    else:
        print(
            f"entropyGC ✓ 扫描 {report['scannedProdFiles']} 个生产文件："
            f"超硬门={report['overCapCount']}，超85%预警={report['nearCapCount']}，"
            f"债务标记={sum(report['debtMarkers'].values())}"
        )
    return 0 if report["overCapCount"] == 0 else 1


if __name__ == "__main__":
    raise SystemExit(main())
