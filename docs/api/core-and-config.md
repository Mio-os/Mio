> **状态**：CANONICAL · **最后核对**：2026-12-22 · **覆盖范围**：系统探测与全局 SSE、三层分离认证与安全中心、TOTP 二步验证、锁屏壁纸、服务商/模型/助手、全局配置/选中态、预设/正则、用户资料与节点云端背景共 **65 个 HTTP/SSE 端点**的端到端逻辑与边界防线

# 核心配置、三层鉴权、TOTP、服务商、助手与资产 API（65 端点）

本篇覆盖 `lib.rs`（3）、`auth_routes.rs`（11）+ `auth_totp_routes.rs`（8）共 19 个认证/TOTP/锁屏端点、`routes/core.rs`（20）、`routes/assets.rs`（12）、`routes/node_background.rs`（5）与 `routes/sync.rs` 关联 6 个端点（`/providers/{remote-models,test-connection}` + `/user-profile*`），完整拆解每条路由背后的加密、校验、级联删除、抓包观测与边界防线。

核心源码：[lib.rs](../../core-rs/crates/mio-server/src/lib.rs) · [auth.rs](../../core-rs/crates/mio-server/src/auth.rs) · [auth_store.rs](../../core-rs/crates/mio-server/src/auth_store.rs) · [auth_store_tokens.rs](../../core-rs/crates/mio-server/src/auth_store_tokens.rs) · [auth_store_totp.rs](../../core-rs/crates/mio-server/src/auth_store_totp.rs) · [totp.rs](../../core-rs/crates/mio-server/src/totp.rs) · [auth_routes.rs](../../core-rs/crates/mio-server/src/auth_routes.rs) · [auth_totp_routes.rs](../../core-rs/crates/mio-server/src/auth_totp_routes.rs) · [web_auth.rs](../../core-rs/crates/mio-server/src/web_auth.rs) · [event_bus.rs](../../core-rs/crates/mio-server/src/event_bus.rs) · [core.rs](../../core-rs/crates/mio-server/src/routes/core.rs) · [assets.rs](../../core-rs/crates/mio-server/src/routes/assets.rs) · [node_background.rs](../../core-rs/crates/mio-server/src/routes/node_background.rs) · [sync.rs](../../core-rs/crates/mio-server/src/routes/sync.rs)

---

## 一、全局中间件与三通道鉴权链（`lib.rs` + `auth.rs`）

1. **CORS 窄白名单**：放行 `tauri://localhost`、本机回环、`tauri.localhost`、与请求 `Host` 同源（HTTPS 反代下拒绝 `http://` 降级）及 `MIO_CORS_ALLOWED_ORIGINS`（自动剥离 `*`），**不开启 `allow_credentials`** 防跨域携带 Cookie。
2. **三通道放行与主体注入（`bearer_auth_middleware` → `RequestPrincipal`）**：
   - 公开免密：`GET /api/v1/health` 与 `/api/v1/auth/*`（其中安全中心写/查端点由路由层 `require_admin_session` 强制校验）；
   - **HMAC 签名媒体直链**：`GET /api/v1/media/content?ref=...&sig={exp}.{hmac}` 校验过期与常量时间 HMAC-SHA256（优先使用 `auth.db` 持久化 `enc:v1:` 加密的 `media_signing_secret`，重启有效且不依赖明文 API Token）；
   - **三类凭证分离**：① `HttpOnly; SameSite=Lax; Path=/api/v1` Cookie（`mio_session`）或原生短命 `X-Mio-Admin-Session` 头校验 `auth.db` `auth_sessions` 哈希表 → 注入 `RequestPrincipal::AdminSession`（Cookie 写请求强检严格 Fail-Closed 同源 CSRF）；② `Authorization: Bearer <pat>` 校验 `auth_tokens` 哈希表或 Sidecar 环境变量令牌 → 注入 `ApiToken` / `SidecarToken`（`ApiToken` 严禁登录 Web 与操作安全中心，返 `403 FORBIDDEN`）。
3. **统一响应包装**：全局 `DefaultBodyLimit(64 MiB)`（头像/备份路由级覆写）、`normalize_extractor_error_middleware` 把 Axum 文本错误转 JSON `ApiError`、附加 `X-Mio-Protocol: 1`。

---

## 二、系统基础、能力发现与全局 SSE 总线（`lib.rs` 3 端点）

| 方法与路径 | Handler | 端到端执行逻辑与下游覆盖 |
|---|---|---|
| `GET /api/v1/health` | `health_handler` | 免鉴权，零 DB/IO 返回 `{ ok: true, protocolVersion: 1 }` |
| `GET /api/v1/info` | `info_handler` | 严格只返回 `nodeCapabilities`（不混 `shellCapabilities`）：合并 **13 项常驻公共能力** + **`PlatformAdapters::resolved_capabilities()` 实时探测**（`browser`、`device`、`mobile`、`sandbox`、`workenv.proot` 装好即生效免重启）+ `sandboxBackend`/`sandboxReady` |
| `GET /api/v1/events` | `events_handler` | 支持 `Last-Event-ID`（优先）或 `?afterSeq=`。**线性一致订阅**：在同一互斥锁内同时订阅 1024 槽热通道与读取 1024 槽环形历史——若服务端重启（`last > latest`）或超出历史窗（`last + 1 < oldest`）则合成 `Invalidate("all")` 驱动全量重拉；慢消费者 `Lagged` 时自动 `subscribe_resync` + `Invalidate("all")`；每 **15s** 发应用心跳（**不设 SSE `id:`** 防覆盖浏览器 `Last-Event-ID`）+ 30s 注释保活 |

---

## 三、三层分离认证、TOTP 二步验证、安全中心与锁屏资产（`auth_routes.rs` 11 + `auth_totp_routes.rs` 8 = 19 端点）

详细存储与防线原理见 [docs/core/auth-and-security.md](../core/auth-and-security.md)。

| 方法与路径 | Handler | 端到端执行逻辑与安全防线 |
|---|---|---|
| `GET /api/v1/auth/status` | `auth_status_handler` | `Cache-Control: no-store`；返回 `setupRequired`、`requiresSetupCode`、`totpEnabled`、`adminUsername`、`principalKind`、节点资料与 `lockWallpaper` 摘要（`--hide-lock-profile` 掩码名称并隐藏头像与锁屏壁纸） |
| `POST /api/v1/auth/setup` | `auth_setup_handler` | 首次部署 OOBE 创建管理员（2~32 位用户名 + ≥8 位密码，Argon2id PHC 落 `auth.db`）；非回环访问强制校验一次性 `setupCode` 防公网抢注，成功后销毁引导码并下发持久化 `HttpOnly` Cookie（已建号返 `409 CONFLICT`） |
| `POST /api/v1/auth/login` | `auth_login_handler` | 管理员用户名 + Argon2id 密码登录（**彻底拒绝 API Token**；未知用户执行 Dummy Argon2 防枚举；IP 指数退避 `60s→900s` 限流返 `429 TOO_MANY_REQUESTS`），下发持久化 `HttpOnly; SameSite=Lax` Cookie（重启免重登） |
| `POST /api/v1/auth/admin-session` | `auth_admin_session_handler` | 原生跨源客户端（Android / Desktop）专用安全中心解锁端点：验用户名 + 密码后签发 **15 分钟短命 `adminSessionToken`**（不设 Cookie，客户端仅存内存并通过 `X-Mio-Admin-Session` 头调用管理端点） |
| `POST /api/v1/auth/logout` | `auth_logout_handler` | 同源 CSRF 校验；`?all=true`（兼容 `1/true/yes`）需 `AdminSession` 鉴权并吊销全部持久化会话；否则吊销当前会话并清 Cookie（`Max-Age=0`） |
| `POST /api/v1/auth/password` | `auth_change_password_handler` | 仅限 `AdminSession`（PAT 返 `403 FORBIDDEN`）+ CSRF 校验；验证 `currentPassword` 后更新 Argon2id 哈希，支持 `revokeOtherSessions` 同步踢下线其他设备 |
| `GET /api/v1/auth/sessions`<br>`DELETE /api/v1/auth/sessions/{id}` | `auth_list_sessions_handler`<br>`auth_revoke_session_handler` | 仅限 `AdminSession`；列出全部活跃持久化网页会话（设备标签/IP/最近活跃/是否当前）并支持按 ID 单台踢下线 |
| `GET /api/v1/auth/tokens`<br>`POST /api/v1/auth/tokens`<br>`DELETE /api/v1/auth/tokens/{id}` | `auth_list_tokens_handler`<br>`auth_create_token_handler`<br>`auth_revoke_token_handler` | 仅限 `AdminSession`；管理多设备可命名 API 令牌（PAT，上限 64 把，支持可选天数过期）。`POST` 需二次确认 `currentPassword` 并仅在此响应返回一次明文 `mio_pat_*`，库内仅存 SHA-256 哈希 + 展示前缀；`DELETE` 即刻吊销单台设备连接 |
| `POST /api/v1/auth/login/totp` | `auth_login_totp_handler` | 两步登录第二步（公开，接入 IP 指数退避限流）：校验 5 分钟 `challengeToken`（单挑战最多 5 次尝试）+ 6 位 TOTP（含 `totp_last_step` 防重放）或一次性应急恢复码，按原请求签发 `HttpOnly` Cookie 或原生 `adminSessionToken` |
| `GET /api/v1/auth/totp/status`<br>`POST /api/v1/auth/totp/setup`<br>`POST /api/v1/auth/totp/enable`<br>`POST /api/v1/auth/totp/disable`<br>`POST /api/v1/auth/totp/recovery-codes/regenerate` | `auth_totp_*_handler` | 仅限 `AdminSession`（PAT 返 `403 FORBIDDEN`）+ CSRF 校验：`setup` 验密码后生成 `enc:v1:` 加密暂存密钥与纯 Rust 离线 QR 矩阵；`enable` 验首枚 6 位动态码后激活并一次性返回 8 枚哈希落库的恢复码；`regenerate` 需密码 + 当前 6 位验证器动态码；`disable` 需密码 + 动态码/恢复码 |
| `GET /api/v1/auth/lock-avatar` | `auth_lock_avatar_handler` | 经 `UserProfileStore::read_avatar_bytes`（拦截 UNC/ADS/`avatars/` 越界 + 10 MiB 上限）+ 严格位图魔数白名单（PNG/JPEG/GIF/WebP；SVG/HTML 一律降级 `application/octet-stream` + `attachment` + `CSP: default-src 'none'; sandbox`） |
| `GET /api/v1/auth/lock-wallpaper/{slot}` | `auth_lock_wallpaper_handler` | 公开只读锁屏壁纸流：强制门控 `!hide_lock_profile && showOnLockScreen && mode == "image"`（任一不满足返 404）；支持 `landscape`/`portrait` 跨槽回退 + `ETag`/`If-None-Match` 304 + `nosniff` + `CSP: default-src 'none'` + 64 KiB 恒定内存流式传输 |

---

## 四、服务商、远端探测与模型（`core.rs` 10 端点 + `sync.rs` 2 端点）

| 方法与路径 | Handler | 端到端执行逻辑、加密/抓包与已知边界 |
|---|---|---|
| `GET /api/v1/providers`<br>`GET /api/v1/providers/{id}` | `list_providers`<br>`get_provider` | `list` 仅查 `provider_kind = 'MODEL'`（`get` 不限类型）；经 `ApiKeyCipher::decrypt`（AES-256-GCM + DPAPI/Keystore/0600 密钥）解密明文返回（REST 层不脱敏，仅 AI 工具与抓包日志脱敏） |
| `PUT /api/v1/providers/{id}` | `put_provider` | 校验名称非空 + HTTP(S) 格式（允许本地回环支持 Ollama/vLLM，不走公网 SSRF）+ 严格方言校验 `validate_strict_dialect_patch_json`（`deny_unknown_fields`）→ `ApiKeyCipher::try_encrypt` 加密落库（若主密钥文件损坏则 Fail-Closed 拒绝覆盖报 400）→ 发 `Invalidate(providers)` |
| `DELETE /api/v1/providers/{id}`<br>`POST /api/v1/providers/reorder` | `delete_provider`<br>`reorder_providers` | `delete` 事务级联删除归属 `model` 并广播 `providers` + `models` 两条失效；`reorder` 事务更新 `sort_order` 并广 `providers` |
| `POST /api/v1/providers/remote-models` | `fetch_remote_models` | 接受未落库草稿 `Provider`（空 `baseUrl` 回退协议默认地址）；复用 `LlmClient` `TracedHttpClient`（自动记 `network_logs` 脱敏头并广 `net_log`；3xx 重定向强锁同主机同端口且禁 HTTPS→HTTP 降级防泄露密钥）；上限 8 MiB 解析模型并按 `ProviderKind` 启发式归类。**【已知 Bug】**：使用 `auth_headers(provider)` 未走 `DialectProfile::resolve`，自定义方言 `authStyle`/`anthropicVersion` 的提供商拉列表会 401 |
| `POST /api/v1/providers/test-connection` | `test_provider_connection` | 始终返 `200 { ok, text, error? }`；完整走 `DialectProfile::resolve` + `max_retries=0` 流式探测：总超时 **15s**，收到首段非空文本后开 **1.5s** 短窗、满 **120 字**立即取消截断连接（注意此处强制要求 `baseUrl` 非空，与 `remote-models` 不一致） |
| `GET /api/v1/models`<br>`GET /api/v1/models/{id}` | `list_models`<br>`get_model` | 支持 `?providerId=` 过滤；反序列化模态与 `thinking_config` 并联表回填 `providerName` |
| `PUT /api/v1/models/{id}`<br>`POST /api/v1/models`<br>`DELETE /api/v1/models/{id}` | `put_model`<br>`post_model`<br>`delete_model` | 校验 `validate_strict_model_capability_dialect` → 落 `model` 表并广 `Invalidate(models)` *(注：外键 `providerId` 不存在时当前直透 SQLite 错返 500；且写回结果未回填 `providerName`)* |

---

## 五、助手、全局配置与选中态（`core.rs` 10 端点）

| 方法与路径 | Handler | 端到端执行逻辑与级联副作用 |
|---|---|---|
| `GET /api/v1/assistants`<br>`GET /api/v1/assistants/{id}`<br>`PUT /api/v1/assistants/{id}` | `list/get/put_assistant` | 读写 `assistant` 表与 `alternate_greetings`；`PUT` 广 `Invalidate(assistants)` |
| `DELETE /api/v1/assistants/{id}` | `delete_assistant` | 内置默认助手 `"a1"` 受护卫拒删（400）；其余事务内先将关联 `session.assistant_id` 置 `NULL`，再删助手触发外键 **`ON DELETE CASCADE` 级联清除该助手全部私有 `regex_groups` 与 `regex_scripts`**，并广播 `assistants` + `sessions` + `regex` 三条失效 |
| `POST /api/v1/assistants/{id}/copy`<br>`GET /api/v1/assistants/{id}/session-ids` | `copy_assistant`<br>`assistant_session_ids` | `copy` 分配新 UUID 复制表记录（不复制私有正则与头像文件）；`session-ids` 按更新时间倒序查归属会话 ID 列表 |
| `GET /api/v1/config`<br>`PUT /api/v1/config` | `get_global_config`<br>`put_global_config` | `GET` 以 27 字段出厂基线打底合并 `agent_config('GLOBAL','')` 并剥离 `Value::Null`。`PUT` 经 `sanitize_session_config_update` 严拒 6 个 Class B 凭据键并校验 27 键范围，**整列覆写** `overrides_json` 后发 `Invalidate(config)` + `Invalidate(sessions)` *(注：返回值直接为入参净化对象而非回读完整 27 键视图)* |
| `GET /api/v1/selection`<br>`PUT /api/v1/selection` | `get_selection`<br>`put_selection` | 读写 `server_setting(namespace='selection')` 的 `model_id`/`assistant_id`/`session_id`（稀疏局部更新）；`PUT` 发 `Invalidate(selection)` |

---

## 六、预设、纯显示正则、用户资料与节点云端背景（`assets.rs` 12 端点 + `sync.rs` 4 端点 + `node_background.rs` 5 端点）

| 方法与路径 | Handler | 端到端执行逻辑与安全防线 |
|---|---|---|
| `GET/PUT/DELETE /api/v1/presets*` (4 端点) | `list/get/put/delete_preset` | 读写 `presets` + `preset_entries`；`PUT` 自动重排重复/负数 `entry_index` 防联合主键冲突；`DELETE` 保护 3 套内置预设（`builtin_default`/`builtin_zcode`/`builtin_memory`）拒删（400），外键级联删条目；写删广 `Invalidate(presets)` |
| `GET/PUT/DELETE /api/v1/regex*` (4 端点) | `list/get/put/delete_regex_script` | `GET` 按 `assistantId` > `groupId`（`__UNGROUPED__` 查 `NULL`）> 全量全局过滤；`PUT` 经 `fancy_regex` 编译校验语法并配置防 ReDoS（`backtrack_limit=100,000`, `4 MiB`），有 `ownerAssistantId` 时自动创建 `assistant-regex:{id}` 私有分组；写删广 `Invalidate(regex)` |
| `GET/POST/PATCH/DELETE /api/v1/regex-groups*` (4 端点) | `list/create/rename/delete_regex_group` | `GET` 仅列全局分组并统计 `scriptCount`；`DELETE` 外键级联清空组内全部 `regex_scripts`；写删广 `Invalidate(regex)` |
| `GET/PUT /api/v1/user-profile`<br>`GET/POST /api/v1/user-profile/avatar` | `get/update_user_profile`<br>`get/upload_user_avatar` | 持久化于 `server_setting(namespace='user_profile')` + `<data_dir>/avatars/`（兼容历史 JSON 迁移）。上传路由独立限 `10 MiB`（超限返 413），先写库再 `canonicalize` 严格限域删除旧头像防误删；下载先拦 UNC/ADS + 10 MiB 有界读 + 严格位图魔数校验；更新发 `Invalidate(user_profile)` |
| `GET/PUT /api/v1/node-background`<br>`GET/POST/DELETE /api/v1/node-background/image/{slot}` | `get/update_node_background`<br>`get/upload/delete_node_background_image` | 持久化于 `server_setting(namespace='node_background')` + `<data_dir>/backgrounds/{landscape,portrait}_<ts>_<rand>.<ext>`（天然纳入 ZIP v3 `BACKUP_DIRS` 且零破坏 `mio.db` 19 表黄金契约）。支持 `mode`（`solid`/`gradient`/`image`）、`solidColor`（`#RRGGBB`/`#RRGGBBAA` 严格校验）、`gradientId`、`imageOpacity`、`showOnLockScreen` 与横/竖双槽壁纸。上传独立限 **16 MiB**、强制位图魔数校验（仅 PNG/JPEG/WebP/GIF，严禁 SVG）、原子 `.tmp` 落盘并严格限域清理旧文件；下载支持 `?fallback=true|false`（默认 `true` 跨槽互补回退并附 `X-Mio-Wallpaper-Resolved-Slot`）、`ETag`/`If-None-Match` 304 与 64 KiB 恒定流式传输；变更广播 `Invalidate(node_background)` |
