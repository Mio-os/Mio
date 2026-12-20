# 多模态创作、媒体存储与语音链路（按功能文件簇映射）

> **状态**：CANONICAL · **最后核对**：2026-12-20 · **覆盖范围**：Rust（`mio-llm` / `mio-kernel` / `mio-server`）/ Android（`feature/{creation,imagegen,videogen,voice}` / `platform/android/audio`）/ Desktop（`features/creation` / `features/provider` / `shared/voice`）

本文按**逻辑功能文件簇**梳理图像/视频创作、ComfyUI 编排、R2 云媒体同步、内部媒体引用解析及 ASR/TTS 语音全链路的文件归属、依赖方向与不变量；底层 LLM 线协议详见 [llm-and-multimodal.md](llm-and-multimodal.md)。

---

## 1. 功能文件簇总览

| 功能簇 | 核心职责 | Rust 权威落点 | 客户端对应落点 |
|---|---|---|---|
| **A. 生图/生视频与 ComfyUI 协议簇** | OpenAI / Gemini / ComfyUI Canvas 图编译、严格图片魔数验真与流式视频落盘 | `core-rs/crates/mio-llm/src/{multimodal.rs,multimodal_comfy.rs,multimodal_video.rs,media_io.rs,comfy_graph/}` | `core/comfy/` · `client/comfyeditor/` · `desktop/src/shared/utils/mediaProtocolSpecs.ts` |
| **B. 创作任务编排与后台 Worker 簇** | 图库/视频/ComfyUI 配置管理、持久化任务队列、断点恢复、AI 创作工具与 HTTP 路由 | `core-rs/crates/mio-kernel/src/{creation.rs,creation_http.rs,creation_profiles.rs,creation_profile_comfy.rs,creation_profile_video.rs,creation_profile_io.rs,creation_tools.rs,creation_workers.rs,creation_video_worker.rs}` · `core-rs/crates/mio-server/src/routes/creation.rs` | Android `feature/{creation,imagegen,videogen}` · Desktop `desktop/src/features/creation/` & `features/provider/{ImageProvidersSection,VideoProvidersSection}.tsx` |
| **C. 媒体库、R2 云回源与 LLM 内联簇** | 本地内容哈希媒体库、`mio-image://v1/` 签名与解析、Cloudflare R2 SigV4 上传/回源、历史旧图滞回逐出 | `core-rs/crates/mio-kernel/src/{media.rs,r2_media.rs,media_resolve.rs}` · `core-rs/crates/mio-server/src/routes/ops.rs` | Android `client/mediaview/` · Desktop `desktop/src/shared/media/` & `features/data/MediaSection.tsx` |
| **D. 语音输入（ASR）与朗读（TTS）簇** | 6 类 ASR 识别、11 类 TTS 合成（含 Gemini 音色复刻与流式 PCM）、客户端录音与分段播放 | `core-rs/crates/mio-llm/src/{voice_asr.rs,voice_tts.rs,voice_tts_parse.rs}` · `core-rs/crates/mio-db/src/voice_profiles_db.rs` | Android `platform/android/audio/` & `feature/voice/` · Desktop `desktop/src/shared/voice/voiceRuntime.ts` & `features/provider/VoiceProvidersSection.tsx` |

---

## 2. 核心文件簇明细与不变量

### 2.1 生图/生视频与创作 Worker 簇（`creation*.rs`）
- **[creation.rs](../../core-rs/crates/mio-kernel/src/creation.rs)**：创作总服务入口，串联图片生成、图库落盘、任务表上限淘汰与 SSE `invalidate(creation)` 广播。
- **[creation_profiles.rs](../../core-rs/crates/mio-kernel/src/creation_profiles.rs)** + **[creation_profile_comfy.rs](../../core-rs/crates/mio-kernel/src/creation_profile_comfy.rs)** + **[creation_profile_video.rs](../../core-rs/crates/mio-kernel/src/creation_profile_video.rs)** + **[creation_profile_io.rs](../../core-rs/crates/mio-kernel/src/creation_profile_io.rs)** + **[comfy_graph/nodes.rs](../../core-rs/crates/mio-llm/src/comfy_graph/nodes.rs)** + **[comfy_graph/execution.rs](../../core-rs/crates/mio-llm/src/comfy_graph/execution.rs)**：管理图像/ComfyUI（Canvas 图节点编译与参数校验）/视频渠道档案与任务表；`stop_video_task` 仅允许从 `QUEUED`/`RUNNING` 迁至 `PAUSED`，绝不覆写已终态记录。
- **[creation_workers.rs](../../core-rs/crates/mio-kernel/src/creation_workers.rs)** + **[creation_video_worker.rs](../../core-rs/crates/mio-kernel/src/creation_video_worker.rs)**：异步后台轮询与下载管线；MP4 落盘与编解码探测走 `tokio::fs` + `spawn_blocking`，不阻塞 Tokio 工作线程。
- **[creation_http.rs](../../core-rs/crates/mio-kernel/src/creation_http.rs)**：语音列表/Gemini 音色复刻与外部创作请求统一走 `TracedHttpClient` + `text_capped` / `json_capped` / `read_error_body` 封顶，确保全量进入网络抓包日志且防大响应 OOM。
- **[routes/creation.rs](../../core-rs/crates/mio-server/src/routes/creation.rs)**：暴露图像/视频/ComfyUI/语音路由，视频下载统一走 64 KiB `stream_file_range` + `nosniff` + 沙箱 CSP。

### 2.2 媒体库、R2 与 LLM 多模态预备簇（`media*.rs` / `r2_media.rs`）
- **[media.rs](../../core-rs/crates/mio-kernel/src/media.rs)**：本地内容寻址媒体仓库，支持去重落盘、索引维护与存储清理。
- **[r2_media.rs](../../core-rs/crates/mio-kernel/src/r2_media.rs)**：Cloudflare R2 S3 SigV4 签名与双向同步；凭据走 `enc:v1:` 加密存储。
- **[media_io.rs](../../core-rs/crates/mio-llm/src/media_io.rs) · [media_resolve.rs](../../core-rs/crates/mio-kernel/src/media_resolve.rs)**：唯一发往 LLM 前的多模态与本地附件文档预备流水线（`prepare_outgoing_messages` + `read_authorized_local_document_snippet`）：先按模型 `Modality::Image` 过滤，再执行 `10 -> 4` 历史旧图滞回逐出保护 KV-Cache 前缀，最后经 `allowed_roots` 目录围栏 + 单源 `is_denied_internal_file` 敏感文件黑名单 + 20 MiB 图片硬上限 / 128 KiB 文本附件上限与完整魔数嗅探安全读取，严禁任意路径透传读盘（由 `hygieneGate[H15]` 机械锁死）。

### 2.3 语音 ASR/TTS 与端侧音轨簇
- **Rust 内核**：[voice_asr.rs](../../core-rs/crates/mio-llm/src/voice_asr.rs)（6 类 ASR）、[voice_tts.rs](../../core-rs/crates/mio-llm/src/voice_tts.rs) 与 [voice_tts_parse.rs](../../core-rs/crates/mio-llm/src/voice_tts_parse.rs)（11 类 TTS + 流式音频分块）统一走声明式 `VoiceProtocol`（见 [voice_protocol.rs](../../core-rs/crates/mio-model/src/voice_protocol.rs)）。
- **Android 原生音频插头**：[AudioRecorder.kt](../../platform/android/audio/src/main/java/com/mine/mio/core/audio/AudioRecorder.kt)（16kHz 单声道 WAV，5 分钟 `MaxPcmBytes` 封顶防误录 OOM，`try/finally` + `NonCancellable` 确保异常或取消必释放麦克风句柄）与 [TtsPlaybackController.kt](../../platform/android/audio/src/main/java/com/mine/mio/core/audio/TtsPlaybackController.kt)（`SupervisorJob` 隔离电平计量协程 + `IllegalStateException` 守卫）。
- **桌面/Web 语音运行态**：[voiceRuntime.ts](../../desktop/src/shared/voice/voiceRuntime.ts) 统一管理录音与分段播报，显式上报 `audio.play()` 异常（不被 `speechGen` 竞态误吞）。
