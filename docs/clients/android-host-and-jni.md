> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：Android 53 个 Gradle 模块分工、冷启动与 `BackendRouter`、9 域 JNI 宿主桥接协议、远程通信层、Android 16 流体云及 `core/*` 遗留代码盘点

# Android 宿主架构、9 域 JNI 桥、远程客户层与流体云

Android 客户端包含 `settings.gradle.kts` 中的 53 个 Gradle 模块（2,035 个生产文件 / 233,776 生产行 + 708 个测试文件），划分为 `app/`（2 模块）、`core/*`（10 模块）、`client/*`（10 模块）、`platform/android/*`（6 模块）与 `feature/*`（25 模块）。

---

## 一、53 模块分工与依赖边界

| 领地 | 模块数 | 生产文件 | 生产行数 | 职责与依赖边界 |
|---|---:|---:|---:|---|
| `:app`, `:app:baselineprofile` | 2 | 59 | 7,325 | 宿主启动、Hilt 依赖装配、Navigation 3 路由、Android 16 流体云 `app/notify/`、前台保活服务与启动基准 |
| `:core:*` | 10 | 608 | 68,624 | 纯数据模型（`model` 87 文件）、协议契约（`server-api` 10）、远程客户层（`remote` 24）、硬件抽象接口及部分待清理的 JVM 遗留代码（见第六节） |
| `:client:*` | 10 | 570 | 63,709 | 设计系统（`designsystem` 259）、Markdown 与代码高亮（`renderengine` 103、`contentui` 91、`highlight` 23）、偏好存储（`datastore` 34）、编辑器、画布、媒体、桌宠与 WebView 沙盒 |
| `:platform:android:*` | 6 | 70 | 9,306 | `rustcore`（10）、`browser`（17）、`mobile`（16 `.kt` + 1 `.aidl`）、`audio`（9）、`tools-android`（9）、`workenv-android`（8） |
| `:feature:*` | 25 | 728 | 84,812 | 25 个独立业务功能模块（`feature/chat` 占 241 文件 / 31,982 行）；`feature/*` 模块间互不依赖，且不依赖 `:app` |

---

## 二、冷启动、`BackendRouter` 与保活服务

相关源码：`app/MioApp.kt` · `app/MainActivity.kt` · `app/notify/` · `core/remote/.../BackendRouter.kt` · `platform/android/rustcore/.../LocalNodeServerControllerImpl.kt`

1. **冷启动零闪屏与 TTFD 控制**：
   - `client/datastore` 在启动期同步读取 `SyncMirrorPrefs`（SharedPreferences 同步镜像），避免首帧主题与壁纸闪烁；
   - `MainActivity` 使用 600ms Splash 门控配合 `firstFrameDrawn` 延后挂载非关键初始化；`:app:baselineprofile`（`BaselineProfileGenerator.kt` + `StartupBenchmarks.kt`）提供 AOT 启动配置。
2. **双轨后端路由与 `loopbackBootLatch`**：
   - 本机模式在主进程通过 JNI 直接加载 `libmio_ffi.so`（`EmbeddedMioServer`），支持同进程热开关局域网监听；
   - `BackendRouter` 发起本机请求前先等待 `primeLoopbackServer` 的 `loopbackBootLatch`，避免冷启动早期并发请求访问未就绪的回环端口；切换节点时递增 `switchGeneration` 丢弃旧代次回调；
   - 远端模式优先从 `RemoteNodeSnapshotStore` 读取本地快照做 SWR 首屏渲染，随后建立 SSE 流同步增量。
3. **前台保活与系统助理占位服务**：
   - `MioDaemonService` 负责长任务执行期或开启局域网服务时的前台进程保活；
   - `app/assist/MioVoiceInteractionService.kt` 与 `MioRecognitionService` 仅作为系统数字助理角色声明占位实现（返回 `ERROR_CLIENT` 与单个唤醒入口），实际语音采集与合成均走 `platform/android/audio` 与服务端 `/api/v1/voice/*`。

---

## 三、Android 9 域 JNI 宿主桥接协议

相关源码：[android_jni.rs](../../core-rs/crates/mio-ffi/src/android_jni.rs) · `core-rs/platforms/android/src/*` · [AndroidRustHostBridge.kt](../../platform/android/rustcore/src/main/java/com/mine/mio/platform/rustcore/AndroidRustHostBridge.kt)

Rust 核心经 `mio-ffi` 维护 `ACTIVE_SERVERS` 实例句柄表（支持 `nativeTrimMemory` 响应系统内存回收）。当 Rust 工具或平台适配层需要调用 Android 宿主机能力时，通过统一的 JSON 信封反向回调 Kotlin 侧 `AndroidRustHostBridge`：

```text
dispatch(domain, op, payloadJson) -> {"ok": true, "data": ...} | {"ok": false, "error": "..."}
```

`AndroidRustHostBridge` 当前注册了 9 个能力域：

| # | 域 (`domain`) | Kotlin 承载模块 | 核心职责与代表 `op` |
|---:|---|---|---|
| 1 | `keystore` | `platform/android/rustcore` | Android Keystore 密钥派生与安全凭据存取 |
| 2 | `browser` | `platform/android/browser` | WebView 可用性探测、标签管理、导航、DOM 观察、深读、截图、触控注入、人工接管、Cookie 读写 |
| 3 | `device` | `platform/android/mobile` | 无障碍 / Shizuku / Root / VirtualDisplay 截图、UI 树抓取、点击/滑动/输入、应用管理、剪贴板、通知/Toast、`run_adb_shell` |
| 4 | `workenv` | `platform/android/workenv-android` | Android 工作环境宿主壳、特权文件操作与沙箱桥接 |
| 5 | `linux_env` | `platform/android/workenv-android` | PRoot Linux 容器下载、初始化、启停、命令执行与状态查询 |
| 6 | `host_fs` | `platform/android/workenv-android` | Android 宿主机文件浏览（SAF 与外置存储受控访问） |
| 7 | `media` | `platform/android/tools-android` | 宿主机图片、音视频编解码与缩略图生成 |
| 8 | `webgrab` | `platform/android/tools-android` | 隐藏 WebView 动态页面抓取（含 SSRF 词法与连接拦截校验） |
| 9 | `system` | `platform/android/rustcore` | 系统唤醒调度（Alarm / WorkManager）与宿主机环境信息查询 |

---

## 四、远程客户层（`:core:remote`，24 文件 / 6,698 行）

1. **`ServerEventStream`**：订阅 `/api/v1/events?afterSeq=...`，校验首帧 `Heartbeat.resumed` 与序号回绕（wraparound）；若服务端未能接续旧游标，立即回退触发全量快照重拉。
2. **`RemoteSessionHub`**：通过 `watchMutex` 串行化会话订阅切换，并按 5 域单调版本号（`interactions` / `pendingQueue` / `todos` / `permission` / `liveState`）合并 HTTP `SessionSnapshotDto` 与 SSE 增量事件。
3. **`RemoteNodeSnapshotStore`**：按 `nodeId` 隔离持久化轻量快照缓存；收到 `Invalidate(MESSAGES, message)` 时可通过 `recordCommittedTailMessage` 原地合入尾部已落库消息，减少整表重拉次数。

---

## 五、Android 16 实时活动 / 流体云（`app/notify/`，5 文件 / 1,193 行）

`AgentLiveUpdateCoordinator` 驱动 Android 16 通知栏实时活动（流体云胶囊与展开卡片）：

- **前后台自动切换**：应用退至后台且存在运行中会话时升起常驻实时通知，展示当前 `phase`、思考/工具进度或待审批项；回到前台后自动收起。
- **通知栏快捷审批与停止**：后台绑定独立 `InteractionClient`，用户在通知内点击「允许 / 拒绝 / 停止」时通过无互斥锁 HTTP 请求直接调用 `POST /api/v1/approvals/{id}` 或 `/stop`，避免阻塞系统通知回调线程。
- **划除清理**：用户手动划除通知时卸载协调器监听，释放后台订阅。

---

## 六、`core/*` 活跃契约与待清理 JVM 遗留代码

> [!WARNING]
> `core/*` 目录中目前仍留存约 2.5 万行早期 JVM 后端迁移前的未引用代码（在 `app/`、`client/`、`feature/`、`platform/android/` 中均为 0 引用）。维护客户端时请认准下方活跃模块，勿将未引用文件误判为现行运行逻辑。

- **活跃客户端模块**：
  - `core/model`（DTO 与生成目录）、`core/server-api`（协议常量与事件定义）、`core/remote`（HTTP/SSE 客户层）、`core/comfy`；
  - `core/browser-core`（除 `cdp/` 外的接口）、`core/device`（除 `windows/` 外的接口）；
  - `core/tools/webgrab/*` 与 2 个 `google/*` 接口、`core/plugin` 中的 11 个 DTO/接口、`core/workenv` 的纯数据模型与 PRoot 契约。
- **零引用待清理 JVM 遗留代码**：
  - `core/browser-core/.../browser/cdp/`（10 文件，2,585 行）
  - `core/device/.../device/windows/`（4 文件，874 行，含 `WindowsPowerShellBridge.kt`）
  - `core/plugin/` 中的 `PluginManager`、`ManagedNodeRuntime`、`PluginNetworkGuard`、`AgentPluginLoader`、`PluginStorage`
  - `core/tools/` 中的 `local/appconfig/`（19 文件）、`mcp/`（11 文件）、`permission/`（2 文件）及大部分 `local/`（`feature/tools` 仅声明了 Gradle 依赖但无实际导入）
  - `core/workenv/` 中的 `git/`、`sandbox/`、`tool/`（13 文件）与 `ManagedRipgrepRuntime.kt`
  - `core/domain/` 中的 `harness/`（6 文件）、`lifecycle/`（6 文件）、`toolloop/`（2 文件）、`prompt/macro/`（37 文件）与大部分 `prompt/pipeline/`
  - `BackendRouterModule.kt:63-65` 中抛异常占位的 `localClientLazy`
