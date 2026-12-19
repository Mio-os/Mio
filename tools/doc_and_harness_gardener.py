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
import ast
import json
import os
import re
import sys
from pathlib import Path
from typing import Iterator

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
    return "\n".join(line for _, line in _iter_non_fenced_lines(txt))


def _iter_non_fenced_lines(txt: str) -> Iterator[tuple[int, str]]:
    in_fence = False
    for lineno, line in enumerate(txt.splitlines(), 1):
        if line.lstrip().startswith("```"):
            in_fence = not in_fence
            continue
        if not in_fence:
            yield lineno, line


FRONTMATTER_RE = re.compile(r"\A---\r?\n(.*?)\r?\n---(?:\r?\n|\Z)", re.S)
SUBAGENT_TRUE_RE = re.compile(r"^subagent:\s*true\s*(?:#.*)?$", re.M)


def _strip_yaml_frontmatter(txt: str) -> str:
    m = FRONTMATTER_RE.match(txt)
    return txt[m.end() :] if m else txt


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


def audit_hooks_and_plugins(
    root: Path = ROOT,
    global_plugins: Path = GLOBAL_PLUGINS_DIR,
    *,
    check_global_plugins: bool = True,
    strict_global_plugins: bool = False,
) -> list[str]:
    errors: list[str] = []

    # 1. Workspace `.agents/hooks.json`
    ws_hooks = root / ".agents" / "hooks.json"
    if not ws_hooks.is_file():
        errors.append("Missing workspace `.agents/hooks.json`")
    else:
        _audit_hooks_json_file(ws_hooks, ".agents/hooks.json", errors)

    if not check_global_plugins:
        return errors

    if not global_plugins.is_dir():
        if strict_global_plugins:
            errors.append(f"Global plugins directory not found at {global_plugins}")
        return errors

    # 2. Global `dev-harness` plugin wiring & no duplicate active `engineering-guardrails`
    dh = global_plugins / "dev-harness"
    if dh.is_dir():
        required_agents = {
            "repo-explorer",
            "architect-planner",
            "prior-art-auditor",
            "isolated-builder",
            "ruthless-reviewer",
            "live-evaluator",
        }
        discovered_agent_files = sorted((dh / "agents").glob("*.md")) if (dh / "agents").is_dir() else []
        discovered_stems = {p.stem for p in discovered_agent_files}
        for missing_agent in sorted(required_agents - discovered_stems):
            errors.append(f"dev-harness plugin missing `agents/{missing_agent}.md`")
        for req in (
            "plugin.json",
            "rules/AGENTS.md",
            "hooks.json",
            "hooks/global_pre_tool_guard.py",
            "skills/exec-plan/SKILL.md",
            "skills/exhaustive-sweep/SKILL.md",
            "skills/bug-to-guardrail/SKILL.md",
            "skills/rules-audit/SKILL.md",
        ):
            if not (dh / req).is_file():
                errors.append(f"dev-harness plugin missing `{req}`")
        if (dh / "hooks.json").is_file():
            _audit_hooks_json_file(dh / "hooks.json", "dev-harness/hooks.json", errors)
        for ap in discovered_agent_files:
            atxt = ap.read_text(encoding="utf-8")
            fm = FRONTMATTER_RE.match(atxt)
            if not fm or not SUBAGENT_TRUE_RE.search(fm.group(1)):
                errors.append(f"dev-harness agent `agents/{ap.name}` missing valid `subagent: true` YAML frontmatter")
        rules_md = dh / "rules" / "AGENTS.md"
        if rules_md.is_file():
            rtxt = rules_md.read_text(encoding="utf-8")
            r_lines = len(rtxt.splitlines())
            if r_lines > 80:
                errors.append(f"dev-harness `rules/AGENTS.md` bloated ({r_lines} lines > 80 budget)")
            rbody = _strip_yaml_frontmatter(rtxt)
            for stem in sorted(discovered_stems):
                if not re.search(rf"(?<![A-Za-z0-9_-]){re.escape(stem)}(?![A-Za-z0-9_-])", rbody):
                    errors.append(
                        f"dev-harness `rules/AGENTS.md` does not wire agent `{stem}` into the orchestration workflow"
                    )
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

    # 3. If `mio-evolver` is installed, ensure `skills/evolve/SKILL.md` is present
    me = global_plugins / "mio-evolver"
    if me.is_dir() and not (me / "skills" / "evolve" / "SKILL.md").is_file():
        errors.append("Global `mio-evolver` plugin missing `skills/evolve/SKILL.md`")

    return errors


def _count_live_qa_tracks(common_py: Path) -> int | None:
    if not common_py.is_file():
        return None
    try:
        tree = ast.parse(common_py.read_text(encoding="utf-8"))
    except SyntaxError:
        return None
    for node in tree.body:
        value = None
        if isinstance(node, ast.AnnAssign) and isinstance(node.target, ast.Name) and node.target.id == "TRACK_CATALOG":
            value = node.value
        elif isinstance(node, ast.Assign):
            for tgt in node.targets:
                if isinstance(tgt, ast.Name) and tgt.id == "TRACK_CATALOG":
                    value = node.value
                    break
        if isinstance(value, (ast.List, ast.Tuple)):
            return len(value.elts)
    return None


RUST_DTO_COUNT_RE = re.compile(r"(?<![\d.])(\d+)\s*(?:[项个条]\s*)?Rust\s*DTO")
TS_DTO_COUNT_RE = re.compile(r"(?<![\d.])(\d+)\s*(?:[项个]\s*)?(?:TS\s*(?:(?:单源|自动)生成|线协议\s*DTO)|(?:单源|自动)生成\s*TS)")
ROUTE_COUNT_RE = re.compile(r"(?<![\d.])(\d+)\s*(?:[条个项]\s*)?HTTP\s*路由")
QA_ZH_TRACK_RE = re.compile(r"(?:QA\s+v3(?:\.\d+)?\s*(\d+)\s*轨|(?<![\d.])(\d+)\s*轨\s*QA\s+v3(?:\.\d+)?)")
QA_EN_TRACK_RE = re.compile(r"(?<![\d.])(\d+)[- ]Track(?=\s+(?:4-Tier|Engine|macro|QA|harness))", re.I)
QA_RATIO_TRACK_RE = re.compile(r"Full\s+(\d+)/(\d+)\s+baseline", re.I)
COMMON_TRACK_COMMENT_RE = re.compile(r"#\s*(\d+)\s+Tracks\s+across", re.I)


def audit_live_doc_parity(
    root: Path = ROOT,
    global_plugins: Path = GLOBAL_PLUGINS_DIR,
    *,
    check_global_plugins: bool = True,
) -> list[str]:
    """Mechanically lock numeric truth parity across full_surface_registry.json, canonical docs, common.py, and global plugin skills."""
    errors: list[str] = []

    # 1. Surface counts parity against docs/specs/full_surface_registry.json
    reg_path = root / "docs" / "specs" / "full_surface_registry.json"
    if reg_path.is_file():
        try:
            reg = json.loads(reg_path.read_text(encoding="utf-8"))
        except Exception as e:
            errors.append(f"Invalid `docs/specs/full_surface_registry.json`: {e}")
            reg = None
        if reg is not None and not isinstance(reg, dict):
            errors.append("Invalid `docs/specs/full_surface_registry.json`: root must be a JSON object")
            reg = None
        if isinstance(reg, dict):
            model_types = reg.get("modelTypes")
            http_routes = reg.get("httpRoutes")
            summary = reg.get("summary")
            if not isinstance(model_types, dict) or not isinstance(http_routes, dict):
                errors.append("Invalid `docs/specs/full_surface_registry.json`: `modelTypes` and `httpRoutes` must be JSON objects")
            else:
                live_summary = {
                    "totalRustModelTypes": len(model_types),
                    "wireTypesGeneratedToTs": sum(1 for v in model_types.values() if isinstance(v, dict) and v.get("tsGenerated")),
                    "kotlinMappedTypes": sum(1 for v in model_types.values() if isinstance(v, dict) and v.get("kotlinFile")),
                    "totalRustRoutes": len(http_routes),
                    "sharedDualCoreRoutes": sum(
                        1 for v in http_routes.values() if isinstance(v, dict) and v.get("scope") == "shared-dual-core"
                    ),
                }
                if not isinstance(summary, dict):
                    errors.append("`docs/specs/full_surface_registry.json` missing required `summary` object")
                else:
                    for key, expected_val in live_summary.items():
                        if summary.get(key) != expected_val:
                            errors.append(
                                f"`docs/specs/full_surface_registry.json` summary.{key}={summary.get(key)} drifted from live count {expected_val}"
                            )
                for rel_doc in ("CLAUDE.md", "docs/QUALITY_SCORE.md", "docs/guides/engineering-standards.md"):
                    dp = root / rel_doc
                    if not dp.is_file():
                        continue
                    for lineno, line in _iter_non_fenced_lines(dp.read_text(encoding="utf-8")):
                        for m in RUST_DTO_COUNT_RE.finditer(line):
                            got = int(m.group(1))
                            if got != live_summary["totalRustModelTypes"]:
                                errors.append(
                                    f"Doc metric drift in `{rel_doc}:{lineno}`: states {got} Rust DTO, live registry has {live_summary['totalRustModelTypes']}"
                                )
                        for m in TS_DTO_COUNT_RE.finditer(line):
                            got = int(m.group(1))
                            if got != live_summary["wireTypesGeneratedToTs"]:
                                errors.append(
                                    f"Doc metric drift in `{rel_doc}:{lineno}`: states {got} generated TS DTO, live registry has {live_summary['wireTypesGeneratedToTs']}"
                                )
                        for m in ROUTE_COUNT_RE.finditer(line):
                            got = int(m.group(1))
                            if got != live_summary["totalRustRoutes"]:
                                errors.append(
                                    f"Doc metric drift in `{rel_doc}:{lineno}`: states {got} HTTP routes, live registry has {live_summary['totalRustRoutes']}"
                                )

    # 2. QA v3.1 live track count parity against tools/qa_runners/common.py::TRACK_CATALOG
    common_py = root / "tools" / "qa_runners" / "common.py"
    if common_py.is_file():
        live_tracks = _count_live_qa_tracks(common_py)
        if live_tracks is None:
            errors.append("Unable to parse `TRACK_CATALOG` list/tuple in `tools/qa_runners/common.py`")
        else:
            for lineno, line in enumerate(common_py.read_text(encoding="utf-8").splitlines(), 1):
                m = COMMON_TRACK_COMMENT_RE.search(line)
                if m and int(m.group(1)) != live_tracks:
                    errors.append(
                        f"Comment drift in `tools/qa_runners/common.py:{lineno}`: states {m.group(1)} Tracks, live TRACK_CATALOG has {live_tracks}"
                    )
            qscore = root / "docs" / "QUALITY_SCORE.md"
            if qscore.is_file():
                for lineno, line in _iter_non_fenced_lines(qscore.read_text(encoding="utf-8")):
                    for m in QA_ZH_TRACK_RE.finditer(line):
                        got = int(m.group(1) or m.group(2))
                        if got != live_tracks:
                            errors.append(
                                f"Doc metric drift in `docs/QUALITY_SCORE.md:{lineno}`: states {got} QA tracks, live TRACK_CATALOG has {live_tracks}"
                            )
            if check_global_plugins and global_plugins.is_dir():
                plugin_docs = (
                    (global_plugins / "mio-evolver" / "skills" / "evolve" / "SKILL.md", "mio-evolver/skills/evolve/SKILL.md"),
                    (global_plugins / "dev-harness" / "rules" / "AGENTS.md", "dev-harness/rules/AGENTS.md"),
                )
                for pdoc, label in plugin_docs:
                    if not pdoc.is_file():
                        continue
                    for lineno, line in _iter_non_fenced_lines(pdoc.read_text(encoding="utf-8")):
                        for m in QA_EN_TRACK_RE.finditer(line):
                            if int(m.group(1)) != live_tracks:
                                errors.append(
                                    f"Plugin skill drift in `{label}:{lineno}`: states {m.group(1)}-Track, live TRACK_CATALOG has {live_tracks}"
                                )
                        for m in QA_ZH_TRACK_RE.finditer(line):
                            got = int(m.group(1) or m.group(2))
                            if got != live_tracks:
                                errors.append(
                                    f"Plugin skill drift in `{label}:{lineno}`: states {got} QA tracks, live TRACK_CATALOG has {live_tracks}"
                                )
                        for m in QA_RATIO_TRACK_RE.finditer(line):
                            if int(m.group(1)) != live_tracks or int(m.group(2)) != live_tracks:
                                errors.append(
                                    f"Plugin skill drift in `{label}:{lineno}`: states {m.group(1)}/{m.group(2)} baseline, live TRACK_CATALOG has {live_tracks}"
                                )

    return errors


def _verify_hook_command_script(base_dir: Path, hook_name: str, cmd: str, errors: list[str]) -> None:
    parts = cmd.strip().split()
    if len(parts) >= 2 and parts[0].lower().startswith("python"):
        script_rel = parts[1].strip('"').strip("'")
        script_path = (base_dir / script_rel).resolve()
        if not script_path.is_file():
            errors.append(f"Hook `{hook_name}` references missing script: `{script_rel}`")


def run_gardener(
    root: Path = ROOT,
    global_plugins: Path = GLOBAL_PLUGINS_DIR,
    *,
    check_global_plugins: bool = True,
    strict_global_plugins: bool = False,
) -> tuple[list[dict], list[str]]:
    scores = [audit_agents_file(root, rel, cap) for rel, cap in AGENTS_FILES]
    errors = audit_hooks_and_plugins(
        root,
        global_plugins,
        check_global_plugins=check_global_plugins,
        strict_global_plugins=strict_global_plugins,
    )
    errors.extend(audit_live_doc_parity(root, global_plugins, check_global_plugins=check_global_plugins))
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
    parser.add_argument("--repo-only", action="store_true", help="Skip host global Antigravity plugin checks (CI / isolated worktrees)")
    parser.add_argument("--strict-global-plugins", action="store_true", help="Fail if ~/.gemini/config/plugins is absent")
    args = parser.parse_args()

    skip_env = os.environ.get("MIO_SKIP_GLOBAL_PLUGINS", "").strip().lower() in {"1", "true", "yes"} or bool(os.environ.get("CI"))
    check_global = not (args.repo_only or skip_env)
    scores, errors = run_gardener(
        ROOT,
        GLOBAL_PLUGINS_DIR,
        check_global_plugins=check_global,
        strict_global_plugins=args.strict_global_plugins,
    )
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
