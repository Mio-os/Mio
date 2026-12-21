# core-rs/AGENTS.md — Rust 正式无头真核规约

> 本目录是 Mio 全异步 Rust 无头真核 Workspace，成员清单以 [Cargo.toml](Cargo.toml) 为唯一真相源。

## 验证命令

```powershell
cd core-rs
cargo check --workspace
cargo test --workspace
cargo test -p <crate-name>
```

## 硬红线

1. **公共核零平台分支**：`crates/*` 严禁写 OS 私有业务分支；所有宿主机能力（密钥链、浏览器、UI 自动化、沙箱、JNI 桥等）放进 `platforms/<os>/`（统一命名 `mio-platform-<os>`），启动时经 `PlatformAdapters` 注入。
2. **唯一真核与三库契约**：Rust 真核是全平台唯一后端（原 JVM 后端核已物理退役）；`/api/v1/*` HTTP/SSE 协议、`enc:v1:` AES-256-GCM 密钥落盘格式、以及 3 个 SQLite 库（`mio.db` / `knowledge.db` / `memory.db`，共 26 表 / 239 列）的 Schema 与 `PRAGMA` 受 [docs/specs/contracts.json](../docs/specs/contracts.json) 与 [docs/specs/sqlite_columns_golden.json](../docs/specs/sqlite_columns_golden.json) 机械锁死。
3. **三部署形态**：
   - 桌面端（Win/macOS/Linux）：由 Tauri 2 Sidecar 独立进程拉起 `mio-server-rs --host 127.0.0.1 --port 0 --ready-json`（令牌经环境变量 `MIO_SERVER_TOKEN` 传入，禁止暴露在命令行参数中）；
   - 移动端（Android）：经 `crates/mio-ffi`（16KB 对齐 `libmio_ffi.so` + 9 域 JNI 反向插头桥）同进程直嵌；
   - 云端/无头服务：单二进制独立运行并可选同端口托管静态 Web UI（`--web-dist` + `--web-password`）。
4. **行数门禁**：生产 `.rs` 600 行提醒 / **800 行硬门**（不含 `#[cfg(test)]`：跨多域必拆，单职责稳定文件可整留）；测试 `.rs` 800 行硬门。
5. **契约同步**：改动协议路由、工具语义、能力表、SSE 事件或表结构时，同提交更新 `docs/{tools,api,plugins,core,specs}/` 对应权威文档并通过 `docGate` / `contractGate`。
6. **防爆盘红线**：`[profile.dev]` / `[profile.test]` 保持 `debug = 0` + `incremental = false`；严禁另建多份独立 `CARGO_TARGET_DIR` 槽位；`pre-commit` 已内置 `tools/prune_dev_cache.py` 自动将 `target/debug` 压在 10 GB 以内（也可手动跑 `python tools/prune_dev_cache.py --force`）。
