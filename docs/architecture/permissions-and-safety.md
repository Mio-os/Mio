# 权限控制、审批流与零信任安全围栏

> **状态**：CANONICAL · **最后核对**：2026-12-20 · **覆盖范围**：Rust 真核 / Android & Desktop 外壳

本篇定义 Mio Rust 真核的**会话权限格、工具审批/追问挂起机制、工作区零信任门、插件三级权限、出站 SSRF 防线与传输/凭据加密模型**，并按功能文件簇映射关键源码落点。

---

## 1. 会话权限格与工具准入决策流

全局统一三档有序权限格：**`PLAN`（0，只读规划） < `GUARDED`（1，默认受控） < `FULL`（2，全放行）**。从低档升级至 `FULL` 必须走两步确认流：已落库会话经 `POST /sessions/{id}/permission` 签发 `challengeId` → `confirm`/`cancel`；未落户新会话软配置态经端侧二次确认暂存于 `(nodeId, workspaceId)` 权限草稿，首条消息经 `NewChatDto.permissionMode` 原子落盘 `session_permission` 并签发独立 `grant_id` UUID，绝不落入 `GLOBAL` / `WORKSPACE` 默认。

```mermaid
flowchart TD
    Call["模型发起工具调用"] --> Offer["阶段 1: 开放工具白名单门 + tool.before / workspace hooks"]
    Offer --> Mode{"阶段 2: evaluate_approval (权限档位 × ToolAccess)"}
    Mode -->|AlwaysAsk| AlwaysCheck{"PLAN 模式拒收 / 其余强制询问"}
    Mode -->|Read| Allow["放行执行"]
    Mode -->|Plan + 非只读| Deny["拒绝 (PLAN 模式禁改写)"]
    Mode -->|Full| AllowFull["放行"]
    Mode -->|Guarded + 需审批| Remember{"命中会话已记住前缀?"}
    Remember -->|是| Allow
    Remember -->|否| Suspend["阶段 3: InteractionHub 挂起审批卡"]
    Suspend -->|批准 (+校验后记住前缀)| Allow
    Suspend -->|拒绝 / 取消 / 无人值守自动拒审| Deny
    Allow --> Sandbox["阶段 4: OS 沙箱 / 路径收口 / 特权命令守卫"]
```

### 工具访问分级（`ToolAccess`）与核心安全不变量
- **基础分级**：`READ`（只读）、`WRITE`（文件/记忆编辑）、`CHANGE`（删除/移动/配置变更/子代理派发）、`SHELL`（命令执行）、`NATIVE`、`UNKNOWN`（外部插件/MCP）、`ALWAYS_ASK`（强询问，永远优先于 `FULL` 拦截，`PLAN` 模式下同步硬拦）。
- **记住前缀防绕过**：审批回调严格核验 `remember_pattern == dto.remember_option.pattern` 拒收伪造前缀；`workenv_shell` 经失败关闭 `safe_shell_remember_pattern` 拦截链式/管道/子壳/重定向/特权轨与高危动词（`rm`/`sudo`/`dd` 等）。
- **无人值守自动拒审**：后台自动化或无交互宿主运行遇到需审批调用一律自动拒审，绝不永久挂起。
- **高危特权命令硬拦**：Android 特权轨桥接复用 [RootCommandGuard.kt](../../core/workenv/src/main/java/com/mine/mio/core/workenv/env/RootCommandGuard.kt)，即使 `FULL` 模式也硬拦 `dd of=/dev/block/*`、`mkfs`、`rm -rf /`。
- **纯聊天零工具隔离**：`localTools` 默认全空，25 个标准工具组默认关闭，纯聊天回合向模型发送 `tools: []`，不暴露任何工具与 `search_tools`。
- **自提权防护（`config_patch`）**：[appconfig_tools.rs](../../core-rs/crates/mio-kernel/src/appconfig_tools.rs) 硬阻断 `localTools` / `workenvId` / `sandboxMode` / `sandboxNetwork` 等受保护键，并禁止跨会话篡改 `session_config`。

---

## 2. 安全防线全景矩阵

| 安全防线 | 权威规则与实现机制 | 核心源码落点 |
|---|---|---|
| **审批队列与追问总线** | `InteractionHub` 以 `oneshot` 挂起并监听 `CancellationToken`；`evaluate_approval` 单一纯函数裁决全组合矩阵；`ask_user_question` 限 1..4 题；审批卡摘要经 `format_compact_approval_display` 精简防 JSON 倾倒。 | [interaction.rs](../../core-rs/crates/mio-tools/src/interaction.rs) · [approval_format.rs](../../core-rs/crates/mio-tools/src/approval_format.rs) · [shell_tools.rs](../../core-rs/crates/mio-tools/src/shell_tools.rs) |
| **工作区 `.mio/hooks.json` 零信任** | 每次事件实时读取并验文件内容 SHA-256，首次发现或变更即阻断执行；经 `POST /workspaces/{id}/hooks/trust`（含 `expectedSha256` 防 TOCTOU）显式授信；超时上限 `120s` 且超时立即强杀进程。 | [workspace_hooks.rs](../../core-rs/crates/mio-kernel/src/workspace_hooks.rs) · [routes/workenv.rs](../../core-rs/crates/mio-server/src/routes/workenv.rs) |
| **插件三级权限与资产隔离** | 41 项细粒度权限分 `STANDARD` / `PRIVACY` / `HIGH_RISK`；Tier-3 必经 `confirmHighRisk`；`validate_plugin_id` 拒收遍历/保留名/`.data`/`.staging`；`removeSource=true` 仅允许清理受控暂存目录；插件静态资产强制 `nosniff` + `CSP: sandbox allow-scripts allow-forms`（禁 `allow-same-origin`），Desktop `PluginUiPanel` 经 `key` + `cancelled` + `contentWindow` 防跨插件回包泄漏。 | [manifest.rs](../../core-rs/crates/mio-plugin/src/manifest.rs) · [store.rs](../../core-rs/crates/mio-plugin/src/store.rs) · [store_fs.rs](../../core-rs/crates/mio-plugin/src/store_fs.rs) · [routes/plugins.rs](../../core-rs/crates/mio-server/src/routes/plugins.rs) · [PluginUiPanel.tsx](../../desktop/src/features/tools/PluginUiPanel.tsx) |
| **全链路出站 SSRF 与协议校验** | `web_grab`、插件 `mio.http`/`mio.ws`、外部媒体下载、MCP OAuth 发现/注册/换票/授权跳转与 `device_open_url`/`browser_open` 统一禁用自动重定向并校验 `http(s)` 与解析后真实 IP；云元数据/链路本地（`169.254.0.0/16`、`fe80::/10`、`metadata.google.internal`/`metadata.goog`/`instance-data`、`0.0.0.0/8`、`240.0.0.0/4`）在同源豁免前无条件拦截，显式放行 `198.18.0.0/15`（TUN Fake-IP）。 | [mio-llm/src/ssrf.rs](../../core-rs/crates/mio-llm/src/ssrf.rs) · [url_validate.rs](../../core-rs/crates/mio-llm/src/url_validate.rs) · [mio-plugin/src/ssrf.rs](../../core-rs/crates/mio-plugin/src/ssrf.rs) · [mcp_oauth.rs](../../core-rs/crates/mio-kernel/src/mcp_oauth.rs) · [web_grab.rs](../../core-rs/crates/mio-tools/src/web_grab.rs) |
| **同源存储型 XSS 资产防线** | `/media/content`、`/files/raw`、`/workenvs/{id}/files/raw`、`/assistants/{id}/asset/{kind}`、`/video/files/{name}` 全部强制 `X-Content-Type-Options: nosniff` + `CSP: default-src 'none'; sandbox` + 魔数头嗅探，HTML/SVG/XML/PDF/未知类型一律降级 `application/octet-stream` + `Content-Disposition: attachment`；全路径入口先拦 UNC/混合斜杠/NTFS ADS 与内部敏感文件黑名单。 | [routes/files.rs](../../core-rs/crates/mio-server/src/routes/files.rs) · [routes/ops.rs](../../core-rs/crates/mio-server/src/routes/ops.rs) · [routes/workenvs_full.rs](../../core-rs/crates/mio-server/src/routes/workenvs_full.rs) · [routes/creation.rs](../../core-rs/crates/mio-server/src/routes/creation.rs) |
| **传输鉴权、Web 锁屏与凭据加密** | Bearer Token 常量时间比对；媒体直链 HMAC-SHA256 `"{ref}\|{exp}"`（TTL `300s`）；Web 锁屏 `HttpOnly; SameSite=Lax` Cookie + 5 次失败指数锁定 `60→900s`（满 1024 槽仅淘汰未锁定项）；`enc:v1:` AES-256-GCM 严格失败关闭（DPAPI / Android Keystore / `0600` 密钥文件），覆盖 `Provider.apiKey`、`vercel_gateway_api_key`、`hanime_cookie` 与 MCP OAuth 令牌。 | [auth.rs](../../core-rs/crates/mio-server/src/auth.rs) · [web_auth.rs](../../core-rs/crates/mio-server/src/web_auth.rs) · [cipher.rs](../../core-rs/crates/mio-db/src/cipher.rs) · [media.rs](../../core-rs/crates/mio-kernel/src/media.rs) |

---

## 3. 功能文件簇映射表（Feature File-Cluster Map）

| 功能文件簇 | 核心文件落点 | 职责与跨端边界 |
|---|---|---|
| **权限与审批状态簇** | [mio-tools/src/interaction.rs](../../core-rs/crates/mio-tools/src/interaction.rs) · [mio-db/src/tools.rs](../../core-rs/crates/mio-db/src/tools.rs) · [routes/runtime.rs](../../core-rs/crates/mio-server/src/routes/runtime.rs) · [ShellApprovalDialog.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/component/ShellApprovalDialog.kt) | 服务端持久 `session_permission(mode, grant_id)` 与挂起审批队列；客户端通过 SSE 接收审批/追问卡片并回传 `/approvals/{requestId}`、`/questions/{questionId}`。 |
| **出站 URL 与 SSRF 守卫簇** | [mio-llm/src/ssrf.rs](../../core-rs/crates/mio-llm/src/ssrf.rs) · [mio-llm/src/url_validate.rs](../../core-rs/crates/mio-llm/src/url_validate.rs) · [mio-plugin/src/ssrf.rs](../../core-rs/crates/mio-plugin/src/ssrf.rs) · [HttpUrlValidation.kt](../../core/model/src/main/java/com/mine/mio/core/model/HttpUrlValidation.kt) · [validation.ts](../../desktop/src/shared/validation.ts) | 三端对齐的 URL 合法性与协议校验；Rust 真核负责最终 DNS 解析后 IP 校验与无自动重定向逐跳访问。 |
| **客户端沙箱容器簇** | [SandboxWebViewClient.kt](../../client/websandbox/src/main/java/com/mine/mio/core/websandbox/SandboxWebViewClient.kt) · [PluginUiPanel.tsx](../../desktop/src/features/tools/PluginUiPanel.tsx) · [McpAppCard.tsx](../../desktop/src/features/chat/timeline/McpAppCard.tsx) · [RemoteOpsAndPluginRepositories.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteOpsAndPluginRepositories.kt) | 隔离插件 UI 与 MCP Apps 沙箱网页；Android WebView 遇异常 Fail-Closed（含 NAT64/6to4 私网拦截），插件 UI 缓存经 `resolveSafeUiCacheTarget` + 16 MiB 上限 + 原子落盘，Desktop iframe 按资源 `key` + `cancelled` + `contentWindow` 隔离。 |
| **下载器、补丁与 SAF 有界 I/O 簇** | [RootfsDownloader.kt](../../core/workenv/src/main/java/com/mine/mio/core/workenv/linuxenv/RootfsDownloader.kt) · [ManagedRipgrepRuntime.kt](../../core/workenv/src/main/java/com/mine/mio/core/workenv/probe/ManagedRipgrepRuntime.kt) · [BoundedStreamReader.kt](../../core/model/src/main/java/com/mine/mio/core/model/BoundedStreamReader.kt) · [AttachmentFiles.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/attachments/AttachmentFiles.kt) · [patch_git.rs](../../core-rs/crates/mio-tools/src/patch_git.rs) · [plugin_bridge.rs](../../core-rs/crates/mio-kernel/src/plugin_bridge.rs) | 下载器统一校 `validateHttpUrl`、拦截 `HTTPS→HTTP` 降级与 ZIP 炸弹上限；SAF/补丁/插件钩子正则均实施读前硬上限防 OOM 与 DoS。 |
