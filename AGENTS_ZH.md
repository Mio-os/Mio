# AGENTS_ZH.md

> 本文件为 [AGENTS.md](AGENTS.md)（英文常驻版）的 1:1 中文对照稿，仅供查阅。

Mio 是本地优先的 AI Agent 应用：单一无头 Rust 后端（`core-rs/`）经 `/api/v1/*` HTTP/SSE 驱动 Android Compose（`app/`、`client/`、`feature/`、`core/`、`platform/`）与 Desktop/Web（`desktop/`，Tauri 2 + React 19），另含发布官网（`website/`）。

## 常用命令

- 文档、契约与代码卫生门禁：`python tools/check_docs_and_contracts.py`
- 门禁自测：`python tools/test_gates.py` · `python tools/test_doc_gate.py`
- Rust 后端：`cd core-rs; cargo test --workspace` · `cd core-rs; cargo clippy --workspace --all-targets -- -D warnings`
- Android：`./gradlew :app:compileDebugKotlin :core:remote:test lineGate architectureBoundaryGate popoverGate dimensGate styleSocketGate`
- Desktop / Web：`cd desktop; pnpm check` · `cd desktop; pnpm build`
- 官网：`cd website; pnpm.cmd test; pnpm.cmd build`

## 参考文档

- 构建、打包、签名、`adb` 装机、契约代码生成与 `MIO_*` 环境变量：[docs/guides/ops-and-build.md](docs/guides/ops-and-build.md)
- 系统架构与模块边界：[ARCHITECTURE.md](ARCHITECTURE.md)
- 机器强校验契约：[docs/specs/contracts.json](docs/specs/contracts.json) · [docs/specs/provider_catalog.json](docs/specs/provider_catalog.json) · [docs/specs/sqlite_columns_golden.json](docs/specs/sqlite_columns_golden.json)
- 架构决策记录（ADR）：[docs/adr/README.md](docs/adr/README.md)
