# Client-Server 线协议与机器契约锚点

> **状态**：CANONICAL · **最后核对**：2026-12-22 · **覆盖范围**：`docs/specs/contracts.json` 机器契约索引与 `docs/api/` 导流入口

本页是 `AGENTS.md` / `CLAUDE.md` 指向的协议总入口，锚定机器契约 [contracts.json](contracts.json) 与 [sqlite_columns_golden.json](sqlite_columns_golden.json)。全部 **344 个 HTTP/SSE 端点的端到端跨模块逻辑、16 种 `ServerEvent`、6 种 `PartPatch`、12 种 `ChatMessagePart` 与启动参数**已分模块沉淀于 **[docs/api/README.md](../api/README.md)**：

- **线协议、SSE 载荷、Sidecar 握手（`MIO_SERVER_TOKEN` 环境变量，禁 `--token` CLI）与 16 个 CLI 参数**：[docs/api/protocol-and-events.md](../api/protocol-and-events.md)
- **核心配置、三层鉴权、TOTP、节点云端背景、服务商、模型、助手、预设与正则（65 端点）**：[docs/api/core-and-config.md](../api/core-and-config.md)
- **会话、对话 10 阶段运行态、审批、队列与后台作业（66 端点）**：[docs/api/sessions-and-runtime.md](../api/sessions-and-runtime.md)
- **工作区、环境、PRoot、技能、MCP/OAuth、插件 1.0.0 与自动化（119 端点）**：[docs/api/workenv-and-extensions.md](../api/workenv-and-extensions.md)
- **知识库、记忆、创作/语音、媒体/R2、文件、ZIP v3 备份与可观测（93 端点）**：[docs/api/knowledge-media-and-ops.md](../api/knowledge-media-and-ops.md)

---

## `contractGate` 真实校验边界（如实核对，不夸大）

[tools/check_docs_and_contracts.py](../../tools/check_docs_and_contracts.py) 当前对 [contracts.json](contracts.json) 的真实机械校验覆盖面如下：

| 契约段 | 三端/单端真实校验现状 |
|---|---|
| `nodeCapabilities` (19 项 = 13 通用 + 6 平台) | **三端强锁**：Rust `protocol.rs` ↔ Kotlin `ServerProtocol.kt` ↔ Desktop `capabilities.ts` |
| `invalidateScopes` (33 项) | **双端强锁**：Rust `protocol.rs` ↔ Kotlin `ServerEvents.kt`（含 `node_background`） |
| `errorCodes` (8 项) | **双端强锁**：Rust ↔ Kotlin（含 `CONFLICT`、`TOO_MANY_REQUESTS`） |
| `wireEnums.toolCallStatus` (10 态) | **三端强锁**：Rust `chat.rs` ↔ Kotlin `ChatMessagePart.kt` ↔ Desktop `mioModel.generated.ts` |
| `wireEnums.terminalKind` (4 项) & `backgroundJobState` (4 项) | **单端检查**：仅检 Rust |
| `wireEnums.sandboxBackend` (6 项) | **单端检查**：仅检 Desktop `SANDBOX_BACKEND_LABELS` |
| `wireEnums.{sandboxMode,sandboxNetwork,sessionStorageAccess,toolApproval,runSource}` | **仅文档声明**：当前 `contractGate` 尚未机械比对这 5 组枚举 |
| `agentLimits` (**14** 项单源限值) | **跨端强锁**：Rust / Kotlin / Desktop 多文件正则比对 |
| `coreDtoFields` (7 大 DTO / 99 字段) & `sqliteTables` / `sqlite_columns_golden.json` (3 库 **26 表 239 列**) | **跨端/黄金列强锁**：经 `tools/schema_contract_gate.py` 校验 |
