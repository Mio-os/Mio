> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：Agent Plugins 1.0.0 包结构、mio.* JavaScript SDK、53 项权限分级、QuickJS 运行时、Daemon 与轻 UI 桥协议

# Agent Plugins 1.0.0 SDK 与权限矩阵

核心源码：[agent_plugin.rs](../../core-rs/crates/mio-plugin/src/agent_plugin.rs) · [manifest.rs](../../core-rs/crates/mio-plugin/src/manifest.rs) · [preamble.rs](../../core-rs/crates/mio-plugin/src/preamble.rs) · [host_bridge.rs](../../core-rs/crates/mio-plugin/src/host_bridge.rs) · [quickjs_engine.rs](../../core-rs/crates/mio-plugin/src/quickjs_engine.rs) · [daemon.rs](../../core-rs/crates/mio-plugin/src/daemon.rs)

---

## 一、包结构与清单校验

`read_agent_plugin_from_dir()` 仅接受符合 Agent Plugins 1.0.0 规范的插件目录，不接受仅包含旧版 `manifest.json` 的包。解压 ZIP 安装包时，`normalize_extracted_plugin_dir()` 会自动平铺 GitHub 归档常见的单层外层目录：

```text
my-plugin/
├── plugin.json              # 必填："$schema" 须包含 "agent-plugins.org/schemas/1.0.0/"，且含非空 "name"（可选 version/description）
├── skills/                  # 可选：<skill-name>/SKILL.md（启用后并入统一技能目录）
├── mcp.json                 # 可选：{"mcpServers": { "<name>": { "transport"?, "url"?, "command"?, "args"?, "headers"? } }}
└── com.mine.mio/            # 可选：Mio 反向域名扩展目录
    ├── extension.json       # 可选：{ id?, displayName?, entry?, permissions[], tools[], hooks[], settings[], runtime?, commands[], ui? }
    ├── main.js              # QuickJS 入口脚本（声明 tools/hooks/runtime 时必填，路径禁含 `/`、`\`、`..`）
    └── ui/                  # 可选：嵌入式轻 UI 静态资源（HTML/CSS/JS/图片）
```

`validate_manifest` 执行以下清单校验规则：

- **`id` 格式**：长度 `1..=64`，不可用 `.` 开头，仅允许 ASCII 字母、数字与 `-`、`_`、`.`，且不可包含 `..`。
- **`tools[]` 唯一性**：工具名称非空，且同一插件内不可重复。
- **钩子与权限一致性**：若声明了 `hooks[]` 但未在 `permissions` 中包含 `agent.hooks`，安装风险等级自动升为 Tier-3，且运行期未授权钩子会被直接拦截。

---

## 二、安装期风险分级与 53 项显式权限键

Rust 核心 [manifest.rs](../../core-rs/crates/mio-plugin/src/manifest.rs#L5-L67) 定义了 53 项显式 Tier-2 / Tier-3 权限键（包含规范权限键与通用宿主别名，替代早期已移除的 JVM 版 41 项 `PluginPermission.kt`），并支持 `:` 前缀域名匹配（如 `http:https://api.example.com`、`ws:wss://...`）。当插件包含 `mcp.json` 时，安装评估也会按 MCP 传输类型相应上调风险等级。

### 2.1 Tier-3 高敏权限（32 项，安装期需二次确认）

| 分类 | 权限键 |
|---|---|
| 会话、消息与助手写入（5 项） | `sessions.write`、`sessions.fork`、`messages.write`、`assistants.write`、`presets.write` |
| 记忆、知识库与工作区写入（6 项） | `memory.write`、`knowledge.write`、`media.write`、`workenv.write`、`automation.write`、`skills.write` |
| 供应商、MCP 与设置管理（5 项） | `settings.write`、`providers.read`、`providers.write`、`mcp.read`、`mcp.write` |
| 代理执行、运维与设备控制（7 项） | `tools.invoke`、`agent.hooks`、`agent.run_task`、`backup.manage`、`storage.clean`、`debug.read`、`device.control` |
| 通用宿主别名（9 项） | `shell`、`exec`、`fs.write`、`fs.host`、`fs.all`、`system`、`browser`、`env`、`process` |

**其他触发 Tier-3 的条件**：
- `mcp.json` 中存在任意 `Stdio` 本地子进程 MCP 服务器。
- 声明了 `hooks` 但未在 `permissions` 中声明 `agent.hooks`。

### 2.2 Tier-2 隐私权限（21 项，安装期展示隐私提醒）

| 分类 | 权限键 |
|---|---|
| 会话、消息与模型读取（6 项） | `sessions.read`、`messages.read`、`assistants.read`、`models.read`、`presets.read`、`llm.complete` |
| 记忆、知识库与工作区读取（6 项） | `memory.read`、`knowledge.read`、`media.read`、`voice`、`workenv.read`、`skills.read` |
| 自动化、设置与统计读取（3 项） | `automation.read`、`settings.read`、`stats.read` |
| 通用宿主别名（6 项） | `network`、`websocket`、`clipboard`、`chat.read`、`notifications`、`fs.read` |

**其他触发 Tier-2 的条件**：
- `mcp.json` 中存在远端 `HTTP` 或 `SSE` MCP 服务器。

### 2.3 Tier-1 常规权限（无需额外高敏确认）

未列入上述 53 项的基础隔离能力，包括插件私有 `kv`、`config`、`log` 以及事件发送 `events.emit`。

---

## 三、`mio.*` JavaScript SDK 参考（30 个命名空间 / 107 个方法 / 113 个宿主原语）

QuickJS 启动时注入 [preamble.rs](../../core-rs/crates/mio-plugin/src/preamble.rs) 与 `web_polyfills.rs`（提供 `setTimeout`、`URL`、`atob`、`btoa`、`TextEncoder` 等 Web API）。除 `mio.config`、`mio.kv`、`mio.log` 与 `console.*` 始终可用外，其余命名空间通过 `__mio_has("__mio_xxx")` 按已授权限按需挂载；未授权方法不会注入 JS 环境，后端 `host_bridge` 在执行调用时也会再次校验权限。

| # | 命名空间 | 暴露方法（全部返回 `Promise`） | 权限依赖 |
|---:|---|---|---|
| 1 | `mio.config` | `get(key)`, `all()` | 基础（读取本插件 `settings` 配置） |
| 2 | `mio.kv` | `get(k)`, `set(k,v)`, `remove(k)`, `delete(k)`, `keys()`, `getJson(k,fb)`, `setJson(k,v)` | 基础（本插件隔离 KV 存储） |
| 3 | `mio.log` | `debug(m)`, `info(m)`, `warn(m)`, `error(m)`（同步挂载到 `console.*`） | 基础 |
| 4 | `mio.http` | `request(arg)`, `get(url,headers)`, `post(url,body,headers)` | `network` / `http:<origin>`（经 SSRF 校验） |
| 5 | `mio.ws` | `connect(urlOrOpts,opts)`, `send(data,connId)`, `close(codeOrOpts,reason,connId)`, `status(connId)`, `list()` | `websocket` / `ws:<origin>`（仅限 Daemon 与受控连接） |
| 6 | `mio.events` | `emit(event,payload,scope)` | 事件发送 |
| 7 | `mio.turn` | `reportActivity(label)` | `agent.hooks`（更新前端 `LiveViewDto.activity`） |
| 8 | `mio.sessions` | `list(q)`, `get(id)`, `getConfig(id)`, `create(arg)`, `update(id,obj)`, `updateConfig(id,obj)`, `delete(id)`, `fork(id,obj)` | `sessions.read` / `sessions.write` / `sessions.fork` |
| 9 | `mio.messages` | `list(sid,q)`, `get(sid,mid)`, `append(sid,obj)`, `delete(sid,mid)` | `messages.read` / `messages.write` |
| 10 | `mio.assistants` | `list()`, `get(id)`, `getDefault()`, `getConfig(id)`, `create(arg)`, `update(id,obj)`, `delete(id)` | `assistants.read` / `assistants.write` |
| 11 | `mio.models` | `list()`, `getDefault()` | `models.read` |
| 12 | `mio.agent` | `send(sid,obj)`, `stop(sid)`, `status(sid)`, `steer(sid,obj)`, `regenerate(sid,mid)`, `compact(sid)`, `runTask(arg)` | `sessions.write` / `agent.run_task` |
| 13 | `mio.llm` | `complete(arg)` | `llm.complete` |
| 14 | `mio.media` | `info(ref)`, `outboundUrl(ref)`, `toBase64(ref)`, `fileInfo(ref)`, `fileDigest(ref,off,len)`, `videoInfo(ref)`, `videoToBase64(ref)`, `importImage(b64OrObj,name)`, `delete(refs)` | `media.read` / `media.write` |
| 15 | `mio.voice` | `profiles()`, `tts(textOrOpts,opts)`, `asr(b64OrOpts,opts)` | `voice` |
| 16 | `mio.tools` | `list()`, `call(name,args,sid)` | `tools.invoke` |
| 17 | `mio.memory` | `list(q)`, `read(q)`, `write(q)`, `delete(q)` | `memory.read` / `memory.write` |
| 18 | `mio.knowledge` | `list()`, `search(kbId,query,topK)`, `listDocuments(id)`, `createBase(arg)`, `deleteBase(id)`, `importText(id,arg)`, `deleteDocument(id)` | `knowledge.read` / `knowledge.write` |
| 19 | `mio.presets` | `list()`, `get(id)`, `upsert(arg)`, `delete(id)` | `presets.read` / `presets.write` |
| 20 | `mio.workenv` | `list(arg)`, `read(arg)`, `write(arg)`, `delete(arg)` | `workenv.read` / `workenv.write` |
| 21 | `mio.automation` | `list()`, `upsert(arg)`, `delete(id)` | `automation.read` / `automation.write` |
| 22 | `mio.skills` | `list()`, `read(name)` | `skills.read` |
| 23 | `mio.settings` | `get()`, `update(arg)` | `settings.read` / `settings.write` |
| 24 | `mio.stats` | `summary(arg)`, `storage()` | `stats.read` |
| 25 | `mio.providers` | `list()` | `providers.read` |
| 26 | `mio.mcp` | `list()` | `mcp.read` |
| 27 | `mio.backup` | `summary()`, `exportBackup(arg)` | `backup.manage` |
| 28 | `mio.storage` | `scanOrphans()`, `cleanOrphans(cats)` | `storage.clean` |
| 29 | `mio.debug` | `networkLogs(limit)`, `clearNetworkLogs()`, `logcat(limit)` | `debug.read` |
| 30 | `mio.device` | `permissions()`, `mobileStatus()`, `petSettings()`, `updatePetSettings(patch)` | `device.control` |

---

## 四、Daemon 守护进程与轻 UI `iframe` 桥协议

### 4.1 Daemon 守护进程 (`runtime`)

- 插件可在 `extension.json` 中声明 `runtime`，按需实现 `on_start`、`on_poll`（周期轮询）、`on_event`（订阅系统信号与 `ws.*` 连接事件）与 `on_stop` 回调。
- `mio-plugin/src/daemon.rs` 与 `ws_hub.rs` 负责守护任务的生命周期启停、连接管理、异常状态记录与卸载清理。

### 4.2 轻 UI 沙盒桥 (`window.mioApp.invoke`)

- **沙盒加载**：前端将插件 `com.mine.mio/ui/` 资源装入不含 `allow-same-origin` 的沙盒 `iframe`；Desktop 端会将不超过 `8 MiB` 的相对资源内联，并注入 `--mio-*` 主题 CSS 变量。
- **前端桥接**：页面脚本调用 `window.mioApp.invoke(action, payload)`，经 `postMessage` 发送 `{ kind: "bridge-call", ... }`（兼容旧格式 `type: "plugin:action"`）至宿主外壳。
- **后端执行**：宿主外壳请求 `POST /api/v1/plugins/{id}/action`，由 Rust 核心在 QuickJS 中执行对应 handler，再通过 `bridge-reply` 消息将 JSON 结果回传给 `iframe`。
