> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：`comfy_graph` 节点图编译器、ComfyUI 双存储现状、三协议视频异步 Worker、`MediaStore` 与 R2 SigV4 同步、ASR/TTS 与流式 PCM 语音适配

# 多模态创作、媒体库、R2 云同步与语音引擎

核心源码：[comfy_graph/mod.rs](../../core-rs/crates/mio-llm/src/comfy_graph/mod.rs) · [multimodal.rs](../../core-rs/crates/mio-llm/src/multimodal.rs) · [multimodal_comfy.rs](../../core-rs/crates/mio-llm/src/multimodal_comfy.rs) · [multimodal_video.rs](../../core-rs/crates/mio-llm/src/multimodal_video.rs) · [voice_asr.rs](../../core-rs/crates/mio-llm/src/voice_asr.rs) · [voice_tts.rs](../../core-rs/crates/mio-llm/src/voice_tts.rs) · [creation.rs](../../core-rs/crates/mio-kernel/src/creation.rs) · [creation_profiles.rs](../../core-rs/crates/mio-kernel/src/creation_profiles.rs) · [creation_video_worker.rs](../../core-rs/crates/mio-kernel/src/creation_video_worker.rs) · [media.rs](../../core-rs/crates/mio-kernel/src/media.rs) · [r2_media.rs](../../core-rs/crates/mio-kernel/src/r2_media.rs)

---

## 1. ComfyUI 节点图编译器与双存储架构

### 1.1 `comfy_graph` 画布编译器
支持将三种工作流输入归一化并编译为 ComfyUI API Prompt：
1. **画布与可视化图展平**：兼容 LiteGraph / ComfyUI 画布 JSON（`nodes[]`）与可视化编辑格式（`positions` + `nodes{}`），递归展平子图（深度上限 16），穿透 `Reroute` 与 `PrimitiveNode`，剔除 `mode=2`（静音）节点、旁路透传 `mode=4` 节点，并为 `KSampler` 注入随机 `seed`。
2. **参数绑定与模板替换**：执行类型化参数绑定与单趟 `{{key}}` 占位替换（纯数字自动转为 JSON Number，单趟扫描避免二次模板注入）。
3. **节点类型预检**：校验阶段可请求 `GET {base}/object_info` 逐节点核验 `class_type` 是否存在。

### 1.2 双存储并存现状
当前 Rust 核心内并存两套相互独立的 ComfyUI 任务存储：
- **`CreationProfileStore`**：任务索引存于 `data_dir/creation/comfy_jobs.json`，加密凭据存于 `comfy_jobs_meta.json`（终态保留 200 条），工作流 JSON 按 SHA-256 外置到 `comfy-workflows/image/<hash>.json`。负责承载 HTTP 创作页路由（`/api/v1/creation/comfy/*`）及后台作业聚合（`/api/v1/background-jobs`、`job_*` 工具）。
- **`CreationService`**：任务存于 `data_dir/creation_tasks.json`，凭据保存在内存密文侧表 `task_secrets`（终态保留 200 条）。负责承载 AI 工具 `generate_image`、`generate_image_advanced` 与 `get_image_task`。
- **安全边界与已知限制**：两套提交入口均校验 `same_origin`，防止请求覆盖 `baseUrl` 将已存 `api_key` 发往第三方地址；单次 ComfyUI 任务最多下载 16 个产出文件（单文件 ≤ 20 MiB，校验图片/视频魔数）。`CreationService` 在轮询满 180 次超时后当前会静默退出，且进程重启后不自动恢复未完成轮询。

---

## 2. 异步视频生成引擎（三协议与 RAII Worker）

`CreationProfileStore` 将视频任务记录在 `mio.db` 的 `video_task` 表，生成产物保存至 `data_dir/creation/videos/{id}.mp4`。

### 2.1 支持协议
- **`Seedance`**：火山方舟 `POST /contents/generations/tasks`。
- **`HappyHorse`**：阿里通义 `POST /api/v1/services/aigc/video-generation/video-synthesis`（附 `X-DashScope-Async: enable`，远端 `UNKNOWN` 状态映射为终态 `expired`）。
- **`OpenAiCompat`**：OpenAI 兼容接口 `POST /videos/generations`。

### 2.2 轮询、下载与并发取消控制
- **分段退避轮询**：按 1.5s / 3s / 6s 分段退避，最多轮询 120 次（约 11.3 分钟），连续失败 6 次标记为 `FAILED`；由 RAII `VideoWorkerGuard` 兜底协程异常退出后的状态清理。
- **安全下载与元数据提取**：单视频下载上限 128 MiB，启用 SSRF 重定向校验且仅在同源时转发 `Bearer` 令牌；落盘后经 `sniff_valid_video_mime` 与宿主机 `HostMediaCodecBackend::inspect_video`（Android 端对应 `MediaMetadataRetriever`）校验可读性并写回时长与宽高。
- **防旧协程写回**：加锁顺序固定为 `video_cancels -> video_tasks`，配合 `Arc::ptr_eq` 令牌比对阻止旧 Worker 覆盖已暂停或已删除任务；调用 `/resume` 时若已存在 `remote_id` 则直接恢复轮询，避免重新提交造成重复扣费。

---

## 3. `MediaStore`、`media_io` 与 Cloudflare R2 SigV4 同步

- **内容寻址媒体库**：本地路径为 `data_dir/media/media_<sha256[..16]>.<ext>` 与 `index.json`；单文件上传上限 32 MiB，按文件魔数白名单校验（拒绝 HTML、SVG 与脚本文件）。
- **R2 SigV4 客户端**：纯 Rust 实现 AWS4-HMAC-SHA256 签名（`region=auto`、`service=s3`、`UNSIGNED-PAYLOAD`），限定 HTTPS 与 `<32hex>.r2.cloudflarestorage.com` 域名，禁用重定向，单对象下载上限 64 MiB。创作发布使用 `If-None-Match: *` 幂等上传（失败时降级为仅存本地）；`GET /api/v1/media/content` 在本地文件缺失时自动向 R2 回源拉取并写回本地磁盘。
- **敏感文件黑名单（[media_io.rs](../../core-rs/crates/mio-llm/src/media_io.rs)）**：集中拦截 17 个内部配置 JSON 文件及 `.db`、`.key`、`.pem`、`.dpapi`、`.env` 等后缀，防止媒体或文件接口读取宿主机凭据。

---

## 4. 语音引擎（6 ASR + 11 TTS + 3 流式 PCM）

- **6 种 ASR 协议（单次上限 25 MiB）**：`OpenAICompat`（multipart）、`MiMo`、`Qwen`（DashScope `input_audio`）、`DeepSeek`（16-bit PCM WAV，时长 ≤ 120s）、`Doubao`（通过 `X-Api-Status-Code` 识别静音）与 `StepFun`（SSE `transcript.text.done`）。
- **11 种 TTS 协议（60s 超时 / 20 MiB 上限）**：除上述 6 家外，支持 `Gemini`（`/v1beta/interactions`）、`MiniMax`（`/t2a_v2` hex 解码）、`Grok`（`/tts`）、`ElevenLabs`（`xi-api-key`）与 `FishAudio`。DeepSeek 流式 WAV 结束时自动回填 RIFF / `data` 头长度；Qwen 返回的音频 URL 经 SSRF 校验并自动将阿里云 OSS 链接升级为 HTTPS。
- **3 种实时流式 PCM 协议（64 MiB 上限）**：`OpenAICompat`、`MiMo` 与 `Gemini`，跨数据块自动暂存尾部奇数字节，保证 16-bit（2 字节）采样对齐。
- **Android 端采集与播放**：`platform/android/audio`（`AudioRecorder` / `VoiceInputController` / `VoiceSampleDecoder`）负责录音与波形采样；`TtsPlaybackController` 按返回音频格式自动分流至 `PcmStreamPlayer`（低延迟流式 PCM）或 `SegmentPlayer`（分段文件播放）。
