# ExecPlan: Desktop TS 手写老 DTO 全量切换单源生成文件 (`mioModel.generated.ts`)

> 配套不可篡改分母锁：`docs/exec-plans/active/ts-single-source-dto-manifest.json`（10 项全量交付，涵盖 `desktop/src/api/` 内全部 150+ 个 Rust `mio-model` 线协议类型 + 生成器升级 + Gate 21 防回潮门禁 + `ruthless-reviewer` 独立终审）。

## Purpose / Big Picture

消除桌面端 `desktop/src/api/*.ts` 中全部手工抄写的 Rust `mio-model` 线协议 DTO（81 个同名重复 + 73 个别名重复），统一切换为直接 re-export 或别名引用 Rust AST 单源生成的 `desktop/src/api/generated/mioModel.generated.ts`，并在 `desktop/scripts/check-gates.mjs` 落盘 **Gate 21（防手写重复 DTO 门禁）**，从编译期彻底根除“Rust 改了字段/枚举、前端手抄类型未同步”的漂移类 Bug。

## Progress

- [x] (2026-12-18 01:55) Phase 0: TS Compiler API 机械扫描锁定 `desktop/src/api/` 全部 203 个导出类型分母（81 同名 + 73 别名 + ~49 纯前端/JSON 细化）并经 `architect-planner` 把关修正 4 项架构陷阱。
- [x] (2026-12-18 02:04) Phase 1: 升级 `tools/codegen/generate_ts_contracts.py`（Serialize 精确可选性、结构体级 `#[serde(default)]`、flatten 安全 `*Input` 接口、限定 `HashSet/BTreeSet` 联合体括号、剥离引号防误匹配），重生成 `mioModel.generated.ts` 并补正反例单测。
- [x] (2026-12-18 02:06) Phase 2: 自底向上替换 `flowTypes.ts` → `usageTypes.ts` → `creationTypes.ts` → `runtimeTypes.ts` → `configTypes.ts` + `pluginAdapter.ts` → `types.ts` + `httpTransport.ts` 中全部 150+ 个 Rust 线协议重复定义，净删 ~1,000 行手抄 DTO，清零 16 处下游收窄与历史幻影字段。
- [x] (2026-12-18 02:25) Phase 3: 在 `desktop/scripts/check-gates.mjs` 新增 Gate 21（同名 + `interface`/`type` 字面量结构重叠 Jaccard ≥ 0.6 + 任意 import/本地别名/`interface extends` 解析 + `Omit` 仅限 `JsonValue` 字段锁定），并把 `tools/schema_contract_gate.py` 升级为 Tree-sitter TypeScript AST 解析且将 `ChatSession`/`AutomationTask` 提格为精确匹配。
- [x] (2026-12-18 02:27) Phase 4: 全仓硬门禁与测试验证全绿（15/15 `test_gates.py`、21/21 Desktop 门禁、36/36 文件 207/207 Vitest、`vite build`）+ `ruthless-reviewer` 独立审码 **PASS（0 P0 / 0 P1 / 0 P2）**。

## Surprises & Discoveries

- Observation: 初版 `generate_ts_contracts.py` 把所有 `#[serde(default)]` 非 `Option` 字段标成了 `?`，导致 124 个 Rust 响应实体本应必填的字段在 TS 中变成可选；同时未把 struct 级 `#[serde(default)]` 下传给字段列表。
  Evidence: 机械 AST 对比显示修复 Serialize 可选性后，81 个同名类型中的零差异比例直接从 23 飙升到 47。
- Observation: `#[serde(flatten)]` 结构体带 `[extra: string]: unknown;`，在 TS 中用 `Omit<T, K>` 会因 `keyof` 坍缩而抹除全部具名字段。
  Evidence: `architect-planner` 架构评审 + `PluginManifest` / `PluginToolSpec` 生成代码。
- Observation: 手写老类型中暴露多处真实漂移（如 `ModelInfo.enabled` 幻影字段、`TodoItemInfo` 4 个历史废弃字段且缺 `priority`、`AutomationTask` 漏 10 个字段、`ServerEvent` 漏 `session_snapshot`、`DataBackupResult` 扁平化松散接口）。
  Evidence: TS Compiler API 逐字段 diff 输出。

## Decision Log

- Decision: 为含非 `Option` `#[serde(default)]` 字段的 Rust 结构体直接从 `FieldSpec` 生成 `<Name>Input` 接口，而非使用 `Omit<T, K>` 工具类型。
  Rationale: 兼容 `#[serde(flatten)]` 索引签名且不损失具名字段提示，同时严格区分 Rust 响应态（必填）与前端请求入参态（带默认值可选）。
  Date: 2026-12-18
- Decision: 极少数 Rust 侧存 `serde_json::Value` 的结构化 JSON 列（如 `ChatSession.config`、`ModelInfo.thinking`、`ChatMessage.{usage,stats}`）采用 `Omit<Generated.X, "jsonField"> & { jsonField?: TypedShape | null }`，并由 Gate 21 强制校验被 `Omit` 的每个键在生成文件中确为 `JsonValue`。
  Rationale: 保留前端强类型人体工学，同时让其余全部字段 100% 自动继承 Rust 真源，堵死借 `Omit` 偷偷重抄整张 DTO 的逃生门。
  Date: 2026-12-18

## Context and Orientation

- 单源生成器：`tools/codegen/generate_ts_contracts.py` → 输出 `desktop/src/api/generated/mioModel.generated.ts`
- 目标替换文件：`desktop/src/api/{flowTypes,usageTypes,creationTypes,runtimeTypes,configTypes,pluginAdapter,types}.ts`
- 防回潮门禁：`desktop/scripts/check-gates.mjs`（Gate 21）与 `desktop/tests/domStructureAndA11yAudit.test.tsx`（或专属单测）

## Plan of Work & Concrete Steps

1. 升级 `generate_ts_contracts.py` 并运行 `python tools/codegen/generate_ts_contracts.py`；在 `tools/test_gates.py` 补齐正反例测试（flatten `*Input`、struct 级 `default`、`HashSet<A|B>`）。
2. 逐文件改写 7 个 `desktop/src/api/*.ts` 文件，删除手写重复接口，改为 `export type { ... } from "./generated/mioModel.generated"` / `export type Alias = Generated.TargetDto`。
3. 运行 `cd desktop; npx.cmd tsc --noEmit`，按编译错误逐一收窄/清理下游页面与测试（严禁 `as any` 或放宽生成类型）。
4. 在 `desktop/scripts/check-gates.mjs` 实现 Gate 21 并补齐 Vitest 正反例单测。
5. 全仓验真并交由 `ruthless-reviewer` 独立审码通过后，更新文档计数（20 → 21 项桌面门禁）并本地提交。

## Validation and Acceptance

- `python tools/codegen/generate_ts_contracts.py --check` 退出 0
- `python tools/check_docs_and_contracts.py` + `python tools/test_gates.py` + `python tools/doc_and_harness_gardener.py` + `python tools/entropy_gc_audit.py` 全绿
- `cd desktop; $env:CI="true"; pnpm.cmd check; pnpm.cmd build` + `node desktop/scripts/dom-a11y-gate.mjs` 全绿（21/21 门禁全过）
- `ruthless-reviewer` 独立干净上下文审计输出 `PASS`（0 P0 / 0 P1）

## Idempotence and Recovery

所有生成脚本幂等可重跑；若某文件迁移引发未预期大面积破坏，可单独 `git checkout -- <file>` 回退后分批推进。

## Outcomes & Retrospective

- **全量替换**：`desktop/src/api/` 下 8 个文件（`types.ts`、`configTypes.ts`、`runtimeTypes.ts`、`usageTypes.ts`、`creationTypes.ts`、`flowTypes.ts`、`pluginAdapter.ts`、`httpTransport.ts`）中全部 155 个 Rust `mio-model` 线协议手抄重复定义（含 Gate 21 顺手揪出的内部 `ParsedApiErrorPayload`）已全部切换至单源生成文件 `desktop/src/api/generated/mioModel.generated.ts`，净删超 1,000 行手写重复代码。
- **顺手根治的真实漂移**：`observerProjector.ts` / `MessageStatsLine.tsx` 读取 Rust 永不下发的 `usage.totalTokens`、`ChatStatusStrip.tsx` / `ObserverNodeInspector.tsx` / `observerProjector.ts` 读取废弃 `TodoItem.{completed,content,title,id}`、`ModelInfo.enabled` 幻影字段、`AutomationTask` 漏 10 字段、`ServerEvent` 漏 `session_snapshot`、`PluginsSection.tsx` 读未规范化 `manifest.ui/settings` 等问题全部根治。
- **新专家子代理首秀复盘**：
  - `repo-explorer` 暴露了“纯读代理肉眼对账上百结构耗时 23 分钟”的真实瓶颈，已立即沉淀反空转铁律回 `dev-harness`（机械对账必须走 <5 秒 AST 脚本）；
  - `architect-planner` 60 秒内精准拦截了 `Omit + #[serde(flatten)]` 抹除字段与 struct 级 `#[serde(default)]` 陷阱；
  - `ruthless-reviewer` 首轮审码精准抓出 Gate 21 四处绕过漏洞与 `schema_contract_gate.py` 单引号 `Omit` 假绿漏洞，修复并升级为 Tree-sitter TS AST 后次轮复审 **PASS（0 P0 / 0 P1 / 0 P2）**。
