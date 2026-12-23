> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：工作区、工作环境、宿主机文件、PRoot 容器、技能、MCP 运行时与 OAuth、插件、工具目录、联网搜索、自动化与调试接口

# 工作区、环境、技能、MCP、插件与自动化接口

本篇涵盖工作区与三层配置、工作环境与宿主机文件浏览、Android PRoot 容器、技能、MCP 配置与运行时、Agent Plugins 1.0.0、工具设置与联网搜索、自动化调度以及工具调试接口。

核心源码：[workenv.rs](../../core-rs/crates/mio-server/src/routes/workenv.rs) · [workenvs_full.rs](../../core-rs/crates/mio-server/src/routes/workenvs_full.rs) · [host_fs.rs](../../core-rs/crates/mio-server/src/routes/host_fs.rs) · [mcp_runtime.rs](../../core-rs/crates/mio-server/src/routes/mcp_runtime.rs) · [plugins.rs](../../core-rs/crates/mio-server/src/routes/plugins.rs) · [automations.rs](../../core-rs/crates/mio-server/src/routes/automations.rs) · [ops.rs](../../core-rs/crates/mio-server/src/routes/ops.rs) · [sync.rs](../../core-rs/crates/mio-server/src/routes/sync.rs) · [debug_harness.rs](../../core-rs/crates/mio-server/src/routes/debug_harness.rs)

---

## 一、工作区、三层配置与工作区钩子（`workenv.rs`）

| 方法与路径 | Handler | 内部逻辑与下游联动 |
|---|---|---|
| `GET /api/v1/workspaces`<br>`POST /api/v1/workspaces`<br>`GET /api/v1/workspaces/{id}`<br>`DELETE /api/v1/workspaces/{id}`<br>`PATCH /api/v1/workspaces/{id}/{name,avatar}` | `list/create/get/delete/rename/update_avatar` | `POST` 经 `validate_host_root_registration` 拦截 UNC / ADS / `file://` 以及将 `data_dir` 或其上下级目录注册为工作区；`avatar` 上限 4 MiB；`DELETE` 拒绝删除 `"default"`，仅移除数据库元数据而不删除宿主机目录，同时撤销 `.mio/hooks.json` 信任记录并删除 `agent_config(WORKSPACE)`；变更广播 `Invalidate(WORKSPACE)` |
| `GET /api/v1/workspaces/{id}/config`<br>`PUT /api/v1/workspaces/{id}/config`<br>`POST /api/v1/workspaces/{id}/config/reset` | `get/put/reset_workspace_config` | `GET` 计算 `Global ⊕ Workspace[id].overrides` 并固定 `workspaceId`；`PUT` 校验 27 键 Class A（拒绝 `workspaceId` 与 6 个 Class B 凭据键，传 `null` 恢复继承全局）。结果直接作为新建会话 `materialize_and_insert_session`（Copy-on-Create）及 `EffectiveSessionConfig`（`sandboxMode`、`sandboxNetwork` 与 ADR-0003 根目录）的上游基线；写与重置广播 `WORKSPACE` |
| `GET /api/v1/workspaces/{id}/hooks`<br>`POST /api/v1/workspaces/{id}/hooks/trust`<br>`DELETE /api/v1/workspaces/{id}/hooks/trust` | `get/trust/revoke_workspace_hooks` | `GET` 扫描 `<root>/.mio/hooks.json`（拦截符号链接越界，上限 512 KiB），计算 SHA-256 并与 `trusted_workspace_hooks.json` 比对；`POST trust` 支持传入 `expectedSha256` 防止 TOCTOU；已信任钩子由 `WorkspaceHookRunner` 执行（`Strict` 沙箱模式下在无网沙箱内运行，`MIO_HOOK_PAYLOAD` 截断至 16 KiB，退出码 2 拦截工具调用）；变更广播 `WORKSPACE` |

---

## 二、工作环境、宿主机目录浏览与 PRoot 容器

### 2.1 工作环境管理与受控文件读写（`workenvs_full.rs`，路由前缀 `/api/v1`）

- **目录根解析规则**：`"default"` 映射至 `default_dir`；非空 `host_path` 映射至宿主机对应路径；Android 挂载 `linux_env` 时解析容器 rootfs（未安装时返回 `None`，不静默回退到空 `files/` 目录）。
- **环境生命周期与探测**：
  - `GET/POST /workenvs`、`GET/DELETE /workenvs/{id}`（删除不清理宿主机 `host_path`）、`PATCH /workenvs/{id}/name`、`GET/PUT /workenvs/{id}/extension`、`GET /workenvs/{id}/resolve-dir`。
  - `GET /workenvs/capabilities`：Android 经 JNI 返回 PRoot 与特权轨道状态，桌面端探测本机 `rg` 与可用 Shell。
  - `POST /workenvs/host`：校验 `validate_host_root_registration`，按 `directAccess` 区分 `HostDirect` 与 `HostSandbox`。
  - `POST /workenvs/workspace-sources`：探测目录下 `AGENTS.md`、`CLAUDE.md`、`GEMINI.md` 及 `.mio/skills/`。
  - `GET /workenvs/{id}/stats`：最多扫描 50,000 项，跳过 `.git`、`node_modules` 与符号链接。
- **环境内文件读写与导入导出**：
  - `GET/DELETE /workenvs/{id}/files`、`POST /workenvs/{id}/files/entry`（使用 `create_new` 防止覆盖已有文件）。
  - `GET/PUT /workenvs/{id}/files/text`：读取上限 `512 KiB`，前 4 KiB 含 NUL 字节判定为二进制；写入支持 UTF-8、BOM、UTF-16LE/BE 与 Latin1。
  - `GET /workenvs/{id}/files/raw`：64 KiB 分块流式返回；HTML / SVG / JS / PDF 强制附加 `Content-Disposition: attachment` 与沙箱 CSP。
  - `POST /workenvs/{id}/files/import`：≤20 MiB 有界 Base64 解码，遇到同名文件自动顺延为 `foo (1).txt`。
  - `GET /workenvs/{id}/export-zip`：遵循 `.gitignore`，限制目录深度 ≤32、文件数 ≤10,000、总大小 ≤20 MiB。
- **失效广播**：写、删、导入广播 `WORKENV(id)`；涉及 PRoot 环境创建或删除时额外广播 `LINUX_ENV(id)`。

### 2.2 宿主机目录浏览器（`host_fs.rs`，路由前缀 `/api/v1`，纯查询或建目录不广播失效）

- **路由**：`GET /workenvs/fs/roots`、`GET /workenvs/fs/dirs`、`POST /workenvs/fs/mkdir`、`GET /workenvs/default/resolve-dir`。
- **平台行为**：Android 优先经 JNI `host_fs` 桥接（暴露外部存储、Shizuku、Root 路径）；桌面原生实现拦截 UNC / ADS / 盘符相对路径及 Windows 保留设备名（`CON`、`NUL`、`COM1-9` 等），单目录扫描上限 2,000 项、排序后截断至 500 项，并返回 `hasProjectInstructions` 标记。

### 2.3 Android PRoot LinuxEnv 生命周期（`sync.rs`，路由前缀 `/api/v1`）

- **路由**：`GET /linux-env`、`POST /linux-env/{envId}/{install,start-install,reinstall}`、`DELETE /linux-env/{envId}`、`GET /linux-env/{envId}/{image,path}`、`DELETE /linux-env/{envId}/failure`。
- **执行与进度广播**：非 Android 节点或未注入 `linux_env` 适配器时统一返回 `501 NOT_IMPLEMENTED`；自定义镜像 URL 拦截控制字符与非 HTTP(S) 协议。`start-install` 返回 `accepted=true` 后启动 500ms 间隔的后台观察任务（最长 10 分钟），进度签名变化时推送 `Invalidate(LINUX_ENV)`，进入终态后补推 `Invalidate(WORKENV)`（`/api/v1/info` 中的 `workenv.proot` 能力即时生效，无需重启）。

---

## 三、技能管理与 MCP 运行时 / OAuth 2.1（路由前缀 `/api/v1`）

### 3.1 技能管理（`workenv.rs`）

- **路由**：`GET/POST /skills`、`GET /skills/catalog`（聚合 `local`、`plugin`、`mcp` 与 25 组 `builtin` 四类来源）、`GET /skills/bundled`、`GET /skills/bundled/{id}`、`DELETE /skills/{name}`（符号链接仅执行 `unlink`）、`GET /skills/{name}/{tree,text}`（文本读取上限 `2 MiB`）、`PUT /skills/{name}/text`、`POST /skills/{name}/folder`、`DELETE /skills/{name}/entry`。写删操作广播 `SKILLS`。
- **已知路由缺口**：内核 `WorkspaceHooksManager::trust_project_skill()` 已实现，但尚未暴露对应 HTTP 路由，项目级 `.agents/skills/` 目前无法通过 API 授权放行；此外 `revoke(ws_id)` 尚未级联清理 `skill:{ws_id}:*`。

### 3.2 MCP 服务器配置与运行时（`workenv.rs`、`mcp_runtime.rs`）

- **配置 CRUD**：`GET /mcp-servers`（合并数据库记录与已启用插件提供的 `plugin::{pid}::{key}`，同 ID 时数据库配置优先）、`GET/PUT/DELETE /mcp-servers/{id}`。更新或删除时同步调用 `mcp_runtime.invalidate(id)`（删除时一并清理加密 OAuth 令牌），并广播 `MCP`、`MCP_RUNTIME`、`TOOL_CATALOG`、`SKILLS`。
- **4 种传输协议与错误映射**：
  - 支持 Stateless HTTP（`2026-07-28`）、Streamable HTTP（`2025-11-25`，遇 404 自动重新握手）、Legacy SSE（`2024-11-05`，校验同源 `endpoint`）与 Stdio 进程复用池（剥离 `MIO_*_TOKEN` 环境变量，独立采集 `4 KiB` `stderr_tail`，单行上限 `16 MiB`）。
  - 支持 120s / 300s 长任务白名单与 401 单次刷新 OAuth 重试；上游 4xx 映射为 `400`（避免触发前端全局 401 锁屏），5xx、网络错误与 SHA-256 校验不匹配映射为 `502`。
- **运行时与 OAuth 2.1 路由**：
  - **工具与连接状态**：`POST /tools/catalog/refresh-mcp`、`GET /mcp-runtime/snapshot`、`POST /mcp-runtime/{list-tools,check}`、`POST /mcp-runtime/invalidate/{serverId}`。
  - **资源、技能与提示词**：`POST /mcp-runtime/{read-resource,list-resources,read-directory,list-skills,get-skill,read-skill-file,list-prompts,get-prompt}`（`read-resource` 自动剔除 CSP `*` 通配符；`read-skill-file` 支持 SHA-256 校验）。
  - **MCP App 交互代理**：`POST /mcp-runtime/call-app-tool`，供双端沙箱 iframe / WebView 回调执行 `tools/call`，支持 MCP Tasks 异步轮询与 `tasks/cancel`。
  - **OAuth 2.1 授权（RFC 9728 / 8414 / 7591 / 8707 + PKCE S256）**：`GET /mcp-runtime/oauth/state`、`POST /mcp-runtime/oauth/{start,callback}`、`DELETE /mcp-runtime/oauth/{serverId}`。出站元数据发现 URL 均经 SSRF 校验并禁止重定向，`state` 为一次性 10 分钟 TTL，获取的令牌加密存入 `ToolSettingsStore`。

---

## 四、Agent Plugins 1.0.0 生命周期与 UI 桥（`plugins.rs`）

| 方法与路径 | Handler | 内部逻辑与失效广播 |
|---|---|---|
| `GET /api/v1/plugins`<br>`GET /api/v1/plugins/runtime-status`<br>`GET /api/v1/plugins/dev` | `list_plugins`<br>`plugin_runtime_status`<br>`list_dev_plugins` | 扫描 `<data_dir>/plugins` 并校验 Agent Plugins 1.0.0 清单（拒绝旧版 `manifest.json`），损坏包归入 `broken`；`/dev` 扫描所有工作区与宿主机工作环境下的 `plugins/` 子目录 |
| `POST /api/v1/plugins/stage-zip`<br>`POST /api/v1/plugins/stage/cancel` | `stage_plugin_zip`<br>`cancel_plugin_stage` | 执行归档安全检查（压缩包 ≤32 MiB、条目 ≤1,000、单文件 ≤16 MiB、解压总大小 ≤64 MiB、拒绝符号链接与路径穿越），平铺单层外包目录后执行三档风险评估（Tier-3 高风险插件标记 `requiresSecondConfirm=true`） |
| `POST /api/v1/plugins/install`<br>`PATCH /api/v1/plugins/{id}/{enabled,ui-enabled}`<br>`DELETE /api/v1/plugins/{id}`<br>`GET/PUT /api/v1/plugins/{id}/config*` | `install/toggle/uninstall/config` | `install` 核对高风险二次确认与全局工具重名冲突，原子替换目录后调用 `kernel.restart_plugin`（失效旧 `mcp.json`、停止 Daemon / WS、驱逐 QuickJS Isolate 并按新配置对账启动）；`uninstall` 额外清理插件关联的 MCP OAuth 令牌。`install`、`enabled`、`uninstall`、`set_config` 均广播 `PLUGINS`、`TOOLS`、`TOOL_CATALOG`、`SKILLS`、`MCP`、`MCP_RUNTIME`；运行态异常或状态迁移时由 `attach_plugin_runtime_hook` 自动推送 `PLUGINS` |
| `GET /api/v1/plugins/{id}/ui-asset?path=`<br>`POST /api/v1/plugins/{id}/ui-action/{fn}` | `get_plugin_ui_asset`<br>`invoke_plugin_ui_action` | 要求插件同时满足 `enabled && ui_enabled`；静态资源上限 16 MiB，禁止访问 `.data` 目录或符号链接越界，并附加沙箱 CSP；`ui-action` 承载 Desktop `PluginUiPanel` 与 Android `PluginUiSandboxBody` 的 `window.mioApp.invoke` 桥接调用，在 QuickJS 中执行（35s 超时，拦截原型链属性名） |

---

## 五、工具目录、联网搜索、自动化与调试接口（路由前缀 `/api/v1`）

- **工具目录、描述覆写与加密设置（`ops.rs`、`sync.rs`）**：
  - `GET /tools/catalog`：汇总内置工具、插件工具（按权限收口）与 MCP 工具。
  - `GET/PUT /tools/descriptions`：覆写工具描述（数据库写入失败时自动回滚内存态，广播 `TOOLS`）。
  - `GET /tools/settings`、`PUT /tools/settings/{vercel-key,hanime-cookie,mcp-long-task,mcp-oauth}`：凭据经 `ApiKeyCipher` 加密写入 `server_setting`，广播 `TOOLS`。
  - `POST /tools/vercel/{search,fetch}`：校验上游响应 `gatewayToolCalls > 0`，防止模型未实际调用网关搜索时返回幻觉结果。
- **联网搜索服务（`ops.rs`）**：
  - `GET /web-search/settings`、`PUT /web-search/services`、`PATCH /web-search/services/{id}/enabled`（及列表启停更新）、`DELETE /web-search/services/{id}`、`POST /web-search/query`。
  - 支持 Zhipu、Brave、Exa、DeepSeek、SearXNG 五种引擎；每条已启用且配置完整的服务由 `WebSearchToolProvider` 动态注册为 `web_search_api` 分组下的独立工具。保存时校验 `toolName` 合法性并拦截重名或内置工具冲突；写、启停、删除同步广播 `WEB_SEARCH`、`TOOL_CATALOG`、`TOOLS`。
- **自动化调度引擎（`automations.rs`）**：
  - `GET /automations`（过滤隐藏 `System` 级任务）、`GET /automations/config-base`（合并 Global 与 Session 配置并标注字段来源）、`GET /automations/execution-error/{sid}`（保留最近 200 条错误记录）。
  - `POST /automations/create`、`GET/PUT/DELETE /automations/{id}`（访问 `System` 任务返回 `403`）、`POST /automations/{id}/copy`（复制件默认停用）、`PATCH /automations/{id}/{scope,binding}`（禁止绑定 `Subagent` 会话）。
  - `POST /automations/tick`：原子抢占到期任务与并发槽，并同步宿主机 `WakeupSchedulerBackend`。
  - `POST /automations/{id}/run`：执行单任务单飞与全局最多 4 并发控制（冲突返回 `409`）；支持 `Child`、`SessionWake`、`Inject` 三种投递模式及 `cancel_on_job_id` 条件自动停用；运行状态变化按需广播 `ACTIVE_AUTOMATIONS`、`SESSIONS`、`AUTOMATION_DELIVERIES`、`AUTOMATIONS`（另见 `sync.rs` 中的 `GET /api/v1/runs/active-automations`）。
- **内循环工具调试桩（`debug_harness.rs`）**：
  - `GET /debug/tools?group=`、`POST /debug/tools/exec`：仅在环境变量 `MIO_ENABLE_TOOL_HARNESS=1` 时启用，未开启时返回 `404`。
  - 单次请求支持执行 `1..=32` 个工具调用（`#[serde(deny_unknown_fields)]`，`timeoutSecs=0` 返回 400），复用生产环境的 `validate_known_args` 与 32k L1 Spill；注意调试桩的并发分组仅判断 `effective_execution_mode == Parallel`，比生产 `tool_exec` 的只读连续批规则更宽松。
