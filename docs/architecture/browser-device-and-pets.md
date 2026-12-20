# 宿主机浏览器、设备自动化与双宿主桌宠运行时（按功能文件簇映射）

> **状态**：CANONICAL · **最后核对**：2026-12-20 · **覆盖范围**：Rust Platforms（`core-rs/platforms/{desktop,windows,android}`）、Android（`platform/android/{browser,mobile}`、`client/pets-core`、`feature/pets`）、Desktop/Tauri（`desktop/src/features/pets/`、`desktop/src-tauri/`）

本文按**功能文件簇**映射 Mio 的三大宿主机交互与感知子系统：跨平台浏览器自动化（CDP / Android WebView）、设备操作与虚拟副屏（Windows UIA / Android 无障碍与副屏）、以及双端互斥桌宠运行时（应用内 + 系统悬浮窗）。安全红线与 URL 校验守卫见 [permissions-and-safety.md](permissions-and-safety.md)，工具注册与批调度见 [tools-pipeline-and-builtins.md](tools-pipeline-and-builtins.md)。

---

## 1. 宿主机浏览器文件簇（Desktop CDP + Android WebView）

### 1.1 桌面端 Rust CDP 引擎簇（`core-rs/platforms/desktop/src/`）

| 文件 | 核心职责 | 关键依赖与不变式 |
|---|---|---|
| [cdp_process.rs](../../core-rs/platforms/desktop/src/cdp_process.rs) | 探测并拉起本机 Chrome/Edge 调试进程（支持无头/可视切换与独立用户目录） | 启动带超时与 `stderr` 诊断留存；`Drop` 自动清理子进程；WebSocket 建连与关闭均设显式超时 |
| [cdp_guard.rs](../../core-rs/platforms/desktop/src/cdp_guard.rs) | 进程守卫与僵尸调试浏览器进程清理 | 阻塞扫描/清理一律经 `tokio::task::spawn_blocking` 卸载，不卡 Tokio 工作线程 |
| [cdp_ops.rs](../../core-rs/platforms/desktop/src/cdp_ops.rs) | 底层 CDP JSON-RPC 帧收发、HTTP 探测与标签页列表查询 | WebSocket `send`/`read` 均设 `10s` 超时与帧体积上限；HTTP 客户端复用带连接/总超时的单例 |
| [cdp_browser.rs](../../core-rs/platforms/desktop/src/cdp_browser.rs) · [cdp_ops.rs](../../core-rs/platforms/desktop/src/cdp_ops.rs) | 实现 `BrowserBackend` 插头（打开/导航/点击/输入/滚动/截图/提纯正文/Cookie）与纯 CDP HTTP/解析原语 | 导航与新开页入口强制 `validate_http_url` 失败关闭（拒 `javascript:`/`file:`/`data:`），外接标签页操作强制校验 `validate_cdp_tab_id` |
| [cdp_cursor.rs](../../core-rs/platforms/desktop/src/cdp_cursor.rs) | 可视化光标指示与平滑指针动画注入 | 仅注入轻量只读 DOM 覆盖层，不阻塞页面主事件循环 |

### 1.2 Android 原生 WebView 浏览器簇（`platform/android/browser/` + `core-rs/platforms/android/src/`）

| 文件 | 核心职责 | 关键依赖与不变式 |
|---|---|---|
| [browser_bridge.rs](../../core-rs/platforms/android/src/browser_bridge.rs) | Rust 侧 Android `BrowserBackend` 代理，经 JNI 反向调度 Kotlin `AndroidRustHostBridge` | 所有请求走 `tokio::task::spawn_blocking` 与统一 JSON 协议 |
| [AndroidBrowserBackend.kt](../../platform/android/browser/src/main/java/com/mine/mio/core/browser/AndroidBrowserBackend.kt) | 实现 `BrowserBackend`，协调单/多标签会话与前台悬浮窗联动 | 统一入口 URL 协议校验；与 `BrowserSessionCoordinator` 共享标签生命周期 |
| [BrowserBridge.kt](../../platform/android/browser/src/main/java/com/mine/mio/core/browser/BrowserBridge.kt) | WebView JS↔Kotlin 双向桥（隔离世界 + 兼容主世界双模） | 兼容模式密钥严禁挂 `globalThis`，接收槽 `configurable: false` 且注入失败即停 |
| [BrowserSession.kt](../../platform/android/browser/src/main/java/com/mine/mio/core/browser/BrowserSession.kt) · [BrowserSessionCoordinator.kt](../../platform/android/browser/src/main/java/com/mine/mio/core/browser/BrowserSessionCoordinator.kt) · [BrowserTabRuntime.kt](../../platform/android/browser/src/main/java/com/mine/mio/core/browser/BrowserTabRuntime.kt) | 标签页状态机、历史轨迹、等待文本与超时取消协调 | 随会话关闭销毁 WebView 释放 GPU/渲染内存 |
| [BrowserReadEngine.kt](../../platform/android/browser/src/main/java/com/mine/mio/core/browser/BrowserReadEngine.kt) · [BrowserInteractiveOps.kt](../../platform/android/browser/src/main/java/com/mine/mio/core/browser/BrowserInteractiveOps.kt) · [BrowserNativeInput.kt](../../platform/android/browser/src/main/java/com/mine/mio/core/browser/BrowserNativeInput.kt) · [BrowserScreenshot.kt](../../platform/android/browser/src/main/java/com/mine/mio/core/browser/BrowserScreenshot.kt) | DOM 提纯阅读、元素点击/表单输入、原生手势与截图落盘 | 截图临时文件异常即删，受字节上限约束 |

---

## 2. 宿主机设备自动化与虚拟副屏文件簇

### 2.1 Windows 原生设备与安全原语簇（`core-rs/platforms/windows/src/`）

| 文件 | 核心职责 | 关键依赖与不变式 |
|---|---|---|
| [uia.rs](../../core-rs/platforms/windows/src/uia.rs) | 专用 STA 线程封装 Win32 UI Automation（控件树抓取、按名/自动化 ID 查找与调用） | COM STA 单线程隔离，跨线程通过通道派发 |
| [apps.rs](../../core-rs/platforms/windows/src/apps.rs) · [input.rs](../../core-rs/platforms/windows/src/input.rs) · [clipboard.rs](../../core-rs/platforms/windows/src/clipboard.rs) · [dpi.rs](../../core-rs/platforms/windows/src/dpi.rs) | 应用枚举/启动、URL 打开、键鼠合成输入、剪贴板读写与 DPI 坐标换算 | `open_url` 强制 `validate_http_url` 失败关闭防 `ShellExecuteW` 注入 |
| [screenshot.rs](../../core-rs/platforms/windows/src/screenshot.rs) · [background.rs](../../core-rs/platforms/windows/src/background.rs) · [platforms/desktop/src/lib.rs](../../core-rs/platforms/desktop/src/lib.rs) | 前台全屏与后台 `PrintWindow` 窗口截屏编码 JPEG；按节点 `data_dir/device_screenshots` 隔离落盘 | `BufWriter` 显式校验 `flush()`；窗口宽高上限 `16,384 px` + `64M` 像素预算防巨额 BGRA 分配；截屏结果在进入模型前经 `encode_trusted_local_image_for_tool` 内联编码防被 `MediaResolver::allowed_roots` 过滤 |
| [job.rs](../../core-rs/platforms/windows/src/job.rs) · [dpapi.rs](../../core-rs/platforms/windows/src/dpapi.rs) · [sandbox.rs](../../core-rs/platforms/windows/src/sandbox.rs) · [appcontainer.rs](../../core-rs/platforms/windows/src/appcontainer.rs) | JobObject 子进程树强杀、DPAPI 主密钥保护、AppContainer/受限令牌沙箱 | 授/撤 `.mio-sandbox-tmp` ACL 前必检非符号链接/NTFS 联接点并严格收口 `sandbox_root` |

### 2.2 Android 无障碍、特权 Shell 与虚拟副屏簇（`platform/android/mobile/` + `core-rs/platforms/android/src/`）

| 文件 | 核心职责 | 关键依赖与不变式 |
|---|---|---|
| [device_bridge.rs](../../core-rs/platforms/android/src/device_bridge.rs) | Rust 侧 Android `DeviceBackend` JNI 反向代理 | 透传 `device_*` 工具调用与截图/UI 树结果 |
| [AndroidDeviceBackend.kt](../../platform/android/mobile/src/main/java/com/mine/mio/core/mobile/AndroidDeviceBackend.kt) · [AndroidDevicePrivilegeFallback.kt](../../platform/android/mobile/src/main/java/com/mine/mio/core/mobile/AndroidDevicePrivilegeFallback.kt) | 聚合无障碍、MediaProjection、Shizuku/Root 特权与虚拟副屏的执行入口 | `openUrl` 强校 `validateHttpUrl`；按特权等级自动回退 |
| [MobileAccessibilityService.kt](../../platform/android/mobile/src/main/java/com/mine/mio/core/mobile/MobileAccessibilityService.kt) · [MobileBridge.kt](../../platform/android/mobile/src/main/java/com/mine/mio/core/mobile/MobileBridge.kt) · [MobileUiTree.kt](../../platform/android/mobile/src/main/java/com/mine/mio/core/mobile/MobileUiTree.kt) · [MobileNodeFinder.kt](../../platform/android/mobile/src/main/java/com/mine/mio/core/mobile/MobileNodeFinder.kt) | Android 无障碍服务监听、多屏窗口 UI 树提取与节点匹配手势 | 节点遍历有界并及时回收 `AccessibilityNodeInfo` |
| [MobileShellService.kt](../../platform/android/mobile/src/main/java/com/mine/mio/core/mobile/MobileShellService.kt) · [VirtualDisplayController.kt](../../platform/android/mobile/src/main/java/com/mine/mio/core/mobile/VirtualDisplayController.kt) · [VirtualDisplayBridgeMain.kt](../../platform/android/mobile/src/main/java/com/mine/mio/core/mobile/VirtualDisplayBridgeMain.kt) · [VirtualDisplayPolicy.kt](../../platform/android/mobile/src/main/java/com/mine/mio/core/mobile/VirtualDisplayPolicy.kt) | Shizuku/Root 特权壳命令与独立虚拟副屏后台执行通道 | 子进程先并发有界排空 `stdout`+`stderr` 再 `waitFor(timeout)`，杜绝管道死锁与假超时 |

---

## 3. 双宿主桌宠运行时文件簇（Android + Desktop/Tauri）

双端均严格遵循**单宿主互斥交接**不变式：当「应用内桌宠」与「系统桌面悬浮窗」同时启用时，主窗口在前台聚焦仅显示应用内桌宠，失焦/退后台自动移交系统悬浮窗，严禁同屏双影；仅听本机 `shellCapabilities`，绝不混入远端节点 `nodeCapabilities`。

| 端侧 | 核心文件簇 | 职责与不变式 |
|---|---|---|
| **Android 共享核心**（`client/pets-core`） | [PetBehaviorEngine.kt](../../client/pets-core/src/main/java/com/mine/mio/core/pets/engine/PetBehaviorEngine.kt) · [PetPhysics.kt](../../client/pets-core/src/main/java/com/mine/mio/core/pets/engine/PetPhysics.kt) · [PetPackSession.kt](../../client/pets-core/src/main/java/com/mine/mio/core/pets/engine/PetPackSession.kt) · [PetPackFileRepository.kt](../../client/pets-core/src/main/java/com/mine/mio/core/pets/pack/PetPackFileRepository.kt) · [PetPackSpec.kt](../../client/pets-core/src/main/java/com/mine/mio/core/pets/pack/PetPackSpec.kt) | 纯 Kotlin 6 态情绪状态机（`idle`/`thinking`/`working`/`waiting`/`done`/`error`）、物理漫游与动画包规范（ZIP 导入限 512 条目 / 64 MiB） |
| **Android 宿主与界面**（`feature/pets`） | [PetRuntime.kt](../../feature/pets/src/main/java/com/mine/mio/feature/pets/runtime/PetRuntime.kt) · [PetForegroundTracker.kt](../../feature/pets/src/main/java/com/mine/mio/feature/pets/runtime/PetForegroundTracker.kt) · [PetsRoute.kt](../../feature/pets/src/main/java/com/mine/mio/feature/pets/PetsRoute.kt) · [PetPackActionsSheet.kt](../../feature/pets/src/main/java/com/mine/mio/feature/pets/models/PetPackActionsSheet.kt) · [PetOverlayService.kt](../../feature/pets/src/main/java/com/mine/mio/feature/pets/overlay/PetOverlayService.kt) · [PetOverlayWindow.kt](../../feature/pets/src/main/java/com/mine/mio/feature/pets/overlay/PetOverlayWindow.kt) | 前后台互斥切换、悬浮窗保活与动作预览；回收 `LoadedPetPack<Bitmap>` 前**必须先切断 `frameState` 引用**（防 Android 10 HWUI 绘制已 recycle 位图崩退）且判空 `clip.frames` |
| **Desktop / Tauri**（`desktop/`） | [usePetAgentRuntime.ts](../../desktop/src/features/pets/usePetAgentRuntime.ts) · [InAppPetHost.tsx](../../desktop/src/features/pets/InAppPetHost.tsx) · [PetOverlayWindowApp.tsx](../../desktop/src/features/pets/PetOverlayWindowApp.tsx) · [PetQuickPanels.tsx](../../desktop/src/features/pets/PetQuickPanels.tsx) · [PetsPage.tsx](../../desktop/src/features/pets/PetsPage.tsx) · [lib.rs](../../desktop/src-tauri/src/lib.rs) | 精准会话/角色卡绑定、6 态滞留保护（`6500ms`）、Tauri 独立透明悬浮窗 IPC 与尺寸参数有限值校验（拒 `NaN`/非有限 `size_px`） |
