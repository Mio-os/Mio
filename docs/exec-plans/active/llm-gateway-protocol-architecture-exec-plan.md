# ExecPlan: Mio 统一 LLM 协议网关架构升级与全协议现代化改造

> 本文件严格遵循 [PLANS.md](../PLANS.md) 维护；`Progress`、`Surprises & Discoveries`、`Decision Log`、`Outcomes & Retrospective` 为必填活体段。
>
> **状态**：`EXECUTING / PRIOR-ART CLEARED` · **配套不可篡改分母锁**：[llm-gateway-protocol-architecture-manifest.json](llm-gateway-protocol-architecture-manifest.json)（22 项交付物 `M01`–`M22`，分 **7 个 Wave** 施工，**每一波结束均强制执行硬门禁 + 零上下文 `ruthless-reviewer` 复审**）。

---

## Purpose / Big Picture

将 Mio 的跨核 LLM 接入层（Rust `core-rs` + JVM `core/*` + Desktop + Android）从“封闭 4 分支 `match` + 硬编码域名/模型名 `if` 汤 + 写死方言参数”升级为业界标准的 **「内部统一 IR + 开放协议驱动注册表 + 零泛型声明式方言与单源编译期目录 + 碰撞免疫跨轮 `NativeState` 透传」** 四层正交架构：

1. **立即止血 4 处现成硬 Bug（Wave 1）**：修复桌面端官方 Gemini/Claude 模板缺失 `/v1beta`、`/v1` 导致 404 的 Bug；修复 Rust/JVM 重试引擎漏重试 HTTP `529` 且未尊重 `x-should-retry: false` 与 `429 enforced_spend_limit_reached` 的 Bug；清零 JVM 核 `ClaudeSearchBlocks` 覆盖签名、`GeminiStreamFormat` 漏算 `thoughtsTokenCount`、`EmbeddingRepositoryImpl` 拒绝 Google Embedding 及双核 Claude `max_tokens` 抬升漂移。
2. **彻底消灭 `if/if` 与代码生成陷阱（Wave 2–3）**：新增第 5 原生协议 `ProviderType::GeminiInteractions`（默认 GA `/v1/interactions`）；引入零泛型全枚举 `DialectProfile` / `ProtocolDialectPatch`（SQLite 前向容错 + HTTP 严格 `deny_unknown_fields` 键集一致单测）；完成 `mio.db` v1→v2（`provider.protocol_config`）双核幂等迁移（含 `schema_contract_gate.py` 切 `2.json`）；建立 Rust 动态 `Arc<ProtocolRegistry>` + `StreamTransportKind` + 双核 SSE `event:`/`id:` 透传；落地离线编译期单源目录 `docs/specs/provider_catalog.json`（Rust `include_str!` + Kotlin/TS 生成器），清零硬编码域名/模型数组。
3. **无损跨轮持久化 + 三大厂 2026 协议全现代化 + 双端 UI 对齐（Wave 4–6）**：复用 `message_part` 现有 13 列以 untagged JSON-in-`content` 存 `NativeState`（零加列、防管道符碰撞、自动复用 `>131KB` Blob 分流、`>256KB` 告警）并尾插保序（零 `PartPatch` 下标漂移），精确 `(protocol, canonical_provider, origin_model_id)` 回放、跨模型/跨 checkpoint/前缀变更自动剥离异源签名；现代化 OpenAI Chat/Responses（`max_completion_tokens`、`developer`、条件 `stream_options`、正交 `include_encrypted_reasoning`、下划线 `"in_memory"`/`"24h"`、`/v1/responses/compact` + inline compaction、离线 WS 帧、5 不变式服务端状态链 + 窄错误 1-shot 无状态回退）、Gemini `generateContent`（`thinkingBudget` XOR `thinkingLevel` 含 `"xhigh"`）+ `GeminiInteractions` GA（`steps`/`step.*`、`{"type":"google_search"}`、`system_instruction`+`system_input`、`last_event_id` 续传与取消）、Claude `2026-10-21`（强制剥离采样参数/assistant `document`/user `citations`、≤4.5 与 5+ 思考 400 矩阵、空文本签名块保活、`5m`/`1h` TTL + 块回退、`web_search_20250305`/`20260209`/`20260318`、`compact-2026-01-12`/`2026-09-04` 与全部 8 种 `stop_reason`）；对齐 Desktop（零 ModalDialog、DOM-3 `aria-hidden`/`inert`）与 Android UI。
4. **全量可观测证明（Wave 7）**：完成 8 组正反例回归矩阵（覆盖全部 P4/P8 护栏）、永久 AST/目录防回潮门禁 + 正反例自测、全仓门禁与三端构建全绿、重编最新 `mio-server-rs.exe` 与 16KB 对齐 `libmio_ffi.so`、通过零上下文 `ruthless-reviewer` 与 `live-evaluator`（Default-FAIL）独立验收，同步文档与 `docs/guides/pitfalls.md` 并归档。

---

## Progress

- [x] (2026-12-19 14:50) Step 1：双 `repo-explorer` + 机械脚本完成全仓源码摸底与精确分母盘点（`ProviderType::` 164 Rust / 95 Kt / 44 TS、`ChatMessagePart::` 256 Rust / 509 Kt、`ChatStreamRequest{` 13、`LlmError::HttpStatus` 19、`Provider{` 41；抓出 8 处工程陷阱与 9 份临近行数上限文件）。
- [x] (2026-12-19 14:56) Step 2：`architect-planner` 完成极简架构批判、防超行拆文件设计与 7-Wave 施工切分（排掉 4 个硬阻塞 + 4 个高风险坑）。
- [x] (2026-12-19 15:04) Step 3：`prior-art-auditor` 完成 P1–P8 独立联网云端规格核验，总评 **`CLEARED_WITH_MODIFICATIONS`**（锁定 2026 精确线缆字符串与 P4/P8 9 条创新护栏）。
- [x] (2026-12-19 15:06) Step 4（M01）：同步落盘修订后最终版 ExecPlan 与 22 项不可篡改 [llm-gateway-protocol-architecture-manifest.json](llm-gateway-protocol-architecture-manifest.json)。
- [x] (2026-12-19 15:42) Wave 1（M02–M04）：止血桌面端模板 404 + Rust/JVM `529`/`x-should-retry`（含多值/RFC 9110 逗号折叠）/`enforced_spend_limit_reached` 重试 + JVM 3 处漂移 + 零上下文 Wave 1 `ruthless-reviewer` 初审拦下 2 P1/2 P2、当波返工后二次复审 **`PASS`**（0 P0/0 P1/0 P2）。
- [x] (2026-12-19 17:25) Wave 2（M05–M08）：`ProviderType::GeminiInteractions` + 零泛型 `DialectProfile`/`ProtocolDialectPatch`（含 `StrictThinkingWireMode` 防 serde#1358 与模型 `capabilityConfig.dialect` 双核 400 严检）+ `mio.db` v1→v2 幂等迁移（Room KSP `2.json` hash `62485f9f0397afbaf26da30e16bfe513` + `schema_contract_gate.py`）+ 单源 TS 312/315 生成与契约登记 + 动态升序 `Arc<ProtocolRegistry>`/`StreamTransportKind`/双核 SSE `event:`/`id:` 透传 + 零上下文 `ruthless-reviewer` 拦下 7 P1 + 1 新 P1 后全量返工终签 **`PASS`**（0 P0/0 P1/0 P2）。
- [x] (2026-12-19 18:11) Wave 3（M09–M11）：离线编译期单源 `docs/specs/provider_catalog.json`（5 协议 / 11 方言预设 / 9 模板 / 32 建议能力条目）+ `generate_provider_catalog.py`（Kotlin 370L / TS 1260L 含全套匹配函数 + 接入 `catalogGate` 与 `test_gates.py` 23/23）+ 清零 Rust/JVM/Android/Desktop 全部硬编码域名/模型数组与重复模板 + 零上下文 `ruthless-reviewer` 拦下 2 P1/2 P2（含 `providerModelHelpers.ts` 漂移与 `validate_catalog` 防静默跳过）返工后终签 **`PASS`**（0 P0/0 P1/0 P2）。
- [ ] (待执行) Wave 4（M12–M13）：JSON-in-`content` `NativeState` & `Tool.thought_signature` 持久化（含 Blob 分流回读与 `>256KB` 告警）+ 尾插 `blockOrder` + 精确来源回放/异源剥离 + Claude/DeepSeek 护栏 + Wave 4 `ruthless-reviewer` 复审。
- [ ] (待执行) Wave 5（M14–M16）：OpenAI Chat/Responses + Gemini `generateContent`/`GeminiInteractions` GA + Claude `2026-10-21`/缓存/压缩/恢复 + Wave 5 `ruthless-reviewer` 复审。
- [ ] (待执行) Wave 6（M17）：Desktop & Android UI 全能力对齐（5 协议友好名、单源模板、内联折叠方言配置、聊天页零 `NativeState` 泄露）+ Wave 6 `ruthless-reviewer` 复审。
- [ ] (待执行) Wave 7（M18–M22）：8 组正反例回归测试矩阵 + 永久 AST/契约门禁 + 全仓验证 + 重编 `mio-server-rs.exe` & 16KB `libmio_ffi.so` + 最终 `ruthless-reviewer` & `live-evaluator` 验收 + 更新文档/`pitfalls.md` 并归档至 `completed/`。

---

## Surprises & Discoveries

- **Discovery 1（Codegen 禁泛型与 `<Name>Input` 命名碰撞）**：`tools/codegen/generate_ts_contracts.py:160-173` 会剥离 `<T>` 泛型参数，且 `:456-468` 对带非 Option `#[serde(default)]` 字段的 `pub struct Foo` 自动生成 `FooInput`（若已存在同名结构则抛 `ValueError`）。因此严禁在 `mio-model` 写 `TriState<T>` 或 `ProtocolDialectOverrideInput`；改为全枚举 + `Option<T>` 的单一 `ProtocolDialectPatch`。
- **Discovery 2（Desktop Gate 11 / Gate 21 / DOM-3 约束）**：`desktop/scripts/check-gates.mjs:565-570`（Gate 21）禁止对非 `JsonValue` 字段使用 `Omit<Generated.Provider, ...>`（故保留 `Provider.protocol_config: String` 原样）；Gate 11（`:26-39`）把 `features/provider/` 列为禁弹窗模块，故 `DialectProfileEditor` 必须为内联可折叠区且遵循 DOM-3（`grid-rows-[0fr]` 必配 `aria-hidden` 或 `inert`）。
- **Discovery 3（`mio.db` 迁移两处隐藏陷阱）**：`core-rs/crates/mio-db/src/schema.rs:315-327` 在 `version > 0` 时仅执行 `INSERT OR IGNORE room_master_table` 从不升级 `user_version`/`identity_hash`；`tools/schema_contract_gate.py:367` 写死了 `MioDatabase/1.json`；且 `core/database` 位于 Room KMP `src/commonMain/kotlin/`。
- **Discovery 4（`NativeState` 碰撞与 `PartPatch` 下标漂移）**：管道符拼接 `name = "<p>|<a>|<b>"` 遇自定义 ID 含 `|` 会碰撞且破坏 `PartRow<'a>` 借用；改为 untagged JSON 存 `message_part.content`（对齐 `mcp_app`/`hook`）天然免疫碰撞并复用 `MessagePartBlobStore`（>131KB 分流）。流末发射 `NativeBlockReceived` 时必须尾插 `NativeState` 并附带 `blockOrder`，否则会打乱正在流式渲染的 `PartPatch` 索引；同时 `stream_applier.rs:342-353` 目前仅把签名挂在已有 `Thinking` 上，会静默丢弃 Claude `display: "omitted"` 空文本签名块。
- **Discovery 5（SSE `event:`/`id:` 双核缺失 & 静态 `&'static` 驱动）**：Rust `StreamDriver` 持有 `&'static dyn ChatStreamFormat`（无法对接动态 `ProtocolRegistry`），且 Rust `client.rs:450-461` 与 JVM `SseFrameDecoder.kt:23-32` 均丢弃 `event:`/`id:` 行，必须先补齐帧透传才能支持 `GeminiInteractions` `last_event_id` 续传。
- **Discovery 6（云端 2026 实时规格 6 处关键纠偏）**：
  - Gemini 3+/4 `thinkingLevel` 合法值包含 **`"xhigh"`**（不可删除！）；Interactions API 工具格式为 `{"type":"google_search"}`（不同于 `generateContent` 的 `{"google_search":{}}`），且同时支持 `system_instruction` 与 `system_input`；
  - OpenAI Responses 的 `include: ["reasoning.encrypted_content"]` 与 `reasoning.effort` 必须正交并存；`prompt_cache_retention` 键值为下划线 **`"in_memory"`** 且 `gpt-5.5+` 拒收（默认省略）；Responses 推理 Token 在 `output_tokens_details.reasoning_tokens`；
  - Claude ≤ 4.5 拒收 `type: "adaptive"`，4.7+/5.x 拒收 `type: "enabled"`，Claude 5+ 拒收 `thinking.disabled` + `output_config.effort: "xhigh"|"max"`；`429 enforced_spend_limit_reached` 须同 `x-should-retry: false` 一并硬短路禁止重试；
  - DeepSeek 在带 `tools` 会话中所有同源助手轮（含无 `tool_calls` 轮）均须保留 `reasoning_content`。
- **Discovery 7（正则硬锁与临近行数红线）**：`check_docs_and_contracts.py:363-368` 正则锁死了 `retry.rs` 的 `DEFAULT_FIRST_BYTE_TIMEOUT`/`DEFAULT_STREAM_IDLE_TIMEOUT`/`max_retries: 5,` 与 `claude.rs` 的 `FALLBACK_MAX_TOKENS: i32 = 16_384`；`util.rs`（766/800）、`messages_write.rs`（733/800）、`runner/mod.rs`（783/800）、`claude.rs`（614/800）、`ChatTurnPresentation.kt`（576/600）必须按拆文件方案保持安全余量。

---

## Decision Log（已获 `architect-planner` + `prior-art-auditor` 双重盖章）

- **D0（P1 — `[APPROVED · INDUSTRY-STANDARD]`）**：保留 4 个既有 `ProviderType` 线值兼容，新增第 5 协议 `ProviderType::GeminiInteractions`（默认 GA `https://generativelanguage.googleapis.com/v1` + `/interactions`）；Rust 侧以动态 `Arc<ProtocolRegistry>` + `StreamDriver(Arc<dyn ChatStreamFormat>)` 替代封闭 `match`；新增精简 `StreamTransportKind { HttpSse, HttpSseResumable, WebSocket }`（暂不往 `mio-llm` 引入 WS 运行时依赖，运行时误派 `WebSocket` 返回显式 `UnsupportedTransport` 错误，离线提供 `response.create` 帧构造器并剥离 `stream`/`background`）。 Date: 2026-12-19
- **D1（P2 — `[UPGRADE · OFFICIAL-PRIMITIVE]`）**：废除泛型 `TriState<T>`，全部可覆写开关采用全枚举/显式 `Disabled` 变体，使单一 `pub struct ProtocolDialectPatch`（全 `Option<...>`、无 `deny_unknown_fields`、未知键 `tracing::warn!`）即可无损承载 4 级合并（`protocol_default <- catalog preset <- provider.protocol_config <- model.capability_config.dialect`）；HTTP 写入边界通过模块私有 `#[serde(deny_unknown_fields)] struct StrictProtocolDialectPatch` + `validate_strict_dialect_patch_json` 严拒未知字段、`0`/`""` 正整数与非法 `presetId`（返回 400），并配**自动化键集一致单测**杜绝双结构体漂移。 Date: 2026-12-19
- **D2（P3 — `[UPGRADE · OFFICIAL-PRIMITIVE]`）**：用显式 `ThinkingWireMode`（`Omit | ExplicitDisabled | LegacyBudget | Adaptive { display } | Level | OpenAiEffort | DeepSeekReasoningContent`）叠加正交布尔字段 `include_encrypted_reasoning: bool`（不再把 `ResponsesEncrypted` 做成互斥变体！）；强制 Gemini `thinkingBudget` XOR `thinkingLevel`（保留 `"minimal"|"low"|"medium"|"high"|"xhigh"`）+ Interactions `thinking_summaries: "auto"|"none"`；强制 Claude ≤ 4.5 禁发 `adaptive`、4.7+/5.x 禁发 `enabled`、Claude 5+ `ExplicitDisabled` 时剥离 `output_config.effort`；对已存库旧默认 `ThinkingConfig` 模板在 `selectedIndex == 0`（空值）时自动中性化为 `None`（保留用户自定义模板）；`signature` 非空即完整持久化（含 Claude `display: "omitted"` 空文本思考块）。 Date: 2026-12-19
- **D3（P4 — `[INNOVATION · NOVEL-WITH-GUARDRAILS]`）**：`ChatMessagePart::NativeState { protocol, origin_provider_id, origin_model_id, payload, block_order? }` 以 untagged JSON 存入现有 `message_part.content`（`type = "native_state"`，零加列，自动走 `MessagePartBlobStore` >131KB 分流，>256KB `tracing::warn!`，回放前必须解引用还原 Blob）；`ChatMessagePart::Tool.thought_signature` 复用现有 `signature` 列；流式尾插（零 `PartPatch` 下标漂移）；回放仅在精确 `(protocol, canonical_provider, origin_model_id)` 匹配且前缀未变更时放行，异源/跨 checkpoint 自动剥离；内置 Claude 未签名 `tool_use` 历史护栏、DeepSeek 同源带工具全助手轮 `reasoning_content` 保活、Gemini `"skip_thought_signature_validator"` 兜底，以及 UI/FTS/复制/导出/压缩零泄露隔离。 Date: 2026-12-19
- **D4（P5 — `[UPGRADE · OFFICIAL-PRIMITIVE]`）**：`GeminiInteractions` 默认 GA `POST /v1/interactions`（`/v1beta/interactions` 为可选 Preview Preset），严格解析 2026-06 GA `steps` 数组与 `interaction.created` / `interaction.status_update` / `step.start` / `step.delta` / `step.stop` / `interaction.completed`（绝不实现已废弃 `outputs`/`content.*`）；支持 `system_instruction` 与 `system_input`、`GET /interactions/{id}?stream=true&last_event_id=...` 断线续传、`POST /interactions/{id}/cancel`；严格区分工具格式（`generateContent` 用 `{"google_search":{}}`/`{"url_context":{}}`/`{"code_execution":{}}`，Interactions 用 `{"type":"google_search"}`/`{"type":"url_context"}`/`{"type":"code_execution"}`）。 Date: 2026-12-19
- **D5（P6 — `[UPGRADE · OFFICIAL-PRIMITIVE]`）**：重试引擎优先检查 `x-should-retry: false` 与 `429 enforced_spend_limit_reached`（强制 0 重试），其余按 `Retry-After` + 抖动退避重试含 **`529`**；`claude_2026_10` Preset 切 `anthropic-version: 2026-10-21` + 可选 `Bearer`/`x-api-key` 认证、无条件剥离 `temperature`/`top_p`/`top_k`、降级/清理 assistant `document` 块与 user 非空 `citations`；支持 `cache_control` `5m`/`1h` TTL（顶层自动 + Bedrock/代理块级回退）、`output_config.format`、`web_search_20250305`/`20260209`/`20260318`、`compact-2026-01-12`/`compact-2026-09-04`/`clear_tool_uses_20250919`/`clear_thinking_20251015`，以及全部 8 种 `stop_reason`（含 `compaction` 续跑与 `model_context_window_exceeded` 自动触发本地压缩）。 Date: 2026-12-19
- **D6（P7 — `[UPGRADE · OFFICIAL-PRIMITIVE]`）**：OpenAI Chat 按 Profile 发 `max_tokens`/`max_completion_tokens` 与 `system`/`developer`，仅当 `profile.send_stream_options && request.stream` 时发 `stream_options`（移出 `RESERVED_REQUEST_KEYS`），解析 `completion_tokens_details.reasoning_tokens`；OpenAI Responses 默认 `store: false` + `include: ["reasoning.encrypted_content"]` + `truncation: "disabled"`，解析 `output_tokens_details.reasoning_tokens`、`response.refusal.delta`、`response.cancelled`（双 `l`），`prompt_cache_retention` 默认省略且合法线值为下划线 `"in_memory"`/`"24h"`，支持 `POST /v1/responses/compact` 与内联 `context_management: [{ type: "compaction", compact_threshold }]`，服务端链式 `previous_response_id` 每轮必重发 `instructions`。 Date: 2026-12-19
- **D7（P8 — `[INNOVATION · NOVEL-WITH-GUARDRAILS]`）**：`docs/specs/provider_catalog.json` 拆为 `protocolMeta`/`dialectPresets`/`providerTemplates` 与建议性 `modelCapabilities`/`embeddingAsymmetricRules`，编译期内置（Rust `include_str!` + Python 生成 Kotlin/TS，零联网拉取，单测校验 100% JSON 合法性与未知 Day-0 模型优雅降级）；服务端状态链（OpenAI `<29d` / Gemini `<6d`）以 `NativeState` 存 `server_state_anchor { remoteId, createdAtMs, ancestorHash }`，仅在 5 条不变式全满足时发送 delta + `previous_*_id`，并在收到**窄匹配 ID 失效 400/404**且未发射任何可见增量时执行最多 **1 次**无状态全量回退并清除失效锚点（任意其他 400 严禁回退）。 Date: 2026-12-19

---

## Context and Orientation

### 文件拆分红线预算（硬门：Rust 生产 ≤ 800，Kt/TS/TSX 生产 ≤ 600，测试 ≤ 800）

| 临近上限文件（当前生产行） | 本次拆分子模块 | 拆后目标 |
|---|---|---|
| `core-rs/crates/mio-llm/src/util.rs` (766/800) | 拆出 `mio-llm/src/sse.rs` + `mio-llm/src/headers.rs` | `util.rs` ≤ 580L |
| `core-rs/crates/mio-llm/src/format/claude.rs` (614/800) | 拆出 `mio-llm/src/format/claude_request.rs` | `claude.rs` ≤ 420L |
| `core-rs/crates/mio-llm/src/format/responses.rs` (386/800) | 拆出 `mio-llm/src/format/responses_ext.rs`（`/compact` + WS 帧） | `responses.rs` ≤ 460L |
| `core-rs/crates/mio-llm/src/format/gemini_interactions.rs` (新) | 拆 `gemini_interactions.rs` + `gemini_interactions_ops.rs` | 各 ≤ 380L |
| `core-rs/crates/mio-db/src/messages_write.rs` (733/800) | 拆出 `mio-db/src/message_parts_write.rs` | `messages_write.rs` ≤ 600L |
| `core-rs/crates/mio-prompt/src/builder.rs` (589/800) | 拆出 `mio-prompt/src/history.rs` + `mio-prompt/src/server_state.rs` | `builder.rs` ≤ 360L |
| `core-rs/crates/mio-agent/src/stream_applier.rs` (635/800) | 拆出 `mio-agent/src/search_report.rs` | `stream_applier.rs` ≤ 520L |
| `core-rs/crates/mio-kernel/src/runner/{mod,stream}.rs` (783/674) | 拆出 `mio-kernel/src/runner/dialect_prep.rs` | `mod.rs` ≤ 750L, `stream.rs` ≤ 670L |
| `ProviderConfigForm.tsx` / `ProviderConfigContent.kt` | 新增 `DialectProfileEditor.tsx` / `DialectProfileSection.kt` | 均 ≤ 360L |
| `ChatTurnPresentation.kt` (576) / `RemoteSessionHub.kt` (579) | 仅做 1 行 `NativeState`/枚举分发，零新增逻辑 | ≤ 585L |

---

## Plan of Work & Concrete Steps（7 个 Wave · 22 项交付物 M01–M22）

> **强制铁律**：每个 Wave 完成后**立刻跑本波硬门禁 + 派出独立零上下文 `ruthless-reviewer` 复审**；任何 P0/P1 缺陷必须在当前 Wave 当场修复复审通过，才允许进入下一 Wave！

### Wave 1 — 分母锁与现成硬 Bug 立即止血（`M01, M02, M03, M04`）
- **M01**：落盘 22 项不可篡改 [llm-gateway-protocol-architecture-manifest.json](llm-gateway-protocol-architecture-manifest.json)。
- **M02（Desktop 模板 404 & 友好协议名）**：修复 `desktop/src/features/provider/providerTemplates.ts`（`Google` → `/v1beta`、`Claude` → `/v1`，含 `DEFAULT_BASE_URL_BY_TYPE`）、更新 `ProviderConfigForm.tsx` 友好标签，补 `providerTemplates.test.ts` 与 Rust 默认基址逐字校验。
- **M03（Rust & JVM 重试引擎 `529` + `x-should-retry` + `enforced_spend_limit_reached`）**：更新 `mio-llm/src/{types.rs,client.rs,retry.rs}` 及全部 19 处 `LlmError::HttpStatus`；同步更新 JVM `ChatStreamEvent.Failed`、`ChatStreamRepositoryImpl.kt`、`LlmRetryPolicy.kt`；保持 `check_docs_and_contracts.py` 锁定的常量声明；补正反例单测（`529` 重试、`529 + x-should-retry: false` 0 重试、`429 enforced_spend_limit_reached` 0 重试）。
- **M04（清零 JVM 核 3 处隐藏漂移 + Claude 预算抬升对齐）**：修复 `ClaudeSearchBlocks.kt:57` 追加拼接签名、`GeminiStreamFormat.kt:353-360` 计入 `thoughtsTokenCount`、`EmbeddingRepositoryImpl.kt:55` 支持 `ProviderType.Google` `:batchEmbedContents`，并将 Rust `claude.rs:118` `+1024` 对齐为 `+4096`。
- **Wave 1 硬门禁 & 零上下文 `ruthless-reviewer`**：`cargo test -p mio-llm && cargo clippy -p mio-llm --all-targets -- -D warnings`、`./gradlew :core:agent:test :core:network:test :core:model:test`、`cd desktop; pnpm check`、`python tools/check_docs_and_contracts.py`。

### Wave 2 — 核心领域模型、`mio.db` v1→v2、单源契约与开放注册表/传输接缝（`M05, M06, M07, M08`）
- **M05（Rust & JVM 核心领域模型）**：新增 `ProviderType::GeminiInteractions`（`/v1` + `/interactions`）、`Provider.protocol_config: String`、`mio-model/src/dialect.rs` + `core/model/.../DialectProfile.kt`（零泛型全枚举 `ProtocolDialectPatch` + `DialectProfile` + `ThinkingWireMode` + 正交 `include_encrypted_reasoning` + 4 级合并 + HTTP 严格校验与键集一致单测）；更新 `thinking.rs` & `ThinkingConfig.kt`（保留 Gemini `"xhigh"`，中性化旧默认模板空值档位）。
- **M06（SQLite `mio.db` v1→v2 双核幂等迁移）**：更新 Room KMP `core/database/src/commonMain/kotlin/.../{ProviderEntity.kt,MioDatabase.kt}` 升至 `version = 2` + `MIGRATION_1_2`（检查 `PRAGMA table_info(provider)` 幂等补列）并由 Gradle KSP 生成 `2.json` 获取精确 `ROOM_IDENTITY_HASH`；同步 Rust `mio-db/src/{schema.rs,entities.rs}`（显式 `if version > 0 && version < ROOM_SCHEMA_VERSION` 迁移 + `room_master_table` + `user_version = 2`）；同步 `tools/schema_contract_gate.py:367`（`1.json -> 2.json`）与 `docs/specs/sqlite_columns_golden.json`；补齐双核 v1→v2 迁移/崩溃恢复/前向未知键容错单测。
- **M07（单源 TS 生成、全量登记与 HTTP 400 边界严检）**：跑 `generate_ts_contracts.py` 更新 `mioModel.generated.ts`；同步 `full_surface_registry.json`、`contracts.json`、`api-and-protocol.md`；在 Rust `mio-server/src/routes/core.rs` 与 JVM 对应路由接入 `validate_strict_dialect_patch_json` 严检 400；更新全仓所有 `ProviderType::` / `Provider {` 触点（含 `embeddings.rs` 穷举与 `util.rs` `is_default_chat_path` 加 `["interactions"]`）。
- **M08（Rust 动态 `ProtocolRegistry` + `StreamTransportKind` + 双核 SSE `event:`/`id:`）**：拆出 `mio-llm/src/{sse.rs,headers.rs}`，新增 `format/{registry.rs,transport.rs}` + 编译可用基础 `gemini_interactions.rs` 注册进 `ProtocolRegistry::with_builtins()`；`StreamDriver` 改持 `Arc<dyn ChatStreamFormat>` + `last_event_id`；`ChatStreamRequest` 增 `stream: bool`、`resolved_profile: Option<DialectProfile>`、`server_state_resume: Option<ServerStateResume>`；同步更新 JVM `SseFrameDecoder.kt`、`ChatStreamFormat.kt`、`ChatProtocolRegistry.kt`。
- **Wave 2 硬门禁 & 零上下文 `ruthless-reviewer`**：全量 Rust workspace test/clippy、Gradle core/app/server compile+test+lineGate、Desktop `pnpm check`、`generate_ts_contracts.py --check`、`check_docs_and_contracts.py`、`full_contract_coverage_gate.py`。

### Wave 3 — 编译期单源 `provider_catalog.json` + 代码生成 + 硬编码清零（`M09, M10, M11`）
- **M09**：创建 `docs/specs/provider_catalog.json`（Section A：`protocolMeta`/`dialectPresets`/`providerTemplates`/`officialVideoChannels`；Section B：建议性 `modelCapabilities` 精确→最长前缀→Day-0 默认 + `embeddingAsymmetricRules`）。
- **M10**：新增 `tools/codegen/generate_provider_catalog.py`（支持 `--check`），产出 `ProviderCatalogGenerated.kt`（≤ 450 行）与 `desktop/src/api/generated/providerCatalog.generated.ts`；Rust 通过 `mio-model/src/provider_catalog.rs` `include_str!` 零联网编译期加载；将 `--check` 接入 `check_docs_and_contracts.py` 与 `test_gates.py`。
- **M11**：重构 `model_capabilities.rs`、`embeddings.rs`、`bootstrap.rs`、JVM `ChatVideoInput.kt`/`NativeWebSearch.kt`/`EmbeddingRepositoryImpl.kt`/`HeadlessBootstrap.kt`、Android `ProviderTemplate.kt`、Desktop `providerTemplates.ts` 统一消费单源目录，清零全部手写域名/模型数组与重复模板。
- **Wave 3 硬门禁 & 零上下文 `ruthless-reviewer`**。

### Wave 4 — 碰撞免疫 `NativeState` & `Tool.thought_signature` 持久化与精确来源防串台（`M12, M13`）
- **M12**：在 `mio-model/src/chat.rs` & Kotlin `ChatMessagePart.kt` 增 `Tool.thought_signature` 与 `NativeState`；拆出 `mio-db/src/message_parts_write.rs`，以 untagged JSON 存 `message_part.content`（复用 >131KB Blob 分流 + 读回自动水合 + >256KB `tracing::warn!`），同步 JVM `Mappers.kt`；确保 UI/DTO 投影、FTS、复制、导出、压缩全链路零泄露；更新 `mioModel.generated.ts` 与 `full_surface_registry.json`。
- **M13**：拆出 `mio-agent/src/search_report.rs`、`mio-prompt/src/{history.rs,server_state.rs}`、`mio-kernel/src/runner/dialect_prep.rs`；`stream_applier.rs` 尾插 `NativeState` 并记录 `blockOrder`（完整保活 Claude `display: "omitted"` 空文本签名块）；`mio-prompt` 补 `block_order` 字段、实现精确 `(protocol, canonical_provider, origin_model_id)` 回放与异源/跨 checkpoint 剥离、Claude 未签名 `tool_use` 历史护栏、DeepSeek 带 `tools` 全助手轮 `reasoning_content` 保活、Gemini `"skip_thought_signature_validator"` 兜底，以及确定性 `ancestorHash` 服务端状态链校验；同步 JVM 对应链路。
- **Wave 4 硬门禁 & 零上下文 `ruthless-reviewer`**。

### Wave 5 — 三大厂 5 协议驱动全面现代化（`M14, M15, M16`）
- **M14（OpenAI Chat & Responses）**：更新 `openai.rs`、`responses.rs`、拆出 `responses_ext.rs`（`POST /v1/responses/compact` + 离线 WS `response.create` 帧构造剥离 `stream`/`background`），同步 JVM `OpenAiStreamFormat.kt`、`OpenAiResponsesStreamFormat.kt`；落地 `max_completion_tokens`、`developer`、条件 `stream_options`、正交 `include_encrypted_reasoning`、下划线 `"in_memory"`/`"24h"`（默认省略）、inline compaction、`response.refusal.delta`/`response.cancelled`、双处 `reasoning_tokens` 解析、D3 5 不变式 `previous_response_id` + 必重发 `instructions`。
- **M15（Gemini `generateContent` & `GeminiInteractions` GA）**：更新 `gemini.rs` & `GeminiStreamFormat.kt`（`thinkingBudget` XOR `thinkingLevel` 含 `"xhigh"`、`Omit` 不发 `includeThoughts`、`{"google_search":{}}`/`{"url_context":{}}`/`{"code_execution":{}}`）；实现 `gemini_interactions.rs` + `gemini_interactions_ops.rs` + JVM `GeminiInteractionsStreamFormat.kt`（GA `/v1/interactions` + `/v1beta` Preset、`steps`/`step.*`/`interaction.created`/`interaction.completed`、`system_instruction`+`system_input`、`thinking_summaries`、`{"type":"google_search"}`/`url_context`/`code_execution`、`last_event_id` 断线续传与 `POST /interactions/{id}/cancel`）。
- **M16（Claude `2026-10-21` + Runner 自动恢复）**：拆出 `claude_request.rs`，更新 `claude.rs`、`ClaudeStreamFormat.kt`、`ClaudeSearchBlocks.kt`、`mio-kernel/src/runner/{stream.rs,dialect_prep.rs,target.rs}`；落地 `2026-10-21` 采样参数全剥离 + assistant `document`/user `citations` 清理 + `Bearer`/`x-api-key`、≤4.5/5+ 思考 400 矩阵、`5m`/`1h` TTL + 块回退、`output_config.format`、`web_search_20250305`/`20260209`/`20260318`、`compact-2026-01-12`/`2026-09-04`/`clear_*`、8 种 `stop_reason`（含 `compaction` 续跑与 `target.rs:400-410` 接 `"model_context_window_exceeded"` 自动压缩）、以及窄错误 1-shot 无状态回退（未发射任何可见增量时生效）。
- **Wave 5 硬门禁 & 零上下文 `ruthless-reviewer`**。

### Wave 6 — Desktop & Android UI 全能力共集对齐（`M17`）
- **M17**：Desktop（`ProviderConfigForm.tsx`、内联折叠 `DialectProfileEditor.tsx`、`ModelThinkingEditor*.tsx`、聊天渲染跳过 `native_state`、Vitest）与 Android（`ProviderConfigContent.kt`、`DialectProfileSection.kt`、`strings.xml`、`ChatTurnPresentation.kt` 1 行跳过 `NativeState`）同步展示 5 协议友好名、单源模板与可折叠高级方言配置，严格通过 Gate 11、Gate 21、DOM-3（`aria-hidden`/`inert`）与 Android `lineGate`/`architectureBoundaryGate`/`popoverGate`。
- **Wave 6 硬门禁 & 零上下文 `ruthless-reviewer`**。

### Wave 7 — 8 组回归矩阵、永久门禁、原生二进制与 16KB `.so`、独立验收与归档（`M18, M19, M20, M21, M22`）
- **M18**：补齐 8 组正反例回归矩阵（全面覆盖 P4 全部 5 项护栏 + P8 全部 4 项护栏 + 全部线缆反例）。
- **M19**：在 `tools/ast-rules/rules/{rust,kotlin,typescript}.yml` 新增 3 条永久防回潮规则（1. 禁非目录/生成文件硬编码官方 Provider URL 模板；2. 禁编码器层裸域名/模型名子串猜协议；3. 禁对 SQLite 读态配置结构加 `deny_unknown_fields`），在 `tools/test_gates.py` 配齐 1 正 1 反自测。
- **M20**：全仓门禁与三端构建测试 100% 绿灯。
- **M21**：重编最新 `mio-server-rs.exe` 与 16KB 对齐 Release `libmio_ffi.so`，以最新产物重跑 `RustServerWireContractTest`、`sidecarWireContract.test.ts` 与 `./gradlew :app:assembleDebug`。
- **M22**：终审零上下文 `ruthless-reviewer` + `live-evaluator`（Default-FAIL 实测桌面端）均出具 `PASS`；同步更新 `docs/guides/pitfalls.md`、`docs/architecture/llm-and-multimodal.md`、`docs/QUALITY_SCORE.md`、`CLAUDE.md`（若数字有变）；跑 `entropy_gc_audit.py` + `doc_and_harness_gardener.py`；归档本 ExecPlan 与 `manifest.json` 至 `docs/exec-plans/completed/`。

---

## Validation and Acceptance

```powershell
# 1. 单源生成与全仓契约/文档/AST/目录门禁
python tools/codegen/generate_provider_catalog.py --check
python tools/codegen/generate_ts_contracts.py --check
python tools/check_docs_and_contracts.py
python tools/test_gates.py
python tools/ast_gate.py
python tools/full_contract_coverage_gate.py

# 2. Rust 真核全量测试、零警告 Clippy 与最新 Sidecar Release 编译
cd core-rs
cargo test --workspace
cargo clippy --workspace --all-targets -- -D warnings
cargo build --release -p mio-server
cd ..

# 3. Android 16KB 对齐 Release .so 重编
powershell -File core-rs/scripts/build-android-so.ps1

# 4. JVM / Android 全模块测试与结构门禁
./gradlew :core:model:test :core:database:test :core:network:test :core:agent:test :core:domain:test :core:remote:test :app:compileDebugKotlin :server:compileKotlin :app:assembleDebug
./gradlew lineGate architectureBoundaryGate popoverGate

# 5. Desktop 全套 21+ 门禁、DOM/a11y 审计、Vitest 与构建
cd desktop
$env:CI = "true"
pnpm.cmd check
node scripts/dom-a11y-gate.mjs
pnpm.cmd build
cd ..

# 6. 熵减 GC 与文档/Harness 体检
python tools/entropy_gc_audit.py
python tools/doc_and_harness_gardener.py
```

---

## Idempotence and Recovery

- 按 Wave 1 → Wave 7 逐波验证推进，每一波均为可独立回滚的小步改动（纯本地 `main`，严禁 `git push`）；任意波次硬门禁或 `ruthless-reviewer` 失败必须当波修完，绝不带病跨波。
- SQLite v1→v2 迁移在 Rust 与 Room 均先查 `PRAGMA table_info(provider)` 再执行 `ALTER TABLE`，支持中途崩溃重跑与重复打开 100% 幂等，严禁触碰用户真实数据目录。
- `generate_provider_catalog.py` 与 `generate_ts_contracts.py` 均为确定性幂等生成器。

---

## Outcomes & Retrospective

> （待 Wave 7 全部验收通过并由 `ruthless-reviewer` 与 `live-evaluator` 双签 `PASS` 后据实填写。）
