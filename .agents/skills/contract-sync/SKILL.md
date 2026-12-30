---
name: contract-sync
description: 新增或修改 /api/v1/* HTTP/SSE 协议字段、7 大核心 DTO、nodeCapabilities 能力词典、InvalidateScopes、ApiErrorCodes、ToolCallStatus 等线协议枚举、agentLimits 运行限值常量、provider_catalog.json 模型词典或 SQLite 表结构（mio.db / knowledge.db / memory.db）时使用。
---

# Mio 跨端契约、协议与 SQLite Schema 同步

**核心原则：契约 JSON 是三端唯一真源——先改 `docs/specs/*.json`，再三端同步落地，最后跑 `contractGate` 100% 机器核验。**

## 一、三源契约矩阵与同步清单

| 变更对象 | 唯一契约真源 | 必同步源码锚点 |
|---|---|---|
| 能力词典 / SSE 作用域 / 错误码 / 线协议枚举 | [contracts.json](../../../docs/specs/contracts.json) | Rust `core/crates/mio-model/src/protocol.rs` & `chat.rs` · Kotlin `android/api/protocol/.../ServerProtocol.kt` & `ServerEvents.kt` & `ChatMessagePart.kt` · Desktop `desktop/src/api/capabilities.ts` & `generated/mioModel.generated.ts` |
| 7 大核心 DTO（99 字段） | [contracts.json](../../../docs/specs/contracts.json) (`coreDtoFields`) | `core/crates/mio-model` · `android/api/model` · `desktop/src/api/` |
| 运行限值常量（`agentLimits`） | [contracts.json](../../../docs/specs/contracts.json) (`agentLimits`) | `mio-prompt/compression.rs` · `mio-kernel/{compressor,tool_spills,subagent}.rs` · `mio-db/sessions_db.rs` · `mio-knowledge/memory_format.rs` · `mio-llm/retry.rs` · `android/api/model` · `desktop/src/api/capabilities.ts` & 设置页 |
| 提供商与模型词典 | [provider_catalog.json](../../../docs/specs/provider_catalog.json) | 运行 `python tools/codegen/generate_provider_catalog.py` 自动生成 Kotlin/TS（**严禁手改 `*.generated.*`**） |
| SQLite 3 库 26 表 239 列 | [contracts.json](../../../docs/specs/contracts.json) + [sqlite_columns_golden.json](../../../docs/specs/sqlite_columns_golden.json) | `mio-db/src/schema.rs` · `mio-knowledge/src/{knowledge_schema,memory_format}.rs`（**必递增版本号 + 幂等无损 Migration + 升级单测**） |

## 二、编译期 vs 运行期开关与错误码排障同步

1. **开关分层边界**：
   - 调试/非生产能力（如 `MIO_ENABLE_TOOL_HARNESS`）默认 Fail-Closed（返回 `404`），且前端 Release 构建剥离调试面板；
   - 业务显隐严格服从 `/api/v1/info` 的 `nodeCapabilities`，宿主特性服从本机 `shellCapabilities`（绝不在客户端硬编码 OS 判断替代能力表）。
2. **错误码自救卡片同步**：新增或修改任一 `ApiErrorCodes` 时，必须同步在 [docs/guides/protocol-and-auth.md](../../../docs/guides/protocol-and-auth.md) 补齐四段式排障卡片（`原因 / 修复 / 避坑 / 验证`），并遵循 [ux-copy-and-strings.md](../../rules/ux-copy-and-strings.md)。

## 三、标准同步与验收流水线（Windows PowerShell 5.1）

```powershell
# 1. 若修改 provider_catalog.json，先重新生成双端词典
python tools/codegen/generate_provider_catalog.py

# 2. 全量契约 + 文档 + 卫生门禁（零差异通过）
python tools/check_docs_and_contracts.py

# 3. 三端契约单测无缓存实跑
cd core; cargo test -p mio-model -p mio-db -p mio-server
cd android; .\gradlew.bat :api:remote:test --rerun --console=plain
cd desktop; pnpm.cmd check
```

> 契约改动涉及多端联动，固定属 **Deep** 级变更：转绿后必须过独立 **`check-review-ask`** 与 **`check-anti-faking`** 再进 **`check-verify`**。
