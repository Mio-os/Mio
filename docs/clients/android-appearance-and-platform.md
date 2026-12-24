> **状态**：CANONICAL · **最后核对**：2026-12-25 · **覆盖范围**：Android 三层外观架构、3 模玻璃与双 `RenderNode` GPU 管线、动态高刷与导航前台守卫、`MotionPhotoReader`、共享编辑器、`BrowserBridge` 悬浮浏览器、`VirtualDisplay` 虚拟副屏与桌宠引擎

# Android 视觉玻璃管线、共享编辑器与宿主机能力适配

本文记录 Android 客户端五组核心原生子系统：`client/designsystem`（259 文件 / 28K 行）、`client/{editor,comfyeditor,mediaview}`、`platform/android/browser` 与 `feature/browser`、`platform/android/mobile`（虚拟副屏）及 `client/pets-core` + `feature/pets`（桌宠悬浮窗）。

---

## 一、设计系统与 3 模玻璃 GPU 管线（`client/designsystem` + `client/mediaview`）

相关源码：[StaticBlurredBackdrop.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/StaticBlurredBackdrop.kt) · [GlassSurface.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/GlassSurface.kt) · [MotionPhotoReader.kt](../../client/mediaview/src/main/java/com/mine/mio/core/mediaview/MotionPhotoReader.kt)

### 1.1 三层正交外观架构与 4 通道光学底座

- **三层正交组合**：由风格骨架（`MioStyleKit`） × 光学表面（`SurfacePackRecipe`） × 色彩方案（Material Color Utilities HCT 2021 / 2025 / 2026）正交合成：
  - `MioStyleKit`：内置 `Classic`、`Floating`、`Neumorphism`、`LiquidGlass` 4 套预设，定义 14 个 `SurfaceSlot` 拓扑（含 `Pill`）、`GroupCardVariant` 三态分组、`CornerCurve` 超椭圆曲率，以及 `shapes` / `spacing` / `icons` / `controls` / `borders` 五组 `@Immutable` 几何槽位，经 `LocalMioStyleKit` / `MaterialTheme.mio*` 派发并由 `./gradlew dimensGate` 静态校验（详见 [stylekit-dimension-slots.md](stylekit-dimension-slots.md) 与 [optical-surface-and-stylekits.md](optical-surface-and-stylekits.md)）；
  - `SurfacePackRecipe`：内置 5 种表面基底配方（含 `Monolith` 一体压模与 `LiquidGlass` 无色光学水晶）；
  - 色彩与图标：内置 `Claude`、`Holst`、`Indigo`、`Inkstone`、`PineInk` 5 套主题色预设及 96 个自定义 `ImageVector`（`AppIcons`）。
- **4 通道统一渲染与静态玻璃下沉**：`SurfaceModifier.kt` 基于 Compose BOM `2026.11.01` 原生 `dropShadow`、`innerShadow`（含 `openTop`/`openBottom` 开口拼缝裁剪）与 135° `Brush.linearGradient` 斜面描边封装共享原语；`@Composable Modifier.surface` 与 [GlassSurface.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/GlassSurface.kt) 统一消费 `LocalStaticBlurredBackdrop`（静态背景零实时 `hazeBlur`）。
- **动态高刷解锁、ARR 帧率投票与内存分级**：`MainActivity` 仅在 Android 16+ 且硬件确认 `hasArrSupport()` 时交由 ARR 接管，非 ARR 面板改用标准 `preferredRefreshRate`（按 `displayId` 去重）避免破坏刷新率自适应；`MessageListBody` 将 `preferredFrameRate` 挂在真实占满视口的主容器上按 `generating` 切换 `High`/`Default`；`MioApp.onTrimMemory` 对齐 Android 14+ 契约在 `TRIM_MEMORY_BACKGROUND (40+)` 同步触发 Rust 激进内存裁剪与重型渲染池清理；`MeshGradientBackground` 响应 `LocalReducedMotion` 与 `LocalNavForeground`。
- **导航前景门控与防双弹栈**：`NavForegroundDecorator` 为每个路由注入 `LocalNavForeground` 并提供 `MutableList<NavKey>.popIfTop(key)`，全量路由返回回调、顶栏返回钮、`AppPopover`、全屏弹窗（`MioAlertDialog` / `MioModalBottomSheet` / `FocuslessScrimDialog` / `CodeViewerScreen` / 媒体预览）与 `BrowserPane` 均受 `LocalNavForeground` 门控；`feature/*` 中禁止使用裸 `DropdownMenu`，远端节点在 `HostDirectoryBrowserPanel` 中不触发本地 Android 权限页。

### 1.2 3 模玻璃 GPU 渲染分级

按当前背景材质将玻璃表面分流至 3 条渲染路径，避免长列表滚动掉帧：

- **`PassthroughTint`（约 0.01ms GPU）**：纯色或静态 Mesh 渐变背景直接叠加半透明着色，不做离屏模糊。
- **`PreBlurredImage`（约 0.05ms GPU）**：静态壁纸在离屏按 1/4 分辨率执行 3 趟可分离盒式模糊，一次性烘焙为缓存位图，绘制期通过亚像素浮点平移 `clipRect + translate + drawImage(FilterQuality.Low)` 连续采样（彻底消除 4px 跳变）；`GlassSurface` 为 32dp 头像/流程胶囊提供单 `Box` 零多余图层路径，为聊天气泡提供独立背景 `graphicsLayer` 隔离避免 120Hz 滚动重录正文 DisplayList。
- **`Dynamic`**：仅当背景为正在播放的实况照片（`MotionPhotoBackground` + `MotionPhotoTextureView`，由 `MotionPhotoReader` 解析 XMP 尾部视频轨）时启用实时 Haze 动态模糊。
- **嵌套玻璃降级**：通过 `LocalInsideGlassSurface` CompositionLocal 检测嵌套层级，已处于玻璃气泡内部的子卡片自动降级为 `0.48f` 半透明实色，避免双重模糊叠加与额外显存开销。

### 1.3 首帧零闪烁存储与节点双槽背景（`client/datastore` + `core/remote` + `feature/chat`）

- Preferences DataStore 配合 `SyncMirrorPrefs`（同步 SharedPreferences 镜像）保证冷启动首帧命中用户选定的主题、深浅色模式与背景来源策略（`followNodeBackground`）。
- `NodeBackgroundRepository` / `RemoteNodeBackgroundRepository` 按 `NodeStorageLayout.blobsDir(nodeId, "backgrounds")` 版本化缓存横/竖双槽背景图，并监听 SSE `InvalidateScopes.NODE_BACKGROUND`：开启「跟随当前节点」时按屏幕方向优先匹配对应云端槽位并支持跨槽回退；关闭后切换为本机独立覆盖，保留手机实况照片（`MotionPhoto`）播放能力。

---

## 二、共享原生编辑与媒体引擎

| 模块 | 规模 | 核心机制 |
|---|---|---|
| `client/editor` | 17 文件 / 1,272 行 | 自研文本编辑引擎：基于 Gap Buffer（间隙缓冲）+ `LineIndex` 行号索引 + 块级虚拟化渲染 + `EditorSessionRegistry` 跨页状态保持，避免 Compose 原生大文本框输入卡顿 |
| `client/comfyeditor` | 18 文件 / 3,334 行 | ComfyUI 可视化节点图编辑器：支持画布缩放平移、贝塞尔端口连线手势、缩略图 Minimap 与节点参数实时编辑，输出 JSON 交由 Rust `comfy_graph` 编译为 API Prompt |
| `client/mediaview` | 9 文件 / 1,370 行 | 大图手势缩放查看器、视频播放与 `MotionPhotoReader`（提取实况照片内嵌 MP4 片段） |
| `platform/android/audio` | 9 文件 / 1,035 行 | `AudioRecorder` + `VoiceInputController` + `VoiceSampleDecoder`；播放侧按服务端返回格式分流至 `PcmStreamPlayer`（低延迟流式 PCM）或 `SegmentPlayer`（分段音频），配合 `feature/creation` 的 `SketchComposer` |

---

## 三、Android 浏览器双世界桥与悬浮窗（`platform/android/browser` + `feature/browser`）

### 3.1 `BrowserBridge` 双世界协议与标签页预览

- **隔离世界优先**：优先在隔离 JS 世界执行 DOM 观察、深读与语义定位（生成 `documentId:id` 稳定句柄），防止宿主网页脚本污染桥接钩子；在不支持隔离世界的旧版 WebView 或特定站点上降级至兼容主世界，并通过轮换 Token/Slot 隔离通信通道。
- **标签缩略图采集**：`BrowserSessionCoordinator` 采集各标签页站点图标（`WebChromeClient.onReceivedIcon`）与低内存 `RGB_565` 页面缩略图，经 `BrowserPanelState.tabPreviews` 传递至 UI 层（不侵入纯接口模块 `core/browser-core`）。
- **人工接管（`browser_handoff`）**：唤起 `feature/browser` 悬浮窗口并置位 `manual_control` 状态，防止用户输入密码或完成验证时与 AI 自动操作冲突。

### 3.2 `feature/browser` 1:1 悬浮浏览外壳

- **1:1 原生壳与网页独立缩放**：小窗模式下仅 `BrowserViewport`（WebView）经 `BrowserScaledLayout` 等比缩放以避免窄视口排版错位；工具栏、原地地址编辑栏、锚定弹出菜单、双列标签缩略图网格及 AI 元素半屏抽屉均按 1:1 屏幕 dp 渲染。
- **单行工具栏（支持顶/底切换）**：包含左侧窗口/后退键、胶囊 Omnibox（点击原地编辑 URL）、方框标签计数 `[N]` 与竖三点锚定菜单（顶部 5 图标快捷排 + 浏览/AI/窗口操作项，不使用裸 `DropdownMenu`）。
- **小窗顶冠三点与状态呼吸**：小窗顶冠提供三点把手（拖拽 1:1 移窗，长按展开全屏/最小化/关闭胶囊）；`BrowserStatus.Working` 期间三点按 1 → 2 → 3 顺序循环呼吸（全屏态移至 Omnibox 左侧）。
- **AI 操控期防误触锁**：当 `status == Working && !manual && !picking` 时拦截网页内容区点击并短暂提示 `AI 操控中 · 接管` 胶囊（点击「接管」即切换为人工控制），窗口拖放、缩放、工具栏与菜单保持正常响应。

---

## 四、Android 设备操控特权分级与 `VirtualDisplay` 虚拟副屏

源码：`platform/android/mobile/`（16 个 `.kt` + 1 个 `IMobileShellService.aidl`，2,364 行）

- **三级特权回退链（`AndroidDeviceBackend`）与无障碍零自环**：
   - `mobile_accessibility_service.xml` 与 `MobileBridge` 移除全包名 `typeWindowContentChanged` 与 `flagIncludeNotImportantViews` 并过滤自身 `packageName` 自环事件，`AndroidDeviceBackend.waitFor(element != null)` 采用窗口事件唤醒配合 `120ms` 按需 `allRoots()` 轮询，防止 Mio 自身 Compose 树常驻全量读屏扫描；
   - **截图**：`VirtualDisplay.captureFrame` → Root/Shizuku `screencap -p`（可穿透 `FLAG_SECURE`）→ `MediaProjection`；
   - **输入注入**：`VirtualDisplay` 虚拟屏事件注入 → 无障碍服务手势 → Root/Shizuku `input` 命令；
   - **UI 节点树**：指定 `via_adb=true` 或无障碍未开启时走 `uiautomator dump`，否则读取无障碍多窗口节点树。
2. **`VirtualDisplay` 后台虚拟副屏（`VirtualDisplayController.kt` + `VirtualDisplayBridgeMain.kt`，739 行）**：
   - 通过 `su -c "CLASSPATH=<apk> app_process /system/bin ... VirtualDisplayBridgeMain"` 在 Root 权限下拉起独立 Java 桥接进程；
   - 创建离屏虚拟显示器，使 AI 可在后台副屏启动并操控目标应用，不抢占用户当前主屏交互；
   - 主进程与 Root `app_process` 进程通过标准输入/输出管道收发 JSON 控制帧与 Base64 图像帧。

---

## 五、桌宠行为状态机与全局悬浮窗（`client/pets-core` + `feature/pets`）

源码：`client/pets-core/`（8 文件 / 1,274 行）· `feature/pets/`（46 文件 / 6,146 行，含 `overlay/` 11 文件）

- **`PetBehaviorEngine` 8 态行为机**：根据会话实时状态（空闲、思考、工具运行、等待审批、成功、报错、拖拽、休眠）驱动角色立绘表情、台词气泡与动作过渡。
- **`feature/pets/overlay` 系统悬浮窗**：基于 `SYSTEM_ALERT_WINDOW` 权限承载独立 Compose 悬浮视图，监听软键盘（IME）高度动态避让，支持贴边吸附与点击直达对话/审批；在服务销毁或权限撤销时完整释放 `WindowManager` 视图。
