# Mio 文档总目录

> 本目录记录仓库当前的真实实现与设计边界，由 `docGate` 与 `contractGate` 自动校验链接与跨端契约。
> 进行中的临时设计草稿放在 [docs/plans/](plans/README.md)，不作为现态参考。全局一页拓扑见 [ARCHITECTURE.md](../ARCHITECTURE.md)，日常开发路由见 [AGENTS.md](../AGENTS.md)。

---

## 1. 目录概览

| 目录 | 入口 | 解决什么问题 |
|---|---|---|
| **工具系统（`docs/tools/`）** | [docs/tools/README.md](tools/README.md) | 工具注册格式、前后台占用模型、10 态生命周期、各组内置工具入参语义、外部 MCP/插件工具差异及双端卡片 UI |
| **HTTP/SSE 接口（`docs/api/`）** | [docs/api/README.md](api/README.md) | `/api/v1/*` 全部接口分组、SSE 事件流、鉴权方式，以及单条请求在后端穿越的各子系统与失效广播链路 |
| **插件、钩子、技能与 MCP（`docs/plugins/`）** | [docs/plugins/README.md](plugins/README.md) | Agent Plugins 1.0.0 包结构与权限、生命周期钩子与 `.mio/hooks.json`、`SKILL.md` 技能加载及 MCP 运行时 |
| **Rust 核心引擎（`docs/core/`）** | [docs/core/README.md](core/README.md) | Agent 主循环、多协议 LLM 客户端、提示词与上下文压缩、OS 沙箱、权限与三层鉴权、子代理/自动化、知识库/记忆、存储与可观测 |
| **客户端外壳（`docs/clients/`）** | [docs/clients/README.md](clients/README.md) | Android（Compose + JNI 桥）与 Desktop/Web（Tauri 2 + React）的对齐矩阵、聊天渲染、原生宿主、Store 隔离与三层外观系统 |
| **机器契约与限值（`docs/specs/`）** | [api-and-protocol.md](specs/api-and-protocol.md) | 跨端同步真值 [contracts.json](specs/contracts.json)、提供商词典 [provider_catalog.json](specs/provider_catalog.json)、数据库黄金列 [sqlite_columns_golden.json](specs/sqlite_columns_golden.json) 与运行限值 |
| **工程开发指南（`docs/guides/`）** | [engineering-standards.md](guides/engineering-standards.md) | 开发标准、UI 规范、架构与存储边界、常见踩坑速查、构建发版运维与文档编写规范 |
| **架构决策录（`docs/adr/`）** | [docs/adr/README.md](adr/README.md) | 历次关键架构取舍记录（ADR-0001–0008） |

---

## 2. 按模块检索

### 2.1 工具系统（`docs/tools/`）
- [工具模块总览：注册格式、占用模型与分组导航](tools/README.md)
- [工具执行管线、10 态生命周期与后台回执](tools/execution-semantics.md)
- [工作环境文件、搜索、补丁、终端与后台作业工具](tools/workenv-and-shell.md)
- [子代理、代码编排、会话、上下文、目标、定时与配置工具](tools/agent-and-session.md)
- [浏览器自动化与设备控制工具](tools/browser-and-device.md)
- [联网搜索、网页抓取、知识库、记忆与多模态创作工具](tools/web-knowledge-media.md)
- [外部 MCP/插件工具接入与双端工具卡片 UI](tools/external-and-ui.md)

### 2.2 HTTP/SSE 接口（`docs/api/`）
- [API 模块总览与通用请求/失效广播规范](api/README.md)
- [线协议、SSE 事件载荷、鉴权头与 CLI 启动参数](api/protocol-and-events.md)
- [核心探活、三层鉴权、TOTP、服务商/模型/助手、预设/正则与节点背景](api/core-and-config.md)
- [会话管理、消息发送主链路、审批恢复与运行时控制](api/sessions-and-runtime.md)
- [工作区、工作环境、宿主机文件、PRoot、技能、MCP、插件与自动化](api/workenv-and-extensions.md)
- [知识库、记忆、语音/创作、媒体/文件、ZIP 备份与可观测接口](api/knowledge-media-and-ops.md)

### 2.3 插件、钩子、技能与 MCP（`docs/plugins/`）
- [扩展机制总览与分工对照](plugins/README.md)
- [Agent Plugins 1.0.0 SDK、权限分级与 QuickJS/Daemon 运行时](plugins/sdk-and-permissions.md)
- [生命周期钩子总线、`.mio/hooks.json` 与统一 `SKILL.md` 技能](plugins/hooks-and-skills.md)
- [MCP 运行时：传输状态机、OAuth 2.1 与安全策略](plugins/mcp-runtime.md)

### 2.4 Rust 核心引擎（`docs/core/`）
- [Rust 核心模块总览与 Crate 依赖图](core/README.md)
- [Agent 主循环、`SessionActor`、死循环检测与崩溃恢复](core/agent-loop-and-harness.md)
- [多协议 LLM 流式客户端、方言合并、`NativeState` 与多模态](core/llm-and-multimodal.md)
- [提示词组装、宏/正则与三层动态上下文压缩](core/prompt-and-context-engine.md)
- [工作区与工作环境、平台插槽、OS 沙箱与 Shadow-Git](core/workspace-and-workenv.md)
- [权限裁决表、Shell 前缀拦截、SSRF 防护与密钥加密](core/permissions-and-safety.md)
- [独立 `auth.db`、三层身份认证、TOTP 与安全中心](core/auth-and-security.md)
- [子代理树管理、长期目标状态机与定时自动化](core/subagents-and-automation.md)
- [知识库混合检索（FTS5 + 流式余弦）与双层长期记忆](core/knowledge-and-memory.md)
- [SQLite 三库存储、外部 Blob、ZIP v3 备份与多节点隔离](core/storage-and-multi-node.md)
- [ComfyUI 节点图、异步视频生成、R2 媒体同步与语音服务](core/creation-media-and-voice.md)
- [`FlowHub` 实时拓扑、会话轨迹日志、网络抓包环与 `mio-eval`](core/observability-and-eval.md)

### 2.5 客户端外壳（`docs/clients/`）
- [客户端模块总览](clients/README.md)
- [Desktop/Web 与 Android 功能及能力门控对齐表](clients/parity-matrix.md)
- [主聊天渲染、平滑出字、AST 虚拟化、WebView 沙箱与滚动锚定](clients/chat-render-and-playout.md)
- [Android 宿主启动、`BackendRouter`、JNI 桥、远端通信层与流体云](clients/android-host-and-jni.md)
- [Android 三层主题、玻璃渲染管线、编辑器、浏览器/设备桥与桌宠](clients/android-appearance-and-platform.md)
- [Desktop/Web Tauri 原生宿主、Sidecar 握手、Zustand Store 与锁屏鉴权](clients/desktop-shell-and-stores.md)
- [双端 UI 风格尺寸槽位契约与四层尺寸归属](clients/stylekit-dimension-slots.md)
- [四通道光学表面管线与新风格套件接入示例](clients/optical-surface-and-stylekits.md)

### 2.6 协议与机器契约（`docs/specs/`）
- [跨端线协议与 `contractGate` 校验范围](specs/api-and-protocol.md)
- [Agent 运行限制、上下文漏斗与资源上限表](specs/agent-limits.md)
- [提供商词典（`provider_catalog.json`）与方言合并规则](specs/provider-catalog-and-dialects.md)
- 机器真值文件：[contracts.json](specs/contracts.json) · [provider_catalog.json](specs/provider_catalog.json) · [sqlite_columns_golden.json](specs/sqlite_columns_golden.json)

### 2.7 工程开发指南（`docs/guides/`）
- [开发与测试质量标准](guides/engineering-standards.md)
- [UI 开发规范（跨端通用 + Android Compose）](guides/ui-rules.md)
- [架构分层边界与存储判据](guides/architecture-rules.md)
- [常见踩坑与防回归速查手册](guides/pitfalls.md)
- [构建、打包与运维手册](guides/ops-and-build.md)
- [文档结构与写作规范](guides/docs-governance.md)

### 2.8 架构决策录与草稿区
- [ADR 索引（0001–0008）](adr/README.md)
- [临时计划草稿区说明](plans/README.md)
