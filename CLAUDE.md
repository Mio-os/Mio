# AGENTS.md

Mio 是本地优先的 AI Agent 应用：单一无头 Rust 后端（`core/`）经 `/api/v1/*` HTTP/SSE 驱动 Android Compose（`android/`：`app/`、`api/`、`client/`、`feature/`、`platform/`）与 Desktop/Web（`desktop/`，Tauri 2 + React 19），另含发布官网（`website/`）。

## 开发总控（40-20-40 流程与技能路由）

每次对话与开发任务先遵循 [skill-router](.agents/skills/skill-router/SKILL.md)，按三阶段调用 `.agents/skills/` 对应技能（纯只读问答或用户指定的单步机械操作除外）；新增或修改规则、技能、门禁与工程文档先调用 `skill-author`；各端代码禁动区与硬红线见 `.agents/rules/`。

- **开发前（`plan-*`，40%）**：`plan-brainstorm`（需求与方案拍板）→ `plan-recon`（全仓侦察与旁路测绘）→ `plan-spec`（架构契约、安全边界与前置测试题）→ `plan-tasks`（任务拆解）。
- **开发中（`code-*`，20%）**：`code-tdd`（真入口先红后绿）· `code-execute`（单会话实现）· `code-subagent`（子代理分任务与多轨并行）· `code-debug`（遇 Bug 先追根因）。
- **开发后（`check-*`，40%）**：`check-review-ask`（常规评审/二审）· `check-anti-faking`（深度对抗审计与测试真伪核验）· `check-review-reply`（核实意见禁盲从）· `check-verify`（无缓存全量实跑，Android 每个测试任务必单独附 `--rerun`）· `check-branch`（分支收尾）。

## 常用命令

- 文档、契约与代码卫生门禁：`python tools/check_docs_and_contracts.py`
- 门禁自测：`python tools/test_gates.py` · `python tools/test_doc_gate.py`
- Rust 后端：`cd core; cargo test --workspace` · `cd core; cargo clippy --workspace --all-targets -- -D warnings`
- Android：`cd android; .\gradlew.bat :app:compileDebugKotlin :api:remote:test --rerun lineGate architectureBoundaryGate popoverGate dimensGate styleSocketGate`
- Desktop / Web：`cd desktop; pnpm.cmd check` · `cd desktop; pnpm.cmd build`
- 官网：`cd website; pnpm.cmd test; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; pnpm.cmd build`

## 参考文档

- 构建、打包、签名、`adb` 装机、契约代码生成与 `MIO_*` 环境变量：[docs/guides/ops-and-build.md](docs/guides/ops-and-build.md)
- 系统架构与模块边界：[ARCHITECTURE.md](ARCHITECTURE.md)
- 机器强校验契约：[docs/specs/contracts.json](docs/specs/contracts.json) · [docs/specs/provider_catalog.json](docs/specs/provider_catalog.json) · [docs/specs/sqlite_columns_golden.json](docs/specs/sqlite_columns_golden.json)
- 架构决策记录（ADR）：[docs/adr/README.md](docs/adr/README.md)
