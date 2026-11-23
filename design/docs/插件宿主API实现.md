# 插件宿主 API 平台实现

> 范围：`core:domain`（权限与宿主端口）+ `core:plugin`（清单校验、Rhino 沙箱权限门控桥、后台运行适配）+ `core:runtime`（`PluginHostApiImpl`、`PluginDaemonRunner`）+ `feature:tools`（三档权限安装弹窗与详情运行态）+ `app`（DI 与保活联动）。

---

## 1. 架构边界（内部宿主 vs. 外部插件）

- **内部（Mio 宿主）**：只提供标准化领域 API（`mio.*`）、三档权限门禁、后台生命周期驱动与宿主事件派发；**不内置任何具体外部平台路由、群聊缓冲或自动建会话策略**。
- **外部（插件）**：独立的业务逻辑层，按自身需求调用 `mio.*` API。`manifest.tools` 仅用于向大模型暴露工具（可为空 `[]`）；`manifest.settings` 仅声明必须由用户填写的参数。

---

## 2. 权限分级与运行时门禁

唯一权威源：`core/domain/src/main/java/com/mine/mio/core/domain/tool/PluginPermission.kt`。

| 分级 | 安装弹窗展示 | 权限键 | 解锁能力 |
|---|---|---|---|
| **基础白名单（STANDARD）** | 常规展示 | `http` / `ws` / `runtime` / `agent.send` | `mio.http.*` / `mio.ws.*` 托管长连接 / `manifest.runtime` 后台驱动 / `mio.agent.send·stop·status` |
| **隐私读取（PRIVACY）** | 醒目提示 | `sessions.read` / `messages.read` / `assistants.read` / `models.read` / `memory.read` / `knowledge.read` / `presets.read` / `media.read` | 只读查询会话、消息、助手配置、脱敏模型、记忆、知识库检索、预设/世界书/正则与媒体库元信息/公网链接/Base64（受单图 9MB 上限约束） |
| **高危写入与高敏控制（HIGH_RISK）** | 红色强警告 + 安装二次确认 | `sessions.write` / `messages.write` / `assistants.write` / `tools.invoke` / `memory.write` / `presets.write`（及后续全域开放的高敏/写入权限） | 增删改核心资产、直调内置与 MCP 工具、访问高敏凭据或系统级能力（安装时点「安装」后强制再弹一次二次确认） |

- 私有内置（无需声明、按 `pluginId` 隔离）：`mio.config`、`mio.kv`（含 `getJson`/`setJson`，512 KB 上限）、`mio.log`。
- **无数据红线，只设三档围栏**：凡用户可达的数据与能力均可经标准 `mio.*` 宿主 API 开放，按风险归入上述三档；授权在安装期集中判定，运行期按已授范围连续执行。
- **必经围栏出口与运行时硬门禁**：`PluginHostBridges` / `PluginWebSocketBridges` / `PluginMediaBridges` 只向沙箱挂载已声明权限对应的底层桥与 ES5 方法，未声明权限在 JS 中一律 `undefined`；引擎层保持 `DenyAllShutter` 禁无审计 Java 反射，确保任何插件无法绕过权限声明与安装围栏。

---

## 3. 后台驱动、通用 WebSocket 托管与事件隐私隔离

- 清单声明 `manifest.runtime`（需 `"runtime"` 权限）：`onStart`（可选初始化）、`onPoll` + `pollIntervalMs >= 500`（可选轮询）、`onEvent` + `events`（`turn.ended` / `turn.failed` / `session.deleted` / `ws.open` / `ws.message` / `ws.closed` / `ws.error`；订阅 `ws.*` 须同时声明 `"ws"` 权限）。
- **通用 WebSocket 托管（`PluginWebSocketHub` + `OkHttpPluginWebSocketClient`）**：
  - 宿主复用共享 `OkHttpClient` 维持底层 `ws`/`wss` 长连接（单插件最多 4 条，按 `(pluginId, connectionId)` 隔离并以代次令牌屏蔽旧连接迟到回调），向 JS 暴露 `mio.ws.connect / send / close / status / list`。
  - 帧与生命周期事件经 `PluginRuntimeAdapter.directedEvents` 汇入 `PluginDaemonRunner`，按插件单通道严格串行（FIFO）派发至 `onEvent`，避免同插件并发读写 `mio.kv`；插件停用、改配置、缺少必填项或卸载时自动断开其全部长连接。
- **事件隐私隔离**（`PluginDaemonRunner`）：
  - 未获批 `messages.read` 的插件，仅接收 `initiatedBySelf == true` 的 `turn.ended` / `turn.failed`（即该插件自己通过 `mio.agent.send` 发起的回合），绝不广播普通聊天内容。
  - `session.deleted` 仅派发给具备 `sessions.read` 或 `sessions.write` 的订阅插件；`ws.*` 仅定向派发给持该连接且声明 `"ws"` 权限的所属插件。
- 存在活跃的 `runtime` 插件时，`PluginDaemonRunner` 自动同步 `MioDaemonService` 前台保活服务；全部停用时自动释放。
