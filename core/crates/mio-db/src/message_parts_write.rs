use crate::blob_store::MessagePartBlobStore;
use crate::DbError;
use mio_model::ChatMessagePart;
use rusqlite::{params, Connection};

pub(crate) const NATIVE_STATE_WARN_BYTES: usize = 256 * 1024;

pub(crate) fn replace_parts(
    conn: &Connection,
    message_id: &str,
    parts: &[ChatMessagePart],
    blob_store: Option<&MessagePartBlobStore>,
) -> Result<(), DbError> {
    conn.execute(
        "DELETE FROM message_part WHERE message_id = ?1",
        params![message_id],
    )?;
    let store_text = |s: &str| -> Result<String, DbError> {
        match blob_store {
            Some(store) => Ok(store.encode_if_overflow(s)?),
            None => Ok(s.to_string()),
        }
    };
    let mut stmt = conn.prepare(
        "INSERT INTO message_part (id, message_id, type, part_index, content, name, created_at,
                                   finished_at, arguments, folded_from_id, folded_to_id, tool_call_id, signature)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13)",
    )?;
    for (idx, part) in parts.iter().enumerate() {
        let part_id = format!("{message_id}_p{idx}");
        let idx_i64 = idx as i64;
        let row = build_part_row(part, &store_text)?;
        stmt.execute(params![
            part_id,
            message_id,
            row.kind,
            idx_i64,
            row.content,
            row.name,
            row.created_at,
            row.finished_at,
            row.arguments,
            row.folded_from_id,
            row.folded_to_id,
            row.tool_call_id,
            row.signature,
        ])?;
    }
    Ok(())
}

#[derive(Default)]
pub(crate) struct PartRow<'a> {
    pub kind: &'static str,
    pub content: String,
    pub name: Option<&'a str>,
    pub created_at: Option<i64>,
    pub finished_at: Option<i64>,
    pub arguments: Option<&'a str>,
    pub folded_from_id: Option<&'a str>,
    pub folded_to_id: Option<&'a str>,
    pub tool_call_id: Option<&'a str>,
    pub signature: Option<&'a str>,
}

pub(crate) fn build_part_row<'a, F>(
    part: &'a ChatMessagePart,
    store_text: &F,
) -> Result<PartRow<'a>, DbError>
where
    F: Fn(&str) -> Result<String, DbError>,
{
    Ok(match part {
        ChatMessagePart::Thinking {
            content,
            created_at,
            finished_at,
            signature,
        } => PartRow {
            kind: "thinking",
            content: store_text(content)?,
            created_at: (*created_at > 0).then_some(*created_at),
            finished_at: *finished_at,
            signature: signature.as_deref().filter(|s| !s.trim().is_empty()),
            ..Default::default()
        },
        ChatMessagePart::Text { content } => PartRow {
            kind: "text",
            content: store_text(content)?,
            ..Default::default()
        },
        ChatMessagePart::Tool {
            name,
            content,
            arguments,
            tool_call_id,
            thought_signature,
            status,
            job_id,
            ..
        } => PartRow {
            kind: "tool",
            content: store_text(content)?,
            name: Some(name.as_str()),
            arguments: (!arguments.trim().is_empty()).then_some(arguments.as_str()),
            folded_from_id: status.map(mio_model::ToolCallStatus::as_db_str),
            folded_to_id: job_id
                .as_deref()
                .map(str::trim)
                .filter(|s| !s.is_empty()),
            tool_call_id: tool_call_id.as_deref().filter(|s| !s.trim().is_empty()),
            signature: thought_signature
                .as_deref()
                .map(str::trim)
                .filter(|s| !s.is_empty()),
            ..Default::default()
        },
        ChatMessagePart::Image { url } => PartRow {
            kind: "image",
            content: url.clone(),
            ..Default::default()
        },
        ChatMessagePart::Document { url, file_name } => PartRow {
            kind: "document",
            content: url.clone(),
            name: Some(file_name.as_str()),
            ..Default::default()
        },
        ChatMessagePart::Deliverable { path, description } => PartRow {
            kind: "deliverable",
            content: path.clone(),
            name: Some(description.as_str()),
            ..Default::default()
        },
        ChatMessagePart::Summary {
            content,
            folded_from_id,
            folded_to_id,
            created_at,
        } => PartRow {
            kind: "summary",
            content: store_text(content)?,
            created_at: (*created_at > 0).then_some(*created_at),
            folded_from_id: Some(folded_from_id.as_str()),
            folded_to_id: Some(folded_to_id.as_str()),
            ..Default::default()
        },
        ChatMessagePart::WebSearch { report } => {
            let raw = serde_json::to_string(report).unwrap_or_else(|_| "{}".to_string());
            PartRow {
                kind: "web_search",
                content: store_text(&raw)?,
                ..Default::default()
            }
        }
        ChatMessagePart::A2ui { raw } => PartRow {
            kind: "a2ui",
            content: store_text(raw)?,
            ..Default::default()
        },
        ChatMessagePart::McpApp { .. } => {
            // 对齐 JVM MessagePartMapping.kt：去掉多余的 "type" 标签（由 message_part.type 列承载），防止老版本 Kotlin 严格 JSON 崩溃
            let raw = encode_untagged_part_json(part);
            PartRow {
                kind: "mcp_app",
                content: store_text(&raw)?,
                ..Default::default()
            }
        }
        ChatMessagePart::Hook { .. } => {
            let raw = encode_untagged_part_json(part);
            PartRow {
                kind: "hook",
                content: store_text(&raw)?,
                ..Default::default()
            }
        }
        ChatMessagePart::NativeState { .. } => {
            let raw = encode_untagged_part_json(part);
            if raw.len() > NATIVE_STATE_WARN_BYTES {
                tracing::warn!(bytes = raw.len(), "native_state part exceeds 256 KiB");
            }
            PartRow {
                kind: "native_state",
                content: store_text(&raw)?,
                ..Default::default()
            }
        }
    })
}

pub(crate) fn encode_untagged_part_json(part: &ChatMessagePart) -> String {
    match serde_json::to_value(part) {
        Ok(serde_json::Value::Object(mut obj)) => {
            obj.remove("type");
            serde_json::to_string(&obj).unwrap_or_else(|_| "{}".to_string())
        }
        _ => "{}".to_string(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::blob_store::{
        extract_blob_hash, DIR_NAME, OVERFLOW_THRESHOLD_CHARS, SENTINEL_PREFIX,
    };
    use crate::MioDb;
    use mio_model::{ChatSession, SessionType};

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

    fn test_session(id: &str) -> ChatSession {
        ChatSession {
            id: id.into(),
            assistant_id: String::new(),
            title: id.into(),
            model_id: None,
            created_at: 100,
            updated_at: 100,
            pinned: false,
            parent_session_id: None,
            origin_message_id: None,
            config: None,
            session_type: SessionType::Main,
            depth: 0,
            dispatched_by_automation: false,
        }
    }

    #[test]
    fn tool_thought_signature_roundtrips_on_existing_signature_column_and_normalizes_blank() {
        let db = MioDb::open_in_memory().unwrap();
        db.upsert_session(&test_session("s-tool-sig")).unwrap();

        // 零加列校验：message_part 保持精确 13 列，复用既有 signature 列
        let col_count: usize = db
            .with_conn(|c| {
                let mut stmt = c.prepare("PRAGMA table_info(`message_part`)")?;
                let cols: Vec<String> = stmt
                    .query_map([], |r| r.get(1))?
                    .collect::<Result<Vec<_>, _>>()?;
                assert!(cols.iter().any(|col| col == "signature"));
                Ok(cols.len())
            })
            .unwrap();
        assert_eq!(col_count, 13);

        let parts = vec![
            ChatMessagePart::Tool {
                name: "read_file".into(),
                content: "ok".into(),
                arguments: r#"{"path":"a.rs"}"#.into(),
                running: false,
                tool_call_id: Some("call_1".into()),
                thought_signature: Some("  sig-gemini-42  ".into()),
                status: Some(mio_model::ToolCallStatus::Succeeded),
                job_id: None,
            },
            ChatMessagePart::Tool {
                name: "list_files".into(),
                content: "done".into(),
                arguments: "{}".into(),
                running: false,
                tool_call_id: Some("call_2".into()),
                thought_signature: Some("   \t\n ".into()),
                status: Some(mio_model::ToolCallStatus::Interrupted),
                job_id: None,
            },
            ChatMessagePart::Tool {
                name: "search".into(),
                content: "hits".into(),
                arguments: "{}".into(),
                running: true,
                tool_call_id: Some("call_3".into()),
                thought_signature: None,
                status: Some(mio_model::ToolCallStatus::Backgrounded),
                job_id: Some("job_bg_1".into()),
            },
        ];

        db.save_assistant_reply("s-tool-sig", "m-sig", &parts, None, 100, Some(200), None, "")
            .unwrap();

        let raw_sigs: Vec<Option<String>> = db
            .with_conn(|c| {
                let mut stmt = c.prepare(
                    "SELECT signature FROM message_part WHERE message_id = 'm-sig' ORDER BY part_index ASC",
                )?;
                let rows = stmt
                    .query_map([], |r| r.get(0))?
                    .collect::<Result<Vec<_>, _>>()?;
                Ok(rows)
            })
            .unwrap();
        assert_eq!(
            raw_sigs,
            vec![Some("sig-gemini-42".to_string()), None, None]
        );

        let loaded = db.get_message("m-sig").unwrap().unwrap();
        let loaded_sigs: Vec<Option<String>> = loaded
            .parts
            .into_iter()
            .map(|p| match p {
                ChatMessagePart::Tool {
                    thought_signature, ..
                } => thought_signature,
                other => panic!("unexpected part: {other:?}"),
            })
            .collect();
        assert_eq!(
            loaded_sigs,
            vec![Some("sig-gemini-42".to_string()), None, None]
        );
    }

    #[test]
    fn native_state_roundtrips_with_special_chars_and_optional_block_order() {
        let db = MioDb::open_in_memory().unwrap();
        db.upsert_session(&test_session("s-ns")).unwrap();

        let state_with_order = ChatMessagePart::NativeState {
            protocol: "claude".into(),
            origin_provider_id: "12:p|1\"a\n中文@https://api.anthropic.com/v1".into(),
            origin_model_id: "claude|opus\"4\n6".into(),
            payload: serde_json::json!({
                "type": "thinking",
                "thinking": "",
                "signature": "sig|\"\\\n🚀"
            }),
            block_order: Some(vec!["native".into(), "text".into(), "tool".into()]),
        };
        let state_no_order = ChatMessagePart::NativeState {
            protocol: "openai_responses".into(),
            origin_provider_id: String::new(),
            origin_model_id: "gpt-5.4".into(),
            payload: serde_json::json!({
                "type": "reasoning",
                "encrypted_content": "enc_abc_123"
            }),
            block_order: None,
        };

        db.save_assistant_reply(
            "s-ns",
            "m-ns",
            &[state_with_order.clone(), state_no_order.clone()],
            None,
            100,
            Some(200),
            None,
            "",
        )
        .unwrap();

        // 1. SQLite content 为无顶层 "type" 的扁平 JSON，但 payload 内部 "type" 完好保留，且 preview 为空
        let (preview, rows): (String, Vec<(String, String)>) = db
            .with_conn(|c| {
                let preview: String =
                    c.query_row("SELECT preview FROM message WHERE id = 'm-ns'", [], |r| {
                        r.get(0)
                    })?;
                let mut stmt = c.prepare(
                    "SELECT type, content FROM message_part WHERE message_id = 'm-ns' ORDER BY part_index ASC",
                )?;
                let rows = stmt
                    .query_map([], |r| Ok((r.get(0)?, r.get(1)?)))?
                    .collect::<Result<Vec<_>, _>>()?;
                Ok((preview, rows))
            })
            .unwrap();
        assert_eq!(preview, "");
        assert_eq!(rows.len(), 2);
        assert_eq!(rows[0].0, "native_state");
        let parsed0: serde_json::Value = serde_json::from_str(&rows[0].1).unwrap();
        assert!(parsed0.get("type").is_none(), "top-level type must be stripped");
        assert_eq!(parsed0["payload"]["type"], "thinking");

        // 2. get_timeline / get_message 均无损还原
        let tl = db.get_timeline("s-ns").unwrap();
        assert_eq!(
            tl.messages[0].parts,
            vec![state_with_order.clone(), state_no_order.clone()]
        );

        // 3. branch_session 完整复制 native_state 与 signature
        let branched_sid = db.branch_session("s-ns").unwrap().unwrap();
        let branched_tl = db.get_timeline(&branched_sid).unwrap();
        assert_eq!(
            branched_tl.messages[0].parts,
            vec![state_with_order.clone(), state_no_order.clone()]
        );

        // 4. 兼容带顶层 "type": "native_state" 标签的历史/跨端行
        db.with_conn(|c| {
            c.execute(
                "INSERT INTO message (id, session_id, role, slot_id, slot_order, version_index, is_selected, preview, created_at)
                 VALUES ('m-tagged', 's-ns', 'Assistant', 'm-tagged', 999, 0, 1, '', 300)",
                [],
            )?;
            c.execute(
                "INSERT INTO message_part (id, message_id, type, part_index, content)
                 VALUES ('p-tagged', 'm-tagged', 'native_state', 0, ?1)",
                params![serde_json::to_string(&state_with_order).unwrap()],
            )?;
            Ok(())
        })
        .unwrap();
        let tagged = db.get_message("m-tagged").unwrap().unwrap();
        assert_eq!(tagged.parts, vec![state_with_order]);
    }

    #[test]
    fn native_state_overflow_offloads_to_blob_store_warns_above_256kib_and_degrades_on_missing_blob()
    {
        // 先声明 guard 再打开 MioDb，确保 drop 顺序先关 SQLite 连接再删目录（Windows WAL 安全）
        let guard = TempDirGuard::new("mio_native_state_blob");
        let db_path = guard.0.join("databases").join("mio.db");
        let db = MioDb::open(&db_path).unwrap();
        db.upsert_session(&test_session("s-blob")).unwrap();

        // 正例 1：> 131_072 字符自动触发 MessagePartBlobStore 哨兵落盘并无损水合读回
        let over_131k = "e".repeat(OVERFLOW_THRESHOLD_CHARS + 8_000);
        let state_140k = ChatMessagePart::NativeState {
            protocol: "openai_responses".into(),
            origin_provider_id: "2:p1@https://api.openai.com/v1".into(),
            origin_model_id: "gpt-5.4".into(),
            payload: serde_json::json!({
                "type": "reasoning",
                "encrypted_content": over_131k
            }),
            block_order: None,
        };
        let visible = ChatMessagePart::Text {
            content: "可见正文".into(),
        };
        db.save_assistant_reply(
            "s-blob",
            "m-140k",
            &[visible.clone(), state_140k.clone()],
            None,
            100,
            Some(200),
            None,
            "",
        )
        .unwrap();

        let stored_140k: String = db
            .with_conn(|c| {
                c.query_row(
                    "SELECT content FROM message_part WHERE message_id = 'm-140k' AND type = 'native_state'",
                    [],
                    |r| r.get(0),
                )
                .map_err(Into::into)
            })
            .unwrap();
        assert!(
            stored_140k.starts_with(SENTINEL_PREFIX),
            "expected blob sentinel, got prefix: {}",
            stored_140k.chars().take(64).collect::<String>()
        );
        let hash_140k = extract_blob_hash(&stored_140k).expect("valid sha256 blob hash");
        let blob_file = guard.0.join(DIR_NAME).join(format!("{hash_140k}.utf8"));
        assert!(blob_file.is_file(), "blob file must exist on disk");

        let hydrated_140k = db.get_message("m-140k").unwrap().unwrap();
        assert_eq!(hydrated_140k.parts, vec![visible.clone(), state_140k]);

        // 正例 2：> 256 KiB 触发告警阈值分支，但仍正常经 BlobStore 落盘与无损回读
        let over_256k = "x".repeat(NATIVE_STATE_WARN_BYTES + 16_384);
        let state_272k = ChatMessagePart::NativeState {
            protocol: "claude".into(),
            origin_provider_id: "2:p2@https://api.anthropic.com/v1".into(),
            origin_model_id: "claude-opus-4-6".into(),
            payload: serde_json::json!({
                "type": "redacted_thinking",
                "data": over_256k
            }),
            block_order: Some(vec!["native".into()]),
        };
        assert!(encode_untagged_part_json(&state_272k).len() > NATIVE_STATE_WARN_BYTES);
        db.save_assistant_reply(
            "s-blob",
            "m-272k",
            std::slice::from_ref(&state_272k),
            None,
            300,
            Some(400),
            None,
            "",
        )
        .unwrap();
        let hydrated_272k = db.get_message("m-272k").unwrap().unwrap();
        assert_eq!(hydrated_272k.parts, vec![state_272k]);

        // 反例 1：Blob 文件丢失导致回退到截断预览时，native_state 干净降级为 None，绝不 panic 且保留可见正文
        std::fs::remove_file(&blob_file).unwrap();
        let degraded = db.get_message("m-140k").unwrap().unwrap();
        assert_eq!(degraded.parts, vec![visible]);

        // 反例 2：损坏 JSON 或缺必填字段的 native_state 行同样干净降级为 None
        db.with_conn(|c| {
            c.execute(
                "INSERT INTO message (id, session_id, role, slot_id, slot_order, version_index, is_selected, preview, created_at)
                 VALUES ('m-corrupt', 's-blob', 'Assistant', 'm-corrupt', 500, 0, 1, '', 500)",
                [],
            )?;
            c.execute(
                "INSERT INTO message_part (id, message_id, type, part_index, content)
                 VALUES ('p-c1', 'm-corrupt', 'native_state', 0, '{corrupt'),
                        ('p-c2', 'm-corrupt', 'native_state', 1, '{\"missing\":\"fields\"}'),
                        ('p-c3', 'm-corrupt', 'text', 2, 'survived')",
                [],
            )?;
            Ok(())
        })
        .unwrap();
        let corrupt_msg = db.get_message("m-corrupt").unwrap().unwrap();
        assert_eq!(
            corrupt_msg.parts,
            vec![ChatMessagePart::Text {
                content: "survived".into()
            }]
        );
    }
}
