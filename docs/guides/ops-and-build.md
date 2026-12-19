# 构建、门禁与运维手册

> **状态**：CANONICAL · **最后核对**：2026-12-18 · **覆盖范围**：Android / JVM / Rust / Desktop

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

---

## 5. `MIO_*` 运行时环境变量速查表

### 服务端启动、鉴权与 Web 托管
| 环境变量 | 生效核 | 说明（CLI 参数优先级高于环境变量） |
|---|---|---|
| `MIO_DATA_DIR` | Rust / JVM | 节点数据根目录（存 `databases/`、`workenv/`、`skills/` 等；对应 `--data-dir`） |
| `MIO_HOST` | Rust / JVM | 监听地址，默认 `127.0.0.1`（对应 `--host` / `--expose-lan`） |
| `MIO_PORT` | Rust / JVM | 监听端口，默认 `8765`；`0` 表示由 OS 分配随机端口（对应 `--port`） |
| `MIO_SERVER_TOKEN` | Rust / JVM | API Bearer 鉴权令牌（对应 `--token`；沙箱子进程会自动剥离防泄漏） |
| `MIO_NODE_NAME` | Rust / JVM | 节点展示名称（对应 `--name`） |
| `MIO_WEB_DIR` | Rust | 同端口托管的外置静态 Web UI `dist` 目录（对应 `--web-dir`） |
| `MIO_WEB_PASSWORD` | Rust | 外置 Web UI 专用锁屏口令；未设置时复用服务端 Token（对应 `--web-password`） |
| `MIO_HIDE_LOCK_PROFILE` | Rust | 设为 `1`/`true`/`yes` 时在未登录锁屏界面隐藏用户头像与昵称（公网隐身部署） |
| `MIO_TRUST_PROXY` | Rust | 设为 `1`/`true`/`TRUE`/`yes` 时信任反代头（`X-Forwarded-Proto`/`Forwarded`/`X-Forwarded-For`/`X-Real-IP`），用于 `Secure` Cookie 与防爆破限流键判定 |
| `MIO_CORS_ALLOWED_ORIGINS` | Rust | 额外允许跨域访问的来源白名单（逗号分隔，如 `https://mio.example.com`）；默认仅放行本机回环、Tauri 壳与同 `Host` 来源 |

### 运行时装配、调试与主密钥互通
| 环境变量 | 生效核 | 说明 |
|---|---|---|
| `MIO_AUTO_RUNTIME` | JVM | 托管运行时自动下载开关；设为 `0`/`false`/`no`/`off` 关闭（对应 `--no-auto-runtime`） |
| `MIO_WORKSPACE_DIR` | JVM | 默认宿主机工作区根目录（对应 `--workspace-dir`） |
| `MIO_PLATFORM` | JVM | 覆盖宿主机平台识别（`linux` 或 `windows`；对应 `--platform`） |
| `MIO_ENABLE_TOOL_HARNESS` | Rust | 严格等于 `1` 时向隔离调试/测试实例开放 `/api/v1/debug/tools*` 内循环直调桥（未开启一律 `404`） |
| `MIO_DPAPI_KEY_FILE` | JVM (Windows) | JVM 桌面节点调用 PowerShell DPAPI 解封 Rust `master.key.dpapi` 时内部传入的密文路径 |

### 沙箱隔离与工作区 `.mio/hooks.json` 注入变量（内核写入、子进程只读）
| 环境变量 | 注入方 | 说明 |
|---|---|---|
| `MIO_SANDBOX` | Rust / JVM 沙箱 | 标记命令运行于受限沙箱模式及底座标识 |
| `MIO_SANDBOX_ROOT` | Rust / JVM 沙箱 | 受限子进程唯一允许读写的工作区根目录绝对路径 |
| `MIO_SANDBOX_OFFLINE` | JVM (Android PRoot) | 断网策略（`sandboxNetwork=deny`）下设为 `1` |
| `MIO_HOOK_EVENT` | Rust / JVM 钩子 | 触发当前 `.mio/hooks.json` 命令的生命周期事件名（如 `tool.before`） |
| `MIO_HOOK_PAYLOAD` | Rust 钩子 | 序列化后的钩子事件 JSON 载荷 |
| `MIO_HOOK_TOOL` | Rust 钩子 | 工具类钩子事件对应的工具名（JVM 侧注入同名语义变量 `MIO_TOOL_NAME`） |
| `MIO_HOOK_CWD` / `MIO_HOOK_RUN_ID` / `MIO_HOOK_SESSION_ID` / `MIO_HOOK_WORKSPACE_ID` | JVM 钩子 | 当前工作目录、Run ID、会话 ID 与工作区/环境 ID |

### 托管浏览器、Node.js 与 Ripgrep 路径及镜像源
| 环境变量 | 生效核 | 说明 |
|---|---|---|
| `MIO_BROWSER_BIN` | JVM | 显式指定 Chromium/Chrome/Edge 二进制路径（对应 `--browser-bin`） |
| `MIO_CHROME_PATH` | Rust Desktop CDP | 显式指定桌面端 CDP 进程使用的 Chrome/Chromium/Edge 路径 |
| `MIO_CHROMIUM_MIRROR` | JVM | Chrome for Testing 托管下载自定义镜像源前缀（优先于默认镜像） |
| `MIO_NODE_BIN` | JVM | 显式指定 Node.js `>= 22.13` 可执行文件路径（对应 `--node-bin`） |
| `MIO_NODE_MIRROR` | JVM | 托管 Node.js 便携版下载自定义镜像源前缀 |
| `MIO_RG_MIRROR` / `MIO_RG_URL` | JVM | 托管 ripgrep（`rg`）自定义镜像目录前缀或压缩包直链 |
