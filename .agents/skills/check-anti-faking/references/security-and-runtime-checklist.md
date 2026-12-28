# Mio 跨文件安全越权与运行时真相复合攻防推演清单

本清单由 `check-anti-faking` 在 Step 2 执行，所有发现必须给出真实源码 `file:line` 与可执行路径证明，禁止空泛臆测。

> **单源路由（先读对应静态红线与门禁/测试基线，本清单不再复述）**：[rust-core.md](../../../rules/rust-core.md) · [android-ui.md](../../../rules/android-ui.md) · [android-testing.md](../../../rules/android-testing.md) · [desktop-ui.md](../../../rules/desktop-ui.md) · [write-hook-or-gate.md](../../skill-author/references/write-hook-or-gate.md) · [writing-good-tests.md](../../code-tdd/references/writing-good-tests.md)。以下仅列**跨文件多步复合攻防推演与动态排查动作**。

## 一、Rust 跨工具调用链与两步组合攻防推演（`core/`）

- **全入口路径与权限旁路扫描**：逐文件对照 `workenv_*`、`present_tool.rs`、`patch_git.rs`、`search*.rs`、`shell_tools.rs`、`code_mode_tool.rs`、`plugin_host_tools.rs`、`routes/*.rs` 与 `platforms/android/src/*`，沿真实宿主调用树交叉排查是否全部经由唯一路径/权限咽喉（重点验证 `SandboxMode::Off` 与跨入口参数分歧）。
- **多步组合越权推演**：
  1. **未绑定会话两步提权**：追踪 `workspaceId == ""` 经 `session_config` 补丁/重置 → 落盘 → 再调用 `workspace_config` 守卫的跨接口状态链；
  2. **跨目录劫持与反洗白链**：核查 `resolve_workspace_trust_key` 在 `workspaceId != workspaceCwd` 场景的映射链，推演“读受管文件 → 删/改名/重写到 `local` → 绕过信任审计或误导审批提示”的多步洗白闭环；
  3. **技能/插件准入与 Hook 篡改链**：跨 `owner_group`、`ToolRevealRegistry`、会话 `localTools` 白名单及 `ToolBefore` Hook 改写链核查解锁提权或上下游参数错位。
- **并发与资源链路核查**：沿实际执行树排查 Tokio 异步线程上的同步阻塞 JNI/扫盘落位、`code_exec` 并发争锁/超时进程清理及热路径 `canonicalize` 调用频次。

## 二、Android 跨屏联动、宿主进程与退役代码排查（`android/`）

- **跨屏/跨层热失效联动审计**：沿真实宿主屏（如 `SessionConfigScreen`、`WorkspaceProjectSkillsGateHost`）追踪 SSE 失效流（`projectSkillsRevision` 等）在 `ON_STOP`/切页恢复与 `revokeHooks` 级联刷新链上的端到端行为，并与后端返回字段逐项交叉核对禁用/空态条件。
- **宿主进程唤醒与退役死代码核查**：交叉审计 `AndroidManifest.xml` 主进程共享服务/广播与无头唤醒路径、多崩溃+升级热修复轨迹、特权桥接全链（`device_adb_shell`/Shizuku/存储权限热更新），标出任何落在退役模块中的平行死代码。

## 三、Desktop / Tauri 宿主叠加与产物实扫（`desktop/`）

- **真实宿主容器与保活状态联动**：对照 `desktop/src/designsystem/theme/layers.ts` 与真实挂载容器核查舞台/侧栏/浮层遮挡及 `backdrop-filter` 层序；追踪 `SettingsPage` 等保活页在切换节点/工作区并叠加窗口事件+SSE 时的响应竞态。
- **Sidecar 多实例与构建产物实扫**：核查切远端节点后未用 Sidecar 回收轨迹与多实例启动状态；对生产裁剪执行 `cd desktop; pnpm.cmd build` 并实扫真实 `dist/**/*` 确认零残留。

## 四、换皮绕门禁、空转协议与门禁/裁剪动态实证

- **API Aliasing 与 Write-Only Token 双向追踪**：沿“属性/令牌写入点 → 下游全部真实渲染器（CSS、Compose Modifier、动画分支）”双向排查，揪出极端风格下暗中覆写不变量的助手，以及“写入即测绿、渲染 0 消费”的空转协议字段。
- **机械门禁实战绕过推演**：按 [write-hook-or-gate.md](../../skill-author/references/write-hook-or-gate.md) 5 项清单对本次新增/改动门禁逐项做对抗样本推演（扫描域、通配符/别名/多行/无参默认转场/非简写属性、`pre_commit_check.py` 对称接入与 Ratchet 基线 Fail-Closed）。
- **Release 物理裁剪端到端验证**：核验 Android `testReleaseUnitTest`（在真实 Release classpath 上以 `Class.forName` 实证 `ClassNotFoundException` 并接入 `qualityCheck`）与 Desktop `pnpm.cmd build` 实扫 `dist/**/*` 链路闭合。
