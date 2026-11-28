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
-keep class com.mine.mio.core.plugin.PluginSettingSpec { *; }
-keep class com.mine.mio.core.plugin.PluginToolSpec { *; }
-keep class com.mine.mio.core.plugin.PluginRuntimeSpec { *; }
-keep class com.mine.mio.core.plugin.PluginUiSpec { *; }
-keep class com.mine.mio.core.comfy.** { *; }
-keep class com.mine.mio.core.model.SessionPermission { *; }
-keep class com.mine.mio.core.model.SessionPermissionState { *; }
-keep class com.mine.mio.core.model.TodoItem { *; }
-keep class com.mine.mio.core.model.TodoStatus { *; }
-keep class com.mine.mio.core.model.TodoPriority { *; }
-keep class com.mine.mio.core.model.RunSource { *; }
