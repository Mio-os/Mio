# Mio Website Design System — Obsidian Studio Gallery

> Scope: Public product website & download hub (`website/`, hosted at `https://mio.minestars.cn`). Intentionally distinct from Mio's in-app warm-paper reading theme documented in root `DESIGN.md`.

## Visual Direction

Calibrated carbon-obsidian darkroom aesthetic inspired by flagship developer and hardware-studio software websites (Cursor / Apple Pro / Linear):

- **Ground & Surface Hierarchy**: Deep matte carbon obsidian (`#050507`) canvas; elevated obsidian panels (`#0F1116` → `#090A0E`) separated by 1px translucent specular borders (`rgba(255, 255, 255, 0.085)` / `0.16`) and subtle top inner rim highlights (`inset 0 1px 0 rgba(255, 255, 255, 0.08)`).
- **Lighting Signature**: Warm-platinum & glacial-silver studio rim light (`rgba(235, 228, 212, 0.24)`) illuminating the centerpiece Dual-Device Gallery Stage; pointer-tracked micro spotlight on Bento cards (`@media (hover: hover) and (pointer: fine)`).
- **Color Discipline**: Pure monochrome luminance contrast (`#F5F5F7` primary ink, `#9A9DA6` secondary copy, `#727782` muted metadata), solid porcelain-white primary CTA pills (`#F5F5F7` bg / `#050507` fg), and emerald (`#34D399`) reserved strictly for live online/sync indicators and copied-state confirmation.
- **Typography**: Self-hosted variable `Manrope` (Latin/numerals) paired with modern Chinese UI sans (`PingFang SC`, `HarmonyOS Sans SC`, `MiSans`, `Microsoft YaHei UI`) and self-hosted `JetBrains Mono` for versions, hashes, paths, and endpoints. Tabular numerals enabled globally.

## Page Cadence (One Focus Per Screen)

1. **Minimalist Translucent Header**: Baseless vector Mio butterfly mark (`public/mio-mark.svg`) + 4 links (`核心特性`, `使用指南`, `更新日志`, `下载中心`) + outlined CTA pill.
2. **Centered Editorial Hero + Dual-Device Gallery Stage**: Monumental 1-line headline, single calm subtitle, one pure-white primary OS-detected download pill + understated arrow link, leading directly into the wide brushed-platinum stage pairing Mio Desktop and overlapping Android companion views in sync.
3. **Asymmetric 12-Column Obsidian Bento (`7+5 / 5+7`)**: 4 sculptural capability modules with embedded monochrome architectural diagrams.
4. **Open 3-Column Cross-Device Strip**: Borderless hairline columns providing vertical pacing relief between Bento and Download sections.
5. **Minimalist 2-Column Flagship Download Hub**: Live `/api/releases.json` cards highlighting the detected OS, one-click SHA-256 copy, and collapsible install/upgrade guides.
6. **Multi-Page Closed-Source Portal (`src/styles/subpages.css`)**: `/guide` (sticky TOC + numbered obsidian guide cards & FAQ), `/changelog` (live latest release + historical rollback archive from `/api/releases.json`), `/privacy` (local-first data & network transparency matrix), `404.html` (sculpted obsidian fallback), and `1200×630` baseless-mark `public/og-image.png`.
