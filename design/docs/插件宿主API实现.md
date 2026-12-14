# 插件宿主 API 平台实现

> 截至 2026-12-15。范围：JVM 核（`core:domain` + `core:plugin` + `platform:android:plugin-android` + `core:runtime` + `core:server`）与 **Rust 真核（`core-rs/crates/mio-plugin` 内嵌常驻 `rquickjs` 0.15 引擎 + `mio-kernel/src/plugin_host.rs` 全量异步 `mio.*` 宿主桥 + `PluginWebSocketHub` + `PluginDaemonRunner` + 28 信号 `AgentHookBus` + `.mio/hooks.json` SHA-256 零信任门）** 双核已齐平：Rust 核全平台（Windows / Linux / macOS / Android `arm64-v8a`）零外部 Node.js 依赖直跑 `qq_bot`、`telegram_bot`、`parallel_review` 等真实生产插件，并支持细粒度域名白名单（如 `http:api.telegram.org`、`ws:*.qq.com`）。原 JVM 详细范围：`core:domain`（三档权限、全系统统一信号灯事件表 `PluginSignalEvents` 与全域宿主端口）+ `core:plugin`（纯 JVM：清单校验、跨进程 `NodeJsSandboxEngine`〔Node 22.13+ `--permission` 零 fs/child_process/worker 授权 + `--disallow-code-generation-from-strings` + 清空宿主敏感环境变量 + `vm.createContext` 隔离 Realm〕、`ManagedNodeRuntime` 跨平台自托管 Node.js 22.13+ 自动下载与版本校验、共享 `PluginJsRpc` 异步权限门控桥、WebSocket 托管、后台运行适配与 `PluginAgentHookBridge` 运行时热插拔桥）+ `platform:android:plugin-android`（Android 适配壳：Jetpack `JavaScriptEngine` 跨进程 V8 沙箱 `AndroidJsSandboxEngine` 与真机 `androidTest`）+ `core:runtime`（纯 JVM：全域宿主 API 实现、`PluginDaemonRunner` 与 `UnifiedSignalBridge` 统一信号灯观察桥）+ `core:server`（云端插件管理路由、服务端真实工具撞名校验与 `pluginRuntimeStatus` SSE 实时推送）+ `feature:tools`（三档围栏安装弹窗含第三级二次确认、运行态与详情页）+ `:app` / `:server`（经 `core:assembly` 按宿主机平台统一装配、OkHttp 客户端与保活联动）。

---

## 1. 架构边界（内部宿主 vs. 外部插件）

- **内部（Mio 宿主）**：提供标准化全域领域 API（`mio.*`）、三档 Harness 围栏门禁、通用 HTTP/WebSocket 传输、后台生命周期驱动与宿主事件派发；**不内置任何具体外部平台路由、群聊缓冲或自动建会话策略**。
- **外部（插件）**：独立的业务逻辑层，按自身需求声明权限并调用 `mio.*` API。`manifest.tools` 仅用于向大模型暴露工具（可为空 `[]`）；`manifest.settings` 仅声明必须由用户填写的参数。

---

## 2. 无数据红线、三档 Harness 围栏与全量权限表

唯一权威源：[PluginPermission.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/tool/PluginPermission.kt)。

| 围栏级别 | 安装交互（`PluginInstallDialog`） | 权限键 | 解锁能力（`mio.*`） |
|---|---|---|---|
| **第一级（`STANDARD`）** | 常规展示，无风险警告，一次安装 | `http` / `ws` / `runtime` / `agent.send` | `mio.http.*`（支持 `responseType: "base64"` 二进制下载与 `multipart/form-data` 上传）、`mio.ws.*` 托管长连接、`manifest.runtime` 后台驱动与 `mio.events.emit("custom.*", ...)` 自定义信号灯发射、`mio.agent.send·stop·status·steer·regenerate·compact` |
| **第二级（`PRIVACY`）** | 弹窗内醒目提醒读取范围，一次确认即安装 | `sessions.read` / `messages.read` / `assistants.read` / `models.read` / `memory.read` / `knowledge.read` / `presets.read` / `media.read` / `voice` / `workenv.read` / `automation.read` / `skills.read` / `settings.read` / `stats.read` / `llm.complete` | 只读查询会话及完整 `SessionConfig`（`mio.sessions.getConfig`）、消息全量无损分片（`mio.messages` 返回 `parts` 覆盖 10 类分片）、助手、脱敏模型、记忆、知识库与文档清单（`mio.knowledge.listDocuments`）、预设与显示正则、媒体库图片与视频（元信息/公网链接/Base64/文件摘要与流式导出）、云端语音 TTS/ASR、工作区文件、自动化任务、技能、用户配置/选中态、用量与后台作业统计，以及通过 `mio.llm.complete` 发起轻量无会话模型补全（走统一计费/取消、不暴露 API Key） |
| **第三级（`HIGH_RISK`）** | 红色强警告 + **点「安装」后强制弹出二次确认框逐项点名** | `sessions.write` / `messages.write` / `assistants.write` / `tools.invoke` / `memory.write` / `knowledge.write` / `presets.write` / `media.write` / `workenv.write` / `automation.write` / `skills.write` / `sessions.fork` / `settings.write` / `providers.read` / `providers.write` / `mcp.read` / `mcp.write` / `backup.manage` / `storage.clean` / `debug.read` / `device.control` / `agent.hooks` / `agent.run_task` | 增删改核心资产（含 `mio.sessions.updateConfig` 合并补丁）、直调内置与 MCP 工具（禁插件递归）、知识库建删库与导入/删文档（`mio.knowledge.createBase·deleteBase·importText·deleteDocument`）、导入/删图与兼容读取本地视频、读写工作区/自动化/技能、分叉会话、改配置与选中态、读写服务商（含明文 API Key）与模型、读写 MCP 配置（含请求头 JSON）、整机备份导出、孤儿存储扫描清理、读取网络抓包与 Logcat、读取系统权限/Mobile 状态与读写桌宠设置、通过 `manifest.hooks` 挂载 Agent 运行时钩子（含 `prompt.transform` / `prompt.prefix_revision` / `prompt.macros`），以及通过 `mio.agent.runTask` 启动隔离受限子任务循环并同步等待正文结果 |

- **私有内置**（无需声明、按 `pluginId` 隔离）：`mio.config`、`mio.kv`（含 `getJson`/`setJson`，512 KB 上限）、`mio.log`。
- **无数据红线，只设三档围栏**：凡用户可达的数据与能力均可经标准 `mio.*` 宿主 API 开放；第三级高敏权限经安装二次确认后按交付范围诚实交付完整数据，运行期连续执行不反复打断。
- **必经围栏出口与运行时硬门禁**：插件脚本按宿主机运行在跨进程隔离沙箱中——Android 端走 Google Jetpack `androidx.javascriptengine`（系统 WebView V8 **独立隔离进程**，单次 Isolate 64 MiB 堆上限 + 墙钟超时强杀 + 崩溃/OOM 自动恢复），纯 JVM / Linux / Windows 无头服务端与桌面节点走 `NodeJsSandboxEngine`（Node 22.13+ `--permission` 零 fs/child_process/worker 授权 + 敏感环境变量清空 + `vm.createContext` 隔离 Realm），两端均支持 ES2023+ 与 `Promise.all` 并发调用；全部插件桥（`PluginBridges` / `PluginHostBridges` / `PluginExtendedBridges` / `PluginWebSocketBridges` / `PluginMediaBridges` / `PluginVoiceBridges` / `PluginWorkspaceBridges` / `PluginConfigBridges` / `PluginSystemBridges` / `PluginEventBridges`）均统一经声明式 `PluginBridgeGroup`（`PluginBridgeDescriptor.kt`）单源产出权限门控 Kotlin 桥表与异步 `mio.*` JS 代理（全部返回 `Promise`，需 `await` 调用），未声明权限在 JS 中一律 `undefined` 且 Kotlin 侧 RPC 派发二次校验白名单，确保任何插件无法绕过权限声明与安装围栏。

---

## 3. 统一信号灯事件总线、通用 WebSocket 托管与事件隐私隔离

- **单一权威信号灯表（[PluginSignalEvents](../../core/domain/src/main/java/com/mine/mio/core/domain/tool/PluginRuntime.kt)）**：同步钩子（`manifest.hooks`）与异步后台订阅（`manifest.runtime.events`）共用同一套标准事件名，**彻底废除旧版 `turn.ended` / `turn.failed` / `session.delete`**。
- 清单声明 `manifest.runtime`（需 `"runtime"` 权限）：`onStart`（可选初始化）、`onPoll` + `pollIntervalMs >= 500`（可选轮询）、`onEvent` + `events`（支持精确灯号、前缀通配如 `turn.*` / `tool.*` / `custom.order.*` / `*`，以及插件自定义的 `custom.*`；订阅 `ws.*` 须同时声明 `"ws"` 权限）。
- **统一轻信号派发（`UnifiedSignalBridge` + `PluginDaemonRunner`）**：
  - `UnifiedSignalBridge` 以只读被动观察者挂载在 `TurnPipelineRegistry` 与 `HarnessEventBus`（`custom.*`）上，绝不阻塞或改写主链路，将全套回合/步/请求/工具/压缩/子代理/会话/`custom.*` 信号统一赋单调递增 `seq` 与 `timestamp` 后发往 `PluginDaemonRunner`；
  - 宿主只管按订阅表精准唤醒与顺序投递轻信号（除 `output.ready` 与 `ws.message` 外不查库塞大正文，插件按需调用 `mio.messages.get` 拉完整分片），多灯的「与 / 或 / 过滤 / 丢弃」判断 100% 归插件自主决策；
  - 持有 `runtime` 或 `agent.hooks` 权限的插件均可调用 `mio.events.emit("custom.*", payload, scope?)`（带最大嵌套深度 4 防环护栏），同时唤醒同步钩子与后台 `onEvent` 订阅者实现多插件联动。
- **通用 WebSocket 托管（`PluginWebSocketHub` + `OkHttpPluginWebSocketClient`）**：
  - 宿主复用共享 `OkHttpClient` 维持底层 `ws`/`wss` 长连接（单插件最多 4 条，按 `(pluginId, connectionId)` 隔离并以代次令牌屏蔽旧连接迟到回调），向 JS 暴露 `mio.ws.connect / send / close / status / list`。
  - 帧与生命周期事件经 `PluginRuntimeAdapter.directedEvents` 汇入 `PluginDaemonRunner`，按插件单通道严格串行（FIFO）派发至 `onEvent`，避免同插件并发读写 `mio.kv`；插件停用、改配置、缺少必填项或卸载时自动断开其全部长连接。
- **事件隐私隔离**（`PluginDaemonRunner`）：
  - 未获批 `messages.read` 的插件，仅接收 `initiatedBySelf == true` 的回合/执行/交付信号（`turn.*`、`step.*`、`request.*`、`tool.*`、`compact.*`、`subagent.*`、`output.ready`），绝不广播普通聊天内容；`turn.error` 按 `runId` 去重，兼顾管线内与管线前早期失败。
  - `session.created` / `session.updated` / `session.deleted` / `session.startup` / `session.resume` / `session.compact` 仅派发给具备 `sessions.read` 或 `sessions.write` 的订阅插件；`ws.*` 仅定向派发给持该连接且声明 `"ws"` 权限的所属插件；`custom.*` 按订阅名单开放广播。
- 存在活跃的 `runtime` 插件时，`PluginDaemonRunner` 自动同步 `MioDaemonService` 前台保活服务；全部停用时自动释放。

### 3.1 正文批次与工具成品

`output.ready` 是可交付输出事件。每次模型请求成功结束即发布该次完整正文，再执行其工具；每个工具成功返回后即发布图片或视频成品。事件不含思考内容，不等待整个 run 结束，也不把之前批次的正文再拼接回发。内部信息节点与子代理正文不作为主回复发送；直接完成的干预回复在提交成功后发布一次。

事件携带 `runId`（实际执行）、`originRunId`（最初插件请求）、唯一 `outputId`、`text`、`artifacts: [{kind, reference, sourceTool}]`。`RunContext.outputOrigin` 随后台任务续传；`PluginOutputDelivery` 直接消费后台媒体终态，即使 `notify=false` 不唤醒模型，也能发送成品。普通生图、高级生图和视频的来源分别为 `generate_image`、`generate_image_advanced`、`generate_video`；查询工具可返回同一成品。后台结果不按会话最近一条请求猜回发目标。

插件调度器订阅内核 `deliveryEvents`。其单队列只承载开始、可交付输出、失败、结束等低频事实，保证顺序且不被高频文本 delta 挤掉；每个插件的事件处理仍串行。普通事件执行上限 35 秒，带成品的 `output.ready` 上限 300 秒，单次 HTTP 上限 60 秒。失败进入插件运行态，已经发送的内容不能撤回。

### 3.2 媒体导出与分片上传

`media.read` 提供图片和视频元信息、既有 Base64 导出、`mio.media.fileInfo(reference)` 与 `fileDigest(reference, offset, length)`。`fileInfo` 返回文件名、类型、字节数、MD5、SHA-1、前 10002432 字节 MD5；`fileDigest` 返回指定分片 MD5。读取只解析媒体库 `mio-image://v1/…` 或视频作品 `mio-video://v1/…` 引用，不接受任意磁盘路径。原 `media.write` 插件保持视频读取兼容，图片写入仍需写权限。

`mio.http.request` 可使用独立的 `bodyMedia: {reference, offset, length}` 请求体（不可同时传 `body` 或 `multipart`）。HTTP 桥入口集中验证媒体读取权限，解析宿主内的读取能力，HTTP 客户端以 64 KiB 缓冲直接上传原件指定范围；文件字节不经 JS 或 MessagePort，适用于视频分片上传。

HTTP 桥走可取消的异步执行口。应用 OkHttp 实现绑定协程取消到 `Call.cancel()`，绑定保持到响应正文关闭，并设置总请求 `callTimeout`；持续有字节传输也不能绕过总时限。媒体摘要循环检查协程取消，分片摘要运行于可中断 IO，钩子结束后不会留下继续上传的宿主调用。

### 3.3 QQ Bot（v3.0.0）与 Telegram Bot（v4.0.0）样例

`design/插件样例/qq_bot`（v3.0.0）与 `design/插件样例/telegram_bot`（v4.0.0）已全面迁至**统一信号灯事件表**（移除旧 `turn.ended` / `turn.failed`，改为订阅 `output.ready` / `turn.committed` / `turn.error` / `session.deleted`，TG 额外订阅 `turn.before` / `tool.before` 节流刷新 `typing`），并共同具备以下能力：

- **绑定会话自动化/App 内回复自动回推**：新增 `messages.read` 权限与默认开启的 `sync_external_replies` 开关；当定时自动化或在 App 内向已绑定的 QQ/TG 会话产出回复（`initiatedBySelf=false`）时，按 `bySession` 反查绑定目标自动回推（未绑定会话静默跳过绝不串台）；QQ 端在 55 分钟被动回复窗内复用 `msg_id`，超窗自动切为主动消息。
- **运行中智能插话 & 远程操控指令**：AI 正在运行（`mio.agent.status().running === true`）时补发消息自动改走 `mio.agent.steer` 实时插话；双端统一支持 `/new` `/stop` `/retry`（`mio.agent.regenerate`）`/compact`（`mio.agent.compact`）`/model [关键词]`（`mio.models.list` + `mio.sessions.updateConfig`）`/assistant [名称]` `/status` `/id` `/help`（TG 自动 `setMyCommands` 同步官方菜单，QQ 支持文本拦截免后台注册）。
- **多模态与主动推送工具**：
  - **QQ Bot（v3.0.0）**：在原有图片/语音 ASR 占位与 R2 URL→官方分片上传基础上，补齐 `.txt/.md/.json/.py` 等文本附件下载读入；暴露 `qq_list_targets`、`qq_send_message`、`qq_send_media` 三个主动推送工具。
  - **Telegram Bot（v4.0.0）**：在原有识图/文本文件/语音 ASR 基础上，补齐引用回复（`reply_to_message`）上下文注入、同批多图相册（`media_group_id`）合并、可选 TTS 语音条回复开关（`send_voice_replies`）；暴露 `telegram_list_chats`、`telegram_send_message`、`telegram_send_media`、`telegram_send_voice` 四个主动推送工具。
- 两者仍保留三个成品回发开关（`send_simple_images`、`send_advanced_images`、`send_videos`，默认 `true`），且源码 ZIP 与 `platform/android/plugin-android/src/androidTest/assets/` 下测试资产 ZIP 保持逐字节同步。

- **QQ Bot 出站与入站**：入站以目标与消息 ID 去重，群 AT 与普通消息共享同一去重键；出站以 `outputId + 文本分片序号` 确认正文，以 `originRunId + 成品种类 + 引用` 确认媒体，失败重入沿用该片 `msg_seq`。图片上传使用 `file_type=1`，视频使用 `file_type=2`，成品消息使用 `msg_type=7`；公网 URL 优先，失败或本地成品走官方 `upload_prepare → PUT 分片 → upload_part_finish → files(upload_id)` 流程。
- **Telegram Bot 出站**：图片优先使用公网 URL 调 `sendPhoto`，被拉取拒绝或仅本地成品时自动回落 `mio.media.toBase64` + `multipart` 上传；视频支持公网 URL 或 `mio.media.videoToBase64` + `multipart` 调 `sendVideo`。
- **双端内置语音识别与占位**：两插件均声明 `"voice"` 权限，收到语音/音频附件时在插件内先查 `mio.voice.profiles()` 确认存在就绪的 ASR 配置，再通过 `mio.http.request({ responseType: "base64" })` 下载并调 `mio.voice.asr(...)` 转文字送入上下文；若未配置/未就绪 ASR、超 10MB 上限、下载失败或转写异常（含 QQ SILK 格式不被当前服务商支持），自动注入带明确原因的 `[语音消息（...）·未解析占位：...]` 文本（不泄露 Telegram Bot Token 链接），让大模型准确知晓占位原因。

QQ 被动回复受平台配额约束：当前普通单聊同一 `msg_id` 最多 4 条、群聊默认 5 条，有效期 60 分钟（特殊群权限可不同）。正文分片和媒体均消耗次数；插件不在本地写死额度、不自动改为主动消息，平台拒绝时明确报告失败。见 [QQ 消息概述](https://bot.q.qq.com/wiki/develop/api-v2/server-inter/message/overview.html)。

上传协议依据：[QQ 文件上传](https://bot.q.qq.com/wiki/develop/api-v2/autogen/api/v2_users_user_openid_files.post.html)。两插件源码 ZIP 与 Android 测试资产 ZIP 保持逐文件同步；导入新版插件需同时使用支持上述事件与媒体/语音接口的宿主版本。

本地回归分别覆盖 Agent/kernel 的批次时序与拥塞、runtime 的来源隔离与后台回投、QQ 与 Telegram 插件 ZIP 的入站/出站去重、图片/视频双通道回发与三开关、语音转写与未配置/失败占位、媒体原件分片与 HTTP 回环上传。真实 QQ/Telegram 网络与 UI 验收由用户完成：使用配套宿主导入新版插件后，检查三个开关默认开启；发起“正文 A → 工具 → 正文 B”，期望 A、成品、B 各发送一次；分别关闭开关验证仅对应成品停止回发；发送语音分别测试已配置 ASR（转文字）与未配置 ASR（明确未解析占位）。异常反馈附消息顺序和插件运行态错误。

---

## 4. 插件独立层级页（轻 App）

- 清单可选声明 `"ui": { "title": "页面标题", "entry": "ui/index.html" }`（不写即纯工具/后台插件）；安装门校验 `entry` 为插件目录内相对路径且文件真实存在（拦截 `..`、前导 `/`、反斜杠、控制字符与 `.data`）。
- 插件详情页提供「插件页面」分组（`uiEnabled` 持久化于 `state.json`，启用插件且启用页面时显示打开入口），经 Nav3 路由 `PluginUiRoute(pluginId)` 进入全屏 `PluginUiScreen`。
- 页面运行于 `client:websandbox` 沙箱（`https://plugin-<id>.mio.local/`，`MioSandbox` 独立 Profile，默认放行 `http/https` 外部子资源并启用标准 HTTP 缓存，仍严禁本地 `file://`/`content://` 与 `.data/` 访问），自动注入与官方 MCP Apps 统一的标准主题 CSS 变量（`--color-background-primary`、`--color-text-primary`、`--color-border-primary`、`--color-ring-primary` 等）与单一调用桥 `await window.mioApp.invoke(fn, args)`；调用转发至 `PluginManager.invokeUiAction`，完全复用跨进程隔离沙箱与既有三档 Harness 围栏，零新增权限规则。

---

## 5. 插件接入 Agent 运行时插槽（`manifest.hooks`）

- 清单可选声明 `hooks: [{ event, handler, priority?, matcher?, onError?, timeoutMs?, attachment?, label? }]`（`attachment = "global" | "opt_in"`，支持用户在助手/会话 `enabledHooks` 中按需挂载与排序；钩子默认超时 60s、上限 120s），须同时在 `permissions` 中声明第三级权限 `"agent.hooks"`（缺权、未知事件、非法函数名/正则或越界超时一律在安装门 fail-closed 拒装，且预检强制确认 `main.js` 中存在对应函数）。
- **跨平台钩子编排原语（Android 与 Linux/Windows 共用纯 JVM 实现）**：
  - `mio.llm.complete(input)`（需 `"llm.complete"` 二级权限）：轻量无会话模型补全，直接返回正文、用量与模型 ID，走统一计费/取消且绝不暴露 API Key，支持钩子内 `Promise.all` 多路并发调用。
  - `mio.agent.runTask(input)`（需 `"agent.run_task"` 三级权限）：隔离受限小 `AgentLoop` 并同步等待正文结果；内置四重生产护栏——最大递归深度 1（强制 `AgentHookBus.EMPTY`、不走 `TurnLifecyclePipeline` 防自激）、1s..120s 超时与父协程取消继承、最小工具授权（需额外声明 `"tools.invoke"` 且永久剔除 `agent` 工具组）、脱敏输出。
  - `mio.turn.reportActivity(label)`（在轮次/子代理钩子执行上下文中自动注入，支持热更新活动文案）：实时广播当前钩子阶段进度至客户端与 SSE。
- **支持挂载的四类运行点**（经 `PluginAgentHookBridge` 热插拔注册到 `TurnPipelineRegistry`）：
  - **轮次级**：`turn.before`（注入 `promptAdditions`/`materialTexts`/`modelImages`、`overrideInputText` 或 `short_circuit` 短路回复）、`turn.stopping`（返回 `{ action: "continue", prompt, reason? }` 同轮续跑）、`turn.after`（`append`/`replace` 回复）、`turn.committed`（固定后台异步执行，不阻塞提交）、`turn.error`（错误/中断观测）、`turn.settled`（整会话含必需子代理彻底空闲收尾通知）。
  - **子代理级**：`subagent.start`（拦截/放行或注入额外提示词）、`subagent.end`（子代理结算审计）。
  - **步、请求与工具级**：`step.before`（`reject` 或 `appendMessages`/`appendText`）、`step.after`（步后改写消息表）、`request.before`（`block` 或改参）、`request.after`（请求后指标/成本观测）、`request.error`（异常恢复切模或改写消息）、`compact.before` / `compact.error`（压缩前置策略与失败兜底）、`permission.request`（审批拦截，服从 `ALWAYS_ASK` 硬门）、`tool.before`（支持 `matcher` 精确/正则过滤与 `onError: "allow" | "deny"`，可 `allow` / `deny` / `modify` 改写实参并附加提醒）、`tool.after`（改写 `output`/`isError` 或附加 `additionalContexts` 提醒）、`tool.error`（工具失败附加恢复提示）。
  - **会话级**：`session.event` / `session.startup` / `session.resume` / `session.compact` / `session.deleted`（返回需注入/压缩后重注入的上下文片段或执行清理）。
  - **提示词编译级**：`prompt.contribute`（声明式段落注入）、`prompt.transform`（无损改写消息文本与编排，Kotlin 侧强制保留原生 `toolCalls`/`images`/`nativeBlocks`）、`prompt.prefix_revision`（返回静态前缀缓存指纹）、`prompt.macros`（注册动态 `{{macro}}` 变量）。
- **审计与全端投影**：每次钩子执行的 `HookExecutionRecord`（钩子 ID、事件、耗时、动作与摘要）同步写入 `SessionRecorder` 并经 `KernelEvent.HookExecuted` → `ServerEvent.HookExecuted` SSE 实时投影到所有客户端。
- **生命周期与隔离**：`PluginAgentHookBridge` 在 Android（`PluginRuntimeModule` + `MioApp`）与服务端（`core:assembly` `SharedPluginRuntimeModule`）同步监听插件启停、升级、卸载与配置变更并自动注册/注销句柄；所有回调在隔离 V8/Node 沙箱中执行并严格继承该插件声明的 `mio.*` 权限白名单，非 `tool.before(onError="deny")` 的脚本异常均隔离记账并回落放行，不拖垮主对话。
- **官方多路并行编排样例**：`design/插件样例/parallel_review/`（打包产物 `parallel_review.zip`），演示 `attachment = "opt_in"` 按需挂载、`turn.before` 内 `Promise.all([mio.llm.complete, mio.agent.runTask])` 并发提取与 `mio.turn.reportActivity` 实时进度投影，以及 `turn.after` 回复质量审校，全端（Android / Linux / Windows）通跑。

---

## 6. 跨平台工作区命令钩子（`.mio/hooks.json`）与零信任门

- **定位与三端同源执行**（[WorkspaceHooks.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/workspace/WorkspaceHooks.kt)、[WorkspaceHookAdapters.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/workspace/WorkspaceHookAdapters.kt)、[WorkEnvWorkspaceHookLoader.kt](../../core/workenv/src/main/java/com/mine/mio/core/workenv/WorkEnvWorkspaceHookLoader.kt)）：
  - 与 JS 插件互补：项目目录内可放置轻量声明式 `.mio/hooks.json`，把本地脚本/CLI（如危险命令拦截、自动 lint/fmt、停机前跑单测）挂到 Agent 生命周期节点（支持 `turn.before`/`turn.stopping`/`turn.after`/`turn.committed`/`turn.error`/`step.before`/`step.after`/`request.before`/`request.after`/`tool.before`/`tool.after`/`tool.error`/`compact.before`/`compact.error`/`permission.request` 共 15 个事件）。
  - 统一复用 `WorkEnvEngine.shellRouter`：默认 `target = "native"` 在三端直跑原生 Shell（Android `/system/bin/sh`、Linux `bash`/`sh`、Windows `pwsh`/`powershell`/`cmd`），不强制依赖 proot；可选 `target = "container"` 在 Android 上显式进入该工作区的 proot 容器，Linux/Windows 宿主机自动回落原生。
- **动态切换工作区隔离与零信任门**：
  - 针对 Mio 会话可随时切换工作区或 `workspaceCwd` 的特性，命令钩子不绑定到会话，而是由 `ChatGenerationRunner` 在每轮开跑前按当下 `WorkspaceRun` 动态装入 `HookScope.Run(runId)`，执行前复核 `workspace.files.isCurrent()`，并在外层 `finally` 中 `clearScope(HookScope.Run(runId))` 保证零残留。
  - 加载前强制经过 `WorkspaceTrustStore`（按 `"${workenvId}:${cwd}"` + `.mio/hooks.json` + 内容 SHA-256 登记 `assetType = "HOOKS"`）：首次发现或文件发生任何篡改自动置为 `PENDING` 阻断执行并下发 `<system-reminder>` 提示，需用户通过 `/trust allow <id>` 放行或 `/trust deny <id>` 拒绝。
- **输入输出协议**：
  - 宿主通过 `stdin` 传入当次事件 JSON 载荷，并注入 `MIO_HOOK_EVENT`/`MIO_HOOK_SESSION_ID`/`MIO_HOOK_RUN_ID`/`MIO_HOOK_CWD`/`MIO_HOOK_WORKSPACE_ID`（工具钩子额外带 `MIO_TOOL_NAME`）。
  - `exit = 0`：标准输出末行为严格 JSON 对象时按对应决策解析（如 `deny`/`allow`/`modify`/`continue`/`append`/`replace`/`additionalContexts`），否则纯文本输出自动作为上下文注入；`exit = 2`：强拦截（阻断工具、短路本轮或要求 `turn.stopping` 续跑）；其余非零退出码或超时按 `onError = "allow" | "deny"` 处置。
