# 知识库（RAG）与两层长期记忆系统

> **状态**：CANONICAL · **最后核对**：2026-12-20 · **覆盖范围**：Rust 真核（`mio-knowledge` / `mio-kernel`）与双端 UI

本篇定义 Mio 的**知识库混合检索（RAG）管线、全局/工作区两层长期记忆（`memory.db`）与后台自动记忆提取机制**，以及对应的功能文件簇与数据不变量。

---

## 1. 知识库混合检索管线（`knowledge.db`）

```mermaid
flowchart LR
    Doc["文档导入 (UTF-8 / DOCX / HTML)"] --> Chunk["4 档滑窗分块 (600 字 / 80 重叠)"]
    Chunk --> Store["knowledge.db: document + source + chunk (FK 级联)"]
    Store --> Lex["词法检索: 独立 FTS5 (CJK 1+2-gram bm25)"]
    Store --> Vec["向量检索: 借用 f32 BLOB 切片零分配流式 Top-K"]
    Lex --> RRF["加权 RRF 融合 (K=60, W_vec=0.65, W_lex=0.35)"]
    Vec --> RRF
    RRF --> Rerank["可选 Rerank 模型重排 (max(3k, 12), 45s) -> Top-K 返回"]
```

### 核心参数与不变量
- **文档解析与分片存储**：拒绝未知二进制/PDF 防止乱码污染；DOCX 解包采用有界流式读防炸弹（[docx.rs](../../core-rs/crates/mio-knowledge/src/docx.rs)），提取 UTF-8 原文按 `512 KiB`/片存入 `knowledge_source_chunk`。
- **分块、单文档重试与嵌入批**：滑窗 `600` 字符 / `80` 字符重叠（按 `\n\n` → `\n` → 句末标点 → 空白 4 档自然切界）；单文档重试（`retry_document`）仅调用 `KnowledgeStore::rebuild_document_fts(doc_id)` 增量重建目标文档 FTS5 索引而不锁表重扫整库；Embedding 自动每批 `32` 条（`60s` 超时），远端嵌入服务不可用时透明降级为纯 FTS5 检索并将文档标记为 `READY`。
- **零分配向量检索**：`knowledge_chunk_fts5` 负责 CJK 1+2-gram 词法打分；向量检索直接借用 SQLite `f32` BLOB 切片流式维护 Top-K（`f64` 点积累加），绝不将全表文本与向量物化进内存（防 OOM，见 [pitfalls.md](../guides/pitfalls.md) §8）。
- **混合融合与重排**：加权 RRF `K = 60`（向量 `0.65` / 词法 `0.35`），启用 Rerank 时取 `max(3k, 12)` 候选重排（`45s` 超时 + 越界索引校验）。

---

## 2. 两层长期记忆系统（`memory.db`）

- **双层四象限隔离**：
  - `scope_type`：`GLOBAL`（`scope_id = ""`）与 `WORKSPACE`（`scope_id = workspaceId`）；
  - `category`：`PROFILE`（用户/环境画像）与 `COMPREHENSIVE`（综合知识与长期约束）。
  - 主键 `(scope_type, scope_id, category, name)`，Schema 与黄金契约 100% 对齐（`foreign_keys = ON`）。
- **乐观锁、溯源与防越权**：
  - 版本号统一为 **`version = sha256(content)[..12]`**；`if_version = "new"` 强校验仅新建，冲突返回 `Conflict { current }` 供同轮合并重试；
  - 支持 `fact_key` / `lineage` 溯源与 `forgotten = 1` 跨血缘禁复辟；
  - 全部 `memory_*` 工具强制锁定当前会话 `ctx.workspace_id`，严禁调用方传任意 `scope_id` 跨工作区读写；记忆文件名在双端（Rust `validate.rs` + Desktop `validation.ts`）严格拒收路径穿越（`../`、分隔符、空名）。
- **UTF-8 字节预算红线**：
  - 单记忆文件硬顶 **`48 KiB`**（`49,152` 字节）；
  - 常驻（Pinned）记忆跨 4 个槽位共享 **`48 KiB`** 总预算（顺序：`workspace/comprehensive` → `workspace/profile` → `global/comprehensive` → `global/profile`），按 UTF-8 字节精准截断并附 `memory_read` 索引提示（[memory_format.rs](../../core-rs/crates/mio-knowledge/src/memory_format.rs)）。

---

## 3. 后台自动记忆提取（`MemoryAutoExtractor`）

- **触发边界与串行合并**：仅对主会话（`SessionType::Main`）的用户回合（`user`）异步触发（`tokio::spawn` 不阻塞主聊天完成态）；按会话持锁串行排队合并并发请求，并以 `SessionExtractGuard` RAII 保证 panic/早退零锁泄漏。
- **增量游标与 Mem0 语义**：读取 `memory_progress(EXTRACT_CURSOR)` 增量窗口（首次最多回看 `10` 条，跳过 `< 4` 字的纯寒暄）并剔除 `forgotten = 1` 来源消息；自动排除工具型 `builtin_memory` 预设防指令冲突，以 `if_version` CAS 写回两层记忆库；非 JSON 解析失败绝不推进游标。

---

## 4. 功能文件簇映射表（Feature File-Cluster Map）

| 功能文件簇 | 核心文件落点 | 职责与依赖关系 |
|---|---|---|
| **知识库存储与检索引擎簇** | [knowledge_schema.rs](../../core-rs/crates/mio-knowledge/src/knowledge_schema.rs) · [knowledge_db.rs](../../core-rs/crates/mio-knowledge/src/knowledge_db.rs) · [knowledge_search.rs](../../core-rs/crates/mio-knowledge/src/knowledge_search.rs) · [chunker.rs](../../core-rs/crates/mio-knowledge/src/chunker.rs) · [docx.rs](../../core-rs/crates/mio-knowledge/src/docx.rs) · [validate.rs](../../core-rs/crates/mio-knowledge/src/validate.rs) · [knowledge_ops.rs](../../core-rs/crates/mio-kernel/src/knowledge_ops.rs) | 负责 `knowledge.db` 建表/迁移、DOCX/文本有界解析分块、Embedding 分批写入、FTS5+向量流式 Top-K+RRF+Rerank 检索与后台任务状态机。 |
| **长期记忆与自动提炼簇** | [memory_db.rs](../../core-rs/crates/mio-knowledge/src/memory_db.rs) · [memory_format.rs](../../core-rs/crates/mio-knowledge/src/memory_format.rs) · [mio-knowledge/src/tools.rs](../../core-rs/crates/mio-knowledge/src/tools.rs) · [memory_extractor.rs](../../core-rs/crates/mio-kernel/src/memory_extractor.rs) | 负责 `memory.db` 四象限 CRUD、CAS 版本控制、`forgotten` 溯源、48 KiB UTF-8 预算格式化、`memory_*` 工具与后台自动记忆提取。 |
| **HTTP 路由与双端 UI 簇** | [routes/knowledge_memory.rs](../../core-rs/crates/mio-server/src/routes/knowledge_memory.rs) · [KnowledgeBaseScreen.kt](../../feature/knowledge/src/main/java/com/mine/mio/feature/knowledge/KnowledgeBaseScreen.kt) · [MemoryScreen.kt](../../feature/memory/src/main/java/com/mine/mio/feature/memory/MemoryScreen.kt) · [KnowledgeSection.tsx](../../desktop/src/features/knowledge/KnowledgeSection.tsx) · [MemorySection.tsx](../../desktop/src/features/memory/MemorySection.tsx) | 暴露 `/api/v1/knowledge*` 与 `/api/v1/memory*` 路由并在 Android / Desktop 两端提供统一管理、检索测试与文件名/数值边界校验。 |
