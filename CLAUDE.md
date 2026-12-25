# AGENTS.md

Mio is a local-first AI agent app: one headless Rust backend (`core-rs/`) serving Android Compose (`app/`, `client/`, `feature/`, `core/`, `platform/`) and Desktop/Web (`desktop/`, Tauri 2 + React 19) over `/api/v1/*` HTTP/SSE, plus the release portal (`website/`).

## Commands

- Docs, contracts & hygiene gates: `python tools/check_docs_and_contracts.py`
- Gate self-tests: `python tools/test_gates.py` · `python tools/test_doc_gate.py`
- Rust backend: `cd core-rs; cargo test --workspace` · `cd core-rs; cargo clippy --workspace --all-targets -- -D warnings`
- Android: `./gradlew :app:compileDebugKotlin :core:remote:test lineGate architectureBoundaryGate popoverGate dimensGate styleSocketGate`
- Desktop / Web: `cd desktop; pnpm check` · `cd desktop; pnpm build`
- Website: `cd website; pnpm.cmd test; pnpm.cmd build`

## Hard Boundaries

- Keep changes strictly within the requested scope; preserve existing UI layout, spacing, and control sizes unless visual changes are explicitly requested.
- Main chat timelines stay forward-ordered (`reverseLayout = false`) on the existing scroll and follow state machines.
- Business feature visibility reads `nodeCapabilities`; host shell features read `shellCapabilities`.
- Shared core modules (`core-rs/crates/*`, `core/*`) contain no OS-specific branches; inject OS implementations through `PlatformAdapters`.
- SQLite schema changes (`mio.db`, `knowledge.db`, `memory.db`) require idempotent lossless migrations and updates to `docs/specs/contracts.json` and `docs/specs/sqlite_columns_golden.json`; isolate client state and caches by `nodeId` except pure content-hash caches.
- Default empty-state UI copy is `暂无`.
- Never run `git push` unless explicitly instructed.

## References

- Build, packaging, signing, `adb` install, contract codegen & `MIO_*` env vars: [docs/guides/ops-and-build.md](docs/guides/ops-and-build.md)
- System architecture & module boundaries: [ARCHITECTURE.md](ARCHITECTURE.md)
- Machine-verified contracts: [docs/specs/contracts.json](docs/specs/contracts.json) · [docs/specs/provider_catalog.json](docs/specs/provider_catalog.json) · [docs/specs/sqlite_columns_golden.json](docs/specs/sqlite_columns_golden.json)
- Architecture decision records: [docs/adr/README.md](docs/adr/README.md)
