> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：工作区/三层配置/钩子（12）、工作环境（20）、宿主机文件系统（4）、PRoot LinuxEnv（8）、技能（11）、MCP 配置与运行时/OAuth（22）、插件 1.0.0（13）、工具目录与联网搜索（15）、自动化（12）与 Debug Harness（2）共 **119 端点**的全链路逻辑

# 工作区、环境、技能、MCP、插件、自动化与调试 API（119 端点）

核心源码：[workenv.rs](../../core-rs/crates/mio-server/src/routes/workenv.rs) · [workenvs_full.rs](../../core-rs/crates/mio-server/src/routes/workenvs_full.rs) · [host_fs.rs](../../core-rs/crates/mio-server/src/routes/host_fs.rs) · [mcp_runtime.rs](../../core-rs/crates/mio-server/src/routes/mcp_runtime.rs) · [plugins.rs](../../core-rs/crates/mio-server/src/routes/plugins.rs) · [automations.rs](../../core-rs/crates/mio-server/src/routes/automations.rs) · [ops.rs](../../core-rs/crates/mio-server/src/routes/ops.rs) · [sync.rs](../../core-rs/crates/mio-server/src/routes/sync.rs) · [debug_harness.rs](../../core-rs/crates/mio-server/src/routes/debug_harness.rs)

---

## 一、工作区、三层配置与零信任 Hooks（`workenv.rs` 12 端点）

| 方法与路径 | Handler | 覆盖的内部逻辑与下游联动 |
|---|---|---|
| `GET/POST /api/v1/workspaces`<br>`GET/DELETE /api/v1/workspaces/{id}`<br>`PATCH /api/v1/workspaces/{id}/{name,avatar}` | `list/create/get/delete/rename/update_avatar` | `POST` 经 `validate_host_root_registration` 阻断 UNC/ADS/`file://` 以及把 `data_dir` 及其任意上下级注册为工作区；`avatar` 上限 4 MiB；`DELETE` 禁删 `"default"`、**仅删元数据绝不删磁盘目录**，同时级联撤销 `.mio/hooks.json` 信任指纹并删 `agent_config(WORKSPACE)`；写删广 `Invalidate(WORKSPACE)` |
| `GET/PUT /api/v1/workspaces/{id}/config`<br>`POST /api/v1/workspaces/{id}/config/reset` | `get/put/reset_workspace_config` | `GET` 计算 `Global ⊕ Workspace[id].overrides` 并锁 `workspaceId`；`PUT` 严检 27 键 Class A（拒 `workspaceId` 与 6 个 Class B 凭据键，`null` 恢复继承全局）；**下游联动**：直接作为新建会话 `materialize_and_insert_session`（Copy-on-Create）和 `EffectiveSessionConfig`（`sandboxMode`/`sandboxNetwork` + ADR-0003 根目录）的源头；写重置广 `WORKSPACE` |
| `GET /api/v1/workspaces/{id}/hooks`<br>`POST/DELETE /api/v1/workspaces/{id}/hooks/trust` | `get/trust/revoke_workspace_hooks` | `GET` 扫描 `<root>/.mio/hooks.json`（防软链逃逸、≤512 KiB）算 SHA-256 与 `trusted_workspace_hooks.json` 比对；`POST trust` 可校验 `expectedSha256` 防 TOCTOU；信任后触发 `WorkspaceHookRunner`（`Strict` 沙箱下强制无网沙箱执行、`MIO_HOOK_PAYLOAD` 截 16 KiB、退出码 2 拦截工具）；变态广 `WORKSPACE` |

---

## 二、工作环境、宿主机文件浏览与 PRoot LinuxEnv（32 端点）

### 2.1 工作环境与受控文件读写（`workenvs_full.rs` 20 端点）
- **目录根解析铁律**：`"default"` → `default_dir`；非空 `host_path` → `host_path`；Android 挂 `linux_env` 时查容器 rootfs（未装返回 `None`，绝不静默回退空 `files/`）。
- **端点组**：
  - 环境 CRUD 与扩展：`GET/POST /workenvs`、`GET /workenvs/capabilities`（Android JNI 返回 PRoot/特权轨详情，桌面探测 `rg`/Shell）、`POST /workenvs/host`（`validate_host_root_registration` + `directAccess` 区分 `HostDirect` vs `HostSandbox`）、`POST /workenvs/workspace-sources`（探测 `AGENTS.md`/`CLAUDE.md`/`GEMINI.md` 与 `.mio/skills/`）、`GET/DELETE /workenvs/{id}`（绝不删宿主机 `host_path`）、`PATCH .../name`、`GET/PUT .../extension`、`GET .../resolve-dir`、`GET .../stats`（扫 ≤50k 跳 `.git`/`node_modules`/软链）；
  - 文件操作：`GET/DELETE /workenvs/{id}/files`、`GET/PUT .../files/text`（读硬限 `512 KiB`、前 4 KiB NUL 判二进制、写支持 UTF-8/BOM/UTF-16LE/BE/Latin1）、`GET .../files/raw`（64 KiB 流式 + 高危 HTML/SVG/JS/PDF 强制 `attachment` + 沙盒 CSP 防 XSS）、`POST .../files/entry`（`create_new` 防覆写）、`POST .../files/import`（≤20 MiB 有界 Base64，重名自动顺延 `foo (1).txt`）、`GET .../export-zip`（遵守 `.gitignore`，深 ≤32 / 文件 ≤10k / ≤20 MiB）。
  - 失效广播：写删导入广 `WORKENV(id)`，PRoot 建删额外广 `LINUX_ENV(id)`。

### 2.2 宿主机目录浏览器（`host_fs.rs` 4 端点，不发 Invalidate）
- `GET /workenvs/fs/roots`、`GET /workenvs/fs/dirs`、`POST /workenvs/fs/mkdir`、`GET /workenvs/default/resolve-dir`：Android 优先走 JNI `host_fs` 桥（暴露外部存储/Shizuku/Root）；桌面原生实现拦截 UNC/ADS/盘符相对路径与 Windows 保留设备名（`CON`/`NUL`/`COM1-9` 等），目录扫描上限 2,000、排序截断 500 并探测 `hasProjectInstructions`。

### 2.3 Android PRoot LinuxEnv 生命周期（`sync.rs` 8 端点）
- `GET /linux-env`、`POST /linux-env/{envId}/{install,start-install,reinstall}`、`DELETE /linux-env/{envId}`、`GET /linux-env/{envId}/{image,path}`、`DELETE /linux-env/{envId}/failure`：
  - 非 Android / 未挂 `linux_env` 统一返 **`501 NOT_IMPLEMENTED`**；自定义镜像 URL 禁控制符与非 HTTP(S)；
  - **`start-install` 异步进度推送**：返回 `accepted=true` 后派生 500ms 后台监听协程（最长 10 分钟），每次进度签名变化推 `Invalidate(LINUX_ENV)`，进入终态补推 `Invalidate(WORKENV)`（Android 节点 `/info` 的 `workenv.proot` 能力实时生效免重启）。

---

## 三、统一技能与 MCP 服务器 / 运行时 / OAuth 2.1（33 端点）

### 3.1 技能管理（`workenv.rs` 11 端点）
- `GET/POST /skills`、`GET /skills/catalog`（4 源汇聚：`local` / `plugin` / `mcp` / 25 组 `builtin`）、`GET /skills/bundled`、`GET /skills/bundled/{id}`、`DELETE /skills/{name}`（符号链接仅 unlink）、`GET /skills/{name}/{tree,text}`（读上限 `2 MiB`）、`PUT /skills/{name}/text`、`POST .../folder`、`DELETE .../entry`；写删广 `SKILLS`。
- **已知路由缺口**：内核 `WorkspaceHooksManager::trust_project_skill()` 已实现，但当前未绑定任何 HTTP 路由，项目级 `.agents/skills/` 无法经 API 放行（且 `revoke(ws_id)` 未级联清 `skill:{ws_id}:*`）。

### 3.2 MCP 服务器 CRUD（`workenv.rs` 4 端点）与运行时 / OAuth 2.1（`mcp_runtime.rs` 18 端点）
- **配置 CRUD**：`GET /mcp-servers`（合并 DB 与已启用插件 `plugin::{pid}::{key}`，DB 同 ID 优先）、`GET/PUT/DELETE /mcp-servers/{id}`；写删同步调 `mcp_runtime.invalidate(id)`（删时另清加密 OAuth 令牌），广 **4 联失效**（`MCP` + `MCP_RUNTIME` + `TOOL_CATALOG` + `SKILLS`）。
- **4 传输运行时**：Stateless HTTP (`2026-07-28`) → Streamable HTTP (`2025-11-25`, 404 自动重握手) → Legacy SSE (`2024-11-05`, 严格同源 `endpoint` 校验) → Stdio 复用池（剥离 `MIO_*_TOKEN` 环境变量、独立收 `4 KiB` `stderr_tail`、单行 `16 MiB` 上限）；统一支持 120s/300s 长任务白名单与 401 单次强刷 OAuth 重试；上游 4xx 映 `400`（避免误锁 Web 屏），5xx/网络/SHA 失配映 `502`。
- **运行时 18 端点**：
  - 工具/状态：`POST /tools/catalog/refresh-mcp`、`GET /mcp-runtime/snapshot`、`POST /mcp-runtime/{list-tools,check}`、`POST /mcp-runtime/invalidate/{serverId}`；
  - 资源/技能/提示词：`POST /mcp-runtime/{read-resource,list-resources,read-directory,list-skills,get-skill,read-skill-file,list-prompts,get-prompt}`（`read-resource` 剔除 CSP `*` 通配符；`read-skill-file` 支持 SHA-256 强制校验）；
  - MCP App 交互代理：`POST /mcp-runtime/call-app-tool`（供双端沙盒 iframe/WebView 回调执行 `tools/call` 并支持 MCP Tasks 轮询与 `tasks/cancel`）；
  - OAuth 2.1（RFC 9728 / 8414 / 7591 / 8707 + PKCE S256）：`GET /mcp-runtime/oauth/state`、`POST /mcp-runtime/oauth/{start,callback}`（出站发现 URL 全过 SSRF 且禁重定向，state 一次性 10 分钟 TTL，令牌加密落 `ToolSettingsStore`）、`DELETE /mcp-runtime/oauth/{serverId}`。

---

## 四、Agent Plugins 1.0.0 全生命周期与 UI 桥（`plugins.rs` 13 端点）

| 方法与路径 | Handler | 覆盖的内部逻辑与 6 联失效 |
|---|---|---|
| `GET /api/v1/plugins`<br>`GET /api/v1/plugins/runtime-status`<br>`GET /api/v1/plugins/dev` | `list_plugins`<br>`plugin_runtime_status`<br>`list_dev_plugins` | 扫描 `<data_dir>/plugins` 严检 Agent Plugins 1.0.0（拒旧 `manifest.json`），损坏包归 `broken`；`/dev` 扫全部工作区与宿主机工作环境的 `plugins/` 子目录 |
| `POST /api/v1/plugins/stage-zip`<br>`POST /api/v1/plugins/stage/cancel` | `stage_plugin_zip`<br>`cancel_plugin_stage` | Zip-Bomb 防线（包 ≤32 MiB、项 ≤1000、单文件 ≤16 MiB、总解压 ≤64 MiB、拒软链与 Zip-Slip）→ 平铺单层外壳 → 三档风险评估（Tier-3 高敏强制 `requiresSecondConfirm=true`） |
| `POST /api/v1/plugins/install`<br>`PATCH /api/v1/plugins/{id}/{enabled,ui-enabled}`<br>`DELETE /api/v1/plugins/{id}`<br>`GET/PUT /api/v1/plugins/{id}/config*` | `install/toggle/uninstall/config` | `install` 强检高敏确认 + 全局工具重名检查 + 原子替换 + **`kernel.restart_plugin`（同步失效旧 `mcp.json`、停 Daemon/WS、驱逐 QuickJS Isolate、重新对账启动）**；`uninstall` 另清插件 MCP OAuth；`install`/`enabled`/`uninstall`/`set_config` 统一广播 **6 联失效**（`PLUGINS` + `TOOLS` + `TOOL_CATALOG` + `SKILLS` + `MCP` + `MCP_RUNTIME`）；此外 `attach_plugin_runtime_hook` 在运行态变迁自动发 `PLUGINS` |
| `GET /api/v1/plugins/{id}/ui-asset?path=`<br>`POST /api/v1/plugins/{id}/ui-action/{fn}` | `get_plugin_ui_asset`<br>`invoke_plugin_ui_action` | 均强校验 `enabled && ui_enabled`；静态资源限 16 MiB 禁 `.data` 与软链逃逸 + 沙盒 CSP；`ui-action` 承载 Desktop `PluginUiPanel` 与 Android `PluginUiSandboxBody` 的 `window.mioApp.invoke` 桥，进 QuickJS 执行（35s 超时，拦截原型链属性名） |

---

## 五、工具目录/设置、联网搜索、自动化与调试桩（29 端点）

1. **工具目录、描述与加密工具设置（`ops.rs` 3 + `sync.rs` 7 = 10 端点）**：
   - `GET /tools/catalog`（汇总本地 + 插件[零信任收口] + MCP）、`GET/PUT /tools/descriptions`（DB 失败自动回滚内存，广 `TOOLS`）；
   - `GET /tools/settings`、`PUT /tools/settings/{vercel-key,hanime-cookie,mcp-long-task,mcp-oauth}`（密钥经 `ApiKeyCipher` 加密落 `server_setting`，广 `TOOLS`）；
   - `POST /tools/vercel/{search,fetch}`（强校验 `gatewayToolCalls > 0` 防幻觉）。
2. **联网搜索服务（`ops.rs` 5 端点）**：
   - `GET /web-search/settings`、`PUT /web-search/services`、`PATCH .../enabled`、`DELETE .../services/{id}`、`POST /web-search/query`（5 引擎 Zhipu/Brave/Exa/DeepSeek/SearXNG；每条已启用且配置完备的服务由 `WebSearchToolProvider` 动态注册为 `web_search_api` 组下独立工具，保存时拦截非法/重名/与内置工具冲突的 `toolName`，写/启停/删同步广播 `WEB_SEARCH` + `TOOL_CATALOG` + `TOOLS`）。
3. **自动化调度引擎（`automations.rs` 12 端点）**：
   - `GET /automations`（隐藏 `System` 任务）、`GET /automations/config-base`（合并 Global + Session 并溯源）、`GET /automations/execution-error/{sid}`（200 条有界历史）、`POST /automations/create`、`POST /automations/tick`（原子抢占到期任务与并发槽 + 同步 OS `WakeupSchedulerBackend`）、`GET/PUT/DELETE /automations/{id}`（`System` 任务返 `403`）、`POST .../copy`（默认停用）、`PATCH .../{scope,binding}`（禁绑 `Subagent`）、`POST .../run`（单飞 + **全局最多 4 并发**，冲突返 `409`；支持 `Child`/`SessionWake`/`Inject` 三态与 `cancel_on_job_id` 自动停用；广播 `ACTIVE_AUTOMATIONS` / `SESSIONS` / `AUTOMATION_DELIVERIES` / `AUTOMATIONS`）。
4. **内循环工具调试桩（`debug_harness.rs` 2 端点）**：
   - `GET /debug/tools?group=` & `POST /debug/tools/exec`：**硬门禁**仅当 `MIO_ENABLE_TOOL_HARNESS=1` 时开启（否则 `404`）；单次执行 1..=32 个工具调用（`#[serde(deny_unknown_fields)]`，`timeoutSecs=0` 显式报 400，走真实 `validate_known_args` 与 32k Spill；注意其并发分组仅判 `effective_execution_mode == Parallel`，比生产 `tool_exec` 宽松）。
