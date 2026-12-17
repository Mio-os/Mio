# Mio 权威文档总目录（Canonical Docs）

> **本目录是项目唯一现态真相源**（只记当前真实已落地状态，受 `docGate` 与 `contractGate` 机械保护）。
> 临时草案、进行中计划与阶段性审计报告仅放 [docs/plans/](plans/README.md)，**严禁作为现态依据**。全局一页总图见 [ARCHITECTURE.md](../ARCHITECTURE.md)。

---

## 1. 当前达成状态总览（快速验收表）

| 领域 | 权威文档 | 当前达成状态 |
|---|---|---|
| **系统总览与运行时** | [system-overview.md](architecture/system-overview.md) | ✅ 双核同协议 + 三端 UI 共集 + Android 单进程默认主进程 Rust 与 Desktop Sidecar 已落地 |
| **Agent 循环与 Harness** | [agent-loop-and-harness.md](architecture/agent-loop-and-harness.md) | ✅ 双核无硬步数循环 + 软着陆 + DoomLoop + Steer 已落地（双核在并行工具批、Harness 形态与恢复链存在差异，见正文核对表） |
| **权限、审批与零信任安全** | [permissions-and-safety.md](architecture/permissions-and-safety.md) | ✅ 双核三档权限格（`ALWAYS_ASK` 优先于 `FULL`）+ `config_patch` 防提权 + `.mio/hooks.json` SHA-256 零信任 + 双核插件 `confirmHighRisk`/SSRF/白名单/密钥脱敏 + 全字段 `enc:v1:` 已落地 |
| **工具管线与内置工具生态** | [tools-pipeline-and-builtins.md](architecture/tools-pipeline-and-builtins.md) | ✅ 25 组默认关闭 + 渐进揭示 `search_tools` + L1 32K 外置膜 + 97/96 内置工具已落地 |
| **工作区、工作环境与 OS 沙箱** | [workspace-and-workenv.md](architecture/workspace-and-workenv.md) | ✅ Rust 全平台 OS 沙箱、PRoot `rootfs/`、`HostFsBackend`、特权文件桥与 Shadow-Git 已落地（JVM 未接线 `sandboxMode` 与 Shadow-Git） |
| **LLM 协议、多模态与语音** | [llm-and-multimodal.md](architecture/llm-and-multimodal.md) | ✅ 4 大 LLM 线协议、180s/5× 重试、6/10→4 视觉窗口、Rust ComfyUI Canvas 图编译与原生搜索 `SearchUpdate`、6 ASR / 11 TTS 已落地 |
| **提示词、宏正则与上下文漏斗** | [prompt-and-context-engine.md](architecture/prompt-and-context-engine.md) | ✅ 单轨预设装配（免对 `chatHistory` 求值宏）+ 默认 `162K` 窗口（实配真实窗口不硬截断）+ 动态 `50%` 零成本 L2 观察遮蔽 / `75%` L3 摘要与按会话熔断已落地 |
| **会话模型、SSE 与可观测性** | [session-timeline-and-events.md](architecture/session-timeline-and-events.md) | ✅ 单轨 Agent 时间线（开场白发消息前可切、发消息即锁死清废稿，重试双端截断下游、编辑原地更新）+ Blob 外置 + 单连接 SSE/32 作用域 + 6 类磁盘 Sidecar 级联清理 + `spawn_blocking` 可观测/FlowHub/`mio_eval` 已落地 |
| **子代理、目标与自动化调度** | [subagents-and-automation.md](architecture/subagents-and-automation.md) | ✅ 双核真 3 层 `SUBAGENT`（12/父、24/树、异步并行扇出、Worktree RAII、停滞监控）+ 无顶 `Goal` + IANA DST Cron 与统一后台作业中心已落地 |
| **知识库（RAG）与长期记忆** | [knowledge-and-memory.md](architecture/knowledge-and-memory.md) | ✅ `knowledge.db` 混合 RRF+重排 + 双层 `memory.db`（`foreign_keys = ON` + `EXTRACT_CURSOR` 对齐 + UTF-8 字节预算 + Mem0 增量提取）已落地 |
| **插件、技能与 MCP 扩展** | [plugins-and-skills.md](architecture/plugins-and-skills.md) | ✅ 双核 Agent Plugins 1.0.0（JVM 兼容旧 `manifest.json`）+ `2026-07-28` MCP Apps/Tasks/分页/连接池/OAuth + Rust 4 合 1/SEP-2640 + `code_exec` 失败关闭与 L1 外置已落地 |
| **存储基线、备份与多节点隔离** | [storage-and-multi-node.md](architecture/storage-and-multi-node.md) | ✅ `mio`/`knowledge`/`memory` 三库字节互通 + 双向流式 ZIP v3（`1 GiB`、`PRAGMA integrity_check`、回滚日志与暂停媒体任务）+ L0–L3 `NodeStorageLayout` 全收口已落地 |
| **Client-Server 协议与契约** | [api-and-protocol.md](specs/api-and-protocol.md) · [contracts.json](specs/contracts.json) | ✅ 19 项节点能力、32 项 SSE `invalidate` 作用域与线协议枚举三方机器锁死 |
| **Agent 限制与上下文漏斗契约** | [agent-limits.md](specs/agent-limits.md) | ✅ 无硬步数锁 + 可选上限软着陆 + 默认 `162K`（不截断真值）/动态 `50%`/`75%` 三层漏斗 + 双核极简物理安全底座 |

---

## 2. 权威目录索引

### 架构现态与公共逻辑层（`docs/architecture/`）
- [系统总览与运行时主线](architecture/system-overview.md)
- [Agent 执行循环与 Harness 架构](architecture/agent-loop-and-harness.md)
- [权限控制、审批流与零信任安全围栏](architecture/permissions-and-safety.md)
- [工具管线、渐进披露与内置工具生态](architecture/tools-pipeline-and-builtins.md)
- [工作区、工作环境与 OS 级沙箱](architecture/workspace-and-workenv.md)
- [LLM 协议适配、流式解析与多模态/语音通道](architecture/llm-and-multimodal.md)
- [提示词组装、宏/正则管线与三层上下文漏斗](architecture/prompt-and-context-engine.md)
- [会话树、单轨时间线、SSE 事件总线与可观测性](architecture/session-timeline-and-events.md)
- [子代理编排、长期目标与后台自动化调度](architecture/subagents-and-automation.md)
- [知识库（RAG）与两层长期记忆系统](architecture/knowledge-and-memory.md)
- [插件、技能与 MCP 扩展体系](architecture/plugins-and-skills.md)
- [存储基线、一致备份与多节点隔离架构](architecture/storage-and-multi-node.md)

### 协议与机器契约（`docs/specs/`）
- [Client-Server 协议与 API 契约](specs/api-and-protocol.md)
- [唯一机器契约真相（contracts.json）](specs/contracts.json)
- [全量 DTO 与 HTTP 路由覆盖注册表（full_surface_registry.json）](specs/full_surface_registry.json)
- [Agent 运行限制、上下文漏斗与物理安全底座契约](specs/agent-limits.md)

### 质量评分与活体执行计划（`docs/QUALITY_SCORE.md` · `docs/exec-plans/`）
- [领域与架构健康评分卡（QUALITY_SCORE.md）](QUALITY_SCORE.md)
- [长程执行计划规范（PLANS.md）](exec-plans/PLANS.md)
- [技术债与架构熵减台账（tech-debt-tracker.md）](exec-plans/tech-debt-tracker.md)
- [已归档执行计划目录](exec-plans/completed/README.md)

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
