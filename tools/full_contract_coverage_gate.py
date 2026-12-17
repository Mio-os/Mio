#!/usr/bin/env python3
"""100% Full-Surface Wire DTO & HTTP Route Coverage Gate for Mio.

Eliminates the `<3%` spot-check blind spot by locking the EXACT denominator via
Tree-sitter AST across the entire repository:
  1. Enumerates 100% of public structs/enums in `core-rs/crates/mio-model/src/*.rs`.
  2. Enumerates 100% of production HTTP routes in `core-rs/crates/mio-server/src/{routes/*.rs,lib.rs,web_auth.rs}` (skipping `#[cfg(test)]`).
  3. Verifies EVERY SINGLE type and route is registered in
     `docs/specs/full_surface_registry.json` (0 untracked, 0 stale).
  4. Verifies every mapped Kotlin type actually exists in `core/model` or `core/server-api`
     via real Kotlin AST, and every `shared-dual-core` route exists in Kotlin `core/server`
     or `core/remote`.
  5. Verifies single-source generated `desktop/src/api/generated/mioModel.generated.ts`
     is 100% byte-for-byte fresh against Rust `mio-model`.

Usage:
  python tools/full_contract_coverage_gate.py             # fail-closed verification
  python tools/full_contract_coverage_gate.py --bootstrap # regenerate registry from live AST
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

from ast_grep_py import SgRoot

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "tools" / "codegen"))
from generate_ts_contracts import MODEL_SRC, OUT_TS, discover_mio_model_types, render_ts  # noqa: E402

ROUTES_DIR = ROOT / "core-rs" / "crates" / "mio-server" / "src" / "routes"
REGISTRY_PATH = ROOT / "docs" / "specs" / "full_surface_registry.json"
KT_MODEL_DIRS = (
    ROOT / "core" / "model" / "src" / "main" / "java",
    ROOT / "core" / "server-api" / "src" / "main" / "java",
)
KT_ROUTE_DIRS = (
    ROOT / "core" / "server" / "src" / "main" / "java",
    ROOT / "core" / "remote" / "src" / "main" / "java",
)

HTTP_METHOD_RE = re.compile(r"\b(get|post|put|delete|patch|head|options|any)\s*\(")
PATH_PARAM_RE = re.compile(r"\{[^}]+\}|:[A-Za-z0-9_]+")
KT_STRING_ROUTE_RE = re.compile(r'"((?:/api/v1|/health|/ready|/ws|/mcp|/events)[^"]*)"')
RUST_CFG_TEST_RE = re.compile(r"#\s*\[\s*cfg\s*\(\s*(?:test\b|all\s*\([^)]*\btest\b)")


def _rust_cfg_test_spans(root) -> list[tuple[int, int]]:
    """Return 0-based (start_line, end_line) spans of Rust `#[cfg(test)]` items via AST."""
    spans: list[tuple[int, int]] = []
    for attr in root.find_all(kind="attribute_item"):
        if not RUST_CFG_TEST_RE.search(attr.text()):
            continue
        nxt = attr.next()
        while nxt is not None and nxt.kind() in ("attribute_item", "line_comment", "block_comment"):
            nxt = nxt.next()
        if nxt is not None:
            rng = nxt.range()
            spans.append((rng.start.line, rng.end.line))
    return spans


def _in_spans(line0: int, spans: list[tuple[int, int]]) -> bool:
    return any(s <= line0 <= e for s, e in spans)


def normalize_route_path(raw: str) -> str:
    """Normalize `/api/v1/sessions/{id}` and `/api/v1/sessions/$id` to a comparable skeleton."""
    p = raw.split("?", 1)[0].strip()
    p = re.sub(r"\$\{[^}]+\}|\$[A-Za-z_][A-Za-z0-9_]*", "{param}", p)
    p = PATH_PARAM_RE.sub("{param}", p)
    return p.rstrip("/") or "/"


def discover_rust_routes(routes_dir: Path = ROUTES_DIR) -> list[dict]:
    """Discover 100% of `.route("<path>", ...)` declarations in mio-server (routes/*.rs + lib.rs + web_auth.rs) via Rust AST."""
    routes: dict[str, dict] = {}
    server_src = routes_dir.parent
    candidate_files = sorted(p for p in routes_dir.glob("*.rs") if p.name != "mod.rs")
    for extra_name in ("lib.rs", "web_auth.rs"):
        extra = server_src / extra_name
        if extra.is_file():
            candidate_files.append(extra)
    for p in candidate_files:
        txt = p.read_text(encoding="utf-8")
        try:
            rel = p.relative_to(ROOT).as_posix()
        except ValueError:
            rel = p.name
        root = SgRoot(txt, "rust").root()
        test_spans = _rust_cfg_test_spans(root)
        for call in root.find_all(kind="call_expression"):
            if _in_spans(call.range().start.line, test_spans):
                continue
            ctext = call.text()
            if ".route(" not in ctext:
                continue
            # Only inspect direct `.route(path, handler)` nodes (not outer chained ancestors)
            fn_node = call.child(0)
            if fn_node is None or not fn_node.text().endswith(".route"):
                continue
            args = next((c for c in call.children() if c.kind() == "arguments"), None)
            if args is None:
                continue
            str_lit = next((c for c in args.children() if c.kind() == "string_literal"), None)
            if str_lit is None:
                continue
            raw_path = str_lit.text().strip('"')
            if not raw_path.startswith("/"):
                continue
            methods = sorted(set(HTTP_METHOD_RE.findall(args.text())))
            key = raw_path
            if key not in routes:
                routes[key] = {
                    "path": raw_path,
                    "normalized": normalize_route_path(raw_path),
                    "methods": methods,
                    "rustFile": rel,
                    "line": call.range().start.line + 1,
                }
            else:
                routes[key]["methods"] = sorted(set(routes[key]["methods"]) | set(methods))
    return sorted(routes.values(), key=lambda x: x["path"])


def discover_kotlin_types(dirs: tuple[Path, ...] = KT_MODEL_DIRS) -> dict[str, str]:
    """Map Kotlin public class/enum/interface names -> repo-relative path via Kotlin AST."""
    found: dict[str, str] = {}
    for base in dirs:
        if not base.is_dir():
            continue
        for p in sorted(base.rglob("*.kt")):
            rel = p.relative_to(ROOT).as_posix()
            txt = p.read_text(encoding="utf-8", errors="replace")
            root = SgRoot(txt, "kotlin").root()
            for node in root.find_all(kind="class_declaration"):
                ident = next((c for c in node.children() if c.kind() == "type_identifier"), None)
                if ident is not None:
                    found.setdefault(ident.text(), rel)
            for node in root.find_all(kind="object_declaration"):
                ident = next((c for c in node.children() if c.kind() == "type_identifier"), None)
                if ident is not None:
                    found.setdefault(ident.text(), rel)
    return found


def _extract_first_string_arg(call_node) -> str | None:
    suffix = next((c for c in call_node.children() if c.kind() == "call_suffix"), None)
    if suffix is None:
        return None
    vargs = next((c for c in suffix.children() if c.kind() == "value_arguments"), None)
    if vargs is None:
        return None
    for varg in vargs.children():
        if varg.kind() != "value_argument":
            continue
        txt = varg.text().strip()
        if txt.startswith('"') and txt.endswith('"'):
            return txt[1:-1]
    return None


def _walk_ktor_routes(node, prefix: str, out: dict[str, str], rel: str) -> None:
    if node.kind() == "call_expression":
        head = node.child(0)
        head_name = head.text().strip() if head is not None else ""
        if head_name in ("route", "get", "post", "put", "delete", "patch", "head", "options"):
            seg = _extract_first_string_arg(node)
            if seg is not None:
                if seg.startswith("/api/v1") or seg in ("/health", "/ready"):
                    full = seg
                else:
                    base = prefix.rstrip("/")
                    full = (base + seg) if seg.startswith("/") else (base + "/" + seg if seg else base)
                if head_name == "route":
                    for ch in node.children():
                        _walk_ktor_routes(ch, full, out, rel)
                    return
                else:
                    norm = normalize_route_path(full)
                    out.setdefault(norm, rel)
                    if not full.startswith("/api/v1"):
                        out.setdefault(normalize_route_path("/api/v1" + ("/" + full.lstrip("/"))), rel)
            elif head_name in ("get", "post", "put", "delete", "patch") and prefix:
                out.setdefault(normalize_route_path(prefix), rel)
                if not prefix.startswith("/api/v1"):
                    out.setdefault(normalize_route_path("/api/v1/" + prefix.lstrip("/")), rel)
    for ch in node.children():
        _walk_ktor_routes(ch, prefix, out, rel)


def discover_kotlin_route_skeletons(dirs: tuple[Path, ...] = KT_ROUTE_DIRS) -> dict[str, str]:
    """Scan Kotlin server/remote modules via real Kotlin AST + string literals."""
    skeletons: dict[str, str] = {}
    for base in dirs:
        if not base.is_dir():
            continue
        for p in sorted(base.rglob("*.kt")):
            rel = p.relative_to(ROOT).as_posix()
            txt = p.read_text(encoding="utf-8", errors="replace")
            # 1. Real Ktor AST walk (handles nested `route("/tools/settings") { put("/vercel-key") }`)
            if "core/server/" in rel:
                root = SgRoot(txt, "kotlin").root()
                _walk_ktor_routes(root, "", skeletons, rel)
            # 2. Remote client & direct URL strings (e.g., `"${ServerProtocol.API_PREFIX}/sessions/$id"`)
            for m in KT_STRING_ROUTE_RE.finditer(txt):
                skeletons.setdefault(normalize_route_path(m.group(1)), rel)
            for m in re.finditer(r'"(?:\$\{?ServerProtocol\.API_PREFIX\}?|\$API_PREFIX)(/[^"]*)"', txt):
                skeletons.setdefault(normalize_route_path("/api/v1" + m.group(1)), rel)
            for m in re.finditer(r'path\s*=\s*"(/[^"]+)"', txt):
                raw = m.group(1)
                skeletons.setdefault(normalize_route_path(raw if raw.startswith("/api/v1") else "/api/v1" + raw), rel)
    return skeletons


def build_registry(root: Path = ROOT) -> dict:
    rs_types = discover_mio_model_types(root / "core-rs" / "crates" / "mio-model" / "src")
    rs_routes = discover_rust_routes(root / "core-rs" / "crates" / "mio-server" / "src" / "routes")
    kt_types = discover_kotlin_types(KT_MODEL_DIRS)
    kt_routes = discover_kotlin_route_skeletons(KT_ROUTE_DIRS)

    type_entries: dict[str, dict] = {}
    for t in rs_types:
        kt_match = kt_types.get(t.name) or kt_types.get(f"{t.name}Dto") or kt_types.get(t.name.removesuffix("Dto"))
        classification = "wire" if t.has_serialize else "internal"
        entry: dict = {
            "kind": t.kind,
            "classification": classification,
            "rustFile": t.source_file,
            "tsGenerated": t.has_serialize,
        }
        if kt_match:
            kt_name = (
                t.name
                if t.name in kt_types
                else (f"{t.name}Dto" if f"{t.name}Dto" in kt_types else t.name.removesuffix("Dto"))
            )
            entry["kotlinType"] = kt_name
            entry["kotlinFile"] = kt_match
        else:
            entry["kotlinType"] = None
            entry["kotlinFile"] = None
        type_entries[t.name] = entry

    route_entries: dict[str, dict] = {}
    for r in rs_routes:
        kt_file = kt_routes.get(r["normalized"])
        route_entries[r["path"]] = {
            "methods": r["methods"],
            "rustFile": r["rustFile"],
            "scope": "shared-dual-core" if kt_file else "rust-core-endpoint",
            "kotlinFile": kt_file,
        }

    return {
        "schemaVersion": 1,
        "description": (
            "100% exhaustive coverage registry for ALL Rust mio-model public types and "
            "mio-server HTTP routes. Enforced by tools/full_contract_coverage_gate.py."
        ),
        "summary": {
            "totalRustModelTypes": len(type_entries),
            "wireTypesGeneratedToTs": sum(1 for v in type_entries.values() if v["tsGenerated"]),
            "kotlinMappedTypes": sum(1 for v in type_entries.values() if v["kotlinFile"]),
            "totalRustRoutes": len(route_entries),
            "sharedDualCoreRoutes": sum(1 for v in route_entries.values() if v["scope"] == "shared-dual-core"),
        },
        "modelTypes": type_entries,
        "httpRoutes": route_entries,
    }


def verify_full_surface(
    root: Path = ROOT,
    registry_override: dict | None = None,
    check_ts_freshness: bool = True,
) -> tuple[list[str], dict]:
    errors: list[str] = []
    reg_path = root / "docs" / "specs" / "full_surface_registry.json"
    if registry_override is not None:
        reg = registry_override
    else:
        if not reg_path.is_file():
            return ([f"fullSurfaceGate: 缺少全量覆盖注册表 `{reg_path.relative_to(root).as_posix()}`"], {})
        reg = json.loads(reg_path.read_text(encoding="utf-8"))

    # 1. Verify 100% Rust mio-model types coverage (0 untracked, 0 stale)
    rs_types = discover_mio_model_types(root / "core-rs" / "crates" / "mio-model" / "src")
    live_type_names = {t.name for t in rs_types}
    reg_types: dict = reg.get("modelTypes", {})
    reg_type_names = set(reg_types.keys())

    untracked_types = sorted(live_type_names - reg_type_names)
    stale_types = sorted(reg_type_names - live_type_names)
    if untracked_types:
        errors.append(
            f"fullSurfaceGate[DTO]: 发现 {len(untracked_types)} 个未登记的 Rust mio-model 公开类型"
            f"（覆盖率不再是 100%）：{untracked_types[:10]}。"
            "请运行 `python tools/codegen/generate_ts_contracts.py` 并更新 `docs/specs/full_surface_registry.json`。"
        )
    if stale_types:
        errors.append(
            f"fullSurfaceGate[DTO]: 注册表残留 {len(stale_types)} 个已删除类型：{stale_types[:10]}。"
        )

    # Verify mapped Kotlin types exist via Kotlin AST
    kt_types = discover_kotlin_types(
        (
            root / "core" / "model" / "src" / "main" / "java",
            root / "core" / "server-api" / "src" / "main" / "java",
        )
    )
    for tname, meta in reg_types.items():
        ktype = meta.get("kotlinType")
        kfile = meta.get("kotlinFile")
        if ktype and kfile:
            if not (root / kfile).is_file():
                errors.append(f"fullSurfaceGate[Kotlin]: `{tname}` 映射的 Kotlin 文件不存在：`{kfile}`")
            elif ktype not in kt_types:
                errors.append(f"fullSurfaceGate[Kotlin]: `{tname}` 映射的 Kotlin 类型 `{ktype}` 未在 `{kfile}` AST 中找到")

    # 2. Verify 100% Rust HTTP routes coverage (0 untracked, 0 stale)
    rs_routes = discover_rust_routes(root / "core-rs" / "crates" / "mio-server" / "src" / "routes")
    live_route_paths = {r["path"] for r in rs_routes}
    reg_routes: dict = reg.get("httpRoutes", {})
    reg_route_paths = set(reg_routes.keys())

    untracked_routes = sorted(live_route_paths - reg_route_paths)
    stale_routes = sorted(reg_route_paths - live_route_paths)
    if untracked_routes:
        errors.append(
            f"fullSurfaceGate[Route]: 发现 {len(untracked_routes)} 条未登记的 Rust HTTP 路由"
            f"（覆盖率不再是 100%）：{untracked_routes[:10]}。"
            "请在 `docs/specs/full_surface_registry.json` 登记路由归属与双核对齐状态。"
        )
    if stale_routes:
        errors.append(
            f"fullSurfaceGate[Route]: 注册表残留 {len(stale_routes)} 条已删除路由：{stale_routes[:10]}。"
        )

    kt_routes = discover_kotlin_route_skeletons(
        (
            root / "core" / "server" / "src" / "main" / "java",
            root / "core" / "remote" / "src" / "main" / "java",
        )
    )
    for rpath, rmeta in reg_routes.items():
        if rmeta.get("scope") == "shared-dual-core":
            norm = normalize_route_path(rpath)
            if norm not in kt_routes:
                errors.append(
                    f"fullSurfaceGate[Route]: 标记为 shared-dual-core 的路由 `{rpath}` 未在 Kotlin server/remote 中找到匹配！"
                )

    # 3. Verify generated TS bindings are 100% fresh against Rust mio-model
    if check_ts_freshness:
        out_ts = root / "desktop" / "src" / "api" / "generated" / "mioModel.generated.ts"
        expected_ts = render_ts(rs_types)
        if not out_ts.is_file():
            errors.append("fullSurfaceGate[Codegen]: 缺少 `desktop/src/api/generated/mioModel.generated.ts`，请运行 `python tools/codegen/generate_ts_contracts.py`。")
        elif out_ts.read_text(encoding="utf-8") != expected_ts:
            errors.append(
                "fullSurfaceGate[Codegen]: `desktop/src/api/generated/mioModel.generated.ts` 已过时或被手工篡改！"
                "请运行 `python tools/codegen/generate_ts_contracts.py` 重新生成。"
            )

    stats = {
        "rustModelTypes": len(live_type_names),
        "wireTsTypes": sum(1 for t in rs_types if t.has_serialize),
        "kotlinMappedTypes": sum(1 for v in reg_types.values() if v.get("kotlinFile")),
        "rustRoutes": len(live_route_paths),
        "sharedDualCoreRoutes": sum(1 for v in reg_routes.values() if v.get("scope") == "shared-dual-core"),
    }
    return errors, stats


def main() -> int:
    parser = argparse.ArgumentParser(description="100% Full-Surface DTO & Route coverage gate.")
    parser.add_argument("--bootstrap", action="store_true", help="Regenerate docs/specs/full_surface_registry.json from live AST.")
    args = parser.parse_args()

    if args.bootstrap:
        reg = build_registry(ROOT)
        REGISTRY_PATH.write_text(json.dumps(reg, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        s = reg["summary"]
        print(
            f"Bootstrapped {REGISTRY_PATH.relative_to(ROOT).as_posix()}: "
            f"{s['totalRustModelTypes']} Rust DTOs ({s['wireTypesGeneratedToTs']} TS generated, "
            f"{s['kotlinMappedTypes']} Kotlin mapped), "
            f"{s['totalRustRoutes']} HTTP routes ({s['sharedDualCoreRoutes']} dual-core)."
        )
        return 0

    errors, stats = verify_full_surface(ROOT)
    if errors:
        for e in errors:
            print(f"✗ {e}", file=sys.stderr)
        return 1
    print(
        f"fullSurfaceGate ✓ 100% 全量覆盖对齐通过："
        f"{stats['rustModelTypes']}/{stats['rustModelTypes']} Rust mio-model 类型"
        f"（{stats['wireTsTypes']} 个单源自动生成至 TS，{stats['kotlinMappedTypes']} 个 Kotlin AST 核验）· "
        f"{stats['rustRoutes']}/{stats['rustRoutes']} 条 HTTP 路由"
        f"（{stats['sharedDualCoreRoutes']} 条双核互通核验）"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
