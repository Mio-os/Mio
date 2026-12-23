# 跨端线协议与机器契约索引

> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：`docs/specs/contracts.json` 机器契约索引与 `docs/api/` 接口文档导流

本页说明跨端机器契约 [contracts.json](contracts.json) 与 [sqlite_columns_golden.json](sqlite_columns_golden.json) 的覆盖边界。改动以下任何枚举、字段或表结构前，请按 [.agents/skills/mio-contract/SKILL.md](../../.agents/skills/mio-contract/SKILL.md) 执行同步。

接口路由、SSE 事件与后端调用链分模块记录在 **[docs/api/README.md](../api/README.md)**：

- [线协议、SSE 事件载荷、Sidecar 握手与 CLI 参数](../api/protocol-and-events.md)
- [探活、三层鉴权、TOTP、服务商/模型/助手、预设/正则与节点背景](../api/core-and-config.md)
- [会话管理、发送执行链、审批、队列与后台作业](../api/sessions-and-runtime.md)
- [工作区、工作环境、PRoot、技能、MCP/OAuth、插件与自动化](../api/workenv-and-extensions.md)
- [知识库、记忆、创作/语音、媒体/文件、ZIP 备份与可观测](../api/knowledge-media-and-ops.md)

---

## `contractGate` 自动校验范围

[tools/check_docs_and_contracts.py](../../tools/check_docs_and_contracts.py) 当前对 [contracts.json](contracts.json) 执行以下自动比对：

| 契约字段 | 当前自动校验范围 |
|---|---|
| `nodeCapabilities`（通用 + 平台能力） | **三端比对**：Rust `protocol.rs` ↔ Kotlin `ServerProtocol.kt` ↔ Desktop `capabilities.ts` |
| `invalidateScopes`（SSE 失效域） | **双端比对**：Rust `protocol.rs` ↔ Kotlin `ServerEvents.kt` |
| `errorCodes`（标准错误码） | **双端比对**：Rust `protocol.rs` ↔ Kotlin `ServerProtocol.kt` |
| `wireEnums.toolCallStatus`（工具 10 态） | **三端比对**：Rust `chat.rs` ↔ Kotlin `ChatMessagePart.kt` ↔ Desktop `mioModel.generated.ts` |
| `wireEnums.terminalKind` & `backgroundJobState` | **单端检查**：Rust 实现常量与快照小写格式 |
| `wireEnums.sandboxBackend` | **单端检查**：Desktop `SANDBOX_BACKEND_LABELS` |
| `wireEnums.{sandboxMode,sandboxNetwork,sessionStorageAccess,toolApproval,runSource}` | **仅声明**：尚未接入脚本自动比对 |
| `agentLimits`（核心运行限值） | **三端比对**：跨 Rust / Kotlin / Desktop 源码校验默认值一致 |
| `coreDtoFields` & `sqliteTables` / `sqlite_columns_golden.json` | **跨端与黄金列校验**：由 [schema_contract_gate.py](../../tools/schema_contract_gate.py) 比对核心 DTO 字段与 SQLite 表/列定义 |
