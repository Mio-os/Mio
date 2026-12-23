# core:workenv — Android 工作环境契约模块规约

完整工作区与容器架构见 [workspace-and-workenv.md](../../docs/core/workspace-and-workenv.md) 与 [workenv-and-shell.md](../../docs/tools/workenv-and-shell.md)，二进制溯源见 [NOTICE.md](NOTICE.md)。

1. **纯 JVM 契约定位**：`core:workenv` 不依赖 Android SDK、Room 或 UI，仅承载 Android 侧工作环境与 PRoot 辅助接口契约（`EnvironmentPathPolicy`、`EnvironmentRootView`、`ShellBackend`、`HostBinaryLocator`、`HostStorageGateway`）及路径/流处理工具；真正的 `workenv_*` Agent 工具执行统一由 Rust `core-rs/crates/mio-tools` 负责。
2. **Android 平台实现下沉**：`jniLibs`、PRoot 容器装配、外部存储访问与设备冒烟测试全部放在 `:platform:android:workenv-android`，启动时通过 `AndroidRustHostBridge` 注入 Rust `PlatformAdapters`。
3. **路径与数据安全**：删除工作区只清理 Mio 元数据，绝不删除宿主机上的真实项目目录；受限路径统一过 `PathGuard` 校验；下载器（`RootfsDownloader` / `ManagedRipgrepRuntime`）必须校验 HTTPS URL、禁止降级到 HTTP 并限制解压体积。
4. **回归验证**：修改后运行 `./gradlew :core:workenv:test :platform:android:workenv-android:compileDebugKotlin`。
