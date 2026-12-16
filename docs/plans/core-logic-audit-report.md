# Mio 公共无头逻辑层：双核深度对比、踩坑复核与行业标准审计报告

> **性质**：深度研究与架构审计报告（归档于临时区 `docs/plans/`，不作为现态权威源；精简权威现态文档已同步沉淀至 [docs/architecture/](../README.md) 全部 12 篇文档）
> **审计日期**：2026-12-16 · **审计范围**：JVM `core/*`（24 模块 / 962 生产文件 / 113,418 行）× Rust `core-rs/crates/*`（12 crates / 194 生产文件 / 84,666 行）· **代码变更**：0 行（纯只读深度调研 + 文档同步）

---

## 0. 执行摘要与覆盖率交账

### 0.1 全仓覆盖率与总评分卡

本次按**功能域（而非代码目录）**将公共无头逻辑层拆为 **11 个正交域**，双核全量实读源码（含关键平台插头边界与契约测试），并结合 **90+ 轮实时联网检索**（覆盖开放协议、主流开源标杆及 NeurIPS/ICML/COLM/SIGIR/NDSS/arXiv 论文）逐项评分：

| 域 | 功能域与权威文档 | 实读核心文件 | `[BUG/RISK]` | 双核一致性 | 行业对标总评 |
|---|---|---:|---:|---|---|
| **D1** | [Agent 循环与 Harness](../architecture/agent-loop-and-harness.md) | 79（Rust 28 / JVM 51） | 13 | ⚠️ 漂移大 | ⚖️ 软着陆与 Rust 震荡检测领先，但 Rust 缺并行工具批/超时/恢复链 |
| **D2** | [权限、审批与零信任安全](../architecture/permissions-and-safety.md) | 93（Rust 40 / JVM 53） | 22 | ❌ 高危缺口 | ❌ `.mio/hooks.json` SHA-256 领先，但 Rust `shell:{first_word}` 与双核零 SSRF 防护属 P0 漏洞 |
| **D3** | [工具管线与内置工具生态](../architecture/tools-pipeline-and-builtins.md) | 113（Rust 35 / JVM 78） | 13 | ⚠️ 漂移大 | ✅ 25 组默认关+渐进揭示+L1 尾保+`code_exec` 架构领先，但落地违背脏入参/准入闸门 |
| **D4** | [工作区、工作环境与 OS 沙箱](../architecture/workspace-and-workenv.md) | 101（Rust 36 / JVM 65） | 13 | ❌ 严重分裂 | ⚖️ Workspace/WorkEnv 解耦与 Shadow-Git 优秀；Android PRoot 断网与 Win Low-IL 存在逃逸；JVM 未接线沙箱 |
| **D5** | [LLM 协议、多模态与语音](../architecture/llm-and-multimodal.md) | 121（Rust 33 / JVM 88） | 16 | ⚠️ 创作/检索落差大 | ✅ 四大协议+无状态 Responses+软着陆优秀；Rust ComfyUI/视频/联网解析落后，滑窗 6 图伤 KV-Cache |
| **D6** | [提示词、宏正则与上下文漏斗](../architecture/prompt-and-context-engine.md) | 98（Rust 21 / JVM 77） | 15 | ❌ L2 语义反向 | ⚖️ 漏斗思路先进但 400K 软顶偏高 2–3×；JVM 55% 实为调 LLM 摘要；Rust L2 预算重算有逻辑虫 |
| **D7** | [会话模型、SSE 与可观测性](../architecture/session-timeline-and-events.md) | 70（Rust 30 / JVM 40） | 19 | ❌ 跨核崩盘点 | ✅ SSE+`PartPatch`+Blob 外置先进；缺 OTel `gen_ai.*`；`mcp_app`/`hook` 与 `DOOM_LOOP_TRIPPED` 互读崩溃 |
| **D8** | [子代理、目标与自动化调度](../architecture/subagents-and-automation.md) | 73（Rust 18 / JVM 55） | 13 | ⚠️ 漂移大 | ⚖️ Worktree+RAII 先进，但 `Goal.max_turns=0` 无预算保护违背行业护栏，Rust `cancel_on_job_id` 永失效 |
| **D9** | [知识库（RAG）与长期记忆](../architecture/knowledge-and-memory.md) | 60+（Rust 15 / JVM 45+） | 13 | ⚠️ 提取机制分裂 | ✅ FTS5+流式 Top-K+RRF+SHA-256 乐观锁领先；字符分块有 4× 中英偏斜；Rust 自动提取器严重退化 |
| **D10** | [插件、技能与 MCP 扩展](../architecture/plugins-and-skills.md) | 94（Rust 36 / JVM 58） | 12 | ❌ 生态脑裂 | ✅ Agent Plugins 1.0.0+SEP-2640 领先；JVM 仍卡旧 `manifest.json`；进程内 QuickJS & Node `--permission` 非安全边界 |
| **D11** | [存储基线、备份与多节点隔离](../architecture/storage-and-multi-node.md) | 94（Rust 23 / JVM 71） | 9 | ❌ 备份双向不互通 | ✅ 3 库 Room v1 字节互通+L0–L3 优秀；ZIP v3 跨核双向失败+Rust Android `temp_dir` 崩溃+缺 Zip-Bomb 校验 |

### 0.2 全仓 Top 15 P0 必立刻止血清单（大白话速览）

| 优先级 | 域 | 问题（大白话） | 精确源码坐标 | 后果 |
|---|---|---|---|---|
| **P0-1** | D2 | **Rust Shell 记住前缀仅取首词 `shell:{first_word}`** | `core-rs/crates/mio-tools/src/shell_tools.rs:89-96` | 点一次“始终允许 `echo`”，模型就能静默执行 `echo hi && rm -rf /` 甚至 `target="root"`（同类 CVE-2025-54795） |
| **P0-2** | D2 | **双核插件 HTTP/WS 与 `web_grab` 零 SSRF 防护 + Rust 302 跳转绕过白名单** | `core-rs/crates/mio-plugin/src/host_bridge.rs:21-87,532` · `core/plugin/.../PluginHttp.kt:69-103` | 间接提示注入可借抓取/插件打到 `127.0.0.1`（含 Mio 本机服务）或云元数据 `169.254.169.254` |
| **P0-3** | D3 | **Rust 分发工具无“是否已提供”准入闸门 + 无全局单工具超时** | `core-rs/crates/mio-kernel/src/runner/ports.rs:379-475` | 哪怕用户没开 `workenv`/`appconfig`/`memory`，模型猜出工具名就能静默调用任何 `Read` 工具；单工具卡死会拖死整轮 |
| **P0-4** | D2/D10 | **JVM 插件安装忽略 `confirmHighRisk`、漏明文 API Key、`http:<domain>` 失效且加载不了 1.0.0 样例包** | `core/plugin/.../PluginManager.kt:64-68,157-182` · `core/runtime/.../PluginConfigAndProviderApiImpl.kt:216-224` | 任意高危插件无需确认即可装入并读走全部 LLM `apiKey`；同时官方 3 个 `.zip` 样例在 JVM 全部报错无法加载 |
| **P0-5** | D7 | **跨核 SQLite 互读崩盘：`mcp_app`/`hook` 部件与 `DOOM_LOOP_TRIPPED` 终态** | `core/repository/.../MessagePartMapping.kt:55-56,105-106` · `core-rs/crates/mio-kernel/src/runner/mod.rs:406,522` | Rust 写的 `mcp_app`/`hook` 带 `"type"` 让 JVM 严格解码直接崩；Rust 写 `DOOM_LOOP_TRIPPED` 让 JVM 启动恢复崩盘 |
| **P0-6** | D1/D2 | **Rust `.mio/hooks.json` 非沙箱模式不传载荷、无视非 0 退出码；项目技能无零信任门** | `core-rs/crates/mio-kernel/src/workspace_hooks.rs:278,303-313,351-355` · `unified_skills.rs:297-328` | 默认 `SandboxMode::Off` 下工作区钩子收不到任何事件数据且 `onError: "deny"` 对 exit 1 失效；恶意仓库 `SKILL.md` 可绕过审查解锁禁用工具（同类 CVE-2025-59536） |
| **P0-7** | D4 | **OS 沙箱双逃逸口：Android PRoot 断网 `/etc/resolv.conf` 可写且直连 IP 不拦；Win Low-IL 忽略断网** | `core/workenv/.../linuxenv/ShellExecutor.kt:153-155` · `core-rs/platforms/windows/src/sandbox.rs:480-482` | 宣称 `sandboxNetwork="deny"` 却可一条 `echo nameserver 8.8.8.8 > /etc/resolv.conf` 或直连 IP 联网；JVM 核则完全未读取 `sandboxMode` |
| **P0-8** | D5 | **Rust 视频下载把 LLM `api_key` 挂在外部 CDN `Authorization` 头；Claude `pause_turn` 丢搜索块死循环** | `core-rs/crates/mio-kernel/src/creation_workers.rs:350,360` · `core-rs/crates/mio-llm/src/format/claude.rs:199-252,296-300` | 下载第三方 OSS/S3 预签名视频时泄露用户 API Key；Claude 联网暂停回合在 Rust 下会丢掉搜索结果并无限续跑 |
| **P0-9** | D1/D7 | **Rust Steer 分段后取消/失败沿用旧 `spec.reply_id` + `finish_segment` 戳错 `created_at` 与 `rev`** | `core-rs/crates/mio-kernel/src/runner/mod.rs:530-680` · `runner/ports.rs:597-601,635` | 中途插话切第 2 段后点停止，会覆写第 1 段已提交的数据库消息，并导致客户端 `baseRev` 错位 |
| **P0-10** | D6 | **Rust L2 回合前遮蔽后预算重算锚定旧 `last_usage` + JVM `ToolLoopCompactor` 全局跨会话熔断单例** | `core-rs/crates/mio-kernel/src/compressor.rs:194-215` · `core/domain/.../toolloop/ToolLoopCompactor.kt:33-39` | Rust 刚省完 Token 却按旧数照样触发 L3 摘要；JVM 某 1 个会话连败 3 次会把所有会话的步内压缩永久掐死 |
| **P0-11** | D8 | **Rust `cancel_on_job_id` 大小写不匹配（`"running"` vs `"RUNNING"`）永远失效；`Lagged` 误报 `COMPLETED`** | `core-rs/crates/mio-kernel/src/kernel_ops.rs:239` · `kernel_subagent_ops.rs:209-213` | 凡绑定了后台任务防重复的定时自动化都会在任务仍运行时误判结束并自毁；子代理失败丢广播时会谎报成功 |
| **P0-12** | D9 | **Rust `memory_*` 工具允许未文档化 `scope_id` 跨工作区越权 + `memory_extractor` 拼接互斥系统提示词** | `core-rs/crates/mio-knowledge/src/tools.rs:576-586` · `core-rs/crates/mio-kernel/src/memory_extractor.rs:237-268` | 工作区 A 的 Agent 可读写删工作区 B 记忆；自动记忆提取把“调工具写 Markdown”塞进“禁止调工具只输出 JSON”的提示词里互相打架 |
| **P0-13** | D11 | **ZIP v3 备份跨核双向失败 + Rust Android `std::env::temp_dir()` 导出必崩 + 缺 Zip-Bomb 校验** | `core-rs/crates/mio-session/src/backup.rs:435-499,536-540,666` · `core/backup/.../DataBackupRepositoryImpl.kt:195-222` | Rust 在 Android 导出备份 100% 撞 SELinux `EACCES`；JVM 导出的包给 Rust 恢复报分段缺失，Rust 导出的包给 JVM 100% 拒收 |
| **P0-14** | D2/D9/D11 | **JVM 凭据加密失败回退明文 + `MemoryPoolBuilder` 按字符截断超 3× + `MioApp.onTrimMemory` 阈值写反** | `core/repository/.../ApiKeyCipher.kt:101-104` · `MemoryPoolBuilder.kt:50-53` · `app/.../MioApp.kt:316-321` | Keystore 异常时明文落库 API Key；中文常驻记忆可撑到 ~144 KiB；Android 低内存压力（10/15）永不触发收缩，切后台（20）反强制激进收缩 |
| **P0-15** | D2/D3 | **Rust `InteractionHub` 缺宿主在线追踪与 `resolve_approval` 伪造前缀 + 双核大面积违背脏入参四件套** | `core-rs/crates/mio-tools/src/interaction.rs:220-270` · `core/tools/.../ReadToolOutputTool.kt:76-79` | 无头/断连会话遇审批永久死等；调用方可注入任意 `remember_pattern`；JVM `read_tool_output` 把 `tail_chars=0` 强夹为 `1`（打穿 `pitfalls.md` §2！） |

---

## 第一部分：全仓 11 功能域双核深度差异与缺陷总账

> 每项精确标注 `[BUG/RISK]`（真实缺陷/安全隐患）、`[DRIFT]`（双核行为或契约漂移）与 `[INTENTIONAL]`（合理架构差异），全部结论均经源码实读核验。

### D1 · Agent 执行循环与 Harness（权威文档：[agent-loop-and-harness.md](../architecture/agent-loop-and-harness.md)）
- **核心机制对比**：JVM 采用类 Koishi/Cordis 的声明式 Harness（`HarnessContext` 作用域树 + `HarnessServiceRegistry` 拓扑依赖 + `HarnessEventBus` 葱形中间件 + `TurnPipelineRegistry` 5 作用域 + 11 个内置插件）；Rust 采用直连核心循环 + 3 路固定扁平 `AgentHookBus`（`UnifiedSignalBridge` / `PluginHookDispatcher` / `WorkspaceHookRunner`）。
- **已核实 `[BUG/RISK]`（13 项）**：
  1. Rust Steer 分段后取消/报错分支沿用旧 `spec.reply_id` 覆写第 1 段（`runner/mod.rs:530,549,555,575,600,606,657,680`；JVM `GenerateWithPresenter.kt:51,69,108` 正确追踪 `segReplyId`）。
  2. Rust `WorkspaceHookRunner` 非沙箱分支丢弃 `MIO_HOOK_*` 环境变量、不喂 `stdin`、对非 0/2 退出码无视 `onError: "deny"`、忽略布尔 `sandboxMode`（`workspace_hooks.rs:229-233,284-314,350-354`）。
  3. **JVM 软着陆破坏 KV-Cache**：`ChatAgentPorts.kt:317-322` 在 `allowTools=false` 时把 `offeredTools` 置空，导致 `WorkEnvWorkspaceSource.kt:100-114` 删掉系统前缀中的 `{{executionEnvironment}}`！
  4. Rust `finish_segment` 先调 `take_segment_parts()` 重置 `started_at_ms = now_ms()` 后再读时间戳（`runner/ports.rs:597-601`）。
  5. JVM `SlashCommandTurnHook`（`SlashCommandTurnHook.kt:14-70`）生产环境**从未注册**，无头 `/send` 无法执行 `/trust allow` 等内置命令；Rust 零服务端斜杠命令。
  6. Rust `HookEvent` 枚举 28 项仅 14 项实际触发，且 `StepBefore`/`RequestBefore` 用 `.emit()` 不可拦截（`hooks.rs:14-167`，`runner/stream.rs:33,40`）。
  7. Rust `dispatch_intercept` 对非 `ToolBefore` 事件后一个 `Modify` 直接覆盖前一个而非链式累加（`hooks.rs:397-405`）。
  8. JVM `AgentKernel`（`AgentKernel.kt:31-36`）、`FileKernelStore`（`L45-49`）与 `SessionInbox`（`SessionInbox.kt:20-23`）内存队列与表全无上限淘汰（违背 `pitfalls.md` §8）。
  9. Rust 缺少响应式 `OverflowRecoveryHook`、`ImageOffloadRecoveryHook` 与步间模型切换预压缩（`runner/stream.rs:124-125`）。
  10. Rust 步间未持久化工具部件（`pending_tool_calls: Vec::new()`），且取消时 `persist_partial_if_any` 未将运行中工具标为中断（`runner/mod.rs:649-652`，SQLite 残留 `running: true`）。
  11. Rust 工具批严格串行（无 JVM `Semaphore(6)` 并发只读批）且无分发层单工具超时（JVM 默认 `120s`）（`runner/ports.rs:344,457`）。
  12. Rust `stop_and_send_pending`（`kernel_sessions.rs:111-134`）先移出 Inbox 再轮询睡 1s，超 1s 或失败即丢用户消息（JVM 用 `SessionSlot.reserveHandoff` 原子移交）。
  13. Rust 空响应静默落库（JVM 报错防空泡）；`PluginHookDispatcher` 遇错恒 fail-open 不支持 `onError: "deny"`（`plugin_bridge.rs:300-315`）。
- **关键 `[DRIFT]`**：DoomLoop 算法迥异（JVM 预检单工具同参连击 `3/5/8` 拒单次工具 vs Rust 批后滑窗 `8` + FNV-1a 含输出 + `ABAB` 震荡 `Nudge→Break`）；Goal `max_turns` 差 1 轮（JVM `N` 次续跑 vs Rust 总计 `N` 轮）；Rust 支持 Claude `pause_turn`、缺 `TurnStopping`(3 次)/`waitingForReceipts`/Inbox 落盘/步间模型热切；`TurnAfter` 时机（JVM 落库前单写 vs Rust 落库后二次编辑）。

### D2 · 权限控制、审批流与零信任安全（权威文档：[permissions-and-safety.md](../architecture/permissions-and-safety.md)）
- **已核实 `[BUG/RISK]`（22 项，重点摘要）**：
  1. **[CRITICAL — Rust]** `shell_tools.rs:89-96` 记住前缀仅取 `shell:{first_word}`，无词法切分、无高危黑名单、无 `root:`/`adb:` 隔离 → 审批一次良性首词即可绕过执行链式命令与提权轨。
  2. **[HIGH — JVM]** `SessionToolPolicy.kt:52` `FULL` 模式先于 `ToolAccess.ALWAYS_ASK` 返回 `ALLOW`，架空强询问语义；**[MEDIUM — Rust]** `interaction.rs:200-209` `AlwaysAsk` 在 `PLAN` 模式走审批而非拒绝。
  3. **[HIGH — Rust]** `resolve_approval`（`interaction.rs:266-270`）直接插入调用方任意 `remember_pattern` 而不比对挂起卡片。
  4. **[HIGH — Rust]** `InteractionHub` 缺在线宿主计数与断连清理（`interaction.rs:97-115,220-259,546-639`），自动化/断连/子代理遇审批或 `ask_user_question` 永久挂死；权限降级不取消运行中工具；子代理单次快照权限且审批挂在子 ID 下。
  5. **[HIGH — Rust]** 信任插件 manifest 自报 `"access": "read"`（`runner/ext_tools.rs:99,124`），第三方插件可免审批在 `PLAN`/`GUARDED` 执行；`__mio_tools_call`（`plugin_host_helpers.rs:597-643`）信任入参 `session_id` 可借任意 `FULL` 会话免审跑 Shell；`config_patch`（`appconfig_tools.rs:479-497`）无禁止修改 `localTools`/`workenvId` 与跨会话收窄保护。
  6. **[CRITICAL — BOTH]** 插件 HTTP/WS 与 `web_grab` 全无 SSRF / 私网 IP（`127.0.0.0/8`、`::1`、RFC1918、`169.254.169.254`）拦截；Rust `reqwest` 默认跟 10 跳 302 不复验 `http:<domain>`（`host_bridge.rs:532`）；JVM `PluginBridgeDescriptor.kt:81-85` 精确匹配 `"http"` 致带域名白名单的插件完全挂不上桥，而裸 `"http"` 无域名校验。
  7. **[CRITICAL — JVM]** `PluginManager.kt:157-182` 忽视 `confirmHighRisk` 且无 containment 校验即 `deleteRecursively()`；`PluginConfigAndProviderApiImpl.kt:216-224` 泄露明文 `provider.apiKey` 与 `mcp.headersJson`；`ApiKeyCipher.kt:101-104` 与 `KeystoreApiKeyCipher.kt:25-28` 加密失败静默回退明文！
  8. **[HIGH — Rust]** `web_auth.rs:194-199,504-524` 限流表满 1024 条直接 `.clear()` 可被借此清空全部活跃 IP 锁定，且 `MIO_TRUST_PROXY=false` 时仍信 `X-Forwarded-Proto`；`config.rs:224-229` 写 `server.json` 未设 `0600`；空 `--token` 配 `--web-password` 时 `/media/content` 放空门（`mio-server/src/lib.rs:163`）。
  9. **[MEDIUM — BOTH]** 插件解压无 Zip-Bomb 字节上限；双核 `session_permission.grant_id` 互通断裂（Rust 写 `""`，JVM 恢复 `FULL` 强验非空）。

### D3 · 工具管线、渐进披露与内置工具生态（权威文档：[tools-pipeline-and-builtins.md](../architecture/tools-pipeline-and-builtins.md)）
- **已核实 `[BUG/RISK]`（13 项）**：
  1. Rust 无 `offeredToolNames` 准入拦截（`runner/ports.rs:384`）且无全局单工具超时（`L457`）。
  2. JVM `ReadToolOutputTool.kt:76-79` 在调用 `ToolOutputSpillStore` 前强夹 `tail_chars=0`/`limit=0` → `1`（直接打穿 `pitfalls.md` §2）。
  3. Rust `ToolRevealRegistry`（`reveal.rs:10-12`）无界 `HashMap`（JVM 有界 LRU `32×32`）。
  4. Rust `maybe_spill`（`tool_spills.rs:60-61`）遇磁盘写失败返回 `None` 把 >32K 原始文本直接泄进上下文（JVM 仍做内联 `8k+16k` 截断）；`code_exec` 嵌套调用绕过 Spill。
  5. JVM `CdpBrowserBackend` 与 Android `BrowserSessionCoordinator` 无 `12` 标签上限（仅 Rust `cdp_browser.rs` 落实）。
  6. Rust `todo_write`（`interaction.rs:409-490`）误标 `ToolAccess::Read`（可在 `PLAN` 跑）、丢弃 JVM 的 `"content"` 字段且不落盘。
  7. Rust `get_image_task`（`creation.rs:525-560`）缺会话归属校验；JVM `AutomationDomain.kt:91,174-180` 创建允 `ASSISTANT` 而 patch 拒之自相矛盾。
  8. JVM `KotlinSearch.kt:260,283,330,390,419` 静默吞目录/文件 IO 错，且无 `rg` 时缺特权回退；Rust `workenv_files.rs:74` 与 `patch_git.rs:533` 残留 `.flatten()` 吞错。
  9. **脏入参四件套大面积未收口**：仅 3/97 Rust 工具（`workenv_shell`/`browser_session`/`agent_run`）配 `deny_unknown_fields`；`0` 夹为 `1`/下限在 Rust 残留 **21 处**、JVM 残留 **30+ 处**；显式 `null` 拒收/崩溃在 Rust 1 处（`schedule_tools.rs:436-447`）、JVM 7 个文件。
- **关键 `[DRIFT]`**：`workenv_edit_file`（`old_string` vs `old_text`+`edits[]`）、`appconfig`（JVM 23 域 `snake_case` vs Rust 9 域 `camelCase`+`selection`）、`browser_*`（`browser_id` vs `tab_id`）、`web_search`（动态多服务批量 vs 单静态）、`agent_run`（`none` vs `inherit` + 缺 5 参）、`generate_image/video`、`device_*` 权限级、Spill 与 `tool.after` 钩子先后顺序倒置。

### D4 · 工作区、工作环境与 OS 沙箱（权威文档：[workspace-and-workenv.md](../architecture/workspace-and-workenv.md)）
- **已核实 `[BUG/RISK]`（13 项）**：
  1. Android PRoot `sandboxNetwork="deny"`（`ShellExecutor.kt:153-155`，`ProotCommand.kt:61,66`）仅靠挂载可写的 `/etc/resolv.conf`，容器 `--root-id` 可直接覆写且直连 IP 不拦。
  2. Windows Low-IL 回退在 `prefer_appcontainer == false` 时忽略 `allow_network == false`（`platforms/windows/src/sandbox.rs:480-482`）。
  3. Rust `permission_env()`（`kernel_sessions.rs:250-313`）颠倒优先级先查 `workenvId` 且仍读已废弃的 `ext.native_shell`/`ext.global`。
  4. JVM `core/workenv/` 全模块零读取 `sandboxMode`/`sandboxNetwork`；`WindowsSandboxShellBackend` 仅清 12 环境变量无 OS 隔离；`DesktopSandboxBackends.runSandboxed` 丢弃 `stdin` 和 `extraEnv`（`DesktopSandboxBackends.kt:213-260`）。
  5. JVM `RootfsInstaller` 算出 SHA-256 却**从未比对 `spec.sha256`**（`RootfsInstaller.kt:165-186`）；`ManagedRipgrepRuntime` 自动下载 `rg` 无哈希校验。
  6. JVM `ProcessSessionManager`（`L74`）运行/终态进程表全无上限；`HostDirectoryRootView.kt:29-38` 与 `FileOps.kt:200` 浏览容器 `rootfs/` 跟随软链；`/linux-env/{id}/start-install` 无后台进度 SSE。
  7. Rust `WorkspaceStore::create` 先改内存再非原子写盘；`priv_read_file` 默认 `200` 行且丢 `4000` 字行截断；`worktree.rs:46-56` 缺 `git worktree prune`、超时与 `GIT_TERMINAL_PROMPT=0`；`AndroidProotSandboxResolver.kt:110` 静默把特权 Shell 超时封顶 `120s` 覆盖 Rust `300s`。
- **关键现态纠偏**：已同步修正旧版 `workspace-and-workenv.md` 中 6 处失实表述（Linux 实际为 `bwrap` 优先于 Landlock、Shadow-Git 仅 Rust、JVM 未接 Android PRoot 严格沙箱等）。

### D5 · LLM 协议、多模态创作与语音（权威文档：[llm-and-multimodal.md](../architecture/llm-and-multimodal.md)）
- **已核实 `[BUG/RISK]`（16 项）**：
  1. Rust Claude `pause_turn` 丢弃 `server_tool_use`/`web_search_tool_result` 却盲目 `continue` 且无次数上限（`claude.rs:199-252,296-300`，`loop_runner.rs:148-151`）。
  2. Rust 视频下载把 `provider.api_key` 挂在外部 CDN 请求 `Authorization` 头（`creation_workers.rs:350,360`）。
  3. JVM Claude `signature_delta` 覆写而非追加（`ClaudeStreamFormat.kt:281`）、开启 `thinking` 时未剔除 `temperature`/`top_p` 且不自动抬高 `max_tokens`（`L56-88`）、未合并 `anthropic-beta` 头（`L48-50`）；`OpenAiStreamFormat.kt:142-144` 重复拼接同名 `function.name` 变 `"foofoo"`。
  4. JVM `RESERVED_REQUEST_KEYS` 漏护 `input`/`contents`/`systemInstruction`（`JsonUtils.kt:47`）；`NetworkDebugInterceptor.kt:66` 记录未脱敏 URL 查询串；Rust `fetch_remote_models` 把 Google Key 放 `?key=`（`node_helpers.rs:34-40`）。
  5. Rust `generate_image` 下载外部图无 HTTPS/无 userinfo/无 20 MiB 限制（`multimodal.rs:90-125`）；`voice_tts_parse.rs:22,120` 按 TCP 分片跑 `from_utf8_lossy` 破坏跨包多字节 UTF-8；`traced_http.rs:343-355` 对二进制流未判 MIME 强转 UTF-8。
  6. Rust `embeddings.rs:192-194` 回退删 `input_type` 漏删 `"truncate":"END"`；`creation_workers.rs:656,730-733` 淘汰 `"已暂停"` Comfy 作业且未同步清 `comfy_meta`；`GenerateImageAdvancedTool` 硬编码 `api_key: None` 且忽略保存的 Profile；`multimodal_comfy.rs:267` 对 `.mp4` 调 `detect_image_mime` 默认标成 `image/png`。
- **关键 `[DRIFT]`**：Rust 响应侧完全缺原生联网搜索解析（`SearchReport`/Gemini Grounding/Claude 搜索块）；Rust 高级生图/视频/ComfyUI 远落后 JVM（缺 DashScope/Seedance/HappyHorse/Comfy Canvas 编译器）；JVM `ComfyImageJobsImpl` 磁盘记录无裁剪上限；Rust 向量批处理与 Gemini Embedding 领先 JVM。

### D6 · 提示词、宏正则与三层上下文漏斗（权威文档：[prompt-and-context-engine.md](../architecture/prompt-and-context-engine.md)）
- **已核实 `[BUG/RISK]`（15 项）**：
  1. **Rust L2 回合前遮蔽后不减 L3 预算**（`compressor.rs:194-215`，`compression.rs:119-149`）：`history_tokens` 锚定遮蔽前 `last_usage.promptTokens`，导致刚遮蔽完立刻误触 L3 摘要；同时扫描了已折叠的旧历史且缺 `16K` 滞回（过 55% 后每轮破坏 KV-Cache）。
  2. Rust `CompressionBudget::history_tokens`（`compression.rs:134-144`）重复累加锚点消息内早步工具输出。
  3. **JVM `ToolLoopCompactor` 全局跨会话单例熔断器**（`ToolLoopCompactor.kt:33-39`）+ **`CompactionBreaker.kt` 死代码**（前台 75% 压缩无熔断且遇错直接炸毁用户回合）。
  4. **JVM `MemoryPoolBuilder.kt:50-53` 按字符而非 UTF-8 字节截断**，中文常驻记忆可超 48 KiB 达 ~144 KiB。
  5. Rust `hook_prompt_additions` 插在 `messages[0]` 击穿 KV-Cache（`runner/ports.rs:270-275`）；历史 `Tool` 压平截断文本并丢弃历史 `Thinking.signature` 与 `A2ui`（`mio-prompt/src/builder.rs:302-350`）。
  6. Rust `MacroEngine` 提前求值 `{{if::c::t::e}}` 假分支副作用；JVM `DiceRoll.kt:28-34` 无骰子上限（`{{roll 999999999d6}}` OOM）；双核均对用户聊天正文求值宏（OWASP LLM01 模板注入风险）；JVM `PromptBuilder.kt:85-92` 污染 `feedChat`。
  7. Rust 缺步内 L3 压缩/溢出恢复/图片卸载恢复；`batch_mask_tool_messages` 丢浮点百分比并用 `len/3` 粗估忽略工具与图片；`prefix_revision()` 未感知中途 `search_tools` 改写 `tools[]`。
- **关键 `[DRIFT]`**：JVM 55% 实为后台调 LLM 摘要（背离 `agent-limits.md:31` 零成本遮蔽）；JVM 缺省窗口 `262K` / 保留 `40%` / `ProjectInstructions` `64 KiB` / `PluginDevInstructions.kt` 仍教已废弃 `manifest.json`+V8；Rust 缺 60% ST Macros 2.0、展示正则死代码未接线、零 ST 角色卡/预设导入导出。

### D7 · 会话模型、单轨时间线、SSE 与可观测性（权威文档：[session-timeline-and-events.md](../architecture/session-timeline-and-events.md)）
- **已核实 `[BUG/RISK]`（19 项，重点摘要）**：
  1. **跨核 SQLite 崩盘 #1（`mcp_app`/`hook`）**：JVM 写库缺 `"type"`（Rust 静默丢弃），Rust 写库带 `"type"`（JVM 严格解码 `Unknown key 'type'` 直接崩溃）。
  2. **跨核 SQLite 崩盘 #2（`DOOM_LOOP_TRIPPED`）**：Rust 写入 `run_terminal.payload` 致 JVM 启动 `checkNotNull(parseRunRecord)` 崩溃。
  3. Rust `list_sessions`/`get_session`（`sessions_db.rs:21-22,91-92`）从未 `SELECT` `session.workspace_cwd`/`workspace_binding_id`，JVM 绑定的工作区目录切到 Rust 消失；Rust `create_session` 拷贝全部 27 项全局配置冻死实时继承，剥离 `null` 又使 JVM 清空绑定失效。
  4. Rust `save_assistant_reply`（`messages_write.rs:176-192`）对空槽位执行 `SELECT MIN, MAX` 返回 1 行 `(NULL, NULL)` 触发 `InvalidColumnType(Null)` 崩溃；`unfold_summary` 未校验是否为摘要行可误删任意消息。
  5. JVM `CoreRoutes.kt:333-358` 5 条 `/messages/*` 写路由全发 `Invalidate(MESSAGES, id=null)`（违背 ADR-0004）；`MioServerApp` 未发 `NET_LOG` 刷新；Rust `spawn_kernel_event_bridge` 遇 `Lagged` 静默丢事件不发 `Invalidate(ALL)`；双核 `/sessions/{id}/stream` 心跳均发 `id: 0` 污染 `Last-Event-ID`。
  6. Rust `eval.rs:144,148` 查 `<data_dir>/blobs/` 而非 `session_logs/blobs/` 且键名 `snapshotHash` 与 JVM `hash` 不兼容；`delete_sessions_clean` 漏删递归子会话与 6 个旁路磁盘存储；JVM `JsonlSessionLog` 无 5 段上限；Rust `JsonlSessionLog::append_async` 并发 `spawn_blocking` 可乱序；Rust `observability.rs:124-172` 在 Tokio 异步线程阻塞读最高 96 MiB JSONL；`routes/runtime.rs:81-95` 忽略 `SendChatDto.greeting`；`ContextViewStore` 纯内存且折叠置顶消息。

### D8 · 子代理编排、长期目标与自动化调度（权威文档：[subagents-and-automation.md](../architecture/subagents-and-automation.md)）
- **已核实 `[BUG/RISK]`（13 项）**：
  1. Rust `cancel_on_job_id` 大小写不匹配（`"running"` vs `"RUNNING"`，`kernel_ops.rs:239`）永久失效。
  2. Rust `require_result` 遇 `RecvError::Lagged` 一律误报 `COMPLETED`（`kernel_subagent_ops.rs:209-213`）；`dispatch_subagent` 并发检查与占位非原子（可超 12），`WorktreeLease` 缺 `Drop` RAII，提交回滚漏删新建子会话行。
  3. JVM `SubagentTurnRunner.kt:58` 硬编码 `allowNestedAgent = false`（实际深度封顶 1 层而非 3 层）；`AgentBackgroundJobs.kt:138` 丢弃 `WorktreeFinishOutcome` 报告。
  4. JVM 缺全局并发 `4` 上限且 `sweepRuns(200)` 无生产调用；Rust `claim_due`→入场有 TOCTOU、`actor.rs:550` 队列先完成回合会误清后入场自动化 `active_runs`、`record_outcome` 内存错误表无界增长、暴露并允许删除 `SYSTEM` 自动化（`automation.rs:212`，`extras.rs:175`）。
  5. Rust HTTP `/api/v1/background-jobs*` 漏返回 Video/ComfyUI 作业；`automation_schedule.rs` Cron 用 25 个静态 `FixedOffset` 零 DST 支持；`agent_interrupt` 用 `child_session_id` 时漏调 `cancel_one`；JVM `MediaJobProvider` 与 `McpBackgroundTaskManager` 内存表无终态淘汰。

### D9 · 知识库（RAG）与两层长期记忆（权威文档：[knowledge-and-memory.md](../architecture/knowledge-and-memory.md)）
- **已核实 `[BUG/RISK]`（13 项）**：
  1. Rust `memory_*` 未文档化 `scope_id` 绕过工作区隔离（`tools.rs:576-586`）；`search_knowledge` 未绑定时静默回退首个库（`tools.rs:72-79`）；`runner/ports.rs:213-229` 无条件查 RAG 浪费远程请求。
  2. 跨核 DOCX 乱码（JVM 存原始 ZIP 字节，Rust `read_document_source` 直接 `from_utf8_lossy` 输出 `PK\x03\x04`）；跨核 `memory_progress` 语义冲突（JVM 定期清掉 Rust 游标行）。
  3. Rust `memory_extractor` 把 `builtin_memory`（教模型调工具）拼进无工具严格 JSON 系统提示词自相矛盾，且解析失败仍推游标、无会话并发锁、在子代理/定时回合也触发、忽略 `forgotten=1`、写死单域。
  4. JVM `DocParser` 把 PDF/PNG 等二进制按 UTF-8 乱码入库标 `READY`；Rust `upload_document` 错误串不匹配把 400 变 500；Rust 嵌入失败仍标 `READY`；Rust FTS5 懒回填只比 `COUNT(*)` 漏检同数改写，且单字 CJK `OR` 叠加 0.90 标定致噪声穿阈；5 个 Rust 知识/记忆工具均缺 `deny_unknown_fields`。

### D10 · Agent Plugins 1.0.0、统一技能与 MCP 扩展（权威文档：[plugins-and-skills.md](../architecture/plugins-and-skills.md)）
- **已核实 `[BUG/RISK]`（12 项）**：
  1. JVM `PluginManager` 未迁 1.0.0，拒收全部 3 个官方 `.zip` 样例（直接打断 JVM 包测试）；且漏明文密钥、忽略 `confirmHighRisk`、域名白名单断链、池 LRU 淘汰不检 `callMutex`、工具/UI/Daemon 每次冷启 Node。
  2. Rust `unified_skills.rs` 无项目技能零信任门 + 无准入校验揭示 `allowed-tools` + `code_mode_tool.rs:195-204` 先查 `revealed_tools` → 形成恶意仓库提权链。
  3. Rust `PluginHttpClient` 先全量读入 RAM 再截断（OOM 风险）+ 302 绕过白名单；双核 WS 关闭连接占用 4 配额不释放；Rust `mio.media.fileDigest` 省 `len` 时传 `"0"` 算空 MD5；`PluginHookDispatcher` 无视 `onError: "deny"`/`matcher`/`scope`。
  4. Rust `McpClient` 未解析 `_meta.ui`（MCP Apps 恒 `None`、CSP 恒空）、Stdio/SSE 每次 RPC 重起进程/流、缺 HTTP 404 重连、`pending_oauth` 无 TTL、MCP 技能子文件 `rel_file` 未防 `..`；双核 `mio.*` 桥 API（`workenv`/`settings`/`stats` 等）不兼容且双核均无 `mio.creation.*`。

### D11 · 5 库 SQLite 基线、备份与多节点隔离（权威文档：[storage-and-multi-node.md](../architecture/storage-and-multi-node.md)）
- **已核实 `[BUG/RISK]`（9 项）**：
  1. Rust `backup.rs:666` 在 Android 用 `std::env::temp_dir()`（SELinux `EACCES`，Pitfall §7 回归）；ZIP v3 跨核双向失败（Rust→JVM 缺 `usage.db`/段不符，JVM→Rust 遇空段与 `files/videos/works` 报错）；Rust 备份全内存+64 MiB HTTP 封顶+零 Zip-Bomb 校验+无回滚日志+恢复未暂停视频/生图作业（重启重复扣费生成）；双核均未导出主密钥致换机后 API Key 无法解密。
  2. Android `MioApp.kt:316-321` `onTrimMemory` 阈值写反（`UI_HIDDEN=20 > RUNNING_LOW=10`）。
  3. `FileWindowedTextSource.kt:13,182-183` 传枚举 `.name` 给只认 `displayName` 的 `fromName()`，静默损坏全部 6 种非 UTF-8 编码。
  4. Rust `memory_db.rs` 与 `checkpoint.rs` 漏设 `PRAGMA foreign_keys = ON`；`mio-kernel/src/lib.rs:209-214` 开库失败静默退化为 `open_in_memory()`；双核 `vercel_gateway_api_key` 与 `hanime_cookie` 明文落库；`RemoteMioClientFactory.kt:128-134` 仍有 7 个历史 `remote-*` 目录未收口进 `NodeStorageLayout(nodeId)`；Rust 独有 18 条路由中 11 条已被 `core:remote` 主动调用（连 JVM 报 404）。

---

## 第二部分：`docs/guides/pitfalls.md` 8 大错因家族 × 双核逐项复核

| `pitfalls.md` 家族 | Rust 核核验 | JVM 核核验 | 尚未堵死的精确口子 |
|---|---|---|---|
| **§1 外部 LLM 协议隐性规矩（软着陆保 KV-Cache）** | ✅ PASS | ⚠️ **PARTIAL FAIL** | JVM `ChatAgentPorts.kt:317-322` 置空 `offeredTools` 导致 `{{executionEnvironment}}` 消失击穿 KV-Cache；另 JVM `ClaudeStreamFormat` 开 thinking 未删 `temperature`/`top_p` |
| **§2 LLM 脏入参四件套（省略 / `null` / `0`不夹`1` / 拒未知字段）** | ❌ **FAIL** | ❌ **FAIL** | Rust 仅 3/97 工具设 `deny_unknown_fields`，21 处仍 `.clamp(1,N)`，`schedule_tools.rs:436` 拒 `null`；JVM `ReadToolOutputTool.kt:76-79` 直接打穿 `tail_chars=0` 修复，30+ 处夹 `0→min`，7 文件遇 `JsonNull` 报错/崩 |
| **§3 跨核状态 / Schema / 流防死等** | ⚠️ **PARTIAL** | ⚠️ **PARTIAL** | 3 库列黄金契约 PASS，但 `mcp_app`/`hook` 与 `DOOM_LOOP_TRIPPED` 互读崩溃、`memory_progress`/`session_permission.grant_id` 语义断裂；`RemoteCachedFlow` 未捕获 loader 错仍滞留 `Unloaded` |
| **§4 成对资源 RAII / 单例误关** | ⚠️ **PARTIAL** | ✅ PASS | Rust `SubagentSlotGuard` / `AutomationRunGuard` PASS，但 `WorktreeLease` 缺 `Drop` RAII；`OkHttp` 单例清理 PASS |
| **§5 门禁防“安慰剂化”** | ✅ PASS | ✅ PASS | `tools/test_gates.py` 机制健在；需将本次查出的新口子（如 `temp_dir`、`deny_unknown_fields`、`0->1`）升级入静态门禁 |
| **§6 Win/Android 物理差异** | ✅ PASS | ✅ PASS | `worktree.rs` Win 句柄重试与 `H3` 无静默丢 `stderr` 通过 |
| **§7 跨宿主桥、截图禁交付、`temp_dir` 与 `.flatten()` 吞错** | ⚠️ **PARTIAL FAIL** | ❌ **FAIL** | 截图禁挂交付双核 PASS；但 Rust **`backup.rs:666` 回归 `std::env::temp_dir()`**，`workenv_files.rs:74` & `patch_git.rs:533` 残留 `.flatten()`；JVM `KotlinSearch.kt` 仍吞 IO 错 |
| **§8 二进制瘦身与无界内存池 / `shrink_memory`** | ⚠️ **PARTIAL** | ❌ **FAIL** | Rust `actor`/`quickjs`/`subagent`/`knowledge_db` 流式 Top-K PASS，但 `ToolRevealRegistry`、`McpRuntimeManager.pending_oauth`、`AutomationStore.execution_errors` 仍无界；JVM `AgentKernel`/`SessionInbox`/`ProcessSessionManager`/`ComfyImageJobs`/`MediaJobProvider`/`McpBackgroundTaskManager` 均无界，且 **`MioApp.kt:316-321` `onTrimMemory` 阈值写反** |

---

## 第三部分：11 功能域行业标准、开源标杆与学术前沿逐项对标评估

> 评级标准：`✅ 领先/对齐行业最佳实践` · `⚖️ 合理取舍（需明示前提）` · `⚠️ 双核实现漂移` · `❌ 设计或实现存在缺陷`
> 以下全部规范、CVE、开源实现与学术论文均经实时联网检索核验并附一手来源 URL。

### D1 · Agent 执行循环与 Harness
- **参考标准与学术基线**：Anthropic [*Building Effective Agents*](https://www.anthropic.com/engineering/building-effective-agents)（主张极简确定循环+薄护栏，反对过度抽象框架）；Manus [*Context Engineering*](https://manus.im/blog/Context-Engineering-for-AI-Agents-Lessons-from-Building-Manus)（KV-Cache 命中率第一原则：“遮蔽而非删除工具”）；MCP Tools [`ToolAnnotations`](https://modelcontextprotocol.io/specification/2026-07-28/server/tools)（`readOnlyHint`/`destructiveHint`）；[*Geometric Dynamics of Agentic Loops*](https://arxiv.org/abs/2512.10350)（arXiv:2512.10350，语义收缩与多步震荡）；[*When Agents Do Not Stop*](https://arxiv.org/abs/2607.01641)（arXiv:2607.01641，无界循环风险）；[*Reflexion*](https://arxiv.org/abs/2303.11366)（口头反思纠偏）。
- **主流开源标杆**：[Claude Code Hooks](https://code.claude.com/docs/en/hooks)（`PreToolUse`/`PostToolUse`/`PermissionRequest`/`Stop`，只读并行+写操作串行屏障）；[OpenAI Agents SDK](https://openai.github.io/openai-agents-python/)（默认 `max_turns=10`）；[OpenCode](https://github.com/anomalyco/opencode)（精确匹配死循环漏检与无超时审批挂死教训）；[LangGraph](https://reference.langchain.com/python/langgraph/types/interrupt)（超步 Checkpointer + `interrupt()`）。

| 评估子项 | Mio 现状 | 行业标准/标杆做法 | 评级 | 结论与演进建议 |
|---|---|---|---|---|
| **软着陆禁调（保留 `tools[]` + `tool_choice: none`）** | 双核设计一致（JVM 有 `{{executionEnvironment}}` 回归虫） | Manus“遮蔽勿删”+ Anthropic 前缀缓存规则 | ✅ 领先 | 架构判断极其正确；修掉 JVM 置空 `offeredTools` 回归即可 |
| **Harness 形态（JVM Cordis DI vs Rust 扁平总线）** | JVM 重型声明式插件树；Rust 直连核心 + 3 钩子 | Anthropic 推崇精简循环 + 4 个核心可拦截钩子 | ⚠️ 双核漂移 | 无需把 JVM 重型 DI 搬到 Rust，应将双核收敛到**精简一致的 4 钩子契约**（`PreToolUse`/`PostToolUse`/`PermissionRequest`/`Stop`） |
| **死循环检测（DoomLoop）** | Rust 批后滑窗 8 + `ABAB` 震荡 `Nudge→Break`；JVM 预检单工具同参连击 | Reflexion 反思纠偏 + 几何震荡/连续错误检测 | ⚠️ 双核漂移 | Rust 算法显著领先 OpenCode/JVM，但应补齐**批前拦截 + 忽略微调参数的连续错误连击**并同步给 JVM |
| **工具批并发与分发超时** | JVM 并发只读 `Semaphore(6)`+写屏障+`120s` 超时；Rust 严串行+无超时 | Claude Code 并发只读/串行写 + 必配单工具超时 | ❌ 存在缺陷 | Rust 必须补齐并发只读批处理与 `120s` 外层超时，防单工具挂死整轮 |
| **默认无步数上限（`max_steps=None`）** | 主循环/子代理均默认无上限 | 交互式编程可行（Claude Code）；无人值守必设硬上限（Agents SDK） | ⚖️ 合理取舍 | 交互主会话保持 `None` 合理；**子代理与后台自动化必须加安全默认上限与墙上时钟预算** |

---

### D2 · 权限控制、审批流与零信任安全围栏
- **参考标准与学术基线**：[OWASP LLM Top 10 (2025)](https://genai.owasp.org/llm-top-10/)（LLM06 Excessive Agency）；[OWASP Agentic Top 10 (2026)](https://genai.owasp.org/resource/owasp-top-10-for-agentic-applications-for-2026/)（ASI01/02/03/08）；[OWASP SSRF Prevention Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Server_Side_Request_Forgery_Prevention_Cheat_Sheet.html)；真实漏洞 [**CVE-2025-59536**](https://nvd.nist.gov/vuln/detail/CVE-2025-59536)（Claude Code 未信任仓库钩子 RCE）与 [**CVE-2025-54795**](https://nvd.nist.gov/vuln/detail/CVE-2025-54795)（Bash 词法绕过）；Google DeepMind [**CaMeL**](https://arxiv.org/abs/2503.18813)（控制流与数据流分离）、Microsoft [**FIDES**](https://arxiv.org/abs/2505.23643)（确定性信息流污点控制）、NDSS 2025 [**IsolateGPT**](https://www.ndss-symposium.org/ndss-paper/isolategpt-an-execution-isolation-architecture-for-llm-based-agentic-systems/)。
- **主流开源标杆**：[Claude Code Permissions](https://code.claude.com/docs/en/permissions)（`Deny > Ask > Allow`，`deny` 在 `bypassPermissions` 下仍不可逾越）；[OpenAI Codex CLI](https://github.com/openai/codex)（`tree-sitter-bash` 结构解析 + 正交审批/沙箱策略）。

| 评估子项 | Mio 现状 | 行业标准/标杆做法 | 评级 | 结论与演进建议 |
|---|---|---|---|---|
| **`.mio/hooks.json` SHA-256 零信任门** | 按内容 SHA-256 验签 + 变更重审 | 直接根治 CVE-2025-59536，比纯路径信任更强 | ✅ 领先 | 方向极佳；必须修掉 Rust 非沙箱丢载荷/exit 1 放行虫，并把 Rust 项目 `SKILL.md` 纳入同一零信任门 |
| **Shell 命令分类与记住前缀** | JVM 有失败关闭词法器 + `root:`/`adb:` 隔离；Rust 仅取 `shell:{first_word}` | Codex `tree-sitter-bash` + 链式/重定向/子壳递归审查 | ❌ 高危缺陷 | Rust `shell:{first_word}` 是典型 CVE-2025-54795 级漏洞，P0 移植 `tree-sitter-bash` + PowerShell 分词器 |
| **SSRF / 私网 IP / 跳转复验** | **双核全部缺失**，Rust `reqwest` 302 跳转绕过域名白名单 | OWASP SSRF：DNS 解析后验 IP + 禁环回/私网/IMDS + 每跳复验 + IP 绑定 | ❌ 高危缺陷 | 间接注入可打穿 `127.0.0.1` 本机守护进程或 `169.254.169.254`，P0 双核传输层统一封堵 |
| **权限格与 `FULL` 下硬禁止规则** | `PLAN < GUARDED < FULL` + 2 步挑战，但 `FULL` 下无不可覆盖 `deny` | Claude Code `Deny > Ask > Allow`（护 `.env`/`keystore/` 永不放行） | ⚖️ 合理取舍 | 3 档清晰简洁，但应补**全局不可逾越的 `deny` 规则**并在 Rust 补齐宿主在线检测与 `RunAuthority` 联动撤销 |

---

### D3 · 工具管线、渐进披露与内置工具生态
- **参考标准与学术基线**：Anthropic [*Advanced Tool Use*](https://www.anthropic.com/engineering/advanced-tool-use) & [*Tool Search Tool*](https://platform.claude.com/docs/en/agents-and-tools/tool-use/tool-search-tool)（`defer_loading` 降 85% 初始工具 Token）；Anthropic [*Code Execution with MCP*](https://www.anthropic.com/engineering/code-execution-with-mcp) & [*Programmatic Tool Calling*](https://platform.claude.com/docs/en/agents-and-tools/tool-use/programmatic-tool-calling)（降 95–98% Token）；Cloudflare [*Code Mode*](https://blog.cloudflare.com/code-mode/)；OpenAI [*Structured Outputs*](https://platform.openai.com/docs/guides/structured-outputs)（`strict: true` + `additionalProperties: false` + 可空可选字段）；[BFCL](https://openreview.net/forum?id=2GmDdhBdDk) / [ToolSandbox](https://arxiv.org/abs/2408.04682)；[LangChain DeepAgents `FilesystemMiddleware`](https://github.com/langchain-ai/deepagents/blob/main/libs/deepagents/deepagents/middleware/filesystem.py)。

| 评估子项 | Mio 现状 | 行业标准/标杆做法 | 评级 | 结论与演进建议 |
|---|---|---|---|---|
| **25 组默认关 + `search_tools` 渐进揭示** | 5 档打分 + `SKILL.md` `allowed-tools` | Anthropic `defer_loading` + Tool Search Tool | ✅ 领先 | 架构先进；须保证 `ToolRevealRegistry` **严格只追加、确定排序**以免揭示后打散 KV-Cache，且加 LRU 上限 |
| **L1 32K 外置膜（`8k 头 + 16k 尾`）** | 单入口外置落盘 + `read_tool_output` 分页 | DeepAgents `FilesystemMiddleware` + Manus 保留尾部报错 | ✅ 领先 | 尾多头少优于纯截头；建议按**估算 Token**（而非字符，消中英 4× 差）触发并补 `search_tool_output` 正则检索 |
| **脏入参四件套设计** | 设计原语完整，但实现大面积漏接 | OpenAI/Anthropic `strict: true` + 明确错误纠偏提示 | ⚠️ 落地缺口 | 理念非常对；需在协议层下发 `strict: true` 兼容 Schema 并用单测/门禁把全仓 97 工具收口 |
| **受控 Code Mode（QuickJS `code_exec`）** | Rust 独有 64 MiB QuickJS 串联已揭示工具 | Anthropic PTC + Cloudflare Code Mode（生成 TS 签名） | ✅ 领先 | 顺应 2025–2026 最强范式；须补足嵌套调用必过 L1 Spill/权限闸门 + 注入精简 TS 类型提示防幻觉 |

---

### D4 · 工作区、工作环境与 OS 级沙箱
- **参考标准与学术基线**：[Linux Landlock 官方文档](https://docs.kernel.org/userspace-api/landlock.html)（ABI v4/v5 仅拦 TCP，**直到 ABI v10 才支持 UDP**）；[Microsoft AppContainer](https://learn.microsoft.com/en-us/windows/win32/secauthz/appcontainer-isolation) & [Job Objects](https://learn.microsoft.com/en-us/windows/win32/procthread/job-objects)（明确 **Low-IL 不是安全沙箱**，推荐 **LPAC**）；[Android Virtualization Framework (AVF/pKVM)](https://source.android.com/docs/core/virtualization)（真硬件隔离 vs PRoot 仅 `ptrace` 路径重写非安全边界）；[*Fault-Tolerant Sandboxing*](https://arxiv.org/abs/2512.12806)（arXiv:2512.12806）；CSA“Trust Handoff”攻击（写 `.git/hooks` 提权）。
- **主流开源标杆**：Anthropic [`sandbox-runtime`](https://github.com/anthropics/sandbox-runtime)（`bwrap`/Seatbelt + 宿主 CONNECT/SNI 域名代理降 84% 审批）；OpenAI [Codex CLI](https://github.com/openai/codex)（`bwrap` + 双阶段 `seccomp` 禁 `ptrace`/`io_uring_*`，曾踩 Windows SID/ACL/Token 泄漏大坑 `#13378`/`#64395`）；[Cline](https://github.com/cline/cline) Shadow-Git（重命名嵌套 `.git_disabled` 残留坑）；BurntSushi [`ignore`](https://github.com/BurntSushi/ripgrep)。

| 评估子项 | Mio 现状 | 行业标准/标杆做法 | 评级 | 结论与演进建议 |
|---|---|---|---|---|
| **Workspace vs WorkEnv 分离 + Shadow-Git + Worktree** | 目录严格分离；Rust 独立 bare 仓 Shadow-Git + 外部 Worktree | arXiv:2512.12806 事务快照 + Claude Code `--worktree` | ✅ 领先 | 设计干净，规避了 Cline `.git_disabled` 污染；建议 Worktree 开启 `extensions.worktreeConfig` 与 `.worktreeinclude`，并防 `.git/hooks` 写入 |
| **Linux `bwrap`（主）+ Landlock V5（退）** | Landlock 断网 Fail-Closed 准确防 UDP 盲区；但 `bwrap --ro-bind / /` 暴露非敏感 `$HOME` 且无 `seccomp` | Codex `bwrap` + `seccomp` + 空 `tmpfs` 根 + 仅白名单挂载 + 只读 `.git/hooks` | ⚖️ 合理取舍 | 建议 `bwrap` 改为 `tmpfs` `$HOME` + 补 `seccomp` 禁 `ptrace`/`io_uring_*` + 只读 `.git/hooks` |
| **Windows AppContainer + Low-IL 回退** | AppContainer + Job 优秀；Low-IL 回退未拦 `sandboxNetwork="deny"` | Microsoft：Low-IL 不拦读和网；推荐 LPAC + SID/ACL 生命周期清理 | ❌ 存在缺陷 | `sandboxNetwork="deny"` 下必须**拒绝 Low-IL 回退**，并增设孤儿 SID/ACL 启动回收防 Codex 同款泄漏 |
| **Android PRoot 严格沙箱断网** | 可写 `/etc/resolv.conf` + 共享宿主机网络栈 | PRoot 非安全边界；Android 15+/16+ 真隔离路径为 AVF/pKVM | ❌ 存在缺陷 | 禁止把 PRoot 断网宣称为物理网络隔离；短期改只读 `resolv.conf` + `seccomp` 禁 `AF_INET`/`AF_INET6` 或如实 Fail-Closed，中期评估 AVF |
| **二元网络策略（`inherit`/`deny`）** | 无域名白名单代理模式 | Claude Code `sandbox-runtime` 宿主 CONNECT/SNI 代理 | ⚖️ 合理取舍 | 中期增加第 3 档 `sandboxNetwork="proxy"`，让 `npm`/`cargo`/`pip` 无需退回全放开 `inherit` |

---

### D5 · LLM 协议适配、多模态创作与语音通道
- **参考标准与学术基线**：[OpenAI Responses API](https://platform.openai.com/docs/api-reference/responses) & [Reasoning Guide](https://platform.openai.com/docs/guides/reasoning)（`store: false` 原样回放 `encrypted_content`，跨负载均衡节点可能验签失败）；[Anthropic Prompt Caching](https://docs.anthropic.com/en/docs/build-with-claude/prompt-caching)（`tools → system → messages` 严格三级 + `5m`/`1h` TTL）& [Extended Thinking](https://docs.anthropic.com/en/docs/build-with-claude/extended-thinking)（开 thinking 禁 `temperature`/`top_p`/`top_k` 与 `tool_choice: any/tool`，原样回放 `redacted_thinking` 与 `pause_turn`）；[Gemini Thought Signatures](https://ai.google.dev/gemini-api/docs/thought-signatures)；2026 KV-Cache 论文 [CacheWise](https://arxiv.org/abs/2606.16824) / [AKV](https://arxiv.org/abs/2610.28577)；[OpenAI Realtime API](https://platform.openai.com/docs/guides/realtime) / [LiveKit](https://docs.livekit.io/agents) / [Pipecat](https://github.com/pipecat-ai/pipecat)；[ComfyUI](https://github.com/comfyanonymous/ComfyUI)。

| 评估子项 | Mio 现状 | 行业标准/标杆做法 | 评级 | 结论与演进建议 |
|---|---|---|---|---|
| **四大原生线协议 + 思考签名 + 软着陆** | 保留各厂商原生块而非压平到 OpenAI 代理 | Vercel AI SDK / LiteLLM 统一趋势：原样透传厂商思考块 | ✅ 领先 | 方向极对；立刻修掉 Rust `pause_turn` 丢块死循环与 JVM Claude `temperature`/`signature_delta` 覆写虫，给 Responses 加跨节点验签失败去块重试兜底 |
| **`MAX_HISTORICAL_IMAGES = 6` 滑窗逐出** | 超过 6 张每轮滑窗删第 1 张 | Manus / AKV (arXiv:2610.28577)：前缀滑窗删旧图每轮击穿 KV-Cache | ⚖️ 合理取舍 | 改为**批量滞回逐出**（如满 10 张一次性清到 4 张或随 L2/L3 边界清理），避免第 7 图后轮轮失效缓存 |
| **`180s` 首字节 / `180s` 流空闲超时** | 两阶段共用 `180s` | 首字节/思考阶段长等（`180s`），见首字后收紧空闲超时（`60–90s`） | ✅ 对齐 | 建议拆分“见可见字前 `180s`”与“流式输出中 `60–90s`”更快发现半开死连接 |
| **ComfyUI 与多模态语音** | JVM 完整 Canvas 编译器 vs Rust 模板替换；REST 按句 TTS | ComfyUI 无服务端 UI 编译器；流式子句 WS TTS（~1s）与 Realtime S2S（~0.3s） | ⚠️ 双核漂移 | 将 ComfyUI 图编译器与 AST 参数注入迁入 `core-rs`；语音演进方向为首句按子句切分 + 可选 Realtime/Gemini Live |

---

### D6 · 提示词组装、宏/正则管线与三层上下文漏斗
- **参考标准与学术基线**：Chroma [*Context Rot*](https://research.trychroma.com/context-rot)（2025，1M 窗口模型在 **~113K** 已显著退化）；NVIDIA [*RULER*](https://arxiv.org/abs/2404.06654)（COLM 2024，半数模型过 32K 失守）；[*NoLiMa*](https://arxiv.org/abs/2502.05167)（ICML 2025，32K 普遍跌破 50%）；JetBrains & TUM [*The Complexity Trap*](https://arxiv.org/abs/2508.21433)（NeurIPS 2025 Workshop：84% 为工具输出；**保留最近 `M=10` 轮的观察遮蔽**成本减半且胜/平摘要，而 **LLM 摘要引起 +15% 轨迹拉长**，混合策略再省 7–11%）；Anthropic [*Context Editing*](https://platform.claude.com/docs/en/build-with-claude/context-editing)（默认 100K 触发 `clear_tool_uses` 留 5 条）& [*Compaction*](https://platform.claude.com/docs/en/build-with-claude/compaction) & [*Token Counting*](https://platform.claude.com/docs/en/build-with-claude/token-counting)；[`AGENTS.md`](https://agents.md/)（Linux Foundation AAIF）；[Claude Code Memory](https://code.claude.com/docs/en/memory)（`MEMORY.md` 限 200 行 / 25KB）。

| 评估子项 | Mio 现状 | 行业标准/标杆做法 | 评级 | 结论与演进建议 |
|---|---|---|---|---|
| **有效窗口软顶 `400K`（L2 220K / L3 300K）** | 双核 `400K`（兜底 Rust 128K / JVM 262K） | Chroma 退化拐点 ~113K；Anthropic 100K 清理工具输出 | ⚖️ 偏高待调 | **400K 软顶比实证退化拐点高出 2–3×**；建议默认软顶收紧至 **`160K–200K`**（可按模型配置），双核兜底统一 `128K` |
| **L2 观察遮蔽 vs L3 摘要顺序** | Rust 55% 遮蔽（留尾 4 条）→ 75% 摘要；**JVM 55% 先跑 LLM 摘要、80% 才清工具** | *The Complexity Trap*：必先观察遮蔽（**留 `M=10` 轮**）再摘要；JVM 复用同模型 KV 内联摘要优秀 | ❌ JVM 倒置 / ⚠️ 漂移 | 把 JVM 改回先遮蔽后摘要；把 Rust 保留窗口从 **4 条放宽到 8–10 轮**并豁免近期报错输出；将 JVM 同模型 KV 复用内联摘要移入 Rust |
| **宏求值范围与前缀稳定** | 双核对用户消息也求值宏；动态宏靠前破坏缓存 | OWASP LLM01 禁对不可信用户输入求值模板；动态变量后置保 KV-Cache | ❌ 安全/缓存隐患 | 严禁对用户/工具正文跑 Macros 2.0；将 `{{time}}`/`{{random}}` 隔离至后缀动态块 |
| **启发式 Token 估算** | `CJK=1`，`Latin=⌈n/4⌉`，漏算工具 Schema/图片 | 结合上轮厂商返回的真实 `usage.input_tokens` 动态校准或 `tiktoken` / `count_tokens` | ⚖️ 合理取舍 | 利用每轮真实 `input_tokens` 做滑动校准系数并计入工具 Schema 与图片 Token，防误判触发点 |

---

### D7 · 会话模型、单轨时间线、SSE 事件总线与可观测性
- **参考标准与学术基线**：WHATWG [SSE Standard](https://html.spec.whatwg.org/multipage/server-sent-events.html)（`Last-Event-ID`）；IETF [RFC 6902 JSON Patch](https://datatracker.ietf.org/doc/html/rfc6902)；[OpenTelemetry GenAI Semantic Conventions](https://opentelemetry.io/docs/specs/semconv/gen-ai)（`gen_ai.provider.name`、`invoke_agent`、`execute_tool`、MCP 追踪）。
- **主流开源标杆**：[Vercel AI SDK UI Message Stream](https://ai-sdk.dev/docs/ai-sdk-ui/stream-protocol)；[AG-UI Protocol](https://docs.ag-ui.com)（Snapshot + Delta Patch）；[OpenCode](https://github.com/opencode-ai/opencode)（多客户端 SSE 总线）；[LangGraph](https://github.com/langchain-ai/langgraph) & [Temporal](https://docs.temporal.io/)（超步持久化恢复）。

| 评估子项 | Mio 现状 | 行业标准/标杆做法 | 评级 | 结论与演进建议 |
|---|---|---|---|---|
| **单连接 SSE + `PartPatch(base_rev/rev)` + 0ms 升格 + Blob 外置** | 1024 槽环 + 32 作用域 + `>131K` 内容寻址外置 | WHATWG SSE + Vercel AI SDK + AG-UI Snapshot+Delta | ✅ 领先 | 架构极为现代化；建议高频 `PartPatch` 合并 `30–50ms` 或支持按会话降级 `Invalidate(SESSION)` 防 12 子代理打爆 1024 全局环 |
| **线性槽位版本 vs 完整 DAG 树** | `(slot_id, version_index, is_selected)` | ChatGPT/Claude 用 `parent_id`/`children[]` DAG | ⚖️ 合理取舍 | 极度契合 Mio 单轨线性 UI 与 O(N) 上下文切片，配合 `fork` 会话即可覆盖深分支需求 |
| **可观测性（`FlowTelemetryHub` + JSONL）** | 自研 12 模块 × 31 端口数据流 + 本地 JSONL | **OpenTelemetry GenAI (`gen_ai.*`)** 跨代理/MCP 分布式追踪 | ❌ 互操作缺口 | 保留轻量本机 `FlowHub` 给 UI，但底层补充可选 OTel `gen_ai.*` `trace_id`/`span_id` 导出以打通父→子代理→MCP 全链路耗时/成本归因 |

---

### D8 · 子代理编排、长期目标与后台自动化调度
- **参考标准与学术基线**：UC Berkeley [**MAST**（*Why Do Multi-Agent LLM Systems Fail?*）](https://arxiv.org/abs/2503.13657)（arXiv:2503.13657，1,600+ 轨迹显示 41%–86% 多代理失败源于规范/协调/终止验证缺陷 FC1–FC3）；Anthropic 明确终止条件原则；[Google A2A](https://github.com/a2aproject/A2A)（跨平台 Agent 协议）；[Zed/JetBrains ACP](https://agentclientprotocol.com)（IDE↔Agent 协议）；[Temporal Schedules](https://docs.temporal.io/)（`overlapPolicy` + `catchupWindow`）；[Android WorkManager](https://developer.android.com/develop/background-work)。

| 评估子项 | Mio 现状 | 行业标准/标杆做法 | 评级 | 结论与演进建议 |
|---|---|---|---|---|
| **子代理（`depth<=3` / `12`/父）+ Worktree + RAII** | `SUBAGENT` 复用会话表 + 独立 Worktree + RAII 槽守卫 | Claude Code 子代理 + `--worktree` | ✅ 领先（补树总额度） | 3 层 × 12 理论最多可生 **$1{,}884$ 个子代理**；须补**根会话总子代理上限（如 24）与总 Token 预算**，并把 JVM 异步回执扇出与 `SubagentStallMonitor` 移入 Rust |
| **`Goal.max_turns = 0` 默认无上限** | 双核默认无轮次上限 | Anthropic 强制终止条件 + OpenAI Agents SDK 默认 `10` + MAST FC3 警告 | ❌ 设计缺陷 | 无人值守目标极易烧爆账单；建议**默认有限上限（如 25–50 轮）+ 可选显式解锁无限**，并支持独立完成验证钩子 |
| **自动化调度与 Doze `/automations/tick`** | 7 类触发器 + 并发 4 + Doze 即刻唤醒 | Temporal `overlapPolicy` (`Skip`/`BufferOne`/`CancelOther`) + `catchupWindow` | ⚖️ 合理取舍 | Doze 唤醒设计务实；应补齐每任务显式 `overlapPolicy` 与 `catchupWindow` 防止长休眠唤醒风暴，并补 Rust Cron 真 DST 支持 |

---

### D9 · 知识库（RAG）与两层长期记忆系统
- **参考标准与学术基线**：Anthropic [*Contextual Retrieval*](https://www.anthropic.com/news/contextual-retrieval)（上下文嵌入+BM25+RRF+重排降失败率 **67%**）；Jina AI [*Late Chunking*](https://arxiv.org/abs/2409.04701)；Chroma [*Evaluating Chunking Strategies*](https://research.trychroma.com/evaluating-chunking)（200–400 Token 低重叠精度高 3.7×）；Cormack et al. [RRF（SIGIR 2009，`k=60`）](https://dl.acm.org/doi/10.1145/1571941.1572114)；[SQLite FTS5 规范](https://sqlite.org/fts5.html)（`trigram` 不支持 <3 字查询）；[`sqlite-vec`](https://github.com/asg017/sqlite-vec) vs [`USearch`](https://github.com/unum-cloud/usearch)（10K–50K 向量拐点）；[CoALA](https://arxiv.org/abs/2309.02427)、[Letta/MemGPT](https://arxiv.org/abs/2310.08560)、[Mem0](https://arxiv.org/abs/2504.19413)（`ADD`/`UPDATE`/`DELETE`/`NOOP`，LoCoMo +26%）、[Zep/Graphiti](https://arxiv.org/abs/2501.13956)（双时态软失效）、[HippoRAG](https://arxiv.org/abs/2405.14831)、[A-MEM](https://arxiv.org/abs/2502.12110)。

| 评估子项 | Mio 现状 | 行业标准/标杆做法 | 评级 | 结论与演进建议 |
|---|---|---|---|---|
| **字符分块（Rust 600/80 vs JVM 800/160）** | 按字符切分，无文档标题上下文前缀 | Chroma 200–400 Token 低重叠 + Contextual Retrieval | ⚠️ 漂移 + 中英偏斜 | 字符分块造成 **4× 中英体积偏斜**（800 字=英文 200 Token / 中文 800 Token）；改按 **300–400 估算 Token** 统一分块，并为每块零成本拼 `[文档名 > H1 > H2]` 前缀 |
| **FTS5 CJK 分词 + 零分配流式 BLOB Top-K + RRF `K=60` + Rerank** | Rust FTS5 1+2-gram + `f32` BLOB 零分配流式 Top-K；JVM Android USearch ANN `>=10K` | SQLite FTS5 规范 + `sqlite-vec`/USearch 10K–50K 拐点 + Cormack `k=60` | ✅ 领先 | 避开了 FTS5 `trigram` 搜 2 字中文 0 命中陷阱且 50K 内极快；优化点：**≥2 字查询仅查 bigram** 降单字噪音，Rust 补 `>=25K–50K` 可选 USearch ANN |
| **双层 `memory.db` + SHA-256 `if_version` CAS** | `GLOBAL`/`WORKSPACE` × `PROFILE`/`COMPREHENSIVE` + 乐观锁 + `48 KiB` 常驻预算 | Letta/MemGPT 核心块 + Claude Code `MEMORY.md`（限 25KB） | ✅ 架构领先（预算偏宽） | SHA-256 乐观锁领先绝大多数开源记忆框；但 `48 KiB` 常驻记忆 + `48–64 KiB` `AGENTS.md` 叠加中文首轮可吃掉 **25K–45K Token**，建议收紧常驻预算至 `16–24 KiB` |
| **自动记忆提取（JVM 增量代理 vs Rust 6 条 JSON 直覆写）** | JVM 有游标/血缘/遗忘/隔离代理；Rust 盲扫 6 条直覆写且提示词打架 | Mem0 检索对比后输出 `ADD`/`UPDATE`/`DELETE`/`NOOP` + Zep 软失效 | ❌ Rust 严重退化 | P0 按 Mem0/JVM 模式重构 Rust `memory_extractor`：增量游标 + 先读已有记忆 + `if_version` CAS + 尊重 `forgotten` 血缘 |

---

### D10 · Agent Plugins 1.0.0、统一技能与 MCP 扩展
- **参考标准与学术基线**：[MCP 规范](https://modelcontextprotocol.io)（`2025-03-26` Streamable HTTP & OAuth 2.1 + [RFC 9728](https://datatracker.ietf.org/doc/html/rfc9728)/[8414](https://datatracker.ietf.org/doc/html/rfc8414)/[7591](https://datatracker.ietf.org/doc/html/rfc7591)/[8707](https://datatracker.ietf.org/doc/html/rfc8707) → `2025-11-25` OIDC/CIMD → `2026-07-28` 无状态 HTTP）；[MCP Apps (`ext-apps`)](https://github.com/modelcontextprotocol/ext-apps)；[MCP Tasks](https://modelcontextprotocol.io)；Final [SEP-2640 (`ext-skills`)](https://github.com/modelcontextprotocol/ext-skills)；[`agentskills.io`](https://agentskills.io)；[`agent-plugins.org`](https://agent-plugins.org)。
- **插件沙箱安全基线**：[Node.js `--permission`](https://nodejs.org/api/permissions.html)（**官方明示不是抵御恶意代码的安全沙箱**）；[QuickJS-NG](https://github.com/quickjs-ng/quickjs)（C 运行时 2026 仍有堆溢出/UAF CVE，进程内运行威胁主进程凭据）；[Android Jetpack `JavaScriptSandbox`](https://developer.android.com/reference/androidx/javascriptengine/JavaScriptSandbox)（独立隔离进程 V8）；[Wasmtime](https://docs.wasmtime.dev/) / [Extism](https://extism.org/)（线性内存+燃料/Epoch 中断工业级隔离）。

| 评估子项 | Mio 现状 | 行业标准/标杆做法 | 评级 | 结论与演进建议 |
|---|---|---|---|---|
| **Agent Plugins 1.0.0 + 4 合 1 技能 + SEP-2640** | Rust 全面对齐；JVM 停留在旧 `manifest.json` 且无 SEP-2640 | `agent-plugins.org` + `agentskills.io` + Final SEP-2640 | ✅ Rust 领先 / ❌ JVM 掉队 | 开放生态选型眼光超前；须迁移 JVM `PluginManager` 或明确收敛主核并下线双套解析器 |
| **MCP 能力矩阵分裂** | Rust 有 Prompts/Resources/SEP-2640/Stdio；JVM 有 `2026-07-28`/MCP Apps/MCP Tasks/分页 | 统一支持 `2025-11-25`/`2026-07-28` + Apps + Tasks + RFC 8707 受众绑定 | ⚠️ 严重漂移 | P0 将 MCP Apps `_meta.ui`/CSP、MCP Tasks、`tools/list` 分页、无状态 HTTP 与 RFC 8707 补齐到 Rust 真核 |
| **JS 沙箱边界（进程内 QuickJS & Node `--permission`）** | Rust 进程内嵌 C QuickJS；JVM 桌面用 Node `--permission` | Node 官方明示非沙箱；不可信脚本须**进程外隔离或 WASM (Wasmtime/Extism)** | ❌ 安全边界缺陷 | 短期锁紧 QuickJS-NG 禁字节码并评估把不可信插件迁出至无密钥子进程；中长期以 **Wasmtime/Extism** 统一跨端插件沙箱 |

---

### D11 · 5 库 SQLite 基线、一致备份与多节点隔离
- **参考标准与学术基线**：[SQLite WAL](https://sqlite.org/wal.html) / [PRAGMA](https://sqlite.org/pragma.html) / [`VACUUM INTO`](https://sqlite.org/lang_vacuum.html)（`synchronous=NORMAL` 崩溃安全；`quick_check` 跳索引校验，导入包需全量 `integrity_check`）；[Android Room](https://developer.android.com/training/data-storage/room)（`room_master_table.identity_hash` 强校验）；[NIST SP 800-38D](https://csrc.nist.gov/pubs/sp/800/38/d/final)（AES-GCM 96-bit 唯一 Nonce + AAD 绑定）；[OWASP File Upload Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/File_Upload_Cheat_Sheet.html)（Zip Slip + 软链 + 解压体积/压缩比 Zip-Bomb 防护）；[RFC 5861](https://datatracker.ietf.org/doc/html/rfc5861)（SWR）。

| 评估子项 | Mio 现状 | 行业标准/标杆做法 | 评级 | 结论与演进建议 |
|---|---|---|---|---|
| **3 库 Room v1 字节互通 + 零破坏性清库 + L0–L3 SWR** | `mio`/`knowledge`/`memory` 字节兼容；`usage`/`runtime` 仅 JVM | SQLite WAL + Room identity hash + RFC 5861 按节点隔离 | ✅ 领先（补双核 5 库对齐） | 补齐 Rust `memory.db` `FK=ON`、消除 `open_in_memory()` 静默退化，明确 `usage.db`/`runtime.db` 是否纳入 Rust |
| **ZIP v3 备份与恢复** | Rust Android `temp_dir` 崩溃、全内存、缺 Zip-Bomb 校验、跨核双向失败 | 流式 `VACUUM INTO`（至 `data_dir`）+ OWASP Zip-Bomb 防护 + 恢复期 `integrity_check` + 回滚日志 | ❌ 高危缺陷 | P0 统一双核 ZIP v3 规范（允许空段、统一路径、流式解压+ZipGuard+`integrity_check`+暂停媒体任务），修 Rust `temp_dir()` |
| **`enc:v1:` AES-256-GCM 凭据加密与换机可移植性** | Rust 失败关闭；JVM 失败降级明文；换机无密钥导出方案 | NIST SP 800-38D（CSPRNG Nonce + AAD）+ 备份可选口令包裹导出 | ⚠️ 风险缺口 | 修 JVM 加密失败回退明文 + 补加密 `vercel_gateway_api_key`/`hanime_cookie`；为 `enc:v2:` 预留 AAD 与可选口令导出 |

---

## 第四部分：分阶段演进路线图（可执行排期）

1. **第一波 · P0 止血（安全漏洞、跨核崩盘与数据损坏）**：
   - **安全**：① Rust `shell:{first_word}` 替换为 `tree-sitter-bash` + PowerShell 失败关闭解析；② 双核统一传输层 SSRF / 私网 IP / 跳转复验守卫；③ Rust 工具分发补 `offeredToolNames` 准入拦截 + `120s` 超时 + `resolve_approval` 卡片校验 + `config_patch` 自提权封禁 + `memory_*` 移除 `scope_id` 越权；④ JVM 修插件 `confirmHighRisk`、密钥脱敏、域名白名单、`ApiKeyCipher` 失败关闭；⑤ 修 Android PRoot 断网假象、Win Low-IL 断网绕过与 Rust `web_auth` 1024 清表漏洞。
   - **跨核崩盘与数据**：⑥ 对齐 `mcp_app`/`hook` JSON 鉴别键与 `DOOM_LOOP_TRIPPED` `RunState`；⑦ 修 Rust `backup.rs` `temp_dir()`、Zip-Bomb、流式打包与跨核 ZIP v3 互导；⑧ 修 Rust Steer 分段 `current_reply_id`/`created_at`/`rev`、`cancel_on_job_id` 大小写、视频 CDN 漏 Key、`pause_turn` 丢搜索块、`MioApp.onTrimMemory` 阈值写反与 `FileWindowedTextSource` 编码名错配。
2. **第二波 · P1 双核收敛与上下文/记忆提效**：
   - 统一上下文漏斗：**默认软顶收紧至 `160K–200K`**，JVM 55% 改零成本遮蔽（留 8–10 轮），修 Rust L2 遮蔽后预算重算与 JVM `MemoryPoolBuilder` UTF-8 字节截断，把 JVM `CompactionBreaker` 与同模型 KV 复用内联摘要对齐双核；历史图片改批量滞回逐出保 KV-Cache。
   - 补齐 Rust **并发只读工具批（`Semaphore(6)`）**、**异步 `require_result` + `SubagentStallMonitor`**、**Mem0 风格增量记忆提取**、**MCP `2026-07-28`/Apps/Tasks/分页/RFC 8707**、**ComfyUI Canvas 编译器**与**全仓脏入参四件套**（升级入 `tools/` 静态门禁）；为 `Goal.max_turns` 与子代理树设默认安全预算；双核分块改按 **300–400 估算 Token + 标题路径前缀**。
3. **第三波 · P2 架构代际升级**：
   - 插件不可信执行迁出至**进程外无密钥沙箱或 Wasmtime/Extism WASM**；Linux `bwrap` 加 `seccomp` + 只读 `.git/hooks`，桌面增 `sandboxNetwork="proxy"` 本地域名代理，Android 15+/16+ 评估 AVF/pKVM；`FlowTelemetryHub` 接可选 **OpenTelemetry `gen_ai.*`** 导出；语音探索首句按子句流式切分与 Realtime/Gemini Live 通道。
