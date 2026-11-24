# 插件宿主 API 平台实现

> 截至 2026-11-24。范围：`core:domain`（三档权限与全域宿主端口）+ `core:plugin`（清单校验、Jetpack `JavaScriptEngine` 跨进程 V8 沙箱、MessagePort 异步权限门控桥、WebSocket 托管与后台运行适配）+ `core:runtime`（全域宿主 API 实现与 `PluginDaemonRunner`）+ `feature:tools`（三档围栏安装弹窗含第三级二次确认、运行态与详情页）+ `app`（`PluginRuntimeModule` DI 装配、`OkHttpPluginHttpClient` / `OkHttpPluginWebSocketClient` 与 `MioDaemonService` 保活联动）。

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
| **第二级（`PRIVACY`）** | 弹窗内醒目提醒读取范围，一次确认即安装 | `sessions.read` / `messages.read` / `assistants.read` / `models.read` / `memory.read` / `knowledge.read` / `presets.read` / `media.read` / `voice` / `workenv.read` / `flows.read` / `automation.read` / `skills.read` / `settings.read` / `stats.read` | 只读查询会话、消息、助手、脱敏模型、记忆、知识库、提示词资产、媒体库（元信息/R2 公网链接/Base64）、云端语音 TTS/ASR、工作区文件、流程与执行记录、自动化任务、技能、用户配置/选中态、用量与后台作业统计 |
| **第三级（`HIGH_RISK`）** | 红色强警告 + **点「安装」后强制弹出二次确认框逐项点名** | `sessions.write` / `messages.write` / `assistants.write` / `tools.invoke` / `memory.write` / `presets.write` / `media.write` / `workenv.write` / `flows.write` / `automation.write` / `skills.write` / `sessions.fork` / `settings.write` / `providers.read` / `providers.write` / `mcp.read` / `mcp.write` / `backup.manage` / `storage.clean` / `debug.read` / `device.control` | 增删改核心资产、直调内置与 MCP 工具（禁插件递归）、导入/删图与导出本地视频、读写工作区/流程/自动化/技能、分叉会话、改配置与选中态、读写服务商（含明文 API Key）与模型、读写 MCP 配置（含请求头 JSON）、整机备份导出、孤儿存储扫描清理、读取网络抓包与 Logcat、读取系统权限/Mobile 状态与读写桌宠设置 |

- **私有内置**（无需声明、按 `pluginId` 隔离）：`mio.config`、`mio.kv`（含 `getJson`/`setJson`，512 KB 上限）、`mio.log`。
- **无数据红线，只设三档围栏**：凡用户可达的数据与能力均可经标准 `mio.*` 宿主 API 开放；第三级高敏权限经安装二次确认后按交付范围诚实交付完整数据，运行期连续执行不反复打断。
- **必经围栏出口与运行时硬门禁**：插件脚本运行在 Google Jetpack `androidx.javascriptengine`（系统 WebView V8）**独立隔离进程**（单次 Isolate 64 MiB 堆上限 + 墙钟超时强杀 + 崩溃/OOM 自动恢复，支持 ES2023+ 与 `Promise.all` 并发调用）；各分域门控桥（`PluginHostBridges` / `PluginExtendedBridges` / `PluginWebSocketBridges` / `PluginMediaBridges` / `PluginVoiceBridges` / `PluginWorkspaceBridges` / `PluginConfigBridges` / `PluginSystemBridges`）仅向沙箱白名单挂载已声明权限对应的异步 `mio.*` 方法（全部返回 `Promise`，需 `await` 调用），未声明权限在 JS 中一律 `undefined` 且 Kotlin 侧 MessagePort RPC 派发二次校验白名单，确保任何插件无法绕过权限声明与安装围栏。

---

## 3. 后台驱动、通用 WebSocket 托管与事件隐私隔离

- 清单声明 `manifest.runtime`（需 `"runtime"` 权限）：`onStart`（可选初始化）、`onPoll` + `pollIntervalMs >= 500`（可选轮询）、`onEvent` + `events`（`turn.ended` / `turn.failed` / `session.deleted` / `ws.open` / `ws.message` / `ws.closed` / `ws.error`；订阅 `ws.*` 须同时声明 `"ws"` 权限）。
- **通用 WebSocket 托管（`PluginWebSocketHub` + `OkHttpPluginWebSocketClient`）**：
  - 宿主复用共享 `OkHttpClient` 维持底层 `ws`/`wss` 长连接（单插件最多 4 条，按 `(pluginId, connectionId)` 隔离并以代次令牌屏蔽旧连接迟到回调），向 JS 暴露 `mio.ws.connect / send / close / status / list`。
  - 帧与生命周期事件经 `PluginRuntimeAdapter.directedEvents` 汇入 `PluginDaemonRunner`，按插件单通道严格串行（FIFO）派发至 `onEvent`，避免同插件并发读写 `mio.kv`；插件停用、改配置、缺少必填项或卸载时自动断开其全部长连接。
- **事件隐私隔离**（`PluginDaemonRunner`）：
  - 未获批 `messages.read` 的插件，仅接收 `initiatedBySelf == true` 的 `turn.ended` / `turn.failed`（即该插件自己通过 `mio.agent.send` 发起的回合），绝不广播普通聊天内容。
  - `mio.agent.send` 在提交前登记 run ID 与发起插件。失败事件由内核 `RunProgress` 携带真实 run ID，派发方据此判断归属；立即失败、排队后在模型检查阶段失败都不依赖 `TurnStarted` 是否已出现。终态后清理来源登记。旧 wire 失败记录可缺 run ID，回读保留未知身份，不按会话猜测发起方。
  - `session.deleted` 仅派发给具备 `sessions.read` 或 `sessions.write` 的订阅插件；`ws.*` 仅定向派发给持该连接且声明 `"ws"` 权限的所属插件。
- 存在活跃的 `runtime` 插件时，`PluginDaemonRunner` 自动同步 `MioDaemonService` 前台保活服务；全部停用时自动释放。

---

## 4. 插件独立层级页（轻 App）

- 清单可选声明 `"ui": { "title": "页面标题", "entry": "ui/index.html" }`（不写即纯工具/后台插件）；安装门校验 `entry` 为插件目录内相对路径且文件真实存在（拦截 `..`、前导 `/`、反斜杠、控制字符与 `.data`）。
- 插件详情页提供「插件页面」分组（`uiEnabled` 持久化于 `state.json`，启用插件且启用页面时显示打开入口），经 Nav3 路由 `PluginUiRoute(pluginId)` 进入全屏 `PluginUiScreen`。
- 页面运行于 `core:websandbox` 离线沙箱（`https://plugin-<id>.mio.local/`，`MioSandbox` 独立 Profile，全断外网、禁访问 `.data/`），自动注入与官方 MCP Apps 统一的标准主题 CSS 变量（`--color-background-primary`、`--color-text-primary`、`--color-border-primary`、`--color-ring-primary` 等）与单一调用桥 `await window.mioApp.invoke(fn, args)`；调用转发至 `PluginManager.invokeUiAction`，完全复用跨进程 V8 沙箱与既有三档 Harness 围栏，零新增权限规则。
