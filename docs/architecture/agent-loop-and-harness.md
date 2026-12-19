# Agent 执行循环与 Harness 架构

> **状态**：CANONICAL · **最后核对**：2026-12-18 · **覆盖范围**：Rust / JVM

本篇定义 Mio 公共无头逻辑层中 **Agent 执行循环（AgentLoop）** 与 **Harness（回合装配、生命周期钩子、护栏与状态机底座）** 的核心机制、关键参数与双核现态差异；运行限值见 [agent-limits.md](../specs/agent-limits.md)。

---

## 1. 核心概念边界：什么是 Loop，什么是 Harness？

- **AgentLoop（内核循环）**：极简、确定的「组装前缀 → 流式推理 → 工具调用 → 熔断/压缩检查 → 下一轮或终态提交」状态机，只负责步进推演，不耦合具体业务域。
- **Harness（运行时护栏与扩展底座）**：包裹在 `AgentLoop` 外围的全套工程基础设施，涵盖：
  1. **回合调度与串并行控制**：同会话严格串行、跨会话并发（Rust `SessionActor` / JVM `AgentKernel` + `SessionSlot`）；
  2. **生命周期钩子总线**：回合前/后、步前/后、工具前/后、权限请求、压缩前/后、子代理启停及工作区 `.mio/hooks.json`；
  3. **运行护栏与容错恢复**：死循环熔断（`DoomLoop`）、软着陆禁调工具（保 KV-Cache）、会话收件箱中途插话（`SessionInbox` Steer）、瞬时错误重试与溢出/图片卸载恢复；
  4. **流式增量投射**：`RoundStreamApplier` 将模型增量转为 `PartPatch` / `PartDelta` 推给客户端。

---

## 2. AgentLoop 执行主线

```mermaid
flowchart TD
    Submit["会话提交 (Send / Regenerate / Subagent / Goal)"] --> Slot["并发调度 (Rust SessionActor / JVM SessionSlot)"]
    Slot --> BeforeTurn["TurnBefore 钩子 + 用户消息落库 + 初始装配 assemble(0)"]
    BeforeTurn --> LoopTop{"循环起点: 取消检查 + Steer/Receipt 注入"}
    LoopTop --> Prefix{"KV 前缀 revision 变化且未冻结?"}
    Prefix -->|是| Reassemble["重装前缀 + 拼接 tail"]
    Prefix -->|否| StepCheck
    Reassemble --> StepCheck{"可选 max_steps 撞线?"}
    StepCheck -->|是| SoftLand["软着陆: 保留 tools[] + tool_choice=none 总结收尾"]
    StepCheck -->|否| Stream["流式调用 LLM + RoundStreamApplier -> PartPatch"]
    Stream --> Tools{"模型返回工具调用?"}
    Tools -->|否 / concludes_turn| StopCheck{"仍有 Steer / 必达回执 / TurnStopping?"}
    StopCheck -->|是| LoopTop
    StopCheck -->|否| Commit["终态落库 + TurnAfter + TurnCommitted + 排空 Inbox / 续跑 Goal"]
    Tools -->|是| Exec["工具执行 (入口校验 -> 权限审批 -> 沙箱/调用 -> L1 Spill)"]
    Exec --> Guard["DoomLoop 熔断检查 + 步间压缩/遮蔽 (before_next_step)"]
    Guard -->|继续| LoopTop
    Guard -->|熔断| Commit
    SoftLand --> Commit
```

### 关键不变量
1. **默认无硬步数锁 + 软着陆保缓存**：`max_steps` 默认 `None`；显式指定上限撞线时保留 `tools[]` 定义并经协议级 `tool_choice: none` 禁调工具，双核统一返回 `steps = limit`。
2. **平时 Append-Only**：只要 `prefixRevision` 未变且未触发步内压缩/改写，历史消息列表严格只追加，最大化 KV-Cache 命中率。
3. **两阶段 Steer 插话**：中途用户补充输入先 `peek_steers` → 切段提交当前段（`finish_segment`）→ 写入新用户消息 → 成功后 `confirm_steers`，避免中途崩溃丢消息。

---

## 3. 关键接口、钩子与核心参数

| 维度 | Rust 核（正式无头核） | JVM 核（先锋无头核） |
|---|---|---|
| **循环驱动与端口** | `AgentLoop<P>` / `AgentPorts`（[loop_runner.rs](../../core-rs/crates/mio-agent/src/loop_runner.rs) · [ports.rs](../../core-rs/crates/mio-agent/src/ports.rs)） | `AgentLoop<I>` / `AgentPorts<I>`（[AgentLoop.kt](../../core/agent/src/main/java/com/mine/mio/core/agent/AgentLoop.kt) · [AgentPorts.kt](../../core/agent/src/main/java/com/mine/mio/core/agent/AgentPorts.kt)） |
| **Harness 形态** | 直接装配核心逻辑 + 扁平 `AgentHookBus` 4 路固定钩子（`StallActivityHook`、`UnifiedSignalBridge`、`PluginHookDispatcher`、`WorkspaceHookRunner`）（[hooks.rs](../../core-rs/crates/mio-agent/src/hooks.rs) · [mio-kernel/src/lib.rs](../../core-rs/crates/mio-kernel/src/lib.rs)） | 声明式 `HarnessContext`（LIFO 作用域树）+ `HarnessServiceRegistry`（拓扑就绪）+ `HarnessEventBus`（emit/serial/waterfall）+ `TurnPipelineRegistry`（5 作用域）+ 11 个内置 `HarnessPlugin`（[HarnessContext.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/harness/HarnessContext.kt) · [BuiltinHarnessPlugins.kt](../../core/assembly/src/main/java/com/mine/mio/core/assembly/BuiltinHarnessPlugins.kt)） |
| **并发调度与内存边界** | 每会话独立 Tokio `SessionActor`（`mpsc(64)`，空闲 TTL `600s`，内存终态 Run 上限 `256`）（[actor.rs](../../core-rs/crates/mio-kernel/src/actor.rs)） | 中央锁 `AgentKernel` + 7 态 `SessionSlot` FSM + 7 态 `TurnMachine`（`AgentKernelOps`/`FileKernelStore` 终态上限 `500`）（[AgentKernel.kt](../../core/kernel/src/main/java/com/mine/mio/core/kernel/AgentKernel.kt) · [AgentKernelOps.kt](../../core/kernel/src/main/java/com/mine/mio/core/kernel/AgentKernelOps.kt)） |
| **工具批处理与超时** | 按显式 `ToolExecutionMode`（`AUTO`/`PARALLEL`/`EXCLUSIVE`）驱动批调度：仅 `ToolAccess::Read && effective_execution_mode() == Parallel` 的连续只读工具按 `Semaphore(6)` 并发并保原序回写，写/审批/外部工具及声明 `EXCLUSIVE` 的有状态/阻塞只读工具（`context_manage`/`search_tools`/`skill`/`read_tool_output`/`ask_user_question`/`browser_screenshot`/`browser_wait`/`device_wait_for`，保持 `Read` 权限以兼容 `PLAN`/`GUARDED`）作串行屏障，`/api/v1/tools/catalog` 如实透传 `executionMode`；零工具名硬编码黑名单 + 开放工具白名单门 + 外层超时（默认 `120s`、长等待工具 `330s`、豁免 `agent_run`）（[tools.rs](../../core-rs/crates/mio-model/src/tools.rs) · [registry.rs](../../core-rs/crates/mio-tools/src/registry.rs) · [runner/tool_exec.rs](../../core-rs/crates/mio-kernel/src/runner/tool_exec.rs)） | 连续 `effectiveExecutionMode() == PARALLEL` 的只读工具并发（`Semaphore(6)`），写工具及显式声明 `ToolExecutionMode.EXCLUSIVE` 的有状态/阻塞只读工具（`context_manage`/`search_tools`/`skill`/`read_tool_output`/`ask_user_question`/`browser_screenshot`/`browser_wait`）作串行屏障；全局单工具超时 `120_000 ms`（[Tool.kt](../../core/model/src/main/java/com/mine/mio/core/model/Tool.kt) · [ToolBatch.kt](../../core/agent/src/main/java/com/mine/mio/core/agent/runtime/ToolBatch.kt) · [ToolDispatcherImpl.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/ToolDispatcherImpl.kt)） |
| **死循环熔断（DoomLoop）** | 批后 `DoomLoopDetector`：滑窗 `8`，FNV-1a 哈希含 `(name, args, is_error, output[..256])`，连续 `3` 次同批或 `2` 周期 `A↔B` 震荡 → 第 1 次 `Nudge`，第 2 次终止 `DoomLoopTripped`（[doom_loop.rs](../../core-rs/crates/mio-agent/src/doom_loop.rs)） | 工具前 `DoomLoopGuardHook`（priority 20）：单工具连续同参计数 `3` 软提醒 / `5` 强提醒 / `8` `Deny` 单次调用，不终止循环；不检输出与 `A↔B` 震荡（[DoomLoopGuardHook.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/tool/DoomLoopGuardHook.kt)） |
| **会话收件箱（Inbox）** | 内存 `VecDeque`，硬上限 `64`（重启不持久）（[inbox.rs](../../core-rs/crates/mio-agent/src/inbox.rs)） | 双轨 `nextStep`/`nextTurn`，落盘 `FileKernelStore` + 幂等 `q_<id>` 行 + 崩溃恢复 + 硬上限 `64`（[SessionInbox.kt](../../core/agent/src/main/java/com/mine/mio/core/agent/SessionInbox.kt)） |
| **错误恢复与重试链** | 内置瞬时错误重试（`5` 次、`1s..30s` 退避 + 抖动 + `180s` 活性超时）+ 响应式图片卸载（`is_image_error` → `offload_images_from_messages`）与上下文溢出恢复（`is_context_overflow_error` → 强制遮蔽/安全边界裁剪 + 同模型 KV 复用内联压缩 `compress_inline_with_prefix` 重试一次并冻结前缀）（[retry.rs](../../core-rs/crates/mio-llm/src/retry.rs) · [runner/stream.rs](../../core-rs/crates/mio-kernel/src/runner/stream.rs) · [runner/target.rs](../../core-rs/crates/mio-kernel/src/runner/target.rs)） | 可插拔错误钩子链：`OverflowRecoveryHook(800)` → `ImageOffloadRecoveryHook(820)` → `DefaultLlmRetryHook(900)`（同 5 次/`1s..30s`）（[ChatAgentPorts.kt](../../core/agent/src/main/java/com/mine/mio/core/agent/runtime/ChatAgentPorts.kt)） |
| **流式增量节流** | `RoundStreamApplier` → `PartPatch`（单调 `base_rev`/`rev`），统计节流 `150 ms`（[stream_applier.rs](../../core-rs/crates/mio-agent/src/stream_applier.rs)） | `RoundStreamApplier` + `LivePartBuffer` → `PartDelta`，统计节流 `150 ms`，含 Gemini Grounding `50 ms` 节流（[RoundStreamApplier.kt](../../core/agent/src/main/java/com/mine/mio/core/agent/runtime/RoundStreamApplier.kt)） |

---

## 4. 双核现态关键差异（真相核对）

| 能力项 | Rust 核现态 | JVM 核现态 |
|---|---|---|
| **钩子事件覆盖** | 枚举声明 28 个事件，当前 14 个实际触发；`StepBefore`/`RequestBefore` 仅通知不可拦截；已对 `ToolBefore`（`Block`/串联 `Modify` 参数）、`TurnBefore`（`Block`/`Modify` `promptAdditions` 动态尾部注入）与 `TurnAfter`（`Modify` `append`/`replace` 改写回复）支持拦截与改写（[runner/mod.rs](../../core-rs/crates/mio-kernel/src/runner/mod.rs) · [runner/tool_exec.rs](../../core-rs/crates/mio-kernel/src/runner/tool_exec.rs)） | 29 个钩子事件全接线；支持 `ShortCircuit`、`TurnStopping`（最多 3 次续跑）与拦截改写 |
| **步间压缩与模型热切** | 步间 `before_next_step` 同时执行 L2 批量遮蔽（`batch_mask_tool_messages`）与达 `compressTriggerPercent` 时的 L3 同模型 KV 复用内联压缩（`compress_inline_with_prefix`，带按会话熔断器）（[runner/ports.rs](../../core-rs/crates/mio-kernel/src/runner/ports.rs) · [runner/target.rs](../../core-rs/crates/mio-kernel/src/runner/target.rs)）；回合内固定初始模型 | 每步重解析模型/配置，支持模型切换预压缩与步间 L3 摘要（[StepCompactionPolicy.kt](../../core/agent/src/main/java/com/mine/mio/core/agent/runtime/StepCompactionPolicy.kt)） |
| **Claude `pause_turn` 与服务端斜杠命令** | 原生支持 `pause_turn` 续跑（保留 `server_tool_use`/`web_search_tool_result` 块并设连续 `8` 次硬上限防死循环）；无服务端斜杠命令 | 无 `pause_turn` 标志；完整实现 7 个内置斜杠命令（[BuiltinSlashCommands.kt](../../core/runtime/src/main/java/com/mine/mio/core/runtime/BuiltinSlashCommands.kt)），但 `SlashCommandTurnHook` 尚未接入无头 `/send` 管线 |
| **步边界落盘与中断工具标记** | 写 `RunCheckpoint`；Steer 切段按正确 `started_at_ms` 落盘并重置新段 `rev = 0`；取消/出错时按 `current_reply_id` 落盘半成品且自动将运行中工具卡置 `running=false`（[runner/tool_exec.rs](../../core-rs/crates/mio-kernel/src/runner/tool_exec.rs) · [runner/ports.rs](../../core-rs/crates/mio-kernel/src/runner/ports.rs)） | 每批工具后增量落盘部件，取消前统一标记中断工具（[PartFlow.kt](../../core/agent/src/main/java/com/mine/mio/core/agent/runtime/PartFlow.kt)） |
| **工作区 `.mio/hooks.json` 集成** | 每次事件实时读取并验 SHA-256，沙箱与非沙箱分支均注入 `MIO_HOOK_*` 环境变量，`deny_on_error` 严格拦截非 0 退出码，仅支持 `Block` 裁决（[workspace_hooks.rs](../../core-rs/crates/mio-kernel/src/workspace_hooks.rs)） | 回合级挂载 `HookScope.Run(runId)`，支持 15 个事件、stdin JSON 与丰富修改裁决（[WorkspaceHookAdapters.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/workspace/WorkspaceHookAdapters.kt)） |
