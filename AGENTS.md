# AGENTS.md — Mio 开发与上下文总纲

Mio 是本地优先的跨设备 AI Agent 系统：单一无头 Rust 运行时（`core/`）经 `/api/v1/*` HTTP + SSE 驱动 Android（`android/`：`app/`、`api/`、`client/`、`feature/`、`platform/`）与 Desktop/Web（`desktop/`，Tauri 2 + React 19），另含官网分发站（`website/`）。

## 1. 权威优先级、分级闭环与四维终态

- **规范优先级**：`L0 物理门禁（docGate/contractGate/hygieneGate/Gradle/pnpm） > 用户当轮显式指令 & L1/L3 规则（AGENTS.md / REVIEW.md / .agents/rules/） > L4 技能（.agents/skills/）`。**仅当用户明确指示可跳过某护栏时才允许跳过**。修改深层代码前须自下而上查阅就近目录 `README.md`（若存在更具体的子目录约定，以更近者优先）。
- **四维终态解耦**：「实现完成」「验证通过」「零欠债归零」「交付关闭」四者独立，不得混为一谈。
- **40-20-40 分级硬闭环（严禁跳过复检直接交差）**：
  - **Lightweight**（`<=3` 文件、目标明确、**不涉**跨端/Bug 修复/安全/权限/沙箱/协议/存储/门禁/核心规范）：实施 → `check-verify`。
  - **Standard**（`>3` 文件、跨模块功能、任意 Bug 修复、或改 `AGENTS.md`/`REVIEW.md`/`global-redlines.md`/`tools/*.py` 门禁脚本/`>3` 份文档规则技能）：`plan-*` → `code-*` → **`check-review-ask`（全新只读 `research` 子代理一审 + 改后独立二审）** → `check-verify`。
  - **Deep**（跨 `>=2` 端重构、安全/沙箱/权限、协议/SQLite 迁移或大批次改造）：`plan-*`（冻结 7 槽位规格与分波）→ `code-*` → **`check-review-ask` + `check-anti-faking`（独立只读子代理脱离 Diff 全分母核销）** → `check-verify` → `check-branch`。

## 2. 六层上下文地图（L0–L5）

- **L1 根宪法与评审宪章**：[AGENTS.md](AGENTS.md)（`CLAUDE.md`、`GEMINI.md` 桥接至此）· [REVIEW.md](REVIEW.md)（P0–P3 量化分级与合入铁律）
- **L2 系统拓扑与四端就近地图**：[ARCHITECTURE.md](ARCHITECTURE.md) · [core/README.md](core/README.md) · [android/README.md](android/README.md) · [desktop/README.md](desktop/README.md) · [website/README.md](website/README.md)
- **L3 七大静态不变量红线（`.agents/rules/`）**：常驻 [global-redlines.md](.agents/rules/global-redlines.md)；按触及域必读 [rust-core.md](.agents/rules/rust-core.md) · [android-ui.md](.agents/rules/android-ui.md) · [android-testing.md](.agents/rules/android-testing.md) · [desktop-ui.md](.agents/rules/desktop-ui.md) · [ci-and-supply-chain.md](.agents/rules/ci-and-supply-chain.md) · [ux-copy-and-strings.md](.agents/rules/ux-copy-and-strings.md)
- **L4 24 项技能总览（每次对话与开发先遵循 [skill-router](.agents/skills/skill-router/SKILL.md)）**：
  - **总控与规范治理**：[skill-router](.agents/skills/skill-router/SKILL.md)（分级路由与 `<SUBAGENT-STOP>`）· [skill-author](.agents/skills/skill-author/SKILL.md)（L0–L5 规范写作、提示词除垢、Harness 17 病态与双盲评测）
  - **通用认知与零信任安全**：[grounding-and-discernment](.agents/skills/grounding-and-discernment/SKILL.md)（防幻觉锚定、陈旧先验纠偏与前提审辨）· [untrusted-input-and-security](.agents/skills/untrusted-input-and-security/SKILL.md)（非信任输入防注入、工作区/归档防 RCE 与多步越权推演）
  - **开发前（`plan-*`，40%）**：[plan-brainstorm](.agents/skills/plan-brainstorm/SKILL.md)（需求共创与方案拍板）· [plan-recon](.agents/skills/plan-recon/SKILL.md)（全仓侦察、旁路测绘与反重复造轮子）· [plan-spec](.agents/skills/plan-spec/SKILL.md)（7 槽位架构契约与负向题单）· [plan-tasks](.agents/skills/plan-tasks/SKILL.md)（锚点定级与无重叠分波拆解）
  - **开发中（`code-*`，20%）**：[code-tdd](.agents/skills/code-tdd/SKILL.md)（真入口先红后绿与三端黄金范本）· [code-execute](.agents/skills/code-execute/SKILL.md)（单会话波次推进、进度账本与范围四分类）· [code-subagent](.agents/skills/code-subagent/SKILL.md)（单层扁平多轨子代理与 6 步实跑合龙）· [code-debug](.agents/skills/code-debug/SKILL.md)（逆向根因、Flaky 绑核复现与 CI 排障）
  - **开发后（`check-*`，40%）**：[check-review-ask](.agents/skills/check-review-ask/SKILL.md)（独立只读一审/二审、静默 Bug 深扫与盲审举证）· [check-anti-faking](.agents/skills/check-anti-faking/SKILL.md)（脱离 Diff 全分母核销与六阶红灯自证）· [check-review-reply](.agents/skills/check-review-reply/SKILL.md)（源码核实反盲从、3 回合快修与强制回流二审）· [check-verify](.agents/skills/check-verify/SKILL.md)（未完假定核销、4 字段复检账单与无缓存实跑）· [check-branch](.agents/skills/check-branch/SKILL.md)（原子提交、精确 SHA 租约变基、回移植与零转义 PR）
  - **垂直业务与质量配方**：[contract-sync](.agents/skills/contract-sync/SKILL.md)（协议/DTO/限值/SQLite 同步）· [stylepack-ui](.agents/skills/stylepack-ui/SKILL.md)（双端三层视觉引擎与门禁）· [tool-and-bridge](.agents/skills/tool-and-bridge/SKILL.md)（工具十态、权限对齐与 9 域宿主桥）· [docs-sync](.agents/skills/docs-sync/SKILL.md)（源码映射同步与三角色文档审计）· [ui-and-e2e-verification](.agents/skills/ui-and-e2e-verification/SKILL.md)（单步五拍 UI 走查与零代码盲审）· [perf-and-benchmark](.agents/skills/perf-and-benchmark/SKILL.md)（ABBA 基准、三轮 GC 漏检与最小割瘦身）· [agent-behavioral-evals](.agents/skills/agent-behavioral-evals/SKILL.md)（行为评测、10 题黑盒与 7-CUJ 签字）
- **L5 工程手册与机器契约**：[构建与运维](docs/guides/ops-and-build.md) · [协议鉴权与排障](docs/guides/protocol-and-auth.md) · [沙箱与零信任安全](docs/guides/sandbox-and-security.md) · [插件钩子与技能](docs/guides/plugins-hooks-and-skills.md) · [色彩引擎与风格包](docs/guides/design-system-and-stylepacks.md) · [Agent 循环与记忆](docs/guides/agent-harness-and-memory.md) · [测试基准与评测](docs/guides/testing-benchmarks-and-evals.md) · [contracts.json](docs/specs/contracts.json) · [provider_catalog.json](docs/specs/provider_catalog.json) · [sqlite_columns_golden.json](docs/specs/sqlite_columns_golden.json) · [ADR 索引](docs/adr/README.md)

## 3. 三速验证循环与原生重编判定（Windows PowerShell 5.1）

> 串接用 `;` 并校验 `$LASTEXITCODE`（禁 `&&`/`||` 及 POSIX 工具）；Gradle 每个测试任务须单独附 `--rerun`；脏工作树严禁触碰非本任务文件，**施工途中若发现所改文件出现非预期外部突发变更，立即 `STOP IMMEDIATELY` 询问用户**。

| 层级 | 适用场景 | 核心命令 |
|---|---|---|
| **① 秒级内循环** | 纯改文档/规范或单模块快测 | 文档：`python tools/check_docs_and_contracts.py --docs` · Rust：`cd core; cargo test -p <crate> <test>` · Android：`cd android; .\gradlew.bat :<mod>:testDebugUnitTest --tests "<fqcn>" --rerun` · Desktop：`cd desktop; pnpm.cmd typecheck` / `pnpm.cmd gates` / `pnpm.cmd test -- <file>` |
| **② 原生重编** | **仅改动 `core/`** 且需真宿主联调或打包（纯改前端/Kotlin 或只跑 `cargo test` **免重编**） | Android 16KB `.so`：`powershell -ExecutionPolicy Bypass -File core\scripts\build-android-so.ps1 -Profile release`<br>Windows 便携包：`powershell -ExecutionPolicy Bypass -File desktop\scripts\build-portable.ps1` |
| **③ 交付终验门** | 提交、合并或宣称完成前（按波及端无缓存实跑） | 全仓：`python tools/check_docs_and_contracts.py`（改 `tools/` 加跑 `python tools/test_gates.py` 与 `python tools/test_doc_gate.py`）<br>Rust：`cd core; cargo test --workspace; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; cargo clippy --workspace --all-targets -- -D warnings`<br>Android：`cd android; .\gradlew.bat :app:compileDebugKotlin :api:remote:test --rerun lineGate architectureBoundaryGate popoverGate dimensGate styleSocketGate --console=plain`<br>Desktop：`cd desktop; pnpm.cmd check; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; pnpm.cmd build`<br>官网：`cd website; pnpm.cmd test; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; pnpm.cmd build` |
