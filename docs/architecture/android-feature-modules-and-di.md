# Android 应用壳、共享客户端组件与 25 个自治业务模块（按功能文件簇映射）

> **状态**：CANONICAL · **最后核对**：2026-12-20 · **覆盖范围**：Android（`app/`、`client/*`、`feature/*`、`platform/android/*`）

本文按**功能文件簇**映射 Android 端应用壳（`:app`）、10 个共享客户端基础模块（`:client:*`）、6 个 Android 宿主机原生插头（`:platform:android:*`）以及 25 个完全解耦的业务功能模块（`:feature:*`）的文件组织与依赖红线；JNI 桥接与 `core:remote` 同步协议详见 [android-jni-and-client-remote.md](android-jni-and-client-remote.md)，主聊天渲染管线详见 [chat-render-and-turn-ui.md](chat-render-and-turn-ui.md)。

---

## 1. `:app` 宿主外壳功能文件簇（`app/src/main/java/com/mine/mio/`）

| 文件簇 | 核心文件 | 职责与不变量 |
|---|---|---|
| **启动与生命周期簇** | [MioApp.kt](../../app/src/main/java/com/mine/mio/MioApp.kt) · [MainActivity.kt](../../app/src/main/java/com/mine/mio/MainActivity.kt) | 单进程冷启预挂回环或远端 SWR 句柄、首帧 `reportFullyDrawn` 同步、`onTrimMemory` 分级转发 Rust 与 Coil、`MineLog` 经有界 `Channel` 异步落盘（零主线程 StrictMode 磁盘写）；`MainActivity` 统一处理 `mio://chat/{sid}` / `mio://mcp-oauth/callback` 深链与 `SafeAndroidUriHandler` 协议白名单。 |
| **Koin 依赖注入簇** | `di/{AppModules,AgentRuntimeModule,BackendRouterModule,ClientStorageModule,MioClientBindings,EncryptedServerNodeStore,AndroidKeystoreCipher,AndroidDaylight,SpeechSoundCacheImpl}.kt` | 装配纯 Rust 单核运行态、`BackendRouter` 多节点热切、硬件 Keystore 凭据存储与客户端本地 DataStore。 |
| **本机 Rust 服务托管簇** | `server/{LocalNodeServerControllerImpl,LocalNodeServerConfigStore,AndroidProotSandboxResolver}.kt` | 主进程启动/热重载 `libmio_ffi.so`（支持 `127.0.0.1:0` 与局域网 `0.0.0.0:<port>` 失败自动回滚、单调时钟 `System.nanoTime()` 超时检测与协程取消重抛）。 |
| **Navigation 3 路由汇总簇** | `navigation/{AppNavHost,AppNavDisplay,AppSnackbarRoot,NavContentKeys,NavForegroundDecorator,NavTransitions,SelectionRepair,*NavEntries}.kt` | 汇总 25 个 feature 自持的 `@Serializable NavKey` 路由；全局单点 `AppSnackbarRoot` 与页面级浮层装饰器；`SelectionRepair` 自愈悬空助手选中态。 |
| **后台保活、唤醒与实时通知簇** | `infra/{MioDaemonService,DaemonWatchdog,AutomationWakeup,CrashGuard,KeepAliveControlImpl,SystemPermissionGatewayImpl}.kt` · `notify/{AgentLiveUpdateCoordinator,AgentLiveUpdateRenderer,AgentLiveUpdateState,AgentLiveUpdateActionReceiver,AgentLiveUpdateAvatarCache}.kt` | 局域网暴露或后台插件运行期自动同步前台保活服务；自动化闹钟唤醒本机 Rust 内核；Android 实时通知/流体云卡片渲染。 |
| **系统级助手入口簇** | `appfunctions/BaseMioKernelService.kt` · `assist/MioVoiceInteractionService.kt` | 系统 AppFunctions 与语音交互服务入口。 |

---

## 2. 10 个共享客户端基础模块（`client/*`）

受 `./gradlew architectureBoundaryGate` 保护，`core/*` 严禁依赖 `client/*`，而 `feature/*` 通过最小必要依赖复用以下共享模块：

| 模块 | 职责定位 |
|---|---|
| `client/designsystem` | 三层正交表面引擎（骨相 × 面料 × 色彩）、统一 `SettingsPage` / `SettingsTabsPage` / `EntityCard` / `EmptyStateHint` / `AppPopover` / 通用弹窗与底抽屉原语、`AppIcons` 矢量图标、`Dimens`、`Modifier.pressScale` 与 `LocalReducedMotion`。 |
| `client/contentui` | 高性能 Compose Markdown/公式/表格/代码渲染组件库（5 段合批 `SettledProseRun`、视口裁剪 `SettledProseViewportCullNode` / `TableViewportCullNode`、树状数组虚拟化 `VirtualizedMarkdownColumn`）。 |
| `client/renderengine` | 无 UI 依赖的 Markdown AST 与块级切分引擎（供 `contentui` 与 `feature/chat` 共享）。 |
| `client/highlight` | 多语言源码词法高亮引擎（供代码块与内置文件阅读器共用）。 |
| `client/datastore` | Android 本机客户端 UI 偏好、主题、同步冷启防闪镜像（仅存客户端本机偏好，绝不存业务真相）。 |
| `client/editor` | 通用全屏/大文本源码与提示词编辑器组件。 |
| `client/comfyeditor` | ComfyUI 工作流节点参数可视化编辑器（SAF 工作流与图片参数均走 `Dispatchers.IO` + `readStreamBounded` 封顶读入）。 |
| `client/mediaview` | 媒体大图灯箱、手势缩放与视频预览视图（SAF 恢复原图走 `readStreamBounded` 20 MiB 上限）。 |
| `client/pets-core` | 桌宠帧动画包解析、安全流式校验与状态机内核。 |
| `client/websandbox` | 受控安全 WebView 沙箱容器（供 MCP Apps / A2UI / 富内容安全承载，`SandboxWebViewClient` 失败关闭拦截回环/私网/IMDS/NAT64 `64:ff9b::/96` & `64:ff9b:1::/48`/6to4 `2002::/16` 与恶意协议）。 |

---

## 3. 6 个 Android 原生宿主机插头（`platform/android/*`）

全部经 `AndroidRustHostBridge` 在主进程同内存空间直通 `mio-platform-android`：
- **`platform/android/rustcore`**：`libmio_ffi.so` JNI 绑定（`MioRustNative`、`RustEmbeddedRuntime`）与 7 域反向桥接（`AndroidRustHostBridge`、`AndroidBrowserHostBridge`、`AndroidHostFsBridge`、`AndroidLinuxEnvBridge`、`AndroidProotSandboxBridge`、`AndroidMediaAndToolsHostBridge`、`AndroidKeystoreProtector`）。
- **`platform/android/browser`**：多标签嵌入式 WebView 浏览器后端、隔离世界与 Chromium 77 兼容主世界双模桥（`BrowserSession`、`BrowserBridge`、`BrowserSessionCoordinator`）。
- **`platform/android/mobile`**：无障碍 UI 树、手势操控、Shizuku ADB 与独立 VirtualDisplay 控制（`AndroidDeviceBackend`、`VirtualDisplayController`、`MobileBridge`）。
- **`platform/android/workenv-android`**：PRoot Linux 容器支持、Root 持久 `su -mm` 与 Shizuku 跨 UID 透明文件桥（`AndroidPrivilegedFileBridge` 含词法归一化系统根保护 `normalizeProtectedPath`）。
- **`platform/android/tools-android`**：脱屏 WebView 网页抓取（`WebGrabSession`）、Google Lens 本地图识别（`GoogleLensSession`）与原生媒体编解码探测。
- **`platform/android/audio`**：麦克风 WAV 录音（`AudioRecorder`，5 分钟 `MaxPcmBytes` 上限 + `NonCancellable` 硬件释放）与分段/流式 TTS 播放器（`TtsPlaybackController`）。

---

## 4. 25 个自治业务功能模块（`feature/*`）

所有 `feature/*` 严格遵循「禁互依赖、禁依赖 `:app`、每模块自持 `NavKey` 路由、四件套（Screen/UiState/ViewModel/component）」红线；所有 SAF 文件读取/拷贝统一经 `core/model` 的 [BoundedStreamReader.kt](../../core/model/src/main/java/com/mine/mio/core/model/BoundedStreamReader.kt)（`readStreamBounded` / `copyStreamBoundedToFile` / `sanitizeSingleFileName`）在 `Dispatchers.IO` 原子执行，全部 ViewModel 协程统一重抛 `CancellationException` 并在切换实体时即时清态：

| 业务领域 | 模块清单 | 核心职责 |
|---|---|---|
| **主对话与浏览** | `chat` · `home` · `browser` | 主聊天流、回合气泡、Muse 底抽屉、子代理/后台中心与内置文件阅读（`chat`）；主页用量统计仪表盘（`home`）；嵌入式浏览器可视化接管页（`browser`）。 |
| **渠道与多模态配置** | `provider` · `imagegen` · `videogen` · `voice` · `creation` | LLM 提供商与模型库（`provider`）；生图/ComfyUI 渠道（`imagegen`）；视频渠道（`videogen`）；ASR/TTS 语音档案与复刻（`voice`）；图库与视频创作工作台（`creation`）。 |
| **助手与提示词** | `assistant` · `preset` · `regex` · `globalconfig` · `userprofile` | 助手管理与多开场白（`assistant`）；提示词预设与条目编排（`preset`）；显示正则与分组（`regex`）；全局 Agent 默认配置（`globalconfig`）；用户资料与头像（`userprofile`）。 |
| **工具、扩展与工作环境** | `tools` · `skill` · `workenv` · `automation` | 本地工具目录、MCP 服务与 OAuth、插件安装/管理（`tools`）；统一技能管理页（`skill`）；工作区容器、特权档位与文件管理（`workenv`）；Cron 自动化任务（`automation`）。 |
| **知识、记忆与个性** | `knowledge` · `memory` · `pets` · `settings` | RAG 知识库管理与检索测试（`knowledge`）；长期记忆查看与提取设置（`memory`）；桌宠包与悬浮窗配置（`pets`）；外观主题、配色/表面材质与节点管理（`settings`）。 |
| **数据与诊断运维** | `datamanage` · `datadetails` · `logcat` · `netcapture` | ZIP 备份恢复、媒体清理与 R2 配置（`datamanage`）；用量与存储明细（`datadetails`）；应用内日志与崩溃兜底页（`logcat`）；全链路 HTTP 网络抓包与 JSON 树检查（`netcapture`）。 |

---

## 5. 大型业务模块内部子功能文件簇明细

对文件数最多的 4 个自治业务模块（`feature/settings`、`feature/tools`、`feature/pets`、`feature/automation`；`feature/chat` 另见 [chat-render-and-turn-ui.md](chat-render-and-turn-ui.md)），按共享前缀与功能职责拆解其内部文件簇：

### 5.1 `feature/settings`（外观、节点、权限与偏好，67 文件）
| 子功能文件簇 | 成员文件 | 职责与不变量 |
|---|---|---|
| **设置首页与二级分组簇** | `Settings{Screen,UiState,ViewModel}.kt` · `ProviderHubScreen.kt` · `component/{SettingsGroups,SettingsServiceGroup,SettingsUserHeader,AssistantHeaderChip}.kt` | 设置主入口、模型/媒体渠道总览与用户头卡；节点切换后同步刷新本机/远端能力项。 |
| **偏好子页簇** | `SettingsPreferencesScreen.kt` · `Preference{General,Chat,Layout,Visual,Debug}Screen.kt` · `component/{PreferenceChatGroups,PreferenceVisualGroups,PreferencePlaceholder,SidebarModeChip,SlideSelectChip,VisualStyleSection,StyleKitWireframeCard}.kt` | 聊天/布局/视觉/调试偏好分屏，所有设置页严格复用 `client:designsystem` `SettingsPage` 骨架。 |
| **主题与配色编辑器簇** | `SettingsTheme{Config,Create,Edit}Screen.kt` · `SettingsTheme{Create,Edit}{UiState,ViewModel}.kt` · `component/{ThemeColorPickerControls,ThemeColorPickerPanel,ThemeCreateModeDialog,ThemeCreateWidgets,ThemeEditorPreview,ThemeListColors,ThemePaletteGrid,ThemePaletteGroups,ThemePresetSection,ThemeSchemeSettings,ThemeSlotColorSheet,ThemeSlotHex,ThemeVariantSelector,CustomThemeSection,PresetThemeButton,ColorModeChip,ColorModeIcon}.kt` | 三层表面体系（骨相/面料/色彩）预设切换与自定义色槽编辑；色值字面量仅允许出现在取色面板内部。 |
| **字体与背景资源簇** | `SettingsFont{Config,Create}Screen.kt` · `FontFileStore.kt` · `component/{CustomFontList,FontGroupEditorFields,PresetFontButton}.kt` · `SettingsBackgroundScreen.kt` · `component/BackgroundGalleryComponents.kt` | 自定义字体与背景图导入，统一走 `Dispatchers.IO` + `readStreamBounded` 封顶读入，绝不主线程解码。 |
| **节点、权限与媒体存储簇** | `ServerNodes{Screen,UiState,ViewModel}.kt` · `component/{ServerNodeCard,ServerNodeEditorDialog,LocalNodeServerCard}.kt` · `Permissions{Screen,UiState,ViewModel}.kt` · `component/PermissionSections.kt` · `MediaSettingsScreen.kt` · `R2MediaSettings.kt` · `{di/SettingsModule,navigation/SettingsRoute}.kt` | 远端节点增删改测连、本机局域网暴露开关、Android 系统权限状态页与 R2 对象存储凭据配置。 |

### 5.2 `feature/tools`（本地工具、MCP、插件与会话工具绑定，56 文件）
| 子功能文件簇 | 成员文件 | 职责与不变量 |
|---|---|---|
| **工具总入口与本地工具簇** | `ToolsHubScreen.kt` · `LocalTools{Content,ViewModel,DetailScreen,DetailViewModel}.kt` · `LocalToolSection.kt` · `ToolToggleSections.kt` · `component/ToolDescriptionCard.kt` | 三段式总览（本地工具 / MCP / 插件），与 `feature/skill` 严格分界；本地工具按节点能力动态显隐。 |
| **垂直工具设置簇** | `WebSearch{List,Settings,Tools}Screen.kt` · `WebSearch{List,Settings}ViewModel.kt` · `WebSearchSettingsUiState.kt` · `VercelSettings{Screen,UiState,ViewModel}.kt` · `MobileSettings{Screen,ViewModel}.kt` · `HanimeSettings{Screen,ViewModel}.kt` | 联网搜索渠道、Vercel 部署凭据、手机无障碍操控与垂直工具设置页。 |
| **MCP 服务与 OAuth 簇** | `McpServers{Content,ViewModel}.kt` · `McpServerDetail{Screen,UiState,ViewModel}.kt` · `component/{McpHeadersSection,McpServerConfigContent,McpServerEditorDialog,McpServerExtrasContent,McpServerToolsContent,McpStatusIcon}.kt` | MCP 服务增删、请求头与 OAuth 鉴权回调、工具清单实时探活；内置/MCP 扩展均提供标准操作入口。 |
| **插件安装与沙箱 UI 簇** | `Plugin{Content,ViewModel,DetailScreen,DetailViewModel,ImportHost,InstallDialog,UiScreen}.kt` · `component/{PluginInfoSection,PluginRuntimeStatusSection,PluginSettingsSection,PluginUiSandboxBody,PluginUiSection}.kt` | Agent Plugins 1.0.0 导入/启停/配置/日志，插件自带前端统一承载于 `client:websandbox` 受控容器，零原位 Raw `ListItem`。 |
| **会话/任务工具与资源绑定簇** | `SessionLocalToolsViewModel.kt` · `SessionToolBindings.kt` · `SessionToolsBodies.kt` · `TaskToolsBody.kt` · `ToolResourceBindingRows.kt` · `AdvancedProfileBinding.kt` · `VideoProfileBinding.kt` · `component/{KnowledgeBindDialog,WorkEnvBindDialog,WorkspaceSourcesDialog}.kt` · `{di/ToolsModule,navigation/ToolsRoute}.kt` | 会话草稿/自动化任务维度的工具开关与知识库/工作区/生图/视频资源挂载绑定。 |

### 5.3 `feature/pets`（桌宠包、状态机、应用内层与系统悬浮窗，46 文件）
| 子功能文件簇 | 成员文件 | 职责与不变量 |
|---|---|---|
| **主页与交互卡片簇** | `Pets{Route,Screen,UiState}.kt` · `Pet{Configuration,Interaction,ProcessSessions,TaskTrace,Tasks}.kt` · `component/{PetInteractionCards,PetShortcuts,PetTaskCard,PetTaskTraceCard,PetVoiceCard}.kt` · `settings/PetSettingsDestination.kt` | 桌宠任务进度、语音播报、快捷动作与过程追踪面板；依赖本机 `shellCapabilities` 而非远端节点能力。 |
| **配置与模型包管理簇** | `config/Pet{ConfigRoute,ConfigScreen,ConfigViewModel,SpeechSection}.kt` · `models/Pet{ModelsRoute,ModelsScreen,ModelsViewModel,PackActionsSheet}.kt` · `pack/{BuiltInMioPack,BuiltInSpritePack,PetPackLoader,PetPackStore}.kt` | 桌宠语音/行为配置与 ZIP 精灵包导入导出；包加载复用 `client:pets-core` 安全上限校验。 |
| **运行时与应用内浮层簇** | `runtime/{PetRuntime,PetHostMode,PetForegroundTracker,PetPositionStore}.kt` · `engine/PetSpriteView.kt` · `inapp/{InAppPetOverlay,InAppPetSurface,InAppPetControls}.kt` · `di/PetsModule.kt` | 单例运行时状态机、前后台宿主模式自动切换与帧精灵绘制。 |
| **系统级悬浮窗簇** | `overlay/{PetOverlayService,PetOverlayController,PetOverlayWindow,PetOverlayCardWindow,PetOverlayBadge,PetOverlayControls,PetOverlayDisplay,PetOverlayIme,PetOverlayOwners,PetOverlayPlacement,PetPanelActivity}.kt` | `SYSTEM_ALERT_WINDOW` 跨应用悬浮窗、IME 避让、吸附定位与透明面板 Activity，释放期强制注销窗口防泄漏。 |

### 5.4 `feature/automation`（自动化任务、触发器与范围绑定，31 文件）
| 子功能文件簇 | 成员文件 | 职责与不变量 |
|---|---|---|
| **任务列表与详情簇** | `Automation{Screen,ViewModel,TaskDetail,TaskViewModel,Summary}.kt` · `component/{AutomationListContent,AutomationExecutionSection}.kt` | 自动化任务总览、手动立即触发、运行历史与执行状态展示。 |
| **编辑器与配方配置簇** | `Automation{TaskEditor,EditorViewModel,EditorFields,EditorTriggerSections,ConfigSections,RecipeFields}.kt` · `Automation{CronPreview,SchedulePickers}.kt` | 任务提示词/模型/执行模式/Cron 表达式实时预览与时间选择器，禁止裸文本拼接 Cron。 |
| **触发器管理簇** | `AutomationTrigger{Card,Dialogs,Form}.kt` | 定时（Cron/Interval）与事件触发器增删改卡片与校验表单。 |
| **作用域与工具绑定簇** | `Automation{BindingsScreen,BindingsUiState,BindingsViewModel,ScopePickerScreen,ScopePickerUiState,ScopePickerViewModel,ScopeUiState,DraftToolsScreen,ToolsScreen}.kt` · `component/{AutomationBindingRows,AutomationScopeSection}.kt` · `{di/AutomationFeatureModule,navigation/AutomationRoute}.kt` | 任务关联会话/工作区/工具集与知识库边界配置，切节点自动清空草稿。 |
