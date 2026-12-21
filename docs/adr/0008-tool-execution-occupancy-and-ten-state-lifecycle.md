# ADR-0008: 工具前后台占用语义、十态生命周期与流式入参可观测契约

- **状态**：Accepted
- **日期**：2026-12-21

## 背景

在多工具连续调用场景中，早期实现只区分粗粒度的 `running: bool` 与简单异步执行，暴露出三类根因缺陷：

1. **流式入参黑盒**：模型在生成长工具入参（如 `workenv_write`、`workenv_apply_patch`、长命令）期间，客户端在整段流结束前无法看到已输出参数；一旦网络中断或报错，半截入参直接蒸发无法排查。
2. **前后台占用语义混淆**：部分工具并发争抢同一物理独占资源（如宿主机浏览器标签页、设备屏幕、工作区写盘），导致互相覆盖、反复超时甚至进程崩溃；另一方面，长耗时命令或子代理若无明确后台托管契约，会阻塞整轮推理或丢失完成回执。
3. **终态语义缺失**：仅靠 `running: false` 无法区分“正常成功”“执行失败”“外层超时”“用户取消”“权限拒绝”与“传输断流中断”，导致用户无法判断工具到底跑了没、改没改盘。

## 决策

1. **三档运行占用模型（`ToolOccupancy`）与 5 类资源锁（`ToolResourceLock`）**：
   - `ForegroundParallel`：短平快纯只读工具，占用当前回合但允许同批次内并行执行（`Semaphore(6)`）。
   - `ForegroundExclusive`：写盘、审批交互、配置/上下文变更或独占宿主机 UI 的工具，强制触发全批次串行栅栏，绝不与同批次其他工具并发执行；并在元数据上声明互斥资源槽（`WorkspaceWrite` / `Browser` / `Device` / `SessionConfig` / `None`）。
   - `BackgroundCapable`：支持转后台异步托管的长耗时工具（如 `workenv_shell(background=true)`、`agent_spawn(background=true)`、异步创作/作业工具），交回句柄后立即释放前台占用，终态经 `SessionInbox.bg_receipts` 回执总线按安全窗口回填主会话。
2. **十态完整生命周期状态机（`ToolCallStatus`）**：
   - 活跃四态：`STREAMING_ARGS` → `AWAITING_APPROVAL` → `RUNNING` → `BACKGROUNDED`。
   - 终态六态：`SUCCEEDED` / `FAILED` / `TIMED_OUT` / `CANCELLED` / `DENIED` / `INTERRUPTED`。
   - 旧数据省略 `status` 字段时按 `running ? RUNNING : SUCCEEDED` 向后兼容推导。
3. **5 协议流式入参增量与断流留痕**：
   - LLM 5 大线协议统一将工具入参片段经 `PartPatch::AppendToolArguments`（节流窗口）实时推送至前端，保证“模型一旦开始吐参数即可展开观测”。
   - 流式传输或进程中途异常中断时，将未落完的 `STREAMING_ARGS` / `RUNNING` 工具卡显式固化为 `INTERRUPTED` 并保留已收到的半截 `arguments`，严禁静默丢弃。
4. **声明式元数据单源**：
   - 所有 97 件内置工具的分组、渐进暴露层级（`Entry` / `Core` / `Deferred`）、超时档位、写变更标记、失效域、占用档位与资源锁统一收口于 `core-rs/crates/mio-tools/src/descriptors.rs`。

## 后果与强约束

- 完整行为规范与全部 97 件内置工具目录沉淀于 [docs/tools/README.md](../tools/README.md) 与 [docs/tools/execution-semantics.md](../tools/execution-semantics.md)。
- 双端 UI 卡片（Android 与 Desktop）必须完整映射全部 10 种状态及流式展开能力（详见 [docs/tools/external-and-ui.md](../tools/external-and-ui.md)）。
- 外部工具十态接线（`ext_tools.rs` 审批前发 `AWAITING_APPROVAL`、放行后发 `RUNNING` 及拒批精确落 `DENIED`）已闭环并由 `plugin_bridges_and_tools_e2e` 回归锁死；剩余元数据名漂移（`descriptors.rs` 中 `"comfy_generate"` / `"agent_cancel"`）保留在后续清理范围。
