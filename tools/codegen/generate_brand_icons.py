#!/usr/bin/env python3
"""Build-time static catalog generator for Android brand icon SVG assets.

Scans `android/client/designsystem/src/main/assets/icons/{provider,model,tools}/*.svg`
and generates `GeneratedBrandIconCatalog.kt` (LF line endings) with:
  - `ASSET_FINGERPRINT`: 16-char lowercase SHA-256 hex of all sorted asset paths + contents
  - `variantsByType`: pre-parsed slug -> AssetVariants(base, light, dark) map
  - `silhouetteByPath`: pre-computed silhouette flag matching `SvgSilhouette.kt` verbatim

Usage:
  python tools/codegen/generate_brand_icons.py          # generate GeneratedBrandIconCatalog.kt
  python tools/codegen/generate_brand_icons.py --check  # exit non-zero if generated file drifts
"""

from __future__ import annotations

import argparse
import difflib
import hashlib
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent.parent
ICONS_REL = Path("android/client/designsystem/src/main/assets/icons")
OUT_KT_REL = Path(
    "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/GeneratedBrandIconCatalog.kt"
)

ICON_TYPES: tuple[tuple[str, str], ...] = (
    ("Provider", "provider"),
    ("Model", "model"),
    ("Tool", "tools"),
)

# Exact port of `SvgSilhouette.kt` regex & lookup tables.
PAINT_VALUE_PATTERN = re.compile(
    r"""(?:fill|stroke|stop-color)\s*[:=]\s*["']?\s*([^"';)}]+)""",
    re.IGNORECASE,
)
NUMBER_PATTERN = re.compile(r"\d+(?:\.\d+)?")

NON_COLOR_VALUES: frozenset[str] = frozenset(
    {
        "none",
        "transparent",
        "currentcolor",
        "inherit",
        "unset",
        "initial",
        "context-fill",
        "context-stroke",
    }
)

NAMED_GRAYS: dict[str, str] = {
    "black": "0,0,0",
    "white": "255,255,255",
    "gray": "128,128,128",
    "grey": "128,128,128",
    "silver": "192,192,192",
    "gainsboro": "220,220,220",
    "whitesmoke": "245,245,245",
    "dimgray": "105,105,105",
    "dimgrey": "105,105,105",
    "darkgray": "169,169,169",
    "darkgrey": "169,169,169",
    "lightgray": "211,211,211",
    "lightgrey": "211,211,211",
}


def hex_gray_key(value: str) -> str | None:
    digits = value.removeprefix("#")
    if len(digits) in (3, 4):
        expanded = "".join(ch + ch for ch in digits[:3])
    elif len(digits) in (6, 8):
        expanded = digits[:6]
    else:
        return None
    try:
        r = int(expanded[0:2], 16)
        g = int(expanded[2:4], 16)
        b = int(expanded[4:6], 16)
    except ValueError:
        return None
    return f"{r},{g},{b}" if (r == g and g == b) else None


def rgb_gray_key(value: str) -> str | None:
    channels: list[int] = []
    for match in NUMBER_PATTERN.finditer(value):
        token = match.group(0)
        try:
            channels.append(int(token))
        except ValueError:
            continue
        if len(channels) == 3:
            break
    if len(channels) < 3:
        return None
    r, g, b = channels
    return f"{r},{g},{b}" if (r == g and g == b) else None


def _gray_key(value: str) -> str | None:
    if value.startswith("#"):
        return hex_gray_key(value)
    if value.startswith("rgb"):
        return rgb_gray_key(value)
    return NAMED_GRAYS.get(value)


def is_silhouette_svg(text: str) -> bool:
    """Exact port of `SvgSilhouette.kt::isSilhouetteSvg`."""
    grays: set[str] = set()
    for match in PAINT_VALUE_PATTERN.finditer(text):
        value = match.group(1).strip().lower()
        if value in NON_COLOR_VALUES or value.startswith("url("):
            continue
        gray = _gray_key(value)
        if gray is None:
            return False
        grays.add(gray)
        if len(grays) > 1:
            return False
    return True


def normalize_slug(raw: str) -> str:
    return "".join(ch for ch in raw.lower() if ch.isalnum())


def parse_asset_name(file_name: str) -> tuple[str, str] | None:
    """Exact port of `BrandIconResolver.kt::parseAssetName`.

    Returns `(normalized_key, theme)` where `theme` is `"Base"`, `"Light"`, or `"Dark"`.
    """
    stem = file_name.removesuffix(".svg")
    if stem.endswith("-on-light"):
        theme = "Light"
        stem = stem.removesuffix("-on-light")
    elif stem.endswith("-on-dark"):
        theme = "Dark"
        stem = stem.removesuffix("-on-dark")
    elif stem.endswith("-light"):
        theme = "Light"
        stem = stem.removesuffix("-light")
    elif stem.endswith("-dark"):
        theme = "Dark"
        stem = stem.removesuffix("-dark")
    else:
        theme = "Base"
    stem = stem.removesuffix("-color")
    key = normalize_slug(stem)
    return (key, theme) if key else None


def _kt_str(value: str) -> str:
    escaped = value.replace("\\", "\\\\").replace('"', '\\"').replace("$", "\\$")
    return f'"{escaped}"'


def _format_variants(entry: dict[str, str | None]) -> str:
    args: list[str] = []
    if entry.get("Base") is not None:
        args.append(f'base = {_kt_str(entry["Base"])}')
    if entry.get("Light") is not None:
        args.append(f'light = {_kt_str(entry["Light"])}')
    if entry.get("Dark") is not None:
        args.append(f'dark = {_kt_str(entry["Dark"])}')
    return f"AssetVariants({', '.join(args)})"


def scan_brand_icons(
    root: Path = ROOT,
) -> tuple[str, dict[str, dict[str, dict[str, str | None]]], dict[str, bool]]:
    icons_dir = root / ICONS_REL
    variants_by_type: dict[str, dict[str, dict[str, str | None]]] = {}
    silhouette_by_path: dict[str, bool] = {}
    fingerprint_items: list[tuple[str, str]] = []

    for kt_enum, dir_name in ICON_TYPES:
        sub_dir = icons_dir / dir_name
        per_key: dict[str, dict[str, str | None]] = {}
        if sub_dir.is_dir():
            svg_files = sorted(
                (p for p in sub_dir.iterdir() if p.is_file() and p.name.endswith(".svg")),
                key=lambda p: p.name,
            )
            for svg_path in svg_files:
                file_name = svg_path.name
                asset_path = f"icons/{dir_name}/{file_name}"
                text = svg_path.read_text(encoding="utf-8")
                fingerprint_items.append((asset_path, text))
                silhouette_by_path[asset_path] = is_silhouette_svg(text)

                parsed = parse_asset_name(file_name)
                if parsed is None:
                    continue
                key, theme = parsed
                bucket = per_key.setdefault(key, {"Base": None, "Light": None, "Dark": None})
                existing = bucket[theme]
                if existing is not None:
                    raise ValueError(
                        f"brandIconGate: 图标键冲突 ({dir_name}/{key}[{theme}]): "
                        f"`{existing}` 与 `{file_name}` 归一化后重叠，请删除冗余文件。"
                    )
                bucket[theme] = file_name
        variants_by_type[kt_enum] = dict(sorted(per_key.items()))

    fingerprint_items.sort(key=lambda item: item[0])
    hasher = hashlib.sha256()
    for asset_path, text in fingerprint_items:
        hasher.update(asset_path.encode("utf-8"))
        hasher.update(b"\0")
        hasher.update(text.encode("utf-8"))
        hasher.update(b"\0")
    fingerprint = hasher.hexdigest()[:16]

    sorted_silhouettes = dict(sorted(silhouette_by_path.items()))
    return fingerprint, variants_by_type, sorted_silhouettes


def render_kotlin(root: Path = ROOT) -> tuple[str, dict[str, int]]:
    fingerprint, variants_by_type, silhouette_by_path = scan_brand_icons(root)

    lines: list[str] = [
        "// GENERATED BY tools/codegen/generate_brand_icons.py — DO NOT EDIT MANUALLY.",
        "// Regenerate: python tools/codegen/generate_brand_icons.py",
        "package com.mine.mio.core.designsystem.component",
        "",
        "internal object GeneratedBrandIconCatalog {",
        f'    const val ASSET_FINGERPRINT: String = "{fingerprint}"',
        "",
        "    val variantsByType: Map<BrandIconType, Map<String, AssetVariants>> = mapOf(",
    ]

    for kt_enum, _ in ICON_TYPES:
        entries = variants_by_type[kt_enum]
        if not entries:
            lines.append(f"        BrandIconType.{kt_enum} to emptyMap(),")
            continue
        lines.append(f"        BrandIconType.{kt_enum} to mapOf(")
        for key, variant_map in entries.items():
            lines.append(f"            {_kt_str(key)} to {_format_variants(variant_map)},")
        lines.append("        ),")

    lines.append("    )")
    lines.append("")
    lines.append("    val silhouetteByPath: Map<String, Boolean> = mapOf(")
    for asset_path, is_sil in silhouette_by_path.items():
        bool_lit = "true" if is_sil else "false"
        lines.append(f"        {_kt_str(asset_path)} to {bool_lit},")
    lines.append("    )")
    lines.append("}")
    lines.append("")

    content = "\n".join(lines)
    stats = {
        "svgCount": len(silhouette_by_path),
        "providerKeys": len(variants_by_type["Provider"]),
        "modelKeys": len(variants_by_type["Model"]),
        "toolKeys": len(variants_by_type["Tool"]),
        "kotlinLines": len(content.splitlines()),
    }
    return content, stats


def _read_utf8_exact(path: Path) -> str:
    with path.open("r", encoding="utf-8", newline="") as fh:
        return fh.read()


def _write_utf8_lf(path: Path, content: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8", newline="\n") as fh:
        fh.write(content)


def _diff_summary(label: str, expected: str, actual: str) -> str:
    diff = list(
        difflib.unified_diff(
            actual.splitlines(keepends=True),
            expected.splitlines(keepends=True),
            fromfile=f"{label} (disk)",
            tofile=f"{label} (expected)",
            n=2,
        )
    )
    snippet = "".join(diff[:20]).strip()
    return (
        f"brandIconGate: `{label}` 已过时或被手工篡改！"
        f"请运行 `python tools/codegen/generate_brand_icons.py`。\n{snippet}"
    )


def check_brand_icons_synced(root: Path = ROOT) -> list[str]:
    """Return error list (empty when `GeneratedBrandIconCatalog.kt` is byte-identical)."""
    try:
        expected, _ = render_kotlin(root)
    except ValueError as exc:
        return [str(exc)]
    out_path = root / OUT_KT_REL
    if not out_path.is_file():
        return [
            f"brandIconGate: 缺少生成文件 `{OUT_KT_REL.as_posix()}`，"
            "请运行 `python tools/codegen/generate_brand_icons.py`。"
        ]
    actual = _read_utf8_exact(out_path)
    if actual != expected:
        return [_diff_summary(OUT_KT_REL.as_posix(), expected, actual)]
    return []


def generate_brand_icons(root: Path = ROOT) -> tuple[Path, dict[str, int]]:
    content, stats = render_kotlin(root)
    out_path = root / OUT_KT_REL
    _write_utf8_lf(out_path, content)
    return out_path, stats


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Generate static Kotlin brand icon catalog from SVG assets."
    )
    parser.add_argument(
        "--check",
        action="store_true",
        help="Exit non-zero if GeneratedBrandIconCatalog.kt drifts from SVG assets.",
    )
    parser.add_argument(
        "--root",
        type=Path,
        default=ROOT,
        help="Repository root directory (defaults to repo root).",
    )
    args = parser.parse_args(argv)
    root = args.root.resolve()

    if args.check:
        errors = check_brand_icons_synced(root)
        if errors:
            for err in errors:
                print(f"✗ {err}", file=sys.stderr)
            return 1
        _, stats = render_kotlin(root)
        print(
            f"brandIconGate ✓ {stats['svgCount']} SVGs "
            f"(provider={stats['providerKeys']}, model={stats['modelKeys']}, tool={stats['toolKeys']}, "
            f"{stats['kotlinLines']}L 字节一致)"
        )
        return 0

    _, stats = generate_brand_icons(root)
    print(
        f"Generated {OUT_KT_REL.as_posix()} ({stats['kotlinLines']}L) from {stats['svgCount']} SVGs "
        f"(provider={stats['providerKeys']}, model={stats['modelKeys']}, tool={stats['toolKeys']})."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
