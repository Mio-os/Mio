> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：`PromptBuilder` 8 阶段装配、Macros 2.0 与正则引擎、纯内存 `ContextViewStore`、三层上下文压缩漏斗（162K 默认窗口）与流式溢出恢复

# 提示词装配、宏引擎与上下文压缩漏斗

核心源码：[builder.rs](../../core-rs/crates/mio-prompt/src/builder.rs) · [macro_engine.rs](../../core-rs/crates/mio-prompt/src/macro_engine.rs) · [macro_vars.rs](../../core-rs/crates/mio-prompt/src/macro_vars.rs) · [regex_engine.rs](../../core-rs/crates/mio-prompt/src/regex_engine.rs) · [compression.rs](../../core-rs/crates/mio-prompt/src/compression.rs) · [compressor.rs](../../core-rs/crates/mio-kernel/src/compressor.rs) · [context_view_tools.rs](../../core-rs/crates/mio-kernel/src/context_view_tools.rs) · [tool_spills.rs](../../core-rs/crates/mio-kernel/src/tool_spills.rs)

---

## 一、`PromptBuilder` 8 阶段装配与注入边界

### 1. 角色卡、预设与动态宏数据源
- **预设编排**：加载角色卡 `PipelineCard` 与预设 `TavernPreset`（缺省为 `builtin_default`），按 `injectionPosition` 与 `entry_index` 组装系统块与历史锚点。
- **动态上下文注入**：
  - 长期记忆：常驻 `pinned` 记忆跨池总预算为 `48 KiB`。
  - 技能与运行环境：注入四合一技能目录 `{{skill}}` 与执行环境摘要 `{{executionEnvironment}}`。
  - 工作区项目指令：读取工作区 `AGENTS.md` / `CLAUDE.md`（阻止符号链接越界，单次截断上限 `48 KiB`）填入 `{{project_instructions}}`。
  - 知识库首步检索：当预设或角色卡包含 `{{knowledge_retrieval}}` 且会话已绑定知识库时，在 `step == 0` 自动检索 Top-5 片段注入。

### 2. Macros 2.0、SillyTavern 变量与注入防护
- **变量集**：支持标准 Macros 2.0、14 项 ST 兼容变量（`char`、`user`、`persona`、`description`、`personality`、`scenario`、`lastMessage` 等）及 4 个常用别名。
- **展开体积上限**：单次宏展开输出上限为 `MAX_MACRO_OUTPUT_BYTES = 2 MiB`，变量表上限为 `512` 条 / `256 KiB`（[macro_vars.rs](../../core-rs/crates/mio-prompt/src/macro_vars.rs)）。
- **历史消息跳过宏求值（OWASP LLM01 防护）**：最终宏展开阶段跳过 `chatHistory·*` 全部历史对话消息，防止用户在聊天正文内输入 `{{...}}` 触发系统宏或读取内部变量。
- **钩子内容尾追**：`TurnBefore` 钩子产出的 `promptAdditions` 统一追加在尾部，不向头部 `insert(0)`，避免破坏 Prompt KV-Cache 静态前缀。

### 3. 显示层正则引擎（[regex_engine.rs](../../core-rs/crates/mio-prompt/src/regex_engine.rs)）
支持 `/pattern/flags`（仅允许 `g,i,m,s,u`）与裸正则语法，基于 `fancy_regex` 配置 `backtrack_limit = 100,000` 与 `delegate_size_limit = 4 MiB` 防止 ReDoS 回溯卡死，按规则作用于 `USER_INPUT`、`AI_OUTPUT`、`REASONING` 三类显示位置。

---

## 二、`ContextViewStore` 纯内存上下文视图

源码：[context_view_tools.rs](../../core-rs/crates/mio-kernel/src/context_view_tools.rs)

- **无损投影**：每个会话在内存中维护 `{ hidden_ids, pinned_ids, collapsed_spans, pruned_tool_outputs, pruned_tool_meta, revision }`，不修改 SQLite 中的原始消息表。
- **版本号驱动更新**：每次通过 `context_manage` 工具或 L2 预压缩调整视图时递增 `revision`，经 `prefix_revision()` 通知 `AgentLoop` 在下一步重新投影。
- **生命周期边界**：`ContextViewStore` 仅保存在进程内存中；服务重启后手动 `hide`、`collapse`、`pin` 以及 L2 遮罩状态均会清空，会话直接从 SQLite 恢复完整历史。

---

## 三、三层上下文压缩漏斗与流式错误恢复

模型未显式配置上下文窗口时，全端默认窗口为 `DEFAULT_CONTEXT_WINDOW_TOKENS = 162,000`（由 `contractGate` 校验三端一致）；配置真实窗口后按实际容量比例缩放。三层压缩漏斗按开销由低到高依次介入：

| 层级 | 触发条件 | 处理机制与 KV-Cache 策略 |
|---|---|---|
| **L1 工具超长输出落盘** (`tool_spills.rs`) | 单次工具输出 `> 32,000` 字符（`read_tool_output` 除外） | 完整输出写入 `<data_dir>/tool_spills/<sid>/<id>.txt`（单会话 32 份 / 全局 32 MiB LRU），上下文内仅保留前 8,000 字符、后 16,000 字符与 `spill_id`，并自动解锁 `read_tool_output` |
| **L2 零成本批遮罩** (`compressor.rs` + `runner/ports.rs`) | 达到 `compressPrecompactPercent`（默认窗口的 50%），且早期大工具输出累计达 `L2_BATCH_MASK_MIN_CHARS = 16,000` 字符滞回线（或逼近 L3 阈值） | 不调用 LLM；保护最近 8 条消息与 `pinned_ids`，一次性将早期 `> 2,000` 字符的工具输出替换为占位符写入 `ContextViewStore.pruned_tool_outputs`，通过滞回批处理减少前缀变动 |
| **L3 LLM 摘要与行内压缩** (`compressor.rs`) | 扣减 L2 节余后仍达到 `compressTriggerPercent`（默认窗口的 75%） | 持有会话级 `SessionCompressGuard` 互斥锁，连续失败 3 次自动停止重试；`step == 0` 或手动 `/compress` 执行分块摘要（120s 超时）并经 `insert_summary_after` 插入时间线（原始消息保留，支持 `/unfold-summary`）；步间压缩调用 `compress_inline_with_prefix` 复用当前前缀并在完成后冻结前缀 |

### 流式请求单次错误恢复（[runner/stream.rs](../../core-rs/crates/mio-kernel/src/runner/stream.rs)）
当本地 Token 估算偏低或上游状态变化导致请求被拒时，流式执行器支持三类单次自动恢复：
1. **`ServerState` 锚点失效**：上游返回 400 / 404 且尚未输出增量时，丢弃 `previous_response_id` 回退为无状态全量历史重试一次。
2. **模型拒收图片**：调用 `offload_images_from_messages` 卸载历史图片并冻结前缀后重试一次。
3. **上下文长度溢出**：依次执行 `force_mask_tool_messages`（必要时按工具调用配对边界 `trim_oldest_history_at_safe_boundary` 裁剪最旧历史，避免产生孤立 `tool_result`）与 `compress_inline_with_prefix`，随后重试一次。
