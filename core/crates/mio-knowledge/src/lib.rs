//! 独立知识库引擎（`knowledge.db` FTS5 + 余弦向量 RRF 混合检索）与两层记忆库（`memory.db` GLOBAL/WORKSPACE）。

pub mod chunker;
pub mod docx;
pub mod knowledge_db;
mod knowledge_schema;
mod knowledge_search;
pub mod memory_db;
pub mod memory_format;
pub mod tools;
pub mod validate;

pub use chunker::{
    chunk_document, chunk_text, cosine_similarity, cosine_similarity_le_bytes, decode_embedding,
    encode_embedding, estimate_tokens,
};
pub use docx::{decode_stored_source_bytes, extract_document_text, extract_docx_text};
pub use knowledge_db::{KnowledgeError, KnowledgeStore};
pub use memory_db::MemoryStore;
pub use memory_format::{compose_memory_content, parse_memory_frontmatter};
pub use tools::{
    register_knowledge_and_memory_tools, register_knowledge_and_memory_tools_with_searcher,
    KnowledgeSearcher, MemoryDeleteTool, MemoryEditTool, MemoryReadTool, MemoryWriteTool,
    SearchKnowledgeTool,
};
pub use validate::{
    validate_knowledge_base, validate_memory_file_name, KNOWLEDGE_DIMENSIONS_MAX,
    KNOWLEDGE_DIMENSIONS_MIN, KNOWLEDGE_TOP_K_MAX, KNOWLEDGE_TOP_K_MIN, MEMORY_FILE_NAME_MAX_CHARS,
};

pub const CRATE_NAME: &str = "mio-knowledge";

#[cfg(test)]
mod tests {
    use super::*;
    use mio_model::{KnowledgeBase, MemoryCategory, MemoryScope, MemoryWriteResult};

    #[test]
    fn knowledge_chunking_fts5_and_vector_rrf_hybrid_search() {
        let store = KnowledgeStore::open_in_memory().unwrap();
        let kb = KnowledgeBase {
            id: "kb-1".into(),
            name: "Rust Guide".into(),
            embedding_model_id: "text-embed-3".into(),
            rerank_model_id: String::new(),
            top_k: 3,
            threshold: 0.2,
            dimensions: Some(3),
            created_at: 1000,
        };
        store.upsert_base(&kb).unwrap();

        // 导入文档并附带 3 维测试向量
        let content = "Rust 异步运行时采用 Tokio Actor 模型实现零锁并发。\n\nSQLite FTS5 搭配余弦向量可以实现本地极速混合检索。";
        let embedder = |chunks: &[String]| -> Vec<Vec<f32>> {
            chunks
                .iter()
                .map(|c| {
                    if c.contains("SQLite") {
                        vec![0.1, 0.9, 0.2]
                    } else {
                        vec![0.9, 0.1, 0.0]
                    }
                })
                .collect()
        };
        let doc = store
            .import_document_with_embeddings(
                "kb-1",
                "arch.md",
                "text/markdown",
                content.as_bytes(),
                Some(("text-embed-3", &embedder)),
            )
            .unwrap();
        assert_eq!(doc.chunk_count, 1);
        assert_eq!(store.stale_count("kb-1").unwrap(), 0);

        // 原文无损读回
        let src = store.read_document_source(&doc.id).unwrap().unwrap();
        assert_eq!(src.name, "arch.md");
        assert_eq!(src.text, content);

        // 纯 FTS5 CJK 检索
        let fts_res = store.search("kb-1", "混合检索", None).unwrap();
        assert_eq!(fts_res.hits.len(), 1);
        assert!(fts_res.hits[0].text.contains("FTS5"));

        // 混合 RRF 检索（FTS5 + 余弦向量）
        let hybrid = store
            .search("kb-1", "Tokio", Some(&[0.15, 0.95, 0.2]))
            .unwrap();
        assert_eq!(hybrid.hits.len(), 1);
        assert_eq!(hybrid.embedded_count, 1);
        assert_eq!(hybrid.candidate_count, 1);

        // 换模型后 stale_count 应准确检测陈旧块
        let mut kb2 = kb.clone();
        kb2.embedding_model_id = "new-embed-model".into();
        store.upsert_base(&kb2).unwrap();
        assert_eq!(store.stale_count("kb-1").unwrap(), 1);
    }

    #[test]
    fn memory_store_optimistic_lock_two_tier_isolation_and_macro_pools() {
        let store = MemoryStore::open_in_memory().unwrap();
        let g = MemoryScope::global();
        let w = MemoryScope::workspace("ws-alpha");

        // 1. 写入全局画像与工作区记忆并置顶常驻
        let r1 = store
            .write_file(
                &g,
                MemoryCategory::Profile,
                "user",
                "---\ndescription: 用户偏好\naliases: [偏好]\n---\n\n喜欢大白话沟通。",
                None,
            )
            .unwrap();
        let ver1 = match r1 {
            MemoryWriteResult::Success { file: Some(f) } => {
                assert_eq!(f.description, "用户偏好");
                assert_eq!(f.aliases, vec!["偏好"]);
                assert_eq!(f.body, "喜欢大白话沟通。");
                f.version
            }
            other => panic!("unexpected write result: {other:?}"),
        };
        store.set_pinned(&g, MemoryCategory::Profile, "user", true).unwrap();

        // 2. 乐观锁冲突检测
        let conflict = store
            .write_file(&g, MemoryCategory::Profile, "user", "覆盖", Some("badversion00"))
            .unwrap();
        assert!(matches!(conflict, MemoryWriteResult::Conflict { .. }));

        // 3. 正确版本 append 成功
        let ok = store
            .append_to_file(&g, MemoryCategory::Profile, "user", "偏好 Rust 后端。", Some(&ver1))
            .unwrap();
        assert!(matches!(ok, MemoryWriteResult::Success { .. }));

        // 4. 工作区记忆与全局隔离
        store
            .write_file(&w, MemoryCategory::Comprehensive, "notes", "当前项目是 Mio。", None)
            .unwrap();
        store
            .set_pinned(&w, MemoryCategory::Comprehensive, "notes", true)
            .unwrap();

        let macros = store.build_prompt_macros(Some("ws-alpha"));
        assert!(macros["profile_global"].contains("喜欢大白话沟通"));
        assert!(macros["profile_global"].contains("偏好 Rust 后端"));
        assert!(macros["memory_workspace"].contains("当前项目是 Mio"));
        assert!(macros["memory_global"].is_empty());

        let non_global = store.list_non_global_scopes().unwrap();
        assert_eq!(non_global, vec![w]);

        // 5. if_version="new" 仅允许新建，已存在时必须报 Conflict
        let new_ok = store
            .write_file(&g, MemoryCategory::Comprehensive, "fresh", "首次写入", Some("new"))
            .unwrap();
        assert!(matches!(new_ok, MemoryWriteResult::Success { .. }));
        let new_dup = store
            .write_file(&g, MemoryCategory::Comprehensive, "fresh", "重复新建", Some("new"))
            .unwrap();
        assert!(matches!(new_dup, MemoryWriteResult::Conflict { current: Some(_) }));

        // 6. 常驻记忆总预算 48 KiB 拦截并生成 memory_read 索引提示
        let chunk_20k = "A".repeat(20 * 1024);
        for name in ["big1", "big2", "big3"] {
            store.write_file(&g, MemoryCategory::Comprehensive, name, &chunk_20k, None).unwrap();
            store.set_pinned(&g, MemoryCategory::Comprehensive, name, true).unwrap();
        }
        let budgeted = store.build_prompt_macros(Some("ws-alpha"));
        assert!(budgeted["memory_global"].len() < 52 * 1024);
        assert!(budgeted["memory_global"].contains("memory_read"));
    }

    #[test]
    fn knowledge_and_memory_dbs_match_room_v1_and_coexist_with_jvm_fts4_triggers() {
        let dir = std::env::temp_dir().join(format!("mio_room_parity_{}", uuid::Uuid::new_v4()));
        let kb_path = dir.join("knowledge.db");
        let mem_path = dir.join("memory.db");

        // 1. 模拟 JVM Room 先建库并建好 FTS4 表 + 触发器 + 插入一条文档
        std::fs::create_dir_all(&dir).unwrap();
        {
            let conn = rusqlite::Connection::open(&kb_path).unwrap();
            conn.execute_batch(
                "CREATE TABLE knowledge_base (id TEXT NOT NULL, name TEXT NOT NULL, embedding_model_id TEXT NOT NULL, rerank_model_id TEXT NOT NULL, top_k INTEGER NOT NULL, threshold REAL NOT NULL, dimensions INTEGER, created_at INTEGER NOT NULL, PRIMARY KEY(id));
                 CREATE TABLE knowledge_document (id TEXT NOT NULL, kb_id TEXT NOT NULL, name TEXT NOT NULL, mime TEXT NOT NULL, char_count INTEGER NOT NULL, chunk_count INTEGER NOT NULL, status TEXT NOT NULL, fail_reason TEXT NOT NULL, created_at INTEGER NOT NULL, PRIMARY KEY(id), FOREIGN KEY(kb_id) REFERENCES knowledge_base(id) ON UPDATE NO ACTION ON DELETE CASCADE);
                 CREATE TABLE knowledge_document_source (doc_id TEXT NOT NULL, part INTEGER NOT NULL, content BLOB NOT NULL, PRIMARY KEY(doc_id, part), FOREIGN KEY(doc_id) REFERENCES knowledge_document(id) ON UPDATE NO ACTION ON DELETE CASCADE);
                 CREATE TABLE knowledge_chunk (id TEXT NOT NULL, doc_id TEXT NOT NULL, kb_id TEXT NOT NULL, text TEXT NOT NULL, embedding BLOB, model TEXT, dim INTEGER, created_at INTEGER NOT NULL, PRIMARY KEY(id), FOREIGN KEY(doc_id) REFERENCES knowledge_document(id) ON UPDATE NO ACTION ON DELETE CASCADE);
                 CREATE VIRTUAL TABLE knowledge_chunk_fts USING fts4(chunk_id, kb_id, text, tokenize=unicode61, notindexed=chunk_id, notindexed=kb_id);
                 CREATE TRIGGER knowledge_chunk_fts_ai AFTER INSERT ON knowledge_chunk BEGIN INSERT INTO knowledge_chunk_fts(chunk_id, kb_id, text) VALUES (new.id, new.kb_id, new.text); END;
                 CREATE TRIGGER knowledge_chunk_fts_ad AFTER DELETE ON knowledge_chunk BEGIN DELETE FROM knowledge_chunk_fts WHERE chunk_id = old.id; END;
                 INSERT INTO knowledge_base VALUES ('kb-jvm', 'JVM Base', '', '', 5, 0.3, NULL, 100);
                 INSERT INTO knowledge_document VALUES ('doc-jvm', 'kb-jvm', 'jvm.txt', 'text/plain', 20, 1, 'READY', '', 100);
                 INSERT INTO knowledge_chunk VALUES ('chk-jvm', 'doc-jvm', 'kb-jvm', 'Kotlin Room FTS4 shared chunk', NULL, NULL, NULL, 100);",
            )
            .unwrap();
        }

        // 2. Rust 打开同一份 knowledge.db：自动补建独立 FTS5 表，能直接搜到 JVM 写入的文档，且新写入也能触发 FTS4 触发器零报错
        let ks = KnowledgeStore::open(&kb_path).unwrap();
        let jvm_hit = ks.search("kb-jvm", "Kotlin", None).unwrap();
        assert_eq!(jvm_hit.hits.len(), 1);
        assert!(jvm_hit.hits[0].text.contains("FTS4"));

        ks.import_document_with_embeddings(
            "kb-jvm",
            "rust.md",
            "text/markdown",
            "Rust FTS5 shared coexistence".as_bytes(),
            None,
        )
        .unwrap();
        let rust_hit = ks.search("kb-jvm", "coexistence", None).unwrap();
        assert_eq!(rust_hit.hits.len(), 1);

        // 3. 校验 knowledge.db 与 memory.db 的 Room v1 identity_hash 与 user_version
        let _ms = MemoryStore::open(&mem_path).unwrap();
        {
            let conn = rusqlite::Connection::open(&kb_path).unwrap();
            let ver: i32 = conn.query_row("PRAGMA user_version", [], |r| r.get(0)).unwrap();
            let hash: String = conn
                .query_row("SELECT identity_hash FROM room_master_table WHERE id = 42", [], |r| r.get(0))
                .unwrap();
            assert_eq!(ver, 1);
            assert_eq!(hash, knowledge_db::KNOWLEDGE_ROOM_IDENTITY_HASH);
            // 校验 JVM 的 FTS4 表也同步收到了 Rust 写入的分块（经触发器自动维护）
            let fts4_count: i64 = conn
                .query_row("SELECT COUNT(*) FROM knowledge_chunk_fts", [], |r| r.get(0))
                .unwrap();
            assert_eq!(fts4_count, 2);
        }
        {
            let conn = rusqlite::Connection::open(&mem_path).unwrap();
            let ver: i32 = conn.query_row("PRAGMA user_version", [], |r| r.get(0)).unwrap();
            let hash: String = conn
                .query_row("SELECT identity_hash FROM room_master_table WHERE id = 42", [], |r| r.get(0))
                .unwrap();
            assert_eq!(ver, 1);
            assert_eq!(hash, memory_db::MEMORY_ROOM_IDENTITY_HASH);
        }

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn streaming_top_k_vector_search_matches_exact_ranking_and_rejects_bad_blobs() {
        // 1. 零分配字节余弦正反例：合法维度与 decode_embedding 路径完全一致，畸形长度/错维返 None
        let q = [1.0f32, 0.0, 0.0];
        let good = encode_embedding(&[0.8, 0.6, 0.0]);
        let sim_bytes = cosine_similarity_le_bytes(&q, &good).expect("valid blob");
        let sim_vec = cosine_similarity(&q, &decode_embedding(&good).unwrap());
        assert!((sim_bytes - sim_vec).abs() < 1e-6);
        assert!(cosine_similarity_le_bytes(&q, &[1, 2, 3]).is_none(), "非 4 字节对齐畸形 BLOB 必须拒绝");
        assert!(cosine_similarity_le_bytes(&q, &encode_embedding(&[1.0, 0.0])).is_none(), "维度不匹配必须拒绝");

        // 2. 60 段向量流式 Top-K（top_k=3）：最高分 Top 3 必须精准入围且排序无误
        let store = KnowledgeStore::open_in_memory().unwrap();
        let kb = KnowledgeBase {
            id: "kb-stream".into(),
            name: "Stream TopK".into(),
            embedding_model_id: "m1".into(),
            rerank_model_id: String::new(),
            top_k: 3,
            threshold: 0.1,
            dimensions: Some(2),
            created_at: 1,
        };
        store.upsert_base(&kb).unwrap();
        for i in 0..60 {
            let angle = (i as f32) * 0.025; // i=0 夹角 0 (cos=1.0) 最优，依次递减
            let emb = vec![angle.cos(), angle.sin()];
            let text = format!("unique_chunk_{i:02} body payload");
            let embedder = |chunks: &[String]| -> Vec<Vec<f32>> {
                vec![emb.clone(); chunks.len()]
            };
            store
                .import_document_with_embeddings(
                    "kb-stream",
                    &format!("d{i}.txt"),
                    "text/plain",
                    text.as_bytes(),
                    Some(("m1", &embedder)),
                )
                .unwrap();
        }
        let res = store.search("kb-stream", "unmatched_lexical_token", Some(&[1.0, 0.0])).unwrap();
        assert_eq!(res.candidate_count, 60);
        assert_eq!(res.hits.len(), 3);
        assert!(res.hits[0].text.contains("unique_chunk_00"));
        assert!(res.hits[1].text.contains("unique_chunk_01"));
        assert!(res.hits[2].text.contains("unique_chunk_02"));
        assert!(res.hits[0].score >= res.hits[1].score && res.hits[1].score >= res.hits[2].score);
        // shrink_memory 可重复安全调用
        store.shrink_memory();
        MemoryStore::open_in_memory().unwrap().shrink_memory();
    }
}
