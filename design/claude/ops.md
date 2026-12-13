# Mio 构建、资源与运维规范

> 本文件只保留当前生效的资源放置、构建签名、门禁豁免、真机装包与外网代理操作手册。
> 文档分层与日志规矩见 [docs-rules.md](docs-rules.md)。

---

## 1. Android 静态资源与二进制

### 1.1 `res/` 放置与命名
- 应用级资源放 `app/src/main/res/`；仅被 `client:designsystem` 消费的资源放 `client/designsystem/src/main/res/`；其余模块不自开 `res/`（各 `feature` 仅自持 `res/values/strings.xml`）。
- 启动图标只进 `mipmap-anydpi-v26/`；未引用设计稿放 `design/` 不进 `res/`。
- `drawable` 强制前缀：`ic_`（图标）、`bg_`（背景）、`divider_`（分割线）、`selector_`（选择器）、`img_`（位图）。

### 1.2 品牌 Logo SVG（`assets/icons/`）
- 成品品牌 SVG 放 `client/designsystem/src/main/assets/icons/{provider,model,tools}/`（**只扫这三个子目录**，根目录散件不生效；不逐一登记进 `FILETREE.md`）。
- 剪影稿写 `fill="currentColor"`（运行时按 `onSurface` 着色）；真彩稿原样固色；明暗双版用 `slug-on-light.svg` / `slug-on-dark.svg`（不可与同品牌 `-color.svg` 冲突并存）。

### 1.3 原生可执行二进制（`jniLibs`）
- Android 10+ W^X 限制 app 数据区 `exec`，第三方静态二进制（`proot` / `rg` 等）必须以 `lib*.so` 放入对应平台模块的 `src/main/jniLibs/arm64-v8a/`，运行时只从 `applicationInfo.nativeLibraryDir` 执行。
- `app/build.gradle.kts` 必须保留 `packaging { jniLibs { useLegacyPackaging = true } }`。
- 新增或替换二进制必须同任务登记所属模块 `NOTICE.md`（来源、许可证、sha256、ABI）。

---

## 2. Git、构建与签名

- **纯本地 Git**：所有改动在本地 `main` 提交，不建/不推远端；每任务闭环提交一次；仓库配置 `core.autocrlf = false`。
- **`keystore/` 绝不入库**（`.gitignore` 已排除）。Release 签名配置位于 `keystore/keystore.properties`（键名全大写：`STORE_FILE`、`STORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`），缺失时自动回退 debug 签名。
- **Baseline Profile**：种子规则在 `app/src/main/baseline-prof.txt`，真机生成器模块为 `:app:baselineprofile`。

---

## 3. 全平台机械门禁与行数豁免

| 端 | 门禁命令 | 校验范围 |
|---|---|---|
| **Android / JVM** | `./gradlew lineGate architectureBoundaryGate popoverGate` | `.kt` 生产 600 硬门（400 提醒、`*Screen.kt` 250 提醒）、测试 800 硬门、架构依赖红线、`AppPopover` 规范 |
| **Rust** | `cd core-rs; cargo check --workspace; cargo test --workspace` | 生产 `.rs` 600 提醒 / **800 硬门**（不含 `#[cfg(test)]`），测试 `.rs` 800 硬门 |
| **Desktop** | `cd desktop; pnpm check` | TypeScript 类型检查 + 11 条架构与 600 行门禁（`scripts/check-gates.mjs`）+ `vitest` |

### `lineGate` 外来源码豁免名册（唯一权威源）
| 名册 | 路径 | 判据与纪律 |
|---|---|---|
| `renderengine` vendored | `client/renderengine/.../org/intellij/markdown/` | 保留上游原包名，只读为主，本地修改标 `[Mio patch]` |
| MCU 色彩移植树 | `client/designsystem/.../theme/color/`（43 文件） | 文件头带 Google LLC / Apache 2.0 版权块；与上游 1:1 对应不拆文件，改动标 `[Mio patch]` |

> 豁免只看本名册与版权块，不按包名判断；依赖方向等架构红线照常生效。

---

## 4. 真机装包与 UI 验收分工

- **装机命令**：先跑 `adb devices -l` 核对设备，**一律带 `-s <serial>` 执行 `adb install -r -s <serial> <apk>`**（同包覆盖保数据，无需先卸载）。
  - 主力验收机：`RMX3823`（`ca772abf`，Android 16）
  - 专用 Root 测试机：`PEFM00`（`ZSOVCETOU8RGSO69`，Android 10 Root，用于底层/虚拟屏/Rust `.so` 验证）
  - 签名冲突或降级需卸载（会清数据）属于破坏性操作，必须先预告用户。
  - 装机后以 `adb shell dumpsys package com.mine.mio | Select-String lastUpdateTime` 核对生效时间。
- **UI 验收分工**：
  - **默认归用户**：改完 UI（Android 或 Desktop）只交付代码、编译/单测/门禁结果与简明验收清单（入口路径、检查点、预期结果），不自行点按或翻页自查。
  - **显式接管**：仅当用户明确要求时，才接管真机或桌面端 UI 检查与实测。
  - 性能/日志/崩溃取证（`logcat`、内存、帧数据）：由机器采集；需 UI 触发时配合用户操作同步抓数。

---

## 5. 工程止损与文档同步纪律

1. **设计前先查行业通例**：核心架构、协议、并发、缓存或复杂交互的新设计/重构，动手前先调研业界成熟方案，重大选型沉淀精简 ADR 至 `design/docs/adr/`。
2. **三补丁 / 三败止损**：同一问题连续 3 个补丁未根治即作废重设计；遇未知框架/真机异常连败即刻联网查已知 issue，结论写回活文档。
3. **零冗余防线**：守卫只设在入口一道；下游不重复校验、不静默吞脏数据。
4. **一病扫全局**：修缺陷先判叶子还是底座，属公共底座缺口直接修底座并源码级扫清全仓同类。
5. **文档同步触发**：改核心实现同任务同步 `design/docs/` 活文档；改模块结构同任务更新 `design/filetree/FILETREE.md`；阶段/功能完工在当月 `design/Logs/YYYY-MM.md` 顶部追加一条要点。

---

## 6. 外网抓取代理兜底

当定点抓取文档被本机 Clash `fake-ip` 拦下（报 `resolves to a non-public IP address`）时，自动改走本机系统代理（端口读注册表 `HKCU\Software\Microsoft\Windows\CurrentVersion\Internet Settings` 的 `ProxyServer`，当前通常为 `127.0.0.1:7897`），用 Python `urllib.request.ProxyHandler` 拉取（沙箱内 `curl.exe` / `Invoke-WebRequest` 的 HTTPS 易因 CAPI 凭证失败，不要反复试）；代理也不通则停下汇报用户。
