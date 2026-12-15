# 构建、门禁与运维手册

> **状态**：CANONICAL · **最后核对**：2026-12-16 · **覆盖范围**：Android / JVM / Rust / Desktop

---

## 1. 全平台验证与门禁命令

| 范围 | 构建与测试 | 机械门禁 |
|---|---|---|
| **文档、契约与卫生** | `python tools/check_docs_and_contracts.py` | `./gradlew docGate contractGate hygieneGate` |
| **Rust 真核** | `cd core-rs; cargo check --workspace; cargo test --workspace` | `cargo clippy --workspace --all-targets -- -D warnings` |
| **Android / JVM** | `./gradlew :app:compileDebugKotlin :server:compileKotlin :core:remote:test` | `./gradlew lineGate architectureBoundaryGate popoverGate` |
| **桌面端** | `cd desktop; pnpm test; pnpm build` | `cd desktop; pnpm check`（含 18 项门禁与真实最新 Sidecar 契约互测） |

### `lineGate` 外来源码豁免名册（唯一权威源）
| 名册 | 路径 | 纪律 |
|---|---|---|
| `renderengine` vendored | `client/renderengine/src/main/java/org/intellij/markdown/` | 保留上游包名，只读为主，本地修改标 `[Mio patch]` |
| MCU 色彩移植树 | `client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/color/` | 保留 Apache 2.0 版权块，与上游 1:1 对应不拆文件 |

---

## 2. 构建产物与签名

- **纯本地 Git**：全仓在 `main` 本地提交，不建/不推远端；`core.autocrlf = false`；**`keystore/` 绝不入库**。
- **Android Release 签名**：配置在 `keystore/keystore.properties`（键名全大写：`STORE_FILE`、`STORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`），缺失自动回退 debug 签名。
- **Android Rust 动态库（16KB 对齐 + 瘦身）**：执行 `powershell -ExecutionPolicy Bypass -File core-rs\scripts\build-android-so.ps1 -Profile release`（开启 `opt-level = "z"` + `lto = "fat"` + 关闭 Rust/C 废 `.eh_frame` 展开表），输出至 `platform/android/rustcore/src/main/jniLibs/arm64-v8a/libmio_ffi.so`。
- **桌面端便携包**：执行 `desktop/scripts/build-portable.ps1`（含 `mio-server-rs.exe` Sidecar 与已瘦身 `Mio.exe`：`src-tauri` Release LTO/strip + Vite 构建期裁剪 Shiki 至 48 常用语言与双主题，保留既有 `data\` 目录）。
- **Android 静态资源与原生二进制**：
  - 品牌 SVG 放 `client/designsystem/src/main/assets/icons/{provider,model,tools}/`；`drawable` 前缀为 `ic_` / `bg_` / `divider_` / `selector_` / `img_`。
  - Android 10+ W^X 限制下第三方可执行文件须以 `lib*.so` 放入对应平台模块 `src/main/jniLibs/arm64-v8a/`，`app/build.gradle.kts` 保留 `useLegacyPackaging = true`，新增/替换须同步登记该模块 `NOTICE.md`。

---

## 3. 真机装包与验收分工

- **装机命令**：先跑 `adb devices -l`，一律带 `-s <serial>` 执行 `adb install -r -s <serial> <apk>`（同包覆盖保数据）；装后用 `adb shell dumpsys package com.mine.mio | Select-String lastUpdateTime` 核对生效时间。
  - 主力验收机：`RMX3823`（`ca772abf`，Android 16）
  - 专用 Root 测试机：`PEFM00`（`ZSOVCETOU8RGSO69`，Android 10 Root）
  - 涉及卸载清数据必须提前预告用户。
- **UI 验收分工**：改完 UI 默认交付代码、验证结果与简明验收清单；仅在用户明确要求时接管真机或桌面窗口实测。

---

## 4. 外网抓取代理兜底

定点抓取外网被本机 Clash `fake-ip` 拦下时，读取注册表 `HKCU\Software\Microsoft\Windows\CurrentVersion\Internet Settings` 的 `ProxyServer`（通常 `127.0.0.1:7897`），通过 Python `urllib.request.ProxyHandler` 拉取；仍不通则停下汇报。
