# LLM 协议适配、流式解析与多模态/语音通道

> **状态**：CANONICAL · **最后核对**：2026-12-16 · **覆盖范围**：Rust / JVM

本篇定义 Mio 公共核的**四大 LLM 线协议编码/解码、思考签名与软着陆规则、活性超时与重试策略、向量/重排、图像/视频/ComfyUI 创作与语音 ASR/TTS 流水线**。

---

## 1. 四大 LLM 线协议适配矩阵

双核统一支持 4 种原生协议，均执行**前导系统提示词切分**（`partition_leading_system`：仅连续前导 `system`/`developer` 提至顶层，历史中/尾部系统消息原地转 `user <system-reminder>` 防 400 与断缓存），并通过 `$think` 模板深合并 `ThinkingConfig`：

| 协议 | 端点与鉴权 | 思考 / 签名回传 | 软着陆禁调（`disable_tool_calls`） | 源码落点 |
|---|---|---|---|---|
| **OpenAI Chat Completions** | `POST {base}/chat/completions` · `Bearer` · `stream_options.include_usage` | `reasoning_effort` / `reasoning_content`（受 `thinking_passback` 控制） | 保留 `tools[]` + `tool_choice: "none"` | [openai.rs](../../core-rs/crates/mio-llm/src/format/openai.rs) · [OpenAiStreamFormat.kt](../../core/network/src/main/java/com/mine/mio/core/network/chat/OpenAiStreamFormat.kt) |
| **OpenAI Responses** | `POST {base}/responses` · `Bearer` · 无状态 `store: false` | `reasoning.effort` + `include: ["reasoning.encrypted_content"]` 原样回放 `NativeBlock` | 保留 `tools[]` + `tool_choice: "none"` | [responses.rs](../../core-rs/crates/mio-llm/src/format/responses.rs) · [OpenAiResponsesStreamFormat.kt](../../core/network/src/main/java/com/mine/mio/core/network/chat/OpenAiResponsesStreamFormat.kt) |
| **Anthropic Claude Messages** | `POST {base}/messages` · `x-api-key` + `anthropic-version: 2023-06-01` + `cache_control: ephemeral`（双核去重合并 `anthropic-beta`） | `thinking` (`adaptive`) + `signature`（追加 `signature_delta`）+ `redacted_thinking`；兜底 `max_tokens = 16384`；双核开启思考均自动剔除 `temperature`/`top_p` 且抬高 `max_tokens > budget_tokens` | 保留 `tools[]` + `tool_choice: {"type":"none"}` | [claude.rs](../../core-rs/crates/mio-llm/src/format/claude.rs) · [ClaudeStreamFormat.kt](../../core/network/src/main/java/com/mine/mio/core/network/chat/ClaudeStreamFormat.kt) |
| **Google Gemini** | `POST {base}/{model}:streamGenerateContent?alt=sse` · `x-goog-api-key`（全接口含列表拉取禁用 `?key=` 查询参数防泄露） | `thinkingConfig` + `thoughtSignature`（跨商/缺失时补官方兜底 `"skip_thought_signature_validator"`） | 保留 `tools[]` + `toolConfig.functionCallingConfig.mode = "NONE"` | [gemini.rs](../../core-rs/crates/mio-llm/src/format/gemini.rs) · [GeminiStreamFormat.kt](../../core/network/src/main/java/com/mine/mio/core/network/chat/GeminiStreamFormat.kt) |

---

## 2. 流式活性、重试、视觉窗口与线级抓包

| 机制 | 统一标准值（双核对齐） | 行为不变量与源码落点 |
|---|---|---|
| **活性超时** | 首字节 **`180s`** · 流空闲 **`180s`**（不设总时长硬顶） | 仅测真实网络/推理活性；EOF 未收协议终态标记一律报 `Failed`，且全部工具 JSON 参数仅在合法终态后批量校验（[retry.rs](../../core-rs/crates/mio-llm/src/retry.rs) · [ChatStreamRepositoryImpl.kt](../../core/network/src/main/java/com/mine/mio/core/network/chat/ChatStreamRepositoryImpl.kt)） |
| **瞬时错误重试** | 最多 **`5`** 次 · 指数退避 `1s..30s` + `70–130%` 抖动 + 尊重 `Retry-After` | 仅在 `emitted_content == false` 时重试 `408/429/500/502/503/504`/IO 错；`400/401/402/403/404/422` 立即停试（[LlmRetryPolicy.kt](../../core/agent/src/main/java/com/mine/mio/core/agent/runtime/LlmRetryPolicy.kt)） |
| **历史视觉窗口** | Rust 滞回批量逐出（高水位 `10` → 低水位 `4`）· JVM 固定 `6` · 内联视频 `<= 4 MiB` | 无条件保留末条 `user` 全部图片；Rust 历史旧图 `<= 10` 张期间前缀零变异保 KV-Cache，超 `10` 张批量回落至最近 `4` 张（[mio-llm/src/util.rs](../../core-rs/crates/mio-llm/src/util.rs) · [ChatRequestMedia.kt](../../core/network/src/main/java/com/mine/mio/core/network/chat/ChatRequestMedia.kt)） |
| **HTTP 线级抓包** | Rust：`256 KiB` 文本 / `64 KiB` 错误 + 脱敏 8 头 & 10 查询参数；JVM：`50` 条 / `64 MiB` 盘请求 / `500K` 响应 + 脱敏 `set-cookie`/`x-auth-token` 与查询参数密钥 | Rust [traced_http.rs](../../core-rs/crates/mio-llm/src/traced_http.rs) · [wire_trace.rs](../../core-rs/crates/mio-llm/src/wire_trace.rs)；JVM [NetworkDebugInterceptor.kt](../../core/network/src/main/java/com/mine/mio/core/network/debug/NetworkDebugInterceptor.kt) |

---

## 3. 向量/重排、多模态创作与语音管道（双核现态对比）

| 子域 | Rust 核现态 | JVM 核现态 | 权威源码落点 |
|---|---|---|---|
| **Embedding & Rerank** | 支持 OpenAI `/embeddings` + Gemini `:batchEmbedContents`，自动分批 `32`，`60s`；Rerank `45s` + 越界校验 | 仅 OpenAI `/embeddings`（无分批），Rerank `60s` | [embeddings.rs](../../core-rs/crates/mio-llm/src/embeddings.rs) · [EmbeddingRepositoryImpl.kt](../../core/network/src/main/java/com/mine/mio/core/network/embedding/EmbeddingRepositoryImpl.kt) |
| **原生联网搜索解析** | 请求侧下发搜索工具 + 响应侧全线解析 OpenAI 标注、Gemini Grounding 与 Claude `server_tool_use`/`web_search_tool_result` 为流式 `SearchUpdate` / `ChatMessagePart::WebSearch`（`pause_turn` 连续上限 8 次） | 完整解析 OpenAI 标注、Gemini Grounding、Claude 3 轮/180s `pause_turn` 联网续跑 | [claude.rs](../../core-rs/crates/mio-llm/src/format/claude.rs) · [gemini.rs](../../core-rs/crates/mio-llm/src/format/gemini.rs) · [NativeSearchStream.kt](../../core/network/src/main/java/com/mine/mio/core/network/chat/NativeSearchStream.kt) |
| **生图 / 生视频 / ComfyUI** | 图像支持 OpenAI/Gemini/Ark/DashScope/ComfyUI，视频支持通用/Seedance/HappyHorse/ComfyUI（带媒体时长探针校验）；**内置 ComfyUI Canvas/Subgraph 完整图编译器**（与 `{{var}}` 模板共存）；内存历史封顶 `200` | 5 协议高级生图（Gemini/OpenAI/Ark/DashScope/ComfyUI）+ 3 协议视频（Seedance/HappyHorse/ComfyUI + MP4 盒解析）+ 完整 ComfyUI Canvas/Subgraph 编译器与实时验证器 | [multimodal.rs](../../core-rs/crates/mio-llm/src/multimodal.rs) · [multimodal_comfy.rs](../../core-rs/crates/mio-llm/src/multimodal_comfy.rs) · [creation.rs](../../core-rs/crates/mio-kernel/src/creation.rs) · [ComfyWorkflow.kt](../../core/comfy/src/main/java/com/mine/mio/core/comfy/ComfyWorkflow.kt) · [AdvancedImageRouter.kt](../../core/network/src/main/java/com/mine/mio/core/network/imagegen/advanced/AdvancedImageRouter.kt) |
| **R2 云媒体 & Vercel** | AWS4-HMAC-SHA256 R2 签名（仅创作画廊上传）+ Vercel 网关 | 同构 R2 签名（额外支持对话图外链中转）+ Vercel 网关 | [r2_media.rs](../../core-rs/crates/mio-kernel/src/r2_media.rs) · [R2Client.kt](../../core/network/src/main/java/com/mine/mio/core/network/media/R2Client.kt) |
| **语音 ASR（6 协议）与 TTS（11 协议）** | 全线协议对齐（含 OpenAI/MiMo/Qwen/DeepSeek/Doubao/StepFun/Gemini/MiniMax/Grok/ElevenLabs/FishAudio），另支持 OpenAI 流式 PCM；无服务端分段与缓存 | 全线协议对齐 + 完整 `SpeechService`、`TextSegmenter`（段/句/子句/代理对安全切分）与 `SpeechSoundCacheImpl` / `PcmWavCache` | [voice_asr.rs](../../core-rs/crates/mio-llm/src/voice_asr.rs) · [voice_tts.rs](../../core-rs/crates/mio-llm/src/voice_tts.rs) · [SpeechService.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/voice/SpeechService.kt) · [TtsRepositoryImpl.kt](../../core/network/src/main/java/com/mine/mio/core/network/voice/TtsRepositoryImpl.kt) |
