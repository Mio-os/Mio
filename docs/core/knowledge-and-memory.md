> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：`knowledge.db` FTS5 CJK 分词与流式余弦混合检索、文档分块与导入状态机、`memory.db` CAS 乐观锁与自动提炼

# 知识库混合检索与长期记忆引擎

核心源码：[knowledge_db.rs](../../core-rs/crates/mio-knowledge/src/knowledge_db.rs) · [knowledge_search.rs](../../core-rs/crates/mio-knowledge/src/knowledge_search.rs) · [chunker.rs](../../core-rs/crates/mio-knowledge/src/chunker.rs) · [knowledge_ops.rs](../../core-rs/crates/mio-kernel/src/knowledge_ops.rs) · [memory_db.rs](../../core-rs/crates/mio-knowledge/src/memory_db.rs) · [memory_format.rs](../../core-rs/crates/mio-knowledge/src/memory_format.rs) · [memory_extractor.rs](../../core-rs/crates/mio-kernel/src/memory_extractor.rs)

---

## 1. 知识库引擎（`knowledge.db`）

> **实现说明**：旧版 `system-overview.md` 曾误记 Rust 知识库采用 USearch ANN。`core-rs/` 实际未引入 USearch，而是直接流式扫描 SQLite `f32` BLOB 计算精确余弦 Top-K，并与 FTS5 BM25 结果做加权 RRF 融合。

### 1.1 文档提取、分块与嵌入状态机
- **文档提取**：支持纯文本、Markdown、HTML（剥离标签转纯文本）与 `.docx`（解压 `word/document.xml` 解压上限 32 MiB 防 Zip-Bomb，剔除 `<w:del>` 与 `<w:instrText>`）；拒绝 `.pdf`、`.xlsx`、`.pptx`、`.zip` 及含 NUL 字节的二进制文件。原始字节按 512 KiB 切片存入 `knowledge_document_source`。
- **标题感知分块（[chunker.rs](../../core-rs/crates/mio-knowledge/src/chunker.rs)）**：跟踪 `#` / `##` / `###` 标题栈（跳过围栏代码块），目标块长约 350 tokens、重叠 50 tokens，按 `\n\n` → `\n` → 句末标点 → 空白四级回退切分，并为每块添加 `[docName > H1 > H2]` 上下文前缀。
- **向量化与失败回落**：按每批 32 条调用 OpenAI `/embeddings`（针对 NVIDIA 自动补充 `input_type="passage"` 与 `truncate="END"`）或 Gemini `:batchEmbedContents`，校验返回维度与 `kb.dimensions` 一致。请求失败或维度不匹配时写入 `FAILED` 与 `fail_reason`。重试导入由 RAII `IndexingStatusGuard` 托管，异常中断时自动从 `INDEXING` 回落至 `FAILED`。

### 1.2 双路混合召回与重排（[knowledge_search.rs](../../core-rs/crates/mio-knowledge/src/knowledge_search.rs)）
- **FTS5 词法路**：虚拟表命名为 `knowledge_chunk_fts5` 以保持与 Android 端数据库兼容，开库时由 `reconcile_fts5_locked` 补齐缺失索引。查询分词对长度 ≥ 2 的连续 CJK 片段仅生成 bigram（降低单字噪音），单字保留 unigram，去重后最多取 `MAX_FTS_QUERY_TERMS = 64` 个 `OR` 词项，召回 `top_k * 4` 条并将 BM25 分数归一化至 `(0, 1]`。
- **流式精确余弦向量路**：SQL 下推 `WHERE kb_id=? AND embedding IS NOT NULL AND model=? AND dim=?` 过滤条件，零拷贝借用小端 `f32` BLOB 计算余弦相似度（跳过 `NaN` / `Inf`），按 `>= kb.threshold` 维护容量为 `top_k * 4` 的有界小顶堆，最后仅对入围 ID 回表读取正文。若查询词向量化失败，记录告警并自动降级为纯 FTS5 检索。
- **加权 RRF 融合与可选 Rerank**：融合参数为 `RRF_K = 60.0`、`WEIGHT_VECTOR = 0.65`、`WEIGHT_LEXICAL = 0.35`；仅词法命中的条目分数校准为 `(0.55 + 0.35 * norm/max_fts).clamp(0, 0.95)` 且须满足 `threshold`。配置 `rerank_model_id` 时，初筛候选池扩大至 `(top_k * 3).max(12)` 并调用 `/rerank` 重排后截断至 `top_k`（重排接口失败时回退至 RRF 排序）。

---

## 2. 长期记忆引擎（`memory.db`）

`memory.db` 包含 `memory_file`、`memory_progress` 与 `memory_changes` 三张表。

### 2.1 作用域、分类与容量边界
- **双域双类**：作用域分为 `GLOBAL`（`scope_id=""`）与 `WORKSPACE`（`scope_id=<workspace_id>`）；分类分为 `PROFILE`（用户画像）与 `COMPREHENSIVE`（综合记忆）。
- **单文件约束**：单文件大小上限 48 KiB（`MEMORY_FILE_MAX_BYTES`）；文件名不超过 128 字符，禁止包含 `/`、`\`、`:`、`..` 或前导 `.`。
- **常驻注入预算**：注入系统提示词的置顶记忆（`pinned = 1`）跨池总容量上限为 48 KiB（`MAX_PINNED_MEMORY_INJECTION_BYTES`，受 `contractGate` 校验）。

### 2.2 CAS 乐观锁与变更审计
- **版本号**：取 `SHA-256(content)` 前 6 字节（12 位小写 hex）。写入、编辑与删除支持传入 `if_version`（`"new"` 表示仅新建），版本不匹配时返回 `Conflict { currentVersion, currentContent }`。
- **变更血缘**：AI 工具（`memory_write` / `memory_edit` / `memory_delete`）与后台提炼器均向 `memory_changes` 写入审计记录；其中 `memory_delete` 默认标记 `forgotten = 1` 以保留删除记录。

### 2.3 后台自动提炼器 `MemoryAutoExtractor`（[memory_extractor.rs](../../core-rs/crates/mio-kernel/src/memory_extractor.rs)）
- **触发时机**：主会话 `user` 回合发出 `TurnCommitted`、未触发死循环熔断且开启 `memoryAutoExtract` 时触发。
- **同会话串行合并**：通过 `active_sessions` / `pending` 集合与 RAII `SessionExtractGuard` 合并同一会话的并发提炼请求。
- **跳过条件**：当回合内助手已调用 `memory_write`、`memory_edit` 或 `memory_delete` 任一工具，或自 `memory_progress.EXTRACT_CURSOR` 起新增的有效非空白用户字符数 `< 4` 时跳过。
- **已删除记忆过滤**：加载最近最多 30 条 `list_forgotten_summaries`（`forgotten = 1`）写入提炼提示词排除列表，避免将用户已删除的内容重新写入记忆库。
- **模型调用与游标提交**：以 `temperature=0.1`、`max_tokens=1536`、120 秒超时请求模型输出严格 JSON `{"ops":[...]}`；所有变更经 CAS 落盘成功后才推进 `EXTRACT_CURSOR` 并广播 `Invalidate(MEMORY)`。
