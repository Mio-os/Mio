# parallel_review — 多路并行分析与审校（官方样例）

演示基于 Mio 生产级钩子原语（`opt_in` 按需挂载、`Promise.all` 并发 `mio.llm.complete` / `mio.agent.runTask`、`mio.turn.reportActivity`）构建跨端编排插件，同一份压缩包在 Android / Linux / Windows 全端通跑。

## 使用

1. 导入 `parallel_review.zip` 并启用插件。
2. 在助手或会话配置的 `enabledHooks` 中按需勾选：
   - `parallel_review:on_before_turn`（前置并行提取）
   - `parallel_review:on_after_turn`（后置质量审校）
3. 可选在插件配置中指定 `helper_model_id` 或切换 `use_run_task` 体验隔离 Agent 子任务。
