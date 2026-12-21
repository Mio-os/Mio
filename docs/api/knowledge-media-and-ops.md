> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：知识库（13）、记忆（11）、创作/语音/ComfyUI/视频（33）、媒体与 R2（10+2）、文件与助手资产（5）、备份恢复（5）、统计与孤儿清理（4）、Flow/日志可观测（10）共 **93 个端点**的全链路逻辑

# 知识库、记忆、多模态创作、媒体文件、备份与可观测 API（93 端点）

核心源码：[knowledge_memory.rs](../../core-rs/crates/mio-server/src/routes/knowledge_memory.rs) · [creation.rs](../../core-rs/crates/mio-server/src/routes/creation.rs) · [ops.rs](../../core-rs/crates/mio-server/src/routes/ops.rs) · [files.rs](../../core-rs/crates/mio-server/src/routes/files.rs) · [ops_backup.rs](../../core-rs/crates/mio-server/src/routes/ops_backup.rs) · [sync.rs](../../core-rs/crates/mio-server/src/routes/sync.rs) · [observability.rs](../../core-rs/crates/mio-server/src/routes/observability.rs)

---

## 一、知识库与长期记忆（`knowledge_memory.rs` 24 端点）

### 1.1 知识库子系统（13 端点，底层 `knowledge.db` 4 表 + `knowledge_chunk_fts5`）

| 方法与路径 | Handler | 端到端内部逻辑与失效域 |
|---|---|---|
| `GET /api/v1/knowledge/bases`<br>`GET /api/v1/knowledge/bases/{id}`<br>`PUT /api/v1/knowledge/bases/{id}`<br>`DELETE /api/v1/knowledge/bases/{id}` | `list/get/put/delete_knowledge_base` | `PUT` 经 `validate_knowledge_base` 校验 `topK∈[1,50]`、`threshold∈[0,1]`、`dimensions∈[1,65536]`；`DELETE` 事务内先删 `knowledge_chunk_fts5` 再删主表（外键级联清文档/源块/分块）；写删广 `Invalidate(KNOWLEDGE)` |
| `GET /api/v1/knowledge/bases/{id}/documents`<br>`GET /api/v1/knowledge/documents/{docId}/source`<br>`PATCH /api/v1/knowledge/documents/{docId}/name`<br>`DELETE /api/v1/knowledge/documents/{docId}` | `list_documents`<br>`read_document_source`<br>`rename_document`<br>`delete_document` | `source` 按 `part ASC` 拼接 512 KiB 原文件分片并自动识别 DOCX/ZIP 魔数解正文；改名/删除广 `Invalidate(KNOWLEDGE)` |
| `POST /api/v1/knowledge/bases/{id}/documents` | `upload_document` | **同步完整入库链**：① 20 MiB 有界 Base64 解码 → ② 提取正文（DOCX 解 `word/document.xml` 硬限 **32 MiB** 防 Zip-Bomb、HTML 去标签、拒二进制/PDF）→ ③ Markdown 标题栈感知分块（~350 tok/块、50 重叠、附 `[doc > H1 > H2]` 前缀）→ ④ 若配 `embedding_model_id` 则每批 32 条远端向量化并校验维度（**失败/维度不符仍落盘但标 `FAILED`+`fail_reason`，绝不假报 `READY`**）→ ⑤ 单事务写入 4 表 + FTS5（CJK unigram+bigram）+ Flow 埋点 + `Invalidate(KNOWLEDGE)` |
| `POST /api/v1/knowledge/bases/{id}/search` | `search_knowledge_base` | Query 向量化（失败平滑降级纯 FTS5）→ 双路召回（FTS5 BM25 最多 64 词项 + 流式零拷贝 `f32` BLOB 精确余弦 Top-K）→ 加权 RRF 融合（`RRF_K=60`, 向量 `0.65` + 词法 `0.35`）→ 可选 `/rerank` 精排（失败回退 RRF）+ Flow 埋点 |
| `POST /api/v1/knowledge/bases/{id}/rebuild`<br>`GET /api/v1/knowledge/bases/{id}/stale-count`<br>`POST /api/v1/knowledge/documents/{docId}/retry` | `rebuild_knowledge_base`<br>`stale_count`<br>`retry_document` | `rebuild` 全量重建 FTS5 + 重新向量化；`stale-count` 统计缺/旧模型/旧维度分块数；`retry` 挂载 **RAII `IndexingStatusGuard`**（异常/取消自动从 `INDEXING` 回落 `FAILED` 防卡死），重做单文档 FTS5 与嵌入；写广 `Invalidate(KNOWLEDGE)` |

### 1.2 长期记忆子系统（11 端点，底层 `memory.db` 3 表）

| 方法与路径 | Handler | 端到端内部逻辑与边界 |
|---|---|---|
| `GET /api/v1/memory/files?scopeType=&scopeId=`<br>`GET /api/v1/memory/file?...`<br>`GET /api/v1/memory/non-global-scopes` | `list_memory_files`<br>`get_memory_file`<br>`list_non_global_scopes` | 按 `GLOBAL` / `WORKSPACE` 与 `PROFILE` / `COMPREHENSIVE` 查询；非全局作用域扫描 `DISTINCT` |
| `POST /api/v1/memory/{write,replace,append,fields,delete}` (5 端点) | `write/replace/append/update_fields/delete_memory_file` | 全走文件名白名单（≤128 字禁路径符）+ **48 KiB 上限** + SHA-256 12-hex **CAS 乐观锁**（`ifVersion="new"` 仅建新；`replace` 要求严格命中 1 次；`fields` 合成 YAML Frontmatter）；**仅 `Success` 时发 `Invalidate(MEMORY, scope_id)`**。<br>**架构注意**：HTTP 层无 `memory_changes` 历史接口、无 `forget=true` 遗忘接口，也不写 `memory_changes`（该表仅由 AI 工具与回合后自动提炼器 `MemoryAutoExtractor` 写入） |
| `POST /api/v1/memory/{delete-scope,pin,reorder}` (3 端点) | `delete_memory_scope`<br>`pin_memory_file`<br>`reorder_memory_files` | `delete-scope` 单事务清 3 表；`pin` 置顶文件优先进系统提示词 48 KiB 注入预算；均发 `Invalidate(MEMORY)` |

---

## 二、语音、生图、ComfyUI 与视频异步创作（`creation.rs` 33 端点）

> **双存储隔离说明**：本节 33 个端点全部由 **`CreationProfileStore`** 托管（`mio.db` `media_profile`/`video_task` + `creation/comfy_jobs.json`）；而 AI 工具 `generate_image`/`generate_image_advanced` 走独立的 **`CreationService`**（`creation_tasks.json`），两端 ComfyUI 任务彼此不可见。

| 分域 | 端点列表 | 端到端执行逻辑与安全守卫 |
|---|---|---|
| **语音档案 & 6 ASR & 11 TTS & 3 PCM 流 & Gemini 克隆（7 端点）** | `GET/PUT /voice/profiles`<br>`POST /voice/asr/transcribe`<br>`POST /voice/tts/synthesize`<br>`POST /voice/tts/stream-pcm`<br>`POST /voice/gemini/{list,replicate}` | 档案存 `mio.db` `provider(VOICE)` + `model(TTS/ASR)`；ASR 限 25 MiB 支持 **6 协议**（OpenAI/MiMo/Qwen/DeepSeek/Doubao/StepFun）；TTS 支持 **11 协议**（+Gemini/MiniMax/Grok/ElevenLabs/FishAudio，Qwen 下载音频过 SSRF）；`stream-pcm` 支持 **3 协议**（OpenAI/MiMo/Gemini，2 字节采样对齐 + 64 MiB 上限）；Gemini 克隆遇网络抖动/5xx 返回 **`202 Accepted VOICE_UNCONFIRMED`** 避免重复计费；保存档案发 `Invalidate(VOICE)` |
| **图像档案 & 同步生图（6 端点）** | `GET/PUT /creation/image-profiles`<br>`GET .../image-profiles/{id}/access`<br>`DELETE .../image-profiles/{id}`<br>`POST /creation/image/{simple,advanced}` | `apiKey` 加密为 `sealedKey` 存 `media_profile(IMAGE)`，工作流按 SHA-256 去重外置 `comfy-workflows/image/<hash>.json`；`simple`/`advanced` 直接返回图像字节（不自动写 `MediaStore`，由前端另调 `/media/creations`），发 `Invalidate(MEDIA)` / `IMAGE_GEN` |
| **ComfyUI 校验与异步作业（6 端点）** | `POST /creation/comfy/{definitions,verify}`<br>`GET /creation/comfy/jobs`<br>`POST /creation/comfy/jobs/submit`<br>`GET .../jobs/{id}`<br>`POST .../jobs/{id}/resume` | `definitions`/`verify` 拉 `/object_info` 并逐节点校验 `class_type`；`submit` 强校验 **`same_origin` 防跨源偷密钥** → `comfy_graph` 展平子图/静音/旁路/随机 seed → `POST /prompt` → 派生 180 次后台轮询 Worker（下载 ≤16 图、单图 ≤20 MiB + 魔数校验 + 可选 R2 上传 + 落 `MediaStore` + `Arc::ptr_eq` 防旧 Worker 复活 + 发 `IMAGE_GEN`/`MEDIA`）。*(注：无 cancel/delete HTTP 路由)* |
| **视频档案 & 异步视频（14 端点）** | `GET/PUT/DELETE /creation/video-profiles*` (4)<br>`GET /creation/videos`<br>`GET .../profiles/{id}/{offer,workflow}`<br>`POST /creation/videos/submit`<br>`GET .../videos/{id}` / `.../find`<br>`POST .../videos/{id}/{stop,resume}`<br>`DELETE .../videos/{id}`<br>`GET .../videos/{id}/file` | 支持 **Seedance / HappyHorse / OpenAiCompat** 3 协议；后台 Worker 120 次退避轮询 → SSRF + **128 MiB** 上限下载（仅同源带 Bearer）→ 视频魔数/Android `MediaMetadataRetriever` 验可读性 → 原子落盘 `creation/videos/{id}.mp4` → 发 `VIDEO_GEN`；`resume` 有 `remote_id` 直接续轮询不重复扣费；`/file` 支持 `Range` 206 流式播放 + `CSP: default-src 'none'; sandbox` |

---

## 三、媒体库、R2 云同步与安全文件服务（`ops.rs` 10 + `sync.rs` 2 + `files.rs` 5 端点）

| 方法与路径 | Handler | 端到端内部逻辑与安全防线 |
|---|---|---|
| `GET /api/v1/media/images`<br>`GET /api/v1/media/images/{storage,info}` *(在 `sync.rs`)* | `list_media` 等 | 列出图库（惰性读 64 KiB 补全宽高）、磁盘汇总与单图信息 |
| `POST /api/v1/media/upload`<br>`POST /api/v1/media/creations`<br>`POST /api/v1/media/images/delete` | `upload_media`<br>`publish_creation_media`<br>`delete_media` | 上传限 **32 MiB** + 魔数白名单（严拒 HTML/SVG/脚本）；`creations` 额外走 R2 SigV4 `put_if_absent`（失败降级本地不阻断）；删除同步清理 R2 对象；均发 `Invalidate(MEDIA)` |
| `GET /api/v1/media/settings`<br>`PUT /api/v1/media/settings/r2`<br>`POST /api/v1/media/settings/test`<br>`PATCH /api/v1/media/settings/cloud-output` | `get/connect/test/set_r2_*` | 绝不下发 AK/SK；校验 `<32hex>.r2.cloudflarestorage.com` + `check_bucket` 验通后加密落盘 `r2_settings.json`；配置变更发 `Invalidate(MEDIA)` |
| `GET /api/v1/media/sign?ref=`<br>`GET /api/v1/media/content?ref=&sig=` | `sign_media`<br>`serve_media_content` | 签发 **300s** HMAC-SHA256 免密直链；`/content` 支持 **R2 拉通回源自动修复本地缺失文件**（≤64 MiB）+ `ETag`/304 + 魔数双检防 XSS + 64 KiB `Range` 206 流式响应 |
| `GET /api/v1/files/{stat,text,raw}?path=`<br>`POST/GET /api/v1/assistants/{id}/asset/{kind}` | `file_{stat,text,raw}`<br>`upload/get_assistant_asset` | **4 层安全围栏**：① 触盘前拦 UNC/设备路径/NTFS ADS 防 SMB NTLM 泄漏 → ② `canonicalize` → ③ 17 内部 JSON + `.db`/`.key`/`.pem`/`.dpapi`/`.env` 黑名单 → ④ **`allowed_roots` 白名单（永不含裸 `data_dir`）**。`text` 限 2 MiB 拒二进制；`raw` 强制把 HTML/SVG/JS/PDF 降级 `attachment` + 沙盒 CSP；助手头像限 10 MiB 且下载锁死在 3 个资产目录内 |

---

## 四、ZIP v3 备份恢复、统计、孤儿清理与可观测性（`ops_backup.rs` 5 + `sync.rs` 4 + `observability.rs` 10 端点）

| 方法与路径 | Handler | 端到端内部逻辑与已知缺陷 |
|---|---|---|
| `GET /api/v1/backup/estimate`<br>`POST /api/v1/backup/{inspect,export,import,cancel}` | `estimate/inspect/export/import/cancel_backup` | 全局 `backup_lock` 互斥（并发返 `409`）+ `backup_cancel` 协作取消；上传限 **1 GiB** 流式落临时文件；导出用 **`VACUUM INTO` + `PRAGMA integrity_check`** 做一致库快照并按 `SectionHasher` 计算 SHA-256 打包 ZIP v3（条目 0 必为 `manifest.json`）；导入**严禁触碰运行中 SQLite**，先解压验防 Zip-Bomb（≤50k 项/≤1 GiB/拒软链与大小写碰撞）+ 校验库完整性 → 写入 `.pending_restore/ready.json` 返 `NeedsRestart` → 下次冷启开库前由 `apply_pending_restore_before_open` 带 `.mio-restore-rollback-*` 原子落盘回滚。<br>**【已定位 Bug】**：① `backup.rs:48` `BACKUP_DIRS` 误写 `"todo"` 而非 `"todos"` 导致待办漏备份；② `pause_restored_media_jobs_in_stage` 漏暂停 `creation/comfy_jobs.json` |
| `GET /api/v1/stats/{usage,storage}`<br>`GET /api/v1/storage/cleaner/scan`<br>`POST /api/v1/storage/cleaner/clean` | `get_{usage,storage}_stats`<br>`scan/clean_storage_orphans` | `usage` 按本地时区聚合今日/7日/30日/总计 + 30 天序列 + 助手/模型排行；`storage` 聚合媒体 + 附件 + DB `message_part`；清理器扫描上限 50k 项覆盖 4 类孤儿（插件残余、未引用上传附件、临时下载、已删会话日志），清理后发 `Invalidate(MEDIA)` |
| `GET /api/v1/flow/{snapshot,stream}?sessionId=` | `flow_snapshot`<br>`flow_stream` | `FlowTelemetryHub` 零订阅零开销，活跃边 TTL 300s，密钥自动脱敏；`/stream` 首帧推 `flow_snapshot` 后按 `seq` 推 `flow_signal`，**通道 `Lagged` 自动对比 diff 合成 `cancelled` 与补发边防止前端幽灵常亮边** *(注：无 `/flow/clear` 端点)* |
| `GET /api/v1/session-logs/snapshots/{hash}`<br>`GET /api/v1/session-logs/{sid}` / `/indexed`<br>`POST /api/v1/session-logs/{sid}/{page-before,detail}` | `get_prompt_snapshot`<br>`read/page_session_logs*` | `JsonlSessionLog` 16 MiB 轮转（留 5 片，单行限 4 MiB，代数防删后复活）；`PromptSnapshotStore` >8 KiB 自动 gzip；`/detail` 支持 `(segment,offset,bytes)` 直跳并在轮转漂移时自动按 `seq` 扫描兜底 |
| `GET /api/v1/network-logs`<br>`GET /api/v1/network-logs/{id}/request-body`<br>`DELETE /api/v1/network-logs` | `list/get/clear_network_logs` | 内存 128 槽 `NetworkLogRing`（单请求体截 256 KiB），覆盖 LLM/WebSearch/R2/MCP/Google 客户端；清空发 `Invalidate(NET_LOG)` |
