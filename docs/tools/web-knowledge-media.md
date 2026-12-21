> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：动态联网搜索（`web_search_api` 按服务动态注册）+ 网页抓取与垂直搜索（12 件静态）、知识库检索（1 件）、长期记忆（4 件）与图像/视频创作（5 件）共 22 件静态 + 动态联网搜索工具的完整逻辑与已知缺口

# 联网搜索、知识库、记忆与多模态创作工具（22 件静态 + 动态联网搜索）

本篇覆盖 10 个 Deferred 工具组（22 件静态内置工具 + `web_search_api` 按已配置搜索服务动态注册的独立工具）。全部均 `Tier = Deferred`、`Lock = None`、`mutates_workspace = false`、`ExecutionMode = Auto`。

核心源码：[web_search.rs](../../core-rs/crates/mio-tools/src/web_search.rs) · [web_search_tool.rs](../../core-rs/crates/mio-tools/src/web_search_tool.rs) · [web_grab.rs](../../core-rs/crates/mio-tools/src/web_grab.rs) · [google_tools.rs](../../core-rs/crates/mio-tools/src/google_tools.rs) · [vertical_search_tools.rs](../../core-rs/crates/mio-tools/src/vertical_search_tools.rs) · [video_vercel_tools.rs](../../core-rs/crates/mio-kernel/src/video_vercel_tools.rs) · [mio-knowledge/src/tools.rs](../../core-rs/crates/mio-knowledge/src/tools.rs) · [creation_tools.rs](../../core-rs/crates/mio-kernel/src/creation_tools.rs) · [creation.rs](../../core-rs/crates/mio-kernel/src/creation.rs)

---

## 一、工具元数据速查表

| 分组 | 工具名 | Access | Occupancy | 超时 | 失效域 (`invalidate_scopes`) |
|---|---|---|---|---|---|
| `web_search_api` | *按服务动态注册*（`{service.toolName}`） | `Read` | `ForegroundParallel` | 120s | `[]` |
| `webgrab` | `url_content` | `Read` | `ForegroundParallel` | 120s | `[]` |
| `google` | `google_{search,news,images,lens}` (4) | `Read` | `ForegroundParallel` *(注 1)* | 120s | `[]` |
| `moegirl` | `moegirl_{search,page,sections}` (3) | `Read` | `ForegroundParallel` | 120s | `[]` |
| `hanime` | `hanime_{search,details}` (2) | `Read` | `ForegroundParallel` | 120s | `[]` |
| `vercel_gateway` | `vercel_deepseek_{search,fetch}` (2) | `Read` | `ForegroundParallel` | 120s | `[]` |
| `knowledge` | `search_knowledge` | `Read` | `ForegroundParallel` | 120s | `[]` |
| `memory` | `memory_read` / `memory_edit` / `memory_{write,delete}` | `Read` / `Write` / `Change` | `Parallel` / `Exclusive` | 120s | `[]` / `["memory"]` |
| `image` | `generate_image` | `Write` | `ForegroundExclusive` | **330s** | `["media"]` |
| `image_advanced` | `generate_image_advanced` / `get_image_task` | `Write` / `Read` | **`BackgroundCapable`** / `Parallel` | **330s** / 120s | `["media"]` / `[]` |
| `video_generation` | `generate_video` / `get_video_task` | `Change` / `Read` | **`BackgroundCapable`** / `Parallel` | **330s** / 120s | `["media"]` / `[]` |

> *(注 1)*：**并发边界提醒**——`google_*` 4 件工具属 `ForegroundParallel` 且 `Lock = None`，同批多个 `google_*` 会并发操作同一 `BrowserBackend` 开/关标签页，未受 `ToolResourceLock::Browser` 串行化保护。

---

## 二、动态联网搜索、网页抓取与垂直搜索（动态 + 12 件静态）

### 1. `web_search_api` 动态注册搜索工具（`{service.toolName}`）
- **动态注册机制（[web_search_tool.rs](../../core-rs/crates/mio-tools/src/web_search_tool.rs)）**：
  - 不再存在硬编码静态单工具 `web_search`；`ToolRegistry` 挂载 `WebSearchToolProvider`（实现 `DynamicToolProvider`），把 `WebSearchStore` 中**每一条已启用（`enabled = true`）且连接配置完备的搜索服务**实时动态注册为归属 `web_search_api` 组的独立 `LOCAL` 工具（工具名 = `service.toolName`）。未配置任何可用服务时该分组暴露 `0` 件工具。
  - **命名与冲突守卫**：`toolName` 须匹配 `^[A-Za-z][A-Za-z0-9_-]{0,63}$`（对齐 Kotlin `WebSearchToolNamePattern`）；保存时拒绝与其他搜索服务大小写不敏感重名，且拒绝与任意静态内置工具（`TOOL_DESCRIPTORS`）重名；`ToolRegistry` 查询侧亦保证静态内置工具优先级高于动态提供者。
  - **描述与热刷新**：默认描述为 `{displayName}（{引擎中文名}）：{description 或默认摘要}`，支持通过 `PUT /api/v1/tools/descriptions` 按 `toolName` 覆写；新增、修改、启停或删除搜索服务时，后端同步广播 `WEB_SEARCH` + `TOOL_CATALOG` + `TOOLS` 失效事件，各端目录与模型 `tools[]` 实时生效。
  - **三端 UI 收口**：工具集合统一保持三源结构（`本地工具 / MCP 服务 / 插件管理`），搜索服务的增删改测与已注册工具描述编辑统一收口于「本地工具 → 搜索 → 网络搜索」。
- **参数**：`query*: string`, `limit?: int = 5` (`1..20`)；并经 `extra_allowed_arg_keys` 兼容多查询 `queries`（上限 4 条）与 `limit_per_query`。
- **执行与安全逻辑**：
  - 调用时按 `service.id` 实时复查服务是否仍处于启用且配置完备态（停用/删除后旧句柄 fail-closed 报错）；
  - 支持 5 引擎：`Zhipu`（必填 `apiKey` + `zhipuEngine`，默认 `search_pro`）、`Brave`（必填 `apiKey`，`X-Subscription-Token`）、`Exa`（必填 `apiKey`，`contents.text.maxCharacters=500`）、`Deepseek`（必填 `apiKey`）、`Searxng`（`instance_url` 必填合法 `http(s)` 且禁止 userinfo/query/fragment，允许 `localhost`/`127.0.0.1` 便于自建）；
  - `TracedHttpClient`（12s 连接 / 25s 总超时，响应上限 `8 MiB`），摘要截 `400` 字符。配置存于 `mio.db` `server_setting(tool_settings/web_search_config)`（未走 `ApiKeyCipher`）。

### 2. `url_content`
- **参数**：`url*: string`（无协议自动补 `https://`）, `format?: "markdown" | "html" | "text"` (默认 `markdown`), `slice?: string` (`N` 或 `A-B`), `script?: string` (`line:a-b` 或 `/regex/[i]` / `regex:pat`，正则 ≤512B / 256 KiB 防 ReDoS)。
  - **已知 Schema 拦截缺口**：代码虽读取 `max_chars`（默认 `24,000`，`500..64,000`），但未在 `parameters_schema` 声明，主循环 `validate_known_args` 会拒收该键，实际恒走 `24,000`。
- **SSRF / DNS / TUN 闸门（[ssrf.rs](../../core-rs/crates/mio-llm/src/ssrf.rs)）**：
  - 同步字面量 + 异步 DNS `lookup_host` 全 IP 复核：阻断 `userinfo@`、非 HTTP(S)、云元数据 `169.254.0.0/16`、`localhost`/`.local`/回环/RFC1918/CGNAT `100.64.0.0/10`/ULA `fc00::/7`/IPv4-mapped/NAT64；**显式豁免 `198.18.0.0/15` TUN Fake-IP** 保障代理正常使用。
- **执行流**：
  1. 若注入 `WebGrabBackend`（仅 Android 注入离屏 WebView）：先过 SSRF 闸门再抓页，失败或空白回退纯 HTTP。
  2. 纯 HTTP：手动跟最多 **6 跳**重定向（每跳重跑 SSRF、跨源清空 Cookie）；**`10 MiB` 物理下载硬上限**（超限截断不 OOM）；遇 `403/429/503` 自动不带 Referer 预热站点根收集 `Set-Cookie` 重试一次；最后转 Markdown/Text → 截断 → `slice` → `script`。

### 3～6. `google_search` / `google_news` / `google_images` / `google_lens`
- **`google_search`**：`query*`, `num_results?=5 (1..10)`, `time_range?` (`past_hour`/`past_day`/`past_week`/`past_month`/`past_year`), `site?`, `page?=1 (1..10)`, `language?`, `region?`。优先 `BrowserBackend` 打开 SERP 等 1.5s 跑提取脚本，不可用或为空回落纯 HTTP（`4 MiB` 上限 + 反爬检测 `unusual traffic`/`/sorry/` + Markdown 截 `6,000` 字）。
- **`google_news`** / **`google_images`**：`query*`, `num_results?=5 (1..10)`。分别走 `tbm=nws` 与 `udm=2`（浏览器等 1.8s 抓 `/imgres` 原图与缩略图，回落扫源码图片 URL）。
- **`google_lens`**：`image_source?="latest"`。
  - 公网 `http(s)` URL → 走 `lens.google.com/uploadbyurl`（CDP 优先 + HTTP 回落）；
  - 本地/会话图片 → 需注入 `WebGrabBackend`（仅 Android），按 **8 MiB + 图片魔数校验**三级解析：`data:image;base64` → `MediaStore`/`allowed_roots`/会话倒序最新 `ChatMessagePart::Image` → 工作区 `canonicalize` 安全路径，随后经 JNI `google_lens_upload` 上传。

### 7～11. `moegirl_*` (3) & `hanime_*` (2)
- **`moegirl_search`** (`keyword*`, `limit?=5 (1..20)`) / **`moegirl_page`** (`pageid?`/`title?`, `max_length?=2000 (200..32000)`) / **`moegirl_sections`** (`pageid?`/`title?`, `section_titles?`/`template_names?` [≤32 项], `max_length?=5000 (200..32000)`)：对接 `moegirl.icu/api.php`（`4 MiB` 上限），支持目录提取与 256 KiB 防 ReDoS 模板抽取。
- **`hanime_search`** (`query?`, `genre?`, `sort?`, `duration?`, `page?=1`) / **`hanime_details`** (`video*` 纯数字 ID 或 URL)：对接 `hanime1.me`；每次调用实时读取经 `ApiKeyCipher` AES-256-GCM 解密的 `hanime_cookie`（剥 `\r\n\0` 防头注入）；检测 Cloudflare `cf-chl`/`Just a moment` 提示补充 `cf_clearance`；搜索去重上限 24 部，详情解析 `<source>` 播放直链。

### 12～13. `vercel_deepseek_search` / `vercel_deepseek_fetch`
- 参数：`search` 为 `query*`（1..=128 字符）；`fetch` 为 `url*`（1..=8192 字节，过 `validate_http_url` 且禁 `@`）。
- 逻辑：解密 `vercel_gateway_api_key` 调用 `POST https://ai-gateway.vercel.sh/v1/chat/completions`（45s 超时，固定模型 `alibaba/qwen3.7-flash`、`tool_choice="required"`）。**强校验执行证据**：必须验证 `provider_metadata.gateway.gatewayToolCalls > 0`，否则以 `UNCONFIRMED_EXECUTION` 拒收模型幻觉文本；映射 `401/402/403/429` 语义错误码。

---

## 三、知识库检索与长期记忆工具（5 件）

### 14. `search_knowledge`
- **参数**：`query*: string`, `kb_id?: string`（省略回落会话 `EffectiveSessionConfig.knowledgeBaseId`）。
- **混合检索流水线（[knowledge_ops.rs](../../core-rs/crates/mio-kernel/src/knowledge_ops.rs) + [knowledge_search.rs](../../core-rs/crates/mio-knowledge/src/knowledge_search.rs)）**：
  1. 若 KB 配了 `embedding_model_id` → 调远端嵌入接口并核对维度（**失败或维数不符仅 warn 并平滑降级纯 FTS5**）；
  2. **本地双路召回**：
     - **FTS5 BM25 路**：CJK ≥2 字出 bigram、单字保留 unigram，去重封顶 **64 词项** `OR` 查询；
     - **流式零拷贝余弦向量路**（**不使用 USearch**）：直接借出 SQLite `f32` BLOB 算精确余弦（丢弃 `NaN/Inf`），过滤 `>= kb.threshold` 取有界 Top-K；
  3. **加权 RRF 融合**：`RRF_K = 60.0`，`WEIGHT_VECTOR = 0.65`，`WEIGHT_LEXICAL = 0.35`；
  4. 若配了 `rerank_model_id` 且召回 `> 1` 条 → 调 `/rerank` 精排（失败降级保留 RRF 序）。
- **联动**：与系统提示词宏 `{{knowledge_retrieval}}`（第 0 步自动取 Top 5）共享同一 `KnowledgePipeline`。

### 15～18. `memory_read` / `memory_write` / `memory_edit` / `memory_delete`
- **硬规则**：文件名 ≤128 字符禁 `/` `\` `..` `:` 与 `.` 开头；单文件硬限 **`48 KiB`**；版本哈希 = `SHA-256(content)` 前 12 位 hex；`scope="workspace"` 严格锁定 `ctx.workspace_id` 防跨工作区越权。
- **`memory_read`** (`names?: string[]` ≤20, `scope?: "workspace"|"global"`, `category?: "comprehensive"|"profile"`):
  - **清单模式**（`names` 空）：未传 `scope` 且已绑工作区时同时返回工作区与全局清单；
  - **全文模式**（`names` 非空）：**注意 `scope` 缺省回落 `global`、`category` 缺省回落 `comprehensive`**，读取工作区或画像文件必须显式传参。
- **`memory_write`** (`name*`, `content*`, `scope?`, `category?`, `if_version?` [新建传 `"new"`], `source?`, `forget?=false`) & **`memory_edit`** (`name*`, `old_str*`, `new_str?=""`, `scope?`, `category?`, `if_version?`, `source?`, `forget?=false`)：
  - CAS 乐观锁冲突返回 `Conflict`（附当前 `version` 与全文便于模型合并）；`memory_edit` 要求 `old_str` **严格唯一命中 1 次**；成功后同步写 `memory_changes` 审计表并广播 `MEMORY` 失效。
- **`memory_delete`** (`name*`, `scope?`, `category?`, `if_version?`, **`forget?=true`**)：
  - 删库并写 `memory_changes(forgotten=1)`，向后台 `MemoryAutoExtractor` 注入遗忘禁区（`list_forgotten_summaries` 上限 30 条），防止后台提炼器把用户要求忘掉的内容又写回来；且本回合若调用过任意记忆写工具，后台自动提炼器会直接跳过本轮。

---

## 四、多模态生图与视频生成工具（5 件）

### 19. `generate_image`（同步简单生图，`LongWait 330s`）
- **参数**：`prompt*: string`, `model_id?`（回落 `session → global` `imageModelId` → 首启用 `Image` 模型）, `size?`, `n?=1`（严格校验 `1..=4` 整数）。
- **逻辑**：全同步执行（不转后台）。支持 Google `:predict`（`size` 映射 `aspectRatio`）与 OpenAI/Seedream/Wanx `/images/generations`（URL 下载过 `fetch_url_with_safe_redirects` ≤5 跳 + `20 MiB` + 图片魔数校验）；入库前尝试上传 R2，写 `MediaStore` + 广播 `MEDIA` + 记录到 `creation_tasks.json`（最多保留 200 条终态）。

### 20～21. `generate_image_advanced`（异步 ComfyUI）与 `get_image_task`
- **`generate_image_advanced` 参数**（均可选，按配置回落）：`profile_id?`, `base_url?`（`validate_http_url`）, `workflow?: object`, `variables?: object`。
- **执行与安全逻辑**：
  1. **防跨源偷密钥**：仅当最终 `base_url` 与绑定配置的 `baseUrl` **严格 `same_origin`** 时，才携带已解密 `api_key`；密钥经 `ApiKeyCipher` 加密存于私有内存侧表 `CreationService.task_secrets`，绝不落盘进 DTO。
  2. **图编译与提交**：`compile_workflow_for_submit` 自动把 ComfyUI 画布 JSON 编译为 API Prompt（展开 `KSampler` 随机种子、`Reroute`/`PrimitiveNode`/静音/旁路/子图），再做单遍 `{{key}}` 替换（纯数字自动转 Number），`POST {base_url}/prompt` 拿 `prompt_id`，写入 `creation_tasks.json` 并立刻返回 **`with_background_job(task_id)`**（卡片进 `BACKGROUNDED`）。
  3. **后台 180 次轮询**：前 5 次 1.5s、后 175 次 3s（共 ~8 分 52 秒）；完成后拉取最多 **16 张**产出（单张 ≤ `20 MiB` + 魔数校验），上传 R2 + 写 `MediaStore` + 广播 `MEDIA` & `IMAGE_GEN` → `bg_receipts` 回填卡片并唤醒会话；连续 6 次出错置 `failed`。
- **`get_image_task`** (`task_id*`)：按 `session_id` 隔离查询 `CreationService`，对 `kind == "comfy"` 同步触发一次 `poll_comfy_task`。
  - **已知 3 处代码缺口**：① 与 `job_*`/`CreationProfileStore` 存在双存储脑裂；② 轮询满 180 次静默返回不置 `failed` 不发 `IMAGE_GEN`；③ 工具描述误称可查视频任务，实则无法查 `generate_video`（视频必须用 `get_video_task`），且冷重启后不会自动恢复 `running` 轮询协程。

### 22～23. `generate_video`（异步视频）与 `get_video_task`
- **`generate_video` 参数**：`prompt*: string`, `profile_id?`（回落 `session → global → list_video_profiles()[0]`）。
- **异步 Worker 与回执闭环**：
  - 提交进 `CreationProfileStore`（持久化 `mio.db` `video_task` 表，锁序 `video_cancels -> video_tasks`），立即返回 **`with_background_job(task.id)`**；
  - 后台 Worker 挂 RAII `VideoWorkerGuard`，支持 **3 协议**（火山 `Seedance` / 阿里通义 `HappyHorse` / `OpenAiCompat`），分段退避轮询最多 **120 次（~11.3 分钟）**，连续 6 错失败；
  - 下载视频过 SSRF + **`128 MiB`** 上限（仅 `same_origin` 才带 Bearer 防泄露给 CDN/OSS），走视频魔数校验 + Android `MediaMetadataRetriever` 探测可解码性，落盘 `{data_dir}/creation/videos/{task_id}.mp4`；
  - 状态更新带 `Arc::ptr_eq` 防旧 Worker 复活已暂停任务，并广播 `VIDEO_GEN` → `bg_receipts` 原地回填卡片并投递 `bgjob:<task_id>` 唤醒会话。
- **`get_video_task`** (`task_id*`)：按 `owner = "session:{sid}"` 严格隔离查询内存快照（不主动发远端轮询）。
