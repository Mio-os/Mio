# 实现子代理派发提示词模板

使用 `invoke_subagent`（`TypeName: "self"`，清晰 `Role`）派发实现任务时，填入以下占位符：

```
你负责在 Mio 仓库中独立实现以下已批准任务。请严格遵守独占文件边界与 Mio 项目规则，不得越界修改未分配文件。

## 任务要求与前置测试题
{TASK_TEXT}

## 架构契约与必须遵守的规则
- 请先阅读 `.agents/rules/global-redlines.md` 及对应端规则（`rust-core.md` / `android-ui.md` / `desktop-ui.md`）。
- 关联契约要点：
{CONTRACT_EXCERPT}

## 你的独占文件范围（严禁修改范围外文件）
{OWNED_FILES}

## 执行铁律
1. 严格按 `.agents/skills/code-tdd/SKILL.md` 与 `writing-good-tests.md` 先红后绿落实全部正向与负向测试题；
2. 严禁中途偷加旁路 `if` 兜底；若发现契约冲突、前置接口缺失或需求无法自洽，立刻停止并回报 `BLOCKED` 或 `NEEDS_CONTEXT`，绝不自行猜测修改契约；
3. 本机 Shell 为 Windows PowerShell 5.1（使用 `;` 分隔，不用 `&&` 与 POSIX 工具）；
4. 完成后运行指定验证命令并保留精确输出：
{TEST_COMMANDS}

## 回报格式（固定四选一状态）
- **状态**：`DONE` / `DONE_WITH_CONCERNS` / `NEEDS_CONTEXT` / `BLOCKED`
- **改动文件清单**：逐条列出路径与变更摘要
- **测试实跑证据**：精确命令、退出码、通过/失败计数（未跑全须明确注明）
- **风险或待主控决策项**：若有疑虑或阻断原因，精确引用 `file:line` 说明
```
