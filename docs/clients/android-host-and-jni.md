> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：Android 53 Gradle 模块全景、冷启/Splash/BaselineProfile、`BackendRouter`、9 域 JNI 反向插头协议、远程客户层、Android 16 流体云与 `core/*` 遗留盘点

# Android 宿主架构、9 域 JNI 桥、远程客户层与流体云

Android 端覆盖 **`settings.gradle.kts` 全部 53 个 Gradle 模块**（**2,035 个生产文件 / 233,776 生产行 + 708 个测试文件**）：`app/`（2 模块）、`core/*`（10 模块）、`client/*`（10 模块）、`platform/android/*`（6 模块）、`feature/*`（25 模块）。

---

## 一、53 模块全景与硬依赖边界

| 领地 | 模块数 | 生产文件 | 生产行数 | 职责边界 |
|---|---:|---:|---:|---|
| `:app`, `:app:baselineprofile` | 2 | 59 | 7,325 | 宿主启动、Hilt 装配、Navigation 3 路由、Android 16 流体云 `app/notify/`、保活前台服务与启动基准 |
| `:core:*` | 10 | 608 | 68,624 | 纯数据模型（`model` 87 文件）、协议契约（`server-api` 10）、远程客户层（`remote` 24）、硬件接口与部分待清 JVM 历史残余（见第六节） |
| `:client:*` | 10 | 570 | 63,709 | 设计系统（`designsystem` 259）、Markdown/高亮（`renderengine` 103、`contentui` 91、`highlight` 23）、数据存储（`datastore` 34）、编辑器/画布/媒体/桌宠/沙盒 |
| `:platform:android:*` | 6 | 70 | 9,306 | `rustcore`（10）、`browser`（17）、`mobile`（16 `.kt` + 1 `.aidl`）、`audio`（9）、`tools-android`（9）、`workenv-android`（8） |
| `:feature:*` | 25 | 728 | 84,812 | 25 个独立业务功能模块（`feature/chat` 占 33% = 241 文件 / 31,982 行）；**严禁 `feature/*` 互依赖、严禁依赖 `:app`** |

---

## 二、冷启动、Splash、`BackendRouter` 与保活服务

核心源码：`app/MioApp.kt` · `app/MainActivity.kt` · `app/notify/` · `core/remote/.../BackendRouter.kt` · `platform/android/rustcore/.../LocalNodeServerControllerImpl.kt`

1. **冷启零闪屏与 TTFD 节拍**：
   - `client/datastore` 启动期同步读取 `SyncMirrorPrefs`（SharedPreferences 镜像）消除主题/壁纸首帧闪烁；
   - `MainActivity` 通过 **600ms Splash 门控**与 `firstFrameDrawn` 延迟挂载非关键初始化；`:app:baselineprofile`（`BaselineProfileGenerator.kt` + `StartupBenchmarks.kt`）提供 AOT 启动优化。
2. **双轨启动与 `loopbackBootLatch`**：
   - 本机模式在主进程直嵌加载 `libmio_ffi.so`（`EmbeddedMioServer`），同时保留同进程热开关局域网能力；
   - `BackendRouter` 在发起本机请求前先等待 `primeLoopbackServer` 的 **`loopbackBootLatch`**，彻底消除冷启早期并发请求打空回环端口；切节点时递增 `switchGeneration` 丢弃过期回调；
   - 远端模式先用 `RemoteNodeSnapshotStore` 做 SWR 秒开渲染，再建 SSE 对齐。
3. **后台保活与占位服务澄清**：
   - `MioDaemonService` 负责长任务运行或开启局域网时的前台保活；
   - **重要澄清**：`app/assist/MioVoiceInteractionService.kt` 与 `MioRecognitionService` 目前仅是系统数字助理资格**占位桩**（返回 `ERROR_CLIENT` 和单个唤醒按钮），并非实际语音识别入口（真实语音走 `platform/android/audio` 与服务端 `/api/v1/voice/*`）。

---

## 三、Android 9 域 JNI 反向插头线协议（纠偏旧文档“7 域 / 5 大”）

核心源码：[android_jni.rs](../../core-rs/crates/mio-ffi/src/android_jni.rs) · `core-rs/platforms/android/src/*` · [AndroidRustHostBridge.kt](../../platform/android/rustcore/src/main/java/com/mine/mio/platform/rustcore/AndroidRustHostBridge.kt)

Rust 真核侧经 `mio-ffi` 维护 `ACTIVE_SERVERS` 句柄表（支持 `nativeTrimMemory` 响应系统内存回收）；当 Rust 工具或平台层需要调用 Android 宿主机能力时，通过单一 JSON 信封 `dispatch(domain, op, payloadJson) -> {"ok": true, "data": ...} | {"ok": false, "error": "..."}` 反向回调 Kotlin **`AndroidRustHostBridge`**。

实际注册为 **9 个域**（非旧文档的 7 域或 ADR-0001 的 5 大）：

| # | 域 (`domain`) | Kotlin 承载模块 | 核心职责与代表 `op` |
|---:|---|---|---|
| 1 | `keystore` | `platform/android/rustcore` | Android Keystore / 密钥派生与安全存储 |
| 2 | `browser` | `platform/android/browser` | WebView 浏览器可用性探测、标签/导航/观察/深读/截图/触控/人工接管/Cookie |
| 3 | `device` | `platform/android/mobile` | 无障碍/Shizuku/Root/VirtualDisplay 截图、UI 树、点击/滑动/输入、应用、剪贴板、通知/Toast、`run_adb_shell` |
| 4 | `workenv` | `platform/android/workenv-android` | Android 工作环境壳、特权文件操作与沙箱桥 |
| 5 | `linux_env` | `platform/android/workenv-android` | PRoot Linux 容器下载、初始化、启停、命令执行与状态查询 |
| 6 | `host_fs` | `platform/android/workenv-android` | Android 宿主机文件浏览（SAF / 外置存储受控访问） |
| 7 | `media` | `platform/android/tools-android` | 宿主机图片/音视频编解码与缩略图处理 |
| 8 | `webgrab` | `platform/android/tools-android` | 隐藏 WebView 动态页面抓取（配合 SSRF 词法与拦截校验） |
| 9 | `system` | `platform/android/rustcore` | 系统唤醒调度（Alarm/WorkManager）与宿主机环境信息 |

---

## 四、远程客户层（`:core:remote`，24 文件 / 6,698 行）

1. **`ServerEventStream`**：连接 `/api/v1/events?afterSeq=...`，严格检查首帧 `Heartbeat.resumed` 与序号回绕（wraparound），一旦未续传立即触发全量重拉快照；
2. **`RemoteSessionHub`**：用 `watchMutex` 串行化会话订阅切换，并按 **5 域单调版本**（`interactions` / `pendingQueue` / `todos` / `permission` / `liveState`）合并 HTTP `SessionSnapshotDto` 与 SSE 事件；
3. **`RemoteNodeSnapshotStore`**：按 `nodeId` 隔离持久化轻量缓存，支持 `recordCommittedTailMessage` 在收到 `Invalidate(MESSAGES, message)` 时原地合入尾部新消息减少整表刷新。

---

## 五、Android 16 实时活动 / 流体云（`app/notify/`，5 文件 / 1,193 行）

`AgentLiveUpdateCoordinator` 驱动 Android 16 通知栏实时更新（流体云胶囊与展开态）：
- **前后台接管**：应用切后台且会话运行中自动升起常驻实时通知，展示当前 `phase`、思考/工具进度或待审批提示；切回前台自动收起；
- **通知栏内直接审批/停止**：后台绑定独立 `InteractionClient`，用户直接在通知栏点「允许 / 拒绝 / 停止」时走**无互斥锁 HTTP 通道**直达 `POST /api/v1/approvals/{id}` 或 `/stop`，绝不阻塞通知回调线程；
- **划掉清理**：用户划除通知时安全卸载协调器监听，避免后台幽灵订阅。

---

## 六、`core/*` 中活跃契约 vs 待清理 JVM 遗留代码盘点

> [!WARNING]
> 旧文档宣称“旧 JVM 后端已彻底清空，现存 `core/*` 全是活跃客户端代码”，实测核对发现 **`core/*` 中仍残留约 2.5 万+ 行零引用的旧 JVM 后端死代码**（在 `app/`、`client/`、`feature/`、`platform/android/` 中均为 0 引用），维护时切勿误改或把它们当成真实运行逻辑：

- **活跃部分**：`core/model`（DTO 与生成目录）、`core/server-api`（协议常量与事件）、`core/remote`（HTTP/SSE 客户层）、`core/comfy`、`core/browser-core` 除 `cdp/` 外的接口、`core/device` 除 `windows/` 外的接口、`core/tools/webgrab/*` 与 2 个 `google/*` 接口、`core/plugin` 中的 11 个 DTO/接口、`core/workenv` 的纯模型与 PRoot 契约。
- **零引用 JVM 死代码残余**：
  - `core/browser-core/.../browser/cdp/`（10 文件，2,585 行）
  - `core/device/.../device/windows/`（4 文件，874 行，含 `WindowsPowerShellBridge.kt`）
  - `core/plugin/` 的 `PluginManager` / `ManagedNodeRuntime` / `PluginNetworkGuard` / `AgentPluginLoader` / `PluginStorage`
  - `core/tools/` 的 `local/appconfig/`（19 文件）、`mcp/`（11 文件）、`permission/`（2 文件）及大部分 `local/`（`feature/tools` 甚至声明了依赖但 0 导入）
  - `core/workenv/` 的 `git/`、`sandbox/`、`tool/`（13 文件）与 `ManagedRipgrepRuntime.kt`
  - `core/domain/` 的 `harness/`（6）、`lifecycle/`（6）、`toolloop/`（2）、`prompt/macro/`（37 文件）与大部分 `prompt/pipeline/`
  - `BackendRouterModule.kt:63-65` 中抛异常的占位 `localClientLazy`
