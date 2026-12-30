# 构建、打包与运维手册

各端验证与契约同步命令、原生打包签名、真机安装及 `MIO_*` 运行时环境变量速查。

---

## 1. 验证、门禁与代码生成命令

| 范围 | 构建与测试 | 静态与架构门禁 |
|---|---|---|
| 文档、契约与代码卫生 | `python tools/check_docs_and_contracts.py` | `python tools/test_gates.py` · `python tools/test_doc_gate.py` |
| Rust 核心 | `cd core; cargo check --workspace; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; cargo test --workspace` | `cd core; cargo clippy --workspace --all-targets -- -D warnings` |
| Android | `cd android; .\gradlew.bat :app:compileDebugKotlin :api:remote:test --rerun` | `cd android; .\gradlew.bat lineGate architectureBoundaryGate popoverGate dimensGate styleSocketGate` |
| Desktop / Web | `cd desktop; pnpm.cmd test; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; pnpm.cmd build` | `cd desktop; pnpm.cmd check` |
| 官网与下载站 | `cd website; pnpm.cmd test; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; pnpm.cmd build` | `.\website\scripts\publish-release.ps1 -DryRun` · `.\website\scripts\check-stats.ps1` |
| 提供商词典代码生成 | `python tools/codegen/generate_provider_catalog.py` | 由 `docs/specs/provider_catalog.json` 生成 Kotlin 与 TS 词典（勿手改 `*.generated.*`） |
| 本地 Git 钩子安装 | `python tools/install_git_hooks.py` | 启用 `pre-commit`（敏感路径、行数、文档/契约/卫生与客户端门禁） |

### 跨端协议 / 表结构同步步骤
改动 `/api/v1/*` 枚举、DTO 字段、运行限值或 SQLite 表结构时：
1. 更新唯一契约源 [contracts.json](../specs/contracts.json)（改表同时更新 [sqlite_columns_golden.json](../specs/sqlite_columns_golden.json)，改提供商词典只改 [provider_catalog.json](../specs/provider_catalog.json) 并运行代码生成脚本）。
2. 在 `core/crates/mio-model` / `mio-db` / `mio-server` 与两端客户端（`android/api/model`、`android/api/protocol`、`android/api/remote`、`desktop/src/api`）同步实现；改 SQLite 表必须递增版本号并编写幂等无损 `Migration` 与单测。
3. 按序跑通：`python tools/check_docs_and_contracts.py` → `cd core; cargo test -p mio-model -p mio-db -p mio-server` → `cd android; .\gradlew.bat :api:remote:test --rerun` → `cd desktop; pnpm.cmd check`。

### 行数门禁豁免路径
- `android/client/renderengine/src/main/java/org/intellij/markdown/`（JetBrains Markdown 外来源码，本地补丁标注 `[Mio patch]`）
- `android/client/color/src/main/java/com/mine/mio/core/designsystem/theme/color/`（Material Color Utilities 移植代码）
- `desktop/src/api/generated/`（脚本生成的 TypeScript 类型与词典）

---

## 2. 原生二进制、打包、签名与发版

- **改过 `core/` 打包前先重编二进制**：打包脚本会自动核对 Git Commit 戳，防止封入过期内核。
- **Android 16KB 页对齐 `libmio_ffi.so`**：
  - Windows：`powershell -ExecutionPolicy Bypass -File core\scripts\build-android-so.ps1 -Profile release`
  - Linux / macOS：`bash core/scripts/build-android-so.sh release`
  - 产物落于 `android/platform/rustcore/src/main/jniLibs/arm64-v8a/libmio_ffi.so`（脚本校验 `0x4000` ELF 对齐）。
- **Android Release 签名与原生二进制约定**：
  - 正式签名读取仓库根未入库的 `keystore/keystore.properties`（`STORE_FILE`、`STORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`，由 `android/app/build.gradle.kts` 基于 `repoRoot` 解析）；正式发包传 `-PmioRequireReleaseSigning=true`（或 `MIO_REQUIRE_RELEASE_SIGNING=true`），支持 `-PmioVersionName` / `-PmioVersionCode`。
  - Android 10+ 随包可执行二进制以 `lib*.so` 命名放 `android/platform/{rustcore,workenv}/src/main/jniLibs/arm64-v8a/`，`android/app/build.gradle.kts` 保持 `useLegacyPackaging = true`。
- **Windows 桌面便携包**：`powershell -ExecutionPolicy Bypass -File desktop\scripts\build-portable.ps1`（编译最新 `mio-server-rs.exe` 与 `Mio.exe`，保留既有 `data\` 目录）。
- **GitHub Actions 自动发版**（[.github/workflows/release.yml](../../.github/workflows/release.yml)）与机械门禁（[.github/workflows/gates.yml](../../.github/workflows/gates.yml)）：推送 `v*` 标签或手动 `workflow_dispatch`，经 [release_version.py](../../tools/release_version.py) 计算版本，并行打签名 APK 与 Windows 便携 ZIP 并同步至 `https://mio.minestars.cn`。后续 CI 工作流迭代与供应链加固（如 `permissions: {}`、40 位 Action SHA 钉死、消除 `run:` 内联 `${{ }}` 与补跑 `test_doc_gate.py`）统一按 [ci-and-supply-chain.md](../../.agents/rules/ci-and-supply-chain.md) 标准执行。
- **官网手工发版与下载统计（`website/`）**：本地密钥放在未入库的 `website/.env.local`（`MIO_RELEASE_TOKEN`）。先跑 `.\website\scripts\publish-release.ps1 -DryRun` 核对版本与 SHA-256，再正式执行 `.\website\scripts\publish-release.ps1`；统计查询用 `.\website\scripts\check-stats.ps1`。
- **缓存与凭证**：`core/Cargo.toml` 保持 `debug = 0`、`incremental = false`，`pre-commit` 会调 `tools/prune_dev_cache.py` 控盘；`keystore/`、`website/.env.local`、`.env*`、`android/local.properties`（及根 `local.properties`）不可入库。

---

## 3. 真机安装与本机代理

- **真机 `adb` 覆盖安装**：
  ```powershell
  adb devices -l
  adb -s <serial> install -r <path-to-apk>
  adb -s <serial> shell dumpsys package com.mine.mio | Select-String lastUpdateTime
  ```
  常用设备：主力机 `ca772abf`（RMX3823，Android 16）/ Root 测试机 `ZSOVCETOU8RGSO69`（PEFM00，Android 10）。卸载清库需先征得确认。
- **本机外网请求代理兜底**：开发机脚本遇 Clash `fake-ip` 超时时，可读取 `HKCU\Software\Microsoft\Windows\CurrentVersion\Internet Settings` 的 `ProxyServer`（常为 `127.0.0.1:7897`）重试。

---

## 4. `MIO_*` 运行时环境变量速查

### 服务端启动、鉴权与 Web 托管
| 环境变量 | 作用范围 | 说明（同名 CLI 参数优先级更高） |
|---|---|---|
| `MIO_DATA_DIR` | Rust 服务端 | 节点数据根目录（对应 `--data-dir`） |
| `MIO_HOST` | Rust 服务端 | 监听地址，默认 `127.0.0.1`（对应 `--host` / `--expose-lan`） |
| `MIO_PORT` | Rust 服务端 | 监听端口，默认 `8765`；`0` 为随机端口（对应 `--port`） |
| `MIO_SERVER_TOKEN` | Rust 服务端 / Sidecar | API Bearer 令牌（桌面 Sidecar 仅经此变量传入，沙箱子进程自动剥离） |
| `MIO_NODE_NAME` | Rust 服务端 | 节点显示名称（对应 `--name`） |
| `MIO_WEB_DIR` | Rust 服务端 | 同端口托管静态 Web UI `dist` 目录（对应 `--web-dir`） |
| `MIO_WEB_PASSWORD` | Rust 服务端 | 首次无管理员时以 Argon2id 初始化 `admin` 口令（对应 `--web-password`） |
| `MIO_SETUP_CODE` | Rust 服务端 | 首次部署一次性引导码（对应 `--setup-code`，未设时自动生成） |
| `MIO_HIDE_LOCK_PROFILE` | Rust 服务端 | 设为 `1`/`true`/`yes`/`on` 时锁屏页隐藏头像、昵称与壁纸 |
| `MIO_TRUST_PROXY` | Rust 服务端 | 设为 `1`/`true`/`yes`/`on` 时信任反向代理头 |
| `MIO_CORS_ALLOWED_ORIGINS` | Rust 服务端 | 额外允许的跨域 Origin 白名单（逗号分隔，忽略 `*`） |

### 宿主机、测试与沙箱注入变量
| 环境变量 | 作用范围 | 说明 |
|---|---|---|
| `MIO_CHROME_PATH` | Desktop CDP | 指定桌面端 CDP 浏览器可执行文件路径 |
| `MIO_SERVER_RS_PATH` | Tauri Desktop | 覆盖 Tauri 查找 `mio-server-rs` Sidecar 路径 |
| `MIO_SIDECAR_BIN` | Desktop Vitest | 指定真 Sidecar 契约测试使用的后端二进制路径 |
| `MIO_ENABLE_TOOL_HARNESS` | Rust 服务端 | 设为 `1` 时启用 `/api/v1/debug/tools*` 调试接口（默认 `404`） |
| `MIO_SANDBOX` / `MIO_SANDBOX_ROOT` / `MIO_SANDBOX_CWD` | OS 沙箱子进程 | 内核只读注入：沙箱类型、允许读写的工作区根与工作目录 |
| `MIO_HOOK_EVENT` / `MIO_HOOK_PAYLOAD` / `MIO_HOOK_TOOL` | 工作区钩子进程 | 内核只读注入：钩子事件名、JSON 载荷（上限 `16 KiB`）与触发工具名 |
