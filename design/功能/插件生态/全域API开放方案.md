# 插件宿主全域 API 开放与三档 Harness 围栏方案

> 2026-11-24 · 正式实施方案（隶属全局 #75 插件生态）。遵循产品总纲「触吾之所触，及吾之所及」与 `CLAUDE.md` §0.0④。

---

## §1 目标与拍板

- **D1 无数据红线，只设三档围栏**：取消「永不开放」的数据红线。凡用户在 Mio 中可达的业务数据与系统能力，均可经标准 `mio.*` 宿主 API 开放；引擎层仅保留 `DenyAllShutter` 禁无审计 Java 反射，保证所有访问必须经过清单声明与安装围栏。
- **D2 第三级（`HIGH_RISK`）安装强制二次确认**：改造 `feature:tools` 安装弹窗 `PluginInstallDialog`：
  - 仅含第一级（`STANDARD`）：常规展示，无风险警告，一次点「安装」即落地；
  - 含第二级（`PRIVACY`）且无第三级：弹窗显式提醒隐私读取范围，一次确认即落地；
  - 含任意第三级（`HIGH_RISK`）：点「安装」后**强制弹出二次确认框**，逐项列出所有第三级高敏/写入权限与风险说明，二次确认后才落地安装；授权完成后运行期连续执行，不反复弹窗打断。
- **D3 垂直分域、严守 300 行硬门**：不向已接近 300 行的 `PluginHostApiImpl` / `PluginHostExtendedApiImpl` 堆塞新方法；每个新增能力域独立为「`core:domain` 契约 + `core:plugin` 门控桥 + `core:runtime` 实现」，通过 `PluginHostApi` 可空属性挂载，纯 JVM 可单测。
- **D4 分四批落地（Batch A → D）**：按 IM 渠道与通用 Agent 插件的实际高频需求排序，每批独立过单测、`lineGate`、`agentBoundaryGate` 与 `:app:compileDebugKotlin`。
- **D5 高敏权限诚实交付**：对于划入第三级且经二次确认放行的凭据/调试类权限（如 `providers.read`、`mcp.read`、`debug.read`），返回完整真实字段，不做“授了权却暗中置空”的假开放。

---

## §2 现状核实

1. **已开放能力（18 项权限）**：
   - 第一级（`STANDARD`）：`http`、`ws`、`runtime`、`agent.send`
   - 第二级（`PRIVACY`）：`sessions.read`、`messages.read`、`assistants.read`、`models.read`、`memory.read`、`knowledge.read`、`presets.read`、`media.read`
   - 第三级（`HIGH_RISK`）：`sessions.write`、`messages.write`、`assistants.write`、`tools.invoke`、`memory.write`、`presets.write`
2. **安装围栏现状**：[PluginInstallDialog.kt](../../../feature/tools/src/main/java/com/mine/mio/feature/tools/PluginInstallDialog.kt) 已按三档分组着色展示权限，但 `HIGH_RISK` 点击「安装」后直接落地，**缺少二次确认围栏**。
3. **尚未暴露的内部能力面**：经扫描 `core/domain/repository` 全部 50 个接口与领域服务，缺口集中在语音（ASR/TTS）、媒体写入与视频、工作区（WorkEnv）、流程（Flow）、自动化（Automation）、技能（Skill）、会话分叉、用户配置与统计、提供商/MCP 凭据、备份清理、调试日志与设备控制。

---

## §3 实施设计

### 3.1 第三级安装强制二次确认围栏（`feature:tools`）

- 在 `PluginInstallDialog` 内部维护轻量确认态 `pendingHighRiskConfirm: Boolean`（或二段式弹窗组件，保持单文件 ≤ 200 行）：
  - 当 `highRisk.isEmpty()`：点「安装」直接触发 `onConfirm()`；
  - 当 `highRisk.isNotEmpty()`：首次点「安装」切换至第二层强警告弹窗，文案简洁直白——标题「高敏权限二次确认」，逐条列出本次申请的第三级权限（标题 + 说明），按钮为「取消」与红色「确认授权并安装」，二次点击才调用 `onConfirm()`。
- 同步核对 `PluginInstallDialog` 在「从工作环境安装」与「从文件导入 zip」两条入口复用同一组件，一处改完两处生效。

### 3.2 四批全域 API 扩展清单

#### Batch A · 围栏升级 + 语音与视频/媒体写（T11，优先落地）

| 权限键 | 围栏级别 | JS 命名空间与方法 | 对接内部端口 |
|---|---|---|---|
| *(围栏升级)* | `HIGH_RISK` | 安装弹窗二次确认 | `feature:tools` `PluginInstallDialog` |
| `voice` | `PRIVACY` | `mio.voice.profiles()` / `tts(text, { profileId?, voice? }) -> { mime, base64, sizeBytes }` / `asr(audioBase64, { mime?, profileId? }) -> { text }` | `VoiceProfilesRepository`、`TtsRepository`、`AsrRepository`、`SpeechService` |
| `media.write` | `HIGH_RISK` | `mio.media.importImage(base64, name)` / `delete(refs)` / `videoInfo(ref)` / `videoToBase64(ref)`（受上限约束） | `MediaRepository`、`VideoGeneration` 作品目录 |

#### Batch B · 工作区、流程、自动化、技能与分叉（T12）

| 权限键 | 围栏级别 | JS 命名空间与方法 | 对接内部端口 |
|---|---|---|---|
| `workenv.read` | `PRIVACY` | `mio.workenv.list()` / `listFiles(envId, path?)` / `readText(envId, path)` | `WorkEnvRepository`、`WorkEnvFileRepository` |
| `workenv.write` | `HIGH_RISK` | `mio.workenv.create(name)` / `writeText(envId, path, content)` / `deleteFile(envId, path)` | `WorkEnvRepository`、`WorkEnvFileRepository` |
| `flows.read` | `PRIVACY` | `mio.flows.list()` / `get(id)` / `executions(flowId?)` | `FlowRepository`、`FlowExecutionRepository` |
| `flows.write` | `HIGH_RISK` | `mio.flows.upsert(flow)` / `delete(id)` / `run(flowId, input?)` | `FlowRepository`、`AgentRuntime` |
| `automation.read` | `PRIVACY` | `mio.automation.list()` / `get(id)` / `runs(taskId?)` | `AutomationRepository` |
| `automation.write` | `HIGH_RISK` | `mio.automation.upsert(task)` / `delete(id)` / `trigger(taskId)` | `AutomationRepository`、`AutomationOrchestrator` |
| `skills.read` | `PRIVACY` | `mio.skills.list()` / `read(name)` | `SkillRepository` |
| `skills.write` | `HIGH_RISK` | `mio.skills.upsert(name, content)` / `delete(name)` | `SkillRepository` |
| `sessions.fork` | `HIGH_RISK` | `mio.sessions.fork(sessionId, { mode?, messageId?, title? })` | `SessionForkRepository` |

#### Batch C · 用户配置、统计、服务商与 MCP 凭据（T13）

| 权限键 | 围栏级别 | JS 命名空间与方法 | 对接内部端口 |
|---|---|---|---|
| `settings.read` | `PRIVACY` | `mio.settings.userProfile()` / `globalConfig()` / `selection()` / `theme()` | `SettingsRepository`、`ConfigRepository`、`SelectionStore` |
| `settings.write` | `HIGH_RISK` | `mio.settings.updateUserProfile(patch)` / `updateGlobalConfig(patch)` / `select({ modelId?, assistantId?, sessionId? })` | `SettingsRepository`、`ConfigRepository`、`ChatSelection` |
| `stats.read` | `PRIVACY` | `mio.stats.usage()` / `storage()` / `jobs()` | `UsageStatsRepository`、`StorageStatsRepository`、`BackgroundJobCenter` |
| `providers.read` | `HIGH_RISK` | `mio.providers.list()` / `get(id)`（含完整 Endpoint、协议与 API Key） | `ProviderRepository` |
| `providers.write` | `HIGH_RISK` | `mio.providers.upsert(provider)` / `delete(id)` / `mio.models.upsert(model)` / `delete(id)` | `ProviderRepository`、`ModelRepository` |
| `mcp.read` | `HIGH_RISK` | `mio.mcp.list()` / `get(id)`（含请求头与 OAuth 状态） | `McpServerRepository` |
| `mcp.write` | `HIGH_RISK` | `mio.mcp.upsert(server)` / `delete(id)` | `McpServerRepository` |

#### Batch D · 备份清理、调试取证与设备状态（T14）

| 权限键 | 围栏级别 | JS 命名空间与方法 | 对接内部端口 |
|---|---|---|---|
| `backup.manage` | `HIGH_RISK` | `mio.backup.summary()` / `exportToPath(path, password?)` / `inspect(path)` | `DataBackupRepository` |
| `storage.clean` | `HIGH_RISK` | `mio.storage.scanOrphans()` / `cleanOrphans(categories)` | `StorageCleanerRepository` |
| `debug.read` | `HIGH_RISK` | `mio.debug.networkLogs(limit?)` / `logcat(limit?)` | `NetworkLogRepository`、日志采集缓冲 |
| `device.control` | `HIGH_RISK` | `mio.device.permissions()` / `mobileStatus()` / `petSettings()` / `updatePetSettings(patch)` | `SystemPermissionGateway`、`MobileStatusRepository`、`PetSettingsRepository` |

### 3.3 公共文件拆分约定

为保证单 `.kt` 严格 ≤ 300 行且 `core:domain` / `core:plugin` / `core:runtime` 边界干净：
- `core:domain/tool/`：每批新建独立接口文件（如 `PluginVoiceApi.kt`、`PluginWorkspaceApi.kt`、`PluginConfigAndProviderApi.kt`、`PluginSystemApi.kt`），仅在 `PluginHostApi` 增加可空只读属性挂点（默认 `null`，不破坏既有测试替身）。
- `core:plugin/`：每批对应一个独立 `PluginXxxBridges.kt`，在 `PluginHostBridges` 与 `PluginBridges.MIO_BRIDGE_PREAMBLE` 注册一行。
- `core:runtime/`：每批对应一个独立 `PluginXxxApiImpl.kt`，在 `app/di/AgentRuntimeModule.kt` 注入对应仓库。
- 每批同步更新 `DevPresets.kt`、`design/docs/插件宿主API实现.md`、`FILETREE.md` 与 `ChangeLogs.md`。

---

## §4 验收口径

1. **三档围栏单测与人工 UI 验收**：
   - `feature:tools` 单测覆盖：纯一级插件一次安装、二级插件展示提醒一次安装、含三级权限插件点击安装后弹出二次确认框、二次取消不落地、二次确认才落地。
   - 人工 UI 验收清单在出包后交由用户确认弹窗文案与交互（遵守 `CLAUDE.md` §0.0①）。
2. **权限隔离硬门禁**：每新增一个 `mio.<domain>`，必配 `core:plugin` 单测证明「未声明权限时为 `undefined`、声明后调用正常」与 `core:runtime` 实现单测。
3. **机械门全绿**：每批完成均须通过对应模块单测、`:app:compileDebugKotlin`、`lineGate` 与 `agentBoundaryGate`。

---

## §5 风险与知情项

- **大体积二进制（音频/视频 Base64）**：Rhino 字符串驻留 JVM 堆内存，音频/视频 Base64 导出必须设硬上限（图片 ~9 MiB、音频 ~10 MiB、视频 ~16 MiB），超限明确报错，避免 OOM。
- **高敏权限明文数据**：`providers.read` / `mcp.read` / `debug.read` 均列为第三级并强制二次确认；日志层不得把插件返回值或请求头里的密钥默认打进普通日志。
- **向后兼容**：新增权限均为追加枚举项，既有已装插件（如 `telegram_bot`、`qq_bot`）零破坏、无需重装。

---

## §6 实施记录（已完工冻结）

- 2026-11-24：方案立项；同步修订 `CLAUDE.md` §0.0④、`design/claude/architecture.md` §1.2 与 `design/docs/插件宿主API实现.md` §2。
- 2026-11-24 · **Batch A（T11，`c0b210257`）**：落地 `PluginInstallDialog` 第三级强制二次确认围栏（含 Compose UI 单测）、`mio.voice`（`voice`）与 `media.write`（导入/删图与视频导出），全门禁绿。
- 2026-11-24 · **Batch B（T12，`ec5e1f398`）**：落地 `mio.workenv`、`mio.flows`、`mio.automation`、`mio.skills` 与 `mio.sessions.fork`，全门禁绿。
- 2026-11-24 · **Batch C（T13，`b12a18c12`）**：拆出独立 Koin 装配模块 `PluginRuntimeModule.kt` 守住 300 行硬门，落地 `mio.settings`、`mio.stats`、`mio.providers`（含明文 API Key）、`mio.models.upsert/delete` 与 `mio.mcp`（含请求头 JSON），全门禁绿。
- 2026-11-24 · **Batch D（T14）**：落地 `mio.backup`、`mio.storage`、`mio.debug` 与 `mio.device` 四项第三级系统 API，同步 `DevPresets.kt`、`design/docs/插件宿主API实现.md`、`FILETREE.md` 与分家台账，全套单测、`:app:compileDebugKotlin`、`lineGate` 与 `agentBoundaryGate` 全绿；本方案完工冻结。
