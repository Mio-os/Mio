# Mio 权威文档总目录（Canonical Docs）

> **本目录是项目唯一现态真相源**（只记当前真实已落地实现与核实缺口，受 `docGate` 与 `contractGate` 机械保护）。
> 临时草案与进行中计划仅放 [docs/plans/](plans/README.md)，**严禁作为现态依据**。全局一页总图见 [ARCHITECTURE.md](../ARCHITECTURE.md)。

---

## 1. 模块化目录总览（5 大业务模块 + 3 类治理目录）

| 模块目录 | 总览入口 | 涵盖内容与现态规模 |
|---|---|---|
| **工具系统（`docs/tools/`）** | [docs/tools/README.md](tools/README.md) | 统一工具格式、有什么/没有什么、前台/后台占用模型、`ToolCallStatus` 十态生命周期、**全部 25 组（96 件静态 + 动态联网搜索）**逐件逻辑、外部 MCP/插件工具差异与双端 UI 渲染 |
| **HTTP/SSE 接口（`docs/api/`）** | [docs/api/README.md](api/README.md) | **全部 295 唯一路径 / 344 个 HTTP+SSE 端点**端到端跨模块多逻辑调用链（单接口覆盖的所有下游子系统、事务/副作用、SSE 失效广播与鉴权/Sidecar/CLI 规范） |
| **插件、钩子、技能与 MCP（`docs/plugins/`）** | [docs/plugins/README.md](plugins/README.md) | Agent Plugins 1.0.0（30 命名空间 / 107 `mio.*` API / 53 项 Tier-2/3 权限 + QuickJS/Daemon）、28 `HookEvent`（16 活跃 / 12 未发射）与 `.mio/hooks.json`、统一 `SKILL.md` 及 MCP 4 传输 / OAuth 2.1 |
| **Rust 无头真核引擎（`docs/core/`）** | [docs/core/README.md](core/README.md) | Rust 唯一正式真核（原 JVM 后端核物理退役）11 大内部子系统：Agent 循环、5 协议 LLM、Prompt/三层漏斗（162K·50%/75%）、OS 沙箱、权限安全、三层认证/TOTP、子代理/目标/自动化、RAG/记忆、3 库 26 表 239 列存储、创作/语音、FlowHub 12×7×34 可观测与评测 |
| **三端客户端外壳（`docs/clients/`）** | [docs/clients/README.md](clients/README.md) | Android（53 Gradle 模块 + 9 域 JNI 桥 + 流体云 + 3 模玻璃 + `dimensGate`）与 Desktop/Web（Tauri 2 + 10 IPC + 12 Zustand Store + 23 门禁）全业务/能力/渲染/StyleKit 尺寸槽位对齐矩阵与深度架构 |
| **机器契约与规范（`docs/specs/`）** | [api-and-protocol.md](specs/api-and-protocol.md) | 三方锁死契约 [contracts.json](specs/contracts.json)、单源提供商词典 [provider_catalog.json](specs/provider_catalog.json)、三库黄金列定义 [sqlite_columns_golden.json](specs/sqlite_columns_golden.json) 与 [agent-limits.md](specs/agent-limits.md) |
| **工程与治理指南（`docs/guides/`）** | [engineering-standards.md](guides/engineering-standards.md) | 标准开发手册、踩坑防呆手册、架构边界与存储规则、UI 开发规范、构建运维手册、文档治理与防漂移规约 |
| **架构决策录（`docs/adr/`）** | [docs/adr/README.md](adr/README.md) | 不可变重大架构决策（ADR-0001..0008，含 Rust 单核收口 ADR-0007 与工具前后台占用十态生命周期 ADR-0008） |

---

## 2. 按模块快速索引（46 篇权威文档）

### 2.1 工具系统（`docs/tools/` · 7 篇）
- [工具模块总览：格式规范、前后台占用模型与 25 组工具总目录](tools/README.md)
- [工具执行语义、十态生命周期与后台回执总线](tools/execution-semantics.md)
- [工作环境、Shell 终端、进程与作业工具（11 `workenv_*` + 3 `job_*`）](tools/workenv-and-shell.md)
- [子代理、会话检索、无损上下文、提问、目标、清单、定时、技能与应用配置工具（27 件）](tools/agent-and-session.md)
- [浏览器自动化（12 件）与设备控制（21 件）工具](tools/browser-and-device.md)
- [联网搜索、知识库检索、长期记忆与图像/视频创作工具（22 件静态 + 动态联网搜索）](tools/web-knowledge-media.md)
- [外部 MCP/插件工具准入与双端工具卡片/审批/A2UI/沙箱 UI](tools/external-and-ui.md)

### 2.2 HTTP/SSE 接口与多逻辑调用链（`docs/api/` · 6 篇）
- [API 模块总览：295 路径 / 344 端点与跨模块多逻辑导航](api/README.md)
- [线协议、16 种 SSE 事件、6 种 PartPatch、鉴权、错误码与 Sidecar/CLI 规范](api/protocol-and-events.md)
- [核心探活、三层鉴权、TOTP、节点云端背景、服务商/模型/助手、全局配置、预设/正则与用户资料（65 端点）](api/core-and-config.md)
- [会话树、发送执行 10 阶段链、审批/恢复/分支、7 层级联删除与运行时控制（66 端点）](api/sessions-and-runtime.md)
- [工作区/工作环境、宿主机 FS、PRoot、技能、MCP/OAuth、插件、工具目录、自动化与 Debug（119 端点）](api/workenv-and-extensions.md)
- [知识库、记忆、语音/创作/ComfyUI/视频、媒体/R2、文件、ZIP v3 备份、统计清理与 Flow 可观测（93 端点）](api/knowledge-media-and-ops.md)

### 2.3 插件、钩子、技能与 MCP 扩展（`docs/plugins/` · 4 篇）
- [扩展生态模块总览](plugins/README.md)
- [Agent Plugins 1.0.0 SDK（30 命名空间 / 107 `mio.*` API / 53 权限）与 QuickJS/Daemon 运行时](plugins/sdk-and-permissions.md)
- [28 种生命周期钩子（16 活跃 / 12 未发射）、`.mio/hooks.json` 与统一 `SKILL.md`](plugins/hooks-and-skills.md)
- [MCP 运行时：4 传输状态机、OAuth 2.1、Tasks/UI/Skills 扩展与安全边界](plugins/mcp-runtime.md)

### 2.4 Rust 无头真核内部引擎（`docs/core/` · 12 篇）
- [Rust 无头真核模块总览](core/README.md)
- [Agent 循环、`SessionActor`、`DoomLoopDetector`、双轨收件箱与崩溃恢复](core/agent-loop-and-harness.md)
- [LLM 5 协议流式解码、`DialectProfile` 4 级合并、`NativeState` 与多模态](core/llm-and-multimodal.md)
- [提示词 8 阶段组装、Macros 2.0/正则、无损视图与 162K 动态三层漏斗](core/prompt-and-context-engine.md)
- [工作区/工作环境解耦、`PlatformAdapters` 9 Trait、5 平台 OS 沙箱与 Shadow-Git](core/workspace-and-workenv.md)
- [权限裁决真值表、两步提权、Shell 前缀拦截、SSRF 与 `enc:v1:` 加密](core/permissions-and-safety.md)
- [三层身份认证、独立 `auth.db`、PAT 令牌与三端安全中心](core/auth-and-security.md)
- [子代理持久化与停滞监控、`GoalStore` 四态机与自动化 7 触发器](core/subagents-and-automation.md)
- [知识库 FTS5 + 精确流式余弦混合检索与双层 `memory.db` 记忆系统](core/knowledge-and-memory.md)
- [三库 26 表 239 列存储基线、128 KiB 外部 Blob、ZIP v3 备份与多节点隔离](core/storage-and-multi-node.md)
- [ComfyUI 节点图编译、视频异步 Worker、R2 媒体与 6 ASR / 11 TTS 语音](core/creation-media-and-voice.md)
- [`FlowHub` 12×7×34 实时拓扑、JSONL 轨迹、`NetworkLogRing` 与 `mio-eval`](core/observability-and-eval.md)

### 2.5 三端客户端外壳（`docs/clients/` · 8 篇）
- [客户端外壳模块总览](clients/README.md)
- [Desktop/Web 与 Android 全功能 / 19 能力 / 渲染对齐与差异矩阵](clients/parity-matrix.md)
- [主聊天渲染引擎、平滑出字、AST 编译与 `.mdpack` v5、WebView 沙箱与滚动锚定](clients/chat-render-and-playout.md)
- [Android 53 Gradle 模块、冷启优化、`BackendRouter`、9 域 JNI 桥、远端层与流体云](clients/android-host-and-jni.md)
- [Android 3 层主题与 3 模玻璃 GPU 管线、编辑器、无障碍/虚拟副屏与桌宠](clients/android-appearance-and-platform.md)
- [Desktop/Web（Tauri 2 + React）10 IPC、窗口 ACL、Sidecar 生命周期、12 Store 与 Web 鉴权](clients/desktop-shell-and-stores.md)
- [双端 UI 风格尺寸槽位契约、四层归属标准与第二套风格接入](clients/stylekit-dimension-slots.md)
- [4 通道光学底座与多风格 StyleKit 接入示例指南](clients/optical-surface-and-stylekits.md)

### 2.6 协议与机器契约（`docs/specs/` · 3 篇 + 3 JSON）
- [Client-Server 线协议与机器契约锚点](specs/api-and-protocol.md)
- [Agent 运行限制、上下文漏斗与物理安全底座契约](specs/agent-limits.md)
- [单源提供商词典（`provider_catalog.json`）与方言预设](specs/provider-catalog-and-dialects.md)
- 机器真值文件：[contracts.json](specs/contracts.json) · [provider_catalog.json](specs/provider_catalog.json) · [sqlite_columns_golden.json](specs/sqlite_columns_golden.json)

### 2.7 工程与治理指南（`docs/guides/` · 6 篇）
- [标准开发与质量工程手册](guides/engineering-standards.md)
- [踩坑与同类防呆手册](guides/pitfalls.md)
- [架构边界与存储规则](guides/architecture-rules.md)
- [UI 开发规范](guides/ui-rules.md)
- [构建、门禁与运维手册](guides/ops-and-build.md)
- [文档治理与防漂移规约](guides/docs-governance.md)

### 2.8 架构决策录与非权威临时区
- [ADR 总索引（0001–0008）](adr/README.md)
- [临时计划区说明（非权威）](plans/README.md)
