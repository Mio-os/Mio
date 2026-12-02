# Mio 混淆规则（骨架，后续按需补充）

# ── coil-gif 动态图解码器（2026-10-23）────────────────────────────────────────
# 显式注册在 MioApp 的 SingletonImageLoader 里，但 R8 会通过「分支求值 + 未使用字段
# 剥离」把整包裁掉：AnimatedImageDecoder 的静态字段只在 decode 路径内被读，R8 认为
# `ImageDecoder.decodeDrawable` 那条分支不可达（它看不到 `@RequiresApi(28)` 与
# `Build.VERSION.SDK_INT` 的运行时语义）。
# 后果（已实证）：release 包里动态 WebP / GIF 只显示首帧，debug 正常 —— 典型「只有出包才坏」。
# 保法：整包 keep 类与成员，禁 stripping；`-dontwarn` 防 26/27 机上 ImageDecoder 引用告警。
-keep class coil3.gif.** { *; }
-dontwarn coil3.gif.**

# ── JvmMediaCodec 桌面默认实现（2026-11-27）──────────────────────────────────
# Android 运行期由 core:tools-android 注入 AndroidMediaCodec，JvmMediaCodec 仅在桌面 JVM 路径生效；
# 避免 R8 对 android.jar 缺失的 java.awt / javax.imageio 报缺失类告警。
-dontwarn java.awt.**
-dontwarn javax.imageio.**

# ── JVM 9+ ProcessHandle 进程树收割（2026-11-28）─────────────────────────────
# OneShotRunner 与 NodeJsSandboxEngine 使用 runCatching 包裹 Process.toHandle()，
# 在桌面 JVM 递归收割子进程树，在 Android 上静默退回 destroyForcibly()。
-dontwarn java.lang.ProcessHandle

# ── 远端协议 DTO 与密封事件多态序列化保活（2026-11-28）────────────────────────
# core:server-api 为纯 JVM 模块不自带 Android consumer proguard；
# 保留全部 @Serializable DTO / ServerEvent 密封子类及 ChatMessagePart 多态反序列化元数据。
-keep class com.mine.mio.core.server.api.** { *; }
-keep class com.mine.mio.core.model.ChatMessagePart { *; }
-keep class com.mine.mio.core.model.ChatMessagePart$** { *; }
-keep class com.mine.mio.core.model.LinuxEnvStatus { *; }
-keep class com.mine.mio.core.model.LinuxEnvStatus$** { *; }
-keep class com.mine.mio.core.model.DataBackupResult { *; }
-keep class com.mine.mio.core.model.DataBackupResult$** { *; }
-keep class com.mine.mio.core.plugin.PluginManifest { *; }
-keep class com.mine.mio.core.plugin.PluginSettingType { *; }
-keep class com.mine.mio.core.plugin.PluginSettingSpec { *; }
-keep class com.mine.mio.core.plugin.PluginToolSpec { *; }
-keep class com.mine.mio.core.plugin.PluginRuntimeSpec { *; }
-keep class com.mine.mio.core.plugin.PluginUiSpec { *; }
-keep class com.mine.mio.core.plugin.PluginHookSpec { *; }
-keep class com.mine.mio.core.plugin.PluginCommandSpec { *; }
-keep class com.mine.mio.core.comfy.** { *; }
-keep class com.mine.mio.core.model.SessionPermission { *; }
-keep class com.mine.mio.core.model.SessionPermissionState { *; }
-keep class com.mine.mio.core.model.TodoItem { *; }
-keep class com.mine.mio.core.model.TodoStatus { *; }
-keep class com.mine.mio.core.model.TodoPriority { *; }
-keep class com.mine.mio.core.model.RunSource { *; }
-keep class com.mine.mio.core.model.UsageStats { *; }
-keep class com.mine.mio.core.model.UsageMetrics { *; }
-keep class com.mine.mio.core.model.DailyUsagePoint { *; }
-keep class com.mine.mio.core.model.AssistantUsageSummary { *; }
-keep class com.mine.mio.core.model.ModelUsageSummary { *; }
-keep class com.mine.mio.core.model.UsageNodeProfile { *; }
-keep class com.mine.mio.core.model.ClientActivityStats { *; }
-keep class com.mine.mio.core.model.AutomationTask { *; }
-keep class com.mine.mio.core.model.AutomationKind { *; }
-keep class com.mine.mio.core.model.ExecutionKind { *; }
-keep class com.mine.mio.core.model.AutomationAction { *; }
-keep class com.mine.mio.core.model.AutomationPosition { *; }
-keep class com.mine.mio.core.model.AutomationTrigger { *; }
-keep class com.mine.mio.core.model.AutomationTrigger$** { *; }
-keep class com.mine.mio.core.model.AutomationRecipe { *; }
-keep class com.mine.mio.core.model.DispatchMode { *; }
-keep class com.mine.mio.core.model.AutomationHistory { *; }
-keep class com.mine.mio.core.model.AutomationRun { *; }
-keep class com.mine.mio.core.model.AutomationRunStatus { *; }
-keep class com.mine.mio.core.model.AgentConfigOverrides { *; }
-keep class com.mine.mio.core.model.AgentConfigScope { *; }
-keep class com.mine.mio.core.model.AgentConfigSource { *; }
-keep class com.mine.mio.core.model.AgentConfigBaseline { *; }
-keep class com.mine.mio.core.model.FrozenAgentConfig { *; }
-keep class com.mine.mio.core.model.FlowGraph { *; }
-keep class com.mine.mio.core.model.FlowNode { *; }
-keep class com.mine.mio.core.model.FlowNode$** { *; }
-keep class com.mine.mio.core.model.FlowEdge { *; }
-keep class com.mine.mio.core.model.FlowInfoTask { *; }
-keep class com.mine.mio.core.model.FlowExecution { *; }
-keep class com.mine.mio.core.model.FlowExecution$** { *; }
-keep class com.mine.mio.core.model.MemoryWriteResult { *; }
-keep class com.mine.mio.core.model.MemoryWriteResult$** { *; }
-keep class com.mine.mio.core.model.session.SessionEvent { *; }
-keep class com.mine.mio.core.model.session.SessionEvent$** { *; }
-keep class com.mine.mio.core.model.NodeFileStat { *; }
-keep class com.mine.mio.core.model.NodeFileText { *; }
-keep class com.mine.mio.core.model.StoredDocument { *; }

# ── Ktor Server CIO on Android（2026-11-29）────────────────────────────────────
# Ktor 调试探测 IntellijIdeaDebugDetector 在 try/catch 中引用桌面 JVM 的 java.lang.management，
# Android 运行期无此包且自动降级 false；同时保活本机 Server 配置/运行态序列化 DTO。
-dontwarn java.lang.management.ManagementFactory
-dontwarn java.lang.management.RuntimeMXBean
-keep class com.mine.mio.server.StoredLocalServerConfig { *; }
-keep class com.mine.mio.server.StoredLocalServerConfig$** { *; }
-keep class com.mine.mio.server.LocalServerRuntimeStatus { *; }
-keep class com.mine.mio.server.LocalServerRuntimeStatus$** { *; }

# ── 液态玻璃 / 毛玻璃渲染库保活（2026-12-01）──────────────────────────────────
# backdrop-android 未自带 consumer proguard，防止 R8 裁剪或混淆 AGSL RuntimeShader / ModifierNode。
-keep class com.kyant.backdrop.** { *; }
-dontwarn com.kyant.backdrop.**
-keep class dev.chrisbanes.haze.** { *; }
-dontwarn dev.chrisbanes.haze.**

# ── MioClient 单总插座热切代理接口保活（2026-12-02）─────────────────────────────
# SwitchablePortFactory 通过 Proxy.newProxyInstance 统一分流 68 个节点端口；
# 保留接口契约防止 R8 垂直合并或裁剪接口方法。
-keep interface com.mine.mio.core.domain.** { *; }
-keep interface com.mine.mio.core.plugin.PluginStore { *; }
