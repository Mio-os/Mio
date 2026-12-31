<div align="center">

<img src="desktop/src-tauri/icons/icon.png" width="96" height="96" alt="Mio" />

# Mio

**Touch what I touch, reach what I reach.**

A local-first, multi-device AI Agent system powered by a single headless Rust core.

<p>
  <a href="README.md">简体中文</a> ·
  <strong>English</strong> ·
  <a href="https://mio.minestars.cn">Website &amp; Downloads</a> ·
  <a href="https://mio.minestars.cn/guide">User Guide</a> ·
  <a href="https://mio.minestars.cn/changelog">Changelog</a> ·
  <a href="https://mio.minestars.cn/privacy">Privacy</a>
</p>

<p>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-AGPL--3.0-blue.svg" alt="License: AGPL-3.0" /></a>
  <a href="https://github.com/Mio-os/Mio/releases"><img src="https://img.shields.io/github/v/release/Mio-os/Mio?include_prereleases&label=Release" alt="Release" /></a>
  <img src="https://img.shields.io/badge/Core-Rust-orange.svg?logo=rust&logoColor=white" alt="Rust Core" />
  <img src="https://img.shields.io/badge/Desktop-Tauri%202%20%2B%20React%2019-24C8D8.svg?logo=tauri&logoColor=white" alt="Tauri 2 + React 19" />
  <img src="https://img.shields.io/badge/Mobile-Android%20Jetpack%20Compose-3DDC84.svg?logo=android&logoColor=white" alt="Android Jetpack Compose" />
</p>

</div>

---

## Why Mio?

Most AI clients are either thin web chat wrappers or fragmented codebases that duplicate agent logic and permission checks across platforms. **Mio takes a fundamentally different architectural approach**: one headless Rust runtime serves as the single source of truth across self-hosted servers, desktop apps, and native Android—unifying real system capabilities, OS-level sandboxing, and multi-device orchestration under one engine.

| Dimension | Typical AI Clients | Mio |
|---|---|---|
| **Architecture** | Platform-specific rewrites or thin web wrappers with diverging behavior | **Single headless Rust core** (`core/`) driving standalone server, Desktop (Tauri 2), and Android (embedded `libmio_ffi.so`) over a unified `/api/v1/*` HTTP + SSE protocol |
| **Security & Permissions** | Stripped-down chat only, or fragile client-side guardrails | **Rust single-source policy engine + native OS sandboxes** (AppContainer / Bubblewrap + Landlock / Seatbelt / PRoot); clients are pure state projections |
| **Device Continuity** | Isolated single-machine silos | **Multi-node device orchestration** connecting any local or remote node with physically isolated state and full backup support |
| **Data & Extensibility** | Cloud lock-in and closed toolchains | **Local-first SQLite + encrypted credentials**, with native QuickJS / Daemon plugins, lifecycle hooks, `SKILL.md` skills, and MCP / MCP Apps |

---

## Architecture

```mermaid
flowchart TB
    subgraph Clients["Native Multi-Platform Clients (Pure State Projection + StylePacks)"]
        Android["Android Client<br/>Jetpack Compose"]
        Desktop["Desktop / Web Client<br/>Tauri 2 + React 19"]
        Remote["Remote Nodes / Self-Hosted Web UI"]
    end

    subgraph Protocol["Unified Protocol & Native Bridge"]
        API["/api/v1/* HTTP + SSE<br/>(Local / Remote Nodes)"]
        FFI["Embedded FFI Bridge<br/>libmio_ffi.so (JNI)"]
    end

    subgraph Core["Single Headless Rust Core (core/crates/*)"]
        Server["mio-server / mio-kernel<br/>Session Scheduling · Policy Engine · Invalidation Stream"]
        Agent["mio-agent / mio-prompt / mio-llm<br/>Streaming Multi-Model · Context Compaction · Subagents"]
        Ext["mio-tools / mio-plugin / mio-knowledge<br/>Built-in Tools · QuickJS/Daemon Plugins · MCP · RAG"]
        DB["mio-db<br/>Local SQLite (Chat / Knowledge / Memory) + Encrypted Vault"]
    end

    subgraph Platforms["Platform Adapters & OS Sandboxes (core/platforms/*)"]
        Win["Windows<br/>AppContainer + Desktop Automation"]
        Nix["Linux / macOS<br/>Bubblewrap / Landlock / Seatbelt"]
        Droid["Android Host Bridge<br/>PRoot / Accessibility / WebView"]
    end

    Android --> FFI
    Android -.Remote Node.-> API
    Desktop --> API
    Remote --> API
    FFI --> Server
    API --> Server
    Server --> Agent
    Server --> Ext
    Agent --> DB
    Ext --> DB
    Ext --> Win
    Ext --> Nix
    Ext --> Droid
```

---

## Core Capabilities

- **Real Device Capabilities with Fine-Grained Authorization**: Full access to local filesystems, native terminals, controlled browsers, desktop & mobile UI automation, Linux container environments, and cross-device node orchestration—governed by independent permission levels and workspace trust rather than crippled feature sets.
- **Local-First & OS-Level Isolation**: Conversations, knowledge bases, and long-term memory live in local SQLite with encrypted credential storage. Command execution automatically integrates with AppContainer (Windows), Bubblewrap / Landlock (Linux), Seatbelt (macOS), or PRoot (Android).
- **Open Tooling & Extension Ecosystem**: Ships with a comprehensive built-in toolset (filesystem, shell, code execution, subagent orchestration, web search, knowledge & memory) plus first-class Agent Plugins (QuickJS / Daemon; see [examples/plugins/](examples/plugins/)), workspace lifecycle hooks, `SKILL.md` skills, and MCP (including OAuth 2.1 and MCP Apps).
- **Multi-Model Streaming & Long-Context Engine**: Native streaming adapters for OpenAI, Claude, Gemini, and custom OpenAI-compatible providers, paired with dynamic context compaction for long-running multi-step tasks.
- **Native Multi-Platform Design System**: Both Desktop (Tauri 2 + React 19) and Android (Jetpack Compose) ship with a native multi-style UI engine (StylePacks) rather than generic web views.

---

## Quick Start

### 1. Download Prebuilt Clients

Get the latest binaries from [mio.minestars.cn](https://mio.minestars.cn) or [GitHub Releases](https://github.com/Mio-os/Mio/releases):
- **Windows**: x64 portable package (ready to run with bundled local Rust runtime)
- **Android**: arm64-v8a APK (embeds `libmio_ffi.so` to run fully offline on-device, or connect to remote nodes)

### 2. Self-Host the Headless Server

```bash
cd core
cargo run --release -p mio-server -- --host 127.0.0.1 --port 8765
```

To serve the Web UI on the same port, build `desktop/` and pass `--web-dir <desktop/dist>`.

---

## Build from Source

### Prerequisites

| Target | Requirements |
|---|---|
| **Rust Core (`core/`)** | Rust stable toolchain |
| **Desktop / Web (`desktop/`)** | Node.js 20+, `pnpm` (plus Tauri 2 system prerequisites for native desktop bundles) |
| **Android (`android/`)** | JDK 17+, Android SDK (plus Android NDK if rebuilding the embedded Rust `.so`) |

### Local Development

```bash
# 1. Run local Rust server (defaults to 127.0.0.1:8765)
cd core
cargo run -p mio-server -- --host 127.0.0.1 --port 8765

# 2. Start Desktop / Web frontend dev server
cd desktop
pnpm install
pnpm dev

# 3. Compile Android client
cd android
./gradlew :app:compileDebugKotlin
```

---

## Project Structure

```text
Mio/
├── core/                      # Single headless Rust runtime & platform adapters
│   ├── crates/                # 13 platform-agnostic core crates
│   │   ├── mio-server         # HTTP / SSE server & API entrypoints
│   │   ├── mio-kernel         # Runtime kernel, workspace trust & policy engine
│   │   ├── mio-agent          # Agent loop, subagent orchestration & compaction
│   │   ├── mio-tools          # Built-in tools & execution scheduler
│   │   ├── mio-plugin         # QuickJS / Daemon plugins, hooks & MCP
│   │   ├── mio-llm            # Streaming multi-provider LLM adapters
│   │   ├── mio-knowledge      # Local knowledge base & retrieval
│   │   ├── mio-db             # SQLite persistence & encrypted credentials
│   │   ├── mio-ffi            # Embedded Android JNI bridge
│   │   └── ...                # mio-model / mio-http / mio-session / mio-prompt
│   └── platforms/             # OS host adapters (windows / desktop / desktop-host / android)
├── desktop/                   # Tauri 2 + React 19 + TypeScript Desktop & Web client
├── android/                   # Android Jetpack Compose Gradle project (see android/settings.gradle.kts)
└── examples/plugins/          # Official Agent Plugin examples (parallel review, QQ / Telegram bots, etc.)
```

---

## License & Attribution

This project is licensed under the [GNU Affero General Public License v3.0 (AGPL-3.0)](LICENSE). Full copyright and upstream attribution details are provided in [NOTICE](NOTICE).

- **Community Use & Development**: Individuals and the community are welcome to use, modify, build upon, and contribute to Mio. Please retain upstream attribution (`Mio-os/Mio`) and copyright notices.
- **Modifications & Network Services**: Any redistributed derivative work—or modified version offered to others as a network / cloud service—must release its corresponding source code under AGPL-3.0.
- **Plugins & External Integrations**: Independent third-party plugins and external tools communicating with Mio over `/api/v1/*`, MCP, or separate process boundaries may choose their own licenses.
- **Commercial Licensing**: For commercial licensing outside AGPL-3.0 terms, please contact the maintainers via GitHub Issues or our website.
