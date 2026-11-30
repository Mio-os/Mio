# core:workenv — 模块规则

现行行为见 [工作环境实现](../../design/docs/工作环境实现.md)，能力边界见 [架构权威文档](../../design/claude/architecture.md) §1、§9，工具准入见 [Harness 会话权限实现](../../design/docs/Harness会话权限实现.md)。M1–M10 设计记录在 `design/功能/workenv/`。

1. `core:workenv` 是**纯 Kotlin JVM 模块（零 Android / Room / UI 依赖）**，承载统一执行环境端口（`env/`：`EnvironmentPathPolicy`、`EnvironmentRootView`、`ShellBackend`、`HostBinaryLocator`、`HostStorageGateway`）、文件八件套、搜索、后台作业、工具层以及 Linux/Windows 宿主机后端。
2. Android 平台专有实现（`jniLibs`、proot 装配、`ExternalStorageAccess`、`workenvAndroidModule` 与 `androidTest` 冒烟测试）驻留 `core:workenv-android`。
3. 工作区文件及容器的真相是每区目录树；宿主机工作区删除仅清元数据目录，绝不删除宿主机真实项目目录。文件路径按环境形态经 `EnvironmentPathPolicy` 解析，受限模式下经 `PathGuard` 守住所选根；文件与搜索工具以数组式 argv 传参。
4. AI 执行面经显式 `workenv_*` 十一件统一工具（文件九件含多文件原子补丁 `workenv_apply_patch`、统一终端 `workenv_shell` 与实时进程控制 `workenv_process`）。三端统一默认走宿主机原生环境（即使会话未绑定工作区也通过内置默认目录开箱可用）；`workenv_shell` 经 `ShellBackendRouter` 仅在显式指定 `target="container"` 时进入已绑定工作区的 proot / 可选容器（未绑定或未装容器返回清晰指引）；工具描述与审批卡随当前环境动态生成。文件限额统一由 `WorkEnvLimits` 定义，协程取消继续向上传播。
5. 二进制封装见 [ops.md](../../design/claude/ops.md) §1.5，二进制和镜像溯源见 [NOTICE.md](NOTICE.md)。
6. 修改逻辑后运行 `:core:workenv:test`（纯 JVM）及 `:core:workenv-android:compileDebugKotlin`；涉及 Android 设备能力的冒烟用例位于 `core/workenv-android/src/androidTest/`，UI 验收由用户操作。
