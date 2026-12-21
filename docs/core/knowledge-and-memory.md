> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：`knowledge.db` FTS5 CJK 分词与精确流式余弦混合检索（非 USearch）、分块与导入状态机、`memory.db` CAS 乐观锁与自动提炼器

# 知识库混合检索与长期记忆引擎

核心源码：[knowledge_db.rs](../../core-rs/crates/mio-knowledge/src/knowledge_db.rs) · [knowledge_search.rs](../../core-rs/crates/mio-knowledge/src/knowledge_search.rs) · [chunker.rs](../../core-rs/crates/mio-knowledge/src/chunker.rs) · [knowledge_ops.rs](../../core-rs/crates/mio-kernel/src/knowledge_ops.rs) · [memory_db.rs](../../core-rs/crates/mio-knowledge/src/memory_db.rs) · [memory_format.rs](../../core-rs/crates/mio-knowledge/src/memory_format.rs) · [memory_extractor.rs](../../core-rs/crates/mio-kernel/src/memory_extractor.rs)

---

## 一、知识库引擎（`knowledge.db`，4 主表 + `knowledge_chunk_fts5`）

> **纠偏声明**：旧版 `system-overview.md` 曾误称 Rust 知识库使用 “USearch ANN”；经全仓源码核实，**`core-rs/` 中完全不使用 USearch**，向量检索采用**零堆分配流式 SQLite `f32` BLOB 精确余弦 Top-K + FTS5 BM25 + 加权 RRF 融合**。

### 1.1 导入、提取与分块状态机
1. **文档提取**：支持纯文本/Markdown、HTML（剥噪转纯文本）与 `.docx`（解压 `word/document.xml` 硬上限 **`32 MiB`** 防 Zip-Bomb，剔除 `<w:del>`/`<w:instrText>`）；拒绝 `.pdf`/`.xlsx`/`.pptx`/`.zip`/NUL 二进制。原始字节按 **512 KiB** 切分存入 `knowledge_document_source`。
2. **标题感知分块器（[chunker.rs](../../core-rs/crates/mio-knowledge/src/chunker.rs)）**：追踪 `#`/`##`/`###` 标题栈（跳过代码块围栏），目标 ~350 tok/块、50 tok 重叠，按 4 级回退切分（`\n\n` → `\n` → 句末标点 → 空白），每块加 `[docName > H1 > H2]` 上下文前缀。
3. **嵌入与失败防呆**：每批 32 条调用 OpenAI `/embeddings`（自动适配 NVIDIA `input_type="passage"`/`truncate="END"`）或 Gemini `:batchEmbedContents`，强制校验向量维度与 `kb.dimensions` 一致；失败或维数不符时落盘为 **`FAILED` + `fail_reason`**，绝不假报 `READY`。重试导入挂 RAII **`IndexingStatusGuard`**，异常退出自动从 `INDEXING` 回落 `FAILED`。

### 1.2 双路混合召回与精排算法（[knowledge_search.rs](../../core-rs/crates/mio-knowledge/src/knowledge_search.rs)）
- **FTS5 词法路**：刻意命名 `knowledge_chunk_fts5` 以兼容 Android 互通，开库时 `reconcile_fts5_locked` 自动补齐历史索引。查询分词对连续 CJK ≥2 字仅出 **bigram**（抑制单字噪音）、单字留 unigram，去重封顶 **`MAX_FTS_QUERY_TERMS = 64`** 个 `OR` 词项，取 `top_k * 4` 并归一化 BM25 至 `(0, 1]`。
- **精确流式余弦向量路**：SQL 下推 `WHERE kb_id=? AND embedding IS NOT NULL AND model=? AND dim=?`，流式借出小端 `f32` BLOB 零拷贝算余弦（丢弃 `NaN`/`Inf`），过滤 `>= kb.threshold` 维护有界 `top_k * 4` 堆，仅对入围 ID 回表取正文。若 Query 向量化失败则 warn 并**平滑降级纯 FTS5**。
- **加权 RRF 融合 + 可选 Rerank**：`RRF_K = 60.0`，`WEIGHT_VECTOR = 0.65`，`WEIGHT_LEXICAL = 0.35`；纯 FTS 命中分校准为 `(0.55 + 0.35 * norm/max_fts).clamp(0, 0.95)` 且需过 `threshold`。若配 `rerank_model_id` 则初筛放大为 `(top_k * 3).max(12)` 后调 `/rerank` 重排截断 `top_k`（失败回退 RRF）。

---

## 二、长期记忆引擎（`memory.db`，3 张表：`memory_file` / `memory_progress` / `memory_changes`）

1. **双域双类与物理边界**：
   - 作用域：`GLOBAL`（`scope_id=""`）与 `WORKSPACE`（`scope_id=<workspace_id>`）；分类：`PROFILE`（用户画像）与 `COMPREHENSIVE`（综合记忆）；
   - 单文件硬限 **`48 KiB`**（`MEMORY_FILE_MAX_BYTES`）；文件名 ≤128 字符禁 `/` `\` `:` `..` 及前导 `.`；
   - **置顶注入预算**：系统提示词注入常驻（`pinned = 1`）记忆跨池总预算 **`48 KiB`**（`MAX_PINNED_MEMORY_INJECTION_BYTES`，受 `contractGate` 强锁）。
2. **CAS 乐观锁与变更血缘**：
   - 版本号为 `SHA-256(content)` 前 6 字节 **12 位小写 hex**；写/改/删支持 `if_version`（`"new"` 表示仅新建），冲突返回 `Conflict { currentVersion, currentContent }`；
   - AI 工具（`memory_write`/`memory_edit`/`memory_delete`）与后台提炼器写入 `memory_changes` 审计表，其中 `memory_delete` 默认置 `forgotten = 1` 写入遗忘血缘。
3. **`MemoryAutoExtractor` 后台自动提炼器（[memory_extractor.rs](../../core-rs/crates/mio-kernel/src/memory_extractor.rs)）**：
   - 触发条件：主会话 `user` 回合 `TurnCommitted` 且未触发死循环熔断、且开启 `memoryAutoExtract`；
   - 同会话并发保护：由 `active_sessions`/`pending` + RAII `SessionExtractGuard` 串行合并；
   - 跳过条件：本回合助手已亲自调用过 `memory_write/edit/delete` 任意之一，或自 `memory_progress.EXTRACT_CURSOR` 起的增量用户有效非空白字符 `< 4`；
   - **遗忘尊重机制**：读取最近最多 **30 条** `list_forgotten_summaries`（`forgotten = 1`）注入 Prompt 禁区，严禁后台提炼器把用户主动删除遗忘的内容重新写回；
   - 要求模型（`temperature=0.1`、`max_tokens=1536`、120s 超时）输出严格 JSON `{"ops":[...]}`，按 CAS 落地成功后才推进 `EXTRACT_CURSOR` 并广播 `Invalidate(MEMORY)`。
