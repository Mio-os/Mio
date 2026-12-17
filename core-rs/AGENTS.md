# core-rs/AGENTS.md — Rust 正式无头真核规约

> 本目录是 Mio 全异步 Rust 无头真核 Workspace，成员清单以 [Cargo.toml](Cargo.toml) 为唯一真相源。

## 验证与生成命令

```powershell
cd core-rs
cargo check --workspace
cargo test --workspace
cargo clippy --workspace --all-targets -- -D warnings
cd ..
python tools/ast_gate.py
python tools/codegen/generate_ts_contracts.py --check
python tools/full_contract_coverage_gate.py
```

## 硬红线

1. **公共核零平台分支**：`crates/*` 严禁写 OS 私有业务分支或直调 `std::env::temp_dir()`；宿主机能力一律放 `platforms/<os>/`，启动时经 `PlatformAdapters` 注入。
2. **单源契约与 100% 覆盖**：`crates/mio-model/src/*.rs` 为跨端 Wire DTO 唯一真源；新增/改动公开 `struct`/`enum` 或 `crates/mio-server/src/routes/*.rs` 路由后，必须同步执行 `python tools/codegen/generate_ts_contracts.py` 并更新 `docs/specs/full_surface_registry.json`（未登记即红灯）。
3. **与 JVM 核 100% 互通**：`/api/v1/*` 协议、`enc:v1:` AES-256-GCM 密钥格式与 5 个 SQLite 库表结构及 `PRAGMA` 必须字节级兼容。
4. **入口强类型与反吞错**：工具入参一律 `#[serde(deny_unknown_fields)]` 并通过脏入参四件套（省略 / `null` / `0` 禁 `.clamp(1, N)` / 未知字段）；生产代码禁 `.stderr(Stdio::null())` 与业务层 `contains("gemini")` 等字符串猜协议；成对资源必用 RAII `Drop` 守卫。
5. **复杂度与行数门禁**：生产 `.rs` ≤ **800 行**（600 行提醒，不含 `#[cfg(test)]`），测试 ≤ 800 行；遵守 [clippy.toml](clippy.toml) 认知复杂度上限。
6. **防旧包红线**：修改 Rust 生产代码后，发包或端到端验收前必须重编最新 `mio-server-rs` 与 16KB 对齐 Release `libmio_ffi.so`。
