> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：系统探测与全局 SSE、Web 锁屏鉴权、服务商/模型/助手、全局配置/选中态、预设/正则与用户资料共 **45 个 HTTP/SSE 端点**的端到端逻辑与边界隐患

# 核心配置、鉴权、服务商、助手与资产 API（45 端点）

本篇覆盖 `lib.rs`（3）、`web_auth.rs`（4）、`routes/core.rs`（20）、`routes/assets.rs`（12）与 `routes/sync.rs` 关联 6 个端点（`/providers/{remote-models,test-connection}` + `/user-profile*`），完整拆解每条路由背后的加密、校验、级联删除、抓包观测与已知边界隐患。

核心源码：[lib.rs](../../core-rs/crates/mio-server/src/lib.rs) · [auth.rs](../../core-rs/crates/mio-server/src/auth.rs) · [web_auth.rs](../../core-rs/crates/mio-server/src/web_auth.rs) · [event_bus.rs](../../core-rs/crates/mio-server/src/event_bus.rs) · [core.rs](../../core-rs/crates/mio-server/src/routes/core.rs) · [assets.rs](../../core-rs/crates/mio-server/src/routes/assets.rs) · [sync.rs](../../core-rs/crates/mio-server/src/routes/sync.rs)

---

## 一、全局中间件与三通道鉴权链（`lib.rs` + `auth.rs`）

1. **CORS 窄白名单**：放行 `tauri://localhost`、本机回环、`tauri.localhost`、与请求 `Host` 同源（HTTPS 反代下拒绝 `http://` 降级）及 `MIO_CORS_ALLOWED_ORIGINS`（自动剥离 `*`），**不开启 `allow_credentials`** 防跨域携带 Cookie。
2. **三通道放行判定（`bearer_auth_middleware`）**：
   - 公开免密：`GET /api/v1/health` 与 `/api/v1/auth/*`；
   - **HMAC 签名媒体直链**：`GET /api/v1/media/content?ref=...&sig={exp}.{hmac}` 校验过期与常量时间 HMAC-SHA256（优先 `--token`，仅有 `--web-password` 时用进程级 32B 随机 `media_ephemeral_secret` 绝不空密钥放行）；
   - **Bearer / Cookie 双凭证**：Bearer 字节切片匹配 `"Bearer "` + SHA-256 恒定时间比对消除长度侧信道；Cookie 解析 `mio_session` 查纯内存会话表。
3. **统一响应包装**：全局 `DefaultBodyLimit(64 MiB)`（头像/备份路由级覆写）、`normalize_extractor_error_middleware` 把 Axum 文本错误转 JSON `ApiError`、附加 `X-Mio-Protocol: 1`。

---

## 二、系统基础、能力发现与全局 SSE 总线（`lib.rs` 3 端点）

| 方法与路径 | Handler | 端到端执行逻辑与下游覆盖 |
|---|---|---|
| `GET /api/v1/health` | `health_handler` | 免鉴权，零 DB/IO 返回 `{ ok: true, protocolVersion: 1 }` |
| `GET /api/v1/info` | `info_handler` | 严格只返回 `nodeCapabilities`（不混 `shellCapabilities`）：合并 **13 项常驻公共能力** + **`PlatformAdapters::resolved_capabilities()` 实时探测**（`browser`、`device`、`mobile`、`sandbox`、`workenv.proot` 装好即生效免重启）+ `sandboxBackend`/`sandboxReady` |
| `GET /api/v1/events` | `events_handler` | 支持 `Last-Event-ID`（优先）或 `?afterSeq=`。**线性一致订阅**：在同一互斥锁内同时订阅 1024 槽热通道与读取 1024 槽环形历史——若服务端重启（`last > latest`）或超出历史窗（`last + 1 < oldest`）则合成 `Invalidate("all")` 驱动全量重拉；慢消费者 `Lagged` 时自动 `subscribe_resync` + `Invalidate("all")`；每 **15s** 发应用心跳（**不设 SSE `id:`** 防覆盖浏览器 `Last-Event-ID`）+ 30s 注释保活 |

---

## 三、Web 独立锁屏鉴权（`web_auth.rs` 4 端点，纯内存会话重启清空）

| 方法与路径 | Handler | 端到端执行逻辑、限流防线与已知 Bug |
|---|---|---|
| `GET /api/v1/auth/status` | `auth_status_handler` | `Cache-Control: no-store`；返回登录态与节点资料（`--hide-lock-profile` 强制返回 `"Mio"` 且隐藏头像；否则校验磁盘头像有效且 ≤10 MiB） |
| `GET /api/v1/auth/lock-avatar` | `auth_lock_avatar_handler` | 经 `UserProfileStore::read_avatar_bytes`（拦截 UNC/ADS/`avatars/` 越界 + 10 MiB 上限）+ 严格位图魔数白名单（PNG/JPEG/GIF/WebP；SVG/HTML 一律降级 `application/octet-stream` + `attachment` + `CSP: default-src 'none'; sandbox`） |
| `POST /api/v1/auth/unlock` | `auth_unlock_handler` | ① 来源 IP 解析（仅 `MIO_TRUST_PROXY` 为真时取最右侧 XFF/X-Real-IP，经 `parse_env_bool` 忽略大小写识别 `1/true/yes/on`）；② **指数退避防爆破**：连错 5 次锁定 `60s → 120s → 240s → 480s → 900s`（返 HTTP 429 `RATE_LIMITED` + `retryAfterSeconds`），满 1024 项优先淘汰未锁项；③ 口令校验同时接受 `--web-password` 与 `--token`（恒定时间）；④ 签发 `HttpOnly; SameSite=Lax` Cookie（`remember=true` 7 天，否则 12h 会话 Cookie；单客户端上限 **16**、全局上限 **256**，超限淘汰最老/最多户防洪水） |
| `POST /api/v1/auth/logout` | `auth_logout_handler` | `?all=true` 需先鉴权再清空全部内存会话；否则仅删当前 `mio_session` 并下发 `Max-Age=0`。<br>**【已确认 Bug】**：后端 `Query<LogoutQuery { all: bool }>` 仅认 `true`/`false`，而 Desktop [webAuth.ts:118](../../desktop/src/api/webAuth.ts#L118) 发 `?all=1`，导致「登出所有设备」必报 **HTTP 400** |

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

## 六、预设、纯显示正则与用户资料（`assets.rs` 12 端点 + `sync.rs` 4 端点）

| 方法与路径 | Handler | 端到端执行逻辑与安全防线 |
|---|---|---|
| `GET/PUT/DELETE /api/v1/presets*` (4 端点) | `list/get/put/delete_preset` | 读写 `presets` + `preset_entries`；`PUT` 自动重排重复/负数 `entry_index` 防联合主键冲突；`DELETE` 保护 3 套内置预设（`builtin_default`/`builtin_zcode`/`builtin_memory`）拒删（400），外键级联删条目；写删广 `Invalidate(presets)` |
| `GET/PUT/DELETE /api/v1/regex*` (4 端点) | `list/get/put/delete_regex_script` | `GET` 按 `assistantId` > `groupId`（`__UNGROUPED__` 查 `NULL`）> 全量全局过滤；`PUT` 经 `fancy_regex` 编译校验语法并配置防 ReDoS（`backtrack_limit=100,000`, `4 MiB`），有 `ownerAssistantId` 时自动创建 `assistant-regex:{id}` 私有分组；写删广 `Invalidate(regex)` |
| `GET/POST/PATCH/DELETE /api/v1/regex-groups*` (4 端点) | `list/create/rename/delete_regex_group` | `GET` 仅列全局分组并统计 `scriptCount`；`DELETE` 外键级联清空组内全部 `regex_scripts`；写删广 `Invalidate(regex)` |
| `GET/PUT /api/v1/user-profile`<br>`GET/POST /api/v1/user-profile/avatar` | `get/update_user_profile`<br>`get/upload_user_avatar` | 持久化于 `server_setting(namespace='user_profile')` + `<data_dir>/avatars/`（兼容历史 JSON 迁移）。上传路由独立限 `10 MiB`（超限返 413），先写库再 `canonicalize` 严格限域删除旧头像防误删；下载先拦 UNC/ADS + 10 MiB 有界读 + 严格位图魔数校验；更新发 `Invalidate(user_profile)` |
