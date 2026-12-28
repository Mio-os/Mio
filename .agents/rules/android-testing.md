---
trigger: glob
globs: "android/**/*Test*.kt, android/**/src/test*/**"
description: 编写、修改或调试 Mio Android 单测与 Robolectric Compose 测试时必须遵循的 Windows 平台陷阱、防死锁与真入口红线。
---

# Mio Android 测试红线与平台陷阱（`android/**/src/test*/**`）

## Windows 主机两大地雷（必避）
- **Android Library 模块 `DataStore` 必须显式走 `OkioStorage`**：`:feature:*` / `:client:designsystem` 解析 `datastore-core-android`，纯 JVM 下 `Build.VERSION.SDK_INT == 0` 导致 `PreferenceDataStoreFactory.create` 与 `createWithPath` 退化为 `File.renameTo`，在 Windows 覆盖写目标文件**必抛 `IOException: Unable to rename .tmp`**。测试构造真实 `DataStore<Preferences>` 必须显式传 `OkioStorage`：
  `PreferenceDataStoreFactory.create(storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) { path.toOkioPath() }, scope = dsScope)`。
- **Robolectric 主线程严禁 `runBlocking` 等待**：Robolectric 测试跑在 Android Main Looper，`viewModelScope.launch` 回到同一线程——**严禁**在测试体或 `finally` 调用 `runBlocking { deferred.await() }` 或 `runBlocking { job.cancelAndJoin() }`（必死锁！）。必须用 `AtomicBoolean` + `AtomicReference<Throwable>`（回调 `try/catch` 立刻上抛防异常被吞成假超时）配合 `compose.waitUntil(5_000) { ShadowLooper.idleMainLooper(); done.get() || err.get() != null }`，`finally` 仅调非阻塞 `scope.cancel()`（临时读 IO 流用 `runBlocking(Dispatchers.IO) { withTimeout(5_000) { ... } }`）。

## Compose、变体与真入口红线
- **`Dispatchers.Default` 异步竞态**：`compose.waitForIdle()` 管不住 `Dispatchers.Default` 后台协程（如 Markdown `ContentSession` 异步编译，单跑绿、批量跑预热竞态红），必须用 `compose.waitUntil(5_000)` 等待真实语义节点。
- **`ColorScheme` 非 `data class`**：判等必须逐槽比对，禁止直接 `assertEquals(schemeA, schemeB)` 踩引用相等坑。
- **Release 物理裁剪真验**：AGP 9 默认关闭 `testReleaseUnitTest`，验证 Release 裁剪须在 `build.gradle.kts` 显式启用并接入 `qualityCheck`，在真 Release classpath 用 `Class.forName` 实证 `ClassNotFoundException`。
- **真入口与反自我治愈**：UI 编排层用 Robolectric（SDK 36）渲染**真实宿主屏**，禁止无状态回流假仓库或复制生产胶水进测试；网络层用真实 `HttpServer` + `RemoteHttpClient`；**严禁自我治愈断言**（如 `span?.color ?: expected` 再 `assertEquals(expected, color)`），须先 `requireNotNull` 硬断言；UI 交互禁 `findObject(...)?.click()` 空操作，须 `checkNotNull`。
