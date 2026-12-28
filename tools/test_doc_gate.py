#!/usr/bin/env python3
"""Unit tests for lean docGate (specs/adr/guides whitelist, CLAUDE.md cap, dead links, H20)."""

from __future__ import annotations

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


class LeanDocGateAndH20Tests(unittest.TestCase):
    def _seed_minimal_repo(self, root: Path) -> None:
        (root / "CLAUDE.md").write_text("# AGENTS\n", encoding="utf-8")
        for rel in ("docs/specs", "docs/adr", "docs/guides"):
            (root / rel).mkdir(parents=True, exist_ok=True)
        for name in ("contracts.json", "provider_catalog.json", "sqlite_columns_golden.json"):
            (root / "docs/specs" / name).write_text("{}\n", encoding="utf-8")
        (root / "docs/guides/ops-and-build.md").write_text("# Ops\n", encoding="utf-8")
        (root / "docs/adr/README.md").write_text("# ADR\n", encoding="utf-8")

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
