# platform/android/AGENTS.md — Android 宿主机插头与 Rust FFI 规约

> 本目录是 Android 宿主机私有能力实现层（Rust C-ABI/JNI 桥 `rustcore`、WebView 浏览器桥 `browser`、PRoot/Shell `workenv-android`、无障碍与设备桥 `mobile`）。

## 验证命令（改完必跑）

```powershell
./gradlew :platform:android:rustcore:testDebugUnitTest :platform:android:browser:testDebugUnitTest :platform:android:mobile:testDebugUnitTest :app:compileDebugKotlin
./gradlew lineGate architectureBoundaryGate
# 若修改了 core-rs 生产代码，必须重编 16KB 对齐 Release .so：
powershell -File core-rs/scripts/build-android-so.ps1
```

## 硬红线

1. **所有 OS 特例收口至此**：Android 受限目录（`/data/local/tmp`、`Android/data`、`Android/obb`）、SELinux 可写缓存目录（`cacheDir`）、存储权限提示与设备无障碍桥只能在此层实现，经 `AndroidWorkEnvFactory` / `AndroidRustHostBridge` 注入公共核。
2. **16KB ELF 对齐与防旧包**：`rustcore/src/main/jniLibs/arm64-v8a/libmio_ffi.so` 必须使用 Release 模式（`opt-level = "z"` + `lto = "fat"` + 禁用 unwind tables + 16KB 页对齐）重编并校验提交戳，严禁把 Debug 或过期 `.so` 打入 APK。
3. **低版本 WebView 兼容（Chromium 77+）**：`browser` 注入脚本（`browser-{frames,content,use}.js`）必须严守 ES2019 语法，不依赖 `MULTI_PROFILE`，缺失隔离世界时安全降级 `COMPAT_MAIN_WORLD` 主世界兼容桥；跨宿主命令组装必须经单一纯函数校验协议头与 URL 白名单（拒收 `javascript:`/`file:`/`data:`）。
4. **真机验收纪律**：涉及 Android FFI、原生桥或关键 UI 修复时，优先通过 `adb` 在真机核验 Compose 无障碍节点树交互并断言 `logcat` 零 Fatal / 零 ANR / 零 Native 崩溃。
