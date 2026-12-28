#!/usr/bin/env python3
"""Unit tests for docGate (root rules/AGENTS.md, .agents/rules, .agents/skills, sync, dead links, H20)."""

from __future__ import annotations

import os
import shutil
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

TOOLS_DIR = Path(__file__).resolve().parent
REPO_ROOT = TOOLS_DIR.parent
if str(TOOLS_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_DIR))

import check_docs_and_contracts as cdc
import hygiene_gate as hg


class LeanDocGateAndH20Tests(unittest.TestCase):
    def _seed_minimal_repo(self, root: Path) -> None:
        (root / "CLAUDE.md").write_text("# AGENTS\n", encoding="utf-8")
        (root / "AGENTS.md").write_text("CLAUDE.md\n", encoding="utf-8")
        for rel in ("docs/specs", "docs/adr", "docs/guides"):
            (root / rel).mkdir(parents=True, exist_ok=True)
        for name in ("contracts.json", "provider_catalog.json", "sqlite_columns_golden.json"):
            (root / "docs/specs" / name).write_text("{}\n", encoding="utf-8")
        (root / "docs/guides/ops-and-build.md").write_text("# Ops\n", encoding="utf-8")
        (root / "docs/adr/README.md").write_text("# ADR\n", encoding="utf-8")

    def _seed_full_agents_repo(self, root: Path) -> None:
        self._seed_minimal_repo(root)
        (root / "CLAUDE.md").write_text(
            "# AGENTS\n\n"
            "总控遵循 [skill-router](.agents/skills/skill-router/SKILL.md)，涵盖 `plan-*` / `code-*` / `check-*`。\n",
            encoding="utf-8",
        )
        rules_dir = root / ".agents/rules"
        rules_dir.mkdir(parents=True, exist_ok=True)
        (rules_dir / "global-redlines.md").write_text(
            "---\ntrigger: always_on\ndescription: 全局红线。\n---\n\n# 红线\n\n1. 遵守契约。\n",
            encoding="utf-8",
        )
        (rules_dir / "rust-core.md").write_text(
            "---\ntrigger: model_decision\ndescription: Rust 核心红线。\n---\n\n# Rust\n\n- 严禁旁路。\n",
            encoding="utf-8",
        )
        (rules_dir / "android-testing.md").write_text(
            "---\n"
            "trigger: glob\n"
            'globs: "**/android/**/*Test*.kt, *.kt"\n'
            "description: Android 测试红线。\n"
            "---\n\n# Android Testing\n\n- 真入口。\n",
            encoding="utf-8",
        )
        router_dir = root / ".agents/skills/skill-router"
        router_dir.mkdir(parents=True, exist_ok=True)
        (router_dir / "SKILL.md").write_text(
            "---\n"
            "name: skill-router\n"
            "description: 对话开始总路由。\n"
            "---\n\n"
            "# 路由表\n\n"
            "- `skill-router`（总控，覆盖 `plan-*` 占位不误判）\n",
            encoding="utf-8",
        )

    def test_t01_minimal_valid_agents_repo_passes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._seed_full_agents_repo(root)
            self.assertEqual(cdc.run_doc_gate(root), [])

    def test_t02_workspace_rules_adversarial_ten_violations(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._seed_full_agents_repo(root)
            rules_dir = root / ".agents/rules"
            rust_rule = rules_dir / "rust-core.md"
            android_test_rule = rules_dir / "android-testing.md"
            global_rule = rules_dir / "global-redlines.md"
            orig_rust = rust_rule.read_text(encoding="utf-8")
            orig_android_test = android_test_rule.read_text(encoding="utf-8")
            orig_global = global_rule.read_text(encoding="utf-8")

            # (1) Relative globs without **/ prefix -> rejected
            android_test_rule.write_text(
                '---\ntrigger: glob\nglobs: "core/**"\ndescription: bad\n---\n\n# Bad\n',
                encoding="utf-8",
            )
            errs1 = cdc.run_doc_gate(root)
            self.assertTrue(any("android-testing.md" in e and "**/" in e for e in errs1), f"got: {errs1}")

            # (2) 2nd item in comma-separated globs missing **/ -> rejected; backslash also rejected
            android_test_rule.write_text(
                '---\ntrigger: glob\nglobs: "**/a/**, b/**"\ndescription: bad\n---\n\n# Bad\n',
                encoding="utf-8",
            )
            errs2 = cdc.run_doc_gate(root)
            self.assertTrue(any("android-testing.md" in e and "b/**" in e for e in errs2), f"got: {errs2}")

            android_test_rule.write_text(
                '---\ntrigger: glob\nglobs: "**/a\\\\b/**"\ndescription: bad\n---\n\n# Bad\n',
                encoding="utf-8",
            )
            errs2b = cdc.run_doc_gate(root)
            self.assertTrue(
                any("android-testing.md" in e and "反斜杠" in e for e in errs2b),
                f"got: {errs2b}",
            )

            # (3) YAML list / multiline globs -> rejected with exact "YAML 数组" reason
            android_test_rule.write_text(
                '---\ntrigger: glob\nglobs:\n  - "**/core/**"\ndescription: bad\n---\n\n# Bad\n',
                encoding="utf-8",
            )
            errs3a = cdc.run_doc_gate(root)
            self.assertTrue(
                any("android-testing.md" in e and "YAML 数组" in e for e in errs3a),
                f"got: {errs3a}",
            )

            android_test_rule.write_text(
                '---\ntrigger: glob\nglobs: ["**/core/**"]\ndescription: bad\n---\n\n# Bad\n',
                encoding="utf-8",
            )
            errs3b = cdc.run_doc_gate(root)
            self.assertTrue(
                any("android-testing.md" in e and "YAML 数组" in e for e in errs3b),
                f"got: {errs3b}",
            )

            android_test_rule.write_text(
                '---\ntrigger: glob\nglobs: ["*.kt"]\ndescription: bad\n---\n\n# Bad\n',
                encoding="utf-8",
            )
            errs3c = cdc.run_doc_gate(root)
            self.assertTrue(
                any("android-testing.md" in e and "YAML 数组" in e for e in errs3c),
                f"got: {errs3c}",
            )

            android_test_rule.write_text(
                '---\ntrigger: glob\nglobs: "**/a/**"\n  "**/b/**"\ndescription: bad\n---\n\n# Bad\n',
                encoding="utf-8",
            )
            errs3d = cdc.run_doc_gate(root)
            self.assertTrue(
                any("android-testing.md" in e and "YAML 数组" in e for e in errs3d),
                f"got: {errs3d}",
            )

            # (4) Invalid trigger: alwaysOn -> rejected
            android_test_rule.write_text(
                "---\ntrigger: alwaysOn\ndescription: bad\n---\n\n# Bad\n",
                encoding="utf-8",
            )
            errs4 = cdc.run_doc_gate(root)
            self.assertTrue(any("android-testing.md" in e and "alwaysOn" in e for e in errs4), f"got: {errs4}")

            # (5) model_decision missing description -> rejected
            rust_rule.write_text("---\ntrigger: model_decision\n---\n\n# Missing desc\n", encoding="utf-8")
            android_test_rule.write_text(orig_android_test, encoding="utf-8")
            errs5 = cdc.run_doc_gate(root)
            self.assertTrue(any("rust-core.md" in e and "description" in e for e in errs5), f"got: {errs5}")
            rust_rule.write_text(orig_rust, encoding="utf-8")

            # (6) glob trigger missing globs -> rejected
            android_test_rule.write_text(
                "---\ntrigger: glob\ndescription: missing globs\n---\n\n# Missing globs\n",
                encoding="utf-8",
            )
            errs6 = cdc.run_doc_gate(root)
            self.assertTrue(any("android-testing.md" in e and "globs" in e for e in errs6), f"got: {errs6}")
            android_test_rule.write_text(orig_android_test, encoding="utf-8")

            # (7) Nested subdirectory .agents/rules/sub/a.md -> rejected
            nested_dir = rules_dir / "sub"
            nested_dir.mkdir()
            (nested_dir / "a.md").write_text("---\ntrigger: manual\n---\n\n# Nested\n", encoding="utf-8")
            errs7 = cdc.run_doc_gate(root)
            self.assertTrue(any("sub" in e for e in errs7), f"got: {errs7}")
            (nested_dir / "a.md").unlink()
            nested_dir.rmdir()

            # (8) Broken relative link inside rule file -> rejected
            rust_rule.write_text(orig_rust + "\n见 [断链](../../docs/not-here.md)\n", encoding="utf-8")
            errs8 = cdc.run_doc_gate(root)
            self.assertTrue(any("rust-core.md" in e and "not-here.md" in e for e in errs8), f"got: {errs8}")
            rust_rule.write_text(orig_rust, encoding="utf-8")

            # (9) global-redlines.md 31 lines & L2 rule 61 lines -> rejected
            global_rule.write_text(
                "---\ntrigger: always_on\ndescription: x\n---\n" + ("line\n" * 27),
                encoding="utf-8",
            )
            errs9a = cdc.run_doc_gate(root)
            self.assertTrue(any("global-redlines.md" in e and "30" in e for e in errs9a), f"got: {errs9a}")
            global_rule.write_text(orig_global, encoding="utf-8")

            rust_rule.write_text(
                "---\ntrigger: model_decision\ndescription: x\n---\n" + ("line\n" * 57),
                encoding="utf-8",
            )
            errs9b = cdc.run_doc_gate(root)
            self.assertTrue(any("rust-core.md" in e and "60" in e for e in errs9b), f"got: {errs9b}")
            rust_rule.write_text(orig_rust, encoding="utf-8")

            # (10) Rule exceeding 24,000 UTF-8 bytes -> rejected
            rust_rule.write_text(
                "---\ntrigger: model_decision\ndescription: x\n---\n" + ("中" * 8100) + "\n",
                encoding="utf-8",
            )
            errs10 = cdc.run_doc_gate(root)
            self.assertTrue(any("rust-core.md" in e and "24,000" in e for e in errs10), f"got: {errs10}")
            rust_rule.write_text(orig_rust, encoding="utf-8")

            # (11) YAML inline comment / null / block indicator / trailing comma boundaries (I-1)
            rust_rule.write_text(
                "---\ntrigger: model_decision # comment\ndescription: C# 风格红线 # inline comment\n---\n\n# OK\n",
                encoding="utf-8",
            )
            android_test_rule.write_text(
                '---\ntrigger: glob # comment\nglobs: "**/core/**, *.kt" # Rust & Kotlin\ndescription: ok\n---\n\n# OK\n',
                encoding="utf-8",
            )
            self.assertEqual(cdc.run_doc_gate(root), [])

            for bad_globs, expected_substr in (
                ('"" # todo', "不能为空"),
                ("# todo", "非空单行标量"),
                ("null", "非空单行标量"),
                ("~", "非空单行标量"),
                ("|+", "非空单行标量"),
                ('"**/a/**, "', "空路径段"),
            ):
                android_test_rule.write_text(
                    f"---\ntrigger: glob\nglobs: {bad_globs}\ndescription: bad\n---\n\n# Bad\n",
                    encoding="utf-8",
                )
                errs_g = cdc.run_doc_gate(root)
                self.assertTrue(
                    any("android-testing.md" in e and expected_substr in e for e in errs_g),
                    f"globs={bad_globs!r} got: {errs_g}",
                )
            android_test_rule.write_text(orig_android_test, encoding="utf-8")

            for bad_desc in ("# todo", "null", "~", "|+"):
                rust_rule.write_text(
                    f"---\ntrigger: model_decision\ndescription: {bad_desc}\n---\n\n# Bad\n",
                    encoding="utf-8",
                )
                errs_d = cdc.run_doc_gate(root)
                self.assertTrue(
                    any("rust-core.md" in e and "description" in e for e in errs_d),
                    f"description={bad_desc!r} got: {errs_d}",
                )
            rust_rule.write_text(orig_rust, encoding="utf-8")

            # (12) Non-.md file, empty .agents/rules/, and missing .agents/rules/ when .agents/ exists
            extra_txt = rules_dir / "notes.txt"
            extra_txt.write_text("oops\n", encoding="utf-8")
            errs_txt = cdc.run_doc_gate(root)
            self.assertTrue(any("notes.txt" in e for e in errs_txt), f"got: {errs_txt}")
            extra_txt.unlink()
            self.assertEqual(cdc.run_doc_gate(root), [])

            for md in list(rules_dir.glob("*.md")):
                md.unlink()
            errs_empty_rules = cdc.run_doc_gate(root)
            self.assertTrue(
                any(".agents/rules/" in e and "不能为空" in e for e in errs_empty_rules),
                f"got: {errs_empty_rules}",
            )
            rules_dir.rmdir()
            errs_no_rules = cdc.run_doc_gate(root)
            self.assertTrue(
                any(".agents/rules/" in e and "缺少" in e for e in errs_no_rules),
                f"got: {errs_no_rules}",
            )

    def test_t03_root_agents_md_three_states_drift_and_claude_byte_cap(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._seed_minimal_repo(root)
            agents_md = root / "AGENTS.md"
            claude_md = root / "CLAUDE.md"

            # (1) Missing AGENTS.md -> rejected
            agents_md.unlink()
            errs_missing = cdc.run_doc_gate(root)
            self.assertTrue(any("AGENTS.md" in e for e in errs_missing), f"got: {errs_missing}")

            # (2) Regular file drifting from CLAUDE.md -> rejected
            agents_md.write_text("# DIFFERENT CONTENT\n", encoding="utf-8")
            errs_drift = cdc.run_doc_gate(root)
            self.assertTrue(any("AGENTS.md" in e for e in errs_drift), f"got: {errs_drift}")

            # (3) Single-line "CLAUDE.md" text pointer -> accepted
            agents_md.write_text("CLAUDE.md\n", encoding="utf-8")
            self.assertEqual(cdc.run_doc_gate(root), [])

            # (4) Byte-identical regular copy of CLAUDE.md -> accepted
            agents_md.write_bytes(claude_md.read_bytes())
            self.assertEqual(cdc.run_doc_gate(root), [])

            # (5) Real symlink (if OS permits creating symlinks)
            agents_md.unlink()
            try:
                os.symlink("CLAUDE.md", agents_md)
            except OSError:
                agents_md.write_text("CLAUDE.md\n", encoding="utf-8")
            else:
                self.assertEqual(cdc.run_doc_gate(root), [])
                # Wrong-target existing symlink -> rejected
                (root / "OTHER.md").write_text("# OTHER\n", encoding="utf-8")
                agents_md.unlink()
                os.symlink("OTHER.md", agents_md)
                errs_wrong_link = cdc.run_doc_gate(root)
                self.assertTrue(any("AGENTS.md" in e for e in errs_wrong_link), f"got: {errs_wrong_link}")
                (root / "OTHER.md").unlink()
                # Dangling symlink -> rejected
                agents_md.unlink()
                os.symlink("MISSING.md", agents_md)
                errs_dangling = cdc.run_doc_gate(root)
                self.assertTrue(any("AGENTS.md" in e for e in errs_dangling), f"got: {errs_dangling}")
                agents_md.unlink()
                agents_md.write_text("CLAUDE.md\n", encoding="utf-8")

            # (6) CLAUDE.md > 24,000 UTF-8 bytes (even under 100 lines) -> rejected
            claude_md.write_text("# CLAUDE\n" + ("中" * 8100) + "\n", encoding="utf-8")
            errs_bytes = cdc.run_doc_gate(root)
            self.assertTrue(any("CLAUDE.md" in e and "24,000" in e for e in errs_bytes), f"got: {errs_bytes}")

    def test_t03_symlink_branches_deterministic_without_elevation(self) -> None:
        """OS 符号链接特权边界隔离单测：在非提权 Windows 下同样确定性覆盖 4 条软链路径。"""
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._seed_minimal_repo(root)
            agents_md = root / "AGENTS.md"
            (root / "OTHER.md").write_text("# OTHER\n", encoding="utf-8")
            current_target = ["CLAUDE.md"]

            real_is_symlink = Path.is_symlink
            real_resolve = Path.resolve
            real_readlink = os.readlink

            def fake_is_symlink(self_path: Path) -> bool:
                if self_path == agents_md:
                    return True
                return real_is_symlink(self_path)

            def fake_readlink(path: object, *args: object, **kwargs: object) -> str:
                if Path(os.fspath(path)) == agents_md:  # type: ignore[arg-type]
                    return current_target[0]
                return real_readlink(path, *args, **kwargs)  # type: ignore[arg-type]

            def fake_resolve(self_path: Path, strict: bool = False) -> Path:
                if self_path == agents_md:
                    target_path = root / current_target[0]
                    if strict and not target_path.exists():
                        raise FileNotFoundError(current_target[0])
                    return real_resolve(target_path, strict=strict)
                return real_resolve(self_path, strict=strict)

            with (
                mock.patch.object(Path, "is_symlink", fake_is_symlink),
                mock.patch.object(os, "readlink", fake_readlink),
                mock.patch.object(Path, "resolve", fake_resolve),
            ):
                # (1) Valid symlink -> "CLAUDE.md" passes
                current_target[0] = "CLAUDE.md"
                self.assertEqual(cdc.run_doc_gate(root), [])

                # (2) Wrong target -> "OTHER.md" rejected
                current_target[0] = "OTHER.md"
                errs_other = cdc.run_doc_gate(root)
                self.assertTrue(
                    any("AGENTS.md" in e and "OTHER.md" in e for e in errs_other),
                    f"got: {errs_other}",
                )

                # (3) Dangling target -> "MISSING.md" rejected
                current_target[0] = "MISSING.md"
                errs_missing = cdc.run_doc_gate(root)
                self.assertTrue(
                    any("AGENTS.md" in e and "MISSING.md" in e for e in errs_missing),
                    f"got: {errs_missing}",
                )

                # (4) Case-drifted target -> "claude.md" rejected even on Windows NTFS
                current_target[0] = "claude.md"
                errs_case = cdc.run_doc_gate(root)
                self.assertTrue(
                    any("AGENTS.md" in e and "claude.md" in e for e in errs_case),
                    f"got: {errs_case}",
                )

    def test_t04_workspace_skills_naming_prefix_line_cap_and_references(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._seed_full_agents_repo(root)
            skills_dir = root / ".agents/skills"

            def _sync_indexes(skill_names: list[str]) -> None:
                bullets = "\n".join(f"- `{n}`" for n in skill_names)
                (root / "CLAUDE.md").write_text(
                    "# AGENTS\n\n"
                    "遵循 [skill-router](.agents/skills/skill-router/SKILL.md)\n"
                    + bullets
                    + "\n",
                    encoding="utf-8",
                )
                (skills_dir / "skill-router/SKILL.md").write_text(
                    "---\nname: skill-router\ndescription: router\n---\n\n" + bullets + "\n",
                    encoding="utf-8",
                )

            # (1) Illegal character skill_Bad -> rejected by _check_skill_frontmatter SKILL_NAME_RE
            bad_char = skills_dir / "skill_Bad"
            bad_char.mkdir()
            (bad_char / "SKILL.md").write_text("---\nname: skill_Bad\ndescription: x\n---\n# Bad\n", encoding="utf-8")
            errs_char = cdc.run_doc_gate(root)
            self.assertTrue(
                any("skill_Bad/SKILL.md" in e and "仅允许小写英文字母" in e for e in errs_char),
                f"got: {errs_char}",
            )
            (bad_char / "SKILL.md").unlink()
            bad_char.rmdir()

            # (2) Illegal prefix misc-foo -> rejected by _check_skill_frontmatter ALLOWED_SKILL_PREFIXES
            bad_prefix = skills_dir / "misc-foo"
            bad_prefix.mkdir()
            (bad_prefix / "SKILL.md").write_text("---\nname: misc-foo\ndescription: x\n---\n# Bad\n", encoding="utf-8")
            errs_prefix = cdc.run_doc_gate(root)
            self.assertTrue(
                any("misc-foo/SKILL.md" in e and "必须以" in e for e in errs_prefix),
                f"got: {errs_prefix}",
            )
            (bad_prefix / "SKILL.md").unlink()
            bad_prefix.rmdir()

            # (3) name != dir -> rejected
            demo = skills_dir / "plan-demo"
            demo.mkdir()
            _sync_indexes(["skill-router", "plan-demo"])
            (demo / "SKILL.md").write_text("---\nname: plan-other\ndescription: x\n---\n# Bad\n", encoding="utf-8")
            errs_mismatch = cdc.run_doc_gate(root)
            self.assertTrue(any("plan-demo" in e and "plan-other" in e for e in errs_mismatch), f"got: {errs_mismatch}")

            # (4) Missing or comment-only / null description -> rejected
            for bad_fm in (
                "---\nname: plan-demo\n---\n# No desc\n",
                "---\nname: plan-demo\ndescription: # todo\n---\n# Comment desc\n",
                "---\nname: plan-demo\ndescription: null\n---\n# Null desc\n",
            ):
                (demo / "SKILL.md").write_text(bad_fm, encoding="utf-8")
                errs_desc = cdc.run_doc_gate(root)
                self.assertTrue(
                    any("plan-demo/SKILL.md" in e and "description" in e for e in errs_desc),
                    f"fm={bad_fm!r} got: {errs_desc}",
                )

            # (5) SKILL.md 121 lines -> rejected
            (demo / "SKILL.md").write_text(
                "---\nname: plan-demo\ndescription: x\n---\n" + ("line\n" * 117),
                encoding="utf-8",
            )
            errs_lines = cdc.run_doc_gate(root)
            self.assertTrue(any("plan-demo/SKILL.md" in e and "120" in e for e in errs_lines), f"got: {errs_lines}")

            # Restore valid SKILL.md (including inline comment & C# inside description)
            (demo / "SKILL.md").write_text(
                "---\nname: plan-demo # comment\ndescription: 支持 C# 示例 # trailing\n---\n# OK\n",
                encoding="utf-8",
            )

            # (6) Broken relative link in references/sub.md -> rejected
            refs_dir = demo / "references"
            refs_dir.mkdir()
            (refs_dir / "sub.md").write_text("见 [坏链](missing.md)\n", encoding="utf-8")
            errs_ref_link = cdc.run_doc_gate(root)
            self.assertTrue(any("references/sub.md" in e and "missing.md" in e for e in errs_ref_link), f"got: {errs_ref_link}")
            (refs_dir / "sub.md").unlink()

            # (7) references/long.md 150 lines -> allowed
            (refs_dir / "long.md").write_text("# Long ref\n" + ("内容\n" * 149), encoding="utf-8")
            self.assertEqual(cdc.run_doc_gate(root), [])

            # (8) Empty .agents/skills/ directory -> Fail-Closed rejected
            for child in list(skills_dir.iterdir()):
                shutil.rmtree(child)
            errs_empty_skills = cdc.run_doc_gate(root)
            self.assertTrue(
                any(".agents/skills/" in e and "不能为空" in e for e in errs_empty_skills),
                f"got: {errs_empty_skills}",
            )

    def test_t05_bidirectional_skill_index_sync(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._seed_full_agents_repo(root)
            skills_dir = root / ".agents/skills"
            demo = skills_dir / "plan-demo"
            demo.mkdir()
            (demo / "SKILL.md").write_text("---\nname: plan-demo\ndescription: demo\n---\n# Demo\n", encoding="utf-8")

            # (1) Missing in skill-router (present in CLAUDE.md) -> rejected
            (root / "CLAUDE.md").write_text(
                "# AGENTS\n\n遵循 [skill-router](.agents/skills/skill-router/SKILL.md) 与 `plan-demo`。\n",
                encoding="utf-8",
            )
            errs_router_miss = cdc.run_doc_gate(root)
            self.assertTrue(
                any("skill-router" in e and "plan-demo" in e for e in errs_router_miss),
                f"got: {errs_router_miss}",
            )

            # (2) Present in skill-router, missing in CLAUDE.md -> rejected
            (skills_dir / "skill-router/SKILL.md").write_text(
                "---\nname: skill-router\ndescription: router\n---\n\n- `skill-router`\n- `plan-demo`\n",
                encoding="utf-8",
            )
            (root / "CLAUDE.md").write_text(
                "# AGENTS\n\n遵循 [skill-router](.agents/skills/skill-router/SKILL.md)。\n",
                encoding="utf-8",
            )
            errs_claude_miss = cdc.run_doc_gate(root)
            self.assertTrue(
                any("CLAUDE.md" in e and "plan-demo" in e for e in errs_claude_miss),
                f"got: {errs_claude_miss}",
            )

            # (3) Ghost skill `code-ghost` in skill-router -> rejected
            (root / "CLAUDE.md").write_text(
                "# AGENTS\n\n遵循 [skill-router](.agents/skills/skill-router/SKILL.md) 与 `plan-demo`。\n",
                encoding="utf-8",
            )
            (skills_dir / "skill-router/SKILL.md").write_text(
                "---\nname: skill-router\ndescription: router\n---\n\n- `skill-router`\n- `plan-demo`\n- `code-ghost`\n",
                encoding="utf-8",
            )
            errs_router_ghost = cdc.run_doc_gate(root)
            self.assertTrue(
                any("skill-router" in e and "code-ghost" in e for e in errs_router_ghost),
                f"got: {errs_router_ghost}",
            )

            # (4) Ghost skill `code-ghost` in CLAUDE.md -> rejected
            (skills_dir / "skill-router/SKILL.md").write_text(
                "---\nname: skill-router\ndescription: router\n---\n\n- `skill-router`\n- `plan-demo`\n",
                encoding="utf-8",
            )
            (root / "CLAUDE.md").write_text(
                "# AGENTS\n\n遵循 [skill-router](.agents/skills/skill-router/SKILL.md)、`plan-demo` 与 `code-ghost`。\n",
                encoding="utf-8",
            )
            errs_claude_ghost = cdc.run_doc_gate(root)
            self.assertTrue(
                any("CLAUDE.md" in e and "code-ghost" in e for e in errs_claude_ghost),
                f"got: {errs_claude_ghost}",
            )

            # (5) Bidirectional sync complete (wildcards & fenced code ignored) -> passes
            (root / "CLAUDE.md").write_text(
                "# AGENTS\n\n"
                "遵循 [skill-router](.agents/skills/skill-router/SKILL.md)、`plan-demo`（`plan-*` / `code-*`）。\n"
                "```text\n`code-ghost`\n```\n",
                encoding="utf-8",
            )
            self.assertEqual(cdc.run_doc_gate(root), [])

            # (6) Missing skill-router/SKILL.md -> rejected
            shutil.rmtree(skills_dir / "skill-router")
            errs_no_router = cdc.run_doc_gate(root)
            self.assertTrue(
                any("缺少技能总控路由" in e and "skill-router/SKILL.md" in e for e in errs_no_router),
                f"got: {errs_no_router}",
            )

    def test_lean_doc_gate_rejects_sprawl_oversize_claude_and_broken_links(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._seed_minimal_repo(root)
            self.assertEqual(cdc.run_doc_gate(root), [])

            # 1. Extra top-level docs/ directory (source-rehash sprawl) -> rejected
            (root / "docs/tools").mkdir()
            self.assertTrue(any("tools" in e for e in cdc.run_doc_gate(root)))
            (root / "docs/tools").rmdir()

            # 2. CLAUDE.md > 100 lines -> rejected
            (root / "CLAUDE.md").write_text("line\n" * 101, encoding="utf-8")
            self.assertTrue(any("100" in e for e in cdc.run_doc_gate(root)))
            (root / "CLAUDE.md").write_text("# AGENTS\n", encoding="utf-8")

            # 3. Broken relative link in README.md -> rejected
            (root / "README.md").write_text("[Dead](docs/nope.md)\n", encoding="utf-8")
            self.assertTrue(any("nope.md" in e for e in cdc.run_doc_gate(root)))
            (root / "README.md").write_text("[Ops](docs/guides/ops-and-build.md)\n", encoding="utf-8")

            # 4. Unindexed ADR -> rejected
            (root / "docs/adr/0001-test.md").write_text("# ADR\n", encoding="utf-8")
            self.assertTrue(any("0001-test.md" in e for e in cdc.run_doc_gate(root)))
            (root / "docs/adr/README.md").write_text("- [0001](0001-test.md)\n", encoding="utf-8")
            self.assertEqual(cdc.run_doc_gate(root), [])

    def test_doc_gate_blocks_legacy_core_rs_dir_and_live_refs_while_allowing_adr_and_js_crate(self) -> None:
        legacy = "core" + "-rs"
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._seed_minimal_repo(root)

            # Allowed: frozen ADR 0001..0010, third-party javascriptcore-rs in Cargo.lock, and mio-server-rs binary name
            (root / "docs/adr/0009-legacy.md").write_text(f"# ADR\n历史路径 `{legacy}/crates`\n", encoding="utf-8")
            (root / "docs/adr/0010-unify.md").write_text(f"# ADR 10\n从 `{legacy}/` 迁入 `core/`\n", encoding="utf-8")
            (root / "docs/adr/README.md").write_text(
                "- [0009](0009-legacy.md)\n- [0010](0010-unify.md)\n", encoding="utf-8"
            )
            (root / "desktop/src-tauri").mkdir(parents=True, exist_ok=True)
            (root / "desktop/src-tauri/Cargo.lock").write_text(
                '[[package]]\nname = "javascript' + legacy + '"\nname = "javascript' + legacy + '-sys"\n',
                encoding="utf-8",
            )
            (root / "README.md").write_text("二进制产物保留 `mio-server-rs` 不变。\n", encoding="utf-8")
            self.assertEqual(cdc.run_doc_gate(root), [])

            # 1) Top-level legacy directory revival (including mixed casing) -> blocked
            (root / legacy).mkdir()
            dir_errs = cdc.run_doc_gate(root)
            self.assertTrue(any(legacy in e and "不允许复辟" in e for e in dir_errs), f"got: {dir_errs}")
            (root / legacy).rmdir()

            # 2) Nested legacy directory revival (e.g. tools/<legacy>/) -> blocked
            nested = root / "tools" / legacy
            nested.mkdir(parents=True)
            nested_errs = cdc.run_doc_gate(root)
            self.assertTrue(any(f"tools/{legacy}" in e for e in nested_errs), f"got: {nested_errs}")
            nested.rmdir()

            # 3) Live doc with backslash & uppercase reference -> blocked
            (root / "README.md").write_text(f"路径 `{legacy.upper()}\\Cargo.toml`\n", encoding="utf-8")
            doc_errs = cdc.run_doc_gate(root)
            self.assertTrue(any("README.md" in e for e in doc_errs), f"got: {doc_errs}")
            (root / "README.md").write_text("运行 `cd core; cargo test`\n", encoding="utf-8")

            # 4) Live UTF-16LE PowerShell script referencing legacy path -> blocked (never silently skipped)
            ps1 = root / "tools/run.ps1"
            ps1.write_bytes(f"cd {legacy}; cargo test\n".encode("utf-16"))
            ps1_errs = cdc.run_doc_gate(root)
            self.assertTrue(any("tools/run.ps1" in e for e in ps1_errs), f"got: {ps1_errs}")
            ps1.unlink()

            # 5) Future ADR 0011 and docs/adr/README.md are NOT exempt from legacy ref ban
            (root / "docs/adr/0011-future.md").write_text(f"# Future\n误引 `{legacy}/crates`\n", encoding="utf-8")
            (root / "docs/adr/README.md").write_text(
                "- [0009](0009-legacy.md)\n- [0010](0010-unify.md)\n- [0011](0011-future.md)\n",
                encoding="utf-8",
            )
            adr11_errs = cdc.run_doc_gate(root)
            self.assertTrue(any("docs/adr/0011-future.md" in e for e in adr11_errs), f"got: {adr11_errs}")
            (root / "docs/adr/0011-future.md").unlink()
            (root / "docs/adr/README.md").write_text(
                f"- [0009](0009-legacy.md)\n- [0010](0010-unify.md)\n误引 `{legacy}/`\n",
                encoding="utf-8",
            )
            readme_adr_errs = cdc.run_doc_gate(root)
            self.assertTrue(any("docs/adr/README.md" in e for e in readme_adr_errs), f"got: {readme_adr_errs}")
            (root / "docs/adr/README.md").write_text(
                "- [0009](0009-legacy.md)\n- [0010](0010-unify.md)\n", encoding="utf-8"
            )
            self.assertEqual(cdc.run_doc_gate(root), [])

    def test_live_repo_doc_gate_passes(self) -> None:
        self.assertEqual(cdc.run_doc_gate(REPO_ROOT), [])

    def test_h20_blocks_chat_reverse_layout_true(self) -> None:
        errs: list[str] = []
        hg._check_chat_reverse_layout(
            "android/feature/chat/src/main/java/com/mine/mio/feature/chat/message/MessageListBody.kt",
            "LazyColumn(state = state, reverseLayout = true) {}\n",
            errs,
        )
        self.assertEqual(len(errs), 1)
        self.assertIn("hygieneGate[H20]", errs[0])

        ok_errs: list[str] = []
        hg._check_chat_reverse_layout(
            "android/feature/chat/src/main/java/com/mine/mio/feature/chat/message/MessageListBody.kt",
            "// 禁止 reverseLayout = true\nLazyColumn(state = state, reverseLayout = false) {}\n",
            ok_errs,
        )
        self.assertEqual(ok_errs, [])


if __name__ == "__main__":
    unittest.main(verbosity=2)
