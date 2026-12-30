---
trigger: model_decision
description: 编写、修改或审查 Mio Android 客户端（android/ 下的 app/、api/、feature/、client/、platform/）UI、状态流与宿主机桥接代码时必须遵循的禁动区与规范。
---

# Mio Android 端红线与 UI 禁动区

## UI 不可触碰红线（配合 Gradle 门禁与 `hygieneGate`）
- **聊天消息列表正向布局不可动**：严禁将聊天列表改为 `reverseLayout = true`（H20 强拦）。
- **100% 走风格插槽（`styleSocketGate`）**：业务模块禁裸写 M3 控件绕过 StylePack、禁按具体风格 ID/基底写 `if/when` 特判、禁 `solidStyle(...)` 绕过。
- **极端风格不覆写 & 禁 Write-Only Token**：视觉封装助手（如 `shapeFor(radius)`、悬浮条 `.copy(elevation = ...)`）在极端风格（0dp 直角、零阴影、零模糊）下不得暗中硬覆写不变量；任何新增状态/协议令牌必须在下游渲染器中存在可执行消费路径，严禁“只写不读”空转令牌。
- **零魔法尺寸（`dimensGate`）**：生产 Kotlin 禁裸写 `.dp`/`.sp` 字面量（全局走 `StyleKit`/`Dimens`，组件私有走文件顶层/`object`/`companion object` 命名 `private val`）。
- **弹窗、实绘与预热一致性**：菜单锚点必挂 `AppPopover`（`popoverGate`）；`feature/*` 弹窗禁裸用 `surfaceContainerLowest`（H7）；图形绘制须走真实 `drawWithContent`（不把 `withFrameNanos`/`graphicsLayer` 当实绘），图像预热器须与 UI 渲染保持同一 `ImageLoader`/URI/尺寸/精度。
- **Compose K2 接口纯抽象红线**：风格渲染器等 `interface` 中的 `@Composable fun` 严禁带默认方法体（否则触发 Compose K2 `ComposableDefaultParamLowering` 崩溃，由 `styleSocketGate` S5 强拦）。

## 模块依赖边界（`cd android; .\gradlew.bat architectureBoundaryGate`）
- **禁止 `:core:*` 复辟**：所有 Android 模块位于 `android/` 四层架构内。
- `:api:model` 零内部依赖；`:api:contract` / `:api:protocol` 仅依 `:api:model`；`:api:*` 必为纯 `kotlin.jvm` 且禁依 `client/*`、`platform/*`、`feature/*` 或 Android UI。
- `:client:*` 仅依 `:api:{model,contract}` 与同层；`:platform:*`（`rustcore`、`browser`、`mobile`、`workenv`、`tools`）仅服从 3 层无环 DAG 供 Rust 9 域 JNI 回调且禁依 `:client:*`。
- 色彩与风格包三层无环插件拆分（见 [ADR-0011](../../docs/adr/0011-color-engine-stylepack-three-tier-decoupling.md)）：`:client:designsystem`（L2A 契约核心，零静默兜底）禁依 `:client:color`（L1）与 `:client:stylepacks`（L2B），L1 与 L2B 互不可见，仅由 `:app` 唯一装配。
- `:feature:*` 彼此禁互依，禁依 `:api:{remote,protocol}`、`:app`、生产配置禁依 `:client:{color,stylepacks}` 与白名单外 `:platform:*`（唯一白名单 `:feature:browser → :platform:browser`）。

## 状态投影、并发、权限桥接与进程生命周期
- **多节点四级隔离**：除纯内容哈希缓存（L0）外，一切状态、本地缓存与订阅流必须按 `nodeId` 隔离。
- **热失效订阅与跨端契约对齐**：SSE 失效流（如 `projectSkillsRevision`）不得用冷 `callbackFlow` 在 `ON_STOP`/切页退订丢事件；级联撤销（如 `revokeHooks`）须同步刷新关联状态；空白 `workspaceId` 不得被静默门禁拦截；请求路径须正确编码并对 HTTP 501 优雅降级。
- **不复制安全判断、不静默吞错**：UI 禁用态与成功态直接服从后端返回，严禁自写缩水条件（如 `sha256.isBlank() && isTampered`）；禁止静默 `runCatching`、空 `catch`、`mapLatest` 内裸 `runCatching`（H1/H2/H9/H10）。
- **安全删除与特权权限桥接**：删目录禁调 `File.deleteRecursively()`，须用不跟随软链的安全删除（H17）；所有特权 Shell（含 `device_adb_shell`）强制经 `RootCommandGuard`（未注入网关时 Fail-Closed），完整处理 Shizuku-as-Root 回退与运行时 `MANAGE_EXTERNAL_STORAGE` 授权/撤销热更新；JNI 回调捕获异常返回安全错误不击穿 ART。
- **主进程无头唤醒与主线程卫生**：`AndroidManifest.xml` 主进程共享服务/广播无头唤醒不得卡死冷启动标志，须覆盖多崩溃+升级热修复轨迹；严禁在主线程调用 `SharedPreferences.commit()`。
- **用户文案与无障碍**：所有界面文本、开关说明、空状态与审批提示遵循 [ux-copy-and-strings.md](ux-copy-and-strings.md)，禁向用户暴露内部枚举名或未翻译堆栈。
