# 标准开发与质量工程手册（Engineering Standards Playbook）

> **状态**：CANONICAL · **最后核对**：2026-12-19 · **覆盖范围**：全仓（Rust / JVM / Android / Desktop / Harness）

本手册是 Mio 跨会话、跨端开发与防细节回归的**永久执行标准**，吸收 OpenAI *Harness Engineering* 与 Anthropic *Claude Code* 官方工程体系，落地为 **「两半切分 × 五层物理防呆」**——将“避免低级错误与偷懒缩水”从**靠提示词祈祷**升级为**Antigravity Hooks + 真 AST + 单源生成 + 100% 覆盖守门 + 零 Mock 实测**五道物理防线。

---

## 1. 第一性工程铁律（Poka-Yoke 物理防呆）

1. **凡靠“下次注意”防的错，必然复发**：任何跨端漂移、静默吞错、漏传参数、空值崩溃，都必须落成**类型/代码生成、AST 规则、Antigravity Hook 或真边界测试**，绝不只停留在口头约定。
2. **真相只存一处 + 严禁手抄多份 DTO（SSOT & Codegen）**：
   - Rust `core-rs/crates/mio-model` 与 `mio-server/src/routes` 为跨端 Wire DTO 与 HTTP 路由唯一真源；
   - Desktop TS 生成物（`desktop/src/api/generated/mioModel.generated.ts`）必须由 `python tools/codegen/generate_ts_contracts.py` 自动吐出（`.agents/hooks.json` 物理禁止手工编辑）；
   - `python tools/full_contract_coverage_gate.py` 机械锁死全仓 **100%** 公开 Rust 结构体/枚举与 HTTP 路由登记覆盖（未登记即红灯），配合 [contracts.json](../specs/contracts.json) 与 [sqlite_columns_golden.json](../specs/sqlite_columns_golden.json) 锁死三端核心字段与 SQLite 表列。
3. **入口解析，核心强类型（Parse, Don't Validate）**：外部 JSON、数据库行、工具入参、HTTP 响应必须在**最外层边界**一次性解析为严格类型并归一化，核心逻辑禁止散落裸 `Value` / `any` / 平行字符串 `if` 分发。
4. **绝不静默吞错与假补丁**：严禁空 `catch {}`、缺 `.onFailure` 的 `runCatching`、`.stderr(Stdio::null())` 与 `.is_ok()` 丢错因；删除死代码直接删干净，不留 `_unused` 兼容补丁。
5. **全量任务分母守恒 + 多代理按波次接力**：任何跨模块改造或全仓治理，主代理只做编排不包办，严格走 `repo-explorer` 摸底 → `architect-planner` 规划批判 → `prior-art-auditor` 联网盖章 → 同步落盘 `ExecPlan` + `manifest.json`（默认全 `false`）→ 按 Wave 分波派 `isolated-builder`（大型/并行波次与后台巡检走隔离 `worktree`，日常小改走本地 `main`）→ **每波即刻零上下文 `ruthless-reviewer` 毒舌复审** → `live-evaluator` 实机/真边界验收。

---

## 2. 跨端改动标准作业流（SOP）

### 2.1 改协议 / DTO / 路由 / 能力 / 限值 / SQLite Schema（单源 4 步闭环）
1. **只改唯一真源并重跑生成**：修改 Rust `mio-model` / `mio-server` 与必要的 [contracts.json](../specs/contracts.json) / [sqlite_columns_golden.json](../specs/sqlite_columns_golden.json)，随后运行 `python tools/codegen/generate_ts_contracts.py` 自动更新 `desktop/src/api/generated/mioModel.generated.ts`，并在 [full_surface_registry.json](../specs/full_surface_registry.json) 登记新增 DTO/路由；
2. **对齐 Kotlin 消费端与幂等迁移**：同步 Kotlin `core/model` / `core/server-api` / `core/remote`（SQLite 变更必写幂等 `Migration` + 迁移单测，**严禁静默清库**），通过 `python tools/full_contract_coverage_gate.py`；
3. **先跑零 Mock 跨端真载荷测试**：运行 [RustServerWireContractTest.kt](../../core/remote/src/test/java/com/mine/mio/core/remote/RustServerWireContractTest.kt) 与 [sidecarWireContract.test.ts](../../desktop/tests/sidecarWireContract.test.ts)（覆盖正常态、空库冷启、解绑 `null`、错误信封）；
4. **若改动 Rust 生产代码**：发包或交付前必重编最新 `mio-server-rs` 与 16KB 对齐 Release [libmio_ffi.so](../../platform/android/rustcore/src/main/jniLibs/arm64-v8a/libmio_ffi.so)。

### 2.2 新增或修改 Agent 工具（Rust / JVM 通用）
1. **入参强类型化与四件套防呆**：入参结构体必加 `#[serde(deny_unknown_fields)]`、可选字段宽容显式 `null`，正整数可选参数走 `opt_positive_usize()`（`<= 0` 视同 `None`，禁 `.clamp(1, N)`），通过脏入参四件套契约测试；
2. **统一入场膜、暴露分层与活性超时**：工具准入与 Batch-1 延迟揭露统一经 `ToolAccessPolicy` + `ToolExposureTier`（`Entry`/`Core`/`Deferred`）+ `ToolDescriptor` 声明，严禁在调用点散落手写工具名 `if`；
3. **子进程诊断与资源 RAII 守卫**：禁 `.stderr(Stdio::null())`（AST 门禁锁死），成对并发槽位/租约一律使用 RAII `Drop` 守卫自动回滚。

### 2.3 新增或修改 Android ViewModel / 桌面端 Store
1. **防死等 `combine` 与未捕获异常**：Android `ViewModel` 辅助流必须带 `.catch`/`.onStart` 兜底；所有 `viewModelScope.launch` 读写必须 `try/catch`（重抛 `CancellationException` + `MineLog.w` + Snackbar）；
2. **前端 DOM 与无障碍红线**：折叠隐藏容器必配 `invisible` + `aria-hidden` + `inert`；禁止不可达裸 `<div onClick>`；纯图标按钮必配 `aria-label`/`title`，通过 `node desktop/scripts/dom-a11y-gate.mjs`；
3. **按 `nodeId` 严格隔离**：除 L0 内容哈希缓存外，所有状态、SWR、SSE 均按 `nodeId` 隔离并在切节点时清零。

---

## 3. 五层物理防线与验证金字塔

| 层级 | 职责与确定性卡口 | 权威落点 |
|---|---|---|
| **L0 实时钩子（毫秒级）** | Antigravity `SessionStart` / `PreToolUse`（硬拦 `git push`、手改生成物与篡改门禁）/ `PostToolUse`（单文件秒级 `ast-grep` 自愈指路）/ `Stop`（活跃清单未归零拦停） | [.agents/hooks.json](../../.agents/hooks.json) · [tools/agent-hooks/](../../tools/agent-hooks) |
| **L1 静态 AST、覆盖与文档门禁（秒级）** | `docGate` + `contractGate` + `fullSurfaceGate`（315 Rust DTO / 312 TS 自动生成 / 279 HTTP 路由 100% 覆盖）+ `astGate`（`ast-grep` 三语言规则 + 嵌套深度）+ `hygieneGate` + `docGardener`（6 份 `AGENTS.md` + 全局插件接线 + 文档/Skill 实时计数对齐）+ Desktop 21 项门禁（含单源 DTO 反重复）+ DOM/a11y 门禁 | [tools/check_docs_and_contracts.py](../../tools/check_docs_and_contracts.py) · [tools/doc_and_harness_gardener.py](../../tools/doc_and_harness_gardener.py) · [tools/ast_gate.py](../../tools/ast_gate.py) · [tools/full_contract_coverage_gate.py](../../tools/full_contract_coverage_gate.py) · [desktop/scripts/check-gates.mjs](../../desktop/scripts/check-gates.mjs) · [desktop/scripts/dom-a11y-gate.mjs](../../desktop/scripts/dom-a11y-gate.mjs) |
| **L2 单测 + 属性模糊 + 门禁正反例自测** | 常规单测 + 500+ 组脏输入 PBT + 每条新 AST/Hook/契约门禁必配 1 正 1 反自测 | [tools/test_gates.py](../../tools/test_gates.py) · `core-rs/crates/*` · `core/*/src/test/` · `desktop/tests/` |
| **L3 黄金快照与熵减体检** | 26 表 239 列 SQLite `PRAGMA table_info` 锁死 + 定期熵减扫描与文档/Harness 体检 | [sqlite_columns_golden.json](../specs/sqlite_columns_golden.json) · [tools/entropy_gc_audit.py](../../tools/entropy_gc_audit.py) · [tools/doc_and_harness_gardener.py](../../tools/doc_and_harness_gardener.py) |
| **L4 零 Mock 真实边界与双端真机互测** | 最新编译 `mio-server-rs` 跨端 Wire 互测、双核 SQLite 乒乓、PC/Android 真机黑盒+白盒巡检 | [RustServerWireContractTest.kt](../../core/remote/src/test/java/com/mine/mio/core/remote/RustServerWireContractTest.kt) · [sidecarWireContract.test.ts](../../desktop/tests/sidecarWireContract.test.ts) |

---

## 4. Bug 闭环飞轮（Definition of Done，默认自动执行、禁止反问）

修复任何真实 Bug，**同时满足以下 5 条才算修完**：
1. **必红复现测试**：修复前必红、修复后必绿；
2. **修根因并删死代码**：修公共原语，不打单点补丁，不留兼容残骸；
3. **扫全仓同类一次清零**：`rg` / `ast-grep` 全仓清剿同类写法；
4. **沉淀为永久门禁并配正反例自测**：加进 `tools/ast-rules/rules/*.yml` / `.agents/hooks.json` / `full_surface_registry.json` 并在 [tools/test_gates.py](../../tools/test_gates.py) 补正反例自测；
5. **自动归档进防坑手册**：合并登记进 [docs/guides/pitfalls.md](pitfalls.md) 对应错因家族。

---

## 5. 本地物理提交卡口（Git `pre-commit`）与防旧包纪律

- **托管路径**：[tools/git-hooks/pre-commit](../../tools/git-hooks/pre-commit)（通过 `python tools/install_git_hooks.py` 启用）。
- **每次提交自动秒级拦截**：运行 `python tools/check_docs_and_contracts.py`（全套 `docGate` + `contractGate` + `fullSurfaceGate` + `astGate` + `hygieneGate`）、`python tools/doc_and_harness_gardener.py`（含文档/Skill/全局插件实时数字与角色对齐）、行数硬门与 85% 预警、敏感/缓存路径封禁；改 `tools/` 自动跑 `tools/test_gates.py`，改 `desktop/src/` 自动跑 `check-gates.mjs` 与 `dom-a11y-gate.mjs`。
- **发包防旧包红线**：构建便携包（[build-portable.ps1](../../desktop/scripts/build-portable.ps1)）与 Android 16KB `.so`（[build-android-so.ps1](../../core-rs/scripts/build-android-so.ps1)）自动校验 Git Commit 戳，拒绝打入过期旧二进制。
