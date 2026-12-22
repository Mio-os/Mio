# Product

<!-- impeccable:product-schema 1 -->

## Platform

web

## Users

Tech-savvy individuals, developers, and privacy-conscious power users evaluating and downloading Mio — a local-first personal AI Agent that runs directly on their own Windows PC, Android phone, or private Linux server.

## Product Purpose

Serve as Mio's official flagship product website and direct download hub at `https://mio.minestars.cn`. Convince visitors within seconds that Mio is a serious, private, high-craft local AI Agent platform, clearly explain its core advantages with disciplined narrative hierarchy, and provide zero-friction downloads (Windows x64 Portable ZIP & Android ARM64 APK) with SHA-256 verification and concise install guides.

## Positioning

Unlike cloud-hosted chat wrappers, Mio runs a single Rust headless engine natively across your own devices (`libmio_ffi.so` embedded on Android, built-in Sidecar on Windows Portable, standalone service on Linux). Conversations, knowledge base, long-term memory, and OS-sandboxed tool execution stay 100% local on user hardware, while any client connects seamlessly to any node.

## Operating Context

Visitors arrive via desktop or mobile browsers (often from developer communities, GitHub, or personal recommendations) expecting the precision, restraint, and prestige of flagship developer software websites (Linear, Cursor, Raycast). Primary action is downloading the installer matching their current device.

## Capabilities and Constraints

- Live release metadata from `/api/releases.json` backed by Cloudflare R2 (`mio-releases`).
- Permanent latest download redirects `/download/latest/windows` and `/download/latest/android` with byte-range resume (`206`) and SHA-256 checksums.
- Current real packages: Windows Portable `v0.1.0` (`10.7 MB`, Windows 10/11 x64, unzip-and-run with local `data\` folder) and Android APK `v0.0.1-beta.1` (`19.1 MB`, ARM64, Android 8.0+).
- Core real capabilities: single Rust headless core (~70ms cold start on desktop), 97 built-in tools with OS-native sandboxes (AppContainer / Landlock / PRoot) and two-step approval for destructive commands, 3 local SQLite databases (`mio.db`, `knowledge.db`, `memory.db`) with AES-256-GCM key encryption, multi-model protocol support (Claude / OpenAI / Gemini), Agent Plugins 1.0, Hooks, Skills, and MCP runtime.
- Pure static frontend (Vite + TypeScript + CSS) served via Cloudflare Workers Static Assets; production `.ts`/`.css` files must stay ≤ 600 lines.
- No fabricated testimonials, user counts, enterprise logos, or pricing tiers (Mio is free to run locally with no account required).

## Brand Commitments

- Brand name: **Mio**
- Brand mark: refined minimalist line butterfly icon (`public/favicon.png`).
- Website aesthetic commitment (user-confirmed): Flagship dark obsidian aesthetic on the craft level of Linear, Cursor, and Raycast — cool calibrated obsidian dark canvas, razor-thin 1px specular borders, high-contrast crisp white primary CTA, restrained optical light depth, one focal point per screen, centered wide product showcase stage, clear narrative rhythm, and minimalist download hub. Explicitly replaces the muddy brown/terracotta in-app theme on the public website.

## Evidence on Hand

- App icon assets: `website/public/favicon.png`, `website/public/apple-touch-icon.png`
- Live R2 release artifacts & manifest: `https://mio.minestars.cn/api/releases.json`
- No third-party press logos, user counts, or paid plans (must not fabricate).

## Product Principles

1. **One focus per viewport**: Never crowd copy, buttons, metadata, and dense widgets into the same visual zone.
2. **Show, don't lecture**: Communicate multi-device local execution visually through a serene, museum-grade product stage instead of dumping internal engineering jargon.
3. **Calibrated obsidian prestige**: Rely on neutral obsidian depth, crisp luminance typography, 1px optical borders, and high-contrast monochrome CTAs rather than muddy accents or noisy badges.
4. **Effortless download trust**: Auto-detect visitor platform, lead with one unmistakable download CTA, and tuck SHA-256 & install steps cleanly out of the visual noise until needed.
