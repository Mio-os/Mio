> **状态**：CANONICAL · **最后核对**：2026-12-22 · **覆盖范围**：`docs/core/` Rust 无头真核内部子系统模块总览与目录导航

# Rust 真核内部引擎模块总览（`core-rs/`）

Mio 的全平台唯一正式后端真核位于 `core-rs/`（**12 个公共 Crate + 3 个宿主机平台插头，362 个 `.rs` 文件 / ~17.4 万行代码**）。同一份 Rust 核心可无缝以三种形态运行：独立无头服务（`mio-server-rs`）、Desktop Tauri Sidecar、以及 Android 主进程 JNI 直嵌动态库（`libmio_ffi.so`）。

> **公共核零平台分支红线**：`core-rs/crates/*` 严禁 OS 特例业务；所有宿主机能力（Win32 AppContainer/UIA/DPAPI、Linux bwrap/Landlock、macOS Seatbelt、Desktop CDP、Android JNI 反向回调）一律收口在 `core-rs/platforms/{windows,desktop,android}/`，启动时通过 `PlatformAdapters` 9 大 Trait 注入。

---

## 一、真核子系统文档目录

| 文档 | 对应 Crate / 源码领地 | 核心覆盖内容 |
|---|---|---|
| [agent-loop-and-harness.md](agent-loop-and-harness.md) | `mio-agent` · `mio-kernel/{actor,runner}` · `mio-session/checkpoint` | `SessionActor` 命令机、`AgentLoop` 步进状态机、`DoomLoopDetector`、`SessionInbox` 双轨 `Steer`/`Receipt` 与 `RunCheckpoint` 崩溃恢复 |
| [llm-and-multimodal.md](llm-and-multimodal.md) | `mio-llm` · `mio-model/{dialect,thinking,provider*}` | 5 协议流式解码、`DialectProfile` 4 级合并、`StreamDriver`、`NativeState`/`block_order`、Claude 世代矩阵、`ServerState` 续传与 `TracedHttpClient` |
| [prompt-and-context-engine.md](prompt-and-context-engine.md) | `mio-prompt` · `mio-kernel/{compressor,context_view_tools}` | `PromptBuilder` 8 阶段管线、Macros 2.0 + ST 变量 + 正则、`ContextViewStore`（纯内存态）、162K 三层漏斗（L1 Spill / L2 滞回 / L3 KV 复用压缩）与溢出自愈 |
| [workspace-and-workenv.md](workspace-and-workenv.md) | `mio-tools/{workspace,workenv_*,process*,sandbox,checkpoint,worktree}` · `platforms/*` | `PlatformAdapters` 9 大 Trait、4 平台 OS 沙箱精确实操、`ProcessManager` 进程状态机与 `OutputBuffer`、Shadow-Git、Worktree 与 `HostFsBackend` |
| [permissions-and-safety.md](permissions-and-safety.md) | `mio-tools/{interaction,policy,sandbox}` · `mio-llm/{ssrf,url_validate}` · `mio-db/cipher` | `evaluate_approval` 全量真值表、Shell 记住前缀 130+ 动词拦截表、`config_patch` 防提权、SSRF/DNS/TUN、存储加密 `enc:v1:` 与全链路安全围栏 |
| [auth-and-security.md](auth-and-security.md) | `mio-server/{auth,auth_store*,auth_routes,web_auth}` · `desktop/settings/Security*` · `feature/settings/NodeSecurity*` | 独立宿主机 `<data_dir>/auth.db`、三层身份分离（PAT 哈希 / OOBE+Argon2id / 持久化 `HttpOnly` 会话 + 同源 CSRF）、原生 `X-Mio-Admin-Session` 与三端安全中心 |
| [subagents-and-automation.md](subagents-and-automation.md) | `mio-kernel/{subagent*,automation*,schedule_tools,job_goal_tools}` | `SubagentManager` 持久化与 `Lost` 回收、`SubagentStallMonitor`、`GoalStore` 4 态机、`AutomationTask` 7 触发器与 `ROUNDS` 游标去重 |
| [knowledge-and-memory.md](knowledge-and-memory.md) | `mio-knowledge` · `mio-kernel/{knowledge_ops,memory_extractor}` | `knowledge.db`（FTS5 CJK 1+2-gram + 精确流式余弦 Top-K + RRF，非 USearch）、分块/导入状态机、`memory.db` CAS/血缘/遗忘与自动提取器 |
| [storage-and-multi-node.md](storage-and-multi-node.md) | `mio-db` · `mio-session/{backup*,snapshot_store}` · `mio-kernel/{node_stores,session_cleanup}` | 三库 26 表 239 列、Room v1→v2 幂等迁移、`enc:v1:`、128 KiB 外部 Blob、ZIP v3 备份/回滚与 `nodeId` 多节点绝对隔离 |
| [creation-media-and-voice.md](creation-media-and-voice.md) | `mio-kernel/{creation*,media*,r2_media}` · `mio-llm/{comfy_graph,multimodal*,voice_*}` | `comfy_graph` 节点图编译、双 ComfyUI 存储现状、视频异步 Worker、`media_io`、R2 SigV4 同步、6 ASR + 11 TTS 协议适配 |
| [observability-and-eval.md](observability-and-eval.md) | `mio-session/{flow_hub,jsonl_log,network_log,eval}` · `mio-model/flow` · `mio-server/bin/mio_eval` | `FlowHub` 12 模块 × 7 阶段 × 34 端口实时拓扑、JSONL 轨迹 Schema、`mio_eval` 离线评测 CLI 与 `/api/v1/debug/tools*` 调试桩 |

---

## 二、12 Crates + 3 Platforms 全局分层与依赖流

```mermaid
flowchart TD
    Server["mio-server (HTTP/SSE 344 端点 + 三层 Auth/TOTP + 静态Web + mio_eval)"] --> Kernel["mio-kernel (SessionActor / TurnRunner / 插件·MCP·媒体·自动化编排)"]
    FFI["mio-ffi (Android JNI 直嵌 + ACTIVE_SERVERS 句柄表)"] --> Server
    Kernel --> Agent["mio-agent (AgentLoop / StreamApplier / Inbox / Hooks / DoomLoop)"]
    Kernel --> Tools["mio-tools (96 静态 + 动态搜索 / Sandbox / Process / MCP / PlatformAdapters)"]
    Kernel --> LLM["mio-llm (5 协议流式解码 / Retry / SSRF / Comfy / ASR·TTS)"]
    Kernel --> Prompt["mio-prompt (PromptBuilder / Macros / Regex / L2·L3 压缩)"]
    Kernel --> Knowledge["mio-knowledge (knowledge.db FTS5+余弦 / memory.db CAS)"]
    Kernel --> Plugin["mio-plugin (Agent Plugins 1.0.0 / QuickJS / Daemon / 113 Bridge Ops)"]
    Kernel --> Session["mio-session (FlowHub / JSONL / Backup ZIP v3 / RunCheckpoint / Eval)"]
    Kernel --> DB["mio-db (mio.db 19 表 / Blob / AES-256-GCM Cipher)"]
    Agent & Tools & LLM & Prompt & Knowledge & Plugin & Session & DB --> Model["mio-model (共享线协议 / 16 ServerEvent / 6 PartPatch / ProviderCatalog)"]
    PWin["platforms/windows"] & PDesk["platforms/desktop"] & PAnd["platforms/android"] -.->|"注入 PlatformAdapters 9 Trait"| Tools
```

> 延伸阅读：若要查全部 25 组（96 件静态 + 动态联网搜索）工具的逐件参数与逻辑，直接看 [docs/tools/README.md](../tools/README.md)；若要查全部 344 个 HTTP/SSE 端点及背后跨越多个真核子系统的端到端逻辑，直接看 [docs/api/README.md](../api/README.md)。
