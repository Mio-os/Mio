# 踩坑与同类防呆手册（Pitfalls & Failure Patterns）

> **状态**：CANONICAL · **最后核对**：2026-12-17 · **覆盖范围**：全仓（Rust / JVM / Android / Desktop）

本手册按**错因家族**归档 Mio 真实踩过的缺陷及同源变体，是 [标准开发与质量工程手册](engineering-standards.md) 的活体防呆账本。

> [!IMPORTANT]
> **默认自动登记铁律（严禁反问用户）**：
> 1. 凡在开发、排查或复核中抓到真实 Bug 或编码坏模式，**一律默认自动闭环**：修根因 → 扫全仓同类 → 补反例测试/门禁 → **自动合并登记进本手册对应分类**，严禁停下来询问用户“要不要登记 / 要不要加门禁”。
> 2. **反膨胀纪律**：按错因家族合并记录，不写重复流水账；已完全升级为编译期硬约束或自动门禁的条目只留精简索引与锚点，保证开工前 30 秒可扫完目标分类。

---

## 1. 外部 LLM 协议隐性规矩

- **软着陆删空 `tools` 致 Claude HTTP 400 且击穿 KV-Cache**
  - **同类变体**：任何回合中途动态删减/重排 `tools` 定义、修改前缀系统提示、双核步数返回口径不一致（Rust `limit + 1` vs JVM `limit`）。
  - **硬禁令**：禁止调工具时**必须保留原 `tools` 列表不变**，改用协议级 `tool_choice` 禁调（Claude `{"type":"none"}`、OpenAI `"none"`、Gemini `toolConfig.functionCallingConfig.mode = "NONE"`）；双核软着陆统一返回 `steps = limit`。
  - **机械锁点**：[mio-llm/src/lib.rs](../../core-rs/crates/mio-llm/src/lib.rs) · [SoftLandingToolChoiceTest.kt](../../core/network/src/test/java/com/mine/mio/core/network/chat/SoftLandingToolChoiceTest.kt) · [loop_runner.rs](../../core-rs/crates/mio-agent/src/loop_runner.rs)

- **通用提供商聊天 `path` 劫持非聊天端点 + 版本段（`/api/v3`）重复拼 `/v1` 与视频多协议分叉**
  - **同类变体**：通用 OpenAI/Responses/Claude/Google 提供商携带 `/chat/completions`、`/responses`、`/messages`、`/models` 并挂载生图/嵌入/精排/语音模型时被聊天 `path` 劫持返回 400/502；仅硬编码 `/v1`/`/v2` 判断版本段致 `/api/v3` 误拼成 `/api/v3/v1/...`；视频生成未按 `VideoProtocol` 分发致火山 Seedance 与阿里云通义视频全部误打 `/videos/generations` 报 404 且 `UNKNOWN` 状态未判终态失败。
  - **硬禁令**：所有非聊天端点 URL 统一收口 `resolve_service_api_url`（自动忽略默认聊天路径、按 `^v\d+(?:alpha|beta)?$` 识别路径版本段绝不重复拼 `/v1`）；视频提交与轮询一律经 `multimodal_video.rs` 按协议分发（Seedance `/contents/generations/tasks`、HappyHorse `/api/v1/services/aigc/video-generation/video-synthesis` + `X-DashScope-Async: enable` + `/tasks/{id}` 并将 `UNKNOWN` 映射终态失败）。
  - **机械锁点**：[util.rs](../../core-rs/crates/mio-llm/src/util.rs) · [multimodal.rs](../../core-rs/crates/mio-llm/src/multimodal.rs) · [multimodal_video.rs](../../core-rs/crates/mio-llm/src/multimodal_video.rs) · [creation_workers.rs](../../core-rs/crates/mio-kernel/src/creation_workers.rs)

---

## 2. LLM 脏入参四件套（省略 / `null` / `0` 与空串 / 未知幻觉字段）

- **可选数字传 `0` 被 `.clamp(1, N)` 强夹为 `1`（`tail_chars = 0` 变只读末尾 1 字符）**
  - **同类变体**：模型把“不启用该可选项”填成 `0`、负数或 `""`，而非省略字段；同构解析散落多处只修 1 处漏 5 处。
  - **硬禁令**：禁止各工具手写 `arg_usize(...).map(|v| v.clamp(1, ...))`；统一调用唯一解析原语 `opt_positive_usize()`（`<= 0` 一律视为 `None`）。
  - **机械锁点**：[registry.rs](../../core-rs/crates/mio-tools/src/registry.rs) · [tool_spills.rs](../../core-rs/crates/mio-kernel/src/tool_spills.rs) · [ToolOutputSpillStore.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/ToolOutputSpillStore.kt)

- **强类型入参结构体漏 `deny_unknown_fields` 或把可选字段写成非 `Option` 拒掉显式 `null`**
  - **同类变体**：模型在严格 JSON Schema 下给可选字段显式传 `null`（如 `"reveal": null`），或编造 `timeout`/`headless` 等幻觉字段被静默忽略成假参数。
  - **硬禁令**：工具入参结构体必加 `#[serde(deny_unknown_fields)]`，所有可选字段必须用 `Option<T>`，解析失败须返回带合法参数列表的可执行提示，并必过「LLM 脏入参四件套」测试。
  - **机械锁点**：[shell_tools.rs](../../core-rs/crates/mio-tools/src/shell_tools.rs) · [browser_tools.rs](../../core-rs/crates/mio-tools/src/browser_tools.rs) · [agent_tools.rs](../../core-rs/crates/mio-kernel/src/agent_tools.rs) · [tool_dirty_args_contract.rs](../../core-rs/crates/mio-kernel/tests/tool_dirty_args_contract.rs)

---

## 3. 跨端 / 双核状态、Schema 与流式防死等

- **JVM 清空绑定写 `{"presetId": null}` 拖死严格解码 + 旧库 `NOT NULL` 列约束漂移**
  - **同类变体**：跨核共享 SQLite 任意可空列/默认值不一致（如 `agent_config.baseline_json`）、新增配置字段漏加默认值。
  - **硬禁令**：Rust 读 `agent_config` 必剥离 `Value::Null`；任何 Schema 变更必写幂等无损迁移并同步更新黄金列契约。
  - **机械锁点**：[sqlite_columns_golden.json](../specs/sqlite_columns_golden.json) · [schema_golden_and_pbt.rs](../../core-rs/crates/mio-db/tests/schema_golden_and_pbt.rs) · [DualCoreSqlitePingPongTest.kt](../../core/database/src/jvmTest/kotlin/com/mine/mio/core/database/DualCoreSqlitePingPongTest.kt)

- **跨核共享 SQLite 隐式格式分歧与空聚合 `NULL` 崩溃**
  - **同类变体**：JVM 写 `mcp_app`/`hook` 省略 `"type"` 键而 Rust 带 `"type"` 键导致互读崩盘或丢片；Rust 写入 `run_terminal.state = "DOOM_LOOP_TRIPPED"` 令 JVM `enumValueOf<RunState>` + `checkNotNull` 永久阻断启动；`SELECT MIN(...), MAX(...) FROM message WHERE slot_id = ?` 对空槽位恒返 1 行 `(NULL, NULL)` 导致 `.optional()` 失效报 `InvalidColumnType`；`sessions_db` 漏选 `workspace_cwd`/`workspace_binding_id` 列；`FileWindowedTextSource.open` 传枚举 `.name`（`"Utf16Le"`）而非 `.displayName`（`"UTF-16 LE"`）致 `fromName` 静默退化为 UTF-8 乱码。
  - **硬禁令**：`mcp_app`/`hook` 统一落盘无 `"type"` 扁平 JSON、读取双端同时兼容带/不带 `"type"` 且单行损坏降级不崩；`run_terminal.state` 严格落入 JVM `RunState` 契约并由 `parseRunRecord` 兼容映射；SQLite 聚合查询结果必须读作 `Option<T>`；`TextEncoding.fromName` 同时兼容展示名与枚举名。
  - **机械锁点**：[mio-db/src/lib.rs](../../core-rs/crates/mio-db/src/lib.rs) · [MessagePartTypeContractTest.kt](../../core/repository/src/test/java/com/mine/mio/core/repository/MessagePartTypeContractTest.kt) · [FileKernelStoreTest.kt](../../core/kernel/src/test/java/com/mine/mio/core/kernel/FileKernelStoreTest.kt) · [TextCodecTest.kt](../../core/model/src/test/java/com/mine/mio/core/model/text/TextCodecTest.kt)

- **同类型位置字符串参数写反 + 空对象 `{}` 假阳性跳过握手**
  - **同类变体**：`finish_video_download(base_url, api_key)` 等连续多 `&str` 实参顺序颠倒致同源 Bearer 校验永失配；可选探测端点返回空 `{}` 被 `is_object()` 误判为有效能力响应而跳过 MCP `initialize` 握手。
  - **硬禁令**：超过 2 个同类型字符串参数优先收口为具名结构体；探测响应必须校验非空必填语义字段（绝不仅凭 `is_object()` 放行）。
  - **机械锁点**：[creation_video_worker.rs](../../core-rs/crates/mio-kernel/src/creation_video_worker.rs) · [mcp.rs](../../core-rs/crates/mio-tools/src/mcp.rs)

- **Android `ViewModel` 裸 `combine(...)` 遇 501/404/403 永久卡死冷白骨架屏**
  - **同类变体**：`RemoteCachedFlow` 吞错停在 `Unloaded`、列表顺手拉头像遇 403 拖垮整表、多条辅助 Repository 流串联 `combine` 任意 1 条无首帧。
  - **硬禁令**：`loaded = false` 页面的每条辅助 Repository 流必须自带 `.onStart` / `.catch` / resilient 兜底；禁止无 `.onFailure` 的 `runCatching.onSuccess` 与空 `catch {}`。
  - **机械锁点**：[hygiene_gate.py](../../tools/hygiene_gate.py)（`H1`/`H2`/`H4`）· [RustServerWireContractTest.kt](../../core/remote/src/test/java/com/mine/mio/core/remote/RustServerWireContractTest.kt)

- **Rust `regenerate` 用户消息仅截断提示词未删 SQLite 下游行致底部冒出重复气泡 + 历史中段分支破坏 Agent 因果 + 前端未同步单轨语义与失败回合缺重试入口**
  - **同类变体**：`kernel_sessions::regenerate` 对用户消息仅传 `truncate_after_message_id` 而漏调 `reset_after` 删旧回复，导致 1 轮对话重试后出现第 3 条消息；历史轮次派生 `is_selected = 0` 分支行既滞留废稿/孤儿 Blob、又让多轮工具/磁盘改动/子代理上下文失配；在 Actor 并发忙校验前就先删库导致拒跑后数据丢损；前端在单轨收口后仍对纯开场白暴露「重新生成」（桌面端丢弃 `runId: null` 致永久转圈卡死）、对中段重试无二次确认就删光下文且乐观态不截断下游/不清理磁盘 SWR 镜像；桌面端在 HTTP 500 耗尽自动重试后流式气泡消失且 `UserMessageBubble` 缺「重新生成」、顶部错误横幅仅有「关闭提示」致用户无法不重复发消息直接重试（同时若未用 `bannerErrorRetry: { sessionId, error }` 隔离回合失败与其他运维报错，切模型/改名/预检拒收/断连/纯开场白/尾部摘要/`optimistic-*` 易误挂假重试入口）；桌面 SSE 客户端读取心跳 `seq: 0` 把 `Last-Event-ID` 覆写清零；Rust `SearchUpdate` 仅发 `{provider, status, queries, sources}` 缺 Kotlin `NativeSearchReport` 必填 `channel`/`used`/`citations` 致 Android 反序列化崩坏、桌面丢字段。
  - **硬禁令**：单轨 Agent 语义全端统一——仅首条 `User` 消息前允许开场白切换（前端纯开场白隐藏「重新生成」、发首条消息瞬间收口切换器并锁死）；用户与助手气泡均支持单轨「重新生成」（未回复尾部用户消息常显操作栏 `opacity-100` 且免弹窗直出，中段重试必弹危险确认框，纯附件用户消息亦须展示），顶部 `role="alert"` 横幅仅在 `bannerErrorRetry` 与当前会话及 `bannerError` 严格匹配、已连接空闲且尾部存在非乐观非摘要可重生成消息时展示「重试」，并在切会话/新建/删消息/清错/新回合启动/非失败终态与任意运维报错覆写时清零；乐观态立即截断下游并清零 `newerCount`/SWR 尾页镜像，服务端拒收（`runId == null`）或异常必须原子回滚并保留可重试错误横幅；SSE 客户端严禁拿 `heartbeat` 帧覆写 `Last-Event-ID`；Rust `SearchUpdate` 同步吐 canonical `channel`/`used`/`running`/`citations` 且 Kotlin/Desktop 双端容忍新旧双格式。
  - **机械锁点**：[single_track_timeline_test.rs](../../core-rs/crates/mio-db/tests/single_track_timeline_test.rs) · [sync_invalidation_and_protocol_e2e.rs](../../core-rs/crates/mio-server/tests/sync_invalidation_and_protocol_e2e.rs) · [SingleTrackTimelineUiTest.kt](../../feature/chat/src/test/java/com/mine/mio/feature/chat/message/SingleTrackTimelineUiTest.kt) · [NativeSearchReportSerializerTest.kt](../../core/model/src/test/java/com/mine/mio/core/model/NativeSearchReportSerializerTest.kt) · [singleTrackAndParity.test.tsx](../../desktop/tests/singleTrackAndParity.test.tsx) · [failedTurnRetry.test.tsx](../../desktop/tests/failedTurnRetry.test.tsx)

- **将“缺省上下文窗口”误写成“硬编码上限” + 步间压缩硬编码比例忽略用户动态配置**
  - **同类变体**：用 `min(model_window, 162_000)` 暗中截断用户已配置的 `200K`/`1M` 模型窗口致 121K 误触发摘要且进度环失真；`ToolLoopCompactor` 硬编码 `TRIGGER_RATIO = 0.8` 无视用户设置的 `compressTriggerPercent` 与 `0` 关闭开关。
  - **硬禁令**：`162K` 仅作模型未手填窗口（`<= 0`）时的默认值（`defaultContextWindowTokens`），手填真实窗口后一律原样动态生效，**严禁任何层写 `min(window, cap)` 硬编码截断**；预压缩（默认 `50%`）与触顶硬压缩（默认 `75%`）在回合前与步间均须读取动态配置且尊重 `0` 关闭。
  - **机械锁点**：[contracts.json](../specs/contracts.json) · [check_docs_and_contracts.py](../../tools/check_docs_and_contracts.py) · [mio-prompt/src/lib.rs](../../core-rs/crates/mio-prompt/src/lib.rs) · [CompressionPlannerTest.kt](../../core/domain/src/test/java/com/mine/mio/core/domain/task/CompressionPlannerTest.kt) · [ToolLoopBudgetTest.kt](../../core/domain/src/test/java/com/mine/mio/core/domain/toolloop/ToolLoopBudgetTest.kt)

---

## 4. 资源生命周期、并发槽位与共享单例误关

- **先占并发槽 / Worktree，中间 `?` 提前返回导致槽位永久泄漏**
  - **同类变体**：任何“先登记运行态 → 中途异步调用可能 `Err` → 尾部释放”的手工成对逻辑（子代理并发槽、Worktree 租约、自动化活跃锁）。
  - **硬禁令**：禁止靠人手在每个 `Err` 分支记着调 `rollback`；一律使用 Rust RAII Guard（`Drop` 自动回滚，成功移交后显式 `.disarm()`），让编译器保证永不泄漏。
  - **机械锁点**：[subagent.rs](../../core-rs/crates/mio-kernel/src/subagent.rs) · [kernel_subagent_ops.rs](../../core-rs/crates/mio-kernel/src/kernel_subagent_ops.rs)

- **删除活跃会话未同步排空在飞回合任务致 SQLite FK 报错、幽灵 Sidecar 重建与子代理回执复活幽灵 Actor**
  - **同类变体**：`delete_sessions_clean`/`teardown_session_runtime` 仅发异步取消便立刻 `db.delete_sessions` 与清理 6 类 Sidecar，令挂在工具审批（`check_and_approve`）的回合醒来把取消误判为普通拒绝继续写 `tool/result`，随后 `persist_partial_if_any` 触发 `FOREIGN KEY constraint failed`；已入队的 `JsonlSessionLog::append_async` 阻塞任务或 `attach_hook_observer` 对 `HookEvent::SessionDeleted`/`SubagentEnd` 记 `hook/run` 轨迹在删后重建 `session_logs/{sid}.jsonl`；删除带活跃 `require_result=true` 子代理的父会话时，子代理取消收尾调 `deliver_subagent_receipt` 未验父会话存在即调 `ensure_session_actor` 复活幽灵父 Actor。
  - **硬禁令**：`SessionCommand::Shutdown { discard_partial, reply }` 必须同步停目标、置 `discard_on_cancel`、取消活跃令牌、关闭 `rx` 并交回 `JoinHandle`，由 `delete_sessions_clean` 经有界超时 + `abort().await` 兜底排空全部父/子回合后才删库与清 6 类 Sidecar（非删除 `/stop` 保持半成品落盘并将未完成工具置 `running=false`）；`discard_on_cancel=true` 跳过 `persist_partial_if_any` / `turn/end` / checkpoint `mark_terminal` / `memory_extractor`，`persist_partial_if_any` 入口做 `get_session(&sid)?.is_none()` DB 纵深防线；审批/提问等待以 RAII `Drop` 守卫自动撤卡并在 `tool_exec`/`ext_tools` 立即验 `cancel.is_cancelled()`；`JsonlSessionLog::append_async` 用会话代际号防删后重建，`attach_hook_observer` 对 `SessionDeleted` 与删除中会话禁写 `session_logs`；`deliver_subagent_receipt` 与子代理 `monitor` 经 `deleting_sessions` RAII 守卫 + DB 存在性双重校验后方可获取 Actor。
  - **机械锁点**：[actor.rs](../../core-rs/crates/mio-kernel/src/actor.rs) · [session_cleanup.rs](../../core-rs/crates/mio-kernel/src/session_cleanup.rs) · [tool_exec.rs](../../core-rs/crates/mio-kernel/src/runner/tool_exec.rs) · [plugin_bridge.rs](../../core-rs/crates/mio-kernel/src/plugin_bridge.rs) · [kernel_subagent_ops.rs](../../core-rs/crates/mio-kernel/src/kernel_subagent_ops.rs) · [jsonl_log.rs](../../core-rs/crates/mio-session/src/jsonl_log.rs) · [session_delete_drain_e2e.rs](../../core-rs/crates/mio-server/tests/session_delete_drain_e2e.rs)

- **取消回合中途未协作杀掉前台 Shell 子进程树（`workenv_shell` 变孤儿继续跑完）+ 外部 drop 漏收口与兄弟工具忽略 `CancellationToken`**
  - **同类变体**：`run_with_outer_timeout` 在 `cancel.cancelled()` 瞬间硬 drop 工具 Future 不留协作收尾窗口；`WorkEnvShellTool` 四轨（native / sandbox / container / privileged）未预检/透传 `ctx.cancel`；`ProcessManager` 前台等待无 RAII 强杀守卫，被取消或被外层超时 drop 时后台监控协程继续运行并在后台中心留「运行中」甚至最终翻成 `exit=0` 完成；`TokioChildHandle::kill` 仅杀外层壳（`powershell.exe`/`sh`）漏杀嵌套子孙进程；`teardown_session_runtime` 删除会话漏调 `ProcessManager::stop_all_for_session`；`invoke_plugin_with_tracking` 新建空 `CancellationToken`、`JobOutputTool` 等待循环与 `BrowserEvalTool`/`BrowserWaitTool` 忽视 `ctx.cancel`。
  - **硬禁令**：`run_with_outer_timeout` 在取消时必给 `3s` 有界协作收尾窗口再返回 `AgentLoopError::Cancelled`（绝不写入伪造工具结果或继续执行同批后续工具）；`WorkEnvShellTool` 四轨与 `ProcessManager` 入口必预检 `cancel.is_cancelled()` 零启动，前台等待用 RAII `ForegroundKillGuard`（仅正常退出或 `wait_seconds` 晋升后台时 `.disarm()`，取消或外部 drop 必整树强杀并先发射 `on_change` 再唤醒等待者，使 `Terminal(CANCELLED)` 抵达瞬间 `GET /background-jobs` 即刻落定 `cancelled`）；`TokioChildHandle::kill` 必做全树强杀（Windows `taskkill /PID <pid> /T /F` + `CREATE_NO_WINDOW`，Unix `process_group(0)` + `pkill`/`kill -9 -<pgid>`）并回收句柄；回合停止绝不误杀 `run_in_background=true` 与已晋升后台的健康作业，而 `DELETE /sessions/{id}` 必经 `teardown_session_runtime` 调 `stop_all_for_session` 清理目标会话全部残留进程；`invoke_plugin_with_tracking`、`JobOutputTool`、`BrowserEvalTool`/`BrowserWaitTool` 一律观察 `CancellationToken`。
  - **机械锁点**：[sandbox.rs](../../core-rs/crates/mio-tools/src/sandbox.rs) · [process.rs](../../core-rs/crates/mio-tools/src/process.rs) · [process_os.rs](../../core-rs/crates/mio-tools/src/process_os.rs) · [shell_tools.rs](../../core-rs/crates/mio-tools/src/shell_tools.rs) · [tool_exec.rs](../../core-rs/crates/mio-kernel/src/runner/tool_exec.rs) · [session_cleanup.rs](../../core-rs/crates/mio-kernel/src/session_cleanup.rs) · [process_cancel_contract.rs](../../core-rs/crates/mio-tools/tests/process_cancel_contract.rs) · [workenv_shell_cancel_e2e.rs](../../core-rs/crates/mio-server/tests/workenv_shell_cancel_e2e.rs)

- **单测 `@AfterAll` 误关全局共享单例（如 `RemoteHttpClient.defaultClient()` 线程池）拖死同 JVM 后续测试**
  - **同类变体**：测试清理时 `shutdown()` 共享连接池/Dispatcher/全局状态。
  - **硬禁令**：对共享 `OkHttpClient` 单例仅允许 `connectionPool.evictAll()`，严禁调用 `dispatcher.executorService.shutdown()`。
  - **机械锁点**：[RustServerWireContractTest.kt](../../core/remote/src/test/java/com/mine/mio/core/remote/RustServerWireContractTest.kt)

---

## 5. 门禁与构建脚本防“安慰剂化”

- **门禁注释写了拦截项但代码漏写 / 扫描目录漏 `platforms/` / 整文件搜关键词被绕过**
  - **同类变体**：只验“当前仓库跑通绿灯”，从未喂入“故意写坏的样本”验证门禁真能红灯拦截；增量缓存（`*.tsbuildinfo`）误入版本库；文件静默憋到 798 行撞硬墙才被迫拆分。
  - **硬禁令**：凡新增或修改 `tools/*.py` 门禁规则，**必须同步在 `tools/test_gates.py` 补正例（绿灯）+ 反例（必红）自测**；`pre-commit` 封禁 `*.tsbuildinfo` 并对超 85% 行数阈值的文件提前亮黄灯提醒。
  - **机械锁点**：[test_gates.py](../../tools/test_gates.py) · [pre_commit_check.py](../../tools/pre_commit_check.py) · [hygiene_gate.py](../../tools/hygiene_gate.py)

---

## 6. Windows / Android 平台物理差异

- **Windows 不可达本地端口 `connect` 默认等 ~2s（循环 50 次变 107s 假死）+ 丢弃子进程 `stderr`**
  - **同类变体**：不查 `child.try_wait()` 盲等已秒退子进程；访问 `127.0.0.1` 未加 `.no_proxy()` 被本机代理劫持；生产代码写 `.stderr(Stdio::null())` 吞掉崩溃日志。
  - **硬禁令**：本地探活必设墙上时钟总超时 + 短单次超时 + `.no_proxy()` + 每轮查 `try_wait()`；`core-rs/{crates,platforms}/` 生产代码禁止无 `// best-effort:` 的 `.stderr(Stdio::null())`。
  - **机械锁点**：[hygiene_gate.py](../../tools/hygiene_gate.py)（`H3`）· [cdp_browser.rs](../../core-rs/platforms/desktop/src/cdp_browser.rs) · [cdp_guard.rs](../../core-rs/platforms/desktop/src/cdp_guard.rs)

- **Windows `TerminateProcess` 后 `-wal/-shm` 句柄释放延迟触发 `SQLITE_IOERR_TRUNCATE (1546)` 与 `@TempDir` 删除失败**
  - **同类变体**：照搬 Linux “`kill` 完立即可开/可删 SQLite 文件”的假设；打便携包或 Android `.so` 误打入过期旧二进制或丢 16KB ELF 对齐。
  - **硬禁令**：Windows 测试停服后须 `destroyForcibly().waitFor()` + 等待句柄解锁 + 单连接 `wal_checkpoint(TRUNCATE)` 恢复；改 Rust 生产代码交付前必重编最新 `mio-server-rs` 与 16KB 对齐 Release `libmio_ffi.so`。
  - **机械锁点**：[DualCoreSqlitePingPongTest.kt](../../core/database/src/jvmTest/kotlin/com/mine/mio/core/database/DualCoreSqlitePingPongTest.kt) · [build-android-so.ps1](../../core-rs/scripts/build-android-so.ps1) · [build-portable.ps1](../../desktop/scripts/build-portable.ps1)

---

## 7. 跨宿主桥协议与工具暴露层防呆

- **跨宿主桥漏关键分发字段（`op: "act"`）+ 双世界割裂 + 截屏误挂外部交付卡**
  - **同类变体**：桥接 Mock 测试未断言完整协议头致真机 100% 静默丢包超时；公共工具壳绕过宿主原生隔离世界/`MotionEvent` 退化为不可信 JS 事件或撞 16KB `eval_js` 截断；`browser_open` 吞错降级掩盖 `load_failed`；只读截图工具误调 `ToolResult::with_deliverable` 把过程截图暴露为聊天底部交付文件卡；Android 误把 `std::env::temp_dir()`（`/data/local/tmp`）当可写缓存目录。
  - **硬禁令**：桥接协议组装收口单一纯函数（`buildAndroidActCommand`）并单测断言必带 `"op": "act"`；公共核通过 `BrowserBackend` 可选原生钩子直通宿主（严禁公共核写平台分支）；截图类工具优先复用宿主 `cacheDir`、**无论是否传 `save_path` 一律禁挂 `deliverable`**，仅通过 `with_model_images` 回填视觉模型。
  - **机械锁点**：[AndroidBrowserBridgeHelpers.kt](../../platform/android/rustcore/src/main/java/com/mine/mio/platform/rustcore/AndroidBrowserBridgeHelpers.kt) · [AndroidRustHostBridgeTest.kt](../../platform/android/rustcore/src/test/java/com/mine/mio/platform/rustcore/AndroidRustHostBridgeTest.kt) · [browser_and_workenv_contract.rs](../../core-rs/crates/mio-tools/tests/browser_and_workenv_contract.rs)

- **工作区检索/补丁工具 `.flatten()` 静默吞错谎报「未找到」+ 漏接跨 UID 特权桥**
  - **同类变体**：`workenv_files` 已接特权桥而 `workenv_grep`/`workenv_glob`/`workenv_apply_patch` 仍裸跑 `resolve_safe_path` + `std::fs`；`walker.build().flatten()` 把目录不存在或 `Permission denied` 静默吞成「未找到匹配内容」；Android FUSE/SELinux 下 Java `File.canWrite()` 返回 `true` 却拒建 `.tmp-*` 临时文件未捕获回退特权桥。
  - **硬禁令**：所有工作区文件/搜索/补丁工具统一走 `resolve_tool_path` + 非严格沙箱特权桥回退（严格沙箱严禁放行）；严禁遍历用 `.flatten()` 吞掉 `io::Error`，不可读/不存在必显式报错或附告警；JVM `PrivilegedFileOps.write` 本地写失败时在特权桥就绪下自动回退。
  - **机械锁点**：[search.rs](../../core-rs/crates/mio-tools/src/search.rs) · [patch_git.rs](../../core-rs/crates/mio-tools/src/patch_git.rs) · [PrivilegedFileBridge.kt](../../core/workenv/src/main/java/com/mine/mio/core/workenv/env/PrivilegedFileBridge.kt) · [browser_and_workenv_contract.rs](../../core-rs/crates/mio-tools/tests/browser_and_workenv_contract.rs)

---

## 8. 二进制体积膨胀与运行时无界内存池防呆

- **开了 `panic = "abort"` 仍残留 MB 级 `.eh_frame` + 子壳漏配 `[profile.release]` + 前端误打全量 Shiki 语法包**
  - **同类变体**：在 Android 可达代码（`core/*` / `platform/android/*` / `feature/*`）中调用 Java 11 新增 API `java.nio.file.Path.of(...)`（Android 仅 API 34+ 提供），在 Android 10–13 真机运行时触发 `NoSuchMethodError`（应统一改用 API 26+ 即有的 `Paths.get(...)`）；`core-rs` 设 `panic = "abort"` 但未给 Android Rust/C 工具链关 unwind tables（导致 `libmio_ffi.so` 白背 2.16 MB `.eh_frame`）；独立子 Crate（如 `desktop/src-tauri/Cargo.toml`）漏写 `[profile.release]` 退化为默认未 strip/未 LTO 构建；`@streamdown/code` 默认拉入 Shiki 全量 242 语言 + 65 主题 + 未使用 `shiki/wasm`（净增 ~6.8 MB）；功能迁至新引擎后遗留旧沙箱死代码与空挂依赖（如 `sandbox.rs` / `JsSandboxBackend` / 空 `Cargo.toml` 依赖）误导排查。
  - **硬禁令**：Android Release 构筑必须带 `-C force-unwind-tables=no` + C `-Oz -fno-asynchronous-unwind-tables -fno-unwind-tables` 并启用 `opt-level = "z"` + `lto = "fat"`；每个独立 Rust 发布入口均须显式配置 `[profile.release]`；前端高亮构建期必须经 `mioSlimShikiPlugin` 裁剪语言/主题并剔除未用 WASM；替换旧引擎时必须同批删除旧接口链与空依赖。
  - **机械锁点**：[core-rs/Cargo.toml](../../core-rs/Cargo.toml) · [build-android-so.ps1](../../core-rs/scripts/build-android-so.ps1) · [desktop/src-tauri/Cargo.toml](../../desktop/src-tauri/Cargo.toml) · [shikiSlim.test.ts](../../desktop/tests/shikiSlim.test.ts)

- **常驻 `HashMap` / Actor / Isolate / 向量查询只进不出、无空闲淘汰或全表进内存**
  - **同类变体**：`AgentKernel.runs` / `SubagentManager.snapshots` / `CreationService.tasks` / `CreationProfileStore.comfy_jobs` 只插不删；`SessionActor` 仅删会话才关、永不空闲卸载；`QuickJsPluginRuntime.isolates` 单隔离区虽有 64 MiB 堆限但无池上限与空闲 TTL；知识库向量搜索把全表 `(doc_id, text, embedding)` 整批读进内存再截断 Top-K；Android `onTrimMemory` 误把 `TRIM_MEMORY_RUNNING_LOW(10)` 当作大于 `TRIM_MEMORY_UI_HIDDEN(20)` 导致前台低内存永不收缩、退后台反常激进收缩。
  - **硬禁令**：凡长驻内存表/对象池必须自带**终态上限或 LRU + 空闲 TTL**（淘汰活跃项前须持锁核验 `strong_count` / `try_lock` 保证零竞态）；向量检索严禁全表物化文本与 `Vec<f32>`，一律走借用 BLOB 切片零分配流式 Top-K；Android `onTrimMemory` 必按 `RUNNING_LOW(10)/UI_HIDDEN(20)/BACKGROUND(40)` 轻度收缩、`RUNNING_CRITICAL(15)/MODERATE(60)/COMPLETE(80)` 激进收缩分级转发。
  - **机械锁点**：[actor.rs](../../core-rs/crates/mio-kernel/src/actor.rs) · [quickjs_engine.rs](../../core-rs/crates/mio-plugin/src/quickjs_engine.rs) · [subagent.rs](../../core-rs/crates/mio-kernel/src/subagent.rs) · [knowledge_db.rs](../../core-rs/crates/mio-knowledge/src/knowledge_db.rs) · [MioAppTrimMemoryTest.kt](../../app/src/test/java/com/mine/mio/MioAppTrimMemoryTest.kt)

---

## 9. 安全边界绕过、SSRF/凭据泄露与运行时状态机失配

- **出站 HTTP/WS 放任自动重定向与内网解析 + 误拦 TUN Fake-IP (`198.18/15`) + 第三方下载透传 Bearer Token + 密钥加密失败静默落明文 / 双核主密钥路径分叉**
  - **同类变体**：`web_grab` / 插件 `mio.http` / `mio.ws` 未校私网/回环/IMDS（含 IPv4-mapped IPv6 `::ffff:127.0.0.1` 与 DNS 解析结果）且开自动重定向致 302 跳内网（其中 `OkHttpPluginHttpClient` 曾漏传 `request.allowedDomains` 且沿用 OkHttp 默认自动跳转导致逐跳校验失效）；反过来若误把 RFC 2544 `198.18.0.0/15` 列入拦截网段，会误杀所有 Clash/Mihomo/Surge TUN Fake-IP 用户的公网访问；视频下载对第三方 CDN 链接无条件带 `provider.api_key`；JVM `ApiKeyCipher` / `KeystoreApiKeyCipher` 加密异常捕获后直接返回明文；桌面/服务端 JVM 将主密钥落 `no-backup/keys/provider-api.key`，而 Rust 仅查 `no-backup/api_key.key` 与 Windows DPAPI `no-backup/master.key.dpapi`，导致同目录 JVM ↔ Rust 互切时所有 `enc:v1:` 密文（Provider API Key / Vercel Key / Hanime Cookie / 媒体凭据）解码为空串；Web 登录限流表满 1024 条直接 `.clear()` 洗白已锁定攻击源；`memory_*` 工具接受未文档化 `scope_id` 跨工作区越权；ZIP 备份仅跑 `PRAGMA quick_check` 漏检索引损坏、`unfold_summary` 不校验部件类型删除普通消息、`VACUUM INTO` 写 `std::env::temp_dir()` 在 Android 报 `EACCES`。
  - **硬禁令**：所有出站抓取与插件网络禁自动重定向、逐跳复核域名白名单与解析 IP（IMDS/链路本地永久拦截，**严禁误拦 `198.18.0.0/15` TUN Fake-IP**）并跨源剥离 `Authorization`/`Cookie`；外部媒体下载仅同源带 Bearer；加密失败一律失败关闭抛错；桌面/服务端双核主密钥库须双向兼容读取（Rust `ApiKeyCipher` 优先兼容 `keys/provider-api.key` → `api_key.key` → `master.key.dpapi`，JVM `LocalSecretKeyVault` 兼容 `keys/provider-api.key` → `api_key.key` → Windows DPAPI `master.key.dpapi` 且跨核单测必验 `Provider.apiKey` 与 `tool_settings` 双向解密）；限流满槽优先淘汰未锁定项严禁 `.clear()`；`memory_*` 强制锁定 `ctx.workspace_id`；ZIP 恢复强制 `PRAGMA integrity_check` + 流式字节上限 + 禁符号链接 + 原子回滚日志；`unfold_summary` 必先核验存在 `type='summary'` 部件。
  - **机械锁点**：[ssrf.rs](../../core-rs/crates/mio-plugin/src/ssrf.rs) · [cipher.rs](../../core-rs/crates/mio-db/src/cipher.rs) · [ApiKeyCipher.kt](../../core/repository/src/main/java/com/mine/mio/core/repository/security/ApiKeyCipher.kt) · [RustKotlinCrossEngineDbTest.kt](../../server/src/test/java/com/mine/mio/server/RustKotlinCrossEngineDbTest.kt) · [PluginNetworkGuard.kt](../../core/plugin/src/main/java/com/mine/mio/core/plugin/PluginNetworkGuard.kt) · [WebGrabNet.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/local/webgrab/WebGrabNet.kt) · [backup_restore.rs](../../core-rs/crates/mio-session/src/backup_restore.rs) · [tool_dirty_args_contract.rs](../../core-rs/crates/mio-kernel/tests/tool_dirty_args_contract.rs)

- **权限/工具分发假闸门、对不可信历史求值宏与运行时状态机失配**
  - **同类变体**：Shell 记住前缀仅取首词放行 `;`/`|`/`$(...)` 与危险动词；审批回调信任调用方伪造 `remember_pattern`；`AlwaysAsk` 被 `SessionPermission.FULL` 提前放行或 `PLAN` 漏拦；`PromptBuilder` 对不可信 `chatHistory` 消息内容执行模板宏求值（OWASP LLM01）；工具分发与 `code_exec` 未校验当回合开放工具快照；非沙箱 `.mio/hooks.json` 漏注入 `MIO_HOOK_*` 且 `deny_on_error` 漏拦非 0 退出码；`PluginAgentHookBridge.syncNow()` 先全部 `unregister()` 再重新注册且 `TurnPipelineRegistry` 先 `removeIf` 后 `add`，导致热重载瞬间并发轮次读到空钩子表；Steer 切段后中断落盘错用旧 `spec.reply_id`、未关 `running=true` 工具卡、`take_segment_parts()` 后才读 `started_at_ms`；Claude `pause_turn` 丢弃 `server_tool_use`/`web_search_tool_result` 且无连停上限；SSE 心跳带 `.id("0")` 覆写客户端 `Last-Event-ID`；非 `Schedule` 源运行误清自动化活跃标；`MemoryPoolBuilder` 按 UTF-16 `.length` 而非 UTF-8 字节截断致 CJK 超 48 KiB 上限；子代理广播 `Lagged` 谎报 `COMPLETED`；`cancel_on_job_id` 大小写比对 `"RUNNING"` 永假；L2 遮蔽后仍沿用旧 `usage.prompt_tokens` 锚点误触 L3、历史旧图每轮滑窗逐出逐轮击穿 KV-Cache。
  - **硬禁令**：Shell 记住前缀必经 `safe_shell_remember_pattern` 失败关闭过滤；`AlwaysAsk` 校验必须位于 `FULL` 放行之前；宏引擎仅对受信任系统/预设槽位求值、严禁对 `chatHistory·*` 求值；工具执行与 `code_exec` 强制白名单门 + 外层超时 + 无人值守自动拒审；插件钩子热更新必须走「原地原子替换 + 先注新句柄后卸旧句柄」零空窗策略；SSE 心跳禁止携带 `.id(...)`；仅 `RunSource::Schedule` 可清理自动化活跃标；常驻记忆预算按 UTF-8 字节精准截断；Steer 中断必落 `current_reply_id` 并置 `running=false`；`pause_turn` 原样保块且连续上限 8 次；子代理 `Lagged` 必查检查点真终态；L2 遮蔽后扣减 `precompact_freed` 再判 L3；历史旧图采用滞回批量逐出（高水位 10 → 低水位 4）。
  - **机械锁点**：[shell_tools.rs](../../core-rs/crates/mio-tools/src/shell_tools.rs) · [SessionToolPolicy.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/SessionToolPolicy.kt) · [PromptBuilder.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/prompt/pipeline/PromptBuilder.kt) · [MemoryPoolBuilder.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/prompt/memory/MemoryPoolBuilder.kt) · [routes/runtime.rs](../../core-rs/crates/mio-server/src/routes/runtime.rs) · [compressor.rs](../../core-rs/crates/mio-kernel/src/compressor.rs)

---

## 10. Android 弹窗表面色彩断层与审批卡信息过载

- **在 `AppDialogSurface`（`surfaceContainerHigh`）内手写 `surfaceContainerLowest` 致暗色模式挖出黑洞 + 审批弹窗倾倒全量原始 JSON 与泛化样板警告**
  - **同类变体**：自定义弹窗手写 `Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest)`（暗色下近纯黑，与外层亮灰弹窗形成强烈割裂）；后端默认 `approval_display` 无上限拼接 `serde_json::to_string(args)` 且 `InteractionHub` 对所有普通 Shell/Change 一刀切塞入 24 字样板 `risk_warning`。
  - **硬禁令**：弹窗内嵌容器统一收口为公共原语 `AppDialogInsetSurface`（`surfaceContainer` + 细描边），`hygieneGate[H7]` 机械封禁 `feature/**/*Dialog*.kt` 内出现 `surfaceContainerLowest`；审批摘要统一走 `format_compact_approval_display` 与前端 3 行折叠按需展开，`risk_warning` 仅对真正高危/特权/删除操作触发。
  - **机械锁点**：[FocuslessDialog.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/FocuslessDialog.kt) · [ShellApprovalDialog.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/component/ShellApprovalDialog.kt) · [approval_format.rs](../../core-rs/crates/mio-tools/src/approval_format.rs) · [hygiene_gate.py](../../tools/hygiene_gate.py)（`H7`）

---

## 11. 桌面端 React 竞态、传输层错误透传与媒体容错

- **父组件 `useEffect([section])` 晚于子组件执行覆盖深链状态 + 传输层错误透传、配置表单缺前置校验与草稿状态机错配**
  - **同类变体**：子页签聚合页（`ProviderHubSection` / `PromptsSection` / `ToolsHubSection`）深链首帧通过 `useEffect` 上报子页签 CTA 文案，随即被父 `SettingsPage` 的 `useEffect([section])` 重置覆盖回默认文案；`HttpTransport.throwHttpError`、`node_helpers::fetch_remote_models`、`RemoteModelRepositoryImpl` / `EmbeddingRepositoryImpl` / `RerankRepositoryImpl` / `VideoNetworkGateway` 及多模态/语音/MCP OAuth/MCP 传输/搜索等上游非 2xx 站点直接截取原始响应体（如 `HTTP 500: {"error":...}`、`detail.chars().take(180)`）或让 `extract_error_detail` / `parseApiErrorPayload` 对无可读字段 JSON 对象/数组、截断 JSON（`{"...` / `[{"...`）、HTML/XML 错误页回落裸文本，致用户横幅裸露原始 JSON/HTML 且非 2xx 错误响应按 8 MiB 无封顶缓冲、`POST /api/v1/providers/remote-models` 非法 URL 误返 502；MCP 传输层（`mcp_transport.rs`）与 MCP OAuth（`mcp_oauth.rs`）直接复用 LLM 域 `mio_llm::format_http_error` 致 MCP 404/401/403/429 误显示「模型 ID / API 密钥 / 提供商设置 / 余额不足」，`routes/mcp_runtime.rs` 又把上游 4xx（如错误路径 404、凭据拒收 401/403）一刀切映射成 HTTP `502 Bad Gateway` / `INTERNAL_ERROR` 污染 5xx 服务健康监控，且 `McpServersPanel` 收到 SSE `scopeRev` 刷新时调用 `selectServer` 冲掉刚弹出的 `StatusBanner` 错误或切回默认页签；`R2Signer::new` 把格式非法域名误报为「请输入 R2 S3 API Endpoint」；Provider / 图像 / 视频 / 语音 / MCP / 联网搜索（SearXNG 与非 SEARXNG 自定义 `instanceUrl`）缺双端 HTTP/HTTPS URL 与名称必填校验（通用与语音提供商空名静默回退协议名生成重名脏数据，非法 URL 透传至 `reqwest` 触发 `builder error` 被误报为「网络断开」或 MCP 502，`WebSearchStore::save` 与 `WebSearchPanel` 放行 `"invalid-url"` 落盘且 `routes/ops.rs` 裸透传内部 `INVALID_WEB_SEARCH:` 前缀、JVM `OpsAndPluginRoutes` 未捕 `IllegalArgumentException` 误返 500、引擎切换保留隐藏 `instanceUrl` 与旧错误态、`ConfirmDialog` 删除无 `try/catch`）；Android `ProviderDetailViewModel.fetchAvailableModels` 静默吞掉远端模型 HTTP 500 致 `ModelPickerSheet` 显示「暂无」伪装空列表，`ProviderDetailViewModel.onSave` / `VoiceDetailViewModel.save` / `VideoProfilesViewModel` 吞掉后端报错文案回退「保存失败，请重试」且 `RemoteModelRepositoryImpl.listModels` 未前置校验非空 URL 透传 OkHttp 裸 `IllegalArgumentException`；显示正则缺语法/标志校验且全局空 `groupId` 在 DB 自动新建实体分组「未分类」导致与前端「未分组」语义分裂；未保存 MCP 草稿允许直接操作 OAuth 写 Token 触发假成功并触发 `reload` 丢弃草稿；连通性测试首块即取消截断半句回复且沿用暖红 `--mio-accent` 混淆成报错；空态进入新建表单缺「取消」按钮且 244px 左栏挤压截断「MCP 服务（1）」。
  - **硬禁令**：父子动态状态按 `section` 归属隔离并由子组件 `useLayoutEffect` 同步上报；三端上游非 2xx 错误统一收口唯一原语（Rust `mio_llm::format_http_error_for_domain(HttpErrorDomain::*, ...)` 按 `LlmProvider` / `McpServer` / `OAuth` 严格分域隔离文案 + `extract_error_detail` + `TracedResponse::read_error_body` 64 KiB 封顶，非 LLM 站点严禁调用默认 LLM 域 `format_http_error` / `http_failure_message`，且失败 `initialize` 禁污染 MCP 会话缓存、`McpRuntimeManager` / `routes/mcp_runtime.rs` 必保留 `McpRpcError.status` 将上游 4xx（400–499）统一映射为 `400 BAD_REQUEST`（严禁误返 502 或触发 Web 锁屏的 401，仅上游 5xx/网络/完整性失败返 502）、`McpServersPanel` 后台 SSE `scopeRev` 刷新须保留当前页签与错误横幅；JVM `HttpFailure.format` / `extractErrorDetail`、Desktop `httpTransport.ts` 覆盖 Gemini 数组与截断 JSON 抛出 `MioApiError`），严禁任何出站站点直接 `.take(N)` 拼接原始响应体，对 HTML/XML、无可读字段 JSON 与截断 JSON 一律返回 `None`/状态兜底；`POST /api/v1/providers/remote-models` 入口必先校 `validate_optional_http_url` 返 400（绝不 502）；全端 HTTP/HTTPS URL 与显示正则收口单一校验原语（Rust `validate_http_url`/`validate_optional_http_url`/`validate_web_search_instance_url`/`validate_regex_pattern` + Kotlin `HttpUrlValidation.kt`/`WebSearch.kt` + Desktop `shared/validation.ts`），联网搜索保存与检索测试在双端前置校验并裁剪 `instanceUrl`（Rust `routes/ops.rs` 必剥离内部 `INVALID_WEB_SEARCH:` 前缀返 400、JVM `OpsAndPluginRoutes` 捕获 `IllegalArgumentException` 返 400、前端切换搜索引擎必清隐藏 `instanceUrl`/错误横幅/测试结果、`ConfirmDialog` 删除必带 `try/catch` 且 SSE `scopeRev` 保留未保存草稿），`classify_reqwest_error` 必须先判 `is_builder()` 映射不可重试的 `LlmError::InvalidUrl`，MCP 运行时非法 URL 返回 HTTP 400（绝不 502）；Android 远端模型拉取失败必落 `availableModelsError` + 错误 Snackbar 并在 `ModelPickerSheet` 优先展示错误态与「重试」（绝不伪装「暂无」），`ProviderDetailViewModel` / `VoiceDetailViewModel` / `VideoProfilesViewModel` 保存异常必透传非空 `failure.message`（仅空消息回落兜底文案），`RemoteModelRepositoryImpl.listModels` 入口必先校 `validateOptionalHttpUrl`；全局未分组显示正则直接落 `group_id = NULL` 严禁自动创建「未分类」分组；未保存草稿禁用依赖持久化 ID 的子操作（如 MCP OAuth）并提供「取消」回退空态/原选中项；连通性测试缓冲短回复后输出完整摘要并用 `StatusBanner` 的 `noticeTone="success"`（`--mio-success` 绿语义）区分失败红语义。
  - **机械锁点**：[wire_trace.rs](../../core-rs/crates/mio-llm/src/wire_trace.rs) · [mcp_transport.rs](../../core-rs/crates/mio-tools/src/mcp_transport.rs) · [mcp_oauth.rs](../../core-rs/crates/mio-kernel/src/mcp_oauth.rs) · [mcp_runtime.rs](../../core-rs/crates/mio-server/src/routes/mcp_runtime.rs) · [mcp_http_error_contract.rs](../../core-rs/crates/mio-tools/tests/mcp_http_error_contract.rs) · [mcp_http_error_domain_e2e.rs](../../core-rs/crates/mio-server/tests/mcp_http_error_domain_e2e.rs) · [TransportSupport.kt](../../core/network/src/main/java/com/mine/mio/core/network/transport/TransportSupport.kt) · [HttpUrlValidation.kt](../../core/model/src/main/java/com/mine/mio/core/model/HttpUrlValidation.kt) · [HttpUrlValidationTest.kt](../../core/model/src/test/java/com/mine/mio/core/model/HttpUrlValidationTest.kt) · [RemoteModelRepositoryImplTest.kt](../../core/network/src/test/java/com/mine/mio/core/network/model/RemoteModelRepositoryImplTest.kt) · [ProviderDetailViewModel.kt](../../feature/provider/src/main/java/com/mine/mio/feature/provider/ProviderDetailViewModel.kt) · [ProviderDetailViewModelTest.kt](../../feature/provider/src/test/java/com/mine/mio/feature/provider/ProviderDetailViewModelTest.kt) · [ModelPickerSheet.kt](../../feature/provider/src/main/java/com/mine/mio/feature/provider/component/ModelPickerSheet.kt) · [httpTransport.ts](../../desktop/src/api/httpTransport.ts) · [validation.ts](../../desktop/src/shared/validation.ts) · [url_validate.rs](../../core-rs/crates/mio-llm/src/url_validate.rs) · [regex_engine.rs](../../core-rs/crates/mio-prompt/src/regex_engine.rs) · [web_search.rs](../../core-rs/crates/mio-tools/src/web_search.rs) · [web_search_url_validation_e2e.rs](../../core-rs/crates/mio-server/tests/web_search_url_validation_e2e.rs) · [WebSearchPanel.tsx](../../desktop/src/features/tools/WebSearchPanel.tsx) · [webSearchPanel.test.tsx](../../desktop/tests/webSearchPanel.test.tsx) · [WebSearchRoutesTest.kt](../../core/server/src/test/java/com/mine/mio/core/server/WebSearchRoutesTest.kt) · [wave2_validation_and_connectivity_e2e.rs](../../core-rs/crates/mio-server/tests/wave2_validation_and_connectivity_e2e.rs) · [wave2ProviderPromptMcp.test.tsx](../../desktop/tests/wave2ProviderPromptMcp.test.tsx) · [wave1CreationMediaErrors.test.tsx](../../desktop/tests/wave1CreationMediaErrors.test.tsx)

- **未捕获异步表单回调、受控数值 `Number(v) || N` 退格回弹与静默 clamp、`autoFocus + onBlur` 布局跳变吞点击、删容器子面板 404 竞态及资源标识路径穿越双端失守**
  - **同类变体**：`SkillsSection` 新建/删除未 `try/catch` 致后端 400 抛 `unhandledrejection`/`pageerror` 且界面零提示；`KnowledgeSection` 用 `Number(e.target.value) || 5` / `|| 0` 令 Backspace 清空强制回弹、提交时 `Math.max` 静默夹紧且未拦截 `dimensions = -10`/`0`，检索测试 0 命中零反馈且缺加载态；`KnowledgeConfigForm` 对新建空名称加 `autoFocus` + 无条件 `onBlur` 校验，首次用鼠标点「取消」时 `mousedown` 先触发 `blur` 插入报错行把底部按钮下推 22px 导致 `mouseup` 落空吞掉点击；`WorkEnvSection` 在「文件」页签删容器时待 `deleteWorkEnv` 返回后才卸载 `WorkEnvFilesPanel`，被 SSE `invalidate(WORKENV)` 触发对已删 ID 的 404 脏请求且 `isNotFoundError` 未识别 `MioApiError.status === 404`；`WorkEnvFilesPanel` 创建非法路径 `../escape.py` 时后端返 `200 { ok: false }` 被前端忽略并静默收起草稿；`MemorySection` 与 `MemoryStore` 允许 `../evil.md` 直接落库；`NodesSection` 缺失 `validateHttpUrl` 放行 `not-a-url`；知识库与记忆 0 条空态新建缺「取消」按钮。
  - **硬禁令**：所有异步按钮与确认弹窗回调必带 `try/catch` 并提取 `e instanceof Error ? e.message : String(e)`（严禁裸抛或 `String(e)` 拼接）；数值配置输入框一律用字符串草稿态 + 失焦/提交双端严校（严禁 `Number(v) || default` 回弹或静默 clamp）；凡带 `onBlur` 动态插入报错行的表单，新建态未编辑（pristine）字段失焦禁插必填报错，且表单底部操作按钮（取消/提交/删除）必设 `onMouseDown={(e) => e.preventDefault()}` + 跳过 `relatedTarget` 失焦校验，严禁布局跳变吞掉首次点击；删除带子面板资源前必须先同步卸载子面板/移除条目并在子面板做挂载与序号守卫（兼容 `MioApiError.status`）；技能名（kebab-case）、记忆文件名、WorkEnv 条目名、知识库维度/TopK/阈值、Cron 表达式与节点 URL 一律前后端双端收口校验并在失败时保留用户草稿；所有 0 条空态新建表单均须提供「取消」按钮干净退回空态。
  - **机械锁点**：[validate.rs](../../core-rs/crates/mio-knowledge/src/validate.rs) · [workenv_validate.rs](../../core-rs/crates/mio-tools/src/workenv_validate.rs) · [skills.rs](../../core-rs/crates/mio-tools/src/skills.rs) · [validation.ts](../../desktop/src/shared/validation.ts) · [KnowledgeConfigForm.tsx](../../desktop/src/features/knowledge/KnowledgeConfigForm.tsx) · [wave3_settings_validation_e2e.rs](../../core-rs/crates/mio-server/tests/wave3_settings_validation_e2e.rs) · [wave3SettingsValidation.test.tsx](../../desktop/tests/wave3SettingsValidation.test.tsx)

- **流式中断后迟到快照/快失败竞态致 UI 永久卡死生成态 + 裸 `<img>` 缺破图兜底与弹窗重开挂载已 `revoke` `blob:` URL**
  - **同类变体**：`SessionActor::Snapshot` 写 `self.active_run.is_some() || live.running` 致 `clear_live_reply()` 后、后置钩子未发 `RunFinished` 前仍报 `running: true`；`run_llm_request_once` 早退未取消子 `stream_task` 令牌；`runSendMessage` 在 `sendMessage` 返回后无条件置 `generatingSessions[sid] = true` 并用滞后的 `watchSession` 快照把已 `display_failed`/`terminal` 的回合复活为生成中，且 `activeSessionId === null` 期间提前到达的失败横幅被丢弃、`initialTl` 覆盖已落库半成品回复、`stopSession` 丢弃 `{ ok: false }` 致停止键无法脱困；聊天附件选择器/输入芯片/消息气泡/大图灯箱及同类图片表面（`NodeFilePreviewModal` / `PreferenceBackgroundCard` / `UserMessageBubble` / `EntityIcon`）裸挂 `<img>` 未处理 `onError` 与 HTTP 拉取失败且芯片缺 `previewUrl` 时误回退 `AppIcons.Code`；`ImageWithFallback` 与异步挂载面板（`WorkEnvContainerPanel` / `WorkEnvFilesPanel` / `PresetEditorPanel` / `ChatInteractionDock`）在挂载期用无守卫 `useEffect(() => setState(null/false), [id])` 复位本地状态，致首帧在 passive effect 前早到的 `onError` 或点击（如「安装容器」）被迟到的挂载 effect 静默吞掉；弹窗（`InAppFilesModal` / `NodeFilePreviewModal` / 视频预览）关闭时 `useEffect` cleanup 调 `URL.revokeObjectURL` 却未清空 state 或卸载内容组件，致再次打开首帧向 DOM 挂载已失效 `blob:` URL 报 `net::ERR_FILE_NOT_FOUND`。
  - **硬禁令**：`SessionActor::Snapshot` 的 `running` 严格取自 `live.running`（`start_turn` 同步 `begin_turn`，`clear_live_reply` 立刻归零）；`run_llm_request_once` 子流令牌必用 RAII `Drop` 守卫在早退时自动取消；前端经 `chatStreamLifecycle.ts` 追踪按 `(sessionId, runId/replyId)` 隔离的终态水位与未展示错误横幅（绝不污染同会话后续新回合），拒绝过期 `running=true` 快照与迟到流事件，且 `stopSession` 返回 `false` 时立即清空本地生成态并对账时间线；所有动态/外部图片表面一律复用纯 `@/designsystem` 原语 `ImageWithFallback`，且按 props 变更复位本地 UI 态一律用**渲染期 `prevKey !== key` 同步复位**（或 `key` 重挂），**严禁无守卫挂载期 `useEffect` 清态覆写早到 `onError`/点击**；凡持有 `URL.createObjectURL` 的弹窗/异步切换视图，关闭时必须卸载内容组件或同步清空 URL state，且已解码失败缩略图严禁再转 `data:` URI 透传给下游芯片。
  - **机械锁点**：[actor.rs](../../core-rs/crates/mio-kernel/src/actor.rs) · [stream.rs](../../core-rs/crates/mio-kernel/src/runner/stream.rs) · [stream_drop_and_snapshot.rs](../../core-rs/crates/mio-kernel/tests/stream_drop_and_snapshot.rs) · [chatStreamLifecycle.ts](../../desktop/src/store/chatStreamLifecycle.ts) · [ImageWithFallback.tsx](../../desktop/src/designsystem/components/ImageWithFallback.tsx) · [WorkEnvContainerPanel.tsx](../../desktop/src/features/workenv/WorkEnvContainerPanel.tsx) · [workenvSection.test.tsx](../../desktop/tests/workenvSection.test.tsx) · [InAppFilesModal.tsx](../../desktop/src/features/chat/composer/InAppFilesModal.tsx) · [NodeFilePreviewModal.tsx](../../desktop/src/shared/hostfs/NodeFilePreviewModal.tsx) · [streamDropRecovery.test.tsx](../../desktop/tests/streamDropRecovery.test.tsx) · [imageFallbackSurfaces.test.tsx](../../desktop/tests/imageFallbackSurfaces.test.tsx)

- **跨执行体漏推 SSE 与慢 HTTP 快照覆写更新鲜 SSE/乐观态（`interactions` / `pendingQueue` / `todos` / `permission` / `liveState` 五域竞态）**
  - **同类变体**：`SessionActor` 仅在收到 `SessionCommand` 时手工广播 `pending_queue` 漏掉 `AgentLoop` 直接消费插话与回执；桌面端 `runSendMessage` / `selectSession` / `display_parts_delta` 自愈与 Kotlin `RemoteSessionHub`（`refreshSnapshot` / `acquireWatch` / `reconcileWatchedSessions`）的在途慢 HTTP `watchSession` 快照在无版本守卫下无条件覆写 `approvals`/`questions`、`pendingQueue`、`todos`、`permission` 与 `liveReply`，导致 5ms 级工具调用的审批卡被滞后 `watchSession` 空数组抹掉直至 F5 才出现、乐观批准/取消排队被迟到快照复活或异常无守卫回滚、`liveReply.rev` 倒退、终态后复活运行态与审批卡，以及空 `[sid]` 审批键滞留为 `[]` 或误清子代理键；`ChatStatusStrip` 靠 `useEffect` 关闭已空队列浮层在渲染帧闪出「排队待发（0）」。
  - **硬禁令**：`SessionInbox` 经 `with_on_change` 在持锁区线性化发射变更回调；桌面端（`chatStreamLifecycle.ts` + `chatSnapshotSync.ts`）与 Kotlin `RemoteSessionHub.kt` 均按会话维护 `interactions` / `pendingQueue` / `todos` / `permission` / `liveState` 五域单调版本号，**所有 `watchSession`/快照拉取入口必须在发起 HTTP 前采样五域版本**，落盘时逐域核验未变才水合，任一域被 SSE 或乐观操作推进则跳过该域覆写且严禁倒退 `liveReply.rev` 或在终态后复活运行态与审批卡；空审批/问答键必须 `delete` 裁剪且保留子代理会话键，乐观删除/审批失败回滚必经版本与活跃会话守卫；`ChatStatusStrip` 渲染期同步派生效态杜绝「排队待发（0）」残影。
  - **机械锁点**：[inbox.rs](../../core-rs/crates/mio-agent/src/inbox.rs) · [actor.rs](../../core-rs/crates/mio-kernel/src/actor.rs) · [pending_queue_steer_sync.rs](../../core-rs/crates/mio-kernel/tests/pending_queue_steer_sync.rs) · [chatStreamLifecycle.ts](../../desktop/src/store/chatStreamLifecycle.ts) · [chatSnapshotSync.ts](../../desktop/src/store/chatSnapshotSync.ts) · [chatPendingActions.ts](../../desktop/src/store/chatPendingActions.ts) · [RemoteSessionHub.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteSessionHub.kt) · [approvalSnapshotRace.test.tsx](../../desktop/tests/approvalSnapshotRace.test.tsx) · [pendingQueueSteerSync.test.tsx](../../desktop/tests/pendingQueueSteerSync.test.tsx) · [RemoteSessionHubSnapshotRaceTest.kt](../../core/remote/src/test/java/com/mine/mio/core/remote/RemoteSessionHubSnapshotRaceTest.kt)
