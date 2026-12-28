# ADR-0009: Android 独立工程隔离、历史 `:core:*` 彻底清退与四层架构收口

- **状态**：Accepted
- **日期**：2026-12-28
- **关联**：承接 [ADR-0007](0007-rust-single-core-retirement-of-jvm.md)（不回改历史已生效决议）

## 背景

[ADR-0007](0007-rust-single-core-retirement-of-jvm.md) 完成了“Rust 单核收口 + 物理删除 18 个纯 JVM 后端模块”的第一阶段退核，但仓库顶层与 Android 工程仍遗留三类深层结构债：

1. **顶层空间不对称与视觉噪音**：Android 的 Gradle 根配置与 5 组目录（`app/`、`core/`、`feature/`、`client/`、`platform/`）直接散铺在仓库根，与高度自治的 `core-rs/`、`desktop/`、`website/` 严重失衡。
2. **`:core:*` 命名误导与活/死代码混装**：`core/domain`、`core/plugin`、`core/tools`、`core/device`、`core/browser-core`、`core/workenv` 仍保留原双核时期的 `:core:*` 名称，且在少量 Android 活契约/活适配之外长期裹挟 400+ 个已退役 JVM 后端/桌面端死文件与无用依赖（KMP、Ktor Server、Room、SQLite bundled、Pitest 等）。
3. **Android 平台插头归属混乱**：真正供 Rust 9 域 JNI 回调的宿主机代码分散在 `core/{workenv,browser-core,device,tools}` 与 `platform/android/*` 两处；相反，与 Rust JNI 无关的纯前端录音/TTS 模块 `platform/android/audio` 却误放在 `platform/`；且 `platform/android/mobile` 反向依赖了 `client/datastore`。

## 决策

1. **顶层四端完全对称，Android 独立收口至 `android/`**：
   - 将全部 Gradle 根文件（`gradlew*`、`settings.gradle.kts`、`build.gradle.kts`、`gradle/`、`gradle.properties`、`lint.xml`、`compose_stability.conf`）与全部 Android 模块整体迁入 `android/`。
   - 仓库根仅保留 `core-rs/`、`android/`、`desktop/`、`website/` 四大自治工程与公共的 `docs/`、`tools/`、`examples/`（`keystore/` 保留在仓库根且严禁入库，`android/app/build.gradle.kts` 经顶层唯一 `repoRoot` 锚点解析）。
2. **彻底清退历史 JVM 后端死代码并物理消灭 6 个混装/碎片模块**：
   - 删除 ~423 个旧 JVM 后端/桌面端/未接线死文件与死测试（含 `window_dump.xml`、未追踪孤儿 `client/uikit/`、`libs.versions.toml` 死条目与 2 条死 ProGuard 规则），并同步解绑 7 条已退役 Kotlin 死常量门禁（Rust 权威常量校验 100% 保留）。
   - 将仅存的活代码与合规资产（`LICENSES/GPL-2.0.txt`、2 份 `NOTICE.md`、`turndown.js`、`browser/*.js`、`consumer-rules.pro`、`jniLibs/*.so`）归位：`:core:comfy → :api:model`、`:core:plugin` 活契约与 `MobileStatusRepository → :api:contract`、`:core:{workenv,browser-core,device,tools}` 活适配 → `:platform:{workenv,browser,mobile,tools}`、`platform/android/audio → :client:audio`。
   - 物理废弃 `:core:*` 命名空间，保留 Kotlin `package com.mine.mio.*` 与 `applicationId = "com.mine.mio"` 零变动以守住 ProGuard、120Hz `compose_stability.conf` 与 `mio-ffi` JNI 符号兼容。
3. **四层单向架构矩阵与防空转机械门禁**：
   - Android 工程收口为 **47 个模块、4 个清晰层级**：
     - **L0–L2 `:api:{model,contract,protocol,remote}`**：纯 `kotlin.jvm` 无头客户端契约与 `/api/v1/*` HTTP/SSE 层，源码零 `android.*`/UI。
     - **L3A `:client:*`（11 模块，含 `:client:audio`）**：共享客户端 UI/渲染/存储组件，仅依 `:api:{model,contract}` 与同层。
     - **L3B `:platform:{tools,mobile,workenv,browser,rustcore}`（5 模块）**：100% 专职 Rust 9 域 JNI 宿主机反向插头，严格服从 3 层无环 DAG（`tools/mobile/workenv → api`、`browser → api+tools`、`rustcore → api+browser+mobile+tools`），严禁依赖 `:client:*` 或 `:feature:*`。
     - **L4 `:feature:*`（25 模块）**：业务页面互不依赖，严禁直连 `:api:{remote,protocol}`、`:app` 与白名单外 `:platform:*`（唯一显式白名单 `:feature:browser → :platform:browser`）。
   - `android/build.gradle.kts` 的 `architectureBoundaryGate` 机械锁死上述四层矩阵与“零 `:core:*` 复辟”红线；`lineGate` 及 `tools/{dimens,style_socket,hygiene}_gate.py` 增设目录存在性与非空扫描 Fail-Closed 断言；`tools/codegen/generate_provider_catalog.py::verify_provider_catalog` 正式接入 `contractGate`。

## 后果与强约束

- 全部 Android Gradle 命令统一在 `android/` 目录执行（如 `cd android; .\gradlew.bat ...`），所有构建与门禁脚本（`core-rs/scripts/build-android-so.{ps1,sh}`、`website/scripts/publish-release.mjs`、`.github/workflows/release.yml`、`tools/*.py`）统一锚定 `android/` 新路径。
- 未来任何跨端新能力必须在 `core-rs/` 单源落地；`android/platform/*` 仅承载 Android OS 私有系统能力（WebView、无障碍、PRoot/Shizuku、JNI 桥），严禁再向 `android/api/*` 或 `android/platform/*` 回流通用后端业务逻辑。
