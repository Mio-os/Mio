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

# Rhino（core:plugin）整包 keep：解释器/代码生成器/桥接类（Interpreter / optimizer.CodeGen / VMBridge 等）经
# Kit.classOrNull 字符串反射按需加载——R8 树摇只看直接引用，字符串不可见 ⇒ 被裁 ⇒ classOrNull 返 null ⇒
# compileString 拿 null Class 调 getDeclaredConstructor 即 NPE（2026-11-09 真机定罪：装 jsonlens 插件即崩）。
# -dontwarn 只消警告不保类；Rhino 是反射重度用户，整包 keep 防下一个地雷。
-keep class org.mozilla.javascript.** { *; }
# Rhino 整包 keep 后其对桌面 JVM dynalink（jdk.dynalink.*，Android 缺席）的可选集成引用变可见——运行期不可达，消警
-dontwarn jdk.dynalink.**
