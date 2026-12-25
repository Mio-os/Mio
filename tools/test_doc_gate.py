#!/usr/bin/env python3
"""Unit tests for docGate workspace skills (.agents/skills/) & sub-directory AGENTS.md checks."""

from __future__ import annotations

import json
import sys
import tempfile
import unittest
from pathlib import Path

TOOLS_DIR = Path(__file__).resolve().parent
REPO_ROOT = TOOLS_DIR.parent
if str(TOOLS_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_DIR))

import check_docs_and_contracts as cdc
import hygiene_gate as hg


class WorkspaceSkillsAndAgentsDocGateTests(unittest.TestCase):
    def _seed_minimal_repo(self, root: Path) -> None:
        (root / "CLAUDE.md").write_text("# AGENTS\n", encoding="utf-8")
        header = "> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：test\n\n"
        for rel in ("docs/tools", "docs/api", "docs/plugins", "docs/core", "docs/clients", "docs/specs", "docs/guides", "core-rs"):
            (root / rel).mkdir(parents=True, exist_ok=True)
        readme_lines = ["# Docs"]
        index_docs = []
        for mod in ("tools", "api", "plugins", "core", "clients"):
            readme_lines.append(f"- [{mod}]({mod}/README.md)")
            (root / f"docs/{mod}/README.md").write_text(header + f"# {mod}\n", encoding="utf-8")
            index_docs.append({"path": f"docs/{mod}/README.md", "codePrefixes": ["core-rs"]})
        (root / "docs/README.md").write_text("\n".join(readme_lines) + "\n", encoding="utf-8")
        (root / "docs/INDEX.json").write_text(json.dumps({"canonicalDocs": index_docs}), encoding="utf-8")

    def test_workspace_skills_frontmatter_and_subdir_agents_links(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._seed_minimal_repo(root)

            # 1. Missing SKILL.md inside .agents/skills/<dir> -> rejected
            skill_dir = root / ".agents/skills/mio-demo"
            skill_dir.mkdir(parents=True)
            self.assertTrue(any("缺少 `SKILL.md`" in e for e in cdc.run_doc_gate(root)))

            # 2. Mismatched name & missing description -> rejected
            (skill_dir / "SKILL.md").write_text("---\nname: wrong\n---\n# Demo\n", encoding="utf-8")
            fm_errs = cdc.run_doc_gate(root)
            self.assertTrue(any("name" in e for e in fm_errs))
            self.assertTrue(any("description" in e for e in fm_errs))

            # 3. Broken links inside SKILL.md & feature/AGENTS.md -> rejected
            (skill_dir / "SKILL.md").write_text(
                "---\nname: mio-demo\ndescription: >-\n  Use when testing demo skill.\n---\n[Bad](../../../nope.md)\n",
                encoding="utf-8",
            )
            (root / "feature").mkdir()
            (root / "feature/AGENTS.md").write_text("# Feature\n[Dead](../ghost.md)\n", encoding="utf-8")
            link_errs = cdc.run_doc_gate(root)
            self.assertTrue(any("SKILL.md" in e and "nope.md" in e for e in link_errs))
            self.assertTrue(any("feature/AGENTS.md" in e and "ghost.md" in e for e in link_errs))

            # 4. Valid SKILL.md + valid feature/AGENTS.md -> clean pass
            (skill_dir / "SKILL.md").write_text(
                "---\nname: mio-demo\ndescription: >-\n  Use when testing demo skill.\n---\n[Docs](../../../docs/README.md)\n",
                encoding="utf-8",
            )
            (root / "feature/AGENTS.md").write_text("# Feature\n[Docs](../docs/README.md)\n", encoding="utf-8")
            self.assertEqual(cdc.run_doc_gate(root), [])

    def test_live_repo_doc_gate_passes(self) -> None:
        self.assertEqual(cdc.run_doc_gate(REPO_ROOT), [])

    def test_h20_blocks_chat_reverse_layout_true(self) -> None:
        errs: list[str] = []
        hg._check_chat_reverse_layout(
            "feature/chat/src/main/java/com/mine/mio/feature/chat/message/MessageListBody.kt",
            "LazyColumn(state = state, reverseLayout = true) {}\n",
            errs,
        )
        self.assertEqual(len(errs), 1)
        self.assertIn("hygieneGate[H20]", errs[0])

        ok_errs: list[str] = []
        hg._check_chat_reverse_layout(
            "feature/chat/src/main/java/com/mine/mio/feature/chat/message/MessageListBody.kt",
            "// 严禁 reverseLayout = true\nLazyColumn(state = state, reverseLayout = false) {}\n",
            ok_errs,
        )
        self.assertEqual(ok_errs, [])


if __name__ == "__main__":
    unittest.main(verbosity=2)
