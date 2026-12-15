# Mio 权威文档总目录（Canonical Docs）

> **本目录是项目唯一现态真相源**（只记当前真实已落地状态，受 `docGate` 与 `contractGate` 机械保护）。
> 临时草案与进行中计划仅放 [docs/plans/](plans/README.md)，**严禁作为现态依据**。全局一页总图见 [ARCHITECTURE.md](../ARCHITECTURE.md)。

---

## 1. 当前达成状态总览（快速验收表）

| 领域 | 权威文档 | 当前达成状态 |
|---|---|---|
| **系统总览与运行时** | [system-overview.md](architecture/system-overview.md) | ✅ 双核同协议 + 三端 UI 共集 + Android 单进程默认主进程 Rust（同进程热开局域网）与 Desktop Sidecar 已落地 |
| **Client-Server 协议与契约** | [api-and-protocol.md](specs/api-and-protocol.md) · [contracts.json](specs/contracts.json) | ✅ 19 项节点能力、32 项 SSE `invalidate` 作用域与线协议枚举三方机器锁死 |
| **Agent 限制与上下文漏斗** | [agent-limits.md](specs/agent-limits.md) | ✅ 无硬步数锁 + 可选上限软着陆 + 400K 有效窗口三层漏斗 + 极简物理安全底座 |
| **工作区、工作环境与 OS 沙箱** | [workspace-and-workenv.md](architecture/workspace-and-workenv.md) | ✅ 双核全量对齐：OS 沙箱、实时 `proot_ready`、PRoot `rootfs/` 视图、`HostFsBackend`、跨 UID 特权文件桥与四轨 Shell 已闭环 |
| **存储基线与多节点隔离** | [storage-and-multi-node.md](architecture/storage-and-multi-node.md) | ✅ 5 库 SQLite 字节级互通 + Android 分离 `databases/` 备份 + 统一 Keystore 密文 + L0–L3 多节点隔离已落地 |
| **插件、技能与 MCP 扩展** | [plugins-and-skills.md](architecture/plugins-and-skills.md) | ✅ Agent Plugins 1.0.0 + 内嵌 QuickJS（含 Web API Polyfill 与全量系统桥）+ SEP-2640 4 合 1 技能目录 + 零信任钩子已落地 |

---

## 2. 权威目录索引

### 架构现态（`docs/architecture/`）
- [系统总览与运行时主线](architecture/system-overview.md)
- [工作区、工作环境与 OS 级沙箱](architecture/workspace-and-workenv.md)
- [存储基线与多节点隔离架构](architecture/storage-and-multi-node.md)
- [插件、技能与 MCP 扩展体系](architecture/plugins-and-skills.md)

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
