# Changelog

本文件按 [Keep a Changelog](https://keepachangelog.com/) 记录重要里程碑与架构变更（2026-12-15 之前历史文档与日志均完整保留于 Git 历史，随时可查）。

## [Unreleased]

### Added
- **防复发双层底座（《踩坑与同类防呆手册》+ 门禁正反例自测 + RAII 槽位守卫 + 64 工具脏入参契约）**：
  - **默认自动登记机制**：新建权威文档 [docs/guides/pitfalls.md](docs/guides/pitfalls.md)（按 6 大错因家族归档真实踩坑、同类变体、硬禁令与机械锁点），并在每次会话自动加载的 `AGENTS.md` / [CLAUDE.md](CLAUDE.md) 与 [engineering-standards.md](docs/guides/engineering-standards.md) 中立下铁律：凡发现真实 Bug/复核缺陷默认自动闭环并归档，禁止反问用户；
  - **门禁反例自测与提前预警**：新增 [tools/test_gates.py](tools/test_gates.py) 对 `pre_commit_check`、`hygiene_gate`（H1–H4）与 `schema_contract_gate` 跑正反例测试（改 `tools/*.py` 时 `pre-commit` 自动执行），首跑捕获并修掉 `H4` 跨属性误判 `flatMapLatest` 的作用域边界问题；`pre-commit` 新增生产代码超 85% 行数（`.rs > 680`、`.kt/.ts/.tsx/.css > 510`）提前黄灯提醒；
  - **编译期防泄漏与统一正整数解析原语**：新增 Rust RAII 守卫 `SubagentSlotGuard`（[subagent.rs](core-rs/crates/mio-kernel/src/subagent.rs)）与 `AutomationRunGuard`（[automation.rs](core-rs/crates/mio-kernel/src/automation.rs)），中途任何 `?` 早退自动 `Drop` 归还槽位；抽出统一 `opt_positive_usize()`（[registry.rs](core-rs/crates/mio-tools/src/registry.rs)），全仓清零 `workenv_read_file`、`workenv_glob`、`workenv_grep`、`search_tools`、`browser_read`、`web_grab`、`web_search`、`google_*` 等将可选 `0` 误夹为 `1`/`500` 的同源缺陷；
  - **全仓 64 工具「LLM 脏入参四件套」契约测试**：新增 [tool_dirty_args_contract.rs](core-rs/crates/mio-kernel/tests/tool_dirty_args_contract.rs) 对 `AgentKernel` 注册表全部 64 件内置工具自动化轰炸（Schema 合法性、空 `{}`、全可选字段显式 `null`、可选正整数 `0` 与未知幻觉字段拒收），首跑即捕获并修复 `search_tools` 空 `query` 违规放行与随机污染揭示集缺陷，并同步重编 Release 16KB 对齐 Android `libmio_ffi.so`。
- **永久《标准开发与质量工程手册》与全套大厂级物理防呆约束体系**：
  - **永久标准手册与自动路由**：新增权威手册 [docs/guides/engineering-standards.md](docs/guides/engineering-standards.md)（登记进 `docs/INDEX.json`、`docs/README.md` 与每次会话自动加载的 `CLAUDE.md`），固化 Poka-Yoke 防呆原则、跨端改动 SOP、测试金字塔、Bug 闭环飞轮与发包纪律；
  - **本地 Git `pre-commit` 物理卡口与防旧包硬拦截**：落地 [tools/git-hooks/pre-commit](tools/git-hooks/pre-commit) + [tools/pre_commit_check.py](tools/pre_commit_check.py)（绑定 `core.hooksPath`），每次提交自动秒级跑 `docGate`/`contractGate`/`hygieneGate`、暂存文件行数红线、敏感目录拦截与桌面 18 项门禁；升级 [build-portable.ps1](desktop/scripts/build-portable.ps1) 与 [build-android-so.ps1](core-rs/scripts/build-android-so.ps1)，拒绝静默打入过期旧二进制、自动写入 `build-stamp.json` 并硬拦截 16KB ELF 对齐退化；
  - **字段级 DTO + 列级 SQLite 黄金契约**：新增 [docs/specs/sqlite_columns_golden.json](docs/specs/sqlite_columns_golden.json) 与 [tools/schema_contract_gate.py](tools/schema_contract_gate.py)，将 `contractGate` 升级至 7 大核心 DTO 共 99 字段三端对账 + 3 库 26 表 238 列（列名/类型/`NOT NULL`/主键）Room `1.json` ↔ Rust DDL 真 SQLite 校验；
  - **类型级防呆与 `ViewModel` 防死等护栏**：`browser_session` / `agent_run` / `workenv_shell` 入参全部改为编译期强类型反序列化（彻底杜绝假参数），`hygieneGate` 新增 `H4` 拦住 Android `ViewModel` 裸 `combine` 拖死骨架屏，并补齐 `RegexViewModel` / `ProviderViewModel` 流异常兜底；
  - **属性模糊测试（PBT）+ 黄金快照 + 零 Mock 业务真链测试**：新增 1,400 轮固定种子 PBT（脏配置 `null` 归一化、路径防穿越围栏、Spill UTF-8/LRU、历史旧图逐出）、实时 `PRAGMA table_info` 黄金快照测试、父会话 `FULL` 权限派发子代理真实写文件零死锁 E2E，以及 [DualCoreSqlitePingPongTest.kt](core/database/src/jvmTest/kotlin/com/mine/mio/core/database/DualCoreSqlitePingPongTest.kt)（真 Rust ↔ 真 Kotlin Room 双向读写同一份 `mio.db` 互认测试）。
- **防细节回归工程护栏体系（单源契约 + 反静默吞错卫生门禁 + 零 Mock 跨端真载荷互测）**：
  - **扩展 `contractGate`**：在 [docs/specs/contracts.json](docs/specs/contracts.json) 新增 `agentLimits`（13 项跨 Rust/Kotlin/Desktop 单源限值常量）与 `sqliteTables`（`mio.db` 19 表、`knowledge.db` 4 表、`memory.db` 3 表 Rust DDL ↔ Kotlin Room `@Entity` 逐表对账）；
  - **新增 `hygieneGate`（`tools/hygiene_gate.py` + Gradle `hygieneGate` + 桌面端第 18 项 `silentCatchLeaks`）**：机械封杀 Kotlin 无 `.onFailure` 的 `runCatching.onSuccess` 吞错、空 `catch` 块、桌面 `api/`/`store/` 裸空 `catch` 及 Rust 核心 crate `.stderr(Stdio::null())`，并当场清零扫出的 13 处隐患（含补齐 `mio-tools/src/mcp.rs` MCP Stdio 4 KiB 尾部 `stderr` 诊断与 `RegexDialogs`/`LocalTools*ViewModel`/`SelectionWriter` 失败日志）；
  - **落地真实跨语言线协议契约互测**：修复桌面端 `sidecarHarness.ts` 优先选用最新编译的 `mio-server-rs` 避免测过期包，新增 Kotlin [RustServerWireContractTest.kt](core/remote/src/test/java/com/mine/mio/core/remote/RustServerWireContractTest.kt) 与桌面端 [sidecarWireContract.test.ts](desktop/tests/sidecarWireContract.test.ts) 直连真实最新 Rust 服务端验真 22+ 生产接口、空库改全局配置、显式 JSON `null` 解绑与标准错误信封，首跑即捕获并修复 `mio-db/src/sessions_db.rs` `get_global_config` 遗留的 `50`→`55` 与缺默认沙箱三字段漂移，并同步重编 Release 16KB `libmio_ffi.so`。
- **Agent 运行限制连根重构与 400K 三层上下文漏斗（双核共守，[docs/specs/agent-limits.md](docs/specs/agent-limits.md)）**：
  - **拔除一切非物理硬锁**：Rust 与 JVM 主循环、子代理 `agent_run` 及长期目标 `Goal.max_turns` 默认均取消硬步数/轮数上限（`None`/`0`），并在显式传可选上限撞线时撤掉工具执行纯文字**软着陆**，不再粗暴中断；
  - **统一三层上下文漏斗（400K 防腐软顶）**：
    - **L1 唯一入场外置膜**：双核统一 `32,000` 字符外置阈值与 `8,000` 头 + `16,000` 尾（含错误输出），Rust 独立出 `tool_spills.rs` 补齐 `32 份/会话 + 32 MiB 全局` 磁盘 LRU 清理；
    - **L2 KV-Cache 友好批量遮蔽**：预压缩默认阈值双核与桌面端统一至 `55%`（基于有效窗口 `min(model_window, 400_000)`），移除步内逐微步裁剪改为跨线后一次性批量观察遮蔽；项目规范注入上限提升至 `48 KiB`；
    - **L3 有效窗口触顶摘要**：统一 `120s` 摘要超时、`256` 条单片与 `100` 压缩比，Rust 新增每会话连续失败 3 次压缩熔断器，双核新增历史旧图窗口逐出（仅留当前轮 + 最近 6 张历史图片）；
  - **活性超时与工具截断对齐**：LLM 统一 `180s` 首字节/`180s` 流空闲、`5` 次重试与 Claude `16,384` 兜底 `max_tokens`；Shell 前台默认 `30s`（可调 `1..300s`）超时无缝转后台与 `4 MiB` 日志环；MCP 普通调用 `120s`/长任务 `300s`；统一文件读写/补丁 `2 MiB`、分页 `400` 行/单行 `4,000` 字、Grep `16 MiB`/单行 `500` 字、`web_grab` `24,000` 字与 `10 MiB` 流式下载上限、`browser_eval` `16,000` 字、`browser_wait` `15s` 与最多 `12` 标签页；
  - **物理安全底座全量闭环**：双核对齐子代理最大深度 `3` 层 / 每父会话 `12` 并发与 `Lagged` 快照防死等；自动化同任务单飞互斥 / 全局 `4` 并发 / `200` 条历史留存；`SessionInbox` 上限 `64` 条；后台进程并发上限 `16/会话、32/全局`；双核常驻（Pinned）记忆总注入预算 `48 KiB` 含 `memory_read` 溢出索引；插件 HTTP `base64` 二进制 `10 MiB` 上限；Windows 前后台截屏统一留存 `16` 张；JSONL 轮转最多留 `5` 段；工作区 `.mio/hooks.json` 超时上限 `120s` 且超时立刻强杀进程再按 `onError` 裁决；重编 16KB ELF 对齐 Release 版 Android `libmio_ffi.so`。
- **Android 单进程默认主进程 Rust 与全量私有层收口**：
  - **单进程架构收口**：Android 默认切至主进程直嵌 Rust（`libmio_ffi.so`，16KB ELF 对齐），平时监听 `127.0.0.1:0`，开启「允许局域网连接」时同进程热切 `0.0.0.0:<port>` 并协同 `MioDaemonService` 前台保活；下线旧 `:mio_server` 独立进程（移除 `MioServerProcessService` / `AndroidServerNodeAssembly`），补齐 `MioApp.onTrimMemory` 缓存与空闲 WebView 回收及虚拟副屏重启防泄漏释放；
  - **DI 泄漏与后台守卫全收口**：全部 19 处 UI/导航 Koin 仓库直漏收口走 `MioApi`，守护后台广播接收器与 `JobService` 在 Rust 模式下严禁冷醒 JVM Room 争锁；
  - **浏览器桥与视觉回灌闭环**：修复 Android WebView 浏览器桥 6 处契约缺陷（`"ready"` 状态、`snapshot` 正文提取、真实 `tabId`、`handoff`、截图参数/扩展名、`cookies`），并打通 `ToolResult.model_images`（`device_screenshot` / `browser_screenshot` / MCP 图像）自动回灌模型上下文；
  - **备份与加密互通**：支持 Android 分离 `files/` + `databases/` 双向 ZIP v3 导入导出与并发快照无冲突，统一图像/视频配置走共享 Android Keystore `enc:v1:` 加密并水合 JVM `ComfyWorkflowStore`；
  - **全协议语音与手机端原生能力桥接**：Rust 完整实现 11 种 TTS 协议（含 MiMo/Gemini/OpenAI 真流式 PCM）与 6 种 ASR 协议、手机端 `device_read_notifications` / `device_read_toast` / `device_adb_shell` 与 `via_adb`，并经 JNI 桥接 `AndroidMediaCodec`（EXIF 纠偏/缩放/HEIC 转码与 MP4 探测）、`WebGrabEngine`、`GoogleLensUploader` 与 `AlarmManager` 穿透 Doze 唤醒；
  - **实时 `proot_ready`、特权文件桥、QuickJS Polyfill 与启动自维护**：容器装卸后 `/api/v1/info` 与 `sandboxReady` 实时刷新免重启；接通 Android 跨 UID 特权文件桥与默认执行轨（严格沙箱下 Fail-Closed 禁止绕过）；QuickJS 补齐 `atob`/`btoa`/`TextEncoder`/`TextDecoder`/`URL`/`URLSearchParams` 与 `mio.{backup,storage,debug,device}` / `mio.stats.storage` 系统桥；内核启动自动清扫孤儿上传附件并续跑未完成视频/ComfyUI 队列。

### Fixed
- **Android + Desktop 双端全面适配单轨时间线、搜索协议与近期核心变更（P0–P2 全收口）**：
  - **单轨时间线、开场白切换器与中段重试确认**：双端纯开场白仅显示 `< 1/N >` 切换器并彻底隐藏「重新生成」，发出首条用户消息瞬间收口切换器并锁死；中段消息点「重新生成」双端均弹危险确认框（提示永久清空后续对话，推荐先用「创建分支」），确认后乐观截断下游并归零 `newerCount` / 清理磁盘 SWR 镜像，服务端拒收（`runId=null` / `ok=false`）原子回滚杜绝桌面端无限转圈；`RemoteMessageRepository` 补齐 `hasUserMessage()` 与 `resetFrom()` 显式契约；
  - **原生搜索 `web_search` 双核协议统一 + SSE 心跳与 `doom_loop_tripped` 终态修复**：Rust `stream_applier.rs` 规范化输出 `channel`/`used`/`running`/`citations`，Kotlin `NativeSearchReport` 与桌面 `WebSearchReportCard` 双格式兼容彻底消除 Android 反序列化崩坏与桌面空白卡；修复桌面 `httpTransport.ts` 心跳帧重置 `Last-Event-ID` 缺陷；双端聊天横幅、Trace 视图、桌宠与回补通知统一中文展示 `doom_loop_tripped` 熔断终态；
  - **能力/安全门控、162K 上下文软顶与死代码清理**：Android `PluginInstallDialog` 与桌面 `pluginAdapter` 同步覆盖 `STDIO` MCP / 未声明钩子三级二次确认；Android `ContextRing` 与桌面 `SessionStatsView` 统一按 `min(模型窗口, 162K)` 计算并补全提示与 L2 预压缩回显；补齐 `AutomationKind::System` 双端只读保护、`FULL` 权限文案、Android 本机 JVM/Rust `hasCapability("sandbox")` 精确判定、Android 摘要「恢复原文（`unfoldSummary`）」、`file_paths.xml` `nodes/` 路径、桌面精简审批卡、`read_tool_output → session` 分组归位及 `:mio_server` 历史残留清零；
  - **跨引擎 `ApiKeyCipher` 主密钥库双向互通根治**：修复桌面/服务端 JVM（`no-backup/keys/provider-api.key`）与 Rust（`no-backup/api_key.key` / Windows DPAPI `no-backup/master.key.dpapi`）主密钥路径不互通导致的跨引擎解密空串问题，Rust `cipher.rs` 优先兼容读取 `keys/provider-api.key`，JVM `LocalSecretKeyVault` + `DesktopNodeAssembly` 兼容读取 `api_key.key` 与 Windows DPAPI `master.key.dpapi`，并同步在 `RustKotlinCrossEngineDbTest` 锁死 `Provider.apiKey` 与 `tool_settings` 双向校验。
- **Android 命令/工具权限弹窗视觉割裂与信息过载根治（底座 + Rust 摘要 + 卫生门禁 `H7`）**：
  - **消除弹窗内坑视觉黑洞**：在 `client:designsystem` 新增统一内嵌面容器 `AppDialogInsetSurface`（`surfaceContainer` + 柔和 `outlineVariant` 细描边），替换 `ShellApprovalDialog` 中直接嵌套进 `AppDialogSurface` 的深黑 `surfaceContainerLowest` 及 `BackgroundCheckpointsDialog` 散写内嵌卡片，并在 `hygieneGate` 新增 `H7` 机械拦截 `feature/**/*Dialog*.kt` 使用 `surfaceContainerLowest`（附正反例自测）；
  - **收紧弹窗信息密度与渐进展开**：Rust 侧新增 `mio-tools/src/approval_format.rs` 收口全部本地/插件/MCP/`code_exec` 审批摘要（替代无限长原始 JSON 转储），且仅对 `AlwaysAsk`/删除/特权/破坏性命令下发 `risk_warning`；Android `ShellApprovalDialog` 按工具类型展示语义标题、1 行精简副标、默认最多 3 行命令预览与「展开完整内容 / 收起」渐进切换，并补齐 `ShellApprovalDialogTest` 单测与 Compose 回归（同时对旧版内核响应做前端摘要与样板警告清洗兜底）。
- **复核缺陷 5 项全闭环与物理门禁再收紧**：
  - **双核软着陆协议与步骤对齐**：Rust 与 JVM 全部 4 套 LLM 协议（Claude / OpenAI Chat / OpenAI Responses / Gemini）软着陆时保留 `tools` 列表不变，改由协议级 `tool_choice: none`（`{"type":"none"}` / `"none"` / `toolConfig.functionCallingConfig.mode = "NONE"`）禁调工具，避免破坏 KV-Cache 及 Claude 历史含 `tool_use` 时 400 拒收，并统一双核软着陆返回 `steps = limit`；
  - **全仓 `tail_chars=0` 越界夹断修复**：修复 Rust（`tool_spills.rs` / `job_goal_tools.rs` / `process.rs` / `shell_tools.rs`）与 JVM（`ToolOutputSpillStore.kt` / `JobControlTools.kt`）将 `tail_chars=0` 误夹为 `1` 仅返末尾 1 字符的缺陷并补回归单测；
  - **工具强类型入参防误伤显式 `null` 且真拦未知参数**：`workenv_shell` / `browser_session` / `agent_run` 结构体启用 `#[serde(deny_unknown_fields)]`、可选字段改为 `Option<T>` 宽容显式 JSON `null`，遇未知字段时返回带合法参数清单的可执行报错；
  - **门禁缝隙收严与构建缓存止脏**：`pre-commit` 与 `.gitignore` 封禁 `*.tsbuildinfo` 并解除 `desktop/tsconfig.tsbuildinfo` 追踪；`hygieneGate[H3]` 扩扫 `core-rs/platforms/`（同步改为捕获 `cdp_guard.rs` PowerShell 探测 `stderr`）；`hygieneGate[H4]` 升级为逐 `combine(...)` 块校验每条 Repository 流；
  - **子代理失败槽位回滚与贴线大文件拆分**：修复 `dispatch_subagent` 提交失败时的并发槽位/Worktree 泄漏并补单测；拆出 `kernel_subagent_ops.rs` 与 `automation_schedule.rs`（`kernel_ops.rs` 797→482 行、`automation.rs` 798→477 行），并同步重编 Release 16KB 对齐 Android `libmio_ffi.so`。
- **全仓四路深度审计缺陷清零（批次 A1 / A2 / B1 / B2 / B3+C）**：
  - **Rust 核心与安全加固（A1）**：修复 Android JNI `BridgeEnvelope` `JsonNull` 反序列化、`ProcessManager::attach_spawned` 竞态、技能路径穿越、特权文件桥防空字节/删根/超 2MB 防护、`code_exec` 会话白名单与 `ToolRevealRegistry` 围栏、纯聊天插件工具泄漏、插件子代理审批/沙箱绕过、密钥脱敏、Tier-3 `agent.hooks` 强拦截、`MediaStore` 路径归一化、`web_auth` 真实对端 IP 限流与 `logout?all=true` 鉴权、在线备份恢复原子落盘及 `mio-db` 主密钥落盘失败保护；
  - **Android 与桌面端 P0 崩溃清零（A2）**：清零残留 Koin 直漏（`RepositoryAndroidModule` / `AgentRuntimeModule` / `MioApp`）、修复 `stream-pcm` 偶字节对齐、`VideoTaskCard` 异步下载、`MobileBridge` 主线程剪贴板、远端节点防误重启、`202 VOICE_UNCONFIRMED` 双端显式提示与 SSE `seq` 归零、桌面 `BackgroundJobCard` React #31、Gemini TTS 载体类型、`PluginUiPanel` 资源内联与 `window.mioApp.invoke`、Tauri `sidecar_start` 互斥锁与 `Drop` 回收；
  - **官方插件与 Rust 核全量闭环（B1）**：新增 `plugin_host_domain.rs` 补齐 14 项 `mio.*` 领域桥，全面对齐 `qq_bot` / `telegram_bot` / `parallel_review` 契约，修复回合中 `steer` 切段去重、`DoomLoopTripped`、目标广播、自动压缩取消信号、`supports_image_input` 与多协议 LLM / 知识库 / 创作库 / 语音长尾缺陷；
  - **多平台沙箱、`mio-ffi` 与 Android 插头加固（B2）**：落地 Windows 按工作区独立 AppContainer SID 与严格 Job Object、Linux `bwrap` 缺目录跳过与 Landlock 断网 Fail-Closed、桌面 CDP `about:blank` + `Page.navigate` 与进程树回收、`mio-ffi` 4 线程/插件停机/`ConnectInfo`/`catch_unwind`、新增 `/api/v1/automations/tick` 供 Android Doze 唤醒即时触发、Android PRoot 断网空绑 `resolv.conf` 与 `RootfsDoctor` 校验、`BackendRouter` `/api/v1/info` 动态刷新、Android 14+ 截屏热缩放与特权冷启同步；
  - **桌面端交互闭环与长尾清理（B3+C）**：修复 `resetSessionConfig` 与记忆拒绝/冲突报错、Union UI `creation`/`voice` 能力门控、SSE 切节点 `epoch` 防竞态与重连保活当前会话、`GET /runs` 子代理运行态补全、WebAudio 真流式 PCM TTS 播放、`file://` 图片与文档/视频附件点击预览、Tauri 退出保护与桌宠悬浮窗就绪握手、桌宠绑定按 `nodeId` 物理隔离、`Escape` 仅限聊天无弹窗态、多选+自定义合并提交与抓包自动拉取请求体导出。
- **桌面端工作环境对齐 ADR-0003 与跨端 Linux 容器管理**：
  - `WorkEnvSection` 彻底移除已废弃的「全局共享容器 / 宿主机原生终端」死开关，改按节点 `WorkEnvCapability.supportsContainer` 动态展示宿主机能力档案或完整 Linux 容器状态；
  - `MioBackendClient` 补齐 6 个 `/api/v1/linux-env*` 客户端方法并新增内联容器管理面板（`WorkEnvContainerPanel`），桌面端连接手机节点时可直接查看镜像/路径/实时进度并就地安装、重装或卸载 PRoot 容器；
  - `WorkEnvFilesPanel` 订阅 `workenv`/`linux_env` SSE 刷新，未安装容器收到 404 时静默落「暂无」空态并收起文件写入口。
- **Rust 核 WorkEnv 全量对齐（4 项差距闭环）**：
  - 容器节点 `WorkEnvStore` 文件视图（列表/读取/统计/导出 ZIP）经 `LinuxEnvBackend::container_rootfs_dir` 严格指向已安装容器的 `envs/<id>/rootfs/`（未安装返 404/0 统计，绝不回落空 `files/`），并全线改用 `symlink_metadata` 防软链越界与目录环；
  - `runner/mod.rs` 目录优先级改回 `Workspace` 永远优先于 `WorkEnv`，彻底移除 `runner/ports.rs` 中误杀 `workenv_shell` 的废弃 `nativeShell=false` 拦截；
  - 新增 `HostFsBackend` 平台插槽与 Android JNI 桥，对齐手机默认工作目录（授权后 `/storage/emulated/0/Mio`）及 `/api/v1/workenvs/fs/*` 手机存储/Shizuku/Root 目录根；
  - 拆分 `shell_tools.rs` 补齐 Android `adb`（Shizuku）/ `root`（su）特权执行轨（严格沙箱下禁止特权轨绕过），并在 `target="container"` 未绑 `workenvId` 时明确报错防串容器。

### Changed
- **项目管理与文档体系重置**：全面退役旧 `design/` 目录（历史档案保留于 Git），按行业通用 Monorepo 标准建立根目录 `docs/`（`architecture/`、`specs/`、`adr/`、`guides/`、`plans/`）、`ARCHITECTURE.md`、`CHANGELOG.md` 与 `examples/plugins/`，并将 `AGENTS.md` / `CLAUDE.md` 收口为精简总入口。
- **新增文档与跨端契约机器门禁**：落地 `tools/check_docs_and_contracts.py` 与 Gradle `docGate` / `contractGate`，机械校验权威文档结构、源码锚点零断链及 Rust / JVM / Desktop 三方能力词典与 SSE 作用域逐字一致。
- **确立核心 ADR 基线**：从当前真实源码从零起草 `ADR-0001` 至 `ADR-0006`，明确双核同协议、三端 UI 全能力共集、工作区/工作环境解耦与 OS 沙箱、单轨时间线与 SSE Delta、多节点四层隔离、开放插件 1.0.0 与 SEP-2640 技能标准。
