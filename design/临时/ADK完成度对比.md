# Google ADK Kotlin × MineChat 完成度对比（源码级）

> v1（2026-11-02，用户令「拉 ADK 源码看他们完成度，对比我们，留作参考」）。
> 取证：`google/adk-kotlin` main 浅克隆（2026-11-02 = 1.5.0 发布态，2026-10-28）+ Maven metadata + 1.5.0 sources jar（core / core-android）；MineChat 侧 = 本仓库代码盘点（.kt 文件数）+ `architecture.md`。
> 本档 = 调研参考档案（临时区），**不构成施工指令**；克隆住会话级临时目录，复拉命令见 §6。

---

## §0 一句话结论

- **ADK = 广而齐的框架**：18 个 Gradle 模块、core 生产 ~456 文件 + 测试 ~322 文件（0.7:1 的工程纪律）、TODO/FIXME 仅 28 文件；能力面从执行/编排/服务/互操作/端侧/观测全铺开，5 个月 19 个版本高速迭代。但图编排、Live、AppFunctions 消费端仍是 experimental。
- **MineChat = 深而专的运行器+应用**：Run 调度/恢复对账/inbox/goal/审批四闸/proot 沙盒/ST 提示词管线，都是 ADK 没有或不做的产品级语义；但**图编排、结构化 Agent、A2A、AppFunctions 消费端、端侧模型**五块是空白。
- **重叠区（Session/Memory/Artifact/Environment）双方各自实现、语义不同**——接 ADK 的件 = 双存储双真相，不建议。
- **有效用法**：ADK 当**设计参照**（§3 排序），不当运行时依赖。

---

## §1 ADK 侧盘点（1.5.0，2026-10-28）

### 1.1 规模与工程纪律

| 指标 | 值 |
|---|---|
| Gradle 模块 | 18（core / testing / processor / webserver / integrations{spring,anthropic,openai,bigquery} / a2a / firebase / mlkit / litertlm + 5 个 examples） |
| core 生产文件 | ~456（commonMain 345 + commonJvmAndroidMain 47 + jvmMain 44 + androidMain 20） |
| core 测试文件 | ~322（commonTest 214 + jvmTest 54 + commonJvmAndroidTest 30 + androidHostTest 17 等） |
| TODO/FIXME | 仅 28 个文件 |
| commonMain 包 | 27 个：agents / workflow / runners / sessions / memory / artifacts / tools / skills / environment / summarizer / plugins / auth / retry / callbacks / events / telemetry / … |
| 发布节奏 | 0.1.0（2026-05-21）→ 1.0.0 GA（2026-09-07）→ 1.5.0（2026-10-28）：5 个月 19 版 |

### 1.2 能力面清单（按成熟度分档）

**GA（1.0.0 起）**

| 能力 | 内容 |
|---|---|
| Agents | LlmAgent（1.5.0 加 CHAT/TASK/SINGLE_TURN 模式）、SequentialAgent / ParallelAgent / LoopAgent、transfer_to_agent、isolation scopes、LlmCallsLimit 限流异常 |
| Tools | FunctionTool / @Tool KSP 零反射、长任务 + 可恢复工具（4 个示例形态）、AgentTool（Agent 当工具）、MCP（JVM+Android 共享 toolset）、Environment 工具组（read/write/edit_file + exec）、GetUserChoice / ExitLoop / TaskCompleted 内置工具 |
| Sessions | InMemory / **Room（Android：sessions+events+state 过进程死亡/重启）** / VertexAi；BufferedSessionService 写缓冲 + 读缓存 |
| Memory | InMemory / **AppSearch（Android 语义检索）** / Vertex RAG / Vertex MemoryBank + load_memory / preload_memory 工具 |
| Artifacts | InMemory / File（版本化目录 + 原子发布）/ GCS |
| HITL | pause / confirm / resume + session resumability（pause/serialize/restore 活动交互） |
| 压缩 | EventCompactor 三模式：滑动窗 / **token 阈值** / LLM 摘要（summarizer 包 7 文件） |
| Plugins | GlobalInstruction / Logging / ReflectAndRetryTool / SaveFilesAsArtifacts |
| 其他 | Retry + ExponentialBackoff、OTel telemetry、BigQuery 生命周期分析、auth 全家（API key/OAuth2/OIDC/PKCE）、Java interop（Future/Publisher） |

**Experimental（源码注解核实）**

| 能力 | 规模 | 注解 |
|---|---|---|
| Workflow 图编排 | 29 文件全量（DSL/Route/JoinNode/ParallelWorker/RequestInput/ResumeScan/GraphValidation） | `@ExperimentalWorkflowApi`，99 文件涉及 |
| Live 双向流 | LiveRun / LiveRequestQueue / GeminiLiveConnection / AudioCacheManager | `@Experimental` |
| AppFunctionsToolset（消费端） | androidMain 5 文件 | `@ExperimentalAppFunctionsFeature`；androidx.appfunctions 为 compileOnly，需 Android 16 |

**没有 / 很薄（与我们对照）**

- 无提示词注入 DSL（只有 Instruction + GlobalInstructionPlugin）——ST 四件套对面是空白；
- 无消息树 / 分叉 / 重生成（会话 = 事件流，非树）；
- 无 inbox/steer、无 goal 续跑、无 app 级 run 恢复对账——Runner 只有 invocation 级 resumability；
- 无沙盒容器（Environment = JVM LocalEnvironment 文件 IO+命令执行；**Android 端无对应物**）；
- 审批：有工具级 action confirmation，无我们四闸（pre-step/request/pre-execute/post-execute）那种覆盖请求拦截的统一拦截面 + fail-closed + 注册表出口策略。

### 1.3 示例与测试资产

- JVM 示例 56 文件：workflow 13 个 + hitl 2 + longrunning 4 + skills 3 + sessions 3 + transfer / mcp / compaction 2 / telemetry / a2a / caching / callbacks / environment …
- Android 示例 19 文件：**LiteRT-LM 端侧带工具调用聊天** / ML Kit / Firebase / RoomSession / Skills 资源包；
- `testing` 模块作为独立构件发布（DummyAgent / DummyLiveModel / TestSession / TestInvocationContext）——测试基建本身是产品的一部分。

---

## §2 MineChat 侧盘点（同一坐标系）

量化（2026-11-02，.kt 文件 main/test）：

```
core:domain 228/76 · feature:chat 276/51 · core:workenv 77/26 · core:repository 56/23
core:network 53/23 · core:tools 45/14 · core:memory 33/10 · core:agent 21/10
core:model 60/6 · core:kernel 13/5 · core:knowledge 20/3 · core:session 7/2
```

逐维对比（裁决只对 harness 相关维度负责；UI 不是「赢」，是定位不同）：

| # | 维度 | MineChat | ADK 1.5.0 | 裁决 |
|---|---|---|---|---|
| 1 | Run 调度生命周期 | kernel P1–P10：排队/同会话串行/取消/observe/落盘/启动对账/goal 续跑/inbox | Runner（runAsync/resume/cancel） | **我们领先**（app 级语义）；ADK 有 invocation 级恢复互补 |
| 2 | 执行循环 | AgentLoop（回合/步/工具/四闸/inbox 两队列） | LlmAgent turn loop | 平手，形态不同 |
| 3 | 图编排 | 无 | experimental 29 文件 | **ADK 领先**（但 experimental） |
| 4 | 结构化 Agent | 无（goal 续跑 ≈ LoopAgent 弱近似） | Sequential/Parallel/Loop | **ADK 领先** |
| 5 | 提示词管线 | ST 四件套 + 宏引擎 + golden 逐字节对拍 | Instruction + GlobalInstructionPlugin | **我们独有** |
| 6 | 消息面 | 消息树/分叉/重生成/版本/乐观 UI | 会话事件流 | 我们独有（应用需求）；其事件流模型可借鉴 |
| 7 | 工具面 | catalog/四闸 fail-closed/只读并行批/workenv 十四件套/memory_*/search_knowledge | Toolset 生态 + 长任务 + AgentTool | 各有所长：我们审批+沙盒深，ADK 生态广（Search/Maps/UrlContext/Vertex 工具） |
| 8 | 沙盒 | workenv L0–L2（proot Linux/bg 四件/原生危险模式） | Environment（JVM only） | **我们数量级领先** |
| 9 | 记忆 | memory.db 三域 + 整理进度 + dream 调度 + 现场卡 | MemoryService 四实现 | 语义不同，互有参考价值 |
| 10 | 知识 RAG | knowledge.db 端侧全链（切块/嵌入/余弦/精排） | Vertex RAG（云端） | 端侧我们领先，云端 ADK 领先 |
| 11 | 持久化恢复 | KernelStore 启动对账 + session-log 逐字节重放 | RoomSessionService + resumability | **互补**（粒度不同：app 级 vs invocation 级） |
| 12 | 上下文压缩 | CompressionPlanner 四门禁 + ToolLoopCompactor 80% 线 | EventCompactor 三模式 | 平手；token 阈值思路可抄 |
| 13 | 技能 | P4 规划未落地（调研已备：`Agent技能加载机制技术文档.md`） | SkillToolset/SkillSource/脚本执行/APK 资源包 | **ADK 领先**，是 P4 现成参照 |
| 14 | 互操作 | MCP 客户端 + AppFunctions 服务端门面 | MCP + AppFunctionsToolset 消费端 + A2A | **ADK 领先**（A2A、消费端我们缺） |
| 15 | 模型面 | 4 协议（OpenAI chat/responses/Google/Claude）+ SSE + 梯度重试 + thinking | Gemini/Claude/ChatCompletions/OpenAI-interop + **LiteRT-LM/MLKit/Firebase** | 云侧平手；**端侧只有 ADK 有** |
| 16 | Live 双向流 | 无（TTS/ASR 单工域） | Live（experimental） | ADK 多一块 |
| 17 | 观测/评测 | netcapture / logcat / KernelDebugReceiver / session-log | OTel + BigQuery + Dev UI（画 workflow 图） | **ADK 领先** |
| 18 | AppFunctions 暴露 | 服务端门面 3 函数（create_chat_session/send_message/cancel_generation） | 无此方向 | **我们独有** |

---

## §3 差距清单（按参考价值排序 = 要抄就抄这些设计，不抄实现）

1. **RequestInput 归一化**——ADK 把 HITL 暂停归一成一次带 `interruptId` 匹配回执的 function call（`adk_request_input`）。我们的审批闸（tools/pre-execute 挂起等放行）是同款形态——往「一切外部输入 = 一次可匹配回执的中断」归一，暂停/审批/图 HITL 三件事共用一套机制。**图编排接入（PAUSED 语义）的地基就是它。**
2. **AppFunctions 消费端**——AppFunctionsToolset 思路：让我们的 Agent 调别的 App 的能力（Android 16 / EXECUTE_APP_FUNCTIONS / compileOnly 版本对齐）。
3. **技能加载**——P4 本来就规划；参照 SkillSource / Frontmatter / 脚本在 Environment 里执行 / APK asset 资源包。
4. **token 阈值压缩**——TokenThresholdEventCompactor（按 token 数触发压缩而非仅按窗口百分比）。
5. **结构化 Agent**——SequentialAgent/LoopAgent 可作图编排落地前的低成本前置（goal 续跑已是 Loop 的弱近似）。
6. **invocation 级 resumability**——远期；session-log 的 JSONL 信封已有底子（node 事件 = 加 type）。

## §4 不抄清单

- **三大存储服务（RoomSessionService / AppSearchMemoryService / FileArtifactService）**：与主库消息树 / knowledge.db / memory.db / workenv 文件面全重复，接入 = 双存储双真相；
- Live（场景不合）、Java interop / webserver / Vertex 全家（云端服务定位）；
- **experimental API 不上生产**（Workflow 等 Kotlin 线脱 experimental 再议）。

## §5 版本与来源口径（本次学到的）

- 版本判定唯一权威 = **Maven metadata + GitHub Releases**；`developer.android.com/ai/adk` 页面滞后（仍写 0.1.0），上过一次当；
- 本机 git 克隆 GitHub 须 `-c http.sslBackend=openssl`——与 ops.md §7 的 curl 同源 schannel `SEC_E_NO_CREDENTIALS` 坑，git 这条为本档补记。

## §6 复拉命令（克隆在会话级临时目录，随清随销）

```
git -c http.sslBackend=openssl -c http.proxy=http://127.0.0.1:7897 -c https.proxy=http://127.0.0.1:7897 clone --depth 1 https://github.com/google/adk-kotlin <目录>
```

优先读：`core/src/commonMain/kotlin/com/google/adk/kt/{workflow,agents,tools,summarizer,skills,plugins}/`

---

## §7 Android 工作环境与生态组件关联（2026-11-02 二次核实）

### 7.1 多轮会话：成立（不是单轮）

Runner 按 session 逐轮追加（同 userId/sessionId 复用），`LlmAgent.includeContents` 控制历史可见性；`CHAT/TASK/SINGLE_TURN` 只是"作为 workflow 节点 / 子代理"时的会话模式（experimental），默认无模式 = 经典多轮 Agent。ML Kit 端侧示例自带多轮文档注释（同 session 复用 + 单轮输入锁）。

### 7.2 Android 工作环境：没有（用户猜测证实）

- `Environment` 接口 + `EnvironmentToolset`（read/write/edit_file + exec）住 commonMain；**唯一实现 `LocalEnvironment` 住 jvmMain（JVM only）**；androidMain 全文件列表（19 文件）**无 environment 包**——无 shell、无 exec、无文件沙盒。
- `SkillToolset` 标 `@ExperimentalEnvironmentApi`，**脚本执行依赖 Environment**；Android 技能示例（WizardApprenticeAgent）只用 `AssetSkillSource` 读 APK assets 里的技能 frontmatter/资源——**定义可读、脚本不可跑**。
- Android 的"原生触达"只有三条：AppFunctionsToolset（调他 App 函数）+ AndroidMcpToolset（MCP 客户端已接 Android）+ Room/AppSearch/AssetSkills。
- 与我们 workenv L0–L2 **零对应物**。物理原因注记：Android 应用沙箱禁 exec（W^X），ADK 的 Environment 模型在 Android 本就难以直接落地；proot 是绕过该限制的深水区工程，ADK 没做。

### 7.3 组件关联雏形：四类接缝（雏形存在，形态清晰）

| 接缝 | 机制 | 对我们的含义 |
|---|---|---|
| **App 容器** | `apps/App.kt`：appName + rootAgent **或 rootNode**（`NodeViewAgent` 包裹图）+ plugins + resumability + compaction + contextCache | **agent 树与图编排在 App 层统一**——这就是"执行器接口"的 Google 形状参照 |
| **A2A** | `BaseRemoteA2AAgent` **继承 BaseAgent**——远端 Agent 是本地 Agent 树一等成员（可当 subAgent / 可 transfer）；AgentCardResolver 发现；消费侧 commonJvmAndroidMain（Android 可用），**暴露侧 jvmMain only** | Android 只能当 A2A 客户端；接缝 = BaseAgent 继承点 |
| **Toolset 面** | AppFunctions（androidMain）/ MCP（AndroidMcpToolset 已接）/ Skills（AssetSkillSource）/ Environment（JVM only） | 能力接入的统一形状 = Toolset |
| **Plugin 面** | GlobalInstruction / Logging / ReflectAndRetry / SaveFilesAsArtifacts 挂 App 级 | 横切关注点的统一形状 = Plugin |

**A2UI 例外**：adk-kotlin 仓库**零 a2ui 引用**——A2UI 是独立 Jetpack 库（androidx a2ui / a2ui-compose），消费 A2UI 协议载荷做 Compose 原生渲染；**ADK-Kotlin 侧绑定（a2ui_core / a2ui_agent）尚非一等公民**（a2ui-project 有社区 issue 在向官方要，samples 是社区形态）。A2UI 与 ADK 的耦合在协议层与文档层，不在 adk-kotlin 代码层。

### 7.4 对 P7/执行器接口的映射收益

- ADK 的 `App`（rootAgent 或 rootNode + 事件/恢复/压缩/缓存配置）就是"执行器 + 运行配置"的容器形态——我们 RunExecutor 注册表设计时可对齐这个心智模型（形状自主，语义对齐）；
- A2A 的 BaseAgent 继承接缝印证：**互操作组件进核心的方式 = 实现核心接缝接口**，与我们"适配器实现 RunExecutor"同构。
