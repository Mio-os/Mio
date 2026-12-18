# ExecPlan: Mio 全量自治巡检与进化逻辑层 v3（OpenAI Harness + Anthropic Long-Running Harness 全量移植）

## Purpose / Big Picture
将 **OpenAI Harness Engineering** 与 **Anthropic Long-Running Harness / Claude Code QA** 的完整自动化验证、反熵增、变异打假、AI Agent 评测、安全扫描与分层定时调度逻辑层全量移植进 Mio（`tools/qa_runners/` + `core-rs/` + `core/` + `desktop/` + `~/.gemini/config/plugins/mio-evolver/`），覆盖全部 **18 条测试赛道**（16 条工程与 UI 赛道 + 赛道 17 AI Agent `pass@k`/`pass^k` 行为评测 + 赛道 18 安全/SAST/CVE/密文扫描）与 **10 项双大厂核心原语**（G1–G10），彻底根治旧版巡检偏科刷 UI 的问题。所有修复均在隔离 worktree 分支完成并通过独立 `ruthless-reviewer` `PASS`，**绝不自动合并回 `main`**、**绝不 `git push`**。

## Progress
- [x] (2026-12-19 01:24) 阶段 0：完成 `prior-art-auditor` 行业先例深审与 `repo-explorer` 全仓测绘，修订工具选型（`jqwik` → `kotest-property-jvm:6.2.7`、`@axe-core/playwright` → `axe-core` + Python Playwright、`Stryker >= 10.1.1`、`pitest >= 1.19.0 + pitest-kotlin-plugin`）并补全 G1–G10 + T0/T1/T2/T3 4 档分层调度架构。
- [x] (2026-12-19 01:45) M1：安装全部 Windows 工具链并落盘统一运行器协议（`common.py`）、总线入口（`run_track.py`）、全量 18 赛道矩阵账本、零信任 `evidence_gate_v3.py`、G1 抖动隔离账本、G4 上下文预算截断、G5 自动 `git bisect`、G6 修复指引、G7 工作树可查询遥测、G8 剪枝审计。
- [x] (2026-12-19 01:58) M2：落地静态环卫（T01）、安全/SAST/CVE/密文扫描（T18）、契约 4 态脏输入动态扫射（T04）、Rust vs JVM 双核差分对拍（T06）、结构化模糊轰炸（T07 + `core-rs/fuzz/` 靶子）。
- [x] (2026-12-19 02:05) M3：落地三端属性测试（T05：Rust `proptest` + JVM `kotest-property-jvm` + Desktop `fast-check` 覆盖 8 大核心不变量）、并发竞态压测（T08）、混沌故障注入与 RAII 零泄漏核验（T10）。
- [x] (2026-12-19 02:18) M4：落地蜕变关系校验（T09）、AI Agent `pass@k`/`pass^k` 行为评测与轨迹打分（T17）、三端增量变异打假（T11：`cargo-mutants` + `pitest` + `Stryker`）、长时浸泡与泄露监控（T12）。
- [x] (2026-12-19 02:26) M5：落地灰盒三方穿透断言（T03：请求体×SQLite×stderr）、双端规格黑盒矩阵（T02）、动态 A11y `axe-core`（T13）、视觉黄金像素回归（T14）、布局物理交互剧本（T15）、产品化全端硬件帧率与性能剖面（T16，含 PEFM00 3 档 `gfxinfo` + 离线降级）。
- [x] (2026-12-19 02:53) M6：升级 `mio-evolver` v3 调度器与 `qa_v3_workflow.py`（4 档 T0/T1/T2/T3 分层节奏 + 防偏科配额 + 永久锁死 `auto_merge_to_main=false` + G9 风控分级/运行回执/进程收割 + G10 强上下文重置与锁文件 + 隔离工作树子进程复验）、通过 3 轮独立 `ruthless-reviewer` 严审获得 **PASS**、完成清洁 18/18 `debut_r3` 全量首秀与跨端全仓硬门禁。

## Surprises & Discoveries
- Observation: Mio 使用 Gradle `9.8.1` + Kotlin `2.4.21` + **JUnit Platform `6.1.3`** + Java 17 bytecode 目标。
  Evidence: `gradle/libs.versions.toml:31-32`、`prior-art-auditor` 核实 `jqwik 1.10.x` 仅编译到 JUnit Platform 1.x 会报 `NoSuchMethodError`，`jqwik2` 需 Java 21；改用 `io.kotest:kotest-property-jvm:6.2.7` 零引擎冲突。
- Observation: `@stryker-mutator/vitest-runner` 在 Vitest 5.1.2 上 `< 10.1.0` 存在 Issue `#6210`（全部误报 Survived），且 `10.1.x` 禁用 `--logLevel debug`（Issue `#6258` 循环 JSON 崩溃）；`@fast-check/vitest` 动态 `(with seed=...)` 标题会导致 Stryker `testNamePattern` 失配，需改用静态 `it()` + `fc.assert()` 与固定 `FAST_CHECK_SEED`。
  Evidence: `desktop/stryker.config.mjs`、`desktop/tests/coreInvariants.prop.test.ts` 与 `docs/guides/pitfalls.md` 第 13 节。
- Observation: Windows 上设置共享 `CARGO_TARGET_DIR` 会污染 `cargo-mutants` 基线构建；系统代理会拦截 `urllib` 并发回环压测；PITest 1.23 在开启 `enableDefaultIncrementalAnalysis` 时触发 `ErroringHistoryFactory`。
  Evidence: `tools/qa_runners/mutation_auditor.py`、`tools/qa_runners/common.py`（`ProxyHandler({})`）与 `docs/guides/pitfalls.md` 第 13 节。
- Observation: 首秀实测直接暴露出仓内 2 组真实缺陷（而非假绿）：Track 06 捕获 Rust 与 JVM 在 `GET /api/v1/presets`（响应体漂移）与 `POST /api/v1/sessions/new`（Rust `201` vs JVM `400`）的双核行为不一致；Track 18 捕获 5 条真实 RustSec 漏洞（`libsqlite3-sys`、`zip`）与 1 条 Desktop 生产依赖高危漏洞；Track 11 变异测试发现并闭环了 `mio-tools/src/policy.rs` 未测分支（杀伤率升至 100%）及 `desktop/src/api/partPatch.ts` 未覆盖分支（杀伤率由 30.65% 升至 73.08%、0 未覆盖）。
  Evidence: `out/qa_v3/debut_r3/tier_summary.json`、`out/qa_v3/debut_r3/track_{06,11,18}/result.json`。

## Decision Log
- Decision: 采用 4 档分层节奏（T0 Gate `<90s` / T1 Diff Sentinel 2-4h 或 HEAD 推进 / T2 Nightly `02:00` 深度配额轮转 / T3 Weekly `Sun 03:00` 全基线 + Agent Eval + 剪枝审计）替代单一混合定时循环。
  Rationale: `[UPGRADE · OFFICIAL-PRIMITIVE]` 严格对齐 OpenAI Harness Engineering 与 Anthropic `/loop` + Scheduled + Routines + `--fast` 采样。
  Date: 2026-12-19
- Decision: JVM 属性测试采用 `io.kotest:kotest-property-jvm:6.2.7` 替换 `jqwik`。
  Rationale: `[REJECTED -> UPGRADE]` 避免 JUnit Platform 6.1.3 运行期链接崩溃，支持 `runTest` 协程与 Java 17。
  Date: 2026-12-19
- Decision: Desktop 动态 A11y 采用本地 `axe-core` JS + Python Playwright `add_script_tag` 替换 `@axe-core/playwright`。
  Rationale: `[REJECTED -> UPGRADE]` 零重复 Chromium 安装、离线安全、强制 UTF-8 读取。
  Date: 2026-12-19
- Decision: 全面纳入 OpenAI & Anthropic 额外 10 项工程纪律（G1–G10），永久锁死 `auto_merge_to_main = false`，并在双层反作弊钩子（`tools/agent-hooks/pre_tool_guard.py` 与 `mio-evolver/hooks/anti_cheat_guard.py`）同时保护 `tools/qa_runners/` 与 `tools/test_qa_v3_gates.py` 防止编辑与 shell 覆写。
  Rationale: 满足用户“全量搬运双大厂自动化逻辑层、全部安装、绝不自主并入 `main`”三条铁律，经 3 轮独立 `ruthless-reviewer` 审查确认无绕过路径。
  Date: 2026-12-19

## Outcomes & Retrospective
- **最终验收结果**：
  - `out/qa_v3/debut_r3/tier_summary.json`：18/18 赛道全部真实执行（`executed=18, skipped=0, infra_errors=0, flakes=0`，总耗时 `514.25s`，18/18 `evidence_ok=true`，0 违规）；16 条赛道全绿，2 条赛道（Track 06 双核差分、Track 18 依赖 CVE）如实暴露真实仓内缺陷。
  - `out/qa_v3/t1_r3_dedup/tier_summary.json`：实证实测 G2 `git_tree_sha` 防重跑（5 条绿灯赛道 `SKIPPED_CLEAN`）与 G1 3 次复核协议（Track 06 / Track 18 均 `passed=0, failed=3, total=3` 确认为真 Bug）。
  - `out/qa_v3/debut_r3/pruning_audit.json`：UI 赛道总耗时占比 `7.8%`（远低于 `<=15%` 防偏科红线），`never_run_tracks=[]`。
  - `ruthless-reviewer` 第 3 轮独立审查最终裁决：**PASS**（0 `[P0]` · 0 `[P1]` · 0 未验证声明）。
  - 全仓跨栈硬门禁全绿：`python tools/test_gates.py`（18/18 OK）、`python tools/check_docs_and_contracts.py`、`cargo test --workspace` + `cargo clippy -- -D warnings`、`desktop` `pnpm check` + `dom-a11y-gate.mjs`、`./gradlew :core:{domain,repository,kernel,remote}:test lineGate architectureBoundaryGate popoverGate`。
- **与 OpenAI / Anthropic 生产完整版的坦诚残余差距（留待用户定夺下一步优先级）**：
  1. 常驻后台定时触发器（`T1`/`T2`/`T3` Cron）已配置预设但未开启常驻，等待用户确认后按需激活；
  2. 当前首秀为 `--fast` 采样档（97/279 路由、27/263 共享路由、210 模糊用例、3 热点文件变异），全量非 `--fast` 夜间基线（T2）尚未首跑；
  3. Track 17 目前为 0-token 确定性工具网关 3-trial 评测，尚未接入真实 LLM 多轮轨迹与保密集（holdout）；
  4. `core-rs/fuzz/` 覆盖率引导 libFuzzer 靶子已就位但受 Windows 平台限制需在 Linux/WSL2 夜间执行；
  5. 尚未实际跑完一轮“由 QA v3 发现 Track 06/18 缺陷 → 自动拉起隔离 worktree 修复分支 → 独立复审待人审批”的端到端实战闭环。
