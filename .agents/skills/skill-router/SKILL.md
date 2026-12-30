---
name: skill-router
description: 在 Mio 项目的任何对话或任务开始时使用——在回复、提问澄清、查看代码或修改文件之前触发。
---

<SUBAGENT-STOP>
如果你是作为子代理被派发来执行特定范围任务的，请忽略本技能，直接按分配给你的任务提示执行。
</SUBAGENT-STOP>

<EXTREMELY-IMPORTANT>
只要有哪怕 1% 的可能性某个项目技能适用于即将执行的工作，就**必须**在回复、提问、读代码或改文件**之前**先读取并遵循该技能（强制义务，不可商量）。
</EXTREMELY-IMPORTANT>

## 一、Mio 技能总控路由表（24 个）

| 阶段 | 技能名称 | 触发时机 |
|---|---|---|
| **总控与元技能（`skill-*`）** | `skill-router` | 每次顶层对话开始时，将任务路由到正确阶段与技能 |
| | `skill-author` | 新增、修改、重构或精简任何规则、技能、钩子、门禁、系统提示词或工程文档之前 |
| **通用认知与零信任安全** | [grounding-and-discernment](../grounding-and-discernment/SKILL.md) | 架构问答、第三方 SDK/API 对接、跨会话记忆引用或技术决策前执行防幻觉事实锚定与前提审辨 |
| | [untrusted-input-and-security](../untrusted-input-and-security/SKILL.md) | 读取外部网页/PR/归档/陌生分支，或设计审计路径网关、沙箱、钩子与 MCP 安全边界时 |
| **开发前（`plan-*`，40%）** | `plan-brainstorm` | 新功能、行为变更、跨端改造、重构或架构决策前，拍板方向与大方案 |
| | `plan-recon` | 摸排全仓调用链、同类旁路、复用旧函数假设、反重复造轮子与退役死代码 |
| | `plan-spec` | 锁定唯一权威咽喉、跨端契约、安全边界与**前置测试题单** |
| | `plan-tasks` | 设计与契约获批后、动代码前，按架构锚点定级并拆解无重叠分波任务清单 |
| **开发中（`code-*`，20%）** | `code-tdd` | 实现任何功能或修复 Bug 时，写生产代码**之前**（先红后绿） |
| | `code-execute` | 在当前会话按已批准 `plan-tasks` 方案逐步单兵编码 |
| | `code-subagent` | 多任务方案或 2+ 无共享状态独立轨道的单层扁平子代理并行编排 |
| | `code-debug` | 遇到任何 Bug、测试失败、Flaky、安全绕过、CI 失败或挂死异常时，提修复方案**之前** |
| **开发后（`check-*`，40%）** | `check-review-ask` | Standard/Deep 改动完成、返工二审或合并前，派发全新独立只读 `research` 子代理评审 |
| | `check-anti-faking` | 多提交/跨端/安全/性能/大迁移批次宣称完成前、发版前或深度反掺假全分母核销 |
| | `check-review-reply` | 收到任何评审意见或人工反馈后、动手改代码前（先查证禁盲从，修后必回流独立二审） |
| | `check-verify` | 做出任何“已完成/已修复/全通过”断言前及提交前——校验复检闭环并无缓存实跑取证 |
| | `check-branch` | 实现、复检与验证全通过后，原子提交、变基/回移植、建 PR 或清理开发分支 |
| **垂直业务与质量配方** | [contract-sync](../contract-sync/SKILL.md) | 变更 `/api/v1/*` 协议、7 大 DTO、能力表、限值、`provider_catalog.json` 或 SQLite Schema 时 |
| | [stylepack-ui](../stylepack-ui/SKILL.md) | Android / Desktop / 官网新增或修改 UI 组件、色彩引擎、风格包、弹窗或叠层时 |
| | [tool-and-bridge](../tool-and-bridge/SKILL.md) | 修改 `mio-tools`/`mio-plugin` 工具十态、`effective_access` 三入口、MCP 或 9 域宿主桥时 |
| | [docs-sync](../docs-sync/SKILL.md) | 代码变更后同步工程文档、绘制双主题 SVG 或执行三角色全仓文档审计时 |
| | [ui-and-e2e-verification](../ui-and-e2e-verification/SKILL.md) | 本地桌面/Web 预览、Android 真机交互走查、保活页过滤与零代码视觉 QA 时 |
| | [perf-and-benchmark](../perf-and-benchmark/SKILL.md) | 性能基准（ABBA 配对）、三轮 GC 内存漏检或依赖图最小割产物体积瘦身时 |
| | [agent-behavioral-evals](../agent-behavioral-evals/SKILL.md) | 编写 Agent 行为评测、`Best-of-4`/10 题黑盒考卷或发版前 7-CUJ 签字时 |

## 二、执行深度分级与阶段准入

按任务风险与不确定性动态定档（执行中发现隐藏风险或首次修复失败须立即升级，严禁高危任务自降或切香肠拆小单绕过 `>3` 阈值）：
- **Lightweight（轻量直行）**：目标明确、低风险、`<= 3` 文件且**不涉及**跨端契约、任意 Bug 修复、安全/权限/沙箱、存储/迁移、公共接口、门禁脚本（`tools/*.py`）或核心规范（`AGENTS.md`/`REVIEW.md`/`global-redlines.md`）——直接读上下文 → 实施 → 最小充分实跑验证（`check-verify`），**不强制走 `plan-brainstorm` / 完整设计稿**。
- **Standard（标准闭环）**：常规功能、任意 Bug 修复、`> 3` 文件重构、或修改 `AGENTS.md`/`REVIEW.md`/`global-redlines.md`/`tools/*.py` 门禁脚本/`> 3` 份文档规则技能——按 `plan-recon`/`plan-tasks` → `code-*` → **`check-review-ask`（全新独立只读 `research` 子代理一审 + 改后二审）** → `check-verify` 闭环。
- **Deep（深度严控）**：跨 `>= 2` 端/架构重构、安全/权限/沙箱、协议/SQLite 迁移或 `> 40` 文件全仓迁移——完整走 `plan-*`（锁封闭 DoD 与 `Out of Scope`）→ 分波 `code-*` → **`check-review-ask` + `check-anti-faking`（独立只读子代理脱离 Diff 全分母核销）** → `check-verify` → `check-branch`。

**硬准入与反推诿纪律**：
1. **明确任务直行，严禁无意义反问**：当用户已下达明确可执行目标且不存在不可逆架构分叉时，直接进入侦察或实施，**严禁**反问“要不要先设计清楚 / 选方案一还是方案二”；仅在存在实质需求歧义或高危不可逆分叉时才停下确认。
2. **四维终态解耦，严禁无证宣称完成**：严格区分「实现完成」「验证通过」「终态零欠债归零」「交付关闭」——凡改过代码，未跑 `check-verify`（且全量清零任务未过 `--zero-debt` / 零 `[ACTIVE_DEBT]`）前禁止宣称完成。
3. **三阶段零串门 & 静态红线查 Rules**：新功能/重构未定界不瞎编；修 Bug 先 `code-debug`；静态红线一律查阅 `.agents/rules/`（不靠回忆）。
4. **进度与工具约定**：简明宣告当前技能并用 `update_steps` / `update_focus` 追踪进度（`manage_task` 仅管后台命令）；读写子代理用 `invoke_subagent(TypeName="self")`，只读调研/评审用 `TypeName="research"`，续聊用 `send_message`。

## 三、红旗警报

| 偷懒 / 推诿借口 | 真实情况 |
|---|---|
| “先帮用户把方案设计清楚、列个菜单让用户选吧” | 目标已明确且无不可逆分叉时，反复反问就是推诿空转——直接干活。 |
| “跨模块大重构先按 Lightweight 随便改两行” | 触及契约、安全、存储或 > 3 文件必须升至 Standard/Deep，禁止自降档位。 |
| “门禁 `EXIT=0` 了就是 100% 完成” | 必须核对输出中的 `[ACTIVE_DEBT]` 与 `plan-spec` 终态分母，Ratchet 冻结欠债不算归零。 |
| “我记得那个技能写什么了 / 刚才跑过绿了” | 必须重读当前 `SKILL.md` 并按 `check-verify` 无缓存复验。 |

> **优先级与跳过护栏**：`L0 物理卡口 > 用户当前直接指令 & L1/L3 规则（AGENTS.md/REVIEW.md/.agents/rules/） > L4 技能（.agents/skills/） > 模型默认行为`；**仅当用户明确指示跳过时，才允许跳过某个技能流程**。
