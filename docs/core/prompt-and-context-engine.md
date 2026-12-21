> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：`PromptBuilder` 8 阶段管线、Macros 2.0 与正则防注入、纯内存 `ContextViewStore`、动态三层漏斗（162K 默认窗口 · 50%/75%）与溢出/拒图响应式自愈

# 提示词装配、宏引擎与动态三层上下文漏斗

核心源码：[builder.rs](../../core-rs/crates/mio-prompt/src/builder.rs) · [macro_engine.rs](../../core-rs/crates/mio-prompt/src/macro_engine.rs) · [macro_vars.rs](../../core-rs/crates/mio-prompt/src/macro_vars.rs) · [regex_engine.rs](../../core-rs/crates/mio-prompt/src/regex_engine.rs) · [compression.rs](../../core-rs/crates/mio-prompt/src/compression.rs) · [compressor.rs](../../core-rs/crates/mio-kernel/src/compressor.rs) · [context_view_tools.rs](../../core-rs/crates/mio-kernel/src/context_view_tools.rs) · [tool_spills.rs](../../core-rs/crates/mio-kernel/src/tool_spills.rs)

---

## 一、`PromptBuilder` 8 阶段装配与安全防注入

1. **三层配置与预设装配**：
   - 加载角色卡 `PipelineCard` + 预设 `TavernPreset`（缺省 `builtin_default`），按 `injectionPosition` 与 `entry_index` 编排系统块与历史锚点；
   - 收集动态宏源：长期记忆（常驻 `pinned` 跨池总预算 `48 KiB`）、四合一技能目录 `{{skill}}`、`{{executionEnvironment}}`、工作区 `AGENTS.md`/`CLAUDE.md`（防符号链接逃逸，截断 **`48 KiB`** → `{{project_instructions}}`），以及在预设/角色卡包含 `{{knowledge_retrieval}}` 且绑定知识库时于 `step == 0` 自动检索 Top-5 注入。
2. **Macros 2.0 + SillyTavern 兼容变量与边界**：
   - 支持标准 Macros 2.0、14 项 ST 兼容变量（`char`/`user`/`persona`/`description`/`personality`/`scenario`/`lastMessage` 等）与 4 个常用别名；
   - **防炸弹硬上限**：单次宏展开输出硬上限 **`MAX_MACRO_OUTPUT_BYTES = 2 MiB`**，变量表硬上限 **`512` 条 / `256 KiB`**（[macro_vars.rs](../../core-rs/crates/mio-prompt/src/macro_vars.rs)）；
   - **防 OWASP LLM01 提示词宏注入红线**：最终宏求值**严格跳过 `chatHistory·*` 全部历史对话消息**，避免用户在聊天内容里写 `{{...}}` 劫持系统宏或泄露变量；
   - 钩子追加内容（`TurnBefore` `promptAdditions`）一律**尾追**，严禁 `insert(0)` 破坏 Prompt KV-Cache 静态前缀。
3. **纯显示正则（[regex_engine.rs](../../core-rs/crates/mio-prompt/src/regex_engine.rs)）**：
   - 支持 `/pattern/flags`（仅 `g,i,m,s,u`）与裸正则，使用 `fancy_regex` 配置 `backtrack_limit = 100,000` 与 `delegate_size_limit = 4 MiB` 防 ReDoS，作用于 `USER_INPUT` / `AI_OUTPUT` / `REASONING` 三类显示位置。

---

## 二、`ContextViewStore` 无损上下文视图（纯内存语义）

源码：[context_view_tools.rs](../../core-rs/crates/mio-kernel/src/context_view_tools.rs)

- 每会话在内存中维护 `{ hidden_ids, pinned_ids, collapsed_spans, pruned_tool_outputs, pruned_tool_meta, revision }`，**永不修改 SQLite 原始消息**；
- 每次 `context_manage` 或 L2 预压缩更新时递增 `revision`，经 `prefix_revision()` 通知 `AgentLoop` 下一步重新投影；
- **重要边界**：`ContextViewStore` 为**纯进程内存态**，服务端重启后手动 `hide`/`collapse`/`pin` 与 L2 裁剪态清空，原完整历史从 SQLite 无损恢复。

---

## 三、动态三层上下文漏斗与响应式自愈

未填模型窗口时的全端默认窗口 `DEFAULT_CONTEXT_WINDOW_TOKENS = 162,000`（填写真实窗口后按实际窗口动态缩放，受 `contractGate` 三端强锁）。三层漏斗按成本由低到高逐级挡流：

| 层级 | 触发时机与阈值 | 机制与 KV-Cache 保护策略 |
|---|---|---|
| **L1 工具超长输出外置膜** (`tool_spills.rs`) | 单次工具输出 **`> 32,000` 字符**（除 `read_tool_output` 外） | 落盘 `<data_dir>/tool_spills/<sid>/<id>.txt`（每会话 32 份 / 全局 32 MiB LRU），正文仅留 **8,000 头 + 16,000 尾 + `spill_id`**，并自动揭示 `read_tool_output` |
| **L2 零成本预压缩 / 批遮罩** (`compressor.rs` + `runner/ports.rs`) | 达到 `compressPrecompactPercent`（默认 **50%** 窗口）且早期大工具输出累积达 **`L2_BATCH_MASK_MIN_CHARS = 16,000`** 字符滞回线（或逼近 L3 线） | 零 LLM 成本，保护最近 8 条消息与 `pinned_ids`，一次性将早期 `> 2,000` 字符的工具输出裁剪替换为占位符存入 `ContextViewStore.pruned_tool_outputs`（通过滞回批处理避免每步微调破坏 KV-Cache） |
| **L3 LLM 分块摘要 / 行内 KV 复用压缩** (`compressor.rs`) | 扣减 L2 节余后仍达 `compressTriggerPercent`（默认 **75%** 窗口） | 持每会话 `SessionCompressGuard` 互斥；**连续失败 3 次自动熔断**防死循环；`step == 0` 或手动 `/compress` 走分块摘要（120s 超时）并经 `insert_summary_after` 插入时间线（原消息无损保留可 `/unfold-summary`）；步间压缩走 **`compress_inline_with_prefix`** 复用当前模型前缀并在成功后冻结前缀 |

### 响应式流式自愈（[runner/stream.rs](../../core-rs/crates/mio-kernel/src/runner/stream.rs)）
即使预估窗口偏低、请求发出后仍遭上游拒收，流式执行器还内置三道 1-shot 自动恢复：
1. **`ServerState` 锚点失效**（400/404 且未吐增量）→ 丢弃 `previous_response_id` 回退无状态全量历史重试一次；
2. **模型拒收图片** → `offload_images_from_messages` 卸载旧图并冻结前缀重试一次；
3. **上下文溢出错误** → 强制执行 `force_mask_tool_messages`（必要时按安全工具调用边界 `trim_oldest_history_at_safe_boundary` 裁剪，绝不留下孤立 `tool_result`）+ `compress_inline_with_prefix` 重试一次。
