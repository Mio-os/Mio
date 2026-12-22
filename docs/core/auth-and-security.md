> **状态**：CANONICAL · **最后核对**：2026-12-22 · **覆盖范围**：独立宿主机认证数据库（`auth.db`）、三层身份认证分离（API PAT / OOBE 管理员账号密码 + Argon2id / 持久化 `HttpOnly` 会话 + 同源 CSRF 防护 + 原生客户端短命 `X-Mio-Admin-Session`）、可选 TOTP 二步验证（RFC 6238 + 8 组一次性恢复码 + 离线二维码 + `--reset-2fa`/`--reset-admin` CLI 应急解救）与三端安全中心

# 三层身份认证、独立 `auth.db`、TOTP 二步验证与安全中心

本篇记录 Mio 节点（独立无头服务 `mio-server-rs`）的三层分离认证体系、宿主机认证库 `<data_dir>/auth.db`、可选 TOTP 二步验证（含离线二维码与应急恢复码）、本机 CLI 解救命令以及 Web / Desktop / Android 三端安全中心架构。

核心源码：[auth.rs](../../core-rs/crates/mio-server/src/auth.rs) · [auth_store.rs](../../core-rs/crates/mio-server/src/auth_store.rs) · [auth_store_tokens.rs](../../core-rs/crates/mio-server/src/auth_store_tokens.rs) · [auth_store_totp.rs](../../core-rs/crates/mio-server/src/auth_store_totp.rs) · [totp.rs](../../core-rs/crates/mio-server/src/totp.rs) · [web_auth.rs](../../core-rs/crates/mio-server/src/web_auth.rs) · [auth_routes.rs](../../core-rs/crates/mio-server/src/auth_routes.rs) · [auth_totp_routes.rs](../../core-rs/crates/mio-server/src/auth_totp_routes.rs) · [config.rs](../../core-rs/crates/mio-server/src/config.rs)

---

## 一、为什么把认证库独立成 `<data_dir>/auth.db`

认证凭证刻意**不写入 `mio.db`**，而是作为宿主机级独立 SQLite 数据库存放在 `<data_dir>/auth.db`（与 `server.json` 同级，Unix 权限 `0600`，启用 WAL 与 `foreign_keys = ON`）：

1. **聊天备份零泄露凭证**：`mio-session/src/backup.rs` 导出的 ZIP v3 聊天备份包含 `databases/mio.db`，但刻意不包含根目录 `auth.db` 与 `server.json`。导出或迁移聊天备份绝不会泄露密码哈希、会话哈希、PAT 哈希或加密密钥，导入旧备份也不会把管理员反锁在门外。
2. **保护 `mio.db` 黄金契约**：`mio.db` 19 表 183 列（三库合计 26 表 239 列）Room v2 结构契约（`sqlite_columns_golden.json`）保持 100% 稳定不变。
3. **LLM 媒体读屏障拦截**：`mio-llm/src/media_io.rs` 的 `is_denied_internal_file` 对所有 `.db` / `.sqlite*` / `.wal` / `.shm` 文件一视同仁拒读。

### `auth.db` 表结构（`schema_version = 1`）

| 表名 | 核心列与职责 |
|---|---|
| `auth_meta` | `key` / `value` 键值表：保存 `schema_version`、一次性 OOBE `setup_code_hash`、以及 `enc:v1:` 加密的持久化 `media_signing_secret_enc` |
| `auth_admin` | 单管理员行（`id = 1`）：`username`（2~32 位）、`password_hash`（Argon2id PHC 慢哈希）、`totp_enabled`、`totp_secret_enc`、`totp_pending_secret_enc`、`totp_last_step`、`created_at`、`updated_at` |
| `auth_sessions` | 持久化管理员会话：`id`、`token_hash`（仅存 SHA-256 哈希，绝不存明文）、`label`（UA 推导设备名）、`user_agent`、`ip_addr`、`created_at`、`last_seen_at`（60s 节流写盘）、`expires_at`、`revoked_at`；全局上限 **256**，单 IP 上限 **16** |
| `auth_tokens` | 多设备可命名 API 令牌（PAT）：`id`、`name`、`prefix`（前 12 字符脱敏展示）、`token_hash`（仅存不可逆 SHA-256 哈希）、`created_at`、`last_used_at`、`expires_at`、`revoked_at`；活跃上限 **64** |
| `auth_recovery_codes` | TOTP 应急恢复码表（8 组 `XXXX-XXXX-XX`，仅存 SHA-256 哈希 + `used_at` 原子单次消费标记） |
| `auth_totp_challenges` | 两步登录短命挑战表（仅存 SHA-256 哈希 + 5 分钟 TTL + 单挑战最多 5 次尝试 + 有界 64 条淘汰） |

---

## 二、三层认证主体与严格边界（`RequestPrincipal`）

`bearer_auth_middleware` 在校验请求凭证后，会向 Axum 请求扩展注入明确的 `RequestPrincipal`，彻底杜绝凭证混用：

| 主体变体 | 凭证来源 | 允许访问范围 | 明确禁止 |
|---|---|---|---|
| `AdminSession` | `HttpOnly; SameSite=Lax` Cookie（`mio_session`）或原生客户端短命头 `X-Mio-Admin-Session`（15 分钟内存态） | 全部业务 API + 全部安全中心写操作（改密码、签发/吊销 PAT、查/踢会话、管理 2FA） | 跨站 Cookie 写操作会被同源 CSRF 守卫拦截返 `403 FORBIDDEN` |
| `ApiToken` | `Authorization: Bearer <pat>`（对照 `auth_tokens` 哈希表或 `--token` 环境变量；不接受 URL `?token=` 查询参数防日志泄漏） | 全部正常业务 `/api/v1/*` API 与 SSE（供 Android / PC / 脚本连接） | **严禁用于 Web 网页登录**（`/auth/login` 返 `401`）；**严禁访问或修改安全中心敏感接口**（`/auth/{password,sessions,tokens,totp/*}` 强制返 `403 FORBIDDEN`） |
| `SidecarToken` | Tauri 桌面端经 `MIO_SERVER_TOKEN` 环境变量握手注入的一次性随机令牌（`--ready-json`） | 本机 Tauri Sidecar 完整业务调用（不启用外置静态 Web） | 仅本机回环进程间通信，永不入命令行参数 |
| `OpenLocal` | 未开启鉴权的本地嵌入式/测试模式 | 本地免鉴权放行 | 公网/非回环部署不启用 |

---

## 三、OOBE 首次部署防抢注与旧版平滑迁移

1. **首次部署向导（OOBE）**：
   - 当独立部署启用 Web/Auth（存在 `--web-dir` 或非 `--ready-json` 独立服务）且 `auth_admin` 为空时，`/api/v1/auth/status` 返回 `setupRequired: true`。
   - **防公网抢注（Setup Code）**：若客户端来源非本机回环（或部署在非回环地址），`POST /api/v1/auth/setup` 强制校验一次性引导码（`MIO-XXXX-XXXX`，启动时在服务端终端打印一次，亦可经 `--setup-code` / `MIO_SETUP_CODE` 预置，库内仅存 SHA-256 哈希，初始化成功后原子销毁）。
   - 仅当存在历史 `--web-password` / `MIO_WEB_PASSWORD` 兼容参数且尚未建号时，服务端自动用 Argon2id 播种默认管理员 `admin`，不中断旧脚本部署。
2. **旧版 `server.json` 明文令牌无痛迁移**：
   - 首次升级检测到旧 `server.json` 中仍有明文 `token` 且 `token_migrated == false` 时，自动调用 `seed_raw_api_token_if_missing("初始连接令牌（旧版迁移）", old_token)` 将其哈希写入 `auth_tokens`，随后把 `server.json` 中的明文 `token` 置空并标记 `token_migrated: true`（既有 Android / PC 端无需重配即可无缝续连，同时彻底消除磁盘明文令牌暴露）。
   - **Tauri Sidecar（`--ready-json`）完全隔离**：不修改 `Sidecar` 临时令牌与 `MIO_READY` 握手 JSON，桌面端零感知。

---

## 四、同源 CSRF 防护与原生客户端跨源安全中心协议

- **Web 浏览器（同源）**：登录成功仅下发 `HttpOnly; SameSite=Lax; Path=/api/v1` Cookie（HTTPS / 可信反代自动加 `Secure`），前端 JS 零持有会话令牌；`bearer_auth_middleware` 对**全部 Cookie 认证的非安全方法（包括 `/api/v1/*` 全部业务写路由，以及携 Cookie 或无 `X-Mio-Admin-Session` 时的 `/auth/logout`）**强制执行严格 Fail-Closed 同源 CSRF 校验（校验 `Sec-Fetch-Site` 严格为 `same-origin` 及 `Origin`/`Referer` 与 `Host` 同源，三者全缺亦拒收，拒收非 UTF-8 或伪造代理头），否则返 `403 FORBIDDEN`。
- **Android / Desktop 原生 App（跨源连接远端节点）**：原生客户端平时仅持 `ApiToken` 连节点业务接口，无法也不应使用 `ApiToken` 操作安全中心；当用户在「设置 → 安全中心」解锁时，客户端向 `POST /api/v1/auth/admin-session` 提交管理员用户名与密码（阶段三同步接入 TOTP 二步挑战），换取 **15 分钟短命 `adminSessionToken`** 仅存于内存（`webAuthStore.scopedAdminToken` / `RemoteNodeAuthRepository.adminSessionToken`），请求安全中心接口时附带 `X-Mio-Admin-Session` 头，**切节点、锁定或退出客户端立即清零，永不落盘**。

---

## 五、防爆破限流与防用户名枚举

- 登录（`/auth/login`、`/auth/admin-session`）、两步验证（`/auth/login/totp` 独立 `totp:<ip>` 限流桶，且开启 TOTP 时 Step-1 密码通过不清零来源 IP 计数）、OOBE（`/auth/setup`）以及全部认证态高敏密码/TOTP 写接口（`/auth/password`、`POST /auth/tokens`、`/auth/totp/{setup,enable,disable,recovery-codes/regenerate}`）均接入来源 IP 指数退避限流（仅 `MIO_TRUST_PROXY=true` 时信任最右侧代理头）：连错 5 次锁定 `60s → 120s → 240s → 480s → 900s`，返 HTTP `429 TOO_MANY_REQUESTS` + `retryAfterSeconds`。
- 密码/认证失败统一使用嵌套错误信封 `{"error":{"code","message","retryable"},"retryAfterSeconds"}`，Desktop/Web 与 Android（`RemoteHttpClient.parseError`）双端已完全对齐解析。
- 管理员吊销全部 PAT 后由 `auth_meta.initial_pat_bootstrapped` 锁死，重启服务不会再次自动复活新 PAT；已开启 2FA 时重复调用 `/auth/totp/setup` 或 `/auth/totp/enable` 一律返回 `409 CONFLICT` 防止覆盖劫持。
- 当用户名不存在时仍执行一次恒定成本的 Dummy Argon2id 校验，消除响应耗时差异导致的用户名枚举侧信道。

---

## 六、可选 TOTP 二步验证（RFC 6238）、离线二维码与防锁死双保险

1. **标准离线算法（[totp.rs](../../core-rs/crates/mio-server/src/totp.rs)）**：
   - 160-bit CSPRNG 密钥（Base32 无填充），HMAC-SHA1 / 6 位 / 30 秒周期 / ±1 步长（±30s）时钟容差，兼容 Apple 密码、Google / Microsoft Authenticator、1Password 与 Bitwarden，全程零第三方网络依赖。
   - **密文落库 + 单调防重放**：TOTP 密钥一律通过 `ApiKeyCipher::try_encrypt`（AES-256-GCM + 宿主机密钥保护，Fail-Closed）以 `enc:v1:` 形式写入 `auth_admin.{totp_pending_secret_enc,totp_secret_enc}`；每次校验通过都原子递增 `totp_last_step`，杜绝同一 30 秒窗口内的动态码重放攻击。
   - **纯 Rust 离线二维码矩阵**：内置 ISO/IEC 18004（Version 1–10 Byte Mode ECC-L）编码器，服务端直接输出 `(qrSize, qrModules)` 0/1 矩阵；Desktop/Web 用内联 `<svg>` 渲染、Android 用 Compose `Canvas` 原生绘制，绝不向任何外部二维码 API 泄露 `otpauth://` 密钥。
2. **两步登录挑战链**：
   - 开启 TOTP 后，`/api/v1/auth/login` 与 `/api/v1/auth/admin-session` 在密码验证通过后不再直接发 Cookie 或 `adminSessionToken`，而是签发 5 分钟短命 `challengeToken`（返回 `{ authenticated: false, requiresTotp: true, challengeToken }`）；客户端提交 `POST /api/v1/auth/login/totp` 校验 6 位动态码或一枚应急恢复码后才签发正式会话。
3. **防锁死双保险**：
   - **8 组一次性应急恢复码**：激活 TOTP 时生成 8 组 `XXXX-XXXX-XX` 恢复码，仅展示一次并支持复制/下载 `.txt`，库内只存 SHA-256 哈希，单次 `UPDATE ... WHERE used_at IS NULL` 原子消费（重新生成必须提供管理员密码 + 当前 6 位验证器动态码，拒绝用单枚旧恢复码自我再生）。
   - **本机 CLI 运维解救**：若手机丢失且恢复码耗尽，可直接在宿主机终端运行 `mio-server-rs --data-dir <dir> --reset-2fa`（关闭 2FA 并清空恢复码）或 `mio-server-rs --data-dir <dir> --reset-admin [--setup-code <CODE>]`（清空管理员账号并下线全部网页会话、重开 OOBE；传 `--setup-code` 时当场打印并持久化预置引导码，否则提示重启 `mio-server-rs` 自动打印新引导码，既有 API 令牌保持不变），执行完毕立即退出不占端口。
