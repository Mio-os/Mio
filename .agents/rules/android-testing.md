---
trigger: model_decision
description: 编写、修改或调试 Mio Android 单测、Robolectric Compose 测试、androidTest 与 baselineprofile 基准测试（android/**/*Test*.kt、src/test*/、src/androidTest*/、baselineprofile/）时必须遵循的 Windows 平台陷阱、防死锁与真入口红线。
---

# Mio Android 测试红线与平台陷阱（`android/` 测试与基准）

## Windows 主机三大地雷（必避）
- **Android Library 模块 `DataStore` 必须显式走 `OkioStorage`**：`:feature:*` / `:client:designsystem` 解析 `datastore-core-android`，纯 JVM 下 `Build.VERSION.SDK_INT == 0` 导致 `PreferenceDataStoreFactory.create` 与 `createWithPath` 退化为 `File.renameTo`，在 Windows 覆盖写目标文件**必抛 `IOException: Unable to rename .tmp`**。构造真实 `DataStore<Preferences>` 必须显式传 `OkioStorage`：
  `PreferenceDataStoreFactory.create(storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) { path.toOkioPath() }, scope = dsScope)`。
- **`File.canExecute()` 在 Windows 恒为 `true`**：Windows NTFS 不区分 Unix 可执行位，`File.canExecute()` 在 Windows 主机永远返回 `true`；严禁仅凭 `canExecute()` 断言权限或可执行拦截生效，须配显式跨平台契约或真实进程验证。
- **Robolectric 主线程严禁 `runBlocking` 等待**：Robolectric 跑在 Android Main Looper，`viewModelScope.launch` 回到同一线程——**严禁**在测试体或 `finally` 调用 `runBlocking { deferred.await() }` 或 `runBlocking { job.cancelAndJoin() }`（必死锁！）。必须用 `AtomicBoolean` + `AtomicReference<Throwable>`（回调 `try/catch` 立刻上抛防吞错成假超时）配合 `compose.waitUntil(5_000) { ShadowLooper.idleMainLooper(); done.get() || err.get() != null }`，`finally` 仅调非阻塞 `scope.cancel()`（临时读 IO 流用 `runBlocking(Dispatchers.IO) { withTimeout(5_000) { ... } }`）。纯 JVM 协程测试使用 `CompletableDeferred` 时，异常分支必须调用 `completeExceptionally(e)` 防异常被吞。

## Compose、网络、变体与真入口红线
- **Robolectric 原生渲染与 `Dispatchers.Default` 异步竞态**：UI 编排与像素/绘制测试使用 Robolectric（SDK 36）+ `@GraphicsMode(GraphicsMode.Mode.NATIVE)` 渲染**真实宿主屏**，禁止无状态回流假仓库或复制生产胶水进测试；`compose.waitForIdle()` 管不住 `Dispatchers.Default` 后台协程（如 Markdown `ContentSession` 异步编译），必须用 `compose.waitUntil(...)` 等待真实语义节点或滚动轴就绪。
- **网络与 SSE 真入口基线**：网络/协议层用真实 `HttpServer` + `RemoteHttpClient` + `ServerEventStream` 验证线协议、错误码、取消传播及 SSE 退订/切后台场景。
- **`ColorScheme` 非 `data class`**：判等必须逐槽比对，禁止直接 `assertEquals(schemeA, schemeB)` 踩引用相等坑。
- **Release 物理裁剪真验**：AGP 9 默认关闭 `testReleaseUnitTest`，验证 Release 裁剪须在模块 `build.gradle.kts` 显式启用并接入 `qualityCheck`，在真 Release classpath 用 `Class.forName` 实证 `ClassNotFoundException`。
- **反自我治愈与 UI Automator 诚实断言**：严禁自我治愈断言（`span?.color ?: expected` 再 `assertEquals(expected, color)`），须先 `requireNotNull` 硬断言；UI Automator 与基准测试禁 `findObject(...)?.click()` 静默空操作，必须 `checkNotNull` 且测试名诚实匹配实际执行路径。
- **强制 `--rerun` 与条件等待**：每次 Gradle 测试命令须在对应测试任务后单独附 `--rerun` 防止 `UP-TO-DATE` 假绿；严禁用 `Thread.sleep` 赌时序，统一使用基于条件的 `compose.waitUntil` / 信号量同步并优先使用整对象深相等断言。
