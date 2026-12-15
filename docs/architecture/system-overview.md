# 系统总览与运行时主线

> **状态**：CANONICAL · **最后核对**：2026-12-15 · **覆盖范围**：Rust / JVM / Android / Desktop

本篇描述 Mio 当前已落地的端到端运行时架构、三端共集接入方式与模块入口；顶层依赖红线见 [ARCHITECTURE.md](../../ARCHITECTURE.md)。

---

## 1. 四端部署与连接拓扑

Mio 采用 **双核同协议无头核 + 平台插头 + 三端全能力共集外壳**：

| 形态 | 运行内核 | 连接方式 | 核心入口 |
|---|---|---|---|
| **Android 本机（默认 · 单进程直嵌 Rust）** | Rust `mio-ffi`（16KB 对齐 `libmio_ffi.so`） | 同进程回环 `127.0.0.1:0`（开放局域网时热切 `0.0.0.0:<port>` + `MioDaemonService` 保活，全插头零跨进程代理） | [LocalNodeServerControllerImpl.kt](../../app/src/main/java/com/mine/mio/server/LocalNodeServerControllerImpl.kt) · [mio-ffi/src/lib.rs](../../core-rs/crates/mio-ffi/src/lib.rs) |
| **Android 本机（JVM 回退）** | JVM 嵌入式核（`core/*`） | 同进程直连 `MioApi`（切换引擎时经 `:restart` 洁净重启，已下线旧 `:mio_server` 独立子进程） | [MioApi.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/api/MioApi.kt) |
| **Desktop（Win / macOS / Linux）** | Rust `mio-server-rs` Sidecar | 本机回环 `/api/v1/*` + SSE | [desktop/src-tauri/src/lib.rs](../../desktop/src-tauri/src/lib.rs) · [httpMioClient.ts](../../desktop/src/api/httpMioClient.ts) |
| **无头服务器 + 外置 Web UI** | Rust `mio-server-rs` / JVM `:server` | 同端口 `/api/v1/*` + 静态 `dist` | [mio-server/src/lib.rs](../../core-rs/crates/mio-server/src/lib.rs) |

> **三端 UI 全能力共集原则**（[ADR-0002](../adr/0002-union-ui-and-dual-capability-tables.md)）：任一客户端壳完整实现全平台业务界面，按所连节点 `/api/v1/info` 的 `capabilities` 动态适配显隐；壳子自身窗口/托盘/桌宠/流体云特性由本地 `shellCapabilities` 管理。

---

## 2. 发送与 Agent 执行主线

```mermaid
flowchart TD
    UI["客户端壳 (Android ChatTimelineStore / Desktop chatStore)"] -->|"POST /api/v1/sessions/send"| Kernel["会话调度器 (AgentKernel / KernelState)"]
    Kernel -->|"同会话串行 · 跨会话并行"| Runner["回合装配 (runner/mod.rs)"]
    Runner -->|"组装提示词 + 工具集 + 权限档位"| Loop["AgentLoop (状态机 + 死循环熔断 + 钩子总线)"]
    Loop -->|"流式请求"| LLM["LLM 适配层 (OpenAI / Responses / Claude / Gemini)"]
    Loop -->|"工具调用 · 入口权限/沙箱校验"| Tools["内置工具 + MCP + 插件工具"]
    Tools -->|"结果回填"| Loop
    Loop -->|"PartPatch / LivePhase / Invalidate"| SSE["/api/v1/events 单连接 SSE"]
    Loop -->|"终态落库 + JSONL 旁路审计"| DB["mio.db + JSONL 日志"]
    SSE --> UI
```

### 核心不变量
1. **逻辑三层 × 配置二层**：组织维度 `全局 → 工作区 (Workspace) → 会话 (Session)`；配置维度 `全局配置 → 会话增量覆盖`（会话未覆盖项实时跟随全局；`agent_config` 合并严格剥离 `null`）。
2. **主聊天单轨时间线**：客户端维护单源权威列表（[ChatTimelineStore.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/ChatTimelineStore.kt) / [chatStore.ts](../../desktop/src/store/chatStore.ts)），在飞回复 0ms 原位升格为持久消息；永远正向列表、永远一条消息一个完整气泡。
3. **子代理与后台协作**：子代理以 `sessionType = SUBAGENT`、`parentSessionId` 挂载至父会话，独立上下文运行并继承父会话权限，支持 Git Worktree 隔离（`isolation = "worktree"`）与后台中心观测。
4. **活体数据流可观测性**：节点宣告 `observability.flow` 能力，按需开启 `/api/v1/flow/stream` 与 `/api/v1/flow/snapshot`，无订阅时零开销。

---

## 3. 权威源码入口

- **Rust 公共核**：[mio-kernel/src/lib.rs](../../core-rs/crates/mio-kernel/src/lib.rs) · [runner/mod.rs](../../core-rs/crates/mio-kernel/src/runner/mod.rs) · [runner/ports.rs](../../core-rs/crates/mio-kernel/src/runner/ports.rs) · [mio-agent/src/lib.rs](../../core-rs/crates/mio-agent/src/lib.rs)
- **Rust 平台插头**：[platform.rs](../../core-rs/crates/mio-tools/src/platform.rs) · [platforms/android](../../core-rs/platforms/android/src/lib.rs) · [platforms/desktop](../../core-rs/platforms/desktop/src/lib.rs) · [platforms/windows](../../core-rs/platforms/windows/src/lib.rs)
- **JVM 领域门面**：[MioApi.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/api/MioApi.kt)
