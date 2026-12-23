> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：系统探测、全局事件流、三层认证与 TOTP、服务商与模型、助手、全局配置、预设正则、用户资料与节点背景接口

# 核心配置、鉴权、服务商、助手与资产接口

本篇涵盖 `lib.rs`、`auth_routes.rs`、`auth_totp_routes.rs`、`routes/core.rs`、`routes/assets.rs`、`routes/node_background.rs` 以及 `routes/sync.rs` 中的服务商探测与用户资料路由，说明各接口的鉴权条件、存储落点、加密与校验逻辑及失效广播。

核心源码：[lib.rs](../../core-rs/crates/mio-server/src/lib.rs) · [auth.rs](../../core-rs/crates/mio-server/src/auth.rs) · [auth_store.rs](../../core-rs/crates/mio-server/src/auth_store.rs) · [auth_store_tokens.rs](../../core-rs/crates/mio-server/src/auth_store_tokens.rs) · [auth_store_totp.rs](../../core-rs/crates/mio-server/src/auth_store_totp.rs) · [totp.rs](../../core-rs/crates/mio-server/src/totp.rs) · [auth_routes.rs](../../core-rs/crates/mio-server/src/auth_routes.rs) · [auth_totp_routes.rs](../../core-rs/crates/mio-server/src/auth_totp_routes.rs) · [web_auth.rs](../../core-rs/crates/mio-server/src/web_auth.rs) · [event_bus.rs](../../core-rs/crates/mio-server/src/event_bus.rs) · [core.rs](../../core-rs/crates/mio-server/src/routes/core.rs) · [assets.rs](../../core-rs/crates/mio-server/src/routes/assets.rs) · [node_background.rs](../../core-rs/crates/mio-server/src/routes/node_background.rs) · [sync.rs](../../core-rs/crates/mio-server/src/routes/sync.rs)

---

## 一、全局中间件与鉴权链路（`lib.rs`、`auth.rs`）

1. **CORS 白名单**：放行 `tauri://localhost`、`tauri.localhost`、本机回环地址、与请求 `Host` 同源的来源（HTTPS 反代下拒绝 `http://` 降级）以及 `MIO_CORS_ALLOWED_ORIGINS`（自动剥离 `*`）。服务端不开启 `allow_credentials`，防止跨域请求自动附带 Cookie。
2. **鉴权通道与主体注入（`bearer_auth_middleware` → `RequestPrincipal`）**：
   - **公开路由**：`GET /api/v1/health` 与 `/api/v1/auth/*` 免中间件拦截；其中安全中心查询与写接口在路由层通过 `require_admin_session` 独立校验。
   - **签名媒体直链**：`GET /api/v1/media/content?ref=...&sig={exp}.{hmac}` 校验过期时间与常量时间 HMAC-SHA256，优先使用 `auth.db` 中以 `enc:v1:` 加密持久化的 `media_signing_secret`，重启后保持有效且不依赖明文 API Token。
   - **管理员会话**：`HttpOnly; SameSite=Lax; Path=/api/v1` Cookie（`mio_session`）或短命请求头 `X-Mio-Admin-Session` 校验 `auth.db` 的 `auth_sessions` 哈希表，注入 `RequestPrincipal::AdminSession`；基于 Cookie 的写请求额外执行 Fail-Closed 同源 CSRF 校验。
   - **设备与宿主令牌**：`Authorization: Bearer <pat>` 校验 `auth_tokens` 哈希表或 Sidecar 环境变量令牌，分别注入 `ApiToken` 或 `SidecarToken`。`ApiToken` 访问 Web 登录或安全中心接口时返回 `403 FORBIDDEN`。
3. **统一响应处理**：默认 `DefaultBodyLimit(64 MiB)`（头像、壁纸与备份路由按需覆写）；`normalize_extractor_error_middleware` 将 Axum 文本错误统一转为 JSON `ApiError`，并注入 `X-Mio-Protocol: 1`。

---

## 二、系统状态、能力发现与全局事件流（`lib.rs`）

- **`GET /api/v1/health`**（`health_handler`）：免鉴权，无数据库或磁盘 IO，直接返回 `{ ok: true, protocolVersion: 1 }`。
- **`GET /api/v1/info`**（`info_handler`）：仅返回 `nodeCapabilities`（不含 `shellCapabilities`），合并 13 项常驻公共能力与 `PlatformAdapters::resolved_capabilities()` 实时探测结果（`browser`、`device`、`mobile`、`sandbox`、`workenv.proot` 安装后无需重启即生效），同时返回 `sandboxBackend` 与 `sandboxReady`。
- **`GET /api/v1/events`**（`events_handler`）：
  - 支持 `Last-Event-ID` 请求头（优先）或 `?afterSeq=` 参数续传。
  - 在同一互斥锁内完成 1024 槽广播通道订阅与 1024 槽环形历史读取：若服务端重启（`last > latest`）或序号超出历史窗口（`last + 1 < oldest`），合成 `Invalidate("all")` 通知客户端全量重拉；消费滞后（`Lagged`）时自动执行 `subscribe_resync` 并推送 `Invalidate("all")`。
  - 每 15s 发送应用层 `heartbeat`（不设置 SSE `id:` 字段，避免覆盖浏览器 `Last-Event-ID`），每 30s 发送 SSE 注释帧保活。

---

## 三、认证、TOTP 二步验证、安全中心与锁屏资产（`auth_routes.rs`、`auth_totp_routes.rs`）

完整的存储结构与限流设计见 [docs/core/auth-and-security.md](../core/auth-and-security.md)。

| 方法与路径 | Handler | 执行逻辑与安全约束 |
|---|---|---|
| `GET /api/v1/auth/status` | `auth_status_handler` | 返回 `Cache-Control: no-store`，包含 `setupRequired`、`requiresSetupCode`、`totpEnabled`、`adminUsername`、`principalKind`、节点资料与 `lockWallpaper` 摘要；开启 `--hide-lock-profile` 时掩码节点名并隐藏头像与锁屏壁纸 |
| `POST /api/v1/auth/setup` | `auth_setup_handler` | 首次部署 OOBE 创建管理员（2～32 位用户名、≥8 位密码，以 Argon2id PHC 写入 `auth.db`）；非回环访问需校验一次性 `setupCode`，成功后销毁引导码并下发持久化 `HttpOnly` Cookie（已建号返回 `409 CONFLICT`） |
| `POST /api/v1/auth/login` | `auth_login_handler` | 管理员用户名 + Argon2id 密码登录（拒绝 API Token；未知用户执行 Dummy Argon2 防用户名枚举；按 IP 指数退避 `60s→900s` 限流并返回 `429 TOO_MANY_REQUESTS`），成功后下发持久化 `HttpOnly; SameSite=Lax` Cookie |
| `POST /api/v1/auth/admin-session` | `auth_admin_session_handler` | 原生跨源客户端（Android / Desktop）安全中心解锁接口：验证用户名与密码后签发 15 分钟有效期的 `adminSessionToken`（不设置 Cookie，客户端仅驻留内存并通过 `X-Mio-Admin-Session` 调用管理接口） |
| `POST /api/v1/auth/logout` | `auth_logout_handler` | 同源 CSRF 校验；传 `?all=true`（兼容 `1`/`true`/`yes`）需 `AdminSession` 鉴权并吊销全部持久化会话，否则吊销当前会话并清除 Cookie（`Max-Age=0`） |
| `POST /api/v1/auth/password` | `auth_change_password_handler` | 仅限 `AdminSession`（PAT 返回 `403 FORBIDDEN`）+ CSRF 校验；核对 `currentPassword` 后更新 Argon2id 哈希，支持 `revokeOtherSessions` 同步下线其他设备 |
| `GET /api/v1/auth/sessions`<br>`DELETE /api/v1/auth/sessions/{id}` | `auth_list_sessions_handler`<br>`auth_revoke_session_handler` | 仅限 `AdminSession`；列出活跃持久化网页会话（设备标签、IP、最近活跃时间、是否当前会话），并支持按 ID 下线指定会话 |
| `GET /api/v1/auth/tokens`<br>`POST /api/v1/auth/tokens`<br>`DELETE /api/v1/auth/tokens/{id}` | `auth_list_tokens_handler`<br>`auth_create_token_handler`<br>`auth_revoke_token_handler` | 仅限 `AdminSession`；管理多设备命名 PAT（上限 64 把，支持可选有效天数）。`POST` 需验证 `currentPassword`，仅在创建响应中返回一次明文 `mio_pat_*`，库内只存 SHA-256 哈希与展示前缀；`DELETE` 即时吊销对应令牌 |
| `POST /api/v1/auth/login/totp` | `auth_login_totp_handler` | 两步登录第二步（公开路由，接入 IP 指数退避限流）：校验 5 分钟 `challengeToken`（单挑战最多尝试 5 次）与 6 位 TOTP（含 `totp_last_step` 防重放）或一次性恢复码，按原登录渠道签发 `HttpOnly` Cookie 或 `adminSessionToken` |
| `GET /api/v1/auth/totp/status`<br>`POST /api/v1/auth/totp/setup`<br>`POST /api/v1/auth/totp/enable`<br>`POST /api/v1/auth/totp/disable`<br>`POST /api/v1/auth/totp/recovery-codes/regenerate` | `auth_totp_*_handler` | 仅限 `AdminSession`（PAT 返回 `403 FORBIDDEN`）+ CSRF 校验：`setup` 验密后生成 `enc:v1:` 加密暂存密钥与纯 Rust 离线 QR 矩阵；`enable` 验证首枚 6 位动态码后启用 TOTP 并一次性返回 8 枚哈希落库的恢复码；`regenerate` 需密码 + 当前 6 位动态码；`disable` 需密码 + 动态码或恢复码 |
| `GET /api/v1/auth/lock-avatar` | `auth_lock_avatar_handler` | 调用 `UserProfileStore::read_avatar_bytes`（拦截 UNC / ADS / `avatars/` 越界，上限 10 MiB）并校验位图魔数（PNG / JPEG / GIF / WebP；SVG 与 HTML 降级为 `application/octet-stream` + `attachment` + `CSP: default-src 'none'; sandbox`） |
| `GET /api/v1/auth/lock-wallpaper/{slot}` | `auth_lock_wallpaper_handler` | 公开只读锁屏壁纸流：仅在 `!hide_lock_profile && showOnLockScreen && mode == "image"` 时返回内容（否则返回 404）；支持 `landscape` / `portrait` 跨槽回退、`ETag` / `If-None-Match` 304、`nosniff`、`CSP: default-src 'none'` 与 64 KiB 分块流式输出 |

---

## 四、服务商、远端探测与模型（`core.rs`、`sync.rs`）

| 方法与路径 | Handler | 执行逻辑、加密抓包与已知边界 |
|---|---|---|
| `GET /api/v1/providers`<br>`GET /api/v1/providers/{id}` | `list_providers`<br>`get_provider` | `list` 仅查询 `provider_kind = 'MODEL'`，`get` 不限类型；通过 `ApiKeyCipher::decrypt`（AES-256-GCM + DPAPI / Keystore / `0600` 密钥文件）解密返回明文密钥（REST 层不脱敏，AI 工具与抓包日志脱敏） |
| `PUT /api/v1/providers/{id}` | `put_provider` | 校验名称非空、HTTP(S) 地址格式（允许本地回环以连接 Ollama / vLLM）及方言补丁 `validate_strict_dialect_patch_json`（`deny_unknown_fields`）；经 `ApiKeyCipher::try_encrypt` 加密落库（主密钥文件损坏时 Fail-Closed 返回 400），广播 `Invalidate(providers)` |
| `DELETE /api/v1/providers/{id}`<br>`POST /api/v1/providers/reorder` | `delete_provider`<br>`reorder_providers` | `delete` 在单事务内级联删除归属 `model` 并广播 `providers` 与 `models`；`reorder` 批量更新 `sort_order` 并广播 `providers` |
| `POST /api/v1/providers/remote-models` | `fetch_remote_models` | 接受未落库草稿 `Provider`（空 `baseUrl` 回退协议默认地址）；复用 `LlmClient` 的 `TracedHttpClient`（写入脱敏 `network_logs` 并广播 `net_log`；3xx 重定向限制同主机同端口并拒绝 HTTPS→HTTP 降级）；按 8 MiB 上限解析模型并按 `ProviderKind` 启发式归类。<br>已知缺陷：当前调用 `auth_headers(provider)` 而未走 `DialectProfile::resolve`，自定义方言 `authStyle` 或 `anthropicVersion` 的服务商拉取列表会返回 401 |
| `POST /api/v1/providers/test-connection` | `test_provider_connection` | 固定返回 HTTP `200 { ok, text, error? }`；走 `DialectProfile::resolve` 与 `max_retries=0` 流式探测：总超时 15s，收到首段非空文本后开启 1.5s 短窗、满 120 字即主动截断连接（此处要求 `baseUrl` 非空，与 `remote-models` 行为不同） |
| `GET /api/v1/models`<br>`GET /api/v1/models/{id}` | `list_models`<br>`get_model` | 支持 `?providerId=` 过滤；反序列化模态与 `thinking_config`，并联表回填 `providerName` |
| `PUT /api/v1/models/{id}`<br>`POST /api/v1/models`<br>`DELETE /api/v1/models/{id}` | `put_model`<br>`post_model`<br>`delete_model` | 校验 `validate_strict_model_capability_dialect`，写入 `model` 表并广播 `Invalidate(models)`（注：外键 `providerId` 不存在时当前直透 SQLite 错误返回 500，且写接口返回值未回填 `providerName`） |

---

## 五、助手、全局配置与选中态（`core.rs`）

| 方法与路径 | Handler | 执行逻辑与级联副作用 |
|---|---|---|
| `GET /api/v1/assistants`<br>`GET /api/v1/assistants/{id}`<br>`PUT /api/v1/assistants/{id}` | `list/get/put_assistant` | 读写 `assistant` 表与 `alternate_greetings`；`PUT` 广播 `Invalidate(assistants)` |
| `DELETE /api/v1/assistants/{id}` | `delete_assistant` | 内置默认助手 `"a1"` 拒绝删除（返回 400）；其余助手在事务内先将关联 `session.assistant_id` 置为 `NULL`，删除助手时由外键 `ON DELETE CASCADE` 级联清除其私有 `regex_groups` 与 `regex_scripts`，广播 `assistants`、`sessions`、`regex` |
| `POST /api/v1/assistants/{id}/copy`<br>`GET /api/v1/assistants/{id}/session-ids` | `copy_assistant`<br>`assistant_session_ids` | `copy` 分配新 UUID 复制助手记录（不复制私有正则与头像文件）；`session-ids` 按更新时间倒序返回归属会话 ID 列表 |
| `GET /api/v1/config`<br>`PUT /api/v1/config` | `get_global_config`<br>`put_global_config` | `GET` 以 27 字段出厂基线合并 `agent_config('GLOBAL','')` 并移除 `Value::Null`；`PUT` 经 `sanitize_session_config_update` 拒绝 6 个 Class B 凭据键并校验 27 键范围，整列覆写 `overrides_json` 后广播 `Invalidate(config)` 与 `Invalidate(sessions)`（注：`PUT` 直接返回净化后的入参对象，而非完整 27 键合并视图） |
| `GET /api/v1/selection`<br>`PUT /api/v1/selection` | `get_selection`<br>`put_selection` | 读写 `server_setting(namespace='selection')` 中的 `model_id`、`assistant_id`、`session_id`（支持稀疏局部更新）；`PUT` 广播 `Invalidate(selection)` |

---

## 六、预设、显示正则、用户资料与节点背景（`assets.rs`、`sync.rs`、`node_background.rs`）

- **提示词预设（`GET/PUT/DELETE /api/v1/presets*`，`list/get/put/delete_preset`）**：
  - 读写 `presets` 与 `preset_entries`；`PUT` 自动重排重复或负数 `entry_index` 以避免联合主键冲突。
  - `DELETE` 保护 `builtin_default`、`builtin_zcode`、`builtin_memory` 三套内置预设（返回 400），其余预设通过外键级联删除条目；变更广播 `Invalidate(presets)`。
- **纯显示正则脚本（`GET/PUT/DELETE /api/v1/regex*`，`list/get/put/delete_regex_script`）**：
  - `GET` 按 `assistantId` > `groupId`（`__UNGROUPED__` 查询 `NULL`）> 全量全局顺序过滤。
  - `PUT` 通过 `fancy_regex` 校验语法并设置防 ReDoS 参数（`backtrack_limit=100,000`，`4 MiB`），传入 `ownerAssistantId` 时自动创建 `assistant-regex:{id}` 私有分组；变更广播 `Invalidate(regex)`。
- **正则分组（`GET/POST/PATCH/DELETE /api/v1/regex-groups*`，`list/create/rename/delete_regex_group`）**：
  - `GET` 仅列出全局分组并统计 `scriptCount`；`DELETE` 由外键级联删除组内全部 `regex_scripts`；变更广播 `Invalidate(regex)`。
- **用户资料与头像（`GET/PUT /api/v1/user-profile`、`GET/POST /api/v1/user-profile/avatar`）**：
  - 存储于 `server_setting(namespace='user_profile')` 与 `<data_dir>/avatars/`（兼容旧版 JSON 自动迁移）。
  - 头像上传路由限制 `10 MiB`（超限返回 413），先更新数据库再经 `canonicalize` 限域清理旧文件；下载前拦截 UNC / ADS，执行 10 MiB 有界读取与位图魔数校验；更新广播 `Invalidate(user_profile)`。
- **节点背景与双槽壁纸（`GET/PUT /api/v1/node-background`、`GET/POST/DELETE /api/v1/node-background/image/{slot}`）**：
  - 存储于 `server_setting(namespace='node_background')` 与 `<data_dir>/backgrounds/{landscape,portrait}_<ts>_<rand>.<ext>`（包含在 ZIP v3 `BACKUP_DIRS` 内，不新增 `mio.db` 表）。
  - 配置项包含 `mode`（`solid` / `gradient` / `image`）、`solidColor`（校验 `#RRGGBB` / `#RRGGBBAA`）、`gradientId`、`imageOpacity`、`showOnLockScreen` 及横竖屏双槽壁纸元数据。
  - 上传限制 `16 MiB`，校验位图魔数（仅允许 PNG / JPEG / WebP / GIF，拒绝 SVG），采用 `.tmp` 原子落盘并限域清理旧文件。
  - 下载支持 `?fallback=true|false`（默认 `true` 跨槽互补回退，响应头附带 `X-Mio-Wallpaper-Resolved-Slot`）、`ETag` / `If-None-Match` 304 与 64 KiB 流式输出；变更广播 `Invalidate(node_background)`。
