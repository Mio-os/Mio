# 构建、打包与运维手册

> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：各端验证命令、原生二进制与安装包打包、真机装机及 `MIO_*` 运行时环境变量

发版与打包实操清单可直接调用技能 [mio-release](../../.agents/skills/mio-release/SKILL.md)。

---

## 1. 各端验证与代码生成命令

| 范围 | 构建与测试 | 静态与架构门禁 |
|---|---|---|
| **文档、契约与代码卫生** | `python tools/check_docs_and_contracts.py` | `python tools/test_gates.py`（或 `./gradlew docGate contractGate hygieneGate`） |
| **Rust 核心** | `cd core-rs; cargo check --workspace; cargo test --workspace` | `cd core-rs; cargo clippy --workspace --all-targets -- -D warnings` |
| **Android** | `./gradlew :app:compileDebugKotlin :core:remote:test` | `./gradlew lineGate architectureBoundaryGate popoverGate dimensGate` |
| **桌面端 / Web** | `cd desktop; pnpm test; pnpm build` | `cd desktop; pnpm check`（23 项架构门禁 + 真 Sidecar 互测） |
| **官网与下载站** | `cd website; pnpm.cmd test; pnpm.cmd build` | `.\website\scripts\publish-release.ps1 -DryRun` · `.\website\scripts\check-stats.ps1` |
| **提供商词典代码生成** | `python tools/codegen/generate_provider_catalog.py` | 由 `provider_catalog.json` 生成 Kotlin 与 TypeScript 词典 |

### 行数门禁豁免路径
以下外来源码或自动生成目录豁免单文件行数上限：
- `client/renderengine/src/main/java/org/intellij/markdown/`（JetBrains Markdown 外来源码，本地补丁标注 `[Mio patch]`）
- `client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/color/`（Material Color Utilities 移植代码，保持与上游文件一一对应）
- `desktop/src/api/generated/`（脚本自动生成的 TypeScript 类型与词典）

---

## 2. 打包、签名与发布流水线

- **仓库分支与凭证安全**：主干 `main` 绑定私有远端 `origin`（`Mr060805/Mio`），`core.autocrlf = false`。日常开发在本地通过 `pre-commit` 验证提交，推远端需明确指令；`keystore/`、`website/.env.local`、`.env*` 与 `local.properties` 严禁入库。
- **Android `libmio_ffi.so`（16KB 页对齐 + 体积裁剪）**：
  - Windows：`powershell -ExecutionPolicy Bypass -File core-rs\scripts\build-android-so.ps1 -Profile release`
  - Linux / macOS：`bash core-rs/scripts/build-android-so.sh release`
  - 开启 `opt-level = "z"`、`lto = "fat"`、关闭 unwind 表并强制校验 `0x4000` ELF 对齐，输出至 `platform/android/rustcore/src/main/jniLibs/arm64-v8a/libmio_ffi.so`。
- **Android Release 签名**：读取 `keystore/keystore.properties`（`STORE_FILE`、`STORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`）。本地无证书时默认回退 debug 签名；正式发包传 `-PmioRequireReleaseSigning=true`（或环境变量 `MIO_REQUIRE_RELEASE_SIGNING=true`），缺证书立即报错中止。可通过 `-PmioVersionName` / `-PmioVersionCode` 注入版本号。
- **Android 原生二进制打包约定**：Android 10+ W^X 限制下，随包可执行二进制需以 `lib*.so` 命名放入对应平台模块的 `src/main/jniLibs/arm64-v8a/`，`app/build.gradle.kts` 保持 `useLegacyPackaging = true`，新增或更新二进制同步记录在模块 `NOTICE.md`。
- **Windows 桌面便携包**：运行 `desktop/scripts/build-portable.ps1`，自动编译最新 `mio-server-rs.exe` Sidecar 与开启 LTO/strip + Shiki 语法包裁剪后的 `Mio.exe`，保留既有 `data\` 用户目录。
- **GitHub Actions 自动发版（[.github/workflows/release.yml](../../.github/workflows/release.yml)）**：支持推送 `v*` 标签或手动 `workflow_dispatch` 触发，经 [release_version.py](../../tools/release_version.py) 统一计算版本号与递增 `versionCode`，并行打包正式签名 Android APK 与 Windows 便携 ZIP，发布 GitHub Release（附 `SHA256SUMS.txt`）并自动同步至 `https://mio.minestars.cn`。
- **官网手工发版与下载统计（`website/`）**：基于 Cloudflare Workers + R2（`mio-releases`）+ D1（`mio-site-stats`）。本地密钥放在 `website/.env.local`（`MIO_RELEASE_TOKEN`），运行 `.\website\scripts\publish-release.ps1` 上传新包并归档旧版至 `/api/releases.json` 的 `history`；运行 `.\website\scripts\check-stats.ps1` 查看匿名下载统计。

---

## 3. 真机安装与本机代理兜底

- **真机 `adb` 覆盖安装**：先运行 `adb devices -l`，始终带 `-s <serial>` 执行 `adb install -r -s <serial> <apk>` 保留应用数据，装完用 `adb shell dumpsys package com.mine.mio | Select-String lastUpdateTime` 确认更新时间（主力机 `ca772abf` RMX3823 Android 16；Root 测试机 `ZSOVCETOU8RGSO69` PEFM00 Android 10）。涉及卸载清库必须先征得用户同意。
- **本机外网请求代理兜底**：在开发机用脚本抓取外网文档遇到 Clash `fake-ip` 超时时，可读取注册表 `HKCU\Software\Microsoft\Windows\CurrentVersion\Internet Settings` 的 `ProxyServer`（常为 `127.0.0.1:7897`）配置 `ProxyHandler` 重试；仍不通时直接汇报，不做绕过探测。

---

## 4. `MIO_*` 运行时环境变量速查

### 服务端启动、鉴权与 Web 托管
| 环境变量 | 作用范围 | 说明（同名 CLI 参数优先级更高） |
|---|---|---|
| `MIO_DATA_DIR` | Rust 服务端 | 节点数据根目录（对应 `--data-dir`） |
| `MIO_HOST` | Rust 服务端 | 监听地址，默认 `127.0.0.1`（对应 `--host` / `--expose-lan`） |
| `MIO_PORT` | Rust 服务端 | 监听端口，默认 `8765`；`0` 为系统分配随机端口（对应 `--port`） |
| `MIO_SERVER_TOKEN` | Rust 服务端 / Sidecar | API Bearer 令牌（桌面 Sidecar 仅通过此环境变量传入，不走命令行参数；沙箱子进程自动剥离） |
| `MIO_NODE_NAME` | Rust 服务端 | 节点显示名称（对应 `--name`） |
| `MIO_WEB_DIR` | Rust 服务端 | 同端口托管的静态 Web UI `dist` 目录（对应 `--web-dir`） |
| `MIO_WEB_PASSWORD` | Rust 服务端 | 首次无管理员时以 Argon2id 初始化默认 `admin` 口令（对应 `--web-password`） |
| `MIO_SETUP_CODE` | Rust 服务端 | 首次部署一次性初始化引导码，防止公网抢注（对应 `--setup-code`，未设时自动生成打印） |
| `MIO_HIDE_LOCK_PROFILE` | Rust 服务端 | 设为 `1`/`true`/`yes`/`on` 时在未登录锁屏页隐藏头像、昵称与壁纸 |
| `MIO_TRUST_PROXY` | Rust 服务端 | 设为 `1`/`true`/`yes`/`on` 时信任反向代理头用于 `Secure` Cookie 与限流 |
| `MIO_CORS_ALLOWED_ORIGINS` | Rust 服务端 | 额外允许的跨域 Origin 白名单（逗号分隔，自动忽略 `*`） |

### 宿主机、测试与沙箱注入变量
| 环境变量 | 作用范围 | 说明 |
|---|---|---|
| `MIO_CHROME_PATH` | Desktop CDP | 指定桌面端 CDP 浏览器（Chrome / Chromium / Edge）可执行文件路径 |
| `MIO_SERVER_RS_PATH` | Tauri Desktop | 覆盖 Tauri 查找 `mio-server-rs` Sidecar 二进制的路径 |
| `MIO_SIDECAR_BIN` | Desktop Vitest | 指定真 Sidecar 契约测试使用的后端二进制路径 |
| `MIO_ENABLE_TOOL_HARNESS` | Rust 服务端 | 设为 `1` 时启用 `/api/v1/debug/tools*` 调试接口（默认关闭返回 `404`） |
| `MIO_SANDBOX` / `MIO_SANDBOX_ROOT` / `MIO_SANDBOX_CWD` | OS 沙箱子进程 | 内核只读注入：当前沙箱类型、允许读写的工作区根路径与子进程工作目录 |
| `MIO_HOOK_EVENT` / `MIO_HOOK_PAYLOAD` / `MIO_HOOK_TOOL` | 工作区钩子进程 | 内核只读注入：钩子事件名、JSON 载荷（截断上限 `16 KiB`）与触发工具名 |
