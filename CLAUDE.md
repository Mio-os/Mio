# AGENTS.md

Mio is a local-first AI agent app: one headless Rust backend (`core-rs/`) serving Android Compose (`app/`, `client/`, `feature/`, `core/`, `platform/`) and Desktop/Web (`desktop/`, Tauri 2 + React 19) over `/api/v1/*` HTTP/SSE, plus the release portal (`website/`).

## Commands

- Docs, contracts & hygiene gates: `python tools/check_docs_and_contracts.py`
- Gate self-tests: `python tools/test_gates.py` · `python tools/test_doc_gate.py`
- Rust backend: `cd core-rs; cargo test --workspace` · `cd core-rs; cargo clippy --workspace --all-targets -- -D warnings`
- Android: `./gradlew :app:compileDebugKotlin :core:remote:test lineGate architectureBoundaryGate popoverGate dimensGate styleSocketGate`
- Desktop / Web: `cd desktop; pnpm check` · `cd desktop; pnpm build`
- Website: `cd website; pnpm.cmd test; pnpm.cmd build`

## References

- Build, packaging, signing, `adb` install, contract codegen & `MIO_*` env vars: [docs/guides/ops-and-build.md](docs/guides/ops-and-build.md)
- System architecture & module boundaries: [ARCHITECTURE.md](ARCHITECTURE.md)
- Machine-verified contracts: [docs/specs/contracts.json](docs/specs/contracts.json) · [docs/specs/provider_catalog.json](docs/specs/provider_catalog.json) · [docs/specs/sqlite_columns_golden.json](docs/specs/sqlite_columns_golden.json)
- Architecture decision records: [docs/adr/README.md](docs/adr/README.md)
