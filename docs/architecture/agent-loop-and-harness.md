# Agent 执行循环与 Harness 架构

> **状态**：CANONICAL · **最后核对**：2026-12-20 · **覆盖范围**：Rust 真核（`mio-agent` / `mio-kernel`）

本篇定义 Mio Rust 唯一正式无头真核中 **Agent 执行循环（`AgentLoop`）** 与 **Harness（回合调度、生命周期钩子、护栏与状态机底座）** 的核心机制、功能文件簇与关键不变量；运行限值见 [agent-limits.md](../specs/agent-limits.md)。

---

## 1. 核心概念边界：什么是 Loop，什么是 Harness？

- **AgentLoop（内核循环）**：位于 `core-rs/crates/mio-agent/`，是极简、确定的「组装前缀 → 流式推理 → 工具调用 → 熔断/压缩检查 → 下一轮或终态提交」状态机，仅通过 `AgentPorts` trait 与外部存储/工具/模型解耦，不耦合具体业务域。
- **Harness（运行时护栏与扩展底座）**：位于 `core-rs/crates/mio-kernel/`，包裹在 `AgentLoop` 外围的全套工程基础设施，涵盖：
  1. **每会话独立 Actor 调度**：同会话严格串行、跨会话并发（`SessionActor`，`mpsc(64)`，空闲 TTL `600s`，内存终态 Run 上限 `256`）；
  2. **扁平四路生命周期钩子总线**：`AgentHookBus` 挂载 `StallActivityHook`（子代理静默活动追踪）、`UnifiedSignalBridge`（守护插件 WebSocket 实时事件桥）、`PluginHookDispatcher`（QuickJS 钩子拦截/改写）与 `WorkspaceHookRunner`（`.mio/hooks.json` 零信任脚本）；
  3. **运行护栏与容错恢复**：批后死循环熔断（`DoomLoopDetector`）、软着陆禁调工具（保 KV-Cache）、两阶段 Steer 插话与回执收件箱（`SessionInbox`）、瞬时错误重试（`5` 次 / `1s..30s` / `180s` 活性）以及图片卸载/上下文溢出内联恢复；
  4. **流式增量投射**：`RoundStreamApplier` 将模型增量转为单调 `base_rev`/`rev` 的 `PartPatch` 推给客户端。

---

## 2. AgentLoop 执行主线

```mermaid
flowchart TD
    Submit["会话提交 (Send / Regenerate / Subagent / Goal)"] --> Slot["SessionActor 每会话串行调度 (mpsc 64)"]
    Slot --> BeforeTurn["TurnBefore 钩子 + 用户消息落库 + 初始装配 assemble(0)"]
    BeforeTurn --> LoopTop{"循环起点: 取消检查 + Steer/Receipt 注入"}
    LoopTop --> Prefix{"KV 前缀 revision 变化且未冻结?"}
    Prefix -->|是| Reassemble["重装前缀 + 拼接 tail"]
    Prefix -->|否| StepCheck
    Reassemble --> StepCheck{"可选 max_steps 撞线?"}
    StepCheck -->|是| SoftLand["软着陆: 保留 tools[] + tool_choice=none 总结收尾"]
    StepCheck -->|否| Stream["流式调用 LLM + RoundStreamApplier -> PartPatch"]
    Stream --> Tools{"模型返回工具调用?"}
    Tools -->|否 / concludes_turn| StopCheck{"仍有 Steer / 必达回执 / pause_turn?"}
    StopCheck -->|是| LoopTop
    StopCheck -->|否| Commit["终态落库 + TurnAfter + TurnCommitted + 排空 Inbox / 续跑 Goal"]
    Tools -->|是| Exec["工具执行 (白名单门 -> 权限审批 -> 沙箱/调用 -> L1 Spill)"]
    Exec --> Guard["DoomLoop 熔断检查 + 步间 L2/L3 压缩 (before_next_step)"]
    Guard -->|继续| LoopTop
    Guard -->|熔断| Commit
    SoftLand --> Commit
```

### 关键不变量
1. **默认无硬步数锁 + 软着陆保缓存**：`max_steps` 默认 `None`；显式指定上限撞线时保留 `tools[]` 定义并经协议级 `tool_choice: none` 禁调工具，统一返回 `steps = limit`。
2. **平时 Append-Only**：只要 `prefixRevision` 未变且未触发步内压缩/改写，历史消息列表严格只追加，最大化 KV-Cache 命中率。
3. **两阶段 Steer 插话**：中途用户补充输入先 `peek_steers` → 按正确 `started_at_ms` 切段提交当前段（`finish_segment`）并重置新段 `rev = 0` → 写入新用户消息 → 成功后 `confirm_steers`，避免中途崩溃丢消息。
4. **工具批处理、占用边界与串行屏障**（完整契约见 [tool-execution-semantics.md](tool-execution-semantics.md)）：按声明式 `ToolOccupancy`（`ForegroundParallel` / `ForegroundExclusive` / `BackgroundCapable`）与 `ToolExecutionMode` 驱动批调度：仅只读可并发工具按 `Semaphore(6)` 并发并保原序回写；写/审批/外部工具及有状态/阻塞只读工具按互斥资源槽作串行屏障；开放工具白名单门 + 外层超时（默认 `120s`、长等待工具 `330s`、豁免 `agent_run`）。
5. **死循环熔断（`DoomLoopDetector`）**：滑窗 `8`，FNV-1a 哈希含 `(name, args, is_error, output[..256])`，连续 `3` 次同批或 `2` 周期 `A↔B` 震荡 → 第 1 次注入 `Nudge` 提醒，第 2 次终止 `DoomLoopTripped`（落 `FAILED` + `failureCode="doom_loop_tripped"`）。
6. **中断与收尾原子性**：取消或出错时始终按 `current_reply_id` 落盘半成品，并按 [tool-execution-semantics.md](tool-execution-semantics.md) 准确收口每张未完成工具卡状态（生成入参断流落 `INTERRUPTED`、审批/执行被停落 `CANCELLED`，绝不洗白为空白成功态）；`SessionActor::Snapshot.running` 严格取自 `live.running`，避免终态后复活运行态；Claude `pause_turn` 原样保留 `server_tool_use`/`web_search_tool_result` 块并设连续 `8` 次硬上限。

---

## 3. 功能文件簇映射表（Feature File-Cluster Map）

| 功能文件簇 | 核心文件落点 | 职责、依赖与关键不变量 |
|---|---|---|
| **Loop 状态机与流式投射簇** | [loop_runner.rs](../../core-rs/crates/mio-agent/src/loop_runner.rs) · [ports.rs](../../core-rs/crates/mio-agent/src/ports.rs) · [stream_applier.rs](../../core-rs/crates/mio-agent/src/stream_applier.rs) · [doom_loop.rs](../../core-rs/crates/mio-agent/src/doom_loop.rs) · [inbox.rs](../../core-rs/crates/mio-agent/src/inbox.rs) · [hooks.rs](../../core-rs/crates/mio-agent/src/hooks.rs) · [search_report.rs](../../core-rs/crates/mio-agent/src/search_report.rs) | 无头推演循环核心。`stream_applier` 产出单调 `PartPatch`（`150ms` 统计节流）；`inbox` 为有界 `64` 条双轨收件箱（`with_on_change` 持锁线性化广播）；`hooks` 驱动 `TurnBefore`（`Block`/`Modify` `promptAdditions`）、`ToolBefore`（`Block`/串联 `Modify` 参数）、`TurnAfter`（`Modify` `append`/`replace`）等事件。 |
| **Actor 并发调度与回合装配簇** | [actor.rs](../../core-rs/crates/mio-kernel/src/actor.rs) · [actor_guards.rs](../../core-rs/crates/mio-kernel/src/actor_guards.rs) · [session_birth.rs](../../core-rs/crates/mio-kernel/src/session_birth.rs) · [effective_config.rs](../../core-rs/crates/mio-kernel/src/effective_config.rs) · [kernel_sessions.rs](../../core-rs/crates/mio-kernel/src/kernel_sessions.rs) | 每会话 Tokio Actor 生命周期、空闲 `600s` 淘汰、终态 Run `256` 封顶、三层配置合并（`GLOBAL -> WORKSPACE -> SESSION`）与 `ActorPanicGuard` 异常兜底。 |
| **Runner 执行端口与容错簇** | [runner/mod.rs](../../core-rs/crates/mio-kernel/src/runner/mod.rs) · [runner/types.rs](../../core-rs/crates/mio-kernel/src/runner/types.rs) · [runner/ports.rs](../../core-rs/crates/mio-kernel/src/runner/ports.rs) · [runner/target.rs](../../core-rs/crates/mio-kernel/src/runner/target.rs) · [runner/stream.rs](../../core-rs/crates/mio-kernel/src/runner/stream.rs) · [runner/tool_exec.rs](../../core-rs/crates/mio-kernel/src/runner/tool_exec.rs) · [runner/ext_tools.rs](../../core-rs/crates/mio-kernel/src/runner/ext_tools.rs) · [runner/dialect_prep.rs](../../core-rs/crates/mio-kernel/src/runner/dialect_prep.rs) · [runner/flow_probes.rs](../../core-rs/crates/mio-kernel/src/runner/flow_probes.rs) | 实现 `AgentPorts`：回合模型与状态结构（`types`）、方言准备与服务端续传回退（`dialect_prep`）、流式调用与 RAII 子流取消（`stream`）、响应式图片卸载、溢出内联压缩与受信任截屏工具视觉内联编码（`target`，`browser_screenshot`/`device_screenshot` 经 `mio_llm::media_io::encode_trusted_local_image_for_tool` 内联，其余工具仍受 `MediaResolver::allowed_roots` 失败关闭拦截）、白名单工具批调度与 L1 Spill（`tool_exec` / `ext_tools`）、Flow 探针埋点（`flow_probes`）。 |
| **钩子与插件桥接簇** | [mio-kernel/src/lib.rs](../../core-rs/crates/mio-kernel/src/lib.rs) · [plugin_bridge.rs](../../core-rs/crates/mio-kernel/src/plugin_bridge.rs) · [workspace_hooks.rs](../../core-rs/crates/mio-kernel/src/workspace_hooks.rs) · [subagent_stall.rs](../../core-rs/crates/mio-kernel/src/subagent_stall.rs) | 启动时向 `AgentHookBus` 装配 4 路常驻钩子；`.mio/hooks.json` 每次事件实时核验 SHA-256，沙箱与非沙箱分支均注入 `MIO_HOOK_*`，`deny_on_error` 严格拦截非 0 退出码。 |
