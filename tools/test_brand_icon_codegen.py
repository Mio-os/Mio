#!/usr/bin/env python3
"""Unit tests for Android build-time brand icon catalog codegen (`generate_brand_icons.py`)."""

from __future__ import annotations

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

TOOLS_DIR = Path(__file__).resolve().parent
CODEGEN_DIR = TOOLS_DIR / "codegen"
REPO_ROOT = TOOLS_DIR.parent
if str(CODEGEN_DIR) not in sys.path:
    sys.path.insert(0, str(CODEGEN_DIR))

import generate_brand_icons as gbi


class SilhouetteParityTests(unittest.TestCase):
    def test_current_color_and_no_fill_are_silhouette(self) -> None:
        self.assertTrue(
            gbi.is_silhouette_svg(
                '<svg fill="currentColor" viewBox="0 0 24 24"><path d="M0 0h24"/></svg>'
            )
        )
        self.assertTrue(
            gbi.is_silhouette_svg(
                '<svg style="fill:currentColor"><path d="M0 0h24"/></svg>'
            )
        )
        self.assertTrue(
            gbi.is_silhouette_svg('<svg viewBox="0 0 24 24"><path d="M0 0h24"/></svg>')
        )

    def test_single_gray_variants_are_silhouette(self) -> None:
        self.assertTrue(gbi.is_silhouette_svg('<path d="M0 0h24" fill="#000"/>'))
        self.assertTrue(gbi.is_silhouette_svg('<path d="M0 0h24" fill="black"/>'))
        self.assertTrue(gbi.is_silhouette_svg('<path d="M0 0h24" fill="#fff"/>'))
        self.assertTrue(
            gbi.is_silhouette_svg('<path d="M0 0h24" fill="rgb(128,128,128)"/>')
        )
        # Same gray in different notations (#000 == black) -> still single gray
        self.assertTrue(
            gbi.is_silhouette_svg('<path fill="#000"/><path fill="black"/>')
        )
        # Alpha hex & named grays
        self.assertTrue(gbi.is_silhouette_svg('<path fill="#000f"/>'))
        self.assertTrue(gbi.is_silhouette_svg('<path fill="#808080ff"/>'))
        self.assertTrue(gbi.is_silhouette_svg('<path fill="dimgray"/>'))

    def test_two_distinct_grays_are_not_silhouette(self) -> None:
        self.assertFalse(
            gbi.is_silhouette_svg('<path fill="#000"/><path fill="#fff"/>')
        )
        self.assertFalse(
            gbi.is_silhouette_svg(
                '<path fill="rgb(0,0,0)"/><path fill="rgb(128,128,128)"/>'
            )
        )

    def test_colored_hex_rgb_and_unknown_names_are_not_silhouette(self) -> None:
        self.assertFalse(gbi.is_silhouette_svg('<path d="M0 0h24" fill="#ff0000"/>'))
        self.assertFalse(gbi.is_silhouette_svg('<path d="M0 0h24" fill="#F0529C"/>'))
        self.assertFalse(
            gbi.is_silhouette_svg('<path d="M0 0h24" fill="rgb(0,204,112)"/>')
        )
        self.assertFalse(gbi.is_silhouette_svg('<path d="M0 0h24" fill="gold"/>'))
        self.assertFalse(
            gbi.is_silhouette_svg('<path d="M0 0h24" fill="none" stroke="#4D6BFE"/>')
        )

    def test_gradient_url_uses_stop_color(self) -> None:
        self.assertFalse(
            gbi.is_silhouette_svg(
                '<linearGradient id="grad"><stop stop-color="#4D6BFE"/></linearGradient>'
                '<path fill="url(#grad)"/>'
            )
        )
        self.assertTrue(
            gbi.is_silhouette_svg(
                '<linearGradient id="grad"><stop stop-color="currentColor"/></linearGradient>'
                '<path fill="url(#grad)"/>'
            )
        )

    def test_none_transparent_and_non_color_attrs_are_silhouette(self) -> None:
        self.assertTrue(
            gbi.is_silhouette_svg('<path fill="none" stroke="transparent"/>')
        )
        self.assertTrue(
            gbi.is_silhouette_svg(
                '<svg fill-opacity="0.5" fill-rule="evenodd" style="flex:none;line-height:1">'
                '<path stroke-width="2" fill="currentColor"/></svg>'
            )
        )


class ParseAssetNameTests(unittest.TestCase):
    def test_parse_asset_name_handles_all_theme_and_color_suffixes(self) -> None:
        self.assertEqual(gbi.parse_asset_name("kimi-on-light.svg"), ("kimi", "Light"))
        self.assertEqual(gbi.parse_asset_name("kimi-on-dark.svg"), ("kimi", "Dark"))
        self.assertEqual(
            gbi.parse_asset_name("kimi-color-light.svg"), ("kimi", "Light")
        )
        self.assertEqual(gbi.parse_asset_name("kimi-light.svg"), ("kimi", "Light"))
        self.assertEqual(gbi.parse_asset_name("kimi-dark.svg"), ("kimi", "Dark"))
        self.assertEqual(
            gbi.parse_asset_name("deepseek-color.svg"), ("deepseek", "Base")
        )
        self.assertEqual(gbi.parse_asset_name("openai.svg"), ("openai", "Base"))
        self.assertEqual(gbi.parse_asset_name("ai-360.svg"), ("ai360", "Base"))
        self.assertIsNone(gbi.parse_asset_name("---.svg"))


class BrandIconCodegenCheckModeTests(unittest.TestCase):
    def _seed_icons(self, root: Path) -> None:
        model_dir = root / gbi.ICONS_REL / "model"
        provider_dir = root / gbi.ICONS_REL / "provider"
        model_dir.mkdir(parents=True, exist_ok=True)
        provider_dir.mkdir(parents=True, exist_ok=True)
        (model_dir / "openai.svg").write_text(
            '<svg fill="currentColor"><path d="M0 0h24"/></svg>',
            encoding="utf-8",
            newline="\n",
        )
        (model_dir / "kimi-on-light.svg").write_text(
            '<svg><path fill="#1783FF"/></svg>',
            encoding="utf-8",
            newline="\n",
        )
        (model_dir / "kimi-on-dark.svg").write_text(
            '<svg><path fill="#1783FF"/><path fill="#fff"/></svg>',
            encoding="utf-8",
            newline="\n",
        )
        (provider_dir / "anthropic.svg").write_text(
            '<svg fill="currentColor"><path d="M0 0h24"/></svg>',
            encoding="utf-8",
            newline="\n",
        )

    def test_check_mode_returns_zero_when_synced_and_nonzero_on_drift(self) -> None:
        script = CODEGEN_DIR / "generate_brand_icons.py"
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._seed_icons(root)

            # Before generation -> --check must fail non-zero
            missing_res = subprocess.run(
                [sys.executable, str(script), "--root", str(root), "--check"],
                capture_output=True,
                text=True,
            )
            self.assertNotEqual(missing_res.returncode, 0)

            # Generate -> --check must return 0
            gen_res = subprocess.run(
                [sys.executable, str(script), "--root", str(root)],
                capture_output=True,
                text=True,
            )
            self.assertEqual(gen_res.returncode, 0, msg=gen_res.stderr)

            ok_res = subprocess.run(
                [sys.executable, str(script), "--root", str(root), "--check"],
                capture_output=True,
                text=True,
            )
            self.assertEqual(ok_res.returncode, 0, msg=ok_res.stderr)

            # Tamper with generated file -> --check must fail non-zero
            out_file = root / gbi.OUT_KT_REL
            out_file.write_text(
                out_file.read_text(encoding="utf-8") + "\n// tampered\n",
                encoding="utf-8",
                newline="\n",
            )
            drift_res = subprocess.run(
                [sys.executable, str(script), "--root", str(root), "--check"],
                capture_output=True,
                text=True,
            )
            self.assertNotEqual(drift_res.returncode, 0)

    def test_live_repo_check_mode_passes(self) -> None:
        script = CODEGEN_DIR / "generate_brand_icons.py"
        res = subprocess.run(
            [sys.executable, str(script), "--check"],
            capture_output=True,
            text=True,
        )
        self.assertEqual(res.returncode, 0, msg=res.stderr)

    def test_duplicate_normalized_slug_collision_raises_instead_of_silent_overwrite(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            model_dir = root / gbi.ICONS_REL / "model"
            model_dir.mkdir(parents=True, exist_ok=True)
            (model_dir / "foo.svg").write_text('<svg><path fill="#000"/></svg>', encoding="utf-8")
            (model_dir / "foo-color.svg").write_text('<svg><path fill="#ff0000"/></svg>', encoding="utf-8")
            with self.assertRaises(ValueError) as ctx:
                gbi.scan_brand_icons(root)
            self.assertIn("foo.svg", str(ctx.exception))
            self.assertIn("foo-color.svg", str(ctx.exception))


if __name__ == "__main__":
    unittest.main(verbosity=2)
