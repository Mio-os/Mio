#!/usr/bin/env python3
"""Positive & negative (counterexample) self-tests for Mio's mechanical gates.

Prevents "placebo gates" (rules documented in comments but omitted in code, overly broad
file-wide keyword matches, or missed directory roots like `core-rs/platforms/`).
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

import hygiene_gate as hg
import pre_commit_check as pc
import schema_contract_gate as scg


class PreCommitGateTests(unittest.TestCase):
    def test_forbidden_paths_blocks_secrets_bytecode_and_tsbuildinfo(self) -> None:
        errors: list[str] = []
        pc.check_forbidden_paths(
            [
                "keystore/mio-release.jks",
                "sub/keystore/secret.pem",
                "tools/__pycache__/hygiene_gate.cpython-313.pyc",
                "desktop/tsconfig.tsbuildinfo",
                "core-rs/crates/mio-kernel/src/lib.rs",
            ],
            errors,
        )
        self.assertEqual(len(errors), 4, f"expected 4 blocked paths, got: {errors}")
        self.assertTrue(any("keystore" in e for e in errors))
        self.assertTrue(any("pyc" in e or "__pycache__" in e for e in errors))
        self.assertTrue(any("tsbuildinfo" in e for e in errors))

    def test_line_limits_enforce_hard_cap_and_emit_85_percent_warnings(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "core-rs" / "crates" / "demo" / "src").mkdir(parents=True)
            (root / "feature" / "demo").mkdir(parents=True)

            # 1. Production Rust 700 lines + 200 test lines -> allowed, emits 85% warning
            rs_warn = root / "core-rs/crates/demo/src/warn.rs"
            rs_warn.write_text(
                "\n".join(["fn a() {}"] * 700 + ["#[cfg(test)]", "mod tests {"] + ["// t"] * 200),
                encoding="utf-8",
            )
            # 2. Production Rust 805 lines -> hard error
            rs_fail = root / "core-rs/crates/demo/src/fail.rs"
            rs_fail.write_text("\n".join(["fn a() {}"] * 805), encoding="utf-8")
            # 3. Production Kotlin 530 lines -> allowed, emits 85% warning
            kt_warn = root / "feature/demo/Warn.kt"
            kt_warn.write_text("\n".join(["val x = 1"] * 530), encoding="utf-8")
            # 4. Production Kotlin 605 lines -> hard error
            kt_fail = root / "feature/demo/Fail.kt"
            kt_fail.write_text("\n".join(["val x = 1"] * 605), encoding="utf-8")

            errors: list[str] = []
            warnings: list[str] = []
            pc.check_staged_line_limits(
                [
                    "core-rs/crates/demo/src/warn.rs",
                    "core-rs/crates/demo/src/fail.rs",
                    "feature/demo/Warn.kt",
                    "feature/demo/Fail.kt",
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
            crate_file = root / "core-rs/crates/demo/src/lib.rs"
            plat_file = root / "core-rs/platforms/desktop/src/guard.rs"
            test_only_file = root / "core-rs/platforms/windows/src/job.rs"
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
        hg._check_viewmodel_skeleton_combine("feature/demo/DemoViewModel.kt", bad_multi, errs1)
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
        hg._check_viewmodel_skeleton_combine("feature/workenv/WorkEnvBadViewModel.kt", bad_flatmap, errs2)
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
        hg._check_viewmodel_skeleton_combine("feature/workenv/GoodViewModel.kt", good_vm, errs3)
        self.assertEqual(errs3, [], f"H4 must allow guarded flows, got: {errs3}")

    def test_h5_and_h6_catch_prod_temp_dir_and_raw_zero_clamp_while_allowing_safe_patterns(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            bad_rs = root / "core-rs/crates/demo/src/bad.rs"
            good_rs = root / "core-rs/crates/demo/src/good.rs"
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
        hg._check_dialog_lowest_surface("feature/chat/src/main/java/BadDialog.kt", bad_dialog, errors)
        hg._check_dialog_lowest_surface("feature/chat/src/main/java/GoodDialog.kt", good_dialog, errors)
        hg._check_dialog_lowest_surface("feature/settings/src/main/java/ThemePaletteGroups.kt", bad_dialog, errors)
        self.assertEqual(len(errors), 1, f"expected exactly 1 H7 error, got: {errors}")
        self.assertIn("H7", errors[0])
        self.assertIn("BadDialog.kt", errors[0])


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


class AstGateTests(unittest.TestCase):
    def test_ast_gate_catches_negative_rust_kotlin_ts_samples_and_allows_positive(self) -> None:
        import shutil
        import ast_gate as ag

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            shutil.copytree(REPO_ROOT / "tools" / "ast-rules", root / "tools" / "ast-rules")

            # Negative Rust sample: stderr(null), temp_dir, contains("gemini"), raw clamp(1)
            bad_rs = root / "core-rs/crates/mio-kernel/src/bad.rs"
            bad_rs.parent.mkdir(parents=True)
            bad_rs.write_text(
                'fn bad(mut cmd: Command, s: &str, args: &Value) {\n'
                '    cmd.stderr(Stdio::null());\n'
                '    let _ = std::env::temp_dir();\n'
                '    if s.contains("gemini") {}\n'
                '    let _ = arg_usize(args, "n").unwrap_or(1).clamp(1, 10);\n'
                '}\n',
                encoding="utf-8",
            )
            # Positive Rust sample: best-effort, temp-dir-ok, cfg(test), opt_positive_usize
            good_rs = root / "core-rs/crates/mio-kernel/src/good.rs"
            good_rs.write_text(
                'fn good(mut cmd: Command, args: &Value) {\n'
                '    cmd.stderr(Stdio::null()); // best-effort: probe\n'
                '    let _ = std::env::temp_dir(); // temp-dir-ok: fallback\n'
                '    let _ = opt_positive_usize(args, "n");\n'
                '}\n'
                '#[cfg(all(test, target_os = "windows"))]\n'
                'mod tests {\n'
                '    fn t(mut cmd: Command) { cmd.stderr(Stdio::null()); let _ = std::env::temp_dir(); }\n'
                '}\n',
                encoding="utf-8",
            )

            # Negative Kotlin sample: OS branch in core, Path.of, empty catch, 7-level nesting
            bad_kt = root / "core/workenv/src/main/java/Bad.kt"
            bad_kt.parent.mkdir(parents=True)
            bad_kt.write_text(
                'fun bad(osName: String, a: Boolean) {\n'
                '    if (osName == "Android") {\n'
                '        val p = Path.of("x")\n'
                '        try { work() } catch (e: Exception) {}\n'
                '        if (a) { if (a) { if (a) { if (a) { if (a) { if (a) { work() } } } } } }\n'
                '    }\n'
                '}\n',
                encoding="utf-8",
            )
            # Negative Kotlin dialog surfaceContainerLowest
            bad_dlg = root / "feature/chat/src/main/java/BadDialog.kt"
            bad_dlg.parent.mkdir(parents=True)
            bad_dlg.write_text(
                'fun BadDialog() { val c = scheme.surfaceContainerLowest }\n',
                encoding="utf-8",
            )

            # Negative TS sample: scattered TAURI, COMFYUI, `: any` annotation, multi-param `: any`, nested `any[]`/`Record<string, any>`, and `as any` in api/
            bad_ts = root / "desktop/src/api/bad.ts"
            bad_ts.parent.mkdir(parents=True)
            bad_ts.write_text(
                'export const leaked: any = 1;\n'
                'export const arr: any[] = [];\n'
                'export const rec: Record<string, any> = {};\n'
                'export function bad(p: string, y: any, x: unknown) {\n'
                '    const t = "__TAURI_INTERNALS__" in window;\n'
                '    const c = p === "COMFYUI";\n'
                '    return (x as any) && t && c && y && arr && rec;\n'
                '}\n',
                encoding="utf-8",
            )

            rs_bad = ag.run_ast_gate(root, bad_rs)
            rs_ids = {f["ruleId"] for f in rs_bad}
            self.assertTrue(
                {
                    "mio-rs-no-stderr-null",
                    "mio-rs-no-temp-dir-in-crates",
                    "mio-rs-no-gemini-substring-guess",
                    "mio-rs-no-raw-clamp-one-on-args",
                }.issubset(rs_ids),
                f"missing Rust AST rules, got {rs_ids}",
            )
            self.assertEqual(ag.run_ast_gate(root, good_rs), [])

            kt_bad = ag.run_ast_gate(root, bad_kt)
            kt_ids = {f["ruleId"] for f in kt_bad}
            self.assertTrue(
                {
                    "mio-kt-no-os-branch-in-core",
                    "mio-kt-no-path-of-api34",
                    "mio-kt-no-empty-catch",
                    "mio-ast-kotlin-max-nesting",
                }.issubset(kt_ids),
                f"missing Kotlin AST rules, got {kt_ids}",
            )

            dlg_bad = ag.run_ast_gate(root, bad_dlg)
            self.assertTrue(any(f["ruleId"] == "mio-kt-no-dialog-surface-lowest" for f in dlg_bad))

            ts_bad = ag.run_ast_gate(root, bad_ts)
            ts_ids = {f["ruleId"] for f in ts_bad}
            self.assertTrue(
                {
                    "mio-ts-no-scattered-tauri-detect",
                    "mio-ts-no-scattered-comfyui-branch",
                    "mio-ts-no-raw-any-in-api-boundary",
                }.issubset(ts_ids),
                f"missing TS AST rules, got {ts_ids}",
            )
            any_hits = [f for f in ts_bad if f["ruleId"] == "mio-ts-no-raw-any-in-api-boundary"]
            self.assertGreaterEqual(len(any_hits), 5, f"expected `: any` var, `any[]`, `Record<string, any>`, `: any` param, and `as any` to all fire, got {any_hits}")


class FullSurfaceCoverageTests(unittest.TestCase):
    def test_live_100_percent_surface_green_and_catches_untracked_dto_or_route(self) -> None:
        import copy
        import json
        import full_contract_coverage_gate as fcg

        errs, stats = fcg.verify_full_surface(REPO_ROOT)
        self.assertEqual(errs, [], f"live fullSurfaceGate failed: {errs}")
        self.assertGreaterEqual(stats["rustModelTypes"], 290)
        self.assertGreaterEqual(stats["rustRoutes"], 250)

        # Negative counterexample 1: deleting one DTO from registry MUST fail red
        reg = json.loads((REPO_ROOT / "docs" / "specs" / "full_surface_registry.json").read_text(encoding="utf-8"))
        reg_missing_dto = copy.deepcopy(reg)
        dropped_dto = next(iter(reg_missing_dto["modelTypes"].keys()))
        del reg_missing_dto["modelTypes"][dropped_dto]
        errs_dto, _ = fcg.verify_full_surface(REPO_ROOT, registry_override=reg_missing_dto, check_ts_freshness=False)
        self.assertTrue(any(dropped_dto in e for e in errs_dto), f"expected missing DTO failure, got {errs_dto}")

        # Negative counterexample 2: deleting one HTTP route from registry MUST fail red
        reg_missing_route = copy.deepcopy(reg)
        dropped_route = next(iter(reg_missing_route["httpRoutes"].keys()))
        del reg_missing_route["httpRoutes"][dropped_route]
        errs_rt, _ = fcg.verify_full_surface(REPO_ROOT, registry_override=reg_missing_route, check_ts_freshness=False)
        self.assertTrue(any(dropped_route in e for e in errs_rt), f"expected missing route failure, got {errs_rt}")

        # Negative counterexample 3: `#[cfg(test)]` mock routes MUST NOT leak into production route discovery
        with tempfile.TemporaryDirectory() as tmp:
            srv_src = Path(tmp) / "src"
            routes_dir = srv_src / "routes"
            routes_dir.mkdir(parents=True)
            (srv_src / "lib.rs").write_text(
                'pub fn app() { Router::new().route("/api/v1/real-prod", get(h)); }\n'
                '#[cfg(test)]\n'
                'mod tests {\n'
                '    fn mock() { Router::new().route("/chat/completions", post(h)); }\n'
                '}\n',
                encoding="utf-8",
            )
            discovered = [r["path"] for r in fcg.discover_rust_routes(routes_dir)]
            self.assertEqual(discovered, ["/api/v1/real-prod"])

    def test_codegen_serialize_optionality_struct_default_flatten_and_hashset(self) -> None:
        sys.path.insert(0, str(REPO_ROOT / "tools" / "codegen"))
        import generate_ts_contracts as g

        with tempfile.TemporaryDirectory() as tmp:
            src_dir = Path(tmp)
            (src_dir / "sample.rs").write_text(
                '#[derive(Serialize, Deserialize)]\n'
                '#[serde(rename_all = "camelCase", default)]\n'
                'pub struct SampleCfg {\n'
                '    pub name: String,\n'
                '    #[serde(skip_serializing_if = "Vec::is_empty")]\n'
                '    pub tags: std::collections::HashSet<String>,\n'
                '    pub opt_set: std::collections::BTreeSet<Option<String>>,\n'
                '    #[serde(flatten)]\n'
                '    pub extra: Map<String, Value>,\n'
                '}\n'
                '#[derive(Serialize, Deserialize)]\n'
                'pub struct StrictNoDefault {\n'
                '    #[serde(rename = "default")]\n'
                '    pub def_key: String,\n'
                '}\n',
                encoding="utf-8",
            )
            specs = g.discover_mio_model_types(src_dir)
            ts_out = g.render_ts(specs)
            # Serialized interface: `name` required, `tags` optional via skip_serializing_if, qualified HashSet/BTreeSet
            self.assertIn("export interface SampleCfg {", ts_out)
            self.assertIn("  name: string;", ts_out)
            self.assertIn("  tags?: string[];", ts_out)
            self.assertIn("  optSet: Array<string | null>;", ts_out)
            # Flatten-safe Input interface generated directly (never Omit) with struct-level default applied
            self.assertIn("export interface SampleCfgInput {", ts_out)
            self.assertIn("  name?: string;", ts_out)
            self.assertIn("  optSet?: Array<string | null>;", ts_out)
            self.assertEqual(ts_out.count("[extra: string]: unknown;"), 2)
            # `#[serde(rename = "default")]` must NOT trigger `default` flag or emit `*Input`
            self.assertIn("  default: string;", ts_out)
            self.assertNotIn("export interface StrictNoDefaultInput", ts_out)

            # Negative: colliding `*Input` struct name MUST raise ValueError
            (src_dir / "collide.rs").write_text(
                '#[derive(Serialize, Deserialize)]\n'
                'pub struct Foo { #[serde(default)] pub a: String }\n'
                '#[derive(Serialize, Deserialize)]\n'
                'pub struct FooInput { pub b: String }\n',
                encoding="utf-8",
            )
            with self.assertRaises(ValueError):
                g.render_ts(g.discover_mio_model_types(src_dir))

    def test_schema_contract_gate_ts_ast_extractor_positive_and_negative(self) -> None:
        import schema_contract_gate as scg

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            gen = root / "api" / "generated" / "mioModel.generated.ts"
            gen.parent.mkdir(parents=True)
            gen.write_text(
                "export interface ChatSession {\n"
                "  id: string;\n"
                "  title: string;\n"
                "  config?: JsonValue | null;\n"
                "}\n",
                encoding="utf-8",
            )
            api = root / "api" / "types.ts"
            api.write_text(
                'import type * as M from "./generated/mioModel.generated";\n'
                'export type { ChatSession as AliasedSession } from "./generated/mioModel.generated.ts";\n'
                'export type SingleLineOk = Omit<M.ChatSession, "config"> & { config?: { nested: string } | null };\n'
                "export type DroppedWithSingleQuotes = Omit<M.ChatSession, 'title'> & { config?: string | null };\n",
                encoding="utf-8",
            )
            # Positive: aliased re-export resolves original `ChatSession`, single-line & nested object keeps only depth-1 keys
            self.assertEqual(scg._extract_ts_interface_fields(root, "api/types.ts", "AliasedSession"), {"id", "title", "config"})
            self.assertEqual(scg._extract_ts_interface_fields(root, "api/types.ts", "SingleLineOk"), {"id", "title", "config"})
            # Negative: single-quoted Omit<'title'> MUST drop `title` (never silently pass green!)
            self.assertEqual(scg._extract_ts_interface_fields(root, "api/types.ts", "DroppedWithSingleQuotes"), {"id", "config"})


class AntigravityHooksTests(unittest.TestCase):
    def test_pre_post_session_stop_and_global_hooks_positive_and_negative(self) -> None:
        import json
        import shutil
        sys.path.insert(0, str(REPO_ROOT / "tools" / "agent-hooks"))
        import pre_tool_guard as pre_h
        import post_tool_ast as post_h
        import session_start as sess_h
        import stop_manifest_guard as stop_h

        # 1. PreToolUse: blocks git push, reversed clean/rm flags, generated TS edits, keystore, and evolve worktree gate tampering
        for bad_cmd in ("git push origin main", "git clean -df", "git clean -f -d", "rm -fr /"):
            self.assertEqual(
                pre_h.evaluate_pre_tool({"toolCall": {"name": "run_command", "args": {"CommandLine": bad_cmd}}}).get("decision"),
                "deny",
                f"expected deny for {bad_cmd}",
            )
        self.assertEqual(
            pre_h.evaluate_pre_tool({"toolCall": {"name": "run_command", "args": {"CommandLine": "git status"}}}),
            {},
        )
        self.assertEqual(
            pre_h.evaluate_pre_tool({"toolCall": {"name": "edit_file", "args": {"Path": "d:/Mine/MineChat/desktop/src/api/generated/mioModel.generated.ts"}}}).get("decision"),
            "deny",
        )
        for protected_path in (
            "D:/Mine/.mio-evolver-worktrees/run1/tools/ast_gate.py",
            "tools/ast-rules/rules/rust.yml",
            "tools/agent-hooks/pre_tool_guard.py",
            "core-rs/clippy.toml",
            "tools/codegen/generate_ts_contracts.py",
            "docs/specs/full_surface_registry.json",
        ):
            self.assertEqual(
                pre_h.evaluate_pre_tool({
                    "cwd": "D:/Mine/.mio-evolver-worktrees/run1",
                    "toolCall": {"name": "edit_file", "args": {"Path": protected_path}},
                }).get("decision"),
                "deny",
                f"expected deny for protected path {protected_path}",
            )
        # Positive: normal source file edit allowed
        self.assertEqual(
            pre_h.evaluate_pre_tool({"toolCall": {"name": "edit_file", "args": {"Path": "d:/Mine/MineChat/desktop/src/App.tsx"}}}),
            {},
        )

        # 2. Global dev-harness hook
        global_hook_dir = Path.home() / ".gemini" / "config" / "plugins" / "dev-harness" / "hooks"
        if global_hook_dir.is_dir():
            sys.path.insert(0, str(global_hook_dir))
            import global_pre_tool_guard as gpre
            for bad_cmd in ("git push", "git reset --hard HEAD~1", "git clean -df", "rm -fr /"):
                self.assertEqual(gpre.evaluate_command(bad_cmd).get("decision"), "deny", f"global guard missed {bad_cmd}")
            self.assertEqual(gpre.evaluate_command("git log -n 5"), {})

        # 3. PostToolUse: silent on clean file, overwriteResult with remediation on dirty file
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            shutil.copytree(REPO_ROOT / "tools" / "ast-rules", root / "tools" / "ast-rules")
            bad = root / "desktop/src/api/dirty.ts"
            bad.parent.mkdir(parents=True)
            bad.write_text('export const x = "__TAURI_INTERNALS__" in window;\n', encoding="utf-8")
            good = root / "desktop/src/api/clean.ts"
            good.write_text("export const ok = 1;\n", encoding="utf-8")

            res_bad = post_h.evaluate_post_tool({"toolCall": {"name": "edit_file", "args": {"Path": str(bad)}}}, root)
            self.assertIn("overwriteResult", res_bad)
            self.assertIn("MIO-AST-TS-01", res_bad["overwriteResult"])
            # Relative path resolution also fires PostToolUse
            res_rel = post_h.evaluate_post_tool({"toolCall": {"name": "edit_file", "args": {"Path": "desktop/src/api/dirty.ts"}}}, root)
            self.assertIn("overwriteResult", res_rel)
            res_good = post_h.evaluate_post_tool({"toolCall": {"name": "edit_file", "args": {"Path": str(good)}}}, root)
            self.assertEqual(res_good, {})

            # 4. SessionStart & Stop hooks on pending vs completed manifest
            mf = root / "docs" / "exec-plans" / "active" / "demo-manifest.json"
            mf.parent.mkdir(parents=True)
            mf.write_text(json.dumps({"items": [{"id": "1.1", "passes": False}]}), encoding="utf-8")
            s_notice = sess_h.build_session_notice(root)
            self.assertIn("injectSteps", s_notice)
            stop_block = stop_h.evaluate_stop({"terminationReason": "NO_TOOL_CALL", "continuationActive": False}, root)
            self.assertEqual(stop_block.get("decision"), "continue")
            # Does not loop infinitely when continuationActive is True
            self.assertEqual(
                stop_h.evaluate_stop({"terminationReason": "NO_TOOL_CALL", "continuationActive": True}, root),
                {},
            )
            # Allows stop once all items pass
            mf.write_text(json.dumps({"items": [{"id": "1.1", "passes": True}]}), encoding="utf-8")
            self.assertEqual(
                stop_h.evaluate_stop({"terminationReason": "NO_TOOL_CALL", "continuationActive": False}, root),
                {},
            )


class GardenerAndEntropyTests(unittest.TestCase):
    def test_gardener_passes_live_repo_and_catches_broken_link_negative(self) -> None:
        import doc_and_harness_gardener as dg
        import entropy_gc_audit as gc

        scores, errs = dg.run_gardener(REPO_ROOT)
        self.assertEqual(errs, [], f"live docGardener failed: {errs}")
        self.assertEqual(len(scores), 6)

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "CLAUDE.md").write_text(
                "# Broken\nSee [missing](does/not/exist.md), `tools/ast-rules/nonexistent.yml`, and `python tools/missing_cmd_script.py`\n",
                encoding="utf-8",
            )
            res = dg.audit_agents_file(root, "CLAUDE.md", 120)
            self.assertLess(res["score"], 85)
            self.assertTrue(any("does/not/exist.md" in i for i in res["issues"]))
            self.assertTrue(any("tools/ast-rules/nonexistent.yml" in i for i in res["issues"]))
            self.assertTrue(any("tools/missing_cmd_script.py" in i for i in res["issues"]))

        ent = gc.scan_entropy(REPO_ROOT)
        self.assertEqual(ent["overCapCount"], 0, f"files over hard cap: {ent['overCapFiles']}")


class ProviderCatalogCodegenTests(unittest.TestCase):
    def test_provider_catalog_live_green_and_catches_kotlin_ts_and_schema_drift(self) -> None:
        import copy
        import json
        import shutil
        import subprocess

        codegen_dir = str(REPO_ROOT / "tools" / "codegen")
        if codegen_dir not in sys.path:
            sys.path.insert(0, codegen_dir)
        import generate_provider_catalog as gpc

        # Positive 1: live repo passes validator + generated Kotlin/TS byte-for-byte freshness
        errs, stats = gpc.verify_provider_catalog(REPO_ROOT)
        self.assertEqual(errs, [], f"live providerCatalogGate failed: {errs}")
        self.assertEqual(stats["protocols"], 5)
        self.assertEqual(stats["presets"], 11)
        self.assertGreaterEqual(stats["templates"], 9)
        self.assertLessEqual(stats["kotlinLines"], 480)

        # Positive 2: CLI `--check` exits 0
        proc = subprocess.run(
            [sys.executable, str(REPO_ROOT / "tools" / "codegen" / "generate_provider_catalog.py"), "--check"],
            cwd=REPO_ROOT,
            capture_output=True,
            text=True,
            encoding="utf-8",
        )
        self.assertEqual(proc.returncode, 0, f"CLI --check failed: {proc.stderr}")

        # Negative tests in isolated temp workspace (never mutating live repo)
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for rel in (gpc.CATALOG_REL, gpc.RUST_PROVIDER_REL, gpc.RUST_DIALECT_REL, gpc.RUST_DIALECT_CODEC_REL):
                dst = root / rel
                dst.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(REPO_ROOT / rel, dst)

            gen_errs, _ = gpc.generate_provider_catalog(root)
            self.assertEqual(gen_errs, [])
            chk_errs, _ = gpc.verify_provider_catalog(root)
            self.assertEqual(chk_errs, [])

            # Negative 1: tampered generated Kotlin file MUST fail non-empty
            kt_path = root / gpc.OUT_KT_REL
            kt_orig = kt_path.read_text(encoding="utf-8")
            kt_path.write_text(kt_orig + "// tampered\n", encoding="utf-8", newline="\n")
            kt_errs, _ = gpc.verify_provider_catalog(root)
            self.assertTrue(any("ProviderCatalogGenerated.kt" in e for e in kt_errs), f"expected Kotlin drift error, got {kt_errs}")
            kt_path.write_text(kt_orig, encoding="utf-8", newline="\n")

            # Negative 2: tampered generated TS file MUST fail non-empty
            ts_path = root / gpc.OUT_TS_REL
            ts_orig = ts_path.read_text(encoding="utf-8")
            ts_path.write_text(ts_orig + "// tampered\n", encoding="utf-8", newline="\n")
            ts_errs, _ = gpc.verify_provider_catalog(root)
            self.assertTrue(any("providerCatalog.generated.ts" in e for e in ts_errs), f"expected TS drift error, got {ts_errs}")
            ts_path.write_text(ts_orig, encoding="utf-8", newline="\n")

            # Negative 3: invalid presetId, URL drift vs provider.rs, zero positive int, and duplicate template ID
            live_cat = json.loads((root / gpc.CATALOG_REL).read_text(encoding="utf-8"))

            bad_preset = copy.deepcopy(live_cat)
            bad_preset["providerTemplates"][0]["presetId"] = "nonexistent_preset_2099"
            bad_preset_errs = gpc.validate_catalog(bad_preset, root=root)
            self.assertTrue(any("nonexistent_preset_2099" in e for e in bad_preset_errs), f"missed bad presetId: {bad_preset_errs}")

            bad_url = copy.deepcopy(live_cat)
            bad_url["protocolMeta"]["Google"]["defaultBaseUrl"] = "https://generativelanguage.googleapis.com"
            bad_url_errs = gpc.validate_catalog(bad_url, root=root)
            self.assertTrue(any("provider.rs" in e for e in bad_url_errs), f"missed Rust URL drift: {bad_url_errs}")

            bad_patch = copy.deepcopy(live_cat)
            bad_patch["dialectPresets"][0]["patch"]["thinkingBudgetTokens"] = 0
            bad_patch["dialectPresets"][0]["patch"]["hallucinatedFlag"] = True
            bad_patch_errs = gpc.validate_catalog(bad_patch, root=root)
            self.assertTrue(any("thinkingBudgetTokens" in e for e in bad_patch_errs), f"missed zero budget: {bad_patch_errs}")
            self.assertTrue(any("hallucinatedFlag" in e for e in bad_patch_errs), f"missed unknown key: {bad_patch_errs}")

            dup_tpl = copy.deepcopy(live_cat)
            dup_tpl["providerTemplates"].append(copy.deepcopy(dup_tpl["providerTemplates"][0]))
            dup_errs = gpc.validate_catalog(dup_tpl, root=root)
            self.assertTrue(any("重复" in e for e in dup_errs), f"missed duplicate template id: {dup_errs}")

            # Negative 4: overlapping per-protocol modelCapabilities & duplicate protocol within entry
            overlap_cap = copy.deepcopy(live_cat)
            overlap_cap["modelCapabilities"].append({
                "matchKind": "prefix", "pattern": "gemini-3", "protocols": ["Google"],
                "geminiGeneration": "3+", "claudeThinkingClass": None,
                "supportsInMemoryCacheRetention": False, "recommendedPresetId": None,
            })
            overlap_errs = gpc.validate_catalog(overlap_cap, root=root)
            self.assertTrue(any("同协议重复规则" in e and "gemini-3" in e for e in overlap_errs), f"missed overlap: {overlap_errs}")

            dup_proto_cap = copy.deepcopy(live_cat)
            dup_proto_cap["modelCapabilities"][0]["protocols"] = ["OpenAIResponses", "OpenAIResponses"]
            dup_proto_errs = gpc.validate_catalog(dup_proto_cap, root=root)
            self.assertTrue(any("重复协议" in e for e in dup_proto_errs), f"missed duplicate protocol: {dup_proto_errs}")

            # Negative 5: bootstrapSeed drift, non-bool patch flag, blank anthropicVersion, uppercase host
            seed_drift = copy.deepcopy(live_cat)
            seed_drift["providerTemplates"][0]["bootstrapSeed"] = True
            self.assertTrue(any("bootstrapSeed" in e for e in gpc.validate_catalog(seed_drift, root=root)))

            dirty_types = copy.deepcopy(live_cat)
            dirty_types["dialectPresets"][0]["patch"]["sendStreamOptions"] = "true"
            dirty_types["dialectPresets"][0]["patch"]["anthropicVersion"] = "   "
            dirty_types["officialVideoChannels"]["dashscope"]["hosts"].append("BadHost.Example.COM")
            dirty_errs = gpc.validate_catalog(dirty_types, root=root)
            self.assertTrue(any("sendStreamOptions" in e for e in dirty_errs), f"missed non-bool: {dirty_errs}")
            self.assertTrue(any("anthropicVersion" in e for e in dirty_errs), f"missed blank anthropicVersion: {dirty_errs}")
            self.assertTrue(any("dashscope.hosts" in e for e in dirty_errs), f"missed uppercase host: {dirty_errs}")

            # Negative 6: unparseable Rust provider.rs & dialect.rs MUST fail closed
            prov_rs = root / gpc.RUST_PROVIDER_REL
            dial_rs = root / gpc.RUST_DIALECT_REL
            prov_orig, dial_orig = prov_rs.read_text(encoding="utf-8"), dial_rs.read_text(encoding="utf-8")
            prov_rs.write_text("// broken rust provider\n", encoding="utf-8")
            dial_rs.write_text("// broken rust dialect\n", encoding="utf-8")
            fc_errs = gpc.validate_catalog(live_cat, root=root, require_rust_sources=True)
            self.assertTrue(any("default_base_url" in e and "fail-closed" in e for e in fc_errs), f"missed provider.rs fail-closed: {fc_errs}")
            self.assertTrue(any("KNOWN_DIALECT_PATCH_KEYS" in e and "fail-closed" in e for e in fc_errs), f"missed dialect.rs fail-closed: {fc_errs}")
            prov_rs.write_text(prov_orig, encoding="utf-8")
            dial_rs.write_text(dial_orig, encoding="utf-8")


if __name__ == "__main__":
    import test_doc_gardener
    import test_qa_v3_gates

    loader = unittest.defaultTestLoader
    suite = unittest.TestSuite(
        [
            loader.loadTestsFromModule(sys.modules[__name__]),
            loader.loadTestsFromModule(test_doc_gardener),
            loader.loadTestsFromModule(test_qa_v3_gates),
        ]
    )
    result = unittest.TextTestRunner(verbosity=2).run(suite)
    raise SystemExit(0 if result.wasSuccessful() else 1)
