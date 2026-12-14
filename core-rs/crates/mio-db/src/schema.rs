use crate::DbError;
use rusqlite::Connection;

/// 与 JVM Room `MioDatabase` v1 精确对齐的 Schema 版本与身份校验哈希。
pub const ROOM_SCHEMA_VERSION: i32 = 1;
pub const ROOM_IDENTITY_HASH: &str = "27d37e7596f1bcbfebbba75182f9e1e6";

pub fn apply_pragmas(conn: &Connection) -> Result<(), DbError> {
    conn.execute_batch(
        "PRAGMA journal_mode = WAL;
         PRAGMA synchronous = NORMAL;
         PRAGMA foreign_keys = ON;
         PRAGMA busy_timeout = 5000;",
    )?;
    Ok(())
}

/// 严格按 Room `MioDatabase` v1（`schemas/com.mine.mio.core.database.db.MioDatabase/1.json`）
/// 精确建表、建索引并写入 `room_master_table` 与 `user_version = 1`，保证 Rust 与 JVM/Android
/// 对同一份 `mio.db` 100% 互通无损。
pub fn ensure_core_schema(conn: &Connection) -> Result<(), DbError> {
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

    let version: i32 = conn.query_row("PRAGMA user_version", [], |r| r.get(0))?;
    if version == 0 {
        conn.execute(
            "INSERT OR REPLACE INTO room_master_table (id, identity_hash) VALUES (42, ?1)",
            [ROOM_IDENTITY_HASH],
        )?;
        conn.execute_batch(&format!("PRAGMA user_version = {ROOM_SCHEMA_VERSION};"))?;
    }
    // 幂等修复旧版 Rust 误写入 agent_config 的空对象占位（'{}'），恢复为 JVM 约定的 NULL 语义
    let _ = conn.execute(
        "UPDATE agent_config
         SET baseline_json = NULL, baseline_source_json = NULL
         WHERE baseline_json = '{}' AND (baseline_source_json IS NULL OR baseline_source_json = '{}')",
        [],
    );
    let _ = conn.execute(
        "UPDATE agent_config
         SET baseline_json = NULL
         WHERE scope = 'AUTOMATION' AND baseline_source_json IS NULL",
        [],
    );
    Ok(())
}
