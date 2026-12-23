> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：`core-rs/` Rust 核心子系统架构总览与文档索引

# Rust 核心子系统总览（`core-rs/`）

Mio 的后端核心位于 `core-rs/`，由 12 个平台无关的公共 Crate 与 3 个宿主平台适配层组成。同一套 Rust 核心支持三种运行形态：独立无头服务（`mio-server-rs`）、Desktop Tauri Sidecar，以及 Android 主进程 JNI 动态库（`libmio_ffi.so`）。

> **跨平台边界约束**：`core-rs/crates/*` 不包含操作系统特判逻辑。所有宿主平台能力（Win32 AppContainer / UIA / DPAPI、Linux bwrap / Landlock、macOS Seatbelt、Desktop CDP、Android JNI 桥接）均封装在 `core-rs/platforms/{windows,desktop,android}/` 中，启动时通过 `PlatformAdapters` 的 9 个 Trait 注入。

---

## 一、核心子系统文档索引

| 文档 | 对应 Crate / 模块 | 覆盖内容 |
|---|---|---|
| [agent-loop-and-harness.md](agent-loop-and-harness.md) | `mio-agent` · `mio-kernel/{actor,runner}` · `mio-session/checkpoint` | `SessionActor` 会话控制机、`AgentLoop` 步进状态机、`DoomLoopDetector`、`SessionInbox` 双轨 `Steer` / `Receipt` 与 `RunCheckpoint` 崩溃恢复 |
| [llm-and-multimodal.md](llm-and-multimodal.md) | `mio-llm` · `mio-model/{dialect,thinking,provider*}` | 5 套流式协议解码、`DialectProfile` 4 级合并、`StreamDriver`、`NativeState` / `block_order`、Claude 世代参数裁剪、`ServerState` 续传与 `TracedHttpClient` |
| [prompt-and-context-engine.md](prompt-and-context-engine.md) | `mio-prompt` · `mio-kernel/{compressor,context_view_tools}` | `PromptBuilder` 8 阶段管线、Macros 2.0 + ST 变量 + 正则、`ContextViewStore`（纯内存态）、162K 三层压缩漏斗（L1 Spill / L2 滞回 / L3 KV 复用压缩）与溢出恢复 |
| [workspace-and-workenv.md](workspace-and-workenv.md) | `mio-tools/{workspace,workenv_*,process*,sandbox,checkpoint,worktree}` · `platforms/*` | `PlatformAdapters` 9 个 Trait、4 平台 OS 沙箱实现、`ProcessManager` 进程生命周期与 `OutputBuffer`、Shadow-Git、Worktree 与 `HostFsBackend` |
| [permissions-and-safety.md](permissions-and-safety.md) | `mio-tools/{interaction,policy,sandbox}` · `mio-llm/{ssrf,url_validate}` · `mio-db/cipher` | `evaluate_approval` 审批真值表、Shell 记住前缀 130+ 动词校验、`config_patch` 防提权、SSRF / DNS / TUN、存储加密 `enc:v1:` 与跨层安全校验 |
| [auth-and-security.md](auth-and-security.md) | `mio-server/{auth,auth_store*,auth_routes,web_auth}` · `desktop/settings/Security*` · `feature/settings/NodeSecurity*` | 独立宿主机 `<data_dir>/auth.db`、三层身份分离（PAT 哈希 / OOBE + Argon2id / 持久化 `HttpOnly` 会话 + 同源 CSRF）、原生 `X-Mio-Admin-Session` 与三端安全中心 |
| [subagents-and-automation.md](subagents-and-automation.md) | `mio-kernel/{subagent*,automation*,schedule_tools,job_goal_tools}` | `SubagentManager` 持久化与 `Lost` 回收、`SubagentStallMonitor`、`GoalStore` 4 态机、`AutomationTask` 7 类触发器与 `ROUNDS` 游标去重 |
| [knowledge-and-memory.md](knowledge-and-memory.md) | `mio-knowledge` · `mio-kernel/{knowledge_ops,memory_extractor}` | `knowledge.db`（FTS5 CJK 1+2-gram + 精确流式余弦 Top-K + RRF，非 USearch）、分块与导入状态机、`memory.db` CAS / 血缘 / 遗忘与自动提取器 |
| [storage-and-multi-node.md](storage-and-multi-node.md) | `mio-db` · `mio-session/{backup*,snapshot_store}` · `mio-kernel/{node_stores,session_cleanup}` | 三库表结构、Room v1→v2 幂等迁移、`enc:v1:`、128 KiB 外部 Blob、ZIP v3 备份回滚与 `nodeId` 多节点隔离 |
| [creation-media-and-voice.md](creation-media-and-voice.md) | `mio-kernel/{creation*,media*,r2_media}` · `mio-llm/{comfy_graph,multimodal*,voice_*}` | `comfy_graph` 节点图编译、双 ComfyUI 存储现状、视频异步 Worker、`media_io`、R2 SigV4 同步、6 套 ASR + 11 套 TTS 协议适配 |
| [observability-and-eval.md](observability-and-eval.md) | `mio-session/{flow_hub,jsonl_log,network_log,eval}` · `mio-model/flow` · `mio-server/bin/mio_eval` | `FlowHub` 12 模块 × 7 阶段 × 34 端口实时拓扑、JSONL 轨迹 Schema、`mio_eval` 离线评测 CLI 与 `/api/v1/debug/tools*` 调试桩 |

---

## 二、12 Crates + 3 Platforms 分层与依赖拓扑

```mermaid
flowchart TD
    Server["mio-server (HTTP/SSE 路由 + 三层 Auth/TOTP + 静态 Web + mio_eval)"] --> Kernel["mio-kernel (SessionActor / TurnRunner / 插件·MCP·媒体·自动化编排)"]
    FFI["mio-ffi (Android JNI 桥接 + ACTIVE_SERVERS 句柄表)"] --> Server
    Kernel --> Agent["mio-agent (AgentLoop / StreamApplier / Inbox / Hooks / DoomLoop)"]
    Kernel --> Tools["mio-tools (内置与动态工具 / Sandbox / Process / MCP / PlatformAdapters)"]
    Kernel --> LLM["mio-llm (5 协议流式解码 / Retry / SSRF / Comfy / ASR·TTS)"]
    Kernel --> Prompt["mio-prompt (PromptBuilder / Macros / Regex / L2·L3 压缩)"]
    Kernel --> Knowledge["mio-knowledge (knowledge.db FTS5+余弦 / memory.db CAS)"]
    Kernel --> Plugin["mio-plugin (Agent Plugins 1.0.0 / QuickJS / Daemon / Bridge Ops)"]
    Kernel --> Session["mio-session (FlowHub / JSONL / Backup ZIP v3 / RunCheckpoint / Eval)"]
    Kernel --> DB["mio-db (mio.db / Blob / AES-256-GCM Cipher)"]
    Agent & Tools & LLM & Prompt & Knowledge & Plugin & Session & DB --> Model["mio-model (共享线协议 / ServerEvent / PartPatch / ProviderCatalog)"]
    PWin["platforms/windows"] & PDesk["platforms/desktop"] & PAnd["platforms/android"] -.->|"注入 PlatformAdapters 9 个 Trait"| Tools
```

> 延伸阅读：内置与动态工具的逐项参数及执行逻辑见 [docs/tools/README.md](../tools/README.md)；`/api/v1/*` HTTP/SSE 端点契约与跨模块调用链路见 [docs/api/README.md](../api/README.md)。
