> **状态**：CANONICAL · **最后核对**：2026-12-22 · **覆盖范围**：`evaluate_approval` 全量真值表、两步提权与降级清白名单、Shell 记住前缀拦截表、`config_patch` 防提权、SSRF/DNS/TUN、文件与凭据加密安全模型

# 权限审批、沙箱安全与纵深防御模型

本篇汇总 Mio 全链路所有安全门禁的精确裁决规则，防止任何模块绕过防御。

核心源码：[interaction.rs](../../core-rs/crates/mio-tools/src/interaction.rs) · [policy.rs](../../core-rs/crates/mio-tools/src/policy.rs) · [shell_tools.rs](../../core-rs/crates/mio-tools/src/shell_tools.rs) · [ssrf.rs](../../core-rs/crates/mio-llm/src/ssrf.rs) · [media_io.rs](../../core-rs/crates/mio-llm/src/media_io.rs) · [cipher.rs](../../core-rs/crates/mio-db/src/cipher.rs) · [appconfig_tools.rs](../../core-rs/crates/mio-kernel/src/appconfig_tools.rs)

---

## 一、`evaluate_approval` 权限审批真值表（[interaction.rs:28-43](../../core-rs/crates/mio-tools/src/interaction.rs#L28-L43)）

| `ToolAccess` | `PLAN`（只读规划） | `GUARDED`（默认受控） | `FULL`（全自动） |
|---|---|---|---|
| `Read` | **Allow** | **Allow** | **Allow** |
| `Write` / `Change` / `Shell` / `Native` / `Unknown` | **Deny**（硬拒） | 命中 `remembered` → **Allow**；否则 **Wait（弹窗审批）** | **Allow** |
| `AlwaysAsk` | **Deny** | **Wait** | **Wait**（永不免批） |

### 权限切换与防绕过 5 条铁律
1. **新建即软配置**：`POST /api/v1/sessions/new` 支持直接指定初始 `permissionMode`，仅作用于该会话（绝不污染全局或工作区默认）。
2. **提权至 `FULL` 必须两步确认**：`POST /sessions/{id}/permission` 请求切 `FULL` 时仅签发 `challengeId` 不生效，须经 `/permission/confirm` 精确比对 `challengeId` 后才切换并落库 `session_permission`。
3. **降级清空记住白名单**：从高权限切向低权限（`Full → Guarded → Plan`）时，强制清空 `remembered_patterns`，防止旧记住规则在低权限下绕过审批。
4. **防客户端伪造记住规则**：`POST /approvals/{id}` 仅当入参 `rememberPattern` **精确等于**挂起审批卡片自身声明的 `dto.remember_option.pattern` 时才写入白名单。
5. **无人值守定时任务快拒**：`SCHEDULE` 来源回合在 SSE 订阅者为 `0` 且工具需要 `Wait` 审批时，直接快拒返回 `Denied`（不死等超时）。
6. **子代理权限只收不放**：`agent_run` 请求的 `permission_mode` 宽于父会话时静默钳回父档位。
7. **外部 MCP `Read → Unknown` 强制升级**：无论远端 MCP 服务器如何标注 `readOnlyHint`，在 `ext_tools.rs` 与 `code_mode_tool.rs` 中一律把 `Read` 升格为 `Unknown`，在 `GUARDED` 模式下强制弹窗审批。

---

## 二、`safe_shell_remember_pattern` 记住前缀安全规则

在全部内置工具（96 件静态 + 动态联网搜索）中，**仅 `workenv_shell`** 允许生成审批记住前缀，且严苛校验（[shell_tools.rs:489-567](../../core-rs/crates/mio-tools/src/shell_tools.rs#L489-L567)）：
- 仅对 `auto`/`native`/`sandbox`/`container` 生成（**`adb`/`root` 特权轨永不记住**）；
- 拒绝任何换行/控制字符、逻辑串联（`&&`/`||`）、命令替换（`$(`/`${`/`<(`/ `>(`/ `@(`）、元字符（`; | \` > < & ^`）、前置赋值（`=`）、路径/冒号（`/ \ :`）；
- 剥除可执行后缀后的首动词须全为 `[a-z0-9-_]` 且**严禁命中高危/解释器/联网/构建动词黑名单**（`rm`/`rmdir`/`del`/`chmod`/`chown`/`sudo`/`su`/`sh`/`bash`/`cmd`/`powershell`/`pwsh`/`python`/`node`/`curl`/`wget`/`git`/`make`/`npm`/`pnpm`/`pip`/`go`/`gradle`/`docker`/`kill`/`shutdown`/`reg` 等 130+ 词）；
- 仅通过全部校验的单一只读/安全命令才生成 `shell:<target>:<verb>`。

---

## 三、全链路专项安全围栏汇总

| 攻击面 | 防御机制与源码锚点 |
|---|---|
| **AI 改配置提权** | `config_patch` 硬拦截 `localTools`、`workenvId`、`sandboxMode`、`sandboxNetwork`，且 `session_config` 禁跨会话修改；`provider.apiKey` 工具输出恒打码；HTTP `PUT /config` & `/workspaces/{id}/config` 拒收 6 个 Class B 凭据键（`apiKey`/`baseUrl`/`providerId`/`token`/`authToken`/`secret`） |
| **SSRF / DNS 重绑定 / 云元数据** | [ssrf.rs](../../core-rs/crates/mio-llm/src/ssrf.rs) 同步字面量 + 异步 DNS 全 IP 校验：阻断 `169.254.0.0/16`、云元数据域名、回环、RFC1918、CGNAT `100.64.0.0/10`、ULA `fc00::/7`、IPv4-mapped、NAT64、6to4；**豁免 `198.18.0.0/15` TUN Fake-IP**；WebGrab 逐跳重定向重跑 SSRF 且跨源清 Cookie；LLM 3xx 重定向强锁同主机同端口禁 HTTPS→HTTP 降级 |
| **Windows SMB NTLM 泄漏 & 路径穿越** | 触盘前经 `parse_safe_local_file_path` 拦 UNC（`\\`/`//`/`\/`/`/\`）、设备路径、NTFS ADS（`:`）；`files.rs` 与 `media_resolve.rs` 强检 `allowed_roots`（**永不含裸 `data_dir`**）+ 17 个内部敏感 JSON 与 `.db`/`.key`/`.pem`/`.dpapi`/`.env` 黑名单（[media_io.rs](../../core-rs/crates/mio-llm/src/media_io.rs)） |
| **跨源窃取 API Key** | ComfyUI `submit`/`generate_image_advanced` 与视频下载强制校验 **`same_origin`**（scheme + host + port 一致）才附带已存 `api_key`/Bearer，防模型改写 `baseUrl` 或预签名 CDN 泄密 |
| **存储型 XSS & 恶意上传** | 媒体/头像严格魔数白名单（PNG/JPEG/GIF/WebP/合规音视频）；`/files/raw`、`/workenvs/{id}/files/raw`、独立 `.svg` 一律加 `X-Content-Type-Options: nosniff` + `Content-Security-Policy: default-src 'none'; sandbox`，高危类型强制 `Content-Disposition: attachment` |
| **供应链恶意仓库** | `.mio/hooks.json` 与项目级 `SKILL.md` 均实行 **SHA-256 零信任 Fail-Closed**（任何 1 字节改动即失效） |
| **静态凭据加密 (`enc:v1:`)** | [cipher.rs](../../core-rs/crates/mio-db/src/cipher.rs) 使用 AES-256-GCM（`enc:v1:<base64(iv12||ct||tag16)>`），Windows 走 DPAPI `master.key.dpapi`、Android 走 Keystore 桥、Unix 走 `0600` 密钥文件；受损密钥文件 Fail-Closed 绝不静默覆盖 |
