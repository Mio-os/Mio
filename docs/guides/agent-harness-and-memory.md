# Agent 循环 Harness 与两阶段记忆手册

> **事实边界声明**：本手册严格区分 **第 1 节「现行已实装架构（Live in `core/`）」** 与 **第 2 节「平面 B 规划演进储备（Target Architecture — 尚未在 `core/` 实装）」**。引用或编码时严禁将第 2 节储备设计当作当前已上线代码。

---

## 1. 现行已实装架构（Live in `core/`）

### 1.1 运行时循环与单源限值（对齐 `docs/specs/contracts.json`）

`core/crates/mio-kernel` 驱动无头 Agent 执行循环，协调 `mio-llm` 流式解码、`mio-prompt` 动态压缩、`mio-tools` 工具调度与 `mio-server` SSE 事件广播。核心单源运行限值由 `contractGate` 强校验：

| 常量（`contracts.json` `agentLimits`） | 现行值 | 源码锚点 |
|---|---|---|
| `defaultContextWindowTokens` | `162000` | `core/crates/mio-prompt/src/compression.rs`（同步 Android/Desktop） |
| `defaultPrecompactPercent` / `defaultTriggerPercent` | `50%` / `75%` | `core/crates/mio-kernel/src/compressor.rs` · `mio-db/src/sessions_db.rs` |
| `spillThresholdChars` / `spillHeadChars` / `spillTailChars` | `32000` / `8000` / `16000` | `core/crates/mio-kernel/src/tool_spills.rs`（超限落盘防冲爆上下文） |
| `maxSubagentDepth` / `maxConcurrentSubagentsPerParent` | `3` / `12` | `core/crates/mio-kernel/src/subagent.rs` |
| `pinnedMemoryTotalBudgetBytes` | `49152`（48 KiB） | `core/crates/mio-knowledge/src/memory_format.rs` |
| `llmFirstByteTimeoutSecs` / `llmStreamIdleTimeoutSecs` / `llmMaxRetries` | `180s` / `180s` / `5` | `core/crates/mio-llm/src/retry.rs` |
| `claudeFallbackMaxTokens` / `grepMaxLineChars` | `16384` / `500` | `core/crates/mio-llm/src/format/claude.rs` · `mio-tools/src/search.rs` |

### 1.2 十态工具生命周期与运行来源

- **`ToolCallStatus`（10 态）**：`STREAMING_ARGS` → `AWAITING_APPROVAL` → `RUNNING` / `BACKGROUNDED` → 终态 `SUCCEEDED` / `FAILED` / `TIMED_OUT` / `CANCELLED` / `DENIED` / `INTERRUPTED`。
- **`runSource`（7 类）**：`USER`、`SCHEDULE`、`JOB`、`SUBAGENT`、`EXTERNAL`、`GOAL`、`MEMORY`；`terminalKind` 为 `COMPLETED` / `FAILED` / `CANCELLED` / `INTERRUPTED`。
- **三层配置物化（Copy-on-Create）**：创建会话时将 `GLOBAL` / `WORKSPACE` 默认配置快照物化到独立 `SESSION` 的 `agent_config`；未绑定会话的空 `workspaceId` 严禁静默改写成 `"default"`。

### 1.3 本地三库与两阶段记忆边界

- **三库 26 表 239 列**（黄金契约见 [sqlite_columns_golden.json](../specs/sqlite_columns_golden.json)）：`mio.db`（会话、消息、工具调用、助手、自动化、MCP、凭据加密）、`knowledge.db`（项目知识库文档与分片检索）、`memory.db`（长期记忆条目与置顶索引）。
- **记忆安全红线**：自动抽取在缺失 `ws_id` 时严禁将 `workspace` 作用域写入 `global`；`<memory_index>` 注入严格受 `49152` 字节封顶且转义 XML 闭合标签；删除操作执行乐观锁 CAS 校验。

---

## 2. 平面 B 规划演进储备（Target Architecture — 尚未在 `core/` 实装）

> [!NOTE]
> 以下条目来源于四厂架构融合蓝图的远期演进储备，**当前 `core/` 源码中尚未实现**；后续如需立项落地，须先走 `plan-brainstorm` + `plan-spec` + `contract-sync` 单独评审：

- **非信任记忆 `.inbox` 隔离区与 `usage_hint` 衰减评分**：将未确认外部抽取记忆先落 `.inbox` 待审核晋升，并按检索命中频率做 `usage_hint` 衰减淘汰。
- **`Shadow-Git` 工作区三选一回退**：在独立隐藏快照对象库记录每轮文件变更，提供「回退文件 / 回退对话 / 双向回退」三选一原子撤销。
- **运行中中途转向（Mid-Turn Steering）与 `deferImages`/`deferOutput` 延迟装配**：允许在多步工具循环未结束时注入轻量纠偏消息，并对大图/大输出延迟解析以压缩首字节与 Token 占用。
- **B17 规划-执行双模路由（Plan-Pro / Exec-Flash）**：按任务阶段自动分离高推理规划模型与低延迟执行模型，降低长链路成本并保持规划精度。
- **B18 结构化 `ask_user` 澄清卡片**：为高歧义架构/参数分叉提供前端原生的结构化多选澄清卡，替代纯自由文本追问。
