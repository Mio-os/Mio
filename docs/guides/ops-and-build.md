# 构建、门禁与运维手册

> **状态**：CANONICAL · **最后核对**：2026-12-23 · **覆盖范围**：Rust 真核 / Android / Desktop / Web

---

## 1. 全平台验证与门禁命令

| 范围 | 构建与测试 | 机械门禁 |
|---|---|---|
| **文档、契约与卫生** | `python tools/check_docs_and_contracts.py` · `python tools/test_gates.py` | `./gradlew docGate contractGate hygieneGate`（`pre-commit` 自动跑） |
| **Rust 真核** | `cd core-rs; cargo check --workspace; cargo test --workspace` | `cargo clippy --workspace --all-targets -- -D warnings` |
| **Android** | `./gradlew :app:compileDebugKotlin :core:remote:test` | `./gradlew lineGate architectureBoundaryGate popoverGate dimensGate` |
| **桌面端** | `cd desktop; pnpm test; pnpm build` | `cd desktop; pnpm check`（含 **23 项**架构门禁与真实最新 Sidecar 契约互测） |
| **官网与下载站** | `cd website; pnpm.cmd test; pnpm.cmd build` | `.\website\scripts\publish-release.ps1`（R2 发版自动归档历史）· `.\website\scripts\check-stats.ps1`（D1 匿名下载统计） |
| **提供商词典代码生成** | `python tools/codegen/generate_provider_catalog.py` | 同步 `provider_catalog.json` → Kotlin & TypeScript |

### `lineGate` 外来源码与生成代码豁免名册（唯一权威源）
| 名册 | 路径 | 纪律 |
|---|---|---|
| `renderengine` vendored | `client/renderengine/src/main/java/org/intellij/markdown/` | 保留上游包名，只读为主，本地修改标 `[Mio patch]` |
| MCU 色彩移植树 | `client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/color/` | 保留 Apache 2.0 版权块，与上游 1:1 对应不拆文件 |
| Desktop 生成产物 | `desktop/src/api/generated/` | 由 `pre_commit_check.py` 与 `desktop/scripts/check-gates.mjs` 共同豁免行数检查 |

---

## 2. 构建产物与签名

- **Git 主干与私有远端**：全仓主干 `main` 已绑定 GitHub 私有仓库 `origin`（`Mr060805/Mio`），`core.autocrlf = false`；默认本地验证并经 `pre-commit` 物理门禁提交，推远端须显式执行；云端轻量门禁由 `.github/workflows/gates.yml` 自动守护；**`keystore/`、`website/.env.local`、`.env*` 与 `local.properties` 绝不入库**。
- **Android Release 签名**：配置在 `keystore/keystore.properties`（键名全大写：`STORE_FILE`、`STORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`），本地缺失自动回退 debug 签名；传 `-PmioRequireReleaseSigning=true`（或 `MIO_REQUIRE_RELEASE_SIGNING=true`）时启用 Fail-Closed 硬拦截，缺任一凭据或证书文件即拒打。另支持 `-PmioVersionName` / `-PmioVersionCode` 注入本次构建版本。
- **Android Rust 动态库（16KB 对齐 + 瘦身）**：Windows 执行 `powershell -ExecutionPolicy Bypass -File core-rs\scripts\build-android-so.ps1 -Profile release`，Linux/macOS（及 CI）执行 `bash core-rs/scripts/build-android-so.sh release`（`opt-level = "z"` + `lto = "fat"` + 关 `.eh_frame` + `0x4000` ELF 对齐门禁），输出至 `platform/android/rustcore/src/main/jniLibs/arm64-v8a/libmio_ffi.so`。
- **桌面端便携包**：执行 `desktop/scripts/build-portable.ps1`（含 `mio-server-rs.exe` Sidecar 与已瘦身 `Mio.exe`：LTO/strip + Vite `mioSlimShikiPlugin` 裁剪 Shiki 至 48 语言/2 主题，保留既有 `data\` 目录）。
- **云端自动打包与双通道发版（[.github/workflows/release.yml](../../.github/workflows/release.yml)）**：支持**本地推 `v*` 标签**与 **GitHub Actions 手动点按钮**（`workflow_dispatch`，自动校验并创建 Tag）双触发；版本号由 [tools/release_version.py](../../tools/release_version.py) 统一跟随标签并计算单调递增 Android `versionCode`；并行在 Linux 编正式签名 Android Release APK（未配正式签名 Secrets 直接 Fail-Closed 中止 + `apksigner` 反 Debug 校验）与 Windows 编绿色便携 ZIP；自动创建 GitHub Release（附 `SHA256SUMS.txt`）并调用 `website/scripts/publish-release.mjs` 同步上线至 `https://mio.minestars.cn`。需在仓库 Actions Secrets 配置：`ANDROID_KEYSTORE_BASE64`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS`、`ANDROID_KEY_PASSWORD` 与 `MIO_RELEASE_TOKEN`。
- **官网与安装包分发（`website/` → `https://mio.minestars.cn`）**：基于 Cloudflare Workers + Static Assets、R2 桶 `mio-releases` 与 D1 匿名统计库 `mio-site-stats`，包含首页 `/`、使用指南 `/guide`、更新日志与历史回退 `/changelog`、隐私声明 `/privacy`、自定义 `404.html` 及 `og-image.png`；本地发版密钥存放在被 `.gitignore` 忽略的 `website/.env.local`（`MIO_RELEASE_TOKEN`）。打完 Android Release APK 或 Windows 便携 ZIP 后运行 `.\website\scripts\publish-release.ps1` 自动算 SHA-256、上传并把上一版归档进 `/api/releases.json` 的 `history`；运行 `.\website\scripts\check-stats.ps1` 可查询近 30 天匿名下载统计。桌面端与 Android 客户端设置页均已接入只读 `/api/releases.json` 的「版本与更新」本地版本比对闭环。
- **Android 静态资源与原生二进制**：
  - 品牌 SVG 放 `client/designsystem/src/main/assets/icons/{provider,model,tools}/`；`drawable` 前缀为 `ic_` / `bg_` / `divider_` / `selector_` / `img_`；
  - Android 10+ W^X 下原生可执行文件须以 `lib*.so` 放入对应平台模块 `src/main/jniLibs/arm64-v8a/`，`app/build.gradle.kts` 保留 `useLegacyPackaging = true`，新增/替换须同步登记该模块 `NOTICE.md`。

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

## 5. 现役 `MIO_*` 运行时环境变量速查表（已清除全部退役 JVM 变量）

### 服务端启动、鉴权与 Web 托管
| 环境变量 | 生效范围 | 说明（CLI 参数优先级高于环境变量） |
|---|---|---|
| `MIO_DATA_DIR` | Rust 服务端 | 节点数据根目录（对应 `--data-dir`） |
| `MIO_HOST` | Rust 服务端 | 监听地址，默认 `127.0.0.1`（对应 `--host` / `--expose-lan`） |
| `MIO_PORT` | Rust 服务端 | 监听端口，默认 `8765`；`0` 表示 OS 分配随机端口（对应 `--port`） |
| `MIO_SERVER_TOKEN` | Rust 服务端 / Sidecar | API Bearer 鉴权令牌（Sidecar 严禁走 `--token` CLI，仅用此环境变量；沙箱子进程自动剥离） |
| `MIO_NODE_NAME` | Rust 服务端 | 节点展示名称（对应 `--name`） |
| `MIO_WEB_DIR` | Rust 服务端 | 同端口托管的外置静态 Web UI `dist` 目录（对应 `--web-dir`） |
| `MIO_WEB_PASSWORD` | Rust 服务端 | 历史兼容口令：仅首次部署尚无管理员时自动以 Argon2id 播种默认 `admin` 账号（对应 `--web-password`） |
| `MIO_SETUP_CODE` | Rust 服务端 | 预置首次部署 OOBE 一次性初始化引导码，防公网抢注（对应 `--setup-code`；未设时自动生成并打印至终端） |
| `MIO_HIDE_LOCK_PROFILE` | Rust 服务端 | 设为 `1`/`true`/`yes`/`on`（大小写不敏感，经 `parse_env_bool`）隐藏未登录锁屏头像、昵称与锁屏壁纸 |
| `MIO_TRUST_PROXY` | Rust 服务端 | 设为 `1`/`true`/`yes`/`on`（大小写不敏感，经 `parse_env_bool`）信任反代头用于 `Secure` Cookie 与限流键 |
| `MIO_CORS_ALLOWED_ORIGINS` | Rust 服务端 | 额外允许跨域 Origin 白名单（逗号分隔，自动剥离 `*`） |

### 宿主机、测试与调试
| 环境变量 | 生效范围 | 说明 |
|---|---|---|
| `MIO_CHROME_PATH` | Rust Desktop CDP | 显式指定桌面端 CDP 浏览器（Chrome/Chromium/Edge）路径 |
| `MIO_SERVER_RS_PATH` | Tauri Desktop | 覆盖 Tauri 查找 `mio-server-rs` Sidecar 可执行文件的最高优先级路径 |
| `MIO_SIDECAR_BIN` | Desktop Vitest | 真 Sidecar 契约互测指定后端二进制路径 |
| `MIO_ENABLE_TOOL_HARNESS` | Rust 服务端 | 严格等于 `1` 时开启 `/api/v1/debug/tools*` 内循环工具调试桥（默认 `404`） |

### 沙箱与工作区 `.mio/hooks.json` 注入变量（内核写入、子进程只读）
| 环境变量 | 注入方 | 说明 |
|---|---|---|
| `MIO_SANDBOX` / `MIO_SANDBOX_ROOT` / `MIO_SANDBOX_CWD` | Rust OS 沙箱 | 沙箱底座标识、允许读写的工作区根与 Windows AppContainer 子进程工作目录 |
| `MIO_HOOK_EVENT` / `MIO_HOOK_PAYLOAD` / `MIO_HOOK_TOOL` | Rust 工作区钩子 | 触发事件名、JSON 载荷（硬截断 **16 KiB** 防 Windows 32 KiB 环境块 `E2BIG`）与工具名 |
