# core-rs/AGENTS.md — Rust 核心服务规约

本目录是 Mio 的异步 Rust 后端 Workspace，成员清单见 [Cargo.toml](Cargo.toml)，子系统架构见 [docs/core/README.md](../docs/core/README.md)。

## 常用命令

```powershell
cd core-rs
cargo check --workspace
cargo test -p <crate-name>                                # 单包快跑
cargo test --workspace                                    # 全量测试
cargo clippy --workspace --all-targets -- -D warnings     # 静态检查
```

## 模块规则

1. **公共 Crate 零平台分支**：`crates/*` 不写操作系统私有逻辑；密钥链、浏览器、UI 自动化、OS 沙箱与 JNI 桥统一放在 `platforms/<os>/`（包名 `mio-platform-<os>`），启动时经 `PlatformAdapters` 注入。
2. **相关技能路由**：
   - 改 `/api/v1/*` 协议、DTO、能力枚举、限值或 3 个 SQLite 库（`mio.db` / `knowledge.db` / `memory.db`）Schema 前，先读 [mio-contract](../.agents/skills/mio-contract/SKILL.md)（受 [contracts.json](../docs/specs/contracts.json) 与 [sqlite_columns_golden.json](../docs/specs/sqlite_columns_golden.json) 校验）。
   - 新增或修改内置工具、MCP 或插件桥 API 前，先读 [mio-tool](../.agents/skills/mio-tool/SKILL.md)。
3. **三种运行形态**：
   - 桌面 Sidecar：`mio-server-rs --host 127.0.0.1 --port 0 --ready-json`，鉴权令牌只走环境变量 `MIO_SERVER_TOKEN`，禁止传命令行参数。
   - Android 内嵌：经 `crates/mio-ffi` 编译为 16KB 页对齐的 `libmio_ffi.so`，在主进程通过 JNI 桥通信。
   - 独立无头服务：单二进制直接运行，可选 `--web-dir` 同端口托管静态 Web UI。
4. **错误处理与行数限制**：子进程不可丢弃 `stderr`（除非明确标注 `// best-effort:`）；不使用无界通道 `unbounded_channel`；生产代码不写可能对外部 UTF-8 输入越界的裸字节切片或 `panic!()`。生产 `.rs` 文件 ≤ **800** 行（不含 `#[cfg(test)]`，600 行预警），测试 `.rs` ≤ **800** 行。
5. **编译缓存控制**：`[profile.dev]` 与 `[profile.test]` 保持 `debug = 0`、`incremental = false`；不要另建独立 `CARGO_TARGET_DIR` 槽位，`pre-commit` 会调用 `tools/prune_dev_cache.py` 自动将 `target/debug` 控制在 10 GB 以内。
