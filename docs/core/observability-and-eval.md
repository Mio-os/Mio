> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：`FlowHub` 12 模块 × 7 阶段 × 34 端口实时拓扑、JSONL 轨迹与提示词快照、`NetworkLogRing`、`mio-eval` 离线评测 CLI 与 Debug Tool Harness

# 可观测性、FlowHub 拓扑、轨迹日志与离线评测

核心源码：[flow.rs](../../core-rs/crates/mio-model/src/flow.rs) · [flow_hub.rs](../../core-rs/crates/mio-session/src/flow_hub.rs) · [jsonl_log.rs](../../core-rs/crates/mio-session/src/jsonl_log.rs) · [snapshot_store.rs](../../core-rs/crates/mio-session/src/snapshot_store.rs) · [network_log.rs](../../core-rs/crates/mio-session/src/network_log.rs) · [eval.rs](../../core-rs/crates/mio-session/src/eval.rs) · [mio_eval.rs](../../core-rs/crates/mio-server/src/bin/mio_eval.rs) · [debug_tool_harness.rs](../../core-rs/crates/mio-kernel/src/debug_tool_harness.rs)

---

## 一、`FlowTelemetryHub` 活体数据流拓扑（12 模块 × 7 阶段 × 34 端口）

- **12 个标准模块 (`flow_modules`)**：`client`、`inbox`、`prompt`、`memory`、`knowledge`、`compaction`、`guard`、`llm`、`tools`、`runtime`、`subagent`、`storage`。
- **7 态生命周期 (`flow_phase`)**：活跃态 `start` / `stream` / `wait`；终态 `ok` / `deny` / `error` / `cancelled`。
- **34 个标准端口针脚 (`flow_ports`)**：
  - 数据源 → 上下文总线（17 个）：`preset`、`history`、`skills`、`storage.messages`、`recall`、`search`、`catalog`、`results`、`bus.{assemble,preset,history,memory,skills,tools,knowledge,tool_result,out}`；
  - 对话流与推理（10 个）：`client.{send,thinking,reply}`、`inbox.{ingress,turn}`、`llm.{request,thinking,reply,tool_call,commit}`；
  - 工具、门禁与压缩（7 个）：`tools.{dispatch,exec,subagent_result}`、`guard.{approval,permission,hook}`、`compaction.fold`。
- **零订阅零开销与断帧自愈**：
  - 无订阅者时跳过详情构造与 150ms 脉冲；活跃边 TTL **300s** 自动回收，`recent` 上限 **256**，`broadcast(512)`，`FlowGuard` RAII 意外 Drop 自动以 `cancelled` 收口；
  - `flow_redact.rs` 自动剥离敏感查询参数、`Bearer` 与常见密钥前缀（`sk-`/`AIza`/`nvapi-`/`ghp_`/`xoxb-` 等），`detail` 截断 256 字；
  - `/api/v1/flow/stream` 遇 `RecvError::Lagged` 时自动 diff `known_active` 合成 `cancelled` 并补发新增活跃边，杜绝幽灵常亮边。

---

## 二、JSONL 会话轨迹、提示词快照与网络抓包环

1. **`JsonlSessionLog`（`<data_dir>/session_logs/`）**：
   - 单文件 **`16 MiB`** 自动轮转，最多保留 **5** 个历史分片（`{sid}.1..5.jsonl`），单行读硬上限 **`4 MiB`**，重开读尾 64 KiB 恢复单调 `seq`，代数计数器防止删除会话后延迟写入复活文件；
   - 核心事件类型：`turn/start`、`step/start`、`request/start`、`tool/call`、`tool/result`、`hook/run`、`workspace/checkpoint`、`turn/doom_loop`、`turn/end`。
2. **`PromptSnapshotStore`（`session_logs/blobs/{sha256}.json[.gz]`）**：
   - 内容寻址存储每次发往 LLM 的完整提示词快照，体积 **`> 8 KiB`** 自动 gzip 压缩，读取硬限 `32 MiB`。
3. **`NetworkLogRing`**：
   - 纯内存 **128 槽**环形缓冲（新到在前，请求体按 UTF-8 截断 `256 KiB`），由 `wire_observer` 挂接 LLM/WebSearch/R2/MCP/Google 客户端，入环广播 `Invalidate(NET_LOG)`。

---

## 三、`mio-eval` 离线轨迹评测与 CI 回归门禁 CLI

源码：[mio_eval.rs](../../core-rs/crates/mio-server/src/bin/mio_eval.rs)

提供 3 个子命令直接扫描 `<data_dir>/session_logs/` 做离线质量度量与回归门禁：
- `mio-eval summary --data-dir <dir> [--session <id>] [--json]`：统计扫描会话数、事件数、回合成功/失败/死循环熔断数、工具调用总数/成功率/平均耗时与 Shadow-Git 快照数；
- `mio-eval export --data-dir <dir> --session <id> [--out <file.json>]`：将真实会话轨迹导出为可复现回归用例 JSON；
- `mio-eval check --data-dir <dir> [--min-tool-success <0..1>] [--max-doom-loops <n>] [--max-turn-failures <n>]`：CI 阈值门禁，任意指标违约返回非零退出码。

---

## 四、Debug Tool Harness 内循环工具压测桩

源码：[debug_tool_harness.rs](../../core-rs/crates/mio-kernel/src/debug_tool_harness.rs) · [routes/debug_harness.rs](../../core-rs/crates/mio-server/src/routes/debug_harness.rs)

- **默认关闭**：仅当 `MIO_ENABLE_TOOL_HARNESS=1` 时解锁 `GET /api/v1/debug/tools` 与 `POST /api/v1/debug/tools/exec`（仍走鉴权），否则返 `404`；
- 支持不经真实 LLM 往返，直接批量下发 `1..=32` 个工具调用并测试真实 `validate_known_args`、沙箱配置、超时控制（默认 120s / 上限 330s / `0` 显式报 400）与 32k Spill；
- **注意差异**：其并发切片仅判定 `effective_execution_mode() == Parallel`，比生产 `tool_exec.rs`（额外检查 `ForegroundParallel` 与 `ResourceLock::None`）更宽松。
