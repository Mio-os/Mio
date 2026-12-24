# 常见踩坑与防回归速查手册

> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：跨模块运行期隐性陷阱、外部协议怪癖、并发/生命周期边界与平台差异

本手册只记录**静态类型与常规 Linter 难以一眼看出**的运行期陷阱与外部协议怪癖。已被 `hygieneGate`、`dimensGate` 或 `check-gates.mjs` 完全拦截的简单语法规则不再在此重复长篇说明。新增条目请遵守 [mio-bugfix](../../.agents/skills/mio-bugfix/SKILL.md) 的精简格式（2～4 行讲清成因、做法与代码锚点）。

---

## 1. 外部 LLM 协议与多模态

- **软着陆禁调工具不可删空 `tools[]`**：回合中途删改 `tools` 定义会导致 Claude 返回 HTTP 400 并击穿各家前缀 KV-Cache。末步禁止调工具时必须保留原 `tools` 列表不变，改用协议级 `tool_choice` 禁调（Claude `{"type":"none"}`、OpenAI `"none"`、Gemini `mode = "NONE"`）。锚点：[loop_runner.rs](../../core-rs/crates/mio-agent/src/loop_runner.rs)、[openai.rs](../../core-rs/crates/mio-llm/src/format/openai.rs)、[gemini_interactions.rs](../../core-rs/crates/mio-llm/src/format/gemini_interactions.rs)。
- **网关伪装 HTTP 200 错误页与思考块空白丢失**：部分反代在报错时返回 `HTTP 200` + JSON/HTML 而非 `text/event-stream`，SSE 解析器需预留首 `4 KiB` 原始字节，在零事件断流时提取真实错误并记入 `wire_trace`；流式思考分片只判 `!s.is_empty()`，不可 `.trim()` 抹掉换行缩进。锚点：[client.rs](../../core-rs/crates/mio-llm/src/client.rs)。
- **非聊天端点 URL 拼接与多视频协议分流**：通用服务商常带 `/chat/completions` 等聊天路径或 `/api/v3` 版本段，生图/嵌入/重排/语音地址统一走 `resolve_service_api_url`（识别 `^v\d+` 不重复拼 `/v1`）；视频提交与轮询按 `VideoProtocol` 分发（OpenAI / Seedance / DashScope HappyHorse），`UNKNOWN` 状态按终态失败处理。锚点：[util.rs](../../core-rs/crates/mio-llm/src/util.rs)、[multimodal_video.rs](../../core-rs/crates/mio-llm/src/multimodal_video.rs)。
- **应用内媒体引用必须在发包前统一内联解析**：消息中的 `media_<hash>.png`、`mio-image://v1/*` 与 `/api/v1/media/content?ref=...` 必须在出站边界经 `MediaResolver::prepare_outgoing_messages` 解析（含 R2 回源），否则底层格式化器找不到本地文件会静默丢图导致模型“失明”；严禁放行 `..` 或裸相对路径读盘。锚点：[media_resolve.rs](../../core-rs/crates/mio-kernel/src/media_resolve.rs)。
- **生成图片落库前必须校验文件魔数**：上游返回的 `b64_json` 或下载字节可能混入 `<html>502</html>` 或损坏数据，落盘前统一过 `validate_generated_image_bytes` 嗅探合法 PNG/JPEG/GIF/WebP/BMP/AVIF/HEIC 魔数，非法字节直接报错拒收。锚点：[multimodal.rs](../../core-rs/crates/mio-llm/src/multimodal.rs)、[multimodal_comfy.rs](../../core-rs/crates/mio-llm/src/multimodal_comfy.rs)。
- **方言思考参数覆写、Claude 世代匹配与 `NativeState` 隔离**：仅当显式选了方言预设或设为 `ExplicitDisabled` 时才剥离调用方 `extra_body` 思考字段；匹配 Claude 世代需先判 `4-x`/`4.x` 再判 `5`（防 `claude-sonnet-4-5` 误命中 `-5`）；`NativeState` 密文块在检索、统计、复制与 UI 全链路不可见，且仅在 `(protocol, provider, model_id)` 精确同源时回放。锚点：[claude_request.rs](../../core-rs/crates/mio-llm/src/format/claude_request.rs)、[history.rs](../../core-rs/crates/mio-prompt/src/history.rs)。

---

## 2. 工具入参、并发与跨宿主桥

- **大模型脏入参四件套**：模型常给可选字段显式传 `null`、给可选上限传 `0`（意为“不启用”）、或编造幻觉参数。工具入参结构体必加 `#[serde(deny_unknown_fields)]`、可空字段用 `Option<T>`、正整数可选值用 `opt_positive_usize()`（`hygieneGate[H6]` 禁裸 `.clamp(1, N)`）；含嵌套动态 `fields` 的配置工具（`config_*`）须按配置域白名单验键并校验 URL 与正则语法。锚点：[registry.rs](../../core-rs/crates/mio-tools/src/registry.rs)、[appconfig_validate.rs](../../core-rs/crates/mio-kernel/src/appconfig_validate.rs)。
- **有状态或时序依赖的只读工具必须设为 `Exclusive`**：批调度器默认并发执行 `ToolAccess::Read` 工具。凡会修改上下文视图/揭示集、等待用户提问或依赖浏览器/设备先后时序的只读工具（如 `context_manage`、`ask_user_question`、`browser_wait`、`browser_screenshot`、`device_wait_for`），必须保持 `Read` 权限并显式覆写 `ToolExecutionMode::Exclusive`，不在调度器里维护硬编码黑名单。锚点：[tool_exec.rs](../../core-rs/crates/mio-kernel/src/runner/tool_exec.rs)。
- **跨宿主浏览器桥与低版本 Android WebView 兼容**：Android 动作桥指令统一经 `buildAndroidActCommand` 构造（必带 `"op": "act"`）；过程截图只走 `with_model_images` 给模型看，不挂 `deliverable` 文件卡。Android WebView < 121（如 Chromium 77）不支持隔离世界和 ES2020，注入脚本需严守 ES2019 语法并自动回退每次导航轮换令牌的 `COMPAT_MAIN_WORLD` 主世界桥（密钥禁挂 `globalThis`）；`browser_wait` 跨端统一限制在 `50..15000ms`。锚点：[BrowserBridge.kt](../../platform/android/browser/src/main/java/com/mine/mio/core/browser/BrowserBridge.kt)、[AndroidBrowserBridgeHelpers.kt](../../platform/android/rustcore/src/main/java/com/mine/mio/platform/rustcore/AndroidBrowserBridgeHelpers.kt)。
- **工作区搜索/补丁不可用 `.flatten()` 吞掉 I/O 错误**：`workenv_grep`、`workenv_glob` 与 `workenv_apply_patch` 统一走 `resolve_tool_path` 并在非严格沙箱下支持 Android 特权桥回退；目录不存在或无权限必须明确报错，不能用迭代器 `.flatten()` 吞错后谎报“未找到匹配”。锚点：[search.rs](../../core-rs/crates/mio-tools/src/search.rs)、[patch_git.rs](../../core-rs/crates/mio-tools/src/patch_git.rs)。
- **进程与媒体停止接口返回结构化状态**：`ProcessManager::stop` 返回明确枚举（`Signalled` / `AlreadyStopping` / `AlreadyTerminal` / `NotFound`），禁止调用方用 `.is_ok()` 丢掉原因把“已结束”误报成“未找到”；`stop_video_task` 只允许将 `QUEUED`/`RUNNING` 置为 `PAUSED`，不可覆盖已完成或已失败的终态。锚点：[process.rs](../../core-rs/crates/mio-tools/src/process.rs)、[creation_profiles.rs](../../core-rs/crates/mio-kernel/src/creation_profiles.rs)。

---

## 3. 跨端协议、SQLite 与流式状态同步

- **历史 `null` 配置归一化与 SQLite 聚合空值**：解绑配置可能写入 `{"presetId": null}`，读取 `agent_config` 时需剥离 `Value::Null`；SQLite `SELECT MIN(...), MAX(...)` 对空集仍返回一行 `(NULL, NULL)`，必须按 `Option<T>` 读取；`mcp_app` / `hook` 消息片落盘采用扁平 JSON，读取端兼容带或不带 `"type"` 字段。锚点：[mio-db/src/lib.rs](../../core-rs/crates/mio-db/src/lib.rs)。
- **`PartPatch` 实时索引不可混入 `NativeState`**：多步回合中若把不可见的 `ChatMessagePart::NativeState` 直接推入实时 `parts`，会导致服务端 `part_index` 超前于客户端造成正文错位和工具卡转圈卡死。`RoundStreamApplier` 必须将 `NativeState` 暂存在独立缓冲，仅在持久化落盘出口追加；`apply_tool_result` 优先匹配 `running == true` 的同名/同 ID 活跃槽位。锚点：[stream_applier.rs](../../core-rs/crates/mio-agent/src/stream_applier.rs)。
- **单轨会话重生成与 SSE `heartbeat` 序号**：主聊天采用单轨时间线（仅首条用户消息前允许切开场白）；对用户或助手消息执行 `regenerate` 时需先过 Actor 并发忙检查，再删除目标消息之后的全部下游数据库行与乐观缓存；SSE 心跳帧 `seq: 0` 绝不可覆写客户端的 `Last-Event-ID`。锚点：[kernel_sessions.rs](../../core-rs/crates/mio-kernel/src/kernel_sessions.rs)。
- **`162K` 是缺省上下文窗口而非硬上限**：`defaultContextWindowTokens = 162_000` 仅在模型未配置真实窗口（`<= 0`）时兜底生效，任何层都不可写 `min(model_window, 162_000)` 截断 `200K`/`1M` 大窗口模型；步前与步间压缩统一读取用户动态百分比配置并尊重 `0` 关闭开关。锚点：[mio-prompt/src/lib.rs](../../core-rs/crates/mio-prompt/src/lib.rs)。
- **五域单调版本号防慢 HTTP 快照回滚 SSE 新状态**：客户端拉取 `watchSession` HTTP 快照返回较慢时，不能无条件覆盖期间已由 SSE 或乐观操作推进的状态。Desktop（[chatSnapshotSync.ts](../../desktop/src/store/chatSnapshotSync.ts)）与 Android（[RemoteSessionHub.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteSessionHub.kt)）均按会话对 `interactions`、`pendingQueue`、`todos`、`permission`、`liveState` 五域维护单调版本号，发起请求前采样、落盘前逐域比对未变才写回，并在回合进入终态后拒绝过期的 `running = true` 快照（[chatStreamLifecycle.ts](../../desktop/src/store/chatStreamLifecycle.ts)）。
- **预设漏 `chatHistory` 兜底与显示正则只做渲染换肤**：`PresetExpander` 展开自定义预设结束时若发现未包含 `chatHistory` 槽位，自动在末尾补入对话历史，防止静默丢弃全部用户消息；未分组全局正则共用 `UNGROUPED_REGEX_GROUP_ID = "__UNGROUPED__"`，显示正则只在渲染期串行替换并逐段限制最大输出长度，绝不篡改 Store 里的消息原文。锚点：[preset.rs](../../core-rs/crates/mio-prompt/src/preset.rs)、[displayRegex.ts](../../desktop/src/shared/utils/displayRegex.ts)。
- **大小写不敏感边界（`hygieneGate[H18]`）**：URL 协议头、HTTP 头与认证前缀（`Bearer `、`bytes=`）、环境变量布尔开关、文件扩展名、Windows 路径与 `.git` 目录名、以及 AI 工具字符串枚举一律大小写不敏感（Rust 统一调 [text_case.rs](../../core-rs/crates/mio-model/src/text_case.rs) 与 [headers.rs](../../core-rs/crates/mio-llm/src/headers.rs)）；仅密钥/Token/哈希、JSON 键名、Linux 路径与用户正文区分大小写。

---

## 4. 并发资源生命周期、内存控制与 UTF-8 安全

- **并发槽位与租约一律用 RAII `Drop` 守卫**：子代理并发槽、Worktree 租约、审批卡等待与流取消令牌必须封装为 `Drop` 自动回滚/取消的 Guard（成功移交后再 `.disarm()`），避免中途 `?` 提前返回造成资源永久泄漏。锚点：[subagent.rs](../../core-rs/crates/mio-kernel/src/subagent.rs)。
- **删除活跃会话必须先排空在飞回合再删库**：`delete_sessions_clean` 必须通过 `deleting_sessions` 守卫阻止新请求复活幽灵 Actor，向父子会话发送 `Shutdown { discard_partial: true }` 等待任务退完并调 `stop_all_for_session` 杀净残留进程后，才删除 SQLite 行与磁盘日志/附件，杜绝外键冲突与删后重建幽灵 `.jsonl`。锚点：[actor.rs](../../core-rs/crates/mio-kernel/src/actor.rs)、[session_cleanup.rs](../../core-rs/crates/mio-kernel/src/session_cleanup.rs)。
- **取消回合时整树清理前台 Shell 子进程**：外层超时/取消给 `3s` 协作收尾窗口；前台 `workenv_shell` 使用 `ForegroundKillGuard`，未晋升后台即被取消或 drop 时必须整树强杀（Windows `taskkill /PID <pid> /T /F`，Unix 负进程组信号），不误杀显式 `run_in_background=true` 的后台作业。锚点：[process.rs](../../core-rs/crates/mio-tools/src/process.rs)、[process_os.rs](../../core-rs/crates/mio-tools/src/process_os.rs)。
- **有界流式 I/O 与常驻池淘汰**：静态文件与媒体 `Range` 响应统一走 `64 KiB` 流式原语 `stream_file_range`；外部 HTTP 响应走 `TracedResponse::text_capped` / `json_capped`；单行读取与附件预览均设字节上限；同步磁盘/Git 操作在异步上下文中下放 `spawn_blocking`；长驻内存表（Actor、QuickJS Isolate、终态快照）必设容量上限或空闲 TTL，知识库向量检索走借用 BLOB 切片零分配流式 Top-K。锚点：[files.rs](../../core-rs/crates/mio-server/src/routes/files.rs)、[traced_http.rs](../../core-rs/crates/mio-llm/src/traced_http.rs)、[knowledge_db.rs](../../core-rs/crates/mio-knowledge/src/knowledge_db.rs)。
- **`panic = "abort"` 下严禁裸 UTF-8 字节切片与运行时 `panic!()`**：Release 构建开启了 `panic = "abort"`，对含中文的路径、URL 或模型名写 `&s[..N]` 落入多字节字符中间会瞬间杀死整个 Sidecar 或 Android 主进程。ASCII 前缀判断一律用 `s.as_bytes().get(..N)`，截断用 `.chars().take()` 或校验 `.is_char_boundary()`；加解密与 I/O 统一返回 `Result`。锚点：[cipher.rs](../../core-rs/crates/mio-db/src/cipher.rs)、[user_profile_store.rs](../../core-rs/crates/mio-kernel/src/user_profile_store.rs)。

---

## 5. 安全边界（同源 XSS、SSRF 与归档解压）

- **同源原始文件路由强制沙箱 CSP 与附件下载**：Web 模式下 `/api/v1/media/content`、`/api/v1/files/raw`、`/api/v1/workenvs/{id}/files/raw`、`/api/v1/assistants/{id}/asset/*` 与 Web UI 同源共享 `HttpOnly` 会话 Cookie，必须统一带 `X-Content-Type-Options: nosniff` + `Content-Security-Policy: default-src 'none'; sandbox`，并将 `html`/`svg`/`xml`/`script`/`pdf` 及未知 MIME 强制降级为 `application/octet-stream` + `Content-Disposition: attachment`；`/api/v1/plugins/{id}/ui-asset` 的沙箱 CSP **严禁开启 `allow-same-origin`**。锚点：[files.rs](../../core-rs/crates/mio-server/src/routes/files.rs)、[plugins.rs](../../core-rs/crates/mio-server/src/routes/plugins.rs)。
- **出站 SSRF 防护与 Clash TUN Fake-IP 放行**：网页抓取、插件网络、外部媒体下载与 MCP OAuth 发现/换票一律关闭自动重定向（`followRedirects(false)`），每跳经 `mio_llm::validate_outbound_url_*` 校验协议与 DNS 解析后 IP，跨源跳转自动剥离 `Authorization`/`Cookie`。注意：云元数据与链路本地段（`169.254.0.0/16`、`fe80::/10`、`0.0.0.0/8` 等）必须在同源豁免之前无条件拦截，但 **RFC 2544 `198.18.0.0/15` 必须放行**，否则会误杀开启 Clash / Mihomo / Surge TUN Fake-IP 用户的正常公网请求。锚点：[ssrf.rs](../../core-rs/crates/mio-llm/src/ssrf.rs)、[SandboxWebViewClient.kt](../../client/websandbox/src/main/java/com/mine/mio/core/websandbox/SandboxWebViewClient.kt)。
- **归档解压与路径穿越防护**：ZIP 备份恢复、插件安装、DOCX 解析与客户端插件 UI 缓存必须规范化路径（拦截 `..`、`.`、反斜杠穿越与符号链接），按实际读取字节流式限额防 `entry.size == -1` 压缩炸弹，并限定白名单恢复目录（不覆盖 `server.json` / `trusted_workspace_hooks.json`）。锚点：[ops_backup.rs](../../core-rs/crates/mio-server/src/routes/ops_backup.rs)、[RemoteOpsAndPluginRepositories.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteOpsAndPluginRepositories.kt)。

---

## 6. Windows / Android 宿主与客户端 UI 细节

- **Windows 端口探活、SQLite 锁延迟与编译缓存膨胀**：本地 `127.0.0.1` 探活需加 `.no_proxy()`、短单次超时并在循环内调 `child.try_wait()` 防进程秒退后盲等；Windows 杀进程后 `-wal/-shm` 句柄释放有短暂延迟，测试清理需等待解锁；跨 Git Worktree 共享 `CARGO_TARGET_DIR` 时测试读仓库文件优先取运行期 `std::env::var("CARGO_MANIFEST_DIR")`；`core-rs/Cargo.toml` 保持 `debug = 0` + `incremental = false` 防 MSVC `.pdb` 撑爆磁盘。锚点：[cdp_browser.rs](../../core-rs/platforms/desktop/src/cdp_browser.rs)、[prune_dev_cache.py](../../tools/prune_dev_cache.py)。
- **Android 低版本 API 兼容与测试连接池**：Android 10–13（API < 34）不存在 Java 11 的 `java.nio.file.Path.of(...)`，跨模块 Kotlin 代码统一用 `Paths.get(...)`；JVM 测试 `@AfterAll` 清理共享 `OkHttpClient` 时只调 `connectionPool.evictAll()`，不可 `shutdown()` 线程池拖死后续测试。锚点：[RustServerWireContractTest.kt](../../core/remote/src/test/java/com/mine/mio/core/remote/RustServerWireContractTest.kt)。
- **分域上游 HTTP 错误格式化（勿把 MCP 404 报成“模型/余额错误”）**：非 LLM 出站请求（MCP 传输、OAuth、搜索）必须调用 `mio_llm::format_http_error_for_domain` 指定对应 `HttpErrorDomain`，不得复用默认 LLM 报错模板；MCP 上游 4xx 统一映射为 `400 BAD_REQUEST`（避免误返 `502` 或触发前端 Web 锁屏的 `401`），且严禁把上游原始 HTML/JSON 错误体直接截断拼到用户横幅。锚点：[wire_trace.rs](../../core-rs/crates/mio-llm/src/wire_trace.rs)、[mcp_runtime.rs](../../core-rs/crates/mio-server/src/routes/mcp_runtime.rs)。
- **Desktop 表单交互、切节点防串台与隐藏 DOM 测量**：
  - `getOptionalJson` 仅容忍 `404`/`501`（绝不把 `500`/超时吞成空对象导致用户点保存清空远端配置）；面板切节点时用 `clientRef`/代次守卫丢弃旧响应；沙箱 `iframe` 回包双向核对 `iframeRef.current?.contentWindow === currentWin`（[PluginUiPanel.tsx](../../desktop/src/features/tools/PluginUiPanel.tsx)）。
  - 数值输入框用字符串草稿态（不用 `Number(v) || default` 防退格回弹）；带 `onBlur` 动态插报错行的表单底部按钮加 `onMouseDown={(e) => e.preventDefault()}` 防布局下推吞掉首次点击（[KnowledgeConfigForm.tsx](../../desktop/src/features/knowledge/KnowledgeConfigForm.tsx)）。
  - 处于 `display: none` 的自适应 `<textarea>` 读到 `scrollHeight === 0` 时清空内联 `height` 而非写死 `"0px"`（[useAutoResizeTextarea.ts](../../desktop/src/features/chat/composer/useAutoResizeTextarea.ts)）；`grid-rows-[0fr]` 折叠块收起时同步加 `invisible` + `inert`；持有 `URL.createObjectURL` 的弹窗关闭时同步卸载或清空 URL state 防重开闪破图。
- **Android Compose 长消息滚动与合成性能**：
  - `ParagraphLayoutCache` 按密度/字号/字体解析器复用 `TextMeasurer`；`SettledProseRun` 按 5 段分块并由 `SettledProseViewportCullNode` 在绘制节点直接 `invalidateDraw()`（不写 Snapshot 状态防甩滑白帧）；噪点纹理预烘焙为 128×128 瓦片走 `BlendMode.SrcOver`，避免每帧 `Softlight` 回读帧缓冲。锚点：[SettledProseRun.kt](../../client/contentui/src/main/java/com/mine/mio/core/contentui/render/SettledProseRun.kt)、[GrainTexture.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/GrainTexture.kt)。
  - Markdown 大表格禁用 `BoxWithConstraints` 与 `CompositingStrategy.Offscreen`，改用叶级 `Layout` + `TableViewportCullNode` 与后台无状态 `TextMeasurer(cacheSize = 0)` 预排版；`Lookahead` 预测量遍不可写入正式高度缓存；链接点击走逐字符 `getBoundingBox` 命中检测。锚点：[MarkdownTable.kt](../../client/contentui/src/main/java/com/mine/mio/core/contentui/render/MarkdownTable.kt)、[VirtualizedMarkdownColumn.kt](../../client/contentui/src/main/java/com/mine/mio/core/contentui/render/VirtualizedMarkdownColumn.kt)。
- **设计系统主题令牌契约与双端新拟态/液态玻璃渲染边界**：
  - Android 独立浮窗根宿主（如桌宠 `PetTheme`）调用 `MioTheme` 时必须与 `MainActivity` 一致传入 `styleKit` 并注入 `LocalSurfaceEngine`，否则浮窗将停留在默认经典主题；带外阴影的可点击控件外层用不裁剪 `Box(Modifier.surface(...))`、内层 `Box(Modifier.clip(...).clickable(...))` 隔离涟漪并规避 Material3 `Surface(onClick)` 强制 48dp 最小触达膨胀，成组卡片间距须消费 `MaterialTheme.mioShapes.groupItemSpacing` 防止新拟态双外影重叠。锚点：[PetInteractionCards.kt](../../feature/pets/src/main/java/com/mine/mio/feature/pets/component/PetInteractionCards.kt)、[MioControls.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/MioControls.kt)、[style_socket_gate.py](../../tools/style_socket_gate.py)。
  - Desktop/Web 控件统一在 `controlSockets.css` / `controls.css` 消费 `--mio-*` 语义令牌，`kits/*.css` 仅声明纯令牌覆写表（不包含具体组件选择器）；无背景图单层按钮不可默认写 `background-clip: padding-box, border-box`（会吞掉透明边框使按钮缩窄 2px），必须通过 `--mio-btn-bg-clip` 按需切换双层斜面；语义表面变量 `--mio-bg` / `--mio-surface*` 由 `resolveSemanticSurfaceVars` 按 `monolith > liquid_glass_oled > standard` 统一校准。锚点：[controlSockets.css](../../desktop/src/designsystem/theme/controlSockets.css)、[surfaceLighting.ts](../../desktop/src/designsystem/theme/surfaceLighting.ts)。
  - 强调色实底容器（如 iOS 液态玻璃 `UserBubble` 使用 `primary`/`--mio-accent` 填充）绝不能只改 `LocalContentColor`/`--mio-user-bubble-fg` 而不覆写高亮令牌，否则链接、行内代码、列表圆点、分隔线、引用条与选区高亮会与底色同色隐身；Android 经 `SurfaceEngine.userBubbleUsesPrimaryFill` 驱动 `LocalMarkdownContentColors` 与 `LocalTextSelectionColors`（并在嵌套 `MarkdownCodeBlock`/`MarkdownDetailsBlock` 与关气泡外壳时重置回中性色，且把行内代码底色纳入 `InlineCacheKey`），Desktop 经 `buildUserBubbleHighlightCssVars` + 无层 `.mio-slot-user-bubble` 规则同步覆写。锚点：[ContentLocals.kt](../../client/contentui/src/main/java/com/mine/mio/core/contentui/render/ContentLocals.kt)、[MessageBodyBubble.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/MessageBodyBubble.kt)、[surfaces.css](../../desktop/src/designsystem/theme/surfaces.css)。
