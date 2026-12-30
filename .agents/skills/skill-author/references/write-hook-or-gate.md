# 物理卡口编写指南（L0 静态门禁 & 按需新建 `.agents/hooks.json`）

**铁律：模型是概率系统，长对话中一定会遗忘或漂移；凡是能用代码、正则、AST 或生命周期钩子 100% 判定的硬禁令，必须落入 L0（0 Token、确定性强制），绝不靠在提示词里反复叮嘱。**

## 一、三类 L0 载体选型

| 载体 | 位置 | 触发时机 | 最适合拦截什么 |
|---|---|---|---|
| **静态架构/契约/卫生门禁** | `tools/check_docs_and_contracts.py` · `tools/hygiene_gate.py` · `tools/style_socket_gate.py` · `tools/dimens_gate.py` · `desktop/scripts/check-gates.mjs` | 手动、`check-verify`、CI 与 `pre-commit` | 模块依赖边界、跨端契约/SQLite 对齐、样式插槽与 0 字节裁剪、代码卫生（H1–H21）、Ratchet 存量只减不增 |
| **Git 提交卡口** | `tools/pre_commit_check.py` | 每次 `git commit` 前 | 敏感路径防入库、单文件行数硬门、按暂存路径精准触发对应端门禁 |
| **Antigravity 生命周期钩子** | `.agents/hooks.json`（当前仓库未启用，按需新建） | Agent 运行期事件：`PreToolUse` / `PostToolUse` / `PreInvocation` / `Stop` | 运行时硬阻断高危命令（如 `git commit --no-verify`、`git push --force`、PowerShell `&&`/`||`、越界写 `docs/superpowers/`）或工具后自动注入诊断 |

## 二、Antigravity `.agents/hooks.json` 编写硬规范（当前仓库未启用，按需新建）

1. **格式与契约**：顶层为具名 hook 对象，支持 `enabled` 与事件数组（`PreToolUse`/`PostToolUse` 需用 `matcher` 正则匹配工具名，如 `"run_command"`、`"write_file|edit_file"`）。
2. **stdin/stdout 严格 camelCase protojson**：
   - 钩子脚本从 `stdin` 读 JSON（`PreToolUse`/`PostToolUse` 载荷工具字段为 `toolCall.{id,name,args}`），向 `stdout` 输出合法 JSON（未知顶层字段会导致反序列化失败）；
   - **`PreToolUse` 硬阻断（Antigravity 宿主实测）**：进程退出码必须为 **`0`** 且 `stdout` 输出 `{"decision": "deny", "reason": "清晰中文阻断原因与合规做法"}`（注意：工作区级 hook 返回非零退出码（含其他 CLI 如 Gemini CLI 的 `Exit 2`）或超时都会在 Antigravity 下静默 **fail-open**，严禁混用协议；因此脚本本身必须健壮快速并在 Antigravity 内恒走 `exit 0 + {"decision":"deny"}`）；
   - **完整性指纹审计**：对启用的 Hook 条目按 `name + command` 计算 SHA-256 指纹追踪篡改风险；
   - **`PreInvocation` 防刷屏**：每次模型调用都会触发（不止每轮用户输入），必须按 `invocationNum == 0` 或状态文件去重；
   - **同步性能红线**：钩子同步阻塞 Agent 循环，必须控制在毫秒级（轻脚本检查参数/路径即可，重型构建与全量单测一律留在 `tools/` 与 `pre_commit_check.py`）。
3. **本机兼容与工作目录（CWD）**：Antigravity 执行 `hooks.json` 时，子进程工作目录固定为 **`.agents/`**（非仓库根目录）；Windows 下经 `cmd /c` 执行，调用仓根脚本必须写 `python ../tools/<script>.py`（误写 `python tools/...` 会因找不到脚本而静默 fail-open）。

## 三、新增或升级静态门禁的 5 项反绕过自审清单

1. **作用范围不自我阉割**：扫描覆盖全仓受管目录，严禁因图省事把范围缩窄到单个子目录（如仅扫 `designsystem/` 而放跑 `shell/` 与 `features/`）。
2. **词法剥离完整**：扫描前先剥离注释与字符串字面量，处理多行拆分、通配符 `*`、别名导入 `as`（含 Kotlin 反引号关键字）、无参默认转场调用、模板字符串与内联非简写属性；对纯正则门禁记录已知极端文法边界而不陷入无限补丁循环。
3. **双端对称接入 `pre_commit_check.py`**：新增门禁脚本或 Ratchet 基线 JSON 后，必须同步扩展 `tools/pre_commit_check.py` 触发规则（修改门禁脚本或基线自身也必须触发复验）。
4. **测试源码集分类单源统一**：Kotlin 测试路径判定统一覆盖 `src/test/`、`src/testDebug/`、`src/testRelease/`、`src/androidTest*/`、`src/commonTest/`、`src/jvmTest/`，避免测试变体被误按生产 600 行上限拦截。
5. **Ratchet 基线 Fail-Closed 与真入口自测**：
   - 基线校验必须拒绝缺文件、坏 JSON、主路径模块偷渡或幽灵模块；
   - 必须配套正反例单测（`tools/test_gates.py` / `tools/test_doc_gate.py` / `desktop/tests/desktopGatesRatchet.test.tsx`），每条新规则至少 1 条“删掉规则即红”的负向用例与 1 条防误报正例。
