#!/usr/bin/env python3
"""Doc-Gardener & Harness Health Auditor for Mio (Layer 5.3).

Implements OpenAI's Doc-Gardening + Anthropic's 100-pt `CLAUDE.md` quality rubric
+ `harness-audit` hygiene checks:
  1. Scores root `CLAUDE.md` (`AGENTS.md`) and ALL 5 subdirectory `AGENTS.md` files
     (core-rs, desktop, core, feature, platform/android) out of 100 points.
  2. Verifies EVERY relative markdown link and backticked repo file path actually exists.
  3. Audits `.agents/hooks.json` & global `dev-harness` plugin wiring (JSON validity,
     hook script existence, subagent frontmatter, no duplicate enabled global guardrails).
  4. Fails non-zero if any AGENTS.md scores < 85/100 or has broken paths/scripts.
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
GLOBAL_PLUGINS_DIR = Path.home() / ".gemini" / "config" / "plugins"

AGENTS_FILES = [
    ("CLAUDE.md", 120),
    ("core-rs/AGENTS.md", 80),
    ("desktop/AGENTS.md", 80),
    ("core/AGENTS.md", 80),
    ("feature/AGENTS.md", 80),
    ("platform/android/AGENTS.md", 80),
]

MD_LINK_RE = re.compile(r"!?\[[^\]]*\]\(([^)]+)\)")
BACKTICK_RE = re.compile(r"`([^`\n]+)`")
REPO_PATH_PREFIXES = ("tools/", "docs/", "core-rs/", "core/", "feature/", "platform/", "desktop/", ".agents/", "app/", "client/", "server/")
CMD_HINT_RE = re.compile(r"(?:python|cargo|pnpm|node|gradlew|powershell)\s+", re.I)


def _strip_fences(txt: str) -> str:
    out: list[str] = []
    in_fence = False
    for line in txt.splitlines():
        if line.lstrip().startswith("```"):
            in_fence = not in_fence
            continue
        if not in_fence:
            out.append(line)
    return "\n".join(out)


def audit_agents_file(root: Path, rel: str, max_lines: int) -> dict:
    p = root / rel
    if not p.is_file():
        return {"file": rel, "score": 0, "lines": 0, "issues": [f"Missing file: {rel}"]}

    txt = p.read_text(encoding="utf-8")
    lines = txt.splitlines()
    nlines = len(lines)
    issues: list[str] = []

    # 1. Commands/Workflows (20 pts)
    cmd_hits = len(CMD_HINT_RE.findall(txt))
    s_cmd = 20 if cmd_hits >= 2 else (10 if cmd_hits == 1 else 0)
    if s_cmd < 20:
        issues.append("Commands section has fewer than 2 executable commands")

    # 2. Architecture Clarity (20 pts)
    has_scope = any(k in txt for k in ("目录", "领地", "本目录", "模块", "分层", "插槽"))
    s_arch = 20 if has_scope else 10
    if s_arch < 20:
        issues.append("Missing clear module/directory scope description")

    # 3. Non-Obvious Patterns & Gotchas (15 pts)
    has_gotchas = any(k in txt for k in ("硬红线", "严禁", "禁止", "防呆", "对齐"))
    s_gotcha = 15 if has_gotchas else 5
    if s_gotcha < 15:
        issues.append("Missing project-specific hard invariants/gotchas")

    # 4. Conciseness (15 pts)
    if nlines <= max_lines:
        s_concise = 15
    elif nlines <= int(max_lines * 1.25):
        s_concise = 10
        issues.append(f"Line count {nlines} exceeds target {max_lines}")
    else:
        s_concise = 0
        issues.append(f"Bloated AGENTS file: {nlines} lines > {max_lines} budget")

    # 5. Currency — every relative markdown link AND backticked repo path must exist (15 pts)
    broken_links: list[str] = []
    stripped = _strip_fences(txt)
    for raw in MD_LINK_RE.findall(stripped):
        target = raw.strip().split()[0].strip("<>").split("#", 1)[0]
        if not target or target.startswith(("http://", "https://", "mailto:")):
            continue
        if not (p.parent / target).resolve().exists():
            broken_links.append(target)

    for raw_bt in BACKTICK_RE.findall(stripped):
        for raw_tok in raw_bt.strip().split():
            token = raw_tok.strip(".,;:()'\"[]").split(":", 1)[0]
            if not token.startswith(REPO_PATH_PREFIXES):
                continue
            if "<" in token or ">" in token or "{" in token or "}" in token:
                continue
            if "*" in token:
                # Verify parent directory before glob wildcard exists
                prefix_dir = token.split("*", 1)[0].rstrip("/")
                if prefix_dir and not (root / prefix_dir).exists():
                    broken_links.append(token)
                continue
            if not (root / token).exists():
                broken_links.append(token)

    s_curr = 15 if not broken_links else max(0, 15 - 5 * len(broken_links))
    for bl in broken_links:
        issues.append(f"Broken relative link: {bl}")

    # 6. Actionability — concrete commands + real paths (15 pts)
    has_stale_pwsh = "pwsh " in txt
    s_act = 15 if (cmd_hits >= 2 and not has_stale_pwsh) else 8
    if has_stale_pwsh:
        issues.append("Contains `pwsh` on Windows PowerShell 5.1 machine; use `powershell`")

    total = s_cmd + s_arch + s_gotcha + s_concise + s_curr + s_act
    return {
        "file": rel,
        "lines": nlines,
        "maxLines": max_lines,
        "score": total,
        "issues": issues,
    }


def _audit_hooks_json_file(hooks_file: Path, label: str, errors: list[str]) -> None:
    try:
        data = json.loads(hooks_file.read_text(encoding="utf-8"))
        for hook_name, spec in data.items():
            for event_key in ("SessionStart", "PreInvocation", "PostInvocation", "Stop"):
                for h in spec.get(event_key, []):
                    _verify_hook_command_script(hooks_file.parent, hook_name, h.get("command", ""), errors)
            for event_key in ("PreToolUse", "PostToolUse"):
                for group in spec.get(event_key, []):
                    for h in group.get("hooks", []):
                        _verify_hook_command_script(hooks_file.parent, hook_name, h.get("command", ""), errors)
    except Exception as e:
        errors.append(f"Invalid `{label}`: {e}")


def audit_hooks_and_plugins(root: Path = ROOT, global_plugins: Path = GLOBAL_PLUGINS_DIR) -> list[str]:
    errors: list[str] = []

    # 1. Workspace `.agents/hooks.json`
    ws_hooks = root / ".agents" / "hooks.json"
    if not ws_hooks.is_file():
        errors.append("Missing workspace `.agents/hooks.json`")
    else:
        _audit_hooks_json_file(ws_hooks, ".agents/hooks.json", errors)

    # 2. Global `dev-harness` plugin wiring & no duplicate active `engineering-guardrails`
    dh = global_plugins / "dev-harness"
    if dh.is_dir():
        agent_rels = (
            "agents/repo-explorer.md",
            "agents/architect-planner.md",
            "agents/isolated-builder.md",
            "agents/ruthless-reviewer.md",
            "agents/live-evaluator.md",
        )
        for req in (
            "plugin.json",
            "rules/AGENTS.md",
            "hooks.json",
            "hooks/global_pre_tool_guard.py",
            "skills/exec-plan/SKILL.md",
            "skills/exhaustive-sweep/SKILL.md",
            "skills/bug-to-guardrail/SKILL.md",
            "skills/rules-audit/SKILL.md",
            *agent_rels,
        ):
            if not (dh / req).is_file():
                errors.append(f"dev-harness plugin missing `{req}`")
        if (dh / "hooks.json").is_file():
            _audit_hooks_json_file(dh / "hooks.json", "dev-harness/hooks.json", errors)
        for arel in agent_rels:
            ap = dh / arel
            if ap.is_file():
                atxt = ap.read_text(encoding="utf-8")
                if not atxt.startswith("---") or "\nsubagent: true" not in atxt.split("---", 2)[1]:
                    errors.append(f"dev-harness agent `{arel}` missing `subagent: true` YAML frontmatter")
        # Check old engineering-guardrails is disabled to avoid duplicate global rules
        eg_manifest = global_plugins / "engineering-guardrails" / "plugin.json"
        if eg_manifest.is_file():
            try:
                eg_data = json.loads(eg_manifest.read_text(encoding="utf-8"))
                if not eg_data.get("disabled", False):
                    errors.append("Legacy `engineering-guardrails` plugin is still enabled alongside `dev-harness` (duplicate rules budget)")
            except Exception as e:
                errors.append(f"Invalid engineering-guardrails/plugin.json: {e}")
    else:
        errors.append(f"Global `dev-harness` plugin directory not found at {dh}")

    return errors


def _verify_hook_command_script(base_dir: Path, hook_name: str, cmd: str, errors: list[str]) -> None:
    parts = cmd.strip().split()
    if len(parts) >= 2 and parts[0].lower().startswith("python"):
        script_rel = parts[1].strip('"').strip("'")
        script_path = (base_dir / script_rel).resolve()
        if not script_path.is_file():
            errors.append(f"Hook `{hook_name}` references missing script: `{script_rel}`")


def run_gardener(root: Path = ROOT, global_plugins: Path = GLOBAL_PLUGINS_DIR) -> tuple[list[dict], list[str]]:
    scores = [audit_agents_file(root, rel, cap) for rel, cap in AGENTS_FILES]
    errors = audit_hooks_and_plugins(root, global_plugins)
    for sc in scores:
        if sc["score"] < 85:
            errors.append(f"AGENTS quality below 85/100: `{sc['file']}` scored {sc['score']}/100 ({'; '.join(sc['issues'])})")
        elif sc["issues"]:
            for iss in sc["issues"]:
                if iss.startswith("Broken relative link:"):
                    errors.append(f"`{sc['file']}` {iss}")
    return scores, errors


def main() -> int:
    parser = argparse.ArgumentParser(description="Mio Doc-Gardener & Harness Health Auditor.")
    parser.add_argument("--json", action="store_true", help="Emit JSON output")
    args = parser.parse_args()

    scores, errors = run_gardener(ROOT, GLOBAL_PLUGINS_DIR)
    if args.json:
        print(json.dumps({"ok": not errors, "scores": scores, "errors": errors}, ensure_ascii=False, indent=2))
    else:
        avg = sum(s["score"] for s in scores) / max(1, len(scores))
        summary = ", ".join(f"{s['file']}={s['score']}" for s in scores)
        if errors:
            print(f"docGardener ✗ 发现 {len(errors)} 项文档/Harness 漂移（均分 {avg:.1f}/100：{summary}）：", file=sys.stderr)
            for e in errors:
                print(f"  - {e}", file=sys.stderr)
            return 1
        print(f"docGardener ✓ 6 份 AGENTS.md 体检均分 {avg:.1f}/100（{summary}）· Hooks 与全局插件接线完整")
    return 0 if not errors else 1


if __name__ == "__main__":
    raise SystemExit(main())
