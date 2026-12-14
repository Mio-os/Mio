use mio_model::{MemoryCategory, MemoryFile};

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

pub(crate) fn render_pinned_pool(files: &[MemoryFile], category: MemoryCategory) -> String {
    let mut blocks = Vec::new();
    for f in files {
        if f.category == category && f.pinned && !f.content.trim().is_empty() {
            let text = if f.body.trim().is_empty() {
                f.content.trim()
            } else {
                f.body.trim()
            };
            blocks.push(format!("### {}\n{}", f.name, text));
        }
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
    if let Some(rest) = trimmed.strip_prefix("---") {
        if let Some(end) = rest.find("\n---") {
            let header = &rest[..end];
            let body = rest[end + 4..].trim_start_matches(['\r', '\n']).to_string();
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

pub fn compose_memory_content(description: &str, aliases: &[String], body: &str) -> String {
    let desc = description.trim();
    let clean_aliases: Vec<&str> = aliases
        .iter()
        .map(|s| s.trim())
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
