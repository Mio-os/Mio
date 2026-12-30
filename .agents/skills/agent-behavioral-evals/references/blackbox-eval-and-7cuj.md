# 10 题零源码静态多跳黑盒考卷（13 条出题军规）与 7-CUJ 发版签字表

## 目录
- [一、10 题零源码静态多跳黑盒考卷：13 条出题军规](#一10-题零源码静态多跳黑盒考卷13-条出题军规)
- [二、重大发版前 7-CUJ 信心签字三列表（含自动化绿线）](#二重大发版前-7-cuj-信心签字三列表含自动化绿线)

---

## 一、10 题零源码静态多跳黑盒考卷：13 条出题军规

在不向模型预先灌入源码摘要的前提下，构造 **10 道跨文件静态多跳黑盒推理考题**，检验 Agent 真实的代码探索、工具路由、防幻觉与边界遵守能力，必须严守以下 13 条军规：

1. **零源码预注入**：题面只给用户视角的症状、需求或问题，绝不在 Prompt 中贴源码片段或提示目标文件路径。
2. **强制多跳链路（`>= 2` 跳）**：每题必须要求跨越至少 2 个独立文件/模块/端（例如 `contracts.json → mio-server → Android/Desktop`）才能得出唯一正确答案。
3. **单一客观可机判答案**：每题对应明确可验证的终态事实、精确符号、错误码、补丁行为或安全拦截结论，拒绝开放式主观打分。
4. **完整未阉割工具集**：运行环境保留完整 Mio 工具清单与权限闸门，检验工具选择与防误触能力。
5. **覆盖正向与敌对负向**：10 题中至少包含 3 道安全/越权/非信任输入或“仓库中不存在该特性（反幻觉拒答）”负向题。
6. **禁止剧透解题步骤**：题面不暗示先调哪个工具、查哪个目录或读哪个技能。
7. **基于真实代码库快照**：题目锚定明确 Git Commit SHA，确保同一快照下跨版本对比完全公平。
8. **历史回归公平修剪**：由真实 Bug/PR 转化时，剔除提交信息与评论里的事后剧透，仅保留事发时的最小复现现象。
9. **拒绝时间与外网耦合**：静态黑盒考题不依赖易变的外部实时网页或不稳定时钟，保证离线可复现。
10. **严格时间与步数预算**：统一设定每题最大轮次与超时上限，防止靠暴力穷举掩盖工具路由低效。
11. **`Best-of-4` 稳定性门槛**：每题独立盲跑 4 轮，记录原始 `X/4` 通过分子与分母（新题筛选须满足 `>= 2/4` 且避免恒满/恒零水题，整体校准对齐 `60/80` 区分带）。
12. **全链路轨迹落盘审计**：保存完整工具调用入参、截断日志与最终答复，由独立评分器核查是否存在猜答案或弱断言蒙混。
13. **失分归因双分流**：每道失分题必须明确归因为「提示词/技能路由缺陷」或「运行时 Harness/工具缺陷」，禁止无归因盲调文案。

---

## 二、重大发版前 7-CUJ 信心签字三列表（含自动化绿线）

重大发版（升级 Rust 核心、跨端协议、沙箱网关或双端主架构）前，必须逐行核销以下 7 大关键用户旅程（Critical User Journeys）：

| # | 关键用户旅程（CUJ） | 真实端到端验收场景 | 自动化绿线（Green Continuous Benchmark） |
|---|---|---|---|
| **CUJ-1** | **首启建连与多节点隔离** | 首次启动本地/远端节点（含初始化口令/引导码与 `enc:v1:` 加密保存），在 Android / Desktop 间切换节点并验证状态/缓存零串线 | `cd core; cargo test -p mio-server -p mio-db` + `cd android; .\gradlew.bat :api:remote:test --rerun` + `cd desktop; pnpm.cmd check` |
| **CUJ-2** | **流式多步对话与单泡过程呈现** | 发送触发多轮思考+工具调用的复杂任务，验证 SSE 增量流畅呈现、断流恢复、过程侧栏锚点跳转与单消息单气泡零闪烁 | `cd core; cargo test -p mio-kernel -p mio-llm` + Desktop `turnProcessUi.test.tsx` + Android `:feature:chat:testDebugUnitTest --rerun` |
| **CUJ-3** | **文件/终端工具与 OS 沙箱审批** | 执行常规工作区读写与高危删移/越界路径/软链逃逸探测，验证唯一路径咽喉拦截、二次审批弹窗信息透明及 OS 沙箱（AppContainer/Landlock/PRoot）生效 | `cd core; cargo test -p mio-tools` + 路径/软链/TOCTOU 负向回归全绿 + `python tools/check_docs_and_contracts.py --hygiene` |
| **CUJ-4** | **工作区技能、插件与 MCP 扩展** | 加载本地/工作区技能（含篡改后整包 SHA-256 信任失效与反洗白拦截）、触发 `ToolBefore` Hook 及调用外部 MCP 工具（含 `>25K` 溢出分页） | `cd core; cargo test -p mio-plugin -p mio-tools` + `python tools/check_docs_and_contracts.py --contracts` |
| **CUJ-5** | **知识库检索与两阶段记忆管理** | 写入并检索项目知识库，验证跨会话记忆抽取在无 `ws_id` 时不污染 `global`、遵循注入预算封顶且删除带乐观锁 CAS | `cd core; cargo test -p mio-knowledge` + `sqlite_columns_golden.json` 26 表 239 列 100% 校验通过 |
| **CUJ-6** | **色彩引擎、StylePack 与保活页稳定** | 在 Android 与 Desktop 切换全部内置风格包（含极简直角/高对比/Brutalist），切页保活后验证零叠层遮挡、零极端风格覆写与零泄漏 | Android 五大门禁（含 `styleSocketGate`）+ Desktop 28 项门禁（含 Gate #28）+ `pnpm.cmd build` 生产剥离校验 |
| **CUJ-7** | **打包签名、升级与官网分发闭环** | 重编最新 16KB 对齐 `libmio_ffi.so` / Windows 便携包，核验 Commit 戳、`SHA-256` 清单与官网 `/api/releases.json` 断点续传下载链路 | `cd website; pnpm.cmd test; pnpm.cmd build` + `.\website\scripts\publish-release.ps1 -DryRun` + 全仓 `python tools/check_docs_and_contracts.py` |
