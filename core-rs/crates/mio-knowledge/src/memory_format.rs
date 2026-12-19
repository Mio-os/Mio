use crate::knowledge_db::KnowledgeError;
use mio_model::{MemoryCategory, MemoryFile, MemoryScope};
use rusqlite::{params, Connection, OptionalExtension};
use std::time::{SystemTime, UNIX_EPOCH};

pub const MEMORY_ROOM_SCHEMA_VERSION: i32 = 1;
pub const MEMORY_ROOM_IDENTITY_HASH: &str = "aedad88187980872d9b3e9e7e093e89e";

pub(crate) const MEMORY_SCHEMA_SQL: &str = r#"
CREATE TABLE IF NOT EXISTS `memory_file` (
    `scope_type` TEXT NOT NULL,
    `scope_id` TEXT NOT NULL,
    `category` TEXT NOT NULL,
    `name` TEXT NOT NULL,
    `content` TEXT NOT NULL,
    `updated_at` INTEGER NOT NULL,
    `pinned` INTEGER NOT NULL DEFAULT 0,
    `sort_order` INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY(`scope_type`, `scope_id`, `category`, `name`)
);

CREATE TABLE IF NOT EXISTS `memory_progress` (
    `scope_type` TEXT NOT NULL,
    `scope_id` TEXT NOT NULL,
    `message_id` TEXT NOT NULL,
    `consolidated_at` INTEGER NOT NULL,
    PRIMARY KEY(`scope_type`, `scope_id`, `message_id`)
);

CREATE TABLE IF NOT EXISTS `memory_changes` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
    `run_id` TEXT NOT NULL,
    `at` INTEGER NOT NULL,
    `scope_type` TEXT NOT NULL,
    `scope_id` TEXT NOT NULL,
    `category` TEXT NOT NULL,
    `file_name` TEXT NOT NULL,
    `operation` TEXT NOT NULL,
    `summary` TEXT NOT NULL,
    `fact_key` TEXT NOT NULL,
    `source_session` TEXT NOT NULL,
    `source_message` TEXT NOT NULL,
    `source_file` TEXT NOT NULL,
    `lineage` TEXT NOT NULL,
    `source_at` INTEGER NOT NULL,
    `forgotten` INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS `index_memory_changes_scope_type_scope_id_at` ON `memory_changes` (`scope_type`, `scope_id`, `at`);
CREATE INDEX IF NOT EXISTS `index_memory_changes_run_id` ON `memory_changes` (`run_id`);
CREATE INDEX IF NOT EXISTS `index_memory_changes_lineage` ON `memory_changes` (`lineage`);
CREATE INDEX IF NOT EXISTS `index_memory_changes_source_session_source_message` ON `memory_changes` (`source_session`, `source_message`);
CREATE INDEX IF NOT EXISTS `index_memory_changes_scope_type_scope_id_category_file_name_fact_key` ON `memory_changes` (`scope_type`, `scope_id`, `category`, `file_name`, `fact_key`);

CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT);
"#;

/// 常驻（Pinned）记忆跨池注入总预算（48 KiB，对齐 `docs/specs/agent-limits.md`）。
pub const MAX_PINNED_MEMORY_INJECTION_BYTES: usize = 48 * 1024;

pub(crate) fn render_pinned_pool_budgeted(
    files: &[MemoryFile],
    category: MemoryCategory,
    remaining_bytes: &mut usize,
) -> String {
    let mut blocks = Vec::new();
    let mut omitted_names = Vec::new();
    for f in files {
        if f.category != category || !f.pinned || f.content.trim().is_empty() {
            continue;
        }
        let text = if f.body.trim().is_empty() {
            f.content.trim()
        } else {
            f.body.trim()
        };
        let block = format!("### {}\n{}", f.name, text);
        let sep = if blocks.is_empty() { 0 } else { 2 };
        let needed = block.len().saturating_add(sep);
        if needed <= *remaining_bytes {
            *remaining_bytes -= needed;
            blocks.push(block);
        } else if *remaining_bytes > 256 && blocks.is_empty() {
            let mut cut = (*remaining_bytes).saturating_sub(64).min(block.len());
            while cut > 0 && !block.is_char_boundary(cut) {
                cut -= 1;
            }
            blocks.push(format!("{}...(已截断，完整内容请调用 memory_read)", &block[..cut]));
            *remaining_bytes = 0;
        } else {
            omitted_names.push(f.name.clone());
        }
    }
    if !omitted_names.is_empty() {
        blocks.push(format!(
            "（常驻记忆已达 48 KiB 注入预算上限，以下常驻文件未内联，请按需调用 memory_read 查看：{}）",
            omitted_names.join("、")
        ));
    }
    blocks.join("\n\n")
}

pub(crate) fn build_memory_file(
    category: MemoryCategory,
    name: &str,
    content: &str,
    updated_at: i64,
    pinned: bool,
    sort_order: i32,
) -> MemoryFile {
    let (description, aliases, body) = parse_memory_frontmatter(content);
    MemoryFile {
        category,
        name: name.to_string(),
        content: content.to_string(),
        description,
        aliases,
        body,
        updated_at,
        pinned,
        sort_order,
        version: MemoryFile::version_of(content),
    }
}

pub fn parse_memory_frontmatter(raw: &str) -> (String, Vec<String>, String) {
    let trimmed = raw.trim_start();
    let rest = trimmed
        .strip_prefix("---\r\n")
        .or_else(|| trimmed.strip_prefix("---\n"));
    if let Some(rest) = rest {
        if let Some((end, close_len)) = find_frontmatter_close(rest) {
            let header = &rest[..end];
            let body = rest[end + close_len..].trim_start_matches(['\r', '\n']).to_string();
            let mut description = String::new();
            let mut aliases = Vec::new();
            for line in header.lines() {
                if let Some((k, v)) = line.split_once(':') {
                    let key = k.trim().to_ascii_lowercase();
                    let val = v.trim().trim_matches('"').trim_matches('\'');
                    if key == "description" {
                        description = val.to_string();
                    } else if key == "aliases" {
                        let inner = val.trim_start_matches('[').trim_end_matches(']');
                        aliases = inner
                            .split(',')
                            .map(|s| s.trim().trim_matches('"').trim_matches('\'').to_string())
                            .filter(|s| !s.is_empty())
                            .collect();
                    }
                }
            }
            return (description, aliases, body);
        }
    }
    (String::new(), Vec::new(), raw.to_string())
}

fn find_frontmatter_close(rest: &str) -> Option<(usize, usize)> {
    let mut offset = 0;
    for segment in rest.split_inclusive('\n') {
        let line = segment.trim_end_matches(['\r', '\n']);
        if line == "---" {
            return Some((offset, segment.len()));
        }
        offset += segment.len();
    }
    None
}

pub fn compose_memory_content(description: &str, aliases: &[String], body: &str) -> String {
    let desc = description.replace(['\r', '\n'], " ");
    let desc = desc.trim();
    let clean_aliases: Vec<String> = aliases
        .iter()
        .map(|s| s.replace(['\r', '\n'], " ").trim().to_string())
        .filter(|s| !s.is_empty())
        .collect();
    if desc.is_empty() && clean_aliases.is_empty() {
        return body.to_string();
    }
    let mut header = vec!["---".to_string()];
    if !desc.is_empty() {
        header.push(format!("description: {desc}"));
    }
    if !clean_aliases.is_empty() {
        header.push(format!("aliases: [{}]", clean_aliases.join(", ")));
    }
    header.push("---".to_string());
    format!("{}\n\n{}", header.join("\n"), body)
}

pub(crate) fn get_file_locked(
    conn: &Connection,
    norm: &MemoryScope,
    category: MemoryCategory,
    trimmed_name: &str,
) -> Result<Option<MemoryFile>, KnowledgeError> {
    conn.query_row(
        "SELECT category, name, content, updated_at, pinned, sort_order
         FROM memory_file
         WHERE scope_type = ?1 AND scope_id = ?2 AND category = ?3 AND name = ?4",
        params![
            norm.scope_type.as_db_str(),
            norm.id,
            category.as_db_str(),
            trimmed_name
        ],
        row_to_memory_file,
    )
    .optional()
    .map_err(Into::into)
}

pub(crate) fn next_sort_order_locked(
    conn: &Connection,
    norm: &MemoryScope,
    category: MemoryCategory,
) -> Result<i32, KnowledgeError> {
    let max_val: Option<i32> = conn.query_row(
        "SELECT MAX(sort_order) FROM memory_file
         WHERE scope_type = ?1 AND scope_id = ?2 AND category = ?3",
        params![norm.scope_type.as_db_str(), norm.id, category.as_db_str()],
        |r| r.get(0),
    )?;
    Ok(max_val.map_or(0, |m| m + 1))
}

pub(crate) fn row_to_memory_file(row: &rusqlite::Row<'_>) -> rusqlite::Result<MemoryFile> {
    let cat_str: String = row.get(0)?;
    let name: String = row.get(1)?;
    let content: String = row.get(2)?;
    let updated_at: i64 = row.get(3)?;
    let pinned: i32 = row.get(4)?;
    let sort_order: i32 = row.get(5)?;
    Ok(build_memory_file(
        MemoryCategory::parse_db(&cat_str),
        &name,
        &content,
        updated_at,
        pinned != 0,
        sort_order,
    ))
}

pub(crate) fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn frontmatter_sanitizes_newlines_and_ignores_markdown_horizontal_rules() {
        let composed = compose_memory_content(
            "line1\n---\ninjected",
            &["alias1\n---".to_string(), "alias2".to_string()],
            "real body content",
        );
        let (desc, aliases, body) = parse_memory_frontmatter(&composed);
        assert_eq!(desc, "line1 --- injected");
        assert_eq!(aliases, vec!["alias1 ---", "alias2"]);
        assert_eq!(body, "real body content");

        // 四连横线 Markdown 分隔线绝不误解析为 frontmatter
        let hr_doc = "----\nsection one\n----\nsection two";
        let (d2, a2, b2) = parse_memory_frontmatter(hr_doc);
        assert!(d2.is_empty() && a2.is_empty());
        assert_eq!(b2, hr_doc);
    }
}
