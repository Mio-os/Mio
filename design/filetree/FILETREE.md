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
│   ├── build.gradle.kts            · [构建配置·不展开]（baseline 构建型：profileable + 不混淆不压缩 + debug 签名，仅供生成模块真机采集；debug 与 release 同签名——adb install -r 覆盖保数据，供 StrictMode/Perfetto 取证；packaging jniLibs useLegacyPackaging=true——core:workenv 伪装 lib*.so 安装期解压落盘才可 exec，条款 ops.md §1.5）
│   ├── lint-baseline.xml           · Lint 存量基线（P1-3：13 条冻结；app 配 warningsAsErrors，只拦新增）
│   ├── proguard-rules.pro          · 混淆规则文件（release 走 baseline 构建型不混淆不压缩，规则按需补充，被 :app 的 proguardFiles 消费）；现存 = coil-gif 整包 keep（`-keep class coil3.gif.**`——动态图解码器靠显式注册，R8 会按分支求值把整包裁掉，裁后动态 WebP/GIF 只显示首帧＝只有出包才坏）+ **Rhino 整包 keep**（`-keep class org.mozilla.javascript.**`——解释器/Codegen 经 Kit.classOrNull 字符串反射按需加载，R8 树摇不可见即被裁，裁后装插件即 NPE 崩〔2026-11-09 真机定罪〕；伴 `-dontwarn java.beans.**` / `-dontwarn jdk.dynalink.**` 消桌面 JVM 缺席类告警）
│   ├── src/debug/                  · Debug 变体源集（只进 debug 构建，release 不合并）
│       └── AndroidManifest.xml     · Debug 专属清单（2026-11-13 新建）：KernelDebugReceiver 注册自主清单迁此——release 面不再导出该组件（比「注册了再静默 return」更净，ExportedReceiver lint 债就地清偿不扩基线）；exported=true 是 `adb shell am broadcast` 的前提（shell 非 app 自身进程，非导出收不到）；debug 构建不外发 ⇒ tools:ignore=ExportedReceiver 点名静默
│   ├── src/main/                   · 主源集（代码 + 资源）
│       ├── AndroidManifest.xml       · App 主清单（Application/Activity/权限/启动图标；`android:allowBackup="false"`——预览期关闭系统 Auto Backup，手动导出见数据管理页；深链 intent-filter = VIEW+BROWSABLE + scheme minechat host chat（通知点击入口走 onNewIntent）；launchMode 刻意保持默认 standard，通知侧自带 FLAG_ACTIVITY_NEW_TASK|SINGLE_TOP|CLEAR_TOP）；**2026-11-13：KernelDebugReceiver 注册迁 src/debug/AndroidManifest.xml（release 不再注册）+ QUERY_ALL_PACKAGES 挂 tools:ignore=QueryAllPackagesPermission（launch_app 包可见性预览期取舍，「上架前换 <queries>」待办不变）**
│       ├── baseline-prof.txt         · 随包 Baseline Profile（种子版，手写通配规则 HSP：应用壳/聊天首帧/启动数据链/设计系统/vendored markdown/jsoup 解析子集/koin+room+datastore；AGP expandArtProfileWildcards 按真实类展开、R8 依 mapping 重写，混淆无忧；真机生成产物与本文件取并集）
│       ├── java/com/mine/minechat/    · 根包（包名 com.mine.minechat）
│           ├── MineChatApp.kt         · Application 入口：CrashGuard → MineLog 汇点 → debug 装 StrictMode（FLAG_DEBUGGABLE 门控，release 零开销）→ 恢复对账（APPLYING/ROLLBACK_READY 同步且先于 Room；其余丢 IO）→ startKoin（先于 Coil）→ Coil setSafe + 抓包闸同步 + 附件回收 + onTrimMemory 转发 + mine.log 汇点（**v2：app_hidden 发射点已随事件退役——Activity 计数回调整体删除**）
│           ├── MainActivity.kt        · 唯一 Activity（启动入口）：installSplashScreen() 静态启动屏交接 → 检出崩溃标记直接承载崩溃兜底调试页；否则收集 themeSettings 定明暗/主题/动态颜色（同步镜像快照，首帧即真主题零闪变）+ **根层引擎 provide（rememberSurfaceEngine(玻璃关)——全树渲染派发底座，聊天页自带玻璃闸引擎覆盖）** + **AppSnackbarRoot 包住全部页面**（提示条全局唯一宿主，2026-10-26）+ 挂导航 + TTFD 信号 reportFullyDrawn（LaunchedEffect(Unit)+withFrameNanos 首内容帧后一次性上报，供 macrobenchmark/Baseline Profile 消费）；深链：handleDeepLink（校验 scheme/host）onCreate 于 setContent 前调一次 + onNewIntent 同路，deepLinkSessionId 一次性值传 AppNavHost（消费后置 null）
│           ├── debug/                · **内核 Debug 广播（P7+P6，2026-11-02）**
│           │   └── KernelDebugReceiver.kt · ADB 直接调内核全部接口（不经 UI）：8 个 action（LIST_ASSISTANTS/LIST_SESSIONS/GET_TIMELINE/CREATE_SESSION/SEND_MESSAGE/CANCEL/STATUS/RUNS/DELETE_SESSION/SET_GOAL；SET_TEMPERATURE 已随采样归模型级退役 #70 D11）；自动启动事件流收集器（logcat -s KernelDebug 实时看 THINK/TEXT/TOOL 流式 + **P8：MODEL 换模步点**）；FLAG_DEBUGGABLE 判定（release 静默 return）；**不用 goAsync()（真机上阻塞后续广播，改 scope.launch）**；SEND_MESSAGE 标 source=EXTERNAL（2026-11-04：外部调用不再默认记成用户输入）；**注册在 src/debug/AndroidManifest.xml（2026-11-13 迁出主清单，release 不注册；类内 FLAG_DEBUGGABLE 判定保留作双保险）**
│           ├── appfunctions/         · **P7 Phase D 跨 app 暴露（2026-11-02）**
│           │   └── BaseMineChatKernelService.kt · AppFunctionServiceEntryPoint（appfunctions 1.0.0-beta01 + KSP 编译器生成 MineChatKernelService）：3 个 AppFunction——create_chat_session(assistantId)→sessionId / send_message(sessionId, text)→runId（source=EXTERNAL，2026-11-04：外部调用不再默认记成用户输入）/ cancel_generation(sessionId)→Boolean；经 Koin 取内核（ChatModule 注册 kernel 单例）；manifest 注册 BIND_APP_FUNCTION_SERVICE + app_metadata.xml agent 发现描述
│           ├── di/                    · 装配层（Koin 依赖注入）
│           │   └── AppModules.kt · Koin 装配汇聚（app = DI 装配层）：**AgentKernel 单例（#81 T9.4 D2 装配上移 app：standalone 创建 = Main.immediate 调度器〔守 LruMap 主线程契约〕+ FileKernelStore(session-log) + 启动 recover()——解析链不穿 feature:chat；executor/会话生命周期接线在主宿主 wireKernelFacade，外部面经 KernelUiWiring.ensureWired() 取已接线内核）** + ToolCatalog 本地工具清单（12 组 + **SearchToolsTool〔#67 揭示通道，catalog 走 Lazy 破装配自引用〕**；AgentToolDeps 含 **forks = SessionForkRepository〔fork_parent 真 fork 拷贝口，2026-11-09〕**；memoryTools(sessions, memoryRepo) 装配签名 + **skillTools(get())〔#72 M6：skill_list 编目 + skill 全文回传〕** + **googleTools(androidContext(), bases)〔#83：谷歌四件，排在萌百后 = 本地工具页搜索分区「谷歌搜索」行位；bases 与 read_image 同款〕** + **mobileTools(get(), get(), get(), cacheDir/mobile_screenshot)〔mobile M1+M2+M3：二十件汇入——无障碍 + 视觉（截图回传模型）+ ADB（手势回退/adb_shell ASK 审批）〕**）+ **PluginManager 单例（filesDir/plugins + devEnvsRoot=filesDir/workenv/envs〔「从工作环境安装」生成区扫描面〕；插件工具面经 ToolCatalog 的 pluginTools 源并入，D2 不另起系统）** + **SkillRepository 单例（SkillRepositoryImpl(filesDir/skills)——全局技能资产文件系统即真相，#72 M6）** + 全模块 includes（+ skillFeatureModule + **mobileModule〔mobile M1：MobileBridge + MobileStatusRepository 绑定〕**）+ BootstrapService
│           ├── navigation/            · 导航图 + 转场（路由定义已下沉各 feature/navigation）
│           │   ├── SelectionRepair.kt · 选中助手自愈：ChatSelection.currentAssistantId 悬空（清库/助手重建）⇒ 一切 effectiveConfig 派生面全 null，本效应观察助手清单并把选中重指到第一个（2026-10-26 工具页空白的根因）
│           │   ├── AppNavHost.kt · nav3 导航宿主：backStack + entryProvider 聚合（chat/子代理/会话配置整页/会话记忆/assistant/settings/tools/mcp/memory/home/userprofile/深链）；聊天与子代理页接线整页路由回调（SessionConfigRoute/SessionMemoryRoute/ProviderRoute），工具内容 slot 注入 SessionConfigScreen；configFallback = 配置子页首帧兜底快照（配置盒点击瞬间随回调写值，push 前先写）；**slots = DetailSnapshotSlots 详情页首帧兜底快照槽（2026-11-10 全局铺开，见该文件）——settingsEntries/assistantEntries/tavernEntries 三装配同收**；转场空窗手势拦截 = `PredictiveBackHandler(enabled = morphActive)` 等手势流结束再 pop（**必须 `lastOrNull()` 不能 `last()`**：空流时 last 抛 NoSuchElementException 且逃出 CancellationException 捕获 → 主线程 FATAL，2026-11-12 真机切后台回前台复现）
│           │   ├── AppNavDisplay.kt · NavDisplay 本体（转场 spec + entryDecorators + entryProvider 组装），internal；从 AppNavHost 拆出（守单 .kt 300 行硬门）
│           │   ├── TextEditorRoute.kt · **通用文本编辑路由**（输入框放大 → 全屏编辑器）：只带可序列化 `sessionId`，真实 `EditorSource` 住 `EditorSessionRegistry`
│           │   ├── EditorRouteFactory.kt · 跳转入口 `EditorSessionRegistry.editorRouteFor()`：注册源 + 返路由 key，把「生成 id + register」收在一处防漏步
│           │   ├── EditorSessionNavDecorator.kt · **编辑会话清理装饰器**：用 `NavEntryDecorator.onPop` —— 触发条件 = 已离 Composition **且** 已不在 backStack（宿主被遮挡不清，真正 Pop 才清）；编辑器 Entry → `remove(sessionId)`，宿主 Entry → `removeByHost`
│           │   ├── SessionToolsSlot.kt · 会话级工具内容 slot（会话配置整页·工具目标；#67 终版：只剩本地工具单页——MCP 分支已删）；VM 在页外创建缓存，内容 lambda 下传
│           │   ├── NavContentKeys.kt · chat↔home 转场键定义与载体分流（2026-10-23 自 AppNavHost 拆出守 300 硬门）：ChatContentKey/HomeContentKey = 空壳 NavEntry 借库自己的 contentKey 缺省表达式（公式再改自动跟走，2026-10-14 事故防复发）+ homePopTo 判定（命中 HomePop 镜像载体否则 Pop + 哨兵日志）
│           │   ├── DetailSnapshotSlots.kt · **详情页首帧兜底快照槽**（app 壳唯一持有，2026-11-10 全局铺开）：memoryFile/provider/model/worldBook/worldBookEntry/preset/presetEntry/regexScript/voiceProfile/flow/assistant/mcpServer/knowledgeBase/networkLog/workEnv/automationTask 十六槽——各列表点击「先写值再 push」、对应 entry 读值送屏，转场首帧即终态（根治「异步 load → 首帧空壳 → 数据帧裸弹」双拍，对齐工具页 2026-11-06 手法）；进程恢复槽空 = 回落旧异步路径
│           │   ├── ProviderNavEntries.kt · 提供商家族 entry 装配（列表 → 详情 → 模型编辑；自 SettingsNavEntries 拆出守 300 硬门，2026-11-10）：onProviderClick/onModelClick 带整对象、先写槽再 push，entry 读槽送 fallback（首帧即终态）
│           │   ├── ToolsNavEntries.kt · 工具家族 entry 装配（mobile M1 自 SettingsNavEntries 拆出守 300 硬门，同 preference/skill delegate 手法）：toolsEntries(backStack, slots) = 工具集合/插件详情/本地工具/组详情（**onSettingsClick 按 groupId 分流：Hanime1 → Cookie 配置；Mobile use → 无障碍状态**）/MobileSettings（**M2：MediaProjection 授权 launcher 住本 entry——rememberLauncherForActivityResult + MobileCaptureController.start，feature 侧只收 onEnableCaptureClick 回调**）/HanimeSettings/MCP×2
│           │   ├── HomeZoom.kt        · **Container Transform 同款**（2026-10-23 拍板，参照 AOSP TransitionAnimator/MDC MaterialContainerTransform，库拉于 D:\Mine）：pageVisibility（nav3 子转场，预测返回 seek 跟手）→ homeVisibility(zoomPair) + chatVisibility（时长反向）；**HomeZoomPane = morph 形状层**（bounds 自胶囊矩形〔含全圆角〕逐帧 lerp 至全屏、圆角归零——点的胶囊即动画第一帧；视窗式 clipPath 内容 + 形状内铺 surfaceContainerLow 底；Path 成员 rewind 复用）+ **ChatZoomPane = 交叉淡化旧侧**（跌破 0.4 全透明，纯 alpha RenderThread）+ TransitionInputBlocker；⚠ zoomPair 只能外部入参（nav3 拿不到转场目标态）
│           │   ├── NavForegroundDecorator.kt · 栈顶门控 entry decorator（手势被吞根治层，2026-10-16）：逐 entry（含转场期间的旧页）provide LocalNavForeground（本页 key == 回退栈顶）；判定读 entries 发生在组合内 → 栈一变同帧重组、门控即时切换；实现模式对齐 nav3 官方 BackStackAwareLifecycleNavEntryDecorator（那件降 lifecycle，本件只发信号不动 lifecycle，影响面收窄到返回手势）
│           │   ├── NavTransitions.kt  · 页面切换转场（Fade/Push/Pop + HomePush(240)/HomePop(200)，Navigation 3 全局共用）：HomePush/HomePop = chat↔home 专项零视觉时长载体——scaleIn/scaleOut 目标恒 1f（零像素变化，只为撑满转场时钟：nav3 不设 KeepUntilTransitionsFinished，载体为 0 会把出场页立刻拆掉、缩放中断；载体时长＝两页 tween 时长 ⇒ 进度与 fraction 同轴）
│           │   ├── AutomationNavEntries.kt · 按会话 ID 装配自动化列表与新建入口，继承详情可进入来源配置。
│           │   ├── SettingsNavEntries.kt · EntryProviderScope<NavKey> 扩展：设置家族 entry 装配 + HomeSettingsSlot——设置主页不是 entry（是 home 页签），内容经 slot 注入 home 容器；slot 刻意只收 pushSubPage 单入参不收 backStack：子页推栈属非缩放对，收成单入参则缩放对闸门只写一次（2026-10-19 ③起另收 bottomOverlayInset: Dp——悬浮栏总高穿给设置页签垫滚动末端内衬）；其余装配 = 个性化枢纽与**五**子页走 delegate preferenceEntries(backStack)（偏好域 2026-10-24 拆 SettingsPreferenceNavEntries.kt 守 300 行硬门：外观/聊天/**布局**/通用/调试 + 主题/字体配置与创建×4） + **工具家族×8 走 delegate toolsEntries(backStack, slots)（mobile M1 拆 ToolsNavEntries.kt 守 300 行硬门：工具集合/插件/本地工具/组详情/组设置×2/MCP×2）** + 知识库×2 + **技能三页走 delegate skillEntries(backStack)（skill M6：列表/详情/文件编辑拆 SkillNavEntries.kt 守 300 硬门，入口在知识库与记忆之间）** + 记忆×2（总览/文件编辑，2026-10-19 M1） + 工作环境×4（列表/详情/容器列表/容器信息页，M3） + 数据详情×2 + 数据管理×1 + 全局配置×1 + 语音×1 + 提供商×2 + 抓包×3（列表 + 详情子页）/ 日志×1 + **自动化三页走 delegate automationEntries(backStack)（2026-11-09 拆 AutomationNavEntries.kt 守 300 行硬门）**
│   │   ├── PromptInjectionScreen.kt · **提示注入**页（app 壳）：`SettingsTabsPage` 底部药丸三段 = 预设（默认第一）/ 世界书 / 正则表达式；内容体复用 PresetBody / WorldBookBody / RegexGroupBody（**住 app 是因为三页分属三个 feature，禁止 feature 互依赖**）
│   │   ├── PromptInjectionRoute.kt · 提示注入路由（app 壳内定义 NavKey）
│           │   ├── SettingsPreferenceNavEntries.kt · 偏好域 entry 装配（2026-10-24 自 SettingsNavEntries 拆出守 300 行硬门）：preferenceEntries(backStack) = 偏好首页 + 五子页（外观/聊天/**布局**/通用/调试）+ 主题配置与创建×2 + 字体配置与创建×2
│           │   ├── SkillNavEntries.kt · 技能家族 entry 装配（skill M6 自 SettingsNavEntries 拆出守 300 硬门，同 preference/automation delegate 手法）：skillEntries(backStack) = 列表 → 详情（skillName）→ 文件编辑（skillName+relPath）三页
│           │   ├── AppSnackbarRoot.kt · 提示条根层宿主（2026-10-26 全局单宿主化）：MainActivity.setContent 里包住全部页面（正常导航与崩溃兜底页同层共用），内部 provide **唯一一份** `AppSnackbarState`（`LocalAppSnackbarState`）+ 在内容之后挂**唯一** `AppSnackbarHost`（`Top` 放置、`safeDrawing(Top + Horizontal)` inset 自适应、参照系 = Activity 根盒顶边 = 整个窗口，换页不重挂）；页面照旧 `rememberAppSnackbarState().show(...)`；独立窗口层（ModalBottomSheet/Dialog）例外仍在层内自挂本地态 + Bottom 宿主
│           │   └── TavernNavEntries.kt · EntryProviderScope<NavKey> 扩展：全局酒馆三件套 9 条 entry 装配（预设×3 / 世界书×3（列表纯全局；助手级单内置书直达详情见 AssistantNavEntries）/ 正则×3；正则全局入口 = RegexGroupRoute 组列表 → 点组进 RegexRoute(groupId)，助手级/预设级 ownerAssistantId/presetId 复用同套脚本 entry）
│           └── infra/                 · 应用级基础设施（启动引导 + 崩溃守护）
│               ├── BootstrapService.kt · 首启播种内置服务商/助手/**五枚内置预设（默认 / ZCode / 插件开发 / 记忆沉淀 / 全局记忆沉淀——后两枚 2026-11-09 派发统一：沉淀纪律住可编辑预设 MemoryPresets；DSH 预设 2026-11-14 用户令删除）**到 Room（幂等；播种并行旁路不阻塞；每枚 = 缺失补种 + 名称纠偏 + 形状自愈〔marker 出 STRUCTURAL_MARKERS = 旧形状整形为新工厂形状〕；**插件开发预设另有过期形状自愈（2026-11-09 插件收窄纯工具源：旧形状带 pluginPages 条目 = 过期规范会继续教模型写已退役 UI DSL，整形为新工厂形状——该预设 = 产品规范文档非用户个人内容）**；**gen-ui 条目自愈（2026-11-12 A2UI 迁入）：存量默认预设缺 genUi 条目 → 追加 DefaultPresetFactory.genUiEntry（默认关；用户已有不回写——与「被误删自愈」同律）**；内置预设 = BUILTIN_PRESET_IDS 行，内容源 DefaultPresetFactory.createMinimal / DevPresets.createZcode / createPluginDev / MemoryPresets.createConversation / createGlobal 换 id 入库，**每次启动都查**——被误删自愈，默认预设是单组装路线兜底的结构前提）+ 权威纠偏：DataStore 四读并行 → syncStartupMirror 回填 SP 镜像 → 解析助手（权威键非空**且未悬空**才回灌；空或指向已删助手 = 兜底选首助手并持久化；⚠ 取首个/查播种判空一律 assistantsNow 直查——Flow 快照在 upsert 后仍是写前旧值，读它 = 兜底静默跳过，2026-10-15 真机定罪）→ 会话校验（存在+归属+开关开：有效 restoreSession、失效 revokePrimedSession 只撤预填）——首帧由 ChatSelection 读镜像预填、本服务随后纠偏；⚠ 顺序铁律：会话归属校验必须在助手解析之后（先校验会误判归属不符吞掉恢复）；任何分支不建空会话；+ **沉淀任务播种（2026-11-10 收口：CHILD 形态 × 记忆配方〔预设钉 builtin_memory + 工具只开记忆组，配方归数据〕× GLOBAL 范围 × Rounds(6)；只补「行不存在」，用户改过的执行类型/触发器/三件套启动不回写）+ 引擎启动链（registerRunner → TimeTriggerEngine.start → **evaluateRoundsColdStart Rounds 冷启补评**〔v2 替代旧 app_started 启动补漏：攒够 N 轮没跑的启动即补〕）**+ **子代理孤儿扫除（v36 行随消息存亡：进程死留下的悬锚行开机旁路清一次，失败仅 MineLog.w）**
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
│   ├── src/test/java/com/mine/minechat/
│   │   ├── navigation/            · 提示注入页布局测试（PromptInjectionLayoutFakes + ScreenLayoutTest，既有补登）
│   │   └── di/                    · **Koin 门禁双闸（2026-11-08）**：KoinGraphVerifyTest（伞模块 verify——伞内清单须与 startKoin 的 modules 完全同源；缺绑定/反射参数无定义静态拦截；extraTypes 白名单 = lambda 现算类型）+ KoinReflectionInjectionGateTest（viewModelOf/singleOf/factoryOf 目标构造带图外默认参拦截——Koin 运行期注入器不认 Kotlin 默认值而 verify 对 optional 放行，本门补该假阴性；实弹验证 = 拿 11-08 CoroutineDispatcher 崩溃靶子回退必红）
│   └── src/release/generated/baselineProfiles/ · 真机采集 Baseline Profile（RMX3823/Android 16/API 36，伞任务 :app:generateReleaseBaselineProfile；HRF 29,408 行 3.25MB，旅程 = 冷启动首帧 + 消息列表上滑×2/下滑回尾，includeInStartupProfile=true 故两文件同量；AGP 自动并入 release 的 art profile 合并链、与 src/main 手写种子取并集，再采集 = 重跑任务覆盖更新；装机闸教训 = ddmlib 会话安装可能撞 ColorOS USB 安装确认，先手动 adb install 一次即通）
│       ├── baseline-prof.txt         · 全量 profile（HSPL/SPL 方法清单：启动 + 滚动热路径）
│       └── startup-prof.txt          · 启动子集 profile（startup dex 布局优化专用）
│
├── feature/                        · ② 功能模块层（19 页面各一 android-library，仅依赖 core:model + core:domain + core:designsystem；chat 另依赖 core:renderengine 渲染引擎 + core:highlight 语法高亮引擎）
│   ├── chat/                       · 聊天核心（namespace com.mine.minechat.feature.chat）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（依赖 core:model/domain/designsystem/renderengine/highlight；显式 androidx.core.ktx；buildConfig=true——高频日志埋点经 BuildConfig.DEBUG 加闸，release 由 R8 移除；androidTest 基建 testInstrumentationRunner + junit 三件套；testImplementation junit5 + coroutines-test〔虚拟时钟，协调器测试专用，零 APK 影响〕；implementation androidx.webkit〔A 壳 WebViewAssetLoader + WebMessageListener〕+ coil-svg〔A 类快照矢量解码 D12，T6〕；testOptions.unitTests.isReturnDefaultValues=true〔2026-10-18 r2：JVM 单测踏进 groupMessageParts 的 debug 日志路径，桩返回默认值而非抛 not mocked——只影响单测进程〕）
│   │   ├── AndroidManifest.xml     · 模块清单：POST_NOTIFICATIONS（API 33+ 运行时权限）+ WRITE_EXTERNAL_STORAGE maxSdkVersion=28（**富内容 FileProvider 归 app 主清单单一实例**——同类名双声明合并期冲突，T8b 实证修）+ **enableOnBackInvokedCallback=true（2026-10-23：predictive back 系统总开关——不开则手势返回恒走传统模式，nav3 的 seek/跟手链路整体不生效）**
│   │   ├── NOTICE.md               · 外来源码与二进制溯源登记：**富内容本地资产台账**（2026-10-12 P0：tailwind-3.4.16.js / js-yaml-4.1.0.min.js / font-awesome-4.7.0.min.css / fontawesome-webfont.woff2 的来源 URL·许可证·sha256 全串·验证记录；FA 字体 SIL OFL 1.1 知情项；Google Fonts 刻意不本地化理由；Tailwind 版本钉死 + 换代须同步 VENDOR_VERSION）
│   │   ├── src/main/
│   │       ├── java/com/mine/minechat/feature/chat/
│   │       │   ├── ChatUiState.kt   · 聊天状态：messages（驻留窗口）+ versions + generating + draft + 顶部标题栏（sessionTitle）+ hasOlder/loadingOlder/sessionLoading（分页与骨架屏判据）+ awaitingFirstToken/awaitingRound（**#64 P6 起从内核 KernelLive 派生**——派生式住 ChatUiStateProjection）+ flowNode（内核事实）+ retrying（内核 KernelLive.retry：重试次数上限与人话原因——转圈旁「正在重试 n/m · 原因」文案原料）+ pendingSteers（插话领取前的临时气泡预览）
│   │       │   ├── ChatUiStateProjection.kt · **#64 P6：UI 状态投影（宿主 uiState 的唯一派生实现）**：三个真相源各管一段——基底 `_uiState`（UI 事实）/ 表现在飞 `_live`（内容+气泡身份，生命周期 = UI 发送意图，早于内核 submit）/ 内核 `observe`+`liveFor`（generating + KernelLive 回合相位 + flowNode）；**P8 起相位派生：`awaitingFirstToken = 表现在飞在 && phase ∈ {null, ASSEMBLING, AWAITING_FIRST}`（提交前压缩窗也算等——门卫与投影的边界知情项写在此）、`awaitingRound = phase == AWAITING_ROUND`——从 TurnPhase 派生不双轨，两布尔旗已退役**；**retrying = KernelLive.retry 直投**（重试是内核事实，UI 不另记；内核离开 AWAITING_FIRST 即清）；**2026-11-13 增第四源 `observed: ObservedTurnLive?`（子代理页外派轮观察面）**：generating = 自家内核 RUNNING ∪ 观察面内核 RUNNING（同会话），kernelLive = 自家优先、观察面兜底，current = writer 在飞气泡优先、观察面合成气泡兜底——本页自建的轮走原路径，父代理派发的轮走观察面，两路同构进同一份投影；主聊天宿主不传（null ⇒ 行为与改动前逐字一致）
│   │       │   ├── ChatViewModel.kt · 聊天页门面（薄壳）：按 nav entry 创建随页面销毁，只转发不起协程不持生成态——构造器 internal 收 ChatGenerationHost（进程级单例），转发 uiState/errorEvents/noticeEvents/sessionScrolls + notifier（只维护在屏态）+ 16 个入口（发送/重生成/滑版本/删/编辑/loadOlder/思考档/压缩/会话选建新/取消等）；生成态与编排全在宿主 ⇒ 换页不断生成、VM 重建读同一 StateFlow 气泡不丢；**onA2uiAction（M2）：A2UI 卡片按钮回传 → programmaticTurns.submit(EXTERNAL)（生成中内核排队；空会话静默返回）**
│   │       │   ├── ChatWiring.kt    · 进程级接线懒启动口（定时唤醒/事件喂回三件套改由首个聊天页触发；此前 `createdAtStart` 会把 ChatGenerationHost 整张图拉进 startKoin 主线程，冷启动白付——P1-1 StrictMode 实测）
│   │       │   ├── ChatGenerationHost.kt · 聊天生成宿主（**生命周期随进程**）：writer/launcher/notifier/compressor/savedRolls/markdownPreheat/greetings/runner 懒装配（六件套 + mcpServerRepo〔#67 池子解析〕+ automationEvents〔**v2：唯一在用事件 = turn_finished（生成落库发——Rounds 轮次信号；session_left 已退役）**〕必须 Lazy——冷启动首帧不拉工具目录）；**2026-11-13 增可选 `observedTurn: ObservedTurnLive?`（子代理页专用，由 ChatScopedHostFactory 建好注入）**：只进 uiState 投影（内容/相位/运行态第四源），其余状态不碰；主聊天宿主不传（null ⇒ 零行为变化）；⚠ 本文件已顶 299/300 行硬门，故实例化留在工厂
│   │       │   ├── ChatGenerationHostActions.kt · 宿主动作面（internal 同包 extension，2026-11-01 自宿主拆出守硬门）：发送 / 插话 / 排队 / 重生成 / 编辑删除 / 压缩参数 / 选模型 / 切会话 / 停止等 19 个「转发一行」入口 + **redirectSteer（插话送达：本轮收口后作为新用户消息发出；正显示→完整发送链路，不在屏→只落用户行+reload，2026-11-02）**；**wireKernelFacade（#65 M1）：turnExecutor + directExecutor 双口接线——directExecutor 按会话 runMode 分派 FLOW→FlowTurnService（lazy 构造，flowRepo 经 GlobalContext 取守 host 300 硬门）/ FREE→programmaticTurns**；**deleteSessionFn 统一走 SessionDeletion.deleteAwait（2026-11-03 内核删除口并入单一策略，不再直连 sessionRepo.delete 漏清会话级附属；GlobalContext 惰性取同 headless 先例）**；依赖面经 internal 暴露（sender/regenerator/ops/compressor/selection/runner），不重新暴露构造；**2026-11-13：onCancelGenerate 增 `observedTurn?.cancel()`（外派轮跑在观察面内核上，本内核无可停 ⇒ 页面「停止」才不是死键）+ 新增 reloadDisplayed（子代理页进场补读时间线——宿主是进程级缓存，外派轮落库后重进仍是旧快照）**
│   │       │   ├── ChatSteerController.kt · 待发输入控制（internal，2026-11-04 双档化）：生成中发送=排队（`nextTurn`，整轮收口后由内核驱动器续跑消费）/ 升级立即（`nextStep`，下个步边界生效）/ 修改（撤下队列+原文回填输入框，parts 缺失由 PromptMessage 重建）/ 删除；不再有临时气泡与撤销状态机（待发状态一律以队列快照为准）；**queueNextTurn(text, attachments) 显式 parts 重载（2026-11-07）：重投递被门卫拦下时无损回排这条而非空草稿，不动草稿**；**2026-11-13 单队列改造：全部操作直连内核会话 inbox（宿主注入 `turnKernel.inboxFor`）——不经在飞循环的 attach/detach 登记窗口，任何时刻可入可撤（AgentFeedHub 退役）**
│   │       │   ├── composer/QueueCard.kt · 待发送条目栏（internal，输入框上方，与 TodoCard 同槽同视觉语言）：立即档在前标「已就绪」、排队档在后；每条 ↑ 立即插话 / ✎ 修改 / ✕ 删除；空态不占位；待发项不进 Chat（对齐 DSH：进 Chat 的是插话，排队只活在输入区）；表面 = 输入框同槽 composer（玻璃开=毛玻璃+发丝描边 / 关=颗粒+发丝描边，配置经 LocalComposerGlass）
│   │       │   ├── ChatGenerationLauncher.kt · 生成协程生命周期半（internal）：jobs Job 表（键=令牌，跨会话并发）+ **launch(P7 收官版：收「请求构建器」`suspend () -> TurnRequest?`——构建器做提交前准备(⑤-⑩)、null=中途失效不提交、异常=onFailure 回音；构建完 kernel.submit 数据)** + 终局幂等摘在飞态 + Main.immediate 补收尾 + **cancelCurrent（只取消当前显示会话；2026-11-11 修「插话后按停止零反应」：内核作业改按会话 cancelSession——插话段切换后 live 换新 replyId，旧 token 查 runs/jobs 必落空；提交前窗口仍按原 token 掐构建协程；**2026-11-14 C1：改调 cancelSessionAndHold——用户停止 = 打断当前轮 + 挂起待发队列自动续跑（ZCode held 语义），排队项留档等用户下一次发送显式继续**）**+ **cancelForSession（删会话用：按会话取全部令牌 cancel 并返回 Job 供 join）**；**2026-11-13 单队列改造：launchPendingDelivery/onRedirect 整体退役——待发输入由内核驱动器收口即续跑消费（KernelTurnRouting），不再经宿主「取件→重发→重新领号」（双队列交接竞态病灶）**；runFor 已退役（错误兜底随唯一执行体 ChatTurnExecutor 收口）
│   │       │   ├── TurnKernelFactory.kt · 内核装配工厂（P7 收官；**T9.4 起唯一消费方 = ChatScopedHostFactory——作用域宿主自建独立内核实例**）：`createTurnKernel(scope, filesDir)` = `AgentKernel` + `FileKernelStore(session-log/scoped)` + 启动 `recover()`（不阻塞返回）；主内核装配已上移 app AppModules；**2026-11-14 D1：store 目录改 `session-log/scoped`——作用域内核与 app 单例内核不再同写一个 runs.jsonl（两实例各持 records 各自 rewriteRuns 互擦行 = 排队任务重启后凭空消失；事件日志 s<id>.jsonl 仍同根互不相扰）**
│   │       │   ├── ChatLiveGeneration.kt · 在飞生成**表现层注册项** + 叠加（internal 纯函数，JVM 可测；#64 P6 后只剩表现职责）：LiveGeneration（replyId/sessionId/replacedId/swipeGroupId/parts〔事件累积+#10 合并窗〕/assistantId/**modelId〔2026-11-14：本轮实际模型库主键，登记时写一次；消息头按条显模型图标靠它，中途切模型不回溯〕**/**usage+stats〔流式期实时统计 2026-11-11：req 数/token 估算/活体耗时，首个请求发出即有；null = 统计未到占位撑着〕**——**轮相位三旗〔awaitingFirstToken/awaitingRound/flowNode〕已上提内核 KernelLive**，本类不再是状态真相源）+ withLive 幂等叠加三分支（含 replyId 替该条/replacedId 原位替/否则追加；**空占位**——新轮从 register 起叠加空 parts 占位、首 delta 原地长出〔§3.9 首现语义〕；重生成等待期豁免；**modelId 随气泡叠加**——否则流式期先回落当前模型、落库瞬间跳变；usage/stats 随气泡叠加）+ liveFor/isGeneratingFor 按会话判；**门卫边界知情项**：isGenerating 守 UI 发送意图（③ 登记→submit 间最长 60s 压缩窗，内核尚不知情），与 kernel.observe 的 run 真相是两段生命周期
│   │       │   ├── ChatTimelineWriter.kt · 在飞**表现层**注册表唯一写者 + 落库收尾（internal；#64 P6 起不再记状态账；**T9.3 实现 core:domain TurnPresenter 端口**——core 管道经接口够到本类，register 端口形态三参展开 LiveGeneration）：register/attachSession/updateParts + **updateLiveStats（2026-11-11 流式期实时统计——与 parts 共用 StreamFrameCoalescer 合并窗双槽）**/remove（幂等，clear 防幽灵补写）——**markFirstToken/markRoundAwaiting/updateFlowNode 已删（轮相位上提内核，ChatAgentPorts 经 listener 报 KernelLive）**；persist 两入口收尾三步序即契约（带 stats 任务级统计 + lastUsage 末轮真实 usage）：①落库→→②reload(sessionId)→③摘在飞态（②先于③防空洞帧）；onPersisted = 完成通知唯一判据；scheduleFlush 宿主注入；**deletedSessions 墓碑（markDeleted/isDeleted 落库统一门卫）+ liveTokensFor 供删除按会话取消 + live(token)（令牌维度在飞态：插话送达要在摘除前取本轮所属会话）**
│   │       │   ├── StreamFrameCoalescer.kt · 流式增量落屏合并窗口（internal）：**双槽帧（2026-11-11）**——窗口内同 key 多次 delta 只留最后一份 parts、实时统计（usage/stats）各写各的槽共一个窗口（统计跳动与内容渲染同节奏，不多付一次重组）、到期尾随补发一次 ⇒ 下游链（withLive 叠加/气泡重组/换肤变换/Markdown 重解析）每帧至多一遍；**补发后帧留在 pending**（只来统计没来内容的窗口带最后已知 parts 落屏——摘掉会让统计帧清空内容槽把气泡闪没）；parts 是全量快照，合并只改「何时写」不改「写什么」，不丢字；⚠ 只在主线程用（HashMap 不加锁）；STREAM_COALESCE_MS = 16L；承重论证详版在类 KDoc
│   │       │   ├── ChatMessageOps.kt · 消息级操作（internal，宿主协作类）：onSwipeVersion/onDeleteMessage/onEditMessage/onCompressParamsChange/onModelSelect；门卫 = isGenerating 按显示会话判（他会话生成不拦本会话）、协程走宿主 scope（换页不断落库）、重载走显式 reloadCurrent()；压缩/模型写 = #47 分流写（已建会话写快照 / 新聊天态写助手出厂值）；采样写已退役（#70 D11 归模型级）；**思考写入不在此**（模型级，见 ChatModelThinkingOps）
│   │       │   ├── ChatModelThinkingOps.kt · 聊天面板思考档位写口（internal）：读 `selection.currentModelId` → 模型 → provider type，基座 = `model.thinking ?: type.defaultThinking()`；改 selectedIndex 后 `modelRepo.upsert`，等于协议默认归一 null；纯函数 `nextThinkingSelection` 供 JVM 单测；不碰会话/助手
│   │       │   ├── SessionConfigWrites.kt · 会话快照**写入尺子**（internal 顶层纯函数，JVM 可测）：`SessionConfig.withCompressParams`（两值同快照 = 原实例；否则一次 copy 同写）/ `withCompressModel`（同值原实例、空串解绑）；铁律 = 基座只能会话快照；**思考写入尺子与采样写入尺子已退役**（均归模型级）
│   │       │   ├── HeadlessTurnRunner.kt · 任意会话无头生成入口（SessionTurnService 实现，**T9.3 内核客户端薄壳**——管线本体已随迁 core:agent/orchestrate/SubagentTurnRunner）：start 只提交 TurnRequest.Subagent 数据（P7；非空闲拒收不排队）；execute 委托 core 管线；cancel = kernel.cancelSession；执行权/排队/取消/恢复归内核
│   │       │   ├── GenerationErrorText.kt · 生成异常 → 用户可读文案映射（internal fun generationErrorText，错误分类集中处）：网络族按类型映射中文可行动提示（DNS/超时看门狗/拒连/证书/IO 兜底，原始细节归抓包·日志页）、业务异常自带文案透传、无 message 回退类名、InterruptedWithPersistedPartial（core:agent/orchestrate，T9.3 随迁）解包 + 追加「已保留已生成的内容」；消费侧按 notifier.isViewing 分流：在看→底栏 Snackbar，不在看→失败通知
│   │       │   ├── SessionCache.kt · 会话驻留快照（internal data class）：messages（驻留窗口 = 自 anchorId 至链尾，非整链）+ versions（全量，切版本要认出同轮全部版本）+ anchorId（窗口首条 id；null = 铺满全链）+ paged；⚠ paged 区分两种「铺满」：false = 链一页装得下（链长过一页该开始分页），true 且锚 null = 已翻到链首（重载绝不能把窗口缩回链尾）；派生规则集中 Companion.from 与 at（一张表一个值，半缓存类型上不存在）
│   │       │   │   ├── ChatSessionManager.kt · 会话状态协作类（internal）：切会话占位 + 草稿记忆 / reload(sessionId) 显式目标（同快照；缓存无条件写、正显示才写屏）/ ensureSession 建行即快照定型（#47）/ adoptSession 首发收养 / switchSession 占位切壳（无缓存置 sessionLoading）/ 缓存 LruMap(8)、messages=驻留窗口、loadOlder 锚上移一页；chainForPrompt=AT_DEPTH 唯一收口（分页回补全链）；三装载点：换肤快照 promote + markdownPreheat.preheatWindow（首帧窗可等待；锚 = savedScrolls.dataIndexOf 解析，null = 新者先行）+ richPreheat.preheat + deletedSessions 墓碑（**v2：onSessionLeft 回调已随 session_left 事件退役——切走只存草稿**）
│   │       │   ├── SessionDeletion.kt · **删除会话唯一用例（internal，Koin single，自带进程级 scope）**：UI 只触发不拥有策略；顺序 = 墓碑登记 → 按会话 cancel 在飞生成并 join（等 NonCancellable 收尾）→ 事务删主库子树+config → 清 memory.db（会话文件/进度/沉淀历史 + GLOBAL 进度 best-effort）/ schedule JSON / todo 文件 / 换肤快照 / 通知 / **内核 run+inbox 快照（P2 `host.forgetSession`）** → 内存清场 + 当前选中回退（删中选中：切同助手最近一条有真实消息的会话，无则回新聊天）；单删/多选删共用（2026-10-31）；**deleteAwait = 挂起版（2026-11-03）：withContext(Main.immediate) 复用同一策略体，内核 AgentKernel.deleteSession 的完成语义入口，失败向上抛**
│   │       │   ├── SessionEviction.kt · 删除会话后的内存清场（internal 扩展）：登记墓碑 + 丢 cacheBySession/sessionDrafts/滚动位置；独立成文件守 ChatSessionManager 300 行硬门（2026-10-31）
│   │       │   ├── ChatHeaderWatcher.kt · 顶部标题栏订阅（internal，宿主 init 挂 watch，只依赖 _uiState/selection/sessionRepo）：combine 当前会话行流（selectedSessionId flatMapLatest SessionRepository.observeById——重命名只改会话行不碰 selection 流，标题随行热更新）× currentModelId × currentAssistantId（**第三参仅当触发器**：新聊天态切助手靠它兜底重建虚拟开场白）→ 刷 sessionTitle（**只这一行**，副标题撤除，2026-11-01）；顺带把会话级 model_id 同步进选中态；标题由流携来不二次读库；同源附带动作（新聊天态开场白重建）经 onChange 回调挂入
│   │       │   ├── ChatRegenerator.kt · 重生成消息协作类（internal）：按角色分派——assistant = 同组流式追加新版本 / user = 截断其下子树重发首条；虚拟开场白拦截；目标会话/助手在点击瞬间同步快照；**P7 收官：只交 `TurnRequest.Regenerate` 数据**（构建器做前置校验+分页回补前缀，null=目标失效不提交；「原位替换 vs 删下游重答」由执行体按目标行角色分派，resetAfter/reload/touch/AgentSessionContext/persist 回调全在执行体侧）；在飞态注册（replacedId 原位替换）仍是 UI 侧前置；**2026-11-13：门卫改宿主 `isSessionBusy` 单一判据（内核态 ∪ 表现在飞）**
│   │       │   ├── ChatSendCoordinator.kt · 点发送动作链（internal）：**门卫 = 宿主 `isSessionBusy` 单一判据（2026-11-13：内核态 ∪ 表现在飞令牌——旧判据只看 _live，插话段切换摘/登记令牌的瞬窗假阴性会双发造兄弟行）** + 无助手同步门卫 →点击瞬间快照助手与历史→登记在飞（先于任何 suspend）→乐观上屏→构建器内校验助手未变且仍存在（失效撤回乐观气泡+恢复草稿附件+Snackbar）→建/收养会话→发送前压缩（排落库前；真压过 appendUser 后补 reload）→NonCancellable 落库用户消息→选中会话→**⑦ 只交 `TurnRequest.Send` 数据**（replyId/persistedUserId/promptHistory/assistantId 全是提交前事实；P7 收官：FREE/FLOW 分派与生成本体在内核装配的 ChatTurnExecutor，UI 不再持有执行逻辑；取消态 isActive=false ⇒ 不提交=「消息已发出、回复已停止」）；**生成中分支按 fromDraft 分流——草稿版排队自清、重投递版排那条不动草稿，被拦下无损回排；sendRedirect 已随 2026-11-13 单队列改造退役（内核驱动器收口即续跑，不经宿主重发）**；时序契约在 KDoc
│   │       │   ├── ChatCompressor.kt · 压缩聊天侧 UI 壳（判定与执行已下沉 core:agent/orchestrate/ContextBudgetImpl，T9.2）：手动/自动两档共用一份 core 决策（compressNow/forSend 只差 Trigger），本壳只映射回音——Skip 文案/失败降级提示/手动成功轻提示全在此，core 只带原因不带文案；forSend 不抛异常（失败/超时返原链发送零阻塞，仅透传取消）；compressNow 空会话/生成中当场拒；Skip 与失败只手动档出声；详版 → design/功能/自动压缩/方案.md
│   │       │   ├── ChatGreetingSeeder.kt · 开场白播种协作类（internal，懒播种两段式的 feature 侧：竞态编排 + UI 投影 + 预热）：新聊态虚拟开场白气泡（vg 稳定 id、可滑切/改/删不落库）+ 代际令牌防串台 + 等皮/预热时序（治A 双跳/治C 稳定 id/第四装载点/夜十四宏指纹等待链）；域规则半段（候选裁决/逐条独立宏解析 Default/守卫落库）= core:domain GreetingSeeder、预览态（版本文本+当前位）= GreetingPreview 值对象；铁律只在新会话创建瞬间写：切进已有会话清 pending + hasAnyMessage 空检 + 助手一致性校验三道闸
│   │       │   ├── ChatDisplayScripts.kt · 显示端正则脚本流（方案 B 收集面；**#47 快照制·零引用**：开关/引用/模式全读会话 config，经 `PromptRouteResolver.effectiveConfig`〔config 缺 = 哨兵回退助手当前值一次；助手仅回退用〕）→ flatMapLatest 三路 Room Flow（助手私有受 **cfg.regexEnabled** 门控/**预设内建仅 PRESET 且 cfg.presetId 可解析才收集**——SIMPLE 下绑定不消费、显示端同不跑，防两侧口径漂移/引用全局按 **cfg.referencedRegexScriptIds** 序跳过缺失）→脚本/开关/换绑/改模式/config 任一变化即时重发→渲染端即时换肤；只喂显示通道，prompt 管线不消费
│   │       │   ├── ChatProgrammaticTurns.kt · 程序化一轮提交入口（T1.6；**T9.3 管道本体已随迁 core:agent/orchestrate/SendTurnPipeline，本类只剩 submit**）：定时/后台作业/子代理/goal 统一入口——`submit` 只交 `TurnRequest.Send` 数据（空文本/空会话 false 未提交；受理即返回，不代表成功）；执行体经分派层落 core 管道（runSend）；appendUser 落 source=RunSource.name.lowercase()（谁叫醒的随消息落库）
│   │       │   ├── A2uiActionBus.kt · **A2UI 卡片交互总线（M2）**：进程级单例（提问卡 QuestionBus 同款拓扑——避免 onAction 回调穿五层渲染树）；A2uiCardHost 拦截器点击现场投递（tryEmit 满则丢——点击可重试不排队）→ ChatScreen 挂载点消费成程序化一轮；A2uiActionEvent(eventName/context/surfaceId/componentId) + toUserText()（action → `[a2ui-action] {"name":…,"context":…}` 用户消息文本；手写小 JSON 发射器序列化 context Any? 树）
│   │       │   ├── FlowTurnService.kt · 流程执行服务：读取绑定图、配备运行记录和节点执行器，按发送或重跑选择历史。
│   │       │   ├── FlowMainPrompt.kt · 主节点上下文装配：原始用户输入后追加一条助手汇聚历史，避免重复输入并保留后续主链上下文。
│   │       │   ├── FlowTaskLive.kt · 按任务 id 提供流式消息块快照，父流程终局清理。
│   │       │   ├── FlowNodeExecutor.kt · 节点执行适配：保持主链上下文，执行并行子任务，终节点保存回复或追加版本。
│   │       │   ├── FlowUsageTotals.kt · 按执行 id 汇总用量与耗时，累计快照覆盖写。
│   │       │   ├── KernelEventProjection.kt · **内容投影层（#10 投影层——勿与 #64 P6 里程碑撞名）**：订阅 kernel.events → PartsSnapshot/LiveStats 到达时**按内核在飞锚（KernelLive.replyId）精确对号** writer 在飞态并更新 parts（2026-11-13 修「取首条画错气泡」：多令牌并存时 A 轮产出不再画进 B 轮气泡——「插话在跑」幻觉层；锚缺席回退会话首条）+ TurnFailed → Snackbar；**NodeStarted 不在此消费（节点进度住内核 KernelLive.flowNode，UI 从 kernel.liveFor 派生）**；宿主 wireKernelFacade 挂载
│   │       │   ├── ObservedTurnLive.kt · **外派轮观察面（2026-11-13；「子代理页看不到派发轮实时流」的读侧修复）**：本页显示会话的轮可能由**另一个内核**执行（父代理 agent_run 经 HeadlessTurnRunner → app 单例内核），页面自建作用域内核只负责页内发送 ⇒ 「谁发起」≠「谁显示」。本类订阅那个内核的 events / observe / liveFor：TurnStarted 立空占位（首现 = 占位已在）+ 重读时间线（user 行此刻已落库）；PartsSnapshot/LiveStats 经 StreamFrameCoalescer 16ms 合帧落屏（合成气泡 id `observed-<sid>`——外派轮内核锚恒 null）；离开 RUNNING 即丢待补发 + 摘气泡 + 重读时间线（终局行已落库；合成 id ≠ DB 真行 id ⇒ 先摘后读，避免一帧重复气泡）；cancel = 对那个内核 cancelSessionAndHold（页面「停止」不再是死键；**2026-11-14 C1：走挂起版——停止后待发队列不自动续跑，用户再动作显式继续**）。零持久化、不进 writer `_live`（发送门卫与通知语义仍归发起方宿主）
│   │       │   ├── AgentEventWiring.kt · 事件喂回接线（T6/T1.6）：AgentEventBus → 2s 合并窗口 → `ChatProgrammaticTurns.submit(source=JOB|SUBAGENT)`；不再按「当前会话可见/空闲」分流，也不再落 dangling user 行；**2026-11-14 E3：消费协程移 Dispatchers.Default——主线程拥挤（滚动/重组高峰）不再威胁 16 格缓冲（kernel.submit 是 synchronized，线程安全）**
│   │       │   ├── ChatWorkspaceRebinder.kt · 停止会话及子任务后写入新工作区绑定代次
│   │       │   ├── AutomationDeliverWiring.kt · 自动化 Deliver 轨投递接线：收 AutomationDeliverBus.requests → `programmatic.submit(source=SCHEDULE)`；prompt 已由编排器框定 `[自动化]` 前缀
│   │       │   ├── ChatScreen.kt · 聊天页（导航页壳）：ChatViewModel 门面 + ChatWiring 懒启动 + buildComposerBindings 聚合 + 抽屉/列表/输入栏；**2026-11-13 抽屉打开（菜单钮/左缘手势皆覆盖，snapshotFlow(targetValue)）即收键盘（焦点保留，点输入框照常唤起）**；配置盒/记忆整页路由经回调上行（app 壳接线 SessionConfigRoute/SessionMemoryRoute）；**A2uiActionMount（M2）：A2uiActionBus → viewModel.onA2uiAction 消费挂载点（与 AskUserMount 同区）**
│   │       │   ├── SessionConfigScreen.kt · 会话配置整页宿主（2026-11-05 配置盒改版：SessionConfigRoute 四目标 Tools/Inject/RunMode/Compress，套 SettingsPage 骨架）：fallbackConfig = 宿主快照首帧兜底（2026-11-06，VM 流到场即接管）；工具页无自建 VM（快照即首帧正文，真值流在 slot 内）；注入/执行模式页用各自 VM；压缩页直连 ChatGenerationHost（写回音 + 手动压缩回音本页收集——聊天页被压住时其收集器不在线）
│   │       │   ├── SubagentChatScreen.kt · 子代理会话页：与主聊天同一页面壳（ChatScreen 全套复用），差异只在入口与页面作用域选中态/宿主（ChatScopedHostFactory 按会话建）；整页路由回调由 app 注入；**2026-11-13：进场 LaunchedEffect 补读一次时间线（host.reloadDisplayed）——宿主进程级缓存，外派轮落库后重进本页否则仍是旧快照**
│   │       │   ├── ChatScopedHostFactory.kt · 按子会话缓存创建页面作用域 ChatGenerationHost（子代理页专用；不抢全局选中）：build 走 Koin 单例复用生成管线，mcpServerRepo（#67）+ automationEvents（2026-11-09 D1）Lazy 同六件套口径；**T9.4 起自建独立内核实例（createTurnKernel）——作用域各持内核是既有语义，执行体接线互不覆写主宿主**；**2026-11-13 起在本厂建 `ObservedTurnLive` 注入宿主（kernel = app 单例内核 + sessionId = 本子会话 + 收口回调 = 宿主 `sessions.reload`）——页面才能看到父代理派发的在飞轮：逐字/相位/步进/停止；页内发送仍走自建内核，二者互不覆写**
│   │       │   ├── ScopedChatSelection.kt · 子代理页选中态存储（internal）：SelectionStore 内存实现，模型/助手/会话三指针只回灌本页、不落盘不碰全局；ChatSelection 构造后即固定在该子代理会话
│   │       │   ├── SubagentSettlementHook.kt · 普通聊天链路落库后的子代理结算（internal 顶层函数）：ChatGenerationHost 共用主生成链路时，persistReply 后按会话 sessionType=SUBAGENT + parentSessionId 投 SubagentSettlement（只回直接父级、只带最终正文）
│   │       │   ├── ChatScreenData.kt · 页面级数据接线：buildComposerBindings 把 VM+仓库聚成 ComposerBindings（模型名/思考档/上下文环/sessionId/模型 chip 候选与选中/整页路由回调）+ rememberChatSnackbar 提示条
│   │       │   ├── ChatDrawer.kt    · 侧栏：切换助手/会话日期分组/多选标题栏/底置 置顶·删除（多选态）或日昼时钟卡（常态，active = 开闸 tick）；底部用户区住 home 设置页签，档案页唯一入口在那；置顶/删在 launch 前同步快照 ids/allPinned（协程内晚读恒空集）；滚动位经 drawerVM 普通字段透传 + onScrolled 回写（400ms 尾去抖落盘）；头部槽 DrawerHeaderSlot、多选操作栏 DrawerMultiSelectFooter（接线由下注入）
│   │       │   ├── ChatDrawerViewModel.kt · 会话列表 VM：observeByAssistant→分组 SessionListItem 三型 + 置顶头唯一守卫（一次性旗标——SQL 序交错双置顶头 = Lazy 重复 key 崩溃）+ 滚动寄存 drawerScrollIndex/Offset（⚠ 刻意普通字段非 State，防每滚动帧全树重组）；初值构造时同步读 ChatViewStateStore；写走 onDrawerScrolled（同值早退 + 400ms 尾去抖）、onCleared apply() 兜底 + **deleteSession/deleteSessions 转发 SessionDeletion（UI 不再直调仓储，2026-10-31）**
│   │       │   ├── SessionListItem.kt     · 会话列表项 sealed interface（PinnedHeader/DateHeader/Item）+ key/contentTypeTag 两属性收口：key 唯一性可证（行 = session.id、头 = hdr- 前缀，两类永不碰撞），contentType 按渲染形态分类（组头/会话行不共享槽池）
│   │       │   ├── ChatDimens.kt    · 侧栏抽屉共用尺寸（internal object：drawerMenuWidth 144dp——菜单横移量按列表级实测宽度算与行渲染两处共用，跨两文件故落 feature 级）
│   │       │   ├── background/       · 后台中心（右上角入口，#70 M1）：三分区锚定下拉 + 二级弹窗（高度帽 420dp 内滚）
│   │       │   │   ├── BackgroundCenterViewModel.kt · 汇聚子代理、后台作业和记忆沉淀状态，转发作业操作
│   │       │   │   ├── BackgroundCenterButton.kt · 【2026-11-13 收口 AppPopover：两形态入口均 toggle、菜单无焦点、外点/返回归收口件】入口两形态（普通 = IconButton；简洁 = **胶囊左槽裸形态**〔40dp 槽 + 20dp 图标，底盘归宿主胶囊〕）+ 裸数字角标（共享件 `CornerCountBadge`：运行中子代理 + 运行中作业 + 本会话沉淀中，全 0 不出，叠图标右上外溢画不撑槽）+ 锚定 DropdownMenu 三行菜单（**行首图标 20dp + 标题占中 + 状态贴右**〔子代理/后台任务/记忆沉淀〕；板宽**动态撑开**——内容列 `width(IntrinsicSize.Max)` 取最宽行 + `widthIn(max=320)` 只做保护，状态列对齐成一条；状态空串 = 该行不出状态列；沉淀行只在运行中出「沉淀中」）+ 二级弹窗路由；onOpenSubagent 穿线（ChatScreen → ChatScaffoldContent → ChatTopBar → 本件，子代理弹窗点行进子会话页）
│   │       │   │   ├── BackgroundWorkRow.kt · 子代理、后台作业、流程运行的单行入口。
│   │       │   │   ├── BackgroundFlowsDialog.kt · 后台中心的会话流程列表与父 run 详情。
│   │       │   │   ├── BackgroundCenterDialogs.kt · 弹窗壳（**2026-11-13 换 FocuslessScrimDialog 壳：不抢焦点、键盘在场不收**；Surface **`fillMaxWidth(0.8f)` = 侧边栏同口径宽** + 标题行关闭钮 + heightIn 帽内滚；任务/沉淀共用）+ 沉淀弹窗（**2026-11-09 面板分家：列本会话 MEMORY 沉淀子会话，走公共 MemorySessionList，点行进子会话页；run 账本行退役**；无全局块、无状态行、无重试——重试归记忆页底部沉淀钮）+ `EmptyLine`（internal）+ formatTime 月-日 时:分；**子代理列表已拆 BackgroundSubagentsDialog.kt**（守 300 行硬门）
│   │       │   │   ├── BackgroundSubagentsDialog.kt · 【2026-11-13 行菜单外层 Box → AppPopover（无焦点 + 拦截层 + 返回键归属）】子代理列表（2026-11-06 侧栏行式：**单行** = 会话名（左，单行省略）+ **运行中 8dp 主色小圆点**（右），行高同侧边栏；点行 = 收弹窗进子代理会话页；**长按只留「删除」**〔单项菜单 → 确认弹窗〔2026-11-13 换 FocuslessScrimDialog 壳：不抢焦点、键盘在场不收〕→ `deleteSubagent` 走 SessionDeletion〕；空态 EmptyLine；短 id 与「已结束」文案退役）
│   │       │   │   └── BackgroundJobsDialog.kt · 后台作业列表与详情，按作业状态读取日志正文
│   │       │   ├── component/       · 聊天页 / 侧边栏私有子组件
│   │       │   │   ├── AskUserDialog.kt · 模型提问弹窗（#72 M4：消费 QuestionBus 挂卡队首，单选点选项即回/多选 chip 勾选+确认，恒带自填框，不许 dismiss 必须作答；**M8 富选项：标题行显示 header 短标题（缺省默认题头），选项支持 {label, description}——单选 TextButton 内 Column 主文案+说明小字、多选 FilterChip + 说明小字**；@Preview 单/多两枚）
│   │       │   │   ├── ChatDrawerHost.kt · 抽屉宿主：ModalNavigationDrawer + ChatDrawer 面板（实测宽度由内部 onSizeChanged 收口；drawerState.isOpen 作 active 下传闸时钟卡）+ 挤压模式内容层 graphicsLayer 进度变换（缩放 1→0.92 + 1:1 右移，NaN/未测宽守卫；overlay 模式恒等变换；壁纸层由调用者放内容内部一起变）；drawerState 由页面持有（BackHandler/顶栏层跨用）
│   │       │   │   ├── ChatScreenFrame.kt · 聊天页抽屉宿主框（internal）：外层 Box 收 ChatDrawerHost（pushSidebar 挤压/覆盖）+ 内衬背景层 AssistantBackground（PageBackdrop 首实例：hazeSource 采样源 + LocalBackdrop provide，随抽屉挤压变换层内一起缩放平移）+ 内容槽（宿主装 ChatScaffoldContent）
│   │       │   │   ├── FlowExecutionCard.kt · 会话流程快照、回复归属与节点状态投影。
│   │       │   │   ├── FlowTaskResultDialog.kt · 任务全屏只读过程页，复用聊天消息列表并衔接实时与归档消息块。
│   │       │   │   ├── ChatScaffoldContent.kt · 内容骨架：透明 Scaffold + **顶栏两形态分派**（chatHeaderStyle：普通 → topBar 槽放 ChatTopBarNormal〔占布局高度〕/ 简洁 → 槽留空且 **contentWindowInsets 清空**（WindowInsets(0)，否则 Scaffold 默认把系统状态栏算进 innerPadding.top ⇒ 消息永远滚不进状态栏底下，2026-10-24 真机取证），ChatTopBarSimple 叠进内容 Box 顶部悬浮〔零布局高度；容器 top 恒 0 = 全出血，状态栏 + 浮动顶栏两条只进 contentPadding.top 推首项起点，故消息可从系统状态栏底下穿过〕，两件见 ChatTopBar.kt）+ 底部 Column〔**TodoCard 进度卡（T2）** + ComposerBar（ComposerBindings 束透传）〕；内容 Box 顶部 overlay 一件：分页浮条 LoadOlderChip（**提示条宿主已整条迁出**——2026-10-26 全局单宿主化，唯一宿主在 app 根层 AppSnackbarRoot，本层不再有 AppSnackbarHost 与 LocalSnackbarState）；contentCache = LruMap(4) + 写前引用同一性守卫（值没变的普通重组不写，流式期每块新 list 照常写）；**2026-11-06 手势选择器浮层宿主**：本层创建 `PillGestureOverlayState` 经 `LocalPillGestureOverlay` 下发胶囊（胶囊只写状态），并在 Scaffold 之后的同层 Box 里渲染 `PillGestureSelector`（页内图层 ⇒ 盖气泡/列表/系统状态栏区，且无 pointerInput ⇒ 不吞触摸）；本层还注入 `LocalComposerGlass`（composer.hazeState 广播，待发送/任务清单卡读它接输入框同槽表面）；**2026-11-08 材质系统 P1**：本层注入 `LocalSurfaceEngine`（rememberSurfaceEngine(composer.glassBlur)），消息树/输入栏/顶栏/锚定菜单全树读引擎解析槽位表面，判据 glassBlur && hazeState != null 收进引擎
│   │       │   │   ├── ChatTopBar.kt · 顶栏两形态：ChatTopBarNormal = CenterAlignedTopAppBar（左菜单/中会话标题单行居中无副标题/右组 = 后台中心图标 + 新建，后台中心钉新建左侧）；ChatTopBarSimple = 去标题、左菜单圆 + **右侧一体胶囊**（#70 R3：后台中心 | 新建双槽共底盘，80×40 圆角 20dp stadium，底盘 = Composer 槽表面（LocalSurfaceEngine 解析）与输入框同配方 ⇒ 吃「毛玻璃效果」开关，**hazeState 必须传进 `surface()` 第三实参**——漏传落到 Glass fallback 平涂分支），整条悬浮不占高、命中区只有圆与胶囊、自吃 statusBars inset；含 chatTopBarFloatingHeight 常量供同层浮层让位
│   │       │   │   ├── ChatSessionSwitcher.kt · 会话切换器（2026-10-16 自 ChatScaffoldContent 拆出独立文件）：AnimatedContent 覆盖淡入（新槽 250ms / 旧槽 200ms，对齐 M3 MotionTokens；旧槽经 CachedContent 快照防残影）+ 无缓存首切两段式（方案 A）：sessionLoading ⇒ 先进 SessionLoadingSkeleton，内容到达 Crossfade 300ms 浮现（骨架门四判据：非新聊天 + 本槽=当前会话 + 装载中 + 占位无内容；缓存命中永不进骨架——渐进管首次、缓存管回滚）；CachedContent / contentCacheMax 随迁；generating/awaitingFirstToken/awaitingRound 三态同款会话闸（旧槽不吃当前会话轮间态，2026-10-17）+ flowNode/retrying 同款会话闸（旧槽不吃当前会话的节点进度与重试态）
│   │       │   │   ├── AssistantSwitcher.kt · 【2026-11-13 收口 AppPopover：触发行 toggle、菜单改无焦点、外点/返回归收口件】顶栏助手切换器：当前助手显示条（头像+名+下拉箭头）→ 等宽圆角下拉菜单；触发行 AssistantSwitcherTrigger（实测宽度经 onWidthChanged 回传主体供下拉等宽用），主体持 expanded 态 + Box{触发行 + 下拉菜单}
│   │       │   │   ├── SessionDrawerList.kt · 抽屉会话列表骨架：LazyColumn + key + contentType + **三种 item 全挂 `Modifier.animateItem()`**（删会话 = 被删行原地淡出 + 其余行 spring 上移，2026-10-28） + onSizeChanged 实测宽度供全行菜单横移 + rememberLazyListState 滚动记忆 + snapshotFlow 回写 VM；拆分为三件：DrawerListScrollMemory（效应对声明序即契约）/DrawerSessionItemRow（置顶/**创建分支〔SessionForkRepository.branchSession 全量拷贝，2026-11-09〕**/删落库直连，modifier 透传动画槽）/SessionRenameDialogHost（重命名，remember(targetId) 现名快照）；**删会话改为 onDeleteRequest 上抛（UI 不直调仓储），2026-10-31**
│   │       │   │   ├── DrawerSessionRow.kt · 【2026-11-13 长按菜单外层 Box → AppPopover（无焦点 + 拦截层 + 返回键归属）】抽屉单条会话行：圆角高亮 + 多选勾 + 长按菜单（右对齐；**多选/置顶/重命名/创建分支/删除 五项，2026-11-09**）+ 组头（置顶/日期，均收 `modifier` 动画槽）+ 幽灵菜单守卫（DisposableEffect：Lazy item 回收时弹窗随槽销毁、onDismissRequest 不回调，残留态会让菜单滚回视口凭空弹出；挂 animateItem 后该守卫随淡出延后一个动画时长触发，语义不变）；⚠ 菜单外 0 尺寸包裹 Box 不可撤——DropdownMenu 锚取宿主 bounds.bottom，整行作锚会让菜单下坠一行；动画 modifier 必须落整行根 Box（不是内层 Row）；行内容拆 DrawerSessionRowContent，Row 修饰符链与包裹留主体
│   │       │   │   ├── DayNightClock.kt · 日昼夜时钟卡：卡底随主题透明，只留滑轨·滑块/夜间星点/底两列界限字；当前时间为 8sp 小字挂滑块下方跟随（在 DayNightTrack 内）；日落/日出标 10sp；15s tick + active = 抽屉开闸；文字辉光仅暗底（primary tint + blur 近似）
│   │       │   │   ├── DayNightSky.kt · 时钟卡昼夜分段数学与星空：日落 17:59/日出 05:54 硬编码常量 + 段内进度 + 星窗 21:00–05:00（两端 30 分钟渐显渐隐）+ drawStars（16 星，色 = 主题 onSurface）
│   │       │   │   ├── DayNightTrack.kt · 时钟卡轨道 + 滑块：左段 primary 渐变/右段 onSurface 12% + 滑块 1s easeOutCubic 插值/跨段瞬移（SnapThreshold）+ 呼吸光晕（primary 25%）+ 日/月图标弹跳切换 + 随动当前时间（8sp tnum 挂滑块正下方、夹取全程在轨道内；轨道区 46dp）；随动小字拆 DayThumbTimeText（BoxScope 扩展，自测宽）
│   │       │   │   ├── FocuslessScrimDialog.kt · 无抢焦点弹窗壳（2026-11-13 输入态保键盘案）：focusless `Popup` + 全屏遮罩（点遮罩 = 关）+ 居中内容（内容层自吞点按防误关）；本版 Compose `DialogProperties` 无 decorative ⇒ Dialog/AlertDialog 窗口必抢焦点必收键盘，输入态要保键盘的弹窗（思考档位/后台中心二级窗/子代理删除确认）统一换本壳；返回键收不到，由各宿主 BackHandler 兜「先关弹窗」
│   │       │   │   ├── InertSheetDragHandle.kt · sheet 拖拽把手（2026-11-13 三拍「还原」，用户令）：外观/按压反馈照 M3 原装——32×4 横条（onSurfaceVariant）+ 上下各 22dp 留白 + 按压白块（bounded ripple，宿主 = 全宽 × 48dp 把手区，与 M3 包装层 clickable 同构）；**只删两行为不还原**：长按 tooltip（占位）与点按收面板（onClick 空操作）；把手不拦截拖动 ⇒ 下滑收面板照常；附件面板与消息「更多」面板共用
│   │       │   │   ├── ShellApprovalDialog.kt · 当前根会话的单次工具确认弹窗
│   │       │   │   └── NoRippleClickable.kt · 无水波纹点击 Modifier 扩展（internal，AssistantSwitcher 消费）
│   │       │   ├── composer/        · 输入栏
│   │       │   │   ├── AttachSheet.kt · 附件入口宿主：胶囊锚定无焦点浮层，系统选取器与应用内列表接线。
│   │       │   │   ├── AttachMenuPopup.kt · 附件无焦点横向浮层，优先锚点上方，Composer 表面。
│   │       │   │   ├── AttachSheetMain.kt · 附件横向图文入口：拍照/图库/文件/应用内，超宽横向滚动。
│   │       │   │   ├── InAppFilesPicker.kt · 应用内附件多选列表；取消即移除选中身份，数量、确认可用性与提交一致。
│   │       │   │   ├── ModelChipMenu.kt · 【2026-11-13 收口 AppPopover：单击 toggle、菜单无焦点、外点/二次点与返回键归收口件】底部行左侧模型 chip（回归原样式——32dp 热区圆 + 品牌图标/通用占位，无箭头无文字）：**单击 → 直接弹 ModelSelectMenu（2026-11-13 两叉退役：思考入口已在长按配置盒，不再借道 chip）**；菜单 focusless（键盘在场不收、浮输入框上方）+ 本件 BackHandler 兜「先关菜单」
│   │       │   │   ├── ThinkingLevelDialog.kt · 思考档位弹窗（2026-11-05 旧样式恢复：居中卡 + 公共 ThinkingLevelSlider +「完成」，点档即写回模型、不关窗可连续调；**2026-11-13 换 FocuslessScrimDialog 壳：不抢焦点、键盘在场不收**）——chip 思考叉与配置菜单「思考」行共用（窄盒版 ThinkingLevelMenu 已退役）
│   │       │   │   ├── ChatPermissions.kt · 会话权限状态与确认、审批弹窗接线
│   │       │   │   ├── ConfigBoxPermissionMenu.kt · 会话权限二级菜单：共享 Composer 描边、颗粒或毛玻璃表面，选中档位用右侧勾标记。
│   │       │   │   ├── ConfigBoxMenu.kt · 配置菜单宿主：AppPopover 无焦点主菜单及二级菜单；压缩配置导航与立即执行独立。
│   │       │   │   ├── ConfigBoxCompressRow.kt · 压缩菜单单行标题与独立立即执行按钮；不显示副标题和导航箭头。
│   │       │   │   ├── ConfigBoxRows.kt · 配置盒菜单行 + 五个值摘要（ConfigBoxRow：图标+标题+右对齐值；thinking/binding/runMode/tools/compress 摘要——原 ConfigTiles 同口径，2026-11-05 自 ConfigBoxMenu 拆出守 300 硬门）
│   │       │   │   ├── ToolsDetailPage.kt · 工具页内容体（2026-11-05 整页化：ToolsDetailBody 单页只剩本地工具——勾选 = 常驻、不勾 = 沉池子靠搜索；内容由 app 薄壳 slot 注入，宿主 = SessionConfigScreen）
│   │       │   │   ├── ComposerBar.kt · 输入栏（ComposerBubbleColumn 毛玻璃壳 + 草稿/附件缩略 + 底部行装配）：模型 chip/配置盒以槽位下传 ComposerBottomRow；PromptModeViewModel（生效快照）+ RunModeViewModel（执行模式快捷切）本层创建；附件短 sheet 单击胶囊唤出
│   │       │   │   ├── ComposerWorkspace.kt · 输入区工作区与默认目录入口
│   │       │   │   ├── ComposerDraftSync.kt · 草稿双向同步（自 ComposerBar 拆出，2026-10-23）：外部 draft → 输入框、输入 → VM；**超长粘贴转文件** = 单次插入段 > `LargePasteThreshold` 时截出插入段交 `onLargePaste`（宿主落盘成待发文件），输入框只留其余内容；`externalSet` 标记跳过外部灌入那一拍（切会话恢复大草稿不得被误转文件）
│   │       │   │   ├── LargePaste.kt · 超长粘贴判据（纯函数 JVM 可测）：`LargePasteThreshold = 50_000`（单次插入段，不看输入框总长）+ `insertedSpan(prev, next)` 前后缀对齐法取纯插入区间
│   │       │   │   ├── ChatAttachmentEntries.kt · 输入栏两个写入口实现（自 ChatGenerationHost 拆出守 300 硬门）：`onAddPastedText`（>5 万字符 → `savePastedText` 落盘为 Document 附件、**静默零提示**〔chip 即回执〕，仅写盘失败出声）、`onRemoveAttachment`（摘 chip + **引用守卫**〔#84：`messageRepo.isAttachmentReferenced` 有引用只摘 chip 不删文件——复用附件可能仍被历史行引用；新鲜导入无引用照删〕）
│   │       │   │   ├── ComposerBindings.kt · 输入栏接线数据包（回调/状态聚合）：附件/草稿/取消/思考档位/模型 chip（chatModels+currentModelId+onModelSelect）/sessionId/整页路由四路（onOpenSessionConfig 携点击瞬间生效快照——配置子页首帧兜底）+ 会话记忆（onOpenSessionMemory）/语音（子代理导航已迁顶栏链 #70 R2；压缩回调链已迁 SessionConfigScreen 直连宿主；模型管理尾行已随菜单改版删除）；**LocalComposerGlass**（ComposerGlass = hazeState；ChatScaffoldContent 注入、输入区悬浮卡消费；玻璃偏好走 LocalSurfaceEngine 不在此包）
│   │       │   │   ├── ContextRing.kt       · 胶囊外沿上下文环（2026-10-25 自发送按钮迁出）：ContextRingData（输入/输出/窗口）+ contextRingSweep 角度夹取（合计 ≥100% 先保输入、输出吃剩余）+ ContextRingState/rememberContextRingState（两扫角 Animatable，值只在 draw 阶段读 ⇒ 扫弧只重绘）+ drawPillContextRing（在 1dp 缝正中按周长填「已用」段，无轨道、12 点起顺时针、平头；null = 不画）+ pillRingStrip（比例→体育场形周长分段：顶边右半/右半圆/底边/左半圆/顶边左半，inline 回调零分配，契约测试入口）
│   │       │   │   ├── PromptModeViewModel.kt · 注入 sheet VM（#47 快照制）：**effectiveConfig 生效流**（`PromptRouteResolver.effectiveConfig`：会话快照优先/新聊天态回退助手当前值——配置面板四块值源与 sheet 共用）+ presets 头候选流 + **分流写**（select 模式键/selectPreset 绑定键：已建会话 = `updateConfig` 快照上改，新聊天态 = 直写助手出厂值）；A3 会话级换预设数据面
│   │       │   │   ├── RunModeViewModel.kt · 执行模式页 VM（#65 M0）：effectiveConfig + flows 候选流 + 分流写（select 只写 runMode / selectFlow·clearFlow 只写 flowId——**两键互不推导，D5 铁律**；分流同注入页：已建会话改快照/新聊天态折回助手出厂值）
│   │       │   │   ├── RunModeDetailPage.kt · 执行模式页内容体（整页化：RunModeDetailBody——执行模式双档弹窗 + 流程图选择弹窗〔空候选引导去设置〕；死引用标「流程图已被删除」可见；长按解绑；宿主 = SessionConfigScreen）
│   │       │   │   ├── TodoViewModel.kt · 任务清单进度卡 VM（T2）：selectedSessionId.flatMapLatest → 先 `store.preload(sid)`（IO，P1-1）再取 list 流（零持久化）
│   │       │   │   ├── TodoCard.kt     · 任务清单进度卡（T2，挂输入条上方）：清单非空才出现（expand/shrink 缓收）；收起一行 =「任务清单 · 进行中条目 · 完成数/总数」+ 旋转 chevron（点行展开），展开 = 全条目（✓ 完成带删除线 / ▶ 进行中 / ○ 待办；**M8：HIGH 优先级未完成条目带「❗」前缀**）；**高度动画住圆角 Surface 内侧**（animateContentSize，ui-rules §3.9；行高恒定、单条 2 行封顶）；表面 = 输入框同槽 composer（玻璃开=毛玻璃+发丝描边 / 关=颗粒+发丝描边，配置经 LocalComposerGlass）
│   │       │   │   ├── ComposerBottomRow.kt · 输入条底按钮行编排（2026-11-05 手势二改终排）：模型 chip（槽位注入 ModelChipMenu）+ 中组（胶囊 ComposerDecorPill + configMenus 槽锚其上——长按手势选择器松手落配置开菜单）+ 发送/停止按钮（**右侧唯一按钮**）；本文件只留编排与发送按钮私有件
│   │       │   │   ├── ComposerDecorPill.kt · 中央装饰胶囊绘制：DecorPillRingGeometry + decorPillRingGeometry() 解出胶囊外扩 1dp 的体育场缝几何（**缝与上下文环共用一份，禁止各算**）+ drawDecorPillHole 在气泡层剜 1dp 格线环（Clear 需气泡离屏合成；同时是上下文环的隐形轨道，必先于环执行）+ drawDecorPillFace 在胶囊节点层描白线柄与生成周期四色渐变环（等待闪动/接收旋转；经节点自绘才整节点飞）
│   │       │   │   ├── ComposerPillButton.kt · 胶囊热区按钮（2026-11-06 手势选择器改页内图层：**长按 = 手势选择器**——本件只往 `LocalPillGestureOverlay` 写状态〔pillRect 上报 / shown / hoveredZone〕，**不再开任何窗口**；浮现震动一拍；滑入语音圆 = 开录、滑离或在场松手 = 停录识别〔可再进再录〕；配置圆上松手 = 开配置菜单；空区松手 = 取消；单击附件/双击主页语义不变）+ 生成周期动画基建 + LocalHomeZoomAnchor 锚上报 + **语音波形接线**（rememberPillWaveform → Recording 期 drawBehind 叠 drawPillWaveform）；命中判定 = 距圆心 ≤40dp（胶囊局部坐标，与绘制同源几何 `selectorCenterOffsets`）
│   │       │   │   ├── PillGestureSelector.kt · 手势选择器浮层体（2026-11-06：**页内图层**，宿主 = ChatScaffoldContent 根 → 同窗 ⇒ 覆盖系统状态栏区、无 pointerInput 不参与命中 ⇒ 绝不吞触摸）：`PillGestureOverlayState`（pillRect/shown/hoveredZone）+ `LocalPillGestureOverlay` + **全页压暗**（黑 34%·随进度渐显，Apple HIG「dimming the screen behind the preview and the menu」口径）+ 三枚 **52dp 悬浮圆**按 **±45° / 半径 120dp** 等角扇弧排布（相邻圆心两两相隔 45°，左 ⚙ / 中 语音 / 右 ＋）+ **颗粒贴纸 + 1dp 发丝描边 + 10dp 投影**（与输入框同款表面；不采毛玻璃）+ 高亮（主色 1.5dp 描边 + 主色图标）+ **渐显渐隐**（整层 200/160ms，三圆错峰：中先出、两侧延后 30% 进度，入场 scale 0.72→1）+ `selectorCenterOffsets`/`zoneOf` 几何单一出口；坐标用 root 系（减浮层 `positionInRoot` 原点）
│   │       │   │   ├── ComposerPillWaveform.kt · 录音波形曲线（形态：**单侧单线平滑曲线**，非条形图；2026-11-04 真机后用户裁定改单线——对称镜像把起伏空间上下对半劈、动态感减半）：rememberPillWaveform（50ms 节拍把 `AudioSource.amplitude` 0..1 值推进 48 点滚动历史≈2.4s 窗，amplitude 只读 .value 不 collect——历史推进是唯一状态写点，每拍恰一次重组；每轮录音清空残影）+ pushSample（新值入头，波形向右流与输入法同向）+ drawPillWaveform（**基线锚胶囊下 68%、峰只往上走**的单线，中点三次曲线平滑，1.5dp 描边不填充，圆角裁剪防出血）
│   │       │   │   ├── ComposerDimens.kt   · 输入栏共享尺寸（internal object ComposerDimens：barMargin = 12dp（一值管输入气泡离屏左右/离底 + 胶囊底距 + 按钮行内距 + 键盘跟随坡长）/ buttonSize / pillWidth / cardCorner + cardBottomGap（输入区悬浮卡圆角与底距，两侧边距同走 barMargin））
│   │       │   │   ├── CompressDetailPage.kt · 上下文压缩配置正文与参数校验：模型卡和参数区分组，合法且保存流确认当前参数才允许执行。
│   │       │   │   ├── CompressModelRow.kt · 全局配置同款压缩模型卡：主副标题、ModelCapsule 占位与行内模型菜单。
│   │       │   │   ├── InjectPickerDialogs.kt · 注入页选择弹层（`InjectPickerKind` 四值：注入方式 / 预设 / 世界书 / 正则；限高内滚 + `EntityOptionRow` 点行即选；从 InjectDetailPage 拆出守 300 行硬门）；2026-10-26：弹层本体上提公共件 `SingleOptionPickerDialog`（聊天注入页 + 全局配置页共用），本文件只把会话候选拼成 `OptionPickerItem`
│   │       │   │   ├── InjectDetailPage.kt · 注入页内容体（2026-11-05 整页化：InjectDetailBody，**与助手 Tavern 绑定页同构**）：四个独立分区气泡（公共 `BindingBubble`：注入方式 / 预设 / 世界书 / 正则）；点行弹选择、无绑定的世界书·正则长按解绑；**无「助手绑定页」入口**、**页内零说明文案**；宿主 = SessionConfigScreen
│   │       │   │   └── SendStopIcon.kt     · 发送↔停止图标切换（箭头↔方块，双 Animatable alpha/rotation 旋转交叉淡入淡出，350ms）
│   │       │   ├── attachments/     · 附件（导入 + 输入区 chip）
│   │       │   │   ├── AttachmentFiles.kt  · 附件落盘（**单段式**：选择即落真相目录 filesDir/upload/，无暂存转正；移除即删，孤儿由 sweepOrphans 差集清扫兜底）：importContentUri(s)（content:// 拷贝 → **拷贝即哈希**：DigestOutputStream 同一遍 IO 算 SHA-256，暂存 `.tmp_<ms>` 换内容寻址名 `upload_<sha16>.<ext>`，**同内容重导入 = 同名命中复用既有文件**〔零重复磁盘 + 派生缓存键天然一致，治「重新选一次又拷一份」〕，renameTo 竞态兜底复用）/newCameraFile（相机直写真相文件）/cameraPart/savePastedText（超长粘贴 → pasted_<millis>.txt + Document）/discardPending（守卫只认 upload 目录）；partOf **归一化甄别**（2026-11-13：魔数+扩展名分类说了算，provider mime 不可靠——SAF 常给 octet-stream 也会把视频错标 image/*；Image 型才进 vision 通道）；路径经 localPathOf 解码——⚠ 裸剥前缀误判 Uri.fromFile 转义态；fileUrlOrNull/localPathOrNull 移居 InAppFiles.kt（internal 供引用守卫共用）
│   │       │   │   ├── InAppFiles.kt    · 应用内附件库（#84 数据面）：listInAppFiles 扫真相目录（非空常规文件按修改时间倒序；**导入暂存 `.tmp_` 前缀不进列表**，孤儿清扫兜底）→ InAppFile（part 复用原 url + path 本地绝对路径 + isImage 甄别）；isImageFile(name, head) **与导入面 partOf 同一权威**（2026-11-13 起归一化分类替代五后缀小表——heic/bmp 等旧白名单漏掉的图补齐，伪装图片的二进制归文件，与导入面不再各持一张表）；fileUrlOrNull/localPathOrNull（internal，引用守卫与落盘共用）
│   │       │   │   └── AttachmentChips.kt  · 输入区待发附件行（图片缩略图/文件图标 + 删除；缩略图 Coil model 经 localPathOf 解码——裸剥前缀会让转义扩展名图裂）
│   │       │   ├── background/      · 聊天背景（毛玻璃 hazeSource 采样源）
│   │       │   │   ├── AssistantBackground.kt · 助手背景层（**PageBackdrop 首个实例**，2026-11-08 P3 收编：MeshGradient 渐变/背景图 + 渐变蒙层/纯色兜底由助手配置驱动；hazeState 参数化传入，采样源与 LocalBackdrop provide 在 PageBackdrop 内）
│   │       │   │   └── MeshGradientBackground.kt · 动态网格渐变背景（基础色 + 3 光斑漂移）
│   │       │   ├── message/         · 消息渲染
│   │       │   │   ├── LoadOlderChip.kt    · 「加载更早消息」浮条（internal）：TopCenter 胶囊（ContainedLoadingIndicator + chat_loading_older 文案 + surfaceVariant）叠列表顶·标题栏下，AnimatedVisibility 仅 loadingOlder 期间淡入；⚠ 走 overlay 不进 LazyColumn item——加 item 会平移全部下标，位置记忆（index+offset）与预取阈值都吃下标；尺寸私有集中文件顶；@Preview
│   │       │   │   ├── FollowState.kt      · 跟随态机（2026-11-09 正向重写，唯一回答「要不要跟随」的地方）：FollowMode.Following / Detached（Compose 状态，FAB 显隐与程序滚动同一真相源）；判据 = onOverhang（末条底边探出锚线 px，锚线 = 视口底 − 底 contentPadding）——> 24dp（FollowBandDp）脱离、≤ 12dp（AttachBandDp）复跟（滞回防边界抖动；<0 = 不满一屏恒跟随）；谁把 overhang 挪走的归调用方分辨（跟随中增长由钉底效应先补平、不进本机，增长/IME 不误判离底）；follow() 显式复跟（发送 / 回底 FAB）、startDetached() 显式脱离（记忆中段起步 + 读位离底意图〔点开在读、在读别带我走，与 follow() 互为镜像〕）
│   │       │   │   ├── MessageList.kt      · 按消息虚拟化，维护位置记忆、跟随状态及显示正文的预热窗口。
│   │       │   │   ├── MessageListItems.kt · 条目 DSL（2026-11-09 正向序；**2026-11-11 底锚项定罪退役**〔贴底首滑跳变案，详版 → 全账 §14.4〕）：消息时间正序 itemsIndexed(messages)（key = 消息 id，key 锚定跨插入/翻页保位；末条判定 isLast 按数据链尾驱动涌动/流式 chrome/折盒延后（**朗读相位按角色给**：每条助手消息都有「听」按钮，用户行不给）；depth = size-1-index 显示深度）；**等待指示器 = 列表末项 item（2026-11-12 终版，照 RikkaHub 形态）**：`awaiting` 为真则末尾追加 `item(key = "generating-indicator")` 渲染 GeneratingIndicator——**进内容流**（消息少时就在消息下方、随内容滚），与上一条的间距由 LazyColumn verticalArrangement 统一给（12dp）；显示条件按首字延迟口径收在调用方；⚠ 新消息插入不自动进视口——跟随中可见性由钉底效应按探出量补滚；**贴底落位 = 钉底效应一帧自纠**（过末项起手落 (末条,0) ⇒ Following+overhang>0 ⇒ PIN scrollBy 回锚线，冷启动/FAB/发送同口）
│   │       │   │   ├── MessageListBody.kt · 列表壳（2026-11-09 正向重写）：公式测量器 + 读位通道下发 + 触摸标志挂点（trackListTouch 纯被动、Initial pass 零消费——钉底的现场闸）+ **LazyColumn(reverseLayout = false)**（新内容在底，锚定边 = 首可见项顶边 ⇒ 读位物理冻结零机器；contentPadding：top 视觉顶可穿入 / bottom = bottomAnchorPadding 底锚线与 Effects 读数同源；短内容贴视觉顶 = spacedBy(spacingM, Alignment.Top)）+ 回底 FAB（**2026-11-11 重组域收口：显隐 isFollowing 组合读收进私有壳 FollowFab**——跟随翻转只重组 FAB 一角，列表/content 全不动；参数收 followState 不再收布尔）+ 取证挂点（jank 心跳 ChatScrollJankTickerHost + Body 重组标记）；⚠ **本层无等待指示器浮层**（2026-11-12 终版：指示器归列表末项，见 MessageListItems；方案 B 的贴锚线浮层已撤）
│   │       │   │   ├── SessionLoadingSkeleton.kt · 会话装载骨架（2026-10-16 方案 A，Discord/Lody「shape without text」模式）：无缓存首切空窗的形状占位——几枚模拟对话节奏的灰底圆角条（surfaceContainerHigh 65% 主题槽随明暗、无文字无动效不闪）；内容到达由 ChatSessionSwitcher 内层 Crossfade 接管；缓存命中永不进（渐进管首次、缓存管回滚，§3.9 两环分工）；2026-10-24 增 contentTopInset（静态骨架不滚动，直接让开悬浮顶栏整条）
│   │       │   │   ├── MessageListScrollEffects.kt · 全部滚动副作用（2026-11-09 正向重写，弃 reverseLayout；详版 → 全账 §14）：①位置记录（isAtBottom overhang ≤ 8px 记 Bottom 哨兵，否则首可见消息 id + 偏移）②**跟随态 + 主动钉底**（同一效应同一读数口无竞态：Following 且无人碰屏且 overhang > 0.5px ⇒ 挂起式 scrollBy(overhang) 贴底、不进态机——增长/IME 不误判离底；手势/惯性/读位回带才喂 onOverhang 越带脱离/回带复跟；手指在屏未确认滚动不作数）③新消息（用户发送 = 显式回底 ⇒ follow() + scrollToItem(末)，JetChat resetScroll 同构；助手侧/程序化轮不拽人）④预取更早页（首可见 index ≤ 6 上升沿）；lastItemOverhangPx/isAtBottom 锚线数学 = 11-07 正向版九轮验证口径回迁；程序滚动统一口 scrollOrYield（挂起式让位手势）；**requestScrollToItem fire-and-forget 电平全链路退役；reverseLayout 聊天流式场景禁用**（底钉死 ⇒ item 内增长顶走读位，滚动侧补偿结构性晚一帧——2026-11-09 两帧振荡真机打回定谳）；IME 无独立补偿效应（视口缩 ⇒ 探出量增 ⇒ 同一口钉底）
│   │       │   │   ├── EventTriggerCard.kt · **事件触发卡（2026-11-04 DSH turn-trigger 对齐，#68）**：非用户来源唤醒消息（source≠user：定时/目标续跑/子代理回报/后台作业/外部调用）的渲染件——全宽通知条（图标 + 标题〔triggerTitleRes 按 source 映射，未知回落「事件触发」〕+ HH:mm + chevron），点开 RevealBox 原位展开正文（240dp 封顶内部滚动）；**二十一拍**：展开 = rememberReadingToken(active = open) 读位电平，流式期下一 chunk 不再把整列 Pin 拽走；表面走 foldedBox 槽（通知族卡，玻璃闸同盒头卡）；替代该消息行全部气泡 chrome（无操作/统计/朗读行）；**首现天然小**（一行，守 §3.9 首现）；@Preview 双卡示例
│   │       │   │   ├── MessageBubble.kt    · 按消息提供选择域、正文换肤、过程段、交付栏、操作与统计。
│   │       │   │   ├── MessageBodyBubble.kt · 用户正文气泡与内侧正文高度过渡。
│   │       │   │   ├── DisplaySkin.kt      · 异步显示换肤，思考全文按展开请求。正文换肤后预热解析产物，滚动窗口按显示键补热。
│   │       │   │   ├── DisplayRegexPartCache.kt · 逐 part 缓存显示脚本结果，可跳过折叠思考和不可换肤分片。
│   │       │   │   ├── DisplaySkinHandle.kt · 换肤上下文柄：ChatScreen 一次装配（remember(脚本表, 会话, 仓)）整树下发——脚本表 + 脚本指纹（一次算就整树复用）+ 会话键（null = 新聊天虚拟期只现算不落盘）+ 快照仓私有引用；recordSettled = 现算收尾记账入口（fresh → Entry，D4 降级产物剔除）；指纹是持久值 ⇒ 柄换新实例键照命中；displaySkinHandle 工厂装配
│   │       │   │   ├── DisplaySkinSnapshotStore.kt · 换肤快照磁盘仓（cacheDir/display_cache 每会话一 .skin.json，可再生缓存）：promote = 会话加载同程把条目提升进 L2（原文指纹 rawDigest 校验防新原文贴旧皮；kind/messageId 对不上即跳）⇒ 冷启动首帧即皮零正则；record = 主线程安全缓冲 + 2s 尾随去抖 flush（读-合-写 + temp/rename 原子写 + 写期间新到条目重排补轮）；条目帽 256/字节帽 4MB/文件帽 16（sweep 按 mtime，孤儿文件不再被读取触达由帽挤出）；坏文件当空（MineLog.w）；kotlinx.serialization DTO；**remove(sessionId) 会话删除联动清文件（2026-10-31）**
│   │       │   │   ├── DisplayRegexSlowListStore.kt · 慢脚本名单 SP 仓（display_regex_state/slow_scripts）：设备级持久——冷进程装配期同步载入 ⇒ 病态脚本零次执行（DisplayRegexTransformer.installSlowScriptStore 装配一次）
│   │       │   │   ├── MessageActions.kt   · 消息操作行及更多菜单。复制文本按操作准备，编辑以原始 parts 预填。
│   │       │   │   ├── MessageMoreSheet.kt · 消息「更多」底部面板（**复制显示文本〔条件项：显示层≠原文才露出〕** + 编辑/删除，三行走公共 `CardGroup` = 一个整块组，删除行图标与文字同染 error 红；**2026-11-13 dragHandle = null + InertSheetDragHandle 补位**——M3 默认把手按压发亮/长按 tooltip/点按收面板退役）+ 编辑对话框（输入框 = CursorFollowTextField 公共多行框，3~8 行）
│   │       │   │   ├── MessageDisplayConfig.kt · 消息渲染配置（渲染/展示开关（含 htmlEnabled=原生 HTML 白名单渲染，源自 PreferenceSettings.html；mermaidEnabled/richHtmlEnabled = 富内容 A/B 门〔T8 已接 preference.mermaid/richHtml，出厂双关〕，≠ htmlEnabled 各管各的）+ 用户/助手/模型身份，一次打包透传）；**2026-11-14 起住「按条取模型」的查表件 `MessageModelIndex`**（键 = message.modelId 库主键，另附 modelWireName 当前模型回落名）：身份字段 modelName 只作显示宏上下文，消息头真相改为按条查表——故意不重写 equals（引用判等），否则流式每帧一次全量 Map 深比较
│   │       │   │   ├── MessageHeader.kt    · 消息头部（头像 + 名 + 时间日期，assistant 二选一 / user 跟开关；头像统一 EntityIcon：assistant/user 用 entityAvatarStyle，模型 logo 用 SurfaceBright 圆底 + contentSize 内缩）；**模型头像/名称按本条 message.modelId 查 config.modelIndex**（2026-11-14 修「切模型把全部历史气泡统一改成当前模型」：旧写法恒读页面级 config.modelName）；图标匹配优先本条 wire 名，查不到才回落当前模型；⚠ AssistantHeaderAvatar 以 key(surging) 切瞬间重建整头像节点——item 缓存渲染下纯 clip 轮廓改不触发重绘，surging 完结那下终态轮廓不重建就永不上屏定格，重建首绘即须正确
│   │       │   │   ├── MessageStatsLine.kt · 消息统计行（2026-10-17 改版 → design/功能/统计栏改版/方案.md：两块各一枚图标 + 文字永不折行——[表盘] Nreq · tok/s 与 [知识库图标复用] Σtok · 缓存%，数据 = 本次生成累计；每块长按 280ms 浮窗〔块 1 模型/工具耗时·TTFT·TPS，块 2 缓存命中·未缓存输入·缓存读取·输出，松手即隐，Popup 独立窗层〕；落库不变量（2026-10-22 立约）：凡落库的生成回复 usage/stats 必写（provider 不回 = 真实 0 值）⇒ 两块无条件渲染、无隐藏分支；compactNumber/千分位 fullNumber/compactDuration 私有格式器（**MessageStatsLinePlaceholder 已删**：2026-11-11 拆占位令——统计行紧贴正文、统计没到不占位，首现长出）
│   │       │   │   ├── AssistantAvatar.kt  · 头像涌动形状钩子（rememberAvatarSurgeShape：生成中 Cookie6Sided 六瓣花边 3s/圈旋转；⚠ 回圆的上屏保证不在本函数而在 MessageHeader 的 key(surging) 节点重建——纯 clip outline 变更不触发重绘）
│   │       │   │   ├── GeneratingIndicator.kt · 生成中指示（#65 M2：flowNode 非空 = 流程 Run——转圈旁同排显示当前节点名，Row 定高 28dp 不改容器高度守 §3.9；**2026-11-12 重试态**：retryLabel 非空优先于 flowNode，文字用 textColors.danger——转圈时失败的请求必须让用户看见「正在重试 n/m · 原因」，否则就是一个哑转圈）
│   │       │   │   ├── RetryLabel.kt · **重试态文案拼装纯函数**（`retryLabel(attempt, maxAttempts, reason)` = 「正在重试 n/m · 原因」）；delayMs 有意不上屏（静置期间会立刻变成谎话）；颜色/排版归 GeneratingIndicator，本件零 Compose 依赖
│   │       │   │   ├── ReadingState.kt    · 读位计数：展开中的组件 token 集合；消费者 = 完成折盒延后（D2）+ **跟随脱离**（2026-11-09：isReading 上升沿 ⇒ FollowState.startDetached，读位 = 离底意图）；历史上是跟随系统核心闸门，随指令机器退役后又经读位两律回归（详版 → 全账 §13.4）
│   │       │   │   ├── ListTouchFlag.kt    · 触摸标志：任一指针在内容上按下 → touching=true，全部抬起 → false；纯被动观察（Initial pass、零消费、不与手势打架）；消费方 = MessageListBody 挂列表（扫残差现场闸）+ ReasoningContent 挂思考预览（内层尾钉按下即冻结）；修饰符销毁 finally 复位防粘死
│   │       │   │   ├── ListAnchor.kt       · 列表交互上报通道：followEpoch() 外层显式滚动世代（内层预览恢复跟尾，外→内唯一通道）+ beginReading/endReading 读位上报 → ReadingState（消费者 = 完成折盒延后 D2 + 跟随脱离〔2026-11-09 读位 = 离底意图〕）；rememberReadingToken 组合层自动成对 + DisposableEffect 兜底；collapseIntent/reportBubbleHeight/heightLanded 已随保底器/脉冲退役；LocalListAnchor 未 provide = null（@Preview / 弹层空转）
│   │       │   │   ├── MessagePartBlocksRenderer.kt · 思考/正文/附件分组渲染（2026-10-29 自 MessageBubble.kt **纯搬运**，该件加高度上报后 316 行撞 300 硬门）：`MessagePartBlocks` = 分组（remember renderParts）+ 块装箱接线（2026-11-04 DSH 对齐：流式恒不折全直显且 key 保块实例跨追加稳定 / 完成态全收只留最终正文 + 离场块 grace 350ms 缓收 + 取消即结算防悬挂双份 + **二十一拍首帧修复**：流式期 SideEffect 持续跟踪可见键集→完成拍组合期算全量 leavingKeys、盒子首帧 MutableTransitionState 入场、离场块与 inline 原序交叉渲染）+ 弹窗盒头卡懒渲染；**2026-11-08 起新渲染路径 BubbleParts 接管 MessageBubble（本件不再被主路径调用），保留待用户观感确认后统一退役**
│   │       │   │   ├── RichPerfProbe.kt · **P1 正文构建 / 富内容位图缓存测量仪表**（internal object，2026-10-18 十八拍滚动帧取证族拆除后跨项留用）：埋点 = 段耗时（纳秒入参）/ 事件计数；只写内存环形缓冲、滚动停止时 flush 汇总落盘（MineLog 汇点同步 append 会自造卡顿）；现役消费方 = MarkdownParseCache/MarkdownText（P1 正文构建）+ RichBitmapCache（T17）；滚动期帧间隔采集已随十八拍探针族退役
│   │       │   │   ├── BodyBuildProbe.kt · **P1 正文构建取证**（internal object，TODO(debug) 结案后删）：`buildAnnotatedString` 的专项账面 = 次数 / 合计 / 最大 + **形状**（节点·span·行内公式的累计与最大——一次 100 节点与一次 5 节点不是同一成本，只报均耗会掩盖）；独立于 RichPerfProbe（后者跨项留用，本类只服务 P1，且前者撞 300 行硬门）；产出即归零（与 flush 同拍）
│   │       │   │   ├── ChatScrollProbe.kt · **贴底首滑取证探针**（internal，标签 ChatScroll，随全局 ProbeGate；MineChatApp 静默名单已有本标签）：冷启动贴底→首次上滑「动一下→顿/跳→继续」对拍时间线——事件行统一 t=<elapsedMillis>，与 jank 帧（Choreographer 逐帧差分 Δ>24ms）毫秒对齐；**发射走内存环形缓冲（4000 行帽）+ 后台线程 250ms 批量落 MineLog**（logcat + files/logs/mine.log）——主线程只入队零盘 IO（MineLog 文件汇点为调用线程同步写盘，逐帧直发自造卡顿污染测量）；挂点 = MessageList（restore 现场 + ML 重组标记 + 锚线 padding 变化 + fab onClick）/ MessageListBody（jank 心跳 ChatScrollJankTickerHost + Body 重组标记）/ FollowState（mode 翻转）/ ListTouchFlag（touch down/up/reset）/ MessageListScrollEffects（pass 逐帧行 + PIN + newMsg回底 + 预取）/ MessageListItems（item 首组合）
│   │       │   │   ├── SavedScroll.kt      · 会话滚动位置记忆值（2026-11-08）：锚 = (anchorId, offset)——首可见消息 id + 项内偏移，跨分页窗口稳定（index 会随窗口增删漂移）；Bottom 贴底哨兵 = 空锚（离开在底 = 回来在底）；dataIndexOf(messages) 解析时间线下标（哨兵/失效 = null → 调用方按原点/新者先行处理）；寄存体见 SavedScrollStore，MessageList 记录/恢复
│   │       │   │   ├── SavedScrollStore.kt · 会话滚动位置寄存口：interface SavedScrollStore { get/set } 与 MutableMap 同形（MessageList 两行换实现零改动）；实现 SavedScrollRegistry（单例）＝内存表全量 + 磁盘只记最后所在会话——仅写入会话==当前会话才写、400ms 尾随去抖、切走即取消在飞写、协程跑宿主 scope；构造期同步读最后位置入内存表（⚠ 必须先于任何组合，否则首帧被钉底）；磁盘口以 lambda 注入（JVM 可测）+ **remove(sessionId)（删会话丢内存位置/取消在飞写，2026-10-31）**
│   │       │   │   ├── JumpToBottomFab.kt  · 「回到底部」悬浮 FAB（脱离淡入缩放浮现；点击回调由 MessageList 直连 scrollToItem(0) + followEpoch++（内层预览恢复跟尾）；显隐 = 脱离跟随态——流式增长的瞬时离底不点亮它）
│   │       │   │   └── parts/             · 内容块（分段渲染）
│   │       │   │       ├── MessagePartBlocks.kt · 连续过程分片合段、工具回显图配对及卡序号映射。
│   │       │   │       ├── MessageFold.kt     · 块装箱折叠策略（2026-10-17 三拍立项 → 方案.md〔冻结〕；**2026-11-04 DSH turn-process 语义对齐修订**，用户拍板「该删就删」——块数阈值全撤）：纯派生态不落库——**流式态恒不折**（过程块全直显 = DSH 详细档活轮行为）+ **完成态全收只保最终正文**〔= DSH 的 answer：无 tool-call 的最终内容步；无正文不保底，纯链/中断任务照收，气泡只剩盒头卡〕+ 粘性块〔Image/Document/Summary〕永不进盒保序 + 无块数门槛（单思考链也折，唯一免折 = 盒空）；FoldResult 盒/内联/boxAt 插位/三项计数 + foldKey 稳定键（链块取首步身份、流式尾步增长不变）；9 例单测
│   │       │   │       ├── FoldedBoxCard.kt   · 盒头卡 + 弹窗（块装箱 UI）：一行摘要卡「已收起 N 块 · 思考 a · 工具 b · 正文 c」点击开 Dialog——项头轻渲染、**点开项才组合真内容**（渲染级懒加载，复用 ThinkingBlock/AssistantBodyBubble）；盒头卡走 surface 收口（foldedBox 槽，玻璃闸开 = 真·毛玻璃）；弹窗 = 独立窗口，壳与内部全部噪点颗粒（foldedBoxDialog 槽 + 局部 config 掐 hazeState，**窗口层不采样**——跨窗 haze 采样降级观感错位，ui-rules §3.11 事实注）；弹窗高度动态（`heightIn(max=屏高×0.78)`+Column+verticalScroll；**窗口解耦**：Dialog 窗口恒为封顶高度（透明区不占视觉）+ 圆角卡窗口内自适应——逐帧 ViewRootImpl.relayoutWindow 根治，动态高度观感保留）；头列表弃 Lazy 回收换普通 Column——LazyColumn 有界约束只会撑满 max；PartBlockItem 共享块渲染器（内联/弹窗/grace 离场三处同源）
│   │       │   │       ├── RevealBox.kt        · 折叠内容高度过渡，可在收起停稳后释放组合并保存可恢复状态。
│   │       │   │       ├── TextPart.kt           · 正文块（Markdown 渲染入口，透传 markdown/latex/html 三开关）
│   │       │   │       ├── NativeSearchSources.kt · 内置搜索来源和 Gemini 现场结果展示
│   │       │   │       ├── InlineSearchCitations.kt · OpenAI 引用的显示态行内投影
│   │       │   │       ├── ReplyImageAttachment.kt · 自动配图末尾显示与增长动画。
│   │       │   │       ├── BubbleParts.kt       · **新消息体渲染器（2026-11-08 拍板，过渡态）**：助手 = 唯一外壳气泡（assistantBubble 槽）装全部——过程段 → ProcessFoldRow、正文 TextPart 直排（无二级气泡）、Image/Document/Summary 照旧分派、Deliverable 不进消息流（交付栏统一渲染）、**A2ui → A2uiCard（M2：宿主在此经寄存表取用（M2.1：出屏不销毁回屏复用）+ collectOnce 单点 + 下传——仅含 A2ui part 的消息才建）**；**外壳 Column 零高度动画（2026-11-08 空白根治，探针实锤外壳弹簧追 3000px/s 缩速必有 30~101px 滞后）——恒等内容高，追尾空白物理上不存在；流式平滑下移正文块**（Text 分支 TextPart 自挂 animateContentSize = 旧 AssistantBodyBubble 弹簧位置）；用户消息逐块走旧分派 PartBlockItem 原样保留；旧渲染路径（MessagePartBlocksRenderer/ThinkingBlock/FoldedBoxCard/MessageFold）**保留待用户观感确认后统一退役**
│   │       │   │       ├── FlowProcessRow.kt · 回复内默认折叠的流程过程与子代理状态。
│   │       │   │       ├── ProcessFoldRow.kt    · 过程段状态标题与展开入口，按需配对步骤，运行透明度由图层读取。
│   │       │   │       ├── ProcessFoldSteps.kt  · 思考与工具二级折叠，按需读取思考全文，异步解析工具 diff。
│   │       │   │       ├── DeliverableBar.kt    · **交付栏（2026-11-08 拍板）**：气泡下方、正文与操作行之间的单行胶囊带——只装文件不装图片、仅一行不换行、多条 LazyRow 横滑、点击 FileProvider ACTION_VIEW 打开；空集零占位；表面随「显示消息气泡」门；旧消息流交付卡保留待统一退役
│   │       │   │       ├── A2uiCardHost.kt · **A2UI 消息级渲染宿主（2026-11-12 M2 跨块编排根基）**：一条消息共享一个 processor（M2.1 修复：住 A2uiCardHostRegistry 进程级寄存表 messageId→host 访问序 LRU 32——出屏不销毁、回屏原样复用〔状态不回炉 + 首帧全高零弹跳〕；applicationContext 入宿主；collectOnce 闸已随 M2.7 退役——收集循环住宿主自己的进程级 scope（init 即启动，官方契约：collectMessages finally 会清空全部面，绝不能挂组合域）；LRU 逐出前 dispose() 释放）+ owner 归属账本（surfaceId→partIndex，各卡只画自己块建的面；**M2.5：值仍是当前绝对下标，各卡每次组合幂等重登记——下标漂移自愈**）+ fed/fedEnvelopes 投喂游标与快照 + rejected 降级账本（**M2.5：三者键 = A2ui 卡序号，不得用绝对 partIndex**——落库丢空白分片会让下标前移，旧账本对不上新下标 ⇒ 重复 createSurface 被拒 ⇒ 回 home/退出重进后卡消失）+ restartEpoch 段重启纪元；regenerate = 新版本行新 id = 新宿主自然重建；插话段重启 = 信封前缀对拍 → resetForRestart() 删旧面清账本全体重喂；拦截器 = A2uiActionInterceptor 官方点（点击 → A2uiActionBus）；basicCatalog 媒体三桩 + **tabs 换自研 `MineChatA2uiTabs`（M2.9 注入点本就存在）** + Functions(context)〔openUrl 已真开〕
│   │       │   │       ├── A2uiTabs.kt       · **A2UI Tabs 渲染器（2026-11-14 M2.9，唯一自研 catalog 组件，`[MineChat patch]`）**：替换官方 `MaterialA2uiBasicCatalogV1Tabs`——**病根**（官方 alpha02 反汇编实证）= 官方走**固定** `PrimaryTabRow` 把卡片宽**等分给每个 tab**，叠标题 `maxLines=1 + softWrap=false + Ellipsis` ⇒ 窄卡每格 ~45dp、5 个标题全砍成「…」（卡宽本身没写死，= 气泡可用宽）；**修 = 只换容器** `PrimaryScrollableTabRow`（每 tab 自然宽 + 超宽**横向拖动**，`edgePadding=0` 与正文左缘对齐），标题仍单行但不再被等分挤扁，**面板内容照旧往下无限延伸（纵向零改动）**；选中态 rememberSaveable + `a2uiTabIndex(raw,size)` 越界钳制（换面 tabs 变短不钳 = IndexOutOfBounds）+ AnimatedContent 三态转场（220ms 淡入淡出）+ 自绘 Loading/Error 占位（官方 `MaterialA2uiDefaults`/`a2uiAccessibility` 是 Kotlin `internal`，跨模块不可用）；**`TypedContent` 是扩展接收者签名**（`override fun A2uiComponentScope.TypedContent(...)`，按 javap 普通参数抄必报 overrides nothing）；**淘汰条件 = 官方改可滚动即整删 + 撤 basicCatalog 那一行**
│   │       │   │       ├── A2uiTextField.kt  · **A2UI TextField 渲染器（`[MineChat patch]`）**：替换官方 `MaterialA2uiBasicCatalogV1TextField`，卡内输入框派发公共 `EditorTextField`（单行/多行同一件、与全 App 同圆角同配色）；语义照官方：`variant` LongText→12 行封顶内滚 / Number→数字键盘 / Obscured→密码遮蔽，`checks` 与 `validationRegexp` → `isError`+`supportingText`（空串不跳 regexp）；`a2uiKeyboardType`/`a2uiFieldError` 为纯函数（JVM 8 例）；淘汰条件 = 官方开放 TextField 样式注入即整删 + 撤 basicCatalog 那一行
│   │       │   │       ├── A2uiCard.kt        · **A2UI 卡片渲染（2026-11-12 迁入，方案档案 D4）**：占位（块开无已闭合信封 = 固定小占位行）/渐进（信封逐个闭合逐个投喂——fed 游标只喂新到者，卡片原地长出——animateContentSize（**M2.3：高度帽已撤——用户裁定写多高渲染多高；List 崩溃改由映射层纵向 List→Column 改写根治，见 A2uiEnvelopeMapper 行**） **仅流式增长期挂，完成态零动画**〔M2.1：回屏重入挂动画 = LazyColumn 锚点被 0→全高弹簧顶出「滑一半弹回」〕）/降级（流断未闭合或信封被拒 = 原文源码块，半截落库语义）；partIndex 标渲染归属 + **ordinal 标账本身份（M2.5：账本按 A2ui 卡序号记账——绝对 partIndex 会因落库丢空白分片而漂移；owner 每次组合幂等重登记）** + **A2uiShell 卡壳（M2.6：CodeBlock 槽表面同款——颗粒/描边/毛玻璃受设置开关控制同消息，卡本体/占位/降级块三处全吃；M2.8 官方 Card 容器透壳——壳内 surface/outline 两槽改透明，不透明容器不再盖死玻璃壳，组件色原样；hazeState 经 config 下传）**（M2：宿主 A2uiCardHost 由 BubbleParts 经寄存表取用，投喂键挂 restartEpoch——插话段重启全体重喂）；processor/投喂/归属全在宿主，本件只做占位/渐进/降级三态分派与 owner 过滤渲染
│   │       │   │       ├── A2uiEnvelopeMapper.kt · 信封（规范 JSON 串）→ 协议消息对象：渲染前最后一跳（androidx 的 A2uiJsonMessageParser 需自供 A2uiJsonReader 实现〔alpha02 无默认件〕，愈合器产物已是规范 JSON——kotlinx 解析直映更薄）；解析失败 = 该信封被拒（卡片降级）；{"path"} 绑定原样保留为 Map；**纵向 List → Column 映射改写（M2.3 崩溃终刀：官方 List(vertical)=LazyColumn 源码实证，children/align 同构、direction 剥除——零限高零崩全量平铺；横向不动）+ healChoicePicker 字面愈合（M2.4：纯字符串 options 升 {label,value}、单字符串 value 包数组——path 绑定不猜）**
│   │       │   │       ├── ThinkingBlock.kt      · 思考块（隐藏步骤段显隐 = **RevealBox** 裁剪揭示〔2026-10-18 六拍换药：AnimatedVisibility 尺寸动画逐帧变约束重测是卡顿源，观感不变——展开被容器一寸寸露出、收起被挡掉、关完才不渲染〕；外观走表面风格槽 thinking；步骤分派私件 StepItem〔r2：按 ChainStep 分派——思考/工具〔带回显图传 ToolStep〕/无主图兜底 ImageAttachment〕；折叠窗口按 pairToolImages 渲染步计数〔图不渲染时间线行 ⇒ 不占步数，「再显示 N 步」与可见行严格一致〕；**流式展开取证挂点已拆**〔2026-10-18 十八拍结案〕；展开交互先上报读位意图〔2026-11-04 二十一拍改 rememberReadingToken：用户点开/收起成对 begin/end，观察器①②与意图④全让路；默认展开 autoCollapse=false 不误计〕）
│   │       │   │       ├── ThinkingStepRow.kt    · 时间线步骤行，显示图标、标题、补充信息与可折叠详情。
│   │       │   │       ├── ReasoningContent.kt   · 思考正文（2026-11-04 二十一拍自 ReasoningStep.kt 拆出守 300 硬门）：预览态底部渐变淡出 + 限高 100dp + 可滚动；预览内容挂 trackListTouch 供尾钉「按下即冻结」电平；展开态不钳、animateContentSize 在 Surface 内侧
│   │       │   │       ├── ReasoningPreviewTailPin.kt · 预览尾钉（内层思考预览独立小容器的跟尾系统，自包含保留）：手势期任一后向帧即脱离尾钉（增长期间不钉、随便读）、滚回尾部（距尾 ≤ previewTailBand 24dp）静止即恢复钉；脱离态写调用方 detached（启动只读、收尾绝不抹平）；判定/执行分离（判定只投 CONFLATED 目标，执行在 scroll{} 拿锁后复查）；外层显式回底经 ListAnchor.followEpoch 通知恢复跟尾（外→内唯一通道）
│   │       │   │       ├── ReasoningStep.kt      · 推理步骤（灯泡图标/标题三分支/右侧耗时三私件）：预览钳制闩锁（手动收起不钳全量起收、自动收起保持钳）；生成中自动预览、结束自动收起（previewDetached 时不收）；手动展开/内层被划走 = rememberReadingToken 读位（供折盒延后）；预览尾钉拆 ReasoningPreviewTailPin、正文拆 ReasoningContent.kt；2026-11-05 重构：RenderCommitTick 打点与 collapseIntent 收缩意图上报已随指令机器退役
│   │       │   │       ├── ToolStep.kt           · 工具步骤（icon/label lambda 为 ToolStepIcon/ToolStepLabel 私件，呼吸动画取值留本件——**十五拍 C 路根治：alpha 以 `State<Float>` 不读值 + 全行 `graphicsLayer { alpha = …value }`（layer 块内读 = 只失效该层重绘、每 vsync 零重组；旧组合态读 = 2~4 次/帧重组，帧实测流式 worst 帧共犯）**，完成后恒 1f 静态；行尾 diff 徽章 `+N −M`〔extra 槽 = ToolDiffBadge，running 态无 arguments 不渲染〕；详情面板两档化 Hidden/Expanded〔回显图异步长高不塌缩〕：变更预览〔workenv 四件红绿块 → ToolDiff.kt〕置顶 + 请求参数 + 响应内容 + 回显图〔r2：pairToolImages 配对，与用户发图同款 ImageAttachment〕，时间线不独立成块，有内容即 expandable；分区壳唯一同形容器 ToolSection〔r1 泛化 content: @Composable——标题样式/间距单点〕+ ToolJsonSection 薄壳〔JSON 段专用〕；**2026-10-23 两分区件拆出 ToolResultSections.kt**（本文件曾触 300 硬门））
│   │       │   │       ├── ToolResultSections.kt   · 工具详情弹层分区件（自 ToolStep.kt 拆出）：ToolSection（分区壳）+ ToolJsonSection（**异步美化**：produceState + Default，超 ToolPrettifyMaxChars 直接铺原文；**分行分段**：首帧只铺第一页 + BodyLoadMoreRow 续加载一屏半内预取；长按复制仍拿整段 `copyText`）+ prettifyJson
│   │       │   │       ├── ToolResultPaging.kt     · 工具文本分行分段策略（纯函数 JVM 可测）：toolLineOffsets（行起始表含末位）/ 页 = 300 行或 2 万字符取先到 / 单行永不拆页 / 启用门槛 2 万字符 / 美化门槛 20 万字符
│   │       │   │       ├── ToolDiff.kt           · 识别支持的工具并解码参数，产出截断的差异内容和完整计数。
│   │       │   │       ├── ToolDiffBlock.kt       · 工具 diff 渲染件（同方案）：ToolDiffBlock 红绿行块——全宽背景 + 行首 +/- 符号 + 等宽 12sp/16sp + 横向滚动〔IntrinsicSize.Max 钉列宽防锯齿〕，容器复用 codeBlock 风格槽同质感同圆角，长按复制〔「已复制」绿条通道对齐代码块〕，截断尾注 + 覆盖写标注（Kind 派生）；DiffLineRow 行件自管色（按行种类读红绿档，调用点零颜色知识）；ToolDiffBadge 行尾徽章（labelSmall 染色、零值省略、不撑行高）；配色 = ExtendColors 红绿档 slot1 底 + slot8 字〔明暗同索引对称，零新增色板〕）
│   │       │   │       ├── CloudImageAttachment.kt · 云图预览、续签、本机保存和导出入口。
│   │       │   │       ├── ImageBase64Export.kt · 系统文件选择及流式 Base64 导出。
│   │       │   │       ├── AttachmentContent.kt    · 附件渲染（图片等比铺开 + 文件卡片；气泡图 Coil model 经 localPathOf 解码——裸剥前缀会裂转义扩展名图；**尺寸预定 2026-10-18 跳变修**：AsyncImage 解码前零高 = 内容事后长出可见跳动，本地文件 BitmapFactory 只解 bounds（亚毫秒）+ LruMap 64 路径缓存拿宽高比先 aspectRatio 占位，首帧即最终高度，探不到退原行为）
│   │       │   │       ├── SummaryBlock.kt     · 压缩摘要卡（方案 → design/功能/上下文压缩/方案.md）：只读卡片——Settings_ContextCompress 图标 +「上下文摘要」+ ≈N token（estimateTokens 现算）+ 右箭头展开收起（rememberSaveable；二十一拍展开 = rememberReadingToken(active = expanded && userToggled)，流式期不被下一 chunk 拽走；userToggled 防进程重启后把恢复的展开态误当读位），hint 恒显，展开后 TextPart 渲染摘要正文（三开关与气泡同源；外观走表面风格槽 summary）；⚠ 永不接删除等写操作（parent_id CASCADE 连带删整段下游 = 唯一丢用户数据处，见 MessageActions 特判）
│   │       │   │       ├── ChatPartsDimens.kt    · 内容块共享尺寸
│   │       │   │       └── richtext/            · 富文本渲染
│   │       │   │           ├── MarkdownText.kt       · 缓存命中首帧直显，冷正文异步加载，流式合并待处理版本，按块派发与分页。
│   │       │   │           ├── BodyPaging.kt         · 按源字符数或顶层块数启用正文分页，每页按块数和字符预算推进。
│   │       │   │           ├── BodyLoadMoreRow.kt     · 正文「… 还有 N 段（点击加载）」行：点击铺下一批 + 进入视口下方一屏半内自动预取（`remember(remainingBlocks)` 重置预取闸，只追加不重建）
│   │       │   │           ├── BodyStreamingLocal.kt · `LocalBodyStreaming`（compositionLocal，MessageBubble 就地 provide）：正文分段只在落定后启用——流式期尾巴在长，藏尾无收益且会「收尾瞬间塌回首屏」
│   │       │   │           ├── MessageSurfaceLocal.kt · `LocalMessageSurfaceVisible` + `SurfaceStyle.respectMessageSurface()`：「显示消息气泡」在消息内**全部表面**上的统一作用点（MessageBubble provide config.messageBubble）；门关 = `untinted()`（玻璃转无色玻璃 / 颗粒平涂转完全隐身），组件签名零改动；**独立窗口（盒子弹窗/工具面板）必须重设为 true**，自绘面（不走 surface 收口的富内容卡/文件附件）须单独读门 —— 详见 design/功能/消息气泡显隐/方案.md
│   │       │   │           ├── MarkdownBlocks.kt     · 块级渲染实现（MarkdownText.kt 配套）：MarkdownTagBlock（单图检测 → style 经 ProvideTextStyle 成子树默认 → TagDispatch）/ 标题（继承样式 + text-align）/ 列表（li 内行内 run 合并，#40：纯空白 run 整段丢弃 + 边缘 trim，见 HtmlWhitespace.runNodes；**间距两档**：松散〔项间空行⇒GFM 包 p〕=12dp、紧凑=4dp，项内子块同档）/ 代码块元素 → **MarkdownCodeBlocks.kt**（2026-10-11 拆出守 300 硬门）/ p 兜底共用 styleTextAlign 对齐 / 未知标签含块级子走容器分派（hasBlockChildren）/ details 折叠卡 / 引用体子块 spacedBy(12dp) / **hr 素线**（呼吸位由 spacedBy 供给）；围栏日志加 DEBUG 闸
│   │       │   │           ├── MarkdownCodeBlocks.kt  · 提取围栏语言、源码、代码预览并决定源码卡或富内容路由。
│   │       │   │           ├── MarkdownHtmlContainer.kt · 原生 HTML 块容器（与 MarkdownBlocks.kt 配套）：HtmlContainerTags（div/section 族 9 个）+ HtmlDispatchBlockTags（可独立成块标签全集，混排分派与兜底判定共用）+ hasBlockChildren 纯函数（JVM 可测）+ HtmlBlockContainer（混排内容按行内 run 合并 + 块级子递归分派，style text-align 两路生效；#40：flushInline 纯空白 run 整段丢弃 + 边缘 trim（HtmlWhitespace.runNodes），Paragraph 侧 trimEdges 关闭防双扣；**子块 spacedBy(12dp)**）
│   │       │   │           ├── MarkdownDetails.kt    · <details>+<summary> 折叠卡：detailsParts 拆解（首 summary = 标题 / open = 默认展开 / 余归折叠体）+ 折叠卡 Composable（箭头旋转 + rememberSaveable + animateContentSize，外观与折叠动画对齐思考卡；**二十一拍**：用户点开才计读位电平〔rememberReadingToken(active = expanded && userToggled)〕，openByDefault 不误计；折叠体可递归嵌套块，**子块 spacedBy(12dp)** #40），外观走表面风格槽 details（同代码块），仅 htmlEnabled 进入、关则剥壳；标题行 DetailsHeaderRow 私件
│   │       │   │           ├── MarkdownInline.kt     · 行内**分段与分派**（2026-11-01 拆出文本构建守 300 硬门）：DOM inline 节点 → 单条 AnnotatedString（粗斜体/删除线/行内代码/链接/数学占位）；#40 HTML 空白语义：文本节点 = **collapseText(wholeText)**（换行保真：\n=换行永不折空格、2+ \n 封顶 1 空行、纯空格 run 折 1；DOM wholeText 仍逐字=守恒/导出真相）、br=append('\n') 永生；Paragraph 入口带**边缘 trim**（HtmlWhitespace.trimEdges，flush 场景 trimEdges=false 防双扣）；htmlEnabled 白名单行内 HTML 带样式渲染、余剥壳；splitByImages 按顶层 img 切段（升块级 MarkdownImageBlock，appendInline 保 alt 兜底；分段列 4dp）；测量器与文本构建同住 MarkdownParagraphText.kt（屏级共享 LocalLatexMeasurer 优先，Preview 回落自建）
│   │       │   │           ├── MarkdownParagraphText.kt · 行内文本**构建**（2026-11-01 自 MarkdownInline.kt 拆出，滚动卡顿治理第 4 层）：`InlineParagraphText` = DOM 行内节点 → `buildAnnotatedString`（appendInline：粗斜体/删除线/行内代码/链接/br/公式占位/HTML 白名单 SizedSpan），产物经 `RichInlineCache` 组合外记忆化（`RenderedParagraph` 只读、公式占位表同代）；`BodyBuildProbe` 计数因之=「真实重建次数」；大段（>4096 字）挂 `traceLargeTextMeasure`
│   │       │   │           ├── RichNodeIndex.kt       · **段落记忆化键的承重件**（2026-11-01）：单产物内节点身份序号表（`IdentityHashMap<Node,Int>`，按需分配）+ 进程级单调 `generation`；住在 `MarkdownArtifact` 里随 LRU 逐出 ⇒ 同一产物跨重组/跨 item 回收世代不变（缓存可命中）、重解析即新世代（整体失效）；`LocalRichNodeIndex` 由 MarkdownText 逐产物 provide，默认值仅供 Preview/单测
│   │       │   │           ├── RichInlineCache.kt     · 段落构建结果**组合外** LRU（2026-11-01，第 4 层）：`SynchronizedLruCache<InlineCacheKey, RenderedParagraph>(256)`；键 = 世代 / 序号折叠 / 公式表 / htmlEnabled / TextStyle / 字色 / 3 结构色 / 背景明度 / 测量器（identity）；选组合外而非 remember 的两个理由 = 表格两槽位是两个 Composition、LazyColumn 回收后滚回是新组合——正是症状现场；value 不可变、可跨线程读
│   │       │   │           ├── HtmlStyleExtractor.kt · ST `encodeStyleTags` 对等物（**字符串阶段先摘**，解析器不得有机会吞）：闭合 `<style>` 提 CSS 并整段摘除（非贪婪）/ 闭合 `<script>` 连内容剔（DOMPurify 行为）/ **未闭合只摘标签、内容留正文**（守「绝不丢正文」）⇒ ExtractedMarkup(html, css, anomalies)
│   │       │   │           ├── HtmlDisplaySanitizer.kt · 显示端清洗（ST `DOMPurify.sanitize` KEEP_CONTENT 等价，台账 #33 问题二）：head 子节点前移进 body / style·script 兜底（未闭合区**显式转文本**——DataNode 内容渲染器不迭代）/ 渲染不认的标签剥壳留文本 / **不碰任何空白字符**（#40：DOM=源真相，折叠与 trim 全在渲染层 HtmlWhitespace 完成）/ **文本守恒兜底**（应可见−可视 > 300 且可视不足 1/3 ⇒ fallback，调用方换纯文本文档）；产出 SanitizedDisplay(css / expectedText / visibleText / anomalies / fallback)
│   │       │   │           ├── HtmlWhitespace.kt     · HTML 空白语义结算（全局 #40，2026-10-16；**DOM 不被改写**，折叠全在渲染层、换副本）：用户裁定「跟 MT 管理器一样」+ 真机修正「换行是内容」；#39 修对的三样保留（br 永生 / markdown 软换行→br 管线不动 / 守恒不吞字），终态语义：**行内换行保真**（collapseText：1 个 \n=1 换行永不折空格〔text() 折 \n = #38 原 bug，真机当日修正〕、2+ \n 封顶 1 空行、纯空格 run 折 1）+ **纯空白节点不渲染** + **边缘 trim 且穿入未知行内元素**（trimEdge 边界向内走：折空 T 跳过、裸 summary 类标签深克隆削其内部首/末 T〔test-mc.md 病灶〕、块级子/br/img/代码族止步）+ **块距全走样式**（根/容器/引用/折叠体 12dp、列表松 12/紧 4、hr 素线）；runNodes = 空白 run 丢弃 + trimEdges；trimEdges（Paragraph 入口默认，flush 场景关闭防双扣）/ collapseText（行内折算，生产表达式）
│   │       │   │           ├── HtmlStyle.kt          · HTML CSS 内联样式子集（纯数据 JVM 可测）：style 白名单七属性 + #hex 3/4/6/8 位（8 位重排为 AARRGGBB）与约 40 具名色（rgb()/hsl() 回落继承色）+ font-size 多单位换算 + WCAG 暗色校正（低对比硬编码色向白/黑小步混色保色相，带背景色则以自身背景计算）+ blockSpanStyle/styleTextAlign 块级入口 → SpanStyle
│   │       │   │           ├── MarkdownCodeBlock.kt  · 代码预览、高亮和完整查看器，支持复制全量源码。
│   │       │   │           ├── CodeViewer.kt     · **完整代码查看器（2026-11-09 P0）**：>50 行代码块的全屏阅读面——Dialog 全屏不占路由、壳走 FoldedBoxDialog 槽（独立窗口恒颗粒 §3.11）、标题行（语言·行数 + 复制全量〔ClipboardManager + Snackbar 回音〕+ 关闭）、行号列固定 + 代码横滚共用一条纵滚（等宽同 lineHeight 逐行对齐）、着色复用 rememberHighlightedAsync；v1 = 显示/滚动/复制，查找/换行开关后补
│   │       │   │           ├── CodeHighlightText.kt  · 高亮渲染层：唯一组合入口 rememberHighlightedAsync（异步化：缓存命中/空串/超长 = 同步终值零闪烁，未命中先纯文本占位、Default 侧补色，三层退化不变；去抖：增长期至多每 250ms 刷一版追踪 + 稳定 50ms 出终版——两档判据 = 距上次 tokenize ≥250ms 立即刷、否则 delay(50) 被键变更取消即零 tokenize；上限 = 50000〔2026-11-08 自 8192 抬升：tokenize/建串恒在 Default 后台，上限只护怪物块的布局/内存；撤分页后整块超限曾连坐着色消失〕，lastTokenizeAt = 无键 remember 计时器跨 code 变更存活）+ token→AnnotatedString（Plain append、Styled withStyle）+ styleForScopeTier（scope 父回退、耗尽 fallback）+ styleForScope（scope→SpanStyle）→ 结果经 HighlightCache（线程安全）；引擎单例 = 文件级 by lazy
│   │       │   │           ├── HighlightCache.kt     · 高亮结果出组合 LRU 缓存（与 MarkdownParseCache 同走 core:model 的 SynchronizedLruCache 原语）：键 = (代码, 语言, 调色板)，值 = AnnotatedString，MAX_ENTRIES=128（2.5 页代码块量级，2026-10-14 自 32 扩容；access-order 与单锁都在原语内）；⚠ 键含整张调色板而非 isDark——调色板 fallback 槽位取当前主题 onSurface，仅明暗分桶会串色；解决 LazyColumn 离屏回收后回滚主线程冷重算
│   │       │   │           ├── MarkdownImageBlock.kt · 块级图片（外框走表面风格槽 imageBlock 同代码块 + Coil SubcomposeAsyncImage：loading = 160dp 定高 ShimmerBox 占位、failure = 居中 Composer_Image 图标——无占位则 painter 尺寸未知外框塌成扁条；整框点击 → ImagePreviewDialog 全屏预览）；Coil 图体为 ImageBlockAsyncImage 私件、框壳留本件
│   │       │   │           ├── ImagePreviewDialog.kt  · 图片全屏预览对话框（纯黑全屏 Dialog 不占根：可缩放图 + 单击关闭 + 右上关闭钮 + 底部居中下载钮（图标 = Chat_TokenOut）；保存中转圈进度防连点；API 26–28 需先 WRITE_EXTERNAL_STORAGE；结果 Toast 提示）
│   │       │   │           ├── ZoomablePreviewImage.kt · 可缩放预览图（Fit 黑底 + 双指捏合 1x–5x + 放大后拖动平移·钳制图缘不出视口 + 双击以点击点为中心 2.5x↔回 1x；pan 本地坐标乘回屏幕像素图跟手；加载中=白圈进度、失败=Composer_Image 图标）
│   │       │   │           ├── ImageSaver.kt          · 图片下载存相册（Pictures/MineChat：三源 http(s) 浏览器 UA 直下 / data: base64 / content://·file: resolver，原始字节不转码；API 29+ IS_PENDING 两段式免权限、26–28 公共目录直写 + DATA 列索引；文件名 URL 末段清洗·data: 时间戳；全异常吞掉返 false 绝不崩 + 每处吞失败落 MineLog.w（TAG=ImageSaver，标出在哪一步 + src 截断 120 字））
│   │       │   │           ├── MarkdownTable.kt      · 消费表格模型，按自然列宽和实际列宽完成单元格布局。
│   │       │   │           ├── MarkdownMath.kt       · GFM 风味覆盖（段内 EOL→<br />，对齐 ST breaks:true）+ 数学抽取（$$/$ → 占位符；**2026-11-09 边界修复**：$…$ 三条件 = 开$后非空白+内容尾非空白+闭$后不跟$/数字〔$5…$10 货币不误抽，$x$2 取舍退化〕+ \$ 转义奇偶判定 + CODE_REGEX 补~~~围栏与流式半围栏护串尾；缩进代码块不设防 = 已知取舍；vendored MathParser 同日自 GFM 解析链摘挂，本预抽取 = 公式定位唯一路径）+ 行内占位合并（appendMathAware/appendMathInline：LatexInlineMeasurer 同源测量，失败 null → 字面回退不静默吞）+ holdTrailingHalfTag 流式半截标签防闪（入口截尾未闭合标签片段，防 jsoup 自动补全闪一帧；裸 <、a<b、<中文不误伤）+ **protectFenceLines 围栏行保护**（2026-10-12，见 MarkdownFenceProtect.kt）；解析日志加 DEBUG 闸
│   │       │   │           ├── MarkdownFenceProtect.kt · 围栏行保护（2026-10-12 真机实证根修 + 变体扫描补严）：CommonMark HTML 块（type 6 名册〔允许同行还有内容，如 `<div>x</div>`〕/ type 7 任意标签独占一行）**止于空行**，块内一切都是裸 HTML ⇒ 紧随的 ```html 围栏行被吞、**围栏从未开启 ⇒ 整份 HTML 没被装进代码块**（真机形态 `…\n</maintext>\n```html\n<!DOCTYPE html>…`：文档头/yaml 段留在块外 ⇒ **前段纯文本 + 无语言缩进代码块 + 尾围栏字面量**，日志 `top=[maintext,pre] lang=[] head=[</script>…]`）——治法 = 行级单遍，HTML 块态下遇缩进 ≤3 的围栏行先补空行再放行（纯结构操作，围栏本就可打断段落 ⇒ 对既有正确内容零影响；判定前 trimEnd 吸收行尾空格/CRLF）；围栏内 / 未闭合 raw-text（script/style/pre/textarea）内一律原样透传；**覆盖 = 「止于空行」的 type 6/7 全部成因**（真机案即此；未闭合 raw-text 属人工构造、不臆造闭合标签）；纯函数、JVM 可测（MarkdownFenceProtectTest + FenceProtectVariantProbe 30 余变体扫描）
│   │       │   │           ├── MarkdownParseCache.kt · 后台准备只读 DOM、代码及表格模型与分页元数据。同键合并，主线程只读 LRU。
│   │       │   │           ├── MarkdownPreheat.kt  · 后台预热首屏窗口并依窗口顺序补热正文和摘要。
│   │       │   │           ├── MathText.kt           · 公式渲染薄壳（委托 core:renderengine 适配层 LatexFormula = huarangmeng/latex 引擎）
│   │       │   │           ├── MathBlock.kt          · 块公式（居中 + 横向滚动）
│   │       │   │           └── richcontent/         · 富内容渲染（快照+激活，方案 → design/功能/富内容渲染/方案.md；D17 全归 feature:chat）
│   │       │   │               ├── RichContentModels.kt · 协调器数据契约（纯 JVM）：RichBlockId/RichRenderSpec（缓存键原料）/RichSnapshotPayload（Svg|Raster + aspectRatio = 定高唯一依据）/RichActivation 族/RichBlockState/RichRenderEngine（render 带 document = 定格实载文档）/RichRenderJob/renderWidthBucket 宽度桶/captureHeightPx 一屏截高
│   │       │   │               ├── RichContentMemoryGate.kt · **内存压力公共门**（T13：app 壳 onTrimMemory 转发进来；宿主 init 自注册——不对 Koin 解析〔解析即建实例反破惰性〕；未装配 = 无可释放 = 零动作；阶梯本体在宿主 onTrimMemory）
│   │       │   │               ├── RichContentRoute.kt · 路由判定（§3.2 纯函数 JVM 可测）：normalize（html/htm→html、mermaid→mermaid、其余 null 不路由）+ decide（A 门 mermaidEnabled / B 门 richHtmlEnabled 互相独立〔坑点 #15〕；关或未知语言 → PlainCode 照旧源码卡；协调器可用性与块序号缺位的降级归调用侧）——ToolStep 复用 MarkdownCodeBlock 不经此路由（待裁 #7）
│   │       │   │               ├── RichContentLocals.kt · 组合局部穿线（LocalListAnchor 先例，不捅穿 TextPart→MarkdownText 五层参数链）：LocalRichContentCoordinator + LocalRichContentActivator（宿主 T6 在 chat 根 provide——激活器 null = 双入口不露出）/RichContentContext + LocalRichContentContext（消息侧 per part：messageId+partIndex+双开关）/LocalRichBlockOrdinals（pre→文档序，MarkdownText per artifact 预算）+ ProvideRichContentContext 入口
│   │       │   │               ├── RichContentBlockCard.kt · 快照卡容器（§3.4 列表层，零活 WebView）：Ready ⇒ SnapshotFace（**面已拆 RichSnapshotFace.kt**；宽高比定高 D4 + 激活双入口；**2026-11-14**：Pending/Face 两面的占位真高取 `RichAspectIndex`（冷启动首帧不谎报 4:3）
│   │       │   │               ├── RichSnapshotFace.kt · 富内容快照面容器（2026-11-05 自 RichContentBlockCard.kt 拆出守 300 硬门）：比值值动画 / 持上一就绪比值 / 首渲空盒防线 / 激活双入口 / 左上复制；**批 3a**：首次「未就绪→就绪」且比值收敛那拍发 LocalAsyncHeightLanded（异步长高落地补一次贴底）
│   │       │   │               ├── RichSnapshotFaces.kt · 富内容**两种快照面**（internal）：RasterSnapshot（B 类 PNG 字节 → RichBitmapCache 取位图：首帧 peek 命中直出图不闪、未命中 await 单飞解码；失败兜「快照概述」占位不崩）/ SvgSnapshot（A 类 SVG 文本 → coil-svg 独立 ImageLoader 矢量解码，ContentScale.Fit 等比贴面）
│   │       │   │               ├── RichBitmapCache.kt · **快照位图缓存**（治「字节命中、解码照付」——快照仓只缓存 PNG 字节，解码产物活 remember ⇒ 离屏回收即失效 ⇒ 滚回重解；实测见 docs/渲染 §4.1）：**键 = PNG 字节数组引用身份而非 spec 参数**——粘性面在新代次待渲期仍显示旧 payload 而 spec 已是新 revision，用 revision 当键会**串图**；解码在 Dispatchers.Default + 同键单飞；trim() = 隐藏档清仓；**预算 64 MiB**（2026-10-13 结案轮由 32 MiB 上调——实测工作集 ≈43 MiB〔大卡×2×16 + 小卡 11〕> 32 ⇒ 32 MiB 轮逐出 7、命中仅 3/12；64 MiB 轮**逐出归零、命中 8/10**）
│   │       │   │               ├── ByteBudgetLru.kt · **按字节预算的 LRU**（internal；SynchronizedLruCache 只支持条目数上限，而本场景单条重量差异极大 ⇒ 按条数设预算必超支）：get 命中即刷新新鲜度 / put 单图超预算**拒收**返 false（调用方照常显示，只是不入缓存）/ 逐出从最久未访问端挤至回到预算内 / 逐出只丢引用不 recycle；刻意纯 Kotlin 零 Android（android.util.LruCache 在本地单测是空壳 stub，逐出行为测不了）
│   │       │   │               ├── RichContentCoordinator.kt · 表格协调器（纯 JVM，scope 单线程）：串行队列 + 代次护栏（出队/写入双校验）+ 取消=作废 + 超时降级 + settle 去抖流式门 + 失败不毒化 + 幂等（Failed 不重试）+ isIdle()（内存门判据）+ emitIntermediate 中间发射 + restore 预恢复直填 + warmRestore 暖仓快道 + capture(spec, document) 定格通道：跳 settle；成功覆盖同键换实例；失败/超时回滚前态
│   │       │   │               ├── RichContentPreheat.kt · 按正文产物的文档顺序恢复富内容快照并预解码首屏窗口。
│   │       │   │               ├── RichShellProtocol.kt · A 壳数据通道协议编解码（§3.4/D9，kotlinx.serialization 纯 JVM）：请求 {kind:render, reqId, source, theme, themeVariables} / 回执三形态（shell-ready〔壳加载即报 D11〕· rendered{svg,width,height} · error）；坏 JSON → null 丢弃不炸；reqId = 回执配对键——作废/超时后迟到回执按未知 reqId 丢（引擎侧第二道闸）
│   │       │   │               ├── RichBridgeProtocol.kt · **T12 公用桥协议**（§3.6 二轮裁定：传输层/命令集分层——「随便谁都可以用」）：页面⇄宿主 reqId 配对 JSON 面（bridge-call / bridge-reply〔ok+result | code+error〕；与 A 壳协议同款先例）；错误码七档（malformed/unknown-command/bad-args/scope-unsupported/bridge-not-mounted/write-target-pinned/engine-rejected/internal）；**异步诚实项**——JSR `_` 函数族同步语义过进程边界不可保 ⇒ 面板按 reqId 配对 await；编解码永不抛
│   │       │   │               ├── RichBridgeDispatcher.kt · **T12 桥分发器**（公用白名单边界）：命令注册表（fun interface + 注册期快照无锁）+ dispatch（未注册 = unknown-command；RichBridgeException 按携带码折算；意外异常兜底 internal 不静默）；新命令面 = 再写一组命令类 registerInto，本层零改动
│   │       │   │               ├── RichBridgeMount.kt · **T12 桥 WebView 传输面**：`minechatBridge` 注入对象挂 WebMessageListener（非 addJavascriptInterface，D13 载体裁定）；origin 规则**构造注入**（宿主给 appassets 真源——A 壳监听同款先例；**真机实证修订**：about:blank 空源对象注入可达但消息永不投递 ⇒ B 面板页改走虚拟路径 + 真源门比 `*` 更紧；桥安全边界 = origin 真源门 + 白名单/作用域/钉楼层）；回执走 JavaScriptReplyProxy.postMessage 直达发消息帧（**JS 侧收信口 = `minechatBridge.onmessage` 回调〔event 形 .data〕——window "message" 事件不达**；页面已离场 = 记日志不炸）；挂载纪律 = attach 归 acquire〔先于 load ⇒ 脚本起来时注入对象已在；幂等〕、dismiss 即卸；主线程回调 → 宿主 scope 协程分发；**真机跑通三连绿（2026-10-10，含 compose.waitUntil 饿死投递坑的驱动纪律）**
│   │       │   │               ├── MermaidThemeVariables.kt · ColorScheme → mermaid themeVariables 映射（33 键槽位——primary/secondary/tertiary 三族 + node/cluster/actor/task/error 槽位；主题底 dark?dark:default；CSS hex #RRGGBBAA alpha 在尾；主题变更失效走 spec.themeStamp 代次，本映射只管值）
│   │       │   │               ├── MermaidShellEngine.kt · A 壳引擎（只管 mermaid）：宿主→壳 postWebMessage / 壳→宿主注入对象→WebMessageListener；webViewProvider 每取当前实例（崩溃重建自动重绑）；invalidate = 壳被顶/实例死 ⇒ 在飞转失败+下次重载；render 的 document ≠ null = error（mermaid 豁免定格通道——SVG 无交互状态）
│   │       │   │               ├── RichAspectIndex.kt · 快照**宽高比内存索引**（2026-11-14 冷启动首帧占位真值）：language|sourceHash → 宽/高，进程级 object、`@Volatile` 整表发布/无锁读；仓在**索引载入（loadedIndex）/写索引（writeIndex）/清仓（clear）**三处 publish ⇒ 组合期 `aspectFor` 同步可读、零 IO；同键多条目按 timestampMs 升序覆写留最新（与 latestKeyFor 同裁决）；键刻意不含宽桶/主题戳（截高 = 一屏时比值 = 1/屏幕比、不足一屏同比缩放 ⇒ 宽度无关）；非正比值视为坏条目返 null。治的缺陷 = 冷启动首帧只能硬编码 4:3 占位 ⇒ 真高到达一帧硬切（整块掉落 + 下方文字下移 + 跟随态误判回底）
│   │       │   │               ├── RichContentSnapshotStore.kt · 快照缓存仓（§3.7/D8/D12/D15，可再生派生缓存）：条目 = <keyHash>.svg|.png + 单一 index.json（键五元组+宽高比+时间戳+字节数）；键 = 五元组 SHA-256 前 16 hex（渲染器版本归构造参数——资产换代 ⇒ 全仓自动失效）；帽 = 条目 256 put 侧挤最老 / 总字节 64MB sweep 按 mtime 真值裁剪 + 删孤儿 + 索引残留自净；坏文件/坏索引当空（MineLog.w 不炸链）；写盘两段 temp + Files.move 原子替换（File.renameTo 在 Windows JVM 对已存在目标 false 的实证坑）；get/put 内派 IO（协调器主线程挂起等待）；**clear()**（T13：TRIM_MEMORY_COMPLETE 阶——数据文件全删 + 索引归零，D15 全可再生）；**remove(key)**（2026-10-11 刷新重截：数据文件 + 索引条目同删，旧帧不留垃圾）；**latestKeyFor(language, source)**（2026-10-14 装载期预恢复反查：语言+源码哈希全等取 timestampMs 最新条目——宽桶/主题戳随上次渲染原样带回 ⇒ 卡片重建 spec 必同 revision；键哈希自洽校验 = 旧渲染器版本条目自动不恢复，防陈旧快照上屏）；**warmUp()**（2026-11-14 冷启动首帧真高：只读索引不碰数据文件，装载点可等待口）+ 索引载入/写入/清仓三处发布 `RichAspectIndex`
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
│   │       │   │   ├── ChatGenerationNotifier.kt · 生成通知器（进程级单例）：双通道幂等：进度（固定 id 单条，仅生成中且非前台发）/ 完成（id 随 sid 变）；完成抑制 = 前台 && 在屏 && 会话选中（5s 宽限）；notifyFailure 失败通知（代替 Snackbar）；contentIntent 经 minechat://chat/<sid> 深链（⚠ 不点名 MainActivity——feature→app 红线）；发送闸门 = notificationsEnabled；全成员主线程约定 + **cancelForSession（删会话撤残留完成/失败通知，2026-10-31）**
│   │       │   │   ├── AppForegroundTracker.kt · 进程前后台真值（internal，自带 ActivityLifecycleCallbacks、不引 lifecycle-process）：startedCount 计数（0→1 前台 / 1→0 后台）+ ⚠ 初始值以 ActivityManager.getMyMemoryState(IMPORTANCE_VISIBLE) 播种——本类懒单例可能在 onStart 后才创建，不播种会漏掉该次 start、真前台误发进度条
│   │       │   │   └── ChatNotificationWiring.kt · 聊天页 ↔ 通知唯一接线点（internal @Composable rememberChatNotificationGate(notifier)，ChatScreen 只加 2 行）：① DisposableEffect 维护 uiAttached（进入组合 = 在屏，完成抑制判据之一）② RequestPermission 申请 POST_NOTIFICATIONS，时机 = 首次点发送（API 33+ 且未授权才弹，不记「已问过」——两拒后系统静默自动拒）
│   │       │   ├── viewstate/       · 聊天页视图状态持久化口
│   │       │   │   └── ChatViewStateStore.kt · 视图状态持久化口（Koin 单例，宿主与抽屉 VM 共用）：chat_view_state SP = 权威源（非镜像）；两组键两种时机——抽屉 drawer_index/offset（开即写，去抖）/ 列表 last_session_id + last_scroll_anchor（锚消息 id）+ last_scroll_offset（只记最后所在会话，⚠ 三键单次 edit 提交；旧 index 格式键只清不写、读侧锚键缺失 = 无记忆一次性作废）；读全同步（调用点在首帧组合前）；写用 apply()（热路径不阻塞）
│   │       │   ├── LruMap.kt · 有界 LRU map（internal）：LinkedHashMap(accessOrder=true) + removeEldestEntry（形态与 core:model 的 SynchronizedLruCache 同源，差别 = 本类刻意不加锁；不用 android.util.LruCache——纯 JVM 单测可跑，后者在 local test 是空壳 stub）；⚠ 仅主线程访问（无锁：加锁反而掩盖契约违反）；accessOrder=true ⇒ get 也算访问
│   │       │   ├── voice/           · 语音面（输入：长按胶囊录音 → 松手识别 → 回填草稿；朗读：每条助手消息「听」→ TTS → 分段播放）
│   │       │   │   ├── VoiceInputController.kt · 聊天语音输入状态机，执行长按录音、松手转写与草稿回填；只用启用且就绪的 ASR。
│   │       │   │   ├── TtsPlaybackController.kt · 聊天朗读状态机。按配置选整段或 PCM 流，切换会话时取消旧网络和播放器。
│   │       │   │   ├── VoiceTranscriber.kt · 识别依赖面（fun interface）：只 `transcribe(profile, audio, fileName, language)`。收窄的唯一目的 = 状态机可纯 JVM 测（SpeechService 是 final class 且兼管 TTS/ASR）；生产实现 = `SpeechService.transcribe` 的 object 表达式（⚠ suspend SAM 不能用 lambda 简写）
│   │       │   │   └── VoiceInputWiring.kt · UI 接线（`rememberVoiceInputWiring`）：RECORD_AUDIO 运行时申请 + 错误文案转全局 Snackbar；**授权成功不自动开录**，只提示「请再长按一次」（弹框期间手指大概率已抬，自动开录会录到「放下手机」片段且**松手事件已错过 ⇒ 录音永不停止**）；返 `VoiceInputWiring(state, amplitude, onLongPressStart, onLongPressEnd)` 喂 ComposerBindings（state/amplitude = 胶囊波形的驱动流）
│   │       │   ├── navigation/ChatRoute.kt · @Serializable NavKey：ChatRoute（启动路由）+ SubagentChatRoute(subagentId)〔子代理会话只读页，2026-10-22〕
│   │       │   ├── navigation/SessionConfigRoute.kt · @Serializable：SessionConfigTarget 枚举（Tools/Inject/RunMode/Compress）+ SessionConfigRoute(target)〔配置盒整页路由，2026-11-05〕
│   │       │   ├── ChatSessionNavigator.kt · 通知点击深链的消费端（public，Koin 单例）：open(sessionId) = 会话不存在则静默忽略（返回 false），否则 selectSessionInAssistant(assistantId, sessionId) 原子写（归属与选中同次落盘）；SCHEME/HOST 常量 + sessionUri(sid) 工厂与通知端 contentIntent、app 壳 intent-filter 三处共用同一字面量；属业务规则 ⇒ 放 feature 不放 app
│   │       │   └── di/ChatModule.kt · chat feature 装配：SessionTaskResolver（#81 T9.1：SessionTaskResolverImpl 单例，执行体/程序化轮/子代理共用）+ ContextBudget（#81 T9.2：ContextBudgetImpl 单例，引擎 = ContextCompressor::compress 注入）+ SubagentTurnRunner（#81 T9.3：core 子代理管线单例）+ KernelUiWiring（#81 T9.4：外部面接线钩——ensureWired 拉起主宿主返回已接线内核，冷调可用性与旧形态一致）/ChatPromptAssembler（**+skillRepo 第七参 = {{skill}} 技能目录宏取值源，#72 M6 L1**）/SessionRecorder（session-log）/GoalAccess（内核 app 单例直取）/HeadlessTurnRunner（内核客户端薄壳 = 接线钩内核 + core 管线）/ChatGenerationHost（进程级宿主，taskResolver + contextBudget + turnKernel[app 单例] 注入）/ChatScopedHostFactory/SessionDeletion/各 sheet VM；**A2uiActionBus 单例（M2：卡片交互总线）+ A2uiCardHostRegistry 单例（M2.1：宿主寄存表 LRU 32）**
│   │       ├── assets/richcontent/ · 富内容 ③ 壳资产（WebViewAssetLoader 加载，D9）：壳域 appassets 自写页与离线包 + **`vendor/` 本地资产**（治「拦网后卡片依赖链断裂、内容全空」；溯源登记 feature/chat/NOTICE.md，Google Fonts 刻意不本地化）
│   │       │   ├── mermaid.min.js · mermaid 离线包（固定版本钉死，3,565,102 B，bundle 内标 11.16.0；拷贝即钉死语义——升级 = 换文件 + 缓存键 rendererVersion 联动）
│   │       │   ├── mermaid-shell.html · A 壳可信页（app 自写）：图源只走 postMessage 数据通道（废 escapeHtml 拼接）/ securityLevel strict（坑点 #13）/ 尺寸读 SVG 自身 width·height 属性（内在尺寸，与 WebView 布局解耦——后台渲染无布局）兜底 viewBox 兜底 rect / useMaxWidth:false / 加载即报 shell-ready
│   │       │   └── vendor/          · 本地资产（随包预置，共 584KB；经 RichContentAssetMap 由已知 CDN URL 映射供米 ⇒ 断网可用、源码零重写；VENDOR_VERSION 进缓存键，换资产必换代）
│   │       │       ├── tailwind-3.4.16.js · Tailwind Play CDN 钉死版（451,131 B；运行时 JIT，就绪判据见 TailwindReadyGate——readyState/双帧/像素稳定都不能证明编译完成）
│   │       │       ├── js-yaml-4.1.0.min.js · js-yaml 4.x（39,430 B；只认 4.x 与大版本浮动形，3.x API 不同〔safeLoad vs load〕不冒充）
│   │       │       ├── css/font-awesome-4.7.0.min.css · Font Awesome 4.7.0 样式（31,000 B；图标 786 个，字体族依赖下方 woff2）
│   │       │       └── fonts/fontawesome-webfont.woff2 · Font Awesome 字体（77,160 B；⚠ MIME 自决见 RichContentAssetMap.mimeOfAsset——WebViewAssetLoader 按扩展名猜的表有 woff 无 woff2，兜底 text/plain 会被 Chromium 拒收 ⇒ 图标全变叉框）
│   │       ├── res/drawable/ic_chat_notification.xml · 通知小图标（单色白 24×24 矢量——setSmallIcon 只认单色剪影，彩色/alpha 渐变会被系统涂成白块）；⚠ 放 feature 不放 app：drawable 在 app 则引用 com.mine.minechat.R，feature→app 属红线（ops.md §1.1，例外理由见文件头注释）
│   │       ├── res/values/strings.xml · 聊天文案（chat_*（**chat_attach_inapp* 五条〔#84 应用内选择器：按钮名/图片与文件分区头/空态/「添加 (N)」确认〕**） / **chat_process_*（过程折叠行四条〔2026-11-08 新 UI〕：正在思考 / 正在调用 %s / 已思考 %.1f 秒 / 已思考 %.1f 秒·N 个工具）** / **chat_code_view_full + chat_code_full_title（代码预览查看器两条〔2026-11-09〕）** / drawer_* / chat_notify_*（通知七条：两条渠道名 + 进度标题·正文 + 完成标题·正文 + 失败标题）/ **chat_config_compress*（上下文压缩十一条：标题、值「触发 %1$d%% · 保留 %2$d%%」、关档「自动压缩已关闭」、目标 token label/hint、保留比例 label/hint、必填校验、越界校验、未配模型提示、「立即压缩」）** / **chat_config_subagent + chat_subagent_*（子代理块与 sheet 六条：标题/空态/过程回放标题/关闭，T4）** / **chat_todo_title（任务清单进度卡，T2）** / chat_shell_*（审批弹窗五条：标题/说明/仅放行此条/放行本会话/拒绝）/ chat_rich_*（富内容激活层五条：关闭大图/展开查看大图/快照概述/在外部浏览器打开/**刷新页面〔2026-10-11〕**，T6/T7）/ session_memory_status_*（记忆 sheet 状态四态 + D13 进度版）等）
│   │   ├── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│   │   │   └── java/com/mine/minechat/feature/chat/
│   │   │       ├── GenerationErrorTextTest.kt · 生成异常 → 文本映射单测（4 例）：网络族异常按类型映射中文提示（DNS/超时看门狗/连接拒绝/证书/IO 兜底）/ 业务异常文本透传 / 无 message 退类名 / InterruptedWithPersistedPartial 拆 cause + 注明已保留
│   │   │       ├── FlowMainPromptTest.kt · 四路单消息汇聚、user/assistant 角色顺序、历史延续与普通节点回归。
│   │   │       ├── FlowExecutionIsolationTest.kt · 主节点终局隔离、正文显示与累计用量测试。
│   │   │       ├── FinalPartsTest.kt          · 收尾归一单测（6 例）：全空·纯空白返回空列表（不再落「（空回复）」兜底）/ 正常正文原样保留 / 思考段未结束补结束时间 / 工具执行中态去除 / **markInterruptedTools 执行中行写标记且已完成行不动（B1，2026-11-14）** / **标记后接 finalParts 不再产出空结果工具行（B1）**
│   │   │       ├── ToolSelectionTest.kt · 生成配置解析单测（#67 终版 7 例）：本地组勾选解析四态（快照优先 / scope 优先 / 回退助手 / 空快照显式全关）+ 模型解析三态
│   │   │       ├── SessionConfigWritesTest.kt · 会话快照写入尺子单测（4 例）：压缩两值同写/同值原实例返回/只改一项另一项保留/空串解绑（采样两例已随键退役 #70 D11）
│   │   │       ├── ChatModelThinkingOpsTest.kt · 模型思考档位写口单测（5 例）：未配置点默认档归一 null / 未配置点高档写出协议默认高档 / 自定义模板只改选中位 / 自定义模板选回默认档不归一 / 越界钳到最后一档
│   │   │       ├── AppendToolImagesTest.kt   · 工具回媒体追加单测（2 例，2026-10-18 图片生成 D6）：带图按序追加 Image part 落工具行后 / 空列表零变化（普通工具结果现行为不动）
│   │   │       ├── LruMapTest.kt              · LRU 单测（4 例）：满容淘汰最久未用 / get 触碰刷新热度免于淘汰 / 重写已有键不增容量并刷新热度 / 容量 1 只留最近写入
│   │   │       ├── StreamFrameCoalescerTest.kt · 上屏合并窗口单测（5 例）：首 delta 不同步上屏 / 窗口内多 delta 只发一次且带最后份（不丢字）/ 发射后再来 delta 重新排程（非永久去重）/ clear 后不再回调且解除去重 / 不同 key 互不干扰。调度器 lambda 注入 + advance() 手动步进（不依赖真实时间、不引 coroutines-test）；合并改错的失效模式全是静默，逐条钉死
│   │   │       ├── ObservedTurnLiveTest.kt · 外派轮观察面单测 4 例（2026-11-13，真 AgentKernel + 可闸执行体 + 虚拟时钟）：开跑立空占位并重读时间线 / 逐字快照过 16ms 合并窗后落屏（窗口内只留最后一份）/ 收口摘气泡并重读时间线（开跑 + 收口各一次）/ 只投影本会话事件（别个子会话内容不串本页）——失效模式 = 页面永远静默，故逐条钉死
│   │   │       ├── message/SavedScrollRegistryTest.kt · 滚动位置寄存策略单测（8 例，纯 JVM 前提 = 磁盘口 lambda 注入）：构造期读上回位置入内存表 / 仅当前会话落盘且内存表全量 / 连写去抖只落最后一份 / 切走即取消在飞写 / 新聊空位不落盘但内存表留存 / 等价重写不重开去抖窗口 / 锚 id 解析时间线下标 / 哨兵与失效锚解析为 null；⚠ 去抖走真实时钟（注入 30ms、等待 5× 裕量）——策略类不值当引 coroutines-test，断言只判写没写
│   │   │       ├── message/RetryLabelTest.kt · 重试态文案单测（2 例，2026-11-12）：次数与原因都在场（「正在重试 2/3 · 429 请求过频」）/ 首次重试同样显次数——用户投诉「转圈看不到在重试」的可见性契约
│   │   │       ├── message/MessageModelIndexTest.kt · 消息头按条取模型单测 5 例（2026-11-14，用户报「切模型把历史气泡全改成当前模型」）：按自身 modelId 取到当时模型 / 未命中与空 id 返回 null 交调用方回落 / 切模型不改写历史身份（m1 恒 Kimi、m2 恒 Grok）/ **在飞气泡带本轮模型身份**（含基底已含 replyId 的原位替换路径）/ 无模型的在飞气泡不伪造身份
│   │   │       ├── message/FollowStateTest.kt · 跟随态机单测（8 例，2026-11-09 正向重写 overhang 判据）：起手 Following / 探出越脱离带脱离 / 回带复跟 / 带间滞回不翻转 / 不满一屏恒跟随 / 锚线即跟随 / 显式 follow 压过位置 / startDetached 起手脱离
│   │   │       ├── message/DisplayRegexPartCacheTest.kt · 换肤逐 part 缓存单测 11 例：对拍等价（缓存路 ≡ transformParts 现算路，角色 × 深度 × part 类型 × 脚本形态 × 求值器在环——防静默旧皮）/ 命中证明（同输入二调同结果实例，现算必是新 copy）/ 流式前缀恒等尾现算 / 滚回冷重组结构相等命中 / 键失效（脚本指纹 · 宏指纹值 · 角色 · 深度窗口 · part 类型防撞键）/ 宏定格语义（同值新实例命中、改值重算）/ 空表短路原列表 / 无变化恒等条目 / LRU 逐出值等实例新
│   │   │       ├── message/DisplaySkinTest.kt · 异步换肤入口纯函数单测 8 例：空表变换同实例零 fresh / 冷缓存全未命中且保原实例（原文先上屏）/ 热缓存零未命中给皮肤实例 / 流式仅尾 part 未命中而前缀皮肤 / 续接判据（前缀同实例 + 尾纯追加 → 沿用 / 版本切换与内容改写 → 回落原文 / 长度或类型变化 → 不沿用）；调度与去抖不在此测（真机验收 + 编译门覆盖）
│   │   │       ├── message/DisplaySkinSnapshotStoreTest.kt · 快照磁盘仓单测 9 例：roundtrip（record → flush → 新仓 → promote → L2 命中）/ 全链路经柄记账（fresh → Entry → 落盘 → 提升）/ 原文指纹失配跳过（防新原文贴旧皮）/ 类型翻转与未知消息跳过 / 坏文件当空不炸 / 会话文件隔离 / 条目帽 256 挤最老 / 文件帽 sweep 保 16 新 / 去抖自动落盘
│   │   │       ├── message/DisplaySkinFlipProbe.kt · 换肤续接判据探针（2026-10-09 #33「一大块直接往下闪」，含断言 + 真素材）：复刻 rememberDisplaySkinnedParts 的五步帧序列，实证「判据若比『皮肤 vs 原文』，则皮肤改写内容体量时（真素材 183 → 8272 字）每个 delta 都回落原文 ⇒ 250ms 后贴回 = 整块爆缩」⇒ 定案**两端都必须是原文**（`DisplaySkin.sameSkinnedShape`）
│   │   │       ├── message/EventTriggerCardTest.kt · 触发卡标题映射单测 2 例（2026-11-04 #68 DSH turn-trigger 对齐）：五种唤醒源各自映射专属标题 / user 与未知 kind 回落通用「事件触发」（前向兼容面，不炸不吞）
│   │   │       ├── message/parts/MessageFoldTest.kt · 块装箱折叠策略单测（9 例，2026-11-04 DSH 对齐版）：流式恒不折 / 完成态全收只留最终正文 / 无块数门槛（单链也折）/ 无正文纯链整收 / 粘性块永不进盒保序 / 纯正文与纯粘性零变化 / 稳定键链块取首步身份 / boxAt 插位等
│   │   │       ├── message/parts/ToolImagePairTest.kt · 工具回媒体配对单测（10 例，2026-10-18 r2「图收进工具行」）：分组层——运行中到达的图收进折叠盒不再独立成块 / 工具后连多图全收 / 用户消息图照旧独立成块〔存量行为不许动〕/ 裸图独立成块 / 图后正文各归其位；配对层——图配给紧随其前的工具 / 两工具各吞并自己的连续图 / 图不占折叠窗口步数 / 无主图兜底独立渲染不静默吞 / 无图工具零变化
│   │   │       ├── message/parts/InlineSearchCitationsTest.kt · 内置引用定位与歧义回退测试
│   │   │       ├── message/parts/A2uiOrdinalTest.kt · A2UI 卡序号契约单测（4 例，M2.5）：卡序号按 A2ui 分片出现次序编号 / **空白正文被落库丢弃后卡序号不变（病根回归：绝对下标 1→0 漂移而序号恒 0）** / 多卡消息丢空白分片后各卡序号一一对应 / 无卡消息返回空表
│   │   │       ├── message/parts/A2uiTabIndexTest.kt · Tabs 选中下标钳制契约单测（4 例，M2.9）：合法下标原样 / **卡片换面后 tabs 变短 → 钳回末位（崩溃回归：不钳 = `tabs[index]` IndexOutOfBounds 画卡即崩）** / 负下标钳 0 / 空表返 0 不抛
│   │   │       ├── message/parts/A2uiTextFieldTest.kt · A2UI TextField 渲染器纯函数契约单测（8 例）：variant→键盘类型（Number/Obscured/ShortText/LongText）+ `checks` 首条失败优先于 regexp + 空串不判 regexp + 合法值两道全过
│   │   │       ├── message/parts/ToolDiffTest.kt · 工具 diff 解析单测（10 例，2026-10-19 → design/功能/工具diff预览/方案.md）：edit 多行红前绿后 / 空 new_text 纯删除（徽章零值省略）/ write 全绿带覆盖标注 / delete 单行红 / move 红一行绿一行 / 超 50 行截断但徽章计数取截断前真值 / 单行超 500 字加省略号 / CRLF 归一 / 坏 JSON 与空参回退 null / 白名单外与缺参与非字符串原语回退 null
│   │   │       ├── composer/ContextRingSweepTest.kt · 上下文环角度单测 4 例（2026-10-22）：输入/输出按窗口百分比换算 / 合计超 100% 只夹角度（先保输入、输出吃剩余）/ 输入满格输出 0 / 窗口 0 与负 token 归零
│   │   │       ├── composer/ComposerPillWaveformTest.kt · 波形历史推进 3 例（2026-11-04）：新值入头旧值右移（方向写反波形会向左流）/ 幅度钳 0..1 不顶出胶囊 / 原历史不被就地改（快照语义）
│   │   │       ├── composer/ComposerSelectionRegressionTest.kt · 附件取消/重选计数、压缩非法参数与异步保存确认回归。
│   │   │       ├── composer/PillRingStripTest.kt · 胶囊周长分段单测 5 例（2026-10-25 环迁胶囊缝）：整圈 = 三直边 + 两半圆且顺时针顺序正确 / 半圈收在底边中点 / 段落在右半圆内只画一段弧 / 跨直边与圆角逐段截断 / 比例超界夹取 + 空段不画
│   │   │       ├── composer/PillGestureSelectorGeometryTest.kt · 手势选择器几何契约 4 例（纯 JVM，2026-11-06）：三圆心同在半径 120dp 弧上 / 左右对称 / **相邻夹角 45°**（点积对拍）/ zoneOf 命中三区与「落在胶囊上判空」/ 张角常量
│   │   │       ├── composer/PillGestureSelectorLayoutTest.kt · 选择器浮层渲染冒烟 1 例（Robolectric，2026-11-06）：展开态三圆（会话配置/语音输入/新建会话）全部上屏——钉「页内图层」与三圆渲染
│   │   │       ├── composer/ModelChipMenuLayoutTest.kt · 模型 chip 全链冒烟 1 例（Robolectric，2026-11-06）：点 chip 出两叉 → 点「模型」开出选择菜单（钉 `DropdownMenu` 固有宽度 × LazyColumn 崩溃的整链）
│   │   │       ├── composer/ConfigBoxMenusLayoutTest.kt · 配置菜单冒烟 1 例（Robolectric，2026-11-06）：六行齐全 + 点「思考」弹旧版档位弹窗
│   │   │       ├── background/BackgroundMenuRowLayoutTest.kt · 后台中心菜单行冒烟 3 例（Robolectric）：标题/状态双列渲染 + 整行点击回调 + 状态文案右边缘对齐成一条 + 状态空串不出状态列（入口本体依赖 Koin VM，归真机验收）
│   │   │       └── message/parts/richtext/
│   │   │           ├── HtmlStyleTest.kt            · 样式子集单测（16 例）：白名单全解析 / 未知属性忽略 / font-weight 分档 / 颜色四形 + 具名色 / font-size 换算 / 暗色校正（黑字提亮保色相、亮字压暗）/ hasVisuals·blockSpanStyle / 块级 text-align / SpanStyle 映射 / 自身背景参与对比度 / 高亮笔浅底黑字深底白字（期望值 Color(Long) 字面量）
│   │   │           ├── MarkdownDetailsTest.kt      · details 拆解单测（4 例）：首个 summary=标题 / open 默认展开 / 第二个 summary 归折叠体 / 无 summary 标题 null 回退默认文案
│   │   │           ├── StreamingHalfTagTest.kt     · 流式半标签防闪烁单测（3 例）：尾部标签形碎片截断（<span style=… 半截/<details open/</span/<!--）/ 完整标签不截 / 合法尾文本不误伤（a < b·裸 <·<中文·空串）
│   │   │           ├── LatexStreamingToleranceTest.kt · 公式引擎流式容错探针（5 例，huarangmeng/latex 换芯验证）：半截公式不抛 / 逐字符增量喂入喂满非空 / 分块增量与全量同构 / 非法命令不抛 / 真实语料冒烟（分式·矩阵·cases·中文 \text·上下标·根式·积分·希腊字母·可扩展箭头）
│   │   │           ├── HtmlContainerDispatchTest.kt · 未知标签兜底分派判定单测（3 例）：catsay 含 details 判含块级子元素 / div·p·ul 子元素判含块级 / 纯行内子元素（文本·b·span）不判定
│   │   │           ├── ParagraphImageSplitTest.kt   · 段落级 img 切分单测（4 例）：图后紧跟说明同段切两段（整图消失现场）/ 文字·图·文字切三段保序 / 纯文本单段与原节点一致 / 空 src 的 img 不切出留兜底
│   │   │           ├── MarkdownParseCacheTest.kt   · 验证缓存键与逐出，及产物的围栏顺序、表格模型和分页门槛。
│   │   │           ├── MarkdownMathTest.kt        · 公式预抽取边界单测（21 例 = 防回归 11 + 边界锁定 10，2026-11-09 修复轮翻转版）：防回归锁 CJK/标点/括号/加粗紧贴抽取 + 关系式 + \(…\) 形态 + 块级 + 行内块级混排按序编号 + 行内/围栏代码跳过 + blockMathLatex 纯块占位判定；边界锁定 = 货币对/转义美元数字与字母/转义反斜杠后真公式/开侧闭侧空白/闭侧跟数字/~~~围栏/流式半围栏护串尾 全不抽取 + 缩进代码块不设防取舍存照
│   │   │           ├── MarkdownMathPipelineTest.kt · 公式管线整链单测（4 例，parseMarkdown latex 两态对照，2026-11-09 修复轮翻转版）：关·货币保持原文 / 关·公式按原文渲染（MathParser 摘挂后 $ 不再剥壳）/ 开·货币保持原文（预抽取边界拦截）/ 开·中文公式正常入管线
│   │   │           ├── MarkdownPreheatTest.kt     · 预热顺序纯函数单测（11 例）：空窗 / 无记忆位新者先行 / Bottom 哨兵与越界锚 / 中段锚点视口窗优先 / 近链尾与近链首收口 / 全量「每下标恰好一次」不变量 / 首帧窗只含视口段 / 无效锚取链尾窗 / 首帧窗是预热顺序前缀子集且不超窗宽
│   │   │           ├── richtext/BodyPagingTest.kt   · 单条正文分段 6 例（真 jsoup DOM）：20 块先到 / 2 万字符先到 / 超预算单块不拆页 / 多页累加无重叠 / 零文本结构块按可见行计 / 页数超总量夹到末尾（空正文 0 块）
│   │   │           ├── parts/ToolResultPagingTest.kt · 工具文本分段 6 例：偏移表含末位且可切行 / 300 行先到 / 2 万字符先到 / 超长单行不拆 / 多页无重叠 / 页数夹边界与空文本 0 行
│   │   │           ├── composer/LargePasteTest.kt · 超长粘贴判据 5 例：尾部追加 / 中间插入 / 头部插入 / 非纯插入归 null（等长·缩短·首尾全改）/ 阈值 5 万口径
│   │   │           ├── attachments/InAppFilesTest.kt · 应用内附件库纯逻辑 6 例（#84，2026-11-13 改测归一化甄别 isImageFile）：魔数命中的图片归图片（五后缀各验）/ **heic 魔数升级归图片（旧五后缀白名单漏掉的高频格式补齐）** / 后缀大小写不敏感 / 视频与文本与 pdf 归文件 / **伪装图片后缀的二进制归文件**（mp4 内容挂 .jpg 后缀——魔数赢，不进 vision 通道）/ 无后缀魔数图片仍归图片 / svg 归文件走文本通道（扫描与建 part 走 Uri 与文件系统，JVM 不可测——以编译 + 真机为准）
│   │   │           ├── voice/TtsPlaybackControllerTest.kt · 回归整段朗读、首个 PCM 块开播、切换取消和实际播完才回空闲。
│   │   │           ├── voice/VoiceInputConfigTest.kt · 语音输入状态机配置解析与异常路径单测（短录音不发请求 / 配置缺失给指向配置页文案 / 失败必回 Idle）
│   │   │           ├── voice/VoiceInputControllerTest.kt · 语音输入状态机录音起停时序单测（按下录音进 Recording 等；细目以文件为准）
│   │   │           ├── DisplaySanitizeTest.kt      · 显示端清洗验收（17 例，真链路 = **线上真 flavour**（含段内 EOL→br 覆写）→ 字符串阶段摘 style → jsoup → 清洗）：九类形态（AI 原生 markdown / 原生结构标签 / 未知标签换行**成 br**〔#40：EOL→br 管线保正文换行〕/ details / 原生 style 提 CSS / 正则裸片段 / 正则整份 HTML 文档 / 纯文本 / 未闭合 title·style 吞正文必须保住 / 闭合 script 不漏源码）逐条断言保字 + CSS·JS 不当正文；另含「模板空白不放大且正文不丢（#40：DOM 保真相，渲染层折叠）」「代码块内空白原样保留」「6 万字巨型 style 后正文必须可见且不触发兜底」「兜底纯文本不留空壳行」「守恒兜底触发例」「拆片形态不崩溃且 br 原位原数（闪退回归 × br 永生）」
│   │   │           ├── HtmlWhitespaceSemanticsTest.kt · HTML 空白语义验收（8 例，全局 #40，接替 #39 纪元的 VerbatimRenderSemanticsTest）：①markdown 软换行成 br（正文换行不受折叠影响）②br 永生（原位原数）③纯空白 run 整段丢弃（span 混合 run 不误伤）④run 边缘 trim（换副本不动 DOM）⑤Paragraph 边缘 trim ⑥行内折算表（换行保真：\n=换行、2+ \n 封顶 1 空行、纯空格折 1）⑦——⑧未知行内标签边界穿透（裸 summary 形 + 嵌套链 + br 止步 + DOM 不动）；真链路 dom() = 线上真 flavour → 摘 style → jsoup
│   │   │           ├── MarkdownFenceProtectTest.kt · 围栏行保护单测（8 例）+ 裸围栏文档嗅探变体（3 例，类 HtmlDocumentSniffTest 同文件）：包裹闭合标签独占一行 ⇒ 补空行后围栏存活 / type 6 块标签同况 / 已在围栏内一律原样（含围栏字面量与空行）/ 未闭合 raw-text 内不动 / 无 HTML 块的紧邻围栏一字不改 / 空行已存在不重复补 / 波浪线围栏同样受保护且配对闭合 / 无围栏零改动快速返回；嗅探三类漏判（头前有注释或 BOM / doctype 后多空格或直接收尾 / 非文档头不误判）
│   │   │           ├── richcontent/            · 富内容单测（richtext/richcontent 的镜像包）
│   │   │           │   ├── RichContentCoordinatorTest.kt · 协调器契约 16 例（虚拟时钟）：流式门去抖/幂等/代次护栏（在飞作废+取消丢迟到）/超时降级/异常不毒化/串行序 + restore 直填 5 例；推进纪律 = advanceTimeBy 终点排他 ⇒ 跨过（+slack）→ runCurrent → advanceUntilIdle；假引擎 render(spec, document) 双参记录
│   │   │           │   ├── RichDualEmissionTest.kt · 门 v3 双发射验收 5 例（真 Flow + 真 collector + 真 delay，接线同生产）：按序双达 [Ready(L1), Ready(L2)]/迟到订阅者收最终/同像素双写（raster 引用相等 ⇒ equals 合并不触发）/cancel 后迟到帧全弃/中间发射不落盘（L1 后仓空、最终落盘、失败零落盘）
│   │   │           │   ├── RichContentRouteTest.kt · 路由判定 9 例：语言归一（html/htm/大小写/空白 → html；mermaid 同；kotlin/svg/plaintext/空/html5/mermaidjs → null）/ A 门 mermaid 开走 Rich、关照旧 / B 门 richHtml 开走 Rich、关照旧（htmlEnabled 正文白名单不代管，坑点 #15）/ 两门错位不开 / 未知语言无视两门照旧
│   │   │           │   ├── RichShellProtocolTest.kt · A 壳协议编解码 6 例：请求编码四要素 + 无默认噪声 / 中文引号转义往返（不塞转义反斜杠）/ rendered 全字段 / error 与 shell-ready / 未知字段容忍（壳宿主不同步不炸）/ 坏 JSON 与空串 → null
│   │   │           │   ├── MermaidThemeVariablesTest.kt · 主题映射 4 例：33 键集钉死对齐（缺/多键即脱钩）/ 槽位取色对齐（primary 族 + node 族 + error 族）/ CSS hex 形态（#RRGGBBAA alpha 在尾，镜像复算独立验）/ 主题名两态
│   │   │           │   ├── RichHtmlGuardTest.kt · B 类资源帽 5 例：常规放行 / 畸形文档不拦（HTML5 纠错归 WebView，坑点 #11）/ 体积帽（512KB）/ 深度帽（64 层）/ 宽而浅不误伤（迭代遍历防爆栈）
│   │   │           │   ├── ByteBudgetLruTest.kt · **字节预算 LRU 8 例**（纯 JVM 零 Android——本类刻意不碰 `android.util.LruCache`，后者在本地单测是空壳 stub 逐出行为测不了）：占用按字节累计而非条目数 / 超预算从最久未访问端逐出 / get 刷新新鲜度从而保活 / 单图超预算拒收但缓存继续可用 / 同键覆盖先扣旧值不虚增占用 / 预算下调立即逐出至新预算内 / 清空归零 / 预算必须为正
│   │   │           │   ├── RichContentAssetMapTest.kt · **本地资产映射 7 例**（2026-10-12 P0）：Tailwind 各路径/查询串归钉死版 / js-yaml 与 FA 命中 / **跨大版本不冒充**（3.x 与无版本形返 null——宁缺勿假）/ Google Fonts 归已知未本地化族且不映射 / **卡片域与壳域不同源**（存储隔离与桥白名单前提）/ Tailwind 就绪判据只在源码确实引用时触发
│   │   │           │   ├── TailwindReadyGateTest.kt · **就绪门三态 5 例**（2026-10-12 P0）：未引 Tailwind 免等且零探针 / 产物出现且连续收敛放行 / **始终未见编译产物 ⇒ TimedOut 按失败处理**（不当成功）/ 产物持续增长不收敛也判超时 / 探针空回执不误判就绪
│   │   │           │   ├── RichContentSnapshotStoreTest.kt · 快照仓 12 例（真临时目录 + runBlocking）：SVG/位图 roundtrip 跨实例 / 五元组逐分量失效 / 渲染器版本换代全仓失效 / 坏数据文件当空且回收条目 / 坏索引当空可重建 / 条目帽挤最老（数据文件同步删不留孤儿）/ 字节帽 sweep 挤最老（mtime 真值）/ sweep 删孤儿与索引残留自净 / latestKeyFor 反查 3 例（2026-10-14：最近条目键带回宽桶+主题戳可直接 get/未落仓或语言不符返 null/旧渲染器版本条目键哈希不自洽即不恢复）
│   │   │           │   ├── RichAspectIndexTest.kt · 宽高比内存索引 6 例（2026-11-14）：落仓即发布 / 同键跨宽度主题取最新 / 冷启动新实例 warmUp 可读 / 清仓后读口归零 / 语言与源码哈希都参与键 / 非正比值不当真值
│   │   │           │   ├── RichContentPolishTest.kt · 打磨件 4 例：宽度桶边界/同桶跨桶/上取整守恒 + isIdle 生命周期对账（当前时刻到期任务先 runCurrent）+ 仓 clear 再生回写
│   │   │           │   ├── RichBridgeTest.kt · **T12 桥协议/分发器 10 例**：调用解码（合法/缺 args/坏 JSON 五形态不抛）/ 回执编码字段齐 / 截断包 reqId 正则抠取 / 分发器白名单拒（unknown-command）/ 结果透传 / 桥异常按码折算 / 意外异常兜底 internal / 协议全链字符串闭环（模拟 mount 三步拼）
│   │   │           │   ├── RichFreezeCoordinatorTest.kt · 定格通道契约 5 例（虚拟时钟）：capture 跳 settle 直渲 + 同键覆盖换 payload 实例/渲染失败回滚旧快照/超时同样回滚/定格在飞被新代次顶掉迟到作废/渲期计非闲（内存门判据）；假引擎 freezeBehavior 可控 + gate 挂起
│   │   │           │   ├── RichSnapshotHeightTest.kt · 一屏规则表驱动 10 例：超一屏封顶/恰等/不足一屏按内容高收（白底一寸不留）/横屏屏比照算/一屏超单边帽按 4096/内容非正兜 1/屏比非正兜 1
│   │   │           │   ├── RichFreezeCaptureTest.kt · DOM 摄取 7 例：decodeEvalJson 解 JSON 编码回传（换行/引号/非 ASCII/unicode）/null 字面量与非串值归 null/坏 JSON 归 null/定格 JS 契约（IIFE·克隆路·剥 script·doctype）/与 Json 原语解码等价
│   │   │           │   └── CachedRichRenderEngineTest.kt · 缓存装饰定格通道 2 例（真临时目录 + runBlocking）：常规命中仓零委托/document ≠ null 跳读仍真渲 + 同键覆盖后常规通道命中即定格产物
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
│   │       │   ├── R2MediaSettings.kt · 直连桶和 S3 凭据配置。
│   │       │   ├── MediaSettingsScreen.kt · 网关配对、生成去向和图片 URL 授权。
│   │       │   ├── SettingsScreen.kt · 设置主页内容（home 的「设置」页签，由 app 壳经 HomeScreen(settingsSlot) 注入）：钉死顶栏（component/SettingsTabTopBar）+ 滚动列首用户头（component/SettingsUserHeader）+ 五大分区分组气泡（服务配置在 component/SettingsServiceGroup，通用/功能/数据/调试四气泡在 component/SettingsGroups）；不套 SettingsPage 骨架、不铺底色（底色归页签容器）；2026-10-19 ③起底栏悬浮盖板——本页内容全出血铺到屏底从栏底滚过，收 bottomOverlayInset（app 壳经接缝传入的悬浮栏总高）垫滚动末端内衬；18 子页各自套 SettingsPage 骨架（含全局配置 feature:globalconfig / 语音 feature:voice / 技能 feature:skill 三页〔skill M6〕）
│   │       │   ├── SettingsPreferencesScreen.kt · 偏好设置首页：五入口（外观/聊天/**布局**/通用/调试）融合成一个气泡 → 各自子页（布局 2026-10-24 新增，位置 = 聊天下方、通用上方，图标 AppIcons.Layout，副标题「组件的形式以及布局方式」；调试入口图标 = AppIcons.Settings_Developer，2026-10-24 起换源 developer_tiaoshi.svg）
│   │       │   ├── PreferenceLayoutScreen.kt · 偏好·布局子页（2026-10-24）：分区「主页面」→ 顶栏布局两档滑动胶囊（简洁默认 / 普通）；简洁 = 悬浮圆底盘按钮 + 吃「毛玻璃效果」闸，普通 = 现行标题顶栏
│   │       │   ├── PreferenceVisualScreen.kt · 偏好·外观子页（三分区气泡在 component/PreferenceVisualGroups.kt，本页只留接线 + 字号/字重滚轮弹窗）
│   │       │   ├── PreferenceChatScreen.kt · 偏好·聊天子页（内容渲染五门〔Markdown/公式/正文 HTML/图表 Mermaid/代码块 HTML——后两门 = 富内容 A/B 门，正文 vs 代码块文案区分坑点〕+ 消息展示六项 + 聊天行为三开关，三分区气泡在 component/PreferenceChatGroups.kt，聊天行为三项仅落盘未接线）
│   │       │   ├── PreferenceGeneralScreen.kt · 偏好·通用子页（启动逻辑单气泡〔已接启动恢复链〕）
│   │       │   ├── PreferenceDebugScreen.kt · 偏好·调试子页（网络「记录 HTTP 响应体」单气泡〔已接线〕：app 订阅偏好流写 HttpCaptureGate，抓包页响应体采集随之开关，拨动下一条请求生效）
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
│   │       │   │   ├── ChatHeaderStyleChip.kt · 顶栏布局二选一芯片（SlideSelectChip 两档薄壳：简洁/普通，简洁默认居中）
│   │       │   │   ├── LayoutGroups.kt · 布局子页分区气泡 LayoutHomePageGroup（「主页面」= 顶栏布局项 + 单行说明「简洁=全屏 / 普通=顶栏」〔maxLines=1，原 22 字文案会被尾部 88dp 胶囊挤成两行，2026-10-24 压缩〕；后续主页面形态项同进本文件）
│   │       │   │   ├── ColorModeIcon.kt   · 颜色模式图标

│   │       │   │   ├── SettingsServiceGroup.kt · 「服务配置」气泡：助手/提供商/预设/世界书/正则表达式五入口（无状态只发回调）
│   │       │   │   ├── SettingsGroups.kt · 设置主页四分区气泡合集（通用=颜色模式+偏好+全局配置〔副标题 全局默认参数，图标 Settings_Config〕/ 功能配置=本地工具+MCP+知识库+**技能〔skill M6：知识库下方、记忆上方，图标 Settings_Skill〕**+记忆+工作环境+语音 / 应用数据=数据详情+导入和导出〔左侧图标与知识库同款 Settings_Knowledge〕/ 功能调试 + colorModeSupportingText）
│   │       │   │   ├── SettingsTabTopBar.kt · 设置主页钉死顶栏（56dp titleLarge 纯标题无返回箭头；surfaceContainerLow 底色盖状态栏，先 background 再 statusBarsPadding）
│   │       │   │   ├── SettingsUserHeader.kt · 设置页顶部用户头：裸行，左 52dp EntityIcon（entityAvatarStyle）右名称 titleMedium（显式 onSurface：宿主链无 Surface），整行 clickable 进资料页；数据自取 SettingsRepository.userProfile（DataStore 流，首帧值走 userProfileSnapshot() 同步镜像快照而非默认值）；只有头像挂 UserProfileSharedKeys 整元素配对飞行（桥 = app 壳 SharedTransitionBridge，作用域缺失回退）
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
│   │       │   ├── ProviderUiState.kt · 提供商列表、模板选择与删除确认状态
│   │       │   ├── ProviderViewModel.kt · 提供商列表 VM，管理排序与删除，点模板按默认配置落库，成功后发布待打开详情
│   │       │   ├── ProviderTemplate.kt · 官方渠道与通用 API 格式模板定义，集中配置名称、地址和图标
│   │       │   ├── ProviderScreen.kt · 提供商列表页薄壳（VM 注入 + 收集 uiState；骨架见 component/ProviderListContent）
│   │       │   ├── ProviderDetailUiState.kt · 提供商详情状态（格式/名称/APIKey + savedName 已存名快照（顶栏标题绑此，保存成功才回写；2026-10-22 不再画 logo）+ **单份**地址&路径 + enabled + thinkingPassback（思考回传开关，2026-11-10 默认开）+ 归属模型 + 自动获取目录 + 保存校验错误标 + testing 连接测试中）
│   │       │   ├── ProviderDetailViewModel.kt · 提供商详情 VM（load 回填单份 + 格式**只读**无切换入口 + 保存校验非空·通过即回写 savedName 快照 + 模型增删 + **订阅 ModelRepository.models 热流**让编辑子页保存后列表即时跟上 + 启用/思考回传双开关即时落库（onToggleThinkingPassback 同款，2026-11-10）；**进模型页唯一自动获取**（onRefreshModels 传 forceRefresh=true 打真网络，已有请求在飞时直接跳过）；获取圆不再触发获取；**连接测试** = 未保存草稿配置 + 最小请求〔ping/maxTokens=16/15s 超时〕；**2026-11-14 起 onTestConnection(modelId?) 可指定模型**（挑选器传库主键；非 CHAT/已删/空 ⇒ 经 pickTestModel 回落第一个 CHAT，绝不因此不打网络——旧行为只是该函数的「无指定」分支）；保存与测试回执走 events 单流给 Snackbar）
│   │       │   ├── ProviderDetailScreen.kt · 配置与模型页签，接线保存、测试与添加，进入模型页时获取目录
│   │       │   ├── ModelEditUiState.kt · 模型新增/编辑页状态（providerId/modelId/draft/providerType/**providerKind**/isEdit/loaded/saving/missing + canSave=ID 与显示名非空）
│   │       │   ├── ModelEditViewModel.kt · 模型新增/编辑 VM（新增空草稿戳 providerId；编辑按 id 回填、已删置 missing 不回落新建；**类型候选按提供商种类给，保存前再做种类守卫**；新增 ID→显示名镜像/人工改名脱钩；**模型级思考归一（等于协议默认存 null）**；脏判定 + 显式保存 upsert + events 回执）
│   │       │   ├── ModelEditScreen.kt · 模型编辑子页薄壳（**SettingsTabsPage 两页签「基本配置 / 思考字段」** + 顶栏保存 + 返回脏确认 + missing 回退；create/edit 同页，modelId 为空=新增）
│   │       │   ├── component/      · 提供商私有子组件（列表骨架/详情页骨架/配置/模型 + 弹窗）
│   │       │   │   ├── ProviderListContent.kt · 列表页无状态骨架（SettingsPage 骨架 contentScrollable=false——列表体自持 LazyColumn fillMaxSize，页边距/底距归骨架；右上新建 / 公共 EntityCard 纵列表 + 整卡长按拖拽排序（reorderable + 拖拽缩放 0.95）+ 行尾三点弹层入口 / 三点动作弹层·新建·公共 ConfirmDeleteDialog 挂载；副标题=格式名·已禁用文字表达，禁用不整卡着色）；主件只留菜单目标态，拖拽机器整台下沉 ProviderReorderableList
│   │       │   │   ├── ProviderDetailContent.kt · 公共设置页骨架，测试按钮锚定公共模型选择器，列表限当前提供商的已挂载聊天模型
│   │       │   │   ├── ProviderDialogs.kt · 提供商格式显示名和删除动作菜单
│   │       │   │   ├── ProviderTemplateSheet.kt · 底部模板列表，显示名称和端点路径，点选直接创建并进入配置
│   │       │   │   ├── ProviderConfigContent.kt · 提供商配置内容（**首行 API 格式只读行 = 公共 `ReadOnlyFieldRow`**——创建即定型、无切换入口；四输入框走公共 EditorTextField：名称/APIKey/API 地址/路径，地址·路径带 isError+supportingText 错误态；**思考回传开关（2026-11-10）= 公共 PlainToggleRow 裸行**，位置在「路径」下方、「启用提供商」上方，默认开、即时落库，语义 = 历史轮思考内容是否随请求发回；**启用开关 = 公共 PlainToggleRow 裸行无气泡即时落库**（2026-11-10 两次法则上提 designsystem，私有原件已删；Switch 配色走公共 editorSwitchColors）；保存入口 = 详情页底部右圆（2026-10-22；顶栏文字保存已撤）；连接三字段内聚 ProviderConnectionFields）
│   │       │   │   ├── ProviderModelsContent.kt · 归属模型内容（2026-10-31 模型编辑改独立子页：本件不再挂表单弹层；单列模型行卡列表〔整卡/行尾「设置」同路 → onModelClick 导航到 ModelEditRoute〕；挑选器弹层由详情页 showPicker 驱动；卡片长按 = 删除确认，挑选器**取消勾选**卸载走静默路径；列表底部避让 = segmentTabClearance）
│   │       │   │   ├── ModelEditSections.kt · 模型编辑页表单体（基本区：模型 ID 编辑只读/显示名，**两个框都不给示例占位**（2026-11-12 用户令：不允许举例模型）/**类型候选 = providerKind.modelTypes()（MODEL 只四档：聊天/嵌入/图像/重排）**；CHAT 区：**三数值参数小组（上下文窗口/温度/Top-p）组内 8dp 紧挨**——上下文窗口纯数字空串=0〔占位 262000〕+ 采样双件温度/Top-p 小数框〔#70 D11：留空 = 关闭不进请求体，量程 SAMPLING_* 各自校验，两位小数 Locale.US〕；输入模态走公共 SegmentedMultiChoiceRow，能力多选已随 ModelAbility 退役）
│   │       │   │   ├── ModelEditDiscardDialog.kt · 模型编辑页返回脏确认（未保存丢弃提示，不自动保存）
│   │       │   │   ├── ModelThinkingContent.kt · 「思考字段」页签体（模型级 ThinkingConfig 模板/档位/选中/预览；非 CHAT 只出提示；顶部协议/实时生效提示卡已删，页内只有分区）
│   │       │   │   ├── ModelThinkingSections.kt · 思考分区/模板等宽编辑/预览/当前档位滑条（ThinkingLevelSlider 公共件）
│   │       │   │   ├── ModelThinkingLevels.kt · 思考档位行编辑（序号+名/值 CompactTextField+删除；仅剩 1 档 shake 拒绝；全宽添加按钮）
│   │       │   │   └── ModelPickerSheet.kt · 模型挑选弹层（单列模型行卡列表，点行卡**抬手即切换挂载**〔M3 标准点击 + 涟漪〕；同行连点窗口 300ms 把第二击并入上一次意图、目标态按「设为该态」幂等执行；搜索框无 label 裸框穿公共皮肤 editorFieldColors+12dp 圆角）；主件只留查询态+全选判定+弹层骨架，搜索框/全选行/结果列表（含过滤）各自私有子件
│   │       │   ├── navigation/ProviderRoute.kt · ProviderRoute（data object）+ ProviderDetailRoute(providerId) + ModelEditRoute(providerId, modelId?〔null=新增〕)
│   │       │   └── di/ProviderModule.kt · providerModule：viewModelOf(ProviderViewModel, ProviderDetailViewModel, ModelEditViewModel)
│   │       └── res/values/strings.xml · 提供商文案 + 模型表单/挑选器（provider_*（含 已禁用/启用提供商/启用思考回传（2026-11-10）/ 模型卡长按删除的确认标题·正文）/ model_* / settings_back 等）
│   │   └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│   │       └── java/com/mine/minechat/feature/provider/
│   │           ├── ProviderViewModelTest.kt · 列表 VM 单测 6 例：拖拽排序纯内存换位（拖拽中回流被掩蔽、finish 才单次落库、未拖零写）/ 新建校验（空白拦截、trim、按格式回填默认地址路径、UUID id）/ 删除确认弹窗态机
│   │           ├── ModelEditViewModelTest.kt · 模型编辑 VM 单测 13 例：新增空草稿戳 providerId / 编辑回填不脏 / 已删 missing 不回落新建 / 类型始终可改 / 空 ID·名不落库 / 新增保存戳 providerId 且 id 留给仓库 / 编辑保存保主键 / 脏判定（新增+编辑）/ 新增 ID→显示名镜像 / 人工改名脱钩 / 编辑态 ID 结构只读 / 模型级思考默认跟随协议 / 非 CHAT 忽略思考
│   │           ├── component/ModelEditContentLayoutTest.kt · 模型编辑表单体布局冒烟 3 例：新增空草稿 / CHAT 编辑（窗口·输入模态·能力）/ IMAGE 编辑（CHAT 专属区隐藏）
│   │           ├── component/ModelThinkingContentLayoutTest.kt · 「思考字段」页签布局冒烟 2 例：CHAT 全编辑器 / 非 CHAT 只出提示
│   │           ├── ProviderDetailFakes.kt · 详情 VM 系共享测试假件（2026-11-14 拆出，因单测文件撞 300 行硬门）：FakeProviderRepository / FakeModelRepository（复刻「id 空 = 新挂载铸 UUID」）/ FakeRemoteModelRepository / FakeChatStreamRepository + storedProvider() / model() 构造器
│   │           ├── ProviderDetailViewModelTest.kt · 详情 VM 单测 10 例：load 回填与未命中默认 / 三重保存守卫与标红 / savedName 快照 / 单行清洗 / enabled 草稿隔离即时落库 / 远端拉取静默失败 / 模型增删戳 providerId 并重拉 / **连接测试用未保存草稿 + 第一个 CHAT 模型（跳过 IMAGE，无指定模型时的回落口径）** / **无 CHAT 模型不发请求**
│   │           └── ProviderTestModelPickTest.kt · 测连接选模型 3 例（2026-11-14）：**指定模型优先于字母序第一个** / 指定非 CHAT 或已删 ⇒ 回落第一个 CHAT（不因此不打网络）/ pickTestModel 纯函数四分支
│   ├── assistant/                  · 助手
│       ├── build.gradle.kts        · [构建配置·不展开]
│       ├── AndroidManifest.xml     · 模块清单（空壳）
│       ├── src/main/
│           ├── java/com/mine/minechat/feature/assistant/
│           │   ├── AssistantUiState.kt · 助手列表状态（AssistantListItem，含模型名）
│           │   ├── AssistantViewModel.kt · 助手列表 VM（combine 助手 + 模型 → 解析模型名；导卡建助手/删助手 = 委托 core:domain AssistantCardImport/AssistantDeletion 级联用例〔模型 id 本机解析传入〕；导出 = 聚合助手+私有书+私有正则经 CharacterCardWriter 出 V2 JSON，两段式 pendingExportJson 暂存）
│           │   ├── AssistantScreen.kt · 助手列表页（右上 + 新建/导角色卡即建，点按进详情；头像/名字挂共享元素 key 飞详情页；导入/导出成败均走全局提示条（宿主 = app 根层 AppSnackbarRoot，失败 = Error 红条））；SettingsPage 骨架（contentScrollable 随列表空否；骨架已无 snackbarHost 槽），空态 = 公共 EmptyStateHint 双轴居中；AssistantScreenContent 只留弹层目标态，菜单弹层/删除确认私有子件
│           │   ├── AssistantListDialogs.kt · 列表页弹层两件：三点操作弹层（公共 EntityActionSheet 薄委托：复制/导出（角色卡 V2 JSON）/删除，默认助手只显复制，首字/图像头像头）+ 新建弹窗（名称直建 + 角色卡 PNG/JSON 导入按钮行）；删除确认 = 公共 ConfirmDeleteDialog（AssistantScreen 挂载）
│           │   ├── CardImportLauncher.kt · 角色卡导入选文件 launcher（GetContent 选 PNG/JSON → 查显示名 → 读字节 → CharacterCardJsonParser 解析；成功回 onParsed、失败回 onFailed 交提示条）
│           │   ├── AssistantDetailUiState.kt · 助手详情中枢状态（id + 实时 assistant 镜像）
│           │   ├── AssistantDetailViewModel.kt · 助手详情中枢 VM（ensure id 落库 + 实时镜像；新建即落库「新助手」）
│           │   ├── AssistantDetailScreen.kt · 助手详情＝导航中枢：头（共享元素）+基础设定〔设定/模型配置/Tavern 绑定〕+功能配置〔本地工具（#67：勾选 = 常驻）/记忆——MCP 行已退役〕+提示工程〔角色卡/世界书/正则——助手级系统提示已移除〕；无保存按钮，子页即时编辑
│           │   ├── AssistantEditViewModel.kt · 助手子页编辑 VM（子页共用：任意 setter 内容有变即落库，**相等早退**——越界/同值编辑零副作用〔2026-10-21 修复〕；含角色卡字段 setter + 整卡导入（AssistantCardMapper.overlay，本机配置保留） + providers 只读流 + 压缩四 setter（onCompressModelSelect/TriggerPercentChange/KeepPercentChange + **onCompressModeChange**〔2026-10-27 方式枚举：存储派生不新增键——切手动=触发档归零、切自动=关着落 DEFAULT_COMPRESS_TRIGGER_PERCENT(75)、已开着保持原档〕）；**思考已下沉模型级，本 VM 不再有 onThinking***；取值口径在 core:domain TaskModelResolver）
│           │   ├── AssistantModelConfigScreen.kt · 模型配置子页（两大分区：模型设置〔聊天+压缩模型(空=压缩整体不可用)〕/ **上下文压缩**〔2026-10-27 用户令独立分区：压缩方式枚举居首(手动⇔trigger=0、自动⇔>0) + 触发比例(手动下停用) + 保留比例〕——参数设置分区〔温度/Top-p〕已随采样归模型级退役〔#70 D11〕、思考行早已撤归模型编辑页）；主件只留 collect/load + ConfigSheet 一枚可空枚举弹层态（⚠ 多 boolean 会爆 60 行门；**模型选择不走此态**——2026-11-11 迁 ModelSettingSection 行内锚定菜单，枚举只剩压缩四弹层）；压缩模型经 TaskModelResolver 取，胶囊名与压缩分区可用性判据**同源解析**；菜单候选 = chatModels（chatSelectable 只留 CHAT），名字解析/压缩窗口判据仍吃全量 models；分区/弹层宿主在 component/
│           │   ├── AssistantModelConfigSheets.kt · 弹层宿主：AssistantModelConfigSheets 只分发 + **CompressSheets**（2026-10-27：压缩方式 SingleOptionPickerDialog〔manual/auto UI 内部 id，不进库〕+ 触发/保留两滚轮——档位表与换算走公共件 CompressWheels，**表内无「关闭」档**，关自动的语义由方式枚举承担）；采样滚轮已随采样归模型级退役（#70 D11）；模型选择弹层已随 2026-11-11 统一平铺菜单退役（原 ModelPickerSheets 删除）；show = open == ConfigSheet.X，确认即写库 + onClose
│           │   ├── AssistantSettingsScreen.kt · 助手设定子页（头像实图+背景图行点按弹居中挑选弹窗、长按弹移除确认，背景不透明度滑条走 designsystem HollowThumbSlider 空心环皮肤）；主件只留 collect/load + 相册 launcher + 两弹窗态，六分区件在 component/AssistantBackgroundSections.kt、WideCapsule 在 component/WideCapsule.kt
│           ├── navigation/AssistantRoute.kt · 助手路由族：AssistantRoute + AssistantDetailRoute(assistantId?) + ModelConfig/Settings/TavernBinding/Prompt/Thinking 五子页 + AltGreetings 备用开场白子页；共享元素 key 两枚 assistantAvatar/NameSharedKey（两端配对）
│           │   ├── AssistantPromptScreen.kt · 角色卡子页（名称/描述/开场白 + 备选开场白与更多角色字段展开条目同气泡组）；主件只留 collect/load + 展开态 + 分区调用（分区件在 component/AssistantPromptSections.kt），CardField 用 component/CardField.kt
│           │   ├── AssistantAltGreetingsScreen.kt · 备选开场白子页（每条一卡，输入框 = CursorFollowTextField 公共多行框 3~8 行 + 删除确认；添加入口 = 顶栏右上「+」+ 空态 = EmptyStateHint 双轴居中（空列表不塞占位卡）；删除确认弹窗私有子件 GreetingDeleteDialog）
│           │   ├── BackgroundPicker.kt · 背景图选择居中弹窗（横排「照片/链接」两键，URL 走二级输入弹窗——公共 TextInputDialog 薄委托；预览/移除已移——移除改设置页行长按）
│           │   ├── AssistantTavernBindingViewModel.kt · Tavern 绑定 VM（1:1:1 语义：presetId 直写 / referencedWorldBookIds·referencedRegexScriptIds 单元素列表换绑，清除=空；**promptMode 助手级注入模式即时 upsert**（B5）；候选三流只列全局库）
│           │   ├── AssistantTavernBindingScreen.kt · Tavern 绑定子页（**顶部注入模式气泡**〔B5 总闸：值随模式带生效说明——SIMPLE「下方绑定暂不生效」/PRESET「绑定生效中」；点开复用 TavernBindingDialog 两选，值域恒 SIMPLE/PRESET 禁第三档〕+ 三大气泡选择器 ①预设 ②世界书 ③正则，宽胶囊样式对齐背景图气泡；点选弹窗暂选+「确定」提交换绑，长按已绑气泡行弹 ConfirmDeleteDialog 解绑，VM 即时 upsert 无保存按钮；SIMPLE 下绑定仍可保存只是不消费——D5）；BindingKind 枚举与两弹窗宿主在 component/TavernBindingDialogs.kt，主件只留 collect/派生绑定/invoke；2026-10-26：四气泡改用公共 `BindingBubble`（聊天注入页 / 全局配置页同件，私有副本已删）
│           │   ├── TavernBindingDialog.kt · 绑定候选居中弹窗（AlertDialog + TavernBindingOption；候选行 = 公共 EntityOptionRow，点行暂选〔行尾圆圈随选标记、不提交〕，右下「确定」提交/左下「取消」丢弃，限高滚动，空库提示且「确定」禁用）
│           │   ├── ImageStore.kt · 相册选图复制到私有目录 helper（背景图/头像共用）
│           │   ├── component/      · feature 级子组件（助手各子页分区/弹层 + 跨页共用字段件；无状态回调上抛）
│           │   │   ├── CardField.kt · 角色卡字段卡片（标题+输入框：多行走 CursorFollowTextField min~max 行增高、框内滚动光标跟随 / 单行走 OutlinedTextField，两分支共 14dp 圆角+Preview；internal 供角色卡页+三子页共用）
│           │   │   ├── AssistantPromptSections.kt · 角色卡页三分区（无状态回调上抛）：PromptBasicFields（名/描/开场白三字段卡）+ PromptBubbleFieldsGroup（备选开场白入口+可展开条目，展开态上提主件 rememberSaveable）+ PromptAdvancedFields（性格/背景/对话示例展开内容）+ ArrowTrailing 入口箭头 + CardEntryIconSize（PromptMoreSettingsGroup 三入口已随卡字段退役 2026-11-11）
│           │   │   ├── AssistantBackgroundSections.kt · 助手设定页六件（无状态回调上抛）：SettingsAvatarHeader（头像共享元素飞行+相册挑回调）/BackgroundGradientGroup（渐变开关）/BackgroundPickGroup（背景图宽胶囊行，仅已设背景长按移除）/BackgroundPreviewImage（全貌预览）/BackgroundOpacityGroup（HollowThumbSlider 不透明度）/SettingsBackgroundDialogs（两弹窗）
│           │   │   ├── AssistantModelConfigParts.kt · 【2026-11-13 两行模型菜单改 toggle + AppPopover 收口】模型配置页部件：ModelSettingSection（**2026-11-11 模型选择统一平铺菜单**：聊天/压缩两行行内锚定 ModelSelectMenu〔菜单态 = 私有 ModelMenu 枚举住本件；长按当前项 = 解绑，**确认弹窗住本件**〔ConfirmDialog 盖在菜单上，取消缩回菜单〕，确认写空串 = 未配置〕+ 标题+副标题+ModelCapsule 宽胶囊气泡〔2026-10-27 胶囊上提公共件，原私有 ChatModelCapsule 退役〕）；ParamSettingSection/ParamWheelSheet/paramLabel 纯函数已随采样归模型级退役（#70 D11）
│           │   │   ├── AssistantCompressParts.kt · 上下文压缩件：CompressSetting（triggerPercent/keepPercent/windowTokens/modelReady 四字段载体；两个「不可用」条件是**并列**的——未配压缩模型 / 聊天模型行不存在〔未手填按默认 262000〕）+ **CompressSection**（2026-10-27 用户令独立分区：压缩方式枚举居首〔存储派生：手动⇔trigger=OFF、自动⇔>0，不新增键；手动下触发比例行停用胶囊「—」〕+ 触发比例 + 保留比例，desc 经 CompressionPlanner.rulerTokens 把百分比换算成实际 token）+ triggerDesc/keepDesc + ChoiceWheelSheet（滚轮宿主）+ tokenAmountText〔整数算术，不引 Locale ⇒ 不冒「38,4k」〕；档位表/换算 2026-10-27 上提公共件 CompressWheels（原私有八件纯函数退役）；⚠ compressTargetTokens 只在聊天页压缩弹窗
│           │   │   └── TavernBindingDialogs.kt · Tavern 绑定页两弹窗宿主：BindingKind 枚举（internal）+ TavernBindingPickerDialogs（三种挑选器按 kind 分发，选项由调用方派生表达式预建）+ TavernBindingClearDialog（长按解绑确认）
│           │   └── di/AssistantModule.kt · assistantModule：AssistantCardImport/AssistantDeletion 两 single（core:domain 级联用例装配；Deletion 六依赖 = 仓库+记忆+会话+日程+待办+选中态，2026-11-03 会话级附属清理；**2026-11-14 G2：Deletion 增双内核钩子装配——onBeforeCascade 逐会话 cancelSession+await(帽 5s)、onAfterCascade 逐会话 forget；模块加 core:kernel 依赖**）+ viewModelOf(AssistantViewModel, AssistantDetailViewModel, AssistantEditViewModel, AssistantTavernBindingViewModel)
│           └── res/values/strings.xml · 助手文案（assistant_*，含上下文压缩压缩模型/触发比例/保留比例/聊天模型未配置或已删除 四条可读提示 + 模型弹层长按取消选择三条 assistant_model_deselect*；**思考子页文案整链已删**）
│       └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│           └── java/com/mine/minechat/feature/assistant/
│               ├── AssistantViewModelTest.kt · 列表 VM 单测 4 例（真 AssistantCardImport/AssistantDeletion 用例 + fake 仓库，ChatSelection 用 fake SelectionStore/SessionRepository 垫底；Deletion 2026-11-03 增 SessionRepository/TodoListStore 垫片与同包 LayoutScheduleRepository 复用——delete() 不在测面）：模型名映射回退（悬空 id 回裸值、空显示名回 wireId）/ isDefault 仅默认助手 / onCreate·onCreateFromCard 模型回填 / onExport 命名
│               ├── AssistantDetailViewModelTest.kt · 详情 VM 单测 4 例：load(null) 恰建一条「新助手」（首模型回填）/ 二调幂等 / 既有 id 零 upsert 且镜像随子页回写 / 空模型库回退 ""
│               ├── AssistantEditViewModelListFieldsTest.kt · 编辑 VM 列表字段单测 2 例：备用开场白增改删与越界守卫（相等早退：内容不变零落库；cardTags/groupOnlyGreetings 两例已随卡字段退役 2026-11-11）
│               └── LayoutListFakes.kt · 列表页 VM 依赖替身（2026-11-03 随 Deletion 六依赖补齐）：LayoutMemoryRepository/LayoutSessionRepository（含 sessionIdsOfAssistant 空表）/LayoutScheduleRepository（deleteBySession 空实现，其余布局期零调用统一 TODO——碰写路径即红）/LayoutSelectionStore + layoutListViewModel 装配函数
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
│           │   ├── LocalToolsScreen.kt · 本地工具列表页（**#67 池子管理面之一**）：ToolCatalog.all() 按组动态聚合工具集（含 search 组）；toolSetDisplayName/toolSetSubtitle 组 id→中文名/简介（内聚，详情页共用；skill M6：新增「技能」分区〔SKILL_TOOL_ID 过滤〕与 skill 组名/简介映射；**mobile M1：新增「Mobile use」分区〔MOBILE_TOOL_ID 过滤〕与 mobile 组名/简介映射** + **2026-11-14 M2：新增「配置管理」分区〔APP_CONFIG_TOOL_ID 过滤〕与 appconfig 组名/简介映射**）
│   │   │   ├── ToolsHubScreen.kt · **工具集合**页（2026-10-29 用户裁定：本地工具 + MCP 合并；D11 三源同构）：`SettingsTabsPage` 底部药丸三段 = 本地工具（默认第一）/ MCP / 插件；MCP 段复刻独立页的新增/动作/删除三弹层；插件段 = 「+」二选一（zip 导入 / **从工作环境安装**——生成区扫描免 zip，导入全链 UI 收拢 PluginImportHost）；两段内容体 = LocalToolsContent / McpServersContent(embedded) / PluginContent
│           │   ├── PluginContent.kt · 插件分区内容体（2026-11-10 对齐 MCP 列表同款公共件）：EntityCard 行 = **左侧 EntityIcon 图标 + 主标题 + 副标题（v版本 · N 工具 · 权限）+ 右侧三点（卸载入口，三点菜单 + 确认弹窗在 ToolsHubScreen）**；启停 Switch 收进详情页，列表不再带开关；点行直进详情；空态 = 公共 EmptyStateHint 双轴居中（MCP 页同款结构）
│           │   ├── PluginDetailScreen.kt · 插件详情页（2026-11-10 收口，纯工具源无 UI DSL）：**第一分区 = 工具**（一工具一张可编辑「给模型的描述」卡，卡间 2dp 与本地工具同口径）；**最下方 = 配置区**（启用插件裸行 PlainToggleRow 同提供商详情 + 版本/权限 ReadOnlyFieldRow 只显示）；**卸载不在本页——收进列表行三点菜单**
│           │   ├── PluginDetailViewModel.kt · 插件详情 VM（2026-11-10 对齐本地工具详情）：清单流直通（页内按 id 现取）+ **工具描述覆盖（防抖 300ms 落盘，同本地工具一张覆盖表）**+ 启停直达管理器（IO 可注入；卸载口已删——归列表三点）
│           │   ├── PluginViewModel.kt · 插件分区 VM：清单流（PluginManager.plugins）+ importZip（暂存预检，IO 调度器可注入）+ **scanDevPlugins/stageDev（生成区扫描→送审，keepSource = 装后保留源目录重装即升级）**+ confirmInstall（授权后落地，撞名在安装门拒）+ 启停/卸载/错误流
│           │   ├── PluginInstallDialog.kt · 授权安装弹窗（D6 安装门 = 提示注入自产插件威胁的最后闸）：manifest 摘要（版本/权限/工具清单）→ 用户确认才落地
│           │   ├── PluginImportHost.kt · 插件导入宿主（2026-11-09 收窄改形）：「+」二选一动作面板（zip 导入 / 从工作环境安装）+ 生成区候选选择弹窗（空 = 可读提示「去工作区写 manifest.json + main.js」）+ 授权安装弹窗 + 导入失败提示——插件导入全链 UI 收拢一处，ToolsHubScreen 只留开关
│           │   ├── LocalToolsDetailScreen.kt · 本地工具集详情页（多工具并行）：一个工具一张可编辑「给模型的描述」卡（ToolDescriptionCard 自由容器，**卡间 2dp〔cardGroupItemSpacing，2026-11-10 用户拍板，与插件详情同口径〕**）；**per-tool 禁用/常驻两开关（D7）已于 2026-11-10 退役**；有工具级配置项的组（Hanime1 → Cookie；**Mobile use → 无障碍状态**）右上角设置按钮
│           │   ├── LocalToolsDetailViewModel.kt · 工具集详情 VM：load(groupId) 载入 → 防抖写覆盖描述（300ms；D7 禁用/常驻两开关已于 2026-11-10 退役，构造只剩 catalog + descriptionRepo）
│           │   ├── AssistantLocalToolsScreen.kt · 助手·本地工具开关页（纯开关页无页签：SettingsPage + **九分区全套**〔mobile M1：+ Mobile use 分区；**2026-11-14：+ 配置管理分区〔AppConfigToolsSection，appconfig 组〕**〕+ 绑定三件原位——知识库/工作环境/生图模型弹窗；**#67：勾选语义 = 常驻**——勾 = 进上下文，不勾 = 沉池子靠 search_tools 揭示）
│           │   ├── AssistantLocalToolsViewModel.kt · 助手本地工具 VM（load + onToggleTool 即时 upsert + 三绑定流与换绑；#67：勾选 = 常驻组，写 Assistant.localTools；**v2：memoryAuto 开关已随三级闸门退役**）
│           │   ├── SessionLocalToolsViewModel.kt · 会话·本地工具 VM（#54）：读写**当前会话 config 快照**（继承助手值，勾选语义 = 常驻，#67）；MCP 姊妹 VM 已退役；**v2：memoryAuto 生效值流与写口已随三级闸门退役**
│           │   ├── SessionToolsBodies.kt · 会话级本地工具内容的**无页壳版**：`SessionLocalToolsBody`（**九分区**〔mobile M1：+ Mobile use；**2026-11-14 M2：+ 配置管理 AppConfigToolsSection**〕+ 三绑定弹窗；#67 终版——MCP body 已退役，会话不承载 MCP 配置）；展示链 config ?: fallbackConfig ?: SessionConfig()——结构首帧恒在同构占位，禁空→满裸弹（2026-11-06）+ **TaskToolsBody（2026-11-10 新，public：自动化任务工具页正文——同一套分区组件，绑定三回调传 null = 绑定行不渲染〔任务无资源存储位〕，数据面 = 任务 toolGroups 合成 config）**
│           │   ├── WebSearchToolsScreen.kt · 网页搜索工具列表、空态和工具描述编辑
│           │   ├── WebSearchListScreen.kt · 搜索服务配置列表、厂商选择和删除菜单
│           │   ├── WebSearchListViewModel.kt · 观察搜索服务配置与删除实例
│           │   ├── WebSearchSettingsScreen.kt · 搜索服务的厂商配置与启用开关
│           │   ├── WebSearchSettingsUiState.kt · 搜索连接草稿与测试状态
│           │   ├── WebSearchSettingsViewModel.kt · 搜索连接保存、试搜与独立启用写入
│           │   ├── HanimeSettingsScreen.kt · Hanime1 工具设置页（Cookie 配置：说明文 + `ToolDescriptionCard`〔自由容器卡，CursorFollowTextField 3~8 行〕，防抖落盘即时生效；后续该组工具级配置往本页加）
│           │   ├── HanimeSettingsViewModel.kt · Hanime1 设置 VM（cookie StateFlow + 防抖 500ms 写 ToolSettingsRepository）
│           │   ├── MobileSettingsScreen.kt · Mobile use 设置页（mobile M1+M2+M3）：分区「无障碍」= 状态行 + 未启用「去启用」行（ACTION_ACCESSIBILITY_SETTINGS）；分区「视觉通道」（M2）= 截图授权状态行 + 未授权「去授权」行（onEnableCaptureClick 回调，系统确认框 launcher 住 app 壳 entry）；分区「ADB（Shizuku）」（M3）= 三态状态行（success/warning/danger）+ 未授权「授权」行；本模块不依赖 core:mobile
│           │   ├── MobileSettingsViewModel.kt · Mobile use 设置 VM（enabled + captureReady + adbState 三流 stateIn；init refresh 兜底窗口期；onRequestAdbPermission 转发）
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
│           │   │   ├── McpServerToolsContent.kt · 工具页（按连接状态提示 + 每工具一张 `ToolDescriptionCard`〔可编辑「给模型的描述」CursorFollowTextField 3~6 行；同页同因不从 CardGroup.supporting 走〕）
│           │   │   ├── ToolDescriptionCard.kt · 工具页「标题 + 长文本编辑」公共卡（本地工具详情 / MCP 工具清单 / Hanime Cookie 三处共用）：Card { Column { 标题; 可选说明; CursorFollowTextField } }；硬约束：多行可编辑框不许进 CardGroup supporting 槽
│           │   │   ├── KnowledgeBindDialog.kt · 助手绑定知识库弹窗（单选列表：首项「不绑定」="" 软引用解绑 + 每库一项；候选行 = 公共 EntityOptionRow；选中即换绑落库收弹窗）
│           │   │   ├── SearchToolsSection.kt · 搜索分区的网络搜索、萌娘百科、谷歌搜索、Hanime1 和网页抓取常驻集合开关
│           │   │   ├── WorkEnvToolsSection.kt · 「工作环境」分区（组开关 + 绑定工作环境弹窗入口；勾选 = 常驻；**onBindWorkEnvClick 可空 = 绑定行可省略〔2026-11-10 任务工具体〕**）
│           │   │   ├── MemoryToolsSection.kt · 「记忆」分区（**v2 单开关行**：memory 组开关〔勾选 = 聊天中常驻工具声明〕；「自动记忆」开关行已随三级闸门退役——启停 = 自动化页「记忆沉淀」任务 Switch）
│           │   │   ├── MobileToolsSection.kt · 「Mobile use」分区（mobile M1：mobile 组开关行，勾选 = mobile_* 十一件常驻；会话/助手/任务三配置体共用，Agent 分区之后）
│           │   │   ├── SkillToolsSection.kt · 「技能」分区（**2026-11-11 配置面补齐**：skill 组开关行〔勾选 = skill/skill_list 常驻，不勾 = 沉池靠 search_tools 揭示〕；会话/助手/任务三配置体共用，插记忆与 Agent 分区之间）
│           │   │   ├── AgentToolsSection.kt · 「Agent」分区（agent/goal/todo/schedule 四组开关；勾选 = 常驻）
│           │   │   ├── AppConfigToolsSection.kt · 「配置管理」分区（**2026-11-14 M2**：appconfig 组单开关行——勾选 = AI 获得助手/预设/世界书/正则写口；会话/助手两配置体共用，Mobile use 之后；口径「开组即授权」，组内工具无审批）
│           │   │   ├── ImageToolsSection.kt · 「生图」分区（image 组开关 + 绑定生图模型弹窗入口；勾选 = 常驻）
│           │   │   ├── WorkEnvBindDialog.kt · 助手绑定工作环境弹窗（照 KnowledgeBindDialog 逐形复刻：首项「不绑定」="" 解绑 + 每区一项；选中即换绑落库收弹窗）
│           │   │   ├── WorkspaceSourcesDialog.kt · 项目规则、技能来源和发现诊断
│           │   │   ├── ImageModelBindDialog.kt · 助手绑定生图模型弹窗（照 WorkEnvBindDialog 逐形复刻：首项「不绑定」="" 解绑 + 每个 IMAGE 模型一项「模型名 · 服务商名」；候选行 = 公共 EntityOptionRow；选中即换绑落库收弹窗；空列表提示先去模型页添加——远端目录含 image 的自动分类）
│           │   ├── navigation/ToolsRoute.kt · tools 路由：ToolsHub/LocalTools/LocalToolsDetail/HanimeSettings/**MobileSettings（mobile M1：无障碍状态与启用引导）**/McpServers/McpServerDetail + AssistantLocalTools（#67：勾选语义 = 常驻；AssistantMcpToolsRoute 退役——MCP 准入 = server.enabled）+ **PluginPageRoute(pluginId)（2026-11-09 复刻：插件详情参数化单 entry）**
│           │   └── di/ToolsModule.kt · feature:tools 装配：LocalTools/LocalToolsDetail/Hanime/**MobileSettings（mobile M1）**/McpServers/McpServerDetail/**AssistantLocalTools/SessionLocalTools** 七 VM（#67：助手·MCP / 会话·MCP 两 VM 退役——MCP 准入 = server.enabled）+ **Plugin/PluginDetail 两 VM（D11；显式 viewModel 工厂——带 CoroutineDispatcher 默认参的 VM 走 viewModelOf 反射会把 io 参数当依赖解析而崩溃）**
│           └── res/values/strings.xml · tools 文案（tools_local_*（分区名 + 组名 + 组副标题，含记忆组 + 子代理组 + **任务清单组（T2）** + **技能组（#72 M6）** + **mobile 组（mobile M1：分区名 + 组名「Mobile use 工具」+ 副标题「自动化操控手机」）** + **谷歌组（#83：组名「谷歌搜索」+ 副标题「网页/新闻/图片搜索与识图」）** + 工具禁用/常驻两开关）/ tools_assistant_*（知识 + 工作环境 + 生图 + 记忆 + **技能（2026-11-11 配置面补齐）** + 子代理 + **任务清单**七组，含空列表提示）/ **tools_mobile_settings_*（mobile M1：设置页标题 + 无障碍状态行 + 去启用行）** / tools_mcp_* / **tools_plugin_*（D11 插件分区 + D6 授权弹窗 + 导入二选一/生成区空态/详情页版本·权限标签）** / settings_back）
│       └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│           └── java/com/mine/minechat/feature/tools/
│               ├── WebSearchSettingsViewModelTest.kt · 服务开关即时回显、顺序写入与失败回退测试
│               ├── LocalToolsViewModelTest.kt · 本地工具列表单测 4 例（VM 无 viewModelScope 免 setMain）：LOCAL 源过滤 / 组聚合 id==group / 同组聚合 / 空目录
│               ├── LocalToolsDetailViewModelTest.kt · 工具描述覆盖单测 6 例（虚拟时钟 300ms 防抖）：load 过滤 / overrides 回填 / 299ms 未落 / 连改只落末值 / 间隔已满落两笔 / 禁用与常驻开关即时回显并落盘
│               ├── PluginDetailViewModelTest.kt · 插件详情 VM 契约 2 例：清单流直通页内按 id 现取 / 启停与卸载直达管理器
│               ├── PluginViewModelTest.kt · 插件分区 VM 契约 6 例（真实 PluginManager + TempDir + 虚拟 IO）：导入暂存授权前零落地 / 取消清暂存 / 坏 zip 可读错误 / 撞名拒装 / 启停与卸载 / 生成区候选送审安装且保留源目录
│               ├── AssistantLocalToolsViewModelTest.kt · 助手本地工具 VM 契约单测（绑定三件 + 勾选即时 upsert）
│               ├── AssistantLocalToolsScreenLayoutTest.kt · 助手·本地工具开关页 Compose 布局冒烟（七分区全套 + 绑定弹窗）
│               ├── McpServersViewModelTest.kt · MCP 服务器列表单测 3 例（WhileSubscribed 订阅 helper）：幽灵 id 零落库 / toggle 仅翻 enabled 全字段原样 / upsert 三连 + refresh 只试连启用项
│               ├── McpServerDetailViewModelTest.kt · MCP 服务器详情单测 6 例（虚拟时钟）：onSave 空白名守卫 + 六字段一致（command/args 落默认空）/ url 单行清洗 / refreshTools 三态（Connected/Failed/禁用→Idle）/ onEnabledChange 库内形态草稿隔离 + 禁用清 tools / load longTask 成员判定 / onDelete 三连
│               ├── HanimeSettingsViewModelTest.kt · Cookie 防抖单测 3 例（虚拟时钟 500ms）：回填 / 499ms 未落 / 连改只落末值
│               └── ToolsLayoutTestFakes.kt · 布局测试共用假件（SessionRepository 含 sessionIdsOfAssistant 空表〔2026-11-03 接口成员〕/ SelectionStore / 各 VM 依赖替身 + 装配函数）
│   ├── netcapture/                  · 网络抓包调试（namespace com.mine.minechat.feature.netcapture）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（额外依赖 activity-compose：SAF 导出）
│   │   ├── AndroidManifest.xml     · 模块清单（空壳）
│   │   └── src/main/
│   │       ├── java/com/mine/minechat/feature/netcapture/
│   │       │   ├── NetworkCaptureViewModel.kt · 抓包页 VM（NetworkLogRepository.entries 流 + onClearClick 清空）
│   │       │   ├── NetworkCaptureScreen.kt · 抓包页（SettingsPage 骨架 + 右上清空 + 请求气泡 forEach 列表 + **点气泡进详情子页**〔onEntryClick(id) → 路由〕）
│   │       │   ├── NetworkLogDetailScreen.kt · 请求详情子页薄壳（**原底部弹层已整件删除**）：koinViewModel + LaunchedEffect(entryId) load + 内容全在 component/NetworkLogDetailContent.kt
│   │       │   ├── NetworkLogDetailViewModel.kt · 详情 VM：按 id **订阅** entries 流（combine + filterNotNull，非快照）⇒ 流式接收中该条持续刷新、被挤掉/清空自然映射成 entry=null
│   │       │   ├── NetworkLogDetailUiState.kt · 详情页状态（entry=null = 缓冲里已没有这一条，页面给空态而非白屏/崩溃）
│   │       │   ├── NetcaptureDimens.kt · feature 级共享尺寸（JSON 树缩进步长/箭头尺寸/节点行内边距，JsonTree + JsonLeafNodes 跨文件共用）
│   │       │   ├── component/      · 抓包页私有子组件
│   │       │   │   ├── JsonTree.kt · JSON 折叠树（递归 Composable：箭头展开收起 + depth 缩进 + 收起计数摘要 + 字符串全文弹层〔按 8K 字符分段铺，防整串进一个 Text〕；**容器子项分页装载**——每容器批游标 rememberSaveable(path) 按节点路径隔离、默认 1 页；末尾「还有 N 项」行点击装载 + 出现在视口下方一屏半内自动预取〔只追加不重建〕；stateKey = body 指纹 ⇒ 换条目重置批与展开态）
│   │       │   │   ├── JsonPaging.kt · 请求体树分页策略（纯函数 JVM 可测，口径照抄消息分页 ChainPager）：页 = 50 子项或 10 万渲染字符取先到 / 单节点永不拆页（超预算自成一批）/ 行内值截断 200 字符（`renderChars` 只按可见量计价）；`pageEnd` / `visibleEnd` / `inlineValueText`
│   │       │   │   ├── JsonLeafNodes.kt · JSON 树叶子节点与类型着色（key=primary / 字符串=green7 下划线可点 / 布尔=orange7 / 数字=blue7 / null=outline，色档随明暗主题；**行内值只显示前 200 字符**加省略号、转义只对切片做——完整内容归点击后的全文弹层）
│   │       │   │   ├── NetworkLogCard.kt · 请求气泡卡（方法+时间/URL 等宽两行/状态码+耗时/**响应体积**〔`响应 12.3 KB`，接收中后缀「· 接收中」〕/错误行；方法+时间行与状态码+耗时行为两私有子件，timeFormat 留主件传下）
│   │       │   │   ├── NetworkLogDetailContent.kt · 详情页内容：`SettingsTabsPage` 四页签（概览/请求头/请求体/响应体）+ **顶栏右上角唯一导出按钮**（目标跟页签走：响应体页导响应体 .txt、其余页导请求体 .json）+ 条目被挤掉时的空态页；@Preview
│   │       │   │   ├── NetworkLogDetailTabs.kt · 概览 / 请求头+响应头 / 请求体三页内容 + 行级排版子件（SheetEmptyHint〔internal，响应体页复用〕/HeaderItem）+ 私有尺寸；**概览 = 一区一卡**（时间 / URL / 方法 / 状态码 / 耗时 / 错误，`SheetDetailSection` 小标题 + surfaceBright 圆角卡，卡内等宽值；缺省项不出现）；**请求头 = 请求头 / 响应头各一张卡**，卡内每条缩进（key/value 左缘对齐，敏感头已打码）；三页各自 `fillMaxSize` 滚动、底部留 `segmentTabClearance` 避让悬浮页签条；请求体 = **后台解析**（`produceState` + `Dispatchers.Default`，解析期占位）→ 分页树；解析失败或采集端截断 = 等宽原文（超 20 万字符只铺头部并提示导出）+ 截断条目顶部红字明示；@Preview
│   │       │   │   ├── NetworkLogResponseTab.kt · 响应体页（调试开关「记录 HTTP 响应体」开时才有内容）：摘要行 `Content-Type · 体积 · N 块 · 接收中`（截断红字）+「分块/原文」两档 + 原文视图（等宽可选中，超 20 万字符只铺头部，底部留页签条避让）+ 未采集时只给一句「请先打开记录 HTTP 响应」（非文本响应单独提示 MIME）；分块解析走 `produceState` 后台线程且**保留上一份结果**（流式增量刷新不闪空）
│   │       │   │   ├── NetworkLogSseChunkList.kt · 分块列表（LazyColumn：`#序号 · event/字符数 · 载荷预览〔8 行截断〕`，bottom contentPadding 避让页签条；点行进整块全文弹层〔单层〕，按 8K 字符分段铺——一次回复 chunk 可达数千，全量铺进 Column 是白付布局成本）
│   │       │   │   ├── SseChunks.kt · SSE 分帧纯函数 `splitSseChunks`（空行分帧 / 多行 data 用 `\n` 连接 / `event:` 名 / id·retry·注释行不展示但计入块大小 / **末尾被截断的半帧照样成块** / 非 SSE 正文返回空表隐掉分块视图）+ `SseChunk`
│   │       │   │   ├── NetcaptureFormat.kt · 展示格式化（`formatByteSize` B/KB/MB 递进、`responseContentType` 大小写不敏感、`looksBinaryType` **只用于「非文本未采集」文案**——采集侧是否跳过由 core:network 白名单决定）
│   │       │   │   └── NetworkLogExportAction.kt · 顶栏导出动作（唯一一个下载按钮：`ExportTarget.Request` = `.json` 美化 / `Response` = `.txt` 原文不美化；共用 SAF CreateDocument + IO 写入 + 截断/失败/完成三态 snackbar 回执；无体禁用；@Preview）
│   │       │   ├── navigation/NetworkCaptureRoute.kt · NetworkCaptureRoute（列表页 data object）+ **NetworkLogDetailRoute(entryId)**（详情子页，id 定位内存缓冲那一条）
│   │       │   └── di/NetworkCaptureModule.kt · netcaptureModule：viewModelOf(NetworkCaptureViewModel + NetworkLogDetailViewModel)
│   │       ├── res/values/strings.xml · 网络请求文案（netcapture_*，含请求体解析中/还有 N 项/截断明示/原文超限提示/响应体摘要·分块·导出·未采集原因）
│   │       └── test/ · JVM 单测源集（jupiter 三件套 + useJUnitPlatform）
│   │           ├── java/com/mine/minechat/feature/netcapture/component/JsonPagingTest.kt · 请求体树分页策略 6 例：条数先到 50 项 / 字符预算先到（长键撑满）/ 超预算单节点自成一批不拆页 / 多页累加无重叠 / 行内截断只按可见量计价 / 页数超总量夹到末尾
│   │           └── java/com/mine/minechat/feature/netcapture/component/SseChunksTest.kt · SSE 分块 8 例：OpenAI 三帧按序切开 / 多行 data 用 \n 连接 / event 事件名 / CRLF 分帧 / 末尾半帧照样成块 / 非 SSE 正文不分块（普通 JSON 换行不算帧）/ 注释与 id 行不污染载荷但计入块大小 / 体积格式化 B·KB·MB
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
│   │       │   ├── LogcatScreen.kt · 录制页（SettingsPage 骨架〔提示条宿主在 app 根层 AppSnackbarRoot〕，右上 开始/停止/导出 TextButton + 终端列表贴底自动滚动；已停止态多一枚「清理」图标按钮 AppIcons.Clean，与网络请求页清空按钮同图标同色；导出双回音——成功绿/失败红，语义双色 D7）
│   │       │   ├── CrashReportStore.kt · 崩溃留档存取（同步文件 API）：CrashGuard 垂死进程写（堆栈 txt + 抢救录制 log + logcat -d 转储兜底 + 标记，保留 20 份）/ MainActivity 查标记 / 兜底页读列表 + SAF 导出（写结果经 onResult 回调回吐）；⚠ 抢救的会话日志 = 末尾 ≤3000 行（LogFileTrimmer 磁盘闸门所致，KDoc 已披露）
│   │       │   ├── CrashFallbackUiState.kt · 导出种类枚举（Stack/SessionLog/DumpLog）+ 兜底页状态（常开开关/留档列表/最新堆栈）
│   │       │   ├── CrashFallbackViewModel.kt · 兜底页 VM：IO 读留档/堆栈 + 常开日志开关落盘（SettingsRepository）+ 删除留档 + 导出文件解析（写结果经 onResult 回吐）
│   │       │   ├── CrashFallbackScreen.kt · 崩溃兜底调试页（安全模式，MainActivity 直接承载不进导航）：常开日志开关 + 最新堆栈卡 + 留档列表（展开导出/删除）+ 正常进入应用；提示条共用 app 根层 AppSnackbarRoot 唯一宿主（本页无自建宿主），导出双回音（成功绿/失败红，语义双色 D7）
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
│   │       │   ├── PresetViewModel.kt · 列表 VM（头字段流；新建=DefaultPresetFactory 默认 13 项结构播种〔2026-11-12 +genUi〕 / 导入=StPresetMapper+内置正则 mapPresetBuiltIn 落 PRESET 作用域 / 复制=整组聚合加「(副本)」+内置正则逐条换 id 随迁 / 导出=StPresetExporter 携 builtInRegex 序列化，JSON 暂存 VM 字段跨重建存活 + writePendingExport(resolver,uri) 写入 / 删除级联；**内置预设三道防线：本 VM 静默拒（BUILTIN_PRESET_IDS）+ UI 无删除入口 + 仓储层可读错误**）
│   │       │   ├── PresetScreen.kt · 列表页薄壳（VM 注入 + SAF 导出 launcher—回调把 Uri 交回 VM 写入，成功/失败双回音 AppSnackbar（失败 = Error 红条）不静默 + 新建弹窗宿主接线—导入成功/失败均走提示条（失败 = Error 红条）；骨架在 component/PresetListContent）
│   │       │   ├── PresetDetailUiState.kt · 详情页草稿状态（头+参数包+全量 entries 领域对象+regexCount 内置正则计数，mounted/unmounted 派生）
│   │       │   ├── PresetDetailViewModel.kt · 详情 VM（草稿语义：挂载进区头 enabled=false / 卸载·删除 systemPrompt 守卫 / 拖拽挂载区相对下标 / 新建条目 identifier = 裸 UUID（对齐 ST PromptManager.handleNewPrompt，无 custom_ 前缀；该 identifier 即条目身份——无独立 id 字段，启停/挂载/卸载/删除一律按它定位） / normalizeEntryOrder 归一；saveIfDirty 整组 upsert；observeByPreset Flow 供配置页签正则计数·原子 update 防互覆）
│   │       │   ├── PresetDetailScreen.kt · 详情页薄壳（VM 注入+草稿冲刷时机+页签选中态；骨架在 component/PresetDetailContent）
│   │       │   ├── PresetEntryUiState.kt · 条目编辑页状态（全字段草稿；深度/顺序文本草稿空值回落「4」/「100」；触发器/禁止覆盖不进草稿——管线不消费 UI 不露出，仅存储层往返保真）
│   │       │   ├── PresetEntryViewModel.kt · 条目编辑 VM（load 先重置再灌草稿；save marker 整体跳过、名称留空回落旧值、forbidOverrides/injectionTrigger 原值透传、完整聚合内替换目标条目后整组回写）
│   │       │   ├── PresetEntryScreen.kt · 条目编辑页（套 SettingsTabsPage 骨架；tabs 基础/激活两分段走骨架 bottomBar；返回即保存无按钮；marker 只读横幅；条目缺失空态 = EntryMissingHint）
│   │       │   ├── component/      · 预设私有子组件
│   │       │   │   ├── PresetDialogs.kt · 列表页弹窗（操作弹层=公共 EntityActionSheet 薄委托：复制/导出/删除；新建+导入弹窗宿主—持名称草稿与 OpenDocument launcher，本体走公共 CreateImportDialog，读取/解析失败经 onImportFailed 交 Screen 提示条；删除确认走公共 ConfirmDeleteDialog，PresetListContent 挂载）
│   │       │   │   ├── PresetListContent.kt · 列表页无状态骨架（SettingsPage 骨架：contentScrollable 随列表空否（骨架已无 snackbarHost 槽），空态 = 公共 EmptyStateHint 双轴居中；列表卡走公共 EntityCard（内置首字符图标 + **内置预设「内置」徽章（BUILTIN_PRESET_IDS）**，B5）+三点操作弹层/公共 ConfirmDeleteDialog 删除确认挂载；主件只留弹层目标态，三点弹层/删除确认私有子件）
│   │       │   │   ├── PresetEntryCard.kt · 条目卡（挂载=拖拽把手+Switch·结构性 marker 白名单控显〔世界书两槽+聊天历史〕 / 未挂载=挂载按钮；五类标签判定；双动作左滑容器 取消+卸载+删除，systemPrompt 不套滑动）
│   │       │   │   ├── PresetEntriesTab.kt · 条目页签（**纯条目列表**——顶栏右上「+」〔宿主 topBarActions，随 tab 显隐〕、listState 宿主持有；主件只留列表态+拖拽 key 解析；已挂载/未挂载组头单 LazyColumn，组头走公共 SectionLabel；拖拽 onMove 用 key→identifier 解析挂载区下标；添加后滚到挂载区末尾；空态提示 = 公共 EmptyStateHint（in-flow 档）；五个 item 块下沉 LazyListScope 私有扩展 presetEntryItems（列表 DSL 非 Composable））
│   │       │   │   ├── PresetParamFields.kt · 参数构件（ParamCard 组卡 surfaceContainerHigh+主色组头 / FormRow / CompactDivider / NullableDoubleField / NullableIntField：Switch 启用+关闭回写 null、区间内才回传否则标错）
│   │       │   │   ├── PresetParamsTab.kt · 参数页签（产品裁剪两组卡：仅露出 温度/Top P/输出预算；其余采样参数 UI 隐藏、模型与 ST 往返保留）
│   │       │   │   ├── PresetDetailContent.kt · 详情页无状态骨架（套 SettingsTabsPage；tabs 条目/参数/配置三页签走骨架 bottomBar；顶栏右上「+」仅条目页签显示（actions 随 tab 显隐，提供商同款）+ entriesListState 宿主持有（添加后滚到新卡位 = 挂载组头 + 挂载数）；when 分发 = PresetDetailTabBody，weight(1f)+top padding 归一 tabModifier 一次求值传入）│   │       │   │   ├── PresetConfigTab.kt · 配置页签（**预设元数据三块**——预设名称输入第一位 + 预设正则脚本入口卡—条数摘要+管理跳预设级正则列表 / 其他设置—压缩系统消息开关）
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
│   │       │   ├── WorldBookScreen.kt · 列表页（SettingsPage 骨架：contentScrollable 随列表空否（骨架已无 snackbarHost 槽），空态 = 公共 EmptyStateHint 双轴居中；主件只留弹层目标态；EntityCard 内置首字符图标、三点弹层=导出/删除、右上角 + 弹添加弹窗（名称+新建/导入文件）；导入/导出成败均走全局提示条（宿主 = app 根层 AppSnackbarRoot；失败 = Error 红条）；菜单弹层/删除确认私有子件）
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
│   │       │   ├── RegexScreen.kt · 脚本列表页（组详情/助手级/预设级三入口共用；SettingsPage 骨架 contentScrollable=false——标题按 RegexLevel 四路分发，列表体自持 LazyColumn fillMaxSize；列表列 = RegexScriptList（SwipeDeleteCard 左滑删 + 卡片 Switch 启停），空态 = 公共 EmptyStateHint 双轴居中（RegexTopBar/RegexEmptyHint 已铲）；右上角 + 弹添加弹窗（名称+新建/导入文件），新建命名后进编辑器）
│   │       │   ├── RegexGroupUiState.kt · 全局正则组列表页状态（持 List<RegexGroup> 带脚本数）
│   │       │   ├── RegexGroupViewModel.kt · 组列表 VM（groupsWithCount 流；onCreate 建组进详情；onRename/onDelete 删组级联删脚本；onImport 建一组收多文件全部脚本·全失败不建空组；onExport 整组一文件——groupRepo.getById 取名 + observeByGroup().first() 取脚本，{regex_scripts:[…]} 根键面两段式暂存）
│   │       │   ├── RegexGroupScreen.kt · 全局正则组列表页（设置页入口·组制仅全局级；SettingsPage 骨架：contentScrollable 随列表空否（骨架已无 snackbarHost 槽），空态 = 公共 EmptyStateHint 双轴居中；主件只留三弹层目标态；组卡三点=重命名/导出/删除；多选导入与导出提示条（失败 = Error 红条）；点组进 RegexScreen 组详情；菜单弹层/重命名弹窗/删除确认私有子件）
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
│   ├── flow/                        · 流程图（#65 资产管理：**画布主编辑器**〔M4 提前转正〕+ 列表页；入口 = 设置页「功能配置」语音下方；执行引擎 = M1 不在本模块；namespace com.mine.minechat.feature.flow）
│       ├── build.gradle.kts        · [构建配置·不展开]（依赖 core:model/domain/designsystem；knowledge 同款模板）
│       ├── AndroidManifest.xml     · 模块清单（空壳）
│       ├── src/main/
│           ├── java/com/mine/minechat/feature/flow/
│           │   ├── FlowListUiState.kt · 列表页状态（flows + 创建弹窗草稿 canCreate + 删除目标）
│           │   ├── FlowListViewModel.kt · 列表 VM（repo.flows 流；onCreateConfirm 建空图 id = UUID v4；删除经确认弹窗〔死引用由消费方读侧过滤〕）
│           │   ├── FlowListScreen.kt · 列表页（薄壳：SettingsPage + 列表体〔空态 EmptyStateHint **fillMaxSize 双轴居中**、骨架 contentScrollable 随空态关滚动 / EntityCard 三点转动作弹层〕+ 新建弹窗 + 删除确认；**三点 → FlowActionSheet → 确认弹窗三段式**〔知识库同款公共逻辑〕；双 Preview：有数据/空态）
│           │   ├── FlowEditorViewModel.kt · 编辑 VM（LaunchedEffect load(flowId)；**变更即存**——每次 mutate 落库无保存按钮；删节点连带删关联边防悬空；**画布三口**：addNodeAt/moveNode〔拖结束落库〕/connect〔自环重复拒 + **终局让位**：连到「最终输出」= 该节点唯一出口，反之终局边让位〕；**autoLayout** = 旧图无坐标 BFS 分层布局一次固化 + FlowStartPos 起点常量；load = autoLayout + **FlowGraphNormalizer.ensureEnd**〔补终局边 + 定终局卡位置，变了才 save〕，mutate 只补**位置**不补边（删终局边不会被自动加回）；D13 后无工具目录注入——节点=Agent 协作块，工具归会话勾组）
│           │   ├── FlowEditorScreen.kt · 编辑页（SettingsTabsPage 双页签〔语音页同款底部公共骨架〕：**流程图 = 画布** + **设置 = 名称/描述**〔滚动体 bottom 让位 segmentTabClearance〕；画布回调接配置/删除/连线弹窗；Preview 带画布样图）
│           │   ├── component/
│           │   │   ├── FlowCanvas.kt · **画布主编辑器**（空白拖平移 + 双指缩放〔graphicsLayer 内容层整体变换，子件手势天然画布本地坐标〕；**视口自裁**〔clipToBounds + graphicsLayer(clip=true)：翻页器只裁视口不裁单页，靠自己兜〕；点空白 = 该处加节点并开配置〔起终点卡吞空点击 + **特殊卡可拖**——拖动中走 specialDragDelta、松手落库；系统永不自动改其坐标〕；拖卡摆位〔拖结束落库〕；**出点拖线 → 入点落线**〔入点热区 20dp 优先 / 卡体兜底，虚线跟手预览，落空静默取消〕；点节点配置 / 长按删除；点边标签编辑〔**2026-11-13 chip 落点 = edgeLabelPos 最长段中点，坐在真实线段上不悬空**〕；**livePos 唯一口径**〔落库坐标 + 在飞拖拽增量〕驱动卡/线/胶囊三处——拖动时连线实时跟手〔2026-11-03 修〕）
│           │   │   ├── FlowEdgeLayer.kt · 边绘制层（**2026-11-13 重写：smoothstep 正交圆角折线**，弃固定 40dp 贝塞尔——转弯摊成整条对角线/并排拱深 U/箭头与线尾打滑三病同源；对齐 draw.io「rounded」/React Flow smoothstep 流程图事实标准）：**edgeWaypoints 路由**〔前向 = 竖直出发 24dp → 中缝横移 → 竖直进近 16dp 的 Z 形 2 弯，x 对齐经共线合并退化为直线；平行/回边 = 深横移沉两卡底之下 → 侧通道（目标卡半宽+10dp 外）上翻 → 越顶横移 → 直落端口 4 弯，绕行即逆流信号且两卡体均不穿〕+ 90° 弯 10dp 圆角（半径钳相邻半段长、kappa 0.5523 四分之一圆近似）+ **箭头方向 = 末段方向**（恒竖直向下入港，与端口切线重合）+ edgeLabelPos 标签落点 = 最长段中点 + 连接预览虚线同路由；带路由标签边 primary 色
│           │   │   ├── FlowCanvasParts.kt · 画布件（FlowNodeCard 定尺寸卡 + **顶入点空心 / 底出点实心**；FlowStartCard 起点卡〔只底出点〕；**FlowEndCard「最终输出」卡**〔tertiaryContainer，只顶入点〕/ FlowEdgeChip 边标签胶囊 / nodeSubtitle 卡副题 + nodeBounds 包围盒 / flowStartPos·flowEndPos 读 payload 里的特殊卡坐标〔未定过用兜底〕 / PortHitRadius 端口热区 + 尺寸常量）
│           │   │   ├── FlowActionSheet.kt · 三点动作弹层（委托公共 EntityActionSheet：删除 destructive + 首字头像——全项目唯一标准，知识库同款）
│           │   │   ├── FlowCreateDialog.kt · 新建弹窗（单字段名称，空名禁确认）
│           │   │   ├── FlowNodeDialog.kt · 节点编辑：分区表单与并行信息组；子任务编辑切换显示，保留节点草稿。
│           │   │   ├── FlowParallelSettings.kt · 并行组右侧开关、实际任务计数与卡片列表；默认两个、手动添加至八个。
│           │   │   ├── FlowPresetField.kt · 节点与子任务预设绑定入口：标题与全宽按钮，点击派发公共 SingleOptionPickerDialog。
│           │   │   ├── FlowInfoTaskDialog.kt · 信息任务编辑：名称、提取指令、预设、右侧工具开关；至少保留两个任务。
│           │   │   └── FlowEdgeDialog.kt · 连线编辑弹窗（起点 chip〔FLOW_START + 节点，无终点伪节点〕/终点 chip〔节点 + **「最终输出」**〕/路由标签字段〔终点 = 最终输出时隐藏，改显终局说明〕；防自环 + START→END 空图守卫）
│           │   ├── di/
│           │   │   └── FlowModule.kt · feature 装配（两 VM viewModelOf；app 壳 includes 汇聚）
│           │   └── navigation/
│           │       └── FlowRoute.kt · 两路由（FlowRoute 列表 / FlowDetailRoute(flowId) 编辑）
│           └── res/values/strings.xml · 流程图文案（flow_*：列表/编辑/节点/连线/历史策略/边类型等 36 条）
│       ├── src/test/              · 纯 JVM 单测（2026-11-13 首建）
│           └── java/com/mine/minechat/feature/flow/component/
│               └── FlowEdgeRoutingTest.kt · 边路由几何契约 4 例：前向 x 对齐退化为直线 / 前向偏移 = 中缝 Z 且末段恒竖直（箭头与端口切线重合）/ 回边侧通道绕行不穿两卡体 / 标签落点 = 最长段中点
│       ├── build.gradle.kts        · [构建配置·不展开]（依赖 core:model/domain/designsystem；SAF 导入走传递 activity-compose，同 assistant 先例；JVM 单测 jupiter 三件套——边路由几何测试，2026-11-13）
│       ├── AndroidManifest.xml     · 模块清单（空壳）
│       ├── src/main/
│           ├── java/com/mine/minechat/feature/knowledge/
│           │   ├── KnowledgeBaseUiState.kt · 列表页状态（KnowledgeSummary = 库 + 文档数/索引中数/失败数聚合（索引中 = INDEXING+PENDING）+ 创建弹窗草稿 canCreate + 删除目标）
│           │   ├── KnowledgeBaseViewModel.kt · 列表 VM（knowledgeBases 流 flatMapLatest + 逐库 documents 流 combine 聚合计数（空表守卫）；onCreateConfirm 建库 id = 纯 UUID v4（档 B 统一，2026-10-10）；删除经确认弹窗（级联提示文档数））
│           │   ├── KnowledgeBaseScreen.kt · 知识库列表页薄壳（SettingsPage 骨架（contentScrollable 随列表空否）+ 右上角加号 → 创建弹窗 + 空态 = 公共 EmptyStateHint 双轴居中 + 卡片三点 → 动作弹层（KnowledgeActionSheet，menuFor 局部态；删除转公共 ConfirmDeleteDialog 确认〔明示库名+文档数〕）+ knowledgeSummaryText 摘要私有助手；列表体 = KnowledgeBaseList、新建/删除两弹窗 = KnowledgeBaseDialogs（component/)）
│           │   ├── KnowledgeDetailUiState.kt · 详情页状态（名称/嵌入模型/排序模型/topK/阈值/向量维度草稿 + 两 TAB 选中 + 文档列表 + 陈旧块数 + 模型选择弹层枚举 EMBEDDING/RERANK + 按 ModelType 过滤派生）
│           │   ├── KnowledgeDetailViewModel.kt · 【2026-11-13 onEmbedding/RerankModelClick 改取反：开着即收，否则切到本行】详情 VM（load 回填库配置 + 收集文档流；300ms 防抖保存，切 TAB/选模型/滑条抬手 saveNow 冲刷；导入 → importFile；重试/删文档/重建陈旧索引；persist 重读库整行覆盖防互覆，名称留空回落旧值）
│           │   ├── KnowledgeDetailScreen.kt · 知识库详情页薄壳（SettingsTabsPage 骨架：tabs 文件/配置走骨架悬浮药丸；**「添加文件」= 顶栏右上「+」**〔topBarActions 仅文件页签显示；禁止底部通栏钮〔与药丸 Z 轴重叠〕、区块头右侧钮两形态〕；**名称框迁配置页签第一位、顶栏标题=实体名**〔ifBlank 回落「知识库详情」；页面非共享+对等页面标识，禁止顶部共享 Header；改名标题实时跟随〕；OpenMultipleDocuments 多选 SAF 导入；**2026-11-11 模型选择迁配置页签行内锚定菜单，页级弹层宿主删除**，onModelSelect/onModelSheetDismiss 直通 KnowledgeConfigTab；两页签分发（weight 归一 tabModifier））
│           │   ├── component/      · 知识库私有子组件
│           │   │   ├── KnowledgeCreateDialog.kt · 创建库弹窗（名称 EditorTextField + 创建/取消，提供商同款；KnowledgeDeleteDialog 已删——删除确认改走公共 ConfirmDeleteDialog，摘要助手移入 KnowledgeBaseScreen）
│           │   │   ├── KnowledgeActionSheet.kt · 知识库列表三点动作弹层（委托公共 EntityActionSheet 全项目唯一标准：删除 destructive 转确认弹窗、首字头像头）
│           │   │   ├── KnowledgeFilesTab.kt · 文件 TAB（陈旧块提示条+「重建索引」钮 / 文档卡：SwipeDeleteCard 左滑删 + 状态尾件（待索引·索引中=转圈、失败=重试钮+error 色 failReason、就绪=无）+ 空态 = 公共 EmptyStateHint（宿主 weight(1f) 有界 → 双轴居中；文案指向右上 +）；「添加文件」入口 = 宿主顶栏右上「+」〔仅本页签显示；禁止底部通栏钮/区块头右侧钮〔含文档计数行〕两形态〕；私有尺寸文件顶集中）
│           │   │   ├── KnowledgeConfigTab.kt · 【2026-11-13 两行模型菜单改 toggle + AppPopover 收口】配置 TAB（**名称 EditorTextField 第一位**〔本页签=元数据总管〕+ 模型 CardGroup：嵌入模型（必选提示）/排序模型（可清除·不启用）两行 → **行内锚定 ModelSelectMenu** 按 EMBEDDING/RERANK 过滤〔2026-11-11 统一平铺菜单；菜单态 = VM 的 modelSheet，无长按解绑——清除走排序行的叉〕；检索 CardGroup：topK(1..20)/阈值(0..1) 滑条（designsystem HollowThumbSlider 空心环换皮，全项目滑块统一）；向量维度数字键盘字段（留空=模型原生维度）+ 降维提示 + 隐私声明文本）
│           │   │   └── ImportFileReader.kt · SAF 导入读取器（internal：importMimeTypes 白名单 text/plain·markdown·text/* + DISPLAY_NAME 查询（回落 lastPathSegment）+ getType ?: text/plain + readBytes → ImportFile(name,mime,bytes)，失败静默 null；ImportFile 为普通类避 ByteArray data class 警告）
│           │   ├── navigation/KnowledgeRoute.kt · KnowledgeRoute（列表·data object）+ KnowledgeDetailRoute(kbId)
│           │   └── di/KnowledgeModule.kt · knowledgeFeatureModule：viewModelOf(KnowledgeBaseViewModel, KnowledgeDetailViewModel)
│           └── res/values/strings.xml · 知识库文案（knowledge_*：列表/创建/删除/详情两 TAB/文档四态/检索配置五项/隐私声明）
│       └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│           └── java/com/mine/minechat/feature/knowledge/
│               ├── KnowledgeBaseViewModelTest.kt · 知识库列表 VM 单测 5 例：空列表 combine 守卫不挂 / 文档四态计数（docCount·indexingCount·failedCount）/ 空白名拦截弹窗保持 / 合法创建 trim+UUID v4+createdAt+弹窗复位 / 删除确认清目标
│               └── KnowledgeDetailViewModelTest.kt · 知识库详情 VM 单测 6 例（虚拟时钟 300ms 防抖，299/301 越排他边界法 + advanceUntilIdle 收尾）：load 灌配置六项+docs 流+staleCount / kb 缺省默认整对象 / topK 取整钳位（0.4→1·25.6→20·10.4→10）/ 维度滤非数字与 persist null 语义 / 防抖合并 + 切页签先冲不双写 / 空名保原名 + 模型槽立即落库
│   ├── workenv/                     · 工作环境（M1 文件面管理两页：多区 CRUD + 文件浏览/预览/导入/导出 + 能力档案；AI 侧八件套工具住 core:workenv，本 feature 只吃 domain 两接口**不依赖 core:workenv**；入口 = 设置页「功能配置」知识库下方（T8 接线）；**M4：容器层 UI（容器列表页/信息页/绑定选择器/添加弹窗）已整体删除**——容器归工作区（详情「配置」页签纯安装形态，一个工作区一个容器），本 feature 不再有容器子页，namespace com.mine.minechat.feature.workenv）
│       ├── build.gradle.kts        · [构建配置·不展开]（依赖 core:model/domain/designsystem；SAF 导入导出走传递 activity-compose，同 knowledge 先例）
│       ├── AndroidManifest.xml     · 模块清单（空壳）
│       ├── src/main/
│           ├── java/com/mine/minechat/feature/workenv/
│           │   ├── WorkEnvUiState.kt · 列表页状态（WorkEnvSummary = 工作区 + stats 体量快照；创建弹窗草稿 canCreate + 删除目标）+ formatWorkEnvBytes 字节人读 B/KB/MB（feature 内两处消费不上提）
│           │   ├── WorkEnvViewModel.kt · 列表 VM（workEnvs 流 flatMapLatest + 逐区 stats 快照 combine（空列表守卫防 combine 空参）；创建 id=UUID 仓库内铸；删除经确认弹窗明示名+文件数）
│           │   ├── WorkEnvScreen.kt · 工作环境列表页薄壳（SettingsPage 骨架（contentScrollable 随列表空否）+ 顶栏**加号 → 创建弹窗**〔M4 已删「容器」图标入口〕+ 空态 EmptyStateHint 双轴居中 + EntityCard 副题「N 个文件 · 大小」、三点 → 动作弹层（WorkEnvActionSheet，menuFor 局部态，删除转确认——**删整区唯一入口**）；列表体 = WorkEnvList 私有件、弹层+两弹窗在 component/WorkEnvListDialogs；@Preview 空/列表两枚）
│           │   ├── WorkEnvDetailUiState.kt · 详情页状态（名称草稿/两 TAB〔配置/文件〕/currentPath + breadcrumb 派生 getter〔atContainerRoot = 左圆「返回上一级」禁用判据〕/条目列表/stats/能力档案/预览弹层 WorkEnvPreview/删文件目标 + 一次性失败提示 errorText（@StringRes，null = 无，含新建条目失败））
│           │   ├── WorkEnvDetailViewModel.kt · 详情 VM（load 回填 meta；能力档案独立并发取（suspend+IO）；改名 300ms 防抖〔名称框住配置页签〕、切 TAB 先 saveNow；下钻/面包屑回跳/**onNavigateUp 返回上一级（面包屑去尾，容器根不动）**/**onCreateEntry 新建文件/目录落位当前目录（失败塞 errorText）**/512K 截断预览；SAF 多选导入计数；两段式导出：pendingExportBytes 住 VM、writePendingExport 取走即清且三处写入失败各落日志；读/列/删/新建失败塞 errorText + onErrorShown() 清位）
│           │   │   ├── WorkEnvContainerController.kt · 容器动作控制器（M4，自 WorkEnvDetailViewModel 拆出守 300 行门）：onInstallClick〔开安装弹窗，installUrl 空则预填 defaultContainerUrl〕/ onInstallUrlChange / onInstallConfirm〔startInstall(envId,url) 后台受理〕/ onReinstallClick / onUninstallContainer / onContainerErrorShown
│           │   │   ├── WorkEnvBrowseController.kt · 文件动作控制器（2026-11-11 自 WorkEnvDetailViewModel 拆出守 300 行门）：目录导航（onEntryClick 下钻·预览·二进制外部打开事件 / onBreadcrumbClick 面包屑回跳 / onNavigateUp 返回上一级·容器根不动）+ onCreateEntry 新建（失败塞 errorText）/ onDeleteFileRequest·Confirm / onImportFiles SAF 导入计数 / refreshDir·refreshStats；state/update/scope 注入，对齐 Name/Container/Extension 四 controller 同款形制
│           │   ├── WorkEnvFileEditScreen.kt · **文件编辑页（2026-11-14）**：文件页点文本文件直接进本页，不再走底部预览弹层；**两条分支按文件大小分派**——可编辑档 → AdvancedEditorPage（分块可编辑 + 原子写 + 按原编码写回）、只读档（超本机可编辑上限，M1.5）→ ReadOnlyTextPage（窗口化分页读盘，整份不进内存，可看至 200MB）；三道守卫在 VM
│           │   ├── WorkEnvFileEditViewModel.kt · 文件编辑 VM：读档 → 建文档 → 编辑 → 保存（三道守卫：截断/二进制只读、超容量降只读、保存前比 size+mtime 防 AI 并发覆盖）；**M1.5 只读档走独立状态流** `readOnlyState`（与 `uiState` 互斥——混一个 state 会让「既有 document 又有 viewer」成为可能）；按页读盘 `loadReadOnlyPage` 带页号去重；**`load` 开头必须复位**（关旧窗口化源 + 清只读态，否则路由复用会拿上一文件缓存渲染新文件）
│           │   ├── WorkEnvDetailScreen.kt · 详情页薄壳（SettingsTabsPage 骨架〔提示条宿主在 app 根层 AppSnackbarRoot，骨架已无 snackbarHost 槽〕：tabs 走骨架悬浮药丸 **两页签 = 配置 / 文件**〔设置页签已整体退役，2026-11-11〕；**「导入」= 顶栏右上导入图标（Datamanage_Import）**〔仅文件页签 tab==1，与右下「新建」加号区分〕；**名称框住配置页签容器配置分区首位、顶栏标题=实体名**〔ifBlank 回落默认名〕；SAF 接线与弹层在 component/；UI 主体在 component/WorkEnvDetailContent.kt，主件留骨架 + 失败提示；@Preview 两枚随 Content 件）
│           │   ├── component/      · 工作环境私有子组件
│           │   │   ├── WorkEnvCreateDialog.kt · 创建区弹窗（名称 EditorTextField + 创建/取消，KnowledgeCreateDialog 同款）
│           │   │   ├── WorkEnvFilesTab.kt · 文件 TAB（面包屑横滚「工作区 / a / b」——祖先段 primary 可点回跳、末段当前不可点；EntityCard 行 leading 文件夹/文件图标 + 文件副题大小 + 三点转动作弹层（onEntryMore 上抛，宿主挂 WorkEnvFileActionSheet → 删除转确认）；空目录仍留面包屑能退回去 + EmptyStateHint（文案指向顶栏导入 + 右下新建）；**返回上一级 = 宿主底部左圆（根上禁用）、「导入」= 顶栏右上导入图标、「新建」= 底部右圆**；@Preview）
│           │   │   ├── WorkEnvFilePreviewSheet.kt · 文本预览弹层（ModalBottomSheet：文件名 + truncated 提示条报全量大小 + 正文等宽字体 SelectionContainer 可复制、400dp 视口封顶内滚；preview=null 不渲染；@Preview）
│           │   │   ├── WorkEnvInfoSheet.kt · 详情弹层（配置页左圆「详情」入口，ModalBottomSheet：标题 = 实体名 + CardGroup 两组——基本信息 ID/创建时间/文件数/占用 · 能力档案 搜索引擎/ABI/busybox/jq/Shell/Linux 镜像〔检测项只报「正常/不正常」（正常 secondary、不正常 danger、未加载 "-"）；ABI = 身份信息保持原值；rootfsStatus「未适配」判不正常〕——原设置页签精简版，版本明细不再展开；@Preview）
│           │   │   ├── WorkEnvConfigTab.kt · 「配置」TAB（页签序第一位）——**名称 EditorTextField = 容器配置分区首位 item**〔原设置页签迁入，容器状态上方；单行框不在多行宿主禁令面，2026-11-11〕+ `CardGroup(title="容器配置")` + `CardGroup.item`（标题+副标题+气泡）+ **`WideCapsule`**（零自搭 Surface/圆角/私有尺寸）。气泡①「容器状态」副标题「容器镜像」= `WideCapsule` 直接显示 `image.displayName`（不再额外拼 ABI；未装/损坏 =「暂无」+ 损坏原因；装中 = 进度条）；气泡② **「绑定容器」** 副标题固定**「容器路径」**，其下 WideCapsule（未创建 = noneText「未创建」；已装 = 路径实体），未装点行 ⇒ 安装弹窗、已装长按 ⇒ 重装弹窗（无独立动作区）；@Preview 未创建/已装各一枚
│           │   │   ├── WorkEnvContainerInstallDialog.kt · 容器安装弹窗（M4）：EditorTextField 多行**实体预填**内置官方 Alpine 链接（非 placeholder，可改其他镜像链接）+ 说明文案；确认 = 后台受理下载；不校验 sha256；@Preview
│           │   │   ├── WorkEnvImportReader.kt · SAF 导入读取器（internal：任意 mime `*/*` + 分块读 20MB+1 触顶即断不吃满内存 + DISPLAY_NAME 查询（回落 lastPathSegment）→ WorkEnvImportFile(name,bytes)；三条 null 出口（打开失败/超限/读异常）各落 MineLog.w；上限常量镜像 WorkEnvLimits.IMPORT_MAX_BYTES 注「改值须两处同步」；⚠ KDoc 禁写 text/斜杠星连体（嵌套块注释吞文件））
│           │   │   ├── WorkEnvSafLaunchers.kt · SAF 导入/导出 launcher 接线（为主件守 200 行门）：OpenMultipleDocuments 多选（空回=用户取消静默；非空全读失败 → (0,0) 报失败文案）+ CreateDocument(zip) 两段式第二段；写入抛异常除报 snackbar 外落 MineLog.w；回调文案非组合位置用 context.getString
│           │   │   ├── WorkEnvDetailDialogs.kt · 详情页删除确认弹窗宿主：文件条目三点动作弹层 WorkEnvFileActionSheet（EntityActionSheet 标准：删除 destructive 转确认、纯文字头〔文件无头像语义〕）+ 删文件/目录递归 ConfirmDeleteDialog（删整区弹窗已随设置页签退役，删除整区唯一入口 = 列表页三点，2026-11-11）；为主件守 200 行门；@Preview）
│           │   │   ├── WorkEnvDetailContent.kt · 详情页无状态骨架（SettingsTabsPage + **配置/文件两页签分发**〔0=WorkEnvConfigTab / 1=WorkEnvFilesTab〕+ **底部药丸两侧动作圆随页签切换**〔配置页 = 详情 Workenv_Info/导出数据 Open_External〔Web「用其他应用打开」同款分享图标〕、文件页 = 返回上一级 Back〔atContainerRoot 禁用〕/新建 Add〕+ 顶栏导入图标〔tab==1〕+ 弹层挂载〔详情弹层 + 新建弹窗 = 公共 NewEntryDialog、页面局部态〕 + **M6 extensionActions 透传**）；@Preview 配置/文件各一枚
│           │   │   ├── WorkEnvExtensionSection.kt · **M6「工作区拓展」分区**（配置页签底部）：开关①启用全文件访问（跳系统特殊权限/26–29 动态权限）、开关②原生 Android Shell（仅授权+全局+无子集可开）、气泡③限定工作目录（SAF OpenDocumentTree → takePersistable + 真实路径，长按清除）；UI 侧权限/路径查询 `ExtensionStorage.kt`
│           │   │   ├── WorkEnvExtensionController.kt · M6 拓展四字段的读/写/权限撤销清理（从 VM 拆出守 300 行门）
│           │   │   ├── WorkEnvNameController.kt · 名称 300ms 防抖落库（从 VM 拆出守 300 行门）
│           │   │   ├── WorkEnvListDialogs.kt · 列表页弹层/弹窗宿主：三点动作弹层 WorkEnvActionSheet（EntityActionSheet 标准：删除 destructive 转确认、首字头像头）+ 起名创建 WorkEnvCreateDialog + 删除 ConfirmDeleteDialog〔明示名+文件数〕；弹窗状态全来自 WorkEnvUiState、关闭共用 onDialogDismiss，弹层 menuFor = Screen 局部态；为主件守 200 行门；@Preview 创建一枚）
│           │   ├── navigation/WorkEnvRoute.kt · WorkEnvRoute（列表·data object）+ WorkEnvDetailRoute(envId)（**M4 起只此两条**——容器列表/信息页路由随容器层删除）
│           │   └── di/WorkEnvModule.kt · workenvFeatureModule：viewModelOf(WorkEnvViewModel, WorkEnvDetailViewModel)（M4：容器两页 VM 已删）
│           └── res/values/strings.xml · 工作环境文案（workenv_*：列表/创建/删除弹窗 + 详情两 TAB〔配置/文件〕面包屑根/文件空态 + 预览截断 + **详情弹层**〔基本信息/能力档案——检测项只报「正常/不正常」〕+ 四动作圆无障碍名〔详情/导出数据/返回上一级/新建〕〔新建弹窗文案已上提公共件 common_*，2026-11-11〕 + **配置页安装态七条**〔容器标题/有/没有/未装说明/安装/重装/卸载/已装明细/下载中/解压中/损坏/操作失败〕 + 导入导出结果与失败文案）
│       └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│           └── java/com/mine/minechat/feature/workenv/
│               ├── WorkEnvTestFakes.kt · 三仓库共享 fakes（FakeWorkEnvRepository / FakeLinuxEnvRepository〔状态流可推、装卸全记账 + startInstallAccepts/installError 可变〕/ FakeWorkEnvFileRepository〔createEntry 记账 CreateCall 四元 + createFail 名单〕；自 WorkEnvDetailViewModelTest 拆出守 300 硬门）
│               ├── WorkEnvViewModelTest.kt · 列表 VM 单测 5 例：空列表不挂不崩 / stats 按序合并进摘要 / 空白名拦截弹窗保持 / trim 落库 / 删除确认删目标 id 弹窗复位
│               ├── WorkEnvDetailViewModelTest.kt · 详情 VM 单测 8 例（虚拟时钟 300ms 防抖，299/+2 越排他边界法）：getById 未命中数据字段默认且短路不列目录 / 防抖静默单笔 + 切页签立即先冲 / 名字空白防抖到期零写 / readText 失败 + 消费清位 / 导入 3 中 1 败 onResult(2,1) / 导出命名与 null 回调 / 容器状态与路径投影·安装走后台受理 / 安装确认链接校验
│               ├── WorkEnvDetailBrowseTest.kt · 详情 VM 浏览面单测 3 例（2026-11-11 自 DetailViewModelTest 拆出守 300 硬门）：面包屑两级回退 / 返回上一级逐级回退根上不动 / 新建条目落位当前目录失败给一次性提示
│   ├── memory/                     · 记忆（3 级 × 2 栏四元组：级 = 隔离字段〔全局=设置页 / 助手=助手详情 / 会话=feature:chat〕，栏 = category 一等列〔用户画像=只记用户 / 综合记忆=什么都记〕，name = 平文件名即标题；每级两栏页签 + 顶栏三钮 [History/⟳/+新建（落当前栏）]；文件编辑四字段直写〔改名 = 重命名文件〕；导出已撤 UI；AI 侧 memory_* 四工具与两路沉淀住 core:memory，本 feature 只吃两接口 **不依赖 core:memory**）
│       ├── build.gradle.kts        · [构建配置·不展开]（依赖 core:model/domain/designsystem + serialization 插件〔@Serializable 路由〕，同 knowledge 模板）
│       ├── AndroidManifest.xml     · 模块清单（空壳）
│       ├── src/main/
│           ├── java/com/mine/minechat/feature/memory/
│           │   ├── ScopedMemoryViewModel.kt · 记忆页 VM（#55 收口：**三 VM 合一**——薄壳唯一接 `bind(scope)`：全局恒 global() / 助手路由 id / 会话当前会话，同值去重换域 flatMapLatest 重订；未 bind = 流空默认且动作零仓库访问；files/status/**memorySessions（2026-11-09 面板分家：三域分流——SESSION→observeMemorySessions(id) / ASSISTANT→observeMemorySessionsOfAssistant / GLOBAL→observeMemorySessions(null)）**/tab/message/organize/createFile/**deleteFile（2026-11-10：列表三点删除，免版本校验直删 + 三态文案）** 全走绑定域；**setPinned 已随常驻开关移入编辑页退役（2026-11-10 用户裁定）**；clearHistory 已退役〔run 行 24h TTL 自清，clearRuns 仓储口留给删会话/删助手级联〕；**拖拽管线对齐 ProviderViewModel**：onMove 同步累积在 dragOrder 自身不回读派生流、_files 镜像拖拽中静默仓库回流；**全列序（2026-11-10 用户拍板）**：展示 comparator = 整列按 sortOrder〔常驻与否都参与，开关只管进不进注入池〕、onDragFinished 全量写回 reorder）
│           │   ├── MemoryScreen.kt · 设置页薄壳（直连 **AssistantMemoryContent**〔#55 收口：三级归一，页签文案值相同显示零变化〕+ LaunchedEffect bind(global) + MemoryHistoryDialog〔沉淀会话列表，onOpenMemorySession 由 app 壳接线 SubagentChatRoute〕+ `rememberAppSnackbarState()`（全局态，宿主在 app 根层）；@Preview）
│           │   ├── AssistantMemoryScreen.kt · 助手记忆页薄壳（LaunchedEffect(assistantId) bind(assistant(id))；收 shownByCategory 交内容本体；onOpenMemorySession 同上；@Preview）
│           │   ├── SessionMemoryScreen.kt · 会话记忆页薄壳（2026-11-05 三域归一收官：LaunchedEffect(sessionId) bind(session(id))，与全局/助手**共用 AssistantMemoryContent 身体**——拖拽排序在会话域回归；入口 = 聊天配置盒「记忆」→ SessionMemoryRoute；点文件 → MemoryFileEditRoute(scope=session)；onOpenMemorySession 同上）
│           │   ├── MemoryContent.kt · **AssistantMemoryContent = 三级共用的内容本体**（2026-11-05 会话回归消费——三域归一；SettingsTabsPage 骨架 + 顶栏「新建」+ 底部两圆；`content(animatedTab)` 按该副本页签字号经 `memoryCategoryOfTab` 取 `shown[category]` 渲染——**数据按页签可寻址**〔2026-10-25 修：旧版读 `viewModel.tab` 单投影，离场页被换成新页签数据，气泡原地蒸发/冒出后空滑〕；`onMove`/`onDragFinished` 必传〔整页恒拖拽〕；**删除链（2026-11-10）**：行三点 → MemoryFileActionSheet → ConfirmDeleteDialog → onDeleteFile 回薄壳，两级弹窗目标态留本体〔三级共用〕；**常驻开关已移入编辑页（2026-11-10 用户裁定），列表行不再带开关**）
│           │   ├── MemoryFileEditViewModel.kt · 编辑页 VM（load(name,category,scope,assistantId,sessionId) 五元组——scope ∈ global/assistant/**session**（#55）；UiState.key = 定位锚重命名不漂移；save 走 updateFileFields〔name→newName 重命名语义〕；**onPinnedChange（2026-11-10 常驻开关自列表行尾移入）：开关即写库 setPinned、名走定位锚、不进 saved 语义；页内删除入口已撤（删除只走列表三点）**；**seed(file) = 首帧兜底（2026-11-10）：列表页快照组合期一次种入、幂等、loaded 保持 false——装载前保存仍被拦，load() 到场以库真值接管**）
│           │   ├── MemoryFileEditScreen.kt · 编辑页（四字段〔文件名/描述/别名/正文〕+ **保存 = 标题栏右上角动作** + **常驻注入开关行（2026-11-10：正文下方 MemoryFileEditPinRow，标签 + 直接一个 Switch）** + 字节提示；三级同款整页 SettingsPage〔2026-11-05 弹窗内页 MemoryFileEditSheetPage 随弹窗链退役〕；**fallback = 列表页快照（点击瞬间随路由送入，组合期 remember 种进 VM——先于 collect，首帧即终态，对齐工具页 2026-11-06 手法）**；@Preview）
│           │   ├── component/MemorySections.kt · memoryFileItems 文件行集（EntityCard：name 即标题 + description 尾注 + 行尾**常驻开关 Switch**〔PinSwitch，注入池归属〕+ 日期；三处复用）
│           │   ├── component/MemoryTabBody.kt · 单栏身体——**整页（全局/助手）专用**（2026-10-29 会话抽离后回归本职）：空态 = weight Box 内容区**上下居中**（10-22 原版复位；10-27 曾删成「交壳」给弹窗量高让路 ⇒ 整页空态掉顶回归；弹窗自此自带渲染，量高约束不复存在）+ 非空 = 可拖拽文件列〔MemoryReorderableList，全列可拖〕；**静态卡列分支随会话抽离删除**（生产里只剩弹窗一个消费方）；入参 `category` 删除（身体不用——调用方只为取 `shown[category]` 自己算，**数据按页签可寻址**义务在调用方）
│           │   ├── component/MemoryReorderableList.kt · 全列可拖拽列表（sh.calvin.reorderable：整卡长按拖拽 + 拖拽结束一次性写回 sortOrder〔常驻与否都参与排序〕；缩放 0.95；`contentPadding` 顶端 spacingM + 底端 segmentTabClearance〔2026-10-24 补骨架规约避让，此前末卡被悬浮药丸压住〕；**onFileMore 可空 → 行尾三点（2026-11-10 删除唯一入口）；行尾常驻开关已移入编辑页（同日用户裁定）**；自 Screen 拆出守 300 行硬门）
│           │   ├── component/MemoryCreateFileDialog.kt · 新建记忆文件弹窗（两页复用：label 由调用方给〔/profile/ /world/ /user-view/ /characters/ 四前缀〕；守 Screen 200 软门拆出）
│           │   ├── component/MemoryFileActionSheet.kt · 记忆文件行三点动作弹层（2026-11-10 新增：委托公共 EntityActionSheet，删除动作 destructive → 调用方转确认弹窗；同知识库页手法）
│           │   ├── component/MemoryHistoryDialog.kt · 沉淀会话弹窗（三级两页共用，2026-11-09 面板分家：状态行〔四态文案 consolidationStatusText 一处收口；运行中带进度行〕+ 该域 MEMORY 子会话平铺列表 = 公共 `MemorySessionList`，点行进子会话页〔onOpenSession 冒泡，app 壳接线 SubagentChatRoute〕；run 账本行与清空历史退役；「页面 body 只放记忆」）
│           └── navigation/MemoryRoute.kt · 四路由（MemoryRoute 全局 / AssistantMemoryRoute(assistantId) / **SessionMemoryRoute(sessionId)**〔2026-11-05 由无参改钉死会话 id——路由页离开 ChatSelection 作用域〕 / MemoryFileEditRoute(name+category+scope+assistantId+sessionId 五元组定位）
│           │   └── di/MemoryFeatureModule.kt · memoryFeatureModule：viewModelOf(**ScopedMemoryViewModel**（三 VM 合一，#55 收口）, MemoryFileEditViewModel)
│           └── res/values/strings.xml · 记忆文案（memory_*：标题/两栏页签/空态/新建弹窗〔label 栏语义〕/历史弹窗 + 状态四态含 D13 进度版 + assistant_memory_* + **memory_title_session + session_memory_organize（#55 会话页）** + 编辑页四字段〔文件名/描述/别名/正文〕+字节+保存 + **删除三键〔删除/删除标题/不可恢复警示，2026-11-10，唯一入口 = 列表三点；编辑页顶栏删除钮键已撤〕**）
│       └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│           └── java/com/mine/minechat/feature/memory/
│               ├── ScopedMemoryViewModelTest.kt · 记忆单 VM 契约单测（三 VM 合一后的合并面 + 2026-11-09 面板分家：bind 同域去重换域切流重发 / **沉淀会话列表三域分流** / 未 bind 流空默认零仓库访问 / 未 bind 动作全 no-op / bind 后新建清洗钉域页签定栏 + frontmatter 模板 + ifVersion="new" / 空白名提示不进仓库 / 重名拦截走绑定域 / 写结果冲突·拒绝文案 / 整理走当前域 / **删除钉域免版本校验三态文案（2026-11-10）** / 两栏同时可寻址互不影响 / 空白栏不回落；拖拽契约拆 ScopedMemoryViewModelDragTest.kt，清史例随 clearHistory 退役删除）；假件拆 ScopedMemoryTestFakes.kt（守 300 硬门）
│               ├── ScopedMemoryViewModelDragTest.kt · 拖拽契约单测（对齐 ProviderViewModel：**非常驻项**连续换位同步累积在 dragOrder 自身不回读派生流并全量写回 / 拖拽中仓库回流被闸门挡住 / 无换位松手零写库不误吞回流；常驻开关用例已随开关移入编辑页退役〔2026-11-10〕）
│               ├── ScopedMemoryTestFakes.kt · VM 测试假件（FakeMemoryRepository〔filesFlow 记域 + get/write/delete 记账 + reorder 记账；setPinned 随 VM 侧退役改空实现〕+ FakeSessionRepo〔沉淀会话两查询口记域 + emit 注入〕+ FakeScheduler〔statusFlow/organize 记域〕）
│               └── MemoryFileEditViewModelTest.kt · 记忆文件编辑 VM 单测：文件不存在文案与已载不重查 / 装载（aliases joinToString(", ")、bytes、key）/ category·scope 解析 / 别名分词 "a, b，c,," → [a,b,c] / 改名迁移 key·saved 翻转 / 冲突·拒绝文案与 saving·loaded 守卫 / **常驻开关三例（2026-11-10：即写库走定位锚钉路由域不进 saved 语义；未 loaded 拦截；load·seed 回填 pinned）** / **seed 种入快照但 loaded 保持 false 且保存被拦 / seed 幂等且 load 到场以库真值接管（2026-11-10）**
│   ├── skill/                     · 技能管理（设置→功能配置：知识库下方、记忆上方；#72 M6；namespace com.mine.minechat.feature.skill）
│       ├── build.gradle.kts         · [构建配置·不展开]（knowledge 模板同款：core:model/domain/designsystem + Compose/lifecycle/navigation3/coroutines/serialization/Koin；jupiter 三件套 + coroutines-test）
│       ├── AndroidManifest.xml     · 模块清单（空壳）
│       └── src/
│           ├── main/
│           │   ├── java/com/mine/minechat/feature/skill/
│           │   │   ├── SkillListScreen.kt · 列表页薄壳（SettingsPage + **右上角加号 → 新建技能弹窗**；EntityCard 列〔副题 = 描述 · N 个文件〕+ 三点 → EntityActionSheet 删除 → ConfirmDeleteDialog；空态 EmptyStateHint；@Preview 双帧）
│           │   │   ├── SkillListViewModel.kt · 列表页 VM（扫描刷新制：init refresh + 每操作后重扫——文件系统即真相无流可订；弹窗态独立持有；**创建只收名称、失败回 errorMessage**）
│           │   │   ├── SkillListUiState.kt · 列表 UiState（summaries + loading + 创建弹窗三件 + deleteTarget + error；canCreate = 名非空）
│           │   │   ├── SkillDetailScreen.kt · 详情页薄壳（**展示该 skill 的文件资产**：目录级浏览〔currentPath 推进/返回上级〕+ 点文件 → SkillFileEditRoute；**右上角加号直开公共 NewEntryDialog**〔名称 + 文件/文件夹二选一，2026-11-11 对齐工作区格式——原「动作弹层二选一 → 名称弹窗」两步流退役〕；条目三点删除 → 确认弹窗；@Preview）
│           │   │   ├── SkillDetailViewModel.kt · 详情页 VM（load 幂等 / navigate(relPath) 推进 / navigateUp 父目录 / onCreateEntry(name, isDirectory) 新建〔**技能根 SKILL.md 预填 frontmatter 模板，其余空文本**〕落位当前目录 / 删除后重扫；SKILL_MD_NAME 常量）
│           │   │   ├── SkillDetailUiState.kt · 详情 UiState（currentPath + entries + deleteTarget + error；inSubFolder 派生；新建弹窗态已随两步流退役——弹窗 = 页面局部态 + 公共件）
│           │   │   ├── SkillFileEditScreen.kt · 文件编辑页（**直用 CursorFollowTextField（角色卡 CardField 同款）min 3 → 随内容长高 max 6、到顶框内滚——行数区间对齐角色卡描述字段，2026-11-10 用户拍板 3-6**；+ **右上角保存** + 错误/已保存内联回显；超 1MB 文件只读错误）
│           │   │   ├── SkillFileEditViewModel.kt · 编辑页 VM（load 一次 → onContentChange → save 直写；saved/error 态）
│           │   │   ├── component/SkillCreateDialog.kt · 新建技能弹窗（**仅名称输入**——名称 = 目录名，SKILL.md 与附属文件在详情页自建〔2026-11-10 用户裁定〕）
│           │   │   ├── navigation/SkillRoute.kt · 三路由（SkillRoute 列表 / SkillDetailRoute(skillName) / SkillFileEditRoute(skillName+relPath)）
│           │   │   └── di/SkillFeatureModule.kt · skillFeatureModule：viewModelOf 三 VM
│           │   └── res/values/strings.xml · 技能文案（skill_*：标题/空态/摘要行/新建技能弹窗/删除确认×2/详情页「新建」钮与路径行/编辑页三键；详情页新建弹窗文案已随 SkillCreateEntryDialog 退役上提公共件，2026-11-11）
│           └── src/test/
│               └── java/com/mine/minechat/feature/skill/
│                   ├── SkillListViewModelTest.kt · 列表 VM 契约 3 例（创建弹窗状态机全链〔只名称〕 / 创建失败回错误不关弹窗 / dismiss 复位 + 删除确认后重扫；FakeRepo 内存态）
│                   └── SkillDetailViewModelTest.kt · 详情 VM 契约 5 例（目录推进回退 / 新建文件落位当前目录 / **技能根新建 SKILL.md 预填模板** / 新建文件夹落位 / 删除后重扫；FakeTreeRepo 两目录内存树）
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
│   ├── home/                        · home 家族双页签容器（主页 + 设置两平级页签共用常驻悬浮底栏，设置主页无外层路由；聊天页双击输入栏居中胶囊进入——整页缩放转场，2026-10-19 + 圆自栏中切出、圆心钉聊天胶囊中心（缩放焦点即 + 中心），点 + 镜像回放回聊天页；同日③拍板底栏悬浮：内容全出血从栏底滚过、栏与 + 恒噪点颗粒面不走 haze；namespace com.mine.minechat.feature.home；见 HomeTab.kt / HomeScreen.kt）
│       ├── build.gradle.kts        · [构建配置·不展开]（依赖 core:model/domain/designsystem + androidx.activity.compose 供 BackHandler）
│       ├── AndroidManifest.xml     · 模块清单（空壳）
│       └── src/main/
│           ├── java/com/mine/minechat/feature/home/
│           │   ├── HomeUiState.kt   · 主页状态（data class：isLoading + todayTokens/totalTokens/todayMessages/totalMessages；isLoading 期间数字位显示占位 -- 不闪假 0）
│           │   ├── HomeViewModel.kt · 主页 VM（注入 UsageStatsRepository，init 一次性 viewModelScope.launch 拉快照后 _uiState.update——刻意不取 Room Flow：流式期每 chunk 更新行会触发全表 SUM 反复重算；VM 随 nav entry 重建即重拉；已知边界：停主页期间后台流式不实时刷新）
│           │   ├── HomeTab.kt      · ★ home 家族页签枚举（Home / Settings 两值）：页签状态存于 HomeScreen 的 rememberSaveable ⇒ 进 chat 时 home 出栈、状态随 nav entry 丢弃，再进恒全新 = Home；推设置子页时 home 留栈、状态被持有，返回原样恢复 = Settings
│           │   ├── HomeScreen.kt    · **home 页签容器**（2026-10-19 ③拍板改**悬浮盖板布局**）：Box 全幅内 = AnimatedContent 内容区 fillMaxSize 全出血铺到屏底（按枚举序左右滑，⚠ 两页各滑满全幅——离场右缘与进场左缘同进度拼接才零重叠、不可打折）+ HomeBottomBar 底部居中叠在内容之上吸底（⚠ 必须在滑动区外，否则两栏对滑；悬浮=复刻聊天页输入栏布局、明确不要 haze 透光）；settingsSlot 接缝多收 bottomOverlayInset: Dp（悬浮栏总高 = HomeDimens 栏高 64 + 导航条 inset，页签内容自垫滚动末端内衬）；BackHandler：设置页签系统返回先切回主页页签；**settingsSlot = 架构接缝**：禁止互依赖、由 app 壳注入；点中间圆钮（聊天气泡图标）= 出栈回聊天页（转场 = app 壳 HomeZoomPane，本页零转场感知）
│           │   ├── HomeDimens.kt    · ★ feature 级尺寸（跨文件共享）：homeBottomBarHeight = 64dp（悬浮底栏内容高，不含导航条 inset）——页签内容滚动末端内衬的基准量；⚠ 改它必须重算 + 圆心 46dp 锚（见 HomeBottomBar.plusCenterLift）
│           │   ├── component/       · 主页私有子组件（§1 两次法则：暂无第二消费方，不上提 designsystem）
│           │   │   ├── HomeDashboard.kt · ★ 主页页签内容：品牌标题 MineChat（headlineMedium + Bold，跟主题字体）+ HomeStatsPanel；吃 statusBarsPadding()（底栏在容器末位、与状态栏无关）；只画主页单页签，零底栏/零转场感知
│           │   │   ├── HomeStatsPanel.kt · ★ 主页统计面板（单文件）：HomeStatsPanel（根 Row：大气泡+两小气泡）+ HomeTokenHero（今日用量 displaySmall + tokens + 累计行）+ HomeStatChip（小气泡×2，图标 AppIcons.Chat_Send）+ statNumberText（占位 -- / CompactNumber）；同色系：surfaceContainerHigh 素底、标签/单位 textColors.secondary、数字 textColors.link；尺寸私有常量
│           │   │   └── HomeBottomBar.kt · 悬浮底部导航栏三槽位（常驻壳：滑动区外恒定不动、2026-10-19 ③起叠在页签内容之上〔悬浮盖板，内容全出血从栏底滚过〕；左右槽 = selectedTab 高亮+可点，页签间唯一进出通道）：①房子（切主页，选中 primary/否则 onSurfaceVariant）②中间独立圆钮（图标 = Chat_Text 聊天气泡；2026-10-19 用户拍板自栏中「切」出三步落地：圆升为栏层之上独立节点——48dp 磨砂颗粒面〔Composer 槽恒颗粒（默认引擎玻璃关），haze 源码提取噪点、无透光采样，恒颗粒不随玻璃开关〕+ primary 图标，圆心钉聊天页双击胶囊中心〔导航线上方 46dp = 栏中心 32 + 上抬 14〕——整页缩放焦点即圆钮中心，转场数学零改动；栏上缘**网兜曲线**〔等距缝环因上缘被弦切成左右直角被否〕：两翼贝塞尔切线下潜 + 与圆恒 5dp 的 90° 兜弧、整条边界切线连续零尖角；栏面走 bottomBar 槽 Grain 配方〔surfaceContainer 实底 + softNoise 颗粒 + 发丝描边，经 surface() 收口〕、形状 = 私有 HomeBarCradleShape（网兜几何转 Shape 交 clip/描边装配），不再离屏 Clear 挖环；几何预览 = design/demo/Home底栏加圆网兜曲线预览.html；点击 = 出栈回聊天页，与页签无关；转场 = HomeZoomPane）③设置（同款）；同构抽私有 RowScope.tabSlot + HomePlusCircle / HomeBarCradleShape；⚠ 底色身份刻意保留 surfaceContainer——页面底浅一档让其显形（颗粒面上身份不变）
│           │   ├── navigation/HomeRoute.kt · HomeRoute（data object，主页路由；进出场 = nav3 一等路由页 SinglePane，⚠ 不可再当覆盖层渲染——同路由双用即「Key HomeRoute was used multiple times」崩溃；缩放/淡入由 app 壳 HomeZoomPane 按本页在场度演：自胶囊锚点 0.72 长出 + 快速淡入、离场镜像回放，锚点由 chat 胶囊经 LocalHomeZoomAnchor 上报）
│           │   └── di/HomeModule.kt · homeModule：viewModelOf(HomeViewModel)（VM 的仓库构造参数由 Koin 自动解析，仓库注册在 RepositoryModule）
│           └── res/values/strings.xml · 主页文案（home_tab_*：主页/新建/设置 + home_title「MineChat」品牌标题（translatable=false）+ home_stats_*：今日用量/tokens/累计/今日消息/累计消息/占位）
│   └── automation/                 · 自动化任务页（**2026-11-10 收口**：列表 + 详情〔= 配置页，全轴就地改〕+ 编辑器〔新建/改标题〕，**三页三条路由**；执行类型只有主线程/子代理两形态、范围只有指定助手/全部；入口 = 设置›功能配置›「自动化」；namespace com.mine.minechat.feature.automation）
│       ├── build.gradle.kts        · [构建配置·不展开]（依赖 core:model/domain/designsystem/automation + compose bom + nav3 runtime + **kotlin.serialization 插件〔@Serializable 路由——2026-11-08 崩溃修复补配，缺它 = 划掉应用保存返回栈即 FATAL〕**；JUnit5 + useJUnitPlatform）
│       └── src/main/
│           ├── java/com/mine/minechat/feature/automation/
│           │   ├── AutomationScreen.kt · 全局与会话共用的任务卡片、来源徽标与删除入口。
│           │   ├── AutomationViewModel.kt · 共享规则热流、会话范围解析与用户任务删除。
│           │   ├── AutomationTaskViewModel.kt · 详情配置与工具页写入口，触发条件按类型更新。
│           │   ├── AutomationEditorViewModel.kt · 编辑器 VM（**四参，2026-11-10 收口**）：Loading/Ready 两态加载 + 候选清单三流（assistants/models/presets，助手过滤系统代理、模型 chatSelectable）+ save 全量（`locked` = SYSTEM 身份守卫；编辑器对 SYSTEM 无入口，执行类型/范围/三件套的日常改动全走详情页）
│           │   ├── AutomationTaskDetail.kt · 规则配置、固定会话范围及继承来源详情。
│           │   ├── AutomationTriggerCard.kt · 展示已配置条件，提供添加、编辑、移除和 CRON 计划时间。
│           │   ├── AutomationTriggerDialogs.kt · 触发参数弹窗，分派指定日期、间隔、重复日程、CRON 与轮次编辑。
│           │   ├── AutomationCronPreview.kt · CRON 参数弹层与下次计划时间展示。
│           │   ├── AutomationSummary.kt · 人读摘要（executionLabel 两型 / scopeLabel / taskSummary「类型 · 范围 · 触发」——列表与详情底部共用）
│           │   ├── AutomationConfigSections.kt · 【2026-11-13 模型行改 toggle + AppPopover 收口】**2026-11-10 新** 详情页分区件：ExecutionSection〔SegmentedChoiceRow 两段，无解释〕/ ScopeSection〔指定助手/全部 + 目标行〕/ ConfigSection〔**三件套三行**：模型行 = ModelCapsule + **行内锚定 ModelSelectMenu**〔2026-11-11 统一平铺菜单，长按当前项解绑写空串〕、预设行 = WideCapsule + 单选弹窗〔首行未选择〕、**工具行 = 计数胶囊（N 个工具/未启用工具，口径同聊天 toolsSummary）+ 点行进工具页**〕/ DetailPickerHost〔PRESET/ASSISTANT 两类弹层；MODEL 已随行内菜单退役〕
│           │   ├── AutomationToolsScreen.kt · **2026-11-10 新** 任务工具页（详情「配置 → 工具」→ 本页）：正文经 `sections` slot 注入（app 薄壳喂 feature:tools TaskToolsBody——禁止 feature 互依赖）；开关写 task.toolGroups
│           │   ├── AutomationTaskEditor.kt · 规则内容与新建表单，会话入口固定绑定目标。
│           │   ├── AutomationEditorFields.kt · 编辑器「执行类型 + 范围」区（**两段 SegmentedChoiceRow ×2**〔主线程/子代理、指定助手/全部〕+ 助手目标弹层 SingleOptionPickerDialog；无解释文字）
│           │   ├── AutomationEditorTriggerSections.kt · 新建和详情共用的触发条件编辑入口。
│           │   ├── AutomationSchedulePickers.kt · 一次性日期和重复日程的 Material 3 日期时间弹窗。
│           │   ├── AutomationEditorConfigSection.kt · 【2026-11-13 模型行改 toggle + AppPopover 收口】编辑器「配置」区（新建表单：模型/预设两行，**全局配置同款**——模型行 ModelCapsule + 行内锚定 ModelSelectMenu〔2026-11-11 统一平铺菜单，长按当前项解绑〕、预设行 WideCapsule + 单选弹窗〔首行未选择〕；工具建完在详情页勾）
│           │   ├── AutomationTriggerForm.kt · 触发器表单纯函数：单档解析（H:mm 宽收归一；cron 由 nextMatch 实测；parseRounds 正整数）+ TriggerFormState/formStateOf/buildTriggers〔invalid 标记〕+ **TriggerKind/isEnabled/toggle〔开启就地补默认值〕/paramSummary** + triggerDescription/triggersDescription
│           │   ├── navigation/AutomationRoute.kt · 设置与会话共用的规则列表、详情、编辑器和工具路由。
│           │   └── di/AutomationFeatureModule.kt · automationFeatureModule：viewModelOf 三件（列表/详情族/编辑器——构造参数全 Koin 可解）
│           └── res/values/strings.xml · 自动化页文案（执行类型两型 + 范围两档 + 六档触发 + 配置三行〔模型/预设/工具副标题 + 计数「N 个工具/未启用工具」〕+ 校验四条；解释性提示文案 2026-11-10 全数清除）
│   └── globalconfig/               · 全局配置（三层配置 GLOBAL 层唯一入口：编辑 config_snapshot 的 scope=GLOBAL 行 = 新建助手的出厂种子，改它不回溯已有助手/会话；入口 = 设置›通用设置›偏好设置下方「全局配置·全局默认参数」；namespace com.mine.minechat.feature.globalconfig）
│       ├── build.gradle.kts        · [构建配置·不展开]（依赖 core:model/domain/designsystem + serialization 插件〔@Serializable 路由〕；JVM 单测 jupiter 三件套 + coroutines-test）
│       ├── AndroidManifest.xml     · 模块清单（空壳）
│       ├── src/main/
│       │   ├── java/com/mine/minechat/feature/globalconfig/
│       │   │   ├── GlobalConfigUiState.kt · 页面状态：全局种子 SessionConfig + 六类候选清单（预设/全局世界书/全局正则/知识库/工作区/模型）+ 名字读时解析（查不到 = 未绑定/未选择；chatModels 走 chatSelectable、imageModels 只留 IMAGE；**v2：memoryAuto/memoryModelName 已随三级闸门与全局沉淀模型退役——启停 = 任务 Switch、模型 = 任务三件套**）
│       │   │   ├── GlobalConfigViewModel.kt · 七流三段 combine → uiState（WhileSubscribed 5s）；写口一律 copy 单键经 ConfigRepository.updateGlobal（**v2：onMemoryAutoChange/onMemoryModelSelect 两写口已退役**）（同值早退由仓库兜；世界书/正则写 listOf(id)、解绑写空列表；**onCompressModeSelect 存储派生**：切手动=触发档归零、切自动=关着落默认档 75、已开着保持原档；采样两写口已随键退役 #70 D11）；**onResetToFactory 已撤**（2026-10-27 用户令：种子即出厂默认，无重置语义）
│       │   │   ├── GlobalConfigScreen.kt · 页面薄壳（koinViewModel + 弹层开启态）
│       │   │   ├── component/
│       │   │   │   ├── GlobalConfigActions.kt · 弹层枚举（**9 项**：预设/世界书/正则/知识库/工作环境 + 压缩三弹层；**模型三项已随 2026-11-11 统一平铺菜单退役**——模型行行内锚定不进页级弹层态；采样两弹层已退役 #70 D11；**MemoryModel 弹层已随 v2 退役**）+ 动作集合（openPicker / write*；全字段默认空实现供 @Preview 与单测构造）
│       │   │   │   ├── GlobalConfigContent.kt · 页面内容（2026-10-27 用户令改**真·左右翻页器**：套 SettingsTabsPage（页签形态恒为 Pager，2026-10-31 起无开关）——HorizontalPager 横拖跟手/点药丸动画翻页/视口恒定不再收放，三页签〔模型配置/注入绑定/功能绑定〕各自独立竖滚〔weight(1f) + verticalScroll + segmentTabClearance 底距避让〕；**页首说明行已撤**〔2026-10-27 用户令「这些提示全都不要」〕；本页无多行输入框故过 Pager 手势红线；顶栏右上无动作；@Preview）
│       │   │   │   ├── GlobalConfigSections.kt · 【2026-11-13 三行模型菜单改 toggle + AppPopover 收口】三个页签体（无状态；**说明文字一律不加**〔2026-10-27 用户令「这些提示全都不要」，模型行副标题除外=助手同款第 2 项〕）：①模型配置〔模型选择：三行助手「模型设置」同款〔标题+副标题+ModelCapsule 气泡〕：聊天/压缩/生图——**2026-11-11 三行各行内锚定 ModelSelectMenu**〔菜单态 = 私有 ModelMenu 枚举住本件，长按当前项 = 解绑写空串〕+ 上下文压缩分区〔压缩方式枚举居首(存储派生不新增键)/触发比例(手动下停用)/保留比例，值胶囊无说明〕——模型参数温度/Top-p 分区已随采样归模型级退役（#70 D11）〕②注入绑定〔提示词注入分区：注入方式/预设/世界书/正则四行=助手「Tavern 绑定」同款——标题+WideCapsule 宽胶囊+长按解绑〕③功能绑定〔功能绑定分区(2026-10-27 用户令补分区标题)：知识库/工作环境两行同款胶囊+长按解绑〕（**v2：「记忆」分区整体退役——自动记忆开关与沉淀模型归宿自动化页任务**）
│       │   │   │   ├── GlobalConfigPickerHosts.kt · 9 类弹层唯一挂载点（预设/世界书/正则/知识库/工作环境绑定壳 + 压缩三弹层 = 方式 SingleOptionPickerDialog + 触发/保留两滚轮〔档位走公共件 CompressWheels〕；MemoryModel 弹层已随 v2 退役；**模型壳已随 2026-11-11 统一平铺菜单退役**——模型选择在 GlobalConfigSections 行内锚定；采样滚轮已随采样归模型级退役 #70 D11）
│       │   │   │   └── GlobalConfigChoiceDialogs.kt · 单选/多选弹层（列表 heightIn 360dp、空态 EmptyStateHint；多选在弹层内是草稿，确定才整组回写且按候选顺序）
│       │   │   ├── navigation/GlobalConfigRoute.kt · GlobalConfigRoute（@Serializable data object NavKey，无参数）
│       │   │   └── di/GlobalConfigModule.kt · globalConfigModule：viewModelOf(GlobalConfigViewModel)
│       │   └── res/values/strings.xml · 全局配置文案（global_config_*：标题/说明/四分区/13 行/值与占位/弹层标题/恢复出厂三串）
│       └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│           └── java/com/mine/minechat/feature/globalconfig/
│               └── GlobalConfigViewModelTest.kt · VM 契约 6 例：注入方式不碰其余键 / **压缩方式枚举与触发保留三键**（2026-10-27 改版：切自动落默认档 75、切手动归零、各键单写、再次切自动回落默认档）/ 世界书与正则单绑定与长按解绑（开关两列不碰）/ 全局默认聊天模型单键独立（2026-10-27 新键）/ 同值重拨零落库（采样例已随键退役 #70 D11）
│   └── voice/                      · 语音服务（云端 TTS / ASR 接入配置页；入口 = 设置›功能配置›语音；本地 ASR 日后作为同一页的另一种服务来源接入，不另开页；namespace com.mine.minechat.feature.voice；方案 → design/功能/语音服务/方案.md）
│       ├── build.gradle.kts        · [构建配置·不展开]（依赖 core:model/domain/designsystem + serialization 插件〔@Serializable 路由〕）
│       ├── AndroidManifest.xml     · 模块清单（空壳；不申请任何权限——录音权限与前台服务类型随录音功能落地时才加）
│       ├── src/main/
│       │   ├── java/com/mine/minechat/feature/voice/
│       │   │   ├── VoiceUiState.kt · TTS / ASR 列表、模板弹层与删除确认状态，详情状态持有配置草稿
│       │   │   ├── VoiceViewModel.kt · 语音列表 VM。按方向预填模板名、地址、路径和模型，管理启用与删除。
│       │   │   ├── VoiceDetailViewModel.kt · 单条语音配置的详情 VM。编辑即保存，包括协议支持的 TTS 播放方式。
│       │   │   ├── VoiceScreen.kt · 语音列表薄壳，收集状态，挂载模板与删除弹层并消费待打开详情
│       │   │   ├── VoiceDetailScreen.kt · 按 profileId 载入语音配置并转发字段编辑与播放方式选择。
│       │   │   ├── component/VoiceContent.kt · 列表页内容（`SettingsTabsPage` 双页签〔语音合成/语音识别〕+ 右上「+」按当前页签方向新建 + `EntityCard` 列表（副标题 = 模型 · 无密钥? · 音色? · **使用中?**〔enabled 时追加〕）+ 三点菜单（**启用开关在前**——菜单项显示目标状态：未启用 ⇒「启用」/ 启用中 ⇒「未启用」；删除断后）+ `EmptyStateHint` 空态；列表自持 `verticalScroll`——**页签骨架不提供滚动**；页签形态恒为 Pager〔2026-10-31 统一，无开关〕；`bottomBarLeading/Trailing` 传空 lambda 留两侧圆位）
│       │   │   ├── component/VoiceDetailContent.kt · 语音配置表单，按协议显示连接、模型、音色、格式与播放方式。
│       │   │   ├── component/TtsPlaybackModeField.kt · 选择整段合成或流式播放。
│       │   │   ├── component/VoiceDeleteDialog.kt · 删除确认弹窗，复用公共 ConfirmDeleteDialog
│       │   │   ├── component/VoiceProtocolSheet.kt · 可滚动的语音模板底部列表，显示该方向支持的协议及默认路径。
│       │   │   ├── component/VoiceFormats.kt · 常见音频容器格式序列（mp3/wav/opus/aac/flac/pcm，顺序 = 推荐度；详情页「点一行循环切换」取它）
│       │   │   ├── component/VoiceTargetForTab.kt · 页签字号 → `VoiceKind` 映射（内容按 `animatedTab` 取各自列表）
│       │   │   ├── navigation/VoiceRoute.kt · `VoiceRoute`（列表·data object）+ `VoiceDetailRoute(profileId)`（单条配置页）
│       │   │   └── di/VoiceModule.kt · voiceModule：viewModelOf(VoiceViewModel / VoiceDetailViewModel)
│       │   ├── res/values/strings.xml · 语音文案（voice_*：列表/两页签/新建云配置/详情各字段/TTS 专属/删除确认）
│       │   └── src/test/java/com/mine/minechat/feature/voice/
│       │       ├── VoiceViewModelTest.kt · 列表与创建逻辑测试，覆盖模板默认名、跳转、取消、启用和删除
│       │       ├── VoiceViewModelProtocolTest.kt · 验证两方向的模板分流、默认值、DeepSeek 不填模型以及新建直达详情。
│       │       └── component/VoiceScreenLayoutTest.kt · **Compose 布局冒烟 6 例**（Robolectric/JVM，详情页 TTS/ASR/空态/载入态 + 列表页有数据/空态）：只 `setContent`+`waitForIdle`，抓布局期约束违反（双层滚动/无限高度测量）；**不点不测外观**，与 UI 禁区不冲突。有效性已验证：注回双层滚动 ⇒ 2/6 红
│
├── core/                           · ④ 横向共享层（16 子模块：model / domain / session / agent / database / datastore / network / tools / knowledge / workenv / audio / memory / repository / backup / designsystem / renderengine / highlight）
│   ├── model/                      · 领域模型（纯 Kotlin · java-library，零 Android 依赖）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── src/main/java/com/mine/minechat/core/model/
│   │       ├── session/SessionEvent.kt · 会话事件信封（seq/ts/sessionId/type/payload + SessionEventDraft + SessionEventTypes 常量〔#65 M1 增 node/start·node/end·node/output 三 type——流程节点审计/重放通道〕+ TurnEndReason 三态；信封式 = 跨版本可读，见 design/功能/Agent运行时/方案.md）
│   │       ├── ColorMode.kt        · 颜色模式枚举（System/Light/Dark）
│   │       ├── CustomTheme.kt      · 自定义主题（id/名称/色数模式 ThemeColorMode/规范 ThemeSpec/风格 ThemeVariant（仅一色）/种子色列表/对比度 contrastLevel + 明暗两套 48 槽冻结色板，@Serializable；含创建模板工厂）
│   │       ├── CustomFontGroup.kt · 自定义字体组（id/名称/latinPath 英文槽/cjkPath 中文槽，@Serializable）
│   │       ├── ThemeSettings.kt    · 主题设置模型（colorMode/themeId/dynamicColor/customThemes）
│   │       ├── StartupSnapshot.kt  · 冷启动预填快照：模型/助手/会话三指针 + restoreLastSession 开关的 SP 镜像同步读结果，供 ChatSelection 构造期首帧预填；默认全空+开关开，权威源仍 DataStore
│   │       ├── EffectSettings.kt   · 特效设置模型（avatarSurge 头像涌动/messageAnimation 过渡动画/glassBlur 毛玻璃一闸/sidebarMode 侧边栏模式/chatHeaderStyle 顶栏布局〔简洁默认/普通，2026-10-24 设置·布局·主页面消费〕）
│   │       ├── ChatHeaderStyle.kt · 「顶栏布局」二选一枚举（Simple 简洁 = 悬浮圆底盘按钮、吃毛玻璃闸、默认 / Normal 普通 = 现行 CenterAlignedTopAppBar）
│   │       ├── PreferenceSettings.kt · 偏好开关模型（渲染/交互/展示/功能组）：markdown·latex·html·mermaid·richHtml 与展示组已接渲染链路（mermaid/richHtml = 富内容 A/B 门，出厂双关 = 待裁 #6），restoreLastSession 已接启动恢复链，其余开关仅落盘未消费
│   │       ├── UserProfile.kt        · 用户档案（名称+头像+persona）；home 设置页签用户头/用户消息头部/用户资料页消费；persona = {{persona}} 宏数据源
│   │       ├── AssistantHeaderDisplay.kt · 「助手头像显示」二选一枚举（Assistant 助手 / Model 模型）
│   │       ├── SidebarMode.kt      · 「侧边栏模式」二选一枚举（Overlay 覆盖默认 / Push 挤压）
│   │       ├── FontSettings.kt    · 字体设置模型（fontGroupId 选中 id + customFontGroups 自定义字体组列表，供 chat 正文渲染解析 FontFamily）
│   │       ├── ChatMessage.kt      · 聊天消息（ChatRole + List<ChatMessagePart> + 树字段 parent/swipe/version + usage「本次生成累计」/ lastUsage「最后一轮真实值」/ stats + **source 消息来源〔2026-11-04 DSH MessageSource 对齐〕**）；⚠ ChatRole 枚举名是落库契约（message.role 列存 .name），改名须配存量行改写（预览期可直接清库），ChatRoleContractTest 钉死；**MessageSource 常量同为落库契约**（message.source 列存小写字面量 = RunSource.name.lowercase()，MessageSourceContractTest 双向镜像钉死）；source 管「谁叫醒的」（人类视图：≠user ⇒ UI 触发卡）、role 管 prompt 协议语义（恒 user），两者正交
│   │       ├── ChatMessagePart.kt  · 消息内容块 sealed（Thinking/Text/Tool/Image/Document/Summary/Deliverable/**A2ui**）；思考块唯一来源 = 上游原生思考字段（ChatStreamEvent.ThinkingDelta），正文即正文不做推断性改写；**Thinking.signature = Claude 加密签名、Tool.toolCallId = 服务商原样调用 id（2026-10-28 B 轮，跨任务原样回传的前提：缺签名 Claude 400、缺 id 配对失败）**；**A2ui（2026-11-12 A2UI 迁入）= raw 单一真相**（哨兵标签全文，closed 由尾标签推导不落库）；Summary = 真树一等节点：所在消息 role 恒 Assistant 且唯一 part，树上插在折叠段末条之后并把后续重挂到自己名下，「折叠」只体现在读取窗口 ChainWindow；⚠ modelId 不在 part、落 message.model_id
│   │       ├── A2uiProtocol.kt    · A2UI 协议常量（哨兵开/闭标签 + v0_9 basic catalog id——单一权威；消费方 = core:a2ui / core:agent / feature:chat）
│   │       ├── ModelInfo.kt        · 模型信息（id=UUID 主键 / wireId=请求用模型名 / providerId=身份 FK / providerName=仅展示 + 名称/类型/输入·输出模态 + ModelType·Modality 枚举 + contextTokens 模型级上下文窗口（纯数字，0=未手填；消费方 = 压缩分母与工具循环预算，经 `TaskModelResolver.chatWindowTokens` 解析——未手填回落 `DEFAULT_CONTEXT_TOKENS` = 262000，模型行不存在才为 0）+ **`temperature/topP: Float?` 模型级采样双件**（#70 D11：null = 关闭不进请求体，请求侧来源，不进会话快照）+ **`thinking: ThinkingConfig?` 模型级思考配置**（null = 跟随该 provider type 默认；请求侧唯一来源，不进入会话快照）+ **`capabilityConfig: String`**（TTS/ASR/未来 IMAGE·VIDEO 的能力私有参数 JSON；禁止放密钥）+ `chatSelectable()` 列表扩展 = 聊天侧三弹层可选清单统一判据（只留 CHAT；名字解析必须仍用全量）+ `displayName` 计算属性 = 显示名唯一口径（name 空白回落 wireId，模型名解析消费点共用）。**ModelType = CHAT/EMBEDDING/IMAGE/RERANK/TTS/ASR**；Modality 增 AUDIO）
│   │       ├── NativeWebSearch.kt · 模型内置搜索开关、官方能力解析、引用与报告模型
│   │       ├── WebSearch.kt · 独立搜索引擎、连接和统一结果模型
│   │       ├── Provider.kt         · 提供商（名称仅展示 + **图标精确 slug/别名匹配（无模糊）**/API 格式（**创建即定型、不可切换**）/单份 BaseUrl·Path·ApiKey 共用/启用 + ProviderType 枚举**四档**：OpenAI（/chat/completions）/ OpenAIResponses（/responses）/ Google / Claude，各带默认地址与路径；两种 OpenAI 是两套协议，仅 baseUrl 相同；**`kind: ProviderKind`（MODEL / VOICE）是显式身份**：MODEL = 聊天/嵌入/图像/重排通用提供商，VOICE = TTS/ASR 专用渠道，`allows(type)` / `modelTypes()` 是「谁挂什么模型」的单一判据；**`thinkingPassback`（2026-11-10 默认开）= 思考回传开关**：历史轮思考内容是否随请求发回（OpenAI=reasoning_content / Claude=thinking 签名块），收口在 ChatInputMapper.historyOf）
│   │       ├── Assistant.kt        · 助手模型（名称/头像/绑定模型/背景/流式/角色卡七字段〔2026-11-11 用户令裁剪：系统指令/附加信息/昵称/群聊开场白等九项已删，提示工程载体只剩预设〕/ST 绑定段（**思考已下沉到模型级，本类不再持有 thinking；采样 temperature/topP 已随 #70 D11 归模型级，本类不再持有**） + presetId + 世界书/正则开关与引用 + knowledgeBaseId 知识库软引用 + workenvId 工作环境软引用 + imageModelId 生图模型软引用（''=未绑定，2026-10-18 图片生成 M1；删模型/删提供商由 clearOrphanModelRefs 主动清空、工具查到悬空报可读错误）+ 压缩四项 compressModelId / compressTriggerPercent / compressKeepPercent / compressTargetTokens + **runMode 执行模式出厂值 / flowId 流程图软引用（#65 M0；D5：绑了图 ≠ 切流程模式）**）；⚠ compressModelId ''=未配置⇒压缩不可用、取值经 TaskModelResolver 勿直读；compressTriggerPercent 0=关闭自动；保留段**不再是配置项**，按 token 累加算（compressKeepCount 与「保留 N 条」均不存在）；compressTargetTokens 生效值只由 CompressionPlanner.effectiveTargetTokens 一处解析；压缩取值域常量十二条落本文件（触发/保留各自 MIN·MAX·STEP + OFF + 两个默认档 + 摘要目标 MIN·MAX·DEFAULT + **DEFAULT_COMPRESS_TRIGGER_PERCENT(75)**〔2026-10-27 压缩方式切「自动」的默认触发档〕）
│   │       ├── BuiltinPreset.kt   · 内置预设 id 常量：builtin_default（#73 单组装路线的地板落点）+ builtin_zcode（开发预设，**2026-11-14 DSH 预设删除后唯一一枚**）+ builtin_plugin_dev（插件开发预设——插件格式规范，模型自扩展知识面）+ **builtin_memory / builtin_memory_global（记忆沉淀/全局记忆沉淀预设——沉淀纪律住可编辑预设，代码零硬编码指令集，2026-11-09）**+ BUILTIN_PRESET_IDS 全集（删除保护/徽标/菜单守卫统一判据；BootstrapService 幂等播种）
│   │       ├── RunMode.kt      · 执行模式枚举 FREE/FLOW（#65 流程编排：**Run 的执行器路由**，FREE=AgentLoop / FLOW=FlowEngine 链〔M1 已接：kernel directExecutor 分派〕；**路线唯一权威、永不从 flowId 推导**——D5 铁律，PromptMode 第 5 条的同款场景）+ `DEFAULT`=FREE（保险丝禁改）+ `ofColumn` 未知/空回退 FREE
│   │       ├── FlowGraph.kt · 可序列化流程图、节点、路由边及信息任务配置；旧节点默认不开启并行。
│   │       ├── FlowExecution.kt · 流程运行与任务快照、状态枚举。
│   │       ├── ConfigScope.kt   · 配置层作用域枚举（GLOBAL 出厂种子 / ASSISTANT 助手级 / SESSION 会话级）= `config_snapshot.scope`；三层同表同 schema，运行期唯一真相源 = SESSION 层；另含 `SessionConfig.applyTo`（新建助手从全局种子物化 19 键，身份字段不动；#65 起 runMode/flowId 亦入 applyTo/of 全键拷入）
│   │       ├── ThinkingConfig.kt   · 思考（推理强度）配置**模型级一份**（2026-11-01 从助手/会话下沉）：单份 = 请求体模板 + 档位表 ThinkingLevel + 选中位；renderBody 把任意 `$名称` 占位符替换为档位值（空值=null，非空=JSON 字符串·JsonPrimitive 转义），buildExtraBody 解析为 JsonObject（越界/非法 JSON/空模板容错回 null=不注入）；三份默认常量落本文件——OPENAI（`reasoning_effort: $think`，关闭("")/低/中/高）、OPENAI_RESPONSES（`reasoning.effort: $think`，默认("")/最小/低/中/高；**默认不带 summary**——`reasoning` 是非推理模型不认的参数，要思考摘要由用户自己加 `"summary":"auto"`，事件 `response.reasoning_summary_text.delta` 已接通）、GOOGLE（嵌套 `generationConfig.thinkingConfig`，thinkingLevel 默认("")/最小/低/中/高 **五档** + 字面 `includeThoughts: true` 恒发；仅 3.x+、不接 thinkingBudget；默认档不叫「关闭」因 3.1 Pro 关不掉）、CLAUDE（**adaptive 思考**：字面 `thinking:{type:"adaptive",display:"summarized"}` + `output_config.effort:$think`，**六档** 默认("")/低/中/高/极高(xhigh)/最大(max)；默认档渲染 null ⇒ 递归摘键 ⇒ 整个 output_config 被摘除 ⇒ 用模型默认强度〔多数模型 high，Opus 5.5/Haiku 5.5 为 medium〕；⚠ **绝不写旧形态** `type:enabled`+`budget_tokens`——4.7+ 收到即 400；4.5 及更早只认旧形态，按「支持最新的、老的让用户自己填」口径由用户改模板）；读取唯一入口 `ProviderType.defaultThinking()`（模型 `ModelInfo.thinking` 为 null 时回退；**不再有 Map/forType——一个模型只属一个协议**）
│   │       ├── ProviderResolution.kt · 「当前协议」解析 `providerTypeOf(modelId, models, providers)`：模型 → 归属提供商 → ProviderType（思考已模型级，不再需要它选配置；仍用于展示/兜底）；归属按 providerId 直取（providerName 只是展示字段）；返回 null = 未选/已删 ⇒ 调用方按 OpenAI 口径兜底
│   │       ├── TavernPreset.kt     · ST 预设（TavernPreset 头 + PresetEntry 明细〔**身份 = identifier**：ST 保留词或自建裸 UUID，无独立 id 字段；marker 仅剩结构性槽位——世界书两槽/聊天历史/卡覆盖 main〕 + PresetModelParams 采样包 @Serializable：采样 12 + squash（格式模板/实用提示词 12 键已裁 B 方案：导入即弃、导出不回写）；seed/n/stop/maxContext 等按产品裁剪不建模；对应 presets/preset_entries）
│   │       ├── WorldBook.kt        · ST 世界书（WorldBook 头 + WorldBookEntry 明细（含 caseSensitive/matchWholeWords = ST matchKeys 条目匹配选项）+ WorldInfoPosition 8 位注入点；ownerAssistantId 非 null=助手单内置书；enabled 休眠字段无 UI 不消费；对应 world_books/world_book_entries）
│   │       ├── RegexScript.kt      · ST 正则脚本（RegexScript + RegexScope 三来源 / RegexPlacement 生效位置 枚举；groupId 归属全局组；对应 regex_scripts）
│   │       ├── RegexGroup.kt       · 全局正则组（RegexGroup id/name/scriptCount；组概念仅 GLOBAL 作用域，成员走 regex_scripts.group_id，删组级联删脚本）
│   │       ├── ChatSession.kt      · 会话（id/标题 + assistantId/modelId/时间戳 + pinned 置顶 + parentSessionId 父会话标记〔子代理真会话〕+ originMessageId 出生锚〔行随消息存亡，null=无锚永生〕+ config 会话配置快照〔#47 v38：创建瞬间读助手当时值整包定型冻结、助手后改不回溯；null=新聊天未落库态〕+ **sessionType（MAIN/SUBAGENT/MEMORY/AUTO，v39 显式列）/ depth（主 0、直接子 1）**；id 一律完整 UUID v4、无 sub- 前缀）
│   │       ├── Automation.kt       · 自动化领域模型（**2026-11-10 收口三轴**：AutomationTask = triggers **集合**〔多选 OR〕/anchorType-anchorId 范围〔SESSION=schedule_* 工具内部形态，UI 不暴露〕/execution/modelId-presetId-toolGroups **三件套**〔空 = 跟随锚〕/enabled/nextFireAt；AutomationRun：sessionId/status/usage〔fan-out 逐目标各一条〕；AutomationTrigger 密封族 = At/After/Every/Daily/Weekly/Cron + **Rounds(每N轮)**〔Event 族退役〕；**ExecutionKind DELIVER|CHILD 两形态**〔MEMORY 退役——记忆沉淀 = 子代理 + 配方，按任务 id 注册 runner，CHILD 派发命中即走；ReturnPolicy 死轴整体删除〕；AutomationKind SYSTEM|USER；AutomationEvent 常量 = turn_finished〔Rounds 轮次信号〕+ job_finished〔保留未接线〕）
│   │       ├── SessionPermission.kt · 档位、存储状态和工具访问类别
│   │       ├── SessionConfig.kt    · 会话配置快照（#47 助手=类/会话=实例）：注入模式 + 本地工具/MCP 勾组 + 绑定四件 + 压缩四件 + 知识库/工作环境/生图软引用 + **runMode 执行模式 / flowId 流程图软引用（#65 M0；D5 铁律键——两键互不推导）** + chatModelId（全局默认聊天模型：只在 GLOBAL 种子有语义，新建助手物化进 assistant.modelId，applyTo/of 不含）；**采样键 temperature/topP 已随 #70 D11 归模型级退役 + memoryAuto/memoryModelId 已随自动化 v2 退役（2026-11-09：启停 = 任务 Switch、沉淀模型 = 任务三件套；旧 JSON 键读侧 ignoreUnknownKeys 静默忽略）**；身份字段不入、modelId 走 session.model_id 独立列（创建拷贝）；`of(assistant)` = 创建定型唯一入口（#65 两键全键拷入）；死引用读时过滤；方案 → design/功能/会话配置快照化/方案.md
│   │       ├── SessionTimeline.kt   · 会话时间线读取结果：messages=当前选中路径 + versions=每 id→同轮全版本 id；单事务一次读返回体（同快照，杜绝版本图脏读）
│   │       ├── ChatVideoInput.kt   · 百炼与方舟连接模板、官方端点和模型视频能力判定、绑定 URL 的模型覆盖设置
│   │       ├── ChatStream.kt       · 流式补全模型（**三协议通用扁平表，取并集**〔2026-10-13 用户拍板「表必须三厂商完全通用，各厂商拉自己要求的有效字段再组装」〕：PromptMessage(+PromptImage)/ToolCall/**NativeBlock**/ChatStreamRequest/ChatStreamEvent sealed）。PromptMessage 通用列 = role/texts/images/toolCalls/toolCallId/**toolName**（三家共有语义）+ **nativeBlocks**（某家专有且必须原样回传的块）+ **blockOrder**（assistant 回合内容块**原始顺序**，`List<BlockKind>`）+ **reasoning**（2026-11-10 思考回传：assistant 历史行思考原文，OpenAI 格式映射 reasoning_content，其余格式不消费；空 = 无思考或开关关）；三家分开的理由：专有块塞进通用列会污染语义（Claude 的 thinking 既不是「文本」也不是「工具调用」），而并集口径要求不丢信息——**公约数口径会把 Claude 的签名直接切掉等于没修**；各 wire 格式只取自己 `NativeBlock.protocol` 那一份，故专有块绝不串味。**toolName 为何单列**（真机实证补）：[toolCallId] 是**调用 id**（`call_43493`），而 Gemini 的 `functionResponse.name` 要的是**函数名**（`get_weather`）——真机实证拿 id 充数即 400；两者语义不同不可互替；OpenAI 的 `tool_call_id` 与 Claude 的 `tool_use_id` 要的确实是 id，故只有 Gemini 读 toolName。**blockOrder 为什么必须存**：官方明令最新 assistant 消息内 thinking 块的序列须与模型生成时一致、**不得重排**，且思考块要与它当初伴随的 tool_use 一起回传——只按类型分组输出在交错回合下即改写序列 ⇒ 400；取值来源是 Claude `content_block_start` 自带的 index（协议原始位次，最精确），故由**格式侧**产出（ContentOrder 事件），编排侧只搬运；为空 = 无顺序信息，各格式按既有顺序拼。ToolCall 含 **thoughtSignature**（Gemini part 级签名，与 functionCall 同级，Gemini 3 对当前 turn 内每个 FC 强制校验、漏传 400；**真机实证并行时仅第一个 FC 带、第二个无**；OpenAI/Claude 恒 null——两家无此字段；**只活在一次生成的内存工具回环内、不落库**，因官方只校验当前 turn、历史 turn 不校验）。**NativeBlock** = 协议原生内容块（原样透传格子）：payload 是**未经解析的原始 JSON**，落表与出表都不改写（签名是加密串，任何再序列化/字段重排都可能破坏它，故只搬运不理解——对齐官方 SDK `content: response.content` 原样 echo）；protocol 标明产出方，各家只发自己那份；同样只在一次生成的内存回环内、不落库。ChatStreamRequest 含 extraBody：**当前模型所属协议**的思考配置渲染出的附加 JSON——`assistant.thinking.forType(provider.type).buildExtraBody()`，三协议 wire 体深度合并注入，片段内 JsonNull 键=摘键不发送〔嵌套层同样递归摘除〕）/ChatStreamEvent（含 **NativeBlockReceived**：专有块完整到达，供编排侧原样回传，**不参与渲染**——思考文本另由 ThinkingDelta 驱动 UI；**ContentOrder**：块序，Claude 才发；**BlockKind** 枚举 TEXT/TOOL/NATIVE）
│   │       ├── TokenUsage.kt       · 补全 token 用量（输入/缓存/输出，各 provider 归一）
│   │       ├── GenerationStats.kt  · 任务级生成统计（2026-10-17 统计栏改版）：GenerationStats（请求数/模型·工具耗时/TTFT 和与计数，气泡两块统计栏数据源）+ GenerationStatsCollector 纯函数收集器（轮边界打点：onRoundStart/onFirstToken 同轮幂等/onRoundEnd/onToolRun/onUsage → stats()/usage() 快照；token 求和写 usage 列「累计」新语义；**reset()（2026-11-07）：插话段切换时全归零，新段从零累积**；**实时面（2026-11-11）**：onStreamDelta（流式期每内容 delta 计 1 = 当前轮输出 token 估算）+ usageLive()（已完轮真实值 + 当前轮估算；onUsage 落地即清估算防双算）+ statsLive(now)（模型用时含在飞轮活体段）——表盘实时跳动的事实源，不落库）
│   │       ├── McpServer.kt        · MCP 服务器模型（id/name/transport·SSE·HTTP·STDIO/url/command/args/headersJson/enabled）
│   │       ├── Tool.kt             · 工具声明（ToolDefinition + ToolResultContent〔text + isError + images 展示通道 + modelImages 视觉通道 + deliverables 交付卡通道（#72 M4：present 成品 → Deliverable part）〕 + ToolSource 枚举 LOCAL/MCP/PLUGIN）
│   │       ├── RunSource.kt       · 唤醒源枚举（USER/SCHEDULE/JOB/SUBAGENT/EXTERNAL/GOAL/**MEMORY〔框架派发的记忆沉淀子代理：真会话走主管线，工具语境与结算按它分流，2026-11-09〕**；MessageSource 的枚举镜像源，name.lowercase() 即落库字面量）
│   │       ├── KnowledgeBase.kt    · 知识库（RAG 形态 A：id/name + 检索配置五项——嵌入模型 id（必选软引用，""=未配置）/排序模型 id（可选，""=零调用）/topK(5)/threshold(0.5)/dimensions(null=请求体不传)；助手经 knowledgeBaseId 软引用换绑；对应 knowledge.db knowledge_base）
│   │       ├── KnowledgeDocument.kt · 知识库文档（一条 = 一个导入的 txt/md 文件：charCount/chunkCount + KnowledgeDocumentStatus 四态（PENDING/INDEXING/READY/FAILED）+ failReason；原文件不留存（拍板 4），正文全文来源在块里）
│   │       ├── KnowledgeSearchHit.kt · 检索命中（chunkId/docName/text/score，一次 search_knowledge 的一条结果）+ RerankHit（/rerank 精排单条：index 对应送排下标 + relevanceScore 降序取 topN）+ KnowledgeSearchResult（命中+诊断统计 embeddedCount/candidateCount/bestScore，空表时工具层三分：无已向量块/全部陈旧/低于阈值）
│   │       ├── WorkEnv.kt          · 工作环境（M1 文件面）五模型：WorkEnv(id/name/时间戳，meta.json 的 domain 投影——文件系统即真相无 Room 桶) + WorkEnvFileEntry(name/relPath 相对工作区根/isDirectory/size/lastModified) + WorkEnvStats + WorkEnvFileText(truncated 截断标志 + **encoding 检测到的编码名，编辑器保存按它写回**) + WorkEnvCapability(能力档案：abi/ripgrep/busybox/jq/toybox/detail + M2 两字段 proot/rootfsStatus 默认值追加〔false/空串 = 未探测按不可用，M1 消费方零改动〕) + 常量 WORKENV_READ_MAX_BYTES=512K（读取上限唯一权威住 model——domain 接口默认参数要用而 domain 不能依赖 workenv；其余限额住 core:workenv WorkEnvLimits）；助手经 workenvId 软引用绑定；方案 → design/功能/workenv/方案.md
│   │       ├── text/TextEncoding.kt · 文本编码枚举（UTF-8 / UTF-8 BOM / UTF-16 LE·BE / **无 BOM 的 UTF-16 LE·BE** / GB18030 / Latin-1 兜底）：**编码 ≠ 文件格式**（格式决定怎么染色，编码决定字节怎么翻译）；带 BOM 与无 BOM 必须是**两个档位**（合用会白跳 2 字节吃字、保存时凭空插 BOM）；住 model 是因为 core:workenv（读写文件）与 core:editor 共用，而 workenv 不能反向依赖带 Compose 的编辑器模块
│   │       ├── text/TextCodec.kt    · 编码检测与编解码（纯 Kotlin/JVM 零 Android，JVM 单测直跑）：检测顺序 = BOM → **无 BOM UTF-16（必须先于 UTF-8 判，NUL 在 UTF-8 里也合法，顺序错了 UTF-16 会被当 UTF-8 = 显示夹 NUL 乱码且保存毁文件）** → 严格 UTF-8 → GB18030 候选 → Latin-1 兜底；**decode/encode 必须可往返逐字节还原**（编码判错不是显示问题，是永久毁数据——GBK 文件被当 UTF-8 存回去就没救了）；BOM 跳字节一律取 `TextEncoding.bomSkip`（decode 与 decodeStream 同源，不两处漂移）；大文件走 `decodeStream` 不落地整份 ByteArray；`charsetFor` 单点收口（窗口化读取共用）；回归门 = :core:model:test TextCodecTest 16 例
│   │       ├── text/WindowedTextSource.kt · **窗口化文本源接口（M1.5）**：totalBytes / encodingName / lineCount + `readLines(from,to)`（越界自动收窄、**不抛异常**）；实现方在 core:workenv（要 File IO）、消费方在 core:editor（要渲染），接口住 model 让两边都不反向依赖对方
│   │       ├── WorkEnvExtension.kt · **M6 工作区拓展领域视图**（global 全文件权限意图 / nativeShell 危险开关 / treeUri SAF / path 子集真实路径；`enabled = global || path`）
│   │       ├── LinuxEnv.kt         · Linux 环境（M2 L2 + M3 多容器）模型：LinuxEnvStatus 五态 sealed（NotInstalled / Downloading(percent，负值=不定量) / Extracting(entries) / Installed(image) / Broken(reason)——容器列表页与能力档案行唯一判据，RootfsDoctor 同款）+ RootfsImageInfo（+verified = 安装时 sha256 硬验过与否）+ ContainerInfo/ContainerState（容器登记条目投影 × 五态 = 容器列表页数据源）/ AddContainerResult；方案 → design/功能/workenv/M2方案.md §3.3 + M3方案.md
│   │       ├── Memory.kt          · 记忆域模型（→ design/功能/记忆/方案.md + M2方案.md + M3方案.md）：MemoryScopeType 三档（SESSION/ASSISTANT/GLOBAL）+ MemoryScope（id：GLOBAL 恒空串；companion 三工厂 global()/session()/assistant()）+ MemoryFile（content=frontmatter+正文全文〔模型读写真身〕+ title/description/aliases/body 实现层解析字段 + version=SHA-256 前 12 hex 乐观锁；MAX_BYTES=48K 唯一权威住 model）+ MemorySceneCard（锚版本）+ MemoryWriteResult 三态（Success/Conflict 附 current/Rejected）+ MemoryConsolidationRun/MemoryConsolidationStatus（M3 随沉淀改名；status.progress = D13 运行中进度行，非运行态 null；run.usage = T2 token 账）
│   │       ├── Skill.kt           · 技能域模型（#72 M6）：SkillSummary（name=目录名 + description 来自 frontmatter + fileCount 递归计数 + hasSkillMd + lastModifiedMillis）+ SkillFileEntry（relPath 相对技能根正斜杠/name/isDir/sizeBytes——详情页目录级浏览条目）；存储 = 文件系统即真相（filesDir/skills），无 Room
│   │       ├── Subagent.kt         · 子代理域模型（T4 旧桶时代遗物，真会话化后**零引用候命死代码**——删除待用户明令）：SubagentSession/SubagentMessage/SubagentStatus
│   │       ├── TodoList.kt         · 任务清单域模型（工具异步 T2 + M8 对齐）：TodoStatus 三态（PENDING/IN_PROGRESS/COMPLETED）+ TodoPriority（HIGH/MEDIUM/LOW，缺省 MEDIUM）+ TodoItem（text/status/priority）——会话级清单，落盘经 TodoListStore
│   │       ├── Schedule.kt         · 定时唤醒域模型（工具异步 T3）：ScheduleKind 四态（ONCE/DAILY/WEEKLY/CRON）+ Schedule（id/sessionId/message/kind/runAt/timeOfDay/weekdays/cron/createdAt/lastFiredAt/enabled）
│   │       ├── StorageStats.kt     · 数据占用快照（文本字节/图片·文件磁盘大小 + AssistantUsage 每助手聚合）；⚠ textCharCount 口径 = Unicode 码点（SQLite LENGTH 语义，astral 字符计 1）
│   │       ├── UsageStats.kt       · 主页统计快照（今日/累计 token + 今日/累计用户消息数；一次性聚合非实时流，Long 防溢出）；token=SUM(prompt)+SUM(completion) 且 cached 不并入、不按 is_selected 过滤；消息数只算 role 用户且 is_selected；权威定义 → design/功能/主页统计/方案.md §4
│   │       ├── VoiceProfile.kt     · 语音配置领域视图，按方向解析有效连接、模型及流式播放方式。
│   │       ├── VoiceProtocol.kt    · 按语音方向声明端点与默认模型。支持流式播放的协议声明 PCM 格式。
│   │       ├── Pcm16Format.kt · 原始 PCM 的采样率、声道数和每帧字节数。
│   │       ├── cache/SynchronizedLruCache.kt · 纯 Kotlin 有界 LRU 原语（core/feature 两侧唯一实现）：LinkedHashMap(accessOrder=true) + removeEldestEntry + synchronized(store) 单锁；get 也刷新新鲜度；require(maxEntries>0)；不用 android.util.LruCache——local test 是空壳 stub 测不了逐出；无锁主线程变体见 feature/chat/LruMap.kt
│   │       ├── log/MineLog.kt      · 进程级日志汇点（预期内失败唯一落点）：w/e 两级 + install(Sink) 装配；缺省空实现 ⇒ JVM 单测零副作用（全仓未开 returnDefaultValues），Android 侧由 app 壳装到 android.util.Log；热路径成功分支禁调
│   │       ├── log/ProbeGate.kt    · 取证探针全局唯一开关（2026-10-16 用户令：全仓只此一闸、默认关）：ON 一值两层接入——发射层（app 壳按关态 MineLog.silence 静默 4 个取证标签：RichRepro/GeoProbe/ThinkProbe/RichPerf）+ 直连层（裸 Log.d 工具执行·latex 失败 + 混在契约标签下的反查零候选/B 系列读数行内判闸）；**机械层已退役**〔2026-10-18 十八拍结案：UI 帧滚动几何族整体拆除（StreamProbe/ThinkingProbe/ThinkingTimeline/FrameGeometryProbe+Host+Ime/FrameJankProbe 及全部挂点）；现役测量工具 = RichPerfProbe（P1 正文构建）+ BodyBuildProbe（大段 Text 测量），内部自闸 ON〕；契约失败收容/AppNav 哨兵/功能性探测量（RichVisualGate 视觉就绪探测、B 复量确认轮、REPAIR_VH_JS 兜底修复）不在管辖
│   │       └── NetworkLogEntry.kt  · 网络抓包条目（方法/URL/请求头·请求体/响应体/状态码·响应头/耗时/错误；响应体四字段 `responseBody`〔null=未采集、""=已采集但空〕/`responseBodyTruncated`/`responseBodyBytes`〔实际到达字节，截断后仍计数〕/`responseBodyDone`〔接收中 vs 定稿〕；companion 两条上限权威 `REQUEST_BODY_MAX_CHARS = 1_000_000` / `RESPONSE_BODY_MAX_CHARS = 500_000`）
│   │   └── src/test/java/com/mine/minechat/core/model/
│   │       ├── ThinkingConfigTest.kt · 思考配置 JVM 单测（gradlew :core:model:test；JUnit5 17 例：关闭档→JsonNull / 非空档→字符串 / 任意 `$名称` 占位符 / 引号·反斜杠转义 / 非法模板·顶层非对象→null / 越界选中位容错 / 预览文本 / 嵌套对象模板 + **三协议默认**〔OpenAI 顶层 reasoning_effort 且默认关闭；Gemini 默认档不发 thinkingLevel 但恒带 includeThoughts、五档且无「关闭」档名、选中档出小写枚举值；Claude 空模板零注入〕 + **读取回退**〔缺键回落协议默认 / 有配置不回落 / 协议未知按 OpenAI 兜底〕）
│   │       ├── FlowExecutionTest.kt · 旧流程默认值与运行快照 JSON 往返测试。
│   │       ├── ProviderKindTest.kt · 提供商种类→模型类型单一判据 2 例（MODEL 只接 CHAT/EMBEDDING/IMAGE/RERANK、拒 TTS·ASR；VOICE 只接 TTS/ASR、拒 CHAT）——仓库守卫与模型编辑页候选集共用
│   │       ├── ChatRoleContractTest.kt · 角色枚举名契约单测：钉死 ChatRole.User.name=="User"、Assistant.name=="Assistant" = message.role 列存量行字面量（枚举改名会让新旧行字面量失配⇒统计静默归零，只有钉值能防）
│   │       ├── cache/SynchronizedLruCacheTest.kt · LRU 原语 7 例（与 main 侧 cache/ 同包）：逐出顺序可断言 / get 保活（命中即刷新新鲜度）/ 容量上界 / clear+size / 非正容量抛 IllegalArgumentException / 并发冒烟 4×500 / 容量 1
│   │       └── LinuxEnvContractTest.kt · M2 契约默认值 3 例：M1 旧构造形态不写 proot/rootfsStatus 取保守默认〔false/空串〕/ RootfsImageInfo 三非核心字段有默认 / LinuxEnvStatus 五态构造与数据相等——钉死「默认值加字段 ⇒ M1 消费方零改动」兼容口径
│   │       └── GenerationStatsCollectorTest.kt · 统计收集器 9 例（2026-10-17 统计栏改版）：请求数含重试轮 / TTFT 同轮幂等 / 逐轮各记 / 失败轮不进分母 / 模型·工具耗时各自累计 / token 三项跨轮求和 / 无回报保持零 / 快照只读
│   ├── domain/                     · 业务引擎 + 仓库接口（纯 Kotlin · java-library · 依赖 core:model）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── src/main/java/com/mine/minechat/core/domain/
│   │   │   ├── workspace/
│   │   │   │   ├── WorkspaceRun.kt · 执行会话工作区、目录作用域、读取快照与指令预算
│   │   │   │   ├── ProjectInstructions.kt · 项目指令识别、相对引用及来源诊断
│   │   │   │   ├── WorkspacePrompt.kt · 在实际请求中展开预设工作区宏
│   │   │   │   ├── WorkspaceRebinder.kt · 会话工作区换绑口
│   │   │   │   └── WorkspaceSkillSource.kt · 项目技能目录契约
│   │   │   ├── repository/         · 仓库「接口」（只定义不实现，实现见 core/repository）
│   │   │   │   ├── SelectionStore.kt · 当前选中接口（DataStore）：modelId/assistantId/sessionId Flow + 对应 setter + setAssistantAndSession 双键一次写齐（单次 edit + 单次镜像提交 ⇒ 防跨助手串台）+ startupSnapshot() 同步读 SP 镜像（非 suspend，首帧预填）+ syncStartupMirror() 权威回填（BootstrapService 冷启调用）；会话指针持久受 restoreLastSession 设置门控
│   │   │   │   ├── TodoListStore.kt · 任务清单内存态（T2）：按会话 id 隔离的 `MutableStateFlow<List<TodoItem>>`（同会话引用稳定）+ replace 整表替换 + clear + `preload(sid)`（IO 预加载，切会话不再主线程读盘，P1-1）；**可选落盘**（App 装配 `filesDir/todo/<sid>.json`，tmp+rename；**M8：落盘格式加 priority，旧盘缺省 MEDIUM**）+ **delete(sessionId) 删会话联动清内存+文件（2026-10-31）**；写入 = todo_write、读取 = todo_read 与聊天页进度卡
│   │   │   │   ├── ScheduleMath.kt · 定时唤醒时间计算（T3 纯函数）：ONCE/DAILY/WEEKLY 直算 + CRON 五字段子集（*/数字/a-b/列表/步长，逐分钟扫描上限一年）+ parseTimeOfDay/parseDateTime/format/weekdayName；非法 = null
│   │   │   │   ├── ScheduleRepository.kt · 定时唤醒仓库接口（T3）：all/get/add/update/delete + **deleteBySession（会话删除联动清该会话全部条目，2026-10-31）**；实现 = JSON 文件（filesDir/schedule/schedules.json，零 DB 迁移）——**schedule_* 工具已切 AutomationRepository（2026-11-07），本接口待退役**
│   │   │   │   ├── AutomationRepository.kt · 自动化任务仓库接口（2026-11-07）：tasks 热流/getById/upsert/delete（拒 SYSTEM）/runsOf 倒序限量/recordRun/clearRuns/sweepRuns TTL
│   │   │   │   ├── SettingsRepository.kt · 个性化设置接口：themeSettings/effectSettings/preferenceSettings/userProfile/fontSettings Flow + themeSettingsSnapshot()/userProfileSnapshot()/effectSettingsSnapshot()/preferenceSettingsSnapshot() 首帧同步快照四口（均读 SP 镜像非 suspend；特效/偏好两口 2026-10-14 增——重进首帧不闪默认态/富路由门不误判）+ 主题/特效/偏好/用户名头像用户设定/字体组 set 方法 + crashAutoLogEnabled 崩溃常开日志开关（Flow + set，兜底调试页）
│   │   │   │   ├── ProviderRepository.kt · 提供商接口：providers Flow + getById + upsert/delete/reorder（拖拽排序；身份定位一律 id，无按名查找 getByName）
│   │   │   │   ├── ModelRepository.kt · 模型接口：models Flow + getByProvider(providerId)/upsert/delete（upsert：id 空=新挂载，按 (providerId, wireId) 查重铸 UUID 主键）
│   │   │   │   ├── AssistantRepository.kt · 助手接口：assistants Flow + assistantsSnapshot 同步快照（热流当前值，暖进程首帧 initial 用）+ assistantsNow 直查库真值（suspend 单查绕过 Flow；「刚写完就要读」的路径专用——首启播种后兜底读 Flow 快照会拿写前旧值，2026-10-15 真机定罪）+ upsert/delete
│   │   │   │   ├── ConfigRepository.kt · 配置层读写口（v43）：`observeGlobal()` / `global()` / `updateGlobal(transform)`——全局 = 出厂种子（新建助手读一次物化，此后不回溯）；缺行 = 出厂默认
│   │   │   │   ├── SessionRepository.kt · 会话接口：observeByAssistant（侧边栏，排除子会话）/observeChildren（子代理面板，**2026-11-09 面板分家只列 SUBAGENT**）/**observeMemorySessions(parentId?)（沉淀会话列表：非空 = 会话域源会话名下 / 空 = 全局域 builtin_system 名下）/observeMemorySessionsOfAssistant（助手域源会话并集）——记忆页与后台中心消费**/getById/observeById/**latestWithMessages（删除回退：某助手最近一条有真实消息的会话，无则 null）/upsert/delete(单个·批量，删父级联删子)/setPinned(单个·批量)/rename/touch/**sweepOrphanChildren（v36 孤儿扫除：锚悬空的子会话行删除；删消息后 + resetAfter 后 + 启动三路触发）**/**sessionIdsOfAssistant（2026-11-03 删助手前收集会话清单——行随 FK 级联消失，删后枚举不到；供会话级附属存储逐会话清理）**/**observeMainSessions（v2：全部主会话——自动化「指定会话」锚选择器）**/**mainSessionIds（v2：Rounds 冷启补评逐会话扫描）**；updateConfig 契约写明「transform 原样返回 = 零落库」+ 判据只能比传入的 config、不得拿助手出厂值当对照（2026-10-26）
│   │   │   │   ├── SessionForkRepository.kt · **会话分叉接口（2026-11-09 派发统一）**：branchSession 全量分支（会话行+配置快照+整棵消息树含压缩前历史与全部版本组）/ forkWindow 窗口 fork（选中链连续片段按原结构拷进子会话，首条挂 null 成根）/ **forkFull 全量 fork（v2：整棵树拷进已存在目标——自动化 CHILD×指定会话「copy 整个主会话」）**；实现在 core:repository SessionForker
│   │   │   │   ├── MessageRepository.kt · 消息树接口：getTimeline（单事务读时间线+版本图）/hasAnyMessage/appendUser（**带 source 消息来源**，2026-11-04 DSH 对齐：UI=user、程序化轮=RunSource 小写——role 恒 User 管 prompt，source 管人类视图）/seedGreeting/appendAssistant/regenerate/versionsOf/selectVersion/delete/insertSummary（插摘要行 + foldedToId 孩子改挂摘要名下；四条门卫任一不满足即抛）/unfoldSummary（逆操作；⚠ 绝不复用 delete——CASCADE 会删折叠点后整段下游）；appendAssistant/regenerate 带 lastUsage（末轮真实 usage，2026-10-22 上下文环）/**isAttachmentReferenced（#84 附件引用守卫：默认 false 放行删除——测试假件零改动，生产实现覆写真查询）**
│   │   │   │   ├── ChatStreamRepository.kt · 流式补全接口：stream(request) → Flow<ChatStreamEvent>
│   │   │   │   ├── RemoteModelRepository.kt · 远端模型目录接口：listModels(provider, forceRefresh=false) → List<ModelInfo>；契约含进程内结果缓存——默认走缓存、forceRefresh 跳过并覆盖（UI 刷新按钮专用）、缓存键含格式/地址/密钥指纹 ⇒ 改配置即 miss、失败不回退过期值、返回值视为只读
│   │   │   │   ├── StorageStatsRepository.kt · 数据详情占用接口：computeStats() → StorageStats（进入页面时一次性计算）
│   │   │   │   ├── UsageStatsRepository.kt · 主页用量统计接口：load() → UsageStats；⚠ 一次性快照非 Flow——流式期每 chunk 更新 message 行会让失效通知触发全表 SUM 反复重算（主页每次进入都是新 nav entry，VM 重建即重拉）；与 StorageStatsRepository 职责不同互不复用：那个算存储占用字节，本仓库算 token 用量与用户消息条数
│   │   │   │   ├── McpServerRepository.kt · MCP 服务器接口：servers Flow + getById/upsert/delete
│   │   │   │   ├── ToolDescriptionRepository.kt · 工具描述覆盖接口：overrides Flow（工具名→描述）+ setOverride(toolName, description)
│   │   │   │   ├── WebSearchRepository.kt · 搜索和连接配置的域契约
│   │   │   │   ├── ToolSettingsRepository.kt · 工具级配置仓库：hanimeCookie + mcpLongTaskServerIds；**per-tool 禁用集与常驻例外表（D7 两轴）已于 2026-11-10 退役**
│   │   │   │   ├── VoiceProfilesRepository.kt · 语音配置仓库接口：profiles Flow + save(整体覆盖)。**存储 = provider + model**（一条 VoiceProfile = 一个 provider 连接 + 一个 type=TTS/ASR 的 model；能力参数落 model.capability_config，密钥只住 provider.api_key）
│   │   │   │   ├── PresetRepository.kt · 预设接口：presets Flow + getById/upsert/delete（ST 组装管线消费；身份定位一律 id，无默认预设概念——未绑定预设走原生简单路线）
│   │   │   │   ├── WorldBookRepository.kt · 世界书接口：globalWorldBooks Flow + ensurePrivateBook（助手单内置书：有则取第一本/无则自动建）+ getById/getByIds/getPrivateForAssistant/upsert/delete（ST 组装管线，无 observeByOwner）
│   │   │   │   ├── RegexRepository.kt · 正则接口：globalScripts Flow + observeByOwner/observeByPreset/observeByGroup（管理 UI 反应式）/getByPreset（组装·导出·复制一次性取）/getById/getByIds/getPrivateForAssistant/upsert/delete（ST 组装管线）
│   │   │   │   ├── RegexGroupRepository.kt · 全局正则组接口：groupsWithCount Flow + getById/create/rename/delete（删组级联删组内脚本；组制仅全局级）
│   │   │   │   ├── NetworkLogRepository.kt · 网络抓包接口：entries Flow（新请求在前）+ clear（实现在 core/network debug/NetworkLogStore）
│   │   │   │   ├── KnowledgeBaseRepository.kt · 知识库接口：knowledgeBases Flow + getById/upsert/delete（删库级联删文档与块；助手软引用——删库不动绑定列，实现见 core:knowledge）
│   │   │   │   ├── FlowRepository.kt · 流程图接口（#65 M0）：flows Flow（更新时间倒序，坏 payload 跳过）+ getById/save（id 空串由实现生成）/delete；死引用读侧过滤不回清（实现见 core:repository）
│   │   │   │   ├── FlowExecutionRepository.kt · 流程运行存档接口：观察、开始、任务更新、终局与删除。
│   │   │   │   ├── KnowledgeIndexRepository.kt · 知识库索引接口：documents(kbId) Flow + importFile(kbId,fileName,mime,bytes)（失败=FAILED+failReason 不抛）/retryDocument/deleteDocument/search(kbId,query)→KnowledgeSearchResult（命中+诊断统计；查询向量化失败抛可读异常，工具层转错误文本）/rebuild(kbId)/staleCount(kbId)（实现见 core:knowledge）
│   │   │   │   ├── EmbeddingRepository.kt · 文本嵌入接口：embed(provider,modelName,texts,dimensions?) → List<FloatArray>（OpenAI 兼容 /embeddings，顺序一致；批量 ≤64 由调用方控制，实现见 core:network）
│   │   │   │   ├── RerankRepository.kt · 排序精排接口：rerank(provider,modelName,query,documents,topN) → List<RerankHit> 降序（可选增强——失败调用方降级纯向量结果，实现见 core:network）
│   │   │   │   └── MobileStatusRepository.kt · 无障碍状态口（Mobile use）：accessibilityEnabled Flow（服务生命周期 + 系统设置双源）+ captureReady Flow（M2 视觉通道）+ adbState Flow（M3 ADB/Shizuku 三态，MobileAdbState 枚举住本文件）+ requestAdbPermission() + suspend refresh()；实现在 core:mobile，唯一消费方 = feature:tools Mobile use 设置页
│   │   │   │   ├── ReplyImageRepository.kt · 回复去重预约与同回复图片追加接口。
│   │   │   │   ├── MediaRepository.kt · 媒体去向、网关配对和读写端口。
│   │   │   │   ├── ImageGenerationRepository.kt · 生图接口（2026-10-18 图片生成 M1，仓库接口第 17 个）：generate(provider,modelName,prompt) → ByteArray 图片字节（OpenAI 兼容 POST {base}/images/generations 恒两键 {model,prompt}；b64 直解码 / url 经同一 client 下载——签名 URL 有时效拿到字节才算成功；失败抛可读异常由工具层转 ❌ 文本，实现见 core:network）
│   │   │   │   ├── TtsRepository.kt · 语音合成仓库端口，提供完整音频字节与可取消的 PCM 流。
│   │   │   │   ├── WorkEnvRepository.kt · 工作区接口：workEnvs Flow（createdAt 倒排）+ getById（meta 损坏=null）/create(id=UUID)/rename/**setRootfsId/getRootfsId（M3 容器绑定读写两腿：''=跟随默认，不校验目标在装——悬空由 shell 前置报错）**/delete（递归删整目录，不回清助手绑定列）；助手软引用——删工作区不动绑定列，工具查不到报「已删除」（实现见 core:workenv）
│   │   │   │   ├── WorkEnvFileRepository.kt · 工作区文件面接口（用户侧：浏览/预览/导入/新建/导出/统计/能力档案；AI 八件套工具不经本接口直走引擎，两面共用同一 PathGuard 与限额）：listDir（500 截断）/readText（512K 截断 truncated）/importFile（20M 上限、同名 (1) 后缀，返回实际落位路径）/createEntry（新建空文件或目录，同名已存在/名称非法 = false，2026-11-11）/delete/exportZip（files/ 子树整包）/stats/capabilities（suspend+IO 调度——首调真 exec 数枚进程，绝不可主线程即取）；越界/非法路径 = null/false 绝不抛异常（实现见 core:workenv）
│   │   │   │   ├── SkillRepository.kt   · 技能仓库接口（#72 M6：管理面 + AI 工具面共用实现〔core:skill〕）：list 摘要扫描〔ListSkillResult = summaries + errorMessage〕/create(name)〔**只建目录——SKILL.md 不自动生成，2026-11-10 用户裁定**〕/skillMdTemplate〔SKILL.md frontmatter 模板预填——模板唯一权威防 feature 层复制格式知识〕/delete/tree〔目录级浏览〕/readText〔1MB 上限〕/writeText〔不存在即创建〕/createFolder/deleteEntry〔拒删技能根〕；契约 = 失败 null/false + errorMessage 绝不抛；实现见 core:skill
│   │   │   │   ├── LinuxEnvRepository.kt · **工作区容器接口**（M4 2026-10-29「一个工作区就是一个容器」重写，仓库接口第 16 个）：install(envId)/startInstall(envId)〔后台受理，立即返回〕/status〔envId→五态流〕/installFailures/clearInstallFailure/reinstall/uninstall/imageInfo/statusOf(envId)/containerPath(envId)〔落盘绝对路径，配置页胶囊数据源〕/defaultContainerUrl；**登记面（containers/addContainer/removeContainer/containerState）随容器层整体退役**；镜像源 = RootfsRegistry 内置常量，**sha256 一律不校验**（→ M4方案.md）
│   │   │   │   ├── MemoryRepository.kt · 记忆仓库接口（四元组定位 scope+category+name：文件库 content 层 write/replace/append/delete + updateFileFields 字段层〔带重命名语义，锁内写新删旧〕+ **注入池两口：setPinned〔只拨常驻开关，不动顺序〕/ reorder〔全列顺序写回，常驻与否都参与〕** + 会话清理 + 沉淀历史 runsFlow/clearRuns）
│   │   │   │   └── AttachmentRepository.kt · 附件垃圾回收接口：clearPending()（待发目录整目录盲删——按定义那里的文件不被任何消息行引用）+ sweepOrphans(keepYoungerThanMs)（已发目录「目录枚举 − message_part 引用集」差集清扫；⚠ 引用集必须单表无 JOIN 查询——JOIN 会缩引用集删活文件）；年龄闸 5min（挡「改名完成但行未落库」，promote 后须 setLastModified）；目录名常量 UploadDirName/PendingDirName
│   │   │   ├── attachment/         · 附件路径工具 + 文件归一化判定层（纯 JVM，无 Android 依赖）
│   │   │   │   ├── GeneratedImageFiles.kt · 生成图片格式识别与附件写入。
│   │   │   │   ├── ImageBytes.kt · 单次写入图片源与 SHA-256 本机原件提交。
│   │   │   │   ├── MediaBase64.kt · 流式裸 Base64 编码。
│   │   │   │   ├── AttachmentPaths.kt · localPathOf(url)：落库 url（Uri.fromFile 的 file:// 形态，含百分号转义）→ 本地绝对路径；⚠ 用 java.net.URI 而非 URLDecoder——「+」在物理名里合法，URLDecoder 会解成空格 ⇒ 差集判定误判成孤儿删掉活文件；非 file 协议返 null；URI 解析失败退回裸剥前缀（宁可少收一个垃圾，不可误删一个真文件）；单测同模块同包（AttachmentPathsTest 6 例）
│   │   │   │   └── filekind/       · **文件归一化判定层**（2026-11-13 附件归一化：全链路「这是什么文件」的唯一权威，聊天附件与 workenv 工具面共用；三源合判 = 魔数 → 扩展名全量表 → 内容扫描，安全不变式 = **Text 型须头块无 NUL 才进文本通道**〔git/VS Code 同款〕，二进制永不进文本通道）
│   │   │   │       ├── FileKind.kt · 归一化八型枚举（Text/Image/Video/Audio/Pdf/Office/Archive/Binary——型即策略：Text 独占文本通道、Image 走 vision、其余占位符）+ 中文型名 label（占位符与可读错误共用）+ defaultMime（魔数未中时 best-effort）+ FileFormats.fmtBytes 字节人性化
│   │   │   │       ├── FileMagic.kt · 魔数嗅探（判定层 1，二进制权威）：~30 签名只收「长且独特」——弱签名（BMP "BM"/ICO）会误伤文本一律不收交扩展名表；ftyp 按 brand 分流（heic/avif→Image、M4A→Audio、qt→quicktime、其余→Video）、RIFF 分流（WEBP/WAVE/AVI）、zip 族（PK）交扩展名细分、MPEG-TS = 0x47@0/188/376 三点（与 .ts=TypeScript 不冲突）、ELF/dex/class/SQLite→Binary
│   │   │   │       ├── ExtensionTable.kt · 扩展名全量表（判定层 2，魔数未中时的归类权威）：kindOf(文件名)→FileKind；媒体半表（图 20/视频 22/音频 19——⚠ .ts 归 Text〔TypeScript 优先，真 TS 流走三点魔数〕）+ 其余半表（pdf/office 14/archive 16/binary 27 含字体·模型权重）；未知后缀回落内容扫描不瞎猜
│   │   │   │       ├── ExtensionTableText.kt · 文本/代码半表（自 ExtensionTable.kt 拆出守 300 硬门）：~100 后缀全归 Text——文档数据/标记样式/代码/脚本/shell/diff·字幕·构建脚本；**svg 刻意归 Text**（XML 源码，模型读源码比被 vision 通道静默丢掉有用；svgz 是 gzip 归 Archive）
│   │   │   │       ├── FileClassifier.kt · 三源合判入口：classify(文件名, 头块)——①魔数赢（.txt 改名的 mp4 判 Video；zip 族扩展名细分 docx/apk，伪装文本后缀仍 Archive）②后缀归类 + **NUL 准入带**（后缀 Text 但头块含 NUL = 改名二进制，降 Binary）③未知/无后缀内容扫描（NUL + 控制字符率 ≤10%）；kindByExtension 纯表查零 IO（预算估算用）；readHead 8KB 读失败回空数组（嗅探失败绝不丢附件）
│   │   │   │       └── DocumentPromptText.kt · 附件归一化，文本按 256 KiB 帽内联，其余类型输出标签，视频另外保留 MIME；按路径、显示名、大小和 mtime 缓存
│   │   │   ├── tool/               · 工具「接口」（本地/MCP 统一抽象，纯 JVM）
│   │   │   │   ├── Tool.kt         · 单个工具：definition(ToolDefinition) + suspend invoke(JsonObject, ToolCallContext) → ToolResultContent
│   │   │   │   ├── ToolCatalog.kt · 工具目录接口（all/findByName/refreshMCP）+ **poolTools 池子**（#67 终版 + D2 + 2026-11-10 D7 退役：本地与插件工具 100% 入池——无入池开关，存在即可搜可调；MCP 按 enabled server id 过滤，refreshMCP 只收启用清单），distinctBy(name) 防撞名
│   │   │   │   ├── SessionPermissions.kt · 会话权限门面、存储和资源状态端口
│   │   │   │   ├── TurnIdentity.kt · 一轮生成的派发身份（sessionId/replyId/runSource/rootSessionId/goalRound）：执行体从 TurnRequest 构造、显式下传到每个工具调用；空串 sessionId = 无会话直调哨兵
│   │   │   │   ├── ToolCallContext.kt · 一次工具调用的完整身份（tool/name/args + 会话/锚/唤醒源/根会话/goal 轮/调用 id）：派发链从 TurnIdentity 构造，随 invoke 实参进工具体——身份是数据不是环境
│   │   │   │   ├── ToolDispatcher.kt · 工具调度：dispatch(name, args, identity, callId?) → 命中 invoke，未命中返回错误文本
│   │   │   │   ├── McpToolRegistry.kt · MCP 工具注册表接口：connectionStates StateFlow + check/listTools/cachedTools/cachedToolCounts（按服务器计数）/invalidate + McpConnectionState(Idle/Checking/Connected/Failed)
│   │   │   │   ├── AgentHook.kt · P3 四闸契约：AgentHook（onPreStep/onRequest/onToolPreExecute/onToolPostExecute，默认放行）+ 三个决策 sealed（PreStep/Request/ToolGate）+ AgentHookBus（同步链、先拒绝者赢、post 首个替换生效、EMPTY 默认全放行）
│   │   │   │   ├── AgentSessionContext.kt · 派发上下文（过渡期保留）：生成链已改走 TurnIdentity/ToolCallContext 显式实参，本元素只剩 CLI/直调/测试等非生成路径，生成入口不得再挂、工具体不得再读
│   │   │   │   ├── SubagentLiveBus.kt · 子代理实时总线（真会话化 2026-10-22；修一/修三同日扩容）：live 按 subagentId 分槽（parts 步边界快照 + reasoning/text 增量缓冲 + **reasoningStartedAt 段起点**〔计时行〕+ **runningTool 执行中工具行**〔pushRunningTool：起跑 running / 结果原位转完成；步边界由快照接管〕）+ runningIds 运行集（面板状态行；手动续聊不占派发并发）；单测 SubagentLiveBusTest 4 例
│   │   │   │   ├── BackgroundJobCenter.kt · 后台作业快照、日志读取和取消接口
│   │   │   │   ├── AgentEventBus.kt · 后台事件总线（T6 事件喂回，进程级 SharedFlow）：后台作业/子代理收尾投事件（T1.6 增 `source=BACKGROUND|SUBAGENT`，决定 kernel 的 RunSource），消费方 AgentEventWiring 合并后交内核；容量满静默丢（事件不是真相，面板/文件仍是）
│   │   │   │   ├── QuestionBus.kt · 模型提问总线（#72 M4 + M8 富选项）：QuestionOption（label + 可选 description）+ PendingQuestion（问题/options 富选项/多选/header 短标题）+ QuestionBus（pending StateFlow / ask 挂起等答 / answer 落答）+ QuestionBusImpl（内存挂卡表 + CompletableDeferred，finally 撤卡保取消传播）
│   │   │   │   └── ToolGroups.kt   · 本地工具组 id 常量（KNOWLEDGE_TOOL_ID="knowledge" + WORKENV_TOOL_ID="workenv" + IMAGE_TOOL_ID="image" + MEMORY_TOOL_ID="memory" + **SKILL_TOOL_ID="skill"〔skill/skill_list，#72 M6〕** + **MOBILE_TOOL_ID="mobile"〔mobile_* 十一件，无障碍通道，实现在 core:mobile〕** + **GOOGLE_TOOL_ID="google"〔谷歌四件 search/news/images/lens，#83，实现在 core:tools local/google〕** + AGENT_TOOL_ID="agent"〔子代理 agent_run + 控制面三件，D14〕+ TODO_TOOL_ID="todo" + SCHEDULE_TOOL_ID="schedule" + SESSION_TOOL_ID="session"〔#72 M3〕+ **JOB_TOOL_ID="job"〔后台作业 job_list，#72 M5-B〕** + **APP_CONFIG_TOOL_ID="appconfig"〔配置管理 22 件，2026-11-14 M2：AI 能力集 = UI 能力集，直调仓库写口〕**，ToolDefinition.group/Assistant.localTools 共用语义；放 domain 因 feature:tools / feature:memory 分区页不能依赖实现模块；workenv 八件套工具名全前缀 workenv_、记忆四件全前缀 memory_，防 bindingTools distinctBy(name) 吞撞名）
│   │   │   │   ├── ToolExposure.kt · #67 常量/纯函数面：SEARCH_TOOL_NAME/SEARCH_TOOL_ID + residentTools（本地与插件按勾选组常驻；**常驻例外表（D7）已于 2026-11-10 退役**）+ **residentToolsWithRevealed（激活制：常驻 ∪ 会话激活集，去重；MCP 也可激活）**
│   │   │   ├── task/               · 任务基建（非聊天任务：模型解析 + 定义 + 压缩引擎；纯 JVM，零 Room/Context）
│   │   │   │   ├── TaskModelResolver.kt · 任务级模型取值唯一入口（object）：compressModelId(assistant, globalDefault) = assistant.compressModelId.ifBlank { globalDefault }；chatWindowTokens(model) = **压缩分母**（★ 铁律：一切调用点走本入口，禁止直读 assistant.compressModelId / 就地映射 modelId→窗口）：模型存在且手填正数取用户值、未手填回落 `DEFAULT_CONTEXT_TOKENS` 262000、模型行不存在为 0（仅此时压缩不可用；手动自动都拦），不回落聊天模型；详见 design/docs/上下文压缩实现.md
│   │   │   │   ├── TaskDefinitions.kt · 任务内置常量一处收口：任务 id compress_history + 压缩提示词模板（[system]+[user: 历史文本]；⚠ 占位符只有 {{target_tokens}}/{{locale}} 与 {{user}}/{{char}}，不得含 {{history}} 字面量——它属 user 消息、不是模板）+ **FUSION_PROMPT_TEMPLATE**（多块融合模板，T3：六要素 + 去重合并 + 冲突以更晚为准 + 关键事实原样保留；占位符 target_tokens/locale 字面替换、不跑宏）+ SUMMARY_TARGET_TOKENS 出厂缺省（生效值经 CompressionPlanner 解析）+ 分块 256/下限 200/并发 4/超时 60s
│   │   │   │   ├── CompressionBudget.kt · 预算尺子（纯函数）：estimateTokens（CJK≈1 字/token、其余 4 字符/token）/estimateMessagesTokens（可计量文本 + 固定开销 + **附件计额**：2026-11-13 起 Document 不再零计——Text 型按 min(文件大小, 内联帽)/3 字节粗估、其余按占位符定值 32、未知后缀按文本方向估〔宁过额触发压缩不漏计撑爆〕）/historyTokens = 主尺子（锚点 promptTokens + 锚后增量 + 本轮输入）；★ 口径 = 发送窗口非完整链——按 ChainWindow.foldStartIndex 切窗口（完整链会把已折叠历史重复计入 ⇒ 滞回退化）；★ **锚点取 lastUsage（末轮），无则回落 usage**（2026-10-28 修：读 usage = 多轮工具循环累计 ⇒ 预算虚高数倍，与读末轮的上下文环对不上账）；⚠ promptTokens 含系统提示/世界书/角色卡固定开销 ⇒ 偏早触发；消费点 = 触发线比较与门禁 ④
│   │   │   │   ├── CompressionDecision.kt · 判定产物词汇表（只有枚举与数据类，判定算术不在此册）：Trigger（Auto/Manual，差别只在门禁）/ SkipReason 六值 / FoldPlan（折叠区 + 保留段 + 模型主键 + 生效摘要目标；applyTo 按 keepMessages.size 反推接缝并 require 接缝 id==foldedToId）/ Decision（sealed：Skip / Compress）
│   │   │   │   ├── CompressionPlanner.kt · 折叠规划器（口径 → design/功能/自动压缩/方案.md §3.3）：decide → Decision（见 CompressionDecision.kt）；顺序=契约：算边界→对齐→门禁③→④；rulerTokens(窗口,%) = 触发线/保留预算唯一算术入口；四门禁 = 未配压缩模型 / 未配分母 / 折叠区无真消息③ / 折了不值④；Manual 只豁免自动档开关与越线；三参口径 = 触发比例（×窗口）/ 保留比例（×**实际上下文**，2026-10-29 换分母）/ 压缩比（折叠区÷本值=摘要，clamp 2–100，默认 30）；effectiveRatio + targetTokensFor(ratio, folded) 为唯一解析点，decide 与 ToolLoopCompactor 同源；keepStartIndex 取**离预算最近的一侧**（可往少走，链尾那条无条件保留）；接缝不匹配抛 ⇒ 降级
│   │   │   │   ├── ContextCompressor.kt · 压缩引擎（编排 + 查表 + 模板）：FoldPlan → 查表取模型（不回落聊天模型）→ 分块并发 + awaitAll；**多块路径 = 各块摘要 → 一次融合调用收口成一段最终摘要（T3，替代生拼；单块零增量；融合失败 = 整体失败）**；单块执行 = TaskAgentRunner 单发退化形态（红线 2/3 住 runner）；每块目标 = chunkTargetTokens（与折叠目标同源）；Semaphore(4) + 60s 整体超时（块 + 融合同包）；renderHistory（工具 part 不进文本）+ CompressionOutcome
│   │   │   │   └── agent/           · 任务代理底座（唯一运行时；方案 → design/功能/任务代理/方案.md D1–D13）
│   │   │   │       ├── TaskAgentSpec.kt · 一次任务代理的声明：seed 种子消息（零宏零管线）+ wireModelId/provider（解析归消费者 D6）+ tools（空=单发）+ maxSteps（1=单发）+ onProgress（D13 进度回调）+ **toolIdentity（TurnIdentity 数据——runner 据此构造 ToolCallContext 随实参进工具）**；TaskAgentProgress 三字段（步/工具名/结果原文——文件名解析归消费者 D1）
│   │   │   │       ├── TaskAgentResult.kt · 产出账目：TaskAgentResult（text/usage★必捞多步求和/steps）+ TaskAgentOutcome（Success / StepsExhausted / Failed〔reason 原文，包装归消费者〕）——失败语义归消费者壳 D5
│   │   │   │       └── TaskAgentRunner.kt · 唯一运行时（D1 薄约束：只管怎么跑）：流式 collect 四事件（TextDelta/ToolCalls/Failed/Done★usage）+ 工具回环 + 步数闸 + 进度事件（**三态：步始/工具起跑〔2026-10-22 修三，invoke 前发——执行中即显行〕/工具结果**）+ **身份即数据：按 spec.toolIdentity 构造 ToolCallContext 随实参进工具**；**in-loop assistant 消息带本轮思考原文（reasoning，受 spec.provider.thinkingPassback 开关控制，2026-11-10）**；异常与取消**不吞**原样上抛；超时归编排层；单发（tools 空）忽略幻觉 ToolCalls
│   │   │   ├── automation/            · 自动化事件「端口」（2026-11-09 D1 新：feature:chat/app 壳的注入面，不引 core:automation）
│   │   │   │   └── AutomationEventPort.kt · emit(event, payload)——触发点只发事件不关心谁在听；实现 = core:automation AutomationEventBus
│   │   │   ├── consolidation/          · 记忆沉淀执行面「接口」（**2026-11-09 v2 瘦身：六触发口退役，判据归自动化任务触发器**——接口只剩 pendingTurns/consolidateSession/consolidateAssistant/consolidateGlobal/organize/sweepDerived/statusFlow；实现见 core:memory）+ AutomationRoundsCounter.kt（**v2 新窄口**：Rounds 评估数据源——编排器消费面，实现 = 调度器本体；判据不回记忆的立法件）
│   │   │   ├── automation/AfterRunImage.kt · 成功回复身份与自动生图提交端口。
│   │   │   ├── automation/BeforeRunKnowledge.kt · Agent 读取 Run 内检索结果的自动化端口。
│   │   │   │   └── MemoryDreamScheduler.kt · 记忆沉淀执行面接口（v2 瘦身：调度判据整体退役——什么时候跑归自动化任务上的触发器；只剩「跑一次沉淀」的执行体 + pendingTurns 数据源/run 历史/状态观测面 + 派生工件 TTL）；实现 = core:memory MemoryConsolidationSchedulerImpl——→ design/功能/记忆/方案.md D5 + M3方案.md
│   │   │   ├── debug/              · 运行时调试闸（包 com.mine.minechat.core.domain.debug；纯 Kotlin、零 Android 依赖）
│   │   │   │   └── HttpCaptureGate.kt · 「记录 HTTP 响应体」**同步快照**（@Volatile 布尔 + set）：app 启动订阅 preferenceSettings 写入，OkHttp 拦截器同步读（拦截器跑在同步栈上，读不了 suspend/Flow 设置；默认关 = 零采集）
│   │   │   ├── ChatSelection.kt    · 「当前选中」三指针态：selectAssistant 存旧取新（寄存表不落盘）；三写点收敛私有 setSession；restoreXxx 仅 BootstrapService 纯内存回灌；构造期快照预填 ⇒ 首帧即目标会话；selectSessionInAssistant = 深链唯一原子写入口；restoreAssistant 让位三态判据（2026-10-15 根治首启空助手卡死：空指针必灌/预填猜测可纠偏/用户确定意图不覆盖——selectionTouched 一刀切旧判据会把首启兜底也挡掉）；⚠ 去重基准与落盘队列住 SelectionWriter；单笔异常不终结循环不崩溃
│   │   │   ├── SelectionWriter.kt  · 选中落盘写者（internal，2026-10-15 自 ChatSelection 拆出——原文件撞 300 行硬门按铁律拆）：Channel 单消费者串行 + 同步 enqueue ⇒ 入队序即落盘序；同值去重基准 = persisted* 最近写盘成功值（StateFlow/镜像不可用，理由在 KDoc）；切助手候选会话归属校验在消费者内做（与其它写同序），失效回调主类撤表+精确撤销
│   │   │   ├── chat/               · 会话历史读取窗口（包 com.mine.minechat.core.domain.chat；锚 id 原语，压缩与分页共用）
│   │   │   │   ├── ChainPager.kt  · 消息时间线页界策略（object 纯函数；切片原语见 ChainWindow）：PAGE_SIZE=50 与 PAGE_CHAR_BUDGET=100k 先到者；单条超预算 ⇒ 独占一页（永不劈消息）；tailAnchor（整链一页装得下 ⇒ null = 全量驻留）/olderAnchor/startOf/normalizedAnchor（⚠ 陈锚归一化后必须回存）；⚠ 不做驱逐（链尾驱逐会静默改展示深度/{{lastMessage}} 宏/钉底语义）；详见 design/功能/消息分页/方案.md
│   │   │   │   └── ChainWindow.kt  · 选中链「锚 id 读窗口」唯一权威（object 纯函数）：foldStartIndex（最近摘要行下标；无摘要 = 0 = 全量；⚠ 取最新而非最早——压缩可嵌套）/window（越界 → 空表不夹取）/readFrom（含锚向后取；★ 锚不在链中返回空、绝不回落链头）/promptWindow（foldStartIndex 起的子表；无摘要 = 同实例零拷贝；ChatPromptAssembler 消费）；锚 id 而非 OFFSET——插删行会偏移错位；prompt 拼装与分页共用此界
│   │   │   ├── session/             · 任意会话生成与结算（包 com.mine.minechat.core.domain.session；子代理 = 隐藏普通会话）
│   │   │   │   ├── SessionTurnService.kt · 按会话 id 启动/取消一轮的抽象：SessionTurnRequest（input parts、可选 modelId、首响/轮间/delta/终局回调）+ SessionTurnResult（messageId/parts/usage/COMPLETED·ABORTED·FAILED/error；text 只取 Text 块）
│   │   │   │   ├── SessionQuery.kt · 会话检索口（#72 M3）：searchMessages（消息全文跨会话）+ searchEvents（本会话事件日志）+ SessionQueryHit（会话/标题/角色/分片类型/片段）+ 纯函数 escapeLikePattern（LIKE 通配转义配 ESCAPE）/ buildSnippet（命中窗口片段）
│   │   │   │   ├── SessionRuntime.kt · 工具执行时的会话事实（resolveSessionRuntime）：sessionId 显式入参（调用方传 ToolCallContext.sessionId），空/缺回退 ChatSelection.selectedSessionId；按 session.assistantId 取助手，config 缺快照才 SessionConfig.of(assistant)；供 KnowledgeTool / WorkEnvToolContext / ImageGenTool 统一读会话配置，不读全局选中
│   │   │   │   ├── SubagentSettlement.kt · 子代理终局 → 直接父级 AgentEvent（source=SUBAGENT）：完成/停止/失败都投；完成与停止带报告帧，空停止/空完成转 FAILED；只带最终正文，思考与工具过程不跨层
│   │   │   │   ├── ConversationMemoryOwner.kt · 沿父子关系解析共享记忆归属，识别全局沉淀。
│   │   │   │   ├── SessionTaskResolver.kt · 会话任务解析口（#81 服务化 T9.1）：resolve(sessionId, assistantId?) → SessionResolution（Resolved{session, assistant} / Failed{SESSION_MISSING·ASSISTANT_MISSING}）；显式 assistantId 优先、缺省回退会话归属；模型链/生效配置/历史刻意不在本口（各消费方哨兵语义各异，管道合一时收口）；实现 = core:agent/orchestrate/SessionTaskResolverImpl
│   │   │   │   ├── ContextBudget.kt · 上下文压缩决策口（#81 服务化 T9.2）：fold(assistant, sessionId, chain, trigger, pendingInput) → BudgetOutcome（Compressed{chain, foldedCount} / Skipped{reason?—null=静默} / Failed{reason?}）；绝不抛（取消除外），Skip/失败 ⇒ 原链照发；门禁全在 CompressionPlanner.decide；实现 = core:agent/orchestrate/ContextBudgetImpl
│   │   │   │   ├── TurnPresenter.kt · 轮次表现层端口（#81 服务化 T9.3）：core 管道对 UI 的唯一缝——register（在飞气泡登记）/ persistReply / persistRegenerate（落库+表现层扇出）/ remove（幂等摘除）；实现 = feature:chat ChatTimelineWriter；流式内容不经本口（走 kernel.events）
│   │   │   │   └── SessionLog.kt · 事件日志读写口（SessionLogSink 写「绝不抛/非阻塞/允许丢」+ SessionLogSource 读 + NoopSessionLogSink；M0 = design/功能/Agent运行时/方案.md）
│   │   │   ├── toolloop/            · 工具循环预算（包 com.mine.minechat.core.domain.toolloop；自 feature:chat 下沉，消费 task 压缩引擎 + 仓库设置接口 → design/功能/工具循环预算/方案.md）
│   │   │   │   ├── ToolLoopBudget.kt · 轮间预算纯函数（object）：估算器（增量优先 = 上轮真实 prompt+completion + 新增结果折算；chars/3 兜底）+ 触发线（窗口×0.8）+ **纯 token 量纲（2026-10-28：KEEP_PAIRS=3 / TAIL_MESSAGES=8 两条「按条数」闸已退役）——RETAIN_RATIO=0.16（尾部逐字保留 = 窗口 16%，对齐 DSH compaction-basic）+ KEEP_LAST_TOOL_RESULT=1（协议安全底线，非内容预算）+ retainTokens / messageTokens** + 上下文超限错误关键词判别（三家文案并集）；动作编排在 feature:chat ChatGenerationRunner
│   │   │   │   └── ToolLoopCompactor.kt · 轮间瘦身（宿主 runner lazy 内联装配 ContextCompressor 超时 120s）：shrinkIfNeeded 两段式编排（清旧 → 仍越线 → 前缀摘要压缩，失败降级只清不压绝不阻塞生成）+ **清旧改为按 token 预算逐级放开**（2026-10-28：先留最后一条结果，仍越线就再放掉一条，清到线下或无可清；守 MAX_CLEAR_ROUNDS=8 防病态链死循环）+ recoverFromOverflow（溢出恢复不判线直接清+压，需 windowTokens）+ 纯函数组 clearOldToolResults（只换 tool 结果文本为占位符，配对/nativeBlocks 一概不碰）/ splitForCompact（internal，**自链尾按 token 累加选边界**〔原按条数〕+ 保尾整对不切 + system 永不动）/ assembleCompacted；摘要模型 = 会话 config 快照（runner 显式传入）优先，否则聊天模型，**摘要目标经 CompressionPlanner.targetTokensFor(折叠区÷压缩比) 与会话级同源**（原自写 `?: 800` 缺省值已铲除）；in-loop 纯内存不动 DB；探针线经 MineLog（随迁移自直连 android.Log 换芯）
│   │   │   ├── assistant/          · 助手生命周期用例（包 com.mine.minechat.core.domain.assistant；自 feature:assistant VM 下沉的可测级联）
│   │   │   │   ├── AssistantCardImport.kt · 导卡建助手级联：AssistantCardMapper.fromCard 落助手（七字段 + 本机壳 id/modelId，2026-11-11 卡字段裁剪）→ 内嵌书非空才建私有书（enabled=true）→ 内嵌正则逐条私有化；书/脚本 id 一律本机重生成（卡内 id 是 ST 本地 uuid，跨卡撞主键）；返回新助手 id 供跳转
│   │   │   │   └── AssistantDeletion.kt · 删助手级联（M2-5；2026-11-03 会话级附属补齐）：回落目标删除前 assistantsNow 直查库真值（防 Flow 异步重发射竞态选回已删 id）→ **会话 id 删除前收集（sessionIdsOfAssistant）→ delete（仓库层 FK 级联删会话）** → 角色记忆域文件清理 → **逐会话补删独立存储附属（跨桶/文件无外键可级联）：memory 三件（文件+进度 / 沉淀历史）+ schedule + todo，各 runCatching 失败仅日志不阻断** → 删的是当前选中则完整切换到回落目标（指针不悬空；无回落留待冷启兜底）；明确不清 GLOBAL 域 progress（孤儿行 = 永不再命中的标记，无害；要清需全量读消息）与 feature:chat 换肤快照（视图临时缓存，core:domain 够不着）；**2026-11-14 G2：+双内核钩子（宿主注入，core:domain 不依赖 core:kernel）——onBeforeCascade（级联前取消在飞+join，防迟到落库炸父锚）+ onAfterCascade（级联后 forget 清内核状态与 inbox/goal 落盘文件），顺序镜像 feature:chat SessionDeletion；不注入 = 旧语义（测试/裸装配）**
│   │   │   ├── greeting/           · 开场白播种域规则（包 com.mine.minechat.core.domain.greeting；懒播种两段式的域半段：自 feature:chat ChatGreetingSeeder 下沉的规则裁决，编排/投影/预热留 feature 侧）
│   │   │   │   ├── GreetingPreview.kt · 预览态值对象（不可变）：版本文本（首位 = 主开场白，其余 = 备用）+ 当前预览位；swiped 边界钳制 / edited 只改当前位，均返回新实例；空实例 = 无待发开场白（投影清气泡与落库拒播的统一判据）
│   │   │   │   └── GreetingSeeder.kt · 播种域用例（settingsRepo + messageRepo）：resolveGreetings 候选裁决（主开场白空 → 整组不播，备用非空也不播；档案只在候选非空后取）+ 逐条独立宏解析（Default 纯 CPU，条内 setvar 不跨条污染；{{user}}/{{persona}} ← 档案，映射唯一出处 = AssistantCardMapper.macroContextOf）；persistPending 守卫先行（hasAnyMessage 旧会话拒播，先于错配重解析省一次解析）→ 错配按目标助手现场重解析 → seedGreeting 落库返回选中版本行 id（= 用户消息 parentId；selectedIndex 落库前钳界）
│   │   │   ├── voice/              · 语音合成编排（包 com.mine.minechat.core.domain.voice；**业务规则层**——切几段/在哪切/要不要复用/失败怎么算，传输细节归 core:network）
│   │   │   │   ├── SpeechService.kt · 按协议分段并顺序合成，整段交出文件路径，流式连续交出 PCM。
│   │   │   │   ├── SpeechModels.kt · 数据模型：SpeechSegment（段序号+原文+音频字节；带 ByteArray 故手写 equals/hashCode，否则单测「内容相同应相等」假红）+ SpeechResult（段列表+总字符数，concatBytes 合并）+ SpeechProgress sealed（Segmented 已切好 N 段 / SegmentReady 第 i 段完成）
│   │   │   │   ├── TextSegmenter.kt · 长文分段器（internal，纯函数）：四级退让 = 段落边界 `\n\n` → 句末标点（中英）→ 次级停顿（逗号等）→ 硬切；切点均**保留分隔符在段尾**（切掉会让朗读少了收尾语气）。三条不变量：每段 ≤ maxChars / 拼接后与原文完全一致 / 切点恒推进。**硬切避开代理对**——判据必须是**高**代理（窗口是 substring(0,maxChars)，切点落在代理对中间时留在窗口里的是高位），判低代理方向写反 ⇒ emoji 被劈两半、两段各得孤立代理符、渲染 U+FFFD、读出乱码音且**不报错**（本次实测抓到的真 bug）
│   │   │   │   ├── SpeechCacheKey.kt · 按文本、配置身份、端点、模型、音色、风格与格式计算缓存键，不纳入 API Key。
│   │   │   │   ├── SpeechSoundCache.kt · 朗读缓存端口，支持完整文件及可逐块读写的 PCM。
│   │   │   │   └── VoiceProfileAsProvider.kt · VoiceProfile 到临时 Provider 的投影；传输协议由调用方显式传入。
│   │   │   └── prompt/             · 提示词组装（ST 兼容语义；包 com.mine.minechat.core.domain.prompt）
│   │   │       ├── pipeline/       · ST 组装管线（对照 st_pipeline/assembler.py build() 十三步逐语义复刻，golden 单测 9 用例全链对 Python 逐字节验收；详见 design/功能/ST组装管线/方案.md）
│   │   │       │   ├── PresetKnowledgeMacro.kt · 预设显式宏站位与文档片段字面量展开。
│   │   │       │   ├── ChatPromptAssembler.kt · ST 组装聊天接线面（依赖纯 domain：仓库接口+管线+core:model；Koin 装配住 feature:chat ChatModule）：**#47 快照制·生成零引用·单组装路线**——`assemble(assistant, sessionConfig, …)` 路线与载荷只读会话 config（建行即定型），**thinkingPassback 参数（2026-11-10 提供商级思考回传开关，默认开）透传给 historyOf**；经 `PromptRouteResolver.effectiveConfig`（config 缺 = 新聊天/坏 JSON 哨兵 ⇒ 助手当前值回退一次）；载荷经 `resolvePreset` 两层（快照绑定 → 内置 `builtin_default`，悬空下沉、内置缺失=工程事故可读报错）；世界书/正则的开关与引用同读快照 cfg；**systemPromptOverride 按轮参数（2026-11-11 流程节点 prompt 通道：非空 = 首条 system 消息；常驻系统提示由预设承载，卡 system_prompt 字段已退役）**；禁止直读 presetId 判路线；{{user}}/{{persona}} ← 用户档案 + applyEditReceipt 编辑落库宏烘焙（正则不落库）；历史段走 ChainWindow.promptWindow；**suspend 侧双预取：memoryPools（记忆六宏）+ skillCatalog（{{skill}} 目录，#72 M6 L1——SkillCatalogBuilder 只承载描述）**
│   │   │       │   ├── PromptBuilder.kt · 主编排 build() 十三步：卡校验→字段覆盖→宏上下文→CF 过宏→聊天历史（预喂 feedChat，正则宏钩子需见聊天状态宏）→世界书子链→预设展开→扩展提示词→聊天消息正则（ST 路由，macroEval ≡ ST engine.js:444）→最终宏→丢空→squash→采样+未替换宏（偏差见 KDoc）；SLOT 面 = 世界书两键（唯一盒子；main/jailbreak 覆盖槽与条目宏站位均已退役 2026-11-11——系统提示由预设条目承载，步骤 7.5 systemPromptOverride 非空时首条 system 注入）；buildSimple() = 简单路线薄委派（⚠ 与 build() 的 preset=null 裸卡回退是两条不同路）；详见 design/功能/ST组装管线/方案.md
│   │   │       │   ├── PromptRouteResolver.kt · 提示词模式路由唯一解析入口（object 纯逻辑，查库 IO 经 lambda 注入；#47 快照制）：effectiveConfig（生效配置 = 会话快照原样返回 **assertSame 零引用**；null = 新聊天/坏 JSON 哨兵 ⇒ `SessionConfig.of(助手当前值)` 定型回退一次）+ resolvePreset（PRESET 载荷两层：快照绑定 → 内置默认预设，悬空下沉、内置缺失=工程事故空注入 null；Payload{preset, source: CONFIG/BUILTIN}）+ modeOf（生效模式直取）；★ 与 TaskModelResolver 同款铁律——生效配置与载荷判定只准经它，禁止调用点直读 presetId 判路线
│   │   │       │   ├── PromptBuildSteps.kt · 管线低级步骤（build 与简单路线共用同一份实现，防宏接线漂移）：ROLE_* 角色常量 / HistLine（+reasoning/thinkingSignatures 思考回传载荷透传，2026-11-10）/ macroContextOf（宏上下文，含 memoryPools + skillCatalog 透传）/ cfOf（卡字段过宏）/ buildHist + wrap（聊天历史构造：nz → from_card 回落开场白 → strip 非空 → historyWrap；思考行不因正文空被丢）
│   │   │       │   ├── ../memory/ · 记忆注入池（MineChat 原生扩展，`{{memory_*}}`/`{{profile_*}}` 六宏取值源）
│   │   │       │   │       ├── MemoryPools.kt · 六池数据类（session/assistant/global + profileSession/Assistant/Global，全缺省空串 + EMPTY）；语义 = 该级「常驻开关开启」文件按 sortOrder 拼好的正文
│   │   │       │   │       └── MemoryPoolBuilder.kt · 池装配（suspend，只依赖 MemoryRepository 接口）：六级各取「pinned 文件按 sortOrder 升序」→ **只放 body、不加标题/分隔标签**、多文件 `\n\n` 分隔、空正文跳过；住 domain 避免反向依赖；由 ChatPromptAssembler.assemble 调用
│   │   │       │   └── ../skill/ · 技能目录池（MineChat 原生扩展，`{{skill}}` 宏取值源，#72 M6 L1）
│   │   │       │       └── SkillCatalogBuilder.kt · 目录装配（suspend，只依赖 SkillRepository 接口）：技能「· 名字：描述」行按仓库扫描序拼接——**只承载分流描述不承载正文** + **只收 SKILL.md 在场的可加载技能（缺它进编目只会误导模型命中后调 skill 失败）**；空目录 = 空串（宏已注册不泄漏语法）；由 ChatPromptAssembler.assemble 调用
│   │   │       │   ├── PipelineModels.kt · 数据契约：nz 换行归一 + CF_KEYS（六键；system_prompt/post_history_instructions/creator_notes 已随卡字段退役 2026-11-11）+ PipelineCard（ST 键名 field/withField 访问，六字段）/ **HistorySegment（原生 wire 段：assistant 带 toolCalls / tool 带 toolCallId+toolName，2026-10-28 结构化历史骨架；+reasoning 段前思考原文，2026-11-10）** / PipelineHistoryMessage〔content=正文，segments=原生结构载荷，空=旧单条形态；+reasoning/thinkingSignatures 思考回传载荷（与 segments 同待遇：管线只透传不改写）〕 / PipelineMessage〔同上 + segments 非空即「原生行」：正则/宏/squash 一律跳过；reasoning/thinkingSignatures 同透传〕 / SamplingParams / PipelineConfig（cfg 六段合一，默认=配置.py 实配；手动采样三件套除外——默认 null=未设不进请求体，无兜底）/ PipelineResult
│   │   │       │   ├── PipelineWorldInfo.kt · 世界书子链（assembler 步骤 4 整段）：合并→位置覆盖→开关过滤→内容过宏→WORLD_INFO 正则（macroEval={eng.apply} 钩子 ≡ ST engine.js:444/:460）→递归激活→8 位分桶→BEFORE/AFTER 拼接→@深度分组→OUTLET 写宏引擎输出口
│   │   │       │   ├── PipelineRegexRouting.kt · 正则派发路由（ST 语义对拍）：按消息类型路由（USER_INPUT/AI_OUTPUT 只跑对应聊天位、WORLD_INFO 走世界书通道；系统块等零聊天正则）+ 深度窗口（latest = 1 闭区间）+ 短暂性四象限（纯显示皮跳过）+ disabled/placement 等过滤 + 显示镜像 displayApplies/displayVisible（⚠ 显示深度 latest = 0 别与提示词混）+ inDepthWindow（-1 = 不限深）
│   │   │       │   ├── ClaudeSearchHistory.kt · Claude 搜索历史与客户端工具结果配对
│   │   │       │   └── ChatInputMapper.kt · 聊天层输入输出转换（ChatViewModel 接线面）：historyOf〔**thinkingPassback 唯一入口守卫（2026-11-10，默认开）**：开 = assistant 行思考原文（reasoningOf）+ Claude 签名（thinkingSignaturesOf）随行透传，关 = 载荷一律不进请求（工具配对照常只剥思考）；文本 + **segmentsOf：带 Tool part 的消息产出原生 wire 段**（tool_use → 配对 tool_result，2026-10-28；段内思考载荷搭段 drain 同开关；**A2ui part → assistant 段载 raw 原文**——模型看得见自己吐过的卡）〕/userInputOf（文本+图片拆分）/toPromptMessages〔空 segments = 单条 role+content（+reasoning + claudeSignatureBlocks 纯文本轮签名块）；非空 = **按段展开**成多条 PromptMessage（assistant 带 toolCalls+reasoning、tool 带 toolCallId/toolName）〕/claudeSignatureBlocks（纯文本轮与工具段共用 thinking 签名块形态）/documentAsPrompt **改走归一化漏斗 DocumentPromptText**（2026-11-13：Text 内联 256KB 帽、视频/音频/压缩包等二进制降一行占位符——旧 readDocumentText 对任何文件全量 readText，50MB 视频进 5000 万乱码字符且每轮历史重读；historyOf/userInputOf/previewOf 三读点全走这一漏斗）；textOf 收 ChatMessagePart.Summary（摘要必须进 prompt）+ **A2ui.raw（2026-11-12 A2UI 迁入：跨轮历史原样回喂）**
│   │   │       ├── macro/          · ST 宏引擎（门面已换芯委托 engine/ 新引擎 = ST Macros 2.0 纯 Kotlin 移植；旧四件 = 死代码候命，生产引用归零，按用户裁决原样保留不删不动，删除待明令；详见 design/功能/新宏引擎接入/方案.md）
│   │   │       │   ├── TavernMacroResolver.kt · 宏门面：apply = buildEnv + 新引擎单次 evaluate（legacy 系钩子由引擎 POST/PRE 统一接管）/feedChat/findUnresolved/outlets + varLocal/varGlobal 变量仓库跨 apply 持久（同一组装流程共享同一实例）；{{input}} + 记忆六宏 + **{{skill}}（#72 M6 L1）**经 dynamicMacros 覆盖注入 + nowProvider/random 可注入
│   │   │       │   ├── MacroContext.kt · 宏上下文：基础键（charPrompt/charInstruction/creatorNotes/charVersion 已随卡字段退役 2026-11-11）+ 扩展字段全带默认值（charDepthPrompt/firstMessage/maxContext/maxResponse/chatId/instruct(MacroEnvInstruct)/lastGenerationType 等；maxPrompt = maxContext − maxResponse）+ **memoryPools（MemoryPools，记忆六宏取值源，缺省 EMPTY）** + MacroChatMessage 历史条目（role/content + sendDate/swipes/swipeId 带默认值）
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
│   │   │       │       ├── MacroEnv.kt · 运行环境（ST MacroEnv/MacroEnvBuilder 移植）：DynamicMacroValue sealed 三形态（直接值/Handler/Options）+ Names/Character 环境（charPrompt/charInstruction/creatorNotes/version 载体已随卡字段退役 2026-11-11；preferCharacterPrompt 同删）+ MacroEnv（variables/functions/state）+ MacroEnvRawContext + 阶段4 扩展字段 + MacroEnvBuilder（dynamicMacros 键小写化、原味一次性闭包）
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
│   │   │       │           ├── MacroSystem.kt · 内建宏总装配（ST macro-system.js initRegisterMacros 移植）：registerBuiltinMacros(registry, random)，注册顺序 core→env→state→chat→time→variable→instruct 与 ST 逐一对应 + MineChat 扩展（memory 六宏 → **skill 目录宏，#72 M6 L1** → **tool 门禁宏，2026-11-14**）；全局单例注册 → 实例注入（测试隔离 + 门面装配）；random 注入 roll/random 随机源（{{pick}} 自有种子链不消费此参数）
│   │   │       │           ├── CoreMacros.kt · 核心内置宏（registerCoreMacros 移植）：space/newline 重复 count 次（jsRepeat 复刻 RangeError）；trim = 有作用域取内容否则取标记；input/banned 桩 ''；maxPrompt = maxContext − maxResponse；reverse 码点反转；roll = DiceRoll；random 每次重掷；pick 四元哈希种子链；outlet 查表空 → ''
│   │   │       │           ├── IfElseMacros.kt · {{if}}/{{else}}（core-macros.js 移植）：handler 七步原序——! 取反 → resolve(condition)（未选中分支嵌套宏永不求值）→ 变量形态/零参宏名二次解析 → falsy = '' ∪ off/false/0（取反翻转）→ splitOnTopLevelElse 只解析选中支 → 无 # trimContent；else 切分 = 深度 0 首个 {{else}} 再解析
│   │   │       │           ├── EnvMacros.kt · 环境/名称/角色卡宏（env-macros.js 移植，字段缺省 ''）：名称系五宏 = env.names；卡字段宏 charDescription/mesExamples（parseMesExamples 逐字节对拍）/charFirstMessage（index 选主/备用问候）等 = env.character（{{charPrompt}}/{{charInstruction}}/{{charCreatorNotes}}/{{charVersion}} 四宏已随卡字段退役 2026-11-11，不再注册）；model/original（one-shot 闭包）/isMobile 恒 'true'
│   │   │       │           ├── StateMacros.kt · 运行态宏（state-macros.js 移植）：lastGenerationType = env.lastGenerationType 注入（缺省 ''，门面接线生成事件）/ hasExtension 恒 'false'（MineChat 无 ST 扩展机制，桩；参数 extensionName 照实声明）
│   │   │       │           ├── ChatMacros.kt · 聊天记录宏（chat-macros.js 移植；数据源 = MacroEnv.messages 注入——门面接线消息树）：lastMessage 系四宏共用 getLastMessageId 倒序扫描（swipes 越界跳过）+ chat[mid]?.mes ?? ''；firstIncluded 系 = 桩 ''；swipe 系三宏 + allChatRange（'0-N'，空聊天→''）
│   │   │       │           ├── TimeMacros.kt · 时间宏（time-macros.js 移植；now 注入接真实时钟；老式语法由引擎 PRE 改写）：time（偏移默认 → LT；UTC 正则大小写敏感）/date/weekday/isotime/isodate/datetimeformat 等（moment token 逐字节含 Do）/idleDuration（倒扫末条用户消息 → humanize/'刚刚'）/timeDiff（带符号毫秒差非绝对值；非法 → 'Invalid date'）
│   │   │       │           ├── VariableMacros.kt · 变量宏（variable-macros.js 移植）：局部七宏 setvar/addvar/getvar 等 + 全局七宏（global 前缀，别名逐字对照）；仓库 = MacroEnv.variables.local/global 注入；数值语义（缺失→''、数值串→Double 等）收敛于 MacroVariableStore；⚠ deletevar 系 = del + '' 无 warning（源码为准）
│   │   │       │           └── InstructMacros.kt · Instruct/系统提示词宏（instruct-macros.js 移植）：registerSimple 壳逐字节；instruct 十五宏（instructEnabled 门控）+ defaultSystemPrompt + systemPrompt（prefer_character_prompt 分支已随卡字段退役 2026-11-11，sysprompt 开启时取设置内容）+ exampleSeparator/chatStart 恒启用；注册顺序照 ST
│   │   │       │           ├── MemoryMacros.kt · **记忆注入六宏**（MineChat 原生扩展，ST 无对应物；三级 × 两栏）：memory_session/assistant/global（综合记忆池）+ profile_session/assistant/global（用户画像池），snake_case 主名 + camelCase 可见别名；handler 读 env.dynamicMacros（与 {{input}} 同款机制，管线在 suspend 侧查库预取），未注入时兜底空串 ⇒ 不泄漏宏语法原文；stringValue() 动态宏取值助手 internal 共用
│   │   │       │           └── SkillMacros.kt · **技能目录宏 {{skill}}**（MineChat 原生扩展，#72 M6 L1）：全部技能的「· 名字：描述」目录行按序入池——**只承载分流描述不承载正文**（正文命中后 skill 工具按需加载）；handler 读 env.dynamicMacros["skill"] 兜底空串；**不摆位不注入 = 零隐式注入**（用户在预设里摆 {{skill}} 宏才生效，同记忆六宏纪律）
│   │   │       │           └── ToolGateMacros.kt · **工具门禁宏 {{hasTool::名}}**（MineChat 原生扩展，2026-11-14）：与 ZCode `session_guidance` 的**查证式声明**对齐——值只出 `"true"`/`""`（布尔），**不承载任何工具名清单/schema/审批档位**（文本与摆位仍归预设，Agent形态 D7）；取值源 = `MacroEnv.toolNames`（当步真实工具表 = 常驻 ∪ search_tools 已揭示，由 ChatGenerationRunner 每步现取后经 PipelineConfig 下传），故**揭示那一刻门禁自动开闸**、组被关则整段塌空；注册名大小写不敏感（trim + lowercase，同注册表查找律）；空参数 / 未接线（空集）= 恒假，宁可不声明也不宣称一个没有的工具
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
│   │   │       ├── preset/         · ST 预设引擎（对照 st_pipeline/assembler.py 展开段逐语义复刻；验收 = preset_golden.json 9 用例〔卡字段条目与 wi_format 两面已按 B 方案手工修订，勿用生成器重刷〕，见 PresetGoldenTest）
│   │   │       │   ├── PresetExpander.kt · prompt_order 展开循环：未启用/槽位空/空内容/OK 中文轨迹 + chatHistory 深度注入（clamp 公式、role 2→assistant 1→user、WIDepth·d{depth} 槽标）+ marker∧槽位在表才取槽位（jailbreak 缺键回落预设自带词）；ChatHistoryLine/PresetMsg 携带 reasoning/thinkingSignatures 思考回传载荷原样过展开器（2026-11-10，同 segments 待遇不读写）
│   │   │       │   ├── StPresetMapper.kt · ST 预设 JSON→TavernPreset：repo 字典重复键后者覆盖 / 组选择 character_id==groupId(100001) 否则首组 / 顺序项缺 enabled=停用 / repo-miss 丢弃但 entryIndex 保位（文档化偏差）/ 未挂载块 mounted=false 追加 / 根键采样 12+squash→PresetModelParams（格式模板/实用提示词 12 键与 seed/stop/n/maxContext/names_behavior 等裁剪键不解析即弃）/ 卡字段与指令类 marker 条目导入即转普通内容条目（CONTENT_MARKER_IDS 转换面与宏默认解耦 2026-11-11：卡字段宏站位条目默认 = 对应宏、main/jailbreak 无宏默认转空内容普通条目保自有内容；非空自有内容一律保留）
│   │   │       │   ├── MemoryPresets.kt · **记忆沉淀内置预设工厂（2026-11-09 派发统一：提示词归用户——沉淀纪律住可编辑预设，代码零硬编码指令集）**：createConversation() 会话路双桶纪律 / createGlobal() 全局路 [stated]+综合两栏纪律；形状与 DefaultPresetFactory 同构 12 条目（启用面 = main + 世界书两槽 + chatHistory——fork 进来的对话与任务消息走 chatHistory 槽）；BootstrapService 幂等播种 builtin_memory / builtin_memory_global
│   │   │       │   ├── DefaultPresetFactory.kt · 预设工厂双形态（#73：create() = 用户模板全量〔仅 enhanceDefinitions + genUi 默认关；结构性槽 3 + 卡字段五项宏站位——**main/jailbreak 宏站位已退役 2026-11-11：默认空，系统提示由用户在预设里自己写**〕〕）——现为 `BootstrapService.seedBuiltinPreset` 的播种数据源（createMinimal() 换 id=BUILTIN_PRESET_ID 入库）+ `CARD_FIELD_MACRO` 宏站位映射单一权威源（mapper 导入换算 / 播种形状自愈同源）+ `CONTENT_MARKER_IDS` marker 转换面 + `STRUCTURAL_MARKERS` 结构槽清单 + **genUiEntry(index)（2026-11-12 A2UI 迁入：gen-ui 条目独立构造，供存量默认预设缺条目追加自愈；DEFAULT_ORDER 12→13 位，genUi 殿后）**
│   │   │       │   ├── GenUiInstructions.kt · **Gen-UI（A2UI）内置条目内容（2026-11-12 迁入，方案档案 D5）**：Direct JSON 格式规范（<a2ui-json> 信封数组 / createSurface→updateComponents→updateDataModel 顺序 / 平铺邻接表组件树 / {"path"} 绑定）+ Basic Catalog 18 组件签名 + 流式友好规则（信封逐个闭合、一卡一块一面）+ **action 回传格式规则（M2：`[a2ui-action] {"name":…,"context":…}` 机器生成用户消息——教模型当作用户答案接着办）+ 跨块编排提示 + **组件签名按官方 schema 全量重写（M2.4：ChoicePicker options=[{label,value}] 两键必填/value 恒数组、Button variant/action 必填、Tabs tabs=[{title,child}]、形状严格错形渲染错误占位）+ 示卡加 ChoicePicker 实物教学；M2.2 的卡帽/List 约束已随 M2.3 撤帽一并退役** + 对拍示例卡；默认关（开了才教模型吐卡，关 = 零成本——模型不吐标签，分裂器纯透传）
│   │   │       │   ├── DevPresets.kt · 开发预设工厂（2026-11-07，提炼自 ZCode harness 的默认提示词注入；2026-11-08 增插件开发预设；**2026-11-14 DSH 预设整体删除**）：createZcode() = 主提示词〔交互式身份+安全边界声明+Harness 块（GFM 输出/拒绝语义/引用格式）〕+ 行为纪律〔代码风格贴合+行动谨慎〕+ **工具纪律〔2026-11-14 每条能力指引过 `{{if::{{hasTool::名}}::…}}` 门禁——工具不在本步工具表就不说这一句（与 ZCode session_guidance 查证式声明对齐；措辞仍归预设，门禁只给真值）〕**+ 上下文管理〔摘要接续+够信息就行动〕；**createPluginDev() = 插件开发预设（2026-11-09 收窄：与 PluginManifestParser/PluginTool 逐条对齐的纯工具源格式规范）：主提示词〔产出完整可安装插件而非讲方法〕+ 插件格式〔manifest 字段约束+完整示例，tools only 无 UI 无钩子〕+ main.js 契约〔同名函数/返回字符串/mc_http_get/post 桥/沙箱限制〕+ 交付流程〔workenv /workspace/<插件id>/ 写目录→用户「从工作环境安装」过授权门，禁直写 plugins 目录，重装 = 升级〕**；共用：世界书两槽+聊天历史盒子、{{persona}}/{{description}} 宏站位；文本英文原文、条目名中文、systemPrompt 全真（结构固定，改内容 = 就地编辑）
│   │   │       │   └── StPresetExporter.kt · TavernPreset→ST preset JSON 导出：根键 name + 采样包展开（专用 Json explicitNulls=false、null 不落键；格式模板/实用提示词 12 键已裁 B 方案不回写）+ prompts 全条目按 entryIndex 升序（可空槽位仅非 null 才写；身份面只写 identifier——ST 源码里不存在 prompts[].id 键）+ prompt_order 单组 character_id=100001 只含挂载项 + builtInRegex 非空才写 extensions.regex_scripts；与 StPresetMapper 对称（往返面 = 条目 + 采样 + squash）
│   │   │       └── card/           · SillyTavern 角色卡解析（容器层忠实 loader.py + 内嵌资产导入；CharX/BYAF/YAML 不在客户端范围）
│   │   │           ├── AssistantCardMapper.kt · Assistant↔卡字段唯一映射点（五处手抄收口）：fromCard/overlay（导卡建助手/整卡导入，**七字段**〔2026-11-11 卡字段裁剪：系统指令/附加信息/昵称/群聊开场白九项退役〕；本机壳 id+modelId/avatar 空与本地配置保留分治）/ toCardFields（导出方向，CharacterCardWriter 消费）/ pipelineCardOf（管线卡六字段）/ macroContextOf（播种宏上下文）
│   │   │           ├── CharacterCard.kt · 解析产物：CharacterCardFields（**七字段**，2026-11-11 卡字段裁剪）+ ImportedBook（内嵌书导入视图，id 由落库方生成）+ ParsedCharacterCard（字段+书+正则三件套）
│   │   │           ├── CharacterCardJsonParser.kt · 容器层：PNG 签名校验/chunk 扫描（tEXt latin-1、zTXt zlib、iTXt 压缩标志 0x01、IEND 截止、截断抛错）+ ccv3 优先 chara + 宽容双路解码（base64 → 严格 UTF-8 → JSON，失败落原文）+ JSON 剥 BOM + V1 裸卡 to_v3 归一（根级内嵌资产随归一丢弃；data=null 也归一 = 文档化偏差）+ 字段映射（data 优先，根回落）
│   │   │           ├── CharacterCardAssetMapper.kt · 内嵌资产归一：character_book → WorldBookEntry（norm_card_entry + position 怪癖：数字 0 判 AFTER、enabled 缺失 → true/null → false）+ regex_scripts → RegexScript（norm SCOPED、runOnEdit 缺省 false、placement 丢 0/4）；Python truthy 语义复刻
│   │   │           └── CharacterCardWriter.kt · Assistant(+私有书+私有正则)→角色卡 V2 JSON 导出序列化器（CharacterCardJsonParser.mapFields 读取面逐字镜像；Assistant→卡字段映射唯一出处 = AssistantCardMapper.toCardFields）：toJson/toPrettyJson 出 {spec:chara_card_v2, spec_version:"2.0" 字符串——ST 原生卡实证, data:{…}}（spec 键写给 ST、自家 parser 不读）；data 七键（2026-11-11 卡字段裁剪：系统指令/附加信息等九键退役），头像不在 V2 JSON（ST 图在 PNG chunk，JSON-only 导出丢头像、PNG 属二期）；character_book=私有书卡内嵌面（委托 StLorebookWriter.toCardBookJson，无私书不写键）、extensions.regex_scripts=StRegexWriter 数组（空则整键不写）
│   │   └── src/test/               · JVM 单测（gradlew :core:domain:test；JUnit5 + kotlin-test）
│   │       ├── java/com/mine/minechat/core/domain/
│   │       │   ├── workspace/
│   │       │   │   └── WorkspacePromptTest.kt · 验证显式宏、去重、目录作用域和权限失效
│   │       │   ├── ChatSelectionTest.kt · restoreAssistant 让位三态判据契约单测 5 例（fake SelectionStore/SessionRepository，runBlocking；2026-10-15 根治首启空助手卡死）：空指针在会话操作后仍必灌（首启卡死回归用例）/ 预填猜测可被权威值纠偏（镜像漂移修正）/ 用户显式切换后不被盘上旧值覆盖 / 切回预填同值后不被旧盘值顶掉 / 深链确定意图不被覆盖
│   │       │   ├── tool/
│   │       │   │   ├── SubagentLiveBusTest.kt · 实时总线 4 例（修一/修三 2026-10-22）：思考段起点只记首 delta / 工具行起跑与结果两态 / 步边界快照替换清缓冲与工具行 / markEnded 清槽退出运行集
│   │       │   │   ├── TodoListStoreTest.kt · 任务清单仓 TodoListStore 契约单测（读改往返 / preload；细目以文件为准）
│   │       │   │   ├── QuestionBusTest.kt · QuestionBus 契约单测（#72 M4）：挂起等作答 / 取消传播撤卡 / 未知 id 静默忽略 / 排队队首
│   │       │   │   └── ToolExposureTest.kt · #67 纯函数面契约 5 例：residentTools（勾选组过滤 / MCP 永不常驻 / 空勾选=纯聊天）+ poolTools（本地恒入池 / MCP 按 server id 过滤且 refreshMCP 只收启用清单）
│   │       │   ├── session/
│   │       │   │   ├── SessionQueryTest.kt · 会话查询契约单测（时间线/树链取段；细目以文件为准）
│   │       │   │   └── SubagentSettlementTest.kt · 结算路由单测：MEMORY 沉淀会话不投结算 / 有 parent 只投直接父级 / 普通会话无 parent 不投
│   │       │   ├── schedule/
│   │       │   │   └── ScheduleMathTest.kt · ScheduleMath 契约单测（ONCE/DAILY/WEEKLY 直算 + CRON 五字段子集解析；细目以文件为准）
│   │       │   │   ├── ToolRevealRegistryTest.kt · #67 激活集契约 6 例：命中记入 / 跨 run 存活 / 会话隔离 / 空键不记 / 每会话名 LRU 封顶 / 会话 LRU 封顶 / clear 随清
│   │       │   ├── assistant/       · 助手生命周期用例单测（包 com.mine.minechat.core.domain.assistant；fake 仓库最小实现，ChatSelection 装配同 ChatSelectionTest）
│   │       │       ├── AssistantCardImportTest.kt · 导卡级联 3 例：完整级联（16 字段落位 + 书私有化 enabled + 双正则 id 全部本机重生成互异）/ 空条目书与 null 书都不建 / 无资产仅建助手
│   │       │       ├── AssistantDeletionTest.kt · 删助手级联 5 例：删选中 → 记忆域清理 + 完整回落剩余第一个 / 删未选中指针不动 / 记忆清理失败不阻断删除与回落（runCatching 契约）/ 无回落指针原位留冷启兜底 / **会话级附属逐会话补删且只动本助手名下（memory 文件+进度 / 沉淀历史 + schedule + todo，2026-11-03）**。G2 钩子契约 2 例拆至 AssistantDeletionHooksTest
│   │       │       └── AssistantDeletionHooksTest.kt · G2 内核钩子契约 2 例（2026-11-14 新建，自 AssistantDeletionTest 拆出守 300 硬门）：双钩子按「取消→级联→forget」顺序各一次且分别断言先于/晚于助手行删除（自带精简 fake 仓库六件）/ 无钩子 = 旧语义主链照常完成
│   │       │   └── greeting/         · 开场白播种域规则单测（包 com.mine.minechat.core.domain.greeting；fake 仓库最小实现，未触达成员 TODO() 触达即抛）
│   │       │       ├── GreetingPreviewTest.kt · 值对象契约 4 例：切换钳在版本边界内 / 编辑只改当前位其余版本不动 / 空实例切换编辑原样 / current 读当前位且越界防御回落空串
│   │       │       └── GreetingSeederTest.kt · 播种域规则 8 例：主开场白空整组不播（备用非空也不播；无候选不取档案零 DataStore 读）/ {{user}} 档案宏替换 / setvar 不跨条污染（逐条独立解析器）/ 旧会话拒播不落库（铁律「只影响新建会话」）/ 守卫先于错配重解析 / 正常播种返回选中版本行 id 且越界下标钳末位 / 错配按目标助手重解析落库 / 重解析后无开场白拒播
│   │       ├── java/com/mine/minechat/core/domain/voice/
│   │       │   ├── SpeechCacheKeyTest.kt · 缓存键 11 例：同配置同文本同键 / 定长 16 hex 可当文件名 / 原文变一字换键 / 换提供商·模型·音色·风格指令·格式·分段上限各自换键（**少任一因子即静默出错**：少音色 ⇒ 换音色仍听旧声音；少指令 ⇒ 改了语气仍听旧音频；少格式 ⇒ mp3 与 wav 混用播放失败）/ 各因子分隔防拼接歧义（"ab"+"c" ≠ "a"+"bc"）/ 空音色合法
│   │       │   ├── ProviderSpeechServiceTest.kt · 按协议分段、缓存文件复用与取消期间不写盘的回归测试。
│   │       │   └── TextSegmenterTest.kt · 分段器 11 例（**失败模式全静默，故逐条钉**）：短文本不切 / 空白返空列表（空文本发服务端多 400）/ 上限非正数抛 / 每段不超限且拼回原文一致 / 优先段落边界 / 句末标点留段尾 / 超长退次级停顿 / 无标点硬切不丢字 / **硬切不劈代理对**（判据 = 段首不得是低位代理、段尾不得是高位代理；段内同时出现高低代理是正常内容不能误判）/ 切点恒推进不死循环 / 多语料×多上限拼回原文全等
│   │       ├── java/com/mine/minechat/core/domain/prompt/
│   │       │   ├── chat/             · （真实包名 com.mine.minechat.core.domain.chat，与上方 attachment/ 同属顶层包）
│   │       │   │   ├── ChainPagerTest.kt · ChainPager 契约单测 11 例（纯 JVM）：整链一页装得下则原链原样驻留（assertSame）/ 空链不炸 / 初始窗口 = 链尾一页 / 页长受条数与字符上限 / 翻到链首锚为 null 且窗口铺满 / ⚠ 单条超预算自成一面（劈消息 = key=message.id 的破口）/ 锚失效退化链尾一页 / 陈锚归一化 / 窗口首条含锚 / 分页窗口缩链会让 prompt 窗口跟着缩（回补全链唯一出口 = ChatSessionManager.chainForPrompt）
│   │       │   │   └── ChainWindowTest.kt · ChainWindow 契约单测 14 例：无摘要折叠缝在链首 / 空链不炸 / 折叠缝取链上最新摘要行 / 套娃压缩取最外层摘要 / 摘要认定只看 part 类型不看时间戳 / 锚 id 窗口含锚且受 limit 截断 / limit 超长只到链尾 / 空锚从链首起 / ⚠ 锚不在链上返回空而不是回链首 / 非正 limit 返回空 / 越界起点返回空 / 无摘要时 prompt 窗口 = 原链（assertSame）/ 有摘要时自摘要起 / 重生成语义在保留段取最新摘要
│   │       │   ├── macro/
│   │       │   │   ├── MemoryMacrosTest.kt · `{{memory_*}}`/`{{profile_*}}` 六宏取值单测（三级×两栏池语义；细目以文件为准）
│   │       │   │   └── SkillMacrosTest.kt · `{{skill}}` 宏取值单测（技能目录编目取值；细目以文件为准）
│   │       │   │   └── ToolGateMacrosTest.kt · `{{hasTool::*}}` 门禁宏 7 例：在场真值 / 缺席空串不泄漏语法 / 大小写与空白不敏感 / 未接线恒假 / 与 `{{if}}` 组合整段塌空 / 只出真值不镜像工具文本 / 与 input·记忆·skill 宏共存不互踩
│   │       │   ├── memory/
│   │       │   │   └── MemoryPoolBuilderTest.kt · MemoryPools 池构建单测（三池装配与空缺省；细目以文件为准）
│   │       │   ├── skill/
│   │       │   │   └── SkillCatalogBuilderTest.kt · 技能目录编目单测（skill_list 载荷形态；细目以文件为准）
│   │       │   ├── pipeline/
│   │       │   │   ├── MemoryMacrosInPipelineTest.kt · 记忆宏经管线注入单测（宏站位→展开→丢空全链；细目以文件为准）
│   │       │   │   └── SkillMacrosInPipelineTest.kt · 技能宏经管线注入单测（同上链路；细目以文件为准）
│   │       │   │   └── ToolGateMacrosInPipelineTest.kt · 门禁宏经真实组装管线 4 例：工具在场整句留、不在场塌空且不泄漏语法、`toolNames` 变化 = 揭示前后门禁开闸对照、无门禁行恒在（不依赖工具表）
│   │       │   ├── task/               · （真实包名 com.mine.minechat.core.domain.task，与 chat/ attachment/ 同属顶层包）
│   │       │   │   ├── CompressionTestSupport.kt · 压缩单测共用装具（非测试类）：消息构造（user/assistant/summaryMsg/toolCallMsg〔未执行〕/toolDoneMsg〔已执行〕/shortChain）+ 四个假仓储（FakeModel/FakeProvider/FakeStream〔reply 可挂起，超时用例靠它；requests 记录开始 collect 序〕/ConcurrencyProbe〔在飞峰值探针〕）；全程 JVM 不碰 Android
│   │       │   │   ├── CompressionPlannerSupport.kt · 规划器三册共用装具（非测试类，顶层 internal）：常量（TEST_WINDOW/PER_MESSAGE/BIG_TOKENS）+ 夹具（chainOf〔等长链，条数↔token 可换算〕/bigUser/bigAssistant/user/assistant/summaryMsg/toolCallMsg/toolDoneMsg）+ 断言糖（plannerConfig/plannerPlan/plannerSkip，返回已解包的 FoldPlan / SkipReason）+ 边界夹具 cfgKeeping（`window = 保留预算 × 100, keepPercent = 1` ⇒ rulerTokens 恰等预算，「保留链尾 N 条」一眼可读）；⚠ 判定口径详版 → design/功能/自动压缩/方案.md §4.1
│   │       │   │   ├── CompressionPlannerTest.kt · 裁决契约单测 21 例 · **判定分册**（一把尺子口径）：未配压缩模型手动/自动都拦 / **未配分母（窗口 0）手动与自动都拦** / 自动档关闭不动作 / **rulerTokens 乘法在前**（128001×75 不截断、percent 0 ⇒ 0）/ 等于触发线算未越 / 手动档只豁免「开关 + 越线」（其余照拦）/ 保留段 = token 自链尾累加（条数是结果不是配置）+ 预算 0 仍保链尾 1 条 / 门禁③ 两形态（保留段吃掉整个窗口、**折叠区只剩上一条摘要**〔新口径真可达〕）/ 门禁④（自动档上限 = 触发线；新口径下折叠区非空即通过，仅极端保守档〔留 90% + 压缩比 2〕拦得住）/ effectiveRatio 解析口径（clamp 2–100）/ **targetTokensFor 五例**（30:1 = 30 万→1 万、3 万→1000 / 比例越小摘要越厚 / 向上取整 / 空折叠区返 0 且比例被夹 / 任意折叠区下 目标×比例 ≥ 折叠区 的守卫）；详版 → design/功能/自动压缩/方案.md
│   │       │   │   ├── CompressionPlannerBoundaryTest.kt · 契约单测 12 例 · **边界分册**：对齐 5 例（落点含未执行工具调用 ⇒ 回退 user / 含已执行 ⇒ 逐级回退 / **不越过折叠缝** / 只向前不减少保留条数 / 追加新消息不改变同一落点的对齐结果）+ 分块 4 例（二分递归无损且有序 / 边界与空表 / 每块目标按块均分带下限 200 / 均分分子跟配置走）+ applyTo 3 例（摘要接回缝上、套娃接在上一条摘要之后、链与计划不匹配抛 IllegalArgumentException）；对齐用例每条给足 BIG_TOKENS 才过得了手动档门禁④
│   │       │   │   ├── CompressionBudgetTest.kt · 预算尺子单测 10 例：中文按字·英文 4 字符**向上取整** / 每条消息固定开销 / 工具结果计入 / 无锚点回落纯字符估算 / 有锚点 = 锚点 + 增量 + 输入 / ★ **压缩后老行与缝前旧锚点不进预算**（口径钉死）/ **附件计额 4 例（2026-11-13）：文本按大小粗估（300B→100+4）/ 视频按占位符定值 / 文件缺失与非本地按定值 / 超帽按内联帽封顶**
│   │       │   │   ├── TaskModelResolverTest.kt · 分母/压缩模型单测 4 例：未手填回落默认 262000（含负数防御）/ 手填正数覆盖默认 / 模型行不存在仍为 0 / 会话快照压缩模型优先且空串不回退助手
│   │       │   │   └── ContextCompressorTest.kt · 引擎契约单测 13 例：自建请求体与占位符替换（⚠ system 里不得再出现 {{ ⇒ 占位符不漏给模型）/ 模板不含 history 占位符 / **多块压缩经融合收口（4 块 + 1 融合、融合 user 带【分块 N】）/ 单块不触发融合 / 融合失败即整体失败 / 融合模板含六要素** / 并发受上限约束（在飞峰值恰 = 配置值） / 部分失败即整体失败 / 超时即失败降级 / 只收正文忽略思考流 / 模型或提供商缺失 / 空白产出、空折叠区不发请求 / renderHistory 形态（空正文保留、工具 part 不进文本）/ 计划里的目标 token 进占位符
│   │       │   │   └─ agent/ · （真实包名 com.mine.minechat.core.domain.task.agent）
│   │       │   │       └── TaskAgentRunnerTest.kt · 底座契约单测 10 例：单发请求体与终稿 / 单发忽略幻觉工具调用（工具集空 + 幻觉调用当没看见）/ 回环工具回填与 usage 求和（assistant 带 toolCalls、tool 带 id+函数名；两轮 usage 累加）/ 未知工具回填可读错误 / 流层失败事件原样返回 / 步数耗尽返回耗尽态（账本照出）/ 流层异常原样上抛 / 取消异常透传 / 进度事件序列（步始→**工具起跑**→工具结果→下轮步始，2026-10-22 补第三态）/ 无 usage 保持 null
│   │       │   ├── toolloop/            · （真实包名 com.mine.minechat.core.domain.toolloop，与 chat/ task/ attachment/ 同属顶层包；自 feature:chat 测试随类迁移）
│   │       │   │   ├── ToolLoopBudgetTest.kt · 轮间预算估算器单测 7 例：增量口径算术 / provider 未回报走兜底 / 兜底口径算术 / 触发线 = 窗口 × 0.8 / 三家上下文超限文案全认 / 普通失败（断流·超时·空响应）不误认 / chars↔token 同尺
│   │       │   │   └── ToolLoopCompactorTest.kt · 轮间瘦身不变量单测 7 例：清旧只动文本（条数/配对/nativeBlocks 原样）/ nativeBlocks 不被清旧碰 / tool 消息不多于保留数恒等返回 / 切分 system 保住 + 尾部不切孤儿 / 边界落 tool 上前移吃进 assistant 伙伴 / body 不足不切 / 组装 = system + user 摘要行 + tail 原样
│   │       │   ├── attachment/
│   │       │   │   ├── MediaBase64Test.kt · 编码填充、缓冲边界与解码对拍。
│   │       │   │   ├── AttachmentPathsTest.kt · 附件路径解码单测 6 例（与 AttachmentPaths 同包）：裸路径原样 / %20 空格解码 / 中文扩展名百分号解码 / ⚠「+」不被当空格（裸形与 %2B 形各一）/ 非 file 协议（https·content·空串）→ null / 裸空格非法 URI 退回剥前缀；口径钉死防真被引用的附件被当孤儿删掉（丢用户数据）
│   │       │   │   └── filekind/
│   │       │   │       ├── FileClassifierTest.kt · 判定器契约 15 例：裁定三规则逐条钉（魔数赢改名 mp4→Video / ftyp 三品牌分型 / MPEG-TS 三点与 TypeScript 后缀不冲突 / zip 族细分 docx·apk·伪装 txt 仍 Archive / 干净文本按后缀 / NUL 降级 Binary / 空文件按后缀 / 未知后缀扫描双向 / 控制字符率边界）+ kindByExtension 大小写与八型全可达 + svg·svgz·ts·mts 归属稳定
│   │       │   │       └── DocumentPromptTextTest.kt · 归一化器契约 5 例：文本内联完整模板 / 超帽截断带尾注 / 视频降占位符零解码 / 文件不存在与非 file 协议同一 [ERROR] 模板 / 伪装文本（NUL）降占位符
│   │       │   ├── macro/
│   │       │   │   ├── TavernMacroResolverGoldenTest.kt · golden 单测：读 macro_golden.json（活体 ST 新引擎重录 116 例，_meta 防重生成守卫——非 Python 产物勿重刷）逐条逐字节断言（isolated 77 / sequence 32+变量表 / noTrim 3〔noTrim[0]=R-6 契约例外白名单〕/ unresolved 4）
│   │       │   │   ├── TavernMacroResolverTest.kt · 行为单测 12 例（门面单次 evaluate 契约）：null/空串、宏名大小写不敏感、未知宏原样 + findUnresolved 契约、注释宏、legacy 标记（引擎 PRE 接管）、状态跨 apply 共享、嵌套、单次求值副作用（返回新值）、R-6 trim（POST legacy-trim 只吞换行、无 doTrim）、original one-shot、lexer WS 吸收、种子随机只断性质不进 golden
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
│   │       │   │   ├── PresetGoldenTest.kt · golden 单测：读 preset_golden.json（9 用例，Python assembler.build() 生成基准；卡字段条目与 wi_format 两面已按 B 方案手工修订，勿用生成器重刷），Kotlin 跑 StPresetMapper→PresetExpander 逐字节断言轨迹/msgs/参数包；repo-miss 轨迹行按文档化偏差过滤
│   │       │   │   ├── PresetExpanderBehaviorTest.kt · 展开行为单测 3 例：marker∧槽位双条件的槽位回退（marker=false 用自有 content / marker=true 槽位缺键回落自带词 / 槽位有键取槽位）、同位深度组按传入顺序保序、内置默认预设「开箱即用」验收（顺序/停用项/宏站位条目与轨迹全量）
│   │       │   │   ├── PresetMapperBehaviorTest.kt · 导入导出行为单测 11 例：repo-miss 导入期丢弃保位、role 缺失轨迹偏差（Python 打印 None）、缺 enabled 键=停用、未挂载块偏移追加、组选择/首组回退、重复 identifier 后者覆盖、prompt 字段映射、模板/实用 12 键即弃+采样映射、卡字段 marker 转宏站位、导出 12 键不落+内置正则 extensions 往返、prompts[] 只写 identifier 且裸 UUID 往返恒等
│   │       │   │   ├── DevPresetsTest.kt · 开发预设结构单测：ZCode 条目面与顺序、盒子只三（世界书两槽+聊天历史）、{{persona}}/{{description}} 宏站位、systemPrompt 全真守卫、纪律文本关键词钉住（interactive agent / surrounding code）+ **工具纪律门禁全覆蓋（5 处 `{{hasTool::}}` 必备；指名工具但不过门禁 = 失败，防组被关/工具改名后静默过期成假声明）**
│   │       │   │   └── PresetTestSupport.kt · 预设行为测试共用夹具（非测试类，顶层 internal）：stJson（解析内联 ST 导出 JSON）+ pe（造预设条目：idx/identifier/content/marker/enabled/role）
│   │       │   ├── pipeline/
│   │       │   │   ├── PipelineGoldenTest.kt · golden 单测：读 pipeline_golden.json（9 用例，Python assembler.build() 全链生成基准；B 方案两面〔卡字段宏站位 + wi_format 裁〕已手工修订，勿用生成器重刷），Kotlin 跑 PromptBuilder.build 完整十三步逐字节断言 messages(role/slot/content)+采样 10 键+未替换宏+展开轨迹（repo-miss 行过滤）；例外：regex_placements/regex_only_names 两用例 expect 已按 ST 真实语义手订（见 KDoc）
│   │       │   │   ├── PromptRouteResolverTest.kt · 模式路由解析矩阵 8 例（#47 快照制：effectiveConfig 三例——**config 在场 assertSame 原样返回零引用** / null 哨兵回退助手当前值定型一次 / 回退产物与助手后续变化无关〔防活继承后门〕+ resolvePreset 四例——config 绑定命中 CONFIG / 空串回落内置 / 悬空下沉 / 内置缺失空注入 + modeOf 直取）：内存假库注入 lambda，零 Android 依赖
│   │       │   │   ├── ChatPromptKnowledgeTest.kt · 显式宏门槛、空结果和片段字面量回归。
│   │       │   │   ├── ClaudeSearchHistoryTest.kt · Claude 历史块及客户端结果回放测试
│   │       │   │   ├── ChatPromptAssemblerRouteTest.kt · 路线组合回归 9 例（#47 快照制，**分叉层**钉死「模式 × 绑定」：SIMPLE+已绑零注入绑定不消费 / **PRESET+快照绑定生效**〔会话级换预设 A3 分叉面〕/ 未绑·悬空回落内置 / 内置缺失工程事故=空注入同构绝不默认值兜底 / **助手后改不回溯老快照**〔冻结=零引用的行为面证明〕/ config 缺失哨兵回退助手当前值）：五仓库全 fake（error("unused") 兜零消费面），判据 = charDescription 宏站位条目是否进 prompt + 首条 system 内容；内置预设 = DefaultPresetFactory 同源内容（对拍基准）；**2026-11-14 增 3 例 `{{hasTool::*}}` 门禁全链**：`assemble(toolNames=)` 在场放行 / 缺席塌空不泄漏 / 不传参数默认全关（旧调用方零改动不误开）——补上此前只测到 `PromptBuilder.build` 而漏掉 assembler 层透传的接缝
│   │       │   │   ├── PromptBuilderBehaviorTest.kt · 行为单测：卡校验单源裸字段名消息、cardRequire 容忍空开场白、无历史 early 正则、cardOverride truthy、wrap 空模板恒等、dropEmpty=false 保留空消息、EXT_KEYS 序注入 + 未知键忽略、{{user}}/{{persona}} 接线、Mapper 图片挂载/角色映射/输入拆分、正则 macroEval 接线 2 例、historyOf 摘要行保留为 assistant 行
│   │       │   │   ├── PromptBuilderSimpleRouteTest.kt · 简单路线行为单测（未绑定预设 = 零注入形态）：输出面 = system（助手级系统提示）在最上方、其余全是 chatHistory 行、无 charDescription/main/jailbreak 槽且 trace 空 / 系统提示空白 → 一条 system 都不发 / 宏照跑 / 未替换宏上报 / from_card 空 assistant 回落开场白 + 空白行丢弃 / 采样恒手动三件套 / 卡校验闸门同 build
│   │       │   │   ├── StructuredHistorySkeletonTest.kt · 结构化历史骨架契约（2026-10-28，6 例）：① 预设展开后 segments 逐字不变（不压成一条）② 聊天正则不改写带工具结构的行 / squash 不以它为合并对象 / dropEmpty 不丢纯工具行 ③ toPromptMessages 按段展开 = assistant(toolCalls) → tool(toolCallId+toolName) → assistant(text)，无段行照旧单条
│   │       │   │   ├── ThinkingPassbackTest.kt · 思考回传契约 8 例（2026-11-10 提供商级开关）：开 = 纯文本轮思考原文/签名随行透传 + 落 wire 带 reasoning 与 Claude 签名块；关 = 载荷一律不进请求（工具段照常配对只剥思考）；开 = 工具段思考载荷搭段回传（drain 后段干净）；管线全程透传不被预设改写；丢空不丢纯思考行；无思考行零噪声
│   │       │   │   ├── PipelineRegexRoutingTest.kt · 行为单测（ST 路由语义，st_req.txt 实证）：槽位 → placement 映射表、promptVisible 四象限、applies 过滤电池（kind/白名单/深度闭区间/onlyNames/disabled）、系统块永不吃聊天正则、maxDepth 窗口从最新聊天消息数、纯显示皮肤脚本不进 prompt、g 旗标全替换 + 显示镜像三测（displayVisible/深度守卫双通道同构/displayApplies 电池）
│   │       │   │   ├── ChatInputMapperAttachmentTest.kt · 文档附件 url 解码对拍台 3 例：中文扩展名文档进提示词取到真实内容（前置断言「url 确含 % 转义 + 裸剥前缀确解不出」防经 localPathOf fallback 假绿；辅助函数造 file:// + 空 authority 形态，⚠ 不能用 File.toURI()——Windows 上产单斜杠 file:/C:/ 过不了前缀判定）/ 非 file 协议 url 仍走「[ERROR: 文件不存在]」降级 / **视频文档降级占位符不再全量读文本**（2026-11-13 归一化：ftyp 魔数 + mp4 后缀 → `[视频文件: 片段.mp4 | …]`，断言不出现 <file>）
│   │       │   │   ├── PipelineDeriveRunner.kt · 推算跑手（非断言测试）：读 design/testcases/pipeline 用例清单 + ST 原生材料，经应用同款导入 mapper + ChatPromptAssembler 接线语义跑 PromptBuilder 全链，渲染扁平化报告写 out/<id>.txt；单消息失败不抛异常、渲染含栈底 15 帧的失败报告；⚠ 跑手自留「无预设文件 → DefaultPresetFactory」兜底为非应用行为（应用未绑定走简单路线）
│   │       │   │   └── PipelineDeriveRunnerTest.kt · 推算入口（无断言）：扫用例目录逐个推算并打印；专用任务 :core:domain:derive（-PderiveDir= 换目录，stdout 直通），常规 test 顺带跑、目录缺失安静跳过（Gate B 验收按用户裁决在 scratch 副本跑：F:\ST\Test 只读，out/ 重生成需确认）
│   │       │   └── card/
│   │       │       ├── AssistantCardMapperTest.kt · 收口单测：七字段三方向对拍（2026-11-11 卡字段裁剪）+ toCardFields(fromCard) 互逆 / overlay 本机配置保留（id/模型/背景/采样/绑定）/ pipelineCardOf 六字段直映 / macroContextOf / card_golden.json 七用例「parse→fromCard→toCardFields→writer→parse」金往返字段零损
│   │       │       ├── CardGoldenTest.kt · golden 单测：读 card_golden.json（7 用例，Python 合成真实 PNG/JSON 文件经 loader.load_card() 全链 + norm_card_entry + regex norm 生成），Kotlin 解码 base64 文件字节跑 CharacterCardJsonParser.parse 全链逐字节断言七字段（2026-11-11 卡字段裁剪）/ 内嵌书 15 键 / 内嵌正则 14 键+scope/owner/preset
│   │       │       ├── CardParserBehaviorTest.kt · 行为单测：签名/截断/无文本块/无 ccv3-chara 关键字/JSON 顶层非对象抛错、ccv3 顶层非对象回落 chara、关键字大小写不敏感、zTXt 解压、data=null 照常归一（文档化偏差）
│   │       │       └── CharacterCardWriterTest.kt · 往返单测：七字段→CharacterCardJsonParser.parse 逐字段 assertEquals（2026-11-11 卡字段裁剪）/ 内嵌私有书+私有正则往返（脚本 id 拉平对拍——parser 重生成 rx-N）/ spec+spec_version（字符串 "2.0"）根键恒写 / 无资产不写 character_book 与 extensions 键 / toPrettyJson 文本再解析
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
│   │           │   └── preset_golden.json · golden 基准数据（Python 产出 + B 方案手工修订〔卡字段 + main/jailbreak 宏站位 / wi_format 裁〕，Kotlin 测试经 classpath 资源读取，勿用生成器重刷）
│   │           ├── pipeline/
│   │           │   ├── gen_pipeline_golden.py · golden 基准生成器：调 st_pipeline/assembler.build() 跑 9 用例全链（宏/世界书/正则/预设/扩展/squash/采样全开）；WI.collect monkeypatch 成归一书直建桶（文件加载怪癖 = 卡导入边界，下游全权威）（重新生成 = python 本文件）
│   │           │   └── pipeline_golden.json · golden 基准数据（Python 产出 + B 方案手工修订〔卡字段 + main/jailbreak 宏站位 / wi_format 裁〕，Kotlin 测试经 classpath 资源读取，勿用生成器重刷）
│   │           └── card/
│   │               ├── gen_card_golden.py · golden 基准生成器：合成真实 PNG（tEXt/zTXt/iTXt × ccv3 优先/坏块回落/IEND 后诱饵忽略）与 JSON（BOM/V1/V2/V3/dict 形 entries/position 怪癖）卡文件，调 st_pipeline/loader.load_card() 全链解析 + norm_card_entry + regex norm 产出期望（存储强转规则 = CharacterCardAssetMapper 镜像）（重新生成 = python 本文件）
│   │               └── card_golden.json · golden 基准数据（Python 产出，含合成文件字节 base64，Kotlin 测试经 classpath 资源读取）
│   ├── session/                    · 会话事件日志（M0；Kotlin JVM · java-library，依赖 core:model + core:domain，零 Room/Android）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── src/main/java/com/mine/minechat/core/session/
│   │   │   ├── JsonlSessionLog.kt  · 写入实现：单写者（UNLIMITED Channel + 单消费者）+ seq 分配 + 行序=事实序 + 16MB 分段滚动（`<sid>.<n>.jsonl`，seq 不重置）+ 失败吞掉只记 W
│   │   │   ├── FileSessionLogSource.kt · 读取实现：多段归并按 seq 排序 + 坏行跳过（绝不抛）+ 快照读
│   │   │   ├── PromptSnapshotStore.kt · prompt 快照内容寻址（sha256；>8KB 走 gzip；同内容幂等去重；读失败 null）；`prepare()` 纯 CPU 算引用、`writeAsync()` 专用 IO 作用域异步落盘（P1-1：发送链路不再主线程写盘，`put()` 保留同步语义给单测）
│   │   │   ├── PromptCodec.kt      · List<PromptMessage> → 稳定 JSON（只抽协议无关列；编码稳定是 M0 重放等价判据）
│   │   │   └── SessionRecorder.kt  · 事件表唯一入口（turn/step/prompt/tool/assistant 八法）+ Noop 空实现
│   │   └── src/test/java/com/mine/minechat/core/session/
│   │       ├── SessionLogTest.kt   · 11 例（顺序/多会话/坏行/滚动/续号/关闭后丢弃/快照往返/gzip/去重/缺快照/重放等价）
│   │       └── RecorderTest.kt     · 4 例（编码稳定/事件序列/大结果不内联/Noop 零副作用）
│   ├── agent/                      · Agent 主循环（M1；Kotlin JVM · java-library，依赖 core:model + core:domain + core:session，零 Android）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── src/main/java/com/mine/minechat/core/agent/
│   │   │   ├── AgentLoop.kt        · 主循环状态机（`AgentLoop<I>`）：回合→步→工具→再判定（工具轮含视觉通道留痕：tool/image-result 审计事件）；**run = 单回合**（不续跑）；**REQ 级重拼（2026-11-14）**：每个请求开局 `assemble(step)` 现读重拼前缀、按 `prefixLen` 原样接回本 RUN 尾巴（assistant/工具结果/插话），**轮间瘦身或溢出恢复改写过消息表 ⇒ 本 RUN 冻结重拼**（`prefixFrozen`，防冲掉清旧占位/摘要）；**步首领取立即插话（`nextStep`）→ 轮内注入（2026-11-07 拍板，取代 11-04 收段语义）：`finishSegment` 落半截=段1 + `onSteerClaimed` 落 user 行换锚 → 插话 append 进 messages 同轮继续**；端口不支持注入回退收段（测试 fake / regenerate 路径）；**收口支有插话不收口**（回填 assistant 回步首领取，DSH turn-stopping 语义）；**2026-11-14 插话改两段式领取（persist-then-claim，对齐 ZCode）：`peekSteers` 只读不出队 → 端口落库成功才 `confirmSteers` 出队（失败/崩溃窗口内条目仍在档不丢，restore 舞步整体退役）**；排队（`nextTurn`）只入队、整轮收口后由宿主送达；每步 8 类事件、三条出口 turn/end、步数闸（默认 64，聊天侧传 Int.MAX_VALUE 保「轮数不设界」）；先落库再记 COMPLETED；T1.5 起经 `listener` 上报回合/步边界；**中断出口（CancellationException）先调 `listener.onTurnAborted()` 再记 turn/end(aborted)**；steer/claimed 审计事件
│   │   │   ├── AgentLoopListener.kt · 回合/步边界上报口（T1.5）：onTurnStart/onStepStart/onStepEnd/onTools/onCompleted + 流式五件（TextDelta/ThinkingDelta/ToolCallStart/ToolCallResult/PartsSnapshot）+ **onLiveStats（2026-11-11 流式期实时统计快照——表盘实时跳动的事实源，不落库）** + onTurnFailed + **onTurnAborted（回合中断终局上报——AgentLoop 的 CancellationException 出口调它，内核转 TurnEnded(aborted)）** + **onNodeStarted/onNodeEnded（流程节点事件）** + **onFirstToken/onRoundAwaiting（#64 P6 轮相位事实——内核据此维护 KernelLive；与 Ports 的同名回调并存：那是消费方契约口，这是内核事实口）** + **onModelChanged（P8 T8.2 步边界换模事实——内核转 ModelChanged 事件）** + onSteerClaimed（轮内注入成功通知，落库归端口）+ **onRetry（2026-11-12 瞬态重试事实：第 attempt 次/上限/人话原因/退避时长——转圈旁「正在重试 n/m · 原因」的唯一来源）** + `None` 零成本默认；生产实现 = `core:kernel` 的 RunProgress
│   │   │   ├── AgentInbox.kt       · 输入邮箱（`AgentInbox<I>`）：**双档**（`SessionInbox` 按会话共享；无共享时自带一条）——`nextStep`=立即插话 / `nextTurn`=排队；`claim(STEP|TURN)`、`takeNext`（立即优先）、`replace`/`promote`/`remove`/`restore` 全转发（offerSteer/offerTurn/replace 均带**原始 parts** 透传——Document 卡保真）；**2026-11-14 两段式领取转发件：`peekSteers`/`confirmSteers`（见 SessionInbox）**；任意线程 offer
│   │   │   ├── SessionInbox.kt     · 会话级**双档**待送达队列（内核持有、跨 run 存活，2026-11-04 对齐 DSH `ReactLoopInbox`）：`nextStep`（立即插话，步边界生效）/ `nextTurn`（排队，整轮收口后生效）两个独立列表——两条合一会让「立即」退化成「等整轮」；`claim(STEP|TURN)`（STEP 全取 nextStep，TURN 再多条 nextTurn，与 DSH 逐字一致）、`takeNext`（立即优先、一次一条）、`promote`（排队→立即）、`replace`（原位改写）、`remove`；**PendingInput.parts（2026-11-07）：原始 UI parts 全链透传（附件卡不退化，缺失时由 PromptMessage 重建兜底）**；**2026-11-13 单队列改造：+`source`（唤醒源随项透传并落盘，插话/回报可审计区分）+`runId`（内核 busy 路由排队号，进程内不落盘）+ `removeAndGet`（撤下取回=修改）+ `removeByRunId`（cancel 摘路由项）+ 文件尾共用件 `pendingInputMessage`/`pendingInputPreview`（UI 入队与内核路由同一把刀）**；**P2：`onMutated` 全量快照回调（内核落盘）+ `restore(items)` 启动恢复按 kind 还原档位（seq 抬到已恢复 id 之后防撞车）**；**2026-11-14 两段式领取（A1-steer，对齐 ZCode persist-then-history）：`peekSteers` 只读快照 + `confirmSteers` 按 id 出队（落库成功才删，幂等且被撤回条目静默跳过）+ `inboxRowId` 确定性落库行 id（q_+inbox id，重投走 upsert 幂等）**
│   │   │   └── AgentPorts.kt       · 循环对外端口（assemble/request/executeTools/finish + beforeNextStep 整体改写钩子 + **onSteerClaimed 段切换（默认 false=不支持，循环回退收段）**）+ AgentSessionInfo/StepResult/ToolsResult/ToolOutcome/RunResult（StepResult 可带 assistant 原样消息与 rewritten 消息表）；**assemble 契约 = 每个 REQ 开局都调一次、实现方每次现读库（2026-11-14）；瘦身/溢出改写后本 RUN 冻结不再调用**
│   │   │   ├── TurnRequest.kt    · **sealed 请求家族（P7 收官 / P6 补 replyId 上接口；#81 T9.3 自 core:kernel 下移 core:agent——执行体分派层落 core:agent 的前置，kernel → agent 单向不变）**：Send（replyId/persistedUserId/promptHistory/assistantId——UI 主路径提交前事实全随请求走；**2026-11-14 增 inboxUserId：内核待发队列送达的确定性用户行 id**）/ Regenerate（targetMessageId+replyId+前缀历史）/ Subagent（SessionTurnRequest 回调包透传，不可序列化）；接口级 `replyId` 供内核关联 KernelLive；TurnExecutor 执行缝（同文件）
│   │   │   ├── runtime/            · 运行时实现（T1.1 自 feature:chat 搬入，2026-11-02；纯 JVM 零 Android/Compose）
│   │   │       ├── ChatAgentPorts.kt · 真端口实现（TurnIdentity 构造注入，随每次工具派发下传）：assembler 走**注入 lambda**（不认识 ChatPromptAssembler）、request 流式累积+溢出恢复、executeTools、beforeNextStep（compactor 可空）、finish 落库；**采样 = 管线/预设采样在场优先（PRESET 路线 ST 语义），否则直读 `cur.model.temperature/topP`（#70 D11 模型级；null = 不进请求体）**；`lastRoundUsage` 供中断收尾；**#64 P6：markStreamStarted/executeTools 同步报 `streamListener.onFirstToken()/onRoundAwaiting()`（轮相位事实进内核，与消费方回调并存）**；**快照全覆盖（2026-11-03 真机回归修）**：文本/思考 delta + ToolCallStart 占位帧 + executeTools 开头（思考闭合帧）+ runToolRound 逐工具回填帧（onDelta 参数双发：消费方回调 + 内核快照）——投影化缺口（工具段 UI 冻结/思考计时不停）补齐；**onSteerClaimed（2026-11-07 轮内注入）**：宿主动作（steerAction 注入）后段状态复位（parts.clear/stats.reset/segmentStartedAt 刷新/四标志归零/lastRoundUsage 清空）——新段从零累积；**segmentStartedAt** 可变段起点（finish/finishSegment/persistPartial 计时读它）；**P8 T8.2：streamOnce 步边界换模检测（lastModelId 基线，与上一步不同 → onModelChanged + ProbeGate 打点；首步基线不上报）**；**in-loop assistant 消息带本轮思考原文（roundThinking → PromptMessage.reasoning，受 cur.provider.thinkingPassback 开关控制，2026-11-10）**；**实时统计发射（2026-11-11）**：onRoundStart 即发（req 数 +1 不等首 token）/逐内容 delta（onStreamDelta 估算）/Done（真实 usage 顶掉估算）/工具轮毕（活体段跟上）——SSE 逐事件应用已拆 RoundStreamApplier.kt（守 300 硬门）；**瞬态重试上报（2026-11-12）**：`LlmRetryPolicy` 判 Retry 后取 `reasonOf(e)`（429 请求过频 / 408 请求超时 / 服务端错误 5xx / 请求超时 / 无法连接服务器 / 网络断开 / 网络瞬断）→ `streamListener.onRetry(retries, MAX_RETRIES, reason, delayMs)` 再退避延迟；ProbeGate 日志改用同一 reason
│   │   │       ├── LlmRetryPolicy.kt · **LLM 请求重试纯决策（2026-11-11 立）**：4xx 致错直接停；429/408/5xx 与 IOException 瞬断梯度重试（1s×2^n + 70%~130% 抖动，Retry-After 优先，上限 30s，MAX_RETRIES=3 ⇒ 总尝试 4）；已发出内容一律不重试；**2026-11-12 补 reasonOf(e)**：重试人话原因（429 请求过频 / 408 请求超时 / 服务端错误 5xx / 请求超时 / 无法连接服务器 / 网络断开 / 网络瞬断）——UI「正在重试 n/m · 原因」的原料；13+2 例单测
│   │   │       ├── PartFlow.kt     · part 流水纯函数：appendPart / closeOpenThinking / attachThinkingSignature / appendToolImages / finalParts / runToolRound（含视觉通道：modelImages → 紧随 user 图片消息 + 交付卡通道：deliverables → Deliverable part（展示+落库，不进 prompt）nd（返回 ToolRoundOutput）+ `MineLog` 替代 android.util.Log；**2026-11-14 B1：`markInterruptedTools` + `INTERRUPTED_TOOL_RESULT`——中断收尾把执行中（running=true）的工具行写「工具未完成」标记（对齐 ZCode interrupt-marker，被停止的轮次给模型留中断事实而非空 tool_result），已完成行一字不动；须在 finalParts 之前调**
│   │   │       ├── ToolBatch.kt    · 工具批派发（T5 并行）：只读白名单并发（上限 3）、写独占串行、结果按原序回填；identity 随每次派发下传
│   │   │       ├── ResolvedTurn.kt · **P8 拆出（守 300 硬门）：逐请求解析产物**——模型+服务商+会话配置+工具表 + windowTokens/toolDefsChars 派生值（一并派生不冻结；原 ChatAgentPorts 嵌套类上提顶层）
│   │   │       ├── RoundStreamApplier.kt · **一轮流式事件应用器（2026-11-11 自 ChatAgentPorts 拆出守 300 硬门）**：逐 SSE 事件落 parts、累积轮内文本/思考/工具调用/原生块/块序/usage，并上报实时统计（emitLiveStats 顶层函数 ports 与本件共用）；sawRoundContent/markStreamStarted 是 ports 的跨重试状态，经 onContent 回调上交；**A2UI 分裂器接线（2026-11-12 迁入）**：TextDelta 经 A2uiStreamSplitter（core:a2ui）分派——块外正文照旧落 Text part、<a2ui-json> 块落 A2ui part（raw 含标签全文，BlockOpened 占位起步 / BlockAppended 增长 / Done 收口放行扣尾）；texts 原样累积不受影响（轮内历史含块原文）
│   │   │       └── GenerationScope.kt · 无头生成作用域：sessionId/modelId/**localTools（本地工具组勾选 = 常驻组；#67：不勾 = 沉池子靠 search_tools 揭示；MCP 无按助手/会话解析——enabledMcpTools 退役）** + resolveLocalTools（scope > 会话快照 > 助手）+ resolveModelId 解析序（采样垫底 resolveSampling 已删——#70 D11 采样归模型级，ChatAgentPorts 直读 cur.model）
│   │   │   └── orchestrate/        · 会话引擎编排（#81 服务化方案：T9.3 四管道搬家目的地；纯 JVM）
│   │   │       ├── SessionTaskResolverImpl.kt · 会话任务解析实现：会话 → 助手（显式 id 优先，回退会话归属）；仓库接口注入（SessionRepository + AssistantRepository）
│   │   │       ├── ContextBudgetImpl.kt · 上下文压缩决策实现（T9.2 自 feature:chat ChatCompressor 下沉）：读会话行快照 → CompressConfig 五件（modelId 经 TaskModelResolver(config) / windowTokens 走 resolveModelId 同发送链路取聊天模型 / trigger·keep·ratio 原样不夹范围）→ CompressionPlanner.decide → 引擎（注入 lambda 保可测，生产 = ContextCompressor::compress）→ insertSummary → 接回缝上；通知/回音留消费方（BudgetOutcome 带原因返回）
│   │       │   ├── RunKnowledgeContext.kt · 当前 Run 的首轮检索结果与后续请求复用。
│   │       │   ├── ChatGenerationRunner.kt · 生成管线**适配层**（T9.3 自 feature:chat 随迁）：**identity 显式入参（身份即数据：会话/锚/唤醒源唯一来源，不读全局选中）**→解析模型/服务商→**绑工具（池子 = 本地 100% 入池 + enabled server；常驻 = 助手/会话勾选组〔resolveLocalTools〕；不勾 = 沉池子靠 search_tools 揭示）**→模式路由→ST 拼 prompt→SSE 流式→工具多轮不限轮→轮间预算/溢出恢复→stats 落库；**systemPromptOverride 按轮参数（2026-11-11 流程节点 prompt 通道，透传 ChatPromptAssembler）**；persistPartial 非空即落（计时读 ports.segmentStartedAt=当前段）；onSteerClaimed 步边界插话段切换透传；**2026-11-13 单队列改造：feed 接线面（AgentFeedHub）退役——循环只消费 inbox（步边界领取/收口判定），入队归 UI（ChatSteerController 直连内核）与内核路由（KernelTurnRouting）**；InterruptedWithPersistedPartial（中断但半截已落库的换装上抛）随迁在本文件；**assistantRefresher（2026-11-14）**：每步现读助手行的可空取值口，assembler 里 `assistantRefresher?.invoke() ?: assistant`——角色卡/背景改动下一个请求即生效，助手被删回落冻结快照；**2026-11-14 B1 接线：persistPartial 先 `markInterruptedTools(parts)` 再 finalParts——取消/失败半截落库时执行中工具行带中断标记上线**
│   │   │       ├── GenerateWithPresenter.kt · 统一生成+落库调用（T9.3 自 feature:chat GenerateWithWriter 随迁，writer → TurnPresenter 端口化）：generateWithPresenter 扩展——UI 与程序化路径共用一份回调接线（onDelta 空=流式渲染走投影层 / persist→presenter.persistReply + persisted 幂等旗 + TurnIdentity 显式实参 + onResult 上报）；段锚交换（segReplyId/segParentId 可变锚 + onSteerClaimed 换锚重武装 persisted + onResult 上报末段行 id）
│   │   │       ├── SubagentTurnRunner.kt · 子代理回合管线（T9.3 SubagentPipeline，自 feature:chat HeadlessTurnRunner 管线本体随迁）：execute = 会话+助手经 SessionTaskResolver 解析（失败文案逐字保持直查口径）→generate（TurnIdentity：root=父会话；MEMORY 会话专属唤醒源 RunSource.MEMORY + 结算挡 MEMORY）→落库→结算回父（scope.localTools 恒摘 agent 组）；runner lazy 装配（ToolCatalog lazy 破构造环）；内核客户端（start/cancel）留 feature 薄壳
│   │   │       ├── SendTurnPipeline.kt · 程序化自由模式发送：使用分派快照，落用户消息、按预算压缩、生成并保存回复。
│   │   │       ├── FlowTurnPort.kt · 流程执行端口：接收发送请求、分派快照、事件监听和可选的重跑版本目标。
│   │   │       └── TurnPipelines.kt · 内核分派：根据生效模式执行发送与重生成；流程重生成回取原用户消息及历史前缀。
│   │   └── src/test/java/com/mine/minechat/core/agent/
│   │       ├── orchestrate/RunKnowledgeContextTest.kt · Run 内复用与 Run 间隔离回归。
│   │       ├── AgentLoopTest.kt    · 15 例（单步收口/工具回填/**收段回退（fake 端口不支持注入）**/followup 只入队不续跑/beforeNextStep/rewritten/assistant 原样/显式收口/取消/失败/步数闸 + **轮内注入：工具轮步首领取段1落库步2带插话** + **收口支插话：assistant 回填后继续** + **两段式领取：注入动作抛异常时插话留在档（2026-11-14 A1-steer 验收——未 confirm 不出队、异常原样上抛）**）
│   │       ├── AgentInboxTest.kt   · 13 例（快照/撤回/FIFO 单条出队/**双档物理分开**/claim TURN 口径/**升级排队→立即**/改写原位/立即档优先/恢复按 kind 还原 + **两段式领取 3 例（2026-11-14）：peek 只读不出队 confirm 才移除 / confirm 幂等且只删命中 id / peek 过的条目仍可撤回**）
│   │       ├── AgentLoopReassembleTest.kt · 4 例（**REQ 级重拼契约，2026-11-14**：每请求重组装且新前缀接回尾巴 / 轮间瘦身改写后冻结 / 溢出恢复改写后冻结 / 插话跨重拼只出现一次）
│   │       ├── FakeAgentPorts.kt  · 测试端口夹具：脚本化步结果 + 步内钩子 + steerInjection 注入开关 + steerThrows 注入抛异常开关（2026-11-14 两段式领取测试用）+ **onAssemble 逐请求组装覆盖与 assembledSteps 记录（2026-11-14 重拼断言用）**（自 AgentLoopTest 拆出守硬门，同 RecordingRecorder 先例）
│   │       ├── RecordingRecorder.kt · 测试装具：只记事件类型序列与终局原因（自 AgentLoopTest 拆出守硬门）
│   │       ├── runtime/            · 运行时测试（自 feature:chat 随迁）：RealPortsTest 6 例（真端口单步/工具轮/失败不落库 + 快照覆盖两例 + **P8：步边界换模第二步上报一次（派发器内翻转模型，首步基线不上报）**）+ ToolImageChannelTest 3 例（视觉通道回填协议：modelImages 转紧随 user 图片消息 / 无 modelImages 不注入 / 多图按序）+ FinalParts/AppendToolImages/ToolBatch/ToolSelection 共 18 例
│   │       └── orchestrate/        · SessionTaskResolverTest 5 例（显式命中不读归属 / 显式缺失即 Failed / 缺省回退归属 / 回退后缺失 / 会话缺失不查助手）+ ContextBudgetImplTest 5 例（手动档越线落摘要接缝 / 自动档未越线 Skipped / 引擎失败 / 引擎抛异常不外抛 / 会话行不在静默）
│   ├── kernel/                     · Agent 内核调度（P1·T1.2；Kotlin JVM · 依赖 model+domain+session+agent，零 Android）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── src/main/java/com/mine/minechat/core/kernel/
│   │   │   ├── KernelApi.kt        · 内核三动词（**submit 只收 [TurnRequest] 数据** / cancel+cancelSession / observe StateFlow）+ runs() 排障 + `forget(sid)`（P2 会话清账）；P7 收官：LoopFactory 已随闭包退役——内核不执行代码，执行体 = 宿主注入的 TurnExecutor
│   │   │   ├── KernelStore.kt      · P2 持久化契约：`load()` → KernelSnapshot（runs + inboxes）/ `saveRun` / `saveInbox` / `forgetSession`；Noop 默认实现；写口非阻塞纪律写在 KDoc
│   │   │   ├── FileKernelStore.kt  · P2 文件实现：`session-log/runs.jsonl`（RunRecord 追加，按 runId last-wins 折叠，坏行跳过，512 行压紧）+ `session-log/inbox/<sid>.inbox.json`（全量快照 tmp+move 原子写）；单消费者协程 + trySend 零挂起；**2026-11-13：inbox 项落 source 字段（缺席回 USER，坏值不炸整条）**；**2026-11-14 A2：inbox 项补 parts 全量落盘（八型编解码复用 KernelWireParts，Document 附件卡重启不退化为 Text+Image 重建；存量行无字段=null 走兜底；runId 刻意不落盘——重启另起新号防撞）**
│   │   │   ├── KernelTurnRouting.kt · **单队列路由（2026-11-13，DSH kick 语义落地；触发 = 插话被子代理回报抢号案）**：busy 会话的 Send 不进内核队列、改入会话 inbox（盖排队号 = QUEUED RunRecord + await 句柄，UI 姿态 Send 除外）；`takeInboxNext` 驱动续跑取件（立即档优先、空项跳过、parts 缺失由 PromptMessage 重建）；`cancelInboxQueued` 按排队号摘除路由项；三法全在 AgentKernel 的 lock 内调用——与 startLocked 同临界区，号从未释放；**2026-11-14：①C1 held 位（ZCode queueAutoDrain=false 语义）：hold/isHeld/release/clearHeld——用户停止置位（finish 续跑双通道全关、排队项留档）、submit 自动解除（显式继续）；②续跑 Send 带 inboxUserId 确定性行 id（重投幂等）**
│   │   │   ├── AgentKernel.kt      · 调度壳：会话级串行（FIFO 排队，不合并不拒绝）+ 跨会话并行 + 取消两态（在飞 cancel job / 排队摘除）+ SessionView 快照（T1.5 含 activeTurn/activeStep/activeSource，P2 含 interrupted）；P2：submit/start/progress/finish/cancel 全段落盘 + `recover()`（RUNNING/QUEUED→INTERRUPTED，不自动续跑、幂等）；P7 Phase C 会话生命周期与数据查询口（createSessionFn 等，宿主接线，实现在 KernelHostPorts）；**P7 收官 `executor` 唯一执行缝**；**P6 `liveFor(sid)` 在飞轮相位唯一派生源**；**P8：RunProgress 拆至独立文件（守 300 硬门），经 `runProgress()` 工厂装配**；**2026-11-13 单队列改造（DSH kick 语义）：busy 会话的 Send 经 `KernelTurnRouting` 改入会话 inbox（不占内核队列）；`finish()` 收口时 inbox 有待发 ⇒ 同锁驱动续跑开下一轮（号不释放），inbox 空才轮到内核队列——根除「收口→宿主重发→被并发提交抢号」的双队列交接竞态；cancel 增按排队号摘 inbox 路由项**；**2026-11-14：①C1 `cancelSessionAndHold`（ZCode held 语义——用户停止：取消在飞 + 挂起队列自动续跑，排队项留档等显式继续；submit/forget 解除；程序化取消仍走 cancelSession 旧语义）；②E1 cancel 三路径都经 goalStore.disarmIfGoalRun（取消 GOAL 轮 ⇒ goal 转 STOPPED，DSH disarm 语义）；③goal 存储拆 KernelGoalStore、宿主接线拆 KernelHostPorts（守 300 硬门）**
│   │   │   ├── RunProgress.kt     · **单 run 的回合/步上报口**（AgentKernel 内部件）：事实 → RunRecord（turn/step 落盘，迟到上报丢弃）+ **回合相位机 TurnMachine（KernelLive.phase 唯一驱动源）** + 内核事件流转发（流式八件 + onLiveStats → LiveStats + onModelChanged → ModelChanged）+ **run 生命周期括号事件单点（onTurnStart → TurnStarted；completed/failed/aborted 三出口 → TurnEnded，usage = lastUsage 快照；failed 双事实 TurnFailed+TurnEnded 并发，方言桥侧去重）**；onRetry → KernelLive.retry（不改相位），熄灭单点收口在 `publishPhase`；纪律不抛不阻塞
│   │   │   ├── TurnMachine.kt     · **P8 T8.1 回合相位状态机**：`TurnPhase` 七相位（ASSEMBLING/AWAITING_FIRST/STREAMING/TOOL_EXECUTING/AWAITING_ROUND/COMPLETED/FAILED）+ 合法转移表单一权威（终态可重臂——FLOW 一 run 多回合；取消不经相位 = run 级终局）；非法事实不转移（保持上一合法相位，上报口纪律不抛；穷举单测锁表）
│   │   │   ├── KernelLiveRegistry.kt · **#64 P6：会话在飞轮相位注册表**（AgentKernel 内部件）：start（run 开跑建，带请求 replyId 气泡锚）/end（只清自己那条，迟到收尾不误伤后继）/forget/update（事实翻转，迟到上报自然丢弃）；单 run 内无并发，自带锁
│   │   │   ├── KernelGoalStore.kt  · **会话级 goal 仓库（2026-11-14 自 AgentKernel 拆出守 300 硬门）**：内存表 + saveGoal 落盘 + `access` GoalAccess 口 + `restore` 对账回填（只进内存）+ **`disarmIfGoalRun`（E1，DSH goal-round-driver disarm 语义）：用户取消 GOAL 轮 ⇒ ACTIVE→STOPPED 保留本体（durable phase 不动，重新 goal_set 才恢复）；非 GOAL 取消/失败轮不碰**
│   │   │   ├── KernelHostPorts.kt  · **宿主接线口（2026-11-14 自 AgentKernel 拆出守 300 硬门）**：会话生命周期（createSessionFn/deleteSessionFn；deleteSession 组合 = cancelAndForget 回调 + 宿主删行）/ 数据查询三口 / updateSessionConfigFn——AgentKernel 以属性委托转发保外部 API 不变
│   │   │   ├── KernelEvent.kt     · 内核事件流 sealed 家族（14 型，含 **LiveStats（流式期实时统计快照）**；**TurnEnded 载荷 = runId + reason 三态 + messageId? + usage?（回合计账快照 = 最近 LiveStats 用量，缺席 = 未上报不得编零）**）+ **KernelEventEnvelope（seq/ts 盖章信封——第二消费者订阅 wireEvents 拿信封，原始 events 流 UI 消费零改动）** + **KernelEventTypes（14 型 type 常量表单一权威，wire 信封 type 字面量以此为准）**
│   │   │   ├── GoalContinuation.kt · 收口自检（#81 T9.4 自 feature:chat 随迁）：一轮结束读 goal → ACTIVE 且未超预算 → submitFn 续跑（宿主接线后赋值）；超预算标 EXHAUSTED；只依赖 goalFor + submitFn 注入；**2026-11-14 E1：先提交后计数（submit 被拒不烧预算——对齐 DSH attempt reservation 最小语义；STOPPED=已 disarm 不续跑）**
│   │   │   ├── KernelUiWiring.kt  · 内核 UI 缝接线钩（#81 T9.4 D2）：ensureWired() = 拉起主宿主完成 executor + 会话生命周期接线后返回内核——外部面冷调可用性与旧形态（get 即拉宿主）一致；内核本体 standalone 住 app 单例
│   │   │   ├── wire/              · wire 协议层（#81 T10.2）：传输层（进程内/AppFunctions/ADB/未来 WS）共用的编解码面
│   │   │   │   ├── KernelWire.kt · WireEnvelope（seq/ts/sessionId/runId?/type/payload）+ KernelWire 编解码器——事件 14 型全编解码（未知 type → null 容忍；**TurnEnded 载荷含 usage 可选字段**）、part 编解码拆至 KernelWireParts.kt（未知型解码侧跳过）、请求 Send/Regenerate ⇄ JsonObject（Subagent 不跨 wire〔进程内回调〕；Send 预办字段不跨 wire〔跨进程一律自持姿态〕）；纯手工 JsonObject 与 FileKernelStore 同款风格；小工具（obj/str/opt/int/long/optLong/bool）internal 供同包拆件复用
│   │   │   │   ├── KernelWireParts.kt · part 编解码（2026-11-12 自 KernelWire 拆出守 300 硬门；八型含 a2ui）：encodeParts/decodeParts 扩展件 + encodePart/decodePart 私有件；未知 part type 解码侧跳过（坏行跳过纪律）
│   │   │   │   ├── KernelWireStatsCodec.kt · 实时统计 wire 编解码（自 KernelWire 拆出守 300 硬门）：usage 三项 + stats 五项全编解码；坏载荷 → null 解码侧回退全零件（容忍不炸）
│   │   │   │   └── agui/          · AG-UI 方言桥（独立可删位：官方出 Kotlin Agent SDK 即整删换 adapter；方案 = design/功能/事件流方言桥/方案.md）
│   │   │   │       ├── AguiEventTypes.kt · AG-UI 1.0 type 字面量单一权威（宽容子集登记：强制面 5 型 + Text/Reasoning/ToolCall 三流式家族；STATE/SUBAGENT/ACTIVITY/RAW/CUSTOM 不登记不合成）+ outcome 取值常量（成功缺省不发、取消必须显式）
│   │   │   │       └── AguiWire.kt · 纯函数翻译件（零网络零传输）：出向 translate(信封, 状态) → AG-UI 事件序列〔状态机合成 START/END 表现括号，内核只发事实；无 open run 的中间/终局事实丢弃（热订阅纪律）；failed 前后双发去重〕+ usage 会计翻译（input=全 prompt / output=全生成 / cached 子集 / total 桥内计算 / reasoning 缺席不编零）+ 入向 parseRunInput → TurnRequest.Send（最后一条 user 消息文本，EXTERNAL 源；垃圾形状 null）
│   │   │   └── KernelTypes.kt      · RunId / SessionState / RunState（含 INTERRUPTED）/ SessionView / RunRecord + **KernelLive（#64 P6：在飞态单一真相；P8 起相位字段 = `phase: TurnPhase` 单一真相，awaitingFirstToken/awaitingRound 两布尔旗退役；**2026-11-12 起带 retry: KernelRetry?（瞬态重试事实：attempt/maxAttempts/reason/delayMs，UI 转圈旁文案原料；离开等首字相位即清）**；刻意不含 parts〔表现层事件累积〕与气泡身份〔replacedId/swipeGroupId〕）** + **KernelRetry（2026-11-12：一次瞬态重试的事实四元组，只报事实、文案拼装归 UI）** + **SessionSnapshot（#81 T10.3：view + live + timeline 一次拿全——第二消费者中途接入的起手式；跨进程基线读 core:session 事件日志）**
│   │   └── src/test/java/com/mine/minechat/core/kernel/
│   │       ├── KernelApiTest.kt    · 14 例（runId+RUNNING / **同会话第二次提交（2026-11-13 改断言：busy Send 入会话 inbox 而非内核队列）** / 排队项自动续跑 / 取消在飞 / **取消排队（改断言：inbox 路由项一并摘除）** / 未知 id / 跨会话并行 / turn+step 可见 / RunSource 透传到执行体 / 未装配 executor 可读失败 / **P6：replyId 气泡锚落进在飞态** / **P8：liveFor 回合相位随事实转移且随 run 终局清空（七相位全链）/ 步边界换模上报进内核事件流** / **重试态随事实亮灭（onRetry 落 KernelLive.retry、不改相位；首字到达即清）**；假执行体 = 可闸 TurnExecutor）
│   │       ├── KernelDriverTest.kt · **驱动器续跑 8 例（2026-11-13 单队列改造验收 + 2026-11-14 C1 held 验收）**：busy Send 入 inbox 收口后按 FIFO 续跑不被并发提交插队（插话先于子代理回报 + 来源透传）/ inbox 空才轮到内核队列（Regenerate 不进 inbox）/ 立即档优先于排队档 / 停止当前轮后照常消费队列（程序化取消语义保留）/ await 对路由排队号在续跑完成后兑现 + **C1 三例：cancelSessionAndHold 挂起后收口不自动续跑且排队项留档 / 挂起后 submit 即显式继续恢复消费 / 普通取消（cancelSession）不挂起**——逐轮闸门假执行体记录请求文本与来源
│   │       ├── TurnMachineTest.kt · **P8 T8.1：8 例**（转移表穷举对拍 / 完整回合走查 / FLOW 终态重臂 / 失败重臂 / 非法事实不转移 / 自指返回 false / 工具执行中直达 FAILED / 步0插话回退收段直达 COMPLETED）
│   │       ├── MessageSourceContractTest.kt · RunSource↔MessageSource 镜像契约 2 例（2026-11-04 #68）：每个 RunSource.name.lowercase() 都是合法 MessageSource 字面量 / 每个 MessageSource 常量都有 RunSource 来源——写入侧换算改名即红，杜绝落库字面量与 UI 映射静默失配
│   │       ├── FileKernelStoreTest.kt · 6 例（run+inbox 往返 / 同 runId last-wins / 坏行与半行跳过 / forgetSession 清 run+inbox + **A2 两例（2026-11-14）：inbox parts 全量往返 Document 原样回读 / 存量行无 parts 字段回读 null 走兜底**）
│   │       ├── KernelRecoveryTest.kt · 3 例（未收尾标中断且不起执行 / inbox 只恢复一次 / 新一轮 submit 清中断标记）
│   │       ├── KernelGoalTest.kt · 9 例（goal 读写清除 / forget / FileKernelStore 往返 / null 清除 / shouldContinue 判定 + **E1 四例（2026-11-14）：取消 GOAL 轮 goal 转 STOPPED 本体保留〔HangingExecutor 造在飞轮〕/ 取消非 GOAL 轮不碰 goal / 续跑提交被拒不烧预算 / STOPPED 不再续跑**）
│   │       └── HeadlessTurnTest.kt · 3 例（验收 A：内核+注入 executor 内组真端口+真日志+假网络；正常回合事件序列与快照对齐 / 取消 aborted / 失败 failed；不 import feature）
│   │       └── ServiceTurn 三件（#81 验收 D）：ServiceTurnFakes.kt（仓库族假件：会话/助手/模型/服务商/消息〔线性链近似，appendUser·appendAssistant·regenerate·resetAfter 真实现〕/脚本网络/设置〔只真实现 userProfile〕/内置默认预设回落/世界书/正则/描述/MCP）+ ServiceTurnStack.kt（工具面假件 + FakePresenter〔登记/落库/摘除全记录〕+ buildTurnStack 全栈装配：真 TurnPipelines 四管道 + 真 SendTurnPipeline/SubagentTurnRunner + 真 ChatGenerationRunner/ChatPromptAssembler + 假网络预算 null + getTimelineFn 快照接线）+ ServiceTurnTest.kt 7 例（自持 Send 内核自落用户行经端口落回复 / UI 姿态预办尊重不重落 / 工具轮两步收口回填 Tool part / Regenerate 用户目标清下游重答 / 助手目标原位替换 persistRegenerate / Subagent 真管线自持直落 messageRepo+终局回调 / **信封流与快照（T10.3：先订阅后提交中途接入——seq 单调不重复 + 每 wire 信封编码往返活体校验 + snapshot 终局拿全）**）——不 import 任何 feature.*，内核自持一轮的机器证明
│   │       └── ToolGateEndToEndTest.kt · **`{{hasTool::*}}` 门禁全链端到端 3 例**（2026-11-14，用户质疑「确定这几个宏能用吗」后补的接缝测试）：真 TurnPipelines + SendTurnPipeline + ChatGenerationRunner + ChatPromptAssembler，只假仓储/网络/表现层——① **提示词里声明的工具 ≡ 该次请求体 `tools` 字段**（逐名 `declared == exposed` 对拍，「门禁不会撒谎」的机器证明，需真请求才能验）② 未勾组全塌空不泄漏宏语法 ③ 只开部分组逐条独立开闸（StubToolCatalog 两件、助手只勾一组）。配套：ScriptedStream 增 requests 留档、FakePresets/buildTurnStack 增可选注入、StubTool 只声明不执行；首跑即抓到「助手未绑 presetId ⇒ 落回内置地板 ⇒ 门禁条目没进 prompt」的真接线 bug
│   │       └── wire/               · 协议契约门——KernelWireTest 10 例（事件 14 型往返逐型〔TurnEnded 含 usage 三态〕/ PartsSnapshot 八型 part 往返 / 未知 type·part·kind 容忍 / Send·Regenerate 往返 / Subagent 编码 null / 常量表锁 14 型）
│   │           └── agui/
│   │               └── AguiWireTest.kt · 桥契约门 12 例（逐内核型映射断言 = 方案 §3.2 期望值 / 括号配对与完整流首尾纪律 / 取消显式 outcome / failed 去重与补发 / usage 会计 / 无头事实丢弃 / 入向宽容解析）——方言冻结的机器门
│   ├── flow/                       · 流程编排引擎（#65 M1；Kotlin JVM · 依赖 model+agent，零 Android——headless 可测）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── src/main/java/com/mine/minechat/core/flow/
│   │   │   ├── FlowGraphValidator.kt · 装配期验证器（M3 终局卡后）：空图/重复 id/边端点存在/无边指 START/**无边离开 END**/保留字 id/START 出边恰一条/**终局边规则**（→END 必须是唯一出口 + 无路由标签）/**每节点必须有出口**/**至少一条终局边**/**分支节点规则**（出度>1：非空 route 标签唯一 + 至多一条默认边）/**环检测前置**（DFS 三色；环图常同时缺终局边，报环更准；条件环=M4）/孤岛拒收；失败 = FlowValidationException 可读文案
│   │   │   ├── FlowGraphNormalizer.kt · 旧图兼容 + 特殊节点定位（M3）：`ensureTerminalEdges` 给「无出边的终端节点」补 →END 终局边（已有即跳过）；`ensureSpecialPositions` 首次把起点卡（默认 40,16）与终局卡（内容底部+160）位置写进 payload（已定过原样返回——系统永不自动移动，只有用户拖才变）；`ensureEnd` = 两者串联；纯函数不落库（载入 / mutate 各自调用）
│   │   │   └── FlowEngine.kt · 流程引擎：节点链调度、路由选边、宏与信息结果注入；协作与历史读取由宿主提供。
│   │   │   ├── ParallelInfoStage.kt · 父 run 内结构化并行：并发限额、超时、取消、结果汇聚与失败阻断。
│   │   └── src/test/java/com/mine/minechat/core/flow/
│   │       ├── FlowEngineTest.kt   · 执行链（headless）：顺序链全链（传递统一律+事件序+isFinal 唯一）/ 宏展开（登记簿+flow.input+未命中保留）/ 自定义输入槽覆盖信物 / 历史策略 NONE·FULL / **分支四例**（标记剥离进登记簿·全角冒号命中·无标记回落默认边·无默认边可读失败）
│   │       ├── ParallelInfoStageTest.kt · 并行汇聚、限流、失败保留、取消、超时与结果格式测试。
│   │       └── FlowGraphRulesTest.kt · 装配期规则：空图 / 环（前置报环）/ 孤岛 / 多默认边·标签重复拒收 + 带标签分支合法 / **终局结构六例**（终局边带标签·非唯一出口·节点无出口·无终局边·END 作节点 id·边离开 END）/ **归一化**（补终局边通过验证且幂等）
│   ├── database/                   · Room 持久化（Android library · 依赖 Room + ksp）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（**无 androidTest / 不导出 schema**；无迁移链与 `schemas/`，清库重建是唯一升级路径）
│   │   ├── src/test/java/com/mine/minechat/core/database/DaoBehaviorTest.kt · 消息树真库测试（7 例：pinned/updatedAt 排序、删会话级联、父删级联子树、版本选中切换、时间序、part_index 序、改名置顶）
│   │   ├── src/test/java/com/mine/minechat/core/database/DaoCrudTest.kt · 四件套/配置真库测试（9 例：provider 排序与 max、model 按 provider/wire、assistant 排序、preset/worldbook 整包替换、regex 组计数、引用保序、config_snapshot 按 scope、mcp CRUD）
│   │   ├── AndroidManifest.xml     · 模块清单（Android library）
│   │   └── src/main/java/com/mine/minechat/core/database/
│   │       ├── dao/ConfigSnapshotDao.kt · 配置层表 DAO（v41）：get/observe(scope,owner)/observeByScope/listByScope/upsert(@Upsert, 主键 "<scope>:<ownerId>")/delete/deleteByIds；查询一律带 scope
│   │       ├── entity/ConfigSnapshotEntity.kt · 配置层表实体（v41）：`config_snapshot(id, scope, owner_id, payload, schema_ver, updated_at)` + 唯一索引(scope,owner_id)；payload = SessionConfig 整包 JSON（快照语义不稀疏存）；三层共表共用一份 schema
│   │       ├── db/MineChatDatabase.kt · Room 数据库（17 表 **version=56**（v45 前序 + … + v54 provider 加 `thinking_passback` 列（思考回传开关，2026-11-10）+ v55 model 删 `abilities` 列（能力标签整体退役，2026-11-11）+ **v56 assistant 删九列（nickname/group_only_greetings/main_prompt_override/post_history_instructions/creator_notes/creator/character_version/source/card_tags——卡字段裁剪，2026-11-11），清库重建**），**不导出 schema**；⚠ **八列**带 `@ColumnInfo(defaultValue)` ⇒ 默认值须 ≡ core:model 常量：`model.wire_id`("")、`model.context_tokens`("0")、`model.thinking_config`("")、`model.capability_config`("")、`provider.provider_kind`("MODEL")、`provider.thinking_passback`("1")、`assistant.compress_trigger_percent`("0")、`assistant.compress_keep_percent`("30")；★ 预览期口径：schema 变更 = bump version + 清库重建、**不写迁移**（`fallbackToDestructiveMigration`），详版 design/claude/architecture.md §5.1 末；转正式版前须重建迁移链；RAG 知识库另走独立桶 knowledge.db 见 core/knowledge）
│   │       ├── db/FlowExecutionDatabase.kt · 流程运行独立 Room 库：运行快照与事件，按会话及 run 建索引。
│   │       ├── entity/             · 16 实体
│   │       │   ├── AssistantEntity.kt · 助手实体（列：id/name/avatar/model_id 软引用（无 FK，删模型由 AssistantDao.clearOrphanModelRefs 清悬空）+ 角色卡基础六项（description/personality/scenario/first_message/mes_examples）+ **alternate_greetings JSON 列**（2026-11-11 卡字段裁剪：nickname/group_only_greetings/main_prompt_override/post_history_instructions/creator_notes/creator/character_version/source/card_tags 九列已删）+ background/use_gradient_background/background_opacity 三件 + sort_order/created_at/updated_at；「怎么跑」的配置住 config_snapshot）
│   │       │   ├── ProviderEntity.kt  · 提供商实体（单份 base_url/path + type/apiKey/enabled/sort_order + **thinking_passback（2026-11-10 思考回传开关，默认 1）**——格式创建即定型；**api_key 列存密文 `enc:v1:`**，域模型由 ApiKeyCipher 解密；**provider_kind 列存 MODEL/VOICE**，默认 MODEL，语音仓显式写 VOICE）
│   │       │   ├── ModelEntity.kt     · 模型实体（id=UUID 主键（存量行=旧 wire 名保留）+ wire_id 请求用模型名列 + provider_id FK + **thinking_config 模型级思考 JSON 列（空串=跟随 provider type 默认）** + **temperature / top_p 模型级采样双件列（v49，#70 D11；null=关闭不进请求体）** + **capability_config 能力参数 JSON 列（TTS/ASR/未来 IMAGE·VIDEO；空串=无，禁止放密钥）** + context_tokens 模型级上下文窗口列（DEFAULT 0=未手填；消费侧回落 `DEFAULT_CONTEXT_TOKENS` 262000；⚠ 本列声明了 @ColumnInfo(defaultValue)，导出 schema 带 DEFAULT 且 Room 校验真比较））
│   │       │   ├── SessionEntity.kt   · 会话实体（assistant FK CASCADE + parent_session_id 直接父索引 + origin_message_id 出生锚〔故意无 FK——孤儿由扫除口清〕+ config 可空 TEXT〔#47 v38 会话配置快照 JSON：创建瞬间定型冻结、null=新聊天未落库态〕+ **session_type TEXT（MAIN/SUBAGENT）与 depth INTEGER（主 0、直接子 1）**；id 完整 UUID v4、无前缀）
│   │       │   ├── MessageEntity.kt   · 消息（★树节点：parent/swipe/version；prompt/completion/cached 三列 2026-10-17 语义升级「末轮快照→本次生成累计」+ last_prompt/last_completion/last_cached 三列 = 最后一轮真实 usage〔2026-10-22 上下文环〕+ stats_* 五任务级统计列〔请求数/模型·工具耗时/TTFT 和与计数，v29〕+ **source 消息来源列**〔v48，2026-11-04：MessageSource 小写字面量，null=旧行→读侧回落 user〕）
│   │       │   ├── MessagePartEntity.kt · 消息分片实体（folded_from_id/folded_to_id 两可空列仅 type='summary' 有值；**tool_call_id 仅 type='tool'（服务商原样调用 id，跨任务回传配对键）/ signature 仅 type='thinking'（Claude 思考块加密签名，2026-10-28 B 轮补列，清库 v43）**；type 是 TEXT 自由字面量⇒新增取值不改 schema，字面量契约由 MessagePartTypeContractTest 钉住——防止回读静默丢分片的唯一护栏）
│   │       │   ├── McpServerEntity.kt · MCP 服务器实体（transport/url/command/args/headersJson/enabled/sort_order；**args = JSON 数组列**——参数自由文本可含逗号，旧逗号拼接读侧宽容兼容，2026-11-03）
│   │       │   ├── FlowEntity.kt  · 流程图表 `flow`（#65 M0，v46：id 主键 + payload=FlowGraph 整包 JSON 单列单一真相 + created_at/updated_at 投影；坏 JSON 读侧回 null 记 W）
│   │       │   ├── AutomationEntity.kt · 自动化两表实体（automation_tasks **v53**：triggers_json **数组**多态序列化 + anchor/execution 两值列 + **三件套三列 model_id/preset_id/tool_groups_json** + 观测面 nextFireAt/lastRunAt/runCount/consecutiveMisses；**return_policy 列随 v53 清库退役**；automation_runs：sessionId/status/usage 两列）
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
│   │       │   ├── SessionDao.kt    · 会话 DAO（observeByAssistant 按 session_type='MAIN' 过滤侧边栏 / **observeAllMain（v2：全部主会话——自动化「指定会话」锚选择器）+ mainSessionIds（v2：Rounds 冷启补评逐会话扫描）** / **observeChildren 收口只列 SUBAGENT（2026-11-09 面板分家）** / **沉淀会话三查询：observeMemoryChildren（会话域）/ observeGlobalMemorySessions（全局域，builtin_system 名下）/ observeMemorySessionsOfAssistant（助手域源会话并集）** / childIds 按 parent_session_id + SUBAGENT / **idsByAssistant（2026-11-03 删助手前收集会话清单）** / sweepOrphanChildren 按 session_type='SUBAGENT' 扫锚悬空行 / upsert / touch / delete + **subtreeIds（WITH RECURSIVE 取根+全部后代，删会话连子代理/孙代一起删；parent_session_id 是软引用无 FK，2026-10-31）** / latestWithMessages（删除回退：EXISTS message 判真实对话 + 置顶/活跃序取首条））
│   │       │   ├── MessageDao.kt    · 消息 DAO（树·版本查询 + hasAnyInSession 会话空判定 + **insertAll 批量插入（2026-11-09 分叉/fork 事务体：整批新行一次落库，id 均为调用方重铸）** + loadHomeUsageSnapshot 主页统计单遍聚合（口径 → design/功能/主页统计/方案.md；⚠ role 过滤值由调用侧传 ChatRole.User.name 不写字面量）+ reparentChildren 孩子整体改挂（⚠ 只准在 newParentId 行尚不存在时调用，否则新行自环⇒下游从时间线静默消失）+ HomeUsageSnapshot 投影类）
│   │       │   ├── MessagePartDao.kt · 消息分片 DAO（getByMessage/getBySession；⚠ getBySession 锁定 INNER JOIN message：禁改 IN(:ids)（999 变量上限）与 IN(SELECT…)（退化 SCAN），改前须 EXPLAIN 验证；loadUsageAggRows 按 type×助手聚合（⚠ 图片/文件行 byteTotal 是 path 串长度须忽略）；loadAllAttachmentPaths 清扫引用集（⚠ 须单表无 JOIN 防误删孤儿）；**isAttachmentReferenced 引用守卫 EXISTS 查询（#84，同律单表无 JOIN）**）
│   │       │   ├── McpServerDao.kt  · MCP 服务器 DAO（observeAll/getById/upsert/delete）
│   │       │   ├── FlowDao.kt     · 流程图 DAO（#65 M0：observeAll 更新时间倒序/getById/upsert/deleteById）
│   │       │   ├── AutomationDao.kt · 自动化 DAO（AutomationTaskDao：observeAll/getById/getEnabled/upsert/delete 拒 SYSTEM/updateObservation；AutomationRunDao：insert/runsOf 倒序限量/clearByTask/deleteExpiredBefore TTL）
│   │       │   ├── PresetDao.kt     · 预设 DAO（头+明细聚合：observeAll/getById/getEntries/replacePreset 事务重建明细）
│   │       │   ├── WorldBookDao.kt  · 世界书 DAO（头+明细聚合：observeGlobal/getById/getByIds/getByOwner（创建序，组装+ensurePrivateBook 用）/getEntries/replaceWorldBook 事务，无 observeByOwner）
│   │       │   ├── RegexScriptDao.kt · 正则 DAO（observeGlobal/observeByOwner/observeByPreset/observeByGroup（管理 UI 反应式）/getByPreset（组装·导出一次性取）/getById/getByIds/getByOwner/upsert/deleteById/deleteByGroupId（删组级联））
│   │       │   ├── RegexGroupDao.kt · 全局正则组 DAO（observeAll + observeGroupCounts（GROUP BY 聚合流）双流星库层 combine / countScripts / getById / upsert / deleteById + GroupScriptCount 投影）
│   │       │   └── AssistantRefDao.kt · 助手全局引用 DAO（两张连接表 assistant_world_book/assistant_regex_script：get/replace WorldBookRefs + RegexScriptRefs 事务）
│   │       └── di/DatabaseModule.kt · databaseModule：Room 实例 + **16 DAO 单例（provider/model/assistant/session/configSnapshot/flow/message/messagePart/mcpServer/preset/worldBook/regexScript/regexGroup/assistantRef/automationTask/automationRun）**；★ 清库兜底 `fallbackToDestructiveMigration(dropAllTables=true)`、无迁移链——口径详版 design/claude/architecture.md §5.1 末；⚠ **新 DAO 必须在此注册**——Koin 运行时图不编译期校验，漏注册 = 首次取用即崩（flowDao 漏注册真机实证 2026-11-02；automationTask/Run 两 DAO 漏注册真机实证 2026-11-08，连 bootstrap 崩溃循环）
│   ├── datastore/                  · DataStore 设置（Android library · 依赖 core:model）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── AndroidManifest.xml     · 模块清单（Android library）
│   │   ├── src/main/java/com/mine/minechat/core/datastore/
│   │   │   ├── AutomationRoundsStore.kt · 按任务与会话持久化轮次游标，原子领取批次。
│   │   │   ├── SettingsDataStore.kt · 个性化设置底层读写（颜色模式/主题/动态颜色/自定义主题 JSON + 特效 5 键 + 用户档案 3 键 + 字体组 1 键 + 崩溃日志开关 1 键；偏好域 2026-10-14 拆至 PreferenceSettingsDataStore；themeSettings/userProfile 每次发射顺写各自 SP 镜像 + 同名 Snapshot() 首帧同步快照；effectSettings 顺写 effect 镜像 + effectSettingsSnapshot()——毛玻璃/涌动/侧边栏重进首帧不闪默认态）
│   │   │   ├── PreferenceSettingsDataStore.kt · 偏好开关域底层读写（十六键自成一体拆出：markdown/latex/mermaid/html/rich_html/auto_scroll/haptic/nav_button/restore_last_session/user_avatar/message_bubble/assistant_header/date_time/token_stats/fold_thinking/http_body + 流 + 十六 setter；preferenceSettings 每次发射顺写偏好 SP 镜像 + preferenceSettingsSnapshot() 首帧同步快照——根治重进首帧富路由两门误判「关」闪源码卡；与 SettingsDataStore 共用同一 settings DataStore 实例；restore_last_session setter 顺写启动镜像）
│   │   │   ├── PreferenceMirror.kt · 偏好开关十六键 SP 镜像（internal，preference_mirror：write 随偏好流发射顺写 + snapshot 同步读出；供 ChatScreenData 的 initialValue——双击往返重进时 mermaid/richHtml 不再以默认「关」起步把 html/mermaid 围栏闪成一帧源码卡再翻快照卡〔真机取证路由双判 3/3〕；DataStore 仍为唯一权威源，镜像失效最坏 = 闪一帧等同旧行为）
│   │   │   ├── EffectMirror.kt · 特效五键 SP 镜像（internal，effect_mirror：avatar_surge/message_animation/glass_blur/sidebar_mode/chat_header_style；write 随特效流发射顺写 + snapshot 同步读出；供 Chat 首帧 initialValue 零闪默认态——顶栏布局键位 2026-10-24 新增，否则重进首帧会闪一帧简洁/普通错档）
│   │   │   ├── ThemeMirror.kt · 主题四键 SharedPreferences 镜像（internal，theme_mirror 微型 SP 文件：write 随主题流发射顺写 + snapshot 同步读出供 MainActivity 首帧 initialValue——根治「先默认主题 1-2 秒后闪切」；DataStore 仍为唯一权威源，镜像失效最坏 = 闪一帧等同旧行为）
│   │   │   ├── ProfileMirror.kt · 用户档案三键 SP 镜像（internal，profile_mirror：名称/头像/设定；write 随 userProfile 流发射顺写 + snapshot 同步读出；供头像共享元素两端与聊天页用户头做 initialValue——根治转场首帧飞兜底首字母「M」〔overlay 画的是目标端冷组合首帧〕；DataStore 仍为唯一权威源，镜像失效最坏 = 闪一帧等同旧行为）
│   │   │   ├── StartupMirror.kt · 启动指针四键 SP 镜像（internal，startup_mirror：模型/助手/会话三指针 + restoreLastSession 开关；写入=指针落盘处顺写 + Bootstrap 每次冷启权威回填；供 ChatSelection 构造期同步读首帧预填，镜像失效最坏=退回异步路径；writeAssistantAndSession 助手+会话两键单次提交，防「新助手+旧会话」错配）
│   │   │   ├── SelectionDataStore.kt · 选中态底层读写（模型/助手/会话指针 3 键重启恢复；三 set 顺写启动镜像 + startupSnapshot()/syncStartupMirror() 镜像两口；setAssistantAndSession = 一次镜像提交 + 一次 edit{} 写双键 ⇒ DataStore 与 SP 镜像双双原子）
│   │   │   ├── ToolDescriptionDataStore.kt · 工具描述覆盖底层读写（工具名→描述 JSON 落盘 1 键）
│   │   │   ├── SessionPermissionDataStore.kt · 计划模式会话 ID 集合
│   │   │   ├── ToolSettingsDataStore.kt · 工具级配置 DataStore 底层（一个工具组一类 key）：hanime_cookie / mcp_long_task_servers；D7 两键（disabled_tool_names / resident_extra_tool_names）随轴退役，残值不读不写
│   │   │   └── di/DataStoreModule.kt · dataStoreModule：五个 DataStore 实例单例（settings 常规域 + settings 偏好域拆分单例 + selection + tool_descriptions + tool_settings；语音配置已迁入主库，不再有 voice DataStore）
│   │   └── src/test/java/com/mine/minechat/core/datastore/AutomationRoundsStoreTest.kt · 任务与会话隔离、余量、持久化及并发领取契约。
│   ├── network/                    · 网络（Android library · 依赖 core:domain + core:model）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── AndroidManifest.xml     · 模块清单（Android library）
│   │   ├── src/main/java/com/mine/minechat/core/network/
│   │   │   ├── util/JsonOrNull.kt  · null-safe JSON 取值助手（jsonObjectOrNull/jsonArrayOrNull/jsonPrimitiveOrNull）
│   │   │   ├── util/MergeJson.kt   · JsonObject.deepMerge 深度合并（overlay 的 JsonNull 键=从基体摘除，**嵌套层递归摘除**：嵌套对象先自清一遍，清空后连父键一并摘〔`{"thinkingConfig":{}}` 无意义不发〕；两侧同为对象递归合并、标量覆盖；供三协议 wire 体注入 extraBody 思考配置（**2026-10-26 合并前先 `withoutReservedKeys` 封口**：`stream`/`stream_options`/`model`/`messages` 属请求骨架，用户模板不得改写——否则模板写 `stream:false` 会让 SSE 解析静默挂到看门狗判死；回归 `ExtraBodyReservedKeyTest`）——Gemini 默认档的 `thinkingLevel: null` 靠它整个不发）
│   │   │   ├── chat/ChatRequestMedia.kt · 图片输入能力过滤与占位、请求级 MP4 容量限制、最新用户轮优先与 Base64 编码
│   │   │   ├── chat/ChatStreamFormat.kt · 流式协议抽象（internal interface：buildRequest/accumulateToolCalls/parseDelta/parseUsage/marksStreamEnd（本轮语义结束哨兵，默认 false——Claude 走 message_stop 不需实现）+ 共享助手 streamJson/ToolCallAcc 累加器（含 **thoughtSignature** 槽——Gemini part 级签名，其余协议恒 null）/图片编码/URL 拼接）
│   │   │   ├── chat/DeltaContentParsers.kt · 各 wire 格式 delta 内容路由（思考+正文分流）**唯一权威源**（2026-11-06 自三 format 拆出，按接口格式分节；新变体 = 加一条探测 + 一条样本单测）——**Chat Completions**（openAiDeltaEvents）：reasoning_content→reasoning 兄弟字段按序探测 + content 形状分流（字符串=正文；数组=Mistral 块列表：thinking 块取 thinking[].text、text 块取 text、未知块跳过，过渡帧思考块与正文块同帧保序）；**Responses**（openAiResponsesThinkingDelta）：reasoning_summary_text/reasoning_text.delta 事件 type 收口，非思考事件返 null 交回格式侧继续分派；**Gemini**（geminiPartEvents）：part 级路由——thought 字符串形（3 系）即思考、thought 布尔形（2.5）text 即思考、无 thought 的 text 是正文；**Claude 不在本表**（思考是块通道，权威源在 ClaudeStreamFormat.accumulateNativeBlocks + claudeNativeBlockOf，签名须原样回传）；Gemini ThinkProbe 取证日志与辅助函数随路由迁入本文件（TODO(debug) 结案后删）
│   │   │   ├── chat/ChatMediaUrls.kt · 已授权端点的图片短链请求组装。
│   │   │   ├── chat/OpenAiStreamFormat.kt · OpenAI 兼容 SSE 实现（地址与鉴权走 `transport/Endpoint` + `transport/Auth`（Bearer）；请求体/tools function 包装/tool_calls 分片累积/usage 含缓存命中/finish_reason 结束哨兵 marksStreamEnd（正则匹配，不为热点路径加 JSON 解析）；**assistant 历史行思考回传开时带 reasoning_content（纯文本轮与工具轮两形态，2026-11-10）**；delta→事件委托 DeltaContentParsers（含 Mistral content 数组块）；请求体尾部 deepMerge extraBody）
│   │   │   ├── chat/OpenAiResponsesStreamFormat.kt · OpenAI **Responses API**（`POST /responses`，2026-10-31）：请求体专有骨架（`input[]` 平铺项 / 扁平 tools（name 与 type 同级）/ `store:false` 无状态全量回放 / `max_output_tokens` / 顶部 `reasoning` 由思考模板注入）；input 映射——system·user 文本或 `input_text`+`input_image` 数组、assistant 文本独立消息项 + 每个工具调用拆成 `function_call` 项（call_id/name/arguments）、工具结果 `function_call_output`；流式——思考事件先走 DeltaContentParsers（`response.reasoning_summary_text.delta`/`reasoning_text.delta`→思考）、`response.output_text.delta`→正文、`response.completed`/`incomplete`→Done（无 `[DONE]` 哨兵）、`error`/`response.failed`→Failed；工具调用按 `output_index` 归并（output_item.added 起槽 → function_call_arguments.delta 拼参 → done 的整串覆盖分片）；usage 取 `response.usage.input_tokens/output_tokens/input_tokens_details.cached_tokens`
│   │   │   ├── chat/ClaudeBetaHeaders.kt · Claude **思考类 beta 能力 ⇒ `anthropic-beta` 头**的配对推导（2026-10-13）。官方把「前缀绑定」与「进度更新摘要」做成**字段 + beta 头成对**（缺头即 400 `That setting requires the \`thinking-binding-controls-2026-08-01\` value in the \`anthropic-beta\` header.`），而本项目思考配置是**用户自由书写的 JSON 模板**、没有「头」这个编辑面 ⇒ 用户照文档写对字段也必 400；此处把配对一处收口：模板真用了 `thinking.block_binding`（且非 null）→ 加 `thinking-binding-controls-2026-08-01`，`thinking.display == "updates"` → 加 `thinking-display-updates-2026-08-18`，两者并存逗号合并，**都不需要则一个头都不发**（不改多数用户的请求形状）。⚠ 实测边界：Merge 网关**不透传该头**（用「必须带头否则 400」的 `display:"updates"` 判别：无头亦 200、bogus 值亦 200）⇒ 配对逻辑**只有文档依据、未能端到端验证**
│   │   │   ├── chat/ClaudeStreamFormat.kt · Claude SSE 协议实现（鉴权走 `transport/Auth`：x-api-key + anthropic-version，**版本号常量已收口**（此前与本模块 model 侧双写字面量，升版漏改即「聊天通、取模型列表 400」）+ **按需 anthropic-beta**（见 ClaudeBetaHeaders；只有模板用了 `block_binding`/`display:updates` 才发，默认不发；它读请求体故留本能力不进 Auth）/system 顶层 + tool_use·tool_result 块/content_block delta 累积/message_delta usage；请求体尾部 deepMerge extraBody——Claude 那份模板注入 `thinking:{type:adaptive,display:summarized}` + `output_config.effort`）；**思考块往返**（2026-10-13，官方硬要求：工具回环内 assistant 的 thinking/redacted_thinking 块必须**原样**回传，重建或丢弃即 400）——收侧 accumulateNativeBlocks 三段式拼块（`content_block_start` 起块 → `thinking_delta` 拼文本 → `signature_delta` 给签名；redacted_thinking 的密文在 start 的 `data` 一次性给全）+ accumulateBlockOrder 按 index 记块序（**先判 delta 类型再落槽**：正文的 `text_delta` 同样带 index，先 getOrPut 会白建 type=null 空槽——2026-10-13 真实流回放发现）；发侧 content 组装与封块逻辑见 ClaudeContentBlocks.kt；块只取 `protocol == Claude` 那一份防串味）
│   │   │   ├── chat/NativeSearchStream.kt · 三家内置搜索活动与引用归一
│   │   │   ├── chat/ClaudeSearchBlocks.kt · Claude 搜索原生块累积与暂停判定
│   │   │   ├── search/WebSearchClient.kt · 五家独立搜索 API 网络适配
│   │   │   ├── chat/GeminiStreamFormat.kt · Gemini SSE 实现（端点 = `transport/Endpoint` 的 baseUrl/path 再拼 `/{model}:streamGenerateContent?alt=sse`——模型名进路径与 alt 开关属协议语义留本能力；鉴权走 `transport/Auth` 的 x-goog-api-key/functionCall·functionResponse/thought 思考解析（2.5 标志位·3 字符串，part 路由委托 DeltaContentParsers）/**thoughtSignature 往返 + 占位值兜底**（与 functionCall 同级挂 part 上，Gemini 3 对当前 turn 内每个 FC 强制校验、漏传 400；**真机实证并行时仅第一个 FC 带签名、第二个无**——收侧两遍扫描：先摘无 FC 部件捎带的孤儿签名〔**真机实证流式末行形态即 `{"text":"","thoughtSignature":"…"}`**，签名确实落在空 text 部件上〕，再建 FC 槽位内联归属，孤儿只在无内联签名时回填首个缺签名者，防并行错配；发侧原样写回该 part；**gemini-3 系真签名缺失时给首个 FC 补 `skip_thought_signature_validator`**〔官方跳过校验魔法串，照 ST prompt-converters.js:574；**真机实证：缺签名 400、换占位值 200**；且乱填非 base64 串同样 400（`Base64 decoding failed`），该魔法串本身合法 base64 故可用；2.5 系签名可选故不补，后续并行 FC 不补——不越界伪造〕；带工具调用的 model 消息**先回填同轮正文 text part 再排 FC**，原先正文被静默丢弃）/usageMetadata/finishReason 结束哨兵 marksStreamEnd（Gemini 从不发 [DONE]；**真机实证流式含 finishReason、不含 [DONE]**）；**工具结果消息 role 必须是 `user`**（真机实证：写 `function` 即 400 `Role 'function' is not supported`），`functionResponse.name` 必须是**函数名**（真机实证：空名即 400 `function_response.name: Name cannot be empty.`；不能拿调用 id 充数，故读 `PromptMessage.toolName` 而非 toolCallId）；尾部 deepMerge extraBody——Gemini 那份模板注入 `generationConfig.thinkingConfig.{thinkingLevel,includeThoughts}`，默认档的 null 由递归摘键吃掉；⚠ 顶层出现未定义字段即被 proto-JSON 解析器 400 硬拒，故请求侧必须按协议取配置）
│   │   │   ├── chat/ChatStreamRepositoryImpl.kt · 流式客户端主干（OkHttp + data: 行循环 + formatOf(ProviderType) 四协议归一 + 非 2xx→可读文案委托 `transport/HttpFailure`（保留本包 internal 别名 httpFailureMessage，主干与既有测试零改动）；**停滞阈值可注入**（构造两参数 `idleTimeoutBeforeFirstByteSeconds`/`idleTimeoutStreamingSeconds`，默认 120s/60s = 生产值，零变化；注入小值才可在单测里验证「首字节前宽、进流后收窄」的状态机）；取消感知：看门狗协程 awaitCancellation→finally call.cancel()（invokeOnCompletion(onCancelling) 是 Internal API 被拒），阻塞读被唤醒抛的 IOException 在 Job 已取消时收敛为 CancellationException，循环内 ensureActive 兜心跳行无挂起点；停滞看门狗：读超时=字节间隔语义，首字节前 120s、首行后 60s，超时经 InterruptedIOException 中断收尾（**抛异常交上层中断，不发 Failed**）；sawEndSentinel 记 [DONE]/marksStreamEnd，只记不收流；流尾三分：解析器已结/哨兵或工具齐→补 Done/都无→Failed；**流尾还发协议专有块与块序**——accumulateNativeBlocks 收齐后经 claudeNativeBlockOf 封块发 NativeBlockReceived（**无签名者丢弃**〔回传无意义且会 400〕），accumulateBlockOrder 按 **index 升序**还原块位次发 ContentOrder；两者都**先于 Done** 发出，以便下一轮已持有块与序）
│   │   │   ├── chat/ClaudeContentBlocks.kt · Claude assistant content 组装（自 ClaudeStreamFormat 拆出，2026-10-13）。**块序保真**（claudeAssistantContent）：按 `PromptMessage.blockOrder` 原样回放块序列，**禁止按类型分组输出**——`text, thinking, tool_use` 这类交错回合下分组会改写成 `thinking, text, tool_use`，即官方明禁的「rearrange」⇒ 400；blockOrder 为空（历史消息/非流式/OpenAI·Gemini 侧构造）时退回「专有块→正文→工具」（Claude 典型产出序，先思考再说话再调工具）；回放用**按类游标**推进（同类块相对序由各自列表追加序天然保序，故粗粒度 kind 序列足以精确还原）；**兜底：顺序表未覆盖的尾块仍发出**（否则即「partially drop」，同样违规）。**封块**（claudeNativeBlockOf）：收→存→发链路中间那一环，单独成函数才可测（收侧字段对、发侧透传对，但中间重建 payload 写错键名/漏字段，两头测试都发现不了）；两种块形态不可混用——`thinking`→`{type,thinking,signature}`、`redacted_thinking`→`{type,data}`（密文在 data，无 signature/thinking 键）；无签名返回 null
│   │   │   ├── chat/ImageEncoder.kt · 图片→base64（GIF 原样，其余 Exif 归一 + JPEG q85，maxDimension 10000/maxPixels 16M；GIF 判定改走统一判定层 FileMagic〔2026-11-13 私有 guessMimeType 退役，魔数表单一权威〕；urlToFile 经 AttachmentPaths.localPathOf 解码——裸剥前缀会让转义扩展名图片静默不进请求）
│   │   │   ├── model/RemoteModelRepositoryImpl.kt · 远端模型目录（/models 四协议解析；**OpenAI 与 OpenAIResponses 共用同一目录****鉴权走 `transport/Auth`（OpenAI/Claude/Gemini 三套头收口，原与 chat 侧双写的 anthropic-version 已归一）**；产未持久化形态 ModelInfo：id=''、wireId=wire 名、type=按 wire 名启发式定型〔含 embed→嵌入 / rerank→重排 / image→生图 / 其余→聊天，大小写不敏感，catalogModel 单点〕，主键由 upsert 查重铸造；带 ModelListCache 结果缓存（TTL 300s/cap 8，键=提供商+配置指纹），forceRefresh 只给 UI 刷新按钮；失败不写缓存不回退过期值）
│   │   │   ├── model/ModelListCache.kt · 模型目录进程内缓存（TTL 过期 + 条数封顶（先清过期、仍满丢取得最早一条）+ ConcurrentHashMap 承并发调用；时钟可注入纯 JVM 测，5 条单测）
│   │   │   ├── http/HttpClients.kt · 全应用唯一 OkHttp 装配点（base = ConnectionPool(5,5,MINUTES) + NetworkDebugInterceptor + connect 30s/write 30s/read 60s 兜底；derived(readTimeoutSeconds){…} 经 newBuilder() 派生（共享池与 Dispatcher 只覆写读超时——读超时强制逐站点声明）；core:tools/Coil 按 OkHttpClient 类型取 base 自行派生（无编译期依赖））
│   │   │   ├── embedding/EmbeddingRepositoryImpl.kt · 文本嵌入客户端（RAG，拍板 5 一期仅 OpenAI 兼容 POST {base}/embeddings：{model, input[], dimensions?}——null 不写键；地址与鉴权走 `transport/Endpoint` + `transport/Auth`，私有 baseUrl/post 已删；data[] 按 index 排序保序；读超时 60s；非 2xx/非 JSON 抛友好异常，错误前缀由 label 参数给）
│   │   │   ├── embedding/RerankRepositoryImpl.kt · 排序精排客户端（POST {base}/rerank：Jina/SiliconFlow 同款 {model, query, documents, top_n}；地址与鉴权同嵌入走 `transport`；results[] 按 relevance_score 降序；失败抛异常=调用方降级纯向量，不配置零调用）
│   │   │   ├── imagegen/StreamingImagePayload.kt · 增量读取生图 JSON 和解码流。
│   │   │   ├── media/R2Client.kt · R2 SigV4 预签名、桶连接验证及条件上传。
│   │   │   ├── media/MediaGatewayClient.kt · 版本 1 媒体网关的认证 HTTP 客户端。
│   │   │   ├── imagegen/ImageGenerationRepositoryImpl.kt · 生图客户端（2026-10-18 图片生成 M1，POST {base}/images/generations：地址与鉴权走 `transport/Endpoint` + `transport/Auth`，私有 baseUrl 已删；请求体恒两键 {model,prompt}——最小请求=最大兼容不发 size/n/response_format；双形双载体解析 parseImagePayload 纯函数：OpenAI data[].b64_json|url + SiliconFlow images[].url，多张防御收首、b64 优先 url；url 载体经同一 client GET 下载为字节（签名 URL 有时效，拿到字节才算成功）；读超时 120s（生图 5~60s 常态）；非 2xx/缺字段/解码失败抛可读异常——错误文本会进模型可见面）
│   │   │   ├── voice/TtsRepositoryImpl.kt · 语音合成 HTTP 客户端。MiMo SSE 逐块交付 PCM，取消时关闭请求。
│   │   │   ├── voice/AsrRepositoryImpl.kt · 语音转写 HTTP 客户端，按协议构造请求并读取整段结果，可取消在途调用。
│   │   │   ├── voice/AsrRequestShape.kt · 语音识别请求体分派，包含 multipart 与多模态 JSON 构造。
│   │   │   ├── voice/NativeAsrFormats.kt · DeepSeek WAV 限额与 multipart、豆包业务结果、阶跃 SSE 结果及两家 Base64 报文。
│   │   │   ├── voice/TtsWireRequest.kt · 按 TTS 协议构造鉴权、地址和请求，MiMo 按模式设置 stream 与音频格式。
│   │   │   ├── voice/MiMoPcmStream.kt · MiMo SSE 音频块解码、完成与提前断开检测。
│   │   │   ├── voice/TtsAudioResponse.kt · MiniMax 十六进制、Qwen 下载请求与豆包音频分帧解析。
│   │   │   ├── voice/TtsWave.kt · 校验 RIFF WAV 的分块和音频长度，并补齐流式未知长度头。
│   │   │   ├── debug/NetworkLogStore.kt · 网络抓包内存存储（StateFlow 环形缓冲：条数 50 + **正文总字符预算 800 万**双闸，`trimNetworkLogs` 纯函数从最旧挤且至少留 1 条；`bodyCharsOf` = 请求体 + 响应体**共用同一本账**——响应体接线不放开总预算，只挤出更旧的条目）
│   │   │   ├── debug/NetworkDebugInterceptor.kt · HTTP 抓包拦截器。遮盖敏感头，语音识别请求只记元数据。
│   │   │   ├── debug/ResponseCapture.kt · 响应体三通管（`CapturingResponseBody`：下游读多少抄多少、不额外读不阻塞、不改时序；UTF-8 安全切片〔跨 TCP 包切断的中文不花〕；250ms 合并回写、EOF/close/取消/异常四条路径都定稿；超 50 万字符截断但**字节继续计数**；`isTextualContentType` 文本白名单 text/·JSON·ndjson·form·XML，缺 Content-Type 按文本采）
│   │   │   ├── codec/stream/SseFrameDecoder.kt · SSE **帧级**解码纯函数（`String(一行) → SseFrame`：Data〔已剥 data: 前缀并 trim〕/ Done〔[DONE] 哨兵〕/ Ignore〔event: 行·注释·空行·空载荷〕）。**只做帧，不碰业务**——parseDelta/parseUsage/结束判定留能力层；**也不碰传输**——readUtf8Line/timeout 收窄/ensureActive 留在 ChatStreamRepositoryImpl 循环（三者耦合，抽走即破）。Ignore 刻意不细分：四类在消费方行为一致（跳过），「注释行=链路活着」属传输层判定。当前唯一消费方 = chat 流式；预期第二消费方 = 语音流式 TTS
│   │   │   └── transport/          · 传输层三件（全能力共用，见 design/功能/网络传输层模块化/方案.md）
│   │   │       ├── Endpoint.kt · 端点解析唯一收口：baseUrl（配置优先/类型默认兜底/去尾斜杠）+ path（去头斜杠）+ url 组合；口径 = 基址去尾、路径去头，拼接处恰好一个斜杠。协议专有拼法（Gemini 模型名进路径 + ?alt=sse）留能力侧不做
│   │   │       ├── Auth.kt · 鉴权头唯一收口：OpenAI / OpenAIResponses→Bearer / Claude→x-api-key + anthropic-version（ANTHROPIC_VERSION 常量唯一权威）/ Google→x-goog-api-key；密钥一律 trim（未 trim 时官方回 401 且报错不提空白）。**不处理条件头**（Claude 的 anthropic-beta 取决于请求体，留 ClaudeBetaHeaders）、不管取消/超时/重试
│   │   │       └── HttpFailure.kt · 非 2xx → 用户可读文案唯一落点（400/401/403/404/429/5xx 各给可行动提示，未知码回退「请求失败（码）」；原始响应体细节归抓包页——响应体采集接线后这句才真正成立）
│   │   │   └── di/NetworkModule.kt · networkModule：HttpClients（共享 OkHttp）+ single<OkHttpClient>（= HttpClients.base，供 core:tools/Coil 按类型取）+ ChatStreamRepository + RemoteModelRepository + EmbeddingRepository/RerankRepository（RAG 嵌入/精排）+ ImageGenerationRepository（生图）+ NetworkLogStore/NetworkLogRepository/NetworkDebugInterceptor/HttpCaptureGate（抓包采集与响应体开关闸）绑定
│   │   └── src/test/java/com/mine/minechat/core/network/
│   │       ├── chat/ChatStreamCancelTest.kt · 停止按钮取消感知回归 2 例（本地 ServerSocket 假服务端）：零字节静默期取消→看门狗协程立即 call.cancel() 关 socket（服务端 3s 内观测断连；独立 SupervisorJob scope 防僵尸收流协程拖垮断言）/有心跳无 data 行取消→ensureActive 下一行即抛 CancellationException（修前无挂起点僵死到看门狗）
│   │       ├── chat/ChatStreamTimeoutNarrowingTest.kt · **停滞阈值收窄**回归 1 例：宽 5s/窄 1s，服务端发一行后永久静默 ⇒ 断言耗时 <3.5s（收窄生效≈1s / 未生效≈5s）+ 必须抛 IOException。钉的是「首字节前宽、进流后收窄」这条无结构约束的状态机（漏写即退化为断流干等两分钟，而所有既有测试都在数据到达后立刻结束故不会红）。契约要点：静默超时**抛 IO 异常交上层中断**，不发 Failed（Failed 专用于「自然结束但缺标记」）
│   │       ├── chat/ChatVideoRequestTest.kt · 视频请求体回归，覆盖百炼、方舟、Gemini、换端点失效、超限和图片能力
│   │       ├── chat/NativeWebSearchTest.kt · 内置搜索声明、引用与 Claude 块契约
│   │       ├── search/WebSearchClientTest.kt · 五家独立 API 请求和结果契约
│   │       ├── chat/OpenAiResponsesStreamFormatTest.kt · Responses 协议契约 **15 例**（纯 JVM）：端点 /responses + Bearer trim / 请求体 identity（input 而非 messages、store=false、max_output_tokens、temperature）/ 纯文本与 system 消息映射 / assistant 文本+工具调用拆项 / 工具结果 function_call_output / 扁平工具声明 / 思考模板合并与默认档整键摘除 / 正文与思考事件 / completed 即结束 / 两种错误形态 / usage 字段 / 工具调用分片归并 / done 整串覆盖
│   │       ├── chat/DeltaContentParsersTest.kt · delta 内容路由注册表契约 **16 例**（2026-11-06 拆出配套）：CC 兄弟字段探测（reasoning_content 优先/reasoning 兜底/思考正文同帧思考先发）/content 字符串与空串/Mistral 三形（思考帧取 thinking[].text·过渡帧思考块与正文块同帧保序·未知块与非对象元素跳过）/content 缺省与 null/Responses 两思考事件与非思考事件返 null·空增量返空表/Gemini thought 字符串形·布尔形·false 形·text 缺省/两 format 整帧委托接线各 1 例
│   │       ├── chat/ChatStreamTruncationTest.kt · **半路 EOF 截断**回归 2 例（互为对照，只差一个结束标记）：有正文+EOF+无标记 ⇒ 正文增量照常到达 + `Failed("…提前断开…")` + **不得有 Done**（补 Done 会让上层把半句话当完整回复落库、计入统计、继续下一轮）；同正文 + 一个 `finish_reason` 非空 chunk ⇒ `Done` 不报错。⚠ 夹具坑：裸 ServerSocket 写完立刻 close 发 **RST 而非 FIN**，客户端已读字节被内核丢弃（实测一个 TextDelta 都没有）⇒ 写完须留 300ms 再关
│   │       ├── codec/stream/SseFrameDecoderTest.kt · SSE 帧解码纯函数单测 5 例（帧层的边缘情况不再需要 ServerSocket 重夹具）：标准 data 行解出载荷并 trim（含无空格/多余空白两种非标准输出）/ [DONE] 三种书写形态 / event: 与注释行 Ignore / 空载荷·空行·id:·retry: Ignore / **纯函数性连测**（连续解码不因前一帧类型改变后一帧结果，藏状态即红）
│   │       ├── chat/HttpFailureMessageTest.kt · HTTP 非 2xx → 用户可读文案映射单测（3 例）：401·403·404 认证权限接口 / 429·5xx 限流服务端 / 其余状态码回退「请求失败（码）」（build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│   │       ├── chat/StreamEndSentinelTest.kt · 结束哨兵单测 4 例：OpenAI finish_reason 非空即结束（stop/tool_calls/美化空格）/null·usage chunk·[DONE] 与正文转义同名字样（\"finish_reason\":）均不误判/Gemini finishReason（STOP·MAX_TOKENS）/Claude 不开此口（message_stop 直接发 Done）
│   │       ├── chat/ThinkingWireBodyTest.kt · 三协议思考注入**请求体**回归 7 例（读 `buildRequest().body` 最终字节，非中间片段）：助手只配 OpenAI 档位时 Gemini 体顶层不出现 reasoning_effort（原 400 事故的防线 = 请求侧按协议取配置）/合并层本身不认识协议故请求侧取对协议是唯一防线（反向钉住，防有人退回裸 buildExtraBody）/Gemini 默认档不发 thinkingLevel 只发 includeThoughts 且采样块仍在/Gemini 选中档出小写枚举值/OpenAI 顶层带 reasoning_effort 且关闭档不发/Claude 默认零注入/空 Map 缺配置时回落协议默认
│   │       ├── chat/ReasoningPassbackWireTest.kt · 思考回传**请求体**回归 5 例（2026-11-10）：OpenAI 纯文本 assistant 行带 reasoning_content/OpenAI 工具轮 reasoning_content 与 tool_calls 并存/无载荷不出现空键/Claude 纯文本轮 thinking 签名块先于正文/Gemini 不消费 reasoning（思考原文不得混进 contents）
│   │       ├── chat/ClaudeBetaHeaderTest.kt · Claude `anthropic-beta` **头推导**回归 8 例（2026-10-13 前缀绑定立项）。官方把前缀绑定/进度更新做成**字段 + beta 头成对**，缺头即 400，而本方思考配置只有 JSON 模板没有「头」编辑面 ⇒ 配对必须在代码里补。用例（一律读 `buildRequest()` 真头，非测内部函数）：未注入片段不发头 / **默认思考模板不发头**（多数用户请求形状不得被本特性改变）/ 仅 thinking 不发头 / `block_binding:null` 不发头（该键会被 deepMerge 摘掉 = 等价没写）/ 配 `block_binding` 发前缀绑定头 / `display:"updates"` 发进度更新头 / 两者并存按逗号合并 / 取 `error`（官方默认值）同样发头（字段缺头即 400，与取值无关）
│   │       ├── chat/ClaudeThinkingBlockTest.kt · Claude **思考块内容**回归 16 例（2026-10-13；官方：工具回环内 assistant 的 thinking/redacted_thinking 必须原样回传，重建或丢弃即 400；**真机实证**：最新 assistant 消息内两个 thinking 块无论顺序 A,B 还是互换 B,A 均 400 `cannot be modified. These blocks must remain as they were in the original response.`）。收侧：三段式流（start + thinking_delta + signature_delta）拼出完整块 / redacted_thinking 密文在 start 的 data 一次性收下 / tool_use 块不被误收为专有块 / **正文的 text_delta 不建专有块空槽**（真机回放发现：text 的 delta 同样带 index，先 getOrPut 会白建 type=null 空槽）/ 正文块 start 不入专有块表。发侧：回传时块原样出现在 assistant content / 同轮正文随工具调用一起回传 / 签名逐字节原样不改写（含 `/+= " \` 等易被转义破坏的字符）/ **别家协议的专有块不串进 Claude 请求体**（并集口径的前提）/ 无专有块时 content 只有 tool_use / 纯对话单文本仍走字符串 content / 纯对话带思考块时走数组。**中间环节（封块）**：thinking 封成三键 / redacted_thinking 封成两键（形态不同不可混用）/ 无签名者丢弃 / **完整块经收发两端往返后逐键一致**（不只看签名字符串）
│   │       ├── chat/ClaudeBlockOrderTest.kt · Claude **块序保真**回归 10 例（2026-10-13）。官方：最新 assistant 消息内 thinking 块的序列必须与模型生成时一致，**不得重排**、编辑或部分丢弃（含 redacted_thinking）。与 ClaudeThinkingBlockTest 的分工：那个管**块内容**，这个只管**块序列**，两者独立失效故独立成文件。用例：块序按 content_block_start 的 **index** 记录 / **交错回合不被重排**（text,thinking,tool_use 原样保留——按类型分组输出会改写成 thinking,text,tool_use ⇒ 400）/ 多段思考与工具交错全部保序且签名各自归位 / redacted_thinking 参与块序 / 块序缺失时退回专有块-正文-工具 / **块序未覆盖的尾块仍发出不得丢弃**（partially drop 同样违规）/ 别家协议块不参与回放 / 重复 start 不重复计数 / **块 start 乱序到达仍按 index 还原真实位次** / 多段正文槽位共享合并正文且内容不丢
│   │       ├── chat/GeminiFunctionResponseTest.kt · Gemini **工具结果消息形态**回归 4 例（2026-10-13，**真机实证**）。用真 key 打 `generativelanguage.googleapis.com` 得到两条硬结论：① `role` 必须是 `user`，写 `function` 即 400（`Role 'function' is not supported`）；② `functionResponse.name` 必须是**函数名**，空名即 400（`function_response.name: Name cannot be empty.`），拿调用 id 充数同样不对。用例：role 必须是 user 而非 function / name 用函数名而非调用 id / 响应体原样放 result 键 / toolName 缺失时退化为空串不崩溃
│   │       ├── chat/GeminiThoughtSignatureTest.kt · Gemini `thoughtSignature` **往返**回归 13 例（收侧 accumulateToolCalls + 发侧请求体两端同钉——只钉一端会漏「收对了但发丢了」，而 400 恰由发丢了触发）：单个 FC 签名收下 / **并行只有第一个带签名、第二个保持 null** / 签名落在空 text 部件时回填首个缺签名者 / **同 chunk 内联签名优先、孤儿不得错配给第二个并行调用**（防伪造出第二个签名）/ 顺序多步各自保留 / 非 Gemini 网关无签名字段 / 签名写回 model 消息的 functionCall part / 并行回传时只有第一个 part 带键 / **Gemini 3 缺真签名时首个 FC 补占位值 `skip_thought_signature_validator`、后续并行 FC 不补** / 有真签名不被覆盖 / **2.5 系不注入占位值**（签名可选）/ 非 gemini-3 模型名不注入 / 纯文本消息不受影响
│   │       ├── media/R2SignerTest.kt · 参照签名、地址转义及区域端点。
│   │       ├── imagegen/StreamingImagePayloadTest.kt · 大 Base64、URL 及截断响应合同用例。
│   │       ├── imagegen/ImageGenParseTest.kt · 生图响应解析 + 请求体契约单测（9 例，2026-10-18）：data b64 解码 / data url 收址 / 同项 b64 与 url 并存 b64 优先 / data 多张收首 / images 形（SiliconFlow）收首 / data 空 url 跳过落 images 形兜底 / 缺字段抛可读异常（错误文本进模型可见面须可转述）/ 非法 b64 抛可读异常 / 请求体恒两键 {model,prompt}（D3 最小请求契约，多余键不发）
│   │       ├── voice/TtsBodyTest.kt · TTS 请求体契约单测 8 例（钉「最小请求 = 最大兼容」这条 L1 能被任意兼容层吃下的前提）：四键齐全且字段名符合契约 / **恰好四键不多发**（speed 各家默认语速不同、instructions 仅 gpt-4o-mini-tts 系支持，多发即部分兼容层 400）/ voice 为空省略该键而非空串 / voice 纯空白同样省略（isNotBlank 非 isNotEmpty）/ response_format 由调用方决定原样透传（OpenAI 六种 vs 硅基流动四种，本层不做白名单）/ 长文本原样透传不截断（截断责任在调用方）/ 引号换行反斜杠安全转义且序列化后仍是合法 JSON / 纯数字文本仍是字符串不是数字字面量
│   │       ├── voice/NativeTtsContractTest.kt · 八种原生报文与鉴权、WAV、签名下载、分帧及连接取消测试。
│   │       ├── voice/MiMoPcmStreamTest.kt · 验证 HTTP SSE 首块早于完成帧交付，覆盖断流与坏帧。
│   │       ├── voice/NativeAsrContractTest.kt · 四家 ASR 的鉴权、音频上传、限额、完整文本、静音和断流测试。
│   │       ├── voice/MiMoTtsTest.kt · MiMo TTS 契约 11 例（2026-11-04 立项，2026-11-12 按官方文档修角色）：**目标文本住 assistant 且绝不落 user** / 无指令时 messages 只有一条 assistant / 有指令时 user 在前·assistant 在后且内容各归各 / 音色与格式进顶层 audio 键（input·response_format 键不得出现）/ 音色空省键 / `stream:false` 显式非流式 / base64 响应解码 / 非 JSON·缺音频字段·坏 base64 三类可读错误 / 两协议默认格式各归各（mp3 vs wav）
│   │       ├── util/MergeJsonTest.kt · 深度合并单测 8 例：顶层 null 摘键 / **嵌套 null 递归摘除**（含空 thinkingConfig 父键整体不落、兄弟键不受影响）/嵌套非 null 合并且保基底兄弟键 / 嵌套 null 只摘自己那层不清空非空父对象 / 标量覆盖 / 空片段与 null 片段原样返回 / 基底无该键时嵌套对象整体并入 / 基底无该键时全 null 嵌套对象不落键
│   │       ├── debug/NetworkLogRetentionTest.kt · 抓包环形缓冲裁剪 4 例（纯函数）：条数上限只留最新 50 / 正文总预算超线从最旧的挤且最新必留 / 单条自身超预算仍保留（永不空表）/ **响应体与请求体共用同一本正文预算**（150 万/条 ⇒ 800 万只留 5 条）
│   │       ├── debug/ResponseCaptureTest.kt · 响应体三通管 8 例（真 TCP 假服务端，走真实 OkHttp 栈）：非流式 JSON 整包逐字节落盘 / **流式 SSE 逐 chunk 且中文被 TCP 包边界切断仍拼回原样** / 提前 close 半截仍落盘（第二段永不到达）/ 闸关零采集 / `image/png` 零采集（连 tee 都不包）/ **非 2xx 错误体在下游不读时也主动抄下**（chat 流只看状态码）/ 超上限截断但**字节计数继续** / `safeUtf8PrefixLength` 只在切断处回退
│   │       └── model/ModelListCacheTest.kt · 缓存判据单测 5 例：未过期命中同一实例（阈值 > 边界仍命中）/过期即移除/键失配（只换地址或只换密钥指纹都不命中）/封顶丢取得最早一条而非清空/封顶优先清过期项/空列表是有效结果不被当未命中
│   ├── tools/                       · 工具引擎（Android library · 依赖 core:model + core:domain + okhttp + jsoup + koin；MCP JSON-RPC 协议层 P2 落此，network 只做传输）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（2026-10-17 加 JVM 单测源集：jupiter 三件套 + useJUnitPlatform）
│   │   ├── AndroidManifest.xml     · 模块清单（Android library）
│   │   ├── NOTICE.md               · 外来源码溯源登记：`src/main/assets/turndown.js`（HTML→Markdown，mixmark-io/turndown 浏览器构建，MIT，26,759 字节 + sha256 全串；未改源码，升级 = 整文件替换并更新表内哈希）
│   │   ├── src/main/assets/turndown.js · Turndown 浏览器版单文件（url_content 的 markdown 档注入执行；只读一次进程内缓存；读取失败仅该档可读错误，html/text 不受影响）
│   │   ├── src/main/java/com/mine/minechat/core/tools/
│   │   │   ├── util/CancellableHttp.kt · **可取消阻塞 HTTP（2026-11-11 停止线）**：`Call.executeCancellable()`——OkHttp 不理线程中断，取消唯一手段 = call.cancel() 掐 socket；看门狗协程在调用方被取消时掐 call（挂 IO 池另一根线程，与 ChatStreamRepositoryImpl 的 SSE 看门狗同构）
│   │   │   ├── local/MoegirlTools.kt · 萌娘百科本地工具（moegirl_search/page/sections 三子工具 + moegirlTools(base) 聚合 + MOEGIRL_TOOL_ID；OkHttp GET api.php **走 executeCancellable（2026-11-11 停止线）**；三子工具为 class 收共享客户端——工厂里 base.newBuilder() 派生一次爬页面客户端（connect 15s/read 15s）共用，不自建连接池）
│   │   │   ├── local/WebSearchTool.kt · 按服务实例注册网页搜索工具并执行批查询
│   │   │   ├── local/HanimeTools.kt · Hanime1 本地工具（hanime_search/details 两子工具 + hanimeTools(settings, base) 聚合 + HANIME_TOOL_ID；OkHttp 抓 HTML + 浏览器头，Cookie 经 ToolSettingsRepository invoke 现读；Cloudflare 拦截返回可读指引文本，绝不抛异常；hanimeGet(url, cookie, http) 收共享客户端派生件（connect 15s/read 20s）**走 executeCancellable（2026-11-11 停止线）**）
│   │   │   ├── local/HanimeParser.kt · Hanime1 页面解析（移植 Python BeautifulSoup → jsoup：搜索列表/详情 watch 页（直链/标签/系列清单）+ extractVid + 数据类）
│   │   │   ├── local/webgrab/      · 网页抓取工具组（`url_content` 单件，组 id WEBGRAB_TOOL_ID = "webgrab"；**只取网页不封装搜索**——搜索引擎 URL 由模型自己拼；WebView 执行页面 JS 后清洗成 markdown/html/text；设计档案 design/功能/网页抓取工具/方案.md）
│   │   │   ├── local/appconfig/   · **配置管理工具组（APP_CONFIG_TOOL_ID = "appconfig"，2026-11-14 M2+M3）**：让 AI 改助手/预设/世界书/正则/配置层——口径「AI 能力集 = UI 能力集」，全部直调 domain 仓库写口与 domain 用例（与 ViewModel 同一个函数），原地改库、零中间文件零导入导出；**27 件 = 助手 4 + 生命周期 3（删/复制/导卡）+ 预设 6 + 世界书 7 + 正则 5 + 配置层 2（会话快照/全局种子）**；默认关，开组即授权（组内无审批）
│   │   │   │   ├── AppConfigTools.kt · 组聚合入口 `appConfigTools(deps)`（四组拼接）
│   │   │   │   ├── AppConfigDeps.kt · 依赖包（七个仓库口 + 可选 ChatSelection 兜底；`assistantIdOf(sessionId)` = 会话行归属 → 选中态，子代理/记忆会话按各自行解析）
│   │   │   │   ├── AssistantPatch.kt · 助手字段补丁纯函数：`KEYS`（29 键全表）/`PROMPT_KEYS`（卡七项，下一个请求生效）/`DISPLAY_KEYS`（纯展示）/`SESSION_SNAPSHOT_KEYS`（#47 会话快照，仅新会话）；`apply` 只改出现键（RMW）、空数组 = 显式清空、非字符串元素丢弃；`unknownKeys` 供回执点名驼峰误用
│   │   │   │   ├── AssistantConfigTools.kt · 助手四件：`assistant_list`（索引层，不返卡正文）/`assistant_get`（卡七项 + 配置全表 + 绑定解析）/`assistant_create`（与 UI 新建同一 upsert，模型回落链：会话 → 首个 CHAT）/`assistant_update`（RMW 只改给定键 + 引用存在性校验〔UI 只能从选择器挑 ⇒ 同口径〕+ 回执三档分生效面）
│   │   │   │   ├── AssistantLifecycleTools.kt · 助手生命周期三件（**2026-11-14 M3**）：ssistant_delete（走装配注入的删除能力端口 = AssistantDeletion 级联用例；先取会话清单算影响面再删）ssistant_copy（repo.copy，名称加「（副本）」，私有书/正则不随副本 = 与 UI 一致）ssistant_card_import（直吃 ST V2/V3 卡 JSON 文本 → CharacterCardJsonParser → AssistantCardImport，含内嵌书与正则；PNG 卡仍归 UI）；impactText 纯函数钉级联文案
│   │   │   │   ├── AssistantView.kt · 助手视图层：`resolveTarget`（显式 id → 会话归属）+ `bindingNames`（预设名走 PromptRouteResolver 同一回落，避免与管线分叉）+ `renderAssistant`
│   │   │   │   ├── PresetConfigTools.kt · 预设五件：list/get（头 + 条目索引，正文按 identifier 单取）/create（default 模板 或 copy_from 连内置正则）/update（名称 + 采样参数）/delete（内置由 repo check 拒，工具零守卫）
│   │   │   │   ├── PresetEntryTool.kt · 预设条目级单件：op=update/add/delete/toggle/move；结构性槽位（marker）禁删禁改正文；挂载在前归一 + entryIndex 重排（与 UI normalizeEntryOrder 同口径）
│   │   │   │   ├── PresetView.kt · 预设渲染（头 + 条目索引 + 单条正文）
│   │   │   │   ├── WorldBookConfigTools.kt · 世界书六件：list（全局 + 助手私有）/get（摘要，正文按 include_content 或 entry_id）/create（带 owner = 私有，已有则回现有 id）/update（name/enabled）/entry_upsert（15 字段，给 entry_id 存在 = 改，否则新建；position 枚举校验）/entry_delete/delete（私有书由 repo 守卫拒）
│   │   │   │   ├── WorldBookView.kt · 世界书渲染（头 + 条目摘要 + 按需正文）
│   │   │   │   ├── RegexConfigTools.kt · 正则五件：list（global/assistant/preset/group 四 scope）/get/upsert（scope 由归属派生：owner→SCOPED、preset→PRESET、否则 GLOBAL；placement 枚举校验）/delete/regex_group（list/create/rename/delete）
│   │   │   │   ├── SessionConfigPatch.kt · 会话配置补丁纯函数（**M3**）：17 键表（预设/书/正则/工具组/三软引用/压缩四件/路由/chat_model_id）；会话快照与全局种子共用同一张键表与取值宽容层
│   │   │   │   ├── SessionConfigTools.kt · 配置层两件（**M3**）：session_config_update（写本会话快照 = UI 聊天面板同一口，**当前会话下一步即生效**，是「让助手级绑定改动当轮生效」的唯一合法途径）/ global_config_update（写全局种子 = 设置›全局配置页同一口，只影响之后新建助手）；引用存在性校验共用
│   │   │   │   └── JsonArgs.kt · 入参取值宽容层（类型不符 = 未提供；空数组 ≠ 缺键；数字不悄悄转 id）
│   │   │   │   ├── WebGrabTools.kt · 工具壳（url_content 定义四参 url/format/slice/script + 四参解析 + 委派组装 + fail 统一 ❌ 前缀；webGrabTools(context) 聚合；loadTurndown 从 assets 读 26KB 一次并 AtomicReference 缓存）
│   │   │   │   ├── WebGrabEngine.kt · 引擎门面（串行闸 = 模块级 SHARED_GATE——**与谷歌工具组共用同一把 Mutex，跨装配实例也互斥（#83）** + 常量真源：加载 20s / 判稳 250ms×16 / 分块 10 万字符 / 上限 2M / 视口宽=屏宽高=3 屏；UA 常量已删——一律取系统真实值，见 WebGrabHeaders）
│   │   │   │   ├── WebGrabSession.kt · 单次抓取状态机（全主线程 Handler 推进）：建 detached WebView → loadUrl（带 Referer/Accept-Language）→ onPageFinished（只认首次）→ 伪造 visibilityState=visible → 轮询 textContent.length 判稳 → 注入格式脚本 → 分块读回 → 销毁；finished 单终态（超时/页面事件/JS 回执/取消一律丢弃）
│   │   │   │   ├── WebGrabViewFactory.kt · 抓取用 WebView 的建视图与销毁（Events 回调接口把页面事件回给会话）：MATCH_PARENT LP + 真实 UA（只剥 `; wv`，**禁止伪造版本号**——与 Sec-CH-UA 矛盾是 429 直接成因）+ 关图片媒体 file/content + LOAD_DEFAULT；layoutViewport 造 3 屏视口；destroy 先摘回调再销毁
│   │   │   │   ├── WebGrabHeaders.kt · 请求头与拒绝态纯逻辑：normalizeUserAgent（只剥 wv 保真实版本）/ originOf（站点根带端口）/ headersFor（Accept-Language + Referer=站点根）/ warmUpHeaders（不带 Referer）/ isRejected（429·403·503）/ rejectionHint（可转述的拒绝说明）
│   │   │   │   ├── WebGrabRetryPolicy.kt · 反爬重试状态机（纯 Kotlin）：首次被拒 → 预热站点根再重取；**只重试一次**、只对拒绝态、预热页状态不污染目标页；decide() 返回 Proceed/WarmUpRetry/Fail
│   │   │   │   ├── WebGrabScript.kt · 三档注入脚本拼装（html = documentElement.outerHTML **零清洗** / text = 正文容器 innerText / markdown = 正文清洗 + Turndown〔br:'' + 链接扁平化〕）+ GrabFormat **sealed**（Markdown/Html/Text 三档对外宽松解析 + **Custom(produceJs) 结构化档（#83：谷歌组注入自定义抽取脚本，产出 JSON 单串走同一条分块读回链，不经 parse 对外）**）+ 分块/释放/伪造可见性脚本
│   │   │   │   ├── WebGrabFilter.kt · 纯 Kotlin 后处理：tidyMarkdown（折叠空行/去全角空格与 NBSP/围栏代码块逐字保留/列表引用缩进保留）+ Slice 解析与截取（N = 前 N 个，start-end = 区间，越界夹紧）+ applyScript（line:10-20 行区间 / 正则取捕获组 1 或整段）；非法输入抛 IllegalArgumentException 由工具层转可读错误
│   │   │   │   ├── WebGrabComposer.kt · 纯 Kotlin 组装（顺序固定：格式排版修正 → 截取 → 脚本筛选 → 头尾；头部带格式与最终地址、截取/触顶说明行）；失败给可读 reason（空内容提示换 html / 脚本无命中报参与匹配长度 / 坏正则转失败不抛）
│   │   │   │   ├── WebGrabUrl.kt   · 地址闸门（无协议补 https，协议统一小写；file/content/javascript/data 一律拒——进 WebView 前唯一一道协议闸）
│   │   │   │   └── WebGrabJsUnescape.kt · WebView 回执解包（evaluateJavascript 返回 JSON 字符串字面量：\n/\uXXXX 还原；不完整转义保留字面量不吞字符）
│   │   │   ├── local/google/      · 谷歌搜索工具组（#83：google_search/news/images/lens 四件，组 id GOOGLE_TOOL_ID = "google"，默认关；无 API key 直抓谷歌——反扒只搬基础（真实 UA/cookie 持久/SOCS 预植/拒绝态可读错误+预热重试/串行闸+冷却+缓存 TTL 10min），CAPTCHA 出现即如实报错；设计档案 design/功能/谷歌搜索工具/方案.md）
│   │   │   │   ├── GoogleTools.kt · 共用流程与装配（GoogleGrabber：缓存命中 → 同域冷却 2s → SOCS cookie 预植〔主线程〕→ WebGrabEngine Custom 档抓取 → /sorry/ 与风控文本识别 → 格式化 → 回缓存；结构化零命中走兜底文案不缓存不算错）+ jsonStr/jsonInt 入参助手 + googleTools(context, bases) 聚合（bases 与 read_image 同款：filesDir + 上传目录，Lens 本地图按此解析）
│   │   │   │   ├── GoogleSearchTools.kt · google_search（7 参 query/num_results/time_range/site/page/language/region，参数语义照搬源项目；time_range 非法值抓取前可读拒）+ google_news（query/num_results，tbm=nws，多抽来源/时间两字段）
│   │   │   │   ├── GoogleImageTools.kt · google_images（query/num_results，tbm=isch；只回缩略图/原图链接不回图片本体）
│   │   │   │   ├── GoogleLensTool.kt · google_lens（image_source 三形态：公网 URL → uploadbyurl 直取〔推荐〕；本地路径按 bases 解析 / base64 解码 → 走上传会话；8MB 上限）
│   │   │   │   ├── GoogleLensSession.kt · Lens 本地图上传会话（全主线程）：开 images.google.com → consent 兜底点击 → 判稳 → 分块注入 base64 → **DataTransfer 纯 JS 喂 input.files 派发 change**（不走 onShowFileChooser/系统选择器）→ 等结果页导航 → 判稳 → Lens 抽取 → 分块读回；相机按钮只补点一次；GoogleLensUploader 经 SHARED_GATE 与 webgrab 同闸互斥
│   │   │   │   ├── GoogleScript.kt · 抽取脚本拼装（**选择器漂移唯一隔离点**：SERP/新闻双链 + 图搜 imgurl + Lens AI 概览/视觉匹配/商品；全部 JSON.stringify 进 __dshBuf；零命中带 raw 页面片段兜底）+ Lens 上传辅助（分块 base64/DataTransfer 派发/相机点击/consent 多语点击）
│   │   │   │   ├── GoogleUrl.kt · 查询 URL 拼装与钳制（纯 Kotlin：num/page 1–10、tbs 时间过滤五档、site 拼进 q、lr/hl/gl、tbm=nws/isch、uploadbyurl 编码）
│   │   │   │   ├── GoogleJson.kt · 抽取回执解析与格式化（纯 Kotlin：SERP/图搜/Lens → 结果文本；blockedMessage 识别 /sorry/ 与异常流量文本；rawOf + fallbackText 兜底文案）
│   │   │   │   └── GoogleCache.kt · 结果缓存 TTL 10min（SynchronizedLruCache 32 条）+ google.com 同域冷却闸（时钟注入可测）
│   │   │   ├── local/ImageGenTools.kt · 图片生成工具（2026-10-18 图片生成 M1：generate_image 单件 + imageTools(selection,assistantRepo,sessionRepo,modelRepo,providerRepo,imageGenRepo,dir) 聚合 + IMAGE_TOOL_ID 组；运行时经 resolveSessionRuntime→本次会话 config.imageModelId→模型→provider（无会话才回退助手），照 KnowledgeTool 套路；生成→落盘 upload/gen_<millis>_<4hex>.<ext>（魔数嗅探 PNG/JPEG/WebP/GIF 定扩展名，文件名纯 ASCII = Uri.fromFile 同构）→回显，全失败态 ❌ 可读文本绝不抛；成功 = 双通道并存（r1 策略甲）：text 内嵌文件名+file://URI+markdown 引导、images 带 URI 由 runner 追加 Image part；落盘 = 展示/落库通道，prompt 侧零足迹）
│   │   │   ├── local/ReadImageTool.kt · 图片读取工具（#72 M1 视觉通道：read_image 单件，image 组）——本地图片解码 + 长边 ≤2048 双段降采样（2 的幂粗降 + 精确缩放收口）落 cache/read_image；modelImages 回传模型 + images 回显用户；路径三形态（file:// 双回退 / 绝对 / bases 相对）
│   │   │   ├── local/AgentControlTools.kt · 子代理控制面三件（agent 组，#72 M2 + M8）：agent_list〔observeChildren + runningIds 运行态〕/ agent_send〔续话落到子会话——上下文不丢，拒运行中·他属·不存在；**M8 + summary（≤60 字，摘要先上子代理实时卡「📩 …」，开跑后被输出自然接替**〕/ agent_interrupt〔在飞真停 + 空闲幂等〕
│   │   │   ├── local/AgentRunTool.kt · 子代理派发工具（**纯后台化 2026-10-22**：同步路径整删、无 background 参数，恒后台对齐 DSH）：agent_run 单件 + AGENT_TOOL_ID 组 + fork_parent〔**真 fork 2026-11-09**：forkWindowIds 纯函数尾回收 ~8K 字符、切口对齐用户轮 → SessionForkRepository.forkWindow 按消息树结构拷进子会话，替代「渲染成文本前缀拼任务」旧口径；标题兜底用短任务原文〕；invoke = 同步校验（可读错误）→ 建后台子代理 → **立即回 jobId**（主聊天生成永不阻塞）；**归属与锚读 ToolCallContext（call.sessionId/call.replyId——身份即数据，切会话不串台；空串哨兵 = 可读拒绝）；出生锚 = call.replyId（行随消息存亡）**；**先按父会话 depth 校验 MAX_DEPTH=1，到顶可读拒派**；子会话 depth=1 时 localTools 过滤 agent 组；jobId = 完整 UUID；满额（每会话 5 活跃）可读错误
│   │   │   ├── local/ForkWindow.kt · fork 窗口选取纯函数（forkWindowIds：链尾回收字符预算、至少保最末一条、切口对齐轮边界〔窗口首条非用户消息则前移到窗口内第一条用户消息〕；子代理 fork 只拿「最新的规划窗口」）
│   │   │   ├── local/AgentToolCore.kt · 子代理工具共享层：AgentToolDeps（models/providers/streams/selection/sessions/assistants/events/live/turns/messageRepo〔fork 窗口选取源〕/**forks〔SessionForkRepository，真 fork 拷贝口，2026-11-09〕**）+ SubagentRunStore.openChild（继承父会话快照并摘 agent 组——常驻语义下子代理看不到 agent_run）+ AgentToolCore 纯函数（MAX_DEPTH=1 / 模型可用性可读错误）
│   │   │   ├── local/TodoWriteTool.kt · 任务清单工具（T2，todo 组 + M8 对齐）：`todo_write(items)` 整表替换——条目 {content（text 兼容旧名）/status/priority(HIGH/MEDIUM/LOW 缺省 MEDIUM)}；单步 IN_PROGRESS 约束（多项 = 可读错误不落库）/ 空表清空 / 缺 content·未知状态·未知优先级可读错误；结果回勾选态清单（[x]/[>]/[ ]）回主模型；清单写 TodoListStore
│   │   │   ├── local/TodoReadTool.kt · 任务清单回读工具（M8 新增，todo 组）：`todo_read` 无参——回读当前会话清单全文（[x]/[>]/[ ] + 高优先（高）标记 + 计数行）；纯读不落库，空清单如实回空；对齐 ZCode TodoRead
│   │   │   ├── local/ScheduleToolBase.kt · 定时唤醒工具基类（T3）：会话解析（sessionId(call) 身份优先、回退全局选中）+ 时机五档互斥解析（after_seconds/at/daily/weekly/cron）+ 入口 schema + 可读错误
│   │   │   ├── local/ScheduleTools.kt · 定时唤醒四件套（T3，schedule 组）：create（五档之一 + message，回 id/下次时间；**v2：triggers = listOf(单触发)**）/ list（本会话、按时间排）/ update（message/时机/启停）/ delete（仅本会话）
│   │   │   ├── local/PresentTool.kt · 交付工具（#72 M4，interaction 组）：present(path, description)——路径三形态复用 read_image 解析（basesFor 注入：上传目录 + read_image 缓存 + 工作区根按会话绑定解析）；产出 Deliverable part 走交付卡通道
│   │   │   ├── local/AskUserTool.kt · 模型提问工具（#72 M4，interaction 组 + M8 对齐）：ask_user_question——`questions` 数组 1..4 题（每题 {question/header 可选/options 1..8/multi_select}，逐卡作答答案按题回填）；选项支持纯字符串或 {label, description} 富对象；**旧扁平写法（question/options/multi_select）兼容收单题**；挂起等用户拍板，答案作工具结果回模型
│   │   │   ├── local/JobListTool.kt · 后台作业清单工具（#72 M5-B，job 组）：job_list 单件绑 BackgroundJobCenter（后台中心同一数据源，纯读；运行中计数 + 命令/状态/退出码行格式，上限 20 保最近）
│   │   │   ├── local/SessionSearchTool.kt · 会话检索工具（#72 M3，session 组）：session_search 单件——消息全文（跨会话，命中带会话标题/角色/分片类型/片段）+ 事件日志模式（in_events=true 翻本会话执行记录；缺省回退当前会话）；limit 1..30 缺省 10
│   │   │   ├── local/SearchToolsTool.kt · **#67 揭示通道 search_tools**（search 组）：搜池子（本地 100% 入池 + enabled server 的 MCP；**2026-11-10 D7 退役：无禁用过滤，存在即入池可搜**）四档排序 top-K=5 返回 name/组/描述〔瘦身版不带 schema——声明是唯一权威通道，免双份冗余〕，命中写 ToolRevealRegistry 会话激活集（下一轮 resolveTurn 声明进 tools）；写入端留 MineLog 取证探针；catalog 走 Lazy 破装配自引用
│   │   │   ├── local/AgentBackgroundJobs.kt · 子代理调度器（agent_run 唯一执行体）：每父会话活跃上限 5（实例唯一住 AgentToolDeps.backgroundJobs）；start 建子会话行（含出生锚）→〔forkSourceSessionId+forkMessageIds 非空 = **真 fork：先 forkWindow 拷父会话窗口，失败整单拒收撤子行不留半吊子**〕→ 标记运行 → `turns.start(SessionTurnRequest)`；`onFinished` 只清运行态 + 释放容量（结算由 HeadlessTurnRunner 统一投直接父级）；jobId = 子会话完整 UUID（无 sub- 前缀）；续聊只由子代理页手动调 SessionTurnService
│   │   │   ├── mcp/                · MCP 远程工具（JSON-RPC 2.0 + SSE/Streamable-HTTP 两传输，实现 domain McpToolRegistry；不做本地 STDIO）
│   │   │   │   ├── McpJsonRpc.kt   · JSON-RPC 助手（PROTOCOL_VERSION 2025-03-26 + request/notification/resultOf + 空安全取值）
│   │   │   │   ├── McpSession.kt   · 会话抽象 + HttpMcpSession/SseMcpSession（SSE GET stream / HTTP POST，Mcp-Session-Id 会话绑定）；request/notify 收 callTimeoutMs，POST 一律走 Call.awaitResponse()；openStream() 阻塞读有意保留，由 invalidate()→cancel() 承包；⚠ POST ≥400 就地抛 McpException（防被拒误报超时）
│   │   │   │   ├── McpClient.kt    · 客户端门面（initialize 握手 + notifications/initialized + listTools/callTool）；唯一超时真源：连接/列表 30s 固定、tools/call 120s、longTask 闭包现读开关后放宽 300s；TimeoutCancellationException/InterruptedIOException 统一译成 McpException
│   │   │   │   ├── McpTool.kt      · 单个 MCP 工具（invoke → 按 inputSchema 对参数做类型强转后 client.callTool；字符串↔整数/数字/布尔双向，期望类型兼容 oneOf/anyOf 联合（FastMCP/Gradio 的 Optional[int] 形态，只认扁平 type 会整类漏转），转不动原样保留交 server 报错回炉）
│   │   │   │   └── McpToolRegistryImpl.kt · McpToolRegistry 实现（connectionStates 流 + 会话/工具缓存并发表 + cachedToolCounts 按服务器计数；构造收共享 OkHttpClient 并按 base.newBuilder() 派生——读超时保持 0 仅给 GET SSE 长连接（健康静默≠掉线），抓包拦截器随之覆盖 MCP；另收 ToolSettingsRepository，longTaskOf(serverId) 供每次 tools/call 现读「长时任务运行」开关）
│   │   │   ├── ToolCatalogImpl.kt  · 工具目录实现（本地 + **插件（PluginManager 现取——装/卸/停即变）**+ 缓存 MCP 工具 → all/findByName/refreshMCP）
│   │   │   ├── SessionApprovalQueue.kt · 根会话单次审批队列与前台宿主
│   │   │   ├── SessionPermissionController.kt · 会话授权、确认与在飞执行撤销
│   │   │   ├── SessionToolPolicy.kt · 工具分类与三档准入矩阵
│   │   │   ├── ToolDispatcherImpl.kt · 工具分发实现（**唯一执行入口 = 固定管道**）：查目录 → 策略 DENY → tools/pre-execute → invoke → post-execute → 出口 24K 截断；fail-closed 三律（未注册/DENY/ASK 无裁决；**禁用闸随 D7 于 2026-11-10 退役**）——#67：本地 100% 入池无组闸，MCP 准入靠 server 关断连清缓存兜底；**2026-11-14 B6：截断改保头保尾（头 20K + 「中段已截断」标记 + 尾 4K，总帽 24K 不变——对齐 DSH tool-result-pruner 的 head/tail 口径：尾部住着退出码/错误摘要/结论行，只保头会切掉信息密度最高的一段）**
│   │   │   └── di/ToolModule.kt · toolModule：single<McpToolRegistry>（共享 OkHttpClient）/AgentHookBus（审批闸）/single<ToolDispatcher>（禁用集读口 = ToolSettingsRepository.disabledToolNames 现取，D7）
│   │   └── src/test/java/com/mine/minechat/core/tools/
│   │       ├── SessionPermissionTest.kt · 档位、确认归属、后台边界与撤销测试
│   │       ├── WebSearchServicesTest.kt · 多实例独立派发与开关生效测试
│   │       ├── ToolIdentityTest.kt · 身份即数据回归（4 例）：dispatch 快照身份进 ToolCallContext / 空串哨兵照常进工具 / goal 工具空串可读拒且不落库 / 按身份会话落库
│   │       ├── ToolDispatcherCapTest.kt · 出口截断契约单测（5 例，2026-10-17 新建测试源集——jupiter 三件套 + useJUnitPlatform 进 build.gradle）：短结果原样 / **超长保头保尾中段截断带说明（2026-11-14 B6：头 20K + 尾 4K 原样保留、中段换省略标记）** / 错误结果同样截断且 isError 保持 / 恰好等于上限不截断 / 图片回显 URI 原样带过不受文本截断影响（2026-10-18：result.copy 语义天然带过 images，钉死防手滑改成整包重建）
│   │       ├── local/AgentControlToolsTest.kt · 控制面 + fork 契约单测（#72 M2 + 2026-11-09 派发统一）：list 空提示与运行态 / send 落子会话·三拒 / interrupt 真停与幂等·拒他属 / **fork 窗口选取（预算保尾至少一条 / 切口对齐用户轮 / 非文本段计零）** / **fork 真 fork 接线（窗口拷进子会话 + 任务原文直传 + 标题不污染）/ 不 fork 原文直传零拷贝**；附 FakeMessageRepository（只喂 timeline）+ FakeSessionForkRepository（记录 forkWindow 调用）
│   │       ├── local/appconfig/AppConfigToolsTest.kt · appconfig 契约单测（10 例，2026-11-14 M2）：update RMW 只改给定键·未知驼峰键点名 / 空补丁可读错误 / 快照类字段回执分档 / create 落行+模型回落 / **内置预设删除回后端同一句人话且库里仍在** / 条目级只动目标且 marker 禁删 / 世界书条目 upsert 不增不丢 / **私有书 delete 被守卫拒** / regex scope 由归属派生 / 补丁空数组=清空且数字元素丢弃
│   │       ├── local/appconfig/AppConfigTestSupport.kt · 假件与共用夹具（**2026-11-14 M3 扩**）：预设（复刻内置删守卫）/ 世界书（复刻私有书守卫）/ 正则 / 正则组 / 全局种子；ppConfigTestDeps/	oolCall/yName 供两个测试类共用（守 300 硬门）
│   │       ├── local/appconfig/AppConfigLifecycleTest.kt · 生命周期+配置层契约单测（5 例，M3）：会话快照拒写死引用且不落半截 / 全局种子只影响新助手 / **删除走端口且回报 N 会话级联面** / **卡 JSON 直建助手（不落中间文件）** / 补丁空数组=清空且数字元素丢弃
│   │       ├── local/ReadImageToolTest.kt · read_image 纯函数面（4 例）：降采样步长 2 的幂表驱动 / file URI 双回退与绝对路径 / 相对按 bases / 不存在与带空格
│   │       ├── local/AgentRunToolTest.kt · 子代理派发契约单测（8 例）：立即回完整 UUID jobId 且真会话落库（快照摘 agent 组）/ 标题与模型覆盖落库 / 继承父快照并扣 agent 组 / 空任务与上下文缺失可读错误 / 归属随派发上下文（锚 = replyId）/ 后台满额拒发 / 生成服务缺失撤回子行 / depth=1 到顶拒派
│   │       ├── local/TodoWriteToolTest.kt · 任务清单契约单测（10 例，T2 + M8）：整表替换回显勾选态 / 多项进行中拒收不落库 / 空表清空 / 缺 content / 未知状态 / 无会话上下文 / 缺省 status 默认 PENDING + **M8：content 新名与 priority 解析（HIGH/LOW）/ 未知优先级拒 / todo_read 回读与空态**
│   │       ├── local/SearchToolsToolTest.kt · 搜索契约单测（6 例，#67 终版 + 2026-11-10 D7 退役）：空关键词拒 / 本地全可搜（常驻与否不影响）/ 禁用 server 的 MCP 工具不进池 / name 精确命中 / 空命中可读提示 / 存在即入池可搜（禁用轴已删）
│   │       ├── local/ImageGenToolTest.kt · generate_image 失败矩阵 + 成功路径单测（11 例，2026-10-18）：缺 prompt / 未选中助手 / 未绑定生图模型 / 绑定模型悬空 / 提供商悬空 / 非 OpenAI 兼容 / 生成异常转可读文本 / 未知格式字节报落盘失败（以上全 ❌ 绝不抛）+ 成功落盘且回显 file URI 与文件名（images 单元素 = 展示通道、text 内嵌同名同 URI + Markdown 引导、@TempDir 落单文件字节全等）/ 文件名格式 gen_前缀时间戳随机段嗅探扩展名 / JPEG 嗅探 .jpg；fakes 复刻各仓库最小面 + 真 ChatSelection（FakeSelectionStore 启动快照 priming）
│   │       ├── local/google/ · 谷歌纯逻辑单测（#83，25 例全 JVM 零 Android）：GoogleUrlTest 10 例（URL 拼装/关键词编码/site 拼进 q/tbs 映射/start 翻页/语言地区/条数页码钳制/tbm 通道/uploadbyurl 编码/时间过滤五档）+ GoogleJsonTest 8 例（SERP 与新闻格式化/来源时间行/空结果与坏 JSON 回 null/图搜双链/Lens 概览匹配商品/sorry 页与异常流量识别/raw 兜底字段/空 raw 文案）+ GoogleCacheTest 7 例（TTL 命中与过期/同键覆盖/冷却窗口/LRU 逐出/clear/fresh 标记）
│   │       ├── local/webgrab/ · 网页抓取纯逻辑单测（65 例，全 JVM 零 Android）：WebGrabFilterTest 18 例（第 3 参 N/区间/开区间/越界夹紧/非法格式，第 4 参行区间/正则三种写法/捕获组/跨行/坏正则，先截取后脚本的语义顺序，tidyMarkdown 折叠空行·全角空格·围栏保护·列表缩进）+ WebGrabComposerTest 11 例（四参处理顺序、HTML 档逐字不清洗、头尾文案、空内容/无命中/坏正则的可读失败）+ WebGrabHeadersTest 11 例（UA 只剥 wv 保真实版本、带端口站点根、目标页带 Referer 与语言、预热不带 Referer、429/403/503 判拒绝且可重试、404/500 不重试）+ WebGrabRetryPolicyTest 7 例（正常页不重试、首次 429/403/503 预热重取、第二次仍拒则报错、预热完成复位、取不出站点根直接报错）+ WebGrabScriptTest 7 例（三档都写同一 buffer 并回长度、HTML 档无清洗标志物、Markdown 关 br 硬换行、turndown 缺失拒拼装、格式解析）+ WebGrabJsUnescapeTest 6 例（中文与转义还原、非字面量原样、不完整转义不吞字符、20 万字大串）+ WebGrabUrlTest 5 例（补 https、协议大小写归一、file/content/javascript/data 全拒）
│   │       └── local/AgentToolTestSupport.kt · 子代理单测共用装具（非测试类）：五假仓储（Model/Provider/Stream〔reply 可按 nth 出事件 + requests 记录〕/Session/Assistant）+ FakeSelectionStore（snapshot 供 ChatSelection 构造期预填）+ FakeTurnService（记录 SessionTurnRequest，默认立即回 COMPLETED「报告」；resultFor=null 持续占活跃供容量测试；cancel 记录 id）+ `awaitUntil` 后台轮询等待；Session 假件含 sweepOrphanChildren + sessionIdsOfAssistant 空实现（v36 / 2026-11-03 接口成员）
│   ├── plugin/                    · 插件引擎（Rhino 沙箱；Kotlin JVM · java-library · 依赖 core:domain + rhino 1.9.2 + serialization/coroutines；方案 → design/功能/插件生态/方案.md D2/D3——插件 = ToolSource.PLUGIN 进同一目录）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（rhino api + core:domain api + serialization 插件 + jupiter 三件套）
│   │   └── src/
│   │       ├── main/java/com/mine/minechat/core/plugin/
│   │       │   ├── PluginSandbox.kt · Rhino 沙箱封装：ClassShutter 全拒（互操作关死——插件碰宿主唯一通道 = 注册过的 PluginBridge 白名单桥，返回值只收 JS 原语）+ 指令预算/墙钟超时（observeInstructionCount 双守卫）+ PluginSandboxException 可读失败态 + UnguardedRhino 无守卫对照（仅攻防测试引用，生产路径禁用）；⚠ 子类 Context 必须显式传本工厂——Context() 无参构造自绑全局工厂，观察回调会全数漏进全局空实现（预算/超时失效而逃逸闸不受影响）
│   │       │   ├── PluginManifest.kt · manifest.json 模型（id/name/version/permissions/tools——2026-11-09 pages/UI DSL 退役，旧 manifest 的 pages 键被 ignoreUnknownKeys 静默容忍）+ 解析校验（id·工具名只收小写字母数字下划线；未知权限 fail-closed 拒装；工具名查重）
│   │       │   ├── PluginBridges.kt · 桥面：按 manifest 权限声明注册（未声明 = JS 侧 undefined）；http 桥 mc_http_get/mc_http_post（HttpURLConnection，15s 超时 + 1M 截断 + 只收 http/https——入口一道守卫）
│   │       │   ├── PluginTool.kt · 插件工具（Tool 实现）：definition source=PLUGIN·group=插件 id·审批默认 ASK（第三方代码每调先过闸）；JS 契约 = main.js 定义与工具同名函数，invoke 一次求值「装载+调用」，IO 走 Dispatchers.IO
│   │       │   └── PluginManager.kt · 插件管理器：pluginsDir/<id>/ 文件系统即真相 + state.json 启停态（损坏按全启用兜底）+ stageFromZip（zip-slip 守卫 + manifest 预检）+ installFrom 安装门（语法编译检查 + 工具函数在场干跑 + 撞现役名拒装 + 原子换位；removeSource=false = 生成区装后保留源目录）+ pluginTools()（enabled 插件工具面）+ **scanDevPlugins（2026-11-09 生成区扫描：各工作环境 /workspace 根与一级子目录里 manifest.json+main.js 齐备者，env 名宽容取 meta.json，坏 manifest 跳过不炸；runAction 已随 UI DSL 退役）**
│   │       └── test/java/com/mine/minechat/core/plugin/
│   │           ├── PluginSandboxExecuteTest.kt · 样例执行 6 例：字符串加工与函数定义 / JSON 解析序列化 / 桥白名单注册件可调且收参 / 未注册宿主能力 undefined / 脚本错误转可读异常 / undefined 归一 null
│   │           ├── PluginSandboxEscapeTest.kt · 逃逸攻防 5 例（M0 守卫必要性活体证明）：无守卫时 Java 互操作可达（危险演示，守卫必要性的证据）/ 守卫在场 java 直取被拦 / Packages 绕路被拦 / Class 的 forName 绕路被拦 / 反射伪装被拦
│   │           ├── PluginSandboxResourceTest.kt · 资源防线 3 例：死循环被指令预算秒级掐断 / 墙钟超时毫秒级兜底 / 正常脚本零误伤（10 万循环预算内跑完）
│   │           ├── PluginManifestTest.kt · manifest 契约 8 例：合法全字段 / 未知字段容忍 / id 非法拒 / 未知权限拒装 / 工具名非法缺描述拒 / 工具名重复拒 / 坏 JSON 可读 / inputSchema 透传
│   │           ├── PluginManagerTest.kt · 管理器契约 12 例：合法安装落地 / 缺工具函数拒装（干跑在场检查）/ 语法坏拒装 / 撞现役名拒装 / 停用下架且状态跨实例持久 / 卸载清场 / zip 暂存到授权安装 / zip-slip 条目拒收 / 生成区扫描收候选且带 env 名 / 生成区安装保留源目录（重装即升级）/ 生成区坏 manifest 跳过 / 无生成区根扫描恒空
│   │           └── PluginToolTest.kt · 插件工具契约 6 例：JS 函数收参返回文本 / 定义面（PLUGIN 源 + ASK + group=插件 id）/ 声明 http 桥可见 / 未声明桥不可见 / 脚本错误转 ❌ / 无返回值占位文本
│   ├── knowledge/                   · 知识库引擎（RAG 形态 A；Android library · 依赖 core:domain + core:model + Room/ksp；独立桶 knowledge.db——衍生数据可重算允许 destructive 重建（与主库现行预览期口径同款）；设计档案 design/功能/RAG检索/方案.md v3.1，零隐式注入纪律见 core/knowledge/CLAUDE.md）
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
│   │   │   ├── tool/KnowledgeTool.kt · search_knowledge 工具（RAG 唯一暴露面，方案 §8 契约：运行时经 resolveSessionRuntime（call.sessionId 显式传参）读本次生成所属会话 config.knowledgeBaseId → 库配置（无会话才回退助手），零管线改动；未绑定/库已删/未配嵌入模型/检索失败一律返回可读错误文本而非异常，空结果按诊断统计三分文案（无已向量块/全部陈旧待重建/低于阈值附最高分），模型可转述引导；R1 红线结果只走 Tool.invoke 文本通道回炉；knowledgeTools() 聚合供 app DI 与 moegirlTools 汇合）
│   │   │   ├── KnowledgeMappers.kt · 实体↔领域模型映射（桶内私有 internal，同 core:repository Mappers 套路）
│   │   │   ├── KnowledgeBaseRepositoryImpl.kt · KnowledgeBaseRepository 实现（委托 KnowledgeBaseDao + 映射）
│   │   │   ├── KnowledgeIndexRepositoryImpl.kt · KnowledgeIndexRepository 实现（两管线，方案 §7：入库 = 抽取→切块→分批 embed→READY/FAILED；检索 = 查缓存→投影候选→similarityPrepared 打分→粗排 topK×4→进池块取正文→精排→KnowledgeSearchResult；⚠ 候选读取零 schema 变更（改表 ⇒ destructive 重建 ⇒ 已付费向量全丢）；对拍 → design/docs/性能/对拍/；绝不向聊天链路抛异常）
│   │   │   └── di/KnowledgeModule.kt · knowledgeModule：Room 实例（fallbackToDestructiveMigration）+ 3 DAO 单例 + KnowledgeBase/IndexRepository 两 domain 接口绑定（Embedding/Rerank 客户端在 core:network networkModule）
│   │   └── src/test/java/com/mine/minechat/core/knowledge/
│   │       ├── chunk/ChunkerTest.kt · 切块单测 6 例（空白文本空表/短段落空行连接合并/段落边界封块/超长单段滑窗重叠（步长 8 三窗）/CRLF·CR 归一/不产空白块）
│   │       ├── search/SearchMathTest.kt · 检索数学件单测 9 例（同向余弦 1·正交 0·反向 -1/维度不一致·空向量·零范数防御 0f/topK 降序截断/编解码往返无损/DocParser 去 BOM+空白抛可读异常/similarityPrepared 与 similarity 200 组随机 64 维向量逐比特相同（toRawBits()，非近似断言）/防御语义对齐/L2 范数值）
│   │       └── search/QueryVectorCacheTest.kt · 查询向量缓存单测 5 例（未过期命中同一实例 / **键含问句全文而不是哈希** / 封顶后丢取得最早的一条 / 封顶时优先清过期项而不是丢活条目 / 默认上限与默认时长即声明值）——判据写错全是**静默**的（只表现为「多打一次网络」或「端上别的 query 的向量」），故值一条测试
│   ├── automation/                 · 自动化任务引擎（2026-11-09 通用任务系统重构：统一自动化 = 通用任务系统，记忆沉淀只是注册的一条 SYSTEM 任务；Android library · namespace com.mine.minechat.core.automation · 依赖 core:model/domain + coroutines/serialization/Koin）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（compileSdk 37 / minSdk 26；JUnit5 + useJUnitPlatform）
│   │   └── src/
│   │       ├── main/java/com/mine/minechat/core/automation/
│   │       │   ├── engine/
│   │       │   │   ├── AutomationEventBus.kt · 事件总线（2026-11-09 D1 接活：实现 domain AutomationEventPort + 载荷透传 + subscribeAll〔编排器全订阅：命中任务由 DB 现查〕；异步不阻塞发射点；**v2 后唯一在用事件 = turn_finished〔Rounds 轮次信号〕**）+ AutomationDeliverBus（主线程轨投递请求 SharedFlow，编排器 → 壳层桥）+ DeliverRequest
│   │       │   │   ├── AutomationChildEngine.kt · **子代理执行体（2026-11-09 v2 新，取代 AutomationRunEngine——AUTO 收编 #76 余项）**：锚解析（payload〔Rounds 命中会话〕> SESSION 锚 > ASSISTANT/GLOBAL 全新子会话）→ 三件套覆盖（preset/toolGroups，**剔 schedule 组防递归**；模型链 = 任务 > 源会话 > 助手）→ 建 AUTO 子会话 → SESSION 锚 forkFull 整树拷贝 → SessionTurnService 主管线一轮（任务提示词 = 代发的第一条消息）；⚠ turns 必须 Lazy 断构造环
│   │       │   │   ├── AfterRunImageAction.kt · 来源、规则、模型核验与后台自动生图。
│   │       │   │   ├── BeforeRunKnowledgeAction.kt · 回答前检索规则、查询改写与索引调用。
│   │       │   │   ├── AutomationOrchestrator.kt · 分派手动、时间与轮次触发；普通轮次按任务与会话领取，内置记忆使用自身进度。
│   │       │   │   └── MemoryConsolidationRunner.kt · 按触发来源与范围执行记忆沉淀；定时全局走增量，手动全局走全库。
│   │       │   ├── trigger/
│   │       │   │   ├── TriggerScheduler.kt · 时间五族下一次到期计算（At/After/Every/Daily/Weekly/Cron；**Rounds 恒 null 不参与时间面——轮次面由编排器事件评估**；After 锚定创建时刻秒口径、Every 间隔对齐、Daily/Weekly 墙钟 IANA 时区）
│   │       │   │   ├── CronExpression.kt · 严格解析五段数字表达式，按规则和时区计算下次匹配。
│   │       │   │   └── TimeTriggerEngine.kt · 进程内定期扫描，条件更新到期点后派发；错过的时点合并一次。
│   │       │   └── di/AutomationModule.kt · automationModule（2026-11-09 v2）：事件总线（= AutomationEventPort 实现）+ AutomationDispatcher 别名（编排器）+ Deliver 总线 + **ChildEngine（turns Lazy 断环）** + 编排器（roundsCounter 注入 + init 即订阅总线）+ 时间触发引擎 + 记忆 Runner
│   │       └── test/java/com/mine/minechat/core/automation/
│   │           ├── engine/AfterRunImageActionTest.kt · 规则门槛、去重、模型与失败隔离验证。
│   │           ├── engine/BeforeRunKnowledgeActionTest.kt · 缺配置、模型继承、范围与空结果回归。
│   │           ├── engine/AutomationEventBusTest.kt · 总线契约 3 例（2026-11-09 新）：指定事件集订阅按名收 / 全订阅无差别收 / 退订后不再达
│   │           ├── engine/MemoryConsolidationRunnerTest.kt · runner 执行体路由契约 5 例（2026-11-09 v2）：payload 命中会话走会话路 / 无载荷按锚分派 + 手动档全库整理 / 任务模型透传 / 调度器抛错记失败态不炸 / 跳过与失败如实入账
│   │           └── trigger/TriggerSchedulerTest.kt · 验证时间触发器及 CRON 的严格校验、跨闰年和夏令时。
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
│   │           └── RestoreReconcilerTest.kt · 5 例（COMMITTED 清 success / 无状态清旧 success / 保留 failure / APPLYING 经 reconciler 回滚 / PREPARED 只清暂存）
│   ├── audio/                      · 麦克风录音（语音输入底座；**只做采集与封装，不做识别、不管权限**）：`AudioSource` 接口（便于编排层单测替换）+ `AudioRecorder` 实现（16kHz/单声道/16bit PCM = 云端 ASR 共同下限；停止时自封 44 字节 WAV 头〔裸 PCM 按 wav 解码会 400〕；采集协程与 `stop()` 用 join 收尾保证末帧不丢；初始化失败给可读文案而非 AudioRecord 错误码）；**实时响度 `amplitude: StateFlow<Float>`**（2026-11-04：采集循环每块 PCM 算 RMS→dBFS→[-50,-10]dB 归一化 0..1，50ms 节流发布，波形 UI 的数据源）；Android library · 依赖 coroutines；manifest 仅声明 `RECORD_AUDIO`（运行时申请归 UI 层；**不声明前台服务**——当前是「手指按着才录」的前台可见手势，非后台录音）
│   │   ├── src/main/java/com/mine/minechat/core/audio/
│   │   │   ├── AudioSource.kt · 录音能力接口：`isRecording` / **`amplitude: StateFlow<Float>`**（0..1 归一化实时响度，录音期才有值 ~20Hz，非录音期恒 0）/ `start(scope)` / `stop(): ByteArray?` / `cancel()`。**语义约定**：start 幂等（已在录不产生第二条流）/ stop 返 WAV 字节、没录到东西返 null（调用方据 null 区分「太短」与「有音频」）/ 异常文案必须面向用户可读。抽接口的唯一目的是让 `VoiceInputController` 状态机可纯 JVM 测（构造真 AudioRecord 必须真机）
│   │   ├── PcmStreamPlayer.kt · 基于 AudioTrack 的可取消 PCM 播放，包含预缓冲与尾部排空。
│   │   └── AudioRecorder.kt · 实现体：`AudioRecord` + `VOICE_RECOGNITION` 源、缓冲取 minBuf×4（过小丢帧=漏字 / 过大残留=多一句）、采集循环跑独立 IO 协程、**循环内每块 PCM 算 RMS→dBFS→[-50,-10]dB 归一化并 50ms 节流发布 amplitude**（`pcmRmsDb`/`dbToAmplitude` 纯函数 JVM 可测；垫噪底 = 安静环境不死线）、`wrapWav()` 纯函数封 WAV 头（头部采样率与 `SampleRate` 常量同源——写错会**变调但不报错**）
│   │   └── src/test/java/com/mine/minechat/core/audio/
│   │       ├── WavWrapTest.kt · 8 例（总长度/四标记位置/采样率=16000 且与常量同源/声道位深/字节率与块对齐/两长度字段自洽/PCM 原样搬运/空 PCM 不崩）
│   │       └── AmplitudeTest.kt · 响度换算 8 例（2026-11-04）：纯静音归 0 / 空块不除零 / 恒幅 RMS 与手算一致 / 满幅钳 1 / 映射区间钉死〔-50→0、-10→1、两端钳〕/ 小端字节序对称 / 奇数长度只取整样本 / 说话音量落映射中段
│   ├── workenv/                    · Agent 工作环境，含工作区文件与项目根、每区 rootfs、Shell 和后台作业
│   │   ├── CLAUDE.md               · WorkEnv 模块规则与现行实现索引
│   │   ├── NOTICE.md               · WorkEnv 随包二进制、容器镜像来源、许可证与验证记录
│   │   ├── LICENSES/GPL-2.0.txt    · GNU GPL v2 许可证全文（busybox = D14 知情项 + proot 两件套〔GPL-2.0-or-later〕合规落点；源码 offer = busybox.net/downloads/busybox-1.31.0.tar.bz2 + gitlab.com/proot/proot v5.1.107 + termux-packages）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（knowledge 模板去 room/ksp 加 kotlin.serialization；无 AndroidManifest——AGP 9 库模块自动生成；JVM 单测 jupiter 三件套；androidTest 基建 testInstrumentationRunner + androidx.junit/runner；packaging jniLibs useLegacyPackaging=true——**测试 APK 也解压真二进制**供 app-uid 探针冒烟〔app 侧同名配置不传播到 library 测试 APK〕）
│   │   └── src/
│   │       ├── main/jniLibs/arm64-v8a/ · 原生可执行二进制五件伪装 lib*.so（librg=ripgrep 15.2.0 musl 静态 / libbusybox=busybox 1.31.0 静态〔arm64 位为 AArch32 armv8l〕/ libjq=jq 1.8.2〔**glibc 静态**——app-uid 裸 exec 必被 zygote seccomp SIGSYS 杀（set_robust_list/rseq 不在白名单），唯一正当消费形态 = proot 容器内（SIGSYS 拦截仿真 -ENOSYS），探针 jq 腿经 proot，见 NOTICE ①〕 / libproot_exec+libproot_loader=proot 5.1.107.92 Termux 自包含两件套〔exec 动态仅依 libc/liblog + loader 纯静态，M2 shell 面消费〕；**单 ABI = 只留 arm64-v8a**——x86_64 原生 Android 真机绝迹，省压缩 ≈3.96MB，缺席机降级 = Probe 判缺回 Kotlin 引擎/shell 可读错误；封装条款 ops.md §1.5，app 侧 useLegacyPackaging=true 安装期解压才可 exec；溯源 sha256 验证 = NOTICE.md）
│   │       ├── main/java/com/mine/minechat/core/workenv/
│   │       │   ├── filecore/       · L0 纯 Kotlin 文件沙箱
│   │       │   │   ├── WorkEnvLimits.kt · 限额常量唯一权威（读 512K〔转发 core:model WORKENV_READ_MAX_BYTES——domain 接口默认参数引用它〕/写 2M〔**AI 侧 only**〕/**编辑器写 64M `EDITOR_WRITE_MAX_BYTES`——与 AI 写入是两把尺子：AI 几千字就够，用户改 10MB 日志是正常需求，用 2M 卡住等于"能打开不能存"**/列表 500/搜索 100/行 200 字/导入·导出 20M/grep 跳文件 512K/rg 超时 15s/探测 3s；改数字 = 改产品口径先过方案 §1 D6）
│   │       │   │   ├── PathGuard.kt · 路径守卫（一切相对路径唯一闸：空串/绝对路径/前导斜杠拒、反斜杠归一、canonical + 前缀 + separator 校验——拒 .. 逃逸与同前缀兄弟目录欺骗；违规返回 null 不抛）
│   │       │   │   ├── RootResolver.kt · 三根虚拟路径解析（**skill M6：workspace 默认 + `ext/` 外部根 + `skills/` 全局技能根**——只做根+相对路径拆分，越界校验仍归 FileOps 每根各自 PathGuard；Resolved.external/skills 双旗供跨根 move 拒绝与结果前缀回填〔skillsPrefix/prefix(Resolved)〕；skills 根缺席抛可读错误）
│   │       │   │   ├── ContainerRootView.kt · 容器根视图（M4 UI 全权限视野）：容器视角相对路径 → 宿主真实 File——`""`=rootfs 根、`workspace/*`→`files/*`、`tmp/*`→`tmp/*`（两个挂载点在 rootfs 磁盘上不存在，proot -b 注入）；根列表注入 workspace/tmp 两项且排最前；`..` 只在视图内回退（技术边界，非防人）；list/readText/**openWindowed**/importBytes/createEntry（新建空文件/目录，视图根层拒挂载点同名）/delete 六操作，**不设系统目录只读、不二次确认**（用户令：不对人设防）；**writeText 走独立 64MB 编辑器上限**（不与 AI 写入的 2MB 混用）；readText 整份读改**流式 decode**（不再 readBytes 落地整份）
│   │       │   │   ├── WorkEnvFileException.kt · 文件面可读失败态（消息即给用户/AI 看的可读中文；工具层前缀 ❌、用户侧 impl 收敛 null/false）
│   │       │   │   ├── EditPatcher.kt · 精确替换补丁器（workenv_edit_file 语义核心：old_text 逐字不重叠计数，匹配数 ≠1 且未开 replace_all 一律拒绝并报数——宁可不改不可改错地方）
│   │       │   │   ├── GlobMatcher.kt · glob→Regex 翻译器（Kotlin 回退引擎用：** 跨段 / * 段内 / ? 单字符，`{a,b}` 可读拒绝；口径对齐 rg gitignore——无斜杠 = basename 任意深度、含斜杠 = 完整相对路径；⚠ KDoc 里禁写斜杠星连体形式——Kotlin 块注释嵌套会吞掉整个文件）
│   │       │   │   ├── FileWindowedTextSource.kt · **窗口化文本源（M1.5 只读档）**：整份不进内存，按行窗口随机读盘；**稀疏行索引**（每 1024 行记一个字节偏移，千万行仅约 1 万锚 ≈80KB；全量索引要 80MB = 把省下的内存又吃回去）+ **定锚重读**（读第 N 行取最近锚点顺读，最多多读 1024 行）；建索引流式扫字节不 decode；UTF-16 保持 2 字节对齐不劈码元；行数口径 = 换行数+1（与 EditorDocument.LineIndex 一致，尾部换行的空行要补）；回归门 = :core:workenv:test FileWindowedTextSourceTest 11 例（UTF-8/UTF-16LE/BE/GB18030 任意窗口对拍 + 跨锚点 + CRLF + 越界收窄 + 空文件）
│   │       │   │   ├── FileOps.kt · 文件面操作原语（list 目录优先名称序 500 截断 / readText 头部截断 totalBytes 报全量 / write 临时文件+原子替换+自动建父目录+2M 上限 / delete 递归计数拒删根 / move 目标已存在拒+跨设备退化复制 / importBytes 名称消毒+同名 (n) 后缀+20M 上限 / stats / resolveOrThrow 空串=根、违规抛可读）；**readText/readTextRange 前置 requireTextual 二进制门**（2026-11-13：归一化分类非 Text 抛可读错误带型名与大小——AI 读 mp4 得 512KB 乱码字符进上下文比拒绝更有害；edit 走 readText 同享此门；UI 面读走 ContainerRootView 自带 NUL 门不受影响）
│   │       │   │   └── KotlinSearch.kt · Kotlin 回退搜索引擎（grep 逐行扫描带行号 + 首块 NUL 嗅探跳二进制 + >512K 跳过 + 200 字行截断 + 单文件失败不拖垮整场 / globWalk 目录与文件都参与 + 起点自身不进结果 / walkFiles·walkAll DFS 序列）
│   │       │   ├── linuxenv/       · L2 rootfs 安装链 + 执行链（M2方案 §3.3/§3.4；shell 工具面已接线 = tool/WorkEnvShellTools）
│   │       │   │   ├── RootfsRegistry.kt · 内置官方 rootfs 常量表（Alpine 3.24.2 单 ABI aarch64：sha256 官方全串硬编码 + sizeBytes + 四源 failover 序 dl-cdn→阿里→中科大→tuna〔tuna 当前网络 403 钉末位〕；specFor(androidAbi) 只映射 arm64-v8a→aarch64，其余（含 x86_64）null；linuxAbi(androidAbi) = 自定义条目 spec 的 Linux 侧 ABI 名；镜像升级 = 改常量出新 imageId）
│   │       │   │   ├── RootfsMeta.kt · 容器 meta.json（`envs/<id>/rootfs/meta.json`）：@Serializable imageId/**displayName**〔M4 新增：登记表退役后唯一展示名来源〕/version/abi/sha256/sizeBytes/installedAt/sourceUrl/verified〔恒 false〕；读写 = 原子替换、损坏=null；toImageInfo 投影 displayName 空则回落 imageId
│   │       │   │   ├── TarReader.kt · 低层 tar 流读取器（512B 块 + 头部校验和验证 + ustar prefix + GNU 'L'/'K' 长名 + PAX 'x' path·linkpath 两键〔'g' 全局跳过〕；base-256 拒收、扩展头 1MB 上限、半块 EOF=截断报错；TarEntry 头模型 + TarExtractException 可读异常）
│   │       │   │   ├── TarGzExtractor.kt · .tar.gz 物化器（GZIPInputStream + TarReader；安检三闸 = normalizeTarPath 拒 ..·绝对路径〔抛可读异常〕/ safeResolve canonical 前缀〔复用 PathGuard〕/ symlink 目标解链校验逃逸拒收；绝对目标 symlink=chroot 语义以根树重锚并相对化落链〔Alpine 真镜像 306/335 条绝对形〕；hardlink 降级复制、FIFO/设备跳过；mode→owner rwx、mtime 落地；协作取消每条目一拍；返回落地条目数 + onEntry 进度回调）
│   │       │   │   ├── RootfsPatcher.kt · 五修（幂等：DNS〔已有非回环解析器不动；symlink/缺失/只剩回环 → 重写默认三源含 223.5.5.5 + edns0〕/ hosts v4+v6 localhost 各查各补〔含 hostname 别名〕/ hostname 空缺才写 minechat / etc/default/locale LANG=C.UTF-8 / android_gid_<id> 组名映射〔/proc/self/status Groups，groupIds 注入缝供测试〕+ tmp·var/tmp 世界可写·root 收紧；etc/ 缺失静默）
│   │       │   │   ├── RootfsDoctor.kt · 落盘状态判定——**M4 env-keyed**：`envRootfsDir(envDir)` = `envs/<id>/rootfs/`、`envRootTree(envDir)` = 其下 `root/`、`check(envDir)` 静态三态（已装 = meta 在 + `root/bin/sh` isFile；缺腿 = Broken）；`imageDir/rootTree/rootfsDir`（M2/M3 共享按 imageId）**已退役**
│   │       │   │   ├── RootfsDownloader.kt · 下载器接口（测试缝：dest 落件 + 边下边算 sha256 单遍返回十六进制全串 + onProgress + isActive 协作取消）+ HttpRootfsDownloader 实现（HttpURLConnection 30s 连接/60s 读超时、512KB 进度节拍、非 200 抛 IOException）
│   │       │   │   ├── RootfsInstaller.kt · 安装链编排——**M4 env-keyed**（一区一容器）：per-envId Mutex/状态流〔同区拒双跑、异区并行〕；failover 逐源下载 → **sha256 一律不校验**〔首个可用源即收，实算值照记 meta 排查〕→ TarGzExtractor 解压 staging → 五修 → meta 写 staging → 目录 rename 原子换位〔旧树 .old-*，失败回滚〕→ Doctor 复检；**落点 = `envs/<id>/rootfs/`**（删工作区递归带走 = 同生共死）；uninstall 只删本区；`rootTreePath(envId)` 路径现取；`startInstall(envId)` 后台受理〔pendingStarts 去重 + 进程级作用域，失败进 failures 流〕；工作区不存在 = 前置可读错误
│   │       │   │   ├── RootfsSpecResolver.kt · 安装规格解析（纯函数，自 RootfsInstaller 拆出守 300 行门）：url 非空 ⇒ 自定义 spec（单源直链、sha256 空、总量未知=不定量进度、显示名由链接尾段推导）；url 空 ⇒ 走 specFor 取内置官方条目；非 http(s) 链接 = null
│   │       │   │   ├── RootfsSwapper.kt · 容器换位器（自 RootfsInstaller 拆出守 300 行门）：**树 + meta 一起原子换位**（`rootfs/` 与 `rootfs.meta.json` 同级，单换树会产生「新树配旧 meta」不一致）——旧树/旧 meta 双挪 `.old-*` → 新树/新 meta 依次 move → 任一失败双双回滚 → 成功删旧；先树后 meta（meta 失败 ⇒ Doctor 判 Broken 可重装）
│   │       │   │   ├── LinuxEnvRepositoryImpl.kt · LinuxEnvRepository 实现（M3 多容器形态：containers = 安装器状态流×登记流 combine + defaultContainerUrl 透出 + addContainer〔登记即 refresh 翻新〕+ install/reinstall/uninstall(imageId) + removeContainer〔先卸树再删登记，内置对齐条目 registry 拒删〕+ imageInfo；**addContainer/removeContainer 异常收敛 = 可读文本，CancellationException 先重抛**〔登记/装配意外绝不穿到 VM 杀进程〕）+ linuxEnvStatusSummary 五态人读投影（Downloading 负值 = 不定量；CapabilityProbe rootfsStatus 同源文案）
│   │       │   │   ├── ProotCommand.kt · proot argv 纯函数（M2-D9/D11 全形态：--kill-on-exit --root-id --link2symlink -r root/ -w cwd + 四固定 bind〔files→/workspace、envTmp→/tmp、farm→/opt/mcbin、nativeLibraryDir 身份 bind〕+ /dev·/proc·/sys 在场才绑〔判据注入缝〕+ **外部根可选 -b ext:/ext + 技能根可选 -b skills:/skills（skill M6：技能脚本容器内原地执行）**+ env -i 净环境〔PATH 六段+:/opt/mcbin、TERM=dumb、LANG/LC_ALL=C.UTF-8〕+ sh 尾两形态〔单发 sh -c 'cd -- "$1" && eval "$2"' mc 位置参数防转义 / 会话裸 sh〕；env() 三件 PROOT_LOADER/PROOT_TMP_DIR/TMPDIR 必设〔T13 真机发现兑现〕；containerCwd 归一三态；SKILLS_DIR 常量 /skills）
│   │       │   │   ├── HostBinFarm.kt · 宿主工具 farm（bin/ 三符号链接 busybox/rg/jq——M1 argv[0] basename 铁律形态、身份 bind 后容器内 /opt/mcbin 直用；幂等 = readSymbolicLink 目标逐字比对，错链/残件删建；缺席跳过不阻塞；symlinker 注入缝供 JVM 测）
│   │       │   │   ├── OneShotRunner.kt · 单发原语（合流 redirectErrorStream + CappedCollector 限额排水〔128KB 满后续读丢弃到 EOF 防管道反压死锁〕+ 超时 destroyForcibly + InterruptedException 杀进程重抛；ShellLimits = shell 输出限额唯一权威）
│   │       │   │   ├── ShellSession.kt · 常驻 sh 会话（哨兵帧 printf '\n__MC_<16位hex nonce>__%d\n' $?——每命令新 nonce 防撞帧、前置换行防粘连；读线程行队列 + 200ms 片 deadline 轮询 + 发令前 clear 残响；污染判定 = 超时未达/进程死/stdin 写不进；parseMarker 纯函数〔整行 == prefix+非负十进制才认〕；CommandSession 接口 = Fake 测试缝）
│   │       │   │   ├── ShellSessionManager.kt · 按工作区 ID 管理底层常驻 Shell，含串行、闲置回收与单发降级
│   │       │   │   ├── ShellExecutor.kt · 执行链门面 `execute(envId, command, cwd, timeout)`（M4）：本区 rootfs 解析（`RootfsDoctor.envRootTree`，未装/损坏 = 前置可读异常并指路「配置→安装容器」）、**会话键 = envId**（去 imageId 段，无 specById 缝）；前置 → HostBinFarm 三链接 + RootfsPatcher 五修 → SessionManager 会话优先/坏则单发；shell 只走 proot 容器，绝无裸跑宿主旁路；**skillsRoot() 注入缝（skill M6）：Prep 带 skillsDir 透传 ProotCommand.argv**；**取消线（2026-11-11 停止线）**：runOneShot 包 runInterruptible——取消 → 线程中断 → OneShotRunner 杀进程上抛收敛为取消，命令不再跑到超时
│   │       │   │   ├── BackgroundJobRegistry.kt · 后台作业内存注册表，执行命令、保存输出、发布作业快照和结束回调
│   │       │   ├── probe/          · L1 静态二进制探测与运行
│   │       │   │   ├── BinaryLocator.kt · 二进制定位器（File(nativeLibraryDir, "lib<tool>.so") 在场 + canExecute 判据；ripgrep/busybox/jq/toybox（/system/bin/toybox）四属性 + nativeLibraryDir 公开 val〔执行链身份 bind 消费〕，封装条款 ops.md §1.5）
│   │       │   │   ├── ExternalStorageAccess.kt · **M6 全文件访问查询**（30+ `Environment.isExternalStorageManager`；26–29 读写权限；共享存储根；只读不缓存，每次现查）
│   │       │   │   ├── CapabilityProbe.kt · 能力探针（惰性一次 + @Volatile 缓存：ABI + 三二进制真 exec（3s 超时，exit≠0 = 缺）+ toybox 在场 + proot 两件套齐备才真 exec --version（PROOT_LOADER env 保险，M2）；rg 直接 --version；**jq 特例 = 经 proot 追踪 exec（= 消费语境，真机诊断定形）**——官方 jq arm64 为 glibc 静态件，app-uid 裸 exec 必被 zygote seccomp SIGSYS 杀（set_robust_list/rseq 不在白名单，exit 159），proot 拦截 SIGSYS 仿真 -ENOSYS 后满血；proot/prootTmpDir 缺席回落裸 exec；busybox 特例 = filesDir/workenv/bin 建名 busybox 符号链接指向 .so 再无参 exec 取横幅（argv[0] 解析铁律见 NOTICE.md）；rootfsStatus **不进缓存**——rootfsStatusProvider 每 get() 现取 copy（安装/卸载随时发生）；detail 汇总串；invalidate() 供重探）
│   │       │   │   ├── RipgrepRunner.kt · ripgrep 进程运行器（argv 数组式零 shell：pattern 走 -e 显式位防减号开头当选项、cwd = 工作区根 + 已校验相对路径、--hidden --no-ignore 对齐 Kotlin 语义；exit 0 命中/1 无命中/≥2·超时·IO = Failure；runCapped stdout 读满 cap+1 行即 destroyForcibly + 15s 总时限防死锁；parseHits 贪婪路径防冒号错切；grepArgv/filesArgv 纯函数供单测钉形；**InterruptedException 上抛（2026-11-11 停止线）**：取消中断不吞成 Error——吞了会让已取消的搜索再触发 Kotlin 回退重跑一遍）
│   │       │   │   └── SearchEngines.kt · 搜索引擎选择器（grep/glob 双入口：rg 优先，Failure 即时降级 Kotlin；结果尾注 engine=ripgrep|kotlin；非法正则的 PatternSyntaxException 留给工具层转可读错误）
│   │       │   ├── store/          · 文件系统即真相存储
│   │       │   │   ├── WorkEnvMeta.kt · 工作区 meta.json（`envs/<id>/meta.json`）：@Serializable formatVersion/id/name/createdAt/updatedAt + **M6 拓展四字段 extGlobal/extNativeShell/extTreeUri/extPath**——**M4 起无 `rootfsId`**（旧 meta 该键被 ignoreUnknownKeys 静默忽略）；原子写、损坏=null；`envRootfsDir` 同级放 `rootfs/`（容器随工作区）
│   │       │   │   ├── WorkEnvStore.kt · 工作区存储（MutableStateFlow 触发器 → 目录扫描 Flow 倒排；create 铸 UUID + mkdirs files/、rename、delete 递归删整目录（不回清绑定列）；filesDirFor 存在性即真相不建目录；**metaFor/setRootfsId（M3）：绑定读写两腿——setRootfsId 原子重写 + bump updatedAt，不校验目标在装（悬空 = shell 前置报错）**；validateId 拒空·点·斜杠·NUL——绑定列可能残留任意脏串，路径注入第一道防线）
│   │       │   │   └── ZipExporter.kt · 整包导出（files/ 子树 → ByteArray；预测量 >20M 先拒；目录以 rel/ 条目入 zip；根本身跳过）
│   │       │   ├── tool/           · AI 十三件套工具（文件八件 + shell + bg_run/bg_status/bg_output/bg_cancel；唯一暴露面 workenv_*，零隐式注入；schema 契约 = 方案 §3.4 + M2方案 §3.6 + 工具异步 T1 v1.1）
│   │       │   │   ├── WorkEnvToolContext.kt · 共享上下文（十四件套唯一解析与收敛点：resolveRoot(sessionId) 经 resolveSessionRuntime 读会话 config.workenvId（工具传 call.sessionId；空/缺回退全局选中→助手），四段错误文本〔未选助手/助手不存在/会话未绑定/已删除〕→ Root.Ok(envId+files/ 根+envName)〔envId 供 shell/bg 执行与审批放行键〕；**resolvePath 三根（skill M6）：engine.skillsDir 透传 RootResolver，`skills/...` 走全局技能根**；**events: AgentEventBus?——bg_run 终态投完成事件的唯一通道，null = 不发事件作业照常跑**；run{} 失败收敛 CancellationException 先重抛、WorkEnvFileException/WorkEnvShellException/PatternSyntaxException/Exception 一律 ❌ 可读文本绝不抛；companion err/ok/plain/str/bool/int/fmtBytes〔M8 +int 整数参数助手〕）
│   │       │   │   ├── WorkEnvReadTools.kt · workenv_list_files（目录 / 后缀 + 文件带大小，500 上限注记，空目录可读提示；**描述含三根指路（skill M6）：默认工作区 / ext/ / skills/**）+ workenv_read_file（512K 头部截断，尾注全量/已返回/剩余字节数，**截断提示改指 offset 续读**；**M8：+offset（起始行 1 起）/limit（行数，省略到 EOF）按行分段读**——输出 `%6d␣␣内容` 行号前缀 + 尾注「共 X 行，返回 a–b 行[；可用 offset=b+1 续读][；超 512KB 截断请减小 limit]」，走 FileOps.readTextRange；整读语义零改动；**描述注明二进制文件不支持文本读取且勿重试〔2026-11-13 归一化门上线〕**）；list 结果前缀回填走 RootResolver.prefix(Resolved)（ext/ 与 skills/ 双前缀）
│   │       │   │   ├── WorkEnvWriteTools.kt · workenv_write_file（content 允许空串不走 trim 语义；FileOps 原子写；✅ 报字节数）+ workenv_edit_file（WRITE_MAX 上限整读、truncated 拒并指引 write_file；EditPatcher 逐字替换；replace_all 报替换处数）
│   │       │   │   ├── WorkEnvMoveTools.kt · workenv_delete_file（递归删返回条目数，拒删根）+ workenv_move_file（source/destination，目标已存在拒不覆盖；**跨根拒 = external 或 skills 双旗任一不等（skill M6 三根）**）
│   │       │   │   ├── WorkEnvSearchTools.kt · workenv_glob（pattern+可选起始目录，≤500 条）+ workenv_grep（正则+path/glob/ignore_case 可选；**M8：+output_mode 三模式（content 缺省/files_with_matches/count）+context/context_before/context_after 上下文行（现场读文件，块间 --）+show_line_numbers（缺省 true）+head_limit（缺省 250）+offset 翻页**；引擎扫描上限 = min(offset+head_limit, SEARCH_HARD_CAP 1000)）——双双走 SearchEngines 且结果尾注 engine=ripgrep|kotlin；normalizedStart 起始目录存在性校验+相对化；prop() schema 简写；**engine 阻塞叶子包 runInterruptible（2026-11-11 停止线）**——取消即杀 rg 上抛，不再跑完
│   │       │   │   ├── GrepPages.kt · grep 工具层后处理纯函数（M8 新增，单测直钉）：分页 page/hasMore、三模式行构造（content 行号开关、files 去重保序、count 聚合）、上下文行块（readWindow 现场读文件，越界/读失败只丢上下文不丢命中行）、pathPrefix 根前缀回填（ext/、skills/；文件读取恒用未前缀 relPath）——引擎 argv 零改动，双轨语义天然一致
│   │       │   │   ├── WorkEnvShellTools.kt · workenv_shell 第九件（M2方案 §3.6 + M8：command 必 + description（≤60 字，审批卡 displayText 变 `description：command`）+ cwd 可选 + timeout_seconds 5..600 缺省 30 coerceIn〔M8 上限 300→600 对齐 ZCode Bash〕；**审批内嵌 invoke**〔M2-D10 挂起点在两轮 SSE 空档零管线改动〕→ ShellExecutor 执行；DENY→❌ 用户拒绝、超时→❌ 文本+超时前部分输出〔供模型自纠〕、非零退出码不是失败原样回填；ShellResultText 纯函数拼结果行 `exit=<n> · <ms>ms · mode=<session|oneshot>` + 合流输出尾空白裁剪 + 截断尾注；**描述含 /skills 技能脚本原地执行指路（skill M6）**）
│   │       │   │   ├── WorkEnvNativeShellTools.kt · workenv_native_shell 第十四件（M6 原生 shell = 显式危险模式：仅「全文件已授权 + 全局 + 未限定子集」可开，子集模式禁用；/system/bin/sh -c 直跑宿主，审批独立键 envId:workenv_native_shell）；**取消线（2026-11-11 停止线）**：OneShotRunner 包 runInterruptible + 取消上抛——原 runCatching 连 CancellationException 一起吞，取消会假死到超时
│   │       │   │   ├── WorkEnvBackgroundTools.kt · 后台作业启动、查状态、分页读输出、取消，作业结束后可发送会话事件
│   │       │   │   ├── BgResultText.kt · 后台作业状态、结果通知与日志切片的工具文案
│   │       │   │   ├── BackgroundJobCenterImpl.kt · 发布后台作业快照，读取作业日志并转发取消请求
│   │       │   │   └── WorkEnvTools.kt · workenvTools(engine, selection, assistantRepo, sessionRepo, events) 聚合函数（app ToolCatalog 唯一装配口，照 knowledgeTools 先例；十四实例共享同一 ctx，events 透传 ctx 供 bg_run 终态投事件）
│   │       │   ├── WorkEnvPermissionEnvironment.kt · 工作区范围及设备授权状态
│   │       │   ├── WorkEnvEngine.kt · 工作区与容器执行门面，持有后台作业注册表和应用私有 jobs 目录
│   │       │   ├── WorkEnvWorkspaceSource.kt · 受授权项目根解析和运行环境取值
│   │       │   ├── WorkEnvRepositoryImpl.kt · WorkEnvRepository 实现（Store 阻塞文件操作统一包 Dispatchers.IO；setRootfsId/getRootfsId 容器绑定两腿同 IO 调度；**引擎惰性**：构造收 `() -> WorkEnvEngine` + by lazy，次构造直收引擎给单测）
│   │       │   ├── WorkEnvFileRepositoryImpl.kt · WorkEnvFileRepository 实现（用户侧 null/false 契约唯一收敛点：io(op){}——CancellationException 先重抛、其余异常收敛 null/false 并落 MineLog.w（TAG=WorkEnvRepo + 操作名）；delete/createEntry 收敛 Boolean、stats 兜零值、capabilities suspend+IO 调度（首调真 exec 多枚））
│   │       │   └── di/WorkEnvModule.kt · workenvModule：WorkEnvEngine(androidContext()) 单例 + 三 domain 接口绑定（WorkEnvRepository〔`WorkEnvRepositoryImpl { get() }` 引擎惰性〕/ WorkEnvFileRepository / LinuxEnvRepository〔engine.linuxEnv 门面〕）+ ToolApprovalGate 单例（WorkEnvApprovalGate，workenv_shell 与 T17 弹窗 UI 消费同一实例）+ BackgroundJobCenter 单例（#70，feature:chat 后台中心消费）；AI 工具面 workenvTools 在 app ToolCatalog 现场组——工具实例持运行期选择态，对齐 knowledgeTools 先例
│   │       ├── test/java/com/mine/minechat/core/workenv/ · JVM 单测 28 文件 182 例（JUnit5 + @TempDir + 中文反引号名；含 BackgroundJobRegistryTest 13 例〔启动即回/完成落盘/失败可读/超时保留部分输出/未知 null/截断透传/取消转 cancelled/取消已结束幂等/取消未知 null/状态流快照 + 多作业全量 + onSettled 三终态回调（完成/失败/取消）〕+ BgResultTextTest 8 例 + WorkEnvBgRunToolTest 3 例〔终态→事件映射：完成投 FINISHED/失败投 FAILED/取消与运行不投〕+ ShellSessionManagerTest 忙会话不被 TTL 收割；动 filecore/probe/store/linuxenv/approval/tool 语义必须跑 :core:workenv:testDebugUnitTest）
│   │           ├── filecore/PathGuardTest.kt · 路径守卫 8 例（正常解析/嵌套不存在也可解析/.. 逃逸/绝对路径两形态/空串纯点/同前缀兄弟欺骗/反斜杠归一/符号链接逃逸——Windows 无权限即跳过，真机语义归红队验收）
│   │           ├── filecore/GlobMatcherTest.kt · glob 翻译 6 例（basename 任意深度/含斜杠全路径/** 匹配零层/单星不跨段+问号恰一字符/花括号可读拒绝/空模式拒绝+正则元字符字面转义）
│   │           ├── filecore/EditPatcherTest.kt · 精确替换 6 例（唯一替换/空 old_text 拒并指引 write_file/零匹配/多匹配报数 3/replaceAll 全替/不重叠计数 aa 在 aaa 只算一次）
│   │           ├── filecore/FileOpsTest.kt · 文件原语 19 例（列目录序/列不存在与列文件拒/读全量/读截断报全量/写建父目录+覆盖+无临时残渣/写超限+目录位+越界拒/删递归计数+删根拒/移动三路/导入同名后缀+消毒+超限拒/统计只算文件 + **M8 行区间 5 例：区间返回与总行数/省略行尾到 EOF/字节帽截断只停收行不停计数+非法入参拒/空文件与缺失文件拒** + **二进制准入门 4 例（2026-11-13）：读视频拒绝并给带型名的可读错误 / 伪装 txt 的改名二进制同样拒绝 / 行区间读二进制同样拒绝 / 未知后缀按内容扫描——干净文本放行乱码拒绝**）
│   │           ├── filecore/KotlinSearchTest.kt · 回退搜索 6 例（命中带行号/达上限截断/二进制 NUL 跳过/大文件跳过/超长行截断带省略号/glob 走树命中目录+起点不进结果）
│   │           ├── filecore/ContainerRootViewTest.kt · 容器根视图 9 例（根=rootfs/workspace·tmp 转发/根列表注入挂载点且统一排序/系统目录可写删/上跳不越界 + **createEntry 三例（2026-11-11）：新建文件目录落位真实 files/、同名已存在拒、名称非法与视图根挂载点同名拒**）
│   │           ├── linuxenv/       · L2 安装链单测（TarTestUtil 手搓 tar 夹具——ustar/GNU/PAX 三形态头 + 校验和实算，与 TarReader 互为校验，零系统 tar 依赖）
│   │           │   ├── TarTestUtil.kt · 夹具构造器（buildTarGz gzip + 1024 零字节尾块；dir/file/symlink/hardlink 条目 + gnuLongFile 'L' + paxFile 'x' + paxRecord 定点长度迭代 + header 公开〔校验和实算：148..155 置空格无符号求和〕）
│   │           │   ├── TarGzExtractorTest.kt · 物化器 14 例（基本文件目录 mtime+根标记跳过/GNU L 长名/PAX path 覆盖短名/.. 逃逸拒收/绝对路径拒收/头部校验和不符拒收/symlink 指根外拒收〔Windows 无 symlink 权限环境性跳过，Android 侧归 T19〕/相对 symlink 正常落地/绝对目标四面：树内相对化穿链可读+跨目录跳段+proc 悬空不炸全包+点点逃逸拒收/hardlink 内容与源一致/协作取消抛 CancellationException 且已落条目保留）
│   │           │   ├── RootfsInstallerTest.kt · 安装链 8 例（M3 多实例；FakeDownloader 测试缝跑通全链：安装成功解压五修 meta 状态全就位+二次安装幂等/sha256 全源不符可读错误且零残留/failover 首源挂第二源成功且 meta 记落点/**卸载只删本镜像他树不动**/重装新树换位后旧树删除/容器不存在可读错误/**空 sha256 跳验装成未校验容器〔verified=false + 实算 sha256 照记〕**/**双容器状态互不干扰**）
│   │           │   ├── RootfsInstallerBackgroundTest.kt · **后台受理 3 例**（2026-10-25，自 RootfsInstallerTest 拆出守 300 行硬门）：startInstall 立即返回且安装最终完成〔「点确定立刻关弹窗」的物理前提〕/ 失败进 failures 流且 clearFailure 可清除 / 同容器在飞期间重复受理返 false 不双跑（夹具与替身自持一份）
│   │           │   ├── RootfsDoctorTest.kt · 状态判定 6 例（完整树已装/无 meta = Broken/无 sh = Broken/imageId 不匹配 = Broken/无目录 = NotInstalled/spec null = Broken）
│   │           │   ├── RootfsRegistryTest.kt · 注册表 5 例（单 spec sha256 64 位十六进制/镜像源表序钉死 dl-cdn 首位 tuna 末位/URL 模式拼装/arm64-v8a 命中 aarch64/x86_64 不再登记 = null〔ABI 收敛钉死〕）
│   │           │   ├── RootfsPatcherTest.kt · 五修 5 例（DNS 回环重写+非回环不动/hosts v4+v6 各查各补/hostname 空缺才写/locale 建缺/groupIds 注入组名映射+幂等二遍不重复）
│   │           │   ├── RootfsMetaTest.kt · 镜像 meta 4 例（原子写往返+无残渣/损坏 = null/未知字段容忍且缺腿默认〔verified 读 true = M2 存量恒硬验语义〕/verified false 往返〔M3 未校验容器标记〕）
│   │           │   ├── LinuxEnvRepositoryImplTest.kt · 仓库契约兜底 2 例（M3：登记后装配异常 → 可读错误不抛〔添加容器失败：… 带原因〕/卸载复检异常 → 可读错误不抛；真机崩溃回归钉死 VM 无 try/catch 的前提）
│   │           │   ├── ProotCommandTest.kt · argv 钉形 6 例（单发全形态 34 元素逐段/系统目录缺席不绑+四 bind 计数/cwd 三态/单发尾六段+脚本文本字面 $1$2/env 三件套/**技能+外部根双 bind 段形与缺席不绑（skill M6）**；纯函数零进程）
│   │           │   ├── ShellSessionTest.kt · 哨兵帧解析 5 例（整行解析退出码/行中夹带不误触发/异 nonce 不误触发/数字缺失或畸形不误触发/nonce 十六位 hex 每命令不同）
│   │           │   ├── ShellSessionManagerTest.kt · 降级决策链 5 例（FakeSession+假时钟零进程：会话成功复用不重建/污染当条转单发+杀会话+下条重建/连坏三次冷却不再建会话/冷却届满重给机会/闲置超 TTL 收割重建）
│   │           │   ├── HostBinFarmTest.kt · farm 三链接 4 例（全就位目标正确/缺席二进制跳过/幂等既有正确链接不重建/旧链接指错删了重建；后两例 Windows 无 symlink 权限环境性跳过，Android 侧归 T19）
│   │           │   └── ShellExecutorPrepareTest.kt · 前置失败态 8 例（M3 绑定解析全列：工作区不存在/rootfs 未安装指路安装页/镜像损坏带原因/proot 缺席绝无裸跑宿主旁路/**空绑定解析默认容器〔'' 不是悬空〕/绑定指定容器按该容器解析/绑定悬空报可读错误指路重绑/默认容器无解析不误导**——全部在进程启动前抛 WorkEnvShellException 可读中文，JVM 零副作用；正向端到端归真机）
│   │           ├── probe/RipgrepArgvTest.kt · argv 钉形 3 例（完整形态逐项/极简形态+减号开头 pattern 安坐 -e 后/filesArgv 两形态；纯函数不真跑 rg）
│   │           ├── store/WorkEnvMetaTest.kt · meta 7 例（原子写往返+无残渣/损坏 = null/缺失或位置是目录 = null/未知字段容忍+toDomain 映射齐全/M1 旧 meta 无 rootfsId 读作空串且重写不 bump formatVersion/rootfsId 往返保真/**Store setRootfsId 改绑往返 + bump updatedAt + 不存在免动作（M3）**）
│   │           ├── tool/GrepPagesTest.kt · grep 后处理纯函数 6 例（M8 新增：分页跳过再截取/hasMore 两判据/content 行号开关与前缀回填/files 去重保序 + count 聚合/上下文行块现场读文件 + 块间 -- + 越界行缺失/文件缺失只剩命中行）
│   │           └── tool/ShellResultTextTest.kt · shell 结果文本 6 例（成功结果行形态+尾空白裁剪/非零退出码原样回填不转失败/无输出占位/截断尾注限额明示/超时文本带部分输出供自纠/拒绝文本对方案契约+❌ 前缀归工具层）
│   │       └── androidTest/java/com/mine/minechat/core/workenv/ · 真机冒烟 2 文件 6 例（T19 · 企业规定「UI 归用户自测、逻辑写成测试」落点；跑 :core:workenv:connectedDebugAndroidTest 或 am instrument 手动）
│   │           ├── linuxenv/SymlinkSmokeTest.kt · symlink 冒烟 4 例（JVM 环境性跳过例〔Windows symlink 权限〕Android 真跑：HostBinFarm 幂等/错链重建走真 Os.symlink + TarGzExtractor 相对 symlink 落地穿链可读 + **绝对目标重锚相对化〔「安装永判损坏」根因〕**；tar 夹具 = TarTestUtil 同格式最小复刻〔androidTest 引不到单测源集〕）
│   │           └── probe/CapabilityProbeSmokeTest.kt · app-uid 探针冒烟 2 例（常驻门：① 探针全形态真 exec + 裸 exec 明细存档〔jq-raw exit 159 = glibc 件 SIGSYS 语境〕，断言四枚全在场（jq 经 proot）；② proot 追踪双闸门 = 裸 ptrace 硬门〔**M2 shell 物理前提的应用内实证**〕+ jq 消费语境可用〔proot 追踪下版本横幅现形，env 三件走生产同款 ProotCommand.env〕）
│   ├── memory/                     · 记忆引擎（3 级 × 2 栏四元组：栏 category 一等列、name 平文件名即标题——路径体系整体退役；独立桶 memory.db version=5〔清库〕；零隐式注入铁律 = 记忆只走显式工具通道，永不进 prompt 管线）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（knowledge 模板同款：room runtime/ktx + ksp compiler；JVM 单测 jupiter 三件套）
│   │   └── src/
│   │       ├── main/java/com/mine/minechat/core/memory/
│   │       │   ├── entity/         · 三实体（复合主键均为域语义键；run 行自增 id——历史追加语义）
│   │       │   │   ├── MemoryFileEntity.kt · 文件实体（memory_file：scope_type+scope_id+category+name 四元组主键——栏是一等列〔PROFILE/COMPREHENSIVE〕、name 即显示标题，无路径列；**pinned 常驻开关〔只管进不进注入池〕+ sort_order 全列列表序**〔常驻与否都参与排序；注入池按此序挑常驻项〕）
│   │       │   │   └── MemoryRunEntity.kt · 沉淀历史实体（memory_runs：id PK 自增 + scope 复合索引 + changed/deletedFiles〔文件名换行分隔列〕/error/duration + usagePromptTokens/usageCompletionTokens〔v5 T2 token 账本，null = 服务端不回〕——一条 = 一次 run 归档〔含失败〕）
│   │       │   │   └── MemoryProgressEntity.kt · 整理进度实体（memory_progress：scope_type+scope_id+message_id 复合主键——消息 id 锚，regenerate/fork 免特判；跨桶软引用无 FK）
│   │       │   ├── dao/            · 三 DAO
│   │       │   │   ├── MemoryFileDao.kt · 文件 DAO（四元组键 CRUD：getFile/delete 带 category+name；域整删 deleteByScope；**排序三方法**：setPinned〔只改 pinned 一列〕/ setSortOrder〔全列顺序写回〕/ maxSortOrder〔新建排尾用〕；getPinned 已删〔拼池走 getFiles+filter〕）
│   │       │   │   └── MemoryRunDao.kt · 历史 DAO（insert / runsByScope 倒序 LIMIT 50 / clearByScope / deleteExpiredBefore TTL 扫除）
│   │       │   │   └── MemoryProgressDao.kt · 进度 DAO（getConsolidatedMessageIds 一次拉全内存做差集/insertAll REPLACE/deleteSessionProgress/deleteGlobalProgressByMessages）
│   │       │   ├── db/MemoryDatabase.kt · 独立桶 memory.db（三表 version=5 destructive；v4 = 四元组主键化 / v5 = memory_runs usage 两列，清库）
│   │       │   ├── guard/MemoryContentGuard.kt · 写前兜底拦截（internal 纯 JVM）：中国身份证 18 位加权校验码 + 银行卡 Luhn + SSN——校验码验证防误杀普通长数字串；命中返回类别描述
│   │       │   ├── store/           · 仓库实现四件（实体↔域映射 + 路径/frontmatter 文法）
│   │       │   │   ├── MemoryPaths.kt · 文件名规范化 normalizeMemoryName（平名字 ≤40 字禁分隔符/控制字符/点开头；非法 null → Rejected）
│   │       │   │   ├── MemoryMappers.kt · 实体↔域模型映射（file：category 列 ↔ MemoryCategory + frontmatter 解析字段；run：changed/deletedFiles 换行列 + usage 两列 ↔ TokenUsage；scope → 表列）
│   │       │   │   ├── MemoryMappers.kt · 实体↔域（toDomain 解析 frontmatter 字段 / toColumns GLOBAL id 归一空串 / memoryNameOf / usesFileStore SESSION 拒绝）
│   │       │   │   └── MemoryRepositoryImpl.kt · 仓库实现（fileLock 单 Mutex；四元组定位；versionMatches 三态；updateFileFields 重命名 = 锁内写新删旧撞名即拒、**改名后常驻/顺序跟旧行走**；upsertContent 护栏+48KB 门、**pinned/sortOrder 从已有行继承**——@Upsert 整行替换，漏带即被默认值清零 = 置顶记忆被一次编辑/沉淀改写就静默掉出注入池〔2026-11-03 修复〕；**新文件排全列末尾**〔current 空 → max sort_order + 1，2026-11-10〕；replaceAt 吞行换行）
│   │       │   ├── tool/            · 记忆工具四件（方案 D3；300 行硬门拆四文件）
│   │       │   │   ├── MemoryContextResolver.kt · 沿会话树解析记忆工具的共享会话和助手范围。
│   │       │   │   ├── MemoryReadTool.kt · memory_read：缺省读三段清单（会话+角色+全局，每域按「用户画像/综合记忆」栏分组）；names+scope+category 定位读全文附 version；容字符串单串；语境逐 invoke 现解析
│   │       │   │   ├── MemoryWriteTools.kt · 写入三件（四元组参数面：scope 缺省 assistant + category 缺省 comprehensive + name + content）：write/edit/delete + resolveTarget 级栏语境分流 + toolResultOf 三态文案（冲突回传最新内容）；语境逐 invoke 现解析
│   │       │   │   └── MemoryTools.kt · 装配口：memoryTools(sessions, memoryRepo) 四件全套进组（主聊天勾选可用，记忆沉淀子代理 SessionConfig 默认勾本组，用户进子会话可编辑增删）+ fileScopeOf/resolveFileScope 域分流（scope 三值缺省 assistant）；**memoryAutoTools（摘 delete 固定集）已退役 2026-11-09——工具面归 SessionConfig 勾选**
│   │       │   ├── consolidate/         · 沉淀整理（2026-11-09 派发统一：沉淀 = 被派发的主聊天，走 SessionTurnService 主管线；方案 → design/功能/子代理派发统一/方案.md）
│   │       │   │   ├── MemoryConsolidationTranscript.kt · 待沉淀计算与转录（ConsolidationBudget 常量五件 + computePendingMessages 7 天窗差集 + countPendingTurns 用户轮数 + capToTurnBudget 尾走 12 轮整对裁 + renderTranscript 60K 保尾转〔用户 8K/助手 2K 每条截断；现仅全局路 map 提取消费〕）
│   │       │   │   ├── MemoryConsolidationPrompts.kt · 派发内容（**系统纪律已迁内置可编辑预设 MemoryPresets，代码零硬编码指令集**）：CONVERSATION_TASK 会话路任务短指令 + 全局 map 提取件（EXTRACTION_SYSTEM 候选提取〔只提取不落库/双前缀/防注入〕/ extractionUserPrompt）+ globalReducePrompt（清单+候选分块+fullReview 指令）
│   │       │   │   ├── MemoryConsolidationModelResolver.kt · 模型解析（resolveConsolidationModel：须 CHAT+TOOL+OpenAI 兼容+启用，否则 MemoryModelContext.error 可读原因；现仅全局路 map 提取消费）
│   │       │   │   ├── MemoryTurnDispatcher.kt · **派发桥（统一立法核心件）**：在 MEMORY 会话里发一轮 SessionTurnService 生成，CompletableDeferred 把终局桥接回 MemoryConsolidationRun（生成服务拒收 = 可读失败行；usage 透传 / 变更文件账从工具行「已写入/已删除」解析 / 成功才写进度 / 失败中止不写下次重试）
│   │       │   │   ├── MemoryConsolidator.kt · 沉淀器本体（派发统一两路）：会话路 = 真 fork（待整理 ≤12 轮窗口按消息树结构拷进 MEMORY 子会话）+ dispatch 一轮任务短指令；MEMORY 会话 config = 源会话 copy（preset 钉 builtin_memory、localTools=[memory]、MCP 清空，用户进子会话可编辑）；全局路委托 [MemoryGlobalConsolidator]（**consolidateGlobal(fullReview, taskModelId)——任务三件套模型透传**）；助手批量档 forceAssistantModel=助手模型
│   │       │   │   ├── MemoryGlobalConsolidator.kt · 全局路整理（map-reduce）：map = 每会话候选提取〔TaskAgentRunner 单发并行 Semaphore(3)，内部文本变换同压缩引擎类〕→ reduce = MEMORY 会话一轮主管线生成（挂 builtin_system、钉 builtin_memory_global、候选走任务消息）去重合并写 GLOBAL；**会话面 = 全部助手主会话（v2 闸门退役，只管跑不判该不该跑）**；模型 = 任务三件套绑定（taskModelId）→ 回退首个待整理会话模型
│   │       │   │   ├── ConsolidationSupport.kt · 共享助手：skippedRun（跳过不进账本，只进状态面）/ failedRun / createMemorySession（MEMORY 会话锚，**必带 config**）/ aggregateAssistantRun（助手手动档聚合行）
│   │       │   │   └── MemoryConsolidationSchedulerImpl.kt · **执行体（2026-11-09 v2 瘦身：判据整体退役——闲置计时/6 轮常量/failed 标记/三级闸门全删，什么时候跑 = 自动化任务上的触发器）**：pendingTurns（Rounds 评估数据源，= AutomationRoundsCounter 窄口实现）+ consolidateSession/consolidateAssistant（≤8 并行 2 聚合行）/consolidateGlobal（同 scope 进行中 = 跳过不排队）+ organize（记忆页手动档三域直入）+ sweepDerived TTL 扫除 + statusFlow 观测面
│   │       │   └── di/MemoryModule.kt · memoryModule：Room memory.db destructive + 三 DAO + MemoryRepository + consolidator/scheduler 装配（**scheduler 以 AutomationRoundsCounter 别名二次暴露——编排器消费窄口**；**turns 必须 Lazy 断构造环**——eager 会在冷启动把 SessionTurnService→HeadlessTurnRunner→ChatGenerationHost 拉进环 StackOverflow；SessionTurnService 实现住 feature:chat，Koin 运行时解析）
│   │       └── test/java/com/mine/minechat/core/memory/
│   │           ├── guard/MemoryContentGuardTest.kt · 护栏 8 例（身份证/卡号正反例〔含空格卡〕/SSN/手机号与流水号不误杀/干净文本直通）
│   │           ├── store/ · 名字规范 6 例 + frontmatter 5 例 + 写三态 15 例（Fakes 四元组键 + 重命名/撞名例）+ 助手域 5 例（同名三域互不串/两栏同名共存）+ 历史流 3 例（含 usage 两列往返）+ SESSION 放行 + **常驻保持 3 例（写入/str_replace+追加/重命名后 pinned/sortOrder 不被整行替换清零）+ 全列排序 2 例（2026-11-10：新文件排全列末尾 max+1 / reorder 全量重写·开关不动序）**
│   │           ├── tool/ · M2 域分流 7 例（缺省 assistant / global 显式 / 无助手可读错误 / 缺省读三段 / 同路径两域各读各的 / edit / delete）+ session 3 例（写 SESSION 域 / 读 session 域同路径不串 / 无会话语境可读错误）+ **MEMORY 溯源 2 例（2026-11-09 派发统一：会话路 write 落源会话 SESSION 域与源助手域 / 全局沉淀无父级两域全关只写 GLOBAL）——语境全部从 ToolCallContext 调用身份解析（FakeSessionRepo）**
│   │           └── consolidate/ · 转录裁轮 6 例 + 进度差集 7 例 + **派发统一版提示词面（2026-11-09）：预设形状与内置地板同构（main+世界书两槽+chatHistory）/ 会话路任务短指令不含清单基线 / EXTRACTION 纪律 / map-reduce 组装**（两键进度互不干扰；CONVERSATION_SYSTEM/GLOBAL_SYSTEM 断言迁 MemoryPresets——core:domain）
│   ├── mobile/                     · 手机自动化操控引擎（Mobile use M1+M2+M3；Android library · namespace com.mine.minechat.core.mobile · 依赖 core:model/domain + serialization/coroutines/Koin + shizuku api/provider；方案 → design/功能/MobileUse/方案.md——无障碍 + 视觉 + ADB 三通道操控其他 App，不进 workenv）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（workenv 模板同款 + shizuku 13.1.5 两件 + aidl 开关 + consumerProguardFiles）
│   │   ├── consumer-rules.pro      · Shizuku UserService keep 规则（MobileShellService 按类名反射加载 + AIDL 按名匹配，R8 混淆即断链）
│   │   ├── src/main/aidl/com/mine/minechat/core/mobile/IMobileShellService.aidl · UserService 接口（exec=1 / destroy=16777114——Shizuku 解绑终止事务固定码）
│   │   ├── AndroidManifest.xml     · 服务与入口声明（manifest merger 并入 app，app 壳零手写）：无障碍服务 exported=true 供系统设置发现 + MobileCaptureService（mediaProjection FGS）+ ShizukuProvider（authorities=${applicationId}.shizuku，AGP 自动注入）
│   │   └── src/
│   │       ├── main/res/xml/mobile_accessibility_service.xml · 服务配置（canRetrieveWindowContent + canPerformGestures + flagReportViewIds/RetrieveInteractiveWindows/IncludeNotImportantViews + 三事件 typeWindowStateChanged|typeWindowContentChanged|typeNotificationStateChanged，100ms 节流）
│   │       ├── main/res/values/strings.xml · 服务 label/描述（系统无障碍设置页展示）
│   │       ├── main/java/com/mine/minechat/core/mobile/
│   │       │   ├── MobileAccessibilityService.kt · 服务薄壳（系统创建/绑定）：onServiceConnected/onAccessibilityEvent/onDestroy 全转发桥（KoinComponent inject），零业务
│   │       │   ├── MobileCapture.kt · 视觉通道单例（M2 + 旋转修复）：attach 建投影回调+初始采集面 + capture 取帧（**每次取帧前经 DisplayManager 现查屏幕真实尺寸〔display 级 getRealMetrics，不吃调用方锁屏方向影响〕，尺寸变化 = 旋转 ⇒ 保留投影重建虚拟屏与采集画布**；ImageReader 行跨度裁剪；静止回缓存帧/首帧 1.5s 等待）+ release + ready 状态流；MobileCaptureController.start = 授权启动口（app 壳调）
│   │       │   ├── MobileCaptureService.kt · 视觉通道前台服务（M2）：onStartCommand 先 startForeground（Q+ 带 mediaProjection 类型）再 getMediaProjection（API 34+ 顺序铁律；33+ Type-Safe getParcelableExtra）；onDestroy release；进程死 = 授权失效重授
│   │       │   ├── MobileAdb.kt · ADB（Shizuku）通道单例（M3）：三态流（binder 生死 + 授权结果监听驱动；refreshState READY 即惰性绑 UserService，binder 死自动重绑）+ requestPermission + run（经 IMobileShellService.exec，首次绑定 3s 等待，exit=N 解析）；⚠ newProcess 13.1.5 已私有化，UserService 为官方指定替代
│   │       │   ├── MobileShellService.kt · Shizuku UserService 执行体（M3，shell uid 进程里跑）：Runtime.exec 单条命令 + 双 reader 线程 + waitFor 超时强杀 + 30K 帽；destroy 事务随解绑终止进程；类名被混淆即断链（keep 见 consumer-rules.pro）
│   │       │   ├── MobileBridge.kt · 桥（Koin single，服务↔工具唯一通道）：enabled 状态流 + events SharedFlow + 前台窗口快照 + **allRoots()（M3 多窗口补全：活动窗根 + service.windows 全根，弹窗/菜单/对话框独立 window）** + 通知/Toast 缓冲（帽 20，type 分流）+ tap/longPress/swipe 手势 + **swipeCoords（无障碍/ADB 两通道共用算式）** + globalAction + launchApp + 剪贴板 get/set + refreshEnabledFromSettings；SERVICE_DISABLED_HINT 统一引导文案
│   │       │   ├── MobileNodeFinder.kt · 节点查找/命中/快照（M3 起全签名多根：find/nearestTextHits/focusedEditable 遍历全窗口根 + snapshotWindows 合成树；click 可点祖先上溯帽 5 + setText；MobileHit（bounds+center））
│   │       │   ├── MobileUiTree.kt · 瘦身 XML 序列化（纯 JVM 可单测，D9 口径）：非 full 只留「可交互或带文本」节点（跳过者后代上提）+ 深度帽 30/文本帽 500/产出帽 30K（超限附截断标记）+ XML 转义；MobileNode/MobileTreeOptions 数据面
│   │       │   ├── MobileStatusRepositoryImpl.kt · 状态口实现（enabled 流 = 桥；captureReady 流 = MobileCapture；adbState 流 = MobileAdb；requestAdbPermission 转发；refresh = IO 重查系统设置 + ADB 状态）
│   │       │   ├── tool/            · mobile_* 二十件（组 MOBILE_TOOL_ID；❌ 前缀归工具层 mobileErr，服务未启用统一 requireService 回引导）
│   │       │   │   ├── MobileTools.kt · 聚合口 mobileTools(bridge, capture, adb, shotDir) 二十件 + 工具层共用小件（mobileErr/requireService/formatHits/schemaProp/opt* 参数提取）
│   │       │   │   ├── MobileReadTools.kt · 感知五件：dump_ui（**多窗口合成树 + via_adb 档：uiautomator dump 全量 XML，30K 截断**）/ find_element（多根查找+miss 候选）/ get_current_app / read_notifications / read_toast
│   │       │   │   ├── MobileActionTools.kt · 手势四件：tap / long_press / swipe（**三件无障碍被拦截时 ADB input 自动回退，未授权给引导**——adbFallback 共用件）/ system_action
│   │       │   │   ├── MobileElementTools.kt · 控件四件：click_element / input_text（多根查找）/ launch_app / scroll_to_element（查→滑→450ms 循环）
│   │       │   │   ├── MobileScreenshotTool.kt · mobile_screenshot（M2 视觉通道 + 旋转修复）：截屏（capture 前现查尺寸跟随旋转）→最长边 1568 降采样→JPEG 85 落 cacheDir→images+modelImages 双通道回传（先取帧后读屏，换算基准与帧同拍）+ 坐标换算式
│   │       │   │   ├── MobileAppTools.kt · 系统族三件（M2）：list_apps / get_app_info / open_url——PackageManager/Intent，不依赖无障碍
│   │       │   │   ├── MobileSystemTools.kt · 剪贴板两件（M2）：clipboard_get（Android 10+ 仅前台可读）/ clipboard_set
│   │       │   │   ├── MobileAdbShellTool.kt · mobile_adb_shell（M3 危险模式）：裸 shell **approval=ASK 走分发管道审批卡** + approvalDisplay 覆写命令原文；非零 exit 原样回填供模型自纠
│   │       │   │   └── MobileWaitTools.kt · wait_for 同步原语：等元素（多根）/等包名前台/固定等待，事件驱动非轮询，超时非错误
│   │       │   └── di/MobileModule.kt · mobileModule：MobileBridge + MobileCapture + MobileAdb(androidContext()) 三 single + MobileStatusRepository 绑定（三依赖）
│   │       └── test/java/com/mine/minechat/core/mobile/
│   │           └── MobileUiTreeTest.kt · 序列化/裁剪单测 7 例（精简过滤+后代上提 / full 全保留 / 深度帽标记 / 文本帽 / 预算截断标记 / XML 转义 / bounds 与交互标志格式）；M2/M3 增量无纯函数（capture/pm/adb 均设备态），以编译+真机为准
│   ├── skill/                     · 技能引擎（#72 M6 D8；Kotlin JVM · java-library · 依赖 core:domain api + core:model + serialization/coroutines；技能 = 全局文件资产 filesDir/skills/<name>/SKILL.md〔Agent Skills 开放标准宽容子集〕，文件系统即真相无 Room；设计定稿 = design/功能/工具补全/方案.md D8 增补版——全局目录 + 宿主直读 + workenv skills/ 第三根 + proot /skills bind 原地执行）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（core:domain api + core:model + serialization + coroutines；jupiter 三件套 + coroutines-test）
│   │   └── src/
│   │       ├── main/java/com/mine/minechat/core/skill/
│   │       │   ├── SkillFrontmatter.kt · frontmatter 解析与模板（宽容子集：必填 name+description 单层 key: value，未知字段〔when_to_use/paths/license 等〕一律忽略；结构不符/缺必填 = 整条丢弃 null 绝不放行半残技能；description 1024 截断；template() 新建模板含引导正文；catalogLine 编目行）
│   │       │   ├── ProjectSkills.kt · 发现项目 Skill 并解析其 YAML 目录字段
│   │       │   ├── SkillRepositoryImpl.kt · SkillRepository 实现（skillsDir 文件系统即真相：目录 bundle `<name>/SKILL.md` + 平铺 `<name>.md` 双形态扫描；**create = mkdirs only——SKILL.md 不自动生成，用户详情页自建〔2026-11-10 用户裁定〕+ skillMdTemplate 模板口〔frontmatter 唯一权威〕**；tree 目录级浏览〔目录优先名称序〕；readText 1MB 上限；失败态一律 null/false + errorMessage 绝不抛；**路径守卫 = skillDir canonicalFile 前缀校验 + `..` 前缀入口拒**；sanitizeName 允许中文〔目录名即技能名〕拒分隔符/点开头；companion catalogDigest sha256 编目摘要〔L1 目录注入「变化才重发」判据，注入管线后续增量〕）
│   │       │   └── tool/SkillTools.kt · skill_list（编目：name+description 分流表；**只列 SKILL.md 在场的可加载技能——缺它进编目只会误导模型命中后调 skill 失败**）+ skill(name)（SKILL.md 全文回传 = 显式注入零隐式管线；尾注指路 workenv skills/ 根读附属文件与 shell 跑脚本）+ skillTools(repo) 聚合口；组 = SKILL_TOOL_ID，审批默认 ALLOW（纯读；脚本执行走 workenv_shell 既有 ASK 闸）
│   │       └── test/java/com/mine/minechat/core/skill/
│   │           ├── SkillFrontmatterTest.kt · 解析契约 8 例（标准含未知字段宽容/缺 description 拒/缺 name 拒/无 frontmatter null/未闭合 null/模板回环/超长截断/编目行格式）
│   │           ├── SkillRepositoryImplTest.kt · 仓库契约 11 例（创建只建目录+SKILL.md 自建全链/模板含 frontmatter/读 SKILL.md/技能缺席 null/撞名拒/非法名拒/../越界全拒〔入口一道守卫〕/删条目拒删根+整删/平铺形态/坏 frontmatter 降级描述仍列出/digest 稳定且敏感；@TempDir 真盘）
│   │           ├── ProjectSkillsTest.kt · 验证标准布局、YAML 和目录作用域
│   │           └── tool/SkillToolsTest.kt · 工具契约 4 例（空目录可读/编目+全文回传含 workenv 指路/缺技能 ❌/缺参 ❌ + 组断言）
│   ├── renderengine/               · 渲染引擎（Android library · markdown 侧 vendored JetBrains/markdown，原包名 org.intellij.markdown = 可对上游 rebase，改动带 [MineChat patch] 标记，清单见 NOTICE.md；公式侧 latex-renderer 直接依赖不 vendor，com.hrm.* 唯一接触点 = latex/LatexEngine.kt）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── AndroidManifest.xml     · 模块清单（空壳）
│   │   ├── LICENSE                 · Apache 2.0 全文（上游原件拷贝）
│   │   ├── NOTICE.md               · vendor 溯源档案：来源/范围/改动清单（Apache 2.0 §4 声明，改动处行内 [MineChat patch] 标记）/rebase 上游流程/公式引擎落地记录（坐标·适配层·五项验证全绿·旧 jlatexmath 引擎铲除记录）
│   │   ├── CLAUDE.md               · 模块铁律（子目录记忆文件，进入本目录自动加载：原包名=vendored 可 rebase/com.mine.minechat.core.renderengine=自研/改动带 [MineChat patch] 标记/CommonDefs 重做合并/com.hrm.* 只准 latex 适配层/latex-renderer 单坐标伞包禁用/vendored 不受行数规范/回归门/rebase 流程）
│   │   └── src/main/java/
│   │       ├── com/mine/minechat/core/renderengine/latex/LatexEngine.kt · 公式适配层（自研）：latexConfig + LatexFormula 块级原语（LRU BlockLatexBitmapCache 8MB，命中同步直绘；未命中 BlockPlaceholder 占位异步回填）+ 测量通道 LocalLatexMeasurer/LatexInlineMeasurer；feature 层禁止 import com.hrm.*；内核 internal（见 NOTICE.md）
│   │       └── org/intellij/markdown/ · vendored 上游源码树（96 .kt + 3 .flex 词法模板；vendored 不逐一列举——顶层 IElementType/MarkdownElementType(s)/MarkdownTokenTypes/MarkdownParsingException/ExperimentalApi + ast/ flavours/（commonmark·gfm·space）html/ lexer/ parser/ 五目录，改动清单见 NOTICE.md）
│   ├── editor/                     · **高级文本编辑器（2026-11-14 立项，面向工作区大文本）**：公共件，认识「文本」不认识任何业务实体；渲染模型 = **分块虚拟化**（LazyColumn 里每块独立 BasicTextField，屏幕外不组合 ⇒ 排版成本恒等于可见区，与文件大小/格式无关——这是大文件可编辑的数学基础，BasicTextField 自身不做布局虚拟化）；文本模型 = 间隙缓冲 + 行偏移 IntArray（增量维护，刻意不用 String/List&lt;String&gt;/全文快照撤销）；容量 = 动态上限 `min(堆×0.35÷2.2, 64MB)` 下限 8MB + 三档降级（可编辑→只读→外部打开）；回归门 = :core:editor:testDebugUnitTest
│   │   ├── build.gradle.kts        · [构建配置·不展开]（android-library + compose，api 暴露 core:model + core:highlight）
│   │   ├── AndroidManifest.xml     · 模块清单（Android library）
│   │   └── src/
│   │       ├── main/java/com/mine/minechat/core/editor/
│   │       │   ├── doc/TextBuffer.kt · 间隙缓冲（gap buffer）：一个 CharArray + 中间空洞，插入/删除都发生在洞上；不用 String 的理由 = 每次按键全量复制（10MB 文档一次几十 MB 分配）；indexOf 跨洞查询供行索引增量重建
│   │       │   ├── doc/LineIndex.kt · 行起始偏移索引（单一 IntArray + 二分）：增量维护依据 = 编辑点之前的行不动、被删区间的行消失、之后的保留行统一平移 delta、新增行只可能落在新文本插入区间内；边界经 400 步随机对拍钉住
│   │       │   ├── doc/EditorDocument.kt · 文档模型（唯一构造入口 `of()`）：行读/块切分/块回灌/撤销重做/脏标记/修订号；撤销存**操作增量**不存全文快照（否则十几步 OOM）且有界 UNDO_LIMIT=200（整块回灌下无界会撑成全文数十倍）；**块回灌绝不做 trimEnd+补换行归一化**——那会吞掉块尾多个空行（输入被吃）、并让「全选块内容删除」永远删不掉末尾换行
│   │       │   ├── format/FileKind.kt · 文件种类（决定着色语法 / 等宽与否），Text = 纯文本不是「不支持」而是「不着色」
│   │       │   ├── format/FileKindResolver.kt · 格式识别三级（完整文件名 → 复合后缀 → 单后缀），认不出回落 Text 永不抛；覆盖 md/json/yaml/toml/xml/html/css/js/ts/kt/java/py/c/cpp/sh/sql + 无后缀文件名（Dockerfile/Makefile/.gitignore/gradlew 等）
│   │       │   ├── limit/EditorLimits.kt · 容量策略纯函数：动态可编辑上限 + 三档降级判定 + 大文件默认关换行
│   │       │   ├── ui/AdvancedEditorUiState.kt · 页面状态（加载/错误/文档/只读原因/编码/换行/保存中/一次性提示）
│   │       │   ├── ui/AdvancedEditorPage.kt · 页面本体（唯一对外入口）：套公共 SettingsPage 骨架（**collapsible=false → 顶栏恒定居顶**；`contentScrollable=false` 因分块列表自滚）⇒ 状态栏 inset / IME inset / SurfaceContainer 底色 / 材质系统配方全由骨架承担；内容 = 分块虚拟列表 + 状态栏 + 空/错/加载态 + 顶栏动作区（**只留保存**，撤销入口已按用户令撤掉；只读标）；**脏态返回双路径拦截**——顶栏返回与系统返回（`BackHandler(enabled = dirty)`）都先弹 ConfirmDialog，绝不静默丢改动
│   │       │   ├── source/EditorSource.kt · **编辑数据源契约**（core:editor 对外入口）：`text: Flow<String>` / `currentText()` / `updateText()` / `readOnly` / `title`；**不含 save()**（写状态 ≠ 持久化，落库归宿主业务），**暴露 String 层**不引入第二份文档状态
│   │       │   ├── source/EditorSessionRegistry.kt · **跨 NavEntry 会话注册表**：`register`/`get`（**幂等**，Activity 重建后编辑器会重新 get）/`remove`/`removeByHost`；普通类非 object —— 作用域 = NavHost，防多 NavHost 串会话与漏清理滞留
│   │       │   ├── source/LocalEditorSessions.kt · 注册表 CompositionLocal（static），未装配直接 error（装配漏 = 编码错误，早失败）
│   │       │   ├── ui/EditorSourcePage.kt · **通用编辑页**：从 EditorSource 建文档、整块回灌即实时写宿主、外部变化双向回流、`onSave = null`（无保存钮）、**Pop 零回写**
│   │       │   ├── test · source/EditorSessionRegistryTest.kt · 会话注册表契约 6 例（同实例 / get 幂等 / 未知返 null / remove 只删目标 / removeByHost / 同 id 重注册覆盖）
│   │       │   ├── ui/ReadOnlyViewerUiState.kt · **只读浏览状态（M1.5）**：持窗口化源 + 已加载页缓存（页号 → 行），`PAGE_LINES=200`；不清求全文
│   │       │   ├── ui/ReadOnlyTextPage.kt · **只读浏览页（M1.5，可看至 200MB）**：LazyColumn 分页（item 数 = ceil(行数/200)），每页进可见区才读盘 ⇒ 屏幕外不占内存，「能滚多远」只受磁盘限制不受堆限制；与 AdvancedEditorPage 语义互斥（超可编辑上限才走本页，绝不尝试编辑大文件）
│   │       │   ├── ui/EditorCursorFollow.kt · 分块编辑光标跟随：真实光标矩形与键盘高度联动外层列表
│   │       │   ├── ui/EditableBlock.kt · 单块编辑面（10MB 能成立的关键单元）：只装 blockLines 行，块内编辑回灌文档为一次撤销单位
│   │       │   └── ui/VisibleBlockHighlighter.kt · 可见块着色器（token → **不跨行**的样式区间）：跨 '\n' 的 addStyle 会着色不均/整段丢失（SyntaxMP 文档实证），故按行切分；只染可见块与染全文排版等价
│   │       └── test/java/com/mine/minechat/core/editor/ · 回归门 65 例：TextBufferTest（7，含 500 步随机对拍）/ LineIndexTest（8，含 400 步随机对拍与全量重建逐项对拍）/ EditorDocumentTest（17，含 200 步随机对拍 + 块回灌不吞输入三例）/ FileKindResolverTest（7）/ EditorLimitsTest（8，含同文件跨堆降档）/ VisibleBlockHighlighterTest（7，含「区间不跨换行」不变量）
├── highlight/                  · 代码语法高亮（**自研轻量词法扫描器**，纯 Kotlin JVM 零依赖；全模块回归 300 行硬限；配色/渲染禁止回填本模块（归 designsystem/feature:chat）；5 门语言，加语言=加文件+注册一行；溯源登记 → NOTICE.md ②；回归门 = :core:highlight:test）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（纯 JVM 模板照 core:domain：kotlin.jvm + java-library，JVM 17，JUnit5）
│   │   ├── NOTICE.md               · 模块档案：现行架构速览（公开 API / 规则模型 / 无状态引擎 / 注册表与规模）+ 外来源码溯源登记（移植链 · AGPL 途经 · 许可实况）+ 行为基线（已知退化：JS 正则字面量、`<style>` 内文等）+ 测试基线（方法与结构锁）+ 消费方表（色板/映射/缓存，均在模块外）
│   │   ├── CLAUDE.md               · 模块铁律（子目录记忆文件，进入本目录自动加载：包名一律 com.mine.minechat.core.highlight/纯 Kotlin JVM 零 Android·Compose·Koin/引擎不变式（无状态·无灾难回溯·规则顺序=优先级·拼回不变式）/加语言=加文件+注册一行（顺序无关，无自动检测）/配色与渲染禁止回填本模块/300 行硬限适用（无豁免）/退化是预期基线/回归门/唯一消费方 feature:chat 只走公开 API）
│   │   └── src/
│   │       ├── main/java/com/mine/minechat/core/highlight/ · 自研引擎树（10 .kt；不逐一列举——顶层 HighlightToken.kt（Plain/Styled 两型 token）+ CodeHighlighter.kt（公开门面：highlight/supports，未收录语言退纯文本）+ core/（Syntax.kt 规则模型+DSL + HighlightEngine.kt 无状态线性扫描器，每次调用自建 Matcher）+ languages/（Languages.kt 注册表（名字/别名解析 + 内部语法表）+ 五语言一文件：PythonLanguage/JavaScriptLanguage/KotlinLanguage/JsonLanguage/XmlLanguage，各带私有内部语法（f-string / 模板串内文），Xml 的 `<script>` 内文结构性交 javascript 子语言））
│   │       └── test/java/com/mine/minechat/core/highlight/ · 回归门 19 例（JUnit5）：Samples.kt（5 语言语料）+ LanguageGoldenTest.kt（6 例：逐语言 scope 断言 + roundtrip + token 计数结构锁 python31/xml15/json18/kotlin19/js20）+ CodeHighlighterTest.kt（13 例：空串/未知语言·plaintext 退化/别名覆盖/大小写·空白容错/别名唯一性/每语言逐前缀 roundtrip/截断词素/空白输入/多线程共享实例与串行一致/热并发 200 次稳定）
│   ├── a2ui/                     · **A2UI 愈合器（2026-11-12 迁入，方案档案 D3——自研独立可删位）**：纯 Kotlin JVM 零 Android 依赖（依赖 core:model 取协议常量 + kotlinx-serialization-json）；⚠ 替代关系写死：谷歌日后发布 Kotlin Agent SDK 时本模块整体删除换同接口 adapter——对外只暴露两个纯函数件（流分裂器 + 信封读取器）；回归门 = :core:a2ui:test 23 例
│   │   ├── src/main/java/com/mine/minechat/core/a2ui/ · A2uiStreamSplitter.kt（模型文本流逐 chunk 喂入 → Prose/BlockOpened/BlockAppended/BlockClosed 四类事件：哨兵标签跨 chunk 劈半续扫〔真前缀尾巴扣住不放行〕+ 紧邻 markdown 栅栏双侧剥除 + 块内只认闭标签）+ A2uiEnvelopeReader.kt（块体 → 已闭合信封规范 JSON 串：半截元素丢弃已闭合照收〔信封级渐进派生源〕+ 愈合〔尾逗号/字符串裸换行·Tab 按内容收下/弯引号拉直两段取优〕+ 元素级隔离烂元素截停 + blockBodyOf 剥标签；移植自官方 TS Agent SDK json-reader 语义）
│   │   └── src/test/java/com/mine/minechat/core/a2ui/ · A2uiStreamSplitterTest 9 例（劈半不丢不裂/前缀扣住/栅栏剥除含跨 chunk/多块/假标签不误伤/收口语义）+ A2uiEnvelopeReaderTest 14 例（渐进闭合数递增/半截丢弃/愈合规则/嵌套保真/unicode/blockBodyOf）——TS 测试套件为移植验收底稿
│   ├── repository/                 · 实现层（Android library · 依赖 domain/model/database/datastore/network）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（单测显式声明 kotlinx-coroutines-core——往返测试直接依赖 runBlocking，不靠 testImplementation 继承）
│   │   ├── AndroidManifest.xml     · 模块清单（Android library）
│   │   ├── src/main/java/com/mine/minechat/core/repository/
│   │       ├── Mappers.kt          · 实体↔领域模型映射（Provider/Assistant/Session/Message/McpServer；Assistant 含 ST 绑定列与引用 id 回填、knowledgeBaseId/workenvId/imageModelId 软引用直通（image 2026-10-18 v31）、**思考三列↔Map<ProviderType, ThinkingConfig>**（columnStringFor 按协议比对：等于该协议默认就存空串〔基准是该协议默认而非 OpenAI 口径的 ThinkingConfig()，否则会把 Gemini/Claude 默认误判成已自定义〕；putColumn 空串/解析失败不落键⇒读取侧回退协议默认；两 codec 自 MappersCodec.kt 拆入〔2026-10-18 加 image_model_id 触线 300 硬门，按「超出即拆文件」分家〕）；Session 段含 parentSessionId + originMessageId 出生锚直通（行随消息存亡）+ **config 快照直通**（`toColumnString` ↔ `configFromColumn`，坏 JSON 回退 null + 哨兵日志、行不丢）+ **sessionType（枚举↔TEXT，坏值回落 MAIN）与 depth 直通**；message.role 未知值回落 Assistant 并落一行 MineLog.w（TAG=ChatRole）；**message.source null 回落 MessageSource.USER（2026-11-04 v48：旧行/用户输入语义不变，读侧不引入静默第三态）**；压缩四列同名同序直通；stats_* 五列→GenerationStats（全 null 双哨兵判空，2026-10-17）；last_* 三列→lastUsage（2026-10-22 上下文环）；**McpServer.args 编解码改 JSON 数组往返（2026-11-03：旧逗号拼接把 `--filter=a,b` 拆错——写侧 toJsonArrayString、读侧 MappersCodec.parseArgsColumn 宽容兼容旧行）**；Model 段在 MappersModel.kt）
│   │       ├── MappersModel.kt     · Model↔ModelEntity 映射（Mappers.kt 守 300 行硬门，Model 段独立成本文件；含 contextTokens + 采样双件 temperature/topP 双向直通〔#70 D11〕 + wire_id 空串防御回退主键 + modalities 逗号列表解析）
│   │       ├── MappersCodec.kt     · 库列 JSON 编解码 codec（自 Mappers.kt 拆出守 300 硬门）：toJsonArrayString/fromJsonArrayString（列表列）+ **parseArgsColumn（mcp_server.args 宽容读：JSON 数组优先、旧逗号格式回退切分，2026-11-03——与 modalities 不同源：那是枚举 name 恒无逗号，参数是自由文本）** + columnStringFor/putColumn（思考三协议列）+ **toColumnString/configFromColumn（session.config 会话快照列：整包编码、坏 JSON 回退 null + 哨兵 W，行不丢）**；消费方 = Mappers.kt 与 TavernMappers.kt 同包 internal 互见
│   │       ├── TavernMappers.kt    · ST 组装管线实体↔领域模型映射（Preset/WorldBook/Regex；值对象 JSON 列 + 枚举↔整数·名称 + modelParams @Serializable 编解码；WorldBookEntry 全字段直通含 caseSensitive/matchWholeWords）
│   │       ├── SessionPermissionStoreImpl.kt · 会话权限配置持久化适配器
│   │       ├── SelectionStoreImpl.kt · 选中态实现（委托 SelectionDataStore：DataStore 权威源 + SP 启动镜像两口直透；setAssistantAndSession 直透）
│   │       ├── SettingsRepositoryImpl.kt · 个性化设置实现（settings DataStore 两域分仓委托：常规域走 SettingsDataStore、偏好域走 PreferenceSettingsDataStore〔2026-10-14 拆分〕；四个 Snapshot 口直透各自镜像快照）
│   │       ├── ProviderRepositoryImpl.kt · 提供商 Room 实现（**providers 流只出 `kind=MODEL`**——语音渠道由语音仓直接走 DAO，永不进这条流；upsert 保留库内 kind 与 sort_order，种类是身份不可改；delete 在事务内删提供商〔模型随 FK 级联〕+ 调 AssistantDao.clearOrphanModelRefs 清助手侧悬空软引用——级联碰不到无 FK 的列）
│   │       ├── ModelRepositoryImpl.kt · 模型 Room 实现（UUID 主键铸造 + (providerId, wireId) 查重；providerName 仅 join 填充展示；delete 在事务内删行 + 调 AssistantDao.clearOrphanModelRefs 清助手侧悬空软引用）
│   │       ├── AssistantRepositoryImpl.kt · 助手 Room 实现（assistants = Eagerly stateIn 热流 + assistantsSnapshot 同步快照 + assistantsNow 直查〔见接口 KDoc〕；getById 回填全局世界书/正则引用 id，upsert 事务内同步两张连接表；新建助手从 GLOBAL 种子物化〔applyTo 18 键 + 种子 chatModelId 非空带进 assistant.modelId，2026-10-27〕；**v2：memoryAuto 保留逻辑退役（键已删）**；delete 后补一次 sweepOrphans——FK 级联只删消息行，磁盘附件文件不归外键管；**2026-11-14 删除守卫补 a1：`check(id != DEFAULT_ASSISTANT_ID)`——UI 藏删除入口的关系闸下沉到逻辑层，AI 工具/内部调用同口径**）
│   │       ├── PresetRepositoryImpl.kt · 预设 Room 实现（头+明细聚合，withTransaction 原子重建明细，保 created_at；**delete 对 BUILTIN_PRESET_IDS 抛可读错误**——内置预设不可删，UI 灰显之外的第二道防线）
│   │       ├── WorldBookRepositoryImpl.kt · 世界书 Room 实现（头+明细聚合，getByIds 保引用序·缺失跳过；ensurePrivateBook 有则取第一本/无则自动建默认名「世界书」；**2026-11-14 delete 守卫：`check(ownerAssistantId == null)`——私有书是助手组成部分（UI 无独立删除入口），删除闸下沉到逻辑层**）
│   │       ├── RegexRepositoryImpl.kt · 正则 Room 实现（单表三来源，observeByPreset/observeByGroup Flow 映射，getByIds 保引用序·缺失跳过）
│   │       ├── RegexGroupRepositoryImpl.kt · 全局正则组实现（组流+计数流 combine；create 生成 UUID；delete 同事务先删组内脚本再删组行）
│   │       ├── ConfigSnapshotRows.kt · 配置层行 ↔ 领域快照唯一编解码（v41）：`SessionConfig.toConfigRow(scope, ownerId)` / `ConfigSnapshotEntity.toSessionConfig()` / `Assistant.toConfigPayload()`（两个引用 id 列表刻意不进 payload，真相留连接表）
│   │       ├── ConfigRepositoryImpl.kt · 全局层实现（v43）：`scope = GLOBAL` 全库唯一一行（owner_id = ""），缺行 = 出厂默认 `SessionConfig()`（读时兜底，无需播种步骤）；updateGlobal 同值零落库
│   │       ├── AutomationRepositoryImpl.kt · 自动化仓库实现：entity ↔ domain 映射 + **triggers JSON 数组序列化（v2：ListSerializer 多态，坏行容错空集）+ 三件套三列往返** + CRUD + run 历史 + TTL 清扫
│   │       ├── SessionRepositoryImpl.kt · 会话 Room 实现（置顶 / 重命名 / 批量删除；**updateConfig = #47 分流写的会话侧唯一写口**——读改写一跳、transform 内自决哨兵回退、不存在静默跳过、**transform 原样返回（同值）= 零落库**〔不写行/不刷 updatedAt/不触发 Flow 重发，2026-10-26 承接思考·压缩「同值早退」从调用方迁进写口〕；delete(单个) 与 delete(批量) 共用**同一事务**：`subtreeIds` 展开根+后代 → 删会话行（消息由 FK 级联）→ 删各自 SESSION config；附件仍按引用集另清（2026-10-31 事务化+递归子树）；sessionIdsOfAssistant 直透 DAO idsByAssistant（2026-11-03）；latestWithMessages = 删除回退口（EXISTS message 最近一条，配置投影同 getById）
│   │       ├── SessionForkOps.kt · **分叉/全量/窗口 fork 事务体（2026-11-09 派发统一 + v2 forkAll 提取）**：branchAll 全量拷贝（会话行〔标题+「（分支）」、不置顶、MAIN/父空/深度 0〕+ 配置快照行 + **forkAll 整棵消息树**——行重铸 id 唯一口径：消息/分片新 UUID，parent/版本组/摘要折叠锚在 map 成对改写；插入序 = BFS 分层父先子后〔摘要行 created_at 晚于下游，按时间排不安全〕；树不变量破坏直接抛）/ **forkAll（v2：branchAll 与 forkFull 共用的树拷贝体——拷进已存在的目标会话，自动化 CHILD×指定会话「copy 整个主会话」）** / forkWindow 窗口拷贝（链序线性化：首条挂 null、逐条挂前一条、每条自成版本组；并发缺行跳过；折叠锚保留原值——折叠区间通常不在窗内）
│   │       ├── SessionForker.kt · SessionForkRepository 实现（事务边界 + id 铸造，事务体在 SessionForkOps；**v2 + forkFull = forkAll 整树拷进既有目标**）
│   │       ├── MessagePartType.kt · `message_part.type` 字面量唯一权威（internal object）：THINKING/TOOL/TEXT/IMAGE/DOCUMENT/SUMMARY/DELIVERABLE/**A2UI（2026-11-12 迁入：content = 标签全文 raw）**；⚠ 写侧落库用常量、读侧 toPart 比的也是同批常量，改名不会报错，库里既有行静默落进 `else -> null` 被丢；internal 而非 private 供同模块契约测试读到常量本身
│   │       ├── MessageTimeline.kt · 时间线重组纯函数：flattenTimeline（一趟建 byGroup/firstChildOf 索引；根检测三级回退、代表 isSelected→versionIndex 最小回退、孩子挂代表行 id 取 createdAt 最早、visited 防环）+ buildVersions（每 id→全组有序 id）+ resolveRepresentative（代表解析规则成函数，flattenTimeline 与 insertSummary 门卫共用防各写一份漂移）
│   │       ├── SessionQueryImpl.kt · 会话检索实现（#72 M3）：消息全文 = message_part LIKE（标题按命中会话去重解析）+ 事件日志 = SessionLogSource 读口 payload 过滤保最近（行截 300 字）；RepositoryModule 装配 FileSessionLogSource 同 session-log 根
│   │       ├── MessageRepositoryImpl.kt · 消息树 Room 实现（分叉树：孩子挂选中版本行 id，is_selected 即分支指针；getTimeline 单事务同快照、映射走 Dispatchers.Default、distinctBy{id} 防 key 崩溃；delete/resetAfter 后补附件清扫 + 子代理孤儿扫除；appendAssistant/regenerate 带 stats 五列与 last_* 三列；**append 两入口带同会话门卫 requireSameSessionParent——跨会话父当场炸而非等读侧根检测兜底成错树（2026-11-03）**；**regenerate/editMessage 的 version_index 在事务内取 max+1——事务外计算并发撞号（2026-11-03）**；**isAttachmentReferenced 覆真 EXISTS 查询〔#84 引用守卫，types=image/document 单表无 JOIN〕**；摘要增删事务体见下两行）
│   │       ├── WebSearchSettingsRepositoryImpl.kt · 网页搜索集合与实例的 DataStore 事务
│   │       ├── MessagePartMapping.kt · message_part 行 ↔ ChatMessagePart 的**唯一互转点**（读侧 toPart〔else 收容未知 type 且只记一行 MineLog.w，行仍在库〕/ partsOf / groupPartsByMessage；写侧 toPartEntity / persistParts；冗余正文 joinedText）；护栏 = MessagePartTypeCoverageTest
│   │       ├── MessageSummaryOps.kt · 上下文压缩摘要行增删事务体（insert 四道门卫全抛异常、⚠ **先插摘要行→再改挂(谓词排除摘要自身)**〔2026-10-27 真机外键 787 事故定稿：旧「先改挂」序把下游 parent_id 指向不存在的行当场炸；简单对调又自环〕；unfold 改挂回→断言叶子→删行，不复用 delete；MessageRepositoryImpl 两行委托；假 DAO（RepositoryTestSupport）镜像外键校验作回归护栏）
│   │       ├── MessageVersionOps.kt · 同轮新版本追加事务体（2026-11-03 自 MessageRepositoryImpl 拆出守 300 硬门，同 MessageSummaryOps 先例）：regenerate（继承 parent、max+1、清场置选中、stats/last_usage 全列）+ edit（role/modelId 继承原行、id 换新开新分支）；⚠ **version_index 在事务内取 max+1**——事务外计算并发撞号（护栏 = MessageWriteGuardTest）
│   │       ├── TransactionRunner.kt · 事务边界注入缝：suspend fun <R> run(block) 把 RoomDatabase.withTransaction 挡在接口后，生产实现 RoomTransactionRunner（RepositoryModule 装配 RoomTransactionRunner(get())）；本模块单测跑纯 JVM 无 Android/Room，而最需测的恰是事务体，有此缝单测才能驱动真实仓储实现而非另抄等价逻辑
│   │       ├── StorageStatsRepositoryImpl.kt · 数据详情占用实现（SQL 侧 SUM 聚合 + 只取 path 轻量查询，两读同事务同快照；归纳抽顶层 internal accumulateStorageStats 可 JVM 单测；fileSize() 经 localPathOf 解码；摘要分片计入文本桶；⚠ 图片/文件组的 byteTotal/charTotal 是 path 串长，必须忽略只取 partCount（StorageStatsAggTest 锁死））
│   │       ├── UsageStatsRepositoryImpl.kt · 主页用量统计实现（1 次 DAO 单遍聚合（loadHomeUsageSnapshot）；今日零点 = 设备本地时区换算 epoch millis 直比 created_at；token 在 impl 层相加 prompt+completion；userRole 由本层传 ChatRole.User.name——枚举只能在这一层读（core:database 不依赖 core:model），写侧同表达式契约闭合；有意不加结果缓存（one-shot 新鲜度承重））
│   │       ├── McpServerRepositoryImpl.kt · MCP 服务器实现（委托 McpServerDao；upsert 保留 sort_order/created_at，servers Flow 映射）
│   │       ├── FlowRepositoryImpl.kt · 流程图实现（#65 M0：委托 FlowDao；payload 整包 JSON 编解码〔ignoreUnknownKeys 容旧〕，坏 JSON 回 null 记 W 绝不静默换默认；save 保 created_at；含 toFlowGraph/toEntity 映射对）
│   │       ├── FlowExecutionRepositoryImpl.kt · 运行快照与事件事务保存、并发合并、启动中断标记。
│   │       ├── ToolDescriptionRepositoryImpl.kt · 工具描述覆盖实现（委托 ToolDescriptionDataStore）
│   │       ├── ToolSettingsRepositoryImpl.kt · 工具级配置实现：委托 ToolSettingsDataStore（hanimeCookie + mcpLongTask 两键；D7 两轴已于 2026-11-10 退役）
│   │       ├── VoiceProfilesRepositoryImpl.kt · 语音配置落盘到 VOICE provider 与 model。密钥独存，播放方式保存在能力 JSON。
│   │       ├── security/ApiKeyCipher.kt · api_key 落盘编解码（接口 + Android Keystore AES-256-GCM 实现：密钥不可导出、`enc:v1:<base64(iv||ct)>` 落盘、无前缀旧明文兼容读、解密失败回空串+日志）
│   │       ├── SpeechSoundCacheImpl.kt · cacheDir/tts 朗读缓存实现，流式 PCM 缓存由 PcmWavCache 读写。
│   │       ├── PcmWavCache.kt · 后台逐块写音频，整段成功后发布 WAV，按 PCM 分块读取。
│   │       ├── R2MediaStore.kt · 直连 R2 的图片哈希、对象键与读取签名。
│   │       ├── MediaRepositoryImpl.kt · 网关配置、保存、短链与本机原件映射。
│   │       ├── ReplyImageRepositoryImpl.kt · 自动生图回执与原回复图片事务。
│   │       ├── AttachmentRepositoryImpl.kt · 附件垃圾回收实现（Android library 侧唯一需 androidContext() 者）：clearPending 删 cacheDir/pending 全部文件 + 清 camera_* 残留；sweepOrphans = loadAllAttachmentPaths 经 localPathOf 解引用集 → 比 filesDir/upload 枚举，未引用且 mtime 早于 cutoff（年龄闸）者删；文件 IO 在 Dispatchers.IO
│   │       └── di/RepositoryModule.kt · repositoryModule：绑定 domain 接口→实现 + includes(database/dataStore/network)；ApiKeyCipher 单例（Keystore），Provider/VoiceProfiles 两实现共用；SelectionStore 单例（ChatSelection 消费，启动指针 DataStore）；Assistant/Session/Message 三实现均注入 AttachmentRepository——五条 FK 级联删除路径事务后补 sweepOrphans；Message/Provider/Model 三实现均接 RoomTransactionRunner(get())（删除与软引用清扫必须同事务）；MessageRepositoryImpl 另注子代理孤儿扫除口（v36：{ get<SessionRepository>().sweepOrphanChildren() }）；AutomationRepository 绑定（taskDao/runDao 两参）；schedule 存档注册已退役（schedule_* 工具切 AutomationRepository）；**SessionForkRepository 绑定 SessionForker（2026-11-09 分叉/窗口 fork）**
│   │   └── src/test/java/com/mine/minechat/core/repository/
│   │       ├── MessagePartTypeContractTest.kt · type 字面量 = 库中存量字面量契约 1 例（与 ChatRoleContractTest 同族）：7 个常量逐个对字面量；⚠ 最刺眼的是 summary——老 APK 回读同一库时 toPart 没这个分支，摘要 part 消失（行仍在库），用户看到压缩过的历史整段不见
│   │       ├── ModelContextTokensRoundTripTest.kt · contextTokens 往返保真 3 例（0 / 128000 / 同批字段一并往返）：守的是「toEntity·toDomain 两处手写清单漏一列不编译错」——存进去的窗口读回变 0（未手填），表单看着是空的、压缩按默认 262000 静默生效而不报错
│   │       ├── ModelCapabilityConfigRoundTripTest.kt · capability_config 往返 2 例（TTS JSON 原样往返 / 未配置空串）：非 CHAT 能力参数（voice/format/protocol/path）落库不丢
│   │       ├── VoiceProfilesRepositoryImplTest.kt · 语音配置落盘往返测试，覆盖连接隔离、密钥独存、启用态以及无模型的多音色配置。
│   │       ├── McpArgsMappingTest.kt · mcp_server.args 列编解码契约 4 例（2026-11-03）：含逗号参数整存整取 / 落库形态 = JSON 数组（旧逗号拼接停写）/ 旧逗号行宽容读回切分 / 空参与空串往返空表
│   │       ├── PcmWavCacheTest.kt · 验证 WAV 成功发布、分块读取和取消清理。
│   │       ├── MessageLastUsageRoundTripTest.kt · 最后一轮 usage 三列往返保真 2 例（三列真值 / 全空为 null）：上下文环的分子来源，漏列不编译错但环会永远只剩轨道
│   │       ├── AssistantCompressPercentsRoundTripTest.kt · 压缩两比例往返保真 4 例（关闭档 0 / 真值 75 与 35 / 取值域上界不被夹掉 / 同批压缩列一并往返〔compressModelId、compressTargetTokens〕）：守的是与上一条同源的**静默丢失**——漏一列不编译错，拨好的触发比例读回变 0（= 关闭自动）或默认 30%，界面看着像「我没开过」；口径 = design/功能/自动压缩/方案.md §3.1
│   │       ├── PromptModeRoundTripTest.kt · assistant.prompt_mode 列往返保真 4 例（SIMPLE 默认 / PRESET 真值 / 库列脏值回退 SIMPLE 不崩 / 同批绑定列防串位）：守映射两侧不漏列不串位——拨好的档位读回变 SIMPLE = 「ST 没生效了」静默丢失；会话侧（config 快照）的守门 = SessionConfigRoundTripTest；口径 = design/功能/提示词模式路由/方案.md
│   │       ├── SessionConfigRoundTripTest.kt · session.config 快照列（v38）往返保真 + 创建定型契约 6 例（null 往返 / **整包 16 键真值往返不丢不串** / 坏 JSON 回退 null 行不丢 / 同批列防串位 + `SessionConfig.of` **全键拷入定型**〔漏键 = 哨兵回退 = 快照制被静默打穿〕+ 定型后助手再改不影响快照）：口径 = design/功能/会话配置快照化/方案.md
│   │       ├── AssistantWorkEnvRoundTripTest.kt · workenvId 往返保真 3 例（未绑定空串 / 真值 UUID / 同批软引用列一并往返〔knowledgeBaseId、presetId、modelId〕）：守的是与前两条同源的**静默丢失**——漏一列不编译错，绑好的工作区读回变 ""（=未绑定），工具报「未绑定」而界面看着像「我没绑过」；唯一权威 = DB 列 assistant.workenv_id（v23→v24）；口径 = design/功能/workenv/方案.md D2
│   │       ├── AssistantImageModelRoundTripTest.kt · imageModelId 往返保真 3 例（2026-10-18 图片生成 M1，形态同 workenvId 版）：未绑定空串 / 真值 id / 同批软引用列一并往返不串位；唯一权威 = DB 列 assistant.image_model_id（v31 清库加列）；静默丢失形态 = 绑好的生图模型读回 ""，工具报「未绑定」而界面看着像绑过
│   │       ├── SummaryFoldTreeTest.kt · 摘要行插进树后选中链形状单测 4 例（行构造器手摆不走 Room；树形态契约见 design/功能/上下文压缩/方案.md §4）：摘要插在折叠段之后、flattenTimeline 不改即穿过（摘要就是链上普通节点）/ tail fork 多孩子整体改挂后取到的仍是压缩前 createdAt 最早者 / 读取窗口从摘要行起算 / 未压缩会话窗口是全量
│   │       ├── SummaryFoldRoundTripTest.kt · 摘要插入→展开往返单测 10 例（驱动真实 MessageRepositoryImpl，经 TransactionRunner 注入缝绕开 Room）：往返后整张表逐字段回原状 / 展开不碰折叠点之后对话（含前置断言：先证「带着孩子删摘要行会级联删下游」防伪绿）/ fork 多孩子往返回样 / 四门卫各一例（非选中版本行/链尾/跨会话/不存在）+ 展开侧两例（非摘要行/不存在）
│   │       ├── SessionForkOpsTest.kt · **分叉/窗口 fork 事务体单测（2026-11-09 派发统一）**：branch 全量拷贝（id 重铸 / parent·版本组·摘要折叠锚成对改写 / 同轮版本拷后仍同组 / 配置行随拷）/ 摘要折叠链形保真（父先子后不靠时间序 + 折叠锚集内改写集外置空）/ 源不存在 false / forkWindow 链序线性化（首条挂 null、逐条挂前一条、每条自成版本组、并发缺行跳过）/ 空窗口零写入
│   │       ├── MessageWriteGuardTest.kt · 消息写入守卫 5 例（2026-11-03，驱动真实 MessageRepositoryImpl + 假 DAO）：appendUser/appendAssistant 跨会话父当场炸且零落库 / 幽灵父当场炸 / 同会话父正常落库 / 连续两次重生成各得新版本号（1、2——事务内 max+1，撞号即红）且组内恒单选
│   │       ├── ReplyImageRepositoryTest.kt · 并发预约、原回复关联和删除竞态验证。
│   │       ├── RepositoryTestSupport.kt · 仓储测试脚手架：内存版 MessageDao/MessagePartDao + StubAttachmentRepository + DirectExecutor；⚠ 第一原则 = 宁可过度忠实实现危险行为，也不为测试好过而阉割——FakeMessageDao.deleteById 复刻 SQLite ON DELETE CASCADE 递归级联删，简化成只删本行则「展开不删下游」永远为真（假绿比红更危险）；统计聚合三方法一律 error() 炸出不返回假数（引用守卫同律：FakeMessagePartDao.isAttachmentReferenced 亦 error()）
│   │       ├── TimelineTestSupport.kt · 测试共用行构造器 testMsg（默认「自成一组、被选中」的最小 MessageEntity，四个测试文件共用）
│   │       ├── TimelineFlattenTest.kt · flattenTimeline 单测 11 例（ChatGPT 式分叉树语义）：空表/线性链/编辑开新分支旧下游隐藏/回切先前版本子树恢复/左右切换两版本各挂各下游/下游延续跨版本/重生成切版本下游随分支/根组选中非 v0/同版本多孩子取最早/组内无选中回退最小 version_index/环状坏数据 visited 终止（JUnit5）
│   │       ├── TimelineEdgeCaseTest.kt · 边界/坏数据 10 例：同组两版本共父下游互不干扰 / 组内两条 isSelected 取行序首条 / 无选中且下标平局取首条 / 孤儿父回退 / 无根无孤儿第三级兜底返回全部行 / 环状坏数据出口去重前有重复行、去重后唯一（防 LazyColumn key 崩溃）/ 版本图每 id 映射全组按下标升序 / 版本图平局保持行序 / 版本图空表
│   │       ├── TimelineOracleTest.kt · 新旧实现**逐项对拍**：legacyFlatten/legacyVersions = 整改前旧算法（O(n²)）逐字副本只读 oracle；200 组随机构造树（多版本组/零或两条选中/孤儿父/成环/时间戳小范围高平局/行序打乱）断言新旧 flatten 与 versions **逐项相等**，并带生成器退化守卫（多节点 ≥60、深链 ≥10、重复行路径 ≥1）
│   │       ├── WebSearchConfigTest.kt · 搜索连接的旧配置兼容和实例化测试
│   │       ├── MessagePartTypeCoverageTest.kt · type 字面量读侧完备性护栏 4 例（三方对拍：反射取常量集 ↔ 显式样本表 ↔ 读分支）：每个常量都有样本且有读分支、每个样本经落库读回与原文相等、未知 type 丢弃分片并留恰好一行 W、已知分片零日志（热路径禁记）
│   │       ├── MessagePartExtraColumnsRoundTripTest.kt · tool_call_id / signature 两列往返保真 6 例（2026-10-28 B 轮）：tool 行存原调用 id / thinking 行存签名、老行保持 null 不伪造、空白值不入库、两类列互不串味——跨任务原样回传的落库前提
│   │       ├── ChatRoleMappingCoverageTest.kt · role 读侧完备性 2 例：每个 ChatRole 往返不落静默默认且零日志、未知 role 仍回落 Assistant 但恰好一行 W（带原始列值与 message.id）
│   │       ├── MessageSourceRoundTripTest.kt · source 往返契约 2 例（2026-11-04 #68）：appendUser 六种 source 原样落列且读回一致、旧行 source=null 回落 USER（历史行语义不变）
│   │       ├── CapturingLogSink.kt · 测试用 MineLog 采集汇点（非测试类）：供上两条断言「该记的记了、不该记的没记」
│   │       └── StorageStatsAggTest.kt · 数据详情归纳单测 7 例：text/thinking/tool 合并累加且按助手分组 / ⚠ 图片·文件组的 byteTotal·charTotal 必须被忽略只取 partCount（同名列对不同 type 含义不同）/ 文件行按磁盘大小累加、缺失路径计零仍计个数 / 百分号转义附件 url 解码后计入真实字节（带前置断言防伪绿）/ 非 file 协议 url 计零不抛 / 归属助手取不到不抛且总数照计 / 未知 type 只建账不累加；type 字面量按落库 wire 值写死钉线格式
│   └── designsystem/               · 设计系统（Android library · namespace com.mine.minechat.core.designsystem · 依赖 core:model）
│       ├── build.gradle.kts        · [构建配置·不展开]（含 androidTest 三件：testInstrumentationRunner + debugImplementation ui-test-manifest（createComposeRule 宿主 Activity）+ junit/test-runner/ui-test-junit4，版本由 Compose BoM 管）
│       ├── AndroidManifest.xml     · 模块清单（Android library）
│       ├── src/main/
│           ├── assets/icons/       · 品牌 logo SVG（官方全彩/黑白；文件名可带 `-on-light`/`-on-dark` 明暗变体），只住 {provider,model,tools} 子目录——存量以目录为准，解析器也只扫这三目录，根目录不许放散件 [不逐一列举·见 design/claude/ops.md §1.4]
│           ├── java/com/mine/minechat/core/designsystem/
│           │   ├── format/         · UI 层共享格式化
│           │   │   └── CompactNumber.kt · 数字缩写 k/m（<1000 原样、≥1000 用 k、≥100万用 m，四舍五入一位小数、尾数 .0 省略）；公开面 Long.compactNumber() + Int 宽化重载（免调用方 toLong()）；⚠ 同文件 Float.oneDecimal() 刻意不上提——仍只有 chat 一个消费方，两次法则不成立，留原文件 private
│           │   │   └── CodeSpanStyles.kt · **语法 scope → SpanStyle 唯一映射表（2026-11-14 自 feature:chat 上提）**：出现第二个消费方（core:editor 编辑面）后触发两次法则，映射只能有一份否则配色必然漂移；codeSpanStyleFor 带层级逐层回退、耗尽落 fallback；配色与映射同处一地（色板本来就在本模块 theme/CodeHighlightColors.kt）
│           │   ├── theme/          · 主题（颜色/字体/尺寸/形状）
│           │   │   ├── Theme.kt            · 主题入口（明暗 / 动态色 / 预设主题合并 / LocalTextColors + LocalContentColor 全局默认装配）
│           │   │   ├── PresetTheme.kt      · 预设主题枚举
│           │   │   ├── PresetFont.kt       · 预设字体组（英文槽 + 中文槽合成 FontFamily + JetBrainsMono）
│           │   │   ├── CustomFont.kt     · 自定义字体解析（latinPath/cjkPath → Font(File) 合成 FontFamily，英文槽优先）
│           │   │   ├── CustomThemeScheme.kt · 自定义主题一次性生成（一色@2021/2025 官方派生（variant/contrastLevel 已参数化开放）· 两色/三色@融合 harmonize 手工板 · 两色@spec2026 SchemeCmf）+ 烘焙/冻结读取
│           │   │   ├── ColorSchemeArgb.kt · ColorScheme ↔ 48 槽 ARGB Long 列表扁平化（冻结持久化格式）
│           │   │   ├── Type.kt             · 字体排版
│           │   │   ├── Shape.kt            · 形状（圆角）
│           │   │   ├── Dimens.kt           · 尺寸 / 间距
│           │   │   ├── NoOverscrollFactory.kt · 空回弹工厂（internal object）：把 overscroll 关成「硬边界」——factory 缺失会回落默认回弹，故须提供真实但不做事的实例
│           │   │   ├── GlassStyle.kt       · 毛玻璃共享配方（glassHazeStyle 多彩 tint + glassBorderColor 描边：深色=白高光 16%、浅色=outlineVariant 发丝线；GlassTintAlpha 0.6 internal——同时是 MineSolid 混色权重；消费方收敛至 theme/style 渲染收口一处，两次法则）
│           │   │   ├── ExtendColors.kt     · 扩展颜色槽
│           │   │   ├── TextColors.kt      · 文字颜色语义层（全局 #74）：AppTextColors 8 角色闭集由 48 槽派生——primary=onSurface / secondary=onSurfaceVariant / tertiary 低对比二分钳 ≥3:1 / disabled=onSurface@38% / link=primary / danger=error / success·warning=extendColors 9 档；textColors() 唯一派生口 + MaterialTheme.textColors；业务 Text 禁直读 colorScheme
│           │   │   ├── ContextRingColors.kt · 上下文环两档色（output/input 取中性灰阶 gray7/gray10，随 LocalDarkMode 自动换算明暗；**无 track 档**——空着的部分就是胶囊 1dp 透明缝本身，2026-10-25）
│           │   │   ├── CodeHighlightColors.kt · 代码语法高亮色板：15 语义槽位 + 明暗两工厂 + compositionLocalOf + MaterialTheme.codeHighlightColors 访问器；色值取自 Atom One 官方配色（零依赖定性，溯源见 core/highlight/NOTICE.md ②）；⚠ 唯一偏离 = fallback 取主题 onSurface——未着色文本须与主题正文同色（代码块底 surfaceContainer）；Theme.kt 按明暗 provide；配色规矩见 design/claude/ui-rules.md
│           │   │   ├── color/              · Material Color Utilities 色彩引擎（HCT，43 文件，vendored 不逐一列举）
│           │   │   ├── style/             · 表面风格抽象层（方案 → design/功能/材质系统/方案.md P1；前身 表面风格/方案.md）：组件只交「槽位 + 形状 + 采样源」，不认识具体风格；槽位契约 13 槽冻结（加槽兼容、改语义违约）
│           │   │   │   ├── SurfaceSpec.kt     · 材质 Spec 层（配置态纯数据可序列化，P1）：ColorSpec（Scheme/Extend/GlassBorder/Blend/Absolute 色源）+ FillSpec（None/Solid/Gradient〔P4〕/Image〔P4：ImageSource Uri|Resource，不存 Painter〕）+ EffectSpec（Glass/Grain）+ StrokeSpec + SurfaceSpec
│           │   │   │   ├── SurfaceSpecPacks.kt · SurfaceSlot 13 槽枚举 + SurfaceSpecPack 槽位容器 + mineGlassSpecs/mineSolidSpecs 两内置包（配方与旧 pack 逐值对齐：块面 16dp/输入框 12dp/发丝 1dp/颗粒 0.2）+ surfaceSpecPack(useGlass) 选择口
│           │   │   │   ├── SurfaceEngine.kt    · 表面引擎 = 全树唯一渲染派发层：颜色唯一来源 = 主题（SchemeColorSlot）；输出四种填充（无色/纯色/渐变/图片，渐变图片暂无消费方）；玻璃判据唯一居住地（glassEnabled × 采样源在位）+ resolveColorSpec/resolveSurfaceStyle（Spec→SurfaceStyle）+ LocalSurfaceEngine（默认玻璃关）+ rememberSurfaceEngine + surface(slot) 环境重载（取最近祖先 Backdrop，D15）+ solidStyle/solidColor（内联件主题纯色快捷解析）；页面根注入一次，全树单槽解析；无配置层（Spec 由代码声明：内置包/内联）
│           │   │   │   ├── Backdrop.kt       · 背景作用域（D15/D16）：Backdrop(hazeState, depth) + LocalBackdrop（最近祖先背景）+ MaxGlassDepth=2 嵌套预算 + backdropHazeFor 纯提取（深度超预算玻璃降颗粒）
│           │   │   │   ├── SurfaceStyle.kt    · 渲染态数据模型：SurfaceFill（Solid 平涂 / Grain 平色+softlight 颗粒 / **Gradient 渐变（色站+CSS 语义角度，P4）** / Glass tint+已解析 HazeBlurStyle）+ SurfaceStroke + SurfaceStyle(fill, stroke, elevation) + untinted()（气泡关 = 无色玻璃 / 完全隐身）
│           │   │   │   ├── GrainTexture.kt    · 噪点贴图登记处（GrainTextures.softNoise）+ 进程级 BitmapShader REPEAT Brush 缓存（物理像素平铺、一张只解码一次）
│           │   │   │   └── SurfaceModifier.kt · Modifier.surface 渲染唯一收口：shadow（最外层）→ 填充（Glass=clip+hazeBlur 无源降级 tint；Grain=clip+同层两笔底色+颗粒；Gradient=clip+drawBehind 渐变〔端点按节点尺寸求，CSS 语义角度〕；Image=clip+未就绪保守 scrim 黑0.5/就绪 Crop 覆盖铺图+可读性遮罩〔P4〕；Solid=background(color, shape)）→ 描边；零组合期调用；gradientEndpoints/coverPlacement 纯数学
│           │   │   └── preset/             · 2 套预设主题（品牌蓝 + Claude）；主题 id 命中不到即回落首个（`Theme.kt` 内联 `PresetThemes.first()`）
│           │   │       ├── BrandPreset.kt   · 品牌蓝（primary #1F6FEB）
│           │   │       └── ClaudePreset.kt  · Claude
│           │   ├── component/      · 公共组件（两次法则上提于此）
│           │   │   ├── BrandIcon.kt        · 品牌 SVG **内部渲染器**（internal；不对外派发）：按 `LocalDarkMode.current` 选 `-on-light`/`-on-dark` 变体；剪影随 onSurface 着色 / 真彩原样；背景由 `EntityIcon` 统一画
│           │   │   ├── BrandIconResolver.kt · 品牌名→资产解析（provider/model/tools 三子目录清单缓存 + 各类别匹配链：提供商 **精确 slug→人工别名→未命中回字母**（无正则/无模糊，`N` 不再误中 tencentcloud）/ **模型 一图标一规则：`modelKeyOf` 归一化（只留最后一个 `/` 之后 → 从首字符起连续取英文字母/数字，撞到别的字符即停，不枚举连接符 → 小写）+ `modelIconKeyFor` 查 `MODEL_ICON_ALIASES`（归一化名与别名集合任一成员完全相等；未登记按图标基名 1:1）——**正则链 matchBrand/BRAND_\* 十八条已整体拆除（2026-11-11 用户令）**；别名现状：hunyuan={hy3,hy4,tencent}、openai={gpt}、agnesai={agnes}、qwen={qwen3,qwen4}/ 工具 精确+别名；**文件名解析 `slug[-color][-on-light|-on-dark|-light|-dark]` → base/light/dark 变体，按当前主题选**；产出 BrandAsset(fileName, silhouette)，剪影判定按文件缓存）
│           │   │   ├── SvgSilhouette.kt    · SVG 剪影判定 isSilhouetteSvg（纯文本解析 fill/stroke/stop-color，属性式与样式式都收，fill-opacity/fill-rule/stroke-width 天然不命中）：只写 currentColor / 黑白灰且 ≤1 色 = 剪影 → 随主题着色；写死任何有色相颜色 = 真彩 → 原样固色；保守边界（双灰度画稿 / 渐变写死色 / 认不出的色名如 gold / url(#)）一律判真彩
│           │   │   ├── BottomCreateToolbar.kt · 底部悬浮「创建」工具条（胶囊按钮图标+文字，滚离顶部收起纯图标；唯一消费方 = 世界书详情）
│           │   │   ├── CardGroup.kt        · 卡片分组容器公共 API 面（item 支持可选 onLongClick；DslMarker + CardGroupScope DSL + CardGroup 容器 + Preview；实现件在 CardGroupEntries.kt）
│           │   │   ├── CardGroupEntries.kt · CardGroup 实现件（同包 internal：CardGroupItem/ExpandableItem/Entry 模型 + CardGroupScopeImpl 收集器 + ListItem/ExpandableListItem/Header 三种条目渲染器；internal 不出 designsystem 模块）
│           │   │   ├── MemorySessionList.kt · 沉淀会话平铺列表（2026-11-09 面板分家，记忆页历史弹窗 + 聊天页后台中心沉淀弹窗共用，两次法则；接 MemoryRunList 的班）：行 = 「会话名（左）+ MM-dd HH:mm（右）」侧边栏行式，点行进子会话页；空列表显调用方空态文案
│           │   │   └── [MemoryRunList.kt 已删除 2026-11-09：run 账本行随「沉淀显示 = 会话列表」退役，班由 MemorySessionList 接]
│           │   │   ├── SettingsEntryItem.kt · 设置页「图标条目」统一构建（CardGroupScope 扩展：`settingsEntryItem(onClick, icon, @StringRes headlineRes, supportingRes)`，图标+标题+说明；五大分区复用；参数 `@StringRes` 因 CardGroup 内容 lambda 非 Composable 上下文）
│           │   │   ├── EntityCard.kt       · 实体卡片（全项目列表气泡唯一标准：行首图标内置（默认渲染 EntityIcon，iconType/iconImage/iconModifier 逃生参数，leading 槽位可整体覆盖）/ subtitle 第二行小字 / badge 徽标 / trailing 尾部控件槽位；titleModifier = 名称 Text 的共享元素槽位；覆盖 助手/提供商/预设/世界书/正则/知识库）
│           │   │   ├── EntityIcon.kt       · **全局唯一图标派发器**：`EntityIcon(name,image,type,style)` + `EntityIconStyle(size/contentSize/shape/background/fallbackTextStyle/fallbackColor)` + `EntityIconSpec`；三级内容 image→BrandIcon→首字；背景/圆角/尺寸/内缩/着色统一在本件画，`background = None/SurfaceBright/Custom`，调用方只选语义；`entityAvatarStyle(size)` 提供原 AvatarCircle 观感；ModelCard/EntityCard/OptionRow/消息头/头像全部走它
│           │   │   ├── EntityImage.kt      · 头像 / 实体图标图片共用底座（EntityImage + EntityImageCache，两次法则上提）：① 固定解码尺寸 EntityImageDecodeSize = Size(320,320)（覆盖最大档 88dp×3.5=308px）⇒ 共享元素两端 Coil 记忆缓存键（含 coil#size）**同键**，源端已解码那份目标端直接命中，12MP 原图解码不再落在转场窗口内；② 进程内 SynchronizedLruCache<String, ImageBitmap>（8 条 ≈3.3MB 上界，键 = 图片引用字符串、文件名带时间戳故天然不失效）组合期同步命中即 Image(bitmap) 首帧直画，未命中才回落 AsyncImage 并在 onSuccess 写回（只取 BitmapImage.bitmap 原样引用 + asImageBitmap 包装，不拷贝）
│           │   │   ├── ReadOnlyFieldRow.kt · 只读「标签—值」行（左灰标签 + 右值；`onClick` 非空 = 可点并补行尾尖角，暗示进下一层选）——创建即定型字段的公共行：提供商 API 格式行、语音协议行、TTS 音频格式行共用（两次法则）
│           │   │   ├── PlainToggleRow.kt · **裸开关行（2026-11-10 新，两次法则上提）**：透明无气泡无分区标题，左文字右 Switch（editorSwitchColors）；提供商配置页 / 自动化任务详情页底部「启用」共用
│           │   │   ├── EntityOptionRow.kt  · 单选候选项行（绑定类弹窗统一行：行首 `EntityIconSpec`（不传 → EntityIcon 名称首字 + SurfaceBright 头像底，工作环境仍显「工」）+ 名称 + 可选**副标题**（灰字，用于「名字很像、必须解释差异」的场合，如 OpenAI chat completions vs OpenAI response）+ 行尾 RadioButton 圆圈选中标记〔非对勾〕，整行可点、提交语义归调用方——点行暂选后「确定」或点选即生效皆适用；Tavern 绑定 + 知识库/工作环境/生图模型绑定 + 提供商格式弹层 + 语音协议弹层共用）
│           │   │   ├── EntityActionSheet.kt · 实体三点动作弹层（全项目唯一标准：提供商/预设/正则组/世界书/助手五处共用）：SheetAction 动作模型（destructive = error 红图标文字 / 默认 primary 图标），头部 avatarText 可选首字头像（avatarImage 图片引用），动作行不自动关弹层——收起时机归调用方（预设导出需保持到文件回调）
│           │   │   ├── ConfirmDialog.kt    · 公共中性确认弹窗（title/message/confirmLabel/onDismiss/onConfirm + confirmColor 默认 primary；「删除」红按钮的语义由调用方给，不写死成删除——非删除类确认〔取消选择等〕借它避免按钮读成「删掉这个」）
│           │   │   ├── ConfirmDeleteDialog.kt · 公共删除确认弹窗 = ConfirmDialog 薄委托（按钮走 common_delete 且 error 红 / common_cancel，title/message 参数传入保留各 feature 文案；助手/提供商/预设/世界书/正则组/知识库六处 + 提供商模型卡删除共用）
│           │   │   ├── CreateImportDialog.kt · 新建+导入双按钮弹窗（全项目唯一标准：名称输入 + 主色「新建」实底 + 描边「导入」竖排全宽，取消走 common_cancel；各 feature Host 持草稿与 launcher；预设/世界书/正则组/正则脚本共用）
│           │   │   ├── NewEntryDialog.kt    · 新建条目弹窗（2026-11-11 两次法则上提，工作区/技能文件树共用：名称输入 + 文件/文件夹 FilterChip 二选一〔**两 chip 各 weight(1f) 半宽、两端对齐贴满左右缘**〕；草稿住本件关闭即弃，确认上抛 (name, isDirectory)；文案 common_new_entry_title 等；@Preview）
│           │   │   ├── TextInputDialog.kt  · 单行文本输入弹窗（全项目唯一标准：label/placeholder 可选、confirmEnabled 门控，取消走 common_cancel；背景图 URL/会话重命名/正则组重命名共用；多行编辑弹窗不属本形态不收编）
│           │   │   ├── SharedTransitions.kt · 共享元素转场桥：LocalSharedTransitionScope / LocalNavAnimatedVisibilityScope（app 壳提供）+ Modifier.sharedElementTransition / sharedBoundsTransition（同 key 配对飞行；scope 缺失 no-op，Preview 安全）+ UserProfileSharedKeys（设置用户头 ↔ userprofile 资料页，仅 avatar 整元素 key）
│           │   │   ├── HomeZoomAnchor.kt   · 主页转场锚点桥（跨 feature 协作：chat 胶囊写、app 壳 morph 层读，feature 互禁依赖故住公共层）：HomeZoomAnchor（**pillRect 根坐标矩形** mutableStateOf——Container Transform 的 bounds+圆角 morph 起点，胶囊 onGloballyPositioned 上报整块 bounds；转场为纯变换不重布局 → 锚点天然冻结）+ LocalHomeZoomAnchor（未 provide 时 null → 消费方回退默认胶囊位形，Preview 安全）
│           │   │   ├── NavForeground.kt    · 栈顶信号桥（app 壳 → feature 页面下发「本 Nav 页是否为回退栈顶」）：LocalNavForeground（app 壳 NavForegroundDecorator 逐 entry provide；转场进行中——离场被覆盖 / push 了新页 / 已 pop 出栈——读值立即 false；未 provide 默认 true，Preview/单测安全）；存在理由 = 2026-10-16 手势被吞事故——activity 1.13 起 androidx BackHandler 与 nav3 返回手势 handler 汇入同一 NavigationEventDispatcher 且同优先级后注册者在队头，页面内 enabled 的 BackHandler 会在 push 转场期间抢走手势执行不可见操作；页面 BackHandler 的 enabled 一律以本值为门
│           │   │   ├── SwipeDeleteCard.kt  · 左滑删除卡片
│           │   │   ├── Tag.kt              · 通用标签（两档尺寸 SMALL 32×12/8sp · LARGE 40×15/10sp）
│           │   │   ├── ModelMetaLabel.kt   · 模型元数据中文标签（modelTypeLabel 类型 + modalityLabel 模态，多处消费公共件）
│           │   │   ├── ModelCapsule.kt     · 模型宽胶囊（**品牌 logo + 模型名**，空名 → 占位图标 Settings_Model + noneText 次色；CircleShape 全圆 + surfaceContainerHigh，点击由外层行承载；「标题+副标题+气泡」模型行的气泡件；2026-10-27 上提公共〔两次法则：助手「模型设置」两行 + 全局配置「模型选择」三行，原助手私有 ChatModelCapsule 平移退役〕；@Preview）
│           │   │   ├── ModelCard.kt        · 模型行卡（单列通栏：EntityIcon 32 + 名称 titleMedium 单行省略 + ModelSubtitleText 副标文字行〔类型中文名；仅 CHAT 追加「 · 文本、图像」输入模态，bodySmall 次色〕 + 可选行尾「更多」三点按钮〔onOpenSettings 非空才渲染：More_Vertical 24dp（EntityCard 行尾同款）、热区=按钮本身、子级 clickable 不连带整卡点击；提供商列表接编辑表单，挑选器/选择器传 null 无按钮〕；横内边距/图标间距走 EntityCard 标准（16/12），竖内边距 12 / 名称→副标 2；已添加模型 / 自动获取 / 模型选择器共用，selected = primaryContainer 高亮不打勾；交互 = M3 标准 combinedClickable〔单击抬手即生效 + 同帧涟漪，onLongClick 传 null 即无长按：提供商列表删除 / 选择器取消选择〕——**禁止改回双击手势层**，理由见 ShortDoubleTapGestureLayer 红线）
│           │   │   ├── AppPopover.kt      · **锚点浮层唯一收口件（2026-11-13 全局立法，规则 → ui-rules.md §3.12）**：一个 AppPopover 同时给四件事——① 开合语义 AppPopoverState.toggle()/open()/dismiss()〔+Saver，触发点写 state::toggle，禁写 = true〕② 无焦点 PopupProperties(focusable=false)（不抢窗口焦点 / 不收键盘 / 不断焦点链）③ **拦截层**（开着时全屏透明 focusless Popup 接住点按 = 收：二次点锚点 = 收、点外部 = 收，且**不穿透**到底层控件）④ 返回键归属（自注册 BackHandler，宿主不再逐处补）；两形态 = AppPopover(state)（单锚点）/ AppPopover(expanded, onDismiss)（派生状态，多行共用一张菜单）；为什么拦截层不可省 → focusless 窗口收不到 ACTION_OUTSIDE、Popup 的 onDismissRequest 不触发（FocuslessScrimDialog 同款实证），只改取反会「收了又弹」；⚠ content 内必须再嵌独立窗口浮层（DropdownMenu/Popup），行内直挂布局会被拦截层吃点按；机械闸门 = popoverGate；@Stable 状态 + Saver，Preview 无返回键派发者时跳过 BackHandler
│           │   │   ├── ModelSelectMenu.kt · 公共模型选择菜单，按提供商分组。AppPopover 管理开合，Material3 Popup 定位按实际窗口宽度水平居中，纵向按锚点翻面。
│           │   │   ├── Vibration.kt        · 震动反馈工具
│           │   │   ├── SettingsPage.kt     · 设置页容器（整页单滚动骨架；imePadding 内置；**无 snackbarHost 槽**——2026-10-26 提示条全局单宿主化，宿主 = app 根层 AppSnackbarRoot，页面 `rememberAppSnackbarState().show(...)` 即可；contentScrollable=false 退出滚动模式——内容 Column 高度有界，空态双轴居中 / 自持 LazyColumn 页用，nestedScroll 折叠联动恒在骨架不受影响；**collapsible 参数（2026-11-14 加，默认 true）**：false 换 M3 pinnedScrollBehavior（顶栏恒定居顶、不参与滚动）——编辑器等「边滚边保存、按钮不能跑」的页面用，默认档零影响）
│           │   │   ├── EmptyStateHint.kt   · 列表空态提示（全项目唯一标准，两档规范见 design/claude/ui-rules.md §3.8：bodyMedium 灰字（textColors.secondary）水平居中；整页列表空态双轴居中——调用方传 fillMaxSize + 骨架 contentScrollable 随列表空否 / 页内区块 in-flow 档只传 padding；不自带 fillMaxSize，高度语境归调用方；私有 CenteredHint/CenteredEmptyHint/RegexEmptyHint 变体已铲）
│           │   │   ├── SettingsTabsPage.kt · 页签式设置/编辑页统一骨架（折叠顶栏 + **悬浮底部页签条** + 页签内滚；tabs/selectedTab/onTabSelect 为骨架参数；**content 槽 = `ColumnScope.(Int) -> Unit`**〔2026-10-23：入参 = 该份内容对应的页签字号，动画离场副本拿旧值/进场副本拿新值〕；**悬浮覆盖型**——content 全高 fillMaxSize，SegmentTabRow 药丸**动态撑开**浮于内容之上（左右 pageSideInset 边距内 fillMaxWidth、分段 weight 等分、底边距 segmentTabBottomMargin 28dp〔人因学定型〕，BottomCenter overlay + 投影），**内容从条底下穿过**；**宿主滚动容器 bottom 避让规约 = Dimens.segmentTabClearance（108dp）**，世界书悬浮「添加条目」按钮仍用 fabClearance=88 两 token 分工；键盘沉降〔IME inset 快照态驱动 AnimatedVisibility〕+ 手势条避让骨架统一给；**骨架无左右框（2026-11-13 拆 `horizontalPadding`）**：content 左右全出血，水平边距一律由页面自管（滚动容器外侧静态收 `pageSideInset`，全出血内容如流程图画布不补；聚合页对与独立页共用的列表体外层统一收口、防与 SettingsPage 的框叠双层）——详版 → ui-rules.md「骨架无左右框」；tabs=null 单页形态=世界书详情；imePadding 骨架统一消费——硬约束，CursorFollowTextField 顶起协议的物理前提；记忆（全局/助手）/预设详情/预设条目编辑/世界书详情/世界书条目编辑/知识库详情/工作环境详情/助手思考/提供商详情共用；**无 snackbarHost 槽**（2026-10-26 全局单宿主化，宿主 = app 根层 AppSnackbarRoot）；**2026-10-22 起可选 `bottomBarLeading`/`bottomBarTrailing` 槽**：非空时药丸收窄为 weight、两侧各一枚 44dp 动作圆；**2026-10-31 统一：页签形态恒为翻页器（`swipeable` 与 `contentTransition` 两参数已删、AnimatedContent 分支退役）**——HorizontalPager 横拖跟手/物理吸附、点药丸 = 同一位置被动画送过去、**视口高度恒定**、每页各自独立竖滚；骨架持 `pagerState`（`currentPage+offsetFraction` 经 `derivedStateOf` → `State<Float>` 下传）；气泡横拖由骨架的 `draggable` 回调承担（`Δposition = Δx ÷ 格距`、向右=前进；宿主按页宽换算成 pager 像素写位置、松手 `animateScrollToPage` 吸附；内容 1:1 跟随）；selectedTab 仍是**语义**事实源，**回写只认手势造成的落定**（`SwipeTabSync`）；beyondViewportPageCount=1 预组合相邻页；**手势闸 = 运行时规则**：键盘在场（IME>0）自动关横拖（`userScrollEnabled=false` + 药丸拖动同闸），框内竖滚让位，**无页级台账**）
│           │   │   ├── SettingsTabsPager.kt · 翻页器形态的页签内容分发 + **同步闸 `SwipeTabSync`**（2026-10-27 自骨架文件拆出独立成件守 300 行硬门）：`pagerState` 由骨架持有（= 唯一位置，内容与药丸同读）——本件只做三件事：① 药丸点击（selectedTab 先变）→ animateScrollToPage（先在正位〔currentPage==目标 且 偏移<ε〕则跳过，避免零距离动画白翻滚动状态）；② 拖拽起止〔pagerState.interactionSource 的 Stop/Cancel；气泡拖动经骨架自有 interactionSource 同样记进闸〕→ onDragEnd；③ 落定 consume 掉才回写 selectedTab，药丸点击 invalidate 作废悬挂标记（防 animateScrollToPage 被后一击取消时 isScrollInProgress 回落 + settledPage 抖动的**过路落定**反转点击意图 ⇒ 连点药丸反向弹/页面被拽回）；回写读 rememberUpdatedState；**2026-10-31 起本闸只管语义态、不参与任何动画**（`onProgress` 进度外抛与 `dragging`/`hasPendingDrag` 已删）；契约单测 = SwipeTabSyncTest
│           │   │   ├── SettingsTabsBottomBar.kt · SettingsTabsPage 的悬浮底部页签条实现体（2026-10-27 自骨架文件拆出独立成件守单文件 300 行硬门，行为逐字不变：SegmentTabRow 药丸 BottomCenter overlay wrap 居中 + nav bar 避让 + 28dp 底距；两侧动作圆时变〔圆·药丸(weight)·圆〕一行；键盘沉降 = IME inset 快照态驱动 AnimatedVisibility——弹出即沉降隐藏、收起浮回；2026-10-31 起透传 `position: State<Float>?`（唯一位置）+ `onPositionDrag` / `onPositionDragEnd`（气泡横拖：拖滑块语义，向右=前进）——本件零状态，只排布与透传）
│           │   │   ├── SettingsLayout.kt   · 设置布局（SettingsCollapsingTopBar + rememberSettingsTopAppBarState）；**collapsible 参数（2026-11-14 加，默认 true）**：false = M3 pinned 语义，大标题区整块不组合、标题常驻返回栏且不渐显——供编辑器这类「边滚边操作、按钮位置不能跑」的页面用
│           │   │   ├── SegmentTabRow.kt    · 分段页签条（**动态撑开的悬浮药丸**：父给宽度上限内 fillMaxWidth 撑满〔左右屏幕边距归宿主〕；段高 36/容器 44dp 药丸〔corner 22/18 全圆〕+ 投影 3dp + LocalMinimumInteractiveComponentEnforcement=false 关 M3 48dp 触达虚胖；**滑动窗口**〔maxVisible 默认 3：同屏最多 3 段；**窗口起点 = `segmentWindowStartContinuous`（连续量，跟着位置线性走）**，选中停中格、靠边夹紧；段宽等分 ⇒ 平移 = 起点×等距格；标签层自持 Layout 用无界约束测整条（防父 Box 居中导致整体偏移）、格子 requiredWidth 防逐段压缩；不足一窗时与「全部铺开」逐像素一致；可点范围按窗口四舍五入；整条位移随窗口连续量、**无补间**〕；**唯一位置 + elastic 拉伸**（2026-10-31 定稿；旧「整数窗口 + 260ms 补间」「速度形变」「双 spring」全删）〔`position: State<Float>?` = 外部唯一位置（翻页器给 `currentPage+offsetFraction`，药丸**不自持位置**）；null 时组件自持一个位置弹簧（纯点击宿主用）；指示器 = `SegmentTabMath.indicatorSpan`：以线性位置为中心**对称张开**，张开量 `δ(u) = decelerate(u) − u`（中途峰值 一格+41% 格距、到站收回整格），方向 `[-1,1]` 连续混合（`rememberTabDirection`）⇒ 换向不跳；`onPositionDrag` / `onPositionDragEnd` = 位置第二写入口（`Modifier.draggable`：手指位移 ÷ 格距 = 位置增量，**拖滑块语义、向右=前进**，松手 `SegmentTabMath.settlePage` 吸附；null = 不接手势）；文字色单路连续插值；指示器层在下、透明段文字在上、点击无涟漪〕；页签页唯一标准——SettingsTabsPage / 记忆 sheet / 工具详情页脚；与 SegmentedChoiceRow 的 M3 分段按钮是两个家族）
│           │   │   ├── SegmentTabWindow.kt · 分段页签条**滑动窗口数学**（纯函数，JVM 可测）：segmentVisibleCount = min(总段数, maxVisible)；segmentWindowStart = clamp(selected − (visible−1)/2, 0, count − visible) —— 选中项停中格、靠边夹紧；偶数档取偏左；**2026-10-31 补 `segmentWindowStartContinuous(position, count, visible)`**——同规则连续版，窗口随位置线性移动（废除「整数窗口 + 260ms 补间」：现在字条与指示器同一时钟）
│           │   │   ├── SegmentTabMath.kt · 分段页签条**位置→形状数学**（纯函数，JVM 可测，2026-10-31 elastic 定稿）：`emphasis(position, index)` = 1−|位置−该格|（夹 0..1，拖动连续变色）；`decelerate(u)` = sin(πu/2)（领先边 ease-out）；`stretchFactor(u)` = `decelerate(u) − u`（0..0.2071，两端归零、中途峰值）；`indicatorSpan(localPos, stridePx, slotPx, direction)` = 以线性位置为中心**对称张开** `[center − 半格 − δ, center + 半格 + δ]`，方向 `[-1,1]` 连续混合 ⇒ 换向不跳。与 Material `ElasticTabIndicatorInterpolator` / Flutter `TabIndicatorAnimation.elastic` 同源；生产与测试调用同一份实现（`TabFollowProgressTest` 11 例）
│           │   │   ├── SegmentTabCell.kt · 分段页签**单段 + 行进方向**（2026-10-31 自 `SegmentTabRow.kt` 拆出守 300 行门）：`TabCell`〔requiredWidth 等宽格 + 36dp + 点击无涟漪（indication=null）+ 文字色按 `emphasis` 连续 lerp〕；`rememberTabDirection`〔位置差分归一化到 `[-1,1]` 再指数平滑，`DirectionEpsilon` 以下归零 ⇒ 静置不请求下一帧；连续权重让换向经过「张开量回落」而非硬切〕
│           │   │   ├── TabContentTransition.kt · **页签内容切换动效词汇表**（2026-10-23 用户令「动画是公共的，骨架传入一个参数就能调用」）：enum **Slide〔默认，2026-10-23 用户令真·左右滑：整幅衔接推——进场自 +1 屏宽滑到 0、出场自 0 滑到 −1 屏宽，两条同一 spec 300ms FastOutSlowIn、无淡化、方向按页签字号增减自判；调用方必须 clipToBounds〕** / SharedAxisX〔Material 含蓄版：位移 1/4 宽 + 交叉淡化；用户已否，留可选〕/ FadeThrough〔同级无方向感：出 90ms 缩 0.92 淡出 + 15ms 空档 + 入 210ms 长回淡入〕/ Fade〔纯交叉 150ms〕/ None〔瞬切〕+ `AnimatedContentTransitionScope<Int>.tabContentTransform(kind)` 分发；页面只传枚举、不碰 animation API
│           │   │   ├── PageBackdrop.kt     · 页面/容器背景公共件（D15）：纯色兜底 + 自定义层（渐变/动效）或图片 + 渐变压暗遮罩；自带 hazeSource 采样源并向子树 provide LocalBackdrop——任意页面/侧边栏可各自配背景（嵌套 depth+1，子树玻璃自动改采本层背景）；聊天页 AssistantBackground 是首个消费者
│           │   │   ├── SegmentTabAction.kt · 底部药丸两侧动作圆（2026-10-22）：44dp 圆 + surfaceContainerHigh + 3dp 投影；圆内 20dp 图标或转圈（loading）；enabled=false 降透明度；图标钮必带 contentDescription；转圈⇄图标交接走 Crossfade 200ms 交叉渐变（首次组合不补间 ⇒ 开页不闪）；`badgeCount > 0` 时图标右上角叠**无气泡裸数字**（共享件 `CornerCountBadge`：8sp 中心偏移骑缺口、不参与测量，色 = enabled secondary / 否则 disabled）；提供商详情与记忆页共用
│           │   │   ├── CornerCountBadge.kt · 图标右上角裸数字角标（两次法则上提，SegmentTabAction 获取模型 + 聊天后台中心共用）：`BoxScope` 扩展、8sp Medium、中心偏移 6.5dp 外溢画不参与测量不撑盒、count ≤ 0 不显示、无气泡无底（不套 M3 Badge 容器）
│           │   │   ├── SectionLabel.kt     · 列表分区组头（titleSmall 主色小标题；预设条目页「已挂载/未挂载」+ 世界书详情「条目」共用；零字符串资源）
│           │   │   ├── SegmentedChoiceRow.kt · M3 分段按钮选择行（单选 SegmentedChoiceRow + 多选 SegmentedMultiChoiceRow，泛型 options/label；选中无打勾仅高亮；提供商类型/MCP 传输/模型类型·模态·能力/主题色彩模式/配色方案 9 处手写副本收编）
│           │   │   ├── HollowThumbSlider.kt · 空心环滑块滑条（连续滑条唯一标准：知识库 topK/阈值 + 助手背景不透明度共用）：M3 Slider 只留拖动/吸附/无障碍，视觉全交 HollowSliderTrack 自绘；滑块槽用 2×环宽隐形占位撑出（M3 触摸映射与自绘几何同源）；封装 alpha28 SliderState 重载的 thumb/track 成对插槽，调用方只传 rememberSliderState 的 state；**内部负责写回 `state.value`**（M3 state 重载给了 onValueChange 就不自写 ⇒ 不回写则环不动）
│           │   │   ├── HollowSliderTrack.kt · 空心环轨道层（**全项目滑条唯一轨道实现**，连续 + 离散档位共用）：一笔画完轨道条/环脚印圆缺口/可选档位圆点/空心环；几何唯一口径 = 环心行程取轨道槽整宽（与手指一一对应）、轨道条向槽两侧各外扩一个环外半径 ⇒ 视觉轨道宽 = 滑条宽 − 环外径、环心距轨道两端恒一个环外半径（两端环外缘贴轨道端、整颗环在轨道内）；缺口 = 环外圆本身（与轨道条 PathOperation.Difference，切缝取环心落在挖孔内不可见）⇒ 填充与未活动色贴环外弧相切、环上下不留月牙；圆角端帽与环外圆内切被挖掉 ⇒ 环像塞子收住轨道端；levelCount ≥ 2 才画 6dp 等距档位圆点（左半 activeTickColor / 右半 inactiveTickColor，选中那颗被环心实心点盖住）；draw 阶段读 state 只重绘不重组；另导出 drawHollowRing（18dp/3dp 描边/9dp 实心点）+ hollowTrackCenterX（档位标签落点，与环心同源）+ HollowThumbSize（internal，落点与留白基准）、HollowTrackHeight=16dp（与 M3 SliderTokens 同高）
│           │   │   ├── ThinkingLevelSlider.kt · 思考档位滑条（模型编辑页「思考字段」使用）：Slider 离散吸附 steps=档数−2（M3 只留拖动/吸附/无障碍）+ 公共 HollowSliderTrack 轨道层（levelCount = 档数 ⇒ 档位圆点等距等大、选中那颗被环心实心点盖住，轨道与连续滑条同一套口径）+ 档位名标签行（每格 weight 等宽保整格点按跳档、格内文字按 hollowTrackCenterX 同一落点像素级平移对齐环心、激活 primary 加粗、空名显「—」；档位 <2 不渲染）；零字符串资源、档名全参数传入；alpha28 插槽只挂 SliderState 重载——rememberSliderState 位置传参 + LaunchedEffect 外部档位回同步
│           │   │   ├── WheelSheet.kt       · 通用「密码锁式」滚轮底部弹层（LazyColumn + SnapFlingBehavior；字号/字重 / 温度 / Top-p 共用，到达即停）
│           │   │   ├── SheetDetailSection.kt · 详情页分区（小标题 + 右动作 + surfaceBright 圆角卡；**2026-11-05 SheetDetailPage 退役后仍存**——netcapture 请求/响应头分区与会话配置压缩页消费）
│           │   │   ├── WideCapsule.kt     · 宽胶囊（单行文本，null 显 noneText 占位次色；surfaceContainerHigh 底 + 圆形胶囊）——**2026-10-26 由 feature/assistant 上提**（两次法则：助手绑定页 + 聊天配置弹窗「注入」页两处消费）
│           │   │   ├── ValuePill.kt       · 值胶囊（固定高 32dp / 左右 12dp 内衬的圆形小气泡，单行值文字；尺寸 = `Dimens.valuePill*`）——**设置类行尾「当前值」唯一件**（助手模型配置页 + 偏好外观页 + 全局配置页三处同件同尺寸；两处私有副本已并）
│           │   │   ├── BindingBubble.kt    · 绑定气泡（分区标题独立卡 + 卡内标题行 + 宽胶囊；`onLongClick` 非空才挂长按 = 已绑定时长按解绑）——助手 Tavern 绑定页 / 聊天注入页 / 全局配置页三处同件（原两份私有副本已并）
│           │   │   ├── SingleOptionPickerDialog.kt · 单选弹层（`OptionPickerItem(id,label)` + 公共 EntityOptionRow，点行即选即关、限高内滚）——聊天注入页四类选择 + 全局配置页五类绑定共用
│           │   │   ├── CompressWheels.kt     · 上下文压缩两把滚轮（触发/保留比例）的**档位表与换算**（纯函数 object：triggerEntries/Index/Value + keepEntries/Index/Value，数字一律取 core:model 常量；**表内无「关闭」档**——2026-10-27「手动/自动」枚举上线后关自动的语义由方式枚举承担，OFF/脏值经 triggerIndex 落首档防越界；两次法则：助手「上下文压缩」+ 全局配置「上下文压缩」两分区共用，原助手私有档位表退役）
│           │   │   ├── CompressParamsDialog.kt · 上下文压缩弹窗（两必填数字框：**压缩比** / 保留比例，两框都合法才回传；文案槽 CompressDialogLabels，可选「立即压缩」支）——**聊天配置区专用**（全局配置页 2026-10-27 改独立分区滚轮后退出消费）
│           │   │   ├── EditorFields.kt     · 编辑表单三件套（输入行/开关行/只读下拉；editorFieldColors 透明底 + 聚焦描边/label/光标 = primary / **失焦·失能描边 = outline 槽**〔真·M3 出厂同款；旧 outlineVariant 浅一档在 Claude 主题下与弹窗底近同色不可见，2026-10-21 修正〕；editorSwitchColors 开关 M3 默认配色 App 一款；EditorTextField = 全项目单行/多行输入唯一入口（label 可空 / minLines / maxLines / labelStyle / textStyle / visualTransformation / isError / supportingText，**两分支同口径**；⚠ 单行分支必须 singleLine=true（防软换行不可见 + 回车插 \n 两坑）；多行委托 CursorFollowTextField；**visualTransformation 仅单行分支**〔多行走 OutlinedTextField(state=) 重载无此参数〕；各编辑器页共用）
│           │   │   ├── CompactTextField.kt · 紧凑输入框（BasicTextField + 小圆角底盒，36dp 高 / 8dp 圆角 / 左右 10dp 内衬〔Dimens.compactField*〕，空值显灰色斜体占位、持焦 primary 描边 + bringIntoView 滚入视野；**表格化多框一行**场景专用，与 EditorTextField 明确分家；模型编辑页「思考字段」档位行使用，行高 ~52dp）
│           │   │   ├── CursorFollowTextField.kt · 光标跟随输入框（全项目多行输入标准组件：TextFieldState、min~max 行生长 + 到顶框内滚 + 双向光标跟随 + 键盘 inset 变化向外层可滚祖先发 bringIntoView 顶起请求；效应分置 CursorFieldTextSync/CursorFieldImeLift/CursorFieldFollow 三子件；**colors 默认 = editorFieldColors 统一槽**〔2026-10-21 归一，旧裸出厂与统一槽两档口径曾并存〕；**仅 EditorTextField 多行分支调用，禁止业务侧直调**；圆角统一 editorFieldCorner）
│           │   │   ├── AppSnackbar.kt     · 公共提示条状态与宿主（替代 M3 SnackbarHost；**2026-10-26 全局单宿主化**：`LocalAppSnackbarState` = app 根层 provide 的唯一一份 `AppSnackbarState`，`rememberAppSnackbarState()` = 全局态优先、无根层（@Preview / 弹层本地宿主）时 remember 本地态；`AppSnackbarHost` 唯一挂载点 = `AppSnackbarRoot`（Top 放置 + `safeDrawing(Top+Horizontal)` inset 自适应 + 参照系 = Activity 根盒顶边），`Bottom` 只留给独立窗口层内自挂；抢占式——新提示默认立即顶掉旧条不排队（唯一例外 = 用户已固定的条：新提示进 `queued` 只留最新一条，关固定条后补显）、**时长按语义分档**（2026-10-31）——绿条 3s 自消 / 红条留到点叉 / 固定条不消，唯一判据 `shouldAutoDismiss()`；满宽横条左对齐 bodyLarge、12dp 圆角；语义双色（D7/D7b，值结构对拍 Sonner 0.4.0 richColors）：AppSnackbarType = Success/Error 两值——底/描边/字色走 theme/style 语义双槽与 ExtendColors 档位；右上角手动关闭圆叉（对拍 Sonner showCloseButton：20dp 圆 + 1dp 同系描边 + 12dp AppIcons.Close，无涟漪，点按 dismiss 走 150ms 退场，文字右侧避让 36dp）；恒 MineSolid 语义槽（玻璃线退出 snackbar；表面经 LocalSurfaceEngine 解析语义双槽）；Error 左红竖条已裁；条子本体拆至 AppSnackbarContent.kt 守 300 硬门）
│           │   │   ├── AppSnackbarContent.kt · 提示条本体（2026-10-26 自 AppSnackbar.kt 拆出守 300 硬门；**2026-10-31 折叠/详情/固定**）：`internal AppSnackbarContent`（满宽横条 + 文字左对齐 bodyLarge + 右上角关闭钮 + 底部动作行）+ 私有 SnackbarMessage（收起态 3 行 ellipsis、`onTextLayout.hasVisualOverflow` 真截断才出按钮、展开限高 240dp 内滚、点按整块 = 固定）/ SnackbarFooter（右对齐「详情 / 收起」，固定态前置「已固定」）/ SnackbarCloseButton；高度补间 = 条内 `Column.animateContentSize`（§3.9）；@Preview 已拆至 AppSnackbarPreviews.kt
│           │   │   ├── AppSnackbarPreviews.kt · 提示条 @Preview 四枚（2026-10-31 自 Content 拆出守 300 硬门）：绿条底部宿主 / 红条顶部宿主 / 长报错收起 3 行（「详情」可见）/ 固定+展开态（footer「已固定」+「收起」）
│           │   │   ├── ShimmerBox.kt      · 微光占位块（行业骨架屏样式，自绘 infiniteTransition 不引第三方库：surfaceContainerHighest 灰底 + 白色高光带 1.4s 循环斜扫；尺寸由调用方 modifier 决定；Markdown 图片块加载中占位用，附件图/头像按需再接）
│           │   │   └── ShortDoubleTapGestureLayer.kt · 短双击（200ms）手势层（单击/双击/长按 + 长按拖动位置上报〔onLongPressDrag，2026-11-05 手势选择器用〕+ 长按抬手；覆盖 LocalViewConfiguration 双击窗口，反编译核实经 LayoutNode 下发生效）；**唯一消费方 = 输入区装饰胶囊**——红线：非空 onDoubleTap 会把单击压满一个双击窗口才回调、且本层无 indication（无涟漪/按压态），只有单击动作的行卡禁止使用；要「连点算一次」又不延迟第一击时改在消费方自设窗口
│           │   └── icon/           · 图标（自绘 ImageVector）
│           │       ├── AppIcons.kt     · 统一入口（object AppIcons 聚合 imagevector 全部图标；命名 `页面_作用`，新增图标 = 加一个 Ic_ 文件 + 此处加一行）
│           │       └── imagevector/    · 图标原料（81 个 internal，以目录为准）
│           │           ├── IcAdd.kt               · 新增（加号）
│           │           ├── Ic_Agent.kt           · 通用·Agent / 自动化 / 子代理（齿轮双节点，fill；2026-11-11 换源 design/SVG/automation.svg〔原 agent.svg 双环交叠退役〕——**内容包围盒归一化**：bbox (1.98,3.00)-(22.04,21.00)、中心 (12.0075,12)、最长边 20.06 ⇒ group 等比 0.89724 + pivot(12.0075,12) + 平移 (−0.0075,0) ⇒ 内容最长边 18、中心 (12,12)，源 viewBox「0 0 24 24」不实，见 ui-rules §3.6 铁律 6；消费 = 设置「自动化」入口 / 聊天后台中心「子代理」行 / EventTriggerCard SUBAGENT 源）
│           │           ├── Ic_Assistant_CharacterCard.kt · 助手详情·角色卡（人像+文本行卡片，fill；源 Material Symbols 960 空间换算）
│           │           ├── Ic_Assistant_SystemPrompt.kt  · 助手详情·系统提示（双圆点+双文本行卡片，fill；源 Material Symbols 960 空间换算）
│           │           ├── Ic_Assistant_TavernBinding.kt · 助手详情·Tavern 绑定（圆角方框+中心圆环+顶部圆点 link，fill；源 design/SVG/link.svg，Material Symbols 960 空间换算）
│           │           ├── Ic_Back.kt             · 返回
│           │           ├── Ic_Chat_CopyOutline.kt · 聊天·复制（描边）
│           │           ├── Ic_Chat_Duration.kt    · 聊天·耗时
│           │           ├── Ic_Chat_Edit.kt        · 聊天·编辑消息（方框+铅笔）
│           │           ├── Ic_Chat_Expand.kt      · 聊天·展开（四角全屏框，描边；富内容快照卡「展开钮」= 激活层无障碍主入口）
│           │           ├── Ic_Open_External.kt   · 打开·外部（开放方框 + 右上斜出箭头，描边 1.5；源 design/SVG/share.svg——包围盒 (3,3)-(21,21) 天然居中 (12,12)/最长边 18，源坐标直落 24 栅格；B 类富内容激活层「用其他应用打开」钮，2026-10-28 换图）
│           │           ├── Ic_Refresh.kt         · 刷新（Material Symbols refresh filled 路径；富内容激活层刷新钮，2026-10-11）
│           │           ├── Ic_Save.kt            · 通用·保存（软盘；fill，源 design/SVG/save.svg Material Symbols 960 空间；提供商配置页底部右圆，2026-10-22）
│           │           ├── Ic_Chat_More.kt        · 聊天·更多（横排三点）
│           │           ├── Ic_Chat_Menu.kt        · 聊天·菜单（侧边栏）
│           │           ├── Ic_Chat_New.kt         · 聊天·新建会话（环形箭头 + 中心加号，描边 1.5；源 design/SVG/new-session.svg 原坐标落 24 栅格）
│           │           ├── Ic_Chat_Task.kt        · 聊天·后台中心（三层堆叠，填充形；源 design/SVG/task.svg 原坐标落 24 栅格，顶层菱形靠绕向成孔）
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
│           │           ├── Ic_Model_Get.kt        · 模型·获取（带缺口对号圆，fill；源 design/SVG/modelget.svg Material Symbols 960 空间；圆环右上角留缺口给数字角标让位；提供商模型页获取圆，2026-10-27）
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
│           │           ├── Ic_Layout.kt            · 布局（方框 + 左栏满高 + 右上下两块，实心单 path 四子路径；源 design/SVG/layout.svg，viewBox 0 -960 960 960 经 svg_to_path.py 转换；AppIcons.Layout 唯一入口，消费方 = 偏好设置首页「布局」入口）
│           │           ├── Ic_History.kt           · 历史记录（表盘 + 逆时针箭头，实心单 path 两子路径；源 design/SVG/history_2.svg，viewBox 0 -960 960 960 经 svg_to_path.py 转换；AppIcons.History 全局唯一入口，现存消费方 = 记忆三级页底栏左侧「沉淀历史」钮）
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
│           │           ├── Ic_Settings_Developer.kt · 设置·调试（开发者窗口+三格区块，fill；源 design/SVG/developer_tiaoshi.svg〔Material Symbols 960 栅格 + group 平移〕；偏好首页「调试」入口专用）
│           │           ├── Ic_Settings_Interaction.kt · 设置·交互（当前无消费方，留作原料）
│           │           ├── Ic_Settings_Knowledge.kt  · 设置·知识库（三层数据库圆柱 database，fill；源 design/SVG/rag.svg Material Symbols 960 空间换算（÷40、y+24）；功能配置分区入口（MCP 下方）+ AppIcons.Settings_Knowledge）
│           │           ├── Ic_Settings_Logcat.kt     · 设置·LogCat（系统日志抓取，功能调试分区入口）
│           │           ├── Ic_Settings_Mcp.kt        · 设置·MCP
│           │           ├── Ic_Settings_Mcp_Outline.kt · 设置·MCP（描边，服务器未连接态）
│           │           ├── Ic_Settings_Memory.kt    · 设置·记忆（cookie 曲奇 fill；源 design/SVG/cookie.svg〔24 栅格 + 铁律 6 包围盒归一化 group：scale 0.89910 / 平移 (-0.0017, 0.01)〕，语义类比 = 本地缓存〔有长短期、可增删改查〕；设置功能配置入口 + 助手详情 + 聊天配置区三处共用，AppIcons.Settings_Memory）
│           │           ├── Ic_Settings_Skill.kt    · 设置·技能（skill M6：四角闪星双星 fill 自绘——主星中心 (10.5,13.5) + 右上伴星 (17.8,6.2)，喻「按需点亮的能力包」；设置功能配置入口〔知识库下方、记忆上方〕+ AppIcons.Settings_Skill）
│           │           ├── Ic_Settings_Model.kt      · 设置·模型
│           │           ├── Ic_Settings_Voice.kt      · 听/语音（喇叭 + 两道声波，**描边稿**：fill=null + stroke-width 2 + 圆头圆角，源 design/SVG/speech2.svg〔24 栅格，Heroicons 风格；a 圆弧交 addPathNodes 直解〕；按铁律 6 **描边稿口径（几何包围盒，不含描边半宽）**归一化 group——几何 bbox 19.5、中心 (12,12) 本就居中 ⇒ scale 0.92308 无平移，落墨 19.85×17.89 / 线宽 1.846；⚠ 不可改回 fill 填充；ASR/TTS 共用，设置功能配置入口 + 聊天听按钮 + 输入胶囊语音区，AppIcons.Settings_Voice）
│           │           ├── Ic_Settings_Moon.kt       · 设置·月亮（深色）
│           │           ├── Ic_Settings_Netcapture.kt · 设置·网络捕获（网络请求抓包，功能调试分区入口）
│           │           ├── Ic_Settings_Config.kt     · 全局配置（设计源 design/SVG/config.svg，单 path + EvenOdd；内容包围盒归一化 group 0.360458 + pivot(28.557,27.147) + 平移(-16.557,-15.147) ⇒ 中心 (12,12)、最长边 18；设置通用气泡「全局配置」入口）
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
│           │           ├── Ic_Settings_Flow.kt       · 设置·流程图（#65 M0：上节点 + 分叉连线 + 双下节点，stroke 1.5 圆头自绘〔PathBuilder.roundedRect 私有扩展〕；设置›功能配置›流程图入口 + 聊天配置区「执行模式」tile + AppIcons.Settings_Flow）
│           │           ├── Ic_Workenv_Folder.kt      · 工作环境·目录条目（Material folder 实心；源 design/SVG/workenv_folder.svg；FilesTab 条目行 leading + AppIcons.Workenv_Folder）
│           │           ├── Ic_Workenv_File.kt        · 工作环境·文件条目（Material description 页轮廓 + 两行文字镂空 + 折角；源 design/SVG/workenv_file.svg；FilesTab 条目行 leading）
│           │           ├── Ic_Workenv_Info.kt       · 工作环境·详情（圆框 + i：圆心点 fill + 竖干描边 1.5 同族；自绘对齐 Material Symbols info 风格，包围盒中心 (12,12) 含描边最长边 18；工作区详情配置页左圆「详情」入口，2026-11-11；Ic_Workenv_Export 已随设置页签退役删除）
│           │           ├── Ic_Workenv_Linux.kt       · 工作环境·Linux 环境（Material computer 显示器 + 底座横条喻环境，fill 挖孔屏幕；源 design/SVG/computer.svg；列表页顶栏容器图标 = 容器列表页入口 + AppIcons.Workenv_Linux）
│           │           └── Ic_Workenv_Shell.kt       · 工作环境·Shell（自绘终端：fill 圆角框挖孔 + stroke「>_」提示符圆头〔描边先例 Ic_Chat_Tool〕；源 design/SVG/workenv_shell.svg；feature/chat ShellApprovalDialog 标题行 leading + AppIcons.Workenv_Shell）
│           ├── res/drawable-nodpi/bg_noise_soft.png · 128×128 灰度高斯噪点平铺贴图（μ=128 softlight 中性、σ≈18，Python+Pillow 生成 seed 固定）——MineSolid 风格磨砂颗粒的唯一纹理源，模块自有 res 规矩见 design/claude/ops.md §1.1
│           ├── res/font/jetbrains_mono.ttf · 等宽代码字体（预设「等宽」字体组英文槽）
│           └── res/values/strings.xml · 组件字符串（预设主题名×2 · 预设字体名×3 · 模型元数据×9（含 model_tag_context_window `%1$dK`） · 滑动操作×2 · 模型选择×2 · 通用 more · 通用 删除/取消（ConfirmDeleteDialog / CreateImportDialog / TextInputDialog 等公共弹窗按钮）· settings_back · 提示条 详情/收起/已固定/固定动作×4；沉淀 run 行 3 条已随 MemoryRunList 退役删除 2026-11-09）
│       ├── src/test/java/com/mine/minechat/core/designsystem/theme/
│       │   ├── TextColorsTest.kt · 文字角色派生契约 5 例（纯 JVM）：Brand/Claude 明暗四套映射直通 · tertiary 高对比原值直通/低对比钳 ≥3:1 · disabled=onSurface@38%（alpha 按 Color 8bit 量化容差 1/255）
│       │   └── style/
│       │       ├── SurfaceSpecPackTest.kt · 材质两内置包契约 7 例（纯 JVM）：13 槽全在册 · 玻璃包块面 16/输入框 12 + 发丝零投影 · 颗粒包混色底+Grain · 同配槽跨包一致（snackbar/底栏/弹窗外壳）· 底栏实底不调和 · snackbar 语义双槽 · 选择器翻包
│       │       ├── BackdropTest.kt · Backdrop 作用域契约 4 例（纯 JVM）：无背景降颗粒 · 页面 depth0 可采 · 嵌套一层 depth1 可采（侧边栏条目场景）· 深度超预算 depth2/3 降颗粒（D16）
│       │       ├── GradientEndpointsTest.kt · 渐变端点数学 4 例（纯 JVM）：0° 左→右 · 90° 上→下 · 180° 右→左 · 45° 对角中心对称
│       │       ├── ImageCoverTest.kt · 图片覆盖铺法数学 3 例（纯 JVM）：宽图高度撑满水平居中 · 高图宽度撑满垂直居中 · 等比零偏移
│       │       └── SurfaceEnginePackTest.kt · 引擎解析契约 2 例（纯 JVM）：specFor 按玻璃闸索引内置包 · 全槽位一致索引（无配置层，Spec 只来自内置包）
│       ├── src/test/java/com/mine/minechat/core/designsystem/component/
│       │   ├── AppSnackbarStateTest.kt · 提示条存活/固定/展开契约 6 例（纯 JVM）：show 覆盖未固定条 · 固定条不被顶掉且新提示排队、关闭后补显 · 排队只留最新一条 · 展开即固定且收起不回退固定 · 无排队时 dismiss 清空 · 存活策略（绿条计时 / 红条常驻 / 固定条常驻）
│       │   ├── SvgSilhouetteTest.kt · 剪影判定单测 7 例（JUnit5）：currentColor/无 fill 判剪影 · 写死黑白灰单色仍判剪影（#000 与 black 同色不裂两种）· 写死品牌色（粉/gold/rgb 彩色）不判剪影 · 真彩多色不判 · 黑白双色保守判真彩 · fill-opacity/stroke-width/fill-rule 不误当颜色 · 渐变看 stop-color、none/transparent 跳过
│       │   ├── BrandIconResolverTest.kt · 提供商图标匹配/主题变体单测 8 例：`N`/`AI` 不命中 · 精确 slug · 腾讯云/腾讯云混元别名 · OpenAI Compatible/Claude/阿里云/百度别名 · 未知自由文本回退 null · `-on-light/-on-dark/-color-light` 解析同 slug · 主题变体优先/base 回退
│       │   ├── ModelIconMatchTest.kt · 模型图标匹配单测 11 例：归一化（剥多级 `/` 前缀 / 截到首个非字母数字 / 小写 / 中文起点空串 / hybrid 不截断）+ 别名表（混元四别名 hy3·hy4·hunyuan·tencent / GPT 只认 gpt 且 o3 不命中 / agnes·agnesai 同图标 / qwen 版本族 qwen3·qwen4）/ 基名 1:1（glm/muse/nemotron/ling/longcat/llama/qwen/gemma）/ 未登记不误命（hybrid/o3/gemini3/空串）/ 端到端（zai-org/GLM-5.3-Flash→glm、多级前缀、gpt-4o、deepseek-chat、hy3/hy4、muse-1.5、nemotron-3.5、ling-3.1、qwen3/qwen3.5/qwen 3.6/qwen3.7/qwen3.8/qwen4；hy-3 剥成 hy 不命中，规则后果如实钉死）
│       │   ├── SegmentTabWindowTest.kt · 分段页签条滑动窗口契约 5 例（纯函数）：不足一窗恒 0 / 十段三档整表（1→[1,2,3] … 10→[8,9,10]）/ 奇偶档均偏左 / 单档与非法入参 / 全组合窗口起点永不越界
│       │   ├── SwipeTabSyncTest.kt · 翻页器 ⇄ 页签同步闸契约 5 例（纯逻辑）：程序化翻页的落定不回写（点击意图不被反转）/ 手势落定回写一次且只一次 / 点击作废此前悬挂的手势标记 / 作废之后的新手势照常回写 / 连击多次点击全程零回写
│       │   ├── ModelSelectMenuLayoutTest.kt · 模型锚定菜单布局冒烟（Robolectric / JVM，1 例）：`expanded=true` 展开 → 不抛异常 + 两个模型名上屏 + 存在非零尺寸 root。**钉的回归点**：DropdownMenu 索取固有宽度 × 菜单内 LazyColumn（SubcomposeLayout）⇒ 开窗即崩（2026-11-06 真机两次）；不装机即可拦住同类崩溃
│       │   └── [MemoryRunListLayoutTest.kt 已删除 2026-11-09：run 列表随「沉淀显示 = 会话列表」退役]
│       └── src/androidTest/java/com/mine/minechat/core/designsystem/component/
│           └── SharedComponentsSmokeTest.kt · 共享件渲染冒烟 6 例（JUnit4）：EntityCard 渲染与「更多」不穿透 onClick · ModelCard · ModelSelectMenu **同名提供商不合并成组**（重名回归钉，2026-11-11 随组件统一自 ModelSelectSheet 版平移——计数「OpenAI」段头 = 2）· CursorFollowTextField snapshotFlow 上报 · EntityOptionRow 名称渲染与整行点击回调；口径 = 假状态渲染不崩 + 关键节点在，不测像素（视觉归 @Preview）
│
├── gateway/                       · 独立 HTTP 服务
│   └── media/                     · 图片上传、短链签发和对象运营账本
│       ├── Dockerfile             · 参考网关容器
│       ├── requirements.txt       · ASGI 与 S3 SDK 依赖
│       ├── gateway.py              · 网关协议、SQLite 账本和临时对象清理
│       ├── storage.py              · R2、AWS S3 和自定义 S3 适配
│       ├── probe.py                · 真实桶部署探针
│       └── test_gateway.py         · 网关协议与三套预设的签名用例
├── design/                         · 文档与素材区（六文体分类与目录归属权威 = design/claude/docs-rules.md；根目录只许存量散件 svg_to_path.py，禁止新增散件；列举档位按 docs-rules.md §4.2，草稿区素材增删不触发同步）
│   ├── claude/                     · 权威详版规则区（根 CLAUDE.md 只留铁律速览 + 按需读取路由；细节禁止回填根文件）
│   │   ├── architecture.md         · 产品边界、Agent 执行和授权分工、模块职责与依赖
│   │   ├── ui-rules.md             · ★ UI 开发规范权威详版（两次法则 / 页面四件套 / 公共骨架 / 图标系统 / 尺寸规范 / 毛玻璃跨窗采样事实注 / IME inset 硬约束）
│   │   ├── ops.md                  · ★ 资源/构建/运维权威详版（res 前缀 / 品牌 logo SVG assets 例外 / 签名 + Baseline / §3 文档同步触发纪律 / §4 外来源码行数门豁免名册 + §4.3 行数门机械校验 `gradlew lineGate` / §5 真机操作：§5.1 人机分工、§5.2 装机一律 `adb install -r` / §7 外网通道：web_fetch 被 DNS 拦时自动走本机 class 代理（端口读系统代理设置，实测 `127.0.0.1:7897`；`curl` 在沙箱内 `SEC_E_NO_CREDENTIALS`，抓取改 Python urllib），代理也不通则停下报告用户）
│   │   └── docs-rules.md           · ★ 文档框架权威详版（六文体 / 目录归属硬规则 / FILETREE 范围·档位·写体 / 写作模板 / §5.4 台账维护四纪律〔当轮更新·过期即改带实测依据·无测试集必标明·未做原因禁含糊〕 / 功能生命周期 / 同步纪律总表）
│   ├── docs/                       · 成品实现文档区（现在时；触碰成品逻辑同任务修订）
│   │   ├── 公共文本编辑器实现.md · 分块编辑、文本变更判定、草稿保存与键盘光标跟随
│   │   ├── 流程并行信息节点实现.md · 单 run 并行信息组执行、保存、人工验收与回滚说明。
│   │   ├── 待办清单.md              · 全局唯一待办台账（编号只增不删；功能分家台账留一行链接；#25 = 测试源集地图〔10 模块有单测 / 3 模块有真机测试 / 18 模块两者皆无〕）
│   │   ├── 发送请求生命周期.md        · ★ 点发送 → 落库全链骨架（六段：门卫/快照/建会话/读全链/压缩/组装/请求/收尾；mermaid 9 图 + 10 条顺序契约 + 失败三路径；组装细节指针 → 提示词组装管线流程图.md；删会话 = 取消+join+墓碑，见删除实现）
│   │   ├── 会话删除实现.md            · ★ 删会话成品实现（功能层唯一用例 SessionDeletion：墓碑→cancel+join→事务删子树/config→附属存储扇出→内存清场；顺序契约 / 清理表 / 明示边界 / 文件索引，2026-10-31）
│   │   ├── 提示词组装管线流程图.md    · ★ 输入 → 请求体全链流程图（mermaid 20 图；渲染管线的上游对称篇）
│   │   ├── 宏引擎使用手册.md · 宏语法、参数、返回值、例子与聊天管线取值状态
│   │   ├── 上下文压缩实现.md         · ★ 压缩成品实现（一把尺子 rulerTokens / 四道门禁 / 自动·手动两条入口 / 摘要行与折叠缝 / 两个配置面与文案键）
│   │   ├── 上下文环.md               · ★ 上下文环成品实现（输入栏胶囊外沿 1dp 缝：末轮 usage 三列来源 / 角度夹取 / 周长分段 / 明暗 4 色无轨道 / 生成中让位 / 文件索引；2026-10-25 自发送按钮迁出）
│   │   ├── 联网搜索实现.md · 联网搜索入口、协议与验收
│   │   ├── 提供商页面.md             · ★ 提供商详情成品实现（SettingsTabsPage 两页签 + 底栏 `[圆·药丸·圆]`：配置=测连接/保存、模型=获取/添加；连接测试最小请求；状态与文件索引）
│   │   ├── 配置面板实现.md           · ★ 配置弹窗成品实现（三级页：主格栅七块 / 长按思考进详情〔档位·档位表·模板·预览〕/ 参数页；页宿主滑动与高度纪律、七块的点击与写入形态、写入尺子一览、测试地图）
│   │   ├── 后台中心实现.md           · ★ 后台中心成品实现（聊天页右上角入口两形态 + 徽章口径 + 三行菜单与状态列规则；三弹窗：子代理/后台任务/记忆沉淀〔**2026-11-09 面板分家：列本会话 MEMORY 沉淀子会话（公共 MemorySessionList 平铺会话列表，点行进子会话页），run 账本行退役**；无全局块·无状态行·无重试〕；数据源与重试归属）
│   │   ├── Harness会话权限实现.md · 会话权限成品规则与真机验收清单
│   │   ├── 自动化任务实现.md · 触发器、记忆沉淀、Agent 前后动作与会话规则。
│   │   ├── 公共媒体转换实现.md     · 图片媒体层实现、网关部署合同和用户验收清单。
│   │   ├── 工作环境实现.md           · 项目文件与挂载、每区 rootfs、Shell 工具和工作区绑定
│   │   ├── 技能实现.md               · ★ Skill 成品实现（2026-11-10：全局文件资产 filesDir/skills + Agent Skills 开放标准宽容子集 / 三条通道——skill 工具宿主直读 L2、workenv skills/ 第三根 L3 读写、proot /skills bind 脚本原地执行 / 模块与接线 / 安全模型〔审批+围栏，技能无安装门与插件分界〕/ 后续增量 T6.4）
│   │   ├── 子代理会话实现.md         · ★ 子代理成品实现（隐藏普通会话 + parentSessionId / 能力与配置继承但不继承父数据 / SessionTurnService·HeadlessTurnRunner 走主 PromptBuilder+ChatGenerationRunner / 终局只结算直接父级 / 每父 5 条在飞 / 子页面可写现状与待办 / **外派轮实时观察面（2026-11-13：ObservedTurnLive，派发轮在子代理页与主会话同构可见可停）**）
│   │   ├── 全局配置页实现.md         · ★ 全局配置成品实现（三层配置 GLOBAL 层种子页：生效时机=新建助手物化一次 / 四分区 13 行与各自落库键 / SettingsPage 结构 / 只读候选与名字读时解析 / 写路径 = updateGlobal / 五把滚轮取值域 / 图标归一化参数 / 已知边界）
│   │   ├── 网页抓取工具实现.md       · ★ 网页抓取成品实现（url_content 四参 url/format/slice/script 语义与不可调换的处理顺序 / 三档格式〔html 零清洗〕/ 正文容器挑选与 tidyMarkdown 三条规则 / detached WebView 抓取流程与为何必须手写 LP·为何轮询 textContent 判稳 / 串行闸·超时·取消·单终态 / 24K 出口上限下 slice·script 的必要性 / 装配位置 / 文件与测试地图）
│   │   ├── 网络抓包实现.md           · ★ 抓包成品实现（单拦截器采集链 / 开关＝同步快照 HttpCaptureGate 为何必要 / 响应体三通管 tee 与「为何不是 peekBody」/ UTF-8 跨包切片 / 50 万字符上限与字节计数 / 四条收口路径 / 文本白名单与二进制零拷贝 / 50 条 + 800 万字符双闸（请求+响应同账）/ 详情四页签与 SSE 分块规则 / 边界：拿不到 TCP 包级分片、不落盘）
│   │   ├── A2UI实现.md              · ★ A2UI 成品实现（2026-11-12 M1：哨签块链路全图 / raw 单一真相 / 愈合器两件语义〔分裂器·读取器〕与独立可删位 / 流式姿态〔占位·渐进·降级〕/ gen-ui 预设条目与自愈 / 历史回传 / alpha02 API 断裂与 javap 验真口径 / 持久化与 wire / M2·M3 未做边界 / 真机走查四条）
│   │   ├── 渲染/                    · 消息渲染管线文档
│   │   │   ├── 渲染管线与流式时序.md  · 从 SSE 到 Compose 的完整渲染数据流 + 流式逐字/语法检测时序
│   │   │   ├── 主聊天页长Run滚动与渲染审计.md · 过程折叠、正文解析与布局成本，以及主线程取证和验收口径
│   │   │   ├── 滚动与跟随实现全账.md  · ★ 滚动/跟随/防闪全仓审计（专职机器 13 文件 1823 行、8 指令 3 源、3 套独立实现、补丁轮次与 87 处 TODO(debug)；**§7 自辨结论：滚动层只认数字、身份在内容层**；§8 换版本闪逐帧定罪 13/13 全为变高向、顶边钉住）
│   │   │   └── 富内容快照与激活实现.md · ★ 富内容成品实现现在时（2026-10-11 真机轮）：首帧生成链含稳定门 v2 常数 / vh=0 契约全档 / 快照仓与键 / 卡面三档 / 激活层终版 chrome 与刷新重截语义 / 文件汇点取证 / **瓶颈台账 12 条** / 待裁清单（门 v3 分级渐进 P0）；方案档案冻结不回改、修订以本文为准
│   │   └── 性能/                    · 性能实现文档
│   │       ├── 性能技术实现.md        · ★ 性能现状全景台账（保活并发 / 缓存五层 / 数据层 / 渲染滚动 / 启动 / 网络 / 构建包体 + 债务台账编号只增不删）
│   │       └── 对拍/                  · 可复跑证据脚本（home_stats_agg_oracle.py 主页统计聚合对拍 · rag_candidate_oracle.py RAG 候选读取对拍）
│   ├── 功能/                        · 功能档案区（每功能一目录；方案.md 六节模板，完工即冻结、永不回改；mining/ 取证工具、参照源码树与 zip 存档不列举）
│   │   ├── 语音流式传输/          · 聊天语音流式播放与实时识别。
│   │   │   ├── 方案.md            · 厂商能力表、MiMo 播放设计与验收。
│   │   │   └── 待办清单.md        · 流式语音分家台账（全局 #97）。
│   │   ├── ASR多提供商/           · 云端录音转写协议扩展。
│   │   │   ├── 方案.md            · DeepSeek、Qwen、豆包极速版与 StepFun 的接入和验收设计。
│   │   │   └── 待办清单.md        · 四家 ASR 的分家台账（全局 #96）。
│   │   ├── TTS多提供商/           · 云端语音合成协议扩展。
│   │   │   ├── 方案.md            · DeepSeek 与其余七种 TTS 模板的接口、实施和验收设计。
│   │   │   └── 待办清单.md        · TTS 扩展与 DeepSeek ASR 的分家台账（全局 #95）。
│   │   ├── 后台中心/               · 聊天页右上角后台活动统一入口（方案.md 🔨 成稿待批：子代理 sheet 迁入 + bg 作业 registry StateFlow 化〔现零 UI〕+ 本会话沉淀状态行，徽章 = 运行计数；bg 零持久化/运行中无输出两口径不翻案；待办清单.md = 分家台账 = 全局 #70）
│   │   ├── ST边界/                  · ST 接入边界历史档案（方案.md：2026-11-08 立法退役，自 claude/st-boundary.md 整体迁入冻结——四件套接入立法全文 + 历次裁定表 + ST 兼容实现基准；四件套代码仍在跑，语义参照保留）
│   │   ├── ST组装管线/               · SillyTavern 提示词组装管线（方案.md ★ 落地方案 + st_pipeline/ Python 复刻逐字节对拍参照）
│   │   ├── 新宏引擎接入/             · ST Macros 2.0 纯 Kotlin 移植（方案.md ★ 完整方案 + 新旧裁决表；旧引擎死代码删除待用户明令）
│   │   ├── 显示正则通道/             · 显示端正则通道方案 B 临时换肤（方案.md ★ 设计档案：库里存原文 / 渲染前临时变换 / prompt 管线零改动）
│   │   ├── 显示换肤通道v2/           · 显示换肤的性能与健壮性加固（方案.md = 拍板 D1–D10 + D3/D1 修订块〔异步化 / 预算与降级只在显示通道 / 编译缓存 / 宏快照〕；待办清单.md = 分家台账 = 全局 #21）
│   │   ├── 正则宏求值/               · 正则替换串/trim 条目宏求值 + ST 替换回调全对齐（方案.md ★ 设计档案）
│   │   ├── 编辑落库通道/             · runOnEdit 编辑落库：正则不落库 + 全文宏烘焙落库（方案.md ★ 设计档案）
│   │   ├── RAG检索/                  · MineChat 原生 RAG 检索（方案.md ★ v3.1 定稿冻结：一期形态 A 已实施，零隐式注入；ANN方案.md 🔨 成稿待拍板：大库 HNSW 内存快照 + 门槛闸双路径，零 schema 零 native；待办清单.md = 分家台账 = 全局 #80）
│   │   ├── Home真换页/               · Home 由覆盖层改 nav3 一等路由页（方案.md ★ 实施档案）
│   │   ├── 主页统计/                 · 主页统计面板 + 底部导航栏配色修正（方案.md ★ 设计方案）
│   │   ├── 消息分页/                 · 消息时间线分页 ChainPager 页界策略（方案.md ★ 细化方案）
│   │   ├── Agent授权整合/ · 工具准入、资源授权和运行来源的改造方案
│   │   │   ├── 方案.md · 目标授权行为、代码入口与验收
│   │   │   └── 待办清单.md · 授权整合台账
│   │   ├── Harness会话权限/ · Agent 按会话授权
│   │   │   ├── 方案.md · 三档权限、全盘范围、设置入口和运行时判权契约
│   │   │   └── 待办清单.md · 会话权限实施与验收台账
│   │   ├── Agent自动化/ · 会话生命周期动作设计。
│   │   │   ├── 方案.md · 触发配置、前置检索、后置生图和会话绑定。
│   │   │   └── 待办清单.md · 实施与验收台账。
│   │   ├── 上下文压缩/               · 自动文本压缩：摘要 = 折叠缝真实消息行 + 滞回触发（方案.md ★ 拍板 13 条 + 待办清单.md 分家台账 = 全局 #15）⚠ 判定口径（上闸/下闸/门禁）以 `功能/自动压缩/方案.md` 为准（本档案冻结不回改）；**树形态与摘要行语义仍以本档案为准**
│   │   ├── 模型上下文窗口/           · 模型级 `context_tokens` 字段（方案.md 已冻结：DB 列 / 实体·domain·映射 / 表单数字框〔留空 = 未手填，占位写默认 262000〕；消费方 = 压缩分母 + 工具循环预算；分家台账 = 全局 #16）
│   │   ├── 自动压缩/                 · 压缩判定按模型上下文窗口百分比（方案.md ★ **已落地**：拍板 D1–D7 / 分母 = 聊天模型窗口〔`TaskModelResolver.chatWindowTokens`，未手填默认 262000、模型行缺失才为 0 ⇒ 压缩不可用〕/ 保留段按 token 累加〔无「保留 N 条」概念〕/ 门禁 = 4 档 / 配置键 = compress_trigger_percent·compress_keep_percent（DB v23 重建表，无 compress_keep_count / compress_threshold） / 两个配置面各换尺子〔助手模型配置页 + 聊天配置区弹窗〕+ 待办清单.md 分家台账 = 全局 #17；判定口径以 `功能/上下文压缩/方案.md` 为准但不回改其档案，树与摘要行语义仍以那份为准）
│   │   ├── 上下文环/                 · 发送按钮上下文环（方案.md ★ 已落地：D1–D9 / 32dp 圆内缘 1dp 三段环 / 末轮 input+output = 下一轮预估 / 明暗 6 色 / 生成中隐藏 / 700ms 扫弧；数据 = message.last_* 三列，主库 v33 清库在案；分家台账 + 全局 #51）
│   │   ├── 提示词模式路由/         · 注入模式（SIMPLE 默认 / PRESET）= ST 注入唯一入口（方案.md ★ **已落地并冻结**：拍板 D1–D10 + 修订块 R1 + §6 实施记录全录；路线只由显式模式值决定、**永不从绑定推导**；PRESET 载荷按 会话→助手→内置全局预设 `builtin_default` 解析，死引用下沉可见；SIMPLE 下绑定可保存但不消费；单日 B0–B6 走完装机验收，活继承三处按 2026-10-22 快照制再拍板**返工并入 #47**（见 `功能/会话配置快照化/方案.md` D8）；待办清单.md = 分家台账 = 全局 #53（T1–T8 全销已冻结）；历史铁律档案 = `design/功能/ST边界/方案.md`）
│   │   ├── 会话配置快照化/         · 会话 = 实例快照（方案.md ★ **已落地并冻结**：D1–D8——**创建瞬间定型**〔首落库读助手当时值整包冻结，助手后改不回溯〕+ **生成零引用链**（组装只读 session.config）+ `session.config` 单列 JSON 16 键（prompt_mode 列收编退役、model_id 保留列改创建拷贝）+ **分流写**（聊天面板 = 写会话 config / 助手页 = 写出厂值 / 新聊天态直写助手）+ 死引用读时过滤 + #53 活继承三刀返工收编 + **A3 会话级换预设**（sheet 二级选择）；主库 v38 清库装机；单日 B0–B5 + 真机走查通过，§6 实施记录全录；待办清单.md = 分家台账 T1–T6 全销已冻结；回滚点 rollback-20261022-session-config-snapshot-start）
│   │   ├── 配置面板会话级二期/     · 面板内所有编辑全会话化（方案.md 🔨 开工中：D1–D5——删思考「详细」整链〔滑条直切即本会话全部能力，深度编辑归助手详情〕+ 工具/MCP 两胶囊改跳**会话版工具页**〔分区组件参数化 SessionConfig、助手页喂 of(assistant) 出厂合成零行为变化、会话页读写 config 快照 + 分流写〕+ 消灭「显示读快照、编辑写出厂」两裂缝；#47 §5.2 遗留扶正；待办清单.md = 分家台账 T0–T2；回滚点 rollback-20261023-config-panel-local-start；全局 #54）
│   │   ├── 记忆页三薄壳统一/     · 会话记忆升格全屏页（2026-11-05 配置盒改版收官：SessionMemoryScreen 复用 AssistantMemoryContent 身体〔拖拽回归〕+ SessionMemoryRoute(sessionId) + 编辑走 MemoryFileEditRoute(scope=session)；弹窗内页 SessionMemorySheetPage/MemoryFileEditSheetPage 已退役；#55 收口）
│   │   ├── 提供商底栏与测试/         · 提供商详情底栏改版（方案.md ★ 已落地：删 NavigationBar/Pager → SettingsTabsPage + `[圆·药丸·圆]`；配置=测连接/保存、模型=获取/添加；连接测试 = 草稿 + 首个 CHAT 模型最小请求；分家台账 + 全局 #52）
│   │   ├── workenv/                  · WorkEnv 工作环境（方案.md = M1 文件面档案，已冻结；M2方案.md = M2 Linux 面权威源——rootfs 注册表 + proot 常驻会话 + shell 审批闸门 + workenv_shell 第九件工具；M3方案.md = M3 多容器档案〔**其容器层已被 M4 整体推翻，仅存档**〕；**M4方案.md = 现行形态权威源**——2026-10-29 用户两拍裁定「容器与工作区 1:1 同生共死」+「一个工作区就是一个容器」，判决性理由 = M3 共享 rootfs 造成隔离破洞〔两区绑同一容器 = 共享可变 Linux 文件系统〕；§5 = 已落地清单〔容器层 10 文件删除、env-keyed 内核、配置页签纯安装形态、测试成批改写、验证结果〕；工具异步 T1 = 后台作业四件套〔→ design/功能/工具异步/方案.md〕；**M8方案.md = 工具参数对齐 ZCode 档案（2026-11-12：read 分段读/grep 三模式分页/shell 600s+description，引擎 argv 零改动）**；待办清单.md = 分家台账)
│   │   │   └── M9方案.md             · Agent 项目根、工作目录、项目指令与 Skill 的发现、注入及换绑方案
│   │   ├── 数据管理/                 · 整机备份与覆盖恢复（设置→应用数据第二行；`core:backup` 文件级快照三库 + 设置 + 四媒体目录，`.mcb` 默认口令加密，恢复状态机 + 启动对账；`feature:datamanage` 导出/导入单页；方案.md = D19–D25 + 实际流水线，待办清单.md = 分家台账 = 全局 #20；**M1 代码/JVM 测试完成，真机验收未做**）
│   │   ├── MVU变量/                  · MVU（MagVarUpdate）变量框架**已退役剔除**（2026-10-17 用户明令：代码/表/宏全删、主库 v30 清库；档案保留 = 设计考据：方案.md 拍板 D1–D12 + 退役修订块 D13；待办清单.md 分家台账随退役销号 = 全局 #32）
│   │   ├── 富内容渲染/ · 代码块富内容 + 正文 HTML 组件渲染（全局 #9 立项：三档路由〔①文本级→ ② 原生 HTML/CSS 子集渲染器 → ③ WebView 快照+激活双层〕+ 活性检测判据〔jsoup 静态扫：script/`on*`/`javascript:`/输入·提交·媒体·嵌套 → ③，干净 → ②〕+ 交互二分法 + A 类 mermaid 离线壳 + B 类安全契约全开；方案.md = 拍板 D1–D21；待办清单.md = 分家台账 = 全局 #9，M1–M3 已全清，后续 T15–T17〔T17 已结案 2026-10-13，T15/T16 按用户裁定暂不动〕）
│   │   ├── 正文渲染性能/ · 正文渲染卡顿专项（P1；方案.md v0.1 = 现状证据 + 归因修正 + 测量计划 + 冻结边界 + 验收指标，**测量阶段、源码修改暂停**）：T17 位图解码移出主线程后暴露的下一层卡顿；实测**否证**「解析在重组热路径」（290s 内主线程解析仅 3 次〔13.2/3.3/2.3ms〕且无一次落在卡顿帧窗口、取产物命中 0.1ms），第一调查对象改为 `MarkdownInline` 的 `buildAnnotatedString`（**无 remember ⇒ 每次重组无条件重建**；一窗 473 次重组 = 473 次重建）
│   │   ├── 快照一屏化与手动定格/ · 富内容快照升级（方案.md = 拍板 D1–D9：截高 = min(内容高, 一屏)〔不足按内容·白底不留，mermaid 豁免〕+ 激活层定格键〔抓当前 DOM 剥 script → 快照引擎重渲覆盖原缓存键；与刷新键对称——刷新喂源码回初始态、定格喂 DOM 存当前态〕+ PNG 维持〔WebP 备选〕；待办清单.md = 分家台账 = 全局 #38）
│   │   ├── 工具循环预算/          · 工具循环上下文预算制（方案.md：撤 MAX_TOOL_ROUNDS=6 无限轮、无保险丝、失控用户自停；dispatcher 出口 24K 截断 / 轮间清旧〔keep=3〕/ 前缀摘要压缩〔保尾 8，复用 ContextCompressor〕/ 分母 = chatWindowTokens × 80% / 超限清+压重试一次——已实施，§6 含轮间等待指示器与 D4 回落修订；in-loop 纯内存与会话级压缩零冲突；待办清单.md = 分家台账 = 全局 #41）
│   │   ├── 工具按需暴露/          · 池子/常驻/搜索器（方案.md：准入=全局〔工具集合页：MCP server 开关=连接∧入池 + 本地组入池开关默认全开；助手/会话零工具配置，四工具字段退役〕+ **常驻=可配置开关集**〔缺省 6 件，每件独立开关可拆卸；关 search_tools=失揭示通道非禁用；全关=纯聊天；与组开关正交组三态 off/入池/常驻〕+ search_tools 唯一揭示通道〔直接调带 schema，不做激活制〕+ dispatcher 全局准入闸 fail-closed——方案成稿含 2026-11-04 晚两轮修订块，零代码；待办清单.md = 分家台账 = 全局 #67）
│   │   ├── 统计栏改版/            · 消息级生成统计（方案.md：两块图标+文字〔表盘 req·tok/s + 知识库图标 Σtok·缓存%〕、长按浮窗渐进披露、usage 列语义升级「末轮→累计」+ message 五 stats_* 列 v29 清库；用户拍板：接受重建/总 tok=Σ输入+Σ输出/无 usage 显示 0；待办清单.md = 分家台账 = 全局 #42）
│   │   ├── 块装箱/              · 任务消息折叠容器（方案.md〔**冻结**〕：尾部 3 可折块〔与 prompt 侧 keep=3 心智对齐〕+ 盒头卡 + 弹窗懒列表渐进披露、粘性块〔图/文件/摘要〕永不进盒、流式 grace 缓收「吸入」动效、纯派生态不落库与 ToolLoopCompactor 正交；行业参照 Cline 折中路线；**2026-11-04 语义修订**：流式恒不折、完成全收、块数阈值全撤——DSH turn-process 对齐，拍板与对照见 ChangeLogs，档案不回改；待办清单.md = 分家台账 = 全局 #43）
│   │   ├── 表面风格/            · 表面风格抽象层 + MineSolid 复刻风格（方案.md ★ M1 已落地：haze 纯色背景观感逆向取证〔0.6 混色 + softlight 噪点 + 发丝描边，blur 平色恒等〕⇒ 廉价静态复刻 + theme/style 抽象层〔SurfaceStyle 数据模型 + Modifier.surface 渲染唯一收口；解析口已由 材质系统 P1 的 SurfaceEngine/SurfaceSpec 取代〕；槽位契约现 13 槽；MineGlass = 现状收编 / MineSolid = 混色 + 磨砂颗粒贴图 + 描边；全局 #12 ColorOS 风格族地基由此落成）
│   │   ├── 消息气泡显隐/         · 「显示消息气泡」开关作用范围（方案.md：开关作用于消息内全部表面〔气泡/思考卡/代码块/图片框/盒头卡等〕、untinted 契约、LocalMessageSurfaceVisible 实现口径、独立窗口重设与自绘面单独读门）
│   │   ├── 提示条单宿主/         · 提示条全局单宿主架构（方案.md：AppSnackbarRoot 唯一宿主/发条口径/禁止清单/存活·折叠·固定规格七条）
│   │   ├── 材质系统/            · 全局 Appearance / Material System（方案.md ★ 2026-11-08 拍板定稿待开工：Fill / Effects / Stroke / Elevation / Content / Interaction 六层 + Spec/Resolved 两态分离〔Painter·Brush·HazeBlurStyle 只进 Resolved〕+ D15 Backdrop 作用域化〔PageBackdrop 公共件 + LocalBackdrop 最近祖先采样，任意页面可配背景，聊天页收编为首个实例〕+ D16 嵌套预算〔每作用域 1 层离屏、深度 ≤2〕+ D17 槽位按需诞生〔全局默认零槽位起步，点名覆盖才诞生〕+ 能力矩阵〔窗口玻璃技术暂缓 / API<31 玻璃 = tint-scrim / Image 与 Glass 互斥〕+ 分期 P1 重构→P2 迁移→P3 Backdrop→P4 新材质→P5 编辑器→P6 Lens；回滚点 rollback-before-material-system-20261108；前身 = `功能/表面风格`）
│   │   ├── 文字颜色语义层/       · 文字颜色语义层 AppTextColors（方案.md 🔨 **P1+P2+P3 全量落地**：8 角色由 48 槽派生〔tertiary 二分钳 ≥3:1、disabled = onSurface@38%〕+ LocalContentColor 全局默认；**208 处迁移收官**〔P2 机械 181 + P3 人工 27〕，Text 对 colorScheme 直读清零，门禁 ui-rules.md §3.15；豁免 = on*Container 容器相对 + 装饰发光 + 领域级别色 + extend 档；48 槽协议零改动；待办清单.md = 分家台账 = 全局 #74）
│   │   ├── 图片生成/              · 图片生成 toolcall（方案.md v1 成稿待批：generate_image 工具 + OpenAI 兼容生图客户端〔恒两键请求体、双形双载体收〕+ 助手绑定生图模型列〔清库加列〕+ ToolResultContent.images 回媒体通道；待办清单.md = 分家台账 = 全局 #44）
│   │   ├── 记忆/                  · 记忆设计与分家台账（全局 #46）
│   │   │   ├── 方案.md            · 记忆原文、作用域和沉淀基础设计
│   │   │   ├── M2方案.md          · 助手域与共享范围设计
│   │   │   ├── M3方案.md          · 三级归属与两路沉淀设计
│   │   │   ├── M4方案.md          · 语义召回、派生索引与沉淀归并研究方案
│   │   │   └── 待办清单.md        · 记忆功能分家台账
│   │   ├── 工具diff预览/          · 工具调用 diff 用户侧预览（方案.md：workenv 四件〔edit/write/delete/move〕红绿对照——入参 JSON 直接推 diff 零协议改动，详情面板「变更预览」分区置顶 + 时间线行尾 +N −M 徽章，ExtendColors 红绿档零新增色板，截断 50 行/侧 + 500 字/行，坏参回退现状；模型侧回显文本不动〔D3 纯 UI〕；单批完工无分家台账 = 全局 #45）
│   │   ├── 任务代理/              · 任务代理底座（方案.md v1 + D15 修订：core:domain/task/agent 唯一运行时 TaskAgentRunner；**D12 已退役 2026-11-09（派发统一）——会话型生成含记忆沉淀一律走 SessionTurnService，TaskAgentRunner 仅存内部单发文本变换〔全局沉淀 map 提取等无会话无工具调用〕**；**子代理已改为隐藏普通会话**〔D15：parentSessionId / 主 PromptBuilder 管线 / 终局只回直接父级 / 当前关闭嵌套〕；零持久化零新表、usage 必选件、主链路 ChatGenerationRunner 永不收编；D13 过程可见态；待办清单.md = 分家台账 T1–T8 = 全局 #49）
│   │   ├── Agent内核/             · 内核为驱动、UI 为投影（方案.md = 施工总纲：五条能力 / 三条硬验收 ABC / 六阶段 P1–P6 / §7 接口定稿〔runId·cancel 一级动词·审批 fail-closed·进程边界·分发模型〕；引擎化方案.md = P7 收官〔TurnRequest sealed 家族 + 单 executor 缝 + 闭包全退役〕；服务化方案.md = P9–P11〔会话引擎收编四管道进 core:agent/orchestrate + 装配上移 app + KernelEvent 信封化/wire 编解码/快照基线订阅 + 接入面触发条件〕；施工计划.md = P1 拆解 T1.1–T1.4 + 提交纪律 + 里程碑；待办清单.md = 分家台账 T1.x–P11；全局 #64/#81）
│   │   ├── 事件流方言桥/           · 内核事件流对外标准方言 AG-UI（方案.md ★ T1+T2 已落地：一流一真相〔wireEvents 唯一权威流 / session-log 落盘真相 / AG-UI 仅导出方言〕+ 内核只补事实不补表现〔TurnEnded 补 usage，session-log 信封不动；RunProgress 三出口发 TurnStarted/TurnEnded 括号事件〕+ 桥独立可删位 core/kernel/wire/agui 纯函数〔出向映射表钉死 + 状态机合成 START/END 表现括号 + 入向 RunAgentInput→TurnRequest.Send + usage 会计翻译；契约门 AguiWireTest 12 例〕+ 三不做：STATE 家族〔消息树单向投影立法〕/ SUBAGENT〔服务化 D4 印证〕/ M3 传输面〔#81 P11 触发锁未开〕；对外表述按 capabilities 措辞不宣称全兼容；待办清单.md = 分家台账 = 全局 #87）
│   │   ├── Agent形态/             · 单 Agent 解剖定位（方案.md v1：「MineChat = 单 Agent 应用」——三件套〔ST 管线 = 提示词组装层 / rootfs 工作环境 = 沙盒 / 本地工具组 = 工具面〕+ 会话〔Agent 对话·树〕+ 助手〔会话之上的归属层，与 DSH workspace 反向包含：归属配置归助手、文件执行归 workenv〕；「Agent 能力全走本地工具通道」硬纪律；D6 修订〔异步 harness 全做，另立工具异步档案〕+ D7「以 Agent 运行器（harness）为核心、RP 是产出场景」〔2026-11-01 口径纠正〕〔提示词与工具面归用户〕+ D8 任务依据阶梯〔GLOBAL→ASSISTANT→SESSION→GENERATION + 五字段登记制：依据/锚/触发/产物/生命周期 + §5 全表〕；判断尺 = 新功能先答归位哪一层）
│   │   ├── 子代理会话化/           · 子代理 = 隐藏普通会话（方案.md = 拍板 D1–D8：parentSessionId 普通会话 / 继承能力与配置快照但不继承父数据 / SessionTurnService 走主 PromptBuilder+ChatGenerationRunner / 终局只回直接父级 / 每父 5 条在飞、当前关闭嵌套 / 子页面可写；待办 = 全局 #56；**2026-11-09 起沉淀亦并入本口径，D12 权宜退役——续篇 = `功能/子代理派发统一/`**）
│   │   ├── 子代理派发统一/           · **派发统一立法档案（2026-11-09，方案.md ★ 已落地）**：四律——一条生成管线（TaskAgentRunner 会话用途退役，仅存内部单发文本变换）/ 一个提示词来源（沉淀纪律住内置可编辑预设 builtin_memory·builtin_memory_global）/ 一套配置面（MEMORY 会话 config = 源会话 copy + preset 钉记忆预设 + localTools=[memory] 可编辑）/ 一个落库口径（普通消息树一轮一条）；真 fork 两形态（branchSession 全量分支含压缩前历史 / forkWindow 窗口拷贝）共用行重铸 id 唯一口径；工具语境从调用身份解析（RunSource.MEMORY + CallMemoryContextResolver）；`任务代理/方案.md` D12 退役、AUTO 任务 = 下一批收编对象
│   │   ├── 流程编排/               · 双执行器之流程图引擎（方案.md：FlowGraph 纯数据资产〔主库 flow 表 payload 单列〕+ 会话级 RunMode FREE/FLOW **显式路由、永不从绑定推导** + FlowEngine 链调度复用内核协作机器；**D13 节点=完整 Agent 协作**〔工具模型自主调、会话勾组门控〕/ **D14 登记簿+宏引用** / **D15 五槽上下文配方**〔Dify 四槽同构+NODE:X 协作历史来源〕；拍板 D1–D15；M0 资产路由 ✅ → M1 引擎闭环 ✅（外部/AppFunctions/headless 路径；UI 主路径分派=M2）→ M2 分支/投影 → M3 并行/环 → **M4 画布已提前落地** ✅；ADK 只参照不引依赖（D10 实测）；待办清单.md = 分家台账 = 全局 #65）
│   │   ├── 工具补全/              · DSH 工具面缺口全量对齐（方案.md：视觉通道+read_image / 子代理控制面+fork / session_search / ask_user+present / job_* 绑作业中心 / skill / web_search 自填端点 / 计划模式 / terminal_*〔唯一归 workenv〕/ MCP 资源 / agent_batch；D1–D14；M0 = #71 M1 地基；台账 = 待办清单.md = #72；方案成稿，零代码）
│   │   ├── 目标续轮/              · goal 与 DSH 完全对齐（方案.md：事件溯源目标域〔会话日志 goal/change + fold + revision CAS + 四相位〕+ 身份即数据的工具面〔get_goal/create_goal/update_goal；权限=根会话直人轮；稳定错误码〕+ 独立续轮驱动器〔先预留后准入 / flush 检查点 / arm-disarm 进程本地〕+ 人类面〔composer 目标条〕；D1–D13；分家台账 = 待办清单.md = 全局 #71；方案成稿待拍板，零代码）
│   │   ├── 工具异步/             · 异步 harness 五件套（方案.md v1 成稿待批：后台作业三件套〔workenv_bg_run/status/output + files/bg 输出 + ShellSessionManager 复用 + 审批同闸门 + 30m/2h〕/ 任务清单 todo_write / 定时唤醒 schedule_* / 异步子代理 agent_run(background) / 事件喂回·并行·fork〔v2 起〕；分家台账 = 待办清单.md T1–T7 = 全局 #50；无 schema 破坏，T3 会话级任务表若需则主库 bump 清库预告）
│   │   ├── 插件生态/              · 可扩展工具平台（方案.md：JS 插件〔引擎倾向 Rhino、M0 对拍实验终裁 D3；互操作关死 + ClassShutter 白名单 + 桥面〕以 ToolSource.PLUGIN 进 ToolCatalog〔同一审批/三态暴露/search_tools 揭示，不另起系统〕+ staging 安装授权门〔Agent 可写不可直装，防提示注入自产插件〕+ 插件 UI DSL→Compose 静态渲染器〔数据驱动，一组件一文件守 300 门〕+ 管理面 = feature:tools 工具集合页第三分区〔D11：本地工具/MCP/插件三源同构〕+ D7 补 #67 两缺口〔per-tool 禁用 + 注入粒度细化〕、临时授权维持会话级；D1–D11 + §2 十条实测；分期 M0 对拍→M1 闭环→M2 UI→M3 生态；待办清单.md = 分家台账 = 全局 #75；方案成稿零代码）
│   │   ├── 插话轮内注入/           · 立即插话 DSH 语义（方案.md = 2026-11-07 拍板，取代 Agent运行时 11-04 收段语义：步首领取 → finishSegment 落段1 + landSteerSegment 落插话 user 行换锚 → append 进 messages 同轮继续；收口支有插话不收口；PendingInput.parts 全链透传修附件退化；drain 兜底收口瞬窗+排队档〔parts 保真+失败回队〕；四条丢失路径结构性消除；regenerate 刻意回退收段；headless inbox 恒空零影响；已落地：core:agent 14 例 + 全链编译 + lineGate 绿）
│   │   ├── CLI终端/               · 内核的第二个调用方（方案.md = 拍板 D1–D9〔分期 M0 管理面命令引擎 → M1 对话面+快照回滚 → M2 外部进程独立立项〕+ §2 现状核实六条 + §3.3 命令→接口全表；feature:terminal 新模块不依赖 feature:chat；跨面策略走「core:domain 定接口、feature:chat 绑实现」端口模式；回滚 = 快照复用 core:backup 机芯、只回滚本地；待办清单.md = 分家台账 T0–T3 = 全局 #66；方案成稿待拍板，零代码改动）
│   │   ├── MobileUse/            · 手机自动化操控（方案.md 🔨 成稿待拍板：无障碍通道 11 件 mobile_* 工具一组 + core:mobile 新模块〔服务/桥/瘦身 XML 序列化〕+ 本地工具页第八分区「Mobile use」入口 + 详情页右上角设置按钮承载无障碍状态与「去启用」；待办清单.md = 分家台账 = 全局 #82）
│   │   └── A2UI/                 · Gen-UI 卡片通道（方案.md = 2026-11-12 M1 落地：D1–D9 拍板〔哨签 Direct JSON / raw 单一真相 / 愈合器独立可删位 / 信封级渐进 / gen-ui 预设条目默认关 / v0.9.1 wire / action=M2 / alpha02 渲染件 / 一块一卡〕+ 事实基线〔协议 1.0 / androidx alpha02 / Agent SDK 三家无 Kotlin / TS 源码实证〕+ 分期 M1✅→M2〔action 回传+跨块〕→M3〔官方 SDK 替换位+Express+1.0〕；成品文档 → design/docs/A2UI实现.md；待办清单.md = 分家台账 = 全局 #86）
│   ├── 全局配置/                  · 三层配置 GLOBAL 层种子页（方案.md = 拍板 D1–D8：全局 = 新建助手的出厂种子、不回溯已有助手 / 命名 GlobalConfig / 独立模块 feature:globalconfig / M1 编 18 键中的 14 键、thinking+工具勾组留 M2 / 写口唯一 updateGlobal / 恢复出厂整包回缺省；验收口径 + 图标归一化参数在 §3–§4；待办清单.md = 分家台账 = 全局 #57）
│   ├── 网页抓取工具/               · 无界面 WebView 取页工具 url_content（方案.md = 拍板 D1–D7：不封装 search〔模型自己拼引擎 URL〕/ 必须执行页面动态 JS〔Android 唯一内核 = WebView〕/ 不显示页面 / 四参 url·format·slice·script / HTML 档零清洗 / 处理顺序抓→格式→截取→脚本不可换 / 原 TestAPK 不动；§2 取证 = TestAPK 里从未跑过搜索、gutenberg 抓空壳两案；§5 风险 D9 时延·D10 内存·D11 SSRF 未拦截·D12 风控·D13 turndown 溯源·D14 子资源不拦；§4.2 真机验收清单；全局 #58）
│   ├── 谷歌搜索工具/               · 谷歌本地工具组 google_search/images/lens（方案.md 🔨 成稿待拍板：裁 noapi-google-search-mcp 38 工具为最小三件，其余 35 件不搬；反扒只搬基础五条〔真实 UA/cookie 持久/consent SOCS 预植/拒绝态可读错误+预热重试/串行闸+冷却+缓存 TTL〕，CAPTCHA 神经网络与拟人鼠标明确丢弃；复用 WebGrab 基建〔GrabFormat sealed 化加 Custom 档，webgrab 零回归硬门槛〕；Lens 双通道 = URL uploadbyurl〔稳〕/ 本地图 FileProvider+onShowFileChooser〔脆后验〕；抽取 JS 单文件隔离选择器漂移；T0 真机取证先行〔手机 UA SERP DOM 未实测〕；待办清单.md = 分家台账 T0–T6 = 全局 #83）
│   ├── 公共媒体转换/               · 公共媒体中转设计
│   │   ├── 方案.md                 · 双向媒体转换、对象去重、签名链接、部署与验收
│   │   └── 待办清单.md             · 实施及验收台账
│   ├── 联网搜索/                   · 联网搜索设计
│   │   ├── 方案.md                 · 原生搜索协议、独立搜索 API、工具与引用接线设计
│   │   └── 待办清单.md             · 联网搜索实施和验收台账
│   ├── 附件复用/                   · 附件复用（方案.md 🔨 P1 已落地：胶囊第 4 项「应用内」直取 upload 真相目录、复用零拷贝 + 移除 chip 引用守卫〔isAttachmentReferenced 三层口〕+ InAppFilesPicker 选取面；P2 待拍板两问 = 哈希去重/清理级联+树手术/Document 缺失静默丢；待办清单.md = 分家台账 P1/P2 = 全局 #84）
│   └── 语音服务/                   · 云端 TTS / ASR 接入（方案.md = 拍板 D1–D6：单一 feature:voice / 端点由用户自填、无预置厂商清单 / TTS 永不内置本地引擎 / ASR 预留本地模型作为同一页的第二种服务来源、不另开页 / 零隐式注入不进提示词管线 / 录音权限与前台服务后置到录音功能落地那版；§3 分 M1 骨架·M2 接口层·M3+ 播放录音；§4 真机验收清单；全局 #59）
│   └── 网络传输层模块化/           · core:network 四层重构（方案.md = 四层职责 Transport/Codec/Capability/Persistence + 19 文件归属表 + 无中心网关的调用链 + L1/L2/L3 三级扩展模型〔硅基流动/MiniMax/火山 三次演练〕+ B1–B6 批次与验收 + §9 实施记录〔B1–B3 已落地：transport 三件 + 全量迁移 + 双写消除〕；明确排除 RetryPolicy / RequestContext / 全局 provider 层 / 统一响应体生命周期）
│   ├── testcases/                   · 测试材料用例库（喂 :core:domain:derive 推算跑手；运行产物 out/ 不进树）
│   │   ├── pipeline/                · 提示词管线用例（*.case.json 清单 + 角色卡/世界书/正则材料 + README 格式说明）
│   │   └── probes/                  · 人工取证探针归档（P1-5：7 个零断言/绝对路径探针移出 feature:chat test 源集，含 README 说明；复核时临时复制回源集）
│   ├── demo/                        · UI 预览与请求体原型 HTML（一次性草稿，不逐一列举；think_bodyreq.html = 思考请求体原型，ThinkingConfig 等源注释指向它）
│   ├── SVG/                         · 图标源 SVG（Material Symbols 自绘稿等，不逐一列举）
│   ├── icons/                       · 早期图标素材 .kt + README 映射表（不逐一列举）
│   ├── Logs/                        · 更改历史日志
│   │   └── ChangeLogs.md            · 每次任务完成后追加一条更改摘要（最新在上；触发纪律 ops.md §3，条目格式 docs-rules.md §5.1）
│   └── filetree/                    · 文件树文档（本目录）
│       └── FILETREE.md              · 本文件（项目文件树，当前态；镜像范围·档位·写体 = docs-rules.md §4）
│
├── .gitignore                     · 本地 git 忽略清单（根文件；政策 = ops.md §2 纯本地仓库：构建产物 .gradle/.kotlin/build、本机配置 local.properties、运行产物 out/、研究依赖 node_modules/、取证草稿 .tmp_probe/ 与 .dsh-tmp/、keystore 密钥一律不入库；.git 目录本身不进树——工具基建，同 .gradle 口径）
│
├── build.gradle.kts                · 根构建脚本：plugins 声明 + `lineGate` 任务（行数门机械校验——第一方单 .kt >300 行硬失败抛 GradleException、`*Screen.kt` 200–300 行只 warn；扫 app/feature/core 三树跳 build/.gradle；豁免名册 = ops.md §4.1；不挂 check，手跑 `gradlew lineGate`；另注册 `qualityCheck` = lineGate + 全量 lint + 全量单测）；**2026-11-13 加 `popoverGate`（浮层收口门：DropdownMenu 必须与 AppPopover 同文件，core/designsystem/component/ 豁免；已并入 qualityCheck）**
│
├── lint.xml                        · 全仓 Lint 配置（测试源集豁免 VM 构造；LocalContextGetResourceValueCall 暂关记债；根构建注入各模块 lintConfig）
├── compose_stability.conf          · **Compose 稳定性契约**（2026-11-01，官方 `stabilityConfigurationFiles` 机制；消费方 = `feature/chat/build.gradle.kts` 的 `composeCompiler{}`）：逐行登记「值语义稳定」的跨模块模型 —— `ChatMessage` / `ChatMessagePart` / `TokenUsage` / `GenerationStats`（core:model 纯 Kotlin，编译器无法跨模块推断）+ `MessageDisplayConfig`（每帧新建同值实例，须 equals 跳过）；登记后跳过判等从 `===` 变 `equals`（实证：编译器报告 `MessageBubble` = restartable **skippable**）。纪律 = 只登记真值语义、带可变字段者禁止；登记须在 `design/docs/性能/性能技术实现.md` §3.4 记账
├── settings.gradle.kts             · 根设置脚本：pluginManagement / dependencyResolutionManagement（FAIL_ON_PROJECT_REPOS + google·mavenCentral·jitpack）仓库声明 + `include` 全模块清单（`:app` + `:app:baselineprofile` + core + feature —— 新增模块的唯一登记点；skill M6：+`:core:skill` +`:feature:skill`；mobile M1：+`:core:mobile`；**A2UI 2026-11-12：+`:core:a2ui`〔愈合器自研独立可删位〕**）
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
│   ├── libs.versions.toml          · ★ 版本目录（version catalog）：全项目依赖坐标与版本的唯一权威源，模块 build.gradle.kts 经 libs.* 引用；**a2ui = 1.0.0-alpha02 五工件（2026-11-12 迁入：a2ui-model/engine + compose-runtime/ui + material3-a2ui，仅 feature:chat 消费；minCompileSdk 37.1 ⇒ app 与 feature:chat 的 compileSdk 走 minorApiLevel=1 DSL，不外溢）**
│   └── wrapper/
│       ├── gradle-wrapper.jar      · Wrapper 引导 jar
│       └── gradle-wrapper.properties · Wrapper 分发地址与 Gradle 版本钉死
│
├── AGENTS.md                       · 指向 CLAUDE.md 的符号链接
├── CLAUDE.md                       · 产品总纲、开发铁律与权威文档路由
│
└── keystore/                       · 签名密钥 + 配置
│   ├── minechat-release.jks        · 签名密钥库（PKCS12，别名 minechat）
│   └── keystore.properties         · release 签名配置（STORE_FILE/STORE_PASSWORD/KEY_ALIAS/KEY_PASSWORD；缺失时回退 debug 签名）
