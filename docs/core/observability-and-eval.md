> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：`FlowTelemetryHub` 12 模块 × 7 阶段 × 34 端口实时拓扑、JSONL 轨迹与提示词快照、`NetworkLogRing`、`mio-eval` 离线评测 CLI 与 Debug Tool Harness

# 可观测性、FlowHub 拓扑、轨迹日志与离线评测

核心源码：[flow.rs](../../core-rs/crates/mio-model/src/flow.rs) · [flow_hub.rs](../../core-rs/crates/mio-session/src/flow_hub.rs) · [jsonl_log.rs](../../core-rs/crates/mio-session/src/jsonl_log.rs) · [snapshot_store.rs](../../core-rs/crates/mio-session/src/snapshot_store.rs) · [network_log.rs](../../core-rs/crates/mio-session/src/network_log.rs) · [eval.rs](../../core-rs/crates/mio-session/src/eval.rs) · [mio_eval.rs](../../core-rs/crates/mio-server/src/bin/mio_eval.rs) · [debug_tool_harness.rs](../../core-rs/crates/mio-kernel/src/debug_tool_harness.rs)

---

## 1. `FlowTelemetryHub` 实时数据流拓扑（12 模块 × 7 阶段 × 34 端口）

### 1.1 标准模块、阶段与端口定义
- **12 个模块（`flow_modules`）**：`client`、`inbox`、`prompt`、`memory`、`knowledge`、`compaction`、`guard`、`llm`、`tools`、`runtime`、`subagent`、`storage`。
- **7 个生命周期阶段（`flow_phase`）**：活跃态 `start` / `stream` / `wait`；终态 `ok` / `deny` / `error` / `cancelled`。
- **34 个端口（`flow_ports`）**：
  - 数据源与上下文总线（17 个）：`preset`、`history`、`skills`、`storage.messages`、`recall`、`search`、`catalog`、`results`、`bus.{assemble,preset,history,memory,skills,tools,knowledge,tool_result,out}`。
  - 对话输入与模型推理（10 个）：`client.{send,thinking,reply}`、`inbox.{ingress,turn}`、`llm.{request,thinking,reply,tool_call,commit}`。
  - 工具执行、门禁与上下文压缩（7 个）：`tools.{dispatch,exec,subagent_result}`、`guard.{approval,permission,hook}`、`compaction.fold`。

### 1.2 运行期开销控制、脱敏与滞后恢复
- **按需采样与有界缓冲**：无订阅连接时跳过详情字符串构造与 150ms 脉冲广播；活跃边超过 300 秒 TTL 自动回收，`recent` 队列保留最近 256 条，广播通道容量 `broadcast(512)`；RAII `FlowGuard` 在协程异常中断 Drop 时自动补发 `cancelled` 终态。
- **敏感字段脱敏**：`flow_redact.rs` 自动剥离敏感 URL 查询参数、`Bearer` 令牌及常见密钥前缀（`sk-`、`AIza`、`nvapi-`、`ghp_`、`xoxb-` 等），并将 `detail` 截断至 256 字符。
- **SSE 滞后对账**：`/api/v1/flow/stream` 遇到 `RecvError::Lagged` 时，将客户端 `known_active` 集合与当前活跃边做差集比对，自动为已结束的边补发 `cancelled` 并推送新增活跃边，避免前端残留过期活跃边。

---

## 2. JSONL 会话轨迹、提示词快照与网络抓包环

- **`JsonlSessionLog`（`<data_dir>/session_logs/`）**：
  - 单文件达 16 MiB 自动轮转，最多保留 5 个历史分片（`{sid}.1..5.jsonl`），单行读取上限 4 MiB；重新打开时读取文件尾部 64 KiB 恢复单调递增 `seq`，并通过代数计数器防止会话删除后延迟写入重新创建日志文件。
  - 记录事件类型：`turn/start`、`step/start`、`request/start`、`tool/call`、`tool/result`、`hook/run`、`workspace/checkpoint`、`turn/doom_loop`、`turn/end`。
- **`PromptSnapshotStore`（`session_logs/blobs/{sha256}.json[.gz]`）**：按内容哈希存储每次发往 LLM 的完整请求载荷，体积超过 8 KiB 时自动启用 gzip 压缩，读取上限 32 MiB。
- **`NetworkLogRing`**：内存 128 槽位环形缓冲（最新记录在前，请求体按 UTF-8 边界截断至 256 KiB），通过 `wire_observer` 挂载于 LLM、WebSearch、R2、MCP 与 Google 客户端，新记录入环时广播 `Invalidate(NET_LOG)`。

---

## 3. `mio-eval` 离线轨迹评测与 CI 门禁 CLI

源码：[mio_eval.rs](../../core-rs/crates/mio-server/src/bin/mio_eval.rs)

`mio-eval` 直接扫描 `<data_dir>/session_logs/`，提供 3 个子命令：

- `mio-eval summary --data-dir <dir> [--session <id>] [--json]`：汇总扫描会话数、事件总数、回合成功/失败/死循环熔断次数、工具调用总数/成功率/平均耗时以及 Shadow-Git 快照数。
- `mio-eval export --data-dir <dir> --session <id> [--out <file.json>]`：将指定会话的完整执行轨迹导出为可复现的回归测试用例 JSON。
- `mio-eval check --data-dir <dir> [--min-tool-success <0..1>] [--max-doom-loops <n>] [--max-turn-failures <n>]`：按给定阈值做回归校验，任一指标超出阈值时返回非零退出码。

---

## 4. Debug Tool Harness 内循环工具调试桩

源码：[debug_tool_harness.rs](../../core-rs/crates/mio-kernel/src/debug_tool_harness.rs) · [routes/debug_harness.rs](../../core-rs/crates/mio-server/src/routes/debug_harness.rs)

- **开关与鉴权**：默认关闭；仅当环境变量 `MIO_ENABLE_TOOL_HARNESS=1` 时开放 `GET /api/v1/debug/tools` 与 `POST /api/v1/debug/tools/exec`（仍受常规节点鉴权保护），未开启时固定返回 `404`。
- **批量直调**：无需经过真实 LLM 往返，可一次提交 `1..=32` 个工具调用，直接验证 `validate_known_args` 参数校验、沙箱配置、超时控制（默认 120s，上限 330s，传 `0` 返回 HTTP `400`）与 32k Spill 截断落盘。
- **与生产调度的差异**：调试桩做并发批次切分时仅检查 `effective_execution_mode() == Parallel`，而生产路径 `tool_exec.rs` 会额外检查 `ForegroundParallel` 与 `ResourceLock::None`。
