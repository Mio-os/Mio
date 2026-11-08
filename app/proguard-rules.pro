# MineChat 混淆规则（骨架，后续按需补充）

# ── coil-gif 动态图解码器（2026-10-23）────────────────────────────────────────
# 显式注册在 MineChatApp 的 SingletonImageLoader 里，但 R8 会通过「分支求值 + 未使用字段
# 剥离」把整包裁掉：AnimatedImageDecoder 的静态字段只在 decode 路径内被读，R8 认为
# `ImageDecoder.decodeDrawable` 那条分支不可达（它看不到 `@RequiresApi(28)` 与
# `Build.VERSION.SDK_INT` 的运行时语义）。
# 后果（已实证）：release 包里动态 WebP / GIF 只显示首帧，debug 正常 —— 典型「只有出包才坏」。
# 保法：整包 keep 类与成员，禁 stripping；`-dontwarn` 防 26/27 机上 ImageDecoder 引用告警。
-keep class coil3.gif.** { *; }
-dontwarn coil3.gif.**

# Rhino（core:plugin）引用 java.beans.*——桌面 JVM 类库，Android 缺席，仅 JSON 转换器反射路径用到，运行期不可达
-dontwarn java.beans.**
