use mio_model::{KnowledgeBase, KnowledgeDocument, KnowledgeDocumentStatus};
use std::time::{SystemTime, UNIX_EPOCH};

pub const KNOWLEDGE_ROOM_SCHEMA_VERSION: i32 = 1;
pub const KNOWLEDGE_ROOM_IDENTITY_HASH: &str = "cbde3d3c0299247413bdf2948b8ac32a";

pub(crate) const SCHEMA_SQL: &str = r#"
CREATE TABLE IF NOT EXISTS `knowledge_base` (
    `id` TEXT NOT NULL,
    `name` TEXT NOT NULL,
    `embedding_model_id` TEXT NOT NULL,
    `rerank_model_id` TEXT NOT NULL,
    `top_k` INTEGER NOT NULL,
    `threshold` REAL NOT NULL,
    `dimensions` INTEGER,
    `created_at` INTEGER NOT NULL,
    PRIMARY KEY(`id`)
);

CREATE TABLE IF NOT EXISTS `knowledge_document` (
    `id` TEXT NOT NULL,
    `kb_id` TEXT NOT NULL,
    `name` TEXT NOT NULL,
    `mime` TEXT NOT NULL,
    `char_count` INTEGER NOT NULL,
    `chunk_count` INTEGER NOT NULL,
    `status` TEXT NOT NULL,
    `fail_reason` TEXT NOT NULL,
    `created_at` INTEGER NOT NULL,
    PRIMARY KEY(`id`),
    FOREIGN KEY(`kb_id`) REFERENCES `knowledge_base`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS `index_knowledge_document_kb_id` ON `knowledge_document` (`kb_id`);

CREATE TABLE IF NOT EXISTS `knowledge_document_source` (
    `doc_id` TEXT NOT NULL,
    `part` INTEGER NOT NULL,
    `content` BLOB NOT NULL,
    PRIMARY KEY(`doc_id`, `part`),
    FOREIGN KEY(`doc_id`) REFERENCES `knowledge_document`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS `knowledge_chunk` (
    `id` TEXT NOT NULL,
    `doc_id` TEXT NOT NULL,
    `kb_id` TEXT NOT NULL,
    `text` TEXT NOT NULL,
    `embedding` BLOB,
    `model` TEXT,
    `dim` INTEGER,
    `created_at` INTEGER NOT NULL,
    PRIMARY KEY(`id`),
    FOREIGN KEY(`doc_id`) REFERENCES `knowledge_document`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS `index_knowledge_chunk_doc_id` ON `knowledge_chunk` (`doc_id`);
CREATE INDEX IF NOT EXISTS `index_knowledge_chunk_kb_id` ON `knowledge_chunk` (`kb_id`);

CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT);

-- 独立使用 `knowledge_chunk_fts5`，彻底避免与 JVM Room `KnowledgeFtsIndex` 的 FTS4 表 `knowledge_chunk_fts` 同名冲突
CREATE VIRTUAL TABLE IF NOT EXISTS knowledge_chunk_fts5 USING fts5(
    chunk_id UNINDEXED,
    kb_id UNINDEXED,
    tokenized_text
);
"#;

pub(crate) fn row_to_kb(row: &rusqlite::Row<'_>) -> rusqlite::Result<KnowledgeBase> {
    Ok(KnowledgeBase {
        id: row.get(0)?,
        name: row.get(1)?,
        embedding_model_id: row.get(2)?,
        rerank_model_id: row.get(3)?,
        top_k: row.get(4)?,
        threshold: row.get::<_, f64>(5)? as f32,
        dimensions: row.get(6)?,
        created_at: row.get(7)?,
    })
}

pub(crate) fn row_to_doc(row: &rusqlite::Row<'_>) -> rusqlite::Result<KnowledgeDocument> {
    let status_str: String = row.get(5)?;
    Ok(KnowledgeDocument {
        id: row.get(0)?,
        kb_id: row.get(1)?,
        name: row.get(2)?,
        char_count: row.get(3)?,
        chunk_count: row.get(4)?,
        status: KnowledgeDocumentStatus::parse_db(&status_str),
        fail_reason: row.get(6)?,
        created_at: row.get(7)?,
    })
}

pub(crate) fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}
