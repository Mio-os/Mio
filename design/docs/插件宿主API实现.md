# 插件宿主 API 平台实现

> 截至 2026-11-27。范围：`core:domain`（三档权限与全域宿主端口）+ `core:plugin`（纯 JVM：清单校验、跨进程 `NodeJsSandboxEngine`〔Node 22.13+ `--permission` 零 fs/child_process/worker 授权 + `--disallow-code-generation-from-strings` + 清空宿主敏感环境变量 + `vm.createContext` 隔离 Realm〕、共享 `PluginJsRpc` 异步权限门控桥、WebSocket 托管与后台运行适配）+ `core:plugin-android`（Android 适配壳：Jetpack `JavaScriptEngine` 跨进程 V8 沙箱 `AndroidJsSandboxEngine` 与真机 `androidTest`）+ `core:runtime`（纯 JVM：全域宿主 API 实现与 `PluginDaemonRunner`）+ `feature:tools`（三档围栏安装弹窗含第三级二次确认、运行态与详情页）+ `app`（`PluginRuntimeModule` DI 装配、`OkHttpPluginHttpClient` / `OkHttpPluginWebSocketClient` 与 `MioDaemonService` 保活联动）。

---

## 1. 架构边界（内部宿主 vs. 外部插件）

- **内部（Mio 宿主）**：提供标准化全域领域 API（`mio.*`）、三档 Harness 围栏门禁、通用 HTTP/WebSocket 传输、后台生命周期驱动与宿主事件派发；**不内置任何具体外部平台路由、群聊缓冲或自动建会话策略**。
- **外部（插件）**：独立的业务逻辑层，按自身需求声明权限并调用 `mio.*` API。`manifest.tools` 仅用于向大模型暴露工具（可为空 `[]`）；`manifest.settings` 仅声明必须由用户填写的参数。

---

## 2. 无数据红线、三档 Harness 围栏与全量权限表

唯一权威源：[PluginPermission.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/tool/PluginPermission.kt)。

| 围栏级别 | 安装交互（`PluginInstallDialog`） | 权限键 | 解锁能力（`mio.*`） |
|---|---|---|---|
| **第一级（`STANDARD`）** | 常规展示，无风险警告，一次安装 | `http` / `ws` / `runtime` / `agent.send` | `mio.http.*`（支持 `responseType: "base64"` 二进制下载与 `multipart/form-data` 上传）、`mio.ws.*` 托管长连接、`manifest.runtime` 后台驱动、`mio.agent.send·stop·status` |
| **第二级（`PRIVACY`）** | 弹窗内醒目提醒读取范围，一次确认即安装 | `sessions.read` / `messages.read` / `assistants.read` / `models.read` / `memory.read` / `knowledge.read` / `presets.read` / `media.read` / `voice` / `workenv.read` / `flows.read` / `automation.read` / `skills.read` / `settings.read` / `stats.read` | 只读查询会话、消息、助手、脱敏模型、记忆、知识库、提示词资产、媒体库图片与视频（元信息/公网链接/Base64/文件摘要与流式导出）、云端语音 TTS/ASR、工作区文件、流程与执行记录、自动化任务、技能、用户配置/选中态、用量与后台作业统计 |
| **第三级（`HIGH_RISK`）** | 红色强警告 + **点「安装」后强制弹出二次确认框逐项点名** | `sessions.write` / `messages.write` / `assistants.write` / `tools.invoke` / `memory.write` / `presets.write` / `media.write` / `workenv.write` / `flows.write` / `automation.write` / `skills.write` / `sessions.fork` / `settings.write` / `providers.read` / `providers.write` / `mcp.read` / `mcp.write` / `backup.manage` / `storage.clean` / `debug.read` / `device.control` | 增删改核心资产、直调内置与 MCP 工具（禁插件递归）、导入/删图与兼容读取本地视频、读写工作区/流程/自动化/技能、分叉会话、改配置与选中态、读写服务商（含明文 API Key）与模型、读写 MCP 配置（含请求头 JSON）、整机备份导出、孤儿存储扫描清理、读取网络抓包与 Logcat、读取系统权限/Mobile 状态与读写桌宠设置 |

- **私有内置**（无需声明、按 `pluginId` 隔离）：`mio.config`、`mio.kv`（含 `getJson`/`setJson`，512 KB 上限）、`mio.log`。
- **无数据红线，只设三档围栏**：凡用户可达的数据与能力均可经标准 `mio.*` 宿主 API 开放；第三级高敏权限经安装二次确认后按交付范围诚实交付完整数据，运行期连续执行不反复打断。
- **必经围栏出口与运行时硬门禁**：插件脚本运行在 Google Jetpack `androidx.javascriptengine`（系统 WebView V8）**独立隔离进程**（单次 Isolate 64 MiB 堆上限 + 墙钟超时强杀 + 崩溃/OOM 自动恢复，支持 ES2023+ 与 `Promise.all` 并发调用）；各分域门控桥（`PluginHostBridges` / `PluginExtendedBridges` / `PluginWebSocketBridges` / `PluginMediaBridges` / `PluginVoiceBridges` / `PluginWorkspaceBridges` / `PluginConfigBridges` / `PluginSystemBridges`）仅向沙箱白名单挂载已声明权限对应的异步 `mio.*` 方法（全部返回 `Promise`，需 `await` 调用），未声明权限在 JS 中一律 `undefined` 且 Kotlin 侧 MessagePort RPC 派发二次校验白名单，确保任何插件无法绕过权限声明与安装围栏。

---

## 3. 后台驱动、通用 WebSocket 托管与事件隐私隔离

- 清单声明 `manifest.runtime`（需 `"runtime"` 权限）：`onStart`（可选初始化）、`onPoll` + `pollIntervalMs >= 500`（可选轮询）、`onEvent` + `events`（`output.ready` / `turn.ended` / `turn.failed` / `session.deleted` / `ws.open` / `ws.message` / `ws.closed` / `ws.error`；订阅 `ws.*` 须同时声明 `"ws"` 权限）。
- **通用 WebSocket 托管（`PluginWebSocketHub` + `OkHttpPluginWebSocketClient`）**：
  - 宿主复用共享 `OkHttpClient` 维持底层 `ws`/`wss` 长连接（单插件最多 4 条，按 `(pluginId, connectionId)` 隔离并以代次令牌屏蔽旧连接迟到回调），向 JS 暴露 `mio.ws.connect / send / close / status / list`。
  - 帧与生命周期事件经 `PluginRuntimeAdapter.directedEvents` 汇入 `PluginDaemonRunner`，按插件单通道严格串行（FIFO）派发至 `onEvent`，避免同插件并发读写 `mio.kv`；插件停用、改配置、缺少必填项或卸载时自动断开其全部长连接。
- **事件隐私隔离**（`PluginDaemonRunner`）：
  - 未获批 `messages.read` 的插件，仅接收 `initiatedBySelf == true` 的 `output.ready` / `turn.ended` / `turn.failed`（即该插件自己通过 `mio.agent.send` 发起的回合），绝不广播普通聊天内容。
  - `mio.agent.send` 在提交前登记 run ID 与发起插件。失败事件由内核 `RunProgress` 携带真实 run ID，派发方据此判断归属；立即失败、排队后在模型检查阶段失败都不依赖 `TurnStarted` 是否已出现。终态后清理来源登记。旧 wire 失败记录可缺 run ID，回读保留未知身份，不按会话猜测发起方。
  - `session.deleted` 仅派发给具备 `sessions.read` 或 `sessions.write` 的订阅插件；`ws.*` 仅定向派发给持该连接且声明 `"ws"` 权限的所属插件。
- 存在活跃的 `runtime` 插件时，`PluginDaemonRunner` 自动同步 `MioDaemonService` 前台保活服务；全部停用时自动释放。

### 3.1 正文批次与工具成品

`output.ready` 是可交付输出事件。每次模型请求成功结束即发布该次完整正文，再执行其工具；每个工具成功返回后即发布图片或视频成品。事件不含思考内容，不等待整个 run 结束，也不把之前批次的正文再拼接回发。内部信息节点与子代理正文不作为主回复发送；直接完成的干预回复在提交成功后发布一次。

事件携带 `runId`（实际执行）、`originRunId`（最初插件请求）、唯一 `outputId`、`text`、`artifacts: [{kind, reference, sourceTool}]`。`RunContext.outputOrigin` 随后台任务续传；`PluginOutputDelivery` 直接消费后台媒体终态，即使 `notify=false` 不唤醒模型，也能发送成品。普通生图、高级生图和视频的来源分别为 `generate_image`、`generate_image_advanced`、`generate_video`；查询工具可返回同一成品。后台结果不按会话最近一条请求猜回发目标。

插件调度器订阅内核 `deliveryEvents`。其单队列只承载开始、可交付输出、失败、结束等低频事实，保证顺序且不被高频文本 delta 挤掉；每个插件的事件处理仍串行。普通事件执行上限 35 秒，带成品的 `output.ready` 上限 300 秒，单次 HTTP 上限 60 秒。失败进入插件运行态，已经发送的内容不能撤回。

### 3.2 媒体导出与分片上传

`media.read` 提供图片和视频元信息、既有 Base64 导出、`mio.media.fileInfo(reference)` 与 `fileDigest(reference, offset, length)`。`fileInfo` 返回文件名、类型、字节数、MD5、SHA-1、前 10002432 字节 MD5；`fileDigest` 返回指定分片 MD5。读取只解析媒体库 `mio-image://v1/…` 或视频作品 `mio-video://v1/…` 引用，不接受任意磁盘路径。原 `media.write` 插件保持视频读取兼容，图片写入仍需写权限。

`mio.http.request` 可使用独立的 `bodyMedia: {reference, offset, length}` 请求体（不可同时传 `body` 或 `multipart`）。HTTP 桥入口集中验证媒体读取权限，解析宿主内的读取能力，HTTP 客户端以 64 KiB 缓冲直接上传原件指定范围；文件字节不经 JS 或 MessagePort，适用于视频分片上传。

HTTP 桥走可取消的异步执行口。应用 OkHttp 实现绑定协程取消到 `Call.cancel()`，绑定保持到响应正文关闭，并设置总请求 `callTimeout`；持续有字节传输也不能绕过总时限。媒体摘要循环检查协程取消，分片摘要运行于可中断 IO，钩子结束后不会留下继续上传的宿主调用。

### 3.3 QQ Bot 样例

`design/插件样例/qq_bot` 订阅 `output.ready`，每批正文立即按 QQ 文本长度分片发送；`turn.ended` 不发送汇总全文。入站以目标与消息 ID 去重，群 AT 与普通消息共享同一去重键。每个 `mio.agent.send` 返回的 run ID 固定保存原 QQ 目标与 `msg_id`；后续消息和后台续跑不覆盖原目标。出站以 `outputId + 文本分片序号` 确认正文，以 `originRunId + 成品种类 + 引用` 确认媒体，成功后立即保存回执；失败重入沿用该片 `msg_seq`，已成功的分片不重发。不同批次即使正文相同也分别发送。

插件设置提供三个独立 boolean 开关，默认均为 `true`：`send_simple_images`（普通生图）、`send_advanced_images`（高级生图）、`send_videos`（高级生视频）。开关只控制自动回发，不影响工具生成。图片上传使用 `file_type=1`，视频使用 `file_type=2`，成品消息使用 `msg_type=7`。有可用公网图片地址时先交 QQ 拉取；失败或仅有本地成品时使用官方 `upload_prepare → PUT 分片 → upload_part_finish → files(upload_id)` 流程。某次正文发送失败不阻止同事件内的媒体尝试；媒体错误不会被静默忽略。

QQ 被动回复受平台配额约束：当前普通单聊同一 `msg_id` 最多 4 条、群聊默认 5 条，有效期 60 分钟（特殊群权限可不同）。正文分片和媒体均消耗次数；插件不在本地写死额度、不自动改为主动消息，平台拒绝时明确报告失败。见 [QQ 消息概述](https://bot.q.qq.com/wiki/develop/api-v2/server-inter/message/overview.html)。

上传协议依据：[QQ 文件上传](https://bot.q.qq.com/wiki/develop/api-v2/autogen/api/v2_users_user_openid_files.post.html)。插件源码 ZIP 与 Android 测试资产 ZIP 同步；导入新版插件需同时使用支持上述事件与媒体接口的宿主版本。

本地回归分别覆盖 Agent/kernel 的批次时序与拥塞、runtime 的来源隔离与后台回投、QQ 插件 ZIP 的入站/出站去重与三开关全部组合、媒体原件分片与 HTTP 回环上传。真实 QQ 网络与 UI 验收由用户完成：使用配套宿主导入插件后，检查三个开关默认开启；发起“正文 A → 工具 → 正文 B”，期望 A、成品、B 各发送一次；分别关闭三个开关，确认仅对应成品停止回发。异常反馈附 QQ 消息顺序和插件运行态错误。

---

## 4. 插件独立层级页（轻 App）

- 清单可选声明 `"ui": { "title": "页面标题", "entry": "ui/index.html" }`（不写即纯工具/后台插件）；安装门校验 `entry` 为插件目录内相对路径且文件真实存在（拦截 `..`、前导 `/`、反斜杠、控制字符与 `.data`）。
- 插件详情页提供「插件页面」分组（`uiEnabled` 持久化于 `state.json`，启用插件且启用页面时显示打开入口），经 Nav3 路由 `PluginUiRoute(pluginId)` 进入全屏 `PluginUiScreen`。
- 页面运行于 `core:websandbox` 离线沙箱（`https://plugin-<id>.mio.local/`，`MioSandbox` 独立 Profile，全断外网、禁访问 `.data/`），自动注入与官方 MCP Apps 统一的标准主题 CSS 变量（`--color-background-primary`、`--color-text-primary`、`--color-border-primary`、`--color-ring-primary` 等）与单一调用桥 `await window.mioApp.invoke(fn, args)`；调用转发至 `PluginManager.invokeUiAction`，完全复用跨进程 V8 沙箱与既有三档 Harness 围栏，零新增权限规则。
