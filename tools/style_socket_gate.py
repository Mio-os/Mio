#!/usr/bin/env python3
"""Android CPU-Socket StyleKit mechanical gate (`styleSocketGate`, S1-S7b + Ratchet).

Enforces Mio's StylePack socket architecture across Android modules:
  - S1 (28 Raw M3 Controls):
      * Core 16: zero tolerance across all non-exempt production UI modules.
      * Extended 12: zero tolerance in main-path modules; per-dimension Ratchet baseline
        (`s1_extended`) in non-main-path modules. Requires Material3 import/FQ call.
  - S2 (Concrete Style & Private Primitive Leaks): zero tolerance across all non-exempt
    production UI modules (style IDs, retired pseudo-capability enums, liquid glass nav
    primitives, direct `SurfaceSlot.UserBubble/AssistantBubble`, `badgeContentColor(*onPrimary*)`).
  - S3 (`solidStyle(` Bypass): zero tolerance outside `android/client/designsystem/`.
  - S4 (`.clip` Before `.surface`): zero tolerance across business modules AND
    `designsystem/component/` AND `theme/style/packs/` (including `src/debug/.../packs/`).
  - S5 (Style Core Purity): zero tolerance in `theme/style/` (excluding `packs/`) and
    `theme/*.kt` for concrete style IDs/palettes/pack refs (minimal exact allowlist for
    `StylePackRegistry.kt` and `MioStyleKit.kt`), retired pseudo-capability enums, and
    `@Composable` interface default method bodies across all style-core files.
  - S6 (Visual Primitive Purity): zero tolerance in main-path 8 modules (including
    `designsystem/component/`), per-dimension Ratchet baseline in non-main-path modules:
      * `s6_shapes`, `s6_motion`, `s6_icons`, `s6_fonts`, `s6_animated_visibility`.
  - S7 & S7b (Release 0-Byte Physical Isolation & Variant Test Safety): zero tolerance for
    touchstone pack references across all non-debug production sourceSets (`src/main/`,
    `src/release/`, `src/baseline/`, etc.) and non-debug test sourceSets (`src/test/`,
    `src/testRelease/`, `src/androidTest/`, `src/androidTestRelease/`), Release stub
    integrity check, and `designsystem/src/debug/` strict containment under `packs/debug/`.
"""

from __future__ import annotations

import json
import re
import sys
from collections import defaultdict
from pathlib import Path

TOOLS_DIR = Path(__file__).resolve().parent
ROOT = TOOLS_DIR.parent
if str(TOOLS_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_DIR))

import style_socket_rules as rules  # noqa: E402

CODE_ROOTS = ("android/app", "android/feature", "android/client")
EXEMPT_PREFIXES = (
    "android/client/designsystem/",
    "android/client/datastore/",
    "android/client/renderengine/",
)
EXEMPT_MODULES = frozenset(
    {
        "android/client/designsystem",
        "android/client/datastore",
        "android/client/renderengine",
    }
)
MAIN_PATH_MODULES = frozenset(
    {
        "android/app",
        "android/client/contentui",
        "android/feature/chat",
        "android/feature/home",
        "android/feature/settings",
        "android/feature/pets",
        "android/feature/creation",
    }
)
COMPONENT_PREFIX = (
    "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/"
)
THEME_ROOT_PREFIX = (
    "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/"
)
STYLE_CORE_PREFIX = (
    "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/"
)
STYLE_PACKS_PREFIX = (
    "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/packs/"
)
DEBUG_ROOT_PREFIX = "android/client/designsystem/src/debug/"
DEBUG_PACKS_PREFIX = (
    "android/client/designsystem/src/debug/java/com/mine/mio/core/designsystem/theme/style/packs/debug/"
)
RELEASE_STUB_REL = (
    "android/client/designsystem/src/release/java/com/mine/mio/core/designsystem/theme/style/packs/debug/DebugStylePackRegistry.kt"
)
BASELINE_REL = "tools/style_socket_baseline.json"
VALID_NON_MAIN_MODULE_RE = re.compile(r"^android/(?:feature|client)/[A-Za-z0-9_-]+$")
SRC_VARIANT_RE = re.compile(r"(?:^|/)src/([^/]+)/")
TEST_SOURCE_DIR_RE = re.compile(
    r"(^|/)src/(?:test[^/]*|androidTest[^/]*|commonTest|jvmTest|androidUnitTest|androidInstrumentedTest)/"
)
BASELINE_TOP_KEYS = frozenset({"version", "dimensions", "modules"})

RATCHET_DIMENSIONS = rules.RATCHET_DIMENSIONS
RAW_M3_CONTROLS = rules.RAW_M3_CONTROLS
RAW_M3_CONTROLS_CORE = rules.RAW_M3_CONTROLS_CORE
RAW_M3_CONTROLS_EXTENDED = rules.RAW_M3_CONTROLS_EXTENDED

# Re-export helpers for compatibility with existing callers/tests.
_skip_balanced = rules.skip_balanced
_find_clip_before_surface_lines = rules.find_clip_before_surface_lines
_compute_preview_lines = rules.compute_preview_lines


def is_exempt_path(rel: str) -> bool:
    if TEST_SOURCE_DIR_RE.search(rel) or rel.startswith("android/app/baselineprofile/"):
        return True
    if any(rel.startswith(prefix) for prefix in EXEMPT_PREFIXES):
        return True
    return False


def module_of(rel: str) -> str:
    parts = rel.split("/")
    if len(parts) >= 2 and parts[1] == "app":
        return "android/app"
    if len(parts) >= 3:
        return "/".join(parts[:3])
    return rel


def scan_kotlin_source(src: str, rel: str = "<input>.kt") -> list[str]:
    """Return all S1-S4 & S6 violation strings for a single business Kotlin file."""
    hard, ratchet = rules.scan_business_file(src, rel, include_s1_s3=True, include_s4=True, include_s6=True)
    out = list(hard)
    for dim in RATCHET_DIMENSIONS:
        out.extend(ratchet[dim])
    return out


def load_and_validate_baseline(root: Path) -> tuple[dict[str, dict[str, int]] | None, list[str]]:
    """Load and fail-closed validate `tools/style_socket_baseline.json`."""
    path = root / BASELINE_REL
    if not path.is_file():
        return None, [f"styleSocketGate[ratchet]: 基线文件缺失 `{BASELINE_REL}`（fail-closed）"]

    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        return None, [f"styleSocketGate[ratchet]: 基线文件 `{BASELINE_REL}` JSON 损坏或不可读: {exc}"]

    if not isinstance(data, dict):
        return None, [f"styleSocketGate[ratchet]: `{BASELINE_REL}` 顶层必须为 JSON object"]

    errors: list[str] = []
    top_keys = set(data.keys())
    if top_keys != BASELINE_TOP_KEYS:
        missing_top = sorted(BASELINE_TOP_KEYS - top_keys)
        extra_top = sorted(top_keys - BASELINE_TOP_KEYS)
        errors.append(
            f"styleSocketGate[ratchet]: `{BASELINE_REL}` 顶层键不匹配（missing={missing_top}, extra={extra_top}）"
        )

    version = data.get("version")
    if isinstance(version, bool) or not isinstance(version, int) or version != 1:
        errors.append(f"styleSocketGate[ratchet]: `{BASELINE_REL}` 缺少或非法 version（必须为整数 1，实际={version!r}）")

    dims = data.get("dimensions")
    if dims != list(RATCHET_DIMENSIONS):
        errors.append(
            f"styleSocketGate[ratchet]: `{BASELINE_REL}` dimensions 必须精确等于 {list(RATCHET_DIMENSIONS)}，实际={dims!r}"
        )

    raw_modules = data.get("modules")
    if not isinstance(raw_modules, dict):
        errors.append(f"styleSocketGate[ratchet]: `{BASELINE_REL}` 缺少 `modules` 对象")
        return None, errors

    expected_keys = set(RATCHET_DIMENSIONS)
    parsed: dict[str, dict[str, int]] = {}
    for mod, entry in raw_modules.items():
        if not isinstance(mod, str):
            errors.append(f"styleSocketGate[ratchet]: 非法模块键 `{mod!r}`")
            continue
        if mod in MAIN_PATH_MODULES or mod.startswith(COMPONENT_PREFIX.rstrip("/")):
            errors.append(
                f"styleSocketGate[ratchet]: 严禁将主路径模块 `{mod}` 写入基线 `{BASELINE_REL}`（主路径必须严格 0 容忍）"
            )
            continue
        if mod in EXEMPT_MODULES:
            errors.append(
                f"styleSocketGate[ratchet]: 豁免/基础模块 `{mod}` 不可写入基线 `{BASELINE_REL}`"
            )
            continue
        if not VALID_NON_MAIN_MODULE_RE.match(mod) or not (root / mod).is_dir():
            errors.append(
                f"styleSocketGate[ratchet]: 基线包含未知或不存在的模块 `{mod}`（fail-closed）"
            )
            continue
        if not isinstance(entry, dict):
            errors.append(f"styleSocketGate[ratchet]: 模块 `{mod}` 的基线值必须为对象")
            continue
        entry_keys = set(entry.keys())
        if entry_keys != expected_keys:
            missing = sorted(expected_keys - entry_keys)
            extra = sorted(entry_keys - expected_keys)
            errors.append(
                f"styleSocketGate[ratchet]: 模块 `{mod}` 维度键不匹配（missing={missing}, extra={extra}）"
            )
            continue
        mod_counts: dict[str, int] = {}
        for dim in RATCHET_DIMENSIONS:
            val = entry[dim]
            if isinstance(val, bool) or not isinstance(val, int) or val < 0:
                errors.append(
                    f"styleSocketGate[ratchet]: 模块 `{mod}` 维度 `{dim}` 计数必须为非负整数，实际={val!r}"
                )
            else:
                mod_counts[dim] = val
        if len(mod_counts) == len(RATCHET_DIMENSIONS):
            parsed[mod] = mod_counts

    return (None, errors) if errors else (parsed, [])


def _iter_kt_files(directory: Path, root: Path) -> list[tuple[Path, str]]:
    if not directory.is_dir():
        return []
    out: list[tuple[Path, str]] = []
    for kt_file in sorted(directory.rglob("*.kt")):
        rel = kt_file.relative_to(root).as_posix()
        if "/build/" in f"/{rel}" or "/.gradle/" in f"/{rel}":
            continue
        out.append((kt_file, rel))
    return out


def evaluate_style_socket_gate(root: Path = ROOT) -> tuple[list[str], list[str]]:
    """Run full S1-S7b + Ratchet gate and return `(errors, tighten_hints)`."""
    errors: list[str] = []
    tighten_hints: list[str] = []

    # 1. Fail-closed check for Android code roots & scan business modules (S1-S4, S6)
    non_main_hits: dict[str, dict[str, list[str]]] = defaultdict(
        lambda: {d: [] for d in RATCHET_DIMENSIONS}
    )
    discovered_non_main_modules: set[str] = set()

    for top in CODE_ROOTS:
        top_dir = root / top
        if not top_dir.is_dir():
            errors.append(f"styleSocketGate: 扫描根目录缺失 `{top}`（防空转 fail-closed）")
            continue
        for kt_file, rel in _iter_kt_files(top_dir, root):
            if is_exempt_path(rel):
                continue
            mod = module_of(rel)
            src = kt_file.read_text(encoding="utf-8")
            hard, ratchet = rules.scan_business_file(
                src, rel, include_s1_s3=True, include_s4=True, include_s6=True
            )
            errors.extend(hard)
            if mod in MAIN_PATH_MODULES:
                for dim in RATCHET_DIMENSIONS:
                    errors.extend(ratchet[dim])
            else:
                discovered_non_main_modules.add(mod)
                for dim in RATCHET_DIMENSIONS:
                    non_main_hits[mod][dim].extend(ratchet[dim])

    # 2. Scan `designsystem/component/` for S4 + S6 (main-path 8th module, strict 0 tolerance)
    comp_dir = root / COMPONENT_PREFIX
    if not comp_dir.is_dir():
        errors.append(f"styleSocketGate: 扫描目录缺失 `{COMPONENT_PREFIX}`（fail-closed）")
    else:
        for kt_file, rel in _iter_kt_files(comp_dir, root):
            src = kt_file.read_text(encoding="utf-8")
            hard, ratchet = rules.scan_business_file(
                src, rel, include_s1_s3=False, include_s4=True, include_s6=True
            )
            errors.extend(hard)
            for dim in RATCHET_DIMENSIONS:
                errors.extend(ratchet[dim])

    # 3. Scan `theme/style/packs/` & `src/debug/.../packs/` for S4
    for packs_prefix in (STYLE_PACKS_PREFIX, DEBUG_PACKS_PREFIX):
        for kt_file, rel in _iter_kt_files(root / packs_prefix, root):
            errors.extend(rules.scan_s4_only(kt_file.read_text(encoding="utf-8"), rel))

    # 4. S5: Style core purity in `theme/style/` (excluding `packs/`) and direct `theme/*.kt`
    theme_root_dir = root / THEME_ROOT_PREFIX
    if theme_root_dir.is_dir():
        for kt_file in sorted(theme_root_dir.glob("*.kt")):
            rel = kt_file.relative_to(root).as_posix()
            errors.extend(rules.scan_s5_style_core(kt_file.read_text(encoding="utf-8"), rel))

    style_core_dir = root / STYLE_CORE_PREFIX
    if not style_core_dir.is_dir():
        errors.append(f"styleSocketGate[S5]: 风格内核目录缺失 `{STYLE_CORE_PREFIX}`（fail-closed）")
    else:
        core_files = [
            (f, rel)
            for f, rel in _iter_kt_files(style_core_dir, root)
            if not rel.startswith(STYLE_PACKS_PREFIX)
        ]
        if not core_files:
            errors.append(f"styleSocketGate[S5]: `{STYLE_CORE_PREFIX}` 未找到任何内核 `.kt` 文件（fail-closed）")
        for kt_file, rel in core_files:
            errors.extend(rules.scan_s5_style_core(kt_file.read_text(encoding="utf-8"), rel))

    # 5. S7 & S7b: Release 0-byte isolation + debug containment + shared/release test safety
    errors.extend(rules.verify_s7_release_stub(root / RELEASE_STUB_REL, RELEASE_STUB_REL))

    debug_dir = root / DEBUG_ROOT_PREFIX
    if debug_dir.is_dir():
        for _, rel in _iter_kt_files(debug_dir, root):
            if not rel.startswith(DEBUG_PACKS_PREFIX):
                errors.append(
                    f"[S7 release-isolation] {rel} — designsystem/src/debug/ files must live exclusively under `{DEBUG_PACKS_PREFIX}`"
                )

    android_dir = root / "android"
    if android_dir.is_dir():
        for kt_file, rel in _iter_kt_files(android_dir, root):
            m_var = SRC_VARIANT_RE.search(rel)
            if not m_var:
                continue
            variant = m_var.group(1)
            if variant in (
                "test",
                "testRelease",
                "androidTest",
                "androidTestRelease",
                "commonTest",
                "jvmTest",
                "androidUnitTest",
                "androidInstrumentedTest",
            ):
                errors.extend(rules.scan_s7b_shared_test(kt_file.read_text(encoding="utf-8"), rel))
            elif variant == "debug" or variant.startswith("debug") or "Debug" in variant:
                continue
            elif variant.startswith("test") or variant.startswith("androidTest"):
                errors.extend(rules.scan_s7b_shared_test(kt_file.read_text(encoding="utf-8"), rel))
            else:
                errors.extend(rules.scan_s7_prod_source(kt_file.read_text(encoding="utf-8"), rel))

    # 6. Ratchet baseline comparison for non-main-path modules
    baseline_modules, baseline_errors = load_and_validate_baseline(root)
    errors.extend(baseline_errors)

    if baseline_modules is not None:
        all_mods = sorted(discovered_non_main_modules | set(baseline_modules.keys()))
        zero_budget = {d: 0 for d in RATCHET_DIMENSIONS}
        for mod in all_mods:
            budget = baseline_modules.get(mod, zero_budget)
            actual_map = non_main_hits.get(mod, {d: [] for d in RATCHET_DIMENSIONS})
            for dim in RATCHET_DIMENSIONS:
                actual_hits = actual_map[dim]
                actual = len(actual_hits)
                limit = budget[dim]
                if actual > limit:
                    sample = "; ".join(actual_hits[:5])
                    more = f" (+{actual - 5} more)" if actual > 5 else ""
                    errors.append(
                        f"[Ratchet {dim}] {mod}: actual={actual} > baseline={limit} — {sample}{more}"
                    )
                elif actual < limit:
                    tighten_hints.append(
                        f"styleSocketGate ℹ 可收紧基线: `{mod}`.{dim} actual={actual} < baseline={limit}"
                    )

    return errors, tighten_hints


def run_style_socket_gate(root: Path = ROOT) -> list[str]:
    errors, _ = evaluate_style_socket_gate(root)
    return errors


def main() -> int:
    errors, tighten_hints = evaluate_style_socket_gate(ROOT)
    if not errors:
        print(
            "styleSocketGate ✓ 全仓 Android S1-S7b 风格插槽与零字节隔离门禁通过"
            "（主路径 8 模块严格 0 容忍；非主路径模块分维度 Ratchet 零回退）"
        )
        for hint in tighten_hints:
            print(hint)
        return 0
    for item in errors[:80]:
        print(f"styleSocketGate ✗ {item}", file=sys.stderr)
    print(
        f"styleSocketGate：发现 {len(errors)} 处破坏 StylePack 插槽 / 内核纯度 / 视觉原语 / Release 隔离或 Ratchet 基线越界，"
        "参见 tools/style_socket_rules.py 与 tools/style_socket_baseline.json",
        file=sys.stderr,
    )
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
