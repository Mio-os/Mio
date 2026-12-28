---
trigger: glob
globs: "android/**"
description: 编写、修改或审查 Mio Android 客户端（android/ 下的 app/、api/、feature/、client/、platform/）UI、状态流与宿主机桥接代码时必须遵循的禁动区与规范。
---

# Mio Android 端红线与 UI 禁动区

## UI 不可触碰红线（配合 Gradle 门禁与 `hygieneGate`）
- **聊天消息列表正向布局不可动**：严禁将聊天列表改为 `reverseLayout = true`（H20 强拦）。
- **100% 走风格插槽（`styleSocketGate`）**：业务模块禁止裸写 M3 控件绕过 StylePack、禁止按具体风格 ID/基底写 `if/when` 特判、禁止 `solidStyle(...)` 绕过。
- **零魔法尺寸（`dimensGate`）**：生产 Kotlin 禁止裸写 `.dp`/`.sp` 字面量（全局走 `StyleKit`/`Dimens`，组件私有走文件顶层/`object`/`companion object` 命名 `private val`）。
- **弹窗与表面规范**：所有菜单锚点必须挂在 `AppPopover` 下（`popoverGate`）；`feature/*` 弹窗禁止裸用 `surfaceContainerLowest`（H7）。
- **Compose K2 接口纯抽象红线**：风格渲染器等 `interface` 中的 `@Composable fun` 严禁带默认方法体（否则触发 Compose K2 `ComposableDefaultParamLowering` 编译/运行崩溃，由 `styleSocketGate` S5 强拦）。

## 模块依赖边界（`cd android; .\gradlew.bat architectureBoundaryGate`）
- **禁止 `:core:*` 复辟**：所有 Android 模块位于 `android/` 四层架构内。
- `:api:model` 零内部依赖；`:api:contract` / `:api:protocol` 仅依赖 `:api:model`；`:api:*` 必须为纯 `kotlin.jvm` 且不得依赖 `client/*`、`platform/*`、`feature/*` 或 Android UI。
- `:client:*` 仅依赖 `:api:{model,contract}` 与同层；`:platform:*`（`rustcore`、`browser`、`mobile`、`workenv`、`tools`）仅服从 3 层无环 DAG 供 Rust 9 域 JNI 回调且禁止依赖 `:client:*`。
- `:feature:*` 彼此禁止互依赖，禁止依赖 `:api:{remote,protocol}`、`:app` 与白名单外 `:platform:*`（唯一白名单 `:feature:browser → :platform:browser`）。

## 状态投影、并发与平台桥接
- **多节点四级隔离**：除纯内容哈希缓存（L0）外，一切状态、本地缓存与订阅流必须按 `nodeId` 隔离。
- **热失效订阅不丢事件**：SSE 失效流（如 `projectSkillsRevision`）不得用冷 `callbackFlow` 在页面切后台/跳转时退订丢事件；级联撤销（如 `revokeHooks`）须同步刷新关联状态。
- **不复制安全判断、不静默吞错**：UI 禁用态与成功态直接服从后端返回，严禁自写缩水条件（如 `sha256.isBlank() && isTampered`）；禁止静默 `runCatching`、空 `catch`、`mapLatest` 内裸 `runCatching`（H1/H2/H9/H10）。
- **安全删除与特权执行**：删除目录禁止直接调 `File.deleteRecursively()`，须用不跟随软链的安全删除（H17）；所有特权 Shell（含 `device_adb_shell`）统一强制经过 `RootCommandGuard`，未注入网关时 Fail-Closed；JNI 回调捕获异常并返回安全错误，不让未捕获异常击穿 ART。
