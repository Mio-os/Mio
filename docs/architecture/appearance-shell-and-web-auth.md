# 三层外观引擎、双端外壳、桌宠与 Web 锁屏鉴权（按功能文件簇映射）

> **状态**：CANONICAL · **最后核对**：2026-12-20 · **覆盖范围**：Rust / Android / Desktop

本篇按**功能文件簇**记录 Mio 跨端共享的「骨相 × 面料 × 色彩」外观合成引擎、Android/Desktop 双端页面骨架、浏览器 Web 锁屏会话鉴权，以及多节点/桌宠外壳交互的完整文件分工与依赖关系。

---

## 1. 三层正交外观合成引擎簇（StyleKit × SurfacePack × ColorTheme）

解决的问题：**用一套纯函数合成模型统一控制双端骨架圆角/顶栏、材质底纹/玻璃效果与 Material 3 动态配色**，内置包与用户自定义包走完全相同的编译管线，彻底消灭跨皮肤 `if (kit == ... && pack == ...)` 特判。

| 端 | 文件簇 | 职责与数据流 | 关键不变量 |
|---|---|---|---|
| **Android** | [SurfaceEngine.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/SurfaceEngine.kt) · [GrainTexture.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/GrainTexture.kt) · [ViewportClampedGlassSurface.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/ViewportClampedGlassSurface.kt) | `composeSurfaceSpec` 纯函数合成各 `SurfaceSlot` 样式；`GrainTexture` 后台异步预烘焙 `128×128` 噪点瓦片经 `BlendMode.SrcOver` 绘制；`ViewportClampedGlassSurface` 处理超长毛玻璃气泡与背景离屏保活 | 严禁每帧 `BlendMode.Softlight`；超 16,384px 离屏背景层保持 `0×0` 占位不断联；无 `if (kit && pack)` 特判 |
| **Android** | [PressScaleModifier.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/motion/PressScaleModifier.kt) · [ReducedMotion.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/motion/ReducedMotion.kt) | `Modifier.pressScale`（`DrawModifierNode`，`onAttach()` 复位 `1f` 避免复用卡缩）+ `LocalReducedMotion` 监听系统减弱动效 | 严禁用条件 `graphicsLayer` 破坏 `NodeChain` |
| **Desktop** | [surfaceEngine.ts](../../desktop/src/designsystem/theme/surfaceEngine.ts) · [surfaces.css](../../desktop/src/designsystem/theme/surfaces.css) · [swatchDeck.css](../../desktop/src/designsystem/theme/swatchDeck.css) · [themeStore.ts](../../desktop/src/store/themeStore.ts) · [preferencesStore.ts](../../desktop/src/store/preferencesStore.ts) · [wallpaperStorage.ts](../../desktop/src/store/wallpaperStorage.ts) | 与 Android 同构的 `composeSurfacePack` + CSS 变量注入、IndexedDB 无损本机壁纸持久化（`try/finally { db.close(); }` 零句柄泄漏） | 列表/卡片 CSS 严禁静态常驻 `will-change`（受桌面端门禁 19 封禁）；按 `data-rich-bg="true"` 动静分流 `backdrop-filter` |

---

## 2. 双端公共外壳、设置导航与响应式双壳簇

解决的问题：**在 Android 与 Desktop/Web 上保持统一的信息架构、滚动帧率与公共组件收口**，避免单个页面绕过设计系统手搓顶栏、弹窗或抽屉。

| 端 | 文件簇 | 职责与数据流 | 关键不变量 |
|---|---|---|---|
| **Android** | [SettingsPage.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/SettingsPage.kt) · [SettingsLayout.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/SettingsLayout.kt) · [SettingsFloatingTopBar.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/SettingsFloatingTopBar.kt) · [SettingsClassicTopBar.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/SettingsClassicTopBar.kt) · [TopLevelPage.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/TopLevelPage.kt) | 统一设置页/顶层页骨架，按当前 `LocalMioStyleKit.pageChrome` 在透明悬浮顶栏与经典顶栏间分流 | 滚动进度一律通过 `() -> Float` 在绘制期 `graphicsLayer` 读取；标题胶囊常驻上树不中途拆装；聊天顶栏纯平透明无渐隐幕布 |
| **Android** | [ConfirmDialog.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/ConfirmDialog.kt) · [ConfirmDeleteDialog.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/ConfirmDeleteDialog.kt) · [TextInputDialog.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/TextInputDialog.kt) · [EntityActionSheet.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/EntityActionSheet.kt) · [SheetDetailSection.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/SheetDetailSection.kt) · [ReadOnlyFieldRow.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/ReadOnlyFieldRow.kt) · [FocuslessDialog.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/FocuslessDialog.kt) | 公共弹窗、操作底抽屉与只读详情卡收口原语 | 禁止 `feature/*` 手搓重复确认/删除/输入 `AlertDialog`；弹窗内嵌面禁 `surfaceContainerLowest`（`hygieneGate H7`） |
| **Desktop** | [AppShell.tsx](../../desktop/src/shell/AppShell.tsx) · [ShellFrameHost.tsx](../../desktop/src/shell/ShellFrameHost.tsx) · [DesktopFolderFrame.tsx](../../desktop/src/shell/DesktopFolderFrame.tsx) · [MobileShellFrame.tsx](../../desktop/src/shell/MobileShellFrame.tsx) · [SettingsPage.tsx](../../desktop/src/shell/SettingsPage.tsx) · [SettingsTreeNav.tsx](../../desktop/src/shell/SettingsTreeNav.tsx) | 桌面三栏/移动端响应式双壳（`768px` 断点）+ 二级设置导航树与主从双栏 | 移动抽屉必带 `opaque` 实底防透字；`display: none` 切换时 `<textarea>` 自适应高度禁写 `"0px"`；折叠容器隐藏态同步挂 `inert` 与 `aria-hidden` |

---

## 3. Web 静态托管与锁屏 Cookie 鉴权簇

解决的问题：**将 `desktop/dist` 同端口挂载于 `mio-server-rs` 提供浏览器直接访问**，通过 `HttpOnly + SameSite=Lax` 会话 Cookie、暴力破解限流与 401 自动锁屏清态保障公网/局域网访问安全。

```mermaid
flowchart LR
    Browser["浏览器访问 /"] --> Static["mio-server web_static.rs (静态资产 + SPA 回退 + SVG CSP)"]
    Browser -->|"GET /api/v1/auth/status"| Auth["mio-server web_auth.rs (口令校验 + IP 限流 + HttpOnly Cookie)"]
    Auth -->|"authenticated = false"| Gate["AuthLockGate.tsx (二段锁屏胶囊 -> 口令弹窗)"]
    Gate -->|"POST /api/v1/auth/unlock"| Auth
    Auth -->|"200 + Set-Cookie"| App["AppShell.tsx + HttpTransport (credentials: same-origin)"]
    App -->|"任意 401"| Listener["setTransportUnauthorizedListener -> 断开 + 清空全部 Store -> 立即回锁屏"]
```

| 端 | 文件 | 职责与核心安全机制 |
|---|---|---|
| **Rust** | [web_auth.rs](../../core-rs/crates/mio-server/src/web_auth.rs) · [auth.rs](../../core-rs/crates/mio-server/src/auth.rs) | 恒定时间 SHA-256 口令比对、`--web-password` / Bearer Token 双模式、`HttpOnly` Cookie 签发/续期/全部注销、按真实 IP / 最右可信代理跳限流（容量淘汰保留活跃锁定）、`--hide-lock-profile` 脱敏头像与昵称 |
| **Rust** | [web_static.rs](../../core-rs/crates/mio-server/src/web_static.rs) | 规范化路径防穿越、`index.html` SPA 回退、`assets/*` 长期不可变缓存、`X-Content-Type-Options: nosniff` 与独立 `.svg` 沙箱 CSP |
| **Web/Desktop** | [webAuth.ts](../../desktop/src/api/webAuth.ts) · [webAuthStore.ts](../../desktop/src/store/webAuthStore.ts) · [AuthLockGate.tsx](../../desktop/src/shell/AuthLockGate.tsx) | 纯浏览器态自举探测 `/api/v1/auth/status`、倒计时防暴破提示、401 全局监听原子清空 `nodeStore` / `chatStore` / `creationStore` / `pageCacheStore` |

---

## 4. 多节点连接与桌宠外壳簇

解决的问题：**统一管理本机内嵌/Sidecar 节点与远端节点切换，保证节点间零状态串台；同时提供壳层原生的桌宠与悬浮交互**。

| 端 | 文件簇 | 职责与核心不变量 |
|---|---|---|
| **Android** | [ServerNodesScreen.kt](../../feature/settings/src/main/java/com/mine/mio/feature/settings/ServerNodesScreen.kt) · [ServerNodesViewModel.kt](../../feature/settings/src/main/java/com/mine/mio/feature/settings/ServerNodesViewModel.kt) · [LocalNodeServerCard.kt](../../feature/settings/src/main/java/com/mine/mio/feature/settings/component/LocalNodeServerCard.kt) · [LocalNodeServerControllerImpl.kt](../../app/src/main/java/com/mine/mio/server/LocalNodeServerControllerImpl.kt) | 管理本机 Rust 内嵌服务端口/局域网暴露开关/令牌轮换与远端节点清单；已彻底下线旧 JVM 引擎切换开关 |
| **Desktop** | [nodeStore.ts](../../desktop/src/store/nodeStore.ts) · [nodeScopeReset.ts](../../desktop/src/store/nodeScopeReset.ts) · [localSidecar.ts](../../desktop/src/api/localSidecar.ts) · [petStore.ts](../../desktop/src/store/petStore.ts) | `connectEpoch` 代次锁防并发连节点竞态；切节点/删节点同步注销旧 SSE、清空 SWR/头像 ObjectURL 缓存并广播 `notifyNodeScopeReset` |
| **Android 桌宠** | [PetsScreen.kt](../../feature/pets/src/main/java/com/mine/mio/feature/pets/PetsScreen.kt) · [PetPackActionsSheet.kt](../../feature/pets/src/main/java/com/mine/mio/feature/pets/models/PetPackActionsSheet.kt) | 壳层专属悬浮桌宠预览与模型包管理（仅听 `shellCapabilities`），设置菜单统一走 `EntityActionSheet` |

---

## 5. Android 设计系统与本机偏好存储子文件簇（`client/designsystem` 259 · `client/datastore` 34）

| 模块 / 子簇 | 文件数 | 代表文件 | 职责与核心约束 |
|---|---:|---|---|
| **`designsystem/component`** | 80 | `SettingsPage.kt` · `SettingsLayout.kt` · `EntityCard.kt` · `EntityActionSheet.kt` · `ConfirmDialog.kt` · `TextInputDialog.kt` · `FocuslessDialog.kt` · `AppPopover.kt` · `AppSnackbar.kt` · `EditorTextField.kt` · `CompactTextField.kt` · `CardGroup.kt` · `EmptyStateHint.kt` | 全 Android 外壳唯一 UI 原语库（页面骨架、列表卡、底抽屉、弹窗、锚点浮层、表单输入、空态）；受 `popoverGate` 与 `hygieneGate H7` 机械看护 |
| **`designsystem/theme/style` + `preset` + `motion`** | 17 | `MioStyleKit.kt` · `SurfaceEngine.kt` · `SurfaceModifier.kt` · `GrainTexture.kt` · `Backdrop.kt` · `StaticBlurredBackdrop.kt` · `ClaudePreset.kt` · `HolstPreset.kt` · `IndigoPreset.kt` · `InkstonePreset.kt` · `PineInkPreset.kt` · `PressScaleModifier.kt` · `ReducedMotion.kt` | 骨相 × 面料 × 色彩三层正交合成管线、5 套官方主题预设与减动效/按压微交互原语 |
| **`designsystem/theme/color`（MCU / HCT）** | 45 | `hct/{Cam16,Hct,HctSolver}.kt` · `dynamiccolor/ColorSpec{2021,2025,2026}.kt` · `quantize/QuantizerCelebi.kt` · `scheme/Scheme{Content,Expressive,Fidelity,Monochrome,Cmf}.kt` | Material Color Utilities 完整 HCT 色彩空间、壁纸取色量化与动态配色规范（2021/2025/2026） |
| **`designsystem/icon`** | 97 | `AppIcons.kt` + `imagevector/Ic_*.kt`（96 枚自绘 `ImageVector`） | 全站图标单一真源，业务层严禁散落外部图标库直引 |
| **`designsystem/{format,diagnostics}` + `theme/` 根** | 20 | `Dimens.kt` · `MioTheme.kt` · `CodeHighlightColors.kt` · `ByteSizeFormat.kt` · `FrameMetricsProbe.kt` | 间距/圆角/字体/代码配色 Token、字节与数字格式化及帧率诊断探针 |
| **`client/datastore`** | 34 | `SettingsRepositoryImpl.kt` · `CustomThemeStore.kt` · `PetSettingsDataStore.kt` · `ClientActivityDataStore.kt` · `SelectionStoreImpl.kt` · `{Background,Effect,Font}Mirror.kt` | 壳层本机偏好、自定义主题、背景图、字体、桌宠设置与跨节点选择指针的 Proto/Preferences DataStore 持久化 |
