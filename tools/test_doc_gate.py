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
