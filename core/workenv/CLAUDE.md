# core:workenv — 模块规则

现行行为见 [工作环境实现](../../design/docs/工作环境实现.md)，能力边界见 [架构权威文档](../../design/claude/architecture.md) §1、§9，工具准入见 [Harness 会话权限实现](../../design/docs/Harness会话权限实现.md)。M1–M9 设计记录在 `design/功能/workenv/`。

1. WorkEnv 实现工作区资产、文件、项目根、Linux 环境和命令执行。工具分发负责工具准入和审批，WorkEnv 按本次已授权的挂载解析实际资源并执行。
2. 工作区文件及容器的真相是每区目录树。项目默认目录由 WorkEnv 提供。文件路径经 `RootResolver` 选择根，文件操作经 `PathGuard` 守住所选根。文件与搜索工具以数组式 argv 传参。
3. AI 执行面经显式 `workenv_*` 工具。动态项目内容按预设宏的有效摆位进入模型请求。文件限额统一由 `WorkEnvLimits` 定义，工具将领域异常转成可读结果，协程取消继续向上传播。
4. 每工作区安装自己的 rootfs。默认 Shell 走 proot，原生 Shell 使用独立工具。镜像解压有自己的落盘路径约束，安装按工作区串行，内容提交用 staging 换位。运行记录和工具限制见成品文档。
5. 模块依赖 `core:model` 与 `core:domain`，向上层提供仓库、执行和授权资源端口。二进制封装见 [ops.md](../../design/claude/ops.md) §1.5，二进制和镜像溯源见 [NOTICE.md](NOTICE.md)。
6. 修改文件、探测、存储、Linux 或工具行为后运行 `:core:workenv:testDebugUnitTest`。涉及设备能力的冒烟用例在 `src/androidTest/`，UI 验收由用户操作。
