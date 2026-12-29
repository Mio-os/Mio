#!/usr/bin/env python3
"""Android CPU-Socket StyleKit & 3-Tier Color Funnel mechanical gate (`styleSocketGate`, S1-S8c).

Enforces Mio's StylePack socket & 3-tier color decoupling architecture across ALL Android modules:
  - S1-S6: strict 0 tolerance (legacy `tools/style_socket_baseline.json` is physically retired and
    Fail-Closed rejected if ever resurrected); `:client:color/` is NOT exempt so L1 stays UI-free.
  - S5 (Style Core Purity): strict 0 allowlist in `:client:designsystem` `theme/style/` and
    `theme/*.kt` (zero concrete style IDs/packs/L1/L2B refs, zero `@Composable` interface default bodies).
  - S7 & S7b (Dual-Module Release 0-Byte Isolation): guards BOTH `:client:stylepacks` (touchstones +
    `ReleaseDevStylePackController.kt`) AND `:client:designsystem` (Debug `IdePreviewStyleFixture.kt`
    strictly `check(inspectionMode)` + Release stub unconditionally throwing).
  - S8a (Color Funnel & Bootstrap Allowlist): restricts `ColorCatalogFacade`/`LocalColorCatalogFacade`,
    `ColorSource`, and `StyleSystemBootstrap.*` (`resetForTest` 0 tolerance across all production code).
  - S8b (`designsystem/component/` & `GlassStyle.kt`): strict 0 tolerance for `MaterialTheme.colorScheme`.
  - S8c (Business `MaterialTheme.colorScheme` Fail-Closed Ratchet): locks legacy non-designsystem
    counts via `tools/android_color_scheme_ratchet.json` (rejects missing/corrupt/ghost/smuggled modules;
    0 tolerance for unlisted modules and `:client:color`).
"""

from __future__ import annotations

import json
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
S8A_CODE_ROOTS = ("android/app", "android/feature", "android/client", "android/platform", "android/api")
EXEMPT_PREFIXES = (
    "android/client/designsystem/",
    "android/client/stylepacks/",
    "android/client/datastore/",
    "android/client/renderengine/",
)
RATCHET_FORBIDDEN_MODULES = frozenset(
    {
        "android/client/designsystem",
        "android/client/stylepacks",
        "android/client/color",
        "android/client/datastore",
        "android/client/renderengine",
    }
)
COMPONENT_PREFIX = (
    "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/"
)
GLASS_STYLE_REL = (
    "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/GlassStyle.kt"
)
THEME_ROOT_PREFIX = (
    "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/"
)
STYLE_CORE_PREFIX = (
    "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/"
)
LEGACY_DESIGNSYSTEM_PACKS_PREFIX = (
    "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/packs/"
)
STYLE_PACKS_PREFIX = (
    "android/client/stylepacks/src/main/java/com/mine/mio/core/designsystem/theme/style/packs/"
)
DESIGNSYSTEM_DEBUG_ROOT_PREFIX = "android/client/designsystem/src/debug/"
DESIGNSYSTEM_DEBUG_PREVIEW_FIXTURE_REL = (
    "android/client/designsystem/src/debug/java/com/mine/mio/core/designsystem/theme/style/IdePreviewStyleFixture.kt"
)
DESIGNSYSTEM_RELEASE_PREVIEW_STUB_REL = (
    "android/client/designsystem/src/release/java/com/mine/mio/core/designsystem/theme/style/IdePreviewStyleFixture.kt"
)
STYLEPACKS_DEBUG_ROOT_PREFIX = "android/client/stylepacks/src/debug/"
DEBUG_PACKS_PREFIX = (
    "android/client/stylepacks/src/debug/java/com/mine/mio/core/designsystem/theme/style/packs/debug/"
)
RELEASE_STUB_REL = (
    "android/client/stylepacks/src/release/java/com/mine/mio/core/designsystem/theme/style/packs/debug/ReleaseDevStylePackController.kt"
)
BASELINE_REL = "tools/style_socket_baseline.json"
COLOR_SCHEME_RATCHET_REL = "tools/android_color_scheme_ratchet.json"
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


RATCHET_MODULE_KEY_RE = re.compile(r"\Aandroid/(?:app|(?:feature|client)/[a-z][a-z0-9_-]*)\Z")


def _load_json_reject_duplicate_keys(raw_text: str) -> object:
    def _pairs_hook(pairs: list[tuple[str, object]]) -> dict[str, object]:
        obj: dict[str, object] = {}
        for k, v in pairs:
            if k in obj:
                raise ValueError(f"duplicate JSON key `{k}`")
            obj[k] = v
        return obj

    return json.loads(raw_text, object_pairs_hook=_pairs_hook)


def _load_and_validate_color_scheme_ratchet(root: Path) -> tuple[dict[str, int] | None, list[str]]:
    """Fail-Closed loader for `tools/android_color_scheme_ratchet.json`."""
    path = root / COLOR_SCHEME_RATCHET_REL
    if not path.is_file():
        return None, [
            f"[S8c color-scheme-ratchet] 缺失必需基线文件 `{COLOR_SCHEME_RATCHET_REL}`（Fail-Closed）"
        ]
    try:
        data = _load_json_reject_duplicate_keys(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError, ValueError) as exc:
        return None, [
            f"[S8c color-scheme-ratchet] 基线文件 `{COLOR_SCHEME_RATCHET_REL}` JSON 损坏或存在重复键（Fail-Closed）: {exc}"
        ]
    if (
        not isinstance(data, dict)
        or type(data.get("version")) is not int
        or data.get("version") != 1
        or not isinstance(data.get("modules"), dict)
    ):
        return None, [
            f"[S8c color-scheme-ratchet] `{COLOR_SCHEME_RATCHET_REL}` schema 非法（必须包含整数 version=1 与 modules 对象）"
        ]
    errs: list[str] = []
    caps: dict[str, int] = {}
    for mod, raw_cap in data["modules"].items():
        if not isinstance(mod, str) or not RATCHET_MODULE_KEY_RE.match(mod):
            errs.append(
                f"[S8c color-scheme-ratchet] 非法模块键 `{mod!r}`（必须严格匹配 canonical Android 模块路径 `android/(app|(feature|client)/<name>)`）"
            )
            continue
        if mod in RATCHET_FORBIDDEN_MODULES:
            errs.append(
                f"[S8c color-scheme-ratchet] 禁止将零容忍/豁免模块 `{mod}` 偷渡写入 `{COLOR_SCHEME_RATCHET_REL}`"
            )
            continue
        if type(raw_cap) is not int or raw_cap < 0:
            errs.append(
                f"[S8c color-scheme-ratchet] 模块 `{mod}` 上限必须为非负整数，实际为 `{raw_cap!r}`"
            )
            continue
        if not (root / mod).is_dir():
            errs.append(
                f"[S8c color-scheme-ratchet] 幽灵模块 `{mod}` 在工作区中不存在（Fail-Closed）"
            )
            continue
        caps[mod] = raw_cap
    return (None if errs else caps), errs


def evaluate_style_socket_gate(
    root: Path = ROOT,
    *,
    strict_zero_debt: bool = False,
) -> tuple[list[str], list[str]]:
    """Run full S1-S8c gate and return `(errors, debt_notes)`."""
    errors: list[str] = []
    debt_notes: list[str] = []

    # 0. Fail-Closed guards against legacy baseline or legacy designsystem/.../packs resurrection
    errors.extend(check_no_legacy_baseline(root))
    legacy_packs_dir = root / LEGACY_DESIGNSYSTEM_PACKS_PREFIX
    if os.path.lexists(legacy_packs_dir):
        errors.append(
            f"[S5 legacy-packs-resurrected] `{LEGACY_DESIGNSYSTEM_PACKS_PREFIX}` 已迁至 `:client:stylepacks`，严禁在 `:client:designsystem` 复辟"
        )

    # 1. Fail-closed check for Android code roots & scan ALL non-exempt business modules (S1-S4, S6 + S8c count)
    s8c_hits_by_module: dict[str, list[str]] = {}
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
            for ln in rules.find_static_material_theme_color_scheme_imports(src):
                errors.append(
                    f"[S8c static-color-scheme-import] {rel}:{ln} (static import of MaterialTheme.colorScheme/* is strictly forbidden — prevents folding Ratchet count)"
                )
            cs_lines = rules.find_material_theme_color_scheme_lines(src)
            if cs_lines:
                mod = module_of(rel)
                s8c_hits_by_module.setdefault(mod, []).extend(f"{rel}:{ln}" for ln in cs_lines)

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

    # 2b. S8b: Strict 0 tolerance for `MaterialTheme.colorScheme` across ALL of `:client:designsystem/src/main/`
    #     (component/, GlassStyle.kt, theme/style/Default*Renderers) AND `:client:stylepacks/src/{main,debug}/`
    glass_style_file = root / GLASS_STYLE_REL
    if not glass_style_file.is_file():
        errors.append(f"[S8b component-color-scheme] 缺失必检文件 `{GLASS_STYLE_REL}`（Fail-Closed）")
    for s8b_root in (
        "android/client/designsystem/src/main/",
        "android/client/stylepacks/src/main/",
        "android/client/stylepacks/src/debug/",
    ):
        for kt_file, rel in _iter_kt_files(root / s8b_root, root):
            src = kt_file.read_text(encoding="utf-8")
            for ln in rules.find_static_material_theme_color_scheme_imports(src):
                errors.append(
                    f"[S8b static-color-scheme-import] {rel}:{ln} (static import of MaterialTheme.colorScheme/* forbidden in designsystem/stylepacks)"
                )
            for ln in rules.find_material_theme_color_scheme_lines(src):
                errors.append(
                    f"[S8b component-color-scheme] {rel}:{ln} (MaterialTheme.colorScheme forbidden in designsystem/stylepacks — use MaterialTheme.styleColors.colorScheme)"
                )

    # 3. Scan `:client:stylepacks` `src/main/.../packs/` & `src/debug/.../packs/debug/` for S4 (Fail-Closed)
    style_packs_dir = root / STYLE_PACKS_PREFIX
    if not style_packs_dir.is_dir() or not _iter_kt_files(style_packs_dir, root):
        errors.append(f"styleSocketGate[S4]: 风格包目录缺失或为空 `{STYLE_PACKS_PREFIX}`（fail-closed）")
    else:
        for kt_file, rel in _iter_kt_files(style_packs_dir, root):
            errors.extend(rules.scan_s4_only(kt_file.read_text(encoding="utf-8"), rel))
    for kt_file, rel in _iter_kt_files(root / DEBUG_PACKS_PREFIX, root):
        errors.extend(rules.scan_s4_only(kt_file.read_text(encoding="utf-8"), rel))

    # 4. S5: Style core purity in `:client:designsystem` `theme/style/` and direct `theme/*.kt` (strict 0 allowlist)
    theme_root_dir = root / THEME_ROOT_PREFIX
    if theme_root_dir.is_dir():
        for kt_file in sorted(theme_root_dir.glob("*.kt")):
            rel = kt_file.relative_to(root).as_posix()
            errors.extend(rules.scan_s5_style_core(kt_file.read_text(encoding="utf-8"), rel))

    style_core_dir = root / STYLE_CORE_PREFIX
    if not style_core_dir.is_dir():
        errors.append(f"styleSocketGate[S5]: 风格内核目录缺失 `{STYLE_CORE_PREFIX}`（fail-closed）")
    else:
        core_files = _iter_kt_files(style_core_dir, root)
        if not core_files:
            errors.append(f"styleSocketGate[S5]: `{STYLE_CORE_PREFIX}` 未找到任何内核 `.kt` 文件（fail-closed）")
        for kt_file, rel in core_files:
            errors.extend(rules.scan_s5_style_core(kt_file.read_text(encoding="utf-8"), rel))

    # 5. S7 & S7b: Dual-module Release 0-byte isolation (:client:stylepacks + :client:designsystem)
    errors.extend(rules.verify_s7_release_stub(root / RELEASE_STUB_REL, RELEASE_STUB_REL))
    errors.extend(
        rules.verify_s7_debug_preview_fixture(
            root / DESIGNSYSTEM_DEBUG_PREVIEW_FIXTURE_REL, DESIGNSYSTEM_DEBUG_PREVIEW_FIXTURE_REL
        )
    )
    errors.extend(
        rules.verify_s7_release_preview_stub(
            root / DESIGNSYSTEM_RELEASE_PREVIEW_STUB_REL, DESIGNSYSTEM_RELEASE_PREVIEW_STUB_REL
        )
    )

    stylepacks_debug_dir = root / STYLEPACKS_DEBUG_ROOT_PREFIX
    if stylepacks_debug_dir.is_dir():
        for _, rel in _iter_kt_files(stylepacks_debug_dir, root):
            if not rel.startswith(DEBUG_PACKS_PREFIX):
                errors.append(
                    f"[S7 release-isolation] {rel} — stylepacks/src/debug/ files must live exclusively under `{DEBUG_PACKS_PREFIX}`"
                )

    designsystem_debug_dir = root / DESIGNSYSTEM_DEBUG_ROOT_PREFIX
    if designsystem_debug_dir.is_dir():
        for _, rel in _iter_kt_files(designsystem_debug_dir, root):
            if rel != DESIGNSYSTEM_DEBUG_PREVIEW_FIXTURE_REL:
                errors.append(
                    f"[S7 release-isolation] {rel} — designsystem/src/debug/ may ONLY contain `{DESIGNSYSTEM_DEBUG_PREVIEW_FIXTURE_REL}`"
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

    # 6. S8a: Strict production allowlist for ColorCatalogFacade, ColorSource, and StyleSystemBootstrap
    for top in S8A_CODE_ROOTS:
        top_dir = root / top
        if not top_dir.is_dir():
            continue
        for kt_file, rel in _iter_kt_files(top_dir, root):
            if TEST_SOURCE_DIR_RE.search(rel) or rel.startswith("android/app/baselineprofile/"):
                continue
            errors.extend(rules.scan_s8a_color_facade_and_bootstrap(kt_file.read_text(encoding="utf-8"), rel))

    # 7. S8c: Fail-Closed Ratchet for legacy business MaterialTheme.colorScheme counts
    ratchet_caps, ratchet_errs = _load_and_validate_color_scheme_ratchet(root)
    errors.extend(ratchet_errs)
    if ratchet_caps is not None:
        total_actual = sum(len(hits) for hits in s8c_hits_by_module.values())
        total_cap = sum(ratchet_caps.values())
        active_mods = sorted(
            (
                (mod, len(s8c_hits_by_module.get(mod, ())), ratchet_caps.get(mod, 0))
                for mod in set(s8c_hits_by_module) | set(ratchet_caps)
                if len(s8c_hits_by_module.get(mod, ())) > 0 or ratchet_caps.get(mod, 0) > 0
            ),
            key=lambda item: (-item[1], -item[2], item[0]),
        )
        for mod, hits in sorted(s8c_hits_by_module.items()):
            actual = len(hits)
            if mod not in ratchet_caps:
                sample = ", ".join(hits[:5])
                errors.append(
                    f"[S8c color-scheme-ratchet] {mod} 未在 `{COLOR_SCHEME_RATCHET_REL}` 登记却出现 {actual} 处 MaterialTheme.colorScheme（新模块与 :client:color 严格 0 容忍，请改用 MaterialTheme.styleColors.colorScheme）: {sample}"
                )
            elif actual > ratchet_caps[mod]:
                cap = ratchet_caps[mod]
                sample = ", ".join(hits[:5])
                errors.append(
                    f"[S8c color-scheme-ratchet] {mod} 存量 MaterialTheme.colorScheme 超标 ({actual} > {cap})，严禁新增（请改用 MaterialTheme.styleColors.colorScheme）: {sample}"
                )
        if total_actual > 0 or total_cap > 0:
            top_preview = ", ".join(f"{mod}={actual}/{cap}" for mod, actual, cap in active_mods[:5])
            debt_msg = (
                f"[ACTIVE_DEBT] S8c `{COLOR_SCHEME_RATCHET_REL}` 存量欠债: "
                f"actual={total_actual}, ratchet_cap={total_cap}, modules={len(active_mods)} "
                f"(top: {top_preview})"
            )
            debt_notes.append(debt_msg)
            if strict_zero_debt:
                errors.append(
                    f"[S8c zero-debt] --zero-debt 终验未归零（actual={total_actual}, ratchet_cap={total_cap}, "
                    f"modules={len(active_mods)}; top: {top_preview}）——"
                    "全量收口前严禁宣称零欠债完成"
                )

    return errors, debt_notes


def run_style_socket_gate(root: Path = ROOT, *, strict_zero_debt: bool = False) -> list[str]:
    errors, _ = evaluate_style_socket_gate(root, strict_zero_debt=strict_zero_debt)
    return errors


def main(argv: list[str] | None = None) -> int:
    args = list(sys.argv[1:] if argv is None else argv)
    unknown = [a for a in args if a not in ("--zero-debt",)]
    if unknown:
        print(f"styleSocketGate ✗ 未知参数: {' '.join(unknown)}（仅支持 --zero-debt）", file=sys.stderr)
        return 2
    strict_zero_debt = "--zero-debt" in args

    errors, debt_notes = evaluate_style_socket_gate(ROOT, strict_zero_debt=strict_zero_debt)
    for note in debt_notes:
        print(note)
    if not errors:
        mode_note = "全仓零欠债终验通过（--zero-debt）" if strict_zero_debt else "S1-S8b 严格 0 容忍，S8c Fail-Closed 存量棘轮合规"
        print(
            "styleSocketGate ✓ 全仓 Android S1-S8c 风格插槽、三层色彩漏斗与双模块零字节隔离门禁通过"
            f"（{mode_note}）"
        )
        return 0
    for item in errors[:80]:
        print(f"styleSocketGate ✗ {item}", file=sys.stderr)
    print(
        f"styleSocketGate：发现 {len(errors)} 处破坏 StylePack 插槽 / 内核纯度 / 色彩漏斗 / Release 隔离或基线违规，"
        "参见 tools/style_socket_rules.py",
        file=sys.stderr,
    )
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
