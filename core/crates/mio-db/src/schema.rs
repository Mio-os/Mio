use crate::DbError;
use rusqlite::Connection;

/// 与 JVM Room `MioDatabase` v2 精确对齐的 Schema 版本与身份校验哈希。
pub const ROOM_SCHEMA_VERSION: i32 = 2;
pub const ROOM_IDENTITY_HASH: &str = "62485f9f0397afbaf26da30e16bfe513";

pub fn apply_pragmas(conn: &Connection) -> Result<(), DbError> {
    conn.execute_batch(
        "PRAGMA journal_mode = WAL;
         PRAGMA synchronous = NORMAL;
         PRAGMA foreign_keys = ON;
         PRAGMA busy_timeout = 5000;",
    )?;
    Ok(())
}

/// 严格按 Room `MioDatabase` v2（`schemas/com.mine.mio.core.database.db.MioDatabase/2.json`）
/// 精确建表、建索引并写入 `room_master_table` 与 `user_version = 2`，保证 Rust 与 JVM/Android
/// 对同一份 `mio.db` 100% 互通无损；高于当前版本的库保持只读元数据不降级。
pub fn ensure_core_schema(conn: &Connection) -> Result<(), DbError> {
    let version: i32 = conn.query_row("PRAGMA user_version", [], |r| r.get(0))?;
    if version > ROOM_SCHEMA_VERSION {
        return Ok(());
    }

    conn.execute_batch(
        "CREATE TABLE IF NOT EXISTS `assistant` (
            `id` TEXT NOT NULL,
            `name` TEXT NOT NULL,
            `avatar` TEXT NOT NULL,
            `description` TEXT NOT NULL,
            `personality` TEXT NOT NULL,
            `scenario` TEXT NOT NULL,
            `first_message` TEXT NOT NULL,
            `mes_examples` TEXT NOT NULL,
            `alternate_greetings` TEXT NOT NULL,
            `sort_order` INTEGER NOT NULL,
            `created_at` INTEGER NOT NULL,
            `updated_at` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
        );

        CREATE TABLE IF NOT EXISTS `provider` (
            `id` TEXT NOT NULL,
            `name` TEXT NOT NULL,
            `provider_type` TEXT NOT NULL,
            `base_url` TEXT NOT NULL,
            `api_key` TEXT NOT NULL,
            `path` TEXT NOT NULL,
            `enabled` INTEGER NOT NULL,
            `sort_order` INTEGER NOT NULL,
            `provider_kind` TEXT NOT NULL DEFAULT 'MODEL',
            `thinking_passback` INTEGER NOT NULL DEFAULT 1,
            `protocol_config` TEXT NOT NULL DEFAULT '',
            PRIMARY KEY(`id`)
        );

        CREATE TABLE IF NOT EXISTS `model` (
            `id` TEXT NOT NULL,
            `wire_id` TEXT NOT NULL DEFAULT '',
            `display_name` TEXT NOT NULL,
            `provider_id` TEXT NOT NULL,
            `model_type` TEXT NOT NULL,
            `input_modalities` TEXT NOT NULL,
            `output_modalities` TEXT NOT NULL,
            `context_tokens` INTEGER NOT NULL DEFAULT 0,
            `temperature` REAL,
            `top_p` REAL,
            `max_output_tokens` INTEGER,
            `thinking_config` TEXT NOT NULL DEFAULT '',
            `capability_config` TEXT NOT NULL DEFAULT '',
            `enabled` INTEGER NOT NULL,
            PRIMARY KEY(`id`),
            FOREIGN KEY(`provider_id`) REFERENCES `provider`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
        );
        CREATE INDEX IF NOT EXISTS `index_model_provider_id` ON `model` (`provider_id`);

        CREATE TABLE IF NOT EXISTS `session` (
            `id` TEXT NOT NULL,
            `assistant_id` TEXT,
            `title` TEXT NOT NULL,
            `created_at` INTEGER NOT NULL,
            `updated_at` INTEGER NOT NULL,
            `pinned` INTEGER NOT NULL,
            `parent_session_id` TEXT,
            `origin_message_id` TEXT,
            `session_type` TEXT NOT NULL,
            `depth` INTEGER NOT NULL,
            `workspace_cwd` TEXT NOT NULL,
            `workspace_binding_id` TEXT NOT NULL,
            PRIMARY KEY(`id`),
            FOREIGN KEY(`assistant_id`) REFERENCES `assistant`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL
        );
        CREATE INDEX IF NOT EXISTS `index_session_assistant_id` ON `session` (`assistant_id`);
        CREATE INDEX IF NOT EXISTS `index_session_parent_session_id` ON `session` (`parent_session_id`);

        CREATE TABLE IF NOT EXISTS `agent_config` (
            `scope` TEXT NOT NULL,
            `owner_id` TEXT NOT NULL,
            `overrides_json` TEXT NOT NULL,
            `baseline_json` TEXT,
            `baseline_source_json` TEXT,
            `updated_at` INTEGER NOT NULL,
            PRIMARY KEY(`scope`, `owner_id`)
        );

        CREATE TABLE IF NOT EXISTS `message` (
            `id` TEXT NOT NULL,
            `session_id` TEXT NOT NULL,
            `role` TEXT NOT NULL,
            `slot_id` TEXT NOT NULL,
            `slot_order` INTEGER NOT NULL,
            `version_index` INTEGER NOT NULL,
            `is_selected` INTEGER NOT NULL,
            `preview` TEXT NOT NULL,
            `source` TEXT,
            `receipt_placement` TEXT,
            `model_id` TEXT,
            `created_at` INTEGER NOT NULL,
            `finished_at` INTEGER,
            `stats_json` TEXT,
            PRIMARY KEY(`id`),
            FOREIGN KEY(`session_id`) REFERENCES `session`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
        );
        CREATE INDEX IF NOT EXISTS `index_message_session_id_is_selected_slot_order` ON `message` (`session_id`, `is_selected`, `slot_order`);
        CREATE INDEX IF NOT EXISTS `index_message_session_id_slot_id_version_index` ON `message` (`session_id`, `slot_id`, `version_index`);
        CREATE INDEX IF NOT EXISTS `index_message_session_id_created_at` ON `message` (`session_id`, `created_at`);

        CREATE TABLE IF NOT EXISTS `message_part` (
            `id` TEXT NOT NULL,
            `message_id` TEXT NOT NULL,
            `type` TEXT NOT NULL,
            `part_index` INTEGER NOT NULL,
            `content` TEXT NOT NULL,
            `name` TEXT,
            `created_at` INTEGER,
            `finished_at` INTEGER,
            `arguments` TEXT,
            `folded_from_id` TEXT,
            `folded_to_id` TEXT,
            `tool_call_id` TEXT,
            `signature` TEXT,
            PRIMARY KEY(`id`),
            FOREIGN KEY(`message_id`) REFERENCES `message`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
        );
        CREATE INDEX IF NOT EXISTS `index_message_part_message_id_part_index` ON `message_part` (`message_id`, `part_index`);
        CREATE INDEX IF NOT EXISTS `index_message_part_type` ON `message_part` (`type`);

        CREATE TABLE IF NOT EXISTS `mcp_server` (
            `id` TEXT NOT NULL,
            `name` TEXT NOT NULL,
            `transport` TEXT NOT NULL,
            `url` TEXT NOT NULL,
            `command` TEXT NOT NULL,
            `args` TEXT NOT NULL,
            `headers_json` TEXT NOT NULL,
            `enabled` INTEGER NOT NULL,
            `sort_order` INTEGER NOT NULL,
            `created_at` INTEGER NOT NULL,
            `updated_at` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
        );

        CREATE TABLE IF NOT EXISTS `presets` (
            `id` TEXT NOT NULL,
            `name` TEXT NOT NULL,
            `squash_system_messages` INTEGER NOT NULL,
            `created_at` INTEGER NOT NULL,
            `updated_at` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
        );

        CREATE TABLE IF NOT EXISTS `preset_entries` (
            `preset_id` TEXT NOT NULL,
            `entry_index` INTEGER NOT NULL,
            `identifier` TEXT NOT NULL,
            `name` TEXT NOT NULL,
            `enabled` INTEGER NOT NULL,
            `role` TEXT NOT NULL,
            `content` TEXT NOT NULL,
            `injection_position` INTEGER,
            `injection_depth` INTEGER,
            `injection_order` INTEGER,
            `system_prompt` INTEGER NOT NULL,
            `marker` INTEGER NOT NULL,
            `forbid_overrides` INTEGER NOT NULL,
            `mounted` INTEGER NOT NULL,
            PRIMARY KEY(`preset_id`, `entry_index`),
            FOREIGN KEY(`preset_id`) REFERENCES `presets`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
        );

        CREATE TABLE IF NOT EXISTS `regex_groups` (
            `id` TEXT NOT NULL,
            `name` TEXT NOT NULL,
            `owner_assistant_id` TEXT,
            `created_at` INTEGER NOT NULL,
            `updated_at` INTEGER NOT NULL,
            PRIMARY KEY(`id`),
            FOREIGN KEY(`owner_assistant_id`) REFERENCES `assistant`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
        );
        CREATE UNIQUE INDEX IF NOT EXISTS `index_regex_groups_owner_assistant_id` ON `regex_groups` (`owner_assistant_id`);

        CREATE TABLE IF NOT EXISTS `regex_scripts` (
            `id` TEXT NOT NULL,
            `name` TEXT NOT NULL,
            `group_id` TEXT,
            `sort_order` INTEGER NOT NULL,
            `find_regex` TEXT NOT NULL,
            `replace_string` TEXT NOT NULL,
            `trim_strings_json` TEXT NOT NULL,
            `placement_json` TEXT NOT NULL,
            `disabled` INTEGER NOT NULL,
            `min_depth` INTEGER,
            `max_depth` INTEGER,
            `created_at` INTEGER NOT NULL,
            `updated_at` INTEGER NOT NULL,
            PRIMARY KEY(`id`),
            FOREIGN KEY(`group_id`) REFERENCES `regex_groups`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
        );
        CREATE INDEX IF NOT EXISTS `index_regex_scripts_group_id_sort_order` ON `regex_scripts` (`group_id`, `sort_order`);

        CREATE TABLE IF NOT EXISTS `automation_tasks` (
            `id` TEXT NOT NULL,
            `title` TEXT NOT NULL,
            `kind` TEXT NOT NULL,
            `enabled` INTEGER NOT NULL,
            `triggers_json` TEXT NOT NULL,
            `anchor_type` TEXT NOT NULL,
            `anchor_id` TEXT NOT NULL,
            `execution` TEXT NOT NULL,
            `config_base_scope` TEXT NOT NULL,
            `config_base_owner_id` TEXT NOT NULL,
            `recurring` INTEGER NOT NULL,
            `max_runs` INTEGER,
            `created_at` INTEGER NOT NULL,
            `updated_at` INTEGER NOT NULL,
            `next_fire_at` INTEGER,
            `last_run_at` INTEGER,
            `run_count` INTEGER NOT NULL,
            `consecutive_misses` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
        );
        CREATE INDEX IF NOT EXISTS `index_automation_tasks_kind` ON `automation_tasks` (`kind`);
        CREATE INDEX IF NOT EXISTS `index_automation_tasks_enabled` ON `automation_tasks` (`enabled`);

        CREATE TABLE IF NOT EXISTS `automation_round_cursors` (
            `task_id` TEXT NOT NULL,
            `session_id` TEXT NOT NULL,
            `last_claimed_turn_at` INTEGER NOT NULL,
            `claimed_users` TEXT NOT NULL,
            PRIMARY KEY(`task_id`, `session_id`),
            FOREIGN KEY(`task_id`) REFERENCES `automation_tasks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE,
            FOREIGN KEY(`session_id`) REFERENCES `session`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
        );
        CREATE INDEX IF NOT EXISTS `index_automation_round_cursors_session_id` ON `automation_round_cursors` (`session_id`);

        CREATE TABLE IF NOT EXISTS `run_terminal` (
            `run_id` TEXT NOT NULL,
            `session_id` TEXT NOT NULL,
            `state` TEXT NOT NULL,
            `payload` TEXT NOT NULL,
            PRIMARY KEY(`run_id`),
            FOREIGN KEY(`session_id`) REFERENCES `session`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
        );
        CREATE INDEX IF NOT EXISTS `index_run_terminal_session_id` ON `run_terminal` (`session_id`);

        CREATE TABLE IF NOT EXISTS `video_task` (
            `id` TEXT NOT NULL,
            `owner` TEXT NOT NULL,
            `operation` TEXT NOT NULL,
            `prompt` TEXT NOT NULL,
            `profile` TEXT NOT NULL,
            `profile_name` TEXT NOT NULL,
            `phase` TEXT NOT NULL,
            `updated` INTEGER NOT NULL,
            `remote_id` TEXT NOT NULL,
            `detail` TEXT NOT NULL,
            `duration_ms` INTEGER NOT NULL,
            `next_at` INTEGER,
            `attempts` INTEGER NOT NULL,
            `width` INTEGER NOT NULL,
            `height` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
        );
        CREATE UNIQUE INDEX IF NOT EXISTS `index_video_task_owner_operation` ON `video_task` (`owner`, `operation`);
        CREATE INDEX IF NOT EXISTS `index_video_task_next_at` ON `video_task` (`next_at`);

        CREATE TABLE IF NOT EXISTS `session_permission` (
            `session_id` TEXT NOT NULL,
            `mode` TEXT NOT NULL,
            `grant_id` TEXT NOT NULL,
            `updated_at` INTEGER NOT NULL,
            PRIMARY KEY(`session_id`),
            FOREIGN KEY(`session_id`) REFERENCES `session`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
        );

        CREATE TABLE IF NOT EXISTS `media_profile` (
            `id` TEXT NOT NULL,
            `kind` TEXT NOT NULL,
            `payload_json` TEXT NOT NULL,
            `updated_at` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
        );
        CREATE INDEX IF NOT EXISTS `index_media_profile_kind` ON `media_profile` (`kind`);

        CREATE TABLE IF NOT EXISTS `server_setting` (
            `namespace` TEXT NOT NULL,
            `key` TEXT NOT NULL,
            `value` TEXT NOT NULL,
            `updated_at` INTEGER NOT NULL,
            PRIMARY KEY(`namespace`, `key`)
        );

        CREATE TABLE IF NOT EXISTS room_master_table (
            id INTEGER PRIMARY KEY,
            identity_hash TEXT
        );",
    )?;

    if version == 0 {
        ensure_provider_protocol_config_column(conn)?;
        conn.execute(
            "INSERT OR REPLACE INTO room_master_table (id, identity_hash) VALUES (42, ?1)",
            [ROOM_IDENTITY_HASH],
        )?;
        conn.execute_batch(&format!("PRAGMA user_version = {ROOM_SCHEMA_VERSION};"))?;
    } else if version < ROOM_SCHEMA_VERSION {
        migrate_v1_to_v2(conn)?;
    } else {
        conn.execute(
            "INSERT OR IGNORE INTO room_master_table (id, identity_hash) VALUES (42, ?1)",
            [ROOM_IDENTITY_HASH],
        )?;
    }

    // 正式无损迁移：修复早于 Room v1 对齐（pre-2026-12-13）的旧 mio.db 中 4 张表的列可空性漂移
    // （agent_config.baseline_json / baseline_source_json、message.stats_json、model.thinking_config、session_permission.grant_id），
    // 全程事务化保留全部存量数据，不删库不丢行。
    migrate_legacy_pre_room_v1_tables(conn)?;

    // 幂等修复旧版 Rust 误写入 agent_config 的空对象占位（'{}'），恢复为 JVM 约定的 NULL 语义
    conn.execute(
        "UPDATE agent_config
         SET baseline_json = NULL, baseline_source_json = NULL
         WHERE baseline_json = '{}' AND (baseline_source_json IS NULL OR baseline_source_json = '{}')",
        [],
    )?;
    conn.execute(
        "UPDATE agent_config
         SET baseline_json = NULL
         WHERE scope = 'AUTOMATION' AND baseline_source_json IS NULL",
        [],
    )?;
    Ok(())
}

/// 查询指定表指定列的 `notnull` 标记（`PRAGMA table_info` 第 4 列：1 = NOT NULL，0 = 允许 NULL）。
fn column_is_not_null(conn: &Connection, table: &str, col: &str) -> Result<Option<bool>, DbError> {
    let mut stmt = conn.prepare(&format!("PRAGMA table_info(`{table}`)"))?;
    let rows = stmt.query_map([], |r| {
        let name: String = r.get(1)?;
        let notnull: i32 = r.get(3)?;
        Ok((name, notnull != 0))
    })?;
    for row in rows {
        let (name, nn) = row?;
        if name == col {
            return Ok(Some(nn));
        }
    }
    Ok(None)
}

fn has_column(conn: &Connection, table: &str, col: &str) -> Result<bool, DbError> {
    Ok(column_is_not_null(conn, table, col)?.is_some())
}

fn ensure_provider_protocol_config_column(conn: &Connection) -> Result<(), DbError> {
    if !has_column(conn, "provider", "protocol_config")? {
        conn.execute_batch(
            "ALTER TABLE `provider` ADD COLUMN `protocol_config` TEXT NOT NULL DEFAULT '';",
        )?;
    }
    Ok(())
}

/// 事务化幂等迁移 Room v1 -> v2：仅当 `provider.protocol_config` 缺失时补列（崩溃恢复安全），
/// 同步刷新 `room_master_table.identity_hash` 与 `PRAGMA user_version = 2`。
fn migrate_v1_to_v2(conn: &Connection) -> Result<(), DbError> {
    let tx = conn.unchecked_transaction()?;
    ensure_provider_protocol_config_column(&tx)?;
    tx.execute(
        "INSERT OR REPLACE INTO room_master_table (id, identity_hash) VALUES (42, ?1)",
        [ROOM_IDENTITY_HASH],
    )?;
    tx.execute_batch(&format!("PRAGMA user_version = {ROOM_SCHEMA_VERSION};"))?;
    tx.commit()?;
    Ok(())
}

/// 无损检测并重建早于 Room v1 对齐前建立的旧表定义，使存量桌面端/移动端 `mio.db`
/// 与当前 Room v1 19 表约束（含 `NOT NULL` / `NULL` 与索引）完全一致且零数据丢失。
fn migrate_legacy_pre_room_v1_tables(conn: &Connection) -> Result<(), DbError> {
    let fix_agent_config = column_is_not_null(conn, "agent_config", "baseline_json")? == Some(true)
        || column_is_not_null(conn, "agent_config", "baseline_source_json")? == Some(true);
    let fix_message = column_is_not_null(conn, "message", "stats_json")? == Some(true);
    let fix_model = column_is_not_null(conn, "model", "thinking_config")? == Some(false);
    let fix_perm = column_is_not_null(conn, "session_permission", "grant_id")? == Some(false);

    if !fix_agent_config && !fix_message && !fix_model && !fix_perm {
        return Ok(());
    }

    // 按 SQLite 官方 12 步建表迁移规程：先在事务外关闭外键检查，防止 DROP 原表触发 CASCADE 误删子表数据
    conn.execute_batch("PRAGMA foreign_keys = OFF;")?;
    let res = (|| -> Result<(), DbError> {
        let tx = conn.unchecked_transaction()?;

        if fix_agent_config {
            tx.execute_batch(
                "DROP TABLE IF EXISTS `_mio_mig_agent_config`;
                 CREATE TABLE `_mio_mig_agent_config` (
                     `scope` TEXT NOT NULL,
                     `owner_id` TEXT NOT NULL,
                     `overrides_json` TEXT NOT NULL,
                     `baseline_json` TEXT,
                     `baseline_source_json` TEXT,
                     `updated_at` INTEGER NOT NULL,
                     PRIMARY KEY(`scope`, `owner_id`)
                 );
                 INSERT INTO `_mio_mig_agent_config`
                     (`scope`, `owner_id`, `overrides_json`, `baseline_json`, `baseline_source_json`, `updated_at`)
                 SELECT
                     `scope`,
                     `owner_id`,
                     COALESCE(`overrides_json`, '{}'),
                     CASE
                         WHEN `baseline_json` = '{}' AND (`baseline_source_json` IS NULL OR `baseline_source_json` = '{}')
                         THEN NULL
                         ELSE `baseline_json`
                     END,
                     CASE
                         WHEN `baseline_source_json` = '{}' AND (`baseline_json` IS NULL OR `baseline_json` = '{}')
                         THEN NULL
                         ELSE `baseline_source_json`
                     END,
                     COALESCE(`updated_at`, 0)
                 FROM `agent_config`;
                 DROP TABLE `agent_config`;
                 ALTER TABLE `_mio_mig_agent_config` RENAME TO `agent_config`;",
            )?;
        }

        if fix_message {
            tx.execute_batch(
                "DROP TABLE IF EXISTS `_mio_mig_message`;
                 CREATE TABLE `_mio_mig_message` (
                     `id` TEXT NOT NULL,
                     `session_id` TEXT NOT NULL,
                     `role` TEXT NOT NULL,
                     `slot_id` TEXT NOT NULL,
                     `slot_order` INTEGER NOT NULL,
                     `version_index` INTEGER NOT NULL,
                     `is_selected` INTEGER NOT NULL,
                     `preview` TEXT NOT NULL,
                     `source` TEXT,
                     `receipt_placement` TEXT,
                     `model_id` TEXT,
                     `created_at` INTEGER NOT NULL,
                     `finished_at` INTEGER,
                     `stats_json` TEXT,
                     PRIMARY KEY(`id`),
                     FOREIGN KEY(`session_id`) REFERENCES `session`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                 );
                 INSERT INTO `_mio_mig_message`
                     (`id`, `session_id`, `role`, `slot_id`, `slot_order`, `version_index`, `is_selected`,
                      `preview`, `source`, `receipt_placement`, `model_id`, `created_at`, `finished_at`, `stats_json`)
                 SELECT
                     `id`, `session_id`, `role`, `slot_id`, `slot_order`, `version_index`, `is_selected`,
                     `preview`, `source`, `receipt_placement`, `model_id`, `created_at`, `finished_at`,
                     NULLIF(`stats_json`, '')
                 FROM `message`;
                 DROP TABLE `message`;
                 ALTER TABLE `_mio_mig_message` RENAME TO `message`;
                 CREATE INDEX IF NOT EXISTS `index_message_session_id_is_selected_slot_order` ON `message` (`session_id`, `is_selected`, `slot_order`);
                 CREATE INDEX IF NOT EXISTS `index_message_session_id_slot_id_version_index` ON `message` (`session_id`, `slot_id`, `version_index`);
                 CREATE INDEX IF NOT EXISTS `index_message_session_id_created_at` ON `message` (`session_id`, `created_at`);",
            )?;
        }

        if fix_model {
            tx.execute_batch(
                "DROP TABLE IF EXISTS `_mio_mig_model`;
                 CREATE TABLE `_mio_mig_model` (
                     `id` TEXT NOT NULL,
                     `wire_id` TEXT NOT NULL DEFAULT '',
                     `display_name` TEXT NOT NULL,
                     `provider_id` TEXT NOT NULL,
                     `model_type` TEXT NOT NULL,
                     `input_modalities` TEXT NOT NULL,
                     `output_modalities` TEXT NOT NULL,
                     `context_tokens` INTEGER NOT NULL DEFAULT 0,
                     `temperature` REAL,
                     `top_p` REAL,
                     `max_output_tokens` INTEGER,
                     `thinking_config` TEXT NOT NULL DEFAULT '',
                     `capability_config` TEXT NOT NULL DEFAULT '',
                     `enabled` INTEGER NOT NULL,
                     PRIMARY KEY(`id`),
                     FOREIGN KEY(`provider_id`) REFERENCES `provider`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                 );
                 INSERT INTO `_mio_mig_model`
                     (`id`, `wire_id`, `display_name`, `provider_id`, `model_type`, `input_modalities`, `output_modalities`,
                      `context_tokens`, `temperature`, `top_p`, `max_output_tokens`, `thinking_config`, `capability_config`, `enabled`)
                 SELECT
                     `id`, COALESCE(`wire_id`, ''), `display_name`, `provider_id`, `model_type`, `input_modalities`, `output_modalities`,
                     `context_tokens`, `temperature`, `top_p`, `max_output_tokens`,
                     COALESCE(`thinking_config`, ''), COALESCE(`capability_config`, ''), `enabled`
                 FROM `model`;
                 DROP TABLE `model`;
                 ALTER TABLE `_mio_mig_model` RENAME TO `model`;
                 CREATE INDEX IF NOT EXISTS `index_model_provider_id` ON `model` (`provider_id`);",
            )?;
        }

        if fix_perm {
            tx.execute_batch(
                "DROP TABLE IF EXISTS `_mio_mig_session_permission`;
                 CREATE TABLE `_mio_mig_session_permission` (
                     `session_id` TEXT NOT NULL,
                     `mode` TEXT NOT NULL,
                     `grant_id` TEXT NOT NULL,
                     `updated_at` INTEGER NOT NULL,
                     PRIMARY KEY(`session_id`),
                     FOREIGN KEY(`session_id`) REFERENCES `session`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                 );
                 INSERT INTO `_mio_mig_session_permission` (`session_id`, `mode`, `grant_id`, `updated_at`)
                 SELECT `session_id`, `mode`, COALESCE(`grant_id`, ''), COALESCE(`updated_at`, 0)
                 FROM `session_permission`;
                 DROP TABLE `session_permission`;
                 ALTER TABLE `_mio_mig_session_permission` RENAME TO `session_permission`;",
            )?;
        }

        tx.commit()?;
        Ok(())
    })();
    let _ = conn.execute_batch("PRAGMA foreign_keys = ON;");
    res
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::MioDb;
    use mio_model::SessionPermission;

    #[test]
    fn migrates_legacy_pre_room_v1_tables_losslessly_and_allows_global_config_updates() {
        let dir = std::env::temp_dir().join(format!(
            "mio_legacy_schema_mig_{}",
            uuid::Uuid::new_v4()
        ));
        std::fs::create_dir_all(&dir).unwrap();
        let db_path = dir.join("mio.db");

        // 1. 复现旧版（2026-12-13 前）桌面端 mio.db 的原始建表结构与存量用户数据
        {
            let conn = Connection::open(&db_path).unwrap();
            conn.execute_batch(
                "PRAGMA foreign_keys = ON;
                 CREATE TABLE provider (
                     id TEXT NOT NULL PRIMARY KEY,
                     name TEXT NOT NULL,
                     provider_type TEXT NOT NULL,
                     base_url TEXT NOT NULL DEFAULT '',
                     api_key TEXT NOT NULL DEFAULT '',
                     path TEXT NOT NULL DEFAULT '',
                     enabled INTEGER NOT NULL DEFAULT 1,
                     sort_order INTEGER NOT NULL DEFAULT 0,
                     provider_kind TEXT NOT NULL DEFAULT 'MODEL',
                     thinking_passback INTEGER NOT NULL DEFAULT 1
                 );
                 CREATE TABLE model (
                     id TEXT NOT NULL PRIMARY KEY,
                     wire_id TEXT NOT NULL,
                     display_name TEXT NOT NULL,
                     provider_id TEXT NOT NULL,
                     model_type TEXT NOT NULL DEFAULT 'CHAT',
                     input_modalities TEXT NOT NULL DEFAULT 'TEXT',
                     output_modalities TEXT NOT NULL DEFAULT 'TEXT',
                     context_tokens INTEGER NOT NULL DEFAULT 0,
                     temperature REAL,
                     top_p REAL,
                     max_output_tokens INTEGER,
                     thinking_config TEXT,
                     capability_config TEXT NOT NULL DEFAULT '',
                     enabled INTEGER NOT NULL DEFAULT 1
                 );
                 CREATE TABLE session (
                     id TEXT NOT NULL PRIMARY KEY,
                     assistant_id TEXT,
                     title TEXT NOT NULL,
                     created_at INTEGER NOT NULL DEFAULT 0,
                     updated_at INTEGER NOT NULL DEFAULT 0,
                     pinned INTEGER NOT NULL DEFAULT 0,
                     parent_session_id TEXT,
                     origin_message_id TEXT,
                     session_type TEXT NOT NULL DEFAULT 'MAIN',
                     depth INTEGER NOT NULL DEFAULT 0,
                     workspace_cwd TEXT NOT NULL DEFAULT '/workspace',
                     workspace_binding_id TEXT NOT NULL DEFAULT ''
                 );
                 CREATE TABLE agent_config (
                     scope TEXT NOT NULL,
                     owner_id TEXT NOT NULL,
                     overrides_json TEXT NOT NULL DEFAULT '{}',
                     baseline_json TEXT NOT NULL DEFAULT '{}',
                     baseline_source_json TEXT NOT NULL DEFAULT '{}',
                     updated_at INTEGER NOT NULL DEFAULT 0,
                     PRIMARY KEY(scope, owner_id)
                 );
                 CREATE TABLE message (
                     id TEXT NOT NULL PRIMARY KEY,
                     session_id TEXT NOT NULL,
                     role TEXT NOT NULL,
                     slot_id TEXT NOT NULL,
                     slot_order INTEGER NOT NULL DEFAULT 0,
                     version_index INTEGER NOT NULL DEFAULT 0,
                     is_selected INTEGER NOT NULL DEFAULT 1,
                     preview TEXT NOT NULL DEFAULT '',
                     source TEXT,
                     receipt_placement TEXT,
                     model_id TEXT,
                     created_at INTEGER NOT NULL DEFAULT 0,
                     finished_at INTEGER,
                     stats_json TEXT NOT NULL DEFAULT ''
                 );
                 CREATE TABLE message_part (
                     id TEXT NOT NULL PRIMARY KEY,
                     message_id TEXT NOT NULL,
                     type TEXT NOT NULL,
                     part_index INTEGER NOT NULL,
                     content TEXT NOT NULL DEFAULT '',
                     name TEXT,
                     created_at INTEGER,
                     finished_at INTEGER,
                     arguments TEXT,
                     folded_from_id TEXT,
                     folded_to_id TEXT,
                     tool_call_id TEXT,
                     signature TEXT,
                     FOREIGN KEY(message_id) REFERENCES message(id) ON UPDATE NO ACTION ON DELETE CASCADE
                 );
                 CREATE TABLE session_permission (
                     session_id TEXT NOT NULL PRIMARY KEY,
                     mode TEXT NOT NULL,
                     grant_id TEXT,
                     updated_at INTEGER NOT NULL DEFAULT 0
                 );
                 INSERT INTO provider (id, name, provider_type) VALUES ('p1', 'OpenAI', 'OpenAI');
                 INSERT INTO model (id, wire_id, display_name, provider_id, thinking_config)
                 VALUES ('m1', 'gpt-4o', 'GPT-4o', 'p1', NULL);
                 INSERT INTO session (id, title) VALUES ('s1', '旧对话');
                 INSERT INTO agent_config (scope, owner_id, overrides_json, baseline_json, baseline_source_json, updated_at)
                 VALUES ('GLOBAL', '', '{\"compressTriggerPercent\":75}', '{}', '{}', 100);
                 INSERT INTO message (id, session_id, role, slot_id, preview, stats_json)
                 VALUES ('msg1', 's1', 'USER', 'msg1', '你好', '');
                 INSERT INTO message_part (id, message_id, type, part_index, content)
                 VALUES ('part1', 'msg1', 'text', 0, '保留正文不能丢');
                 INSERT INTO session_permission (session_id, mode, grant_id, updated_at)
                 VALUES ('s1', 'FULL', NULL, 100);
                 PRAGMA user_version = 1;",
            )
            .unwrap();
        }

        // 2. 用当前 MioDb::open 打开该旧库，自动执行无损表迁移
        let db = MioDb::open(&db_path).unwrap();

        // 3. 验证 4 张表约束已完全对齐 Room v1 且外键开关已恢复开启
        db.with_conn(|c| {
            assert_eq!(column_is_not_null(c, "agent_config", "baseline_json")?, Some(false));
            assert_eq!(column_is_not_null(c, "agent_config", "baseline_source_json")?, Some(false));
            assert_eq!(column_is_not_null(c, "message", "stats_json")?, Some(false));
            assert_eq!(column_is_not_null(c, "model", "thinking_config")?, Some(true));
            assert_eq!(column_is_not_null(c, "session_permission", "grant_id")?, Some(true));
            let fk: i32 = c.query_row("PRAGMA foreign_keys", [], |r| r.get(0))?;
            assert_eq!(fk, 1, "PRAGMA foreign_keys must be re-enabled after migration");
            let base_is_null: bool = c.query_row(
                "SELECT baseline_json IS NULL AND baseline_source_json IS NULL FROM agent_config WHERE scope='GLOBAL' AND owner_id=''",
                [],
                |r| r.get(0),
            )?;
            assert!(
                base_is_null,
                "legacy empty-object sentinel must migrate cleanly to NULL"
            );
            Ok(())
        })
        .unwrap();

        // 4. 验证存量数据 100% 保留（含 message_part 子表未被 DROP message 误删）
        let msg = db.get_message("msg1").unwrap().expect("migrated message must survive");
        assert_eq!(msg.parts.len(), 1);
        assert_eq!(mio_model::ChatMessagePart::preview_text(&msg.parts), "保留正文不能丢");
        assert_eq!(db.get_session_permission("s1").unwrap(), SessionPermission::Full);
        assert_eq!(db.list_models(None).unwrap().len(), 1);

        // 5. 核心回归：更新全局配置（触发复现截图里的 SQLite NOT NULL 崩溃路径）必须成功落库
        db.put_global_config(&serde_json::json!({
            "compressPrecompactPercent": 50,
            "compressTriggerPercent": 80,
            "compressKeepPercent": 30,
            "compressRatio": 4
        }))
        .unwrap();
        let cfg = db.get_global_config().unwrap();
        assert_eq!(cfg["compressTriggerPercent"], 80);

        // 6. 二次打开完全幂等
        drop(db);
        let db2 = MioDb::open(&db_path).unwrap();
        assert_eq!(db2.get_global_config().unwrap()["compressTriggerPercent"], 80);
        assert!(db2.get_message("msg1").unwrap().is_some());

        let _ = std::fs::remove_dir_all(&dir);
    }

    struct TempDirGuard(std::path::PathBuf);
    impl TempDirGuard {
        fn new(prefix: &str) -> Self {
            let dir = std::env::temp_dir().join(format!("{prefix}_{}", uuid::Uuid::new_v4()));
            std::fs::create_dir_all(&dir).unwrap();
            Self(dir)
        }
    }
    impl Drop for TempDirGuard {
        fn drop(&mut self) {
            let _ = std::fs::remove_dir_all(&self.0);
        }
    }

    const V1_HASH: &str = "27d37e7596f1bcbfebbba75182f9e1e6";

    #[test]
    fn migrates_room_v1_fixture_to_v2_preserving_fk_children_and_is_reopen_idempotent() {
        let tmp = TempDirGuard::new("mio_v1_to_v2");
        let db_path = tmp.0.join("mio.db");

        // 1. 构造精确 Room v1 夹具（10 列 provider + 外键子表 model + v1 哈希 + user_version=1）
        {
            let conn = Connection::open(&db_path).unwrap();
            conn.execute_batch(
                "PRAGMA foreign_keys = ON;
                 CREATE TABLE `provider` (
                     `id` TEXT NOT NULL,
                     `name` TEXT NOT NULL,
                     `provider_type` TEXT NOT NULL,
                     `base_url` TEXT NOT NULL,
                     `api_key` TEXT NOT NULL,
                     `path` TEXT NOT NULL,
                     `enabled` INTEGER NOT NULL,
                     `sort_order` INTEGER NOT NULL,
                     `provider_kind` TEXT NOT NULL DEFAULT 'MODEL',
                     `thinking_passback` INTEGER NOT NULL DEFAULT 1,
                     PRIMARY KEY(`id`)
                 );
                 CREATE TABLE `model` (
                     `id` TEXT NOT NULL,
                     `wire_id` TEXT NOT NULL DEFAULT '',
                     `display_name` TEXT NOT NULL,
                     `provider_id` TEXT NOT NULL,
                     `model_type` TEXT NOT NULL,
                     `input_modalities` TEXT NOT NULL,
                     `output_modalities` TEXT NOT NULL,
                     `context_tokens` INTEGER NOT NULL DEFAULT 0,
                     `temperature` REAL,
                     `top_p` REAL,
                     `max_output_tokens` INTEGER,
                     `thinking_config` TEXT NOT NULL DEFAULT '',
                     `capability_config` TEXT NOT NULL DEFAULT '',
                     `enabled` INTEGER NOT NULL,
                     PRIMARY KEY(`id`),
                     FOREIGN KEY(`provider_id`) REFERENCES `provider`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                 );
                 CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT);
                 INSERT INTO provider (id, name, provider_type, base_url, api_key, path, enabled, sort_order, provider_kind, thinking_passback)
                 VALUES ('p-v1', 'LegacyOpenAI', 'OpenAI', 'https://api.openai.com/v1', 'sk-legacy', '', 1, 0, 'MODEL', 1);
                 INSERT INTO model (id, wire_id, display_name, provider_id, model_type, input_modalities, output_modalities, enabled)
                 VALUES ('m-v1', 'gpt-4o', 'GPT-4o', 'p-v1', 'CHAT', 'TEXT', 'TEXT', 1);
                 INSERT INTO room_master_table (id, identity_hash) VALUES (42, '27d37e7596f1bcbfebbba75182f9e1e6');
                 PRAGMA user_version = 1;",
            )
            .unwrap();
        }

        // 2. 用当前 MioDb 打开：自动幂等升至 v2
        let db = MioDb::open(&db_path).unwrap();
        db.with_conn(|c| {
            let ver: i32 = c.query_row("PRAGMA user_version", [], |r| r.get(0))?;
            let hash: String = c.query_row(
                "SELECT identity_hash FROM room_master_table WHERE id = 42",
                [],
                |r| r.get(0),
            )?;
            let fk: i32 = c.query_row("PRAGMA foreign_keys", [], |r| r.get(0))?;
            assert_eq!(ver, 2);
            assert_eq!(hash, "62485f9f0397afbaf26da30e16bfe513");
            assert_eq!(fk, 1);
            assert_eq!(column_is_not_null(c, "provider", "protocol_config")?, Some(true));
            Ok(())
        })
        .unwrap();

        let p = db.get_provider("p-v1").unwrap().expect("v1 provider must survive");
        assert_eq!(p.name, "LegacyOpenAI");
        assert_eq!(p.protocol_config, "");
        let models = db.list_models(Some("p-v1")).unwrap();
        assert_eq!(models.len(), 1);
        assert_eq!(models[0].id, "m-v1");

        // 3. 再次打开已升至 v2 的库完全幂等
        drop(db);
        let db2 = MioDb::open(&db_path).unwrap();
        assert_eq!(db2.get_provider("p-v1").unwrap().unwrap().protocol_config, "");
        assert_eq!(db2.list_models(Some("p-v1")).unwrap().len(), 1);
    }

    #[test]
    fn v1_to_v2_migration_is_crash_recovery_idempotent_when_column_already_added() {
        let tmp = TempDirGuard::new("mio_v1_crash_rec");
        let db_path = tmp.0.join("mio.db");

        // 模拟上一次迁移已执行完 ALTER TABLE 添加 protocol_config，但在更新 user_version=2 前崩溃
        {
            let conn = Connection::open(&db_path).unwrap();
            conn.execute_batch(&format!(
                "CREATE TABLE `provider` (
                     `id` TEXT NOT NULL,
                     `name` TEXT NOT NULL,
                     `provider_type` TEXT NOT NULL,
                     `base_url` TEXT NOT NULL,
                     `api_key` TEXT NOT NULL,
                     `path` TEXT NOT NULL,
                     `enabled` INTEGER NOT NULL,
                     `sort_order` INTEGER NOT NULL,
                     `provider_kind` TEXT NOT NULL DEFAULT 'MODEL',
                     `thinking_passback` INTEGER NOT NULL DEFAULT 1,
                     `protocol_config` TEXT NOT NULL DEFAULT '',
                     PRIMARY KEY(`id`)
                 );
                 CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT);
                 INSERT INTO provider (id, name, provider_type, base_url, api_key, path, enabled, sort_order, provider_kind, thinking_passback, protocol_config)
                 VALUES ('p-crash', 'CrashProvider', 'Claude', 'https://api.anthropic.com/v1', '', '', 1, 0, 'MODEL', 1, '{{\"sendStreamOptions\":false}}');
                 INSERT INTO room_master_table (id, identity_hash) VALUES (42, '{V1_HASH}');
                 PRAGMA user_version = 1;"
            ))
            .unwrap();
        }

        let db = MioDb::open(&db_path).unwrap();
        db.with_conn(|c| {
            let ver: i32 = c.query_row("PRAGMA user_version", [], |r| r.get(0))?;
            let hash: String = c.query_row(
                "SELECT identity_hash FROM room_master_table WHERE id = 42",
                [],
                |r| r.get(0),
            )?;
            assert_eq!(ver, 2);
            assert_eq!(hash, ROOM_IDENTITY_HASH);
            Ok(())
        })
        .unwrap();

        let p = db.get_provider("p-crash").unwrap().unwrap();
        assert_eq!(p.protocol_config, r#"{"sendStreamOptions":false}"#);
    }

    #[test]
    fn provider_protocol_config_roundtrips_and_parses_forward_compatible_unknown_keys() {
        let db = MioDb::open_in_memory().unwrap();
        let raw_cfg = r#"{"futureFlag2027": true, "sendStreamOptions": false}"#;
        db.upsert_provider(&mio_model::Provider {
            id: "p-fwd".into(),
            name: "ForwardCompat".into(),
            provider_type: mio_model::ProviderType::GeminiInteractions,
            base_url: "https://generativelanguage.googleapis.com/v1".into(),
            api_key: "sk-gi".into(),
            path: String::new(),
            enabled: true,
            kind: mio_model::ProviderKind::Model,
            thinking_passback: true,
            protocol_config: raw_cfg.to_string(),
        })
        .unwrap();

        let loaded = db.get_provider("p-fwd").unwrap().unwrap();
        assert_eq!(loaded.provider_type, mio_model::ProviderType::GeminiInteractions);
        assert_eq!(loaded.protocol_config, raw_cfg);

        let listed = db.list_providers().unwrap();
        assert_eq!(listed.len(), 1);
        assert_eq!(listed[0].protocol_config, raw_cfg);

        let patch = mio_model::parse_stored_dialect_patch(&loaded.protocol_config);
        assert_eq!(patch.send_stream_options, Some(false));
        let (patch2, unknowns) =
            mio_model::parse_stored_dialect_patch_with_unknowns(&loaded.protocol_config);
        assert_eq!(patch2, patch);
        assert_eq!(unknowns, vec!["futureFlag2027".to_string()]);
    }

    #[test]
    fn higher_schema_version_database_is_not_downgraded_or_overwritten() {
        let tmp = TempDirGuard::new("mio_future_v99");
        let db_path = tmp.0.join("mio.db");
        {
            let conn = Connection::open(&db_path).unwrap();
            conn.execute_batch(
                "CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT);
                 INSERT INTO room_master_table (id, identity_hash) VALUES (42, 'future_v99_hash');
                 PRAGMA user_version = 99;",
            )
            .unwrap();
        }

        let db = MioDb::open(&db_path).unwrap();
        db.with_conn(|c| {
            let ver: i32 = c.query_row("PRAGMA user_version", [], |r| r.get(0))?;
            let hash: String = c.query_row(
                "SELECT identity_hash FROM room_master_table WHERE id = 42",
                [],
                |r| r.get(0),
            )?;
            assert_eq!(ver, 99, "must never downgrade user_version > ROOM_SCHEMA_VERSION");
            assert_eq!(hash, "future_v99_hash", "must never overwrite future identity_hash");
            Ok(())
        })
        .unwrap();
    }
}
