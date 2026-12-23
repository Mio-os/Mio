> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：宿主机独立认证库 `auth.db`、三层身份主体与同源 CSRF 防护、OOBE 引导、TOTP 二步验证与应急恢复

# 身份认证、`auth.db`、TOTP 二步验证与安全中心

本文说明独立无头节点（`mio-server-rs`）的三层认证体系、宿主机认证库 `<data_dir>/auth.db`、可选 TOTP 二步验证、本机 CLI 恢复命令以及 Web / Desktop / Android 三端安全中心协议。

核心源码：[auth.rs](../../core-rs/crates/mio-server/src/auth.rs) · [auth_store.rs](../../core-rs/crates/mio-server/src/auth_store.rs) · [auth_store_tokens.rs](../../core-rs/crates/mio-server/src/auth_store_tokens.rs) · [auth_store_totp.rs](../../core-rs/crates/mio-server/src/auth_store_totp.rs) · [totp.rs](../../core-rs/crates/mio-server/src/totp.rs) · [web_auth.rs](../../core-rs/crates/mio-server/src/web_auth.rs) · [auth_routes.rs](../../core-rs/crates/mio-server/src/auth_routes.rs) · [auth_totp_routes.rs](../../core-rs/crates/mio-server/src/auth_totp_routes.rs) · [config.rs](../../core-rs/crates/mio-server/src/config.rs)

---

## 1. 独立宿主机认证库 `<data_dir>/auth.db`

认证凭证不写入业务库 `mio.db`，而是独立存放在宿主机 `<data_dir>/auth.db`（与 `server.json` 同级，Unix 权限 `0600`，启用 WAL 与 `foreign_keys = ON`）：

- **聊天备份不含凭证**：`mio-session/src/backup.rs` 导出的 ZIP v3 聊天备份包含 `databases/mio.db`，但不打包根目录下的 `auth.db` 与 `server.json`。导出或迁移聊天数据不会带出密码哈希、会话哈希、PAT 哈希或加密密钥，恢复历史备份也不会覆盖当前管理员账号。
- **保持业务库表结构稳定**：`mio.db` 的 19 张表 183 列（三库合计 26 张表 239 列，见 `sqlite_columns_golden.json`）无需因宿主机鉴权演进而改动。
- **媒体读取拦截**：`mio-llm/src/media_io.rs` 中的 `is_denied_internal_file` 统一拒绝读取所有 `.db`、`.sqlite*`、`.wal` 与 `.shm` 文件。

### `auth.db` 表结构（`schema_version = 1`）

| 表名 | 主要列与职责 |
|---|---|
| `auth_meta` | `key` / `value` 键值表：记录 `schema_version`、一次性 OOBE `setup_code_hash`、`initial_pat_bootstrapped` 标记，以及 `enc:v1:` 加密的 `media_signing_secret_enc` |
| `auth_admin` | 单管理员行（`id = 1`）：`username`（2~32 字符）、`password_hash`（Argon2id PHC 慢哈希）、`totp_enabled`、`totp_secret_enc`、`totp_pending_secret_enc`、`totp_last_step`、`created_at`、`updated_at` |
| `auth_sessions` | 管理员持久化会话：`id`、`token_hash`（仅存 SHA-256 哈希）、`label`（由 UA 推导设备名）、`user_agent`、`ip_addr`、`created_at`、`last_seen_at`（60 秒节流写盘）、`expires_at`、`revoked_at`；全局上限 256，单 IP 上限 16 |
| `auth_tokens` | 多设备命名 API 令牌（PAT）：`id`、`name`、`prefix`（前 12 字符脱敏展示）、`token_hash`（SHA-256 哈希）、`created_at`、`last_used_at`、`expires_at`、`revoked_at`；活跃上限 64 |
| `auth_recovery_codes` | TOTP 应急恢复码：8 组 `XXXX-XXXX-XX`，仅存 SHA-256 哈希与单次消费时间戳 `used_at` |
| `auth_totp_challenges` | 两步登录短时挑战：仅存 SHA-256 哈希，5 分钟 TTL，单次挑战最多尝试 5 次，表容量上限 64 条（超限淘汰旧项） |

---

## 2. 三层认证主体（`RequestPrincipal`）

`bearer_auth_middleware` 校验凭证后向 Axum 请求扩展注入 `RequestPrincipal`，按凭证类型划分访问权限：

| 主体变体 | 凭证来源 | 允许访问范围 | 访问限制 |
|---|---|---|---|
| `AdminSession` | `HttpOnly; SameSite=Lax` Cookie（`mio_session`），或原生客户端短时头 `X-Mio-Admin-Session`（15 分钟内存态） | 全部业务 API + 安全中心写操作（改密码、签发/吊销 PAT、管理会话、配置 2FA） | 跨站 Cookie 写请求受同源 CSRF 校验拦截，返回 `403 FORBIDDEN` |
| `ApiToken` | `Authorization: Bearer <pat>`（匹配 `auth_tokens` 哈希表或 `--token` 参数；不接受 URL `?token=` 查询参数） | 全部业务 `/api/v1/*` 接口与 SSE（供 Android / Desktop / 脚本连接） | 不可用于 `/auth/login` 网页登录（返回 `401`）；访问 `/auth/{password,sessions,tokens,totp/*}` 安全中心接口返回 `403 FORBIDDEN` |
| `SidecarToken` | Tauri 桌面端通过 `MIO_SERVER_TOKEN` 环境变量注入的一次性随机令牌（`--ready-json`） | 本机 Tauri Sidecar 完整业务调用（不托管外置静态 Web） | 仅用于本机回环进程间通信，不通过命令行参数传递 |
| `OpenLocal` | 未启用鉴权的本地嵌入或测试模式 | 本地免鉴权放行 | 仅限本地回环环境 |

---

## 3. OOBE 首次部署与旧版令牌迁移

### 3.1 首次部署向导（OOBE）
- 独立服务启用 Web/Auth（配置 `--web-dir` 或非 `--ready-json` 独立运行）且 `auth_admin` 为空时，`GET /api/v1/auth/status` 返回 `setupRequired: true`。
- **引导码校验（Setup Code）**：当客户端来源非本机回环（或服务监听非回环地址）时，`POST /api/v1/auth/setup` 要求提交一次性引导码（格式 `MIO-XXXX-XXXX`）。引导码在服务启动时打印至终端，也可通过 `--setup-code` 或 `MIO_SETUP_CODE` 预置；库内仅存 SHA-256 哈希，建号成功后原子清除。
- **旧环境变量兼容**：若传入历史 `--web-password` / `MIO_WEB_PASSWORD` 参数且尚未建号，服务端自动以 Argon2id 初始化默认管理员 `admin`，兼容既有部署脚本。

### 3.2 旧版 `server.json` 明文令牌迁移
- 升级启动时若检测到 `server.json` 仍存有明文 `token` 且 `token_migrated == false`，服务端调用 `seed_raw_api_token_if_missing("初始连接令牌（旧版迁移）", old_token)` 将其哈希写入 `auth_tokens`，随后清空 `server.json` 中的明文 `token` 并置 `token_migrated: true`。已配妥的 Android 与桌面客户端可直接续连，无需重新填令牌。
- Tauri Sidecar（`--ready-json`）仍使用独立临时令牌与 `MIO_READY` 握手 JSON，不受上述迁移流程影响。

---

## 4. 同源 CSRF 防护与原生跨源安全中心协议

### 4.1 Web 浏览器（同源 Cookie）
- 登录成功后仅下发 `HttpOnly; SameSite=Lax; Path=/api/v1` Cookie（HTTPS 或可信反代下自动附加 `Secure`），前端脚本不持有会话令牌。
- `bearer_auth_middleware` 对所有经 Cookie 认证的非安全 HTTP 方法（涵盖全部 `/api/v1/*` 业务写路由，以及携带 Cookie 或未带 `X-Mio-Admin-Session` 的 `/auth/logout`）执行 Fail-Closed 同源 CSRF 校验：
  - 要求 `Sec-Fetch-Site` 为 `same-origin`，且 `Origin` / `Referer` 与 `Host` 同源；
  - 上述校验头全部缺失、含非 UTF-8 字节或代理头不合法时，统一返回 `403 FORBIDDEN`。

### 4.2 Android / Desktop 原生客户端（跨源连接远端节点）
- 原生客户端日常仅持 `ApiToken` 调用业务接口。
- 用户打开「设置 → 安全中心」解锁时，客户端调用 `POST /api/v1/auth/admin-session` 提交管理员账号密码（若启用 2FA 则继续完成 TOTP 挑战），换取有效期 15 分钟的 `adminSessionToken`。
- `adminSessionToken` 仅保存在客户端内存（`webAuthStore.scopedAdminToken` / `RemoteNodeAuthRepository.adminSessionToken`），调用安全中心接口时通过 `X-Mio-Admin-Session` 请求头携带；切换节点、手动锁定或退出应用时立即清除，不写入磁盘。

---

## 5. 登录限流与防枚举保护

- **来源 IP 指数退避限流**：覆盖 `/auth/login`、`/auth/admin-session`、`/auth/login/totp`（使用独立 `totp:<ip>` 限流桶，且开启 TOTP 时第一步密码通过不重置来源 IP 失败计数）、`/auth/setup`，以及认证态敏感写接口（`/auth/password`、`POST /auth/tokens`、`/auth/totp/{setup,enable,disable,recovery-codes/regenerate}`）。仅在 `MIO_TRUST_PROXY=true` 时信任最右侧代理头。连续失败 5 次后按 `60s → 120s → 240s → 480s → 900s` 退避锁定，返回 HTTP `429 TOO_MANY_REQUESTS` 与 `retryAfterSeconds`。
- **统一错误信封**：认证失败固定返回 `{"error":{"code","message","retryable"},"retryAfterSeconds"}`，Desktop/Web 与 Android（`RemoteHttpClient.parseError`）按同一结构解析。
- **状态幂等与防覆盖**：管理员吊销全部 PAT 后由 `auth_meta.initial_pat_bootstrapped` 记录状态，重启服务不会自动重新生成 PAT；已开启 2FA 时再次调用 `/auth/totp/setup` 或 `/auth/totp/enable` 返回 `409 CONFLICT`。
- **防用户名枚举**：用户名不存在时仍执行一次同等成本的虚拟 Argon2id 哈希计算，避免通过响应耗时区分账号是否存在。

---

## 6. 可选 TOTP 二步验证（RFC 6238）与应急恢复

### 6.1 离线算法、加密存储与本地二维码（[totp.rs](../../core-rs/crates/mio-server/src/totp.rs)）
- **算法参数**：160-bit CSPRNG 密钥（Base32 无填充），HMAC-SHA1，6 位动态码，30 秒步长，容忍 ±1 步长（±30 秒）时钟偏差；兼容 Apple 密码、Google / Microsoft Authenticator、1Password 与 Bitwarden，无需外部网络请求。
- **密文存储与防重放**：TOTP 密钥经 `ApiKeyCipher::try_encrypt`（AES-256-GCM 宿主机密钥，Fail-Closed）加密为 `enc:v1:` 格式存入 `auth_admin.{totp_pending_secret_enc,totp_secret_enc}`；每次验证通过原子递增 `totp_last_step`，拒绝同一 30 秒窗口内重复使用同一动态码。
- **离线二维码编码**：服务端内置纯 Rust ISO/IEC 18004（Version 1–10，Byte Mode，ECC-L）编码器，直接返回 `(qrSize, qrModules)` 0/1 矩阵；Desktop/Web 以内联 `<svg>` 渲染，Android 以 Compose `Canvas` 绘制，不向外部二维码接口发送 `otpauth://` 密钥。

### 6.2 两步登录挑战流程
开启 TOTP 后，`/api/v1/auth/login` 与 `/api/v1/auth/admin-session` 在密码校验通过后返回 5 分钟有效的 `challengeToken`（`{ authenticated: false, requiresTotp: true, challengeToken }`），不直接签发会话。客户端继续调用 `POST /api/v1/auth/login/totp` 提交 6 位动态码或一枚应急恢复码，校验通过后才签发正式 Cookie 或 `adminSessionToken`。

### 6.3 应急恢复码与本机 CLI 重置
- **8 组一次性恢复码**：启用 TOTP 时生成 8 组 `XXXX-XXXX-XX` 恢复码，仅明文展示一次（支持复制或下载 `.txt`），库内保存 SHA-256 哈希，消费时通过 `UPDATE ... WHERE used_at IS NULL` 原子标记。重新生成恢复码必须同时提供管理员密码与当前 6 位 TOTP 动态码，不允许使用旧恢复码刷出新恢复码。
- **关闭二步验证 CLI**：运行 `mio-server-rs --data-dir <dir> --reset-2fa` 可直接关闭 2FA 并清空恢复码，执行后立即退出，不占用监听端口。
- **重置管理员 CLI**：运行 `mio-server-rs --data-dir <dir> --reset-admin [--setup-code <CODE>]` 清空管理员账号、吊销全部网页会话并重新开启 OOBE（传入 `--setup-code` 时当场打印并持久化该引导码，否则提示重启 `mio-server-rs` 生成新引导码；既有 API PAT 保持有效），执行后立即退出。
