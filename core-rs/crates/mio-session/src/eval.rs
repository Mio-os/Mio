//! 离线会话轨迹回放与评测引擎（`mio-session::eval`）：
//! 扫描 `<data_dir>/session_logs/*.jsonl`（以及可选 `snapshots/`），
//! 量化统计回合完成率、工具成功率、单工具耗时与失败分布、死循环熔断次数、代码快照次数及 Token/缓存指标，
//! 并支持导出标准回放用例 JSON 与 CI 回归门禁校验。

use crate::PromptSnapshotStore;
use mio_model::SessionEvent;
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;
use std::fs::{self, File};
use std::io::BufReader;
use std::path::{Path, PathBuf};

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ToolEvalStats {
    pub calls: usize,
    pub successes: usize,
    pub failures: usize,
    pub total_duration_ms: u64,
    pub avg_duration_ms: f64,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct EvalSummary {
    pub sessions_scanned: usize,
    pub events_scanned: usize,
    pub turns_started: usize,
    pub turns_completed: usize,
    pub turns_doom_loop_tripped: usize,
    pub turns_failed: usize,
    pub doom_loop_nudges: usize,
    pub doom_loop_breaks: usize,
    pub checkpoints_captured: usize,
    pub prompt_snapshots: usize,
    pub total_tool_calls: usize,
    pub tool_successes: usize,
    pub tool_failures: usize,
    pub tool_success_rate: f64,
    pub avg_turn_duration_ms: f64,
    pub avg_tool_duration_ms: f64,
    pub per_tool: BTreeMap<String, ToolEvalStats>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct EvalCaseExport {
    pub session_id: String,
    pub event_count: usize,
    pub summary: EvalSummary,
    pub events: Vec<SessionEvent>,
    #[serde(default, skip_serializing_if = "BTreeMap::is_empty")]
    pub prompt_snapshots: BTreeMap<String, String>,
}

#[derive(Debug, Clone, Default)]
pub struct EvalThresholds {
    pub min_tool_success_rate: Option<f64>,
    pub max_doom_loop_breaks: Option<usize>,
    pub max_turn_failures: Option<usize>,
}

/// 定位会话轨迹目录（兼容直接传 `<data_dir>` 或 `<data_dir>/session_logs`）。
pub fn resolve_logs_dir(base: &Path) -> PathBuf {
    let sub = base.join("session_logs");
    if sub.is_dir() {
        sub
    } else {
        base.to_path_buf()
    }
}

/// 读取指定会话的全部轨迹事件（含历史轮转分片 `<id>.<n>.jsonl` 按 seq 升序拼接）。
pub fn load_session_events(base: &Path, session_id: &str) -> Result<Vec<SessionEvent>, String> {
    let safe_id = crate::jsonl_log::sanitize_session_id(session_id)
        .ok_or_else(|| format!("非法的会话 ID：{session_id}"))?;
    let logs_dir = resolve_logs_dir(base);
    if !logs_dir.is_dir() {
        return Err(format!("轨迹目录不存在：{}", logs_dir.display()));
    }
    let prefix = format!("{safe_id}.");
    let exact = format!("{safe_id}.jsonl");
    let mut files: Vec<PathBuf> = fs::read_dir(&logs_dir)
        .map_err(|e| format!("读取轨迹目录失败：{e}"))?
        .flatten()
        .map(|e| e.path())
        .filter(|p| {
            let Some(name) = p.file_name().and_then(|s| s.to_str()) else {
                return false;
            };
            if name == exact {
                return true;
            }
            name.strip_prefix(&prefix)
                .and_then(|rest| rest.strip_suffix(".jsonl"))
                .is_some_and(|num| !num.is_empty() && num.parse::<u64>().is_ok())
        })
        .collect();
    files.sort();
    let mut events = Vec::new();
    for path in files {
        parse_jsonl_file(&path, &mut events)?;
    }
    events.sort_by_key(|e| (e.seq, e.ts));
    Ok(events)
}

/// 汇总全量或单会话的离线评测指标。
pub fn evaluate_data_dir(
    data_dir: &Path,
    session_filter: Option<&str>,
) -> Result<EvalSummary, String> {
    let logs_dir = resolve_logs_dir(data_dir);
    if !logs_dir.is_dir() {
        return Ok(EvalSummary::default());
    }
    let mut all_events = Vec::new();
    let mut sessions = std::collections::BTreeSet::new();

    if let Some(sid) = session_filter {
        let evs = load_session_events(data_dir, sid)?;
        if !evs.is_empty() {
            sessions.insert(sid.to_string());
        }
        all_events.extend(evs);
    } else {
        let mut files: Vec<PathBuf> = fs::read_dir(&logs_dir)
            .map_err(|e| format!("读取轨迹目录失败：{e}"))?
            .flatten()
            .map(|e| e.path())
            .filter(|p| p.extension().and_then(|s| s.to_str()) == Some("jsonl"))
            .collect();
        files.sort();
        for path in files {
            let before = all_events.len();
            parse_jsonl_file(&path, &mut all_events)?;
            for ev in &all_events[before..] {
                sessions.insert(ev.session_id.clone());
            }
        }
    }

    Ok(score_events(sessions.len(), &all_events))
}

/// 导出单个会话的离线回放用例（包含事件流与去重 Prompt 快照原文）。
pub fn export_session_case(data_dir: &Path, session_id: &str) -> Result<EvalCaseExport, String> {
    let events = load_session_events(data_dir, session_id)?;
    let summary = score_events(usize::from(!events.is_empty()), &events);
    let logs_dir = resolve_logs_dir(data_dir);
    let snap_store = PromptSnapshotStore::open(&logs_dir);
    let fallback_store = (logs_dir != data_dir).then(|| PromptSnapshotStore::open(data_dir));
    let mut snapshots = BTreeMap::new();
    for ev in &events {
        if ev.event_type == "prompt/assembled" {
            let hash = ev
                .payload
                .get("snapshotHash")
                .or_else(|| ev.payload.get("hash"))
                .and_then(|v| v.as_str());
            if let Some(hash) = hash {
                if !snapshots.contains_key(hash) {
                    if let Some(raw) = snap_store
                        .get(hash)
                        .or_else(|| fallback_store.as_ref().and_then(|s| s.get(hash)))
                    {
                        snapshots.insert(hash.to_string(), raw);
                    }
                }
            }
        }
    }
    Ok(EvalCaseExport {
        session_id: session_id.to_string(),
        event_count: events.len(),
        summary,
        events,
        prompt_snapshots: snapshots,
    })
}

/// 校验离线评测结果是否满足回归门禁；不满足时返回失败原因列表。
pub fn check_thresholds(summary: &EvalSummary, th: &EvalThresholds) -> Vec<String> {
    let mut violations = Vec::new();
    if let Some(min_rate) = th.min_tool_success_rate {
        if summary.total_tool_calls > 0 && summary.tool_success_rate < min_rate {
            violations.push(format!(
                "工具成功率 {:.2}% 低于门禁阈值 {:.2}%",
                summary.tool_success_rate * 100.0,
                min_rate * 100.0
            ));
        }
    }
    if let Some(max_breaks) = th.max_doom_loop_breaks {
        if summary.doom_loop_breaks > max_breaks {
            violations.push(format!(
                "死循环熔断次数 {} 超过上限 {}",
                summary.doom_loop_breaks, max_breaks
            ));
        }
    }
    if let Some(max_fail) = th.max_turn_failures {
        if summary.turns_failed > max_fail {
            violations.push(format!(
                "失败回合数 {} 超过上限 {}",
                summary.turns_failed, max_fail
            ));
        }
    }
    violations
}

pub fn score_events(sessions_scanned: usize, events: &[SessionEvent]) -> EvalSummary {
    let mut summary = EvalSummary {
        sessions_scanned,
        events_scanned: events.len(),
        ..EvalSummary::default()
    };
    let mut total_turn_dur_ms: u64 = 0;
    let mut turn_dur_count: usize = 0;
    let mut total_tool_dur_ms: u64 = 0;

    for ev in events {
        match ev.event_type.as_str() {
            "turn/start" => summary.turns_started += 1,
            "turn/end" => {
                let reason = ev
                    .payload
                    .get("reason")
                    .and_then(|v| v.as_str())
                    .unwrap_or("completed");
                match reason {
                    "doom_loop_tripped" => summary.turns_doom_loop_tripped += 1,
                    "failed" | "error" => summary.turns_failed += 1,
                    _ => summary.turns_completed += 1,
                }
                if let Some(ms) = ev.payload.get("durationMs").and_then(|v| v.as_u64()) {
                    total_turn_dur_ms += ms;
                    turn_dur_count += 1;
                }
            }
            "turn/error" => summary.turns_failed += 1,
            "turn/doom_loop" => {
                let action = ev
                    .payload
                    .get("action")
                    .and_then(|v| v.as_str())
                    .unwrap_or("break");
                if action == "nudge" {
                    summary.doom_loop_nudges += 1;
                } else {
                    summary.doom_loop_breaks += 1;
                }
            }
            "workspace/checkpoint" => summary.checkpoints_captured += 1,
            "prompt/assembled" => summary.prompt_snapshots += 1,
            "tool/result" => {
                let name = ev
                    .payload
                    .get("name")
                    .and_then(|v| v.as_str())
                    .unwrap_or("unknown")
                    .to_string();
                let is_error = ev
                    .payload
                    .get("isError")
                    .and_then(|v| v.as_bool())
                    .unwrap_or(false);
                let dur = ev
                    .payload
                    .get("durationMs")
                    .and_then(|v| v.as_u64())
                    .unwrap_or(0);
                summary.total_tool_calls += 1;
                total_tool_dur_ms += dur;
                let entry = summary.per_tool.entry(name).or_default();
                entry.calls += 1;
                entry.total_duration_ms += dur;
                if is_error {
                    summary.tool_failures += 1;
                    entry.failures += 1;
                } else {
                    summary.tool_successes += 1;
                    entry.successes += 1;
                }
            }
            _ => {}
        }
    }

    if summary.total_tool_calls > 0 {
        summary.tool_success_rate =
            summary.tool_successes as f64 / summary.total_tool_calls as f64;
        summary.avg_tool_duration_ms =
            total_tool_dur_ms as f64 / summary.total_tool_calls as f64;
    } else {
        summary.tool_success_rate = 1.0;
    }
    if turn_dur_count > 0 {
        summary.avg_turn_duration_ms = total_turn_dur_ms as f64 / turn_dur_count as f64;
    }
    for stat in summary.per_tool.values_mut() {
        if stat.calls > 0 {
            stat.avg_duration_ms = stat.total_duration_ms as f64 / stat.calls as f64;
        }
    }
    summary
}

fn parse_jsonl_file(path: &Path, out: &mut Vec<SessionEvent>) -> Result<(), String> {
    let file = File::open(path).map_err(|e| format!("打开轨迹文件失败（{}）：{e}", path.display()))?;
    let mut reader = BufReader::new(file);
    let mut line_buf = Vec::new();
    while let Some((_, truncated)) = crate::jsonl_log::read_jsonl_line_bounded(
        &mut reader,
        &mut line_buf,
        crate::jsonl_log::MAX_LOG_LINE_BYTES,
    )
    .map_err(|e| format!("读取轨迹文件失败（{}）：{e}", path.display()))?
    {
        if truncated {
            continue;
        }
        let Ok(text) = std::str::from_utf8(&line_buf) else {
            continue;
        };
        let trimmed = text.trim();
        if trimmed.is_empty() {
            continue;
        }
        if let Ok(ev) = serde_json::from_str::<SessionEvent>(trimmed) {
            out.push(ev);
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::JsonlSessionLog;
    use serde_json::json;

    #[test]
    fn eval_scores_real_jsonl_traces_exports_case_and_enforces_thresholds() {
        let root = std::env::temp_dir().join(format!(
            "mio_eval_test_{}",
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        let log = JsonlSessionLog::open(root.join("session_logs"));
        let snaps = PromptSnapshotStore::open(&root);
        let snap = snaps.put(r#"{"messages":[{"role":"user","content":"eval"}]}"#);

        log.append("s-eval", "turn/start", json!({"runId": "r1"}));
        log.append(
            "s-eval",
            "prompt/assembled",
            json!({"runId": "r1", "snapshotHash": snap.hash}),
        );
        log.append("s-eval", "workspace/checkpoint", json!({"checkpointId": "cp1"}));
        log.append(
            "s-eval",
            "tool/result",
            json!({"name": "workenv_read_file", "isError": false, "durationMs": 20}),
        );
        log.append(
            "s-eval",
            "tool/result",
            json!({"name": "workenv_shell", "isError": true, "durationMs": 80}),
        );
        log.append(
            "s-eval",
            "turn/doom_loop",
            json!({"action": "nudge", "reason": "repeat"}),
        );
        log.append(
            "s-eval",
            "turn/doom_loop",
            json!({"action": "break", "reason": "repeat"}),
        );
        log.append(
            "s-eval",
            "turn/end",
            json!({"reason": "doom_loop_tripped", "durationMs": 500}),
        );

        let summary = evaluate_data_dir(&root, None).unwrap();
        assert_eq!(summary.sessions_scanned, 1);
        assert_eq!(summary.turns_started, 1);
        assert_eq!(summary.turns_doom_loop_tripped, 1);
        assert_eq!(summary.doom_loop_nudges, 1);
        assert_eq!(summary.doom_loop_breaks, 1);
        assert_eq!(summary.checkpoints_captured, 1);
        assert_eq!(summary.total_tool_calls, 2);
        assert!((summary.tool_success_rate - 0.5).abs() < 1e-6);
        assert!((summary.avg_tool_duration_ms - 50.0).abs() < 1e-6);

        let exported = export_session_case(&root, "s-eval").unwrap();
        assert_eq!(exported.event_count, 8);
        assert_eq!(exported.prompt_snapshots.len(), 1);

        let violations = check_thresholds(
            &summary,
            &EvalThresholds {
                min_tool_success_rate: Some(0.8),
                max_doom_loop_breaks: Some(0),
                max_turn_failures: Some(0),
            },
        );
        assert_eq!(violations.len(), 2);

        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn load_session_events_matches_only_numeric_rotations_and_rejects_invalid_ids() {
        let root = std::env::temp_dir().join(format!(
            "mio_eval_seg_test_{}",
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        let logs = root.join("session_logs");
        fs::create_dir_all(&logs).unwrap();
        let line_a = serde_json::to_string(&SessionEvent {
            seq: 1,
            ts: 1,
            session_id: "sess".into(),
            event_type: "turn/start".into(),
            payload: json!({}),
        })
        .unwrap();
        let line_rot = serde_json::to_string(&SessionEvent {
            seq: 0,
            ts: 0,
            session_id: "sess".into(),
            event_type: "turn/start".into(),
            payload: json!({}),
        })
        .unwrap();
        let line_other = serde_json::to_string(&SessionEvent {
            seq: 99,
            ts: 99,
            session_id: "sess.other".into(),
            event_type: "turn/error".into(),
            payload: json!({}),
        })
        .unwrap();
        fs::write(logs.join("sess.jsonl"), format!("{line_a}\n")).unwrap();
        fs::write(logs.join("sess.1.jsonl"), format!("{line_rot}\n")).unwrap();
        fs::write(logs.join("sess.other.jsonl"), format!("{line_other}\n")).unwrap();

        let evs = load_session_events(&root, "sess").unwrap();
        assert_eq!(evs.len(), 2);
        assert_eq!(evs[0].seq, 0);
        assert_eq!(evs[1].seq, 1);

        assert!(load_session_events(&root, "../evil").is_err());
        let _ = fs::remove_dir_all(&root);
    }
}
