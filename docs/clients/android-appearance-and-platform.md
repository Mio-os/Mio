> **状态**：CANONICAL · **最后核对**：2026-12-23 · **覆盖范围**：Android 3 层主题与 3 模玻璃 GPU 管线、`MotionPhotoReader`、`client/editor`、`client/comfyeditor`、`BrowserBridge`、`feature/browser` Chrome 风格悬浮窗、`VirtualDisplay` Root `app_process` 与桌宠引擎

# Android 视觉玻璃管线、共享编辑器与宿主机能力插头

本篇补齐 Android 客户端中最重型、此前几乎零文档的 5 块原生引擎：`client/designsystem`（259 文件 / 28K 行）、`client/{editor,comfyeditor,mediaview}`、`platform/android/browser`、`platform/android/mobile`（虚拟屏）与 `feature/pets`（桌宠悬浮窗）。

---

## 一、设计系统与 3 模玻璃 GPU 管线（`client/designsystem` + `client/mediaview`）

核心源码：[StaticBlurredBackdrop.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/StaticBlurredBackdrop.kt) · [ViewportClampedGlassSurface.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/ViewportClampedGlassSurface.kt) · [MotionPhotoReader.kt](../../client/mediaview/src/main/java/com/mine/mio/core/mediaview/MotionPhotoReader.kt)

1. **三层正交外观架构与 4 通道光学底座**：
   - **`MioStyleKit`**（4 套内置：`Classic` / `Floating` / `Neumorphism` / `LiquidGlass`，控制 14 个 `SurfaceSlot` 拓扑含 `Pill`、`GroupCardVariant` 三态分组与 `CornerCurve` 超椭圆曲率，以及 `shapes` / `spacing` / `icons` / `controls` / `borders` 五组 `@Immutable` 可替换几何槽位，经 `LocalMioStyleKit` / `MaterialTheme.mio*` 派发并受 `./gradlew dimensGate` 守卫，详见 [stylekit-dimension-slots.md](stylekit-dimension-slots.md) 与 [optical-surface-and-stylekits.md](optical-surface-and-stylekits.md)） × **`SurfacePackRecipe`**（5 种基底含 `Monolith` 一体压模与 `LiquidGlass` 无色光学水晶） × **Material Color Utilities HCT（2021 / 2025 / 2026）**；
   - **4 通道统一渲染收口**：`SurfaceModifier.kt` 基于 Compose BOM `2026.11.01` 原生 `dropShadow` / `innerShadow` 与 135° `Brush.linearGradient` 斜面描边提供共享原语，`Modifier.surface` 与 `ViewportClampedGlassSurface` 全部 3 条分支统一复用；
   - 内置 5 套主题预设（`Claude`、`Holst`、`Indigo`、`Inkstone`、`PineInk`）与 96 个自定义 `ImageVector`（`AppIcons`）；
   - **`AppPopover`**：采用无焦点蒙层（focusless-scrim）架构，结合 `LocalNavForeground` 切页自动收起，严禁在 `feature/*` 裸用 `DropdownMenu`。
2. **3 模玻璃 GPU 渲染分级（消除长列表掉帧）**：
   - **`PassthroughTint`（~0.01ms GPU）**：纯色或静态 Mesh 渐变背景直接透传半透明着色，零离屏模糊。
   - **`PreBlurredImage`（~0.05ms GPU）**：静态壁纸在离屏按 **1/4 分辨率 3 趟可分离盒式模糊**一次性烘焙成缓存位图，绘制阶段单次 `blit` 裁切采样；`ViewportClampedGlassSurface` 配合 `256px / 128px / 64px` 尺寸量化与滞回防滚动重分配纹理。
   - **`Dynamic`**：仅当背景是正在播放的实况照片（`MotionPhotoBackground` + `MotionPhotoTextureView`，由 `MotionPhotoReader` 解析 XMP 尾部视频轨）时才启用实时 Haze 动态模糊。
   - **嵌套玻璃防叠加**：通过 `LocalInsideGlassSurface` CompositionLocal，一旦某组件已处于玻璃气泡内部，嵌套子卡片自动降级为 `0.48f` 实色半透明，杜绝双重模糊爆显存。
3. **偏好零闪屏存储与云端节点双槽背景（`client/datastore` + `core/remote` + `feature/chat`）**：
   - 使用 Preferences DataStore + `SyncMirrorPrefs`（同步 SharedPreferences 镜像）保证冷启第一帧即命中用户主题、背景来源策略（`followNodeBackground`）与深浅色模式；
   - 新增 `NodeBackgroundRepository` / `RemoteNodeBackgroundRepository`（按 `NodeStorageLayout.blobsDir(nodeId, "backgrounds")` 版本化缓存双槽图片并监听 SSE `InvalidateScopes.NODE_BACKGROUND`）：默认「跟随当前节点」按屏幕横/竖方向自动优先匹配对应云端槽位并互补回退，关闭后保留「仅本机覆盖」及手机实况照片（`MotionPhoto`）完整体验。

---

## 二、共享原生编辑与媒体引擎

| 模块 | 规模 | 核心机制 |
|---|---|---|
| **`client/editor`** | 17 文件 / 1,272 行 | 自研文本编辑引擎：基于 **Gap Buffer（间隙缓冲）** + `LineIndex` 行号索引 + 块级虚拟化渲染 + `EditorSessionRegistry` 跨页状态保持，避免 Compose 原生大文本框输入卡顿 |
| **`client/comfyeditor`** | 18 文件 / 3,334 行 | ComfyUI 可视化节点图编辑器：支持缩放平移画布、贝塞尔端口连线手势、缩略图 Minimap 与参数实时编辑，产出 JSON 直接交给 Rust `comfy_graph` 编译器转 API Prompt |
| **`client/mediaview`** | 9 文件 / 1,370 行 | 大图手势缩放查看器、视频播放与 `MotionPhotoReader`（提取手机实况照片内嵌 MP4 片段） |
| **`platform/android/audio`** | 9 文件 / 1,035 行 | `AudioRecorder` + `VoiceInputController` + `VoiceSampleDecoder`；播放端按后端返回协议自动分流 **`PcmStreamPlayer`**（低延迟流式 PCM）与 **`SegmentPlayer`**（分段音频），配合 `feature/creation` 的 `SketchComposer` |

---

## 三、Android 浏览器双世界桥与悬浮窗（`platform/android/browser` + `feature/browser`）

- **`BrowserBridge` 双世界协议与标签页预览**：
  - 优先在安全**隔离世界**执行 DOM 观察、深读与语义定位（生成 `documentId:id` 稳定句柄），防止页面 JS 污染钩子；对不兼容隔离世界的旧 WebView / 特定站点降级到兼容主世界并通过**轮换 Token/Slot** 隔离通信；
  - `BrowserSessionCoordinator` 采集各标签页站点图标（`WebChromeClient.onReceivedIcon`）与低内存 `RGB_565` 页面缩略图，通过 `BrowserPanelState.tabPreviews` 下发给 UI（不污染纯 JVM 模块 `core/browser-core`）；
  - `browser_handoff` 唤起 `feature/browser` 悬浮浏览窗口并置位 `manual_control` 人工接管态，避免人工输密码/过验证码时与 AI 自动点击打架。
- **`feature/browser` Chrome 风格 1:1 悬浮浏览外壳**：
  - **1:1 原生壳 + 仅网页缩放**：小窗模式下仅 `BrowserViewport`（WebView）经 `BrowserScaledLayout` 等比缩放防止窄窗重排；工具栏、原地地址编辑、竖三点锚定菜单、双列标签缩略图网格与 AI 元素半屏抽屉全按 1:1 屏幕 dp 渲染；
  - **Chrome 经典单行工具栏（默认顶部，可一键切底部）**：左键（全屏缩窗 / 小窗后退）+ 胶囊 Omnibox（点击原地编辑）+ Chrome 方框标签计数 `[N]` + 竖三点锚定弹出菜单（顶部 5 图标横排 + 浏览/AI/窗口项，零裸 `DropdownMenu`）；
  - **小窗顶部极简三点 + AI 依次呼吸**：小窗顶冠保留裸三点（拖动 1:1 移窗，静止长按展开全屏/最小化/关闭胶囊）；`BrowserStatus.Working` 时三点按 1 → 2 → 3 顺序柔和波浪呼吸（全屏态迁移至 Omnibox 左侧）；
  - **AI 操控网页防撞触锁（方案 1A）**：当 `status == Working && !manual && !picking` 时拦截网页区误触并短暂弹出 `AI 操控中 · 接管` 胶囊（轻点「接管」立刻切人工控制），同时保持窗口拖放、缩放、工具栏与菜单随时响应。

---

## 四、Android 设备操控特权分级与 `VirtualDisplay` Root `app_process` IPC

源码：`platform/android/mobile/`（16 `.kt` + 1 `.aidl` `IMobileShellService.aidl`，2,364 行）

1. **三级特权回退链（`AndroidDeviceBackend`）**：
   - 截图：`VirtualDisplay.captureFrame` → Root/Shizuku `screencap -p`（穿透 `FLAG_SECURE`）→ `MediaProjection`；
   - 点击/滑动/按键：`VirtualDisplay` 虚拟屏注入 → 无障碍服务手势 → Root/Shizuku `input` 命令；
   - UI 树：`via_adb=true` 或无障碍未开走 `uiautomator dump` → 无障碍多窗口节点树。
2. **`VirtualDisplay` 后台虚拟副屏架构（`VirtualDisplayController.kt` + `VirtualDisplayBridgeMain.kt`，739 行）**：
   - 通过 `su -c "CLASSPATH=<apk> app_process /system/bin ... VirtualDisplayBridgeMain"` 在 Root 进程内独立拉起高权 Java 桥进程；
   - 创建离屏虚拟显示器，让 AI 在后台副屏启动与操控目标 App（不抢占用户主屏幕）；
   - 主进程与 Root `app_process` 通过标准输入输出管道收发 JSON 控制帧与 Base64 图像帧。

---

## 五、桌宠行为状态机与全局悬浮窗（`client/pets-core` + `feature/pets`）

源码：`client/pets-core/`（8 文件 / 1,274 行）+ `feature/pets/`（46 文件 / 6,146 行，含 `overlay/` 11 文件）

- **`PetBehaviorEngine` 8 态行为机**：根据会话状态（空闲、思考、工具运行、等待审批、成功、报错、拖拽、休眠）驱动立绘表情、台词气泡与动作过渡；
- **`feature/pets/overlay` 悬浮窗生命周期**：基于 `SYSTEM_ALERT_WINDOW` 独立承载 Compose 悬浮窗，自动监听系统软键盘（IME）高度做动态避让、贴边吸附、点击直达对话/审批，并在服务销毁或权限撤销时完整释放 `WindowManager` 视图。
