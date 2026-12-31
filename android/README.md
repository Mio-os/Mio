# Mio Android 客户端（`android/`）

<!-- BEGIN:mio-agent-rules -->
- **必读规则**：改生产代码先读 [android-ui.md](../.agents/rules/android-ui.md)；改任何 `*Test*.kt` / `androidTest` / `baselineprofile` 先读 [android-testing.md](../.agents/rules/android-testing.md)（含 Windows `OkioStorage` / `canExecute()` / Robolectric `runBlocking` 三大地雷）。
- **视觉与风格包**：所有 UI 组件、色板、弹窗与动效必须遵循 [stylepack-ui](../.agents/skills/stylepack-ui/SKILL.md) 并过五大 Gradle 静态门禁。
- **强制 `--rerun`**：Gradle 每个测试任务后必须单独附 `--rerun`，防止 `UP-TO-DATE` 假绿。
<!-- END:mio-agent-rules -->

## 1. 四层单向模块架构（真源见 [android/settings.gradle.kts](settings.gradle.kts)）

- **`:api:*`（纯 JVM 无头层，零 `android.*` / UI）**：`model`（零内部依赖）· `contract` · `protocol` · `remote`（HTTP/SSE 远程客户端）。
- **`:client:*`（客户端基础设施与视觉引擎）**：
  - 三层色彩与风格包解耦（见 [ADR-0011](../docs/adr/0011-color-engine-stylepack-three-tier-decoupling.md)）：`:client:color`（L1 色彩引擎）与 `:client:stylepacks`（L2B 风格包插件，6 套 OS 100% 物理隔离自供）互不可见；`:client:designsystem`（L2A 纯契约核心，零默认组件/图标/`Dimens` 兜底，`StylePack` 编译期非可选必填）禁依 L1/L2B，仅由 `:app` 唯一装配。
  - 渲染与高亮子模块地图：[client/renderengine/README.md](client/renderengine/README.md) · [client/highlight/README.md](client/highlight/README.md)。
- **`:platform:*`（3 层无环 DAG，供 Rust 9 域 JNI 回调，禁依 `:client:*`）**：`rustcore`（嵌入 `libmio_ffi.so`）· `browser` · `mobile` · `container`（PRoot/容器运行时）· `tools`。
- **`:feature:*`（独立业务特性页）**：彼此禁互依，禁依 `:api:{remote,protocol}`、`:app`、生产配置禁依 `:client:{color,stylepacks}` 与白名单外 `:platform:*`（唯一白名单 `:feature:browser → :platform:browser`）。
- **`:app`**：唯一依赖装配根与入口；第三方随包二进制/资产许可与升级红线见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

## 2. 常用验证命令（PowerShell 5.1）

```powershell
# 单模块定向快测
cd android; .\gradlew.bat :feature:chat:testDebugUnitTest --tests "com.mine.mio.feature.chat.ChatStageStandardRegressionTest" --rerun --console=plain

# 交付前编译 + 契约单测 + 五大静态架构门禁
cd android; .\gradlew.bat :app:compileDebugKotlin :api:remote:test --rerun lineGate architectureBoundaryGate popoverGate dimensGate styleSocketGate --console=plain
```

## 3. Known Tradeoffs

- **`useLegacyPackaging = true` + `lib*.so` 随包工具**：为兼容 Android 10+ W^X `noexec` 限制，随包可执行文件伪装为 `jniLibs/arm64-v8a/lib*.so` 解压到 `nativeLibraryDir`，代价是 APK 体积略增且升级外部二进制（如 `proot`）须严守 `lib*.so` 动态库依赖边界。
- **正向 `LazyColumn`（严禁 `reverseLayout = true`）**：由 `hygieneGate[H20]` 物理封禁反转布局，规避流式输出与键盘顶升时的倒置滚动抖动，代价是首屏滚底与锚定逻辑须显式管理。
- **Robolectric SDK 36 `NATIVE` 模式**：在无真机 Windows 主机上即可运行完整 Compose 像素与语义回归，代价是严禁在测试主线程调用 `runBlocking`。

## 4. 关联手册

- [色彩引擎与风格包](../docs/guides/design-system-and-stylepacks.md) · [构建与运维](../docs/guides/ops-and-build.md) · [测试基准与评测](../docs/guides/testing-benchmarks-and-evals.md)
