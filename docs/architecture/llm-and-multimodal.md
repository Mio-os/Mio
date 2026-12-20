# LLM 协议适配、流式解析与多模态/语音通道

> **状态**：CANONICAL · **最后核对**：2026-12-20 · **覆盖范围**：Rust 真核（`mio-llm` / `mio-kernel`）与双端客户端

本篇定义 Mio Rust 真核的**五大 LLM 线协议编码/解码、声明式方言（`DialectProfile`）与单源目录（`provider_catalog.json`）、跨商无损状态回放（`NativeState` / `thought_signature`）与服务端链式续传、活性超时与重试策略、向量/重排、图像/视频/ComfyUI 创作与语音 ASR/TTS 流水线**。

---

## 1. 五大 LLM 线协议适配矩阵与声明式方言

Rust 真核通过动态 `Arc<ProtocolRegistry>` 统一驱动 5 种原生协议，均由单一声明式目录 [provider_catalog.json](../specs/provider_catalog.json) 生成三端元数据（Rust `provider_catalog.rs` / Kotlin `ProviderCatalogGenerated.kt` / TS `providerCatalog.generated.ts`），并在每轮出站前按 `ProtocolDefault <- Preset <- Provider.protocolConfig <- Model.capabilityConfig.dialect` 4 级合并为 `DialectProfile`。所有协议统一执行**前导系统提示词切分**（`partition_leading_system`：仅连续前导 `system`/`developer` 提至顶层，历史中/尾部系统消息原地转 `user <system-reminder>` 防 400 与断缓存），并通过 `$think` 模板深合并 `ThinkingConfig`：

| 协议 | 端点、鉴权与传输 | 2026 现代能力 / 思考与状态回传 | 软着陆禁调（`disable_tool_calls`） | 源码落点 |
|---|---|---|---|---|
| **OpenAI Chat Completions** | `POST {base}/chat/completions` · `Bearer`（可配 `auth_style`）· `stream: request.stream` · 按 `send_stream_options` 下发 `stream_options.include_usage` | 支持 `max_tokens`/`max_completion_tokens`、`system`/`developer`、`prompt_cache_key`、`reasoning_effort: "none"`、DeepSeek 全历史轮 `reasoning_content` 与 `completion_tokens_details.reasoning_tokens` | 保留 `tools[]` + `tool_choice: "none"` | [openai.rs](../../core-rs/crates/mio-llm/src/format/openai.rs) |
| **OpenAI Responses** | `POST {base}/responses` · `Bearer` · 默认无状态 `store: false`（可选 `ChainedIfEligible`）· 另支持 `/responses/compact` 与 WS `response.create` 帧构建 | `include: ["reasoning.encrypted_content"]` 正交 `reasoning.summary`、`truncation`、`prompt_cache_retention`（`in_memory`/`24h`）、内联 `context_management` 压缩、`previous_response_id` 增量 + 强制重发 `instructions`、`refusal`/`cancelled` 事件解析 | 保留 `tools[]` + `tool_choice: "none"` | [responses.rs](../../core-rs/crates/mio-llm/src/format/responses.rs) · [responses_ext.rs](../../core-rs/crates/mio-llm/src/format/responses_ext.rs) |
| **Anthropic Claude Messages** | `POST {base}/messages` · `x-api-key` + 可配 `anthropic-version`（`2023-06-01` / `2026-10-21`）+ `PromptCacheTtl`（`5m`/`1h`/`disabled` + Bedrock 块级回退）+ 去重 `anthropic-beta` | `strict_claude_2026_10` 无条件剥离采样参数、按世代矩阵（`<=4.5` / `4.7+` / `5+`）规范思考参数、无签名工具历史自动降级思考防 400、可配 `web_search` 版本与服务端 `compact` Beta、完整处理 8 种 `stop_reason`；兜底 `max_tokens = 16384` | 保留 `tools[]` + `tool_choice: {"type":"none"}` | [claude.rs](../../core-rs/crates/mio-llm/src/format/claude.rs) · [claude_request.rs](../../core-rs/crates/mio-llm/src/format/claude_request.rs) |
| **Google Gemini (`generateContent`)** | `POST {base}/{model}:streamGenerateContent?alt=sse` · `x-goog-api-key`（全接口禁用 `?key=` 查询参数防泄露） | 严格 `thinkingBudget` XOR `thinkingLevel`（支持 `xhigh`）、原生 `url_context`/`code_execution` 工具、`thoughtSignature` 落库与跨商缺失补 `"skip_thought_signature_validator"` | 保留 `tools[]` + `toolConfig.functionCallingConfig.mode = "NONE"` | [gemini.rs](../../core-rs/crates/mio-llm/src/format/gemini.rs) |
| **Google Gemini Interactions (GA)** | `POST {base}/interactions`（默认 `v1`，支持 `http_sse_resumable`、`GET ?stream=true&last_event_id=` 续流与 `POST .../cancel`） | GA `steps`/`step.*` 流式事件、默认 `store: false`（可选 `previous_interaction_id` 增量 + 重发 `system_input`）、`thinking_summaries`、原生 `google_search`/`url_context`/`code_execution` 与 `thought_signature` | 保留 `tools[]` + 工具禁调策略 | [gemini_interactions.rs](../../core-rs/crates/mio-llm/src/format/gemini_interactions.rs) · [gemini_interactions_ops.rs](../../core-rs/crates/mio-llm/src/format/gemini_interactions_ops.rs) |

### 跨商无损状态回放与服务端状态续传
- **零新列无损落盘**：`ChatMessagePart::NativeState { protocol, origin_provider_id, origin_model_id, payload, block_order }` 复用 `message_part.content`（超 131 KiB 自动走 `MessagePartBlobStore` 外置并无损回填，超 256 KiB 记结构化告警），`Tool.thought_signature` 复用 `message_part.signature`；搜索（`searchContent`）、统计（`stats.rs`）、插件边界、消息复制/编辑与三端气泡渲染一律跳过 `native_state` 零泄露。
- **精确溯源回放与防串台**：按规范化 `(protocol, len:provider_id@norm_url, origin_model_id)` 精确匹配才原样回放 `NativeState`（且携带 `block_order` 保持原块顺序）；跨商/跨模型切换自动剥离外源状态，保留可见正文与工具结果。
- **确定性服务端链式续传**：基于 SHA-256 `ancestorHash` 与 5 项不变量（模式开启、同源匹配、无编辑/分叉、`OpenAI <29d` / `Gemini <6d` TTL）决定是否附带 `previous_response_id` / `previous_interaction_id`；若上游因状态驱逐报错且尚未吐出首字，自动一次性回退无状态全量重发（[history.rs](../../core-rs/crates/mio-prompt/src/history.rs) · [server_state.rs](../../core-rs/crates/mio-prompt/src/server_state.rs) · [dialect_prep.rs](../../core-rs/crates/mio-kernel/src/runner/dialect_prep.rs)）。

---

## 2. 流式活性、重试、视觉窗口与线级抓包

| 机制 | 权威标准值 | 行为不变量与源码落点 |
|---|---|---|
| **活性超时** | 首字节 **`180s`** · 流空闲 **`180s`**（不设总时长硬顶） | 仅测真实网络/推理活性；EOF 未收协议终态标记一律报 `Failed`；工具参数流式期间实时透出 `ToolCallArgsDelta` 供观测（见 [tool-execution-semantics.md](tool-execution-semantics.md)），完整 JSON 校验统一在合法终态后批量执行（[retry.rs](../../core-rs/crates/mio-llm/src/retry.rs) · [client.rs](../../core-rs/crates/mio-llm/src/client.rs)） |
| **瞬时错误重试** | 最多 **`5`** 次 · 指数退避 `1s..30s` + `70–130%` 抖动 + 尊重 `Retry-After` 与 `x-should-retry` | 仅在 `emitted_content == false` 时重试 `408/429/500/502/503/504/529`/IO 错；`x-should-retry: false` 与 `429 enforced_spend_limit_reached` 一票否决立即停试；`400/401/402/403/404/422` 立即停试（[retry.rs](../../core-rs/crates/mio-llm/src/retry.rs)） |
| **历史视觉窗口** | 滞回批量逐出（高水位 **`10`** → 低水位 **`4`**）· 内联视频 `<= 4 MiB` | 无条件保留末条 `user` 全部图片；历史旧图 `<= 10` 张期间前缀零变异保 KV-Cache，超 `10` 张批量回落至最近 `4` 张（[mio-llm/src/util.rs](../../core-rs/crates/mio-llm/src/util.rs)） |
| **HTTP 线级抓包与分域错误** | `256 KiB` 文本 / `64 KiB` 错误 + 脱敏 8 头 & 10 查询参数；全外部响应经 `text_capped`/`json_capped` 封顶 | `format_http_error_for_domain` 按 `LlmProvider` / `McpServer` / `OAuth` 严格分域隔离错误文案，绝不向用户横幅裸露原始 JSON/HTML（[traced_http.rs](../../core-rs/crates/mio-llm/src/traced_http.rs) · [wire_trace.rs](../../core-rs/crates/mio-llm/src/wire_trace.rs)） |

---

## 3. 向量/重排、多模态创作、语音管道与功能文件簇

| 功能文件簇 | 能力规格与关键不变量 | 权威源码落点 |
|---|---|---|
| **协议编解码与传输簇** | 5 大协议格式驱动、方言合并、原生联网搜索流式解析（OpenAI 标注 / Gemini Grounding / Claude `server_tool_use` + `pause_turn` ≤ 8 次）、`TracedHttpClient` 与有界响应体读取。 | [client.rs](../../core-rs/crates/mio-llm/src/client.rs) · [format/registry.rs](../../core-rs/crates/mio-llm/src/format/registry.rs) · [format/transport.rs](../../core-rs/crates/mio-llm/src/format/transport.rs) · [sse.rs](../../core-rs/crates/mio-llm/src/sse.rs) · [headers.rs](../../core-rs/crates/mio-llm/src/headers.rs) · [traced_http.rs](../../core-rs/crates/mio-llm/src/traced_http.rs) · [wire_trace.rs](../../core-rs/crates/mio-llm/src/wire_trace.rs) |
| **Embedding & Rerank 簇** | 支持 OpenAI `/embeddings` 与 Gemini `:batchEmbedContents`（自动分批 `32`，`60s` 超时）；Rerank `45s` 超时 + 越界索引校验。 | [embeddings.rs](../../core-rs/crates/mio-llm/src/embeddings.rs) |
| **生图 / 生视频 / ComfyUI 创作簇** | 图像支持 OpenAI/Gemini/Ark/DashScope/ComfyUI；视频支持 OpenAI/Seedance/HappyHorse/ComfyUI（带媒体时长探针校验）；内置 ComfyUI Canvas/Subgraph 图编译器；R2 云媒体 AWS4-HMAC-SHA256 上传；内存创作历史封顶 `200` 条、所有后台轮询配 RAII `Drop` 守卫与取消令牌。 | [multimodal.rs](../../core-rs/crates/mio-llm/src/multimodal.rs) · [multimodal_comfy.rs](../../core-rs/crates/mio-llm/src/multimodal_comfy.rs) · [multimodal_video.rs](../../core-rs/crates/mio-llm/src/multimodal_video.rs) · [comfy_graph/mod.rs](../../core-rs/crates/mio-llm/src/comfy_graph/mod.rs) · [creation.rs](../../core-rs/crates/mio-kernel/src/creation.rs) · [creation_workers.rs](../../core-rs/crates/mio-kernel/src/creation_workers.rs) · [creation_video_worker.rs](../../core-rs/crates/mio-kernel/src/creation_video_worker.rs) · [r2_media.rs](../../core-rs/crates/mio-kernel/src/r2_media.rs) · [routes/creation.rs](../../core-rs/crates/mio-server/src/routes/creation.rs) |
| **语音 ASR（6 协议）与 TTS（11 协议）簇** | 完整覆盖 OpenAI/MiMo/Qwen/DeepSeek/Doubao/StepFun/Gemini/MiniMax/Grok/ElevenLabs/FishAudio 及流式 PCM；客户端侧由 Android [SpeechService.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/voice/SpeechService.kt) 与 Desktop [voiceRuntime.ts](../../desktop/src/shared/voice/voiceRuntime.ts) 负责分段播报与播放态控制。 | [voice_asr.rs](../../core-rs/crates/mio-llm/src/voice_asr.rs) · [voice_tts.rs](../../core-rs/crates/mio-llm/src/voice_tts.rs) · [voice_tts_parse.rs](../../core-rs/crates/mio-llm/src/voice_tts_parse.rs) · [voice_protocol.rs](../../core-rs/crates/mio-model/src/voice_protocol.rs) · [SpeechService.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/voice/SpeechService.kt) · [voiceRuntime.ts](../../desktop/src/shared/voice/voiceRuntime.ts) |
