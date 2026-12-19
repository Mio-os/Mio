# 系统总览与运行时主线

> **状态**：CANONICAL · **最后核对**：2026-12-20 · **覆盖范围**：Rust / Android / Desktop

本篇描述 Mio 当前已落地的端到端运行时架构、三端共集接入方式与公共无头逻辑层/客户端功能簇导航；顶层依赖红线见 [ARCHITECTURE.md](../../ARCHITECTURE.md)。

---

## 1. 三端部署与连接拓扑

Mio 采用 **Rust 单核唯一无头真核 + 平台插头 + 三端全能力共集外壳**（演进决策见 [ADR-0001](../adr/0001-dual-kernel-shared-protocol.md)，原 18 个 JVM 后端模块已物理退役）：

| 形态 | 运行内核 | 连接方式 | 核心入口 |
|---|---|---|---|
| **Android 本机（同进程直嵌 Rust）** | Rust `mio-ffi`（16KB 对齐 `libmio_ffi.so`） | 同进程回环 `127.0.0.1:0`（开放局域网时热切 `0.0.0.0:<port>` + `MioDaemonService` 保活，全插头经 JNI 反向回调零跨进程代理） | [LocalNodeServerControllerImpl.kt](../../app/src/main/java/com/mine/mio/server/LocalNodeServerControllerImpl.kt) · [mio-ffi/src/lib.rs](../../core-rs/crates/mio-ffi/src/lib.rs) |
| **Desktop（Win / macOS / Linux）** | Rust `mio-server-rs` Sidecar | 本机回环 `/api/v1/*` + SSE | [desktop/src-tauri/src/lib.rs](../../desktop/src-tauri/src/lib.rs) · [httpMioClient.ts](../../desktop/src/api/httpMioClient.ts) |
| **无头服务器 + 外置 Web UI** | Rust `mio-server-rs` | 同端口 `/api/v1/*` + 静态 `dist` + `HttpOnly` Cookie 锁屏鉴权 | [mio-server/src/lib.rs](../../core-rs/crates/mio-server/src/lib.rs) · [web_auth.rs](../../core-rs/crates/mio-server/src/web_auth.rs) |

> **三端 UI 全能力共集原则**（[ADR-0002](../adr/0002-union-ui-and-dual-capability-tables.md)）：任一客户端壳完整实现全平台业务界面，按所连节点 `/api/v1/info` 的 `capabilities` 动态适配显隐；壳子自身窗口/托盘/桌宠/流体云特性由本地 `shellCapabilities` 管理。

---

## 2. 发送与 Agent 执行主线

```mermaid
flowchart TD
    UI["客户端壳 (Android ChatTimelineStore / Desktop chatStore)"] -->|"POST /api/v1/sessions/send"| Kernel["会话调度器 (Rust SessionActor)"]
    Kernel -->|"同会话串行 · 跨会话并行"| Runner["回合装配 (PromptBuilder + 三层漏斗 + 权限档位)"]
    Runner -->|"Append-Only + 钩子总线"| Loop["AgentLoop (状态机 + DoomLoop + 软着陆)"]
    Loop -->|"流式请求 (5 大协议)"| LLM["LLM 适配层 (OpenAI / Responses / Claude / Gemini / Interactions)"]
    Loop -->|"工具调用 · 审批/沙箱校验"| Tools["内置工具 (25 组) + MCP + 插件工具 + code_exec"]
    Tools -->|"L1 Spill 外置膜回填"| Loop
    Loop -->|"PartPatch / LivePhase / Invalidate"| SSE["/api/v1/events 单连接 SSE"]
    Loop -->|"终态落库 + JSONL 旁路审计"| DB["SQLite 三库基线 + JSONL 日志"]
    SSE --> UI
```

### 核心不变量
1. **逻辑三层 × 三层 Copy-on-Create 配置**：组织维度 `全局 → 工作区 (Workspace) → 会话 (Session)`；配置维度 `全局默认 GLOBAL → 工作区默认 WORKSPACE → 建会话拷贝物化 27 键 SESSION 副本`（复用 `agent_config (scope, owner_id)` 零 schema 变更，此后改全局或工作区默认绝不反向污染历史会话；合并输出严格剥离 `null`；Class B 运行时依赖实时回查，详见 [api-and-protocol.md](../specs/api-and-protocol.md)）。
2. **主聊天单轨时间线**：客户端维护单源权威列表（[ChatTimelineStore.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/ChatTimelineStore.kt) / [chatStore.ts](../../desktop/src/store/chatStore.ts)），在飞回复 0ms 原位升格为持久消息；永远正向列表、永远一条消息一个完整气泡。
3. **公共核零平台分支**：`core/*` 与 `core-rs/crates/*` 禁止 OS 特例业务，宿主机私有能力统一经 `PlatformAdapters` / Koin 插槽注入。

---

## 3. 功能域与文件簇文档导航

公共无头真核（Rust `core-rs/crates/*` 12 crates + 3 平台插头）与双端客户端外壳按 **14 个正交功能域**沉淀为权威文档：

| 功能域 | 权威文档 | 核心回答的问题 |
|---|---|---|
| **Agent 循环与 Harness** | [agent-loop-and-harness.md](agent-loop-and-harness.md) | `AgentLoop` 状态机、Harness 底座、钩子总线、DoomLoop、SessionInbox 与恢复链 |
| **权限、审批与零信任安全** | [permissions-and-safety.md](permissions-and-safety.md) | `PLAN`/`GUARDED`/`FULL` 权限格、Shell 分类、审批挂起、`.mio/hooks.json` 零信任、插件与传输加密 |
| **工具管线与内置工具生态** | [tools-pipeline-and-builtins.md](tools-pipeline-and-builtins.md) | 25 工具组、渐进披露 `search_tools`、L1 Spill 外置膜、脏入参守卫与 97 内置工具全景 |
| **工作区、工作环境与 OS 沙箱** | [workspace-and-workenv.md](workspace-and-workenv.md) | `Workspace` vs `WorkEnv` 边界、OS 严格沙箱、四轨 Shell、Shadow-Git 快照与 Worktree |
| **LLM 协议、多模态与语音** | [llm-and-multimodal.md](llm-and-multimodal.md) | 5 大 LLM 线协议、思考签名与软着陆、活性超时重试、Embedding/Rerank、ComfyUI 与 6 ASR / 11 TTS |
| **提示词、宏正则与上下文漏斗** | [prompt-and-context-engine.md](prompt-and-context-engine.md) | 显式预设管线、KV-Cache 前缀稳定性、Macros 2.0/展示正则、L1/L2/L3 上下文漏斗与熔断器 |
| **会话模型、SSE 与可观测性** | [session-timeline-and-events.md](session-timeline-and-events.md) | 线性槽位版本、Blob 外置、单连接 SSE + `PartPatch` + 32 作用域、JSONL/FlowHub/`mio_eval` |
| **子代理、目标与自动化调度** | [subagents-and-automation.md](subagents-and-automation.md) | `SUBAGENT` 并发/深度/Worktree、无顶 `Goal`、后台作业中心与 7 类自动化触发器 |
| **知识库（RAG）与长期记忆** | [knowledge-and-memory.md](knowledge-and-memory.md) | 分块、FTS5/向量流式 Top-K/USearch ANN/RRF/重排、双层 `memory.db` 乐观锁与自动提取 |
| **插件、技能与 MCP 扩展** | [plugins-and-skills.md](plugins-and-skills.md) | Agent Plugins 1.0.0、QuickJS 池、统一技能目录与 SEP-2640、技能页 vs 工具页边界、MCP 与 `code_exec` |
| **存储基线、备份与多节点隔离** | [storage-and-multi-node.md](storage-and-multi-node.md) | SQLite 三库基线、ZIP v3 一致备份、Android FFI 内存收缩与 L0–L3 多节点隔离 |
| **主聊天渲染与极端长文虚拟化** | [chat-render-and-turn-ui.md](chat-render-and-turn-ui.md) | 回合分组与融合气泡、Muse 正文/执行底抽屉、Android 虚拟化 Markdown/合批与 Desktop 滚动引擎 |
| **外观引擎、外壳与 Web 锁屏** | [appearance-shell-and-web-auth.md](appearance-shell-and-web-auth.md) | 骨相×面料×色彩三层合成、双端公共组件/弹窗、Web 同端口 Cookie 锁屏鉴权与桌宠外壳 |
| **Android JNI 与远端同步层** | [android-jni-and-client-remote.md](android-jni-and-client-remote.md) | `mio-ffi` 句柄表与 7 域 JNI 插头桥、Android `core:remote` 与 Desktop `src/api + src/store` 同步簇 |

---

## 4. 权威源码总入口与基础文件簇

- **Rust 公共真核与启动/节点存储簇**：[mio-kernel/src/lib.rs](../../core-rs/crates/mio-kernel/src/lib.rs) · [bootstrap.rs](../../core-rs/crates/mio-kernel/src/bootstrap.rs)（内核全量装配与三库启动）· [kernel_ops.rs](../../core-rs/crates/mio-kernel/src/kernel_ops.rs)（会话/模型/工具高频操作桥）· [node_stores.rs](../../core-rs/crates/mio-kernel/src/node_stores.rs) & [node_helpers.rs](../../core-rs/crates/mio-kernel/src/node_helpers.rs)（远端探测/能力聚合/文件计数安全上限）· [user_profile_store.rs](../../core-rs/crates/mio-kernel/src/user_profile_store.rs)（头像安全收口与 8 字节魔数）· [appconfig_validate.rs](../../core-rs/crates/mio-kernel/src/appconfig_validate.rs)（`config_patch` 防提权校验）· [debug_tool_harness.rs](../../core-rs/crates/mio-kernel/src/debug_tool_harness.rs)（调试工具测试桩）· [runner/mod.rs](../../core-rs/crates/mio-kernel/src/runner/mod.rs) · [runner/ports.rs](../../core-rs/crates/mio-kernel/src/runner/ports.rs) · [mio-agent/src/lib.rs](../../core-rs/crates/mio-agent/src/lib.rs)
- **领域模型与线协议 DTO 簇（`mio-model/src/*` + `mio-llm/src/types.rs`）**：[chat.rs](../../core-rs/crates/mio-model/src/chat.rs) · [session_config.rs](../../core-rs/crates/mio-model/src/session_config.rs) · [provider.rs](../../core-rs/crates/mio-model/src/provider.rs) · [dialect.rs](../../core-rs/crates/mio-model/src/dialect.rs) · [dialect_codec.rs](../../core-rs/crates/mio-model/src/dialect_codec.rs) · [model_capabilities.rs](../../core-rs/crates/mio-model/src/model_capabilities.rs) · [thinking.rs](../../core-rs/crates/mio-model/src/thinking.rs) · [prompt.rs](../../core-rs/crates/mio-model/src/prompt.rs) · [knowledge.rs](../../core-rs/crates/mio-model/src/knowledge.rs) · [mcp_ext.rs](../../core-rs/crates/mio-model/src/mcp_ext.rs) · [creation_dtos.rs](../../core-rs/crates/mio-model/src/creation_dtos.rs) · [workenv_dtos.rs](../../core-rs/crates/mio-model/src/workenv_dtos.rs) · [sync_dtos.rs](../../core-rs/crates/mio-model/src/sync_dtos.rs) · [mio-llm/src/types.rs](../../core-rs/crates/mio-llm/src/types.rs)
- **Rust 平台插头**：[platform.rs](../../core-rs/crates/mio-tools/src/platform.rs) · [platforms/android](../../core-rs/platforms/android/src/lib.rs) · [platforms/desktop](../../core-rs/platforms/desktop/src/lib.rs) · [platforms/windows](../../core-rs/platforms/windows/src/lib.rs)
- **Android 远程客户门面**：[MioApi.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/api/MioApi.kt) · [BackendRouter.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/BackendRouter.kt)
