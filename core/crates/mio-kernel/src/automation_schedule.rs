//! 自动化任务 Cron 解析、时区偏移、下次触发时间计算与绑定覆盖字段同步辅助模块。

use chrono::{
    Datelike, Duration as ChronoDuration, FixedOffset, Local, LocalResult, NaiveDateTime,
    TimeZone, Timelike,
};
use chrono_tz::Tz as IanaTz;
use mio_model::{AutomationTask, AutomationTrigger};
use std::collections::BTreeSet;

/// 纯 Rust 5 段 Unix Cron 解析器（分/时/日/月/周，支持 `*`、`*/n`、`a-b`、`a-b/n`、逗号列表）。
#[derive(Debug, Clone)]
pub struct CronExpr {
    minutes: BTreeSet<u32>,
    hours: BTreeSet<u32>,
    days: BTreeSet<u32>,
    months: BTreeSet<u32>,
    weekdays: BTreeSet<u32>,
    either_day: bool,
}

impl CronExpr {
    pub fn parse(expr: &str) -> Result<Self, String> {
        let parts: Vec<&str> = expr.split_whitespace().collect();
        if parts.len() != 5 {
            return Err(format!("Cron 表达式必须是 5 段（分 时 日 月 周）：{expr}"));
        }
        Ok(Self {
            minutes: parse_field(parts[0], 0, 59)?,
            hours: parse_field(parts[1], 0, 23)?,
            days: parse_field(parts[2], 1, 31)?,
            months: parse_field(parts[3], 1, 12)?,
            weekdays: parse_field(parts[4], 0, 7)?,
            either_day: !parts[2].starts_with('*') && !parts[4].starts_with('*'),
        })
    }

    pub fn next_match_ms(&self, from_ms: i64) -> Option<i64> {
        self.next_match_ms_in_zone(from_ms, "")
    }

    pub fn next_match_ms_in_zone(&self, from_ms: i64, zone: &str) -> Option<i64> {
        let trimmed = zone.trim();
        // 1. 优先精确解析 IANA 时区数据库（完整支持全球夏令时春季跳变与秋季回拨）
        if !trimmed.is_empty() && !trimmed.eq_ignore_ascii_case("local") {
            if let Ok(iana) = trimmed.parse::<IanaTz>() {
                return self.next_match_with_tz(from_ms, iana);
            }
        }
        // 2. 兼容固定偏移格式（UTC / +08:00 / UTC-5 等）
        if let Some(offset) = parse_zone_offset(trimmed) {
            return self.next_match_with_tz(from_ms, offset);
        }
        // 3. 回落本机系统时区
        self.next_match_with_tz(from_ms, Local)
    }

    /// 在目标时区的墙钟 `NaiveDateTime` 上安全步进匹配 Cron，
    /// 正确跨越 DST 春季不存在时刻（`LocalResult::None`）并在秋季重叠时刻（`LocalResult::Ambiguous`）按先后取首个 > `from_ms` 的时刻。
    /// 日历地平线与 Kotlin `CronExpression` 对齐为 8 年（覆盖跨世纪非闰年 2096→2104），并避免 2 月 30 日等非法日期空转数千年。
    fn next_match_with_tz<Tz: TimeZone>(&self, from_ms: i64, tz: Tz) -> Option<i64> {
        let base_utc = chrono::DateTime::from_timestamp_millis(from_ms)?;
        let base_local = base_utc.with_timezone(&tz).naive_local();
        let mut cursor: NaiveDateTime =
            base_local.with_second(0)?.with_nanosecond(0)? + ChronoDuration::minutes(1);
        let max_date = base_local.date() + ChronoDuration::days(8 * 366 + 2);

        while cursor.date() <= max_date {
            if !self.months.contains(&cursor.month()) {
                let next_day = cursor.date().succ_opt()?;
                cursor = next_day.and_hms_opt(0, 0, 0)?;
                continue;
            }
            if !self.matches_day_naive(&cursor) {
                let next_day = cursor.date().succ_opt()?;
                cursor = next_day.and_hms_opt(0, 0, 0)?;
                continue;
            }
            if !self.hours.contains(&cursor.hour()) {
                cursor += ChronoDuration::hours(1);
                cursor = cursor.with_minute(0)?;
                continue;
            }
            if self.minutes.contains(&cursor.minute()) {
                let resolved_ms = match tz.from_local_datetime(&cursor) {
                    LocalResult::Single(dt) => Some(dt.timestamp_millis()),
                    LocalResult::Ambiguous(early, late) => {
                        let e_ms = early.timestamp_millis();
                        if e_ms > from_ms {
                            Some(e_ms)
                        } else {
                            Some(late.timestamp_millis())
                        }
                    }
                    LocalResult::None => None,
                };
                if let Some(ts) = resolved_ms.filter(|&t| t > from_ms) {
                    return Some(ts);
                }
            }
            cursor += ChronoDuration::minutes(1);
        }
        None
    }

    fn matches_day_naive(&self, dt: &NaiveDateTime) -> bool {
        let dom = self.days.contains(&dt.day());
        let dow_num = dt.weekday().num_days_from_sunday();
        let dow =
            self.weekdays.contains(&dow_num) || (dow_num == 0 && self.weekdays.contains(&7));
        if self.either_day {
            dom || dow
        } else {
            dom && dow
        }
    }
}

fn parse_field(raw: &str, min: u32, max: u32) -> Result<BTreeSet<u32>, String> {
    let mut set = BTreeSet::new();
    for segment in raw.split(',') {
        let seg = segment.trim();
        let (range_part, step) = match seg.split_once('/') {
            Some((lhs, rhs)) => {
                let s: u32 = rhs
                    .parse()
                    .ok()
                    .filter(|&v| v > 0)
                    .ok_or_else(|| format!("非法 Cron 步长：{seg}"))?;
                (lhs, s)
            }
            None => (seg, 1),
        };
        let (start, end) = if range_part == "*" {
            (min, max)
        } else if let Some((a, b)) = range_part.split_once('-') {
            let sa: u32 = a.parse().map_err(|_| format!("非法 Cron 起始值：{seg}"))?;
            let eb: u32 = b.parse().map_err(|_| format!("非法 Cron 结束值：{seg}"))?;
            (sa, eb)
        } else {
            let v: u32 = range_part
                .parse()
                .map_err(|_| format!("非法 Cron 数值：{seg}"))?;
            if seg.contains('/') {
                (v, max)
            } else {
                (v, v)
            }
        };
        if start < min || end > max || start > end {
            return Err(format!("Cron 值越界 [{min}..{max}]：{seg}"));
        }
        let mut cur = start;
        while cur <= end {
            set.insert(cur);
            match cur.checked_add(step) {
                Some(next) => cur = next,
                None => break,
            }
        }
    }
    if set.is_empty() {
        return Err(format!("Cron 字段为空：{raw}"));
    }
    Ok(set)
}

pub(crate) fn validate_zone(zone: &str) -> Result<(), String> {
    let trimmed = zone.trim();
    if trimmed.is_empty() || trimmed.eq_ignore_ascii_case("local") {
        return Ok(());
    }
    if trimmed.parse::<IanaTz>().is_ok() || parse_zone_offset(trimmed).is_some() {
        return Ok(());
    }
    Err(format!("无效的时区标识：{trimmed}"))
}

pub(crate) fn compute_next_fire(task: &AutomationTask, from_ms: i64) -> Result<Option<i64>, String> {
    let mut earliest: Option<i64> = None;
    for trigger in &task.triggers {
        let cand = match trigger {
            AutomationTrigger::At { instant } => (*instant > from_ms).then_some(*instant),
            AutomationTrigger::After { delay_seconds } => {
                if *delay_seconds <= 0 {
                    return Err(format!(
                        "After 触发器的 delay_seconds 必须 > 0（当前：{}）",
                        delay_seconds
                    ));
                }
                Some(from_ms.saturating_add(delay_seconds.saturating_mul(1000)))
            }
            AutomationTrigger::Every { interval_seconds } => {
                if *interval_seconds <= 0 {
                    return Err(format!(
                        "Every 触发器的 interval_seconds 必须 > 0（当前：{}）",
                        interval_seconds
                    ));
                }
                Some(from_ms.saturating_add(interval_seconds.saturating_mul(1000)))
            }
            AutomationTrigger::Cron { expression, zone } => {
                validate_zone(zone)?;
                let expr = CronExpr::parse(expression)?;
                expr.next_match_ms_in_zone(from_ms, zone)
            }
            AutomationTrigger::Daily { time, zone } => {
                validate_zone(zone)?;
                let (h, m) = parse_hh_mm(time)
                    .ok_or_else(|| format!("非法 Daily 时间格式（需 HH:MM）：{time}"))?;
                let expr = CronExpr::parse(&format!("{m} {h} * * *"))?;
                expr.next_match_ms_in_zone(from_ms, zone)
            }
            AutomationTrigger::Weekly {
                time,
                weekdays,
                zone,
            } => {
                validate_zone(zone)?;
                let (h, m) = parse_hh_mm(time)
                    .ok_or_else(|| format!("非法 Weekly 时间格式（需 HH:MM）：{time}"))?;
                if weekdays.is_empty() {
                    return Err("Weekly 触发器必须至少指定一个星期（1..=7）".to_string());
                }
                for d in weekdays {
                    if !(1..=7).contains(d) {
                        return Err(format!("非法 Weekly 星期值（需 1..=7）：{d}"));
                    }
                }
                // ISO 1=Mon..7=Sun -> Vixie 0=Sun..6=Sat
                let days: Vec<String> = weekdays.iter().map(|d| (d % 7).to_string()).collect();
                let expr = CronExpr::parse(&format!("{m} {h} * * {}", days.join(",")))?;
                expr.next_match_ms_in_zone(from_ms, zone)
            }
            AutomationTrigger::Rounds { .. } => None,
        };
        if let Some(ts) = cand {
            earliest = Some(earliest.map_or(ts, |e| e.min(ts)));
        }
    }
    if !task.enabled {
        return Ok(None);
    }
    Ok(earliest)
}

pub(crate) fn parse_zone_offset(raw: &str) -> Option<FixedOffset> {
    let t = raw.trim();
    if t.is_empty() || t.eq_ignore_ascii_case("local") {
        return None;
    }
    if matches!(
        t.to_ascii_uppercase().as_str(),
        "UTC" | "GMT" | "Z" | "ETC/UTC"
    ) {
        return FixedOffset::east_opt(0);
    }
    let normalized = t
        .strip_prefix("UTC")
        .or_else(|| t.strip_prefix("GMT"))
        .or_else(|| t.strip_prefix("utc"))
        .or_else(|| t.strip_prefix("gmt"))
        .unwrap_or(t)
        .trim();
    if let Some(sign) = normalized
        .bytes()
        .next()
        .filter(|&b| b == b'+' || b == b'-')
    {
        let rest = &normalized[1..];
        let (h_str, m_str) = rest.split_once(':').unwrap_or((rest, "0"));
        if let (Ok(h), Ok(m)) = (h_str.parse::<i32>(), m_str.parse::<i32>()) {
            if h <= 14 && m < 60 {
                let secs = h * 3600 + m * 60;
                return if sign == b'+' {
                    FixedOffset::east_opt(secs)
                } else {
                    FixedOffset::west_opt(secs)
                };
            }
        }
    }
    // 常用 IANA 时区标准偏移映射（零重依赖）
    let hours: Option<i32> = match t {
        "Asia/Shanghai" | "Asia/Chongqing" | "Asia/Hong_Kong" | "Asia/Taipei"
        | "Asia/Singapore" | "Asia/Macau" => Some(8 * 3600),
        "Asia/Tokyo" | "Asia/Seoul" => Some(9 * 3600),
        "Asia/Bangkok" | "Asia/Ho_Chi_Minh" | "Asia/Jakarta" => Some(7 * 3600),
        "Asia/Kolkata" | "Asia/Calcutta" => Some(5 * 3600 + 1800),
        "Asia/Dubai" => Some(4 * 3600),
        "Europe/London" => Some(0),
        "Europe/Berlin" | "Europe/Paris" | "Europe/Madrid" | "Europe/Rome" => Some(3600),
        "Europe/Moscow" => Some(3 * 3600),
        "America/New_York" | "America/Toronto" => Some(-5 * 3600),
        "America/Chicago" => Some(-6 * 3600),
        "America/Denver" => Some(-7 * 3600),
        "America/Los_Angeles" | "America/Vancouver" => Some(-8 * 3600),
        "Australia/Sydney" => Some(10 * 3600),
        "Pacific/Auckland" => Some(12 * 3600),
        _ => None,
    };
    hours.and_then(|s| {
        if s >= 0 {
            FixedOffset::east_opt(s)
        } else {
            FixedOffset::west_opt(-s)
        }
    })
}

pub(crate) fn normalize_binding_overrides(raw: &serde_json::Value) -> serde_json::Value {
    if let Some(obj) = raw.as_object() {
        if obj.len() == 1 {
            if let Some(inner) = obj.get("fields").filter(|v| v.is_object()) {
                return serde_json::json!({ "fields": inner.clone() });
            }
        }
        return serde_json::json!({ "fields": serde_json::Value::Object(obj.clone()) });
    }
    serde_json::json!({ "fields": {} })
}

pub(crate) fn sync_task_fields_with_overrides(task: &mut AutomationTask) {
    if let Some(fields) = task
        .binding_overrides
        .as_object_mut()
        .and_then(|r| r.get_mut("fields"))
        .and_then(serde_json::Value::as_object_mut)
    {
        if !task.model_id.trim().is_empty() {
            fields
                .entry("chatModelId".to_string())
                .or_insert_with(|| serde_json::json!(task.model_id.trim()));
        } else if let Some(v) = fields.get("chatModelId").and_then(|v| v.as_str()) {
            task.model_id = v.to_string();
        }
        if !task.preset_id.trim().is_empty() {
            fields
                .entry("presetId".to_string())
                .or_insert_with(|| serde_json::json!(task.preset_id.trim()));
        } else if let Some(v) = fields.get("presetId").and_then(|v| v.as_str()) {
            task.preset_id = v.to_string();
        }
        if !task.tool_groups.is_empty() {
            fields
                .entry("localTools".to_string())
                .or_insert_with(|| serde_json::json!(task.tool_groups));
        } else if let Some(arr) = fields.get("localTools") {
            if let Ok(list) = serde_json::from_value::<Vec<String>>(arr.clone()) {
                task.tool_groups = list;
            }
        }
    }
}

pub(crate) fn sync_overrides_to_task_fields(task: &mut AutomationTask, key: &str) {
    let field_val = task
        .binding_overrides
        .get("fields")
        .and_then(|v| v.as_object())
        .and_then(|m| m.get(key));
    match key {
        "chatModelId" => {
            task.model_id = field_val
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .to_string();
        }
        "presetId" => {
            task.preset_id = field_val
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .to_string();
        }
        "localTools" => {
            task.tool_groups = field_val
                .and_then(|v| serde_json::from_value::<Vec<String>>(v.clone()).ok())
                .unwrap_or_default();
        }
        _ => {}
    }
}

fn parse_hh_mm(raw: &str) -> Option<(u32, u32)> {
    let (h, m) = raw.trim().split_once(':')?;
    let hh: u32 = h.trim().parse().ok()?;
    let mm: u32 = m.trim().parse().ok()?;
    (hh <= 23 && mm <= 59).then_some((hh, mm))
}

#[cfg(test)]
mod tests {
    use super::*;
    use mio_model::{AutomationAction, AutomationKind, AutomationPosition, ExecutionKind};

    fn task_with_trigger(trigger: AutomationTrigger) -> AutomationTask {
        AutomationTask {
            id: "t-val".into(),
            title: "T".into(),
            kind: AutomationKind::User,
            enabled: true,
            triggers: vec![trigger],
            anchor_type: "GLOBAL".into(),
            anchor_id: String::new(),
            execution: ExecutionKind::Child,
            model_id: String::new(),
            preset_id: String::new(),
            tool_groups: Vec::new(),
            recurring: true,
            max_runs: None,
            created_at: 1,
            updated_at: 1,
            next_fire_at: None,
            last_run_at: None,
            run_count: 0,
            consecutive_misses: 0,
            action: AutomationAction::Prompt,
            position: AutomationPosition::AfterReply,
            return_result: false,
            preset_binding_required: false,
            binding_overrides: serde_json::json!({ "fields": {} }),
            resolved_config: None,
            scope_available: true,
            recipe: None,
            prompt: "hi".into(),
            cancel_on_job_id: None,
        }
    }

    #[test]
    fn compute_next_fire_rejects_invalid_timezone_and_non_positive_delays() {
        let now = 1_700_000_000_000i64;
        // 反例：非法时区严禁静默回落本地时区
        let bad_tz = task_with_trigger(AutomationTrigger::Cron {
            expression: "0 9 * * *".into(),
            zone: "Mars/Olympus_Mons".into(),
        });
        assert!(compute_next_fire(&bad_tz, now).is_err());

        // 反例：delay_seconds <= 0 / interval_seconds <= 0 严禁静默 clamp
        for bad in [0, -10] {
            let t_after = task_with_trigger(AutomationTrigger::After { delay_seconds: bad });
            assert!(compute_next_fire(&t_after, now).is_err());
            let t_every = task_with_trigger(AutomationTrigger::Every {
                interval_seconds: bad,
            });
            assert!(compute_next_fire(&t_every, now).is_err());
        }

        // 正例：合法时区与正整数间隔通过
        let ok_tz = task_with_trigger(AutomationTrigger::Daily {
            time: "09:30".into(),
            zone: "Asia/Shanghai".into(),
        });
        assert!(compute_next_fire(&ok_tz, now).unwrap().is_some());
        let ok_every = task_with_trigger(AutomationTrigger::Every {
            interval_seconds: 30,
        });
        assert_eq!(compute_next_fire(&ok_every, now).unwrap(), Some(now + 30_000));
    }

    #[test]
    fn cron_handles_impossible_feb30_fast_and_spans_8_year_century_leap_gap() {
        let feb30 = CronExpr::parse("0 9 30 2 *").expect("valid syntax");
        let start = std::time::Instant::now();
        assert_eq!(feb30.next_match_ms_in_zone(1_700_000_000_000, "UTC"), None);
        assert!(
            start.elapsed().as_millis() < 200,
            "impossible Feb 30 cron must terminate within 8-year horizon quickly"
        );

        // 2096-03-01T00:00:00Z -> next Feb 29 is 2104-02-29T09:00:00Z (2100 is not a leap year)
        let feb29 = CronExpr::parse("0 9 29 2 *").expect("valid syntax");
        let from_2096 = chrono::NaiveDate::from_ymd_opt(2096, 3, 1)
            .unwrap()
            .and_hms_opt(0, 0, 0)
            .unwrap()
            .and_utc()
            .timestamp_millis();
        let expected_2104 = chrono::NaiveDate::from_ymd_opt(2104, 2, 29)
            .unwrap()
            .and_hms_opt(9, 0, 0)
            .unwrap()
            .and_utc()
            .timestamp_millis();
        assert_eq!(feb29.next_match_ms_in_zone(from_2096, "UTC"), Some(expected_2104));
    }
}
