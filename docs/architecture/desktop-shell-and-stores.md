# 桌面端外壳、Zustand 状态簇与 21 项架构门禁（按功能文件簇映射）

> **状态**：CANONICAL · **最后核对**：2026-12-20 · **覆盖范围**：Desktop / Web（`desktop/src/`、`desktop/src-tauri/`、`desktop/scripts/`）

本文按**功能文件簇**映射桌面与 Web 共享前端（Tauri 2 + React + TypeScript）的外壳层、Zustand 状态域、16 个独立业务特征目录及 Tauri Rust Sidecar 宿主层的职责边界与机械门禁；协议传输细节见 [android-jni-and-client-remote.md](android-jni-and-client-remote.md)，设计令牌与外观合成见 [appearance-shell-and-web-auth.md](appearance-shell-and-web-auth.md)。

---

## 1. 分层与单向依赖地图

```text
desktop/src-tauri/        (Tauri 2 原生宿主：Sidecar RAII 托管、便携模式、系统托盘与桌宠透明窗)
        ▲ invoke / Tauri Events（可选，Web 浏览器部署时自动降级跳过）
desktop/src/shell/        (双端外壳：AppShell / DesktopFolderFrame / MobileShellFrame / SettingsPage / AuthLockGate)
        │
desktop/src/features/*    (16 个自治业务域，严禁 features/<A> 直接 import features/<B>)
        │
desktop/src/store/*       (按领域拆分的 Zustand 状态簇，严禁整库订阅)
        │
desktop/src/api/*         (唯一后端传输门面 HttpTransport + HttpMioClient + 能力/协议类型)
        │
desktop/src/shared/*      (跨业务纯工具/校验/渲染/语音/媒体，严禁反向依赖 shell 或 features)
        │
desktop/src/designsystem/ (纯 UI 原语与令牌系统，零业务/Store 依赖)
```

---

## 2. 功能文件簇明细

### 2.1 Tauri 原生宿主与 Sidecar 托管簇（`desktop/src-tauri/src/`）
- **[sidecar.rs](../../desktop/src-tauri/src/sidecar.rs)**：管理随包运行的 `mio-server-rs` 进程生命周期。
  - **关键不变量**：随机 64 位十六进制 Token 仅通过环境变量 `MIO_SERVER_TOKEN` 传入（绝不进命令行）；`ChildKillGuard` RAII 守卫确保任何握手超时、错误或并发 `stop()`/`shutdown()` 必杀必回收子进程；`read_lossy_line_bounded` 对 `stdout`/`stderr` 按上限宽容排空防 UTF-8 崩断与管道死锁；支持 `portable.flag` / `data/` 绿色便携数据目录。
- **[lib.rs](../../desktop/src-tauri/src/lib.rs)**：Tauri 命令注册、窗口状态、系统托盘与独立透明桌宠覆盖窗桥接。

### 2.2 外壳与双端响应路由簇（`desktop/src/shell/`）
- **[AppShell.tsx](../../desktop/src/shell/AppShell.tsx)** + **[ShellFrameHost.tsx](../../desktop/src/shell/ShellFrameHost.tsx)** + **[useWindowTier.ts](../../desktop/src/shell/useWindowTier.ts)** + **[useDesktopWindowChrome.ts](../../desktop/src/shell/useDesktopWindowChrome.ts)** + **[ClippedCanvasBackdrop.tsx](../../desktop/src/shell/ClippedCanvasBackdrop.tsx)**：按窗口宽度断点自动切换桌面端文件夹式框架（[DesktopFolderFrame.tsx](../../desktop/src/shell/DesktopFolderFrame.tsx)）与窄屏移动框架（[MobileShellFrame.tsx](../../desktop/src/shell/MobileShellFrame.tsx)），并由 [routeRegistry.ts](../../desktop/src/shell/routeRegistry.ts) 维护统一路由登记表。
- **[SettingsPage.tsx](../../desktop/src/shell/SettingsPage.tsx)** + **[SettingsTreeNav.tsx](../../desktop/src/shell/SettingsTreeNav.tsx)**：设置页统一主从导航树（支持收折为极简图标窄条、键盘快捷键与两层深链，受 `settingsTreeDepthLeaks=0` 与 `settingsModalLeaks=0` 门禁保护）。
- **[AuthLockGate.tsx](../../desktop/src/shell/AuthLockGate.tsx)**：外置 Web 托管专用锁屏闸门，未登录阻断主壳挂载并响应传输层 `401` 自动回锁清态。

### 2.3 Zustand 状态管理文件簇（`desktop/src/store/`）
- **主聊天状态簇（16 文件协作）**：[chatStore.ts](../../desktop/src/store/chatStore.ts)（主入口）、[chatStateTypes.ts](../../desktop/src/store/chatStateTypes.ts)、[chatSessionActions.ts](../../desktop/src/store/chatSessionActions.ts)、[chatSessionConfigActions.ts](../../desktop/src/store/chatSessionConfigActions.ts)、[chatSessionManageActions.ts](../../desktop/src/store/chatSessionManageActions.ts)、[chatWorkspaceActions.ts](../../desktop/src/store/chatWorkspaceActions.ts)、[chatMessageActions.ts](../../desktop/src/store/chatMessageActions.ts)、[chatTimelineActions.ts](../../desktop/src/store/chatTimelineActions.ts)、[chatTimelineMerge.ts](../../desktop/src/store/chatTimelineMerge.ts)、[chatPendingActions.ts](../../desktop/src/store/chatPendingActions.ts)、[chatServerEvents.ts](../../desktop/src/store/chatServerEvents.ts)、[chatEventHelpers.ts](../../desktop/src/store/chatEventHelpers.ts)、[chatModelHelpers.ts](../../desktop/src/store/chatModelHelpers.ts)、[chatSnapshotSync.ts](../../desktop/src/store/chatSnapshotSync.ts)、[chatStreamLifecycle.ts](../../desktop/src/store/chatStreamLifecycle.ts)、[chatSyncGuards.ts](../../desktop/src/store/chatSyncGuards.ts)。
  - **关键不变量**：按会话维护 5 域单调版本号防慢 HTTP 快照覆写新鲜 SSE；三层配置草稿严格按 `(nodeId, workspaceId)` 隔离；切节点必经 [nodeScopeReset.ts](../../desktop/src/store/nodeScopeReset.ts) + [epochGuard.ts](../../desktop/src/store/epochGuard.ts) 同步清零并作废在飞回调。
- **节点、导航与鉴权簇**：[nodeStore.ts](../../desktop/src/store/nodeStore.ts)、[navStore.ts](../../desktop/src/store/navStore.ts)、[layoutStore.ts](../../desktop/src/store/layoutStore.ts)、[webAuthStore.ts](../../desktop/src/store/webAuthStore.ts)（所有异步 `bootstrap`/`unlock`/`lockNow` 均带 `try/catch` 错误回落防状态卡死）、[safeStorage.ts](../../desktop/src/store/safeStorage.ts)（全 `desktop/src/` 唯一受保护 `localStorage` 读写入口，隐私模式/配额满优雅降级内存态）。
- **外观与持久化簇**：[themeStore.ts](../../desktop/src/store/themeStore.ts)、[preferencesStore.ts](../../desktop/src/store/preferencesStore.ts)、[wallpaperStorage.ts](../../desktop/src/store/wallpaperStorage.ts)（IndexedDB 句柄一律 `try/finally { db.close(); }`）。
- **可观测与有界缓存簇**：[flowTapStore.ts](../../desktop/src/store/flowTapStore.ts) + [flowTapReducer.ts](../../desktop/src/store/flowTapReducer.ts)（`MAX_STREAM_SAMPLE_FLOWS = 64`、`MAX_PENDING_FLOW_SIGNALS = 2048` 防后台标签 rAF 节流 OOM）、[observerStore.ts](../../desktop/src/store/observerStore.ts) + [observerProjector.ts](../../desktop/src/store/observerProjector.ts) + [observerTypes.ts](../../desktop/src/store/observerTypes.ts)（`bySession` 按 `32` 会话 LRU 封顶）、[chatStreamLifecycle.ts](../../desktop/src/store/chatStreamLifecycle.ts)（`lastTerminalBySession`/`pendingErrorBySession` 按 `256` 会话封顶）、[pageCacheStore.ts](../../desktop/src/store/pageCacheStore.ts)（会话日志与子代理缓存按 16 会话 LRU 封顶）、[petStore.ts](../../desktop/src/store/petStore.ts)。
- **API 客户端与强类型线契约簇（`desktop/src/api/`）**：[mioClient.ts](../../desktop/src/api/mioClient.ts) + [httpErrorParser.ts](../../desktop/src/api/httpErrorParser.ts) + [socketContract.ts](../../desktop/src/api/socketContract.ts) + [capabilities.ts](../../desktop/src/api/capabilities.ts) + [pluginAdapter.ts](../../desktop/src/api/pluginAdapter.ts) + 类型分域（[types.ts](../../desktop/src/api/types.ts) · [configTypes.ts](../../desktop/src/api/configTypes.ts) · [runtimeTypes.ts](../../desktop/src/api/runtimeTypes.ts) · [creationTypes.ts](../../desktop/src/api/creationTypes.ts) · [flowTypes.ts](../../desktop/src/api/flowTypes.ts) · [usageTypes.ts](../../desktop/src/api/usageTypes.ts) · Rust 自动生成单源 [mioModel.generated.ts](../../desktop/src/api/generated/mioModel.generated.ts)）。

### 2.4 16 个自治业务特征目录（`desktop/src/features/`）
- **核心对话与创作**：`chat/`（主聊天舞台、回合分组、滚动引擎、A2UI/MCP App 卡片、侧边栏与输入区）、`creation/`（图片/视频/ComfyUI 创作台）、`home/`（仪表盘趋势图与活跃日统计）。
- **配置与生态**：`provider/`（LLM/图像/视频/语音渠道，通用提供商状态抽离为 [useProvidersSection.ts](../../desktop/src/features/provider/useProvidersSection.ts)）、`assistant/`（助手与多开场白）、`prompts/`（预设编辑器与显示正则）、`tools/`（本地工具目录 [LocalToolsCatalogPanel.tsx](../../desktop/src/features/tools/LocalToolsCatalogPanel.tsx)、MCP 服务与 OAuth、插件管理与沙箱 [PluginUiPanel.tsx](../../desktop/src/features/tools/PluginUiPanel.tsx) / [PluginConfigPanel.tsx](../../desktop/src/features/tools/PluginConfigPanel.tsx)、联网搜索）、`skill/`（统一技能工作台）、`workenv/`（工作区容器与宿主机文件浏览）。
  - **多节点凭据与状态隔离不变量**：所有读写远端节点凭据/配置的面板（提供商、工具密钥、插件配置、会话记忆/自动化/绑定/快照/轨迹、工作区钩子审核条、ComfyUI 校验卡片、用户资料弹窗等）统一经 [useClientScope.ts](../../desktop/src/shared/hooks/useClientScope.ts) 守卫在飞请求，切换 `client` 时同步清空旧节点草稿与 API Key/Cookie/Token，杜绝慢响应回写或跨节点串存。
- **记忆、知识、自动化与运维**：`knowledge/`（RAG 知识库与检索测试）、`memory/`（长期记忆文件与提取）、`automation/`（Cron 与自动化任务）、`pets/`（应用内桌宠与独立悬浮窗）、`data/`（媒体图库、备份恢复与存储清理）、`debug/`（网络抓包与日志）、`settings/`（通用/全局配置、节点管理与用户资料）。

### 2.5 `desktop/src/features/chat/` 主聊天功能文件簇（59 文件）
| 子功能文件簇 | 成员文件 | 职责与不变量 |
|---|---|---|
| **舞台协调与顶栏簇** | `ChatPage.tsx` · `ChatTopBarActions.tsx` · `ChatColumnResizeHandles.tsx` · `WorkspaceHooksBanner.tsx` · `useDisplayRegexScripts.ts` | 主聊天页布局装配、左右栏拖拽宽度、工作区钩子审核条与显示正则缓存；切节点自动重置在飞查询。 |
| **侧边栏与工作区簇** | `sidebar/{ChatSidebar,SidebarUserMenu,UserProfileModal,WorkspaceSwitcherBar,sidebarTimeline}.ts(x)` | 会话时间轴分组、工作区切换与头像上传（>256 KB 非 GIF 自动 Canvas 缩放到 `256×256` JPEG 并带跨节点防串写守卫）、用户资料编辑。 |
| **输入区与会话配置簇** | `composer/{ComposerBar,ComposerAttachMenu,ChatInteractionDock,ChatStatusStrip,ComposerModelPopover,ConfigBoxPopover,InAppFilesModal,SessionViewPopover,composerAttachments,useAutoResizeTextarea}.ts(x)` · `composer/sessionConfig/{SessionConfigModal,SessionAutomationTab,SessionBindingTab,SessionCompressTab,SessionMemoryTab,SessionToolsTab}.tsx` | 附件上传（40 MiB `MAX_ATTACHMENT_UPLOAD_BYTES` 预检 + 图片宽高 >0 校验）、语音录制（切节点立即中止防跨节点写入）、模型/配置弹窗、文件浏览与会话级 5 域配置（全员接入 `useClientScope`）。 |
| **时间轴、气泡与滚动引擎簇** | `timeline/{MessageTimeline,MessageBubble,UserMessageBubble,MessageAttachmentView,MessageStatsLine,ProcessFoldRow,EventTriggerCard,McpAppCard,WebSearchReportCard,ListAnchorContext,chatScrollEngine,messageBubbleHelpers,topStageAnchor,turnGrouping,useTimelineScroll}.ts(x)` | 严格按回合分组（一轮单头、每条正文独立气泡）、工具/思考过程可折叠行、A2UI / MCP App 沙箱卡片与零抖动锚定滚动引擎（受 `scrollJankLeaks=0` 保护）。 |
| **后台任务与检查点簇** | `background/{BackgroundCenterPopover,BackgroundJobCard,SessionCheckpointsDialog}.tsx` | 子代理/后台任务中心与会话时光机检查点查看/回滚弹窗。 |
| **可观测与实时流视图簇** | `views/{SessionObserverView,ObserverNodeInspector,SessionStatsView,SessionTraceView,LegacyObserverV1View,LiveFlowBoard,LiveFlowBottomBar,LiveFlowCard,LiveFlowHud,LiveFlowInspector,flowMeta,flowPatchbayLayout,flowPatchbayRouter,traceModel}.ts(x)` · `views/liveFlow.css` | 会话执行轨迹树、Token/延迟统计与实时 Patchbay 节点连线视图，严格消费有界 `observerStore`/`flowTapStore` 切片。 |

### 2.6 其余 15 个业务域、`designsystem/` 与 `shared/` 功能文件簇
| 功能域 / 共享簇 | 文件数 | 核心文件落点 | 职责与关键不变量 |
|---|---:|---|---|
| **渠道与多模态配置簇 (`features/provider/`)** | 14 | `ProviderHubSection.tsx` · `ProvidersSection.tsx` · `useProvidersSection.ts` · `ProviderConfigForm.tsx` · `ProviderModelsTab.tsx` · `ModelEditorPanel.tsx` · `ModelThinkingEditor.tsx` · `ImageProvidersSection.tsx` · `VideoProvidersSection.tsx` · `ComfyWorkflowFieldset.tsx` · `VoiceProvidersSection.tsx` · `VoiceGeminiPanel.tsx` · `providerModelHelpers.ts` · `providerTemplates.ts` | 通用 LLM / 生图 / ComfyUI / 视频 / 语音渠道全量 CRUD、模型思考方言编辑器与在线连通性测活；统一走 `useClientScope` 隔离多节点 API Key。 |
| **工具、MCP 与插件簇 (`features/tools/`)** | 15 | `ToolsHubSection.tsx` · `LocalToolsCatalogPanel.tsx` · `McpServersPanel.tsx` · `McpServerConfigForm.tsx` · `McpToolsTab.tsx` · `McpSkillsTab.tsx` · `McpExtrasTabs.tsx` · `McpOAuthPanel.tsx` · `PluginsSection.tsx` · `PluginStagePreviewCard.tsx` · `PluginConfigPanel.tsx` · `PluginUiPanel.tsx` · `WebSearchPanel.tsx` · `WebSearchTestTab.tsx` · `webSearchModel.ts` | 本地工具目录、MCP 服务/OAuth/Skill-over-MCP、插件安装与 iframe 沙箱（`useLayoutEffect` 同步挂监听 + 资源打包中止守卫）及联网搜索；外链严格校验 `https?://`。 |
| **设置、外观与节点簇 (`features/settings/`)** | 12 | `GlobalConfigSection.tsx` · `GlobalConfigRuntimeCards.tsx` · `NodesSection.tsx` · `PreferencesSection.tsx` · `Preference{Visual,Font,Other}Panels.tsx` · `Preference{UiStyle,Color,Background}Card.tsx` · `{Theme,Ink}SwatchCard.tsx` | 全局 Agent 默认配置（切节点取消防抖 PUT）、多节点管理（`validateHttpUrl`）、外观三层引擎与壁纸/字体设置。 |
| **桌宠与悬浮窗簇 (`features/pets/`)** | 11 | `PetsPage.tsx` · `InAppPetHost.tsx` · `PetOverlayWindowApp.tsx` · `PetCanvasStage.tsx` · `PetQuickPanels.tsx` · `usePetAgentRuntime.ts` · `core/{builtInMioPack,builtInSpritePack,petBehaviorEngine,petPackSpec,petPackStorage}.ts` | 应用内桌宠层与 Tauri 透明悬浮窗、行为状态机、精灵包 IndexedDB 持久化（带 `onabort`/`onblocked` 与体积预检）。 |
| **创作、首页、提示词与知识簇** | 21 | `creation/{CreationPage,CreationGallery,ImageComposerCard,VideoComposerCard,ComfyArgsForm,comfyFormUtils,creationStore}.ts(x)` · `home/{HomePage,HomeTrendChart,HomeBreakdownCard,homeMetrics,clientActivity}.ts(x)` · `prompts/{PromptsSection,PresetEditorPanel,RegexEditorPanel,RegexGroupsCard,PromptsConfirmDialogs}.tsx` · `knowledge/{KnowledgeSection,KnowledgeConfigForm,KnowledgeDocsTab,KnowledgeConfirmDialogs}.tsx` | 图库/视频创作工作台（`blobUrls` LRU 封顶 + `URL.revokeObjectURL`）、用量仪表盘、预设与显示正则编辑器、RAG 知识库文档管理（40 MiB 上传预检）。 |
| **自治小业务域簇** | 19 | `assistant/` · `automation/` · `data/`（备份/清理/媒体） · `debug/`（抓包/日志） · `memory/` · `skill/` · `workenv/` | 各自自治无跨 feature 导入；统一使用 `ConfirmDialog` / `StatusBanner` / `EmptyState`（「暂无」空态）与 `useClientScope`。 |
| **纯共享基础设施簇 (`shared/` & `designsystem/`)** | 70 | `shared/{validation,hooks/useClientScope,hostfs/*,layout/*,media/assistantAvatar,node/DisconnectedCard,render/{A2uiCard,MarkdownRenderer,shikiSlim},tools/localToolMeta,utils/{displayRegex,mediaProtocolSpecs},voice/voiceRuntime}.ts(x)` · `designsystem/{components/*(25),theme/*(18),icons/*(8)}` | `designsystem/` 零业务/Store 依赖；`shared/` 严禁反向引用 `shell/` 或 `features/`；由 `designsystemPurity`/`sharedPurity` 门禁锁死。 |

---

## 3. 21 项机械架构门禁（[check-gates.mjs](../../desktop/scripts/check-gates.mjs)）

运行 `cd desktop; pnpm check` 会串行执行 `tsc --noEmit` + 21 项静态门禁 + 全部 Vitest 单测（含真实 Sidecar 契约互测）：
- **依赖与纯度门禁**：`designsystemPurity`、`sharedPurity`、`crossFeatureLeaks`、`dsBarrelLeaks`、`sharedBarrelLeaks`、`fetchLeaks`（禁绕过 `MioBackendClient` 裸写 `fetch`）。
- **视觉与 UI 一致性门禁**：`iconLeaks`、`hoverLeaks`、`surfaceLeaks`、`hardcodedColorLeaks`、`settingsTreeDepthLeaks`、`settingsModalLeaks`、`assetPathLeaks`、`scrollJankLeaks`。
- **代码质量与状态防呆门禁**：`over600`（生产 `.ts/.tsx` ≤ 600 行）、`cssOver600`（`.css` ≤ 600 行）、`legacyDispatchLeaks`、`wholeStoreLeaks`（禁整库 Zustand 订阅）、`silentCatchLeaks`（`api/` 与 `store/` 零无注释空 `catch`）、`rawStorageLeaks`（全 `desktop/src/` 禁绕过 `store/safeStorage.ts` 裸调 `localStorage`/`sessionStorage`）、`numberSnapbackLeaks`（全 `desktop/src/` 禁受控数值输入框 `Number(e.target.value) || N` 退格回弹）。
