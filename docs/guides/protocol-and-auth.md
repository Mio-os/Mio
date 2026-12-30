# 协议、鉴权与错误码排障手册

本手册记录 Mio `/api/v1/*` HTTP + SSE 跨端协议、鉴权模型、双能力表分离与全部 8 个线协议 `ApiErrorCodes` 的自救排障卡片（机器契约唯一真源见 [docs/specs/contracts.json](../specs/contracts.json)）。

---

## 1. 跨端协议与双能力表

- **协议前缀与版本头**：所有业务接口固定前缀 `/api/v1`，请求/响应携带 `X-Mio-Protocol: 1`（`protocolVersion = 1`）。
- **双能力表严格分离**（见 [ADR-0002](../adr/0002-union-ui-and-dual-capability-tables.md)）：
  - **`nodeCapabilities`（来自目标节点 `/api/v1/info`）**：决定业务模块显隐，含 13 项 `core` 能力（`core.chat`、`workenv`、`knowledge`、`memory`、`skills`、`plugins`、`automation`、`media`、`stats`、`web_search`、`voice`、`creation`、`observability.flow`）与 6 项 `platform` 能力（`browser`、`mobile`、`device`、`workenv.proot`、`local_audio`、`sandbox`）。
  - **`shellCapabilities`（本机客户端探测）**：仅控制窗口、托盘、桌宠、流体云等宿主外壳特性。
- **SSE 热失效流（`/api/v1/events`）**：客户端订阅全量 33 项 `invalidateScopes`（`all`、`providers`、`models`、`assistants`、`sessions`、`messages`、`config`、`selection`、`workenv`、`workspace`、`knowledge`、`memory`、`presets`、`regex`、`skills`、`mcp`、`automations`、`automation_deliveries`、`plugins`、`media`、`tools`、`web_search`、`linux_env`、`net_log`、`voice`、`image_gen`、`video_gen`、`background_jobs`、`active_automations`、`user_profile`、`node_background`、`mcp_runtime`、`tool_catalog`），按 `nodeId` 隔离消费，严禁在客户端脑补乐观成功态。

## 2. 鉴权与凭据加密

- **API Bearer 令牌与 Web 会话 Cookie**：
  - 桌面 Sidecar 仅通过 `MIO_SERVER_TOKEN` 环境变量传入（沙箱子进程自动剥离）；
  - 独立 Web 托管模式首次无管理员时通过 `MIO_WEB_PASSWORD` / `MIO_SETUP_CODE` 以 **Argon2id** 初始化 `admin` 口令，支持 `MIO_TRUST_PROXY` 与 `MIO_CORS_ALLOWED_ORIGINS`（逗号分隔白名单，忽略 `*`）。
- **敏感凭据落盘**：API Key、MCP OAuth 凭据等在 `mio.db` 统一以 `enc:v1:`（AES-256-GCM）加密存储，严禁明文落盘或出现在日志中。

## 3. 全部 8 项 `ApiErrorCodes` 四段式自救排障卡片

| 错误码（`contracts.json`） | 典型原因（Why） | 修复动作（Fix） | 避坑提醒（Gotchas） | 验证方法（Verifying） |
|---|---|---|---|---|
| `UNAUTHORIZED` | Bearer 令牌缺失/过期、Cookie 失效或节点重启后 Sidecar 令牌已轮换 | 重新登录节点或在节点设置更新 `MIO_SERVER_TOKEN`；桌面 Sidecar 触发自动重连 | 严禁前端在 401 时把旧缓存标为成功；勿在 URL Query 拼明文 Token | 调 `GET /api/v1/info` 返回 `200` 且返回目标 `nodeId` |
| `FORBIDDEN` | 权限闸门拒绝、路径越出工作区围栏、未信任工作区技能或审批被拒绝 | 核对目标路径/工作区绑定与技能整包 SHA-256 信任态，按审批弹窗授权或改回工作区内路径 | 权限与路径裁决 100% 在 Rust 单源执行，严禁在客户端放宽或复制校验条件 | 重新发起受控操作并确认 `/api/v1/events` 推送最新确认态 |
| `NOT_FOUND` | 会话、助手、节点、技能、插件或调试端点（`MIO_ENABLE_TOOL_HARNESS` 未开）不存在 | 刷新对应 `invalidateScopes` 列表，确认当前 `nodeId` 与 `workspaceId` 上下文正确 | 切节点或保活页切换后易残留旧 ID 闭包；`404` 不可静默降级成空成功 | 刷新目标列表后用新返回 ID 重新请求返回 `200` |
| `BAD_REQUEST` | 请求 DTO 字段缺失、枚举非法、敌对路径字符（`\0`/越界）或非法工具参数 | 对照 [contracts.json](../specs/contracts.json) 核验字段名与线协议枚举值 | 严禁把 `Tool::effective_access` 非法参数宽容降级为只读；改字段须三端同步 | `python tools/check_docs_and_contracts.py --contracts` 退出码 `0` |
| `CONFLICT` | 乐观锁 CAS 版本冲突（如并发删改记忆/配置）、工作区重复绑定或资源锁占用 | 先拉取最新快照合并差异，再携最新版本号重试写操作 | 禁止绕过 CAS 强行覆写，否则覆盖另一端或子代理的并发修改 | 重试后返回 `200` 且两端 SSE 投影版本一致 |
| `TOO_MANY_REQUESTS` | 上游 LLM 提供商限流、节点请求突发超限或子代理并发触达 `maxConcurrentSubagentsPerParent`（`12`） | 等待退避重试窗口（`mio-llm` 自动指数退避）或收束并行子代理/自动化频次 | 勿在客户端叠加窗口事件 + SSE 重复刷接口制造请求风暴 | 观察网络日志无连续 `429`，后续请求恢复 `200` |
| `NOT_IMPLEMENTED` | 当前目标节点不具备该平台能力（如无头 Linux 节点调 Android 专属移动能力） | 先依据 `/api/v1/info` 的 `nodeCapabilities` 隐藏/禁用入口，客户端对 HTTP `501` 优雅降级 | 禁止在客户端写死 OS 判断替代 `nodeCapabilities`；`501` 不可当作崩溃弹窗 | 切至缺失该能力的节点，入口按能力表正确收敛且无报错 |
| `INTERNAL_ERROR` | 后端未预期异常、SQLite 锁冲突/IO 错误、子进程/JNI 桥接失败或流式解码故障 | 查阅服务端日志 / `net_log` / 宿主机错误栈，定位根因并补回归测试 | 严禁在前端或 Rust 吞错伪装成功，也严禁向用户透出原始内部堆栈 | 复现步骤跑通回归测试且服务端无 `500` 异常日志 |
