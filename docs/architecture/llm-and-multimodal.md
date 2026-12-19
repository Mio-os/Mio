# LLM 协议适配、流式解析与多模态/语音通道

> **状态**：CANONICAL · **最后核对**：2026-12-19 · **覆盖范围**：Rust 真核 / Android & Desktop 外壳

本篇定义 Mio 公共核的**五大 LLM 线协议编码/解码、声明式方言（`DialectProfile`）与单源目录（`provider_catalog.json`）、跨商无损状态回放（`NativeState` / `thought_signature`）与服务端链式续传、活性超时与重试策略、向量/重排、图像/视频/ComfyUI 创作与语音 ASR/TTS 流水线**。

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

| 机制 | 统一标准值（双核对齐） | 行为不变量与源码落点 |
|---|---|---|
| **活性超时** | 首字节 **`180s`** · 流空闲 **`180s`**（不设总时长硬顶） | 仅测真实网络/推理活性；EOF 未收协议终态标记一律报 `Failed`，且全部工具 JSON 参数仅在合法终态后批量校验（[retry.rs](../../core-rs/crates/mio-llm/src/retry.rs) · `ChatStreamRepositoryImpl.kt`） |
| **瞬时错误重试** | 最多 **`5`** 次 · 指数退避 `1s..30s` + `70–130%` 抖动 + 尊重 `Retry-After` 与 `x-should-retry` | 仅在 `emitted_content == false` 时重试 `408/429/500/502/503/504/529`/IO 错；`x-should-retry: false` 与 `429 enforced_spend_limit_reached` 一票否决立即停试；`400/401/402/403/404/422` 立即停试（[retry.rs](../../core-rs/crates/mio-llm/src/retry.rs)） |
| **历史视觉窗口** | Rust 滞回批量逐出（高水位 `10` → 低水位 `4`）· JVM 固定 `6` · 内联视频 `<= 4 MiB` | 无条件保留末条 `user` 全部图片；Rust 历史旧图 `<= 10` 张期间前缀零变异保 KV-Cache，超 `10` 张批量回落至最近 `4` 张（[mio-llm/src/util.rs](../../core-rs/crates/mio-llm/src/util.rs) · `ChatRequestMedia.kt`） |
| **HTTP 线级抓包** | Rust：`256 KiB` 文本 / `64 KiB` 错误 + 脱敏 8 头 & 10 查询参数；JVM：`50` 条 / `64 MiB` 盘请求 / `500K` 响应 + 脱敏 `set-cookie`/`x-auth-token` 与查询参数密钥 | Rust [traced_http.rs](../../core-rs/crates/mio-llm/src/traced_http.rs) · [wire_trace.rs](../../core-rs/crates/mio-llm/src/wire_trace.rs)；JVM `NetworkDebugInterceptor.kt` |

---

## 3. 向量/重排、多模态创作与语音管道（双核现态对比）

| 子域 | Rust 核现态 | JVM 核现态 | 权威源码落点 |
|---|---|---|---|
| **Embedding & Rerank** | 支持 OpenAI `/embeddings` + Gemini `:batchEmbedContents`，自动分批 `32`，`60s`；Rerank `45s` + 越界校验 | 仅 OpenAI `/embeddings`（无分批），Rerank `60s` | [embeddings.rs](../../core-rs/crates/mio-llm/src/embeddings.rs) · `EmbeddingRepositoryImpl.kt` |
| **原生联网搜索解析** | 请求侧下发搜索工具 + 响应侧全线解析 OpenAI 标注、Gemini Grounding 与 Claude `server_tool_use`/`web_search_tool_result` 为流式 `SearchUpdate` / `ChatMessagePart::WebSearch`（`pause_turn` 连续上限 8 次） | 完整解析 OpenAI 标注、Gemini Grounding、Claude 3 轮/180s `pause_turn` 联网续跑 | [claude.rs](../../core-rs/crates/mio-llm/src/format/claude.rs) · [gemini.rs](../../core-rs/crates/mio-llm/src/format/gemini.rs) · `NativeSearchStream.kt` |
| **生图 / 生视频 / ComfyUI** | 图像支持 OpenAI/Gemini/Ark/DashScope/ComfyUI，视频支持通用/Seedance/HappyHorse/ComfyUI（带媒体时长探针校验）；**内置 ComfyUI Canvas/Subgraph 完整图编译器**（与 `{{var}}` 模板共存）；内存历史封顶 `200` | 5 协议高级生图（Gemini/OpenAI/Ark/DashScope/ComfyUI）+ 3 协议视频（Seedance/HappyHorse/ComfyUI + MP4 盒解析）+ 完整 ComfyUI Canvas/Subgraph 编译器与实时验证器 | [multimodal.rs](../../core-rs/crates/mio-llm/src/multimodal.rs) · [multimodal_comfy.rs](../../core-rs/crates/mio-llm/src/multimodal_comfy.rs) · [creation.rs](../../core-rs/crates/mio-kernel/src/creation.rs) · [ComfyWorkflow.kt](../../core/comfy/src/main/java/com/mine/mio/core/comfy/ComfyWorkflow.kt) · `AdvancedImageRouter.kt` |
| **R2 云媒体 & Vercel** | AWS4-HMAC-SHA256 R2 签名（仅创作画廊上传）+ Vercel 网关 | 同构 R2 签名（额外支持对话图外链中转）+ Vercel 网关 | [r2_media.rs](../../core-rs/crates/mio-kernel/src/r2_media.rs) · `R2Client.kt` |
| **语音 ASR（6 协议）与 TTS（11 协议）** | 全线协议对齐（含 OpenAI/MiMo/Qwen/DeepSeek/Doubao/StepFun/Gemini/MiniMax/Grok/ElevenLabs/FishAudio），另支持 OpenAI 流式 PCM；无服务端分段与缓存 | 全线协议对齐 + 完整 `SpeechService`、`TextSegmenter`（段/句/子句/代理对安全切分）与 `SpeechSoundCacheImpl` / `PcmWavCache` | [voice_asr.rs](../../core-rs/crates/mio-llm/src/voice_asr.rs) · [voice_tts.rs](../../core-rs/crates/mio-llm/src/voice_tts.rs) · [SpeechService.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/voice/SpeechService.kt) · `TtsRepositoryImpl.kt` |
