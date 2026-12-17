# ExecPlan: Mio 五层工程化 Harness 体系全量落地（22 / 22 组件）

> 本文件按 `docs/exec-plans/PLANS.md` 维护；全量分母由 `docs/exec-plans/active/harness-22-manifest.json` 机械锁死（22 项，默认全 `false`）。

## Purpose / Big Picture

将 Mio 从“零散文字规范 + 7 个 DTO 正则抽查（<3% 覆盖）”升级为吸收 OpenAI *Harness Engineering* 与 Anthropic *Claude Code* 原版精髓的**两半切分 × 五层物理防呆体系**：通用大脑沉淀为可跨项目复用的 Antigravity 全局插件 `dev-harness`，项目肉身落在仓库根/子目录地图、`.agents/hooks.json` 四道物理铁笼、`ast-grep` 全仓三语言真 AST 扫描、100% 全量 DTO/路由覆盖守门与 Rust→TS 单源生成、前端 DOM/无障碍审计，以及熵减 GC 与文档/Harness 园丁，并在完工后由独立干净上下文裁判逐项审判。

## Progress

- [x] (2026-12-18 00:03) Phase 0: 无冲突合并 Wave 1 (`e1910e642`) 与 Wave 2 (`c5079a54a`) 至 `main`，追加防坑家族并安装 `ast-grep-cli 0.51.4` + `ast-grep-py 0.51.4`。
- [x] (2026-12-18 00:08) Phase 1: 构建全局通用插件 `dev-harness`（1.1、2.1–2.4 全局部分、3.1–3.5、4.1 全局钩子），停用重复旧插件 `engineering-guardrails`。
- [x] (2026-12-18 00:11) Phase 2: 升级仓库第 1–2 层（1.2 根+5 子目录 `AGENTS.md`、1.3 docs 同步、1.4 `QUALITY_SCORE.md`、2.1–2.4 仓库部分）。
- [x] (2026-12-18 00:21) Phase 3: 构建第 4 层确定性铁笼（4.2 `ast-grep` 全仓规则并顺手清零 2 处残留 OS 分支与 2 处 8 层嵌套、4.3 299 DTO / 277 生产路由 100% 覆盖与 Rust→TS 单源生成、4.4 三端复杂度硬门、4.1 仓库 `.agents/hooks.json`、4.5 `pre-commit` 与 13 项正反例自测、4.6 前端 DOM/无障碍扫描并修 2 处键盘无障碍漏项）。
- [x] (2026-12-18 00:22) Phase 4: 构建第 5 层熵减与自进化（5.1 `mio-evolver` 对接、5.2 `entropy_gc_audit.py`、5.3 `doc_and_harness_gardener.py`）。
- [x] (2026-12-18 01:23) Phase 5: 全仓硬门禁验证 + 重编 16KB `libmio_ffi.so` + 三轮独立干净上下文毒舌审判（最终 **22 / 22 PASS · 0 P0 · 0 P1**）。

## Surprises & Discoveries

- Observation: `docGate` 的 `ALLOWED_DOCS_TOP` 仅白名单 7 个顶层条目，且 `CLAUDE.md` 为物理真文件（`AGENTS.md` 为符号链接，硬上限 150 行）。
  Evidence: `tools/check_docs_and_contracts.py:24-75`。
- Observation: Antigravity `hooks.json` 要求严格 camelCase protojson 输出；`PreToolUse` 拦阻必须退出码 `0` + `{"decision": "deny", "reason": "..."}`；原生插件 `hooks.json` 必须位于插件根目录。
  Evidence: `agy-customizations/docs/hooks.md` & `plugins.md`。
- Observation: 独立干净上下文首轮毒舌审判（Default-FAIL）精准抓出 5 处 P1 实缺陷与 4 处 P2 边界漏洞（`clippy.toml` 缺 `[workspace.lints.clippy]` 安慰剂、`dom-a11y-gate` 漏 `DOM-ICON-BUTTON-LABEL`、`typescript.yml` `: any` 模式未命中、`doc_and_harness_gardener` 未检反引号路径、`mio-evolver/hooks/anti_cheat_guard.py` 未覆盖新门禁、旗标倒序 `git clean -df`/`rm -fr` 与 `lib.rs`/`web_auth.rs` 8 条路由漏扫），已全部根治并补齐反例自测。
  Evidence: 独立裁判首轮报告 + 全套 13/13 `test_gates.py` + 18/18 `mio-evolver` 单测 + 20 项 Desktop 门禁 + `cargo clippy` 15/15 Crate 激活验证。

## Decision Log

- Decision: 采用 `ast-grep-cli` + `ast-grep-py`（单一 Rust/Tree-sitter 引擎原生解析 Rust/Kotlin/TS/TSX/HTML）作为统一 AST 底座，避免在 Windows 上引入慢启动的 JVM `detekt`/`ktlint`。
  Rationale: 毫秒级响应满足 `PostToolUse` 同步钩子预算，同时覆盖三端全部语法树。
  Date: 2026-12-18
- Decision: 新建 `~/.gemini/config/plugins/dev-harness/` 吸收并完整保留 `engineering-guardrails` 全部 5 条守则，并将旧 `engineering-guardrails` 标记 `"disabled": true` 防规则重复占位。
  Rationale: 保持 100% 跨项目复用且不浪费全局 Rules 20K Token 预算。
  Date: 2026-12-18

## Context and Orientation

- 全局插件根：`C:/Users/70570/.gemini/config/plugins/dev-harness/` 与 `mio-evolver/`
- 仓库根：`d:/Mine/MineChat/`（Rust `core-rs/`、JVM/Android `core/` + `feature/` + `platform/` + `app/` + `server/`、Desktop `desktop/`、门禁 `tools/`、钩子 `.agents/`）
- 官方原版语料库：`scratch/official-prompts/`（1,024 份 OpenAI + Anthropic 原始文件）

## Validation and Acceptance

1. `python tools/check_docs_and_contracts.py`（含 `docGate` + `contractGate` + `fullSurfaceGate` + `astGate` + `hygieneGate`）全绿。
2. `python tools/test_gates.py` 全部正反例自测绿灯（涵盖每条 AST 规则、100% 契约覆盖、TS 生成校验、全部 4 个 Antigravity Hooks）。
3. `python tools/entropy_gc_audit.py` 与 `python tools/doc_and_harness_gardener.py` 零报错退出。
4. `cd core-rs; cargo test --workspace; cargo clippy --workspace --all-targets -- -D warnings` 全绿。
5. `cd desktop; pnpm check; pnpm build` + `node desktop/scripts/dom-a11y-gate.mjs` 全绿。
6. `./gradlew :core:model:test :core:remote:test :app:compileDebugKotlin :server:compileKotlin lineGate architectureBoundaryGate popoverGate` 全绿。
7. 独立只读子代理（干净上下文）逐项核对 `harness-22-manifest.json` 22/22 全部实证 PASS。

## Idempotence and Recovery

所有生成与扫描脚本均为幂等只读或覆盖写确定性产物；任何一步失败均可单独重跑，不会污染数据库或远端仓库（严禁 `git push`）。

## Outcomes & Retrospective

- **全量交付**：五层 × 两半切分工程化 Harness **22 / 22 项全部落地**（通用插件 `~/.gemini/config/plugins/dev-harness/` + 升级后的 `mio-evolver/` + 仓库根/5 子目录 `AGENTS.md` + `.agents/hooks.json` 四道物理钩子 + `ast-grep` 全仓三语言 AST 规则 + 299 Rust DTO / 296 TS 单源生成 / 277 生产 HTTP 路由 100% 覆盖守门 + Rust 15/15 Crate `cognitive_complexity` + Desktop 20 项门禁与 DOM/a11y 门禁 + 熵减 GC 与文档园丁）。
- **真 Bug 顺带清零**：AST 与 DOM 门禁落地首扫即抓出并根治 2 处 JVM `core/workenv` 残留 OS 分支、2 处 8 层深嵌套金字塔（`jsonl_log.rs`、`httpTransport.ts`）、1 处高圈复杂度函数（`observerProjector.ts`）以及 2 处桌面端键盘无障碍漏项（`ProcessFoldRow.tsx`、`SkillFilesPanel.tsx`）。
- **独立裁判三轮闭环**：
  - 第 1 轮（FAIL）：抓出 5 项 P1（`clippy.toml` 缺 `[workspace.lints.clippy]` 安慰剂、`DOM-ICON-BUTTON-LABEL` 缺失、`typescript.yml` `: any` 规则漏判、反引号路径未校、`mio-evolver` 反作弊未扩覆盖）与 4 项 P2，全部根治。
  - 第 2 轮（FAIL）：抓出 2 项 P1（`discover_rust_routes()` 未滤 `#[cfg(test)]` 致测试路由 `/chat/completions` 混入正式路由表、`pre_tool_guard.py` 相对目录路径绕过）与 3 项 P2，全部根治并补齐反例自测。
  - 第 3 轮（**PASS**）：**22 / 22 全绿（0 P0 · 0 P1）**，顺手补齐剩余 2 项 P2（`#[cfg(all(test, ...))]` 复合属性正则对齐、`anti_cheat_guard.py` 契约 JSON 的 Shell 重定向拦截）与 2 项 P3（`type Foo = any` 覆盖、清理死常量）。
- **核心复盘**：任何“看似写好了”的规则/配置（如 `clippy.toml`、AST 模式、钩子路径匹配）在没有**真反例红灯测试 + 干净上下文独立毒舌复审**前，都极易沦为安慰剂。未来每加一条门禁，必须坚持「先红后绿 + 独立审验」铁律。
