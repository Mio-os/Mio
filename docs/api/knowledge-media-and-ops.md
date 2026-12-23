> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：知识库、长期记忆、语音与多模态创作、媒体库与 R2 同步、文件访问、备份恢复、统计清理与运行日志接口

# 知识库、记忆、多模态创作、媒体与运维接口

本篇涵盖知识库、长期记忆、语音与多模态异步创作、媒体库与 Cloudflare R2 同步、受控文件访问、ZIP v3 备份恢复、用量与孤儿清理以及 Flow / 会话 / 网络日志接口。

核心源码：[knowledge_memory.rs](../../core-rs/crates/mio-server/src/routes/knowledge_memory.rs) · [creation.rs](../../core-rs/crates/mio-server/src/routes/creation.rs) · [ops.rs](../../core-rs/crates/mio-server/src/routes/ops.rs) · [files.rs](../../core-rs/crates/mio-server/src/routes/files.rs) · [ops_backup.rs](../../core-rs/crates/mio-server/src/routes/ops_backup.rs) · [sync.rs](../../core-rs/crates/mio-server/src/routes/sync.rs) · [observability.rs](../../core-rs/crates/mio-server/src/routes/observability.rs)

---

## 一、知识库与长期记忆（`knowledge_memory.rs`）

### 1.1 知识库接口（底层为 `knowledge.db` 4 张表与 `knowledge_chunk_fts5`）

| 方法与路径 | Handler | 内部逻辑与失效广播 |
|---|---|---|
| `GET /api/v1/knowledge/bases`<br>`GET /api/v1/knowledge/bases/{id}`<br>`PUT /api/v1/knowledge/bases/{id}`<br>`DELETE /api/v1/knowledge/bases/{id}` | `list/get/put/delete_knowledge_base` | `PUT` 经 `validate_knowledge_base` 校验 `topK∈[1,50]`、`threshold∈[0,1]`、`dimensions∈[1,65536]`；`DELETE` 在事务内先删 `knowledge_chunk_fts5` 再删主表（外键级联清理文档、源分片与文本块）；写删广播 `Invalidate(KNOWLEDGE)` |
| `GET /api/v1/knowledge/bases/{id}/documents`<br>`GET /api/v1/knowledge/documents/{docId}/source`<br>`PATCH /api/v1/knowledge/documents/{docId}/name`<br>`DELETE /api/v1/knowledge/documents/{docId}` | `list_documents`<br>`read_document_source`<br>`rename_document`<br>`delete_document` | `source` 按 `part ASC` 拼接 512 KiB 原始分片，识别到 DOCX / ZIP 魔数时自动解析正文；改名与删除广播 `Invalidate(KNOWLEDGE)` |
| `POST /api/v1/knowledge/bases/{id}/documents` | `upload_document` | 同步执行 5 步入库链路（见表后说明），完成后记录 Flow 埋点并广播 `Invalidate(KNOWLEDGE)` |
| `POST /api/v1/knowledge/bases/{id}/search` | `search_knowledge_base` | 先对查询词向量化（失败时降级为纯 FTS5）→ 双路召回（FTS5 BM25 最多 64 词项 + 流式零拷贝 `f32` BLOB 精确余弦 Top-K）→ 加权 RRF 融合（`RRF_K=60`，向量权重 `0.65` + 词法权重 `0.35`）→ 可选调用 `/rerank` 精排（失败回退 RRF 结果）并输出 Flow 埋点 |
| `POST /api/v1/knowledge/bases/{id}/rebuild`<br>`GET /api/v1/knowledge/bases/{id}/stale-count`<br>`POST /api/v1/knowledge/documents/{docId}/retry` | `rebuild_knowledge_base`<br>`stale_count`<br>`retry_document` | `rebuild` 全量重建 FTS5 索引并重新计算嵌入；`stale-count` 统计缺失向量或模型/维度过期的分块数量；`retry` 挂载 RAII `IndexingStatusGuard`（异常或取消时自动从 `INDEXING` 回退为 `FAILED`），重新生成单篇文档的 FTS5 与向量；写操作广播 `Invalidate(KNOWLEDGE)` |

`POST /api/v1/knowledge/bases/{id}/documents` 入库步骤：
1. 对上传内容执行 20 MiB 有界 Base64 解码。
2. 提取纯文本：DOCX 解压 `word/document.xml`（解压上限 32 MiB 防 Zip-Bomb），HTML 剥离标签，二进制与 PDF 文件直接拒绝。
3. 按 Markdown 标题栈切分文本块（约 350 tokens/块，重叠 50 tokens，块首注入 `[doc > H1 > H2]` 路径前缀）。
4. 若知识库配置了 `embedding_model_id`，按每批 32 条请求远端嵌入并核对向量维度；远端失败或维度不符时文档仍落库，但状态标记为 `FAILED` 并记录 `fail_reason`，不标记为 `READY`。
5. 单事务写入 4 张业务表与 FTS5（CJK unigram + bigram 分词）。

### 1.2 长期记忆接口（底层为 `memory.db` 3 张表）

| 方法与路径 | Handler | 内部逻辑与边界 |
|---|---|---|
| `GET /api/v1/memory/files?scopeType=&scopeId=`<br>`GET /api/v1/memory/file?...`<br>`GET /api/v1/memory/non-global-scopes` | `list_memory_files`<br>`get_memory_file`<br>`list_non_global_scopes` | 按 `GLOBAL` / `WORKSPACE` 与 `PROFILE` / `COMPREHENSIVE` 查询记忆文件；`non-global-scopes` 扫描 `DISTINCT` 非全局作用域 |
| `POST /api/v1/memory/{write,replace,append,fields,delete}` | `write/replace/append/update_fields/delete_memory_file` | 校验文件名白名单（≤128 字符、禁止路径分隔符）、单文件 48 KiB 上限与 SHA-256 12-hex CAS 乐观锁（`ifVersion="new"` 仅在不存在时创建；`replace` 要求目标片段精确匹配 1 次；`fields` 合成 YAML Frontmatter）；仅在返回 `Success` 时广播 `Invalidate(MEMORY, scope_id)` |
| `POST /api/v1/memory/{delete-scope,pin,reorder}` | `delete_memory_scope`<br>`pin_memory_file`<br>`reorder_memory_files` | `delete-scope` 单事务清空该作用域在 3 张表中的数据；`pin` 置顶文件在系统提示词 48 KiB 注入预算中优先排入；均广播 `Invalidate(MEMORY)` |

边界说明：HTTP 层不暴露 `memory_changes` 变更历史查询或 `forget=true` 遗忘接口，也不写入 `memory_changes` 表；该审计表仅由 AI 记忆工具与回合后自动提炼器 `MemoryAutoExtractor` 写入。

---

## 二、语音、生图、ComfyUI 与视频创作（`creation.rs`，路由前缀 `/api/v1`）

存储隔离说明：本节路由全部由 `CreationProfileStore` 托管（落盘于 `mio.db` 的 `media_profile` / `video_task` 表及 `creation/comfy_jobs.json`）；AI 内置工具 `generate_image` / `generate_image_advanced` 则使用独立的 `CreationService`（`creation_tasks.json`），两套 ComfyUI 任务队列互不共享。

- **语音档案、ASR、TTS 与音色克隆**：
  - 路由：`GET/PUT /voice/profiles`、`POST /voice/asr/transcribe`、`POST /voice/tts/synthesize`、`POST /voice/tts/stream-pcm`、`POST /voice/gemini/{list,replicate}`。
  - 档案存入 `mio.db` 的 `provider(VOICE)` 与 `model(TTS/ASR)`，更新后广播 `Invalidate(VOICE)`。
  - ASR 上传上限 25 MiB，支持 OpenAI、MiMo、Qwen、DeepSeek、Doubao、StepFun 6 种协议；TTS 支持上述协议及 Gemini、MiniMax、Grok、ElevenLabs、FishAudio 共 11 种协议（Qwen 音频回拉链接经 SSRF 校验）；`stream-pcm` 支持 OpenAI、MiMo、Gemini 3 种协议（按 2 字节采样对齐分帧，上限 64 MiB）。
  - Gemini 音色克隆遇到网络超时或上游 5xx 时返回 `202 Accepted`（错误码 `VOICE_UNCONFIRMED`），提醒前端核查以免重复扣费。
- **图像档案与同步生图**：
  - 路由：`GET/PUT /creation/image-profiles`、`GET /creation/image-profiles/{id}/access`、`DELETE /creation/image-profiles/{id}`、`POST /creation/image/{simple,advanced}`。
  - `apiKey` 加密为 `sealedKey` 存入 `media_profile(IMAGE)`，关联工作流按 SHA-256 去重外置到 `comfy-workflows/image/<hash>.json`；`simple` 与 `advanced` 直接返回图像字节（不自动写入 `MediaStore`，由前端按需调用 `/api/v1/media/creations` 归档），按需广播 `Invalidate(MEDIA)` 或 `IMAGE_GEN`。
- **ComfyUI 节点校验与异步作业**：
  - 路由：`POST /creation/comfy/{definitions,verify}`、`GET /creation/comfy/jobs`、`POST /creation/comfy/jobs/submit`、`GET /creation/comfy/jobs/{id}`、`POST /creation/comfy/jobs/{id}/resume`（注：无 cancel / delete HTTP 路由）。
  - `definitions` 与 `verify` 拉取远端 `/object_info` 并逐节点核对 `class_type`。
  - `submit` 校验 `same_origin` 防止跨源套取密钥，经 `comfy_graph` 展平子图、剔除静音/旁路节点并填充随机 seed 后调用 `POST /prompt`，随后启动最多 180 次轮询的后台 Worker（最多下载 16 张图、单图 ≤20 MiB，校验位图魔数，可选同步 R2 并写入 `MediaStore`，通过 `Arc::ptr_eq` 防止旧 Worker 覆盖新状态，完成后广播 `IMAGE_GEN` 与 `MEDIA`）。
- **视频档案与异步视频生成**：
  - 路由：`GET/PUT/DELETE /creation/video-profiles*`、`GET /creation/videos`、`GET /creation/video-profiles/{id}/{offer,workflow}`、`POST /creation/videos/submit`、`GET /creation/videos/{id}`、`GET /creation/videos/find`、`POST /creation/videos/{id}/{stop,resume}`、`DELETE /creation/videos/{id}`、`GET /creation/videos/{id}/file`。
  - 支持 Seedance、HappyHorse、OpenAiCompat 3 种协议；后台 Worker 执行最多 120 次退避轮询，成品下载经 SSRF 校验并限制 128 MiB 上限（仅同源请求附带 Bearer 令牌），通过视频容器魔数或 Android `MediaMetadataRetriever` 校验可读性后原子落盘至 `creation/videos/{id}.mp4`，广播 `VIDEO_GEN`。
  - `resume` 在已有 `remote_id` 时直接恢复轮询而不重新提交扣费；`/file` 支持 `Range` 206 流式播放并附加 `CSP: default-src 'none'; sandbox`。

---

## 三、媒体库、R2 云同步与安全文件服务（`ops.rs`、`sync.rs`、`files.rs`）

| 方法与路径 | Handler | 内部逻辑与安全策略 |
|---|---|---|
| `GET /api/v1/media/images`<br>`GET /api/v1/media/images/{storage,info}` | `list_media` 等 | 列出媒体图库（惰性读取文件头 64 KiB 补全宽高）、磁盘占用汇总与单图元数据（`storage` 与 `info` 位于 `sync.rs`） |
| `POST /api/v1/media/upload`<br>`POST /api/v1/media/creations`<br>`POST /api/v1/media/images/delete` | `upload_media`<br>`publish_creation_media`<br>`delete_media` | 上传上限 32 MiB 并执行位图魔数白名单校验（拒绝 HTML / SVG / 脚本）；`creations` 额外执行 R2 SigV4 `put_if_absent`（上传失败时保留本地文件不报错）；删除时同步清理 R2 对象；均广播 `Invalidate(MEDIA)` |
| `GET /api/v1/media/settings`<br>`PUT /api/v1/media/settings/r2`<br>`POST /api/v1/media/settings/test`<br>`PATCH /api/v1/media/settings/cloud-output` | `get/connect/test/set_r2_*` | 响应不回传 AK/SK；校验 `<32hex>.r2.cloudflarestorage.com` 端点格式并通过 `check_bucket` 连通性验证后加密写入 `r2_settings.json`；变更广播 `Invalidate(MEDIA)` |
| `GET /api/v1/media/sign?ref=`<br>`GET /api/v1/media/content?ref=&sig=` | `sign_media`<br>`serve_media_content` | `sign` 签发 300s 有效期的 HMAC-SHA256 免请求头直链；`content` 在本地文件缺失时支持从 R2 回源拉取并修复本地缓存（上限 64 MiB），提供 `ETag` / 304、魔数复检与 64 KiB `Range` 206 流式输出 |
| `GET /api/v1/files/{stat,text,raw}?path=`<br>`POST/GET /api/v1/assistants/{id}/asset/{kind}` | `file_{stat,text,raw}`<br>`upload/get_assistant_asset` | 文件读取依次经过 4 层校验：① 触盘前拦截 UNC、设备路径与 NTFS ADS（防止 Windows SMB NTLM 凭据外泄）；② `canonicalize` 解析真实路径；③ 拦截 17 个内部 JSON 文件及 `.db` / `.key` / `.pem` / `.dpapi` / `.env` 后缀；④ 校验路径必须落在 `allowed_roots` 白名单内（白名单不含裸 `data_dir`）。`text` 上限 2 MiB 且拒绝二进制；`raw` 将 HTML / SVG / JS / PDF 强制降级为 `attachment` + 沙箱 CSP；助手资产上传上限 10 MiB，读取限制在 3 个固定资产目录内 |

---

## 四、备份恢复、统计、孤儿清理与运行可观测（`ops_backup.rs`、`sync.rs`、`observability.rs`）

- **ZIP v3 备份与冷启恢复（`GET /api/v1/backup/estimate`、`POST /api/v1/backup/{inspect,export,import,cancel}`）**：
  - 全局通过 `backup_lock` 互斥（并发请求返回 `409`），支持 `backup_cancel` 协作取消；上传路由限制 `1 GiB` 并流式写入临时文件。
  - **导出**：对在线 SQLite 执行 `VACUUM INTO` 生成一致快照并运行 `PRAGMA integrity_check`，按 `SectionHasher` 计算各分区 SHA-256 后打包为 ZIP v3（归档第 0 项固定为 `manifest.json`）。
  - **导入**：不直接覆盖运行中的 SQLite，先在暂存区执行防 Zip-Bomb 解压（≤50,000 项、总计 ≤1 GiB、拒绝符号链接与大小写路径碰撞）及数据库完整性校验，通过后写入 `.pending_restore/ready.json` 并返回 `NeedsRestart`；下次冷启动打开数据库前由 `apply_pending_restore_before_open` 借助 `.mio-restore-rollback-*` 目录原子切换，失败自动回滚。
  - **已定位缺陷**：① `backup.rs:48` 的 `BACKUP_DIRS` 误写为 `"todo"`（实际目录为 `"todos"`），导致会话待办文件未被纳入备份；② `pause_restored_media_jobs_in_stage` 尚未暂停 `creation/comfy_jobs.json` 中的恢复态任务。
- **用量统计与存储孤儿清理（`GET /api/v1/stats/{usage,storage}`、`GET /api/v1/storage/cleaner/scan`、`POST /api/v1/storage/cleaner/clean`）**：
  - `usage` 按本地时区聚合今日、7 日、30 日、总计用量及 30 天日序列与助手/模型排行；`storage` 统计媒体库、附件目录与数据库 `message_part` 体积。
  - 清理器最多扫描 50,000 项，识别 4 类孤儿文件（卸载插件残余、未引用上传附件、临时下载残留、已删会话日志），执行清理后广播 `Invalidate(MEDIA)`。
- **Flow 实时链路遥测（`GET /api/v1/flow/{snapshot,stream}?sessionId=`）**：
  - `FlowTelemetryHub` 在无订阅者时零采集开销，活跃边 TTL 为 300s，载荷内密钥自动脱敏。
  - `/stream` 首帧推送 `flow_snapshot`，后续按 `seq` 推送 `flow_signal`；消费者发生 `Lagged` 时自动比对快照差异，合成 `cancelled` 信号并补发当前活跃边，防止前端拓扑边常亮残留（注：无 `/flow/clear` 路由）。
- **会话结构化日志与提示词快照（`GET /api/v1/session-logs/snapshots/{hash}`、`GET /api/v1/session-logs/{sid}`、`GET /api/v1/session-logs/{sid}/indexed`、`POST /api/v1/session-logs/{sid}/{page-before,detail}`）**：
  - `JsonlSessionLog` 按 16 MiB 单片轮转（保留最近 5 片，单行上限 4 MiB，带代数校验防止会话删除后在途写入复活目录）；`PromptSnapshotStore` 对 >8 KiB 的提示词快照自动 gzip 压缩。
  - `/detail` 支持按 `(segment, offset, bytes)` O(1) 定位读取，发生日志轮转偏移时自动回退为按 `seq` 扫描。
- **出站网络抓包环（`GET /api/v1/network-logs`、`GET /api/v1/network-logs/{id}/request-body`、`DELETE /api/v1/network-logs`）**：
  - 内存维护 128 槽 `NetworkLogRing`（单个请求体截断上限 256 KiB），覆盖 LLM、WebSearch、R2、MCP 与 Google 客户端出站请求；清空后广播 `Invalidate(NET_LOG)`。
