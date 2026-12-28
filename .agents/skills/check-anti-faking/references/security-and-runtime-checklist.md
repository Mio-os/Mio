# Mio 跨文件安全越权与运行时真相复检清单

本清单由 `check-anti-faking` 在 Step 2 中按涉及端逐项核验，所有发现必须给出真实源码 `file:line` 与可执行路径证明，禁止空泛臆测。

## 一、Rust 核心与安全边界（`core/`）

- **唯一路径咽喉与旁路**：核查 `workenv_*`、`present_tool.rs`、`patch_git.rs`、`search*.rs`、`shell_tools.rs`、`code_mode_tool.rs`、`plugin_host_tools.rs` 是否全部走统一路径与权限网关；重点查 `SandboxMode::Off` 下有没有绕过 `resolve_tool_path` 的绝对路径/`file://` 分支。
- **软链、悬空软链与删移根保护**：
  - 删除/移动绝对路径软链时是否误解引用目标目录导致 `remove_dir_all` 真实目标；
  - `root` 本身为悬空软链时是否 Fail-Closed；
  - 根保护是否同时拦截**严格祖先目录**与 Android 挂载别名（`/storage/emulated/0`、`/sdcard`、`/mnt/user/0/primary`、`/data/media/0`）；
  - `move` 是否同时保护 `src` 与 `dst`、跨分区 EXDEV 回退是否用 `#[cfg(unix)] Some(18)` / `#[cfg(windows)] Some(17)`（严防 Linux `errno 17 EEXIST` 误覆盖/误删已有目录）。
- **权限、配置与自提权**：
  - `config_patch(..., reset=true)` 是否保留全部 `BLOCKED_CONFIG_SECURITY_KEYS`；
  - 未绑定会话（`workspaceId == ""`）经 `session_config` 补丁/重置后是否会被强行落盘 `"default"` 从而两步绕过 `workspace_config` 守卫；
  - `Tool::effective_access(&args)` 在主 Runner、`code_exec` 与 `plugin_host_tools` 是否全部一致且对非法参数 Fail-Closed；
  - `owner_group` 或 `ToolRevealRegistry` 能否绕过会话 `localTools` 白名单解锁禁用插件/MCP 工具；
  - `ToolBefore` 非 `Object` 修改是否蒙蔽下游 Hook 却仍执行原始参数。
- **零信任技能、Hooks、记忆与 MCP**：
  - 信任接口是否拒绝空/省略 `sha256`、是否防单文件哈希盲批篡改附属文件；
  - `resolve_workspace_trust_key` 是否核验 `canonicalize(ws.path) == canonicalize(workspace_root)`（防 `workspaceId != workspaceCwd` 跨目录劫持）；
  - 整包哈希与遍历是否拦截同名 `.tmp` 子目录、Windows 尾随 `.`（`SKILL.md.`）、内部软链、单次读-验防 TOCTOU 以及总字节上限防 DoS；
  - 反洗白闭环（读+删+重写/改名/写 `local`）与审批提示透明度；
  - MCP URI 归属防跨服劫持、保留前缀与 `<available_skills>` / `<memory_index>` XML 闭合标签转义；
  - 记忆双作用域自动抽取是否严禁无 `ws_id` 时将 `workspace` 写入 `global`、预算封顶与 `delete` CAS 校验。
- **并发与异步卫生**：排查 Tokio 异步工作线程中直接调用同步阻塞 JNI（`call_bridge_sync`）或大目录扫盘/哈希，以及 `code_exec` 并发绕过资源锁、超时孤儿子进程与 O(N) `canonicalize` 风暴。

## 二、Desktop / WebView2 / Tauri（`desktop/`）

- **叠层与合成器遮挡**：对照 `desktop/src/designsystem/theme/layers.ts`（`Z_LAYER` / `Z_CLASS`）与真实宿主容器，核查弹层/悬浮条是否裸写 `z-20`/`z-50`、被不透明舞台遮挡或与停靠侧栏重叠；`backdrop-filter` 是否位于绘制像素之上。
- **状态投影与防脑补**：核查写操作（信任/撤销/配置）是否验证后端真实确认态（如 `res.status?.trusted === true`），严禁 `res.status == null` 时前端脑补成功；检查保活页（如 `SettingsPage`）过期闭包、窗口事件+SSE 多波重复刷新风暴及未信任内容纯文本防 XSS。
- **超时/失败落盘与配置对等**：确认中止/超时的初始化不会永久写入完成印记；核对 `vite.config.ts` 与 `vitest.config.ts` 的 `define` 宏与插件一致。
- **Tauri Sidecar 生命周期**：未使用的预拉起 Sidecar（如切换远端节点）是否正确回收；原子临时文件是否含 PID + 序号；多实例启动是否防误判崩溃循环清理。

## 三、Android / Compose / JNI / 性能基线

- **权限桥接与退役死代码**：核查所有特权 Shell（含 `device_adb_shell`）是否全部过 `RootCommandGuard`、网关为空时 Fail-Closed、Shizuku-as-Root 回退、运行时 `MANAGE_EXTERNAL_STORAGE` 授权/撤销热更新；标明任何落在退役 JVM 本地工具模块的平行死代码。
- **状态流、冷流与跨端契约**：核查 SSE 失效流（如 `projectSkillsRevision`）是否在 `ON_STOP`/切页退订后丢事件、`SessionConfigScreen` 是否订阅、`revokeHooks` 级联是否同步刷新、空白 `workspaceId` 是否静默门禁、空 `sha256` 禁用条件是否与后端对齐、路径编码与 HTTP 501 降级。
- **渲染、缓存键与进程生命周期**：核查默认主题与真实 `drawWithContent` 绘制（不把 `withFrameNanos` / `graphicsLayer` 当实绘）；预热器 `ImageLoader`/URI/尺寸/精度与 UI 渲染一致；交叉核对 `AndroidManifest.xml` 主进程共享服务/广播（无头唤醒不卡死启动标志）、多崩溃+升级热修复轨迹、避免主线程 `SharedPreferences.commit()` 与递归删目录。
- **基准测试与 UI Automator**：拒绝静默空操作（`findObject(...)?.click()`），必须 `checkNotNull` 且测试名诚实匹配实际路径。

## 四、跨端 UI 解耦、机械门禁与测试真伪专项

- **换皮绕门禁与只写不读（API Aliasing / Write-Only Token）**：
  - 核查所有视觉封装助手（如 `shapeFor(radius)`、悬浮条 `.copy(elevation = ...)`、弹层遮罩 CSS）在极端风格（0dp 直角、零阴影、零模糊）下是否仍暗中硬覆写不变量；
  - 核查每个新增协议字段/DOM 属性/枚举值（如 `data-press-feedback`、`popoverTransition: "fade"`）在下游真实渲染器（CSS、Compose Modifier、组件动画分支）中是否存在**可执行的消费路径**，拒绝“写入即测绿、渲染 0 消费”的空转协议。
- **静态机械门禁自身反绕过**：
  - 核查门禁扫描作用域是否自我阉割（如仅扫描 `designsystem/` 却漏放 `shell/` 与 `features/` 的裸 `z-index`）；
  - 核查导入与调用匹配是否覆盖通配符 `*`、别名 `as Alias`（含反引号关键字）、多行拆分、无参默认转场调用与非简写内联样式（`transitionDuration` / `animation` / 模板 `fontFamily`）；
  - 核查双端门禁脚本与 Ratchet 基线（拒绝主路径/幽灵模块偷渡）是否**对称接入 `tools/pre_commit_check.py`**，且测试源码集路径正则（含 `testDebug`/`testRelease`/`androidTest*`）全仓单源一致。
- **Release 物理裁剪真验与防自我治愈测试**：
  - Android 核查 `testReleaseUnitTest` 是否已在模块 `build.gradle.kts` 显式启用并接入 `qualityCheck`（在真 Release classpath 用 `Class.forName` 实证 `ClassNotFoundException`）；Desktop 核查 `pnpm build` 是否实扫真实 `dist/**/*`；
  - 逐文件扫查测试中的自我治愈断言（`actual ?: expected` 再 `assertEquals(expected, actual)`）、无状态回流假仓库、复制生产胶水代码进测试文件，以及未上抛异常的 `CompletableDeferred`。
