# CLAUDE.md — MineChat 项目架构约定

> 本文件是项目的**唯一架构约定**，每次开工自动加载。
> 新增任何代码前先查本文件确认归属；放错位置 = 违规，需纠正。

---

## 1. 项目定位

**MineChat = SillyTavern 兼容的 AI 角色扮演聊天客户端**（Android / Kotlin / Jetpack Compose）。

核心链路：用户输入 → 提示词管线拼装 prompt → SSE 流式请求 → 逐字累积渲染 → 落库（消息树/可重生成）。

### 1.1 ST 接入边界（铁律）

**MineChat 对 SillyTavern 的接入范围仅四件：预设、正则脚本、世界书、角色卡（V2）。**

- 其余 ST 功能 / 官方扩展（包括但不限于：ST 的向量存储/RAG 扩展、摘要 summary、作者附言、群聊等）**一律不接、一律不超**。
- 四件套之内也只取**提示词拼装（注入）逻辑**：ST 的生成类型（normal/continue/impersonate/swipe/regenerate/quiet）及其配套的触发器过滤（injection_trigger）、禁止覆盖（forbid_overrides）**永不适配、永不接线**——此二字段仅在模型/存储层保留做预设导入导出往返保真，管线不消费、UI 不露出（条目编辑器「其他」页签已铲除，2026-09-18）。
- MineChat 原生自增能力（如 RAG 检索）走**自有通道**（如显式工具调用），**不模仿** ST 扩展的机制、不隐式注入 prompt 管线、不碰四件套语义。
- **宏引擎 = 四件套基础设施**（裁定 2026-09-20）：角色卡/世界书/预设/正则脚本的文本在消费前普遍要过宏解析（{{user}}/{{char}}/strftime 等），`prompt/macro` 属四件套链路必要组成，**不算超范围借鉴、不得铲除**。
- **正则脚本含「显示变换」通道**（裁定 2026-09-20）：ST 正则脚本明确支持展示态变换（transform for display），MineChat 对应 feature:chat 的 DisplayRegexTransformer/DisplayMacroEvaluator（气泡显示皮，不回写库、不进 prompt），属四件套「正则脚本」范围内正当能力。
- **消息树 / 开场白播种不在 ST 借鉴范围**（裁定 2026-09-20）：消息树按 **ChatGPT 式分叉树**规范（孩子挂当前选中版本行、切版本=切整棵下游、编辑=开新分支+保存并提交）；开场白播种为**懒播种**（新聊天态虚拟预览，首次发送才建会话+整组落库——避免每次启动新建空会话）+ **创建瞬间快照**（播种后角色卡/用户档案再改动不回改已建会话）。
- 新增任何"ST 同款"能力前先对照本节：不在四件套内 → 拒做。

---

## 2. 分层架构（强制）

```
MineChat/
├── app/          # ① 前端壳（presentation）：DI 装配 + 导航 entryProvider 组装 + 应用级资源
├── feature/      # ② 功能模块（presentation）：每个页面一个 android-library，自持路由 + VM（chat/settings/provider/assistant/datadetails/tools/netcapture/logcat/preset/worldbook/regex/userprofile/knowledge/home）
└── core/         # ③ 核心（business + data + shared，按依赖分层递进）
    ├── model/          #   领域模型（纯 Kotlin · java-library，零 Android 依赖）
    ├── domain/         #   业务：仓库接口 + 提示词管线 + ChatSelection（宏引擎预留，QuickJS 已暂移除）
    ├── database/       #   数据：Room 持久化（db/entity/dao，独立不依赖 model）
    ├── datastore/      #   数据：DataStore 设置（依赖 model）
    ├── network/        #   数据：网络（SSE / 远端模型目录 / 嵌入·精排客户端，依赖 domain+model）
    ├── tools/          #   工具引擎：MCP 客户端 + 本地工具组（catalog/dispatcher 实现，依赖 domain+model）
    ├── knowledge/      #   知识库引擎：RAG 形态 A（独立桶 knowledge.db + 切块/嵌入/余弦/精排/search_knowledge，见 §3.5）
    ├── renderengine/   #   渲染引擎：vendored JetBrains/markdown（原包名 + CJK 强调/表格/货币补丁）+ 公式适配层 latex/（huarangmeng/latex，见 §3.6）
    ├── repository/     #   数据：仓库「实现」（实现 domain 接口 + Mappers，汇聚 database/datastore/network）
    └── designsystem/   #   设计系统（theme/component/icon/assets）
```

### 2.1 职责边界

| 分支 | 放什么 | 禁止 |
|---|---|---|
| `app` | 应用级 DI 装配（Koin `includes` 汇聚 feature module）、导航 entryProvider、Application/Activity、应用级资源（res/） | 写业务规则、直接碰 DB/网络实现、持有 feature 页面 |
| `feature/*` | 每个页面一个模块：Compose 界面 + ViewModel + 自持路由（`navigation/<Name>Route.kt`）+ 自持 DI（`di/<Name>Module.kt`）+ 私有组件 + 本模块 strings.xml | 依赖 app、依赖 data 系实现、写业务规则、feature 间互依赖 |
| `core:model` | 领域模型（ChatMessage / Provider / ModelInfo / ChatStream …） | 依赖任何模块、碰 Context/Android/Room/网络 |
| `core:domain` | 仓库「接口」、提示词组装（prompt/pipeline/PromptBuilder） | 碰 Context/Room/网络/UI、依赖 data 系实现 |
| `core:database` | Room 数据库/实体/DAO（实体为纯 Room + String） | 依赖 core:model、放 UI |
| `core:datastore` | DataStore 设置底层读写（Settings/Selection） | 依赖 database/network、放 UI |
| `core:network` | 网络请求：SSE 流式 + 远端模型目录 + 嵌入/精排客户端（四种 impl） | 依赖 repository、放 UI |
| `core:tools` | 工具引擎：MCP 客户端（JSON-RPC/会话）+ moegirl 本地工具组 + ToolCatalog/ToolDispatcher 实现 | 依赖 app/feature、放 UI |
| `core:knowledge` | 知识库引擎（RAG 形态 A）：knowledge.db 三表 Room + 切块/嵌入/余弦检索/精排 + search_knowledge 工具 + 知识库两仓库实现 | 依赖 app/feature、放 UI、碰主库 |
| `core:renderengine` | 渲染引擎：vendored 第三方源码（原包名 `org.intellij.markdown`，可对上游 rebase）+ 自研渲染适配层（`com.mine.minechat.core.renderengine` 包；latex/ 公式适配层 = `com.hrm.*` 唯一接触点） | 依赖 app/feature、放 UI、改 vendored 代码原包名、把自研代码混进原包名树、feature 层直接 import `com.hrm.*` |
| `core:repository` | 仓库「实现」（7 impl + Mappers，汇聚 database/datastore/network） | 依赖 app、放 UI |
| `core:designsystem` | 设计系统：theme（主题/字体/尺寸/形状）+ component（公共组件）+ icon（自绘 ImageVector）+ assets（品牌 logo SVG） | 依赖 app 或业务/数据模块、碰 DB/网络、写业务规则 |

### 2.2 依赖方向（禁止反向 / 循环）

```
app ──→ feature/*               （依赖功能模块：entryProvider 组装其路由 + includes 其 module）
app ──→ core:domain             （用模型 + 仓库接口 + ChatSelection）
  └──→ core:repository          （DI 注入仓库实现：repositoryModule 汇聚 database/datastore/network）
app ──→ core:designsystem       （主题 / 组件 / 图标 / 品牌 logo 资产）
app ──→ core:tools / core:knowledge （DI 装配 + ToolCatalog 本地工具汇合：moegirlTools() + knowledgeTools(…)）
feature/* ──→ core:domain       （仓库接口 + ChatSelection + 领域模型）
          ──→ core:model        （领域模型）
          ──→ core:designsystem （主题 / 组件 / 图标）
feature/chat ──→ core:renderengine （vendored markdown 渲染引擎，唯一消费方）
feature/* ✗──→ app / 其它 feature（禁止反向 / 禁止 feature 间互依赖）
core:repository ──→ core:domain            （实现接口）
               ──→ core:database/datastore/network （可用的数据叶子）
core:network ──→ core:model + core:domain  （实现接口 + 用模型）
core:tools ──→ core:model + core:domain    （实现接口 + 用模型：MCP/本地工具引擎）
core:knowledge ──→ core:model + core:domain （实现知识库两接口；Room 独立桶 knowledge.db 自持，不碰主库）
core:renderengine ──→ 无内部模块    （markdown 侧 vendored 零依赖；公式侧仅外部坐标 latex-renderer + Compose 基础设施）
core:datastore ──→ core:model
core:database ──→ 无            （纯 Room + String，独立，不依赖 core:model）
core:domain ──→ core:model      （api 暴露领域模型，经其传递可见）
core:designsystem ──→ core:model
core:model ──→ 无               （纯 Kotlin · java-library，零依赖）
```

---

## 3. 包结构

### 3.1 `app` + `feature`（前端/presentation）

`app`（壳，包名 `com.mine.minechat`）只做 DI 装配 + 导航组装 + 应用级资源：

```
app/src/main/
├── AndroidManifest.xml
├── java/com/mine/minechat/
│   ├── MineChatApp.kt / MainActivity.kt
│   ├── di/AppModules.kt          # Koin 装配：appModule（single ChatSelection + BootstrapService + single<ToolCatalog>（工具装配上移 app：moegirlTools() + knowledgeTools(…) 汇合）+ includes(14 个 feature module + toolModule + knowledgeModule)）
│   ├── navigation/               # AppNavHost（entryProvider 组装各 feature 路由↔Screen + 主页缩放基建（HomeZoomState 进度/HomeZoomAnchor 锚点下发）+ 出入栈崩溃双守卫；设置家族、助手全家族与全局酒馆三件套三组 entry 拆至同包 SettingsNavEntries/AssistantNavEntries/TavernNavEntries）+ NavTransitions（转场）+ HomeOverlayScene（主页 OverlayScene 覆盖层：聊天页保温零重建，缩放编舞自理 + 输入纪律）+ HomeZoom（缩放驱动：单一 Animatable 两层变换 + ChatZoomPane 聊天页缩放容器）
│   └── infra/BootstrapService.kt # 启动播种（ChatSelection 已上提 core:domain）+ 启动逻辑恢复链（2026-09-21：设置「启动时回到原会话」开 = 校验指针会话存在且归属当前助手后 restoreSession；关/失效 = 懒播种；助手回填走 restoreAssistant 纯内存，任何分支不建空会话）
└── res/                          # 应用级资源（values/strings.xml 仅 app_name；drawable/mipmap/theme 启动资源）
```

`feature/<name>`（14 个功能模块，包 `com.mine.minechat.feature.<name>`，每模块 = 一个 android-library）：

```
feature/<name>/
├── build.gradle.kts              # namespace com.mine.minechat.feature.<name>；依赖 core:model/domain/designsystem（provider 另加 reorderable）
├── src/main/AndroidManifest.xml  # 空壳 <manifest/>
└── src/main/
    ├── java/com/mine/minechat/feature/<name>/
    │   ├── …页面 .kt             # Screen/UiState/ViewModel + component/ 私有子组件
    │   ├── navigation/<Name>Route.kt  # 本 feature 的 @Serializable 路由（NavKey）
    │   └── di/<Name>Module.kt         # viewModelOf 装配（appModule includes 汇聚）
    └── res/values/strings.xml    # 本模块文案（R 命名空间隔离，每模块一份）
```

14 模块：`chat`（聊天核心）/ `settings`（设置·个性化）/ `provider`（提供商）/ `assistant`（助手）/ `datadetails`（数据详情）/ `tools`（本地工具 + MCP + 知识库绑定）/ `netcapture`（网络抓包调试）/ `logcat`（系统日志抓取调试）/ `preset`（ST 提示词预设）/ `worldbook`（世界书，全局与助手级共用）/ `regex`（正则脚本，全局与助手级共用）/ `userprofile`（用户资料：头像 / 名称 / 用户设定，入口在聊天抽屉底部用户区，与抽屉经 UserProfileSharedKeys 共享元素转场）/ `knowledge`（知识库：RAG 形态 A 管理两页——列表 + 详情文件/配置两 TAB，入口在设置功能配置 MCP 下方）/ `home`（主页：聊天页双击输入栏居中胶囊进入，OverlayScene 覆盖层缩放编舞——2026-09-21 用户拍板拆共享元素飞行改整页缩放：聊天页朝胶囊锚点收拢缩小、主页自同一锚点放大长出，单一 Animatable 进度驱动两层，聊天页保温零重建；底部导航栏三槽位（房子/+/设置），点 + 镜像回放回聊天页）。依赖方向 `feature/* → core:domain + core:model + core:designsystem`，**禁止 feature → app、禁止 feature 间互依赖**。

### 3.2 `core:domain`（业务，包名 `com.mine.minechat.core.domain`）

> `core:domain` 采用 **java-library** 类型（Kotlin JVM + java-library 插件），纯业务逻辑，**不碰 Context / Room / 网络 / UI**；宏引擎已以**纯 Kotlin** 落地（`prompt/macro`，无 QuickJS——ST 宏语义可直接复刻，无需嵌 JS 引擎）。领域模型已上提 `core:model`（见 §3.4）。当前含仓库接口 + 提示词组装 `prompt/`（card / macro / regex / worldbook / preset / pipeline 六子包已落地，行为以 ST 源码为最高参照逐字节对拍；budget / instruct 预留）。

```
core/domain/src/main/java/com/mine/minechat/core/domain/
├── repository/      # 仓库「接口」（只定义不实现）：13 个（聊天系 9 个实现见 core/repository；知识库 4 个：KnowledgeBase/KnowledgeIndex 实现在 core/knowledge、Embedding/Rerank 实现在 core/network）
│   ├── SelectionStore.kt         #   当前选中：modelId/assistantId/sessionId Flow + setModelId/setAssistantId/setSessionId（会话指针持久，供启动恢复「回到退出前会话」，受设置 restoreLastSession 门控，2026-09-21）
│   ├── SettingsRepository.kt     #   个性化设置：themeSettings Flow + themeSettingsSnapshot()（首帧同步主题快照，读 SP 镜像非 suspend，2026-09-21）+ 四个 set（含自定义主题列表）+ 偏好开关 set（含 setRestoreLastSession 启动逻辑，默认开）
│   ├── ProviderRepository.kt     #   提供商：providers Flow + getById + upsert/delete/reorder（按名查找 getByName 已铲除，身份定位一律 id）
│   ├── ModelRepository.kt        #   模型：models Flow + getByProvider(providerId)/upsert/delete（upsert：id 空 = 新挂载，按 (providerId, wireId) 查重铸 UUID 主键）
│   ├── AssistantRepository.kt    #   助手：assistants Flow + upsert/delete
│   ├── SessionRepository.kt      #   会话：observeByAssistant/upsert/delete/touch
│   ├── MessageRepository.kt      #   消息树（ChatGPT 式分叉树，非 ST 语义——树不在四件套借鉴范围内）：getBySession/appendUser/appendAssistant/regenerate/versionsOf/selectVersion/delete
│   ├── ChatStreamRepository.kt   #   流式补全：stream(request) → Flow<ChatStreamEvent>
│   ├── RemoteModelRepository.kt  #   远端模型目录：listModels(provider) → List<ModelInfo>（「自动获取模型」）
│   ├── KnowledgeBaseRepository.kt #  知识库 CRUD（RAG 形态 A，多库并存 + 助手软引用换绑）
│   ├── KnowledgeIndexRepository.kt # 知识库索引：导入/重试/重建/陈旧统计 + search（返回命中+诊断统计，查询向量化失败抛可读异常由工具层接住）
│   ├── EmbeddingRepository.kt    #   文本嵌入：embed(provider,model,texts,dimensions?) → List<FloatArray>（OpenAI 兼容 /embeddings）
│   └── RerankRepository.kt       #   精排：rerank(provider,model,query,documents,topN) → List<RerankHit>（/rerank，可选增强失败降级）
├── ChatSelection.kt # 「当前选中」态（模型/助手/会话指针三者均落 DataStore 持久：selectSession 落 id、clearSession 落空串、selectAssistant 连带抹指针；另设启动恢复专用 restoreAssistant/restoreSession 纯内存回灌——不清空不回写避免竞态互抹，仅 BootstrapService 调用；依赖 SelectionStore + 协程，纯 JVM）
└── prompt/          # 提示词组装（核心业务，ST 兼容语义；原名 tavern/，2026-09 更名）
    ├── card/        #   角色卡 V2 解析（CharacterCard / JsonParser / AssetMapper）
    ├── macro/       #   宏引擎（TavernMacroResolver 门面 → engine/ 新引擎 = ST Macros 2.0 纯 Kotlin 移植，2026-09-15 阶段 6 换芯·三大门全绿；MacroEvaluator/Strftime 旧引擎 = 死代码候命态原样保留，删除待用户明令）
    ├── regex/       #   正则脚本（RegexEngine + ST 导入导出映射）
    ├── worldbook/   #   世界书（激活扫描 matchKeys=ST 语义：斜杠正则覆盖一切 / 平文本字面量×大小写敏感×完整单词 / 收集 / 四路合并 / 布局 / 深度分组 + ST lorebook 映射）
    ├── preset/      #   预设（展开 / 默认工厂 / ST 导出映射）
    └── pipeline/    #   编排器（PromptBuilder.build → PipelineResult，产提供商无关的 List<PromptMessage>；wire JSON 在 core:network）
```

### 3.3 `core:database` / `core:datastore` / `core:network` / `core:repository`（数据 + 实现，4 个 Android library）

> 原单模块 `data` 拆成 4 个叶子模块：`database`（Room）、`datastore`（DataStore）、`network`（网络）、`repository`（实现汇聚，依赖前三个 + domain + model）。旧 `mcp` / `rag` / `image` 目录未落地（远期预留，届时再建模块）。

#### `core:database`（持久化，包名 `com.mine.minechat.core.database`）

```
core/database/src/main/java/com/mine/minechat/core/database/
├── db/MineChatDatabase.kt  # Room 数据库（15 表 version=18；自 v4 起增量 Migration，不再 destructive 重建；RAG 知识库另走独立桶 knowledge.db，见 §3.5）
├── entity/                 #   15 实体：Assistant/Provider/Model/Session/Message(★树节点)/MessagePart 六基础表 + McpServer + Preset/PresetEntry + WorldBook/WorldBookEntry + RegexScript/RegexGroup + AssistantWorldBook/AssistantRegexScript 交叉表；AssistantEntity 含 knowledge_base_id 知识库软引用列（''=未绑定，删库不回清，v16）；WorldBookEntryEntity 含 case_sensitive/match_whole_words ST matchKeys 条目匹配选项两列（v18）
├── dao/                    #   12 DAO（MessageDao 管树·版本）
└── di/DatabaseModule.kt    #   databaseModule：Room 实例 + 增量迁移链（…、v15→v16 assistant 加 knowledge_base_id 列、v16→v17 model 加 wire_id 列并回填 wire_id=id、v17→v18 world_book_entries 加 case_sensitive/match_whole_words 两列）+ 12 DAO 单例
```

#### `core:datastore`（DataStore 设置，包名 `com.mine.minechat.core.datastore`）

```
core/datastore/src/main/java/com/mine/minechat/core/datastore/
├── SettingsDataStore.kt    # 个性化设置底层读写（颜色模式/主题/动态颜色/自定义主题 JSON 4 键；themeSettings 每次发射顺写主题 SP 镜像 + themeSettingsSnapshot 首帧同步快照）
├── ThemeMirror.kt          # 主题四键 SharedPreferences 镜像（internal；首帧同步读出做 MainActivity initialValue，根治启动主题闪变；DataStore 仍为唯一权威源，镜像失效最坏 = 闪一帧等同旧行为）
├── SelectionDataStore.kt   # 选中态底层读写（当前模型/助手/会话指针 3 键，重启恢复）
└── di/DataStoreModule.kt   # dataStoreModule：两个 DataStore 实例单例
```

#### `core:network`（网络，包名 `com.mine.minechat.core.network`）

```
core/network/src/main/java/com/mine/minechat/core/network/
├── util/JsonOrNull.kt                # null-safe JSON 取值助手（jsonObjectOrNull/jsonArrayOrNull/jsonPrimitiveOrNull）
├── chat/ChatStreamRepositoryImpl.kt  # 流式客户端（OpenAI/Claude/Gemini 三种 SSE 请求构建 + 解析归一）
├── model/RemoteModelRepositoryImpl.kt # 远端模型目录（/models：OpenAI/Claude/Gemini 解析）
├── embedding/                         # RAG 客户端：EmbeddingRepositoryImpl（/embeddings 批量嵌入）+ RerankRepositoryImpl（/rerank 精排），仅 OpenAI 兼容格式
└── di/NetworkModule.kt               # networkModule：ChatStreamRepository + RemoteModelRepository + EmbeddingRepository/RerankRepository 绑定
```

#### `core:repository`（实现，包名 `com.mine.minechat.core.repository`）

```
core/repository/src/main/java/com/mine/minechat/core/repository/
├── Mappers.kt                   # 实体↔领域模型映射（Provider/Model/Assistant/Session/Message）
├── SelectionStoreImpl.kt        # 选中态实现（委托 SelectionDataStore）
├── SettingsRepositoryImpl.kt    # 个性化设置实现（委托 SettingsDataStore；themeSettingsSnapshot 直透镜像快照）
├── ProviderRepositoryImpl.kt    # 提供商 Room 实现
├── ModelRepositoryImpl.kt       # 模型 Room 实现（UUID 主键铸造 + (providerId, wireId) 查重；providerName 仅 join 填充展示）
├── AssistantRepositoryImpl.kt   # 助手 Room 实现
├── SessionRepositoryImpl.kt     # 会话 Room 实现
├── MessageRepositoryImpl.kt     # 消息树 Room 实现（ChatGPT 式分叉树：孩子挂「当前选中版本行」id、切版本=切整棵下游子树、is_selected 即落库分支指针；扁平行→选中路径时间线 + 事务保证 is_selected 唯一）
└── di/RepositoryModule.kt       # repositoryModule：绑定 domain 接口→实现 + includes(database/dataStore/network)
```

### 3.4 `core`（横向共享，包名 `com.mine.minechat.core`）

> `core` 拆 **10 个子模块**：`model`（领域模型）、`domain`（业务 + 接口，见 §3.2）、`database` / `datastore` / `network`（数据叶子，见 §3.3）、`tools`（工具引擎：MCP + 本地工具）、`knowledge`（知识库引擎，见 §3.5）、`renderengine`（渲染引擎：vendored markdown + 公式引擎适配层，见 §3.6）、`repository`（实现汇聚，见 §3.3）、`designsystem`（设计系统）。目标态见 `design/suggestion/tree.md`。本章详述 `model` 与 `designsystem` 两个横向共享模块。

**① `core:model` — 领域模型**（纯 Kotlin · java-library，零 Android 依赖）

```
core/model/src/main/java/com/mine/minechat/core/model/   # ★ 领域模型
├── ChatMessage.kt      # 聊天消息（ChatRole + List<ChatMessagePart> + 树字段 parent/swipe/version）
├── ChatMessagePart.kt  # 消息内容块 sealed（Thinking/Text/Tool）+ splitInlineThinking 内联思考拆解
├── ChatStream.kt       # PromptMessage / ChatStreamRequest / ChatStreamEvent sealed
├── ChatSession.kt      # 会话（id/标题 + assistantId/modelId/时间戳）
├── TokenUsage.kt       # 补全 token 用量归一
├── ModelInfo.kt        # 模型信息（id=UUID 主键 / wireId=请求用模型名 / providerId=身份 FK / providerName=仅展示；+ ModelType/Modality/ModelAbility 枚举）
├── Provider.kt         # 提供商（+ ProviderType 枚举）
├── Assistant.kt        # 助手人设
├── ThemeSettings.kt    # 主题设置模型
├── CustomTheme.kt      # 自定义主题（@Serializable）
└── ColorMode.kt        # 颜色模式枚举
```

> `core:model` 唯一依赖 `kotlinx-serialization-json`，可 JVM 单元测试。

**② `core:designsystem` — 设计系统**（Android library · namespace `com.mine.minechat.core.designsystem` · 依赖 `core:model`）

```
core/designsystem/src/main/
├── assets/icons/                      # 品牌 logo SVG（536 个，见 §4.4）
├── java/com/mine/minechat/core/designsystem/
│   ├── theme/                         # 颜色/字体/尺寸/形状/主题（PresetTheme · CustomThemeScheme · Type · Shape · Dimens · ExtendColors · Theme + color/ HCT + preset/ 2 套预设（品牌蓝 + Claude；光谱/马卡龙/莫兰迪/千禧风已删 2026-09-19））
│   ├── component/                     # 公共组件（Vibration · CardGroup · AvatarCircle · ModelMetaLabel · ModelMetaTags · BrandIcon · Tag · EntityCard（全项目列表气泡唯一标准：subtitle/badge/trailing 槽位，禁止私有列表卡变体） · SwipeDeleteCard · SegmentedChoiceRow/SegmentedMultiChoiceRow（M3 分段单/多选，无打勾仅高亮）· SegmentTabRow（页内胶囊页签）· SectionLabel（列表分区主色小标题，预设条目+世界书详情共用）+ 页面骨架 SettingsPage（整页单滚动）/SettingsTabsPage（固定页签+页签内滚，IME inset 骨架统一消费）· SettingsLayout/SettingsCollapsingTopBar/rememberSettingsTopAppBarState + 编辑器 CursorFollowTextField/EditorFields 家族）
│   └── icon/                          # 自绘图标（AppIcons 统一入口 + imagevector/ 原料库）
└── res/values/strings.xml             # 组件字符串（预设主题名×2 / 预设字体名×3 / 模型元数据×8 / 滑动操作×2 / 模型选择×2 / 通用 more / settings_back）
```

> 原 `app/ui/{theme,component,icon}` 与 `app/assets/icons` 已**整体上提至此**（P1 迁移）；`app` 不再持有共享 UI 主题/组件/图标与品牌 logo 资产。

### 3.5 `core:knowledge`（知识库引擎 · RAG 形态 A）

> 独立模块 + **独立桶 knowledge.db**（version=1，三表 knowledge_base / knowledge_document / knowledge_chunk，FK CASCADE 库→文档→块；派生数据可重建，`fallbackToDestructiveMigration` 属**有意为之**，不违背主库增量铁律——主库另走 v15→v16 增量）。唯一暴露面是显式工具 `search_knowledge`（R1：检索结果只走 Tool.invoke 文本通道回炉，**零隐式注入 prompt 管线、与 ST 四件套零接触**，铁律 §1.1）。权威方案档案：`design/功能/RAG检索/方案.md`（v3.1，一期已实施 2026-09-17；二期形态 B 聊天历史 RAG 表结构已预留，纯增量）。

```
core/knowledge/src/main/java/com/mine/minechat/core/knowledge/
├── entity/                 #   KnowledgeBaseEntity / KnowledgeDocumentEntity / KnowledgeChunkEntity
├── dao/                    #   KnowledgeBaseDao / KnowledgeDocumentDao / ChunkDao（含 getPendingByDoc 重试补嵌入 / countStale 陈旧检测）
├── db/KnowledgeDatabase.kt # knowledge.db（version=1 · exportSchema · destructive · chunk 含 kb_id 冗余列 + embedding BLOB + model/dim 陈旧检测 + 形态 B 预留列）
├── chunk/                  #   Chunker（段落边界优先 + 滑窗 800/160）+ DocParser（txt/md UTF-8 抽取）
├── search/                 #   Cosine（暴力余弦，Dispatchers.Default）+ EmbeddingCodec（FloatArray↔BLOB 编解码）
├── tool/KnowledgeTool.kt   # search_knowledge 工具 + knowledgeTools() 装配函数（ChatSelection 运行时解析绑定库；全失败态返回可读错误文本，绝不抛异常）
├── KnowledgeMappers.kt     # 实体↔领域模型映射
├── KnowledgeBaseRepositoryImpl.kt / KnowledgeIndexRepositoryImpl.kt  # 实现 domain 两接口（入库/检索管线：分批 embed ≤64/批、失败重试、阈值 + 粗排 topK×4 + 可选 /rerank 精排降级）
└── di/KnowledgeModule.kt   # knowledgeModule：Room 实例 + DAO + 两仓库绑定（app 装配 includes）
```

> JVM 单测在 `src/test/`：ChunkerTest（6 例：段落边界/滑窗重叠/CRLF 归一/空白块）+ SearchMathTest（6 例：余弦/topK/编解码往返）。

### 3.6 `core:renderengine`（渲染引擎 · vendored 源码模块）

> 富文本渲染引擎（2026-09-19 新建，脱离 rikkahub 依赖的落地载体；Android library · markdown 侧 vendored 零依赖纯 Kotlin，公式侧 api 传递 `latex-renderer` + Compose 基础设施，无内部模块依赖）。**模块铁律：原包名 = 外来源码（可对上游 rebase），`com.mine.minechat.core.renderengine` 包名 = 自研适配层**——一眼分清哪块代码从上游同步、哪块自己维护。唯一消费方 = `feature:chat`（richtext 管线：parse → HTML → jsoup → Compose）。权威溯源档案：`core/renderengine/NOTICE.md`。

**① markdown 引擎（已落地）**：vendored [JetBrains/markdown](https://github.com/JetBrains/markdown)@`70b10b0`（v0.7.4，Apache 2.0，LICENSE 全文随模块）`src/commonMain/kotlin` 全树 96 文件，**保留原包名 `org.intellij.markdown.*`**（消费方 imports 零改动，rebase 上游只覆盖代码行）。改动清单（改动处均有 `[MineChat patch]` / `[MineChat vendored]` 行内标记）：

- `html/CommonDefs.kt` — KMP expect/actual 机械合并为单文件 JVM 实现（上游 commonMain+jvmMain 两份合一，语义逐行一致；⚠ rebase 时须按上游两份源文件**重做合并**，不能直接覆盖）；
- CJK 强调/加粗修复 — `DelimiterParser.kt` + `SequentialParserUtil.kt`（flanking 规则把 CJK 视作词边界，commonmark-spec#650；中文应用刚需），移植自 rikkahub/markdown@`501ce95`；
- GFM 表格打断段落 — `GitHubTableMarkerProvider.kt`，移植自 rikkahub/markdown@`2348e2b`；
- `$` 货币误判防护 — `MathParser.kt`（`$5 … $10` 不再误解析为公式），移植自 rikkahub/markdown@`ff51ea1`+`d79a97c`；
- Kotlin 2.4 兼容 — `toLowerCase()` → `lowercase()` 机械替换（生成态 lexer ×3 + .flex 模板 ×3 同步）。

> 行为基线 = 旧依赖 `com.github.rikkahub:markdown:d79a97cc8e` **逐字节一致**（同基线 commit + 同功能 diff）；回归门 = `feature:chat` HtmlPassthroughProbeTest（39/39 全绿 2026-09-19）。rikkahub-markdown 坐标已自 libs.versions.toml 删除。**rebase 上游流程**：新版 commonMain 全树覆盖 → 重做 CommonDefs 合并 → 重放三组功能补丁 → 跑探针 + richtext 全量回归（详见 NOTICE.md）。

**② 公式引擎（已落地，2026-09-19）**：[huarangmeng/latex](https://github.com/huarangmeng/latex)（MIT），**直接依赖不 vendor**——Maven Central `io.github.huarangmeng:latex-renderer:1.5.5` 单坐标（`latex-parser`/`latex-base` 经其 api 传递；⚠ 伞包 `latex` 是 0.0.1 占位禁用），须打补丁才转 vendor（规则同 ①）。自研适配层 = `com.mine.minechat.core.renderengine.latex.LatexEngine.kt`：`LatexFormula`（块级渲染原语）+ `LatexInlineMeasurer`/`rememberLatexInlineMeasurer`（行内同步测量 + LRU 缓存，失败 null → 调用方降级字面量）；**`com.hrm.*` 类型只准出现在适配层文件内**，feature 层零接触。引擎特性：增量解析器（流式半截公式不抛）、未识别命令错误色渲染（可见失败）、KaTeX 字体族 AAR 内置零配置。五项验证：流式容错/版本耦合/真实语料（解析级）✓ = `feature:chat` LatexStreamingToleranceTest（5 例，44/44 全绿）；渲染保真/性能 ✓ 真机验收通过（2026-09-19）。旧 rikkahub jlatexmath 实现**已铲除**（MathTextJLatexMath.kt 删除 + 三坐标自 toml/build.gradle.kts 移除，2026-09-19 用户明令）。

---

## 4. 静态资源规则（资源不能乱放）

### 4.1 资源只进 `app/src/main/res/`，按类型入对应目录

```
app/src/main/res/
├── drawable/            # 图标 / 背景 / 分割线 / 选择器
├── mipmap-anydpi-v26/   # 只放启动图标（launcher），别的都不放这
├── values/              # strings / themes / colors（仅启动期必须的极少量）
├── raw/                 # 运行时原始资源（prism.js 等）
├── xml/                 # XML 配置
└── font/                # 字体文件（.ttf）
```

### 4.2 drawable 命名前缀（强制）

| 前缀 | 用途 | 例子 |
|------|------|------|
| `ic_` | 图标 | `ic_add.xml` |
| `bg_` | 背景/形状/渐变 | `bg_card.xml` |
| `divider_` | 分割线 | `divider_top_bar.xml` |
| `selector_` | 状态选择器 | `selector_btn_primary.xml` |
| `img_` | 位图 | `img_avatar_placeholder.png` |

### 4.3 三条铁律

1. 启动图标**只进 mipmap**，不进 drawable。
2. 设计草稿/SVG 源文件（未被代码引用）→ 根目录 `design/`，**不进 res/**。品牌 logo 的成品 SVG 例外，见 §4.4。
3. 颜色/字体/尺寸主要在 `core/designsystem/theme/` 的 Kotlin 文件里定义，`app` 的 `values/` 只留启动必须的极少量。

### 4.4 品牌 logo SVG（provider / 模型）—— assets 例外

> 品牌 logo（DeepSeek / OpenAI / Claude / Qwen …）与模型图标，是**运行时按 `file:///android_asset` 加载的成品 SVG 文件**，走 `core/designsystem/src/main/assets/icons/`，**不进 res/、不做成 ImageVector/drawable**。

- **目录**：`core/designsystem/src/main/assets/icons/`（**扁平、一个品牌一个文件**，如 `openai.svg` / `deepseek-color.svg` / `claude-color.svg`；模型与提供商共用，**不拆 `model/` / `provider/` 子目录**）。
- **加载**：Coil 3（`AsyncImage` + `coil3.svg` 解码），按 `provider/模型名 → 文件名` 做正则匹配（模型与提供商**共用同一套匹配规则**，同品牌文件只存一份）。
- **颜色**：分两条路，由文件名决定——
  - 带 `-color` 后缀的官方真彩 SVG（`deepseek-color.svg` / `claude-color.svg` / `gemini-color.svg`…）→ **固色**渲染，保留品牌色、不 tint、不随主题。
  - 仅单色（`currentColor`）的 SVG（`openai.svg` / `grok.svg` / `xai.svg` / `moonshot.svg`…，品牌官方本就黑白）→ 运行时用 Coil `.css()` 注入 `svg { fill: 内容色 }`，**随主题黑↔白**，暗色下仍可见。
  - 这两条由 `BrandIcon` 按文件名自动分流，无需改调用方、不另存资源；非品牌 logo 的「跟随主题」功能图标仍走 §7.6 自绘 ImageVector（`Color.Black` + `tint`），两条线不混用。
- **与 res/、design/ 的分界**：res/ 收编译期资源；`design/` 收**未被代码引用的外来素材/草稿**；品牌 logo 的**成品 SVG**（被运行时引用）→ `assets/icons/`。
- **文件树例外**：`assets/icons/` 下品牌 logo 存量约 **500+ 个**（官方全彩/黑白 SVG），文件名自描述且数量庞大，**不逐一写进 `FILETREE.md`**；查某品牌有无 / 叫什么文件名，**直接看 `assets/icons/` 目录本身**。

---

## 5. UI 组件放置规则（两次法则）

> **当第二个 feature 也要用同一个组件时，才把它"上提"到 `core/designsystem/component/`。**

| 情况 | 位置 |
|---|---|
| 只有一个 feature 用 | `feature/<xxx>/` 内部 |
| ≥2 个 feature 都要用 | `core/designsystem/component/`（上提） |
| 全页面共用的主题/字体/尺寸 | `core/designsystem/theme/` |
| 通用图标 | `core/designsystem/icon/` |

不要一开始就堆"以为会复用、其实没人用"的公共组件。

---

## 6. 文件命名规则

| 类型 | 命名 | 例子 |
|------|------|------|
| 页面 | `XxxScreen.kt` | `ChatScreen.kt` |
| ViewModel | `XxxViewModel.kt` | `ChatViewModel.kt` |
| UI 状态 | `XxxUiState.kt` | `ChatUiState.kt` |
| 组件 | 描述性命名，不加 Component 后缀 | `MessageBubble.kt` |
| 领域模型 | `Xxx.kt` / `XxxModel.kt` | `ChatMessagePart.kt` |
| 仓库接口 | `XxxRepository.kt`（接口在 core/domain，实现在 core/repository） | `SessionRepository.kt` |
| Room 实体 | `XxxEntity.kt` | `ChatSessionEntity.kt` |
| DAO | `XxxDao.kt` | `ChatMessageDao.kt` |

---

## 7. UI 层开发规范（app 内）

### 7.1 页面四件套（每个 feature 固定）

| 文件 | 职责 |
|---|---|
| `XxxScreen.kt` | 页面入口 + 路由绑定 |
| `XxxViewModel.kt` | 持有状态、处理事件 |
| `XxxUiState.kt` | 页面状态的不可变 data class |
| `component/` | 本页私有子组件（页面变长时才拆出） |

### 7.2 单向数据流（强制）

- 数据只走一条路：`ViewModel 状态 → Screen 渲染`；用户操作 → 回调 → ViewModel。
- **Screen 无状态**：只接收 `state + 回调`，绝不自己改状态、不碰业务逻辑。
- 状态只由 ViewModel 改：`_uiState.update { ... }`。
- 事件方法命名 `on + 动词 + 名词`（如 `onSessionClick`），回调参数 `(参数) -> Unit`。
- UI 阶段 ViewModel 先塞 `mock()` 假数据纯渲染，业务逻辑后续再接。

### 7.3 行数规范（软上限，超出即重构）

| 对象 | 上限 | 动作 |
|---|---|---|
| 单个 Composable 函数 | 60 行 | 拆私有 Composable |
| `XxxScreen.kt` 文件 | 200 行 | 长段 UI 拆进 `component/` |
| 单个 .kt 文件（硬） | 300 行 | 必须拆文件 |

> **例外**：`core/renderengine` 的 vendored 第三方源码不受本表约束（上游生成态 lexer 单文件上千行属正常），行数规范只约束自研代码（`com.mine.minechat.*` 包名）。

### 7.4 页面骨架（每个页面照此写）

- Screen 是薄壳：只做注入（`koinViewModel()`）+ 收集（`collectAsStateWithLifecycle()`）+ 转交。
- 真正 UI 在 `XxxScreenContent` 里，无状态纯函数。
- **每个页面/组件必须写 `@Preview`**。

### 7.5 路由规范（Navigation 3 · NavKey，每 feature 自持路由）

- 用 Navigation 3 类型安全路由：每个页面 = 一个 `@Serializable` 的 `data object/class`（实现 `NavKey`）。
- **路由对象本身就是页面的唯一标识**，不手写 UUID、不散落字符串。
- 路由**不再集中**：每个 feature 在自己的 `navigation/<Name>Route.kt` 里定义（如 `feature/chat/.../navigation/ChatRoute.kt` 的 `ChatRoute`）；app 壳只在 `navigation/AppNavHost.kt` 里 `entryProvider { entry<XxxRoute> { ... } }` 组装。
- 启动页 = `ChatRoute`，由 `rememberNavBackStack(ChatRoute)` 决定；跳转 = `backStack.add(...)`，返回 = `backStack.removeLastOrNull()`。
- 带参数页面：`@Serializable data class Xxx(val id: String? = null) : NavKey`。

### 7.6 图标系统规范（自绘 ImageVector，不依赖第三方图标库）

**目录结构**：图标「原料」和「入口」分开，全项目只从入口引用。

```
core/designsystem/src/main/java/com/mine/minechat/core/designsystem/icon/
├── imagevector/            # 原料库：一个文件 = 一个图标（internal，绕不开入口）
│   ├── Ic_Chat_Copy.kt
│   ├── Ic_Chat_Retry.kt
│   └── ...
└── AppIcons.kt             # 统一入口：object AppIcons 聚合全部图标
```

**单个图标文件**（`Ic_Chat_Copy.kt`）：

```kotlin
internal val Ic_Chat_Copy: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Chat_Copy",
        defaultWidth = Dimens.iconMedium, defaultHeight = Dimens.iconMedium,   // 兜底默认尺寸（统一走 Dimens.iconMedium）
        viewportWidth = 24f, viewportHeight = 24f,       // 画布坐标系（坐标 0..24）
    ).apply {
        path(fill = SolidColor(Color.Black)) { moveTo(...); lineTo(...) }
    }.build()
}
```

**统一入口**（`AppIcons.kt`）：每加一个图标在此加一行 `val 页面_作用 get() = Ic_页面_作用`。

```kotlin
object AppIcons {
    val Chat_Copy: ImageVector get() = Ic_Chat_Copy
    val Chat_Retry: ImageVector get() = Ic_Chat_Retry
}
```

**命名与可见性约定**（`Ic_页面_作用`：下划线分隔，页面/作用用英文，页面不明确时先问）：

| 东西 | 命名 | 例子 | 可见性 |
|---|---|---|---|
| 文件 | `Ic_页面_作用.kt` | `Ic_Chat_Copy.kt` | — |
| 单个图标 | `Ic_页面_作用` | `Ic_Chat_Copy` | `internal`（模块私有） |
| 入口 | `AppIcons.页面_作用` | `AppIcons.Chat_Copy` | `public` |

**尺寸三参数**（谁决定显示多大）：

| 参数 | 在哪 | 作用 |
|---|---|---|
| `viewportWidth/Height` | 图标文件 | 画布坐标系（决定长宽比 + 缩放基准），不直接定显示大小 |
| `defaultWidth/Height` | 图标文件 | 兜底默认 dp（= `Dimens.iconMedium`，只在嵌入处没写 size 时生效） |
| `Modifier.size(...)` | **嵌入处** | **真正决定最终大小**，覆盖上面所有 |

**铁律**：

1. 全项目**只** `import com.mine.minechat.core.designsystem.icon.AppIcons`，禁止直接 import `imagevector` 下的 `Ic_页面_作用`（`internal` 已是编译器强制）。
2. viewport 统一 **24×24**、default 统一 **`Dimens.iconMedium`（24dp）**，保持 1:1，避免 MR 那种 16/24 混用。
3. 实际大小一律在嵌入处显式 `Modifier.size(...)` 写，不依赖 defaultWidth 兜底。
4. 图标里填 `Color.Black` 即可，`Icon()` 会用 `tint` 覆盖成主题色（跟随明暗）。
5. 加新图标 = 建一个 `Ic_页面_作用.kt` + 在 `AppIcons` 加一行；图标**只走自绘**，不引入第三方图标库（`huge-icons` / `material-icons-extended` 已移除）。品牌 logo 例外，走 SVG 资产（§4.4）。

### 7.7 尺寸规范（私有集中 / 公共进 theme）

> 尺寸（dp/sp）**不允许内联散落在构建组件的代码中间**，必须集中、带名、可一处修改。

| 尺寸被谁用 | 放哪 |
|---|---|
| 只被 1 个文件用（私有组件） | 该组件**文件顶部** `private val` 集中声明（加注释分组），构建代码里不写死具体值 |
| 同 feature 内多个文件共用 | `feature/xxx/` 下建 `XxxDimens.kt`（`internal object XxxDimens`），feature 级共享 |
| 跨 feature 共用 / 组件上提公共 | 上提 `core/designsystem/theme/Dimens.kt`（**公共组件的尺寸一律进 theme**） |

- 是否抽「独立尺寸文件」看**共享性**而非**数量**：三五个私有尺寸留在组件文件顶部即可，不为数量拆碎文件。
- 组件从私有上提为公共时，其尺寸随之上提 `Dimens`，不做返工。
- `Dimens` 内常量一律 **camelCase** 命名，结构「用途 + 尺寸档位」（如 `iconMedium` / `circleButtonIconMedium` / `cardGroupCorner`）；下划线风格 `Ic_页面_作用` 仅用于图标原料与 `AppIcons`。

### 7.8 MR 参考边界（页面脱钩，仅数据处理逻辑 + 配色可参考）

- 参考项目 **MR（`D:\Mine\MR`）**只允许参考两类东西：① **数据处理逻辑**（SillyTavern 兼容语义：字段含义、导入导出、提示词拼装顺序等）；② **配色**——拿不准的颜色（色值、色槽、明暗、tint、logo 用色）先翻 MR 对应实现，**照搬，不要自己猜**。除此之外（页面骨架、交互机制、滚动/键盘策略）**一律自建，不对齐 MR**——MR 自身有缺陷（键盘 inset 手写散落 20+ 处、同类页面骨架拓扑不统一），未明说要参考的就不能去参考。
- 设置/编辑类页面只准套公共骨架：整页单滚动用 `SettingsPage`，固定页签+页签内滚用 `SettingsTabsPage`；**禁止页面手搭 Scaffold**。
- **硬约束：公共页面骨架必须消费 IME inset（imePadding 内置在骨架里）**——这是 `CursorFollowTextField` 外层顶起（bringIntoView）协议的物理前提；material3 `Scaffold` 的 innerPadding 不含 IME（`ScaffoldDefaults.contentWindowInsets` = systemBars，反编译已证实），骨架不消费键盘 inset 则视口永不压缩、顶起永远空转（历史缺陷：四页手搭骨架全漏 imePadding，键盘盖住多行输入框）。
- 默认「品牌蓝」主题色板在 `core/designsystem/theme/preset/BrandPreset.kt`（primary `#1F6FEB`、primaryContainer `#D9E2FF`、surfaceContainerLow `#F3F4F9`、surfaceContainerHigh `#E6E8EF`、onSurfaceVariant `#44464F`…），与 MR 槽位一一对位即可。

---

## 8. 构建与签名

- **本地开发，不使用 git**（不做提交、不做 .gitignore）。
- 签名密钥：`keystore/minechat-release.jks`，配置在根目录 `keystore.properties`。
  - `app/build.gradle.kts` 读 `keystore.properties` 给 release 签名；文件缺失则 fallback debug 签名。
- **Baseline Profile（冷启动 AOT，2026-09-21 落地，基建对齐 MR）**：
  - 随包种子规则 = `app/src/main/baseline-prof.txt`（手写通配 HSP 规则，AGP 原生合并：`mergeReleaseArtProfile` → `expandReleaseArtProfileWildcards` 按真实类展开通配 → R8 依 mapping 重写 → 打进 APK `assets/dexopt/baseline.prof`，无需任何插件）。
  - 真机生成器 = `app/baselineprofile/`（`com.android.test` + `androidx.baselineprofile` 插件）——**休眠态，未写进 `settings.gradle.kts`**（与 MR 同策略）；启用 = settings 里 `include(":app:baselineprofile")`，真机 API 33+ 跑 `:app:baselineprofile:generateReleaseBaselineProfile`，产物与种子文件**取并集**回写；收益验证跑 `StartupBenchmarks`（CompilationMode.None vs Partial 对比）。
  - `baseline` build type（`app/build.gradle.kts`）：initWith release + minify/shrink 关 + profileable + debug 签名，专供上述生成/基准任务使用，**不出包**。
- 包名统一 `com.mine.minechat`；模块包前缀：`com.mine.minechat`（app）、`com.mine.minechat.feature.chat`、`com.mine.minechat.feature.settings`、`com.mine.minechat.feature.provider`、`com.mine.minechat.feature.assistant`、`com.mine.minechat.feature.datadetails`、`com.mine.minechat.feature.tools`、`com.mine.minechat.feature.netcapture`、`com.mine.minechat.feature.logcat`、`com.mine.minechat.feature.preset`、`com.mine.minechat.feature.worldbook`、`com.mine.minechat.feature.regex`、`com.mine.minechat.feature.userprofile`、`com.mine.minechat.feature.knowledge`、`com.mine.minechat.feature.home`、`com.mine.minechat.core.model`、`com.mine.minechat.core.domain`、`com.mine.minechat.core.database`、`com.mine.minechat.core.datastore`、`com.mine.minechat.core.network`、`com.mine.minechat.core.tools`、`com.mine.minechat.core.knowledge`、`com.mine.minechat.core.renderengine`（其内 vendored markdown 源码保留上游原包名 `org.intellij.markdown`）、`com.mine.minechat.core.repository`、`com.mine.minechat.core.designsystem`。

---

## 9. 文件树实时同步 + 更改历史（强制）

- 项目文件树文档固定为 `design/filetree/FILETREE.md`，是项目结构的**唯一镜像**。
- **只要在 `app`、`feature` 或 `core`（九子模块）内创建或删除文件、文件夹，都必须同步更新 `FILETREE.md` 的对应节点**：新增写进树、删除移出树、移动改路径。
- 这是**实时同步**的硬性要求：改代码和改文件树一起完成，不允许「改了代码不改树」。
- `design/`（外来物仓库）、根目录文档、`keystore/` 等非四大层目录同样在 `FILETREE.md` 里体现，改动时一并更新。
- **更改历史（2026-09-21 起强制）**：每次任务完成后，必须在 `design/Logs/ChangeLogs.md` **顶部追加**一条记录（最新在上）——简要描述本次更改了什么、影响了什么逻辑，抓住关键点总结，不过于简单也不过于详细；纯问答/分析类（未改任何文件）可不记。
- **例外**：`core/designsystem/src/main/assets/icons/` 的品牌 logo SVG（存量 500+，见 §4.4）**不逐一列举**，仅保留目录节点；需要时直接看目录本身。
- **例外**：`core/renderengine` 的 vendored 上游源码树（`org/intellij/markdown/…`，96 文件，见 §3.6）**不逐一列举**，仅保留模块节点与目录说明；改动清单以 `core/renderengine/NOTICE.md` 为准。

---

## 10. 一句话总结

**壳 `app` + 功能层 `feature`（chat / settings / provider / assistant / datadetails / tools / netcapture / logcat / preset / worldbook / regex / userprofile / knowledge / home 十四模块）+ 核心 `core`（model / domain / database / datastore / network / tools / knowledge / renderengine / repository / designsystem 十子模块）；依赖单向 `app → feature/* → core:domain → core:model`（`core:database` 独立零依赖，`core:renderengine` 无内部模块依赖（markdown vendored + 公式外部坐标），`app → core:repository / core:designsystem`）；每 feature 自持路由与 `strings.xml`；资源进 `res/` 且带前缀；组件按"两次法则"决定归属。**
