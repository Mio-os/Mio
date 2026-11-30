Mio/  (D:\Mine\MineChat)
│
├── app/                            · ① 前端模块 (presentation)：UI + 交互 + 导航 + DI + 资源
│   ├── baselineprofile/            · Baseline Profile 生成模块（已 include 进 settings 并被 :app 以 baselineProfile 依赖 + 消费方插件接线，日常构建零产物、只参与配置；真机采集门槛 API 33+ 或 rooted 28+，跑 :app:generateReleaseBaselineProfile，产物自动并入 :app release 的 art profile 合并链）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（com.android.test + androidx.baselineprofile 插件；targetProjectPath=":app"、useConnectedDevices；Kotlin 走 AGP 9 内置支持）
│   │   └── src/main/
│   │       ├── AndroidManifest.xml · 空壳 <manifest/>
│   │       └── java/com/mine/mio/baselineprofile/
│   │           ├── BaselineProfileGenerator.kt · profile 生成器（旅程：冷启动到首帧 + 消息列表上滑×2/下滑回尾的坐标式 swipe——覆盖 LazyColumn 组合、驻留分页窗口生长、Markdown/代码块/图片渲染热路径，不依赖 testTag；includeInStartupProfile=true 兼作 dex 布局优化；流式旅程需在线 provider、不可无头采集）
│   │           └── StartupBenchmarks.kt · 冷启动基准（StartupMode.COLD ×10，对比无 profile CompilationMode.None vs Partial(BaselineProfileMode.Require)）
│   ├── build.gradle.kts            · [构建配置·不展开]（baseline 构建型：依赖库回退 release、profileable + 不混淆不压缩 + debug 签名，仅供生成模块真机采集；debug 与 release 同签名——adb install -r 覆盖保数据，供 StrictMode/Perfetto 取证；packaging jniLibs useLegacyPackaging=true——core:workenv 伪装 lib*.so 安装期解压落盘才可 exec，条款 ops.md §1.5）
│   ├── lint-baseline.xml           · Lint 存量基线（P1-3：13 条冻结；app 配 warningsAsErrors，只拦新增）
│   ├── proguard-rules.pro          · 混淆规则文件（release 走 baseline 构建型不混淆不压缩，规则按需补充，被 :app 的 proguardFiles 消费）；现存 = coil-gif 整包 keep（`-keep class coil3.gif.**`——动态图解码器靠显式注册，R8 会按分支求值把整包裁掉，裁后动态 WebP/GIF 只显示首帧）
│   ├── src/debug/                  · Debug 变体源集（只进 debug 构建，release 不合并）
│       ├── AndroidManifest.xml     · Debug 专属清单（2026-11-13 新建）：KernelDebugReceiver 注册自主清单迁此——release 面不再导出该组件（比「注册了再静默 return」更净，ExportedReceiver lint 债就地清偿不扩基线）；exported=true 是 `adb shell am broadcast` 的前提（shell 非 app 自身进程，非导出收不到）；debug 构建不外发 ⇒ tools:ignore=ExportedReceiver 点名静默
│       └── java/com/mine/mio/assist/AssistantProbeSettingsActivity.kt · 独立助理测试包的系统助理设置入口。
│   ├── src/main/                   · 主源集（代码 + 资源）
│       ├── AndroidManifest.xml       · App 主清单（Application/Activity/权限/启动图标；`android:allowBackup="false"`——预览期关闭系统 Auto Backup，手动导出见数据管理页；深链 intent-filter = VIEW+BROWSABLE + scheme mio host chat（通知点击入口走 onNewIntent）；launchMode 刻意保持默认 standard，通知侧自带 FLAG_ACTIVITY_NEW_TASK|SINGLE_TOP|CLEAR_TOP）；**2026-11-13：KernelDebugReceiver 注册迁 src/debug/AndroidManifest.xml（release 不再注册）+ QUERY_ALL_PACKAGES 挂 tools:ignore=QueryAllPackagesPermission（launch_app 包可见性预览期取舍，「上架前换 <queries>」待办不变）**
│       ├── baseline-prof.txt         · 随包 Baseline Profile（种子版，手写通配规则 HSP：应用壳/聊天首帧/启动数据链/设计系统/vendored markdown/jsoup 解析子集/koin+room+datastore；AGP expandArtProfileWildcards 按真实类展开、R8 依 mapping 重写，混淆无忧；真机生成产物与本文件取并集）
│       ├── java/com/mine/mio/    · 根包（包名 com.mine.mio）
│           ├── generation/VideoQueue.kt · 应用进程消费视频任务，系统持久 JobScheduler 在后台唤醒。
│           ├── MioApp.kt         · Application 入口：CrashGuard → MineLog 汇点 → debug 装 StrictMode（FLAG_DEBUGGABLE 门控，release 零开销）→ 恢复对账（APPLYING/ROLLBACK_READY 同步且先于 Room；其余丢 IO）→ startKoin（先于 Coil）→ Coil setSafe + 抓包闸同步 + 附件回收 + onTrimMemory 转发 + mine.log 汇点（**v2：app_hidden 发射点已随事件退役——Activity 计数回调整体删除**）
│           ├── MainActivity.kt        · 主 Activity（启动入口）：installSplashScreen() 动态启动屏交接（180ms 淡出微放大退场，零阻塞时长） → 崩溃兜底页或正常导航（MioTheme / SurfaceEngine / AppSnackbarRoot / InAppPetHost / AppNavHost）+ 深链 handleDeepLink（mio://chat 与经中转转发的 mio://mcp-oauth/callback）。
│           ├── McpOAuthCallbackActivity.kt · MCP OAuth 2.1 外部浏览器回调透明中转页（空 taskAffinity，校验 mio://mcp-oauth/callback 后以 NEW_TASK | CLEAR_TOP | SINGLE_TOP 唤回原任务栈 MainActivity 并立即退出）。
│           ├── debug/                · **内核 Debug 广播（P7+P6，2026-11-02）**
│           │   └── KernelDebugReceiver.kt · Debug 专属广播。运行查询和执行通过同一就绪门，外部发信通过 AgentCommands。
│           ├── appfunctions/         · **P7 Phase D 跨 app 暴露（2026-11-02）**
│           │   └── BaseMioKernelService.kt · 平台建会话、发送和取消适配，等待同一运行时就绪。
│           ├── assist/
│           │   └── MioVoiceInteractionService.kt · 系统助理注册、唤起窗口与资格所需的识别服务。
│           ├── di/                    · 装配层（Koin 依赖注入，跨平台内核装配已收口至 `core:assembly`）
│           │   ├── AppModules.kt · 应用 Koin 薄壳：复用 `sharedCoreServicesAndToolsModule`，仅声明 Android 平台工具、ViewModel 与 feature 汇聚。
│           │   ├── AgentRuntimeModule.kt · Android 运行时装配薄壳：复用 `sharedAgentRuntimeModule`，仅注入 `KeepAliveControlImpl` 与 `SystemPermissionGatewayImpl`。
│           │   ├── PluginRuntimeModule.kt · Android 插件装配薄壳：复用 `sharedPluginAndSkillModule`，仅注入 `AndroidJsSandboxEngine` 与 `MioDaemonService` 保活同步。
│           │   ├── EncryptedServerNodeStore.kt · 本机加密服务器节点存储（Android Keystore `ApiKeyCipher` 加密令牌，原子落盘）与 `ServerNodesControllerImpl`。
│           │   ├── DataBackupAndroidModule.kt · Android 端整机备份装配壳（基于 `Context` 构造 `BackupPaths` / `BackupHostInfo`，委托 `core:backup` 纯 JVM `dataBackupCoreModule`）。
│           │   └── BackendRouterModule.kt · 双实现同契约热切换 Koin 模块：惰性装配 `BackendRouter` 并将全部 58 个节点归属仓库、多媒体与运行时门面路由至 `Switchable*`。
│           ├── navigation/            · 导航图 + 转场（路由定义已下沉各 feature/navigation）
│           │   ├── SelectionRepair.kt · 选中助手自愈：ChatSelection.currentAssistantId 悬空（清库/助手重建）⇒ 一切 effectiveConfig 派生面全 null，本效应观察助手清单并把选中重指到第一个（2026-10-26 工具页空白的根因）
│           │   ├── AppNavHost.kt · nav3 导航宿主：backStack + entryProvider 聚合（chat/子代理/会话配置整页/会话记忆/assistant/settings/tools/mcp/memory/home/userprofile/深链）；聊天与子代理页接线整页路由回调（SessionConfigRoute/SessionMemoryRoute/ProviderRoute），工具内容 slot 注入 SessionConfigScreen；configFallback = 配置子页首帧兜底快照（配置盒点击瞬间随回调写值，push 前先写）；**slots = DetailSnapshotSlots 详情页首帧兜底快照槽（2026-11-10 全局铺开，见该文件）——settingsEntries/assistantEntries/tavernEntries 三装配同收**；转场空窗手势拦截 = `PredictiveBackHandler(enabled = morphActive)` 等手势流结束再 pop（**必须 `lastOrNull()` 不能 `last()`**：空流时 last 抛 NoSuchElementException 且逃出 CancellationException 捕获 → 主线程 FATAL，2026-11-12 真机切后台回前台复现）
│           │   ├── AppNavDisplay.kt · 装配导航入口与过渡。配置页接收来源路由及同一路由的首帧快照。
│           │   ├── ProvideGlobalBrowser.kt · 全局共享浏览器壳桥接：向聊天页注入浮窗槽与右上角后台中心「浏览器 · N 页」入口。
│           │   ├── TextEditorRoute.kt · **通用文本编辑路由**（输入框放大 → 全屏编辑器）：只带可序列化 `sessionId`，真实 `EditorSource` 住 `EditorSessionRegistry`
│           │   ├── EditorSessionNavDecorator.kt · **编辑会话清理装饰器**：用 `NavEntryDecorator.onPop` —— 触发条件 = 已离 Composition **且** 已不在 backStack（宿主被遮挡不清，真正 Pop 才清）；编辑器 Entry → `remove(sessionId)`，宿主 Entry → `removeByHost`
│           │   ├── SessionToolsSlot.kt · 按来源会话装配工具、资源绑定和工作目录编辑器。
│           │   ├── NavContentKeys.kt · chat↔home 转场键定义与载体分流（2026-10-23 自 AppNavHost 拆出守 300 硬门）：ChatContentKey/HomeContentKey = 空壳 NavEntry 借库自己的 contentKey 缺省表达式（公式再改自动跟走，2026-10-14 事故防复发）+ homePopTo 判定（命中 HomePop 镜像载体否则 Pop + 哨兵日志）
│           │   ├── DetailSnapshotSlots.kt · 详情首帧快照，含图库和待发附件图片，以及自动化子页草稿引用。
│           │   ├── DraftImageNavEntries.kt · 聊天附件预览路由、共享元素作用域与缩略图首帧快照。
│           │   ├── ProviderNavEntries.kt · 单层提供商页签与通用、图片和语音详情的导航装配。
│           │   ├── ToolsNavEntries.kt · 装配工具集合、详情、MCP 和插件导航，分派 Hanime、Mobile Use 与 Vercel 的设置入口。
│           │   ├── HomeZoom.kt        · **Chat ↔ Home 容器变形桥接层**：直接消费 `MorphPopupMath.kt` 的 `ContainerMorphPreset.FullScreen` 临界阻尼弹簧、`computeMorphPopupFrame`、`computeMorphContentAlpha` 与 `drawMorphContainerFrame`（与 `MorphPopup` 同一套容器变形引擎与弹簧物理）；`pageVisibility` 承接 Nav3 预测返回 seek、`ChatZoomPane` 负责旧侧交叉淡化 + `TransitionInputBlocker`
│           │   ├── NavForegroundDecorator.kt · 栈顶门控 + 页面级同窗浮层 entry decorator：逐 entry（含转场期间的旧页）provide LocalNavForeground（本页 key == 回退栈顶）并包裹独立 MorphOverlayHost，让页面 BackHandler 在转场期间自动失效、MorphPopup 仅画在所属页面顶层且离场即收口
│           │   ├── NavTransitions.kt  · 页面切换转场（Fade/Push/Pop + HomePush/HomePop，Navigation 3 全局共用）：HomePush/HomePop = chat↔home 专项零视觉时长载体，时长直接由 `ContainerMorphPreset.FullScreen` 弹簧精确推导（`HomeEnterMillis`/`HomeExitMillis`），与两页弹簧进度同轴
│           │   ├── AutomationFlowScreen.kt · 设置聚合页，底部页签切换自动化与流程图列表。
│           │   ├── InterventionStepEntry.kt · 来源会话的配置、步骤详情与工具开关页的导航装配。
│           │   ├── AutomationNavEntries.kt · 设置聚合页、会话自动化列表及任务详情、新建、绑定与工具设置的路由装配。
│           │   ├── AutomationScopeNavEntries.kt · 助手与会话选择导航、返回和取消，将结果交回来源表单。
│           │   ├── SettingsNavEntries.kt · 设置家族导航装配与首页设置入口。知识库含列表、库详情和文档原文三条路由。
│           │   ├── ImageGalleryNavEntries.kt · 图库与全屏图片路由装配、共享元素作用域及首帧快照。
│   │   ├── PromptInjectionScreen.kt · **提示注入**页（app 壳）：`SettingsTabsPage` 底部药丸三段 = 预设（默认第一）/ 世界书 / 正则表达式；内容体复用 PresetBody / WorldBookBody / RegexGroupBody（**住 app 是因为三页分属三个 feature，禁止 feature 互依赖**）
│   │   ├── PromptInjectionRoute.kt · 提示注入路由（app 壳内定义 NavKey）
│           │   ├── SettingsPreferenceNavEntries.kt · 偏好页面入口装配，含主题列表、独立创建与编辑路由、字体列表与表单。
│           │   ├── SkillNavEntries.kt · 技能家族 entry 装配（skill M6 自 SettingsNavEntries 拆出守 300 硬门，同 preference/automation delegate 手法）：skillEntries(backStack) = 列表 → 详情（skillName）→ 文件编辑（skillName+relPath）三页
│           │   ├── AppSnackbarRoot.kt · Activity 顶部提示条根宿主和全局状态提供
│           │   └── TavernNavEntries.kt · EntryProviderScope<NavKey> 扩展：全局酒馆三件套 9 条 entry 装配（预设×3 / 世界书×3（列表纯全局；助手级单内置书直达详情见 AssistantNavEntries）/ 正则×3；正则全局入口 = RegexGroupRoute 组列表 → 点组进 RegexRoute(groupId)，助手级/预设级 ownerAssistantId/presetId 复用同套脚本 entry）
│           ├── server/                · Android 独立双进程 Server 基础设施（`android:process=":mio_server"`）
│           │   ├── AndroidServerNodeAssembly.kt · `:mio_server` 进程 Koin 总装配（复用 `core:assembly` + Android 模块）与六库关闭工具。
│           │   ├── LocalNodeServerConfigStore.kt · 本机运行模式（默认 `EMBEDDED` / 可切 `SERVER`）、端口/局域网暴露、Keystore 加密令牌与跨进程运行态快照原子存储。
│           │   ├── MioServerProcessService.kt · 独立 `:mio_server` 进程前台服务（独占数据库/内核/插件/自动化并经 `MioHttpServer` 暴露 `/api/v1`）。
│           │   └── LocalNodeServerControllerImpl.kt · 主进程 Server 控制器（启动回环探测连接、模式切换安全重启交接及端口/局域网/令牌零重启热重载）。
│           └── infra/                 · 应用级基础设施（启动引导 + 崩溃守护）
│               ├── BootstrapService.kt · 播种内置数据、恢复运行时、对账后启动后台调度。
│               ├── AutomationWakeup.kt · 系统级定时唤醒（AlarmManager Doze 穿透 + 持久化 JobScheduler 跨重启兜底 + BroadcastReceiver/JobService）。
│               ├── MioDaemonService.kt · 强力后台保活前台服务（specialUse + START_STICKY + onTaskRemoved 自恢复），托管活跃通道插件运行。
│               ├── DaemonWatchdog.kt · 开机自启/覆盖更新/划卡自恢复广播（DaemonBootReceiver）与持久化 15 分钟周期巡检（DaemonWatchdogJob）。
│               ├── KeepAliveControlImpl.kt · Android 后台保活控制实现（忽略电池优化与多厂商 ROM 自启动/关联启动权限页探测跳转，含 ColorOS `com.oplus.battery` 识别与系统设置路径提示兜底）。
│               ├── SystemPermissionGatewayImpl.kt · 全局系统权限查询与跳转实现（通知/电池优化/自启动/关联启动/悬浮窗/所有文件/无障碍/Shizuku/相机/麦克风/位置）。
│               └── CrashGuard.kt      · 全局未捕获异常钩子：垂死进程经 CrashReportStore 同步留档（堆栈+日志+标记）后交还系统默认处理器（自持 store 实例，不依赖 Koin 就绪）
│       └── res/                       · 静态资源（只进 app/src/main/res/）
│           ├── drawable/              · 图标 / 背景 / 分割线 / 选择器
│           │   ├── ic_launcher_background.xml · 启动图标纯矢量背景层（黑曜石底面 + 石墨银漫反射微光与玻璃倾角光泽）
│           │   ├── ic_launcher_foreground.xml · 启动图标纯矢量前景层（液态磨砂玻璃折带 M + 悬浮珍珠白水滴圆点，多层 aapt 渐变与边沿高光）
│           │   ├── ic_launcher_monochrome.xml · 启动图标纯矢量单色层（适配 Android 13+ 系统主题图标）
│           │   ├── ic_splash_wordmark.xml · 启动屏矢量文字标基底（288dp 画布 + 居中组 0.89×：顶部双层四芒星徽记 + All That Is , Mine + 所见皆属我 Mio 转曲路径；标题同色描边加重字重 + 标题镜像倒影（scaleY=-1 + aapt:attr 线性渐变 30%→透明 + clip-path 镜像带）；色引 @color/splash_wordmark_*·splash_reflect_*）
│           │   └── ic_splash_wordmark_anim.xml · 启动屏动态矢量（AnimatedVectorDrawable，引用 ic_splash_wordmark：双层四芒星双向旋转、主标轻浮、倒影漾开、副标渐显，不阻塞加载时长）
│           ├── mipmap-anydpi-v26/     · 只放启动图标
│           │   └── ic_launcher.xml            · 自适应启动图标（background / foreground / monochrome 三层全矢量）
│           ├── values/                · strings / themes / colors（启动期最少）
│           │   ├── colors.xml         · 启动期颜色（启动图标背景 + 启动屏纯白背景/纯黑文字标/倒影渐变两色）
│           │   ├── strings.xml        · 仅 app_name（应用名；其余 UI 文案已下沉各 feature strings.xml）
│           │   └── themes.xml         · 应用、启动屏与桌宠任务小窗的窗口主题。
│           ├── values-night/          · 启动屏暗色（跟随系统深色模式）
│           │   └── colors.xml         · 纯黑背景 + 纯白文字标 + 白色倒影渐变（色值单一来源，矢量不复制 drawable-night）
│           └── xml/                   · FileProvider 路径与系统助理配置。
│               ├── mio_voice_interaction.xml · 系统助理会话和识别组件声明。
│               ├── mio_recognition_service.xml · 识别组件的系统选择策略。
│               └── file_paths.xml     · cache-path 两面：camera（.）+ rich_external（richcontent_external/ 单目录——富内容 B 类「外部浏览器打开」T7/T8b；宿主只留最新一枚可再生临时文件）
│               └── file_paths.xml     · 相机拍照临时缓存路径
│   ├── src/test/java/com/mine/mio/
│   │   ├── navigation/            · 应用导航与提示注入布局测试。
│   │   │   ├── AutomationScopeNavigationTest.kt · 验证一步与两步选择、返回、取消和失效目标。
│   │   │   └── HomeReturnTimingTest.kt · 测量 Home 回程开始露出聊天与转场结束的时刻，覆盖进场中立即返回。
│   │   ├── generation/ComfyImageEntrypointsTest.kt
│   │   ├── McpOAuthCallbackActivityTest.kt · 校验 MCP OAuth 回调 URI 过滤与复原主任务栈转发标记。
│   │   ├── infra/OkHttpPluginMediaBodyTest.kt · 宿主媒体文件请求体的流式上传、区间读取与取消回归。
│   │   ├── server/LocalNodeServerConfigStoreTest.kt · 本机运行模式默认 `EMBEDDED`、加密令牌持久化、端口/局域网/令牌轮换与跨进程运行态快照单测。
│   │   ├── generation/VideoEntrypointsTest.kt · Chat、流程和创作库经生产仓储和模拟方舟交付视频。
│   │   └── di/                    · Koin 装配验证
│   │       ├── KoinGraphVerifyTest.kt · 验证应用依赖图和导航提供的会话归属、主题色数与主题 ID。
│   │       ├── AgentRuntimeGraphTest.kt · 从生产运行时模块启动带测试端口的独立 Koin 图。
│   │       └── KoinReflectionInjectionGateTest.kt · 检查反射构造及显式工厂中的默认参数装配。
│   └── src/release/generated/baselineProfiles/ · 真机采集 Baseline Profile（RMX3823/Android 16/API 36，伞任务 :app:generateReleaseBaselineProfile；HRF 29,408 行 3.25MB，旅程 = 冷启动首帧 + 消息列表上滑×2/下滑回尾，includeInStartupProfile=true 故两文件同量；AGP 自动并入 release 的 art profile 合并链、与 src/main 手写种子取并集，再采集 = 重跑任务覆盖更新；装机闸教训 = ddmlib 会话安装可能撞 ColorOS USB 安装确认，先手动 adb install 一次即通）
│       ├── baseline-prof.txt         · 全量 profile（HSPL/SPL 方法清单：启动 + 滚动热路径）
│       └── startup-prof.txt          · 启动子集 profile（startup dex 布局优化专用）
│
├── server/                         · 独立可执行无头服务端薄壳（纯 JVM `application` · `mio-server`，内核装配统一委托 `core:assembly`）
│   ├── build.gradle.kts            · [构建配置·不展开]
│   ├── src/main/java/com/mine/mio/server/
│   │   ├── Main.kt                 · CLI 入口、回环/局域网可连地址与模式信息打印及 JVM ShutdownHook 优雅停机。
│   │   ├── ServerCli.kt            · CLI/环境变量解析（含 `--expose-lan` / `--platform` / `--node-bin` / `--browser-bin` / `--no-auto-runtime` / `MIO_HOST` / `MIO_PORT` / `MIO_NODE_NAME`）与 `server.json` 32 字节随机 Token 持久化（POSIX `0600`）。
│   │   └── HeadlessMioServer.kt    · 无头服务端薄壳容器（构造 `DesktopNodeConfig` 委托 `mioDesktopNodeModules` + `HeadlessBootstrap` + `MioHttpServer` + 优雅关停）。
│   └── src/test/java/com/mine/mio/server/
│       ├── ServerCliAndCapabilitiesTest.kt · CLI `--expose-lan`/环境变量解析及 `/api/v1/info` 平台元数据与正交能力集回归测试。
│       ├── ServerBrowserPlatformDispatchTest.kt · Windows 与 Linux 无头服务端均完整注册 12 `browser_*` + `url_content` + 4 `google_*` 工具回归测试。
│       ├── ServerDevicePlatformDispatchTest.kt · Windows 服务端自动挂载 18 件 `device_*` 工具与 Linux 无头分流零图形工具端到端测试。
│       ├── RemotePluginCloudE2eTest.kt · 远端插件 ZIP 上传安装、自托管 Node 运行时校验、服务端工具撞名拦截与 SSE 运行态实时推送端到端测试。
│       ├── HeadlessServerE2eTest.kt · Windows 真端口回环 LLM 聊天→`workenv_write_file` 真执行→冷重启持久化端到端测试。
│       ├── UsageStatsServerSyncTest.kt · 无头服务端持久账本端到端回归：写消息→删会话→`/api/v1/stats/usage` 按助手与模型 `wireId` 核验→冷重启持久化验证。
│       ├── RemoteAutomationSyncTest.kt · 远端模式自动化端到端回归：列表解码、配置基线、创建带绑定、复制、范围与绑定修改、删除、手动触发、SSE 投递/报错推送及本地定时隔离。
│       ├── RemoteNodeFileAndAttachmentTest.kt · 统一节点文件 API（stat/text/raw+ETag+越权拒访）、工作区二进制无损流与窗口读、云端文档流式上传端到端回归。
│       ├── HeadlessAssetsAndMediaTest.kt · 工作区/记忆/知识库/预设/技能/统计与鉴权 `Range` 206 媒体流端到端测试。
│       ├── BackendRouterHotSwitchTest.kt · 双真节点 `Local → Remote → Local` 热切换与数据零污染隔离端到端测试。
│       ├── P2FullRemoteIsolationTest.kt · P2 14 项关键云端服务全量远端隔离与零污染端到端测试。
│       ├── P3FullRemoteIsolationTest.kt · P3 12 项语音与多媒体创作库全量远端隔离与零污染端到端测试。
│       └── UnifiedSseStreamAndRuntimeSyncTest.kt · 单 SSE 权威流、权限模式远端切换与确认弹窗、高频流式不挤掉审批、待发队列/待办同步与重连对账端到端测试。
│
├── feature/                        · ② 功能模块层（19 页面各一 android-library，仅依赖 core:model + core:domain + core:designsystem；chat 另依赖 core:renderengine 渲染引擎 + core:highlight 语法高亮引擎）
│   ├── browser/ · 两层封装浏览器（内层浏览器外壳 + 外层整窗等比自由小窗）
│   │   ├── build.gradle.kts · Android 和 Compose 配置
│   │   ├── src/main/java/com/mine/mio/feature/browser/
│   │   │   ├── BrowserPane.kt · 浏览器会话订阅、目标引用回调和浮窗动作装配
│   │   │   ├── BrowserFloatingWindow.kt · 外层自由小窗宿主（顶部无气泡动态三点、透明底边/下角缩放带、1:1 网址输入浮层与保活收胶囊）
│   │   │   ├── BrowserScaledLayout.kt · 固定逻辑视口测量一次、外层 graphicsLayer 整窗等比缩放与最小化 0×0 保活
│   │   │   ├── BrowserTouchHost.kt · 原生 AndroidView 触摸边界逆矩阵变换（覆盖多指缩放与历史采样点）
│   │   │   ├── BrowserInputTransform.kt · 2×2 局部坐标轴缩放/旋转求逆纯函数
│   │   │   ├── BrowserViewport.kt · 固定逻辑视口 WebView 挂载与 BrowserTouchHost 坐标同步
│   │   │   ├── BrowserTopControlPill.kt · 顶部无气泡动态三点（全屏隐藏/缩过小渐隐/拖动移窗不触发/静止长按弹 4 键含取消）
│   │   │   ├── BrowserAddressOverlay.kt · 独立 1:1 非缩放网址/搜索输入浮层与地址格式化
│   │   │   ├── BrowserBottomBar.kt · 内层底栏 5 键均分（后退/前进/新建/标签数/更多），随整窗等比缩放永不挤出
│   │   │   ├── BrowserHomeTab.kt · 空白新标签主页（点击居中搜索框打开 1:1 非缩放网址输入浮层）
│   │   │   ├── BrowserTabSwitcher.kt · 多标签页管理面板（新建/切换/单个关闭）
│   │   │   ├── BrowserWindowGeometry.kt · 固定逻辑视口 + 等比缩放几何、默认 2:3 右上角停靠、底边/下角 1:1 缩放与智能键盘避让
│   │   │   ├── BrowserWindowState.kt · 可保存的显示状态、三点展开态、地址编辑态与窗内子页选择
│   │   │   ├── BrowserWindowMotion.kt · 按钮驱动的位置与缩放比例平滑动效
│   │   │   ├── BrowserWindowGestures.kt · 顶部三点拖动/静止长按单通道手势、根坐标 1:1 拖放与底边/下角透明缩放覆盖层
│   │   │   ├── BrowserWindowChrome.kt · 内层浏览器外壳装配（无顶部实体杠、2dp 顶部加载条 + 网页/主页/标签/工具/控件筛选 + 底栏）
│   │   │   ├── BrowserWindowCapsule.kt · 最小化胶囊（站点/标签数/状态）、还原与双向自由拖动
│   │   │   ├── BrowserWindowDimens.kt · 浏览器内外层共享尺寸
│   │   │   └── BrowserTargets.kt · 控件筛选、类型切换和目标列表
│   │   ├── src/main/res/values/strings.xml · 浏览器界面文案
│   │   └── src/test/java/com/mine/mio/feature/browser/
│   │       ├── BrowserInputTransformTest.kt · 等比小窗触摸逆矩阵、双指与祖先变换回归
│   │       ├── BrowserWindowGeometryTest.kt · 固定逻辑视口、底边/下角等比缩放、阈值收起与键盘投影回归
│   │       └── BrowserCapsulePositionTest.kt · 胶囊双向拖动、四边约束与位置保持回归
│   ├── chat/                       · 聊天核心（namespace com.mine.mio.feature.chat）
│   │   ├── build.gradle.kts        · 聊天模块依赖、Compose 与单测构建，内容准备接 core:contentui。
│   │   ├── AndroidManifest.xml     · 模块清单：POST_NOTIFICATIONS（API 33+ 运行时权限）+ WRITE_EXTERNAL_STORAGE maxSdkVersion=28（**富内容 FileProvider 归 app 主清单单一实例**——同类名双声明合并期冲突，T8b 实证修）+ **enableOnBackInvokedCallback=true（2026-10-23：predictive back 系统总开关——不开则手势返回恒走传统模式，nav3 的 seek/跟手链路整体不生效）**
│   │   ├── NOTICE.md               · 富内容本地 WebView 资产溯源登记（Tailwind 3.4.16 / js-yaml 4.3.2 / Font Awesome 4.7.0 / Mermaid 11.17.2 来源、许可与 SHA-256）
│   │   ├── src/main/
│   │       ├── java/com/mine/mio/feature/chat/
│   │       │   ├── ChatUiState.kt · 聊天状态、实时回复身份、双向分页进度与启动恢复会话槽。
│   │       │   ├── ChatUiStateProjection.kt · 按当前会话合并历史消息、在飞回复与内核轮状态。历史和回复均未变化时复用已投影的消息列表。
│   │       │   ├── ChatViewModel.kt · 聊天页门面（薄壳）：按 nav entry 创建随页面销毁，只转发不起协程不持生成态——构造器 internal 收 ChatGenerationHost（进程级单例），转发 uiState/errorEvents/noticeEvents/sessionScrolls + notifier（只维护在屏态）+ 16 个入口（发送/重生成/滑版本/删/编辑/loadOlder/思考档/压缩/会话选建新/取消等）；生成态与编排全在宿主 ⇒ 换页不断生成、VM 重建读同一 StateFlow 气泡不丢；**onA2uiAction（M2）：A2UI 卡片按钮回传 → programmaticTurns.submit(EXTERNAL)（生成中内核排队；空会话静默返回）**
│   │       │   ├── ChatWiring.kt · 聊天页面呈现生命周期与通知处理。
│   │       │   ├── ChatGenerationHost.kt · 主聊天或子代理页面的状态合成、流式投影和通知适配。
│   │       │   ├── ChatGenerationHostActions.kt · 用户动作到领域命令和视图投影的转发。
│   │       │   ├── ChatSteerController.kt · 会话待发的草稿快照、接纳确认、上提、编辑与撤回。
│   │       │   ├── ChatLiveGeneration.kt · 在飞生成**表现层注册项** + 叠加（internal 纯函数，JVM 可测；#64 P6 后只剩表现职责）：LiveGeneration（replyId/sessionId/replacedId/swipeGroupId/parts〔事件累积+#10 合并窗〕/assistantId/**modelId〔2026-11-14：本轮实际模型库主键，登记时写一次；消息头按条显模型图标靠它，中途切模型不回溯〕**/**usage+stats〔流式期实时统计 2026-11-11：req 数/token 估算/活体耗时，首个请求发出即有；null = 统计未到占位撑着〕**——**轮相位三旗〔awaitingFirstToken/awaitingRound/flowNode〕已上提内核 KernelLive**，本类不再是状态真相源）+ withLive 幂等叠加三分支（含 replyId 替该条/replacedId 原位替/否则追加；**空占位**——新轮从 register 起叠加空 parts 占位、首 delta 原地长出〔§3.9 首现语义〕；重生成等待期豁免；**modelId 随气泡叠加**——否则流式期先回落当前模型、落库瞬间跳变；usage/stats 随气泡叠加）+ liveFor/isGeneratingFor 按会话判；**门卫边界知情项**：isGenerating 守 UI 发送意图（③ 登记→submit 间最长 60s 压缩窗，内核尚不知情），与 kernel.observe 的 run 真相是两段生命周期
│   │       │   ├── ChatTimelineWriter.kt · 流式内容和统计的帧合并、提交后的在飞状态交接。
│   │       │   ├── StreamFrameCoalescer.kt · 流式增量落屏合并窗口（internal）：**双槽帧（2026-11-11）**——窗口内同 key 多次 delta 只留最后一份 parts、实时统计（usage/stats）各写各的槽共一个窗口（统计跳动与内容渲染同节奏，不多付一次重组）、到期尾随补发一次 ⇒ 下游链（withLive 叠加/气泡重组/换肤变换/Markdown 重解析）每帧至多一遍；**补发后帧留在 pending**（只来统计没来内容的窗口带最后已知 parts 落屏——摘掉会让统计帧清空内容槽把气泡闪没）；parts 是全量快照，合并只改「何时写」不改「写什么」，不丢字；⚠ 只在主线程用（HashMap 不加锁）；STREAM_COALESCE_MS = 16L；承重论证详版在类 KDoc
│   │       │   ├── ChatMessageOps.kt · 处理消息编辑、删除、版本切换及模型选择。模型写入按点击时的会话或助手定位。
│   │       │   ├── ChatModelThinkingOps.kt · 聊天面板思考档位写口（internal）：读 `selection.currentModelId` → 模型 → provider type，基座 = `model.thinking ?: type.defaultThinking()`；改 selectedIndex 后 `modelRepo.upsert`，等于协议默认归一 null；纯函数 `nextThinkingSelection` 供 JVM 单测；不碰会话/助手
│   │       │   ├── SessionCache.kt · 会话驻留窗口、版本图与两侧页界。已看过的区域在重载时延续。
│   │       │   │   ├── ChatSessionManager.kt · 会话切换、后台抽屉预取、读位窗口装载、双向分页和回尾；提示词完整链仍由 chainForPrompt 读取。
│   │       │   │   ├── AdjacentSessionPages.kt · 两侧各缓存一个相邻页，滑动方向优先，切会话取消。
│   │       │   ├── SessionDeletion.kt · 调用核心删除接口后更新聊天投影和选择。
│   │       │   ├── SessionEviction.kt · 删除会话后的内存清场（internal 扩展）：登记墓碑 + 丢 cacheBySession/sessionDrafts/滚动位置；独立成文件守 ChatSessionManager 300 行硬门（2026-10-31）
│   │       │   ├── ChatRegenerator.kt · 登记目标会话的重生成意图，阻止重复提交，提交失败或取消时释放登记。
│   │       │   ├── ChatSendCoordinator.kt · 从当前会话草稿发起乐观消息，按请求及原会话处理接纳、排队与拒绝。

│   │       │   ├── ChatCompressor.kt · 发送前自动压缩与按来源会话 ID 执行的手动压缩，共用 ContextBudget 并反馈结果。
│   │       │   ├── ChatGreetingSeeder.kt · 开场白播种协作类（internal，懒播种两段式的 feature 侧：竞态编排 + UI 投影 + 预热）：新聊态虚拟开场白气泡（vg 稳定 id、可滑切/改/删不落库）+ 代际令牌防串台 + 等皮/预热时序（治A 双跳/治C 稳定 id/第四装载点/夜十四宏指纹等待链）；域规则半段（候选裁决/逐条独立宏解析 Default/守卫落库）= core:domain GreetingSeeder、预览态（版本文本+当前位）= GreetingPreview 值对象；铁律只在新会话创建瞬间写：切进已有会话清 pending + hasAnyMessage 空检 + 助手一致性校验三道闸
│   │       │   ├── ChatDisplayScripts.kt · 显示端正则脚本流（方案 B 收集面；**#47 快照制·零引用**：开关/引用/模式全读会话 config，经 `PromptRouteResolver.effectiveConfig`〔config 缺 = 哨兵回退助手当前值一次；助手仅回退用〕）→ flatMapLatest 三路 Room Flow（助手私有受 **cfg.regexEnabled** 门控/**预设内建仅 PRESET 且 cfg.presetId 可解析才收集**——SIMPLE 下绑定不消费、显示端同不跑，防两侧口径漂移/引用全局按 **cfg.referencedRegexScriptIds** 序跳过缺失）→脚本/开关/换绑/改模式/config 任一变化即时重发→渲染端即时换肤；只喂显示通道，prompt 管线不消费
│   │       │   ├── A2uiActionBus.kt · **A2UI 卡片交互总线（M2）**：进程级单例（提问卡 QuestionBus 同款拓扑——避免 onAction 回调穿五层渲染树）；A2uiCardHost 拦截器点击现场投递（tryEmit 满则丢——点击可重试不排队）→ ChatScreen 挂载点消费成程序化一轮；A2uiActionEvent(eventName/context/surfaceId/componentId) + toUserText()（action → `[a2ui-action] {"name":…,"context":…}` 用户消息文本；手写小 JSON 发射器序列化 context Any? 树）
│   │       │   ├── KernelEventProjection.kt · 只读展示事件到聊天气泡投影的适配。
│   │       │   ├── AutomationDeliverWiring.kt · 自动化 Deliver 轨投递接线：收 AutomationDeliverBus.requests → `programmatic.submit(source=SCHEDULE)`；prompt 已由编排器框定 `[自动化]` 前缀
│   │       │   ├── ChatScreen.kt · 聊天页入口，收集交互状态和字体设置，挂载消息、输入、工具回交及会话配置。
│   │       │   ├── ChatScreenMounts.kt · 聊天宿主订阅已选字体组，并向正文、富内容、流程、朗读、问答和编辑器提供各自的上下文。
│   │       │   ├── RunInterventionScreen.kt · 单列步骤、顶栏新增、长按换序及行尾删除。
│   │       │   ├── InterventionStepList.kt · 将阶段配置映射为一份有序列表，按步骤标识保存位置、修改时机。
│   │       │   ├── RunInterventionViewModel.kt · 绑定真实资源、配置写入和当前会话最近步骤记录。
│   │       │   ├── InterventionStepEditor.kt · 步骤详情中的执行时机、模型与预设绑定、工具和上下文配置。
│   │       │   ├── SessionConfigScreen.kt · 按路由归属装配工具、绑定、执行模式、运行干预和压缩页。
│   │       │   ├── SubagentChatScreen.kt · 复用 ChatScreen，以子会话 ID 创建作用域选中态和宿主，进场刷新时间线。
│   │       │   ├── ChatScopedHostFactory.kt · 独立页选中态、草稿和呈现缓存，共用应用运行时。
│   │       │   ├── ScopedChatSelection.kt · 子代理页选中态存储（internal）：SelectionStore 内存实现，模型/助手/会话三指针只回灌本页、不落盘不碰全局；ChatSelection 构造后即固定在该子代理会话
│   │       │   ├── ChatScreenData.kt · 装配聊天展示数据、会话配置订阅、输入栏回调和全局提示条。
│   │       │   ├── ChatDrawer.kt    · 侧栏：切换助手/会话日期分组/多选标题栏/底置 置顶·删除（多选态）或日昼时钟卡（常态，active = 开闸 tick）；底部用户区住 home 设置页签，档案页唯一入口在那；置顶/删在 launch 前同步快照 ids/allPinned（协程内晚读恒空集）；滚动位经 drawerVM 普通字段透传 + onScrolled 回写（400ms 尾去抖落盘）；头部槽 DrawerHeaderSlot、多选操作栏 DrawerMultiSelectFooter（接线由下注入）
│   │       │   ├── ChatDrawerViewModel.kt · 会话列表 VM：observeByAssistant→分组 SessionListItem 三型 + 置顶头唯一守卫（一次性旗标——SQL 序交错双置顶头 = Lazy 重复 key 崩溃）+ 滚动寄存 drawerScrollIndex/Offset（⚠ 刻意普通字段非 State，防每滚动帧全树重组）；初值构造时同步读 ChatViewStateStore；写走 onDrawerScrolled（同值早退 + 400ms 尾去抖）、onCleared apply() 兜底 + **deleteSession/deleteSessions 转发 SessionDeletion（UI 不再直调仓储，2026-10-31）**
│   │       │   ├── SessionListItem.kt     · 会话列表项 sealed interface（PinnedHeader/DateHeader/Item）+ key/contentTypeTag 两属性收口：key 唯一性可证（行 = session.id、头 = hdr- 前缀，两类永不碰撞），contentType 按渲染形态分类（组头/会话行不共享槽池）
│   │       │   ├── ChatDimens.kt    · 侧栏抽屉共用尺寸（internal object：drawerMenuWidth 144dp——菜单横移量按列表级实测宽度算与行渲染两处共用，跨两文件故落 feature 级）
│   │       │   ├── background/       · 后台中心（右上角入口，#70 M1）：三分区锚定下拉 + 二级弹窗（高度帽 420dp 内滚）
│   │       │   │   ├── BackgroundCenterViewModel.kt · 汇聚子代理、后台作业和记忆沉淀状态，转发作业操作
│   │       │   │   ├── BackgroundCenterButton.kt · 后台中心的胶囊按钮、运行徽章与菜单。
│   │       │   │   ├── BackgroundWorkRow.kt · 子代理、后台作业、流程运行的单行入口。
│   │       │   │   ├── BackgroundFlowsDialog.kt · 后台中心的会话流程列表与父 run 详情。
│   │       │   │   ├── BackgroundCenterDialogs.kt · 后台中心共用弹窗与空列表展示。
│   │       │   │   ├── BackgroundSubagentsDialog.kt · 【2026-11-13 行菜单外层 Box → AppPopover（无焦点 + 拦截层 + 返回键归属）】子代理列表（2026-11-06 侧栏行式：**单行** = 会话名（左，单行省略）+ **运行中 8dp 主色小圆点**（右），行高同侧边栏；点行 = 收弹窗进子代理会话页；**长按只留「删除」**〔单项菜单 → 确认弹窗〔2026-11-13 换 FocuslessScrimDialog 壳：不抢焦点、键盘在场不收〕→ `deleteSubagent` 走 SessionDeletion〕；空态 EmptyLine；短 id 与「已结束」文案退役）
│   │       │   │   └── BackgroundJobsDialog.kt · 后台作业列表与详情，按作业状态读取日志正文
│   │       │   ├── component/       · 聊天页 / 侧边栏私有子组件
│   │       │   │   ├── AskUserDialog.kt · 模型提问弹窗（#72 M4：消费 QuestionBus 挂卡队首，单选点选项即回/多选 chip 勾选+确认，恒带自填框，不许 dismiss 必须作答；**M8 富选项：标题行显示 header 短标题（缺省默认题头），选项支持 {label, description}——单选 TextButton 内 Column 主文案+说明小字、多选 FilterChip + 说明小字**；@Preview 单/多两枚）
│   │       │   │   ├── ChatDrawerHost.kt · 抽屉宿主：ModalNavigationDrawer + ChatDrawer 面板（实测宽度由内部 onSizeChanged 收口；drawerState.isOpen 作 active 下传闸时钟卡）+ 挤压模式内容层 graphicsLayer 进度变换（缩放 1→0.92 + 1:1 右移，NaN/未测宽守卫；overlay 模式恒等变换；壁纸层由调用者放内容内部一起变）；drawerState 由页面持有（BackHandler/顶栏层跨用）
│   │       │   │   ├── ChatScreenFrame.kt · 聊天页抽屉宿主框（internal）：外层 Box 收 ChatDrawerHost（pushSidebar 挤压/覆盖）+ 内衬背景层 AssistantBackground（PageBackdrop 首实例：hazeSource 采样源 + LocalBackdrop provide，随抽屉挤压变换层内一起缩放平移）+ 内容槽（宿主装 ChatScaffoldContent）
│   │       │   │   ├── FlowExecutionCard.kt · 会话流程快照、回复归属与节点状态投影。
│   │       │   │   ├── FlowTaskResultDialog.kt · 任务全屏只读过程页，复用聊天消息列表并衔接实时与归档消息块。
│   │       │   │   ├── ChatScaffoldContent.kt · 聊天页骨架，装配悬浮顶栏、消息区、输入栏与任务卡。
│   │       │   │   ├── ChatTopBar.kt · 左侧胶囊提供侧栏、会话视图与工作目录，右侧提供配置、后台中心和新建会话。
│   │       │   │   ├── ChatSessionSwitcher.kt · 会话转场、正文与已发图宽高准备窗口、冷启动无渐显接入。
│   │       │   │   ├── HomeChatWindow.kt · 主聊天条目持有的可读窗口，按当前消息、显示配置和读位恢复。
│   │       │   │   ├── PreparedChatContent.kt · 按窗口准备正文和已发图宽高（支持渲染键缓存命中、内存首屏直出与首屏优先渐进），保留等待完成态接替的实时回复。
│   │       │   │   ├── AssistantSwitcher.kt · 【2026-11-13 收口 AppPopover：触发行 toggle、菜单改无焦点、外点/返回归收口件】顶栏助手切换器：当前助手显示条（头像+名+下拉箭头）→ 等宽圆角下拉菜单；触发行 AssistantSwitcherTrigger（实测宽度经 onWidthChanged 回传主体供下拉等宽用），主体持 expanded 态 + Box{触发行 + 下拉菜单}
│   │       │   │   ├── SessionDrawerList.kt · 抽屉会话列表骨架：LazyColumn + key + contentType + **三种 item 全挂 `Modifier.animateItem()`**（删会话 = 被删行原地淡出 + 其余行 spring 上移，2026-10-28） + onSizeChanged 实测宽度供全行菜单横移 + rememberLazyListState 滚动记忆 + snapshotFlow 回写 VM；拆分为三件：DrawerListScrollMemory（效应对声明序即契约）/DrawerSessionItemRow（置顶/**创建分支〔SessionForkRepository.branchSession 全量拷贝，2026-11-09〕**/删落库直连，modifier 透传动画槽）/SessionRenameDialogHost（重命名，remember(targetId) 现名快照）；**删会话改为 onDeleteRequest 上抛（UI 不直调仓储），2026-10-31**
│   │       │   │   ├── DrawerSessionRow.kt · 【2026-11-13 长按菜单外层 Box → AppPopover（无焦点 + 拦截层 + 返回键归属）】抽屉单条会话行：圆角高亮 + 多选勾 + 长按菜单（右对齐；**多选/置顶/重命名/创建分支/删除 五项，2026-11-09**）+ 组头（置顶/日期，均收 `modifier` 动画槽）+ 幽灵菜单守卫（DisposableEffect：Lazy item 回收时弹窗随槽销毁、onDismissRequest 不回调，残留态会让菜单滚回视口凭空弹出；挂 animateItem 后该守卫随淡出延后一个动画时长触发，语义不变）；⚠ 菜单外 0 尺寸包裹 Box 不可撤——DropdownMenu 锚取宿主 bounds.bottom，整行作锚会让菜单下坠一行；动画 modifier 必须落整行根 Box（不是内层 Row）；行内容拆 DrawerSessionRowContent，Row 修饰符链与包裹留主体
│   │       │   │   ├── DayNightClock.kt · 日昼夜时钟卡：卡底随主题透明，只留滑轨·滑块/夜间星点/底两列界限字；当前时间为 8sp 小字挂滑块下方跟随（在 DayNightTrack 内）；日落/日出标 10sp；15s tick + active = 抽屉开闸；文字辉光仅暗底（primary tint + blur 近似）
│   │       │   │   ├── DayNightSky.kt · 时钟卡昼夜分段数学与星空：日落 17:59/日出 05:54 硬编码常量 + 段内进度 + 星窗 21:00–05:00（两端 30 分钟渐显渐隐）+ drawStars（16 星，色 = 主题 onSurface）
│   │       │   │   ├── DayNightTrack.kt · 日夜时钟轨道、滑块和日月切换。呼吸参数在绘制层读取，随行时刻钳在轨道内。
│   │       │   │   ├── FocuslessScrimDialog.kt · 无抢焦点弹窗壳（2026-11-13 输入态保键盘案）：focusless `Popup` + 全屏遮罩（点遮罩 = 关）+ 居中内容（内容层自吞点按防误关）；本版 Compose `DialogProperties` 无 decorative ⇒ Dialog/AlertDialog 窗口必抢焦点必收键盘，输入态要保键盘的弹窗（思考档位/后台中心二级窗/子代理删除确认）统一换本壳；返回键收不到，由各宿主 BackHandler 兜「先关弹窗」
│   │       │   │   ├── InertSheetDragHandle.kt · sheet 拖拽把手（2026-11-13 三拍「还原」，用户令）：外观/按压反馈照 M3 原装——32×4 横条（onSurfaceVariant）+ 上下各 22dp 留白 + 按压白块（bounded ripple，宿主 = 全宽 × 48dp 把手区，与 M3 包装层 clickable 同构）；**只删两行为不还原**：长按 tooltip（占位）与点按收面板（onClick 空操作）；把手不拦截拖动 ⇒ 下滑收面板照常；附件面板与消息「更多」面板共用
│   │       │   │   ├── ShellApprovalDialog.kt · 当前根会话工具确认弹窗（单次放行、本会话前缀记住与高危警示）
│   │       │   │   └── NoRippleClickable.kt · 无水波纹点击 Modifier 扩展（internal，AssistantSwitcher 消费）
│   │       │   ├── composer/        · 输入栏和会话配置菜单
│   │       │   │   ├── AttachSheet.kt · 附件入口和选取结果接线，应用内附件确认时预读预览尺寸。
│   │       │   │   ├── AttachMenuPopup.kt · 附件无焦点横向浮层，优先锚点上方，Composer 表面。
│   │       │   │   ├── AttachSheetMain.kt · 附件横向图文入口：拍照/图库/文件/应用内，超宽横向滚动。
│   │       │   │   ├── InAppFilesPicker.kt · 应用内多选，图片三列等比方格，文件用 EntityCard 展示名称、格式、大小和选中态。
│   │       │   │   ├── ModelChipMenu.kt · 【2026-11-13 收口 AppPopover：单击 toggle、菜单无焦点、外点/二次点与返回键归收口件】底部行左侧模型 chip（回归原样式——32dp 热区圆 + 品牌图标/通用占位，无箭头无文字）：**单击 → 直接弹 ModelSelectMenu（2026-11-13 两叉退役：思考入口已在长按配置盒，不再借道 chip）**；菜单 focusless（键盘在场不收、浮输入框上方）+ 本件 BackHandler 兜「先关菜单」
│   │       │   │   ├── ThinkingLevelDialog.kt · 思考档位弹窗（2026-11-05 旧样式恢复：居中卡 + 公共 ThinkingLevelSlider +「完成」，点档即写回模型、不关窗可连续调；**2026-11-13 换 FocuslessScrimDialog 壳：不抢焦点、键盘在场不收**）——chip 思考叉与配置菜单「思考」行共用（窄盒版 ThinkingLevelMenu 已退役）
│   │       │   │   ├── ChatPermissions.kt · 会话权限状态与确认、审批弹窗接线
│   │       │   │   ├── ConfigBoxPermissionMenu.kt · 会话权限三档菜单、用途说明和主菜单共用的带色点盾牌。
│   │       │   │   ├── SessionViewMenu.kt · 锚定左侧第二格的会话视图和工作目录菜单（含路径简写）。
│   │       │   │   ├── ConfigBoxMenu.kt · 顶栏会话配置按钮接线与共用菜单；AppPopover 管理主菜单与二级菜单，压缩配置与立即执行分流。
│   │       │   │   ├── ConfigBoxCompressRow.kt · 压缩菜单单行标题与独立立即执行按钮；不显示副标题和导航箭头。
│   │       │   │   ├── ConfigBoxRows.kt · 配置菜单通用行及思考、绑定、执行模式、工具和压缩摘要。
│   │       │   │   ├── ToolsDetailPage.kt · 工具页内容体（2026-11-05 整页化：ToolsDetailBody 单页只剩本地工具——勾选 = 常驻、不勾 = 沉池子靠搜索；内容由 app 薄壳 slot 注入，宿主 = SessionConfigScreen）
│   │       │   │   ├── ComposerBar.kt · 装配输入框、待发送附件与底部按钮行。
│   │       │   │   ├── ComposerDraftSync.kt · 草稿双向同步（自 ComposerBar 拆出，2026-10-23）：外部 draft → 输入框、输入 → VM；**超长粘贴转文件** = 单次插入段 > `LargePasteThreshold` 时截出插入段交 `onLargePaste`（宿主落盘成待发文件），输入框只留其余内容；`externalSet` 标记跳过外部灌入那一拍（切会话恢复大草稿不得被误转文件）
│   │       │   │   ├── LargePaste.kt · 超长粘贴判据（纯函数 JVM 可测）：`LargePasteThreshold = 50_000`（单次插入段，不看输入框总长）+ `insertedSpan(prev, next)` 前后缀对齐法取纯插入区间
│   │       │   │   ├── ChatAttachmentEntries.kt · 超长粘贴落盘为待发文件。移除前台附件后，待发列表及历史均无引用时清理原件。
│   │       │   │   ├── ComposerBindings.kt · 输入栏接线数据包（回调/状态聚合）：附件/草稿/取消/思考档位/模型 chip（chatModels+currentModelId+onModelSelect）/sessionId/整页路由四路（onOpenSessionConfig 携点击瞬间生效快照——配置子页首帧兜底）+ 会话记忆（onOpenSessionMemory）/语音（子代理导航已迁顶栏链 #70 R2；压缩回调链已迁 SessionConfigScreen 直连宿主；模型管理尾行已随菜单改版删除）；**LocalComposerGlass**（ComposerGlass = hazeState；ChatScaffoldContent 注入、输入区悬浮卡消费；玻璃偏好走 LocalSurfaceEngine 不在此包）
│   │       │   │   ├── ContextRing.kt       · 胶囊外沿上下文环（2026-10-25 自发送按钮迁出）：ContextRingData（输入/输出/窗口）+ contextRingSweep 角度夹取（合计 ≥100% 先保输入、输出吃剩余）+ ContextRingState/rememberContextRingState（两扫角 Animatable，值只在 draw 阶段读 ⇒ 扫弧只重绘）+ drawPillContextRing（在 1dp 缝正中按周长填「已用」段，无轨道、12 点起顺时针、平头；null = 不画）+ pillRingStrip（比例→体育场形周长分段：顶边右半/右半圆/底边/左半圆/顶边左半，inline 回调零分配，契约测试入口）
│   │       │   │   ├── SessionConfigViewModel.kt · 提供绑定与流程候选，按指定会话归属写入模式、绑定及压缩参数。
│   │       │   │   ├── RunModeDetailPage.kt · 会话执行模式选择及流程图绑定入口说明。
│   │       │   │   ├── ComposerTaskBar.kt · 横滑任务小块原地高亮与上方独立满宽详情卡纵向展开
│   │       │   │   ├── QueueDetails.kt · 按来源展示待发和附件，用户队列按展开时的主 run 提供补充与切换操作。
│   │       │   │   ├── TodoDetails.kt · 清单条目、进度与优先级标记，以及目标详情展示
│   │       │   │   ├── ComposerBottomRow.kt · 布局左侧模型入口、中间胶囊及附件菜单、右侧发送/停止键。
│   │       │   │   ├── ComposerDecorPill.kt · 中央装饰胶囊绘制：DecorPillRingGeometry + decorPillRingGeometry() 解出胶囊外扩 1dp 的体育场缝几何（**缝与上下文环共用一份，禁止各算**）+ drawDecorPillHole 在气泡层剜 1dp 格线环（Clear 需气泡离屏合成；同时是上下文环的隐形轨道，必先于环执行）+ drawDecorPillFace 在胶囊节点层描白线柄与生成周期四色渐变环（等待闪动/接收旋转；经节点自绘才整节点飞）
│   │       │   │   ├── ComposerPillButton.kt · 胶囊单击附件、双击 Home、长按录音；录音时仅画响度短柱，平时画白线与生成描边。
│   │       │   │   ├── ComposerPillWaveform.kt · 录音时采样七段实时响度，绘制居中白色圆角短柱；新样本从右进入，静音显示七个圆点。
│   │       │   │   ├── ComposerDimens.kt   · 输入栏共享尺寸（internal object ComposerDimens：barMargin = 12dp（一值管输入气泡离屏左右/离底 + 胶囊底距 + 按钮行内距 + 键盘跟随坡长）/ buttonSize / pillWidth / cardCorner + cardBottomGap（输入区悬浮卡圆角与底距，两侧边距同走 barMargin））
│   │       │   │   ├── CompressDetailPage.kt · 会话上下文压缩页：压缩方式（触顶压缩 / 预压缩）+ 触发/保留/压缩比四滚轮与右对齐「立即压缩」入口。
│   │       │   │   ├── CompressModelRow.kt · 调用绑定中的压缩模型行，显示模型胶囊和选择菜单。
│   │       │   │   ├── SlashCommandPopup.kt · 输入框上方悬浮斜杠命令面板：复用输入栏同族表面，按前缀/参数过滤并显式点击触发。
│   │       │   │   ├── SlashCommandResultSheet.kt · 斜杠命令宿主状态与多行命令回执底部弹层（支持选择与复制，零对话污染）。
│   │       │   │   ├── FlowBindingRow.kt · Agent 分区的流程图选择、解绑与失效引用显示。
│   │       │   │   ├── InjectPickerDialogs.kt · 会话预设、世界书与正则的实际资源候选。
│   │       │   │   ├── InjectDetailPage.kt · 提示词注入分区，展示预设、世界书和正则副标题及绑定选择。
│   │       │   │   └── SendStopIcon.kt     · 发送↔停止图标切换（箭头↔方块，双 Animatable alpha/rotation 旋转交叉淡入淡出，350ms）
│   │       │   ├── attachments/     · 附件（导入 + 输入区 chip）
│   │       │   │   ├── AttachmentFiles.kt · 附件导入、相机落盘、内容寻址与待发文件清理。选取时预读显示元数据。
│   │       │   │   ├── InAppFiles.kt    · 应用内附件库（#84 数据面）：listInAppFiles 扫真相目录（非空常规文件按修改时间倒序；**导入暂存 `.tmp_` 前缀不进列表**，孤儿清扫兜底）→ InAppFile（part 复用原 url + path 本地绝对路径 + isImage 甄别）；isImageFile(name, head) **与导入面 partOf 同一权威**（2026-11-13 起归一化分类替代五后缀小表——heic/bmp 等旧白名单漏掉的图补齐，伪装图片的二进制归文件，与导入面不再各持一张表）；fileUrlOrNull/localPathOrNull（internal，引用守卫与落盘共用）
│   │       │   │   ├── AttachmentChips.kt · 待发附件横滑栏（图与文件底对齐）、图片共享元素起点与移除按钮。
│   │       │   │   ├── AttachmentFileCard.kt · 聊天统一文件双行薄卡（图标底托 + 文件名 + 格式/大小副信息），供待发栏、正文文档与交付栏共用。
│   │       │   │   ├── AttachmentMetadata.kt · 经 `NodeFileRepository.stat` 的节点隔离附件/交付物元信息缓存。
│   │       │   │   ├── ChatFileOpener.kt · 聊天交付物与文档统一打开动作（文本进内置高亮页，二进制走零拷贝/云端流式缓存外部打开）。
│   │       │   │   ├── ChatFileViewerScreen.kt · 聊天交付物/文档内置只读源码查看页（复用 `core:editor` + 顶栏「外部打开」）。
│   │       │   │   ├── ChatFileViewerViewModel.kt · 内置只读源码查看页状态管理（经 `NodeFileRepository` 读取与导出）。
│   │       │   │   ├── AttachmentThumbnail.kt · 全局统一聊天图片缩略图规格（最高 96dp、最宽 160dp、最小边 56dp）与等比缩放/裁剪布局。
│   │       │   │   └── DraftImagePreviewScreen.kt · 全屏附件预览、共享元素键与首帧缩略图快照。
│   │       │   ├── background/      · 聊天背景（毛玻璃 hazeSource 采样源）
│   │       │   │   ├── AssistantBackground.kt · 按助手配置装配渐变、图片与 JPG 实况背景。
│   │       │   │   ├── MeshGradientBackground.kt · 动态网格渐变背景，基础色与漂移光斑。
│   │       │   │   ├── MotionPhotoBackground.kt · 异步识别本地 JPG，按聊天生命周期切换封面与视频。
│   │       │   │   └── MotionPhotoTextureView.kt · 播放内嵌视频字节范围，静音循环、等比裁剪并释放 Surface。
│   │       │   ├── message/         · 消息渲染
│   │       │   │   ├── LoadOlderChip.kt · 「加载更早消息」浮条（internal）：TopCenter 胶囊（ContainedLoadingIndicator + chat_loading_older 文案 + surfaceVariant）叠列表顶·标题栏下，AnimatedVisibility 仅 loadingOlder 期间淡入；⚠ 走 overlay 不进 LazyColumn item——加 item 会平移全部下标，位置记忆（index+offset）与预取阈值都吃下标；尺寸私有集中文件顶；@Preview
│   │       │   │   ├── FollowState.kt · Following/Detached 意图、用户滑离与展开滞回、显式读位及 Home 回程保护。
│   │       │   │   ├── MessageList.kt · 以消息与正文行定位首帧，装配读位、跟随、正文预热、分页与会话域消息交互。
│   │       │   │   ├── MessageListItems.kt · 正序消息与连续正文气泡，按稳定键组合正文行。
│   │       │   │   ├── MessageListBody.kt · 正向 LazyColumn、首测与缓存、触摸与读位、回底按钮及列表级原位选字宿主。
│   │       │   │   ├── SessionLoadingSkeleton.kt · 会话装载骨架（2026-10-16 方案 A，Discord/Lody「shape without text」模式）：无缓存首切空窗的形状占位——几枚模拟对话节奏的灰底圆角条（surfaceContainerHigh 65% 主题槽随明暗、无文字无动效不闪）；内容到达由 ChatSessionSwitcher 替换（冷启动恢复直接呈现，应用内切换交叉渐显）；缓存命中永不进（渐进管首次、缓存管回滚，§3.9 两环分工）；2026-10-24 增 contentTopInset（静态骨架不滚动，直接让开悬浮顶栏整条）
│   │       │   │   ├── MessageListScrollEffects.kt · 保存消息与正文读位、Home 离场记录、发送回底登记及统一跟随反馈接线。
│   │       │   │   ├── MessageScrollController.kt · 跟随许可、可观察恢复等待、展开事务、显式回底与统一执行。
│   │       │   │   ├── MessageNestedScrollInput.kt · 正文纵向子滚动的共享输入事务协议，保留原生测量和程序可见性滚动。
│   │       │   │   ├── ReadingEntry.kt · 独立阅读面的单次进入事件。
│   │       │   │   ├── MessageScrollInput.kt · 原生列表输入事务、实际位移归因、无障碍滚动与分页来源。
│   │       │   │   ├── HomeTextRecovery.kt · Home 来源检查点、真实布局与恢复内容呈现回执。
│   │       │   │   ├── MessageFollowEffect.kt · 观察布局与许可变化，持续追尾并保护 Home 与历史窗口读位。
│   │       │   │   ├── MessagePageScroll.kt · 会话边界预取、正文页接入及原生选柄边缘接页，复用滚动接入预算。
│   │       │   │   ├── PageRowWindow.kt · 会话页从接缝按最多 32 个渲染行接入，以布局键和手势位移确认稳定。
│   │       │   │   ├── EventTriggerCard.kt · 事件消息折叠卡，显示来源、时间和可展开正文。子代理报告按交付归属显示「同一轮继续」或「本批另起一轮」，未标记的报告沿用通用标题。
│   │       │   │   ├── MessageBubble.kt · 正文换肤、固定顺序的消息区域及底栏与快捷菜单的共用动作。
│   │       │   │   ├── MessageBubbleContent.kt · 正文长按、动作可用条件、菜单与编辑入口。
│   │       │   │   ├── MessageContextMenu.kt · 按点锚定的无焦点消息快捷菜单，复用颗粒与毛玻璃材质。
│   │       │   │   ├── MessageInteractionState.kt · 会话域菜单锚点、选字所属消息、原生选区与全文状态。
│   │       │   │   ├── InlineMessageSelection.kt · 消息选区建立、业务生命周期与公共文本登记；选择期间登记完整表格行。
│   │       │   │   ├── NativeMessageSelection.kt · Compose 选择容器及原生全选、剪贴板的整条正文接线。
│   │       │   │   ├── MessageTextSelection.kt · 只读消息完整行选择、选中文字拼接与来源分隔符恢复。
│   │       │   │   ├── ReadTailContent.kt · 正文实时与 Home 恢复的统一源供给、解析和放置回执。
│   │       │   │   ├── LiveTextSource.kt · 聊天前台来源与恢复策略到公共显现游标的适配。
│   │       │   │   ├── StreamContentMotion.kt · 共享列表的前台观察基线，正文和思考连续增量的尺寸过渡。
│   │       │   │   ├── StreamBlockEntry.kt · 前台新块合并交付，复用统一滚动控制器落位并登记可见写入。
│   │       │   │   ├── MessageBodyBubble.kt · 用户正文气泡，首帧以完整正文布局。
│   │       │   │   ├── DisplaySkin.kt · 异步显示换肤，思考全文按展开请求。正文换肤后预热解析产物，滚动窗口按显示键补热。
│   │       │   │   ├── DisplayRegexPartCache.kt · 逐 part 缓存显示脚本结果，按脚本 minDepth/maxDepth 边界折叠规范深度区间，可跳过折叠思考和不可换肤分片。
│   │       │   │   ├── DisplaySkinHandle.kt · 换肤上下文柄：ChatScreen 一次装配（remember(脚本表, 会话, 仓)）整树下发——脚本表 + 脚本指纹（一次算就整树复用）+ 会话键（null = 新聊天虚拟期只现算不落盘）+ 快照仓私有引用；recordSettled = 现算收尾记账入口（fresh → Entry，D4 降级产物剔除）；指纹是持久值 ⇒ 柄换新实例键照命中；displaySkinHandle 工厂装配
│   │       │   │   ├── DisplaySkinSnapshotStore.kt · 换肤快照磁盘仓（cacheDir/display_cache 每会话一 .skin.json，可再生缓存）：promote = 会话加载同程把条目提升进 L2（原文指纹 rawDigest 校验防新原文贴旧皮；kind/messageId 对不上即跳）⇒ 冷启动首帧即皮零正则；record = 主线程安全缓冲 + 2s 尾随去抖 flush（读-合-写 + temp/rename 原子写 + 写期间新到条目重排补轮）；条目帽 256/字节帽 4MB/文件帽 16（sweep 按 mtime，孤儿文件不再被读取触达由帽挤出）；坏文件当空（MineLog.w）；kotlinx.serialization DTO；**remove(sessionId) 会话删除联动清文件（2026-10-31）**
│   │       │   │   ├── DisplayRegexSlowListStore.kt · 慢脚本名单 SP 仓（display_regex_state/slow_scripts）：设备级持久——冷进程装配期同步载入 ⇒ 病态脚本零次执行（DisplayRegexTransformer.installSlowScriptStore 装配一次）
│   │       │   │   ├── MessageActions.kt · 底栏版本切换、复制、重试与语音，提供整条消息复制文本提取。
│   │       │   │   ├── MessageEditDialog.kt · 未提供全屏编辑路由时的消息编辑弹窗，使用公共多行编辑框。
│   │       │   │   ├── MessageDisplayConfig.kt · 消息展示配置。正文 HTML 白名单和 Mermaid 独立配置。
│   │       │   │   ├── MessageHeader.kt · 消息头部（头像 + 名 + 时间日期，assistant 二选一 / user 跟开关；头像统一 EntityIcon：assistant/user 用 entityAvatarStyle，模型 logo 用 SurfaceBright 圆底 + contentSize 内缩）；**模型头像/名称按本条 message.modelId 查 config.modelIndex**（2026-11-14 修「切模型把全部历史气泡统一改成当前模型」：旧写法恒读页面级 config.modelName）；图标匹配优先本条 wire 名，查不到才回落当前模型；⚠ AssistantHeaderAvatar 以 key(surging) 切瞬间重建整头像节点——item 缓存渲染下纯 clip 轮廓改不触发重绘，surging 完结那下终态轮廓不重建就永不上屏定格，重建首绘即须正确
│   │       │   │   ├── MessageStatsLine.kt · 消息统计行（2026-10-17 改版 → design/功能/统计栏改版/方案.md：两块各一枚图标 + 文字永不折行——[表盘] Nreq · tok/s 与 [知识库图标复用] Σtok · 缓存%，数据 = 本次生成累计；每块长按 280ms 浮窗〔块 1 模型/工具耗时·TTFT·TPS，块 2 缓存命中·未缓存输入·缓存读取·输出，松手即隐，Popup 独立窗层〕；落库不变量（2026-10-22 立约）：凡落库的生成回复 usage/stats 必写（provider 不回 = 真实 0 值）⇒ 两块无条件渲染、无隐藏分支；compactNumber/千分位 fullNumber/compactDuration 私有格式器（**MessageStatsLinePlaceholder 已删**：2026-11-11 拆占位令——统计行紧贴正文、统计没到不占位，首现长出）
│   │       │   │   ├── AssistantAvatar.kt · 生成中头像的六瓣轮廓裁剪，绘制阶段按三秒一圈旋转，内容保持正立。
│   │       │   │   ├── GeneratingIndicator.kt · 请求等待、节点和重试提示。尾项浮层显隐不占列表高度。
│   │       │   │   ├── RetryLabel.kt · **重试态文案拼装纯函数**（`retryLabel(attempt, maxAttempts, reason)` = 「正在重试 n/m · 原因」）；delayMs 有意不上屏（静置期间会立刻变成谎话）；颜色/排版归 GeneratingIndicator，本件零 Compose 依赖
│   │       │   │   ├── ListTouchFlag.kt · 触摸标志：任一指针在内容上按下 → touching=true，全部抬起 → false；纯被动观察（Initial pass、零消费、不与手势打架）；消费方 = MessageListBody 挂列表（扫残差现场闸）+ ReasoningContent 挂思考预览（内层尾钉按下即冻结）；修饰符销毁 finally 复位防粘死
│   │       │   │   ├── ListAnchor.kt · 内容阅读事件与初次展开事务的列表入口。
│   │       │   │   ├── ChatScrollProbe.kt · ProbeGate 控制的列表读位、触摸、跟随态和布局取证；内存缓冲后批量落日志。
│   │       │   │   ├── SavedScroll.kt · 读位：消息 id、项内偏移、内容块、展开态、视口条件及相邻消息；Bottom 表示真实末尾。
│   │       │   │   ├── BodyReadPosition.kt · 采集可见内容块位置和展开态。
│   │       │   │   ├── BodyPagingEdges.kt · 按消息登记正文续页的实际布局位置并查找手势方向上的续页。
│   │       │   │   ├── RestoredBodyPages.kt · 读位两侧正文行、按块重量切行（重块独占 1 行）与预热批次。
│   │       │   │   ├── HistoryBodyPages.kt · 为长正文与多工具大回合（可见块 ≥6）生成稳定惰性行，读位段落独立成行。
│   │       │   │   ├── SavedScrollStore.kt · 会话读位内存和最后会话落盘；停手去抖，退后台提交待写位置。
│   │       │   │   ├── JumpToBottomFab.kt · 脱离且可向后滚动时显示回底按钮，点击事件由列表交给统一滚动控制器。
│   │       │   │   ├── document/
│   │       │   │   │   └── DocumentIdentity.kt · 聊天逻辑 part 身份与空白过滤映射。
│   │       │   │   ├── parts/
│   │       │   │   │   ├── MessagePartBlocks.kt · 消息块分组和入场序号、工具回显图配对及卡序号映射。
│   │       │   │   │   ├── RevealBox.kt · 聊天展开事务到公共动画几何的适配。
│   │       │   │   │   ├── ManualExpansion.kt · 点击首展的异步就绪、几何记录与测量外一次判定。
│   │       │   │   │   ├── ImagePresentation.kt · 图片真实解码尺寸与成功、失败终态。
│   │       │   │   │   ├── HomeProcessRecovery.kt · Home 恢复过程段的异步内容与尺寸呈现回执。
│   │       │   │   │   ├── TextPart.kt · 正文块的 Markdown、LaTeX、HTML 与分页参数接线。
│   │       │   │   │   ├── NativeSearchSources.kt · 内置搜索来源和 Gemini 现场结果展示
│   │       │   │   │   ├── InlineSearchCitations.kt · OpenAI 引用的显示态行内投影
│   │       │   │   │   ├── BubbleParts.kt · 助手气泡按顺序渲染过程段、正文、附件和卡片。流式新块与间距在气泡内原位增长。
│   │       │   │   │   ├── McpAppProtocol.kt · MCP Apps（SEP-1865）纯 JVM JSON-RPC 2.0 宿主协议引擎与跨源沙箱 iframe 宿主薄壳生成。
│   │       │   │   │   ├── McpAppCard.kt · MCP Apps 聊天固定高度入口卡，点击打开全屏沙箱交互容器。
│   │       │   │   │   ├── McpAppDialog.kt · MCP Apps 全屏沙箱弹窗：按 `resources/read` 拉取 `ui://` HTML、按 `_meta.ui.csp` 放行 HTTPS 域并运行 JSON-RPC 2.0 双向桥。
│   │       │   │   │   ├── FlowProcessRow.kt · 回复内默认折叠的流程过程与子代理状态。
│   │       │   │   │   ├── VideoTaskCard.kt · 订阅视频工具回执，展示状态及本地播放。
│   │       │   │   │   ├── ComfyImageTaskCard.kt · 内容语法测试辅助。
│   │       │   │   │   ├── ProcessFoldRow.kt · 过程标题与按需展开的步骤列表，同次工具调用回填时保留节点和展开状态。
│   │       │   │   │   ├── ProcessFoldSteps.kt · 思考与工具二级折叠，按需读取思考全文，异步解析工具 diff。
│   │       │   │   │   ├── DeliverableBar.kt · 交付栏：气泡下方、正文与操作行之间的横向文件双行薄卡带，复用 `AttachmentFileCard`，点击 `FileProvider` `ACTION_VIEW` 打开，空集零占位，表面随消息气泡开关。
│   │       │   │   │   ├── A2uiPreparation.kt · 消息宿主保留增量信封游标及已解析协议对象。
│   │       │   │   │   ├── A2uiColumn.kt · 大纵列保持自然高度及组件状态，只摆放宿主可见子项。
│   │       │   │   │   ├── A2uiCardHost.kt · **A2UI 消息级渲染宿主（2026-11-12 M2 跨块编排根基）**：一条消息共享一个 processor（M2.1 修复：住 A2uiCardHostRegistry 进程级寄存表 messageId→host 访问序 LRU 32——出屏不销毁、回屏原样复用〔状态不回炉 + 首帧全高零弹跳〕；applicationContext 入宿主；collectOnce 闸已随 M2.7 退役——收集循环住宿主自己的进程级 scope（init 即启动，官方契约：collectMessages finally 会清空全部面，绝不能挂组合域）；LRU 逐出前 dispose() 释放）+ owner 归属账本（surfaceId→partIndex，各卡只画自己块建的面；**M2.5：值仍是当前绝对下标，各卡每次组合幂等重登记——下标漂移自愈**）+ fed/fedEnvelopes 投喂游标与快照 + rejected 降级账本（**M2.5：三者键 = A2ui 卡序号，不得用绝对 partIndex**——落库丢空白分片会让下标前移，旧账本对不上新下标 ⇒ 重复 createSurface 被拒 ⇒ 回 home/退出重进后卡消失）+ restartEpoch 段重启纪元；regenerate = 新版本行新 id = 新宿主自然重建；插话段重启 = 信封前缀对拍 → resetForRestart() 删旧面清账本全体重喂；拦截器 = A2uiActionInterceptor 官方点（点击 → A2uiActionBus）；basicCatalog 媒体三桩 + **tabs 换自研 `MioA2uiTabs`（M2.9 注入点本就存在）** + Functions(context)〔openUrl 已真开〕
│   │       │   │   │   ├── A2uiTabs.kt · **A2UI Tabs 渲染器（2026-11-14 M2.9，唯一自研 catalog 组件，`[Mio patch]`）**：替换官方 `MaterialA2uiBasicCatalogV1Tabs`——**病根**（官方 alpha02 反汇编实证）= 官方走**固定** `PrimaryTabRow` 把卡片宽**等分给每个 tab**，叠标题 `maxLines=1 + softWrap=false + Ellipsis` ⇒ 窄卡每格 ~45dp、5 个标题全砍成「…」（卡宽本身没写死，= 气泡可用宽）；**修 = 只换容器** `PrimaryScrollableTabRow`（每 tab 自然宽 + 超宽**横向拖动**，`edgePadding=0` 与正文左缘对齐），标题仍单行但不再被等分挤扁，**面板内容照旧往下无限延伸（纵向零改动）**；选中态 rememberSaveable + `a2uiTabIndex(raw,size)` 越界钳制（换面 tabs 变短不钳 = IndexOutOfBounds）+ AnimatedContent 三态转场（220ms 淡入淡出）+ 自绘 Loading/Error 占位（官方 `MaterialA2uiDefaults`/`a2uiAccessibility` 是 Kotlin `internal`，跨模块不可用）；**`TypedContent` 是扩展接收者签名**（`override fun A2uiComponentScope.TypedContent(...)`，按 javap 普通参数抄必报 overrides nothing）；**淘汰条件 = 官方改可滚动即整删 + 撤 basicCatalog 那一行**
│   │       │   │   │   ├── A2uiTextField.kt · **A2UI TextField 渲染器（`[Mio patch]`）**：替换官方 `MaterialA2uiBasicCatalogV1TextField`，卡内输入框派发公共 `EditorTextField`（单行/多行同一件、与全 App 同圆角同配色）；语义照官方：`variant` LongText→12 行封顶内滚 / Number→数字键盘 / Obscured→密码遮蔽，`checks` 与 `validationRegexp` → `isError`+`supportingText`（空串不跳 regexp）；`a2uiKeyboardType`/`a2uiFieldError` 为纯函数（JVM 8 例）；淘汰条件 = 官方开放 TextField 样式注入即整删 + 撤 basicCatalog 那一行
│   │       │   │   │   ├── A2uiCard.kt · 渐进投喂 A2UI 信封，按卡片归属渲染；不完整或解析失败的块显示原文与错误状态
│   │       │   │   │   ├── A2uiEnvelopeMapper.kt · 信封（规范 JSON 串）→ 协议消息对象：渲染前最后一跳（androidx 的 A2uiJsonMessageParser 需自供 A2uiJsonReader 实现〔alpha02 无默认件〕，愈合器产物已是规范 JSON——kotlinx 解析直映更薄）；解析失败 = 该信封被拒（卡片降级）；{"path"} 绑定原样保留为 Map；**纵向 List → Column 映射改写（M2.3 崩溃终刀：官方 List(vertical)=LazyColumn 源码实证，children/align 同构、direction 剥除——零限高零崩全量平铺；横向不动）+ healChoicePicker 字面愈合（M2.4：纯字符串 options 升 {label,value}、单字符串 value 包数组——path 绑定不猜）**
│   │       │   │   │   ├── ThinkingStepRow.kt · 时间线步骤行，显示图标、标题、补充信息与可折叠详情。
│   │       │   │   │   ├── ReasoningContent.kt · 思考正文（2026-11-04 二十一拍自 ReasoningStep.kt 拆出守 300 硬门）：预览态底部渐变淡出 + 限高 100dp + 可滚动；预览内容挂 trackListTouch 供尾钉「按下即冻结」电平；展开态不钳、animateContentSize 在 Surface 内侧
│   │       │   │   │   ├── ReasoningText.kt · 思考纯文本流式排版，按实际折行冻结长段，复用稳定段的测量与绘制层。
│   │       │   │   │   ├── ToolResultSections.kt · 工具分区、公共代码内容和实际展开就绪接线。
│   │       │   │   │   ├── ToolDiff.kt · 工具差异解析、完整计数与有界共享准备。
│   │       │   │   │   ├── ToolDiffBlock.kt · 工具 diff 渲染件（同方案）：ToolDiffBlock 红绿行块——全宽背景 + 行首 +/- 符号 + 等宽 12sp/16sp + 横向滚动〔单遍 DiffLinesLayout + drawBehind 铺底，无 IntrinsicSize.Max 二遍测量〕，容器复用 codeBlock 风格槽同质感同圆角，长按复制〔「已复制」绿条通道对齐代码块〕，截断尾注 + 覆盖写标注（Kind 派生）；DiffLineRow 行件自管色（按行种类读红绿档，调用点零颜色知识）；ToolDiffBadge 行尾徽章（labelSmall 染色、零值省略、不撑行高）；配色 = ExtendColors 红绿档 slot1 底 + slot8 字〔明暗同索引对称，零新增色板〕）
│   │       │   │   │   ├── ReplyImageAttachment.kt · 自动配图末尾显示与增长动画。
│   │       │   │   │   ├── CloudImageAttachment.kt · 旧云图缩略图（用户图走统一缩略图规则与居中裁剪）、重试及共享预览。
│   │       │   │   │   ├── AttachmentContent.kt · 图片、双行薄卡文件附件及点击预览；已发用户图走统一缩略图规则与居中裁剪。
│   │       │   │   │   ├── SummaryBlock.kt · 压缩摘要卡（方案 → design/功能/上下文压缩/方案.md）：只读卡片——Settings_ContextCompress 图标 +「上下文摘要」+ ≈N token（estimateTokens 现算）+ 右箭头展开收起（rememberSaveable；二十一拍展开 = rememberReadingToken(active = expanded && userToggled)，流式期不被下一 chunk 拽走；userToggled 防进程重启后把恢复的展开态误当读位），hint 恒显，展开后 TextPart 渲染摘要正文（三开关与气泡同源；外观走表面风格槽 summary）；⚠ 永不接删除等写操作（parent_id CASCADE 连带删整段下游 = 唯一丢用户数据处，见 MessageActions 特判）
│   │       │   │   │   ├── ChatPartsDimens.kt · 内容块共享尺寸
│   │       │   │   │   ├── richtext/
│   │       │   │   │   │   ├── MarkdownText.kt · 聊天正文宿主，连接公共显示稿、历史分页与实际布局回执。
│   │       │   │   │   │   ├── StreamingMarkdownArtifact.kt · 聊天内容身份及在屏终稿源登记，准备与提交归公共会话。
│   │       │   │   │   │   ├── RestoredMarkdownSection.kt · 渲染指定范围的 Markdown 块，保持句段间距。
│   │       │   │   │   │   ├── BodyLoadMoreRow.kt · 正文点击续页入口，工具长输出支持自动续载。
│   │       │   │   │   │   ├── MarkdownCodeBlocks.kt · Markdown 围栏源码与富内容路由；HTML 与开启开关的 Mermaid 统一以代码卡呈现，仅右上角悬浮放大进全屏 WebView。
│   │       │   │   │   │   ├── ImagePreviewDialog.kt · 聊天读位管理与共用全屏图片预览接线。
│   │       │   │   │   │   ├── FinalMarkdownCache.kt · 完成态正文后台加载、解析与落仓，窗口持有已接入产物。
│   │       │   │   │   │   ├── CachedPreparedMarkdown.kt · 通过已换肤和已解析的内存产物恢复当前消息正文。
│   │       │   │   │   │   ├── MarkdownSelectionDocument.kt · 从完整显示 Markdown 生成系统全选的剪贴板文本。
│   │       │   │   │   │   ├── MarkdownPreheat.kt · 视口窗口顺序及开场白后台解析。
│   │       │   │   │   │   ├── richcontent/
│   │       │   │   │   │   │   ├── RichContentModels.kt · 块身份、Mermaid SVG 快照、HTML 原文及 SVG 全屏请求的数据契约。
│   │       │   │   │   │   │   ├── RichContentMemoryGate.kt · **内存压力公共门**（T13：app 壳 onTrimMemory 转发进来；宿主 init 自注册——不对 Koin 解析〔解析即建实例反破惰性〕；未装配 = 无可释放 = 零动作；阶梯本体在宿主 onTrimMemory）
│   │       │   │   │   │   │   ├── RichContentRoute.kt · HTML 和 htm 使用源码块。Mermaid 按设置进入 SVG 快照管线。
│   │       │   │   │   │   │   ├── RichContentLocals.kt · 消息块身份、Mermaid 协调器及全屏请求的组合局部。
│   │       │   │   │   │   │   ├── RichContentBlockCard.kt · Mermaid 快照列表卡。等待、成功及失败源码降级。
│   │       │   │   │   │   │   ├── RichSnapshotFace.kt · Mermaid SVG 显示面，支持复制源码和全屏查看。
│   │       │   │   │   │   │   ├── RichSnapshotFaces.kt · 以 Coil SVG 解码显示 Mermaid 快照。
│   │       │   │   │   │   │   ├── RichContentCoordinator.kt · Mermaid 快照串行队列、去抖、代次检查及磁盘恢复。
│   │       │   │   │   │   │   ├── RichContentPreheat.kt · 沿普通正文就绪窗口恢复 Mermaid SVG 快照和宽高比。
│   │       │   │   │   │   │   ├── RichShellProtocol.kt · A 壳数据通道协议编解码（kotlinx.serialization 纯 JVM）：请求与三态回执
│   │       │   │   │   │   │   ├── MermaidThemeVariables.kt · ColorScheme → mermaid themeVariables 映射
│   │       │   │   │   │   │   ├── MermaidShellEngine.kt · 通过离线 WebView 壳加载 Mermaid 并返回 SVG。
│   │       │   │   │   │   │   ├── RichAspectIndex.kt · 快照宽高比内存索引（language|sourceHash → 宽/高，无锁读）
│   │       │   │   │   │   │   ├── RichContentSnapshotStore.kt · Mermaid SVG、尺寸和索引缓存。已有缓存文件沿用磁盘预算清扫。
│   │       │   │   │   │   │   ├── CachedRichRenderEngine.kt · SVG 快照缓存装饰，命中即返回，未命中委托引擎。
│   │       │   │   │   │   │   ├── RichContentHost.kt · 共享 WebView、Mermaid 快照和按需全屏查看的会话宿主（复用 core:websandbox 桥/视口/释放）。
│   │       │   │   │   │   │   ├── RichActivationSession.kt · 全屏窗口装载时序、视觉就绪、刷新、错误重试和关闭结算。
│   │       │   │   │   │   │   ├── RichContentWebViewClient.kt · 基于 `SandboxWebViewClient` 的双虚拟域与本地 CDN 资产拦截适配。
│   │       │   │   │   │   │   ├── RichContentWebViewFactory.kt · 委托 `createSandboxWebView` 的实例包装与外部浏览器临时导出。
│   │       │   │   │   │   │   ├── RichContentWebViewWiring.kt · 共享 WebView 装配、资产域及全屏 HTML 供源。
│   │       │   │   │   │   │   ├── RichContentAssetMap.kt · Mermaid 壳域、HTML 虚拟域及本地 CDN 资产映射。
│   │       │   │   │   │   │   └── RichContentActivationLayer.kt · 全屏 WebView 对话框，支持 HTML 原文和 Mermaid SVG。
│   │       │   │   │   │   └── ChatContentEnvironment.kt · 资源显示、展开保存与阅读意图的聊天适配。
│   │       │   │   │   ├── BodyStreamingLocal.kt · 统一消息呈现相位 `MessagePhase`（Pending/Streaming/HandingOff/Settled）与 `LocalMessagePhase`、`LocalFinishingReplies`、`LocalFullReplyBody`。
│   │       │   │   │   └── DeliverableCard.kt · 内容语法测试辅助。
│   │       │   │   ├── ChatContentIdentity.kt · 聊天逻辑 part 到稳定内容键的映射与提供。
│   │       │   │   └── MessageTextEditorSource.kt · 内容语法测试辅助。
│   │       │   ├── notify/          · 生成通知（完成通知 + 流式进行中的进度条）
│   │       │   │   ├── ChatGenerationNotifier.kt · 生成通知器（进程级单例）：双通道幂等：进度（固定 id 单条，仅生成中且非前台发）/ 完成（id 随 sid 变）；完成抑制 = 前台 && 在屏 && 会话选中（5s 宽限）；notifyFailure 失败通知（代替 Snackbar）；contentIntent 经 mio://chat/<sid> 深链（⚠ 不点名 MainActivity——feature→app 红线）；发送闸门 = notificationsEnabled；全成员主线程约定 + **cancelForSession（删会话撤残留完成/失败通知，2026-10-31）**
│   │       │   │   ├── AppForegroundTracker.kt · 进程前后台真值（internal，自带 ActivityLifecycleCallbacks、不引 lifecycle-process）：startedCount 计数（0→1 前台 / 1→0 后台）+ ⚠ 初始值以 ActivityManager.getMyMemoryState(IMPORTANCE_VISIBLE) 播种——本类懒单例可能在 onStart 后才创建，不播种会漏掉该次 start、真前台误发进度条
│   │       │   │   └── ChatNotificationWiring.kt · 聊天页 ↔ 通知唯一接线点（internal @Composable rememberChatNotificationGate(notifier)，ChatScreen 只加 2 行）：① DisposableEffect 维护 uiAttached（进入组合 = 在屏，完成抑制判据之一）② RequestPermission 申请 POST_NOTIFICATIONS，时机 = 首次点发送（API 33+ 且未授权才弹，不记「已问过」——两拒后系统静默自动拒）
│   │       │   ├── viewstate/       · 聊天页视图状态持久化口
│   │       │   │   └── ChatViewStateStore.kt · 视图状态持久化口（Koin 单例，宿主与抽屉 VM 共用）：chat_view_state SP = 权威源（非镜像）；两组键两种时机——抽屉 drawer_index/offset（开即写，去抖）/ 列表 last_session_id + last_scroll_anchor（锚消息 id）+ last_scroll_offset（只记最后所在会话，⚠ 三键单次 edit 提交；旧 index 格式键只清不写、读侧锚键缺失 = 无记忆一次性作废）；读全同步（调用点在首帧组合前）；写用 apply()（热路径不阻塞）
│   │       │   ├── LruMap.kt · 有界 LRU map（internal）：LinkedHashMap(accessOrder=true) + removeEldestEntry（形态与 core:model 的 SynchronizedLruCache 同源，差别 = 本类刻意不加锁；不用 android.util.LruCache——纯 JVM 单测可跑，后者在 local test 是空壳 stub）；⚠ 仅主线程访问（无锁：加锁反而掩盖契约违反）；accessOrder=true ⇒ get 也算访问
│   │       │   ├── voice/           · 语音面（输入：长按胶囊录音 → 松手识别 → 回填草稿；朗读：每条助手消息「听」→ TTS → 分段播放）
│   │       │   │   ├── TtsPlaybackController.kt · 聊天气泡读取共用朗读控制器的 CompositionLocal。
│   │       │   │   └── VoiceInputWiring.kt · UI 接线（`rememberVoiceInputWiring`）：RECORD_AUDIO 运行时申请 + 错误文案转全局 Snackbar；**授权成功不自动开录**，只提示「请再长按一次」（弹框期间手指大概率已抬，自动开录会录到「放下手机」片段且**松手事件已错过 ⇒ 录音永不停止**）；返 `VoiceInputWiring(state, amplitude, onLongPressStart, onLongPressEnd)` 喂 ComposerBindings（state/amplitude = 胶囊波形的驱动流）
│   │       │   ├── navigation/ChatRoute.kt · 聊天、子代理会话、待发附件图片预览和轨迹步骤详情的 Navigation 3 路由。
│   │       │   ├── history/HistoryFormat.kt · 轨迹与统计共用的时长/Token/速度/状态格式化与事件摘要辅助。
│   │       │   ├── history/SessionHistoryPane.kt · 正向会话轨迹列表、历史分页、统计骨架占位及轨迹详情跳转入口。
│   │       │   ├── history/TraceRow.kt · 单行轨迹的角色标签、节点摘要与时间戳（指标细节收敛进详情子页）。
│   │       │   ├── history/TraceDetailScreen.kt · 轨迹步骤详情一等子页（有请求快照走两页签概览/请求快照，无快照走单页，支持复制与首帧快照兜底）。
│   │       │   ├── history/TraceDetailSections.kt · 轨迹详情三格指标条、单卡紧凑明细、参数/结果/快照 JSON 语法高亮代码块与可折叠原始事件 JSON 卡。
│   │       │   ├── history/SessionStatistics.kt · 会话统计面板（对齐 Home 统计视觉：Token 渐变主卡、三格核心性能条、耗时分布与明细大卡，无历次运行气泡套娃）。
│   │       │   ├── navigation/SessionDirectorySlot.kt · 由应用装配的会话目录编辑插槽。
│   │       │   ├── navigation/SessionConfigRoute.kt · 会话配置、步骤详情与工具页的来源身份和序列化路由。
│   │       │   ├── ChatSessionNavigator.kt · 通知点击深链的消费端（public，Koin 单例）：open(sessionId) = 会话不存在则静默忽略（返回 false），否则 selectSessionInAssistant(assistantId, sessionId) 原子写（归属与选中同次落盘）；SCHEME/HOST 常量 + sessionUri(sid) 工厂与通知端 contentIntent、app 壳 intent-filter 三处共用同一字面量；属业务规则 ⇒ 放 feature 不放 app
│   │       │   └── di/ChatModule.kt · Koin 聊天 ViewModel、展示适配器、通知与渲染缓存。
│   │       ├── assets/richcontent/ · 富内容 ③ 壳资产（WebViewAssetLoader 加载，D9）：壳域 appassets 自写页与离线包 + **`vendor/` 本地资产**（治「拦网后卡片依赖链断裂、内容全空」；溯源登记 feature/chat/NOTICE.md，Google Fonts 刻意不本地化）
│   │       │   ├── mermaid.min.js · Mermaid 11.17.2 离线包（3,572,661 B，全局 `mermaid` 入口；升级同步 `RichContentHost.MERMAID_RENDERER_VERSION`）
│   │       │   ├── mermaid-shell.html · A 壳可信页（app 自写）：图源只走 postMessage 数据通道（废 escapeHtml 拼接）/ securityLevel strict（坑点 #13）/ 尺寸读 SVG 自身 width·height 属性（内在尺寸，与 WebView 布局解耦——后台渲染无布局）兜底 viewBox 兜底 rect / useMaxWidth:false / 加载即报 shell-ready
│   │       │   └── vendor/          · 本地资产（随包预置，共 584KB；经 RichContentAssetMap 由已知 CDN URL 映射供米 ⇒ 断网可用、源码零重写；VENDOR_VERSION 进缓存键，换资产必换代）
│   │       │       ├── tailwind-3.4.16.js · Tailwind Play CDN 钉死版（451,131 B；运行时 JIT，就绪判据见 TailwindReadyGate——readyState/双帧/像素稳定都不能证明编译完成）
│   │       │       ├── js-yaml-4.3.2.min.js · js-yaml 4.3.2（43,644 B，映射 4.x 钉死与浮动 CDN URL，不跨大版本冒充 3.x）
│   │       │       ├── css/font-awesome-4.7.0.min.css · Font Awesome 4.7.0 样式（31,000 B；图标 786 个，字体族依赖下方 woff2）
│   │       │       └── fonts/fontawesome-webfont.woff2 · Font Awesome 字体（77,160 B；⚠ MIME 自决见 RichContentAssetMap.mimeOfAsset——WebViewAssetLoader 按扩展名猜的表有 woff 无 woff2，兜底 text/plain 会被 Chromium 拒收 ⇒ 图标全变叉框）
│   │       ├── res/drawable/ic_chat_notification.xml · 通知小图标（单色白 24×24 矢量——setSmallIcon 只认单色剪影，彩色/alpha 渐变会被系统涂成白块）；⚠ 放 feature 不放 app：drawable 在 app 则引用 com.mine.mio.R，feature→app 属红线（ops.md §1.1，例外理由见文件头注释）
│   │       ├── res/values/strings.xml · 聊天、输入与附件、工具过程、事件卡、通知、会话配置、历史和消息操作文案，含子代理报告的同轮与另开轮标题。
│   │   ├── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│   │   │   └── java/com/mine/mio/feature/chat/
│   │   │       ├── FlowExecutionProjectionTest.kt · 流程归档和终局的聊天投影。
│   │   │       ├── ChatAnimationCompositionTest.kt · 用 Compose 帧时钟检查聊天动画通道与重组，逐帧核对头像角度并采样比较轮廓和字形。
│   │   │       ├── SessionConfigRouteTest.kt · 子会话配置路由序列化。
│   │   │       ├── ChatSendLifecycleTest.kt · 发送被拒的原会话草稿恢复，以及重生成的重复提交、失败与取消回归。
│   │   │       ├── ChatSteerControllerTest.kt · 待发接纳期间的重复点击、草稿编辑和会话切换回归。
│   │   │       ├── ChatUiStateProjectionTest.kt · 切换会话时的在飞回复、生成指示与新会话收养回归。
│   │   │       ├── FinalPartsTest.kt          · 收尾归一单测（6 例）：全空·纯空白返回空列表（不再落「（空回复）」兜底）/ 正常正文原样保留 / 思考段未结束补结束时间 / 工具执行中态去除 / **markInterruptedTools 执行中行写标记且已完成行不动（B1，2026-11-14）** / **标记后接 finalParts 不再产出空结果工具行（B1）**
│   │   │       ├── ToolSelectionTest.kt · 生成配置解析单测（#67 终版 7 例）：本地组勾选解析四态（快照优先 / scope 优先 / 回退助手 / 空快照显式全关）+ 模型解析三态
│   │   │       ├── AdjacentSessionPagesTest.kt · 验证方向优先、每侧复用同一个请求和切会话取消。
│   │   │       ├── ChatModelThinkingOpsTest.kt · 模型思考档位写口单测（5 例）：未配置点默认档归一 null / 未配置点高档写出协议默认高档 / 自定义模板只改选中位 / 自定义模板选回默认档不归一 / 越界钳到最后一档
│   │   │       ├── AppendToolImagesTest.kt   · 工具回媒体追加单测（2 例，2026-10-18 图片生成 D6）：带图按序追加 Image part 落工具行后 / 空列表零变化（普通工具结果现行为不动）
│   │   │       ├── LruMapTest.kt              · LRU 单测（4 例）：满容淘汰最久未用 / get 触碰刷新热度免于淘汰 / 重写已有键不增容量并刷新热度 / 容量 1 只留最近写入
│   │   │       ├── StreamFrameCoalescerTest.kt · 上屏合并窗口与收尾 `flushNow` 单测。
│   │   │       ├── Stage1And2LifecycleTest.kt · `MessagePhase` 四态解析与硬退出、`ChatTimelineWriter` 尾帧刷新/多段清旧/墓碑防复活、`KernelEventProjection` 异常隔离及 `HistoryBodyRows` `wasLive` 保护单测。
│   │   │       ├── message/SavedScrollRegistryTest.kt · 滚动位置寄存策略单测（8 例，纯 JVM 前提 = 磁盘口 lambda 注入）：构造期读上回位置入内存表 / 仅当前会话落盘且内存表全量 / 连写去抖只落最后一份 / 切走即取消在飞写 / 新聊空位不落盘但内存表留存 / 等价重写不重开去抖窗口 / 锚 id 解析时间线下标 / 哨兵与失效锚解析为 null；⚠ 去抖走真实时钟（注入 30ms、等待 5× 裕量）——策略类不值当引 coroutines-test，断言只判写没写
│   │   │       ├── message/RetryLabelTest.kt · 重试态文案单测（2 例，2026-11-12）：次数与原因都在场（「正在重试 2/3 · 429 请求过频」）/ 首次重试同样显次数——用户投诉「转圈看不到在重试」的可见性契约
│   │   │       ├── message/MessageModelIndexTest.kt · 消息头按条取模型单测 5 例（2026-11-14，用户报「切模型把历史气泡全改成当前模型」）：按自身 modelId 取到当时模型 / 未命中与空 id 返回 null 交调用方回落 / 切模型不改写历史身份（m1 恒 Kimi、m2 恒 Grok）/ **在飞气泡带本轮模型身份**（含基底已含 replyId 的原位替换路径）/ 无模型的在飞气泡不伪造身份
│   │   │       ├── message/MessageInteractionStateTest.kt · 验证渲染项选区互斥与过期所有者回收。
│   │   │       ├── message/ChatContentIdentityTest.kt · 空白过滤后的稳定正文/工具身份与消息隔离回归。
│   │   │       ├── message/MessageSelectionBoundaryTest.kt · JVM 验证原位起选、恢复读位的跨项选区、消息隔离及原生全选复制。
│   │   │       ├── message/MessageTextSelectionTest.kt · 验证选中复制、软换行和 CRLF 分隔符。
│   │   │       ├── message/BackgroundBubbleResumeTest.kt · 后台累积、持续收集、完成富正文交接、实际末行布局及历史读位回归。
│   │   │       ├── message/StreamBlockEntryLayoutTest.kt · 验证等待退出、正文首包、追加与完成交接的单调交付、拆帧防暴涨与底边贴合。
│   │   │       ├── message/StreamBlockEntrySamples.kt · 正文逐帧布局与绘制采样数据。
│   │   │       ├── message/LiveTextSourceLayoutTest.kt · 正文完成、恢复、空白和连续追加的Compose布局回归。
│   │   │       ├── message/FollowStateTest.kt · 验证增长不脱跟、用户滑离与展开滞回、显式回底和 Home 保护。
│   │   │       ├── message/FastGrowthFollowLayoutTest.kt · 持锁确认真实大幅增长与末项离屏，再验证跟随保持、放锁追底及用户上滑脱离。
│   │   │       ├── message/ProcessToBodyFollowLayoutTest.kt · 真实展开 31 个工具后转普通/富正文，验证实际末行布局、持续跟随、手势读位及完成后的重排。
│   │   │       ├── message/TextLayoutEvidence.kt · 测试用文字布局取证：已摆放节点、字符矩形与裁剪视口，不判定像素呈现。
│   │   │       ├── message/TextLayoutEvidenceTest.kt · 屏外后缀、无文字布局语义的反例及实际滚入后缀的正向校验。
│   │   │       ├── message/MarkdownContinuityLayoutTest.kt · Markdown 碎包、HTML/公式、缓存与终态交接的已读前缀和邻居连续性回归。
│   │   │       ├── message/HomeAndPageFollowLayoutTest.kt · 验证批量接页暂缓、真实历史、发送等待尾页及 Home 大小增量保护。
│   │   │       ├── message/JumpToBottomDuringFlingLayoutTest.kt · 验证惯性 fling 中途点击回底立即抢占刹停并同帧回底，以及 `hasNewer=true` 时先刹停再等尾页就绪贴底。
│   │   │       ├── message/MessageScrollInputLayoutTest.kt · 验证内层滚动不冒充外层意图、触摸与持锁让位重试及旧阅读令牌不覆盖回底。
│   │   │       ├── message/parts/HomeProcessRecoveryTest.kt · 恢复目标冻结、同尺寸就绪唤醒及旧格式化正文不得提前交付。
│   │   │       ├── message/NestedScrollInputLayoutTest.kt · 并发子滚动的逐包归因、真实拖动惯性与程序溢出保位。
│   │   │       ├── message/parts/ImageExpansionReadinessTest.kt · 手动与普通入口自然图片比例一致及解码、失败就绪。
│   │   │       ├── message/parts/ExpansionReadyLayoutTest.kt · 真实异步首展、跟随带判断与新阅读、回底覆盖旧事务。
│   │   │       ├── message/parts/ToolCodeContentCompositionTest.kt · 工具内容公共入口的保稿、换工具隔离与单一长结果预览。
│   │   │       ├── message/parts/ExpansionReadinessLifecycleTest.kt · 嵌套首展就绪登记、同尺寸完成与取消生命周期。
│   │   │       ├── message/ScrollInputAdapterLayoutTest.kt · 拖动、惯性、滚轮、翻页键与无障碍的实际消费回归。
│   │   │       ├── message/ProgrammaticReadScrollLayoutTest.kt · 原生和嵌套 BringIntoView 不覆盖新的回底意图。
│   │   │       ├── message/PageInputSourceLayoutTest.kt · 真实嵌套输入触边接页与程序可见性滚动不接页。
│   │   │       ├── message/MessageListSessionLayoutTest.kt · 生产 MessageList 跨会话控制器和读位生命周期隔离。
│   │   │       ├── message/LiveTextFirstFrameLayoutTest.kt · 密集短行、代码、表格与公式的真实首帧几何回归。
│   │   │       ├── message/HomeTextRecoveryTest.kt · 源检查点、实际布局、解析和尺寸完成的交付协议单测。
│   │   │       ├── message/HomeProcessRecoveryLayoutTest.kt · 展开思考和工具的 Home 迟到恢复、冷准备、重复往返与实际读位保护。
│   │   │       ├── component/HomeReturnLiveSourceLayoutTest.kt · Home 返回后的新实时大段正文继续跟随。
│   │   │       ├── HomeReturnSourceSnapshotTest.kt · 宿主恢复源包含合并器未发布正文与终态的回归。
│   │   │       ├── message/FocusReadingLayoutTest.kt · 验证短长输入框聚焦及持焦缩窗的真实 BringIntoView 位移保持读位。
│   │   │       ├── message/StreamFollowSettlingLayoutTest.kt · 验证跨 600ms 弹簧、迟到布局与字流完成持续跟随，以及手动展开和手势读位。
│   │   │       ├── message/ThinkingExpandScrollLayoutTest.kt · 逐帧验证带内展开停稳后最多补滚一次、大展开保住点击读位及键盘贴底。
│   │   │       ├── message/ReadWindowTest.kt · 验证首屏位置、多 part 读位拆行、批次接入与手势名额。
│   │   │       ├── message/WeightedBodyRowRangesTest.kt · 验证正文按块重量切行（表格/折叠/嵌套容器独占行，轻段继续合并）。
│   │   │       ├── component/HomeChatWindowTest.kt · 验证回程记录的会话归属、版本失效和读位覆盖范围。
│   │   │       ├── component/HomeReturnLayoutTest.kt · 交叉验证 Home 停留时长、任务状态与读位，逐帧检查已放置正文。
│   │   │       ├── component/HomeDepartureScrollStabilityLayoutTest.kt · 验证从 Home 返回后继续滚至底部，再次双击进 Home 离场期间背景列表不因 `restoreCold` 翻转而换根瞬移。
│   │   │       ├── component/PreparedChatContentTest.kt · 验证已显示的实时长回复原位交接，以及 DisplaySkinHandle/MarkdownDisplayInputs 渲染键等价。
│   │   │       ├── history/TraceListLayoutTest.kt · Robolectric 验证轨迹列表单行/少行顶起不可滚与聚焦首行落位。
│   │   │       ├── history/TraceDetailAndStatsLayoutTest.kt · Robolectric 验证轨迹详情子页双页签/单页 JSON 高亮渲染及统计页核心指标卡与无跳转展开。
│   │   │       ├── component/SentImageColdStartLayoutTest.kt · 重建图库与聊天窗口，逐帧核对已发图片首帧布局。
│   │   │       ├── message/DisplayRegexPartCacheTest.kt · 换肤逐 part 缓存单测 11 例：对拍等价（缓存路 ≡ transformParts 现算路，角色 × 深度 × part 类型 × 脚本形态 × 求值器在环——防静默旧皮）/ 命中证明（同输入二调同结果实例，现算必是新 copy）/ 流式前缀恒等尾现算 / 滚回冷重组结构相等命中 / 键失效（脚本指纹 · 宏指纹值 · 角色 · 深度窗口 · part 类型防撞键）/ 宏定格语义（同值新实例命中、改值重算）/ 空表短路原列表 / 无变化恒等条目 / LRU 逐出值等实例新
│   │   │       ├── message/DisplaySkinTest.kt · 异步换肤入口纯函数单测 8 例：空表变换同实例零 fresh / 冷缓存全未命中且保原实例（原文先上屏）/ 热缓存零未命中给皮肤实例 / 流式仅尾 part 未命中而前缀皮肤 / 续接判据（前缀同实例 + 尾纯追加 → 沿用 / 版本切换与内容改写 → 回落原文 / 长度或类型变化 → 不沿用）；调度与去抖不在此测（真机验收 + 编译门覆盖）
│   │   │       ├── message/DisplaySkinSnapshotStoreTest.kt · 快照磁盘仓单测 9 例：roundtrip（record → flush → 新仓 → promote → L2 命中）/ 全链路经柄记账（fresh → Entry → 落盘 → 提升）/ 原文指纹失配跳过（防新原文贴旧皮）/ 类型翻转与未知消息跳过 / 坏文件当空不炸 / 会话文件隔离 / 条目帽 256 挤最老 / 文件帽 sweep 保 16 新 / 去抖自动落盘
│   │   │       ├── message/DisplaySkinFlipProbe.kt · 换肤续接判据探针（2026-10-09 #33「一大块直接往下闪」，含断言 + 真素材）：复刻 rememberDisplaySkinnedParts 的五步帧序列，实证「判据若比『皮肤 vs 原文』，则皮肤改写内容体量时（真素材 183 → 8272 字）每个 delta 都回落原文 ⇒ 250ms 后贴回 = 整块爆缩」⇒ 定案**两端都必须是原文**（`DisplaySkin.sameSkinnedShape`）
│   │   │       ├── message/EventTriggerCardTest.kt · 事件卡标题映射测试，覆盖各消息来源，以及子代理报告同轮、独立开轮和无归属标记三种标题。
│   │   │       ├── message/parts/ToolImagePairTest.kt · 工具回媒体配对单测（10 例，2026-10-18 r2「图收进工具行」）：分组层——运行中到达的图收进折叠盒不再独立成块 / 工具后连多图全收 / 用户消息图照旧独立成块〔存量行为不许动〕/ 裸图独立成块 / 图后正文各归其位；配对层——图配给紧随其前的工具 / 两工具各吞并自己的连续图 / 图不占折叠窗口步数 / 无主图兜底独立渲染不静默吞 / 无图工具零变化
│   │   │       ├── message/parts/InlineSearchCitationsTest.kt · 内置引用定位与歧义回退测试
│   │   │       ├── message/parts/A2uiOrdinalTest.kt · A2UI 卡序号契约单测（4 例，M2.5）：卡序号按 A2ui 分片出现次序编号 / **空白正文被落库丢弃后卡序号不变（病根回归：绝对下标 1→0 漂移而序号恒 0）** / 多卡消息丢空白分片后各卡序号一一对应 / 无卡消息返回空表
│   │   │       ├── message/parts/McpAppProtocolTest.kt · MCP Apps 宿主 JSON-RPC 2.0 握手、通知推送、`tools/call`、`ui/open-link` 与跨源沙箱 iframe 壳单测。
│   │   │       ├── message/parts/A2uiTabIndexTest.kt · Tabs 选中下标钳制契约单测（4 例，M2.9）：合法下标原样 / **卡片换面后 tabs 变短 → 钳回末位（崩溃回归：不钳 = `tabs[index]` IndexOutOfBounds 画卡即崩）** / 负下标钳 0 / 空表返 0 不抛
│   │   │       ├── message/parts/A2uiTextFieldTest.kt · A2UI TextField 渲染器纯函数契约单测（8 例）：variant→键盘类型（Number/Obscured/ShortText/LongText）+ `checks` 首条失败优先于 regexp + 空串不判 regexp + 合法值两道全过
│   │   │       ├── message/parts/A2uiPreparationTest.kt · 闭合信封只映射一次，已解析消息跨追加复用。
│   │   │       ├── message/parts/ToolDiffTest.kt · 工具 diff 解析单测（10 例，2026-10-19 → design/功能/工具diff预览/方案.md）：edit 多行红前绿后 / 空 new_text 纯删除（徽章零值省略）/ write 全绿带覆盖标注 / delete 单行红 / move 红一行绿一行 / 超 50 行截断但徽章计数取截断前真值 / 单行超 500 字加省略号 / CRLF 归一 / 坏 JSON 与空参回退 null / 白名单外与缺参与非字符串原语回退 null
│   │   │       ├── message/parts/ManualExpansionTest.kt · 验证手动展开一次测量、取消、恢复展开与实际高度交接。
│   │   │       ├── message/parts/RestoredReadingEntryLayoutTest.kt · 验证流程与 A2UI 源码展开恢复不重发阅读，保留新的显式回底意图。
│   │   │       ├── composer/ContextRingSweepTest.kt · 上下文环角度单测 4 例（2026-10-22）：输入/输出按窗口百分比换算 / 合计超 100% 只夹角度（先保输入、输出吃剩余）/ 输入满格输出 0 / 窗口 0 与负 token 归零
│   │   │       ├── composer/ComposerPillWaveformTest.kt · 验证响度采样顺序、幅度范围、历史快照与静音回落。
│   │   │       ├── composer/ComposerSelectionRegressionTest.kt · 附件取消/重选计数与压缩方式/触发比例滚轮往返回归。
│   │   │       ├── composer/SlashCommandQueryTest.kt · 斜杠草稿解析、前缀/带参匹配与普通文本/路径不弹框单测。
│   │   │       ├── composer/PillRingStripTest.kt · 胶囊周长分段单测 5 例（2026-10-25 环迁胶囊缝）：整圈 = 三直边 + 两半圆且顺时针顺序正确 / 半圈收在底边中点 / 段落在右半圆内只画一段弧 / 跨直边与圆角逐段截断 / 比例超界夹取 + 空段不画
│   │   │       ├── composer/ModelChipMenuLayoutTest.kt · 模型 chip 全链冒烟 1 例（Robolectric，2026-11-06）：点 chip 出两叉 → 点「模型」开出选择菜单（钉 `DropdownMenu` 固有宽度 × LazyColumn 崩溃的整链）
│   │   │       ├── composer/ComposerTaskBarLayoutTest.kt · 模拟展开与收起的逐帧栏高、恒定满宽、小块原地留位与底边钉住回归（3 例）
│   │   │       ├── composer/SessionViewMenuTest.kt · 工作区根目录、一级目录和深层目录的简写规则。
│   │   │       ├── composer/ConfigBoxMenusLayoutTest.kt · 配置菜单冒烟（Robolectric）：六行齐全、不重复列出工作区行、点「思考」弹旧版档位弹窗
│   │   │       ├── background/BackgroundMenuRowLayoutTest.kt · 后台中心菜单行冒烟 3 例（Robolectric）：标题/状态双列渲染 + 整行点击回调 + 状态文案右边缘对齐成一条 + 状态空串不出状态列（入口本体依赖 Koin VM，归真机验收）
│   │   │       └── message/parts/richtext/
│   │   │           ├── MarkdownDetailsTest.kt · details 拆解单测（4 例）：首个 summary=标题 / open 默认展开 / 第二个 summary 归折叠体 / 无 summary 标题 null 回退默认文案
│   │   │           ├── StreamingHalfTagTest.kt · 流式半标签防闪烁单测（3 例）：尾部标签形碎片截断（<span style=… 半截/<details open/</span/<!--）/ 完整标签不截 / 合法尾文本不误伤（a < b·裸 <·<中文·空串）
│   │   │           ├── LatexStreamingToleranceTest.kt · 公式引擎流式容错探针（5 例，huarangmeng/latex 换芯验证）：半截公式不抛 / 逐字符增量喂入喂满非空 / 分块增量与全量同构 / 非法命令不抛 / 真实语料冒烟（分式·矩阵·cases·中文 \text·上下标·根式·积分·希腊字母·可扩展箭头）
│   │   │           ├── HtmlContainerDispatchTest.kt · 未知标签兜底分派判定单测（3 例）：catsay 含 details 判含块级子元素 / div·p·ul 子元素判含块级 / 纯行内子元素（文本·b·span）不判定
│   │   │           ├── MarkdownParseCacheTest.kt · 验证冷解析完整产物、缓存键与逐出、围栏顺序、表格模型和分页门槛。
│   │   │           ├── StreamingMarkdownCompositionTest.kt · 验证流式正文的共享缓存准入、换肤预热、解析次数和会话定稿交接。
│   │   │           ├── FinalMarkdownCacheTest.kt · 校验块树往返、损坏检测、跨实例读取及磁盘预算。
│   │   │           ├── MarkdownPreheatTest.kt · 预热顺序纯函数单测（11 例）：空窗 / 无记忆位新者先行 / Bottom 哨兵与越界锚 / 中段锚点视口窗优先 / 近链尾与近链首收口 / 全量「每下标恰好一次」不变量 / 首帧窗只含视口段 / 无效锚取链尾窗 / 首帧窗是预热顺序前缀子集且不超窗宽
│   │   │           ├── DisplaySanitizeTest.kt · 显示端清洗验收（17 例，真链路 = **线上真 flavour**（含段内 EOL→br 覆写）→ 字符串阶段摘 style → jsoup → 清洗）：九类形态（AI 原生 markdown / 原生结构标签 / 未知标签换行**成 br**〔#40：EOL→br 管线保正文换行〕/ details / 原生 style 提 CSS / 正则裸片段 / 正则整份 HTML 文档 / 纯文本 / 未闭合 title·style 吞正文必须保住 / 闭合 script 不漏源码）逐条断言保字 + CSS·JS 不当正文；另含「模板空白不放大且正文不丢（#40：DOM 保真相，渲染层折叠）」「代码块内空白原样保留」「6 万字巨型 style 后正文必须可见且不触发兜底」「兜底纯文本不留空壳行」「守恒兜底触发例」「拆片形态不崩溃且 br 原位原数（闪退回归 × br 永生）」
│   │   │           ├── HtmlWhitespaceSemanticsTest.kt · HTML 空白语义验收（8 例，全局 #40，接替 #39 纪元的 VerbatimRenderSemanticsTest）：①markdown 软换行成 br（正文换行不受折叠影响）②br 永生（原位原数）③纯空白 run 整段丢弃（span 混合 run 不误伤）④run 边缘 trim（换副本不动 DOM）⑤Paragraph 边缘 trim ⑥行内折算表（换行保真：\n=换行、2+ \n 封顶 1 空行、纯空格折 1）⑦——⑧未知行内标签边界穿透（裸 summary 形 + 嵌套链 + br 止步 + DOM 不动）；真链路 dom() = 线上真 flavour → 摘 style → jsoup
│   │   │           ├── richcontent/
│   │   │           │   ├── RichContentCoordinatorTest.kt · Mermaid 协调器的流式去抖、取消、超时、排序和快照恢复测试。
│   │   │           │   ├── RichContentRouteTest.kt · 验证 HTML 源码路由、Mermaid 设置和语言归一。
│   │   │           │   ├── RichActivationReadingTest.kt · 验证富内容激活读位释放一次、旧窗口退出不清除新窗口阅读。
│   │   │           │   ├── RichShellProtocolTest.kt · A 壳协议编解码 6 例：请求编码四要素 + 无默认噪声 / 中文引号转义往返（不塞转义反斜杠）/ rendered 全字段 / error 与 shell-ready / 未知字段容忍（壳宿主不同步不炸）/ 坏 JSON 与空串 → null
│   │   │           │   ├── MermaidThemeVariablesTest.kt · 主题映射 4 例：33 键集钉死对齐（缺/多键即脱钩）/ 槽位取色对齐（primary 族 + node 族 + error 族）/ CSS hex 形态（#RRGGBBAA alpha 在尾，镜像复算独立验）/ 主题名两态
│   │   │           │   ├── RichContentAssetMapTest.kt · 富内容本地资产映射及 WebView 渲染壳与卡片域隔离测试。
│   │   │           │   ├── RichContentSnapshotStoreTest.kt · SVG 落盘恢复、缓存键及磁盘预算回归。
│   │   │           │   ├── RichAspectIndexTest.kt · 宽高比内存索引 6 例（2026-11-14）：落仓即发布 / 同键跨宽度主题取最新 / 冷启动新实例 warmUp 可读 / 清仓后读口归零 / 语言与源码哈希都参与键 / 非正比值不当真值
│   │   │           │   ├── RichContentPolishTest.kt · 打磨件 4 例：宽度桶边界/同桶跨桶/上取整守恒 + isIdle 生命周期对账 + 仓 clear 再生回写
│   │   │           │   └── CachedRichRenderEngineTest.kt · 验证 Mermaid SVG 命中时跳过渲染引擎。
│   │   │           ├── HtmlPassthroughProbeTest.kt · 定性探针（无断言）：验证 intellij-markdown GFM 对原生 HTML 的原样透传（行内/块级/混合/裸 < 转义 + 用户实测片段全文 DOM 树 dump），报告落 build/html-probe.txt 与 build/html-probe-user-fragment.txt
│   │   │           ├── HtmlCodeBlockLayoutTest.kt · HtmlCodeBlockLayout 回归测试。
│   │   │           ├── MarkdownTableLayoutTest.kt · MarkdownTableLayout 回归测试。
│   │   │           └── NestedListIndentLayoutTest.kt · 深层嵌套列表宽度保底布局回归（6–7 层不挤成单字折行）。
│   │   ├── src/androidTest/          · 真机 Compose 渲染冒烟（JUnit4 AndroidJUnitRunner + createComposeRule；runner + androidTest 三件套在 build.gradle.kts 已配）
│   │   │   └── java/com/mine/mio/feature/chat/message/
│   │   │       ├── parts/richtext/       · 富文本渲染测试（真机面：换行账本真渲染器验收）
│   │   │           ├── MarkdownGapLedgerRenderTest.kt · 换行账本·**真渲染器**验收（3 例，台账 #33 问题三·二轮）：MarkdownText 放进真 Compose 布局量各段**行盒倍数**与相邻段顶差（链路 = 线上 parseToArtifactCached → 清洗 → 吸附式重分配）——病灶段（青草味 2 行盒 / 门后 3 行盒 = 两头寄生 br 各付 1 空 / 放眼 1 / 块间零空隙）、ST 域 4 换行逐字 3 空、markdown 单空行恰 1 空；此测试钉住模型与真渲染器一致
│   │   │           └── richcontent/      · 富内容真机端到端（A 壳/B 类直载/崩溃恢复/全流程/内存阶梯/P0 验收）
│   │   │               ├── MermaidShellEndToEndTest.kt · A 壳**真机端到端**（台账 T4「SVG 回传端到端」）：主线程建 WebView + asset-loader 装配 → 壳加载 → postMessage 请求 → SVG+尺寸回执 → 产物断言（含 `<svg` + 宽高比有限正 + 矢量档）；断言刻意弱（版式数值随版本漂移，钉数值 = 钉资产版本）；60s 超时含 3.4MB JS 首解析；真机操作法见 方案 §6。**整队卫生（2026-10-10 真机实证）**：裸 WebView 补 `onRenderProcessGone→true` + 测毕 destroy——Chromium 契约「渲染进程亡时关联 WebView 有没处理的 ⇒ 故意崩 App」，泄漏实例与自杀载荷共享渲染进程 = 整队中断元凶
│   │   │               ├── RichContentSpikeTest.kt · 富内容 **M1 真机 spike**（台账 T8，方案 §5.20）：延迟冷/温实测（冷 418ms / 温 150ms / 激活挂载 335ms——口径记类 KDoc）+ 崩溃恢复初探（外杀路线在生产真机不可行 = T8b 换自杀载荷）+ 流式三卡增长两拍 → 落定齐 Ready（settle 去抖实证：增长期零入队）
│   │   │               ├── RichContentCrashRecoveryTest.kt · 渲染进程**崩溃恢复真机实测**（台账 T8b，方案 §5.20「崩溃恢复」）：**自杀载荷**（B 页 JS 三连：ArrayBuffer 爆 + JS 堆数组爆 + DOM 节点爆）撑爆渲染进程 ⇒ Chromium 走 RenderProcessGone（生产真机 shell 无权杀隔离 uid 子进程，T8 实证 kill=Operation not permitted ⇒ 换自杀路径）；阶段一 Failed-快（invalidate 即刻 ≪ 15s 截止）= 崩溃落地实证，阶段二正常页经重建实例 Ready；真机 8ea2cba8 实跑：Phase1 Failed@9.0s landed=true → Phase2 Ready，渲染子进程 pid 消亡/重生时间线旁证
│   │   │               ├── RichContentFullFlowTest.kt · 富内容**全流程真机验收**（台账 T6「全流程测试」）：真宿主装配（ChatScreen 同款两 Local）→ 快照卡组合 → settle → 引擎（缓存装饰→A 壳）→ Ready 快照面（coil-svg + 展开钮）→ 点击展开 → 激活层（顶栏语言名+关闭）→ 关闭归还（层退出、快照卡仍在——列表层零依赖激活层存活 D5）；断言走字符串资源；60s 兜底（T4 实测整链 2.4s）
│   │   │               ├── RichContentP0AcceptanceTest.kt · HTML 全屏的本地资产、卡片域存储和桥隔离真机用例。
│   │   │               └── RichContentTrimReleaseTest.kt · Mermaid 空闲 WebView 的内存压力释放与重建真机用例。
│   │   │       └── MessageChainSmokeTest.kt · 用户正文与助手过程行冒烟，覆盖默认收起、按步骤展开及正文显示。
│   │   └── src/debug/             · debug-only 装配（不进 release 合并产物）
│   │       ├── AndroidManifest.xml · 快滑取证 Activity 声明（T8b；无 intent-filter 仅显式启动，exported 供 am start）
│   │       └── java/.../richtext/richcontent/
│   │           └── RichContentScrollDebugActivity.kt · **快滑取证 Activity**（T8b）：真组件（真宿主/协调器/快照卡 + 激活层）装配「100 图 + 25 长文」确定性合成会话（源稳定 ⇒ 首跑暖仓、后续启动全缓存命中 = §5.20 老会话回看口径）；**预热显式 request 全量**（LazyColumn 懒组合只渲可见卡——不预热则 100 块永不齐渲，实证坑）+ 宽度对齐卡内实测（同 revision ⇒ 滚入即缓存命中）；全 Ready 打 SCROLL_DEBUG_READY 标记 → 驱动侧 adb 甩滑 + dumpsys gfxinfo framestats（真机 8ea2cba8：P95=12.5ms/janky 1.1%@60Hz）
│   ├── settings/                   · 设置（个性化）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── AndroidManifest.xml     · 模块清单（空壳）
│   │   ├── src/main/
│   │       ├── java/com/mine/mio/feature/settings/
│   │       │   ├── ProviderHubScreen.kt · 提供商四个同级页签、三项滑动窗口及按当前页签分派的右上新建按钮。
│   │       │   ├── SettingsUiState.kt · 设置 UI 状态，含主题、字体、渲染、消息及交互偏好。
│   │       │   ├── SettingsViewModel.kt · 设置状态、全局选项、主题列表选择与删除、字体组管理。
│   │       │   ├── R2MediaSettings.kt · Cloudflare R2 直连表单、连接测试、云端副本开关、加载态操作按钮与进程级草稿缓存（返回不丢、成功清明文密钥并显已加密保存提示）。
│   │       │   ├── MediaSettingsScreen.kt · 媒体中转页（Cloudflare R2 直连、连接测试、云端副本开关及全局提示条/行内错误反馈）。
│   │       │   ├── PermissionsUiState.kt · 全局权限页状态（合并系统权限快照与设备操控状态）。
│   │       │   ├── PermissionsViewModel.kt · 全局权限页 VM（刷新与派发各项系统权限跳转及 Shizuku 授权/启动）。
│   │       │   ├── PermissionsScreen.kt · 全局权限管理页（后台保活 / 窗口与存储 / 设备操控与 ADB / 常用运行时权限，套 SettingsPage）。
│   │       │   ├── SettingsScreen.kt · 首页设置页签，包含固定顶栏、用户头和五个配置分组。底栏避让取 bottomOverlayInset。
│   │       │   ├── SettingsPreferencesScreen.kt · 偏好设置首页：五入口（外观/聊天/**布局**/通用/调试）融合成一个气泡 → 各自子页（布局 2026-10-24 新增，位置 = 聊天下方、通用上方，图标 AppIcons.Layout，副标题「组件的形式以及布局方式」；调试入口图标 = AppIcons.Settings_Developer，2026-10-24 起换源 developer_tiaoshi.svg）
│   │       │   ├── PreferenceLayoutScreen.kt · 偏好设置的布局页，保留标题和返回入口，内容区为空。
│   │       │   ├── PreferenceVisualScreen.kt · 偏好·外观子页（三分区气泡在 component/PreferenceVisualGroups.kt，本页只留接线 + 字号/字重滚轮弹窗）
│   │       │   ├── PreferenceChatScreen.kt · 偏好·聊天子页（内容渲染五门〔Markdown/公式/正文 HTML/图表 Mermaid/代码块 HTML——后两门 = 富内容 A/B 门，正文 vs 代码块文案区分坑点〕+ 消息展示五项 + 聊天行为三开关，三分区气泡在 component/PreferenceChatGroups.kt，聊天行为三项仅落盘未接线）
│   │       │   ├── PreferenceGeneralScreen.kt · 偏好·通用子页（启动逻辑单气泡〔已接启动恢复链〕）
│   │       │   ├── PreferenceDebugScreen.kt · 偏好·调试子页（网络「记录 HTTP 响应体」单气泡〔已接线〕：app 订阅偏好流写 HttpCaptureGate，抓包页响应体采集随之开关，拨动下一条请求生效）
│   │       │   ├── SettingsThemeConfigScreen.kt · 主题配置页，实时消费全局主题，承载预设、自定义主题、创建与删除确认。
│   │       │   ├── SettingsFontConfigScreen.kt · 选择预设或自定义字体组，使用正文的选字规则显示自定义组的 Aa 样本，提供新建、编辑与删除入口。
│   │       │   ├── SettingsFontCreateScreen.kt · 新建或编辑字体组，维护名称及中英文两个文件槽，按当前草稿实时预览正文。
│   │       │   ├── FontFileStore.kt · 字体文件复制到私有目录 helper（filesDir/fonts，返回绝对路径）
│   │       │   ├── SettingsThemeCreateScreen.kt · 从名称、种子色、生成方式到创建确认的表单。
│   │       │   ├── SettingsThemeCreateUiState.kt · 创建草稿、当前种子与提交状态。
│   │       │   ├── SettingsThemeCreateViewModel.kt · 确认创建时生成明暗色盘，写入成功后通知返回。
│   │       │   ├── SettingsThemeEditScreen.kt · 全局主题外观，明暗页签选择色盘草稿、实时预览和取色槽。
│   │       │   ├── SettingsThemeEditUiState.kt · 编辑草稿、明暗页签、目标色槽及提交状态。
│   │       │   ├── SettingsThemeEditViewModel.kt · 读取已存色盘、改单槽与提交编辑结果。
│   │       │   ├── component/      · 设置页私有子组件
│   │       │   │   ├── SlideSelectChip.kt · 滑动胶囊泛型基座（拖拽/震动/吸附/缩放行为单一出处，颜色模式/助手头像/侧边栏模式三只共用）
│   │       │   │   ├── ColorModeChip.kt   · 颜色模式芯片（SlideSelectChip 三档薄壳：浅色/跟随系统/深色）
│   │       │   │   ├── AssistantHeaderChip.kt · 助手头像显示二选一芯片（SlideSelectChip 两档薄壳：助手/模型）
│   │       │   │   ├── SidebarModeChip.kt · 侧边栏模式二选一芯片（SlideSelectChip 两档薄壳：覆盖/挤压）
│   │       │   │   ├── ColorModeIcon.kt   · 颜色模式图标

│   │       │   │   ├── SettingsServiceGroup.kt · 「服务配置」气泡：助手/提供商/预设/世界书/正则表达式五入口（无状态只发回调）
│   │       │   │   ├── SettingsGroups.kt · 设置主页的通用、功能、应用数据和功能调试分组。功能配置含「自动化与流程图」「工作环境」「权限」入口。
│   │       │   │   ├── PermissionSections.kt · 全局权限页四个 CardGroup 分区（后台保活 / 窗口与存储 / 设备操控与 ADB / 常用权限）与状态行组件。
│   │       │   │   ├── SettingsUserHeader.kt · 设置页顶部用户头：裸行，左 52dp EntityIcon（entityAvatarStyle）右名称 titleMedium（显式 onSurface：宿主链无 Surface），整行 clickable 进资料页；数据自取 SettingsRepository.userProfile（DataStore 流，首帧值走 userProfileSnapshot() 同步镜像快照而非默认值）；只有头像挂 UserProfileSharedKeys 整元素配对飞行（桥 = app 壳 SharedTransitionBridge，作用域缺失回退）
│   │       │   │   ├── PresetThemeButton.kt · 预设主题按钮
│   │       │   │   ├── PresetFontButton.kt  · 预设字体按钮（选中角标 = 私有 PresetFontCheckBadge）
│   │       │   │   ├── CustomFontList.kt · 自定义字体组列表，展示 Aa 样本与两个文件槽，提供选择、编辑和删除操作。
│   │       │   │   ├── FontGroupEditorFields.kt · 字体组表单的正文预览和中英文文件槽控件。
│   │       │   │   ├── ThemeCreateModeDialog.kt · 新建主题弹窗（一色/两色/三色分段选中 + 确定，与新建提供商弹窗共用 SegmentedChoiceRow）
│   │       │   │   ├── ThemeCreateWidgets.kt · 创建页种子色圈和选中样式。
│   │       │   │   ├── ThemeSchemeSettings.kt · 右上角齿轮→「配色方案」弹窗（规范段(一/二色) + 对比度五档 -1~+1，点选即生效不关闭）
│   │       │   │   ├── ThemeVariantSelector.kt · 调色板按钮(仅一色，齿轮左侧)→「配色风格」弹窗（MCU 九种 Variant 纵向高亮列表，点选即关）
│   │       │   │   ├── ThemeColorPickerPanel.kt · 创建页种子色 HSL 输入与取色状态。
│   │       │   │   ├── ThemeColorPickerControls.kt · 创建、编辑共用的饱和度与亮度面板和色相控件。
│   │       │   │   ├── ThemeEditorPreview.kt · 用当前草稿色盘绘制聊天与按钮示例。
│   │       │   │   ├── ThemePaletteGrid.kt · 用途分区、双列色块与色值文字。
│   │       │   │   ├── ThemePaletteGroups.kt · 七组色板布局和 48 个色槽到文案的映射。
│   │       │   │   ├── ThemeSlotColorSheet.kt · 单槽取色面板，候选值确认与取消。
│   │       │   │   ├── ThemeSlotHex.kt · 色槽 HEX 输入和显示转换。
│   │       │   │   ├── PreferenceVisualGroups.kt · 偏好·外观页三分区气泡（VisualThemeGroup/VisualFontGroup/VisualEffectGroup internal + ValuePill 值胶囊 + fontGroupDisplayName/fontWeightLabelRes；字体组整组仅落盘未接线）
│   │       │   │   ├── PreferenceChatGroups.kt · 偏好·聊天页三分区气泡（ChatRenderGroup 渲染五门 / ChatDisplayGroup 展示五项〔助手头像 = AssistantHeaderChip 二选一〕/ ChatBehaviorGroup 行为三开关 internal；行为三项仅落盘未接线）
│   │       │   │   ├── ThemePresetSection.kt · 主题配置页预设主题区块（小标题 + 圆角容器内的预设按钮网格；@Preview）
│   │       │   │   ├── CustomThemeSection.kt · 自定义主题公共卡片，固定四色圆块、选中底色和三点删除菜单。
│   │       │   │   ├── ThemeListColors.kt · 选中卡明度、撞色内描边及选中勾对比度计算。
│   │       │   │   └── PreferencePlaceholder.kt · 偏好占位（SettingsPage/SettingsLayout 已上提 designsystem）
│   │       │   ├── ServerNodesUiState.kt · 服务器节点管理页 UI 状态与弹窗草稿。
│   │       │   ├── ServerNodesViewModel.kt · 服务器节点增删改、探活测试与本机/远端热切换 ViewModel。
│   │       │   ├── ServerNodesScreen.kt · 服务器节点管理页（`SettingsPage` 骨架 + 本机/远端列表 + 本机 Server 控制卡 + 一键切换/切回本机）。
│   │       │   ├── component/LocalNodeServerCard.kt · 本机服务控制卡（`CardGroup` 开关独立 Server 模式、局域网暴露、端口弹窗、复制/重置访问令牌）。
│   │       │   ├── component/ServerNodeCard.kt · 服务器节点公共列表卡（复用 `EntityCard` + `AppPopover` 三点删除，左圆点切换/中进编辑/右删与选中提亮）。
│   │       │   ├── component/ServerNodeEditorDialog.kt · 节点新建/编辑与连接测试弹窗。
│   │       │   ├── navigation/SettingsRoute.kt · 设置路由（含服务器节点、全局权限、媒体中转、偏好与主题/字体子页）。
│   │       │   └── di/SettingsModule.kt · 注册设置、权限、服务器节点、主题创建、主题编辑 ViewModel。
│   │       └── res/values/strings.xml · 设置文案（settings_*：颜色模式/偏好分组（外观·聊天·通用·调试）+ 子标题（主题/字体/动效/内容渲染/消息展示/聊天行为/启动/网络）/自定义主题/desc 等；内容渲染五门 = settings_item_{markdown,latex,mermaid,html,rich_html}
│   │   └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│   │       └── java/com/mine/mio/feature/settings/
│   │           ├── ChatRenderPreferencesLayoutTest.kt · 本地 Compose 验证聊天渲染设置的开关集合。
│   │           ├── MediaSettingsScreenTest.kt · 媒体中转 R2 连接中加载态、失败行内/全局提示与返回保草稿、成功规范化清密单测。
│   │           ├── ProviderHubTabTest.kt · 校验四页顺序、三项窗口上限及逐页新建目标。
│   │           ├── PermissionsViewModelTest.kt · 全局权限页 VM 单测（快照与设备操控流合并刷新、ADB 状态分流、网关跳转透传）。
│   │           ├── ServerNodesViewModelTest.kt · 服务器节点页 VM 单测（新增、探活、切换远端、切回本机、删除及本机 Server 模式/端口/局域网/令牌轮换）。
│   │           ├── ServerNodesScreenLayoutTest.kt · 服务器节点与本机 Server 控制卡 Compose 布局与交互单测。
│   │           ├── SettingsViewModelTest.kt · 设置模型的主题删除、选中与字体组管理。
│   │           ├── SettingsThemeCreateScreenLayoutTest.kt · 一、二、三色创建表单布局冒烟。
│   │           ├── SettingsThemeConfigScreenLayoutTest.kt · 主题配置布局、实时换色跟随、选中尺寸及单项删除菜单。
│   │           ├── SettingsThemeCreateViewModelTest.kt · 生成规格、风格和提交重试回归。
│   │           ├── SettingsThemeEditScreenLayoutTest.kt · 全局明暗与对侧草稿的布局、色盘样本和主题缺失状态。
│   │           ├── SettingsThemeEditViewModelTest.kt · 原色读取、单槽隔离、取消、提交与失败。
│   │           ├── ThemePaletteGroupsTest.kt · 七区 48 槽覆盖及 HEX 转换。
│   │           └── ThemeListColorsTest.kt · 明度步幅、撞色阈值、透明合成和黑白勾。
│   ├── videogen/                    · 独立视频配置模块
│   │   ├── build.gradle.kts · Compose 与 Koin 配置模块。
│   │   ├── src/main/AndroidManifest.xml · 模块清单。
│   │   ├── src/main/java/com/mine/mio/feature/videogen/
│   │   │   ├── VideoProfilesScreen.kt · 视频配置列表、外部三点删除菜单与模板弹层入口。
│   │   │   ├── VideoProfilesViewModel.kt · 视频配置的创建、保存及删除。
│   │   │   ├── VideoProfileEditScreen.kt · 视频配置编辑路由、顶栏保存入口及私有连接与参数表单（含可编辑请求路径）。
│   │   │   ├── VideoProfileTemplate.kt · 方舟、阿里云和 ComfyUI 视频模板的默认名称、图标键与基础地址。
│   │   │   └── component/VideoProfileTemplateSheet.kt · 完整展开的视频模板选择器（含品牌图标）。
│   │   └── src/test/java/com/mine/mio/feature/videogen/VideoProfilesViewModelTest.kt · 创建、取消、编辑和删除测试。
│   ├── imagegen/                    · 高级图片配置，不枚举通用模型
│   │   ├── build.gradle.kts · Android 配置模块装配。
│   │   ├── src/main/AndroidManifest.xml · 模块清单。
│   │   ├── src/main/java/com/mine/mio/feature/imagegen/
│   │   │   ├── AdvancedImageProfilesScreen.kt · 独立高级配置列表、外部三点删除菜单与模板选择弹层入口。
│   │   │   ├── AdvancedImageProfileEditScreen.kt · 图片配置编辑路由、顶栏测试与保存入口及协议表单（含可编辑请求路径）。
│   │   │   ├── AdvancedImageProfilesViewModel.kt · 图片配置读写、模板选择与测试，不访问通用提供商。
│   │   │   ├── ImageProfileTemplate.kt · 独立生图模板的名称、图标键、请求路径、基础地址示例与表单提示。
│   │   │   └── component/ImageProfileTemplateSheet.kt · 完整展开的高级图片模板底部选择弹层（含品牌图标）。
│   │   └── src/test/java/com/mine/mio/feature/imagegen/AdvancedImageProfilesViewModelTest.kt · 模板、草稿取消、编辑与删除测试。
│   ├── creation/                    · 独立创作，不创建聊天
│   │   ├── build.gradle.kts · Android 创作模块装配。
│   │   ├── src/main/AndroidManifest.xml · 模块清单。
│   │   ├── src/main/java/com/mine/mio/feature/creation/
│   │   │   ├── VideoCreationModel.kt · 视频草稿与独立选源，跟踪 library 视频任务的加载进度、成片回显与失败透出/自动清理。
│   │   │   ├── VideoCreationPanel.kt · 视频创作输入卡（与图片统一输入卡加载与报错反馈）及来源选择弹层。
│   │   │   ├── CreationLibraryScreen.kt · 图片/视频双模式创作库（统一输入卡内加载与反馈，无独立任务卡）与真实比例两列瀑布流作品。
│   │   │   ├── CreationLibraryViewModel.kt · Home 条目内的草稿、来源选择与作品发布。
│   │   │   ├── CreationLibraryUiState.kt · 来源类型与 ID、加载及失效状态、提交条件与来源名解析。
│   │   │   └── component/
│   │   │       ├── CreationHeader.kt · 创作库顶部标题、最近作品栏头、复用主聊天 Composer 表面槽位与 glassBorderColor 发丝描边的卡片容器，以及卡内「图片/视频」轨道枚举切换与「生成来源」胶囊。
│   │   │       ├── SketchComposer.kt · 图片与视频共用的主聊天同槽一体式输入卡（左上图片/视频切换、中间 16dp 对齐提示词框、左下生成来源与参数、右下发送圆钮）。
│   │   │       ├── ImageSourceSheet.kt · 通用模型与图片私有配置的完整展开分组选择弹层（含品牌图标）。
│   │   │       ├── VideoWorkCard.kt · 视频作品按真实画幅展示的两列瀑布流缩略图卡、时长角标、预览与长按删除。
│   │   │       └── RecentCreationItem.kt · 作品按尺寸还原画幅的缩略图卡、角标与渐变提示词叠层。
│   │   ├── src/main/res/values/strings.xml · 速写、选源与作品文案。
│   │   ├── src/test/java/com/mine/mio/feature/creation/VideoCreationModelTest.kt · 视频草稿、来源、重复点击、失败真实报错自动清理与完成态反馈测试。
│   │   └── src/test/java/com/mine/mio/feature/creation/CreationLibraryViewModelTest.kt · 草稿恢复、来源隔离、重复提交、发布与手动重试。
│   ├── provider/                   · 提供商
│   │   ├── build.gradle.kts        · [构建配置·不展开]（额外依赖 reorderable 拖拽排序）
│   │   ├── AndroidManifest.xml     · 模块清单（空壳）
│   │   ├── src/main/
│   │       ├── java/com/mine/mio/feature/provider/
│   │       │   ├── ProviderUiState.kt · 提供商列表、模板选择与删除确认状态
│   │       │   ├── ProviderViewModel.kt · 提供商列表 VM，管理排序与删除，点模板按默认配置落库，成功后发布待打开详情
│   │       │   ├── ProviderTemplate.kt · 官方渠道与通用 API 格式模板定义，集中配置名称、地址和图标
│   │       │   ├── ProviderScreen.kt · 通用模型页签薄壳，收集状态并打开提供商详情。
│   │       │   ├── ProviderDetailUiState.kt · 提供商详情状态（格式/名称/APIKey + savedName 已存名快照（顶栏标题绑此，保存成功才回写；2026-10-22 不再画 logo）+ **单份**地址&路径 + enabled + thinkingPassback（思考回传开关，2026-11-10 默认开）+ 归属模型 + 自动获取目录 + 保存校验错误标 + testing 连接测试中）
│   │       │   ├── ProviderDetailViewModel.kt · 提供商详情的连接草稿、模型列表和连接测试结果呈现。
│   │       │   ├── ProviderDetailScreen.kt · 配置与模型页签，接线保存、测试与添加，进入模型页时获取目录
│   │       │   ├── ModelEditUiState.kt · 模型新增/编辑页状态（providerId/modelId/draft/providerType/**providerKind**/isEdit/loaded/saving/missing + canSave=ID 与显示名非空）
│   │       │   ├── ModelEditViewModel.kt · 模型新增/编辑 VM（新增空草稿戳 providerId；编辑按 id 回填、已删置 missing 不回落新建；**类型候选按提供商种类给，保存前再做种类守卫**；新增 ID→显示名镜像/人工改名脱钩；**模型级思考归一（等于协议默认存 null）**；脏判定 + 显式保存 upsert + events 回执）
│   │       │   ├── ModelEditScreen.kt · 模型编辑子页薄壳（**SettingsTabsPage 两页签「基本配置 / 思考字段」** + 顶栏保存 + 返回脏确认 + missing 回退；create/edit 同页，modelId 为空=新增）
│   │       │   ├── component/      · 提供商私有子组件（列表骨架/详情页骨架/配置/模型 + 弹窗）
│   │       │   │   ├── ProviderListContent.kt · 通用模型提供商列表与空态；拖拽排序、菜单和模板弹层归本页，顶栏归提供商宿主。
│   │       │   │   ├── ProviderDetailContent.kt · 公共页签设置骨架：配置页顶栏放置测试（锚定当前提供商聊天模型选择器）与保存，模型页底栏放置获取与添加动作圆
│   │       │   │   ├── ProviderDialogs.kt · 提供商格式显示名和删除动作菜单
│   │       │   │   ├── ProviderTemplateSheet.kt · 完整展开的底部模板列表，显示无裁剪品牌图标、名称和端点路径，点选直接创建并进入配置
│   │       │   │   ├── ProviderConfigContent.kt · 提供商配置内容：基本信息（名称、API 格式只读行）、服务连接（API 地址、路径、API Key，直调公共 EditorTextField）与行为开关（思考回传、启用提供商，走 PlainToggleRow 即时落库）
│   │       │   │   ├── ProviderModelsContent.kt · 归属模型内容（2026-10-31 模型编辑改独立子页：本件不再挂表单弹层；单列模型行卡列表〔整卡/行尾「设置」同路 → onModelClick 导航到 ModelEditRoute〕；挑选器弹层由详情页 showPicker 驱动；卡片长按 = 删除确认，挑选器**取消勾选**卸载走静默路径；列表底部避让 = segmentTabClearance）
│   │       │   │   ├── ModelEditSections.kt · 模型编辑页表单体（基本区：模型 ID 编辑只读/显示名，**两个框都不给示例占位**（2026-11-12 用户令：不允许举例模型）/**类型候选 = providerKind.modelTypes()（MODEL 只四档：聊天/嵌入/图像/重排）**；CHAT 区：**三数值参数小组（上下文窗口/温度/Top-p）组内 8dp 紧挨**——上下文窗口纯数字空串=0〔占位 262000〕+ 采样双件温度/Top-p 小数框〔#70 D11：留空 = 关闭不进请求体，量程 SAMPLING_* 各自校验，两位小数 Locale.US〕；输入模态走公共 SegmentedMultiChoiceRow，能力多选已随 ModelAbility 退役）
│   │       │   │   ├── ModelEditDiscardDialog.kt · 模型编辑页返回脏确认（未保存丢弃提示，不自动保存）
│   │       │   │   ├── ModelThinkingContent.kt · 「思考字段」页签体（模型级 ThinkingConfig 模板/档位/选中/预览；非 CHAT 只出提示；顶部协议/实时生效提示卡已删，页内只有分区）
│   │       │   │   ├── ModelThinkingSections.kt · 思考分区/模板等宽编辑/预览/当前档位滑条（ThinkingLevelSlider 公共件）
│   │       │   │   ├── ModelThinkingLevels.kt · 思考档位行编辑（序号+名/值 CompactTextField+删除；仅剩 1 档 shake 拒绝；全宽添加按钮）
│   │       │   │   └── ModelPickerSheet.kt · 模型挑选弹层（单列模型行卡列表，点行卡**抬手即切换挂载**〔M3 标准点击 + 涟漪〕；同行连点窗口 300ms 把第二击并入上一次意图、目标态按「设为该态」幂等执行；搜索框无 label 裸框穿公共皮肤 editorFieldColors+12dp 圆角）；主件只留查询态+全选判定+弹层骨架，搜索框/全选行/结果列表（含过滤）各自私有子件
│   │       │   ├── navigation/ProviderRoute.kt · ProviderRoute（data object）+ ProviderDetailRoute(providerId) + ModelEditRoute(providerId, modelId?〔null=新增〕)
│   │       │   └── di/ProviderModule.kt · providerModule：viewModelOf(ProviderViewModel, ProviderDetailViewModel, ModelEditViewModel)
│   │       ├── res/values/media_input.xml · 模型图片 Base64 与 URL 优先的标签和降级说明。
│   │       └── res/values/strings.xml · 提供商文案 + 模型表单/挑选器（provider_*（含 已禁用/启用提供商/启用思考回传（2026-11-10）/ 模型卡长按删除的确认标题·正文）/ model_* / settings_back 等）
│   │   └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│   │       └── java/com/mine/mio/feature/provider/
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
│           ├── java/com/mine/mio/feature/assistant/
│           │   ├── AssistantUiState.kt · 助手列表状态（AssistantListItem，含模型名）
│           │   ├── AssistantViewModel.kt · 助手列表 VM（combine 助手 + 模型 → 解析模型名；导卡建助手/删助手 = 委托 core:domain AssistantCardImport/AssistantDeletion 级联用例〔模型 id 本机解析传入〕；导出 = 聚合助手+私有书+私有正则经 CharacterCardWriter 出 V2 JSON，两段式 pendingExportJson 暂存）
│           │   ├── AssistantScreen.kt · 助手列表状态接线、新建对话框与角色卡导入结果
│           │   ├── AssistantListDialogs.kt · 列表页弹层两件：三点操作弹层（公共 EntityActionSheet 薄委托：复制/导出（角色卡 V2 JSON）/删除，默认助手只显复制，首字/图像头像头）+ 新建弹窗（名称直建 + 角色卡 PNG/JSON 导入按钮行）；删除确认 = 公共 ConfirmDeleteDialog（AssistantScreen 挂载）
│           │   ├── CardImportLauncher.kt · 角色卡导入选文件 launcher（GetContent 选 PNG/JSON → 查显示名 → 读字节 → CharacterCardJsonParser 解析；成功回 onParsed、失败回 onFailed 交提示条）
│           │   ├── AssistantDetailUiState.kt · 助手详情中枢状态（id + 实时 assistant 镜像）
│           │   ├── AssistantDetailViewModel.kt · 助手详情中枢 VM（ensure id 落库 + 实时镜像；新建即落库「新助手」）
│           │   ├── AssistantDetailScreen.kt · 助手详情＝导航中枢：头（共享元素）+基础设定〔设定/模型配置/Tavern 绑定〕+功能配置〔本地工具（#67：勾选 = 常驻）/记忆——MCP 行已退役〕+提示工程〔角色卡/世界书/正则——助手级系统提示已移除〕；无保存按钮，子页即时编辑
│           │   ├── AssistantEditViewModel.kt · 助手子页编辑 VM（子页共用：任意 setter 内容有变即落库，**相等早退**——越界/同值编辑零副作用〔2026-10-21 修复〕；含角色卡字段 setter + 整卡导入（AssistantCardMapper.overlay，本机配置保留） + providers 只读流 + 压缩四 setter（onCompressModelSelect/TriggerPercentChange/KeepPercentChange + **onCompressModeChange**〔2026-10-27 方式枚举：存储派生不新增键——切手动=触发档归零、切自动=关着落 DEFAULT_COMPRESS_TRIGGER_PERCENT(75)、已开着保持原档〕）；**思考已下沉模型级，本 VM 不再有 onThinking***；取值口径在 core:domain TaskModelResolver）
│           │   ├── AssistantModelConfigScreen.kt · 模型配置子页（两大分区：模型设置〔聊天+压缩模型(空=压缩整体不可用)〕/ **上下文压缩**〔2026-10-27 用户令独立分区：压缩方式枚举居首(手动⇔trigger=0、自动⇔>0) + 触发比例(手动下停用) + 保留比例〕——参数设置分区〔温度/Top-p〕已随采样归模型级退役〔#70 D11〕、思考行早已撤归模型编辑页）；主件只留 collect/load + ConfigSheet 一枚可空枚举弹层态（⚠ 多 boolean 会爆 60 行门；**模型选择不走此态**——2026-11-11 迁 ModelSettingSection 行内锚定菜单，枚举只剩压缩四弹层）；压缩模型经 TaskModelResolver 取，胶囊名与压缩分区可用性判据**同源解析**；菜单候选 = chatModels（chatSelectable 只留 CHAT），名字解析/压缩窗口判据仍吃全量 models；分区/弹层宿主在 component/
│           │   ├── AssistantModelConfigSheets.kt · 弹层宿主：AssistantModelConfigSheets 只分发 + **CompressSheets**（2026-10-27：压缩方式 SingleOptionPickerDialog〔manual/auto UI 内部 id，不进库〕+ 触发/保留两滚轮——档位表与换算走公共件 CompressWheels，**表内无「关闭」档**，关自动的语义由方式枚举承担）；采样滚轮已随采样归模型级退役（#70 D11）；模型选择弹层已随 2026-11-11 统一平铺菜单退役（原 ModelPickerSheets 删除）；show = open == ConfigSheet.X，确认即写库 + onClose
│           │   ├── AssistantSettingsScreen.kt · 助手头像和背景设置。
│           ├── navigation/AssistantRoute.kt · 助手路由族：AssistantRoute + AssistantDetailRoute(assistantId?) + ModelConfig/Settings/TavernBinding/Prompt/Thinking 五子页 + AltGreetings 备用开场白子页；共享元素 key 两枚 assistantAvatar/NameSharedKey（两端配对）
│           │   ├── AssistantPromptScreen.kt · 角色卡子页（名称/描述/开场白 + 备选开场白与更多角色字段展开条目同气泡组）；主件只留 collect/load + 展开态 + 分区调用（分区件在 component/AssistantPromptSections.kt），CardField 用 component/CardField.kt
│           │   ├── AssistantAltGreetingsScreen.kt · 备选开场白子页（每条一卡，输入框 = CursorFollowTextField 公共多行框 3~8 行 + 删除确认；添加入口 = 顶栏右上「+」+ 空态 = EmptyStateHint 双轴居中（空列表不塞占位卡）；删除确认弹窗私有子件 GreetingDeleteDialog）
│           │   ├── BackgroundPicker.kt · 背景图选择居中弹窗（横排「照片/链接」两键，URL 走二级输入弹窗——公共 TextInputDialog 薄委托；预览/移除已移——移除改设置页行长按）
│           │   ├── AssistantTavernBindingViewModel.kt · 写入助手的预设、世界书、正则和资源默认绑定。
│           │   ├── AssistantTavernBindingScreen.kt · 助手绑定页，呈现提示词绑定和资源绑定。
│           │   ├── ImageStore.kt · 相册选图复制到私有目录 helper（背景图/头像共用）
│           │   ├── component/      · feature 级子组件（助手各子页分区/弹层 + 跨页共用字段件；无状态回调上抛）
│           │   │   ├── CardField.kt · 角色卡字段卡片（标题+输入框：多行走 CursorFollowTextField min~max 行增高、框内滚动光标跟随 / 单行走 OutlinedTextField，两分支共 14dp 圆角+Preview；internal 供角色卡页+三子页共用）
│           │   │   ├── AssistantListContent.kt · 助手列表卡片、操作弹层与角色卡导出回执
│           │   │   ├── AssistantPromptSections.kt · 角色卡页三分区（无状态回调上抛）：PromptBasicFields（名/描/开场白三字段卡）+ PromptBubbleFieldsGroup（备选开场白入口+可展开条目，展开态上提主件 rememberSaveable）+ PromptAdvancedFields（性格/背景/对话示例展开内容）+ ArrowTrailing 入口箭头 + CardEntryIconSize（PromptMoreSettingsGroup 三入口已随卡字段退役 2026-11-11）
│           │   │   ├── AssistantBackgroundSections.kt · 助手设定页六件（无状态回调上抛）：SettingsAvatarHeader（头像共享元素飞行+相册挑回调）/BackgroundGradientGroup（渐变开关）/BackgroundPickGroup（背景图宽胶囊行，仅已设背景长按移除）/BackgroundPreviewImage（全貌预览）/BackgroundOpacityGroup（HollowThumbSlider 不透明度）/SettingsBackgroundDialogs（两弹窗）
│           │   │   ├── AssistantModelConfigParts.kt · 【2026-11-13 两行模型菜单改 toggle + AppPopover 收口】模型配置页部件：ModelSettingSection（**2026-11-11 模型选择统一平铺菜单**：聊天/压缩两行行内锚定 ModelSelectMenu〔菜单态 = 私有 ModelMenu 枚举住本件；长按当前项 = 解绑，**确认弹窗住本件**〔ConfirmDialog 盖在菜单上，取消缩回菜单〕，确认写空串 = 未配置〕+ 标题+副标题+ModelCapsule 宽胶囊气泡〔2026-10-27 胶囊上提公共件，原私有 ChatModelCapsule 退役〕）；ParamSettingSection/ParamWheelSheet/paramLabel 纯函数已随采样归模型级退役（#70 D11）
│           │   │   ├── AssistantCompressParts.kt · 上下文压缩件：CompressSetting（triggerPercent/keepPercent/windowTokens/modelReady 四字段载体；两个「不可用」条件是**并列**的——未配压缩模型 / 聊天模型行不存在〔未手填按默认 262000〕）+ **CompressSection**（2026-10-27 用户令独立分区：压缩方式枚举居首〔存储派生：手动⇔trigger=OFF、自动⇔>0，不新增键；手动下触发比例行停用胶囊「—」〕+ 触发比例 + 保留比例，desc 经 CompressionPlanner.rulerTokens 把百分比换算成实际 token）+ triggerDesc/keepDesc + ChoiceWheelSheet（滚轮宿主）+ tokenAmountText〔整数算术，不引 Locale ⇒ 不冒「38,4k」〕；档位表/换算 2026-10-27 上提公共件 CompressWheels（原私有八件纯函数退役）；⚠ compressTargetTokens 只在聊天页压缩弹窗
│           │   │   └── TavernBindingDialogs.kt · 助手预设、世界书与正则的实际资源候选。
│           │   └── di/AssistantModule.kt · 助手页面与卡片导入的 Koin 装配。
│           └── res/values/strings.xml · 助手文案（assistant_*，含上下文压缩压缩模型/触发比例/保留比例/聊天模型未配置或已删除 四条可读提示 + 模型弹层长按取消选择三条 assistant_model_deselect*；**思考子页文案整链已删**）
│       └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│           └── java/com/mine/mio/feature/assistant/
│               ├── AssistantViewModelTest.kt · 列表 VM 单测 4 例（真 AssistantCardImport/AssistantDeletion 用例 + fake 仓库，ChatSelection 用 fake SelectionStore/SessionRepository 垫底；Deletion 2026-11-03 增 SessionRepository/TodoListStore 垫片与同包 LayoutScheduleRepository 复用——delete() 不在测面）：模型名映射回退（悬空 id 回裸值、空显示名回 wireId）/ isDefault 仅默认助手 / onCreate·onCreateFromCard 模型回填 / onExport 命名
│               ├── AssistantDetailViewModelTest.kt · 详情 VM 单测 4 例：load(null) 恰建一条「新助手」（首模型回填）/ 二调幂等 / 既有 id 零 upsert 且镜像随子页回写 / 空模型库回退 ""
│               ├── AssistantEditViewModelListFieldsTest.kt · 编辑 VM 列表字段单测 2 例：备用开场白增改删与越界守卫（相等早退：内容不变零落库；cardTags/groupOnlyGreetings 两例已随卡字段退役 2026-11-11）
│               └── LayoutListFakes.kt · 列表页 VM 依赖替身（2026-11-03 随 Deletion 六依赖补齐）：LayoutMemoryRepository/LayoutSessionRepository（含 sessionIdsOfAssistant 空表）/LayoutScheduleRepository（deleteBySession 空实现，其余布局期零调用统一 TODO——碰写路径即红）/LayoutSelectionStore + layoutListViewModel 装配函数
│   ├── datadetails/                · 数据详情
│       ├── build.gradle.kts        · [构建配置·不展开]
│       ├── AndroidManifest.xml     · 模块清单（空壳）
│       ├── src/main/
│       │   ├── java/com/mine/mio/feature/datadetails/
│       │   │   ├── DataDetailsUiState.kt · 数据详情状态（loading + StorageStats）+ formatBytes 字节格式化
│       │   │   ├── DataDetailsViewModel.kt · 持续接收数据详情占用快照，图库在上层时继续更新。
│       │   │   ├── DataDetailsScreen.kt · 占用圆环、分类统计、图库和助手用量入口。
│       │   │   ├── ImageGalleryScreen.kt · 固定双列图库、悬浮操作进度与共享元素全屏预览。
│       │   │   ├── ImageGalleryViewModel.kt · 图库索引订阅和失败重试。
│       │   │   ├── component/ImageGalleryTile.kt · 按图库原图宽高显示首帧微光与等比缩略图，并渲染文件名、日期和选中态。
│       │   │   ├── component/GalleryManagement.kt · 导入、选择、清理按钮与删除确认。
│       │   │   ├── AssistantUsageViewModel.kt · 子页 VM（computeStats 取 assistantUsages）
│       │   │   ├── AssistantUsageScreen.kt · 每助手占用子页（头像 + 名称 + 占用）
│       │   │   ├── component/StorageDonutChart.kt · 通用圆环图（stroke 环+环心文字+入场展开动画，全零画灰空环；留缝几何方案 A〔2026-10-10 用户选定〕：单非零段 = 无缝闭合整圆（Butt 帽首尾同点）、多段 = 15° 端点角距 + 全圆帽〔圆帽凸出 ≈ 半环厚 6.4°/端，角距 <13° 即互咬；15° 剩 ≈3.5dp 真缝〕；**角度预算制**：小段先抬到 15° 保底跨度再全环归一 360（大段按比例让角）、豆子按归一后 span 判退化并居中于预算段、邻段从豆沿缩让——极端占比（如 0.07%）下豆与邻帽真缝不灭；绘制段下沉 DrawScope 私有扩展 drawEmptyRing/drawDonutSegments，环心文字分出 DonutCenterText；几何推演与四组对比 → design/demo/donut.html；@Preview 五枚〔三段/空环/单段/圆点/极端悬殊〕）
│       │   │   ├── component/StorageCleanupSection.kt · 并入数据详情主 `CardGroup` 的「残留文件」行（右侧「扫描」按钮，扫出残留后副标题显数量与体积且按钮切「删除」，含二次确认弹窗）。
│       │   │   ├── navigation/DataDetailsRoute.kt · 数据详情、图库、全屏图片和助手用量路由。
│       │   │   └── di/DataDetailsModule.kt · 数据详情、图库和助手用量 ViewModel 装配。
│       │   ├── res/values/strings.xml · 数据详情文案（datadetails_*）
│       │   └── res/values/image_gallery.xml · 图库加载、错误和空态文案。
│       └── src/test/java/com/mine/mio/feature/datadetails/
│           ├── AssistantUsageScreenLayoutTest.kt · 助手占用页面的空态及数据布局测试。
│           ├── DataDetailsLayoutFakes.kt · 数据详情与助手占用布局测试的仓库和 VM 装配替身。
│           ├── DataDetailsScreenLayoutTest.kt · 数据详情加载、空态及数据布局测试。
│           ├── DataDetailsGalleryStatsLayoutTest.kt · 用真实图库和会话数据库验证数据详情的图片计数与占用同步。
│           ├── ImageGalleryReturnLayoutTest.kt · Compose 测试覆盖全屏返回、导入入口、删除确认时的网格位置和预览占位。
│           ├── ImageGalleryTransitionDrawingTest.kt · Compose 逐帧验证文件名飞行、底栏遮挡关系和淡入淡出交接。
│           ├── MediaPreviewPanelLayoutTest.kt · Compose 验证窄屏三行底栏、可横滑公网 URL 直显、生成公网 URL 无闪烁实时更新、短哈希与导出 Base64。
│           └── ImageGalleryRestartLayoutTest.kt · 真实图库仓库与 Compose 验证重进和重建后的长图首帧微光、解码前后尺寸与失败回退。
│   ├── tools/                       · Tools 功能模块（本地工具 + MCP，namespace com.mine.mio.feature.tools）
│       ├── build.gradle.kts        · [构建配置·不展开]（依赖 core:model/domain/designsystem + core:tools）
│       ├── AndroidManifest.xml     · 模块清单（空壳）
│       ├── src/main/
│           ├── java/com/mine/mio/feature/tools/
│           │   ├── LocalToolsScreen.kt · 本地工具目录按共享顺序展示已注册工具组，工具组行进入详情。
│   │   │   ├── ToolsHubScreen.kt · **工具集合**页（2026-10-29 用户裁定：本地工具 + MCP 合并；D11 三源同构）：`SettingsTabsPage` 底部药丸三段 = 本地工具（默认第一）/ MCP / 插件；MCP 段复刻独立页的新增/动作/删除三弹层；插件段 = 「+」二选一（zip 导入 / **从工作环境安装**——生成区扫描免 zip，导入全链 UI 收拢 PluginImportHost）；两段内容体 = LocalToolsContent / McpServersContent(embedded) / PluginContent
│           │   ├── PluginContent.kt · 插件分区内容体：EntityCard 行展示名称、版本、工具数、技能数与权限摘要，三点卸载，空态居中。
│           │   ├── PluginDetailScreen.kt · 插件详情页：渲染后台运行与保活区、插件独立页面开关入口、manifest.settings 配置表单、AI 工具描述卡、随包技能摘要、启用开关与权限风险分级只读行。
│           │   ├── PluginUiScreen.kt · 插件独立页面薄壳：顶栏（返回/标题/刷新）、禁用兜底与沙箱主体。
│           │   ├── PluginDetailViewModel.kt · 插件详情 VM：清单流直通、工具描述覆盖防抖落盘、插件私有配置与实体绑定读写、启停直达管理器。
│           │   ├── PluginViewModel.kt · 插件分区 VM：清单流、zip 暂存导入、生成区扫描送审（取消时尊重 keepSource 不删源码）、授权安装与启停/卸载。
│           │   ├── PluginInstallDialog.kt · 授权安装弹窗：按基础白名单 / 隐私读取 / 高危写入三档分级展示权限提醒，用户确认后落地。
│           │   ├── PluginImportHost.kt · 插件导入宿主（2026-11-09 收窄改形）：「+」二选一动作面板（zip 导入 / 从工作环境安装）+ 生成区候选选择弹窗（空 = 可读提示「去工作区写 manifest.json + main.js」）+ 授权安装弹窗 + 导入失败提示——插件导入全链 UI 收拢一处，ToolsHubScreen 只留开关
│           │   ├── LocalToolsDetailScreen.kt · 本地工具组详情，编辑给模型的描述并显示支持配置的工具组设置入口。
│           │   ├── LocalToolsDetailViewModel.kt · 工具集详情 VM：load(groupId) 载入 → 防抖写覆盖描述（300ms；D7 禁用/常驻两开关已于 2026-11-10 退役，构造只剩 catalog + descriptionRepo）
│           │   ├── AssistantLocalToolsScreen.kt · 助手工具开关页。
│           │   ├── AssistantLocalToolsViewModel.kt · 读写助手默认常驻工具组。
│           │   ├── SessionLocalToolsViewModel.kt · 按路由归属读写工具组与资源绑定，处理工作区目录和项目来源。
│           │   ├── SessionToolsBodies.kt · 会话工具配置正文，仅渲染共享工具开关。
│           │   ├── SessionToolBindings.kt · 资源绑定、项目来源，以及供聊天页调用的会话目录编辑器。
│           │   ├── AssistantToolBindings.kt · 助手的默认资源绑定正文。
│           │   ├── ToolResourceBindingRows.kt · 会话与助手共用生图模型、知识库、工作区绑定行。
│           │   ├── TaskToolsBody.kt · 自动化任务和运行干预步骤共用的工具组开关正文。
│           │   ├── VideoProfileBinding.kt · 助手与会话的视频配置选择器。
│           │   ├── AdvancedProfileBinding.kt · 助手和会话的独立高级图片配置选择器。
│           │   ├── LocalToolSection.kt · 本地工具目录与配置共用分区，Auto use 按 Mobile use、Browser use 排列。
│           │   ├── ToolToggleSections.kt · 三个工具配置入口共用的纯开关正文。
│           │   ├── WebSearchToolsScreen.kt · 网页搜索工具列表、空态和工具描述编辑
│           │   ├── WebSearchListScreen.kt · 搜索服务配置列表、厂商选择和删除菜单
│           │   ├── WebSearchListViewModel.kt · 观察搜索服务配置与删除实例
│           │   ├── WebSearchSettingsScreen.kt · 搜索服务的厂商配置与启用开关
│           │   ├── WebSearchSettingsUiState.kt · 搜索连接草稿与测试状态
│           │   ├── WebSearchSettingsViewModel.kt · 搜索连接保存、试搜与独立启用写入
│           │   ├── VercelSettingsScreen.kt · Gateway 密钥保存、遮蔽输入和测试搜索设置页。
│           │   ├── VercelSettingsUiState.kt · Gateway 密钥草稿、保存与测试状态。
│           │   ├── VercelSettingsViewModel.kt · 读写 Gateway 密钥并用已保存配置测试 DeepSeek 搜索。
│           │   ├── HanimeSettingsScreen.kt · Hanime1 工具设置页（Cookie 配置：说明文 + `ToolDescriptionCard`〔自由容器卡，CursorFollowTextField 3~8 行〕，防抖落盘即时生效；后续该组工具级配置往本页加）
│           │   ├── HanimeSettingsViewModel.kt · Hanime1 设置 VM（cookie StateFlow + 防抖 500ms 写 ToolSettingsRepository）
│           │   ├── MobileSettingsScreen.kt · Mobile use 设置页（mobile M1+M2+M3）：分区「无障碍」= 状态行 + 未启用「去启用」行（ACTION_ACCESSIBILITY_SETTINGS）；分区「视觉通道」（M2）= 截图授权状态行 + 未授权「去授权」行（onEnableCaptureClick 回调，系统确认框 launcher 住 app 壳 entry）；分区「ADB（Shizuku）」（M3）= 三态状态行（success/warning/danger）+ 未授权「授权」行；本模块不依赖 core:mobile
│           │   ├── MobileSettingsViewModel.kt · Mobile use 设置 VM（enabled + captureReady + adbState 三流 stateIn；init refresh 兜底窗口期；onRequestAdbPermission 转发）
│           │   ├── LocalToolsViewModel.kt · 本地工具 VM（ToolCatalog.all() 按 group 聚合出工具集列表）
│           │   ├── McpServersScreen.kt · MCP 服务器列表页：EntityCard 列表、两态图标、需授权副标题、添加弹窗与三点删除。
│           │   ├── McpServersViewModel.kt · 提供服务器列表、连接状态、工具计数、保存、删除与刷新。
│           │   ├── McpServerDetailScreen.kt · MCP 服务器详情页（SettingsTabsPage「配置/工具」两页签；配置保存、工具刷新与浏览器 OAuth 拉起）。
│           │   ├── McpServerDetailUiState.kt · 详情页状态（配置字段、长时任务开关与 OAuth 授权态）。
│           │   ├── McpServerDetailViewModel.kt · 详情页 VM（回填、发现/强刷工具、协议诊断、OAuth 授权与回调自动重连、启停与防抖描述覆盖）。
│           │   ├── component/      · tools 私有子组件（MCP 列表页弹窗 + 编辑页两 tab + 两态图标 + 知识库/工作环境绑定弹窗与工作环境分区）
│           │   │   ├── McpServerEditorDialog.kt · 服务器新建/编辑弹窗（传输二选 HTTP/SSE、名称、URL 与启用开关）。
│           │   │   ├── McpStatusIcon.kt · MCP 两态图标（实心=已连/描边=未连；管理页 + 助手勾选页共用，两次法则自 McpServersScreen 抽出）
│           │   │   ├── McpHeadersSection.kt · MCP 请求头键值分组（标题、添加按钮与 `CompactTextField` 键值行，空态显示「暂无」）。
│           │   │   ├── McpServerConfigContent.kt · MCP 配置页（连接卡片 + 请求头键值分组 + 运行与授权 `CardGroup`，长时任务运行精简为纯开关）。
│           │   │   ├── McpServerToolsContent.kt · MCP 工具页（加载中居中 `CircularProgressIndicator`、空态/错误居中 + 工具描述卡 `2dp` 间距对齐本地工具）。
│           │   │   ├── ToolDescriptionCard.kt · 工具页「标题 + 长文本编辑」公共卡（本地工具详情 / MCP 工具清单 / Hanime Cookie 三处共用）：Card { Column { 标题; 可选说明; CursorFollowTextField } }；硬约束：多行可编辑框不许进 CardGroup supporting 槽
│           │   │   ├── PluginSettingsSection.kt · 插件详情页配置分区（文本/密文字段合并入单张配置卡，开关与绑定项入统一 `CardGroup`）。
│           │   │   ├── PluginRuntimeStatusSection.kt · 插件运行与开关分组（启用开关 + 后台插件运行状态/保活服务态/全局系统权限快捷入口）。
│           │   │   ├── PluginUiSection.kt · 插件独立页面分组（启用页面开关 + 打开页面入口）。
│           │   │   ├── PluginUiSandboxBody.kt · 插件独立页离线 WebView 沙箱体（虚拟域静态资产拦截 + Mio 主题注入 + `window.mioApp.invoke` 转发 V8 沙箱）。
│           │   │   ├── PluginInfoSection.kt · 插件元数据分组（版本、随包技能 + 三档语义着色 `FlowRow` 权限标签卡）。
│           │   │   ├── KnowledgeBindDialog.kt · 助手和会话的知识库选择器。
│           │   │   ├── WorkEnvBindDialog.kt · 工作区选择及会话项目上下文配置。
│           │   │   ├── WorkspaceSourcesDialog.kt · 项目规则、技能来源和发现诊断
│           │   │   ├── ImageModelBindDialog.kt · 助手和会话的生图模型选择器。
│           │   ├── navigation/ToolsRoute.kt · 工具集合、工具组详情、凭据设置、MCP、助手常驻工具与插件详情导航键。
│           │   └── di/ToolsModule.kt · 装配工具列表、详情、凭据设置、MCP、插件和常驻工具的 ViewModel。
│           └── res/values/strings.xml · 本地工具分区、组名和副标题，以及助手工具、移动能力设置、MCP 与插件界面文案。
│       └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│           └── java/com/mine/mio/feature/tools/
│               ├── WebSearchSettingsViewModelTest.kt · 服务开关即时回显、顺序写入与失败回退测试
│               ├── VercelSettingsViewModelTest.kt · 校验密钥草稿、保存、清空和测试搜索的状态。
│               ├── LocalToolsViewModelTest.kt · 本地工具列表单测 4 例（VM 无 viewModelScope 免 setMain）：LOCAL 源过滤 / 组聚合 id==group / 同组聚合 / 空目录
│               ├── LocalToolsDetailViewModelTest.kt · 工具描述覆盖单测 6 例（虚拟时钟 300ms 防抖）：load 过滤 / overrides 回填 / 299ms 未落 / 连改只落末值 / 间隔已满落两笔 / 禁用与常驻开关即时回显并落盘
│               ├── PluginDetailViewModelTest.kt · 插件详情 VM 契约 2 例：清单流直通页内按 id 现取 / 启停与卸载直达管理器
│               ├── PluginInstallDialogTest.kt · 三档 Harness 围栏安装弹窗单测：一/二级一次安装、第三级高敏权限强制二次确认。
│               ├── PluginViewModelTest.kt · 插件分区 VM 契约 6 例（真实 PluginManager + TempDir + 虚拟 IO）：导入暂存授权前零落地 / 取消清暂存 / 坏 zip 可读错误 / 撞名拒装 / 启停与卸载 / 生成区候选送审安装且保留源目录
│               ├── AssistantLocalToolsViewModelTest.kt · 验证工具组开关即时保存且保留资源绑定。
│               ├── AssistantLocalToolsScreenLayoutTest.kt · 覆盖助手工具开关页的空态和有数据状态。
│               ├── McpServersViewModelTest.kt · 覆盖服务器保存、缓存失效和刷新启用项。
│               ├── McpServerDetailViewModelTest.kt · 覆盖配置保存、启停、工具发现、记录已删除时拨动开关和删除操作。
│               ├── McpHeadersTest.kt · MCP 请求头 JSON/键值双向编解码与 VM 增改删同步单测。
│               ├── HanimeSettingsViewModelTest.kt · Cookie 防抖单测 3 例（虚拟时钟 500ms）：回填 / 499ms 未落 / 连改只落末值
│               └── ToolsLayoutTestFakes.kt · 布局测试共用假件（SessionRepository 含 sessionIdsOfAssistant 空表〔2026-11-03 接口成员〕/ SelectionStore / 各 VM 依赖替身 + 装配函数）
│   ├── netcapture/                  · 网络抓包调试（namespace com.mine.mio.feature.netcapture）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（额外依赖 activity-compose：SAF 导出）
│   │   ├── AndroidManifest.xml     · 模块清单（空壳）
│   │   └── src/main/
│   │       ├── java/com/mine/mio/feature/netcapture/
│   │       │   ├── NetworkCaptureViewModel.kt · 抓包页 VM（NetworkLogRepository.entries 流 + onClearClick 清空）
│   │       │   ├── NetworkCaptureScreen.kt · 抓包页（SettingsPage 骨架 + 右上清空 + 请求气泡 forEach 列表 + **点气泡进详情子页**〔onEntryClick(id) → 路由〕）
│   │       │   ├── NetworkLogDetailScreen.kt · 请求详情路由与加载期快照。
│   │       │   ├── NetworkLogDetailViewModel.kt · 按 id 订阅请求记录，持有详情页的正文会话。
│   │       │   ├── NetworkLogDetailUiState.kt · 已加载的路由 id 与最新抓包条目。
│   │       │   ├── RequestBodySession.kt · 按需异步读取、复用索引与原字节导出。
│   │       │   ├── NetcaptureDimens.kt · 抓包 JSON 行的共享尺寸。
│   │       │   ├── component/      · 抓包页私有子组件
│   │       │   │   ├── JsonTree.kt · 请求体加载状态、按屏渲染的折叠树、全文懒分段。
│   │       │   │   ├── RequestBodyDocument.kt · 后台 JSON 行索引、容器范围和 Unicode 安全分段。
│   │       │   │   ├── JsonTreeRow.kt · 树节点的有界预览、类型着色与展开入口。
│   │       │   │   ├── NetworkLogCard.kt · 请求气泡卡（方法+时间/URL 等宽两行/状态码+耗时/**响应体积**〔`响应 12.3 KB`，接收中后缀「· 接收中」〕/错误行；方法+时间行与状态码+耗时行为两私有子件，timeFormat 留主件传下）
│   │       │   │   ├── NetworkLogDetailContent.kt · 详情页内容：`SettingsTabsPage` 四页签（概览/请求头/请求体/响应体）+ **顶栏右上角唯一导出按钮**（目标跟页签走：响应体页导响应体 .txt、其余页导请求体 .json）+ 条目被挤掉时的空态页；@Preview
│   │       │   │   ├── NetworkLogDetailTabs.kt · 概览、请求头和响应头分区及空态。
│   │       │   │   ├── NetworkLogResponseTab.kt · 响应体页（调试开关「记录 HTTP 响应体」开时才有内容）：摘要行 `Content-Type · 体积 · N 块 · 接收中`（截断红字）+「分块/原文」两档 + 原文视图（等宽可选中，超 20 万字符只铺头部，底部留页签条避让）+ 未采集时只给一句「请先打开记录 HTTP 响应」（非文本响应单独提示 MIME）；分块解析走 `produceState` 后台线程且**保留上一份结果**（流式增量刷新不闪空）
│   │       │   │   ├── NetworkLogSseChunkList.kt · 分块列表（LazyColumn：`#序号 · event/字符数 · 载荷预览〔8 行截断〕`，bottom contentPadding 避让页签条；点行进整块全文弹层〔单层〕，按 8K 字符分段铺——一次回复 chunk 可达数千，全量铺进 Column 是白付布局成本）
│   │       │   │   ├── SseChunks.kt · SSE 分帧纯函数 `splitSseChunks`（空行分帧 / 多行 data 用 `\n` 连接 / `event:` 名 / id·retry·注释行不展示但计入块大小 / **末尾被截断的半帧照样成块** / 非 SSE 正文返回空表隐掉分块视图）+ `SseChunk`
│   │       │   │   ├── NetcaptureFormat.kt · 展示格式化（`formatByteSize` B/KB/MB 递进、`responseContentType` 大小写不敏感、`looksBinaryType` **只用于「非文本未采集」文案**——采集侧是否跳过由 core:network 白名单决定）
│   │       │   │   └── NetworkLogExportAction.kt · 通过 SAF 流式导出请求原始字节或当前响应文本。
│   │       │   ├── navigation/NetworkCaptureRoute.kt · NetworkCaptureRoute（列表页 data object）+ **NetworkLogDetailRoute(entryId)**（详情子页，id 定位内存缓冲那一条）
│   │       │   └── di/NetworkCaptureModule.kt · netcaptureModule：viewModelOf(NetworkCaptureViewModel + NetworkLogDetailViewModel)
│   │       ├── res/values/strings.xml · 网络请求页签、正文与导出文案。
│   │       ├── androidTest/java/com/mine/mio/feature/netcapture/LargeRequestBodyTest.kt · 大正文真实设备非 UI 回归。
│   │       └── test/ · JVM 单测源集（jupiter 三件套 + useJUnitPlatform）
│   │           ├── java/com/mine/mio/feature/netcapture/NetworkCaptureScreenLayoutTest.kt · 列表页布局单测。
│   │           ├── java/com/mine/mio/feature/netcapture/component/RequestBodyDocumentTest.kt · 行索引、原文回退与 Unicode 分段回归。
│   │           └── java/com/mine/mio/feature/netcapture/component/SseChunksTest.kt · SSE 分块 8 例：OpenAI 三帧按序切开 / 多行 data 用 \n 连接 / event 事件名 / CRLF 分帧 / 末尾半帧照样成块 / 非 SSE 正文不分块（普通 JSON 换行不算帧）/ 注释与 id 行不污染载荷但计入块大小 / 体积格式化 B·KB·MB
│   ├── logcat/                      · 系统日志抓取调试 + 崩溃兜底调试（namespace com.mine.mio.feature.logcat）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（额外依赖 activity-compose：SAF 导出）
│   │   ├── AndroidManifest.xml     · 模块清单（空壳）
│   │   ├── src/main/
│   │       ├── java/com/mine/mio/feature/logcat/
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
│   │       └── java/com/mine/mio/feature/logcat/
│   │           ├── LogcatRecorderTest.kt · 开启期间停止、跨批收尾和导出、重录及读取进程失败恢复
│   │           └── LogFileTrimmerTest.kt · 尾部裁剪单测 11 例（@TempDir 真文件、不碰 android.content）：超限裁到 keepLines / 恰好达上限不重写（断 mtime 未变）/ 不足上限返回实际行数不动文件 / 无尾换行算一行 / 巨型单行裁成 1 行 / 跨多个 64KB 块裁剪 / 中文裁后无 U+FFFD（切点字符对齐实证）/ 空文件 0 / 不存在 -1 / keepLines≤0 返回 -1 原文件不动 / 连裁三次不残留 .trim 临时文件
│   ├── preset/                      · 预设管理（全局入口：设置页「服务配置」；namespace com.mine.mio.feature.preset）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（额外依赖 reorderable：条目拖拽排序）
│   │   ├── AndroidManifest.xml     · 模块清单（空壳）
│   │   ├── src/main/
│   │       ├── java/com/mine/mio/feature/preset/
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
│   │       │   │   ├── PresetDetailContent.kt · 预设详情的条目和配置页签。
│   │       │   │   ├── PresetConfigTab.kt · 编辑名称、合并相邻 system 消息开关与内置正则管理入口。
│   │       │   │   └── PresetEntryTabs.kt · 条目编辑两页签（基础=名称+注入内容 minLines6 含 builtinPlaceholder 12 槽位 / 激活=角色+位置下拉+深度+顺序；marker 全只读；触发器/禁止覆盖 UI 不露出、仅存储层往返保真）+ ReadOnlyBanner 横幅
│   │       │   ├── navigation/PresetRoute.kt · PresetRoute（列表·data object）+ PresetDetailRoute（presetId）+ PresetEntryRoute（presetId+entryIndex）
│   │       │   └── di/PresetModule.kt · presetModule：viewModelOf(PresetViewModel / PresetDetailViewModel / PresetEntryViewModel)
│   │       └── res/values/strings.xml · 预设文案（preset_*）
│   │   └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│   │       └── java/com/mine/mio/feature/preset/
│   │           ├── PresetViewModelTest.kt · 列表 VM 单测 6 例：空白名新建播种 12 条默认序 / ST 导入非对象根拒绝零写 / 文件名 basename 回落预设名 + 内嵌正则逐条挂新预设 / 副本「X (副本)」+ 正则换新 id / 不存在 id 零写无回调 / 导出命名「X.json」
│   │           ├── PresetDetailViewModelTest.kt · 详情 VM 单测 6 例：同 id 二载不清空·换 id 先重置 / 挂载归一（mounted·enabled·entries[0]·entryIndex 0..n-1）/ systemPrompt 守卫 / 挂载区内移动 / 新建条目 UUID + 尾部 / saveIfDirty 整组回写与 dirty 复位
│   │           └── PresetEntryViewModelTest.kt · 条目 VM 单测 5 例：null 注入字段草稿回填（"4"/"100"/0）/ marker 零写 / 空白名保旧值 / 深度文本非数字·空白落 null / 单条替换其余原样恰一次 upsert
│   ├── worldbook/                   · 世界书管理（列表页纯全局共享库；助手级=单内置书，导航层 ensure 后直达详情不经列表；namespace com.mine.mio.feature.worldbook）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（额外依赖 reorderable：条目拖拽排序）
│   │   ├── AndroidManifest.xml     · 模块清单（空壳）
│   │   ├── src/main/
│   │       ├── java/com/mine/mio/feature/worldbook/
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
│   │       └── java/com/mine/mio/feature/worldbook/
│   │           ├── WorldBookViewModelTest.kt · 列表 VM 单测 4 例（WhileSubscribed 订阅 helper）：空白名新建「新建世界书」/ 数组根拒绝零写 / 无书名导入回落「导入世界书」（真 StLorebookMapper 验 disable 反语义·comment→title）/ 导出命名与缺失零回调
│   │           ├── WorldBookDetailViewModelTest.kt · 详情 VM 单测 6 例：sortOrder 升序展示（[5,1,3]→[1,3,5]）/ 新条目排序接续（max 105→106·空书 100）/ onMove 越界不动 / onDragFinished 下标重写与未变零写 / saveIfDirty / 条目启停删除全聚合不清空兄弟
│   │           └── WorldBookEntryViewModelTest.kt · 条目 VM 单测 6 例：load 灌草稿（"a\nb"/"4"）/ keys trim 滤空行 / 深度非法保旧值 / 概率钳 0..100 / 未载·已删零写 / 只覆盖目标整组一次 upsert
│   ├── regex/                       · 正则脚本管理（全局 / 助手级共用一套页面，路由参数区分；namespace com.mine.mio.feature.regex）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（无 reorderable：模型无排序字段，列表不拖拽）
│   │   ├── AndroidManifest.xml     · 模块清单（空壳）
│   │   ├── src/main/
│   │       ├── java/com/mine/mio/feature/regex/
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
│   │       └── java/com/mine/mio/feature/regex/
│   │           ├── RegexViewModelTest.kt · 列表 VM 单测 6 例（WhileSubscribed 订阅 helper）：三入口路由（preset 压 group）/ 组名回填（getById null→空串）/ 三入口新建归属三键 scope / 导入 copy 当前 ownership / 启停取反回写·未知 id 零落库 / preset→group 换源 flatMapLatest 旧流不回流
│   │           ├── RegexDetailViewModelTest.kt · 编辑 VM 单测 6 例：新建/已删两态 / canSave 守卫（findRegex 空 save 早退零落库）/ scope 随 owner + id 铸新 UUID / trimStrings 按行清洗 + placement 乱序点选按 code 升序落库 / 深度文本 null 语义 / 编辑模式四归属键全保留
│   │           └── RegexGroupViewModelTest.kt · 组列表 VM 单测 5 例：空白名新建 / 全失败导入不建组 onResult(0,2) / 混合导入一次建组 3 upsert onResult(3,0) / 导出命名「G.json」 / 重命名空白回落「新正则组」
│   ├── userprofile/                 · 用户资料（头像 / 用户名 / 用户设定，直接编辑·返回即保存；入口 = 聊天抽屉底部用户区整行点击，namespace com.mine.mio.feature.userprofile）
│       ├── build.gradle.kts        · [构建配置·不展开]（同 regex 小模块模板 + activity-compose 相册选图）
│       ├── AndroidManifest.xml     · 模块清单（空壳）
│       ├── src/main/
│           ├── java/com/mine/mio/feature/userprofile/
│           │   ├── UserProfileUiState.kt · 资料页状态（name/persona 草稿 + avatar 已落盘值 + loaded/dirty；loaded = VM 内部首装标记、UI 不消费；无保存按钮返回即保存）
│           │   ├── UserProfileViewModel.kt · 资料页 VM（初始态由 userProfileSnapshot() 镜像快照同步预填〔首帧即真头像，转场不飞兜底字母〕，userProfile 流首装仍灌草稿、回流只刷头像不冲草稿；saveIfDirty 冲刷名称+设定·空名回退「Mine」；头像即选即落盘）
│           │   ├── UserProfileScreen.kt · 用户资料页（SettingsPage 骨架：居中大头像选图 + 用户名 + 用户设定多行框；头像经 UserProfileSharedKeys 与设置页签顶部用户头（feature/settings SettingsUserHeader）整元素配对飞行，名称不参与共享；顶栏·系统返回 = saveIfDirty 后出栈 + BackHandler）
│           │   ├── UserProfileImageStore.kt · 相册选图复制到私有目录 helper（逻辑同 assistant/ImageStore）
│           │   ├── navigation/UserProfileRoute.kt · UserProfileRoute（data object，用户资料页路由）
│           │   └── di/UserProfileModule.kt · userProfileModule：viewModelOf(UserProfileViewModel)
│           └── res/values/strings.xml · 用户资料文案（user_profile_*：标题 / 换头像提示 / 用户名 / 用户设定 label+hint）
│       └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│           └── java/com/mine/mio/feature/userprofile/
│               └── UserProfileViewModelTest.kt · 资料页 VM 单测 6 例：快照同步镜像预填首帧（loaded=false 首帧窗口经冷 SharedFlow 模拟 DataStore 首读延迟）/ 首个权威发射灌满纠偏 / loaded 后回流只刷头像不冲草稿 / saveIfDirty 未脏零写 / 空名回退「Mine」/ trim 落盘
│   ├── knowledge/                   · 知识库（RAG 形态 A 管理两页：多库 CRUD + txt/md 导入索引 + 检索配置五项；入口 = 设置页「功能配置」MCP 下方，namespace com.mine.mio.feature.knowledge）
│   ├── flow/                        · 流程图资产列表与画布主编辑器；入口在设置页功能配置。
│       ├── build.gradle.kts        · [构建配置·不展开]（依赖 core:model/domain/designsystem；knowledge 同款模板）
│       ├── AndroidManifest.xml     · 模块清单（空壳）
│       ├── src/main/
│           ├── java/com/mine/mio/feature/flow/
│           │   ├── FlowListUiState.kt · 列表页状态（flows + 创建弹窗草稿 canCreate + 删除目标）
│           │   ├── FlowListViewModel.kt · 列表 VM（repo.flows 流；onCreateConfirm 建空图 id = UUID v4；删除经确认弹窗〔死引用由消费方读侧过滤〕）
│           │   ├── FlowList.kt · 流程图页签的列表、空态、新建弹窗和删除确认，列表末端避让底部页签。
│           │   ├── FlowEditorViewModel.kt · 编辑状态与保存，支持节点增删、拖动落位、端口连线和特殊卡位置。
│           │   ├── FlowEditorScreen.kt · 编辑页（SettingsTabsPage 双页签〔语音页同款底部公共骨架〕：**流程图 = 画布** + **设置 = 名称/描述**〔滚动体 bottom 让位 segmentTabClearance〕；画布回调接配置/删除/连线弹窗；Preview 带画布样图）
│           │   ├── component/
│           │   │   ├── FlowCanvas.kt · 流程画布的拖卡、平移、缩放和连接手势装配。卡片、端口、连线共用在飞坐标。
│           │   │   ├── FlowEdgeLayer.kt · 绘制带箭头的圆角正交连线、拖线预览，并将标签居中放在路径锚点。
│           │   │   ├── FlowCanvasParts.kt · 普通节点、起点和终点卡片、连线标签、特殊卡位置及尺寸。
│           │   │   ├── FlowCanvasConnection.kt · 屏幕尺度下的端口命中、连线手势、预览吸附和提交。
│           │   │   ├── FlowCanvasPorts.kt · 共用端口几何、可用状态与端口绘制。
│           │   │   ├── FlowEdgeRouting.kt · 正向圆角路径、反向右侧绕行与标签锚点。
│           │   │   ├── FlowActionSheet.kt · 三点动作弹层（委托公共 EntityActionSheet：删除 destructive + 首字头像——全项目唯一标准，知识库同款）
│           │   │   ├── FlowCreateDialog.kt · 新建弹窗（单字段名称，空名禁确认）
│           │   │   ├── FlowNodeDialog.kt · 节点编辑：分区表单与并行信息组；子任务编辑切换显示，保留节点草稿。
│           │   │   ├── FlowParallelSettings.kt · 并行组右侧开关、实际任务计数与卡片列表；默认两个、手动添加至八个。
│           │   │   ├── FlowPresetField.kt · 节点与子任务共用的预设绑定行，轻点选实际预设，长按清空后沿用会话预设。
│           │   │   ├── FlowInfoTaskDialog.kt · 信息任务编辑：名称、提取指令、预设、右侧工具开关；至少保留两个任务。
│           │   │   └── FlowEdgeDialog.kt · 连线编辑弹窗（起点 chip〔FLOW_START + 节点，无终点伪节点〕/终点 chip〔节点 + **「最终输出」**〕/路由标签字段〔终点 = 最终输出时隐藏，改显终局说明〕；防自环 + START→END 空图守卫）
│           │   ├── di/
│           │   │   └── FlowModule.kt · feature 装配（两 VM viewModelOf；app 壳 includes 汇聚）
│           │   └── navigation/
│           │       └── FlowRoute.kt · 流程图列表恢复路由及携带流程图 ID 的画布编辑路由。
│           └── res/values/strings.xml · 流程图列表、编辑、端口与节点配置文案。
│       ├── src/test/              · 本地几何和 Compose 交互测试
│           └── java/com/mine/mio/feature/flow/component/
│               ├── FlowCanvasJitterTest.kt · 校验节点水平微移时的标签、反向走廊与无连线卡片几何稳定性。
│               ├── FlowEdgeRoutingTest.kt · 校验正向路径中点、右侧绕行和实际卡片尺寸。
│               └── FlowCanvasPortsTest.kt · 本地 Compose 验证端口命中、连续点按、拖线吸附、取消与缩放。
│       ├── build.gradle.kts        · [构建配置·不展开]（依赖 core:model/domain/designsystem；SAF 导入走传递 activity-compose，同 assistant 先例；JVM 单测 jupiter 三件套——边路由几何测试，2026-11-13）
│       ├── AndroidManifest.xml     · 模块清单（空壳）
│       ├── src/main/
│           ├── java/com/mine/mio/feature/knowledge/
│           │   ├── KnowledgeBaseUiState.kt · 列表页状态（KnowledgeSummary = 库 + 文档数/索引中数/失败数聚合（索引中 = INDEXING+PENDING）+ 创建弹窗草稿 canCreate + 删除目标）
│           │   ├── KnowledgeBaseViewModel.kt · 列表 VM（knowledgeBases 流 flatMapLatest + 逐库 documents 流 combine 聚合计数（空表守卫）；onCreateConfirm 建库 id = 纯 UUID v4（档 B 统一，2026-10-10）；删除经确认弹窗（级联提示文档数））
│           │   ├── KnowledgeBaseScreen.kt · 知识库列表页薄壳（SettingsPage 骨架（contentScrollable 随列表空否）+ 右上角加号 → 创建弹窗 + 空态 = 公共 EmptyStateHint 双轴居中 + 卡片三点 → 动作弹层（KnowledgeActionSheet，menuFor 局部态；删除转公共 ConfirmDeleteDialog 确认〔明示库名+文档数〕）+ knowledgeSummaryText 摘要私有助手；列表体 = KnowledgeBaseList、新建/删除两弹窗 = KnowledgeBaseDialogs（component/)）
│           │   ├── KnowledgeDetailUiState.kt · 详情页状态（名称/嵌入模型/排序模型/topK/阈值/向量维度草稿 + 两 TAB 选中 + 文档列表 + 陈旧块数 + 模型选择弹层枚举 EMBEDDING/RERANK + 按 ModelType 过滤派生）
│           │   ├── KnowledgeDetailViewModel.kt · 订阅文档状态，保存库配置，处理导入、重命名、重试、重建及删除。
│           │   ├── KnowledgeDetailScreen.kt · SettingsTabsPage 承载文件和配置。文件页顶栏支持多选导入，点文件行交由导航打开原文。
│           │   ├── KnowledgeDocumentScreen.kt · 全屏只读原文页，复用 AdvancedEditorPage。
│           │   ├── KnowledgeDocumentViewModel.kt · 读取原文并建立编辑器文档，持有加载与错误状态。
│           │   ├── component/      · 知识库私有子组件
│           │   │   ├── KnowledgeCreateDialog.kt · 创建库弹窗（名称 EditorTextField + 创建/取消，提供商同款；KnowledgeDeleteDialog 已删——删除确认改走公共 ConfirmDeleteDialog，摘要助手移入 KnowledgeBaseScreen）
│           │   │   ├── KnowledgeActionSheet.kt · 知识库列表三点动作弹层（委托公共 EntityActionSheet 全项目唯一标准：删除 destructive 转确认弹窗、首字头像头）
│           │   │   ├── KnowledgeFilesTab.kt · EntityCard 文件列表、索引状态与重建入口。管理重命名和删除确认。
│           │   │   ├── KnowledgeDocumentMenu.kt · 文档三点锚定菜单，含重命名、按需重试及删除。
│           │   │   ├── KnowledgeConfigTab.kt · 配置页签。名称、模型分组、检索滑条和向量维度。嵌入与排序共用一个 CardGroup，每项含标题、副标题和 ModelCapsule，点击打开类型对应的锚定菜单，排序可清除。
│           │   │   └── ImportFileReader.kt · SAF 导入读取器（internal：importMimeTypes 白名单 text/plain·markdown·text/*·docx + DISPLAY_NAME 查询（回落 lastPathSegment）+ getType ?: text/plain + readBytes → ImportFile(name,mime,bytes)，失败静默 null；ImportFile 为普通类避 ByteArray data class 警告）
│           │   ├── navigation/KnowledgeRoute.kt · 知识库列表、详情、文档原文路由。
│           │   └── di/KnowledgeModule.kt · 装配知识库列表、详情和原文 ViewModel。
│           └── res/values/strings.xml · 知识库列表、创建、删除、文件状态和配置文案。
│       └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│           └── java/com/mine/mio/feature/knowledge/
│               ├── KnowledgeBaseViewModelTest.kt · 知识库列表 VM 单测 5 例：空列表 combine 守卫不挂 / 文档四态计数（docCount·indexingCount·failedCount）/ 空白名拦截弹窗保持 / 合法创建 trim+UUID v4+createdAt+弹窗复位 / 删除确认清目标
│               └── KnowledgeDetailViewModelTest.kt · 知识库详情 VM 单测 6 例（虚拟时钟 300ms 防抖，299/301 越排他边界法 + advanceUntilIdle 收尾）：load 灌配置六项+docs 流+staleCount / kb 缺省默认整对象 / topK 取整钳位（0.4→1·25.6→20·10.4→10）/ 维度滤非数字与 persist null 语义 / 防抖合并 + 切页签先冲不双写 / 空名保原名 + 模型槽立即落库
│   ├── workenv/                     · 工作环境（M1 文件面管理两页：多区 CRUD + 文件浏览/预览/导入/导出 + 能力档案；AI 侧八件套工具住 core:workenv，本 feature 只吃 domain 两接口**不依赖 core:workenv**；入口 = 设置页「功能配置」知识库下方（T8 接线）；**M4：容器层 UI（容器列表页/信息页/绑定选择器/添加弹窗）已整体删除**——容器归工作区（详情「配置」页签纯安装形态，一个工作区一个容器），本 feature 不再有容器子页，namespace com.mine.mio.feature.workenv）
│       ├── build.gradle.kts        · [构建配置·不展开]（依赖 core:model/domain/designsystem；SAF 导入导出走传递 activity-compose，同 knowledge 先例）
│       ├── AndroidManifest.xml     · 模块清单（空壳）
│       ├── src/main/
│           ├── java/com/mine/mio/feature/workenv/
│           │   ├── WorkEnvUiState.kt · 工作区列表状态（工作区与体量快照、新建草稿、删除目标）
│           │   ├── WorkEnvViewModel.kt · 列表 VM（workEnvs 流 flatMapLatest + 逐区 stats 快照 combine（空列表守卫防 combine 空参）；创建 id=UUID 仓库内铸；删除经确认弹窗明示名+文件数）
│           │   ├── WorkEnvScreen.kt · 工作环境列表页薄壳（SettingsPage 骨架（contentScrollable 随列表空否）+ 顶栏**加号 → 创建弹窗**〔M4 已删「容器」图标入口〕+ 空态 EmptyStateHint 双轴居中 + EntityCard 副题「N 个文件 · 大小」、三点 → 动作弹层（WorkEnvActionSheet，menuFor 局部态，删除转确认——**删整区唯一入口**）；列表体 = WorkEnvList 私有件、弹层+两弹窗在 component/WorkEnvListDialogs；@Preview 空/列表两枚）
│           │   ├── WorkEnvDetailUiState.kt · 详情页状态（名称草稿/两 TAB〔配置/文件〕/currentPath + breadcrumb 派生 getter〔atContainerRoot = 左圆「返回上一级」禁用判据〕/条目列表/stats/能力档案/预览弹层 WorkEnvPreview/删文件目标 + 一次性失败提示 errorText（@StringRes，null = 无，含新建条目失败））
│           │   ├── WorkEnvDetailViewModel.kt · 详情 VM（load 回填 meta；能力档案独立并发取（suspend+IO）；改名 300ms 防抖〔名称框住配置页签〕、切 TAB 先 saveNow；下钻/面包屑回跳/**onNavigateUp 返回上一级（面包屑去尾，容器根不动）**/**onCreateEntry 新建文件/目录落位当前目录（失败塞 errorText）**/512K 截断预览；SAF 多选导入计数；两段式导出：pendingExportBytes 住 VM、writePendingExport 取走即清且三处写入失败各落日志；读/列/删/新建失败塞 errorText + onErrorShown() 清位）
│           │   │   ├── WorkEnvContainerController.kt · 处理镜像安装、重装、卸载和容器错误显示状态。
│           │   │   ├── WorkEnvBrowseController.kt · 文件动作控制器（2026-11-11 自 WorkEnvDetailViewModel 拆出守 300 行门）：目录导航（onEntryClick 下钻·预览·二进制外部打开事件 / onBreadcrumbClick 面包屑回跳 / onNavigateUp 返回上一级·容器根不动）+ onCreateEntry 新建（失败塞 errorText）/ onDeleteFileRequest·Confirm / onImportFiles SAF 导入计数 / refreshDir·refreshStats；state/update/scope 注入，对齐 Name/Container/Extension 四 controller 同款形制
│           │   ├── WorkEnvFileEditScreen.kt · **文件编辑页（2026-11-14）**：文件页点文本文件直接进本页，不再走底部预览弹层；**两条分支按文件大小分派**——可编辑档 → AdvancedEditorPage（分块可编辑 + 原子写 + 按原编码写回）、只读档（超本机可编辑上限，M1.5）→ ReadOnlyTextPage（窗口化分页读盘，整份不进内存，可看至 200MB）；三道守卫在 VM
│           │   ├── WorkEnvFileEditViewModel.kt · 文件编辑 VM：读档 → 建文档 → 编辑 → 保存（三道守卫：截断/二进制只读、超容量降只读、保存前比 size+mtime 防 AI 并发覆盖）；**M1.5 只读档走独立状态流** `readOnlyState`（与 `uiState` 互斥——混一个 state 会让「既有 document 又有 viewer」成为可能）；按页读盘 `loadReadOnlyPage` 带页号去重；**`load` 开头必须复位**（关旧窗口化源 + 清只读态，否则路由复用会拿上一文件缓存渲染新文件）
│           │   ├── WorkEnvDetailScreen.kt · 详情页薄壳（SettingsTabsPage 骨架〔提示条宿主在 app 根层 AppSnackbarRoot，骨架已无 snackbarHost 槽〕：tabs 走骨架悬浮药丸 **两页签 = 配置 / 文件**〔设置页签已整体退役，2026-11-11〕；**「导入」= 顶栏右上导入图标（Datamanage_Import）**〔仅文件页签 tab==1，与右下「新建」加号区分〕；**名称框住配置页签容器配置分区首位、顶栏标题=实体名**〔ifBlank 回落默认名〕；SAF 接线与弹层在 component/；UI 主体在 component/WorkEnvDetailContent.kt，主件留骨架 + 失败提示；@Preview 两枚随 Content 件）
│           │   ├── component/      · 工作环境私有子组件
│           │   │   ├── WorkEnvCreateDialog.kt · 创建区弹窗（名称 EditorTextField + 创建/取消，KnowledgeCreateDialog 同款）
│           │   │   ├── WorkEnvFilePreviewSheet.kt · 文本预览弹层（ModalBottomSheet：文件名 + truncated 提示条报全量大小 + 正文等宽字体 SelectionContainer 可复制、400dp 视口封顶内滚；preview=null 不渲染；@Preview）
│           │   │   ├── WorkEnvInfoSheet.kt · 详情弹层（ModalBottomSheet：标题 + 基本信息与能力档案两组 CardGroup；能力档案展示搜索引擎/ABI/Shell/Linux 镜像，检测项仅报正常或异常；含 `@Preview`）
│           │   │   ├── WorkEnvConfigTab.kt · 「配置」TAB（页签序第一位）——**名称 EditorTextField = 容器配置分区首位 item**〔原设置页签迁入，容器状态上方；单行框不在多行宿主禁令面，2026-11-11〕+ `CardGroup(title="容器配置")` + `CardGroup.item`（标题+副标题+气泡）+ **`WideCapsule`**（零自搭 Surface/圆角/私有尺寸）。气泡①「容器状态」副标题「容器镜像」= `WideCapsule` 直接显示 `image.displayName`（不再额外拼 ABI；未装/损坏 =「暂无」+ 损坏原因；装中 = 进度条）；气泡② **「绑定容器」** 副标题固定**「容器路径」**，其下 WideCapsule（未创建 = noneText「未创建」；已装 = 路径实体），未装点行 ⇒ 安装弹窗、已装长按 ⇒ 重装弹窗（无独立动作区）；@Preview 未创建/已装各一枚
│           │   │   ├── WorkEnvContainerInstallDialog.kt · 容器安装弹窗（M4）：EditorTextField 多行**实体预填**内置官方 Alpine 链接（非 placeholder，可改其他镜像链接）+ 说明文案；确认 = 后台受理下载；不校验 sha256；@Preview
│           │   │   ├── WorkEnvImportReader.kt · SAF 导入读取器（internal：任意 mime `*/*` + 分块读 20MB+1 触顶即断不吃满内存 + DISPLAY_NAME 查询（回落 lastPathSegment）→ WorkEnvImportFile(name,bytes)；三条 null 出口（打开失败/超限/读异常）各落 MineLog.w；上限常量镜像 WorkEnvLimits.IMPORT_MAX_BYTES 注「改值须两处同步」；⚠ KDoc 禁写 text/斜杠星连体（嵌套块注释吞文件））
│           │   │   ├── WorkEnvSafLaunchers.kt · SAF 导入/导出 launcher 接线（为主件守 200 行门）：OpenMultipleDocuments 多选（空回=用户取消静默；非空全读失败 → (0,0) 报失败文案）+ CreateDocument(zip) 两段式第二段；写入抛异常除报 snackbar 外落 MineLog.w；回调文案非组合位置用 context.getString
│           │   │   ├── WorkEnvDetailDialogs.kt · 详情页删除确认弹窗宿主：文件条目三点动作弹层 WorkEnvFileActionSheet（EntityActionSheet 标准：删除 destructive 转确认、纯文字头〔文件无头像语义〕）+ 删文件/目录递归 ConfirmDeleteDialog（删整区弹窗已随设置页签退役，删除整区唯一入口 = 列表页三点，2026-11-11）；为主件守 200 行门；@Preview）
│           │   │   ├── WorkEnvDetailContent.kt · 详情页骨架（配置页用 WorkEnvConfigTab，文件页用公共 FileBrowser）；底部动作随页签切换；文件页顶栏导入、底部返回上一级和新建；挂载操作弹层与公共新建弹窗
│           │   │   ├── WorkEnvExtensionSection.kt · 全文件访问开关、Android 授权入口与原生 Shell 开关
│           │   │   ├── WorkEnvExtensionController.kt · 管理工作区拓展开关与 Android 系统授权状态
│           │   │   ├── WorkEnvNameController.kt · 名称 300ms 防抖落库（从 VM 拆出守 300 行门）
│           │   │   ├── WorkEnvListDialogs.kt · 列表页弹层/弹窗宿主：三点动作弹层 WorkEnvActionSheet（EntityActionSheet 标准：删除 destructive 转确认、首字头像头）+ 起名创建 WorkEnvCreateDialog + 删除 ConfirmDeleteDialog〔明示名+文件数〕；弹窗状态全来自 WorkEnvUiState、关闭共用 onDialogDismiss，弹层 menuFor = Screen 局部态；为主件守 200 行门；@Preview 创建一枚）
│           │   ├── navigation/WorkEnvRoute.kt · WorkEnvRoute（列表·data object）+ WorkEnvDetailRoute(envId)（**M4 起只此两条**——容器列表/信息页路由随容器层删除）
│           │   └── di/WorkEnvModule.kt · workenvFeatureModule：viewModelOf(WorkEnvViewModel, WorkEnvDetailViewModel)（M4：容器两页 VM 已删）
│           └── res/values/strings.xml · 工作环境文案（workenv_*：列表/创建/删除弹窗 + 详情两 TAB〔配置/文件〕面包屑根/文件空态 + 预览截断 + **详情弹层**〔基本信息/能力档案——检测项只报「正常/不正常」〕+ 四动作圆无障碍名〔详情/导出数据/返回上一级/新建〕〔新建弹窗文案已上提公共件 common_*，2026-11-11〕 + **配置页安装态七条**〔容器标题/有/没有/未装说明/安装/重装/卸载/已装明细/下载中/解压中/损坏/操作失败〕 + 导入导出结果与失败文案）
│       └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│           └── java/com/mine/mio/feature/workenv/
│               ├── WorkEnvTestFakes.kt · 三仓库共享 fakes（FakeWorkEnvRepository / FakeLinuxEnvRepository〔状态流可推、装卸全记账 + startInstallAccepts/installError 可变〕/ FakeWorkEnvFileRepository〔createEntry 记账 CreateCall 四元 + createFail 名单〕；自 WorkEnvDetailViewModelTest 拆出守 300 硬门）
│               ├── WorkEnvViewModelTest.kt · 列表 VM 单测 5 例：空列表不挂不崩 / stats 按序合并进摘要 / 空白名拦截弹窗保持 / trim 落库 / 删除确认删目标 id 弹窗复位
│               ├── WorkEnvDetailViewModelTest.kt · 详情 VM 单测 8 例（虚拟时钟 300ms 防抖，299/+2 越排他边界法）：getById 未命中数据字段默认且短路不列目录 / 防抖静默单笔 + 切页签立即先冲 / 名字空白防抖到期零写 / readText 失败 + 消费清位 / 导入 3 中 1 败 onResult(2,1) / 导出命名与 null 回调 / 容器状态与路径投影·安装走后台受理 / 安装确认链接校验
│               ├── WorkEnvDetailBrowseTest.kt · 详情 VM 浏览面单测 3 例（2026-11-11 自 DetailViewModelTest 拆出守 300 硬门）：面包屑两级回退 / 返回上一级逐级回退根上不动 / 新建条目落位当前目录失败给一次性提示
│   ├── memory/                     · 记忆（3 级 × 2 栏四元组：级 = 隔离字段〔全局=设置页 / 助手=助手详情 / 会话=feature:chat〕，栏 = category 一等列〔用户画像=只记用户 / 综合记忆=什么都记〕，name = 平文件名即标题；每级两栏页签 + 顶栏三钮 [History/⟳/+新建（落当前栏）]；文件编辑四字段直写〔改名 = 重命名文件〕；导出已撤 UI；AI 侧 memory_* 四工具与两路沉淀住 core:memory，本 feature 只吃两接口 **不依赖 core:memory**）
│       ├── build.gradle.kts        · [构建配置·不展开]（依赖 core:model/domain/designsystem + serialization 插件〔@Serializable 路由〕，同 knowledge 模板）
│       ├── AndroidManifest.xml     · 模块清单（空壳）
│       ├── src/main/
│           ├── java/com/mine/mio/feature/memory/
│           │   ├── ScopedMemoryViewModel.kt · 按绑定范围订阅文件、处理新建/拖动排序/删除，并读写当前范围（全局/助手/会话）的记忆自动提取配置。
│           │   ├── MemoryScreen.kt · 全局记忆文件列表、自动提取配置与编辑入口。
│           │   ├── AssistantMemoryScreen.kt · 绑定助手范围的记忆文件列表与自动提取配置。
│           │   ├── SessionMemoryScreen.kt · 绑定会话范围的记忆文件列表与自动提取配置。
│           │   ├── MemoryContent.kt · 三个范围共用的文件列表与右上角自动提取配置弹层入口，提供新建、编辑、排序和删除。
│           │   ├── MemoryFileEditViewModel.kt · 编辑页 VM（load(name,category,scope,assistantId,sessionId) 五元组——scope ∈ global/assistant/**session**（#55）；UiState.key = 定位锚重命名不漂移；save 走 updateFileFields〔name→newName 重命名语义〕；**onPinnedChange（2026-11-10 常驻开关自列表行尾移入）：开关即写库 setPinned、名走定位锚、不进 saved 语义；页内删除入口已撤（删除只走列表三点）**；**seed(file) = 首帧兜底（2026-11-10）：列表页快照组合期一次种入、幂等、loaded 保持 false——装载前保存仍被拦，load() 到场以库真值接管**）
│           │   ├── MemoryFileEditScreen.kt · 编辑页（四字段〔文件名/描述/别名/正文〕+ **保存 = 标题栏右上角动作** + **常驻注入开关行（2026-11-10：正文下方 MemoryFileEditPinRow，标签 + 直接一个 Switch）** + 字节提示；三级同款整页 SettingsPage〔2026-11-05 弹窗内页 MemoryFileEditSheetPage 随弹窗链退役〕；**fallback = 列表页快照（点击瞬间随路由送入，组合期 remember 种进 VM——先于 collect，首帧即终态，对齐工具页 2026-11-06 手法）**；@Preview）
│           │   ├── component/MemorySections.kt · memoryFileItems 文件行集（EntityCard：name 即标题 + description 尾注 + 行尾**常驻开关 Switch**〔PinSwitch，注入池归属〕+ 日期；三处复用）
│           │   ├── component/MemoryTabBody.kt · 单栏身体——**整页（全局/助手）专用**（2026-10-29 会话抽离后回归本职）：空态 = weight Box 内容区**上下居中**（10-22 原版复位；10-27 曾删成「交壳」给弹窗量高让路 ⇒ 整页空态掉顶回归；弹窗自此自带渲染，量高约束不复存在）+ 非空 = 可拖拽文件列〔MemoryReorderableList，全列可拖〕；**静态卡列分支随会话抽离删除**（生产里只剩弹窗一个消费方）；入参 `category` 删除（身体不用——调用方只为取 `shown[category]` 自己算，**数据按页签可寻址**义务在调用方）
│           │   ├── component/MemoryReorderableList.kt · 全列可拖拽列表（sh.calvin.reorderable：整卡长按拖拽 + 拖拽结束一次性写回 sortOrder〔常驻与否都参与排序〕；缩放 0.95；`contentPadding` 顶端 spacingM + 底端 segmentTabClearance〔2026-10-24 补骨架规约避让，此前末卡被悬浮药丸压住〕；**onFileMore 可空 → 行尾三点（2026-11-10 删除唯一入口）；行尾常驻开关已移入编辑页（同日用户裁定）**；自 Screen 拆出守 300 行硬门）
│           │   ├── component/MemoryCreateFileDialog.kt · 新建记忆文件弹窗（两页复用：label 由调用方给〔/profile/ /world/ /user-view/ /characters/ 四前缀〕；守 Screen 200 软门拆出）
│           │   ├── component/MemoryFileActionSheet.kt · 记忆文件行三点动作弹层（委托公共 EntityActionSheet，删除动作转确认弹窗）
│           │   ├── component/MemoryExtractionSettingsSheet.kt · 当前作用域记忆自动提取配置弹层（自动提取开关 + 提取模型 + 提取预设）
│           └── navigation/MemoryRoute.kt · 四路由（MemoryRoute 全局 / AssistantMemoryRoute(assistantId) / **SessionMemoryRoute(sessionId)**〔2026-11-05 由无参改钉死会话 id——路由页离开 ChatSelection 作用域〕 / MemoryFileEditRoute(name+category+scope+assistantId+sessionId 五元组定位）
│           │   └── di/MemoryFeatureModule.kt · 注册范围记忆与文件编辑 ViewModel。
│           └── res/values/strings.xml · 记忆文件分类、新建、编辑和删除用语。
│       └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│           └── java/com/mine/mio/feature/memory/
│               ├── ScopedMemoryViewModelTest.kt · 验证范围绑定、文件管理、版本冲突和分类展示。
│               ├── ScopedMemoryExtractionSettingsTest.kt · 验证全局/助手/会话三域自动提取配置的读取、继承与回写。
│               ├── ScopedMemoryViewModelDragTest.kt · 拖拽契约单测（对齐 ProviderViewModel：**非常驻项**连续换位同步累积在 dragOrder 自身不回读派生流并全量写回 / 拖拽中仓库回流被闸门挡住 / 无换位松手零写库不误吞回流；常驻开关用例已随开关移入编辑页退役〔2026-11-10〕）
│               ├── ScopedMemoryTestFakes.kt · VM 测试假件（FakeMemoryRepository〔filesFlow 记域 + get/write/delete 记账 + reorder 记账；setPinned 随 VM 侧退役改空实现〕+ FakeSessionRepo〔沉淀会话两查询口记域 + emit 注入〕+ FakeScheduler〔statusFlow/organize 记域〕）
│               └── MemoryFileEditViewModelTest.kt · 记忆文件编辑 VM 单测：文件不存在文案与已载不重查 / 装载（aliases joinToString(", ")、bytes、key）/ category·scope 解析 / 别名分词 "a, b，c,," → [a,b,c] / 改名迁移 key·saved 翻转 / 冲突·拒绝文案与 saving·loaded 守卫 / **常驻开关三例（2026-11-10：即写库走定位锚钉路由域不进 saved 语义；未 loaded 拦截；load·seed 回填 pinned）** / **seed 种入快照但 loaded 保持 false 且保存被拦 / seed 幂等且 load 到场以库真值接管（2026-11-10）**
│   ├── skill/                     · 技能管理（设置→功能配置：知识库下方、记忆上方；#72 M6；namespace com.mine.mio.feature.skill）
│       ├── build.gradle.kts         · [构建配置·不展开]（knowledge 模板同款：core:model/domain/designsystem + Compose/lifecycle/navigation3/coroutines/serialization/Koin；jupiter 三件套 + coroutines-test）
│       ├── AndroidManifest.xml     · 模块清单（空壳）
│       └── src/
│           ├── main/
│           │   ├── java/com/mine/mio/feature/skill/
│           │   │   ├── SkillListScreen.kt · 列表页薄壳（SettingsPage + **右上角加号 → 新建技能弹窗**；EntityCard 列〔副题 = 描述 · N 个文件〕+ 三点 → EntityActionSheet 删除 → ConfirmDeleteDialog；空态 EmptyStateHint；@Preview 双帧）
│           │   │   ├── SkillListViewModel.kt · 列表页 VM（扫描刷新制：init refresh + 每操作后重扫——文件系统即真相无流可订；弹窗态独立持有；**创建只收名称、失败回 errorMessage**）
│           │   │   ├── SkillListUiState.kt · 列表 UiState（summaries + loading + 创建弹窗三件 + deleteTarget + error；canCreate = 名非空）
│           │   │   ├── SkillDetailScreen.kt · 技能文件详情（公共 FileBrowser 与 NewEntryDialog、文件编辑入口、条目删除菜单和确认弹窗）
│           │   │   ├── SkillDetailViewModel.kt · 目录加载与面包屑回跳、文件条目增删与刷新；技能根新建 SKILL.md 时预填模板
│           │   │   ├── SkillDetailUiState.kt · 当前目录、派生面包屑、文件列表、加载状态、错误和待删除条目
│           │   │   ├── SkillFileEditScreen.kt · 文件编辑页（**直用 CursorFollowTextField（角色卡 CardField 同款）min 3 → 随内容长高 max 6、到顶框内滚——行数区间对齐角色卡描述字段，2026-11-10 用户拍板 3-6**；+ **右上角保存** + 错误/已保存内联回显；超 1MB 文件只读错误）
│           │   │   ├── SkillFileEditViewModel.kt · 编辑页 VM（load 一次 → onContentChange → save 直写；saved/error 态）
│           │   │   ├── component/SkillCreateDialog.kt · 新建技能弹窗（**仅名称输入**——名称 = 目录名，SKILL.md 与附属文件在详情页自建〔2026-11-10 用户裁定〕）
│           │   │   ├── navigation/SkillRoute.kt · 三路由（SkillRoute 列表 / SkillDetailRoute(skillName) / SkillFileEditRoute(skillName+relPath)）
│           │   │   └── di/SkillFeatureModule.kt · skillFeatureModule：viewModelOf 三 VM
│           │   └── res/values/strings.xml · 技能文案（skill_*：标题/空态/摘要行/新建技能弹窗/删除确认×2/详情页「新建」钮与路径行/编辑页三键；详情页新建弹窗文案已随 SkillCreateEntryDialog 退役上提公共件，2026-11-11）
│           └── src/test/
│               └── java/com/mine/mio/feature/skill/
│                   ├── SkillListViewModelTest.kt · 列表 VM 契约 3 例（创建弹窗状态机全链〔只名称〕 / 创建失败回错误不关弹窗 / dismiss 复位 + 删除确认后重扫；FakeRepo 内存态）
│                   └── SkillDetailViewModelTest.kt · 详情 VM 单测（面包屑回跳、新建文件和模板、新建文件夹刷新与空目录加载结束、删除刷新）
│   ├── datamanage/                 · 数据管理（设置→应用数据第二行；导出/导入单页 + 口令/预览/进度/重启；namespace com.mine.mio.feature.datamanage；SAF 两段式，VM 只收流不持 Uri）
│       ├── build.gradle.kts         · [构建配置·不展开]（依赖 core:model/domain/designsystem + Compose/activity-compose/lifecycle/navigation3/coroutines/serialization/Koin）
│       ├── AndroidManifest.xml      · 声明 `RestartActivity`：`:restart` 独立进程 / exported=false / 不透明主题 / 独立 taskAffinity
│       ├── src/main/
│           ├── java/com/mine/mio/feature/datamanage/
│           │   ├── DataManageUiState.kt · 导出与恢复的模式、进度、估算、预览和操作提示。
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
│           └── java/com/mine/mio/feature/datamanage/
│               └── DataManageViewModelTest.kt · 覆盖备份估算、错误、导入预览、取消操作及一次性提示。
│   ├── pets/                       · 桌宠设置、全局悬浮窗、任务收发和语音交互。
│   │   ├── build.gradle.kts         · 桌宠 Android Library 配置。
│   │   ├── src/main/AndroidManifest.xml · 模块清单。
│   │   ├── src/main/java/com/mine/mio/feature/pets/
│   │   │   ├── PetsRoute.kt · 桌宠页签启停、权限申请与授权返回。
│   │   │   ├── PetsScreen.kt · 状态栏避让、桌宠设置入口和启停控制。
│   │   │   ├── PetConfiguration.kt · 汇总绑定、会话和模型目录，协调模型导入、选用与删除。
│   │   │   ├── PetInteraction.kt · 独立文字和语音发送、任务受理及按桌宠配置播报。
│   │   │   ├── PetProcessSessions.kt · 按助手记录当前进程受理的会话。
│   │   │   ├── PetsUiState.kt · 桌宠绑定、任务和输入状态。
│   │   │   ├── PetTasks.kt · 复用会话发送，投影实际进度、队列和历史终态。
│   │   │   ├── PetTaskTrace.kt · 按运行 ID 读取轨迹并配对聊天消息、工具调用和结果。
│   │   │   ├── di/PetsModule.kt · 桌宠依赖注册。
│   │   │   ├── component/PetInteractionCards.kt · 悬浮卡片、主题和绑定目标的任务输入框。
│   │   │   ├── component/PetShortcuts.kt · 半轮盘按钮及宠物上方进度样式。
│   │   │   ├── component/PetTaskCard.kt · 平铺的近期任务列表和小窗详情切换。
│   │   │   ├── component/PetTaskTraceCard.kt · 单次任务的平铺聊天和工具结果。
│   │   │   ├── component/PetVoiceCard.kt · 录音计时、转写和语音小窗发送。
│   │   │   ├── config/PetConfigRoute.kt · 桌宠配置路由与状态收集。
│   │   │   ├── config/PetConfigScreen.kt · 绑定目标、桌宠播报与渲染分辨率设置。
│   │   │   ├── config/PetConfigViewModel.kt · 配置页状态和设置保存。
│   │   │   ├── config/PetSpeechSection.kt · 桌宠的 TTS 选择与完成后播报开关。
│   │   │   ├── models/PetModelsRoute.kt · 模型页路由和 ZIP 文件选择。
│   │   │   ├── models/PetModelsScreen.kt · 公共模型列表、选用菜单和删除确认。
│   │   │   ├── models/PetModelsViewModel.kt · 模型目录状态和导入、选用及删除操作。
│   │   │   ├── settings/PetSettingsDestination.kt · 桌宠配置页的导航键。
│   │   │   ├── overlay/PetOverlayBadge.kt · 跟随宠物锚点的透明触摸进度窗。
│   │   │   ├── overlay/PetOverlayCardWindow.kt · 局部卡片窗口、输入焦点和首帧落点确认。
│   │   │   ├── overlay/PetOverlayController.kt · 悬浮服务状态、宠物锚点和当前渲染模型。
│   │   │   ├── overlay/PetOverlayControls.kt · 半轮盘、输入窗、语音宿主和任务窗切换。
│   │   │   ├── overlay/PetOverlayDisplay.kt · 系统悬浮窗口参数与屏幕安全区域。
│   │   │   ├── overlay/PetOverlayIme.kt · 输入法目标区域、逐帧避让与首次显示时限。
│   │   │   ├── overlay/PetOverlayOwners.kt · Compose 悬浮宿主的生命周期与保存状态。
│   │   │   ├── overlay/PetOverlayPlacement.kt · 半轮盘、卡片落点和输入窗位置保留。
│   │   │   ├── overlay/PetOverlayService.kt · 后台悬浮窗前台服务、权限撤销监听与窗口挂载。
│   │   │   ├── overlay/PetOverlayWindow.kt · 后台悬浮窗渲染视图、轮廓拖动与窗外注视。
│   │   │   ├── overlay/PetPanelActivity.kt · 后台悬浮窗录音、原位转写发送与文字输入兼容入口的局部 Activity。
│   │   │   ├── inapp/InAppPetOverlay.kt · 应用内最高级图层桌宠容器，含全屏无感注视与轮廓穿透。
│   │   │   ├── inapp/InAppPetSurface.kt · 应用内 Live2D 表面托管、轮廓命中拖动与状态徽标。
│   │   │   ├── inapp/InAppPetControls.kt · 应用内半轮盘、输入窗、原位录音与任务面板。
│   │   │   ├── runtime/PetForegroundTracker.kt · 追踪 MainActivity 前后台、窗口焦点与离场时机。
│   │   │   ├── runtime/PetHostMode.kt · 双宿主目标求解与防闪现交接状态机。
│   │   │   ├── runtime/PetPositionStore.kt · 屏幕物理坐标持久化、显示区域与息屏监听。
│   │   │   ├── runtime/PetRuntime.kt · 进程级桌宠双宿主运行时总控，协调前后台无缝切换。
│   │   │   ├── model/PetModel.kt · 模型描述和包内资源校验。
│   │   │   ├── model/PetModelStore.kt · 安装、列举、读取和删除用户导入的模型。
│   │   │   ├── model/PetZip.kt · 有界解压单模型 ZIP。
│   │   │   ├── model/PetEnvelope.kt · 10-float 动作包络与静止本体双框求解及缓存。
│   │   │   ├── model/PetMotionMapper.kt · 裸模型动作与表情声明幂等补全。
│   │   │   ├── model/PetGaze.kt · 屏幕坐标到 Live2D 注视方向的纯函数换算。
│   │   │   ├── model/PetMotionScheduler.kt · 站桩定时随机动作、渐进回正、物理与口型驱动。
│   │   │   ├── model/PetEgl.kt · 持久化 EGL 上下文、停泊 Pbuffer 与热替换窗口表面。
│   │   │   ├── model/PetGlSession.kt · 进程唯一单线程 Live2D 渲染会话，跨宿主零重载切换。
│   │   │   └── model/PetHostTextureView.kt · 应用内与悬浮窗共用的轻量 Live2D 渲染视图。
│   │   └── src/test/java/com/mine/mio/feature/pets/
│   │       ├── PetBindingTest.kt · 验证固定会话、进程内助手会话、草稿和录音追加。
│   │       ├── PetTasksTest.kt · 验证发送目标、结果归属、实时进度及排队投影。
│   │       ├── PetTaskTraceTest.kt · 验证运行隔离、轨迹顺序、去重及保存消息回读。
│   │       ├── PetSetupTest.kt · 验证绑定目标、当前模型、授权返回及启停状态。
│   │       ├── model/PetArchiveTest.kt · 验证 ZIP 路径、模型定位、删除和口型映射。
│   │       ├── model/PetEnvelopeAndGazeTest.kt · 验证动作包络双框、缓存失效、注视方向与分辨率缩放。
│   │       ├── runtime/PetHostModeTest.kt · 验证双开关宿主路由、离场时机与零闪现交接。
│   │       └── overlay/PetOverlayPlacementTest.kt · 验证四角菜单、紧凑排列、输入首帧与键盘避让。
│   ├── home/                        · 主页、桌宠、创作库与设置共用的导航容器。
│       ├── build.gradle.kts        · [构建配置·不展开]（依赖 core:model/domain/designsystem + androidx.activity.compose 供 BackHandler）
│       ├── AndroidManifest.xml     · 模块清单（空壳）
│       └── src/main/
│           ├── java/com/mine/mio/feature/home/
│           │   ├── HomeUiState.kt   · 主页状态（时间范围/趋势指标/窗口/排行维度切换状态 + 持久账本 `UsageStats` + 客户端活跃档案 + 当前节点身份）。
│           │   ├── HomeViewModel.kt · 主页 VM（订阅 `UsageStatsRepository.observe()`、`ClientActivityRepository.stats` 与 `ServerNodesController.activeState`，支持本地/远端节点热切换自动更新）。
│           │   ├── HomeTab.kt      · 主页、桌宠、创作库、设置的页签及转场顺序。
│           │   ├── HomeScreen.kt   · 内容区切换页签、注入 `LocalTopLevelGlassBackdrop` 并切页清焦点，共用悬浮底栏；app 注入桌宠、创作库及设置。非主页按返回先回主页。
│           │   ├── HomeDimens.kt    · 悬浮底栏高 60dp 与底边距 14dp，合计 74dp；页签用此值计算末端内衬。
│           │   ├── component/       · 主页私有子组件（§1 两次法则：暂无第二消费方，不上提 designsystem）
│           │   │   ├── HomeDashboard.kt · 主页页签内容：套公共 `TopLevelPage`（右侧节点状态胶囊）+ 微光骨架 + 四段式看板。
│           │   │   ├── HomeStatsPanel.kt · 顶部时间范围切换（今日/7天/30天/累计）、输入/输出/缓存拆分 Token 主卡与消息/请求/均速指标栏。
│           │   │   ├── HomeDailyChartCard.kt · 纯 Canvas 每日趋势柱状图（7天/30天 × Token/消息，点击柱子查看当日精确值）。
│           │   │   ├── HomeBreakdownCard.kt · 卡内切换「按助手 / 按模型 ID（wireId）」占比排行与 Top 5 展开。
│           │   │   ├── HomeAppInfoCard.kt · 应用与节点概况卡（使用天数、启动次数、累计会话、助手与模型数及累计耗时）。
│           │   │   ├── HomeBottomBar.kt · 圆角悬浮全条底栏：普通模式内置与 `SegmentTabRow` 同款的 `surfaceBright` 连续滑动选中胶囊 + 图标色插值 + 中央主色回聊天圆钮；玻璃模式分派 `HomeBottomBarGlass`。
│           │   │   ├── HomeBottomBarGlass.kt · Home 底栏液态玻璃三层实现（底座+落点光晕 / `alpha=0` 主色图标采样层 / `rememberCombinedBackdrop` 顶层水滴折射透镜，共用 `rememberGlassLensLift` 与 `homeBarSlotGesture`，绝不瞬移）。
│           │   │   └── HomeBottomBarMotion.kt · Home 底栏普通/玻璃双模式共用的 5 槽映射、连续滑块状态机与 `touchSlop` 弹簧拖拽手势。
│           │   ├── navigation/HomeRoute.kt · HomeRoute（data object，主页路由；进出场 = nav3 一等路由页 SinglePane，⚠ 不可再当覆盖层渲染——同路由双用即「Key HomeRoute was used multiple times」崩溃；缩放/淡入由 app 壳 HomeZoomPane 按本页在场度演：自胶囊锚点 0.72 长出 + 快速淡入、离场镜像回放，锚点由 chat 胶囊经 LocalHomeZoomAnchor 上报）
│           │   └── di/HomeModule.kt · homeModule：viewModelOf(HomeViewModel)（VM 的仓库构造参数由 Koin 自动解析，仓库注册在 RepositoryModule）
│           └── res/values/strings.xml · 主页文案（home_tab_*：主页/新建/设置 + home_title「Mio」品牌标题（translatable=false）+ home_stats_*：今日用量/tokens/累计/今日消息/累计消息/占位）
│   └── automation/                 · 自动化任务列表、配置表单与选择页，设有设置入口和按会话入口。
│       ├── build.gradle.kts        · [构建配置·不展开]（依赖 core:model/domain/designsystem/automation + compose bom + nav3 runtime + **kotlin.serialization 插件〔@Serializable 路由——2026-11-08 崩溃修复补配，缺它 = 划掉应用保存返回栈即 FATAL〕**；JUnit5 + useJUnitPlatform）
│       ├── src/main/
│       │   ├── java/com/mine/mio/feature/automation/
│       │   │   ├── AutomationScreen.kt · 会话自动化页和设置聚合页的自动化列表入口。
│       │   │   ├── component/AutomationListContent.kt · 自动化列表、来源徽标与任务复制和删除菜单。
│       │   │   ├── AutomationViewModel.kt · 共享规则热流、会话范围解析、任务复制和用户任务删除。
│       │   │   ├── AutomationTaskViewModel.kt · 已保存任务的配置与工具写入口，触发条件按类型更新。
│       │   │   ├── AutomationEditorViewModel.kt · 新建任务草稿、配置继承与覆盖及保存。
│       │   │   ├── AutomationTaskDetail.kt · 通过公共表单直接配置已有任务，按入口显示会话范围。
│       │   │   ├── AutomationScopeUiState.kt · 按当前目标解析范围卡的助手与会话信息。
│       │   │   ├── AutomationScopePickerScreen.kt · 助手与会话选择页、头像和选中回显。
│       │   │   ├── AutomationScopePickerViewModel.kt · 读取按助手限定的会话候选和范围提交反馈。
│       │   │   ├── AutomationScopePickerUiState.kt · 会话行的名称、活动时间与同名区分。
│       │   │   ├── component/AutomationScopeSection.kt · 范围三段选择、目标回显和本会话只读行。
│       │   │   ├── AutomationBindingsScreen.kt · 新建和已保存任务共用的资源绑定与范围跟随页。
│       │   │   ├── AutomationBindingsViewModel.kt · 任务稀疏覆盖、继承和资源候选。
│       │   │   ├── AutomationBindingsUiState.kt · 绑定页当前配置、资源候选和组候选。
│       │   │   ├── component/AutomationBindingRows.kt · 绑定行、真实资源选择和长按重置确认。
│       │   │   ├── component/AutomationExecutionSection.kt · 公共任务动作、执行类型、插入位置和结果回传。
│       │   │   ├── AutomationTriggerCard.kt · 标题右侧新建触发条件，列表提供编辑、移除和 CRON 计划时间。
│       │   │   ├── AutomationTriggerDialogs.kt · 触发参数弹窗，分派指定日期、间隔、重复日程、CRON 与轮次编辑。
│       │   │   ├── AutomationCronPreview.kt · CRON 参数弹层与下次计划时间展示。
│       │   │   ├── AutomationRecipeFields.kt · 用户输入、历史范围、子代理回传方式和定时宿主表单。
│       │   │   ├── AutomationSummary.kt · 人读摘要（executionLabel 两型 / scopeLabel / taskSummary「类型 · 范围 · 触发」——列表与详情底部共用）
│       │   │   ├── AutomationConfigSections.kt · 公共表单的标题、模型、绑定与工具配置。
│       │   │   ├── AutomationToolsScreen.kt · **2026-11-10 新** 任务工具页（详情「配置 → 工具」→ 本页）：正文经 `sections` slot 注入（app 薄壳喂 feature:tools TaskToolsBody——禁止 feature 互依赖）；开关写 task.toolGroups
│       │   │   ├── AutomationDraftToolsScreen.kt · 新建任务草稿的工具选择页。
│       │   │   ├── AutomationTaskEditor.kt · 通过公共表单新建任务，绑定与工具子页共享表单草稿。
│       │   │   ├── AutomationEditorFields.kt · 新建与现有任务共用的配置表单，包含范围和目标选择。
│       │   │   ├── AutomationEditorTriggerSections.kt · 新建和详情共用的触发条件编辑入口。
│       │   │   ├── AutomationSchedulePickers.kt · 一次性日期和重复日程的 Material 3 日期时间弹窗。
│       │   │   ├── AutomationTriggerForm.kt · 触发器表单纯函数：单档解析（H:mm 宽收归一；cron 由 nextMatch 实测；parseRounds 正整数）+ TriggerFormState/formStateOf/buildTriggers〔invalid 标记〕+ **TriggerKind/isEnabled/toggle〔开启就地补默认值〕/paramSummary** + triggerDescription/triggersDescription
│       │   │   ├── navigation/AutomationRoute.kt · 全局聚合页及会话自动化列表、任务表单、资源绑定、工具和范围选择路由。
│       │   │   └── di/AutomationFeatureModule.kt · 自动化列表、表单、绑定与范围选择的 ViewModel 装配。
│       │   └── res/values/strings.xml · 自动化表单、范围选择及运行设置文案。
│       └── src/test/java/com/mine/mio/feature/automation/
│           ├── AutomationEditorViewModelTest.kt · 验证新建草稿、绑定与保存。
│           ├── AutomationScopeSessionRowsTest.kt · 验证空标题、同名和会话 ID。
│           ├── AutomationTestFakes.kt · 自动化 ViewModel 的仓库测试替身。
│           ├── AutomationTriggerFormTest.kt · 验证触发方式的表单解析。
│           ├── AutomationViewModelTest.kt · 验证任务列表和详情写入。
│           └── AutomationViewModelsTest.kt · 验证自动化页面的 ViewModel 行为。
│   └── globalconfig/ · 全局默认配置入口。
│       ├── build.gradle.kts        · [构建配置·不展开]（依赖 core:model/domain/designsystem + serialization 插件〔@Serializable 路由〕；JVM 单测 jupiter 三件套 + coroutines-test）
│       ├── AndroidManifest.xml     · 模块清单（空壳）
│       ├── src/main/
│       │   ├── java/com/mine/mio/feature/globalconfig/
│       │   │   ├── GlobalConfigUiState.kt · 全局配置和各类候选资产，含流程图。
│       │   │   ├── GlobalConfigViewModel.kt · 七流三段 combine → uiState（WhileSubscribed 5s）；写口一律 copy 单键经 ConfigRepository.updateGlobal（**v2：onMemoryAutoChange/onMemoryModelSelect 两写口已退役**）（同值早退由仓库兜；世界书/正则写 listOf(id)、解绑写空列表；**onCompressModeSelect 存储派生**：切手动=触发档归零、切自动=关着落默认档 75、已开着保持原档；采样两写口已随键退役 #70 D11）；**onResetToFactory 已撤**（2026-10-27 用户令：种子即出厂默认，无重置语义）
│       │   │   ├── GlobalConfigScreen.kt · 页面薄壳（koinViewModel + 弹层开启态）
│       │   │   ├── component/
│       │   │   │   ├── GlobalConfigActions.kt · 弹层枚举（**9 项**：预设/世界书/正则/知识库/工作环境 + 压缩三弹层；**模型三项已随 2026-11-11 统一平铺菜单退役**——模型行行内锚定不进页级弹层态；采样两弹层已退役 #70 D11；**MemoryModel 弹层已随 v2 退役**）+ 动作集合（openPicker / write*；全字段默认空实现供 @Preview 与单测构造）
│       │   │   │   ├── GlobalConfigContent.kt · 全局模型配置和绑定两个页签，共用设置骨架并各自滚动。
│       │   │   │   ├── GlobalConfigSections.kt · 全局聊天模型、压缩参数及三个资源绑定分区。
│       │   │   │   ├── GlobalConfigPickerHosts.kt · 全局预设、世界书、正则、知识库和工作区选择，以及压缩参数弹层。
│       │   │   │   └── GlobalConfigChoiceDialogs.kt · 单选/多选弹层（列表 heightIn 360dp、空态 EmptyStateHint；多选在弹层内是草稿，确定才整组回写且按候选顺序）
│       │   │   ├── navigation/GlobalConfigRoute.kt · GlobalConfigRoute（@Serializable data object NavKey，无参数）
│       │   │   └── di/GlobalConfigModule.kt · globalConfigModule：viewModelOf(GlobalConfigViewModel)
│       │   └── res/values/strings.xml · 全局配置文案（global_config_*：标题/说明/四分区/13 行/值与占位/弹层标题/恢复出厂三串）
│       └── src/test/                · JVM 单测（JUnit 5；build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│           └── java/com/mine/mio/feature/globalconfig/
│               └── GlobalConfigViewModelTest.kt · VM 契约 6 例：注入方式不碰其余键 / **压缩方式枚举与触发保留三键**（2026-10-27 改版：切自动落默认档 75、切手动归零、各键单写、再次切自动回落默认档）/ 世界书与正则单绑定与长按解绑（开关两列不碰）/ 全局默认聊天模型单键独立（2026-10-27 新键）/ 同值重拨零落库（采样例已随键退役 #70 D11）
│   └── voice/                      · 云端 ASR、TTS 配置；对应提供商两个同级页签及各自的配置详情。
│       ├── build.gradle.kts        · [构建配置·不展开]（依赖 core:model/domain/designsystem + serialization 插件〔@Serializable 路由〕）
│       ├── AndroidManifest.xml     · 模块清单（空壳；不申请任何权限——录音权限与前台服务类型随录音功能落地时才加）
│       ├── src/main/
│       │   ├── java/com/mine/mio/feature/voice/
│       │   │   ├── VoiceUiState.kt · TTS / ASR 列表、模板弹层与删除确认状态，详情状态持有配置草稿
│       │   │   ├── VoiceViewModel.kt · 语音列表 VM。按方向预填模板名、地址、路径和模型，管理启用与删除。
│       │   │   ├── VoiceDetailViewModel.kt · 单条语音配置的详情 VM。保存草稿后更新名称和语音参数，包括 TTS 播放方式。
│       │   │   ├── VoiceScreen.kt · 按 VoiceKind 接入单向列表；宿主只挂一份模板、删除弹层和新建后的导航。
│       │   │   ├── GeminiVoiceField.kt · Gemini 详情的已选音色、有效状态及弹层入口。
│       │   │   ├── GeminiVoiceLibrary.kt · 按详情连接持有刷新、复刻与选用状态。
│       │   │   ├── VoiceSampleDraft.kt · 管理两段临时录音、文件导入、停止和退出清理。
│       │   │   ├── VoiceDetailScreen.kt · 按 profileId 载入语音配置并转发字段编辑与播放方式选择。
│       │   │   ├── component/VoiceContent.kt · 单个语音方向的 EntityCard 列表、空态与启用/删除菜单，不含页签导航。
│       │   │   ├── component/VoiceDetailContent.kt · 语音配置表单，按协议显示连接、模型、音色、格式与播放方式。
│       │   │   ├── component/TtsPlaybackModeField.kt · 选择整段合成或流式播放。
│       │   │   ├── component/VoiceDeleteDialog.kt · 删除确认弹窗，复用公共 ConfirmDeleteDialog
│       │   │   ├── component/GeminiVoicePickerSheet.kt · 完整展开的预置及项目音色列表、刷新和复刻入口。
│       │   │   ├── component/GeminiVoiceReplicationSheet.kt · 完整展开的复刻表单、文件选择器与录音权限入口。
│       │   │   ├── component/VoiceProtocolSheet.kt · 完整展开的语音模板底部列表，显示品牌图标、协议及默认路径。
│       │   │   ├── component/VoiceFormats.kt · 常见音频容器格式序列（mp3/wav/opus/aac/flac/pcm，顺序 = 推荐度；详情页「点一行循环切换」取它）
│       │   │   ├── navigation/VoiceDetailRoute.kt · ASR 或 TTS 单条配置的详情路由。
│       │   │   └── di/VoiceModule.kt · voiceModule：viewModelOf(VoiceViewModel / VoiceDetailViewModel)
│       │   ├── res/values/strings.xml · 语音文案（voice_*：列表/两页签/新建云配置/详情各字段/TTS 专属/删除确认）
│       │   └── src/test/java/com/mine/mio/feature/voice/
│       │       ├── VoiceViewModelTest.kt · 列表与创建逻辑测试，覆盖模板默认名、跳转、取消、启用和删除
│       │       ├── GeminiVoiceLibraryTest.kt · 音色选择、迟到响应、重复创建与远端成功后的本地恢复。
│       │       ├── VoiceSampleDraftTest.kt · 授权录音与样本分槽、导入取消与替换失败。
│       │       ├── VoiceViewModelProtocolTest.kt · 验证两方向的模板分流、默认值、DeepSeek 不填模型以及新建直达详情。
│       │       └── component/VoiceScreenLayoutTest.kt · **Compose 布局冒烟 6 例**（Robolectric/JVM，详情页 TTS/ASR/空态/载入态 + 列表页有数据/空态）：只 `setContent`+`waitForIdle`，抓布局期约束违反（双层滚动/无限高度测量）；**不点不测外观**，与 UI 禁区不冲突。有效性已验证：注回双层滚动 ⇒ 2/6 红
│
├── core/                           · ④ 横向共享层（以 `settings.gradle.kts` 为准）
│   ├── assembly/                   · 跨平台统一内核装配层（纯 JVM · java-library，零 Android/UI 依赖）
│   │   ├── build.gradle.kts        · 纯 JVM、Koin Core、OkHttp 与 JUnit5 配置
│   │   ├── src/main/java/com/mine/mio/core/assembly/
│   │   │   ├── MioCoreScopes.kt    · 统一进程级 `runtimeScope` / `ioScope` 生命周期容器与优雅停机 `shutdown()`
│   │   │   ├── OkHttpPluginNetwork.kt · 跨平台共享 `OkHttpPluginHttpClient` 与 `OkHttpPluginWebSocketClient`
│   │   │   ├── BuiltinHarnessPlugins.kt · 11 项内置管道能力的声明式 `HarnessPlugin` 目录与默认 `HarnessManifest`
│   │   │   ├── SharedAgentRuntimeModule.kt · 跨平台唯一 AgentRuntime / HarnessContext / TurnPipelineRegistry / SessionLifecycle / 后台回投 Koin 模块
│   │   │   ├── SharedPipelineSetup.kt · 声明式 `HarnessContext` 清单装配、内置与技能斜杠命令及三端共享运行时激活入口
│   │   │   ├── SharedPluginRuntimeModule.kt · 跨平台唯一 PluginManager / SkillRepository / WorkspaceTrustStore / 全套 `mio.*` 宿主 API Koin 模块
│   │   │   ├── SharedCoreServicesModule.kt · 跨平台唯一基础服务（ChatSelection/Todo/Speech/图像）与共享 `ToolCatalog` 装配模块
│   │   │   ├── SharedServerServicesModule.kt · 跨平台唯一 `MioServerServices` HTTP/SSE 服务门面装配模块
│   │   │   ├── DesktopNodeAssembly.kt · Windows/Linux 节点配置 `DesktopNodeConfig`、一句话总装配 `mioDesktopNodeModules` 与桌面托管运行时
│   │   │   ├── HeadlessPlatformStubs.kt · 无头/桌面纯 JVM 节点共享的系统权限/保活/无障碍空实现桩
│   │   │   ├── DesktopServerNodeStore.kt · 纯 JVM 桌面端加密对等节点存储（`LocalFileAesKeyCipher` AES-256-GCM 原子落盘）
│   │   │   └── DesktopNodeRuntime.kt · 桌面端正交双模式运行时门面（`EMBEDDED` 单进程 / `SERVER` `127.0.0.1` 回环与跨节点互连）、全平台默认能力集与局域网 IP 枚举
│   │   └── src/test/java/com/mine/mio/core/assembly/
│   │       ├── DesktopNodeAssemblyTest.kt · Windows（18 设备 + 17 网页/浏览器/谷歌工具）与 Linux 无头（0 设备工具）节点总装配单测
│   │       ├── HarnessManifestAssemblyTest.kt · 声明式 `HarnessManifest` 全量挂载、按 ID 裁剪与 `dispose()` 级联反注册单测
│   │       ├── LocalBackendIsolationGateTest.kt · 本机后端与远端 `Switchable*` 路由隔离门禁（递归对象图零串台扫描 + `qq_bot` 建会话与模型流端到端不串台）
│   │       └── NodeRuntimeMatrixE2eTest.kt · 2×2 平台×模式正交矩阵、加密节点存储与 Windows↔Android 真实 HTTP/SSE 双向互连端到端实测
│   ├── browser-core/ · 跨平台浏览器核心与无头 Chromium CDP 引擎（纯 JVM · java-library）
│   │   ├── build.gradle.kts · 纯 JVM、OkHttp WebSocket、Serialization 与 JUnit5 配置
│   │   ├── src/main/resources/browser/browser-content.js · 表格、长单元格与 JSON 正文的分页采集（Android/CDP 共用单源）
│   │   ├── src/main/resources/browser/browser-frames.js · iframe 文档绑定、嵌套控件编号与逐层定位
│   │   ├── src/main/resources/browser/browser-use.js · 文档内控件编号、命中检测、目标指认和网页动作
│   │   ├── src/main/java/com/mine/mio/core/browser/
│   │   │   ├── BrowserActionTools.kt · browser_act（含 Playwright locator）、browser_touch、browser_eval、browser_cookies
│   │   │   ├── BrowserBackend.kt · 跨平台 `BrowserBackend` 端口与 `BrowserBackendRouter`（按 `HostPlatform` 分流）
│   │   │   ├── BrowserModel.kt · 共享领域模型（BrowserElement/Snapshot/TabInfo/Status/LoadFailure/Result/History/Read/Eval）
│   │   │   ├── BrowserReadTools.kt · browser_observe、browser_read、browser_screenshot、browser_wait
│   │   │   ├── BrowserSessionTools.kt · browser_session、browser_tabs、browser_open、browser_handoff
│   │   │   ├── BrowserSharedLogic.kt · `BrowserFrameRelay`、`BrowserReadScripts`、`BrowserCookieHelper`、`awaitNewBrowserText` 与 `BrowserPauseGate`
│   │   │   ├── BrowserTools.kt · 跨平台统一 Browser use 12 工具装配入口、Schema 构造与公共回执协议
│   │   │   ├── BrowserUrlAndText.kt · 地址解析、UA 清洗、JSON 辅助与 `BrowserScriptBundle`（classpath 加载与 CDP shim）
│   │   │   └── cdp/
│   │   │       ├── ManagedChromiumRuntime.kt · 跨平台 Chromium 探测（Edge/Chrome/Chromium）与 Chrome for Testing `chrome-headless-shell` 自托管下载
│   │   │       ├── CdpConnection.kt · 纯 JVM OkHttp WebSocket CDP JSON-RPC 2.0 多路复用连接
│   │   │       ├── CdpBrowserProcess.kt · 无头 Chromium 进程启停、持久 `--user-data-dir` 与进程树清理
│   │   │       ├── CdpTabBridge.kt · 单标签 CDP 隔离世界 `"MioBrowser"` 绑定、OOPIF 跨源 iframe 中继与导航/错误追踪
│   │   │       ├── CdpInputAndScreenshot.kt · CDP 键鼠事件派发与纯 JVM 截屏缩放/0..1000 网格绘制
│   │   │       ├── CdpBrowserHelpers.kt · CDP 活页深读、主世界 Promise 求值、Cookie 读写与历史采样助手
│   │   │       ├── CdpBrowserActions.kt · CDP 导航等待、页面动作（act）、历史跳转、条件等待与触控操作
│   │   │       ├── CdpBrowserBackend.kt · Windows/Linux 无头 Chromium `BrowserBackend` 完整实现
│   │   │       ├── CdpWebPageFetcher.kt · 独立临时 Target 离屏抓页（支持 SPA JS 渲染/预热重试/`Custom` 抽取及静态 HTTP 降级）
│   │   │       └── CdpGooglePlatform.kt · Windows/Linux `GooglePlatformDeps`（CDP `SOCS` Cookie + `DOM.setFileInputFiles` 识图上传）
│   │   └── src/test/java/com/mine/mio/core/browser/
│   │       ├── ManagedChromiumAndRouterTest.kt · 自托管 Chromium 探测/镜像下载/缺库诊断、脚本包与网格截屏单测
│   │       └── CdpBrowserLiveLoopbackTest.kt · 本机真实无头 Chromium CDP 12 工具链与 SPA `url_content` 回环端到端实测
│   ├── browser/ · Android WebView 浏览器适配壳（依赖 `core:browser-core`）
│   │   ├── build.gradle.kts · Android、WebKit、api `core:browser-core` 和 JVM 单测配置
│   │   ├── src/main/java/com/mine/mio/core/browser/
│   │   │   ├── AndroidBrowserBackend.kt · 实现 `BrowserBackend` 委托给 `BrowserSession`，并经 `BrowserBackendRouter` 提供 `browserTools(session, context)`
│   │   │   ├── BrowserActionObservation.kt · 点击落点、导航完成、文档稳定性与动作后观察
│   │   │   ├── BrowserBridge.kt · Android WebView 隔离脚本消息桥（复用 `BrowserScriptBundle` 与 `BrowserFrameRelay`）
│   │   │   ├── BrowserEvalAndCookies.kt · WebView 主世界 JS/Promise 求值与 MioBrowser Profile Cookie 适配
│   │   │   ├── BrowserHistoryTrace.kt · WebView 原生历史采样与 `BrowserTraceCall.record` 扩展
│   │   │   ├── BrowserInteractiveOps.kt · 等待、活页深读、截屏、按键/原生触控、JS 求值与 Cookie 会话操作
│   │   │   ├── BrowserNativeInput.kt · WebView 原生 MotionEvent（tap/double_tap/long_press/swipe）与 KeyEvent 派发
│   │   │   ├── BrowserPageNavigation.kt · WebView 历史动作、导航失效与 SPA 稳定快照确认
│   │   │   ├── BrowserReadEngine.kt · WebView 活页只读深读（复用 `BrowserReadScripts` 与 `WebGrabTextPipeline`）
│   │   │   ├── BrowserScreenshot.kt · WebView 可视区截屏（可选 0..1000 网格）与缓存滚动清理
│   │   │   ├── BrowserSession.kt · Activity 多标签浏览器会话、用户手动控制与 Agent 工具动作执行
│   │   │   ├── BrowserSessionCoordinator.kt · 多标签页生命周期、暂停门与 WebView/WebChromeClient 导航回调协调器
│   │   │   ├── BrowserSessionOps.kt · 全局实例启停/关闭、多标签池操作、增强打开与人工交接
│   │   │   ├── BrowserTabRuntime.kt · 单标签 WebView 运行时状态
│   │   │   ├── BrowserState.kt · Android `BrowserPanelState` 面板状态与观察回执适配
│   │   │   ├── BrowserTextWait.kt · WebView 桥接等待动作后新文字辅助
│   │   │   └── BrowserWebView.kt · 网页导航、独立 MioBrowser Profile、WebChromeClient 多窗口与 UA 配置
│   │   └── src/test/java/com/mine/mio/core/browser/
│   │       ├── BrowserActionObservationTest.kt · 重定向、页内导航、超时与文字证据的回归
│   │       ├── BrowserAddressAndUaTest.kt · 地址栏 URL/域名/搜索解析与 `; wv` UA 剥离单测
│   │       ├── BrowserFrameRelayTest.kt · 验证通道归属、来源、导航清理和过期动作
│   │       ├── BrowserHistoryTraceTest.kt · 诊断回执关联原始调用、历史索引及重复 URL
│   │       ├── BrowserLoadFailureTest.kt · HTTP、网络及证书失败、迟到回调与重新导航
│   │       ├── BrowserM3ToolsTest.kt · M3 统一 12 工具组、Playwright locator、坐标/按键、Cookie 脱敏与共享文本管线单测
│   │       ├── BrowserPageNavigationTest.kt · 历史导航、尾斜杠归一、SPA 稳定等待与手动交回回归
│   │       ├── BrowserSnapshotTest.kt · 筛选、来源、文档引用、表单回执与分页正文
│   │       └── BrowserTextWaitTest.kt · 初始匹配、延迟出现、超时和接管回归
│   ├── comfy/ · 工作流文档、官方节点、导入导出和执行图编译（JVM）
│   │   ├── build.gradle.kts
│   │   ├── src/main/java/com/mine/mio/core/comfy/CanvasExecution.kt
│   │   ├── src/main/java/com/mine/mio/core/comfy/ComfyNodes.kt
│   │   ├── src/main/java/com/mine/mio/core/comfy/ComfyWorkflow.kt
│   │   ├── src/main/java/com/mine/mio/core/comfy/WorkflowExport.kt
│   │   ├── src/main/java/com/mine/mio/core/comfy/WorkflowImport.kt
│   │   ├── src/test/java/com/mine/mio/core/comfy/OfficialWorkflowTest.kt
│   │   ├── src/test/java/com/mine/mio/core/comfy/WorkflowTest.kt
│   │   ├── src/test/resources/official/i2i-prompt.json
│   │   ├── src/test/resources/official/i2i-workflow.json
│   │   ├── src/test/resources/official/i2v-prompt.json
│   │   ├── src/test/resources/official/i2v-workflow.json
│   │   ├── src/test/resources/official/t2i-prompt.json
│   │   ├── src/test/resources/official/t2i-workflow.json
│   │   ├── src/test/resources/official/t2v-prompt.json
│   │   ├── src/test/resources/official/t2v-workflow.json
│   ├── comfyeditor/ · 图片和视频共用的 Compose 画布、参数与测试表单
│   │   ├── build.gradle.kts
│   │   ├── src/main/java/com/mine/mio/core/comfyeditor/ComfyArguments.kt
│   │   ├── src/main/java/com/mine/mio/core/comfyeditor/ComfyCanvas.kt
│   │   ├── src/main/java/com/mine/mio/core/comfyeditor/ComfyEditor.kt
│   │   ├── src/main/java/com/mine/mio/core/comfyeditor/ComfyInspector.kt
│   │   ├── src/main/java/com/mine/mio/core/comfyeditor/ComfyProfileEditorScreen.kt · 画布与设置双页签，顶栏放置测试与保存入口。
│   │   ├── src/main/java/com/mine/mio/core/comfyeditor/ComfyProfileDraft.kt · 配置编辑页草稿与实例节点定义。
│   │   ├── src/main/java/com/mine/mio/core/comfyeditor/ComfyGraphLayout.kt · 节点尺寸、真实端口、命中与 API 图排版。
│   │   ├── src/main/java/com/mine/mio/core/comfyeditor/ComfyNodeCard.kt · 原生节点卡、输入输出与端口标记。
│   │   ├── src/main/java/com/mine/mio/core/comfyeditor/ComfyEditorState.kt · 视口、选择、移动与连线草稿。
│   │   ├── src/test/java/com/mine/mio/core/comfyeditor/ComfyCanvasInteractionTest.kt · 端口、连线、排版与切页状态回归。
│   ├── model/                      · 领域模型（纯 Kotlin · java-library，零 Android 依赖）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── src/main/java/com/mine/mio/core/model/
│   │       ├── session/SessionEvent.kt · 会话事件信封（seq/ts/sessionId/type/payload + SessionEventDraft + SessionEventTypes 常量〔#65 M1 增 node/start·node/end·node/output 三 type——流程节点审计/重放通道〕+ TurnEndReason 三态；信封式 = 跨版本可读，见 design/功能/Agent运行时/方案.md）
│   │       ├── ColorMode.kt        · 颜色模式枚举（System/Light/Dark）
│   │       ├── CustomTheme.kt      · 自定义主题，包含生成参数与可编辑的明暗各 48 个 ARGB 色槽。
│   │       ├── CustomFontGroup.kt · 可序列化的自定义字体组，保存组 ID、名称以及英文槽和中文槽的文件路径。
│   │       ├── ThemeSettings.kt    · 主题设置模型（colorMode/themeId/dynamicColor/customThemes）
│   │       ├── StartupSnapshot.kt  · 冷启动预填快照：模型/助手/会话三指针 + restoreLastSession 开关的 SP 镜像同步读结果，供 ChatSelection 构造期首帧预填；默认全空+开关开，权威源仍 DataStore
│   │       ├── EffectSettings.kt · 头像涌动、消息动画、界面材质模式（纯色/质感/玻璃）、侧边栏与滚动回弹的特效偏好。
│   │       ├── PreferenceSettings.kt · 正文白名单 HTML、Mermaid、Markdown、公式及展示交互偏好。
│   │       ├── UserProfile.kt        · 用户档案（名称+头像+persona）；home 设置页签用户头/用户消息头部/用户资料页消费；persona = {{persona}} 宏数据源
│   │       ├── AssistantHeaderDisplay.kt · 「助手头像显示」二选一枚举（Assistant 助手 / Model 模型）
│   │       ├── SidebarMode.kt      · 「侧边栏模式」二选一枚举（Overlay 覆盖默认 / Push 挤压）
│   │       ├── SurfaceStyleMode.kt · 全局「页面材质」三选一枚举（Plain 纯色 / Texture 质感颗粒描边 / Glass 毛玻璃与液态玻璃）
│   │       ├── PageLayoutMode.kt   · 公共骨架「导航模式」二选一枚举（Simple 简洁折叠顶栏默认 / Advanced 进阶透明悬浮顶栏）
│   │       ├── FontSettings.kt    · 字体设置模型，保存已选字体组 ID 与自定义字体组列表。
│   │       ├── HostPlatform.kt     · 统一宿主平台枚举（`ANDROID` / `WINDOWS` / `LINUX`）与 JVM 平台探测、CLI 别名解析。
│   │       ├── ChatMessage.kt      · 聊天消息、角色与来源。消息记录分支版本、内容分片、模型用量与生成统计，子代理报告可携带交付轮次标记。
│   │       ├── ChatMessagePart.kt  · 消息内容块 sealed（Thinking/Text/Tool/Image/Document/Summary/Deliverable/**A2ui**）；思考块唯一来源 = 上游原生思考字段（ChatStreamEvent.ThinkingDelta），正文即正文不做推断性改写；**Thinking.signature = Claude 加密签名、Tool.toolCallId = 服务商原样调用 id（2026-10-28 B 轮，跨任务原样回传的前提：缺签名 Claude 400、缺 id 配对失败）**；**A2ui（2026-11-12 A2UI 迁入）= raw 单一真相**（哨兵标签全文，closed 由尾标签推导不落库）；Summary = 真树一等节点：所在消息 role 恒 Assistant 且唯一 part，树上插在折叠段末条之后并把后续重挂到自己名下，「折叠」只体现在读取窗口 ChainWindow；⚠ modelId 不在 part、落 message.model_id
│   │       ├── A2uiProtocol.kt    · A2UI 协议常量（哨兵开/闭标签 + v0_9 basic catalog id——单一权威；消费方 = core:a2ui / core:agent / feature:chat）
│   │       ├── ModelInfo.kt · 领域模型、模态、上下文与模型级请求参数，包括温度、Top P、最大输出、思考配置和能力设置。
│   │       ├── NativeWebSearch.kt · 模型内置搜索开关、官方能力解析、引用与报告模型
│   │       ├── WebSearch.kt · 独立搜索引擎、连接和统一结果模型
│   │       ├── Provider.kt         · 提供商（名称仅展示 + **图标精确 slug/别名匹配（无模糊）**/API 格式（**创建即定型、不可切换**）/单份 BaseUrl·Path·ApiKey 共用/启用 + ProviderType 枚举**四档**：OpenAI（/chat/completions）/ OpenAIResponses（/responses）/ Google / Claude，各带默认地址与路径；两种 OpenAI 是两套协议，仅 baseUrl 相同；**`kind: ProviderKind`（MODEL / VOICE）是显式身份**：MODEL = 聊天/嵌入/图像/重排通用提供商，VOICE = TTS/ASR 专用渠道，`allows(type)` / `modelTypes()` 是「谁挂什么模型」的单一判据；**`thinkingPassback`（2026-11-10 默认开）= 思考回传开关**：历史轮思考内容是否随请求发回（OpenAI=reasoning_content / Claude=thinking 签名块），收口在 ChatInputMapper.historyOf）
│   │       ├── Assistant.kt        · 助手模型（名称/头像/绑定模型/背景/流式/角色卡七字段〔2026-11-11 用户令裁剪：系统指令/附加信息/昵称/群聊开场白等九项已删，提示工程载体只剩预设〕/ST 绑定段（**思考已下沉到模型级，本类不再持有 thinking；采样 temperature/topP 已随 #70 D11 归模型级，本类不再持有**） + presetId + 世界书/正则开关与引用 + knowledgeBaseId 知识库软引用 + workenvId 工作环境软引用 + imageModelId 生图模型软引用（''=未绑定，2026-10-18 图片生成 M1；删模型/删提供商由 clearOrphanModelRefs 主动清空、工具查到悬空报可读错误）+ 压缩四项 compressModelId / compressTriggerPercent / compressKeepPercent / compressTargetTokens + **runMode 执行模式出厂值 / flowId 流程图软引用（#65 M0；D5：绑了图 ≠ 切流程模式）**）；⚠ compressModelId ''=未配置⇒压缩不可用、取值经 TaskModelResolver 勿直读；compressTriggerPercent 0=关闭自动；保留段**不再是配置项**，按 token 累加算（compressKeepCount 与「保留 N 条」均不存在）；compressTargetTokens 生效值只由 CompressionPlanner.effectiveTargetTokens 一处解析；压缩取值域常量十二条落本文件（触发/保留各自 MIN·MAX·STEP + OFF + 两个默认档 + 摘要目标 MIN·MAX·DEFAULT + **DEFAULT_COMPRESS_TRIGGER_PERCENT(75)**〔2026-10-27 压缩方式切「自动」的默认触发档〕）
│   │       ├── BuiltinPreset.kt · 三枚内置预设标识（默认预设 / Code / 整理记忆）与删除保护集合。
│   │       ├── RunMode.kt      · 执行模式枚举 FREE/FLOW（#65 流程编排：**Run 的执行器路由**，FREE=AgentLoop / FLOW=FlowEngine 链〔M1 已接：kernel directExecutor 分派〕；**路线唯一权威、永不从 flowId 推导**——D5 铁律，PromptMode 第 5 条的同款场景）+ `DEFAULT`=FREE（保险丝禁改）+ `ofColumn` 未知/空回退 FREE
│   │       ├── FlowGraph.kt · 可序列化流程图、节点、路由边及信息任务配置；旧节点默认不开启并行。
│   │       ├── FlowExecution.kt · 流程运行与任务快照、状态枚举。
│   │       ├── ConfigScope.kt · 主库配置的全局、助手、会话、自动化四种所有者。
│   │       ├── ThinkingConfig.kt   · 思考（推理强度）配置**模型级一份**（2026-11-01 从助手/会话下沉）：单份 = 请求体模板 + 档位表 ThinkingLevel + 选中位；renderBody 把任意 `$名称` 占位符替换为档位值（空值=null，非空=JSON 字符串·JsonPrimitive 转义），buildExtraBody 解析为 JsonObject（越界/非法 JSON/空模板容错回 null=不注入）；三份默认常量落本文件——OPENAI（`reasoning_effort: $think`，关闭("")/低/中/高）、OPENAI_RESPONSES（`reasoning.effort: $think`，默认("")/最小/低/中/高；**默认不带 summary**——`reasoning` 是非推理模型不认的参数，要思考摘要由用户自己加 `"summary":"auto"`，事件 `response.reasoning_summary_text.delta` 已接通）、GOOGLE（嵌套 `generationConfig.thinkingConfig`，thinkingLevel 默认("")/最小/低/中/高 **五档** + 字面 `includeThoughts: true` 恒发；仅 3.x+、不接 thinkingBudget；默认档不叫「关闭」因 3.1 Pro 关不掉）、CLAUDE（**adaptive 思考**：字面 `thinking:{type:"adaptive",display:"summarized"}` + `output_config.effort:$think`，**六档** 默认("")/低/中/高/极高(xhigh)/最大(max)；默认档渲染 null ⇒ 递归摘键 ⇒ 整个 output_config 被摘除 ⇒ 用模型默认强度〔多数模型 high，Opus 5.5/Haiku 5.5 为 medium〕；⚠ **绝不写旧形态** `type:enabled`+`budget_tokens`——4.7+ 收到即 400；4.5 及更早只认旧形态，按「支持最新的、老的让用户自己填」口径由用户改模板）；读取唯一入口 `ProviderType.defaultThinking()`（模型 `ModelInfo.thinking` 为 null 时回退；**不再有 Map/forType——一个模型只属一个协议**）
│   │       ├── ProviderResolution.kt · 「当前协议」解析 `providerTypeOf(modelId, models, providers)`：模型 → 归属提供商 → ProviderType（思考已模型级，不再需要它选配置；仍用于展示/兜底）；归属按 providerId 直取（providerName 只是展示字段）；返回 null = 未选/已删 ⇒ 调用方按 OpenAI 口径兜底
│   │       ├── TavernPreset.kt · ChatHistory 预设、system 消息合并设置与注入条目。
│   │       ├── WorldBook.kt        · ST 世界书（WorldBook 头 + WorldBookEntry 明细（含 caseSensitive/matchWholeWords = ST matchKeys 条目匹配选项）+ WorldInfoPosition 8 位注入点；ownerAssistantId 非 null=助手单内置书；enabled 休眠字段无 UI 不消费；对应 world_books/world_book_entries）
│   │       ├── RegexScript.kt      · ST 正则脚本（RegexScript + RegexScope 三来源 / RegexPlacement 生效位置 枚举；groupId 归属全局组；对应 regex_scripts）
│   │       ├── RegexGroup.kt       · 全局正则组（RegexGroup id/name/scriptCount；组概念仅 GLOBAL 作用域，成员走 regex_scripts.group_id，删组级联删脚本）
│   │       ├── ChatSession.kt      · 主会话与子代理的父级、出生锚、配置快照、派发来源与层级。
│   │       ├── AutomationRecipe.kt · 用户输入、三种历史范围、执行配置校验及旧模板解码。
│   │       ├── RunIntervention.kt · 主运行的阶段、步骤、消息窗口与工具组配置。
│   │       ├── Automation.kt · 自动化的动作、触发器、作用范围、执行方式和运行记录模型。
│   │       ├── SessionPermission.kt · 档位、存储状态和工具访问类别
│   │       ├── AgentConfigLayer.kt · 稀疏覆盖、字段来源及会话基线的可序列化结构。
│   │       ├── generation/VideoProfile.kt · 私有视频配置（含可编辑请求路径）及各协议的默认路径、画幅、时长与分辨率。
│   │       ├── generation/AdvancedImageProfile.kt · 高级图片配置（含可编辑请求路径）、协议默认路径与可选宽高比。
│   │       ├── generation/AdvancedImageFormat.kt · 各协议可选画幅与请求尺寸对照。
│   │       ├── generation/ImageCreationSource.kt · 作品来源、运行入口与绑定标识。
│   │       ├── SessionConfig.kt · Agent 生效配置，含模型、工具、世界书组与正则组、工作区和执行设置。
│   │       ├── SessionTimeline.kt   · 会话时间线读取结果：messages=当前选中路径 + versions=每 id→同轮全版本 id；单事务一次读返回体（同快照，杜绝版本图脏读）
│   │       ├── TimelineWindow.kt · 窗口请求与结果，记录双向分页边界和选中分支定位结果。
│   │       ├── ChatVideoInput.kt   · 阿里云与火山方舟连接模板、官方端点和模型视频能力判定、绑定 URL 的模型覆盖设置
│   │       ├── ChatStream.kt · 协议共用的补全请求、消息、工具调用与流式事件。ModelInfo.chatRequest 统一构造模型请求。
│   │       ├── TokenUsage.kt       · 补全 token 用量（输入/缓存/输出，各 provider 归一）
│   │       ├── GenerationStats.kt · 任务级生成统计、用量收集器与回复预算元数据入口。
│   │       ├── ReplyContextBudget.kt · 已报告用量对应的回复覆盖位置。
│   │       ├── McpServer.kt        · MCP 服务器模型（id/name/transport·HTTP·SSE·STDIO，默认 HTTP/url/command/args/headersJson/enabled）
│   │       ├── Tool.kt · 工具声明、审批与结果模型；结果包含正文、展示和模型图片、真实成品、交付卡及必需回执标识。
│   │       ├── RunAuthority.kt · 任务授权、委托代次与运行上下文；外部输出来源随后台续跑传递。
│   │       ├── RunOutput.kt · 完整输出成品与外部消费者归属模型，保留真实引用和生产工具名称。
│   │       ├── RunSource.kt       · 运行唤醒来源；只记录来源事实，不决定任务授权。
│   │       ├── KnowledgeBase.kt    · 知识库（RAG 形态 A：id/name + 检索配置五项——嵌入模型 id（必选软引用，""=未配置）/排序模型 id（可选，""=零调用）/topK(5)/threshold(0.5)/dimensions(null=请求体不传)；助手经 knowledgeBaseId 软引用换绑；对应 knowledge.db knowledge_base）
│   │       ├── KnowledgeDocument.kt · 文档列表元数据、索引状态和失败原因。
│   │       ├── KnowledgeSearchHit.kt · 检索命中（chunkId/docName/text/score，一次 search_knowledge 的一条结果）+ RerankHit（/rerank 精排单条：index 对应送排下标 + relevanceScore 降序取 topN）+ KnowledgeSearchResult（命中+诊断统计 embeddedCount/candidateCount/bestScore，空表时工具层三分：无已向量块/全部陈旧/低于阈值）
│   │       ├── WorkEnv.kt          · 工作环境领域模型：WorkEnv / WorkEnvFileEntry / WorkEnvStats / WorkEnvFileText（含检测编码）/ WorkEnvCapability（abi/ripgrep/toybox/detail/proot/rootfsStatus）与读取上限常量 WORKENV_READ_MAX_BYTES=512K
│   │       ├── text/TextEncoding.kt · 文本编码枚举（UTF-8 / UTF-8 BOM / UTF-16 LE·BE / **无 BOM 的 UTF-16 LE·BE** / GB18030 / Latin-1 兜底）：**编码 ≠ 文件格式**（格式决定怎么染色，编码决定字节怎么翻译）；带 BOM 与无 BOM 必须是**两个档位**（合用会白跳 2 字节吃字、保存时凭空插 BOM）；住 model 是因为 core:workenv（读写文件）与 core:editor 共用，而 workenv 不能反向依赖带 Compose 的编辑器模块
│   │       ├── text/TextCodec.kt    · 编码检测与编解码（纯 Kotlin/JVM 零 Android，JVM 单测直跑）：检测顺序 = BOM → **无 BOM UTF-16（必须先于 UTF-8 判，NUL 在 UTF-8 里也合法，顺序错了 UTF-16 会被当 UTF-8 = 显示夹 NUL 乱码且保存毁文件）** → 严格 UTF-8 → GB18030 候选 → Latin-1 兜底；**decode/encode 必须可往返逐字节还原**（编码判错不是显示问题，是永久毁数据——GBK 文件被当 UTF-8 存回去就没救了）；BOM 跳字节一律取 `TextEncoding.bomSkip`（decode 与 decodeStream 同源，不两处漂移）；大文件走 `decodeStream` 不落地整份 ByteArray；`charsetFor` 单点收口（窗口化读取共用）；回归门 = :core:model:test TextCodecTest 16 例
│   │       ├── NodeFile.kt          · 统一节点文件协议模型（`NodeFileStat` / `NodeFileText` / `StoredDocument`）。
│   │       ├── text/FileWindowedTextSource.kt · 公共稀疏索引窗口化文件文本源（本机工作区与远端缓存共用，支持 200MB 大文件按行随机读）。
│   │       ├── text/WindowedTextSource.kt · **窗口化文本源接口（M1.5）**：totalBytes / encodingName / lineCount + `readLines(from,to)`（越界自动收窄、**不抛异常**）；实现方在 core:workenv（要 File IO）、消费方在 core:editor（要渲染），接口住 model 让两边都不反向依赖对方
│   │       ├── WorkEnvExtension.kt · **M6 工作区拓展领域视图**（global 全文件权限意图 / nativeShell 危险开关 / treeUri SAF / path 子集真实路径；`enabled = global || path`）
│   │       ├── LinuxEnv.kt         · 容器登记信息、镜像元数据，以及下载安装与运行状态。
│   │       ├── Memory.kt          · 三层记忆文件、范围、场景卡、来源和版本校验模型。
│   │       ├── Skill.kt           · 技能域模型（#72 M6）：SkillSummary（name=目录名 + description 来自 frontmatter + fileCount 递归计数 + hasSkillMd + lastModifiedMillis）+ SkillFileEntry（relPath 相对技能根正斜杠/name/isDir/sizeBytes——详情页目录级浏览条目）；存储 = 文件系统即真相（filesDir/skills），无 Room
│   │       ├── TodoList.kt         · 任务清单条目、三种状态及优先级模型
│   │       ├── Goal.kt             · 会话目标正文、状态、续跑预算及完成时间
│   │       ├── Schedule.kt         · ScheduleKind 定义一次、每天、每周和 cron 四种调度周期。
│   │       ├── StorageStats.kt     · 数据占用快照（文本字节/图片·文件磁盘大小 + AssistantUsage 每助手聚合）；⚠ textCharCount 口径 = Unicode 码点（SQLite LENGTH 语义，astral 字符计 1）
│   │       ├── UsageStats.kt       · 主页统计快照（今日/累计 token + 今日/累计用户消息数；一次性聚合非实时流，Long 防溢出）；token=SUM(prompt)+SUM(completion) 且 cached 不并入、不按 is_selected 过滤；消息数只算 role 用户且 is_selected；权威定义 → design/功能/主页统计/方案.md §4
│   │       ├── GeminiPrebuiltVoices.kt · Gemini TTS 标准预置名称目录。
│   │       ├── PetSettings.kt     · 桌宠目标、模型、分辨率与独立的播报设置。
│   │       ├── VoiceProfile.kt     · 语音配置领域视图，按方向解析有效连接、模型及流式播放方式。
│   │       ├── VoiceProtocol.kt    · 按语音方向声明端点与默认模型。支持流式播放的协议声明 PCM 格式。
│   │       ├── Pcm16Format.kt · 原始 PCM 的采样率、声道数和每帧字节数。
│   │       ├── cache/WeightedLruCache.kt · 纯 Kotlin 条数与加权字节双预算、替换扣重和循环逐出。
│   │       ├── cache/SynchronizedLruCache.kt · 纯 Kotlin 数量有界 LRU 原语：LinkedHashMap(accessOrder=true) + removeEldestEntry + synchronized(store) 单锁；get 也刷新新鲜度；require(maxEntries>0)；不用 android.util.LruCache——local test 是空壳 stub 测不了逐出；无锁主线程变体见 feature/chat/LruMap.kt
│   │       ├── log/MineLog.kt      · 进程级日志汇点（预期内失败唯一落点）：w/e 两级 + install(Sink) 装配；缺省空实现 ⇒ JVM 单测零副作用（全仓未开 returnDefaultValues），Android 侧由 app 壳装到 android.util.Log；热路径成功分支禁调
│   │       ├── log/ProbeGate.kt    · 取证探针全局唯一开关（2026-10-16 用户令：全仓只此一闸、默认关）：ON 一值两层接入——发射层（app 壳按关态 MineLog.silence 静默 4 个取证标签：RichRepro/GeoProbe/ThinkProbe/RichPerf）+ 直连层（裸 Log.d 工具执行·latex 失败 + 混在契约标签下的反查零候选/B 系列读数行内判闸）；**机械层已退役**〔2026-10-18 十八拍结案：UI 帧滚动几何族整体拆除（StreamProbe/ThinkingProbe/ThinkingTimeline/FrameGeometryProbe+Host+Ime/FrameJankProbe 及全部挂点）；现役测量工具 = RichPerfProbe（P1 正文构建）+ BodyBuildProbe（大段 Text 测量），内部自闸 ON〕；契约失败收容/AppNav 哨兵/功能性探测量（RichVisualGate 视觉就绪探测、B 复量确认轮、REPAIR_VH_JS 兜底修复）不在管辖
│   │       └── NetworkLogEntry.kt · 请求元数据、完整请求文件字节数与响应采集状态。
│   │   └── src/test/java/com/mine/mio/core/model/
│   │       ├── HostPlatformTest.kt · 宿主平台别名解析与 JVM 运行平台探测单测。
│   │       ├── ThinkingConfigTest.kt · 思考配置 JVM 单测（gradlew :core:model:test；JUnit5 17 例：关闭档→JsonNull / 非空档→字符串 / 任意 `$名称` 占位符 / 引号·反斜杠转义 / 非法模板·顶层非对象→null / 越界选中位容错 / 预览文本 / 嵌套对象模板 + **三协议默认**〔OpenAI 顶层 reasoning_effort 且默认关闭；Gemini 默认档不发 thinkingLevel 但恒带 includeThoughts、五档且无「关闭」档名、选中档出小写枚举值；Claude 空模板零注入〕 + **读取回退**〔缺键回落协议默认 / 有配置不回落 / 协议未知按 OpenAI 兜底〕）
│   │       ├── FlowExecutionTest.kt · 旧流程默认值与运行快照 JSON 往返测试。
│   │       ├── ProviderKindTest.kt · 提供商种类→模型类型单一判据 2 例（MODEL 只接 CHAT/EMBEDDING/IMAGE/RERANK、拒 TTS·ASR；VOICE 只接 TTS/ASR、拒 CHAT）——仓库守卫与模型编辑页候选集共用
│   │       ├── ChatRoleContractTest.kt · 角色枚举名契约单测：钉死 ChatRole.User.name=="User"、Assistant.name=="Assistant" = message.role 列存量行字面量（枚举改名会让新旧行字面量失配⇒统计静默归零，只有钉值能防）
│   │       ├── cache/WeightedLruCacheTest.kt · 重复替换、批量逐出、超大项拒收与访问顺序。
│   │       ├── cache/SynchronizedLruCacheTest.kt · LRU 原语 7 例（与 main 侧 cache/ 同包）：逐出顺序可断言 / get 保活（命中即刷新新鲜度）/ 容量上界 / clear+size / 非正容量抛 IllegalArgumentException / 并发冒烟 4×500 / 容量 1
│   │       └── LinuxEnvContractTest.kt · M2 契约默认值 3 例：M1 旧构造形态不写 proot/rootfsStatus 取保守默认〔false/空串〕/ RootfsImageInfo 三非核心字段有默认 / LinuxEnvStatus 五态构造与数据相等——钉死「默认值加字段 ⇒ M1 消费方零改动」兼容口径
│   │       └── GenerationStatsCollectorTest.kt · 统计收集器 9 例（2026-10-17 统计栏改版）：请求数含重试轮 / TTFT 同轮幂等 / 逐轮各记 / 失败轮不进分母 / 模型·工具耗时各自累计 / token 三项跨轮求和 / 无回报保持零 / 快照只读
│   ├── domain/                     · 业务引擎 + 仓库接口（纯 Kotlin · java-library · 依赖 core:model）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── src/main/java/com/mine/mio/core/domain/
│   │   │   ├── coroutines/
│   │   │   │   └── SuspendCatching.kt · 协程安全捕获原语 `runSuspendCatching`（自动重抛 `CancellationException`，避免 `suspend` 链路吞取消）
│   │   │   ├── workspace/
│   │   │   │   ├── WorkspaceRun.kt · 执行会话工作区、目录作用域、读取快照与指令预算
│   │   │   │   ├── ProjectInstructions.kt · 项目指令识别、相对引用及来源诊断
│   │   │   │   ├── WorkspacePrompt.kt · 在实际请求中展开预设工作区宏
│   │   │   │   ├── WorkspaceRebinder.kt · 会话工作区绑定、换绑和手动换目录接口
│   │   │   │   └── WorkspaceSkillSource.kt · 项目技能目录契约
│   │   │   ├── repository/         · 仓库「接口」（只定义不实现，实现见 core/repository）
│   │   │   │   ├── SelectionStore.kt · 当前选中接口（DataStore）：modelId/assistantId/sessionId Flow + 对应 setter + setAssistantAndSession 双键一次写齐（单次 edit + 单次镜像提交 ⇒ 防跨助手串台）+ startupSnapshot() 同步读 SP 镜像（非 suspend，首帧预填）+ syncStartupMirror() 权威回填（BootstrapService 冷启调用）；会话指针持久受 restoreLastSession 设置门控
│   │   │   │   ├── TodoListStore.kt · 会话清单流、整表更新、JSON 持久化与完成清理
│   │   │   │   ├── CompletionExpiry.kt · 按最近完成期限调度清理，共用五分钟保留期
│   │   │   │   ├── GoalAccess.kt · 会话目标读取、写入与条件更新接口
│   │   │   │   ├── ScheduleMath.kt · 定时唤醒时间计算（T3 纯函数）：ONCE/DAILY/WEEKLY 直算 + CRON 五字段子集（*/数字/a-b/列表/步长，逐分钟扫描上限一年）+ parseTimeOfDay/parseDateTime/format/weekdayName；非法 = null
│   │   │   │   ├── ScheduleRepository.kt · 定时唤醒仓库接口（T3）：all/get/add/update/delete + **deleteBySession（会话删除联动清该会话全部条目，2026-10-31）**；实现 = JSON 文件（filesDir/schedule/schedules.json，零 DB 迁移）——**schedule_* 工具已切 AutomationRepository（2026-11-07），本接口待退役**
│   │   │   │   ├── AutomationRepository.kt · 任务创建与复制、绑定和默认来源、调度认领及运行记录。
│   │   │   │   ├── SettingsRepository.kt · 个性化设置接口：themeSettings/effectSettings/preferenceSettings/userProfile/fontSettings Flow + themeSettingsSnapshot()/userProfileSnapshot()/effectSettingsSnapshot()/preferenceSettingsSnapshot() 首帧同步快照四口（均读 SP 镜像非 suspend；特效/偏好两口 2026-10-14 增——重进首帧不闪默认态/富路由门不误判）+ 主题/特效/偏好/用户名头像用户设定/字体组 set 方法 + crashAutoLogEnabled 崩溃常开日志开关（Flow + set，兜底调试页）
│   │   │   │   ├── ProviderRepository.kt · 提供商接口：providers Flow + getById + upsert/delete/reorder（拖拽排序；身份定位一律 id，无按名查找 getByName）
│   │   │   │   ├── ModelRepository.kt · 模型接口：models Flow + getByProvider(providerId)/upsert/delete（upsert：id 空=新挂载，按 (providerId, wireId) 查重铸 UUID 主键）
│   │   │   │   ├── AssistantRepository.kt · 助手接口：assistants Flow + assistantsSnapshot 同步快照（热流当前值，暖进程首帧 initial 用）+ assistantsNow 直查库真值（suspend 单查绕过 Flow；「刚写完就要读」的路径专用——首启播种后兜底读 Flow 快照会拿写前旧值，2026-10-15 真机定罪）+ upsert/delete
│   │   │   │   ├── ConfigRepository.kt · 配置层读写口（v43）：`observeGlobal()` / `global()` / `updateGlobal(transform)`——全局 = 出厂种子（新建助手读一次物化，此后不回溯）；缺行 = 出厂默认
│   │   │   │   ├── SessionRepository.kt · 会话接口：observeByAssistant（侧边栏，排除子会话）/observeChildren（子代理面板，**2026-11-09 面板分家只列 SUBAGENT**）/**observeMemorySessions(parentId?)（沉淀会话列表：非空 = 会话域源会话名下 / 空 = 全局域 builtin_system 名下）/observeMemorySessionsOfAssistant（助手域源会话并集）——记忆页与后台中心消费**/getById/observeById/**latestWithMessages（删除回退：某助手最近一条有真实消息的会话，无则 null）/upsert/delete(单个·批量，删父级联删子)/setPinned(单个·批量)/rename/touch/**sweepOrphanChildren（v36 孤儿扫除：锚悬空的子会话行删除；删消息后 + resetAfter 后 + 启动三路触发）**/**sessionIdsOfAssistant（2026-11-03 删助手前收集会话清单——行随 FK 级联消失，删后枚举不到；供会话级附属存储逐会话清理）**/**observeMainSessions（v2：全部主会话——自动化「指定会话」锚选择器）**/**mainSessionIds（v2：Rounds 冷启补评逐会话扫描）**；updateConfig 契约写明「transform 原样返回 = 零落库」+ 判据只能比传入的 config、不得拿助手出厂值当对照（2026-10-26）
│   │   │   │   ├── SessionForkRepository.kt · **会话分叉接口（2026-11-09 派发统一）**：branchSession 全量分支（会话行+配置快照+整棵消息树含压缩前历史与全部版本组）/ forkWindow 窗口 fork（选中链连续片段按原结构拷进子会话，首条挂 null 成根）/ **forkFull 全量 fork（v2：整棵树拷进已存在目标——自动化 CHILD×指定会话「copy 整个主会话」）**；实现在 core:repository SessionForker
│   │   │   │   ├── MessageRepository.kt · 消息树读写接口，提供时间线、分页、追加、版本、摘要、附件引用查询及回执批次交付轮次的写入。
│   │   │   │   ├── ChatStreamRepository.kt · 流式补全接口：stream(request) → Flow<ChatStreamEvent>
│   │   │   │   ├── RemoteModelRepository.kt · 远端模型目录接口：listModels(provider, forceRefresh=false) → List<ModelInfo>；契约含进程内结果缓存——默认走缓存、forceRefresh 跳过并覆盖（UI 刷新按钮专用）、缓存键含格式/地址/密钥指纹 ⇒ 改配置即 miss、失败不回退过期值、返回值视为只读
│   │   │   │   ├── StorageStatsRepository.kt · 实时占用快照及按需读取首个快照。
│   │   │   │   ├── StorageCleanerRepository.kt · 数据详情页手动孤儿扫描与清理端口（七大硬连接孤儿与暂存分类，绝不碰软引用资产）。
│   │   │   │   ├── UsageStatsRepository.kt · 主页用量统计接口：`load()` 与 `observe()`，由节点级持久账本 `usage.db` 驱动（Android 本机与 Linux 服务端同契约）。
│   │   │   │   ├── ClientActivityRepository.kt · 客户端本机启动次数与活跃天数统计接口（不随切换远端节点清零）。
│   │   │   │   ├── McpServerRepository.kt · MCP 服务器接口：servers Flow + getById/upsert/delete
│   │   │   │   ├── ToolDescriptionRepository.kt · 工具描述覆盖接口：overrides Flow（工具名→描述）+ setOverride(toolName, description)
│   │   │   │   ├── WebSearchRepository.kt · 搜索和连接配置的域契约
│   │   │   │   ├── ToolSettingsRepository.kt · 工具配置读写，包含 Gateway Key、Hanime Cookie 和 MCP 长时任务配置。
│   │   │   │   ├── PetSettingsRepository.kt · 桌宠目标、模型、播报和分辨率的保存接口。
│   │   │   │   ├── VoiceProfilesRepository.kt · 语音配置仓库接口：profiles Flow + save(整体覆盖)。**存储 = provider + model**（一条 VoiceProfile = 一个 provider 连接 + 一个 type=TTS/ASR 的 model；能力参数落 model.capability_config，密钥只住 provider.api_key）
│   │   │   │   ├── PresetRepository.kt · 预设接口：presets Flow + getById/upsert/delete（ST 组装管线消费；身份定位一律 id，无默认预设概念——未绑定预设走原生简单路线）
│   │   │   │   ├── WorldBookRepository.kt · 世界书接口：globalWorldBooks Flow + ensurePrivateBook（助手单内置书：有则取第一本/无则自动建）+ getById/getByIds/getPrivateForAssistant/upsert/delete（ST 组装管线，无 observeByOwner）
│   │   │   │   ├── RegexRepository.kt · 正则接口：globalScripts Flow + observeByOwner/observeByPreset/observeByGroup（管理 UI 反应式）/getByPreset（组装·导出·复制一次性取）/getById/getByIds/getPrivateForAssistant/upsert/delete（ST 组装管线）
│   │   │   │   ├── RegexGroupRepository.kt · 全局正则组接口：groupsWithCount Flow + getById/create/rename/delete（删组级联删组内脚本；组制仅全局级）
│   │   │   │   ├── NetworkLogRepository.kt · 观察与清空抓包记录、按请求 id 打开原始字节流。
│   │   │   │   ├── KnowledgeBaseRepository.kt · 知识库接口：knowledgeBases Flow + getById/upsert/delete（删库级联删文档与块；助手软引用——删库不动绑定列，实现见 core:knowledge）
│   │   │   │   ├── FlowRepository.kt · 流程图接口（#65 M0）：flows Flow（更新时间倒序，坏 payload 跳过）+ getById/save（id 空串由实现生成）/delete；死引用读侧过滤不回清（实现见 core:repository）
│   │   │   │   ├── FlowExecutionRepository.kt · 流程运行存档接口：观察、开始、任务更新、终局与删除。
│   │   │   │   ├── KnowledgeIndexRepository.kt · 文档列表、原文读取、重命名、导入与级联删除，及索引重试、重建和检索。
│   │   │   │   ├── EmbeddingRepository.kt · 文本嵌入接口：embed(provider,modelName,texts,dimensions?) → List<FloatArray>（OpenAI 兼容 /embeddings，顺序一致；批量 ≤64 由调用方控制，实现见 core:network）
│   │   │   │   ├── RerankRepository.kt · 排序精排接口：rerank(provider,modelName,query,documents,topN) → List<RerankHit> 降序（可选增强——失败调用方降级纯向量结果，实现见 core:network）
│   │   │   │   └── MobileStatusRepository.kt · 无障碍、截图与 ADB（Shizuku）状态口（实现在 core:mobile，由 MobileUse 设置与全局权限页消费）。
│   │   │   │   ├── SystemPermissionGateway.kt · 全局系统权限快照模型与跳转端口（AutoStartJumpResult / SystemPermissionSnapshot / SystemPermissionGateway）。
│   │   │   │   ├── MediaRepository.kt · 媒体配置、图库索引、宽高批量读取、短链与原件读写端口。
│   │   │   │   ├── AdvancedImageGenerationRepository.kt · 高级生图的流式传输端口。
│   │   │   │   ├── VideoProfileRepository.kt · 视频配置的私有读写契约。
│   │   │   │   ├── AdvancedImageProfileRepository.kt · 独立配置的观察、读取、保存与删除。
│   │   │   │   ├── ImageGenerationRepository.kt · 简单生图传输端口，按选定通用模型流式交付原图。
│   │   │   │   ├── GeminiVoicesRepository.kt · 项目音色的读取与复刻端口、音色引用及创建结果未知状态。
│   │   │   │   ├── TtsRepository.kt · 语音合成仓库端口，提供完整音频字节与可取消的 PCM 流。
│   │   │   │   ├── WorkEnvRepository.kt · 工作区接口：workEnvs Flow（createdAt 倒排）+ getById（meta 损坏=null）/create(id=UUID)/rename/**setRootfsId/getRootfsId（M3 容器绑定读写两腿：''=跟随默认，不校验目标在装——悬空由 shell 前置报错）**/delete（递归删整目录，不回清助手绑定列）；助手软引用——删工作区不动绑定列，工具查不到报「已删除」（实现见 core:workenv）
│   │   │   │   ├── WorkEnvFileRepository.kt · 工作区文件面接口（用户侧：浏览/预览/导入/新建/导出/统计/能力档案；AI 八件套工具不经本接口直走引擎，两面共用同一 PathGuard 与限额）：listDir（500 截断）/readText（512K 截断 truncated）/importFile（20M 上限、同名 (1) 后缀，返回实际落位路径）/createEntry（新建空文件或目录，同名已存在/名称非法 = false，2026-11-11）/delete/exportZip（files/ 子树整包）/stats/capabilities（suspend+IO 调度——首调真 exec 数枚进程，绝不可主线程即取）；越界/非法路径 = null/false 绝不抛异常（实现见 core:workenv）
│   │   │   │   ├── SkillRepository.kt   · 技能仓库接口（#72 M6：管理面 + AI 工具面共用实现〔core:skill〕）：list 摘要扫描〔ListSkillResult = summaries + errorMessage〕/create(name)〔**只建目录——SKILL.md 不自动生成，2026-11-10 用户裁定**〕/skillMdTemplate〔SKILL.md frontmatter 模板预填——模板唯一权威防 feature 层复制格式知识〕/delete/tree〔目录级浏览〕/readText〔1MB 上限〕/writeText〔不存在即创建〕/createFolder/deleteEntry〔拒删技能根〕；契约 = 失败 null/false + errorMessage 绝不抛；实现见 core:skill
│   │   │   │   ├── LinuxEnvRepository.kt · **工作区容器接口**（M4 2026-10-29「一个工作区就是一个容器」重写，仓库接口第 16 个）：install(envId)/startInstall(envId)〔后台受理，立即返回〕/status〔envId→五态流〕/installFailures/clearInstallFailure/reinstall/uninstall/imageInfo/statusOf(envId)/containerPath(envId)〔落盘绝对路径，配置页胶囊数据源〕/defaultContainerUrl；**登记面（containers/addContainer/removeContainer/containerState）随容器层整体退役**；镜像源 = RootfsRegistry 内置常量，**sha256 一律不校验**（→ M4方案.md）
│   │   │   │   ├── MemoryRepository.kt · 记忆仓库接口（四元组定位 scope+category+name：文件库 content 层 write/replace/append/delete + updateFileFields 字段层〔带重命名语义，锁内写新删旧〕+ **注入池两口：setPinned〔只拨常驻开关，不动顺序〕/ reorder〔全列顺序写回，常驻与否都参与〕** + 会话清理 + 记忆变更订阅与按域清理运行摘要）
│   │   │   │   ├── NodeFileRepository.kt · 统一节点文件访问接口（`stat` / `readText` / `openLocalCopy`，本地零拷贝、云端流式缓存）。
│   │   │   │   └── AttachmentRepository.kt · 附件文件仓库接口（孤儿清扫、流式文档上传 `storeDocument` 与节点隔离文档列表 `listDocuments`）。
│   │   │   ├── media/              · 跨平台媒体编解码端口（纯 Kotlin，无 java.awt / Android 依赖）
│   │   │   │   └── PlatformMediaCodec.kt · 图片尺寸探测、缩放 JPEG 编码与视频可读校验统一窄端口（含 Noop 兜底）
│   │   │   ├── attachment/         · 附件路径工具 + 文件归一化判定层（纯 JVM，无 Android 依赖）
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
│   │   │   ├── command/            · 统一斜杠命令体系契约、注册表、Skill 动态命令源与 turn.before 调度钩子（纯 JVM）
│   │   │   │   ├── SlashCommand.kt · 斜杠命令来源（BUILTIN/PLUGIN/SKILL）、上下文、结果（Reply/ExpandPrompt/Pass）与动态提供者接口。
│   │   │   │   ├── SlashCommandRegistry.kt · 进程级斜杠命令注册表（按 BUILTIN > PLUGIN > SKILL 优先级解析、热插拔及防路径误杀解析器）。
│   │   │   │   ├── SlashCommandTurnHook.kt · turn.before 最前排斜杠命令调度钩子（priority=10，支持短路直答与提示词展开）。
│   │   │   │   └── SkillSlashCommandProvider.kt · 按 SkillRepository 实时解析 /<skill_name> 并展开 SKILL.md 正文为前置提示词。
│   │   │   ├── harness/            · 声明式插件容器底座：可派生作用域、三语义事件总线、拓扑就绪服务表与装配清单（纯 JVM）
│   │   │   │   ├── HarnessEventBus.kt · `HarnessDisposable`、`HarnessEventKey`、`HarnessScopeMatch` 与 `emit`/`serial`/`waterfall` 三语义总线
│   │   │   │   ├── HarnessServiceRegistry.kt · `ServiceKey` 与拓扑就绪 `whenReady`（依赖齐备自动激活、撤回自动回收）
│   │   │   │   ├── HarnessContext.kt · 可派生作用域容器（`fork`/`effect`/`dispose` 级联回收 + `TurnPipelineRegistry` 桥接）
│   │   │   │   ├── HarnessEvents.kt · 标准领域事件键（`CONVERSATION_COMPLETED`）与宿主服务键（`GOAL_HOST`）
│   │   │   │   ├── GoalRoundDriverPlugin.kt · 事件驱动 Goal 续跑声明式插件（等待 `GOAL_HOST` 拓扑就绪，支持模板配置）
│   │   │   │   └── HarnessPlugin.kt · `HarnessPlugin` / `UnitHarnessPlugin` / `HarnessManifest` / `HarnessPluginCatalog` 与 `use`/`mount`
│   │   │   ├── lifecycle/          · 可插拔轮次级、流程级与会话级生命周期契约与作用域注册表（纯 JVM）
│   │   │   │   ├── HookScope.kt    · 四级作用域（Global/Assistant/Session/Run）、HookMatcher、HookErrorPolicy、HookExecutionMode 与 HookExecutionRecord 审计事实
│   │   │   │   ├── RuntimeReminderEnvelope.kt · 统一 `<system-reminder>` 提醒信封格式化策略（供会话/续跑/工具提醒共用）
│   │   │   │   ├── SessionLifecycleHook.kt · 会话/压缩级钩子（STARTUP/RESUME/COMPACT）与 SessionContextDiff 去重投影
│   │   │   │   ├── TurnLifecycleHook.kt · 轮次级插入点（beforeTurn/onTurnStopping/afterTurn/onTurnCommitted 含托管后台模式）、TurnActivity 活动事实与 TurnLifecyclePipeline
│   │   │   │   ├── FlowLifecycleHook.kt · 流程级插入点（beforeFlow/beforeNode/afterNode/afterFlow，支持跳节点与改路由）与 FlowLifecyclePipeline
│   │   │   │   └── TurnPipelineRegistry.kt · 进程级热插拔作用域注册表：统一管理轮次级、流程级、步/工具级、会话级动态钩子、落库过滤器与提示词贡献者及按作用域回收
│   │   │   ├── tool/               · 工具「接口」（本地/MCP 统一抽象，纯 JVM）
│   │   │   │   ├── Tool.kt         · 单个工具：definition(ToolDefinition) + suspend invoke(JsonObject, ToolCallContext) → ToolResultContent
│   │   │   │   ├── ToolCatalog.kt · 工具目录接口（all/findByName/refreshMCP）+ **poolTools 池子**（#67 终版 + D2 + 2026-11-10 D7 退役：本地与插件工具 100% 入池——无入池开关，存在即可搜可调；MCP 按 enabled server id 过滤，refreshMCP 只收启用清单），distinctBy(name) 防撞名
│   │   │   │   ├── DynamicToolRegistry.kt · 运行期动态工具与工具源注册表（随 `HarnessContext.dispose()` 自动反注册）
│   │   │   │   ├── ToolDeclarations.kt · 统一筛选每步声明的工具，覆盖用户描述并保留原始参数 Schema。
│   │   │   │   ├── SessionPermissions.kt · 会话权限门面、存储和资源状态端口
│   │   │   │   ├── BackgroundResultSink.kt · 后台终态信封、真实产物与生产工具来源，多路观察者及统一回执格式。
│   │   │   │   ├── RunContexts.kt · 会话根解析、可信输入上下文归一与工具准入查询接口。
│   │   │   │   ├── TurnIdentity.kt · 当前生成段的会话、助手、运行 ID、消息锚、授权与工具派发身份。
│   │   │   │   ├── ToolCallContext.kt · 单次工具调用的身份、参数、助手/运行作用域、授权与资源快照。
│   │   │   │   ├── ToolDispatcher.kt · 工具调度：dispatch(name, args, identity, callId?) → 命中 invoke，未命中返回错误文本
│   │   │   │   ├── ToolBatchPartition.kt · 工具批连续并行段与独占屏障切分算法（ToolBatch 与 TaskAgentRunner 唯一共用）。
│   │   │   │   ├── McpToolRegistry.kt · MCP 工具注册表接口：connectionStates、serverStatuses 协议/鉴权诊断流与 listTools/check/invalidate。
│   │   │   │   ├── McpOAuth.kt     · MCP OAuth 2.1 令牌模型、结果事件与 McpOAuthCoordinator 协调接口。
│   │   │   │   ├── AgentHookContracts.kt · 步/请求/压缩/审批/工具级钩子决策与上下文数据模型。
│   │   │   │   ├── AgentHook.kt · 步/请求/工具/审批级统一扩展点与支持四级作用域解析、链式后置及硬门保护的 AgentHookBus。
│   │   │   │   ├── DoomLoopGuardHook.kt · 内置重复工具调用（Doom-Loop）熔断钩子，按规范化签名 3/5 级提醒、8 级硬阻断。
│   │   │   │   ├── SubagentLiveBus.kt · 子代理实时总线（真会话化 2026-10-22；修一/修三同日扩容）：live 按 subagentId 分槽（parts 步边界快照 + reasoning/text 增量缓冲 + **reasoningStartedAt 段起点**〔计时行〕+ **runningTool 执行中工具行**〔pushRunningTool：起跑 running / 结果原位转完成；步边界由快照接管〕）+ runningIds 运行集（面板状态行；手动续聊不占派发并发）；单测 SubagentLiveBusTest 4 例
│   │   │   │   ├── SubagentWorktreePort.kt · 子代理可选 Git Worktree 隔离端口（create / finish / forceCleanup）与结果模型。
│   │   │   │   ├── BackgroundJobCenter.kt · 统一后台作业中心、作业快照、停止动作声明与 JobProvider 插槽接口。
│   │   │   │   ├── PluginPermission.kt · 插件宿主权限声明、API 映射与安装围栏。
│   │   │   │   ├── PluginHostApi.kt · Mio 内部宿主 API 统一领域端口与脱敏摘要模型（会话/助手/模型/消息/Agent 控制）。
│   │   │   │   ├── PluginHostExtendedApi.kt · 二期扩展宿主 API 端口（tools / memory / knowledge / presets / worldbooks / regex）。
│   │   │   │   ├── PluginMediaApi.kt · 插件媒体读写端口、图片和视频导出、文件指纹与宿主流式请求体。
│   │   │   │   ├── PluginVoiceApi.kt · 插件语音宿主端口（voice）：语音配置列表、TTS 合成与 ASR 转写 DTO 与接口。
│   │   │   │   ├── PluginWorkspaceApi.kt · 插件工作区与资产宿主端口：workenv、flows、automation、skills 与 sessions.fork。
│   │   │   │   ├── PluginConfigAndProviderApi.kt · 插件配置与凭据宿主端口：settings、stats、providers（含明文 API Key）与 mcp。
│   │   │   │   ├── PluginSystemApi.kt · 插件系统与运维宿主端口：backup、storage 孤儿清理、debug 抓包/日志与 device 权限/Mobile/桌宠状态。
│   │   │   │   ├── PluginRuntime.kt · 插件运行描述符与事件信封，涵盖完整输出批次、成品来源、运行终态、会话删除和定向连接事件。
│   │   │   │   ├── QuestionBus.kt · 按会话和根归属的提问等待、作答与宿主撤销。
│   │   │   │   ├── VercelGateway.kt · DeepSeek 搜索与网页读取的领域接口及结果类型。
│   │   │   │   └── ToolGroups.kt   · 工具组 ID，作为工具注册和配置开关的键。
│   │   │   │   ├── ToolExposure.kt · 本地与插件常驻工具解析及激活集合并（已揭示工具按首次揭示顺序尾追、去重，支持 MCP 激活）
│   │   │   ├── task/               · 任务基建（非聊天任务：模型解析 + 定义 + 压缩引擎 + 后台预压缩缓存；纯 JVM，零 Room/Context）
│   │   │   │   ├── TaskModelResolver.kt · 任务级模型取值唯一入口：提供 `compressModelId`、`compressModelIdOrFallback`（留空回落主模型）与 `chatWindowTokens`
│   │   │   │   ├── PreCompactionCache.kt · 会话级后台预压缩只读缓存与 3 败熔断器（按消息尾部指纹校验，命中零等待秒切）
│   │   │   │   ├── TaskDefinitions.kt · 任务内置常量一处收口：压缩提示词模板（[system]+[user: 历史文本]；⚠ 占位符只有 {{target_tokens}}/{{locale}} 与 {{user}}/{{char}}，不得含 {{history}} 字面量——它属 user 消息、不是模板）+ **FUSION_PROMPT_TEMPLATE**（多块融合模板，T3：六要素 + 去重合并 + 冲突以更晚为准 + 关键事实原样保留；占位符 target_tokens/locale 字面替换、不跑宏）+ SUMMARY_TARGET_TOKENS 出厂缺省（生效值经 CompressionPlanner 解析）+ 分块 256/下限 200/并发 4/超时 60s
│   │   │   │   ├── CompressionBudget.kt · 上下文预算尺子：真实请求覆盖锚点加未覆盖回放增量，旧消息保守估算，含文件附件计额。
│   │   │   │   ├── CompressionDecision.kt · 判定产物词汇表（只有枚举与数据类，判定算术不在此册）：Trigger（Auto/Manual，差别只在门禁）/ SkipReason 六值 / FoldPlan（折叠区 + 保留段 + 模型主键 + 生效摘要目标；applyTo 按 keepMessages.size 反推接缝并 require 接缝 id==foldedToId）/ Decision（sealed：Skip / Compress）
│   │   │   │   ├── CompressionPlanner.kt · 折叠规划器（口径 → design/功能/自动压缩/方案.md §3.3）：decide → Decision（见 CompressionDecision.kt）；顺序=契约：算边界→对齐→门禁③→④；rulerTokens(窗口,%) = 触发线/保留预算唯一算术入口；四门禁 = 未配压缩模型 / 未配分母 / 折叠区无真消息③ / 折了不值④；Manual 只豁免自动档开关与越线；三参口径 = 触发比例（×窗口）/ 保留比例（×**实际上下文**，2026-10-29 换分母）/ 压缩比（折叠区÷本值=摘要，clamp 2–100，默认 30）；effectiveRatio + targetTokensFor(ratio, folded) 为唯一解析点，decide 与 ToolLoopCompactor 同源；keepStartIndex 取**离预算最近的一侧**（可往少走，链尾那条无条件保留）；接缝不匹配抛 ⇒ 降级
│   │   │   │   ├── ContextCompressor.kt · 压缩引擎（编排 + 查表 + 模板）：FoldPlan → 查表取模型（不回落聊天模型）→ 分块并发 + awaitAll；**多块路径 = 各块摘要 → 一次融合调用收口成一段最终摘要（T3，替代生拼；单块零增量；融合失败 = 整体失败）**；单块执行 = TaskAgentRunner 单发退化形态（红线 2/3 住 runner）；每块目标 = chunkTargetTokens（与折叠目标同源）；Semaphore(4) + 60s 整体超时（块 + 融合同包）；renderHistory（工具 part 不进文本）+ CompressionOutcome
│   │   │   │   ├── ProviderConnection.kt · 提供商模型选择、最小连接请求、超时和结果合同。
│   │   │   │   └── agent/           · 任务代理底座（唯一运行时；方案 → design/功能/任务代理/方案.md D1–D13）
│   │   │   │       ├── TaskAgentSpec.kt · 任务代理的种子消息、模型、提供商、可用工具、步数限制、工具身份与事件回调。
│   │   │   │       ├── TaskAgentResult.kt · 产出账目：TaskAgentResult（text/usage★必捞多步求和/steps）+ TaskAgentOutcome（Success / StepsExhausted / Failed〔reason 原文，包装归消费者〕）——失败语义归消费者壳 D5
│   │   │   │       └── TaskAgentRunner.kt · 唯一运行时（D1 薄约束：只管怎么跑）：流式 collect 四事件（TextDelta/ToolCalls/Failed/Done★usage）+ 工具回环 + 步数闸 + 进度事件（**三态：步始/工具起跑〔2026-10-22 修三，invoke 前发——执行中即显行〕/工具结果**）+ **身份即数据：按 spec.toolIdentity 构造 ToolCallContext 随实参进工具**；**in-loop assistant 消息带本轮思考原文（reasoning，受 spec.provider.thinkingPassback 开关控制，2026-11-10）**；异常与取消**不吞**原样上抛；超时归编排层；单发（tools 空）忽略幻觉 ToolCalls
│   │   │   ├── automation/            · 自动化事件「端口」（2026-11-09 D1 新：feature:chat/app 壳的注入面，不引 core:automation）
│   │   │   │   └── AutomationEventPort.kt · emit(event, payload)——触发点只发事件不关心谁在听；实现 = core:automation AutomationEventBus
│   │   │   │   ├── AutomationTurnPort.kt · 自动化投递、手动派发、运行认领与结算接口。
│   │   │   │   ├── AutomationConfiguration.kt · 自动化定义验证及草稿创建接口。
│   │   │   ├── memory/                · 记忆后台提取端口（纯 JVM，与自动化解耦）
│   │   │   │   └── MemoryExtractionPort.kt · 单会话提取游标、已遗忘来源排除、TTL 清理与原子批次提交接口。
│   │   │   ├── automation/CompletedReplySource.kt · 成功回复才可触发结尾任务的协程信号。
│   │   │   ├── automation/RoundAutomation.kt · 生成链前后置注入接口与结果。
│   │   │   ├── automation/AutomationActions.kt · 按当前会话、助手与预设解析适用的生命周期动作。
│   │   │   ├── remote/             · 跨节点与本机 Server 控制契约（纯 JVM）
│   │   │   │   ├── ServerNodesController.kt · 远端服务器节点增删探活与路由切换契约。
│   │   │   │   └── LocalNodeServerController.kt · 本机运行模式（`EMBEDDED` / `SERVER`）、端口/局域网暴露与访问令牌控制契约。
│   │   │   ├── debug/              · 运行时调试闸（包 com.mine.mio.core.domain.debug；纯 Kotlin、零 Android 依赖）
│   │   │   │   └── HttpCaptureGate.kt · 「记录 HTTP 响应体」**同步快照**（@Volatile 布尔 + set）：app 启动订阅 preferenceSettings 写入，OkHttp 拦截器同步读（拦截器跑在同步栈上，读不了 suspend/Flow 设置；默认关 = 零采集）
│   │   │   ├── ChatSelection.kt    · 「当前选中」三指针态：selectAssistant 存旧取新（寄存表不落盘）；三写点收敛私有 setSession；restoreXxx 仅 BootstrapService 纯内存回灌；构造期快照预填 ⇒ 首帧即目标会话；isStartupSession 识别显式选中前的启动恢复指针；selectSessionInAssistant = 深链唯一原子写入口；restoreAssistant 让位三态判据（2026-10-15 根治首启空助手卡死：空指针必灌/预填猜测可纠偏/用户确定意图不覆盖——selectionTouched 一刀切旧判据会把首启兜底也挡掉）；⚠ 去重基准与落盘队列住 SelectionWriter；单笔异常不终结循环不崩溃
│   │   │   ├── SelectionWriter.kt · 通过单消费者队列持久化模型、助手和会话选择。在消费顺序内按最近成功写入去重。
│   │   │   ├── chat/               · 会话历史读取窗口（包 com.mine.mio.core.domain.chat；锚 id 原语，压缩与分页共用）
│   │   │   │   ├── ChainPager.kt  · 消息时间线页界策略（object 纯函数；切片原语见 ChainWindow）：PAGE_SIZE=50 与 PAGE_CHAR_BUDGET=100k 先到者；单条超预算 ⇒ 独占一页（永不劈消息）；tailAnchor（整链一页装得下 ⇒ null = 全量驻留）/olderAnchor/startOf/normalizedAnchor（⚠ 陈锚归一化后必须回存）；⚠ 不做驱逐（链尾驱逐会静默改展示深度/{{lastMessage}} 宏/钉底语义）；详见 design/功能/消息分页/方案.md
│   │   │   │   └── ChainWindow.kt · 选中分支上的完成轮次、压缩摘要边界及按消息锚截取的窗口。
│   │   │   ├── context/            · 无损上下文视图契约与纯投影引擎（不修改底层 Room 历史消息）
│   │   │   │   ├── ContextView.kt · 会话无损上下文视图模型（隐藏 / 折叠替代 / 钉选防压 / 版本号）与存储端口 `ContextViewStore`
│   │   │   │   └── ContextViewProjector.kt · 将历史窗口按视图无损投影为入模列表，并解析 Markdown 代码块/行区间导出内容
│   │   │   ├── workspace/          · 工作区资产信任门控契约
│   │   │   │   └── WorkspaceTrust.kt · 工作区资产（如项目 `SKILL.md`）信任状态、条目、SHA-256 工具与存储端口 `WorkspaceTrustStore`
│   │   │   ├── session/             · 任意会话生成与结算（包 com.mine.mio.core.domain.session；子代理 = 隐藏普通会话）
│   │   │   │   ├── SessionTurnService.kt · 无头会话执行的受理、取消和结果回调接口。派遣端可取本次执行 ID，并为必需结果指定接收回执的父会话。
│   │   │   │   ├── AgentCommands.kt · 会话命令、取消和待发输入合同，支持按预期 run 选择待发接手。
│   │   │   │   ├── AgentQueries.kt · 按运行 ID 查询或等待并读取时间线。
│   │   │   │   ├── AgentInteractions.kt · 根会话批准与提问客户端。
│   │   │   │   ├── AgentPresentation.kt · 当前运行、模型输出类型与待确认只读投影。
│   │   │   │   ├── RuntimeTimelineUpdates.kt · 时间线与回复提交的呈现通知。
│   │   │   │   ├── SessionConfigWrites.kt · 会话配置字段及压缩参数的更新规则。
│   │   │   │   ├── ModelThinkingSelection.kt · 模型思考档位选择与协议默认值归一。
│   │   │   │   ├── SessionLifecycleCommands.kt · 会话删除用例契约。
│   │   │   │   ├── SessionSendCommands.kt · 人工输入、建会话和提交结果。
│   │   │   │   ├── SessionQuery.kt · 会话检索口（#72 M3）：searchMessages（消息全文跨会话）+ searchEvents（本会话事件日志）+ SessionQueryHit（会话/标题/角色/分片类型/片段）+ 纯函数 escapeLikePattern（LIKE 通配转义配 ESCAPE）/ buildSnippet（命中窗口片段）
│   │   │   │   ├── SessionRuntime.kt · 工具执行时的会话事实（resolveSessionRuntime）：sessionId 显式入参（调用方传 ToolCallContext.sessionId），空/缺回退 ChatSelection.selectedSessionId；按 session.assistantId 取助手，config 缺快照才 SessionConfig.of(assistant)；供 KnowledgeTool / WorkEnvToolContext / ImageGenTool 统一读会话配置，不读全局选中
│   │   │   │   ├── SubagentSettlement.kt · 以子会话与本次执行的 ID 生成回执键，将完成、取消和失败的结果写入发给直接父会话的报告。
│   │   │   │   ├── ConversationMemoryOwner.kt · 沿父子关系解析共享记忆归属，识别全局沉淀。
│   │   │   │   ├── AgentConfigResolver.kt · 解析逐字段继承与覆盖、固定会话基线和自动化默认来源。
│   │   │   │   ├── SessionConfigAccess.kt · 提供明确归属的会话配置读写，缺快照时读取所属助手。
│   │   │   │   ├── SessionTaskResolver.kt · 会话任务解析口（#81 服务化 T9.1）：resolve(sessionId, assistantId?) → SessionResolution（Resolved{session, assistant} / Failed{SESSION_MISSING·ASSISTANT_MISSING}）；显式 assistantId 优先、缺省回退会话归属；模型链/生效配置/历史刻意不在本口（各消费方哨兵语义各异，管道合一时收口）；实现 = core:agent/orchestrate/SessionTaskResolverImpl
│   │   │   │   ├── ContextBudget.kt · 上下文压缩决策口（#81 服务化 T9.2）：fold(assistant, sessionId, chain, trigger, pendingInput) → BudgetOutcome（Compressed{chain, foldedCount} / Skipped{reason?—null=静默} / Failed{reason?}）；绝不抛（取消除外），Skip/失败 ⇒ 原链照发；门禁全在 CompressionPlanner.decide；实现 = core:agent/orchestrate/ContextBudgetImpl
│   │   │   │   ├── TurnPresenter.kt · 轮次表现层端口（#81 服务化 T9.3）：core 管道对 UI 的唯一缝——register（在飞气泡登记）/ persistReply / persistRegenerate（落库+表现层扇出）/ remove（幂等摘除）；实现 = feature:chat ChatTimelineWriter；流式内容不经本口（走 kernel.events）
│   │   │   │   ├── RequestSnapshot.kt · 传递当前请求的提示词快照写口。
│   │   │   │   ├── SessionTrace.kt · 运行时钟、事件关联、子作用域和操作区间。
│   │   │   │   ├── ReplyCommitActions.kt · 事务成功后发布消息提交通知。
│   │   │   │   ├── RunTerminalRepository.kt · 运行终态及最终回复的原子提交与读取契约。
│   │   │   │   ├── SessionHistory.kt · 按会话读取消息摘要和历史运行的契约。
│   │   │   │   ├── SessionHistoryQuery.kt · 合并日志、内核运行与消息，加载事件详情。
│   │   │   │   ├── TraceRecord.kt · 按记录顺序投影轨迹，关联模型尝试、分步组装与请求阶段。
│   │   │   │   ├── TraceReplyCoverage.kt · 识别已有助手步骤的回复，按运行关联和旧日志生成区间匹配历史版本。
│   │   │   │   ├── SessionMetrics.kt · 按运行与步骤计算请求、并行工具、用量和计时。
│   │   │   │   └── SessionLog.kt · 会话日志写入、重放、按游标分页、订阅及详情读口。
│   │   │   ├── toolloop/            · 工具循环预算（包 com.mine.mio.core.domain.toolloop；自 feature:chat 下沉，消费 task 压缩引擎 + 仓库设置接口 → design/功能/工具循环预算/方案.md）
│   │   │   │   ├── ToolLoopBudget.kt · 轮间预算纯函数（object）：估算器（增量优先 = 上轮真实 prompt+completion + 新增结果折算；chars/3 兜底）+ 触发线（窗口×0.8）+ **纯 token 量纲（2026-10-28：KEEP_PAIRS=3 / TAIL_MESSAGES=8 两条「按条数」闸已退役）——RETAIN_RATIO=0.16（尾部逐字保留 = 窗口 16%，对齐 DSH compaction-basic）+ KEEP_LAST_TOOL_RESULT=1（协议安全底线，非内容预算）+ retainTokens / messageTokens** + 上下文超限错误关键词判别（三家文案并集）；动作编排在 feature:chat ChatGenerationRunner
│   │   │   │   └── ToolLoopCompactor.kt · 轮间瘦身（宿主 runner lazy 内联装配 ContextCompressor 超时 120s）：shrinkIfNeeded 两段式编排（清旧 → 仍越线 → 前缀摘要压缩，失败降级只清不压绝不阻塞生成）+ **清旧改为按 token 预算逐级放开**（2026-10-28：先留最后一条结果，仍越线就再放掉一条，清到线下或无可清；守 MAX_CLEAR_ROUNDS=8 防病态链死循环）+ recoverFromOverflow（溢出恢复不判线直接清+压，需 windowTokens）+ 纯函数组 clearOldToolResults（只换 tool 结果文本为占位符，配对/nativeBlocks 一概不碰）/ splitForCompact（internal，**自链尾按 token 累加选边界**〔原按条数〕+ 保尾整对不切 + system 永不动）/ assembleCompacted；摘要模型 = 会话 config 快照（runner 显式传入）优先，否则聊天模型，**摘要目标经 CompressionPlanner.targetTokensFor(折叠区÷压缩比) 与会话级同源**（原自写 `?: 800` 缺省值已铲除）；in-loop 纯内存不动 DB；探针线经 MineLog（随迁移自直连 android.Log 换芯）
│   │   │   ├── assistant/          · 助手生命周期用例（包 com.mine.mio.core.domain.assistant；自 feature:assistant VM 下沉的可测级联）
│   │   │   │   ├── AssistantCardImport.kt · 导卡建助手级联：AssistantCardMapper.fromCard 落助手（七字段 + 本机壳 id/modelId，2026-11-11 卡字段裁剪）→ 内嵌书非空才建私有书（enabled=true）→ 内嵌正则逐条私有化；书/脚本 id 一律本机重生成（卡内 id 是 ST 本地 uuid，跨卡撞主键）；返回新助手 id 供跳转
│   │   │   │   └── AssistantDeletion.kt · 助手及其附属数据清理，生产装配在停住相关会话后执行级联。
│   │   │   ├── greeting/           · 开场白播种域规则（包 com.mine.mio.core.domain.greeting；懒播种两段式的域半段：自 feature:chat ChatGreetingSeeder 下沉的规则裁决，编排/投影/预热留 feature 侧）
│   │   │   │   ├── GreetingPreview.kt · 预览态值对象（不可变）：版本文本（首位 = 主开场白，其余 = 备用）+ 当前预览位；swiped 边界钳制 / edited 只改当前位，均返回新实例；空实例 = 无待发开场白（投影清气泡与落库拒播的统一判据）
│   │   │   │   └── GreetingSeeder.kt · 播种域用例（settingsRepo + messageRepo）：resolveGreetings 候选裁决（主开场白空 → 整组不播，备用非空也不播；档案只在候选非空后取）+ 逐条独立宏解析（Default 纯 CPU，条内 setvar 不跨条污染；{{user}}/{{persona}} ← 档案，映射唯一出处 = AssistantCardMapper.macroContextOf）；persistPending 守卫先行（hasAnyMessage 旧会话拒播，先于错配重解析省一次解析）→ 错配按目标助手现场重解析 → seedGreeting 落库返回选中版本行 id（= 用户消息 parentId；selectedIndex 落库前钳界）
│   │   │   ├── generation/VideoGeneration.kt · 视频任务与网络契约，生成维护及图片日志短锁。
│   │   │   ├── generation/VideoReceipt.kt · 工具回执的编码与任务 ID 提取。
│   │   │   ├── generation/ComfyDefinitions.kt
│   │   │   ├── generation/ComfyImageJobs.kt
│   │   │   ├── generation/ImageGenerationServices.kt · 按不同 ID 和协议分别验证和执行简单、高级生图。
│   │   │   ├── voice/              · 语音合成编排（包 com.mine.mio.core.domain.voice；**业务规则层**——切几段/在哪切/要不要复用/失败怎么算，传输细节归 core:network）
│   │   │   │   ├── SpeechService.kt · 按协议分段并顺序合成，整段交出文件路径，流式连续交出 PCM。
│   │   │   │   ├── SpeechModels.kt · 数据模型：SpeechSegment（段序号+原文+音频字节；带 ByteArray 故手写 equals/hashCode，否则单测「内容相同应相等」假红）+ SpeechResult（段列表+总字符数，concatBytes 合并）+ SpeechProgress sealed（Segmented 已切好 N 段 / SegmentReady 第 i 段完成）
│   │   │   │   ├── TextSegmenter.kt · 长文分段器（internal，纯函数）：四级退让 = 段落边界 `\n\n` → 句末标点（中英）→ 次级停顿（逗号等）→ 硬切；切点均**保留分隔符在段尾**（切掉会让朗读少了收尾语气）。三条不变量：每段 ≤ maxChars / 拼接后与原文完全一致 / 切点恒推进。**硬切避开代理对**——判据必须是**高**代理（窗口是 substring(0,maxChars)，切点落在代理对中间时留在窗口里的是高位），判低代理方向写反 ⇒ emoji 被劈两半、两段各得孤立代理符、渲染 U+FFFD、读出乱码音且**不报错**（本次实测抓到的真 bug）
│   │   │   │   ├── SpeechCacheKey.kt · 按文本、配置身份、端点、模型、音色、风格与格式计算缓存键，不纳入 API Key。
│   │   │   │   ├── SpeechSoundCache.kt · 朗读缓存端口，支持完整文件及可逐块读写的 PCM。
│   │   │   │   └── VoiceProfileAsProvider.kt · VoiceProfile 到临时 Provider 的投影；传输协议由调用方显式传入。
│   │   │   └── prompt/             · 提示词组装（ST 兼容语义；包 com.mine.mio.core.domain.prompt）
│   │   │       ├── pipeline/       · ST 组装管线（对照 st_pipeline/assembler.py build() 十三步逐语义复刻，golden 单测 9 用例全链对 Python 逐字节验收；详见 design/功能/ST组装管线/方案.md）
│   │   │       │   ├── PresetTextSlot.kt · 从生效预设放置显式插槽，再将文本按字面注入。
│   │   │       │   ├── PromptContributor.kt · 开放提示词贡献者契约（STATIC_PREFIX / DYNAMIC_TAIL / transformMessages / prefixRevision）与通用提示词贡献/纯 Agent 无预设拼装执行器。
│   │   │       │   ├── BuiltinPromptContributors.kt · 内置提示词贡献者（项目 Skill 历史正文净化、纯 Agent 无预设记忆与技能目录贡献者，有预设时让位给 ST 宏）。
│   │   │       │   ├── ChatPromptAssembler.kt · 统一提示词管线装配入口：接入 `TurnPipelineRegistry` 开放贡献者与 KV 静态前缀指纹，有预设走 `PromptBuilder` 13 步、无预设支持纯 Agent 轻量拼装。
│   │   │       │   ├── PromptBuilder.kt · 按卡、预设、世界书、正则和宏将内容组装为注入消息，返回消息与展开诊断。
│   │   │       │   ├── PromptRouteResolver.kt · 获取会话生效快照、解析预设绑定及内置默认预设。
│   │   │       │   ├── PromptBuildSteps.kt · 管线低级步骤（build 与简单路线共用同一份实现，防宏接线漂移）：ROLE_* 角色常量 / HistLine（+reasoning/thinkingSignatures 思考回传载荷透传，2026-11-10）/ macroContextOf（宏上下文，含 memoryPools + skillCatalog 透传）/ cfOf（卡字段过宏）/ buildHist + wrap（聊天历史构造：nz → from_card 回落开场白 → strip 非空 → historyWrap；思考行不因正文空被丢）
│   │   │       │   ├── ../memory/ · 记忆注入池（Mio 原生扩展，`{{memory_*}}`/`{{profile_*}}` 六宏取值源）
│   │   │       │   ├── ../memory/StorySceneMemory.kt · 校验场景登记并沿当前消息祖先生成状态及经历。
│   │   │       │   │       ├── MemoryPools.kt · 六池数据类（session/assistant/global + profileSession/Assistant/Global，全缺省空串 + EMPTY）；语义 = 该级「常驻开关开启」文件按 sortOrder 拼好的正文
│   │   │       │   │       └── MemoryPoolBuilder.kt · 池装配（suspend，只依赖 MemoryRepository 接口）：六级各取「pinned 文件按 sortOrder 升序」→ **只放 body、不加标题/分隔标签**、多文件 `\n\n` 分隔、空正文跳过；住 domain 避免反向依赖；由 ChatPromptAssembler.assemble 调用
│   │   │       │   └── ../skill/ · 技能目录池（Mio 原生扩展，`{{skill}}` 宏取值源，#72 M6 L1）
│   │   │       │       └── SkillCatalogBuilder.kt · 目录装配（suspend，只依赖 SkillRepository 接口）：技能「· 名字：描述」行按仓库扫描序拼接——**只承载分流描述不承载正文** + **只收 SKILL.md 在场的可加载技能（缺它进编目只会误导模型命中后调 skill 失败）**；空目录 = 空串（宏已注册不泄漏语法）；由 ChatPromptAssembler.assemble 调用
│   │   │       │   ├── PipelineModels.kt · 提示词管线的卡、历史、消息、组装选项和结果。
│   │   │       │   ├── PipelineWorldInfo.kt · 世界书子链（assembler 步骤 4 整段）：合并→位置覆盖→开关过滤→内容过宏→WORLD_INFO 正则（macroEval={eng.apply} 钩子 ≡ ST engine.js:444/:460）→递归激活→8 位分桶→BEFORE/AFTER 拼接→@深度分组→OUTLET 写宏引擎输出口
│   │   │       │   ├── PipelineRegexRouting.kt · 正则派发路由（ST 语义对拍）：按消息类型路由（USER_INPUT/AI_OUTPUT 只跑对应聊天位、WORLD_INFO 走世界书通道；系统块等零聊天正则）+ 深度窗口（latest = 1 闭区间）+ 短暂性四象限（纯显示皮跳过）+ disabled/placement 等过滤 + 显示镜像 displayApplies/displayVisible（⚠ 显示深度 latest = 0 别与提示词混）+ inDepthWindow（-1 = 不限深）
│   │   │       │   ├── ClaudeSearchHistory.kt · Claude 搜索历史与客户端工具结果配对
│   │   │       │   └── ChatInputMapper.kt · 聊天层输入输出转换（ChatViewModel 接线面）：historyOf〔**thinkingPassback 唯一入口守卫（2026-11-10，默认开）**：开 = assistant 行思考原文（reasoningOf）+ Claude 签名（thinkingSignaturesOf）随行透传，关 = 载荷一律不进请求（工具配对照常只剥思考）；文本 + **segmentsOf：带 Tool part 的消息产出原生 wire 段**（tool_use → 配对 tool_result，2026-10-28；段内思考载荷搭段 drain 同开关；**A2ui part → assistant 段载 raw 原文**——模型看得见自己吐过的卡）〕/userInputOf（文本+图片拆分）/toPromptMessages〔空 segments = 单条 role+content（+reasoning + claudeSignatureBlocks 纯文本轮签名块）；非空 = **按段展开**成多条 PromptMessage（assistant 带 toolCalls+reasoning、tool 带 toolCallId/toolName）〕/claudeSignatureBlocks（纯文本轮与工具段共用 thinking 签名块形态）/documentAsPrompt **改走归一化漏斗 DocumentPromptText**（2026-11-13：Text 内联 256KB 帽、视频/音频/压缩包等二进制降一行占位符——旧 readDocumentText 对任何文件全量 readText，50MB 视频进 5000 万乱码字符且每轮历史重读；historyOf/userInputOf/previewOf 三读点全走这一漏斗）；textOf 收 ChatMessagePart.Summary（摘要必须进 prompt）+ **A2ui.raw（2026-11-12 A2UI 迁入：跨轮历史原样回喂）**
│   │   │       ├── macro/          · ST 宏引擎（门面已换芯委托 engine/ 新引擎 = ST Macros 2.0 纯 Kotlin 移植；旧四件 = 死代码候命，生产引用归零，按用户裁决原样保留不删不动，删除待明令；详见 design/功能/新宏引擎接入/方案.md）
│   │   │       │   ├── MacroProviderRegistry.kt · 开放动态宏提供者注册表（四级作用域隔离、优先级叠加、随 `HarnessContext.dispose()` 自动回收）
│   │   │       │   ├── MioNativeMacros.kt · Mio 原生 9 项扩展宏贡献者（input / 记忆与画像 6 槽 / skill / knowledge_retrieval），从通用宏门面抽离。
│   │   │       │   ├── TavernMacroResolver.kt · 宏门面：apply = buildEnv + 新引擎单次 evaluate / feedChat / findUnresolved / outlets + varLocal / varGlobal 跨 apply 持久；原生宏经 `nativeMacroContributors` 注入，开放 `extraMacros` 后写覆盖，nowProvider/random 可注入。
│   │   │       │   ├── MacroContext.kt · 宏上下文：基础键（charPrompt/charInstruction/creatorNotes/charVersion 已随卡字段退役 2026-11-11）+ 扩展字段全带默认值（charDepthPrompt/firstMessage/maxContext/maxResponse/chatId/instruct(MacroEnvInstruct)/lastGenerationType 等；maxPrompt = maxContext − maxResponse）+ **memoryPools（MemoryPools，记忆六宏取值源，缺省 EMPTY）** + MacroChatMessage 历史条目（role/content + sendDate/swipes/swipeId 带默认值）
│   │   │       │   └── engine/     · 新宏引擎 Macros 2.0（ST public/scripts/macros/engine 移植，手写词法/解析，零第三方依赖；golden 活体重录 + derive 逐字节 + domain 全量三门对拍；⚠ java.util.regex 对「量词组+择一」编译为递归 Loop 会爆栈——词法 Plaintext 与 POST legacy-trim 两处为手写迭代等价；详见 design/功能/新宏引擎接入/方案.md）
│   │   │       │       ├── MacroToken.kt · MacroTokenType 40 类（stName 与 ST createToken 原名一一对应，golden 经映射对拍）+ MacroToken（chevrotain 位置语义：offset 0 基含末字符、line/column 1 基）+ MacroLexerError（ILexingError 五字段）+ MacroLexResult
│   │   │       │       ├── MacroLexerSpec.kt · 词法规格表：9 模式（ST 拼写 modifer 照录）× MacroTokenSpec（pattern = ST 正则原文翻译 / scan = 手写迭代扫描器槽——Plaintext 模式在 java.util.regex 按字符递归爆栈，改语义逐字节等价的手写扫描；JS \s 手工对齐 Unicode 空白；PUSH/POP/SKIPPED/空匹配 = chevrotain enter/exits/using 标记，跨模式共享实例）
│   │   │       │       ├── MacroLexer.kt · 手写多模式词法器单例：声明序首个命中即胜（非最长匹配）+ 模式栈（POP+PUSH 同真 = 先弹后推替换）+ firstMatch 双通道（正则 Matcher.lookingAt 或 spec.scan 手写扫描——SOE 移植修复）+ 失配错误恢复逐字符跳过合并单条错误（message 逐字节复刻 chevrotain 原文）；Gate L 74/74 绿
│   │   │       │       ├── MacroFlags.kt · 宏执行标志（ST MacroFlags.js 移植）：MacroFlagType 六符号（!?~ TBD 占位 / > 仅解析 / / # 已由 Walker 消费生效：/=scoped 闭合标记配对、#=scoped 保留空白禁自动 trim）+ MacroFlags + parseFlags（符号集被词法封闭，ST 未知符号 warn 分支不可达不移植）
│   │   │       │       ├── MacroAst.kt · typed AST（节点形状由 Walker 消费契约决定）：MacroItem sealed（Token/Call）+ MacroDocument + MacroCall（endToken=null ≡ recovery 插入 → 展平纯文本；identifier=null → name ''）+ MacroArguments/Argument（rawArgText 按 location 切原文、空参数 ''）+ 变量表达式/运算符/解析错误/解析结果类型族
│   │   │       │       ├── MacroParser.kt · 手写递归下降解析器（ST MacroParser.js 等价移植）：document（MacroStart 双路分派 = chevrotain lookahead(4) 等价复刻，裸 Start 作纯文本零错误）/macro/variableExpr（15 运算符）/arguments（:: 分隔可空）/参数嵌套宏递归；★ 降级永不抛：CONSUME 失配不消费、NoViableAlt 记错继续、杂散 token 文档级放行纯文本
│   │   │       │       ├── MacroLog.kt · 宏诊断类别、日志接口、静默实现和运行时错误类型。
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
│   │   │       │           ├── MacroSystem.kt · 内建宏总装配（ST macro-system.js initRegisterMacros 移植）：registerBuiltinMacros(registry, random)，注册顺序 core→env→state→chat→time→variable→instruct 与 ST 逐一对应 + Mio 扩展（memory 六宏 → **skill 目录宏，#72 M6 L1** → **tool 门禁宏，2026-11-14**）；全局单例注册 → 实例注入（测试隔离 + 门面装配）；random 注入 roll/random 随机源（{{pick}} 自有种子链不消费此参数）
│   │   │       │           ├── CoreMacros.kt · 核心内置宏（registerCoreMacros 移植）：space/newline 重复 count 次（jsRepeat 复刻 RangeError）；trim = 有作用域取内容否则取标记；input/banned 桩 ''；maxPrompt = maxContext − maxResponse；reverse 码点反转；roll = DiceRoll；random 每次重掷；pick 四元哈希种子链；outlet 查表空 → ''
│   │   │       │           ├── IfElseMacros.kt · {{if}}/{{else}}（core-macros.js 移植）：handler 七步原序——! 取反 → resolve(condition)（未选中分支嵌套宏永不求值）→ 变量形态/零参宏名二次解析 → falsy = '' ∪ off/false/0（取反翻转）→ splitOnTopLevelElse 只解析选中支 → 无 # trimContent；else 切分 = 深度 0 首个 {{else}} 再解析
│   │   │       │           ├── EnvMacros.kt · 环境/名称/角色卡宏（env-macros.js 移植，字段缺省 ''）：名称系五宏 = env.names；卡字段宏 charDescription/mesExamples（parseMesExamples 逐字节对拍）/charFirstMessage（index 选主/备用问候）等 = env.character（{{charPrompt}}/{{charInstruction}}/{{charCreatorNotes}}/{{charVersion}} 四宏已随卡字段退役 2026-11-11，不再注册）；model/original（one-shot 闭包）/isMobile 恒 'true'
│   │   │       │           ├── StateMacros.kt · 运行态宏（state-macros.js 移植）：lastGenerationType = env.lastGenerationType 注入（缺省 ''，门面接线生成事件）/ hasExtension 恒 'false'（Mio 无 ST 扩展机制，桩；参数 extensionName 照实声明）
│   │   │       │           ├── ChatMacros.kt · 聊天记录宏（chat-macros.js 移植；数据源 = MacroEnv.messages 注入——门面接线消息树）：lastMessage 系四宏共用 getLastMessageId 倒序扫描（swipes 越界跳过）+ chat[mid]?.mes ?? ''；firstIncluded 系 = 桩 ''；swipe 系三宏 + allChatRange（'0-N'，空聊天→''）
│   │   │       │           ├── TimeMacros.kt · 时间宏（time-macros.js 移植；now 注入接真实时钟；老式语法由引擎 PRE 改写）：time（偏移默认 → LT；UTC 正则大小写敏感）/date/weekday/isotime/isodate/datetimeformat 等（moment token 逐字节含 Do）/idleDuration（倒扫末条用户消息 → humanize/'刚刚'）/timeDiff（带符号毫秒差非绝对值；非法 → 'Invalid date'）
│   │   │       │           ├── VariableMacros.kt · 变量宏（variable-macros.js 移植）：局部七宏 setvar/addvar/getvar 等 + 全局七宏（global 前缀，别名逐字对照）；仓库 = MacroEnv.variables.local/global 注入；数值语义（缺失→''、数值串→Double 等）收敛于 MacroVariableStore；⚠ deletevar 系 = del + '' 无 warning（源码为准）
│   │   │       │           └── InstructMacros.kt · Instruct/系统提示词宏（instruct-macros.js 移植）：registerSimple 壳逐字节；instruct 十五宏（instructEnabled 门控）+ defaultSystemPrompt + systemPrompt（prefer_character_prompt 分支已随卡字段退役 2026-11-11，sysprompt 开启时取设置内容）+ exampleSeparator/chatStart 恒启用；注册顺序照 ST
│   │   │       │           ├── MemoryMacros.kt · **记忆注入六宏**（Mio 原生扩展，ST 无对应物；三级 × 两栏）：memory_session/assistant/global（综合记忆池）+ profile_session/assistant/global（用户画像池），snake_case 主名 + camelCase 可见别名；handler 读 env.dynamicMacros（与 {{input}} 同款机制，管线在 suspend 侧查库预取），未注入时兜底空串 ⇒ 不泄漏宏语法原文；stringValue() 动态宏取值助手 internal 共用
│   │   │       │           └── SkillMacros.kt · **技能目录宏 {{skill}}**（Mio 原生扩展，#72 M6 L1）：全部技能的「· 名字：描述」目录行按序入池——**只承载分流描述不承载正文**（正文命中后 skill 工具按需加载）；handler 读 env.dynamicMacros["skill"] 兜底空串；**不摆位不注入 = 零隐式注入**（用户在预设里摆 {{skill}} 宏才生效，同记忆六宏纪律）
│   │   │       │           └── ToolGateMacros.kt · **工具门禁宏 {{hasTool::名}}**（Mio 原生扩展，2026-11-14）：与 ZCode `session_guidance` 的**查证式声明**对齐——值只出 `"true"`/`""`（布尔），**不承载任何工具名清单/schema/审批档位**（文本与摆位仍归预设，Agent形态 D7）；取值源 = `MacroEnv.toolNames`（当步真实工具表 = 常驻 ∪ search_tools 已揭示，由 ChatGenerationRunner 每步现取后经 PipelineConfig 下传），故**揭示那一刻门禁自动开闸**、组被关则整段塌空；注册名大小写不敏感（trim + lowercase，同注册表查找律）；空参数 / 未接线（空集）= 恒假，宁可不声明也不宣称一个没有的工具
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
│   │   │       │   ├── StPresetMapper.kt · 导入预设注入条目，忽略外部旧请求与触发场景字段。.
│   │   │       │   ├── MemoryPresets.kt · 整理记忆预设：保留公共条目并关闭卡字段宏，独立 memoryDiscipline 承载三级作用域与两栏整理规范。
│   │   │       │   ├── DefaultPresetFactory.kt · 默认与专用预设共用的标准条目工厂、扩展插入入口、宏站位映射及结构槽清单。
│   │   │       │   ├── BuiltinPresetSeeder.kt · 内置预设播种与已知存量结构对齐，保留用户编辑，不持续同步模板。
│   │   │       │   ├── GenUiInstructions.kt · 内置 Gen-UI 提示词，定义 Direct JSON、同回复卡片 ID、可用组件、静态卡和表单提交示例。
│   │   │       │   ├── PluginDevInstructions.kt · 内置插件开发提示词（归属默认预设，位于 Gen-UI 下方，默认关闭）：覆盖 manifest 契约、三档围栏、全量异步 mio.* API、跨进程 V8（ES2023+）规范与交付流程。
│   │   │       │   ├── DevPresets.kt · Code 预设：保留公共条目，独立编程主指令、工具纪律与运行上下文，用户设定与角色描述各自可编辑。
│   │   │       │   └── StPresetExporter.kt · 导出预设注入条目及正则扩展。.
│   │   │       └── card/           · SillyTavern 角色卡解析（容器层忠实 loader.py + 内嵌资产导入；CharX/BYAF/YAML 不在客户端范围）
│   │   │           ├── AssistantCardMapper.kt · Assistant↔卡字段唯一映射点（五处手抄收口）：fromCard/overlay（导卡建助手/整卡导入，**七字段**〔2026-11-11 卡字段裁剪：系统指令/附加信息/昵称/群聊开场白九项退役〕；本机壳 id+modelId/avatar 空与本地配置保留分治）/ toCardFields（导出方向，CharacterCardWriter 消费）/ pipelineCardOf（管线卡六字段）/ macroContextOf（播种宏上下文）
│   │   │           ├── CharacterCard.kt · 解析产物：CharacterCardFields（**七字段**，2026-11-11 卡字段裁剪）+ ImportedBook（内嵌书导入视图，id 由落库方生成）+ ParsedCharacterCard（字段+书+正则三件套）
│   │   │           ├── CharacterCardJsonParser.kt · 容器层：PNG 签名校验/chunk 扫描（tEXt latin-1、zTXt zlib、iTXt 压缩标志 0x01、IEND 截止、截断抛错）+ ccv3 优先 chara + 宽容双路解码（base64 → 严格 UTF-8 → JSON，失败落原文）+ JSON 剥 BOM + V1 裸卡 to_v3 归一（根级内嵌资产随归一丢弃；data=null 也归一 = 文档化偏差）+ 字段映射（data 优先，根回落）
│   │   │           ├── CharacterCardAssetMapper.kt · 内嵌资产归一：character_book → WorldBookEntry（norm_card_entry + position 怪癖：数字 0 判 AFTER、enabled 缺失 → true/null → false）+ regex_scripts → RegexScript（norm SCOPED、runOnEdit 缺省 false、placement 丢 0/4）；Python truthy 语义复刻
│   │   │           └── CharacterCardWriter.kt · Assistant(+私有书+私有正则)→角色卡 V2 JSON 导出序列化器（CharacterCardJsonParser.mapFields 读取面逐字镜像；Assistant→卡字段映射唯一出处 = AssistantCardMapper.toCardFields）：toJson/toPrettyJson 出 {spec:chara_card_v2, spec_version:"2.0" 字符串——ST 原生卡实证, data:{…}}（spec 键写给 ST、自家 parser 不读）；data 七键（2026-11-11 卡字段裁剪：系统指令/附加信息等九键退役），头像不在 V2 JSON（ST 图在 PNG chunk，JSON-only 导出丢头像、PNG 属二期）；character_book=私有书卡内嵌面（委托 StLorebookWriter.toCardBookJson，无私书不写键）、extensions.regex_scripts=StRegexWriter 数组（空则整键不写）
│   │   └── src/test/               · JVM 单测（gradlew :core:domain:test；JUnit5 + kotlin-test）
│   │       ├── java/com/mine/mio/core/domain/
│   │       │   ├── command/
│   │       │   │   └── SlashCommandRegistryTest.kt · 斜杠输入防路径误杀解析、三源优先级、热注销、turn.before 短路/展开与 Skill 动态展开单测。
│   │       │   ├── coroutines/
│   │       │   │   └── SuspendCatchingTest.kt · 验证 `runSuspendCatching` 对普通异常捕获与 `CancellationException` 穿透
│   │       │   ├── workspace/
│   │       │   │   └── WorkspacePromptTest.kt · 验证显式宏、去重、目录作用域和权限失效
│   │       │   ├── session/
│   │       │   │   ├── VideoBindingTest.kt · 视频继承、覆盖、解绑与旧快照的变体测试。
│   │       │   │   ├── DualImageBindingTest.kt · 双绑定、历史快照和高级参数变体。
│   │       │   │   └── AgentConfigResolverTest.kt · 验证覆盖序列化、实时继承、会话冻结、派生和自动化来源。
│   │       │   ├── ChatSelectionSelfHealTest.kt · 清库后悬空预填助手撤销与默认助手自愈回归。
│   │       │   ├── ChatSelectionTest.kt · 验证启动恢复与显式切换的区分、选中指针、工作区草稿及来源会话配置的隔离和快照缺行回退。
│   │       │   ├── tool/
│   │       │   │   ├── HookAnchorsV3Test.kt · 验证请求改参/切模、步后改写、审批钩子 ALWAYS_ASK 硬门、turn.error 与 session.delete。
│   │       │   │   ├── DoomLoopGuardHookTest.kt · 重复工具调用规范化签名、3/5/8 阶梯拦截、重置与跨 run 隔离单测。
│   │       │   │   ├── SubagentLiveBusTest.kt · 实时总线 4 例（修一/修三 2026-10-22）：思考段起点只记首 delta / 工具行起跑与结果两态 / 步边界快照替换清缓冲与工具行 / markEnded 清槽退出运行集
│   │       │   │   ├── TodoListStoreTest.kt · 清单读写、会话隔离、完成期限与恢复测试
│   │       │   │   ├── ScopedQuestionBusTest.kt · 根会话问答隔离、错答拒绝、撤销和无宿主回收。
│   │       │   │   ├── QuestionBusTest.kt · QuestionBus 契约单测（#72 M4）：挂起等作答 / 取消传播撤卡 / 未知 id 静默忽略 / 排队队首
│   │       │   │   ├── ToolDeclarationsTest.kt · 对拍常驻、发现、MCP 停用、描述覆盖与 Schema。
│   │       │   │   └── ToolExposureTest.kt · #67 纯函数面契约 5 例：residentTools（勾选组过滤 / MCP 永不常驻 / 空勾选=纯聊天）+ poolTools（本地恒入池 / MCP 按 server id 过滤且 refreshMCP 只收启用清单）
│   │       │   ├── session/
│   │       │   │   ├── SessionHistoryMetricsTest.kt · 验证并行区间、分母覆盖、重试和历史归属。
│   │       │   │   ├── TraceRecordTest.kt · 验证请求重试、分支隔离、旧回合归属及轨迹分页边界。
│   │       │   │   ├── SessionQueryTest.kt · 会话查询契约单测（时间线/树链取段；细目以文件为准）
│   │       │   │   └── SubagentSettlementTest.kt · 结算路由单测：MEMORY 沉淀会话不投结算 / 有 parent 只投直接父级 / 普通会话无 parent 不投
│   │       │   ├── schedule/
│   │       │   │   └── ScheduleMathTest.kt · ScheduleMath 契约单测（ONCE/DAILY/WEEKLY 直算 + CRON 五字段子集解析；细目以文件为准）
│   │       │   │   ├── ToolRevealRegistryTest.kt · #67 激活集契约 6 例：命中记入 / 跨 run 存活 / 会话隔离 / 空键不记 / 每会话名 LRU 封顶 / 会话 LRU 封顶 / clear 随清
│   │       │   ├── assistant/       · 助手生命周期用例单测（包 com.mine.mio.core.domain.assistant；fake 仓库最小实现，ChatSelection 装配同 ChatSelectionTest）
│   │       │       ├── AssistantCardImportTest.kt · 导卡级联 3 例：完整级联（16 字段落位 + 书私有化 enabled + 双正则 id 全部本机重生成互异）/ 空条目书与 null 书都不建 / 无资产仅建助手
│   │       │       ├── AssistantDeletionTest.kt · 删助手级联 5 例：删选中 → 记忆域清理 + 完整回落剩余第一个 / 删未选中指针不动 / 记忆清理失败不阻断删除与回落（runCatching 契约）/ 无回落指针原位留冷启兜底 / **会话级附属逐会话补删且只动本助手名下（memory 文件+进度 / 沉淀历史 + schedule + todo，2026-11-03）**。G2 钩子契约 2 例拆至 AssistantDeletionHooksTest
│   │       │       └── AssistantDeletionHooksTest.kt · G2 内核钩子契约 2 例（2026-11-14 新建，自 AssistantDeletionTest 拆出守 300 硬门）：双钩子按「取消→级联→forget」顺序各一次且分别断言先于/晚于助手行删除（自带精简 fake 仓库六件）/ 无钩子 = 旧语义主链照常完成
│   │       │   └── greeting/         · 开场白播种域规则单测（包 com.mine.mio.core.domain.greeting；fake 仓库最小实现，未触达成员 TODO() 触达即抛）
│   │       │       ├── GreetingPreviewTest.kt · 值对象契约 4 例：切换钳在版本边界内 / 编辑只改当前位其余版本不动 / 空实例切换编辑原样 / current 读当前位且越界防御回落空串
│   │       │       └── GreetingSeederTest.kt · 播种域规则 8 例：主开场白空整组不播（备用非空也不播；无候选不取档案零 DataStore 读）/ {{user}} 档案宏替换 / setvar 不跨条污染（逐条独立解析器）/ 旧会话拒播不落库（铁律「只影响新建会话」）/ 守卫先于错配重解析 / 正常播种返回选中版本行 id 且越界下标钳末位 / 错配按目标助手重解析落库 / 重解析后无开场白拒播
│   │       ├── java/com/mine/mio/core/domain/voice/
│   │       │   ├── SpeechCacheKeyTest.kt · 缓存键 11 例：同配置同文本同键 / 定长 16 hex 可当文件名 / 原文变一字换键 / 换提供商·模型·音色·风格指令·格式·分段上限各自换键（**少任一因子即静默出错**：少音色 ⇒ 换音色仍听旧声音；少指令 ⇒ 改了语气仍听旧音频；少格式 ⇒ mp3 与 wav 混用播放失败）/ 各因子分隔防拼接歧义（"ab"+"c" ≠ "a"+"bc"）/ 空音色合法
│   │       │   ├── ProviderSpeechServiceTest.kt · 按协议分段、缓存文件复用与取消期间不写盘的回归测试。
│   │       │   └── TextSegmenterTest.kt · 分段器 11 例（**失败模式全静默，故逐条钉**）：短文本不切 / 空白返空列表（空文本发服务端多 400）/ 上限非正数抛 / 每段不超限且拼回原文一致 / 优先段落边界 / 句末标点留段尾 / 超长退次级停顿 / 无标点硬切不丢字 / **硬切不劈代理对**（判据 = 段首不得是低位代理、段尾不得是高位代理；段内同时出现高低代理是正常内容不能误判）/ 切点恒推进不死循环 / 多语料×多上限拼回原文全等
│   │       ├── java/com/mine/mio/core/domain/prompt/
│   │       │   ├── chat/             · （真实包名 com.mine.mio.core.domain.chat，与上方 attachment/ 同属顶层包）
│   │       │   │   ├── ChainPagerTest.kt · ChainPager 契约单测 11 例（纯 JVM）：整链一页装得下则原链原样驻留（assertSame）/ 空链不炸 / 初始窗口 = 链尾一页 / 页长受条数与字符上限 / 翻到链首锚为 null 且窗口铺满 / ⚠ 单条超预算自成一面（劈消息 = key=message.id 的破口）/ 锚失效退化链尾一页 / 陈锚归一化 / 窗口首条含锚 / 分页窗口缩链会让 prompt 窗口跟着缩（回补全链唯一出口 = ChatSessionManager.chainForPrompt）
│   │       │   │   └── ChainWindowTest.kt · ChainWindow 契约单测 14 例：无摘要折叠缝在链首 / 空链不炸 / 折叠缝取链上最新摘要行 / 套娃压缩取最外层摘要 / 摘要认定只看 part 类型不看时间戳 / 锚 id 窗口含锚且受 limit 截断 / limit 超长只到链尾 / 空锚从链首起 / ⚠ 锚不在链上返回空而不是回链首 / 非正 limit 返回空 / 越界起点返回空 / 无摘要时 prompt 窗口 = 原链（assertSame）/ 有摘要时自摘要起 / 重生成语义在保留段取最新摘要
│   │       │   ├── macro/
│   │       │   │   ├── MemoryMacrosTest.kt · `{{memory_*}}`/`{{profile_*}}` 六宏取值单测（三级×两栏池语义；细目以文件为准）
│   │       │   │   └── SkillMacrosTest.kt · `{{skill}}` 宏取值单测（技能目录编目取值；细目以文件为准）
│   │       │   │   └── ToolGateMacrosTest.kt · `{{hasTool::*}}` 门禁宏 7 例：在场真值 / 缺席空串不泄漏语法 / 大小写与空白不敏感 / 未接线恒假 / 与 `{{if}}` 组合整段塌空 / 只出真值不镜像工具文本 / 与 input·记忆·skill 宏共存不互踩
│   │       │   ├── memory/
│   │       │   │   ├── MemoryPoolBuilderTest.kt · MemoryPools 池构建单测（三池装配与空缺省；细目以文件为准）
│   │       │   │   └── StorySceneMemoryTest.kt · 场景版本隔离、历史保留、无效登记和写作预设注入测试。
│   │       │   ├── skill/
│   │       │   │   └── SkillCatalogBuilderTest.kt · 技能目录编目单测（skill_list 载荷形态；细目以文件为准）
│   │       │   ├── pipeline/
│   │       │   │   ├── MemoryMacrosInPipelineTest.kt · 记忆宏经管线注入单测（宏站位→展开→丢空全链；细目以文件为准）
│   │       │   │   └── SkillMacrosInPipelineTest.kt · 技能宏经管线注入单测（同上链路；细目以文件为准）
│   │       │   │   └── ToolGateMacrosInPipelineTest.kt · 门禁宏经真实组装管线 4 例：工具在场整句留、不在场塌空且不泄漏语法、`toolNames` 变化 = 揭示前后门禁开闸对照、无门禁行恒在（不依赖工具表）
│   │       │   ├── task/               · （真实包名 com.mine.mio.core.domain.task，与 chat/ attachment/ 同属顶层包）
│   │       │   │   ├── CompressionTestSupport.kt · 压缩单测共用装具（非测试类）：消息构造（user/assistant/summaryMsg/toolCallMsg〔未执行〕/toolDoneMsg〔已执行〕/shortChain）+ 四个假仓储（FakeModel/FakeProvider/FakeStream〔reply 可挂起，超时用例靠它；requests 记录开始 collect 序〕/ConcurrencyProbe〔在飞峰值探针〕）；全程 JVM 不碰 Android
│   │       │   │   ├── CompressionPlannerSupport.kt · 规划器三册共用装具（非测试类，顶层 internal）：常量（TEST_WINDOW/PER_MESSAGE/BIG_TOKENS）+ 夹具（chainOf〔等长链，条数↔token 可换算〕/bigUser/bigAssistant/user/assistant/summaryMsg/toolCallMsg/toolDoneMsg）+ 断言糖（plannerConfig/plannerPlan/plannerSkip，返回已解包的 FoldPlan / SkipReason）+ 边界夹具 cfgKeeping（`window = 保留预算 × 100, keepPercent = 1` ⇒ rulerTokens 恰等预算，「保留链尾 N 条」一眼可读）；⚠ 判定口径详版 → design/功能/自动压缩/方案.md §4.1
│   │       │   │   ├── CompressionPlannerTest.kt · 裁决契约单测 21 例 · **判定分册**（一把尺子口径）：未配压缩模型手动/自动都拦 / **未配分母（窗口 0）手动与自动都拦** / 自动档关闭不动作 / **rulerTokens 乘法在前**（128001×75 不截断、percent 0 ⇒ 0）/ 等于触发线算未越 / 手动档只豁免「开关 + 越线」（其余照拦）/ 保留段 = token 自链尾累加（条数是结果不是配置）+ 预算 0 仍保链尾 1 条 / 门禁③ 两形态（保留段吃掉整个窗口、**折叠区只剩上一条摘要**〔新口径真可达〕）/ 门禁④（自动档上限 = 触发线；新口径下折叠区非空即通过，仅极端保守档〔留 90% + 压缩比 2〕拦得住）/ effectiveRatio 解析口径（clamp 2–100）/ **targetTokensFor 五例**（30:1 = 30 万→1 万、3 万→1000 / 比例越小摘要越厚 / 向上取整 / 空折叠区返 0 且比例被夹 / 任意折叠区下 目标×比例 ≥ 折叠区 的守卫）；详版 → design/功能/自动压缩/方案.md
│   │       │   │   ├── CompressionPlannerBoundaryTest.kt · 契约单测 12 例 · **边界分册**：对齐 5 例（落点含未执行工具调用 ⇒ 回退 user / 含已执行 ⇒ 逐级回退 / **不越过折叠缝** / 只向前不减少保留条数 / 追加新消息不改变同一落点的对齐结果）+ 分块 4 例（二分递归无损且有序 / 边界与空表 / 每块目标按块均分带下限 200 / 均分分子跟配置走）+ applyTo 3 例（摘要接回缝上、套娃接在上一条摘要之后、链与计划不匹配抛 IllegalArgumentException）；对齐用例每条给足 BIG_TOKENS 才过得了手动档门禁④
│   │       │   │   ├── CompressionBudgetTest.kt · 预算尺子单测 10 例：中文按字·英文 4 字符**向上取整** / 每条消息固定开销 / 工具结果计入 / 无锚点回落纯字符估算 / 有锚点 = 锚点 + 增量 + 输入 / ★ **压缩后老行与缝前旧锚点不进预算**（口径钉死）/ **附件计额 4 例（2026-11-13）：文本按大小粗估（300B→100+4）/ 视频按占位符定值 / 文件缺失与非本地按定值 / 超帽按内联帽封顶**
│   │       │   │   ├── TaskModelResolverTest.kt · 分母/压缩模型单测 4 例：未手填回落默认 262000（含负数防御）/ 手填正数覆盖默认 / 模型行不存在仍为 0 / 会话快照压缩模型优先且空串不回退助手
│   │       │   │   └── ContextCompressorTest.kt · 引擎契约单测 13 例：自建请求体与占位符替换（⚠ system 里不得再出现 {{ ⇒ 占位符不漏给模型）/ 模板不含 history 占位符 / **多块压缩经融合收口（4 块 + 1 融合、融合 user 带【分块 N】）/ 单块不触发融合 / 融合失败即整体失败 / 融合模板含六要素** / 并发受上限约束（在飞峰值恰 = 配置值） / 部分失败即整体失败 / 超时即失败降级 / 只收正文忽略思考流 / 模型或提供商缺失 / 空白产出、空折叠区不发请求 / renderHistory 形态（空正文保留、工具 part 不进文本）/ 计划里的目标 token 进占位符
│   │       │   │   └─ agent/ · （真实包名 com.mine.mio.core.domain.task.agent）
│   │       │   │       ├── TaskAgentContextTest.kt · 任务代理向工具透传授权、配置与回复锚。
│   │       │   │       └── TaskAgentRunnerTest.kt · 底座契约单测 10 例：单发请求体与终稿 / 单发忽略幻觉工具调用（工具集空 + 幻觉调用当没看见）/ 回环工具回填与 usage 求和（assistant 带 toolCalls、tool 带 id+函数名；两轮 usage 累加）/ 未知工具回填可读错误 / 流层失败事件原样返回 / 步数耗尽返回耗尽态（账本照出）/ 流层异常原样上抛 / 取消异常透传 / 进度事件序列（步始→**工具起跑**→工具结果→下轮步始，2026-10-22 补第三态）/ 无 usage 保持 null
│   │       │   ├── toolloop/            · （真实包名 com.mine.mio.core.domain.toolloop，与 chat/ task/ attachment/ 同属顶层包；自 feature:chat 测试随类迁移）
│   │       │   │   ├── ToolLoopBudgetTest.kt · 轮间预算估算器单测 7 例：增量口径算术 / provider 未回报走兜底 / 兜底口径算术 / 触发线 = 窗口 × 0.8 / 三家上下文超限文案全认 / 普通失败（断流·超时·空响应）不误认 / chars↔token 同尺
│   │       │   │   ├── KvCompactAndBreakerTest.kt · 验证同模型 KV 复用压缩保留主对话 tools/system 前缀与连续失败 3 次熔断器
│   │       │   │   └── ToolLoopCompactorTest.kt · 轮间瘦身、递减清旧、大结果中段裁剪与切分不变量单测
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
│   │       │   │       ├── CollectingMacroLog.kt · 宏引擎测试收集诊断条目与警告。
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
│   │       │   │   ├── DevPresetsTest.kt · 内置预设与默认标准条目对齐、独立扩展位置、启停差异、连续索引及工具门禁测试。
│   │       │   │   ├── BuiltinPresetSeederTest.kt · 内置播种、存量对齐、用户编辑保留、合并块拆分与幂等测试。
│   │       │   │   └── PresetTestSupport.kt · 预设行为测试共用夹具（非测试类，顶层 internal）：stJson（解析内联 ST 导出 JSON）+ pe（造预设条目：idx/identifier/content/marker/enabled/role）
│   │       │   ├── pipeline/
│   │       │   │   ├── PresetRequestBoundaryTest.kt · 验证预设只改变消息、切模型改变请求参数，区分温度 0 与空值。
│   │       │   │   ├── PipelineGoldenTest.kt · 对照夹具验证消息内容、角色、槽位、未替换宏和展开轨迹。
│   │       │   │   ├── PromptRouteResolverTest.kt · 模式路由解析矩阵 8 例（#47 快照制：effectiveConfig 三例——**config 在场 assertSame 原样返回零引用** / null 哨兵回退助手当前值定型一次 / 回退产物与助手后续变化无关〔防活继承后门〕+ resolvePreset 四例——config 绑定命中 CONFIG / 空串回落内置 / 悬空下沉 / 内置缺失空注入 + modeOf 直取）：内存假库注入 lambda，零 Android 依赖
│   │       │   │   ├── ChatPromptKnowledgeTest.kt · 显式宏门槛、空结果和片段字面量回归。
│   │       │   │   ├── PromptContributorPipelineTest.kt · 开放提示词贡献者、纯 Agent 无预设拼装、四级作用域热卸载及 KV 静态前缀指纹回归单测 3 例。
│   │       │   │   ├── PromptHarnessExtensionTest.kt · 动态 `MacroProvider` 作用域注入、`PROMPT_ASSEMBLE` 洋葱改写/短路接管与 `RuntimeReminderEnvelope` 单测。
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
│   │   └── src/test/java/com/mine/mio/core/domain/
│   │       ├── context/ContextViewProjectorTest.kt · 无损视图投影（隐藏/折叠/保底留尾/代码块与行区间抽取）单测。
│   │       ├── harness/HarnessContainerTest.kt · `HarnessContext` 级联回收、`EventBus` 三语义、`ServiceRegistry` 拓扑就绪与 `HarnessManifest` 单测。
│   │       ├── lifecycle/TurnPipelineRegistryTest.kt · 轮次级/流程级/步级热插拔注册表、优先级、短路、APPEND 与活动清理单测。
│   │       └── session/SessionConfigWritesTest.kt · 会话配置更新规则合同。
│   ├── session/                    · 会话事件日志与无损视图文件存储（Kotlin JVM · java-library，依赖 core:model + core:domain，零 Room/Android）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── src/main/java/com/mine/mio/core/session/
│   │   │   ├── FileContextViewStore.kt · 基于 `filesDir/context-views/` 的原子 JSON 会话无损上下文视图存储实现
│   │   │   ├── JsonlSessionLog.kt  · 写入实现：单写者（UNLIMITED Channel + 单消费者）+ seq 分配 + 行序=事实序 + 16MB 分段滚动（`<sid>.<n>.jsonl`，seq 不重置）+ 失败吞掉只记 W
│   │   │   ├── ReverseLines.kt · 按块倒读已提交的 UTF-8 日志行。
│   │   │   ├── SessionLogIndex.kt · 按分段与偏移读取会话日志尾页、旧页、增量和详情。
│   │   │   ├── FileSessionLogSource.kt · 提供分段日志重放、分页和请求快照读取。
│   │   │   ├── PromptSnapshotStore.kt · prompt 快照内容寻址（sha256；>8KB 走 gzip；同内容幂等去重；读失败 null）；`prepare()` 纯 CPU 算引用、`writeAsync()` 专用 IO 作用域异步落盘（P1-1：发送链路不再主线程写盘，`put()` 保留同步语义给单测）
│   │   │   ├── PromptCodec.kt      · List<PromptMessage> → 稳定 JSON（只抽协议无关列；编码稳定是 M0 重放等价判据）
│   │   │   └── SessionRecorder.kt  · 事件表唯一入口（turn/step/prompt/tool/assistant 八法）+ Noop 空实现
│   │   └── src/test/java/com/mine/mio/core/session/
│   │       ├── FileContextViewStoreTest.kt · 会话无损上下文视图原子读写、删会话清理与非法路径防御单测。
│   │       ├── SessionLogIndexTest.kt · 验证跨段分页、实时追读及长行重开续号。
│   │       ├── SessionLogTest.kt   · 11 例（顺序/多会话/坏行/滚动/续号/关闭后丢弃/快照往返/gzip/去重/缺快照/重放等价）
│   │       ├── JsonlSessionLogDeleteTest.kt · 验证删会话硬连接同步清除活动日志与历史轮转段。
│   │       └── RecorderTest.kt     · 4 例（编码稳定/事件序列/大结果不内联/Noop 零副作用）
│   ├── agent/                      · Agent 主循环（M1；Kotlin JVM · java-library，依赖 core:model + core:domain + core:session，零 Android）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── src/main/java/com/mine/mio/core/agent/
│   │   │   ├── AgentLoop.kt · 驱动模型请求与工具批；完整正文在工具执行前按批发布，按序交付插话并等待必需子执行回执。
│   │   │   ├── AgentLoopListener.kt · 运行生命周期、流式投影、完整正文和成品的事实回调，以及回复提交与终态后交付入口。
│   │   │   ├── AgentInbox.kt       · 提供步边界的输入领取、确认和可取消等待；依赖由本次运行指定的回执 ID 唤醒。
│   │   │   ├── SessionInbox.kt     · 维护会话插话、普通待发及回执，支持按归属与稳定执行键领取必需回执，保留其余输入的顺序。
│   │   │   ├── PendingInput.kt     · 收件箱条目、类别、预览与模型消息表示
│   │   │   └── AgentPorts.kt       · 生成循环的模型、工具、前缀配置版本号指纹、分段持久化端口与步结果契约；工具批逐项返回派遣产生的必需回执 ID。
│   │   │   ├── TurnRequest.kt    · **sealed 请求家族（P7 收官 / P6 补 replyId 上接口；#81 T9.3 自 core:kernel 下移 core:agent——执行体分派层落 core:agent 的前置，kernel → agent 单向不变）**：Send（replyId/persistedUserId/promptHistory/assistantId——UI 主路径提交前事实全随请求走；**2026-11-14 增 inboxUserId：内核待发队列送达的确定性用户行 id**）/ Regenerate（targetMessageId+replyId+前缀历史）/ Subagent（SessionTurnRequest 回调包透传，不可序列化）；接口级 `replyId` 供内核关联 KernelLive；TurnExecutor 执行缝（同文件）
│   │   │   ├── runtime/            · 运行时实现（T1.1 自 feature:chat 搬入，2026-11-02；纯 JVM 零 Android/Compose）
│   │   │       ├── GenerationIdentity.kt · 生成内当前段的统一身份快照，在安全步边界切换。
│   │   │       ├── ChatAgentPorts.kt · 生成端口适配：模型请求、统一错误恢复钩子链、逐工具结果与媒体发布、委托 `StepCompactionPolicy` 压缩、落库及当前段输入归属校验。
│   │   │       ├── StepCompactionPolicy.kt · 步级可插拔压缩策略端口（收口换模预压缩与轮间压缩）及默认 `ToolLoopCompactionPolicy` / `Noop` 实现。
│   │   │       ├── DefaultLlmRetryHook.kt · 内置瞬态网络重试钩子（priority=900）：包装 LlmRetryPolicy 429/5xx/网络瞬断指数退避重试。
│   │   │       ├── ImageOffloadRecoveryHook.kt · 内置多模态图片超限卸载恢复钩子（priority=820）：每步单次卸载最老历史图片并触发不扣次数重试。
│   │   │       ├── OverflowRecoveryHook.kt · 内置上下文溢出恢复钩子（priority=800）：单回合触发清旧压缩并改写消息表重试。
│   │   │       ├── ReplyBudgetTracker.kt · 跟踪真实请求覆盖的回复位置，在压缩和中断时保存可回放预算锚点。
│   │   │       ├── LlmRetryPolicy.kt · **LLM 请求重试纯决策（2026-11-11 立）**：4xx 致错直接停；429/408/5xx 与 IOException 瞬断梯度重试（1s×2^n + 70%~130% 抖动，Retry-After 优先，上限 30s，MAX_RETRIES=3 ⇒ 总尝试 4）；已发出内容一律不重试；**2026-11-12 补 reasonOf(e)**：重试人话原因（429 请求过频 / 408 请求超时 / 服务端错误 5xx / 请求超时 / 无法连接服务器 / 网络断开 / 网络瞬断）——UI「正在重试 n/m · 原因」的原料；13+2 例单测
│   │   │       ├── PartFlow.kt · 回复分片、工具身份和结果回填；成功工具成品即时发布，保留真实工具来源并合并重复图片。
│   │   │       ├── RequestOverrides.kt · 将请求级钩子 Modify 覆盖与异常恢复 fallbackModelId 应用至 ChatStreamRequest。
│   │   │       ├── ImagePayloadOffload.kt · 多模态图片超限错误识别与最老历史图片卸载重试辅助
│   │   │       ├── ToolBatch.kt    · 工具分段并发派发：按 ToolDefinition 执行模式切分连续并行段（默认并发 6）与独占屏障，结果按原序回填
│   │   │       ├── ResolvedTurn.kt · **P8 拆出（守 300 硬门）：逐请求解析产物**——模型+服务商+会话配置+工具表 + windowTokens/toolDefsChars 派生值（一并派生不冻结；原 ChatAgentPorts 嵌套类上提顶层）
│   │   │       ├── RoundStreamApplier.kt · 应用流式内容、原生块和用量，完整工具调用抵达时绑定参数与调用 ID。
│   │   │       └── GenerationScope.kt · 无头生成作用域：sessionId/modelId/**localTools（本地工具组勾选 = 常驻组；#67：不勾 = 沉池子靠 search_tools 揭示；MCP 无按助手/会话解析——enabledMcpTools 退役）** + resolveLocalTools（scope > 会话快照 > 助手）+ resolveModelId 解析序（采样垫底 resolveSampling 已删——#70 D11 采样归模型级，ChatAgentPorts 直读 cur.model）
│   │   │   └── orchestrate/        · 会话引擎编排（#81 服务化方案：T9.3 四管道搬家目的地；纯 JVM）
│   │   │       ├── SessionTaskResolverImpl.kt · 会话任务解析实现：会话 → 助手（显式 id 优先，回退会话归属）；仓库接口注入（SessionRepository + AssistantRepository）
│   │   │       ├── ContextBudgetImpl.kt · 上下文压缩决策实现（T9.2 自 feature:chat ChatCompressor 下沉）：读会话行快照 → CompressConfig 五件（modelId 经 TaskModelResolver(config) / windowTokens 走 resolveModelId 同发送链路取聊天模型 / trigger·keep·ratio 原样不夹范围）→ CompressionPlanner.decide → 引擎（注入 lambda 保可测，生产 = ContextCompressor::compress）→ insertSummary → 接回缝上；通知/回音留消费方（BudgetOutcome 带原因返回）
│   │   │       ├── InterventionStepRunner.kt · 使用预设、模型与受宿主授权的工具执行单个步骤。
│   │       │   ├── InterventionStepStore.kt · 认领本轮步骤、读取已完成产物及清理会话记录。
│   │       │   ├── AutomationPromptMaterials.kt · 将前置钩子产出的文本和视觉补充资料注入模型请求。
│   │       │   ├── MainRunIntervention.kt · 控制前后步骤顺序、上下文窗口、材料、活动上报与候选回复（支持 NONE/APPEND/REPLACE）。
│   │       │   ├── TurnActivityBridge.kt · 将可插拔钩子的 TurnActivity 切换桥接为成对的 AgentLoopListener 活动事件。
│   │       │   ├── HookAuditBridge.kt · 将 HookExecutionRecord 写入 SessionRecorder（hook/run）供回放审计。
│   │       │   ├── TurnModeExecutor.kt · 可插拔执行模式策略接口与 TurnModeRegistry 注册表（替代硬编码 FREE/FLOW 分支）。
│   │       │   ├── RunInterventionTurnHook.kt · 将运行干预封装为标准 TurnLifecycleHook 插入件。
│   │       │   ├── RoundAutomationTurnHook.kt · 将旧回合自动化封装为标准 TurnLifecycleHook 兼容插槽。
│   │       │   ├── MemoryExtractionTurnHook.kt · 预设驱动的记忆轮后后台提取钩子（BACKGROUND 模式 + 单游标合并防抖 + 受限记忆工具批次）。
│   │       │   ├── PreCompactionTurnHook.kt · 轮后后台预压缩钩子（BACKGROUND 模式，水位进入 `[trigger-12%, trigger]` 预热区时静默预写 `PreCompactionCache`）。
│   │       │   ├── GenerationTrace.kt · 将回复锚点、用户消息和流程任务关联到当前运行。
│   │       │   ├── ChatGenerationRunner.kt · 模型与工具解析、提示词组装及生成循环；统一经 TurnPipelineRegistry 驱动轮次级与步级钩子。
│   │   │       ├── GenerateWithPresenter.kt · 发送和重生成的回复分段、落库、版本目标与输入父锚；将当前任务的插话接纳条件交给生成端口。
│   │   │       ├── SubagentTurnRunner.kt · 执行子会话请求、支持运行中 `SessionInbox` 插话纠偏与 `SubagentLifecycleObserver` 上报，保存回复并投递终态结果。
│   │   │       ├── SendTurnPipeline.kt · 按分派快照保存输入、压缩上下文、生成并分段保存回复，工具批次间领取的子代理报告标记为同轮交付。
│   │   │       ├── GenerationErrorText.kt · 执行错误的用户可读映射。
│   │   │       ├── ReplyCommitter.kt · 回复、重生成的持久化与提交事件。
│   │   │       ├── UserTurnPreparation.kt · 人工发送的历史、开场白、压缩与原件入库。
│   │   │       ├── ReceiptDelivery.kt · 保存回执批次并构建首请求内容与回复锚点，回执独立开轮时为整批记录交付轮次标记。
│   │   │       ├── FlowTurnPort.kt · 流程执行端口：接收发送请求、分派快照、事件监听和可选的重跑版本目标。
│   │   │       └── TurnPipelines.kt · 内核分派：经 TurnModeRegistry 解析并调度发送与重生成。
│   │   └── src/test/java/com/mine/mio/core/agent/
│   │       ├── AgentLoopTest.kt    · 15 例（单步收口/工具回填/**收段回退（fake 端口不支持注入）**/followup 只入队不续跑/beforeNextStep/rewritten/assistant 原样/显式收口/取消/失败/步数闸 + **轮内注入：工具轮步首领取段1落库步2带插话** + **收口支插话：assistant 回填后继续** + **两段式领取：注入动作抛异常时插话留在档（2026-11-14 A1-steer 验收——未 confirm 不出队、异常原样上抛）**）
│   │       ├── AgentInboxTest.kt   · 13 例（快照/撤回/FIFO 单条出队/**双档物理分开**/claim TURN 口径/**升级排队→立即**/改写原位/立即档优先/恢复按 kind 还原 + **两段式领取 3 例（2026-11-14）：peek 只读不出队 confirm 才移除 / confirm 幂等且只删命中 id / peek 过的条目仍可撤回**）
│   │       ├── AgentLoopReassembleTest.kt · 4 例（**REQ 级重拼契约，2026-11-14**：每请求重组装且新前缀接回尾巴 / 轮间瘦身改写后冻结 / 溢出恢复改写后冻结 / 插话跨重拼只出现一次）
│   │       ├── runtime/BuiltInRecoveryHooksTest.kt · 内置瞬态重试、图片卸载恢复与插件高优先级 request.error 覆盖切模单测。
│   │       ├── runtime/StepCompactionPolicyTest.kt · 换模预压缩与轮间压缩统一委托 `StepCompactionPolicy` 单测。
│   │       ├── runtime/ReplyBudgetRuntimeTest.kt · 真实生成端口的工具回放、多轮计量和中断预算回归。
│   │       ├── runtime/ImagePayloadOffloadTest.kt · 多模态图片超限错误识别与最老图片卸载重试单测
│   │       ├── runtime/RunOutputReadyTest.kt · 真实生成端口验证正文批次、逐工具媒体时序、失败隔离与等待期间即时交付。
│   │       ├── orchestrate/MainRunInterventionTest.kt · 验证同一轮的具名材料、两个阶段与无效引用。
│   │       ├── AgentLoopPostStepTest.kt · 验证 onPostStep 改写消息表生效并自动冻结前缀重拼。
│   │       ├── AgentLoopHookTest.kt · 验证生成前置钩子和请求钩子能阻断模型调用，空钩子总线放行。
│   │       ├── FakeAgentPorts.kt  · 生成循环的脚本端口夹具，记录模型请求、组装和分段结果，模拟插话落库、工具回填和溢出恢复。
│   │       ├── RecordingRecorder.kt · 测试装具：只记事件类型序列与终局原因（自 AgentLoopTest 拆出守硬门）
│   │       ├── orchestrate/GenerationErrorTextTest.kt · 按错误类型映射提示。
│   │       ├── orchestrate/PreCompactionAndFallbackTest.kt · 压缩模型留空回落主模型、后台预压缩命中零等待秒切与 3 败熔断单测。
│   │       ├── runtime/            · 运行时测试：RealPortsTest 6 例 + GeminiMultiToolRoundTest 2 例（Gemini 混用工具轮流式展示收口）+ ToolImageChannelTest 3 例 + FinalParts/AppendToolImages/ToolBatch/ToolSelection 共 18 例
│   │       └── orchestrate/        · SessionTaskResolverTest 5 例（显式命中不读归属 / 显式缺失即 Failed / 缺省回退归属 / 回退后缺失 / 会话缺失不查助手）+ ContextBudgetImplTest 5 例（手动档越线落摘要接缝 / 自动档未越线 Skipped / 引擎失败 / 引擎抛异常不外抛 / 会话行不在静默）
│   ├── kernel/                     · Agent 内核调度（P1·T1.2；Kotlin JVM · 依赖 model+domain+session+agent，零 Android）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── src/main/java/com/mine/mio/core/kernel/
│   │   │   ├── KernelApi.kt        · 内核收敛接口：实时交互 runInteractive、空闲直跑 tryStartIfIdle、通用提交 submit、停止/恢复/交接、临时维护 withSessionSuspended、原子销毁 destroySessions 及状态观察。
│   │   │   ├── KernelStore.kt · 内核运行、待发、目标持久化及终态与回复的原子提交契约。
│   │   │   ├── FileKernelStore.kt · 持久化在途运行、收件箱和目标（Mutex 串行化 load 与后台 drain 写盘），冷启动时合并主库终态。
│   │   │   ├── KernelStoreWire.kt · 统一编码收件箱及目标的文件快照。
│   │   │   ├── KernelRecovery.kt · 共享内核启动恢复任务，按到达顺序在恢复后接纳普通输入。
│   │   │   ├── KernelRunRecordWire.kt · 运行记录的兼容编解码。
│   │   │   ├── SessionSlot.kt · 单会话调度状态槽：收敛 SessionMode 七态（IDLE/PREPARING/RUNNING/STOPPING/STOPPED/SUSPENDED/DESTROYED）及全部状态迁移。
│   │   │   ├── KernelTurnRouting.kt · 统一邮箱路由（含 workspaceBindingId 后台回投）、陈旧绑定清理、Goal 失效过滤与交接取件。
│   │   │   ├── AgentKernel.kt · 会话运行调度与执行入口，提供状态观察、有序交付事件及后台成品发布。
│   │   │   ├── AgentKernelOps.kt   · AgentKernel 内部交互编排、维护态、快照恢复、清场与执行收尾逻辑。
│   │   │   ├── KernelHistoryRuns.kt · 投影当前会话的内核运行记录与来源。
│   │   │   ├── RunProgress.kt · 运行事实、相位与终态结算，生成批次输出标识并隔离子代理的外部输出归属。
│   │   │   ├── RequiredChildSettlement.kt · 子执行终态到必需父回执和完成回调的统一结算。
│   │   │   ├── KernelRunSignals.kt · 内核事件广播与信封序号；完整输出和生命周期进入独立有序队列，避免流式增量淹没交付。
│   │   │   ├── TurnMachine.kt     · **P8 T8.1 回合相位状态机**：`TurnPhase` 七相位（ASSEMBLING/AWAITING_FIRST/STREAMING/TOOL_EXECUTING/AWAITING_ROUND/COMPLETED/FAILED）+ 合法转移表单一权威（终态可重臂——FLOW 一 run 多回合；取消不经相位 = run 级终局）；非法事实不转移（保持上一合法相位，上报口纪律不抛；穷举单测锁表）
│   │   │   ├── KernelLiveRegistry.kt · 会话在飞轮注册表，按运行 ID 校验更新和收尾。
│   │   │   ├── KernelGoalStore.kt  · 目标状态和只读投影、条件写入、续轮停止与完成清理
│   │   │   ├── KernelHostPorts.kt  · 宿主接入会话创建、删除、助手列表、会话列表与时间线查询。
│   │   │   ├── KernelEvent.kt · 内核事件与类型常量，包含流式投影、运行终态和带来源及稳定标识的完整输出。
│   │   │   ├── wire/              · wire 协议层（#81 T10.2）：传输层（进程内/AppFunctions/ADB/未来 WS）共用的编解码面
│   │   │   │   ├── KernelWire.kt · 内核事件与请求的 JSON 编解码，完整输出保留标识、成品和归属。
│   │   │   │   ├── KernelWireParts.kt · part 编解码（2026-11-12 自 KernelWire 拆出守 300 硬门；八型含 a2ui）：encodeParts/decodeParts 扩展件 + encodePart/decodePart 私有件；未知 part type 解码侧跳过（坏行跳过纪律）
│   │   │   │   ├── KernelWireStatsCodec.kt · 实时统计 wire 编解码（自 KernelWire 拆出守 300 硬门）：usage 三项 + stats 五项全编解码；坏载荷 → null 解码侧回退全零件（容忍不炸）
│   │   │   │   ├── KernelWireOutputCodec.kt · 完整输出的标识、正文、成品与来源编解码，缺省字段保持空值语义。
│   │   │   │   └── agui/          · AG-UI 方言桥（独立可删位：官方出 Kotlin Agent SDK 即整删换 adapter；方案 = design/功能/事件流方言桥/方案.md）
│   │   │   │       ├── AguiEventTypes.kt · AG-UI 1.0 type 字面量单一权威（宽容子集登记：强制面 5 型 + Text/Reasoning/ToolCall 三流式家族；STATE/SUBAGENT/ACTIVITY/RAW/CUSTOM 不登记不合成）+ outcome 取值常量（成功缺省不发、取消必须显式）
│   │   │   │       └── AguiWire.kt · 内核事实与 AG-UI 的协议转换、消息边界和用量映射；完整输出不重复转换为文本增量。
│   │   │   └── KernelTypes.kt · 会话调度模式（SessionMode/StopReason/InteractiveResult）、运行状态、在飞相位与会话快照视图（统一 isBusy/isStopped/pendingCount）。
│   │   └── src/test/java/com/mine/mio/core/kernel/
│   │       ├── KernelConvergenceTest.kt · 内核收敛回归：维护态还原、后台回投统一邮箱不锁忙、二次停止取消交互、活跃销毁零崩与失效 Goal 跳过。
│   │       ├── KernelApiTest.kt    · 14 例（runId+RUNNING / **同会话第二次提交（2026-11-13 改断言：busy Send 入会话 inbox 而非内核队列）** / 排队项自动续跑 / 取消在飞 / **取消排队（改断言：inbox 路由项一并摘除）** / 未知 id / 跨会话并行 / turn+step 可见 / RunSource 透传到执行体 / 未装配 executor 可读失败 / **P6：replyId 气泡锚落进在飞态** / **P8：liveFor 回合相位随事实转移且随 run 终局清空（七相位全链）/ 步边界换模上报进内核事件流** / **重试态随事实亮灭（onRetry 落 KernelLive.retry、不改相位；首字到达即清）**；假执行体 = 可闸 TurnExecutor）
│   │       ├── KernelSubagentCascadeTest.kt · 父停机级联取消默认子代理、保留 detach 子代理与恢复发送 resumed 标记单测。
│   │       ├── KernelDriverTest.kt · **驱动器续跑 8 例（2026-11-13 单队列改造验收 + 2026-11-14 C1 held 验收）**：busy Send 入 inbox 收口后按 FIFO 续跑不被并发提交插队（插话先于子代理回报 + 来源透传）/ inbox 空才轮到内核队列（Regenerate 不进 inbox）/ 立即档优先于排队档 / 停止当前轮后照常消费队列（程序化取消语义保留）/ await 对路由排队号在续跑完成后兑现 + **C1 三例：cancelSessionAndHold 挂起后收口不自动续跑且排队项留档 / 挂起后 submit 即显式继续恢复消费 / 普通取消（cancelSession）不挂起**——逐轮闸门假执行体记录请求文本与来源
│   │       ├── RunContextBoundaryTest.kt · 兼容回执前缀、Stop 恢复握手及 wire/文件恢复授权隔离。
│   │       ├── ReceiptDeliveryTest.kt · 收口合批、两条普通待发独立开轮、显式恢复及写入失败的回归。
│   │       ├── ActiveReceiptDeliveryTest.kt · 工具批次间顺序交付、同轮标记、任务归属、重生成版本与写入中断测试。
│   │       ├── RequiredChildSettlementTest.kt · 验证显式依赖的子执行在成功、取消、准备失败及子会话消失时，向父会话结算一次。
│   │       ├── TurnMachineTest.kt · **P8 T8.1：8 例**（转移表穷举对拍 / 完整回合走查 / FLOW 终态重臂 / 失败重臂 / 非法事实不转移 / 自指返回 false / 工具执行中直达 FAILED / 步0插话回退收段直达 COMPLETED）
│   │       ├── MessageSourceContractTest.kt · RunSource↔MessageSource 镜像契约 2 例（2026-11-04 #68）：每个 RunSource.name.lowercase() 都是合法 MessageSource 字面量 / 每个 MessageSource 常量都有 RunSource 来源——写入侧换算改名即红，杜绝落库字面量与 UI 映射静默失配
│   │       ├── FileKernelStoreTest.kt · 运行账、旧格式收件箱、作用域接管和删除回归。
│   │       ├── KernelRunOutcomeTest.kt · 取消、跳过、失败终态及失败运行ID归属回归。
│   │       ├── KernelOutputReadyTest.kt · 输出标识、来源隔离、直接结果交付及终态不重复回放测试。
│   │       ├── KernelDeliveryEventsTest.kt · 密集增量与慢消费下的可靠交付、广播关闭及后台媒体和正文顺序测试。
│   │       ├── KernelTaskProgressTest.kt · 模型输出类型、重复请求与跨运行隔离回归。
│   │       ├── KernelRecoveryTest.kt · 3 例（未收尾标中断且不起执行 / inbox 只恢复一次 / 新一轮 submit 清中断标记）
│   │       ├── KernelGoalTest.kt · 目标读写、续轮、完成期限与持久化恢复测试
│   │       ├── AutomationDeliveryConfigTest.kt · 以真实会话管线验证任务覆盖只作用于已有目标的本轮执行。
│   │       └── HeadlessTurnTest.kt · 3 例（验收 A：内核+注入 executor 内组真端口+真日志+假网络；正常回合事件序列与快照对齐 / 取消 aborted / 失败 failed；不 import feature）
│   │       └── ServiceTurn 三件（#81 验收 D）：ServiceTurnFakes.kt（仓库族假件：会话/助手/模型/服务商/消息〔线性链近似，appendUser·appendAssistant·regenerate·resetAfter 真实现〕/脚本网络/设置〔只真实现 userProfile〕/内置默认预设回落/世界书/正则/描述/MCP）+ ServiceTurnStack.kt（工具面假件 + FakePresenter〔登记/落库/摘除全记录〕+ buildTurnStack 全栈装配：真 TurnPipelines 四管道 + 真 SendTurnPipeline/SubagentTurnRunner + 真 ChatGenerationRunner/ChatPromptAssembler + 假网络预算 null + getTimelineFn 快照接线）+ ServiceTurnTest.kt 7 例（自持 Send 内核自落用户行经端口落回复 / UI 姿态预办尊重不重落 / 工具轮两步收口回填 Tool part / Regenerate 用户目标清下游重答 / 助手目标原位替换 persistRegenerate / Subagent 真管线自持直落 messageRepo+终局回调 / **信封流与快照（T10.3：先订阅后提交中途接入——seq 单调不重复 + 每 wire 信封编码往返活体校验 + snapshot 终局拿全）**）——不 import 任何 feature.*，内核自持一轮的机器证明 · ServiceTurnStack.kt 装配测试执行体；ServiceTurnTest.kt 验证发送、重生成、子代理和事件协议。
│   │       └── ToolGateEndToEndTest.kt · **`{{hasTool::*}}` 门禁全链端到端 3 例**（2026-11-14，用户质疑「确定这几个宏能用吗」后补的接缝测试）：真 TurnPipelines + SendTurnPipeline + ChatGenerationRunner + ChatPromptAssembler，只假仓储/网络/表现层——① **提示词里声明的工具 ≡ 该次请求体 `tools` 字段**（逐名 `declared == exposed` 对拍，「门禁不会撒谎」的机器证明，需真请求才能验）② 未勾组全塌空不泄漏宏语法 ③ 只开部分组逐条独立开闸（StubToolCatalog 两件、助手只勾一组）。配套：ScriptedStream 增 requests 留档、FakePresets/buildTurnStack 增可选注入、StubTool 只声明不执行；首跑即抓到「助手未绑 presetId ⇒ 落回内置地板 ⇒ 门禁条目没进 prompt」的真接线 bug
│   │       └── wire/ · 内核 wire 协议测试。
│   │           ├── KernelWireTest.kt · 内核事件和请求往返、字段兼容与类型常量契约测试。
│   │           ├── KernelOutputWireTest.kt · 完整输出的来源和媒体往返、缺省字段及 AG-UI 避免重复文本测试。
│   │           └── agui/
│   │               └── AguiWireTest.kt · 桥契约门 12 例（逐内核型映射断言 = 方案 §3.2 期望值 / 括号配对与完整流首尾纪律 / 取消显式 outcome / failed 去重与补发 / usage 会计 / 无头事实丢弃 / 入向宽容解析）——方言冻结的机器门
│   │   └── src/testFixtures/kotlin/com/mine/mio/core/kernel/
│   │       └── ServiceTurnFakes.kt · 内核和生产运行时测试共享的仓库与模型流夹具。
│   ├── flow/                       · 流程编排引擎（#65 M1；Kotlin JVM · 依赖 model+agent，零 Android——headless 可测）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── src/main/java/com/mine/mio/core/flow/
│   │   │   ├── FlowGraphValidator.kt · 装配期验证器（M3 终局卡后）：空图/重复 id/边端点存在/无边指 START/**无边离开 END**/保留字 id/START 出边恰一条/**终局边规则**（→END 必须是唯一出口 + 无路由标签）/**每节点必须有出口**/**至少一条终局边**/**分支节点规则**（出度>1：非空 route 标签唯一 + 至多一条默认边）/**环检测前置**（DFS 三色；环图常同时缺终局边，报环更准；条件环=M4）/孤岛拒收；失败 = FlowValidationException 可读文案
│   │   │   ├── FlowGraphNormalizer.kt · 旧图兼容 + 特殊节点定位（M3）：`ensureTerminalEdges` 给「无出边的终端节点」补 →END 终局边（已有即跳过）；`ensureSpecialPositions` 首次把起点卡（默认 40,16）与终局卡（内容底部+160）位置写进 payload（已定过原样返回——系统永不自动移动，只有用户拖才变）；`ensureEnd` = 两者串联；纯函数不落库（载入 / mutate 各自调用）
│   │   │   └── FlowEngine.kt · 流程引擎：节点链调度、路由选边、宏与信息结果注入，接入可插拔 FlowLifecyclePipeline（图前/节点前/节点后/图后）。
│   │   │   ├── ParallelInfoStage.kt · 父 run 内结构化并行：并发限额、超时、取消、结果汇聚与失败阻断。
│   │   │   └── execution/
│   │   │       ├── FlowMainPrompt.kt · 流程主节点输入和历史构建。
│   │   │       ├── FlowNodeExecutor.kt · 流程节点协作、任务记录与最终回复，仅向外转发可见主节点的完整输出。
│   │   │       ├── FlowTaskLive.kt · 并行任务实时进度与模型请求等待态投影。
│   │   │       ├── FlowTurnService.kt · 生产 FLOW 执行与提交结算，经 TurnPipelineRegistry 接入轮次级与流程级可插拔钩子。
│   │   │       └── FlowUsageTotals.kt · 合并父流程内的模型用量。
│   │   └── src/test/java/com/mine/mio/core/flow/
│   │       ├── execution/VideoFlowOutputTest.kt · 视频提交回执传至下游节点。
│   │       ├── FlowEngineTest.kt   · 执行链（headless）：顺序链全链（传递统一律+事件序+isFinal 唯一）/ 宏展开（登记簿+flow.input+未命中保留）/ 自定义输入槽覆盖信物 / 历史策略 NONE·FULL / **分支四例**（标记剥离进登记簿·全角冒号命中·无标记回落默认边·无默认边可读失败）
│   │       ├── FlowEngineLifecycleTest.kt · 流程级可插拔钩子测试：改输入、跳节点、改路由、短路与活动事件成对上报。
│   │       ├── ParallelInfoStageTest.kt · 并行汇聚、限流、失败保留、取消、超时与结果格式测试。
│   │       └── FlowGraphRulesTest.kt · 装配期规则：空图 / 环（前置报环）/ 孤岛 / 多默认边·标签重复拒收 + 带标签分支合法 / **终局结构六例**（终局边带标签·非唯一出口·节点无出口·无终局边·END 作节点 id·边离开 END）/ **归一化**（补终局边通过验证且幂等）
│   │       └── execution/
│   │           ├── FlowExecutionIsolationTest.kt · FLOW 运行与投影隔离回归。
│   │           └── FlowMainPromptTest.kt · 流程主节点提示词与历史回归。
│   ├── runtime/                   · 无界面 Agent 用例装配模块（纯 JVM · java-library，零 Android 依赖）
│   │   ├── build.gradle.kts
│   │   ├── src/main/java/com/mine/mio/core/runtime/
│   │   │   ├── AgentRuntime.kt · 进程运行时和一次性恢复门。
│   │   │   ├── BuiltinSlashCommands.kt · 内置斜杠命令注册器（/help、/status、/mode、/compact、/skills，全部零 Token 短路直答）。
│   │   │   ├── HeadlessBootstrap.kt · 跨平台共享无头启动引导（内置提供商/默认助手/预设/记忆沉淀任务幂等播种 + 选中纠偏 + 派生清扫，`:app` 与 `:server` 共用）。
│   │   │   ├── AgentRuntimeFactory.kt · 内核、自由回复、FLOW、回执和工具边界装配。
│   │   │   ├── RuntimeAgentCommands.kt · 会话执行、消息与待发用例。
│   │   │   ├── RuntimeAgentQueries.kt · 执行状态、结果及时间线查询。
│   │   │   ├── RuntimeAutomationTurns.kt · 关联运行标识的确认式自动化投递。
│   │   │   ├── CompositeBackgroundJobCenter.kt · 聚合全部 JobProvider（Shell / MCP / Media）为单一后台作业中心。
│   │   │   ├── PluginHostApiImpl.kt · 插件会话、助手、模型、消息和 Agent 宿主实现；提交前分配运行标识并绑定输出来源。
│   │   │   ├── PluginHostExtendedApiImpl.kt · 二期扩展宿主 API 实现：封装工具直调（禁插件递归）、记忆、知识库与预设/世界书/正则读写。
│   │   │   ├── PluginMediaApiImpl.kt · 插件媒体读写、视频导出与宿主文件流适配。
│   │   │   ├── PluginMediaFiles.kt · 媒体引用解析、文件指纹和分段宿主流读取，避免视频整体进入 JS 内存。
│   │   │   ├── PluginVoiceApiImpl.kt · 插件语音实现：直连 VoiceProfiles / Tts / Asr 仓库提供语音合成与转写。
│   │   │   ├── PluginWorkspaceApiImpl.kt · 插件工作区与资产实现：直连 WorkEnv、Flow、Automation、Skill 与 SessionFork 仓库。
│   │   │   ├── PluginConfigAndProviderApiImpl.kt · 插件配置与凭据实现：直连 Settings、Config、ChatSelection、Stats、Provider、Model 与 McpServer 仓库。
│   │   │   ├── PluginSystemApiImpl.kt · 插件系统与运维实现：直连 Backup、StorageCleaner、NetworkLog、SystemPermission、MobileStatus 与 PetSettings 仓库。
│   │   │   ├── PluginDaemonRunner.kt · 插件启动与轮询、有序事件派发；订阅先于启动，完整输出按发起方与读取权限分流。
│   │   │   ├── PluginOutputDelivery.kt · 完整正文和后台成品的统一事件转换及订阅权限分流。
│   │   │   ├── RuntimeBackgroundDelivery.kt · 后台结果回投与终态观察者；静默任务仍通知成品消费者。
│   │   │   ├── RuntimeInteractions.kt · 可信客户端交互处理与根会话待确认查询。
│   │   │   ├── RuntimePresentation.kt · 内核进度、待确认状态和事件的只读适配。
│   │   │   ├── RuntimeSessionSend.kt · 人工发送、创建会话及提交。
│   │   │   ├── RuntimeTimeline.kt · 已提交时间线变化的进程投影。
│   │   │   ├── SessionLifecycle.kt · 会话树停机与删除清理。
│   │   │   ├── SubagentSnapshotStore.kt · 子代理状态快照持久化与冷启动 `lost` 对账（`filesDir/subagents/<id>.json`）。
│   │   │   ├── SubagentStallMonitor.kt · 后台子代理无进展停滞监控（15m 指数退避至 4h、审批期暂停计时与出队前二次复核）。
│   │   │   ├── SubagentSupervisor.kt · 子代理运行监督器：衔接 `SubagentLifecycleObserver`、快照对账与停滞提醒投递。
│   │   │   └── WorkspaceBindingService.kt · 工作目录校验和工作区绑定切换。
│   │   └── src/test/java/com/mine/mio/core/runtime/
│   │       ├── BuiltinSlashCommandsTest.kt · 验证 /help、/status、/mode（含 FULL 确认挑战）、/compact 与 /skills 端到端闭环。
│   │       ├── AgentRuntimeFactoryTest.kt · 生产工厂无头集成测试，覆盖 FLOW 节点与子任务的预设继承及回复落库。
│   │       ├── InterventionRuntimeTest.kt · 验证两种主运行模式下的预设、模型、工具组、图片和单次提交。
│   │       ├── PluggableTurnAndFlowTest.kt · 生产运行时热插拔回归：自定义轮次钩子/活动事件/热拔除、后置 APPEND 追加配图、流程路由覆写与执行模式热替换。
│   │       ├── RuntimeAutomationHistoryTest.kt · 在模型请求和子会话消息中核对 fork 历史的角色、顺序及用户输入。
│   │       ├── RuntimeAutoCompressionTest.kt · 人工发送跨过压缩阈值时的模型请求、摘要历史、后续对话及压缩失败回退测试。
│   │       ├── RuntimeReceiptAttributionTest.kt · 通过生产运行时复现 21＋2 次请求与收口后回执开轮，对照主 run ID、回执归属、消息分段及模型收到的正文。
│   │       ├── UnifiedAsyncPipelineTest.kt · 统一后台作业多源聚合与回执正文截断/产物格式化单测。
│   │       ├── PluginHostApiAndDaemonTest.kt · PluginHostApiImpl 模型继承建会话、PluginDaemonRunner 隐私隔离及定向 WS 事件顺序派发与停用释放单测。
│   │       ├── PluginRunFailureDeliveryTest.kt · 生产运行时的即时及排队提前失败通知、runId归属与插件权限隔离回归。
│   │       ├── PluginOutputDeliveryTest.kt · 生产运行时验证首包、正文批次、工具媒体、FLOW 与后台续跑来源。
│   │       ├── PluginHostExtendedApiTest.kt · 二期扩展宿主 API（tools 防递归拦截、memory、knowledge、presets/worldbooks/regex）单测。
│   │       ├── PluginMediaApiImplTest.kt · 媒体元数据、视频导出、Base64 限额及删除保护测试。
│   │       ├── PluginMediaFilesTest.kt · 媒体引用、指纹、范围读取及宿主流字节一致性测试。
│   │       ├── PluginVoiceApiImplTest.kt · PluginVoiceApiImpl 自动选取启用配置完成 TTS 合成与 ASR 转写单测。
│   │       ├── RuntimeRequiredReceiptsTest.kt · 生产运行时验证分批回执、可选派遣、异归属插话与停止，核对模型超限重试时首次交付的回执仍逐份保留原文。
│   │       ├── RuntimeStopAndSendPendingTest.kt · 复现取消收尾、待发接手和回执并发，核对实际模型输入、原附件、运行身份和队列顺序。
│   │       ├── RuntimePendingHandoffRecoveryTest.kt · 使用文件账本检查交接期间重启时选中项的归属及其余待发的顺序。
│   │       ├── SubagentSupervisionTest.kt · 子代理冷启动 `lost` 对账幂等性与无进展停滞指数退避/审批暂停单测。
│   │       └── RuntimeQueuedInputTest.kt · 普通输入在前轮收口前后送达及首条发送准备期间的顺序回归。
│   ├── database/                   · Room 持久化（KMP：`android` + `jvm`，Room 2.8.5 + BundledSQLiteDriver + kspAndroid/kspJvm）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（`kotlin.multiplatform` + `com.android.kotlin.multiplatform.library`，无迁移链，清库重建是唯一升级路径）
│   │   ├── src/jvmTest/kotlin/com/mine/mio/core/database/
│   │   │   ├── DaoBehaviorTest.kt · 消息树与可重入嵌套事务真库测试（纯 JVM + BundledSQLiteDriver，零 Robolectric）
│   │   │   └── DaoCrudTest.kt · Room 真库验证表结构、资产级联、组边界、游标和复合配置主键
│   │   ├── src/androidMain/kotlin/com/mine/mio/core/database/di/DatabaseAndroidModule.kt · Android 端 `databaseModule`（原 getDatabasePath 路径 + BundledSQLiteDriver）
│   │   ├── src/jvmMain/kotlin/com/mine/mio/core/database/di/DatabaseJvmModule.kt · 桌面/服务器 JVM 端 `databaseJvmModule(dir)` 与内存测试工厂
│   │   └── src/commonMain/kotlin/com/mine/mio/core/database/
│   │       ├── dao/AgentConfigDao.kt · 按复合所有者读写配置，清理无主行。
│   │       ├── entity/AgentConfigEntity.kt · 按所有者保存基线、覆盖、来源与版本。
│   │       ├── db/MioDatabase.kt · 主库 v61（`@ConstructedBy` + `expect object MioDatabaseConstructor`），包含消息、配置与运行终态表。
│   │       ├── db/VideoDatabase.kt · 视频独立 Room 库（`@ConstructedBy`）、唯一操作索引及恢复调度 DAO。
│   │       ├── db/UsageDatabase.kt · 持久化用量账本独立 KMP Room 库 `usage.db`（`daily_usage` 原子累加表 + `usage_node_meta` 节点档案，无外键不随删会话清零）。
│   │       ├── db/FlowExecutionDatabase.kt · 流程运行独立 Room 库（`@ConstructedBy`）：运行快照与事件，按会话及 run 建索引。
│   │       ├── db/RoomTransactions.kt · 跨平台可重入写事务扩展 `RoomDatabase.inWriteTransaction`（同协程 SAVEPOINT 嵌套事务）。
│   │       ├── entity/             · 16 实体
│   │       │   ├── AssistantEntity.kt · 助手身份、人设及显示设置。
│   │       │   ├── ProviderEntity.kt  · 提供商实体（单份 base_url/path + type/apiKey/enabled/sort_order + **thinking_passback（2026-11-10 思考回传开关，默认 1）**——格式创建即定型；**api_key 列存密文 `enc:v1:`**，域模型由 ApiKeyCipher 解密；**provider_kind 列存 MODEL/VOICE**，默认 MODEL，语音仓显式写 VOICE）
│   │       │   ├── ModelEntity.kt · 模型持久化，含温度、Top P、最大输出、思考和能力配置。
│   │       │   ├── SessionEntity.kt · 会话身份、谱系、当前目录与工作区绑定代次。
│   │       │   ├── RunTerminalEntity.kt · 按 run ID 保存终态，随所属会话级联删除。
│   │       │   ├── MessageEntity.kt   · 消息（★树节点：parent/swipe/version；prompt/completion/cached 三列 2026-10-17 语义升级「末轮快照→本次生成累计」+ last_prompt/last_completion/last_cached 三列 = 最后一轮真实 usage〔2026-10-22 上下文环〕+ stats_* 五任务级统计列〔请求数/模型·工具耗时/TTFT 和与计数，v29〕+ **source 消息来源列**〔v48，2026-11-04：MessageSource 小写字面量，null=旧行→读侧回落 user〕）
│   │       │   ├── MessagePartEntity.kt · Room 消息分片行，定义正文、摘要、工具和思考分片的存储字段，另用 receipt_placement 行保存回执的交付轮次。
│   │       │   ├── McpServerEntity.kt · MCP 服务器实体（transport/url/command/args/headersJson/enabled/sort_order；**args = JSON 数组列**——参数自由文本可含逗号，旧逗号拼接读侧宽容兼容，2026-11-03）
│   │       │   ├── FlowEntity.kt  · 流程图表 `flow`（#65 M0，v46：id 主键 + payload=FlowGraph 整包 JSON 单列单一真相 + created_at/updated_at 投影；坏 JSON 读侧回 null 记 W）
│   │       │   ├── AutomationEntity.kt · 自动化任务、运行历史和按任务及会话隔离的轮次游标。
│   │       │   ├── PresetEntity.kt · 预设名称与 system 消息合并设置。
│   │       │   ├── PresetEntryEntity.kt · 预设注入条目与编辑标记。
│   │       │   ├── WorldBookEntity.kt · 世界书头实体（world_books：owner_assistant_id null=全局/非null=助手私有，FK→assistant 级联）
│   │       │   ├── WorldBookEntryEntity.kt · 世界书明细实体（world_book_entries：复合主键 world_book_id+entry_id，FK→world_books 级联；keys/position/order 等 + case_sensitive/match_whole_words ST matchKeys 匹配选项两列（v18））
│   │       │   ├── RegexScriptEntity.kt · 属于预设或正则组的有序条目及其查找替换、适用位置和深度参数。
│   │       │   ├── RegexGroupEntity.kt · 共享或助手私有组。每个助手最多一个私有组。
│   │       ├── dao/                · 12 DAO
│   │       │   ├── AssistantDao.kt  · 助手 DAO（getAll suspend 直查 = observeAll 同排序的写后立读口——Flow 值经 invalidation 异步重发射；含悬空软引用清扫 clearOrphanModelRefs = @Transaction 包三个 UPDATE：model_id 指不到 model 行 → NULL、compress_model_id 同况 → ''、image_model_id 同况 → ''（2026-10-18 v31 起），写回值与写入路径逐字一致；删模型 / 删提供商两处调用）
│   │       │   ├── ProviderDao.kt   · 提供商 DAO
│   │       │   ├── ModelDao.kt      · 模型 DAO（含 findIdByWire：(provider_id, wire_id) 查重）
│   │       │   ├── SessionDao.kt    · 会话 DAO（observeByAssistant 按 session_type='MAIN' 过滤侧边栏 / **observeAllMain（v2：全部主会话——自动化「指定会话」锚选择器）+ mainSessionIds（v2：Rounds 冷启补评逐会话扫描）** / **observeChildren 收口只列 SUBAGENT（2026-11-09 面板分家）** / **沉淀会话三查询：observeMemoryChildren（会话域）/ observeGlobalMemorySessions（全局域，builtin_system 名下）/ observeMemorySessionsOfAssistant（助手域源会话并集）** / childIds 按 parent_session_id + SUBAGENT / **idsByAssistant（2026-11-03 删助手前收集会话清单）** / sweepOrphanChildren 按 session_type='SUBAGENT' 扫锚悬空行 / upsert / touch / delete + **subtreeIds（WITH RECURSIVE 取根+全部后代，删会话连子代理/孙代一起删；parent_session_id 是软引用无 FK，2026-10-31）** / latestWithMessages（删除回退：EXISTS message 判真实对话 + 置顶/活跃序取首条））
│   │       │   ├── RunTerminalDao.kt · 插入运行终态并支持启动和流程查账。
│   │       │   ├── MessageDao.kt    · 消息 DAO（树·版本查询 + hasAnyInSession 会话空判定 + **insertAll 批量插入（2026-11-09 分叉/fork 事务体：整批新行一次落库，id 均为调用方重铸）** + loadHomeUsageSnapshot 主页统计单遍聚合（口径 → design/功能/主页统计/方案.md；⚠ role 过滤值由调用侧传 ChatRole.User.name 不写字面量）+ reparentChildren 孩子整体改挂（⚠ 只准在 newParentId 行尚不存在时调用，否则新行自环⇒下游从时间线静默消失）+ HomeUsageSnapshot 投影类）
│   │       │   ├── MessagePartDao.kt · 读写消息分片，支持时间线分页、附件引用与回执标记删除。正文检索和用量统计排除回执展示元数据。
│   │       │   ├── McpServerDao.kt  · MCP 服务器 DAO（observeAll/getById/upsert/delete）
│   │       │   ├── FlowDao.kt     · 流程图 DAO（#65 M0：observeAll 更新时间倒序/getById/upsert/deleteById）
│   │       │   ├── AutomationDao.kt · 自动化任务、运行历史和轮次游标读写。
│   │       │   ├── PresetDao.kt     · 预设 DAO（头+明细聚合：observeAll/getById/getEntries/replacePreset 事务重建明细）
│   │       │   ├── WorldBookDao.kt  · 世界书 DAO（头+明细聚合：observeGlobal/getById/getByIds/getByOwner（创建序，组装+ensurePrivateBook 用）/getEntries/replaceWorldBook 事务，无 observeByOwner）
│   │       │   ├── RegexScriptDao.kt · 正则 DAO（observeGlobal/observeByOwner/observeByPreset/observeByGroup（管理 UI 反应式）/getByPreset（组装·导出一次性取）/getById/getByIds/getByOwner/upsert/deleteById/deleteByGroupId（删组级联））
│   │       │   ├── RegexGroupDao.kt · 全局正则组 DAO（observeAll + observeGroupCounts（GROUP BY 聚合流）双流星库层 combine / countScripts / getById / upsert / deleteById + GroupScriptCount 投影）
│   │       └── di/DatabaseModule.kt · 跨平台 `databaseCoreModule`：三库公共装配（BundledSQLiteDriver + fallbackToDestructiveMigration）与全部 DAO 单例注册。
│   ├── datastore/                  · DataStore 设置（纯 JVM · java-library · datastore-preferences-core 1.2.1 + 依赖 core:model）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（kotlin.jvm + java-library + JUnit5）
│   │   ├── src/main/java/com/mine/mio/core/datastore/
│   │   │   ├── SyncMirrorPrefs.kt · 轻量同步键值端口（`SyncMirrorPrefs` / `NoOpSyncMirrorPrefs` / `PropertiesSyncMirrorPrefs`，Android 端由 `core:repository-android` 注入 SharedPreferences 实现）。
│   │   │   ├── SettingsDataStore.kt · 个性化设置底层读写（createWithPath 零 Context；主题/档案/特效同步更新 SyncMirrorPrefs 镜像）。
│   │   │   ├── CustomThemeStore.kt · 在同一 Preferences 事务内维护自定义主题列表及选中 ID。
│   │   │   ├── PetSettingsDataStore.kt · 保存桌宠目标、模型、分辨率、TTS 绑定和开关。
│   │   │   ├── PreferenceSettingsDataStore.kt · 读写内容渲染、聊天显示、行为及调试偏好，更新首帧同步读取的镜像。
│   │   │   ├── PreferenceMirror.kt · 同步读取的偏好镜像，供设置和聊天首帧使用。
│   │   │   ├── EffectMirror.kt · 特效偏好的首帧同步快照，随 DataStore 特效流更新。
│   │   │   ├── ThemeMirror.kt · 主题四键 SharedPreferences 镜像（internal，theme_mirror 微型 SP 文件：write 随主题流发射顺写 + snapshot 同步读出供 MainActivity 首帧 initialValue——根治「先默认主题 1-2 秒后闪切」；DataStore 仍为唯一权威源，镜像失效最坏 = 闪一帧等同旧行为）
│   │   │   ├── ProfileMirror.kt · 用户档案三键 SP 镜像（internal，profile_mirror：名称/头像/设定；write 随 userProfile 流发射顺写 + snapshot 同步读出；供头像共享元素两端与聊天页用户头做 initialValue——根治转场首帧飞兜底首字母「M」〔overlay 画的是目标端冷组合首帧〕；DataStore 仍为唯一权威源，镜像失效最坏 = 闪一帧等同旧行为）
│   │   │   ├── StartupMirror.kt · 启动指针四键 SP 镜像（internal，startup_mirror：模型/助手/会话三指针 + restoreLastSession 开关；写入=指针落盘处顺写 + Bootstrap 每次冷启权威回填；供 ChatSelection 构造期同步读首帧预填，镜像失效最坏=退回异步路径；writeAssistantAndSession 助手+会话两键单次提交，防「新助手+旧会话」错配）
│   │   │   ├── SelectionDataStore.kt · 选中态底层读写（模型/助手/会话指针 3 键重启恢复；三 set 顺写启动镜像 + startupSnapshot()/syncStartupMirror() 镜像两口；setAssistantAndSession = 一次镜像提交 + 一次 edit{} 写双键 ⇒ DataStore 与 SP 镜像双双原子）
│   │   │   ├── ToolDescriptionDataStore.kt · 工具描述覆盖底层读写（工具名→描述 JSON 落盘 1 键）
│   │   │   ├── SessionPermissionDataStore.kt · 计划模式会话 ID 集合
│   │   │   ├── ToolSettingsDataStore.kt · 工具配置 Preferences 读写，保存 Gateway Key、Hanime Cookie、MCP 长时任务和网页搜索配置。
│   │   │   ├── ClientActivityDataStore.kt · 客户端本机冷启动次数与打开活跃天数 4 键标量存储。
│   │   │   ├── VideoProfileStore.kt · 视频专属 Preferences 文件。
│   │   │   ├── AdvancedImageProfileStore.kt · 高级配置的独立 Preferences 文件。
│   │   │   └── di/DataStoreModule.kt · 设置及专用 DataStore 装配，包含高级图片配置存储。
│   │   └── src/test/java/com/mine/mio/core/datastore/
│   │       ├── AdvancedImageProfileStoreTest.kt · 多记录并发编辑、删除与恢复。
│   │       ├── CustomThemeStoreTest.kt · 旧 JSON、单事务、并发写入及失败保留测试。
│   │       ├── DataStoreCoreJvmTest.kt · 纯 JVM `dataStoreCoreModule` 落盘与冷重启恢复测试。
│   │       └── PetSettingsDataStoreTest.kt · 验证旧绑定读取及模型、目标和运行配置独立保存。
│   ├── network/                    · 网络（纯 JVM · java-library · 依赖 core:domain + core:model，媒体编解码委托 PlatformMediaCodec）
│   │   ├── src/test/resources/comfy/t2i.json
│   │   ├── src/test/resources/comfy/i2i.json
│   │   ├── src/test/resources/comfy/t2v.json
│   │   ├── src/test/resources/comfy/i2v.json
│   │   ├── src/test/resources/seedance/sample.mp4 · 本地模拟下载和作品字节验证的 H.264 样本。
│   │   ├── build.gradle.kts        · [构建配置·不展开]（kotlin.jvm + java-library + serialization + JUnit5）
│   │   ├── src/main/java/com/mine/mio/core/network/
│   │   │   ├── util/JsonOrNull.kt  · null-safe JSON 取值助手（jsonObjectOrNull/jsonArrayOrNull/jsonPrimitiveOrNull）
│   │   │   ├── util/MergeJson.kt   · JsonObject.deepMerge 深度合并（overlay 的 JsonNull 键=从基体摘除，**嵌套层递归摘除**：嵌套对象先自清一遍，清空后连父键一并摘〔`{"thinkingConfig":{}}` 无意义不发〕；两侧同为对象递归合并、标量覆盖；供三协议 wire 体注入 extraBody 思考配置（**2026-10-26 合并前先 `withoutReservedKeys` 封口**：`stream`/`stream_options`/`model`/`messages` 属请求骨架，用户模板不得改写——否则模板写 `stream:false` 会让 SSE 解析静默挂到看门狗判死；回归 `ExtraBodyReservedKeyTest`）——Gemini 默认档的 `thinkingLevel: null` 靠它整个不发）
│   │   │   ├── chat/ChatRequestMedia.kt · 图片输入能力过滤与占位、请求级 MP4 容量限制、最新用户轮优先与 Base64 编码
│   │   │   ├── chat/ChatProtocolRegistry.kt · 开放式 LLM 协议适配器注册表（按 protocolId 与请求匹配器热插拔解析，预注册四协议）
│   │   │   ├── chat/ChatStreamFormat.kt · 开放模型流式协议契约、增量累积器、协议级续流包装与成功/失败终态。
│   │   │   ├── chat/StreamCompletion.kt · 协议终止原因归一与成功工具批次参数解析。
│   │   │   ├── chat/DeltaContentParsers.kt · 各 wire 格式 delta 内容路由（思考+正文分流）**唯一权威源**（2026-11-06 自三 format 拆出，按接口格式分节；新变体 = 加一条探测 + 一条样本单测）——**Chat Completions**（openAiDeltaEvents）：reasoning_content→reasoning 兄弟字段按序探测 + content 形状分流（字符串=正文；数组=Mistral 块列表：thinking 块取 thinking[].text、text 块取 text、未知块跳过，过渡帧思考块与正文块同帧保序）；**Responses**（openAiResponsesThinkingDelta）：reasoning_summary_text/reasoning_text.delta 事件 type 收口，非思考事件返 null 交回格式侧继续分派；**Gemini**（geminiPartEvents）：part 级路由——thought 字符串形（3 系）即思考、thought 布尔形（2.5）text 即思考、无 thought 的 text 是正文；**Claude 不在本表**（思考是块通道，权威源在 ClaudeStreamFormat.accumulateNativeBlocks + claudeNativeBlockOf，签名须原样回传）；Gemini ThinkProbe 取证日志与辅助函数随路由迁入本文件（TODO(debug) 结案后删）
│   │   │   ├── chat/ChatMediaUrls.kt · 按模型配置选择 HTTPS 图片 URL 或本机内联源。
│   │   │   ├── chat/OpenAiStreamFormat.kt · OpenAI 兼容请求、增量和工具片段解析，区分完成原因并继续读取尾部用量。
│   │   │   ├── chat/OpenAiResponsesStreamFormat.kt · Responses 请求及加密推理回放，区分 completed、incomplete 与 failed。
│   │   │   ├── chat/ClaudeBetaHeaders.kt · Claude **思考类 beta 能力 ⇒ `anthropic-beta` 头**的配对推导（2026-10-13）。官方把「前缀绑定」与「进度更新摘要」做成**字段 + beta 头成对**（缺头即 400 `That setting requires the \`thinking-binding-controls-2026-08-01\` value in the \`anthropic-beta\` header.`），而本项目思考配置是**用户自由书写的 JSON 模板**、没有「头」这个编辑面 ⇒ 用户照文档写对字段也必 400；此处把配对一处收口：模板真用了 `thinking.block_binding`（且非 null）→ 加 `thinking-binding-controls-2026-08-01`，`thinking.display == "updates"` → 加 `thinking-display-updates-2026-08-18`，两者并存逗号合并，**都不需要则一个头都不发**（不改多数用户的请求形状）。⚠ 实测边界：Merge 网关**不透传该头**（用「必须带头否则 400」的 `display:"updates"` 判别：无头亦 200、bogus 值亦 200）⇒ 配对逻辑**只有文档依据、未能端到端验证**
│   │   │   ├── chat/SystemPromptPartition.kt · Claude/Gemini 顶层系统指令分区（仅抽提历史前 system/developer，历史后尾部条目就地转 `<system-reminder>` 并由格式化器合并相邻 user）
│   │   │   ├── chat/ClaudeSearchContinuation.kt · Claude 内置网页搜索多轮 pause_turn 续跑逻辑（自通用传输主干下沉归位）
│   │   │   ├── chat/ClaudeStreamFormat.kt · Claude 原生消息、顶层自动缓存、尾部 reminder 合并、搜索多轮续流及工具/思考块解析，结合 stop_reason 与 message_stop 收口。
│   │   │   ├── chat/NativeSearchStream.kt · 三家内置搜索活动与引用归一
│   │   │   ├── chat/ClaudeSearchBlocks.kt · Claude 搜索原生块累积与暂停判定
│   │   │   ├── search/WebSearchClient.kt · 五家独立搜索 API 网络适配
│   │   │   ├── vercel/VercelGatewayClient.kt · 读取 Gateway 密钥，执行可取消 HTTP 调用并处理失败。
│   │   │   ├── vercel/VercelGatewayProtocol.kt · DeepSeek 两种服务端工具的请求编码与回执解析。
│   │   │   ├── chat/GeminiStreamFormat.kt · Gemini 原生请求、内容及工具签名解析，区分成功与中断终态。
│   │   │   ├── chat/RequestTiming.kt · 记录实际请求、首末有效分片、服务商用量与终态。
│   │   │   ├── chat/ChatStreamRepositoryImpl.kt · 流式读取、超时与取消、尾部用量收集；仅成功终态后整批校验并交付工具调用。
│   │   │   ├── chat/ClaudeContentBlocks.kt · Claude assistant content 组装（自 ClaudeStreamFormat 拆出，2026-10-13）。**块序保真**（claudeAssistantContent）：按 `PromptMessage.blockOrder` 原样回放块序列，**禁止按类型分组输出**——`text, thinking, tool_use` 这类交错回合下分组会改写成 `thinking, text, tool_use`，即官方明禁的「rearrange」⇒ 400；blockOrder 为空（历史消息/非流式/OpenAI·Gemini 侧构造）时退回「专有块→正文→工具」（Claude 典型产出序，先思考再说话再调工具）；回放用**按类游标**推进（同类块相对序由各自列表追加序天然保序，故粗粒度 kind 序列足以精确还原）；**兜底：顺序表未覆盖的尾块仍发出**（否则即「partially drop」，同样违规）。**封块**（claudeNativeBlockOf）：收→存→发链路中间那一环，单独成函数才可测（收侧字段对、发侧透传对，但中间重建 payload 写错键名/漏字段，两头测试都发现不了）；两种块形态不可混用——`thinking`→`{type,thinking,signature}`、`redacted_thinking`→`{type,data}`（密文在 data，无 signature/thinking 键）；无签名返回 null
│   │   │   ├── chat/ImageEncoder.kt · 图片→base64（GIF 原样，其余 Exif 归一 + JPEG q85，maxDimension 10000/maxPixels 16M；GIF 判定改走统一判定层 FileMagic〔2026-11-13 私有 guessMimeType 退役，魔数表单一权威〕；urlToFile 经 AttachmentPaths.localPathOf 解码——裸剥前缀会让转义扩展名图片静默不进请求）
│   │   │   ├── model/RemoteModelRepositoryImpl.kt · 远端模型目录（/models 四协议解析；**OpenAI 与 OpenAIResponses 共用同一目录****鉴权走 `transport/Auth`（OpenAI/Claude/Gemini 三套头收口，原与 chat 侧双写的 anthropic-version 已归一）**；产未持久化形态 ModelInfo：id=''、wireId=wire 名、type=按 wire 名启发式定型〔含 embed→嵌入 / rerank→重排 / image→生图 / 其余→聊天，大小写不敏感，catalogModel 单点〕，主键由 upsert 查重铸造；带 ModelListCache 结果缓存（TTL 300s/cap 8，键=提供商+配置指纹），forceRefresh 只给 UI 刷新按钮；失败不写缓存不回退过期值）
│   │   │   ├── model/ModelListCache.kt · 模型目录进程内缓存（TTL 过期 + 条数封顶（先清过期、仍满丢取得最早一条）+ ConcurrentHashMap 承并发调用；时钟可注入纯 JVM 测，5 条单测）
│   │   │   ├── http/HttpClients.kt · 全应用唯一 OkHttp 装配点（base = ConnectionPool(5,5,MINUTES) + NetworkDebugInterceptor + connect 30s/write 30s/read 60s 兜底；derived(readTimeoutSeconds){…} 经 newBuilder() 派生（共享池与 Dispatcher 只覆写读超时——读超时强制逐站点声明）；core:tools/Coil 按 OkHttpClient 类型取 base 自行派生（无编译期依赖））
│   │   │   ├── embedding/EmbeddingRepositoryImpl.kt · 文本嵌入客户端（RAG，拍板 5 一期仅 OpenAI 兼容 POST {base}/embeddings：{model, input[], dimensions?}——null 不写键；地址与鉴权走 `transport/Endpoint` + `transport/Auth`，私有 baseUrl/post 已删；data[] 按 index 排序保序；读超时 60s；非 2xx/非 JSON 抛友好异常，错误前缀由 label 参数给）
│   │   │   ├── embedding/RerankRepositoryImpl.kt · 排序精排客户端（POST {base}/rerank：Jina/SiliconFlow 同款 {model, query, documents, top_n}；地址与鉴权同嵌入走 `transport`；results[] 按 relevance_score 降序；失败抛异常=调用方降级纯向量，不配置零调用）
│   │   │   ├── imagegen/advanced/GeminiImageAdapter.kt · Gemini 原生请求、鉴权、取消与交付。
│   │   │   ├── imagegen/advanced/GeminiImagePayload.kt · 流式选取最终图像并清理暂存。
│   │   │   ├── videogen/VideoNetworkGateway.kt · 按视频配置选择协议，负责单次提交、鉴权、服务商错误体解析（code/message）与无凭据下载。
│   │   │   ├── videogen/happyhorse/HappyHorseAdapter.kt · 阿里云文生视频请求和异步任务状态解析。
│   │   │   ├── comfy/ComfyClient.kt
│   │   │   ├── comfy/ComfyProfileVerifier.kt
│   │   │   ├── videogen/seedance/SeedanceAdapter.kt · 方舟文生视频请求和异步任务状态解析。
│   │   │   ├── imagegen/advanced/AdvancedImageRouter.kt · 根据私有配置协议派发唯一请求。
│   │   │   ├── imagegen/advanced/OpenAiImagesAdapter.kt · Images 接口的请求与图片字段。
│   │   │   ├── imagegen/advanced/ArkSeedreamAdapter.kt · 方舟单图请求、内联图像与条目级错误字段。
│   │   │   ├── imagegen/advanced/DashScopeQwenImageAdapter.kt · 千问原生同步请求与临时地址字段。
│   │   │   ├── imagegen/advanced/GeneratedImageDownload.kt · 可取消的一次性请求、无密钥下载与限量暂存交付。
│   │   │   ├── imagegen/StreamingImagePayload.kt · 增量读取生图 JSON 和解码流。
│   │   │   ├── media/JvmMediaCodec.kt · 纯 JVM 默认媒体编解码实现（JDK ImageIO + 纯 Kotlin JPEG EXIF 方向解析 + 视频容器头校验；自 `core:domain` 迁入，隔离 `java.awt`/`javax.imageio`）
│   │   │   ├── media/R2Client.kt · R2 SigV4 预签名、桶连接验证及条件上传。
│   │   │   ├── media/MediaGatewayClient.kt · 媒体远程图片流式读取、对象存在性检查与限长输出工具。
│   │   │   ├── imagegen/ImageGenerationRepositoryImpl.kt · 生图客户端（2026-10-18 图片生成 M1，POST {base}/images/generations：地址与鉴权走 `transport/Endpoint` + `transport/Auth`，私有 baseUrl 已删；请求体恒两键 {model,prompt}——最小请求=最大兼容不发 size/n/response_format；双形双载体解析 parseImagePayload 纯函数：OpenAI data[].b64_json|url + SiliconFlow images[].url，多张防御收首、b64 优先 url；url 载体经同一 client GET 下载为字节（签名 URL 有时效，拿到字节才算成功）；读超时 120s（生图 5~60s 常态）；非 2xx/缺字段/解码失败抛可读异常——错误文本会进模型可见面）
│   │   │   ├── voice/TtsRepositoryImpl.kt · 语音合成 HTTP 客户端。MiMo SSE 逐块交付 PCM，取消时关闭请求。
│   │   │   ├── voice/AsrRepositoryImpl.kt · 语音转写 HTTP 客户端，按协议构造请求并读取整段结果，可取消在途调用。
│   │   │   ├── voice/AsrRequestShape.kt · 语音识别请求体分派，包含 multipart 与多模态 JSON 构造。
│   │   │   ├── voice/NativeAsrFormats.kt · DeepSeek WAV 限额与 multipart、豆包业务结果、阶跃 SSE 结果及两家 Base64 报文。
│   │   │   ├── voice/GeminiTtsWire.kt · Interactions 单段朗读输入、风格及音色配置。
│   │   │   ├── voice/GeminiTtsResponse.kt · 读取完整 WAV 或逐事件交付对齐的 PCM。
│   │   │   ├── voice/GeminiVoicesRepositoryImpl.kt · 以配置密钥分页读取项目音色和单次提交授权复刻。
│   │   │   ├── voice/TtsWireRequest.kt · 按 TTS 协议构造鉴权、地址和请求，MiMo 按模式设置 stream 与音频格式。
│   │   │   ├── voice/MiMoPcmStream.kt · MiMo SSE 音频块解码、完成与提前断开检测。
│   │   │   ├── voice/TtsAudioResponse.kt · MiniMax 十六进制、Qwen 下载请求与豆包音频分帧解析。
│   │   │   ├── voice/TtsWave.kt · 校验 RIFF WAV 的分块和音频长度，并补齐流式未知长度头。
│   │   │   ├── debug/NetworkLogStore.kt · 私有临时正文文件、内存元数据与环形留存预算。
│   │   │   ├── debug/NetworkDebugInterceptor.kt · 分段采集可重复请求体、遮盖敏感头、按开关采集响应。
│   │   │   ├── debug/ResponseCapture.kt · 响应体三通管（`CapturingResponseBody`：下游读多少抄多少、不额外读不阻塞、不改时序；UTF-8 安全切片〔跨 TCP 包切断的中文不花〕；250ms 合并回写、EOF/close/取消/异常四条路径都定稿；超 50 万字符截断但**字节继续计数**；`isTextualContentType` 文本白名单 text/·JSON·ndjson·form·XML，缺 Content-Type 按文本采）
│   │   │   ├── codec/stream/SseFrameDecoder.kt · SSE **帧级**解码纯函数（`String(一行) → SseFrame`：Data〔已剥 data: 前缀并 trim〕/ Done〔[DONE] 哨兵〕/ Ignore〔event: 行·注释·空行·空载荷〕）。**只做帧，不碰业务**——parseDelta/parseUsage/结束判定留能力层；**也不碰传输**——readUtf8Line/timeout 收窄/ensureActive 留在 ChatStreamRepositoryImpl 循环（三者耦合，抽走即破）。Ignore 刻意不细分：四类在消费方行为一致（跳过），「注释行=链路活着」属传输层判定。当前唯一消费方 = chat 流式；预期第二消费方 = 语音流式 TTS
│   │   │   └── transport/          · 传输层三件（全能力共用，见 design/功能/网络传输层模块化/方案.md）
│   │   │       ├── Endpoint.kt · 端点解析唯一收口：baseUrl（配置优先/类型默认兜底/去尾斜杠）+ path（去头斜杠）+ url 组合；口径 = 基址去尾、路径去头，拼接处恰好一个斜杠。协议专有拼法（Gemini 模型名进路径 + ?alt=sse）留能力侧不做
│   │   │       ├── Auth.kt · 鉴权头唯一收口：OpenAI / OpenAIResponses→Bearer / Claude→x-api-key + anthropic-version（ANTHROPIC_VERSION 常量唯一权威）/ Google→x-goog-api-key；密钥一律 trim（未 trim 时官方回 401 且报错不提空白）。**不处理条件头**（Claude 的 anthropic-beta 取决于请求体，留 ClaudeBetaHeaders）、不管取消/超时/重试
│   │   │       └── HttpFailure.kt · 非 2xx → 用户可读文案唯一落点（400/401/403/404/429/5xx 各给可行动提示，未知码回退「请求失败（码）」；原始响应体细节归抓包页——响应体采集接线后这句才真正成立）
│   │   │   └── di/NetworkModule.kt · 绑定共享 HTTP 客户端、抓包仓库和聊天、模型、图像、语音、检索及 Vercel 的网络实现。
│   │   └── src/test/java/com/mine/mio/core/network/
│   │       ├── chat/ChatMediaUrlsTest.kt · 图片出站 URL、Base64 降级、历史删除占位与请求体测试（纯 JVM，无需 Robolectric）。
│   │       ├── chat/ImageEncoderJvmTest.kt · 纯 JVM 图片 JPEG 编码与 GIF 透传单测。
│   │       ├── media/JvmMediaCodecTest.kt · 纯 JVM 图片尺寸探测、缩放 JPEG 编码与视频头校验单测。
│   │       ├── chat/ChatProtocolRegistryTest.kt · 开放协议注册表热插拔覆写与 `HarnessEvents.LLM_STREAM` 洋葱中间件单测。
│   │       ├── chat/ChatStreamCancelTest.kt · 停止按钮取消感知回归 2 例（本地 ServerSocket 假服务端）：零字节静默期取消→看门狗协程立即 call.cancel() 关 socket（服务端 3s 内观测断连；独立 SupervisorJob scope 防僵尸收流协程拖垮断言）/有心跳无 data 行取消→ensureActive 下一行即抛 CancellationException（修前无挂起点僵死到看门狗）
│   │       ├── chat/ChatStreamTimeoutNarrowingTest.kt · **停滞阈值收窄**回归 1 例：宽 5s/窄 1s，服务端发一行后永久静默 ⇒ 断言耗时 <3.5s（收窄生效≈1s / 未生效≈5s）+ 必须抛 IOException。钉的是「首字节前宽、进流后收窄」这条无结构约束的状态机（漏写即退化为断流干等两分钟，而所有既有测试都在数据到达后立刻结束故不会红）。契约要点：静默超时**抛 IO 异常交上层中断**，不发 Failed（Failed 专用于「自然结束但缺标记」）
│   │       ├── chat/ChatVideoRequestTest.kt · 视频请求体回归，覆盖百炼、方舟、Gemini、换端点失效、超限和图片能力
│   │       ├── chat/ClaudePromptCachingTest.kt · Claude 顶层自动缓存声明、extraBody 覆写/关闭与缓存 token 用量单测。
│   │       ├── chat/NativeWebSearchTest.kt · 内置搜索声明、引用与 Claude 块契约
│   │       ├── search/WebSearchClientTest.kt · 五家独立 API 请求和结果契约
│   │       ├── vercel/VercelGatewayClientTest.kt · Gateway 路由、执行证据、取消和抓包遮蔽单测。
│   │       ├── chat/RequestTimingTest.kt · 验证分片边界与分帧缓存用量。
│   │       ├── chat/OpenAiResponsesStreamFormatTest.kt · Responses 协议契约单测（端点、骨架、input 映射、工具归并与语义事件）。
│   │       ├── chat/OpenAiResponsesReasoningReplayTest.kt · Responses 无状态 reasoning.encrypted_content 收块与回放回归。
│   │       ├── chat/DeltaContentParsersTest.kt · delta 内容路由注册表契约 **16 例**（2026-11-06 拆出配套）：CC 兄弟字段探测（reasoning_content 优先/reasoning 兜底/思考正文同帧思考先发）/content 字符串与空串/Mistral 三形（思考帧取 thinking[].text·过渡帧思考块与正文块同帧保序·未知块与非对象元素跳过）/content 缺省与 null/Responses 两思考事件与非思考事件返 null·空增量返空表/Gemini thought 字符串形·布尔形·false 形·text 缺省/两 format 整帧委托接线各 1 例
│   │       ├── chat/ChatStreamTruncationTest.kt · **半路 EOF 截断**回归 2 例（互为对照，只差一个结束标记）：有正文+EOF+无标记 ⇒ 正文增量照常到达 + `Failed("…提前断开…")` + **不得有 Done**（补 Done 会让上层把半句话当完整回复落库、计入统计、继续下一轮）；同正文 + 一个 `finish_reason` 非空 chunk ⇒ `Done` 不报错。⚠ 夹具坑：裸 ServerSocket 写完立刻 close 发 **RST 而非 FIN**，客户端已读字节被内核丢弃（实测一个 TextDelta 都没有）⇒ 写完须留 300ms 再关
│   │       ├── codec/stream/SseFrameDecoderTest.kt · SSE 帧解码纯函数单测 5 例（帧层的边缘情况不再需要 ServerSocket 重夹具）：标准 data 行解出载荷并 trim（含无空格/多余空白两种非标准输出）/ [DONE] 三种书写形态 / event: 与注释行 Ignore / 空载荷·空行·id:·retry: Ignore / **纯函数性连测**（连续解码不因前一帧类型改变后一帧结果，藏状态即红）
│   │       ├── chat/HttpFailureMessageTest.kt · HTTP 非 2xx → 用户可读文案映射单测（3 例）：401·403·404 认证权限接口 / 429·5xx 限流服务端 / 其余状态码回退「请求失败（码）」（build.gradle.kts 加 jupiter 三件套 + useJUnitPlatform）
│   │       ├── chat/StreamEndSentinelTest.kt · 协议成功、截断、错误及原生搜索暂停终态归一测试。
│   │       ├── chat/ChatStreamTerminalToolTest.kt · 本机 SSE 经真实任务执行器验证四种协议终态与工具执行。
│   │       ├── chat/ThinkingWireBodyTest.kt · 三协议思考注入**请求体**回归 7 例（读 `buildRequest().body` 最终字节，非中间片段）：助手只配 OpenAI 档位时 Gemini 体顶层不出现 reasoning_effort（原 400 事故的防线 = 请求侧按协议取配置）/合并层本身不认识协议故请求侧取对协议是唯一防线（反向钉住，防有人退回裸 buildExtraBody）/Gemini 默认档不发 thinkingLevel 只发 includeThoughts 且采样块仍在/Gemini 选中档出小写枚举值/OpenAI 顶层带 reasoning_effort 且关闭档不发/Claude 默认零注入/空 Map 缺配置时回落协议默认
│   │       ├── chat/ReasoningPassbackWireTest.kt · 思考回传**请求体**回归 5 例（2026-11-10）：OpenAI 纯文本 assistant 行带 reasoning_content/OpenAI 工具轮 reasoning_content 与 tool_calls 并存/无载荷不出现空键/Claude 纯文本轮 thinking 签名块先于正文/Gemini 不消费 reasoning（思考原文不得混进 contents）
│   │       ├── chat/ClaudeBetaHeaderTest.kt · Claude `anthropic-beta` **头推导**回归 8 例（2026-10-13 前缀绑定立项）。官方把前缀绑定/进度更新做成**字段 + beta 头成对**，缺头即 400，而本方思考配置只有 JSON 模板没有「头」编辑面 ⇒ 配对必须在代码里补。用例（一律读 `buildRequest()` 真头，非测内部函数）：未注入片段不发头 / **默认思考模板不发头**（多数用户请求形状不得被本特性改变）/ 仅 thinking 不发头 / `block_binding:null` 不发头（该键会被 deepMerge 摘掉 = 等价没写）/ 配 `block_binding` 发前缀绑定头 / `display:"updates"` 发进度更新头 / 两者并存按逗号合并 / 取 `error`（官方默认值）同样发头（字段缺头即 400，与取值无关）
│   │       ├── chat/ClaudeThinkingBlockTest.kt · Claude **思考块内容**回归 16 例（2026-10-13；官方：工具回环内 assistant 的 thinking/redacted_thinking 必须原样回传，重建或丢弃即 400；**真机实证**：最新 assistant 消息内两个 thinking 块无论顺序 A,B 还是互换 B,A 均 400 `cannot be modified. These blocks must remain as they were in the original response.`）。收侧：三段式流（start + thinking_delta + signature_delta）拼出完整块 / redacted_thinking 密文在 start 的 data 一次性收下 / tool_use 块不被误收为专有块 / **正文的 text_delta 不建专有块空槽**（真机回放发现：text 的 delta 同样带 index，先 getOrPut 会白建 type=null 空槽）/ 正文块 start 不入专有块表。发侧：回传时块原样出现在 assistant content / 同轮正文随工具调用一起回传 / 签名逐字节原样不改写（含 `/+= " \` 等易被转义破坏的字符）/ **别家协议的专有块不串进 Claude 请求体**（并集口径的前提）/ 无专有块时 content 只有 tool_use / 纯对话单文本仍走字符串 content / 纯对话带思考块时走数组。**中间环节（封块）**：thinking 封成三键 / redacted_thinking 封成两键（形态不同不可混用）/ 无签名者丢弃 / **完整块经收发两端往返后逐键一致**（不只看签名字符串）
│   │       ├── chat/ClaudeBlockOrderTest.kt · Claude **块序保真**回归 10 例（2026-10-13）。官方：最新 assistant 消息内 thinking 块的序列必须与模型生成时一致，**不得重排**、编辑或部分丢弃（含 redacted_thinking）。与 ClaudeThinkingBlockTest 的分工：那个管**块内容**，这个只管**块序列**，两者独立失效故独立成文件。用例：块序按 content_block_start 的 **index** 记录 / **交错回合不被重排**（text,thinking,tool_use 原样保留——按类型分组输出会改写成 thinking,text,tool_use ⇒ 400）/ 多段思考与工具交错全部保序且签名各自归位 / redacted_thinking 参与块序 / 块序缺失时退回专有块-正文-工具 / **块序未覆盖的尾块仍发出不得丢弃**（partially drop 同样违规）/ 别家协议块不参与回放 / 重复 start 不重复计数 / **块 start 乱序到达仍按 index 还原真实位次** / 多段正文槽位共享合并正文且内容不丢
│   │       ├── chat/GeminiFunctionResponseTest.kt · Gemini **工具结果消息形态**回归 4 例（2026-10-13，**真机实证**）。用真 key 打 `generativelanguage.googleapis.com` 得到两条硬结论：① `role` 必须是 `user`，写 `function` 即 400（`Role 'function' is not supported`）；② `functionResponse.name` 必须是**函数名**，空名即 400（`function_response.name: Name cannot be empty.`），拿调用 id 充数同样不对。用例：role 必须是 user 而非 function / name 用函数名而非调用 id / 响应体原样放 result 键 / toolName 缺失时退化为空串不崩溃
│   │       ├── chat/GeminiThoughtSignatureTest.kt · Gemini `thoughtSignature` **往返**回归 13 例（收侧 accumulateToolCalls + 发侧请求体两端同钉——只钉一端会漏「收对了但发丢了」，而 400 恰由发丢了触发）：单个 FC 签名收下 / **并行只有第一个带签名、第二个保持 null** / 签名落在空 text 部件时回填首个缺签名者 / **同 chunk 内联签名优先、孤儿不得错配给第二个并行调用**（防伪造出第二个签名）/ 顺序多步各自保留 / 非 Gemini 网关无签名字段 / 签名写回 model 消息的 functionCall part / 并行回传时只有第一个 part 带键 / **Gemini 3 缺真签名时首个 FC 补占位值 `skip_thought_signature_validator`、后续并行 FC 不补** / 有真签名不被覆盖 / **2.5 系不注入占位值**（签名可选）/ 非 gemini-3 模型名不注入 / 纯文本消息不受影响
│   │       ├── media/R2SignerTest.kt · 参照签名、地址转义及区域端点。
│   │       ├── imagegen/advanced/GeminiImageHttpTest.kt · 本机 HTTP、授权头、状态码、重定向及日志隔离。
│   │       ├── videogen/happyhorse/HappyHorseAdapterTest.kt · 百炼请求响应样例、参数与异常状态测试。
│   │       ├── comfy/ComfyFlowTest.kt
│   │       ├── videogen/seedance/SeedanceAdapterTest.kt · 回环服务的协议与重试测试。
│   │       ├── imagegen/advanced/AdvancedImageRouterTest.kt · 四协议线上格式的本地对照、错误/取消矩阵与无凭据取图。
│   │       ├── imagegen/advanced/ImageTestServer.kt · 本机 HTTP/HTTPS 样本服务、临时 TLS 信任与 PNG 样本。
│   │       ├── imagegen/advanced/GeminiImagePayloadTest.kt · 字段顺序、过滤、坏响应及临时文件清理。
│   │       ├── imagegen/StreamingImagePayloadTest.kt · 大 Base64、URL 及截断响应合同用例。
│   │       ├── imagegen/ImageGenParseTest.kt · 生图响应解析 + 请求体契约单测（9 例，2026-10-18）：data b64 解码 / data url 收址 / 同项 b64 与 url 并存 b64 优先 / data 多张收首 / images 形（SiliconFlow）收首 / data 空 url 跳过落 images 形兜底 / 缺字段抛可读异常（错误文本进模型可见面须可转述）/ 非法 b64 抛可读异常 / 请求体恒两键 {model,prompt}（D3 最小请求契约，多余键不发）
│   │       ├── voice/TtsBodyTest.kt · TTS 请求体契约单测 8 例（钉「最小请求 = 最大兼容」这条 L1 能被任意兼容层吃下的前提）：四键齐全且字段名符合契约 / **恰好四键不多发**（speed 各家默认语速不同、instructions 仅 gpt-4o-mini-tts 系支持，多发即部分兼容层 400）/ voice 为空省略该键而非空串 / voice 纯空白同样省略（isNotBlank 非 isNotEmpty）/ response_format 由调用方决定原样透传（OpenAI 六种 vs 硅基流动四种，本层不做白名单）/ 长文本原样透传不截断（截断责任在调用方）/ 引号换行反斜杠安全转义且序列化后仍是合法 JSON / 纯数字文本仍是字符串不是数字字面量
│   │       ├── voice/NativeTtsContractTest.kt · 八种原生报文与鉴权、WAV、签名下载、分帧及连接取消测试。
│   │       ├── voice/GeminiTtsContractTest.kt · 请求、流式首块、停止、HTTP 错误与整段 WAV 合同。
│   │       ├── voice/GeminiVoicesRepositoryTest.kt · 云端分页去重及复刻上传、权限与结果未知合同。
│   │       ├── voice/MiMoPcmStreamTest.kt · 验证 HTTP SSE 首块早于完成帧交付，覆盖断流与坏帧。
│   │       ├── voice/NativeAsrContractTest.kt · 四家 ASR 的鉴权、音频上传、限额、完整文本、静音和断流测试。
│   │       ├── voice/MiMoTtsTest.kt · MiMo TTS 契约 11 例（2026-11-04 立项，2026-11-12 按官方文档修角色）：**目标文本住 assistant 且绝不落 user** / 无指令时 messages 只有一条 assistant / 有指令时 user 在前·assistant 在后且内容各归各 / 音色与格式进顶层 audio 键（input·response_format 键不得出现）/ 音色空省键 / `stream:false` 显式非流式 / base64 响应解码 / 非 JSON·缺音频字段·坏 base64 三类可读错误 / 两协议默认格式各归各（mp3 vs wav）
│   │       ├── util/MergeJsonTest.kt · 深度合并单测 8 例：顶层 null 摘键 / **嵌套 null 递归摘除**（含空 thinkingConfig 父键整体不落、兄弟键不受影响）/嵌套非 null 合并且保基底兄弟键 / 嵌套 null 只摘自己那层不清空非空父对象 / 标量覆盖 / 空片段与 null 片段原样返回 / 基底无该键时嵌套对象整体并入 / 基底无该键时全 null 嵌套对象不落键
│   │       ├── debug/NetworkLogRetentionTest.kt · 条数与容量预算、文件淘汰、清空与增量响应回归。
│   │       ├── debug/ResponseCaptureTest.kt · 响应体三通管 8 例（真 TCP 假服务端，走真实 OkHttp 栈）：非流式 JSON 整包逐字节落盘 / **流式 SSE 逐 chunk 且中文被 TCP 包边界切断仍拼回原样** / 提前 close 半截仍落盘（第二段永不到达）/ 闸关零采集 / `image/png` 零采集（连 tee 都不包）/ **非 2xx 错误体在下游不读时也主动抄下**（chat 流只看状态码）/ 超上限截断但**字节计数继续** / `safeUtf8PrefixLength` 只在切断处回退
│   │       └── model/ModelListCacheTest.kt · 缓存判据单测 5 例：未过期命中同一实例（阈值 > 边界仍命中）/过期即移除/键失配（只换地址或只换密钥指纹都不命中）/封顶丢取得最早一条而非清空/封顶优先清过期项/空列表是有效结果不被当未命中
│   ├── tools/                       · 工具引擎核心（纯 JVM · java-library · 依赖 core:model + core:domain + okhttp + jsoup + koin；零 Android 依赖）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（kotlin.jvm + java-library + serialization + JUnit5）
│   │   ├── NOTICE.md               · 外来源码溯源登记：`src/main/resources/turndown.js`（Turndown 7.2.5，MIT，26,879 B 及 SHA-256）
│   │   ├── src/main/resources/turndown.js · Turndown 浏览器版单文件（classpath 资源，Android/JVM 共用，经 WebGrabTextPipeline.loadTurndown() 缓存加载）
│   │   ├── src/main/java/com/mine/mio/core/tools/
│   │   │   ├── util/CancellableHttp.kt · 可取消阻塞 HTTP，取消关联覆盖响应头与正文，EOF、关闭或异常释放。
│   │   │   ├── local/MoegirlTools.kt · 萌娘百科本地工具（moegirl_search/page/sections 三子工具 + moegirlTools(base) 聚合 + MOEGIRL_TOOL_ID；OkHttp GET api.php **走 executeCancellable（2026-11-11 停止线）**；三子工具为 class 收共享客户端——工厂里 base.newBuilder() 派生一次爬页面客户端（connect 15s/read 15s）共用，不自建连接池）
│   │   │   ├── local/WebSearchTool.kt · 按服务实例注册网页搜索工具并执行批查询
│   │   │   ├── local/VercelTools.kt · 定义两项 DeepSeek 工具，校验实参、密钥可用性与回填结果。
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
│   │   │   │   ├── PresetConfigTools.kt · 读取和修改预设、注入条目与合并开关。
│   │   │   │   ├── PresetEntryTool.kt · 预设条目级单件：op=update/add/delete/toggle/move；结构性槽位（marker）禁删禁改正文；挂载在前归一 + entryIndex 重排（与 UI normalizeEntryOrder 同口径）
│   │   │   │   ├── PresetView.kt · 预设渲染（头 + 条目索引 + 单条正文）
│   │   │   │   ├── WorldBookConfigTools.kt · 世界书六件：list（全局 + 助手私有）/get（摘要，正文按 include_content 或 entry_id）/create（带 owner = 私有，已有则回现有 id）/update（name/enabled）/entry_upsert（15 字段，给 entry_id 存在 = 改，否则新建；position 枚举校验）/entry_delete/delete（私有书由 repo 守卫拒）
│   │   │   │   ├── WorldBookView.kt · 世界书渲染（头 + 条目摘要 + 按需正文）
│   │   │   │   ├── RegexConfigTools.kt · 正则五件：list（global/assistant/preset/group 四 scope）/get/upsert（scope 由归属派生：owner→SCOPED、preset→PRESET、否则 GLOBAL；placement 枚举校验）/delete/regex_group（list/create/rename/delete）
│   │   │   │   ├── SessionConfigPatch.kt · 会话配置补丁纯函数（**M3**）：17 键表（预设/书/正则/工具组/三软引用/压缩四件/路由/chat_model_id）；会话快照与全局种子共用同一张键表与取值宽容层
│   │   │   │   ├── SessionConfigTools.kt · 配置层两件（**M3**）：session_config_update（写本会话快照 = UI 聊天面板同一口，**当前会话下一步即生效**，是「让助手级绑定改动当轮生效」的唯一合法途径）/ global_config_update（写全局种子 = 设置›全局配置页同一口，只影响之后新建助手）；引用存在性校验共用
│   │   │   │   └── JsonArgs.kt · 入参取值宽容层（类型不符 = 未提供；空数组 ≠ 缺键；数字不悄悄转 id）
│   │   │   │   ├── WebPageFetcher.kt · GrabOutcome / WebPageFetcher 跨平台抓取端口与公共 urlContentTools 工具壳
│   │   │   │   ├── HttpWebPageFetcher.kt · 纯 JVM OkHttp + Jsoup 静态网页抓取器与 httpWebGrabTools 装配
│   │   │   │   ├── WebGrabTextPipeline.kt · 对外公开的网页正文格式/classpath Turndown 加载/Markdown 修正/slice/行号与正则筛选共享门面
│   │   │   │   ├── WebGrabHeaders.kt · 请求头与拒绝态纯逻辑：normalizeUserAgent（只剥 wv 保真实版本）/ originOf（站点根带端口）/ headersFor（Accept-Language + Referer=站点根）/ warmUpHeaders（不带 Referer）/ isRejected（429·403·503）/ rejectionHint（可转述的拒绝说明）
│   │   │   │   ├── WebGrabRetryPolicy.kt · 反爬重试状态机（纯 Kotlin）：首次被拒 → 预热站点根再重取；**只重试一次**、只对拒绝态、预热页状态不污染目标页；decide() 返回 Proceed/WarmUpRetry/Fail
│   │   │   │   ├── WebGrabScript.kt · 三档注入脚本拼装（html = documentElement.outerHTML **零清洗** / text = 正文容器 innerText / markdown = 正文清洗 + Turndown〔br:'' + 链接扁平化〕）+ GrabFormat **sealed**（Markdown/Html/Text 三档对外宽松解析 + **Custom(produceJs) 结构化档（#83：谷歌组注入自定义抽取脚本，产出 JSON 单串走同一条分块读回链，不经 parse 对外）**）+ 分块/释放/伪造可见性脚本
│   │   │   │   ├── WebGrabFilter.kt · 纯 Kotlin 后处理：tidyMarkdown（折叠空行/去全角空格与 NBSP/围栏代码块逐字保留/列表引用缩进保留）+ Slice 解析与截取（N = 前 N 个，start-end = 区间，越界夹紧）+ applyScript（line:10-20 行区间 / 正则取捕获组 1 或整段）；非法输入抛 IllegalArgumentException 由工具层转可读错误
│   │   │   │   ├── WebGrabComposer.kt · 纯 Kotlin 组装（顺序固定：格式排版修正 → 截取 → 脚本筛选 → 头尾；头部带格式与最终地址、截取/触顶说明行）；失败给可读 reason（空内容提示换 html / 脚本无命中报参与匹配长度 / 坏正则转失败不抛）
│   │   │   │   ├── WebGrabUrl.kt   · 地址闸门（无协议补 https，协议统一小写；file/content/javascript/data 一律拒——进 WebView 前唯一一道协议闸）
│   │   │   │   └── WebGrabJsUnescape.kt · WebView 回执解包（evaluateJavascript 返回 JSON 字符串字面量：\n/\uXXXX 还原；不完整转义保留字面量不吞字符）
│   │   │   ├── local/VideoGenerationTools.kt · 视频固定后台提交与会话任务查询，携带通知策略、停止轮询提示和产物引用。
│   │   │   ├── local/ComfyAttachments.kt
│   │   │   ├── local/ComfyImageQuery.kt · 查询本会话 ComfyUI 图片任务与作品，提示只在主动查进度或排障时使用。
│   │   │   ├── local/AdvancedImageGenTools.kt · 高级图片统一后台生成，HTTP 与 ComfyUI 共用通知和回执契约。
│   │   │   ├── local/ImageGenTools.kt · 普通图片默认同步等待，仅显式 background=true 转入后台并自动回报。
│   │   │   ├── local/ReadImageTool.kt · 读图组工具，原图按 SHA-256 复用或导入本地图库并以稳定引用回传展示与视觉双通道。
│   │   │   ├── local/AgentControlTools.kt · 子代理控制面三件（agent 组，#72 M2 + M8）：agent_list〔observeChildren + runningIds 运行态〕/ agent_send〔续话落到子会话——上下文不丢，拒运行中·他属·不存在；**M8 + summary（≤60 字，摘要先上子代理实时卡「📩 …」，开跑后被输出自然接替**〕/ agent_interrupt〔在飞真停 + 空闲幂等〕
│   │   │   ├── local/AgentRunTool.kt · 校验并后台派遣子代理，可携带父会话历史。require_result 声明最终答复依赖本次执行，受理后通知父循环等待对应回执。
│   │   │   ├── local/ForkWindow.kt · fork 窗口选取纯函数（forkWindowIds：链尾回收字符预算、至少保最末一条、切口对齐轮边界〔窗口首条非用户消息则前移到窗口内第一条用户消息〕；子代理 fork 只拿「最新的规划窗口」）
│   │   │   ├── local/AgentToolCore.kt · 子代理工具共享层：AgentToolDeps（models/providers/streams/selection/sessions/assistants/events/live/turns/messageRepo〔fork 窗口选取源〕/**forks〔SessionForkRepository，真 fork 拷贝口，2026-11-09〕**）+ SubagentRunStore.openChild（继承父会话快照并摘 agent 组——常驻语义下子代理看不到 agent_run）+ AgentToolCore 纯函数（MAX_DEPTH=1 / 模型可用性可读错误）
│   │   │   ├── local/TodoWriteTool.kt · 按会话整表写入任务清单，多项进行中时回报冲突序号、名称及重提方法。
│   │   │   ├── local/TodoReadTool.kt · 任务清单回读工具（M8 新增，todo 组）：`todo_read` 无参——回读当前会话清单全文（[x]/[>]/[ ] + 高优先（高）标记 + 计数行）；纯读不落库，空清单如实回空；对齐 ZCode TodoRead
│   │   │   ├── local/ScheduleToolBase.kt · 定时唤醒工具基类（T3）：会话解析（sessionId(call) 身份优先、回退全局选中）+ 时机五档互斥解析（after_seconds/at/daily/weekly/cron）+ 入口 schema + 可读错误
│   │   │   ├── local/ScheduleTools.kt · 定时唤醒四件套（T3，schedule 组）：create（五档之一 + message，回 id/下次时间；**v2：triggers = listOf(单触发)**）/ list（本会话、按时间排）/ update（message/时机/启停）/ delete（仅本会话）
│   │   │   ├── local/PresentTool.kt · 交付工具（#72 M4，interaction 组）：present(path, description)——路径三形态复用 read_image 解析（basesFor 注入：上传目录 + read_image 缓存 + 工作区根按会话绑定解析）；产出 Deliverable part 走交付卡通道
│   │   │   ├── local/AskUserTool.kt · 模型提问工具（#72 M4，interaction 组 + M8 对齐）：ask_user_question——`questions` 数组 1..4 题（每题 {question/header 可选/options 1..8/multi_select}，逐卡作答答案按题回填）；选项支持纯字符串或 {label, description} 富对象；**旧扁平写法（question/options/multi_select）兼容收单题**；挂起等用户拍板，答案作工具结果回模型
│   │   │   ├── local/JobListTool.kt · 后台作业清单工具（job 组）：绑统一 BackgroundJobCenter 展示全部家族状态与产物。
│   │   │   ├── local/JobControlTools.kt · 后台作业通用分片读输出（job_output）与取消（job_cancel）工具。
│   │   │   ├── local/MediaJobProvider.kt · 聚合后台图片、视频及 ComfyUI 作业，关联运行来源并交付真实终态产物。
│   │   │   ├── local/MediaTaskSettlements.kt · 媒体作业来源登记与终态领取，合并提交回读和状态流的完成竞争。
│   │   │   ├── local/MediaToolFeedback.kt · 媒体工具通知描述、JSON 回执与工作流宿主参数分离。
│   │   │   ├── local/SessionSearchTool.kt · 会话检索工具（#72 M3，session 组）：session_search 单件——消息全文（跨会话，命中带会话标题/角色/分片类型/片段）+ 事件日志模式（in_events=true 翻本会话执行记录；缺省回退当前会话）；limit 1..30 缺省 10
│   │   │   ├── local/ReadToolOutputTool.kt · 会话隔离的工具溢出输出回查工具（read_tool_output，支持 offset+limit 切片与 tail_chars 尾读）。
│   │   │   ├── local/context/ContextViewTools.kt · 无损上下文视图管理工具（`context_manage`）与零重吐原文/代码块落盘工具（`context_export_file`）。
│   │   │   ├── local/SearchToolsTool.kt · 工具池搜索、统一准入过滤与会话级揭示激活。
│   │   │   ├── local/AgentBackgroundJobs.kt · 管理父会话派遣容量、子会话创建、历史分叉与挂起式 worktree 清理，传递父级联停机开关。
│   │   │   ├── mcp/                · MCP 远程工具（2026-07-28 无状态 HTTP 核心优先 + Streamable HTTP/旧 SSE 兼容、OAuth 2.1 与异步 tasks 扩展）
│   │   │   │   ├── McpJsonRpc.kt   · JSON-RPC 2.0 编解码与协议常量（2026-07-28 自描述 _meta + 路由头 + 旧握手构造 + McpException）。
│   │   │   │   ├── McpSession.kt   · McpSession 抽象 + StatelessHttpMcpSession（无状态免握手）+ StreamableHttpMcpSession（版本协商/404 重建/DELETE）。
│   │   │   │   ├── SseMcpSession.kt · 旧式 2024-11-05 SSE 传输（GET 长流 + 多行 data 帧解析 + 动态鉴权头）。
│   │   │   │   ├── McpResultParser.kt · 工具 annotations 解析与多模态/结构化结果解析（text/image 持久入图库或回退落盘/audio/resource/resource_link/structuredContent）。
│   │   │   │   ├── McpTaskPoller.kt · io.modelcontextprotocol/tasks 扩展轮询（tasks/get 与取消时 tasks/cancel）。
│   │   │   │   ├── McpBackgroundTaskManager.kt · MCP 长任务后台作业提供者（内存态托管显式 background=true 的 taskId 并终态回流）。
│   │   │   │   ├── McpOAuthFlow.kt · OAuth 2.1 网络原语（RFC 9728 / RFC 8414 / RFC 7591 动态注册 / PKCE S256 换票与刷新）。
│   │   │   │   ├── McpOAuthCoordinatorImpl.kt · McpOAuthCoordinator 实现（PKCE 状态表、深链回调换票与加密令牌持久化）。
│   │   │   │   ├── McpClient.kt    · MCP 客户端门面（HTTP 自动协商、nextCursor 分页与 ttlMs、tasks 轮询、401 续票重试与超时收口）。
│   │   │   │   ├── McpTool.kt      · 单个 MCP 工具（invoke → 按 inputSchema 对参数做类型强转后 client.callTool；字符串↔整数/数字/布尔双向，期望类型兼容 oneOf/anyOf 联合（FastMCP/Gradio 的 Optional[int] 形态，只认扁平 type 会整类漏转），转不动原样保留交 server 报错回炉）
│   │   │   │   └── McpToolRegistryImpl.kt · 按连接代次统一持有客户端、缓存和诊断；当前代次发布发现结果，失效保留在途调用直至结束。
│   │   │   ├── permission/         · Shell 命令只读词法分类与前缀匹配策略
│   │   │   │   ├── ReadOnlyCommandPolicy.kt · 安全只读命令参数表、高危命令检测与命令前缀规则。
│   │   │   │   └── ShellCommandClassifier.kt · 保守 fail-closed 词法拆分、动态结构拦截与逐段前缀匹配分类器。
│   │   │   ├── ToolCatalogImpl.kt  · 工具目录实现（本地 + **插件（PluginManager 现取——装/卸/停即变）**+ 缓存 MCP 工具 → all/findByName/refreshMCP）
│   │   │   ├── SessionApprovalQueue.kt · 根会话审批队列、前台宿主与服务端前缀记忆校验
│   │   │   ├── SessionPermissionController.kt · 会话授权、permission.request 钩子门控、前缀记忆、换绑/降档清理与在飞执行撤销
│   │   │   ├── SessionToolPolicy.kt · 会话工具三档准入矩阵（零工具名字符串硬特判，委托 `ToolPolicyRegistry`）
│   │   │   ├── ToolPolicyRegistry.kt · 开放式工具准入求值器注册表（内置 `workenv_shell`/`workenv_process`/`session_config_update` 求值器，支持热插拔扩展）
│   │   │   ├── ToolOutputSpillHook.kt · 内置工具超长输出截断与落盘外置钩子（priority=900，晚于插件 tool.after 执行并自动揭示 read_tool_output）。
│   │   │   ├── ToolOutputSpillStore.kt · 工具超长输出派生缓存落盘与会话隔离切片读取器（cacheDir/tool-spill，双限自动淘汰）。
│   │   │   ├── ToolDispatcherImpl.kt · 按声明与权限执行工具，透传四级作用域身份，通过统一后置钩子链交由 ToolOutputSpillHook 处理超长输出。
│   │   │   ├── di/SharedCoreTools.kt · `buildSharedToolCatalog`：Android 与桌面/云端共享的通用本地工具唯一装配口。
│   │   │   └── di/ToolModule.kt · toolCoreModule(cacheDir)：纯 JVM 工具核心装配（McpOAuthCoordinator、McpToolRegistry、SessionPermissionController、ToolRevealRegistry 与 ToolDispatcher）。
│   │   └── src/test/java/com/mine/mio/core/tools/
│   │       ├── permission/ShellCommandClassifierTest.kt · 只读命令分类、绕过拦截、高危识别与前缀匹配单测。
│   │       ├── SessionPermissionTest.kt · 档位、命令分级、前缀记忆、换绑/降档清理与撤销测试
│   │       ├── ToolSystemDeclarativeTest.kt · 元数据可见性、`ToolPolicyRegistry` 热插拔、`DynamicToolRegistry`、条件激活与 `tools.execute` 中间件单测
│   │       ├── mcp/McpProtocolNegotiationTest.kt · 2026-07-28 无状态核心、Streamable HTTP 回退/404 重建/DELETE、分页/tasks 与 401 续票回归。
│   │       ├── mcp/McpBackgroundTaskManagerTest.kt · MCP 后台任务回流、取消发 tasks/cancel 与 schema 注入单测。
│   │       ├── mcp/McpRegistryGenerationTest.kt · MCP 并发发现、配置失效与旧代在途调用回归。
│   │       ├── util/CancellableHttpTest.kt · HTTP 正文取消、关闭、EOF 和异常的生命周期回归。
│   │       ├── local/JobControlToolsTest.kt · 输出分片、停止动作区分、终态幂等与多家族作业查询测试。
│   │       ├── local/MediaJobProviderTest.kt · 媒体后台回流、成品工具来源、静默交付与创作库隔离测试。
│   │       ├── local/MediaJobProviderRaceTest.kt · 作业提交期间快速完成的终态归属与单次发布回归。
│   │       ├── local/MediaTaskSettlementsTest.kt · 媒体来源登记、重复终态、静默回流与完成领取规则测试。
│   │       ├── mcp/McpResultParserAndOAuthTest.kt · 多模态/结构化结果、annotations 与 OAuth 2.1 PKCE 全链单测。
│   │       ├── mcp/McpAppsProtocolTest.kt · MCP Apps UI 能力宣告、`_meta.ui` 与可见性过滤、`resources/read` + CSP 归一化及 `McpApp` 分片封装单测。
│   │       ├── WebSearchServicesTest.kt · 多实例独立派发与开关生效测试
│   │       ├── ToolIdentityTest.kt · 身份即数据回归（4 例）：dispatch 快照身份进 ToolCallContext / 空串哨兵照常进工具 / goal 工具空串可读拒且不落库 / 按身份会话落库
│   │       ├── ContinuationRuntimeFixture.kt · 真实调度、生成、权限和分发集成装具，使用内存仓库与脚本模型。
│   │       ├── ContinuationPermissionIntegrationTest.kt · 验证成批回执的归属与权限、清单声明和冲突回包进入模型请求后的重提。
│   │       ├── ToolDispatcherPolicyTest.kt · 覆盖工具审批及后置钩子，校验分发出口保留真实派遣产生的回执依赖。
│   │       ├── RequiredAgentRunIntegrationTest.kt · 用实际派遣工具贯穿子执行、结算与父模型续步，核对受理 ID 和报告归属。
│   │       ├── ContinuationBoundaryTest.kt · Goal、撤销、插话、独立配置、子代理资源与发现准入回归。
│   │       ├── ToolDispatcherTimeoutTest.kt · 工具分发统一外层协作超时（TOOL_TIMEOUT）、timeoutMs=0 豁免与外部取消穿透单测
│   │       ├── ToolDispatcherCapTest.kt · 出口截断与落盘外置契约单测
│   │       ├── ToolOutputSpillTest.kt · 超长工具输出落盘外置、自动揭示回查、跨会话隔离与四级作用域链式后置钩子单测。
│   │       ├── ToolOutputSpillAndPermissionHookTest.kt · 插件 tool.after 先于内置落盘钩子执行及 permission.request 钩子与 ALWAYS_ASK 硬阶单测。
│   │       ├── local/AgentControlToolsTest.kt · 子代理控制面和会话分叉测试，覆盖运行状态与停止、源会话归属检查、选中窗口拷贝，以及任务原文和标题传递。
│   │       ├── local/context/ContextViewToolsTest.kt · `context_manage` 隐藏/折叠/钉选/还原与 `context_export_file` 原文/代码块零重吐落盘单测。
│   │       ├── local/appconfig/AppConfigToolsTest.kt · appconfig 契约单测（10 例，2026-11-14 M2）：update RMW 只改给定键·未知驼峰键点名 / 空补丁可读错误 / 快照类字段回执分档 / create 落行+模型回落 / **内置预设删除回后端同一句人话且库里仍在** / 条目级只动目标且 marker 禁删 / 世界书条目 upsert 不增不丢 / **私有书 delete 被守卫拒** / regex scope 由归属派生 / 补丁空数组=清空且数字元素丢弃
│   │       ├── local/appconfig/AppConfigTestSupport.kt · 假件与共用夹具（**2026-11-14 M3 扩**）：预设（复刻内置删守卫）/ 世界书（复刻私有书守卫）/ 正则 / 正则组 / 全局种子；ppConfigTestDeps/	oolCall/yName 供两个测试类共用（守 300 硬门）
│   │       ├── local/appconfig/AppConfigLifecycleTest.kt · 生命周期+配置层契约单测（5 例，M3）：会话快照拒写死引用且不落半截 / 全局种子只影响新助手 / **删除走端口且回报 N 会话级联面** / **卡 JSON 直建助手（不落中间文件）** / 补丁空数组=清空且数字元素丢弃
│   │       ├── local/ReadImageToolTest.kt · 验证读图独立常驻组、路径解析及图库原件 SHA-256 复用与变更重导入。
│   │       ├── local/AgentRunScopeAndForkTest.kt · 子代理权限只收不放、工具白名单交集与 cache_prefix 缓存复用 fork 单测
│   │       ├── local/AgentRunToolTest.kt · 验证后台派遣、模型和标题继承、容量及错误报告，覆盖必需回执参数、稳定执行键和不支持等齐的执行面。
│   │       ├── local/TodoWriteToolTest.kt · 清单整表读写、条目参数、同名冲突定位与真实文件重开后的拒写和重提测试。
│   │       ├── local/SearchToolsToolTest.kt · 搜索契约单测（6 例，#67 终版 + 2026-11-10 D7 退役）：空关键词拒 / 本地全可搜（常驻与否不影响）/ 禁用 server 的 MCP 工具不进池 / name 精确命中 / 空命中可读提示 / 存在即入池可搜（禁用轴已删）
│   │       ├── local/VercelToolsTest.kt · DeepSeek 工具名、可用池、分发及输入校验测试。
│   │       ├── local/VideoToolDispatchTest.kt · Chat、流程、重复派发和跨会话查询测试。
│   │       ├── local/DualImageDispatchTest.kt · 双工具常驻组合、双绑定和零跨侧调用矩阵。
│   │       ├── local/ImageToolAsyncTest.kt · 普通图片同步与显式后台、高级图片固定后台、返回时序与终态回报测试。
│   │       ├── local/ComfyToolAsyncTest.kt · ComfyUI 图片视频通知参数、工作流字段归属、异步回执与查询提示测试。
│   │       ├── local/ImageGenToolTest.kt · 普通图片参数、配置失败、成功落盘与产物引用测试。
│   │       ├── local/webgrab/ · 网页抓取纯逻辑单测（65 例，全 JVM 零 Android）：WebGrabFilterTest 18 例（第 3 参 N/区间/开区间/越界夹紧/非法格式，第 4 参行区间/正则三种写法/捕获组/跨行/坏正则，先截取后脚本的语义顺序，tidyMarkdown 折叠空行·全角空格·围栏保护·列表缩进）+ WebGrabComposerTest 11 例（四参处理顺序、HTML 档逐字不清洗、头尾文案、空内容/无命中/坏正则的可读失败）+ WebGrabHeadersTest 11 例（UA 只剥 wv 保真实版本、带端口站点根、目标页带 Referer 与语言、预热不带 Referer、429/403/503 判拒绝且可重试、404/500 不重试）+ WebGrabRetryPolicyTest 7 例（正常页不重试、首次 429/403/503 预热重取、第二次仍拒则报错、预热完成复位、取不出站点根直接报错）+ WebGrabScriptTest 7 例（三档都写同一 buffer 并回长度、HTML 档无清洗标志物、Markdown 关 br 硬换行、turndown 缺失拒拼装、格式解析）+ WebGrabJsUnescapeTest 6 例（中文与转义还原、非字面量原样、不完整转义不吞字符、20 万字大串）+ WebGrabUrlTest 5 例（补 https、协议大小写归一、file/content/javascript/data 全拒）
│   │       ├── local/google/ · 谷歌跨平台工具单测：GoogleUrlTest / GoogleJsonTest / GoogleCacheTest / GoogleLensToolTest（含 READ 权限、自动取会话图片与 R2 中转/本地上传双通道）
│   │       ├── local/webgrab/HttpWebPageFetcherTest.kt · 回环 HTTP 服务抓取 HTML/Markdown/403 契约单测。
│   │       └── local/AgentToolTestSupport.kt · 子代理工具测试共用的模型流、会话、助手、消息和分叉仓库，以及返回受理执行 ID 的任务夹具。
│   ├── tools-android/              · Android 工具适配壳（Android library · 依赖 core:tools）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（api core:tools + koin-android + JUnit5）
│   │   └── src/main/java/com/mine/mio/core/tools/
│   │       ├── android/AndroidMediaCodec.kt · Android 媒体编解码实现（BitmapFactory / ExifInterface / MediaExtractor）
│   │       ├── android/ToolAndroidModule.kt · toolAndroidModule：注册 AndroidMediaCodec 并装配 toolCoreModule
│   │       ├── webview/WebViewRelease.kt · 网页抓取与浏览器共用的 WebView 释放逻辑
│   │       ├── local/webgrab/ · WebGrabEngine / WebGrabSession / WebGrabViewFactory / WebGrabTools（无界面 WebView 抓页）
│   │       └── local/google/ · AndroidGoogleTools（`GooglePlatformDeps` Android 装配薄壳）与 `GoogleLensSession`（WebView 本地图上传）
│   ├── plugin/                    · 插件引擎核心（纯 JVM · java-library · 依赖 core:domain + serialization/coroutines；跨进程 NodeJsSandboxEngine + 共享 PluginJsRpc 白名单桥）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（kotlin.jvm + java-library + serialization + JUnit5）
│   │   └── src/
│   │       ├── main/java/com/mine/mio/core/plugin/
│   │       │   ├── PluginJsEngine.kt · 插件 JS 执行抽象与预检入口，定义普通钩子、轮询及媒体上传事件的执行时限。
│   │       │   ├── NodeArchiveExtractor.kt · 纯 JVM 便携版 Node.js 归档解压器（支持 `.zip` 与 `.tar.gz`，含路径逃逸守卫与可执行权限恢复）。
│   │       │   ├── ManagedNodeRuntime.kt · 跨平台自托管 Node.js 22.13+ 解析与自动安装器（显式路径 → 私有目录 → 系统 PATH 版本门 → 官方/镜像便携版自动配置）。
│   │       │   ├── NodeJsSandboxPool.kt · 桌面端 Node.js 跨进程常驻沙箱池（按插件复用 `--permission` Worker、60s 空闲回收、8 槽封顶与超时/异常强杀重建）。
│   │       │   ├── NodeJsSandboxEngine.kt · 跨进程 Node.js V8 沙箱引擎（单次执行与常驻 Worker 池复用、64MB 堆限、看门狗强杀进程树与 NDJSON 白名单桥）。
│   │       │   ├── PluginManifest.kt · manifest.json 模型（含 settings 六类配置/绑定声明与 tools）、运行态视图（InstalledPlugin/StagedPlugin/DevPlugin/PluginSkillDir）与解析校验。
│   │       │   ├── PluginStorage.kt · 插件私有持久化（.data/<id>/config.json 与 kv.json，512KB 上限，覆盖升级保留、卸载清理）。
│   │       │   ├── PluginHostBridges.kt · 宿主内部 API 权限门控桥与异步 mio.* 命名空间包装（未声明权限对应 mio.* 一律 undefined）。
│   │       │   ├── PluginExtendedBridges.kt · 二期扩展宿主 API 权限门控桥与异步 mio.* 命名空间包装（tools / memory / knowledge / presets / worldbooks / regex）。
│   │       │   ├── PluginMediaBridges.kt · 媒体读写与文件元数据的权限门控桥，向插件暴露媒体引用和流式上传入口。
│   │       │   ├── PluginVoiceBridges.kt · 语音权限门控 JS 桥与异步 mio.voice 命名空间包装（profiles / tts / asr）。
│   │       │   ├── PluginWorkspaceBridges.kt · workenv / flows / automation / skills / sessions.fork 权限门控 JS 桥与异步包装。
│   │       │   ├── PluginConfigBridges.kt · settings / stats / providers / models.write / mcp 权限门控 JS 桥与异步包装。
│   │       │   ├── PluginSystemBridges.kt · backup / storage / debug / device 第三级系统权限门控 JS 桥与异步包装。
│   │       │   ├── PluginHttp.kt · 插件 HTTP 请求解析、媒体流请求体、multipart、Base64 响应与默认执行器。
│   │       │   ├── PluginBridgeDescriptor.kt · 声明式插件桥描述符与公共编解码 `PluginBridgeCodec`（单源生成全部 `mio.*` 权限门控桥表与异步 JS 代理）及 `mio.events.emit` 开放事件总线桥
│   │       │   ├── PluginBridges.kt · 插件内置 `mio.config` / `mio.kv` / `mio.http` 声明式桥装配与总 JS 导言拼接，解析宿主媒体文件流。
│   │       │   ├── PluginWebSocket.kt · 通用插件 WebSocket 托管中心与客户端契约：按 (pluginId, connectionId) 隔离连接、代次令牌防旧回调串扰与单插件上限控制。
│   │       │   ├── PluginWebSocketBridges.kt · WebSocket 权限门控 JS 桥与异步 mio.ws 命名空间包装（仅声明 ws 权限时挂载）。
│   │       │   ├── PluginTool.kt · 插件工具（Tool 实现）：definition source=PLUGIN·group=插件 id·审批默认 ASK；JS 契约 = main.js 定义与工具同名函数（支持 async/sync），经 PluginJsEngine 隔离执行。
│   │       │   ├── PluginStore.kt · 插件管理异步抽象接口（配置、暂存、预检、安装、启停与卸载均为 `suspend`，本地 `PluginManager` 与远端 `RemotePluginStore` 共用，供 `feature:tools` 无感切换本机/远端插件）。
│   │       │   ├── PluginManager.kt · 插件管理器（实现 `PluginStore`）：目录扫描、私有存储与 WebSocketHub 管理、zip 暂存、V8 干跑预检、生成区扫描、覆盖升级自排除、随包 skills/ 暴露、页面开关持久化与启停卸载。
│   │       │   ├── PluginUiRuntime.kt · 插件独立页运行时：入口存在性校验、越界与 `.data` 资产守卫及 `invokeUiAction` V8 执行包装。
│   │       │   ├── PluginHookCoders.kt · 插件运行时钩子载荷编解码器（Turn/Step/Tool/Session/Flow 上下文 JSON 编码与返回值解码）。
│   │       │   ├── PluginHookExtraCoders.kt · 插件新增钩子编解码器（step.after / turn.error / permission.request / request.before 改参）。
│   │       │   ├── PluginAgentHookBridge.kt · JS 插件 → `TurnPipelineRegistry` 热插拔桥（监听插件启停/配置动态注册与注销，隔离沙箱执行钩子）。
│   │       │   ├── PluginSlashCommandBridge.kt · JS 插件 `manifest.commands` → `SlashCommandRegistry` 热同步桥（支持纯文本 Reply 与结构化 ExpandPrompt）。
│   │       │   └── PluginRuntimeBridge.kt · 插件运行适配器，提供同步描述符快照并执行启动、轮询和事件钩子；媒体输出使用上传执行时限。
│   │       └── test/java/com/mine/mio/core/plugin/
│   │           ├── NodeTestJsEngine.kt · 桌面 JVM 单测别名（直接复用生产 NodeJsSandboxEngine）。
│   │           ├── ManagedNodeRuntimeTest.kt · Node.js 22.13+ 版本门、旧版跳过、Windows zip 镜像回退、Linux tar.gz 自动解压与沙箱联动单测。
│   │           ├── NodeJsSandboxPoolTest.kt · Node.js 常驻沙箱池单进程复用、RPC 往返、evict 重建与超时强杀自愈单测。
│   │           ├── PluginDeclarativeBridgeAndEventBusTest.kt · 声明式桥描述符单源生成与 JS↔Kotlin 开放事件总线双向互通单测。
│   │           ├── PluginHookUpgradeTest.kt · 插件钩子消息改写、request.error/tool.additional_context/compact.before、作用域隔离与 Slash 命令端到端单测。
│   │           ├── PluginHookAnchorsV3Test.kt · 真 Node 沙箱端到端单测：验证 request.before 改参、request.error 切模/改消息、step.after、permission.request（含 ALWAYS_ASK 硬门）、turn.error 与 session.delete。
│   │           ├── PluginSlashCommandBridgeTest.kt · 插件启停热同步 manifest.commands 与 Reply/ExpandPrompt 调度单测。
│   │           ├── NodeJsSandboxEngineTest.kt · NodeJsSandboxEngine 并发桥接、死循环超时强杀与缺 Node 可读报错单测。
│   │           ├── PluginManifestTest.kt · manifest 与 settings 解析校验单测。
│   │           ├── PluginBridgesTest.kt · mio.config / mio.kv / mio.http 权限门、Base64 二进制下载与 multipart 上传往返单测。
│   │           ├── PluginHostAndRuntimeTest.kt · 宿主 API 权限门禁、未声明 API 不可见与 PluginRuntimeBridge 生命周期单测。
│   │           ├── PluginOutputTimeoutTest.kt · 媒体输出事件与普通文本事件的执行时限分流测试。
│   │           ├── PluginHttpCancellationTest.kt · HTTP 桥协程取消、阻塞客户端中断与单请求总时限测试。
│   │           ├── PluginExtendedBridgesTest.kt · 二期扩展宿主 API 读写权限分离与六大命名空间桥接单测。
│   │           ├── PluginMediaBridgesTest.kt · 媒体读取权限、命名空间及文件元数据桥接测试。
│   │           ├── PluginMediaStreamBridgesTest.kt · 媒体文件流桥的引用、范围和请求体传递测试。
│   │           ├── PluginVoiceAndMediaWriteBridgesTest.kt · 语音及媒体写入权限分级、隔离挂载与调用测试。
│   │           ├── PluginWorkspaceBridgesTest.kt · workenv / flows / automation / skills / sessions.fork 读写隔离与调用单测。
│   │           ├── PluginConfigBridgesTest.kt · settings / stats / providers / mcp 权限门控与第三级明文凭据交付单测。
│   │           ├── PluginSystemBridgesTest.kt · backup / storage / debug / device 第三级权限门控与调用闭环单测。
│   │           ├── PluginWebSocketTest.kt · 通用 WebSocket 权限门禁、URL 校验、代次隔离、上限限制与停用释放单测。
│   │           ├── TelegramBotPluginPackageTest.kt · 加载 telegram_bot.zip (v3.1.0) 验证 /start 立即建会话、output.ready 图片/视频双通道回发与开关、语音/音频转写与未解析占位、ZIP 同步闭环。
│   │           ├── QqBotPluginPackageTest.kt · 加载 qq_bot.zip (v2.2.0) 验证 Gateway 握手、私聊和群消息、语音转写与未配置/SILK 占位、成品回发及断线恢复。
│   │           ├── QqBotOutputDeliveryTest.kt · QQ 正文按批即时发送、重复事件去重、路由归属及终态不回放测试。
│   │           ├── QqBotMediaDeliveryTest.kt · QQ 生图和视频开关、媒体上传、后台回流及产物去重测试。
│   │           ├── QqBotTestFixture.kt · QQ 插件包加载与宿主事件、HTTP、存储的共享测试夹具。
│   │           ├── PluginManagerTest.kt · 管理器契约单测（安装落地、缺函数/坏语法拒装、撞名、启停持久、卸载、zip-slip、生成区、覆盖升级、随包 skills）。
│   │           ├── BrokenPluginCleanupTest.kt · 失效/不兼容旧插件显式进入 brokenPlugins 且 uninstall 连同 .data/<id> 一并清理单测。
│   │           ├── PluginUiTest.kt · 插件独立页 `manifest.ui` 校验、入口预检、`uiEnabled` 持久化、资产越界守卫与真 V8 `invokeUiAction` 权限门控单测。
│   │           ├── PluginAgentHookBridgeTest.kt · `manifest.hooks` 高敏权限校验与真实 JS 沙箱全链路（轮次/工具/压缩/流程/热启停）单测。
│   │           └── PluginToolTest.kt · 插件工具契约单测（收参返回文本、PLUGIN/ASK 定义面、http 权限门、脚本错误转 ❌、无返回值占位）。
│   ├── plugin-android/            · Android 插件适配壳（Android library · 依赖 core:plugin + androidx.javascriptengine）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（api core:plugin + api androidx.javascriptengine + androidTest）
│   │   └── src/
│   │       ├── main/java/com/mine/mio/core/plugin/AndroidJsSandboxPool.kt · Android 跨进程 V8 Isolate 常驻池（复用 Isolate + MessagePort、60s 空闲回收、8 槽封顶与超时/OOM 强杀淘汰）。
│   │       ├── main/java/com/mine/mio/core/plugin/AndroidJsSandboxEngine.kt · Jetpack JavaScriptEngine 跨进程 V8 沙箱实现（单次执行与常驻 Isolate 池复用、64MB 堆上限、超时强杀、OOM/崩溃自愈与 MessagePort 异步双向 RPC 白名单桥）。
│   │       └── androidTest/java/com/mine/mio/core/plugin/AndroidJsSandboxEngineInstrumentedTest.kt · USB 真机 V8 仪器测试（含 assets/qq_bot.zip、telegram_bot.zip）。
│   ├── knowledge/                   · 知识库引擎核心（KMP：`android` + `jvm`，Room 2.8.5 + BundledSQLiteDriver + FTS4/CJK + AnnEngine 端口）
│   │   ├── CLAUDE.md               · 模块铁律（独立桶 knowledge.db / 零隐式注入 / KMP 边界 / jvmTest）
│   │   ├── build.gradle.kts        · KMP（`android` + `jvm`）与 Room KSP 构建配置。
│   │   ├── schemas/com.mine.mio.core.knowledge.db.KnowledgeDatabase/1.json · Room schema 导出（version=1）
│   │   ├── schemas/com.mine.mio.core.knowledge.db.KnowledgeDatabase/2.json · Room schema 导出，包含原文分段表。
│   │   ├── NOTICE.md               · USearch 源码、校验和、许可证及 Android 构建溯源。
│   │   ├── src/commonMain/kotlin/com/mine/mio/core/knowledge/
│   │   │   ├── entity/             · 库、文档、原文分段和索引块四实体。
│   │   │   │   ├── KnowledgeBaseEntity.kt · 库实体（knowledge_base）
│   │   │   │   ├── KnowledgeDocumentEntity.kt · 文档元数据和索引状态，外键归属知识库。
│   │   │   │   ├── KnowledgeDocumentSourcePartEntity.kt · 导入原字节分段，按文档 ID 和序号存储，随文档级联删除。
│   │   │   │   └── KnowledgeChunkEntity.kt · 检索切块，含正文、向量、模型及维度，随文档级联删除。
│   │   │   ├── dao/                · 三 DAO（KnowledgeBaseDao / KnowledgeDocumentDao / KnowledgeChunkDao）
│   │   │   └── db/KnowledgeDatabase.kt · 独立 knowledge.db（`@ConstructedBy` + `expect object KnowledgeDatabaseConstructor`）。
│   │   ├── src/jvmCommonMain/kotlin/com/mine/mio/core/knowledge/
│   │   │   ├── chunk/Chunker.kt · 文本切块（纯函数 JVM 可测）
│   │   │   ├── chunk/DocParser.kt · UTF-8 纯文本/Markdown（去 BOM）与纯 JDK DOCX（word/document.xml）抽取及空白校验。
│   │   │   ├── search/Cosine.kt · 余弦相似度与精确 Top-K。
│   │   │   ├── search/QueryVectorCache.kt · RAG 查询向量缓存（TTL 600s/cap 16）。
│   │   │   ├── search/EmbeddingCodec.kt · 向量 ↔ BLOB 编解码（小端 4B/维）。
│   │   │   ├── search/VectorCandidateSearch.kt · 同一快照下分批精确评分，或 ANN 召回后精确重排。
│   │   │   ├── search/KnowledgeFtsIndex.kt · Room KMP `SQLiteConnection` FTS4 辅助虚表（onOpen 建表与触发器、零升库清库）+ CJK 精确子串词法召回。
│   │   │   ├── search/HybridFusion.kt · 双语分词提取与向量/词法 RRF（Reciprocal Rank Fusion）混合重排。
│   │   │   ├── search/ann/AnnEngine.kt · `AnnIndex` / `AnnEngine` 跨平台端口与 `NoOpAnnEngine`。
│   │   │   ├── search/ann/AnnIndexStore.kt · 索引分组、后台构建、持久化、mmap 复用和写入失效。
│   │   │   ├── tool/KnowledgeTool.kt · `search_knowledge` 工具。
│   │   │   ├── KnowledgeMappers.kt · 实体↔领域模型映射。
│   │   │   ├── KnowledgeBaseRepositoryImpl.kt · 库配置读写，删库同步清除 ANN。
│   │   │   ├── KnowledgeIndexRepositoryImpl.kt · 文档、原文、向量入库及检索（Room KMP 事务）。
│   │   │   └── di/KnowledgeModule.kt · 跨平台 `knowledgeCoreModule`（`BasicFileAttributes.fileKey()` 文件身份）。
│   │   ├── src/jvmMain/kotlin/com/mine/mio/core/knowledge/di/KnowledgeJvmModule.kt · 桌面/服务器 JVM `knowledgeJvmModule(dbDir, cacheDir)`。
│   │   └── src/jvmTest/kotlin/com/mine/mio/core/knowledge/
│   │       ├── chunk/ChunkerTest.kt · 切块单测 6 例
│   │       ├── KnowledgeDocumentLifecycleTest.kt · Windows 真 SQLite 原文、FTS4/CJK、精确分页、并发删除与索引清理回归（零 Robolectric）。
│   │       ├── search/AnnIndexStoreTest.kt · 缓存复用、失效期间取消构建及数据库替换回归。
│   │       ├── search/SearchMathTest.kt · 检索数学、余弦相似度、编解码往返与 DocParser 校验单测。
│   │       ├── search/HybridFusionAndDocxTest.kt · 双语分词提取、RRF 混合重排救回与 DOCX 抽取单测。
│   │       └── search/QueryVectorCacheTest.kt · 查询向量缓存单测 5 例
│   ├── knowledge-android/          · Android 知识库适配壳（Android library · 依赖 core:knowledge · NDK/CMake USearch JNI）
│   │   ├── build.gradle.kts        · NDK/CMake USearch JNI 构建配置。
│   │   ├── consumer-rules.pro      · 保留 USearch JNI 绑定类与方法。
│   │   ├── src/main/assets/LICENSES/USearch-Apache-2.0.txt · 随包的上游许可证。
│   │   ├── src/main/cpp/           · `CMakeLists.txt`、`usearch_jni.cpp`、`vendor/usearch-2.26.6.zip`
│   │   └── src/main/java/com/mine/mio/core/knowledge/
│   │       ├── search/ann/USearchJni.kt · Android USearch 引擎与 JNI 句柄封装（保持原包名匹配 C++ 符号）。
│   │       └── di/KnowledgeAndroidModule.kt · Android 端 `knowledgeModule`（注入 `USearchEngine` + 原 knowledge.db 路径）。
│   ├── automation/                 · 自动化任务引擎（纯 JVM · java-library · 依赖 core:model/domain + coroutines/serialization/Koin，零 Android 依赖）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（kotlin.jvm + java-library + JUnit5）
│   │   └── src/
│   │       ├── main/java/com/mine/mio/core/automation/
│   │       │   ├── engine/
│   │       │   │   ├── AutomationEventBus.kt · 触发事件和结果呈现通知，业务投递走领域端口。
│   │       │   │   ├── AutomationChildEngine.kt · 复用自动化子会话执行框架，按触发锚派生并交回结果。
│   │       │   │   ├── RoundAutomationEngine.kt · 按来源、位置和轮次选择任务，执行预设、工具并交付至原回复。
│   │       │   │   ├── AutomationOrchestrator.kt · 按时间或轮次向宿主派发任务，分别结算子任务和原会话唤醒。
│   │       │   │   ├── ConfiguredAutomationDispatch.kt · 按触发回复选取来源历史、派生子会话、追加用户输入并结算。
│   │       │   │   └── AutomationRunDelivery.kt · 计划目标、事务认领、投递与终态对账。
│   │       │   ├── trigger/
│   │       │   │   ├── TriggerScheduler.kt · 时间五族下一次到期计算（At/After/Every/Daily/Weekly/Cron；**Rounds 恒 null 不参与时间面——轮次面由编排器事件评估**；After 锚定创建时刻秒口径、Every 间隔对齐、Daily/Weekly 墙钟 IANA 时区）
│   │       │   │   ├── CronExpression.kt · 严格解析五段数字表达式，按规则和时区计算下次匹配。
│   │       │   │   └── TimeTriggerEngine.kt · 进程内定期扫描 + 互斥 tickNow 系统唤醒入口，持续回调最早下次触发时间。
│   │       │   └── di/AutomationModule.kt · 装配事件总线、运行器、按时和按轮次派发及结果通知。
│   │       └── test/java/com/mine/mio/core/automation/
│   │           ├── engine/ConfiguredAutomationDispatchTest.kt · 验证分批取最近轮、重生成去重、无历史与摘要边界及子会话回传。
│   │           ├── engine/AutomationDispatchTest.kt · 验证原会话唤醒、内置动作等价派发和缺预设跳过。
│   │           ├── engine/AutomationEventBusTest.kt · 验证全部事件及其载荷到达订阅者。
│   │           ├── engine/RoundAutomationEngineTest.kt · 覆盖轮次、重生成、定时回传和内置任务执行分流。
│   │           └── trigger/TriggerSchedulerTest.kt · 验证时间触发器及 CRON 的严格校验、跨闰年和夏令时。
│   │           └── trigger/TimeTriggerWakeupTest.kt · 验证 tickNow 唤醒时刻计算、回调与全停用清零。
│   ├── backup/                     · 整机备份/覆盖恢复引擎（M1；Android library · namespace com.mine.mio.core.backup · 依赖 core:model/domain/database/datastore/memory/knowledge + coroutines/serialization/Koin；方案 design/功能/数据管理/方案.md；对账零 Koin 在 app startKoin 前跑）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（kotlin.jvm + java-library + JUnit5）
│   │   ├── AndroidManifest.xml     · 模块清单（空壳）
│   │   └── src/
│   │       ├── main/java/com/mine/mio/core/backup/
│   │       │   ├── BackupPaths.kt · 数据库、偏好、媒体及恢复暂存目录清单。
│   │       │   ├── BackupContainer.kt · `.mcb` 公开头（MINEBK/formatVersion/encrypted/headerLen/headerJson/headerSha256）编解码 + 长度上限
│   │       │   ├── BackupCrypto.kt · PBKDF2-HMAC-SHA256 600k + AES-256-GCM 1MiB 分块编排；头校验、AAD 绑定、peek/open、明文直拷
│   │       │   ├── BackupCipherStreams.kt · ChunkedAeadOutputStream/InputStream（nonce=8B base+4B counter；尾块/截断/多余数据校验；拆文件守 300 硬门）
│   │       │   ├── BackupCancellation.kt · `ensureBackupNotCancelled()` 协作取消点（MaintenanceGate.cancel）
│   │       │   ├── BackupZip.kt · 内层 zip 写（manifest 第一 entry）+ 读 manifest + 相对名/段映射/逐段 SHA-256
│   │       │   ├── ZipGuard.kt · 不可信 zip 解包：拒路径穿越/绝对路径/重复/超限/压缩比；段哈希 + 三库哈希复验
│   │       │   ├── DbSnapshot.kt · checkpoint 结果行校验（busy==0 && log==checkpointed）+ 主库复制 + quick_check/user_version/identity_hash 自校验；不复制 -wal/-shm
│   │       │   ├── RestoredVideos.kt · 恢复副本中的在途视频任务暂停或标记待核实。
│   │       │   ├── SnapshotTaker.kt · 数据库、设置与媒体作品快照和 manifest
│   │       │   ├── RestoreState.kt · RestoreState/JournalEntry/报告原子读写；ndjson 日志（compact JSON，逐行可回放）
│   │       │   ├── RestoreStateMachine.kt · PREPARED→ROLLBACK_READY→APPLYING→COMMITTED；MOVED/ADDED 先记账后动文件；rollback 逆序回放；cleanup
│   │       │   ├── RestoreReconciler.kt · 启动对账：COMMITTED 清理并清 success 报告 / APPLYING·ROLLBACK_READY 回滚 / PREPARED 清暂存；无状态时清旧 success、保留 failure
│   │       │   ├── DataBackupRepositoryImpl.kt · estimate/peek/inspect/exportTo/importFrom/cancel/lastRestoreReport；Mutex + MaintenanceGate；关库后失败一律 NeedsRestart
│   │       │   └── di/DataBackupModule.kt · 纯 JVM `dataBackupCoreModule`（BackupPaths/BackupHostInfo/SnapshotTaker/DataBackupRepositoryImpl 绑定，Android 与 `:server` 共用）
│   │       └── test/java/com/mine/mio/core/backup/
│   │           ├── BackupCryptoTest.kt · 9 例（加密/明文/空载荷往返、错口令、篡改、截断、尾多余、头不一致、peek）
│   │           ├── RestoredVideosTest.kt · 恢复数据库后的跟踪与已完成作品状态验证。
│   │           ├── ZipGuardTest.kt · 5 例（合法解包、段/库哈希、路径穿越、重复条目）
│   │           ├── RestoreStateMachineTest.kt · 5 例（apply/rollback/cleanupCommitted/cleanupPrepared/未完成状态拒绝二次 apply）
│   │           └── RestoreReconcilerTest.kt · 5 例（COMMITTED 清 success / 无状态清旧 success / 保留 failure / APPLYING 经 reconciler 回滚 / PREPARED 只清暂存）
│   ├── audio/                      · Android 录音、解码、语音交互、播放与响度采样。
│   │   ├── src/main/java/com/mine/mio/core/audio/
│   │   │   ├── AudioSource.kt · 录音能力接口：`isRecording` / **`amplitude: StateFlow<Float>`**（0..1 归一化实时响度，录音期才有值 ~20Hz，非录音期恒 0）/ `start(scope)` / `stop(): ByteArray?` / `cancel()`。**语义约定**：start 幂等（已在录不产生第二条流）/ stop 返 WAV 字节、没录到东西返 null（调用方据 null 区分「太短」与「有音频」）/ 异常文案必须面向用户可读。抽接口的唯一目的是让 `VoiceInputController` 状态机可纯 JVM 测（构造真 AudioRecord 必须真机）
│   │   │   ├── PlaybackLevels.kt · 按 PCM 分箱计算播放响度并按文件播放位置读取。
│   │   │   ├── TtsPlaybackController.kt · 共用 TTS 播放和响度状态，支持全局默认及显式配置。
│   │   │   ├── VoiceInputController.kt · 共用语音录制与识别状态机，处理取消及迟到结果。
│   │   │   ├── VoiceTranscriber.kt · 语音转写调用接口。
│   │   ├── PcmStreamPlayer.kt · 基于 AudioTrack 的可取消 PCM 播放，包含预缓冲与尾部排空。
│   │   ├── VoiceSampleDecoder.kt · 从 Android 文件 URI 解码原始或压缩音轨。
│   │   ├── VoiceSamplePcm.kt · 单声道混音、连续重采样、WAV 封装与时长约束。
│   │   └── AudioRecorder.kt · 录制单声道 PCM16 WAV，采样率随调用指定，ASR 默认 16 kHz。
│   │   └── src/test/java/com/mine/mio/core/audio/
│   │       ├── PlaybackLevelsTest.kt · 验证实际样本分箱、静音及尾部测量。
│   │       ├── VoiceSamplePcmTest.kt · 验证分块立体声、重采样后的时长和两种录音的时长边界。
│   │       ├── WavWrapTest.kt · 8 例（总长度/四标记位置/采样率=16000 且与常量同源/声道位深/字节率与块对齐/两长度字段自洽/PCM 原样搬运/空 PCM 不崩）
│   │       └── AmplitudeTest.kt · 响度换算 8 例（2026-11-04）：纯静音归 0 / 空块不除零 / 恒幅 RMS 与手算一致 / 满幅钳 1 / 映射区间钉死〔-50→0、-10→1、两端钳〕/ 小端字节序对称 / 奇数长度只取整样本 / 说话音量落映射中段
│   ├── live2d/                     · Live2D Cubism Android SDK 与 alive2d JNI。
│   │   ├── build.gradle.kts
│   │   ├── consumer-rules.pro
│   │   ├── LICENSE-MineAvata
│   │   ├── NOTICE.md
│   │   └── src/
│   │       └── main/
│   │           ├── AndroidManifest.xml
│   │           ├── cpp/
│   │           │   ├── CMakeLists.txt
│   │           │   ├── JE.h
│   │           │   ├── Live2D.cpp
│   │           │   ├── Live2DModel.cpp
│   │           │   └── Live2D/
│   │           │       ├── README.md
│   │           │       ├── cmake/
│   │           │       │   ├── Core.cmake
│   │           │       │   ├── Framework.cmake
│   │           │       │   ├── Glad.cmake
│   │           │       │   ├── Live2D.cmake
│   │           │       │   └── Main.cmake
│   │           │       ├── Core/
│   │           │       │   ├── CHANGELOG.md
│   │           │       │   ├── LICENSE.md
│   │           │       │   ├── README.ja.md
│   │           │       │   ├── README.md
│   │           │       │   ├── RedistributableFiles.txt
│   │           │       │   ├── include/
│   │           │       │   │   └── Live2DCubismCore.h
│   │           │       │   └── lib/
│   │           │       │       └── android/
│   │           │       │           ├── arm64-v8a/
│   │           │       │           │   └── libLive2DCubismCore.a
│   │           │       │           ├── x86/
│   │           │       │           │   └── libLive2DCubismCore.a
│   │           │       │           └── x86_64/
│   │           │       │               └── libLive2DCubismCore.a
│   │           │       ├── Framework/
│   │           │       │   ├── CHANGELOG.md
│   │           │       │   ├── CMakeLists.txt
│   │           │       │   ├── LICENSE.md
│   │           │       │   ├── README.ja.md
│   │           │       │   ├── README.md
│   │           │       │   ├── TRANSLATION.md
│   │           │       │   └── src/
│   │           │       │       ├── CMakeLists.txt
│   │           │       │       ├── CubismCdiJson.cpp
│   │           │       │       ├── CubismCdiJson.hpp
│   │           │       │       ├── CubismDefaultParameterId.cpp
│   │           │       │       ├── CubismDefaultParameterId.hpp
│   │           │       │       ├── CubismFramework.cpp
│   │           │       │       ├── CubismFramework.hpp
│   │           │       │       ├── CubismFrameworkConfig.hpp
│   │           │       │       ├── CubismJsonHolder.hpp
│   │           │       │       ├── CubismModelSettingJson.cpp
│   │           │       │       ├── CubismModelSettingJson.hpp
│   │           │       │       ├── ICubismAllocator.hpp
│   │           │       │       ├── ICubismModelSetting.hpp
│   │           │       │       ├── Live2DCubismCore.hpp
│   │           │       │       ├── Effect/
│   │           │       │       │   ├── CMakeLists.txt
│   │           │       │       │   ├── CubismBreath.cpp
│   │           │       │       │   ├── CubismBreath.hpp
│   │           │       │       │   ├── CubismEyeBlink.cpp
│   │           │       │       │   ├── CubismEyeBlink.hpp
│   │           │       │       │   ├── CubismPose.cpp
│   │           │       │       │   └── CubismPose.hpp
│   │           │       │       ├── Id/
│   │           │       │       │   ├── CMakeLists.txt
│   │           │       │       │   ├── CubismId.cpp
│   │           │       │       │   ├── CubismId.hpp
│   │           │       │       │   ├── CubismIdManager.cpp
│   │           │       │       │   └── CubismIdManager.hpp
│   │           │       │       ├── Math/
│   │           │       │       │   ├── CMakeLists.txt
│   │           │       │       │   ├── CubismMath.cpp
│   │           │       │       │   ├── CubismMath.hpp
│   │           │       │       │   ├── CubismMatrix44.cpp
│   │           │       │       │   ├── CubismMatrix44.hpp
│   │           │       │       │   ├── CubismModelMatrix.cpp
│   │           │       │       │   ├── CubismModelMatrix.hpp
│   │           │       │       │   ├── CubismTargetPoint.cpp
│   │           │       │       │   ├── CubismTargetPoint.hpp
│   │           │       │       │   ├── CubismVector2.cpp
│   │           │       │       │   ├── CubismVector2.hpp
│   │           │       │       │   ├── CubismViewMatrix.cpp
│   │           │       │       │   └── CubismViewMatrix.hpp
│   │           │       │       ├── Model/
│   │           │       │       │   ├── CMakeLists.txt
│   │           │       │       │   ├── CubismMoc.cpp
│   │           │       │       │   ├── CubismMoc.hpp
│   │           │       │       │   ├── CubismModel.cpp
│   │           │       │       │   ├── CubismModel.hpp
│   │           │       │       │   ├── CubismModelUserData.cpp
│   │           │       │       │   ├── CubismModelUserData.hpp
│   │           │       │       │   ├── CubismModelUserDataJson.cpp
│   │           │       │       │   ├── CubismModelUserDataJson.hpp
│   │           │       │       │   ├── CubismUserModel.cpp
│   │           │       │       │   └── CubismUserModel.hpp
│   │           │       │       ├── Motion/
│   │           │       │       │   ├── ACubismMotion.cpp
│   │           │       │       │   ├── ACubismMotion.hpp
│   │           │       │       │   ├── CMakeLists.txt
│   │           │       │       │   ├── CubismExpressionMotion.cpp
│   │           │       │       │   ├── CubismExpressionMotion.hpp
│   │           │       │       │   ├── CubismExpressionMotionManager.cpp
│   │           │       │       │   ├── CubismExpressionMotionManager.hpp
│   │           │       │       │   ├── CubismMotion.cpp
│   │           │       │       │   ├── CubismMotion.hpp
│   │           │       │       │   ├── CubismMotionInternal.hpp
│   │           │       │       │   ├── CubismMotionJson.cpp
│   │           │       │       │   ├── CubismMotionJson.hpp
│   │           │       │       │   ├── CubismMotionManager.cpp
│   │           │       │       │   ├── CubismMotionManager.hpp
│   │           │       │       │   ├── CubismMotionQueueEntry.cpp
│   │           │       │       │   ├── CubismMotionQueueEntry.hpp
│   │           │       │       │   ├── CubismMotionQueueManager.cpp
│   │           │       │       │   └── CubismMotionQueueManager.hpp
│   │           │       │       ├── Physics/
│   │           │       │       │   ├── CMakeLists.txt
│   │           │       │       │   ├── CubismPhysics.cpp
│   │           │       │       │   ├── CubismPhysics.hpp
│   │           │       │       │   ├── CubismPhysicsInternal.hpp
│   │           │       │       │   ├── CubismPhysicsJson.cpp
│   │           │       │       │   └── CubismPhysicsJson.hpp
│   │           │       │       ├── Rendering/
│   │           │       │       │   ├── CMakeLists.txt
│   │           │       │       │   ├── CubismClippingManager.hpp
│   │           │       │       │   ├── CubismClippingManager.tpp
│   │           │       │       │   ├── CubismRenderer.cpp
│   │           │       │       │   ├── CubismRenderer.hpp
│   │           │       │       │   ├── D3D11/
│   │           │       │       │   │   ├── CMakeLists.txt
│   │           │       │       │   │   ├── CubismNativeInclude_D3D11.hpp
│   │           │       │       │   │   ├── CubismOffscreenSurface_D3D11.cpp
│   │           │       │       │   │   ├── CubismOffscreenSurface_D3D11.hpp
│   │           │       │       │   │   ├── CubismRenderer_D3D11.cpp
│   │           │       │       │   │   ├── CubismRenderer_D3D11.hpp
│   │           │       │       │   │   ├── CubismRenderState_D3D11.cpp
│   │           │       │       │   │   ├── CubismRenderState_D3D11.hpp
│   │           │       │       │   │   ├── CubismShader_D3D11.cpp
│   │           │       │       │   │   ├── CubismShader_D3D11.hpp
│   │           │       │       │   │   └── CubismType_D3D11.hpp
│   │           │       │       │   ├── D3D9/
│   │           │       │       │   │   ├── CMakeLists.txt
│   │           │       │       │   │   ├── CubismNativeInclude_D3D9.hpp
│   │           │       │       │   │   ├── CubismOffscreenSurface_D3D9.cpp
│   │           │       │       │   │   ├── CubismOffscreenSurface_D3D9.hpp
│   │           │       │       │   │   ├── CubismRenderer_D3D9.cpp
│   │           │       │       │   │   ├── CubismRenderer_D3D9.hpp
│   │           │       │       │   │   ├── CubismRenderState_D3D9.cpp
│   │           │       │       │   │   ├── CubismRenderState_D3D9.hpp
│   │           │       │       │   │   ├── CubismShader_D3D9.cpp
│   │           │       │       │   │   ├── CubismShader_D3D9.hpp
│   │           │       │       │   │   └── CubismType_D3D9.hpp
│   │           │       │       │   ├── Metal/
│   │           │       │       │   │   ├── CMakeLists.txt
│   │           │       │       │   │   ├── CubismCommandBuffer_Metal.hpp
│   │           │       │       │   │   ├── CubismCommandBuffer_Metal.mm
│   │           │       │       │   │   ├── CubismOffscreenSurface_Metal.hpp
│   │           │       │       │   │   ├── CubismOffscreenSurface_Metal.mm
│   │           │       │       │   │   ├── CubismRenderer_Metal.hpp
│   │           │       │       │   │   ├── CubismRenderer_Metal.mm
│   │           │       │       │   │   ├── CubismRenderingInstanceSingleton_Metal.h
│   │           │       │       │   │   ├── CubismRenderingInstanceSingleton_Metal.m
│   │           │       │       │   │   ├── CubismShader_Metal.hpp
│   │           │       │       │   │   ├── CubismShader_Metal.mm
│   │           │       │       │   │   ├── MetalShaders.metal
│   │           │       │       │   │   └── MetalShaderTypes.h
│   │           │       │       │   ├── OpenGL/
│   │           │       │       │   │   ├── CMakeLists.txt
│   │           │       │       │   │   ├── CubismOffscreenSurface_OpenGLES2.cpp
│   │           │       │       │   │   ├── CubismOffscreenSurface_OpenGLES2.hpp
│   │           │       │       │   │   ├── CubismRenderer_OpenGLES2.cpp
│   │           │       │       │   │   ├── CubismRenderer_OpenGLES2.hpp
│   │           │       │       │   │   ├── CubismShader_OpenGLES2.cpp
│   │           │       │       │   │   └── CubismShader_OpenGLES2.hpp
│   │           │       │       │   └── Vulkan/
│   │           │       │       │       ├── CMakeLists.txt
│   │           │       │       │       ├── CubismClass_Vulkan.cpp
│   │           │       │       │       ├── CubismClass_Vulkan.hpp
│   │           │       │       │       ├── CubismOffscreenSurface_Vulkan.cpp
│   │           │       │       │       ├── CubismOffscreenSurface_Vulkan.hpp
│   │           │       │       │       ├── CubismRenderer_Vulkan.cpp
│   │           │       │       │       ├── CubismRenderer_Vulkan.hpp
│   │           │       │       │       └── Shaders/
│   │           │       │       │           ├── CMakeLists.txt
│   │           │       │       │           └── src/
│   │           │       │       │               ├── common.glsl
│   │           │       │       │               ├── FragShaderSrc.frag
│   │           │       │       │               ├── FragShaderSrcMask.frag
│   │           │       │       │               ├── FragShaderSrcMaskInverted.frag
│   │           │       │       │               ├── FragShaderSrcMaskInvertedPremultipliedAlpha.frag
│   │           │       │       │               ├── FragShaderSrcMaskPremultipliedAlpha.frag
│   │           │       │       │               ├── FragShaderSrcPremultipliedAlpha.frag
│   │           │       │       │               ├── FragShaderSrcSetupMask.frag
│   │           │       │       │               ├── VertShaderSrc.vert
│   │           │       │       │               ├── VertShaderSrcMasked.vert
│   │           │       │       │               └── VertShaderSrcSetupMask.vert
│   │           │       │       ├── Type/
│   │           │       │       │   ├── CMakeLists.txt
│   │           │       │       │   ├── csmMap.hpp
│   │           │       │       │   ├── csmRectF.cpp
│   │           │       │       │   ├── csmRectF.hpp
│   │           │       │       │   ├── csmString.cpp
│   │           │       │       │   ├── csmString.hpp
│   │           │       │       │   ├── csmVector.hpp
│   │           │       │       │   └── CubismBasicType.hpp
│   │           │       │       └── Utils/
│   │           │       │           ├── CMakeLists.txt
│   │           │       │           ├── CubismDebug.cpp
│   │           │       │           ├── CubismDebug.hpp
│   │           │       │           ├── CubismJson.cpp
│   │           │       │           ├── CubismJson.hpp
│   │           │       │           ├── CubismString.cpp
│   │           │       │           └── CubismString.hpp
│   │           │       ├── Glad/
│   │           │       │   ├── CMakeLists.txt
│   │           │       │   ├── README.md
│   │           │       │   ├── include/
│   │           │       │   │   ├── GL/
│   │           │       │   │   │   └── glew.h
│   │           │       │   │   └── KHR/
│   │           │       │   │       └── khrplatform.h
│   │           │       │   └── src/
│   │           │       │       └── glad.c
│   │           │       └── Main/
│   │           │           ├── CMakeLists.txt
│   │           │           └── src/
│   │           │               ├── CMakeLists.txt
│   │           │               ├── LAppAllocator.cpp
│   │           │               ├── LAppAllocator.hpp
│   │           │               ├── LAppDefine.cpp
│   │           │               ├── LAppDefine.hpp
│   │           │               ├── LAppModel.cpp
│   │           │               ├── LAppModel.hpp
│   │           │               ├── LAppPal.cpp
│   │           │               ├── LAppPal.hpp
│   │           │               ├── LAppTextureManager.cpp
│   │           │               ├── LAppTextureManager.hpp
│   │           │               ├── Log.cpp
│   │           │               ├── Log.hpp
│   │           │               ├── MatrixManager.cpp
│   │           │               ├── MatrixManager.hpp
│   │           │               ├── MotionTag.hpp
│   │           │               ├── stb_image.h
│   │           │               └── fine-grained/
│   │           │                   ├── Model.cpp
│   │           │                   └── Model.hpp
│   │           └── java/
│   │               └── com/
│   │                   └── arkueid/
│   │                       └── alive2d/
│   │                           ├── Live2D.java
│   │                           ├── Live2DModel.java
│   │                           ├── MotionPriority.java
│   │                           └── StandardParams.java
│   ├── workenv/                    · 跨平台 Agent 执行环境核心（纯 JVM，零 Android 依赖）：四组平台分流端口、文件八件套、搜索、容器协议、后台作业、自适应工具层与 Linux/Windows 宿主机后端
│   │   ├── CLAUDE.md               · WorkEnv 模块规则与现行实现索引
│   │   ├── NOTICE.md               · WorkEnv 随包二进制、容器镜像来源、许可证与验证记录
│   │   ├── LICENSES/GPL-2.0.txt    · GNU GPL v2 许可证全文
│   │   ├── build.gradle.kts        · [构建配置·不展开]（纯 JVM kotlin.jvm + java-library + kotlin.serialization + koin-core + JUnit5）
│   │   └── src/
│   │       ├── main/java/com/mine/mio/core/workenv/
│   │       │   ├── env/            · 跨平台执行环境端口与宿主机后端
│   │       │   │   ├── ExecutionEnvironmentContracts.kt · 四组平台分流端口（EnvironmentPathPolicy / EnvironmentRootView / ShellBackend / HostBinaryLocator / HostStorageGateway）与 EnvironmentDescriptor / PlatformWorkEnvProfile
│   │       │   │   ├── ContainerMountPathPolicy.kt · 容器挂载视图路径策略（委托 RootResolver，保留 Android Proot 语义）
│   │       │   │   ├── HostDirectoryPathPolicy.kt · 宿主机目录路径策略（支持相对路径、Linux 绝对路径、Windows 盘符与受限沙箱/宿主机直通两档）
│   │       │   │   ├── HostDirectoryRootView.kt · 宿主机目录浏览视图（WorkEnvFileRepository 宿主机分流实现）
│   │       │   │   ├── SystemPathBinaryLocator.kt · 桌面/服务器二进制定位器（优先 bundledBinDir，其次按系统 PATH 与 PATHEXT 定位）
│   │       │   │   ├── HostShellBackends.kt · 命令执行后端分流实现（Proot / AndroidNative / LinuxHost / WindowsHost）
│   │       │   │   ├── ShellBackendRouter.kt · 双轨 Shell 路由器（支持 target=auto/native/container 同会话自由切换与审批标签）
│   │       │   │   └── HostWorkEnvFactory.kt · Windows/Linux 纯 JVM 宿主机 WorkEnv 装配工厂与 DesktopHostStorageGateway（按 HostPlatform 自动装配桌面 OS 沙箱 `containerBackend`）
│   │       │   ├── sandbox/        · 桌面 OS 沙箱 `containerBackend` 后端集（与 Android proot 同槽位）
│   │       │   │   └── DesktopSandboxBackends.kt · `DesktopSandboxFactory`、`BwrapShellBackend`（Linux）、`SeatbeltShellBackend`（macOS）与 `WindowsSandboxShellBackend`（Windows）
│   │       │   ├── filecore/       · L0 纯 Kotlin 文件沙箱
│   │       │   │   ├── WorkEnvLimits.kt · 限额常量唯一权威（读 512K〔转发 core:model WORKENV_READ_MAX_BYTES——domain 接口默认参数引用它〕/写 2M〔**AI 侧 only**〕/**编辑器写 64M `EDITOR_WRITE_MAX_BYTES`——与 AI 写入是两把尺子：AI 几千字就够，用户改 10MB 日志是正常需求，用 2M 卡住等于"能打开不能存"**/列表 500/搜索 100/行 200 字/导入·导出 20M/grep 跳文件 512K/rg 超时 15s/探测 3s；改数字 = 改产品口径先过方案 §1 D6）
│   │       │   │   ├── PathGuard.kt · 路径守卫（一切相对路径唯一闸：空串/绝对路径/前导斜杠拒、反斜杠归一、canonical + 前缀 + separator 校验——拒 .. 逃逸与同前缀兄弟目录欺骗；违规返回 null 不抛）
│   │       │   │   ├── RootResolver.kt · 按会话工作目录解析相对路径，支持容器目录和固定挂载，返回逻辑绝对路径
│   │       │   │   ├── ContainerRootView.kt · 容器根视图（M4 UI 全权限视野）：容器视角相对路径 → 宿主真实 File——`""`=rootfs 根、`workspace/*`→`files/*`、`tmp/*`→`tmp/*`（两个挂载点在 rootfs 磁盘上不存在，proot -b 注入）；根列表注入 workspace/tmp 两项且排最前；`..` 只在视图内回退（技术边界，非防人）；list/readText/**openWindowed**/importBytes/createEntry（新建空文件/目录，视图根层拒挂载点同名）/delete 六操作，**不设系统目录只读、不二次确认**（用户令：不对人设防）；**writeText 走独立 64MB 编辑器上限**（不与 AI 写入的 2MB 混用）；readText 整份读改**流式 decode**（不再 readBytes 落地整份）
│   │       │   │   ├── WorkEnvFileException.kt · 文件面可读失败态（消息即给用户/AI 看的可读中文；工具层前缀 ❌、用户侧 impl 收敛 null/false）
│   │       │   │   ├── EditPatcher.kt · 替换补丁器（workenv_edit_file 语义核心：逐字精确 → CRLF 归一保留原换行 → 行尾空白容错三级匹配，多匹配且未开 replace_all 拒并报数，返回起始行号与精简 diff 预览）
│   │       │   │   ├── PatchParser.kt · 多文件结构化补丁语法解析器（Begin/End Patch 信封、Add/Update/Move/Delete 与 hunk 校验）
│   │       │   │   ├── PatchApplier.kt · 两阶段原子多文件补丁执行器（零写入预校验、四级模糊定位、换行保留与原子落盘）
│   │       │   │   ├── GlobMatcher.kt · glob→Regex 翻译器（Kotlin 回退引擎用：** 跨段 / * 段内 / ? 单字符，`{a,b}` 可读拒绝；口径对齐 rg gitignore——无斜杠 = basename 任意深度、含斜杠 = 完整相对路径；⚠ KDoc 里禁写斜杠星连体形式——Kotlin 块注释嵌套会吞掉整个文件）
│   │       │   │   ├── FileWindowedTextSource.kt · **窗口化文本源（M1.5 只读档）**：整份不进内存，按行窗口随机读盘；**稀疏行索引**（每 1024 行记一个字节偏移，千万行仅约 1 万锚 ≈80KB；全量索引要 80MB = 把省下的内存又吃回去）+ **定锚重读**（读第 N 行取最近锚点顺读，最多多读 1024 行）；建索引流式扫字节不 decode；UTF-16 保持 2 字节对齐不劈码元；行数口径 = 换行数+1（与 EditorDocument.LineIndex 一致，尾部换行的空行要补）；回归门 = :core:workenv:test FileWindowedTextSourceTest 11 例（UTF-8/UTF-16LE/BE/GB18030 任意窗口对拍 + 跨锚点 + CRLF + 越界收窄 + 空文件）
│   │       │   │   ├── FileOps.kt · 文件面操作原语（list 目录优先名称序 500 截断 / readText 头部截断 totalBytes 报全量 / write 临时文件+原子替换+自动建父目录+2M 上限 / delete 递归计数拒删根 / move 目标已存在拒+跨设备退化复制 / importBytes 名称消毒+同名 (n) 后缀+20M 上限 / stats / resolveOrThrow 空串=根、违规抛可读）；**readText/readTextRange 前置 requireTextual 二进制门**（2026-11-13：归一化分类非 Text 抛可读错误带型名与大小——AI 读 mp4 得 512KB 乱码字符进上下文比拒绝更有害；edit 走 readText 同享此门；UI 面读走 ContainerRootView 自带 NUL 门不受影响）
│   │       │   │   └── KotlinSearch.kt · Kotlin 回退搜索引擎（grep 逐行扫描带行号 + 首块 NUL 嗅探跳二进制 + >512K 跳过 + 200 字行截断 + 单文件失败不拖垮整场 / globWalk 目录与文件都参与 + 起点自身不进结果 / walkFiles·walkAll DFS 序列）
│   │       │   ├── linuxenv/       · L2 rootfs 安装链 + 执行链（M2方案 §3.3/§3.4；shell 工具面已接线 = tool/WorkEnvShellTools）
│   │       │   │   ├── RootfsRegistry.kt · 内置官方 rootfs 常量表（Alpine 3.24.4 单 ABI aarch64：SHA-256、字节数与四源 failover 序 dl-cdn→阿里→中科大→tuna；`specFor` 只映射 arm64-v8a）
│   │       │   │   ├── RootfsMeta.kt · 容器 meta.json（`envs/<id>/rootfs/meta.json`）：@Serializable imageId/**displayName**〔M4 新增：登记表退役后唯一展示名来源〕/version/abi/sha256/sizeBytes/installedAt/sourceUrl/verified〔恒 false〕；读写 = 原子替换、损坏=null；toImageInfo 投影 displayName 空则回落 imageId
│   │       │   │   ├── TarReader.kt · 低层 tar 流读取器（512B 块 + 头部校验和验证 + ustar prefix + GNU 'L'/'K' 长名 + PAX 'x' path·linkpath 两键〔'g' 全局跳过〕；base-256 拒收、扩展头 1MB 上限、半块 EOF=截断报错；TarEntry 头模型 + TarExtractException 可读异常）
│   │       │   │   ├── TarGzExtractor.kt · .tar.gz 物化器（GZIPInputStream + TarReader；安检三闸 = normalizeTarPath 拒 ..·绝对路径〔抛可读异常〕/ safeResolve canonical 前缀〔复用 PathGuard〕/ symlink 目标解链校验逃逸拒收；绝对目标 symlink=chroot 语义以根树重锚并相对化落链〔Alpine 真镜像 306/335 条绝对形〕；hardlink 降级复制、FIFO/设备跳过；mode→owner rwx、mtime 落地；协作取消每条目一拍；返回落地条目数 + onEntry 进度回调）
│   │       │   │   ├── RootfsPatcher.kt · 五修（幂等：DNS〔已有非回环解析器不动；symlink/缺失/只剩回环 → 重写默认三源含 223.5.5.5 + edns0〕/ hosts v4+v6 localhost 各查各补〔含 hostname 别名〕/ hostname 空缺才写 mio / etc/default/locale LANG=C.UTF-8 / android_gid_<id> 组名映射〔/proc/self/status Groups，groupIds 注入缝供测试〕+ tmp·var/tmp 世界可写·root 收紧；etc/ 缺失静默）
│   │       │   │   ├── RootfsDoctor.kt · 落盘状态判定——**M4 env-keyed**：`envRootfsDir(envDir)` = `envs/<id>/rootfs/`、`envRootTree(envDir)` = 其下 `root/`、`check(envDir)` 静态三态（已装 = meta 在 + `root/bin/sh` isFile；缺腿 = Broken）；`imageDir/rootTree/rootfsDir`（M2/M3 共享按 imageId）**已退役**
│   │       │   │   ├── RootfsDownloader.kt · 下载器接口（测试缝：dest 落件 + 边下边算 sha256 单遍返回十六进制全串 + onProgress + isActive 协作取消）+ HttpRootfsDownloader 实现（HttpURLConnection 30s 连接/60s 读超时、512KB 进度节拍、非 200 抛 IOException）
│   │       │   │   ├── RootfsInstaller.kt · 安装链编排——**M4 env-keyed**（一区一容器）：per-envId Mutex/状态流〔同区拒双跑、异区并行〕；failover 逐源下载 → **sha256 一律不校验**〔首个可用源即收，实算值照记 meta 排查〕→ TarGzExtractor 解压 staging → 五修 → meta 写 staging → 目录 rename 原子换位〔旧树 .old-*，失败回滚〕→ Doctor 复检；**落点 = `envs/<id>/rootfs/`**（删工作区递归带走 = 同生共死）；uninstall 只删本区；`rootTreePath(envId)` 路径现取；`startInstall(envId)` 后台受理〔pendingStarts 去重 + 进程级作用域，失败进 failures 流〕；工作区不存在 = 前置可读错误
│   │       │   │   ├── RootfsSpecResolver.kt · 安装规格解析（纯函数，自 RootfsInstaller 拆出守 300 行门）：url 非空 ⇒ 自定义 spec（单源直链、sha256 空、总量未知=不定量进度、显示名由链接尾段推导）；url 空 ⇒ 走 specFor 取内置官方条目；非 http(s) 链接 = null
│   │       │   │   ├── RootfsSwapper.kt · 容器换位器（自 RootfsInstaller 拆出守 300 行门）：**树 + meta 一起原子换位**（`rootfs/` 与 `rootfs.meta.json` 同级，单换树会产生「新树配旧 meta」不一致）——旧树/旧 meta 双挪 `.old-*` → 新树/新 meta 依次 move → 任一失败双双回滚 → 成功删旧；先树后 meta（meta 失败 ⇒ Doctor 判 Broken 可重装）
│   │       │   │   ├── LinuxEnvRepositoryImpl.kt · LinuxEnvRepository 实现（M3 多容器形态：containers = 安装器状态流×登记流 combine + defaultContainerUrl 透出 + addContainer〔登记即 refresh 翻新〕+ install/reinstall/uninstall(imageId) + removeContainer〔先卸树再删登记，内置对齐条目 registry 拒删〕+ imageInfo；**addContainer/removeContainer 异常收敛 = 可读文本，CancellationException 先重抛**〔登记/装配意外绝不穿到 VM 杀进程〕）+ linuxEnvStatusSummary 五态人读投影（Downloading 负值 = 不定量；CapabilityProbe rootfsStatus 同源文案）
│   │       │   │   ├── ProotCommand.kt · proot argv 纯函数（M2-D9/D11 全形态：--kill-on-exit --root-id --link2symlink -r root/ -w cwd + 四固定 bind〔files→/workspace、envTmp→/tmp、farm→/opt/mcbin、nativeLibraryDir 身份 bind〕+ /dev·/proc·/sys 在场才绑〔判据注入缝〕+ **外部根可选 -b ext:/ext + 技能根可选 -b skills:/skills（skill M6：技能脚本容器内原地执行）**+ env -i 净环境〔PATH 六段+:/opt/mcbin、TERM=dumb、LANG/LC_ALL=C.UTF-8〕+ sh 尾两形态〔单发 sh -c 'cd -- "$1" && eval "$2"' mc 位置参数防转义 / 会话裸 sh〕；env() 三件 PROOT_LOADER/PROOT_TMP_DIR/TMPDIR 必设〔T13 真机发现兑现〕；containerCwd 归一三态；SKILLS_DIR 常量 /skills）
│   │       │   │   ├── HostBinFarm.kt · 宿主工具 farm：在 bin/ 维护 rg 符号链接指向 nativeLibraryDir/librg.so 并清理目录内多余旧链，挂载到容器 /opt/mcbin；幂等且缺席不阻塞
│   │       │   │   ├── OneShotRunner.kt · 单发原语（合流 redirectErrorStream + 限额排水 + 超时与取消递归回收进程树）
│   │       │   │   └── ShellExecutor.kt · proot 容器 Shell 执行门面：校验工作区与本区 rootfs、准备工具农场与五修、产出容器启动规格 `ShellLaunchSpec`
│   │       │   ├── git/            · 可选 Git Worktree 隔离支持（供子代理 `isolation="worktree"` 消费）
│   │       │   │   ├── GitWorktreeHelper.kt · 临时分支工作树建/列/收口清理与非 Git 环境明示拒绝助手
│   │       │   │   └── WorkEnvWorktreeAdapter.kt · 将 `SubagentWorktreePort` 桥接到 `WorkEnvEngine` 与 `GitWorktreeHelper`
│   │       │   ├── process/        · 统一终端进程引擎（直写日志、实时增量/尾读、交互 stdin、超时自动转后台与常驻守护）
│   │       │   │   ├── ProcessTransport.kt · `ShellLaunchSpec`、`ManagedProcessHandle`、`PtyProcessProvider` 扩展口与 `ProcessLauncher` / `PipeProcessHandle`
│   │       │   │   ├── ProcessLogReader.kt · 进程日志并发读取器：UTF-8 边界对齐增量切片、尾读与前台头尾摘要
│   │       │   │   ├── SleepCommandGuard.kt · 前台 `sleep >= 25s` 空等拦截器，引导改用后台或通知等待
│   │       │   │   └── ProcessSessionManager.kt · 进程生命周期管理器：直写 `jobs/<id>.log`、超时平滑晋升后台、`sendInput`、256MB watchdog 与 `isDaemon`
│   │       │   ├── probe/          · 二进制探测与 ripgrep 引擎
│   │       │   │   ├── BinaryLocator.kt · Android nativeLibraryDir 伪装二进制定位器（实现 HostBinaryLocator）
│   │       │   │   ├── CapabilityProbe.kt · 跨平台能力探针：惰性缓存，按 supportsContainer 探测 proot 或宿主机 Shell 与 rg 能力
│   │       │   │   ├── ManagedRipgrepRuntime.kt · 桌面/云端工作区自托管 `rg` 下载与解压落盘管理（支持取消中断，失败静默降级 Kotlin 搜索）。
│   │       │   │   ├── RipgrepRunner.kt · ripgrep 进程运行器（支持动态 `binaryProvider` 热感知自托管 `rg`，argv 数组式零 shell，读满即杀与中断取消上抛）。
│   │       │   │   └── SearchEngines.kt · 搜索引擎选择器（grep/glob 双入口：rg 优先，Failure 即时降级 Kotlin；结果尾注 engine=ripgrep|kotlin；非法正则的 PatternSyntaxException 留给工具层转可读错误）
│   │       │   ├── store/          · 文件系统即真相存储
│   │       │   │   ├── WorkEnvMeta.kt · 工作区 meta.json（`envs/<id>/meta.json`）：@Serializable formatVersion/id/name/createdAt/updatedAt + **M6 拓展四字段 extGlobal/extNativeShell/extTreeUri/extPath**——**M4 起无 `rootfsId`**（旧 meta 该键被 ignoreUnknownKeys 静默忽略）；原子写、损坏=null；`envRootfsDir` 同级放 `rootfs/`（容器随工作区）
│   │       │   │   ├── WorkEnvStore.kt · 工作区存储（MutableStateFlow 触发器 → 目录扫描 Flow 倒排；create 铸 UUID + mkdirs files/、rename、delete 递归删整目录（不回清绑定列）；filesDirFor 存在性即真相不建目录；**metaFor/setRootfsId（M3）：绑定读写两腿——setRootfsId 原子重写 + bump updatedAt，不校验目标在装（悬空 = shell 前置报错）**；validateId 拒空·点·斜杠·NUL——绑定列可能残留任意脏串，路径注入第一道防线）
│   │       │   │   └── ZipExporter.kt · 整包导出（files/ 子树 → ByteArray；预测量 >20M 先拒；目录以 rel/ 条目入 zip；根本身跳过）
│   │       │   ├── tool/           · 跨平台工作环境十一件套工具（文件九件含 `workenv_apply_patch` + `workenv_shell` + `workenv_process`）
│   │       │   │   ├── WorkEnvToolContext.kt · 为 WorkEnv 工具解析会话目录与挂载、维护会话级文件 mtime 读后防覆盖快照并收敛错误
│   │       │   │   ├── WorkEnvReadTools.kt · 文件目录列表和文本读取，支持会话路径、统一带行号与总行数输出及按行分段读取
│   │       │   │   ├── WorkEnvWriteTools.kt · workenv_write_file（mtime 校验 + FileOps 原子写）+ workenv_edit_file（mtime 校验 + EditPatcher 三级容错替换 + 起始行号与 diff 预览回执）
│   │       │   │   ├── WorkEnvApplyPatchTool.kt · `workenv_apply_patch` 多文件原子结构化补丁工具（`ToolAccess.WRITE`，落盘前 mtime 校验与写后快照刷新）
│   │       │   │   ├── WorkEnvMoveTools.kt · workenv_delete_file（递归删返回条目数，拒删根）+ workenv_move_file（source/destination，目标已存在拒不覆盖；**跨根拒 = external 或 skills 双旗任一不等（skill M6 三根）**）
│   │       │   │   ├── WorkEnvSearchTools.kt · workenv_glob（pattern+可选起始目录，≤500 条）+ workenv_grep（正则+path/glob/ignore_case 可选；**M8：+output_mode 三模式（content 缺省/files_with_matches/count）+context/context_before/context_after 上下文行（现场读文件，块间 --）+show_line_numbers（缺省 true）+head_limit（缺省 250）+offset 翻页**；引擎扫描上限 = min(offset+head_limit, SEARCH_HARD_CAP 1000)）——双双走 SearchEngines 且结果尾注 engine=ripgrep|kotlin；normalizedStart 起始目录存在性校验+相对化；prop() schema 简写；**engine 阻塞叶子包 runInterruptible（2026-11-11 停止线）**——取消即杀 rg 上抛，不再跑完
│   │       │   │   ├── GrepPages.kt · grep 工具层后处理纯函数（M8 新增，单测直钉）：分页 page/hasMore、三模式行构造（content 行号开关、files 去重保序、count 聚合）、上下文行块（readWindow 现场读文件，越界/读失败只丢上下文不丢命中行）、pathPrefix 根前缀回填（ext/、skills/；文件读取恒用未前缀 relPath）——引擎 argv 零改动，双轨语义天然一致
│   │       │   │   ├── WorkEnvShellTools.kt · `workenv_shell` 统一命令启动工具（同步/超时自动转后台/显式后台/`is_daemon`/双轨 target 与前台长 sleep 拦截）
│   │       │   │   ├── WorkEnvProcessTool.kt · `workenv_process` 进程控制工具（list 列表 / read 运行中实时增量与尾读 / input 发 stdin 与信号 / stop 杀树）
│   │       │   │   ├── ProcessResultText.kt · 终端同步完成、后台晋升、实时读、停止与终态通知文案拼装纯函数
│   │       │   │   ├── BackgroundJobCenterImpl.kt · `WorkEnvJobProvider`：映射 `ProcessSessionManager` 快照，支持运行中实时读尾窗日志并转发停止请求
│   │       │   │   └── WorkEnvTools.kt · `workenvTools` 聚合函数（文件九件含 `workenv_apply_patch` + `workenv_shell` + `workenv_process`）
│   │       │   ├── WorkEnvPermissionEnvironment.kt · 工作区范围及设备授权状态
│   │       │   ├── WorkEnvEngine.kt · 跨平台工作区与容器执行门面，持有 `ProcessSessionManager`、双轨 `ShellBackendRouter` 与私有 `jobs` 目录
│   │       │   ├── WorkEnvWorkspaceSource.kt · 受授权项目根解析和运行环境取值
│   │       │   ├── WorkEnvRepositoryImpl.kt · WorkEnvRepository 实现（Store 阻塞文件操作统一包 Dispatchers.IO；setRootfsId/getRootfsId 容器绑定两腿同 IO 调度；**引擎惰性**：构造收 `() -> WorkEnvEngine` + by lazy，次构造直收引擎给单测）
│   │       │   ├── WorkEnvFileRepositoryImpl.kt · WorkEnvFileRepository 实现（用户侧 null/false 契约唯一收敛点：io(op){}——CancellationException 先重抛、其余异常收敛 null/false 并落 MineLog.w（TAG=WorkEnvRepo + 操作名）；delete/createEntry 收敛 Boolean、stats 兜零值、capabilities suspend+IO 调度（首调真 exec 多枚））
│   │       │   └── di/WorkEnvModule.kt · 平台无关公共装配 workenvCoreModule 与纯 JVM 宿主机装配 hostWorkEnvModule
│   │       └── test/java/com/mine/mio/core/workenv/ · 纯 JVM 单测 32 文件 193 例（JUnit5 + @TempDir，跑 :core:workenv:test）
│   │           ├── env/HostDirectoryPathPolicyTest.kt · 宿主机目录策略、浏览视图、旧 meta 兼容与删除守卫单测 4 例
│   │           ├── env/HostShellAndBinaryLocatorTest.kt · PATH 二进制定位、Linux/Windows argv 规则与宿主机真进程/中文 UTF-8/超时/取消/后台作业实测 3 例
│   │           ├── env/ShellBackendRouterTest.kt · 双轨路由策略、未装容器自动落原生与 target 显式切换单测 4 例
│   │           ├── WorkEnvStepOneDefectRegressionTest.kt · M10 四项复审缺陷回归（宿主机 pinned cwd 归一 / 三端缺失 cwd 拒回退 / 根目录 PathGuard / 未绑定会话默认原生摘要）4 例
│   │           ├── filecore/PathGuardTest.kt · 路径守卫 8 例（正常解析/嵌套不存在也可解析/.. 逃逸/绝对路径两形态/空串纯点/同前缀兄弟欺骗/反斜杠归一/符号链接逃逸——Windows 无权限即跳过，真机语义归红队验收）
│   │           ├── filecore/GlobMatcherTest.kt · glob 翻译 6 例（basename 任意深度/含斜杠全路径/** 匹配零层/单星不跨段+问号恰一字符/花括号可读拒绝/空模式拒绝+正则元字符字面转义）
│   │           ├── filecore/EditPatcherTest.kt · 替换补丁器 9 例（精确替换/空 old_text/零匹配/多匹配报数/replaceAll/不重叠计数/CRLF 容错保换行/行尾空白容错与多命中拒绝/带尾随换行整行删除与 diff 预览）
│   │           ├── filecore/ApplyPatchTest.kt · 多文件原子补丁 8 例（多 hunk/混合 Add·Update·Move·Delete/CRLF 保留/模糊匹配与歧义拒绝/部分失败零副作用/路径穿越与 2MB 及二进制拦截/语法拒绝/工具端到端）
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
│   │           │   ├── HostBinFarmTest.kt · HostBinFarm 单测 5 例：rg 链接就位、缺席跳过、清理多余旧链、幂等与错链重建
│   │           │   └── ShellExecutorPrepareTest.kt · proot 前置失败态单测（工作区缺失、容器未装或损坏、proot 缺席绝无宿主机旁路）
│   │           ├── git/GitWorktreeHelperTest.kt · 临时 Git 仓库建/列/自动清理/脏工作树保留与非 Git 目录拒绝单测 2 例
│   │           ├── process/        · 终端进程引擎单测
│   │           │   ├── ProcessLogReaderTest.kt · UTF-8 切片边界、并发实时追加、>128KB 尾读与头尾摘要单测
│   │           │   └── ProcessSessionManagerTest.kt · 同步直返、超时自动转后台、实时读、`stdin` 交互、daemon 免超时、输出上限 watchdog 与取消回收真进程单测
│   │           ├── probe/ManagedRipgrepRuntimeTest.kt · Windows zip / Linux tar.gz 自托管 `rg` 提取与 `RipgrepRunner` 动态热感知单测。
│   │           ├── probe/RipgrepArgvTest.kt · argv 钉形 3 例（完整形态逐项/极简形态+减号开头 pattern 安坐 -e 后/filesArgv 两形态；纯函数不真跑 rg）
│   │           ├── env/WorkEnvHostProfileTest.kt · `PlatformWorkEnvProfile.forCurrentHost` 按真实 JVM 宿主推导 Windows/Linux/Android 档案单测
│   │           ├── sandbox/DesktopSandboxBackendsTest.kt · 三端 OS 沙箱工厂分流、bwrap/Seatbelt/Windows 沙箱参数与逃逸阻断及 `HostWorkEnvFactory` 自动装配单测
│   │           ├── store/WorkEnvMetaTest.kt · 验证旧元数据兼容、共享挂载开关、授权撤销与工作区删除归属
│   │           ├── tool/GrepPagesTest.kt · grep 后处理纯函数 6 例（M8 新增：分页跳过再截取/hasMore 两判据/content 行号开关与前缀回填/files 去重保序 + count 聚合/上下文行块现场读文件 + 块间 -- + 越界行缺失/文件缺失只剩命中行）
│   │           ├── tool/WorkEnvProcessToolsTest.kt · `SleepCommandGuard`、`workenv_shell`、`workenv_process` 实时读/会话隔离/停止与 `WorkEnvJobProvider` 端到端单测
│   │           ├── tool/WorkEnvReadEditGuardTest.kt · `workenv_read_file` 统一行号、`workenv_edit_file` diff 预览及会话级 mtime 防覆盖写守卫单测 2 例
│   │           └── tool/ShellResultTextTest.kt · shell 结果文本 6 例（成功结果行形态+尾空白裁剪/非零退出码原样回填不转失败/无输出占位/截断尾注限额明示/超时文本带部分输出供自纠/拒绝文本对方案契约+❌ 前缀归工具层）
│   ├── workenv-android/            · Android 工作环境适配库（依赖 core:workenv）：承接原生二进制、Android 存储授权、proot 装配与真机冒烟测试
│   │   ├── build.gradle.kts        · [构建配置·不展开]（android.library，api core:workenv，useLegacyPackaging=true 解压 jniLibs）
│   │   └── src/
│   │       ├── main/AndroidManifest.xml · 空壳模块清单
│   │       ├── main/jniLibs/arm64-v8a/ · Android 伪装原生二进制三件（libproot_exec.so / libproot_loader.so / librg.so，溯源见 core/workenv/NOTICE.md）
│   │       ├── main/java/com/mine/mio/core/workenv/android/
│   │       │   ├── AndroidWorkEnvFactory.kt · Android WorkEnvEngine 装配工厂与 AndroidHostStorageGateway
│   │       │   ├── AndroidWorkEnvModule.kt · Android Koin 模块 workenvAndroidModule（聚合 workenvCoreModule）
│   │       │   └── ExternalStorageAccess.kt · Android 全文件访问授权查询与系统设置页跳转
│   │       └── androidTest/java/com/mine/mio/core/workenv/ · 真机冒烟 2 文件 6 例（:core:workenv-android:connectedDebugAndroidTest）
│   │           ├── linuxenv/SymlinkSmokeTest.kt · 真机 symlink 冒烟 4 例：HostBinFarm rg 链接幂等与错链重建、TarGzExtractor 相对与绝对目标重锚 symlink 落地
│   │           └── probe/CapabilityProbeSmokeTest.kt · app-uid 探针冒烟 2 例：验证 rg 与 proot 真 exec 及 proot ptrace 闸门
│   ├── memory/                     · 三层记忆引擎（KMP：`android` + `jvm`，Room 2.8.5 + BundledSQLiteDriver）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（KMP `android` + `jvm` + Room KSP + JUnit5）
│   │   └── src/
│   │       ├── commonMain/kotlin/com/mine/mio/core/memory/ · 实体（4）、DAO（3）与 `db/MemoryDatabase.kt`（`@ConstructedBy`）
│   │       ├── androidMain/kotlin/com/mine/mio/core/memory/di/MemoryAndroidModule.kt · Android `memoryModule`（原 memory.db 路径）
│   │       ├── jvmMain/kotlin/com/mine/mio/core/memory/di/MemoryJvmModule.kt · 桌面/服务器 JVM `memoryJvmModule(dir)` 与内存测试工厂
│   │       ├── jvmCommonMain/kotlin/com/mine/mio/core/memory/
│   │       │   ├── consolidate/    · 消息窗口、进度差集与三层整理编排
│   │       │   ├── store/          · `MemoryPaths`/`MemoryMappers`/`MemoryDraftFiles`/`MemoryChangeSet`/`MemoryBatch`（KMP 写事务）/`MemoryRepositoryImpl`
│   │       │   ├── tool/           · 记忆四工具与小说场景工具
│   │       │   └── di/MemoryModule.kt · 跨平台 `memoryCoreModule`
│   │       └── jvmTest/kotlin/com/mine/mio/core/memory/
│   │           ├── store/          · `MemoryBatchTest.kt`（脱 Robolectric 直跑 BundledSQLiteDriver）、`MemoryDatabaseJvmTest.kt` 及文件/历史测试
│   │           ├── tool/           · 域分流与 MEMORY 溯源单测
│   │           └── consolidate/    · 消息窗口、进度差集和三层整理预设测试
│   ├── device/                     · 跨平台设备操控核心（纯 JVM · java-library · 依赖 core:domain/model + serialization/coroutines/Koin）：统一 `DeviceBackend` 端口、`DeviceBackendRouter`（Android/Windows/Linux 无头分流）、Windows 桌面操控后端与 `device_*` 工具集
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   └── src/
│   │       ├── main/java/com/mine/mio/core/device/
│   │       │   ├── DeviceBackend.kt · 设备能力快照 `DeviceCapabilities`、通用结果模型与跨平台 `DeviceBackend` 接口。
│   │       │   ├── HeadlessDeviceBackend.kt · 无头平台后端（Linux 无头服务端默认落点，`headless=true`，无图形桌面环境）。
│   │       │   ├── DeviceBackendRouter.kt · 按 `HostPlatform` 分流 Android / Windows / Linux 无头设备后端的唯一入口。
│   │       │   ├── windows/WindowsPowerShellBridge.kt · UTF-16LE `-EncodedCommand` + UTF-8 Base64 环境变量传参的安全 PowerShell 执行桥，含 CLIXML 错误清洗与超时杀树。
│   │       │   ├── windows/WindowsDeviceScripts.kt · DPI-Aware Win32 与 .NET UIAutomationClient 内联脚本集（截屏/UIA 控件树/键鼠/热键/窗口/剪贴板）。
│   │       │   ├── windows/WindowsDeviceDtos.kt · Windows 后端 JSON DTO、图片等比缩放、旧图滚动清理与 XML/命中格式化助手。
│   │       │   ├── windows/WindowsDeviceBackend.kt · Windows 桌面操控实现（截屏落盘、UIA 控件读写、右键/双击、滚轮、快捷键、窗口与应用管理、剪贴板）。
│   │       │   ├── tool/DeviceTools.kt · `deviceTools(backend)` 统一聚合口（无头平台返空表，其余按能力条件挂载工具）与参数解析小件。
│   │       │   ├── tool/DeviceReadTools.kt · 感知工具族：`device_screenshot` / `device_dump_ui` / `device_find_element` / `device_get_current_app` / `device_read_notifications` / `device_read_toast`。
│   │       │   ├── tool/DeviceActionTools.kt · 动作与等待工具族：`device_tap` / `device_long_press` / `device_swipe` / `device_system_action` / `device_click_element` / `device_input_text` / `device_scroll_to_element` / `device_wait_for`。
│   │       │   └── tool/DeviceSystemTools.kt · 应用与系统工具族：`device_list_apps` / `device_get_app_info` / `device_launch_app` / `device_open_url` / `device_clipboard_get` / `device_clipboard_set` / `device_adb_shell`。
│   │       └── test/java/com/mine/mio/core/device/
│   │           └── DeviceBackendRouterAndToolsTest.kt · 三平台分流、4K 截屏缩放/UIA/右键/热键与真 Windows 只读冒烟单测。
│   ├── mobile/                     · Android 设备操控适配壳（Android library · 依赖 core:device/domain/model + Shizuku）：承接无障碍、MediaProjection 视觉截屏与 Shizuku ADB 三通道
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── consumer-rules.pro      · Shizuku UserService keep 规则（防止 R8 混淆断链）。
│   │   ├── src/main/aidl/com/mine/mio/core/mobile/IMobileShellService.aidl · Shizuku UserService AIDL 接口。
│   │   ├── AndroidManifest.xml     · 无障碍服务、MediaProjection 前台服务与 ShizukuProvider 清单声明。
│   │   └── src/
│   │       ├── main/res/xml/mobile_accessibility_service.xml · 无障碍服务能力与事件节流配置。
│   │       ├── main/res/values/strings.xml · 系统无障碍设置展示文案。
│   │       ├── main/java/com/mine/mio/core/mobile/
│   │       │   ├── AndroidDeviceBackend.kt · `DeviceBackend` 的 Android 实现，承接无障碍多窗口、MediaProjection 截屏与 Shizuku ADB 手势/shell 通道。
│   │       │   ├── MobileAccessibilityService.kt · 系统无障碍服务薄壳，全量转发至 `MobileBridge`。
│   │       │   ├── MobileCapture.kt · MediaProjection 视觉截屏单例（随旋转现查屏幕真实尺寸、行跨度裁剪与状态流）。
│   │       │   ├── MobileCaptureService.kt · MediaProjection 前台服务（遵守 API 34+ startForeground 顺序）。
│   │       │   ├── MobileAdb.kt · Shizuku ADB 通道单例与三态流管理。
│   │       │   ├── MobileShellService.kt · Shizuku UserService 命令执行体（超时强杀与输出上限）。
│   │       │   ├── MobileBridge.kt · 无障碍通道核心桥（多窗口根、通知/Toast 缓冲、手势与剪贴板）。
│   │       │   ├── MobileNodeFinder.kt · 多窗口节点查找、相似文本候选、点击上溯与输入焦点定位。
│   │       │   ├── MobileUiTree.kt · 瘦身 XML 序列化与深度/文本/预算裁剪。
│   │       │   ├── MobileStatusRepositoryImpl.kt · Android 设备通道状态仓库实现。
│   │       │   ├── tool/MobileTools.kt · `mobileTools` 入口：经 `DeviceBackendRouter` 装配 `AndroidDeviceBackend` 并返回统一 `deviceTools`。
│   │       │   └── di/MobileModule.kt · Android 设备操控通道 Koin 装配模块。
│   │       └── test/java/com/mine/mio/core/mobile/
│   │           └── MobileUiTreeTest.kt · UI 树瘦身序列化与裁剪单测。
│   ├── skill/                     · 技能引擎（#72 M6 D8；Kotlin JVM · java-library · 依赖 core:domain api + core:model + serialization/coroutines；技能 = 全局文件资产 filesDir/skills/<name>/SKILL.md〔Agent Skills 开放标准宽容子集〕，文件系统即真相无 Room；设计定稿 = design/功能/工具补全/方案.md D8 增补版——全局目录 + 宿主直读 + workenv skills/ 第三根 + proot /skills bind 原地执行）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（core:domain api + core:model + serialization + coroutines；jupiter 三件套 + coroutines-test）
│   │   └── src/
│   │       ├── main/java/com/mine/mio/core/skill/
│   │       │   ├── SkillFrontmatter.kt · frontmatter 解析与模板（SnakeYAML SafeConstructor + 非严格中文冒号宽容回退；支持 YAML 多行 `|`/`>`/续行/引号与 `allowed-tools` 四形态及 `toolNameOf` 基础名抽取；缺必填 = 整条丢弃 null；description 1024 截断）
│   │       │   ├── ProjectSkills.kt · 发现项目 Skill、解析 YAML 目录字段并经 `WorkspaceTrustStore` 拦截未信任或哈希变更的工作区 `SKILL.md`
│   │       │   ├── FileWorkspaceTrustStore.kt · 基于 SHA-256 哈希与原子 JSON 落盘的工作区资产信任存储实现
│   │       │   ├── BundledSkillScanner.kt · 扫描与安全读取只读随包技能目录（如已启用插件的 skills/）。
│   │       │   ├── SkillRepositoryImpl.kt · 全局技能编目与文件操作，目录与单文件统一呈现为技能根，集中校验资源归属。
│   │       │   └── tool/SkillTools.kt · skill_list（编目：只列 SKILL.md 在场的可加载技能）+ skill(name)（SKILL.md 全文回传；加载时按 `allowed-tools` 在可见性与 `ToolOfferPolicy` 约束下自动揭示匹配工具进 `ToolRevealRegistry`，不绕过审批闸）+ skillTools 聚合口；组 = SKILL_TOOL_ID
│   │       └── test/java/com/mine/mio/core/skill/
│   │           ├── SkillFrontmatterTest.kt · 解析契约 11 例（标准/缺必填/无闭合/模板回环/超长截断/多行 `|` 与 `>-`/`allowed-tools` 四形态/中文冒号回退）
│   │           ├── SkillRepositoryImplTest.kt · 仓库契约 11 例（创建只建目录+SKILL.md 自建全链/模板含 frontmatter/读 SKILL.md/技能缺席 null/撞名拒/非法名拒/../越界全拒〔入口一道守卫〕/删条目拒删根+整删/平铺形态/坏 frontmatter 降级描述仍列出/digest 稳定且敏感；@TempDir 真盘）
│   │           ├── ProjectSkillsTest.kt · 验证标准布局、YAML 和目录作用域
│   │           ├── WorkspaceTrustGateTest.kt · 工作区 `SKILL.md` 零信任拦截、授权放行、篡改自动降级待审与显式拒绝单测
│   │           ├── BundledSkillTest.kt · 验证随包技能编目、按裸名与 plugin: 前缀加载及停用下架。
│   │           └── tool/SkillToolsTest.kt · 工具契约 4 例（空目录可读/编目+全文回传含 workenv 指路/缺技能 ❌/缺参 ❌ + 组断言）
│   ├── contentui/ · 自有文档编译、交付、原生内容与选择，宿主保留会话和滚动。
│   │   ├── build.gradle.kts · 既有渲染引擎、UI 依赖与 JVM/Robolectric 测试构建。
│   │   └── src/
│   │       ├── main/
│   │       │   ├── java/com/mine/mio/core/contentui/
│   │       │   │   ├── SharedPreparation.kt · 公共内容 CPU 并发预算与不可变产物同键在飞合并。
│   │       │   │   ├── LoadedCodeCompiler.kt · 带格式器身份的定制代码准备、当前稿保留与成品复用。
│   │       │   │   ├── PreparedCodeOwners.kt · 按文档和格式器保存唯一当前代码稿，同源结束提升。
│   │       │   │   ├── ContentState.kt · 内容输入、请求版本、实际提交、失败与准备接口。
│   │       │   │   ├── ContentSession.kt · 原子请求/提交状态、串行后台准备和合并唤醒，通知不持外部锁。
│   │       │   │   ├── RichContent.kt · 提交稿宿主与实际摆放版本回执。
│   │       │   │   ├── CodeContent.kt · JSON 格式化、完整代码来源和渲染入口。
│   │       │   │   ├── PreparedCodeStore.kt · 有界代码准备缓存与 JSON 准备器，重挂复用已准备内容。
│   │       │   │   ├── component/
│   │       │   │   │   ├── ContentReveal.kt · 通用展开收起的自然尺寸测量与动画几何。
│   │       │   │   │   └── ExpansionReadiness.kt · 首次展开内容的独立就绪登记和释放。
│   │       │   │   ├── diagnostics/
│   │       │   │   │   ├── BodyBuildProbe.kt · 正文构建和大文本测量的受控取证。
│   │       │   │   │   └── RichPerfProbe.kt · 内容准备成本与事件的受控取证。
│   │       │   │   ├── selection/
│   │       │   │   │   └── InlineContentSelection.kt · 文本位置登记、起选字词命中与选择上下文。
│   │       │   │   ├── delivery/
│   │       │   │   │   └── ContentDelivery.kt · 显示面自然边界显现游标、帧预算与尺寸交付。
│   │       │   │   ├── document/
│   │       │   │   │   ├── ChatDocument.kt · 不可变 Markdown 文档、块与行内节点模型。
│   │       │   │   │   ├── ActiveTailPreparation.kt · 普通段、未闭围栏、表格行和平面列表的活动追加状态。
│   │       │   │   │   ├── HtmlTailPreparation.kt · 显式闭合 HTML 子块冻结与活动尾来源映射。
│   │       │   │   │   ├── SelectionMapPreparation.kt · 稳定块选择映射检查点。
│   │       │   │   │   ├── SemanticBlockContent.kt · 剥离坐标和派生身份的渲染语义比较。
│   │       │   │   │   ├── ChatDocumentCompiler.kt · 文档级 AST 增量编译、全局失效回算与规范终稿。
│   │       │   │   │   ├── DocumentIdentity.kt · 内容键、配置、源版本与 UTF-16 区间。
│   │       │   │   │   ├── DocumentSelectionText.kt · 文档显示与完整选择复制文本投影。
│   │       │   │   │   ├── MarkdownAstBlocks.kt · AST 根块、容器、表格与代码块构建。
│   │       │   │   │   ├── MarkdownAstInline.kt · AST 行内节点、链接、样式与公式构建。
│   │       │   │   │   ├── MarkdownBlockSpans.kt · 块的实际来源区间与递归平移。
│   │       │   │   │   ├── MarkdownIncrementalPrefix.kt · 安全前缀、活动尾部及跨块失效检测。
│   │       │   │   │   ├── MarkdownPreprocess.kt · 围栏和公式预处理及来源映射。
│   │       │   │   │   ├── MarkdownSourceMap.kt · 分段区间映射与虚拟/删去文本关系。
│   │       │   │   │   ├── MarkdownSyntax.kt · 唯一解析器、GFM 配置、半标签与块公式识别。
│   │       │   │   │   └── html/
│   │       │   │   │       ├── HtmlContextAdapter.kt · 完整 HTML 上下文到统一内容节点的适配。
│   │       │   │   │       ├── HtmlDetails.kt · details/summary 标题、正文与默认展开状态提取。
│   │       │   │   │       ├── HtmlSourceDocument.kt · HTML 作用域文本来源模型。
│   │       │   │   │       ├── HtmlSourceMap.kt · HTML 生成与节点来源映射。
│   │       │   │   │       ├── HtmlSourceText.kt · 实体、空白与公式的可见文本定位。
│   │       │   │   │       └── HtmlStyleMapper.kt · HTML 样式到不可变文档样式的转换。
│   │       │   │   ├── render/
│   │       │   │   │   ├── BodyPaging.kt · 语义块字符预算、前缀和与内容分页纯函数。
│   │       │   │   │   ├── CodeHighlightText.kt · 4000 字内代码预览首帧同步词法着色，超长预览异步准备并保留已有可读高亮。
│   │       │   │   │   ├── CodeViewer.kt · 后台行索引、完整着色、32 行组惰性阅读与超长单行分段折行。
│   │       │   │   │   ├── ContentComponents.kt · 资源组件插槽、阅读事件和受控展开的宿主接口。
│   │       │   │   │   ├── ContentLocals.kt · 字体、流式预览及长按所有权的公共上下文。
│   │       │   │   │   ├── ContentSurface.kt · 内容内部表面的显隐与材质适配。
│   │       │   │   │   ├── FinalMarkdownCodec.kt · 终稿内容产物二进制编解码。
│   │       │   │   │   ├── FinalMarkdownDiskStore.kt · 有界终稿磁盘存储与容量统计。
│   │       │   │   │   ├── HighlightCache.kt · 稳定高亮产物、字节预算和相同冷任务合并。
│   │       │   │   │   ├── HtmlDisplaySanitizer.kt · HTML 显示清洗与内容保留规则。
│   │       │   │   │   ├── HtmlStyle.kt · HTML 样式子集解析、颜色可读性及 Compose 样式转换。
│   │       │   │   │   ├── HtmlStyleExtractor.kt · HTML 样式与可显示标记提取。
│   │       │   │   │   ├── HtmlWhitespace.kt · HTML 块与文本空白归一。
│   │       │   │   │   ├── MarkdownBlocks.kt · 段落、标题、列表、引用和容器原生绘制。
│   │       │   │   │   ├── MarkdownCodeBlock.kt · 生成与完成统一 50 行预览、长按独占复制全文、HTML/Mermaid 右上角悬浮放大钮及完整查看入口。
│   │       │   │   │   ├── MarkdownCodeSource.kt · 完整代码来源、追加计行与固定预览复用。
│   │       │   │   │   ├── MarkdownBlockPreparation.kt · 按节点身份及语义修订复用块模型、来源和段落准备槽。
│   │       │   │   │   ├── MarkdownDocumentOwners.kt · 有界文档 owner，保留增量编译和当前稿跨重挂。
│   │       │   │   │   ├── ContentCacheScope.kt · 活动稿与稳定内容缓存资格及复制分隔通道。
│   │       │   │   │   ├── ContentViewport.kt · 宿主可见区域与表格行范围计算。
│   │       │   │   │   ├── InlineSignatureIndex.kt · 后台行内签名、稳定资格与当前段落槽索引。
│   │       │   │   │   ├── ParagraphPreparation.kt · 段落语义环境、只保留当前稿的准备槽与行内占位。
│   │       │   │   │   ├── CodeLineIndex.kt · 完整代码行偏移、行组窗口及后台共享索引仓。
│   │       │   │   │   ├── TablePreparation.kt · 单元格 TextLayoutResult、列宽/列偏移、行高与嵌套表模型缓存。
│   │       │   │   │   ├── StableText.kt · 轻重分流文本节点（短文直出单 Text，超长文分段冻结与层复用）。
│   │       │   │   │   ├── StableTextLayout.kt · 按真实折行冻结样式文本、增量双向扫描、零分配前缀校验与定稿回收缓存。
│   │       │   │   │   ├── MarkdownContent.kt · 后台冷准备、文档 owner 订阅与同源终稿提升。
│   │       │   │   │   ├── MarkdownDetails.kt · details 原生折叠控件、子块稳定键与流式期暂停高度弹簧、宿主展开事件。
│   │       │   │   │   ├── MarkdownFenceProtect.kt · 代码围栏保护与 HTML 混排边界。
│   │       │   │   │   ├── MarkdownHtmlContainer.kt · 原生 HTML 容器布局。
│   │       │   │   │   ├── MarkdownInline.kt · 段落与独立行内图片的绘制分派。
│   │       │   │   │   ├── MarkdownMath.kt · 行内公式测量与文字降级。
│   │       │   │   │   ├── MarkdownParagraphText.kt · 语义环境、owner 当前段落复用、无公式短富段落首帧同步构建与后台样式准备。
│   │       │   │   │   ├── MarkdownParseCache.kt · 稳定块产物、语义复用及数量/字节双预算成品仓。
│   │       │   │   │   ├── MarkdownSvgBlock.kt · 内嵌 SVG 块原生渲染（全局 Coil SvgDecoder + 纯测量期 layout，零子组合）。
│   │       │   │   │   ├── MarkdownTable.kt · 阅读态单节点 Canvas 2D 裁剪直绘（0 滚动重组）与选字态轻 Text 布局。
│   │       │   │   │   ├── MathBlock.kt · 块公式布局容器。
│   │       │   │   │   ├── MathText.kt · 既有公式引擎的内容绘制入口。
│   │       │   │   │   ├── PlainContentText.kt · 共用稳定文本布局和字体择槽，活动尾不写成品仓。
│   │       │   │   │   ├── RichInlineCache.kt · 稳定行内样式产物与共享加权仓。
│   │       │   │   │   ├── RichNodeIndex.kt · 文档和行内内容签名与分段模型。
│   │       │   │   │   └── MarkdownImageBlock.kt · 通用图片加载（AsyncImage 叠层状态，零子组合）、尺寸与失败反馈。
│   │       │   │   └── ContentGeometry.kt · 同内容待准备期间的小型恢复尺寸，实际交付后退出。
│   │       │   └── res/values/strings.xml · 通用代码控件与内容加载状态文案。
│   │       └── test/java/com/mine/mio/core/contentui/
│   │           ├── ContentSessionConcurrencyTest.kt · 提交通知与关闭并发、迟到唤醒不覆盖最新来源。
│   │           ├── SharedPreparationTest.kt · 并发合并与单读者取消不取消共享结果。
│   │           ├── ContentSessionTest.kt · 保稿、防饿死、输入失效、终态、取消及失败测试。
│   │           ├── CodeContentTest.kt · 格式化守恒、普通文本、长全文和大结果预算测试。
│   │           ├── PreparedCodeStoreTest.kt · PreparedCodeStore 回归测试。
│   │           ├── delivery/
│   │           │   └── LiveTextDeliveryTest.kt · LiveTextDelivery 回归测试。
│   │           ├── document/
│   │           │   ├── ActiveTailPreparationTest.kt · 碎包逐段对拍、来源映射及五类活动结构工作量。
│   │           │   ├── ChatDocumentIncrementalTest.kt · ChatDocumentIncremental 回归测试。
│   │           │   ├── HtmlSourceMappingTest.kt · HtmlSourceMapping 回归测试。
│   │           │   ├── MarkdownParserUpgradeTest.kt · 解析器 EOF、逐字追加、中文边界、引用表格与 HTML 来源断言。
│   │           │   └── MarkdownTableAndSvgTest.kt · GFM 表格分隔行列数修复、代码围栏隔离与内嵌 SVG 清洗/编解码回归。
│   │           └── render/
│   │               ├── PreparedBlockReuseTest.kt · 百次追加产物身份、段落 owner 槽和可见行范围。
│   │               ├── HighlightReuseTest.kt · 中间稿不逐出成品、长来源保色与配色失效。
│   │               ├── StableTextLayoutTest.kt · 真实折行、双向文字、CRLF、链接和样式失效。
│   │               ├── CanvasTableRenderingTest.kt · 表格单节点 Canvas 直绘、横向列裁剪、零滚动重组与行内公式叠加回归。
│   │               ├── StableTextRenderingTest.kt · 稳定段排版/绘制计数及 500 行表格增量测量。
│   │               ├── RenderWeightReductionTest.kt · 短文快路径、长文回收缓存、超长单行代码护栏与 SVG 无子组合回归。
│   │               ├── BodyPagingTest.kt · BodyPaging 回归测试。
│   │               ├── HtmlStyleTest.kt · HtmlStyle 回归测试。
│   │               ├── MarkdownContentSessionTest.kt · MarkdownContentSession 回归测试。
│   │               ├── MarkdownFenceProtectTest.kt · MarkdownFenceProtect 回归测试。
│   │               ├── MarkdownMathPipelineTest.kt · MarkdownMathPipeline 回归测试。
│   │               ├── MarkdownMathTest.kt · MarkdownMath 回归测试。
│   │               ├── MarkdownParserCacheUpgradeTest.kt · 解析语义升级后旧载荷拒收与缓存文件键隔离。
│   │               ├── MarkdownSyntaxTestSupport.kt · 内容语法测试辅助。
│   │               ├── StableMarkdownKeyUniquenessTest.kt · `MarkdownArtifact` 重复 `blockId` 唯一 `stableKey` 消歧单测。
│   │               └── ParagraphImageSplitTest.kt · ParagraphImageSplit 回归测试。
│   ├── renderengine/               · 渲染引擎（Android library · markdown 侧 vendored JetBrains/markdown，原包名 org.intellij.markdown = 可对上游 rebase，改动带 [Mio patch] 标记，清单见 NOTICE.md；公式侧 latex-renderer 直接依赖不 vendor，com.hrm.* 唯一接触点 = latex/ 适配层）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── AndroidManifest.xml     · 模块清单（空壳）
│   │   ├── LICENSE                 · Apache 2.0 全文（上游原件拷贝）
│   │   ├── NOTICE.md               · vendor 溯源档案：来源/范围/改动清单（Apache 2.0 §4 声明，改动处行内 [Mio patch] 标记）/rebase 上游流程/公式引擎落地记录（坐标·适配层·五项验证全绿·旧 jlatexmath 引擎铲除记录）
│   │   ├── CLAUDE.md               · 模块铁律（子目录记忆文件，进入本目录自动加载：原包名=vendored 可 rebase/com.mine.mio.core.renderengine=自研/改动带 [Mio patch] 标记/CommonDefs 重做合并/com.hrm.* 只准 latex 适配层/latex-renderer 单坐标伞包禁用/vendored 不受行数规范/回归门/rebase 流程）
│   │   └── src/main/java/
│   │       ├── com/mine/mio/core/renderengine/latex/LatexEnvironment.kt · 阅读窗口共享公开导出器、测量器和跨会话稳定字体就绪代次。
│   │       ├── com/mine/mio/core/renderengine/latex/LatexEngine.kt · 公式适配层（自研）：latexConfig + LatexFormula 块级原语（LRU BlockLatexBitmapCache 256项/8MB，块级与行内公式共用位图缓存命中同步直绘；未命中占位异步回填）+ 测量通道 LocalLatexMeasurer/LatexInlineMeasurer；feature 层禁止 import com.hrm.*；内核 internal（见 NOTICE.md）
│   │       └── org/intellij/markdown/ · 内置 Markdown 上游源码，原包名保留；固定基线、文件范围与本地适配见 NOTICE.md，不逐一列举。
│   ├── mediaview/                  · 聊天和图库共享的媒体预览、图片导出与实况照片解析。
│   │   ├── build.gradle.kts        · Compose、Coil、媒体仓库端口与解析单测依赖。
│   │   └── src/
│   │       ├── main/
│   │       │   ├── java/com/mine/mio/core/mediaview/
│   │       │   │   ├── MediaImagePreviewDialog.kt · 图库和聊天共用的全屏预览内容、底部操作与独立弹窗。
│   │       │   │   ├── MediaImageState.kt · 统一的本机与云端图片解析及隔离加载器。
│   │       │   │   ├── MediaVideoPreview.kt · 视频缩略图与基于 Media3 ExoPlayer + PlayerSurface 的 Compose 视频预览弹窗。
│   │       │   │   ├── MediaImageThumbnail.kt · 共享缩略图、图片比例和预览首帧。
│   │       │   │   ├── MediaPreviewPanel.kt · 预览底栏的文件名转场、背景和可滚动的两列详情。
│   │       │   │   ├── MediaPreviewActions.kt · 公网 URL 行（有效地址走 ScrollableSingleLineText 单行横滑 + 复制；缺失/过期支持生成/刷新与进度文案）及详情、下载、导出按钮。
│   │       │   │   ├── MediaFileButton.kt · 系统文件选择器和原图及 Base64 流式写入。
│   │       │   │   ├── MotionPhotoReader.kt · 解析 JPEG XMP，识别通用目录、旧偏移及 OPPO 视频范围。
│   │       │   │   └── ZoomablePreviewImage.kt · 全屏等比预览、拖动和缩放。
│   │       │   └── res/values/strings.xml · 共享图片预览文案。
│   │       └── test/java/com/mine/mio/core/mediaview/
│   │           └── MotionPhotoReaderTest.kt · 通用实况、OPPO 尾部、关闭与截断等解析回归。
│   ├── websandbox/                 · 公共受控 WebView 沙箱底座（供聊天富内容、插件独立页与 MCP Apps 复用，独立 `MioSandbox` Profile 与 `MioBrowser` Cookie 物理隔离）。
│   │   ├── build.gradle.kts        · Compose、androidx.webkit、serialization 与 JUnit5 单测依赖。
│   │   └── src/
│   │       ├── main/java/com/mine/mio/core/websandbox/
│   │       │   ├── SandboxWebViewFactory.kt · 安全 WebView 工厂（`MioSandbox` Profile、MATCH_PARENT、file/content 四关、禁下载）与安全释放。
│   │       │   ├── SandboxViewportContract.kt · 视口防塌契约（`assertNotWrapContentHeight` / `ensureViewportMeta` / `injectIntoHead` / `pinBodyHeightAtSource` / `calibrateVhChannel`）。
│   │       │   ├── SandboxWebViewClient.kt · 虚拟域与外网策略门控（`Offline` / `AllowHttpsHosts`）、外链外抛、MIME/CORS 辅助与崩溃回调。
│   │       │   ├── SandboxThemeCss.kt · Material3 ColorScheme → `--mio-*` CSS 变量表与热更新脚本。
│   │       │   ├── SandboxBridgeProtocol.kt · 纯 JVM reqId 双向 JSON 桥编解码协议。
│   │       │   ├── SandboxBridgeDispatcher.kt · 纯 JVM 命令注册表与白名单分发器。
│   │       │   ├── SandboxBridgeMount.kt · `SandboxMessageMount`（原始 WebMessageListener，供 MCP Apps 等自定义协议）与 `SandboxBridgeMount`（命令分发桥挂载器）。
│   │       │   └── SandboxWebViewContainer.kt · Compose 通用沙箱 WebView 容器壳（生命周期释放、主题同步、渲染进程崩溃兜底重载）。
│   │       └── test/java/com/mine/mio/core/websandbox/
│   │           ├── SandboxBridgeTest.kt · 通用桥协议与分发器 10 例单测。
│   │           └── SandboxContractTest.kt · Profile 隔离、外网策略、视口契约与主题 CSS 变量 4 例单测。
│   ├── editor/                     · **高级文本编辑器（2026-11-14 立项，面向工作区大文本）**：公共件，认识「文本」不认识任何业务实体；渲染模型 = **分块虚拟化**（LazyColumn 里每块独立 BasicTextField，屏幕外不组合 ⇒ 排版成本恒等于可见区，与文件大小/格式无关——这是大文件可编辑的数学基础，BasicTextField 自身不做布局虚拟化）；文本模型 = 间隙缓冲 + 行偏移 IntArray（增量维护，刻意不用 String/List&lt;String&gt;/全文快照撤销）；容量 = 动态上限 `min(堆×0.35÷2.2, 64MB)` 下限 8MB + 三档降级（可编辑→只读→外部打开）；回归门 = :core:editor:testDebugUnitTest
│   │   ├── build.gradle.kts        · [构建配置·不展开]（android-library + compose，api 暴露 core:model + core:highlight）
│   │   ├── AndroidManifest.xml     · 模块清单（Android library）
│   │   └── src/
│   │       ├── main/java/com/mine/mio/core/editor/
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
│   │       └── test/java/com/mine/mio/core/editor/ · 回归门 68 例：TextBufferTest（7，含 500 步随机对拍）/ LineIndexTest（8，含 400 步随机对拍与全量重建逐项对拍）/ EditorDocumentTest（17，含 200 步随机对拍 + 块回灌不吞输入三例）/ FileKindResolverTest（7）/ EditorLimitsTest（8，含同文件跨堆降档）/ VisibleBlockHighlighterTest（7，含「区间不跨换行」不变量）/ AdvancedEditorBlankTapTest（3，Robolectric 空白区点击落焦文末、空文档聚焦与只读态不抢焦）
├── highlight/                  · 代码语法高亮（**自研轻量词法扫描器**，纯 Kotlin JVM 零依赖；全模块回归常规行数门约束；配色/渲染禁止回填本模块（归 designsystem/feature:chat/core:editor）；15 门常用语言，加语言=加文件+注册一行；溯源登记 → NOTICE.md ②；回归门 = :core:highlight:test）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（纯 JVM 模板照 core:domain：kotlin.jvm + java-library，JVM 17，JUnit5）
│   │   ├── NOTICE.md               · 模块档案：现行架构速览（公开 API / 规则模型 / 无状态引擎 / 15 语言注册表）+ 外来源码溯源登记 + 行为基线 + 测试基线 + 消费方表
│   │   ├── CLAUDE.md               · 模块铁律（子目录记忆文件：包名 com.mine.mio.core.highlight / 纯 Kotlin JVM / 引擎不变式 / 加语言=加文件+注册一行 / 配色与渲染归模块外 / 常规行数门 / 回归门）
│   │   └── src/
│   │       ├── main/java/com/mine/mio/core/highlight/ · 自研引擎树（20 .kt：HighlightToken + CodeHighlighter + core/{Syntax,HighlightEngine} + languages/{Languages,BashLanguage,CppLanguage,CssLanguage,GoLanguage,JavaLanguage,JavaScriptLanguage,JsonLanguage,KotlinLanguage,MarkdownLanguage,PythonLanguage,RustLanguage,SqlLanguage,TypeScriptLanguage,XmlLanguage,YamlLanguage}；Xml 内 `<script>` 交 javascript、`<style>` 交 css）
│   │       └── test/java/com/mine/mio/core/highlight/ · 回归门 25 例（JUnit5）：Samples.kt（15 语言语料）+ LanguageGoldenTest.kt（6 例原 5 语言结构锁）+ ExtendedLanguageGoldenTest.kt（6 例新 10 语言与 HTML `<style>` 回归）+ CodeHighlighterTest.kt（13 例边界/别名/全 15 语言前缀截断/并发守卫）
│   ├── a2ui/                     · **A2UI 愈合器（2026-11-12 迁入，方案档案 D3——自研独立可删位）**：纯 Kotlin JVM 零 Android 依赖（依赖 core:model 取协议常量 + kotlinx-serialization-json）；⚠ 替代关系写死：谷歌日后发布 Kotlin Agent SDK 时本模块整体删除换同接口 adapter——对外只暴露两个纯函数件（流分裂器 + 信封读取器）；回归门 = :core:a2ui:test 23 例
│   │   ├── src/main/java/com/mine/mio/core/a2ui/A2uiEnvelopeCursor.kt · 标准信封的追加扫描游标，编辑重置和规范愈合回退。
│   │   ├── src/main/java/com/mine/mio/core/a2ui/ · A2uiStreamSplitter.kt（模型文本流逐 chunk 喂入 → Prose/BlockOpened/BlockAppended/BlockClosed 四类事件：哨兵标签跨 chunk 劈半续扫〔真前缀尾巴扣住不放行〕+ 紧邻 markdown 栅栏双侧剥除 + 块内只认闭标签）+ A2uiEnvelopeReader.kt（块体 → 已闭合信封与整块解析完成状态：半截元素丢弃已闭合照收〔信封级渐进派生源〕+ 愈合〔尾逗号/字符串裸换行·Tab 按内容收下/弯引号拉直两段取优〕+ 元素级隔离烂元素截停 + blockBodyOf 剥标签；移植自官方 TS Agent SDK json-reader 语义）
│   │   ├── src/test/kotlin/com/mine/mio/core/a2ui/A2uiEnvelopeCursorTest.kt · 碎包、嵌套、引号、编辑和累计扫描量对拍。
│   │   └── src/test/java/com/mine/mio/core/a2ui/ · A2uiStreamSplitterTest 9 例（劈半不丢不裂/前缀扣住/栅栏剥除含跨 chunk/多块/假标签不误伤/收口语义）+ A2uiEnvelopeReaderTest 14 例（渐进闭合数递增/半截丢弃/愈合规则/嵌套保真/unicode/blockBodyOf）——TS 测试套件为移植验收底稿
│   ├── repository/                 · 实现层（纯 JVM · java-library · 依赖 domain/model/database/datastore/network/session，零 Android 与 org.json）
│   │   ├── build.gradle.kts        · [构建配置·不展开]（kotlin.jvm + java-library + JUnit5）
│   │   ├── src/main/java/com/mine/mio/core/repository/
│   │       ├── util/PlatformStorageSupport.kt · 纯 JVM 原子文件读写 `AtomicFileIo`、`SynchronizedLruCache`、`MediaContentReader`/`ImageBoundsDecoder` 端口与 MIME 映射。
│   │       ├── util/ImageHeaderProbe.kt · 纯 Kotlin 图像头（PNG/GIF/BMP/WebP/JPEG）与 JPEG Exif IFD0 Orientation 方向探测器。
│   │       ├── Mappers.kt          · 提供商、助手、会话、消息和 MCP 服务的实体与领域模型映射。聊天消息接收独立于正文分片的回执轮次标记。
│   │       ├── MappersModel.kt     · Model↔ModelEntity 映射（Mappers.kt 守 300 行硬门，Model 段独立成本文件；含 contextTokens + 采样双件 temperature/topP 双向直通〔#70 D11〕 + wire_id 空串防御回退主键 + modalities 逗号列表解析）
│   │       ├── MappersCodec.kt     · 库列 JSON 编解码 codec（自 Mappers.kt 拆出守 300 硬门）：toJsonArrayString/fromJsonArrayString（列表列）+ **parseArgsColumn（mcp_server.args 宽容读：JSON 数组优先、旧逗号格式回退切分，2026-11-03——与 modalities 不同源：那是枚举 name 恒无逗号，参数是自由文本）**+ **toColumnString/configFromColumn（session.config 会话快照列：整包编码、坏 JSON 回退 null + 哨兵 W，行不丢）**；消费方 = Mappers.kt 与 TavernMappers.kt 同包 internal 互见
│   │       ├── TavernMappers.kt    · ST 组装管线实体↔领域模型映射（Preset/WorldBook/Regex；值对象 JSON 列 + 枚举↔整数·名称 + modelParams @Serializable 编解码；WorldBookEntry 全字段直通含 caseSensitive/matchWholeWords）
│   │       ├── SessionPermissionStoreImpl.kt · 会话权限配置持久化适配器
│   │       ├── SelectionStoreImpl.kt · 选中态实现（委托 SelectionDataStore：DataStore 权威源 + SP 启动镜像两口直透；setAssistantAndSession 直透）
│   │       ├── SettingsRepositoryImpl.kt · 个性化设置委托，包含自定义主题创建、编辑和删除事务。
│   │       ├── ProviderRepositoryImpl.kt · 提供商 Room 实现（**providers 流只出 `kind=MODEL`**——语音渠道由语音仓直接走 DAO，永不进这条流；upsert 保留库内 kind 与 sort_order，种类是身份不可改；delete 在事务内删提供商〔模型随 FK 级联〕+ 调 AssistantDao.clearOrphanModelRefs 清助手侧悬空软引用——级联碰不到无 FK 的列）
│   │       ├── ModelRepositoryImpl.kt · 模型 Room 实现（UUID 主键铸造 + (providerId, wireId) 查重；providerName 仅 join 填充展示；delete 在事务内删行 + 调 AssistantDao.clearOrphanModelRefs 清助手侧悬空软引用）
│   │       ├── AssistantRepositoryImpl.kt · 解析全局默认和助手覆盖，事务保存和复制助手配置。
│   │       ├── PresetRepositoryImpl.kt · 预设 Room 实现（头+明细聚合，withTransaction 原子重建明细，保 created_at；**delete 对 BUILTIN_PRESET_IDS 抛可读错误**——内置预设不可删，UI 灰显之外的第二道防线）
│   │       ├── WorldBookRepositoryImpl.kt · 世界书 Room 实现（头+明细聚合，getByIds 保引用序·缺失跳过；ensurePrivateBook 有则取第一本/无则自动建默认名「世界书」；**2026-11-14 delete 守卫：`check(ownerAssistantId == null)`——私有书是助手组成部分（UI 无独立删除入口），删除闸下沉到逻辑层**）
│   │       ├── RegexRepositoryImpl.kt · 按组或预设读取有序条目，并校验组的私有归属。
│   │       ├── RegexGroupRepositoryImpl.kt · 读取组及其脚本数，删除由外键级联。
│   │       ├── AgentConfigRows.kt · 配置行的编码、稀疏写入、基线固定及来源投影。
│   │       ├── ConfigRepositoryImpl.kt · 全局默认配置的事务读写和生效投影。
│   │       ├── AutomationConfigBases.kt · 读取全局、指定助手和指定会话的任务默认配置。
│   │       ├── AutomationRepositoryImpl.kt · Room 任务及绑定写入、停用副本、触发认领和关联运行账。
│   │       ├── AutomationRunMappings.kt · 运行行及关联内核标识的数据映射。
│   │       ├── AutomationTaskEntityMapper.kt · 将任务配置编码为存储行。
│   │       ├── AutomationTaskSettings.kt · 序列化触发、动作、执行位置与结果回传，读取旧触发器数组。
│   │       ├── SessionRepositoryImpl.kt · 事务保存出生基线、覆盖与工作区状态，管理会话子树。
│   │       ├── SessionForkOps.kt · 分叉冻结源会话生效配置，重铸消息和分片身份。
│   │       ├── SessionForker.kt · SessionForkRepository 实现（事务边界 + id 铸造，事务体在 SessionForkOps；**v2 + forkFull = forkAll 整树拷进既有目标**）
│   │       ├── MessagePartType.kt · `message_part.type` 字面量唯一权威（internal object）：THINKING/TOOL/TEXT/IMAGE/DOCUMENT/SUMMARY/DELIVERABLE/**A2UI（2026-11-12 迁入：content = 标签全文 raw）**；⚠ 写侧落库用常量、读侧 toPart 比的也是同批常量，改名不会报错，库里既有行静默落进 `else -> null` 被丢；internal 而非 private 供同模块契约测试读到常量本身
│   │       ├── MessageTimeline.kt · 时间线重组纯函数：flattenTimeline（一趟建 byGroup/firstChildOf 索引；根检测三级回退、代表 isSelected→versionIndex 最小回退、孩子挂代表行 id 取 createdAt 最早、visited 防环）+ buildVersions（每 id→全组有序 id）+ resolveRepresentative（代表解析规则成函数，flattenTimeline 与 insertSummary 门卫共用防各写一份漂移）
│   │       ├── TimelineWindowReader.kt · 在事务中读取选中路径、消息版本、正文和回执交付轮次，向完整时间线与分页窗口返回同一消息投影。
│   │       ├── SessionQueryImpl.kt · 会话检索实现（#72 M3）：消息全文 = message_part LIKE（标题按命中会话去重解析）+ 事件日志 = SessionLogSource 读口 payload 过滤保最近（行截 300 字）；RepositoryModule 装配 FileSessionLogSource 同 session-log 根
│   │       ├── AutomationMessageReceipt.kt · 在宿主消息树中持久化定时任务的幂等回执。
│   │       ├── RoomHistoryMessages.kt · 查询会话内各消息版本的时间、摘要及已有计量。
│   │       ├── TraceMessage.kt · 在消息提交后记录消息 ID 和角色。
│   │       ├── RunTerminalRepositoryImpl.kt · 在主库事务内一起保存最终回复和运行终态。
│   │       ├── MessageRepositoryImpl.kt · 消息树的 Room 仓储，处理输入、回复、版本、摘要与分支清理，按回执消息 ID 在同一事务更新整批交付标记。
│   │       ├── WebSearchSettingsRepositoryImpl.kt · 网页搜索集合与实例的 DataStore 事务
│   │       ├── MessagePartMapping.kt · 读写消息正文分片和回执展示元数据。按消息 ID 汇集正文及交付标记，分别映射到 ChatMessage 的对应字段。
│   │       ├── MessageSummaryOps.kt · 上下文压缩摘要行增删事务体（insert 四道门卫全抛异常、⚠ **先插摘要行→再改挂(谓词排除摘要自身)**〔2026-10-27 真机外键 787 事故定稿：旧「先改挂」序把下游 parent_id 指向不存在的行当场炸；简单对调又自环〕；unfold 改挂回→断言叶子→删行，不复用 delete；MessageRepositoryImpl 两行委托；假 DAO（RepositoryTestSupport）镜像外键校验作回归护栏）
│   │       ├── MessageVersionOps.kt · 同轮新版本追加事务体（2026-11-03 自 MessageRepositoryImpl 拆出守 300 硬门，同 MessageSummaryOps 先例）：regenerate（继承 parent、max+1、清场置选中、stats/last_usage 全列）+ edit（role/modelId 继承原行、id 换新开新分支）；⚠ **version_index 在事务内取 max+1**——事务外计算并发撞号（护栏 = MessageWriteGuardTest）
│   │       ├── TransactionRunner.kt · 事务边界注入缝：suspend fun <R> run(block) 把 RoomDatabase.withTransaction 挡在接口后，生产实现 RoomTransactionRunner（RepositoryModule 装配 RoomTransactionRunner(get())）；本模块单测跑纯 JVM 无 Android/Room，而最需测的恰是事务体，有此缝单测才能驱动真实仓储实现而非另抄等价逻辑
│   │       ├── StorageStatsRepositoryImpl.kt · 会话数据库快照与图库数量、本机占用合流，按助手归因附件空间。
│   │       ├── PrivateImageCleaner.kt · 硬连接私密图片实时清理器：删助手或换头像/背景时即时清理不再被引用的 avatars/backgrounds 旧文件。
│   │       ├── StorageCleanerRepositoryImpl.kt · 手动孤儿残留扫描与清理实现（只清七类失主硬连接与过期暂存，绝不碰工作区/知识库/全局记忆等软引用）。
│   │       ├── UsageLedgerRecorder.kt · 持久账本增量记账器：用户消息/回复/重生成/建会话原子累加，模型维度严格解析并落盘请求用模型 ID（`wireId`）。
│   │       ├── UsageStatsRepositoryImpl.kt · 持久账本用量统计实现：首次幂等存量回填 + 聚合今日/7天/30天/累计、30天序列、按助手/按模型 ID 排行与节点档案，支持 `observe()` 实时刷新。
│   │       ├── ClientActivityRepositoryImpl.kt · 客户端本机冷启动与前台跨日活跃统计实现。
│   │       ├── McpServerRepositoryImpl.kt · MCP 服务器实现（委托 McpServerDao；upsert 保留 sort_order/created_at，servers Flow 映射）
│   │       ├── FlowRepositoryImpl.kt · 流程图实现（#65 M0：委托 FlowDao；payload 整包 JSON 编解码〔ignoreUnknownKeys 容旧〕，坏 JSON 回 null 记 W 绝不静默换默认；save 保 created_at；含 toFlowGraph/toEntity 映射对）
│   │       ├── FlowExecutionRepositoryImpl.kt · 运行快照与事件事务保存、并发合并、启动中断标记。
│   │       ├── generation/VideoProfileKeys.kt · 视频专用 Keystore 密钥和逐记录加密。
│   │       ├── generation/VideoProfiles.kt · 视频私有记录的持久化。
│   │       ├── generation/ComfyImageJobsImpl.kt · 持久图片队列与按操作标识恢复，网络执行与状态文件短锁分离。
│   │       ├── generation/ComfyWorkflowStore.kt
│   │       ├── generation/VideoTasks.kt · 持久任务状态机、轮询、去重、恢复与作品索引。
│   │       ├── generation/VideoWorkFiles.kt · 临时文件、视频轨校验、原子发布与删除。
│   │       ├── generation/AdvancedImageProfiles.kt · 独立保存图片配置与密文，列表只投影元数据。
│   │       ├── generation/ImageProfileKeys.kt · 图片配置专用 Keystore 别名与按记录 ID 认证的加解密。
│   │       ├── ToolDescriptionRepositoryImpl.kt · 工具描述覆盖实现（委托 ToolDescriptionDataStore）
│   │       ├── ToolSettingsRepositoryImpl.kt · 将 Gateway Key、Hanime Cookie 和 MCP 长时任务读写委托给工具配置 DataStore。
│   │       ├── PetSettingsRepositoryImpl.kt · 桌宠设置的 DataStore 仓库实现。
│   │       ├── VoiceProfilesRepositoryImpl.kt · 语音配置落盘到 VOICE provider 与 model。密钥独存，播放方式保存在能力 JSON。
│   │       ├── security/ApiKeyCipher.kt · `ApiKeyCipher` 端口 + 纯 JVM `LocalSecretKeyVault`/`LocalFileAesKeyCipher`（AES-256-GCM、`enc:v1:`、0600 保护）。
│   │       ├── SpeechSoundCacheImpl.kt · cacheDir/tts 朗读缓存实现，流式 PCM 缓存由 PcmWavCache 读写。
│   │       ├── PcmWavCache.kt · 后台逐块写音频，整段成功后发布 WAV，按 PCM 分块读取。
│   │       ├── R2MediaStore.kt · 直连 R2 的对象键、存在性检查及读取签名。
│   │       ├── MediaRepositoryImpl.kt · 存储接入、凭据（AtomicFileIo + kotlinx.serialization）和媒体仓库装配（SyncMirrorPrefs）。
│   │       ├── MediaImageLibrary.kt · 图库、宽高批量读取、原件读写及云端链接维护（MediaContentReader / ImageBoundsDecoder 端口）。
│   │       ├── MediaImageCatalog.kt · 备份目录内的图库记录、命名规则标记、原始宽高、旧引用别名和删除标记（kotlinx.serialization）。
│   │       ├── MediaImageOwnership.kt · 图库登记、新图统一显示名、旧图尺寸回填、导入去重、待发转正、删除与本机占用统计。
│   │       ├── MediaOutboundLinks.kt · 按存储作用域复用有效出站链接并在对象缺失时重建（SynchronizedLruCache）。
│   │       ├── MediaOriginalFiles.kt · 本机原件、ImageHeaderProbe 宽高及 EXIF 方向读取、历史云图索引。
│   │       ├── MediaCloudObjects.kt · R2 云端原件与出站副本的上传、租约签发和体积校验。
│   │       ├── MediaShareLinks.kt · 设备私有分享链接与到期时间（AtomicFileIo + kotlinx.serialization）。
│   │       ├── MediaOutboundSettings.kt · 按已配置的模型和服务商绑定图片 URL 方式（SyncMirrorPrefs）。
│   │       ├── AttachmentRepositoryImpl.kt · 附件仓库实现（孤儿清扫、内容寻址文档落盘与列表，仅收 `filesDir: File`，零 Context）。
│   │       ├── NodeFileRepositoryImpl.kt · 本机/服务端节点文件实现（受控根与登记交付物路径校验 + 本地零拷贝 `openLocalCopy`）。
│   │       └── di/RepositoryModule.kt · 纯 JVM `RepositoryPaths` 与 `repositoryCoreModule(...)`（绑定全部 domain 仓库接口）。
│   │   └── src/test/java/com/mine/mio/core/repository/
│   │       ├── HeadlessDataStackSmokeTest.kt · 阶段 3 端到端冷重启冒烟（纯 Windows JVM 装配全数据栈写入/加密/落盘/重开校验）。
│   │       ├── generation/PrivateVideoProfilesTest.kt · 视频私有密钥、编辑和删除隔离。
│   │       ├── generation/VideoTaskRecoveryTest.kt · 磁盘 Room 重开、并发、方舟和阿里云任务的断点恢复。
│   │       ├── generation/ComfyImageRecoveryTest.kt
│   │       ├── generation/ComfyImageStatusConcurrencyTest.kt · 提交、查询、下载等待中的状态读取及双消费者发布去重回归。
│   │       ├── generation/PrivateImageProfilesTest.kt · 私有地址与密钥隔离、旧记录断开、加密失败与换机补填回归。
│   │       ├── AutomationBindingsRepositoryTest.kt · 验证任务绑定、范围、复制及触发认领的事务行为。
│   │       ├── AutomationRepositoryFixture.kt · 自动化仓库单测共用的内存 DAO 与事务替身。
│   │       ├── AutomationTaskSettingsTest.kt · 验证内置任务往返、旧模板历史范围和旧触发器兼容。
│   │       ├── MessagePartTypeContractTest.kt · type 字面量 = 库中存量字面量契约 1 例（与 ChatRoleContractTest 同族）：7 个常量逐个对字面量；⚠ 最刺眼的是 summary——老 APK 回读同一库时 toPart 没这个分支，摘要 part 消失（行仍在库），用户看到压缩过的历史整段不见
│   │       ├── ModelContextTokensRoundTripTest.kt · contextTokens 往返保真 3 例（0 / 128000 / 同批字段一并往返）：守的是「toEntity·toDomain 两处手写清单漏一列不编译错」——存进去的窗口读回变 0（未手填），表单看着是空的、压缩按默认 262000 静默生效而不报错
│   │       ├── ModelCapabilityConfigRoundTripTest.kt · capability_config 往返 2 例（TTS JSON 原样往返 / 未配置空串）：非 CHAT 能力参数（voice/format/protocol/path）落库不丢
│   │       ├── VoiceProfileDaoFakes.kt · 语音仓库测试用的内存模型及提供商 DAO。
│   │       ├── VoiceProfilesRepositoryImplTest.kt · 语音配置落盘往返测试，覆盖连接隔离、密钥独存、启用态以及无模型的多音色配置。
│   │       ├── PcmWavCacheTest.kt · 验证 WAV 成功发布、分块读取和取消清理。
│   │       ├── McpArgsMappingTest.kt · mcp_server.args 列编解码契约 4 例（2026-11-03）：含逗号参数整存整取 / 落库形态 = JSON 数组（旧逗号拼接停写）/ 旧逗号行宽容读回切分 / 空参与空串往返空表
│   │       ├── MessageLastUsageRoundTripTest.kt · 最后一轮 usage 三列往返保真 2 例（三列真值 / 全空为 null）：上下文环的分子来源，漏列不编译错但环会永远只剩轨道
│   │       ├── ReplyBudgetRoundTripTest.kt · 回复预算元数据的消息追加、重生成、编辑及读取往返测试。
│   │       ├── AssistantCompressPercentsRoundTripTest.kt · 压缩两比例往返保真 4 例（关闭档 0 / 真值 75 与 35 / 取值域上界不被夹掉 / 同批压缩列一并往返〔compressModelId、compressTargetTokens〕）：守的是与上一条同源的**静默丢失**——漏一列不编译错，拨好的触发比例读回变 0（= 关闭自动）或默认 30%，界面看着像「我没开过」；口径 = design/功能/自动压缩/方案.md §3.1
│   │       ├── PromptModeRoundTripTest.kt · assistant.prompt_mode 列往返保真 4 例（SIMPLE 默认 / PRESET 真值 / 库列脏值回退 SIMPLE 不崩 / 同批绑定列防串位）：守映射两侧不漏列不串位——拨好的档位读回变 SIMPLE = 「ST 没生效了」静默丢失；会话侧（config 快照）的守门 = SessionConfigRoundTripTest；口径 = design/功能/提示词模式路由/方案.md
│   │       ├── SessionConfigRoundTripTest.kt · session.config 快照列（v38）往返保真 + 创建定型契约 6 例（null 往返 / **整包 16 键真值往返不丢不串** / 坏 JSON 回退 null 行不丢 / 同批列防串位 + `SessionConfig.of` **全键拷入定型**〔漏键 = 哨兵回退 = 快照制被静默打穿〕+ 定型后助手再改不影响快照）：口径 = design/功能/会话配置快照化/方案.md
│   │       ├── AssistantWorkEnvRoundTripTest.kt · workenvId 往返保真 3 例（未绑定空串 / 真值 UUID / 同批软引用列一并往返〔knowledgeBaseId、presetId、modelId〕）：守的是与前两条同源的**静默丢失**——漏一列不编译错，绑好的工作区读回变 ""（=未绑定），工具报「未绑定」而界面看着像「我没绑过」；唯一权威 = DB 列 assistant.workenv_id（v23→v24）；口径 = design/功能/workenv/方案.md D2
│   │       ├── AssistantImageModelRoundTripTest.kt · imageModelId 往返保真 3 例（2026-10-18 图片生成 M1，形态同 workenvId 版）：未绑定空串 / 真值 id / 同批软引用列一并往返不串位；唯一权威 = DB 列 assistant.image_model_id（v31 清库加列）；静默丢失形态 = 绑好的生图模型读回 ""，工具报「未绑定」而界面看着像绑过
│   │       ├── SummaryFoldTreeTest.kt · 摘要行插进树后选中链形状单测 4 例（行构造器手摆不走 Room；树形态契约见 design/功能/上下文压缩/方案.md §4）：摘要插在折叠段之后、flattenTimeline 不改即穿过（摘要就是链上普通节点）/ tail fork 多孩子整体改挂后取到的仍是压缩前 createdAt 最早者 / 读取窗口从摘要行起算 / 未压缩会话窗口是全量
│   │       ├── SummaryFoldRoundTripTest.kt · 摘要插入→展开往返单测 10 例（驱动真实 MessageRepositoryImpl，经 TransactionRunner 注入缝绕开 Room）：往返后整张表逐字段回原状 / 展开不碰折叠点之后对话（含前置断言：先证「带着孩子删摘要行会级联删下游」防伪绿）/ fork 多孩子往返回样 / 四门卫各一例（非选中版本行/链尾/跨会话/不存在）+ 展开侧两例（非摘要行/不存在）
│   │       ├── SessionForkOpsTest.kt · **分叉/窗口 fork 事务体单测（2026-11-09 派发统一）**：branch 全量拷贝（id 重铸 / parent·版本组·摘要折叠锚成对改写 / 同轮版本拷后仍同组 / 配置行随拷）/ 摘要折叠链形保真（父先子后不靠时间序 + 折叠锚集内改写集外置空）/ 源不存在 false / forkWindow 链序线性化（首条挂 null、逐条挂前一条、每条自成版本组、并发缺行跳过）/ 空窗口零写入
│   │       ├── MessageWriteGuardTest.kt · 消息写入守卫 5 例（2026-11-03，驱动真实 MessageRepositoryImpl + 假 DAO）：appendUser/appendAssistant 跨会话父当场炸且零落库 / 幽灵父当场炸 / 同会话父正常落库 / 连续两次重生成各得新版本号（1、2——事务内 max+1，撞号即红）且组内恒单选
│   │       ├── CreationOwnershipTest.kt · 同一原件的独立作品、恢复、引用保护和删除。
│   │       ├── MediaImageLibraryTest.kt · 图库原件、尺寸方向校正与旧图回填、备份恢复和删除状态测试。
│   │       ├── MediaOutboundLinksTest.kt · 出站链接有效期、并发续签、作用域和对象缺失测试。
│   │       ├── StorageCleanerRepositoryTest.kt · PrivateImageCleaner 实时清理与 StorageCleanerRepositoryImpl 七类孤儿扫描/清理（含软引用保护）单测。
│   │       ├── R2EndpointParseTest.kt · R2 Endpoint 规范化（补 `https://`、兼容 `/<bucket>`）与非法路径/协议/端口拒绝单测。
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
│   │       ├── UsageLedgerPersistenceTest.kt · 持久账本回归：跨提供商同名 `wireId` 归并、删会话/助手/模型不丢账与一次性存量回填幂等验证。
│   │       ├── RunTerminalRepositoryTest.kt · 使用 Room 文件库验证回复与终态一起提交及回滚。
│   │       ├── ReceiptPlacementStorageTest.kt · 使用 Room 文件库验证关库重开后的回执归属、正文检索与统计，以及批量更新的重投与回滚。
│   │       ├── TimelineWindowReaderTest.kt · 覆盖恢复、相邻页载荷范围和分支锚点。
│   │       ├── CapturingLogSink.kt · 测试用 MineLog 采集汇点（非测试类）：供上两条断言「该记的记了、不该记的没记」
│   │       ├── StorageStatsAggTest.kt · 数据详情统计归纳测试，覆盖图库总量与消息引用分开取值及助手附件占用。
│   │       └── GalleryImageStorageTest.kt · 仅云端图片、原件取回、本机文件去重及删除的占用回归。
│   ├── server-api/                 · 跨端服务端协议契约（纯 JVM · java-library，依赖 core:model）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── src/main/java/com/mine/mio/core/server/api/
│   │   │   ├── ServerProtocol.kt   · 协议版本头、能力常量、`ApiError`、`HealthResponse`、`ServerInfoResponse` 与共享 Json。
│   │   │   ├── ServerEvents.kt     · SSE 统一事件信封 `ServerEventEnvelope` 与多态 `ServerEvent`。
│   │   │   ├── CoreDtos.kt         · 聊天/会话/消息/运行时/审批/提问/选中指针 DTO。
│   │   │   ├── AssetDtos.kt        · 工作区/知识库/记忆/技能/工具/媒体上传与签名 URL DTO。
│   │   │   ├── PlatformDtos.kt     · P2 远端模型目录/连接测试/Linux 容器/备份头/孤儿清理/工具写配置/WebSearch/会话日志/插件管理 DTO。
│   │   │   ├── MediaGenDtos.kt     · P3 语音配置/ASR/TTS/Gemini 音色与生图/视频/ComfyUI 创作库 DTO。
│   │   │   └── ServerNodeProfile.kt · 客户端保存的服务器节点档案模型。
│   │   └── src/test/java/com/mine/mio/core/server/api/
│   │       └── ServerProtocolTest.kt · 事件信封多态编解码与节点 URL 归一化单测。
│   ├── server/                     · 公共无头 HTTP/SSE 服务模块（纯 JVM · Ktor Server CIO，仅依赖 server-api/domain/model）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── src/main/java/com/mine/mio/core/server/
│   │   │   ├── ServerConfig.kt     · 监听地址/端口/Token/节点信息与非回环无 Token fail-closed 校验。
│   │   │   ├── ServerAuth.kt       · 常量时间 Bearer Token 校验、HMAC-SHA256 短效签名媒体 URL 与鉴权插件。
│   │   │   ├── ServerEventBus.kt   · 单调序号事件总线与 `AgentPresentation` 事件桥接。
│   │   │   ├── SessionLiveBridge.kt · 单 SSE 会话实况桥：按需监听目标会话的运行态/审批/提问/权限/待发队列/待办并合流推送至 `ServerEventBus`，提供 `SessionSnapshotDto` 原子快照。
│   │   │   ├── ServerRouteContributor.kt · 可插拔扩展路由接口（预留第 5 步 A2A 协议挂载点）。
│   │   │   ├── MioServerServices.kt · 面向 `core:domain` 端口的服务汇聚容器（含 `SessionPermissions` 与 `SessionTodoSource`）。
│   │   │   ├── MioServerApp.kt     · Ktor `installMioServer` 与 `MioHttpServer` 启停封装。
│   │   │   └── routes/
│   │   │       ├── RouteHelpers.kt · 错误响应、路径校验与领域↔DTO 映射。
│   │   │       ├── CoreRoutes.kt   · 唯一权威 `/events` SSE（互斥串行写帧 + 15s 心跳）+ Providers/Models/Assistants/Sessions/Messages/Config/Selection 路由。
│   │   │       ├── RuntimeRoutes.kt · 发送/提交/重生成/编辑/停止/取消/压缩/审批/提问/会话 watch·snapshot/权限模式/待发队列/待办路由。
│   │   │       ├── WorkEnvRoutes.kt · 工作区 CRUD、宿主机绑定、目录/文本/二进制读写与导出路由。
│   │   │       ├── KnowledgeMemoryRoutes.kt · 知识库文档索引检索与三层记忆乐观锁读写路由。
│   │   │       ├── AssetsRoutes.kt · 预设/世界书/正则/技能/MCP/工具配置/流程/统计路由（并挂载自动化子路由）。
│   │   │       ├── AutomationRoutes.kt · 自动化任务列表、配置基线、执行错误、创建带绑定、复制、范围与绑定单字段修改、手动触发与删除路由。
│   │   │       ├── MediaRoutes.kt  · 媒体上传、短效签名与 HTTP `Range` 206 分段鉴权流。
│   │   │       ├── FileRoutes.kt   · 统一节点受控文件 `/api/v1/files/{stat,text,raw}` 路由（64KB 流式输出 + ETag 304 + Range 206）。
│   │   │       ├── PlatformRoutes.kt · 远端拉模型/测试连接、Linux 容器状态、整机 `.mcb` 流式备份导入导出、孤儿清理与附件清扫路由。
│   │   │       ├── OpsAndPluginRoutes.kt · 工具配置写入、WebSearch 配置与远端检索、网络抓包流、会话日志与插件全生命周期/UI 资产路由。
│   │   │       └── VoiceAndCreationRoutes.kt · 语音配置/ASR/TTS（含 PCM 流式）/Gemini 音色库与生图/视频/ComfyUI 创作库全套路由。
│   │   └── src/test/java/com/mine/mio/core/server/
│   │       ├── CoreServerTest.kt   · 非回环 fail-closed、401 阻断写入、真实 HTTP/SSE CRUD 与审批/取消单测。
│   │       └── ServerEventBusOrderingTest.kt · 单一有序事件流溢出保序不丢终态与 `RuntimeTimeline` 桥接单测。
│   ├── remote/                     · 远端 `core:domain` 实现与热切换器（纯 JVM · OkHttp + 单连接 SSE）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   ├── src/main/java/com/mine/mio/core/remote/
│   │   │   ├── RemoteHttpClient.kt · OkHttp 类型安全 JSON/字节客户端（SSE 45s 读超时防半开假死）、协议版本校验与统一异常映射。
│   │   │   ├── ServerEventStream.kt · 唯一权威 `/events` 指数退避重连 SSE 事件总线。
│   │   │   ├── RemoteSessionHub.kt · 按会话分箱的强类型 `StateFlow` 投影中心（`watch/unwatch` 引用计数、快照冷启动与断线重连全量对账，消除 `replay=4` 挤掉审批事件）。
│   │   │   ├── RemoteCoreRepositories.kt · 远端 Provider/Model/Assistant/Session/Message/Config/Selection/Fork 实现。
│   │   │   ├── RemoteRuntimeFacades.kt · 远端 Send/Lifecycle/Commands（含真实待发队列）/Queries/Presentation/Interactions/SessionPermissions/SessionTodoSource 实现。
│   │   │   ├── RemoteAssetRepositories.kt · 远端 WorkEnv（含二进制 `/files/raw` 与窗口读）/Preset/WorldBook/Regex/Skill/MCP/Flow/Automation/Stats 实现。
│   │   │   ├── RemoteNodeFileRepository.kt · 远端 `NodeFileRepository`（ETag 304 流式落盘缓存）与 `SwitchableNodeFileRepository`。
│   │   │   ├── RemoteKnowledgeMediaRepositories.kt · 远端 Knowledge/Memory/Media（含只读缓存与签名预览 URL）实现。
│   │   │   ├── RemotePlatformRepositories.kt · 远端 RemoteModel/ChatStream 测连/LinuxEnv/流式 DataBackup/StorageCleaner/Attachment 实现。
│   │   │   ├── RemoteOpsAndPluginRepositories.kt · 远端 ToolSettings/ToolDescription/WebSearch/NetworkLog/SessionLog/PluginStore/PluginRuntimeStatus 实现。
│   │   │   ├── RemoteVoiceAndCreationRepositories.kt · 远端 VoiceProfiles/ASR/TTS(含 PCM 流)/GeminiVoices/生图/视频/ComfyUI 创作库实现。
│   │   │   ├── BackendRouter.kt    · `BackendHandle`、`ServerNodeStore` 与惰性 `BackendRouter` 热切换协调器。
│   │   │   ├── SwitchableCoreBackends.kt · 核心仓库与运行时门面 `flatMapLatest` 双实现委托包装。
│   │   │   ├── SwitchableAssetBackends.kt · 全量资产与媒体仓库双实现委托包装。
│   │   │   ├── SwitchablePlatformBackends.kt · P2 14 项平台/运维/插件服务双实现委托包装。
│   │   │   └── SwitchableVoiceAndCreationBackends.kt · P3 12 项语音与多媒体创作库服务双实现委托包装。
│   │   └── src/test/java/com/mine/mio/core/remote/
│   │       ├── BackendRouterLoopbackServerTest.kt · `SERVER` 模式回环路由端到端单测（验证 `primeLoopbackServer` / `connectLoopbackServer` / `switchToLocal` 全程不触碰 `localBackendLazy`）。
│   │       └── RemoteClientUnitTest.kt · 节点存储与协议版本不兼容拦截单测。
│   ├── repository-android/         · Android 仓储适配壳（Android library · 依赖 core:repository/database/datastore/network）
│   │   ├── build.gradle.kts        · [构建配置·不展开]
│   │   └── src/main/java/com/mine/mio/core/repository/
│   │       ├── android/AndroidSyncMirrorPrefs.kt · SharedPreferences 镜像实现（兼容既有 XML 文件）
│   │       ├── android/AndroidProfileKeyVaults.kt · Android Keystore 图像/视频配置密钥保管库（原 alias 零变更）
│   │       ├── android/AndroidMediaInspectors.kt · `ContentResolver` / `BitmapFactory`+`ExifInterface` / `MediaExtractor` 适配
│   │       ├── security/KeystoreApiKeyCipher.kt · Android Keystore AES-256-GCM 字段加密（原 alias `mio.provider.api_key.v1`）
│   │       ├── daylight/AndroidCoarseLocationSource.kt · Android `LocationManager` 粗定位适配
│   │       └── di/RepositoryAndroidModule.kt · Android 端 `repositoryModule` 聚合入口（database + dataStoreCore + networkCore + repositoryCore）
│   └── designsystem/               · 设计系统（Android library · namespace com.mine.mio.core.designsystem · 依赖 core:model）
│       ├── build.gradle.kts        · [构建配置·不展开]（含 androidTest 三件：testInstrumentationRunner + debugImplementation ui-test-manifest（createComposeRule 宿主 Activity）+ junit/test-runner/ui-test-junit4，版本由 Compose BoM 管）
│       ├── AndroidManifest.xml     · 模块清单（Android library）
│       ├── src/main/
│           ├── assets/icons/       · 品牌 logo SVG（官方全彩/黑白；文件名可带 `-on-light`/`-on-dark` 明暗变体），只住 {provider,model,tools} 子目录——存量以目录为准，解析器也只扫这三目录，根目录不许放散件 [不逐一列举·见 design/claude/ops.md §1.4]
│           ├── java/com/mine/mio/core/designsystem/
│           │   ├── format/         · UI 层共享格式化
│           │   │   └── CompactNumber.kt · 数字缩写 k/m（<1000 原样、≥1000 用 k、≥100万用 m，四舍五入一位小数、尾数 .0 省略）；公开面 Long.compactNumber() + Int 宽化重载（免调用方 toLong()）；⚠ 同文件 Float.oneDecimal() 刻意不上提——仍只有 chat 一个消费方，两次法则不成立，留原文件 private
│           │   │   └── CodeSpanStyles.kt · **语法 scope → SpanStyle 唯一映射表（2026-11-14 自 feature:chat 上提）**：出现第二个消费方（core:editor 编辑面）后触发两次法则，映射只能有一份否则配色必然漂移；codeSpanStyleFor 带层级逐层回退、耗尽落 fallback；配色与映射同处一地（色板本来就在本模块 theme/CodeHighlightColors.kt）
│           │   ├── theme/          · 主题（颜色/字体/尺寸/形状）
│           │   │   ├── Theme.kt            · 主题入口（明暗 / 动态色 / 预设主题合并 / LocalTextColors + LocalContentColor 全局默认装配）
│           │   │   ├── PresetTheme.kt      · 预设主题枚举
│           │   │   ├── PresetFont.kt       · 定义预设字族与 JetBrains Mono，根据已选组 ID 解析聊天正文使用的预设或自定义字体。
│           │   │   ├── CustomFont.kt     · 正文与字体设置预览共用的字体选择规则，按当前字符在英文槽、中文槽和系统之间选取字体。
│           │   │   ├── FontGlyphCoverage.kt · 读取字体文件的 Unicode 映射并检查实际字形边界，判断该字体能否绘制指定字符。
│           │   │   ├── CustomThemeScheme.kt · 创建时生成明暗两套，供应用按模式读取已存色盘。
│           │   │   ├── ColorSchemeArgb.kt · ColorScheme 与已保存的 48 个 ARGB 值双向转换。
│           │   │   ├── ThemeColorSlot.kt · 主题色槽与持久化索引。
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
│           │   │   │   └── SurfaceModifier.kt · 表面的投影、填充与描边，支持连续表面的开放边描边。
│           │   │   └── preset/             · 4 套预设主题（默认 Claude + 马卡龙 + 松烟绿 + 墨岩）；主题 id 命中不到即回落首个（`Theme.kt` 内联 `PresetThemes.first()`）
│           │   │       ├── ClaudePreset.kt   · Claude（默认，象牙暖底 + 赤陶橙）
│           │   │       ├── InkstonePreset.kt · 墨岩（极简中性石墨黑白灰阶）
│           │   │       ├── MacaronPreset.kt  · 马卡龙（樱花粉 + 海盐青 + 薰衣草紫三色容器）
│           │   │       └── PineInkPreset.kt  · 松烟绿（低饱和松墨青绿 + 青瓷纸底）
│           │   ├── component/      · 公共组件（两次法则上提于此）
│           │   │   ├── BrandIcon.kt        · 品牌 SVG **内部渲染器**（internal；不对外派发）：按 `LocalDarkMode.current` 选 `-on-light`/`-on-dark` 变体；剪影随 onSurface 着色 / 真彩原样；背景由 `EntityIcon` 统一画
│           │   │   ├── BrandIconResolver.kt · 品牌名→资产解析（provider/model/tools 三子目录清单缓存 + 各类别匹配链：提供商 **精确 slug→人工别名→未命中回字母**（无正则/无模糊，`N` 不再误中 tencentcloud）/ **模型 一图标一规则：`modelKeyOf` 归一化（只留最后一个 `/` 之后 → 从首字符起连续取英文字母/数字，撞到别的字符即停，不枚举连接符 → 小写）+ `modelIconKeyFor` 查 `MODEL_ICON_ALIASES`（归一化名与别名集合任一成员完全相等；未登记按图标基名 1:1）——**正则链 matchBrand/BRAND_\* 十八条已整体拆除（2026-11-11 用户令）**；别名现状：hunyuan={hy3,hy4,tencent}、openai={gpt}、agnesai={agnes}、qwen={qwen3,qwen4}/ 工具 精确+别名；**文件名解析 `slug[-color][-on-light|-on-dark|-light|-dark]` → base/light/dark 变体，按当前主题选**；产出 BrandAsset(fileName, silhouette)，剪影判定按文件缓存）
│           │   │   ├── SvgSilhouette.kt    · SVG 剪影判定 isSilhouetteSvg（纯文本解析 fill/stroke/stop-color，属性式与样式式都收，fill-opacity/fill-rule/stroke-width 天然不命中）：只写 currentColor / 黑白灰且 ≤1 色 = 剪影 → 随主题着色；写死任何有色相颜色 = 真彩 → 原样固色；保守边界（双灰度画稿 / 渐变写死色 / 认不出的色名如 gold / url(#)）一律判真彩
│           │   │   ├── BottomCreateToolbar.kt · 底部悬浮「创建」工具条（胶囊按钮图标+文字，滚离顶部收起纯图标；唯一消费方 = 世界书详情）
│           │   │   ├── CardGroup.kt        · 卡片分组容器公共 API 面（item 支持可选 onLongClick；DslMarker + CardGroupScope DSL + CardGroup 容器 + Preview；实现件在 CardGroupEntries.kt）
│           │   │   ├── CardGroupEntries.kt · CardGroup 实现件（同包 internal：CardGroupItem/ExpandableItem/Entry 模型 + CardGroupScopeImpl 收集器 + ListItem/ExpandableListItem/Header 三种条目渲染器；internal 不出 designsystem 模块）
│           │   │   └── [MemoryRunList.kt 已删除 2026-11-09：run 账本行随「沉淀显示 = 会话列表」退役，班由 MemorySessionList 接]
│           │   │   ├── SettingsEntryItem.kt · 设置页「图标条目」统一构建（CardGroupScope 扩展：`settingsEntryItem(onClick, icon, @StringRes headlineRes, supportingRes)`，图标+标题+说明；五大分区复用；参数 `@StringRes` 因 CardGroup 内容 lambda 非 Composable 上下文）
│           │   │   ├── EntityCard.kt       · 实体卡片（全项目列表气泡唯一标准：行首图标内置（默认渲染 EntityIcon，iconType/iconImage/iconModifier 逃生参数，leading 槽位可整体覆盖）/ subtitle 第二行小字 / badge 徽标 / trailing 尾部控件槽位；titleModifier = 名称 Text 的共享元素槽位；覆盖 助手/提供商/预设/世界书/正则/知识库）
│           │   │   ├── FileBrowser.kt · 技能和工作区共用文件浏览组件（可点击的面包屑、文件与文件夹图标、大小格式、条目操作和空态）
│           │   │   ├── EntityIcon.kt       · **全局唯一图标派发器**：`EntityIcon(name,image,type,style)` + `EntityIconStyle` + `EntityIconSpec` + `providerBrandIconSpec` + `resolveProviderIconName`；三级内容 image→BrandIcon→首字；背景/圆角/尺寸/内缩/着色统一在本件画；ModelCard/EntityCard/OptionRow/消息头/头像全部走它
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
│           │   │   ├── SharedTransitions.kt · 共享元素转场桥：LocalSharedTransitionScope / LocalNavAnimatedVisibilityScope（app 壳提供）+ Modifier.sharedElementTransition / sharedBoundsTransition（同 key 配对飞行）及共享层淡入淡出（scope 缺失时回退普通绘制）+ UserProfileSharedKeys（设置用户头 ↔ userprofile 资料页，仅 avatar 整元素 key）
│           │   │   ├── HomeZoomAnchor.kt   · 主页转场锚点桥（跨 feature 协作：chat 胶囊写、app 壳 morph 层读，feature 互禁依赖故住公共层）：HomeZoomAnchor（**pillRect 根坐标矩形** mutableStateOf——Container Transform 的 bounds+圆角 morph 起点，胶囊 onGloballyPositioned 上报整块 bounds；转场为纯变换不重布局 → 锚点天然冻结）+ LocalHomeZoomAnchor（未 provide 时 null → 消费方回退默认胶囊位形，Preview 安全）
│           │   │   ├── NavForeground.kt    · 栈顶信号桥（app 壳 → feature 页面下发「本 Nav 页是否为回退栈顶」）：LocalNavForeground（app 壳 NavForegroundDecorator 逐 entry provide；转场进行中——离场被覆盖 / push 了新页 / 已 pop 出栈——读值立即 false；未 provide 默认 true，Preview/单测安全）；存在理由 = 2026-10-16 手势被吞事故——activity 1.13 起 androidx BackHandler 与 nav3 返回手势 handler 汇入同一 NavigationEventDispatcher 且同优先级后注册者在队头，页面内 enabled 的 BackHandler 会在 push 转场期间抢走手势执行不可见操作；页面 BackHandler 的 enabled 一律以本值为门
│           │   │   ├── SwipeDeleteCard.kt  · 左滑删除卡片
│           │   │   ├── Tag.kt              · 通用标签（两档尺寸 SMALL 32×12/8sp · LARGE 40×15/10sp）
│           │   │   ├── ModelMetaLabel.kt   · 模型元数据中文标签（modelTypeLabel 类型 + modalityLabel 模态，多处消费公共件）
│           │   │   ├── ModelCapsule.kt · 模型宽胶囊，显示品牌图标与名称，未选择时显示占位图标和文案。品牌匹配可使用模型 wireId，点击由外层承载。
│           │   │   ├── ModelCard.kt        · 模型行卡（单列通栏：EntityIcon 32 + 名称 titleMedium 单行省略 + ModelSubtitleText 副标文字行〔类型中文名；仅 CHAT 追加「 · 文本、图像」输入模态，bodySmall 次色〕 + 可选行尾「更多」三点按钮〔onOpenSettings 非空才渲染：More_Vertical 24dp（EntityCard 行尾同款）、热区=按钮本身、子级 clickable 不连带整卡点击；提供商列表接编辑表单，挑选器/选择器传 null 无按钮〕；横内边距/图标间距走 EntityCard 标准（16/12），竖内边距 12 / 名称→副标 2；已添加模型 / 自动获取 / 模型选择器共用，selected = primaryContainer 高亮不打勾；交互 = M3 标准 combinedClickable〔单击抬手即生效 + 同帧涟漪，onLongClick 传 null 即无长按：提供商列表删除 / 选择器取消选择〕——**禁止改回双击手势层**，理由见 ShortDoubleTapGestureLayer 红线）
│           │   │   ├── AppPopover.kt      · **锚点浮层唯一收口件（2026-11-13 全局立法，规则 → ui-rules.md §3.12）**：一个 AppPopover 同时给四件事——① 开合语义 AppPopoverState.toggle()/open()/dismiss()〔+Saver，触发点写 state::toggle，禁写 = true〕② 无焦点 PopupProperties(focusable=false)（不抢窗口焦点 / 不收键盘 / 不断焦点链）③ **拦截层**（开着时全屏透明 focusless Popup 接住点按 = 收：二次点锚点 = 收、点外部 = 收，且**不穿透**到底层控件）④ 返回键归属（自注册 BackHandler，宿主不再逐处补）；两形态 = AppPopover(state)（单锚点）/ AppPopover(expanded, onDismiss)（派生状态，多行共用一张菜单）；为什么拦截层不可省 → focusless 窗口收不到 ACTION_OUTSIDE、Popup 的 onDismissRequest 不触发（FocuslessScrimDialog 同款实证），只改取反会「收了又弹」；⚠ content 内必须再嵌独立窗口浮层（DropdownMenu/Popup），行内直挂布局会被拦截层吃点按；机械闸门 = popoverGate；@Stable 状态 + Saver，Preview 无返回键派发者时跳过 BackHandler
│           │   │   ├── ModelSelectMenu.kt · 公共模型选择菜单，按提供商分组。AppPopover 管理开合，Material3 Popup 定位按实际窗口宽度水平居中，纵向按锚点翻面。
│           │   │   ├── MorphOverlayHost.kt · 页面级同窗浮层宿主（挂在每个 NavEntry 的 `NavForegroundDecorator`）：在当前页面顶层画布承接 `MorphPopup`，消除 Android `Popup` 建窗延迟、支持同窗毛玻璃采样，并提供宿主局部坐标换算以防页面转场缩放/平移导致锚点漂移
│           │   │   ├── LiquidGlassNavSurface.kt · 导航栏与悬浮胶囊液态玻璃封装（`io.github.kyant0:backdrop`）：仅在 `LocalSurfaceEngine.current.isGlass` 时启用折射与高光，供 `HomeBottomBar`、`SegmentTabRow`、`SegmentTabAction` 与 `SettingsFloatingTopBar` 复用
│           │   │   ├── LiquidGlassLensState.kt · 液态玻璃水滴透镜统一抬落与连续帧拖动控制器（`rememberGlassLensLift` / `rememberGlassDragFollower` / `stepCriticallyDampedSpring`）：按下鼓起、轻点切页滑到目标位再落平；拖动期由不中断的 `withFrameNanos` 临界阻尼弹簧逐帧追目标（`ACTION_MOVE` 只改目标不重启协程，静止自动休眠），供 `SegmentTabRow` 与 `HomeBottomBar` 共用
│           │   │   ├── MorphPopup.kt      · 通用「触发态 ↔ 展示态」同窗流式形态弹窗（复用 `AppPopoverState` 与 §3.12 契约）：投递到页面级 `MorphOverlayHost`、就绪后从 `0f` 点火临界阻尼弹簧（无超调、亚像素收尾）、触发态与展示态同壳交叉淡化、离开前台（`LocalNavForeground` 转 false）立刻卸载不播回缩、支持 `SurfaceStyle + HazeState` 与 `anchorRectOverride`（无宿主时回退 `Popup`）；已接入聊天顶栏后台中心、会话配置菜单、底部胶囊附件菜单
│           │   │   ├── MorphPopupMath.kt  · 统一容器变形引擎（`MorphPopup` 与 `HomeZoomPane` 共用）：`ContainerMorphPreset`（Popup / FullScreen 两档临界阻尼弹簧与时长推导）、防越界目标定位、`[0, 1]` 无超调帧几何、`computeMorphContentAlpha`、`PathFillType.EvenOdd` 镂空外阴影与 `drawMorphContainerFrame` / `drawMorphScaledContent` 绘制原语
│           │   │   ├── Vibration.kt        · 震动反馈工具
│           │   │   ├── SettingsPage.kt     · 设置页容器（透明悬浮顶栏 + 全出血滚动骨架，内置 imePadding，接入全局三档材质；contentScrollable=false 且 collapsible=true 时通过 `LocalSettingsTabsTopInset` 与真实滚动追踪器联动；collapsible=false 时常驻标题胶囊并避让顶栏）
│           │   │   ├── TopLevelPage.kt     · Home 家族 4 个顶层页签（主页/桌宠/创作库/设置）统一公共骨架（无返回钮、透传外层背景与 `LocalTopLevelGlassBackdrop`、跟随简洁/进阶双模式与底栏避让）。
│           │   │   ├── TopLevelFloatingBar.kt · `TopLevelPage` 进阶透明悬浮标题胶囊与自适应右侧操作胶囊。
│           │   │   ├── SettingsFloatingTopBar.kt · 设置页与页签页共用悬浮透明顶栏（44dp 独立返回圆钮 + 独立交替标题胶囊 + 自适应右侧操作胶囊 + 大标题占位；接入 `LocalSurfaceEngine` 三档材质：纯色 / 质感颗粒描边 / 液态玻璃）
│           │   │   ├── EmptyStateHint.kt   · 列表空态提示（全项目唯一标准，两档规范见 design/claude/ui-rules.md §3.8：bodyMedium 灰字（textColors.secondary）水平居中；整页列表空态双轴居中——调用方传 fillMaxSize + 骨架 contentScrollable 随列表空否 / 页内区块 in-flow 档只传 padding；不自带 fillMaxSize，高度语境归调用方；私有 CenteredHint/CenteredEmptyHint/RegexEmptyHint 变体已铲）
│           │   │   ├── GraphPortGestures.kt · 流程图与媒体工作流共用的端口点选和拖线手势。
│           │   │   ├── SettingsTabsPage.kt · 设置页签骨架：透明悬浮顶栏（保留大标题占位 + 独立返回圆钮 + 交替标题胶囊，接入导航栏玻璃/普通模式）、全出血固定视口翻页器与悬浮分段底栏，顶底共享液态玻璃 backdrop，可设置最大可见项数（默认三项）。
│           │   │   ├── SettingsTabsPager.kt · 翻页器形态的页签内容分发 + **同步闸 `SwipeTabSync`**（2026-10-27 自骨架文件拆出独立成件守 300 行硬门）：`pagerState` 由骨架持有（= 唯一位置，内容与药丸同读）——本件只做三件事：① 药丸点击（selectedTab 先变）→ animateScrollToPage（先在正位〔currentPage==目标 且 偏移<ε〕则跳过，避免零距离动画白翻滚动状态）；② 拖拽起止〔pagerState.interactionSource 的 Stop/Cancel；气泡拖动经骨架自有 interactionSource 同样记进闸〕→ onDragEnd；③ 落定 consume 掉才回写 selectedTab，药丸点击 invalidate 作废悬挂标记（防 animateScrollToPage 被后一击取消时 isScrollInProgress 回落 + settledPage 抖动的**过路落定**反转点击意图 ⇒ 连点药丸反向弹/页面被拽回）；回写读 rememberUpdatedState；**2026-10-31 起本闸只管语义态、不参与任何动画**（`onProgress` 进度外抛与 `dragging`/`hasPendingDrag` 已删）；契约单测 = SwipeTabSyncTest
│           │   │   ├── SettingsTabsBottomBar.kt · 底部悬浮分段条布局；透传最大可见项数、位置与拖动，两侧可放操作按钮。
│           │   │   ├── SettingsLayout.kt   · 设置页与页签页共用底座（`LocalPageLayoutMode`、`LocalSettingsTabsTopInset`、`CollapsibleTitleState`、`SettingsFloatingScaffold`、`SettingsCollapsibleBody`）：统一进阶透明悬浮顶栏、玻璃采样层与上下限大标题折叠。
│           │   │   ├── SettingsClassicTopBar.kt · 简洁版公共骨架（`SettingsCollapsingTopBar` + `SimpleSettingsPage` + `SimpleSettingsTabsPage`），`LocalPageLayoutMode` 为 `Simple` 时生效，下发 `LocalSettingsTabsTopInset = 0.dp`。
│           │   │   ├── SegmentTabRow.kt    · 分段页签条（**动态撑开的悬浮药丸**：父给宽度上限内 fillMaxWidth 撑满〔左右屏幕边距归宿主〕；段高 36/容器 44dp 药丸〔corner 22/18 全圆〕+ 投影 3dp + LocalMinimumInteractiveComponentEnforcement=false 关 M3 48dp 触达虚胖；**滑动窗口**〔maxVisible 默认 3：同屏最多 3 段；**窗口起点 = `segmentWindowStartContinuous`（连续量，跟着位置线性走）**，选中停中格、靠边夹紧；段宽等分 ⇒ 平移 = 起点×等距格；标签层自持 Layout 用无界约束测整条（防父 Box 居中导致整体偏移）、格子 requiredWidth 防逐段压缩；不足一窗时与「全部铺开」逐像素一致；可点范围按窗口四舍五入；整条位移随窗口连续量、**无补间**〕；**唯一位置 + elastic 拉伸**（2026-10-31 定稿；旧「整数窗口 + 260ms 补间」「速度形变」「双 spring」全删）〔`position: State<Float>?` = 外部唯一位置（翻页器给 `currentPage+offsetFraction`，药丸**不自持位置**）；null 时组件自持一个位置弹簧（纯点击宿主用）；指示器 = `SegmentTabMath.indicatorSpan`：以线性位置为中心**对称张开**，张开量 `δ(u) = decelerate(u) − u`（中途峰值 一格+41% 格距、到站收回整格），方向 `[-1,1]` 连续混合（`rememberTabDirection`）⇒ 换向不跳；`onPositionDrag` / `onPositionDragEnd` = 位置第二写入口（`Modifier.draggable`：手指位移 ÷ 格距 = 位置增量，**拖滑块语义、向右=前进**，松手 `SegmentTabMath.settlePage` 吸附；null = 不接手势）；文字色单路连续插值；指示器层在下、透明段文字在上、点击无涟漪〕；页签页唯一标准——SettingsTabsPage / 记忆 sheet / 工具详情页脚；与 SegmentedChoiceRow 的 M3 分段按钮是两个家族）
│           │   │   ├── SegmentTabWindow.kt · 分段页签条**滑动窗口数学**（纯函数，JVM 可测）：segmentVisibleCount = min(总段数, maxVisible)；segmentWindowStart = clamp(selected − (visible−1)/2, 0, count − visible) —— 选中项停中格、靠边夹紧；偶数档取偏左；**2026-10-31 补 `segmentWindowStartContinuous(position, count, visible)`**——同规则连续版，窗口随位置线性移动（废除「整数窗口 + 260ms 补间」：现在字条与指示器同一时钟）
│           │   │   ├── SegmentTabMath.kt · 分段页签条**位置→形状数学**（纯函数，JVM 可测，2026-10-31 elastic 定稿）：`emphasis(position, index)` = 1−|位置−该格|（夹 0..1，拖动连续变色）；`decelerate(u)` = sin(πu/2)（领先边 ease-out）；`stretchFactor(u)` = `decelerate(u) − u`（0..0.2071，两端归零、中途峰值）；`indicatorSpan(localPos, stridePx, slotPx, direction)` = 以线性位置为中心**对称张开** `[center − 半格 − δ, center + 半格 + δ]`，方向 `[-1,1]` 连续混合 ⇒ 换向不跳。与 Material `ElasticTabIndicatorInterpolator` / Flutter `TabIndicatorAnimation.elastic` 同源；生产与测试调用同一份实现（`TabFollowProgressTest` 11 例）
│           │   │   ├── SegmentTabCell.kt · 分段页签**单段 + 行进方向**（2026-10-31 自 `SegmentTabRow.kt` 拆出守 300 行门）：`TabCell`〔requiredWidth 等宽格 + 36dp + 点击无涟漪（indication=null）+ 文字色按 `emphasis` 连续 lerp〕；`rememberTabDirection`〔位置差分归一化到 `[-1,1]` 再指数平滑，`DirectionEpsilon` 以下归零 ⇒ 静置不请求下一帧；连续权重让换向经过「张开量回落」而非硬切〕
│           │   │   ├── TabContentTransition.kt · **页签内容切换动效词汇表**（2026-10-23 用户令「动画是公共的，骨架传入一个参数就能调用」）：enum **Slide〔默认，2026-10-23 用户令真·左右滑：整幅衔接推——进场自 +1 屏宽滑到 0、出场自 0 滑到 −1 屏宽，两条同一 spec 300ms FastOutSlowIn、无淡化、方向按页签字号增减自判；调用方必须 clipToBounds〕** / SharedAxisX〔Material 含蓄版：位移 1/4 宽 + 交叉淡化；用户已否，留可选〕/ FadeThrough〔同级无方向感：出 90ms 缩 0.92 淡出 + 15ms 空档 + 入 210ms 长回淡入〕/ Fade〔纯交叉 150ms〕/ None〔瞬切〕+ `AnimatedContentTransitionScope<Int>.tabContentTransform(kind)` 分发；页面只传枚举、不碰 animation API
│           │   │   ├── PageBackdrop.kt · 渐变或图片背景、图片内容插槽、遮罩和同窗毛玻璃采样。
│           │   │   ├── SegmentTabAction.kt · 底部药丸两侧动作圆（2026-10-22）：44dp 圆 + surfaceContainerHigh + 3dp 投影；圆内 20dp 图标或转圈（loading）；enabled=false 降透明度；图标钮必带 contentDescription；转圈⇄图标交接走 Crossfade 200ms 交叉渐变（首次组合不补间 ⇒ 开页不闪）；`badgeCount > 0` 时图标右上角叠**无气泡裸数字**（共享件 `CornerCountBadge`：8sp 中心偏移骑缺口、不参与测量，色 = enabled secondary / 否则 disabled）；提供商详情与记忆页共用
│           │   │   ├── CornerCountBadge.kt · 图标右上角裸数字角标（两次法则上提，SegmentTabAction 获取模型 + 聊天后台中心共用）：`BoxScope` 扩展、8sp Medium、中心偏移 6.5dp 外溢画不参与测量不撑盒、count ≤ 0 不显示、无气泡无底（不套 M3 Badge 容器）
│           │   │   ├── SectionLabel.kt     · 列表分区组头（titleSmall 主色小标题；预设条目页「已挂载/未挂载」+ 世界书详情「条目」共用；零字符串资源）
│           │   │   ├── SegmentedChoiceRow.kt · M3 分段式单选和多选行，单选支持初始未选，选中项高亮显示。
│           │   │   ├── ThinkingLevelSlider.kt · 思考档位滑条（聊天思考弹窗与模型思考配置共用）：原生 M3 Slider 离散吸附（steps = 档数 - 2）+ 下方对齐刻度的档位名标签行（激活 	extColors.link 加粗，空名显「—」，档位 < 2 不渲染）。
│           │   │   ├── WheelSheet.kt       · 通用「密码锁式」滚轮底部弹层（LazyColumn + SnapFlingBehavior；字号/字重 / 温度 / Top-p 共用，到达即停）
│           │   │   ├── SheetDetailSection.kt · 详情页分区（小标题 + 右动作 + surfaceBright 圆角卡；**2026-11-05 SheetDetailPage 退役后仍存**——netcapture 请求/响应头分区与会话配置压缩页消费）
│           │   │   ├── WideCapsule.kt     · 通用宽胶囊及配置项共用的简介、胶囊布局（文本走 `ScrollableSingleLineText` 支持超宽横滑查看路径/镜像名）。
│           │   │   ├── ScrollableSingleLineText.kt · 单行可横滑文本（公共）：内容未超宽静止零离屏开销，超宽时左右横滑并按可滚侧叠加 DstIn 边缘渐隐；供模型卡、选模型菜单、宽胶囊、只读值行、消息附件文件名、字体文件及浏览器地址消费。
│           │   │   ├── ValuePill.kt       · 值胶囊（固定高 32dp / 左右 12dp 内衬的圆形小气泡，单行值文字；尺寸 = `Dimens.valuePill*`）——**设置类行尾「当前值」唯一件**（助手模型配置页 + 偏好外观页 + 全局配置页三处同件同尺寸；两处私有副本已并）
│           │   │   ├── BindingBubble.kt · 独立绑定卡和组内绑定行，支持宽胶囊及可选副标题。
│           │   │   ├── ConfigurationBinding.kt · 四层绑定页共用分区、资源标题与副标题，以及资源选择行。
│           │   │   ├── SingleOptionPickerDialog.kt · 共用的单选与多选选项弹层。
│           │   │   ├── CompressWheels.kt     · 上下文压缩两把滚轮（触发/保留比例）的**档位表与换算**（纯函数 object：triggerEntries/Index/Value + keepEntries/Index/Value，数字一律取 core:model 常量；**表内无「关闭」档**——2026-10-27「手动/自动」枚举上线后关自动的语义由方式枚举承担，OFF/脏值经 triggerIndex 落首档防越界；两次法则：助手「上下文压缩」+ 全局配置「上下文压缩」两分区共用，原助手私有档位表退役）
│           │   │   ├── CompressParamsDialog.kt · 上下文压缩弹窗（两必填数字框：**压缩比** / 保留比例，两框都合法才回传；文案槽 CompressDialogLabels，可选「立即压缩」支）——**聊天配置区专用**（全局配置页 2026-10-27 改独立分区滚轮后退出消费）
│           │   │   ├── ProfileFormFields.kt · 提供商配置的连接分组卡、模板请求路径与短值选择行（文本输入直接走公共 EditorTextField）。
│           │   │   ├── EditorFields.kt     · 编辑表单三件套（输入行/开关行/只读下拉；editorFieldColors 透明底 + 聚焦描边/label/光标 = primary / **失焦·失能描边 = outline 槽**〔真·M3 出厂同款；旧 outlineVariant 浅一档在 Claude 主题下与弹窗底近同色不可见，2026-10-21 修正〕；editorSwitchColors 开关 M3 默认配色 App 一款；EditorTextField = 全项目单行/多行输入唯一入口（label 可空 / minLines / maxLines / labelStyle / textStyle / visualTransformation / isError / supportingText，**两分支同口径**；⚠ 单行分支必须 singleLine=true（防软换行不可见 + 回车插 \n 两坑）；多行委托 CursorFollowTextField；**visualTransformation 仅单行分支**〔多行走 OutlinedTextField(state=) 重载无此参数〕；各编辑器页共用）
│           │   │   ├── CompactTextField.kt · 紧凑输入框（BasicTextField + 小圆角底盒，36dp 高 / 8dp 圆角 / 左右 10dp 内衬〔Dimens.compactField*〕，空值显灰色斜体占位、持焦 primary 描边 + bringIntoView 滚入视野；**表格化多框一行**场景专用，与 EditorTextField 明确分家；模型编辑页「思考字段」档位行使用，行高 ~52dp）
│           │   │   ├── CursorFollowTextField.kt · 光标跟随输入框（全项目多行输入标准组件：TextFieldState、min~max 行生长 + 到顶框内滚 + 双向光标跟随 + 键盘 inset 变化向外层可滚祖先发 bringIntoView 顶起请求；效应分置 CursorFieldTextSync/CursorFieldImeLift/CursorFieldFollow 三子件；**colors 默认 = editorFieldColors 统一槽**〔2026-10-21 归一，旧裸出厂与统一槽两档口径曾并存〕；**仅 EditorTextField 多行分支调用，禁止业务侧直调**；圆角统一 editorFieldCorner）
│           │   │   ├── AppSnackbar.kt · 提示条宿主、三层叠放、动效与无障碍计时
│           │   │   ├── AppSnackbarContent.kt · 红绿提示条正文、详情折叠和关闭动作
│           │   │   ├── AppSnackbarPreviews.kt · 单条、三层堆叠及详情收起与展开预览
│           │   │   ├── AppSnackbarState.kt · 提示语义、FIFO 队列、条目寻址和可暂停计时
│           │   │   ├── ShimmerBox.kt      · 微光占位块（行业骨架屏样式，自绘 infiniteTransition 不引第三方库：surfaceContainerHighest 灰底 + 白色高光带 1.4s 循环斜扫；尺寸由调用方 modifier 决定；Markdown 图片块加载中占位用，附件图/头像按需再接）
│           │   │   ├── LoadableContent.kt · 首帧加载骨架占位底座（基于 `ShimmerBox`：`LoadableListContent` 三态收口 `!loaded` 骨架 / `loaded && isEmpty`「暂无」/ 内容，`EntityCardSkeletonList` 与 `EntityCard` 同构圆角内边距，`CardGroupSkeleton` 与 `CardGroup` 同构分组圆角；供全仓 12 个 feature 列表与配置页共用）
│           │   │   └── ShortDoubleTapGestureLayer.kt · 胶囊共用手势层：专用 `awaitEachGesture` 三态机（0~270ms 双击窗口消除 40ms 盲区、第二下落下即触发不回退单击、320ms 长按起止、1.5x touchSlop 首击容差、按下内层 0.94x 即时缩放反馈不污染锚点矩形）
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
│           │           ├── Ic_Browser_Minimize.kt · 浏览器窗口最小化
│           │           ├── Ic_Browser_Restore.kt · 浏览器窗口还原
│           │           ├── Ic_Browser_Resize.kt · 浏览器窗口等比缩放角标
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
│           │           ├── Ic_Chat_Permission.kt  · 聊天权限盾牌（源 design/SVG/quanxian.svg，按内容边界等比归一化）。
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
│           │           ├── Ic_Home_Generation.kt · 底部导航创作库入口的叠片播放图标。
│           │           ├── Ic_Home_Pets.kt · 桌宠空心爪印，4 枚独立圆趾与掌垫中心线均匀描边（24×24）。
│           │           ├── Ic_Home_Tab.kt    · 主页·底部导航（房子线稿：尖顶屋顶 + 两侧墙体 + 中间门下凹；⚠ 渲染为空心环非实心块——两条子路径绕向相反（鞋带和 +456/−198），NonZero 填充把内轮廓减掉 ⇒ 墙/顶带均匀 2 单位厚，与右槽设置齿轮 strokeLineWidth=2f 同一档线稿；第三条子路径是 Symbols 惯有零长光学中心标记，照抄不删，同 Ic_Chat_Text）
│           │           ├── Ic_More_Vertical.kt    · 更多（竖三点）
│           │           ├── Ic_Clean.kt            · 通用·清理（扫帚，EvenOdd 单路径；网络请求页「清空」与系统日志页「清理」两处消费，调用点均 tint primary + Modifier.size(Dimens.iconMedium)）
│           │           ├── Ic_Export.kt           · 通用·导出文件（自绘落盘托盘：向下箭头 + 底部浅 U 形托盘，2dp 圆头线框，与 Ic_Workenv_Import 镜像成套；助手/预设/世界书/正则导出动作 + AppIcons.Export）
│           │           ├── Ic_Layout.kt            · 布局（方框 + 左栏满高 + 右上下两块，实心单 path 四子路径；源 design/SVG/layout.svg，viewBox 0 -960 960 960 经 svg_to_path.py 转换；AppIcons.Layout 唯一入口，消费方 = 偏好设置首页「布局」入口）
│           │           ├── Ic_History.kt           · 历史记录图标，聊天事件和会话操作共用。
│           │           ├── Ic_Netcapture_Export.kt · 网络请求·导出请求体（下载入盘箭头；详情弹层右上导出按钮，tint primary）
│           │           ├── Ic_Provider_Drag.kt    · 提供商·拖拽（六点）
│           │           ├── Ic_Search.kt           · 搜索
│           │           ├── Ic_Settings_Assistant.kt  · 设置·助手
│           │           ├── Ic_Settings_Check.kt      · 设置·勾选
│           │           ├── Ic_Settings_Component.kt  · 设置·组件
│           │           ├── Ic_Settings_ContextCompress.kt · 上下文压缩公共图标（三条逐行缩短的左对齐圆头线）。
│           │           ├── Ic_Settings_DataUsage.kt  · 设置·数据详情（饼图）
│           │           ├── Ic_Settings_MediaRelay.kt · 设置·媒体中转（相框与向右传输的箭头）。
│           │           ├── Ic_Settings_Server.kt · 设置·服务器节点（双层服务器机架描边图标，与媒体中转彻底分家）。
│           │           ├── Ic_Settings_Delete.kt     · 设置·删除（垃圾桶轮廓 delete outline；源 design/SVG/删除.svg Material Symbols 960 空间换算 ÷40，四子路径单 Path nonZero 环绕镂空）
│           │           ├── Ic_Settings_Edit.kt       · 设置·编辑
│           │           ├── Ic_Settings_Feature.kt    · 设置·功能
│           │           ├── Ic_Settings_Developer.kt · 设置·调试（开发者窗口+三格区块，fill；源 design/SVG/developer_tiaoshi.svg〔Material Symbols 960 栅格 + group 平移〕；偏好首页「调试」入口专用）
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
│           │           ├── Ic_Workenv_Import.kt      · 工作环境·导入文件（自绘上传托盘：向上箭头 + 底部浅 U 形托盘，2dp 圆头线框；工作区文件页顶栏右上角导入入口 + AppIcons.Workenv_Import）
│           │           ├── Ic_Workenv_Info.kt       · 工作环境·详情（圆框 + i：圆心点 fill + 竖干描边 1.5 同族；自绘对齐 Material Symbols info 风格，包围盒中心 (12,12) 含描边最长边 18；工作区详情配置页左圆「详情」入口，2026-11-11；Ic_Workenv_Export 已随设置页签退役删除）
│           │           ├── Ic_Workenv_Linux.kt       · 工作环境·Linux 环境（Material computer 显示器 + 底座横条喻环境，fill 挖孔屏幕；源 design/SVG/computer.svg；列表页顶栏容器图标 = 容器列表页入口 + AppIcons.Workenv_Linux）
│           │           └── Ic_Workenv_Shell.kt       · 工作环境·Shell（自绘终端：fill 圆角框挖孔 + stroke「>_」提示符圆头〔描边先例 Ic_Chat_Tool〕；源 design/SVG/workenv_shell.svg；feature/chat ShellApprovalDialog 标题行 leading + AppIcons.Workenv_Shell）
│           ├── res/drawable-nodpi/bg_noise_soft.png · 128×128 灰度高斯噪点平铺贴图（μ=128 softlight 中性、σ≈18，Python+Pillow 生成 seed 固定）——MineSolid 风格磨砂颗粒的唯一纹理源，模块自有 res 规矩见 design/claude/ops.md §1.1
│           ├── res/font/jetbrains_mono.ttf · 等宽代码字体（预设「等宽」字体组英文槽）
│           ├── res/values/configuration_bindings.xml · 各配置层共用的绑定分区、行标题和用途说明。
│           └── res/values/strings.xml · 公共组件文案。
│       ├── src/test/java/com/mine/mio/core/designsystem/theme/
│       │   ├── CustomTextFontsTest.kt · 自定义字体组单槽、双槽、缺字和空字形的选字回归。
│       │   ├── TextColorsTest.kt · 文字角色派生契约 5 例（纯 JVM）：Brand/Claude 明暗四套映射直通 · tertiary 高对比原值直通/低对比钳 ≥3:1 · disabled=onSurface@38%（alpha 按 Color 8bit 量化容差 1/255）
│       │   ├── ColorSchemeArgbTest.kt · 48 槽历史顺序、alpha 与双向转换回归。
│       │   └── style/
│       │       ├── SurfaceSpecPackTest.kt · 材质两内置包契约 7 例（纯 JVM）：13 槽全在册 · 玻璃包块面 16/输入框 12 + 发丝零投影 · 颗粒包混色底+Grain · 同配槽跨包一致（snackbar/底栏/弹窗外壳）· 底栏实底不调和 · snackbar 语义双槽 · 选择器翻包
│       │       ├── BackdropTest.kt · Backdrop 作用域契约 4 例（纯 JVM）：无背景降颗粒 · 页面 depth0 可采 · 嵌套一层 depth1 可采（侧边栏条目场景）· 深度超预算 depth2/3 降颗粒（D16）
│       │       ├── GradientEndpointsTest.kt · 渐变端点数学 4 例（纯 JVM）：0° 左→右 · 90° 上→下 · 180° 右→左 · 45° 对角中心对称
│       │       ├── ImageCoverTest.kt · 图片覆盖铺法数学 3 例（纯 JVM）：宽图高度撑满水平居中 · 高图宽度撑满垂直居中 · 等比零偏移
│       │       └── SurfaceEnginePackTest.kt · 引擎解析契约 2 例（纯 JVM）：specFor 按玻璃闸索引内置包 · 全槽位一致索引（无配置层，Spec 只来自内置包）
│       ├── src/test/resources/font-fixtures/LatinSlotFixture.ttf · 选字测试用 TrueType 字形样本。
│       ├── src/test/resources/font-fixtures/CjkSlotFixture.otf · 选字测试用 OpenType 字形样本。
│       ├── src/test/java/com/mine/mio/core/designsystem/component/
│       │   ├── AppSnackbarStateTest.kt · 堆叠上限、队列补位、定向关闭和红绿计时契约
│       │   ├── SvgSilhouetteTest.kt · 剪影判定单测 7 例（JUnit5）：currentColor/无 fill 判剪影 · 写死黑白灰单色仍判剪影（#000 与 black 同色不裂两种）· 写死品牌色（粉/gold/rgb 彩色）不判剪影 · 真彩多色不判 · 黑白双色保守判真彩 · fill-opacity/stroke-width/fill-rule 不误当颜色 · 渐变看 stop-color、none/transparent 跳过
│       │   ├── BrandIconResolverTest.kt · 提供商图标匹配/主题变体单测 8 例：`N`/`AI` 不命中 · 精确 slug · 腾讯云/腾讯云混元别名 · OpenAI Compatible/Claude/阿里云/百度别名 · 未知自由文本回退 null · `-on-light/-on-dark/-color-light` 解析同 slug · 主题变体优先/base 回退
│       │   ├── ModelIconMatchTest.kt · 模型图标匹配单测 11 例：归一化（剥多级 `/` 前缀 / 截到首个非字母数字 / 小写 / 中文起点空串 / hybrid 不截断）+ 别名表（混元四别名 hy3·hy4·hunyuan·tencent / GPT 只认 gpt 且 o3 不命中 / agnes·agnesai 同图标 / qwen 版本族 qwen3·qwen4）/ 基名 1:1（glm/muse/nemotron/ling/longcat/llama/qwen/gemma）/ 未登记不误命（hybrid/o3/gemini3/空串）/ 端到端（zai-org/GLM-5.3-Flash→glm、多级前缀、gpt-4o、deepseek-chat、hy3/hy4、muse-1.5、nemotron-3.5、ling-3.1、qwen3/qwen3.5/qwen 3.6/qwen3.7/qwen3.8/qwen4；hy-3 剥成 hy 不命中，规则后果如实钉死）
│       │   ├── SegmentTabWindowTest.kt · 分段页签条滑动窗口契约 5 例（纯函数）：不足一窗恒 0 / 十段三档整表（1→[1,2,3] … 10→[8,9,10]）/ 奇偶档均偏左 / 单档与非法入参 / 全组合窗口起点永不越界
│       │   ├── SwipeTabSyncTest.kt · 翻页器 ⇄ 页签同步闸契约 5 例（纯逻辑）：程序化翻页的落定不回写（点击意图不被反转）/ 手势落定回写一次且只一次 / 点击作废此前悬挂的手势标记 / 作废之后的新手势照常回写 / 连击多次点击全程零回写
│       │   ├── ModelSelectMenuLayoutTest.kt · 模型锚定菜单布局冒烟（Robolectric / JVM，1 例）：`expanded=true` 展开 → 不抛异常 + 两个模型名上屏 + 存在非零尺寸 root。**钉的回归点**：DropdownMenu 索取固有宽度 × 菜单内 LazyColumn（SubcomposeLayout）⇒ 开窗即崩（2026-11-06 真机两次）；不装机即可拦住同类崩溃
│       │   ├── MorphPopupMathTest.kt · `MorphPopup` 纯几何单测：目标矩形避让、键盘扣除、`[0, 1]` 无超调边界与底部胶囊全屏变形
│       │   ├── MorphPopupTest.kt · `MorphPopup` 同窗浮层生命周期测试（Robolectric / JVM）：页面切离前台（`LocalNavForeground` 转 false）时立即卸载浮层并收口展开态
│       │   ├── ShortDoubleTapGestureLayerTest.kt · 胶囊三态手势回归测试（Robolectric / JVM，5 例）：极快双击（15ms 间隔）、常规双击（200ms）、第二下带滑动、单击、长按起止
│       │   ├── LiquidGlassLensStateTest.kt · 液态玻璃水滴透镜抬落与 120Hz 连续拖动回归测试（Robolectric / JVM，2 例）：轻点切页保持鼓起滑完路程、8ms 高频连续更新目标时滑块持续前进绝不冻结且松手落平
│       │   ├── SettingsScrollLayoutTest.kt · 进阶公共骨架上下限滚动与大标题折叠回归测试（Robolectric / JVM，4 例）：折叠状态机边界、短单页/短页签页/空态页上滑收起大标题与下拉还原
│       │   ├── SettingsTabsFocusClearLayoutTest.kt · SettingsTabsPage 点击页签与手势横滑切页清焦点回归测试（Robolectric / NATIVE，2 例）
│       │   ├── TextFieldInteractionTest.kt · 单行/多行公共输入框交互回归测试（Robolectric / JVM，5 例）：单行横滑获焦保视口、密码掩码同步、CompactTextField 同步、多行框外层裁剪与列表出屏保选区
│       │   └── ScrollableSingleLineTextTest.kt · 单行可横滑文本集成回归测试（Robolectric / NATIVE，2 例）：ModelCard 超宽横滑不误触点击且轻点正常选中、WideCapsule 与 ReadOnlyFieldRow 超长路径不挤扁标签
│       └── src/androidTest/java/com/mine/mio/core/designsystem/component/
│           └── SharedComponentsSmokeTest.kt · 共享件渲染冒烟 6 例（JUnit4）：EntityCard 渲染与「更多」不穿透 onClick · ModelCard · ModelSelectMenu **同名提供商不合并成组**（重名回归钉，2026-11-11 随组件统一自 ModelSelectSheet 版平移——计数「OpenAI」段头 = 2）· CursorFollowTextField snapshotFlow 上报 · EntityOptionRow 名称渲染与整行点击回调；口径 = 假状态渲染不崩 + 关键节点在，不测像素（视觉归 @Preview）
│
├── design/                         · 文档与素材区（六文体分类与目录归属权威 = design/claude/docs-rules.md；根目录只许存量散件 svg_to_path.py，禁止新增散件；列举档位按 docs-rules.md §4.2，草稿区素材增删不触发同步）
│   ├── claude/                     · 权威详版规则区（根 CLAUDE.md 只留铁律速览 + 按需读取路由；细节禁止回填根文件）
│   │   ├── architecture.md         · 产品边界、模块职责与依赖、技术栈选型、任务和页面状态的归属。
│   │   ├── ui-rules.md             · UI 组件、页面骨架、尺寸、流式恢复、入场动画和绘制边界。
│   │   ├── ops.md                  · 资源、构建签名、真机分工、流式与生命周期取证及交付。
│   │   └── docs-rules.md           · 文档归属、规则写体、待办维护、文件树及同步纪律。
│   ├── docs/                       · 成品实现文档区（现在时；触碰成品逻辑同任务修订）
│   │   ├── 首页桌宠实现.md · 桌宠绑定、任务、语音与模型的成品说明。
│   │   ├── BrowserUse实现.md · 等比浮窗、固定网页视口、工具协议和用户验收
│   │   ├── 自定义主题实现.md · 创建、明暗色槽编辑、事务保存与用户验收。
│   │   ├── 字体家族实现.md · 字体组的配置、正文与预览的逐字选字规则，以及中英混排验收。
│   │   ├── 公共文本编辑器实现.md · 分块编辑、文本变更判定、草稿保存与键盘光标跟随
│   │   ├── 内容公共层实现.md · 公共内容会话、版本提交、代码来源、工具接线与验证边界。
│   │   ├── 本地第三方依赖盘点.md · 内置源码、二进制、网页资产的版本与上游更新、取件和兼容边界。
│   │   ├── 提示条实现.md · 全局宿主、三层堆叠、计时与结果类型
│   │   ├── 流程并行信息节点实现.md · 单 run 并行信息组执行、保存、人工验收与回滚说明。
│   │   ├── 流程图画布实现.md · 端口手势、吸附与流程边的几何约定。
│   │   ├── 待办清单.md              · 全局唯一待办台账（编号只增不删；功能分家台账留一行链接；#25 = 测试源集地图〔10 模块有单测 / 3 模块有真机测试 / 18 模块两者皆无〕）
│   │   ├── 主聊天与项目架构总览.md · 入口、设置作用域、能力挂载、运行投影与边界分析
│   │   ├── Agent架构与成熟度评估.md · 两层边界验收、无头运行、模块协作与基准证据
│   │   ├── Agent逻辑层协作审计.md · Agent 模块连接、故障复现、验证范围与缺陷证据
│   │   ├── Agent逻辑层修复复审.md · Agent 修复后的逐项核对、邻接回归与验证证据
│   │   ├── 发送请求生命周期.md        · ★ 点发送 → 落库全链骨架（六段：门卫/快照/建会话/读全链/压缩/组装/请求/收尾；mermaid 9 图 + 10 条顺序契约 + 失败三路径；组装细节指针 → 提示词组装管线流程图.md；删会话 = 取消+join+墓碑，见删除实现）
│   │   ├── 聊天输入区任务栏实现.md    · 待发送、目标、清单的展示与完成后清理
│   │   ├── 会话删除实现.md            · ★ 删会话成品实现（功能层唯一用例 SessionDeletion：墓碑→cancel+join→事务删子树/config→附属存储扇出→内存清场；顺序契约 / 清理表 / 明示边界 / 文件索引，2026-10-31）
│   │   ├── 提示词组装管线流程图.md    · ★ 输入 → 请求体全链流程图（mermaid 20 图；渲染管线的上游对称篇）
│   │   ├── 宏引擎使用手册.md · 宏语法、参数、返回值、例子与聊天管线取值状态
│   │   ├── 上下文压缩实现.md         · ★ 压缩成品实现（一把尺子 rulerTokens / 四道门禁 / 自动·手动两条入口 / 摘要行与折叠缝 / 两个配置面与文案键）
│   │   ├── 上下文环.md               · ★ 上下文环成品实现（输入栏胶囊外沿 1dp 缝：末轮 usage 三列来源 / 角度夹取 / 周长分段 / 明暗 4 色无轨道 / 生成中让位 / 文件索引；2026-10-25 自发送按钮迁出）
│   │   ├── 联网搜索实现.md · 联网搜索入口、协议与验收
│   │   ├── 提供商页面.md             · ★ 提供商详情成品实现（SettingsTabsPage 两页签 + 底栏 `[圆·药丸·圆]`：配置=测连接/保存、模型=获取/添加；连接测试最小请求；状态与文件索引）
│   │   ├── 配置面板实现.md           · ★ 配置弹窗成品实现（三级页：主格栅七块 / 长按思考进详情〔档位·档位表·模板·预览〕/ 参数页；页宿主滑动与高度纪律、七块的点击与写入形态、写入尺子一览、测试地图）
│   │   ├── 后台中心实现.md           · 后台活动入口、作业归属、停止能力与完成通知。
│   │   ├── 运行身份与授权续接实现.md · 任务授权、回执续跑、段切换、配置派生与问答归属。
│   │   ├── Harness会话权限实现.md · 会话权限成品规则与真机验收清单
│   │   ├── 记忆整理实现.md · 三层权限、会话与文件整理、事务结算、选区回顾及升级范围。
│   │   ├── 自动化任务实现.md · 触发器、记忆沉淀、Agent 前后动作与会话规则。
│   │   ├── 公共媒体转换实现.md     · 图片媒体层实现、网关部署合同和用户验收清单。
│   │   ├── 工作环境实现.md           · 项目文件与挂载、每区 rootfs、Shell 工具和工作区绑定
│   │   ├── 技能实现.md               · ★ Skill 成品实现（2026-11-10：全局文件资产 filesDir/skills + Agent Skills 开放标准宽容子集 / 三条通道——skill 工具宿主直读 L2、workenv skills/ 第三根 L3 读写、proot /skills bind 脚本原地执行 / 模块与接线 / 安全模型〔审批+围栏，技能无安装门与插件分界〕/ 后续增量 T6.4）
│   │   ├── 插件宿主API实现.md         · 插件宿主 API 平台实现（三档权限分级、mio.* 权限门控桥、精简后台驱动与事件隐私隔离）。
│   │   ├── 子代理会话实现.md         · ★ 子代理成品实现（隐藏普通会话 + parentSessionId / 能力与配置继承但不继承父数据 / SessionTurnService·HeadlessTurnRunner 走主 PromptBuilder+ChatGenerationRunner / 终局只结算直接父级 / 每父 5 条在飞 / 子页面可写现状与待办 / **外派轮实时观察面（2026-11-13：ObservedTurnLive，派发轮在子代理页与主会话同构可见可停）**）
│   │   ├── 全局配置页实现.md         · 全局配置基线、助手字段覆盖、会话出生基线和设置写入。
│   │   ├── 知识库配置实现.md · 库配置、文档操作与原文及索引的存储生命周期。
│   │   ├── 网页抓取工具实现.md       · ★ 网页抓取成品实现（url_content 四参 url/format/slice/script 语义与不可调换的处理顺序 / 三档格式〔html 零清洗〕/ 正文容器挑选与 tidyMarkdown 三条规则 / detached WebView 抓取流程与为何必须手写 LP·为何轮询 textContent 判稳 / 串行闸·超时·取消·单终态 / 24K 出口上限下 slice·script 的必要性 / 装配位置 / 文件与测试地图）
│   │   ├── 工具描述审计.md · 固定工具用途、当前参数和回执契约，以及动态来源和用户描述覆盖范围。
│   │   ├── 网络抓包实现.md · 请求正文临时缓存、响应采集、详情按需加载、导出及验证。
│   │   ├── A2UI实现.md              · ★ A2UI 成品实现（2026-11-12 M1：哨签块链路全图 / raw 单一真相 / 愈合器两件语义〔分裂器·读取器〕与独立可删位 / 流式姿态〔占位·渐进·降级〕/ gen-ui 预设条目与自愈 / 历史回传 / alpha02 API 断裂与 javap 验真口径 / 持久化与 wire / M2·M3 未做边界 / 真机走查四条）
│   │   ├── 渲染/                    · 消息渲染管线文档
│   │   │   ├── 渲染管线与流式时序.md  · 从 SSE 到 Compose 的完整渲染数据流 + 流式逐字/语法检测时序
│   │   │   ├── UI问题与验证现状.md · 历史问题覆盖、定向反例、当前缺口与机器和人工验收边界。
│   │   │   ├── UI常见问题清单.md · UI 症状、触发条件、根因证据、处理方式与历史出处索引。
│   │   │   ├── Markdown上游补丁核对.md · 升级前的上游覆盖、本地补丁取舍与对拍快照。
│   │   │   ├── Markdown解析器升级验证.md · 固定发布源码、必要适配、缓存隔离与解析和消费层回归证据。
│   │   │   ├── Tailwind升级差异.md · 浏览器样式资产的离线接线、配置迁移、编译差异与验证边界。
│   │   │   ├── 主聊天页长Run滚动与渲染审计.md · 过程折叠、正文解析与布局成本，以及主线程取证和验收口径
│   │   │   ├── 正文滚动全链路对比审计.md · Mio与四个本地AI聊天项目的正文滚动入口、停止恢复条件、富内容与测试边界对照。
│   │   │   ├── 滚动与跟随实现全账.md  · ★ 滚动/跟随/防闪全仓审计（专职机器 13 文件 1823 行、8 指令 3 源、3 套独立实现、补丁轮次与 87 处 TODO(debug)；**§7 自辨结论：滚动层只认数字、身份在内容层**；§8 换版本闪逐帧定罪 13/13 全为变高向、顶边钉住）
│   │   │   └── 富内容快照与激活实现.md · ★ 富内容成品实现现在时（2026-10-11 真机轮）：首帧生成链含稳定门 v2 常数 / vh=0 契约全档 / 快照仓与键 / 卡面三档 / 激活层终版 chrome 与刷新重截语义 / 文件汇点取证 / **瓶颈台账 12 条** / 待裁清单（门 v3 分级渐进 P0）；方案档案冻结不回改、修订以本文为准
│   │   └── 性能/                    · 性能实现文档
│   │       ├── 性能技术实现.md        · ★ 性能现状全景台账（保活并发 / 缓存五层 / 数据层 / 渲染滚动 / 启动 / 网络 / 构建包体 + 债务台账编号只增不删）
│   │       └── 对拍/                  · 主页统计、RAG 候选与 ANN 检索的可复跑基准。
│   ├── 功能/                        · 功能档案区（每功能一目录；方案.md 六节模板，完工即冻结、永不回改；mining/ 取证工具、参照源码树与 zip 存档不列举）
│   │   ├── UI交互展示统一/ · UI 与主聊天呈现重构的独立方案、协议细节和评审台账。
│   │   │   ├── 方案.md · GPT 主方案：目标架构、文件替代表、Step 0–3、产品选项与验收门。
│   │   │   ├── 编译与源映射设计.md · AST-first、HTML 上下文、依赖回溯、源映射和缓存裁决。
│   │   │   ├── 呈现与布局协议.md · 文档与行身份、消费者游标、独立交付、布局确认与读锚。
│   │   │   ├── 交互与材质设计.md · 消息级选择、材质坐标、前置试验与公共交互改法。
│   │   │   ├── 综合重构方案.md · 双方共识综合评审稿：首版取舍、统一链路、文件替代、产品分支与验收门。
│   │   │   ├── 内容公共层抽象方案.md · 参考社区设计的内容模块职责、公共接口与现有实现抽取方案。
│   │   │   ├── 内容公共层迁移实施方案.md · 自有内容抽取边界、文件迁移拆分表、交付协议、代码量预算与验证场景。
│   │   │   ├── 流式渲染缓存审计与整改方案.md · 生成期缓存与重复工作审计、证据分级、块产物复用和统一整改验收。
│   │   │   ├── 前台渲染轻量整改方案.md · 表格之外前台渲染重量分批整改方案（R01–R10）与验证记录。
│   │   │   └── 待办清单.md · 方案评审及实施状态（全局 #123）。
│   │   ├── 聊天背景实况照片/ · 本地 JPG 实况解析与聊天背景播放设计。
│   │   │   ├── 方案.md · OPPO 原片对拍、视频字节范围、播放接线与验收。
│   │   │   └── 待办清单.md · 聊天背景实况照片分家台账（全局 #118）。
│   │   ├── 主聊天从Home返回/ · 主聊天往返 Home 时的消息恢复设计。
│   │   │   ├── 方案.md · 消息窗口、显示脚本、流式接替与首帧读位的改动边界和验收。
│   │   │   ├── 回程读位方案.md · 返回首帧的阅读位置、大段正文的跟随行为及逐帧验收。
│   │   │   └── 待办清单.md · 主聊天回程消息恢复的实施与验收台账。
│   │   ├── 聊天正文原位选字/ · 原气泡的官方选择、整条正文范围和分页边界设计。
│   │   │   ├── 方案.md · 选字触发流程、系统菜单适配、实施文件和验收。
│   │   │   └── 待办清单.md · 聊天正文原位选字分家台账（全局 #112）。
│   │   ├── 聊天消息快捷栏/ · 主聊天气泡长按操作与显式选字。
│   │   │   ├── 方案.md · 动作迁移、浮层与选区归属、实施文件及验收。
│   │   │   └── 待办清单.md · 聊天消息快捷栏分家台账（全局 #111）。
│   │   ├── 运行身份与授权续接/ · 唤醒来源、任务授权归属与执行配置的边界设计。
│   │   │   ├── 方案.md · 回执、Goal、插话、工具准入与问答路由的更改规格。
│   │   │   └── 待办清单.md · 运行身份与授权续接分家台账（全局 #110）。
│   │   ├── Vercel工具路由/ · Gateway 搜索、网页读取与本地工具接入设计。
│   │   │   ├── 方案.md · DeepSeek 搜索和网页读取的凭据、HTTP 协议、分发及验收。
│   │   │   └── 待办清单.md · Vercel 工具路由分家台账（全局 #105）。
│   │   ├── BrowserUse/ · 网页控件观察和动作能力的设计档案。
│   │   │   ├── 方案.md · WebView 会话、控件筛选、用户指认、编号执行和验收。
│   │   │   └── 待办清单.md · Browser Use 分家台账（全局 #103）。
│   │   ├── 桌宠悬浮窗/ · 桌宠设置与跨应用悬浮窗设计。
│   │   │   ├── 方案.md · 模型导入与选择、助手绑定、系统授权和启停。
│   │   │   ├── 交互改版方案.md · 宠物旁轮盘、输入窗、语音、任务和跨应用交互。
│   │   │   └── 待办清单.md · 桌宠悬浮窗分家台账（全局 #117）。
│   │   ├── 首页桌宠/ · 助手与会话绑定、小窗、语音和 Live2D 的方案。
│   │   │   ├── 方案.md · 桌宠接入与验收口径。
│   │   │   └── 待办清单.md · 首页桌宠验收与分支合并台账。
│   │   ├── 桌宠入口/ · 底栏桌宠页签与独立空页的规划。
│   │   │   ├── 方案.md · 五个位置、模块归属与验收边界。
│   │   │   └── 待办清单.md · 桌宠入口分家台账（全局 #113）。
│   │   ├── 模型服务与媒体生成/ · 媒体能力方案与验收台账。
│   │   │   ├── 创作库灵感速写方案.md · 输入优先的创作首页、来源选择与交付边界。
│   │   │   ├── 图片生成四模板方案.md · 高级图片模板选择、私有配置、协议适配与验收边界。
│   │   │   ├── 视频生成方案.md · 视频四模板、Seedance 绑定与调用、任务恢复、作品交付及施工顺序。
│   │   │   ├── ComfyUI工作流方案.md · 图片与视频的混合画布、18 种节点、执行协议、施工和验收。
│   │   │   └── 待办清单.md · 媒体能力分家台账（全局 #100）。
│   │   ├── 语音流式传输/          · 聊天语音流式播放与实时识别。
│   │   │   ├── 方案.md            · 厂商能力表、MiMo 播放设计与验收。
│   │   │   └── 待办清单.md        · 流式语音分家台账（全局 #97）。
│   │   ├── ASR多提供商/           · 云端录音转写协议扩展。
│   │   │   ├── 方案.md            · DeepSeek、Qwen、豆包极速版与 StepFun 的接入和验收设计。
│   │   │   └── 待办清单.md        · 四家 ASR 的分家台账（全局 #96）。
│   │   ├── TTS多提供商/           · 云端语音合成协议扩展。
│   │   │   ├── 方案.md            · DeepSeek 与其余七种 TTS 模板的接口、实施和验收设计。
│   │   │   ├── GeminiTTS方案.md   · Gemini 流式朗读、项目音色获取、双录音复刻、费用和分步验收。
│   │   │   └── 待办清单.md        · TTS 扩展与 DeepSeek ASR 的分家台账（全局 #95）。
│   │   ├── 后台中心/               · 聊天页右上角后台活动统一入口（方案.md 🔨 成稿待批：子代理 sheet 迁入 + bg 作业 registry StateFlow 化〔现零 UI〕+ 本会话沉淀状态行，徽章 = 运行计数；bg 零持久化/运行中无输出两口径不翻案；待办清单.md = 分家台账 = 全局 #70）
│   │   ├── ST边界/                  · ST 接入边界历史档案（方案.md：2026-11-08 立法退役，自 claude/st-boundary.md 整体迁入冻结——四件套接入立法全文 + 历次裁定表 + ST 兼容实现基准；四件套代码仍在跑，语义参照保留）
│   │   ├── ST组装管线/               · SillyTavern 提示词组装管线（方案.md ★ 落地方案 + st_pipeline/ Python 复刻逐字节对拍参照）
│   │   ├── 新宏引擎接入/             · ST Macros 2.0 纯 Kotlin 移植（方案.md ★ 完整方案 + 新旧裁决表；旧引擎死代码删除待用户明令）
│   │   ├── 显示正则通道/             · 显示端正则通道方案 B 临时换肤（方案.md ★ 设计档案：库里存原文 / 渲染前临时变换 / prompt 管线零改动）
│   │   ├── 显示换肤通道v2/           · 显示换肤的性能与健壮性加固（方案.md = 拍板 D1–D10 + D3/D1 修订块〔异步化 / 预算与降级只在显示通道 / 编译缓存 / 宏快照〕；待办清单.md = 分家台账 = 全局 #21）
│   │   ├── 正则宏求值/               · 正则替换串/trim 条目宏求值 + ST 替换回调全对齐（方案.md ★ 设计档案）
│   │   ├── 编辑落库通道/             · runOnEdit 编辑落库：正则不落库 + 全文宏烘焙落库（方案.md ★ 设计档案）
│   │   ├── RAG检索/                  · RAG 主方案、USearch ANN 方案及 #80 分家台账。
│   │   ├── Home真换页/               · Home 由覆盖层改 nav3 一等路由页（方案.md ★ 实施档案）
│   │   ├── 主页统计/                 · 主页统计面板 + 底部导航栏配色修正（方案.md ★ 设计方案）
│   │   ├── 消息分页/                 · 消息时间线分页 ChainPager 页界策略（方案.md ★ 细化方案）
│   │   ├── Agent授权整合/ · 工具准入、资源授权和运行来源的改造方案
│   │   │   ├── 方案.md · 目标授权行为、代码入口与验收
│   │   │   └── 待办清单.md · 授权整合台账
│   │   ├── Harness会话权限/ · Agent 按会话授权
│   │   │   ├── 方案.md · 三档权限、全盘范围、设置入口和运行时判权契约
│   │   │   └── 待办清单.md · 会话权限实施与验收台账
│   │   ├── Agent配置体系/ · Agent 默认值、字段归属和运行配置来源设计。
│   │   │   ├── 方案.md · 配置字段矩阵、继承和派发规则，附字段字典与施工计划索引。
│   │   │   └── 待办清单.md · 字段、持久化、入口和验收台账。
│   │   ├── Agent自动化/ · 会话生命周期动作设计。
│   │   │   ├── 方案.md · 触发配置、前置检索、后置生图和会话绑定。
│   │   │   ├── 指定会话选择方案.md · 自动化范围布局、按助手选择会话、提交及验收规则。
│   │   │   ├── 执行与会话继承方案.md · 公共模板、内置动作、资源重置及范围继承设计。
│   │   │   ├── 会话执行与规则范围总图.md · 注册范围、三种派发语义、记忆模板、数据结算与迁移设计。
│   │   │   ├── 自动化与运行干预配置方案.md · 首版表单、派发目标、主会话执行资格、配置继承与数据存储。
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
│   │   │   ├── M9方案.md             · Agent 项目根、工作目录、项目指令与 Skill 的发现、注入及换绑方案
│   │   │   └── M10方案.md            · 跨平台执行环境抽象与平台分流方案（纯 JVM core:workenv + core:workenv-android + Windows/Linux 宿主机环境）
│   │   ├── 上下文视图预压缩与工作区沙箱/ · P2-2 压缩免配与后台预压缩、无损上下文视图与零重吐导出、桌面 OS 沙箱槽位与工作区零信任门方案及分家台账（#134）
│   │   ├── Agent小核心钩子化与命令体系/ · P2-1 补齐五级锚点、内核内置机制钩子插卡化与统一斜杠命令注册体系方案及分家台账（#133）
│   │   ├── Agent循环加固P1/            · 工具分段并发与超时、KV 复用压缩与三防线、子代理作用域/缓存 fork、插件沙箱常驻池化与钩子升级方案及分家台账（#132）
│   │   ├── Agent循环加固P0/            · Agent 循环步数上限、Doom-Loop 熔断、压缩/钩子接线闭环、工具输出落盘与子代理父停机级联方案及分家台账（#131）
│   │   │   ├── 方案.md               · D1–D8 拍板、实施设计、验收口径与验证记录
│   │   │   └── 待办清单.md           · P0 T1–T5 分家台账
│   │   ├── Harness执行原语升级/        · 终端实时进程、命令分级权限、ApplyPatch 批量补丁与子代理收口总设计（#130）
│   │   │   ├── 方案.md               · D1–D12 拍板、M1–M4 架构设计、契约与验收口径
│   │   │   └── 待办清单.md           · M1–M4 分期实施与验收分家台账
│   │   ├── 远端延迟体验与全节点隔离/   · 表格防闪、远端热缓存预热、全局首帧骨架占位与剩余 18 项全云端隔离方案及分家台账（#129）
│   │   ├── 无头服务端与远端切换/       · 跨平台无头共享内核第 4 阶段（:server + core:server + core:remote 双实现热切换方案与分家台账，#128）
│   │   ├── 数据层KMP化/                · 跨平台无头共享内核第 3 阶段（database / datastore / memory / knowledge / repository 跨平台化方案与分家台账，#127）
│   │   ├── 跨平台核心纯JVM化/         · 跨平台无头共享内核第 2 阶段（runtime / automation / network / plugin / tools 纯 JVM 化）
│   │   │   ├── 方案.md               · 五模块纯 JVM 化、PlatformMediaCodec 与 plugin-android / tools-android 拆分方案
│   │   │   └── 待办清单.md           · 分家台账，关联全局 #126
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
│   │   ├── 自定义主题编辑/        · 明暗双页签、七区 48 槽与事务保存（方案.md、待办清单.md；全局 #106）
│   │   ├── 自定义主题列表交互/    · 公共列表卡的应用、编辑和删除确认（方案.md、待办清单.md）
│   │   ├── 主题列表选中配色/      · 进页配色、选中明度、圆块描边和勾的设计（方案.md、待办清单.md）
│   │   ├── 自定义主题菜单与编辑页配色/ · 删除菜单及编辑界面取色设计（方案.md、待办清单.md）
│   │   ├── 图片生成/              · 图片生成 toolcall（方案.md v1 成稿待批：generate_image 工具 + OpenAI 兼容生图客户端〔恒两键请求体、双形双载体收〕+ 助手绑定生图模型列〔清库加列〕+ ToolResultContent.images 回媒体通道；待办清单.md = 分家台账 = 全局 #44）
│   │   ├── 记忆/                  · 记忆设计与分家台账（全局 #46）
│   │   │   ├── 方案.md            · 记忆原文、作用域和沉淀基础设计
│   │   │   ├── M2方案.md          · 助手域与共享范围设计
│   │   │   ├── M3方案.md          · 三级归属与两路沉淀设计
│   │   │   ├── M4方案.md          · 语义召回、派生索引与沉淀归并研究方案
│   │   │   ├── 会话驱动的三层记忆整理方案.md · 会话增量整理、三层写入与跨层去重流程
│   │   │   └── 待办清单.md        · 记忆功能分家台账
│   │   ├── 工具diff预览/          · 工具调用 diff 用户侧预览（方案.md：workenv 四件〔edit/write/delete/move〕红绿对照——入参 JSON 直接推 diff 零协议改动，详情面板「变更预览」分区置顶 + 时间线行尾 +N −M 徽章，ExtendColors 红绿档零新增色板，截断 50 行/侧 + 500 字/行，坏参回退现状；模型侧回显文本不动〔D3 纯 UI〕；单批完工无分家台账 = 全局 #45）
│   │   ├── 任务代理/              · 任务代理底座（方案.md v1 + D15 修订：core:domain/task/agent 唯一运行时 TaskAgentRunner；**D12 已退役 2026-11-09（派发统一）——会话型生成含记忆沉淀一律走 SessionTurnService，TaskAgentRunner 仅存内部单发文本变换〔全局沉淀 map 提取等无会话无工具调用〕**；**子代理已改为隐藏普通会话**〔D15：parentSessionId / 主 PromptBuilder 管线 / 终局只回直接父级 / 当前关闭嵌套〕；零持久化零新表、usage 必选件、主链路 ChatGenerationRunner 永不收编；D13 过程可见态；待办清单.md = 分家台账 T1–T8 = 全局 #49）
│   │   ├── Agent内核/             · 内核装配、会话执行、事件协议和前端投影方案
│   │   │   ├── 方案.md           · 内核能力、运行 API、调度与验收总纲
│   │   │   ├── 施工计划.md        · 会话调度实施顺序与检查点
│   │   │   ├── P6方案.md          · 会话运行态与 UI 投影方案
│   │   │   ├── 引擎化方案.md      · 回合请求、执行器与会话调度边界
│   │   │   ├── 服务化方案.md      · 会话执行管线、事件协议与接入面
│   │   │   ├── 无头运行收口方案.md · 生产无头装配、文件迁移、流程图与两层验收合同
│   │   │   ├── 待发输入与ZCode对齐方案.md · 队列项立即发送、停止、失败与冷启动的行为对照和验收时序
│   │   │   └── 待办清单.md        · Agent 内核实施台账，关联全局 #64 和 #81
│   │   ├── 事件流方言桥/           · 内核事件流对外标准方言 AG-UI（方案.md ★ T1+T2 已落地：一流一真相〔wireEvents 唯一权威流 / session-log 落盘真相 / AG-UI 仅导出方言〕+ 内核只补事实不补表现〔TurnEnded 补 usage，session-log 信封不动；RunProgress 三出口发 TurnStarted/TurnEnded 括号事件〕+ 桥独立可删位 core/kernel/wire/agui 纯函数〔出向映射表钉死 + 状态机合成 START/END 表现括号 + 入向 RunAgentInput→TurnRequest.Send + usage 会计翻译；契约门 AguiWireTest 12 例〕+ 三不做：STATE 家族〔消息树单向投影立法〕/ SUBAGENT〔服务化 D4 印证〕/ M3 传输面〔#81 P11 触发锁未开〕；对外表述按 capabilities 措辞不宣称全兼容；待办清单.md = 分家台账 = 全局 #87）
│   │   ├── Agent形态/             · 单 Agent 解剖定位（方案.md v1：「Mio = 单 Agent 应用」——三件套〔ST 管线 = 提示词组装层 / rootfs 工作环境 = 沙盒 / 本地工具组 = 工具面〕+ 会话〔Agent 对话·树〕+ 助手〔会话之上的归属层，与 DSH workspace 反向包含：归属配置归助手、文件执行归 workenv〕；「Agent 能力全走本地工具通道」硬纪律；D6 修订〔异步 harness 全做，另立工具异步档案〕+ D7「以 Agent 运行器（harness）为核心、RP 是产出场景」〔2026-11-01 口径纠正〕〔提示词与工具面归用户〕+ D8 任务依据阶梯〔GLOBAL→ASSISTANT→SESSION→GENERATION + 五字段登记制：依据/锚/触发/产物/生命周期 + §5 全表〕；判断尺 = 新功能先答归位哪一层）
│   │   ├── 子代理会话化/           · 子代理 = 隐藏普通会话（方案.md = 拍板 D1–D8：parentSessionId 普通会话 / 继承能力与配置快照但不继承父数据 / SessionTurnService 走主 PromptBuilder+ChatGenerationRunner / 终局只回直接父级 / 每父 5 条在飞、当前关闭嵌套 / 子页面可写；待办 = 全局 #56；**2026-11-09 起沉淀亦并入本口径，D12 权宜退役——续篇 = `功能/子代理派发统一/`**）
│   │   ├── 子代理派发统一/           · **派发统一立法档案（2026-11-09，方案.md ★ 已落地）**：四律——一条生成管线（TaskAgentRunner 会话用途退役，仅存内部单发文本变换）/ 一个提示词来源（沉淀纪律住内置可编辑预设 builtin_memory·builtin_memory_global）/ 一套配置面（MEMORY 会话 config = 源会话 copy + preset 钉记忆预设 + localTools=[memory] 可编辑）/ 一个落库口径（普通消息树一轮一条）；真 fork 两形态（branchSession 全量分支含压缩前历史 / forkWindow 窗口拷贝）共用行重铸 id 唯一口径；工具语境从调用身份解析（RunSource.MEMORY + CallMemoryContextResolver）；`任务代理/方案.md` D12 退役、AUTO 任务 = 下一批收编对象
│   │   ├── 流程编排/               · 双执行器之流程图引擎（方案.md：FlowGraph 纯数据资产〔主库 flow 表 payload 单列〕+ 会话级 RunMode FREE/FLOW **显式路由、永不从绑定推导** + FlowEngine 链调度复用内核协作机器；**D13 节点=完整 Agent 协作**〔工具模型自主调、会话勾组门控〕/ **D14 登记簿+宏引用** / **D15 五槽上下文配方**〔Dify 四槽同构+NODE:X 协作历史来源〕；拍板 D1–D15；M0 资产路由 ✅ → M1 引擎闭环 ✅（外部/AppFunctions/headless 路径；UI 主路径分派=M2）→ M2 分支/投影 → M3 并行/环 → **M4 画布已提前落地** ✅；ADK 只参照不引依赖（D10 实测）；待办清单.md = 分家台账 = 全局 #65）
│   │   ├── 工具补全/              · DSH 工具面缺口全量对齐（方案.md：视觉通道+read_image / 子代理控制面+fork / session_search / ask_user+present / job_* 绑作业中心 / skill / web_search 自填端点 / 计划模式 / terminal_*〔唯一归 workenv〕/ MCP 资源 / agent_batch；D1–D14；M0 = #71 M1 地基；台账 = 待办清单.md = #72；方案成稿，零代码）
│   │   ├── 主聊天会话视图/        · 聊天、轨迹、统计与会话工作目录入口
│   │   │   ├── 方案.md            · 字段审计、采集边界、统计口径与验证流程
│   │   │   └── 待办清单.md        · 会话视图实施与验收台账
│   │   ├── 聊天输入区任务栏/      · 待发送、目标与清单的输入区入口
│   │   │   ├── 方案.md            · 单行横滑、单块展开和完成清理
│   │   │   └── 待办清单.md        · 输入区任务栏的实施与验收任务
│   │   ├── 子代理回执批量投递/    · 父会话回执交付、停止恢复与输入区任务栏
│   │   │   ├── 方案.md            · 批量领取、请求组装、消息锚与共享边界设计
│   │   │   └── 待办清单.md        · 调度、发送接线、界面与验收任务
│   │   ├── Markdown正文回归/      · 聊天正文首帧与历史读位修复设计
│   │   │   └── 方案.md            · 发送呈现、解析缓存、分页与跟随的取舍和验收
│   │   ├── 目标续轮/              · 目标域、工具面、续轮驱动器与输入区目标详情的设计和待办
│   │   ├── 工具异步/             · 后台作业、任务清单、定时唤醒与异步子代理
│   │   │   ├── 方案.md           · 异步工具设计
│   │   │   ├── 任务清单工具反馈修订方案.md · Todo 错误反馈、保存说明与验收边界
│   │   │   └── 待办清单.md       · 全局 #50 分家台账
│   │   ├── BrowserUse升级/        · 真浏览器多标签 UI、实测根因修复与统一高/低双层工具集（全局 #121）
│   │   │   ├── 方案.md           · D1–D4 拍板与 M1–M3 分期方案
│   │   │   ├── M3方案.md         · M3 统一 12 工具完整 Schema、架构拆分与 M3-A/B/C 分批计划
│   │   │   └── 待办清单.md       · 全局 #121 分家台账
│   │   ├── 沙箱微应用底座/        · `core:websandbox` 公共沙箱底座、插件独立页与 MCP Apps（全局 #120）
│   │   │   ├── 方案.md           · D1–D8 拍板、隔离红线与 M1–M3 分期设计
│   │   │   └── 待办清单.md       · 全局 #120 分家台账
│   │   ├── 统一异步流水线/        · 三层正交异步架构与 M1–M5 顺序方案
│   │   │   ├── 方案.md           · 驱动源、Run/Job 原语、notify 回执、5 扩展插槽与分期设计
│   │   │   └── 待办清单.md       · 全局 #119 分家台账
│   │   ├── 插件生态/              · 可扩展插件平台（全局 #75）
│   │   │   ├── 方案.md           · Rhino 沙箱、插件管理、安装门与基础平台方案档案
│   │   │   ├── 全域API开放方案.md · 无数据红线三档 Harness 围栏（三级强制二次确认）与四批全域 mio.* API 开放方案
│   │   │   └── 待办清单.md       · 全局 #75 分家台账（含 T11–T14 全域 API 排期）
│   │   ├── 插话轮内注入/           · 立即插话 DSH 语义（方案.md = 2026-11-07 拍板，取代 Agent运行时 11-04 收段语义：步首领取 → finishSegment 落段1 + landSteerSegment 落插话 user 行换锚 → append 进 messages 同轮继续；收口支有插话不收口；PendingInput.parts 全链透传修附件退化；drain 兜底收口瞬窗+排队档〔parts 保真+失败回队〕；四条丢失路径结构性消除；regenerate 刻意回退收段；headless inbox 恒空零影响；已落地：core:agent 14 例 + 全链编译 + lineGate 绿）
│   │   ├── CLI终端/               · 内核的第二个调用方（方案.md = 拍板 D1–D9〔分期 M0 管理面命令引擎 → M1 对话面+快照回滚 → M2 外部进程独立立项〕+ §2 现状核实六条 + §3.3 命令→接口全表；feature:terminal 新模块不依赖 feature:chat；跨面策略走「core:domain 定接口、feature:chat 绑实现」端口模式；回滚 = 快照复用 core:backup 机芯、只回滚本地；待办清单.md = 分家台账 T0–T3 = 全局 #66；方案成稿待拍板，零代码改动）
│   │   ├── MobileUse/ · 手机自动化方案与分家待办。入口为 Auto use 分区下的 Mobile use 工具。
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
│   ├── 聊天附件预览/
│   │   └── 方案.md · 图片裁剪、文件卡片、附件选择与全屏操作方案。
│   └── 语音服务/                   · 云端 TTS / ASR 接入（方案.md = 拍板 D1–D6：单一 feature:voice / 端点由用户自填、无预置厂商清单 / TTS 永不内置本地引擎 / ASR 预留本地模型作为同一页的第二种服务来源、不另开页 / 零隐式注入不进提示词管线 / 录音权限与前台服务后置到录音功能落地那版；§3 分 M1 骨架·M2 接口层·M3+ 播放录音；§4 真机验收清单；全局 #59）
│   └── 网络传输层模块化/           · core:network 四层重构（方案.md = 四层职责 Transport/Codec/Capability/Persistence + 19 文件归属表 + 无中心网关的调用链 + L1/L2/L3 三级扩展模型〔硅基流动/MiniMax/火山 三次演练〕+ B1–B6 批次与验收 + §9 实施记录〔B1–B3 已落地：transport 三件 + 全量迁移 + 双写消除〕；明确排除 RetryPolicy / RequestContext / 全局 provider 层 / 统一响应体生命周期）
│   ├── testcases/                   · 项目测试材料、提示词推算和专项复现入口
│   │   ├── agent-inspector/ · 全仓静态接线与静默缺陷扫描器（scan_mio_wiring.py）及零开销离线 HTML 工作台模板（静态矩阵 + JSONL X 光回放器）
│   │   ├── agent-logic-audit/ · Agent 逻辑协作的独立故障复现、Gradle 运行入口与验证证据
│   │   ├── project-regression/ · 项目修复三组回归报告、历史UI覆盖映射和证据刷新入口
│   │   ├── ui-issues/ · UI 历史映射、Home/选择反例、冷页几何观测与连续性扩展复核材料。
│   │   ├── markdown-upstream-audit/ · Markdown 解析器固定版本对拍、公开样本、文件指纹与补丁覆盖证据。
│   │   ├── local-dependency-audit/ · 本地第三方版本、哈希、源码比较与官方上游身份快照。
│   │   ├── tailwind-upgrade/ · 固定编译器、依赖锁与样式差异复测材料。
│   │   ├── BrowserUse/ · 表单、表格、JSON、嵌套 iframe 验收样例及点击和滚动 DOM 回归
│   │   ├── chat-ime/ · 聊天侧栏隐藏键盘后，同一 Activity 恢复时的 Compose 输入连接与 Android 16 自动显示策略复现
│   │   ├── chat-scroll/ · 聊天手势、长内容跟随、Home 回程大段正文、历史思考展开与工具完成空帧的本地 Compose 测试和报告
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
├── .gitignore                     · 忽略本地构建、Gradle、Kotlin 和 CMake 缓存、签名配置及运行产物。
│
├── build.gradle.kts                · 根构建脚本：plugins 声明 + `lineGate` 任务（行数门机械校验，原始总行数——生产单 .kt >600 硬失败、400–600 提醒；`*Screen.kt` 250–600 提醒；测试源码目录 `.kt` >800 硬失败；扫 app/feature/core 三树跳 build/.gradle；豁免名册 = ops.md §4.1；不挂 check，手跑 `gradlew lineGate`；另注册 `qualityCheck` = lineGate + popoverGate + agentBoundaryGate + 全量 lint + 全量单测） + `popoverGate`（浮层收口门：DropdownMenu 必须与 AppPopover 同文件，core/designsystem/component/ 豁免） + `agentBoundaryGate`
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
│   ├── minechat-release.jks        · 签名密钥库（PKCS12，别名 mio）
│   └── keystore.properties         · release 签名配置（STORE_FILE/STORE_PASSWORD/KEY_ALIAS/KEY_PASSWORD；缺失时回退 debug 签名）
