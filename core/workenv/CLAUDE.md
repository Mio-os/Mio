# core:workenv — 模块规则

现行权威行为见 [workspace-and-workenv.md](../../docs/core/workspace-and-workenv.md) 与 [workenv-and-shell.md](../../docs/tools/workenv-and-shell.md)，架构边界见 [architecture-rules.md](../../docs/guides/architecture-rules.md)。

1. `core:workenv` 是**纯 Kotlin JVM 模块（零 Android / Room / UI 依赖）**，承载 Android 侧工作环境与 PRoot 辅助端口契约（`env/`：`EnvironmentPathPolicy`、`EnvironmentRootView`、`ShellBackend`、`HostBinaryLocator`、`HostStorageGateway`）及文件/压缩工具类；正式运行时工具执行面由 Rust `core-rs/crates/mio-tools` 唯一承载。
2. Android 平台专有实现（`jniLibs`、PRoot 装配、`ExternalStorageAccess`、`workenvAndroidModule` 与 `androidTest` 冒烟测试）驻留 `platform/android/workenv-android`（Gradle 模块 `:platform:android:workenv-android`），启动时经 `AndroidRustHostBridge` 注入 Rust `PlatformAdapters`。
3. 工作区文件及容器的真相是每区目录树；宿主机工作区删除仅清元数据目录，绝不删除宿主机真实项目目录。文件路径按环境形态经 `EnvironmentPathPolicy` 解析，受限模式下经 `PathGuard` 守住所选根；文件与搜索工具以数组式 argv 传参。
4. AI 执行面经显式 `workenv_*` 十一件统一工具（文件九件含多文件原子补丁 `workenv_apply_patch`、统一终端 `workenv_shell` 与实时进程控制 `workenv_process`，详见 [workenv-and-shell.md](../../docs/tools/workenv-and-shell.md)）。三端统一默认走宿主机原生环境（即使会话未绑定工作区也通过内置默认目录开箱可用）；`workenv_shell` 仅在显式指定 `target="container"` 时进入已绑定工作区的 PRoot / 可选容器（未绑定或未装容器返回清晰指引）。
5. 二进制封装见 [ops-and-build.md](../../docs/guides/ops-and-build.md)，二进制和镜像溯源见 [NOTICE.md](NOTICE.md)。
6. 修改逻辑后运行 `:core:workenv:test`（纯 JVM）及 `:platform:android:workenv-android:compileDebugKotlin`；涉及 Android 设备能力的冒烟用例位于 `platform/android/workenv-android/src/androidTest/`，UI 验收由用户操作。
