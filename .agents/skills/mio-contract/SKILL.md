---
name: mio-contract
description: >-
  Use whenever adding or modifying HTTP/SSE /api/v1/* endpoints, wire DTO fields,
  nodeCapabilities, invalidateScopes, errorCodes, ToolCallStatus, agentLimits,
  provider_catalog.json, or SQLite tables/columns (mio.db, knowledge.db, memory.db).
---

# Mio 跨端协议、机器契约与数据库 Schema 同步技能

凡改动跨端通信协议、枚举、限值、提供商词典或 SQLite 表结构，按以下 5 步一次闭环，避免三端字段漂移。

## 1. 先改机器单源契约

根据改动类型先更新唯一真值文件（参考 [api-and-protocol.md](../../../docs/specs/api-and-protocol.md) 与 [agent-limits.md](../../../docs/specs/agent-limits.md)）：

- **能力表 / SSE 失效域 / 错误码 / 线协议枚举 / Agent 运行限值 / 核心 DTO 字段**：先改 [docs/specs/contracts.json](../../../docs/specs/contracts.json)。
- **SQLite 表或列结构（`mio.db` / `knowledge.db` / `memory.db`）**：同步更新 [contracts.json](../../../docs/specs/contracts.json) 的 `sqliteTables` 与 [sqlite_columns_golden.json](../../../docs/specs/sqlite_columns_golden.json)。
- **提供商预设、方言或模型能力词典**：只改 [provider_catalog.json](../../../docs/specs/provider_catalog.json)（禁止手改 `*.generated.*`），改完运行：
  ```powershell
  python tools/codegen/generate_provider_catalog.py
  ```

## 2. 更新 Rust 核心实现与无损迁移

- 更新 `core-rs/crates/mio-model` 线协议结构体与常量，以及 `core-rs/crates/mio-server/src/routes/` 对应路由（写操作完成后广播对应的 `InvalidateScope`）。
- **若涉及 SQLite Schema 变更**：
  - 必须在 `core-rs/crates/mio-db` 或 `mio-knowledge` 中递增 schema 版本并编写**幂等无损 `Migration`**，绝不允许静默删表或清库重建。
  - 补齐旧库升级到新版本的迁移单测与黄金列快照测试（`cargo test -p mio-db`）。

## 3. 同步 Android 与 Desktop 客户端

- **Android (`core/*`)**：同步更新 `core/model`、`core/server-api`（`ServerCapabilities` / `InvalidateScopes` / `ApiErrorCodes`）与 `core/remote` 解码逻辑。注意对历史/解绑配置容忍显式 `null`。
- **Desktop (`desktop/src/api/`)**：同步更新 `capabilities.ts`、生成类型与 `httpMioClient.ts` 调用封装。

## 4. 跑通契约门禁与零 Mock 真实互测

不要只靠 Mock 断言跨语言序列化，按序执行：

```powershell
# 1. 静态跨端契约与黄金列比对
python tools/check_docs_and_contracts.py

# 2. Rust 核心测试（确认最新 mio-server-rs 可正常编译与迁移）
cd core-rs; cargo test -p mio-model -p mio-db -p mio-server

# 3. Android -> 真 Rust 服务线协议互测（覆盖正常态、空库态、null 解绑态、错误信封态）
./gradlew :core:remote:test

# 4. Desktop -> 真 Sidecar 互测与 23 项门禁
cd desktop; pnpm check
```

## 5. 文档同步与二进制刷新提醒

- 同提交更新 `docs/api/`、`docs/core/` 或 `docs/specs/` 中涉及该接口/表结构的现态文档。
- 若后续需要打包便携版或真机装 APK，提醒按 [mio-release](../mio-release/SKILL.md) 重新编译最新 `mio-server-rs` 与 `libmio_ffi.so`，防止打入旧二进制。
