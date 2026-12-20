# Android 同进程 Rust JNI 桥接与双端远端同步层（按功能文件簇映射）

> **状态**：CANONICAL · **最后核对**：2026-12-20 · **覆盖范围**：Rust / Android / Desktop

本篇按**功能文件簇**梳理 Rust 单核如何通过 `mio-ffi` 同进程直嵌进 Android App 并反向回调宿主机原生能力，以及 Android `core:remote` 与 Desktop `src/api + src/store` 如何经单一 `/api/v1/*` + `/api/v1/events` SSE 协议完成多节点路由、断线续传与状态投影。

---

## 1. Android 同进程直嵌 Rust 与 JNI 反向插头桥簇

解决的问题：**Android 端彻底取消旧 JVM 后端核与独立子进程，改为在主进程内直嵌 `libmio_ffi.so`**，Rust 真核需要访问 Android 硬件密钥链、多标签 WebView、无障碍/Shizuku、PRoot 容器、宿主机目录浏览、图片编解码与闹钟唤醒时，经统一 JSON 信封反向回调 Kotlin 宿主插头。

```mermaid
flowchart LR
    App["Android App (MioApp + RustEmbeddedRuntime)"] -->|"JNI nativeStartServer"| FFI["mio-ffi (lib.rs + android_jni.rs)"]
    FFI -->|"句柄表 (免疫 ARM64 TBI 负指针)"| Server["mio-server (127.0.0.1:0 或 0.0.0.0:port)"]
    Server -->|"PlatformAdapters 异步 trait"| PlatRs["core-rs/platforms/android (*_bridge.rs)"]
    PlatRs -->|"spawn_blocking -> JniBridgeDispatcher.call()"| BridgeKt["AndroidRustHostBridge.dispatch(domain, op, payloadJson)"]
    BridgeKt --> Plugs["Keystore / WebView / Device / PRoot / LinuxEnv / HostFS / Media / Wakeup"]
```

| 层级 | 文件簇 | 职责与核心安全/稳定性边界 |
|---|---|---|
| **Rust FFI 入口** | [mio-ffi/src/lib.rs](../../core-rs/crates/mio-ffi/src/lib.rs) · [mio-ffi/src/android_jni.rs](../../core-rs/crates/mio-ffi/src/android_jni.rs) | `EmbeddedMioServer` 生命周期托管（Drop 优雅停机零僵尸线程）；单调正整数句柄表 `ACTIVE_SERVERS` 免疫 Android 11+ ARM64 Scudo TBI 顶字节负指针；每次 JNI 回调包 `with_local_frame(16)` 并清理挂起 Java 异常防局部引用表溢出 |
| **Rust Android 平台插头** | [lib.rs](../../core-rs/platforms/android/src/lib.rs) · [browser_bridge.rs](../../core-rs/platforms/android/src/browser_bridge.rs) · [device_bridge.rs](../../core-rs/platforms/android/src/device_bridge.rs) · [host_fs_bridge.rs](../../core-rs/platforms/android/src/host_fs_bridge.rs) · [linux_env_bridge.rs](../../core-rs/platforms/android/src/linux_env_bridge.rs) · [sandbox_bridge.rs](../../core-rs/platforms/android/src/sandbox_bridge.rs) · [tools_bridge.rs](../../core-rs/platforms/android/src/tools_bridge.rs) | 按域将 `PlatformAdapters` + `KeyProtector` 请求经 `tokio::task::spawn_blocking` 序列化为 `BridgeEnvelope { ok, data, error }` 下发 JNI，绝不阻塞 Tokio 工作线程 |
| **Kotlin 宿主桥与启动器** | [MioRustNative.kt](../../platform/android/rustcore/src/main/java/com/mine/mio/platform/rustcore/MioRustNative.kt) · [RustEmbeddedRuntime.kt](../../platform/android/rustcore/src/main/java/com/mine/mio/platform/rustcore/RustEmbeddedRuntime.kt) · [AndroidRustHostBridge.kt](../../platform/android/rustcore/src/main/java/com/mine/mio/platform/rustcore/AndroidRustHostBridge.kt) | 单例锁保护启停、接收 `onTrimMemory` 转发 Rust `shrink_memory`；`decodeStartServerResult` 免疫 null/脏 JSON；`dispatch` 统一按 `domain` 路由并把所有业务错误折为 `{"ok":false,"error":...}` |
| **Kotlin 分域桥接实现** | [AndroidKeystoreProtector.kt](../../platform/android/rustcore/src/main/java/com/mine/mio/platform/rustcore/AndroidKeystoreProtector.kt) · [AndroidBrowserHostBridge.kt](../../platform/android/rustcore/src/main/java/com/mine/mio/platform/rustcore/AndroidBrowserHostBridge.kt) · [AndroidHostFsBridge.kt](../../platform/android/rustcore/src/main/java/com/mine/mio/platform/rustcore/AndroidHostFsBridge.kt) · [AndroidLinuxEnvBridge.kt](../../platform/android/rustcore/src/main/java/com/mine/mio/platform/rustcore/AndroidLinuxEnvBridge.kt) · [AndroidProotSandboxBridge.kt](../../platform/android/rustcore/src/main/java/com/mine/mio/platform/rustcore/AndroidProotSandboxBridge.kt) · [AndroidMediaAndToolsHostBridge.kt](../../platform/android/rustcore/src/main/java/com/mine/mio/platform/rustcore/AndroidMediaAndToolsHostBridge.kt) | 硬件 Keystore AES-256-GCM 密钥保护、多标签 WebView 12 工具直通、256 KiB UTF-8 码点截断的 PRoot/ADB 执行、宿主机目录浏览与图片编码/定时唤醒 |

---

## 2. Android `core:remote` 路由、SSE 与状态同步簇

解决的问题：**将全部本机回环与远端节点收敛为同一套 `MioApi` 端口实现**，支持毫秒级切节点、L2 磁盘 SWR 秒开、断线 `Last-Event-ID` 无损续传与 5 域并发快照防覆盖。

| 文件簇 | 职责与核心机制 | 关键不变量 |
|---|---|---|
| [BackendRouter.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/BackendRouter.kt) · [BackendRouterState.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/BackendRouterState.kt) · [SwitchablePortFactory.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/SwitchablePortFactory.kt) · [SwitchableSpecialPorts.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/SwitchableSpecialPorts.kt) · [RemoteMioClientFactory.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteMioClientFactory.kt) | 统一维护当前活跃节点与热切换代理端口（UI 层无感知切换本机/远端节点）；冷启动同步从 `RemoteNodeSnapshotStore` 注水首帧 | 纯内存临界区一律 `synchronized(stateLock)` 禁 `runBlocking { Mutex }`；订阅方经单条 `collectLatest` 响应切换 |
| [RemoteHttpClient.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteHttpClient.kt) · [ServerEventStream.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/ServerEventStream.kt) · [RemoteFlowTelemetrySource.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteFlowTelemetrySource.kt) | 统一 Bearer 鉴权/流式上传（`writeTo` 取消抛 `IOException` 禁 `ensureActive()`）、节点唯一 `/events` SSE（按订阅者隔离队列 + `MAX_SUBSCRIBER_QUEUE = 2048` 溢出折叠 + 指数退避 `500ms→8s`）与外挂 `/flow/stream` 示波器订阅（含取消 TOCTOU 复检、空行复位 `event:` 与 EOF 冲刷） | 心跳 `seq = 0` 绝不覆写 `lastSeq`；共享 `OkHttpClient` 单例严禁在测试清理调用 `dispatcher.executorService.shutdown()` |
| [RemoteSessionHub.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteSessionHub.kt) · [RemotePartsReconstructor.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemotePartsReconstructor.kt) · [RemoteFlowRegistry.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteFlowRegistry.kt) · [RemoteNodeSnapshotStore.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteNodeSnapshotStore.kt) | 5 域（`interactions`/`pendingQueue`/`todos`/`permission`/`liveState`）单调版本号护航快照合并防旧响应倒灌；单点解码 `DisplayPartsDelta` 热扇出并在 `stream.close()` `finally` 原子关闭全部订阅者通道；按 `nodeId` 隔离 L2 磁盘 SWR 快照 | 严禁在冷 Flow `mapNotNull` 重复调 `applyDelta`；`RemoteCachedFlow` 按活跃订阅计数仅淘汰空闲槽 |
| [RemoteCoreRepositories.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteCoreRepositories.kt) · [RemoteAssetRepositories.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteAssetRepositories.kt) · [RemoteKnowledgeMediaRepositories.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteKnowledgeMediaRepositories.kt) · [RemoteOpsAndPluginRepositories.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteOpsAndPluginRepositories.kt) · [RemotePlatformRepositories.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemotePlatformRepositories.kt) · [RemoteVoiceAndCreationRepositories.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteVoiceAndCreationRepositories.kt) · [RemoteRuntimeFacades.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteRuntimeFacades.kt) | 分域实现 `core:domain` 全部 Repository 契约并订阅对应 `InvalidateScopes` 自动静默刷新 | 所有 `catch` 必须重抛 `CancellationException` 并输出 `MineLog.w` 诊断日志 |

---

## 3. Desktop / Web 传输与 Zustand Store 文件簇

解决的问题：**全站唯一网络入口 + 按域拆分的 Zustand 状态机，实现与 Android 100% 同构的多节点隔离、SSE 增量补丁与三层工作区配置**。

| 文件簇 | 职责与核心机制 | 关键不变量 |
|---|---|---|
| [httpTransport.ts](../../desktop/src/api/httpTransport.ts) · [httpMioClient.ts](../../desktop/src/api/httpMioClient.ts) · [httpMioMediaOps.ts](../../desktop/src/api/httpMioMediaOps.ts) · [httpMioP1Ops.ts](../../desktop/src/api/httpMioP1Ops.ts) · [partPatch.ts](../../desktop/src/api/partPatch.ts) · [sessionGoal.ts](../../desktop/src/api/sessionGoal.ts) | 全站唯一 `fetch()` 入口（受桌面门禁 `fetchLeaks` 锁死）；人类可读错误解析 `MioApiError`；`getOptionalJson` 严格仅吞 404/501；`subscribeSse`/`subscribeNamedSse` 支持 45s 空闲读超时看门狗、单调递增 `lastSeq` 与重启序号回卷自动补发 `invalidate(all)`、批内 `aborted` 中断、EOF 尾帧冲刷、`reader.cancel()` 释放与可中止指数退避 | 除 `httpTransport.ts` 与 `webAuth.ts` 外全站禁直接 `fetch()`；仅 `invalidate(all)` 可重置 `Last-Event-ID`，心跳与 `seq=0` 帧禁倒退水位 |
| [chatStore.ts](../../desktop/src/store/chatStore.ts) · [chatServerEvents.ts](../../desktop/src/store/chatServerEvents.ts) · [chatSnapshotSync.ts](../../desktop/src/store/chatSnapshotSync.ts) · [chatStreamLifecycle.ts](../../desktop/src/store/chatStreamLifecycle.ts) · [chatMessageActions.ts](../../desktop/src/store/chatMessageActions.ts) · [chatSessionActions.ts](../../desktop/src/store/chatSessionActions.ts) · [chatSessionConfigActions.ts](../../desktop/src/store/chatSessionConfigActions.ts) · [chatWorkspaceActions.ts](../../desktop/src/store/chatWorkspaceActions.ts) · [chatTimelineActions.ts](../../desktop/src/store/chatTimelineActions.ts) · [chatTimelineMerge.ts](../../desktop/src/store/chatTimelineMerge.ts) | 按职责垂直切分的聊天核心状态与动作：单轨消息乐观更新/回滚、三层工作区/草稿配置隔离、`PartPatch` 流式合成、失败回合重试横幅隔离 | `getWorkspaceConfig` 强失败不毒化缓存；切/删工作区与在途发送校验工作区+节点代次 |
| [pageCacheStore.ts](../../desktop/src/store/pageCacheStore.ts) · [flowTapStore.ts](../../desktop/src/store/flowTapStore.ts) · [observerStore.ts](../../desktop/src/store/observerStore.ts) · [assistantAvatar.ts](../../desktop/src/shared/media/assistantAvatar.ts) | 按 `nodeId` 隔离的页面 SWR 缓存与 `scopeRev` 失效通知；实时示波器流归约；带单调 `avatarCacheEpoch` 守卫的角色头像 `ObjectURL` 缓存 | 切节点清缓存推进 `avatarCacheEpoch`，在飞头像返回晚到严禁创建孤儿 `ObjectURL` |

---

## 4. `platform/android/*` 六大宿主机插头子文件簇（69 个生产文件）

| 模块 | 文件数 | 核心文件 | 宿主机专属职责与安全边界 |
|---|---:|---|---|
| **`platform/android/rustcore`** | 10 | `MioRustNative.kt` · `RustEmbeddedRuntime.kt` · `AndroidRustHostBridge.kt` · `AndroidKeystoreProtector.kt` · `Android{Browser,HostFs,LinuxEnv,ProotSandbox,MediaAndTools}HostBridge.kt` | 加载 `libmio_ffi.so`、托管内嵌 Rust 节点启停与 `onTrimMemory`，按域分派 JNI 反向宿主调用 |
| **`platform/android/browser`** | 17 | `AndroidBrowserBackend.kt` · `BrowserBridge.kt` · `BrowserInteractiveOps.kt` · `BrowserEvalAndCookies.kt` · `BrowserScreenshot.kt` · `BrowserActionObservation.kt` | 多标签 WebView 浏览器后端：支持隔离世界与 Chromium 77 主世界兼容桥、原生触摸与截屏（`try/finally` 回收 `Bitmap`）、ES2019 注入脚本 |
| **`platform/android/mobile`** | 16 | `AndroidDeviceBackend.kt` · `MobileAccessibilityService.kt` · `MobileAdb.kt` · `MobileCapture.kt` · `MobileBridge.kt` · `MobileTools.kt` | 无障碍节点树抓取/手势注入、MediaProjection/VirtualDisplay 截屏、Shizuku/ADB 后备与 `validateHttpUrl` 外部链接打开 |
| **`platform/android/workenv-android`** | 8 | `AndroidWorkEnvFactory.kt` · `AndroidPrivilegeManager.kt` · `AndroidPrivilegedShellExecutor.kt` · `AndroidPrivilegedFileBridge.kt` · `AdbShellBackend.kt` | Android 三层特权（应用/Shizuku/Root）Shell 与文件桥：并发排空 `stdout+stderr` 防管道死锁、路径词法折叠护住系统根目录 |
| **`platform/android/tools-android`** | 9 | `AndroidToolsBridge.kt` · `AndroidMediaCodec.kt` · `AndroidGoogleTools.kt` · `GoogleLensSession.kt` · `WebGrab{Engine,Session,Tools,ViewFactory}.kt` · `WebViewRelease.kt` | Android 原生图片解码与缩放、无头 WebView 网页抓取（`WebGrab`）与 Google Lens 识图会话 |
| **`platform/android/audio`** | 9 | `AudioRecorder.kt` · `AudioSource.kt` · `PcmStreamPlayer.kt` · `TtsPlaybackController.kt` · `VoiceInputController.kt` · `PlaybackLevels.kt` | 麦克风 PCM 采集、流式 TTS/音频播放队列、音量波形采样与语音输入生命周期控制 |

---

## 5. Kotlin 公共薄契约与客户端共享核心子文件簇（`core/*`，573 个生产文件）

> 旧 JVM 后端核（`:core:data` / `:core:network` / `:core:server` / `:core:backup`）已正式退役移除；现存 `core/*` 模块仅承载 Android 客户端与宿主插头所需的纯数据模型、端口契约、远程客户层与本地工具/容器桥接原语，严禁含 OS 私有 UI 依赖。

| 模块 | 文件数 | 核心子包与文件簇 | 职责与核心安全边界 |
|---|---:|---|---|
| **`core/model`** | 86 | 领域模型 DTO（72）· `generation/`（4）· `text/`（4，`TextCodec`）· `cache/`（2）· `log/`（2，`MineLog`）· `BoundedStreamReader.kt` · `HttpUrlValidation.kt` · `SessionConfigPatch.kt` | 纯 Kotlin 实体、单源能力/限值常量、流式有界读原语（`readStreamBounded`/`copyStreamBoundedToFile`/`sanitizeSingleFileName`）与 `validateHttpUrl` |
| **`core/domain`** | 267 | `repository/`（46 端口契约）· `tool/`（36）· `session/`（23）· `prompt/{macro/engine,pipeline,preset,regex}`（50+）· `task/`（11）· `workspace/`（9）· `attachment/`（`LocalPathSecurity`/`AttachmentPaths`/`DocumentPromptText`）· `coroutines/RunSuspendCatching.kt` | 客户端与插头共享的 Repository 接口、显示正则/宏/预设纯算法、有界附件文本摘要（256 KiB TOCTOU-free）与 `runSuspendCatching` |
| **`core/tools`** | 86 | `tools/local/`（28）· `tools/local/appconfig/`（19）· `tools/mcp/`（11）· `tools/local/google/`（8）· `tools/local/webgrab/`（7）· `tools/permission/`（2） | 工具目录元数据、描述/权限契约、参数校验原语与客户端工具展示适配 |
| **`core/workenv`** | 69 | `linuxenv/`（13，`RootfsDownloader`/`RootfsInstaller`/`RootfsDoctor`）· `tool/`（13）· `env/`（11，`HostDirectoryBrowser`/`PrivilegedFileBridge`）· `filecore/`（8，`KotlinSearch`/`PatchApplier`）· `probe/`（5，`ManagedRipgrepRuntime`）· `process/`（4）· `store/`（4） | Android PRoot rootfs 下载校验（禁 HTTPS→HTTP 降级 + 解压上限）、宿主机目录浏览器、跨 UID 特权文件桥与有界工作区搜索 |
| **`core/plugin`** | 31 | `PluginManager.kt` · `PluginStorage.kt` · `ManagedNodeRuntime.kt` · `PluginNetworkGuard.kt` · `AgentPluginLoader.kt` | Agent Plugins 1.0.0 校验原语、SSRF 域名拦截、有界元数据读盘与唯一 `.tmp` 原子状态持久化 |
| **`core/browser-core` · `core/device` · `core/comfy`** | 34 | `browser-core`（18：`browser/cdp/` + 契约）· `device`（11：`device/windows/WindowsPowerShellBridge.kt` + 工具契约）· `comfy`（5：ComfyUI 工作流图解析与校验） | 浏览器/设备控制共享契约、有界 PowerShell 管道排空（4 MiB）与 ComfyUI 节点图模型 |
