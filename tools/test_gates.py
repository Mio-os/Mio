#!/usr/bin/env python3
"""Positive & negative (counterexample) self-tests for Mio's mechanical gates.

Prevents "placebo gates" (rules documented in comments but omitted in code, overly broad
file-wide keyword matches, or missed directory roots like `core/platforms/`).
"""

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
import dimens_gate as dg
import hygiene_gate as hg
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

    def test_android_style_socket_trigger_matches_new_android_prefix(self) -> None:
        self.assertTrue(pc.needs_android_style_socket_gate(["android/feature/chat/Demo.kt"]))
        self.assertTrue(pc.needs_android_style_socket_gate([r"android\feature\chat\Demo.kt"]))
        self.assertTrue(pc.needs_android_style_socket_gate(["android/app/src/main/Main.kt"]))
        self.assertTrue(pc.needs_android_style_socket_gate(["android/client/designsystem/Foo.kt"]))
        self.assertFalse(pc.needs_android_style_socket_gate(["feature/chat/Demo.kt"]))
        self.assertFalse(pc.needs_android_style_socket_gate(["android/api/model/Foo.kt"]))
        self.assertFalse(pc.needs_android_style_socket_gate(["desktop/src/App.tsx"]))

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
            (root / "CLAUDE.md").write_text("# AGENTS\n", encoding="utf-8")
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
    def test_modular_section_requires_module_readme_and_child_indexing(self) -> None:
        import check_docs_and_contracts as cdc

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "CLAUDE.md").write_text("# CLAUDE\n", encoding="utf-8")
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
        self.assertEqual(ssg.CODE_ROOTS, ("android/app", "android/feature", "android/client"))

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

    def test_style_socket_gate_passes_on_live_repo(self) -> None:
        self.assertEqual(ssg.run_style_socket_gate(REPO_ROOT), [])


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
