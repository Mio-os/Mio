# Mio 权威文档总目录（Canonical Docs）

> **本目录是项目唯一现态真相源**（只记当前真实已落地状态，受 `docGate` 与 `contractGate` 机械保护）。
> 临时草案、进行中计划与阶段性审计报告仅放 [docs/plans/](plans/README.md)，**严禁作为现态依据**。全局一页总图见 [ARCHITECTURE.md](../ARCHITECTURE.md)。

---

## 1. 当前达成状态总览（快速验收表）

| 领域 | 权威文档 | 当前达成状态 |
|---|---|---|
| **系统总览与运行时** | [system-overview.md](architecture/system-overview.md) | ✅ Rust 单核唯一真核（原 18 个 JVM 后端模块已物理退役）+ 三端 UI 全能力共集 + Android 主进程直嵌 `libmio_ffi.so` 与 Desktop Sidecar 已落地 |
| **Agent 循环与 Harness** | [agent-loop-and-harness.md](architecture/agent-loop-and-harness.md) | ✅ Rust 无硬步数循环 + 可选上限软着陆 + DoomLoop + Steer + 钩子总线 + 恢复链已落地 |
| **权限、审批与零信任安全** | [permissions-and-safety.md](architecture/permissions-and-safety.md) | ✅ 三档权限格（`ALWAYS_ASK` 优先于 `FULL`）+ `config_patch` 防提权 + `.mio/hooks.json` SHA-256 零信任 + 插件 `confirmHighRisk`/SSRF/白名单/密钥脱敏 + 全字段 `enc:v1:` 已落地 |
| **工具管线与内置工具生态** | [tools-pipeline-and-builtins.md](architecture/tools-pipeline-and-builtins.md) | ✅ 25 组默认关闭 + 渐进揭示 `search_tools` + L1 32K 外置膜 + 97 内置工具已落地 |
| **工具执行语义与可观测性** | [tool-execution-semantics.md](architecture/tool-execution-semantics.md) | ✅ 三档前台/后台占用与资源锁、`ToolCallStatus` 十态、`AppendToolArguments` 5 协议流式入参、断流 `INTERRUPTED` 留痕与后台作业异步回执回填已全端落地 |
| **工作区、工作环境与 OS 沙箱** | [workspace-and-workenv.md](architecture/workspace-and-workenv.md) | ✅ 全平台 OS 沙箱、PRoot `rootfs/`、`HostFsBackend`、特权文件桥与 Shadow-Git 已落地 |
| **LLM 协议、多模态与语音** | [llm-and-multimodal.md](architecture/llm-and-multimodal.md) | ✅ 5 大 LLM 线协议（含 Gemini Interactions GA + Claude 2026-10）、声明式 `DialectProfile` 与单源 `provider_catalog.json`、跨商无损 `NativeState`/`thought_signature` 回放、180s/5×（含 `529`/`x-should-retry`）重试、10→4 视觉窗口、ComfyUI Canvas 图编译与原生搜索 `SearchUpdate`、6 ASR / 11 TTS 已落地 |
| **提示词、宏正则与上下文漏斗** | [prompt-and-context-engine.md](architecture/prompt-and-context-engine.md) | ✅ 单轨预设装配（免对 `chatHistory` 求值宏）+ 默认 `162K` 窗口（实配真实窗口不硬截断）+ 动态 `50%` 零成本 L2 观察遮蔽 / `75%` L3 摘要与按会话熔断已落地 |
| **会话模型、SSE 与可观测性** | [session-timeline-and-events.md](architecture/session-timeline-and-events.md) | ✅ 单轨 Agent 时间线（开场白发消息前可切、发消息即锁死清废稿，重试双端截断下游、编辑原地更新）+ Blob 外置 + 单连接 SSE/32 作用域 + 6 类磁盘 Sidecar 级联清理 + 64 KiB 流式二进制/Range + `spawn_blocking` 可观测/FlowHub/`mio_eval` 已落地 |
| **子代理、目标与自动化调度** | [subagents-and-automation.md](architecture/subagents-and-automation.md) | ✅ 真 3 层 `SUBAGENT`（12/父、24/树、异步并行扇出、Worktree RAII 异步卸载、停滞监控）+ 无顶 `Goal` + IANA DST Cron 与统一后台作业中心已落地 |
| **知识库（RAG）与长期记忆** | [knowledge-and-memory.md](architecture/knowledge-and-memory.md) | ✅ `knowledge.db` 混合 RRF+重排 + 双层 `memory.db`（`foreign_keys = ON` + `EXTRACT_CURSOR` 对齐 + UTF-8 字节预算 + Mem0 增量提取）已落地 |
| **插件、技能与 MCP 扩展** | [plugins-and-skills.md](architecture/plugins-and-skills.md) | ✅ Agent Plugins 1.0.0（QuickJS 常驻隔离池 + 有界队列）+ `2026-07-28` MCP Apps/Tasks/分页/连接池/OAuth + 统一技能与 SEP-2640（UI 技能页与工具页边界清晰）+ `code_exec` 失败关闭与 L1 外置已落地 |
| **存储基线、备份与多节点隔离** | [storage-and-multi-node.md](architecture/storage-and-multi-node.md) | ✅ `mio`/`knowledge`/`memory` 三库正式 Schema + 双向流式 ZIP v3（`1 GiB`、`PRAGMA integrity_check`、回滚日志与暂停媒体任务）+ L0–L3 `NodeStorageLayout` 全收口已落地 |
| **主聊天渲染与极端长文虚拟化** | [chat-render-and-turn-ui.md](architecture/chat-render-and-turn-ui.md) | ✅ 双端回合分组/融合气泡、Muse 正文/执行底抽屉分离、Android 5 段合批 + 树状数组虚拟化 + 表格视口裁剪、Desktop 滚动引擎与 A2UI v0.9 渲染已落地 |
| **外观引擎、外壳与 Web 锁屏** | [appearance-shell-and-web-auth.md](architecture/appearance-shell-and-web-auth.md) | ✅ 骨相×面料×色彩三层纯函数合成、Android/Desktop 公共弹窗与双壳响应式布局、同端口 Web 静态托管 + `HttpOnly` Cookie 锁屏鉴权与桌宠外壳已落地 |
| **Android JNI 与远端同步层** | [android-jni-and-client-remote.md](architecture/android-jni-and-client-remote.md) | ✅ `mio-ffi` 句柄表 + 7 域 JNI 反向插头桥、Android `core:remote` 多节点热切与 5 域快照防覆盖、Desktop/Web 唯一 `HttpTransport` 与 Zustand 分域状态簇已落地 |
| **多模态创作、媒体与语音** | [creation-media-and-voice.md](architecture/creation-media-and-voice.md) | ✅ 生图/生视频/ComfyUI 后台 Worker、R2 回源与 `MediaResolver`、6 ASR / 11 TTS 及 Android 音频插头文件簇已落地 |
| **桌面端外壳、状态簇与门禁** | [desktop-shell-and-stores.md](architecture/desktop-shell-and-stores.md) | ✅ Tauri Sidecar RAII 托管、双端响应外壳、16 业务特征域、Zustand 状态簇（含内存封顶）与 21 项架构门禁已落地 |
| **Android 宿主、共享组件与模块** | [android-feature-modules-and-di.md](architecture/android-feature-modules-and-di.md) | ✅ `:app` 启动/DI/Nav3/保活簇、10 个 `:client:*` 共享模块、6 个 Android 原生插头与 25 个自治 `:feature:*` 模块已落地 |
| **宿主机浏览器、设备与桌宠** | [browser-device-and-pets.md](architecture/browser-device-and-pets.md) | ✅ Desktop CDP / Android WebView 浏览器、Win32 UIA / Android 无障碍与虚拟副屏、以及双端互斥桌宠运行时文件簇已落地 |
| **Client-Server 协议与契约** | [api-and-protocol.md](specs/api-and-protocol.md) · [contracts.json](specs/contracts.json) | ✅ 19 项节点能力、32 项 SSE `invalidate` 作用域与线协议枚举三方机器锁死 |
| **Agent 限制与上下文漏斗契约** | [agent-limits.md](specs/agent-limits.md) | ✅ 无硬步数锁 + 可选上限软着陆 + 默认 `162K`（不截断真值）/动态 `50%`/`75%` 三层漏斗 + 极简物理安全底座 |

---

## 2. 权威目录索引

### 架构现态、公共逻辑层与客户端文件簇（`docs/architecture/`）
- [系统总览与运行时主线](architecture/system-overview.md)
- [Agent 执行循环与 Harness 架构](architecture/agent-loop-and-harness.md)
- [权限控制、审批流与零信任安全围栏](architecture/permissions-and-safety.md)
- [工具管线、渐进披露与内置工具生态](architecture/tools-pipeline-and-builtins.md)
- [工具执行语义、生命周期状态机与可观测性总契约](architecture/tool-execution-semantics.md)
- [工作区、工作环境与 OS 级沙箱](architecture/workspace-and-workenv.md)
- [LLM 协议适配、流式解析与多模态/语音通道](architecture/llm-and-multimodal.md)
- [提示词组装、宏/正则管线与三层上下文漏斗](architecture/prompt-and-context-engine.md)
- [会话树、单轨时间线、SSE 事件总线与可观测性](architecture/session-timeline-and-events.md)
- [子代理编排、长期目标与后台自动化调度](architecture/subagents-and-automation.md)
- [知识库（RAG）与两层长期记忆系统](architecture/knowledge-and-memory.md)
- [插件、技能与 MCP 扩展体系](architecture/plugins-and-skills.md)
- [存储基线、一致备份与多节点隔离架构](architecture/storage-and-multi-node.md)
- [主聊天渲染、回合展示与极端长文虚拟化（按功能文件簇映射）](architecture/chat-render-and-turn-ui.md)
- [三层外观引擎、双端外壳、桌宠与 Web 锁屏鉴权（按功能文件簇映射）](architecture/appearance-shell-and-web-auth.md)
- [Android 同进程 Rust JNI 桥接与双端远端同步层（按功能文件簇映射）](architecture/android-jni-and-client-remote.md)
- [多模态创作、媒体存储与语音链路（按功能文件簇映射）](architecture/creation-media-and-voice.md)
- [桌面端外壳、Zustand 状态簇与 21 项架构门禁（按功能文件簇映射）](architecture/desktop-shell-and-stores.md)
- [Android 应用壳、共享客户端组件与 25 个自治业务模块（按功能文件簇映射）](architecture/android-feature-modules-and-di.md)
- [宿主机浏览器、设备自动化与双宿主桌宠运行时（按功能文件簇映射）](architecture/browser-device-and-pets.md)

### 协议与机器契约（`docs/specs/`）
- [Client-Server 协议与 API 契约](specs/api-and-protocol.md)
- [唯一机器契约真相（contracts.json）](specs/contracts.json)
- [Agent 运行限制、上下文漏斗与物理安全底座契约](specs/agent-limits.md)

### 架构决策录（`docs/adr/`）
- [ADR 总索引（0001–0006）](adr/README.md)

### 工程与治理指南（`docs/guides/`）
- [标准开发与质量工程手册](guides/engineering-standards.md)
- [踩坑与同类防呆手册](guides/pitfalls.md)
- [架构边界与存储规则](guides/architecture-rules.md)
- [UI 开发规范](guides/ui-rules.md)
- [构建、门禁与运维手册](guides/ops-and-build.md)
- [文档治理与防漂移规约](guides/docs-governance.md)

### 非权威临时区（`docs/plans/`）
- [临时计划区说明（非权威）](plans/README.md)
- [公共逻辑层双核深度对比与行业标准评估审计报告](plans/core-logic-audit-report.md)
