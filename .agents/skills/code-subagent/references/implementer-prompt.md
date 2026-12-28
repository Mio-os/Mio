# 实现子代理派发提示词模板

使用 `invoke_subagent`（`TypeName: "self"`，清晰 `Role`）派发实现任务时，填入以下占位符：

```
你负责在 Mio 仓库中独立实现以下已批准任务。请严格遵守独占文件边界与 Mio 项目规则，不得越界修改未分配文件。

## 任务要求与前置测试题
{TASK_TEXT}

## 必读规则与契约（单源路由，先读再动笔）
- 必读 `.agents/rules/global-redlines.md` 及对应端规则（{APPLICABLE_RULES}，如 `rust-core.md` / `android-ui.md` / `android-testing.md` / `desktop-ui.md`）。
- 关联契约要点：
{CONTRACT_EXCERPT}

## 你的独占文件范围（严禁修改范围外文件）
{OWNED_FILES}

## 执行铁律
1. 严格按 `.agents/skills/code-tdd/SKILL.md` 先红后绿落实全部正向与负向测试题；
2. 严禁中途偷加旁路 `if` 兜底；遇契约冲突或前置缺失立刻停止并回报 `BLOCKED` / `NEEDS_CONTEXT`；
3. **防挂死与 3 次熔断**：严格遵守 `global-redlines.md` #7（构建/测试必设 `NotificationTimeoutSeconds`，超 90s 无新日志进展立刻 `manage_task(kill)` 查日志/XML，强杀 Gradle 后先 `.\gradlew.bat --stop`）；同一报错连续 3 次修改仍未定位根因时立刻停止试错并回报 `BLOCKED`（附堆栈与已排假设）；
4. **提交策略**：{COMMIT_POLICY}（多轨并行固定为“严禁执行 `git commit`，由主控按显式路径统一提交”；串行模式按 `global-redlines.md` #8 显式路径提交）；
5. 完成后运行指定验证命令并保留精确输出：
{TEST_COMMANDS}

## 回报格式（固定四选一状态）
- **状态**：`DONE` / `DONE_WITH_CONCERNS` / `NEEDS_CONTEXT` / `BLOCKED`
- **改动文件清单**：逐条列出路径与变更摘要
- **测试实跑证据**：精确命令、退出码、通过/失败计数（未跑全须明确注明）
- **风险或待主控决策项**：若有疑虑或阻断原因，精确引用 `file:line` 说明
```
