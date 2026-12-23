> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：`web_search_api` 动态联网搜索、网页抓取与垂直检索（12 件）、知识库（1 件）、长期记忆（4 件）及图像视频生成（5 件）工具说明

# 联网搜索、知识库、记忆与多模态创作工具（22 件静态 + 动态搜索）

本文档覆盖 10 个 `Deferred` 工具组，包含 22 件静态内置工具以及 `web_search_api` 组按已配置搜索服务动态注册的工具。本篇所有工具均为 `Tier = Deferred`、`Lock = None`、`mutates_workspace = false`、`ExecutionMode = Auto`。

相关源码：[web_search.rs](../../core-rs/crates/mio-tools/src/web_search.rs) · [web_search_tool.rs](../../core-rs/crates/mio-tools/src/web_search_tool.rs) · [web_grab.rs](../../core-rs/crates/mio-tools/src/web_grab.rs) · [google_tools.rs](../../core-rs/crates/mio-tools/src/google_tools.rs) · [vertical_search_tools.rs](../../core-rs/crates/mio-tools/src/vertical_search_tools.rs) · [video_vercel_tools.rs](../../core-rs/crates/mio-kernel/src/video_vercel_tools.rs) · [mio-knowledge/src/tools.rs](../../core-rs/crates/mio-knowledge/src/tools.rs) · [creation_tools.rs](../../core-rs/crates/mio-kernel/src/creation_tools.rs) · [creation.rs](../../core-rs/crates/mio-kernel/src/creation.rs)

---

## 一、工具元数据总览

| 分组 | 工具名 | Access | Occupancy | 超时 | 失效域 (`invalidate_scopes`) |
|---|---|---|---|---|---|
| `web_search_api` | 按服务动态注册（`{service.toolName}`） | `Read` | `ForegroundParallel` | 120s | `[]` |
| `webgrab` | `url_content` | `Read` | `ForegroundParallel` | 120s | `[]` |
| `google` | `google_{search,news,images,lens}` (4) | `Read` | `ForegroundParallel` *(注)* | 120s | `[]` |
| `moegirl` | `moegirl_{search,page,sections}` (3) | `Read` | `ForegroundParallel` | 120s | `[]` |
| `hanime` | `hanime_{search,details}` (2) | `Read` | `ForegroundParallel` | 120s | `[]` |
| `vercel_gateway` | `vercel_deepseek_{search,fetch}` (2) | `Read` | `ForegroundParallel` | 120s | `[]` |
| `knowledge` | `search_knowledge` | `Read` | `ForegroundParallel` | 120s | `[]` |
| `memory` | `memory_read` / `memory_edit` / `memory_{write,delete}` | `Read` / `Write` / `Change` | `Parallel` / `Exclusive` | 120s | `[]` / `["memory"]` |
| `image` | `generate_image` | `Write` | `ForegroundExclusive` | 330s | `["media"]` |
| `image_advanced` | `generate_image_advanced` / `get_image_task` | `Write` / `Read` | `BackgroundCapable` / `Parallel` | 330s / 120s | `["media"]` / `[]` |
| `video_generation` | `generate_video` / `get_video_task` | `Change` / `Read` | `BackgroundCapable` / `Parallel` | 330s / 120s | `["media"]` / `[]` |

> **注（`google_*` 并发边界）**：4 件 `google_*` 工具标记为 `ForegroundParallel` 且 `Lock = None`，同批次内调用多个 `google_*` 工具时会并发调用共享 `BrowserBackend` 打开与关闭标签页，未受 `ToolResourceLock::Browser` 串行隔离。

---

## 二、动态联网搜索、网页抓取与垂直搜索（动态 + 12 件静态）

### 1. `web_search_api` 动态搜索工具（`{service.toolName}`）

[web_search_tool.rs](../../core-rs/crates/mio-tools/src/web_search_tool.rs) 中的 `WebSearchToolProvider` 实现 `DynamicToolProvider` 接口，不再注册静态单工具 `web_search`：

- **动态注册规则**：将 `WebSearchStore` 中每条 `enabled = true` 且连接参数完整的搜索服务注册为归属 `web_search_api` 组的独立 `LOCAL` 工具，工具名取 `service.toolName`。未配置可用服务时该组暴露 `0` 件工具。
- **命名校验与优先级**：`toolName` 必须匹配 `^[A-Za-z][A-Za-z0-9_-]{0,63}$`（与 Android 端 `WebSearchToolNamePattern` 一致）；保存时拒绝与其他搜索服务大小写不敏感重名，也拒绝与静态内置工具（`TOOL_DESCRIPTORS`）重名；`ToolRegistry` 查询时静态内置工具优先级高于动态提供者。
- **描述覆写与热刷新**：默认描述格式为 `{displayName}（{引擎中文名}）：{description 或默认摘要}`，可通过 `PUT /api/v1/tools/descriptions` 按 `toolName` 单独覆写。增删改或启停搜索服务时，后端同步广播 `WEB_SEARCH`、`TOOL_CATALOG` 与 `TOOLS` 失效事件。客户端统一在「本地工具 → 搜索 → 网络搜索」下管理服务配置与工具描述。
- **调用参数**：`query*: string`，`limit?: int = 5`（`1..20`）；另通过 `extra_allowed_arg_keys` 兼容批量查询 `queries`（最多 4 条）与 `limit_per_query`。
- **执行与支持引擎**：
  - 执行前按 `service.id` 实时复查该服务是否仍处于启用且配置完整状态（停用或删除后调用直接报错）。
  - 支持 5 类引擎：`Zhipu`（需 `apiKey` 与 `zhipuEngine`，默认 `search_pro`）、`Brave`（需 `apiKey`，请求头 `X-Subscription-Token`）、`Exa`（需 `apiKey`，`contents.text.maxCharacters=500`）、`Deepseek`（需 `apiKey`）、`Searxng`（需合法 `http(s)` `instance_url`，禁止含 userinfo/query/fragment，允许 `localhost` 与 `127.0.0.1`）。
  - 使用 `TracedHttpClient` 请求（连接超时 12s，总超时 25s，响应体上限 `8 MiB`），单条摘要截断为 `400` 字符。服务配置保存在 `mio.db` 的 `server_setting(tool_settings/web_search_config)` 中（未经过 `ApiKeyCipher` 加密）。

### 2. `url_content`

- **参数**：`url*: string`（缺省协议时自动补 `https://`），`format?: "markdown" | "html" | "text"`（默认 `markdown`），`slice?: string`（`N` 或 `A-B`），`script?: string`（`line:a-b`、`/regex/[i]` 或 `regex:pat`，正则长度 `<= 512B`、DFA 上限 `256 KiB`）。
  - **已知 Schema 遗漏**：实现代码支持读取 `max_chars`（默认 `24,000`，范围 `500..64,000`），但未写入 `parameters_schema`，会被外层 `validate_known_args` 拦截，因此实际固定按 `24,000` 截断。
- **SSRF 与 TUN 代理兼容（[ssrf.rs](../../core-rs/crates/mio-llm/src/ssrf.rs)）**：同时校验 URL 字面量与异步 DNS `lookup_host` 解析出的全部 IP，拦截含 `userinfo@`、非 HTTP(S)、云元数据段 `169.254.0.0/16`、`localhost`/`.local`、回环地址、RFC1918 私网、CGNAT `100.64.0.0/10`、IPv6 ULA `fc00::/7`、IPv4-mapped 与 NAT64 地址；显式放行 `198.18.0.0/15` TUN Fake-IP 段以兼容本地透明代理。
- **抓取流程**：
  1. 若宿主机注入了 `WebGrabBackend`（目前仅 Android 注入离屏 WebView），通过 SSRF 检查后优先由 WebView 渲染抓取，失败或正文为空时回退纯 HTTP。
  2. 纯 HTTP 路径手动跟随最多 `6` 跳重定向（每跳重新执行 SSRF 校验，跨源时清空请求 Cookie），下载体积上限 `10 MiB`（超限截断）；遇到 `403` / `429` / `503` 时自动不带 Referer 请求站点根路径收集 `Set-Cookie` 并重试一次，最后转换格式并应用截断、`slice` 与 `script`。

### 3～6. `google_search` / `google_news` / `google_images` / `google_lens`

- **`google_search`**：参数 `query*`，`num_results? = 5`（`1..10`），`time_range?`（`past_hour` / `past_day` / `past_week` / `past_month` / `past_year`），`site?`，`page? = 1`（`1..10`），`language?`，`region?`。优先通过 `BrowserBackend` 打开结果页等待 1.5s 执行提取脚本；浏览器不可用或提取为空时回退纯 HTTP（响应上限 `4 MiB`，检测 `unusual traffic` / `/sorry/` 反爬页，Markdown 结果截断为 `6,000` 字）。
- **`google_news` / `google_images`**：参数 `query*`，`num_results? = 5`（`1..10`），分别请求 `tbm=nws` 与 `udm=2`（图片搜索在浏览器路径下等待 1.8s 提取 `/imgres` 原图与缩略图，回退路径扫描页面源码中的图片 URL）。
- **`google_lens`**：参数 `image_source? = "latest"`。
  - 公网 `http(s)` URL：请求 `lens.google.com/uploadbyurl`（CDP 优先，失败回退 HTTP）。
  - 本地或会话内图片：依赖 `WebGrabBackend`（仅 Android 支持），限制体积 `<= 8 MiB` 并校验图片魔数，按“`data:image;base64` → `MediaStore` / `allowed_roots` / 当前会话倒序最新 `ChatMessagePart::Image` → 工作区 `canonicalize` 安全路径”三级解析后，调用 JNI `google_lens_upload` 上传。

### 7～11. `moegirl_*`（3 件）与 `hanime_*`（2 件）

- **`moegirl_search`**（`keyword*`，`limit? = 5 (1..20)`）、**`moegirl_page`**（`pageid?` / `title?`，`max_length? = 2000 (200..32000)`）、**`moegirl_sections`**（`pageid?` / `title?`，`section_titles?` / `template_names?` [最多 32 项]，`max_length? = 5000 (200..32000)`）：请求 `moegirl.icu/api.php`（响应上限 `4 MiB`），支持章节目录解析与 `256 KiB` DFA 限额的模板提取。
- **`hanime_search`**（`query?`，`genre?`，`sort?`，`duration?`，`page? = 1`）、**`hanime_details`**（`video*`，支持纯数字 ID 或详情页 URL）：请求 `hanime1.me`，每次调用实时读取经 `ApiKeyCipher`（AES-256-GCM）解密的 `hanime_cookie`（剥离 `\r\n\0` 防止请求头注入）；识别 Cloudflare `cf-chl` / `Just a moment` 质询页并提示补充 `cf_clearance`；搜索结果去重后最多返回 24 条，详情接口解析 `<source>` 直链。

### 12～13. `vercel_deepseek_search` / `vercel_deepseek_fetch`

- **参数**：`search` 接收 `query*`（`1..=128` 字符）；`fetch` 接收 `url*`（`1..=8192` 字节，经 `validate_http_url` 校验且禁止包含 `@`）。
- **行为**：解密 `vercel_gateway_api_key` 后调用 `POST https://ai-gateway.vercel.sh/v1/chat/completions`（45s 超时，固定使用模型 `alibaba/qwen3.7-flash` 且设置 `tool_choice="required"`）。响应必须满足 `provider_metadata.gateway.gatewayToolCalls > 0`，否则返回 `UNCONFIRMED_EXECUTION` 错误拒绝采纳无工具执行证据的模型文本；对 `401` / `402` / `403` / `429` 映射明确的语义错误码。

---

## 三、知识库检索与长期记忆（5 件）

### 14. `search_knowledge`

- **参数**：`query*: string`，`kb_id?: string`（省略时回退当前会话 `EffectiveSessionConfig.knowledgeBaseId`）。
- **混合检索流程**（[knowledge_ops.rs](../../core-rs/crates/mio-kernel/src/knowledge_ops.rs) · [knowledge_search.rs](../../core-rs/crates/mio-knowledge/src/knowledge_search.rs)）：
  1. **查询向量生成**：若知识库配置了 `embedding_model_id`，请求远端嵌入接口并核对向量维度；接口报错或维度不一致时记录 warn 日志并自动降级为纯 FTS5 检索。
  2. **双路本地召回**：
     - FTS5 BM25 路：CJK 连续 `>= 2` 字切分 bigram、单字保留 unigram，去重后最多取 `64` 个词项拼装 `OR` 查询。
     - 余弦向量路（不依赖 USearch）：直接零拷贝读取 SQLite 中的 `f32` BLOB 计算精确余弦相似度（跳过 `NaN` / `Inf`），过滤 `>= kb.threshold` 后保留有界 Top-K。
  3. **加权 RRF 融合**：按 `RRF_K = 60.0`、`WEIGHT_VECTOR = 0.65`、`WEIGHT_LEXICAL = 0.35` 合并排序。
  4. **可选精排**：若配置了 `rerank_model_id` 且召回条数 `> 1`，调用 `/rerank` 接口重排（失败时保留 RRF 排序结果）。
- **提示词宏复用**：与系统提示词宏 `{{knowledge_retrieval}}`（第 0 步自动检索 Top 5）共用同一套 `KnowledgePipeline`。

### 15～18. `memory_read` / `memory_write` / `memory_edit` / `memory_delete`

- **存储约束**：记忆文件名长度 `<= 128` 字符，禁止含 `/`、`\`、`..`、`:` 或以 `.` 开头；单文件上限 `48 KiB`；版本号取 `SHA-256(content)` 前 12 位 hex；`scope="workspace"` 时固定绑定当前会话的 `ctx.workspace_id`，不可跨工作区读写。
- **`memory_read`**（`names?: string[]` [最多 20 项]，`scope?: "workspace" | "global"`，`category?: "comprehensive" | "profile"`）：
  - `names` 为空（目录清单模式）：未传 `scope` 且会话绑定了工作区时，同时列出工作区与全局记忆清单。
  - `names` 非空（全文读取模式）：`scope` 缺省回退为 `global`，`category` 缺省回退为 `comprehensive`；读取工作区记忆或用户画像时需显式传参。
- **`memory_write`**（`name*`，`content*`，`scope?`，`category?`，`if_version?` [新建传 `"new"`]，`source?`，`forget? = false`）与 **`memory_edit`**（`name*`，`old_str*`，`new_str? = ""`，`scope?`，`category?`，`if_version?`，`source?`，`forget? = false`）：
  - 采用 CAS 乐观锁，`if_version` 不匹配时返回 `Conflict` 并附带当前最新 `version` 与全文以便模型合并；`memory_edit` 要求 `old_str` 在目标文件中恰好命中 1 次。写入成功后记录 `memory_changes` 审计表并广播 `MEMORY` 失效。
- **`memory_delete`**（`name*`，`scope?`，`category?`，`if_version?`，`forget? = true`）：
  - 删除记录并写入 `memory_changes(forgotten=1)`，向后台 `MemoryAutoExtractor` 注入遗忘摘要列表（`list_forgotten_summaries`，上限 30 条），避免自动提炼器将用户要求遗忘的信息重新写回；此外只要当前回合调用过任意记忆写工具，后台自动提炼器就会跳过本轮提取。

---

## 四、图像与视频生成工具（5 件）

### 19. `generate_image`（同步生图，超时 `330s`）

- **参数**：`prompt*: string`，`model_id?`（按 `session -> global` 的 `imageModelId` → 首个已启用 `Image` 模型顺序回退），`size?`，`n? = 1`（`1..=4` 整数）。
- **行为**：同步等待生成完成（不转后台）。兼容 Google `:predict`（将 `size` 映射为 `aspectRatio`）与 OpenAI / Seedream / Wanx `/images/generations`（返回图片 URL 时经 `fetch_url_with_safe_redirects` 下载，最多 5 跳、上限 `20 MiB` 并校验图片魔数）。产物按配置可选上传 R2，随后写入 `MediaStore`、广播 `MEDIA` 失效并记入 `creation_tasks.json`（最多保留 200 条终态记录）。

### 20～21. `generate_image_advanced`（异步 ComfyUI）与 `get_image_task`

- **`generate_image_advanced` 参数**（全部可选，缺省按绑定配置回退）：`profile_id?`，`base_url?`（经 `validate_http_url` 校验），`workflow?: object`，`variables?: object`。
- **提交与后台轮询**：
  1. **同源密钥保护**：仅当最终请求的 `base_url` 与配置项 `baseUrl` 满足 `same_origin` 时才附带解密后的 `api_key`；密钥经 `ApiKeyCipher` 加密保存在内存侧表 `CreationService.task_secrets` 中，不写入持久化任务 DTO。
  2. **工作流编译与异步托管**：`compile_workflow_for_submit` 将 ComfyUI 画布格式 JSON 编译为 API Prompt（展开 `KSampler` 随机种子、`Reroute`、`PrimitiveNode`、静音/旁路节点与子图），执行单遍 `{{key}}` 变量替换（纯数字自动转为 JSON Number），请求 `POST {base_url}/prompt` 获取 `prompt_id`，写入 `creation_tasks.json` 后立即返回 `with_background_job(task_id)`（卡片进入 `BACKGROUNDED`）。
  3. **轮询与回执**：后台最多轮询 `180` 次（前 5 次间隔 1.5s，后 175 次间隔 3s，总计约 8 分 52 秒）；完成后拉取最多 `16` 张产出图片（单张 `<= 20 MiB`，校验图片魔数），上传 R2、写入 `MediaStore` 并广播 `MEDIA` 与 `IMAGE_GEN`，由 `bg_receipts` 原地更新卡片并唤醒会话；连续 6 次请求出错则标记为 `failed`。
- **`get_image_task`**（`task_id*`）：按 `session_id` 隔离查询 `CreationService`，若目标任务 `kind == "comfy"` 则同步触发一次 `poll_comfy_task`。
- **已知实现缺口**：
  1. `CreationService` 与 `job_*` 查询的 `CreationProfileStore` 分属两套存储，未互相打通；
  2. 轮询满 180 次仍未完成时协程直接退出，未将任务置为 `failed` 也未发送 `IMAGE_GEN` 事件；
  3. `get_image_task` 的工具描述声称可查视频任务，但实际无法查询 `generate_video` 任务（视频需使用 `get_video_task`）；进程重启后也不会自动恢复未完成的 `running` 轮询协程。

### 22～23. `generate_video`（异步视频生成）与 `get_video_task`

- **`generate_video` 参数**：`prompt*: string`，`profile_id?`（按 `session -> global -> list_video_profiles()[0]` 回退）。
- **后台 Worker 与回执流程**：
  - 任务写入 `CreationProfileStore`（持久化至 `mio.db` 的 `video_task` 表，内部加锁顺序固定为 `video_cancels -> video_tasks`），随即返回 `with_background_job(task.id)`。
  - 后台 Worker 绑定 RAII `VideoWorkerGuard`，支持火山 `Seedance`、阿里通义 `HappyHorse` 与 `OpenAiCompat` 三种协议，分段退避轮询最多 `120` 次（约 11.3 分钟），连续 6 次出错置为失败。
  - 视频文件下载经过 SSRF 校验与 `128 MiB` 体积限制（仅在与 API `same_origin` 时携带 Bearer Token，避免向第三方 CDN/OSS 泄露密钥），校验视频容器魔数并在 Android 上通过 `MediaMetadataRetriever` 校验可解码性，落盘至 `{data_dir}/creation/videos/{task_id}.mp4`。
  - 状态写回时通过 `Arc::ptr_eq` 校验 Worker 身份以防旧协程覆盖已暂停任务，终态广播 `VIDEO_GEN`，由 `bg_receipts` 原地回填卡片并投递 `bgjob:<task_id>` 回执唤醒会话。
- **`get_video_task`**（`task_id*`）：按 `owner = "session:{sid}"` 校验会话归属并返回内存中的任务状态快照（不主动发起远端轮询）。
