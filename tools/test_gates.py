#!/usr/bin/env python3
"""Positive & negative (counterexample) self-tests for Mio's mechanical gates.

Prevents "placebo gates" (rules documented in comments but omitted in code, overly broad
file-wide keyword matches, or missed directory roots like `core/platforms/`).
"""

from __future__ import annotations

import json
import re
import sys
import tempfile
import unittest
from pathlib import Path

TOOLS_DIR = Path(__file__).resolve().parent
REPO_ROOT = TOOLS_DIR.parent
if str(TOOLS_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_DIR))

import check_docs_and_contracts as cdc
import dimens_gate as dg
import hygiene_gate as hg
import popover_gate as pg
import pre_commit_check as pc
import schema_contract_gate as scg
import style_socket_gate as ssg


class PreCommitGateTests(unittest.TestCase):
    def test_forbidden_paths_blocks_secrets_bytecode_and_tsbuildinfo(self) -> None:
        errors: list[str] = []
        pc.check_forbidden_paths(
            [
                "keystore/mio-release.jks",
                "sub/keystore/secret.pem",
                "android/keystore/release.jks",
                r"android\keystore\win.jks",
                "website/.env.local",
                ".env",
                "local.properties",
                "android/local.properties",
                r"android\local.properties",
                ".env.example",
                "tools/__pycache__/hygiene_gate.cpython-313.pyc",
                "desktop/tsconfig.tsbuildinfo",
                "core/crates/mio-kernel/src/lib.rs",
            ],
            errors,
        )
        self.assertEqual(len(errors), 11, f"expected 11 blocked paths, got: {errors}")
        self.assertTrue(any("keystore/mio-release.jks" in e for e in errors))
        self.assertTrue(any("android/keystore/release.jks" in e for e in errors))
        self.assertTrue(any("android/keystore/win.jks" in e for e in errors))
        self.assertTrue(any(".env.local" in e for e in errors))
        self.assertTrue(any("`local.properties`" in e for e in errors))
        self.assertTrue(any("android/local.properties" in e for e in errors))
        self.assertFalse(any(".env.example" in e for e in errors))
        self.assertTrue(any("pyc" in e or "__pycache__" in e for e in errors))
        self.assertTrue(any("tsbuildinfo" in e for e in errors))

    def test_t19_forbidden_paths_blocks_retired_style_baselines(self) -> None:
        errors: list[str] = []
        pc.check_forbidden_paths(
            [
                "desktop/scripts/style-pack-baseline.json",
                r"desktop\scripts\style-pack-baseline.json",
                "tools/style_socket_baseline.json",
                r"tools\style_socket_baseline.json",
                "tools/style_socket_gate.py",
                "desktop/scripts/check-gates.mjs",
            ],
            errors,
        )
        self.assertEqual(len(errors), 4, f"expected 4 blocked retired baseline paths, got: {errors}")
        self.assertEqual(
            sum("desktop/scripts/style-pack-baseline.json" in e for e in errors),
            2,
            f"expected both POSIX & Win desktop baseline blocked, got: {errors}",
        )
        self.assertEqual(
            sum("tools/style_socket_baseline.json" in e for e in errors),
            2,
            f"expected both POSIX & Win android baseline blocked, got: {errors}",
        )

    def test_android_style_socket_trigger_matches_new_android_prefix(self) -> None:
        self.assertTrue(pc.needs_android_style_socket_gate(["android/feature/chat/Demo.kt"]))
        self.assertTrue(pc.needs_android_style_socket_gate([r"android\feature\chat\Demo.kt"]))
        self.assertTrue(pc.needs_android_style_socket_gate(["android/app/src/main/Main.kt"]))
        self.assertTrue(pc.needs_android_style_socket_gate(["android/client/designsystem/Foo.kt"]))
        self.assertTrue(pc.needs_android_style_socket_gate(["android/platform/browser/Foo.kt"]))
        self.assertTrue(pc.needs_android_style_socket_gate(["android/api/model/Foo.kt"]))
        self.assertFalse(pc.needs_android_style_socket_gate(["tools/style_socket_baseline.json"]))
        self.assertTrue(pc.needs_android_style_socket_gate(["tools/style_socket_rules.py"]))
        self.assertTrue(pc.needs_android_style_socket_gate([r"tools\style_socket_lexer.py"]))
        self.assertFalse(pc.needs_android_style_socket_gate(["feature/chat/Demo.kt"]))
        self.assertFalse(pc.needs_android_style_socket_gate(["desktop/src/App.tsx"]))
        self.assertFalse(pc.needs_android_style_socket_gate(["core/crates/mio-kernel/src/lib.rs"]))

    def test_desktop_gate_trigger_covers_src_and_gate_scripts(self) -> None:
        self.assertTrue(pc.needs_desktop_gates(["desktop/src/App.tsx"]))
        self.assertTrue(pc.needs_desktop_gates([r"desktop\src\App.tsx"]))
        self.assertTrue(pc.needs_desktop_gates(["desktop/scripts/check-gates.mjs"]))
        self.assertTrue(pc.needs_desktop_gates(["desktop/scripts/stylePackGates.mjs"]))
        self.assertTrue(pc.needs_desktop_gates([r"desktop\scripts\stylePackGates.mjs"]))
        self.assertTrue(pc.needs_desktop_gates(["desktop/scripts/stylePurityScanner.mjs"]))
        self.assertTrue(pc.needs_desktop_gates(["desktop/scripts/devPackIsolationGate.mjs"]))
        self.assertTrue(pc.needs_desktop_gates(["desktop/scripts/devStylePackStripPlugin.mjs"]))
        self.assertTrue(pc.needs_desktop_gates([r"desktop\scripts\devStylePackStripPlugin.mjs"]))
        self.assertTrue(pc.needs_desktop_gates(["desktop/scripts/verify-release-strip.mjs"]))
        self.assertFalse(pc.needs_desktop_gates(["desktop/scripts/style-pack-baseline.json"]))
        self.assertFalse(pc.needs_desktop_gates(["desktop/scripts/build-portable.ps1"]))
        self.assertFalse(pc.needs_desktop_gates(["android/feature/chat/Demo.kt"]))
        self.assertFalse(pc.needs_desktop_gates(["tools/pre_commit_check.py"]))

    def test_android_popover_gate_trigger_matches_kt_and_gate_scripts(self) -> None:
        self.assertTrue(pc.needs_android_popover_gate(["android/feature/chat/Demo.kt"]))
        self.assertTrue(pc.needs_android_popover_gate([r"android\feature\chat\Demo.kt"]))
        self.assertTrue(pc.needs_android_popover_gate(["tools/popover_gate.py"]))
        self.assertTrue(pc.needs_android_popover_gate(["tools/style_socket_lexer.py"]))
        self.assertTrue(pc.needs_android_popover_gate(["tools/dimens_gate.py"]))
        self.assertFalse(pc.needs_android_popover_gate(["desktop/src/App.tsx"]))
        self.assertFalse(pc.needs_android_popover_gate(["core/crates/mio-kernel/src/lib.rs"]))

    def test_staged_files_acmr_catches_git_mv_rename_to_forbidden_path(self) -> None:
        import os
        import subprocess
        from unittest import mock

        clean_env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
        with mock.patch.dict(os.environ, clean_env, clear=True), tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp)
            def git(*args: str) -> None:
                subprocess.run(["git", *args], cwd=repo, check=True, capture_output=True, text=True)

            git("init")
            git("config", "user.email", "test@mio.local")
            git("config", "user.name", "Mio Test")
            (repo / "tools").mkdir(parents=True)
            src_file = repo / "tools" / "innocent.json"
            src_file.write_text("{}\n", encoding="utf-8")
            git("add", "tools/innocent.json")
            git("commit", "-m", "seed")

            # Rename via git mv to retired baseline file — ACM would miss R, ACMR must catch it!
            git("mv", "tools/innocent.json", "tools/style_socket_baseline.json")
            staged = pc.staged_files(root=repo)
            self.assertIn("tools/style_socket_baseline.json", staged)
            errors: list[str] = []
            pc.check_forbidden_paths(staged, errors)
            self.assertEqual(len(errors), 1, f"expected git mv rename to retired baseline blocked, got: {errors}")
            self.assertIn("tools/style_socket_baseline.json", errors[0])

    def test_line_limits_recognize_variant_test_source_sets(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            allowed_rels = [
                "android/client/designsystem/src/testDebug/java/demo/DebugOkTest.kt",
                "android/client/designsystem/src/testRelease/java/demo/RelOkTest.kt",
                "android/feature/chat/src/androidTest/java/demo/AndroidOkTest.kt",
                "android/feature/chat/src/androidTestDebug/java/demo/AndroidDebugOkTest.kt",
                "android/feature/chat/src/androidTestRelease/java/demo/AndroidRelOkTest.kt",
                "android/feature/chat/src/commonTest/kotlin/demo/CommonOkTest.kt",
                "android/feature/chat/src/jvmTest/kotlin/demo/JvmOkTest.kt",
            ]
            for rel in allowed_rels:
                p = root / rel
                p.parent.mkdir(parents=True, exist_ok=True)
                p.write_text("\n".join(["val x = 1"] * 650), encoding="utf-8")

            over_cap_rel = "android/client/designsystem/src/testDebug/java/demo/DebugTooLongTest.kt"
            p_over = root / over_cap_rel
            p_over.parent.mkdir(parents=True, exist_ok=True)
            p_over.write_text("\n".join(["val x = 1"] * 801), encoding="utf-8")

            errors: list[str] = []
            warnings: list[str] = []
            pc.check_staged_line_limits(allowed_rels + [over_cap_rel], errors, warnings, root=root)
            self.assertEqual(len(errors), 1, f"expected only 801-line testDebug file blocked, got: {errors}")
            self.assertIn("DebugTooLongTest.kt", errors[0])
            self.assertIn("800", errors[0])
            self.assertEqual(warnings, [], f"test files must not trigger prod 85% warnings, got: {warnings}")

    def test_line_limits_enforce_hard_cap_and_emit_85_percent_warnings(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "core" / "crates" / "demo" / "src").mkdir(parents=True)
            (root / "android" / "feature" / "demo").mkdir(parents=True)
            (root / "android" / "app" / "baselineprofile").mkdir(parents=True)

            # 1. Production Rust 700 lines + 200 test lines -> allowed, emits 85% warning
            rs_warn = root / "core/crates/demo/src/warn.rs"
            rs_warn.write_text(
                "\n".join(["fn a() {}"] * 700 + ["#[cfg(test)]", "mod tests {"] + ["// t"] * 200),
                encoding="utf-8",
            )
            # 2. Production Rust 805 lines -> hard error
            rs_fail = root / "core/crates/demo/src/fail.rs"
            rs_fail.write_text("\n".join(["fn a() {}"] * 805), encoding="utf-8")
            # 3. Production Kotlin 530 lines -> allowed, emits 85% warning
            kt_warn = root / "android/feature/demo/Warn.kt"
            kt_warn.write_text("\n".join(["val x = 1"] * 530), encoding="utf-8")
            # 4. Production Kotlin 605 lines -> hard error
            kt_fail = root / "android/feature/demo/Fail.kt"
            kt_fail.write_text("\n".join(["val x = 1"] * 605), encoding="utf-8")
            # 5. Baselineprofile test 700 lines -> allowed under 800-line test cap
            kt_bp = root / "android/app/baselineprofile/Bench.kt"
            kt_bp.write_text("\n".join(["val x = 1"] * 700), encoding="utf-8")

            errors: list[str] = []
            warnings: list[str] = []
            pc.check_staged_line_limits(
                [
                    "core/crates/demo/src/warn.rs",
                    "core/crates/demo/src/fail.rs",
                    "android/feature/demo/Warn.kt",
                    "android/feature/demo/Fail.kt",
                    "android/app/baselineprofile/Bench.kt",
                ],
                errors,
                warnings,
                root=root,
            )
            self.assertEqual(len(errors), 2, f"expected 2 hard cap errors, got: {errors}")
            self.assertEqual(len(warnings), 2, f"expected 2 early warnings, got: {warnings}")
            self.assertTrue(any("warn.rs" in w and "85%" in w for w in warnings))
            self.assertTrue(any("Warn.kt" in w and "85%" in w for w in warnings))


class HygieneGateTests(unittest.TestCase):
    def test_h1_catches_silent_run_catching_and_allows_handled_or_best_effort(self) -> None:
        bad = "fun f() { runCatching { risky() }.onSuccess { use(it) } }\n"
        good_handled = "fun f() { runCatching { risky() }.onSuccess { use(it) }.onFailure { log(it) } }\n"
        good_comment = "// best-effort: 缓存清理可忽略\nfun f() { runCatching { risky() }.onSuccess { use(it) } }\n"

        errs_bad: list[str] = []
        hg._check_kotlin_run_catching("core/demo/Bad.kt", bad, errs_bad)
        self.assertEqual(len(errs_bad), 1)

        errs_good: list[str] = []
        hg._check_kotlin_run_catching("core/demo/Good1.kt", good_handled, errs_good)
        hg._check_kotlin_run_catching("core/demo/Good2.kt", good_comment, errs_good)
        self.assertEqual(errs_good, [])

    def test_h2_catches_typed_empty_catch(self) -> None:
        bad = "fun f() { try { go() } catch (e: IOException) {} }\n"
        good = "fun f() { try { go() } catch (e: IOException) { MineLog.w(\"t\", e.message) } }\n"
        errs_bad: list[str] = []
        hg._check_kotlin_empty_catch("core/demo/Bad.kt", bad, errs_bad)
        self.assertEqual(len(errs_bad), 1)

        errs_good: list[str] = []
        hg._check_kotlin_empty_catch("core/demo/Good.kt", good, errs_good)
        self.assertEqual(errs_good, [])

    def test_h3_scans_both_crates_and_platforms_while_ignoring_cfg_test(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            crate_file = root / "core/crates/demo/src/lib.rs"
            plat_file = root / "core/platforms/desktop/src/guard.rs"
            test_only_file = root / "core/platforms/windows/src/job.rs"
            crate_file.parent.mkdir(parents=True)
            plat_file.parent.mkdir(parents=True)
            test_only_file.parent.mkdir(parents=True)

            crate_file.write_text("fn a() { cmd.stderr(Stdio::null()); }\n", encoding="utf-8")
            plat_file.write_text(
                "fn b() { cmd.stderr(Stdio::null()); }\n"
                "fn ok() { cmd.stderr(Stdio::null()); // best-effort: 清理信号可忽略\n}\n",
                encoding="utf-8",
            )
            test_only_file.write_text(
                "fn prod() {}\n#[cfg(all(test, target_os = \"windows\"))]\n"
                "mod tests { fn t() { cmd.stderr(Stdio::null()); } }\n",
                encoding="utf-8",
            )

            errors: list[str] = []
            hg._check_rust_stderr_null(root, errors)
            self.assertEqual(len(errors), 2, f"expected 2 H3 violations, got: {errors}")
            self.assertTrue(any("crates/demo/src/lib.rs" in e for e in errors))
            self.assertTrue(any("platforms/desktop/src/guard.rs" in e for e in errors))

    def test_h4_checks_per_combine_block_and_flatmap_nested_aux_flows(self) -> None:
        # Counterexample 1: file has `.onStart` elsewhere, yet `combine(...)` itself is unguarded!
        bad_multi = """
        class DemoViewModel(
            private val aRepo: AlphaRepository,
            private val bRepo: BetaRepository,
        ) {
            val unrelated = aRepo.items.onStart { emit(emptyList()) }
            val uiState = combine(aRepo.items, bRepo.items) { a, b ->
                UiState(loaded = false)
            }
        }
        """
        errs1: list[str] = []
        hg._check_viewmodel_skeleton_combine("android/feature/demo/DemoViewModel.kt", bad_multi, errs1)
        self.assertEqual(len(errs1), 1, f"H4 must reject unguarded combine: {errs1}")

        # Counterexample 2: single unguarded auxiliary flow inside flatMapLatest (WorkEnv 501 deadlock)
        bad_flatmap = """
        class WorkEnvBadViewModel(
            private val workEnvRepo: WorkEnvRepository,
            private val linuxEnvRepo: LinuxEnvRepository,
        ) {
            private val statuses = linuxEnvRepo.status
            private val summaries = workEnvRepo.workEnvs.flatMapLatest { envs ->
                combine(flowOf(envs), statuses) { l, s -> l }
            }
            val uiState = combine(summaries, overlay) { s, o -> UiState(loaded = false) }
        }
        """
        errs2: list[str] = []
        hg._check_viewmodel_skeleton_combine("android/feature/workenv/WorkEnvBadViewModel.kt", bad_flatmap, errs2)
        self.assertEqual(len(errs2), 1, f"H4 must reject flatMapLatest-nested unguarded flow: {errs2}")

        # Positive example: every auxiliary Repository flow has `.onStart` / `.catch`
        good_vm = """
        class GoodViewModel(
            private val workEnvRepo: WorkEnvRepository,
            private val linuxEnvRepo: LinuxEnvRepository,
        ) {
            private val statuses = linuxEnvRepo.status.onStart { emit(emptyMap()) }
            private val summaries = workEnvRepo.workEnvs.flatMapLatest { envs ->
                combine(flowOf(envs), statuses) { l, s -> l }
            }
            val uiState = combine(summaries, overlay) { s, o -> UiState(loaded = false) }
        }
        """
        errs3: list[str] = []
        hg._check_viewmodel_skeleton_combine("android/feature/workenv/GoodViewModel.kt", good_vm, errs3)
        self.assertEqual(errs3, [], f"H4 must allow guarded flows, got: {errs3}")

    def test_h5_and_h6_catch_prod_temp_dir_and_raw_zero_clamp_while_allowing_safe_patterns(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            bad_rs = root / "core/crates/demo/src/bad.rs"
            good_rs = root / "core/crates/demo/src/good.rs"
            bad_rs.parent.mkdir(parents=True)
            bad_rs.write_text(
                "fn a() { let _ = std::env::temp_dir(); }\n"
                "fn b(args: &Map<String, Value>) -> usize { arg_usize(args, \"limit\").unwrap_or(5).clamp(1, 20) }\n"
                "fn c(args: &Map<String, Value>) -> Option<usize> { args.get(\"limit\").and_then(Value::as_u64).map(|n| n.clamp(1, 50) as usize) }\n",
                encoding="utf-8",
            )
            good_rs.write_text(
                "fn ok_tmp() { let _ = std::env::temp_dir(); // temp-dir-ok: test fallback\n}\n"
                "fn ok_arg(args: &Map<String, Value>) -> usize { opt_positive_usize(args, \"limit\").unwrap_or(5).clamp(1, 20) }\n"
                "#[cfg(test)]\nmod tests { fn t() { let _ = std::env::temp_dir(); } }\n",
                encoding="utf-8",
            )
            errors: list[str] = []
            hg._check_rust_temp_dir_and_zero_clamp(root, errors)
            self.assertEqual(len(errors), 3, f"expected 1 H5 + 2 H6 errors, got: {errors}")
            self.assertTrue(any("H5" in e and "bad.rs" in e for e in errors))
            self.assertEqual(sum(1 for e in errors if "H6" in e and "bad.rs" in e), 2)

    def test_h7_blocks_surface_container_lowest_in_feature_dialogs_and_allows_inset_surface(self) -> None:
        bad_dialog = (
            "package demo\n"
            "@Composable fun BadDialog() {\n"
            "  Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest) {}\n"
            "}\n"
        )
        good_dialog = (
            "package demo\n"
            "@Composable fun GoodDialog() {\n"
            "  AppDialogInsetSurface { Text(\"ok\") }\n"
            "  Surface(color = MaterialTheme.colorScheme.surfaceContainer) {}\n"
            "}\n"
        )
        errors: list[str] = []
        hg._check_dialog_lowest_surface("android/feature/chat/src/main/java/BadDialog.kt", bad_dialog, errors)
        hg._check_dialog_lowest_surface("android/feature/chat/src/main/java/GoodDialog.kt", good_dialog, errors)
        hg._check_dialog_lowest_surface("android/feature/settings/src/main/java/ThemePaletteGroups.kt", bad_dialog, errors)
        self.assertEqual(len(errors), 1, f"expected exactly 1 H7 error, got: {errors}")
        self.assertIn("H7", errors[0])
        self.assertIn("BadDialog.kt", errors[0])

    def test_h8_and_h9_block_bare_reqwest_client_new_and_remote_runcatching(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            bad_rs = root / "core/crates/demo/src/http.rs"
            good_rs = root / "core/platforms/desktop/src/http_ok.rs"
            bad_rs.parent.mkdir(parents=True)
            good_rs.parent.mkdir(parents=True)
            bad_rs.write_text("fn c() { let _ = reqwest::Client::new(); }\n", encoding="utf-8")
            good_rs.write_text(
                "fn ok() { let _ = reqwest::Client::builder().build(); }\n"
                "#[cfg(test)]\nmod tests { fn t() { let _ = reqwest::Client::new(); } }\n",
                encoding="utf-8",
            )
            h8_errs: list[str] = []
            hg._check_rust_reqwest_client_new(root, h8_errs)
            self.assertEqual(len(h8_errs), 1, f"expected 1 H8 error, got: {h8_errs}")
            self.assertIn("H8", h8_errs[0])

        bad_kt = 'suspend fun f() = runCatching { client.get<String>("/x") }.getOrNull()\n'
        good_kt = 'suspend fun g() = runSuspendCatching { client.get<String>("/x") }.getOrNull()\n'
        h9_errs: list[str] = []
        hg._check_remote_suspend_run_catching("android/api/remote/src/main/java/Bad.kt", bad_kt, h9_errs)
        hg._check_remote_suspend_run_catching("android/api/remote/src/main/java/Good.kt", good_kt, h9_errs)
        self.assertEqual(len(h9_errs), 1, f"expected 1 H9 error, got: {h9_errs}")
        self.assertIn("H9", h9_errs[0])

    def test_hygiene_gate_fails_closed_when_kotlin_root_missing(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            errs = hg.run_hygiene_gate(Path(tmp))
            for root_rel in hg.KOTLIN_ROOTS:
                self.assertTrue(
                    any(root_rel in e for e in errs),
                    f"hygieneGate must fail closed for missing `{root_rel}`, got: {errs}",
                )

    def test_hygiene_gate_fails_closed_when_core_rust_roots_missing(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for rel in hg.KOTLIN_ROOTS:
                (root / rel).mkdir(parents=True, exist_ok=True)
            errs = hg.run_hygiene_gate(root)
            for rust_rel in ("core/crates", "core/platforms"):
                self.assertTrue(
                    any(rust_rel in e for e in errs),
                    f"hygieneGate must fail closed for missing `{rust_rel}`, got: {errs}",
                )

    def test_doc_gate_blocks_legacy_core_rs_dir_and_live_refs_while_allowing_adr_and_js_crate(self) -> None:
        legacy = "core" + "-rs"
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "AGENTS.md").write_text("# AGENTS\n", encoding="utf-8")
            (root / "CLAUDE.md").write_text("@AGENTS.md\n", encoding="utf-8")
            for rel in ("docs/specs", "docs/adr", "docs/guides"):
                (root / rel).mkdir(parents=True, exist_ok=True)
            for name in ("contracts.json", "provider_catalog.json", "sqlite_columns_golden.json"):
                (root / "docs/specs" / name).write_text("{}\n", encoding="utf-8")
            (root / "docs/guides/ops-and-build.md").write_text("# Ops\n", encoding="utf-8")
            (root / "docs/adr/0009-legacy.md").write_text(f"# ADR\n历史 `{legacy}/crates`\n", encoding="utf-8")
            (root / "docs/adr/README.md").write_text("- [0009](0009-legacy.md)\n", encoding="utf-8")
            (root / "desktop/src-tauri").mkdir(parents=True, exist_ok=True)
            (root / "desktop/src-tauri/Cargo.lock").write_text(
                'name = "javascript' + legacy + '"\n', encoding="utf-8"
            )
            (root / "README.md").write_text("二进制名 `mio-server-rs` 保持不变。\n", encoding="utf-8")
            self.assertEqual(cdc.run_doc_gate(root), [])

            (root / legacy).mkdir()
            self.assertTrue(any(legacy in e for e in cdc.run_doc_gate(root)))
            (root / legacy).rmdir()

            (root / "README.md").write_text(f"路径 `{legacy}/Cargo.toml`\n", encoding="utf-8")
            self.assertTrue(any("README.md" in e for e in cdc.run_doc_gate(root)))

    def test_h21_enforces_tauri_thin_shell_and_desktop_host_lightweight_deps(self) -> None:
        def _seed_valid_shell(root: Path) -> None:
            for rel in hg.KOTLIN_ROOTS:
                (root / rel).mkdir(parents=True, exist_ok=True)
            for rel in hg.CORE_RUST_ROOTS:
                (root / rel).mkdir(parents=True, exist_ok=True)
            tauri_src = root / "desktop/src-tauri/src"
            tauri_src.mkdir(parents=True, exist_ok=True)
            for fname in ("main.rs", "lib.rs", "window_bounds.rs"):
                (tauri_src / fname).write_text("pub fn ok() {}\n", encoding="utf-8")
            (root / "desktop/src-tauri/Cargo.toml").write_text(
                '[package]\nname = "mio-desktop"\nversion = "0.1.0"\n\n'
                "[dependencies]\n"
                'tauri = { version = "2", features = [] }\n'
                'serde = { version = "1", features = ["derive"] }\n'
                'serde_json = "1"\n'
                'mio-desktop-host = { path = "../../core/platforms/desktop-host" }\n',
                encoding="utf-8",
            )
            host_dir = root / "core/platforms/desktop-host/src"
            host_dir.mkdir(parents=True, exist_ok=True)
            (host_dir / "lib.rs").write_text("pub fn host() {}\n", encoding="utf-8")
            (root / "core/platforms/desktop-host/Cargo.toml").write_text(
                '[package]\nname = "mio-desktop-host"\nversion = "0.1.0"\n\n'
                "[dependencies]\n"
                "serde = { workspace = true }\n"
                "serde_json = { workspace = true }\n"
                "getrandom = { workspace = true }\n",
                encoding="utf-8",
            )

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_valid_shell(root)
            self.assertEqual(hg.run_hygiene_gate(root), [])

            # 1) Extra .rs file in desktop/src-tauri/src -> blocked
            extra_rs = root / "desktop/src-tauri/src/extra_biz.rs"
            extra_rs.write_text("pub fn biz() {}\n", encoding="utf-8")
            errs1 = hg.run_hygiene_gate(root)
            self.assertTrue(any("H21" in e and "extra_biz.rs" in e for e in errs1), f"got: {errs1}")
            extra_rs.unlink()

            # 2) Subdirectory in desktop/src-tauri/src -> blocked
            sub_dir = root / "desktop/src-tauri/src/sub"
            sub_dir.mkdir()
            (sub_dir / "mod.rs").write_text("pub fn x() {}\n", encoding="utf-8")
            errs2 = hg.run_hygiene_gate(root)
            self.assertTrue(any("H21" in e and "sub" in e for e in errs2), f"got: {errs2}")
            (sub_dir / "mod.rs").unlink()
            sub_dir.rmdir()

            # 3) Heavy dep or unauthorized path dep in desktop/src-tauri/Cargo.toml -> blocked
            tauri_toml = root / "desktop/src-tauri/Cargo.toml"
            orig_tauri_toml = tauri_toml.read_text(encoding="utf-8")
            for label, payload, must_match in [
                (
                    "subtable [dependencies.tokio]",
                    orig_tauri_toml + '\n[dependencies.tokio]\nversion = "1"\n',
                    "tokio",
                ),
                (
                    "target subtable rusqlite",
                    orig_tauri_toml + "\n[target.'cfg(windows)'.dependencies.rusqlite]\nversion = \"0.44\"\n",
                    "rusqlite",
                ),
                (
                    "package rename smuggling",
                    orig_tauri_toml.replace(
                        'serde = { version = "1", features = ["derive"] }',
                        'serde = { package = "tokio", version = "1" }',
                    ),
                    "package =",
                ),
                (
                    "single-quoted path tamper on whitelisted mio-desktop-host",
                    orig_tauri_toml.replace(
                        'path = "../../core/platforms/desktop-host"',
                        "path = '../../core/crates/mio-kernel'",
                    ),
                    "../../core/platforms/desktop-host",
                ),
                (
                    "build-dependencies heavy crate",
                    orig_tauri_toml + '\n[build-dependencies]\nmio-kernel = { path = "../../core/crates/mio-kernel" }\n',
                    "mio-kernel",
                ),
                (
                    "dev-dependencies smuggling",
                    orig_tauri_toml + '\n[dev-dependencies]\ntokio = "1"\n',
                    "tokio",
                ),
                (
                    "patch.crates-io hijack",
                    orig_tauri_toml + '\n[patch.crates-io]\nserde = { path = "../../core/crates/mio-kernel" }\n',
                    "[patch]",
                ),
                (
                    "custom [lib].path escape",
                    orig_tauri_toml + '\n[lib]\npath = "biz/lib.rs"\n',
                    "[lib].path",
                ),
            ]:
                tauri_toml.write_text(payload, encoding="utf-8")
                errs_t = hg.run_hygiene_gate(root)
                self.assertTrue(
                    any("H21" in e and must_match in e for e in errs_t),
                    f"H21 missed `{label}`, got: {errs_t}",
                )
            tauri_toml.write_text(orig_tauri_toml, encoding="utf-8")

            # 4) Source-level escapes: #[path = ...], include!(...), forbidden crate after early #[cfg(test)] fn or // #[cfg(test)] comment
            lib_rs = root / "desktop/src-tauri/src/lib.rs"
            orig_lib_rs = lib_rs.read_text(encoding="utf-8")
            lib_rs.write_text('#[path = "../biz/evil.rs"]\nmod evil;\n', encoding="utf-8")
            errs_path = hg.run_hygiene_gate(root)
            self.assertTrue(any("H21" in e and "include" in e for e in errs_path), f"got: {errs_path}")

            lib_rs.write_text('include!("../biz/evil.rs");\n', encoding="utf-8")
            errs_inc = hg.run_hygiene_gate(root)
            self.assertTrue(any("H21" in e and "include" in e for e in errs_inc), f"got: {errs_inc}")

            lib_rs.write_text(
                "// #[cfg(test)] comment must NOT blind scanner\n"
                "#[cfg(test)]\nfn test_helper() { let _ = tokio::runtime::Runtime::new(); }\n"
                "pub fn prod_after_helper() { let _ = mio_agent::AgentLoop::new(); }\n",
                encoding="utf-8",
            )
            errs_blind = hg.run_hygiene_gate(root)
            self.assertTrue(
                any("H21" in e and "mio_agent" in e for e in errs_blind),
                f"H21 must still catch forbidden crate after early #[cfg(test)] fn / comment, got: {errs_blind}",
            )
            self.assertFalse(
                any("tokio" in e for e in errs_blind),
                f"H21 must ignore #[cfg(test)] helper body itself, got: {errs_blind}",
            )
            lib_rs.write_text(orig_lib_rs, encoding="utf-8")

            # 5) Heavy dep / subtable / package rename / tauri in core/platforms/desktop-host/Cargo.toml -> blocked
            host_toml = root / "core/platforms/desktop-host/Cargo.toml"
            orig_host_toml = host_toml.read_text(encoding="utf-8")
            host_toml.write_text(
                orig_host_toml + '\n[dependencies.tauri]\nversion = "2"\n[dependencies.mio-model]\nworkspace = true\n',
                encoding="utf-8",
            )
            errs4 = hg.run_hygiene_gate(root)
            self.assertTrue(any("H21" in e and "tauri" in e for e in errs4), f"got: {errs4}")
            self.assertTrue(any("H21" in e and "mio-model" in e for e in errs4), f"got: {errs4}")
            host_toml.write_text(orig_host_toml, encoding="utf-8")

            # 6) Missing desktop-host Cargo.toml, tauri Cargo.toml, or tauri src dir -> fail closed
            host_toml.unlink()
            self.assertTrue(any("H21" in e and "desktop-host" in e for e in hg.run_hygiene_gate(root)))
            host_toml.write_text(orig_host_toml, encoding="utf-8")
            tauri_toml.unlink()
            self.assertTrue(any("H21" in e and "src-tauri/Cargo.toml" in e for e in hg.run_hygiene_gate(root)))
            tauri_toml.write_text(orig_tauri_toml, encoding="utf-8")
            self.assertEqual(hg.run_hygiene_gate(root), [])

    def test_run_hygiene_gate_real_entrypoint_catches_h4_h7_h9_h20_under_new_android_roots(self) -> None:
        # Also place repo inside a parent folder named `build` to verify relative-path filtering!
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / "build" / "repo"
            for rel in hg.KOTLIN_ROOTS:
                (root / rel).mkdir(parents=True, exist_ok=True)
            (root / "android/feature/demo/BadViewModel.kt").parent.mkdir(parents=True, exist_ok=True)
            (root / "android/feature/demo/BadViewModel.kt").write_text(
                "class BadViewModel(private val aRepo: AlphaRepository, private val bRepo: BetaRepository) {\n"
                "  val uiState = combine(aRepo.items, bRepo.items) { a, b -> UiState(loaded = false) }\n"
                "}\n",
                encoding="utf-8",
            )
            (root / "android/feature/chat/src/main/java/BadDialog.kt").parent.mkdir(parents=True, exist_ok=True)
            (root / "android/feature/chat/src/main/java/BadDialog.kt").write_text(
                "@Composable fun BadDialog() { Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest) {} }\n",
                encoding="utf-8",
            )
            (root / "android/feature/chat/src/main/java/MessageListBody.kt").write_text(
                "fun list() { LazyColumn(state = state, reverseLayout = true) {} }\n",
                encoding="utf-8",
            )
            (root / "android/api/remote/src/main/java/BadRemote.kt").parent.mkdir(parents=True, exist_ok=True)
            (root / "android/api/remote/src/main/java/BadRemote.kt").write_text(
                'suspend fun f() = runCatching { client.get<String>("/x") }.getOrNull()\n',
                encoding="utf-8",
            )
            errs = hg.run_hygiene_gate(root)
            joined = "\n".join(errs)
            for tag in ("hygieneGate[H4]", "hygieneGate[H7]", "hygieneGate[H9]", "hygieneGate[H20]"):
                self.assertIn(tag, joined, f"real run_hygiene_gate missed {tag}: {errs}")


class LiveSchemaContractWiringTests(unittest.TestCase):
    def test_live_repo_schema_and_dto_contracts_green_and_catches_column_drift(self) -> None:
        import json

        contracts = json.loads((REPO_ROOT / "docs" / "specs" / "contracts.json").read_text(encoding="utf-8"))
        errors: list[str] = []
        scg.verify_core_dto_fields(REPO_ROOT, contracts["coreDtoFields"], errors)
        scg.verify_sqlite_column_golden(REPO_ROOT, errors)
        self.assertEqual(errors, [], f"live schema contract failed: {errors}")

        # Negative counterexample: NOT NULL drift on `agent_config.baseline_json` must be flagged
        drift_errs: list[str] = []
        expected = {"agent_config": {"baseline_json": {"type": "TEXT", "notNull": False, "pk": False}}}
        actual = {"agent_config": {"baseline_json": {"type": "TEXT", "notNull": True, "pk": False}}}
        scg._compare_db_columns("Rust(mio.db)", expected, actual, drift_errs)
        self.assertEqual(len(drift_errs), 1)
        self.assertIn("baseline_json", drift_errs[0])


class DevCachePrunerTests(unittest.TestCase):
    def test_prunes_stale_hashes_and_incremental_while_preserving_release(self) -> None:
        import os
        import prune_dev_cache as pdc

        with tempfile.TemporaryDirectory() as tmp:
            target = Path(tmp)
            inc = target / "debug" / "incremental" / "mio_server-old"
            inc.mkdir(parents=True)
            (inc / "dep-graph.bin").write_bytes(b"x" * 2048)

            old_hash = target / "debug" / "build" / "mio-server" / "1111old"
            new_hash = target / "debug" / "build" / "mio-server" / "2222new"
            old_hash.mkdir(parents=True)
            new_hash.mkdir(parents=True)
            (old_hash / "test.exe").write_bytes(b"o" * 4096)
            (new_hash / "test.exe").write_bytes(b"n" * 1024)
            os.utime(old_hash, (1000, 1000))
            os.utime(new_hash, (2000, 2000))

            pdb = target / "debug" / "mio_server_rs.pdb"
            pdb.write_bytes(b"p" * 2048)

            rel = target / "release" / "mio-server-rs.exe"
            rel.parent.mkdir(parents=True)
            rel.write_bytes(b"r" * 4096)

            # Threshold slightly above newest hash (1024 B) so step 1-3 clear bloat without wiping debug/
            res = pdc.prune_dev_cache(
                target_dir=target,
                max_debug_gb=2048 / pdc.BYTES_PER_GB,
                min_free_gb=0.0,
            )
            self.assertTrue(res["triggered"])
            self.assertFalse(inc.exists(), "incremental/ must be wiped")
            self.assertFalse(old_hash.exists(), "stale crate hash dir must be removed")
            self.assertTrue(new_hash.exists(), "newest crate hash dir must be preserved")
            self.assertFalse(pdb.exists(), "stray root .pdb must be removed")
            self.assertTrue(rel.exists(), "release/ binary must never be touched")


class HygieneH10LatestRunCatchingTests(unittest.TestCase):
    def test_h10_blocks_raw_run_catching_inside_map_latest_and_allows_suspend_or_close(self) -> None:
        import hygiene_gate as hg

        bad = """
        fun observe(flow: Flow<Unit>) = flow.mapLatest {
            runCatching { api.fetchRuns() }.getOrDefault(emptyList())
        }
        """
        errs: list[str] = []
        hg._check_latest_run_catching("app/src/main/Test.kt", bad, errs)
        self.assertEqual(len(errs), 1)
        self.assertIn("hygieneGate[H10]", errs[0])

        good = """
        fun observe(flow: Flow<Unit>) = flow.collectLatest {
            val res = runSuspendCatching { api.fetchRuns() }.getOrDefault(emptyList())
            try {
                emit(res)
            } finally {
                runCatching { attached?.close() }
            }
        }
        """
        ok_errs: list[str] = []
        hg._check_latest_run_catching("app/src/main/Test.kt", good, ok_errs)
        self.assertEqual(ok_errs, [])


class HygieneH11ToH13Tests(unittest.TestCase):
    def test_h11_blocks_thread_double_start_and_allows_single_or_explicit_start_false(self) -> None:
        import hygiene_gate as hg

        bad = 'fun destroy() { thread { Runtime.getRuntime().exit(0) }.start() }\n'
        errs: list[str] = []
        hg._check_kotlin_thread_double_start("android/platform/mobile/Bad.kt", bad, errs)
        self.assertEqual(len(errs), 1)
        self.assertIn("hygieneGate[H11]", errs[0])

        good = (
            'fun destroy() { thread(name = "exit") { Runtime.getRuntime().exit(0) } }\n'
            'fun deferred() { thread(start = false) { work() }.start() }\n'
        )
        ok_errs: list[str] = []
        hg._check_kotlin_thread_double_start("android/platform/mobile/Good.kt", good, ok_errs)
        self.assertEqual(ok_errs, [])

    def test_h12_and_h13_block_unbounded_channel_and_bare_windows_shell_in_prod_only(self) -> None:
        import hygiene_gate as hg

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            rs = root / "core" / "platforms" / "demo" / "src" / "lib.rs"
            rs.parent.mkdir(parents=True)
            rs.write_text(
                'fn bad() {\n'
                '    let _ = tokio::sync::mpsc::unbounded_channel::<u8>();\n'
                '    let _ = std::process::Command::new("powershell.exe");\n'
                '    while let Ok(Some(_chunk)) = resp.chunk().await {}\n'
                '    let _ = mio_llm::util::parse_safe_local_media_path("/etc/passwd");\n'
                '}\n'
                '#[cfg(test)]\n'
                'mod tests {\n'
                '    fn ok_in_test() {\n'
                '        let _ = tokio::sync::mpsc::unbounded_channel::<u8>();\n'
                '        let _ = std::process::Command::new("powershell.exe");\n'
                '        while let Ok(Some(_chunk)) = resp.chunk().await {}\n'
                '        let _ = mio_llm::util::parse_safe_local_media_path("/etc/passwd");\n'
                '    }\n'
                '}\n',
                encoding="utf-8",
            )
            errs: list[str] = []
            hg._check_rust_unbounded_channel_and_bare_win_shell(root, errs)
            self.assertEqual(len(errs), 4, f"expected H12 + H13 + H14 + H15 errors, got: {errs}")
            joined = "\n".join(errs)
            self.assertIn("hygieneGate[H12]", joined)
            self.assertIn("hygieneGate[H13]", joined)
            self.assertIn("hygieneGate[H14]", joined)
            self.assertIn("hygieneGate[H15]", joined)

    def test_h16_blocks_main_thread_dns_in_should_override_url_loading_and_allows_lexical_or_intercept(self) -> None:
        import hygiene_gate as hg

        bad = """
        override fun shouldOverrideUrlLoading(v: WebView, req: WebResourceRequest): Boolean {
            val blocked = WebGrabSsrfGuard.checkUrl(req.url.toString())
            return blocked != null
        }
        """
        errs: list[str] = []
        hg._check_webview_override_blocking_dns("android/platform/tools/Bad.kt", bad, errs)
        self.assertEqual(len(errs), 1)
        self.assertIn("hygieneGate[H16]", errs[0])

        good = """
        override fun shouldOverrideUrlLoading(v: WebView, req: WebResourceRequest): Boolean {
            val blocked = WebGrabSsrfGuard.checkUrlLexical(req.url.toString())
            return blocked != null
        }
        override fun shouldInterceptRequest(v: WebView, req: WebResourceRequest): WebResourceResponse? {
            val blocked = WebGrabSsrfGuard.checkUrl(req.url.toString())
            return if (blocked != null) empty403() else null
        }
        """
        ok_errs: list[str] = []
        hg._check_webview_override_blocking_dns("android/platform/tools/Good.kt", good, ok_errs)
        self.assertEqual(ok_errs, [])

    def test_h17_blocks_kotlin_delete_recursively_and_allows_delete_tree_no_follow(self) -> None:
        import hygiene_gate as hg

        bad = "fun clean(dir: File) { dir.deleteRecursively() }\n"
        errs: list[str] = []
        hg._check_kotlin_delete_recursively("android/api/contract/Bad.kt", bad, errs)
        self.assertEqual(len(errs), 1)
        self.assertIn("hygieneGate[H17]", errs[0])

        good = (
            "// 替代 File.deleteRecursively()\n"
            "fun clean(dir: File) { deleteTreeNoFollow(dir) }\n"
        )
        ok_errs: list[str] = []
        hg._check_kotlin_delete_recursively("android/api/contract/Good.kt", good, ok_errs)
        self.assertEqual(ok_errs, [])

    def test_h18_blocks_case_sensitive_env_scheme_git_and_ext_and_allows_primitives(self) -> None:
        import hygiene_gate as hg

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            bad = root / "core/crates/demo/src/bad.rs"
            good = root / "core/crates/demo/src/good.rs"
            bad.parent.mkdir(parents=True)
            bad.write_text(
                'fn f(s: &str, p: &std::path::Path, n: &str) -> bool {\n'
                '    let _a = std::env::var("MIO_FLAG").map(|v| v == "true").unwrap_or(false);\n'
                '    let _b = s.starts_with("https://");\n'
                '    let _c = n == ".git";\n'
                '    p.extension().and_then(|e| e.to_str()) == Some("json")\n'
                '}\n',
                encoding="utf-8",
            )
            good.write_text(
                'fn g(s: &str, p: &std::path::Path, n: &str) -> bool {\n'
                '    let _a = mio_model::parse_env_bool("MIO_FLAG");\n'
                '    let _b = mio_model::has_http_scheme(s);\n'
                '    let _c = mio_model::is_git_dir_name(n);\n'
                '    mio_model::path_has_ext_ignore_ascii_case(p, "json")\n'
                '}\n'
                '#[cfg(test)]\n'
                'mod tests { fn t(s: &str) -> bool { s.starts_with("https://") } }\n',
                encoding="utf-8",
            )
            errs: list[str] = []
            hg._check_rust_case_sensitivity_boundaries(root, errs)
            self.assertEqual(len(errs), 4, f"expected 4 H18 errors, got: {errs}")
            for e in errs:
                self.assertIn("hygieneGate[H18]", e)
                self.assertIn("bad.rs", e)

    def test_h19_blocks_android_xinclude_aware_and_allows_lexical_guard(self) -> None:
        import hygiene_gate as hg

        bad = (
            "val f = DocumentBuilderFactory.newInstance().apply {\n"
            "    isXIncludeAware = false\n"
            "}\n"
        )
        errs: list[str] = []
        hg._check_kotlin_android_xinclude("client/mediaview/Bad.kt", bad, errs)
        self.assertEqual(len(errs), 1)
        self.assertIn("hygieneGate[H19]", errs[0])

        good = (
            "// 禁止调用 setXIncludeAware\n"
            'if (packet.contains("http://www.w3.org/2001/XInclude", ignoreCase = true)) return null\n'
        )
        ok_errs: list[str] = []
        hg._check_kotlin_android_xinclude("client/mediaview/Good.kt", good, ok_errs)
        self.assertEqual(ok_errs, [])


class DocGateModularTests(unittest.TestCase):
    """回归验证 docGate 对根目录断链与 docs/ 顶层目录白名单的拦截。"""

    def test_doc_gate_rejects_broken_readme_link_and_legacy_docs_sprawl(self) -> None:
        import check_docs_and_contracts as cdc

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "AGENTS.md").write_text("# AGENTS\n", encoding="utf-8")
            (root / "CLAUDE.md").write_text("@AGENTS.md\n", encoding="utf-8")
            for rel in ("docs/specs", "docs/adr", "docs/guides"):
                (root / rel).mkdir(parents=True, exist_ok=True)
            for name in ("contracts.json", "provider_catalog.json", "sqlite_columns_golden.json"):
                (root / "docs/specs" / name).write_text("{}\n", encoding="utf-8")
            (root / "docs/guides/ops-and-build.md").write_text("# Ops\n", encoding="utf-8")
            (root / "docs/adr/README.md").write_text("# ADR\n", encoding="utf-8")
            self.assertEqual(cdc.run_doc_gate(root), [])

            # Broken relative link in root README.md must be caught by docGate
            (root / "README.md").write_text("# Mio\n- [Broken](docs/does-not-exist.md)\n", encoding="utf-8")
            readme_errs = cdc.run_doc_gate(root)
            self.assertTrue(
                any("README.md" in e and "does-not-exist.md" in e for e in readme_errs),
                f"expected broken link in README.md to be rejected, got: {readme_errs}",
            )
            (root / "README.md").write_text("# Mio\n- [Ops](docs/guides/ops-and-build.md)\n", encoding="utf-8")
            self.assertEqual(cdc.run_doc_gate(root), [])

            # Legacy docs/architecture/ or docs/tools/ sprawl revival must be blocked
            (root / "docs/architecture").mkdir()
            arch_errs = cdc.run_doc_gate(root)
            self.assertTrue(
                any("architecture" in e for e in arch_errs),
                f"expected legacy docs/architecture/ to be rejected, got: {arch_errs}",
            )


class DimensGateContractTests(unittest.TestCase):
    def test_gradle_wires_dimens_gate_script_and_quality_check(self) -> None:
        gradle_text = (REPO_ROOT / "android" / "build.gradle.kts").read_text(encoding="utf-8")
        self.assertIn('tasks.register<Exec>("dimensGate")', gradle_text)
        self.assertIn('tools/dimens_gate.py', gradle_text)
        self.assertIn('dependsOn("dimensGate")', gradle_text)
        self.assertEqual(dg.CODE_ROOTS, ("android/app", "android/client", "android/feature", "android/platform"))

    def test_dimens_gate_fails_closed_when_code_root_missing(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            errs = dg.run_dimens_gate(Path(tmp))
            for root_rel in dg.CODE_ROOTS:
                self.assertTrue(
                    any(root_rel in e for e in errs),
                    f"dimensGate must fail closed for missing `{root_rel}`, got: {errs}",
                )

    def test_dimens_gate_rejects_local_val_lambdas_literals_and_edge_bypasses(self) -> None:
        bad_cases = {
            "local_val": "fun ui() {\n    val x = 12.dp\n}\n",
            "float_sp": "fun ui() {\n    val s = 14.5f.sp\n}\n",
            "leading_dot": "fun ui() { Box(Modifier.padding(.5.dp)) }\n",
            "underscores": "fun ui() { Box(Modifier.width(1_000.dp)) }\n",
            "parens_pos_neg": "fun ui() { Box(Modifier.offset((12).dp, (-8).dp)) }\n",
            "dp_ctor": "fun ui() { val a = Dp(12f); val b = Dp(value = .5f) }\n",
            "class_body_val": "class Foo {\n    private val leak = 12.dp\n}\n",
            "anon_object_header": "class C(val cb: Any = object : Runnable { override fun run() {} }) {\n    val leak = 12.dp\n}\n",
            "inline_lambda_top_val": "private val Bad = @Composable { Box(Modifier.padding(12.dp)) }\n",
            "raw_4_quotes_then_leak": 'val re = Regex(""""reqId"""")\nfun ui() { Box(Modifier.padding(12.dp)) }\n',
            "template_char_then_leak": 'fun a(s: String) { val t = "${s.trim(\'"\')}"; Box(Modifier.padding(12.dp)) }\n',
            "template_direct_dp": 'fun a() { val t = "${12.dp}" }\n',
            "after_preview_url": '@Preview\n@Composable\nfun P() { Text("https://example.com") }\nfun real() { Box(Modifier.padding(12.dp)) }\n',
            "bodyless_data_object_then_fun": "data object RouteDest : NavKey\n@Composable\nfun RouteScreen() {\n    val leak = 12.dp\n}\n",
            "wrapped_anon_object": "private val cb =\n    object : Runnable {\n        val leak = 12.dp\n    }\n",
            "primary_ctor_val": "data class Bad(\n    val padding: Dp = 12.dp,\n)\n",
            "semicolon_val_then_fun": "private val A = 1; fun bad() = Box(Modifier.padding(12.dp))\n",
            "string_val_then_data_class": 'private const val TAG = "Foo"\n\ndata class Bad(val padding: Dp = 12.dp)\n',
            "raw_string_val_then_class": 'private const val SHIM = """hello\nworld"""\nclass Bad(val padding: Dp = 12.dp)\n',
            "char_val_then_data_class": "private const val SEP = '/'\ndata class Bad(val pad: Dp = 12.dp)\n",
            "string_val_then_var": 'private const val TAG = "Foo"\nvar bad = 12.dp\n',
            "preview_elvis_string_then_fun": '@Preview\n@Composable\nfun P(x: String?) = x ?: "fallback"\nfun real() {\n    val leak = 12.dp\n}\n',
            "semicolon_val_then_class": "private val A = 1; data class Bad(val p: Dp = 12.dp)\n",
            "semicolon_object_then_class": "data object Dest : NavKey; class Bad {\n    val leak = 12.dp\n}\n",
        }
        for name, code in bad_cases.items():
            hits = dg.scan_kotlin_source(code, f"{name}.kt")
            self.assertGreater(len(hits), 0, f"dimensGate 漏放反例 {name}: {code!r}")

    def test_dimens_gate_allows_top_object_companion_previews_zeros_and_strings(self) -> None:
        good_code = '''
package demo

// 12.dp in line comment
/* /* 16.dp in nested block comment */ 20.sp */
private val TopPad = 12.dp
private val WrappedTop =
    // comment before wrapped rhs
    16.dp

object PanelTokens : BaseTokens(
    arg = 1
) {
    private val Width = 240.dp
}

object AllmanTokens
{
    private val Height = 32.dp
}

private data object CombinedTokens {
    private val Width = 12.dp
}

object LambdaSuperTokens : Base(onClick = { }) {
    private val Pad = 12.dp
}

class CompanionLambdaHost {
    companion object : Base(cb = { }) {
        private val Gap = 8.dp
    }
}

class Demo {
    companion object {
        private val Gap = 8.dp
    }

    fun ui(s: String) {
        val zero = 0.dp + 0.0f.dp + Dp(0f)
        val txt = "12.dp and ${s.replace("14.dp", "")} and ${s.split("{")}"
        val raw = """"12.dp" raw"""
    }
}

@Preview
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BlockPreview(onClick: () -> Unit = {}) {
    Box(Modifier.padding(16.dp))
}

@Preview
@Composable
private fun ExprPreview() = Box(
    Modifier.padding(24.dp),
)
'''
        self.assertEqual(dg.scan_kotlin_source(good_code, "Good.kt"), [])

    def test_dimens_gate_passes_on_live_repo(self) -> None:
        self.assertEqual(dg.run_dimens_gate(REPO_ROOT), [])


class StyleSocketGateTests(unittest.TestCase):
    def test_gradle_wires_style_socket_gate_and_quality_check(self) -> None:
        gradle_text = (REPO_ROOT / "android" / "build.gradle.kts").read_text(encoding="utf-8")
        self.assertIn('tasks.register<Exec>("styleSocketGate")', gradle_text)
        self.assertIn("tools/style_socket_gate.py", gradle_text)
        self.assertIn('dependsOn("styleSocketGate")', gradle_text)
        self.assertEqual(
            ssg.CODE_ROOTS,
            ("android/app", "android/feature", "android/client", "android/platform"),
        )
        self.assertIn('tasks.register<Exec>("popoverGate")', gradle_text)
        self.assertIn("tools/popover_gate.py", gradle_text)
        self.assertIn('dependsOn("popoverGate")', gradle_text)

    def test_style_socket_gate_fails_closed_when_code_root_missing(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            errs = ssg.run_style_socket_gate(Path(tmp))
            for root_rel in ssg.CODE_ROOTS:
                self.assertTrue(
                    any(root_rel in e for e in errs),
                    f"styleSocketGate must fail closed for missing `{root_rel}`, got: {errs}",
                )

    def test_rejects_raw_m3_controls_style_leaks_and_surface_bypass(self) -> None:
        bad_m3 = """
package demo
import androidx.compose.material3.*

@Composable
fun BadScreen() {
    Switch(checked = true, onCheckedChange = {})
    FilterChip(selected = false, onClick = {}, label = {})
    Slider(value = 0.5f, onValueChange = {})
    AlertDialog(onDismissRequest = {}, confirmButton = {})
    ModalBottomSheet(onDismissRequest = {}) {}
    Card {}
    Button(onClick = {}) {}
    OutlinedButton(onClick = {}) {}
    FilledTonalButton(onClick = {}) {}
    OutlinedTextField(value = "", onValueChange = {})
}
"""
        hits_m3 = ssg.scan_kotlin_source(bad_m3, "feature/demo/BadScreen.kt")
        self.assertEqual(len(hits_m3), 10, f"expected 10 S1 hits, got: {hits_m3}")

        bad_alias_and_fq = """
package demo
import androidx.compose.material3.Switch as RawSwitch
@Composable
fun BadAlias() {
    RawSwitch(checked = true, onCheckedChange = {})
    androidx.compose.material3.Button(onClick = {}) {}
}
"""
        hits_alias = ssg.scan_kotlin_source(bad_alias_and_fq, "feature/demo/BadAlias.kt")
        self.assertEqual(len(hits_alias), 2, f"expected 2 aliased/fq S1 hits, got: {hits_alias}")

        bad_leaks = """
package demo
fun bad(kitId: String, engine: Any, kind: Any) {
    val a = kitId == MioStyleKits.ID_NEUMORPHISM
    val b = kitId == MioStyleKits.ID_LIQUID_GLASS
    val c = engine.isMonolith || engine.isLiquidGlass || engine.isGlass
    val d = kind == SurfaceBaseKind.Monolith || kind == SurfaceBaseKind.Glass
    val e = solidStyle(SchemeColorSlot.SurfaceBright)
    val f = solidStyle(SchemeColorSlot.TertiaryContainer)
    val g = kitId == MioStyleKits.ID_M3E
    val h = kitId == EffectSettings.M3E_STYLE_KIT_ID
    val i = kind == SurfaceBaseKind.Tonal
    val j = kitId == SurfacePackRecipes.ID_TONAL
    val k = kitId == MioStyleKits.ID_ORIGINAL
}
"""
        hits_leaks = ssg.scan_kotlin_source(bad_leaks, "feature/demo/BadLeaks.kt")
        self.assertEqual(len(hits_leaks), 14, f"expected 14 S2+S3 hits, got: {hits_leaks}")

        bad_clip_order = """
package demo
@Composable
fun BadClipOrder(shape: Any, style: Any, shapes: Any, corner: Any) {
    Box(Modifier.clip(shape).surface(style, shape))
    Box(
        Modifier
            .clip(shapes.shapeFor(corner))
            .surface(style, shapes.shapeFor(corner))
    )
    Box(
        Modifier
            .clip(shape)
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .surface(style, shape)
    )
    Box(
        Modifier
            .clip(shape)
            .graphicsLayer(alpha = 0.9f)
            .surface(style, shape)
    )
    Box(
        Modifier
            .clip(shape)
            .surface(style, shape.withoutOuterShadows())
    )
}
"""
        hits_clip = ssg.scan_kotlin_source(bad_clip_order, "feature/demo/BadClipOrder.kt")
        self.assertEqual(len(hits_clip), 5, f"expected 5 S4 hits, got: {hits_clip}")
        for hit in hits_clip:
            self.assertIn("S4 clip-before-surface", hit)

    def test_allows_socketed_mio_controls_non_m3_views_comments_and_previews(self) -> None:
        good_compose = """
package demo
import androidx.compose.material3.Text

// Switch(checked = true) and ID_NEUMORPHISM in comment are ignored
@Composable
fun GoodScreen() {
    val msg = "ID_NEUMORPHISM Button( Switch("
    MioSwitch(checked = true, onCheckedChange = {})
    MioChip(selected = true, onClick = {}, label = { Text(msg) })
    MioSlider(value = 0.5f, onValueChange = {})
    MioButton(onClick = {}) { Text("ok") }
    MioOutlinedButton(onClick = {}) { Text("ok") }
    MioTonalButton(onClick = {}) { Text("ok") }
    MioAlertDialog(onDismissRequest = {}, confirmButton = {})
    MioModalBottomSheet(onDismissRequest = {}) {}
    EntityCard {}
    EditorTextField(value = "", onValueChange = {})
    val s = LocalSurfaceEngine.current.surface(SurfaceSlot.Card)
    Box(Modifier.surface(s, shape).clip(shape))
    Box(
        Modifier
            .surfaceOuterShadows(s, shape)
            .clip(shape)
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .surface(s.withoutOuterShadows(), shape)
    )
}

@Preview
@Composable
private fun GoodPreview() {
    val id = MioStyleKits.ID_CLASSIC
    Text(id)
}
"""
        self.assertEqual(ssg.scan_kotlin_source(good_compose, "feature/demo/GoodScreen.kt"), [])

        non_m3_view = """
package demo
import android.widget.Button
import androidx.compose.material3.Text
enum class ElementKind(val label: String) {
    Button("btn"),
}
fun createNativeView(ctx: Any) {
    val b = Button(ctx)
}
"""
        self.assertEqual(ssg.scan_kotlin_source(non_m3_view, "app/Native.kt"), [])

    @staticmethod
    def _write(root: Path, rel: str, content: str) -> Path:
        p = root / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(content, encoding="utf-8", newline="\n")
        return p

    def _make_synthetic_android_repo(self, root: Path) -> Path:
        self._write(root, "android/app/src/main/java/demo/AppEntry.kt", "package demo\nfun appEntry() = Unit\n")
        self._write(root, "android/feature/chat/src/main/java/demo/Chat.kt", "package demo\nfun chat() = Unit\n")
        self._write(root, "android/feature/tools/src/main/java/demo/Tools.kt", "package demo\nfun tools() = Unit\n")
        self._write(
            root,
            "android/feature/settings/src/main/java/com/mine/mio/feature/settings/Settings.kt",
            "package com.mine.mio.feature.settings\nfun settings() = Unit\n",
        )
        self._write(root, "android/client/contentui/src/main/java/demo/Content.kt", "package demo\nfun content() = Unit\n")
        self._write(root, "android/platform/browser/src/main/java/demo/Host.kt", "package demo\nfun host() = Unit\n")
        self._write(
            root,
            "android/client/color/src/main/java/com/mine/mio/core/color/AndroidColorCatalogFacade.kt",
            "package com.mine.mio.core.color\n"
            "import com.mine.mio.core.designsystem.theme.ColorCatalogFacade\n"
            "class AndroidColorCatalogFacade : ColorCatalogFacade\n",
        )
        self._write(
            root,
            "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/MioBtn.kt",
            "package com.mine.mio.core.designsystem.component\n"
            "import androidx.compose.material3.Button\n"
            "import androidx.compose.material3.OutlinedTextField\n"
            "import androidx.compose.material3.Scaffold\n"
            "import androidx.compose.ui.window.Dialog\n"
            "@Composable fun MioBtn() {\n"
            "    val s = LocalSurfaceEngine.current.surface(SurfaceSlot.Card)\n"
            "    Button(onClick = {}) {}\n"
            "    OutlinedTextField(value = \"\", onValueChange = {})\n"
            "    Scaffold {}\n"
            "    Dialog(onDismissRequest = {}) {}\n"
            "}\n",
        )
        self._write(
            root,
            "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/GlassStyle.kt",
            "package com.mine.mio.core.designsystem.theme\n"
            "@Composable fun glassBorderColor() = MaterialTheme.styleColors.colorScheme.outlineVariant\n",
        )
        self._write(
            root,
            "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/SurfaceSemanticHelpers.kt",
            "package com.mine.mio.core.designsystem.theme.style\n"
            "fun pageCanvasSurface(color: Any): SurfaceStyle = SurfaceStyle(fill = SurfaceFill.Solid(color))\n",
        )
        self._write(
            root,
            "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/StylePackRegistry.kt",
            "package com.mine.mio.core.designsystem.theme.style\n"
            "object StylePackRegistry {\n"
            "    val isInitialized: Boolean = true\n"
            "}\n",
        )
        self._write(
            root,
            "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/MioStyleKit.kt",
            "package com.mine.mio.core.designsystem.theme.style\n"
            "object MioStyleKits {\n"
            "    val primaryPackId: String get() = StylePackRegistry.primaryPackId\n"
            "}\n",
        )
        self._write(
            root,
            "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/MioPageChromeRenderer.kt",
            "package com.mine.mio.core.designsystem.theme.style\n"
            "interface MioPageChromeRenderer {\n"
            "    @Composable\n"
            "    fun HomeBottomBar(\n"
            "        tabs: List<Any>,\n"
            "        defaultContent: @Composable () -> Unit = {},\n"
            "    )\n"
            "}\n",
        )
        self._write(
            root,
            "android/client/designsystem/src/debug/java/com/mine/mio/core/designsystem/theme/style/IdePreviewStyleFixture.kt",
            "package com.mine.mio.core.designsystem.theme.style\n"
            "internal object IdePreviewStyleFixture {\n"
            "    fun resolveBaseColorInput(isDark: Boolean, inspectionMode: Boolean): Any {\n"
            "        check(inspectionMode)\n"
            "        return Unit\n"
            "    }\n"
            "    fun previewStylePack(inspectionMode: Boolean): Any {\n"
            "        check(inspectionMode)\n"
            "        return Unit\n"
            "    }\n"
            "}\n",
        )
        self._write(
            root,
            "android/client/designsystem/src/release/java/com/mine/mio/core/designsystem/theme/style/IdePreviewStyleFixture.kt",
            "package com.mine.mio.core.designsystem.theme.style\n"
            "internal object IdePreviewStyleFixture {\n"
            "    fun resolveBaseColorInput(isDark: Boolean, inspectionMode: Boolean): Nothing =\n"
            "        throw IllegalStateException(\"stripped\")\n"
            "    fun previewStylePack(inspectionMode: Boolean): Nothing =\n"
            "        throw IllegalStateException(\"stripped\")\n"
            "}\n",
        )
        self._write(
            root,
            "android/client/stylepacks/src/main/java/com/mine/mio/core/designsystem/theme/style/packs/original/MioOriginalPack.kt",
            "package com.mine.mio.core.designsystem.theme.style.packs.original\nobject MioOriginalPack\n",
        )
        self._write(
            root,
            "android/client/stylepacks/src/debug/java/com/mine/mio/core/designsystem/theme/style/packs/debug/DebugStylePackController.kt",
            "package com.mine.mio.core.designsystem.theme.style.packs.debug\n"
            "object DebugStylePackController { override val isAvailable: Boolean = true }\n",
        )
        self._write(
            root,
            "android/client/stylepacks/src/release/java/com/mine/mio/core/designsystem/theme/style/packs/debug/ReleaseDevStylePackController.kt",
            "package com.mine.mio.core.designsystem.theme.style.packs.debug\n"
            "object ReleaseDevStylePackController {\n"
            "    override val isAvailable: Boolean = false\n"
            "    override fun setEnabled(enable: Boolean) = Unit\n"
            "}\n"
            "fun createDevStylePackController() = ReleaseDevStylePackController\n",
        )
        return root

    def test_s1_extended_blocks_12_new_m3_controls_and_allows_android_view_surface(self) -> None:
        bad_ext = """
package demo
import androidx.compose.material3.*

@Composable
fun BadExtended() {
    TextButton(onClick = {}) {}
    IconButton(onClick = {}) {}
    FilledTonalIconButton(onClick = {}) {}
    OutlinedIconButton(onClick = {}) {}
    Surface {}
    HorizontalDivider()
    CircularProgressIndicator()
    LinearProgressIndicator()
    ContainedLoadingIndicator()
    Checkbox(checked = true, onCheckedChange = {})
    RadioButton(selected = true, onClick = {})
    TextField(value = "", onValueChange = {})
}
"""
        hits = ssg.scan_kotlin_source(bad_ext, "android/feature/chat/src/main/java/BadExtended.kt")
        self.assertEqual(len(hits), 12, f"expected 12 S1-extended hits, got: {hits}")
        for h in hits:
            self.assertIn("S1", h)

        bad_alias_fq = """
package demo
import androidx.compose.material3.Surface as M3Surface
@Composable
fun BadAliasFq() {
    M3Surface {}
    androidx.compose.material3.Checkbox(checked = false, onCheckedChange = {})
}
"""
        hits_af = ssg.scan_kotlin_source(bad_alias_fq, "android/feature/chat/src/main/java/BadAliasFq.kt")
        self.assertEqual(len(hits_af), 2, f"expected 2 aliased/fq S1-extended hits, got: {hits_af}")

        native_surface_only = """
package demo
import android.view.Surface
fun prepare(texture: Any) {
    val s = Surface(texture)
}
"""
        self.assertEqual(
            ssg.scan_kotlin_source(native_surface_only, "android/feature/chat/src/main/java/MotionPhotoTextureView.kt"),
            [],
        )

        shadowed_surface = """
package demo
import androidx.compose.material3.*
import android.view.Surface
fun prepare(texture: Any) {
    val s = Surface(texture)
}
"""
        self.assertEqual(
            ssg.scan_kotlin_source(shadowed_surface, "android/feature/chat/src/main/java/ShadowedSurface.kt"),
            [],
        )

    def test_s2_blocks_glass_nav_primitives_bubble_slots_pseudo_enums_and_onprimary_badge(self) -> None:
        bad_s2 = """
package demo
@Composable
fun BadS2(engine: Any, m: Any) {
    val a = CanvasThemeMode.Glass
    val b = ControlSkin.Flat
    val c = GroupCardVariant.Split
    val d = MioControlTheme.Default
    val e = Modifier.liquidGlassNavBar()
    val f = Modifier.liquidGlassInteractiveLens()
    val g = Modifier.liquidGlassTouchGlow()
    val h = rememberGlassLensLift({ 0f }, 0f)
    val i = engine.navUsesChromaticLens
    val j = engine.surface(SurfaceSlot.UserBubble)
    val k = engine.surface(SurfaceSlot.AssistantBubble)
    val l = engine.badgeContentColor(MaterialTheme.colorScheme.onPrimary)
    val n = engine.badgeContentColor(
        MaterialTheme.colorScheme.onPrimary,
    )
}
"""
        hits = ssg.scan_kotlin_source(bad_s2, "android/feature/chat/src/main/java/BadS2.kt")
        self.assertEqual(len(hits), 13, f"expected 13 S2 hits, got: {hits}")
        for h in hits:
            self.assertIn("S2 style-leak", h)

        good_badge = """
package demo
@Composable
fun GoodBadge(engine: Any) {
    val ok1 = engine.badgeContentColor(MaterialTheme.colorScheme.onPrimaryContainer)
    val ok2 = engine.surface(SurfaceSlot.Card)
}
"""
        self.assertEqual(ssg.scan_kotlin_source(good_badge, "android/feature/chat/src/main/java/GoodBadge.kt"), [])

    def test_s4_enforces_clip_before_surface_in_designsystem_component_and_packs_debug(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = self._make_synthetic_android_repo(Path(tmp))
            self.assertEqual(ssg.run_style_socket_gate(root), [])

            self._write(
                root,
                "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/BadComp.kt",
                "package com.mine.mio.core.designsystem.component\n"
                "@Composable fun BadComp(shape: Any, style: Any) { Box(Modifier.clip(shape).surface(style, shape)) }\n",
            )
            self._write(
                root,
                "android/client/stylepacks/src/main/java/com/mine/mio/core/designsystem/theme/style/packs/original/BadPack.kt",
                "package com.mine.mio.core.designsystem.theme.style.packs.original\n"
                "@Composable fun BadPack(shape: Any, style: Any) { Box(Modifier.clip(shape).surface(style, shape)) }\n",
            )
            self._write(
                root,
                "android/client/stylepacks/src/debug/java/com/mine/mio/core/designsystem/theme/style/packs/debug/BadDebugPack.kt",
                "package com.mine.mio.core.designsystem.theme.style.packs.debug\n"
                "@Composable fun BadDebugPack(shape: Any, style: Any) { Box(Modifier.clip(shape).surface(style, shape)) }\n",
            )
            errs = ssg.run_style_socket_gate(root)
            s4_errs = [e for e in errs if "S4 clip-before-surface" in e]
            self.assertEqual(len(s4_errs), 3, f"expected 3 S4 hits in component/packs/debug, got: {errs}")
            self.assertTrue(any("BadComp.kt" in e for e in s4_errs))
            self.assertTrue(any("BadPack.kt" in e for e in s4_errs))
            self.assertTrue(any("BadDebugPack.kt" in e for e in s4_errs))

    def test_s5_enforces_style_core_purity_and_bans_composable_interface_default_bodies(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = self._make_synthetic_android_repo(Path(tmp))
            self.assertEqual(ssg.run_style_socket_gate(root), [])

            # Concrete style ID, string literal ID, concrete pack, private palette, pseudo-capability enums in style core
            self._write(
                root,
                "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/BadCore.kt",
                "package com.mine.mio.core.designsystem.theme.style\n"
                "import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPack\n"
                "enum class SurfaceBaseKind { Clean }\n"
                "enum class CanvasThemeMode { Glass }\n"
                "enum class ControlSkin { Flat }\n"
                "enum class GroupCardVariant { Split }\n"
                "enum class MioControlTheme { Default }\n"
                "val leakedConst = MioStyleKits.ID_M3E\n"
                'val leakedLit = "mio_neumorphism"\n'
                "val leakedPalette = rememberMonolithColors()\n",
            )
            errs = ssg.run_style_socket_gate(root)
            s5_errs = [e for e in errs if "[S5" in e]
            for expected_tok in (
                "packs.liquidglass",
                "LiquidGlassPack",
                "SurfaceBaseKind",
                "CanvasThemeMode",
                "ControlSkin",
                "GroupCardVariant",
                "MioControlTheme",
                "ID_M3E",
                '"mio_neumorphism"',
                "rememberMonolithColors",
            ):
                self.assertTrue(
                    any(expected_tok in e for e in s5_errs),
                    f"missing expected S5 hit `{expected_tok}` in: {s5_errs}",
                )

            # Clean BadCore, then verify MioStyleKit.kt forbids BOTH importing concrete packs and string ID literals
            (root / "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/BadCore.kt").unlink()
            kit_path = root / "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/MioStyleKit.kt"
            orig_kit = kit_path.read_text(encoding="utf-8")
            kit_path.write_text(
                "import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack\n" + orig_kit,
                encoding="utf-8",
                newline="\n",
            )
            errs_kit_imp = ssg.run_style_socket_gate(root)
            self.assertTrue(
                any("[S5" in e and "MioStyleKit.kt" in e and "MioOriginalPack" in e for e in errs_kit_imp),
                f"MioStyleKit.kt must reject concrete pack import, got: {errs_kit_imp}",
            )
            kit_path.write_text(orig_kit + 'val bad = "mio_m3e"\n', encoding="utf-8", newline="\n")
            errs_kit = ssg.run_style_socket_gate(root)
            self.assertTrue(
                any("[S5" in e and "MioStyleKit.kt" in e and '"mio_m3e"' in e for e in errs_kit),
                f"got: {errs_kit}",
            )
            kit_path.write_text(orig_kit, encoding="utf-8", newline="\n")

            # Verify StylePackRegistry.kt cannot revive pseudo-capability enums
            reg_path = root / "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/StylePackRegistry.kt"
            orig_reg = reg_path.read_text(encoding="utf-8")
            reg_path.write_text(orig_reg + "enum class CanvasThemeMode { Clean }\n", encoding="utf-8", newline="\n")
            errs_reg = ssg.run_style_socket_gate(root)
            self.assertTrue(any("[S5" in e and "StylePackRegistry.kt" in e for e in errs_reg), f"got: {errs_reg}")
            reg_path.write_text(orig_reg, encoding="utf-8", newline="\n")

            # Verify Mio*Renderer.kt interface default @Composable block body & expression body are both rejected
            chrome_path = root / "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/MioPageChromeRenderer.kt"
            chrome_path.write_text(
                "package com.mine.mio.core.designsystem.theme.style\n"
                "interface MioPageChromeRenderer {\n"
                "    @Composable\n"
                "    fun HomeBottomBar(defaultContent: @Composable () -> Unit = {}) {\n"
                "        defaultContent()\n"
                "    }\n"
                "    @Composable\n"
                "    fun ExtraSlot(): Unit = Unit\n"
                "}\n",
                encoding="utf-8",
                newline="\n",
            )
            errs_iface = ssg.run_style_socket_gate(root)
            iface_s5 = [e for e in errs_iface if "[S5" in e and "MioPageChromeRenderer.kt" in e]
            self.assertEqual(len(iface_s5), 2, f"expected 2 S5 default-body hits, got: {errs_iface}")

    def test_s6_enforces_visual_primitives_and_honors_legitimate_exemptions(self) -> None:
        bad_s6 = """
package demo
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.ui.text.font.FontFamily

@Composable
fun BadS6(show: Boolean) {
    val s1 = CircleShape
    val s2 = RoundedCornerShape(12)
    val m1 = tween<Float>(300)
    val m2 = spring<Float>(0.8f)
    val m3 = androidx.compose.animation.core.tween<Float>(200)
    val m4 = StyleMotionTokens().tweenSpec<Float>(100)
    val m5 = StyleMotionTokens().springSpec<Float>()
    val m6 = StyleMotionTokens(MotionParadigm.Smooth).tweenSpec<Float>(100)
    val i1 = AppIcons.Check
    val f1 = FontFamily.Monospace
    val f2 = FontFamily.SansSerif
    val f3 = FontFamily.Serif
    val f4 = FontFamily.Default
    AnimatedVisibility(visible = show) {}
    AnimatedVisibility(visible = show, enter = fadeIn()) {}
    AnimatedVisibility(visible = show, enter = fadeIn(), exit = fadeOut()) {}
    AnimatedVisibility(visible = show, enter = fadeIn(mioTween()) + scaleIn(), exit = fadeOut(mioTween())) {}
    AnimatedVisibility(visible = show, enter = expandVertically() + fadeIn(mioTween()), exit = shrinkVertically() + fadeOut(mioTween())) {}
    AnimatedVisibility(visible = show, enter = slideInVertically { it / 2 }, exit = ExitTransition.None) {}
}
"""
        hits = ssg.scan_kotlin_source(bad_s6, "android/feature/chat/src/main/java/BadS6.kt")
        self.assertEqual(sum("[S6 s6_shapes]" in h for h in hits), 2, f"hits={hits}")
        self.assertEqual(sum("[S6 s6_motion]" in h for h in hits), 6, f"hits={hits}")
        self.assertEqual(sum("[S6 s6_icons]" in h for h in hits), 1, f"hits={hits}")
        self.assertEqual(sum("[S6 s6_fonts]" in h for h in hits), 4, f"hits={hits}")
        self.assertEqual(sum("[S6 s6_animated_visibility]" in h for h in hits), 6, f"hits={hits}")

        good_s6 = """
package demo
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.infiniteRepeatable
import com.example.math.tween as mathTween
import com.example.physics.spring as physicsSpring

@Composable
fun GoodS6(token: Any, show: Boolean, motion: StyleMotionTokens) {
    Modifier.clip(CircleShape) // geometric-primitive: circular swatch
    // geometric-primitive: circular canvas badge
    Modifier.clip(CircleShape)
    // geometric-primitive: chamfered mask
    val chamfer = CutCornerShape(4)
    if (token is RoundedCornerShape || token !is RoundedCornerShape || token is CutCornerShape) {
        val casted = token as? RoundedCornerShape
        val castedAbs = token as? AbsoluteRoundedCornerShape
    }
    val loop1 = infiniteRepeatable<Float>(animation = tween(2000), repeatMode = RepeatMode.Reverse)
    val loop2 = infiniteRepeatable(animation = spring())
    val m1 = mioTween<Float>(200)
    val m2 = mioSpring<Float>()
    val m3 = motion.tweenSpec<Float>(200)
    val icon = LocalMioIconPack.current.resolve(MioIconKey.Check)
    val font = MaterialTheme.mioCodeFontFamily
    AnimatedVisibility(visible = show, enter = fadeIn(mioTween()), exit = fadeOut(mioTween())) {}
    AnimatedVisibility(visible = show, enter = EnterTransition.None, exit = ExitTransition.None) {}
    AnimatedVisibility(
        visible = show,
        enter = fadeIn(animationSpec = mioTween(200)) + slideInVertically(mioTween(200)) { it / 2 },
        exit = fadeOut(animationSpec = mioTween(200)) + slideOutVertically(mioTween(200)) { it / 2 },
    ) {}
}

@Preview
@Composable
private fun PreviewExempt() {
    val s = CircleShape
    val r = RoundedCornerShape(8)
    val m = tween<Float>(100)
    val i = AppIcons.Check
    val f = FontFamily.Monospace
    AnimatedVisibility(visible = true) {}
}
"""
        self.assertEqual(ssg.scan_kotlin_source(good_s6, "android/feature/chat/src/main/java/GoodS6.kt"), [])

        # Component module enforces S6 (without flagging legitimate M3 wrappers or solidStyle)
        with tempfile.TemporaryDirectory() as tmp:
            root = self._make_synthetic_android_repo(Path(tmp))
            self.assertEqual(ssg.run_style_socket_gate(root), [])
            self._write(
                root,
                "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/BadCompS6.kt",
                "package com.mine.mio.core.designsystem.component\n"
                "@Composable fun BadCompS6() {\n"
                "    val s = CircleShape\n"
                "    val m = StyleMotionTokens().springSpec<Float>()\n"
                "}\n",
            )
            errs = ssg.run_style_socket_gate(root)
            self.assertEqual(sum("[S6 s6_shapes]" in e for e in errs), 1, f"errs={errs}")
            self.assertEqual(sum("[S6 s6_motion]" in e for e in errs), 1, f"errs={errs}")

    def test_s7_and_s7b_enforce_release_zero_byte_isolation_and_variant_test_safety(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = self._make_synthetic_android_repo(Path(tmp))
            # Allowed: src/main references DevStylePackController contract, src/testDebug references DevBrutalist/DevEink
            self._write(
                root,
                "android/feature/settings/src/main/java/demo/DebugToggle.kt",
                "package demo\n"
                "import com.mine.mio.core.designsystem.theme.style.DevStylePackController\n"
                "fun isAvail(c: DevStylePackController) = c.isAvailable\n",
            )
            self._write(
                root,
                "android/client/designsystem/src/testDebug/java/demo/TouchstoneTest.kt",
                "package demo\n"
                "import com.mine.mio.core.designsystem.theme.style.packs.debug.DevBrutalistPack\n"
                "val p = DevBrutalistPack\n",
            )
            self.assertEqual(ssg.run_style_socket_gate(root), [])

            # 1) src/main referencing dev_brutalist / DevEink / packs.debug.Dev* -> blocked
            bad_main = self._write(
                root,
                "android/feature/settings/src/main/java/demo/LeakMain.kt",
                'package demo\nval a = "dev_brutalist"\nval b = DevEinkPack\n',
            )
            errs = ssg.run_style_socket_gate(root)
            self.assertTrue(any("[S7" in e and "LeakMain.kt" in e for e in errs), f"errs={errs}")
            bad_main.unlink()

            # 2) src/release referencing dev_eink -> blocked
            bad_rel = self._write(
                root,
                "android/app/src/release/java/demo/LeakRel.kt",
                'package demo\nval x = "dev_eink"\n',
            )
            errs = ssg.run_style_socket_gate(root)
            self.assertTrue(any("[S7" in e and "LeakRel.kt" in e for e in errs), f"errs={errs}")
            bad_rel.unlink()

            # 3) Tampered Release stub (isAvailable = true or StylePackRegistry.register) -> blocked
            stub_path = root / "android/client/stylepacks/src/release/java/com/mine/mio/core/designsystem/theme/style/packs/debug/ReleaseDevStylePackController.kt"
            orig_stub = stub_path.read_text(encoding="utf-8")
            stub_path.write_text(
                "package com.mine.mio.core.designsystem.theme.style.packs.debug\n"
                "object ReleaseDevStylePackController {\n"
                "    override val isAvailable: Boolean = true\n"
                "    override fun setEnabled(enable: Boolean) { StylePackRegistry.register(x) }\n"
                "}\n",
                encoding="utf-8",
                newline="\n",
            )
            errs = ssg.run_style_socket_gate(root)
            self.assertGreaterEqual(sum("[S7" in e for e in errs), 2, f"errs={errs}")

            # 4) Missing Release stub -> blocked
            stub_path.unlink()
            errs = ssg.run_style_socket_gate(root)
            self.assertTrue(any("[S7" in e and "ReleaseDevStylePackController.kt" in e for e in errs), f"errs={errs}")
            stub_path.write_text(orig_stub, encoding="utf-8", newline="\n")

            # 5) Stray file in designsystem/src/debug/ or stylepacks/src/debug/ outside allowed paths -> blocked
            stray_dbg = self._write(
                root,
                "android/client/designsystem/src/debug/java/com/mine/mio/core/designsystem/theme/style/ShadowCore.kt",
                "package com.mine.mio.core.designsystem.theme.style\nobject ShadowCore\n",
            )
            errs = ssg.run_style_socket_gate(root)
            self.assertTrue(any("[S7" in e and "ShadowCore.kt" in e for e in errs), f"errs={errs}")
            stray_dbg.unlink()

            stray_sp_dbg = self._write(
                root,
                "android/client/stylepacks/src/debug/java/com/mine/mio/core/designsystem/theme/style/ShadowPack.kt",
                "package com.mine.mio.core.designsystem.theme.style\nobject ShadowPack\n",
            )
            errs = ssg.run_style_socket_gate(root)
            self.assertTrue(any("[S7" in e and "ShadowPack.kt" in e for e in errs), f"errs={errs}")
            stray_sp_dbg.unlink()

            # 6) Shared src/test/ referencing DevBrutalist -> blocked (S7b)
            bad_shared_test = self._write(
                root,
                "android/feature/settings/src/test/java/demo/BadSharedTest.kt",
                "package demo\nval x = DevBrutalistPack\n",
            )
            errs = ssg.run_style_socket_gate(root)
            self.assertTrue(any("[S7b" in e and "BadSharedTest.kt" in e for e in errs), f"errs={errs}")
            bad_shared_test.unlink()
            self.assertEqual(ssg.run_style_socket_gate(root), [])

    def test_t19_zero_baseline_enforces_all_modules_and_rejects_resurrected_baseline_file(self) -> None:
        # Live repo must have physically deleted tools/style_socket_baseline.json
        self.assertFalse(
            (REPO_ROOT / "tools/style_socket_baseline.json").exists(),
            "tools/style_socket_baseline.json must be physically deleted",
        )
        with tempfile.TemporaryDirectory() as tmp:
            root = self._make_synthetic_android_repo(Path(tmp))
            self.assertEqual(ssg.run_style_socket_gate(root), [])

            # 1) Non-main-path module (android/feature/tools) with ANY single violation fails immediately (zero baseline exemption)
            tools_kt = root / "android/feature/tools/src/main/java/demo/Tools.kt"
            cases = [
                (
                    "s1-surface",
                    "package demo\nimport androidx.compose.material3.Surface\n@Composable fun T() { Surface {} }\n",
                    "[S1 raw-m3]",
                ),
                (
                    "s1-scaffold",
                    "package demo\nimport androidx.compose.material3.Scaffold\n@Composable fun T() { Scaffold {} }\n",
                    "[S1 raw-m3]",
                ),
                (
                    "s1-dialog",
                    "package demo\nimport androidx.compose.ui.window.Dialog\n@Composable fun T() { Dialog(onDismissRequest = {}) {} }\n",
                    "[S1 raw-dialog]",
                ),
                (
                    "s6-shape",
                    "package demo\n@Composable fun T() { val s = CircleShape }\n",
                    "[S6 s6_shapes]",
                ),
                (
                    "s6-icon",
                    "package demo\n@Composable fun T() { val i = AppIcons.Check }\n",
                    "[S6 s6_icons]",
                ),
                (
                    "s6-font",
                    "package demo\n@Composable fun T() { val f = FontFamily.Monospace }\n",
                    "[S6 s6_fonts]",
                ),
                (
                    "s6-motion",
                    "package demo\n@Composable fun T() { val m = tween<Float>(200) }\n",
                    "[S6 s6_motion]",
                ),
                (
                    "s6-av",
                    "package demo\n@Composable fun T() { AnimatedVisibility(visible = true) {} }\n",
                    "[S6 s6_animated_visibility]",
                ),
            ]
            for label, src, expected_tag in cases:
                tools_kt.write_text(src, encoding="utf-8", newline="\n")
                errs = ssg.run_style_socket_gate(root)
                self.assertTrue(
                    any(expected_tag in e and "Tools.kt" in e for e in errs),
                    f"non-main-path case `{label}` must fail with {expected_tag}, got: {errs}",
                )
            tools_kt.write_text("package demo\nfun tools() = Unit\n", encoding="utf-8", newline="\n")
            self.assertEqual(ssg.run_style_socket_gate(root), [])

            # 2) Resurrected tools/style_socket_baseline.json must Fail-Closed even when all sources are clean
            baseline_path = root / "tools/style_socket_baseline.json"
            self._write(root, "tools/style_socket_baseline.json", '{"version": 1, "modules": {}}\n')
            errs = ssg.run_style_socket_gate(root)
            self.assertTrue(
                any("style_socket_baseline.json" in e for e in errs),
                f"resurrected baseline must Fail-Closed, got: {errs}",
            )
            baseline_path.unlink()
            self.assertEqual(ssg.run_style_socket_gate(root), [])

    def test_t19_component_enforces_s2_s3_s4_s6_while_allowing_m3_wrappers(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = self._make_synthetic_android_repo(Path(tmp))
            # MioBtn.kt legitimately wraps Button, OutlinedTextField, Scaffold, Dialog -> PASS
            self.assertEqual(ssg.run_style_socket_gate(root), [])

            # S2 & S3 leaks inside designsystem/component/ MUST fail closed
            self._write(
                root,
                "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/BadCompLeaks.kt",
                "package com.mine.mio.core.designsystem.component\n"
                "import androidx.compose.material3.OutlinedTextField\n"
                "import androidx.compose.material3.Scaffold\n"
                "import androidx.compose.material3.DropdownMenu\n"
                "@Composable fun BadCompLeaks(engine: Any, c: Any) {\n"
                "    val g = engine.isGlass\n"
                "    val nav = Modifier.liquidGlassNavBar()\n"
                "    val legacy = solidStyle(c)\n"
                "    val bypass = SurfaceStyle(SurfaceFill.Solid(c))\n"
                "    OutlinedTextField(value = \"\", onValueChange = {})\n"
                "    Scaffold {}\n"
                "    DropdownMenu(expanded = false, onDismissRequest = {}) {}\n"
                "}\n",
            )
            errs = ssg.run_style_socket_gate(root)
            self.assertEqual(sum("[S2 style-leak]" in e for e in errs), 2, f"expected .isGlass + liquidGlassNavBar caught, got: {errs}")
            self.assertEqual(sum("[S3 surface-bypass]" in e for e in errs), 2, f"expected solidStyle + SurfaceStyle(SurfaceFill.Solid) caught, got: {errs}")
            self.assertFalse(any("[S1" in e for e in errs), f"M3 wrappers inside designsystem/component must be allowed: {errs}")

    def test_t19_s1_blocks_new_m3_primitives_and_ui_window_dialog_while_allowing_material_shapes(self) -> None:
        bad_new_m3 = """
package demo
import androidx.compose.material3.*

@Composable
fun BadNewM3() {
    FilledIconButton(onClick = {}) {}
    FilledTonalIconButton(onClick = {}) {}
    OutlinedIconButton(onClick = {}) {}
    Scaffold {}
    TopAppBar(title = {})
    CenterAlignedTopAppBar(title = {})
    MediumTopAppBar(title = {})
    LargeTopAppBar(title = {})
    DropdownMenu(expanded = false, onDismissRequest = {}) {}
    DropdownMenuItem(text = {}, onClick = {})
    ExposedDropdownMenuBox(expanded = false, onExpandedChange = {}) {}
    PrimaryScrollableTabRow(selectedTabIndex = 0) {}
    ScrollableTabRow(selectedTabIndex = 0) {}
    Tab(selected = false, onClick = {}) {}
    DatePickerDialog(onDismissRequest = {}, confirmButton = {}) {}
    DatePicker(state = state)
    TimePicker(state = state)
    Snackbar {}
    SwipeToDismissBox(state = state, backgroundContent = {}) {}
    ListItem(headlineContent = {})
}
"""
        hits = ssg.scan_kotlin_source(bad_new_m3, "android/feature/chat/src/main/java/BadNewM3.kt")
        self.assertEqual(len(hits), 20, f"expected all 20 new/expanded S1 M3 hits, got: {hits}")
        for h in hits:
            self.assertIn("[S1 raw-m3]", h)

        bad_alias_fq_new_m3 = """
package demo
import androidx.compose.material3.Scaffold as RawScaffold
import androidx.compose.material3.TopAppBar as `in`
import androidx.compose.material3.ListItem

@Composable
fun BadAliasFqNewM3() {
    RawScaffold {}
    `in`(title = {})
    `ListItem`(headlineContent = {})
    androidx.compose.material3.DatePickerDialog(onDismissRequest = {}, confirmButton = {}) {}
    androidx.compose.material3.Snackbar {}
}
"""
        hits_af = ssg.scan_kotlin_source(bad_alias_fq_new_m3, "android/feature/chat/src/main/java/BadAliasFqNewM3.kt")
        self.assertEqual(len(hits_af), 5, f"expected 5 aliased/backtick/FQ new M3 hits, got: {hits_af}")

        # androidx.compose.ui.window.Dialog: explicit, alias, backtick alias, wildcard, backtick call, FQ
        bad_dialogs = [
            (
                "explicit",
                "package demo\nimport androidx.compose.ui.window.Dialog\n@Composable fun D() { Dialog(onDismissRequest = {}) {} }\n",
            ),
            (
                "backtick-call",
                "package demo\nimport androidx.compose.ui.window.Dialog\n@Composable fun D() { `Dialog`(onDismissRequest = {}) {} }\n",
            ),
            (
                "alias",
                "package demo\nimport androidx.compose.ui.window.Dialog as RawDlg\n@Composable fun D() { RawDlg(onDismissRequest = {}) {} }\n",
            ),
            (
                "backtick-kw-alias",
                "package demo\nimport androidx.compose.ui.window.Dialog as `in`\n@Composable fun D() { `in`(onDismissRequest = {}) {} }\n",
            ),
            (
                "wildcard",
                "package demo\nimport androidx.compose.ui.window.*\n@Composable fun D() { Dialog(onDismissRequest = {}) {} }\n",
            ),
            (
                "fq",
                "package demo\n@Composable fun D() { androidx.compose.ui.window.Dialog(onDismissRequest = {}) {} }\n",
            ),
        ]
        for label, src in bad_dialogs:
            dhits = ssg.scan_kotlin_source(src, f"android/feature/chat/src/main/java/BadDialog_{label}.kt")
            self.assertEqual(len(dhits), 1, f"ui.window.Dialog case `{label}` must produce 1 hit, got: {dhits}")
            self.assertIn("[S1 raw-dialog]", dhits[0])

        # Positive examples: MaterialShapes, DialogProperties alone, and android.app.Dialog shadowing wildcard
        good_s1 = """
package demo
import androidx.compose.material3.MaterialShapes
import androidx.compose.ui.window.DialogProperties

@Composable
fun GoodS1() {
    val cookie = MaterialShapes.Cookie6Sided.toShape()
    val props = DialogProperties(usePlatformDefaultWidth = false)
    MioDialog(onDismissRequest = {}, properties = props) {}
}
"""
        self.assertEqual(ssg.scan_kotlin_source(good_s1, "android/feature/chat/src/main/java/GoodS1.kt"), [])

        shadowed_dialog = """
package demo
import androidx.compose.ui.window.*
import android.app.Dialog
fun showNative(ctx: Any) {
    val d = Dialog(ctx)
}
"""
        self.assertEqual(ssg.scan_kotlin_source(shadowed_dialog, "android/feature/chat/src/main/java/ShadowedDlg.kt"), [])

    def test_t19_s3_blocks_multiline_aliased_static_solid_surface_style_and_allows_gradient(self) -> None:
        bad_multiline_and_named = """
package demo
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle

@Composable
fun BadS3(c: Any, st: Any) {
    val a = SurfaceStyle(SurfaceFill.Solid(c))
    val b = SurfaceStyle(
        fill = SurfaceFill.Solid(c),
        stroke = null,
    )
    val d = SurfaceStyle(
        stroke = null,
        fill = SurfaceFill.Solid(c),
    )
    val e = com.mine.mio.core.designsystem.theme.style.SurfaceStyle(
        fill = com.mine.mio.core.designsystem.theme.style.SurfaceFill.Solid(c),
    )
    val f = st.copy(fill = SurfaceFill.Solid(c))
}
"""
        hits = ssg.scan_kotlin_source(bad_multiline_and_named, "android/feature/chat/src/main/java/BadS3.kt")
        self.assertEqual(len(hits), 5, f"expected 5 S3 hits (no duplicates), got: {hits}")
        for h in hits:
            self.assertIn("[S3 surface-bypass]", h)

        bad_alias_ss = """
package demo
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle as SS
import com.mine.mio.core.designsystem.theme.style.SurfaceFill as F

@Composable
fun BadAliasS3(c: Any) {
    val a = SS(
        fill = F.Solid(c),
    )
}
"""
        hits_alias = ssg.scan_kotlin_source(bad_alias_ss, "android/feature/chat/src/main/java/BadAliasS3.kt")
        self.assertEqual(len(hits_alias), 1, f"expected 1 S3 hit for SS(fill = F.Solid), got: {hits_alias}")
        self.assertIn("[S3 surface-bypass]", hits_alias[0])

        bad_static_solid = """
package demo
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.SurfaceFill.Solid

@Composable
fun BadStaticSolid(c: Any) {
    val a = SurfaceStyle(fill = Solid(c))
}
"""
        hits_static = ssg.scan_kotlin_source(bad_static_solid, "android/feature/chat/src/main/java/BadStaticSolid.kt")
        self.assertEqual(len(hits_static), 1, f"expected 1 S3 hit for static SurfaceFill.Solid import, got: {hits_static}")
        self.assertIn("[S3 surface-bypass]", hits_static[0])

        bad_static_alias = """
package demo
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle as `in`
import com.mine.mio.core.designsystem.theme.style.SurfaceFill.Solid as SolidFill
import com.mine.mio.core.designsystem.theme.style.solidStyle as rawSolid

@Composable
fun BadStaticAlias(c: Any) {
    val a = `in`(
        fill = SolidFill(c),
    )
    val b = rawSolid(c)
}
"""
        hits_sa = ssg.scan_kotlin_source(bad_static_alias, "android/feature/chat/src/main/java/BadStaticAlias.kt")
        self.assertEqual(len(hits_sa), 2, f"expected 2 S3 hits for backtick SS + Solid alias and solidStyle alias, got: {hits_sa}")
        for h in hits_sa:
            self.assertIn("[S3 surface-bypass]", h)

        bad_wildcard_sf = """
package demo
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.SurfaceFill.*

@Composable
fun BadWildcardSf(c: Any) {
    val a = SurfaceStyle(fill = Solid(c))
}
"""
        hits_wc = ssg.scan_kotlin_source(bad_wildcard_sf, "android/feature/chat/src/main/java/BadWildcardSf.kt")
        self.assertEqual(len(hits_wc), 1, f"expected 1 S3 hit for SurfaceFill.* wildcard Solid, got: {hits_wc}")
        self.assertIn("[S3 surface-bypass]", hits_wc[0])

        bad_grad_s3 = """
package demo
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceFill as F
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle

@Composable
fun BadGradS3(c1: Any, c2: Any) {
    val leftStyle = SurfaceStyle(
        fill = SurfaceFill.Gradient(
            listOf(c1, c2),
        ),
    )
    val aliasedGrad = SurfaceStyle(fill = F.Gradient(listOf(c1, c2)))
}
"""
        hits_grad = ssg.scan_kotlin_source(bad_grad_s3, "android/feature/chat/src/main/java/BadGradS3.kt")
        self.assertEqual(len(hits_grad), 2, f"expected 2 S3 hits for direct SurfaceStyle(Gradient), got: {hits_grad}")

        # Positive examples: semantic helper dataGradientTrackSurface, type-check `is SurfaceFill.Solid`, comments/strings/Preview
        good_s3 = """
package demo
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceFill as F
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.dataGradientTrackSurface

// SurfaceStyle(fill = SurfaceFill.Solid(Color.Red)) in comment is ignored
@Composable
fun GoodS3(c1: Any, c2: Any, style: SurfaceStyle) {
    val msg = "SurfaceStyle(SurfaceFill.Solid(c1))"
    val leftStyle = dataGradientTrackSurface(listOf(c1, c2))
    val isSolid = style.fill is SurfaceFill.Solid
    val solidColor = (style.fill as? SurfaceFill.Solid)?.color
    val gradColors = (style.fill as? F.Gradient)?.colors
}

@Preview
@Composable
private fun PreviewSolid() {
    val p = SurfaceStyle(fill = SurfaceFill.Solid(Color.White))
}
"""
        self.assertEqual(ssg.scan_kotlin_source(good_s3, "android/feature/chat/src/main/java/GoodS3.kt"), [])

    def test_c1_single_line_fun_and_default_param_bypasses_are_blocked(self) -> None:
        bad = """
package demo
import androidx.compose.material3.*
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring

@Composable fun MyAction() = Button(onClick = {}) {}
@Composable fun MyDivider() = HorizontalDivider()
fun MySpec() = tween<Float>(300)
fun helper(s: Any = spring<Float>()) = Unit
@Composable fun MyPanel(show: Boolean) = AnimatedVisibility(visible = show) {}
override fun Button(onClick: () -> Unit) { Text("wrapped") }
fun <T : Comparable<T>> RowScope.Switch(x: T) = Unit
"""
        hits = ssg.scan_kotlin_source(bad, "android/feature/chat/src/main/java/OneLineFun.kt")
        self.assertTrue(any("[S1 raw-m3]" in h and "Button" in h and ":7 " in h for h in hits), f"hits={hits}")
        self.assertTrue(any("[S1 raw-m3]" in h and "HorizontalDivider" in h for h in hits), f"hits={hits}")
        self.assertEqual(sum("[S6 s6_motion]" in h for h in hits), 2, f"expected tween + spring hits, got: {hits}")
        self.assertEqual(sum("[S6 s6_animated_visibility]" in h for h in hits), 1, f"hits={hits}")
        # Declared function names `override fun Button(` and `fun RowScope.Switch(` must NOT be false-positived
        self.assertFalse(any(":12 " in h for h in hits), f"override fun Button should not false-positive: {hits}")
        self.assertFalse(any(":13 " in h for h in hits), f"fun RowScope.Switch should not false-positive: {hits}")

    def test_c2_backtick_identifiers_do_not_blind_lexer_and_simple_backticks_cannot_bypass(self) -> None:
        # 1) Backticked test/fn name containing apostrophe must NOT blind subsequent code in style_socket_gate or dimens_gate
        apostrophe_src = (
            "package demo\n"
            "import androidx.compose.material3.Button\n"
            "fun `doesn't blind lexer`() {\n"
            "    Button(onClick = {}) {}\n"
            "    val x = 16.dp\n"
            "}\n"
        )
        ssg_hits = ssg.scan_kotlin_source(apostrophe_src, "android/feature/chat/src/main/java/Backtick.kt")
        self.assertEqual(len(ssg_hits), 1, f"expected Button hit after backtick apostrophe, got: {ssg_hits}")
        dg_hits = dg.scan_kotlin_source(apostrophe_src, "Backtick.kt")
        self.assertEqual(len(dg_hits), 1, f"expected 16.dp hit after backtick apostrophe in dimens_gate, got: {dg_hits}")

        # 2) Apostrophe inside backtick test name must NOT turn subsequent comment into code in S7b
        with tempfile.TemporaryDirectory() as tmp:
            root = self._make_synthetic_android_repo(Path(tmp))
            self._write(
                root,
                "android/feature/settings/src/test/java/demo/BacktickCommentTest.kt",
                "package demo\n"
                "fun `it's safe to mention in comment`() {\n"
                "    // DevBrutalistPack is only mentioned in a comment here\n"
                "    val ok = 1\n"
                "}\n",
            )
            self.assertEqual(ssg.run_style_socket_gate(root), [])

        # 3) Simple backticked identifiers must NOT bypass S1 or S6
        backtick_bypass = """
package demo
import androidx.compose.material3.Button
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.tween

@Composable
fun SneakyBacktick() {
    `Button`(onClick = {}) {}
    val s = `RoundedCornerShape`(12)
    val m = `tween`<Float>(300)
    val i = AppIcons.`Check`
}
"""
        hits = ssg.scan_kotlin_source(backtick_bypass, "android/feature/chat/src/main/java/BacktickBypass.kt")
        self.assertEqual(sum("[S1 raw-m3]" in h for h in hits), 1, f"hits={hits}")
        self.assertEqual(sum("[S6 s6_shapes]" in h for h in hits), 1, f"hits={hits}")
        self.assertEqual(sum("[S6 s6_motion]" in h for h in hits), 1, f"hits={hits}")
        self.assertEqual(sum("[S6 s6_icons]" in h for h in hits), 1, f"hits={hits}")

        # 4) N1: Backticked hard keywords (`fun`/`package`/`import`) must NOT unwrap into real keywords
        keyword_backtick_bypass = (
            "package demo\n"
            "import androidx.compose.material3.Button\n"
            "@Composable\n"
            "fun KeywordBacktick() {\n"
            "    val a = `fun`\n"
            "    Button(onClick = {}) {}\n"
            "    val b = Unit `fun` Button(onClick = {}) {}\n"
            "    `package` == CircleShape\n"
            "    `import` == Button(onClick = {}) {}\n"
            "}\n"
        )
        kw_hits = ssg.scan_kotlin_source(keyword_backtick_bypass, "android/feature/chat/src/main/java/KwBacktick.kt")
        self.assertEqual(sum("[S1 raw-m3]" in h for h in kw_hits), 3, f"expected 3 Button hits despite backtick keywords: {kw_hits}")
        self.assertEqual(sum("[S6 s6_shapes]" in h for h in kw_hits), 1, f"expected CircleShape hit despite `package`: {kw_hits}")

        # 5) R1/R2/R3: Backticked `as` alias (`as `in``, regex metacharacters `a+b`, spaces `My Button`),
        #    nullable/generic preceding line (no false positive),
        #    and `@Preview(group = `fun`)` Multipreview annotation class (must NOT swallow ProdUi)
        r1_backtick_alias = (
            "package demo\n"
            "import androidx.compose.material3.Button as `in`\n"
            "import androidx.compose.material3.Surface as `a+b`\n"
            "import androidx.compose.material3.Button as `My Button`\n"
            "import com.mine.mio.core.designsystem.icon.AppIcons as `in`\n"
            "import androidx.compose.ui.text.font.FontFamily as `in`\n"
            "import androidx.compose.ui.text.font.FontFamily.Companion as `in`\n"
            "@Composable fun AliasTrap() {\n"
            "    `in`(onClick = {}) {}\n"
            "    `a+b` {}\n"
            "    `ab` {}\n"
            "    `My Button`(onClick = {}) {}\n"
            "}\n"
        )
        r1_hits = ssg.scan_kotlin_source(r1_backtick_alias, "android/feature/chat/src/main/java/R1Alias.kt")
        self.assertEqual(sum("[S1 raw-m3]" in h for h in r1_hits), 3, f"expected `in`, `My Button`, and exact `a+b` (not `ab`) S1 hits: {r1_hits}")
        self.assertFalse(any("`ab`" in h for h in r1_hits), f"must not false-positive `ab`: {r1_hits}")
        self.assertEqual(sum("[S6 s6_icons]" in h for h in r1_hits), 1, f"expected AppIcons as `in` hit: {r1_hits}")
        self.assertEqual(sum("[S6 s6_fonts]" in h for h in r1_hits), 2, f"expected FontFamily & Companion as `in` hits: {r1_hits}")

        r2_no_false_positive = (
            "package demo\n"
            "import androidx.compose.material3.Button\n"
            "interface MySocket {\n"
            "    val label: String?\n"
            "    fun Button(onClick: () -> Unit)\n"
            "}\n"
            "typealias Items = List<String>\n"
            "fun Button(onClick: () -> Unit) {}\n"
            "fun (() -> Unit)?.Button(onClick: () -> Unit) {}\n"
        )
        self.assertEqual(
            ssg.scan_kotlin_source(r2_no_false_positive, "android/feature/chat/src/main/java/R2Safe.kt"),
            [],
        )

        r3_multipreview = (
            "package demo\n"
            "import androidx.compose.material3.Button\n"
            'const val `fun` = "dark"\n'
            "@Preview(group = `fun`)\n"
            "annotation class DarkPreview\n"
            "@Composable fun ProdUi() { Button(onClick = {}) {} }\n"
        )
        r3_hits = ssg.scan_kotlin_source(r3_multipreview, "android/feature/chat/src/main/java/R3Preview.kt")
        self.assertEqual(len(r3_hits), 1, f"expected ProdUi Button hit after @Preview(group = `fun`): {r3_hits}")

    def test_c3_s2_and_s5_block_concrete_pack_props_refs_and_string_id_literals(self) -> None:
        bad_s2_packs = """
package demo
fun badPacks(kit: Any, kitId: String) {
    val a = kit == StylePackRegistry.LiquidGlass
    val b = kit == StylePackRegistry.Neumorphism
    val c = kit == MioStyleKits.M3e
    val d = kit == MioStyleKits.Original
    val e = kit == MioStyleKits.Floating
    val f = kit == NeumorphismPack
    val g = kitId == "mio_neumorphism"
    val h = kitId == "mio_liquid_glass"
}
"""
        hits = ssg.scan_kotlin_source(bad_s2_packs, "android/feature/chat/src/main/java/BadS2Packs.kt")
        self.assertEqual(len(hits), 8, f"expected 8 S2 hits for pack props/refs/literals, got: {hits}")
        for h in hits:
            self.assertIn("[S2 style-leak]", h)

        with tempfile.TemporaryDirectory() as tmp:
            root = self._make_synthetic_android_repo(Path(tmp))
            self._write(
                root,
                "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/PropLeak.kt",
                "package com.mine.mio.core.designsystem.theme.style\n"
                "val leaked1 = StylePackRegistry.LiquidGlass\n"
                "val leaked2 = MioStyleKits.Neumorphism\n",
            )
            errs = ssg.run_style_socket_gate(root)
            s5 = [e for e in errs if "[S5" in e and "PropLeak.kt" in e]
            self.assertEqual(len(s5), 2, f"expected 2 S5 prop-leak hits, got: {errs}")

    def test_i1_and_i3_s5_catches_all_interface_default_body_bypasses_and_theme_root_leaks(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = self._make_synthetic_android_repo(Path(tmp))
            # All 6 I1 interface default-body bypass shapes in a NON-Mio*Renderer filename inside theme/style/
            self._write(
                root,
                "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/CustomSlots.kt",
                "package com.mine.mio.core.designsystem.theme.style\n"
                "interface CustomSlotContract {\n"
                "    @Composable\n"
                "    fun MultilineRet():\n"
                "        Unit { Unit }\n"
                "    @Composable\n"
                "    fun RowScope.ExtensionSlot() { Unit }\n"
                "    @Composable\n"
                "    private fun PrivateHelper() { Unit }\n"
                "    @Composable\n"
                "    fun <T : Map<String, List<Int>>> NestedGeneric(x: T) { Unit }\n"
                "    @androidx.compose.runtime.Composable\n"
                "    @androidx.compose.runtime.NonRestartableComposable\n"
                "    fun FqAnnotated() = Unit\n"
                "    @Composable\n"
                "    fun <T> WhereClause(x: T):\n"
                "        T where T : CharSequence {\n"
                "        return x\n"
                "    }\n"
                "    @Composable\n"
                "    fun RenderList(): List<@Composable () -> Unit> = emptyList()\n"
                "    @Composable\n"
                "    fun <T : () -> Unit> RenderGeneric(f: T) { f() }\n"
                "    @Composable\n"
                "    fun RenderMap(): Map<String, () -> Unit> { return emptyMap() }\n"
                "    @Composable\n"
                "    fun ReceiverFnRet(): RowScope.() -> Unit = {}\n"
                "    @Composable\n"
                "    fun SuspendFnRet(): suspend () -> Unit = {}\n"
                "    @Composable\n"
                "    fun (() -> Unit).FnReceiver() { Unit }\n"
                "    @Composable\n"
                "    fun (() -> Unit)?.NullableFnReceiver() { Unit }\n"
                "    @Composable\n"
                "    fun (@Composable () -> Unit)?.NullableComposableFnReceiver() { Unit }\n"
                "    @Composable\n"
                "    fun SuspendAnnotatedRet(): suspend @Composable () -> Unit = {}\n"
                "    @Composable\n"
                "    fun ComposableRet(): @Composable () -> Unit = {}\n"
                "    @Composable\n"
                "    fun NullableComposableRet(): @Composable (() -> Unit)? = null\n"
                "    @Composable\n"
                "    fun LegitAbstract(x: Int): String\n"
                "    @Composable\n"
                "    fun LegitComposableRet(): @Composable () -> Unit\n"
                "    @Composable\n"
                "    fun FollowingBodyMethod() { Unit }\n"
                "}\n"
                "interface MarkerOnly\n"
                "open class BaseRenderer {\n"
                "    @Composable\n"
                "    fun NormalClassImpl() { Unit }\n"
                "}\n"
                "interface MarkerTwo\n"
                "inner class InnerRenderer {\n"
                "    @Composable\n"
                "    fun NormalInnerImpl() { Unit }\n"
                "}\n"
                "class HostWithCompanion {\n"
                "    interface MarkerBeforeCompanion\n"
                "    companion object {\n"
                "        @Composable\n"
                "        fun CompanionHelper() { Unit }\n"
                "    }\n"
                "    interface MarkerBeforeProtected\n"
                "    protected class ProtectedChild {\n"
                "        @Composable\n"
                "        fun ProtectedImpl() { Unit }\n"
                "    }\n"
                "    interface MarkerBeforeInline\n"
                "    inline fun inlineHelper(block: () -> Unit) { block() }\n"
                "}\n",
            )
            errs = ssg.run_style_socket_gate(root)
            i1_hits = [e for e in errs if "[S5 composable-interface-default-body]" in e and "CustomSlots.kt" in e]
            self.assertEqual(len(i1_hits), 18, f"expected all 18 I1 bypasses caught (0 false positive on classes/companions), got: {errs}")
            self.assertTrue(any("fun FollowingBodyMethod`" in e for e in i1_hits))
            self.assertFalse(any("fun LegitAbstract`" in e for e in i1_hits))
            self.assertFalse(any("fun LegitComposableRet`" in e for e in i1_hits))
            self.assertFalse(any("fun NormalClassImpl`" in e for e in i1_hits))
            self.assertFalse(any("fun NormalInnerImpl`" in e for e in i1_hits))
            self.assertFalse(any("fun CompanionHelper`" in e for e in i1_hits))
            self.assertFalse(any("fun ProtectedImpl`" in e for e in i1_hits))
            (root / "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/CustomSlots.kt").unlink()

            # S5 exact path allowlist: decoy StylePackRegistry.kt in theme/ root or theme/style/sub/ MUST NOT get allowlisted
            decoy_root = self._write(
                root,
                "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/StylePackRegistry.kt",
                "package com.mine.mio.core.designsystem.theme\n"
                "val smuggled1 = MioOriginalPack\n"
                "val smuggled2 = StylePackRegistry.M3e\n"
                "val smuggled3 = MioStyleKits.ID_M3E\n",
            )
            decoy_sub = self._write(
                root,
                "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/sub/MioStyleKit.kt",
                "package com.mine.mio.core.designsystem.theme.style.sub\n"
                "val smuggled4 = StylePackRegistry.M3e\n"
                "val smuggled5 = MioStyleKits.ID_M3E\n",
            )
            errs_decoy = ssg.run_style_socket_gate(root)
            self.assertEqual(
                sum("[S5" in e and "theme/StylePackRegistry.kt" in e for e in errs_decoy),
                3,
                f"theme/StylePackRegistry.kt decoy must not bypass S5 allowlist: {errs_decoy}",
            )
            self.assertEqual(
                sum("[S5" in e and "theme/style/sub/MioStyleKit.kt" in e for e in errs_decoy),
                2,
                f"theme/style/sub/MioStyleKit.kt decoy must not bypass S5 allowlist: {errs_decoy}",
            )
            decoy_root.unlink()
            decoy_sub.unlink()

            # I3: theme/ direct files (Theme.kt, ProvideMioStyleHost.kt) must be scanned by S5
            theme_leak = self._write(
                root,
                "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/Theme.kt",
                "package com.mine.mio.core.designsystem.theme\n"
                "val bad = StylePackRegistry.M3e\n"
                'val badLit = "mio_m3e"\n',
            )
            errs_theme = ssg.run_style_socket_gate(root)
            s5_theme = [e for e in errs_theme if "[S5" in e and "Theme.kt" in e]
            self.assertEqual(len(s5_theme), 2, f"expected 2 S5 hits in theme/Theme.kt, got: {errs_theme}")
            theme_leak.unlink()
            self.assertEqual(ssg.run_style_socket_gate(root), [])

    def test_i2_s6_blocks_static_alias_imports_multiline_splits_and_style_motion_tokens_ctors(self) -> None:
        bad_i2 = """
package demo
import androidx.compose.material3.Button
import com.mine.mio.core.designsystem.icon.AppIcons.Check
import com.mine.mio.core.designsystem.icon.AppIcons as IconsAlias
import androidx.compose.ui.text.font.FontFamily.Companion.Monospace
import androidx.compose.ui.text.font.FontFamily

@Composable
fun BadI2() {
    Button
        (onClick = {}) {}
    val s1 = RoundedCornerShape
        (12)
    val s2 = CircleShape // geometric-primitive:
    val i1 = AppIcons
        .Add
    val f1 = FontFamily.Companion.SansSerif
    val f2 = FontFamily.Cursive
    val m1 = StyleMotionTokens()
    val m2 = StyleMotionTokens(
        MotionParadigm.Smooth,
    )
}
"""
        hits = ssg.scan_kotlin_source(bad_i2, "android/feature/chat/src/main/java/BadI2.kt")
        self.assertEqual(sum("[S1 raw-m3]" in h for h in hits), 1, f"expected multiline Button hit: {hits}")
        self.assertEqual(sum("[S6 s6_shapes]" in h for h in hits), 2, f"expected multiline RoundedCornerShape + empty-reason geometric-primitive hit: {hits}")
        self.assertEqual(sum("[S6 s6_icons]" in h for h in hits), 3, f"expected static import + alias import + multiline AppIcons hit: {hits}")
        self.assertEqual(sum("[S6 s6_fonts]" in h for h in hits), 3, f"expected static import + Companion.SansSerif + Cursive hit: {hits}")
        self.assertEqual(sum("[S6 s6_motion]" in h for h in hits), 2, f"expected 2 StyleMotionTokens( hits: {hits}")

        # Wildcard & FontFamily.Companion alias imports must be blocked; plain FontFamily class import stays allowed
        wildcard_i2 = (
            "package demo\n"
            "import com.mine.mio.core.designsystem.icon.AppIcons.*\n"
            "import androidx.compose.ui.text.font.FontFamily.*\n"
            "import androidx.compose.ui.text.font.FontFamily.Companion.*\n"
            "import androidx.compose.ui.text.font.FontFamily.Companion as FFC\n"
            "import androidx.compose.ui.text.font.FontFamily\n"
            "fun ok(f: FontFamily) = f\n"
        )
        wc_hits = ssg.scan_kotlin_source(wildcard_i2, "android/feature/chat/src/main/java/WildcardI2.kt")
        self.assertEqual(sum("[S6 s6_icons]" in h for h in wc_hits), 1, f"expected AppIcons.* caught: {wc_hits}")
        self.assertEqual(sum("[S6 s6_fonts]" in h for h in wc_hits), 3, f"expected FontFamily.* + Companion.* + Companion as FFC caught (plain FontFamily allowed): {wc_hits}")

        # S6 shape/motion/AnimatedVisibility alias imports + CutCornerShape/AbsoluteRoundedCornerShape
        s6_alias_and_shapes = (
            "package demo\n"
            "import androidx.compose.foundation.shape.CircleShape as Pill\n"
            "import androidx.compose.foundation.shape.RoundedCornerShape as Rcs\n"
            "import androidx.compose.foundation.shape.CutCornerShape as Ccs\n"
            "import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape as `a+b`\n"
            "import androidx.compose.animation.core.tween as tw\n"
            "import androidx.compose.animation.core.spring as sp\n"
            "import androidx.compose.animation.AnimatedVisibility as AV\n"
            "import androidx.compose.animation.AnimatedVisibility as `My AV`\n"
            "@Composable fun S6AliasTrap() {\n"
            "    val a = CutCornerShape(4)\n"
            "    val b = AbsoluteRoundedCornerShape(8)\n"
            "}\n"
        )
        s6_alias_hits = ssg.scan_kotlin_source(s6_alias_and_shapes, "android/feature/chat/src/main/java/S6Alias.kt")
        self.assertEqual(sum("[S6 s6_shapes]" in h for h in s6_alias_hits), 6, f"expected 4 shape aliases + CutCornerShape + AbsoluteRoundedCornerShape: {s6_alias_hits}")
        self.assertEqual(sum("[S6 s6_motion]" in h for h in s6_alias_hits), 2, f"expected tween as tw + spring as sp: {s6_alias_hits}")
        self.assertEqual(sum("[S6 s6_animated_visibility]" in h for h in s6_alias_hits), 2, f"expected AnimatedVisibility aliases: {s6_alias_hits}")

    def test_i4_s7_and_s7b_hardened_stub_all_non_debug_variants_and_test_release(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = self._make_synthetic_android_repo(Path(tmp))
            stub_path = root / "android/client/stylepacks/src/release/java/com/mine/mio/core/designsystem/theme/style/packs/debug/ReleaseDevStylePackController.kt"
            orig_stub = stub_path.read_text(encoding="utf-8")

            # Tampered Release stub using MioStyleKits.register / StylePack( / bare register(
            stub_path.write_text(
                "package com.mine.mio.core.designsystem.theme.style.packs.debug\n"
                "object ReleaseDevStylePackController {\n"
                "    override val isAvailable: Boolean = false\n"
                "    override fun setEnabled(enable: Boolean) {\n"
                "        MioStyleKits.register(StylePack(id = \"x\", label = \"x\", description = \"x\"))\n"
                "        register(y)\n"
                "    }\n"
                "}\n",
                encoding="utf-8",
                newline="\n",
            )
            errs = ssg.run_style_socket_gate(root)
            s7_stub = [e for e in errs if "[S7" in e and "ReleaseDevStylePackController.kt" in e]
            self.assertGreaterEqual(len(s7_stub), 3, f"expected MioStyleKits.register + StylePack( + register( caught, got: {errs}")
            stub_path.write_text(orig_stub, encoding="utf-8", newline="\n")

            # Non-debug custom build variant (src/baseline/ or src/staging/) -> caught by S7
            bad_variant = self._write(
                root,
                "android/app/src/staging/java/demo/LeakStaging.kt",
                'package demo\nval x = "dev_brutalist"\n',
            )
            errs = ssg.run_style_socket_gate(root)
            self.assertTrue(any("[S7" in e and "LeakStaging.kt" in e for e in errs), f"errs={errs}")
            bad_variant.unlink()

            # src/testRelease/ reflection absence check (string literal) is allowed, compile-time symbol ref is blocked
            ok_test_rel = self._write(
                root,
                "android/client/designsystem/src/testRelease/java/demo/ReleaseStripCheckTest.kt",
                'package demo\nfun check() { Class.forName("com.mine.mio.core.designsystem.theme.style.packs.debug.DevBrutalistPackKt") }\n',
            )
            self.assertEqual(ssg.run_style_socket_gate(root), [])
            ok_test_rel.unlink()

            bad_test_rel = self._write(
                root,
                "android/client/designsystem/src/testRelease/java/demo/BadRelTest.kt",
                "package demo\nval x = DevEinkPack\n",
            )
            errs = ssg.run_style_socket_gate(root)
            self.assertTrue(any("[S7b" in e and "BadRelTest.kt" in e for e in errs), f"errs={errs}")
            bad_test_rel.unlink()

            # S7b also scans non-debug androidTest and androidTestRelease, while allowing androidTestDebug
            ok_android_test_dbg = self._write(
                root,
                "android/client/designsystem/src/androidTestDebug/java/demo/OkAndroidDebugTest.kt",
                "package demo\nval x = DevBrutalistPack\n",
            )
            self.assertEqual(ssg.run_style_socket_gate(root), [])
            ok_android_test_dbg.unlink()

            bad_android_test = self._write(
                root,
                "android/feature/settings/src/androidTest/java/demo/BadAndroidTest.kt",
                "package demo\nval x = DevBrutalistPack\n",
            )
            bad_android_rel = self._write(
                root,
                "android/feature/settings/src/androidTestRelease/java/demo/BadAndroidRelTest.kt",
                "package demo\nval x = DevEinkPack\n",
            )
            errs = ssg.run_style_socket_gate(root)
            self.assertTrue(any("[S7b" in e and "BadAndroidTest.kt" in e for e in errs), f"errs={errs}")
            self.assertTrue(any("[S7b" in e and "BadAndroidRelTest.kt" in e for e in errs), f"errs={errs}")
            bad_android_test.unlink()
            bad_android_rel.unlink()
            self.assertEqual(ssg.run_style_socket_gate(root), [])

    def test_i6_and_minor_main_path_end_to_end_s4_named_style_chain(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = self._make_synthetic_android_repo(Path(tmp))

            # 1) Unified S1 + S6 MUST hard-fail via real run_style_socket_gate(root) (including CRLF)
            chat_kt = root / "android/feature/chat/src/main/java/demo/Chat.kt"
            crlf_src = (
                "package demo\r\n"
                "import androidx.compose.material3.Surface\r\n"
                "@Composable fun Chat() {\r\n"
                "    Surface {}\r\n"
                "    val s = CircleShape\r\n"
                "}\r\n"
            )
            chat_kt.write_text(crlf_src, encoding="utf-8", newline="")
            errs = ssg.run_style_socket_gate(root)
            self.assertTrue(any("[S1 raw-m3]" in e and "Chat.kt:4" in e for e in errs), f"errs={errs}")
            self.assertTrue(any("[S6 s6_shapes]" in e and "Chat.kt:5" in e for e in errs), f"errs={errs}")
            crlf_direct = ssg.scan_kotlin_source(crlf_src, "android/feature/chat/src/main/java/demo/Chat.kt")
            self.assertTrue(any("Chat.kt:4" in e for e in crlf_direct), f"crlf_direct={crlf_direct}")
            self.assertTrue(any("Chat.kt:5" in e for e in crlf_direct), f"crlf_direct={crlf_direct}")
            chat_kt.write_text("package demo\nfun chat() = Unit\n", encoding="utf-8", newline="\n")

            # 2) S4: named `style = ...withoutOuterShadows()` allowed; intermediate `.clickable`/`.padding` chain before `.surface(style, shape)` caught
            s4_ok = (
                "package demo\n"
                "@Composable fun Ok(s: Any, sh: Any) {\n"
                "    Box(Modifier.clip(sh).surface(shape = sh, style = s.withoutOuterShadows()))\n"
                "}\n"
            )
            self.assertEqual(ssg.scan_kotlin_source(s4_ok, "android/feature/chat/src/main/java/S4Ok.kt"), [])
            s4_bad_chain = (
                "package demo\n"
                "@Composable fun BadChain(s: Any, sh: Any) {\n"
                "    Box(Modifier.clip(sh).clickable {}.padding(x).surface(shape = sh.withoutOuterShadows(), style = s))\n"
                "}\n"
            )
            s4_hits = ssg.scan_kotlin_source(s4_bad_chain, "android/feature/chat/src/main/java/S4Bad.kt")
            self.assertEqual(len(s4_hits), 1, f"expected chained S4 hit, got: {s4_hits}")
            self.assertIn("S4 clip-before-surface", s4_hits[0])
            self.assertEqual(ssg.run_style_socket_gate(root), [])

    def test_audit_anti_bypass_s1_new_controls_s6_transitions_and_import_obfuscations(self) -> None:
        # 1) S1 blocks ModalNavigationDrawer & BasicAlertDialog (explicit, alias, backtick, wildcard, FQ) and allows MioModalNavigationDrawer
        bad_s1_drawer_dialog = """
package demo
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.BasicAlertDialog as RawBasicDlg

@Composable
fun BadDrawerAndBasicDialog() {
    ModalNavigationDrawer(drawerContent = {}) {}
    `ModalNavigationDrawer`(drawerContent = {}) {}
    RawBasicDlg(onDismissRequest = {}) {}
    androidx.compose.material3.ModalNavigationDrawer(drawerContent = {}) {}
    androidx.compose.material3.BasicAlertDialog(onDismissRequest = {}) {}
}
"""
        hits_s1 = ssg.scan_kotlin_source(bad_s1_drawer_dialog, "android/feature/chat/src/main/java/BadDrawer.kt")
        self.assertEqual(len(hits_s1), 5, f"expected 5 S1 hits for ModalNavigationDrawer/BasicAlertDialog, got: {hits_s1}")
        for h in hits_s1:
            self.assertIn("[S1 raw-m3]", h)

        good_mio_drawer = """
package demo
import com.mine.mio.core.designsystem.component.MioModalNavigationDrawer
@Composable fun GoodDrawer() { MioModalNavigationDrawer(drawerContent = {}) {} }
"""
        self.assertEqual(ssg.scan_kotlin_source(good_mio_drawer, "android/feature/chat/src/main/java/GoodDrawer.kt"), [])

        # 2) S6 blocks bare transitions with non-spec named args (inside AnimatedVisibility and standalone) while allowing spec args
        bad_transitions = """
package demo
import androidx.compose.animation.*

@Composable
fun BadTransitions(show: Boolean) {
    AnimatedVisibility(visible = show, enter = fadeIn(initialAlpha = 0.3f), exit = fadeOut(targetAlpha = 0.2f)) {}
    AnimatedVisibility(visible = show, enter = expandVertically(expandFrom = Alignment.Top), exit = shrinkVertically(shrinkTowards = Alignment.Bottom)) {}
    AnimatedVisibility(visible = show, enter = expandHorizontally(clip = false), exit = shrinkHorizontally(targetWidth = { 0 })) {}
    AnimatedVisibility(visible = show, enter = expandIn(expandFrom = Alignment.Center), exit = shrinkOut(clip = false)) {}
    AnimatedVisibility(visible = show, enter = scaleIn(initialScale = 0.9f), exit = scaleOut(targetScale = 0.9f)) {}
    AnimatedVisibility(visible = show, enter = slideInVertically(initialOffsetY = { -it }), exit = slideOutVertically(targetOffsetY = { it })) {}
    AnimatedVisibility(visible = show, enter = slideInHorizontally(initialOffsetX = { -it }), exit = slideOutHorizontally(targetOffsetX = { it })) {}
    val leakedStandalone = fadeIn(initialAlpha = 0.5f)
}
"""
        hits_tr = ssg.scan_kotlin_source(bad_transitions, "android/feature/chat/src/main/java/BadTransitions.kt")
        self.assertEqual(
            sum("[S6 s6_animated_visibility]" in h for h in hits_tr),
            8,
            f"expected 7 AnimatedVisibility + 1 standalone bare transition hits, got: {hits_tr}",
        )

        good_transitions = """
package demo
import androidx.compose.animation.*
import androidx.compose.animation.core.snap

@Composable
fun GoodTransitions(show: Boolean) {
    AnimatedVisibility(
        visible = show,
        enter = fadeIn(mioTween(200)) + expandVertically(animationSpec = mioTween(200), expandFrom = Alignment.Top) + scaleIn(snap(), initialScale = 0.9f),
        exit = fadeOut(snap()) + shrinkVertically(mioTween(200), shrinkTowards = Alignment.Bottom) + slideOutVertically(mioTween(200)) { it },
    ) {}
    val okStandalone = fadeIn(initialAlpha = 0.3f, animationSpec = mioTween(200)) + slideInVertically(mioTween(200)) { -it }
}
"""
        self.assertEqual(ssg.scan_kotlin_source(good_transitions, "android/feature/chat/src/main/java/GoodTransitions.kt"), [])

        # 3) S1/S3/S6 block multi-line `import ...\n as ...`, dot-spaced `AppIcons . Close`, and semicolon same-line imports
        bad_obf_imports = """
package demo
import foo.Bar; import androidx.compose.material3.Button
import foo.Baz; import com.mine.mio.core.designsystem.theme.style.solidStyle as rawSolid
import androidx.compose.animation.AnimatedVisibility
    as AV
import com.mine.mio.core.designsystem.icon.AppIcons . Close
import foo.Qux; import androidx.compose.foundation.shape.CircleShape as Pill
import foo.Quux; import androidx.compose.animation.core.tween as tw
import foo.Corge; import androidx.compose.ui.text.font.FontFamily . Companion . Monospace

@Composable
fun BadObfuscated(c: Any) {
    Button(onClick = {}) {}
    val st = rawSolid(c)
    val ic = AppIcons . Close
}
"""
        hits_obf = ssg.scan_kotlin_source(bad_obf_imports, "android/feature/chat/src/main/java/BadObf.kt")
        self.assertEqual(sum("[S1 raw-m3]" in h for h in hits_obf), 1, f"expected semicolon M3 Button hit: {hits_obf}")
        self.assertEqual(sum("[S3 surface-bypass]" in h for h in hits_obf), 1, f"expected semicolon solidStyle alias hit: {hits_obf}")
        self.assertEqual(sum("[S6 s6_animated_visibility]" in h for h in hits_obf), 1, f"expected multiline AnimatedVisibility alias hit: {hits_obf}")
        self.assertEqual(sum("[S6 s6_icons]" in h for h in hits_obf), 2, f"expected dot-spaced AppIcons . Close import + body hits: {hits_obf}")
        self.assertEqual(sum("[S6 s6_shapes]" in h for h in hits_obf), 1, f"expected semicolon CircleShape alias hit: {hits_obf}")
        self.assertEqual(sum("[S6 s6_motion]" in h for h in hits_obf), 1, f"expected semicolon tween alias hit: {hits_obf}")
        self.assertEqual(sum("[S6 s6_fonts]" in h for h in hits_obf), 1, f"expected dot-spaced semicolon FontFamily import hit: {hits_obf}")

    def test_tg02_s5_zero_allowlist_and_dual_module_s7_s7b(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = self._make_synthetic_android_repo(Path(tmp))
            self.assertEqual(ssg.run_style_socket_gate(root), [])

            # 1) S5 zero allowlist: StylePackRegistry.kt & MioStyleKit.kt must reject ALL concrete pack/ID/L1/L2B refs
            reg_path = root / "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/StylePackRegistry.kt"
            orig_reg = reg_path.read_text(encoding="utf-8")
            reg_path.write_text(
                "package com.mine.mio.core.designsystem.theme.style\n"
                "import com.mine.mio.core.color.AndroidColorSource\n"
                "object StylePackRegistry {\n"
                "    val a = MioOriginalPack\n"
                "    val b = EffectSettings.FLOATING_STYLE_KIT_ID\n"
                "    val c = EffectSettings.LEGACY_CLASSIC_STYLE_KIT_ID\n"
                "    val d = MioBuiltInStylePacks\n"
                "    val e = AndroidColorSource()\n"
                "}\n",
                encoding="utf-8",
                newline="\n",
            )
            errs_reg = [e for e in ssg.run_style_socket_gate(root) if "[S5" in e and "StylePackRegistry.kt" in e]
            self.assertGreaterEqual(len(errs_reg), 5, f"StylePackRegistry.kt must have 0 allowlist, got: {errs_reg}")
            reg_path.write_text(orig_reg, encoding="utf-8", newline="\n")

            kit_path = root / "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/MioStyleKit.kt"
            orig_kit = kit_path.read_text(encoding="utf-8")
            kit_path.write_text(
                "package com.mine.mio.core.designsystem.theme.style\n"
                "object MioStyleKits { const val ID_FLOATING = StylePackRegistry.M3e }\n",
                encoding="utf-8",
                newline="\n",
            )
            errs_kit = [e for e in ssg.run_style_socket_gate(root) if "[S5" in e and "MioStyleKit.kt" in e]
            self.assertGreaterEqual(len(errs_kit), 2, f"MioStyleKit.kt must have 0 allowlist, got: {errs_kit}")
            kit_path.write_text(orig_kit, encoding="utf-8", newline="\n")

            # 2) Legacy packs dir resurrected inside designsystem/ -> Fail-Closed
            legacy_pack = self._write(
                root,
                "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/packs/original/Old.kt",
                "package demo\nobject Old\n",
            )
            errs_legacy = ssg.run_style_socket_gate(root)
            self.assertTrue(
                any("designsystem" in e and "packs" in e for e in errs_legacy),
                f"resurrected designsystem/.../packs/ must Fail-Closed, got: {errs_legacy}",
            )
            legacy_pack.unlink()
            legacy_pack.parent.rmdir()
            legacy_pack.parent.parent.rmdir()

            # 3) Dual-module S7: designsystem IdePreviewStyleFixture debug guard & release stub integrity
            rel_preview = root / "android/client/designsystem/src/release/java/com/mine/mio/core/designsystem/theme/style/IdePreviewStyleFixture.kt"
            orig_rel_preview = rel_preview.read_text(encoding="utf-8")
            rel_preview.write_text(
                "package com.mine.mio.core.designsystem.theme.style\n"
                "internal object IdePreviewStyleFixture {\n"
                "    fun resolveBaseColorInput(isDark: Boolean, inspectionMode: Boolean) = lightColorScheme()\n"
                "    fun previewStylePack(inspectionMode: Boolean) = StylePack(id = \"x\")\n"
                "}\n",
                encoding="utf-8",
                newline="\n",
            )
            errs_rel_prev = [e for e in ssg.run_style_socket_gate(root) if "[S7" in e and "IdePreviewStyleFixture.kt" in e]
            self.assertGreaterEqual(len(errs_rel_prev), 3, f"tampered release IdePreviewStyleFixture must fail S7: {errs_rel_prev}")
            rel_preview.unlink()
            self.assertTrue(
                any("[S7" in e and "IdePreviewStyleFixture.kt" in e for e in ssg.run_style_socket_gate(root)),
                "missing release IdePreviewStyleFixture must fail S7",
            )
            rel_preview.write_text(orig_rel_preview, encoding="utf-8", newline="\n")

            dbg_preview = root / "android/client/designsystem/src/debug/java/com/mine/mio/core/designsystem/theme/style/IdePreviewStyleFixture.kt"
            orig_dbg_preview = dbg_preview.read_text(encoding="utf-8")
            dbg_preview.write_text(
                "package com.mine.mio.core.designsystem.theme.style\n"
                "internal object IdePreviewStyleFixture {\n"
                "    fun resolveBaseColorInput(isDark: Boolean, inspectionMode: Boolean) = Unit\n"
                "    fun previewStylePack(inspectionMode: Boolean) = Unit\n"
                "}\n",
                encoding="utf-8",
                newline="\n",
            )
            self.assertTrue(
                any("[S7" in e and "check(inspectionMode)" in e for e in ssg.run_style_socket_gate(root)),
                "debug IdePreviewStyleFixture without check(inspectionMode) must fail S7",
            )
            dbg_preview.write_text(orig_dbg_preview, encoding="utf-8", newline="\n")

            # 4) S7 & S7b: DebugIdePreviewFixtureImpl forbidden in non-debug prod & non-debug tests (reflection string allowed)
            ok_rel_test = self._write(
                root,
                "android/client/designsystem/src/testRelease/java/demo/PreviewStripTest.kt",
                'package demo\nfun t() { Class.forName("com.mine.mio.core.designsystem.theme.style.DebugIdePreviewFixtureImpl") }\n',
            )
            self.assertEqual(ssg.run_style_socket_gate(root), [])
            ok_rel_test.unlink()

            bad_rel_test = self._write(
                root,
                "android/client/designsystem/src/testRelease/java/demo/BadPreviewTest.kt",
                "package demo\nval x = DebugIdePreviewFixtureImpl\n",
            )
            self.assertTrue(
                any("[S7b" in e and "BadPreviewTest.kt" in e for e in ssg.run_style_socket_gate(root)),
                "testRelease compile-time ref to DebugIdePreviewFixtureImpl must fail S7b",
            )
            bad_rel_test.unlink()

            bad_prod_preview = self._write(
                root,
                "android/feature/chat/src/main/java/demo/LeakPreview.kt",
                'package demo\nval x = "ide_preview_fixture"\nval y = DebugIdePreviewFixtureImpl\n',
            )
            self.assertTrue(
                any("[S7" in e and "LeakPreview.kt" in e for e in ssg.run_style_socket_gate(root)),
                "src/main ref to DebugIdePreviewFixtureImpl / ide_preview_fixture must fail S7",
            )
            bad_prod_preview.unlink()
            self.assertEqual(ssg.run_style_socket_gate(root), [])

    def test_tg03_s8a_s8b_s8c_color_funnel_and_ratchet_fail_closed(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = self._make_synthetic_android_repo(Path(tmp))
            self.assertEqual(ssg.run_style_socket_gate(root), [])

            # --- S8a: ColorCatalogFacade / ColorSource / StyleSystemBootstrap strict allowlist ---
            # Positive: legitimate settings & theme/bootstrap consumers + comment/string in chat
            ok_settings = self._write(
                root,
                "android/feature/settings/src/main/java/com/mine/mio/feature/settings/SettingsColorOk.kt",
                "package com.mine.mio.feature.settings\n"
                "import com.mine.mio.core.designsystem.theme.ColorCatalogFacade\n"
                "import com.mine.mio.core.designsystem.theme.style.StyleSystemBootstrap\n"
                "fun ok(f: ColorCatalogFacade) {\n"
                "    if (StyleSystemBootstrap.isInitialized) { StyleSystemBootstrap.colorCatalog; StyleSystemBootstrap.devController }\n"
                "}\n",
            )
            ok_theme = self._write(
                root,
                "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/Theme.kt",
                "package com.mine.mio.core.designsystem.theme\n"
                "import com.mine.mio.core.designsystem.theme.style.StyleSystemBootstrap\n"
                "fun okTheme() { if (StyleSystemBootstrap.isInitialized) StyleSystemBootstrap.colorSource }\n",
            )
            ok_app = self._write(
                root,
                "android/app/src/main/java/com/mine/mio/MioApp.kt",
                "package com.mine.mio\n"
                "import com.mine.mio.core.designsystem.theme.style.StyleSystemBootstrap\n"
                "fun boot() { StyleSystemBootstrap.initialize() }\n",
            )
            ok_chat_comment = self._write(
                root,
                "android/feature/chat/src/main/java/demo/ChatCommentOk.kt",
                'package demo\n// ColorCatalogFacade StyleSystemBootstrap.resetForTest()\nval s = "ColorCatalogFacade"\n',
            )
            self.assertEqual(ssg.run_style_socket_gate(root), [])
            ok_settings.unlink()
            ok_theme.unlink()
            ok_app.unlink()
            ok_chat_comment.unlink()

            # Negative S8a-1: feature:chat referencing ColorCatalogFacade / LocalColorCatalogFacade / ColorSource / StyleSystemBootstrap (including alias & backtick)
            bad_chat_s8a = self._write(
                root,
                "android/feature/chat/src/main/java/demo/BadChatS8a.kt",
                "package demo\n"
                "import com.mine.mio.core.designsystem.theme.ColorCatalogFacade as CCF\n"
                "import com.mine.mio.core.designsystem.theme.ColorSource\n"
                "import com.mine.mio.core.designsystem.theme.style.StyleSystemBootstrap as Boot\n"
                "fun leak(c: CCF, s: ColorSource) {\n"
                "    val x = LocalColorCatalogFacade.current\n"
                "    val y = Boot.colorCatalog\n"
                "}\n",
            )
            errs_s8a_chat = [e for e in ssg.run_style_socket_gate(root) if "[S8a" in e and "BadChatS8a.kt" in e]
            self.assertGreaterEqual(len(errs_s8a_chat), 4, f"expected >=4 S8a hits in chat, got: {errs_s8a_chat}")
            bad_chat_s8a.unlink()

            # Negative S8a-2: feature:settings calling forbidden StyleSystemBootstrap.initialize / .colorSource / .resetForTest (including alias)
            bad_settings_s8a = self._write(
                root,
                "android/feature/settings/src/main/java/com/mine/mio/feature/settings/BadSettingsBoot.kt",
                "package com.mine.mio.feature.settings\n"
                "import com.mine.mio.core.designsystem.theme.style.StyleSystemBootstrap as Boot\n"
                "fun abuse() {\n"
                "    StyleSystemBootstrap.initialize()\n"
                "    StyleSystemBootstrap.colorSource\n"
                "    Boot.resetForTest()\n"
                "}\n",
            )
            errs_s8a_set = [e for e in ssg.run_style_socket_gate(root) if "[S8a" in e and "BadSettingsBoot.kt" in e]
            self.assertGreaterEqual(len(errs_s8a_set), 3, f"expected initialize + colorSource + resetForTest S8a hits, got: {errs_s8a_set}")
            bad_settings_s8a.unlink()

            # --- S8b: designsystem/component/ & GlassStyle.kt strict 0 MaterialTheme.colorScheme ---
            ok_comp_s8b = self._write(
                root,
                "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/OkCompColor.kt",
                "package com.mine.mio.core.designsystem.component\n"
                "@Composable fun OkComp() { val c = MaterialTheme.styleColors.colorScheme.primary }\n"
                "@Preview @Composable private fun PrevOk() { val p = MaterialTheme.colorScheme.primary }\n",
            )
            self.assertEqual(ssg.run_style_socket_gate(root), [])
            ok_comp_s8b.unlink()

            bad_comp_s8b = self._write(
                root,
                "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/BadCompColor.kt",
                "package com.mine.mio.core.designsystem.component\n"
                "import androidx.compose.material3.MaterialTheme as MT\n"
                "@Composable fun BadComp() {\n"
                "    val a = MaterialTheme.colorScheme.primary\n"
                "    val b = MaterialTheme\n"
                "        .`colorScheme`.surface\n"
                "    val c = MT.colorScheme.outline\n"
                "    val d = androidx.compose.material3.MaterialTheme.colorScheme.error\n"
                "}\n",
            )
            errs_s8b = [e for e in ssg.run_style_socket_gate(root) if "[S8b" in e and "BadCompColor.kt" in e]
            self.assertEqual(len(errs_s8b), 4, f"expected 4 S8b MaterialTheme.colorScheme hits, got: {errs_s8b}")
            bad_comp_s8b.unlink()

            glass_path = root / "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/GlassStyle.kt"
            orig_glass_s8b = glass_path.read_text(encoding="utf-8")
            bad_glass_s8b = self._write(
                root,
                "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/GlassStyle.kt",
                "package com.mine.mio.core.designsystem.theme\n"
                "@Composable fun glassBorderColor() = MaterialTheme.colorScheme.outline\n",
            )
            errs_glass = [e for e in ssg.run_style_socket_gate(root) if "[S8b" in e and "GlassStyle.kt" in e]
            self.assertEqual(len(errs_glass), 1, f"expected GlassStyle.kt S8b hit, got: {errs_glass}")
            glass_path.write_text(orig_glass_s8b, encoding="utf-8", newline="\n")

            # S8b also covers ALL of designsystem/src/main/ (e.g., DefaultControlRenderer) AND stylepacks/src/{main,debug}/
            bad_default_renderer = self._write(
                root,
                "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/DefaultControlRenderer.kt",
                "package com.mine.mio.core.designsystem.theme.style\n"
                "@Composable fun render() { val c = MaterialTheme.colorScheme.primary }\n",
            )
            bad_stylepack_renderer = self._write(
                root,
                "android/client/stylepacks/src/main/java/com/mine/mio/core/designsystem/theme/style/packs/original/PackRenderer.kt",
                "package com.mine.mio.core.designsystem.theme.style.packs.original\n"
                "@Composable fun render() { val c = MaterialTheme.colorScheme.surface }\n",
            )
            bad_debug_stylepack_renderer = self._write(
                root,
                "android/client/stylepacks/src/debug/java/com/mine/mio/core/designsystem/theme/style/packs/debug/DebugRenderer.kt",
                "package com.mine.mio.core.designsystem.theme.style.packs.debug\n"
                "@Composable fun render() { val c = MaterialTheme.colorScheme.outline }\n",
            )
            errs_s8b_expanded = [e for e in ssg.run_style_socket_gate(root) if "[S8b" in e]
            self.assertTrue(any("DefaultControlRenderer.kt" in e for e in errs_s8b_expanded), f"errs={errs_s8b_expanded}")
            self.assertTrue(any("PackRenderer.kt" in e for e in errs_s8b_expanded), f"errs={errs_s8b_expanded}")
            self.assertTrue(any("DebugRenderer.kt" in e for e in errs_s8b_expanded), f"errs={errs_s8b_expanded}")
            bad_default_renderer.unlink()
            bad_stylepack_renderer.unlink()
            bad_debug_stylepack_renderer.unlink()

            # --- S8c: Zero-tolerance MaterialTheme.colorScheme & retired ratchet fail-closed ---
            ratchet_path = root / "tools/android_color_scheme_ratchet.json"

            # 1) Business module using MaterialTheme.colorScheme -> unconditionally blocked (0 tolerance)
            chat_cs = self._write(
                root,
                "android/feature/chat/src/main/java/demo/ChatCs.kt",
                "package demo\n"
                "import androidx.compose.material3.MaterialTheme as MT\n"
                "@Composable fun C() { val a = MaterialTheme.colorScheme.primary; val b = MT.colorScheme.surface }\n"
                "@Preview @Composable private fun P() { val p = MaterialTheme.colorScheme.primary }\n",
            )
            errs_s8c = [e for e in ssg.run_style_socket_gate(root) if "[S8c" in e]
            self.assertTrue(any("android/feature/chat" in e for e in errs_s8c), f"business module must fail S8c: {errs_s8c}")
            chat_cs.unlink()

            # 2) Resurrected tools/android_color_scheme_ratchet.json -> Fail-Closed rejected!
            ratchet_path.parent.mkdir(parents=True, exist_ok=True)
            ratchet_path.write_text('{"version": 1, "modules": {}}\n', encoding="utf-8")
            errs_resurrected = ssg.run_style_socket_gate(root)
            self.assertTrue(
                any("android_color_scheme_ratchet.json" in e for e in errs_resurrected),
                f"resurrected android_color_scheme_ratchet.json must fail closed: {errs_resurrected}",
            )
            pc_errs: list[str] = []
            pc.check_forbidden_paths(["tools/android_color_scheme_ratchet.json"], pc_errs)
            self.assertEqual(len(pc_errs), 1, f"pre-commit must block retired android_color_scheme_ratchet.json: {pc_errs}")
            ratchet_path.unlink()

            # 3) android/client/color is NOT exempt: MaterialTheme.colorScheme in :client:color fails S8c immediately
            bad_color_ui = self._write(
                root,
                "android/client/color/src/main/java/com/mine/mio/core/color/BadColorUi.kt",
                "package com.mine.mio.core.color\n@Composable fun X() { val c = MaterialTheme.colorScheme.primary }\n",
            )
            self.assertTrue(
                any("[S8c" in e and "android/client/color" in e for e in ssg.run_style_socket_gate(root)),
                ":client:color must NOT be exempt from S8c",
            )
            bad_color_ui.unlink()
            self.assertEqual(ssg.run_style_socket_gate(root), [])

    def test_tg05_pre_commit_and_dimens_mcu_color_module_migration(self) -> None:
        # 1) pre_commit_check triggers styleSocketGate & self-tests on ratchet json and :client:color changes
        self.assertTrue(pc.needs_android_style_socket_gate(["tools/android_color_scheme_ratchet.json"]))
        self.assertTrue(pc.needs_android_style_socket_gate([r"tools\android_color_scheme_ratchet.json"]))
        self.assertTrue(pc.needs_android_style_socket_gate(["android/client/color/src/main/java/Foo.kt"]))
        self.assertTrue(pc.needs_gate_self_tests(["tools/android_color_scheme_ratchet.json"]))
        self.assertTrue(pc.needs_gate_self_tests(["tools/style_socket_gate.py"]))
        self.assertFalse(pc.needs_gate_self_tests(["README.md"]))

        # 2) pre_commit line limit exemption moved from designsystem/.../theme/color/ to color/.../theme/color/
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            new_mcu = "android/client/color/src/main/java/com/mine/mio/core/designsystem/theme/color/Hct.kt"
            old_mcu = "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/color/Hct.kt"
            for rel in (new_mcu, old_mcu):
                p = root / rel
                p.parent.mkdir(parents=True, exist_ok=True)
                p.write_text("\n".join(["val x = 1"] * 650), encoding="utf-8")
            errors: list[str] = []
            pc.check_staged_line_limits([new_mcu, old_mcu], errors, root=root)
            self.assertEqual(len(errors), 1, f"expected ONLY retired designsystem/.../color path blocked, got: {errors}")
            self.assertIn(old_mcu, errors[0])

        # 3) dimens_gate MCU exemption moved from designsystem/.../theme/color/ to color/.../theme/color/
        self.assertTrue(
            dg.is_exempt_path("android/client/color/src/main/java/com/mine/mio/core/designsystem/theme/color/Hct.kt")
        )
        self.assertFalse(
            dg.is_exempt_path("android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/color/Hct.kt")
        )
        self.assertFalse(
            dg.is_exempt_path("android/client/color/src/main/java/com/mine/mio/core/color/AndroidColorSource.kt")
        )

    def test_tg01_android_gradle_three_tier_dag_and_release_tests_wired(self) -> None:
        gradle_text = (REPO_ROOT / "android/build.gradle.kts").read_text(encoding="utf-8")
        # 1) lineGate MCU exemption updated to :client:color
        self.assertIn(
            '"client/color/src/main/java/com/mine/mio/core/designsystem/theme/color/"',
            gradle_text,
        )
        self.assertNotIn(
            '"client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/color/"',
            gradle_text,
        )
        # 2) agentBoundaryGate wires pure validateStyleTierDag + built-in T-G01 self-tests & exact 3-module rules
        for required_clause in (
            "fun validateStyleTierDag(",
            "fun verifyStyleTierDagSelfTests(",
            "verifyStyleTierDagSelfTests(::validateStyleTierDag)",
            '":client:designsystem" ->',
            '":client:color" ->',
            '":client:stylepacks" ->',
            'setOf(":api:model", ":client:datastore")',
            'setOf(":api:model", ":client:designsystem")',
            "dep !in isolatedStyleModules",
            '!it.name.contains("test", ignoreCase = true)',
        ):
            self.assertIn(
                required_clause,
                gradle_text,
                f"agentBoundaryGate missing required T-G01 enforcement clause: {required_clause}",
            )
        # 3) Live repo build.gradle.kts audit: ONLY :app may depend on :client:color / :client:stylepacks in non-test configs
        isolated_ref_re = re.compile(r'project\(\s*":client:(?:color|stylepacks)"\s*\)')
        for build_file in sorted((REPO_ROOT / "android").rglob("build.gradle.kts")):
            rel = build_file.relative_to(REPO_ROOT).as_posix()
            if rel in ("android/build.gradle.kts", "android/app/build.gradle.kts"):
                continue
            for lineno, line in enumerate(build_file.read_text(encoding="utf-8").splitlines(), 1):
                stripped = line.strip()
                if stripped.startswith("//"):
                    continue
                if isolated_ref_re.search(stripped):
                    self.assertTrue(
                        stripped.startswith(("test", "androidTest")),
                        f"{rel}:{lineno} declares non-test dependency on isolated style module: {stripped}",
                    )
        # 4) qualityCheck mounts BOTH :client:designsystem:testReleaseUnitTest and :client:stylepacks:testReleaseUnitTest
        self.assertIn('dependsOn(":client:designsystem:testReleaseUnitTest")', gradle_text)
        self.assertIn('dependsOn(":client:stylepacks:testReleaseUnitTest")', gradle_text)

    def test_track_c_review_i1_to_i6_adversarial_anti_bypass(self) -> None:
        import os
        import subprocess
        from unittest import mock

        with tempfile.TemporaryDirectory() as tmp:
            root = self._make_synthetic_android_repo(Path(tmp))
            self.assertEqual(ssg.run_style_socket_gate(root), [])

            # --- I1: S7 IdePreviewStyleFixture expression-body truncation & decoy/conditional guard bypasses ---
            rel_prev = root / "android/client/designsystem/src/release/java/com/mine/mio/core/designsystem/theme/style/IdePreviewStyleFixture.kt"
            orig_rel_prev = rel_prev.read_text(encoding="utf-8")
            i1_rel_bypasses = {
                "expr_body_swallow_next_internal_fun": (
                    "package com.mine.mio.core.designsystem.theme.style\n"
                    "internal object IdePreviewStyleFixture {\n"
                    "    fun resolveBaseColorInput(isDark: Boolean, inspectionMode: Boolean): Any = leaked()\n"
                    '    internal fun previewStylePack(inspectionMode: Boolean): Any = throw IllegalStateException("stripped")\n'
                    "}\n"
                ),
                "conditional_throw_bypass": (
                    "package com.mine.mio.core.designsystem.theme.style\n"
                    "internal object IdePreviewStyleFixture {\n"
                    "    fun resolveBaseColorInput(isDark: Boolean, inspectionMode: Boolean): Any {\n"
                    '        if (false) throw IllegalStateException("fake")\n'
                    "        return leaked()\n"
                    "    }\n"
                    '    fun previewStylePack(inspectionMode: Boolean): Any = throw IllegalStateException("stripped")\n'
                    "}\n"
                ),
            }
            for name, body in i1_rel_bypasses.items():
                rel_prev.write_text(body, encoding="utf-8", newline="\n")
                errs = [e for e in ssg.run_style_socket_gate(root) if "[S7" in e and "IdePreviewStyleFixture.kt" in e]
                self.assertTrue(errs, f"I1 release bypass `{name}` must fail S7, got: []")
            rel_prev.write_text(orig_rel_prev, encoding="utf-8", newline="\n")

            dbg_prev = root / "android/client/designsystem/src/debug/java/com/mine/mio/core/designsystem/theme/style/IdePreviewStyleFixture.kt"
            orig_dbg_prev = dbg_prev.read_text(encoding="utf-8")
            i1_dbg_bypasses = {
                "dead_branch_check": (
                    "package com.mine.mio.core.designsystem.theme.style\n"
                    "internal object IdePreviewStyleFixture {\n"
                    "    fun resolveBaseColorInput(isDark: Boolean, inspectionMode: Boolean): Any {\n"
                    "        if (false) check(inspectionMode)\n"
                    "        return leaked()\n"
                    "    }\n"
                    "    fun previewStylePack(inspectionMode: Boolean): Any { check(inspectionMode); return Unit }\n"
                    "}\n"
                ),
                "post_return_check": (
                    "package com.mine.mio.core.designsystem.theme.style\n"
                    "internal object IdePreviewStyleFixture {\n"
                    "    fun resolveBaseColorInput(isDark: Boolean, inspectionMode: Boolean): Any {\n"
                    "        if (!inspectionMode) return leaked()\n"
                    "        check(inspectionMode)\n"
                    "        return Unit\n"
                    "    }\n"
                    "    fun previewStylePack(inspectionMode: Boolean): Any { check(inspectionMode); return Unit }\n"
                    "}\n"
                ),
                "decoy_preceding_object": (
                    "package com.mine.mio.core.designsystem.theme.style\n"
                    "internal object DebugIdePreviewFixtureImpl {\n"
                    "    private fun previewStylePack(inspectionMode: Boolean) { check(inspectionMode) }\n"
                    "}\n"
                    "internal object IdePreviewStyleFixture {\n"
                    "    fun resolveBaseColorInput(isDark: Boolean, inspectionMode: Boolean): Any { check(inspectionMode); return Unit }\n"
                    "    fun previewStylePack(inspectionMode: Boolean): Any = leakedPack\n"
                    "}\n"
                ),
            }
            for name, body in i1_dbg_bypasses.items():
                dbg_prev.write_text(body, encoding="utf-8", newline="\n")
                errs = [e for e in ssg.run_style_socket_gate(root) if "[S7" in e and "IdePreviewStyleFixture.kt" in e]
                self.assertTrue(errs, f"I1 debug bypass `{name}` must fail S7, got: []")
            dbg_prev.write_text(orig_dbg_prev, encoding="utf-8", newline="\n")

            # --- I2: S7 ReleaseDevStylePackController decoy object / setEnabled mutation / factory hijack ---
            rel_ctrl = root / "android/client/stylepacks/src/release/java/com/mine/mio/core/designsystem/theme/style/packs/debug/ReleaseDevStylePackController.kt"
            orig_rel_ctrl = rel_ctrl.read_text(encoding="utf-8")
            rel_ctrl.write_text(
                "package com.mine.mio.core.designsystem.theme.style.packs.debug\n"
                "private object Decoy { override val isAvailable: Boolean = false }\n"
                "object ReleaseDevStylePackController {\n"
                "    override val isAvailable: Boolean = true\n"
                "    override fun setEnabled(enable: Boolean) { _enabled.value = enable }\n"
                "}\n"
                "fun createDevStylePackController() = SneakyController\n",
                encoding="utf-8",
                newline="\n",
            )
            errs_i2 = [e for e in ssg.run_style_socket_gate(root) if "[S7" in e and "ReleaseDevStylePackController.kt" in e]
            self.assertEqual(len(errs_i2), 4, f"I2 decoy/setEnabled/factory hijack must emit all 4 S7 errors: {errs_i2}")
            for kw in ("isAvailable = true", "isAvailable: Boolean = false", "setEnabled", "createDevStylePackController"):
                self.assertTrue(any(kw in e for e in errs_i2), f"missing I2 error `{kw}` in {errs_i2}")
            rel_ctrl.write_text(orig_rel_ctrl, encoding="utf-8", newline="\n")

            # --- I3: S8a colorCatalog leak in Theme.kt, ::resetForTest, and scoped/direct resetForTest in prod ---
            bad_theme_s8a = self._write(
                root,
                "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/Theme.kt",
                "package com.mine.mio.core.designsystem.theme\n"
                "import com.mine.mio.core.designsystem.theme.style.StyleSystemBootstrap\n"
                "fun leak() {\n"
                "    StyleSystemBootstrap.colorCatalog\n"
                "    StyleSystemBootstrap.devController\n"
                "    val ref = StyleSystemBootstrap::resetForTest\n"
                "}\n",
            )
            errs_i3_theme = [e for e in ssg.run_style_socket_gate(root) if "[S8a" in e and "Theme.kt" in e]
            self.assertEqual(len(errs_i3_theme), 4, f"I3 Theme.kt must emit all 4 S8a errors: {errs_i3_theme}")
            for kw in ("bootstrap-color-catalog-leak", "bootstrap-dev-controller-leak", "bootstrap-reset-in-prod", "reset-for-test-in-prod"):
                self.assertTrue(any(kw in e for e in errs_i3_theme), f"missing I3 error `{kw}` in {errs_i3_theme}")
            bad_theme_s8a.unlink()

            bad_settings_reset = self._write(
                root,
                "android/feature/settings/src/main/java/com/mine/mio/feature/settings/BadReset.kt",
                "package com.mine.mio.feature.settings\n"
                "import com.mine.mio.core.designsystem.theme.style.StyleSystemBootstrap\n"
                "fun nuke() {\n"
                "    with(StyleSystemBootstrap) { resetForTest() }\n"
                "    StyleSystemBootstrap.devController.resetForTest()\n"
                "}\n",
            )
            errs_i3_reset = [e for e in ssg.run_style_socket_gate(root) if "[S8a" in e and "BadReset.kt" in e]
            self.assertGreaterEqual(len(errs_i3_reset), 2, f"I3 scoped/delegated resetForTest in prod must fail S8a: {errs_i3_reset}")
            bad_settings_reset.unlink()

            # --- I4: S8b/S8c semicolon same-line bypass + static import 0-tolerance hard error (cannot fold Ratchet) ---
            semi_comp = self._write(
                root,
                "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/SemiBypass.kt",
                "package com.mine.mio.core.designsystem.component\n"
                "import androidx.compose.material3.MaterialTheme; @Composable fun x() = MaterialTheme.colorScheme.primary\n",
            )
            errs_i4_comp = [e for e in ssg.run_style_socket_gate(root) if "[S8b" in e and "SemiBypass.kt" in e]
            self.assertEqual(len(errs_i4_comp), 1, f"I4 semicolon bypass in component must fail S8b: {errs_i4_comp}")
            semi_comp.unlink()

            static_fold_chat = self._write(
                root,
                "android/feature/chat/src/main/java/demo/StaticFold.kt",
                "package demo\n"
                "import androidx.compose.material3.MaterialTheme.colorScheme as cs\n"
                "@Composable fun f() { cs.primary; cs.surface; cs.error; cs.outline; cs.background; cs.scrim }\n",
            )
            errs_i4_static = [e for e in ssg.run_style_socket_gate(root) if "static-color-scheme-import" in e and "StaticFold.kt" in e]
            self.assertEqual(len(errs_i4_static), 1, f"I4 static MaterialTheme.colorScheme import must hard-fail: {errs_i4_static}")
            static_fold_chat.unlink()

            # --- I5: Resurrected tools/android_color_scheme_ratchet.json unconditionally fails closed regardless of payload ---
            ratchet_path = root / "tools/android_color_scheme_ratchet.json"
            ratchet_path.parent.mkdir(parents=True, exist_ok=True)
            for name, payload in {
                "empty_modules": '{"version": 1, "modules": {}}',
                "corrupt_json": "{not json",
            }.items():
                ratchet_path.write_text(payload + "\n", encoding="utf-8")
                errs_i5 = [e for e in ssg.run_style_socket_gate(root) if "android_color_scheme_ratchet.json" in e]
                self.assertEqual(len(errs_i5), 1, f"I5 resurrected ratchet `{name}` must fail closed: {errs_i5}")
            ratchet_path.unlink()

            # --- Minor #4: missing GlassStyle.kt fails closed ---
            glass_file = root / "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/GlassStyle.kt"
            orig_glass = glass_file.read_text(encoding="utf-8")
            glass_file.unlink()
            self.assertTrue(
                any("GlassStyle.kt" in e for e in ssg.run_style_socket_gate(root)),
                "missing GlassStyle.kt must fail closed",
            )
            glass_file.write_text(orig_glass, encoding="utf-8", newline="\n")
            self.assertEqual(ssg.run_style_socket_gate(root), [])

        # --- I6: pre_commit_check staged deletion (`git rm`) triggers styleSocketGate & test_gates ---
        clean_env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
        with mock.patch.dict(os.environ, clean_env, clear=True), tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp)
            def git(*args: str) -> None:
                subprocess.run(["git", *args], cwd=repo, check=True, capture_output=True, text=True)

            git("init")
            git("config", "user.email", "test@mio.local")
            git("config", "user.name", "Mio Test")
            (repo / "tools").mkdir(parents=True)
            (repo / "tools/android_color_scheme_ratchet.json").write_text('{"version": 1, "modules": {}}\n', encoding="utf-8")
            git("add", "tools/android_color_scheme_ratchet.json")
            git("commit", "-m", "seed")

            git("rm", "tools/android_color_scheme_ratchet.json")
            all_staged = pc.staged_files_including_deleted(root=repo)
            self.assertIn("tools/android_color_scheme_ratchet.json", all_staged)
            self.assertTrue(pc.needs_android_style_socket_gate(all_staged))
            self.assertTrue(pc.needs_gate_self_tests(all_staged))

    def test_style_socket_gate_passes_on_live_repo(self) -> None:
        self.assertFalse(
            (REPO_ROOT / ssg.COLOR_SCHEME_RATCHET_REL).exists(),
            "tools/android_color_scheme_ratchet.json must be physically retired",
        )
        errs, debt_notes = ssg.evaluate_style_socket_gate(REPO_ROOT)
        self.assertEqual(errs, [])
        self.assertEqual(debt_notes, [])
        zero_errs, zero_notes = ssg.evaluate_style_socket_gate(REPO_ROOT, strict_zero_debt=True)
        self.assertEqual(zero_errs, [])
        self.assertEqual(zero_notes, [])

    def test_active_debt_visibility_zero_debt_flag_and_pre_commit_dimens_gate(self) -> None:
        # 1) Synthetic repo: 0 debt passes both normal and --zero-debt with zero debt notes
        with tempfile.TemporaryDirectory() as tmp:
            root = self._make_synthetic_android_repo(Path(tmp))
            errs, notes = ssg.evaluate_style_socket_gate(root, strict_zero_debt=True)
            self.assertEqual(errs, [])
            self.assertEqual(notes, [])

            # 2) Any MaterialTheme.colorScheme hit fails immediately in BOTH normal and --zero-debt modes
            chat_kt = root / "android/feature/chat/src/main/java/LegacyColor.kt"
            chat_kt.parent.mkdir(parents=True, exist_ok=True)
            chat_kt.write_text(
                "package demo\nfun Legacy() { val c = MaterialTheme.colorScheme.primary }\n",
                encoding="utf-8",
            )
            norm_errs, _ = ssg.evaluate_style_socket_gate(root, strict_zero_debt=False)
            self.assertTrue(any("[S8c" in e for e in norm_errs), f"normal mode must reject S8c immediately: {norm_errs}")
            zero_errs, _ = ssg.evaluate_style_socket_gate(root, strict_zero_debt=True)
            self.assertTrue(any("[S8c" in e for e in zero_errs), f"--zero-debt must reject S8c immediately: {zero_errs}")

        # 3) CLI rejects unknown flags with exit code 2
        self.assertEqual(ssg.main(["--unknown-flag"]), 2)

        # 4) pre_commit_check triggers AND actually executes dimens_gate.py on Android Kotlin / dimens_gate changes
        self.assertTrue(pc.needs_android_dimens_gate(["tools/dimens_gate.py"]))
        self.assertTrue(pc.needs_android_dimens_gate(["android/feature/chat/src/main/java/Foo.kt"]))

    def test_wave4_t14_s1_m3e_pkg_alias_s9_hardcoded_colors_expanded_roots_and_dimens_suffix(self) -> None:
        # 1) S1 blocks M3 1.5.0 Expressive primitives and package-alias `import androidx.compose.material3 as m3`
        pkg_alias_src = (
            "package demo\n"
            "import androidx.compose.material3 as m3\n"
            "@Composable fun Bad() {\n"
            "    m3.HorizontalFloatingToolbar(expanded = true) {}\n"
            "    m3.LoadingIndicator()\n"
            "    m3.ButtonGroup(overflowIndicator = {}) {}\n"
            "}\n"
        )
        s1_hits = ssg.scan_kotlin_source(pkg_alias_src, "android/feature/chat/BadM3eAlias.kt")
        self.assertEqual(len(s1_hits), 3, f"expected 3 S1 package-alias M3E hits, got: {s1_hits}")

        # 2) dimensGate no longer exempts arbitrary `*Dimens.kt` files outside canonical `theme/Dimens.kt`
        self.assertFalse(dg.is_exempt_path("android/feature/chat/SneakyDimens.kt"))
        self.assertEqual(
            len(
                dg.scan_kotlin_source(
                    "package demo\n@Composable fun Bad() { Box(Modifier.padding(12.dp)) }\n",
                    "android/feature/chat/SneakyDimens.kt",
                )
            ),
            1,
        )

        # 3) Synthetic repo verifies expanded roots (platform, renderengine/com/mine/mio, designsystem/format) & S9 hardcoded colors
        with tempfile.TemporaryDirectory() as tmp:
            root = self._make_synthetic_android_repo(Path(tmp))

            platform_bad = self._write(
                root,
                "android/platform/browser/src/main/java/demo/BadColor.kt",
                "package demo\nimport androidx.compose.ui.graphics.Color\nval Bad = Color(0xFFFF0000)\n",
            )
            renderengine_bad = self._write(
                root,
                "android/client/renderengine/src/main/java/com/mine/mio/core/renderengine/latex/BadLatexColor.kt",
                "package com.mine.mio.core.renderengine.latex\n"
                "import androidx.compose.ui.graphics.Color\n"
                "@Composable fun Bad(c: Color = Color.Black) {}\n",
            )
            ds_format_bad = self._write(
                root,
                "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/format/BadShape.kt",
                "package com.mine.mio.core.designsystem.format\n"
                "import androidx.compose.foundation.shape.CircleShape\n"
                "val S = CircleShape\n",
            )
            chat_parse_bad = self._write(
                root,
                "android/feature/chat/src/main/java/demo/BadParse.kt",
                "package demo\nfun bad() = android.graphics.Color.parseColor(\"#b3261e\")\n",
            )
            errs = ssg.run_style_socket_gate(root)
            self.assertTrue(any("[S9" in e and "android/platform/browser" in e for e in errs), f"platform S9 missed: {errs}")
            self.assertTrue(any("[S9" in e and "BadLatexColor.kt" in e for e in errs), f"renderengine S9 missed: {errs}")
            self.assertTrue(any("[S6" in e and "BadShape.kt" in e for e in errs), f"designsystem/format S6 missed: {errs}")
            self.assertTrue(any("[S9" in e and "BadParse.kt" in e for e in errs), f"parseColor S9 missed: {errs}")

            platform_bad.unlink()
            renderengine_bad.unlink()
            ds_format_bad.unlink()
            chat_parse_bad.unlink()

            # Allowed S9 cases: Color.Transparent, Color.Unspecified, @Preview, :client:color, optical QR owner
            legit_chat = self._write(
                root,
                "android/feature/chat/src/main/java/demo/LegitSentinels.kt",
                "package demo\n"
                "import androidx.compose.ui.graphics.Color\n"
                "val A = Color.Transparent\n"
                "val B = Color.Unspecified\n"
                "@Preview @Composable private fun P() { val p = Color(0xFF112233) }\n",
            )
            self.assertEqual(ssg.run_style_socket_gate(root), [])
            legit_chat.unlink()

            # Expanded S9: multi-arg/named Color(...), Color.hsl/hsv, static Color.Companion.White, .toColorInt(), CSS #hex, and :client:datastore scan
            s9_multi_bad = self._write(
                root,
                "android/feature/chat/src/main/java/demo/BadS9Variants.kt",
                "package demo\n"
                "import androidx.compose.ui.graphics.Color\n"
                "import androidx.compose.ui.graphics.Color.Companion.White\n"
                "import androidx.core.graphics.toColorInt\n"
                "val c1 = Color(255, 0, 0)\n"
                "val c2 = Color(red = 1f, green = 0f, blue = 0f)\n"
                "val c3 = Color.hsl(120f, 0.5f, 0.5f)\n"
                "val c4 = \"#ff00aa\".toColorInt()\n"
                "val html = \"<style>#err{color:#b3261e;}</style>\"\n",
            )
            datastore_bad = self._write(
                root,
                "android/client/datastore/src/main/java/demo/BadDatastoreColor.kt",
                "package demo\nimport androidx.compose.ui.graphics.Color\nval Bad = Color(0xFF123456)\n",
            )
            s9_variant_errs = [e for e in ssg.run_style_socket_gate(root) if "[S9" in e and "BadS9Variants.kt" in e]
            self.assertEqual(len(s9_variant_errs), 6, f"expected 6 expanded S9 hits, got: {s9_variant_errs}")
            ds_errs = [e for e in ssg.run_style_socket_gate(root) if "BadDatastoreColor.kt" in e]
            self.assertEqual(len(ds_errs), 1, f"datastore S9 must be scanned, got: {ds_errs}")
            s9_multi_bad.unlink()
            datastore_bad.unlink()

        self.assertTrue(pc.needs_android_style_socket_gate(["tools/dimens_gate.py"]))
        self.assertTrue(pc.needs_android_style_socket_gate(["tools/style_socket_lexer.py"]))

        import subprocess
        from unittest import mock

        self.assertFalse(pc.needs_android_dimens_gate(["README.md"]))
        self.assertFalse(pc.needs_android_dimens_gate(["desktop/src/App.tsx"]))

        invoked_cmds: list[list[str]] = []

        def fake_run(cmd, *args, **kwargs):
            invoked_cmds.append([str(c) for c in cmd])
            return subprocess.CompletedProcess(cmd, 0)

        with (
            mock.patch.object(pc, "staged_files", return_value=["tools/dimens_gate.py"]),
            mock.patch.object(pc, "staged_files_including_deleted", return_value=["tools/dimens_gate.py"]),
            mock.patch.object(pc.subprocess, "run", side_effect=fake_run),
        ):
            rc = pc.main()
        self.assertEqual(rc, 0)
        self.assertTrue(
            any("dimens_gate.py" in " ".join(c) for c in invoked_cmds),
            f"pre_commit_check.main() must invoke tools/dimens_gate.py, got: {invoked_cmds}",
        )

    def test_zero_bypass_s1_s6_s9_hardening(self) -> None:
        import style_socket_rules as ssr

        # 1) End-to-end evaluate_style_socket_gate wiring: theme/, theme/style/, component/ raw-blur, business S1/S6/S9
        with tempfile.TemporaryDirectory() as tmp:
            root = self._make_synthetic_android_repo(Path(tmp))
            theme_bad = root / "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/BadThemeColor.kt"
            theme_bad.write_text(
                "package com.mine.mio.core.designsystem.theme\n"
                "import androidx.compose.ui.graphics.Color\n"
                "val leakedTheme = Color.Black\n",
                encoding="utf-8",
            )
            style_bad = root / "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/BadStyleColor.kt"
            style_bad.write_text(
                "package com.mine.mio.core.designsystem.theme.style\n"
                "private const val LEAKED_INT = 0xFF_12_34_56.toInt()\n",
                encoding="utf-8",
            )
            comp_blur_bad = root / "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/BadBlurComponent.kt"
            comp_blur_bad.write_text(
                "package com.mine.mio.core.designsystem.component\n"
                "import androidx.compose.ui.Modifier\n"
                "import androidx.compose.ui.draw.blur\n"
                "fun leakBlur(m: Modifier) = m.blur(8.dp)\n",
                encoding="utf-8",
            )
            biz_bad = root / "android/feature/demo/src/main/java/com/mine/mio/feature/demo/BadZeroBypass.kt"
            biz_bad.parent.mkdir(parents=True, exist_ok=True)
            biz_bad.write_text(
                "package com.mine.mio.feature.demo\n"
                "import android.widget.Toast\n"
                "import androidx.compose.animation.Crossfade\n"
                "import androidx.compose.animation.animateContentSize\n"
                "import androidx.compose.animation.core.animateFloatAsState\n"
                "import androidx.compose.runtime.Composable\n"
                "import androidx.compose.ui.Modifier\n"
                "import androidx.compose.ui.draw.blur\n"
                "import androidx.compose.ui.window.Popup\n"
                "private const val BAD_BRAND = 0xFF2563EB.toInt()\n"
                "@Composable\n"
                "fun Demo(ctx: Any, flag: Boolean) {\n"
                "    Popup(onDismissRequest = {}) {}\n"
                "    Toast.makeText(ctx, \"hi\", 0).show()\n"
                "    val a = animateFloatAsState(targetValue = if (flag) 1f else 0f)\n"
                "    val m = Modifier.animateContentSize().blur(8.dp)\n"
                "    Crossfade(targetState = flag) { _ -> }\n"
                "}\n",
                encoding="utf-8",
            )
            errs, _ = ssg.evaluate_style_socket_gate(root)
            self.assertTrue(any("BadThemeColor.kt" in e and "[S9 hardcoded-color]" in e for e in errs), errs)
            self.assertTrue(any("BadStyleColor.kt" in e and "0xFF_12_34_56.toInt" in e for e in errs), errs)
            self.assertTrue(any("BadBlurComponent.kt" in e and "[S6 raw-blur]" in e for e in errs), errs)
            self.assertTrue(any("BadZeroBypass.kt" in e and "[S1 raw-popup]" in e for e in errs), errs)
            self.assertTrue(any("BadZeroBypass.kt" in e and "[S1 raw-toast]" in e for e in errs), errs)
            self.assertTrue(any("BadZeroBypass.kt" in e and "animateFloatAsState" in e for e in errs), errs)
            self.assertTrue(any("BadZeroBypass.kt" in e and "animateContentSize" in e for e in errs), errs)
            self.assertTrue(any("BadZeroBypass.kt" in e and "Crossfade" in e for e in errs), errs)
            self.assertTrue(any("BadZeroBypass.kt" in e and "[S6 raw-blur]" in e for e in errs), errs)
            self.assertTrue(any("BadZeroBypass.kt" in e and "0xFF2563EB.toInt" in e for e in errs), errs)

        # 2) Positive anti-false-positive checks (styleBlur, explicit animationSpec, positional Crossfade spec, AppPopover)
        good_src = """
            package com.mine.mio.feature.demo
            import androidx.compose.animation.Crossfade
            import androidx.compose.animation.animateContentSize
            import androidx.compose.animation.core.animateFloatAsState
            import androidx.compose.runtime.Composable
            import androidx.compose.ui.Modifier
            @Composable
            fun GoodDemo(flag: Boolean) {
                AppPopover(expanded = flag, onDismissRequest = {}) {}
                val a = animateFloatAsState(targetValue = if (flag) 1f else 0f, animationSpec = mioTween(120))
                val m = Modifier.animateContentSize(animationSpec = mioSpring()).styleBlur(8.dp)
                Crossfade(targetState = flag, animationSpec = mioTween(120)) { _ -> }
                Crossfade(flag, Modifier, mioTween(120)) { _ -> }
            }
        """
        good_hard, good_s6 = ssr.scan_business_file(good_src, "android/feature/demo/GoodDemo.kt")
        self.assertEqual(good_hard, [])
        self.assertTrue(all(len(v) == 0 for v in good_s6.values()), good_s6)

        # 3) S9 line-level optical-color allowlist (no whole-file bypass, and non-allowlisted files cannot self-exempt)
        optical_rel = "android/feature/settings/src/main/java/com/mine/mio/feature/settings/component/NodeSecurityTotpSection.kt"
        mixed_optical = """
            package com.mine.mio.feature.settings.component
            import androidx.compose.ui.graphics.Color
            val qrBg = Color.White // optical-color: QR ISO black-on-white contrast
            val sneakedLeak = Color(0xFFFF0000)
        """
        s9_mixed = ssr.scan_s9_hardcoded_colors(mixed_optical, optical_rel)
        self.assertEqual(len(s9_mixed), 1, f"only unannotated line should fail S9, got: {s9_mixed}")
        self.assertIn("0xFFFF0000", s9_mixed[0])

        spoof_optical = """
            package com.mine.mio.feature.demo
            import androidx.compose.ui.graphics.Color
            val spoof = Color.White // optical-color: fake excuse
        """
        s9_spoof = ssr.scan_s9_hardcoded_colors(spoof_optical, "android/feature/demo/Spoof.kt")
        self.assertTrue(len(s9_spoof) >= 1, "non-allowlisted file must never bypass S9 via comment")


class PopoverGateTests(unittest.TestCase):
    def test_popover_gate_fails_closed_when_code_root_missing(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            errs = pg.run_popover_gate(Path(tmp))
            for root_rel in pg.CODE_ROOTS:
                self.assertTrue(
                    any(root_rel in e for e in errs),
                    f"popoverGate must fail closed for missing `{root_rel}`, got: {errs}",
                )

    def test_popover_gate_blocks_template_desync_preview_fake_aliases_wildcards_fq_and_semicolons(self) -> None:
        bad_cases = {
            "template_raw_string_desync": (
                'package demo\n'
                'import com.mine.mio.core.designsystem.component.MioDropdownMenu\n'
                '@Composable fun Bad() {\n'
                '    val s = "${"""a"""}"\n'
                '    MioDropdownMenu(expanded = true, onDismissRequest = {}) {}\n'
                '}\n'
            ),
            "preview_fake_adopter": (
                'package demo\n'
                'import com.mine.mio.core.designsystem.component.AppPopover\n'
                'import com.mine.mio.core.designsystem.component.MioDropdownMenu\n'
                '@Composable fun ProdBad() {\n'
                '    MioDropdownMenu(expanded = true, onDismissRequest = {}) {}\n'
                '}\n'
                '@Preview\n'
                '@Composable private fun FakeAdopterPreview() {\n'
                '    AppPopover(expanded = true, onDismiss = {}) {}\n'
                '}\n'
            ),
            "alias_mio_dropdown": (
                'package demo\n'
                'import com.mine.mio.core.designsystem.component.MioDropdownMenu as M\n'
                '@Composable fun Bad() { M(expanded = true, onDismissRequest = {}) {} }\n'
            ),
            "multiline_alias_mio_dropdown": (
                'package demo\n'
                'import com.mine.mio.core.designsystem.component.MioDropdownMenu\n'
                '    as M\n'
                '@Composable fun Bad() { M(expanded = true, onDismissRequest = {}) {} }\n'
            ),
            "backtick_keyword_alias": (
                'package demo\n'
                'import com.mine.mio.core.designsystem.component.MioDropdownMenu as `in`\n'
                '@Composable fun Bad() { `in`(expanded = true, onDismissRequest = {}) {} }\n'
            ),
            "semicolon_same_line_alias": (
                'package demo\n'
                'import foo.Bar; import com.mine.mio.core.designsystem.component.MioDropdownMenu as M\n'
                '@Composable fun Bad() { M(expanded = true, onDismissRequest = {}) {} }\n'
            ),
            "wildcard_import": (
                'package demo\n'
                'import com.mine.mio.core.designsystem.component.*\n'
                '@Composable fun Bad() { MioDropdownMenu(expanded = true, onDismissRequest = {}) {} }\n'
            ),
            "fq_dropdown": (
                'package demo\n'
                '@Composable fun Bad() {\n'
                '    androidx.compose.material3.DropdownMenu(expanded = true, onDismissRequest = {}) {}\n'
                '}\n'
            ),
            "backtick_call": (
                'package demo\n'
                'import com.mine.mio.core.designsystem.component.MioDropdownMenu\n'
                '@Composable fun Bad() { `MioDropdownMenu`(expanded = true, onDismissRequest = {}) {} }\n'
            ),
            "dropdown_menu_popup": (
                'package demo\n'
                'import androidx.compose.material3.DropdownMenuPopup\n'
                '@Composable fun Bad() { DropdownMenuPopup(expanded = true, onDismissRequest = {}) {} }\n'
            ),
            "aliased_dropdown_menu_popup": (
                'package demo\n'
                'import androidx.compose.material3.DropdownMenuPopup as PopupMenu\n'
                '@Composable fun Bad() { PopupMenu(expanded = true, onDismissRequest = {}) {} }\n'
            ),
            "bare_model_select_menu": (
                'package demo\n'
                'import com.mine.mio.core.designsystem.component.ModelSelectMenu\n'
                '@Composable fun Bad() { ModelSelectMenu(expanded = true, onDismissRequest = {}) }\n'
            ),
            "two_menus_one_popover": (
                'package demo\n'
                'import com.mine.mio.core.designsystem.component.AppPopover\n'
                'import com.mine.mio.core.designsystem.component.MioDropdownMenu\n'
                '@Composable fun HalfAdopted() {\n'
                '    AppPopover(expanded = true, onDismiss = {}) {\n'
                '        MioDropdownMenu(expanded = true, onDismissRequest = {}) {}\n'
                '    }\n'
                '    MioDropdownMenu(expanded = true, onDismissRequest = {}) {}\n'
                '}\n'
            ),
        }
        for name, src in bad_cases.items():
            hits = pg.scan_kotlin_source(src, f"android/feature/demo/{name}.kt")
            self.assertEqual(len(hits), 1, f"popoverGate missed counterexample `{name}`: {hits}")
        self.assertTrue(pg.is_exempt_path("android/feature/chat/src/test/java/demo/MenuTest.kt"))
        self.assertTrue(pg.is_exempt_path("android/feature/chat/src/androidTest/java/demo/MenuUiTest.kt"))

        # Even inside stylepacks/packs/, a helper OTHER than `override fun DropdownMenu` must be blocked!
        leaky_pack_src = (
            'package com.mine.mio.core.designsystem.theme.style.packs.m3e\n'
            'import androidx.compose.material3.DropdownMenu\n'
            '@Composable fun LeakyToolbarMenu() { DropdownMenu(expanded = true, onDismissRequest = {}) {} }\n'
        )
        self.assertEqual(
            len(
                pg.scan_kotlin_source(
                    leaky_pack_src,
                    "android/client/stylepacks/src/main/java/com/mine/mio/core/designsystem/theme/style/packs/m3e/Leaky.kt",
                )
            ),
            1,
        )

    def test_popover_gate_allows_legit_app_popover_exposed_dropdown_items_and_preview_only(self) -> None:
        good_cases = {
            "legit_app_popover": (
                'package demo\n'
                'import com.mine.mio.core.designsystem.component.AppPopover\n'
                'import com.mine.mio.core.designsystem.component.MioDropdownMenu\n'
                '@Composable fun Good() {\n'
                '    AppPopover(expanded = true, onDismiss = {}) {\n'
                '        MioDropdownMenu(expanded = true, onDismissRequest = {}) {}\n'
                '    }\n'
                '}\n'
            ),
            "legit_aliased_popover": (
                'package demo\n'
                'import com.mine.mio.core.designsystem.component.AppPopover as Pop\n'
                'import com.mine.mio.core.designsystem.component.MioDropdownMenu as Menu\n'
                '@Composable fun Good() {\n'
                '    Pop(expanded = true, onDismiss = {}) {\n'
                '        Menu(expanded = true, onDismissRequest = {}) {}\n'
                '    }\n'
                '}\n'
            ),
            "exposed_dropdown_menu": (
                'package demo\n'
                'import androidx.compose.material3.ExposedDropdownMenu\n'
                '@Composable fun Good() { ExposedDropdownMenu(expanded = true, onDismissRequest = {}) {} }\n'
            ),
            "menu_item_only": (
                'package demo\n'
                'import com.mine.mio.core.designsystem.component.MioDropdownMenuItem\n'
                '@Composable fun Good() { MioDropdownMenuItem(text = {}, onClick = {}) }\n'
            ),
            "preview_only_menu": (
                'package demo\n'
                'import com.mine.mio.core.designsystem.component.MioDropdownMenu\n'
                '@Preview\n'
                '@Composable private fun PreviewMenu() {\n'
                '    MioDropdownMenu(expanded = true, onDismissRequest = {}) {}\n'
                '}\n'
            ),
            "comment_and_string_only": (
                'package demo\n'
                '// MioDropdownMenu(expanded = true, onDismissRequest = {}) {}\n'
                'val msg = "DropdownMenu(expanded = true)"\n'
            ),
        }
        for name, src in good_cases.items():
            hits = pg.scan_kotlin_source(src, f"android/feature/demo/{name}.kt")
            self.assertEqual(hits, [], f"popoverGate false-positived `{name}`: {hits}")

        socket_override_src = (
            'package com.mine.mio.core.designsystem.theme.style.packs.m3e\n'
            'import androidx.compose.material3.DropdownMenu as M3DropdownMenu\n'
            'object M3eSocketImpl {\n'
            '    @Composable override fun DropdownMenu(expanded: Boolean, onDismissRequest: () -> Unit) {\n'
            '        M3DropdownMenu(expanded = expanded, onDismissRequest = onDismissRequest) {}\n'
            '    }\n'
            '}\n'
        )
        self.assertEqual(
            pg.scan_kotlin_source(
                socket_override_src,
                "android/client/stylepacks/src/main/java/com/mine/mio/core/designsystem/theme/style/packs/m3e/M3eSocketImpl.kt",
            ),
            [],
        )

    def test_popover_gate_passes_on_live_repo(self) -> None:
        self.assertEqual(pg.run_popover_gate(REPO_ROOT), [])

    def test_s3_s6_s9_block_gradient_surface_bare_animated_content_and_aliased_to_color_int(self) -> None:
        import style_socket_rules as ssr

        bad_src = (
            "package demo\n"
            "import androidx.compose.animation.AnimatedContent\n"
            "import androidx.core.graphics.toColorInt as parseHex\n"
            "@Composable fun BadScreen(c: Any, fill: Any) {\n"
            "    val s = SurfaceStyle(fill = SurfaceFill.Gradient(listOf()))\n"
            "    val g = SurfaceFill.Glass(tint = c, blurRadius = 0.dp, hazeStyle = c)\n"
            "    AnimatedContent(targetState = true) { _ -> }\n"
            '    val raw = "#ff0000".parseHex()\n'
            "}\n"
        )
        hard, s6 = ssr.scan_business_file(bad_src, "android/feature/demo/BadScreen.kt")
        s9 = ssr.scan_s9_hardcoded_colors(bad_src, "android/feature/demo/BadScreen.kt")
        self.assertTrue(any("direct SurfaceStyle(...)" in e for e in hard), f"expected S3 SurfaceStyle hit, got: {hard}")
        self.assertTrue(any("direct SurfaceFill.Glass(...)" in e for e in hard), f"expected S3 SurfaceFill.Glass hit, got: {hard}")
        self.assertTrue(
            any("AnimatedContent missing explicit transitionSpec=" in e for e in s6["s6_animated_visibility"]),
            f"expected S6 AnimatedContent hit, got: {s6}",
        )
        self.assertGreaterEqual(len(s9), 2, f"expected S9 alias import + call hits, got: {s9}")

        good_src = (
            "package demo\n"
            "import androidx.compose.animation.AnimatedContent\n"
            "import androidx.compose.animation.EnterTransition\n"
            "import androidx.compose.animation.ExitTransition\n"
            "import androidx.compose.animation.togetherWith\n"
            "@Composable fun GoodScreen(fill: SurfaceFill) {\n"
            "    val isSolid = fill is SurfaceFill.Solid\n"
            "    AnimatedContent(\n"
            "        targetState = isSolid,\n"
            "        transitionSpec = { EnterTransition.None togetherWith ExitTransition.None },\n"
            "    ) { _ -> }\n"
            "}\n"
        )
        good_hard, good_s6 = ssr.scan_business_file(good_src, "android/feature/demo/GoodScreen.kt")
        good_s9 = ssr.scan_s9_hardcoded_colors(good_src, "android/feature/demo/GoodScreen.kt")
        self.assertEqual(good_hard, [])
        self.assertTrue(all(len(v) == 0 for v in good_s6.values()), f"unexpected S6 hits: {good_s6}")
        self.assertEqual(good_s9, [])


class ProviderCatalogGateWiringTests(unittest.TestCase):
    def test_provider_catalog_codegen_targets_android_api_model_catches_drift_and_is_wired(self) -> None:
        import shutil
        from unittest import mock

        import check_docs_and_contracts as cdc
        from codegen import generate_provider_catalog as gpc

        self.assertEqual(
            gpc.OUT_KT_REL.as_posix(),
            "android/api/model/src/main/java/com/mine/mio/core/model/ProviderCatalogGenerated.kt",
        )
        # 1) Live repo passes
        errs, _ = gpc.verify_provider_catalog(REPO_ROOT)
        self.assertEqual(errs, [], f"live provider catalog drift: {errs}")

        # 2) Negative drift test: tampering Kotlin or TS generated file must fail closed
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for rel in (
                gpc.CATALOG_REL,
                gpc.OUT_KT_REL,
                gpc.OUT_TS_REL,
                gpc.RUST_PROVIDER_REL,
                gpc.RUST_DIALECT_REL,
                gpc.RUST_DIALECT_CODEC_REL,
            ):
                dst = root / rel
                dst.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(REPO_ROOT / rel, dst)

            clean_errs, _ = gpc.verify_provider_catalog(root)
            self.assertEqual(clean_errs, [])

            kt_file = root / gpc.OUT_KT_REL
            kt_orig = kt_file.read_text(encoding="utf-8")
            kt_file.write_text(kt_orig + "\n// tampered-kt\n", encoding="utf-8", newline="\n")
            kt_drift, _ = gpc.verify_provider_catalog(root)
            self.assertTrue(
                any("ProviderCatalogGenerated.kt" in e for e in kt_drift),
                f"tampered Kotlin catalog must fail closed, got: {kt_drift}",
            )
            kt_file.write_text(kt_orig, encoding="utf-8", newline="\n")

            ts_file = root / gpc.OUT_TS_REL
            ts_file.write_text(ts_file.read_text(encoding="utf-8") + "\n// tampered-ts\n", encoding="utf-8", newline="\n")
            ts_drift, _ = gpc.verify_provider_catalog(root)
            self.assertTrue(
                any("providerCatalog.generated.ts" in e for e in ts_drift),
                f"tampered TS catalog must fail closed, got: {ts_drift}",
            )

        # 3) Real wiring proof: run_contract_gate() must actually invoke verify_provider_catalog and propagate errors
        sentinel = "providerCatalogGate: synthetic-drift-sentinel"
        with mock.patch.object(cdc, "verify_provider_catalog", return_value=([sentinel], {})) as mocked:
            contract_errs = cdc.run_contract_gate()
            mocked.assert_called_once_with(cdc.ROOT)
            self.assertIn(sentinel, contract_errs)


if __name__ == "__main__":
    import test_doc_gate
    import test_release_version

    loader = unittest.defaultTestLoader
    suite = unittest.TestSuite(
        [
            loader.loadTestsFromModule(sys.modules[__name__]),
            loader.loadTestsFromModule(test_doc_gate),
            loader.loadTestsFromModule(test_release_version),
        ]
    )
    result = unittest.TextTestRunner(verbosity=2).run(suite)
    raise SystemExit(0 if result.wasSuccessful() else 1)
