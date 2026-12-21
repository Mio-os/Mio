> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：28 种 `HookEvent` 活跃状态全表、4 路钩子总线顺序、`.mio/hooks.json` 零信任命令钩子规范、`SKILL.md` 与项目技能信任门禁

# 生命周期钩子总线与统一技能系统

核心源码：[hooks.rs](../../core-rs/crates/mio-agent/src/hooks.rs) · [workspace_hooks.rs](../../core-rs/crates/mio-kernel/src/workspace_hooks.rs) · [plugin_bridge.rs](../../core-rs/crates/mio-kernel/src/plugin_bridge.rs) · [unified_skills.rs](../../core-rs/crates/mio-kernel/src/unified_skills.rs) · [skills.rs](../../core-rs/crates/mio-tools/src/skills.rs)

---

## 一、4 路钩子总线注册顺序与裁决模型

`AgentHookBus` 在 `mio-kernel` 构造期按固定顺序挂接 **4 个监听实现**：

1. **`StallActivityHook`**：追踪每步/每工具最近活跃时间戳，供卡顿看门狗与子代理停滞监控判定是否真卡死。
2. **`UnifiedSignalBridge`**：把标准生命周期信号桥接到插件 Daemon 的 `on_event` 订阅队列（使用点分名如 `turn.before`、`output.ready`）。
3. **`PluginHookDispatcher`**：按插件声明（支持点分名与下划线别名，如 `turn.before` / `turn_before`，且支持 `opt_in` 会话级显式开启）调用 QuickJS 拦截钩子。
4. **`WorkspaceHookRunner`**：读取当前工作区 `<workspace_root>/.mio/hooks.json`（仅在 SHA-256 指纹已信任时触发，当前只响应 `ToolBefore` / `ToolAfter` / `ToolError` 3 类事件）。

**裁决枚举 (`HookVerdict`)**：
- `Continue`：放行，继续调用后续钩子；
- `Modify(Value)`：改写载荷（例如 `ToolBefore` 改写 `arguments` 对象、`TurnBefore` / `TurnAfter` 改写输入或候选正文）；
- `Block(reason)`：立即短路拦截（在 `ToolBefore` 中将工具标为 `ToolCallStatus::Denied`）。

---

## 二、28 种 `HookEvent` 全量清单（精确标清活跃度）

> [!WARNING]
> 源码 [hooks.rs](../../core-rs/crates/mio-agent/src/hooks.rs#L14-L167) 共定义 **28 种**标准钩子事件以对齐开放插件契约，但经全仓源码核对：目前 **16 种已在生产链路实际发射，12 种尚未接线发射**。开发插件时切勿依赖未发射事件。

| # | 枚举名 | 点分名 (`signal_name`) | 下划线名 (`event_name`) | 生产现状 | 拦截/用途说明 |
|---:|---|---|---|---|---|
| 1 | `TurnBefore` | `turn.before` | `turn_before` | **已发射** | 回合启动前，可拦截/改写 `inputText` |
| 2 | `TurnAfter` | `turn.after` | `turn_after` | **已发射** | 回合产出候选正文后、落库前（如 `parallel_review` 评审修改） |
| 3 | `TurnStopping` | `turn.stopping` | `turn_stopping` | *未发射* | 预留：回合进入停止中 |
| 4 | `TurnCommitted` | `turn.committed` | `turn_committed` | **已发射** | 助手消息写入 SQLite 后通知 `messageId` |
| 5 | `TurnError` | `turn.error` | `turn_error` | **已发射** | 回合发生异常错误 |
| 6 | `StepBefore` | `step.before` | `step_before` | **已发射** | AgentLoop 每一步进入前 |
| 7 | `StepAfter` | `step.after` | `step_after` | *未发射* | 预留：单步工具批结束后 |
| 8 | `PromptTransform` | `prompt.transform` | `prompt_transform` | *未发射* | 预留：提示词结构变换 |
| 9 | `PromptPrefixRevision` | `prompt.prefix_revision` | `prompt_prefix_revision` | *未发射* | 预留：前缀版本号变化 |
| 10 | `PromptMacros` | `prompt.macros` | `prompt_macros` | *未发射* | 预留：宏展开上下文注入 |
| 11 | `RequestBefore` | `request.before` | `request_before` | **已发射** | 发出单次 LLM 请求前（含 `modelId`/`messageCount`） |
| 12 | `RequestAfter` | `request.after` | `request_after` | **已发射** | 单次 LLM 流结束后（含 `textChars`/`toolCalls`） |
| 13 | `RequestError` | `request.error` | `request_error` | *未发射* | 预留：单次 LLM 请求出错 |
| 14 | `ToolBefore` | `tool.before` | `tool_before` | **已发射** | 工具执行前（可 `Block` 拒调或 `Modify` 改写 `arguments`；工作区钩子生效） |
| 15 | `ToolAfter` | `tool.after` | `tool_after` | **已发射** | 工具执行后（含 `isError`/`outputPreview`；工作区钩子生效） |
| 16 | `ToolError` | `tool.error` | `tool_error` | **已发射** | 工具出错时（工作区钩子生效） |
| 17 | `PermissionRequest` | `permission.request` | `permission_request` | **已发射** | 工具进入权限审批时 |
| 18 | `CompactBefore` | `compact.before` | `compact_before` | **已发射** | 上下文 L3 压缩启动前 |
| 19 | `CompactAfter` | `compact.after` | `compact_after` | *未发射* | 预留：上下文压缩完成后 |
| 20 | `SubagentStart` | `subagent.start` | `subagent_start` | **已发射** | 子代理派发启动 |
| 21 | `SubagentEnd` | `subagent.end` | `subagent_end` | **已发射** | 子代理终态收口 |
| 22 | `OutputReady` | `output.ready` | `output_ready` | **已发射** | 最终可见输出就绪（供 IM 机器人插件投递） |
| 23 | `SessionCreated` | `session.created` | `session_created` | *未发射* | 预留 |
| 24 | `SessionUpdated` | `session.updated` | `session_updated` | *未发射* | 预留 |
| 25 | `SessionDeleted` | `session.deleted` | `session_deleted` | **已发射** | 会话删除后触发清理通知 |
| 26 | `SessionStartup` | `session.startup` | `session_startup` | *未发射* | 预留 |
| 27 | `SessionResume` | `session.resume` | `session_resume` | *未发射* | 预留 |
| 28 | `SessionCompact` | `session.compact` | `session_compact` | *未发射* | 预留 |

---

## 三、工作区 `.mio/hooks.json` 零信任命令钩子规范

源码：[workspace_hooks.rs](../../core-rs/crates/mio-kernel/src/workspace_hooks.rs)

1. **文件位置与安全限制**：
   - 位于 `<workspace_root>/.mio/hooks.json`，读取前强制 `canonicalize` 校验**必须落在 `workspace_root` 内部且为常规文件**（防符号链接逃逸）；
   - 文件体积硬限 **`512 KiB`**，必须合法 UTF-8。
2. **规则 Schema (`WorkspaceHooksFile`)**：
   ```json
   {
     "hooks": [
       {
         "event": "tool.before",
         "matcher": "workenv_write_file|workenv_edit_file",
         "command": "python scripts/check_guard.py",
         "timeoutSeconds": 15,
         "onError": "block"
       }
     ]
   }
   ```
   - `timeoutSeconds`：默认 `15`，硬上限 **`MAX_HOOK_TIMEOUT_SECS = 120`**；
   - 环境变量传递：`MIO_HOOK_PAYLOAD` 等上下文硬截断在 **`MAX_HOOK_ENV_PAYLOAD_BYTES = 16 KiB`**（严守 Windows `CreateProcessW` 32 KiB 环境块上限，防止超长工具输出导致 `E2BIG`）；
   - 沙箱一致性：当会话处于 `SandboxMode::Strict` 时，工作区钩子同样经 `ProcessManager` OS 沙箱执行。
3. **SHA-256 零信任与防 TOCTOU**：
   - 信任指纹持久化在 `<data_dir>/trusted_workspace_hooks.json`（按 `workspaceId -> sha256` 存储）；
   - 只要文件未信任或内容发生哪怕 1 字节变更，全部规则 Fail-Closed 跳过；
   - 用户审查后调用 `POST /api/v1/workspaces/{id}/hooks/trust`（可携带 `expectedSha256` 防审查与确认之间的 TOCTOU 篡改）方才解锁，随时可经 `DELETE` 撤销。

---

## 四、统一技能系统 (`SKILL.md`) 与项目技能信任门禁

源码：[unified_skills.rs](../../core-rs/crates/mio-kernel/src/unified_skills.rs)

1. **四源汇聚**：
   - 用户全局技能目录（`<data_dir>/skills/`）；
   - 已启用插件自带的 `skills/<name>/SKILL.md`；
   - 已连接 MCP 服务器通过 `MCP_SKILLS_EXTENSION_ID` 宣告的技能；
   - 绑定工作区的项目级技能（`.agents/skills/*/SKILL.md`、`skills/*/SKILL.md`）。
2. **`SKILL.md` Frontmatter 契约**：
   - `name`、`description`（汇总进系统提示词 `<available_skills>` 摘要，支持 `skill_list` 浏览）；
   - `allowed-tools`：模型调用 `skill(name)` 加载技能正文时，自动将声明的工具揭示写入 `ToolRevealRegistry`（仍受会话 `localTools` 授权白名单约束，无法越权解锁禁用组）。
3. **已知代码缺口（项目级技能零信任门禁未接路由）**：
   - `WorkspaceHooksManager` 已实现 `is_project_skill_trusted()` 与 `trust_project_skill()`（按 `skill:<workspaceId>:<relPath>` 存 SHA-256），加载项目技能时默认拒绝未信任文件；
   - 但 `trust_project_skill()` 目前在 `mio-server` 中**尚未绑定任何 HTTP 路由**，导致前端无法对项目级 `SKILL.md` 执行一键信任操作。
