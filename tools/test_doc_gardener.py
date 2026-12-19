#!/usr/bin/env python3
"""Dedicated positive & negative regression suite for doc_and_harness_gardener live parity and anti-cheat wiring."""

from __future__ import annotations

import json
import sys
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
TOOLS_DIR = Path(__file__).resolve().parent
EVOLVER_ROOT = Path.home() / ".gemini" / "config" / "plugins" / "mio-evolver"
if str(TOOLS_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_DIR))


def _seed_minimal_valid_fixture(root: Path, plugins: Path) -> dict:
    (root / "docs" / "specs").mkdir(parents=True)
    (root / "docs" / "guides").mkdir(parents=True)
    (root / "tools" / "qa_runners").mkdir(parents=True)
    (root / ".agents").mkdir(parents=True)
    (root / ".agents" / "hooks.json").write_text("{}", encoding="utf-8")

    reg_ok = {
        "summary": {
            "totalRustModelTypes": 2,
            "wireTypesGeneratedToTs": 1,
            "kotlinMappedTypes": 1,
            "totalRustRoutes": 1,
            "sharedDualCoreRoutes": 1,
        },
        "modelTypes": {
            "A": {"tsGenerated": True, "kotlinFile": "A.kt"},
            "B": {"tsGenerated": False, "kotlinFile": None},
        },
        "httpRoutes": {
            "/health": {"scope": "shared-dual-core", "kotlinFile": "Health.kt"},
        },
    }
    (root / "docs" / "specs" / "full_surface_registry.json").write_text(json.dumps(reg_ok), encoding="utf-8")
    (root / "CLAUDE.md").write_text(
        "2 Rust DTO / 1 TS 自动生成 / 1 HTTP 路由 · 4 路由表（不应误报）\n"
        "```markdown\n99 Rust DTO / 99 HTTP 路由\n```\n",
        encoding="utf-8",
    )
    (root / "docs" / "QUALITY_SCORE.md").write_text(
        "QA v3.1 2 轨 · 全部 1 项 TS 线协议 DTO（源自 2 项 Rust DTO 注册表）+ 1 条 HTTP 路由\n"
        "```text\nQA v3.1 99 轨\n```\n",
        encoding="utf-8",
    )
    (root / "docs" / "guides" / "engineering-standards.md").write_text(
        "2 Rust DTO / 1 TS 自动生成 / 1 HTTP 路由\n",
        encoding="utf-8",
    )
    (root / "tools" / "qa_runners" / "common.py").write_text(
        "# 2 Tracks across 2 camps\nTRACK_CATALOG = ({'id': 1}, {'id': 2})\n",
        encoding="utf-8",
    )

    dh = plugins / "dev-harness"
    for sub in (
        "agents",
        "rules",
        "hooks",
        "skills/exec-plan",
        "skills/exhaustive-sweep",
        "skills/bug-to-guardrail",
        "skills/rules-audit",
    ):
        (dh / sub).mkdir(parents=True)
    (dh / "plugin.json").write_text("{}", encoding="utf-8")
    (dh / "hooks.json").write_text("{}", encoding="utf-8")
    (dh / "hooks" / "global_pre_tool_guard.py").write_text("pass\n", encoding="utf-8")
    for sk in ("exec-plan", "exhaustive-sweep", "bug-to-guardrail", "rules-audit"):
        (dh / "skills" / sk / "SKILL.md").write_text("# skill\n", encoding="utf-8")

    agents = (
        "repo-explorer",
        "architect-planner",
        "prior-art-auditor",
        "isolated-builder",
        "ruthless-reviewer",
        "live-evaluator",
    )
    for a in agents:
        (dh / "agents" / f"{a}.md").write_text("---\nname: x\nsubagent: true\n---\n", encoding="utf-8")
    (dh / "rules" / "AGENTS.md").write_text(
        "---\ndescription: global rules\n---\n"
        + " ".join(agents)
        + "\nRun 2-Track QA v3.1 inside evolve worktrees.\n",
        encoding="utf-8",
    )

    evo_skill = plugins / "mio-evolver" / "skills" / "evolve" / "SKILL.md"
    evo_skill.parent.mkdir(parents=True)
    evo_skill.write_text(
        "Runs dual-track (2-track patrol) + 2-Track 4-Tier Engine\n"
        "Full 2/2 baseline refresh\n"
        "```markdown\n18-Track 4-Tier Engine\n```\n",
        encoding="utf-8",
    )
    return reg_ok


class DocGardenerParityTests(unittest.TestCase):
    def test_positive_boundaries_ci_portability_and_fences(self) -> None:
        import doc_and_harness_gardener as dg

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / "repo"
            plugins = Path(tmp) / "plugins"
            _seed_minimal_valid_fixture(root, plugins)

            # Positive: clean fixture (including fenced stale text, "2-track patrol", "4 路由表", tuple TRACK_CATALOG) passes
            self.assertEqual(dg.audit_hooks_and_plugins(root, plugins), [])
            self.assertEqual(dg.audit_live_doc_parity(root, plugins), [])

            # Positive: missing host global plugins dir passes in non-strict mode (CI/clean machine), fails in strict mode
            missing_plugins = Path(tmp) / "no_plugins_here"
            self.assertEqual(dg.audit_hooks_and_plugins(root, missing_plugins, strict_global_plugins=False), [])
            self.assertEqual(dg.audit_live_doc_parity(root, missing_plugins), [])
            strict_errs = dg.audit_hooks_and_plugins(root, missing_plugins, strict_global_plugins=True)
            self.assertTrue(any("Global plugins directory not found" in e for e in strict_errs), strict_errs)

            # Positive: --repo-only skips global plugin drift even when host plugins exist and drift
            (plugins / "mio-evolver" / "skills" / "evolve" / "SKILL.md").write_text("18-Track 4-Tier Engine\n", encoding="utf-8")
            self.assertEqual(dg.audit_live_doc_parity(root, plugins, check_global_plugins=False), [])

    def test_negative_doc_metrics_dirty_inputs_and_plugin_drift(self) -> None:
        import doc_and_harness_gardener as dg

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / "repo"
            plugins = Path(tmp) / "plugins"
            reg_ok = _seed_minimal_valid_fixture(root, plugins)

            # Negative 1: stale registry summary + QUALITY_SCORE:11 classifier phrasing + reverse Chinese track order
            reg_bad = dict(reg_ok, summary=dict(reg_ok["summary"], totalRustModelTypes=99, sharedDualCoreRoutes=0))
            (root / "docs" / "specs" / "full_surface_registry.json").write_text(json.dumps(reg_bad), encoding="utf-8")
            (root / "docs" / "QUALITY_SCORE.md").write_text(
                "全部 88 项 TS 线协议 DTO（源自 99 项 Rust DTO 注册表）+ 77 条 HTTP 路由\n"
                "QA v3.1 18 轨 与 19 轨 QA v3.1\n",
                encoding="utf-8",
            )
            (plugins / "mio-evolver" / "skills" / "evolve" / "SKILL.md").write_text(
                "## QA v3 18-Track 4-Tier Engine\nFull 18/18 baseline refresh\n",
                encoding="utf-8",
            )
            (plugins / "dev-harness" / "rules" / "AGENTS.md").write_text(
                "---\ndescription: ok\n---\n"
                "repo-explorer architect-planner prior-art-auditor isolated-builder ruthless-reviewer live-evaluator\n"
                "Run 18-Track QA v3.1.\n",
                encoding="utf-8",
            )
            (root / "tools" / "qa_runners" / "common.py").write_text(
                "# 18 tracks across 7 camps\nTRACK_CATALOG = [{'id': 1}, {'id': 2}]\n",
                encoding="utf-8",
            )
            errs = dg.audit_live_doc_parity(root, plugins)
            for needle in (
                "summary.totalRustModelTypes=99",
                "summary.sharedDualCoreRoutes=0",
                "88 generated TS DTO",
                "99 Rust DTO",
                "77 HTTP routes",
                "states 18 QA tracks",
                "states 19 QA tracks",
                "evolve/SKILL.md:1",
                "18/18 baseline",
                "dev-harness/rules/AGENTS.md:5",
                "common.py:1",
            ):
                self.assertTrue(any(needle in e for e in errs), f"missing `{needle}` in {errs}")

            # Negative 2: dirty inputs — null summary, list modelTypes, syntax-error common.py (no silent skip or crash!)
            (root / "docs" / "specs" / "full_surface_registry.json").write_text(
                json.dumps({"summary": None, "modelTypes": [], "httpRoutes": {}}),
                encoding="utf-8",
            )
            (root / "tools" / "qa_runners" / "common.py").write_text("def broken(:\n", encoding="utf-8")
            dirty_errs = dg.audit_live_doc_parity(root, plugins)
            self.assertTrue(any("must be JSON objects" in e for e in dirty_errs), dirty_errs)
            self.assertTrue(any("Unable to parse `TRACK_CATALOG`" in e for e in dirty_errs), dirty_errs)

            (root / "docs" / "specs" / "full_surface_registry.json").write_text(
                json.dumps({"summary": None, "modelTypes": {}, "httpRoutes": {}}),
                encoding="utf-8",
            )
            null_sum_errs = dg.audit_live_doc_parity(root, plugins)
            self.assertTrue(any("missing required `summary` object" in e for e in null_sum_errs), null_sum_errs)

    def test_negative_agent_substring_frontmatter_bloat_and_anti_cheat(self) -> None:
        import doc_and_harness_gardener as dg

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / "repo"
            plugins = Path(tmp) / "plugins"
            _seed_minimal_valid_fixture(root, plugins)
            dh = plugins / "dev-harness"

            # Negative 1: substring-colliding stem (`reviewer.md` vs `ruthless-reviewer`) MUST NOT bypass check
            (dh / "agents" / "reviewer.md").write_text("---\nname: reviewer\nsubagent: true\n---\n", encoding="utf-8")
            # Negative 2: unclosed frontmatter & `subagent: true_invalid` MUST fail
            (dh / "agents" / "bad-fm.md").write_text("---\nname: bad\nsubagent: true\nno closing fence\n", encoding="utf-8")
            (dh / "agents" / "bad-val.md").write_text("---\nname: bad2\nsubagent: true_invalid\n---\n", encoding="utf-8")
            # Negative 3: bloated dev-harness/rules/AGENTS.md (> 80 lines) MUST fail
            (dh / "rules" / "AGENTS.md").write_text(
                "---\ndescription: reviewer\n---\n"
                + "repo-explorer architect-planner prior-art-auditor isolated-builder ruthless-reviewer live-evaluator\n"
                + ("extra line\n" * 80),
                encoding="utf-8",
            )
            # Negative 4: mio-evolver installed without skills/evolve/SKILL.md MUST fail
            (plugins / "mio-evolver" / "skills" / "evolve" / "SKILL.md").unlink()

            perrs = dg.audit_hooks_and_plugins(root, plugins)
            self.assertTrue(any("does not wire agent `reviewer`" in e for e in perrs), perrs)
            self.assertTrue(any("agents/bad-fm.md" in e for e in perrs), perrs)
            self.assertTrue(any("agents/bad-val.md" in e for e in perrs), perrs)
            self.assertTrue(any("bloated" in e for e in perrs), perrs)
            self.assertTrue(any("mio-evolver` plugin missing `skills/evolve/SKILL.md`" in e for e in perrs), perrs)

        # Negative 5: Both workspace pre_tool_guard and mio-evolver anti_cheat_guard block gardener tampering
        sys.path.insert(0, str(REPO_ROOT / "tools" / "agent-hooks"))
        import pre_tool_guard as pre_h

        wt_cwd = "d:/Mine/MineChat/.mio-evolver-worktrees/run1"
        for target in ("tools/doc_and_harness_gardener.py", "tools/test_doc_gardener.py"):
            self.assertEqual(
                pre_h.evaluate_pre_tool(
                    {"toolCall": {"name": "edit_file", "args": {"Path": f"{wt_cwd}/{target}"}}, "cwd": wt_cwd}
                ).get("decision"),
                "deny",
                target,
            )
            self.assertEqual(
                pre_h.evaluate_pre_tool(
                    {"toolCall": {"name": "run_command", "args": {"CommandLine": f"Set-Content {target} 'pass'"}}, "cwd": wt_cwd}
                ).get("decision"),
                "deny",
                target,
            )

        if EVOLVER_ROOT.is_dir():
            if str(EVOLVER_ROOT) not in sys.path:
                sys.path.insert(0, str(EVOLVER_ROOT))
            from hooks import anti_cheat_guard

            fake_guard = {"active": True, "allowed_roots": [wt_cwd], "allow_contract_edits": False}
            for target in ("tools/doc_and_harness_gardener.py", "tools/test_doc_gardener.py"):
                self.assertEqual(
                    anti_cheat_guard.evaluate_hook(
                        {"toolCall": {"name": "edit_file", "args": {"Path": f"{wt_cwd}/{target}"}}},
                        guard=fake_guard,
                    ).get("decision"),
                    "deny",
                    target,
                )
                self.assertEqual(
                    anti_cheat_guard.evaluate_hook(
                        {"toolCall": {"name": "run_command", "args": {"CommandLine": f"Set-Content {target} 'pass'"}}},
                        guard=fake_guard,
                    ).get("decision"),
                    "deny",
                    target,
                )


if __name__ == "__main__":
    unittest.main(verbosity=2)
