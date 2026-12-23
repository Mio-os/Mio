> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：`evaluate_approval` 审批真值表、权限切换规则、Shell 记住前缀校验、`config_patch` 防提权、SSRF 防护与静态凭据加密

# 权限审批、沙箱边界与安全防御模型

本文汇总 Mio 在工具执行、配置修改、网络请求、文件读写与凭据存储各层的安全裁决规则。

核心源码：[interaction.rs](../../core-rs/crates/mio-tools/src/interaction.rs) · [policy.rs](../../core-rs/crates/mio-tools/src/policy.rs) · [shell_tools.rs](../../core-rs/crates/mio-tools/src/shell_tools.rs) · [ssrf.rs](../../core-rs/crates/mio-llm/src/ssrf.rs) · [media_io.rs](../../core-rs/crates/mio-llm/src/media_io.rs) · [cipher.rs](../../core-rs/crates/mio-db/src/cipher.rs) · [appconfig_tools.rs](../../core-rs/crates/mio-kernel/src/appconfig_tools.rs)

---

## 一、`evaluate_approval` 权限审批真值表（[interaction.rs:28-43](../../core-rs/crates/mio-tools/src/interaction.rs#L28-L43)）

| `ToolAccess` | `PLAN`（只读规划） | `GUARDED`（默认受控） | `FULL`（全自动） |
|---|---|---|---|
| `Read` | `Allow` | `Allow` | `Allow` |
| `Write` / `Change` / `Shell` / `Native` / `Unknown` | `Deny`（直接拒绝） | 命中 `remembered` 为 `Allow`，否则 `Wait`（弹窗审批） | `Allow` |
| `AlwaysAsk` | `Deny` | `Wait` | `Wait`（不豁免审批） |

### 权限切换与边界规则
1. **会话级初始权限**：`POST /api/v1/sessions/new` 支持直接指定初始 `permissionMode`，仅作用于该新建会话，不影响全局或工作区默认档位。
2. **`FULL` 模式两步确认**：`POST /sessions/{id}/permission` 请求切换至 `FULL` 时仅签发 `challengeId` 而不立即生效；须调用 `/permission/confirm` 精确匹配 `challengeId` 后才完成切换并写入 `session_permission`。
3. **降级清空记住白名单**：从高权限切向低权限（`Full -> Guarded -> Plan`）时，自动清空会话 `remembered_patterns`，防止高权限阶段记录的规则在低权限下继续放行。
4. **防客户端伪造记住模式**：`POST /approvals/{id}` 仅当入参 `rememberPattern` 与当前挂起审批卡片声明的 `dto.remember_option.pattern` 完全一致时，才将其写入白名单。
5. **无人值守任务快速拒绝**：`SCHEDULE` 定时触发的回合在当前 SSE 订阅者数量为 `0` 且工具需要 `Wait` 审批时，直接返回 `Denied`，避免后台任务无限阻塞。
6. **子代理权限钳制**：`agent_run` 请求的 `permission_mode` 高于父会话档位时，静默钳制回父会话档位。
7. **外部 MCP 读取升格审批**：忽略远端 MCP 服务器声明的 `readOnlyHint`，在 `ext_tools.rs` 与 `code_mode_tool.rs` 中统一将外部 MCP 工具的 `Read` 映射为 `Unknown`，使其在 `GUARDED` 模式下仍需弹窗审批。

---

## 二、`safe_shell_remember_pattern` 记住前缀校验

在全部内置工具中，仅 `workenv_shell` 支持生成审批记住前缀，并执行以下校验（[shell_tools.rs:489-567](../../core-rs/crates/mio-tools/src/shell_tools.rs#L489-L567)）：

- **执行轨限制**：仅对 `auto`、`native`、`sandbox`、`container` 生成记住选项；`adb` 与 `root` 特权轨不支持记住。
- **元字符与复合语法拦截**：拒绝包含换行或控制字符、逻辑串联（`&&` / `||`）、命令替换（`$(` / `${` / `<(` / `>(` / `@(`）、Shell 元字符（`; | \` > < & ^`）、前置变量赋值（`=`）以及路径分隔符或冒号（`/ \ :`）的命令。
- **高危动词黑名单**：剥除可执行后缀后的首动词必须完全匹配 `[a-z0-9-_]`，且不能命中包含 130+ 个删除、提权、解释器、网络、构建与系统管理动词的黑名单（如 `rm`、`rmdir`、`del`、`chmod`、`chown`、`sudo`、`su`、`sh`、`bash`、`cmd`、`powershell`、`pwsh`、`python`、`node`、`curl`、`wget`、`git`、`make`、`npm`、`pnpm`、`pip`、`go`、`gradle`、`docker`、`kill`、`shutdown`、`reg` 等）。
- 通过全部校验的单一命令才生成 `shell:<target>:<verb>` 记住模式。

---

## 三、跨层安全防护机制

- **配置修改与防提权**：
  - `config_patch` 工具拦截 `localTools`、`workenvId`、`sandboxMode`、`sandboxNetwork` 修改，且 `session_config` 不允许跨会话写配置；工具输出中的 `provider.apiKey` 统一脱敏。
  - HTTP `PUT /config` 与 `PUT /workspaces/{id}/config` 拒收 6 个 Class B 凭据字段（`apiKey`、`baseUrl`、`providerId`、`token`、`authToken`、`secret`）。
- **SSRF、DNS 重绑定与重定向防护（[ssrf.rs](../../core-rs/crates/mio-llm/src/ssrf.rs)）**：
  - 执行同步 IP 字面量校验与异步 DNS 全解析 IP 校验，阻断 `169.254.0.0/16`、云元数据域名、回环地址、RFC1918 私网、CGNAT `100.64.0.0/10`、ULA `fc00::/7`、IPv4-mapped、NAT64 与 6to4 地址；显式豁免 `198.18.0.0/15` TUN Fake-IP 网段以兼容本地代理透明网关。
  - WebGrab 对每一跳重定向重新执行 SSRF 校验，并在跨源跳转时剥离 Cookie；LLM HTTP 客户端的 3xx 重定向限制为同主机、同端口且禁止 HTTPS 降级为 HTTP。
- **本地路径边界与敏感文件隔离（[media_io.rs](../../core-rs/crates/mio-llm/src/media_io.rs)）**：
  - 访问磁盘前通过 `parse_safe_local_file_path` 拦截 Windows UNC 路径（`\\` / `//` / `\/` / `/\`，防止 SMB NTLM 哈希泄露）、设备路径及 NTFS 备用数据流（`:`）。
  - `files.rs` 与 `media_resolve.rs` 校验 `allowed_roots`（不包含裸 `data_dir`），并排除 17 个内部配置 JSON 以及 `.db`、`.key`、`.pem`、`.dpapi`、`.env` 等敏感文件后缀。
- **跨源凭据隔离**：ComfyUI `submit` / `generate_image_advanced` 与视频结果下载仅在目标 URL 通过 `same_origin`（scheme + host + port 一致）校验时才附带已保存的 `api_key` 或 Bearer Token，防止模型改写 `baseUrl` 或跳转预签名 CDN 时泄露密钥。
- **存储型 XSS 与文件直出防护**：媒体与头像上传校验文件魔数白名单（PNG / JPEG / GIF / WebP 及合规音视频）；`/files/raw`、`/workenvs/{id}/files/raw` 与独立 `.svg` 响应统一附加 `X-Content-Type-Options: nosniff` 与 `Content-Security-Policy: default-src 'none'; sandbox`，高风险类型强制设置 `Content-Disposition: attachment`。
- **工作区配置哈希校验**：项目内的 `.mio/hooks.json` 与项目级 `SKILL.md` 均采用 SHA-256 哈希核验（Fail-Closed），文件内容发生任何字节变动即停止自动信任生效。
- **静态凭据加密（`enc:v1:`，[cipher.rs](../../core-rs/crates/mio-db/src/cipher.rs)）**：采用 AES-256-GCM（格式 `enc:v1:<base64(iv12||ct||tag16)>`）；主密钥在 Windows 上通过 DPAPI 存为 `master.key.dpapi`，在 Android 上通过 Keystore 桥接保护，在 Unix 上存为 `0600` 权限密钥文件。密钥文件损坏或解密失败时按 Fail-Closed 报错，不静默覆盖旧密钥。
