> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：`comfy_graph` 节点图编译器、ComfyUI 双存储现状、3 协议视频异步 Worker、`media_io` 与 R2 SigV4 同步、6 ASR + 11 TTS + 3 PCM 流语音适配

# 多模态创作、媒体库、R2 云同步与语音引擎

核心源码：[comfy_graph/mod.rs](../../core-rs/crates/mio-llm/src/comfy_graph/mod.rs) · [multimodal.rs](../../core-rs/crates/mio-llm/src/multimodal.rs) · [multimodal_comfy.rs](../../core-rs/crates/mio-llm/src/multimodal_comfy.rs) · [multimodal_video.rs](../../core-rs/crates/mio-llm/src/multimodal_video.rs) · [voice_asr.rs](../../core-rs/crates/mio-llm/src/voice_asr.rs) · [voice_tts.rs](../../core-rs/crates/mio-llm/src/voice_tts.rs) · [creation.rs](../../core-rs/crates/mio-kernel/src/creation.rs) · [creation_profiles.rs](../../core-rs/crates/mio-kernel/src/creation_profiles.rs) · [creation_video_worker.rs](../../core-rs/crates/mio-kernel/src/creation_video_worker.rs) · [media.rs](../../core-rs/crates/mio-kernel/src/media.rs) · [r2_media.rs](../../core-rs/crates/mio-kernel/src/r2_media.rs)

---

## 一、ComfyUI 节点图编译器与双存储隔离现状

### 1.1 `comfy_graph` 画布编译器
支持三种工作流格式自动归一化并编译为 ComfyUI API Prompt：
1. LiteGraph / ComfyUI 画布 JSON（`nodes[]`）与可视化编辑格式（`positions` + `nodes{}`）→ 递归展平子图（深度上限 **16**）、穿透 `Reroute` 与 `PrimitiveNode`、剔除 `mode=2`（静音）与透传 `mode=4`（旁路）、为 `KSampler` 注入随机 `seed`；
2. 类型化参数绑定 + 单趟 `{{key}}` 模板替换（纯数字自动转 JSON Number，防二次注入）；
3. 校验阶段可结合 `GET {base}/object_info` 逐节点核验 `class_type` 合法性。

### 1.2 双存储现状（架构重要说明）
当前 Rust 真核内并存两套 ComfyUI 任务存储，彼此独立：
- **`CreationProfileStore`**（`data_dir/creation/comfy_jobs.json` + 密文凭据 `comfy_jobs_meta.json`，终态保留 200 条）：承载全部 HTTP 创作页路由（`/api/v1/creation/comfy/*`）与后台作业聚合（`/api/v1/background-jobs`、`job_*` 工具），工作流按 SHA-256 外置 `comfy-workflows/image/<hash>.json`。
- **`CreationService`**（`data_dir/creation_tasks.json` + 内存密文侧表 `task_secrets`，终态保留 200 条）：承载 AI 工具 `generate_image` / `generate_image_advanced` / `get_image_task`。
- **安全与边界**：两套提交链路均强制执行 **`same_origin` 同源守卫**防止跨源覆写 `baseUrl` 窃取已存 `api_key`；单次 ComfyUI 任务最多下载 **16 张**产出（单图 ≤ `20 MiB` + 图片/视频魔数校验）。注意 `CreationService` 180 次轮询超时目前静默退出且冷重启后不自动恢复轮询。

---

## 二、异步视频生成引擎（3 协议 + RAII Worker）

`CreationProfileStore` 将视频任务持久化在 `mio.db` `video_task` 表，产物落盘 `data_dir/creation/videos/{id}.mp4`：
- **3 种视频协议**：
  1. `Seedance`（火山方舟 `POST /contents/generations/tasks`）；
  2. `HappyHorse`（阿里通义 `POST /api/v1/services/aigc/video-generation/video-synthesis` + `X-DashScope-Async: enable`，`UNKNOWN` 映射终态 `expired`）；
  3. `OpenAiCompat`（`POST /videos/generations`）。
- **轮询、下载与防复活**：
  - 分段退避最多 **120 次**（1.5s / 3s / 6s，~11.3 分钟），连续 6 错置 `FAILED`，RAII `VideoWorkerGuard` 兜底意外退出；
  - 下载硬限 **`128 MiB`** + SSRF 安全重定向 + 仅同源附带 Bearer；经 `sniff_valid_video_mime` 及宿主机 `HostMediaCodecBackend::inspect_video`（Android `MediaMetadataRetriever`）验可读并写回时长与宽高；
  - 锁序固定 `video_cancels -> video_tasks` + `Arc::ptr_eq` 令牌比对防旧 Worker 复活已暂停/已删任务；`/resume` 存在 `remote_id` 时直接续轮询避免重复扣费。

---

## 三、`MediaStore`、`media_io` 与 Cloudflare R2 SigV4 同步

- **内容寻址存储**：`data_dir/media/media_<sha256[..16]>.<ext>` + `index.json`；上传硬限 `32 MiB` 且强制魔数白名单（严拒 HTML/SVG/脚本）。
- **R2 SigV4 引擎**：纯 Rust AWS4-HMAC-SHA256 签名（`region=auto`, `service=s3`, `UNSIGNED-PAYLOAD`），强制 HTTPS 与 `<32hex>.r2.cloudflarestorage.com` 域名、禁用重定向、单对象下载上限 `64 MiB`；创作发布采用 `If-None-Match: *` 幂等上传（失败降级纯本地）；`GET /api/v1/media/content` 在本地文件丢失时自动从 R2 **拉通回源并落盘修复**。
- **敏感文件黑名单（[media_io.rs](../../core-rs/crates/mio-llm/src/media_io.rs)）**：全局单源拦截 17 个内部 JSON 与 `.db`/`.key`/`.pem`/`.dpapi`/`.env` 等后缀，防止媒体/文件接口泄露凭据。

---

## 四、语音引擎（6 ASR + 11 TTS + 3 流式 PCM + 双端播放）

- **6 种 ASR 协议（25 MiB 上限）**：`OpenAICompat`（multipart）、`MiMo`、`Qwen`（DashScope `input_audio`）、`DeepSeek`（16-bit PCM WAV ≤120s）、`Doubao`（`X-Api-Status-Code` 静音识别）、`StepFun`（SSE `transcript.text.done`）。
- **11 种 TTS 协议（60s / 20 MiB 上限）**：上述 6 种 + `Gemini`（`/v1beta/interactions`）、`MiniMax`（`/t2a_v2` hex 解码）、`Grok`（`/tts`）、`ElevenLabs`（`xi-api-key`）、`FishAudio`；DeepSeek 流式 WAV 自动修补 RIFF/data 头长度，Qwen 音频 URL 过 SSRF 并自动升级阿里云 OSS 为 HTTPS。
- **3 种实时流式 PCM 协议（64 MiB 上限）**：`OpenAICompat`、`MiMo`、`Gemini`，跨帧奇字节暂存确保 16-bit 2 字节采样对齐。
- **Android 原生端**：`platform/android/audio`（`AudioRecorder` / `VoiceInputController` / `VoiceSampleDecoder`）与 `TtsPlaybackController` 按返回流自动分流 `PcmStreamPlayer`（低延迟流式 PCM）与 `SegmentPlayer`（分段音频）。
