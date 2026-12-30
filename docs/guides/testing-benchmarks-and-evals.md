# 真入口测试、性能基准与行为评测手册

本手册汇总 Mio 的三阶段真入口测试体系、Flaky 复现与 CI 分诊规范、统计性能基准及 Agent 行为评测口径（对应技能见 [code-tdd](../../.agents/skills/code-tdd/SKILL.md)、[check-anti-faking](../../.agents/skills/check-anti-faking/SKILL.md)、[perf-and-benchmark](../../.agents/skills/perf-and-benchmark/SKILL.md) 与 [agent-behavioral-evals](../../.agents/skills/agent-behavioral-evals/SKILL.md)）。

---

## 1. 三阶段真入口测试体系与 RF1–RF4 反掺假

1. **阶段一（`plan-spec`）**：编码前冻结前置测试题单（正向 + 边界 + 可杀变异敌对负向）与第 7 槽量化 DoD。
2. **阶段二（`code-tdd`）**：真入口先红后绿（越线先写生产代码则删掉重写），单测单行为，三端黄金基线：
   - **Rust**：`cargo test -p <crate>`，复杂结构用整对象深相等（如 `pretty_assertions::assert_eq!`），严禁 `unsafe { std::env::set_var(...) }`；
   - **Android**：遵守 [android-testing.md](../../.agents/rules/android-testing.md)（Windows `OkioStorage`、`canExecute()` 陷阱、Robolectric 主线程禁 `runBlocking`、每个测试任务后单独附 `--rerun`）；
   - **Desktop**：Vitest 覆盖失败三连（`res.ok === false`、`status == null`、`trusted === false`），生产裁剪经 `pnpm.cmd build` 实扫 `desktop/dist`。
3. **阶段三（`check-anti-faking`）**：由独立只读 `Goal-Fulfillment Auditor` 脱离 Diff 全分母核销，并按 RF1–RF4 与六阶真红灯自证（真入口、因正确原因变红、正交差分回退必红、确定性并发同步、零自我治愈断言、测试名诚实匹配）逐文件反查测试真伪。

## 2. Flaky 稳定复现与 CI 排障优先级

- **CPU 饥饿绑核复现**：Windows PowerShell 设 `(Get-Process -Id $PID).ProcessorAffinity = 3`（Linux 用 `taskset -c 0-1`），配合 `--retries 0 --runs 30 --concurrency 1` 并汇报原始 `X of Y` 分母；回归定位用 Fail-Closed `git bisect`（环境/构建失败返回 `exit 125`）。
- **CI 失败分诊优先级**：按 **`Build > Lint > Types > Tests`** 逐层收敛，先修根因编译/门禁级联报错。

## 3. 统计性能基准、三轮 GC 漏检与依赖图最小割

- **严谨基准**：进程冷启动独立样本 → 双轮 A/A 零偏置校准 → 同机 ABBA 交错配对；采用 `e2e` vs `minimal-server` 差值剥离归因，`<2ms` 高频路径执行 `500 serial + 5000 load` 并监控 `CPU Steal %`（超 `1.0%` 样本作废）。
- **三轮 GC 漏检**：稳态 Baseline GC 后重复目标操作 `N >= 5` 轮采快照 #2、再重复 `N` 轮采快照 #3，仅锁定 #1→#2→#3 连续净增对象簇。
- **依赖图最小割瘦身**：构建大小加权依赖图 → SCC 缩点 → Louvain/Leiden 社区发现 → 超源汇保护边有向 s-t Min-Cut → `Provisional Cut` 实测产物验证。

## 4. Agent 行为评测（EDK）、10 题黑盒考卷与 7-CUJ 签字

- **EDK 核心原则**：严禁阉割工具集；历史真实 PR 公平修剪不剧透；每道新题以 **`Best-of-4`（`>=2/4` 过半）** 验稳并校准在 **`60/80` 区分带**；按稳定性从 `USUALLY` 晋升至阻断级 `ALWAYS`。
- **10 题零源码静态多跳黑盒考卷**：遵循 13 条出题军规（零源码预注入、`>=2` 跳跨文件、完整工具集、含 `>=3` 道安全/反幻觉负向题、全链路轨迹防弱评分器），详细规则与重大发版前 **7-CUJ 三列表（含自动化绿线）** 见 [blackbox-eval-and-7cuj.md](../../.agents/skills/agent-behavioral-evals/references/blackbox-eval-and-7cuj.md)。
