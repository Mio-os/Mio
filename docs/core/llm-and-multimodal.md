> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：5 协议流式解码、`DialectProfile` 4 级合并、`StreamDriver`、`NativeState`/`block_order`、Claude 世代能力矩阵、`ServerState` 续传与 `TracedHttpClient`

# LLM 协议方言、流式解码与服务端状态续传

本篇定义 Mio 对接主流大模型服务的协议层与流式解析引擎，横跨 `mio-llm`（36 文件 / 15.9K 行）与 `mio-model/{dialect*,provider*,thinking}`。

核心源码：[client.rs](../../core-rs/crates/mio-llm/src/client.rs) · [format/mod.rs](../../core-rs/crates/mio-llm/src/format/mod.rs) · [format/claude.rs](../../core-rs/crates/mio-llm/src/format/claude.rs) · [retry.rs](../../core-rs/crates/mio-llm/src/retry.rs) · [traced_http.rs](../../core-rs/crates/mio-llm/src/traced_http.rs) · [dialect_prep.rs](../../core-rs/crates/mio-kernel/src/runner/dialect_prep.rs) · [server_state.rs](../../core-rs/crates/mio-prompt/src/server_state.rs)

---

## 一、5 大原生协议与 `DialectProfile` 4 级合并

Mio 原生实现 **5 套完整流式协议**，全部共享单源词典 [provider_catalog.json](../specs/provider_catalog.json)（详细字段见 [provider-catalog-and-dialects.md](../specs/provider-catalog-and-dialects.md)）：

| 协议枚举 (`ProviderType`) | 默认端点 | 核心协议特征 |
|---|---|---|
| `OpenAI` | `/chat/completions` | 支持 `max_completion_tokens` / 旧代理 `max_tokens`、`system`/`developer` 角色、`reasoning_effort`、DeepSeek `reasoning_content`、`stream_options` |
| `OpenAIResponses` | `/responses` | 支持 `max_output_tokens`、加密推理回传（`includeEncryptedReasoning`）、`prompt_cache_retention`、`previous_response_id` 服务端状态链（29 天有效期） |
| `Claude` | `/messages` | 自动提示词缓存（Prompt Caching）、`thinking`/`redacted_thinking` 加密签名回放、`server_tool_use`、`pause_turn`（连续上限 8 次）、`FALLBACK_MAX_TOKENS = 16,384` |
| `Google` | `/v1beta/models/{id}:streamGenerateContent` | `x-goog-api-key`、`system_instruction`、Thought Signatures 原样回传 |
| `GeminiInteractions` | `/v1/interactions` | 可续传 SSE（`http_sse_resumable`）、`interactions_system_input`、`previous_interaction_id` 服务端状态链（6 天有效期） |

**`DialectProfile` 4 级确定性合并**（由低到高覆写）：
`1. 协议默认基线` → `2. dialectPreset（11 套官方预设）` → `3. Provider.protocolConfig 补丁` → `4. Model.capabilityConfig.dialect 补丁`（含 `$think` 模板参数映射与严格 `deny_unknown_fields` 校验）。

---

## 二、`StreamDriver` 归一化、工具流式增量与 `NativeState` 回放

1. **统一 `StreamDriver` 帧管线（[format/mod.rs](../../core-rs/crates/mio-llm/src/format/mod.rs)）**：
   - 将 5 套厂商 SSE 帧统一归一化为 `ChatStreamEvent`（`TextDelta`、`ThinkingDelta`、`ToolCallStart`、`ToolCallArgsDelta`、`ToolCalls`、`Usage`、`NativeBlocks`、`Done`、`Failed`）；
   - 在 `StreamDriver` 内部集中对 `tool_calls_acc` 按字节偏移求差，为全 5 协议自动提供零拷贝工具入参实时流（`ToolCallStart` + `ToolCallArgsDelta`）；
   - 流尾校验合法停机原因（如 Claude `end_turn` / `stop_sequence` / `tool_use` / `pause_turn` / `compaction`），非正常 EOF 判错而非静默成功。
2. **`NativeState` 与 `block_order` 原样回放**：
   - Claude 的 `thinking`、`redacted_thinking`、`server_tool_use`、`*_tool_result` 以及 OpenAI Responses / Gemini 原生块，在流结束时按 `content_block_start` 的真实 `index` 顺序记录 `block_order: Vec<BlockKind>` 并落库为 `ChatMessagePart::NativeState`；
   - **严格同源过滤（`canonical_provider_origin`）**：构造下轮请求时，仅当 `(protocol, canonical_provider_origin(provider_id, base_url), origin_model_id)` 完全一致时才原样回放 `NativeState` 与思考签名，切模型或换代理自动安全剥离防上游 400；
   - **Claude 未签名保护（[dialect_prep.rs](../../core-rs/crates/mio-kernel/src/runner/dialect_prep.rs)）**：检测到历史存在未签名的 `tool_use` 块时自动降级 `ThinkingWireMode::Omit`，避免 Anthropic 接口拒收；
   - **Claude 世代矩阵**：针对 Claude `<=4.5`、`4.7+`、`5+` 的思考开关、自适应思考、采样参数冲突在请求构建层按世代精确裁剪。

---

## 三、`ServerState` 服务端状态链续传与驱逐降级

源码：[server_state.rs](../../core-rs/crates/mio-prompt/src/server_state.rs) · [runner/stream.rs](../../core-rs/crates/mio-kernel/src/runner/stream.rs)

- 当方言开启 `serverStateMode = ChainedIfEligible`（OpenAI Responses / Gemini Interactions）时：
  1. 仅在 `step == 1` 校验前序锚点的 **`ancestorHash`**（确保中间没有任何历史消息被编辑、删除、压缩或改变）且未超过 `serverStateMaxAgeDays`（29 天 / 6 天），才发送增量历史 + `previous_response_id` / `previous_interaction_id`；
  2. **1-shot 窄错误自动回退**：若上游返回 400/404 提示锚点已过期/驱逐且尚未吐出可见增量，自动丢弃锚点回退为无状态全量历史重发一次；
  3. 用户经 `POST /sessions/{id}/edit` 编辑历史消息时，服务端会主动剥离该消息全部 `NativeState` 确保不会错误续传旧锚点。

---

## 四、`TracedHttpClient`、重试看门狗与安全约束

1. **停滞看门狗（[retry.rs](../../core-rs/crates/mio-llm/src/retry.rs)）**：
   - 首字节超时 `DEFAULT_FIRST_BYTE_TIMEOUT = 180s`、流空闲超时 `DEFAULT_STREAM_IDLE_TIMEOUT = 180s`（仅测真实网络活性，不限制长输出总耗时）；
   - `RetryPolicy.max_retries = 5`（受 `contractGate` 强锁），指数退避重试期间推送 `RetryDto` 至前端；仅在未输出可见文本前重试，已开始吐字后绝不重复发包。
2. **安全重定向与抓包脱敏（[traced_http.rs](../../core-rs/crates/mio-llm/src/traced_http.rs)）**：
   - `LlmClient` 重定向硬锁「同主机 + 同端口 + 禁止 HTTPS→HTTP 降级 + 最多 5 跳」，防 3xx 偷取 API Key；
   - `WireLogObserver` 自动将 `Authorization`/`x-api-key`/`x-goog-api-key` 及查询敏感参数打码后写入 128 槽 `NetworkLogRing`（响应抓包封顶 `256 KiB`），并按域映射可读中文错误摘要。
