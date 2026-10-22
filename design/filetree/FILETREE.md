MineChat/  (D:\Mine\MineChat)
│
├── app/                            · ① 前端模块 (presentation)：UI + 交互 + 导航 + DI + 资源
│   ├── baselineprofile/            · Baseline Profile 生成模块（已 include 进 settings 并被 :app 以 baselineProfile 依赖 + 消费方插件接线，日常构建零产物、只参与配置；真机采集门槛 API 33+ 或 rooted 28+，跑 :app:generateReleaseBaselineProfile，产物自动并入 :app release 的 art profile 合并链）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（com.android.test + androidx.baselineprofile 插件；targetProjectPath=":app"、useConnectedDevices；Kotlin 走 AGP 9 内置支持）
│   │   └── src/main/
│   │       ├── AndroidManifest.xml · 空壳 <manifest/>
│   │       └── java/com/mine/minechat/baselineprofile/
│   │           ├── BaselineProfileGenerator.kt · profile 生成器（旅程：冷启动到首帧 + 消息列表上滑×2/下滑回尾的坐标式 swipe——覆盖 LazyColumn 组合、驻留分页窗口生长、Markdown/代码块/图片渲染热路径，不依赖 testTag；includeInStartupProfile=true 兼作 dex 布局优化；流式旅程需在线 provider、不可无头采集）
│   │           └── StartupBenchmarks.kt · 冷启动基准（StartupMode.COLD ×10，对比无 profile CompilationMode.None vs Partial(BaselineProfileMode.Require)）
│   ├── build.gradle.kts            · [构建配置·不展开]（baseline 构建型：profileable + 不混淆不压缩 + debug 签名，仅供生成模块真机采集；packaging jniLibs useLegacyPackaging=true——core:workenv 伪装 lib*.so 安装期解压落盘才可 exec，条款 ops.md §1.5）
│   ├── proguard-rules.pro          · 混淆规则文件（当前仅一行注释骨架；release 走 baseline 构建型不混淆不压缩，规则按需补充，被 :app 的 proguardFiles 消费）
│   ├── src/main/                   · 主源集（代码 + 资源）
│       ├── AndroidManifest.xml       · App 主清单（Application/Activity/权限/启动图标；`android:allowBackup="false"`——预览期关闭系统 Auto Backup，手动导出见数据管理页；深链 intent-filter = VIEW+BROWSABLE + scheme minechat host chat（通知点击入口走 onNewIntent）；launchMode 刻意保持默认 standard，通知侧自带 FLAG_ACTIVITY_NEW_TASK|SINGLE_TOP|CLEAR_TOP）
│       ├── baseline-prof.txt         · 随包 Baseline Profile（种子版，手写通配规则 HSP：应用壳/聊天首帧/启动数据链/设计系统/vendored markdown/jsoup 解析子集/koin+room+datastore；AGP expandArtProfileWildcards 按真实类展开、R8 依 mapping 重写，混淆无忧；真机生成产物与本文件取并集）
│       ├── java/com/mine/minechat/    · 根包（包名 com.mine.minechat）
│           ├── MineChatApp.kt         · Application 入口：attachBaseContext 装 CrashGuard → onCreate 第一句装 MineLog 汇点（→ android.util.Log，早于 startKoin）→ startKoin 前 `RestoreReconciler(BackupPaths(...)).reconcile()`（未完成恢复先回滚/清理；零 Koin/Room 依赖）→ startKoin（必须先于 Coil——按类型取共享 OkHttpClient）→ Coil setSafe（OkHttpNetworkFetcherFactory(共享) + 两级缓存显式写出）+ 崩溃开关=启动即录 + 首启异步附件回收（clearPending + sweepOrphans）+ onTrimMemory 转发 RichContentMemoryGate（T13 内存阶梯入口）+ **MineLog 文件汇点**（W/E 另落 files/logs/mine.log 4MB 帽——ROM logd 按包流控致盲的取证旁路，2026-10-11）+ **记忆沉淀触发④**（startedActivities 自建计数 + hiddenCallbacks：计数归 0 = onAppHidden 整理当前会话+GLOBAL，AppForegroundTracker 同款不引 lifecycle-process，2026-10-19 M1）
│           ├── MainActivity.kt        · 唯一 Activity（启动入口）：installSplashScreen() 静态启动屏交接 → 检出崩溃标记直接承载崩溃兜底调试页；否则收集 themeSettings 定明暗/主题/动态颜色（同步镜像快照，首帧即真主题零闪变）+ 挂导航 + TTFD 信号 reportFullyDrawn（LaunchedEffect(Unit)+withFrameNanos 首内容帧后一次性上报，供 macrobenchmark/Baseline Profile 消费）；深链：handleDeepLink（校验 scheme/host）onCreate 于 setContent 前调一次 + onNewIntent 同路，deepLinkSessionId 一次性值传 AppNavHost（消费后置 null）
│           ├── di/                    · 装配层（Koin 依赖注入）
│           │   └── AppModules.kt      · Koin module：single ChatSelection + **single TodoListStore（T2 任务清单内存态）** + single SubagentLiveBus/AgentEventBus（子代理实时态 + 后台事件喂回）+ BootstrapService（七参：播种/纠偏/恢复 + 记忆沉淀 resumePending，2026-10-22 真会话化撤对账后）+ single<ToolCatalog>（本地工具 app 层汇合 moegirl/hanime/knowledge/workenv/image/memory/agent/todo 八组，列表顺序即 UI 搜索分区排序，知识/工作环境/生图/记忆/子代理/任务清单分区按组 id 分流；agent = `AgentToolDeps` 容器现场装配 → AgentRunTool + AgentSendTool〔子工具清单 lambda 延迟求值破构造环，D14；T4 真会话化〕+ TodoWriteTool〔T2〕；两处 get() = 同一共享 OkHttpClient——core:tools 与 core:network 无编译期依赖按类型传客户端；imageTools 末参 = 生图落盘目录 File(androidContext().filesDir, upload)——附件真相目录 D7）+ includes（17 个 feature module + toolModule + knowledgeModule + workenvModule + memoryModule + dataBackupModule + dataManageModule）
│           ├── navigation/            · 导航图 + 转场（路由定义已下沉各 feature/navigation）
│           │   ├── AppNavHost.kt      · NavDisplay 总装：start=ChatRoute，entryProvider 绑路由↔Screen（设置/助手/酒馆三组在同包 *NavEntries.kt；子代理会话页 SubagentChatRoute 直接注册〔2026-10-22，入口 = 配置面板「子代理」行点击〕）；转场按 Scene.key 字符串分流（⚠ 判定值同源取法 = 空壳 NavEntry 省略 contentKey 让库缺省参数自己算——defaultContentKey 是 internal 调不得，手工模仿公式会被库换公式打断〔2026-10-14 nav3 1.2.0 事故：缩放对静默变左右滑动〕）：chat↔home = HomePush/HomePop + zoomNav 缩放对，其余 Fade/Push/Pop；判定失效有哨兵日志（else 分支）；深链一次性值经出栈循环落回聊天页 open(sid)；详版 → design/功能/Home真换页/方案.md
│           │   ├── AssistantNavEntries.kt · EntryProviderScope<NavKey> 扩展：助手 feature 14 条 entry 装配（列表/详情/模型配置/思考/设置/Tavern 绑定/系统提示词/提示工程四子页/本地工具·MCP 两开关页）；SharedTransitionBridge 注入页面级 AnimatedVisibilityScope（助手三页 + 主页/资料页共用）；聊天页 entry 兼接配置栏四跳转；助手级世界书=单内置书——详情 entry 协程 ensurePrivateBook（无则自动建）后直达详情
│           │   ├── HomeZoom.kt        · 主页缩放转场驱动：pageVisibility（取 nav3 子转场，手势直接驱动）→ homeVisibility(zoomPair)（真=演缩放，假=恒在场）+ chatVisibility（时长反向：同段同长）+ resolveHomeFocal（锚点解析）；ChatZoomPane（不在场缩至 0.86）+ HomeZoomPane（0.72→1 长出 + 快速淡入）+ TransitionInputBlocker（转场期拦截防穿透）；⚠ zoomPair 只能外部入参（nav3 拿不到转场目标态）
│           │   ├── NavForegroundDecorator.kt · 栈顶门控 entry decorator（手势被吞根治层，2026-10-16）：逐 entry（含转场期间的旧页）provide LocalNavForeground（本页 key == 回退栈顶）；判定读 entries 发生在组合内 → 栈一变同帧重组、门控即时切换；实现模式对齐 nav3 官方 BackStackAwareLifecycleNavEntryDecorator（那件降 lifecycle，本件只发信号不动 lifecycle，影响面收窄到返回手势）
│           │   ├── NavTransitions.kt  · 页面切换转场（Fade/Push/Pop + HomePush(420)/HomePop(360)，Navigation 3 全局共用）：HomePush/HomePop = chat↔home 专项零视觉时长载体——scaleIn/scaleOut 目标恒 1f（零像素变化，只为撑满转场时钟：nav3 不设 KeepUntilTransitionsFinished，载体为 0 会把出场页立刻拆掉、缩放中断；载体时长＝两页 tween 时长 ⇒ 进度与 fraction 同轴）
│           │   ├── SettingsNavEntries.kt · EntryProviderScope<NavKey> 扩展：设置家族 entry 装配 + HomeSettingsSlot——设置主页不是 entry（是 home 页签），内容经 slot 注入 home 容器；slot 刻意只收 pushSubPage 单入参不收 backStack：子页推栈属非缩放对，收成单入参则缩放对闸门只写一次（2026-10-19 ③起另收 bottomOverlayInset: Dp——悬浮栏总高穿给设置页签垫滚动末端内衬）；其余装配 = 个性化枢纽与四子页（外观/聊天/通用/调试） + 主题/字体配置与创建×4 + 本地工具×3 + MCP×2 + 知识库×2 + 记忆×2（总览/文件编辑，2026-10-19 M1） + 工作环境×4（列表/详情/容器列表/容器信息页，M3） + 数据详情×2 + 数据管理×1 + 提供商×2 + 抓包/日志×2
│           │   └── TavernNavEntries.kt · EntryProviderScope<NavKey> 扩展：全局酒馆三件套 9 条 entry 装配（预设×3 / 世界书×3（列表纯全局；助手级单内置书直达详情见 AssistantNavEntries）/ 正则×3；正则全局入口 = RegexGroupRoute 组列表 → 点组进 RegexRoute(groupId)，助手级/预设级 ownerAssistantId/presetId 复用同套脚本 entry）
│           └── infra/                 · 应用级基础设施（启动引导 + 崩溃守护）
│               ├── BootstrapService.kt · 首启播种内置服务商/助手到 Room（幂等；播种并行旁路不阻塞）+ 权威纠偏：DataStore 四读并行 → syncStartupMirror 回填 SP 镜像 → 解析助手（权威键非空**且未悬空**才回灌；空或指向已删助手 = 兜底选首助手并持久化；⚠ 取首个/查播种判空一律 assistantsNow 直查——Flow 快照在 upsert 后仍是写前旧值，读它 = 兜底静默跳过，2026-10-15 真机定罪）→ 会话校验（存在+归属+开关开：有效 restoreSession、失效 revokePrimedSession 只撤预填）——首帧由 ChatSelection 读镜像预填、本服务随后纠偏；⚠ 顺序铁律：会话归属校验必须在助手解析之后（先校验会误判归属不符吞掉恢复）；任何分支不建空会话；+ 记忆沉淀触发⑤启动补漏 resumePending（7 天窗，15s 延后避冷启动抢帧，失败仅 MineLog.w——注入 consolidationScheduler 第七参，2026-10-19 M1）+ **子代理孤儿扫除（v36 行随消息存亡：进程死留下的悬锚行开机旁路清一次，失败仅 MineLog.w）**
│               └── CrashGuard.kt      · 全局未捕获异常钩子：垂死进程经 CrashReportStore 同步留档（堆栈+日志+标记）后交还系统默认处理器（自持 store 实例，不依赖 Koin 就绪）
│       └── res/                       · 静态资源（只进 app/src/main/res/）
│           ├── drawable/              · 图标 / 背景 / 分割线 / 选择器
│           │   ├── ic_launcher_foreground.xml · 启动图标前景层（黑底白 M）
│           │   └── ic_splash_wordmark.xml · 启动屏矢量文字标（288dp 画布 + 居中组 0.89×：All That Is , Mine + 所见皆属我 MineChat 转曲路径；标题同色描边加重字重 + 标题镜像倒影（scaleY=-1 + aapt:attr 线性渐变 30%→透明 + clip-path 镜像带）；色引 @color/splash_wordmark_*·splash_reflect_*）
│           ├── mipmap-anydpi-v26/     · 只放启动图标
│           │   └── ic_launcher.xml            · 自适应启动图标
│           ├── values/                · strings / themes / colors（启动期最少）
│           │   ├── colors.xml         · 启动期颜色（启动图标背景 + 启动屏纯白背景/纯黑文字标/倒影渐变两色）
│           │   ├── strings.xml        · 仅 app_name（应用名；其余 UI 文案已下沉各 feature strings.xml）
│           │   └── themes.xml         · 启动主题（Theme.MineChat + Theme.MineChat.Starting 静态启动屏：纯色背景 + 居中矢量文字标，parent Theme.SplashScreen）
│           ├── values-night/          · 启动屏暗色（跟随系统深色模式）
│           │   └── colors.xml         · 纯黑背景 + 纯白文字标 + 白色倒影渐变（色值单一来源，矢量不复制 drawable-night）
│           └── xml/                   · FileProvider 路径配置（单一 provider 权威 = app 清单 com.mine.minechat.fileprovider）
│               └── file_paths.xml     · cache-path 两面：camera（.）+ rich_external（richcontent_external/ 单目录——富内容 B 类「外部浏览器打开」T7/T8b；宿主只留最新一枚可再生临时文件）
│               └── file_paths.xml     · 相机拍照临时缓存路径
│   └── src/release/generated/baselineProfiles/ · 真机采集 Baseline Profile（RMX3823/Android 16/API 36，伞任务 :app:generateReleaseBaselineProfile；HRF 29,408 行 3.25MB，旅程 = 冷启动首帧 + 消息列表上滑×2/下滑回尾，includeInStartupProfile=true 故两文件同量；AGP 自动并入 release 的 art profile 合并链、与 src/main 手写种子取并集，再采集 = 重跑任务覆盖更新；装机闸教训 = ddmlib 会话安装可能撞 ColorOS USB 安装确认，先手动 adb install 一次即通）
│       ├── baseline-prof.txt         · 全量 profile（HSPL/SPL 方法清单：启动 + 滚动热路径）
│       └── startup-prof.txt          · 启动子集 profile（startup dex 布局优化专用）
│
├── feature/                        · ② 功能模块层（16 页面各一 android-library，仅依赖 core:model + core:domain + core:designsystem；chat 另依赖 core:renderengine 渲染引擎 + core:highlight 语法高亮引擎）
│   ├── chat/                       · 聊天核心（namespace com.mine.minechat.feature.chat）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（依赖 core:model/domain/designsystem/renderengine/highlight；显式 androidx.core.ktx；buildConfig=true——高频日志埋点经 BuildConfig.DEBUG 加闸，release 由 R8 移除；androidTest 基建 testInstrumentationRunner + junit 三件套；testImplementation junit5 + coroutines-test〔虚拟时钟，协调器测试专用，零 APK 影响〕；implementation androidx.webkit〔A 壳 WebViewAssetLoader + WebMessageListener〕+ coil-svg〔A 类快照矢量解码 D12，T6〕；testOptions.unitTests.isReturnDefaultValues=true〔2026-10-18 r2：JVM 单测踏进 groupMessageParts 的 debug 日志路径，桩返回默认值而非抛 not mocked——只影响单测进程〕）
│   │   ├── AndroidManifest.xml     · 模块清单：POST_NOTIFICATIONS（API 33+ 运行时权限，通知属 chat 故申明在本模块）+ WRITE_EXTERNAL_STORAGE maxSdkVersion=28（**富内容 FileProvider 归 app 主清单单一实例**——同类名双声明合并期冲突，T8b 实证修；feature 侧运行时拼 ${applicationId}.fileprovider 零编译依赖）
│   │   ├── NOTICE.md               · 外来源码与二进制溯源登记：**富内容本地资产台账**（2026-10-12 P0：tailwind-3.4.16.js / js-yaml-4.1.0.min.js / font-awesome-4.7.0.min.css / fontawesome-webfont.woff2 的来源 URL·许可证·sha256 全串·验证记录；FA 字体 SIL OFL 1.1 知情项；Google Fonts 刻意不本地化理由；Tailwind 版本钉死 + 换代须同步 VENDOR_VERSION）
│   │   ├── src/main/
│   │       ├── java/com/mine/minechat/feature/chat/
│   │       │   ├── ChatUiState.kt   · 聊天状态：messages（驻留窗口）+ versions + generating + draft + 顶部标题栏（sessionTitle/headerSubtitle）+ hasOlder（窗口未铺到链首 ⇒ 顶部预取该继续上翻；短会话恒 false）/ loadingOlder（顶部浮条显隐判据）+ sessionLoading（无缓存首切 ⇒ 骨架屏判据，2026-10-16 方案 A）+ awaitingFirstToken/awaitingRound（首响等待与轮间等待分立——滚动意图③只认前者的上升沿，2026-10-17）
│   │       │   ├── ChatViewModel.kt · 聊天页门面（薄壳）：按 nav entry 创建随页面销毁，只转发不起协程不持生成态——构造器 internal 收 ChatGenerationHost（进程级单例），转发 uiState/errorEvents/noticeEvents/sessionScrolls + notifier（只维护在屏态）+ 16 个入口（发送/重生成/滑版本/删/编辑/loadOlder/思考档/压缩/会话选建新/取消等）；生成态与编排全在宿主 ⇒ 换页不断生成、VM 重建读同一 StateFlow 气泡不丢
│   │       │   ├── ChatGenerationHost.kt · 生成宿主（internal，Koin single，随进程不随页面）：持 _uiState 基底 + _live 在飞表 + 双事件总线 + savedScrolls 寄存；对外 uiState = combine 派生（generating 按会话算）；scope 主线程调度；六件套协作类必须 Lazy（否则回冷启动首帧；providerRepo 上提为属性供 ChatMessageOps 解析当前协议）；在飞两半分属 TimelineWriter/Launcher；init 换肤快照仓 sweep（文件数帽）；markdownPreheat 装配（MarkdownPreheat(settingsRepo)，随 sessions 注入）；richPreheat 装配透传（Koin single RichContentPreheat，随 sessions 注入，2026-10-14）；**第七件 consolidationScheduler**（Lazy 同口径——writer onPersisted 通知沉淀触发①一轮成功 + sessions onSessionLeft 触发③切走，2026-10-19 M1）；装配详版 → design/claude/architecture.md §3.1
│   │       │   ├── ChatGenerationLauncher.kt · 生成协程生命周期半（internal）：jobs Job 表（键=令牌，跨会话并发）+ launch（登记 Job 供「停止」取消、终局幂等摘在飞态、Main.immediate 无挂起时补一次收尾）+ runFor（错误兜底：CancellationException 原样上抛，其余经 generationErrorText 分类——onFailure 回调由宿主分流：正看该会话→Snackbar，否则失败通知）+ cancelCurrent（只取消当前显示会话）
│   │       │   ├── ChatLiveGeneration.kt · 在飞生成态 + 叠加（internal 纯函数，JVM 可测）：LiveGeneration（replyId/sessionId/swipeGroupId/parts/awaitingFirstToken/awaitingRound〔轮间等待：工具回填完→下一轮首 delta，与首响分立防滚动意图③误触发〕/assistantId）+ withLive 幂等叠加三分支（含 replyId 替该条/replacedId 原位替/否则追加；**空占位**——新轮从 register 起叠加空 parts 占位、首 delta 原地长出、列表结构零变化（§3.9 首现语义 2026-10-14；重生成等待期豁免：原位替换遇空占位会塌方）；live 空或重生成等待期原样返回同一实例，靠引用比对）+ liveFor/isGeneratingFor 按会话判
│   │       │   ├── ChatTimelineWriter.kt · 在飞注册表唯一写者 + 落库收尾（internal）：register/attachSession/markFirstToken（每轮首 delta 各熄一次：清 awaitingFirstToken + awaitingRound）/markRoundAwaiting（工具轮收尾亮轮间转圈，2026-10-17）/updateParts（经 StreamFrameCoalescer 合并窗）/remove（幂等，clear 防幽灵补写）；persist 两入口收尾三步序即契约（带 stats 任务级统计 + lastUsage 末轮真实 usage，2026-10-22 上下文环）：①落库→→②reload(sessionId)→③摘在飞态（②先于③防空洞帧）；onPersisted = 完成通知唯一判据；scheduleFlush 宿主注入
│   │       │   ├── StreamFrameCoalescer.kt · 流式增量落屏合并窗口（internal）：窗口内同 key 多次 delta 只留最后一份 parts、到期尾随补发一次 ⇒ 下游链（withLive 叠加/气泡重组/换肤变换/Markdown 重解析）每帧至多一遍；parts 是全量快照，合并只改「何时写」不改「写什么」，不丢字；⚠ 只在主线程用（HashMap 不加锁）；STREAM_COALESCE_MS = 16L；承重论证详版在类 KDoc
│   │       │   ├── ChatMessageOps.kt · 消息级操作（internal，宿主协作类）：onSwipeVersion/onDeleteMessage/onEditMessage/onThinkingLevelSelect/onCompressParamsChange；门卫 = isGenerating 按显示会话判（他会话生成不拦本会话）、协程走宿主 scope（换页不断落库）、重载走显式 reloadCurrent()；压缩双值一次 copy 同写两列（分两次写会露中间态），弹窗两项合法才回调；**思考档位直切只动当前模型所属协议那一份**（currentProviderType 按 currentModelId→模型→提供商→类型解析，未知回落 OpenAI；写回时等于协议默认则摘键）
│   │       │   ├── ChatGenerationRunner.kt · 生成管线协作类（internal）：解析模型/服务商→绑工具→ST 拼 prompt→SSE 流式累积（工具多轮**不限轮**〔2026-10-17 工具循环预算：MAX_TOOL_ROUNDS=6 静默斩断退役，边界 = 轮间上下文预算 + 溢出恢复 + 用户停止 → design/功能/工具循环预算/方案.md〕、错误回填自纠、取消 NonCancellable 落库）→回调增量/收尾 parts（onFirstToken 为 generate() 入参——跨会话并发需令牌）；轮间预算 = 工具结果回填后 core:domain ToolLoopCompactor.shrinkIfNeeded（80% 线两段式）+ 流式失败且判上下文超限时 recoverFromOverflow 后原请求重试一次；轮间等待转圈（onRoundAwaiting 回调：工具跑完即亮、下一轮首 delta 熄灭——2026-10-17 验收反馈「轮间无加载态=体感卡死」）；任务级统计收集（GenerationStatsCollector：轮起点/首 delta/流收完/dispatch 前后/Done.usage 五点打点，persist 带 stats 落库——2026-10-17 统计栏改版）；每轮正常收完记 lastRoundUsage（末轮真实 usage），落库时与累计分立（2026-10-22 上下文环）；finishPersist 正常收尾且非空才落库、空响应判错；persistPartial 取消与失败一视同仁非空即落库，失败带「已保留已生成的内容」类型上抛；**extraBody = `assistant.thinking.forType(provider.type).buildExtraBody()`**（按当前模型所属协议取那一份，缺配置回退协议默认——这是三协议思考注入的唯一来源，Gemini 顶层 reasoning_effort 事故即此处取错协议所致）；工具回环内每轮**逐轮重置** nativeBlocks 与 roundTexts，回填下一轮 assistant 消息时带 `nativeBlocks`（Claude thinking 块）+ 本轮正文（官方要求 assistant 消息原样回传，漏正文同属「重建消息」）
│   │       │   ├── ChatParts.kt    · 生成管线 part 流水（internal 顶层纯函数组，2026-10-17 自 ChatGenerationRunner 拆出守 300 硬门，同包 FinalPartsTest 零迁移）：appendPart（同类型连续段合并 + 离开思考态结算结束时间）/ closeOpenThinking（工具插队关口）/ finalParts（收尾归一：滤纯空白正文、思考段补结束时间、工具行去执行中态）/ appendToolImages（2026-10-18 图片生成 D6：工具结果 images URI 逐个追加 Image part，空列表零变化；Image = 展示/落库通道不进任何 prompt——ChatInputMapper 历史映射忽略 Image）
│   │       │   ├── GenerationErrorText.kt · 生成异常 → 用户可读文案映射（internal fun generationErrorText，错误分类集中处）：网络族按类型映射中文可行动提示（DNS/超时看门狗/拒连/证书/IO 兜底，原始细节归抓包·日志页）、业务异常自带文案透传、无 message 回退类名、InterruptedWithPersistedPartial 解包 + 追加「已保留已生成的内容」；消费侧按 notifier.isViewing 分流：在看→底栏 Snackbar，不在看→失败通知
│   │       │   ├── SessionCache.kt · 会话驻留快照（internal data class）：messages（驻留窗口 = 自 anchorId 至链尾，非整链）+ versions（全量，切版本要认出同轮全部版本）+ anchorId（窗口首条 id；null = 铺满全链）+ paged；⚠ paged 区分两种「铺满」：false = 链一页装得下（链长过一页该开始分页），true 且锚 null = 已翻到链首（重载绝不能把窗口缩回链尾）；派生规则集中 Companion.from 与 at（一张表一个值，半缓存类型上不存在）
│   │       │   ├── ChatSessionManager.kt · 会话状态协作类（internal）：切会话占位 + 草稿记忆 / reload(sessionId) 显式目标（单次查询同快照；缓存无条件写、正显示才写屏）+ reloadCurrent() / adoptSession 首发收养（sessionLoading 恒 false）/ switchSession 占位切壳写 sessionLoading（无缓存且非新聊天 ⇒ true，读回即 false；appendUser 已迁 ChatTimelineWriter）；缓存 = LruMap(8)；messages = 驻留窗口、reload 保留已翻锚、loadOlder() 锚上移一页；chainForPrompt = AT_DEPTH 唯一收口（已分页回补全链——prompt 历史长度不变）；switchSession/reload 同程换肤快照 promote（写屏前提升进 L2 ⇒ 首帧即皮）+ 三装载点同发正文解析预热（markdownPreheat.preheat：异步不阻写屏，顺序以记忆滚动位为中心）+ 富内容快照态预恢复（richPreheat.preheat 同锚同窗，2026-10-14）+ onSessionLeft 回调（切走通知沉淀触发③，2026-10-19 M1）
│   │       │   ├── ChatHeaderWatcher.kt · 顶部标题栏订阅（internal，宿主 init 挂 watch）：combine 当前会话行流（selectedSessionId flatMapLatest SessionRepository.observeById——重命名只改会话行不碰 selection 流，标题随行热更新）× currentModelId × currentAssistantId → 刷 sessionTitle + 副标题（助手名/模型名(提供商)，无模型隐藏）；标题由流携来不二次读库；同源附带动作（新聊天态开场白重建）经 onChange 回调挂入
│   │       │   ├── ChatRegenerator.kt · 重生成消息协作类（internal）：按角色分派——assistant = 同组流式追加新版本 / user = 截断其下子树重发首条；虚拟开场白拦截；目标会话/助手在点击瞬间同步快照（协程体内再读与发射前快照不同源，并发下会刷错屏）；重生成跑宿主 scope（launch/runGenerate 由宿主注入：Job 登记 + 终局清理 + 提示按「是否在看」分流）；在飞态与旗标由 TimelineWriter/宿主派生流承接；resetAfter 之后重载显式带目标会话；**生成都包 withContext(AgentSessionContext)（归属修正 2026-10-22：期间 agent_run 派发挂本会话、锚 = 新分支终稿）**
│   │       │   ├── ChatSendCoordinator.kt · 点发送动作链（internal）：门卫 isGenerating + 无助手同步门卫（内存空指针原地拒绝：不清草稿不丢附件，2026-10-15 根治旧「静默吞消息」——旧路径协程内才发现 null：撤回气泡+草稿已清+附件已丢+零提示）→点击瞬间快照助手与历史→登记在飞（先于任何 suspend）→乐观上屏→协程内校验助手未变且仍存在（失效撤回乐观气泡+**恢复草稿与待发附件**+Snackbar 告知，用户输入不丢）→建/收养会话→附件改名→落库用户消息→选中会话→生成；时序契约在 KDoc；改名硬约束：①落库前（落库行 = 已发文件参照源）②气泡/落库/提示词三处同一份 parts；发送前压缩排落库用户消息前，真压过 appendUser 后补 reload（⚠ 不得排其前——乐观气泡被顶掉）；**生成都包 withContext(AgentSessionContext(session.id, replyId))（归属修正 2026-10-22：agent_run 派发挂本会话、锚 = 本轮 replyId）**
│   │       │   ├── ChatCompressor.kt · 压缩聊天侧接线（internal，宿主 lazy）：手动/自动两档共用一份实现只差 Trigger（compressNow/forSend），门禁全在 Planner；CompressConfig **五项**从助手行摘（modelId / windowTokens 分母【经 modelRepo 取聊天模型那行再 chatWindowTokens】/ triggerPercent / keepPercent / targetTokens，后三项原样不夹范围），生效值只由 effectiveTargetTokens 一处解析；forSend 不抛异常（失败/超时返原链发送零阻塞，仅透传取消）；compressNow 空会话/生成中当场拒；Skip 与失败只手动档出声；落库失败降级本轮不压；**摘要行 insertSummary 落库成功后回调 onContextCompacted（T7 第⑥触发器）**；详版 → design/功能/自动压缩/方案.md
│   │       │   ├── ChatGreetingSeeder.kt · 开场白播种协作类（internal，懒播种两段式的 feature 侧：竞态编排 + UI 投影 + 预热）：新聊态虚拟开场白气泡（vg 稳定 id、可滑切/改/删不落库）+ 代际令牌防串台 + 等皮/预热时序（治A 双跳/治C 稳定 id/第四装载点/夜十四宏指纹等待链）；域规则半段（候选裁决/逐条独立宏解析 Default/守卫落库）= core:domain GreetingSeeder、预览态（版本文本+当前位）= GreetingPreview 值对象；铁律只在新会话创建瞬间写：切进已有会话清 pending + hasAnyMessage 空检 + 助手一致性校验三道闸
│   │       │   ├── ChatDisplayScripts.kt · 显示端正则脚本流（方案 B 收集面 → design/功能/显示正则通道/方案.md）：currentAssistant × 预设头表→预设内建脚本取回（未绑/悬空→null，口径同组装侧）→flatMapLatest 三路 Room Flow（助手私有受 regexEnabled 门控/预设内建/引用全局按 referencedRegexScriptIds 序跳过缺失，三级拼接 ≡ 组装侧）→任一脚本增删改/启停/换绑即时重发→渲染侧即时换肤；只喂显示通道，prompt 管线不消费
│   │       │   ├── ChatScreen.kt    · 聊天页薄壳（无状态）：DI 收六流（含 providers——解析当前生效协议 providerTypeOf(currentModelId, models, providers) 供配置区「思考」取那一份；effectSettings 首帧走镜像快照〔2026-10-14〕——重进毛玻璃/涌动/侧边栏不闪默认态）→rememberChatDisplayBundles 打包 + Snackbar 双总线 + BackHandler 关抽屉 + notifyGate（rememberChatNotificationGate）两处消费：维护在屏态；onSendClick 首行触发首次授权，规则全住 notifier + 背景 hazeSource；胶囊双击→主页、五跳转经 (String)->Unit 走 app 壳（红线：chat 不识他家路由；2026-10-22 +子代理会话页）；模型选择弹层只列 CHAT（chatSelectable 过滤），modelName 解析仍吃全量 + 文件尾私有 ShellApprovalMount（koinInject ToolApprovalGate，collect pending 队首弹 ShellApprovalDialog、三选→resolve，M2 审批接线）+ **富内容宿主穿线（T6）**：koinInject RichContentHost → 两个 Local（协调器+激活器）盖整棵会话树 + LaunchedEffect 换肤 updateTheme + 文件尾挂 RichContentActivationLayer（缺省开关关 ⇒ 路由全走源码卡，宿主完全惰性——T8 开闸）；上下文环 = 取当前链末条 lastUsage + 生效模型窗口 → ComposerBindings（2026-10-22）
│   │       │   ├── SubagentChatScreen.kt · 子代理会话只读页（2026-10-22 真路由化：同主聊天 Activity 窗口，状态栏/IME/导航条走主窗口既有设置——Dialog 三个 inset bug 根治）＝主聊天同壳只做三减法：去左上/右上、顶栏 = **左向返回** + **description 短标题**（缺省回退任务原文）+ 模型·状态·用时·tok·sub-id、ComposerBar 只读（readOnly + 关手势 + **生成动效接线：generating/awaitingFirstToken 下发——胶囊呼吸/旋转 + 停止图标纯指示，2026-10-22 修二**，草稿本地 + **底行显示子代理模型 displayName**）+ **视觉三件套同款**（AssistantBackground 背景层挂 hazeSource〔取父会话助手〕+ Scaffold/顶栏透明 + ComposerBar 毛玻璃悬浮）；消息流 = **真 MessageList**（跟随/钉底/FAB/IME/轮间转圈全套，流式修复 2026-10-22）+ LiveBus 结构化 parts 分槽流（步边界连续生长；**修一/修三 2026-10-22：尾部思考 finishedAt 盖章〔正文/工具跟上即收，主聊天 appendPart 同款〕+ createdAt 计时复活 + runningTool 执行中工具行入列**）+ 原生 ChatMessage（无映射层）（top 走裁切、底部 inset 走 contentPadding ⇒ 消息从输入条底下穿过、两侧相切）；数据 = observeMessages
│   │       │   ├── ChatScreenData.kt · 聊天页装配层（internal）：rememberChatDisplayBundles（自采四流，userProfile 与 preferenceSettings 首帧均走镜像快照——后者 2026-10-14 增，富路由两门不闪源码卡；打包 MessageDisplayConfig——含富内容两门 mermaid/richHtml 填 preference 值〔T8 接线〕——并每重组更新 DisplayMacroEvaluator）+ buildComposerBindings（纯函数：组 ComposerBindings 22 字段束〔含 providerType = 当前生效协议 + contextRing = 发送按钮上下文环〕，onSendClick 首行 notifyGate 时序保留；压缩两入口同名转发 VM）+ rememberChatSnackbar（双总线接线）
│   │       │   ├── ChatDrawer.kt    · 侧栏：切换助手/会话日期分组/多选标题栏/底置 置顶·删除（多选态）或日昼时钟卡（常态，active = 开闸 tick）；底部用户区住 home 设置页签，档案页唯一入口在那；置顶/删在 launch 前同步快照 ids/allPinned（协程内晚读恒空集）；滚动位经 drawerVM 普通字段透传 + onScrolled 回写（400ms 尾去抖落盘）；头部槽 DrawerHeaderSlot、多选操作栏 DrawerMultiSelectFooter（接线由下注入）
│   │       │   ├── ChatDrawerViewModel.kt · 会话列表 VM：observeByAssistant→分组 SessionListItem 三型 + 置顶头唯一守卫（一次性旗标——SQL 序交错双置顶头 = Lazy 重复 key 崩溃）+ 滚动寄存 drawerScrollIndex/Offset（⚠ 刻意普通字段非 State，防每滚动帧全树重组）；初值构造时同步读 ChatViewStateStore；写走 onDrawerScrolled（同值早退 + 400ms 尾去抖）、onCleared apply() 兜底
│   │       │   ├── SessionListItem.kt     · 会话列表项 sealed interface（PinnedHeader/DateHeader/Item）+ key/contentTypeTag 两属性收口：key 唯一性可证（行 = session.id、头 = hdr- 前缀，两类永不碰撞），contentType 按渲染形态分类（组头/会话行不共享槽池）
│   │       │   ├── ChatDimens.kt    · 侧栏抽屉共用尺寸（internal object：drawerMenuWidth 144dp——菜单横移量按列表级实测宽度算与行渲染两处共用，跨两文件故落 feature 级）
│   │       │   ├── component/       · 聊天页 / 侧边栏私有子组件
│   │       │   │   ├── ChatDrawerHost.kt · 抽屉宿主：ModalNavigationDrawer + ChatDrawer 面板（实测宽度由内部 onSizeChanged 收口；drawerState.isOpen 作 active 下传闸时钟卡）+ 挤压模式内容层 graphicsLayer 进度变换（缩放 1→0.92 + 1:1 右移，NaN/未测宽守卫；overlay 模式恒等变换；壁纸层由调用者放内容内部一起变）；drawerState 由页面持有（BackHandler/顶栏层跨用）
│   │       │   │   ├── ChatScreenFrame.kt · 聊天页抽屉宿主框（internal）：外层 Box 收 ChatDrawerHost（pushSidebar 挤压/覆盖）+ 内衬背景层 AssistantBackground（hazeSource 毛玻璃采样源，随抽屉挤压变换层内一起缩放平移）+ 内容槽（宿主装 ChatScaffoldContent）
│   │       │   │   ├── ChatScaffoldContent.kt · 内容骨架：透明 Scaffold + 居中双层标题栏（ChatTopBar）+ 底部 Column〔**TodoCard 进度卡（T2）** + ComposerBar（ComposerBindings 束透传）〕；内容 Box 顶部 overlay 两件：分页浮条 LoadOlderChip + 提示条 AppSnackbarHost（Top 放置，glassBlur 选风格包；语义双色恒 MineSolid——玻璃线已退出 snackbar 槽，方案 D7）；**LocalSnackbarState provide**（二十拍 2026-10-18：消息树深处〔代码卡长按复制〕直接发条的通道口）；contentCache = LruMap(4) + 写前引用同一性守卫（值没变的普通重组不写，流式期每块新 list 照常写）
│   │       │   │   ├── ChatSessionSwitcher.kt · 会话切换器（2026-10-16 自 ChatScaffoldContent 拆出独立文件）：AnimatedContent 覆盖淡入（新槽 250ms / 旧槽 200ms，对齐 M3 MotionTokens；旧槽经 CachedContent 快照防残影）+ 无缓存首切两段式（方案 A）：sessionLoading ⇒ 先进 SessionLoadingSkeleton，内容到达 Crossfade 300ms 浮现（骨架门四判据：非新聊天 + 本槽=当前会话 + 装载中 + 占位无内容；缓存命中永不进骨架——渐进管首次、缓存管回滚）；CachedContent / contentCacheMax 随迁；generating/awaitingFirstToken/awaitingRound 三态同款会话闸（旧槽不吃当前会话轮间态，2026-10-17）
│   │       │   │   ├── AssistantSwitcher.kt · 顶栏助手切换器：当前助手显示条（头像+名+下拉箭头）→ 等宽圆角下拉菜单；触发行 AssistantSwitcherTrigger（实测宽度经 onWidthChanged 回传主体供下拉等宽用），主体持 expanded 态 + Box{触发行 + 下拉菜单}
│   │       │   │   ├── SessionDrawerList.kt · 抽屉会话列表骨架：LazyColumn + key + contentType + onSizeChanged 实测宽度供全行菜单横移 + rememberLazyListState 滚动记忆 + snapshotFlow 回写 VM；拆分为三件：DrawerListScrollMemory（效应对声明序即契约）/DrawerSessionItemRow（置顶/删落库直连）/SessionRenameDialogHost（重命名，remember(targetId) 现名快照）
│   │       │   │   ├── DrawerSessionRow.kt · 抽屉单条会话行：圆角高亮 + 多选勾 + 长按菜单（右对齐）+ 组头（置顶/日期）+ 幽灵菜单守卫（DisposableEffect：Lazy item 回收时弹窗随槽销毁、onDismissRequest 不回调，残留态会让菜单滚回视口凭空弹出）；⚠ 菜单外 0 尺寸包裹 Box 不可撤——DropdownMenu 锚取宿主 bounds.bottom，整行作锚会让菜单下坠一行；行内容拆 DrawerSessionRowContent，Row 修饰符链与包裹留主体
│   │       │   │   ├── DayNightClock.kt · 日昼夜时钟卡：卡底随主题透明，只留滑轨·滑块/夜间星点/底两列界限字；当前时间为 8sp 小字挂滑块下方跟随（在 DayNightTrack 内）；日落/日出标 10sp；15s tick + active = 抽屉开闸；文字辉光仅暗底（primary tint + blur 近似）
│   │       │   │   ├── DayNightSky.kt · 时钟卡昼夜分段数学与星空：日落 17:59/日出 05:54 硬编码常量 + 段内进度 + 星窗 21:00–05:00（两端 30 分钟渐显渐隐）+ drawStars（16 星，色 = 主题 onSurface）
│   │       │   │   ├── DayNightTrack.kt · 时钟卡轨道 + 滑块：左段 primary 渐变/右段 onSurface 12% + 滑块 1s easeOutCubic 插值/跨段瞬移（SnapThreshold）+ 呼吸光晕（primary 25%）+ 日/月图标弹跳切换 + 随动当前时间（8sp tnum 挂滑块正下方、夹取全程在轨道内；轨道区 46dp）；随动小字拆 DayThumbTimeText（BoxScope 扩展，自测宽）
│   │       │   │   ├── ShellApprovalDialog.kt · workenv_shell 审批弹窗（M2方案 §3.5：消费闸门 pending 队首〔不按会话过滤 = 知情项〕；AlertDialog back/外点禁用**必须显式三选一**〔工具 invoke 正挂 CompletableDeferred 等 resolve〕——拒绝（error 色 DENY）/ 放行本会话（ALLOW_PROCESS，键 envId:toolName 杀进程复位）/ 仅放行此条（ALLOW）；命令原文等宽字体可选中 200dp 超高内滚；ephemeral 不落消息库；无状态纯组件，接线已落地 = ChatScreen ShellApprovalMount collect 闸门队首弹本件；@Preview）
│   │       │   │   └── NoRippleClickable.kt · 无水波纹点击 Modifier 扩展（internal，AssistantSwitcher 消费）
│   │       │   ├── composer/        · 输入栏
│   │       │   │   ├── AttachSheet.kt      · 胶囊弹层 = 附件区 + 配置区（BottomSheet，单击胶囊唤出）：附件区相机/图库/文件三按钮，三选一收敛 rememberAttachPickers，三路先落待定目录（相机 newCameraFile 直拍、图库/文件 importContentUris 趁授权热读入；取消/失败即删 pending）+ 配置区 ConfigSection（**六配置块：思考/工具/绑定/压缩/记忆/子代理**，新项往下追加；压缩两参与「立即压缩」透传，本文件不持压缩逻辑；providerType 透传给配置区；记忆/子代理 = 收弹层再开 sheet）；跳转类与压缩分派先关弹层，思考档直切不关
│   │       │   │   ├── ComposerBar.kt      · 输入条气泡：附件行 + 5 行上限自增输入 + 表面风格槽 composer（玻璃/纯色质感，Modifier.surface 收口）/键盘感知（贴底直角）+ 气泡后处理剜 1dp 格线环（drawDecorPillHole；胶囊表面视觉与周期动画归节点自持）；配置区透传（思考直切/四跳转 + 压缩两参 + 立即压缩 + **记忆/子代理两 sheet 可见态**；providerType 随束下发；contextRing 只透传发送按钮，2026-10-22）；**readOnly 五吞**（发送/附件/模型/配置/停止点击——生成动效仍随 generating 画、按钮恒指示态，2026-10-22 修二）；拆四件 ComposerDraftSync/ComposerBubbleColumn/ComposerTextInput + **ComposerBindings.kt**（2026-10-13 拆出守 300 硬门）
│   │       │   │   ├── ComposerBindings.kt  · 输入栏「一次性捆绑包」（23 字段束〔2026-10-22 +onOpenSubagent：点子代理行导航〕：ChatScreen 层组好·ComposerBar 单处解包，会话态不入束传）；含 `providerType: ProviderType?` = 当前生效协议，配置区「思考」据此取那一份配置（null = 协议未知 ⇒ OpenAI 口径兜底）+ `contextRing: ContextRingData?` = 发送按钮上下文环（null = 不画）
│   │       │   │   ├── ContextRing.kt       · 发送按钮上下文环（2026-10-22）：ContextRingData（输入/输出/窗口）+ contextRingSweep 角度夹取（合计 ≥100% 先保输入、输出吃剩余）+ ContextRingOverlay 三段弧（轨道/输入/输出，12 点顺时针、圆头、1dp 内缘、700ms 扫弧）
│   │       │   │   ├── SessionMemoryViewModel.kt · 会话记忆 VM（sessionId 跟 ChatSelection 走三流 flatMapLatest 切会话 / tab 两栏页签 / organize() 会话路双桶 / createFile(name)〔页签定栏，随会话存亡〕/ clearHistory / message）
│   │       │   │   ├── SessionMemorySheet.kt  · 会话记忆 sheet（会话级：标题 + 右侧三钮 + body〔按 category 列过滤，高 520 上限〕+ 底部两栏页签〔用户画像/综合记忆，三级同构〕；空态一行；@Preview）
│   │       │   │   ├── SubagentViewModel.kt · 子代理会话 VM（T4：selectedSessionId.flatMapLatest → repo.observeByParent 本会话子代理列表；openTranscript(id) 拉存库消息日志 / closeTranscript）
│   │       │   │   ├── SubagentSheet.kt  · 子代理会话 sheet（T4：标题 + 数量 + CardGroup 列表〔任务一行 / 状态·用时·token / sub-id 尾〕+ 点行 → 收 sheet + 导航进 SubagentChatScreen（真路由页）；@Preview 无）
│   │       │   │   ├── TodoViewModel.kt · 任务清单进度卡 VM（T2）：selectedSessionId.flatMapLatest → TodoListStore.list 本会话清单流（零持久化）
│   │       │   │   ├── TodoCard.kt     · 任务清单进度卡（T2，挂输入条上方）：清单非空才出现（expand/shrink 缓收）；收起一行 =「任务清单 · 进行中条目 · 完成数/总数」+ 旋转 chevron（点行展开），展开 = 全条目（✓ 完成带删除线 / ▶ 进行中 / ○ 待办）；**高度动画住圆角 Surface 内侧**（animateContentSize，ui-rules §3.9；行高恒定、单条 2 行封顶）
│   │       │   │   ├── ScheduleRuntime.kt · 定时唤醒运行器（T3，进程级自持 scope）：30s tick 扫到期未投递条目广播 wakes（首 tick = 启动补漏）；confirm = 一次性停用 / 周期重算下次；TICK_MS=30s
│   │       │   │   ├── ScheduleWiring.kt · 定时唤醒投递接线（T3）：收 wakes，仅目标会话可见 + 空闲 + 草稿空时灌草稿并走正常发送（显式用户消息拉起一轮），成功后 confirm；否则保持到期态等下次
│   │       │   │   ├── SessionMemoryDialogs.kt · 会话记忆两弹窗（SessionCreateFileDialog label 按页签给栏 + SessionHistoryDialog 四态 run 列表 + 状态行四态文案 sessionStatusText〔D13：运行中带进度行〕+ run 行 token 尾注〔T2：pt+ct tok〕）；@Preview
│   │       │   │   ├── ComposerBottomRow.kt · 输入条底按钮行：模型图标（32dp 热区 + BrandIcon）+ 胶囊热区（单击附件/双击主页/长按振动；表面 drawBehind 自绘 + LocalHomeZoomAnchor 锚上报（onGloballyPositioned 报中心 = 壳缩放焦点））+ 发送/停止按钮（灰圆 Surface + SendStopIcon；**32dp 圆内缘叠 1dp 上下文环**〔ContextRingOverlay，生成中隐藏，2026-10-22〕）；三按钮都在本文件内（私有 Composable），只绘制面下沉 ComposerDecorPill.kt / SendStopIcon.kt
│   │       │   │   ├── ComposerDecorPill.kt · 中央装饰胶囊绘制双层拆分：drawDecorPillHole 在气泡层剜 1dp 格线环（Clear 需气泡离屏合成）+ drawDecorPillFace 在胶囊节点层描白线柄与生成周期四色渐变环（等待闪动/接收旋转；经节点自绘才整节点飞）
│   │       │   │   ├── ComposerDimens.kt   · 输入栏共享尺寸（internal object ComposerDimens：barMargin/buttonSize/pillWidth）
│   │       │   │   ├── CompressDialog.kt   · 压缩对话框：两个必填数字框（目标 tokens + 保留比例 %）；量程引 core:model（目标 COMPRESS_TARGET_TOKENS_MIN/MAX、保留 COMPRESS_KEEP_PERCENT_MIN/MAX；与助手页共用不自写数字）；两项合法才回调，任一非法禁用「立即压缩」（屏面值 = 压缩用值）；两框 remember(DB 值) 播种互不覆写；输入只收 0..9 + isError 红框；「立即压缩」在 dismissButton 槽 → compressNow()，点即关窗（Snackbar 回声）；模型未配 error 色提示 + 禁用
│   │       │   │   ├── ConfigDialogs.kt    · 配置区两个居中对话框：ThinkingLevelDialog（与 designsystem 的 ThinkingLevelSlider、思考子页滑块同源，切档即写库立即生效，可连续调不关框；「详情」关框跳思考子页，「完成」只关）+ ToolsChooserDialog（一行两全圆胶囊：本地工具实底 primary、MCP 透底 + outline 描边，点击直跳助手对应开关页）；压缩对话框见 CompressDialog.kt
│   │       │   │   ├── ConfigSection.kt    · 胶囊弹层·配置区（新配置项一律往此追加）：思考/工具并排 + **记忆/子代理并排**（会话级对：记忆在思考下、子代理在工具下，2026-10-22 用户拍板）+ 绑定/压缩各满宽一行，**六块同构 ConfigTile**；本文件 = 开合状态 + 私有 ConfigTiles——思考（值 = **当前协议那一份**的档名〔`assistant.thinking.forTypeOrDefault(providerType)`，协议未知按 OpenAI 兜底〕，直切即写库）/绑定（值列已绑项，全空 =「未绑定」，跳绑定页）/工具（值 = 勾选总数，直跳开关页）/压缩（值 =「触发 X% · 保留 Y%」，触发档关着显「自动压缩已关闭」；点击弹 CompressDialog 改「摘要目标 + 保留比例」两参，onCompressParamsChange 一次 copy 同写两列；⚠ 压缩模型与触发比例属助手级完整配置、只在助手页 ⇒ 本 tile 是快捷入口，两面写同一行；模型未配走 TaskModelResolver）/记忆（会话记忆 sheet）/子代理（T4 子代理会话 sheet，放记忆旁；图标 = AppIcons.Agent，源 agent.svg，2026-10-22）
│   │       │   │   ├── ConfigTile.kt       · 配置块：单行「图标 + 标题 + 右对齐当前值」，高 48dp 可点（M3 Surface(onClick)）；标题不占 weight 恒取内容宽，值占余宽右对齐单行省略 ⇒ 窄并排块长摘要就地截断不挤标题；私有尺寸（圆角 16/内衬 14/图标 18dp）集中文件顶
│   │       │   │   └── SendStopIcon.kt     · 发送↔停止图标切换（箭头↔方块，双 Animatable alpha/rotation 旋转交叉淡入淡出，350ms）
│   │       │   ├── attachments/     · 附件（导入 + 输入区 chip）
│   │       │   │   ├── AttachmentFiles.kt  · 附件落盘两步：选档只读进 pending（图库授权一次性趁热即读；相机直写）+ 发送 rename 进 upload 目录（同分区原子零拷贝；setLastModified 供清理老幼门）；对外 importContentUri(s)/newCameraFile/promoteToUpload（空恒等；路径经 localPathOf 解码——⚠ 裸剥前缀误判 Uri.fromFile 转义态 ⇒ 滞留待定 ⇒ 启动盲删真丢）/discardPending；按 mime 判型
│   │       │   │   └── AttachmentChips.kt  · 输入区待发附件行（图片缩略图/文件图标 + 删除；缩略图 Coil model 经 localPathOf 解码——裸剥前缀会让转义扩展名图裂）
│   │       │   ├── background/      · 聊天背景（毛玻璃 hazeSource 采样源）
│   │       │   │   ├── AssistantBackground.kt · 助手背景层（渐变/背景图 + 渐变蒙层/纯色兜底；hazeSource 毛玻璃采样源，挂抽屉挤压变换层内随内容一起缩放平移）
│   │       │   │   └── MeshGradientBackground.kt · 动态网格渐变背景（基础色 + 3 光斑漂移，复刻 MR）
│   │       │   ├── message/         · 消息渲染
│   │       │   │   ├── LoadOlderChip.kt    · 「加载更早消息」浮条（internal）：TopCenter 胶囊（ContainedLoadingIndicator + chat_loading_older 文案 + surfaceVariant）叠列表顶·标题栏下，AnimatedVisibility 仅 loadingOlder 期间淡入；⚠ 走 overlay 不进 LazyColumn item——加 item 会平移全部下标，位置记忆（index+offset）与预取阈值都吃下标；尺寸私有集中文件顶；@Preview
│   │       │   │   ├── MessageList.kt      · 消息列表：单写者滚动接线（零直接滚动，只读记录 SavedScrollStore）；滚动副作用全住 MessageListScrollEffects（声明序即契约，透传 generating/末条 parts 签名给意图④ 前置合流）；本文件留贴底锚线 bottomPaddingPx（三处共用）+ 钉底观察器 + FAB 回底判定 + ListAnchor 构造（翻面落位原语，注入 director）；显示深度最新 = 0（≠ prompt 最新 = 1）；壳体与 item DSL 分拆三文件；hasOlder/onLoadOlder 透传预取，不新增列表 item（下标 = 公共坐标系）；末尾锚点 item **常驻收等待转圈**（AnimatedVisibility + EnterTransition.None 进场即时 + shrink/fade 300ms 缓收——§3.9：转圈瞬删+消息瞬插 = 下-上回弹已除，2026-10-14；visible = 首响等待 || 轮间等待〔工具循环，2026-10-17〕，滚动意图③只认前者上升沿）；item DSL 给末条传 streaming（生成期 chrome 门控，B1）
│   │       │   │   ├── MessageListBody.kt  · 列表壳（2026-10-09 自 MessageList.kt **纯搬运**，守 300 硬限）：CompositionLocal 下发（LaTeX 测量器 + RenderCommitTick + ListAnchor）+ LazyColumn（触摸标志 / 内边距 / 间距）+ 回底 FAB；rememberJumpFabVisible 随迁；二十拍起无 trackListTop（翻面退役）
│   │       │   │   ├── SessionLoadingSkeleton.kt · 会话装载骨架（2026-10-16 方案 A，Discord/Lody「shape without text」模式）：无缓存首切空窗的形状占位——几枚模拟对话节奏的灰底圆角条（surfaceContainerHigh 65% 主题槽随明暗、无文字无动效不闪）；内容到达由 ChatSessionSwitcher 内层 Crossfade 接管；缓存命中永不进（渐进管首次、缓存管回滚，§3.9 两环分工）
│   │       │   │   ├── MessageListScrollEffects.kt · 全部滚动副作用（internal）：八效应声明序即执行序——①记录（受闸）②IME 补偿（收集器逐 inset 步 send ImeDelta + imeMoving/imeClosing 动窗态；静默 ≥24ms 发 Trim 残差修剪、≥150ms 动窗收口）③Position 会话定位（收敛钉底，开闸）④Settle 落底⑤JumpToBottom 发送回底⑥**意图④ 前置合流**（末条 parts 签名参数效应：生成中 chunk 落屏的重组 apply 期即入队 Pin，requestScrollToItem 电平 pending 在增长自己的测量 pass 里被消费 = 首帧就位 + 上文同帧被顶上去，geo9「首帧在底部才被顶上去」根治，2026-10-14）⑦更早页预取（首见下标 ≤6 上升沿；不发指令故排最后；hasOlder 假即失效）⑧**关窗增长跟随**（倒数第二可见项 (index,size) 快照流——关窗动期流式长了多少即时 send ImeGrowth 多滚多少，末项是 15px 哨兵不增长，§3.10）；⚠③先于④（中途恢复令 Settle 闸弃，记忆不被落底抹）；positioned 闸防记录首帧写 Bottom 冲种子位（闸 .filter 别 return）
│   │       │   │   ├── MessageBubble.kt    · 消息气泡（user/assistant 角色区分）：显示正则临时换肤——**组合期零正则**（走 DisplaySkin.kt 异步入口 rememberDisplaySkinnedParts：空表原实例短路 / 命中即皮肤 / 未命中先原文 + Default 后台现算），流式逐字仅本气泡重算；编辑拿原 message；**复制双路**（默认原文；renderParts 显示层 ≠ 原文时向面板传 onCopyDisplay =「复制显示文本」，皮即屏上所见）；分组结果 remember(renderParts)；分组渲染块拆 MessagePartBlocks（富内容语境 per part：ProvideRichContentContext 下发 messageId+partIndex+双开关——块分派已抽 parts/PartBlockItem 三处同源）；渲染含 Summary → SummaryBlock（⚠ 防落 else 空气泡）+ 复制提取走 copyableText()（住 MessageActions.kt）；**空 parts 占位门**（§3.9 首现语义：整条不渲染 ≈0 高，rikkahub isEmptyUIMessage 同款）；**streaming chrome 门控**（B1 2026-10-14：末条流式期操作行+统计行 AnimatedVisibility 整组离场/生成结束缓入，行组无圆角非形状拥有者）；**块装箱接线**（2026-10-17：foldBlocks 门槛内零变化，>3 → 盒头卡 + 尾 3/粘性块渲染 + 离场块 grace 350ms 缓收〔守「消失一律缓收」——块被盒子「吸入」无跳变〕；2026-10-18 四拍：盒头常驻化——`boxPreexisting` 判据，首次组合时已存在的盒子直渲染零动画〔冷启动/滚动回场不再重放进场〕，活着期间才长出的才播 expandVertically 缓入）
│   │       │   │   ├── MessageBodyBubble.kt · 气泡正文体（2026-10-13 自 MessageBubble.kt 拆出守 300 硬门）：AssistantBodyBubble / UserBodyBubble 两角色体——填充/描边走表面风格槽 assistantBubble/userBubble（Modifier.surface 收口，气泡关 = untinted 无色玻璃/完全隐身）；⚠ **高度动画层位铁律**（ui-rules.md §3.9）：`animateContentSize` 只住拥有圆角的 Surface **内侧**内容列——外挂 ⇒ Surface 按终值测量而父级按动画值摆放 ⇒ 直角↔圆角逐帧互切 + 基线恒越线（2026-10-13 实测回退立据）；助手体垂直内边距 10dp（B2 2026-10-14 §3.9 首帧预算，用户点头；用户体暂 16dp）；本容器父级列**不得**再挂
│   │       │   │   ├── DisplaySkin.kt      · 显示换肤**异步**组合入口（rememberDisplaySkinnedParts(skin=DisplaySkinHandle)）：组合期零正则——初值 = skinnedPartsIfCached（命中即上帧皮肤 / 未命中即原文），未命中派 Dispatchers.Default.limitedParallelism(2) 现算 + 两档去抖（250ms 追踪 / 50ms 静默）；流式续接判据 sameSkinnedShape（同长度 + 前段同实例 + 尾 part **纯追加**）⇒ 不闪回素文本、版本切换绝不沿用旧皮；现算收尾 recordSettled 记账 → 磁盘快照仓（2s 去抖）；remember 键拆分——shown/lastShown 不含宏指纹（转场旧槽不闪原文）、LaunchedEffect 含（宏变即刷）；★ 禁组合期同步跑正则（第三方病态预设可冻死主线程，见 design/功能/显示换肤通道v2/方案.md）
│   │       │   │   ├── DisplayRegexPartCache.kt · 换肤逐 part 结果缓存（LRU 256，委托共享原语 SynchronizedLruCache 单锁）：skinnedPartsIfCached = 主线程零正则查询（命中即皮肤 / 未命中即原文 + 计数）；transformPartsCached = Default 侧现算 + fresh 条目集（CachedSkinParts/FreshSkinPart，记账落盘用）；键 =（角色, 深度, 脚本表**指纹**, 宏上下文**指纹**, part）——全值持久指纹而非实例身份 ⇒ Home 往返/进程重启照命中（快照层 D3）；可缓存性 D4 = 仅时序停链产物不入；流式换肤 O(parts)/帧 → O(1)/帧；对拍测试 = DisplayRegexPartCacheTest
│   │       │   │   ├── DisplaySkinHandle.kt · 换肤上下文柄：ChatScreen 一次装配（remember(脚本表, 会话, 仓)）整树下发——脚本表 + 脚本指纹（一次算就整树复用）+ 会话键（null = 新聊天虚拟期只现算不落盘）+ 快照仓私有引用；recordSettled = 现算收尾记账入口（fresh → Entry，D4 降级产物剔除）；指纹是持久值 ⇒ 柄换新实例键照命中；displaySkinHandle 工厂装配
│   │       │   │   ├── DisplaySkinSnapshotStore.kt · 换肤快照磁盘仓（cacheDir/display_cache 每会话一 .skin.json，可再生缓存）：promote = 会话加载同程把条目提升进 L2（原文指纹 rawDigest 校验防新原文贴旧皮；kind/messageId 对不上即跳）⇒ 冷启动首帧即皮零正则；record = 主线程安全缓冲 + 2s 尾随去抖 flush（读-合-写 + temp/rename 原子写 + 写期间新到条目重排补轮）；条目帽 256/字节帽 4MB/文件帽 16（sweep 按 mtime，孤儿文件不再被读取触达由帽挤出）；坏文件当空（MineLog.w）；kotlinx.serialization DTO
│   │       │   │   ├── DisplayRegexSlowListStore.kt · 慢脚本名单 SP 仓（display_regex_state/slow_scripts）：设备级持久——冷进程装配期同步载入 ⇒ 病态脚本零次执行（DisplayRegexTransformer.installSlowScriptStore 装配一次）
│   │       │   │   ├── MessageActions.kt   · 消息动作行（拆分自 MessageBubble：版本切换 + 复制/重试/更多；编辑对话框挂面板外，预填取原 parts——变换后文本回填库会二次变换；**onCopyDisplay 可空参透传面板** + 文件尾公用提取 copyableText()〔Text+Summary〕与 copyTextToClipboard()〔静默〕）；版本切换块拆 MessageVersionSwitcher（单版本早退 = 零节点）；摘要行只留「复制」——切版/重生成/更多一律不挂：重生成会对摘要生成回复、编辑会变正文、删除会经 parent_id 级联掉折叠点后整段（唯一真丢数据处）；（换肤绝不产生/消灭 Summary part）
│   │       │   │   ├── MessageMoreSheet.kt · 消息「更多」底部面板（**复制显示文本〔条件项：显示层≠原文才露出〕** + 编辑/删除）+ 编辑对话框（输入框 = CursorFollowTextField 公共多行框，3~8 行）
│   │       │   │   ├── MessageDisplayConfig.kt · 消息渲染配置（渲染/展示开关（含 htmlEnabled=原生 HTML 白名单渲染，源自 PreferenceSettings.html；mermaidEnabled/richHtmlEnabled = 富内容 A/B 门〔T8 已接 preference.mermaid/richHtml，出厂双关〕，≠ htmlEnabled 各管各的）+ 用户/助手/模型身份，一次打包透传）
│   │       │   │   ├── MessageHeader.kt    · 消息头部（头像 + 名 + 时间日期，assistant 二选一 / user 跟开关）；⚠ AssistantHeaderAvatar 以 key(surging) 切瞬间重建整头像节点——item 缓存渲染下纯 clip 轮廓改不触发重绘，surging 完结那下终态轮廓不重建就永不上屏定格，重建首绘即须正确
│   │       │   │   ├── MessageStatsLine.kt · 消息统计行（2026-10-17 改版 → design/功能/统计栏改版/方案.md：两块各一枚图标 + 文字永不折行——[表盘] Nreq · tok/s 与 [知识库图标复用] Σtok · 缓存%，数据 = 本次生成累计；每块长按 280ms 浮窗〔块 1 模型/工具耗时·TTFT·TPS，块 2 缓存命中·未缓存输入·缓存读取·输出，松手即隐，Popup 独立窗层〕；落库不变量（2026-10-22 立约）：凡落库的生成回复 usage/stats 必写（provider 不回 = 真实 0 值）⇒ 两块无条件渲染、无隐藏分支；compactNumber/千分位 fullNumber/compactDuration 私有格式器）
│   │       │   │   ├── AssistantAvatar.kt  · 头像涌动形状钩子（rememberAvatarSurgeShape：生成中 Cookie6Sided 六瓣花边 3s/圈旋转；⚠ 回圆的上屏保证不在本函数而在 MessageHeader 的 key(surging) 节点重建——纯 clip outline 变更不触发重绘）
│   │       │   │   ├── GeneratingIndicator.kt · 生成中指示
│   │       │   │   ├── FollowState.kt      · 贴底跟随判定态（纯判定零执行，执行权全归 ScrollDirector）：following =「贴底」唯一真值；FollowStateObserver 三判定——脱离/回归/生成结束边沿复位 + Pin 点火**二源**（① parts 到达 / ② RenderCommitTick；**③ 反馈环 2026-10-18 十八拍退役**——逐帧 gap 点火 × 展开动画 = 视口传送主犯，漏掉的无信号增高走顶锚下淌）；**readingHoldUntilMs 读位静默窗**（UserReading 执行置 now+1500ms，窗内①②停火——展开+读位期视口纹丝不动，窗后流式钉底自动恢复，不碰 following/回归/IME 零状态机纠缠）；⚠ 铁律：点火源全外因、执行只认合流异步电平（同步点火=活锁 ANR）；效应体整段一个单元在 followObserverLoop，状态以 State 透传（按值捕获冻结首帧）
│   │       │   │   ├── RenderCommitTick.kt · 渲染提交脉冲：artifact 落地那一刻打点的计数（mutableIntStateOf，只比对变了没有）+ LocalRenderCommitTick 列表级 staticCompositionLocal（Producer = MarkdownText 异步回灌处，Consumer = FollowStateObserver 点火段）；气泡高度由 artifact 决定而非 parts，脉冲把钉底点火对齐到高度即将变化那一拍；Pin 永远造不出渲染提交——点火环不存在
│   │       │   │   ├── ScrollCommand.kt   · 滚动指令集（sealed interface，2026-10-18 十七拍 B批拆包自 ScrollDirector，lineGate 硬门）：**八指令** Position/Settle/Pin/JumpToBottom/ImeDelta/ImeGrowth/Trim/UserReading（**用户读位意图**：思考卡展开/收起等用户点开的交互前下发——置读位静默窗 1.5s，窗内观察器①②停火防展开期点火传送；③反馈环十八拍退役；ShiftContent 二十拍随翻面退役）
│   │       │   │   ├── LocalSnackbarState.kt · 提示条通道（二十拍 2026-10-18）：AppSnackbarState? 的 CompositionLocal，provider = ChatScaffoldContent（宿主 = 内容区顶部 AppSnackbarHost），消费 = 消息树深处（代码卡长按复制弹「已复制」绿条）；未 provide（Preview/弹层）= null 静默
│   │       │   │   ├── ScrollDirector.kt   · 滚动总指挥——全列表唯一滚动写者：**八指令**经单 Channel 串行；Position/Settle/Pin（钉底=合流异步）/JumpToBottom/ImeDelta（**下扎增量钳锚线**：每帧限同帧 layoutInfo 末项底边到锚线上方余量——锚线未到的量不预付，§3.10 九轮之根）/ImeGrowth（关窗增长相对补偿，正向不钳）/Trim（静止后残差平滑修剪 50ms，每窗至多一发；ImeDelta 到达即掐在飞 Trim 让路）/UserReading（**读位静默窗**：followState.readingHoldUntilMs = now+1.5s——窗内观察器①②停火、窗后流式钉底自动恢复，不碰 following/回归/IME = 零状态机纠缠，十八拍十七拍翻旗被回归判定一帧收回的败招换药）；执行 = 挂起式滚动于可取消子 Job，取消哨排除自家程序滚动（programScrolling）防误杀；隐式指令闸：脱离跟随/手指在屏/滚动中 → 丢弃；收敛 settle 3 帧 canScrollForward=false 停手；⚠ 同步强制重测 Pin = 活锁放大器
│   │       │   │   ├── ListAnchor.kt       · 列表交互上报通道（internal；2026-10-09 台账 #31 出生 = 翻面落位原语，**二十拍 2026-10-18 翻面退役后瘦身为读位上报**：alignTop/reportBlockTop/trackListTop/WindowY/ShiftContent 全链拆除）：`userReadingIntent()`（十七拍生 / 十八拍改静默窗）——上游（ThinkingBlock 点开）报「用户读位意图」→ onUserReading 回调（默认空）→ Director UserReading 指令；LocalListAnchor 未 provide = null（@Preview / 弹层空转）；组件只报交互意图，零直接滚动
│   │       │   │   ├── RichPerfProbe.kt · **P1 正文构建 / 富内容位图缓存测量仪表**（internal object，2026-10-18 十八拍滚动帧取证族拆除后跨项留用）：埋点 = 段耗时（纳秒入参）/ 事件计数；只写内存环形缓冲、滚动停止时 flush 汇总落盘（MineLog 汇点同步 append 会自造卡顿）；现役消费方 = MarkdownParseCache/MarkdownText（P1 正文构建）+ RichBitmapCache（T17）；滚动期帧间隔采集已随十八拍探针族退役
│   │       │   │   ├── BodyBuildProbe.kt · **P1 正文构建取证**（internal object，TODO(debug) 结案后删）：`buildAnnotatedString` 的专项账面 = 次数 / 合计 / 最大 + **形状**（节点·span·行内公式的累计与最大——一次 100 节点与一次 5 节点不是同一成本，只报均耗会掩盖）；独立于 RichPerfProbe（后者跨项留用，本类只服务 P1，且前者撞 300 行硬门）；产出即归零（与 flush 同拍）
│   │       │   │   ├── SavedScroll.kt      · 会话滚动位置记忆值：像素级 (index, offset) 对 + Bottom 贴底哨兵（离开在底=回来在底，切回收敛式钉底）；寄存体见 SavedScrollStore，MessageList 记录/恢复
│   │       │   │   ├── SavedScrollStore.kt · 会话滚动位置寄存口：interface SavedScrollStore { get/set } 与 MutableMap 同形（MessageList 两行换实现零改动）；实现 SavedScrollRegistry（单例）＝内存表全量 + 磁盘只记最后所在会话——仅写入会话==当前会话才写、400ms 尾随去抖、切走即取消在飞写、协程跑宿主 scope；构造期同步读最后位置入内存表（⚠ 必须先于任何组合，否则首帧被钉底）；磁盘口以 lambda 注入（JVM 可测）
│   │       │   │   ├── JumpToBottomFab.kt  · 「回到底部」悬浮 FAB（离底淡入缩放浮现，配色照 MR messageJumper：surfaceColorAtElevation(4dp)×65% 半透明；点击 = ScrollDirector 显式回底指令：恢复跟随 + 收敛落底）
│   │       │   │   └── parts/             · 内容块（分段渲染）
│   │       │   │       ├── MessagePartBlocks.kt · 内容块调度（Text/Thinking/Tool → 块，ContentBlock 带 partIndex = 富内容块标识 D7 要素；**2026-10-18 r2「图收进工具行」**：思考/工具运行中到达的 Image 收进折叠盒 steps、由 pairToolImages 配给工具行〔用户独立发图累积器为空不命中 → 独立成块，存量行为不动〕+ ChainStep 密封接口〔Think/Tool 带回显图/StandaloneImage 无主图兜底〕+ pairToolImages 纯函数〔图跟紧随其前的工具走，JVM 可测〕）；logPartBlocks 调试日志加 BuildConfig.DEBUG 闸（调用点在 MessageBubble 组合体内、流式期每 delta 一跑；release 被 R8 整段移除）；describePart 的穷尽 when = 新增 part 类型唯一编译逼出点
│   │       │   │       ├── MessageFold.kt     · 块装箱折叠策略（2026-10-17 三拍 → design/功能/块装箱/方案.md）：纯派生态不落库——超限链卡〔步数>3，流式在飞块豁免〕无论位置可进盒（纯工具链收纳口）+ 流式尾窗 3（在飞恒在场、超限不占窗）+ 完成态全收只保最终正文〔无正文不保底：>3 步纯链/中断任务照收，气泡只剩盒头卡〕；粘性块〔Image/Document/Summary〕永不进盒保序；FoldResult 盒/内联/boxAt 插位/三项计数 + foldKey 稳定键（链块取首步身份、流式尾步增长不变）；11 例单测（含完成态链卡 CCE 回归）
│   │       │   │       ├── FoldedBoxCard.kt   · 盒头卡 + 弹窗（块装箱 UI）：一行摘要卡「已收起 N 块 · 思考 a · 工具 b · 正文 c」点击开 Dialog——项头轻渲染、**点开项才组合真内容**（渲染级懒加载，复用 ThinkingBlock/AssistantBodyBubble）；弹窗高度动态（五拍：`heightIn(max=屏高×0.78)`+Column+verticalScroll；**十三拍窗口解耦**〔2026-10-18：Dialog 窗口恒为封顶高度（透明区不占视觉）+ 圆角卡窗口内自适应——逐帧 ViewRootImpl.relayoutWindow 根治，动态高度观感保留〕）；头列表弃 Lazy 回收换普通 Column——LazyColumn 有界约束只会撑满 max；PartBlockItem 共享块渲染器（内联/弹窗/grace 离场三处同源，自 MessageBubble 抽出）
│   │       │   │       ├── RevealBox.kt        · 揭示容器（2026-10-18 六~十拍，卡顿与观感对症 → design/功能/块装箱/方案.md）：`animateFloatAsState(spring(NoBouncy, StiffnessMediumLow))`〔十拍：即 AnimatedVisibility expand/shrink 默认 spec，最初的弹簧行感——匀速被用户否决〕+ 自定义 layout 修饰符——内容**满尺寸测一次**（约束恒定 ⇒ 测量缓存）+ 容器高度逐帧插值 + `clipToBounds` 裁剪揭示；**顶边钉死** `place(0, 0)`〔九拍：展开从首行起揭示（阅读序）〕；替代 `AnimatedVisibility(expandVertically)` 的逐帧变约束重测（真机 framestats：动画帧 14.8ms 中动画段 10.5ms）；**展开过即保留组合**〔十五拍·A 路根治：`everComposed` 门——收起不卸载内容（裁剪 0 高度、缓存不失效、零绘制），再点开零重建（旧 = 现场重组 21~31ms 整帧 spike = 「点开思考卡一下」真身）；首开仍付一次性成本〕；首帧已可见不播动画（无伪首现）；三消费方：盒子弹窗手风琴/ThinkingBlock 隐藏步骤段/ThinkingStepRow 内容
│   │       │   │       ├── TextPart.kt           · 正文块（Markdown 渲染入口，透传 markdown/latex/html 三开关）
│   │       │   │       ├── ThinkingBlock.kt      · 思考块（隐藏步骤段显隐 = **RevealBox** 裁剪揭示〔2026-10-18 六拍换药：AnimatedVisibility 尺寸动画逐帧变约束重测是卡顿源，观感不变——展开被容器一寸寸露出、收起被挡掉、关完才不渲染〕；外观走表面风格槽 thinking；步骤分派私件 StepItem〔r2：按 ChainStep 分派——思考/工具〔带回显图传 ToolStep〕/无主图兜底 ImageAttachment〕；折叠窗口按 pairToolImages 渲染步计数〔图不渲染时间线行 ⇒ 不占步数，「再显示 N 步」与可见行严格一致〕；**流式展开取证挂点已拆**〔2026-10-18 十八拍结案〕；展开交互先上报读位意图〔userReadingIntent → 读位静默窗：观察器①②停火 1.5s，顶锚下推纹丝不动〕）
│   │       │   │       ├── ThinkingStepRow.kt    · 思考步骤行（图标槽/右箭头/时间线内容区三私件；内容区 = **RevealBox** 裁剪揭示〔2026-10-18 六拍换药，同 ThinkingBlock〕；**内容区与标题行同源可点**〔2026-10-13：此前只有标题行可点 ⇒ 展开后点内容毫无反应；点击目标复用 clickTarget ⇒ 工具步骤「开详情 sheet」语义自动继承、不误收起〕；`modifier` 参数落根 Column〔2026-10-18 十五拍：ToolStep 挂呼吸 graphicsLayer 通道〕）
│   │       │   │       ├── ReasoningStep.kt      · 推理步骤（灯泡图标/标题三分支/右侧耗时三私件；子件内 thinkingTitle 空判保 K2 智能转换链；内容变化同拍打 RenderCommitTick + ReasoningPreviewTailPin 监听 maxValue 钉预览尾——思考高速大块冲底修；**预览钳制闩锁**〔2026-10-18 八拍：`clampPreview` when 状态机按迁移方向定钳——手动收起〔Expanded→Collapsed〕不钳=全量起收，自动收起〔Preview→Collapsed〕保持钳无跳变；旧 `isPreview = state != Expanded` 同帧翻闸把手动收起炸成一帧 全量→100dp + 渐隐 = 「没收缩先少一节」真凶〕；**正文 trimEnd 收尾**〔#40 HTML 空白语义 2026-10-16：结构性尾空白=排版噪音渲染侧削掉，回补 2026-10-13 #17 的 Gemini 尾 \n\n 治理；#39 原样纪元曾拆〕）
│   │       │   │       ├── ToolStep.kt           · 工具步骤（icon/label lambda 为 ToolStepIcon/ToolStepLabel 私件，呼吸动画取值留本件——**十五拍 C 路根治：alpha 以 `State<Float>` 不读值 + 全行 `graphicsLayer { alpha = …value }`（layer 块内读 = 只失效该层重绘、每 vsync 零重组；旧组合态读 = 2~4 次/帧重组，帧实测流式 worst 帧共犯）**，完成后恒 1f 静态；行尾 diff 徽章 `+N −M`〔extra 槽 = ToolDiffBadge，running 态无 arguments 不渲染〕；详情面板两档化 Hidden/Expanded〔回显图异步长高不塌缩〕：变更预览〔workenv 四件红绿块 → ToolDiff.kt〕置顶 + 请求参数 + 响应内容 + 回显图〔r2：pairToolImages 配对，与用户发图同款 ImageAttachment〕，时间线不独立成块，有内容即 expandable；分区壳唯一同形容器 ToolSection〔r1 泛化 content: @Composable——标题样式/间距单点〕+ ToolJsonSection 薄壳〔JSON 段专用〕）
│   │       │   │       ├── ToolDiff.kt           · 工具 diff 纯模型与解析（2026-10-19 → design/功能/工具diff预览/方案.md，r1 整洁债收敛）：DiffLine/ToolDiff（`Kind{EDIT,WRITE,DELETE,MOVE}` 独立形态类型，UI 按之派生覆盖写标注）+ parseToolDiff 纯函数——白名单只认 workenv 四件（⚠ 名字与 core:workenv `TOOL_NAME` 人工对齐，改名两侧同步；feature:chat 不依赖 core:workenv），四形态统一走 buildDiff〔delete/move = 单行退化形；edit：old_text 红块前 + new_text 绿块后，空 new_text 纯删除；write：全绿 + Kind.WRITE 标注〕，坏 JSON/缺参/其他工具 → null 调用方回退现状；截断 = 单侧 50 行 + 单行 500 字省略号，徽章计数取截断前真值；\r\n 归一；internal JVM 可测）
│   │       │   │       ├── ToolDiffBlock.kt       · 工具 diff 渲染件（同方案）：ToolDiffBlock 红绿行块——全宽背景 + 行首 +/- 符号 + 等宽 12sp/16sp + 横向滚动〔IntrinsicSize.Max 钉列宽防锯齿〕，容器复用 codeBlock 风格槽同质感同圆角，长按复制〔「已复制」绿条通道对齐代码块〕，截断尾注 + 覆盖写标注（Kind 派生）；DiffLineRow 行件自管色（按行种类读红绿档，调用点零颜色知识）；ToolDiffBadge 行尾徽章（labelSmall 染色、零值省略、不撑行高）；配色 = ExtendColors 红绿档 slot1 底 + slot8 字〔明暗同索引对称，零新增色板〕）
│   │       │   │       ├── AttachmentContent.kt    · 附件渲染（图片等比铺开 + 文件卡片；气泡图 Coil model 经 localPathOf 解码——裸剥前缀会裂转义扩展名图；**尺寸预定 2026-10-18 跳变修**：AsyncImage 解码前零高 = 内容事后长出可见跳动，本地文件 BitmapFactory 只解 bounds（亚毫秒）+ LruMap 64 路径缓存拿宽高比先 aspectRatio 占位，首帧即最终高度，探不到退原行为）
│   │       │   │       ├── SummaryBlock.kt     · 压缩摘要卡（方案 → design/功能/上下文压缩/方案.md）：只读卡片——Settings_ContextCompress 图标 +「上下文摘要」+ ≈N token（estimateTokens 现算）+ 右箭头展开收起（rememberSaveable），hint 恒显，展开后 TextPart 渲染摘要正文（三开关与气泡同源；外观走表面风格槽 summary）；⚠ 永不接删除等写操作（parent_id CASCADE 连带删整段下游 = 唯一丢用户数据处，见 MessageActions 特判）
│   │       │   │       ├── ChatPartsDimens.kt    · 内容块共享尺寸
│   │       │   │       └── richtext/            · 富文本渲染（对齐 MR richtext）
│   │       │   │           ├── MarkdownText.kt       · Markdown 正文（解析 → Compose）：入口薄壳（实现分 MarkdownBlocks/MarkdownInline）；htmlEnabled 开=白名单渲染、关=剥壳；内容/开关变化 snapshotFlow 异步重解析 + 按位置重组（⚠ 禁 key(content) 整树重建）；解析产物走 MarkdownParseCache（parseToArtifactCached）；artifact 落地打 LocalRenderCommitTick 脉冲 + 预算富内容块序号（pre→文档序 IdentityHashMap，LocalRichBlockOrdinals 下发）；**根 Column spacedBy(12.dp) 供给块距**（#40：空白字符不再供给间距；rikkahub blockSpacing 同款量级——空行=段落结构的视觉表达由这档承担）；块级分派 MarkdownBlock 的文本节点分支 = #40 HTML 空白语义（collapseText 换行保真 + trim，纯空白节点不渲染）
│   │       │   │           ├── MarkdownBlocks.kt     · 块级渲染实现（MarkdownText.kt 配套）：MarkdownTagBlock（单图检测 → style 经 ProvideTextStyle 成子树默认 → TagDispatch）/ 标题（继承样式 + text-align）/ 列表（li 内行内 run 合并，#40：纯空白 run 整段丢弃 + 边缘 trim，见 HtmlWhitespace.runNodes；**间距两档 rikka 同款**：松散〔项间空行⇒GFM 包 p〕=12dp、紧凑=4dp，项内子块同档）/ 代码块元素 → **MarkdownCodeBlocks.kt**（2026-10-11 拆出守 300 硬门）/ p 兜底共用 styleTextAlign 对齐 / 未知标签含块级子走容器分派（hasBlockChildren）/ details 折叠卡 / 引用体子块 spacedBy(12dp) / **hr 素线**（呼吸位由 spacedBy 供给）；围栏日志加 DEBUG 闸
│   │       │   │           ├── MarkdownCodeBlocks.kt  · 代码块提取 + **富内容路由挂点**（2026-10-11 自 MarkdownBlocks.kt 拆出守 300 硬门）：<pre> → language/code 提取（裸围栏 html 嗅探 looksLikeHtmlDocument 兜底——症状①：ST 开场白 ``` 无语言包整份 html 文档；**2026-10-12 变体扫描吸收三类漏判**：前导注释/长噪音把文档头挤出 64 字符窗、`<!doctype` 后多空格或 `>` 直接收尾、BOM 开头）→ RichContentRoute.decide 分流（Rich ⇒ RichContentBlockCard、缺位/不认 ⇒ MarkdownCodeBlock 照旧——方案 §3.2）；分流诊断日志 TODO(debug)
│   │       │   │           ├── MarkdownHtmlContainer.kt · 原生 HTML 块容器（与 MarkdownBlocks.kt 配套）：HtmlContainerTags（div/section 族 9 个）+ HtmlDispatchBlockTags（可独立成块标签全集，混排分派与兜底判定共用）+ hasBlockChildren 纯函数（JVM 可测）+ HtmlBlockContainer（混排内容按行内 run 合并 + 块级子递归分派，style text-align 两路生效；#40：flushInline 纯空白 run 整段丢弃 + 边缘 trim（HtmlWhitespace.runNodes），Paragraph 侧 trimEdges 关闭防双扣；**子块 spacedBy(12dp)** rikka Container 同款）
│   │       │   │           ├── MarkdownDetails.kt    · <details>+<summary> 折叠卡：detailsParts 拆解（首 summary = 标题 / open = 默认展开 / 余归折叠体）+ 折叠卡 Composable（箭头旋转 + rememberSaveable + animateContentSize，外观与折叠动画对齐思考卡；折叠体可递归嵌套块，**子块 spacedBy(12dp)** #40），外观走表面风格槽 details（同代码块），仅 htmlEnabled 进入、关则剥壳；标题行 DetailsHeaderRow 私件
│   │       │   │           ├── MarkdownInline.kt     · 行内段渲染：DOM inline 节点 → 单条 AnnotatedString（粗斜体/删除线/行内代码/链接/数学占位）；#40 HTML 空白语义：文本节点 = **collapseText(wholeText)**（换行保真：\n=换行永不折空格、2+ \n 封顶 1 空行、纯空格 run 折 1；DOM wholeText 仍逐字=守恒/导出真相）、br=append('\n') 永生；Paragraph 入口带**边缘 trim**（HtmlWhitespace.trimEdges，flush 场景 trimEdges=false 防双扣）；htmlEnabled 白名单行内 HTML 带样式渲染、余剥壳；splitByImages 按顶层 img 切段（升块级 MarkdownImageBlock，appendInline 保 alt 兜底；分段列 4dp）；测量器优先取屏级共享 LocalLatexMeasurer（LRU 跨 item 存活），Preview 回落自建
│   │       │   │           ├── HtmlStyleExtractor.kt · ST `encodeStyleTags` 对等物（**字符串阶段先摘**，解析器不得有机会吞）：闭合 `<style>` 提 CSS 并整段摘除（非贪婪）/ 闭合 `<script>` 连内容剔（DOMPurify 行为）/ **未闭合只摘标签、内容留正文**（守「绝不丢正文」）⇒ ExtractedMarkup(html, css, anomalies)
│   │       │   │           ├── HtmlDisplaySanitizer.kt · 显示端清洗（ST `DOMPurify.sanitize` KEEP_CONTENT 等价，台账 #33 问题二）：head 子节点前移进 body / style·script 兜底（未闭合区**显式转文本**——DataNode 内容渲染器不迭代）/ 渲染不认的标签剥壳留文本 / **不碰任何空白字符**（#40：DOM=源真相，折叠与 trim 全在渲染层 HtmlWhitespace 完成）/ **文本守恒兜底**（应可见−可视 > 300 且可视不足 1/3 ⇒ fallback，调用方换纯文本文档）；产出 SanitizedDisplay(css / expectedText / visibleText / anomalies / fallback)
│   │       │   │           ├── HtmlWhitespace.kt     · HTML 空白语义结算（全局 #40，2026-10-16；**DOM 不被改写**，折叠全在渲染层、换副本）：用户裁定「跟 rikkahub/MT 一样」+ 真机修正「换行是内容」；#39 修对的三样保留（br 永生 / markdown 软换行→br 管线不动 / 守恒不吞字），终态语义：**行内换行保真**（collapseText：1 个 \n=1 换行永不折空格〔text() 折 \n = #38 原 bug，真机当日修正〕、2+ \n 封顶 1 空行、纯空格 run 折 1）+ **纯空白节点不渲染** + **边缘 trim 且穿入未知行内元素**（trimEdge 边界向内走：折空 T 跳过、裸 summary 类标签深克隆削其内部首/末 T〔test-mc.md 病灶〕、块级子/br/img/代码族止步）+ **块距全走样式**（根/容器/引用/折叠体 12dp、列表松 12/紧 4、hr 素线）；runNodes = 空白 run 丢弃 + trimEdges；trimEdges（Paragraph 入口默认，flush 场景关闭防双扣）/ collapseText（行内折算，生产表达式）
│   │       │   │           ├── HtmlStyle.kt          · HTML CSS 内联样式子集（纯数据 JVM 可测）：style 白名单七属性 + #hex 3/4/6/8 位（8 位重排为 AARRGGBB）与约 40 具名色（rgb()/hsl() 回落继承色）+ font-size 多单位换算 + WCAG 暗色校正（低对比硬编码色向白/黑小步混色保色相，带背景色则以自身背景计算）+ blockSpanStyle/styleTextAlign 块级入口 → SpanStyle
│   │       │   │           ├── MarkdownCodeBlock.kt  · 代码块卡片（**二十拍 2026-10-18 翻面退役**：原双击 Y 轴翻面 + 背面复制钮 + LocalListAnchor 落位全拆；现**长按整块 = 复制全文** → 屏幕顶部绿条「已复制」〔LocalSnackbarState 通道，AppSnackbarHost Top；弹窗/Preview 内 null 静默〕）；CodeBody 按语言走语法高亮（未注册语言/超长退纯文本；异步化——rememberHighlightedAsync，主线程零 tokenize）；布局 = 12sp/16sp 等宽 + 横滚不换行 + 外框走表面风格槽 codeBlock
│   │       │   │           ├── CodeHighlightText.kt  · 高亮渲染层：唯一组合入口 rememberHighlightedAsync（异步化：缓存命中/空串/超长 = 同步终值零闪烁，未命中先纯文本占位、Default 侧补色，三层退化不变；去抖：增长期至多每 250ms 刷一版追踪 + 稳定 50ms 出终版——两档判据 = 距上次 tokenize ≥250ms 立即刷、否则 delay(50) 被键变更取消即零 tokenize；上限 = 8192，lastTokenizeAt = 无键 remember 计时器跨 code 变更存活）+ token→AnnotatedString（Plain append、Styled withStyle）+ styleForScopeTier（scope 父回退、耗尽 fallback）+ styleForScope（scope→SpanStyle）→ 结果经 HighlightCache（线程安全）；引擎单例 = 文件级 by lazy
│   │       │   │           ├── HighlightCache.kt     · 高亮结果出组合 LRU 缓存（与 MarkdownParseCache 同走 core:model 的 SynchronizedLruCache 原语）：键 = (代码, 语言, 调色板)，值 = AnnotatedString，MAX_ENTRIES=128（2.5 页代码块量级，2026-10-14 自 32 扩容；access-order 与单锁都在原语内）；⚠ 键含整张调色板而非 isDark——调色板 fallback 槽位取当前主题 onSurface，仅明暗分桶会串色；解决 LazyColumn 离屏回收后回滚主线程冷重算
│   │       │   │           ├── MarkdownImageBlock.kt · 块级图片（外框走表面风格槽 imageBlock 同代码块 + Coil SubcomposeAsyncImage：loading = 160dp 定高 ShimmerBox 占位、failure = 居中 Composer_Image 图标——无占位则 painter 尺寸未知外框塌成扁条；整框点击 → ImagePreviewDialog 全屏预览）；Coil 图体为 ImageBlockAsyncImage 私件、框壳留本件
│   │       │   │           ├── ImagePreviewDialog.kt  · 图片全屏预览对话框（纯黑全屏 Dialog 不占根：可缩放图 + 单击关闭 + 右上关闭钮 + 底部居中下载钮（图标 = Chat_TokenOut）；保存中转圈进度防连点；API 26–28 需先 WRITE_EXTERNAL_STORAGE；结果 Toast 提示）
│   │       │   │           ├── ZoomablePreviewImage.kt · 可缩放预览图（Fit 黑底 + 双指捏合 1x–5x + 放大后拖动平移·钳制图缘不出视口 + 双击以点击点为中心 2.5x↔回 1x；pan 本地坐标乘回屏幕像素图跟手；加载中=白圈进度、失败=Composer_Image 图标）
│   │       │   │           ├── ImageSaver.kt          · 图片下载存相册（Pictures/MineChat：三源 http(s) 浏览器 UA 直下 / data: base64 / content://·file: resolver，原始字节不转码；API 29+ IS_PENDING 两段式免权限、26–28 公共目录直写 + DATA 列索引；文件名 URL 末段清洗·data: 时间戳；全异常吞掉返 false 绝不崩 + 每处吞失败落 MineLog.w（TAG=ImageSaver，标出在哪一步 + src 截断 120 字））
│   │       │   │           ├── MarkdownTable.kt      · 表格（GFM 竖线表：两遍测量 + 横向滚动）
│   │       │   │           ├── MarkdownMath.kt       · GFM 风味覆盖（段内 EOL→<br />，对齐 ST breaks:true）+ 数学抽取（$$/$ → 占位符）+ 行内占位合并（appendMathAware/appendMathInline：LatexInlineMeasurer 同源测量，失败 null → 字面回退不静默吞）+ holdTrailingHalfTag 流式半截标签防闪（入口截尾未闭合标签片段，防 jsoup 自动补全闪一帧；裸 <、a<b、<中文不误伤）+ **protectFenceLines 围栏行保护**（2026-10-12，见 MarkdownFenceProtect.kt）；解析日志加 DEBUG 闸
│   │       │   │           ├── MarkdownFenceProtect.kt · 围栏行保护（2026-10-12 真机实证根修 + 变体扫描补严）：CommonMark HTML 块（type 6 名册〔允许同行还有内容，如 `<div>x</div>`〕/ type 7 任意标签独占一行）**止于空行**，块内一切都是裸 HTML ⇒ 紧随的 ```html 围栏行被吞、**围栏从未开启 ⇒ 整份 HTML 没被装进代码块**（真机形态 `…\n</maintext>\n```html\n<!DOCTYPE html>…`：文档头/yaml 段留在块外 ⇒ **前段纯文本 + 无语言缩进代码块 + 尾围栏字面量**，日志 `top=[maintext,pre] lang=[] head=[</script>…]`）——治法 = 行级单遍，HTML 块态下遇缩进 ≤3 的围栏行先补空行再放行（纯结构操作，围栏本就可打断段落 ⇒ 对既有正确内容零影响；判定前 trimEnd 吸收行尾空格/CRLF）；围栏内 / 未闭合 raw-text（script/style/pre/textarea）内一律原样透传；**覆盖 = 「止于空行」的 type 6/7 全部成因**（真机案即此；未闭合 raw-text 属人工构造、不臆造闭合标签）；纯函数、JVM 可测（MarkdownFenceProtectTest + FenceProtectVariantProbe 30 余变体扫描）
│   │       │   │           ├── MarkdownParseCache.kt · 解析产物出组合 LRU 缓存：键 = (内容, latex 开关)，值 = MarkdownArtifact（Parsed(html+formulas) + jsoup Document，下游只读、跨组合共享安全），MAX_ENTRIES=128（2.5 页，2026-10-14 自 32 扩容；委托共享原语 SynchronizedLruCache 单锁；键与消息共用同一 String 实例，兼作跨线程安全发布）；parseToArtifactCached 统一入口——冷组合与流式两通道读写，回滚命中 = 零解析零 jsoup；清洗步异常退守纯文本文档（守恒兜底同款语义），入口绝不抛；装载期预热写入方 = MarkdownPreheat
│   │       │   │           ├── MarkdownPreheat.kt  · 正文解析装载期预热（滚动卡顿治理第 2 层，2026-10-14 取证立项：冷启动主线程同步解析 2-12ms/条、一页 50 条外推 150-400ms）：ChatSessionManager 三装载点（切会话/重载/翻页）交本页消息，Default 池逐条并行解析入 MarkdownParseCache——冷组合从同步解析转命中（异步做在组合之前而非之后：产物决定布局，首帧异步 = 无占位裸替换的突兀感〔感知交付定调 ui-rules §3.9〕，故 miss 保留同步兜底）；preheatIndices 纯函数定顺序（记忆滚动位有效 ⇒ 视口窗优先，否则新者先行）；markdown 关不热、latex 每次读权威流 first()；新预热取消旧预热
│   │       │   │           ├── MathText.kt           · 公式渲染薄壳（委托 core:renderengine 适配层 LatexFormula = huarangmeng/latex 引擎）
│   │       │   │           ├── MathBlock.kt          · 块公式（居中 + 横向滚动）
│   │       │   │           └── richcontent/         · 富内容渲染（快照+激活，方案 → design/功能/富内容渲染/方案.md；D17 全归 feature:chat）
│   │       │   │               ├── RichContentModels.kt · 协调器数据契约（纯 JVM）：RichBlockId/RichRenderSpec（缓存键原料）/RichSnapshotPayload（Svg|Raster + aspectRatio = 定高唯一依据）/RichActivation 族/RichBlockState/RichRenderEngine（render 带 document = 定格实载文档）/RichRenderJob/renderWidthBucket 宽度桶/captureHeightPx 一屏截高
│   │       │   │               ├── RichContentMemoryGate.kt · **内存压力公共门**（T13：app 壳 onTrimMemory 转发进来；宿主 init 自注册——不对 Koin 解析〔解析即建实例反破惰性〕；未装配 = 无可释放 = 零动作；阶梯本体在宿主 onTrimMemory）
│   │       │   │               ├── RichContentRoute.kt · 路由判定（§3.2 纯函数 JVM 可测）：normalize（html/htm→html、mermaid→mermaid、其余 null 不路由）+ decide（A 门 mermaidEnabled / B 门 richHtmlEnabled 互相独立〔坑点 #15〕；关或未知语言 → PlainCode 照旧源码卡；协调器可用性与块序号缺位的降级归调用侧）——ToolStep 复用 MarkdownCodeBlock 不经此路由（待裁 #7）
│   │       │   │               ├── RichContentLocals.kt · 组合局部穿线（LocalListAnchor 先例，不捅穿 TextPart→MarkdownText 五层参数链）：LocalRichContentCoordinator + LocalRichContentActivator（宿主 T6 在 chat 根 provide——激活器 null = 双入口不露出）/RichContentContext + LocalRichContentContext（消息侧 per part：messageId+partIndex+双开关）/LocalRichBlockOrdinals（pre→文档序，MarkdownText per artifact 预算）+ ProvideRichContentContext 入口
│   │       │   │               ├── RichContentBlockCard.kt · 快照卡容器（§3.4 列表层，零活 WebView）：Ready ⇒ SnapshotFace（宽高比定高 D4 + 激活双入口：长按整面 + 右上展开钮——2026-10-15 起 html 一律 ③ 出 Raster，无 Native 档分支）；粘性面：新代次待渲期持上一版快照（治C 只按 blockId 键）+ 首渲在飞无粘性 ⇒ RichPendingFace 中性占位（#36）+ Failed/流式挂起 ⇒ MarkdownCodeBlock（失败定格 D18）；左上复制钮 = 块源码直达剪贴板
│   │       │   │               ├── RichSnapshotFaces.kt · 富内容**两种快照面**（internal）：RasterSnapshot（B 类 PNG 字节 → RichBitmapCache 取位图：首帧 peek 命中直出图不闪、未命中 await 单飞解码；失败兜「快照概述」占位不崩）/ SvgSnapshot（A 类 SVG 文本 → coil-svg 独立 ImageLoader 矢量解码，ContentScale.Fit 等比贴面）
│   │       │   │               ├── RichBitmapCache.kt · **快照位图缓存**（治「字节命中、解码照付」——快照仓只缓存 PNG 字节，解码产物活 remember ⇒ 离屏回收即失效 ⇒ 滚回重解；实测见 docs/渲染 §4.1）：**键 = PNG 字节数组引用身份而非 spec 参数**——粘性面在新代次待渲期仍显示旧 payload 而 spec 已是新 revision，用 revision 当键会**串图**；解码在 Dispatchers.Default + 同键单飞；trim() = 隐藏档清仓；**预算 64 MiB**（2026-10-13 结案轮由 32 MiB 上调——实测工作集 ≈43 MiB〔大卡×2×16 + 小卡 11〕> 32 ⇒ 32 MiB 轮逐出 7、命中仅 3/12；64 MiB 轮**逐出归零、命中 8/10**）
│   │       │   │               ├── ByteBudgetLru.kt · **按字节预算的 LRU**（internal；SynchronizedLruCache 只支持条目数上限，而本场景单条重量差异极大 ⇒ 按条数设预算必超支）：get 命中即刷新新鲜度 / put 单图超预算**拒收**返 false（调用方照常显示，只是不入缓存）/ 逐出从最久未访问端挤至回到预算内 / 逐出只丢引用不 recycle；刻意纯 Kotlin 零 Android（android.util.LruCache 在本地单测是空壳 stub，逐出行为测不了）
│   │       │   │               ├── RichContentCoordinator.kt · 表格协调器（纯 JVM，scope 单线程）：串行队列 + 代次护栏（出队/写入双校验）+ 取消=作废 + 超时降级 + settle 去抖流式门 + 失败不毒化 + 幂等（Failed 不重试）+ isIdle()（内存门判据）+ emitIntermediate 中间发射 + restore 预恢复直填 + warmRestore 暖仓快道 + capture(spec, document) 定格通道：跳 settle；成功覆盖同键换实例；失败/超时回滚前态
│   │       │   │               ├── RichContentPreheat.kt · 富内容快照态**装载期预恢复**（滚动卡顿治理续，2026-10-14；与 MarkdownPreheat 同三装载点同窗口顺序，热「渲染态」而非解析产物）：症状 = 冷进程富块首组合 Idle ⇒ 源码卡，要等 卡内 request → 150ms settle → 队列 → 引擎 → 仓命中 → Ready 才换快照卡（实测 200-400ms 两段式）+ 位图再一跳解码 ~31ms；修法 = 装载点（切会话/重载/翻页）在 Default 先于组合——逐块**与卡内同构**提取（jsoup 产物 pre 序 + 语言/裸围栏嗅探 + RichContentRoute.decide 同开关，blockId/revision 逐字节同构）→ 仓反查（latestKeyFor：宽桶/主题戳原样带回 = 上次真渲的键）→ 产物直读 + coordinator.restore **直填 Ready 不排队不去抖** → 视口窗（11 条 ≈ preheatIndices 窗口）位图预解码（RichBitmapCache.await 同字节实例 ⇒ 卡片 peek 首帧即图）；取舍：只恢复已落仓块（新内容首渲不预付 WebView 账；html 一律 ③ 后全量落仓 ⇒ 均可恢复，2026-10-15）+ 代次护栏自愈（转屏/换肤/重生成 ⇒ 卡内 request 照常覆盖）+ 主题不比对（换肤罕见，退回旧行为）+ 竞速诚实账（装载→首组合 1-3 帧，赢 = 首帧即快照面、输 = 闪 <50ms 后换面）；开关全关 ⇒ 读一次偏好即退出
│   │       │   │               ├── RichShellProtocol.kt · A 壳数据通道协议编解码（§3.4/D9，kotlinx.serialization 纯 JVM）：请求 {kind:render, reqId, source, theme, themeVariables} / 回执三形态（shell-ready〔壳加载即报 D11〕· rendered{svg,width,height} · error）；坏 JSON → null 丢弃不炸；reqId = 回执配对键——作废/超时后迟到回执按未知 reqId 丢（引擎侧第二道闸）
│   │       │   │               ├── RichBridgeProtocol.kt · **T12 公用桥协议**（§3.6 二轮裁定：传输层/命令集分层——「随便谁都可以用」）：页面⇄宿主 reqId 配对 JSON 面（bridge-call / bridge-reply〔ok+result | code+error〕；与 A 壳协议同款先例）；错误码七档（malformed/unknown-command/bad-args/scope-unsupported/bridge-not-mounted/write-target-pinned/engine-rejected/internal）；**异步诚实项**——JSR `_` 函数族同步语义过进程边界不可保 ⇒ 面板按 reqId 配对 await；编解码永不抛
│   │       │   │               ├── RichBridgeDispatcher.kt · **T12 桥分发器**（公用白名单边界）：命令注册表（fun interface + 注册期快照无锁）+ dispatch（未注册 = unknown-command；RichBridgeException 按携带码折算；意外异常兜底 internal 不静默）；新命令面 = 再写一组命令类 registerInto，本层零改动
│   │       │   │               ├── RichBridgeMount.kt · **T12 桥 WebView 传输面**：`minechatBridge` 注入对象挂 WebMessageListener（非 addJavascriptInterface，D13 载体裁定）；origin 规则**构造注入**（宿主给 appassets 真源——A 壳监听同款先例；**真机实证修订**：about:blank 空源对象注入可达但消息永不投递 ⇒ B 面板页改走虚拟路径 + 真源门比 `*` 更紧；桥安全边界 = origin 真源门 + 白名单/作用域/钉楼层）；回执走 JavaScriptReplyProxy.postMessage 直达发消息帧（**JS 侧收信口 = `minechatBridge.onmessage` 回调〔event 形 .data〕——window "message" 事件不达**；页面已离场 = 记日志不炸）；挂载纪律 = attach 归 acquire〔先于 load ⇒ 脚本起来时注入对象已在；幂等〕、dismiss 即卸；主线程回调 → 宿主 scope 协程分发；**真机跑通三连绿（2026-10-10，含 compose.waitUntil 饿死投递坑的驱动纪律）**
│   │       │   │               ├── MermaidThemeVariables.kt · ColorScheme → mermaid themeVariables 映射（MR 参考权照搬不猜：33 键槽位对齐 MR buildMermaidHtml——primary/secondary/tertiary 三族 + node/cluster/actor/task/error 槽位；主题底 dark?dark:default；CSS hex #RRGGBBAA alpha 在尾；主题变更失效走 spec.themeStamp 代次，本映射只管值）
│   │       │   │               ├── MermaidShellEngine.kt · A 壳引擎（只管 mermaid）：宿主→壳 postWebMessage / 壳→宿主注入对象→WebMessageListener；webViewProvider 每取当前实例（崩溃重建自动重绑）；invalidate = 壳被顶/实例死 ⇒ 在飞转失败+下次重载；render 的 document ≠ null = error（mermaid 豁免定格通道——SVG 无交互状态）
│   │       │   │               ├── RichContentSnapshotStore.kt · 快照缓存仓（§3.7/D8/D12/D15，可再生派生缓存）：条目 = <keyHash>.svg|.png + 单一 index.json（键五元组+宽高比+时间戳+字节数）；键 = 五元组 SHA-256 前 16 hex（渲染器版本归构造参数——资产换代 ⇒ 全仓自动失效）；帽 = 条目 256 put 侧挤最老 / 总字节 64MB sweep 按 mtime 真值裁剪 + 删孤儿 + 索引残留自净；坏文件/坏索引当空（MineLog.w 不炸链）；写盘两段 temp + Files.move 原子替换（File.renameTo 在 Windows JVM 对已存在目标 false 的实证坑）；get/put 内派 IO（协调器主线程挂起等待）；**clear()**（T13：TRIM_MEMORY_COMPLETE 阶——数据文件全删 + 索引归零，D15 全可再生）；**remove(key)**（2026-10-11 刷新重截：数据文件 + 索引条目同删，旧帧不留垃圾）；**latestKeyFor(language, source)**（2026-10-14 装载期预恢复反查：语言+源码哈希全等取 timestampMs 最新条目——宽桶/主题戳随上次渲染原样带回 ⇒ 卡片重建 spec 必同 revision；键哈希自洽校验 = 旧渲染器版本条目自动不恢复，防陈旧快照上屏）
│   │       │   │               ├── CachedRichRenderEngine.kt · 缓存装饰引擎（「缓存在引擎侧先查，命中零 WebView」）：命中仓直回；未命中委托真引擎、成功按 Kind 落仓、失败不落仓；定格通道跳读不跳写——document ≠ null 必真渲，成功同键覆盖落仓
│   │       │   │               ├── RichContentHost.kt · 富内容进程宿主（Koin single，仅主线程）：全局唯一 WebView（惰性首建）+ 协调器（缓存装饰链）+ 快照仓 + 激活态 + 公用桥接线 + 内存压力阶梯（释放判据 = 激活不在席 + isIdle）+ requestActivation/dismiss（收层销毁实例 + drain）+ refresh/freezeActivation（刷新 = 标记+reload；定格 = 抓 DOM 成功即收层）+ 外部浏览器 FileProvider + vh 校准
│   │       │   │               ├── RichHtmlGuard.kt · B 类资源帽卫兵（D10：源码 ≤512KB UTF-8 + DOM 深度 ≤64〔迭代遍历防爆栈〕；**不预清洗**——只量不洗，坑点 #11；jsoup 解析失败不拦——HTML5 纠错容错归 WebView；超帽 = 明确错误 ⇒ Failed ⇒ 源码卡）
│   │       │   │               ├── RichHtmlDirectEngine.kt · B 类直载引擎（html，不预清洗）：帽卫兵→顶壳宣告→卡片域直载→Tailwind 就绪门→首帧稳定链→两遍排版（首遍一屏视口 = 宽×屏比，与激活层同比例；截高 = 一屏规则）→再光栅等待→视觉稳定门 v3→复量→软件画布截帧→PNG 编码；document = 定格实载文档（spec 只作缓存键原料）；invalidate = 在飞转失败
│   │       │   │               ├── RichViewportContract.kt · **视口契约唯一住处**（2026-10-11 建 · **2026-10-15 根因改判**）：**vh=0 病根因 = WebView wrap_content 布局模式致 Chromium 把排版视口高强制置 0**（视口单位按 layoutSize 解析、innerHeight 跟可见侧 ⇒ 两数分叉即签名；**布局级非设备级**，离屏快照路 measure(EXACTLY) 从来正常）+ 真机 A/B 证据表（LP `-2x-2`⇒vh=0 选项消失 / LP `-1x-1`⇒vh=764.667 正常；**触发面是 LP 不是 MeasureSpec**）+ ensureViewportMeta 供源补 meta + injectIntoHead + pinBodyHeightAtSource 供源钉像素高（含 resize 更新器；**降格为真·异常兜底**）+ CALIBRATE_VH_JS 每进程校准 + **REPAIR_VH_JS 判据改判 = 直接探 vh 通道**（旧「只看 body 高 h<24」是间接代理且根本不触发——vh=0 时 bodyH 仍 764 被钉高掩盖）+ VIEWPORT_CHANNEL_BATTERY_JS 隔离电池探针 + evalWebViewJs 挂起包装 + calibrateVhChannel（2026-10-11 自宿主迁入收口）+ **assertNotWrapContentHeight 布局模式绊线**（2026-10-15：LP.height=WRAP_CONTENT 即 `MineLog.e` 报警带归属 owner——已知唯一触发面且静默〔可见侧照常正常〕，工厂创建期 + 装载前各校一次，将来谁踩回来第一现场定罪，不必重走 A/B）+ TAG_VIEWPORT
│   │       │   │               ├── RichVisualGate.kt · **视觉稳定门 v3 = 分级渐进交付**（2026-10-11 自 RichHtmlDirectEngine.kt 拆出守 300 硬门）：gateStart = 门函数首行唯一计时锚 / **L1 可显示帧** = 前置链过后首张非纯色探针即 capture+encode 经 onIntermediate 中间发射（只上卡不落盘；非纯色≠完整性证明·知情边界）/ **L2 稳定帧** = changedRatio<τ_stable（0.02 **实验初值未验收**，窄侧失败安全：窄=推迟退化 cap、宽=瞬态定格）连续 2 探针 + 距 gateStart ≥ L2_FLOOR 1000ms（**观察下限≠资源加载完成保证**——L2 后到的字体/图片首轮不承诺捕获）/ 循环动画·漂移类永不发 L2（有界变化≠稳定）⇒ cap 4500ms 兜底 + tier=cap 标记不冒充稳定 / 超时出口空帧拒收 2×600ms 照旧（纯色合法页加等完照截=非永久拒绝）/ probeDiff = 通道绝对差和>ε(12) 像素占比 + meanDelta 只诊断不进判据 / 返回 Boolean = 最终仍纯色（L1 都没等到）⇒ 调用方拒收转 Failed 不落盘（2026-10-11 真机改判：照截分支三连发纯色毒帧——「旧文档/空文档」病实证）/ B门: 日志 diff 序列截 8 值供 τ 标定 TODO(debug)
│   │       │   │               ├── RichActivationSession.kt · 激活会话控制器：gen 代次验身一切迟到回调 + VisualState 就绪/6s 保罩/重试；acquire = 限域 B（在席即销毁换新）只换父不装载；awaitLayoutAndLoad 等两帧布局；refresh = 标记待重截 + reload；freeze() = 抓活页 DOM（克隆零副作用）帽检后暂存（顶掉同块刷新标记），true = 收层；drain：定格走 capture 同键覆盖、刷新走 remove+cancel+request（定格胜出）
│   │       │   │               ├── RichContentWebViewClient.kt · 共享 WebView 客户端（2026-10-11 自 RichContentHost.kt 拆出；2026-10-12 P0 加本地资产供米）：卡片虚拟路径内存直供（**P0：卡片页改住 cardassets 真源 ⇒ localStorage 可用 + 与壳域存储隔离**）/ **已知 CDN → APK 内资产映射**（Tailwind Play CDN·js-yaml·Font Awesome，经 RichContentAssetMap.assetPathOf，**源码零重写**、断网可用、覆盖 JS 动态注入）/ 卡片域·壳域→本地资产（**MIME 自决**，见 RichContentAssetMap.mimeOfAsset：不信 loader 的扩展名猜测）/ **未映射 http(s) 子资源一律空响应拦死**（D10 网络关；Google Fonts 等未本地化族照旧回落并留专门诊断，**不静默假装成功**）/ **同源页内导航放行**（AI 页内标签=锚点主帧导航，旧外链全拦死会把点击扔系统浏览器而虚拟路径外部打不开——真机实证）/ 外链主帧→系统浏览器 / onPageFinished 路由进 B 引擎首帧链 + **卡片/壳页 commit 路由进激活罩就绪链** / onReceivedError 主帧→pageError（激活罩保罩转 Failed）/ onRenderProcessGone→宿主销毁重建（D5）
│   │       │   │               ├── RichContentWebViewFactory.kt · 共享实例工厂（2026-10-11 自 RichContentHost.kt 拆出）：WebSettings 基线 = js 开·file/content 四关·LOAD_NO_CACHE·**DomStorage 开**（AI 交互页 localStorage 存状态，关=首次访问 SecurityError 初始化链死——真机实证）·缩放开 + 下载一律拒；**建实例即显式 `layoutParams = MATCH_PARENT×MATCH_PARENT`**（**2026-10-15 根治「激活层 vh=0 致选项列表塌 0」**：wrap_content 布局模式 ⇒ Chromium 强制零排版视口高 ⇒ vh/vmin=0；⚠ Compose 的 `Modifier.fillMaxSize()` 只给测量约束**不给子 View 的 LP**，故必须显式写）+ openHtmlInExternalBrowser（源码落 cache 临时文件→FileProvider content://→系统浏览器，失败不炸）
│   │       │   │               ├── RichContentWebViewWiring.kt · **共享 WebView 装配面**（2026-10-12 P0 自 RichContentHost.kt 拆出守 300 硬门）：双资产加载器（壳域 appassets + **卡片域 cardassets**，setDomain 自定义域）+ cardSource（@Volatile，装载前置源/收层置空）+ 实例创建（client 装配，外链外抛回调住宿主）——收口「域+源+client 组装」同变更原因状态，宿主只留生命周期与激活语义
│   │       │   │               ├── RichContentAssetMap.kt · **富内容本地资产映射**（2026-10-12 P0）：壳域/卡片域常量（**不同源** ⇒ 存储隔离）+ 卡片虚拟路径 + **CDN URL → APK 内资产前缀映射**（Tailwind Play CDN 任何路径归钉死版；js-yaml 只认 4.x 与大版本浮动形——**跨大版本不冒充**，3.x API 不同〔safeLoad vs load〕静默替换会让卡片无声坏掉；FontAwesome 4.7.0 CSS+字体）+ 已知未本地化族诊断（Google Fonts）+ Tailwind 就绪判据入口 + VENDOR_VERSION（进缓存键，换资产必换代）+ **`mimeOfAsset` 本地供给 MIME 自决**（2026-10-12 修：WebViewAssetLoader 按扩展名猜，其表**有 woff 无 woff2**〔ttf/otf/eot 同缺〕且设备无 content-types.properties ⇒ 兜底 `text/plain` ⇒ Chromium 拒收 `@font-face` ⇒ **Font Awesome 786 图标全退化成叉框**〔真机症状〕；改为按扩展名给真值、兜底 `application/octet-stream` **绝不为 text/plain**）
│   │       │   │               ├── TailwindReadyGate.kt · **Tailwind 编译就绪门**（2026-10-12 P0，GPT 边界 B）：Tailwind Play CDN 是**运行时 JIT**（MutationObserver 扫描 DOM 异步注入 style），readyState/双帧/像素稳定**均不能证明编译完成** ⇒ 早截无样式帧进缓存且编译前量高必错；判据三重收敛 = 编译产物就位（`--tw-` + preflight 特征）+ style 数量与文本长连续 3 轮不变 + fonts 状态；**超时 = TimedOut 按失败处理**（不落缓存、降级源码卡），绝不「没检测到当成功」；NotNeeded 仅源码确实未引 Tailwind 时返回
│   │       │   │               ├── RichFreezeCapture.kt · 定格键 DOM 摄取：FREEZE_CAPTURE_JS 克隆 documentElement → 摘兜底痕迹 + 摘全部 script（「恰好跑一遍」：产物已烙 DOM，重喂 script = 第二遍跑三赌）→ doctype 跟随 + outerHTML 序列化（活页零副作用）；captureLiveDocument 挂起摄取；decodeEvalJson 解 evaluateJavascript 的 JSON 编码回传（kotlinx.serialization）
│   │       │   │               ├── RichBitmapCapture.kt · 位图摄取与编码（2026-10-12 P0 自 RichHtmlDirectEngine.kt 拆出守 300 硬门，行为零变）：captureProbe（缩采样探针）/ capture（正式截帧）/ encodePng（IO 派发编码）——三函数同为像素摄取一件事；线程契约 D11 原样（draw 必主线程，编码走 IO）
│   │       │   │               └── RichContentActivationLayer.kt · 激活层（全屏 Dialog + 状态栏 inset，全局唯一活 WebView，挂 chat 根）：工厂 acquire 只换父、装载等布局落定；常驻 40dp 蒙版圆片——左上 Close 唯一退出 / 右上 [外部浏览器 仅 B][相机定格 仅 B（抓当前 DOM 重渲覆盖快照，成功即收层）][刷新 = 标记+reload]；手势返回 = goBack 否则吞；失败保护面 = 错误文案 + 重试圆片
│   │       │   ├── notify/          · 生成通知（完成通知 + 流式进行中的进度条）
│   │       │   │   ├── ChatGenerationNotifier.kt · 生成通知器（进程级单例）：双通道幂等：进度（固定 id 单条，仅生成中且非前台发）/ 完成（id 随 sid 变）；完成抑制 = 前台 && 在屏 && 会话选中（5s 宽限）；notifyFailure 失败通知（代替 Snackbar）；contentIntent 经 minechat://chat/<sid> 深链（⚠ 不点名 MainActivity——feature→app 红线）；发送闸门 = notificationsEnabled；全成员主线程约定
│   │       │   │   ├── AppForegroundTracker.kt · 进程前后台真值（internal，自带 ActivityLifecycleCallbacks、不引 lifecycle-process）：startedCount 计数（0→1 前台 / 1→0 后台）+ ⚠ 初始值以 ActivityManager.getMyMemoryState(IMPORTANCE_VISIBLE) 播种——本类懒单例可能在 onStart 后才创建，不播种会漏掉该次 start、真前台误发进度条
│   │       │   │   └── ChatNotificationWiring.kt · 聊天页 ↔ 通知唯一接线点（internal @Composable rememberChatNotificationGate(notifier)，ChatScreen 只加 2 行）：① DisposableEffect 维护 uiAttached（进入组合 = 在屏，完成抑制判据之一）② RequestPermission 申请 POST_NOTIFICATIONS，时机 = 首次点发送（API 33+ 且未授权才弹，不记「已问过」——两拒后系统静默自动拒）
│   │       │   ├── viewstate/       · 聊天页视图状态持久化口
│   │       │   │   └── ChatViewStateStore.kt · 视图状态持久化口（Koin 单例，宿主与抽屉 VM 共用）：chat_view_state SP = 权威源（非镜像）；两组键两种时机——抽屉 drawer_index/offset（开即写，去抖）/ 列表 last_session_id + 滚动位置（只记最后所在会话，⚠ 三键单次 edit 提交，两次 apply 中途崩溃 = 位置错配）；读全同步（调用点在首帧组合前）；contains 判存在（index=-1 合法值）；写用 apply()（热路径不阻塞）
│   │       │   ├── LruMap.kt · 有界 LRU map（internal）：LinkedHashMap(accessOrder=true) + removeEldestEntry（形态与 core:model 的 SynchronizedLruCache 同源，差别 = 本类刻意不加锁；不用 android.util.LruCache——纯 JVM 单测可跑，后者在 local test 是空壳 stub）；⚠ 仅主线程访问（无锁：加锁反而掩盖契约违反）；accessOrder=true ⇒ get 也算访问
│   │       │   ├── navigation/ChatRoute.kt · @Serializable NavKey：ChatRoute（启动路由）+ SubagentChatRoute(subagentId)〔子代理会话只读页，2026-10-22〕
│   │       │   ├── ChatSessionNavigator.kt · 通知点击深链的消费端（public，Koin 单例）：open(sessionId) = 会话不存在则静默忽略（返回 false），否则 selectSessionInAssistant(assistantId, sessionId) 原子写（归属与选中同次落盘）；SCHEME/HOST 常量 + sessionUri(sid) 工厂与通知端 contentIntent、app 壳 intent-filter 三处共用同一字面量；属业务规则 ⇒ 放 feature 不放 app
│   │       │   └── di/ChatModule.kt  · chatModule：ChatPromptAssembler / ChatDisplayScripts / ChatGenerationHost（⚠ 首帧即评估 ⇒ 六依赖必须 lazy { koin.get() }，+ consolidationScheduler 第七件同口径 lazy，2026-10-19 M1）/ AppForegroundTracker / ChatSessionNavigator / ChatViewStateStore（与抽屉共用）/ DisplaySkinSnapshotStore（工厂内顺带 installSlowScriptStore 装配慢名单 SP 仓）/ **RichContentHost（富内容进程宿主，T6：构造期零 WebView 零 IO 重活，首个任务才惰性建——开关关 ⇒ 完全惰性；T12 公用桥：命令集注册制扩展，当前空置）** / RichContentPreheat（富内容装载期预恢复，2026-10-14：构造零成本，首调在切会话装载点，开关全关读一次偏好即退出） / viewModel(ChatViewModel 门面) / viewModelOf(ChatDrawerViewModel) / viewModelOf(SessionMemoryViewModel) / viewModelOf(SubagentViewModel)〔T4 子代理会话 sheet〕 / viewModelOf(TodoViewModel)〔T2 任务清单进度卡〕
│   │       ├── assets/richcontent/ · 富内容 ③ 壳资产（WebViewAssetLoader 加载，D9）：壳域 appassets 自写页与离线包 + **`vendor/` 本地资产**（治「拦网后卡片依赖链断裂、内容全空」；溯源登记 feature/chat/NOTICE.md，Google Fonts 刻意不本地化）
│   │       │   ├── mermaid.min.js · mermaid 离线包（MR 同源拷贝 = 固定版本钉死，3,565,102 B，bundle 内标 11.16.0；拷贝即钉死语义——升级 = 换文件 + 缓存键 rendererVersion 联动）
│   │       │   ├── mermaid-shell.html · A 壳可信页（app 自写）：图源只走 postMessage 数据通道（废 MR escapeHtml 拼接）/ securityLevel strict（坑点 #13）/ 尺寸读 SVG 自身 width·height 属性（内在尺寸，与 WebView 布局解耦——后台渲染无布局）兜底 viewBox 兜底 rect / useMaxWidth:false / 加载即报 shell-ready
│   │       │   └── vendor/          · 本地资产（随包预置，共 584KB；经 RichContentAssetMap 由已知 CDN URL 映射供米 ⇒ 断网可用、源码零重写；VENDOR_VERSION 进缓存键，换资产必换代）
│   │       │       ├── tailwind-3.4.16.js · Tailwind Play CDN 钉死版（451,131 B；运行时 JIT，就绪判据见 TailwindReadyGate——readyState/双帧/像素稳定都不能证明编译完成）
│   │       │       ├── js-yaml-4.1.0.min.js · js-yaml 4.x（39,430 B；只认 4.x 与大版本浮动形，3.x API 不同〔safeLoad vs load〕不冒充）
│   │       │       ├── css/font-awesome-4.7.0.min.css · Font Awesome 4.7.0 样式（31,000 B；图标 786 个，字体族依赖下方 woff2）
│   │       │       └── fonts/fontawesome-webfont.woff2 · Font Awesome 字体（77,160 B；⚠ MIME 自决见 RichContentAssetMap.mimeOfAsset——WebViewAssetLoader 按扩展名猜的表有 woff 无 woff2，兜底 text/plain 会被 Chromium 拒收 ⇒ 图标全变叉框）
│   │       ├── res/drawable/ic_chat_notification.xml · 通知小图标（单色白 24×24 矢量——setSmallIcon 只认单色剪影，彩色/alpha 渐变会被系统涂成白块）；⚠ 放 feature 不放 app：drawable 在 app 则引用 com.mine.minechat.R，feature→app 属红线（ops.md §1.1，例外理由见文件头注释）
│   │       ├── res/values/strings.xml · 聊天文案（chat_* / drawer_* / chat_notify_*（通知七条：两条渠道名 + 进度标题·正文 + 完成标题·正文 + 失败标题）/ **chat_config_compress*（上下文压缩十一条：标题、值「触发 %1$d%% · 保留 %2$d%%」、关档「自动压缩已关闭」、目标 token label/hint、保留比例 label/hint、必填校验、越界校验、未配模型提示、「立即压缩」）** / **chat_config_subagent + chat_subagent_*（子代理块与 sheet 六条：标题/空态/过程回放标题/关闭，T4）** / **chat_todo_title（任务清单进度卡，T2）** / chat_shell_*（审批弹窗五条：标题/说明/仅放行此条/放行本会话/拒绝）/ chat_rich_*（富内容激活层五条：关闭大图/展开查看大图/快照概述/在外部浏览器打开/**刷新页面〔2026-10-11〕**，T6/T7）/ session_memory_status_*（记忆 sheet 状态四态 + D13 进度版）等）
│   │   ├── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│   │   │   └── java/com/mine/minechat/feature/chat/
│   │   │       ├── GenerationErrorTextTest.kt · 生成异常 → 文本映射单测（4 例）：网络族异常按类型映射中文提示（DNS/超时看门狗/连接拒绝/证书/IO 兜底）/ 业务异常文本透传 / 无 message 退类名 / InterruptedWithPersistedPartial 拆 cause + 注明已保留
│   │   │       ├── FinalPartsTest.kt          · 收尾归一单测（4 例）：全空·纯空白返回空列表（不再落「（空回复）」兜底）/ 正常正文原样保留 / 思考段未结束补结束时间 / 工具执行中态去除
│   │   │       ├── AppendToolImagesTest.kt   · 工具回媒体追加单测（2 例，2026-10-18 图片生成 D6）：带图按序追加 Image part 落工具行后 / 空列表零变化（普通工具结果现行为不动）
│   │   │       ├── LruMapTest.kt              · LRU 单测（4 例）：满容淘汰最久未用 / get 触碰刷新热度免于淘汰 / 重写已有键不增容量并刷新热度 / 容量 1 只留最近写入
│   │   │       ├── StreamFrameCoalescerTest.kt · 上屏合并窗口单测（5 例）：首 delta 不同步上屏 / 窗口内多 delta 只发一次且带最后份（不丢字）/ 发射后再来 delta 重新排程（非永久去重）/ clear 后不再回调且解除去重 / 不同 key 互不干扰。调度器 lambda 注入 + advance() 手动步进（不依赖真实时间、不引 coroutines-test）；合并改错的失效模式全是静默，逐条钉死
│   │   │       ├── message/SavedScrollRegistryTest.kt · 滚动位置寄存策略单测（6 例，纯 JVM 前提 = 磁盘口 lambda 注入）：构造期读上回位置入内存表 / 仅当前会话落盘且内存表全量 / 连写去抖只落最后一份 / 切走即取消在飞写 / 新聊空位不落盘但内存表留存 / 等价重写不重开去抖窗口；⚠ 去抖走真实时钟（注入 30ms、等待 5× 裕量）——策略类不值当引 coroutines-test，断言只判写没写
│   │   │       ├── message/DisplayRegexPartCacheTest.kt · 换肤逐 part 缓存单测 11 例：对拍等价（缓存路 ≡ transformParts 现算路，角色 × 深度 × part 类型 × 脚本形态 × 求值器在环——防静默旧皮）/ 命中证明（同输入二调同结果实例，现算必是新 copy）/ 流式前缀恒等尾现算 / 滚回冷重组结构相等命中 / 键失效（脚本指纹 · 宏指纹值 · 角色 · 深度窗口 · part 类型防撞键）/ 宏定格语义（同值新实例命中、改值重算）/ 空表短路原列表 / 无变化恒等条目 / LRU 逐出值等实例新
│   │   │       ├── message/DisplaySkinTest.kt · 异步换肤入口纯函数单测 8 例：空表变换同实例零 fresh / 冷缓存全未命中且保原实例（原文先上屏）/ 热缓存零未命中给皮肤实例 / 流式仅尾 part 未命中而前缀皮肤 / 续接判据（前缀同实例 + 尾纯追加 → 沿用 / 版本切换与内容改写 → 回落原文 / 长度或类型变化 → 不沿用）；调度与去抖不在此测（真机验收 + 编译门覆盖）
│   │   │       ├── message/DisplaySkinSnapshotStoreTest.kt · 快照磁盘仓单测 9 例：roundtrip（record → flush → 新仓 → promote → L2 命中）/ 全链路经柄记账（fresh → Entry → 落盘 → 提升）/ 原文指纹失配跳过（防新原文贴旧皮）/ 类型翻转与未知消息跳过 / 坏文件当空不炸 / 会话文件隔离 / 条目帽 256 挤最老 / 文件帽 sweep 保 16 新 / 去抖自动落盘
│   │   │       ├── message/DisplaySkinFlipProbe.kt · 换肤续接判据探针（2026-10-09 #33「一大块直接往下闪」，含断言 + 真素材）：复刻 rememberDisplaySkinnedParts 的五步帧序列，实证「判据若比『皮肤 vs 原文』，则皮肤改写内容体量时（真素材 183 → 8272 字）每个 delta 都回落原文 ⇒ 250ms 后贴回 = 整块爆缩」⇒ 定案**两端都必须是原文**（`DisplaySkin.sameSkinnedShape`）
│   │   │       ├── message/parts/MessageFoldTest.kt · 块装箱折叠策略单测（11 例，2026-10-17）：可折块 ≤3 不折 / 流式尾窗三块 / 完成态全收只保最终正文 / 超限链卡可进盒 / 粘性块永不进盒保序 / ≤3 零变化 / 稳定键链块取首步身份 / boxAt 插位等
│   │   │       ├── message/parts/ToolImagePairTest.kt · 工具回媒体配对单测（10 例，2026-10-18 r2「图收进工具行」）：分组层——运行中到达的图收进折叠盒不再独立成块 / 工具后连多图全收 / 用户消息图照旧独立成块〔存量行为不许动〕/ 裸图独立成块 / 图后正文各归其位；配对层——图配给紧随其前的工具 / 两工具各吞并自己的连续图 / 图不占折叠窗口步数 / 无主图兜底独立渲染不静默吞 / 无图工具零变化
│   │   │       ├── message/parts/ToolDiffTest.kt · 工具 diff 解析单测（10 例，2026-10-19 → design/功能/工具diff预览/方案.md）：edit 多行红前绿后 / 空 new_text 纯删除（徽章零值省略）/ write 全绿带覆盖标注 / delete 单行红 / move 红一行绿一行 / 超 50 行截断但徽章计数取截断前真值 / 单行超 500 字加省略号 / CRLF 归一 / 坏 JSON 与空参回退 null / 白名单外与缺参与非字符串原语回退 null
│   │   │       ├── composer/ContextRingSweepTest.kt · 上下文环角度单测 4 例（2026-10-22）：输入/输出按窗口百分比换算 / 合计超 100% 只夹角度（先保输入、输出吃剩余）/ 输入满格输出 0 / 窗口 0 与负 token 归零
│   │   │       └── message/parts/richtext/
│   │   │           ├── HtmlStyleTest.kt            · 样式子集单测（16 例）：白名单全解析 / 未知属性忽略 / font-weight 分档 / 颜色四形 + 具名色 / font-size 换算 / 暗色校正（黑字提亮保色相、亮字压暗）/ hasVisuals·blockSpanStyle / 块级 text-align / SpanStyle 映射 / 自身背景参与对比度 / 高亮笔浅底黑字深底白字（期望值 Color(Long) 字面量）
│   │   │           ├── MarkdownDetailsTest.kt      · details 拆解单测（4 例）：首个 summary=标题 / open 默认展开 / 第二个 summary 归折叠体 / 无 summary 标题 null 回退默认文案
│   │   │           ├── StreamingHalfTagTest.kt     · 流式半标签防闪烁单测（3 例）：尾部标签形碎片截断（<span style=… 半截/<details open/</span/<!--）/ 完整标签不截 / 合法尾文本不误伤（a < b·裸 <·<中文·空串）
│   │   │           ├── StreamingDetailsShapeProbe.kt · details 流式形态探针（无断言，2026-10-09 闪烁分析）：模拟逐 chunk 增长跑「半标签截断→GFM→jsoup」，打印块级 DOM 变迁日志——结论：典型 details 语料形态**单调增长、零回退**（内容不会进出折叠卡），排除「解析形状震荡致闪」假设（flavour 用裸 GFM，与线上差段落内 br 覆写，不改块级归属）
│   │   │           ├── LatexStreamingToleranceTest.kt · 公式引擎流式容错探针（5 例，huarangmeng/latex 换芯验证）：半截公式不抛 / 逐字符增量喂入喂满非空 / 分块增量与全量同构 / 非法命令不抛 / 真实语料冒烟（分式·矩阵·cases·中文 \text·上下标·根式·积分·希腊字母·可扩展箭头）
│   │   │           ├── HtmlContainerDispatchTest.kt · 未知标签兜底分派判定单测（3 例）：catsay 含 details 判含块级子元素 / div·p·ul 子元素判含块级 / 纯行内子元素（文本·b·span）不判定
│   │   │           ├── ParagraphImageSplitTest.kt   · 段落级 img 切分单测（4 例）：图后紧跟说明同段切两段（整图消失现场）/ 文字·图·文字切三段保序 / 纯文本单段与原节点一致 / 空 src 的 img 不切出留兜底
│   │   │           ├── MarkdownParseCacheTest.kt   · 解析缓存单测（5 例）：同键命中同实例 / latex 开关参与键两态不共槽 / 内容不同不命中 / parseMarkdownCached 命中直返不重解析 / LRU 满逐出最久未用（get 刷新新鲜度存活）
│   │   │           ├── MarkdownPreheatTest.kt     · 预热顺序纯函数单测（7 例）：空窗 / 无记忆位新者先行 / Bottom 哨兵 -1 与越界锚归入新者先行 / 中段锚点视口窗优先 / 锚近链尾与近链首收口 / 全量 size×anchor 扫描「每下标恰好一次」不变量
│   │   │           ├── DisplaySanitizeTest.kt      · 显示端清洗验收（17 例，真链路 = **线上真 flavour**（含段内 EOL→br 覆写）→ 字符串阶段摘 style → jsoup → 清洗）：九类形态（AI 原生 markdown / 原生结构标签 / 未知标签换行**成 br**〔#40：EOL→br 管线保正文换行〕/ details / 原生 style 提 CSS / 正则裸片段 / 正则整份 HTML 文档 / 纯文本 / 未闭合 title·style 吞正文必须保住 / 闭合 script 不漏源码）逐条断言保字 + CSS·JS 不当正文；另含「模板空白不放大且正文不丢（#40：DOM 保真相，渲染层折叠）」「代码块内空白原样保留」「6 万字巨型 style 后正文必须可见且不触发兜底」「兜底纯文本不留空壳行」「守恒兜底触发例」「拆片形态不崩溃且 br 原位原数（闪退回归 × br 永生）」
│   │   │           ├── HtmlWhitespaceSemanticsTest.kt · HTML 空白语义验收（8 例，全局 #40，接替 #39 纪元的 VerbatimRenderSemanticsTest）：①markdown 软换行成 br（正文换行不受折叠影响）②br 永生（原位原数）③纯空白 run 整段丢弃（span 混合 run 不误伤）④run 边缘 trim（换副本不动 DOM）⑤Paragraph 边缘 trim ⑥行内折算表（换行保真：\n=换行、2+ \n 封顶 1 空行、纯空格折 1）⑦——⑧未知行内标签边界穿透（裸 summary 形 + 嵌套链 + br 止步 + DOM 不动）；真链路 dom() = 线上真 flavour → 摘 style → jsoup
│   │   │           ├── ParagraphGapProbe.kt       · 空行取证探针（无断言；本地素材缺失即跳过）：用线上真 flavour 跑「GFM → 摘 style → jsoup → 清洗」，对合成用例 + 真机素材（原始响应 / 换肤产物）打印每个输入的 DOM 与**连续 `<br>` 段普查**（×N ⇒ 可见空行 N-1）并做定点标签序列 dump ⇒ 定位「源里 1 空行 ⇒ 屏上 2~3 空行」的两处成因
│   │   │           ├── ParagraphLedgerProbe.kt   · 账本取证探针（无断言，#33 问题三·二轮）：**清洗前**盘点每个换行资产段——类别（容器头 / 文本尾·块前 / 块间 / 块后·文本头 / 容器尾 / 行内）、存量（原始 \n + br 元素数）、GFM 幻影、按「源换行 = 屏上行」的预测保留量 + 流式前缀形态变迁 + 真机素材原串定点窗口 ⇒ 钉死吸附式重分配的全部常数（`build/tmp/paragraph_ledger.txt`）
│   │   │           ├── Round2SwallowProbe.kt       · 吞字取证探针（无断言；本地素材缺失即跳过）：真机原始响应体喂线上真链路（预设 JSON → StRegexMapper → DisplayRegexTransformer → 半标签截断 → GFM → jsoup），逐脚本归因「谁把 2738 字放大到 7 万余」+ 关键子串在最终 DOM 的落点与祖先链文本量 ⇒ 定位正文被吞进哪个元素
│   │   │           ├── MarkdownFenceProtectTest.kt · 围栏行保护单测（8 例）+ 裸围栏文档嗅探变体（3 例，类 HtmlDocumentSniffTest 同文件）：包裹闭合标签独占一行 ⇒ 补空行后围栏存活 / type 6 块标签同况 / 已在围栏内一律原样（含围栏字面量与空行）/ 未闭合 raw-text 内不动 / 无 HTML 块的紧邻围栏一字不改 / 空行已存在不重复补 / 波浪线围栏同样受保护且配对闭合 / 无围栏零改动快速返回；嗅探三类漏判（头前有注释或 BOM / doctype 后多空格或直接收尾 / 非文档头不误判）
│   │   │           ├── FenceProtectVariantProbe.kt · 围栏保护**变体扫描探针**（无断言，用户令「检测其他变体风险」）：枚举「包裹标签/裸文本 + 围栏」各种形态逐个走线上同款链路（protectFenceLines → GFM → jsoup），对比修复前/后判定围栏是否存活（存活口径 = 出现带 language-* 的 code 的 pre）；产出 8 项残余 → 2 项（皆人工构造变体）的收敛依据，输出 build/variants-out.txt
│   │   │           ├── StatusBlockReproProbe.kt    · 状态栏退化取证探针（无断言）：真机原样消息（`<maintext>` 包裹 + ```html 围栏）喂线上同款 flavour/parser（只绕开 android.util.Log），转储 AST 顶层 + jsoup 块级形态并对比三种变体 ⇒ 定位围栏被谁吞掉；输出 build/repro-out.txt
│   │   │           ├── richcontent/            · 富内容单测（richtext/richcontent 的镜像包）
│   │   │           │   ├── RichContentCoordinatorTest.kt · 协调器契约 16 例（虚拟时钟）：流式门去抖/幂等/代次护栏（在飞作废+取消丢迟到）/超时降级/异常不毒化/串行序 + restore 直填 5 例；推进纪律 = advanceTimeBy 终点排他 ⇒ 跨过（+slack）→ runCurrent → advanceUntilIdle；假引擎 render(spec, document) 双参记录
│   │   │           │   ├── RichDualEmissionTest.kt · 门 v3 双发射验收 5 例（真 Flow + 真 collector + 真 delay，接线同生产）：按序双达 [Ready(L1), Ready(L2)]/迟到订阅者收最终/同像素双写（raster 引用相等 ⇒ equals 合并不触发）/cancel 后迟到帧全弃/中间发射不落盘（L1 后仓空、最终落盘、失败零落盘）
│   │   │           │   ├── RichContentRouteTest.kt · 路由判定 9 例：语言归一（html/htm/大小写/空白 → html；mermaid 同；kotlin/svg/plaintext/空/html5/mermaidjs → null）/ A 门 mermaid 开走 Rich、关照旧 / B 门 richHtml 开走 Rich、关照旧（htmlEnabled 正文白名单不代管，坑点 #15）/ 两门错位不开 / 未知语言无视两门照旧
│   │   │           │   ├── RichShellProtocolTest.kt · A 壳协议编解码 6 例：请求编码四要素 + 无默认噪声 / 中文引号转义往返（不塞转义反斜杠）/ rendered 全字段 / error 与 shell-ready / 未知字段容忍（壳宿主不同步不炸）/ 坏 JSON 与空串 → null
│   │   │           │   ├── MermaidThemeVariablesTest.kt · 主题映射 4 例：33 键集与 MR 钉死对齐（缺/多键即脱钩）/ 槽位取色对齐（primary 族 + node 族 + error 族）/ CSS hex 形态（#RRGGBBAA alpha 在尾，镜像复算独立验）/ 主题名两态
│   │   │           │   ├── RichHtmlGuardTest.kt · B 类资源帽 5 例：常规放行 / 畸形文档不拦（HTML5 纠错归 WebView，坑点 #11）/ 体积帽（512KB）/ 深度帽（64 层）/ 宽而浅不误伤（迭代遍历防爆栈）
│   │   │           │   ├── ByteBudgetLruTest.kt · **字节预算 LRU 8 例**（纯 JVM 零 Android——本类刻意不碰 `android.util.LruCache`，后者在本地单测是空壳 stub 逐出行为测不了）：占用按字节累计而非条目数 / 超预算从最久未访问端逐出 / get 刷新新鲜度从而保活 / 单图超预算拒收但缓存继续可用 / 同键覆盖先扣旧值不虚增占用 / 预算下调立即逐出至新预算内 / 清空归零 / 预算必须为正
│   │   │           │   ├── RichContentAssetMapTest.kt · **本地资产映射 7 例**（2026-10-12 P0）：Tailwind 各路径/查询串归钉死版 / js-yaml 与 FA 命中 / **跨大版本不冒充**（3.x 与无版本形返 null——宁缺勿假）/ Google Fonts 归已知未本地化族且不映射 / **卡片域与壳域不同源**（存储隔离与桥白名单前提）/ Tailwind 就绪判据只在源码确实引用时触发
│   │   │           │   ├── TailwindReadyGateTest.kt · **就绪门三态 5 例**（2026-10-12 P0）：未引 Tailwind 免等且零探针 / 产物出现且连续收敛放行 / **始终未见编译产物 ⇒ TimedOut 按失败处理**（不当成功）/ 产物持续增长不收敛也判超时 / 探针空回执不误判就绪
│   │   │           │   ├── RichContentSnapshotStoreTest.kt · 快照仓 12 例（真临时目录 + runBlocking）：SVG/位图 roundtrip 跨实例 / 五元组逐分量失效 / 渲染器版本换代全仓失效 / 坏数据文件当空且回收条目 / 坏索引当空可重建 / 条目帽挤最老（数据文件同步删不留孤儿）/ 字节帽 sweep 挤最老（mtime 真值）/ sweep 删孤儿与索引残留自净 / latestKeyFor 反查 3 例（2026-10-14：最近条目键带回宽桶+主题戳可直接 get/未落仓或语言不符返 null/旧渲染器版本条目键哈希不自洽即不恢复）
│   │   │           │   ├── RichContentPolishTest.kt · 打磨件 4 例：宽度桶边界/同桶跨桶/上取整守恒 + isIdle 生命周期对账（当前时刻到期任务先 runCurrent）+ 仓 clear 再生回写
│   │   │           │   ├── RichBridgeTest.kt · **T12 桥协议/分发器 10 例**：调用解码（合法/缺 args/坏 JSON 五形态不抛）/ 回执编码字段齐 / 截断包 reqId 正则抠取 / 分发器白名单拒（unknown-command）/ 结果透传 / 桥异常按码折算 / 意外异常兜底 internal / 协议全链字符串闭环（模拟 mount 三步拼）
│   │   │           │   ├── RichFreezeCoordinatorTest.kt · 定格通道契约 5 例（虚拟时钟）：capture 跳 settle 直渲 + 同键覆盖换 payload 实例/渲染失败回滚旧快照/超时同样回滚/定格在飞被新代次顶掉迟到作废/渲期计非闲（内存门判据）；假引擎 freezeBehavior 可控 + gate 挂起
│   │   │           │   ├── RichSnapshotHeightTest.kt · 一屏规则表驱动 10 例：超一屏封顶/恰等/不足一屏按内容高收（白底一寸不留）/横屏屏比照算/一屏超单边帽按 4096/内容非正兜 1/屏比非正兜 1
│   │   │           │   ├── RichFreezeCaptureTest.kt · DOM 摄取 7 例：decodeEvalJson 解 JSON 编码回传（换行/引号/非 ASCII/unicode）/null 字面量与非串值归 null/坏 JSON 归 null/定格 JS 契约（IIFE·克隆路·剥 script·doctype）/与 Json 原语解码等价
│   │   │           │   └── CachedRichRenderEngineTest.kt · 缓存装饰定格通道 2 例（真临时目录 + runBlocking）：常规命中仓零委托/document ≠ null 跳读仍真渲 + 同键覆盖后常规通道命中即定格产物
│   │   │           ├── StreamingTagSwapProbe.kt    · 结构跳变探针（无断言；同上闸）：原始响应体逐 chunk 前缀重放打印块级形态变迁，并对结构跳变帧做逐脚本累积归因（take(k) 指出第几条脚本造成跳变）
│   │   │           └── HtmlPassthroughProbeTest.kt · 定性探针（无断言）：验证 intellij-markdown GFM 对原生 HTML 的原样透传（行内/块级/混合/裸 < 转义 + 用户实测片段全文 DOM 树 dump），报告落 build/html-probe.txt 与 build/html-probe-user-fragment.txt
│   │   ├── src/androidTest/          · 真机 Compose 渲染冒烟（JUnit4 AndroidJUnitRunner + createComposeRule；runner + androidTest 三件套在 build.gradle.kts 已配）
│   │   │   └── java/com/mine/minechat/feature/chat/message/
│   │   │       ├── parts/richtext/       · 富文本渲染测试（真机面：换行账本真渲染器验收）
│   │   │           ├── MarkdownGapLedgerRenderTest.kt · 换行账本·**真渲染器**验收（3 例，台账 #33 问题三·二轮）：MarkdownText 放进真 Compose 布局量各段**行盒倍数**与相邻段顶差（链路 = 线上 parseToArtifactCached → 清洗 → 吸附式重分配）——病灶段（青草味 2 行盒 / 门后 3 行盒 = 两头寄生 br 各付 1 空 / 放眼 1 / 块间零空隙）、ST 域 4 换行逐字 3 空、markdown 单空行恰 1 空；此测试钉住模型与真渲染器一致
│   │   │           └── richcontent/      · 富内容真机端到端（A 壳/B 类直载/崩溃恢复/全流程/内存阶梯/P0 验收）
│   │   │               ├── MermaidShellEndToEndTest.kt · A 壳**真机端到端**（台账 T4「SVG 回传端到端」）：主线程建 WebView + asset-loader 装配 → 壳加载 → postMessage 请求 → SVG+尺寸回执 → 产物断言（含 `<svg` + 宽高比有限正 + 矢量档）；断言刻意弱（版式数值随版本漂移，钉数值 = 钉资产版本）；60s 超时含 3.4MB JS 首解析；真机操作法见 方案 §6。**整队卫生（2026-10-10 真机实证）**：裸 WebView 补 `onRenderProcessGone→true` + 测毕 destroy——Chromium 契约「渲染进程亡时关联 WebView 有没处理的 ⇒ 故意崩 App」，泄漏实例与自杀载荷共享渲染进程 = 整队中断元凶
│   │   │               ├── RichHtmlDirectEngineEndToEndTest.kt · B 类**真机端到端**（台账 T7）：协调器 request（html）→ 分派引擎 → 帽卫兵 → 直载 → 首帧稳定 → 截帧 → Raster Ready；断言两层 = 格式层（PNG magic + 宽高比有限正）+ **像素层**（采样格点必有着色——专防「软件画布空截帧」复发）；缓存命中路径由二跑覆盖（⚠ 诊断期吃过缓存幽灵——首版空产物被 T5 仓缓存致后续修复全被跳过，实证记 方案 §6）；**网络字体回落专项**（坑点 #6：外链拦空响应 ⇒ 回落系统字不空白不挂死）；**载荷纪律**：两载荷带 script（html 一律 ③ 后仅存取证义；历史 T11 钉脏链语义已废）
│   │   │               ├── RichContentSpikeTest.kt · 富内容 **M1 真机 spike**（台账 T8，方案 §5.20）：延迟冷/温实测（冷 418ms / 温 150ms / 激活挂载 335ms——口径记类 KDoc）+ 崩溃恢复初探（外杀路线在生产真机不可行 = T8b 换自杀载荷）+ 流式三卡增长两拍 → 落定齐 Ready（settle 去抖实证：增长期零入队）
│   │   │               ├── RichContentCrashRecoveryTest.kt · 渲染进程**崩溃恢复真机实测**（台账 T8b，方案 §5.20「崩溃恢复」）：**自杀载荷**（B 页 JS 三连：ArrayBuffer 爆 + JS 堆数组爆 + DOM 节点爆）撑爆渲染进程 ⇒ Chromium 走 RenderProcessGone（生产真机 shell 无权杀隔离 uid 子进程，T8 实证 kill=Operation not permitted ⇒ 换自杀路径）；阶段一 Failed-快（invalidate 即刻 ≪ 15s 截止）= 崩溃落地实证，阶段二正常页经重建实例 Ready；真机 8ea2cba8 实跑：Phase1 Failed@9.0s landed=true → Phase2 Ready，渲染子进程 pid 消亡/重生时间线旁证
│   │   │               ├── RichContentFullFlowTest.kt · 富内容**全流程真机验收**（台账 T6「全流程测试」）：真宿主装配（ChatScreen 同款两 Local）→ 快照卡组合 → settle → 引擎（缓存装饰→A 壳）→ Ready 快照面（coil-svg + 展开钮）→ 点击展开 → 激活层（顶栏语言名+关闭）→ 关闭归还（层退出、快照卡仍在——列表层零依赖激活层存活 D5）；断言走字符串资源；60s 兜底（T4 实测整链 2.4s）
│   │   │               ├── RichContentHtmlRouteTest.kt · **html 路由语义真机测试**（2026-10-15 重写：原「净档零 WebView / M2 验收线」断言随 ② 净档废除作废）：html 不论净脏一律 ③——净/脏两源各一例，断言 Ready 产物 = Raster 快照且 WebView 实例已建（惰性首任务语义照旧）；驱动 = compose waitUntil（府上 T6/T8 同款）
│   │   │               ├── RichContentP0AcceptanceTest.kt · **P0 验收真机测试**（2026-10-12，用户九条基准的机器可判部分）：本地资产随包存在 / **断网下本地资产供米使卡片脚本跑通**（原 bug = jsyaml ReferenceError 中断 DOMContentLoaded）/ 卡片域内 Tailwind 编译生效 + **localStorage 可用**（原 about:blank 抛 SecurityError）+ origin 为卡片域 / **桥隔离回归**（卡片域**仍可**调公用桥；真隔离点 = origin 白名单，见 RichContentAssetMap KDoc）
│   │   │               └── RichContentTrimReleaseTest.kt · **T13 内存阶梯真机专项**（2026-10-10 闭账）：脏 html 建实例 → onTrimMemory(RUNNING_CRITICAL) → 断言**真销毁**（isWebViewCreated 翻 false——防「只改字段不销毁」）→ 异内容下一渲染经惰性重建 Ready（D5 零语义损失）；附带实证 15 档不清快照仓（同内容重渲 = 命中零 WebView——仓清理归 COMPLETE 档）；直调宿主阶梯本体，壳转发链不在范围（装配编译门盖住）
│   │   │       └── MessageChainSmokeTest.kt · 消息链冒烟 4 例：用户气泡正文 / 助手全链（思考+工具+正文+Token，走通 MessageBubble→renderengine）/ ToolStep / ReasoningStep 完成态。覆盖判据：只测单 part 数据类能驱动的组件，整页装配件不测（伪造 UiState 贵一个量级，靠编译门 + 手测）；⚠ 全用完成态 part——运行态计时循环与 infinite_transition 会把 waitForIdle 永挂；文本经字符串资源取；标签只钉存在
│   │   └── src/debug/             · debug-only 装配（不进 release 合并产物）
│   │       ├── AndroidManifest.xml · 快滑取证 Activity 声明（T8b；无 intent-filter 仅显式启动，exported 供 am start）
│   │       └── java/.../richtext/richcontent/
│   │           └── RichContentScrollDebugActivity.kt · **快滑取证 Activity**（T8b）：真组件（真宿主/协调器/快照卡 + 激活层）装配「100 图 + 25 长文」确定性合成会话（源稳定 ⇒ 首跑暖仓、后续启动全缓存命中 = §5.20 老会话回看口径）；**预热显式 request 全量**（LazyColumn 懒组合只渲可见卡——不预热则 100 块永不齐渲，实证坑）+ 宽度对齐卡内实测（同 revision ⇒ 滚入即缓存命中）；全 Ready 打 SCROLL_DEBUG_READY 标记 → 驱动侧 adb 甩滑 + dumpsys gfxinfo framestats（真机 8ea2cba8：P95=12.5ms/janky 1.1%@60Hz）
│   ├── settings/                   · 设置（个性化）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── AndroidManifest.xml     · 模块清单（空壳）
│   │   ├── src/main/
│   │       ├── java/com/mine/minechat/feature/settings/
│   │       │   ├── SettingsUiState.kt · 设置状态：colorMode + themeId/dynamicColor/customThemes + fontGroupId + 偏好开关面（含 mermaid/richHtml 富内容两门，T8）
│   │       │   ├── SettingsViewModel.kt · 设置 VM：读 themeSettings/effectSettings/preferenceSettings/fontSettings + 各 set（含 onRichHtmlToggle 富内容 B 门）+ 自定义主题保存/删除
│   │       │   ├── SettingsScreen.kt · 设置主页内容（home 的「设置」页签，由 app 壳经 HomeScreen(settingsSlot) 注入）：钉死顶栏（component/SettingsTabTopBar）+ 滚动列首用户头（component/SettingsUserHeader）+ 五大分区分组气泡（服务配置在 component/SettingsServiceGroup，通用/功能/数据/调试四气泡在 component/SettingsGroups）；不套 SettingsPage 骨架、不铺底色（底色归页签容器）；2026-10-19 ③起底栏悬浮盖板——本页内容全出血铺到屏底从栏底滚过，收 bottomOverlayInset（app 壳经接缝传入的悬浮栏总高）垫滚动末端内衬；15 子页各自套 SettingsPage 骨架
│   │       │   ├── SettingsPreferencesScreen.kt · 偏好设置首页：四入口（外观/聊天/通用/调试）融合成一个气泡 → 各自子页
│   │       │   ├── Preference{Visual,Chat,General,Debug}Screen.kt · 偏好·外观/聊天/通用/调试四子页（聊天页 = 内容渲染五门〔Markdown/公式/正文 HTML/图表 Mermaid/代码块 HTML——后两门 = 富内容 A/B 门，正文 vs 代码块文案区分坑点 #15〕+ 消息展示六项 + 聊天行为三开关，三分区气泡在 component/PreferenceChatGroups.kt，聊天行为三项仅落盘未接线；通用页 = 启动逻辑单气泡〔已接启动恢复链〕；调试页 = 网络「记录 HTTP 响应体」单气泡〔仅落盘未接线〕；外观页三分区气泡在 component/PreferenceVisualGroups.kt，本页只留接线 + 字号/字重滚轮弹窗）
│   │       │   ├── SettingsThemeConfigScreen.kt · 主题配置页壳：VM 注入 + SettingsPage 骨架分发 + 创建模式弹窗与删除确认宿主 + 动态颜色提示；两块区块 UI 在 component/ThemePresetSection.kt（预设主题网格）与 component/CustomThemeSection.kt（区块头「新建」行 + 自定义主题列表 + 四象限色块圆）；区块空态 = 公共 EmptyStateHint（in-flow 档）
│   │       │   ├── SettingsFontConfigScreen.kt · 字体配置页：预设字体网格 + 自定义字体列表（选中/编辑/删除/新建）；主体只留骨架，FontPresetSection/CustomFontHeaderRow/CustomFontList 为私有子件，区块空态 = 公共 EmptyStateHint（in-flow 档，私有 CenteredEmptyHint 已铲）
│   │       │   ├── SettingsFontCreateScreen.kt · 创建/编辑字体页：名称 + 预览 + 英文/中文字体槽（添加按钮选文件）+ 保存；两槽同构选文件 launcher 归一 rememberFontCopyLauncher（ManagedActivityResultLauncher<String, Uri?>）
│   │       │   ├── FontFileStore.kt · 字体文件复制到私有目录 helper（filesDir/fonts，返回绝对路径）
│   │       │   ├── SettingsThemeCreateScreen.kt · 创建/编辑主题页：按色数模式渲染 1/2/3 种子圈 + 取色器 + 右上角[调色板(仅一色)=配色风格 · 齿轮=配色方案(规范+对比度)] + 实时预览；保存时一次性烘焙明暗两套色板冻结持久化；草稿色板 rememberDraftScheme、顶栏动作 ThemeCreateTopBarActions、种子圈+取色器 SeedColorPickerSection
│   │       │   ├── component/      · 设置页私有子组件
│   │       │   │   ├── SlideSelectChip.kt · 滑动胶囊泛型基座（拖拽/震动/吸附/缩放行为单一出处，颜色模式/助手头像/侧边栏模式三只共用）
│   │       │   │   ├── ColorModeChip.kt   · 颜色模式芯片（SlideSelectChip 三档薄壳：浅色/跟随系统/深色）
│   │       │   │   ├── AssistantHeaderChip.kt · 助手头像显示二选一芯片（SlideSelectChip 两档薄壳：助手/模型）
│   │       │   │   ├── SidebarModeChip.kt · 侧边栏模式二选一芯片（SlideSelectChip 两档薄壳：覆盖/挤压）
│   │       │   │   ├── ColorModeIcon.kt   · 颜色模式图标

│   │       │   │   ├── SettingsServiceGroup.kt · 「服务配置」气泡：助手/提供商/预设/世界书/正则表达式五入口（无状态只发回调）
│   │       │   │   ├── SettingsGroups.kt · 设置主页四分区气泡合集（通用=颜色模式+偏好 / 功能配置=本地工具+MCP+知识库+记忆+工作环境 / 应用数据=数据详情+导入和导出〔左侧图标与知识库同款 Settings_Knowledge〕/ 功能调试 + colorModeSupportingText）
│   │       │   │   ├── SettingsTabTopBar.kt · 设置主页钉死顶栏（56dp titleLarge 纯标题无返回箭头；surfaceContainerLow 底色盖状态栏，先 background 再 statusBarsPadding）
│   │       │   │   ├── SettingsUserHeader.kt · 设置页顶部用户头：裸行，左 52dp AvatarCircle 右名称 titleMedium（显式 onSurface：宿主链无 Surface），整行 clickable 进资料页；数据自取 SettingsRepository.userProfile（DataStore 流，首帧值走 userProfileSnapshot() 同步镜像快照而非默认值）；只有头像挂 UserProfileSharedKeys 整元素配对飞行（桥 = app 壳 SharedTransitionBridge，作用域缺失回退）
│   │       │   │   ├── PresetThemeButton.kt · 预设主题按钮
│   │       │   │   ├── PresetFontButton.kt  · 预设字体按钮（选中角标 = 私有 PresetFontCheckBadge）
│   │       │   │   ├── ThemeCreateModeDialog.kt · 新建主题弹窗（一色/两色/三色分段选中 + 确定，与新建提供商弹窗共用 SegmentedChoiceRow）
│   │       │   │   ├── ThemeCreateWidgets.kt · 创建主题页小件：六槽预览 + 种子色圈行
│   │       │   │   ├── ThemeSchemeSettings.kt · 右上角齿轮→「配色方案」弹窗（规范段(一/二色) + 对比度五档 -1~+1，点选即生效不关闭）
│   │       │   │   ├── ThemeVariantSelector.kt · 调色板按钮(仅一色，齿轮左侧)→「配色风格」弹窗（MCU 九种 Variant 纵向高亮列表，点选即关）
│   │       │   │   ├── ThemeColorPickerPanel.kt · 种子色取色面板（2D 饱和度×亮度 + 色相滑条 + HSL 手输）：面板只持共享 HSL 状态 + updateColor 唯一写口，三块 UI 内聚为私有子件 SaturationLightnessPicker/HueSliderBar/HslCodeField
│   │       │   │   ├── PreferenceVisualGroups.kt · 偏好·外观页三分区气泡（VisualThemeGroup/VisualFontGroup/VisualEffectGroup internal + ValuePill 值胶囊 + fontGroupDisplayName/fontWeightLabelRes；字体组整组仅落盘未接线）
│   │       │   │   ├── PreferenceChatGroups.kt · 偏好·聊天页三分区气泡（ChatRenderGroup 渲染五门 / ChatDisplayGroup 展示六项〔助手头像 = AssistantHeaderChip 二选一〕/ ChatBehaviorGroup 行为三开关 internal；行为三项仅落盘未接线）
│   │       │   │   ├── ThemePresetSection.kt · 主题配置页预设主题区块（小标题 + 圆角容器内的预设按钮网格；@Preview）
│   │       │   │   ├── CustomThemeSection.kt · 主题配置页自定义主题区块（区块头「新建」行 + 主题列表 + 四象限色块圆；4 个色块尺寸私有 val；@Preview）
│   │       │   │   └── PreferencePlaceholder.kt · 偏好占位（SettingsPage/SettingsLayout 已上提 designsystem）
│   │       │   ├── navigation/SettingsRoute.kt · 设置家族子页路由：SettingsPreferences/Preference×4（Visual/Chat/General/Debug）/SettingsThemeConfig/SettingsFontConfig（data object）+ SettingsThemeCreateRoute(themeId?, colorMode)/SettingsFontCreateRoute(fontGroupId?)
│   │       │   └── di/SettingsModule.kt · settingsModule：viewModelOf(SettingsViewModel)
│   │       └── res/values/strings.xml · 设置文案（settings_*：颜色模式/偏好分组（外观·聊天·通用·调试）+ 子标题（主题/字体/动效/内容渲染/消息展示/聊天行为/启动/网络）/自定义主题/desc 等；内容渲染五门 = settings_item_{markdown,latex,mermaid,html,rich_html}
│   │   └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│   │       └── java/com/mine/minechat/feature/settings/
│   │           └── SettingsViewModelTest.kt · 自定义主题/字体组 CRUD 单测 7 例（仓库 fake，fake 落库联动刷新流）：同 id 原位替换 vs 新 id 追加并自动选中 / 删非选中不动选中指针 / 删当前选中回退 DEFAULT_THEME_ID·DEFAULT_FONT_GROUP_ID——24 个单项 setter 纯转发不测（2026-10-20 分流判定）——html「正文 HTML」+ rich_html「代码块 HTML 渲染」文案区分坑点 #15）
│   ├── provider/                   · 提供商
│   │   ├── build.gradle.kts        · [构建配置·不展开]（额外依赖 reorderable 拖拽排序）
│   │   ├── AndroidManifest.xml     · 模块清单（空壳）
│   │   ├── src/main/
│   │       ├── java/com/mine/minechat/feature/provider/
│   │       │   ├── ProviderUiState.kt · 提供商列表状态（Provider 列表 + 新建弹窗表单 + 删除确认弹窗——三点弹层触发）
│   │       │   ├── ProviderViewModel.kt · 提供商列表 VM（读 ProviderRepository + onMove 排序 + 三点弹层删除确认弹窗 + 新建弹窗按所选格式赋唯一一份默认地址/路径（**格式创建即定型**，2026-10-20）；启用切换已收编至详情页配置 TAB）
│   │       │   ├── ProviderScreen.kt · 提供商列表页薄壳（VM 注入 + 收集 uiState；骨架见 component/ProviderListContent）
│   │       │   ├── ProviderDetailUiState.kt · 提供商详情状态（格式/名称/APIKey + savedName 已存名快照（顶栏标题绑此，保存成功才回写；2026-10-22 不再画 logo）+ **单份**地址&路径 + enabled + 归属模型 + 自动获取目录 + 保存校验错误标 + testing 连接测试中）
│   │       │   ├── ProviderDetailViewModel.kt · 提供商详情 VM（load 回填单份 + 格式**只读**无切换入口 + 保存校验非空·通过即回写 savedName 快照 + 增删改模型 + 启用即时落库；进模型页自动拉取走缓存，onRefreshModels 传 forceRefresh=true 打真网络；**连接测试** 2026-10-22 = 未保存草稿配置 + 第一个 CHAT 模型发最小请求〔ping/maxTokens=16/15s 超时〕，保存与测试回执走 events 单流给 Snackbar）
│   │       │   ├── ProviderDetailScreen.kt · 提供商详情页薄壳（VM 注入 + 页签态 tab/弹层态 showPicker·showAdd + Snackbar 回执；切页签清焦点；切到「模型」自动重拉远端目录；保存/测试/获取/添加四动作接底部两圆）
│   │       │   ├── component/      · 提供商私有子组件（列表骨架/详情页骨架/配置/模型 + 弹窗）
│   │       │   │   ├── ProviderListContent.kt · 列表页无状态骨架（SettingsPage 骨架 contentScrollable=false——列表体自持 LazyColumn fillMaxSize，页边距/底距归骨架；右上新建 / 公共 EntityCard 纵列表 + 整卡长按拖拽排序（reorderable + 拖拽缩放 0.95）+ 行尾三点弹层入口 / 三点动作弹层·新建·公共 ConfirmDeleteDialog 挂载；副标题=格式名·已禁用文字表达，禁用不整卡着色）；主件只留菜单目标态，拖拽机器整台下沉 ProviderReorderableList
│   │       │   │   ├── ProviderDetailContent.kt · 详情页无状态骨架（2026-10-22 底栏改版）：套公共 SettingsTabsPage（折叠顶栏纯文字标题 = savedName + 悬浮药丸两页 配置/模型，**瞬切无横滑**）+ 底部 `[圆 · 药丸 · 圆]` 两动作圆（公共 SegmentTabAction）；配置页圆 = 测连接/保存、模型页圆 = 获取模型/手动添加；键盘沉降与 imePadding 由骨架统一消费
│   │       │   │   ├── ProviderDialogs.kt · 弹窗：新建=类型三分段 SegmentedChoiceRow（**唯一一次格式选择**）+ 定型提示文案 `provider_format_fixed_hint` + 名称输入走公共 EditorTextField；三点动作弹层 ProviderActionSheet=公共 EntityActionSheet 薄委托（仅删除，关弹层后进公共 ConfirmDeleteDialog）；providerTypeName 类型显示名与配置页只读行/列表副标题共用
│   │       │   │   ├── ProviderConfigContent.kt · 提供商配置内容（**首行 API 格式只读行** ProviderFormatRow——创建即定型、无切换入口；四输入框走公共 EditorTextField：名称/APIKey/API 地址/路径，地址·路径带 isError+supportingText 错误态；启用开关=路径下方私有 PlainToggleRow 裸行无气泡即时落库，Switch 配色走公共 editorSwitchColors；保存入口 = 详情页底部右圆（2026-10-22；顶栏文字保存已撤）；连接三字段内聚 ProviderConnectionFields）
│   │       │   │   ├── ProviderModelsContent.kt · 归属模型内容（2026-10-22 撤底部悬浮工具泡；主件只留弹层挂载：单列模型行卡列表〔每行卡尾部「设置」= 编辑入口，与整卡点击同路〕；挑选器/新建弹层由详情页底部圆经上提的 showPicker/showAdd 状态驱动；卡片长按 = 删除确认，挑选器**取消勾选**卸载走静默路径；列表底部避让 = segmentTabClearance）
│   │       │   │   ├── ModelFormSheet.kt   · 模型表单弹层（模型 ID/显示名走公共 EditorTextField，编辑时 ID readOnly 锁定；CHAT 条件四件 = ChatModelSelectors：上下文窗口（纯数字键盘·只收数字·空串=0=未手填〔占位显示默认 262000〕）/输入模态/输出模态/能力）
│   │       │   │   └── ModelPickerSheet.kt · 模型挑选弹层（单列模型行卡列表，点行卡**抬手即切换挂载**〔M3 标准点击 + 涟漪〕；同行连点窗口 300ms 把第二击并入上一次意图、目标态按「设为该态」幂等执行；搜索框无 label 裸框穿公共皮肤 editorFieldColors+12dp 圆角）；主件只留查询态+全选判定+弹层骨架，搜索框/全选行/结果列表（含过滤）各自私有子件
│   │       │   ├── navigation/ProviderRoute.kt · ProviderRoute（data object）+ ProviderDetailRoute(providerId)
│   │       │   └── di/ProviderModule.kt · providerModule：viewModelOf(ProviderViewModel, ProviderDetailViewModel)
│   │       └── res/values/strings.xml · 提供商文案 + 模型表单/挑选器（provider_*（含 已禁用/启用提供商 / 模型卡长按删除的确认标题·正文）/ model_* / settings_back 等）
│   │   └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│   │       └── java/com/mine/minechat/feature/provider/
│   │           ├── ProviderViewModelTest.kt · 列表 VM 单测 6 例：拖拽排序纯内存换位（拖拽中回流被掩蔽、finish 才单次落库、未拖零写）/ 新建校验（空白拦截、trim、按格式回填默认地址路径、UUID id）/ 删除确认弹窗态机
│   │           └── ProviderDetailViewModelTest.kt · 详情 VM 单测 10 例：load 回填与未命中默认 / 三重保存守卫与标红 / savedName 快照 / 单行清洗 / enabled 草稿隔离即时落库 / 远端拉取静默失败 / 模型增删戳 providerId 并重拉（fake 复刻「id 空 = 新挂载铸 UUID」契约）/ **连接测试用未保存草稿 + 第一个 CHAT 模型（跳过 IMAGE）** / **无 CHAT 模型不发请求**
│   ├── assistant/                  · 助手
│       ├── build.gradle.kts        · [构建配置·不展开]
│       ├── AndroidManifest.xml     · 模块清单（空壳）
│       ├── src/main/
│           ├── java/com/mine/minechat/feature/assistant/
│           │   ├── AssistantUiState.kt · 助手列表状态（AssistantListItem，含模型名）
│           │   ├── AssistantViewModel.kt · 助手列表 VM（combine 助手 + 模型 → 解析模型名；导卡建助手/删助手 = 委托 core:domain AssistantCardImport/AssistantDeletion 级联用例〔模型 id 本机解析传入〕；导出 = 聚合助手+私有书+私有正则经 CharacterCardWriter 出 V2 JSON，两段式 pendingExportJson 暂存）
│           │   ├── AssistantScreen.kt · 助手列表页（右上 + 新建/导角色卡即建，点按进详情；头像/名字挂共享元素 key 飞详情页；导入/导出成败均走底部 AppSnackbar 提示条，失败 = Error 红条）；SettingsPage 骨架（snackbarHost 槽 + contentScrollable 随列表空否），空态 = 公共 EmptyStateHint 双轴居中；AssistantScreenContent 只留弹层目标态，菜单弹层/删除确认私有子件
│           │   ├── AssistantListDialogs.kt · 列表页弹层两件：三点操作弹层（公共 EntityActionSheet 薄委托：复制/导出（角色卡 V2 JSON）/删除，默认助手只显复制，首字/图像头像头）+ 新建弹窗（名称直建 + 角色卡 PNG/JSON 导入按钮行）；删除确认 = 公共 ConfirmDeleteDialog（AssistantScreen 挂载）
│           │   ├── CardImportLauncher.kt · 角色卡导入选文件 launcher（GetContent 选 PNG/JSON → 查显示名 → 读字节 → CharacterCardJsonParser 解析；成功回 onParsed、失败回 onFailed 交提示条）
│           │   ├── AssistantDetailUiState.kt · 助手详情中枢状态（id + 实时 assistant 镜像）
│           │   ├── AssistantDetailViewModel.kt · 助手详情中枢 VM（ensure id 落库 + 实时镜像；新建即落库「新助手」）
│           │   ├── AssistantDetailScreen.kt · 助手详情中枢页（头像+名字+基础设定[助手设定/模型配置/Tavern 绑定]+提示工程[系统提示/角色卡/助手级世界书/助手级正则]，无保存按钮；条目 primary 前置图标）；AssistantDetailContent 只留共享元素 Modifier 解析 + SettingsPage 骨架，头部 DetailHeader、三 CardGroup 分 BasicSettingsGroup/FeatureConfigGroup/PromptEngineeringGroup
│           │   ├── AssistantEditViewModel.kt · 助手子页编辑 VM（子页共用：任意 setter 内容有变即落库，**相等早退**——越界/同值编辑零副作用〔2026-10-21 修复〕；含角色卡字段 setter + 整卡导入（AssistantCardMapper.overlay，本机配置保留） + 思考配置 onThinking* 九方法**全部按协议分型**（模板改/重置、档位名·值改、档位增删(仅剩 1 档拒删)、档位重置、档位选(同值早退防滑条刷库)——每个 setter 首参 ProviderType，内部 updateThinking 只动那一份且**等于协议默认即摘键**〔存量助手自动跟随默认演进；无条件写回会把默认冻结进库〕）+ providers 只读流（思考页/模型配置页解析协议用）+ 压缩三 setter（onCompressModelSelect/TriggerPercentChange/KeepPercentChange）；取值口径在 core:domain TaskModelResolver）
│           │   ├── AssistantModelConfigScreen.kt · 模型配置子页（聊天模型+压缩模型(空=压缩整体不可用)/温度/Top-p/思考/流式输出/触发比例(首档「关闭」=0)+保留比例）；主件只留 collect/load + ConfigSheet 一枚可空枚举弹层态（⚠ 多 boolean 会爆 60 行门）；压缩模型经 TaskModelResolver 取，胶囊名与压缩两行可用性判据**同源解析**；弹层可选清单 = chatModels（chatSelectable 只留 CHAT），名字解析/压缩窗口判据仍吃全量 models；**思考值胶囊 = 当前协议那一份的档名**（providerTypeOf(a.modelId, models, providers) → thinking.forTypeOrDefault(...).selectedLabel()，与思考子页默认停靠页签、请求侧注入口径三处同源）；分区/弹层宿主在 component/
│           │   ├── AssistantModelConfigSheets.kt · 弹层宿主分三件：AssistantModelConfigSheets 只分发 + ModelPickerSheets（聊天/压缩两枚；各接 onDeselect = 写空串〔未配置〕并关弹层）+ ParamWheelSheets（四滚轮；取值域与档位见 component/AssistantCompressParts.kt）；show = open == ConfigSheet.X，确认即写库 + onClose；压缩模型走 TaskModelResolver
│           │   ├── AssistantThinkingScreen.kt · 思考子页薄壳（**SettingsTabsPage 三页签 OpenAI/Gemini/Claude**，每页四分区竖排：请求体模板/档位映射/当前档位滑条/请求体片段预览 + 生效协议提示条〔当前模型走本协议 → 本页配置会随请求发送；否则提示「当前模型走 X，本页暂不生效」；未绑模型提示无法判定〕；每页只编自己那份 `thinking[type]`（缺配置回退协议默认），复用 AssistantEditViewModel 即时落库，新增档位默认名「档位N」由 UI 取资源格式化；主体拆 ThinkingContent/ThinkingTabBody 守 60 行闸；⚠ 页签内容区**必须** `verticalScroll` + `padding(bottom = segmentTabClearance)`——骨架是悬浮覆盖型页签条，漏了底距末项永久压在条下够不着〔Gemini 五档曾因此只露到第 4 档〕）
│           │   ├── AssistantSettingsScreen.kt · 助手设定子页（头像实图+背景图行点按弹居中挑选弹窗、长按弹移除确认，背景不透明度滑条走 designsystem HollowThumbSlider 空心环皮肤）；主件只留 collect/load + 相册 launcher + 两弹窗态，六分区件在 component/AssistantBackgroundSections.kt、WideCapsule 在 component/WideCapsule.kt
│           │   ├── AssistantSystemPromptScreen.kt · 系统提示词子页（简单路线：SettingsPage 骨架 contentScrollable=false——imePadding/页边距归骨架，单一 CursorFollowTextField 3~10 行生长 + 框内滚光标跟随；单滚动系统不变量——滚动全在框内）
│           │   ├── AssistantPromptScreen.kt · 角色卡子页（名称/描述/开场白 + 备选开场白与更多角色字段展开条目同气泡组 + 三子页入口）；主件只留 collect/load + 展开态 + 四分区调用（分区件在 component/AssistantPromptSections.kt），CardField 用 component/CardField.kt
│           │   ├── AssistantAltGreetingsScreen.kt · 备选开场白子页（每条一卡，输入框 = CursorFollowTextField 公共多行框 3~8 行 + 删除确认；添加入口 = 顶栏右上「+」+ 空态 = EmptyStateHint 双轴居中（空列表不塞占位卡）；删除确认弹窗私有子件 GreetingDeleteDialog）
│           │   ├── AssistantCardSubPages.kt · 角色卡三子页：扩展字段（昵称/群聊开场白）/系统指令（Main Prompt 覆盖/后置指令）/附加信息（版本/作者/来源/备注/标签）；CardField 用 component/CardField.kt
│           │   ├── BackgroundPicker.kt · 背景图选择居中弹窗（横排「照片/链接」两键，URL 走二级输入弹窗——公共 TextInputDialog 薄委托；预览/移除已移——移除改设置页行长按）
│           │   ├── AssistantTavernBindingViewModel.kt · Tavern 绑定 VM（1:1:1 语义：presetId 直写 / referencedWorldBookIds·referencedRegexScriptIds 单元素列表换绑，清除=空；候选三流只列全局库）
│           │   ├── AssistantTavernBindingScreen.kt · Tavern 绑定子页（三大气泡选择器 ①预设 ②世界书 ③正则，宽胶囊样式对齐背景图气泡；点选弹窗暂选+「确定」提交换绑，长按已绑气泡行弹 ConfirmDeleteDialog 解绑，VM 即时 upsert 无保存按钮）；BindingKind 枚举与两弹窗宿主在 component/TavernBindingDialogs.kt，主件只留 collect/派生绑定/invoke
│           │   ├── TavernBindingDialog.kt · 绑定候选居中弹窗（AlertDialog + TavernBindingOption；候选行 = 公共 EntityOptionRow，点行暂选〔行尾圆圈随选标记、不提交〕，右下「确定」提交/左下「取消」丢弃，限高滚动，空库提示且「确定」禁用）
│           │   ├── ImageStore.kt · 相册选图复制到私有目录 helper（背景图/头像共用）
│           │   ├── component/      · feature 级子组件（思考子页分区 + 助手各子页分区/弹层 + 跨页共用字段件；无状态回调上抛）
│           │   │   ├── ThinkingSections.kt · 分区外壳三件（标题行 primary+右侧动作钮 / surfaceBright 圆角卡片 / 标题+卡片竖排）+ ①请求体模板分区（CursorFollowTextField 等宽 13sp + editorFieldColors + 占位符提示）+ ④预览分区（只读等宽替换结果，无复制钮）
│           │   │   ├── ThinkingLevelList.kt · ② 档位映射分区（档位行：序号+名/值 BasicTextField 紧凑框+删除按钮；选中行 primaryContainer 高亮；点按/聚焦=选中；仅剩 1 档删除被拒+抖动警示；全宽添加按钮）；ThinkingLevelRow 只留 Surface/Row 骨架，序号标签/双输入框/删除按钮分 LevelIndexLabel/LevelFields/LevelDeleteButton；整件 LevelField 在 component/LevelField.kt
│           │   │   ├── ThinkingSlider.kt · ③当前档位分区（薄壳）：分区标题 + ThinkingSectionCard 包 designsystem 公共 ThinkingLevelSlider（滑条本体已上提，与聊天配置弹窗同源一致）
│           │   │   ├── LevelField.kt · 档位行紧凑输入框（BasicTextField+小圆角底框，聚焦描边 primary + bringIntoView 滚入视野；装饰盒分出 LevelFieldDecoration；internal 供 ThinkingLevelList 跨文件共用，聚焦描边宽用其 internal LevelSelectedBorderWidth，四专属尺寸文件顶 private val）
│           │   │   ├── CardField.kt · 角色卡字段卡片（标题+输入框：多行走 CursorFollowTextField min~max 行增高、框内滚动光标跟随 / 单行走 OutlinedTextField，两分支共 14dp 圆角+Preview；internal 供角色卡页+三子页共用）
│           │   │   ├── AssistantPromptSections.kt · 角色卡页四分区（无状态回调上抛）：PromptBasicFields（名/描/开场白三字段卡）+ PromptBubbleFieldsGroup（备选开场白入口+可展开条目，展开态上提主件 rememberSaveable）+ PromptAdvancedFields（性格/背景/对话示例展开内容）+ PromptMoreSettingsGroup（扩展字段/系统指令/附加信息三入口）+ ArrowTrailing 入口箭头 + CardEntryIconSize
│           │   │   ├── WideCapsule.kt · 宽胶囊（单行文字，null 显占位次色+Preview；internal 供助手设定背景图与 Tavern 绑定气泡共用）
│           │   │   ├── AssistantBackgroundSections.kt · 助手设定页六件（无状态回调上抛）：SettingsAvatarHeader（头像共享元素飞行+相册挑回调）/BackgroundGradientGroup（渐变开关）/BackgroundPickGroup（背景图宽胶囊行，仅已设背景长按移除）/BackgroundPreviewImage（全貌预览）/BackgroundOpacityGroup（HollowThumbSlider 不透明度）/SettingsBackgroundDialogs（两弹窗）
│           │   │   ├── AssistantModelConfigParts.kt · 模型配置页部件：ModelSettingSection（两模型行）+ ParamSettingSection（温度/Top-p/思考/流式输出四行，尾接 compressItems 追加压缩两行同 CardGroup）+ ParamWheelSheet（参数滚轮宿主）+ ChatModelCapsule/ParamValuePill（internal）+ paramLabel 等纯函数四件
│           │   │   ├── AssistantModelPickerSheet.kt · 聊天/压缩模型选择弹层宿主：ModelSelectSheet 的薄宿主 + **长按取消选择的确认弹窗**（confirmingDeselect 态住本件 ⇒ 弹层不关、确认框盖其上，用户可改用「取消」缩回）；文案属本 feature 故弹窗不进 designsystem
│           │   │   ├── AssistantCompressParts.kt · 上下文压缩三件：CompressSetting（triggerPercent/keepPercent/windowTokens/modelReady 四字段载体；两个「不可用」条件是**并列**的——未配压缩模型 / 聊天模型行不存在〔未手填按默认 262000〕）+ CardGroupScope.compressItems（触发比例/保留比例两行，两行 desc 都把百分比经 CompressionPlanner.rulerTokens 换算成实际 token；⚠ 非 @Composable：CardGroup content 是普通 lambda，内调 @Composable 不编译）+ 档位与换算纯函数八件（triggerPercentDisplay〔0 显「自动压缩已关闭」〕/ triggerPercentEntries·Index·Value / keepPercentEntries·Index·Value / tokenAmountText〔整数算术，不引 Locale ⇒ 不冒「38,4k」〕）+ ChoiceWheelSheet（滚轮宿主）；⚠ compressTargetTokens 只在聊天页压缩弹窗
│           │   │   └── TavernBindingDialogs.kt · Tavern 绑定页两弹窗宿主：BindingKind 枚举（internal）+ TavernBindingPickerDialogs（三种挑选器按 kind 分发，选项由调用方派生表达式预建）+ TavernBindingClearDialog（长按解绑确认）
│           │   ├── navigation/AssistantRoute.kt · 12 条路由：AssistantRoute + AssistantDetailRoute(assistantId?) + ModelConfig/Settings/TavernBinding/SystemPrompt/Prompt/Thinking 六子页 + AltGreetings/CardExtensions/CardSystem/CardMeta 四角色卡子页；共享元素 key 两枚 assistantAvatar/NameSharedKey（两端配对）
│           │   └── di/AssistantModule.kt · assistantModule：AssistantCardImport/AssistantDeletion 两 single（core:domain 级联用例装配）+ viewModelOf(AssistantViewModel, AssistantDetailViewModel, AssistantEditViewModel, AssistantTavernBindingViewModel)
│           └── res/values/strings.xml · 助手文案（assistant_*，含思考子页 assistant_thinking_* + 上下文压缩压缩模型/触发比例/保留比例/聊天模型未配置或已删除 四条可读提示 + 模型弹层长按取消选择三条 assistant_model_deselect*）
│       └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│           └── java/com/mine/minechat/feature/assistant/
│               ├── AssistantViewModelTest.kt · 列表 VM 单测 4 例（真 AssistantCardImport/AssistantDeletion 用例 + fake 仓库，ChatSelection 用 fake SelectionStore/SessionRepository 垫底）：模型名映射回退（悬空 id 回裸值、空显示名回 wireId）/ isDefault 仅默认助手 / onCreate·onCreateFromCard 模型回填 / onExport 命名
│               ├── AssistantDetailViewModelTest.kt · 详情 VM 单测 4 例：load(null) 恰建一条「新助手」（首模型回填）/ 二调幂等 / 既有 id 零 upsert 且镜像随子页回写 / 空模型库回退 ""
│               ├── AssistantEditViewModelListFieldsTest.kt · 编辑 VM 列表字段单测 4 例：cardTags 分词去空 / groupOnlyGreetings 按行滤空 / 备用开场白增改删与越界守卫（相等早退：内容不变零落库）
│               └── AssistantEditViewModelThinkingTest.kt · 编辑 VM 思考配置单测 3 例（300 行硬门按主题拆册）：模板改写与 Reset 摘键 / 删档指针三态修正（删头·删尾·独档零落库）/ onThinkingSelect 双向越界钳位——同值/单档被拒/钳回默认且键本缺 → 相等早退零落库（2026-10-21 修复，KDoc「同值早退避免重复落库」自此名实相符）
│   ├── datadetails/                · 数据详情
│       ├── build.gradle.kts        · [构建配置·不展开]
│       ├── AndroidManifest.xml     · 模块清单（空壳）
│       ├── src/main/
│           ├── java/com/mine/minechat/feature/datadetails/
│           │   ├── DataDetailsUiState.kt · 数据详情状态（loading + StorageStats）+ formatBytes 字节格式化
│           │   ├── DataDetailsViewModel.kt · 主页 VM（进入页面时一次性 computeStats）
│           │   ├── DataDetailsScreen.kt · 主页面（圆环图·环心总占用 + 文字/图片/文件/各助手四气泡）：主件只留 SettingsPage 骨架+加载门，加载指示/圆环图段/四行统计组拆三私有子件
│           │   ├── AssistantUsageViewModel.kt · 子页 VM（computeStats 取 assistantUsages）
│           │   ├── AssistantUsageScreen.kt · 每助手占用子页（头像 + 名称 + 占用）
│           │   ├── component/StorageDonutChart.kt · 通用圆环图（stroke 环+环心文字+入场展开动画，全零画灰空环；留缝几何方案 A〔2026-10-10 用户选定〕：单非零段 = 无缝闭合整圆（Butt 帽首尾同点）、多段 = 15° 端点角距 + 全圆帽〔圆帽凸出 ≈ 半环厚 6.4°/端，角距 <13° 即互咬；15° 剩 ≈3.5dp 真缝〕；**角度预算制**：小段先抬到 15° 保底跨度再全环归一 360（大段按比例让角）、豆子按归一后 span 判退化并居中于预算段、邻段从豆沿缩让——极端占比（如 0.07%）下豆与邻帽真缝不灭；绘制段下沉 DrawScope 私有扩展 drawEmptyRing/drawDonutSegments，环心文字分出 DonutCenterText；几何推演与四组对比 → design/demo/donut.html；@Preview 五枚〔三段/空环/单段/圆点/极端悬殊〕）
│           │   ├── navigation/DataDetailsRoute.kt · DataDetailsRoute + AssistantUsageRoute（data object）
│           │   └── di/DataDetailsModule.kt · dataDetailsModule：viewModelOf(DataDetailsViewModel, AssistantUsageViewModel)
│           ├── res/values/strings.xml · 数据详情文案（datadetails_*）
│   ├── tools/                       · Tools 功能模块（本地工具 + MCP，namespace com.mine.minechat.feature.tools）
│       ├── build.gradle.kts        · [构建配置·不展开]（依赖 core:model/domain/designsystem + core:tools）
│       ├── AndroidManifest.xml     · 模块清单（空壳）
│       ├── src/main/
│           ├── java/com/mine/minechat/feature/tools/
│           │   ├── AssistantLocalToolsViewModel.kt · 助手本地工具 VM（load + onToggleTool + 知识库绑定：knowledgeBases 流 + onBindKnowledgeClick/onKnowledgeBaseSelect 软引用换绑（""=解绑）即时 upsert；+ 工作环境绑定同款：workEnvs 流 + onBindWorkEnvClick/onWorkEnvSelect 写 assistant.workenvId；+ 生图绑定同款 2026-10-18：modelRepo 第四参 + imageModels 流〔只列 ModelType.IMAGE〕+ onBindImageModelClick/onImageModelSelect 写 assistant.imageModelId；由 AssistantLocalToolsScreen 用）
│           │   ├── AssistantMcpToolsViewModel.kt · 助手 MCP VM（load + onToggleServer + connectionStates/toolCounts/refresh 供条目展示；由 AssistantMcpToolsScreen 用）
│           │   ├── AssistantLocalToolsScreen.kt · 助手·本地工具开关页（纯开关页无页签：SettingsPage +「搜索」分区萌娘百科/Hanime1 两 Switch CardGroup（写 assistant.localTools）+「知识」分区（「RAG 搜索」开关 +「绑定知识库」行→单选弹窗，写 assistant.knowledgeBaseId）+「工作环境」分区（component/WorkEnvToolsSection：「文件工具」开关 +「绑定工作环境」行→单选弹窗，写 assistant.workenvId）+「生图」分区（component/ImageToolsSection：「图片生成」开关 +「绑定生图模型」行→单选弹窗 ImageModelBindDialog，写 assistant.imageModelId，条目=模型名·服务商名，2026-10-18）+「记忆」分区（component/MemoryToolsSection：「记忆」组开关，写 localTools，2026-10-19 M1）+「Agent」分区（**三开关（2026-10-22 用户拍板合并）：派发子代理 agent / 任务清单 todo / 定时唤醒 schedule**，写 localTools），即时 upsert 无保存按钮）；聊天「工具」弹窗与助手详情入口直达——弹窗本身就是页签
│           │   ├── AssistantMcpToolsScreen.kt · 助手·MCP 开关页（纯开关页无页签：SettingsPage + 启用 server 级勾选，写 assistant.enabledMcpTools，条目展示对齐管理页：两态图标 +「格式 · N个工具」；contentScrollable 随勾选面空否，无启用 server = 公共 EmptyStateHint 双轴居中（先于 assistant 空判短路）；load+refresh 双 LaunchedEffect，VM 原样复用）
│           │   ├── LocalToolsScreen.kt · 本地工具列表页（**六路分区**：「搜索」= 萌娘百科 + Hanime1（排除 knowledge/workenv/image/memory/agent/todo/schedule 七组）/「知识」= RAG 搜索（KNOWLEDGE_TOOL_ID 分流）/「工作环境」= workenv_*（WORKENV_TOOL_ID）/「生图」= generate_image（IMAGE_TOOL_ID）/「记忆」= memory_*（MEMORY_TOOL_ID，2026-10-19 M1）/「**Agent**」= 子代理 agent_run + 任务清单 todo_write + 定时唤醒 schedule_*（AGENT/TODO/SCHEDULE 三组同区三行，2026-10-22 用户拍板合并）；每分区 = ToolSetGroup 一个 CardGroup 气泡（首行上圆角、末行下圆角、中间行方角，行 = EntityIcon 首字符头像 + 名称 + 副标题 + 三点占位，点行进详情，空组不渲染）；toolSetDisplayName = 组 id→中文名 internal 共用（列表 + 详情两页），toolSetSubtitle = 组 id→一行简介（私有））
│           │   ├── LocalToolsDetailScreen.kt · 本地工具集详情页（标题按 groupId 映射；「工具」分区：左上角工具名 + 可编辑「给模型的描述」，CursorFollowTextField 3~6 行；有工具级配置的组（现仅 Hanime1）右上角设置按钮 → HanimeSettingsRoute）
│           │   ├── LocalToolsDetailViewModel.kt · 工具集详情 VM（load(groupId) 载入 → 防抖写覆盖描述）
│           │   ├── HanimeSettingsScreen.kt · Hanime1 工具设置页（Cookie 配置：CardGroup + 说明文 + CursorFollowTextField 3~8 行，防抖落盘即时生效；后续该组工具级配置往本页加）
│           │   ├── HanimeSettingsViewModel.kt · Hanime1 设置 VM（cookie StateFlow + 防抖 500ms 写 ToolSettingsRepository）
│           │   ├── LocalToolsViewModel.kt · 本地工具 VM（ToolCatalog.all() 按 group 聚合出工具集列表）
│           │   ├── McpServersScreen.kt · MCP 服务器列表页（公共 EntityCard 一级列表 + 行尾三点弹层〔公共 EntityActionSheet·仅删除〕→ ConfirmDeleteDialog 删除确认；行首两态图标走 component/McpStatusIcon〔实心=启用且已连〕；副标题：启用且已连=「格式 · N个工具」/未启用=「格式 · 已禁用」/其余只格式；空态 = 公共 EmptyStateHint 双轴居中〔contentScrollable 恒 false〕；添加弹窗拆至 component/McpServerEditorDialog）
│           │   ├── McpServersViewModel.kt · MCP 服务器 VM（servers + connectionStates 流，parallel check + upsert/toggleServer/delete + toolCounts 同步读缓存计数）
│           │   ├── McpServerDetailScreen.kt · MCP 服务器编辑页壳（顶栏〔MCP 图标+名+右上「保存」TextButton 仅配置 tab 显示〕+ 底部「配置/工具」两 tab 导航；页签状态切换 when(tab)（无 HorizontalPager，Pager 手势仲裁会抢多行框内垂直滚）；imePadding 只挂配置 tab（工具页零输入框不吃键盘压缩）；删除走列表页三点弹层，本页无删除入口）
│           │   ├── McpServerDetailUiState.kt · 编辑页状态（serverId/name/transport/url/headersJson/enabled）
│           │   ├── McpServerDetailViewModel.kt · 编辑页 VM（load 回填 + refreshTools 发现 + onSave + 防抖写描述覆盖 + onLongTaskChange 拨动即落盘 + onEnabledChange 拨动即落库〔从库取已存形态回写开关不掺草稿；启用即重连探测、禁用即清工具〕；onDelete 候命——删除入口在列表页）
│           │   ├── component/      · tools 私有子组件（MCP 列表页弹窗 + 编辑页两 tab + 两态图标 + 知识库/工作环境绑定弹窗与工作环境分区）
│           │   │   ├── McpServerEditorDialog.kt · 服务器新建/编辑弹窗（传输二选 SSE/HTTP + 名称/URL/启用；编辑态可带删除按钮；草稿四态留主件，AlertDialog 三内容块分出 McpEditorFields/McpEditorConfirmButton/McpEditorDismissButtons）
│           │   │   ├── McpStatusIcon.kt · MCP 两态图标（实心=已连/描边=未连；管理页 + 助手勾选页共用，两次法则自 McpServersScreen 抽出）
│           │   │   ├── McpServerConfigContent.kt · 配置页（传输二选+名称/地址/请求头+启用〔拨动即落库〕+长时任务〔即时落盘〕；保存入口在顶栏右上、删除在列表页三点弹层 + McpServerConfigForm + 两开关行共用 McpSwitchRow/McpLongTaskRow；名/址/头三文本框下沉 McpServerTextFields）
│           │   │   ├── McpServerToolsContent.kt · 工具页（按连接状态提示 + 工具卡 + 可编辑「给模型的描述」，CursorFollowTextField 3~6 行）
│           │   │   ├── KnowledgeBindDialog.kt · 助手绑定知识库弹窗（单选列表：首项「不绑定」="" 软引用解绑 + 每库一项；候选行 = 公共 EntityOptionRow；选中即换绑落库收弹窗）
│           │   │   ├── WorkEnvBindDialog.kt · 助手绑定工作环境弹窗（照 KnowledgeBindDialog 逐形复刻：首项「不绑定」="" 解绑 + 每区一项；选中即换绑落库收弹窗）
│           │   │   ├── WorkEnvToolsSection.kt · 助手本地工具页「工作环境」分区（照 KnowledgeToolsContent 逐形复刻：「文件工具」组开关 ⇄ localTools +「绑定工作环境」行显已绑区名/不绑定，Chevron 尾标）
│           │   │   ├── ImageModelBindDialog.kt · 助手绑定生图模型弹窗（照 WorkEnvBindDialog 逐形复刻：首项「不绑定」="" 解绑 + 每个 IMAGE 模型一项「模型名 · 服务商名」；候选行 = 公共 EntityOptionRow；选中即换绑落库收弹窗；空列表提示先去模型页添加——远端目录含 image 的自动分类）
│           │   │   ├── ImageToolsSection.kt · 助手本地工具页「生图」分区（2026-10-18：「图片生成」组开关 ⇄ localTools +「绑定生图模型」行显已绑模型名·服务商名/不绑定，Chevron 尾标）
│           │   │   └── MemoryToolsSection.kt · 助手本地工具页「记忆」分区（2026-10-19 M1：「记忆」组开关 ⇄ localTools 单行无绑定行——记忆无软引用要绑；照 ImageToolsSection 骨架）
│           │   │   └── AgentToolsSection.kt · 助手本地工具页「子代理」分区（D14：「派发子代理」组开关 ⇄ localTools 单行无绑定行——子代理模型 = 会话当前模型运行时自解析）
│           │   ├── navigation/ToolsRoute.kt · LocalToolsRoute/LocalToolsDetailRoute(groupId)/HanimeSettingsRoute/McpServersRoute/McpServerDetailRoute(serverId) + AssistantLocalToolsRoute/AssistantMcpToolsRoute(assistantId) 助手两纯开关页
│           │   └── di/ToolsModule.kt · toolsModule：viewModelOf(八个 Tool ViewModel)
│           └── res/values/strings.xml · tools 文案（tools_local_*（分区名 + 组名 + 组副标题，含记忆组 + 子代理组 + **任务清单组（T2）**）/ tools_assistant_*（知识 + 工作环境 + 生图 + 记忆 + 子代理 + **任务清单**六组，含空列表提示）/ tools_mcp_* / settings_back）
│       └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│           └── java/com/mine/minechat/feature/tools/
│               ├── LocalToolsViewModelTest.kt · 本地工具列表单测 4 例（VM 无 viewModelScope 免 setMain）：LOCAL 源过滤 / 组聚合 id==group / 同组聚合 / 空目录
│               ├── LocalToolsDetailViewModelTest.kt · 工具描述覆盖单测 5 例（虚拟时钟 300ms 防抖）：load 过滤 / overrides 回填 / 299ms 未落 / 连改只落末值 / 间隔已满落两笔
│               ├── McpServersViewModelTest.kt · MCP 服务器列表单测 3 例（WhileSubscribed 订阅 helper）：幽灵 id 零落库 / toggle 仅翻 enabled 全字段原样 / upsert 三连 + refresh 只试连启用项
│               ├── McpServerDetailViewModelTest.kt · MCP 服务器详情单测 6 例（虚拟时钟）：onSave 空白名守卫 + 六字段一致（command/args 落默认空）/ url 单行清洗 / refreshTools 三态（Connected/Failed/禁用→Idle）/ onEnabledChange 库内形态草稿隔离 + 禁用清 tools / load longTask 成员判定 / onDelete 三连
│               ├── AssistantMcpToolsViewModelTest.kt · 助手 MCP 勾选单测 4 例（WhileSubscribed）：load 前 no-op / 开启写入 + upsert / 已含 distinct / 关闭移除
│               ├── AssistantLocalToolsViewModelTest.kt · 助手本地工具绑定单测 5 例：开关加去重移除不变均 upsert / 三软绑定（""=解绑）/ imageModels 只留 IMAGE / load 前守卫
│               └── HanimeSettingsViewModelTest.kt · Cookie 防抖单测 3 例（虚拟时钟 500ms）：回填 / 499ms 未落 / 连改只落末值
│   ├── netcapture/                  · 网络抓包调试（namespace com.mine.minechat.feature.netcapture）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（额外依赖 activity-compose：SAF 导出）
│   │   ├── AndroidManifest.xml     · 模块清单（空壳）
│   │   └── src/main/
│   │       ├── java/com/mine/minechat/feature/netcapture/
│   │       │   ├── NetworkCaptureViewModel.kt · 抓包页 VM（NetworkLogRepository.entries 流 + onClearClick 清空）
│   │       │   ├── NetworkCaptureScreen.kt · 抓包页（SettingsPage 骨架 + 右上清空 + 请求气泡 forEach 列表 + 点气泡弹详情）
│   │       │   ├── NetcaptureDimens.kt · feature 级共享尺寸（JSON 树缩进步长/箭头尺寸/节点行内边距，JsonTree + JsonLeafNodes 跨文件共用）
│   │       │   ├── component/      · 抓包页私有子组件
│   │       │   │   ├── JsonTree.kt · JSON 折叠树（递归 Composable：箭头展开收起 + depth 缩进 + 收起计数摘要 + 字符串全文弹层；rememberJsonElement 含 200KB 体积防护，解析失败回退纯文本）
│   │       │   │   ├── JsonLeafNodes.kt · JSON 树叶子节点与类型着色（key=primary / 字符串=green7 下划线可点 / 布尔=orange7 / 数字=blue7 / null=outline，色档随明暗主题）
│   │       │   │   ├── NetworkLogCard.kt · 请求气泡卡（方法+时间/URL 等宽两行/状态码+耗时/错误行；方法+时间行与状态码+耗时行为两私有子件，timeFormat 留主件传下）
│   │       │   │   ├── NetworkLogDetailSheet.kt · 详情底部弹层（右上角导出请求体 + 概览/请求头/请求体三 tab；请求体 JSON 折叠树、非 JSON/超体积回退纯文本；头部 tab 含请求头+响应头分区；本期无响应体；sheet 内自持 AppSnackbarHost〔独立窗口层，屏幕级 host 会被盖住〕；三页签内容与行级子件在 component/NetworkLogDetailTabs.kt，本件只留外壳：ModalBottomSheet + 导出行 + 页签条 + pager）
│   │       │   │   ├── NetworkLogDetailTabs.kt · 请求详情三页签内容（概览 / 请求头+响应头 / 请求体）+ 行级排版子件（SheetEmptyHint/DetailSection/HeaderItem）+ 7 个私有尺寸；@Preview
│   │       │   │   └── NetworkLogExportButton.kt · 导出请求体按钮（详情弹层右上角；SAF CreateDocument 存盘 + JSON 美化缩进 + 截断/失败/完成三态走 sheet 内 AppSnackbar——失败 = Error 红条；无体禁用）
│   │       │   ├── navigation/NetworkCaptureRoute.kt · NetworkCaptureRoute（data object）
│   │       │   └── di/NetworkCaptureModule.kt · netcaptureModule：viewModelOf(NetworkCaptureViewModel)
│   │       └── res/values/strings.xml · 网络请求文案（netcapture_*）
│   ├── logcat/                      · 系统日志抓取调试 + 崩溃兜底调试（namespace com.mine.minechat.feature.logcat）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（额外依赖 activity-compose：SAF 导出）
│   │   ├── AndroidManifest.xml     · 模块清单（空壳）
│   │   ├── src/main/
│   │       ├── java/com/mine/minechat/feature/logcat/
│   │       │   ├── LogcatUiState.kt · 录制状态枚举（Idle/Recording/Stopped）+ 页状态（UI 环形缓冲行/总行数/导出文件名）
│   │       │   ├── LogcatReader.kt · 本进程 logcat 读取器（logcat -v time --pid -T 1，IO 阻塞逐行读，destroy 即停）
│   │       │   ├── LogcatRecorder.kt · App 级录制引擎（Koin 单例·随进程存活：开始→缓存文件写盘+UI 3000 行环形缓冲批量刷 / 停止→收尾保文件 / SAF 导出——写结果经 onResult 回调回吐供 Screen 弹提示条；退出页面不停录，重录时清扫旧缓存）；磁盘侧经 LogFileTrimmer 闸门——超 MaxLines 按块回扫裁到末尾 3000~4000 行（松量 1000），裁剪走关流→裁→追加模式重开三段且全程持锁；故 SAF 导出与崩溃抢救的会话日志 = 末尾 ≤3000 行（logcat -d 转储兜底）
│   │       │   ├── LogFileTrimmer.kt · 日志文件尾部裁剪纯 JVM 工具（internal，可单测零依赖）：从文件尾按 64KB 块反向计数换行（O(块) 内存不整读文件），够 keepLines 即截断——0x0A 不出现在 UTF-8 多字节序列内部，切点恒为字符边界；不足 keepLines 返回实际行数且不动文件；失败（不存在/参数非法/IO）恒返回 -1 且绝不改动原文件，临时文件写失败也清干净
│   │       │   ├── LogcatViewModel.kt · 薄壳 VM（透传 recorder.uiState + 转发 开始/停止/导出——导出写结果经 onResult 回吐；VM 随页面销毁不影响录制）
│   │       │   ├── LogcatScreen.kt · 录制页（自建 Scaffold+设置折叠顶栏 snackbarHost 槽，右上 开始/停止/导出 TextButton + 终端列表贴底自动滚动；已停止态多一枚「清理」图标按钮 AppIcons.Clean，与网络请求页清空按钮同图标同色；导出双回音——成功绿/失败红，语义双色 D7）
│   │       │   ├── CrashReportStore.kt · 崩溃留档存取（同步文件 API）：CrashGuard 垂死进程写（堆栈 txt + 抢救录制 log + logcat -d 转储兜底 + 标记，保留 20 份）/ MainActivity 查标记 / 兜底页读列表 + SAF 导出（写结果经 onResult 回调回吐）；⚠ 抢救的会话日志 = 末尾 ≤3000 行（LogFileTrimmer 磁盘闸门所致，KDoc 已披露）
│   │       │   ├── CrashFallbackUiState.kt · 导出种类枚举（Stack/SessionLog/DumpLog）+ 兜底页状态（常开开关/留档列表/最新堆栈）
│   │       │   ├── CrashFallbackViewModel.kt · 兜底页 VM：IO 读留档/堆栈 + 常开日志开关落盘（SettingsRepository）+ 删除留档 + 导出文件解析（写结果经 onResult 回吐）
│   │       │   ├── CrashFallbackScreen.kt · 崩溃兜底调试页（安全模式，MainActivity 直接承载不进导航）：常开日志开关 + 最新堆栈卡 + 留档列表（展开导出/删除）+ 正常进入应用；SettingsPage 无 snackbar 槽 → Box 外包 + AppSnackbarHost 底部 overlay，导出双回音（成功绿/失败红，语义双色 D7）
│   │       │   ├── component/LogcatLineList.kt · 终端式日志列表（溢出提示 + 等宽按级别着色 V/D·I·W·E/F + 空态提示）
│   │       │   ├── component/CrashStackCard.kt · 最新崩溃堆栈卡（等宽字体可选中复制，限高内滚，空态文案）
│   │       │   ├── component/CrashReportList.kt · 崩溃记录列表（分组气泡 expandableItem：可读时间 + 文件徽标 + 导出按钮组 + 尾部删除）
│   │       │   ├── navigation/LogcatRoute.kt · LogcatRoute（data object）
│   │       │   └── di/LogcatModule.kt · logcatModule：single LogcatRecorder（app 级录制引擎）+ single CrashReportStore（崩溃留档）+ viewModelOf(LogcatViewModel / CrashFallbackViewModel)
│   │       └── res/values/strings.xml · 系统日志（logcat_*）+ 崩溃兜底调试（crash_*）文案
│   │   └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│   │       └── java/com/mine/minechat/feature/logcat/
│   │           └── LogFileTrimmerTest.kt · 尾部裁剪单测 11 例（@TempDir 真文件、不碰 android.content）：超限裁到 keepLines / 恰好达上限不重写（断 mtime 未变）/ 不足上限返回实际行数不动文件 / 无尾换行算一行 / 巨型单行裁成 1 行 / 跨多个 64KB 块裁剪 / 中文裁后无 U+FFFD（切点字符对齐实证）/ 空文件 0 / 不存在 -1 / keepLines≤0 返回 -1 原文件不动 / 连裁三次不残留 .trim 临时文件
│   ├── preset/                      · 预设管理（全局入口：设置页「服务配置」；namespace com.mine.minechat.feature.preset）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（额外依赖 reorderable：条目拖拽排序）
│   │   ├── AndroidManifest.xml     · 模块清单（空壳）
│   │   ├── src/main/
│   │       ├── java/com/mine/minechat/feature/preset/
│   │       │   ├── PresetUiState.kt · 列表页状态（PresetListItem：id/name/isDefault）
│   │       │   ├── PresetViewModel.kt · 列表 VM（头字段流；新建=DefaultPresetFactory 默认 12 项结构播种 / 导入=StPresetMapper+内置正则 mapPresetBuiltIn 落 PRESET 作用域 / 复制=整组聚合加「(副本)」+内置正则逐条换 id 随迁 / 导出=StPresetExporter 携 builtInRegex 序列化，JSON 暂存 VM 字段跨重建存活 + writePendingExport(resolver,uri) 写入 / 删除级联）
│   │       │   ├── PresetScreen.kt · 列表页薄壳（VM 注入 + SAF 导出 launcher—回调把 Uri 交回 VM 写入，成功/失败双回音 AppSnackbar（失败 = Error 红条）不静默 + 新建弹窗宿主接线—导入成功/失败均走提示条（失败 = Error 红条）；骨架在 component/PresetListContent）
│   │       │   ├── PresetDetailUiState.kt · 详情页草稿状态（头+参数包+全量 entries 领域对象+regexCount 内置正则计数，mounted/unmounted 派生）
│   │       │   ├── PresetDetailViewModel.kt · 详情 VM（MR 草稿语义：挂载进区头 enabled=false / 卸载·删除 systemPrompt 守卫 / 拖拽挂载区相对下标 / 新建条目 identifier = 裸 UUID（对齐 ST PromptManager.handleNewPrompt，无 custom_ 前缀；该 identifier 即条目身份——无独立 id 字段，启停/挂载/卸载/删除一律按它定位） / normalizeEntryOrder 归一；saveIfDirty 整组 upsert；observeByPreset Flow 供配置页签正则计数·原子 update 防互覆）
│   │       │   ├── PresetDetailScreen.kt · 详情页薄壳（VM 注入+草稿冲刷时机+页签选中态；骨架在 component/PresetDetailContent）
│   │       │   ├── PresetEntryUiState.kt · 条目编辑页状态（全字段草稿；深度/顺序文本草稿空值回落「4」/「100」对齐 MR；触发器/禁止覆盖不进草稿——管线不消费 UI 不露出，仅存储层往返保真）
│   │       │   ├── PresetEntryViewModel.kt · 条目编辑 VM（load 先重置再灌草稿；save marker 整体跳过、名称留空回落旧值、forbidOverrides/injectionTrigger 原值透传、完整聚合内替换目标条目后整组回写）
│   │       │   ├── PresetEntryScreen.kt · 条目编辑页（套 SettingsTabsPage 骨架；tabs 基础/激活两分段走骨架 bottomBar；返回即保存无按钮；marker 只读横幅；条目缺失空态 = EntryMissingHint）
│   │       │   ├── component/      · 预设私有子组件
│   │       │   │   ├── PresetDialogs.kt · 列表页弹窗（操作弹层=公共 EntityActionSheet 薄委托：复制/导出/删除；新建+导入弹窗宿主—持名称草稿与 OpenDocument launcher，本体走公共 CreateImportDialog，读取/解析失败经 onImportFailed 交 Screen 提示条；删除确认走公共 ConfirmDeleteDialog，PresetListContent 挂载）
│   │       │   │   ├── PresetListContent.kt · 列表页无状态骨架（SettingsPage 骨架：snackbarHost 槽 + contentScrollable 随列表空否，空态 = 公共 EmptyStateHint 双轴居中；列表卡走公共 EntityCard（内置首字符图标）+三点操作弹层/公共 ConfirmDeleteDialog 删除确认挂载；主件只留弹层目标态，三点弹层/删除确认私有子件）
│   │       │   │   ├── PresetEntryCard.kt · 条目卡（挂载=拖拽把手+Switch·marker 白名单控显 / 未挂载=挂载按钮；五类标签判定；双动作左滑容器 取消+卸载+删除，systemPrompt 不套滑动）
│   │       │   │   ├── PresetEntriesTab.kt · 条目页签（**纯条目列表**——顶栏右上「+」〔宿主 topBarActions，随 tab 显隐〕、listState 宿主持有；主件只留列表态+拖拽 key 解析；已挂载/未挂载组头单 LazyColumn，组头走公共 SectionLabel；拖拽 onMove 用 key→identifier 解析挂载区下标；添加后滚到挂载区末尾；空态提示 = 公共 EmptyStateHint（in-flow 档）；五个 item 块下沉 LazyListScope 私有扩展 presetEntryItems（列表 DSL 非 Composable））
│   │       │   │   ├── PresetParamFields.kt · 参数构件（ParamCard 组卡 surfaceContainerHigh+主色组头 / FormRow / CompactDivider / NullableDoubleField / NullableIntField：Switch 启用+关闭回写 null、区间内才回传否则标错）
│   │       │   │   ├── PresetParamsTab.kt · 参数页签（产品裁剪两组卡：仅露出 温度/Top P/输出预算；其余采样参数 UI 隐藏、模型与 ST 往返保留）
│   │       │   │   ├── PresetTemplatesTab.kt · 模板页签（格式模板×5 附 {{变量}} 提示 + 实用提示词×7；placeholder 灰字=ST 默认模板 DEFAULT_*，留空写回 null 导出键消失）
│   │       │   │   ├── PresetConfigTab.kt · 配置页签（**预设元数据三块**——预设名称输入第一位 + 预设正则脚本入口卡—条数摘要+管理跳预设级正则列表，版式对齐 MR ConfigTab / 其他设置—压缩系统消息开关）
│   │       │   │   ├── PresetDetailContent.kt · 详情页无状态骨架（套 SettingsTabsPage；tabs 条目/模板/参数/配置四页签走骨架 bottomBar；顶栏右上「+」仅条目页签显示（actions 随 tab 显隐，提供商同款）+ entriesListState 宿主持有（添加后滚到新卡位 = 挂载组头 + 挂载数）；when 分发 = PresetDetailTabBody，weight(1f)+top padding 归一 tabModifier 一次求值传入）
│   │       │   │   └── PresetEntryTabs.kt · 条目编辑两页签（基础=名称+注入内容 minLines6 含 builtinPlaceholder 12 槽位 / 激活=角色+位置下拉+深度+顺序；marker 全只读；触发器/禁止覆盖 UI 不露出、仅存储层往返保真）+ ReadOnlyBanner 横幅
│   │       │   ├── navigation/PresetRoute.kt · PresetRoute（列表·data object）+ PresetDetailRoute（presetId）+ PresetEntryRoute（presetId+entryIndex）
│   │       │   └── di/PresetModule.kt · presetModule：viewModelOf(PresetViewModel / PresetDetailViewModel / PresetEntryViewModel)
│   │       └── res/values/strings.xml · 预设文案（preset_*）
│   │   └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│   │       └── java/com/mine/minechat/feature/preset/
│   │           ├── PresetViewModelTest.kt · 列表 VM 单测 6 例：空白名新建播种 12 条默认序 / ST 导入非对象根拒绝零写 / 文件名 basename 回落预设名 + 内嵌正则逐条挂新预设 / 副本「X (副本)」+ 正则换新 id / 不存在 id 零写无回调 / 导出命名「X.json」
│   │           ├── PresetDetailViewModelTest.kt · 详情 VM 单测 6 例：同 id 二载不清空·换 id 先重置 / 挂载归一（mounted·enabled·entries[0]·entryIndex 0..n-1）/ systemPrompt 守卫 / 挂载区内移动 / 新建条目 UUID + 尾部 / saveIfDirty 整组回写与 dirty 复位
│   │           └── PresetEntryViewModelTest.kt · 条目 VM 单测 5 例：null 注入字段草稿回填（"4"/"100"/0）/ marker 零写 / 空白名保旧值 / 深度文本非数字·空白落 null / 单条替换其余原样恰一次 upsert
│   ├── worldbook/                   · 世界书管理（列表页纯全局共享库；助手级=单内置书，导航层 ensure 后直达详情不经列表；namespace com.mine.minechat.feature.worldbook）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（额外依赖 reorderable：条目拖拽排序）
│   │   ├── AndroidManifest.xml     · 模块清单（空壳）
│   │   ├── src/main/
│   │       ├── java/com/mine/minechat/feature/worldbook/
│   │       │   ├── WorldBookUiState.kt · 列表页状态（WorldBookListItem 仅 id/name，无书级 enabled）
│   │       │   ├── WorldBookViewModel.kt · 列表 VM（纯全局 globalWorldBooks 单流；新建空书回传 id；onImport 走 StLorebookMapper 落全局书；onExport 走 getById 全量聚合（列表流只有书头）→ StLorebookWriter 独立面两段式暂存；删除级联；无书级启停）
│   │       │   ├── WorldBookScreen.kt · 列表页（SettingsPage 骨架：snackbarHost 槽 + contentScrollable 随列表空否，空态 = 公共 EmptyStateHint 双轴居中；主件只留弹层目标态；EntityCard 内置首字符图标、三点弹层=导出/删除、右上角 + 弹 MR 同款添加弹窗（名称+新建/导入文件）；导入/导出成败均走底部 AppSnackbar 提示条（失败 = Error 红条）；菜单弹层/删除确认私有子件）
│   │       │   ├── WorldBookDetailUiState.kt · 详情页状态（头部草稿 dirty 标记 + WorldBookEntryListItem 条目摘要行）
│   │       │   ├── WorldBookDetailViewModel.kt · 详情 VM（头部草稿+saveIfDirty 冲刷；条目启停/删除/新建走 getById→改→upsert 完整聚合；拖拽 onMove 本地换序 + onDragFinished 全量重写 sortOrder 落库·未变跳过）
│   │       │   ├── WorldBookDetailScreen.kt · 详情页（套 SettingsTabsPage 骨架 tabs=null 单页形态；单页化版式：名称头在条目列表顶部，与预设条目页签同构；返回与进条目编辑前统一冲刷头部草稿）
│   │       │   ├── WorldBookEntryUiState.kt · 条目编辑页状态（全字段草稿，数字字段 String 允许空串/非法值；含 caseSensitive/matchWholeWords 匹配选项）
│   │       │   ├── WorldBookEntryViewModel.kt · 条目编辑 VM（load 灌草稿·先重置防残影；save 完整聚合内覆盖目标条目，非法数字回落原值、概率钳 0..100）
│   │       │   ├── WorldBookEntryScreen.kt · 条目编辑页（套 SettingsTabsPage 骨架；tabs 内容/关键字/激活三分段走骨架 bottomBar；返回即保存无按钮；主件只留骨架+分发——缺失态 = EntryMissingHint、三页签 when 分发 = WorldBookEntryTabBody（weight(1f) 归一 tabModifier 一次求值下传））
│   │       │   ├── component/      · 世界书私有子组件
│   │       │   │   ├── WorldBookDialogs.kt · 列表页弹窗（操作弹层=公共 EntityActionSheet 薄委托：导出（独立 lorebook JSON 往返无损）/删除·首字头像头；添加弹窗 Host—名称草稿+OpenDocument 选 JSON，本体走公共 CreateImportDialog，读取/解析失败经 onImportFailed 交 Screen 提示条；删除确认走公共 ConfirmDeleteDialog，WorldBookScreen 挂载）
│   │       │   │   ├── WorldBookEntriesTab.kt · 详情页主体列表（主件只留列表态+拖拽 key 解析+落库下降沿效应；名称输入头+「条目」组头（公共 SectionLabel）+条目卡片：长按把手拖拽排序+左滑删除+Switch 启停；拖拽 onMove 用 key→id 解析条目下标；空态提示进列表（公共 EmptyStateHint in-flow 档）；四个 item 块下沉 LazyListScope 私有扩展 worldBookEntryItems，底部工具栏 = AddEntryToolbar 随滚动展开收起）
│   │       │   │   ├── WorldBookEntryTabs.kt · 内容/关键字两页签（主副关键字每行一个；匹配选项——大小写敏感/匹配完整单词——在本页签；关键字逻辑仅选择性激活时显示）
│   │       │   │   └── WorldBookEntryActivationTab.kt · 激活页签（主件只留滚动 Column 骨架；常驻/注入位置八位/@深度仅 AT_DEPTH/注入角色/排序权重/概率仅勾选时显示，字段按内聚分两组 InjectionFields（位置/角色两张选项表）+ OrderProbabilityFields）
│   │       │   ├── navigation/WorldBookRoute.kt · WorldBookRoute（data object·纯全局列表）+ WorldBookDetailRoute（bookId）+ WorldBookEntryRoute（bookId+entryId）
│   │       │   └── di/WorldBookModule.kt · worldBookModule：viewModelOf(WorldBookViewModel, WorldBookDetailViewModel, WorldBookEntryViewModel)
│   │       └── res/values/strings.xml · 世界书文案（worldbook_*：列表/详情/条目编辑 + 八位注入位置 + 四逻辑 + 三角色）
│   │   └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│   │       └── java/com/mine/minechat/feature/worldbook/
│   │           ├── WorldBookViewModelTest.kt · 列表 VM 单测 4 例（WhileSubscribed 订阅 helper）：空白名新建「新建世界书」/ 数组根拒绝零写 / 无书名导入回落「导入世界书」（真 StLorebookMapper 验 disable 反语义·comment→title）/ 导出命名与缺失零回调
│   │           ├── WorldBookDetailViewModelTest.kt · 详情 VM 单测 6 例：sortOrder 升序展示（[5,1,3]→[1,3,5]）/ 新条目排序接续（max 105→106·空书 100）/ onMove 越界不动 / onDragFinished 下标重写与未变零写 / saveIfDirty / 条目启停删除全聚合不清空兄弟
│   │           └── WorldBookEntryViewModelTest.kt · 条目 VM 单测 6 例：load 灌草稿（"a\nb"/"4"）/ keys trim 滤空行 / 深度非法保旧值 / 概率钳 0..100 / 未载·已删零写 / 只覆盖目标整组一次 upsert
│   ├── regex/                       · 正则脚本管理（全局 / 助手级共用一套页面，路由参数区分；namespace com.mine.minechat.feature.regex）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（无 reorderable：模型无排序字段，列表不拖拽）
│   │   ├── AndroidManifest.xml     · 模块清单（空壳）
│   │   ├── src/main/
│   │       ├── java/com/mine/minechat/feature/regex/
│   │       │   ├── RegexUiState.kt · 列表页状态（直接持完整 RegexScript·正则无明细子表 + RegexLevel 四入口枚举 GLOBAL/GROUP/ASSISTANT/PRESET + groupName 组详情标题）
│   │       │   ├── RegexViewModel.kt · 列表 VM（Ownership 持有者 flatMapLatest 切 组详情/助手级/预设级/遗留全局 四数据源 + groupName combine；onCreate/onImport 归属随入口定 scope 与 groupId；启停 copy(disabled) 回写；删除逐 id 互不牵连）
│   │       │   ├── RegexScreen.kt · 脚本列表页（组详情/助手级/预设级三入口共用；SettingsPage 骨架 contentScrollable=false——标题按 RegexLevel 四路分发，列表体自持 LazyColumn fillMaxSize；列表列 = RegexScriptList（SwipeDeleteCard 左滑删 + 卡片 Switch 启停），空态 = 公共 EmptyStateHint 双轴居中（RegexTopBar/RegexEmptyHint 已铲）；右上角 + 弹 MR 同款添加弹窗（名称+新建/导入文件），新建命名后进编辑器）
│   │       │   ├── RegexGroupUiState.kt · 全局正则组列表页状态（持 List<RegexGroup> 带脚本数）
│   │       │   ├── RegexGroupViewModel.kt · 组列表 VM（groupsWithCount 流；onCreate 建组进详情；onRename/onDelete 删组级联删脚本；onImport 建一组收多文件全部脚本·全失败不建空组；onExport 整组一文件——groupRepo.getById 取名 + observeByGroup().first() 取脚本，{regex_scripts:[…]} 根键面两段式暂存）
│   │       │   ├── RegexGroupScreen.kt · 全局正则组列表页（设置页入口·组制仅全局级；SettingsPage 骨架：snackbarHost 槽 + contentScrollable 随列表空否，空态 = 公共 EmptyStateHint 双轴居中；主件只留三弹层目标态；组卡三点=重命名/导出/删除；多选导入与导出提示条（失败 = Error 红条）；点组进 RegexScreen 组详情；菜单弹层/重命名弹窗/删除确认私有子件）
│   │       │   ├── RegexDetailUiState.kt · 编辑器状态（全字段草稿·scriptId 空串=新建；isCreateMode/canSave 派生）
│   │       │   ├── RegexDetailViewModel.kt · 编辑器 VM（load 灌草稿·新建即空草稿就绪；save 新建生成 id·owner 定 GLOBAL/SCOPED，编辑按 id 覆盖；名称与查找正则全空的新建跳过落库）
│   │       │   ├── RegexDetailScreen.kt · 编辑器页（SettingsPage 骨架：基本信息/影响范围 chips/深度过滤/选项四段 + 保存按钮；返回=保存后出栈；主件只留缺失态门卫+骨架+四分段挂载——缺失态整页 = RegexMissingPage、保存钮 = RegexSaveButton）
│   │       │   ├── component/      · 正则私有子组件
│   │       │   │   ├── RegexGroupCreateDialog.kt · 添加正则组弹窗 Host（本体走公共 CreateImportDialog；导入走 OpenMultipleDocuments 多选·逐文件解析计失败数）
│   │       │   │   ├── RegexGroupDialogs.kt · 组操作弹层（ActionSheet=公共 EntityActionSheet 薄委托：重命名/导出（整组一文件，单脚本不设导出口）/删除 + RenameDialog=公共 TextInputDialog 薄委托：预填组名；DeleteDialog 已删——删除确认改走公共 ConfirmDeleteDialog，RegexGroupScreen 挂载，文案仍明示级联删 N 条脚本）
│   │       │   │   ├── RegexPlacementChips.kt · 影响范围多选 chips（五位置固定序、两枚一行等宽、点选切换）+ placementLabelRes/regexSummary 列表摘要助手（列表卡走公共 EntityCard）
│   │       │   │   ├── RegexEditorSections.kt · 编辑器表单分段（BasicInfoSection 四字段 / DepthSection 最小最大并排 / OptionsSection 四开关）
│   │       │   │   └── RegexDialogs.kt · 脚本列表页添加弹窗 Host（本体走公共 CreateImportDialog，导入走 OpenDocument 选 JSON，与 PresetDialogs 同构）
│   │       │   ├── navigation/RegexRoute.kt · RegexGroupRoute（全局组列表·设置页入口）+ RegexRoute（groupId 组详情 / ownerAssistantId 助手级 / presetId 预设内置，互斥传参优先级 presetId>groupId>ownerAssistantId）+ RegexDetailRoute（scriptId·空串=新建 + ownerAssistantId 仅新建生效）
│   │       │   └── di/RegexModule.kt · regexModule：viewModelOf(RegexViewModel, RegexGroupViewModel, RegexDetailViewModel)
│   │       └── res/values/strings.xml · 正则文案（regex_*：列表/编辑器 + 五生效位置 + 四选项；regex_group_*：全局组列表/添加/重命名/删除/导入结果）
│   │   └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│   │       └── java/com/mine/minechat/feature/regex/
│   │           ├── RegexViewModelTest.kt · 列表 VM 单测 6 例（WhileSubscribed 订阅 helper）：三入口路由（preset 压 group）/ 组名回填（getById null→空串）/ 三入口新建归属三键 scope / 导入 copy 当前 ownership / 启停取反回写·未知 id 零落库 / preset→group 换源 flatMapLatest 旧流不回流
│   │           ├── RegexDetailViewModelTest.kt · 编辑 VM 单测 6 例：新建/已删两态 / canSave 守卫（findRegex 空 save 早退零落库）/ scope 随 owner + id 铸新 UUID / trimStrings 按行清洗 + placement 乱序点选按 code 升序落库 / 深度文本 null 语义 / 编辑模式四归属键全保留
│   │           └── RegexGroupViewModelTest.kt · 组列表 VM 单测 5 例：空白名新建 / 全失败导入不建组 onResult(0,2) / 混合导入一次建组 3 upsert onResult(3,0) / 导出命名「G.json」 / 重命名空白回落「新正则组」
│   ├── userprofile/                 · 用户资料（头像 / 用户名 / 用户设定，直接编辑·返回即保存；入口 = 聊天抽屉底部用户区整行点击，namespace com.mine.minechat.feature.userprofile）
│       ├── build.gradle.kts        · [构建配置·不展开]（同 regex 小模块模板 + activity-compose 相册选图）
│       ├── AndroidManifest.xml     · 模块清单（空壳）
│       ├── src/main/
│           ├── java/com/mine/minechat/feature/userprofile/
│           │   ├── UserProfileUiState.kt · 资料页状态（name/persona 草稿 + avatar 已落盘值 + loaded/dirty；loaded = VM 内部首装标记、UI 不消费；无保存按钮返回即保存）
│           │   ├── UserProfileViewModel.kt · 资料页 VM（初始态由 userProfileSnapshot() 镜像快照同步预填〔首帧即真头像，转场不飞兜底字母〕，userProfile 流首装仍灌草稿、回流只刷头像不冲草稿；saveIfDirty 冲刷名称+设定·空名回退「Mine」；头像即选即落盘）
│           │   ├── UserProfileScreen.kt · 用户资料页（SettingsPage 骨架：居中大头像选图 + 用户名 + 用户设定多行框；头像经 UserProfileSharedKeys 与设置页签顶部用户头（feature/settings SettingsUserHeader）整元素配对飞行，名称不参与共享；顶栏·系统返回 = saveIfDirty 后出栈 + BackHandler）
│           │   ├── UserProfileImageStore.kt · 相册选图复制到私有目录 helper（逻辑同 assistant/ImageStore）
│           │   ├── navigation/UserProfileRoute.kt · UserProfileRoute（data object，用户资料页路由）
│           │   └── di/UserProfileModule.kt · userProfileModule：viewModelOf(UserProfileViewModel)
│           └── res/values/strings.xml · 用户资料文案（user_profile_*：标题 / 换头像提示 / 用户名 / 用户设定 label+hint）
│       └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│           └── java/com/mine/minechat/feature/userprofile/
│               └── UserProfileViewModelTest.kt · 资料页 VM 单测 6 例：快照同步镜像预填首帧（loaded=false 首帧窗口经冷 SharedFlow 模拟 DataStore 首读延迟）/ 首个权威发射灌满纠偏 / loaded 后回流只刷头像不冲草稿 / saveIfDirty 未脏零写 / 空名回退「Mine」/ trim 落盘
│   ├── knowledge/                   · 知识库（RAG 形态 A 管理两页：多库 CRUD + txt/md 导入索引 + 检索配置五项；入口 = 设置页「功能配置」MCP 下方，namespace com.mine.minechat.feature.knowledge）
│       ├── build.gradle.kts        · [构建配置·不展开]（依赖 core:model/domain/designsystem；SAF 导入走传递 activity-compose，同 assistant 先例）
│       ├── AndroidManifest.xml     · 模块清单（空壳）
│       ├── src/main/
│           ├── java/com/mine/minechat/feature/knowledge/
│           │   ├── KnowledgeBaseUiState.kt · 列表页状态（KnowledgeSummary = 库 + 文档数/索引中数/失败数聚合（索引中 = INDEXING+PENDING）+ 创建弹窗草稿 canCreate + 删除目标）
│           │   ├── KnowledgeBaseViewModel.kt · 列表 VM（knowledgeBases 流 flatMapLatest + 逐库 documents 流 combine 聚合计数（空表守卫）；onCreateConfirm 建库 id = 纯 UUID v4（档 B 统一，2026-10-10）；删除经确认弹窗（级联提示文档数））
│           │   ├── KnowledgeBaseScreen.kt · 知识库列表页薄壳（SettingsPage 骨架（contentScrollable 随列表空否）+ 右上角加号 → 创建弹窗 + 空态 = 公共 EmptyStateHint 双轴居中 + 卡片三点 → 动作弹层（KnowledgeActionSheet，menuFor 局部态；删除转公共 ConfirmDeleteDialog 确认〔明示库名+文档数〕）+ knowledgeSummaryText 摘要私有助手；列表体 = KnowledgeBaseList、新建/删除两弹窗 = KnowledgeBaseDialogs（component/)）
│           │   ├── KnowledgeDetailUiState.kt · 详情页状态（名称/嵌入模型/排序模型/topK/阈值/向量维度草稿 + 两 TAB 选中 + 文档列表 + 陈旧块数 + 模型选择弹层枚举 EMBEDDING/RERANK + 按 ModelType 过滤派生）
│           │   ├── KnowledgeDetailViewModel.kt · 详情 VM（load 回填库配置 + 收集文档流；300ms 防抖保存，切 TAB/选模型/滑条抬手 saveNow 冲刷；导入 → importFile；重试/删文档/重建陈旧索引；persist 重读库整行覆盖防互覆，名称留空回落旧值）
│           │   ├── KnowledgeDetailScreen.kt · 知识库详情页薄壳（SettingsTabsPage 骨架：tabs 文件/配置走骨架悬浮药丸；**「添加文件」= 顶栏右上「+」**〔topBarActions 仅文件页签显示；禁止底部通栏钮〔与药丸 Z 轴重叠〕、区块头右侧钮两形态〕；**名称框迁配置页签第一位、顶栏标题=实体名**〔ifBlank 回落「知识库详情」；页面非共享+对等页面标识，禁止顶部共享 Header；改名标题实时跟随〕；OpenMultipleDocuments 多选 SAF 导入；ModelSelectSheet 挂载于此；两页签分发（weight 归一 tabModifier）/模型弹层宿主为两私有子件）
│           │   ├── component/      · 知识库私有子组件
│           │   │   ├── KnowledgeCreateDialog.kt · 创建库弹窗（名称 EditorTextField + 创建/取消，提供商同款；KnowledgeDeleteDialog 已删——删除确认改走公共 ConfirmDeleteDialog，摘要助手移入 KnowledgeBaseScreen）
│           │   │   ├── KnowledgeActionSheet.kt · 知识库列表三点动作弹层（委托公共 EntityActionSheet 全项目唯一标准：删除 destructive 转确认弹窗、首字头像头）
│           │   │   ├── KnowledgeFilesTab.kt · 文件 TAB（陈旧块提示条+「重建索引」钮 / 文档卡：SwipeDeleteCard 左滑删 + 状态尾件（待索引·索引中=转圈、失败=重试钮+error 色 failReason、就绪=无）+ 空态 = 公共 EmptyStateHint（宿主 weight(1f) 有界 → 双轴居中；文案指向右上 +）；「添加文件」入口 = 宿主顶栏右上「+」〔仅本页签显示；禁止底部通栏钮/区块头右侧钮〔含文档计数行〕两形态〕；私有尺寸文件顶集中）
│           │   │   ├── KnowledgeConfigTab.kt · 配置 TAB（**名称 EditorTextField 第一位**〔本页签=元数据总管〕+ 模型 CardGroup：嵌入模型（必选提示）/排序模型（可清除·不启用）两行 → ModelSelectSheet 按 EMBEDDING/RERANK 过滤；检索 CardGroup：topK(1..20)/阈值(0..1) 滑条（designsystem HollowThumbSlider 空心环换皮，全项目滑块统一）；向量维度数字键盘字段（留空=模型原生维度）+ 降维提示 + 隐私声明文本）
│           │   │   └── ImportFileReader.kt · SAF 导入读取器（internal：importMimeTypes 白名单 text/plain·markdown·text/* + DISPLAY_NAME 查询（回落 lastPathSegment）+ getType ?: text/plain + readBytes → ImportFile(name,mime,bytes)，失败静默 null；ImportFile 为普通类避 ByteArray data class 警告）
│           │   ├── navigation/KnowledgeRoute.kt · KnowledgeRoute（列表·data object）+ KnowledgeDetailRoute(kbId)
│           │   └── di/KnowledgeModule.kt · knowledgeFeatureModule：viewModelOf(KnowledgeBaseViewModel, KnowledgeDetailViewModel)
│           └── res/values/strings.xml · 知识库文案（knowledge_*：列表/创建/删除/详情两 TAB/文档四态/检索配置五项/隐私声明）
│       └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│           └── java/com/mine/minechat/feature/knowledge/
│               ├── KnowledgeBaseViewModelTest.kt · 知识库列表 VM 单测 5 例：空列表 combine 守卫不挂 / 文档四态计数（docCount·indexingCount·failedCount）/ 空白名拦截弹窗保持 / 合法创建 trim+UUID v4+createdAt+弹窗复位 / 删除确认清目标
│               └── KnowledgeDetailViewModelTest.kt · 知识库详情 VM 单测 6 例（虚拟时钟 300ms 防抖，299/301 越排他边界法 + advanceUntilIdle 收尾）：load 灌配置六项+docs 流+staleCount / kb 缺省默认整对象 / topK 取整钳位（0.4→1·25.6→20·10.4→10）/ 维度滤非数字与 persist null 语义 / 防抖合并 + 切页签先冲不双写 / 空名保原名 + 模型槽立即落库
│   ├── workenv/                     · 工作环境（M1 文件面管理两页：多区 CRUD + 文件浏览/预览/导入/导出 + 能力档案；AI 侧八件套工具住 core:workenv，本 feature 只吃 domain 两接口**不依赖 core:workenv**；入口 = 设置页「功能配置」知识库下方（T8 接线），namespace com.mine.minechat.feature.workenv）
│       ├── build.gradle.kts        · [构建配置·不展开]（依赖 core:model/domain/designsystem；SAF 导入导出走传递 activity-compose，同 knowledge 先例）
│       ├── AndroidManifest.xml     · 模块清单（空壳）
│       ├── src/main/
│           ├── java/com/mine/minechat/feature/workenv/
│           │   ├── WorkEnvUiState.kt · 列表页状态（WorkEnvSummary = 工作区 + stats 体量快照；创建弹窗草稿 canCreate + 删除目标）+ formatWorkEnvBytes 字节人读 B/KB/MB（feature 内两处消费不上提）
│           │   ├── WorkEnvViewModel.kt · 列表 VM（workEnvs 流 flatMapLatest + 逐区 stats 快照 combine（空列表守卫防 combine 空参）；创建 id=UUID 仓库内铸；删除经确认弹窗明示名+文件数）
│           │   ├── WorkEnvScreen.kt · 工作环境列表页薄壳（SettingsPage 骨架（contentScrollable 随列表空否）+ 顶栏双钮〔**容器图标在前 → 容器列表页（M3-D2 图标互换）**、**加号最右 → 创建弹窗**〕+ 空态 EmptyStateHint 双轴居中 + EntityCard 副题「N 个文件 · 大小」、三点 → 动作弹层（WorkEnvActionSheet，menuFor 局部态，删除转确认）；列表体 = WorkEnvList 私有件、弹层+两弹窗在 component/WorkEnvListDialogs；@Preview 空/列表两枚）
│           │   ├── WorkEnvDetailUiState.kt · 详情页状态（名称草稿/两 TAB/currentPath + breadcrumb 派生 getter/条目列表/stats/能力档案/预览弹层 WorkEnvPreview/删文件与删整区两目标 + 一次性失败提示 errorText（@StringRes，null = 无）+ **容器绑定三件（M3）**：rootfsId（''=跟随默认）/ containers 登记流投影 / showBindDialog + 派生 rootfsBindName（null=跟随默认）与 rootfsBindMissing（悬空标红判据））
│           │   ├── WorkEnvDetailViewModel.kt · 详情 VM（load 回填 meta + **getRootfsId 现取 + linuxEnvRepo.containers 流持续投影（M3 绑定面）**；能力档案独立并发取（suspend+IO）；改名 300ms 防抖、切 TAB 先 saveNow；下钻/面包屑回跳/512K 截断预览；SAF 多选导入计数；两段式导出：pendingExportBytes 住 VM、writePendingExport 取走即清且三处写入失败各落日志；读/列/删三处失败塞 errorText + onErrorShown() 清位；**onRootfsBindClick/Select（M3）：选中即 setRootfsId 落库并关弹窗**）
│           │   ├── WorkEnvDetailScreen.kt · 详情页薄壳（SettingsTabsPage 骨架 + snackbarHost 槽：tabs 走骨架悬浮药丸；**「导入文件」= 顶栏右上「+」**〔仅文件页签；禁底部通栏钮/面包屑行钮〕；**名称框住设置页签首位、顶栏标题=实体名**〔ifBlank 回落默认名〕；SAF 接线与两弹层在 component/WorkEnvDetailDialogs；UI 主体在 component/WorkEnvDetailContent.kt，主件留骨架 + 失败提示；@Preview 两枚随 Content 件）
│           │   ├── LinuxEnvUiState.kt · 容器列表页状态（M3 + 用户修正：containers = 仓库容器流原样投影〔默认空表 = 页面空态，条目只来自显式添加〕+ busyIds 按容器隔离防重入〔A 在装不拦 B〕+ 添加弹窗三件〔showAddDialog/addUrl〔**打开即预填默认链接实体文本**，canAdd = 框内有文本、无空输回退〕/addSha256〕+ 删除确认目标〔三点唯二动作之一〕+ message 一次性 snackbar）
│           │   ├── LinuxEnvViewModel.kt · 容器列表页 VM（M3 + 用户修正：init collect containers 流 + defaultContainerUrl 透出；onAddClick = 预填默认链接实体文本〔每次打开重置〕；添加一条龙 = addContainer 成功即 install〔按框内文本登记，失败不撤登记可进信息页重试〕；**三点弹层唯二动作 = 重装 / 删除确认**〔removeContainer 删树+删登记〕；busyIds 隔离防重入——仓库契约「失败 = 可读文本返回绝不抛」⇒ 零 try-catch）
│           │   ├── LinuxEnvScreen.kt · 容器列表页薄壳（M3 + 用户修正，SettingsPage + snackbarHost：右上加号 = 添加弹窗、列表体 ContainerList、弹层挂载 ContainerPageOverlays 两件拆 component 守 200 门；**点行 = 进容器信息页（onContainerClick 转路由），快捷装语义已铲除**；message 一次性消费（Error 型）；@Preview 空/列表两枚）
│           │   ├── ContainerDetailUiState.kt · 容器信息页状态（M2 状态卡页下沉为 per-container 子页：container = 容器流按 imageId 滤出〔登记被删 = null → 空态〕+ busy + showUninstallDialog + message；派生 installing）
│           │   ├── ContainerDetailViewModel.kt · 容器信息页 VM（load(imageId) 后 collect 容器流滤出该容器；动作三态 = M2 同款〔install/reinstall/uninstall 确认弹窗〕；busy 防重入；失败文本一次性消费）
│           │   ├── ContainerDetailScreen.kt · 容器信息页薄壳（M2 状态卡页同款内容 per-container：信息卡 + 动作区 + 卸载确认 ConfirmDialog；null 容器 = EmptyStateHint 指路返回；标题 = 容器名；@Preview 未装/已装两枚）
│           │   ├── component/      · 工作环境私有子组件
│           │   │   ├── WorkEnvCreateDialog.kt · 创建区弹窗（名称 EditorTextField + 创建/取消，KnowledgeCreateDialog 同款）
│           │   │   ├── WorkEnvFilesTab.kt · 文件 TAB（面包屑横滚「工作区 / a / b」——祖先段 primary 可点回跳、末段当前不可点；EntityCard 行 leading 文件夹/文件图标 + 文件副题大小 + 三点转动作弹层（onEntryMore 上抛，宿主挂 WorkEnvFileActionSheet → 删除转确认）；空目录仍留面包屑能退回去 + EmptyStateHint（文案指向右上 +）；「导入文件」入口 = 宿主顶栏右上「+」〔仅本页签显示；禁止底部通栏钮〔与药丸 Z 轴重叠〕/面包屑行右侧钮两形态〕；@Preview）
│           │   │   ├── WorkEnvFilePreviewSheet.kt · 文本预览弹层（ModalBottomSheet：文件名 + truncated 提示条报全量大小 + 正文等宽字体 SelectionContainer 可复制、400dp 视口封顶内滚；preview=null 不渲染；@Preview）
│           │   │   ├── WorkEnvSettingsTab.kt · 设置 TAB（页签内自持滚动，**名称 EditorTextField 第一位**〔本页签=元数据总管〕+ CardGroup 三组：基本信息 ID/创建时间/文件数/占用 · 能力档案 搜索引擎 ripgrep（内置）/Kotlin（回退）+ ABI + **活状态四行**〔busybox/jq = 在场/缺席（缺席 error 色、未加载 "-"）+ Shell = capability.proot 判定 + Linux 镜像 = capability.rootfsStatus（probe.get() 现取 = **默认容器**状态，M3 v1 口径）〕+ **容器绑定行（M3：可点弹单选选择器；跟随默认 / 各登记条目名；悬空 error 色提示重绑）** + Probe detail 摘要 · 数据 导出 zip（Workenv_Export leading）+ 删除 error 色；@Preview）
│           │   │   ├── WorkEnvImportReader.kt · SAF 导入读取器（internal：任意 mime `*/*` + 分块读 20MB+1 触顶即断不吃满内存 + DISPLAY_NAME 查询（回落 lastPathSegment）→ WorkEnvImportFile(name,bytes)；三条 null 出口（打开失败/超限/读异常）各落 MineLog.w；上限常量镜像 WorkEnvLimits.IMPORT_MAX_BYTES 注「改值须两处同步」；⚠ KDoc 禁写 text/斜杠星连体（嵌套块注释吞文件））
│           │   │   ├── WorkEnvSafLaunchers.kt · SAF 导入/导出 launcher 接线（为主件守 200 行门）：OpenMultipleDocuments 多选（空回=用户取消静默；非空全读失败 → (0,0) 报失败文案）+ CreateDocument(zip) 两段式第二段；写入抛异常除报 snackbar 外落 MineLog.w；回调文案非组合位置用 context.getString
│           │   │   ├── WorkEnvDetailDialogs.kt · 详情页弹层/弹窗宿主：文件条目三点动作弹层 WorkEnvFileActionSheet（EntityActionSheet 标准：删除 destructive 转确认、纯文字头〔文件无头像语义〕）+ 两枚删除 ConfirmDeleteDialog（删文件/目录递归确认 + 删整区明示名+文件数；互斥出现、关闭共用 onDialogDismiss）；为主件守 200 行门；@Preview）
│           │   │   ├── WorkEnvDetailContent.kt · 详情页无状态骨架（SettingsTabsPage + 文件/设置两页签分发 + 顶栏「+」导入 + 弹层挂载）；@Preview 文件/设置各一枚
│           │   │   ├── WorkEnvListDialogs.kt · 列表页弹层/弹窗宿主：三点动作弹层 WorkEnvActionSheet（EntityActionSheet 标准：删除 destructive 转确认、首字头像头）+ 起名创建 WorkEnvCreateDialog + 删除 ConfirmDeleteDialog〔明示名+文件数〕；弹窗状态全来自 WorkEnvUiState、关闭共用 onDialogDismiss，弹层 menuFor = Screen 局部态；为主件守 200 行门；@Preview 创建一枚）
│           │   │   ├── ContainerRow.kt · 容器列表行 + 列表体（M3 + 用户修正：ContainerRow = EntityCard〔名称 + 五态状态副题纯文字翻新（行高恒定零高度动画）+ 未校验徽标（sha256 空）+ 三点；**点行 = 进信息页**〕；containerStatusText 状态行文本（Downloading 负值 = 不定量）；ContainerList = 空态 EmptyStateHint / 容器行列 + installing 派生〔busyIds 或推进态〕；@Preview 两枚）
│           │   │   ├── ContainerDetailCard.kt · 容器信息卡（M2 状态卡复活 per-container：五态状态行 + 未校验红警示行〔sha256 期望空时〕+ Installed 六行明细〔镜像/版本/ABI/占用/sha256 十二位短形式/安装时间〕+ Broken 原因行 error 色；@Preview 已装/未校验两枚）
│           │   │   ├── ContainerDetailActions.kt · 容器信息页动作区（M2 三态钮同款：双段进度〔Downloading 定量，负值与 Extracting 不定量 indeterminate〕+ 未装「下载安装」/ 已装·损坏「重装」outlined+「卸载」error 实底转确认 / 推进中禁用「安装中…」；@Preview 未装/下载中两枚）
│           │   │   └── ContainerDialogs.kt · 容器页弹层四件（M3 + 用户修正，一件收口）：AddContainerDialog 添加弹窗〔**打开即预填默认官方链接实体文本**（换镜像 = 全删再输、无空输回退）、sha256 可选、未填 = 红警示/已填 = 校验说明〕+ ContainerActionSheet 三点动作弹层〔**唯二：重装 + 删除（destructive）**——快捷装/独立卸载已铲除〕+ ContainerConfirmDialog 删除确认〔删树 + 删登记，对齐条目同权〕+ ContainerBindDialog 绑定选择器〔EntityOptionRow 单选：跟随默认/各登记条目〕+ ContainerPageOverlays 页面弹层挂载（Screen 只传 state + 回调）；@Preview 添加弹窗一枚）
│           │   ├── navigation/WorkEnvRoute.kt · WorkEnvRoute（列表·data object）+ WorkEnvDetailRoute(envId) + WorkEnvLinuxRoute（容器列表·data object）+ WorkEnvContainerRoute(imageId)（容器信息页·M3，列表行点击进入）
│           │   └── di/WorkEnvModule.kt · workenvFeatureModule：viewModelOf(WorkEnvViewModel, WorkEnvDetailViewModel, LinuxEnvViewModel, ContainerDetailViewModel)
│           └── res/values/strings.xml · 工作环境文案（workenv_* 87 串：列表/创建/删除弹窗 + 详情两 TAB/面包屑根/文件空态 + 预览截断 + 设置三组/能力档案活状态 + 容器绑定三条 + **容器列表/信息页（M3：空态/五态/三点唯二/删除确认/添加弹窗五条/未校验两条/信息页七行）** + 导入导出结果与失败文案）
│       └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│           └── java/com/mine/minechat/feature/workenv/
│               ├── WorkEnvTestFakes.kt · 三仓库共享 fakes（FakeWorkEnvRepository〔+setRootfsId/getRootfsId 记账〕/ FakeLinuxEnvRepository〔containers 流可推、add/装卸全记账 + addResult/installError 可变〕/ FakeWorkEnvFileRepository；自 WorkEnvDetailViewModelTest 拆出守 300 硬门）
│               ├── WorkEnvViewModelTest.kt · 列表 VM 单测 5 例：空列表不挂不崩 / stats 按序合并进摘要 / 空白名拦截弹窗保持 / trim 落库 / 删除确认删目标 id 弹窗复位
│               ├── WorkEnvDetailViewModelTest.kt · 详情 VM 单测 8 例（虚拟时钟 300ms 防抖，299/+2 越排他边界法）：getById 未命中数据字段默认且短路不列目录 / 防抖静默单笔 + 切页签立即先冲 / 名字空白防抖到期零写 / readText 失败 + 消费清位 / 面包屑两级回退 / 导入 3 中 1 败 onResult(2,1) / 导出命名与 null 回调 / **容器绑定读取投影 + 选中即落库 + 悬空判定（M3）**
│               ├── LinuxEnvViewModelTest.kt · 容器页 VM 单测 5 例（用户修正后重写）：**打开弹窗即预填默认链接实体文本（清空即不可提交 = 无回退暗门）** / 添加一条龙（按框内文本登记 + 自动安装 + 重开重置预填）/ **三点唯二动作分流（重装直调、删除经确认）** / 容器流原样投影 / 安装失败消息一次性消费
│               └── ContainerDetailViewModelTest.kt · 容器信息页 VM 单测 5 例（M3 新册）：load 后容器流按 imageId 滤出投影（Downloading 派生态 installing）/ 登记被删投影归 null 走空态 / 三态动作装卸重装 / busy 复位 / 失败文本一次性消费
│   ├── memory/                     · 记忆（3 级 × 2 栏四元组：级 = 隔离字段〔全局=设置页 / 助手=助手详情 / 会话=feature:chat〕，栏 = category 一等列〔用户画像=只记用户 / 综合记忆=什么都记〕，name = 平文件名即标题；每级两栏页签 + 顶栏三钮 [History/⟳/+新建（落当前栏）]；文件编辑四字段直写〔改名 = 重命名文件〕；导出已撤 UI；AI 侧 memory_* 四工具与两路沉淀住 core:memory，本 feature 只吃两接口 **不依赖 core:memory**）
│       ├── build.gradle.kts        · [构建配置·不展开]（依赖 core:model/domain/designsystem + serialization 插件〔@Serializable 路由〕，同 knowledge 模板）
│       ├── AndroidManifest.xml     · 模块清单（空壳）
│       ├── src/main/
│           ├── java/com/mine/minechat/feature/memory/
│           │   ├── MemoryViewModel.kt · 设置页 VM（files = GLOBAL filesFlow〔UI 按 category 列分两栏〕/ status / runs / clearHistory / tab / message / organize() 全局手动沉淀 / createFile(name)〔页签定栏〕/ exportTo〔zip 条目 = 栏目录/名〕）
│           │   ├── MemoryScreen.kt · 设置页薄壳（两栏页签〔按 category 列过滤〕+ 顶栏仅新建 + 底部两动作圆〔历史/手动沉淀〕+ 空态居中 + MemoryHistoryDialog + AppSnackbarState；@Preview）
│           │   ├── AssistantMemoryViewModel.kt · 助手记忆页 VM（路由 assistantId 钉死——files = 该助手域 filesFlow〔按 category 列分两栏〕/ status = ASSISTANT 聚合键 / runs / clearHistory / organize() / createFile(name)〔页签定栏〕/ message）
│           │   ├── AssistantMemoryScreen.kt · 助手记忆页薄壳（两栏页签〔按 category 列过滤〕+ 顶栏仅新建 + 底部两动作圆〔历史/沉淀〕+ 空态居中 + MemoryHistoryDialog；@Preview）
│           │   ├── MemoryFileEditViewModel.kt · 编辑页 VM（load(name,category,scope,assistantId) 四元组；UiState.key = 定位锚重命名不漂移；save 走 updateFileFields〔name→newName 重命名语义〕）
│           │   ├── MemoryFileEditScreen.kt · 编辑页薄壳（EditorTextField 四字段〔文件名/描述/别名/正文〕+ 保存直写 + 字节提示 + 逃生口警示；@Preview）
│           │   ├── component/MemorySections.kt · memoryFileItems 文件行集（EntityCard：name 即标题 + description 尾注 + 行尾日期；三处复用）
│           │   ├── component/MemoryCreateFileDialog.kt · 新建记忆文件弹窗（两页复用：label 由调用方给〔/profile/ /world/ /user-view/ /characters/ 四前缀〕；守 Screen 200 软门拆出）
│           │   ├── component/MemoryHistoryDialog.kt · 沉淀历史弹窗（三级两页共用：状态行〔四态文案 consolidationStatusText 一处收口；D13 运行中带进度行〕+ run 历史列表〔MM-dd HH:mm / 更新 n 处·耗时 / 失败红字 / token 尾注 pt+ct tok〕+ 清空历史；2026-10-20 用户拍板——「页面 body 只放记忆」）
│           └── navigation/MemoryRoute.kt · 三路由（MemoryRoute 全局 / AssistantMemoryRoute(assistantId) / MemoryFileEditRoute(name+category+scope+assistantId 四元组定位）
│           │   └── di/MemoryFeatureModule.kt · memoryFeatureModule：viewModelOf(MemoryViewModel, AssistantMemoryViewModel, MemoryFileEditViewModel)
│           └── res/values/strings.xml · 记忆文案（memory_*：标题/两栏页签/空态/新建弹窗〔label 栏语义〕/历史弹窗 + 状态四态含 D13 进度版 + assistant_memory_* + 编辑页四字段〔文件名/描述/别名/正文〕+字节+保存）
│       └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│           └── java/com/mine/minechat/feature/memory/
│               ├── MemoryViewModelTest.kt · 全局记忆 VM 单测 5 例：文件名清洗（去 [\\/:*?"<>|] + trim）/ 空白名文案「文件名不能为空」/ 页签决定栏 + frontmatter 模板（ifVersion="new"）/ 重名拦截 / 写结果三态文案（一次性提示经 consumeMessage 消费后断言成功态静默）
│               ├── AssistantMemoryViewModelTest.kt · 助手记忆 VM 单测 5 例：同 id 二载不重订阅·换 id 切流（flatMapLatest）/ 未 load 三流默认不碰仓库 / 未 load 操作 no-op 连空白提示都不弹 / createFile 清洗 + MemoryScope.assistant(id) / 重名拦截
│               └── MemoryFileEditViewModelTest.kt · 记忆文件编辑 VM 单测 6 例：文件不存在文案与已载不重查 / 装载（aliases joinToString(", ")、bytes、key）/ category·scope 解析 / 别名分词 "a, b，c,," → [a,b,c] / 改名迁移 key·saved 翻转 / 冲突·拒绝文案与 saving·loaded 守卫
│   ├── datamanage/                 · 数据管理（设置→应用数据第二行；导出/导入单页 + 口令/预览/进度/重启；namespace com.mine.minechat.feature.datamanage；SAF 两段式，VM 只收流不持 Uri）
│       ├── build.gradle.kts         · [构建配置·不展开]（依赖 core:model/domain/designsystem + Compose/activity-compose/lifecycle/navigation3/coroutines/serialization/Koin）
│       ├── AndroidManifest.xml      · 声明 `RestartActivity`：`:restart` 独立进程 / exported=false / 不透明主题 / 独立 taskAffinity
│       ├── src/main/
│           ├── java/com/mine/minechat/feature/datamanage/
│           │   ├── DataManageUiState.kt · 模式机（Idle/ExportConfirm/ImportPassphrase/ImportPreview/Progress/Restart）+ 操作/进度/预估/预览/报告/一次性消息
│           │   ├── DataManageViewModel.kt · 导出/导入编排（estimate/peek/inspect/export/import + SAF Uri→流；错口令回口令态；NeedsRestart 回重启态；取消转 repository.cancel；internal setModeForTest = JVM 单测进场口〔生产不调用〕，299 行贴线）
│           │   ├── DataManageScreen.kt · 页面薄壳（CreateDocument/OpenDocument launcher + Snackbar/重启/进度/口令/预览弹窗；口令丢失不降级明文；133 行）
│           │   ├── AppRestart.kt · 启动 `:restart` 跳板后 500ms exitProcess（不再用 AlarmManager/PendingIntent）
│           │   ├── RestartActivity.kt · 独立进程可见跳板：等旧 PID 结束再拉起 MainActivity，绕过 Android 15+ PendingIntent BAL 限制
│           │   ├── component/DataManageContent.kt · 页面内容（SettingsPage + 单 CardGroup〔导出备份/导入恢复〕+ @Preview 空态；从 Screen 拆出守 200 软门）
│           │   ├── component/DataManageDialogs.kt · 导出预检（体积/加密/二次口令/明文红字）/导入口令/导入预览（红字）/进度（导出可取消）/重启
│           │   ├── navigation/DataManageRoute.kt · DataManageRoute（@Serializable data object NavKey）
│           │   └── di/DataManageModule.kt · dataManageModule：viewModelOf(DataManageViewModel)
│           └── res/values/strings.xml · 数据管理文案（标题/两行/范围/版本/口令/进度/错误/重启/报告）
│       └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│           └── java/com/mine/minechat/feature/datamanage/
│               └── DataManageViewModelTest.kt · JVM 可达子集单测 6 例：刷新成功报告过滤（lastReport=null）/ 部分报告透出 / estimate 失败保旧估值 + 错误透出 / dismissDialog 模式机（Progress 拒关·ImportPreview 复位清预览——Android 门内态经 VM 的 internal setModeForTest 进场，2026-10-21 起替代反射，改名随编译期检查）/ onExportClick→ExportConfirm / cancelOperation 转 repo.cancel + 「已取消」+ 消息一次性消费（export/import/inspect/口令主链在 SAF 门内，纯 JVM 不测）
│   └── home/                        · home 家族双页签容器（主页 + 设置两平级页签共用常驻悬浮底栏，设置主页无外层路由；聊天页双击输入栏居中胶囊进入——整页缩放转场，2026-10-19 + 圆自栏中切出、圆心钉聊天胶囊中心（缩放焦点即 + 中心），点 + 镜像回放回聊天页；同日③拍板底栏悬浮：内容全出血从栏底滚过、栏与 + 恒噪点颗粒面不走 haze；namespace com.mine.minechat.feature.home；见 HomeTab.kt / HomeScreen.kt）
│       ├── build.gradle.kts        · [构建配置·不展开]（依赖 core:model/domain/designsystem + androidx.activity.compose 供 BackHandler）
│       ├── AndroidManifest.xml     · 模块清单（空壳）
│       └── src/main/
│           ├── java/com/mine/minechat/feature/home/
│           │   ├── HomeUiState.kt   · 主页状态（data class：isLoading + todayTokens/totalTokens/todayMessages/totalMessages；isLoading 期间数字位显示占位 -- 不闪假 0）
│           │   ├── HomeViewModel.kt · 主页 VM（注入 UsageStatsRepository，init 一次性 viewModelScope.launch 拉快照后 _uiState.update——刻意不取 Room Flow：流式期每 chunk 更新行会触发全表 SUM 反复重算；VM 随 nav entry 重建即重拉；已知边界：停主页期间后台流式不实时刷新）
│           │   ├── HomeTab.kt      · ★ home 家族页签枚举（Home / Settings 两值）：页签状态存于 HomeScreen 的 rememberSaveable ⇒ 进 chat 时 home 出栈、状态随 nav entry 丢弃，再进恒全新 = Home；推设置子页时 home 留栈、状态被持有，返回原样恢复 = Settings
│           │   ├── HomeScreen.kt    · **home 页签容器**（2026-10-19 ③拍板改**悬浮盖板布局**）：Box 全幅内 = AnimatedContent 内容区 fillMaxSize 全出血铺到屏底（按枚举序左右滑，⚠ 两页各滑满全幅——离场右缘与进场左缘同进度拼接才零重叠、不可打折）+ HomeBottomBar 底部居中叠在内容之上吸底（⚠ 必须在滑动区外，否则两栏对滑；悬浮=复刻聊天页输入栏布局、明确不要 haze 透光）；settingsSlot 接缝多收 bottomOverlayInset: Dp（悬浮栏总高 = HomeDimens 栏高 64 + 导航条 inset，页签内容自垫滚动末端内衬）；BackHandler：设置页签系统返回先切回主页页签；**settingsSlot = 架构接缝**：禁止互依赖、由 app 壳注入；点 + = 出栈回聊天页（转场 = app 壳 HomeZoomPane，本页零转场感知）
│           │   ├── HomeDimens.kt    · ★ feature 级尺寸（跨文件共享）：homeBottomBarHeight = 64dp（悬浮底栏内容高，不含导航条 inset）——页签内容滚动末端内衬的基准量；⚠ 改它必须重算 + 圆心 46dp 锚（见 HomeBottomBar.plusCenterLift）
│           │   ├── component/       · 主页私有子组件（§1 两次法则：暂无第二消费方，不上提 designsystem）
│           │   │   ├── HomeDashboard.kt · ★ 主页页签内容：品牌标题 MineChat（headlineMedium + Bold，跟主题字体）+ HomeStatsPanel；吃 statusBarsPadding()（底栏在容器末位、与状态栏无关）；只画主页单页签，零底栏/零转场感知
│           │   │   ├── HomeStatsPanel.kt · ★ 主页统计面板（单文件）：HomeStatsPanel（根 Row：大气泡+两小气泡）+ HomeTokenHero（今日用量 displaySmall + tokens + 累计行）+ HomeStatChip（小气泡×2，图标 AppIcons.Chat_Send）+ statNumberText（占位 -- / CompactNumber）；同色系：surfaceContainerHigh 素底、标签/单位 onSurfaceVariant、数字 primary；尺寸私有常量
│           │   │   └── HomeBottomBar.kt · 悬浮底部导航栏三槽位（常驻壳：滑动区外恒定不动、2026-10-19 ③起叠在页签内容之上〔悬浮盖板，内容全出血从栏底滚过〕；左右槽 = selectedTab 高亮+可点，页签间唯一进出通道）：①房子（切主页，选中 primary/否则 onSurfaceVariant）②中间 + 独立圆（2026-10-19 用户拍板自栏中「切」出三步落地：圆升为栏层之上独立节点——48dp 磨砂颗粒面〔surfaceStylePack(false).composer 槽，haze 源码提取噪点、无透光采样，恒颗粒不随玻璃开关〕+ primary 图标，圆心钉聊天页双击胶囊中心〔导航线上方 46dp = 栏中心 32 + 上抬 14〕——整页缩放焦点即 + 中心，转场数学零改动；栏上缘**网兜曲线**〔等距缝环因上缘被弦切成左右直角被否〕：两翼贝塞尔切线下潜 + 与圆恒 5dp 的 90° 兜弧、整条边界切线连续零尖角；栏面走 bottomBar 槽 Grain 配方〔surfaceContainer 实底 + softNoise 颗粒 + 发丝描边，经 surface() 收口〕、形状 = 私有 HomeBarCradleShape（网兜几何转 Shape 交 clip/描边装配），不再离屏 Clear 挖环；几何预览 = design/demo/Home底栏加圆网兜曲线预览.html；点击 = 出栈回聊天页，与页签无关；转场 = HomeZoomPane）③设置（同款）；同构抽私有 RowScope.tabSlot + HomePlusCircle / HomeBarCradleShape；⚠ 底色身份刻意保留 surfaceContainer——页面底浅一档让其显形（颗粒面上身份不变）
│           │   ├── navigation/HomeRoute.kt · HomeRoute（data object，主页路由；进出场 = nav3 一等路由页 SinglePane，⚠ 不可再当覆盖层渲染——同路由双用即「Key HomeRoute was used multiple times」崩溃；缩放/淡入由 app 壳 HomeZoomPane 按本页在场度演：自胶囊锚点 0.72 长出 + 快速淡入、离场镜像回放，锚点由 chat 胶囊经 LocalHomeZoomAnchor 上报）
│           │   └── di/HomeModule.kt · homeModule：viewModelOf(HomeViewModel)（VM 的仓库构造参数由 Koin 自动解析，仓库注册在 RepositoryModule）
│           └── res/values/strings.xml · 主页文案（home_tab_*：主页/新建/设置 + home_title「MineChat」品牌标题（translatable=false）+ home_stats_*：今日用量/tokens/累计/今日消息/累计消息/占位）
│
├── core/                           · ④ 横向共享层（12 子模块：model / domain / database / datastore / network / tools / knowledge / workenv / renderengine / highlight / repository / designsystem）
│   ├── model/                      · 领域模型（纯 Kotlin · java-library，零 Android 依赖）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── src/main/java/com/mine/minechat/core/model/
│   │       ├── ColorMode.kt        · 颜色模式枚举（System/Light/Dark）
│   │       ├── CustomTheme.kt      · 自定义主题（id/名称/色数模式 ThemeColorMode/规范 ThemeSpec/风格 ThemeVariant（仅一色）/种子色列表/对比度 contrastLevel + 明暗两套 48 槽冻结色板，@Serializable；含创建模板工厂）
│   │       ├── CustomFontGroup.kt · 自定义字体组（id/名称/latinPath 英文槽/cjkPath 中文槽，@Serializable）
│   │       ├── ThemeSettings.kt    · 主题设置模型（colorMode/themeId/dynamicColor/customThemes）
│   │       ├── StartupSnapshot.kt  · 冷启动预填快照：模型/助手/会话三指针 + restoreLastSession 开关的 SP 镜像同步读结果，供 ChatSelection 构造期首帧预填；默认全空+开关开，权威源仍 DataStore
│   │       ├── EffectSettings.kt   · 特效设置模型（avatarSurge 头像涌动/messageAnimation 过渡动画/inputBlur 输入框毛玻璃/bubbleBlur 聊天气泡毛玻璃/sidebarMode 侧边栏模式）
│   │       ├── PreferenceSettings.kt · 偏好开关模型（渲染/交互/展示/功能组）：markdown·latex·html·mermaid·richHtml 与展示组已接渲染链路（mermaid/richHtml = 富内容 A/B 门，出厂双关 = 待裁 #6），restoreLastSession 已接启动恢复链，其余开关仅落盘未消费
│   │       ├── UserProfile.kt        · 用户档案（名称+头像+persona）；home 设置页签用户头/用户消息头部/用户资料页消费；persona = {{persona}} 宏数据源
│   │       ├── AssistantHeaderDisplay.kt · 「助手头像显示」二选一枚举（Assistant 助手 / Model 模型）
│   │       ├── SidebarMode.kt      · 「侧边栏模式」二选一枚举（Overlay 覆盖默认 / Push 挤压）
│   │       ├── FontSettings.kt    · 字体设置模型（fontGroupId 选中 id + customFontGroups 自定义字体组列表，供 chat 正文渲染解析 FontFamily）
│   │       ├── ChatMessage.kt      · 聊天消息（ChatRole + List<ChatMessagePart> + 树字段 parent/swipe/version + usage「本次生成累计」/ lastUsage「最后一轮真实值」/ stats）；⚠ ChatRole 枚举名是落库契约（message.role 列存 .name），改名须配存量行改写（预览期可直接清库），ChatRoleContractTest 钉死
│   │       ├── ChatMessagePart.kt  · 消息内容块 sealed（Thinking/Text/Tool/Image/Document/Summary）；思考块唯一来源 = 上游原生思考字段（ChatStreamEvent.ThinkingDelta），正文即正文不做推断性改写；Summary = 真树一等节点：所在消息 role 恒 Assistant 且唯一 part，树上插在折叠段末条之后并把后续重挂到自己名下，「折叠」只体现在读取窗口 ChainWindow；⚠ modelId 不在 part、落 message.model_id
│   │       ├── ModelInfo.kt        · 模型信息（id=UUID 主键 / wireId=请求用模型名 / providerId=身份 FK / providerName=仅展示 + 名称/类型/输入·输出模态/能力 + ModelType·Modality·ModelAbility 枚举 + contextTokens 模型级上下文窗口（纯数字，0=未手填；消费方 = 压缩分母与工具循环预算，经 `TaskModelResolver.chatWindowTokens` 解析——未手填回落 `DEFAULT_CONTEXT_TOKENS` = 262000，模型行不存在才为 0）+ `chatSelectable()` 列表扩展 = 聊天侧三弹层可选清单统一判据（只留 CHAT；名字解析必须仍用全量）+ `displayName` 计算属性 = 显示名唯一口径（name 空白回落 wireId，模型名解析消费点共用））
│   │       ├── Provider.kt         · 提供商（名称/API 格式（**创建即定型、不可切换**）/单份 BaseUrl·Path·ApiKey 共用/启用 + ProviderType 枚举含各类型默认地址/路径）
│   │       ├── Assistant.kt        · 助手模型（名称/头像/系统提示词/绑定模型/背景/流式/温度/Top-p/**思考配置 Map<ProviderType, ThinkingConfig>**（按 API 协议各一份，缺键=该协议未配置 ⇒ 读取侧 `forType` 回退协议默认；**绝不把默认写进此字段**，否则后续修正默认模板对存量助手失效）/ST 绑定段——**promptMode 注入模式（路线唯一权威，默认 SIMPLE）** + presetId + 世界书/正则开关与引用 + knowledgeBaseId 知识库软引用 + workenvId 工作环境软引用 + imageModelId 生图模型软引用（''=未绑定，2026-10-18 图片生成 M1；删模型/删提供商由 clearOrphanModelRefs 主动清空、工具查到悬空报可读错误） + 压缩四项 compressModelId / compressTriggerPercent / compressKeepPercent / compressTargetTokens）；⚠ compressModelId ''=未配置⇒压缩不可用、取值经 TaskModelResolver 勿直读；compressTriggerPercent 0=关闭自动；保留段**不再是配置项**，按 token 累加算（compressKeepCount 与「保留 N 条」均不存在）；compressTargetTokens 生效值只由 CompressionPlanner.effectiveTargetTokens 一处解析；压缩取值域常量十一条落本文件（触发/保留各自 MIN·MAX·STEP + OFF + 两个默认档 + 摘要目标 MIN·MAX·DEFAULT）
│   │       ├── PromptMode.kt    · 注入模式枚举 SIMPLE/PRESET（**路线唯一权威**：SIMPLE=简单路线零注入、绑定不消费；PRESET=预设路线全开——铁律 st-boundary.md §1 第 5 条，方案 → design/功能/提示词模式路由/方案.md）+ `DEFAULT`=SIMPLE（**永久默认=保险丝，禁改**）+ `ofColumn` 库列解析（未知/空回退默认）+ `BUILTIN_PRESET_ID`（内置全局预设 id，读时回落落点）
│   │       ├── ThinkingConfig.kt   · 思考（推理强度）配置**按 API 协议各一份**（2026-10-13）：单份 = 请求体模板 + 档位表 ThinkingLevel + 选中位；renderBody 把任意 `$名称` 占位符替换为档位值（空值=null，非空=JSON 字符串·JsonPrimitive 转义），buildExtraBody 解析为 JsonObject（越界/非法 JSON/空模板容错回 null=不注入）；三份默认常量落本文件——OPENAI（`reasoning_effort: $think`，关闭("")/低/中/高）、GOOGLE（嵌套 `generationConfig.thinkingConfig`，thinkingLevel 默认("")/最小/低/中/高 **五档** + 字面 `includeThoughts: true` 恒发；仅 3.x+、不接 thinkingBudget；默认档不叫「关闭」因 3.1 Pro 关不掉）、CLAUDE（**adaptive 思考**：字面 `thinking:{type:"adaptive",display:"summarized"}` + `output_config.effort:$think`，**六档** 默认("")/低/中/高/极高(xhigh)/最大(max)；默认档渲染 null ⇒ 递归摘键 ⇒ 整个 output_config 被摘除 ⇒ 用模型默认强度〔多数模型 high，Opus 5.5/Haiku 5.5 为 medium〕；⚠ **绝不写旧形态** `type:enabled`+`budget_tokens`——4.7+ 收到即 400；4.5 及更早只认旧形态，按「支持最新的、老的让用户自己填」口径由用户改模板）；读取唯一入口 `Map<ProviderType, ThinkingConfig>.forType(type)`（缺键回退该协议默认）+ `forTypeOrDefault(type?)`（协议未知按 OpenAI 兜底）+ `ProviderType.defaultThinking()`
│   │       ├── ProviderResolution.kt · 「当前协议」解析 `providerTypeOf(modelId, models, providers)`：助手绑定模型 → 归属提供商 → ProviderType（思考按协议分家的三处消费点——请求侧 / 聊天配置区 / 助手思考子页——共用同一解析，杜绝页面显示与实际发出的参数不同源）；归属按 providerId 直取（providerName 只是展示字段）；返回 null = 未选/已删 ⇒ 调用方按 OpenAI 口径兜底
│   │       ├── TavernPreset.kt     · ST 预设（TavernPreset 头 + PresetEntry 明细〔**身份 = identifier**：ST 保留词或自建裸 UUID，无独立 id 字段〕 + PresetModelParams 采样包 @Serializable：采样 12 + 模板/实用提示词 11（companion DEFAULT_* ST 默认模板）+ squash；seed/n/stop/maxContext 等按产品裁剪不建模；对应 presets/preset_entries）
│   │       ├── WorldBook.kt        · ST 世界书（WorldBook 头 + WorldBookEntry 明细（含 caseSensitive/matchWholeWords = ST matchKeys 条目匹配选项）+ WorldInfoPosition 8 位注入点；ownerAssistantId 非 null=助手单内置书；enabled 休眠字段无 UI 不消费；对应 world_books/world_book_entries）
│   │       ├── RegexScript.kt      · ST 正则脚本（RegexScript + RegexScope 三来源 / RegexPlacement 生效位置 枚举；groupId 归属全局组；对应 regex_scripts）
│   │       ├── RegexGroup.kt       · 全局正则组（RegexGroup id/name/scriptCount；组概念仅 GLOBAL 作用域，成员走 regex_scripts.group_id，删组级联删脚本）
│   │       ├── ChatSession.kt      · 会话（id/标题 + assistantId/modelId/时间戳 + pinned 置顶 + parentSessionId 父会话标记〔子代理真会话〕+ originMessageId 出生锚〔v36 行随消息存亡，null=无锚永生〕+ promptMode 会话级注入模式覆盖〔null=继承助手，非 null=本会话自走一条路线〕）
│   │       ├── SessionTimeline.kt   · 会话时间线读取结果：messages=当前选中路径 + versions=每 id→同轮全版本 id；单事务一次读返回体（同快照，杜绝版本图脏读）
│   │       ├── ChatStream.kt       · 流式补全模型（**三协议通用扁平表，取并集**〔2026-10-13 用户拍板「表必须三厂商完全通用，各厂商拉自己要求的有效字段再组装」〕：PromptMessage(+PromptImage)/ToolCall/**NativeBlock**/ChatStreamRequest/ChatStreamEvent sealed）。PromptMessage 通用列 = role/texts/images/toolCalls/toolCallId/**toolName**（三家共有语义）+ **nativeBlocks**（某家专有且必须原样回传的块）+ **blockOrder**（assistant 回合内容块**原始顺序**，`List<BlockKind>`）；三家分开的理由：专有块塞进通用列会污染语义（Claude 的 thinking 既不是「文本」也不是「工具调用」），而并集口径要求不丢信息——**公约数口径会把 Claude 的签名直接切掉等于没修**；各 wire 格式只取自己 `NativeBlock.protocol` 那一份，故专有块绝不串味。**toolName 为何单列**（真机实证补）：[toolCallId] 是**调用 id**（`call_43493`），而 Gemini 的 `functionResponse.name` 要的是**函数名**（`get_weather`）——真机实证拿 id 充数即 400；两者语义不同不可互替；OpenAI 的 `tool_call_id` 与 Claude 的 `tool_use_id` 要的确实是 id，故只有 Gemini 读 toolName。**blockOrder 为什么必须存**：官方明令最新 assistant 消息内 thinking 块的序列须与模型生成时一致、**不得重排**，且思考块要与它当初伴随的 tool_use 一起回传——只按类型分组输出在交错回合下即改写序列 ⇒ 400；取值来源是 Claude `content_block_start` 自带的 index（协议原始位次，最精确），故由**格式侧**产出（ContentOrder 事件），编排侧只搬运；为空 = 无顺序信息，各格式按既有顺序拼。ToolCall 含 **thoughtSignature**（Gemini part 级签名，与 functionCall 同级，Gemini 3 对当前 turn 内每个 FC 强制校验、漏传 400；**真机实证并行时仅第一个 FC 带、第二个无**；OpenAI/Claude 恒 null——两家无此字段；**只活在一次生成的内存工具回环内、不落库**，因官方只校验当前 turn、历史 turn 不校验）。**NativeBlock** = 协议原生内容块（原样透传格子）：payload 是**未经解析的原始 JSON**，落表与出表都不改写（签名是加密串，任何再序列化/字段重排都可能破坏它，故只搬运不理解——对齐官方 SDK `content: response.content` 原样 echo）；protocol 标明产出方，各家只发自己那份；同样只在一次生成的内存回环内、不落库。ChatStreamRequest 含 extraBody：**当前模型所属协议**的思考配置渲染出的附加 JSON——`assistant.thinking.forType(provider.type).buildExtraBody()`，三协议 wire 体深度合并注入，片段内 JsonNull 键=摘键不发送〔嵌套层同样递归摘除〕）/ChatStreamEvent（含 **NativeBlockReceived**：专有块完整到达，供编排侧原样回传，**不参与渲染**——思考文本另由 ThinkingDelta 驱动 UI；**ContentOrder**：块序，Claude 才发；**BlockKind** 枚举 TEXT/TOOL/NATIVE）
│   │       ├── TokenUsage.kt       · 补全 token 用量（输入/缓存/输出，各 provider 归一）
│   │       ├── GenerationStats.kt  · 任务级生成统计（2026-10-17 统计栏改版）：GenerationStats（请求数/模型·工具耗时/TTFT 和与计数，气泡两块统计栏数据源）+ GenerationStatsCollector 纯函数收集器（轮边界打点：onRoundStart/onFirstToken 同轮幂等/onRoundEnd/onToolRun/onUsage → stats()/usage() 快照；token 求和写 usage 列「累计」新语义）
│   │       ├── McpServer.kt        · MCP 服务器模型（id/name/transport·SSE·HTTP·STDIO/url/command/args/headersJson/enabled）
│   │       ├── Tool.kt             · 工具声明（ToolDefinition name/description/inputSchema/source + ToolResultContent 结果〔text + isError + images 回显 URI 列表——图片生成 D6 双通道的展示通道，不回传模型；空列表 = 无媒体面〕 + ToolSource 枚举 LOCAL/MCP）
│   │       ├── KnowledgeBase.kt    · 知识库（RAG 形态 A：id/name + 检索配置五项——嵌入模型 id（必选软引用，""=未配置）/排序模型 id（可选，""=零调用）/topK(5)/threshold(0.5)/dimensions(null=请求体不传)；助手经 knowledgeBaseId 软引用换绑；对应 knowledge.db knowledge_base）
│   │       ├── KnowledgeDocument.kt · 知识库文档（一条 = 一个导入的 txt/md 文件：charCount/chunkCount + KnowledgeDocumentStatus 四态（PENDING/INDEXING/READY/FAILED）+ failReason；原文件不留存（拍板 4），正文全文来源在块里）
│   │       ├── KnowledgeSearchHit.kt · 检索命中（chunkId/docName/text/score，一次 search_knowledge 的一条结果）+ RerankHit（/rerank 精排单条：index 对应送排下标 + relevanceScore 降序取 topN）+ KnowledgeSearchResult（命中+诊断统计 embeddedCount/candidateCount/bestScore，空表时工具层三分：无已向量块/全部陈旧/低于阈值）
│   │       ├── WorkEnv.kt          · 工作环境（M1 文件面）五模型：WorkEnv(id/name/时间戳，meta.json 的 domain 投影——文件系统即真相无 Room 桶) + WorkEnvFileEntry(name/relPath 相对工作区根/isDirectory/size/lastModified) + WorkEnvStats + WorkEnvFileText(truncated 截断标志) + WorkEnvCapability(能力档案：abi/ripgrep/busybox/jq/toybox/detail + M2 两字段 proot/rootfsStatus 默认值追加〔false/空串 = 未探测按不可用，M1 消费方零改动〕) + 常量 WORKENV_READ_MAX_BYTES=512K（读取上限唯一权威住 model——domain 接口默认参数要用而 domain 不能依赖 workenv；其余限额住 core:workenv WorkEnvLimits）；助手经 workenvId 软引用绑定；方案 → design/功能/workenv/方案.md
│   │       ├── LinuxEnv.kt         · Linux 环境（M2 L2 + M3 多容器）模型：LinuxEnvStatus 五态 sealed（NotInstalled / Downloading(percent，负值=不定量) / Extracting(entries) / Installed(image) / Broken(reason)——容器列表页与能力档案行唯一判据，RootfsDoctor 同款）+ RootfsImageInfo（+verified = 安装时 sha256 硬验过与否）+ ContainerInfo/ContainerState（容器登记条目投影 × 五态 = 容器列表页数据源）/ AddContainerResult；方案 → design/功能/workenv/M2方案.md §3.3 + M3方案.md
│   │       ├── Memory.kt          · 记忆域模型（→ design/功能/记忆/方案.md + M2方案.md + M3方案.md）：MemoryScopeType 三档（SESSION/ASSISTANT/GLOBAL）+ MemoryScope（id：GLOBAL 恒空串；companion 三工厂 global()/session()/assistant()）+ MemoryFile（content=frontmatter+正文全文〔模型读写真身〕+ title/description/aliases/body 实现层解析字段 + version=SHA-256 前 12 hex 乐观锁；MAX_BYTES=48K 唯一权威住 model）+ MemorySceneCard（锚版本）+ MemoryWriteResult 三态（Success/Conflict 附 current/Rejected）+ MemoryConsolidationRun/MemoryConsolidationStatus（M3 随沉淀改名；status.progress = D13 运行中进度行，非运行态 null；run.usage = T2 token 账）
│   │       ├── Subagent.kt         · 子代理域模型（T4 旧桶时代遗物，真会话化后**零引用候命死代码**——删除待用户明令）：SubagentSession/SubagentMessage/SubagentStatus
│   │       ├── TodoList.kt         · 任务清单域模型（工具异步 T2）：TodoStatus 三态（PENDING/IN_PROGRESS/COMPLETED）+ TodoItem（text/status）——会话级内存清单，零持久化
│   │       ├── Schedule.kt         · 定时唤醒域模型（工具异步 T3）：ScheduleKind 四态（ONCE/DAILY/WEEKLY/CRON）+ Schedule（id/sessionId/message/kind/runAt/timeOfDay/weekdays/cron/createdAt/lastFiredAt/enabled）
│   │       ├── StorageStats.kt     · 数据占用快照（文本字节/图片·文件磁盘大小 + AssistantUsage 每助手聚合）；⚠ textCharCount 口径 = Unicode 码点（SQLite LENGTH 语义，astral 字符计 1）
│   │       ├── UsageStats.kt       · 主页统计快照（今日/累计 token + 今日/累计用户消息数；一次性聚合非实时流，Long 防溢出）；token=SUM(prompt)+SUM(completion) 且 cached 不并入、不按 is_selected 过滤；消息数只算 role 用户且 is_selected；权威定义 → design/功能/主页统计/方案.md §4
│   │       ├── cache/SynchronizedLruCache.kt · 纯 Kotlin 有界 LRU 原语（core/feature 两侧唯一实现）：LinkedHashMap(accessOrder=true) + removeEldestEntry + synchronized(store) 单锁；get 也刷新新鲜度；require(maxEntries>0)；不用 android.util.LruCache——local test 是空壳 stub 测不了逐出；无锁主线程变体见 feature/chat/LruMap.kt
│   │       ├── log/MineLog.kt      · 进程级日志汇点（预期内失败唯一落点）：w/e 两级 + install(Sink) 装配；缺省空实现 ⇒ JVM 单测零副作用（全仓未开 returnDefaultValues），Android 侧由 app 壳装到 android.util.Log；热路径成功分支禁调
│   │       ├── log/ProbeGate.kt    · 取证探针全局唯一开关（2026-10-16 用户令：全仓只此一闸、默认关）：ON 一值两层接入——发射层（app 壳按关态 MineLog.silence 静默 4 个取证标签：RichRepro/GeoProbe/ThinkProbe/RichPerf）+ 直连层（裸 Log.d 工具执行·latex 失败 + 混在契约标签下的反查零候选/B 系列读数行内判闸）；**机械层已退役**〔2026-10-18 十八拍结案：UI 帧滚动几何族整体拆除（StreamProbe/ThinkingProbe/ThinkingTimeline/FrameGeometryProbe+Host+Ime/FrameJankProbe 及全部挂点）；现役测量工具 = RichPerfProbe（P1 正文构建）+ BodyBuildProbe（大段 Text 测量），内部自闸 ON〕；契约失败收容/AppNav 哨兵/功能性探测量（RichVisualGate 视觉就绪探测、B 复量确认轮、REPAIR_VH_JS 兜底修复）不在管辖
│   │       └── NetworkLogEntry.kt  · 网络抓包条目（方法/URL/请求头·请求体/状态码·响应头/耗时/错误）
│   │   └── src/test/java/com/mine/minechat/core/model/
│   │       ├── ThinkingConfigTest.kt · 思考配置 JVM 单测（gradlew :core:model:test；JUnit5 17 例：关闭档→JsonNull / 非空档→字符串 / 任意 `$名称` 占位符 / 引号·反斜杠转义 / 非法模板·顶层非对象→null / 越界选中位容错 / 预览文本 / 嵌套对象模板 + **三协议默认**〔OpenAI 顶层 reasoning_effort 且默认关闭；Gemini 默认档不发 thinkingLevel 但恒带 includeThoughts、五档且无「关闭」档名、选中档出小写枚举值；Claude 空模板零注入〕 + **读取回退**〔缺键回落协议默认 / 有配置不回落 / 协议未知按 OpenAI 兜底〕）
│   │       ├── ChatRoleContractTest.kt · 角色枚举名契约单测：钉死 ChatRole.User.name=="User"、Assistant.name=="Assistant" = message.role 列存量行字面量（枚举改名会让新旧行字面量失配⇒统计静默归零，只有钉值能防）
│   │       ├── cache/SynchronizedLruCacheTest.kt · LRU 原语 7 例（与 main 侧 cache/ 同包）：逐出顺序可断言 / get 保活（命中即刷新新鲜度）/ 容量上界 / clear+size / 非正容量抛 IllegalArgumentException / 并发冒烟 4×500 / 容量 1
│   │       └── LinuxEnvContractTest.kt · M2 契约默认值 3 例：M1 旧构造形态不写 proot/rootfsStatus 取保守默认〔false/空串〕/ RootfsImageInfo 三非核心字段有默认 / LinuxEnvStatus 五态构造与数据相等——钉死「默认值加字段 ⇒ M1 消费方零改动」兼容口径
│   │       └── GenerationStatsCollectorTest.kt · 统计收集器 9 例（2026-10-17 统计栏改版）：请求数含重试轮 / TTFT 同轮幂等 / 逐轮各记 / 失败轮不进分母 / 模型·工具耗时各自累计 / token 三项跨轮求和 / 无回报保持零 / 快照只读
│   ├── domain/                     · 业务引擎 + 仓库接口（纯 Kotlin · java-library · 依赖 core:model）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── src/main/java/com/mine/minechat/core/domain/
│   │   │   ├── repository/         · 仓库「接口」（只定义不实现，实现见 core/repository）
│   │   │   │   ├── SelectionStore.kt · 当前选中接口（DataStore）：modelId/assistantId/sessionId Flow + 对应 setter + setAssistantAndSession 双键一次写齐（单次 edit + 单次镜像提交 ⇒ 防跨助手串台）+ startupSnapshot() 同步读 SP 镜像（非 suspend，首帧预填）+ syncStartupMirror() 权威回填（BootstrapService 冷启调用）；会话指针持久受 restoreLastSession 设置门控
│   │   │   │   ├── TodoListStore.kt · 任务清单内存态（T2）：按会话 id 隔离的 `MutableStateFlow<List<TodoItem>>`（同会话引用稳定）+ replace 整表替换 + clear；**零持久化**（进程死即失）；写入 = todo_write、读取 = 聊天页进度卡
│   │   │   │   ├── ScheduleMath.kt · 定时唤醒时间计算（T3 纯函数）：ONCE/DAILY/WEEKLY 直算 + CRON 五字段子集（*/数字/a-b/列表/步长，逐分钟扫描上限一年）+ parseTimeOfDay/parseDateTime/format/weekdayName；非法 = null
│   │   │   │   ├── ScheduleRepository.kt · 定时唤醒仓库接口（T3）：all/get/add/update/delete；实现 = JSON 文件（filesDir/schedule/schedules.json，零 DB 迁移）
│   │   │   │   ├── SettingsRepository.kt · 个性化设置接口：themeSettings/effectSettings/preferenceSettings/userProfile/fontSettings Flow + themeSettingsSnapshot()/userProfileSnapshot()/effectSettingsSnapshot()/preferenceSettingsSnapshot() 首帧同步快照四口（均读 SP 镜像非 suspend；特效/偏好两口 2026-10-14 增——重进首帧不闪默认态/富路由门不误判）+ 主题/特效/偏好/用户名头像用户设定/字体组 set 方法 + crashAutoLogEnabled 崩溃常开日志开关（Flow + set，兜底调试页）
│   │   │   │   ├── ProviderRepository.kt · 提供商接口：providers Flow + getById + upsert/delete/reorder（拖拽排序；身份定位一律 id，无按名查找 getByName）
│   │   │   │   ├── ModelRepository.kt · 模型接口：models Flow + getByProvider(providerId)/upsert/delete（upsert：id 空=新挂载，按 (providerId, wireId) 查重铸 UUID 主键）
│   │   │   │   ├── AssistantRepository.kt · 助手接口：assistants Flow + assistantsSnapshot 同步快照（热流当前值，暖进程首帧 initial 用）+ assistantsNow 直查库真值（suspend 单查绕过 Flow；「刚写完就要读」的路径专用——首启播种后兜底读 Flow 快照会拿写前旧值，2026-10-15 真机定罪）+ upsert/delete
│   │   │   │   ├── SessionRepository.kt · 会话接口：observeByAssistant（侧边栏，排除子会话）/observeChildren（子代理面板，真会话化）/getById/observeById/upsert/delete(单个·批量，删父级联删子)/setPinned(单个·批量)/rename/touch/**sweepOrphanChildren（v36 孤儿扫除：锚悬空的子会话行删除；删消息后 + resetAfter 后 + 启动三路触发）**
│   │   │   │   ├── MessageRepository.kt · 消息树接口：getTimeline（单事务读时间线+版本图）/hasAnyMessage/appendUser/seedGreeting/appendAssistant/regenerate/versionsOf/selectVersion/delete/insertSummary（插摘要行 + foldedToId 孩子改挂摘要名下；四条门卫任一不满足即抛）/unfoldSummary（逆操作；⚠ 绝不复用 delete——CASCADE 会删折叠点后整段下游）；appendAssistant/regenerate 带 lastUsage（末轮真实 usage，2026-10-22 上下文环）
│   │   │   │   ├── ChatStreamRepository.kt · 流式补全接口：stream(request) → Flow<ChatStreamEvent>
│   │   │   │   ├── RemoteModelRepository.kt · 远端模型目录接口：listModels(provider, forceRefresh=false) → List<ModelInfo>；契约含进程内结果缓存——默认走缓存、forceRefresh 跳过并覆盖（UI 刷新按钮专用）、缓存键含格式/地址/密钥指纹 ⇒ 改配置即 miss、失败不回退过期值、返回值视为只读
│   │   │   │   ├── StorageStatsRepository.kt · 数据详情占用接口：computeStats() → StorageStats（进入页面时一次性计算）
│   │   │   │   ├── UsageStatsRepository.kt · 主页用量统计接口：load() → UsageStats；⚠ 一次性快照非 Flow——流式期每 chunk 更新 message 行会让失效通知触发全表 SUM 反复重算（主页每次进入都是新 nav entry，VM 重建即重拉）；与 StorageStatsRepository 职责不同互不复用：那个算存储占用字节，本仓库算 token 用量与用户消息条数
│   │   │   │   ├── McpServerRepository.kt · MCP 服务器接口：servers Flow + getById/upsert/delete
│   │   │   │   ├── ToolDescriptionRepository.kt · 工具描述覆盖接口：overrides Flow（工具名→描述）+ setOverride(toolName, description)
│   │   │   │   ├── ToolSettingsRepository.kt · 工具级配置接口：hanimeCookie Flow + setHanimeCookie + mcpLongTaskServerIds/setMcpLongTask（「长时任务运行」的 serverId 集合；本地工具组自身持久化设置，后续工具组配置在此扩展）
│   │   │   │   ├── PresetRepository.kt · 预设接口：presets Flow + getById/upsert/delete（ST 组装管线消费；身份定位一律 id，无默认预设概念——未绑定预设走原生简单路线）
│   │   │   │   ├── WorldBookRepository.kt · 世界书接口：globalWorldBooks Flow + ensurePrivateBook（助手单内置书：有则取第一本/无则自动建）+ getById/getByIds/getPrivateForAssistant/upsert/delete（ST 组装管线，无 observeByOwner）
│   │   │   │   ├── RegexRepository.kt · 正则接口：globalScripts Flow + observeByOwner/observeByPreset/observeByGroup（管理 UI 反应式）/getByPreset（组装·导出·复制一次性取）/getById/getByIds/getPrivateForAssistant/upsert/delete（ST 组装管线）
│   │   │   │   ├── RegexGroupRepository.kt · 全局正则组接口：groupsWithCount Flow + getById/create/rename/delete（删组级联删组内脚本；组制仅全局级）
│   │   │   │   ├── NetworkLogRepository.kt · 网络抓包接口：entries Flow（新请求在前）+ clear（实现在 core/network debug/NetworkLogStore）
│   │   │   │   ├── KnowledgeBaseRepository.kt · 知识库接口：knowledgeBases Flow + getById/upsert/delete（删库级联删文档与块；助手软引用——删库不动绑定列，实现见 core:knowledge）
│   │   │   │   ├── KnowledgeIndexRepository.kt · 知识库索引接口：documents(kbId) Flow + importFile(kbId,fileName,mime,bytes)（失败=FAILED+failReason 不抛）/retryDocument/deleteDocument/search(kbId,query)→KnowledgeSearchResult（命中+诊断统计；查询向量化失败抛可读异常，工具层转错误文本）/rebuild(kbId)/staleCount(kbId)（实现见 core:knowledge）
│   │   │   │   ├── EmbeddingRepository.kt · 文本嵌入接口：embed(provider,modelName,texts,dimensions?) → List<FloatArray>（OpenAI 兼容 /embeddings，顺序一致；批量 ≤64 由调用方控制，实现见 core:network）
│   │   │   │   ├── RerankRepository.kt · 排序精排接口：rerank(provider,modelName,query,documents,topN) → List<RerankHit> 降序（可选增强——失败调用方降级纯向量结果，实现见 core:network）
│   │   │   │   ├── ImageGenerationRepository.kt · 生图接口（2026-10-18 图片生成 M1，仓库接口第 17 个）：generate(provider,modelName,prompt) → ByteArray 图片字节（OpenAI 兼容 POST {base}/images/generations 恒两键 {model,prompt}；b64 直解码 / url 经同一 client 下载——签名 URL 有时效拿到字节才算成功；失败抛可读异常由工具层转 ❌ 文本，实现见 core:network）
│   │   │   │   ├── WorkEnvRepository.kt · 工作区接口：workEnvs Flow（createdAt 倒排）+ getById（meta 损坏=null）/create(id=UUID)/rename/**setRootfsId/getRootfsId（M3 容器绑定读写两腿：''=跟随默认，不校验目标在装——悬空由 shell 前置报错）**/delete（递归删整目录，不回清助手绑定列）；助手软引用——删工作区不动绑定列，工具查不到报「已删除」（实现见 core:workenv）
│   │   │   │   ├── WorkEnvFileRepository.kt · 工作区文件面接口（用户侧：浏览/预览/导入/导出/统计/能力档案；AI 八件套工具不经本接口直走引擎，两面共用同一 PathGuard 与限额）：listDir（500 截断）/readText（512K 截断 truncated）/importFile（20M 上限、同名 (1) 后缀，返回实际落位路径）/delete/exportZip（files/ 子树整包）/stats/capabilities（suspend+IO 调度——首调真 exec 数枚进程，绝不可主线程即取）；越界/非法路径 = null/false 绝不抛异常（实现见 core:workenv）
│   │   │   │   ├── LinuxEnvRepository.kt · 容器接口（M2 落地 → M3 多容器扩容，仓库接口第 16 个）：containers 流（登记条目 × 五态）+ defaultContainerUrl（添加弹窗占位符/空输回退）+ addContainer（URL 对齐官方 ⇒ 条目对齐内置 id）+ install/reinstall/uninstall(imageId)（null=成功，非 null=可读错误文本）+ removeContainer（仅自定义条目）+ imageInfo(imageId)；镜像口径 = 内置官方条目硬验 + 自定义条目 sha256 可选（空=未校验装标红，M3-D1）（实现 LinuxEnvRepositoryImpl 见 core:workenv linuxenv/；口径 → M3方案.md §3.2/§3.3）
│   │   │   │   ├── MemoryRepository.kt · 记忆仓库接口（四元组定位 scope+category+name：文件库 content 层 write/replace/append/delete + updateFileFields 字段层〔带重命名语义，锁内写新删旧〕+ 会话清理 + 沉淀历史 runsFlow/clearRuns）
│   │   │   │   └── AttachmentRepository.kt · 附件垃圾回收接口：clearPending()（待发目录整目录盲删——按定义那里的文件不被任何消息行引用）+ sweepOrphans(keepYoungerThanMs)（已发目录「目录枚举 − message_part 引用集」差集清扫；⚠ 引用集必须单表无 JOIN 查询——JOIN 会缩引用集删活文件）；年龄闸 5min（挡「改名完成但行未落库」，promote 后须 setLastModified）；目录名常量 UploadDirName/PendingDirName
│   │   │   ├── attachment/         · 附件路径工具（纯 JVM，无 Android 依赖）
│   │   │   │   └── AttachmentPaths.kt · localPathOf(url)：落库 url（Uri.fromFile 的 file:// 形态，含百分号转义）→ 本地绝对路径；⚠ 用 java.net.URI 而非 URLDecoder——「+」在物理名里合法，URLDecoder 会解成空格 ⇒ 差集判定误判成孤儿删掉活文件；非 file 协议返 null；URI 解析失败退回裸剥前缀（宁可少收一个垃圾，不可误删一个真文件）；单测同模块同包（AttachmentPathsTest 6 例）
│   │   │   ├── tool/               · 工具「接口」（本地/MCP 统一抽象，纯 JVM）
│   │   │   │   ├── Tool.kt         · 单个工具：definition(ToolDefinition) + suspend invoke(JsonObject) → ToolResultContent
│   │   │   │   ├── ToolCatalog.kt  · 工具目录：all()/findByName(name) + refreshMCP(serverIds)/bindingTools(本地组, mcp 服务器 ids)
│   │   │   │   ├── ToolDispatcher.kt · 工具调度：dispatch(name, args) → 命中 invoke，未命中返回错误文本
│   │   │   │   ├── McpToolRegistry.kt · MCP 工具注册表接口：connectionStates StateFlow + check/listTools/cachedTools/cachedToolCounts（按服务器计数）/invalidate + McpConnectionState(Idle/Checking/Connected/Failed)
│   │   │   │   ├── ToolApprovalGate.kt · 工具审批闸门（M2-D2/D10）三件：ToolApprovalDecision 三选枚举（ALLOW/ALLOW_PROCESS 进程级放行记忆只住内存/DENY 回 ❌ 可读文本）+ ToolApprovalRequest 待审批卡（id/envId+toolName=放行键/displayText 命令原文/createdAt 排队）+ ToolApprovalGate 接口（pending Flow 队首弹窗、awaitApproval 挂起点=取消传播点〔停止生成即撤卡〕、resolve 已撤卡静默忽略）；挂起点 = 工具 invoke 内部 ⇒ ChatGenerationRunner/ToolDispatcher 零管线改动；实现 = core:workenv WorkEnvApprovalGate、UI = feature:chat ShellApprovalDialog + ChatScreen ShellApprovalMount 接线（均已落地，审批链闭环）
│   │   │   │   ├── AgentSessionContext.kt · 派发上下文（归属修正 2026-10-22）：协程上下文元素 (sessionId, replyId)=「本轮生成在哪条会话干活 + 终稿是哪条消息」——agent_run/agent_send 的父归属与出生锚从这里读，不读全局选中（切会话串台/孙代冒充兄弟两案真因）；主聊天 = 发送/重生成入口 withContext 包裹、子代理回环 = TaskAgentSpec.toolContext 携带；回退全局选中仅保直调面（带 MineLog 哨兵）
│   │   │   │   ├── SubagentLiveBus.kt · 子代理实时总线（真会话化 2026-10-22；修一/修三同日扩容）：live 按 subagentId 分槽（parts 步边界快照 + reasoning/text 增量缓冲 + **reasoningStartedAt 段起点**〔计时行〕+ **runningTool 执行中工具行**〔pushRunningTool：起跑 running / 结果原位转完成；步边界由快照接管〕）+ runningIds 运行集（agent_send 拒并发 + 面板状态行）；单测 SubagentLiveBusTest 4 例
│   │   │   │   ├── AgentEventBus.kt · 后台事件总线（T6 事件喂回，进程级 SharedFlow）：后台作业/子代理收尾投事件，消费方 AgentEventWiring 以显式消息喂回会话；容量满静默丢（事件不是真相，面板/文件仍是）
│   │   │   │   └── ToolGroups.kt   · 本地工具组 id 常量（KNOWLEDGE_TOOL_ID="knowledge" + WORKENV_TOOL_ID="workenv" + IMAGE_TOOL_ID="image" + MEMORY_TOOL_ID="memory" + AGENT_TOOL_ID="agent"〔子代理 agent_run，D14〕+ **TODO_TOOL_ID="todo"〔任务清单 todo_write，T2〕**，ToolDefinition.group/Assistant.localTools 共用语义；放 domain 因 feature:tools / feature:memory 分区页不能依赖实现模块 core:knowledge / core:workenv / core:tools / core:memory；显示名「RAG 搜索」「工作环境」「图片生成」「记忆」「子代理」是 UI 文案；workenv 八件套工具名全前缀 workenv_、记忆四件全前缀 memory_，防 bindingTools distinctBy(name) 吞撞名）
│   │   │   ├── task/               · 任务基建（非聊天任务：模型解析 + 定义 + 压缩引擎；纯 JVM，零 Room/Context）
│   │   │   │   ├── TaskModelResolver.kt · 任务级模型取值唯一入口（object）：compressModelId(assistant, globalDefault) = assistant.compressModelId.ifBlank { globalDefault }；chatWindowTokens(model) = **压缩分母**（★ 铁律：一切调用点走本入口，禁止直读 assistant.compressModelId / 就地映射 modelId→窗口）：模型存在且手填正数取用户值、未手填回落 `DEFAULT_CONTEXT_TOKENS` 262000、模型行不存在为 0（仅此时压缩不可用；手动自动都拦），不回落聊天模型；详见 design/docs/上下文压缩实现.md
│   │   │   │   ├── TaskDefinitions.kt · 任务内置常量一处收口：任务 id compress_history + 压缩提示词模板（[system]+[user: 历史文本]；⚠ 占位符只有 {{target_tokens}}/{{locale}} 与 {{user}}/{{char}}，不得含 {{history}} 字面量——它属 user 消息、不是模板）+ **FUSION_PROMPT_TEMPLATE**（多块融合模板，T3：六要素 + 去重合并 + 冲突以更晚为准 + 关键事实原样保留；占位符 target_tokens/locale 字面替换、不跑宏）+ SUMMARY_TARGET_TOKENS 出厂缺省（生效值经 CompressionPlanner 解析）+ 分块 256/下限 200/并发 4/超时 60s
│   │   │   │   ├── CompressionBudget.kt · 预算尺子（纯函数）：estimateTokens（CJK≈1 字/token、其余 4 字符/token）/estimateMessagesTokens/historyTokens = 主尺子（锚点 promptTokens + 锚后增量 + 本轮输入）；★ 口径 = 发送窗口非完整链——按 ChainWindow.foldStartIndex 切窗口（完整链会把已折叠历史重复计入 ⇒ 滞回退化）；⚠ promptTokens 含系统提示/世界书/角色卡固定开销 ⇒ 偏早触发；消费点 = 触发线比较与门禁 ④
│   │   │   │   ├── CompressionDecision.kt · 判定产物词汇表（只有枚举与数据类，判定算术不在此册）：Trigger（Auto/Manual，差别只在门禁）/ SkipReason 六值 / FoldPlan（折叠区 + 保留段 + 模型主键 + 生效摘要目标；applyTo 按 keepMessages.size 反推接缝并 require 接缝 id==foldedToId）/ Decision（sealed：Skip / Compress）
│   │   │   │   ├── CompressionPlanner.kt · 折叠规划器（口径 → design/功能/自动压缩/方案.md §3.3）：decide → Decision（见 CompressionDecision.kt）；顺序=契约：算边界→对齐→门禁③→④；rulerTokens(窗口,%) = 触发线/保留预算唯一算术入口；四门禁 = 未配压缩模型 / 未配分母 / 折叠区无真消息③ / 折了不值④；Manual 只豁免自动档开关与越线；effectiveTargetTokens = 摘要目标唯一解析点（clamp 200–8000）；接缝不匹配抛 ⇒ 降级
│   │   │   │   ├── ContextCompressor.kt · 压缩引擎（编排 + 查表 + 模板）：FoldPlan → 查表取模型（不回落聊天模型）→ 分块并发 + awaitAll；**多块路径 = 各块摘要 → 一次融合调用收口成一段最终摘要（T3，替代生拼；单块零增量；融合失败 = 整体失败）**；单块执行 = TaskAgentRunner 单发退化形态（红线 2/3 住 runner）；每块目标 = chunkTargetTokens（与折叠目标同源）；Semaphore(4) + 60s 整体超时（块 + 融合同包）；renderHistory（工具 part 不进文本）+ CompressionOutcome
│   │   │   │   └── agent/           · 任务代理底座（唯一运行时；方案 → design/功能/任务代理/方案.md D1–D13）
│   │   │   │       ├── TaskAgentSpec.kt · 一次任务代理的声明：seed 种子消息（零宏零管线）+ wireModelId/provider（解析归消费者 D6）+ tools（空=单发）+ maxSteps（1=单发）+ onProgress（D13 进度回调）+ **toolContext（归属修正 2026-10-22：工具执行协程上下文，runner 只透传不解读——子代理回环带 AgentSessionContext）**；TaskAgentProgress 三字段（步/工具名/结果原文——文件名解析归消费者 D1）
│   │   │   │       ├── TaskAgentResult.kt · 产出账目：TaskAgentResult（text/usage★必捞多步求和/steps）+ TaskAgentOutcome（Success / StepsExhausted / Failed〔reason 原文，包装归消费者〕）——失败语义归消费者壳 D5
│   │   │   │       └── TaskAgentRunner.kt · 唯一运行时（D1 薄约束：只管怎么跑）：流式 collect 四事件（TextDelta/ToolCalls/Failed/Done★usage）+ 工具回环 + 步数闸 + 进度事件（**三态：步始/工具起跑〔2026-10-22 修三，invoke 前发——执行中即显行〕/工具结果**）+ **toolContext 透传（工具执行 withContext 包裹，null=零开销）**；异常与取消**不吞**原样上抛；超时归编排层；单发（tools 空）忽略幻觉 ToolCalls
│   │   │   ├── consolidation/          · 记忆沉淀调度「接口」（M3 随 dream 改名；实现见 core:memory）
│   │   │   │   └── MemoryConsolidationScheduler.kt · 触发面六口（onTurnFinished 闲置 2 分钟·积压 6 轮即触发 / onConversationLeft / **onContextCompacted 压缩后第⑥触发〔T7〕** / onAppHidden / resumePending 启动补漏 7 天窗 / organize 手动档〔GLOBAL 全库 / ASSISTANT 该助手会话批 / SESSION 单会话〕）+ statusFlow；失败不自动重试（新轮次或手动才再触发）——→ design/功能/记忆/方案.md D5 + M3方案.md
│   │   │   ├── ChatSelection.kt    · 「当前选中」三指针态：selectAssistant 存旧取新（寄存表不落盘）；三写点收敛私有 setSession；restoreXxx 仅 BootstrapService 纯内存回灌；构造期快照预填 ⇒ 首帧即目标会话；selectSessionInAssistant = 深链唯一原子写入口；restoreAssistant 让位三态判据（2026-10-15 根治首启空助手卡死：空指针必灌/预填猜测可纠偏/用户确定意图不覆盖——selectionTouched 一刀切旧判据会把首启兜底也挡掉）；⚠ 去重基准与落盘队列住 SelectionWriter；单笔异常不终结循环不崩溃
│   │   │   ├── SelectionWriter.kt  · 选中落盘写者（internal，2026-10-15 自 ChatSelection 拆出——原文件撞 300 行硬门按铁律拆）：Channel 单消费者串行 + 同步 enqueue ⇒ 入队序即落盘序；同值去重基准 = persisted* 最近写盘成功值（StateFlow/镜像不可用，理由在 KDoc）；切助手候选会话归属校验在消费者内做（与其它写同序），失效回调主类撤表+精确撤销
│   │   │   ├── chat/               · 会话历史读取窗口（包 com.mine.minechat.core.domain.chat；锚 id 原语，压缩与分页共用）
│   │   │   │   ├── ChainPager.kt  · 消息时间线页界策略（object 纯函数；切片原语见 ChainWindow）：PAGE_SIZE=50 与 PAGE_CHAR_BUDGET=100k 先到者；单条超预算 ⇒ 独占一页（永不劈消息）；tailAnchor（整链一页装得下 ⇒ null = 全量驻留）/olderAnchor/startOf/normalizedAnchor（⚠ 陈锚归一化后必须回存）；⚠ 不做驱逐（链尾驱逐会静默改展示深度/{{lastMessage}} 宏/钉底语义）；详见 design/功能/消息分页/方案.md
│   │   │   │   └── ChainWindow.kt  · 选中链「锚 id 读窗口」唯一权威（object 纯函数）：foldStartIndex（最近摘要行下标；无摘要 = 0 = 全量；⚠ 取最新而非最早——压缩可嵌套）/window（越界 → 空表不夹取）/readFrom（含锚向后取；★ 锚不在链中返回空、绝不回落链头）/promptWindow（foldStartIndex 起的子表；无摘要 = 同实例零拷贝；ChatPromptAssembler 消费）；锚 id 而非 OFFSET——插删行会偏移错位；prompt 拼装与分页共用此界
│   │   │   ├── toolloop/            · 工具循环预算（包 com.mine.minechat.core.domain.toolloop；自 feature:chat 下沉，消费 task 压缩引擎 + 仓库设置接口 → design/功能/工具循环预算/方案.md）
│   │   │   │   ├── ToolLoopBudget.kt · 轮间预算纯函数（object）：估算器（增量优先 = 上轮真实 prompt+completion + 新增结果折算；chars/3 兜底）+ 触发线（窗口×0.8）+ KEEP_PAIRS=3 / TAIL_MESSAGES=8 常量 + 上下文超限错误关键词判别（三家文案并集）；动作编排在 feature:chat ChatGenerationRunner
│   │   │   │   └── ToolLoopCompactor.kt · 轮间瘦身（宿主 runner lazy 内联装配 ContextCompressor 超时 120s）：shrinkIfNeeded 两段式编排（清旧 → 仍越线 → 前缀摘要压缩，失败降级只清不压绝不阻塞生成）+ recoverFromOverflow（溢出恢复不判线直接清+压）+ 纯函数组 clearOldToolResults（只换 tool 结果文本为占位符，配对/nativeBlocks 一概不碰）/ splitForCompact（internal，保尾整对不切 + system 永不动）/ assembleCompacted；摘要模型 = 助手压缩模型优先否则聊天模型；in-loop 纯内存不动 DB；探针线经 MineLog（随迁移自直连 android.Log 换芯）
│   │   │   ├── assistant/          · 助手生命周期用例（包 com.mine.minechat.core.domain.assistant；自 feature:assistant VM 下沉的可测级联）
│   │   │   │   ├── AssistantCardImport.kt · 导卡建助手级联：AssistantCardMapper.fromCard 落助手（16 字段 + 本机壳 id/modelId）→ 内嵌书非空才建私有书（enabled=true）→ 内嵌正则逐条私有化；书/脚本 id 一律本机重生成（卡内 id 是 ST 本地 uuid，跨卡撞主键）；返回新助手 id 供跳转
│   │   │   │   └── AssistantDeletion.kt · 删助手级联（M2-5）：回落目标删除前 assistantsNow 直查库真值（防 Flow 异步重发射竞态选回已删 id）→ delete（仓库层 FK 级联删会话）→ 角色记忆域文件清理（runCatching 失败仅日志不阻断）→ 删的是当前选中则完整切换到回落目标（指针不悬空；无回落留待冷启兜底）
│   │   │   ├── greeting/           · 开场白播种域规则（包 com.mine.minechat.core.domain.greeting；懒播种两段式的域半段：自 feature:chat ChatGreetingSeeder 下沉的规则裁决，编排/投影/预热留 feature 侧）
│   │   │   │   ├── GreetingPreview.kt · 预览态值对象（不可变）：版本文本（首位 = 主开场白，其余 = 备用）+ 当前预览位；swiped 边界钳制 / edited 只改当前位，均返回新实例；空实例 = 无待发开场白（投影清气泡与落库拒播的统一判据）
│   │   │   │   └── GreetingSeeder.kt · 播种域用例（settingsRepo + messageRepo）：resolveGreetings 候选裁决（主开场白空 → 整组不播，备用非空也不播，对齐 MR；档案只在候选非空后取）+ 逐条独立宏解析（Default 纯 CPU，条内 setvar 不跨条污染；{{user}}/{{persona}} ← 档案，映射唯一出处 = AssistantCardMapper.macroContextOf）；persistPending 守卫先行（hasAnyMessage 旧会话拒播，先于错配重解析省一次解析）→ 错配按目标助手现场重解析 → seedGreeting 落库返回选中版本行 id（= 用户消息 parentId；selectedIndex 落库前钳界）
│   │   │   └── prompt/             · 提示词组装（ST 兼容语义；包 com.mine.minechat.core.domain.prompt）
│   │   │       ├── pipeline/       · ST 组装管线（对照 st_pipeline/assembler.py build() 十三步逐语义复刻，golden 单测 9 用例全链对 Python 逐字节验收；详见 design/功能/ST组装管线/方案.md）
│   │   │       │   ├── ChatPromptAssembler.kt · ST 组装聊天接线面（依赖纯 domain：仓库接口+管线+core:model；Koin 装配住 feature:chat ChatModule）：路线分叉（st-boundary.md）——presetId 绑定且解析得到→预设路线（世界书两级/正则三级/卡映射覆盖主槽）；其余→简单路线 buildSimple（助手级 systemPrompt 零注入、无回落）；{{user}}/{{persona}} ← 用户档案 + applyEditReceipt 编辑落库宏烘焙（正则不落库 → design/功能/编辑落库通道/方案.md）；历史段走 ChainWindow.promptWindow
│   │   │       │   ├── PromptBuilder.kt · 主编排 build() 十三步：卡校验→字段覆盖→宏上下文→CF 过宏→聊天历史（预喂 feedChat，正则宏钩子需见聊天状态宏）→世界书子链→预设展开→扩展提示词→聊天消息正则（ST 路由，macroEval ≡ ST engine.js:444）→最终宏→丢空→squash→采样+未替换宏（偏差见 KDoc）；buildSimple() = 简单路线薄委派（⚠ 与 build() 的 preset=null 裸卡回退是两条不同路）；详见 design/功能/ST组装管线/方案.md
│   │   │       │   ├── PromptRouteResolver.kt · 提示词模式路由唯一解析入口（object 纯逻辑，查库 IO 经 lambda 注入）：effectiveMode（生效模式 = 会话覆盖 → 助手 → SIMPLE）+ resolvePayload（PRESET 载荷三层下沉 会话→助手→内置默认预设，悬空引用=该层视为未绑定继续下沉、内置缺失=工程事故空注入 null，返回 Payload{preset, source: SESSION/ASSISTANT/BUILTIN} 供 UI 标「继承自谁」）；★ 与 TaskModelResolver 同款铁律——路线与载荷判定只准经它，禁止调用点直读 presetId 判路线
│   │   │       │   ├── PromptSimpleRoute.kt · 简单路线组装（公开入口 = PromptBuilder.buildSimple）：卡校验→字段覆盖→宏上下文→CF 过宏→历史→最上方一条 system（助手级系统提示，空则一条都不发）→历史行→最终宏→丢空→手动采样+未替换宏；★ 零注入是结构保证——不收预设/世界书/正则/扩展任何入参 ⇒ 预设展开/世界书子链/聊天正则/squash 物理上不可能发生；无预设 ⇒ 无预设采样档、不 squash
│   │   │       │   ├── PromptBuildSteps.kt · 管线低级步骤（build 与简单路线共用同一份实现，防宏接线漂移）：ROLE_* 角色常量 / HistLine / macroContextOf（宏上下文）/ cfOf（卡字段过宏）/ buildHist + wrap（聊天历史构造：nz → from_card 回落开场白 → strip 非空 → historyWrap）
│   │   │       │   ├── PipelineModels.kt · 数据契约：nz 换行归一 + CF_KEYS + PipelineCard（ST 键名 field/withField 访问）/ PipelineHistoryMessage / PipelineMessage / SamplingParams / PipelineConfig（cfg 六段合一，默认=配置.py 实配；手动采样三件套除外——默认 null=未设不进请求体，无兜底）/ PipelineResult
│   │   │       │   ├── PipelineWorldInfo.kt · 世界书子链（assembler 步骤 4 整段）：合并→位置覆盖→开关过滤→内容过宏→WORLD_INFO 正则（macroEval={eng.apply} 钩子 ≡ ST engine.js:444/:460）→递归激活→8 位分桶→BEFORE/AFTER 拼接→@深度分组→OUTLET 写宏引擎输出口
│   │   │       │   ├── PipelineRegexRouting.kt · 正则派发路由（ST 语义对拍）：按消息类型路由（USER_INPUT/AI_OUTPUT 只跑对应聊天位、WORLD_INFO 走世界书通道；系统块等零聊天正则）+ 深度窗口（latest = 1 闭区间）+ 短暂性四象限（纯显示皮跳过）+ disabled/placement 等过滤 + 显示镜像 displayApplies/displayVisible（⚠ 显示深度 latest = 0 别与提示词混）+ inDepthWindow（-1 = 不限深）
│   │   │       │   └── ChatInputMapper.kt · 聊天层输入输出转换（ChatViewModel 接线面）：historyOf/userInputOf（文本+图片拆分）/toPromptMessages（图片挂末条 user）/文件转文本模板；urlToFile 经 AttachmentPaths.localPathOf 解码（⚠ 裸剥前缀会把转义扩展名文档静默换成「文件不存在」，有测试钉死）；textOf 收 ChatMessagePart.Summary（摘要必须进 prompt）
│   │   │       ├── macro/          · ST 宏引擎（门面已换芯委托 engine/ 新引擎 = ST Macros 2.0 纯 Kotlin 移植；旧四件 = 死代码候命，生产引用归零，按用户裁决原样保留不删不动，删除待明令；详见 design/功能/新宏引擎接入/方案.md）
│   │   │       │   ├── TavernMacroResolver.kt · 宏门面：apply = buildEnv + 新引擎单次 evaluate（legacy 系钩子由引擎 POST/PRE 统一接管）/feedChat/findUnresolved/outlets + varLocal/varGlobal 变量仓库跨 apply 持久（同一组装流程共享同一实例）；{{input}} 经 dynamicMacros 覆盖注入 + nowProvider/random 可注入；旧引擎死代码候命簇生产不可达，仅为可编译保留
│   │   │       │   ├── MacroEvaluator.kt · 【死代码候命·生产零引用】旧单宏体求值（8 组约 50 宏：名称/角色卡/聊天/时间/变量/工具/状态/特殊；未知宏保留外层 {{}}、内层嵌套宏仍解析）；仅门面候命簇与 LegacyDualRunDiffTest 引用，原样保留，删除待明令
│   │   │       │   ├── MacroContext.kt · 宏上下文：18 基础键 + 扩展字段全带默认值（charDepthPrompt/firstMessage/maxContext/maxResponse/chatId/instruct(MacroEnvInstruct)/lastGenerationType 等；maxPrompt = maxContext − maxResponse）+ MacroChatMessage 历史条目（role/content + sendDate/swipes/swipeId 带默认值）
│   │   │       │   ├── Strftime.kt · 【死代码候命·生产零引用】旧 {{datetimeformat}} strftime 渲染（datetimeformat 走 engine/MomentFormat，本文件仅 MacroEvaluator 引用；原样保留，删除待明令）
│   │   │       │   └── engine/     · 新宏引擎 Macros 2.0（ST public/scripts/macros/engine 移植，手写词法/解析，零第三方依赖；golden 活体重录 + derive 逐字节 + domain 全量三门对拍；⚠ java.util.regex 对「量词组+择一」编译为递归 Loop 会爆栈——词法 Plaintext 与 POST legacy-trim 两处为手写迭代等价；详见 design/功能/新宏引擎接入/方案.md）
│   │   │       │       ├── MacroToken.kt · MacroTokenType 40 类（stName 与 ST createToken 原名一一对应，golden 经映射对拍）+ MacroToken（chevrotain 位置语义：offset 0 基含末字符、line/column 1 基）+ MacroLexerError（ILexingError 五字段）+ MacroLexResult
│   │   │       │       ├── MacroLexerSpec.kt · 词法规格表：9 模式（ST 拼写 modifer 照录）× MacroTokenSpec（pattern = ST 正则原文翻译 / scan = 手写迭代扫描器槽——Plaintext 模式在 java.util.regex 按字符递归爆栈，改语义逐字节等价的手写扫描；JS \s 手工对齐 Unicode 空白；PUSH/POP/SKIPPED/空匹配 = chevrotain enter/exits/using 标记，跨模式共享实例）
│   │   │       │       ├── MacroLexer.kt · 手写多模式词法器单例：声明序首个命中即胜（非最长匹配）+ 模式栈（POP+PUSH 同真 = 先弹后推替换）+ firstMatch 双通道（正则 Matcher.lookingAt 或 spec.scan 手写扫描——SOE 移植修复）+ 失配错误恢复逐字符跳过合并单条错误（message 逐字节复刻 chevrotain 原文）；Gate L 74/74 绿
│   │   │       │       ├── MacroFlags.kt · 宏执行标志（ST MacroFlags.js 移植）：MacroFlagType 六符号（!?~ TBD 占位 / > 仅解析 / / # 已由 Walker 消费生效：/=scoped 闭合标记配对、#=scoped 保留空白禁自动 trim）+ MacroFlags + parseFlags（符号集被词法封闭，ST 未知符号 warn 分支不可达不移植）
│   │   │       │       ├── MacroAst.kt · typed AST（节点形状由 Walker 消费契约决定）：MacroItem sealed（Token/Call）+ MacroDocument + MacroCall（endToken=null ≡ recovery 插入 → 展平纯文本；identifier=null → name ''）+ MacroArguments/Argument（rawArgText 按 location 切原文、空参数 ''）+ 变量表达式/运算符/解析错误/解析结果类型族
│   │   │       │       ├── MacroParser.kt · 手写递归下降解析器（ST MacroParser.js 等价移植）：document（MacroStart 双路分派 = chevrotain lookahead(4) 等价复刻，裸 Start 作纯文本零错误）/macro/variableExpr（15 运算符）/arguments（:: 分隔可空）/参数嵌套宏递归；★ 降级永不抛：CONSUME 失配不消费、NoViableAlt 记错继续、杂散 token 文档级放行纯文本
│   │   │       │       ├── MacroLog.kt · 诊断日志（ST MacroDiagnostics.js 移植，UI/console payload 部分不移植）：MacroLogKind 六类别 → ST console 前缀映射 + MacroLog 接口（log/warn/error）+ SilentMacroLog 缺省静默 + CollectingMacroLog 测试收集（golden warning 断言 = 条数 + 前缀消息对拍）
│   │   │       │       ├── MacroCoercion.kt · JS 弱类型强转单点收敛（definitions 与 Walker 禁散落自判）：jsToNumber（StringToNumber 规格：NBSP/BOM 空白、0x/0b/0o 进制、Infinity 大小写敏感、拒 Kotlin 宽松形）+ jsToString（ECMAScript 规格）+ truthy/equals 系 + 布尔字符串集 + jsTrim 系/jsStringOf/jsStringify + IDENTIFIER_REGEX
│   │   │       │       ├── MacroVariables.kt · 变量仓库（ST variables.js 语义移植；仓库实例挂 MacroEnv.variables 由调用方注入）：MacroVariableStore 接口（get 缺失→''、数值串→Double / set 原样存 / has / del 返存在性 / add：JSON 数组→push+stringify、任一侧 NaN→字符串拼接、和 NaN→返 '' 不存 / inc=add(1) / dec）+ MapVariableStore 内存实现
│   │   │       │       ├── MacroEnv.kt · 运行环境（ST MacroEnv/MacroEnvBuilder 移植）：DynamicMacroValue sealed 三形态（直接值/Handler/Options）+ Names/Character 环境 + MacroEnv（variables/functions/state）+ MacroEnvRawContext 十二字段 + 阶段4 扩展字段 + MacroEnvBuilder（dynamicMacros 键小写化、原味一次性闭包）
│   │   │       │       ├── MacroDefinition.kt · 定义类型族（ST MacroRegistry.js typedef 移植；UI 元数据与调用栈侦测不移植）：MacroValueType/Definition/Alias/ListSpec/UnnamedArgsSpec 等类型 + buildMacroDefFromOptions（校验信息逐字节：名称/别名三拒/argDefs/list/count 展开）+ isIdentifierValid（// 注释宏特例）
│   │   │       │       ├── MacroRegistry.kt · 注册表（ST MacroRegistry.js 移植；全局单例 → 实例类，测试隔离 + 门面装配注入）：registerMacro（主名+别名，失败 → RegisterError+null）/getMacro/hasMacro（trim+lowercase）/别名注册与注销（不级联）/getPrimaryMacro（aliasOf 一跳跟随，主定义注销 → null 无回退）/executeMacro（未注册 ISE、arity 校验、结果 normalize）
│   │   │       │       ├── MacroEngine.kt · 引擎门面（ST MacroEngine.js 移植；固化私有管线）：evaluate（PRE legacy 改写 → 解析错记 warning 继续 → 异常 → GeneralError + 回原文 → POST 收尾）+ resolveMacro（未注册/handler 异常均保原文、嵌套参数仍求值）+ 结果规范化/缩进修剪/ELSE_MARKER；⚠ legacy-trim = 手写迭代等价物（(?:\r?\n)* 在 java.util.regex 爆栈）
│   │   │       │       ├── MacroEvalDispatch.kt · 文档级派发求值（ST MacroCstWalker.js 三拆之一：文档派发 + scoped 配对）：EvaluationContext（text + contextOffset，withText 供参数重解析）+ collectDocumentItems（#flattenIncompleteMacro 展平：外层降纯文本但嵌套完整宏仍求值）+ scoped 配对（不可接受 → 开闭均 keepRaw；嵌套按深度配对）+ 按偏移拼接输出
│   │   │       │       ├── MacroCallEval.kt · 宏节点与嵌套内容求值（Walker 三拆之二）：evaluateMacroNode（变量分支转 MacroVarOps；参数由内向外求值、delayArgResolution → args 保原文；scoped 内容追加为末参数、# 禁自动 trim；globalOffset = contextOffset + range.first——{{pick}} 确定性播种）→ resolveMacro；endToken 非空为不变量
│   │   │       │       ├── MacroVarOps.kt · 变量简写求值（Walker 三拆之三）：VarOperation 十六分支（GET 裸读 + 15 运算符）+ evaluateVariableExpr（运算符 token text → operation 脱糖；值表达式包惰性记忆闭包，仅需要时求值一次 = Lazy Evaluation 语义）+ executeVariableOperation（.local/$global 路由变量仓库；NaN 比较 → RuntimeWarning → false；词法封闭不可达分支不移植）
│   │   │       │       ├── MomentTime.kt · moment 时刻值（ST moment 语义移植）：epochMillis = 真纪元（valueOf 语义、X/x 消费）+ display = 显示瞬间（local 挂系统时区；fixed offset 偏移后挂 UTC——避 ZoneOffset ±18h 限制）+ offsetMinutes（Z/ZZ）；utcOffset 入参 |x|<16 判小时；companion parse = 只 ISO 8601 子集；非法输入 → null（'Invalid date'）
│   │   │       │       ├── MomentFormat.kt · moment().format() 移植（en locale）：token 正则原样 + expandFormat 六轮迭代 + longDateFormat 派生缓存 + 逐 token 查表渲染（未注册剥壳；未实现原样输出 = 文档化子集偏差）+ zeroFill/月·星期·ordinal（Do）/meridiem/offsetString（Z/ZZ 负偏移先取反）逐字节；X=floor(valueOf/1000)、x=valueOf；空格式 → defaultFormat
│   │   │       │       ├── HumanizeDuration.kt · moment.duration().humanize() 移植（{{timeDiff}}/{{idleDuration}} 消费面）：各单位独立 Math.round（非链式取整）+ 阈值表照源码（w=null → 无周分支）+ number||1 兜底 + isFuture → pastFuture（'in %s'/'%s ago'）+ en relativeTime 替换；入参 null → 'Invalid date'
│   │   │       │       ├── DiceRoll.kt · droll 移植（{{roll}} 消费面）：parse 正则（droll 原文照录）+ validate + roll（每骰 1+floor(random()*numSides)、total=Σrolls+modifier，false → null）；Math.random → 注入 Random（golden 固定种子）；骰数/面数超 Int 域 → parse 失败（文档化偏差——JS double 天文循环不可用）
│   │   │       │       └── definitions/ · 内建宏定义层（ST definitions/ 7 文件 + macro-system.js 装配移植；UI 元数据 category/description/returns 等不移植；打桩：input/banned 副作用桩 ''、lastGenerationType env 注入缺省 ''、hasExtension 恒 'false'、isMobile 恒 'true'、firstIncluded/firstDisplayedMessageId 桩 ''）
│   │   │       │           ├── MacroSystem.kt · 内建宏总装配（ST macro-system.js initRegisterMacros 移植）：registerBuiltinMacros(registry, random)，注册顺序 core→env→state→chat→time→variable→instruct 与 ST 逐一对应；全局单例注册 → 实例注入（测试隔离 + 门面装配）；random 注入 roll/random 随机源（{{pick}} 自有种子链不消费此参数）
│   │   │       │           ├── CoreMacros.kt · 核心内置宏（registerCoreMacros 移植）：space/newline 重复 count 次（jsRepeat 复刻 RangeError）；trim = 有作用域取内容否则取标记；input/banned 桩 ''；maxPrompt = maxContext − maxResponse；reverse 码点反转；roll = DiceRoll；random 每次重掷；pick 四元哈希种子链；outlet 查表空 → ''
│   │   │       │           ├── IfElseMacros.kt · {{if}}/{{else}}（core-macros.js 移植）：handler 七步原序——! 取反 → resolve(condition)（未选中分支嵌套宏永不求值）→ 变量形态/零参宏名二次解析 → falsy = '' ∪ off/false/0（取反翻转）→ splitOnTopLevelElse 只解析选中支 → 无 # trimContent；else 切分 = 深度 0 首个 {{else}} 再解析
│   │   │       │           ├── EnvMacros.kt · 环境/名称/角色卡宏（env-macros.js 移植，字段缺省 ''）：名称系五宏 = env.names；卡字段十二宏 charPrompt/charDescription/mesExamples（parseMesExamples 逐字节对拍）/charFirstMessage（index 选主/备用问候）等 = env.character；model/original（one-shot 闭包）/isMobile 恒 'true'
│   │   │       │           ├── StateMacros.kt · 运行态宏（state-macros.js 移植）：lastGenerationType = env.lastGenerationType 注入（缺省 ''，门面接线生成事件）/ hasExtension 恒 'false'（MineChat 无 ST 扩展机制，桩；参数 extensionName 照实声明）
│   │   │       │           ├── ChatMacros.kt · 聊天记录宏（chat-macros.js 移植；数据源 = MacroEnv.messages 注入——门面接线消息树）：lastMessage 系四宏共用 getLastMessageId 倒序扫描（swipes 越界跳过）+ chat[mid]?.mes ?? ''；firstIncluded 系 = 桩 ''；swipe 系三宏 + allChatRange（'0-N'，空聊天→''）
│   │   │       │           ├── TimeMacros.kt · 时间宏（time-macros.js 移植；now 注入接真实时钟；老式语法由引擎 PRE 改写）：time（偏移默认 → LT；UTC 正则大小写敏感）/date/weekday/isotime/isodate/datetimeformat 等（moment token 逐字节含 Do）/idleDuration（倒扫末条用户消息 → humanize/'刚刚'）/timeDiff（带符号毫秒差非绝对值；非法 → 'Invalid date'）
│   │   │       │           ├── VariableMacros.kt · 变量宏（variable-macros.js 移植）：局部七宏 setvar/addvar/getvar 等 + 全局七宏（global 前缀，别名逐字对照）；仓库 = MacroEnv.variables.local/global 注入；数值语义（缺失→''、数值串→Double 等）收敛于 MacroVariableStore；⚠ deletevar 系 = del + '' 无 warning（源码为准）
│   │   │       │           └── InstructMacros.kt · Instruct/系统提示词宏（instruct-macros.js 移植）：registerSimple 壳逐字节；instruct 十五宏（instructEnabled 门控）+ defaultSystemPrompt + systemPrompt（prefer_character_prompt 分支照 ST）+ exampleSeparator/chatStart 恒启用；注册顺序照 ST
│   │   │       ├── regex/          · ST 正则引擎（执行语义权威源 = ST 前端源码 engine.js:391-465 + utils.js:1388-1403——正则宏求值全对齐 ST，Python 参照仅留 applied 记录格式；golden 混合基线 26 Python-一致 + 10 ST 重录；详见 design/功能/正则宏求值/方案.md + design/功能/显示正则通道/方案.md + design/功能/显示换肤通道v2/方案.md（预算/编译缓存/异步换肤）+ design/功能/编辑落库通道/方案.md）
│   │   │       │   ├── RegexEngine.kt · run(text, scripts, placements?, onlyNames?, macroEval?, budget?) → RegexRunResult(text, applied, degraded)：runRegexScript 逐字节复刻——flag 白名单 gmixXsuUAJ；{{match}} → '$0'；单遍扫描占位符（$10 整体、无 Regex.replace）；args+groups、truthy 过 filterString、成品过 macroEval（null = 字面回放）；越界 $n 三态（no-op + why）；★ budget 非 null 时在**脚本之间**设检查点（显示通道用；null = 现行行为逐字节不变）；替换机件归 RegexReplacement.kt、编译产物归 RegexPatternCache.kt
│   │   │       │   ├── RegexPatternCache.kt · 进程级正则编译缓存（有界 LRU 256，委托 core:model 的 SynchronizedLruCache 单锁）：键 = findRegex 原文即完备（解析/旗标/body 皆该串的纯函数）；只缓存**编译成功**产物（编译死每条只抛一次异常，不值当负缓存）；CompiledRegex = 正则 + g 旗标 + 命名组近似标志
│   │   │       │   ├── RegexReplacement.kt · 替换回调机件（守单文件 300 行门）：applyMatches（无 g 只换首个 / g 顺序全替换、手工拼接前后段）+ buildReplacement（{{match}}→'$0'、GROUP_REF 单遍、jsTruthy/filterString、成品过 macroEval）+ buildArgs（args+groups 末位哨兵）
│   │   │       │   ├── RegexRunBudget.kt · 显示通道运行预算与守门器（RegexRunBudget / RegexBudgetGate / SlowScriptRegistry / WHY_BUDGET_*）：检查点只在**脚本之间**（正则跑起来不可中断）——累计文本闸 256KB 停链 / 单条产物闸 256KB 作废该条 / 单条 200ms·累计 400ms 停链并记慢脚本名单（显示通道只付一次代价）；SlowScriptRegistry 经 install(loaded, saver) 挂 SP 仓 ⇒ 名单设备级跨进程（mark 即回调落盘，clearForTest 同清钩子）；实测依据见 design/功能/显示换肤通道v2/方案.md
│   │   │       │   ├── DisplaySkinFingerprints.kt · 显示换肤持久指纹（object）：macroStamp = 五确定性宏上下文值 SHA-256（{{char}}/{{user}}/{{persona}}/{{model}}/{{chatId}——动态宏刻意不入 ⇒ 烘焙定格）；scriptsStamp = 脚本表全值字段定界编码整表摘要（增删改/换序/启停任一即变）；contentStamp = part 原文内容摘要（磁盘条目防新原文贴旧皮）；L2 键与磁盘条目的失效凭证，跨进程稳定
│   │   │       │   ├── DisplayRegexTransformer.kt · 显示端正则通道（渲染前临时换肤）：transformParts(role,parts,…) — Text 换皮（User → USER_INPUT/Assistant → AI_OUTPUT）、Thinking 恒 REASONING、余原样；判定走 displayApplies（显示深度 latest = 0）；缺省脚本渲染前补跑——库里存原文、净语义 ≡ ST；无变化返回原实例；成品不落库不进 prompt；transformPartResult 产物带 cacheable（D4：仅时序停链非可缓存，供快照层甄别）；installSlowScriptStore(SlowScriptStore) = 慢名单持久化装配口；★ 引擎调用带 RegexRunBudget.Display（第三方正则 = 不可信输入，超预算即降级）；见 design/功能/显示正则通道/方案.md + design/功能/显示换肤通道v2/方案.md + design/功能/显示换肤快照/方案.md
│   │   │       │   ├── DisplayMacroEvaluator.kt · 非管线宏上下文求值器（双消费端）：① 显示端正则 macroEval 钩子（≡ ST substituteParams）② 编辑落库全文宏烘焙（applyEditReceipt 每编辑新建实例）；★ contextStamp = 上下文值指纹（update 时刷新）——换肤缓存键的宏分量 = 值指纹而非实例身份（纯重组/往返/重启命中、改五值即失效，见 DisplaySkinFingerprints）；线程模型 = update 只发布**不可变输入快照**（@Volatile，零 resolver 触碰）、eval 在自身锁内惰性应用最新快照（锁内只读 pending 不回写）⇒ 后台线程读安全；chatId 仅 {{pick}} 种子源（ST 无 {{chatId}} 宏）；偏差：卡字段宏/swipes 未注入
│   │   │       │   ├── StRegexMapper.kt · ST 正则脚本 JSON→RegexScript 导入映射器：regex_scripts（兼容旧键 regexes）数组→批量 / 单脚本文件（findRegex·scriptName·name 任一即认）/ mapPresetBuiltIn 预设内置提取（仅认 extensions 下数组、无单脚本回落防误判）；name 三级回落、placement 未知码丢弃、runOnEdit 缺省 false、substituteRegex 兼容 bool/0-1 int
│   │   │       │   └── StRegexWriter.kt · RegexScript→ST 正则 JSON 导出映射器（StRegexMapper 逆向：scriptName/findRegex/replaceString/trimStrings/placement 码数组/disabled 等恒写，minDepth/maxDepth 恒写键、不限低落显式 null（ST 原生实证面）；供预设导出 extensions.regex_scripts / 角色卡内嵌正则 / 正则组整组导出 {regex_scripts:[…]} 往返保真）
│   │   │       ├── worldbook/      · ST 世界书引擎（对照 st_pipeline/worldinfo.py 逐语义复刻，golden 单测 18 用例全链对 Python 逐字节验收；key 匹配语义以 ST world-info.js matchKeys 为权威——Python 参照该项失真不作对拍基准，详见 WorldBookActivator KDoc）
│   │   │       │   ├── WorldInfoEntry.kt · 工作条目（WorldBookEntry 进管线归一形态；var position/content/index = Python 就地改写键；caseSensitive/matchWholeWords 匹配选项直通）+ WorldBookSource 四路来源 + WorldBookBuckets 分桶（stats 只含非空桶）
│   │   │       │   ├── WorldBookCollector.kt · 四路收集：character/global/chat/persona 按来源展平（无书级 enabled 过滤——ST JSON 无库级开关，用不用由绑定关系决定；条目级过滤在合并后由调用方做）
│   │   │       │   ├── WorldBookMerger.kt · MergeStrategy 三策略 + MergeTieBreak（只特判 array_reverse，其余一律 + 下标）+ merge（chat/persona 恒最前；evenly 先打 _i 再排、char/global_first 先排再打标；最终全局重打标）+ applyOverrides（就地改 position 并记命中三元组）；⚠ ST 真实路径用 NATURAL，merge 用 ARRAY_REVERSE 会致 AT_DEPTH 双重反转（仅留 merger 单测）
│   │   │       │   ├── WorldBookActivator.kt · 激活扫描：装饰器 @@activate/@@dont_activate → 常驻 → 主关键词 matchKey（斜杠 /re/flags 自带旗标覆盖条目选项；平文本 = 字面量子串 × caseSensitive × matchWholeWords 单词边界；主副 key 同核）→ 副关键词 × selectiveLogic 四逻辑（⚠ selective 开关从不被读、probability 死代码 = ST 怪癖）+ activateRecursive 递归
│   │   │       │   ├── WorldBookDepthGrouper.kt · AT_DEPTH 分组：-order 降序稳定排 + (depth,role) 组内 unshift（同 order = 激活序逆序）+ 组间 -depth 稳定排序 + 空白 content 滤除
│   │   │       │   ├── WorldBookLayout.kt · 8 位分桶（8 键恒在含空桶）+ join 同位拼接（构建期 -order 降序稳定排 + 整体反转 = ST unshift 净效果：order 升序·同 order = 激活序逆序·跳空白；与 DepthGrouper 同机制，merge 须保持 NATURAL 否则 AT_DEPTH 双重反转）+ formatWi（{0} 全量替换 / 空 format 原样 / 空值 → ''）
│   │   │       │   ├── StLorebookMapper.kt · ST 世界书 JSON→WorldBook 映射器：双格式识别（独立 lorebook 走 norm_lorebook_entry / 卡内嵌 character_book 走 norm_card_entry，数字 position 0 判 AFTER 怪癖）；entries 支持对象与数组两形态、enabled=not disable 反转、名称三级回落；匹配选项 case_sensitive/match_whole_words 双路读取（缺省 false）
│   │   │       │   └── StLorebookWriter.kt · WorldBook→ST 世界书 JSON 导出映射器（StLorebookMapper 逆向，一 writer 两键面）：toJson 独立 lorebook 面（entries 对象 map、键=entryId 保 uid 往返无损、条目内数字 uid——ST 原生 sample-book 实证、disable=!enabled 反语义、position=数字码）/ toCardBookJson 卡内嵌面（entries 数组、id 可解析写数字——真实 ST 卡实证、keys/insertion_order/enabled，position 双写——字符串 before_char/after_char 给 ST 兼容 + extensions.position 数字码权威保全 8 位置码无损）/ toPrettyJson 缩进文本；布尔数字恒写保真优先
│   │   │       ├── preset/         · ST 预设引擎（对照 st_pipeline/assembler.py 展开段逐语义复刻；验收 = preset_golden.json 9 用例对 Python 逐字节，见 PresetGoldenTest）
│   │   │       │   ├── PresetExpander.kt · prompt_order 展开循环：未启用/槽位空/空内容/OK 中文轨迹 + chatHistory 深度注入（clamp 公式、role 2→assistant 1→user、WIDepth·d{depth} 槽标）+ marker∧槽位在表才取槽位（jailbreak 缺键回落预设自带词）
│   │   │       │   ├── StPresetMapper.kt · ST 预设 JSON→TavernPreset：repo 字典重复键后者覆盖 / 组选择 character_id==groupId(100001) 否则首组 / 顺序项缺 enabled=停用 / repo-miss 丢弃但 entryIndex 保位（文档化偏差）/ 未挂载块 mounted=false 追加 / 根键采样 12+模板 11+squash→PresetModelParams（seed/stop/n/maxContext/names_behavior 等裁剪键不解析）
│   │   │       │   ├── DefaultPresetFactory.kt · 内置默认预设（全零 UUID、MR 12 项 DEFAULT_ORDER、enhanceDefinitions 默认关、8 marker 槽位、main/enhanceDefinitions 固定引导词；方案.md「14 项」系笔误以 MR 数据为准）
│   │   │       │   └── StPresetExporter.kt · TavernPreset→ST preset JSON 导出：根键 name + 采样/模板包展开（专用 Json explicitNulls=false、null 不落键）+ prompts 全条目按 entryIndex 升序（可空槽位仅非 null 才写；身份面只写 identifier——ST 源码里不存在 prompts[].id 键）+ prompt_order 单组 character_id=100001 只含挂载项 + builtInRegex 非空才写 extensions.regex_scripts；与 StPresetMapper 往返保真
│   │   │       └── card/           · SillyTavern 角色卡解析（容器层忠实 loader.py + 内嵌资产导入；CharX/BYAF/YAML 不在客户端范围）
│   │   │           ├── AssistantCardMapper.kt · Assistant↔卡字段唯一映射点（五处手抄收口）：fromCard/overlay（导卡建助手/整卡导入，16 字段；本机壳 id+modelId/avatar·systemPrompt 空与本地配置保留分治）/ toCardFields（导出方向，system_prompt↔mainPromptOverride、tags↔cardTags 落位唯一出处，CharacterCardWriter 消费）/ pipelineCardOf（管线卡 10 字段，systemPrompt 两路线分叉：简单=助手原生、预设=override 空白回落）/ macroContextOf（播种宏上下文，charPrompt 同回落口径）
│   │   │           ├── CharacterCard.kt · 解析产物：CharacterCardFields（16 字段）+ ImportedBook（内嵌书导入视图，id 由落库方生成）+ ParsedCharacterCard（字段+书+正则三件套）
│   │   │           ├── CharacterCardJsonParser.kt · 容器层：PNG 签名校验/chunk 扫描（tEXt latin-1、zTXt zlib、iTXt 压缩标志 0x01、IEND 截止、截断抛错）+ ccv3 优先 chara + 宽容双路解码（base64 → 严格 UTF-8 → JSON，失败落原文）+ JSON 剥 BOM + V1 裸卡 to_v3 归一（根级内嵌资产随归一丢弃；data=null 也归一 = 文档化偏差）+ 字段映射（data 优先，根回落）
│   │   │           ├── CharacterCardAssetMapper.kt · 内嵌资产归一：character_book → WorldBookEntry（norm_card_entry + position 怪癖：数字 0 判 AFTER、enabled 缺失 → true/null → false）+ regex_scripts → RegexScript（norm SCOPED、runOnEdit 缺省 false、placement 丢 0/4）；Python truthy 语义复刻
│   │   │           └── CharacterCardWriter.kt · Assistant(+私有书+私有正则)→角色卡 V2 JSON 导出序列化器（CharacterCardJsonParser.mapFields 读取面逐字镜像；Assistant→卡字段映射唯一出处 = AssistantCardMapper.toCardFields）：toJson/toPrettyJson 出 {spec:chara_card_v2, spec_version:"2.0" 字符串——ST 原生卡实证, data:{…}}（spec 键写给 ST、自家 parser 不读）；data 16 键（system_prompt/tags 落位在 mapper；first_mes←firstMessage），头像不在 V2 JSON（ST 图在 PNG chunk，JSON-only 导出丢头像、PNG 属二期）；character_book=私有书卡内嵌面（委托 StLorebookWriter.toCardBookJson，无私书不写键）、extensions.regex_scripts=StRegexWriter 数组（空则整键不写）
│   │   └── src/test/               · JVM 单测（gradlew :core:domain:test；JUnit5 + kotlin-test）
│   │       ├── java/com/mine/minechat/core/domain/
│   │       │   ├── ChatSelectionTest.kt · restoreAssistant 让位三态判据契约单测 5 例（fake SelectionStore/SessionRepository，runBlocking；2026-10-15 根治首启空助手卡死）：空指针在会话操作后仍必灌（首启卡死回归用例）/ 预填猜测可被权威值纠偏（镜像漂移修正）/ 用户显式切换后不被盘上旧值覆盖 / 切回预填同值后不被旧盘值顶掉 / 深链确定意图不被覆盖
│   │       │   ├── tool/
│   │       │   │   └── SubagentLiveBusTest.kt · 实时总线 4 例（修一/修三 2026-10-22）：思考段起点只记首 delta / 工具行起跑与结果两态 / 步边界快照替换清缓冲与工具行 / markEnded 清槽退出运行集
│   │       │   ├── assistant/       · 助手生命周期用例单测（包 com.mine.minechat.core.domain.assistant；fake 仓库最小实现，ChatSelection 装配同 ChatSelectionTest）
│   │       │       ├── AssistantCardImportTest.kt · 导卡级联 3 例：完整级联（16 字段落位 + 书私有化 enabled + 双正则 id 全部本机重生成互异）/ 空条目书与 null 书都不建 / 无资产仅建助手
│   │       │       └── AssistantDeletionTest.kt · 删助手级联 4 例：删选中 → 记忆域清理 + 完整回落剩余第一个 / 删未选中指针不动 / 记忆清理失败不阻断删除与回落（runCatching 契约）/ 无回落指针原位留冷启兜底
│   │       │   └── greeting/         · 开场白播种域规则单测（包 com.mine.minechat.core.domain.greeting；fake 仓库最小实现，未触达成员 TODO() 触达即抛）
│   │       │       ├── GreetingPreviewTest.kt · 值对象契约 4 例：切换钳在版本边界内 / 编辑只改当前位其余版本不动 / 空实例切换编辑原样 / current 读当前位且越界防御回落空串
│   │       │       └── GreetingSeederTest.kt · 播种域规则 8 例：主开场白空整组不播（备用非空也不播；无候选不取档案零 DataStore 读）/ {{user}} 档案宏替换 / setvar 不跨条污染（逐条独立解析器）/ 旧会话拒播不落库（铁律「只影响新建会话」）/ 守卫先于错配重解析 / 正常播种返回选中版本行 id 且越界下标钳末位 / 错配按目标助手重解析落库 / 重解析后无开场白拒播
│   │       ├── java/com/mine/minechat/core/domain/prompt/
│   │       │   ├── chat/             · （真实包名 com.mine.minechat.core.domain.chat，与上方 attachment/ 同属顶层包）
│   │       │   │   ├── ChainPagerTest.kt · ChainPager 契约单测 11 例（纯 JVM）：整链一页装得下则原链原样驻留（assertSame）/ 空链不炸 / 初始窗口 = 链尾一页 / 页长受条数与字符上限 / 翻到链首锚为 null 且窗口铺满 / ⚠ 单条超预算自成一面（劈消息 = key=message.id 的破口）/ 锚失效退化链尾一页 / 陈锚归一化 / 窗口首条含锚 / 分页窗口缩链会让 prompt 窗口跟着缩（回补全链唯一出口 = ChatSessionManager.chainForPrompt）
│   │       │   │   └── ChainWindowTest.kt · ChainWindow 契约单测 14 例：无摘要折叠缝在链首 / 空链不炸 / 折叠缝取链上最新摘要行 / 套娃压缩取最外层摘要 / 摘要认定只看 part 类型不看时间戳 / 锚 id 窗口含锚且受 limit 截断 / limit 超长只到链尾 / 空锚从链首起 / ⚠ 锚不在链上返回空而不是回链首 / 非正 limit 返回空 / 越界起点返回空 / 无摘要时 prompt 窗口 = 原链（assertSame）/ 有摘要时自摘要起 / 重生成语义在保留段取最新摘要
│   │       │   ├── task/               · （真实包名 com.mine.minechat.core.domain.task，与 chat/ attachment/ 同属顶层包）
│   │       │   │   ├── CompressionTestSupport.kt · 压缩单测共用装具（非测试类）：消息构造（user/assistant/summaryMsg/toolCallMsg〔未执行〕/toolDoneMsg〔已执行〕/shortChain）+ 四个假仓储（FakeModel/FakeProvider/FakeStream〔reply 可挂起，超时用例靠它；requests 记录开始 collect 序〕/ConcurrencyProbe〔在飞峰值探针〕）；全程 JVM 不碰 Android
│   │       │   │   ├── CompressionPlannerSupport.kt · 规划器三册共用装具（非测试类，顶层 internal）：常量（TEST_WINDOW/PER_MESSAGE/BIG_TOKENS）+ 夹具（chainOf〔等长链，条数↔token 可换算〕/bigUser/bigAssistant/user/assistant/summaryMsg/toolCallMsg/toolDoneMsg）+ 断言糖（plannerConfig/plannerPlan/plannerSkip，返回已解包的 FoldPlan / SkipReason）+ 边界夹具 cfgKeeping（`window = 保留预算 × 100, keepPercent = 1` ⇒ rulerTokens 恰等预算，「保留链尾 N 条」一眼可读）；⚠ 判定口径详版 → design/功能/自动压缩/方案.md §4.1
│   │       │   │   ├── CompressionPlannerTest.kt · 裁决契约单测 16 例 · **判定分册**（一把尺子口径）：未配压缩模型手动/自动都拦 / **未配分母（窗口 0）手动与自动都拦** / 自动档关闭不动作 / **rulerTokens 乘法在前**（128001×75 不截断、percent 0 ⇒ 0）/ 等于触发线算未越 / 手动档只豁免「开关 + 越线」（其余照拦）/ 保留段 = token 自链尾累加（条数是结果不是配置）+ 预算 0 仍保链尾 1 条 / 门禁③ 两形态（保留段吃掉整个窗口、**折叠区只剩上一条摘要**〔新口径真可达〕）/ 门禁④ 四例（自动档上限 = 触发线、正好落线上 ⇒ 压、摘要目标越大越易判不值得、**手动档折叠区 < 摘要目标 ⇒ 不压**〔旧手动豁免已取消〕）/ effectiveTargetTokens 解析口径；详版 → design/功能/自动压缩/方案.md
│   │       │   │   ├── CompressionPlannerBoundaryTest.kt · 契约单测 12 例 · **边界分册**：对齐 5 例（落点含未执行工具调用 ⇒ 回退 user / 含已执行 ⇒ 逐级回退 / **不越过折叠缝** / 只向前不减少保留条数 / 追加新消息不改变同一落点的对齐结果）+ 分块 4 例（二分递归无损且有序 / 边界与空表 / 每块目标按块均分带下限 200 / 均分分子跟配置走）+ applyTo 3 例（摘要接回缝上、套娃接在上一条摘要之后、链与计划不匹配抛 IllegalArgumentException）；对齐用例每条给足 BIG_TOKENS 才过得了手动档门禁④
│   │       │   │   ├── CompressionBudgetTest.kt · 预算尺子单测 6 例：中文按字·英文 4 字符**向上取整** / 每条消息固定开销 / 工具结果计入 / 无锚点回落纯字符估算 / 有锚点 = 锚点 + 增量 + 输入 / ★ **压缩后老行与缝前旧锚点不进预算**（口径钉死）
│   │       │   │   ├── TaskModelResolverTest.kt · 分母解析单测 3 例：未手填回落默认 262000（含负数防御）/ 手填正数覆盖默认 / 模型行不存在仍为 0
│   │       │   │   └── ContextCompressorTest.kt · 引擎契约单测 13 例：自建请求体与占位符替换（⚠ system 里不得再出现 {{ ⇒ 占位符不漏给模型）/ 模板不含 history 占位符 / **多块压缩经融合收口（4 块 + 1 融合、融合 user 带【分块 N】）/ 单块不触发融合 / 融合失败即整体失败 / 融合模板含六要素** / 并发受上限约束（在飞峰值恰 = 配置值） / 部分失败即整体失败 / 超时即失败降级 / 只收正文忽略思考流 / 模型或提供商缺失 / 空白产出、空折叠区不发请求 / renderHistory 形态（空正文保留、工具 part 不进文本）/ 计划里的目标 token 进占位符
│   │       │   │   └─ agent/ · （真实包名 com.mine.minechat.core.domain.task.agent）
│   │       │   │       └── TaskAgentRunnerTest.kt · 底座契约单测 10 例：单发请求体与终稿 / 单发忽略幻觉工具调用（工具集空 + 幻觉调用当没看见）/ 回环工具回填与 usage 求和（assistant 带 toolCalls、tool 带 id+函数名；两轮 usage 累加）/ 未知工具回填可读错误 / 流层失败事件原样返回 / 步数耗尽返回耗尽态（账本照出）/ 流层异常原样上抛 / 取消异常透传 / 进度事件序列（步始→**工具起跑**→工具结果→下轮步始，2026-10-22 补第三态）/ 无 usage 保持 null
│   │       │   ├── toolloop/            · （真实包名 com.mine.minechat.core.domain.toolloop，与 chat/ task/ attachment/ 同属顶层包；自 feature:chat 测试随类迁移）
│   │       │   │   ├── ToolLoopBudgetTest.kt · 轮间预算估算器单测 7 例：增量口径算术 / provider 未回报走兜底 / 兜底口径算术 / 触发线 = 窗口 × 0.8 / 三家上下文超限文案全认 / 普通失败（断流·超时·空响应）不误认 / chars↔token 同尺
│   │       │   │   └── ToolLoopCompactorTest.kt · 轮间瘦身不变量单测 7 例：清旧只动文本（条数/配对/nativeBlocks 原样）/ nativeBlocks 不被清旧碰 / tool 消息不多于保留数恒等返回 / 切分 system 保住 + 尾部不切孤儿 / 边界落 tool 上前移吃进 assistant 伙伴 / body 不足不切 / 组装 = system + user 摘要行 + tail 原样
│   │       │   ├── attachment/
│   │       │   │   └── AttachmentPathsTest.kt · 附件路径解码单测 6 例（与 AttachmentPaths 同包）：裸路径原样 / %20 空格解码 / 中文扩展名百分号解码 / ⚠「+」不被当空格（裸形与 %2B 形各一）/ 非 file 协议（https·content·空串）→ null / 裸空格非法 URI 退回剥前缀；口径钉死防真被引用的附件被当孤儿删掉（丢用户数据）
│   │       │   ├── macro/
│   │       │   │   ├── TavernMacroResolverGoldenTest.kt · golden 单测：读 macro_golden.json（活体 ST 新引擎重录 116 例，_meta 防重生成守卫——非 Python 产物勿重刷）逐条逐字节断言（isolated 77 / sequence 32+变量表 / noTrim 3〔noTrim[0]=R-6 契约例外白名单〕/ unresolved 4）
│   │       │   │   ├── TavernMacroResolverTest.kt · 行为单测 12 例（门面单次 evaluate 契约）：null/空串、宏名大小写不敏感、未知宏原样 + findUnresolved 契约、注释宏、legacy 标记（引擎 PRE 接管）、状态跨 apply 共享、嵌套、单次求值副作用（返回新值）、R-6 trim（POST legacy-trim 只吞换行、无 doTrim）、original one-shot、lexer WS 吸收、种子随机只断性质不进 golden
│   │       │   │   ├── LegacyDualRunDiffTest.kt · dev-only 双跑 diff（不进 APK：test 源集永不打包）：旧腿 = 按换芯前 apply 逐字节重建的旧管线（四标记 → MAX_ITER=6 定点 → TRIM 哨兵清理）/ 新腿 = 门面 apply 单次 evaluate；裁决基准 = 分歧集合 ≡ macro_golden.json 带 note 用例集合，双向零容忍；112 例 = 65 一致 + 47 分歧全带 R/D note、0 意外；报告落 build/dual-run-diff.txt
│   │       │   │   └── engine/
│   │       │   │       ├── MacroLexerGoldenTest.kt · Gate L：macro_lexer_golden.json 74 例（活体 ST 收割，零手推）经 token_name_map.json 映射逐字节对拍（type+text 有序序列 + errors 五字段 offset/line/column/length/message）+ 断言映射文件与 MacroTokenType 枚举互为镜像
│   │       │   │       ├── MacroParserTest.kt · 解析器自写单测 9 例（意图参照官方 MacroParser.e2e.js，CST 投影不收、断言改 typed AST 形状 + 偏移契约；helper：cleanCall/argTexts）：简单宏 + 空白贴合偏移、文档混合内容、:: 参数（空参数 location null → ''）、legacy 单冒号 + 空白参数、注释宏、六标志 + 参数并存、任意深度嵌套、变量简写（.局部/$全局）、15 运算符
│   │       │   │       ├── MacroParserErrorTest.kt · 降级路径单测 10 例（测 parseDocument document 入口；对齐「输出 + warning 条数 + 降级 AST + 永不抛」）：空输入 null 文档、{{}} = 裸 Start 纯文本 + 落单 End 记 1 错、EOF 未闭合合成 End、裸 {{ = 零错误单条目、外层未闭合嵌套保留、{{.}} 缺变量名、{{.x 变量值内嵌套完整、{{a:}} 违例零参数、{{a|filter}} 过滤器 token 逐个放行
│   │       │   │       ├── MacroEngineGoldenTest.kt · Gate E1：macro_engine_golden.json 276 例 → 18 套件旧语法 163 例（assertEquals(163) 守卫；余 12 套件 113 例 = Gate E2）；每例 Random(42) 固定种子 + 固定收割时钟锚点；三种 harness 形态（标准变量表播种/Environment/Dynamic 按 case 名装配）；期望值逐字节 + warnings 条数与「[Macro] Warning:」前缀逐条对拍
│   │       │   │       ├── MacroRegistryTest.kt · 注册表单测 18 例（harness 打不到的面，message 逐字节对照 ST MacroRegistry.js）：trim+lowercase 查找、RegisterError 包装、别名条目与冲突、重复注册覆盖、registerMacroAlias 三失败、注销不级联 + 悬挂别名 + 空名 IAE、executeMacro（未注册 ISE、arity strict/非 strict、结果归一四值域、defOverride 旁路）、isIdentifierValid
│   │       │   │       ├── MacroDefinitionBuildTest.kt · buildMacroDefFromOptions 校验单测 8 例（ST message 逐字节）：trim + 缺省值、无效名、缺 handler、别名三拒 + trim/visible 归一、argDefs 归一化（type 缺省 STRING）、argDefs 三拒（空名/required 跟随 optional/负 count）、count 展开 arg1/arg2、list min/max 校验
│   │       │   │       ├── MacroEngineTest.kt · 引擎门面单测 18 例（harness 盲区）：前处理（legacy-time-syntax/legacy-markers）、后处理（unescape-braces/legacy-trim）、SOE 回归 3 例（量词组递归改手写迭代 O(1) 栈深）、resolveMacro 出口（动态宏三形态、异常分类 InternalError vs RuntimeWarning）、normalizeMacroResult 六值域、trimScopedContent 七形态
│   │       │   │       ├── MacroWalkerTest.kt · Walker 机制单测 13 例（注册宏驱动完整 evaluate 管线；借用 4 例期望值为 golden 收割原文零手推）：参数由内向外/多参独立、delayArgResolution 原文参数、scoped 自动 trim/dedent/# 保留空白/内容宏求值/嵌套深度配对/isScoped 可见、未匹配闭合保原文、canAcceptScopedContent=false → 开闭两侧均 keepRaw、不完整宏展平嵌套仍求值、裸 {{ 纯文本
│   │       │   │       ├── MacroCoercionTest.kt · JS 弱类型强转单测 12 例（样例值出自 ECMAScript 规格）：jsToNumber（空白/进制/Infinity/拒 Kotlin 宽松形）、jsToNumberOf 值域、jsToString 十六样例（-0→"0" 等）、jsTruthy、jsStrictEquals（0===-0、NaN!==NaN）、jsTrim/Start、jsStringOf、jsonStringify、IDENTIFIER_REGEX
│   │       │   │       ├── MacroEngineRelationalSupport.kt · 关系型移植共用装具（非测试类）：头注 46 例总账（37 移植 + 9 N/A 裁决：处理器注册 API 8 例无消费者不移植；numeric 动态宏 1 例 = ST 自标 unsupported）；复刻 ST e2e 两种 harness（evaluateWithEngine/evaluateBare）；testablePick 种子链以固定 chat_id_hash 重建（R-12：Random 确定性同构）
│   │       │   │       ├── MacroEngineRelationalPickTest.kt · 关系型移植 pick 7 例：同内容双跑一致 + ∈ 选项、不同位置不同 seed、两 scoped 宏同相对偏移不同全局位、内联参数原文重解析携带全局偏移、scoped 内容跨求值稳定、两 if 块 seed 相异；seed 串精确对拍 = getStringHash + contentHash + globalOffset 三路透传验证；pick 值按 R-12 性质断言（不断言具体字符）
│   │       │   │       ├── MacroEngineRelationalRegistryTest.kt · 关系型移植注册面 11 例：list-bounds 越界保原文 + 恰 2 条 arity warning、strict 类型无效参数保原文 + warning / 非 strict 解析 '#abc#'、flags 三例（raw 符号 join/五布尔标志/多标志计数）、scoped 五例（scoped 语法 ≡ 内联参数、最小参数不足保原文、内层宏先于外层求值 evalOrder 'inner,outer'）
│   │       │   │       ├── MacroEngineRelationalDynamicTest.kt · 关系型移植动态宏 12 例：String/Handler/Options 三形态解析、Options 单/多无名参数、可选参数（registry 不回填 defaultValue，handler 侧复刻缺省值语义）、list 参数、strictArgs=false warning、动态宏覆盖同名注册宏、大小写不敏感全命中；rawEnv 逐字段照搬 ST 原 setup、多求值复用 env 实例
│   │       │   │       └── MacroEngineRelationalDelayedTest.kt · 关系型移植延迟参数求值 7 例 nondeterministic：未选中分支 {{setvar}} 不执行（false/true/else/then/多 setvar/嵌套 if/变量简写 falsy），期望值逐字取自收割证据禁手推；ST 非确定性仅来自 getUniqueVariableId 时间戳 id → 每测注入新鲜 MapVariableStore 同等隔离；求值后 store.get 断言复刻 e2e
│   │       │   ├── regex/
│   │       │   │   ├── RegexEngineGoldenTest.kt · golden 单测：读 regex_golden.json（**混合基线** = 26 例 Python-一致（≡ST）+ 10 例活体 ST 重录（探针 probe-regex{,2}.mjs 取证，per-case note = ST 坐标），36 用例）逐条断言输出文本 + applied 记录（why/placement 中文串逐字、scope 码）
│   │       │   │   ├── RegexEngineTest.kt · 行为单测：JS 原生命名组（Python 参照编不过 = 刻意偏差）、g 旗标全替换（无 g 首个/替换串逐匹配重建 $1/空匹配 JS lastIndex 前进/无匹配记录）、ephemerality/深度/substituteRegex 元数据不影响执行、空过滤列表 = 不过滤、坏脚本不阻断、引擎无状态
│   │       │   │   ├── RegexEngineStAlignmentTest.kt · ST 对齐单测 27 例（探针收割期望，零手推）：trim-on-named/$0、命名组未参与 → ''、{{MATCH}} 大写、$0 数字组、$10 十组、$& 字面、组值含 $ 字面、越界三态怪癖、空文本/空 findRegex、x 旗标/(?P< 编译死、多行两形态、旗标白名单 4 违规字面回退、u/d 旗标、macroEval 钩子逐 match 调用计数、钩子 null 模板字面
│   │       │   │   ├── RegexEngineMacroGoldenTest.kt · 宏钩子 golden 单测：读 regex_st_macro_golden.json（5 case，活体 ST + TavernMacroResolver 钩子收割）——替换串 {{newline}}/{{reverse}}/未知宏 raw/trim 条目宏折算 ×2；assertEquals(5) 守卫
│   │       │   │   ├── DisplayRegexTransformerTest.kt · 显示通道行为单测 12 例：ephemerality 四象限镜像、角色路由 + Thinking 恒 REASONING、WORLD_INFO/SLASH 永不进聊天显示、非文本 part 原样、显示深度最新=0 + 窗口 + 未设 -1/-1 不限深、disabled + 串行顺序、空脚本表原列表实例、无变化保原 part 实例、g 旗标八股抹除 + 命名组全替换、macroEval 钩子 3 例
│   │       │   │   ├── DisplayMacroEvaluatorTest.kt · 显示/编辑宏求值器行为单测 5 例：注入面身份宏折叠（{{user}}/{{char}}/{{model}}/{{persona}}）/ feedChat 时间线聊天宏（{{lastMessage}}）/ 烘焙幂等（烘焙后 prompt 期重求值 = 恒等）/ 未知宏 raw 保留（{{nope}} + {{chatId}} 证伪——ST 无 {{chatId}} 宏注册、chatId 仅 {{pick}} 哈希种子源）/ update 刷新上下文（快照发布 → eval 惰性应用，跨调可见新值）
│   │       │   │   ├── DisplaySkinFingerprintsTest.kt · 换肤持久指纹单测 6 例：宏指纹同值恒同 + 五值各变其一即变 / 宏指纹不含 messages·时间（定格语义）/ 脚本指纹全值等恒同 + 换序变 + findRegex·replaceString·disabled·minDepth 任一变即变 + 增删变 / 原文内容指纹编辑即变 / 求值器 contextStamp 随五值刷新发布
│   │       │   │   ├── RegexRunBudgetTest.kt · 显示通道预算单测 10 例：不传预算 = 现行行为逐字节不变 / 预算在限内不改结果 / 累计文本超长停链 / 总耗时超预算停在检查点（首条产物保留）/ 合法放大**不被**拦（D3 修订锁定）/ 失控产物作废该条且后续继续 / 慢脚本先记名单再跳过 / 名单不参与无预算通道 / 编译缓存命中且编译死不入缓存 / 慢名单经 installed store 跨「进程」存活（mark 即落盘、重装入即载入）
│   │       │   │   ├── PresetPressureBudgetTest.kt · 真实预设压力夹具 3 例（findRegex 逐字取自 Izumi 1002.json 的 extensions.regex_scripts）：预算耗尽时整链不换肤（记降级 + why，无预算则跑满 3 条）/ 预设选项栏 8KB 级放大替换不被闸 / 失控产物只作废该条、后续脚本在原文本上继续；⚠ 只断言行为不断言壁钟
│   │       │   │   └── StRegexMapperTest.kt · 行为单测：单脚本全字段、缺省对齐 Python（runOnEdit false/minDepth null）、regex_scripts 批量（未知 placement 丢弃、无名回落「导入脚本-N」、id 互异）、scriptName 优先于 name + 未知根 → 空列表、regexes 旧键回落、mapPresetBuiltIn 仅认 extensions 数组、Writer→Mapper 往返全字段保真、{regex_scripts:[…]} 组导出 bundle 经 mapMany 回环（组导入导出同键面）
│   │       │   ├── worldbook/
│   │       │   │   ├── WorldBookGoldenTest.kt · golden 单测：读 worldbook_golden.json（18 用例，Python 权威引擎生成），Kotlin 跑同一条链（收集 → 合并 → overrides → 过滤 → 激活 → 分位/分组/拼接）逐字段逐字节断言；tianshu_shape = 天书江湖录组装报告世界书段形状复现；⚠ activation_gates 用例 expect 已按 ST matchKeys 语义手工修订，不可用 Python 生成器重刷
│   │       │   │   ├── WorldBookBehaviorTest.kt · 行为单测：array_reverse 未打标兜底（Python 会崩路径）、装饰器 ASCII \w 对齐 JS、probability 死代码、merge 重打标、Collector 休眠书级开关回归钉 + 字段映射、var 钩子、8 桶恒在、formatWi 怪癖、ST 配置名回落、递归末尾追加、matchKeys ST 语义 6 例（平文本元字符字面量/斜杠正则自带旗标覆盖条目选项/畸形斜杠形回退字面量/大小写敏感/单词边界 × 多词退化/副关键词同核）
│   │       │   │   ├── StLorebookMapperTest.kt · 行为单测：独立 lorebook entries 对象映射（disable 反转/AT_DEPTH/selectiveLogic/order→sortOrder）、无名回落 + entries 数组 uid、卡内嵌 character_book（position int 优先、数字 0 判 AFTER 怪癖、enabled 缺省 true）、匹配选项 case_sensitive/match_whole_words 独立文件/卡内嵌双路读取
│   │       │   │   └── StLorebookWriterTest.kt · 往返单测：独立面→StLorebookMapper.map 全字段 assertEquals（覆盖 AT_DEPTH/OUTLET 位置码、selectiveLogic、概率扩展、默认值条目）/ 卡内嵌面→CharacterCardAssetMapper.bookOf 与 StLorebookMapper 卡分支双读取面往返 / toPrettyJson 文本往返 / ST 原生形状钉形（独立面数字 uid、卡面数字 id）
│   │       │   ├── preset/
│   │       │   │   ├── PresetGoldenTest.kt · golden 单测：读 preset_golden.json（9 用例，Python assembler.build() 生成），Kotlin 跑 StPresetMapper→PresetExpander 逐字节断言轨迹/msgs/参数包；repo-miss 轨迹行按文档化偏差过滤
│   │       │   │   ├── PresetExpanderBehaviorTest.kt · 展开行为单测 3 例：marker∧槽位双条件的槽位回退（marker=false 用自有 content / marker=true 槽位缺键回落自带词 / 槽位有键取槽位）、同位深度组按传入顺序保序、内置默认预设「开箱即用」验收（顺序/停用项/槽位与轨迹全量）
│   │       │   │   ├── PresetMapperBehaviorTest.kt · 导入导出行为单测 10 例：repo-miss 导入期丢弃保位、role 缺失轨迹偏差（Python 打印 None）、缺 enabled 键=停用、未挂载块偏移追加、组选择/首组回退、重复 identifier 后者覆盖、prompt 字段映射、模板/实用/配置 12 键映射+裁剪键忽略、导出 null 不落键+内置正则 extensions 往返、prompts[] 只写 identifier 且裸 UUID 往返恒等
│   │       │   │   └── PresetTestSupport.kt · 预设行为测试共用夹具（非测试类，顶层 internal）：stJson（解析内联 ST 导出 JSON）+ pe（造预设条目：idx/identifier/content/marker/enabled/role）
│   │       │   ├── pipeline/
│   │       │   │   ├── PipelineGoldenTest.kt · golden 单测：读 pipeline_golden.json（9 用例，Python assembler.build() 全链生成），Kotlin 跑 PromptBuilder.build 完整十三步逐字节断言 messages(role/slot/content)+采样 10 键+未替换宏+展开轨迹（repo-miss 行过滤）；例外：regex_placements/regex_only_names 两用例 expect 已按 ST 真实语义手订（勿用生成器重刷，见 KDoc）
│   │       │   │   ├── PromptRouteResolverTest.kt · 模式路由解析矩阵 9 例（effectiveMode 两例：未覆盖继承/覆盖压过 + resolvePayload 七例：就近会话压助手/未绑下沉助手/悬空下沉不报错/助手悬空下沉内置/全空回落内置/内置缺失空注入/空串视同未绑）：内存假库注入 lambda，零 Android 依赖；路线在管线里的接线（B3）不在此面
│   │       │   │   ├── PromptBuilderBehaviorTest.kt · 行为单测：卡校验单源裸字段名消息、cardRequire 容忍空开场白、无历史 early 正则、cardOverride truthy、wrap 空模板恒等、dropEmpty=false 保留空消息、EXT_KEYS 序注入 + 未知键忽略、{{user}}/{{persona}} 接线、Mapper 图片挂载/角色映射/输入拆分、正则 macroEval 接线 2 例、historyOf 摘要行保留为 assistant 行
│   │       │   │   ├── PromptBuilderSimpleRouteTest.kt · 简单路线行为单测（未绑定预设 = 零注入形态）：输出面 = system（助手级系统提示）在最上方、其余全是 chatHistory 行、无 charDescription/main/jailbreak 槽且 trace 空 / 系统提示空白 → 一条 system 都不发 / 宏照跑 / 未替换宏上报 / from_card 空 assistant 回落开场白 + 空白行丢弃 / 采样恒手动三件套 / 卡校验闸门同 build
│   │       │   │   ├── PipelineRegexRoutingTest.kt · 行为单测（ST 路由语义，st_req.txt 实证）：槽位 → placement 映射表、promptVisible 四象限、applies 过滤电池（kind/白名单/深度闭区间/onlyNames/disabled）、系统块永不吃聊天正则、maxDepth 窗口从最新聊天消息数、纯显示皮肤脚本不进 prompt、g 旗标全替换 + 显示镜像三测（displayVisible/深度守卫双通道同构/displayApplies 电池）
│   │       │   │   ├── ChatInputMapperAttachmentTest.kt · 文档附件 url 解码对拍台 2 例：中文扩展名文档进提示词取到真实内容（前置断言「url 确含 % 转义 + 裸剥前缀确解不出」防经 localPathOf fallback 假绿；辅助函数造 file:// + 空 authority 形态，⚠ 不能用 File.toURI()——Windows 上产单斜杠 file:/C:/ 过不了前缀判定）/ 非 file 协议 url 仍走「[ERROR: 文件不存在]」降级
│   │       │   │   ├── PipelineDeriveRunner.kt · 推算跑手（非断言测试）：读 design/testcases/pipeline 用例清单 + ST 原生材料，经应用同款导入 mapper + ChatPromptAssembler 接线语义跑 PromptBuilder 全链，渲染扁平化报告写 out/<id>.txt；单消息失败不抛异常、渲染含栈底 15 帧的失败报告；⚠ 跑手自留「无预设文件 → DefaultPresetFactory」兜底为非应用行为（应用未绑定走简单路线）
│   │       │   │   └── PipelineDeriveRunnerTest.kt · 推算入口（无断言）：扫用例目录逐个推算并打印；专用任务 :core:domain:derive（-PderiveDir= 换目录，stdout 直通），常规 test 顺带跑、目录缺失安静跳过（Gate B 验收按用户裁决在 scratch 副本跑：F:\ST\Test 只读，out/ 重生成需确认）
│   │       │   └── card/
│   │       │       ├── AssistantCardMapperTest.kt · 收口单测 6 例：16 字段三方向对拍 + toCardFields(fromCard) 互逆 / overlay 本机配置保留（id/模型/背景/采样/绑定）/ pipelineCardOf 两路线 systemPrompt 分叉 + 10 字段直映 / macroContextOf charPrompt 空白回落 / card_golden.json 七用例「parse→fromCard→toCardFields→writer→parse」金往返字段零损
│   │       │       ├── CardGoldenTest.kt · golden 单测：读 card_golden.json（7 用例，Python 合成真实 PNG/JSON 文件经 loader.load_card() 全链 + norm_card_entry + regex norm 生成），Kotlin 解码 base64 文件字节跑 CharacterCardJsonParser.parse 全链逐字节断言 16 字段 / 内嵌书 15 键 / 内嵌正则 14 键+scope/owner/preset
│   │       │       ├── CardParserBehaviorTest.kt · 行为单测：签名/截断/无文本块/无 ccv3-chara 关键字/JSON 顶层非对象抛错、ccv3 顶层非对象回落 chara、关键字大小写不敏感、zTXt 解压、data=null 照常归一（文档化偏差）
│   │       │       └── CharacterCardWriterTest.kt · 往返单测：16 字段→CharacterCardJsonParser.parse 逐字段 assertEquals / 内嵌私有书+私有正则往返（脚本 id 拉平对拍——parser 重生成 rx-N）/ spec+spec_version（字符串 "2.0"）根键恒写 / 无资产不写 character_book 与 extensions 键 / toPrettyJson 文本再解析
│   │       └── resources/
│   │           ├── macro/
│   │           │   ├── gen_macro_golden.py · 【封存·勿重跑】golden 基准生成器（import st_pipeline/macro_engine.py，固定时钟）——macro_golden.json 以活体 ST 新引擎重录为准（ST 为最高参照，Python 为低级参照），重跑本脚本会以封存引擎覆盖活体裁决结果，禁止
│   │           │   └── macro_golden.json · golden 基准数据（116 例：isolated 77 / sequence 32 / noTrim 3 / unresolved 4；活体 ST 新引擎重录，47 例期望变更逐条 note 标注裁决编号、意外差零，_meta 含防重生成守卫；Kotlin 测试经 classpath 资源读取）
│   │           ├── macro-engine/
│   │           │   ├── macro_engine_golden.json · 新宏引擎 golden 基准（276 条 {suite,name,input,vars?,expected,warnings?}；design/功能/新宏引擎接入/mining/harvester 对活体 ST 1.18.0 重放官方 e2e 收割：双跑一致+原断言通过+真实引擎输出，零手推；Gate E2 验收基准，Kotlin 测试经 classpath 读取）
│   │           │   ├── macro_lexer_golden.json · 新宏引擎 Lexer golden 基准（74 条 {suite,name,input,tokens[{type,text}],errors?}，含 10 条错误用例的完整 chevrotain 错误对象 offset/line/column/length/message；Gate L 验收基准）
│   │           │   ├── macro_relational_cases.md · 关系型用例清单（46 条 = 39 relational〔多步 evaluate/内联 API 操纵：pick 播种×7、动态宏×13、前后处理器×8、scoped×5、flags×3、arity/type×3〕+ 7 nondeterministic〔延迟求值随机 id〕；按各条「移植要点」手工移植为性质断言/API 单测，禁止手推期望值）
│   │           │   └── token_name_map.json · MacroTokenType 枚举名 → ST chevrotain token 原名映射（40 条；golden 对拍经此映射，MacroLexerGoldenTest 断言与枚举完全一致，漂移即失败）
│   │           ├── regex/
│   │           │   ├── gen_regex_golden.py · 【封存·勿重跑】golden 生成器（import st_pipeline/regex_engine.py 跑 36 用例）——基线以活体 ST 裁决重录为准，重跑 = 回退已裁决基线，禁止执行；仅留档
│   │           │   ├── regex_golden.json · golden 基准数据（**混合基线**：26 例 Python-一致（≡ST）+ 10 例活体 ST 重录——_meta 块（rerecorded/authority/source/diverged:10/matched:26/guard）+ per-case note（ST 坐标 + probe 佐证）；Kotlin 测试经 classpath 资源读取）
│   │           │   └── regex_st_macro_golden.json · 宏钩子 golden 基准（5 case：替换串 {{newline}}/{{reverse}}/未知宏 raw/trim 条目宏折算 ×2；活体 ST 引擎 + TavernMacroResolver(MacroContext()) 钩子收割，mining/probe-regex{,2}.mjs EXTRA 组，_meta 记权威坐标 engine.js:444/:460）
│   │           ├── worldbook/
│   │           │   ├── gen_worldbook_golden.py · golden 基准生成器：import st_pipeline/worldinfo.py 跑 18 用例全链（merge/apply_overrides/activate_recursive/split_by_position/join/format_wi/group_depth）产出基准（重新生成 = python 本文件；array_reverse+未打标路径 Python 会崩不进 golden）
│   │           │   └── worldbook_golden.json · golden 基准数据（Python 产出，Kotlin 测试经 classpath 资源读取）
│   │           ├── preset/
│   │           │   ├── gen_preset_golden.py · golden 基准生成器：调 st_pipeline/assembler.build()（中和卡/世界书/正则，squash 关）产出 9 用例期望轨迹+msgs，并用 WI 权威函数自算 slots/depthGroups/hist 作 Kotlin 输入（自校验：slots 算错则与 build() 产物对不上）
│   │           │   └── preset_golden.json · golden 基准数据（Python 产出，Kotlin 测试经 classpath 资源读取）
│   │           ├── pipeline/
│   │           │   ├── gen_pipeline_golden.py · golden 基准生成器：调 st_pipeline/assembler.build() 跑 9 用例全链（宏/世界书/正则/预设/扩展/squash/采样全开）；WI.collect monkeypatch 成归一书直建桶（文件加载怪癖 = 卡导入边界，下游全权威）（重新生成 = python 本文件）
│   │           │   └── pipeline_golden.json · golden 基准数据（Python 产出，Kotlin 测试经 classpath 资源读取）
│   │           └── card/
│   │               ├── gen_card_golden.py · golden 基准生成器：合成真实 PNG（tEXt/zTXt/iTXt × ccv3 优先/坏块回落/IEND 后诱饵忽略）与 JSON（BOM/V1/V2/V3/dict 形 entries/position 怪癖）卡文件，调 st_pipeline/loader.load_card() 全链解析 + norm_card_entry + regex norm 产出期望（存储强转规则 = CharacterCardAssetMapper 镜像）（重新生成 = python 本文件）
│   │               └── card_golden.json · golden 基准数据（Python 产出，含合成文件字节 base64，Kotlin 测试经 classpath 资源读取）
│   ├── database/                   · Room 持久化（Android library · 依赖 Room + ksp）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（**无 androidTest / 不导出 schema**；无迁移链与 `schemas/`，清库重建是唯一升级路径）
│   │   ├── AndroidManifest.xml     · 模块清单（Android library）
│   │   └── src/main/java/com/mine/minechat/core/database/
│   │       ├── db/MineChatDatabase.kt · Room 数据库（15 表 **version=37**，**不导出 schema**；⚠ **五列**带 `@ColumnInfo(defaultValue)` ⇒ 默认值须 ≡ core:model 常量：`model.wire_id`("")、`model.context_tokens`("0")、`assistant.compress_trigger_percent`("0")、`assistant.compress_keep_percent`("30")、`assistant.prompt_mode`("SIMPLE")；★ 预览期口径：schema 变更 = bump version + 清库重建、**不写迁移**（`fallbackToDestructiveMigration`），详版 design/claude/architecture.md §5.1 末；当前 **v37 = assistant 加 prompt_mode（NOT NULL DEFAULT 'SIMPLE'，路线唯一权威）+ session 加 prompt_mode（可空 = 会话级覆盖，null = 继承助手）**〔提示词模式路由 B1〕；转正式版前须重建迁移链；RAG 知识库另走独立桶 knowledge.db 见 core/knowledge）
│   │       ├── entity/             · 16 实体
│   │       │   ├── AssistantEntity.kt · 助手实体（列：local_tools/enabled_mcp_tools 逗号列表 + **思考三列 thinking_config_openai/_google/_claude**（各存该协议 ThinkingConfig 整包 JSON，空串=未配置⇒请求时回退协议默认；形状对齐 provider 的单份 base_url/path 先例（2026-10-20 格式定型后 provider 只余一份连接配置）——协议集编译期钉死在映射层，改枚举名=编译报错而非静默丢数据） + ST 绑定段：**prompt_mode（NOT NULL DEFAULT 'SIMPLE'，带 defaultValue 声明 ⇒ schema 真校验，默认值须 ≡ core:model `PromptMode.DEFAULT`，一致性由 PromptModeRoundTripTest 钉）** + preset_id/world_book_enabled/regex_enabled + knowledge_base_id 软引用 + workenv_id 软引用（工作环境，不声明 defaultValue 照前行先例） + image_model_id 软引用（生图模型，2026-10-18 v31 加列，同款不声明 defaultValue） + 压缩四列〔见 自动压缩/方案.md〕；⚠ 后两压缩列带 `@ColumnInfo(defaultValue)` ⇒ schema 真校验，默认值须 ≡ core:model 常量；模型引用无 FK，删模型由 AssistantDao.clearOrphanModelRefs 清悬空）
│   │       │   ├── ProviderEntity.kt  · 提供商实体（单份 base_url/path + type/apiKey/enabled/sort_order——格式创建即定型，2026-10-20 六列并为两列）
│   │       │   ├── ModelEntity.kt     · 模型实体（id=UUID 主键（存量行=旧 wire 名保留）+ wire_id 请求用模型名列 + provider_id FK + context_tokens 模型级上下文窗口列（DEFAULT 0=未手填；消费侧回落 `DEFAULT_CONTEXT_TOKENS` 262000；⚠ 本列声明了 @ColumnInfo(defaultValue)，导出 schema 带 DEFAULT 且 Room 校验真比较））
│   │       │   ├── SessionEntity.kt   · 会话实体（assistant FK CASCADE + parent_session_id 子会话标记索引 + origin_message_id 出生锚〔故意无 FK——孤儿由扫除口清〕+ prompt_mode 可空列〔null=继承助手注入模式，非 null=会话级覆盖〕）
│   │       │   ├── MessageEntity.kt   · 消息（★树节点：parent/swipe/version；prompt/completion/cached 三列 2026-10-17 语义升级「末轮快照→本次生成累计」+ last_prompt/last_completion/last_cached 三列 = 最后一轮真实 usage〔2026-10-22 上下文环〕+ stats_* 五任务级统计列〔请求数/模型·工具耗时/TTFT 和与计数，v29〕）
│   │       │   ├── MessagePartEntity.kt · 消息分片实体（folded_from_id/folded_to_id 两可空列仅 type='summary' 有值；type 是 TEXT 自由字面量⇒新增取值不改 schema，字面量契约由 MessagePartTypeContractTest 钉住——防止回读静默丢分片的唯一护栏）
│   │       │   ├── McpServerEntity.kt · MCP 服务器实体（transport/url/command/args/headersJson/enabled/sort_order）
│   │       │   ├── PresetEntity.kt · 预设头实体（presets：id/name/model_params_json 值对象列；软引用根，无 FK）
│   │       │   ├── PresetEntryEntity.kt · 预设明细实体（preset_entries：复合主键 preset_id+entry_index，FK→presets 级联；**条目身份 = identifier**（ST 保留词或自建裸 UUID，兼编辑器 key）；marker/mounted/injection_* 槽位）
│   │       │   ├── WorldBookEntity.kt · 世界书头实体（world_books：owner_assistant_id null=全局/非null=助手私有，FK→assistant 级联）
│   │       │   ├── WorldBookEntryEntity.kt · 世界书明细实体（world_book_entries：复合主键 world_book_id+entry_id，FK→world_books 级联；keys/position/order 等 + case_sensitive/match_whole_words ST matchKeys 匹配选项两列（v18））
│   │       │   ├── RegexScriptEntity.kt · 正则脚本实体（regex_scripts：三来源同表 owner/preset/group 列区分，FK→assistant+presets 级联；group_id 无 FK 靠仓库事务级联）
│   │       │   ├── RegexGroupEntity.kt · 全局正则组实体（regex_groups：id/name/时间戳；成员关系在 regex_scripts.group_id 列）
│   │       │   ├── AssistantWorldBookEntity.kt · 助手↔全局世界书 引用连接表（assistant_world_book：复合主键 + 双 FK 级联 + sort_order 引用序）
│   │       │   └── AssistantRegexScriptEntity.kt · 助手↔全局正则 引用连接表（assistant_regex_script：复合主键 + 双 FK 级联 + sort_order 引用序）
│   │       ├── dao/                · 12 DAO
│   │       │   ├── AssistantDao.kt  · 助手 DAO（getAll suspend 直查 = observeAll 同排序的写后立读口——Flow 值经 invalidation 异步重发射；含悬空软引用清扫 clearOrphanModelRefs = @Transaction 包三个 UPDATE：model_id 指不到 model 行 → NULL、compress_model_id 同况 → ''、image_model_id 同况 → ''（2026-10-18 v31 起），写回值与写入路径逐字一致；删模型 / 删提供商两处调用）
│   │       │   ├── ProviderDao.kt   · 提供商 DAO
│   │       │   ├── ModelDao.kt      · 模型 DAO（含 findIdByWire：(provider_id, wire_id) 查重）
│   │       │   ├── SessionDao.kt    · 会话 DAO（observeByAssistant 侧边栏排除子会话 / observeChildren 子代理面板 / childIds 删父级联 / sweepOrphanChildren 孤儿扫除〔v36：DELETE 锚悬空子会话行〕/ upsert / touch / delete）
│   │       │   ├── MessageDao.kt    · 消息 DAO（树·版本查询 + hasAnyInSession 会话空判定 + loadHomeUsageSnapshot 主页统计单遍聚合（口径 → design/功能/主页统计/方案.md；⚠ role 过滤值由调用侧传 ChatRole.User.name 不写字面量）+ reparentChildren 孩子整体改挂（⚠ 只准在 newParentId 行尚不存在时调用，否则新行自环⇒下游从时间线静默消失）+ HomeUsageSnapshot 投影类）
│   │       │   ├── MessagePartDao.kt · 消息分片 DAO（getByMessage/getBySession；⚠ getBySession 锁定 INNER JOIN message：禁改 IN(:ids)（999 变量上限）与 IN(SELECT…)（退化 SCAN），改前须 EXPLAIN 验证；loadUsageAggRows 按 type×助手聚合（⚠ 图片/文件行 byteTotal 是 path 串长度须忽略）；loadAllAttachmentPaths 清扫引用集（⚠ 须单表无 JOIN 防误删孤儿））
│   │       │   ├── McpServerDao.kt  · MCP 服务器 DAO（observeAll/getById/upsert/delete）
│   │       │   ├── PresetDao.kt     · 预设 DAO（头+明细聚合：observeAll/getById/getEntries/replacePreset 事务重建明细）
│   │       │   ├── WorldBookDao.kt  · 世界书 DAO（头+明细聚合：observeGlobal/getById/getByIds/getByOwner（创建序，组装+ensurePrivateBook 用）/getEntries/replaceWorldBook 事务，无 observeByOwner）
│   │       │   ├── RegexScriptDao.kt · 正则 DAO（observeGlobal/observeByOwner/observeByPreset/observeByGroup（管理 UI 反应式）/getByPreset（组装·导出一次性取）/getById/getByIds/getByOwner/upsert/deleteById/deleteByGroupId（删组级联））
│   │       │   ├── RegexGroupDao.kt · 全局正则组 DAO（observeAll + observeGroupCounts（GROUP BY 聚合流）双流星库层 combine / countScripts / getById / upsert / deleteById + GroupScriptCount 投影）
│   │       │   └── AssistantRefDao.kt · 助手全局引用 DAO（两张连接表 assistant_world_book/assistant_regex_script：get/replace WorldBookRefs + RegexScriptRefs 事务）
│   │       └── di/DatabaseModule.kt · databaseModule：Room 实例（当前 version=30；★ 清库兜底 `fallbackToDestructiveMigration`、无迁移链——口径详版 design/claude/architecture.md §5.1 末）+ 12 DAO 单例
│   ├── datastore/                  · DataStore 设置（Android library · 依赖 core:model）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── AndroidManifest.xml     · 模块清单（Android library）
│   │   └── src/main/java/com/mine/minechat/core/datastore/
│   │       ├── SettingsDataStore.kt · 个性化设置底层读写（颜色模式/主题/动态颜色/自定义主题 JSON + 特效 5 键 + 用户档案 3 键 + 字体组 1 键 + 崩溃日志开关 1 键；偏好域 2026-10-14 拆至 PreferenceSettingsDataStore；themeSettings/userProfile 每次发射顺写各自 SP 镜像 + 同名 Snapshot() 首帧同步快照；effectSettings 顺写 effect 镜像 + effectSettingsSnapshot()——毛玻璃/涌动/侧边栏重进首帧不闪默认态）
│   │       ├── PreferenceSettingsDataStore.kt · 偏好开关域底层读写（十六键自成一体拆出：markdown/latex/mermaid/html/rich_html/auto_scroll/haptic/nav_button/restore_last_session/user_avatar/message_bubble/assistant_header/date_time/token_stats/fold_thinking/http_body + 流 + 十六 setter；preferenceSettings 每次发射顺写偏好 SP 镜像 + preferenceSettingsSnapshot() 首帧同步快照——根治重进首帧富路由两门误判「关」闪源码卡；与 SettingsDataStore 共用同一 settings DataStore 实例；restore_last_session setter 顺写启动镜像）
│   │       ├── PreferenceMirror.kt · 偏好开关十六键 SP 镜像（internal，preference_mirror：write 随偏好流发射顺写 + snapshot 同步读出；供 ChatScreenData 的 initialValue——双击往返重进时 mermaid/richHtml 不再以默认「关」起步把 html/mermaid 围栏闪成一帧源码卡再翻快照卡〔真机取证路由双判 3/3〕；DataStore 仍为唯一权威源，镜像失效最坏 = 闪一帧等同旧行为）
│   │       ├── EffectMirror.kt · 特效四键 SP 镜像（internal，effect_mirror：avatar_surge/message_animation/glass_blur/sidebar_mode；write 随特效流发射顺写 + snapshot 同步读出；供 ChatScreen 的 initialValue——重进首帧毛玻璃等不再闪默认态再翻真值〔真机取证「毛玻璃关→开」翻转 2/2〕；DataStore 仍为唯一权威源）
│   │       ├── ThemeMirror.kt · 主题四键 SharedPreferences 镜像（internal，theme_mirror 微型 SP 文件：write 随主题流发射顺写 + snapshot 同步读出供 MainActivity 首帧 initialValue——根治「先默认主题 1-2 秒后闪切」；DataStore 仍为唯一权威源，镜像失效最坏 = 闪一帧等同旧行为）
│   │       ├── ProfileMirror.kt · 用户档案三键 SP 镜像（internal，profile_mirror：名称/头像/设定；write 随 userProfile 流发射顺写 + snapshot 同步读出；供头像共享元素两端与聊天页用户头做 initialValue——根治转场首帧飞兜底首字母「M」〔overlay 画的是目标端冷组合首帧〕；DataStore 仍为唯一权威源，镜像失效最坏 = 闪一帧等同旧行为）
│   │       ├── StartupMirror.kt · 启动指针四键 SP 镜像（internal，startup_mirror：模型/助手/会话三指针 + restoreLastSession 开关；写入=指针落盘处顺写 + Bootstrap 每次冷启权威回填；供 ChatSelection 构造期同步读首帧预填，镜像失效最坏=退回异步路径；writeAssistantAndSession 助手+会话两键单次提交，防「新助手+旧会话」错配）
│   │       ├── SelectionDataStore.kt · 选中态底层读写（模型/助手/会话指针 3 键重启恢复；三 set 顺写启动镜像 + startupSnapshot()/syncStartupMirror() 镜像两口；setAssistantAndSession = 一次镜像提交 + 一次 edit{} 写双键 ⇒ DataStore 与 SP 镜像双双原子）
│   │       ├── ToolDescriptionDataStore.kt · 工具描述覆盖底层读写（工具名→描述 JSON 落盘 1 键）
│   │       ├── ToolSettingsDataStore.kt · 工具级配置底层读写（tool_settings.preferences_pb；hanime_cookie + mcp_long_task_servers 两键，后续工具组配置在此加 key）
│   │       └── di/DataStoreModule.kt · dataStoreModule：五个 DataStore 实例单例（settings 常规域 + settings 偏好域拆分单例）
│   ├── network/                    · 网络（Android library · 依赖 core:domain + core:model）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── AndroidManifest.xml     · 模块清单（Android library）
│   │   ├── src/main/java/com/mine/minechat/core/network/
│   │   │   ├── util/JsonOrNull.kt  · null-safe JSON 取值助手（jsonObjectOrNull/jsonArrayOrNull/jsonPrimitiveOrNull，对齐 MR）
│   │   │   ├── util/MergeJson.kt   · JsonObject.deepMerge 深度合并（overlay 的 JsonNull 键=从基体摘除，**嵌套层递归摘除**：嵌套对象先自清一遍，清空后连父键一并摘〔`{"thinkingConfig":{}}` 无意义不发〕；两侧同为对象递归合并、标量覆盖；供三协议 wire 体注入 extraBody 思考配置——Gemini 默认档的 `thinkingLevel: null` 靠它整个不发）
│   │   │   ├── chat/ChatStreamFormat.kt · 流式协议抽象（internal interface：buildRequest/accumulateToolCalls/parseDelta/parseUsage/marksStreamEnd（本轮语义结束哨兵，默认 false——Claude 走 message_stop 不需实现）+ 共享助手 streamJson/ToolCallAcc 累加器（含 **thoughtSignature** 槽——Gemini part 级签名，其余协议恒 null）/图片编码/URL 拼接）
│   │   │   ├── chat/OpenAiStreamFormat.kt · OpenAI 兼容 SSE 实现（Bearer 请求体/tools function 包装/tool_calls 分片累积/reasoning+content 解析/usage 含缓存命中/finish_reason 结束哨兵 marksStreamEnd（正则匹配，不为热点路径加 JSON 解析）；请求体尾部 deepMerge extraBody）
│   │   │   ├── chat/ClaudeBetaHeaders.kt · Claude **思考类 beta 能力 ⇒ `anthropic-beta` 头**的配对推导（2026-10-13）。官方把「前缀绑定」与「进度更新摘要」做成**字段 + beta 头成对**（缺头即 400 `That setting requires the \`thinking-binding-controls-2026-08-01\` value in the \`anthropic-beta\` header.`），而本项目思考配置是**用户自由书写的 JSON 模板**、没有「头」这个编辑面 ⇒ 用户照文档写对字段也必 400；此处把配对一处收口：模板真用了 `thinking.block_binding`（且非 null）→ 加 `thinking-binding-controls-2026-08-01`，`thinking.display == "updates"` → 加 `thinking-display-updates-2026-08-18`，两者并存逗号合并，**都不需要则一个头都不发**（不改多数用户的请求形状）。⚠ 实测边界：Merge 网关**不透传该头**（用「必须带头否则 400」的 `display:"updates"` 判别：无头亦 200、bogus 值亦 200）⇒ 配对逻辑**只有文档依据、未能端到端验证**
│   │   │   ├── chat/ClaudeStreamFormat.kt · Claude SSE 协议实现（x-api-key + anthropic-version + **按需 anthropic-beta**（见 ClaudeBetaHeaders；只有模板用了 `block_binding`/`display:updates` 才发，默认不发）/system 顶层 + tool_use·tool_result 块/content_block delta 累积/message_delta usage；请求体尾部 deepMerge extraBody——Claude 那份模板注入 `thinking:{type:adaptive,display:summarized}` + `output_config.effort`）；**思考块往返**（2026-10-13，官方硬要求：工具回环内 assistant 的 thinking/redacted_thinking 块必须**原样**回传，重建或丢弃即 400）——收侧 accumulateNativeBlocks 三段式拼块（`content_block_start` 起块 → `thinking_delta` 拼文本 → `signature_delta` 给签名；redacted_thinking 的密文在 start 的 `data` 一次性给全）+ accumulateBlockOrder 按 index 记块序（**先判 delta 类型再落槽**：正文的 `text_delta` 同样带 index，先 getOrPut 会白建 type=null 空槽——2026-10-13 真实流回放发现）；发侧 content 组装与封块逻辑见 ClaudeContentBlocks.kt；块只取 `protocol == Claude` 那一份防串味）
│   │   │   ├── chat/GeminiStreamFormat.kt · Gemini SSE 实现（:streamGenerateContent?alt=sse/functionCall·functionResponse/thought 思考解析（2.5 标志位·3 字符串）/**thoughtSignature 往返 + 占位值兜底**（与 functionCall 同级挂 part 上，Gemini 3 对当前 turn 内每个 FC 强制校验、漏传 400；**真机实证并行时仅第一个 FC 带签名、第二个无**——收侧两遍扫描：先摘无 FC 部件捎带的孤儿签名〔**真机实证流式末行形态即 `{"text":"","thoughtSignature":"…"}`**，签名确实落在空 text 部件上〕，再建 FC 槽位内联归属，孤儿只在无内联签名时回填首个缺签名者，防并行错配；发侧原样写回该 part；**gemini-3 系真签名缺失时给首个 FC 补 `skip_thought_signature_validator`**〔官方跳过校验魔法串，照 ST prompt-converters.js:574；**真机实证：缺签名 400、换占位值 200**；且乱填非 base64 串同样 400（`Base64 decoding failed`），该魔法串本身合法 base64 故可用；2.5 系签名可选故不补，后续并行 FC 不补——不越界伪造〕；带工具调用的 model 消息**先回填同轮正文 text part 再排 FC**，原先正文被静默丢弃）/usageMetadata/finishReason 结束哨兵 marksStreamEnd（Gemini 从不发 [DONE]；**真机实证流式含 finishReason、不含 [DONE]**）；**工具结果消息 role 必须是 `user`**（真机实证：写 `function` 即 400 `Role 'function' is not supported`），`functionResponse.name` 必须是**函数名**（真机实证：空名即 400 `function_response.name: Name cannot be empty.`；不能拿调用 id 充数，故读 `PromptMessage.toolName` 而非 toolCallId）；尾部 deepMerge extraBody——Gemini 那份模板注入 `generationConfig.thinkingConfig.{thinkingLevel,includeThoughts}`，默认档的 null 由递归摘键吃掉；⚠ 顶层出现未定义字段即被 proto-JSON 解析器 400 硬拒，故请求侧必须按协议取配置）
│   │   │   ├── chat/ChatStreamRepositoryImpl.kt · 流式客户端主干（OkHttp + data: 行循环 + formatOf(ProviderType) 三协议归一 + httpFailureMessage 非 2xx→可读文案；取消感知：看门狗协程 awaitCancellation→finally call.cancel()（invokeOnCompletion(onCancelling) 是 Internal API 被拒），阻塞读被唤醒抛的 IOException 在 Job 已取消时收敛为 CancellationException，循环内 ensureActive 兜心跳行无挂起点；停滞看门狗：读超时=字节间隔语义，首字节前 120s、首行后 60s，超时经 InterruptedIOException 中断收尾；sawEndSentinel 记 [DONE]/marksStreamEnd，只记不收流；流尾三分：解析器已结/哨兵或工具齐→补 Done/都无→Failed；**流尾还发协议专有块与块序**——accumulateNativeBlocks 收齐后经 claudeNativeBlockOf 封块发 NativeBlockReceived（**无签名者丢弃**〔回传无意义且会 400〕），accumulateBlockOrder 按 **index 升序**还原块位次发 ContentOrder；两者都**先于 Done** 发出，以便下一轮已持有块与序）
│   │   │   ├── chat/ClaudeContentBlocks.kt · Claude assistant content 组装（自 ClaudeStreamFormat 拆出，2026-10-13）。**块序保真**（claudeAssistantContent）：按 `PromptMessage.blockOrder` 原样回放块序列，**禁止按类型分组输出**——`text, thinking, tool_use` 这类交错回合下分组会改写成 `thinking, text, tool_use`，即官方明禁的「rearrange」⇒ 400；blockOrder 为空（历史消息/非流式/OpenAI·Gemini 侧构造）时退回「专有块→正文→工具」（Claude 典型产出序，先思考再说话再调工具）；回放用**按类游标**推进（同类块相对序由各自列表追加序天然保序，故粗粒度 kind 序列足以精确还原）；**兜底：顺序表未覆盖的尾块仍发出**（否则即「partially drop」，同样违规）。**封块**（claudeNativeBlockOf）：收→存→发链路中间那一环，单独成函数才可测（收侧字段对、发侧透传对，但中间重建 payload 写错键名/漏字段，两头测试都发现不了）；两种块形态不可混用——`thinking`→`{type,thinking,signature}`、`redacted_thinking`→`{type,data}`（密文在 data，无 signature/thinking 键）；无签名返回 null
│   │   │   ├── chat/ImageEncoder.kt · 图片→base64（GIF 原样，其余 Exif 归一 + JPEG q85，maxDimension 10000/maxPixels 16M；urlToFile 经 AttachmentPaths.localPathOf 解码——裸剥前缀会让转义扩展名图片静默不进请求）
│   │   │   ├── model/RemoteModelRepositoryImpl.kt · 远端模型目录（/models 三协议解析；产未持久化形态 ModelInfo：id=''、wireId=wire 名、type=按 wire 名启发式定型〔含 embed→嵌入 / rerank→重排 / image→生图 / 其余→聊天，大小写不敏感，catalogModel 单点〕，主键由 upsert 查重铸造；带 ModelListCache 结果缓存（TTL 300s/cap 8，键=提供商+配置指纹），forceRefresh 只给 UI 刷新按钮；失败不写缓存不回退过期值）
│   │   │   ├── model/ModelListCache.kt · 模型目录进程内缓存（TTL 过期 + 条数封顶（先清过期、仍满丢取得最早一条）+ ConcurrentHashMap 承并发调用；时钟可注入纯 JVM 测，5 条单测）
│   │   │   ├── http/HttpClients.kt · 全应用唯一 OkHttp 装配点（base = ConnectionPool(5,5,MINUTES) + NetworkDebugInterceptor + connect 30s/write 30s/read 60s 兜底；derived(readTimeoutSeconds){…} 经 newBuilder() 派生（共享池与 Dispatcher 只覆写读超时——读超时强制逐站点声明）；core:tools/Coil 按 OkHttpClient 类型取 base 自行派生（无编译期依赖））
│   │   │   ├── embedding/EmbeddingRepositoryImpl.kt · 文本嵌入客户端（RAG，拍板 5 一期仅 OpenAI 兼容 POST {base}/embeddings：{model, input[], dimensions?}——null 不写键；data[] 按 index 排序保序；读超时 60s；非 2xx/非 JSON 抛友好异常，套路对齐 RemoteModelRepositoryImpl）
│   │   │   ├── embedding/RerankRepositoryImpl.kt · 排序精排客户端（POST {base}/rerank：Jina/SiliconFlow 同款 {model, query, documents, top_n}；results[] 按 relevance_score 降序；失败抛异常=调用方降级纯向量，不配置零调用）
│   │   │   ├── imagegen/ImageGenerationRepositoryImpl.kt · 生图客户端（2026-10-18 图片生成 M1，POST {base}/images/generations：请求体恒两键 {model,prompt}——最小请求=最大兼容不发 size/n/response_format；双形双载体解析 parseImagePayload 纯函数：OpenAI data[].b64_json|url + SiliconFlow images[].url，多张防御收首、b64 优先 url；url 载体经同一 client GET 下载为字节（签名 URL 有时效，拿到字节才算成功）；读超时 120s（生图 5~60s 常态）；非 2xx/缺字段/解码失败抛可读异常——错误文本会进模型可见面，套路对齐 EmbeddingRepositoryImpl）
│   │   │   ├── debug/NetworkLogStore.kt · 网络抓包内存存储（StateFlow 环形缓冲前 50 条，实现 NetworkLogRepository）
│   │   │   ├── debug/NetworkDebugInterceptor.kt · OkHttp 调试拦截器（发出即录→响应/异常补状态码·耗时；敏感头打码/请求体抄 32K；不碰响应体防 SSE 阻塞）
│   │   │   └── di/NetworkModule.kt · networkModule：HttpClients（共享 OkHttp）+ single<OkHttpClient>（= HttpClients.base，供 core:tools/Coil 按类型取）+ ChatStreamRepository + RemoteModelRepository + EmbeddingRepository/RerankRepository（RAG 嵌入/精排）+ ImageGenerationRepository（生图）+ NetworkLogStore/NetworkLogRepository/NetworkDebugInterceptor 绑定
│   │   └── src/test/java/com/mine/minechat/core/network/
│   │       ├── chat/ChatStreamCancelTest.kt · 停止按钮取消感知回归 2 例（本地 ServerSocket 假服务端）：零字节静默期取消→看门狗协程立即 call.cancel() 关 socket（服务端 3s 内观测断连；独立 SupervisorJob scope 防僵尸收流协程拖垮断言）/有心跳无 data 行取消→ensureActive 下一行即抛 CancellationException（修前无挂起点僵死到看门狗）
│   │       ├── chat/HttpFailureMessageTest.kt · HTTP 非 2xx → 用户可读文案映射单测（3 例）：401·403·404 认证权限接口 / 429·5xx 限流服务端 / 其余状态码回退「请求失败（码）」（build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│   │       ├── chat/StreamEndSentinelTest.kt · 结束哨兵单测 4 例：OpenAI finish_reason 非空即结束（stop/tool_calls/美化空格）/null·usage chunk·[DONE] 与正文转义同名字样（\"finish_reason\":）均不误判/Gemini finishReason（STOP·MAX_TOKENS）/Claude 不开此口（message_stop 直接发 Done）
│   │       ├── chat/ThinkingWireBodyTest.kt · 三协议思考注入**请求体**回归 7 例（读 `buildRequest().body` 最终字节，非中间片段）：助手只配 OpenAI 档位时 Gemini 体顶层不出现 reasoning_effort（原 400 事故的防线 = 请求侧按协议取配置）/合并层本身不认识协议故请求侧取对协议是唯一防线（反向钉住，防有人退回裸 buildExtraBody）/Gemini 默认档不发 thinkingLevel 只发 includeThoughts 且采样块仍在/Gemini 选中档出小写枚举值/OpenAI 顶层带 reasoning_effort 且关闭档不发/Claude 默认零注入/空 Map 缺配置时回落协议默认
│   │       ├── chat/ClaudeBetaHeaderTest.kt · Claude `anthropic-beta` **头推导**回归 8 例（2026-10-13 前缀绑定立项）。官方把前缀绑定/进度更新做成**字段 + beta 头成对**，缺头即 400，而本方思考配置只有 JSON 模板没有「头」编辑面 ⇒ 配对必须在代码里补。用例（一律读 `buildRequest()` 真头，非测内部函数）：未注入片段不发头 / **默认思考模板不发头**（多数用户请求形状不得被本特性改变）/ 仅 thinking 不发头 / `block_binding:null` 不发头（该键会被 deepMerge 摘掉 = 等价没写）/ 配 `block_binding` 发前缀绑定头 / `display:"updates"` 发进度更新头 / 两者并存按逗号合并 / 取 `error`（官方默认值）同样发头（字段缺头即 400，与取值无关）
│   │       ├── chat/ClaudeThinkingBlockTest.kt · Claude **思考块内容**回归 16 例（2026-10-13；官方：工具回环内 assistant 的 thinking/redacted_thinking 必须原样回传，重建或丢弃即 400；**真机实证**：最新 assistant 消息内两个 thinking 块无论顺序 A,B 还是互换 B,A 均 400 `cannot be modified. These blocks must remain as they were in the original response.`）。收侧：三段式流（start + thinking_delta + signature_delta）拼出完整块 / redacted_thinking 密文在 start 的 data 一次性收下 / tool_use 块不被误收为专有块 / **正文的 text_delta 不建专有块空槽**（真机回放发现：text 的 delta 同样带 index，先 getOrPut 会白建 type=null 空槽）/ 正文块 start 不入专有块表。发侧：回传时块原样出现在 assistant content / 同轮正文随工具调用一起回传 / 签名逐字节原样不改写（含 `/+= " \` 等易被转义破坏的字符）/ **别家协议的专有块不串进 Claude 请求体**（并集口径的前提）/ 无专有块时 content 只有 tool_use / 纯对话单文本仍走字符串 content / 纯对话带思考块时走数组。**中间环节（封块）**：thinking 封成三键 / redacted_thinking 封成两键（形态不同不可混用）/ 无签名者丢弃 / **完整块经收发两端往返后逐键一致**（不只看签名字符串）
│   │       ├── chat/ClaudeBlockOrderTest.kt · Claude **块序保真**回归 10 例（2026-10-13）。官方：最新 assistant 消息内 thinking 块的序列必须与模型生成时一致，**不得重排**、编辑或部分丢弃（含 redacted_thinking）。与 ClaudeThinkingBlockTest 的分工：那个管**块内容**，这个只管**块序列**，两者独立失效故独立成文件。用例：块序按 content_block_start 的 **index** 记录 / **交错回合不被重排**（text,thinking,tool_use 原样保留——按类型分组输出会改写成 thinking,text,tool_use ⇒ 400）/ 多段思考与工具交错全部保序且签名各自归位 / redacted_thinking 参与块序 / 块序缺失时退回专有块-正文-工具 / **块序未覆盖的尾块仍发出不得丢弃**（partially drop 同样违规）/ 别家协议块不参与回放 / 重复 start 不重复计数 / **块 start 乱序到达仍按 index 还原真实位次** / 多段正文槽位共享合并正文且内容不丢
│   │       ├── chat/GeminiFunctionResponseTest.kt · Gemini **工具结果消息形态**回归 4 例（2026-10-13，**真机实证**）。用真 key 打 `generativelanguage.googleapis.com` 得到两条硬结论：① `role` 必须是 `user`，写 `function` 即 400（`Role 'function' is not supported`）；② `functionResponse.name` 必须是**函数名**，空名即 400（`function_response.name: Name cannot be empty.`），拿调用 id 充数同样不对。用例：role 必须是 user 而非 function / name 用函数名而非调用 id / 响应体原样放 result 键 / toolName 缺失时退化为空串不崩溃
│   │       ├── chat/GeminiThoughtSignatureTest.kt · Gemini `thoughtSignature` **往返**回归 13 例（收侧 accumulateToolCalls + 发侧请求体两端同钉——只钉一端会漏「收对了但发丢了」，而 400 恰由发丢了触发）：单个 FC 签名收下 / **并行只有第一个带签名、第二个保持 null** / 签名落在空 text 部件时回填首个缺签名者 / **同 chunk 内联签名优先、孤儿不得错配给第二个并行调用**（防伪造出第二个签名）/ 顺序多步各自保留 / 非 Gemini 网关无签名字段 / 签名写回 model 消息的 functionCall part / 并行回传时只有第一个 part 带键 / **Gemini 3 缺真签名时首个 FC 补占位值 `skip_thought_signature_validator`、后续并行 FC 不补** / 有真签名不被覆盖 / **2.5 系不注入占位值**（签名可选）/ 非 gemini-3 模型名不注入 / 纯文本消息不受影响
│   │       ├── imagegen/ImageGenParseTest.kt · 生图响应解析 + 请求体契约单测（9 例，2026-10-18）：data b64 解码 / data url 收址 / 同项 b64 与 url 并存 b64 优先 / data 多张收首 / images 形（SiliconFlow）收首 / data 空 url 跳过落 images 形兜底 / 缺字段抛可读异常（错误文本进模型可见面须可转述）/ 非法 b64 抛可读异常 / 请求体恒两键 {model,prompt}（D3 最小请求契约，多余键不发）
│   │       ├── util/MergeJsonTest.kt · 深度合并单测 8 例：顶层 null 摘键 / **嵌套 null 递归摘除**（含空 thinkingConfig 父键整体不落、兄弟键不受影响）/嵌套非 null 合并且保基底兄弟键 / 嵌套 null 只摘自己那层不清空非空父对象 / 标量覆盖 / 空片段与 null 片段原样返回 / 基底无该键时嵌套对象整体并入 / 基底无该键时全 null 嵌套对象不落键
│   │       └── model/ModelListCacheTest.kt · 缓存判据单测 5 例：未过期命中同一实例（阈值 > 边界仍命中）/过期即移除/键失配（只换地址或只换密钥指纹都不命中）/封顶丢取得最早一条而非清空/封顶优先清过期项/空列表是有效结果不被当未命中
│   ├── tools/                       · 工具引擎（Android library · 依赖 core:model + core:domain + okhttp + jsoup + koin；MCP JSON-RPC 协议层 P2 落此，network 只做传输）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（2026-10-17 加 JVM 单测源集：jupiter 三件套 + useJUnitPlatform）
│   │   ├── AndroidManifest.xml     · 模块清单（Android library）
│   │   ├── src/main/java/com/mine/minechat/core/tools/
│   │   │   ├── local/MoegirlTools.kt · 萌娘百科本地工具（moegirl_search/page/sections 三子工具 + moegirlTools(base) 聚合 + MOEGIRL_TOOL_ID；OkHttp GET api.php；三子工具为 class 收共享客户端——工厂里 base.newBuilder() 派生一次爬页面客户端（connect 15s/read 15s）共用，不自建连接池）
│   │   │   ├── local/HanimeTools.kt · Hanime1 本地工具（hanime_search/details 两子工具 + hanimeTools(settings, base) 聚合 + HANIME_TOOL_ID；OkHttp 抓 HTML + 浏览器头，Cookie 经 ToolSettingsRepository invoke 现读；Cloudflare 拦截返回可读指引文本，绝不抛异常；hanimeGet(url, cookie, http) 收共享客户端派生件（connect 15s/read 20s））
│   │   │   ├── local/HanimeParser.kt · Hanime1 页面解析（移植 Python BeautifulSoup → jsoup：搜索列表/详情 watch 页（直链/标签/系列清单）+ extractVid + 数据类）
│   │   │   ├── local/ImageGenTools.kt · 图片生成工具（2026-10-18 图片生成 M1：generate_image 单件 + imageTools(selection,assistantRepo,modelRepo,providerRepo,imageGenRepo,dir) 聚合 + IMAGE_TOOL_ID 组；运行时解析链 ChatSelection→当前助手→imageModelId→模型→provider，照 KnowledgeTool 套路；生成→落盘 upload/gen_<millis>_<4hex>.<ext>（魔数嗅探 PNG/JPEG/WebP/GIF 定扩展名，文件名纯 ASCII = Uri.fromFile 同构）→回显，全失败态 ❌ 可读文本绝不抛；成功 = 双通道并存（r1 策略甲）：text 内嵌文件名+file://URI+markdown 引导、images 带 URI 由 runner 追加 Image part；落盘 = 展示/落库通道，prompt 侧零足迹）
│   │   │   ├── local/AgentRunTool.kt · 子代理派发工具（**纯后台化 2026-10-22**：同步路径整删、无 background 参数，恒后台对齐 DSH）：agent_run 单件 + AGENT_TOOL_ID 组；invoke = 同步校验（可读错误）→ 建后台子代理 → **立即回 jobId**（主聊天生成永不阻塞）；**归属与锚读 AgentSessionContext（会话/助手/模型全随 ambient 会话行——孙代挂子代理名下、切会话不串台；回退全局选中带 MineLog 哨兵）；出生锚 = ambient.replyId（行随消息存亡）**；深度闸：depth+1 < 3 才把 spawn 继续发给子代理；满额（每会话 5 活跃）可读错误
│   │   │   ├── local/AgentSendTool.kt · 子代理续聊投递工具（**纯后台化 2026-10-22，对齐 DSH send_message**）：`agent_send` 同 agent 组——同步校验（守卫读 AgentSessionContext：仅派发上下文会话名下、非运行中）+ 主消息树历史重建 + 新 user 消息**同步落库** → `continueRun` 后台续跑 → **立即回投递确认**；新报告完成时以报告帧通知送达；满额**撤回刚追加的 user 行**（不留孤儿任务行）；可读错误 = 未找到/运行中/跨会话/历史为空/模型不可用/满额
│   │   │   ├── local/AgentToolCore.kt · 子代理工具共享层（run/send/background 三入口共用）：AgentToolDeps（八依赖 + childTools 递归构造 spawn 工具）+ AgentModel 解析（CHAT+TOOL+OpenAI 兼容+启用）+ MAX_STEPS=16/MAX_DEPTH=3 + SYSTEM_PROMPT + 报告帧（带子代理 id 与非指令声明）+ **SubagentRunStore（openChild 建子会话行 + 任务 user 消息〔含出生锚 originMessageId，v36 行随消息存亡〕/ closeChild 整轮 assistant + usage）+ SubagentPartsBuilder（整轮 parts 累积）** + parseArguments（续聊历史重建；坏 JSON 丢调用保文本）
│   │   │   ├── local/TodoWriteTool.kt · 任务清单工具（T2，todo 组）：`todo_write(items)` 整表替换——单步 IN_PROGRESS 约束（多项 = 可读错误不落库）/ 空表清空 / 缺 text·未知状态可读错误；结果回勾选态清单（[x]/[>]/[ ]）回主模型；清单写 TodoListStore（会话内存态，零持久化）
│   │   │   ├── local/ScheduleToolBase.kt · 定时唤醒工具基类（T3）：会话解析 + 时机五档互斥解析（after_seconds/at/daily/weekly/cron）+ 入口 schema + 可读错误
│   │   │   ├── local/ScheduleTools.kt · 定时唤醒四件套（T3，schedule 组）：create（五档之一 + message，回 id/下次时间）/ list（本会话、按时间排）/ update（message/时机/启停）/ delete（仅本会话）
│   │   │   ├── local/AgentBackgroundJobs.kt · 子代理后台运行器（T4b + 纯后台化 2026-10-22 = agent_run/agent_send 唯一执行体）：process scope + `launchCounted` 计数发射（每会话活跃上限 5 全局唯一计数；run/send 共用——实例唯一住 AgentToolDeps.backgroundJobs）；start 建子会话行（含出生锚）→ 回环（onProgress→pushRunningTool 执行中工具行，修三）→ 终稿 + **报告帧完成通知**；运行态统一回环收口落地（顺带修三分支不 markEnded 暗伤）；jobId = 子代理会话 id（面板同锚可查）
│   │   │   ├── local/AgentContinuation.kt · 续聊投递路径（自 AgentBackgroundJobs 拆出守 300 硬门，扩展函数共享计数发射）：continueRun 占坑发射即回 / continueToEnd 续跑回环（续聊不再往下派发；onProgress→pushRunningTool 同款接线，修三）+ 终稿挂链尾 + 报告帧通知 + 取消/失败收口
│   │   │   ├── mcp/                · MCP 远程工具（JSON-RPC 2.0 + SSE/Streamable-HTTP 两传输，实现 domain McpToolRegistry；不做本地 STDIO）
│   │   │   │   ├── McpJsonRpc.kt   · JSON-RPC 助手（PROTOCOL_VERSION 2025-03-26 + request/notification/resultOf + 空安全取值）
│   │   │   │   ├── McpSession.kt   · 会话抽象 + HttpMcpSession/SseMcpSession（SSE GET stream / HTTP POST，Mcp-Session-Id 会话绑定）；request/notify 收 callTimeoutMs，POST 一律走 Call.awaitResponse()；openStream() 阻塞读有意保留，由 invalidate()→cancel() 承包；⚠ POST ≥400 就地抛 McpException（防被拒误报超时）
│   │   │   │   ├── McpClient.kt    · 客户端门面（initialize 握手 + notifications/initialized + listTools/callTool）；唯一超时真源：连接/列表 30s 固定、tools/call 120s、longTask 闭包现读开关后放宽 300s；TimeoutCancellationException/InterruptedIOException 统一译成 McpException
│   │   │   │   ├── McpTool.kt      · 单个 MCP 工具（invoke → 按 inputSchema 对参数做类型强转后 client.callTool；字符串↔整数/数字/布尔双向，期望类型兼容 oneOf/anyOf 联合（FastMCP/Gradio 的 Optional[int] 形态，只认扁平 type 会整类漏转），转不动原样保留交 server 报错回炉）
│   │   │   │   └── McpToolRegistryImpl.kt · McpToolRegistry 实现（connectionStates 流 + 会话/工具缓存并发表 + cachedToolCounts 按服务器计数；构造收共享 OkHttpClient 并按 base.newBuilder() 派生——读超时保持 0 仅给 GET SSE 长连接（健康静默≠掉线），抓包拦截器随之覆盖 MCP；另收 ToolSettingsRepository，longTaskOf(serverId) 供每次 tools/call 现读「长时任务运行」开关）
│   │   │   ├── ToolCatalogImpl.kt  · 工具目录实现（本地 + 缓存 MCP 工具 → all/findByName/refreshMCP）
│   │   │   ├── ToolDispatcherImpl.kt · 工具调度实现（catalog.findByName → invoke；unknown → 错误文本；Throwable 兜底）；⚠ catch 顺序敏感：CancellationException 必须先重抛，否则连用户取消一起吞（与 ChatGenerationRunner 契约对齐）；出口统一截断（2026-10-17 工具循环预算 D2：结果文本 > 24K 字符截断 + 尾注，isError 不动——Codex tool_output_token_limit 同口径）
│   │   │   └── di/ToolModule.kt    · toolModule：single<McpToolRegistry>（get() 取共享 OkHttpClient）/single<ToolCatalog>/single<ToolDispatcher>
│   │   └── src/test/java/com/mine/minechat/core/tools/
│   │       ├── ToolDispatcherCapTest.kt · 出口截断契约单测（5 例，2026-10-17 新建测试源集——jupiter 三件套 + useJUnitPlatform 进 build.gradle）：短结果原样 / 超长截断到 24K 且带尾注 / 错误结果同样截断且 isError 保持 / 恰好等于上限不截断 / 图片回显 URI 原样带过不受文本截断影响（2026-10-18：result.copy 语义天然带过 images，钉死防手滑改成整包重建）
│   │       ├── local/AgentRunToolTest.kt · 子代理工具契约单测（9 例，纯后台化 + 归属修正）：立即回 jobId 且真会话落库（后台就位轮询）/ 勾组过滤 / 深度闸 / 描述与模型覆盖落库 / 思考继承 / 上下文缺失可读错误 / **归属随派发上下文不随全局选中（锚 = replyId）** / **孙代理挂到子代理名下（锚 = 母终稿消息）** / **后台满额拒发（每会话 5）**
│   │       ├── local/AgentSendToolTest.kt · 子代理续聊契约单测（4 例，纯后台化）：投递带历史并后台产出新报告（含挂链尾 + 运行态收口断言）/ 运行中拒发 / 归属校验可读错误 / **满额投递撤回 user 行（树内撤回断言）**
│   │       ├── local/TodoWriteToolTest.kt · 任务清单契约单测（7 例，T2）：整表替换回显勾选态 / 多项进行中拒收不落库 / 空表清空 / 缺 text / 未知状态 / 无会话上下文 / 缺省 status 默认 PENDING
│   │       ├── local/ImageGenToolTest.kt · generate_image 失败矩阵 + 成功路径单测（11 例，2026-10-18）：缺 prompt / 未选中助手 / 未绑定生图模型 / 绑定模型悬空 / 提供商悬空 / 非 OpenAI 兼容 / 生成异常转可读文本 / 未知格式字节报落盘失败（以上全 ❌ 绝不抛）+ 成功落盘且回显 file URI 与文件名（images 单元素 = 展示通道、text 内嵌同名同 URI + Markdown 引导、@TempDir 落单文件字节全等）/ 文件名格式 gen_前缀时间戳随机段嗅探扩展名 / JPEG 嗅探 .jpg；fakes 复刻各仓库最小面 + 真 ChatSelection（FakeSelectionStore 启动快照 priming）
│   │       └── local/AgentToolTestSupport.kt · 子代理单测共用装具（非测试类）：六假仓储（Model/Provider/Stream〔reply 可按 nth 出事件 + requests 记录〕/Session/Assistant + FakeMessageRepository 主消息树〔delete 真删 + deleted 记录〕）+ FakeSelectionStore（snapshot 供 ChatSelection 构造期预填）+ `awaitUntil` 后台轮询等待（纯后台化断言基础设施）；Session 假件含 sweepOrphanChildren 空实现（v36 接口成员）
│   ├── knowledge/                   · 知识库引擎（RAG 形态 A；Android library · 依赖 core:domain + core:model + Room/ksp；独立桶 knowledge.db——衍生数据可重算允许 destructive 重建（与主库现行预览期口径同款）；设计档案 design/功能/RAG检索/方案.md v3.1，铁律 design/claude/st-boundary.md 零隐式注入）
│   │   ├── CLAUDE.md               · 模块铁律（子目录记忆文件，进入本目录自动加载：独立桶不碰主库/destructive 有意为之/唯一暴露面 search_knowledge 零隐式注入/形态 B 未实施须明令/工具不抛异常/依赖边界/单测门）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（room.schemaLocation → schemas/；JVM 单测 jupiter 三件套）
│   │   ├── AndroidManifest.xml     · 模块清单（Android library）
│   │   ├── schemas/com.mine.minechat.core.knowledge.db.KnowledgeDatabase/1.json · Room schema 导出（version=1）
│   │   ├── src/main/java/com/mine/minechat/core/knowledge/
│   │   │   ├── entity/             · 三实体（桶内 FK CASCADE base→document→chunk；跨桶软引用不建 FK）
│   │   │   │   ├── KnowledgeBaseEntity.kt · 库实体（knowledge_base：id/name + 检索配置五列 embedding_model_id/rerank_model_id/top_k/threshold/dimensions(NULL=不传)/created_at；嵌入/排序模型为主库软引用 id）
│   │   │   │   ├── KnowledgeDocumentEntity.kt · 文档实体（knowledge_document：kb_id FK 级联 + name/mime/char_count/chunk_count/status int 四态/fail_reason/created_at；原文件不留存——全文来源 = chunk.text）
│   │   │   │   └── KnowledgeChunkEntity.kt · 块实体（knowledge_chunk：doc_id FK 级联 + kb_id 冗余列（检索过滤免联表）/seq/text（即全文来源，重试/重建从此再向量化）/embedding BLOB 可空（重试只补缺失向量）/model/dim（与库当前配置不一致 = 陈旧块，检索跳过）；scopeType/scopeId/role 为形态 B 正交预留（一期 kbId 非空/sourceType=DOCUMENT））
│   │   │   ├── dao/                · 三 DAO
│   │   │   │   ├── KnowledgeBaseDao.kt · 库 DAO（observeAll 创建序倒排流/getById/upsert/delete——级联删文档+块由 FK 承担）
│   │   │   │   ├── KnowledgeDocumentDao.kt · 文档 DAO（observeByKb 清单流（UI）+ getByKb/getById/upsert/delete 单文档读写（导入/重试管线））
│   │   │   │   └── KnowledgeChunkDao.kt · 块 DAO（insertAll/getByDoc/getPendingByDoc/getCandidateVectors 检索候选（投影两列，model/dim 过滤下推 SQL；⚠ 不得给 model/dim 加索引——改 schema ⇒ destructive 重建 ⇒ 已付费向量全丢）/countEmbedded/getTextsByIds 进池块取正文（IN 按 900 分块）/firstEmbedded/updateEmbedding 等；两投影类）
│   │   │   ├── db/KnowledgeDatabase.kt · 独立桶 knowledge.db（三表 version=1 exportSchema + 随附 `schemas/1.json`——与主库不同：version 恒 1 不再涨故导出不再增；助手绑定列 knowledge_base_id 在主库，跨桶只存 id 软引用）
│   │   │   ├── chunk/Chunker.kt · 文本切块（纯函数 JVM 可测，方案 §6.3：换行归一 CRLF/CR→LF → 空行切段 → 段落边界优先拼块（空行连接，800 字上限）→ 单段超长硬滑窗（窗宽 chunkSize/步长 chunkSize-overlap=640，重叠 160 保上下文）；空白文本空表）
│   │   │   ├── chunk/DocParser.kt · 文本抽取（一期 txt/md 同 UTF-8 文本族：解码 + 去 BOM；SAF 对 .md 常报 octet-stream 故不按 mime 拒收；解出空白抛可读异常——导入侧转 FAILED 不产零块文档；pdf/docx 后续在此扩分支）
│   │   │   ├── search/Cosine.kt · 余弦相似度（纯函数：维度不一致/空向量/零范数一律 0f 防御不抛）+ topKByScore 得分降序取前 k（万级块全排几十毫秒，零 ANN/零 native）+ norm(v)/similarityPrepared(a, aNorm, b)（查询范数每轮只算一次，单循环同求点积与候选范数，求和顺序与 similarity 逐字相同⇒浮点逐比特一致，SearchMathTest 以 toRawBits() 断言）
│   │   │   ├── search/QueryVectorCache.kt · RAG 查询向量缓存（internal：TTL 600s/cap 16，时钟可注入纯 JVM 可测；⚠ 键必须含完整 query 全文、不得用哈希——碰撞会静默端上另一句 query 的向量，结果错且零报错；返回数组只读；过期即取即删、超帽先清过期再丢最早；core:network ModelListCache 的孪生件，两份 KDoc 互相指名、刻意不抽公共基类）
│   │   │   ├── search/EmbeddingCodec.kt · 向量 ↔ BLOB 编解码（小端 4B/维，Room ByteArray 列进出各一次）
│   │   │   ├── tool/KnowledgeTool.kt · search_knowledge 工具（RAG 唯一暴露面，方案 §8 契约：运行时经 ChatSelection 读当前助手 → knowledgeBaseId → 库配置，零管线改动；未绑定/库已删/未配嵌入模型/检索失败一律返回可读错误文本而非异常，空结果按诊断统计三分文案（无已向量块/全部陈旧待重建/低于阈值附最高分），模型可转述引导；R1 红线结果只走 Tool.invoke 文本通道回炉；knowledgeTools() 聚合供 app DI 与 moegirlTools 汇合）
│   │   │   ├── KnowledgeMappers.kt · 实体↔领域模型映射（桶内私有 internal，同 core:repository Mappers 套路）
│   │   │   ├── KnowledgeBaseRepositoryImpl.kt · KnowledgeBaseRepository 实现（委托 KnowledgeBaseDao + 映射）
│   │   │   ├── KnowledgeIndexRepositoryImpl.kt · KnowledgeIndexRepository 实现（两管线，方案 §7：入库 = 抽取→切块→分批 embed→READY/FAILED；检索 = 查缓存→投影候选→similarityPrepared 打分→粗排 topK×4→进池块取正文→精排→KnowledgeSearchResult；⚠ 候选读取零 schema 变更（改表 ⇒ destructive 重建 ⇒ 已付费向量全丢）；对拍 → design/docs/性能/对拍/；绝不向聊天链路抛异常）
│   │   │   └── di/KnowledgeModule.kt · knowledgeModule：Room 实例（fallbackToDestructiveMigration）+ 3 DAO 单例 + KnowledgeBase/IndexRepository 两 domain 接口绑定（Embedding/Rerank 客户端在 core:network networkModule）
│   │   └── src/test/java/com/mine/minechat/core/knowledge/
│   │       ├── chunk/ChunkerTest.kt · 切块单测 6 例（空白文本空表/短段落空行连接合并/段落边界封块/超长单段滑窗重叠（步长 8 三窗）/CRLF·CR 归一/不产空白块）
│   │       ├── search/SearchMathTest.kt · 检索数学件单测 9 例（同向余弦 1·正交 0·反向 -1/维度不一致·空向量·零范数防御 0f/topK 降序截断/编解码往返无损/DocParser 去 BOM+空白抛可读异常/similarityPrepared 与 similarity 200 组随机 64 维向量逐比特相同（toRawBits()，非近似断言）/防御语义对齐/L2 范数值）
│   │       └── search/QueryVectorCacheTest.kt · 查询向量缓存单测 5 例（未过期命中同一实例 / **键含问句全文而不是哈希** / 封顶后丢取得最早的一条 / 封顶时优先清过期项而不是丢活条目 / 默认上限与默认时长即声明值）——判据写错全是**静默**的（只表现为「多打一次网络」或「端上别的 query 的向量」），故值一条测试
│   ├── backup/                     · 整机备份/覆盖恢复引擎（M1；Android library · namespace com.mine.minechat.core.backup · 依赖 core:model/domain/database/datastore/memory/knowledge + coroutines/serialization/Koin；方案 design/功能/数据管理/方案.md；对账零 Koin 在 app startKoin 前跑）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（compileSdk 37 / minSdk 26；JUnit5 + useJUnitPlatform）
│   │   ├── AndroidManifest.xml     · 模块清单（空壳）
│   │   └── src/
│   │       ├── main/java/com/mine/minechat/core/backup/
│   │       │   ├── BackupPaths.kt · 路径唯一权威：三库名（minechat.db/memory.db/knowledge.db）+ datastore + shared_prefs + 四媒体目录 + .backup/.restore/.rollback/.backup-state
│   │       │   ├── BackupContainer.kt · `.mcb` 公开头（MINEBK/formatVersion/encrypted/headerLen/headerJson/headerSha256）编解码 + 长度上限
│   │       │   ├── BackupCrypto.kt · PBKDF2-HMAC-SHA256 600k + AES-256-GCM 1MiB 分块编排；头校验、AAD 绑定、peek/open、明文直拷
│   │       │   ├── BackupCipherStreams.kt · ChunkedAeadOutputStream/InputStream（nonce=8B base+4B counter；尾块/截断/多余数据校验；拆文件守 300 硬门）
│   │       │   ├── BackupCancellation.kt · `ensureBackupNotCancelled()` 协作取消点（MaintenanceGate.cancel）
│   │       │   ├── BackupZip.kt · 内层 zip 写（manifest 第一 entry）+ 读 manifest + 相对名/段映射/逐段 SHA-256
│   │       │   ├── ZipGuard.kt · 不可信 zip 解包：拒路径穿越/绝对路径/重复/超限/压缩比；段哈希 + 三库哈希复验
│   │       │   ├── DbSnapshot.kt · checkpoint 结果行校验（busy==0 && log==checkpointed）+ 主库复制 + quick_check/user_version/identity_hash 自校验；不复制 -wal/-shm
│   │       │   ├── SnapshotTaker.kt · 三库 + DataStore + SharedPreferences + 四目录快照与 manifest
│   │       │   ├── RestoreState.kt · RestoreState/JournalEntry/报告原子读写；ndjson 日志（compact JSON，逐行可回放）
│   │       │   ├── RestoreStateMachine.kt · PREPARED→ROLLBACK_READY→APPLYING→COMMITTED；MOVED/ADDED 先记账后动文件；rollback 逆序回放；cleanup
│   │       │   ├── RestoreReconciler.kt · 启动对账：COMMITTED 清理并清 success 报告 / APPLYING·ROLLBACK_READY 回滚 / PREPARED 清暂存；无状态时清旧 success、保留 failure
│   │       │   ├── DataBackupRepositoryImpl.kt · estimate/peek/inspect/exportTo/importFrom/cancel/lastRestoreReport；Mutex + MaintenanceGate；关库后失败一律 NeedsRestart
│   │       │   └── di/DataBackupModule.kt · BackupPaths/SnapshotTaker/DataBackupRepository 绑定
│   │       └── test/java/com/mine/minechat/core/backup/
│   │           ├── BackupCryptoTest.kt · 9 例（加密/明文/空载荷往返、错口令、篡改、截断、尾多余、头不一致、peek）
│   │           ├── ZipGuardTest.kt · 5 例（合法解包、段/库哈希、路径穿越、重复条目）
│   │           ├── RestoreStateMachineTest.kt · 5 例（apply/rollback/cleanupCommitted/cleanupPrepared/未完成状态拒绝二次 apply）
│   │           └── RestoreReconcilerTest.kt · 3 例（COMMITTED 清 success / 无状态清旧 success / 保留 failure）
│   ├── workenv/                    · AI 工作环境引擎（能力分层 L0 纯 Kotlin 文件沙箱 + L1 静态二进制 + L2 proot rootfs〔M2 全落地 + M3 多容器落地：rootfs 链接开放输入、sha256 可选空=未校验装标红、containers.json 登记表、安装链 per-镜像 Mutex/状态流、ShellExecutor 按工作区 meta.rootfsId 绑定解析、容器列表页/绑定选择器 UI；shell 面只走 proot 容器、proot 缺席回可读错误分层降级；审批链闭环 = 工具挂起→ChatScreen ShellApprovalMount 弹窗→三选 resolve〕；Android library · 依赖 core:domain + core:model + serialization-json + coroutines + koin；存储 = filesDir/workenv/{envs/<id>/{meta.json, files/}, containers.json, bin/, tmp/, rootfs/<imageId>/{meta.json, root/}} 文件系统即真相，无 Room 桶不碰主库（主库侧只有 assistant.workenv_id 软引用列 v23→v24）；设计档案 design/功能/workenv/方案.md + M2方案.md + M3方案.md，成品文档 design/docs/工作环境实现.md，铁律 core/workenv/CLAUDE.md，二进制/镜像溯源 NOTICE.md）
│   │   ├── CLAUDE.md               · 模块铁律（子目录记忆文件，进入本目录自动加载：能力分层边界〔M1/M2/M3 全落地〕/文件系统即真相/路径铁律 PathGuard+argv 数组式/唯一暴露面 workenv_* 零隐式注入/失败态可读文本限额唯一权威/双轨搜索降级/依赖白名单/单测门 23 文件 150 例/linuxenv 安装链口径〔内置源表写死硬验 + 自定义空 sha256 跳验标红·登记表对齐内置·per-镜像 Mutex·staging 原子换位·解压安检三闸·五修幂等〕/linuxenv 执行链口径〔argv 纯函数·rootfsId 绑定解析·会话键 envId:imageId·env 三件必设·合流限额排水·nonce 哨兵污染降级〕/审批闸门与 shell 工具口径〔挂起点内嵌 invoke·放行键 envId:toolName 只住内存·finally 必撤卡·非零退出码不是失败·rootfsStatus 不进缓存〕/后台作业口径〔T1 v1.1：bg 注册表唯一·cancel·独立通道不占会话锁不被 TTL 收割·完成时落盘 files/bg·审批同闸门·超时 30m/2h〕）
│   │   ├── NOTICE.md               · 外来源码与二进制溯源登记（三静态二进制台账 librg/libbusybox/libjq **已落位**：来源〔rg 15.2.0 官方 musl release / busybox 1.31.0-defconfig-multiarch-musl 官方〔arm64 位 = armv8l AArch32〕/ jq 1.8.2 官方〕+ 许可证 + sha256 全串 + 三级验证记录；busybox 符号链接调用形态铁律〔argv[0] basename 解析 applet，伪装名直接 exec 必 127〕；busybox GPL-2.0 = 知情项 D14；缺席不阻塞：Probe 判缺自动回落 Kotlin 引擎。**①b proot 两件套**（M2 T13 落位）：libproot_exec/libproot_loader 5.1.107.92 Termux 自包含形态（件取自 rikkahub 随包 commit f4508dfa，GPL-2.0-or-later + 源码 offer）+ sha256 两串 + 渠道漂移知情项〔官方静态通道仅 x86_64 / Termux 现版 .96 非自包含弃用 / 自编 musl 无基建〕+ 一级验证四项全绿 PEFM00〔--version / 裸 ptrace 硬门过 / bind 挂载 / PROOT_TMP_DIR 消警〕，二级 ✅ Android 11 RMX1971、**app-uid 层（插桩进程 = 真 app 语境）✅**〔jq 例外：glibc 静态件裸 exec 必 SIGSYS，唯一正当消费 = proot 容器内〕、三级归用户流程。**①c rootfs 镜像**（M2 T14）：Alpine 3.24.2 单 ABI aarch64 不随包 = 非分发物（运行时官方源下载 + sha256 全串硬验〔9bf70a7f…2ce773 已登记〕+ failover 四源序 dl-cdn→阿里→中科大→tuna；升级 = 改常量出新 imageId）。**ABI 收敛注记**（用户拍板）：x86_64 原生 Android 真机绝迹 ⇒ 随包二进制只留 arm64-v8a，x86_64 五件不在包内、各 sha256 行留短注，缺席机降级 = Probe 判缺回 Kotlin 引擎 / shell 可读错误不崩溃）
│   │   ├── LICENSES/GPL-2.0.txt    · GNU GPL v2 许可证全文（busybox = D14 知情项 + proot 两件套〔GPL-2.0-or-later〕合规落点；源码 offer = busybox.net/downloads/busybox-1.31.0.tar.bz2 + gitlab.com/proot/proot v5.1.107 + termux-packages）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（knowledge 模板去 room/ksp 加 kotlin.serialization；无 AndroidManifest——AGP 9 库模块自动生成；JVM 单测 jupiter 三件套；androidTest 基建 testInstrumentationRunner + androidx.junit/runner；packaging jniLibs useLegacyPackaging=true——**测试 APK 也解压真二进制**供 app-uid 探针冒烟〔app 侧同名配置不传播到 library 测试 APK〕）
│   │   └── src/
│   │       ├── main/jniLibs/arm64-v8a/ · 原生可执行二进制五件伪装 lib*.so（librg=ripgrep 15.2.0 musl 静态 / libbusybox=busybox 1.31.0 静态〔arm64 位为 AArch32 armv8l〕/ libjq=jq 1.8.2〔**glibc 静态**——app-uid 裸 exec 必被 zygote seccomp SIGSYS 杀（set_robust_list/rseq 不在白名单），唯一正当消费形态 = proot 容器内（SIGSYS 拦截仿真 -ENOSYS），探针 jq 腿经 proot，见 NOTICE ①〕 / libproot_exec+libproot_loader=proot 5.1.107.92 Termux 自包含两件套〔exec 动态仅依 libc/liblog + loader 纯静态，M2 shell 面消费〕；**单 ABI = 只留 arm64-v8a**——x86_64 原生 Android 真机绝迹，省压缩 ≈3.96MB，缺席机降级 = Probe 判缺回 Kotlin 引擎/shell 可读错误；封装条款 ops.md §1.5，app 侧 useLegacyPackaging=true 安装期解压才可 exec；溯源 sha256 验证 = NOTICE.md）
│   │       ├── main/java/com/mine/minechat/core/workenv/
│   │       │   ├── approval/       · 审批闸门实现（M2方案 §3.5，M2-D2/D10；UI 消费面 feature:chat ShellApprovalDialog + ChatScreen ShellApprovalMount 接线已落地，审批链闭环）
│   │       │   │   └── WorkEnvApprovalGate.kt · ToolApprovalGate 实现（StateFlow 挂卡队列〔到达序，队首 = 弹窗项〕+ CompletableDeferred 等待表 + 进程级放行集〔键 envId:toolName，只住内存零持久化杀进程复位〕；awaitApproval 放行集命中直通不挂卡、挂起点 = 取消传播点 finally 必撤卡〔弹卡即撤〕；resolve 未知 id 静默忽略）
│   │       │   ├── filecore/       · L0 纯 Kotlin 文件沙箱
│   │       │   │   ├── WorkEnvLimits.kt · 限额常量唯一权威（读 512K〔转发 core:model WORKENV_READ_MAX_BYTES——domain 接口默认参数引用它〕/写 2M/列表 500/搜索 100/行 200 字/导入·导出 20M/grep 跳文件 512K/rg 超时 15s/探测 3s；改数字 = 改产品口径先过方案 §1 D6）
│   │       │   │   ├── PathGuard.kt · 路径守卫（一切相对路径唯一闸：空串/绝对路径/前导斜杠拒、反斜杠归一、canonical + 前缀 + separator 校验——拒 .. 逃逸与同前缀兄弟目录欺骗；违规返回 null 不抛）
│   │       │   │   ├── WorkEnvFileException.kt · 文件面可读失败态（消息即给用户/AI 看的可读中文；工具层前缀 ❌、用户侧 impl 收敛 null/false）
│   │       │   │   ├── EditPatcher.kt · 精确替换补丁器（workenv_edit_file 语义核心：old_text 逐字不重叠计数，匹配数 ≠1 且未开 replace_all 一律拒绝并报数——宁可不改不可改错地方）
│   │       │   │   ├── GlobMatcher.kt · glob→Regex 翻译器（Kotlin 回退引擎用：** 跨段 / * 段内 / ? 单字符，`{a,b}` 可读拒绝；口径对齐 rg gitignore——无斜杠 = basename 任意深度、含斜杠 = 完整相对路径；⚠ KDoc 里禁写斜杠星连体形式——Kotlin 块注释嵌套会吞掉整个文件）
│   │       │   │   ├── FileOps.kt · 文件面操作原语（list 目录优先名称序 500 截断 / readText 头部截断 totalBytes 报全量 / write 临时文件+原子替换+自动建父目录+2M 上限 / delete 递归计数拒删根 / move 目标已存在拒+跨设备退化复制 / importBytes 名称消毒+同名 (n) 后缀+20M 上限 / stats / resolveOrThrow 空串=根、违规抛可读）
│   │       │   │   └── KotlinSearch.kt · Kotlin 回退搜索引擎（grep 逐行扫描带行号 + 首块 NUL 嗅探跳二进制 + >512K 跳过 + 200 字行截断 + 单文件失败不拖垮整场 / globWalk 目录与文件都参与 + 起点自身不进结果 / walkFiles·walkAll DFS 序列）
│   │       │   ├── linuxenv/       · L2 rootfs 安装链 + 执行链（M2方案 §3.3/§3.4；shell 工具面已接线 = tool/WorkEnvShellTools）
│   │       │   │   ├── RootfsRegistry.kt · 内置官方 rootfs 常量表（Alpine 3.24.2 单 ABI aarch64：sha256 官方全串硬编码 + sizeBytes + 四源 failover 序 dl-cdn→阿里→中科大→tuna〔tuna 当前网络 403 钉末位〕；specFor(androidAbi) 只映射 arm64-v8a→aarch64，其余（含 x86_64）null；linuxAbi(androidAbi) = 自定义条目 spec 的 Linux 侧 ABI 名；镜像升级 = 改常量出新 imageId）
│   │       │   │   ├── ContainerRegistry.kt · 容器登记表（M3：workenv/containers.json = 唯一列表真相——原子写/损坏空表；add = URL 对齐官方任一源 ⇒ 条目对齐内置 imageId + 官方 sha256 预填〔忽略用户输入〕，否则 custom-<millis> + displayName 从 URL 尾段推导 + 查重；resolve 三态〔''=默认合成/官方 id 合成兜底/悬空 null〕；remove 对齐条目与自定义同权可删〔默认绑定走常量合成不受影响〕；specFor/specById/knownIds 三解析口；changes StateFlow 供 containers 流 combine）
│   │       │   │   ├── RootfsMeta.kt · 镜像 meta.json（@Serializable imageId/version/abi/sha256/sizeBytes/installedAt/sourceUrl + verified〔M3：硬验过与否——M2 存量 meta 无字段读 true，未校验装 false；实际算得 sha256 照记供排查〕；与树同目录 ⇒ rename 换位即树+meta 一次原子提交；read 损坏=null / writeAtomic / toImageInfo 投影〔displayName 归登记条目〕）
│   │       │   │   ├── TarReader.kt · 低层 tar 流读取器（512B 块 + 头部校验和验证 + ustar prefix + GNU 'L'/'K' 长名 + PAX 'x' path·linkpath 两键〔'g' 全局跳过〕；base-256 拒收、扩展头 1MB 上限、半块 EOF=截断报错；TarEntry 头模型 + TarExtractException 可读异常）
│   │       │   │   ├── TarGzExtractor.kt · .tar.gz 物化器（GZIPInputStream + TarReader；安检三闸 = normalizeTarPath 拒 ..·绝对路径〔抛可读异常〕/ safeResolve canonical 前缀〔复用 PathGuard〕/ symlink 目标解链校验逃逸拒收；绝对目标 symlink=chroot 语义以根树重锚并相对化落链〔Alpine 真镜像 306/335 条绝对形〕；hardlink 降级复制、FIFO/设备跳过；mode→owner rwx、mtime 落地；协作取消每条目一拍；返回落地条目数 + onEntry 进度回调）
│   │       │   │   ├── RootfsPatcher.kt · 五修（照 MR 语义自写，幂等：DNS〔已有非回环解析器不动；symlink/缺失/只剩回环 → 重写默认三源含 223.5.5.5 + edns0〕/ hosts v4+v6 localhost 各查各补〔含 hostname 别名〕/ hostname 空缺才写 minechat / etc/default/locale LANG=C.UTF-8 / android_gid_<id> 组名映射〔/proc/self/status Groups，groupIds 注入缝供测试〕+ tmp·var/tmp 世界可写·root 收紧；etc/ 缺失静默）
│   │       │   │   ├── RootfsDoctor.kt · 落盘状态判定（静态三态：已装判据 = meta 在 + imageId 匹配当前 spec + root/bin/sh isFile，任何缺腿 = Broken 可读原因；spec null〔本机 ABI 无镜像〕= Broken；Downloading/Extracting 两动态态归 Installer；注册表升级旧 imageId 残留 = 视同未安装，uninstall 全清）
│   │       │   │   ├── RootfsDownloader.kt · 下载器接口（测试缝：dest 落件 + 边下边算 sha256 单遍返回十六进制全串 + onProgress + isActive 协作取消）+ HttpRootfsDownloader 实现（HttpURLConnection 30s 连接/60s 读超时、512KB 进度节拍、非 200 抛 IOException）
│   │       │   │   ├── RootfsInstaller.kt · 安装链编排（M3 多实例：per-imageId Mutex/状态流〔同容器拒双跑拿可读提示、异容器并行〕；failover 逐源下载 → sha256 分验〔内置条目全串硬验不符删件换源；**自定义空期望 = 跳验装未校验容器，实际算得 sha256 照记**〕→ TarGzExtractor 解压 staging → 五修 → meta 写进 staging → 目录 rename 原子换位〔旧树先挪 .old-*，失败回滚，成功删旧〕→ Doctor 复检刷状态；**卸载 = 只删该镜像目录与 .staging-*/.old-* 残件，他树不动**；失败/取消清残件；CancellationException 先重抛；refresh 带 isLocked 守卫 + 锁内 doRefresh 免守卫收尾；specById/knownIds 两函数缝供测试；返回可读错误文本不带 ❌ 前缀）
│   │       │   │   ├── LinuxEnvRepositoryImpl.kt · LinuxEnvRepository 实现（M3 多容器形态：containers = 安装器状态流×登记流 combine + defaultContainerUrl 透出 + addContainer〔登记即 refresh 翻新〕+ install/reinstall/uninstall(imageId) + removeContainer〔先卸树再删登记，内置对齐条目 registry 拒删〕+ imageInfo）+ linuxEnvStatusSummary 五态人读投影（Downloading 负值 = 不定量；CapabilityProbe rootfsStatus 同源文案）
│   │       │   │   ├── ProotCommand.kt · proot argv 纯函数（M2-D9/D11 全形态，参照 MR 边界①：--kill-on-exit --root-id --link2symlink -r root/ -w cwd + 四固定 bind〔files→/workspace、envTmp→/tmp、farm→/opt/mcbin、nativeLibraryDir 身份 bind〕+ /dev·/proc·/sys 在场才绑〔判据注入缝〕+ env -i 净环境〔PATH 六段+:/opt/mcbin、TERM=dumb、LANG/LC_ALL=C.UTF-8〕+ sh 尾两形态〔单发 sh -c 'cd -- "$1" && eval "$2"' mc 位置参数防转义 / 会话裸 sh〕；env() 三件 PROOT_LOADER/PROOT_TMP_DIR/TMPDIR 必设〔T13 真机发现兑现〕；containerCwd 归一三态）
│   │       │   │   ├── HostBinFarm.kt · 宿主工具 farm（bin/ 三符号链接 busybox/rg/jq——M1 argv[0] basename 铁律形态、身份 bind 后容器内 /opt/mcbin 直用；幂等 = readSymbolicLink 目标逐字比对，错链/残件删建；缺席跳过不阻塞；symlinker 注入缝供 JVM 测）
│   │       │   │   ├── OneShotRunner.kt · 单发原语（合流 redirectErrorStream + CappedCollector 限额排水〔128KB 满后续读丢弃到 EOF 防管道反压死锁，MR 细节〕+ 超时 destroyForcibly + InterruptedException 杀进程重抛；ShellLimits = shell 输出限额唯一权威）
│   │       │   │   ├── ShellSession.kt · 常驻 sh 会话（哨兵帧 printf '\n__MC_<16位hex nonce>__%d\n' $?——每命令新 nonce 防撞帧、前置换行防粘连；读线程行队列 + 200ms 片 deadline 轮询 + 发令前 clear 残响；污染判定 = 超时未达/进程死/stdin 写不进；parseMarker 纯函数〔整行 == prefix+非负十进制才认〕；CommandSession 接口 = Fake 测试缝）
│   │       │   │   ├── ShellSessionManager.kt · 会话管理（per-key Mutex 跨聊天串行〔**会话键 = envId:imageId，改绑容器后旧会话不复用自动重建（M3）**〕+ 闲置 TTL 5min 惰性收割〔访问即检无后台线程〕+ 污染处置〔杀会话→当条转单发→下条重建〕+ 连坏 3 次冷却 10min〔届满清计数重给机会〕；时钟注入缝；shutdown 全收割）
│   │       │   │   ├── ShellExecutor.kt · 执行链门面（execute(envId, command, cwd, timeoutSeconds) → ShellResult(exit/output/truncated/timedOut/elapsedMs/mode=session|oneshot)；**executeDetached(envId, command, cwd, timeoutMs) = 独立通道（T1 v1.1 硬约束：不占 per-env 会话锁、不建常驻会话 ⇒ 天然不被 TTL 收割；bg 作业消费）**；前置检查〔工作区在盘 → **容器绑定解析（M3）：meta.rootfsId → specById 缝，''=默认容器，默认缺席/悬空绑定各报可读错误** → Doctor 判该容器 → proot 两件套 canExecute〕不过 = 抛 WorkEnvShellException 可读中文无 ❌ 前缀〔M1 口径前缀归工具层〕；每次执行前幂等准备 farm.ensure+五修〔MR 同款〕；shell 只走 proot 容器绝无裸跑宿主旁路）
│   │       │   │   ├── BackgroundJobRegistry.kt · 后台作业注册表（T1 v1.1：**唯一注册表**——命令作业与未来异步子代理同表；start 立即回 BackgroundJob〔jobId=bg-xxxxxxxx + RUNNING〕，真实执行在注册表自持 CoroutineScope 里跑〔不随工具调用结束取消〕；**cancel 杀运行中作业→CANCELLED、已结束幂等回终态**；完成/失败/超时后整段输出写 files/bg/<id>.log〔完成时落盘——运行中无输出，实时流式 = v2 要动执行链排水口〕；超时 = timedOut 结果 → FAILED 带原因且保留部分输出；截断标记透传；find/cancel 未知=null；时钟缝 now 供单测）
│   │       │   ├── probe/          · L1 静态二进制探测与运行
│   │       │   │   ├── BinaryLocator.kt · 二进制定位器（File(nativeLibraryDir, "lib<tool>.so") 在场 + canExecute 判据；ripgrep/busybox/jq/toybox（/system/bin/toybox）四属性 + nativeLibraryDir 公开 val〔执行链身份 bind 消费〕，封装条款 ops.md §1.5）
│   │       │   │   ├── CapabilityProbe.kt · 能力探针（惰性一次 + @Volatile 缓存：ABI + 三二进制真 exec（3s 超时，exit≠0 = 缺）+ toybox 在场 + proot 两件套齐备才真 exec --version（PROOT_LOADER env 保险，M2）；rg 直接 --version；**jq 特例 = 经 proot 追踪 exec（= 消费语境，真机诊断定形）**——官方 jq arm64 为 glibc 静态件，app-uid 裸 exec 必被 zygote seccomp SIGSYS 杀（set_robust_list/rseq 不在白名单，exit 159），proot 拦截 SIGSYS 仿真 -ENOSYS 后满血；proot/prootTmpDir 缺席回落裸 exec；busybox 特例 = filesDir/workenv/bin 建名 busybox 符号链接指向 .so 再无参 exec 取横幅（argv[0] 解析铁律见 NOTICE.md）；rootfsStatus **不进缓存**——rootfsStatusProvider 每 get() 现取 copy（安装/卸载随时发生）；detail 汇总串；invalidate() 供重探）
│   │       │   │   ├── RipgrepRunner.kt · ripgrep 进程运行器（argv 数组式零 shell：pattern 走 -e 显式位防减号开头当选项、cwd = 工作区根 + 已校验相对路径、--hidden --no-ignore 对齐 Kotlin 语义；exit 0 命中/1 无命中/≥2·超时·IO = Failure；runCapped stdout 读满 cap+1 行即 destroyForcibly + 15s 总时限防死锁；parseHits 贪婪路径防冒号错切；grepArgv/filesArgv 纯函数供单测钉形）
│   │       │   │   └── SearchEngines.kt · 搜索引擎选择器（grep/glob 双入口：rg 优先，Failure 即时降级 Kotlin；结果尾注 engine=ripgrep|kotlin；非法正则的 PatternSyntaxException 留给工具层转可读错误）
│   │       │   ├── store/          · 文件系统即真相存储
│   │       │   │   ├── WorkEnvMeta.kt · meta.json（@Serializable formatVersion/id/name/createdAt/updatedAt + M2-D5 rootfsId 默认 ''〔绑定 rootfs 镜像 id，''=跟随默认镜像；默认值加字段向后兼容、不 bump formatVersion——M1 存量 meta 缺字段读作 ''〕；ignoreUnknownKeys 前向容忍；read 损坏 = null 不抛〔列表跳过〕；writeAtomic 临时 + 原子替换）
│   │       │   │   ├── WorkEnvStore.kt · 工作区存储（MutableStateFlow 触发器 → 目录扫描 Flow 倒排；create 铸 UUID + mkdirs files/、rename、delete 递归删整目录（不回清绑定列）；filesDirFor 存在性即真相不建目录；**metaFor/setRootfsId（M3）：绑定读写两腿——setRootfsId 原子重写 + bump updatedAt，不校验目标在装（悬空 = shell 前置报错）**；validateId 拒空·点·斜杠·NUL——绑定列可能残留任意脏串，路径注入第一道防线）
│   │       │   │   └── ZipExporter.kt · 整包导出（files/ 子树 → ByteArray；预测量 >20M 先拒；目录以 rel/ 条目入 zip；根本身跳过）
│   │       │   ├── tool/           · AI 十三件套工具（文件八件 + shell + bg_run/bg_status/bg_output/bg_cancel；唯一暴露面 workenv_*，零隐式注入；schema 契约 = 方案 §3.4 + M2方案 §3.6 + 工具异步 T1 v1.1）
│   │       │   │   ├── WorkEnvToolContext.kt · 共享上下文（十三件套唯一解析与收敛点：resolveRoot 四段错误文本〔未选助手/助手不存在/未绑定/已删除〕→ Root.Ok(envId+files/ 根+envName)〔envId 供 shell/bg 执行与审批放行键〕；run{} 失败收敛 CancellationException 先重抛、WorkEnvFileException/WorkEnvShellException/PatternSyntaxException/Exception 一律 ❌ 可读文本绝不抛；companion err/ok/plain/str/bool/fmtBytes）
│   │       │   │   ├── WorkEnvReadTools.kt · workenv_list_files（目录 / 后缀 + 文件带大小，500 上限注记，空目录可读提示）+ workenv_read_file（512K 头部截断，尾注全量/已返回/剩余字节数）
│   │       │   │   ├── WorkEnvWriteTools.kt · workenv_write_file（content 允许空串不走 trim 语义；FileOps 原子写；✅ 报字节数）+ workenv_edit_file（WRITE_MAX 上限整读、truncated 拒并指引 write_file；EditPatcher 逐字替换；replace_all 报替换处数）
│   │       │   │   ├── WorkEnvMoveTools.kt · workenv_delete_file（递归删返回条目数，拒删根）+ workenv_move_file（source/destination，目标已存在拒不覆盖）
│   │       │   │   ├── WorkEnvSearchTools.kt · workenv_glob（pattern+可选起始目录，≤500 条）+ workenv_grep（正则+path/glob/ignore_case 可选，`路径:行号: 内容` ≤100 条）——双双走 SearchEngines 且结果尾注 engine=ripgrep|kotlin；normalizedStart 起始目录存在性校验+相对化；prop() schema 简写
│   │       │   │   ├── WorkEnvShellTools.kt · workenv_shell 第九件（M2方案 §3.6：command 必 + cwd 可选 + timeout_seconds 5..300 缺省 30 coerceIn；**审批内嵌 invoke**〔M2-D10 挂起点在两轮 SSE 空档零管线改动〕→ ShellExecutor 执行；DENY→❌ 用户拒绝、超时→❌ 文本+超时前部分输出〔供模型自纠〕、非零退出码不是失败原样回填；ShellResultText 纯函数拼结果行 `exit=<n> · <ms>ms · mode=<session|oneshot>` + 合流输出尾空白裁剪 + 截断尾注）
│   │       │   │   ├── WorkEnvBackgroundTools.kt · 后台作业四件套（T1 v1.1 工具异步）：workenv_bg_run〔command 必 + cwd 可选 + timeout_seconds 60..7200 缺省 1800；**审批同闸门**〔displayText 带「后台执行：」前缀，DENY=不启动〕→ bgJobs.start 立即回 jobId；执行走 **executeDetached 独立通道**〔不占 per-env 会话锁 / 不建常驻会话 ⇒ 天然不被 TTL 收割〕〕/ workenv_bg_status〔jobId → running|finished|failed|cancelled 状态行 + 用时 + 输出文件路径；未知作业可读错误〕/ workenv_bg_output〔jobId + offset → 完成前空提示、完成后按 offset 增量读单次 ≤20K 字符 + 末尾标记 + 完整文件 = bg/<id>.log〕/ workenv_bg_cancel〔RUNNING → 已请求取消；终态 → 幂等「无需取消」〕；BgResultText 纯函数文案（JVM 单测直钉）
│   │       │   │   └── WorkEnvTools.kt · workenvTools(engine, selection, assistantRepo, gate) 聚合函数（app ToolCatalog 唯一装配口，照 knowledgeTools 先例；十二实例共享同一 ctx，gate 被 shell 与 bg_run 消费）
│   │       │   ├── WorkEnvEngine.kt · 模块门面（收 Context 或 baseDir+nativeLibraryDir+abiProvider 多目录；暴露 rootFor(envId)（不存在即 null）/ probe〔prootTmpDir=workenv/tmp 供 jq 腿 proot 追踪 + rootfsStatusProvider = **默认容器状态摘要（M3：defaultImageId 缺席 = 「未适配」）**〕/ store / search / linuxEnv / shell（**containerRegistry/rootfsInstaller/shell 三者共用单例**，registry::specById 与 ::knownIds 两缝接安装器与执行链）/ **bgJobs（T1 后台作业注册表单例，bg 三件套共用）**）
│   │       │   ├── WorkEnvRepositoryImpl.kt · WorkEnvRepository 实现（Store 阻塞文件操作统一包 Dispatchers.IO；setRootfsId/getRootfsId 容器绑定两腿同 IO 调度）
│   │       │   ├── WorkEnvFileRepositoryImpl.kt · WorkEnvFileRepository 实现（用户侧 null/false 契约唯一收敛点：io(op){}——CancellationException 先重抛、其余异常收敛 null/false 并落 MineLog.w（TAG=WorkEnvRepo + 操作名）；delete 收敛 Boolean、stats 兜零值、capabilities suspend+IO 调度（首调真 exec 多枚））
│   │       │   └── di/WorkEnvModule.kt · workenvModule：WorkEnvEngine(androidContext()) 单例 + 三 domain 接口绑定（WorkEnvRepository / WorkEnvFileRepository / LinuxEnvRepository〔engine.linuxEnv 门面〕）+ ToolApprovalGate 单例（WorkEnvApprovalGate，workenv_shell 与 T17 弹窗 UI 消费同一实例）；AI 工具面 workenvTools 在 app ToolCatalog 现场组——工具实例持运行期选择态，对齐 knowledgeTools 先例
│   │       ├── test/java/com/mine/minechat/core/workenv/ · JVM 单测 23 文件 150 例（JUnit5 + @TempDir + 中文反引号名；含 T1 新增 BackgroundJobRegistryTest 8 例〔启动即回/完成落盘/失败可读/超时保留部分输出/未知 null/截断透传/取消转 cancelled/取消已结束幂等/取消未知 null〕+ BgResultTextTest 7 例 + ShellSessionManagerTest 忙会话不被 TTL 收割；动 filecore/probe/store/linuxenv/approval/tool 语义必须跑 :core:workenv:testDebugUnitTest）
│   │           ├── approval/WorkEnvApprovalGateTest.kt · 审批闸门 5 例（挂卡 ALLOW 判定返回且 finally 撤卡/DENY 返回拒绝/ALLOW_PROCESS 记忆放行同键直通不挂卡/放行键按 envId+toolName 隔离异工具照常挂卡/取消传播撤卡+撤卡后 resolve 静默忽略）
│   │           ├── filecore/PathGuardTest.kt · 路径守卫 8 例（正常解析/嵌套不存在也可解析/.. 逃逸/绝对路径两形态/空串纯点/同前缀兄弟欺骗/反斜杠归一/符号链接逃逸——Windows 无权限即跳过，真机语义归红队验收）
│   │           ├── filecore/GlobMatcherTest.kt · glob 翻译 6 例（basename 任意深度/含斜杠全路径/** 匹配零层/单星不跨段+问号恰一字符/花括号可读拒绝/空模式拒绝+正则元字符字面转义）
│   │           ├── filecore/EditPatcherTest.kt · 精确替换 6 例（唯一替换/空 old_text 拒并指引 write_file/零匹配/多匹配报数 3/replaceAll 全替/不重叠计数 aa 在 aaa 只算一次）
│   │           ├── filecore/FileOpsTest.kt · 文件原语 10 例（列目录序/列不存在与列文件拒/读全量/读截断报全量/写建父目录+覆盖+无临时残渣/写超限+目录位+越界拒/删递归计数+删根拒/移动三路/导入同名后缀+消毒+超限拒/统计只算文件）
│   │           ├── filecore/KotlinSearchTest.kt · 回退搜索 6 例（命中带行号/达上限截断/二进制 NUL 跳过/大文件跳过/超长行截断带省略号/glob 走树命中目录+起点不进结果）
│   │           ├── linuxenv/       · L2 安装链单测（TarTestUtil 手搓 tar 夹具——ustar/GNU/PAX 三形态头 + 校验和实算，与 TarReader 互为校验，零系统 tar 依赖）
│   │           │   ├── TarTestUtil.kt · 夹具构造器（buildTarGz gzip + 1024 零字节尾块；dir/file/symlink/hardlink 条目 + gnuLongFile 'L' + paxFile 'x' + paxRecord 定点长度迭代 + header 公开〔校验和实算：148..155 置空格无符号求和〕）
│   │           │   ├── TarGzExtractorTest.kt · 物化器 14 例（基本文件目录 mtime+根标记跳过/GNU L 长名/PAX path 覆盖短名/.. 逃逸拒收/绝对路径拒收/头部校验和不符拒收/symlink 指根外拒收〔Windows 无 symlink 权限环境性跳过，Android 侧归 T19〕/相对 symlink 正常落地/绝对目标四面：树内相对化穿链可读+跨目录跳段+proc 悬空不炸全包+点点逃逸拒收/hardlink 内容与源一致/协作取消抛 CancellationException 且已落条目保留）
│   │           │   ├── RootfsInstallerTest.kt · 安装链 8 例（M3 多实例；FakeDownloader 测试缝跑通全链：安装成功解压五修 meta 状态全就位+二次安装幂等/sha256 全源不符可读错误且零残留/failover 首源挂第二源成功且 meta 记落点/**卸载只删本镜像他树不动**/重装新树换位后旧树删除/容器不存在可读错误/**空 sha256 跳验装成未校验容器〔verified=false + 实算 sha256 照记〕**/**双容器状态互不干扰**）
│   │           │   ├── RootfsDoctorTest.kt · 状态判定 6 例（完整树已装/无 meta = Broken/无 sh = Broken/imageId 不匹配 = Broken/无目录 = NotInstalled/spec null = Broken）
│   │           │   ├── RootfsRegistryTest.kt · 注册表 5 例（单 spec sha256 64 位十六进制/镜像源表序钉死 dl-cdn 首位 tuna 末位/URL 模式拼装/arm64-v8a 命中 aarch64/x86_64 不再登记 = null〔ABI 收敛钉死〕）
│   │           │   ├── RootfsPatcherTest.kt · 五修 5 例（DNS 回环重写+非回环不动/hosts v4+v6 各查各补/hostname 空缺才写/locale 建缺/groupIds 注入组名映射+幂等二遍不重复）
│   │           │   ├── RootfsMetaTest.kt · 镜像 meta 4 例（原子写往返+无残渣/损坏 = null/未知字段容忍且缺腿默认〔verified 读 true = M2 存量恒硬验语义〕/verified false 往返〔M3 未校验容器标记〕）
│   │           │   ├── ContainerRegistryTest.kt · 容器登记表 8 例（M3：自定义登记往返/损坏表读空不抛/URL 对齐官方 ⇒ 对齐内置 id + sha256 取官方常量/对齐条目重复添加可读错误/非法链接拒/同链接查重 + displayName 推导含查询串剥离/resolve 三态〔'' 默认合成、官方 id 合成兜底、悬空 null〕 + 自定义 spec 形态/**remove 对齐条目与自定义同权可删且默认解析不受影响**）
│   │           │   ├── ProotCommandTest.kt · argv 钉形 5 例（单发全形态 34 元素逐段/系统目录缺席不绑+四 bind 计数/cwd 三态/单发尾六段+脚本文本字面 $1$2/env 三件套；纯函数零进程）
│   │           │   ├── ShellSessionTest.kt · 哨兵帧解析 5 例（整行解析退出码/行中夹带不误触发/异 nonce 不误触发/数字缺失或畸形不误触发/nonce 十六位 hex 每命令不同）
│   │           │   ├── ShellSessionManagerTest.kt · 降级决策链 5 例（FakeSession+假时钟零进程：会话成功复用不重建/污染当条转单发+杀会话+下条重建/连坏三次冷却不再建会话/冷却届满重给机会/闲置超 TTL 收割重建）
│   │           │   ├── HostBinFarmTest.kt · farm 三链接 4 例（全就位目标正确/缺席二进制跳过/幂等既有正确链接不重建/旧链接指错删了重建；后两例 Windows 无 symlink 权限环境性跳过，Android 侧归 T19）
│   │           │   └── ShellExecutorPrepareTest.kt · 前置失败态 8 例（M3 绑定解析全列：工作区不存在/rootfs 未安装指路安装页/镜像损坏带原因/proot 缺席绝无裸跑宿主旁路/**空绑定解析默认容器〔'' 不是悬空〕/绑定指定容器按该容器解析/绑定悬空报可读错误指路重绑/默认容器无解析不误导**——全部在进程启动前抛 WorkEnvShellException 可读中文，JVM 零副作用；正向端到端归真机）
│   │           ├── probe/RipgrepArgvTest.kt · argv 钉形 3 例（完整形态逐项/极简形态+减号开头 pattern 安坐 -e 后/filesArgv 两形态；纯函数不真跑 rg）
│   │           ├── store/WorkEnvMetaTest.kt · meta 7 例（原子写往返+无残渣/损坏 = null/缺失或位置是目录 = null/未知字段容忍+toDomain 映射齐全/M1 旧 meta 无 rootfsId 读作空串且重写不 bump formatVersion/rootfsId 往返保真/**Store setRootfsId 改绑往返 + bump updatedAt + 不存在免动作（M3）**）
│   │           └── tool/ShellResultTextTest.kt · shell 结果文本 6 例（成功结果行形态+尾空白裁剪/非零退出码原样回填不转失败/无输出占位/截断尾注限额明示/超时文本带部分输出供自纠/拒绝文本对方案契约+❌ 前缀归工具层）
│   │       └── androidTest/java/com/mine/minechat/core/workenv/ · 真机冒烟 2 文件 6 例（T19 · 企业规定「UI 归用户自测、逻辑写成测试」落点；跑 :core:workenv:connectedDebugAndroidTest 或 am instrument 手动）
│   │           ├── linuxenv/SymlinkSmokeTest.kt · symlink 冒烟 4 例（JVM 环境性跳过例〔Windows symlink 权限〕Android 真跑：HostBinFarm 幂等/错链重建走真 Os.symlink + TarGzExtractor 相对 symlink 落地穿链可读 + **绝对目标重锚相对化〔「安装永判损坏」根因〕**；tar 夹具 = TarTestUtil 同格式最小复刻〔androidTest 引不到单测源集〕）
│   │           └── probe/CapabilityProbeSmokeTest.kt · app-uid 探针冒烟 2 例（常驻门：① 探针全形态真 exec + 裸 exec 明细存档〔jq-raw exit 159 = glibc 件 SIGSYS 语境〕，断言四枚全在场（jq 经 proot）；② proot 追踪双闸门 = 裸 ptrace 硬门〔**M2 shell 物理前提的应用内实证**〕+ jq 消费语境可用〔proot 追踪下版本横幅现形，env 三件走生产同款 ProotCommand.env〕）
│   ├── memory/                     · 记忆引擎（3 级 × 2 栏四元组：栏 category 一等列、name 平文件名即标题——路径体系整体退役；独立桶 memory.db version=5〔清库〕；零隐式注入铁律 = 记忆只走显式工具通道，永不进 prompt 管线）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（knowledge 模板同款：room runtime/ktx + ksp compiler；JVM 单测 jupiter 三件套）
│   │   └── src/
│   │       ├── main/java/com/mine/minechat/core/memory/
│   │       │   ├── entity/         · 三实体（复合主键均为域语义键；run 行自增 id——历史追加语义）
│   │       │   │   ├── MemoryFileEntity.kt · 文件实体（memory_file：scope_type+scope_id+category+name 四元组主键——栏是一等列〔PROFILE/COMPREHENSIVE〕、name 即显示标题，无路径列）
│   │       │   │   └── MemoryRunEntity.kt · 沉淀历史实体（memory_runs：id PK 自增 + scope 复合索引 + changed/deletedFiles〔文件名换行分隔列〕/error/duration + usagePromptTokens/usageCompletionTokens〔v5 T2 token 账本，null = 服务端不回〕——一条 = 一次 run 归档〔含失败〕）
│   │       │   │   └── MemoryProgressEntity.kt · 整理进度实体（memory_progress：scope_type+scope_id+message_id 复合主键——消息 id 锚，regenerate/fork 免特判；跨桶软引用无 FK）
│   │       │   ├── dao/            · 三 DAO
│   │       │   │   ├── MemoryFileDao.kt · 文件 DAO（四元组键 CRUD：getFile/delete 带 category+name；域整删 deleteByScope）
│   │       │   │   └── MemoryRunDao.kt · 历史 DAO（insert / runsByScope 倒序 LIMIT 50 / clearByScope——弹窗消费口径）
│   │       │   │   └── MemoryProgressDao.kt · 进度 DAO（getConsolidatedMessageIds 一次拉全内存做差集/insertAll REPLACE/deleteSessionProgress/deleteGlobalProgressByMessages）
│   │       │   ├── db/MemoryDatabase.kt · 独立桶 memory.db（三表 version=5 destructive；v4 = 四元组主键化 / v5 = memory_runs usage 两列，清库）
│   │       │   ├── guard/MemoryContentGuard.kt · 写前兜底拦截（internal 纯 JVM）：中国身份证 18 位加权校验码 + 银行卡 Luhn + SSN——校验码验证防误杀普通长数字串；命中返回类别描述
│   │       │   ├── store/           · 仓库实现四件（实体↔域映射 + 路径/frontmatter 文法）
│   │       │   │   ├── MemoryPaths.kt · 文件名规范化 normalizeMemoryName（平名字 ≤40 字禁分隔符/控制字符/点开头；非法 null → Rejected）
│   │       │   │   ├── MemoryMappers.kt · 实体↔域模型映射（file：category 列 ↔ MemoryCategory + frontmatter 解析字段；run：changed/deletedFiles 换行列 + usage 两列 ↔ TokenUsage；scope → 表列）
│   │       │   │   ├── MemoryMappers.kt · 实体↔域（toDomain 解析 frontmatter 字段 / toColumns GLOBAL id 归一空串 / memoryNameOf / usesFileStore SESSION 拒绝）
│   │       │   │   └── MemoryRepositoryImpl.kt · 仓库实现（fileLock 单 Mutex；四元组定位；versionMatches 三态；updateFileFields 重命名 = 锁内写新删旧撞名即拒；upsertContent 护栏+48KB 门；replaceAt 吞行换行）
│   │       │   ├── tool/            · 记忆工具四件（方案 D3；300 行硬门拆四文件）
│   │       │   │   ├── MemoryContextResolver.kt · 工具语境解析（internal，只解析 sessionId/assistantId 两锚点——域分流的语境源）：SelectionContextResolver 主对话动态绑定 / PinnedConversationResolver 会话路钉死〔session+assistant〕/ NoMemoryContextResolver GLOBAL 路〔无语境，模型误用得可读拒绝〕
│   │       │   │   ├── MemoryReadTool.kt · memory_read：缺省读三段清单（会话+角色+全局，每域按「用户画像/综合记忆」栏分组）；names+scope+category 定位读全文附 version；容字符串单串
│   │       │   │   ├── MemoryWriteTools.kt · 写入三件（四元组参数面：scope 缺省 assistant + category 缺省 comprehensive + name + content）：write/edit/delete + resolveTarget 级栏语境分流 + toolResultOf 三态文案（冲突回传最新内容）
│   │       │   │   └── MemoryTools.kt · 装配口：memoryTools(selection, memoryRepo) 主对话四件（含 delete）/ memoryAutoTools(resolver) 沉淀三件（**摘 delete**——推翻删除必须人裁）+ fileScopeOf/resolveFileScope 域分流（scope 三值缺省 assistant）
│   │       │   ├── consolidate/         · 沉淀整理（M3 两路：原 dream 包改名 + SESSION/ASSISTANT 三路并二）
│   │       │   │   ├── MemoryConsolidationTranscript.kt · 待沉淀计算与转录（ConsolidationBudget 常量五件 + computePendingMessages 7 天窗差集 + countPendingTurns 用户轮数 + capToTurnBudget 尾走 12 轮整对裁 + renderTranscript 60K 保尾转〔用户 8K/助手 2K 每条截断〕）
│   │       │   │   ├── MemoryConsolidationPrompts.kt · 两套 prompt（四元组口径：CONVERSATION_SYSTEM 会话路双桶 + 怎么选级/选栏/起名三段 + 同主题合并纪律 + 防注入；GLOBAL_SYSTEM 画像栏 [stated] 纪律 + 综合栏什么都记 + 起名纪律；conversationUserPrompt 构建器 + **全局 map-reduce 三件（T4）：EXTRACTION_SYSTEM 候选提取〔只提取不落库/双前缀/防注入〕/ extractionUserPrompt / globalReducePrompt〔清单+候选分块+fullReview 指令〕**）
│   │       │   │   ├── MemoryConsolidationModelResolver.kt · 模型解析（resolveConsolidationModel：会话当前模型回退助手默认；须 CHAT+TOOL+OpenAI 兼容+启用，否则 MemoryModelContext.error 可读原因）
│   │       │   │   ├── MemoryConsolidator.kt · 沉淀器本体（两路：会话路双桶落笔〔会话桶+角色桶〕进度键 SESSION:sessionId / **全局路 map-reduce（T4）**：per-session 批次 → 每会话候选提取〔单发并行 Semaphore(3)，失败批不进进度下次重试〕→ 带 memory 工具的融合回环去重写 GLOBAL〔全失败才整体失败〕；成功才写进度行；两路均收 onProgress 进度行转发 D13）
│   │       │   │   ├── MemoryConsolidationLoop.kt · 沉淀 agent 薄壳（回环本体已上 TaskAgentRunner 底座）：装 Spec（tools=memory 自动组/32 步）+ 失败语义（吞一切 Throwable→失败行，含取消）+ 成功才写进度 + 解析工具回文本进 changed/deletedFiles 与进度行（「已写入/已删除」惯例归本消费者）+ usage 落 run 行（T2）
│   │       │   │   └── MemoryConsolidationSchedulerImpl.kt · 调度器实现（M3 两路：六触发〔闲置 2min 单槽定时器每轮重启 / ≥6 轮立即 / 离开会话 / ON_STOP / 启动 resumePending 15s 延后 / **压缩后 onContextCompacted〔T7〕**〕；**同乘链已拆**——会话路一次跑完双产物；organize(ASSISTANT) 助手手动档 = 该助手会话**并行**跑会话路〔≤8，Semaphore(2)，单点失败不拖批，ASSISTANT 键聚合行记首个错 + 墙钟耗时，T5〕；failedScopes 两键 SESSION/GLOBAL；statusFlow 冷流；triggerLock 单飞；D13：onProgress 三键分发 + 结束清 progress；聚合行 usage 求和；⚠ 调度器类无单测覆盖（既有状况，本模块测试不涉调度器））
│   │       │   └── di/MemoryModule.kt · memoryModule：Room memory.db destructive + 三 DAO + MemoryRepository + consolidator/scheduler 装配（scheduler sessionRepo = organizeAssistant 查该助手会话用）
│   │       └── test/java/com/mine/minechat/core/memory/
│   │           ├── guard/MemoryContentGuardTest.kt · 护栏 8 例（身份证/卡号正反例〔含空格卡〕/SSN/手机号与流水号不误杀/干净文本直通）
│   │           ├── store/ · 名字规范 6 例 + frontmatter 5 例 + 写三态 15 例（Fakes 四元组键 + 重命名/撞名例）+ 助手域 5 例（同名三域互不串/两栏同名共存）+ 历史流 3 例（含 usage 两列往返）+ SESSION 放行
│   │           ├── tool/ · M2 域分流 7 例（缺省 assistant / global 显式 / 无助手可读错误 / 缺省读三段 / 同路径两域各读各的 / edit / delete）+ M3 后演进 session 3 例（写 SESSION 域 / 读 session 域同路径不串 / 无会话语境可读错误）
│   │           └── consolidate/ · 转录裁轮 6 例 + 进度差集 7 例 + M3 两路沉淀 4 例 + **T4 提示词 2 例（EXTRACTION 纪律 / map-reduce 组装）**（两键进度互不干扰 / conversationUserPrompt 组装 / CONVERSATION_SYSTEM 双产物纪律 / GLOBAL_SYSTEM world 判据 / extractionUserPrompt / globalReducePrompt；MemoryProgressTest.kt + MemoryConsolidationDreamTest.kt，原 dream 测试目录随包改名）
│   ├── renderengine/               · 渲染引擎（Android library · markdown 侧 vendored JetBrains/markdown，原包名 org.intellij.markdown = 可对上游 rebase，改动带 [MineChat patch] 标记，清单见 NOTICE.md；公式侧 latex-renderer 直接依赖不 vendor，com.hrm.* 唯一接触点 = latex/LatexEngine.kt）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── AndroidManifest.xml     · 模块清单（空壳）
│   │   ├── LICENSE                 · Apache 2.0 全文（上游原件拷贝）
│   │   ├── NOTICE.md               · vendor 溯源档案：来源/范围/改动清单（Apache 2.0 §4 声明，改动处行内 [MineChat patch] 标记）/rebase 上游流程/公式引擎落地记录（坐标·适配层·五项验证全绿·旧 jlatexmath 引擎铲除记录）
│   │   ├── CLAUDE.md               · 模块铁律（子目录记忆文件，进入本目录自动加载：原包名=vendored 可 rebase/com.mine.minechat.core.renderengine=自研/改动带 [MineChat patch] 标记/CommonDefs 重做合并/com.hrm.* 只准 latex 适配层/latex-renderer 单坐标伞包禁用/vendored 不受行数规范/回归门/rebase 流程）
│   │   └── src/main/java/
│   │       ├── com/mine/minechat/core/renderengine/latex/LatexEngine.kt · 公式适配层（自研）：latexConfig + LatexFormula 块级原语（LRU BlockLatexBitmapCache 8MB，命中同步直绘；未命中 BlockPlaceholder 占位异步回填）+ 测量通道 LocalLatexMeasurer/LatexInlineMeasurer；feature 层禁止 import com.hrm.*；内核 internal（见 NOTICE.md）
│   │       └── org/intellij/markdown/ · vendored 上游源码树（96 .kt + 3 .flex 词法模板；vendored 不逐一列举——顶层 IElementType/MarkdownElementType(s)/MarkdownTokenTypes/MarkdownParsingException/ExperimentalApi + ast/ flavours/（commonmark·gfm·space）html/ lexer/ parser/ 五目录，改动清单见 NOTICE.md）
│   ├── highlight/                  · 代码语法高亮（**自研轻量词法扫描器**，纯 Kotlin JVM 零依赖；全模块回归 300 行硬限；配色/渲染禁止回填本模块（归 designsystem/feature:chat）；5 门语言，加语言=加文件+注册一行；溯源登记 → NOTICE.md ②；回归门 = :core:highlight:test）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（纯 JVM 模板照 core:domain：kotlin.jvm + java-library，JVM 17，JUnit5）
│   │   ├── NOTICE.md               · 模块档案：现行架构速览（公开 API / 规则模型 / 无状态引擎 / 注册表与规模）+ 外来源码溯源登记（移植链 · AGPL 途经 · 许可实况）+ 行为基线（已知退化：JS 正则字面量、`<style>` 内文等）+ 测试基线（方法与结构锁）+ 消费方表（色板/映射/缓存，均在模块外）
│   │   ├── CLAUDE.md               · 模块铁律（子目录记忆文件，进入本目录自动加载：包名一律 com.mine.minechat.core.highlight/纯 Kotlin JVM 零 Android·Compose·Koin/引擎不变式（无状态·无灾难回溯·规则顺序=优先级·拼回不变式）/加语言=加文件+注册一行（顺序无关，无自动检测）/配色与渲染禁止回填本模块/300 行硬限适用（无豁免）/退化是预期基线/回归门/唯一消费方 feature:chat 只走公开 API）
│   │   └── src/
│   │       ├── main/java/com/mine/minechat/core/highlight/ · 自研引擎树（10 .kt；不逐一列举——顶层 HighlightToken.kt（Plain/Styled 两型 token）+ CodeHighlighter.kt（公开门面：highlight/supports，未收录语言退纯文本）+ core/（Syntax.kt 规则模型+DSL + HighlightEngine.kt 无状态线性扫描器，每次调用自建 Matcher）+ languages/（Languages.kt 注册表（名字/别名解析 + 内部语法表）+ 五语言一文件：PythonLanguage/JavaScriptLanguage/KotlinLanguage/JsonLanguage/XmlLanguage，各带私有内部语法（f-string / 模板串内文），Xml 的 `<script>` 内文结构性交 javascript 子语言））
│   │       └── test/java/com/mine/minechat/core/highlight/ · 回归门 19 例（JUnit5）：Samples.kt（5 语言语料）+ LanguageGoldenTest.kt（6 例：逐语言 scope 断言 + roundtrip + token 计数结构锁 python31/xml15/json18/kotlin19/js20）+ CodeHighlighterTest.kt（13 例：空串/未知语言·plaintext 退化/别名覆盖/大小写·空白容错/别名唯一性/每语言逐前缀 roundtrip/截断词素/空白输入/多线程共享实例与串行一致/热并发 200 次稳定）
│   ├── repository/                 · 实现层（Android library · 依赖 domain/model/database/datastore/network）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（单测显式声明 kotlinx-coroutines-core——往返测试直接依赖 runBlocking，不靠 testImplementation 继承）
│   │   ├── AndroidManifest.xml     · 模块清单（Android library）
│   │   ├── src/main/java/com/mine/minechat/core/repository/
│   │       ├── Mappers.kt          · 实体↔领域模型映射（Provider/Assistant/Session/Message/McpServer；Assistant 含 ST 绑定列与引用 id 回填、knowledgeBaseId/workenvId/imageModelId 软引用直通（image 2026-10-18 v31）、**思考三列↔Map<ProviderType, ThinkingConfig>**（columnStringFor 按协议比对：等于该协议默认就存空串〔基准是该协议默认而非 OpenAI 口径的 ThinkingConfig()，否则会把 Gemini/Claude 默认误判成已自定义〕；putColumn 空串/解析失败不落键⇒读取侧回退协议默认；两 codec 自 MappersCodec.kt 拆入〔2026-10-18 加 image_model_id 触线 300 硬门，按「超出即拆文件」分家〕）；Session 段含 parentSessionId + originMessageId 出生锚直通（行随消息存亡）+ promptMode 直通（Assistant 侧 `.name` ↔ `PromptMode.ofColumn`，session 侧可空 `?.name` ↔ `?.let{ofColumn}`，脏值回退 SIMPLE）；message.role 未知值回落 Assistant 并落一行 MineLog.w（TAG=ChatRole）；压缩四列同名同序直通；stats_* 五列→GenerationStats（全 null 双哨兵判空，2026-10-17）；last_* 三列→lastUsage（2026-10-22 上下文环）；Model 段在 MappersModel.kt）
│   │       ├── MappersModel.kt     · Model↔ModelEntity 映射（Mappers.kt 守 300 行硬门，Model 段独立成本文件；含 contextTokens 双向直通 + wire_id 空串防御回退主键 + modalities/abilities 逗号列表解析）
│   │       ├── MappersCodec.kt     · 库列 JSON 编解码 codec（2026-10-18 自 Mappers.kt 拆出守 300 硬门）：toJsonArrayString/fromJsonArrayString（列表列）+ columnStringFor/putColumn（思考三协议列）；消费方 = Mappers.kt 与 TavernMappers.kt 同包 internal 互见
│   │       ├── TavernMappers.kt    · ST 组装管线实体↔领域模型映射（Preset/WorldBook/Regex；值对象 JSON 列 + 枚举↔整数·名称 + modelParams @Serializable 编解码；WorldBookEntry 全字段直通含 caseSensitive/matchWholeWords）
│   │       ├── SelectionStoreImpl.kt · 选中态实现（委托 SelectionDataStore：DataStore 权威源 + SP 启动镜像两口直透；setAssistantAndSession 直透）
│   │       ├── SettingsRepositoryImpl.kt · 个性化设置实现（settings DataStore 两域分仓委托：常规域走 SettingsDataStore、偏好域走 PreferenceSettingsDataStore〔2026-10-14 拆分〕；四个 Snapshot 口直透各自镜像快照）
│   │       ├── ProviderRepositoryImpl.kt · 提供商 Room 实现（delete 在事务内删提供商〔模型随 FK 级联〕+ 调 AssistantDao.clearOrphanModelRefs 清助手侧悬空软引用——级联碰不到无 FK 的列）
│   │       ├── ModelRepositoryImpl.kt · 模型 Room 实现（UUID 主键铸造 + (providerId, wireId) 查重；providerName 仅 join 填充展示；delete 在事务内删行 + 调 AssistantDao.clearOrphanModelRefs 清助手侧悬空软引用）
│   │       ├── AssistantRepositoryImpl.kt · 助手 Room 实现（assistants = Eagerly stateIn 热流 + assistantsSnapshot 同步快照 + assistantsNow 直查〔见接口 KDoc〕；getById 回填全局世界书/正则引用 id，upsert 事务内同步两张连接表；delete 后补一次 sweepOrphans——FK 级联只删消息行，磁盘附件文件不归外键管）
│   │       ├── PresetRepositoryImpl.kt · 预设 Room 实现（头+明细聚合，withTransaction 原子重建明细，保 created_at）
│   │       ├── WorldBookRepositoryImpl.kt · 世界书 Room 实现（头+明细聚合，getByIds 保引用序·缺失跳过；ensurePrivateBook 有则取第一本/无则自动建默认名「世界书」）
│   │       ├── RegexRepositoryImpl.kt · 正则 Room 实现（单表三来源，observeByPreset/observeByGroup Flow 映射，getByIds 保引用序·缺失跳过）
│   │       ├── RegexGroupRepositoryImpl.kt · 全局正则组实现（组流+计数流 combine；create 生成 UUID；delete 同事务先删组内脚本再删组行）
│   │       ├── SessionRepositoryImpl.kt · 会话 Room 实现（置顶 / 重命名 / 批量删除；delete(单个) 与 delete(批量) 各补一次 sweepOrphans——删会话级联删消息行，附件文件需按引用集另清）
│   │       ├── MessagePartType.kt · `message_part.type` 字面量唯一权威（internal object）：THINKING/TOOL/TEXT/IMAGE/DOCUMENT/SUMMARY；⚠ 写侧落库用常量、读侧 toPart 比的也是同批常量，改名不会报错，库里既有行静默落进 `else -> null` 被丢；internal 而非 private 供同模块契约测试读到常量本身
│   │       ├── MessageTimeline.kt · 时间线重组纯函数：flattenTimeline（一趟建 byGroup/firstChildOf 索引；根检测三级回退、代表 isSelected→versionIndex 最小回退、孩子挂代表行 id 取 createdAt 最早、visited 防环）+ buildVersions（每 id→全组有序 id）+ resolveRepresentative（代表解析规则成函数，flattenTimeline 与 insertSummary 门卫共用防各写一份漂移）
│   │       ├── MessageRepositoryImpl.kt · 消息树 Room 实现（ChatGPT 式分叉树：孩子挂选中版本行 id，is_selected 即分支指针；getTimeline 单事务同快照、distinctBy{id} 防 key 崩溃；delete/resetAfter 事务后补 sweepOrphans（不删文件）+ **sweepSubagentOrphans 口（v36：修剪树后顺手扫子代理孤儿行，行随消息存亡——生产装配 = SessionRepository.sweepOrphanChildren，JVM 单测空 lambda）**；appendAssistant/regenerate 带 stats 任务级统计五列〔2026-10-17〕+ last_* 三列〔2026-10-22 上下文环〕；分片互转与摘要增删事务体移入下两行；详见 design/功能/上下文压缩/方案.md）
│   │       ├── MessagePartMapping.kt · message_part 行 ↔ ChatMessagePart 的**唯一互转点**（读侧 toPart〔else 收容未知 type 且只记一行 MineLog.w，行仍在库〕/ partsOf / groupPartsByMessage；写侧 toPartEntity / persistParts；冗余正文 joinedText）；护栏 = MessagePartTypeCoverageTest
│   │       ├── MessageSummaryOps.kt · 上下文压缩摘要行增删事务体（insert 四道门卫全抛异常、⚠ 改挂排在新节点增删前〔反序自环断下游〕；unfold 改挂回→断言叶子→删行，不复用 delete；MessageRepositoryImpl 两行委托）
│   │       ├── TransactionRunner.kt · 事务边界注入缝：suspend fun <R> run(block) 把 RoomDatabase.withTransaction 挡在接口后，生产实现 RoomTransactionRunner（RepositoryModule 装配 RoomTransactionRunner(get())）；本模块单测跑纯 JVM 无 Android/Room，而最需测的恰是事务体，有此缝单测才能驱动真实仓储实现而非另抄等价逻辑
│   │       ├── StorageStatsRepositoryImpl.kt · 数据详情占用实现（SQL 侧 SUM 聚合 + 只取 path 轻量查询，两读同事务同快照；归纳抽顶层 internal accumulateStorageStats 可 JVM 单测；fileSize() 经 localPathOf 解码；摘要分片计入文本桶；⚠ 图片/文件组的 byteTotal/charTotal 是 path 串长，必须忽略只取 partCount（StorageStatsAggTest 锁死））
│   │       ├── UsageStatsRepositoryImpl.kt · 主页用量统计实现（1 次 DAO 单遍聚合（loadHomeUsageSnapshot）；今日零点 = 设备本地时区换算 epoch millis 直比 created_at；token 在 impl 层相加 prompt+completion；userRole 由本层传 ChatRole.User.name——枚举只能在这一层读（core:database 不依赖 core:model），写侧同表达式契约闭合；有意不加结果缓存（one-shot 新鲜度承重））
│   │       ├── McpServerRepositoryImpl.kt · MCP 服务器实现（委托 McpServerDao；upsert 保留 sort_order/created_at，servers Flow 映射）
│   │       ├── ToolDescriptionRepositoryImpl.kt · 工具描述覆盖实现（委托 ToolDescriptionDataStore）
│   │       ├── ToolSettingsRepositoryImpl.kt · 工具级配置实现（委托 ToolSettingsDataStore，含 hanimeCookie 与 mcpLongTaskServerIds 两组）
│   │       ├── AttachmentRepositoryImpl.kt · 附件垃圾回收实现（Android library 侧唯一需 androidContext() 者）：clearPending 删 cacheDir/pending 全部文件 + 清 camera_* 残留；sweepOrphans = loadAllAttachmentPaths 经 localPathOf 解引用集 → 比 filesDir/upload 枚举，未引用且 mtime 早于 cutoff（年龄闸）者删；文件 IO 在 Dispatchers.IO
│   │       └── di/RepositoryModule.kt · repositoryModule：绑定 domain 接口→实现 + includes(database/dataStore/network)；Assistant/Session/Message 三实现均注入 AttachmentRepository——五条 FK 级联删除路径事务后补 sweepOrphans；Message/Provider/Model 三实现均接 RoomTransactionRunner(get())（删除与软引用清扫必须同事务）；**MessageRepositoryImpl 另注子代理孤儿扫除口（v36：{ get<SessionRepository>().sweepOrphanChildren() }）**
│   │   └── src/test/java/com/mine/minechat/core/repository/
│   │       ├── MessagePartTypeContractTest.kt · type 字面量 = 库中存量字面量契约 1 例（与 ChatRoleContractTest 同族）：6 个常量逐个对字面量；⚠ 最刺眼的是 summary——老 APK 回读同一库时 toPart 没这个分支，摘要 part 消失（行仍在库），用户看到压缩过的历史整段不见
│   │       ├── ModelContextTokensRoundTripTest.kt · contextTokens 往返保真 3 例（0 / 128000 / 同批字段一并往返）：守的是「toEntity·toDomain 两处手写清单漏一列不编译错」——存进去的窗口读回变 0（未手填），表单看着是空的、压缩按默认 262000 静默生效而不报错
│   │       ├── MessageLastUsageRoundTripTest.kt · 最后一轮 usage 三列往返保真 2 例（三列真值 / 全空为 null）：上下文环的分子来源，漏列不编译错但环会永远只剩轨道
│   │       ├── AssistantCompressPercentsRoundTripTest.kt · 压缩两比例往返保真 4 例（关闭档 0 / 真值 75 与 35 / 取值域上界不被夹掉 / 同批压缩列一并往返〔compressModelId、compressTargetTokens〕）：守的是与上一条同源的**静默丢失**——漏一列不编译错，拨好的触发比例读回变 0（= 关闭自动）或默认 30%，界面看着像「我没开过」；口径 = design/功能/自动压缩/方案.md §3.1
│   │       ├── PromptModeRoundTripTest.kt · prompt_mode 两列（v37）往返保真 8 例（助手 SIMPLE 默认/PRESET 真值/库列脏值回退 SIMPLE 不崩/同批绑定列防串位 + 会话 null 未覆盖/PRESET 覆盖/**覆盖 SIMPLE 与未覆盖不合并**/同批列防串位）：守映射两侧不漏列不串位——拨好的档位读回变 SIMPLE = 「ST 没生效了」静默丢失、会话覆盖读回 null = 悄悄继承助手；路线解析契约在 core:domain resolver（B2），本测试只管映射；口径 = design/功能/提示词模式路由/方案.md
│   │       ├── AssistantWorkEnvRoundTripTest.kt · workenvId 往返保真 3 例（未绑定空串 / 真值 UUID / 同批软引用列一并往返〔knowledgeBaseId、presetId、modelId〕）：守的是与前两条同源的**静默丢失**——漏一列不编译错，绑好的工作区读回变 ""（=未绑定），工具报「未绑定」而界面看着像「我没绑过」；唯一权威 = DB 列 assistant.workenv_id（v23→v24）；口径 = design/功能/workenv/方案.md D2
│   │       ├── AssistantImageModelRoundTripTest.kt · imageModelId 往返保真 3 例（2026-10-18 图片生成 M1，形态同 workenvId 版）：未绑定空串 / 真值 id / 同批软引用列一并往返不串位；唯一权威 = DB 列 assistant.image_model_id（v31 清库加列）；静默丢失形态 = 绑好的生图模型读回 ""，工具报「未绑定」而界面看着像绑过
│   │       ├── SummaryFoldTreeTest.kt · 摘要行插进树后选中链形状单测 4 例（行构造器手摆不走 Room；树形态契约见 design/功能/上下文压缩/方案.md §4）：摘要插在折叠段之后、flattenTimeline 不改即穿过（摘要就是链上普通节点）/ tail fork 多孩子整体改挂后取到的仍是压缩前 createdAt 最早者 / 读取窗口从摘要行起算 / 未压缩会话窗口是全量
│   │       ├── SummaryFoldRoundTripTest.kt · 摘要插入→展开往返单测 10 例（驱动真实 MessageRepositoryImpl，经 TransactionRunner 注入缝绕开 Room）：往返后整张表逐字段回原状 / 展开不碰折叠点之后对话（含前置断言：先证「带着孩子删摘要行会级联删下游」防伪绿）/ fork 多孩子往返回样 / 四门卫各一例（非选中版本行/链尾/跨会话/不存在）+ 展开侧两例（非摘要行/不存在）
│   │       ├── OrphanModelRefTest.kt · 删模型 / 删提供商 → 助手侧软引用不悬空 4 例（驱动真实 ModelRepositoryImpl / ProviderRepositoryImpl，经 TransactionRunner 注入缝绕开 Room）：删模型只清指向它的列不连坐（2026-10-18 起含 image_model_id——同助手聊天/生图引用同删模型时同清、指向存活模型不连坐）/ 删提供商的批量级联同样清（含 image_model_id）/ 删除与清扫走同一道事务缝（锁 tx.run 不被拆成两句直调）/ 无悬空时清扫不重写助手行；每例先断言「删除前确实没有悬空行」防伪绿（清扫若跑在删除之前就无行可清，断言照样过）
│   │       ├── OrphanModelRefTestSupport.kt · 上条的测试脚手架：内存版 ModelDao/ProviderDao/AssistantDao + 行构造器（assistantRow 含 imageModelId 第三软引用参，2026-10-18；FakeAssistantDao 实现 clearOrphanImageModelId 第三清扫）；⚠ 同 RepositoryTestSupport 第一原则——FakeProviderDao.delete 复刻 ON DELETE CASCADE（不实现则「删提供商致悬空」场景根本不发生）、清扫按**模型表现状**判悬空而非按调用方传的 id 列表（真 SQL 是 `NOT IN (SELECT id FROM model)`）、写回值与生产写入路径逐字一致
│   │       ├── RepositoryTestSupport.kt · 仓储测试脚手架：内存版 MessageDao/MessagePartDao + StubAttachmentRepository + DirectExecutor；⚠ 第一原则 = 宁可过度忠实实现危险行为，也不为测试好过而阉割——FakeMessageDao.deleteById 复刻 SQLite ON DELETE CASCADE 递归级联删，简化成只删本行则「展开不删下游」永远为真（假绿比红更危险）；统计聚合三方法一律 error() 炸出不返回假数
│   │       ├── TimelineTestSupport.kt · 测试共用行构造器 testMsg（默认「自成一组、被选中」的最小 MessageEntity，四个测试文件共用）
│   │       ├── TimelineFlattenTest.kt · flattenTimeline 单测 11 例（ChatGPT 式分叉树语义）：空表/线性链/编辑开新分支旧下游隐藏/回切先前版本子树恢复/左右切换两版本各挂各下游/下游延续跨版本/重生成切版本下游随分支/根组选中非 v0/同版本多孩子取最早/组内无选中回退最小 version_index/环状坏数据 visited 终止（JUnit5）
│   │       ├── TimelineEdgeCaseTest.kt · 边界/坏数据 10 例：同组两版本共父下游互不干扰 / 组内两条 isSelected 取行序首条 / 无选中且下标平局取首条 / 孤儿父回退 / 无根无孤儿第三级兜底返回全部行 / 环状坏数据出口去重前有重复行、去重后唯一（防 LazyColumn key 崩溃）/ 版本图每 id 映射全组按下标升序 / 版本图平局保持行序 / 版本图空表
│   │       ├── TimelineOracleTest.kt · 新旧实现**逐项对拍**：legacyFlatten/legacyVersions = 整改前旧算法（O(n²)）逐字副本只读 oracle；200 组随机构造树（多版本组/零或两条选中/孤儿父/成环/时间戳小范围高平局/行序打乱）断言新旧 flatten 与 versions **逐项相等**，并带生成器退化守卫（多节点 ≥60、深链 ≥10、重复行路径 ≥1）
│   │       ├── MessagePartTypeCoverageTest.kt · type 字面量读侧完备性护栏 4 例（三方对拍：反射取常量集 ↔ 显式样本表 ↔ 读分支）：每个常量都有样本且有读分支、每个样本经落库读回与原文相等、未知 type 丢弃分片并留恰好一行 W、已知分片零日志（热路径禁记）
│   │       ├── ChatRoleMappingCoverageTest.kt · role 读侧完备性 2 例：每个 ChatRole 往返不落静默默认且零日志、未知 role 仍回落 Assistant 但恰好一行 W（带原始列值与 message.id）
│   │       ├── CapturingLogSink.kt · 测试用 MineLog 采集汇点（非测试类）：供上两条断言「该记的记了、不该记的没记」
│   │       └── StorageStatsAggTest.kt · 数据详情归纳单测 7 例：text/thinking/tool 合并累加且按助手分组 / ⚠ 图片·文件组的 byteTotal·charTotal 必须被忽略只取 partCount（同名列对不同 type 含义不同）/ 文件行按磁盘大小累加、缺失路径计零仍计个数 / 百分号转义附件 url 解码后计入真实字节（带前置断言防伪绿）/ 非 file 协议 url 计零不抛 / 归属助手取不到不抛且总数照计 / 未知 type 只建账不累加；type 字面量按落库 wire 值写死钉线格式
│   └── designsystem/               · 设计系统（Android library · namespace com.mine.minechat.core.designsystem · 依赖 core:model）
│       ├── build.gradle.kts        · [构建配置·不展开]（含 androidTest 三件：testInstrumentationRunner + debugImplementation ui-test-manifest（createComposeRule 宿主 Activity）+ junit/test-runner/ui-test-junit4，版本由 Compose BoM 管）
│       ├── AndroidManifest.xml     · 模块清单（Android library）
│       ├── src/main/
│           ├── assets/icons/       · 71 个品牌 logo SVG（官方全彩/黑白），只住 {provider,model,tools} 三子目录（55+16）——解析器也只扫这三目录，根目录不许放散件 [不逐一列举·见 design/claude/ops.md §1.4]
│           ├── java/com/mine/minechat/core/designsystem/
│           │   ├── format/         · UI 层共享格式化
│           │   │   └── CompactNumber.kt · 数字缩写 k/m（<1000 原样、≥1000 用 k、≥100万用 m，四舍五入一位小数、尾数 .0 省略）；公开面 Long.compactNumber() + Int 宽化重载（免调用方 toLong()）；⚠ 同文件 Float.oneDecimal() 刻意不上提——仍只有 chat 一个消费方，两次法则不成立，留原文件 private
│           │   ├── theme/          · 主题（颜色/字体/尺寸/形状）
│           │   │   ├── Theme.kt            · 主题入口（明暗 / 动态色 / 预设主题合并）
│           │   │   ├── PresetTheme.kt      · 预设主题枚举
│           │   │   ├── PresetFont.kt       · 预设字体组（英文槽 + 中文槽合成 FontFamily + JetBrainsMono）
│           │   │   ├── CustomFont.kt     · 自定义字体解析（latinPath/cjkPath → Font(File) 合成 FontFamily，英文槽优先）
│           │   │   ├── CustomThemeScheme.kt · 自定义主题一次性生成（一色@2021/2025 官方派生（variant/contrastLevel 已参数化开放）· 两色/三色@融合 harmonize 手工板 · 两色@spec2026 SchemeCmf）+ 烘焙/冻结读取
│           │   │   ├── ColorSchemeArgb.kt · ColorScheme ↔ 48 槽 ARGB Long 列表扁平化（冻结持久化格式）
│           │   │   ├── Type.kt             · 字体排版
│           │   │   ├── Shape.kt            · 形状（圆角）
│           │   │   ├── Dimens.kt           · 尺寸 / 间距
│           │   │   ├── GlassStyle.kt       · 毛玻璃共享配方（glassHazeStyle 多彩 tint + glassBorderColor 描边：深色=白高光 16%、浅色=outlineVariant 发丝线；GlassTintAlpha 0.6 internal——同时是 MineSolid 混色权重；消费方收敛至 theme/style 渲染收口一处，两次法则）
│           │   │   ├── ExtendColors.kt     · 扩展颜色槽
│           │   │   ├── ContextRingColors.kt · 上下文环三档色（track/output/input 取中性灰阶 gray4/gray7/gray10，随 LocalDarkMode 自动换算明暗；不与主题蓝紫撞色；2026-10-22）
│           │   │   ├── CodeHighlightColors.kt · 代码语法高亮色板：15 语义槽位 + 明暗两工厂 + compositionLocalOf + MaterialTheme.codeHighlightColors 访问器；色值取自 Atom One 官方配色（零依赖定性，溯源见 core/highlight/NOTICE.md ②）；⚠ 唯一偏离 = fallback 取主题 onSurface——未着色文本须与主题正文同色（代码块底 surfaceContainer）；Theme.kt 按明暗 provide；配色规矩见 design/claude/ui-rules.md
│           │   │   ├── color/              · Material Color Utilities 色彩引擎（HCT，43 文件，vendored 不逐一列举）
│           │   │   ├── style/             · 表面风格抽象层（方案 → design/功能/表面风格/方案.md）：组件只交「槽位风格 + 形状 + 采样源」，不认识具体风格；槽位契约 9 槽冻结（加槽兼容、改语义违约）
│           │   │   │   ├── SurfaceStyle.kt    · 数据模型：SurfaceFill（Solid 平涂 / Grain 平色+softlight 颗粒 / Glass tint+已解析 HazeBlurStyle）+ SurfaceStroke + SurfaceStyle(fill, stroke, elevation) + untinted()（气泡关 = 无色玻璃 / 完全隐身）
│           │   │   │   ├── SurfaceStylePack.kt · 风格包容器（11 槽 = D5 冻结 9 槽经 D7 修订拆 snackbar 语义双槽、2026-10-19 悬浮底栏 bottomBar 入族；加槽 = sanctioned 扩张路径），与 themeId 正交自由搭配
│           │   │   │   ├── SurfacePacks.kt    · surfaceStylePack(useGlass) 唯一解析口（未来 styleId 多风格路由 seam）+ mineGlassPack（现状收编）/ mineSolidPack（混色 GlassTintAlpha + 颗粒 0.2 + 发丝描边）+ semanticSnackbarStyles（D7b：底 ExtendColors 档1 + 档2 描边 + 噪点 + 3dp 投影，两包同配，对拍 Sonner 值结构）+ barGrainSlot（bottomBar 槽两包同配：surfaceContainer 实底不 lerp〔保深一档分层〕+ 颗粒 + 发丝，2026-10-19 用户拍板底栏永不走 haze 玻璃线）
│           │   │   │   ├── GrainTexture.kt    · 噪点贴图登记处（GrainTextures.softNoise）+ 进程级 BitmapShader REPEAT Brush 缓存（物理像素平铺、一张只解码一次）
│           │   │   │   └── SurfaceModifier.kt · Modifier.surface 渲染唯一收口：shadow（最外层）→ 填充（Glass=clip+hazeBlur 无源降级 tint；Grain=clip+同层两笔底色+颗粒；Solid=background(color, shape)）→ 描边；零组合期调用
│           │   │   └── preset/             · 2 套预设主题（品牌蓝 + Claude）；主题 id 命中不到即回落首个（`Theme.kt` 内联 `PresetThemes.first()`）
│           │   │       ├── BrandPreset.kt   · 品牌蓝（primary #1F6FEB）
│           │   │       └── ClaudePreset.kt  · Claude
│           │   ├── component/      · 公共组件（两次法则上提于此）
│           │   │   ├── BrandIcon.kt        · 品牌 logo 图标（SVG 运行时加载；着色按文件内容分流——剪影稿随主题 onSurface 着色 / 真彩稿原样固色；未命中兜底 = 裸首字母居中无自带盘，底盘归调用方；SVG 归属规矩见 design/claude/ops.md）
│           │   │   ├── BrandIconResolver.kt · 品牌名→资产解析（provider/model/tools 三子目录清单缓存 + 各类别匹配链：提供商 正则→精确→别名→模糊子串 / 模型 剔 / 前缀真实名 + 正则→精确→别名 / 工具 精确+别名；产出 BrandAsset(fileName, silhouette)，剪影判定按文件缓存）
│           │   │   ├── SvgSilhouette.kt    · SVG 剪影判定 isSilhouetteSvg（纯文本解析 fill/stroke/stop-color，属性式与样式式都收，fill-opacity/fill-rule/stroke-width 天然不命中）：只写 currentColor / 黑白灰且 ≤1 色 = 剪影 → 随主题着色；写死任何有色相颜色 = 真彩 → 原样固色；保守边界（双灰度画稿 / 渐变写死色 / 认不出的色名如 gold / url(#)）一律判真彩
│           │   │   ├── AvatarCircle.kt     · 圆形头像（支持真实图片引用 image 参数，回落首字符；非列表场景用——抽屉/消息头/详情/弹层，列表行首统一走 EntityIcon；图片分支走 EntityImage）
│           │   │   ├── BottomCreateToolbar.kt · 底部悬浮「创建」工具条（胶囊按钮图标+文字，滚离顶部收起纯图标；唯一消费方 = 世界书详情）
│           │   │   ├── CardGroup.kt        · 卡片分组容器公共 API 面（item 支持可选 onLongClick；DslMarker + CardGroupScope DSL + CardGroup 容器 + Preview；实现件在 CardGroupEntries.kt）
│           │   │   ├── CardGroupEntries.kt · CardGroup 实现件（同包 internal：CardGroupItem/ExpandableItem/Entry 模型 + CardGroupScopeImpl 收集器 + ListItem/ExpandableListItem/Header 三种条目渲染器；internal 不出 designsystem 模块）
│           │   │   ├── SettingsEntryItem.kt · 设置页「图标条目」统一构建（CardGroupScope 扩展：`settingsEntryItem(onClick, icon, @StringRes headlineRes, supportingRes)`，图标+标题+说明；五大分区复用；参数 `@StringRes` 因 CardGroup 内容 lambda 非 Composable 上下文）
│           │   │   ├── EntityCard.kt       · 实体卡片（全项目列表气泡唯一标准：行首图标内置（默认渲染 EntityIcon，iconType/iconImage/iconModifier 逃生参数，leading 槽位可整体覆盖）/ subtitle 第二行小字 / badge 徽标 / trailing 尾部控件槽位；titleModifier = 名称 Text 的共享元素槽位；覆盖 助手/提供商/预设/世界书/正则/知识库）
│           │   │   ├── EntityIcon.kt       · 实体图标（全项目列表行首统一分发器：32 圆底盘 + 24 图标三级分发——image 真实头像 Crop 圆铺满（走 EntityImage）/ BrandIconType 品牌 SVG 命中走透明底盘 + Fit logo / 兜底透明底盘 + 首字符自然字号 onSecondaryContainer；ModelCard 直接调用）
│           │   │   ├── EntityImage.kt      · 头像 / 实体图标图片共用底座（EntityImage + EntityImageCache，两次法则上提）：① 固定解码尺寸 EntityImageDecodeSize = Size(320,320)（覆盖最大档 88dp×3.5=308px）⇒ 共享元素两端 Coil 记忆缓存键（含 coil#size）**同键**，源端已解码那份目标端直接命中，12MP 原图解码不再落在转场窗口内；② 进程内 SynchronizedLruCache<String, ImageBitmap>（8 条 ≈3.3MB 上界，键 = 图片引用字符串、文件名带时间戳故天然不失效）组合期同步命中即 Image(bitmap) 首帧直画，未命中才回落 AsyncImage 并在 onSuccess 写回（只取 BitmapImage.bitmap 原样引用 + asImageBitmap 包装，不拷贝）
│           │   │   ├── EntityOptionRow.kt  · 单选候选项行（绑定类弹窗统一行：行首 AvatarCircle 首字头像 + 名称 + 行尾 RadioButton 圆圈选中标记〔非对勾〕，整行可点、提交语义归调用方——点行暂选后「确定」或点选即生效皆适用；Tavern 绑定 + 知识库/工作环境/生图模型绑定四处共用）
│           │   │   ├── EntityActionSheet.kt · 实体三点动作弹层（全项目唯一标准：提供商/预设/正则组/世界书/助手五处共用）：SheetAction 动作模型（destructive = error 红图标文字 / 默认 primary 图标），头部 avatarText 可选首字头像（avatarImage 图片引用），动作行不自动关弹层——收起时机归调用方（预设导出需保持到文件回调）
│           │   │   ├── ConfirmDialog.kt    · 公共中性确认弹窗（title/message/confirmLabel/onDismiss/onConfirm + confirmColor 默认 primary；「删除」红按钮的语义由调用方给，不写死成删除——非删除类确认〔取消选择等〕借它避免按钮读成「删掉这个」）
│           │   │   ├── ConfirmDeleteDialog.kt · 公共删除确认弹窗 = ConfirmDialog 薄委托（按钮走 common_delete 且 error 红 / common_cancel，title/message 参数传入保留各 feature 文案；助手/提供商/预设/世界书/正则组/知识库六处 + 提供商模型卡删除共用）
│           │   │   ├── CreateImportDialog.kt · 新建+导入双按钮弹窗（全项目唯一标准：名称输入 + 主色「新建」实底 + 描边「导入」竖排全宽，取消走 common_cancel；各 feature Host 持草稿与 launcher；预设/世界书/正则组/正则脚本共用）
│           │   │   ├── TextInputDialog.kt  · 单行文本输入弹窗（全项目唯一标准：label/placeholder 可选、confirmEnabled 门控，取消走 common_cancel；背景图 URL/会话重命名/正则组重命名共用；多行编辑弹窗不属本形态不收编）
│           │   │   ├── SharedTransitions.kt · 共享元素转场桥：LocalSharedTransitionScope / LocalNavAnimatedVisibilityScope（app 壳提供）+ Modifier.sharedElementTransition / sharedBoundsTransition（同 key 配对飞行；scope 缺失 no-op，Preview 安全）+ UserProfileSharedKeys（设置用户头 ↔ userprofile 资料页，仅 avatar 整元素 key）
│           │   │   ├── HomeZoomAnchor.kt   · 主页缩放锚点桥（跨 feature 协作：chat 胶囊写、app 壳两层读，feature 互禁依赖故住公共层）：HomeZoomAnchor（pillCenter 根坐标 mutableStateOf，胶囊 onGloballyPositioned 上报；缩放为 graphicsLayer 纯变换不重布局 → 锚点天然冻结在手势必现时刻）+ LocalHomeZoomAnchor（未 provide 时 null → 消费方回退默认锚点，Preview 安全）
│           │   │   ├── NavForeground.kt    · 栈顶信号桥（app 壳 → feature 页面下发「本 Nav 页是否为回退栈顶」）：LocalNavForeground（app 壳 NavForegroundDecorator 逐 entry provide；转场进行中——离场被覆盖 / push 了新页 / 已 pop 出栈——读值立即 false；未 provide 默认 true，Preview/单测安全）；存在理由 = 2026-10-16 手势被吞事故——activity 1.13 起 androidx BackHandler 与 nav3 返回手势 handler 汇入同一 NavigationEventDispatcher 且同优先级后注册者在队头，页面内 enabled 的 BackHandler 会在 push 转场期间抢走手势执行不可见操作；页面 BackHandler 的 enabled 一律以本值为门
│           │   │   ├── SwipeDeleteCard.kt  · 左滑删除卡片
│           │   │   ├── Tag.kt              · 通用标签（三档尺寸 SMALL 32×12/8sp · LARGE 40×15/10sp · META 宽自适应×高内容撑〔行高16sp+竖1×2〕/11sp/胶囊50%，META = ModelMetaTags 专用）
│           │   │   ├── ModelMetaLabel.kt   · 模型元数据标签（单 + modelTypeTagText 类型短标）
│           │   │   ├── ModelMetaTags.kt    · 模型标签行（META 放宽档宽自适应×高内容撑〔行高16sp+竖1×2〕/11sp/胶囊50%、间距横4竖2 对拍 MR；首位「类型」文字标 Chat/Embed/Image/Rerank〔INFO 蓝〕，仅 CHAT 追加图标标：模态组合标〔SUCCESS 绿，输入图标 + Model_TagArrow 右箭 + 输出图标，文=Model_TagText / 图=Composer_Image，图标尺寸=标签行高 lineHeight（META 16sp⇒16dp）模态图标再内缩1dp〕、Tools=Settings_Mcp〔WARNING 橙〕、Think=Model_Thinking〔INFO 蓝〕；上下文窗口标不渲染；唯一消费方 ModelCard，恒有类型标打头）
│           │   │   ├── ModelCard.kt        · 模型行卡（单列通栏：EntityIcon 32 + 名称 titleMedium 单行省略 + ModelMetaTags 标签行 + 可选行尾「设置」按钮〔onOpenSettings 非空才渲染：Settings_Preference 24dp、热区=按钮本身、子级 clickable 不连带整卡点击；提供商列表接编辑表单，挑选器/选择器传 null 无按钮〕；横内边距/图标间距走 EntityCard 标准（16/12），竖内边距 12 / 名称→标签 2 对拍 MR 行卡；已添加模型 / 自动获取 / 模型选择器共用，selected = primaryContainer 高亮不打勾；交互 = M3 标准 combinedClickable〔单击抬手即生效 + 同帧涟漪，onLongClick 传 null 即无长按：提供商列表删除 / 选择器取消选择〕——**禁止改回双击手势层**，理由见 ShortDoubleTapGestureLayer 红线）
│           │   │   ├── ModelSelectSheet.kt · 模型选择弹层（搜索 + 按提供商分组单列行卡列表 + 底部提供商展栏，**分组键 = providerId——重名提供商不合并**〔2026-10-10 修复：组头/chip 显示名 = 组内 join 名、item key = providerId〕；聊天页 / 知识库 / 助手模型配置共用）；onDeselect 非空时给**当前选中那张卡**挂长按 = 取消选择（传 null 的调用方不出现长按），确认弹窗由调用方托管；布局与状态住本件，分区件住 ModelSelectSheetParts.kt
│           │   │   ├── ModelSelectSheetParts.kt · 模型选择弹层分区件（本文件私有尺寸 + internal：LazyListScope.modelGroups 分组列表 DSL / ModelSelectSearchBar 搜索框 / ModelSelectNoMatch 空结果 / ModelSelectProviderHeader 组头 / ModelSelectProviderRail 底部展栏双向联动）
│           │   │   ├── Vibration.kt        · 震动反馈工具
│           │   │   ├── SettingsPage.kt     · 设置页容器（整页单滚动骨架；imePadding 内置；snackbarHost 零参槽直传 Scaffold——页面自持 AppSnackbarState，缺槽逼手搭 Scaffold 的历史成因已除；contentScrollable=false 退出滚动模式——内容 Column 高度有界，空态双轴居中 / 自持 LazyColumn 页用，nestedScroll 折叠联动恒在骨架不受影响）
│           │   │   ├── EmptyStateHint.kt   · 列表空态提示（全项目唯一标准，两档规范见 design/claude/ui-rules.md §3.8：bodyMedium 灰字（onSurfaceVariant）水平居中；整页列表空态双轴居中——调用方传 fillMaxSize + 骨架 contentScrollable 随列表空否 / 页内区块 in-flow 档只传 padding；不自带 fillMaxSize，高度语境归调用方；私有 CenteredHint/CenteredEmptyHint/RegexEmptyHint 变体已铲）
│           │   │   ├── SettingsTabsPage.kt · 页签式设置/编辑页统一骨架（折叠顶栏 + **悬浮底部页签条** + 页签内滚；tabs/selectedTab/onTabSelect 为骨架参数；**悬浮覆盖型**——content 全高 fillMaxSize，SegmentTabRow 药丸**动态撑开**浮于内容之上（左右 pageSideInset 边距内 fillMaxWidth、分段 weight 等分、底边距 segmentTabBottomMargin 28dp〔人因学定型〕，BottomCenter overlay + 投影），**内容从条底下穿过**（世界书悬浮「添加条目」同款语义，用户参照主聊天页悬浮工具条）；**宿主滚动容器 bottom 避让规约 = Dimens.segmentTabClearance（108dp）**，世界书悬浮「添加条目」按钮仍用 fabClearance=88 两 token 分工；键盘沉降〔IME inset 快照态驱动 AnimatedVisibility，弹出沉/收起浮〕+ 手势条避让骨架统一给；**horizontalPadding 只加内容列**（底栏恒只吃一份 pageSideInset，2026-10-22 修双层叠加挤窄药丸）；tabs=null 单页形态=世界书详情；imePadding 骨架统一消费——硬约束，CursorFollowTextField 顶起协议的物理前提；记忆（全局/助手）/预设详情/预设条目编辑/世界书详情/世界书条目编辑/知识库详情/工作环境详情/助手思考等页共用；snackbarHost 槽（与 SettingsPage 同款）；PrimaryTabRow 仅抓包详情弹层 Pager 场景；**2026-10-22 起可选 `bottomBarLeading`/`bottomBarTrailing` 槽**：非空时药丸收窄为 weight、两侧各一枚 44dp 动作圆（提供商详情用它挂测连接/保存/获取/添加；全 null 时旧行为逐字不变）；提供商详情已套本骨架）
│           │   │   ├── SettingsLayout.kt   · 设置布局（SettingsCollapsingTopBar + rememberSettingsTopAppBarState）
│           │   │   ├── SegmentTabRow.kt    · 分段页签条（**动态撑开的悬浮药丸**：父给宽度上限内 fillMaxWidth 撑满〔左右屏幕边距归宿主〕、分段 weight(1f) 等分；禁止悬浮 wrap 结构子项无约束 fillMaxSize；段高 36/容器 44dp 药丸〔corner 22/18 全圆，iOS HIG 触控甜区〕+ 投影 3dp + LocalMinimumInteractiveComponentEnforcement=false 关 M3 48dp 触达虚胖；选中段 = surfaceBright 浮起胶囊 + onSurface、未选中透明 + onSurfaceVariant〔选中态不用 primaryContainer〕；页签页唯一标准——SettingsTabsPage 悬浮底条；与 SegmentedChoiceRow 的 M3 分段按钮是两个家族）
│           │   │   ├── SegmentTabAction.kt · 底部药丸两侧动作圆（2026-10-22）：44dp 圆 + surfaceContainerHigh + 3dp 投影；圆内 20dp 图标或转圈（loading）；enabled=false 降透明度；图标钮必带 contentDescription；提供商详情与记忆页共用
│           │   │   ├── SectionLabel.kt     · 列表分区组头（titleSmall 主色小标题；预设条目页「已挂载/未挂载」+ 世界书详情「条目」共用；零字符串资源）
│           │   │   ├── SegmentedChoiceRow.kt · M3 分段按钮选择行（单选 SegmentedChoiceRow + 多选 SegmentedMultiChoiceRow，泛型 options/label；选中无打勾仅高亮；提供商类型/MCP 传输/模型类型·模态·能力/主题色彩模式/配色方案 9 处手写副本收编）
│           │   │   ├── HollowThumbSlider.kt · 空心环滑块滑条（连续滑条唯一标准：知识库 topK/阈值 + 助手背景不透明度共用）：M3 Slider 只留拖动/吸附/无障碍，视觉全交 HollowSliderTrack 自绘；滑块槽用 2×环宽隐形占位撑出（M3 触摸映射与自绘几何同源）；封装 alpha28 SliderState 重载的 thumb/track 成对插槽，调用方只传 rememberSliderState 的 state
│           │   │   ├── HollowSliderTrack.kt · 空心环轨道层（**全项目滑条唯一轨道实现**，连续 + 离散档位共用）：一笔画完轨道条/环脚印圆缺口/可选档位圆点/空心环；几何唯一口径 = 环心行程取轨道槽整宽（与手指一一对应）、轨道条向槽两侧各外扩一个环外半径 ⇒ 视觉轨道宽 = 滑条宽 − 环外径、环心距轨道两端恒一个环外半径（两端环外缘贴轨道端、整颗环在轨道内）；缺口 = 环外圆本身（与轨道条 PathOperation.Difference，切缝取环心落在挖孔内不可见）⇒ 填充与未活动色贴环外弧相切、环上下不留月牙；圆角端帽与环外圆内切被挖掉 ⇒ 环像塞子收住轨道端；levelCount ≥ 2 才画 6dp 等距档位圆点（左半 activeTickColor / 右半 inactiveTickColor，选中那颗被环心实心点盖住）；draw 阶段读 state 只重绘不重组；另导出 drawHollowRing（18dp/3dp 描边/9dp 实心点）+ hollowTrackCenterX（档位标签落点，与环心同源）+ HollowThumbSize（internal，落点与留白基准）、HollowTrackHeight=16dp（与 M3 SliderTokens 同高）
│           │   │   ├── ThinkingLevelSlider.kt · 思考档位滑条（助手思考子页 + 聊天配置弹窗共用）：Slider 离散吸附 steps=档数−2（M3 只留拖动/吸附/无障碍）+ 公共 HollowSliderTrack 轨道层（levelCount = 档数 ⇒ 档位圆点等距等大、选中那颗被环心实心点盖住，轨道与连续滑条同一套口径）+ 档位名标签行（每格 weight 等宽保整格点按跳档、格内文字按 hollowTrackCenterX 同一落点像素级平移对齐环心、激活 primary 加粗、空名显「—」；档位 <2 不渲染）；零字符串资源、档名全参数传入；alpha28 插槽只挂 SliderState 重载——rememberSliderState 位置传参 + LaunchedEffect 外部档位回同步
│           │   │   ├── WheelSheet.kt       · 通用「密码锁式」滚轮底部弹层（LazyColumn + SnapFlingBehavior；字号/字重 / 温度 / Top-p 共用，到达即停）
│           │   │   ├── EditorFields.kt     · 编辑表单三件套（输入行/开关行/只读下拉；editorFieldColors 透明底 + 聚焦描边/label/光标 = primary / **失焦·失能描边 = outline 槽**〔真·M3 出厂同款 = rikkahub 裸出厂同款；旧 outlineVariant 浅一档在 Claude 主题下与弹窗底近同色不可见，2026-10-21 修正〕；editorSwitchColors 开关 M3 默认配色 App 一款；EditorTextField 带 isError/supportingText；⚠ 单行分支必须 singleLine=true（防软换行不可见 + 回车插 \n 两坑）；多行委托 CursorFollowTextField；各编辑器页共用）
│           │   │   ├── CursorFollowTextField.kt · 光标跟随输入框（全项目多行输入标准组件：TextFieldState、min~max 行生长 + 到顶框内滚 + 双向光标跟随 + 键盘 inset 变化向外层可滚祖先发 bringIntoView 顶起请求；效应分置 CursorFieldTextSync/CursorFieldImeLift/CursorFieldFollow 三子件；**colors 默认 = editorFieldColors 统一槽**〔2026-10-21 归一，旧裸出厂与统一槽两档口径曾并存〕；系统提示页/CardField/EditorTextField 多行分支/预设模板/工具描述页共用）
│           │   │   ├── AppSnackbar.kt     · 公共提示条（替代 M3 SnackbarHost：抢占式——新提示立即顶掉旧条不排队、3s 自定义计时；满宽横条左对齐 bodyLarge、12dp 圆角；placement 参数化——默认 Bottom 落 Scaffold snackbarHost 槽（preset/regex/assistant/worldbook），chat 页走 Top 内容区顶部 overlay（键盘免疫）；语义双色（D7/D7b，值结构对拍 Sonner 0.4.0 richColors）：AppSnackbarType = Success/Error 两值——底 = ExtendColors 档1（浅粉彩近纸/暗语义染黑，明暗镜像自动成对）作噪点宿主 + 档2 同系描边 + 3dp 投影，字色 = 语义饱和档（绿 green7/红 red6，组件直读色板，Tag 同例）；右上角手动关闭圆叉（对拍 Sonner showCloseButton：20dp 圆 + 1dp 同系描边 + 12dp AppIcons.Close，无涟漪，点按 dismiss 走 150ms 退场，文字右侧避让 36dp）；恒 MineSolid 语义槽（玻璃线退出 snackbar；glassBlur 仅选风格包）；Error 左红竖条已裁）
│           │   │   ├── ShimmerBox.kt      · 微光占位块（行业骨架屏样式，自绘 infiniteTransition 不引第三方库：surfaceContainerHighest 灰底 + 白色高光带 1.4s 循环斜扫；尺寸由调用方 modifier 决定；Markdown 图片块加载中占位用，附件图/头像按需再接）
│           │   │   └── ShortDoubleTapGestureLayer.kt · 短双击（200ms）三击手势层（单击/双击/长按；覆盖 LocalViewConfiguration 双击窗口，反编译核实经 LayoutNode 下发生效）；**唯一消费方 = 输入区装饰胶囊**——红线：非空 onDoubleTap 会把单击压满一个双击窗口才回调、且本层无 indication（无涟漪/按压态），只有单击动作的行卡禁止使用；要「连点算一次」又不延迟第一击时改在消费方自设窗口
│           │   └── icon/           · 图标（自绘 ImageVector）
│           │       ├── AppIcons.kt     · 统一入口（object AppIcons 聚合 imagevector 全部图标；2026-10-11 + Refresh；2026-10-20 + History〔沉淀历史弹窗钮〕、Datamanage_Export/Import；2026-10-22 + Model_Test/Save/Agent，撤 Chat_Speed）
│           │       └── imagevector/    · 图标原料（78 个 internal，以目录为准）
│           │           ├── IcAdd.kt               · 新增（加号）
│           │           ├── Ic_Agent.kt           · 通用·Agent / 子代理（双环交叠，fill；源 design/SVG/agent.svg 24 画布原坐标；聊天配置区「子代理」tile，2026-10-22）
│           │           ├── Ic_Assistant_CharacterCard.kt · 助手详情·角色卡（人像+文本行卡片，fill；源 Material Symbols 960 空间换算）
│           │           ├── Ic_Assistant_SystemPrompt.kt  · 助手详情·系统提示（双圆点+双文本行卡片，fill；源 Material Symbols 960 空间换算）
│           │           ├── Ic_Assistant_TavernBinding.kt · 助手详情·Tavern 绑定（圆角方框+中心圆环+顶部圆点 link，fill；源 design/SVG/link.svg，Material Symbols 960 空间换算）
│           │           ├── Ic_Back.kt             · 返回
│           │           ├── Ic_Chat_CopyOutline.kt · 聊天·复制（描边）
│           │           ├── Ic_Chat_Duration.kt    · 聊天·耗时
│           │           ├── Ic_Chat_Edit.kt        · 聊天·编辑消息（方框+铅笔）
│           │           ├── Ic_Chat_Expand.kt      · 聊天·展开（四角全屏框，描边；富内容快照卡「展开钮」= 激活层无障碍主入口）
│           │           ├── Ic_Open_External.kt   · 打开·外部（缺顶盖方框 + 斜出箭头，描边；B 类富内容激活层「外部浏览器打开」钮）
│           │           ├── Ic_Refresh.kt         · 刷新（Material Symbols refresh filled 路径；富内容激活层刷新钮，2026-10-11）
│           │           ├── Ic_Save.kt            · 通用·保存（软盘；fill，源 design/SVG/save.svg Material Symbols 960 空间；提供商配置页底部右圆，2026-10-22）
│           │           ├── Ic_Chat_More.kt        · 聊天·更多（横排三点）
│           │           ├── Ic_Chat_Menu.kt        · 聊天·菜单（侧边栏）
│           │           ├── Ic_Chat_New.kt         · 聊天·新建会话
│           │           ├── Ic_Chat_Retry.kt       · 聊天·重试
│           │           ├── Ic_Chat_ScrollToBottom.kt · 聊天·回到底部（下箭头，Material arrow_downward；回底 FAB）
│           │           ├── Ic_Chat_Send.kt        · 聊天·发送
│           │           ├── Ic_Chat_Stop.kt        · 聊天·停止（圆角方框，圆角半径 2/24 视口，SVG 风格 arcTo 真圆弧）
│           │           ├── Ic_Chat_Gauge.kt       · 聊天·表盘（统计栏块 1「req + tok/s」；源 design/SVG/统计1.svg ×1.5 换算 16→24，表盘弧/指针 stroke + 中心点 fill）
│           │           ├── Ic_Chat_Text.kt        · 聊天·文本（气泡+两行）
│           │           ├── Ic_Chat_TokenIn.kt     · 聊天·输入 token（圆环+上箭头，fill；源 Material Symbols 960 空间换算）
│           │           ├── Ic_Chat_TokenInCache.kt · 聊天·输入 token·命中缓存（上箭头+左实右断圆环，fill；缓存>0 时替代 TokenIn）
│           │           ├── Ic_Chat_TokenOut.kt    · 聊天·输出 token（圆环+下箭头，fill；源 Material Symbols 960 空间换算）
│           │           ├── Ic_Chat_Tool.kt        · 聊天·工具
│           │           ├── Ic_Model_Thinking.kt   · 模型·思考（深度思考/Reasoning）
│           │           ├── Ic_Model_Test.kt       · 模型·测试（波形/脉冲；fill，源 design/SVG/model-test.svg Material Symbols 960 空间；提供商配置页测连接，2026-10-22）
│           │           ├── Ic_Model_TagArrow.kt   · 模型标签·模态指向右箭（轻量 chevron，fill；源 design/SVG/right.svg〔Material Symbols chevron_right〕960 画布缩至 24 原比例不放大）
│           │           ├── Ic_Chevron_Right.kt    · 右箭头
│           │           ├── Ic_Close.kt            · 关闭
│           │           ├── Ic_Composer_Camera.kt   · 输入区·拍照
│           │           ├── Ic_Composer_File.kt     · 输入区·文件
│           │           ├── Ic_Composer_Image.kt    · 输入区·图库
│           │           ├── Ic_Datamanage_Export.kt · 数据管理·导出（箭头离开托盘；源 design/SVG/daochu.svg，Material Symbols 960 → 24 画布；导入和导出页「导出备份」）
│           │           ├── Ic_Datamanage_Import.kt · 数据管理·导入（箭头进入托盘；源 design/SVG/daoru.svg，Material Symbols 960 → 24 画布；导入和导出页「导入恢复」）
│           │           ├── Ic_Home_Tab.kt    · 主页·底部导航（房子线稿：尖顶屋顶 + 两侧墙体 + 中间门下凹；⚠ 渲染为空心环非实心块——两条子路径绕向相反（鞋带和 +456/−198），NonZero 填充把内轮廓减掉 ⇒ 墙/顶带均匀 2 单位厚，与右槽设置齿轮 strokeLineWidth=2f 同一档线稿；第三条子路径是 Symbols 惯有零长光学中心标记，照抄不删，同 Ic_Chat_Text）
│           │           ├── Ic_More_Vertical.kt    · 更多（竖三点）
│           │           ├── Ic_Clean.kt            · 通用·清理（扫帚，EvenOdd 单路径；网络请求页「清空」与系统日志页「清理」两处消费，调用点均 tint primary + Modifier.size(Dimens.iconMedium)）
│           │           ├── Ic_History.kt           · 历史记录（表盘 + 逆时针箭头，stroke 2 圆头；源 Material Symbols history；记忆三级顶栏左侧「沉淀历史」钮 + AppIcons.History，2026-10-20）
│           │           ├── Ic_Netcapture_Export.kt · 网络请求·导出请求体（下载入盘箭头；详情弹层右上导出按钮，tint primary）
│           │           ├── Ic_Provider_Drag.kt    · 提供商·拖拽（六点）
│           │           ├── Ic_Search.kt           · 搜索
│           │           ├── Ic_Settings_Assistant.kt  · 设置·助手
│           │           ├── Ic_Settings_Check.kt      · 设置·勾选
│           │           ├── Ic_Settings_Component.kt  · 设置·组件
│           │           ├── Ic_Settings_ContextCompress.kt · 设置·上下文压缩（自绘 fill：中间一横条 + 两侧向内收箭头 =「两头往中间折」；viewport 24×24 直写坐标，无 SVG 空间换算；助手「模型配置」与聊天「配置区」共用同一枚）
│           │           ├── Ic_Settings_DataUsage.kt  · 设置·数据详情（饼图）
│           │           ├── Ic_Settings_Delete.kt     · 设置·删除（垃圾桶轮廓 delete outline；源 design/SVG/删除.svg Material Symbols 960 空间换算 ÷40，四子路径单 Path nonZero 环绕镂空）
│           │           ├── Ic_Settings_Edit.kt       · 设置·编辑
│           │           ├── Ic_Settings_Feature.kt    · 设置·功能
│           │           ├── Ic_Settings_Interaction.kt · 设置·交互
│           │           ├── Ic_Settings_Knowledge.kt  · 设置·知识库（三层数据库圆柱 database，fill；源 design/SVG/rag.svg Material Symbols 960 空间换算（÷40、y+24）；功能配置分区入口（MCP 下方）+ AppIcons.Settings_Knowledge）
│           │           ├── Ic_Settings_Logcat.kt     · 设置·LogCat（系统日志抓取，功能调试分区入口）
│           │           ├── Ic_Settings_Mcp.kt        · 设置·MCP
│           │           ├── Ic_Settings_Mcp_Outline.kt · 设置·MCP（描边，服务器未连接态）
│           │           ├── Ic_Settings_Memory.kt    · 设置·记忆（书签描边 bookmark border，fill；源 design/SVG/memory.svg〔Material Symbols 960 栅格 + group 平移〕；设置功能配置入口 + 助手详情 + 聊天配置区三处共用，AppIcons.Settings_Memory）
│           │           ├── Ic_Settings_Model.kt      · 设置·模型
│           │           ├── Ic_Settings_Moon.kt       · 设置·月亮（深色）
│           │           ├── Ic_Settings_Netcapture.kt · 设置·网络捕获（网络请求抓包，功能调试分区入口）
│           │           ├── Ic_Settings_Preference.kt · 设置·偏好
│           │           ├── Ic_Settings_Preset.kt     · 设置·预设（方框+铅笔 edit_square，填充；源 design/SVG/预设.svg；服务配置入口；助手详情 Tavern 绑定用 Ic_Assistant_TavernBinding）
│           │           ├── Ic_Settings_Regex.kt      · 设置·正则表达式（eco 叶子+叶脉，填充；源 design/SVG/正则.svg；服务配置入口 + 助手详情复用）
│           │           ├── Ic_Settings_Render.kt     · 设置·渲染
│           │           ├── Ic_Settings_Sun.kt        · 设置·太阳（浅色）
│           │           ├── Ic_Settings_Theme.kt      · 设置·主题
│           │           ├── Ic_Settings_Tools.kt       · 设置·本地工具
│           │           ├── Ic_Settings_Ui.kt         · 设置·界面
│           │           ├── Ic_Settings_WorkEnv.kt    · 设置·工作环境（圆环 + 中心点，fill；源 design/SVG/workenv-new.svg〔Material Symbols 960 栅格 + group 平移〕；功能配置分区入口（知识库下方）+ AppIcons.Settings_WorkEnv）
│           │           ├── Ic_Settings_WorldBook.kt  · 设置·世界书（摊开的书，描边；服务配置入口 + 助手详情复用）
│           │           ├── Ic_Time_Moon.kt           · 时间卡·月亮（实心新月双弧 + 右上四角 sparkle；源 design/demo/time.html 主卡片滑块图标，0.68 倍中心缩放烘焙进坐标；抽屉昼夜时钟卡夜滑块 + AppIcons.Time_Moon）
│           │           ├── Ic_Time_Sun.kt            · 时间卡·太阳（实心圆 r4.5 + 8 根圆头光芒描边 1.7；源 design/demo/time.html 主卡片滑块图标；抽屉昼夜时钟卡日滑块 + AppIcons.Time_Sun）
│           │           ├── Ic_Workenv_Folder.kt      · 工作环境·目录条目（Material folder 实心；源 design/SVG/workenv_folder.svg；FilesTab 条目行 leading + AppIcons.Workenv_Folder）
│           │           ├── Ic_Workenv_File.kt        · 工作环境·文件条目（Material description 页轮廓 + 两行文字镂空 + 折角；源 design/SVG/workenv_file.svg；FilesTab 条目行 leading）
│           │           ├── Ic_Workenv_Export.kt      · 工作环境·导出（file_upload 箭头上穿出盘；源 design/SVG/workenv_export.svg；设置 TAB「导出 zip」行 leading）
│           │           ├── Ic_Workenv_Linux.kt       · 工作环境·Linux 环境（Material computer 显示器 + 底座横条喻环境，fill 挖孔屏幕；源 design/SVG/computer.svg；列表页顶栏容器图标 = 容器列表页入口 + AppIcons.Workenv_Linux）
│           │           └── Ic_Workenv_Shell.kt       · 工作环境·Shell（自绘终端：fill 圆角框挖孔 + stroke「>_」提示符圆头〔描边先例 Ic_Chat_Tool〕；源 design/SVG/workenv_shell.svg；feature/chat ShellApprovalDialog 标题行 leading + AppIcons.Workenv_Shell）
│           ├── res/drawable-nodpi/bg_noise_soft.png · 128×128 灰度高斯噪点平铺贴图（μ=128 softlight 中性、σ≈18，Python+Pillow 生成 seed 固定）——MineSolid 风格磨砂颗粒的唯一纹理源，模块自有 res 规矩见 design/claude/ops.md §1.1
│           ├── res/font/jetbrains_mono.ttf · 等宽代码字体（预设「等宽」字体组英文槽）
│           └── res/values/strings.xml · 组件字符串（预设主题名×2 · 预设字体名×3 · 模型元数据×9（含 model_tag_context_window `%1$dK`） · 滑动操作×2 · 模型选择×2 · 通用 more · 通用 删除/取消（ConfirmDeleteDialog / CreateImportDialog / TextInputDialog 等公共弹窗按钮）· settings_back）
│       ├── src/test/java/com/mine/minechat/core/designsystem/component/
│       │   └── SvgSilhouetteTest.kt · 剪影判定单测 7 例（JUnit5）：currentColor/无 fill 判剪影 · 写死黑白灰单色仍判剪影（#000 与 black 同色不裂两种）· 写死品牌色（粉/gold/rgb 彩色）不判剪影 · 真彩多色不判 · 黑白双色保守判真彩 · fill-opacity/stroke-width/fill-rule 不误当颜色 · 渐变看 stop-color、none/transparent 跳过
│       └── src/androidTest/java/com/mine/minechat/core/designsystem/component/
│           └── SharedComponentsSmokeTest.kt · 共享件渲染冒烟 7 例（JUnit4）：EntityCard 渲染与「更多」不穿透 onClick · ModelCard · ModelSelectSheet 组头+双卡+展栏计数 · ModelSelectSheet **同名提供商不合并成组**（重名回归钉）· CursorFollowTextField snapshotFlow 上报 · EntityOptionRow 名称渲染与整行点击回调；口径 = 假状态渲染不崩 + 关键节点在，不测像素（视觉归 @Preview）；⚠ 半展开 sheet 折叠线外 item 只能 assertExists（可见视口 < 布局视口，assertIsDisplayed 恒挂）
│
├── design/                         · 文档与素材区（六文体分类与目录归属权威 = design/claude/docs-rules.md；根目录只许存量散件 mr_new.svg + svg_to_path.py，禁止新增散件；列举档位按 docs-rules.md §4.2，草稿区素材增删不触发同步）
│   ├── claude/                     · 权威详版规则区（根 CLAUDE.md 只留铁律速览 + 按需读取路由；细节禁止回填根文件）
│   │   ├── architecture.md         · ★ 架构权威详版（分层 / 依赖方向 / app+feature+core 模块包结构 / DB 预览期破坏性口径 / 包前缀速查）
│   │   ├── st-boundary.md          · ★ ST 接入边界铁律全文（四件套 / 永不适配清单 / 裁定护栏表 / ST 兼容实现基准）
│   │   ├── ui-rules.md             · ★ UI 开发规范权威详版（两次法则 / 页面四件套 / 公共骨架 / 图标系统 / 尺寸规范 / MR 参考边界 + IME inset 硬约束）
│   │   ├── ops.md                  · ★ 资源/构建/运维权威详版（res 前缀 / 品牌 logo SVG assets 例外 / 签名 + Baseline / §3 文档同步触发纪律 / §4 外来源码行数门豁免名册 + §4.3 行数门机械校验 `gradlew lineGate` / §5 真机操作：§5.1 人机分工、§5.2 装机一律 `adb install -r` / §7 外网通道：web_fetch 被 DNS 拦时自动走本机 class 代理 `127.0.0.1:7890`，代理也不通则停下报告用户）
│   │   └── docs-rules.md           · ★ 文档框架权威详版（六文体 / 目录归属硬规则 / FILETREE 范围·档位·写体 / 写作模板 / §5.4 台账维护四纪律〔当轮更新·过期即改带实测依据·无测试集必标明·未做原因禁含糊〕 / 功能生命周期 / 同步纪律总表）
│   ├── docs/                       · 成品实现文档区（现在时；触碰成品逻辑同任务修订）
│   │   ├── 待办清单.md              · 全局唯一待办台账（编号只增不删；功能分家台账留一行链接；#25 = 测试源集地图〔10 模块有单测 / 3 模块有真机测试 / 18 模块两者皆无〕）
│   │   ├── 提示词组装管线流程图.md    · ★ 输入 → 请求体全链流程图（mermaid 20 图；渲染管线的上游对称篇）
│   │   ├── 上下文压缩实现.md         · ★ 压缩成品实现（一把尺子 rulerTokens / 四道门禁 / 自动·手动两条入口 / 摘要行与折叠缝 / 两个配置面与文案键）
│   │   ├── 上下文环.md               · ★ 上下文环成品实现（发送按钮 1dp 三段环：末轮 usage 三列来源 / 角度夹取 / 明暗 6 色 / 生成中隐藏 / 文件索引）
│   │   ├── 提供商页面.md             · ★ 提供商详情成品实现（SettingsTabsPage 两页签 + 底栏 `[圆·药丸·圆]`：配置=测连接/保存、模型=获取/添加；连接测试最小请求；状态与文件索引）
│   │   ├── 工作环境实现.md           · ★ WorkEnv 成品实现（文件面 L0/L1 + Linux 面 L2 + 多容器 M3 现在形：三层能力 / 目录树即真相·两级绑定 / 容器登记表与安装链 / proot 执行链·绑定解析 / 审批闸门 / 十三件套工具（含 T1 后台作业四件套 bg_run/status/output/cancel：唯一注册表·独立通道·cancel·完成时落盘 bg/）/ UI 三页 / 护栏知情项 / 文件索引）
│   │   ├── 渲染/                    · 消息渲染管线文档
│   │   │   ├── 渲染管线与流式时序.md  · 从 SSE 到 Compose 的完整渲染数据流 + 流式逐字/语法检测时序
│   │   │   ├── 滚动与跟随实现全账.md  · ★ 滚动/跟随/防闪全仓审计（专职机器 13 文件 1823 行、8 指令 3 源、3 套独立实现、补丁轮次与 87 处 TODO(debug)；**§7 自辨结论：滚动层只认数字、身份在内容层**；§8 换版本闪逐帧定罪 13/13 全为变高向、顶边钉住）
│   │   │   └── 富内容快照与激活实现.md · ★ 富内容成品实现现在时（2026-10-11 真机轮）：首帧生成链含稳定门 v2 常数 / vh=0 契约全档 / 快照仓与键 / 卡面三档 / 激活层终版 chrome 与刷新重截语义 / 文件汇点取证 / **瓶颈台账 12 条** / 待裁清单（门 v3 分级渐进 P0）；方案档案冻结不回改、修订以本文为准
│   │   └── 性能/                    · 性能实现文档
│   │       ├── 性能技术实现.md        · ★ 性能现状全景台账（保活并发 / 缓存五层 / 数据层 / 渲染滚动 / 启动 / 网络 / 构建包体 + 债务台账编号只增不删）
│   │       └── 对拍/                  · 可复跑证据脚本（home_stats_agg_oracle.py 主页统计聚合对拍 · rag_candidate_oracle.py RAG 候选读取对拍）
│   ├── 功能/                        · 功能档案区（每功能一目录；方案.md 六节模板，完工即冻结、永不回改；mining/ 取证工具、参照源码树与 zip 存档不列举）
│   │   ├── ST组装管线/               · SillyTavern 提示词组装管线（方案.md ★ 落地方案 + st_pipeline/ Python 复刻逐字节对拍参照）
│   │   ├── 新宏引擎接入/             · ST Macros 2.0 纯 Kotlin 移植（方案.md ★ 完整方案 + 新旧裁决表；旧引擎死代码删除待用户明令）
│   │   ├── 显示正则通道/             · 显示端正则通道方案 B 临时换肤（方案.md ★ 设计档案：库里存原文 / 渲染前临时变换 / prompt 管线零改动）
│   │   ├── 显示换肤通道v2/           · 显示换肤的性能与健壮性加固（方案.md = 拍板 D1–D10 + D3/D1 修订块〔异步化 / 预算与降级只在显示通道 / 编译缓存 / 宏快照〕；待办清单.md = 分家台账 = 全局 #21）
│   │   ├── 正则宏求值/               · 正则替换串/trim 条目宏求值 + ST 替换回调全对齐（方案.md ★ 设计档案）
│   │   ├── 编辑落库通道/             · runOnEdit 编辑落库：正则不落库 + 全文宏烘焙落库（方案.md ★ 设计档案）
│   │   ├── RAG检索/                  · MineChat 原生 RAG 检索（方案.md ★ v3.1 定稿：一期形态 A 已实施，零隐式注入）
│   │   ├── Home真换页/               · Home 由覆盖层改 nav3 一等路由页（方案.md ★ 实施档案）
│   │   ├── 主页统计/                 · 主页统计面板 + 底部导航栏配色修正（方案.md ★ 设计方案）
│   │   ├── 消息分页/                 · 消息时间线分页 ChainPager 页界策略（方案.md ★ 细化方案）
│   │   ├── 上下文压缩/               · 自动文本压缩：摘要 = 折叠缝真实消息行 + 滞回触发（方案.md ★ 拍板 13 条 + 待办清单.md 分家台账 = 全局 #15）⚠ 判定口径（上闸/下闸/门禁）以 `功能/自动压缩/方案.md` 为准（本档案冻结不回改）；**树形态与摘要行语义仍以本档案为准**
│   │   ├── 模型上下文窗口/           · 模型级 `context_tokens` 字段（方案.md 已冻结：DB 列 / 实体·domain·映射 / 表单数字框〔留空 = 未手填，占位写默认 262000〕；消费方 = 压缩分母 + 工具循环预算；分家台账 = 全局 #16）
│   │   ├── 自动压缩/                 · 压缩判定按模型上下文窗口百分比（方案.md ★ **已落地**：拍板 D1–D7 / 分母 = 聊天模型窗口〔`TaskModelResolver.chatWindowTokens`，未手填默认 262000、模型行缺失才为 0 ⇒ 压缩不可用〕/ 保留段按 token 累加〔无「保留 N 条」概念〕/ 门禁 = 4 档 / 配置键 = compress_trigger_percent·compress_keep_percent（DB v23 重建表，无 compress_keep_count / compress_threshold） / 两个配置面各换尺子〔助手模型配置页 + 聊天配置区弹窗〕+ 待办清单.md 分家台账 = 全局 #17；判定口径以 `功能/上下文压缩/方案.md` 为准但不回改其档案，树与摘要行语义仍以那份为准）
│   │   ├── 上下文环/                 · 发送按钮上下文环（方案.md ★ 已落地：D1–D9 / 32dp 圆内缘 1dp 三段环 / 末轮 input+output = 下一轮预估 / 明暗 6 色 / 生成中隐藏 / 700ms 扫弧；数据 = message.last_* 三列，主库 v33 清库在案；分家台账 + 全局 #51）
│   │   ├── 提示词模式路由/         · 注入模式（SIMPLE 默认 / PRESET）= ST 注入唯一入口（方案.md ★ 成稿待批 + 修订块 R1：路线只由显式模式值决定、**永不从绑定推导**；PRESET 载荷按 会话→助手→内置全局预设 `builtin_default` 解析，**绑定永不为空**〔助手默认绑定即内置预设，被删引用清空后落空默认〕；默认模式永固定 SIMPLE = 保险丝；解析唯一入口 `PromptRouteResolver`，`ChatPromptAssembler` 分叉只准读它；SIMPLE 下绑定可保存但不消费；待办清单.md = 分家台账 T1–T9 = 全局 #53；铁律 = `design/claude/st-boundary.md` §1 第 5 条）
│   │   ├── 提供商底栏与测试/         · 提供商详情底栏改版（方案.md ★ 已落地：删 NavigationBar/Pager → SettingsTabsPage + `[圆·药丸·圆]`；配置=测连接/保存、模型=获取/添加；连接测试 = 草稿 + 首个 CHAT 模型最小请求；分家台账 + 全局 #52）
│   │   ├── workenv/                  · WorkEnv 工作环境（方案.md = M1 文件面档案，已冻结〔真机九条验收全过〕；M2方案.md = M2 Linux 面权威源——rootfs 注册表〔Alpine 首镜像〕+ proot 常驻会话〔坏则降级单发〕+ shell 审批闸门〔逐条弹窗+进程级放行〕+ workenv_shell 第九件工具，实施收尾中〔T19/T20 余项〕；M3方案.md = M3 多容器权威源——rootfs 链接开放输入〔sha256 可选，空 = 未校验装标红〕+ containers.json 登记表 + 安装链多实例化 + 工作区 meta.rootfsId 绑定消费 + 容器列表子页，**已落地**〔拍板 M3-D1–D8，T21–T25 全录 §6；UI 真机自测归用户〕；工具异步 T1 = 后台作业四件套 bg_run/status/output/cancel〔→ design/功能/工具异步/方案.md〕；待办清单.md = 分家台账〔M1 T1–T10 勾满 / M2 T11–T18 勾满 + T19–T20 排期 / M3 T21–T25 勾满，UI 自测待用户〕)
│   │   ├── 数据管理/                 · 整机备份与覆盖恢复（设置→应用数据第二行；`core:backup` 文件级快照三库 + 设置 + 四媒体目录，`.mcb` 默认口令加密，恢复状态机 + 启动对账；`feature:datamanage` 导出/导入单页；方案.md = D19–D25 + 实际流水线，待办清单.md = 分家台账 = 全局 #20；**M1 代码/JVM 测试完成，真机验收未做**）
│   │   ├── MVU变量/                  · MVU（MagVarUpdate）变量框架**已退役剔除**（2026-10-17 用户明令：代码/表/宏全删、主库 v30 清库；档案保留 = 设计考据：方案.md 拍板 D1–D12 + 退役修订块 D13；待办清单.md 分家台账随退役销号 = 全局 #32）
│   │   ├── 富内容渲染/ · 代码块富内容 + 正文 HTML 组件渲染（全局 #9 立项：三档路由〔①文本级→ ② 原生 HTML/CSS 子集渲染器 → ③ WebView 快照+激活双层〕+ 活性检测判据〔jsoup 静态扫：script/`on*`/`javascript:`/输入·提交·媒体·嵌套 → ③，干净 → ②〕+ 交互二分法 + A 类 mermaid 离线壳 + B 类安全契约全开；方案.md = 拍板 D1–D21；待办清单.md = 分家台账 = 全局 #9，M1–M3 已全清，后续 T15–T17〔T17 已结案 2026-10-13，T15/T16 按用户裁定暂不动〕）
│   │   ├── 正文渲染性能/ · 正文渲染卡顿专项（P1；方案.md v0.1 = 现状证据 + 归因修正 + 测量计划 + 冻结边界 + 验收指标，**测量阶段、源码修改暂停**）：T17 位图解码移出主线程后暴露的下一层卡顿；实测**否证**「解析在重组热路径」（290s 内主线程解析仅 3 次〔13.2/3.3/2.3ms〕且无一次落在卡顿帧窗口、取产物命中 0.1ms），第一调查对象改为 `MarkdownInline` 的 `buildAnnotatedString`（**无 remember ⇒ 每次重组无条件重建**；一窗 473 次重组 = 473 次重建）
│   │   ├── 快照一屏化与手动定格/ · 富内容快照升级（方案.md = 拍板 D1–D9：截高 = min(内容高, 一屏)〔不足按内容·白底不留，mermaid 豁免〕+ 激活层定格键〔抓当前 DOM 剥 script → 快照引擎重渲覆盖原缓存键；与刷新键对称——刷新喂源码回初始态、定格喂 DOM 存当前态〕+ PNG 维持〔WebP 备选〕；待办清单.md = 分家台账 = 全局 #38）
│   │   ├── 工具循环预算/          · 工具循环上下文预算制（方案.md：撤 MAX_TOOL_ROUNDS=6 无限轮、无保险丝、失控用户自停；dispatcher 出口 24K 截断 / 轮间清旧〔keep=3〕/ 前缀摘要压缩〔保尾 8，复用 ContextCompressor〕/ 分母 = chatWindowTokens × 80% / 超限清+压重试一次——已实施，§6 含轮间等待指示器与 D4 回落修订；in-loop 纯内存与会话级压缩零冲突；待办清单.md = 分家台账 = 全局 #41）
│   │   ├── 统计栏改版/            · 消息级生成统计（方案.md：两块图标+文字〔表盘 req·tok/s + 知识库图标 Σtok·缓存%〕、长按浮窗渐进披露、usage 列语义升级「末轮→累计」+ message 五 stats_* 列 v29 清库；用户拍板：接受重建/总 tok=Σ输入+Σ输出/无 usage 显示 0；待办清单.md = 分家台账 = 全局 #42）
│   │   ├── 块装箱/              · 任务消息折叠容器（方案.md：尾部 3 可折块〔与 prompt 侧 keep=3 心智对齐〕+ 盒头卡 + 弹窗懒列表渐进披露、粘性块〔图/文件/摘要〕永不进盒、流式 grace 缓收「吸入」动效、纯派生态不落库与 ToolLoopCompactor 正交；行业参照 Cline 折中路线；待办清单.md = 分家台账 = 全局 #43）
│   │   ├── 表面风格/            · 表面风格抽象层 + MineSolid 复刻风格（方案.md ★ M1 已落地：haze 纯色背景观感逆向取证〔0.6 混色 + softlight 噪点 + 发丝描边，blur 平色恒等〕⇒ 廉价静态复刻 + theme/style 抽象层〔SurfaceStyle 数据模型 + Modifier.surface 渲染唯一收口 + surfaceStylePack 解析口 = 未来 styleId 路由 seam〕；槽位契约 9 槽冻结〔加槽兼容、改语义违约〕；MineGlass = 现状收编 / MineSolid = 混色 + 磨砂颗粒贴图 + 描边；全局 #12 ColorOS 风格族地基由此落成）
│   │   ├── 图片生成/              · 图片生成 toolcall（方案.md v1 成稿待批：generate_image 工具 + OpenAI 兼容生图客户端〔恒两键请求体、双形双载体收〕+ 助手绑定生图模型列〔清库加列〕+ ToolResultContent.images 回媒体通道；待办清单.md = 分家台账 = 全局 #44）
│   │   ├── 记忆/                  · 原生记忆组件（方案.md v1〔M1 已完工冻结〕+ M2方案.md〔ASSISTANT 助手级域，2026-10-19 完工〕：独立桶 memory.db + core:memory 新模块——SESSION 会话现场卡〔锚消息 id 版本链，分支感知〕+ GLOBAL 用户记忆〔[stated] 只记用户原话〕+ ASSISTANT 角色记忆〔M2，双方正史；工具 scope 缺省 assistant、做梦第三路 SESSION 整理成功后同乘、删除助手级联清理〕三域；显式工具四件 memory_* 零隐式注入 + 后台「做梦」整理器〔自持 agent 环、五触发、失败不自动重试〕+ 乐观锁 + 敏感护栏双层 + feature:memory 两页；参照 rikkahub 全链路、结构性差异五条；待办清单.md = 分家台账 = 全局 #46；MVU 退役指定替身）
│   │   ├── 工具diff预览/          · 工具调用 diff 用户侧预览（方案.md：workenv 四件〔edit/write/delete/move〕红绿对照——入参 JSON 直接推 diff 零协议改动，详情面板「变更预览」分区置顶 + 时间线行尾 +N −M 徽章，ExtendColors 红绿档零新增色板，截断 50 行/侧 + 500 字/行，坏参回退现状；模型侧回显文本不动〔D3 纯 UI〕；单批完工无分家台账 = 全局 #45）
│   │   ├── 任务代理/              · 任务代理底座（方案.md v1 成稿待批：core:domain/task/agent 唯一运行时 TaskAgentRunner——Spec 实例化子代理〔单发/回环/批并行同体〕，零持久化零新表〔产物落点归消费者已有桶：memory.db 三表 + 主库 message 摘要行〕，usage 必选件〔memory_runs 加两列 = memory.db v4→v5 清库破坏性，施工前预告〕，主链路 ChatGenerationRunner 永不收编，spawn 派生后置 P3〔深度闸 ≤3〕；D13 过程可见态〔Spec onProgress 进度流 → 三级状态行实时走字，仅回环型配面、纯内存零落盘〕；待办清单.md = 分家台账 T1–T8 = 全局 #49）
│   │   ├── Agent形态/             · 单 Agent 解剖定位（方案.md v1：「MineChat = 单 Agent 应用」——三件套〔ST 管线 = 提示词组装层 / rootfs 工作环境 = 沙盒 / 本地工具组 = 工具面〕+ 会话〔Agent 对话·树〕+ 助手〔会话之上的归属层，与 DSH workspace 反向包含：归属配置归助手、文件执行归 workenv〕；「Agent 能力全走本地工具通道」硬纪律；D6 修订〔异步 harness 全做，另立工具异步档案〕+ D7「以 Agent 为核心的 RP」〔提示词与工具面归用户〕+ D8 任务依据阶梯〔GLOBAL→ASSISTANT→SESSION→GENERATION + 五字段登记制：依据/锚/触发/产物/生命周期 + §5 全表〕；判断尺 = 新功能先答归位哪一层）
│   │   └── 工具异步/             · 异步 harness 五件套（方案.md v1 成稿待批：后台作业三件套〔workenv_bg_run/status/output + files/bg 输出 + ShellSessionManager 复用 + 审批同闸门 + 30m/2h〕/ 任务清单 todo_write / 定时唤醒 schedule_* / 异步子代理 agent_run(background) / 事件喂回·并行·fork〔v2 起〕；分家台账 = 待办清单.md T1–T7 = 全局 #50；无 schema 破坏，T3 会话级任务表若需则主库 bump 清库预告）
│   ├── testcases/                   · 测试材料用例库（喂 :core:domain:derive 推算跑手；运行产物 out/ 不进树）
│   │   └── pipeline/                · 提示词管线用例（*.case.json 清单 + 角色卡/世界书/正则材料 + README 格式说明）
│   ├── demo/                        · UI 预览与请求体原型 HTML（一次性草稿，不逐一列举；think_bodyreq.html = 思考请求体原型，ThinkingConfig 等源注释指向它）
│   ├── SVG/                         · 图标源 SVG（Material Symbols 自绘稿等，不逐一列举）
│   ├── icons/                       · 早期图标素材 .kt + README 映射表（不逐一列举）
│   ├── Logs/                        · 更改历史日志
│   │   └── ChangeLogs.md            · 每次任务完成后追加一条更改摘要（最新在上；触发纪律 ops.md §3，条目格式 docs-rules.md §5.1）
│   └── filetree/                    · 文件树文档（本目录）
│       └── FILETREE.md              · 本文件（项目文件树，当前态；镜像范围·档位·写体 = docs-rules.md §4）
│
├── .gitignore                     · 本地 git 忽略清单（根文件；政策 = ops.md §2 纯本地仓库：构建产物 .gradle/.kotlin/build、本机配置 local.properties、运行产物 out/、研究依赖 node_modules/、keystore 密钥一律不入库；.git 目录本身不进树——工具基建，同 .gradle 口径）
│
├── build.gradle.kts                · 根构建脚本：plugins 声明 + `lineGate` 任务（行数门机械校验——第一方单 .kt >300 行硬失败抛 GradleException、`*Screen.kt` 200–300 行只 warn；扫 app/feature/core 三树跳 build/.gradle；豁免名册 = ops.md §4.1；不挂 check，手跑 `gradlew lineGate`）
│
├── settings.gradle.kts             · 根设置脚本：pluginManagement / dependencyResolutionManagement（FAIL_ON_PROJECT_REPOS + google·mavenCentral·jitpack）仓库声明 + `include` 全模块清单（`:app` + `:app:baselineprofile` + 15 core + 17 feature —— 新增模块的唯一登记点）
│
├── gradle.properties               · 根 Gradle 属性（JVM 参数 / AndroidX / Kotlin 代码风格等构建期开关）
│
├── gradlew                         · Gradle Wrapper 启动脚本（Unix；随包提交保证构建可复现，与 gradlew.bat 同源）
│
├── gradlew.bat                     · Gradle Wrapper 启动脚本（Windows）
│
├── local.properties                · 本机环境配置（SDK 绝对路径；随机器不同 ⇒ 不入库，见 .gitignore）
│
├── gradle/                         · Gradle Wrapper 与版本目录
│   ├── libs.versions.toml          · ★ 版本目录（version catalog）：全项目依赖坐标与版本的唯一权威源，模块 build.gradle.kts 经 libs.* 引用
│   └── wrapper/
│       ├── gradle-wrapper.jar      · Wrapper 引导 jar
│       └── gradle-wrapper.properties · Wrapper 分发地址与 Gradle 版本钉死
│
├── CLAUDE.md                       · 根记忆文件（每次开工自动加载：高频铁律速览 + §0 按需读取路由表；权威详版 = design/claude/*.md 五份 + core/{renderengine,highlight,knowledge}/CLAUDE.md）
│
└── keystore/                       · 签名密钥 + 配置
│   ├── minechat-release.jks        · 签名密钥库（PKCS12，别名 minechat）
│   └── keystore.properties         · release 签名配置（STORE_FILE/STORE_PASSWORD/KEY_ALIAS/KEY_PASSWORD；缺失时回退 debug 签名）
