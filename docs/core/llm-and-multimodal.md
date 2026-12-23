> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：5 套 LLM 流式协议解码、`DialectProfile` 4 级合并、`StreamDriver`、`NativeState` 回放、`ServerState` 续传与 `TracedHttpClient`

# LLM 协议方言、流式解码与服务端状态续传

本文说明 Mio 对接上游大模型接口的协议适配、流式帧归一化与状态续传机制，覆盖 `mio-llm` 与 `mio-model/{dialect*,provider*,thinking}`。

核心源码：[client.rs](../../core-rs/crates/mio-llm/src/client.rs) · [format/mod.rs](../../core-rs/crates/mio-llm/src/format/mod.rs) · [format/claude.rs](../../core-rs/crates/mio-llm/src/format/claude.rs) · [retry.rs](../../core-rs/crates/mio-llm/src/retry.rs) · [traced_http.rs](../../core-rs/crates/mio-llm/src/traced_http.rs) · [dialect_prep.rs](../../core-rs/crates/mio-kernel/src/runner/dialect_prep.rs) · [server_state.rs](../../core-rs/crates/mio-prompt/src/server_state.rs)

---

## 一、5 套原生协议与 `DialectProfile` 4 级合并

Mio 原生实现 5 套流式协议解码器，能力定义共享单源词典 [provider_catalog.json](../specs/provider_catalog.json)（字段规范见 [provider-catalog-and-dialects.md](../specs/provider-catalog-and-dialects.md)）：

| 协议枚举 (`ProviderType`) | 默认端点 | 协议特征 |
|---|---|---|
| `OpenAI` | `/chat/completions` | 支持 `max_completion_tokens` 与兼容代理 `max_tokens`、`system` / `developer` 角色、`reasoning_effort`、DeepSeek `reasoning_content`、`stream_options` |
| `OpenAIResponses` | `/responses` | 支持 `max_output_tokens`、加密推理回传（`includeEncryptedReasoning`）、`prompt_cache_retention`、`previous_response_id` 服务端状态链（29 天有效期） |
| `Claude` | `/messages` | 自动提示词缓存（Prompt Caching）、`thinking` / `redacted_thinking` 加密签名回放、`server_tool_use`、`pause_turn`（连续上限 8 次）、`FALLBACK_MAX_TOKENS = 16,384` |
| `Google` | `/v1beta/models/{id}:streamGenerateContent` | `x-goog-api-key`、`system_instruction`、Thought Signatures 原样回传 |
| `GeminiInteractions` | `/v1/interactions` | 可续传 SSE（`http_sse_resumable`）、`interactions_system_input`、`previous_interaction_id` 服务端状态链（6 天有效期） |

`DialectProfile` 按以下 4 个层级由低到高确定性合并覆写（支持 `$think` 模板参数映射，并启用 `deny_unknown_fields` 严格字段校验）：
`1. 协议默认基线` → `2. dialectPreset（11 套官方预设）` → `3. Provider.protocolConfig 补丁` → `4. Model.capabilityConfig.dialect 补丁`。

---

## 二、`StreamDriver` 归一化与 `NativeState` 回放

### 1. `StreamDriver` 统一帧管线（[format/mod.rs](../../core-rs/crates/mio-llm/src/format/mod.rs)）
- **事件归一化**：将 5 套上游 SSE 帧统一转换为 `ChatStreamEvent`（`TextDelta`、`ThinkingDelta`、`ToolCallStart`、`ToolCallArgsDelta`、`ToolCalls`、`Usage`、`NativeBlocks`、`Done`、`Failed`）。
- **工具参数增量流**：在 `StreamDriver` 内对 `tool_calls_acc` 按字节偏移计算差值，为全部 5 套协议统一生成零拷贝的工具入参增量事件（`ToolCallStart` + `ToolCallArgsDelta`）。
- **流尾完整性校验**：流结束时校验合法停机原因（如 Claude 的 `end_turn`、`stop_sequence`、`tool_use`、`pause_turn`、`compaction`）；未收到终止信号即断开的非正常 EOF 直接判为错误返回。

### 2. `NativeState` 与 `block_order` 回放
- **块顺序持久化**：Claude 的 `thinking`、`redacted_thinking`、`server_tool_use`、`*_tool_result` 以及 OpenAI Responses / Gemini 原生块，在流结束时按 `content_block_start` 的实际 `index` 顺序记录 `block_order: Vec<BlockKind>`，并存为 `ChatMessagePart::NativeState`。
- **同源校验（`canonical_provider_origin`）**：拼装下一轮请求时，仅当 `(protocol, canonical_provider_origin(provider_id, base_url), origin_model_id)` 三项一致时才回放 `NativeState` 与思考签名；切换模型或代理地址时自动剥离非同源状态，避免上游返回 400。
- **未签名工具块降级（[dialect_prep.rs](../../core-rs/crates/mio-kernel/src/runner/dialect_prep.rs)）**：若历史消息中存在未签名的 `tool_use` 块，自动降级为 `ThinkingWireMode::Omit` 以满足 Anthropic 接口校验。
- **Claude 世代参数裁剪**：针对 Claude `<=4.5`、`4.7+`、`5+` 不同世代在请求构建阶段自动适配思考开关、自适应思考与采样参数互斥约束。

---

## 三、`ServerState` 服务端状态链续传

源码：[server_state.rs](../../core-rs/crates/mio-prompt/src/server_state.rs) · [runner/stream.rs](../../core-rs/crates/mio-kernel/src/runner/stream.rs)

当方言启用 `serverStateMode = ChainedIfEligible`（OpenAI Responses 与 Gemini Interactions）时：
- **续传条件**：仅在 `step == 1` 校验前序锚点的 `ancestorHash`（确认中间无任何历史消息被编辑、删除、压缩或篡改）且锚点年龄未超过 `serverStateMaxAgeDays`（分别为 29 天与 6 天）时，才发送增量历史及 `previous_response_id` / `previous_interaction_id`。
- **单次失效回退**：若上游返回 400 或 404 提示锚点已过期或被驱逐，且当前流尚未产出可见增量，客户端自动丢弃锚点并回退为无状态全量历史重发一次。
- **编辑主动清理**：用户通过 `POST /sessions/{id}/edit` 编辑历史消息时，服务端会剥离该消息携带的全部 `NativeState`，防止后续回合误用失效锚点。

---

## 四、`TracedHttpClient`、超时重试与抓包脱敏

- **网络活性超时（[retry.rs](../../core-rs/crates/mio-llm/src/retry.rs)）**：首字节超时 `DEFAULT_FIRST_BYTE_TIMEOUT = 180s`，流空闲超时 `DEFAULT_STREAM_IDLE_TIMEOUT = 180s`；两者仅监测真实网络收包活性，不限制长输出的总生成时长。
- **指数退避重试**：`RetryPolicy.max_retries = 5`（由 `contractGate` 校验），退避等待期间向前端推送 `RetryDto` 状态；仅在尚未向客户端输出可见文本前允许重试，已开始输出正文后不再重复发包。
- **重定向限制（[traced_http.rs](../../core-rs/crates/mio-llm/src/traced_http.rs)）**：`LlmClient` 限制 HTTP 3xx 重定向必须保持同主机与同端口，禁止 HTTPS 降级至 HTTP，且最多允许 5 跳，防止重定向泄露 API Key。
- **抓包脱敏与错误映射**：`WireLogObserver` 自动将 `Authorization`、`x-api-key`、`x-goog-api-key` 请求头及敏感查询参数脱敏后写入 128 槽位的 `NetworkLogRing`（单条响应体抓包上限 `256 KiB`），并按错误域生成中文错误摘要。
