# 权限控制、审批流与零信任安全围栏

> **状态**：CANONICAL · **最后核对**：2026-12-16 · **覆盖范围**：Rust / JVM

本篇定义 Mio 公共核的**会话权限格、工具审批/追问挂起机制、工作区零信任门、插件三级权限与传输/凭据加密模型**，并如实标注双核现态边界。

---

## 1. 会话权限格与工具准入决策流

双核共用三档有序权限格：**`PLAN`（0，只读规划） < `GUARDED`（1，默认受控） < `FULL`（2，全放行）**。从低档升级至 `FULL` 必须走两步挑战流（`requestChange` 签发 `challengeId` → 用户显式 `confirm` / `cancel`）。

```mermaid
flowchart TD
    Call["模型发起工具调用"] --> Offer["阶段 1: 准入与前置钩子 (tool.before / workspace hooks)"]
    Offer --> Mode{"阶段 2: 权限档位 × ToolAccess 矩阵"}
    Mode -->|Read| Allow["放行执行"]
    Mode -->|Plan + 非只读| Deny["拒绝 (PLAN 模式禁改写)"]
    Mode -->|Full| AllowFull["放行 (AlwaysAsk 始终先于 Full 询问)"]
    Mode -->|Guarded + 需审批| Remember{"命中会话已记住前缀?"}
    Remember -->|是| Allow
    Remember -->|否| Suspend["阶段 3: 挂起审批卡片 (Approval Queue)"]
    Suspend -->|批准 (+可选记住前缀)| Allow
    Suspend -->|拒绝 / 取消 / 无交互宿主| Deny
    Allow --> Sandbox["阶段 4: OS 沙箱 / 路径隔离 / 特权命令守卫"]
```

### 工具访问分级（`ToolAccess`）与特权守卫
- **基础分级**：`READ`（只读）、`WRITE`（文件/记忆编辑）、`CHANGE`（删除/移动/配置变更/子代理派发）、`SHELL`（命令执行）、`NATIVE`、`UNKNOWN`（外部插件/MCP）、`ALWAYS_ASK`（强询问）。
- **只读 Shell 自动放行（JVM）**：JVM 通过失败关闭词法分析器 [ShellCommandClassifier.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/permission/ShellCommandClassifier.kt)（拒绝超 8192 字、管道注入、重定向、`$(...)`、反引号、环境变量前缀）+ [ReadOnlyCommandPolicy.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/permission/ReadOnlyCommandPolicy.kt) 在 `PLAN` / `GUARDED` 自动放行安全只读命令，禁止高危命令（`rm`/`sudo`/`dd`/`git push -f` 等）进入「始终允许」，并对 `root:` / `adb:` 前缀强制命名空间隔离。
- **高危特权命令硬拦**：[RootCommandGuard.kt](../../core/workenv/src/main/java/com/mine/mio/core/workenv/env/RootCommandGuard.kt) 即使在 `FULL` 模式下也拦截破坏块设备（`dd of=/dev/block/*`、`mkfs`）与 `rm -rf /` 等指令（Rust Android 特权轨经桥接复用此守卫）。
- **纯聊天零工具隔离**：`localTools` 默认全空且 25 个工具组默认关闭（`always_on = false`），纯聊天回合双核均向模型发送 `tools: []`，不暴露任何工具与 `search_tools`。

---

## 2. 审批挂起、用户追问与子代理权限继承

| 机制 | Rust 核实现 | JVM 核实现 |
|---|---|---|
| **审批队列与追问总线** | [interaction.rs](../../core-rs/crates/mio-tools/src/interaction.rs)（`InteractionHub`：`oneshot` 挂起，监听 `CancellationToken`；`ask_user_question` 限制 1..4 题；当前无在线 UI 宿主计数与审批超时） | [SessionApprovalQueue.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/SessionApprovalQueue.kt) + [QuestionBus.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/tool/QuestionBus.kt) + [AskUserTool.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/local/AskUserTool.kt)（1..4 题、1..8 选项去重；绑定 `rootSessionId` 与宿主引用计数，断连 `5s` 宽限 + `60s` 孤儿清理后立即失败返回 `INTERACTION_UNAVAILABLE`） |
| **记住前缀校验** | 严格校验回调 `remember_pattern == dto.remember_option.pattern` 拒收伪造前缀；`PLAN` 模式同步硬拦 `AlwaysAsk`；`workenv_shell` 经失败关闭 `safe_shell_remember_pattern` 拦截链式/管道/子壳/重定向/特权轨与高危动词（[interaction.rs](../../core-rs/crates/mio-tools/src/interaction.rs) · [shell_tools.rs](../../core-rs/crates/mio-tools/src/shell_tools.rs)）；后台无人值守调度遇需审批调用自动拒审不永久挂起 | 严格校验回调 `rememberPattern == card.rememberOption.pattern`；工作区换绑自动清空已记住前缀（[SessionPermissionController.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/SessionPermissionController.kt)） |
| **子代理权限继承** | 派发时单次收窄复制父档位（[kernel_subagent_ops.rs](../../core-rs/crates/mio-kernel/src/kernel_subagent_ops.rs)）；父降级不联动取消运行中子代理，子审批挂在子会话 ID 下 | 动态 `RunAuthority(ownerSessionId, role, grantId)`（[RunAuthority.kt](../../core/model/src/main/java/com/mine/mio/core/model/RunAuthority.kt)）：子代理每次执行前实时核验父 `grantId` 与 `min(parent, maxMode)`，父降级立即撤销并中断子代理，审批路由至根会话 |
| **自提权防护（`config_patch`）** | 硬阻断 `localTools`/`workenvId`/`sandboxMode`/`sandboxNetwork` 等受保护键并禁止跨会话篡改 `session_config`（[appconfig_tools.rs](../../core-rs/crates/mio-kernel/src/appconfig_tools.rs)） | 硬阻断修改 `local_tools`/`workenv_id`，跨会话改配取 `min(callerMode, targetMode)`（[ToolPolicyRegistry.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/ToolPolicyRegistry.kt)） |

---

## 3. 工作区零信任门、插件安全围栏与传输加密

| 安全防线 | 权威设计口径 | 双核现态落点与差异 |
|---|---|---|
| **工作区 `.mio/hooks.json` 零信任** | 按文件内容 SHA-256 校验，首次发现或内容变更强制拦截，需显式信任；超时上限 `120s` 且超时强杀 | **Rust**（[workspace_hooks.rs](../../core-rs/crates/mio-kernel/src/workspace_hooks.rs) · [routes/workenv.rs](../../core-rs/crates/mio-server/src/routes/workenv.rs)）：支持 HTTP `/hooks/trust`（含 `expectedSha256` 防 TOCTOU），键按 `workspace_id`，字段 `timeoutSeconds`；项目技能未接入零信任。<br>**JVM**（[WorkspaceHooks.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/workspace/WorkspaceHooks.kt) · [FileWorkspaceTrustStore.kt](../../core/skill/src/main/java/com/mine/mio/core/skill/FileWorkspaceTrustStore.kt)）：覆盖 `.mio/hooks.json` 与项目 `SKILL.md`，键含 `workenv:cwd`，`timeoutMs` + `destroyProcessTree` 强杀进程树，仅经 `/trust` 命令管理（缺 REST 路由）。 |
| **插件三级权限与域名白名单** | 41 项细粒度权限分 `STANDARD` / `PRIVACY` / `HIGH_RISK`；Tier-3 必经 `confirmHighRisk`；支持 `http:<domain>` / `ws:<domain>`；桥接层对密钥脱敏 | **双核全线对齐**：<br>- **Rust**（[manifest.rs](../../core-rs/crates/mio-plugin/src/manifest.rs) · [store.rs](../../core-rs/crates/mio-plugin/src/store.rs) · [host_bridge.rs](../../core-rs/crates/mio-plugin/src/host_bridge.rs) · [ssrf.rs](../../core-rs/crates/mio-plugin/src/ssrf.rs) · [web_grab.rs](../../core-rs/crates/mio-tools/src/web_grab.rs)）与 **JVM**（[PluginManager.kt](../../core/plugin/src/main/java/com/mine/mio/core/plugin/PluginManager.kt) · [PluginNetworkGuard.kt](../../core/plugin/src/main/java/com/mine/mio/core/plugin/PluginNetworkGuard.kt) · [PluginHttp.kt](../../core/plugin/src/main/java/com/mine/mio/core/plugin/PluginHttp.kt) · [PluginConfigAndProviderApiImpl.kt](../../core/runtime/src/main/java/com/mine/mio/core/runtime/PluginConfigAndProviderApiImpl.kt) · [WebGrabNet.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/local/webgrab/WebGrabNet.kt)）均强制 `confirmHighRisk`、ZIP 解压防炸弹与符号链接边界、逐跳（最多 5 跳）复核域名白名单与 DNS/字面量 SSRF（硬拦 IMDS/链路本地/私网/回环/IPv4-mapped IPv6，跨源剥离凭据）以及读取脱敏 `apiKey`/`headersJson`（`***` 回传保原密文）。 |
| **传输鉴权与媒体签名** | Bearer Token 常量时间比对；媒体直链 HMAC-SHA256 `"{ref}\|{exp}"`（TTL `300s`）；外置 Web 锁屏 `HttpOnly; SameSite=Lax` Cookie + 5 次失败指数锁定 `60→900s`（`429`） | Bearer 与媒体签名双核 100% 线协议一致（[auth.rs](../../core-rs/crates/mio-server/src/auth.rs) · [media.rs](../../core-rs/crates/mio-kernel/src/media.rs) · [ServerAuth.kt](../../core/server/src/main/java/com/mine/mio/core/server/ServerAuth.kt) · [MediaRoutes.kt](../../core/server/src/main/java/com/mine/mio/core/server/routes/MediaRoutes.kt)）；Web 锁屏仅 Rust 提供（[web_auth.rs](../../core-rs/crates/mio-server/src/web_auth.rs)，限流满 1024 槽优先淘汰未锁定项，绝不 `.clear()` 洗白已锁定攻击源）。 |
| **凭据落盘加密（`enc:v1:`）** | AES-256-GCM 密文格式 `enc:v1:<base64(iv12\|\|ct\|\|tag16)>`；平台密钥经 DPAPI / Android Keystore / `0600` 密钥文件托管 | 双核字节级互通且**均严格失败关闭**（Rust [cipher.rs](../../core-rs/crates/mio-db/src/cipher.rs) 与 JVM [ApiKeyCipher.kt](../../core/repository/src/main/java/com/mine/mio/core/repository/security/ApiKeyCipher.kt) / [KeystoreApiKeyCipher.kt](../../platform/android/repository-android/src/main/java/com/mine/mio/core/repository/security/KeystoreApiKeyCipher.kt) 加密失败均抛错拒绝写明文）；Rust `server_setting` 中 `vercel_gateway_api_key` 与 `hanime_cookie` 已统一透明走 `enc:v1:` 加密读写（兼容旧明文平滑升级）。 |
| **SQLite `session_permission` 互通** | `session_permission` 表共享 `mode` 与 `grant_id`；`ALWAYS_ASK` 永远优先于 `FULL` 拦截 | 双核全线对齐：Rust（[mio-db/src/tools.rs](../../core-rs/crates/mio-db/src/tools.rs) · [kernel_sessions.rs](../../core-rs/crates/mio-kernel/src/kernel_sessions.rs)）进入 `FULL` 必写非空 `grant_id` UUID 与 JVM [SessionPermissionStoreImpl.kt](../../core/repository/src/main/java/com/mine/mio/core/repository/SessionPermissionStoreImpl.kt) 字节互通；JVM [SessionToolPolicy.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/SessionToolPolicy.kt) 已将 `ALWAYS_ASK` 校验提至 `FULL` 之前。 |
