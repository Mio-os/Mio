> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：Agent Plugins 1.0.0 包结构、30 命名空间 / 107 个 `mio.*` JS API、53 项 Tier-2/3 权限矩阵、QuickJS 运行时、Daemon 与 Plugin UI 桥协议

# Agent Plugins 1.0.0 SDK 与权限矩阵

核心源码：[agent_plugin.rs](../../core-rs/crates/mio-plugin/src/agent_plugin.rs) · [manifest.rs](../../core-rs/crates/mio-plugin/src/manifest.rs) · [preamble.rs](../../core-rs/crates/mio-plugin/src/preamble.rs) · [host_bridge.rs](../../core-rs/crates/mio-plugin/src/host_bridge.rs) · [quickjs_engine.rs](../../core-rs/crates/mio-plugin/src/quickjs_engine.rs) · [daemon.rs](../../core-rs/crates/mio-plugin/src/daemon.rs)

---

## 一、开放标准包结构（严格 Agent Plugins 1.0.0，零旧版兼容）

`read_agent_plugin_from_dir()` 拒绝任何仅含旧版 `manifest.json` 的包，同时在解压 ZIP 时自动调用 `normalize_extracted_plugin_dir()` 平铺 GitHub 归档形成的单层外包装目录：

```text
my-plugin/
├── plugin.json              # 必填："$schema" 须包含 "agent-plugins.org/schemas/1.0.0/"，且含非空 "name"（可选 version/description）
├── skills/                  # 可选：<skill-name>/SKILL.md（自动并入统一技能目录）
├── mcp.json                 # 可选：{"mcpServers": { "<name>": { "transport"?, "url"?, "command"?, "args"?, "headers"? } }}
└── com.mine.mio/            # 可选：Mio 反向域名扩展目录
    ├── extension.json       # 可选：{ id?, displayName?, entry?, permissions[], tools[], hooks[], settings[], runtime?, commands[], ui? }
    ├── main.js              # QuickJS 入口脚本（声明 tools/hooks/runtime 时必填，路径禁 `/`、`\`、`..`）
    └── ui/                  # 可选：嵌入式轻 UI 静态资源（HTML/CSS/JS/图片）
```

**清单校验规则（`validate_manifest`）**：
- `id`：长度 `1..=64`，不能以 `.` 开头，仅允许 ASCII 字母数字与 `-`/`_`/`.`，禁含 `..`；
- `tools[]`：工具名非空且插件内不可重复；
- 若声明 `hooks[]` 但未在 `permissions` 中声明 `agent.hooks`，风险评估强制升为 **Tier-3 高敏**，且运行期未授权钩子直接拦截。

---

## 二、安装期三档风险围栏与 53 项显式权限键

> **核对纠偏**：旧文档多处写“41 项权限”（那是已退役 JVM `PluginPermission.kt` 的历史数量）。Rust 真核 [manifest.rs](../../core-rs/crates/mio-plugin/src/manifest.rs#L5-L67) 实际定义了 **53 项显式 Tier-2 / Tier-3 键**（含标准键 + 通用宿主别名），并支持 `:` 前缀匹配（如 `http:https://api.example.com`、`ws:wss://...`），外加安装包含 Stdio/HTTP/SSE `mcp.json` 时的风险提级。

### 2.1 Tier-3 高敏权限（32 项，必须强制二次确认）
- **23 项规范高敏键**：`sessions.write`、`messages.write`、`assistants.write`、`tools.invoke`、`memory.write`、`knowledge.write`、`presets.write`、`media.write`、`workenv.write`、`automation.write`、`skills.write`、`sessions.fork`、`settings.write`、`providers.read`、`providers.write`、`mcp.read`、`mcp.write`、`backup.manage`、`storage.clean`、`debug.read`、`device.control`、`agent.hooks`、`agent.run_task`
- **9 项通用宿主别名**：`shell`、`exec`、`fs.write`、`fs.host`、`fs.all`、`system`、`browser`、`env`、`process`
- **附加触发条件**：`mcp.json` 中存在任意 `Stdio` 本地子进程 MCP 服务器；或声明了 `hooks` 却未声明 `agent.hooks`。

### 2.2 Tier-2 隐私权限（21 项，安装期弹出隐私提醒）
- **15 项规范隐私键**：`sessions.read`、`messages.read`、`assistants.read`、`models.read`、`memory.read`、`knowledge.read`、`presets.read`、`media.read`、`voice`、`workenv.read`、`automation.read`、`skills.read`、`settings.read`、`stats.read`、`llm.complete`
- **6 项通用宿主别名**：`network`、`websocket`、`clipboard`、`chat.read`、`notifications`、`fs.read`
- **附加触发条件**：`mcp.json` 中存在远端 `HTTP` / `SSE` MCP 服务器。

### 2.3 Tier-1 常规权限（无需额外高敏确认）
未命中上述 53 项的基础能力（如插件自带隔离 `kv`、`config`、`log`、事件发送 `events.emit` 等）。

---

## 三、全量 `mio.*` JavaScript SDK 参考（30 命名空间 / 107 方法 / 113 宿主原语）

QuickJS 启动时注入 [preamble.rs](../../core-rs/crates/mio-plugin/src/preamble.rs) 与 `web_polyfills.rs`（`setTimeout`/`URL`/`atob`/`btoa`/`TextEncoder` 等）。除基础的 `config`、`kv`、`log` 与 `console.*` 始终存在外，其余命名空间按 `__mio_has("__mio_xxx")` **按权限按需挂载**——未授权的方法在 JS 侧根本不会暴露，后端 `host_bridge` 亦会做二次鉴权。

| # | 命名空间 | 暴露方法（全部返回 `Promise`） | 典型权限依赖 |
|---:|---|---|---|
| 1 | `mio.config` | `get(key)`, `all()` | 基础（读取本插件 `settings` 配置） |
| 2 | `mio.kv` | `get(k)`, `set(k,v)`, `remove(k)`, `delete(k)`, `keys()`, `getJson(k,fb)`, `setJson(k,v)` | 基础（本插件隔离 KV 存储） |
| 3 | `mio.log` | `debug(m)`, `info(m)`, `warn(m)`, `error(m)`（同步挂载到 `console.*`） | 基础 |
| 4 | `mio.http` | `request(arg)`, `get(url,headers)`, `post(url,body,headers)` | `network` / `http:<origin>`（过 SSRF 校验） |
| 5 | `mio.ws` | `connect(urlOrOpts,opts)`, `send(data,connId)`, `close(codeOrOpts,reason,connId)`, `status(connId)`, `list()` | `websocket` / `ws:<origin>`（仅 Daemon/受控连接） |
| 6 | `mio.events` | `emit(event,payload,scope)` | 事件发送 |
| 7 | `mio.turn` | `reportActivity(label)` | `agent.hooks`（实时更新前端 `LiveViewDto.activity`） |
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

## 四、Daemon 守护进程与 Plugin UI `iframe` 桥协议

1. **守护进程 (`runtime`)**：
   - 插件可在 `extension.json` 声明 `runtime`（支持 `on_start`、`on_poll` 周期轮询、`on_event` 订阅系统信号与 `ws.*` 连接事件、`on_stop`）。
   - `mio-plugin/src/daemon.rs` + `ws_hub.rs` 负责生命周期启停、连接管理、异常状态记录与卸载时优雅清理。
2. **轻 UI 沙盒桥 (`window.mioApp.invoke`)**：
   - 前端将插件 `com.mine.mio/ui/` 打包进无 `allow-same-origin` 的沙盒 `iframe`（Desktop 内联 ≤ `8 MiB` 相对资源并注入 `--mio-*` CSS 变量）；
   - 页面脚本调用 `window.mioApp.invoke(action, payload)` → 经 `postMessage({ kind: "bridge-call", ... })`（兼容旧 `type: "plugin:action"`）发给宿主外壳 → 外壳转发 `POST /api/v1/plugins/{id}/action` → Rust 真核在 QuickJS 中执行对应 handler 并通过 `bridge-reply` 回传 JSON 结果。
