#!/usr/bin/env python3
"""Android CPU-Socket StyleKit mechanical gate (`styleSocketGate`, S1-S7b, strict zero-baseline).

Enforces Mio's StylePack socket architecture across ALL Android modules with strict 0 tolerance
(zero baseline exemptions; legacy `tools/style_socket_baseline.json` is physically retired and
Fail-Closed rejected if ever resurrected):
  - S1 (48 Raw M3 Controls + `androidx.compose.ui.window.Dialog`):
      * Unified strict 0 tolerance across all non-exempt production UI modules
        (supports `as` alias, backticks, wildcard import, and fully-qualified calls;
        `MaterialShapes` explicitly allowed).
  - S2 (Concrete Style & Private Primitive Leaks): strict 0 tolerance across all non-exempt
    production UI modules AND `designsystem/component/` (style IDs, retired pseudo-capability
    enums, liquid glass nav primitives, direct `SurfaceSlot.UserBubble/AssistantBubble`,
    `badgeContentColor(*onPrimary*)`).
  - S3 (`solidStyle(` & `SurfaceStyle(...SurfaceFill.Solid(...))` Bypass): strict 0 tolerance
    across all non-exempt production UI modules AND `designsystem/component/` (explicitly
    allows `SurfaceFill.Gradient(...)` and `theme/style/` semantic helpers).
  - S4 (`.clip` Before `.surface`): strict 0 tolerance across all business modules,
    `designsystem/component/`, and `theme/style/packs/` (including `src/debug/.../packs/`).
  - S5 (Style Core Purity): strict 0 tolerance in `theme/style/` (excluding `packs/`) and
    `theme/*.kt` for concrete style IDs/palettes/pack refs (minimal exact allowlist for
    `StylePackRegistry.kt` and `MioStyleKit.kt`), retired pseudo-capability enums, and
    `@Composable` interface default method bodies across all style-core files.
  - S6 (Visual Primitive Purity): strict 0 tolerance across ALL business modules AND
    `designsystem/component/` (`s6_shapes`, `s6_motion`, `s6_icons`, `s6_fonts`,
    `s6_animated_visibility`).
  - S7 & S7b (Release 0-Byte Physical Isolation & Variant Test Safety): strict 0 tolerance for
    touchstone pack references across all non-debug production sourceSets (`src/main/`,
    `src/release/`, `src/baseline/`, etc.) and non-debug test sourceSets (`src/test/`,
    `src/testRelease/`, `src/androidTest/`, `src/androidTestRelease/`), Release stub
    integrity check, and `designsystem/src/debug/` strict containment under `packs/debug/`.
"""

from __future__ import annotations

import os
import re
import sys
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
SRC_VARIANT_RE = re.compile(r"(?:^|/)src/([^/]+)/")
TEST_SOURCE_DIR_RE = re.compile(
    r"(^|/)src/(?:test[^/]*|androidTest[^/]*|commonTest|jvmTest|androidUnitTest|androidInstrumentedTest)/"
)

S6_DIMENSIONS = rules.S6_DIMENSIONS
RAW_M3_CONTROLS = rules.RAW_M3_CONTROLS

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
    hard, s6_hits = rules.scan_business_file(
        src, rel, include_s1=True, include_s2_s3=True, include_s4=True, include_s6=True
    )
    out = list(hard)
    for dim in S6_DIMENSIONS:
        out.extend(s6_hits[dim])
    return out


def check_no_legacy_baseline(root: Path) -> list[str]:
    """Fail-Closed guard: reject any leftover or resurrected `tools/style_socket_baseline.json`."""
    path = root / BASELINE_REL
    if os.path.lexists(path):
        return [
            f"styleSocketGate[fail-closed]: 已退役基线文件 `{BASELINE_REL}` 严禁残留或复辟"
            "（全仓 Android 模块已统一严格 0 容忍，请物理删除该文件）"
        ]
    return []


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
    """Run full S1-S7b strict zero-baseline gate and return `(errors, [])`."""
    errors: list[str] = []

    # 0. Fail-Closed guard against legacy baseline resurrection
    errors.extend(check_no_legacy_baseline(root))

    # 1. Fail-closed check for Android code roots & scan ALL non-exempt business modules (strict 0 tolerance)
    for top in CODE_ROOTS:
        top_dir = root / top
        if not top_dir.is_dir():
            errors.append(f"styleSocketGate: 扫描根目录缺失 `{top}`（防空转 fail-closed）")
            continue
        for kt_file, rel in _iter_kt_files(top_dir, root):
            if is_exempt_path(rel):
                continue
            src = kt_file.read_text(encoding="utf-8")
            hard, s6_hits = rules.scan_business_file(
                src, rel, include_s1=True, include_s2_s3=True, include_s4=True, include_s6=True
            )
            errors.extend(hard)
            for dim in S6_DIMENSIONS:
                errors.extend(s6_hits[dim])

    # 2. Scan `designsystem/component/` for S2 + S3 + S4 + S6 (strict 0 tolerance; S1 skipped for M3 wrappers)
    comp_dir = root / COMPONENT_PREFIX
    if not comp_dir.is_dir():
        errors.append(f"styleSocketGate: 扫描目录缺失 `{COMPONENT_PREFIX}`（fail-closed）")
    else:
        for kt_file, rel in _iter_kt_files(comp_dir, root):
            src = kt_file.read_text(encoding="utf-8")
            hard, s6_hits = rules.scan_business_file(
                src, rel, include_s1=False, include_s2_s3=True, include_s4=True, include_s6=True
            )
            errors.extend(hard)
            for dim in S6_DIMENSIONS:
                errors.extend(s6_hits[dim])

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

    return errors, []


def run_style_socket_gate(root: Path = ROOT) -> list[str]:
    errors, _ = evaluate_style_socket_gate(root)
    return errors


def main() -> int:
    errors, _ = evaluate_style_socket_gate(ROOT)
    if not errors:
        print(
            "styleSocketGate ✓ 全仓 Android S1-S7b 风格插槽与零字节隔离门禁通过"
            "（全仓所有业务模块与 designsystem/component 严格 0 容忍，零基线豁免）"
        )
        return 0
    for item in errors[:80]:
        print(f"styleSocketGate ✗ {item}", file=sys.stderr)
    print(
        f"styleSocketGate：发现 {len(errors)} 处破坏 StylePack 插槽 / 内核纯度 / 视觉原语 / Release 隔离或基线复辟违规，"
        "参见 tools/style_socket_rules.py",
        file=sys.stderr,
    )
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
