# Shizuku UserService（M3 ADB 通道）：MobileShellService 由 Shizuku 按 ComponentName 反射加载，
# AIDL Stub 按名匹配 binder —— 混淆即断链，全量 keep。
-keep class com.mine.minechat.core.mobile.MobileShellService { *; }
-keep interface com.mine.minechat.core.mobile.IMobileShellService { *; }
-keep class com.mine.minechat.core.mobile.IMobileShellService$* { *; }
