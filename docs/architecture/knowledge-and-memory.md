# 知识库（RAG）与两层长期记忆系统

> **状态**：CANONICAL · **最后核对**：2026-12-16 · **覆盖范围**：Rust / JVM

本篇定义 Mio 的**知识库混合检索（RAG）管线、全局/工作区两层长期记忆（`memory.db`）与自动记忆提取机制**，并核对双核现态参数与差异。

---

## 1. 知识库混合检索管线（`knowledge.db`）

```mermaid
flowchart LR
    Doc["文档导入 (UTF-8 / DOCX / HTML)"] --> Chunk["分块 (Rust 600/80 4 档切界 / JVM 800/160 段落打包)"]
    Chunk --> Store["knowledge.db: document + source + chunk (FK 级联)"]
    Store --> Lex["词法检索: Rust FTS5 (CJK 1+2-gram bm25) / JVM FTS4 + LIKE"]
    Store --> Vec["向量检索: Rust 借用 BLOB 零分配流式 Top-K / JVM Android USearch ANN (>=10K)"]
    Lex --> RRF["加权 RRF 融合 (K=60, W_vec=0.65, W_lex=0.35)"]
    Vec --> RRF
    RRF --> Rerank["可选 Rerank 模型重排 -> Top-K 返回"]
```

### RAG 双核核心参数与差异
| 维度 | Rust 核现态（[mio-knowledge](../../core-rs/crates/mio-knowledge/src/knowledge_db.rs) · [knowledge_ops.rs](../../core-rs/crates/mio-kernel/src/knowledge_ops.rs)） | JVM 核现态（[KnowledgeIndexRepositoryImpl.kt](../../core/knowledge/src/jvmCommonMain/kotlin/com/mine/mio/core/knowledge/KnowledgeIndexRepositoryImpl.kt)） |
|---|---|---|
| **原文与解析** | 拒收二进制/PDF，解析 DOCX/HTML/UTF-8；存**提取后 UTF-8**（`512 KiB`/片） | 解析 DOCX/UTF-8（二进制会降级 UTF-8 乱码）；存**原始字节**（`64 KiB`/片）；跨核读 DOCX 存在解码不兼容 |
| **分块与嵌入批** | 滑窗 `600` 字符 / `80` 重叠（`\n\n`→`\n`→句末标点→空白 4 档寻界）；嵌入每批 `32`（`60s`）；嵌入失败静默降级为纯 FTS5 并标 `READY` | 段落贪心打包 `800` UTF-16 字符（仅超长段滑窗重叠 `160`）；嵌入每批 `64`；失败标 `FAILED` |
| **词法与向量检索引擎** | 独立 `knowledge_chunk_fts5`（避免与 Room FTS4 冲突，CJK 1+2-gram）；借用 `f32` BLOB 切片零分配流式 Top-K（`f64` 累加，符合 [pitfalls.md](../guides/pitfalls.md) §8） | Room FTS4（ASCII）+ `LIKE`（CJK）；Android `>=10,000` 向量启用 USearch `f16` HNSW ANN，以下分页 `256` 扫描 + `16` 槽 `600s` 查询缓存（[AnnIndexStore.kt](../../core/knowledge/src/jvmCommonMain/kotlin/com/mine/mio/core/knowledge/search/ann/AnnIndexStore.kt)） |
| **混合融合与重排** | 加权 RRF `K=60`（`0.65 / 0.35`）；重排候选 `max(3k, 12)`（`45s`）；未绑知识库时 `search_knowledge` 会回退首个库，且回合装配无条件触发检索 | 同权重 RRF `K=60`；重排候选 `4k`；严格校验会话绑定且仅在预设含 `{{knowledge_retrieval}}` 时检索 |

---

## 2. 两层长期记忆系统（`memory.db`）

- **双层四象限隔离**：`scope_type` 为 **`GLOBAL`**（`scope_id = ""`）与 **`WORKSPACE`**（`scope_id = workspaceId`）；`category` 为 **`PROFILE`**（用户/环境画像）与 **`COMPREHENSIVE`**（综合知识与约束）。主键 `(scope_type, scope_id, category, name)`，Schema 与 Room v1 黄金契约 100% 字节互通（哈希 `aedad88187980872d9b3e9e7e093e89e`）。
- **乐观锁与预算红线**：
  - 版本号统一为 **`version = sha256(content)[..12]`**；`if_version = "new"` 强校验仅新建，冲突返回 `Conflict { current }` 供同轮合并重试。
  - 单文件硬顶 **`48 KiB`**（`49,152` 字节）；常驻（Pinned）记忆跨 4 个槽位共享 **`48 KiB`** 总预算（顺序：`workspace/comprehensive` → `workspace/profile` → `global/comprehensive` → `global/profile`），超预算截断并附 `memory_read` 索引提示。
- **双核核心实现差异**：
  - **JVM**（[MemoryBatch.kt](../../core/memory/src/jvmCommonMain/kotlin/com/mine/mio/core/memory/store/MemoryBatch.kt) · [MemoryChangeSet.kt](../../core/memory/src/jvmCommonMain/kotlin/com/mine/mio/core/memory/store/MemoryChangeSet.kt)）：所有写操作经 `MemoryBatch` 草稿叠层与行级 `fact_key` / `lineage` 溯源，校验 `source_at` 新旧与 `forgotten=1` 跨血缘禁复辟；默认 `scope=workspace`、`forget=false`；含隐藏工具 `memory_scene`（小说/剧情场景记忆）。*注：[MemoryPoolBuilder.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/prompt/memory/MemoryPoolBuilder.kt) 截断误按字符数而非 UTF-8 字节。*
  - **Rust**（[memory_db.rs](../../core-rs/crates/mio-knowledge/src/memory_db.rs) · [mio-knowledge/src/tools.rs](../../core-rs/crates/mio-knowledge/src/tools.rs)）：直接单次落表，写入空 `fact_key`/`lineage`；默认 `scope=global`、`forget=true`；按 UTF-8 字节精准截断（[memory_format.rs](../../core-rs/crates/mio-knowledge/src/memory_format.rs)）；工具层严格锁定当前会话 `ctx.workspace_id`，拒绝通过 `scope_id` 跨工作区越权。

---

## 3. 自动记忆提取（`MemoryExtractor` / `MemoryExtractionTurnHook`）

| 维度 | Rust 核（[memory_extractor.rs](../../core-rs/crates/mio-kernel/src/memory_extractor.rs)） | JVM 核（[MemoryExtractionTurnHook.kt](../../core/agent/src/main/java/com/mine/mio/core/agent/orchestrate/MemoryExtractionTurnHook.kt)） |
|---|---|---|
| **触发与并发隔离** | 非熔断回合后异步 `tokio::spawn`（无主会话/用户输入过滤、无同会话串行锁） | `BACKGROUND` 钩子：仅限 `MAIN` 会话的 `RunSource.USER` 回合，同会话串行合并，已调记忆工具或不足 4 字跳过 |
| **执行形态与上下文** | 取末尾 `6` 条消息 + `forgotten=1` 禁复辟摘要，单次无工具 `collect_text`（`max_tokens=1024`, `temp=0.1`）输出 JSON ops 后直接写单域（`if_version=None`）；自动排除工具型 `builtin_memory` 预设防指令冲突，且非 JSON 解析失败时不推进 `memory_progress` 游标 | 基于 `memory_progress(EXTRACT_CURSOR)` 增量取未提取轮次并剔除 `forgotten` 来源；拉起隔离 `TaskAgentRunner`（`maxSteps=6`，仅挂载记忆工具，不污染主时间线），仅 `Success` 才原子提交并推进游标 |
| **游标表跨核兼容** | 写 `(GLOBAL\|WORKSPACE, scopeId, msgId)` | 写 `(EXTRACT_CURSOR, sessionId, replyId)` 并清理非 `EXTRACT_CURSOR` 行（跨核切换互不兼容） |
