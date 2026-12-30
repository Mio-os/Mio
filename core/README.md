# Mio Rust 无头核心运行时（`core/`）

<!-- BEGIN:mio-agent-rules -->
- **必读规则**：动手前先读 [rust-core.md](../.agents/rules/rust-core.md) 与 [global-redlines.md](../.agents/rules/global-redlines.md)。
- **协议与工具变更**：改 `/api/v1/*`、DTO、错误码或 SQLite 表须走 [contract-sync](../.agents/skills/contract-sync/SKILL.md)；改工具/权限/宿主桥须走 [tool-and-bridge](../.agents/skills/tool-and-bridge/SKILL.md)。
- **原生重编边界**：纯跑 `cargo test` 免重编二进制；改动 `core/` 且需 Android 真机联调/打包或 Windows 便携包联调前，须执行对应重编脚本。
<!-- END:mio-agent-rules -->

## 1. 工作区拓扑（真源见 [core/Cargo.toml](Cargo.toml)）

- **`crates/*`（无头核心，严禁 OS 业务特判）**：
  - `mio-model`：跨端共享 DTO、能力词典、`ToolCallStatus` 十态与线协议枚举。
  - `mio-db`：`mio.db` SQLite Schema、幂等 Migration、凭据 `enc:v1:` AES-256-GCM 加密与会话持久化。
  - `mio-knowledge`：`knowledge.db`（FTS5 / 向量知识库）与 `memory.db`（两阶段记忆索引与作用域隔离）。
  - `mio-llm`：OpenAI / Claude / Gemini 流式协议适配、首字节/空闲超时与重试策略。
  - `mio-prompt`：系统提示词装配、上下文窗口估算与动态压缩。
  - `mio-tools`：内置工具注册、唯一路径安全咽喉、OS 沙箱调度、`Tool::effective_access` 与 MCP 客户端。
  - `mio-plugin`：Agent Plugins（QuickJS / Daemon）、工作区生命周期钩子与零信任技能整包指纹校验。
  - `mio-kernel`：Agent 执行循环、流式事件分发、子代理深度/并发控制与工具大输出落盘溢出。
  - `mio-server`：Axum `/api/v1/*` HTTP + SSE 服务、鉴权网关、静态 Web 托管与节点信息暴露。
  - `mio-ffi`：供 Android 主进程嵌入的 C ABI / JNI 入口（产出 `libmio_ffi.so`）。
- **`platforms/{android,desktop,windows}/`**：各宿主机原生能力实现（Android 9 域 JNI 桥、Desktop CDP/沙箱、Windows AppContainer/Win32 UIA），经 `PlatformAdapters` 注入核心。

## 2. 常用验证命令（PowerShell 5.1）

```powershell
# 单包快测
cd core; cargo test -p mio-tools <test_name>

# 全工作区单测 + 零警告 Clippy
cd core; cargo test --workspace; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; cargo clippy --workspace --all-targets -- -D warnings

# 重编 Android 16KB 页对齐 libmio_ffi.so
powershell -ExecutionPolicy Bypass -File core\scripts\build-android-so.ps1 -Profile release
```

## 3. Known Tradeoffs

- **`debug = 0` + `incremental = false`**：`Cargo.toml` 为控制 Windows 磁盘膨胀关闭增量与调试符号，牺牲部分增量编译时间换取可控 `target/` 体积与稳定构建行为。
- **单进程多线程 SQLite + 严格 `spawn_blocking`**：避免外部数据库运维负担，代价是所有同步 JNI 与大目录扫盘/哈希必须显式隔离出 Tokio 工作线程。
- **Fail-Closed 统一路径与权限咽喉**：拒绝在任何工具内写局部 `is_absolute()` 快捷路径，以略高的抽象约束换取零权限逃逸面。

## 4. 关联手册

- [沙箱与零信任安全](../docs/guides/sandbox-and-security.md) · [协议鉴权与排障](../docs/guides/protocol-and-auth.md) · [插件钩子与技能](../docs/guides/plugins-hooks-and-skills.md) · [Agent 循环与记忆](../docs/guides/agent-harness-and-memory.md)
