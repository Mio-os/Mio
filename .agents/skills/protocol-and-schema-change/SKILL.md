---
name: protocol-and-schema-change
description: Mio project SOP for modifying cross-layer DTOs, HTTP/SSE routes, capabilities, limits, or SQLite schemas using single-source Rust codegen and 100% coverage gates.
---

# Mio 协议、DTO 与 SQLite Schema 变更标准作业流

任何修改涉及 `core-rs/crates/mio-model/`、`core-rs/crates/mio-server/src/routes/`、`core-rs/crates/mio-db/src/schema.rs` 或三端共享能力/枚举时，严格按以下 4 步闭环执行：

## 1. 修改唯一真源并重新生成 TS 绑定
1. 编辑 Rust 真源（`mio-model` 结构体/枚举或 `mio-server/src/routes` 路由），必要时同步更新 `docs/specs/contracts.json`、`docs/specs/api-and-protocol.md` 与 `docs/specs/sqlite_columns_golden.json`。
2. 运行单源生成器自动更新 `desktop/src/api/generated/mioModel.generated.ts`（**严禁手改 `generated/` 内文件**）：
   ```powershell
   python tools/codegen/generate_ts_contracts.py
   ```
3. 若新增/删除/重命名了 `mio-model` 公开结构或 `mio-server` 路由，同步更新 `docs/specs/full_surface_registry.json`（分类为 `wire` / `internal` 及 Kotlin/TS 映射），确保 100% 覆盖无未登记项。

## 2. 对齐 Kotlin 消费端与 SQLite 迁移
1. 同步更新 `core/model` / `core/server-api` / `core/remote` 对应数据类与路由调用。
2. SQLite Schema 变更必须编写幂等 `Migration`（Rust + Room）与迁移单测，**严禁静默清库**。

## 3. 跑全量机械门禁与零 Mock 真载荷互测
```powershell
python tools/check_docs_and_contracts.py
python tools/test_gates.py
cd core-rs; cargo test -p mio-model -p mio-db -p mio-server; cargo clippy --workspace --all-targets -- -D warnings
cd ../desktop; pnpm check; pnpm build
cd ..; ./gradlew :core:model:test :core:remote:test :app:compileDebugKotlin :server:compileKotlin
```

## 4. 刷新原生二进制
若改动了 Rust 生产代码，按 `release-binaries-and-android-so` 技能重编最新 `mio-server-rs.exe` 与 16KB 对齐 Release `libmio_ffi.so`。
