# AGENTS.md — Mio 全局工程地图与卡口入口

> `AGENTS.md` 为指向 `CLAUDE.md` 的符号链接，严控 ≤ 120 行，只保留命令、硬红线与路由指针；各端局部规约由子目录 `AGENTS.md` 按路径自动加载。

## 1. 验证与生成命令（改完必跑）

| 范围 | 构建、生成与测试 | 机械门禁（退出码说话） |
|---|---|---|
| **总门禁（文档/契约/全量/AST/卫生）** | `python tools/check_docs_and_contracts.py` · `python tools/test_gates.py` | `python tools/ast_gate.py` · `python tools/full_contract_coverage_gate.py` |
| **跨端 TS 类型单源生成** | `python tools/codegen/generate_ts_contracts.py` | `python tools/codegen/generate_ts_contracts.py --check` |
| **Rust 真核** | `cd core-rs; cargo test --workspace` | `cargo clippy --workspace --all-targets -- -D warnings` |
| **Android / JVM** | `./gradlew :app:compileDebugKotlin :server:compileKotlin :core:remote:test` | `./gradlew lineGate architectureBoundaryGate popoverGate` |
| **桌面端 & DOM 审计** | `cd desktop; pnpm test; pnpm build` | `cd desktop; pnpm check` · `node desktop/scripts/dom-a11y-gate.mjs` |
| **熵减 GC 与文档体检** | `python tools/entropy_gc_audit.py` | `python tools/doc_and_harness_gardener.py` |

## 2. 物理硬红线（同时由 `.agents/hooks.json`、AST 与 `pre-commit` 机械锁死）

1. **三端 UI 全能力共集 + 能力双表分离**：Android、桌面端与 Web 均按当前节点 `/api/v1/info` 的 `nodeCapabilities` 动态适配业务显隐；窗口/托盘/桌宠等仅听本机 `shellCapabilities`，严禁混用。
2. **公共核零平台分支**：`core/*` 与 `core-rs/crates/*` 严禁 OS 字符串或私有业务分支；宿主机能力一律下沉至 `platform/<os>/*` 与 `core-rs/platforms/<os>/` 经插槽注入。
3. **单源契约与数据安全**：跨端 DTO 严禁手抄多份——只改 Rust `mio-model` 真源并跑 `generate_ts_contracts.py` + `full_contract_coverage_gate.py`（299 Rust DTO / 296 TS 自动生成 / 277 HTTP 路由 100% 覆盖）；五库（`mio`/`usage`/`knowledge`/`memory`/`runtime.db`）禁止静默清库，改 schema 必写幂等 `Migration` + 单测；所有状态/缓存/流按 `nodeId` 隔离。
4. **复杂任务与全量治理纪律**：跨 3+ 模块或大重构先建 [ExecPlan](docs/exec-plans/PLANS.md)（`docs/exec-plans/active/`）；全仓扫描/治理必先锁分母 `manifest.json`（全标 `false`，逐条实证归零）。
5. **交付与闭环纪律**：纯本地 `main` 开发（严禁 `git push`，`keystore/` 绝不入库）；发现真 Bug 默认自动闭环（必红复现 → 修根因 → 扫全仓同类 → 补正反例测试或 AST/Hook 门禁 → 合并归档进 [pitfalls.md](docs/guides/pitfalls.md)，**严禁反问**）；行数硬门：生产 `.kt`/`.ts`/`.tsx`/`.css` ≤ 600，生产 `.rs` ≤ 800（不含 `#[cfg(test)]`），测试 ≤ 800；解释用大白话+具体例子，空态默认「暂无」，主聊天列表正向 + 一消息一气泡。

## 3. 仓库领地与子目录规约（按路径自动加载）

| 目录 | 职责与子领地规约 |
|---|---|
| `core-rs/` | Rust 正式无头真核 + 平台插头 → [core-rs/AGENTS.md](core-rs/AGENTS.md) |
| `core/` | JVM 先锋无头核（同 `/api/v1/*` 与 5 库互通）→ [core/AGENTS.md](core/AGENTS.md) |
| `feature/`、`app/`、`client/` | Android Compose 外壳（`feature/*` 禁互依赖、禁依赖 `:app`）→ [feature/AGENTS.md](feature/AGENTS.md) |
| `platform/android/` | Android 宿主机插头（Rust FFI `.so` / PRoot / 浏览器桥 / 无障碍）→ [platform/android/AGENTS.md](platform/android/AGENTS.md) |
| `desktop/` | Win / macOS / Linux 桌面与 Web 外壳（Tauri 2 + React 19）→ [desktop/AGENTS.md](desktop/AGENTS.md) |
| `.agents/`、`tools/` | Antigravity 物理 Hooks、项目 SOP 技能、AST 规则、单源生成与总门禁 |
| `docs/` | 唯一现态真相源、健康评分卡、ExecPlans 与防坑手册 |

## 4. 按需深读（渐进披露）

- 架构总图与现态入口：[ARCHITECTURE.md](ARCHITECTURE.md) · [docs/README.md](docs/README.md) · [docs/QUALITY_SCORE.md](docs/QUALITY_SCORE.md)
- 协议与机器契约：[api-and-protocol.md](docs/specs/api-and-protocol.md) · [contracts.json](docs/specs/contracts.json) · [full_surface_registry.json](docs/specs/full_surface_registry.json)
- 执行计划与技术债：[PLANS.md](docs/exec-plans/PLANS.md) · [tech-debt-tracker.md](docs/exec-plans/tech-debt-tracker.md)
- 工程手册：[标准开发手册](docs/guides/engineering-standards.md) · [踩坑防呆手册](docs/guides/pitfalls.md) · [架构规则](docs/guides/architecture-rules.md) · [UI 规范](docs/guides/ui-rules.md) · [构建与运维](docs/guides/ops-and-build.md) · [文档治理](docs/guides/docs-governance.md)
