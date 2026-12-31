<div align="center">

<img src="desktop/src-tauri/icons/icon.png" width="96" height="96" alt="Mio" />

# Mio

**触吾之所触，及吾之所及**

本地优先、单一 Rust 无头内核驱动的全设备 AI Agent 系统

<p>
  <strong>简体中文</strong> ·
  <a href="README.en.md">English</a> ·
  <a href="https://mio.minestars.cn">官方网站与下载</a> ·
  <a href="https://mio.minestars.cn/guide">使用指南</a> ·
  <a href="https://mio.minestars.cn/changelog">更新日志</a> ·
  <a href="https://mio.minestars.cn/privacy">隐私声明</a>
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

## 为什么是 Mio？

大多数 AI 客户端要么只是套壳聊天框，要么在不同平台上重复维护割裂的逻辑与权限校验。**Mio 采用完全不同的架构路径**：以单一无头 Rust 运行时作为唯一内核，同时驱动自托管服务端、桌面端与 Android 原生客户端，把真实系统能力、OS 级沙箱边界与全设备协同统一在同一套引擎之上。

| 维度 | 常规 AI 客户端 | Mio |
|---|---|---|
| **核心架构** | 多端各自实现或纯 Web 套壳，行为难以一致 | **单一无头 Rust 内核**（`core/`）同时驱动独立服务端、Desktop（Tauri 2）与 Android（嵌入式 `libmio_ffi.so`），统一 `/api/v1/*` HTTP + SSE 协议 |
| **安全与权限** | 阉割系统能力，或在前端拼接校验逻辑 | **Rust 单源裁决 + 原生 OS 沙箱**（AppContainer / Bubblewrap + Landlock / Seatbelt / PRoot），客户端仅作纯状态投影 |
| **设备协同** | 手机与电脑各自为战，数据孤岛 | **多节点全设备协同**，任意本地或远程节点统一接入，多节点状态物理隔离并支持完整备份 |
| **数据与生态** | 强绑定云端服务，扩展受限 | **本地优先 SQLite + 加密凭据落盘**，原生支持 QuickJS / Daemon 插件、生命周期钩子、`SKILL.md` 技能与 MCP / MCP Apps |

---

## 系统架构

```mermaid
flowchart TB
    subgraph Clients["多端原生客户端（纯状态投影 + 原生 StylePacks 视觉引擎）"]
        Android["Android 客户端<br/>Jetpack Compose"]
        Desktop["Desktop / Web 客户端<br/>Tauri 2 + React 19"]
        Remote["远程节点 / 自托管 Web UI"]
    end

    subgraph Protocol["统一通信与桥接层"]
        API["/api/v1/* HTTP + SSE 协议<br/>（本地直连 / 远程节点）"]
        FFI["嵌入式 FFI 桥接<br/>libmio_ffi.so (JNI)"]
    end

    subgraph Core["单一无头 Rust 核心（core/crates/*）"]
        Server["mio-server / mio-kernel<br/>会话调度 · 权限裁决 · 热失效流"]
        Agent["mio-agent / mio-prompt / mio-llm<br/>多模型流式适配 · 上下文压缩 · 子代理编排"]
        Ext["mio-tools / mio-plugin / mio-knowledge<br/>内置工具集 · QuickJS/Daemon 插件 · MCP · RAG"]
        DB["mio-db<br/>本地 SQLite（对话 / 知识库 / 记忆）+ 加密凭据"]
    end

    subgraph Platforms["平台适配与系统级沙箱（core/platforms/*）"]
        Win["Windows<br/>AppContainer + 桌面自动化"]
        Nix["Linux / macOS<br/>Bubblewrap / Landlock / Seatbelt"]
        Droid["Android 宿主机桥<br/>PRoot / 无障碍 / WebView 等原生能力"]
    end

    Android --> FFI
    Android -.远程节点.-> API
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

## 核心能力

- **全设备真实能力与独立授权**：完整接入本地文件系统、原生终端、受控浏览器、桌面与移动端 UI 自动化、Linux 容器环境与跨设备节点协同；以独立权限级别与工作区信任机制收敛边界，而非阉割能力。
- **本地优先与系统级隔离**：对话、知识库与长期记忆全部保存在本地 SQLite，敏感凭据加密落盘；命令执行按宿主机平台自动接入 AppContainer、Bubblewrap / Landlock、Seatbelt 或 PRoot 沙箱。
- **开放工具与扩展生态**：内置完整工具矩阵（文件、终端、代码执行、子代理编排、联网检索、知识库与记忆），原生支持 Agent Plugins（QuickJS / Daemon，见 [examples/plugins/](examples/plugins/)）、工作区生命周期钩子、`SKILL.md` 技能规范及 MCP（含 OAuth 2.1 与 MCP Apps）。
- **多模型协议与长上下文引擎**：原生流式适配 OpenAI、Claude、Gemini 等主流协议与自定义提供商，内置动态上下文压缩以稳定处理长会话与多步复杂任务。
- **双端原生视觉系统**：Desktop 与 Android 双端均内置原生多风格设计引擎（StylePacks），兼顾高性能渲染与多套完整交互皮肤。

---

## 快速开始

### 1. 下载预编译客户端

前往 [mio.minestars.cn](https://mio.minestars.cn) 或 [GitHub Releases](https://github.com/Mio-os/Mio/releases) 获取最新安装包：
- **Windows**：x64 便携版（开箱即用，内置本地 Rust 运行时）
- **Android**：arm64-v8a APK（内置嵌入式 `libmio_ffi.so`，无需额外服务端即可本地运行，也可连接远程节点）

### 2. 一条命令启动自托管无头服务端

```bash
cd core
cargo run --release -p mio-server -- --host 127.0.0.1 --port 8765
```

如需同端口直接托管 Web 客户端，构建 `desktop/` 后附加 `--web-dir <desktop/dist>` 参数即可。

---

## 从源码构建

### 环境要求

| 目标端 | 依赖环境 |
|---|---|
| **Rust 无头核心（`core/`）** | Rust stable 工具链 |
| **桌面端 / Web（`desktop/`）** | Node.js 20+、`pnpm`（原生桌面打包另需 Tauri 2 系统构建依赖） |
| **Android 客户端（`android/`）** | JDK 17+、Android SDK（重编内置 Rust 动态库另需 Android NDK） |

### 本地开发命令

```bash
# 1. 启动本地 Rust 后端（默认监听 127.0.0.1:8765）
cd core
cargo run -p mio-server -- --host 127.0.0.1 --port 8765

# 2. 启动桌面 / Web 前端开发服务
cd desktop
pnpm install
pnpm dev

# 3. 编译 Android 客户端
cd android
./gradlew :app:compileDebugKotlin
```

---

## 项目结构

```text
Mio/
├── core/                      # 单一无头 Rust 运行时与平台适配层
│   ├── crates/                # 13 个核心 Crate（零平台分支）
│   │   ├── mio-server         # HTTP / SSE 服务端与路由入口
│   │   ├── mio-kernel         # 运行时内核、工作区信任与权限裁决
│   │   ├── mio-agent          # Agent 循环、子代理编排与上下文压缩
│   │   ├── mio-tools          # 内置工具集与执行调度
│   │   ├── mio-plugin         # QuickJS / Daemon 插件、钩子与 MCP
│   │   ├── mio-llm            # 多模型流式协议适配
│   │   ├── mio-knowledge      # 本地知识库与检索
│   │   ├── mio-db             # SQLite 持久化与加密凭据存储
│   │   ├── mio-ffi            # Android 嵌入式 JNI 桥接库
│   │   └── ...                # mio-model / mio-http / mio-session / mio-prompt
│   └── platforms/             # 宿主机平台适配插头（windows / desktop / desktop-host / android）
├── desktop/                   # Tauri 2 + React 19 + TypeScript 桌面端与独立 Web 客户端
├── android/                   # Android Jetpack Compose 多模块 Gradle 工程（见 android/settings.gradle.kts）
└── examples/plugins/          # 官方 Agent 插件示例（并行评审、QQ / Telegram 机器人等）
```

---

## 开源协议与版权

本项目遵循 [GNU Affero General Public License v3.0 (AGPL-3.0)](LICENSE) 开源，完整版权与上游署名信息见 [NOTICE](NOTICE)。

- **社区自由使用与开发**：欢迎个人与社区自由使用、修改、二次开发与提交 Issue / PR，请保留上游项目（`Mio-os/Mio`）的版权与署名声明。
- **修改与网络服务回馈**：若你分发修改后的版本，或基于修改后的版本向他人提供网络 / 云端服务，须同样依据 AGPL-3.0 开放对应源代码。
- **插件与外部集成**：通过 `/api/v1/*`、MCP 协议或独立进程接口与 Mio 通信的第三方独立插件与外部工具，可自由选择其自身许可证。
- **商业授权**：如需非 AGPL-3.0 条款的商业授权，请通过仓库 Issue 或官网联系项目维护者。
