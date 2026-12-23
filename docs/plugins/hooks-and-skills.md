> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：28 种 HookEvent 状态清单、4 路钩子总线执行顺序、.mio/hooks.json 工作区命令钩子规范与 SKILL.md 统一技能加载机制

# 生命周期钩子总线与统一技能系统

核心源码：[hooks.rs](../../core-rs/crates/mio-agent/src/hooks.rs) · [workspace_hooks.rs](../../core-rs/crates/mio-kernel/src/workspace_hooks.rs) · [plugin_bridge.rs](../../core-rs/crates/mio-kernel/src/plugin_bridge.rs) · [unified_skills.rs](../../core-rs/crates/mio-kernel/src/unified_skills.rs) · [skills.rs](../../core-rs/crates/mio-tools/src/skills.rs)

---

## 一、钩子总线执行顺序与裁决模型

`AgentHookBus` 在 `mio-kernel` 初始化时按固定顺序注册 4 个监听实现：

1. **`StallActivityHook`**：记录每步与每次工具调用的最近活跃时间戳，供卡顿看门狗与子代理停滞监控判断是否停滞。
2. **`UnifiedSignalBridge`**：将标准生命周期信号转发到插件 Daemon 的 `on_event` 订阅队列（使用点分事件名，如 `turn.before`、`output.ready`）。
3. **`PluginHookDispatcher`**：按插件声明调用 QuickJS 拦截钩子，同时兼容点分名与下划线别名（如 `turn.before` / `turn_before`），并支持会话级显式开启的 `opt_in` 钩子。
4. **`WorkspaceHookRunner`**：读取当前工作区 `<workspace_root>/.mio/hooks.json` 执行本地命令钩子。仅当文件 SHA-256 指纹已获信任时生效，当前仅响应 `ToolBefore`、`ToolAfter`、`ToolError` 三类事件。

每个钩子返回 `HookVerdict` 裁决结果：

- **`Continue`**：放行，继续执行后续钩子。
- **`Modify(Value)`**：改写载荷（例如 `ToolBefore` 改写 `arguments` 对象，`TurnBefore` / `TurnAfter` 改写输入或候选回复正文）。
- **`Block(reason)`**：立即短路拦截（在 `ToolBefore` 中将工具调用标为 `ToolCallStatus::Denied`）。

---

## 二、28 种 `HookEvent` 事件清单

> [!NOTE]
> [hooks.rs](../../core-rs/crates/mio-agent/src/hooks.rs#L14-L167) 共定义 28 种标准钩子事件：目前 16 种已在生产链路实际发射，其余 12 种为预留枚举，尚未接线发射。编写插件时请勿依赖未发射事件。

| # | 枚举名 | 点分名 (`signal_name`) | 下划线名 (`event_name`) | 当前状态 | 用途与载荷说明 |
|---:|---|---|---|---|---|
| 1 | `TurnBefore` | `turn.before` | `turn_before` | 已发射 | 回合启动前，可拦截或改写 `inputText` |
| 2 | `TurnAfter` | `turn.after` | `turn_after` | 已发射 | 回合产出候选正文后、落库前（如 `parallel_review` 评审改写） |
| 3 | `TurnStopping` | `turn.stopping` | `turn_stopping` | 未发射 | 预留：回合进入停止流程 |
| 4 | `TurnCommitted` | `turn.committed` | `turn_committed` | 已发射 | 助手消息写入 SQLite 后通知 `messageId` |
| 5 | `TurnError` | `turn.error` | `turn_error` | 已发射 | 回合发生异常错误 |
| 6 | `StepBefore` | `step.before` | `step_before` | 已发射 | `AgentLoop` 单步开始前 |
| 7 | `StepAfter` | `step.after` | `step_after` | 未发射 | 预留：单步工具批次结束后 |
| 8 | `PromptTransform` | `prompt.transform` | `prompt_transform` | 未发射 | 预留：提示词结构变换 |
| 9 | `PromptPrefixRevision` | `prompt.prefix_revision` | `prompt_prefix_revision` | 未发射 | 预留：提示词前缀版本变更 |
| 10 | `PromptMacros` | `prompt.macros` | `prompt_macros` | 未发射 | 预留：宏展开上下文注入 |
| 11 | `RequestBefore` | `request.before` | `request_before` | 已发射 | 单次 LLM 请求发出前（含 `modelId`、`messageCount`） |
| 12 | `RequestAfter` | `request.after` | `request_after` | 已发射 | 单次 LLM 流结束后（含 `textChars`、`toolCalls`） |
| 13 | `RequestError` | `request.error` | `request_error` | 未发射 | 预留：单次 LLM 请求出错 |
| 14 | `ToolBefore` | `tool.before` | `tool_before` | 已发射 | 工具执行前（支持 `Block` 拒调或 `Modify` 改写 `arguments`；工作区钩子生效） |
| 15 | `ToolAfter` | `tool.after` | `tool_after` | 已发射 | 工具执行后（含 `isError`、`outputPreview`；工作区钩子生效） |
| 16 | `ToolError` | `tool.error` | `tool_error` | 已发射 | 工具执行报错时（工作区钩子生效） |
| 17 | `PermissionRequest` | `permission.request` | `permission_request` | 已发射 | 工具进入权限审批时 |
| 18 | `CompactBefore` | `compact.before` | `compact_before` | 已发射 | 上下文 L3 压缩启动前 |
| 19 | `CompactAfter` | `compact.after` | `compact_after` | 未发射 | 预留：上下文压缩完成后 |
| 20 | `SubagentStart` | `subagent.start` | `subagent_start` | 已发射 | 子代理派发启动 |
| 21 | `SubagentEnd` | `subagent.end` | `subagent_end` | 已发射 | 子代理终态收口 |
| 22 | `OutputReady` | `output.ready` | `output_ready` | 已发射 | 最终可见输出就绪（供 IM 机器人插件投递） |
| 23 | `SessionCreated` | `session.created` | `session_created` | 未发射 | 预留 |
| 24 | `SessionUpdated` | `session.updated` | `session_updated` | 未发射 | 预留 |
| 25 | `SessionDeleted` | `session.deleted` | `session_deleted` | 已发射 | 会话删除后触发清理通知 |
| 26 | `SessionStartup` | `session.startup` | `session_startup` | 未发射 | 预留 |
| 27 | `SessionResume` | `session.resume` | `session_resume` | 未发射 | 预留 |
| 28 | `SessionCompact` | `session.compact` | `session_compact` | 未发射 | 预留 |

---

## 三、工作区 `.mio/hooks.json` 命令钩子规范

源码：[workspace_hooks.rs](../../core-rs/crates/mio-kernel/src/workspace_hooks.rs)

### 3.1 路径与文件校验

- 配置文件位于 `<workspace_root>/.mio/hooks.json`。读取前先执行 `canonicalize`，校验真实路径位于 `workspace_root` 内部且为常规文件，防止符号链接越界读取。
- 文件体积上限为 `512 KiB`，编码须为有效 UTF-8。

### 3.2 规则格式（`WorkspaceHooksFile`）与执行约束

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

- **`timeoutSeconds`**：默认 `15` 秒，上限 `MAX_HOOK_TIMEOUT_SECS = 120` 秒。
- **环境变量截断**：`MIO_HOOK_PAYLOAD` 等环境变量载荷截断上限为 `MAX_HOOK_ENV_PAYLOAD_BYTES = 16 KiB`，适配 Windows `CreateProcessW` 的 32 KiB 环境块限制，避免超长工具输出触发 `E2BIG`。
- **沙箱一致性**：当会话处于 `SandboxMode::Strict` 时，工作区钩子同样经 `ProcessManager` 在 OS 沙箱内执行。

### 3.3 SHA-256 信任校验与防 TOCTOU

- 信任指纹按 `workspaceId -> sha256` 持久化在 `<data_dir>/trusted_workspace_hooks.json`。
- 文件尚未授权或内容变更导致哈希不匹配时，按 Fail-Closed 策略跳过全部规则。
- 用户审查后调用 `POST /api/v1/workspaces/{id}/hooks/trust`（可携带 `expectedSha256` 防止审查与提交之间的 TOCTOU 篡改）完成授权，也可随时通过 `DELETE` 接口撤销。

---

## 四、统一技能系统（`SKILL.md`）与项目技能信任机制

源码：[unified_skills.rs](../../core-rs/crates/mio-kernel/src/unified_skills.rs)

### 4.1 技能加载来源

系统从四个来源汇总可用技能：

- 用户全局技能目录（`<data_dir>/skills/`）
- 已启用插件自带的 `skills/<name>/SKILL.md`
- 已连接 MCP 服务器通过 `MCP_SKILLS_EXTENSION_ID` 声明的远端技能
- 当前绑定工作区的项目级技能（`.agents/skills/*/SKILL.md`、`skills/*/SKILL.md`）

### 4.2 `SKILL.md` Frontmatter 契约

- **`name` 与 `description`**：汇总注入系统提示词 `<available_skills>` 摘要，并支持通过 `skill_list` 查询。
- **`allowed-tools`**：模型调用 `skill(name)` 加载技能正文时，自动将声明的工具写入 `ToolRevealRegistry`；暴露范围仍受会话 `localTools` 授权白名单限制，不会解锁已被会话禁用的工具组。

### 4.3 已知实现缺口（项目级技能未绑定信任路由）

- `WorkspaceHooksManager` 已实现 `is_project_skill_trusted()` 与 `trust_project_skill()`（按 `skill:<workspaceId>:<relPath>` 存储 SHA-256），加载项目技能时默认拒绝未信任文件。
- `trust_project_skill()` 目前尚未在 `mio-server` 中绑定 HTTP 路由，客户端暂时无法对项目级 `SKILL.md` 发起信任确认。
