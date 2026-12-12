use chrono::{DateTime, Datelike, Duration as ChronoDuration, Local, TimeZone, Timelike};
use mio_model::{AutomationTask, AutomationTrigger};
use std::collections::{BTreeSet, HashMap};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};
use uuid::Uuid;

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
        let base = Local.timestamp_millis_opt(from_ms).single()?;
        let mut cursor: DateTime<Local> = base
            .with_second(0)?
            .with_nanosecond(0)?
            + ChronoDuration::minutes(1);

        let max_iters = 4 * 366 * 24 * 60;
        for _ in 0..max_iters {
            if !self.months.contains(&cursor.month()) {
                cursor += ChronoDuration::days(1);
                cursor = cursor.with_hour(0)?.with_minute(0)?;
                continue;
            }
            if !self.matches_day(&cursor) {
                cursor += ChronoDuration::days(1);
                cursor = cursor.with_hour(0)?.with_minute(0)?;
                continue;
            }
            if !self.hours.contains(&cursor.hour()) {
                cursor += ChronoDuration::hours(1);
                cursor = cursor.with_minute(0)?;
                continue;
            }
            if self.minutes.contains(&cursor.minute()) {
                return Some(cursor.timestamp_millis());
            }
            cursor += ChronoDuration::minutes(1);
        }
        None
    }

    fn matches_day(&self, dt: &DateTime<Local>) -> bool {
        let dom = self.days.contains(&dt.day());
        let dow_num = dt.weekday().num_days_from_sunday();
        let dow = self.weekdays.contains(&dow_num)
            || (dow_num == 0 && self.weekdays.contains(&7));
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
            cur += step;
        }
    }
    if set.is_empty() {
        return Err(format!("Cron 字段为空：{raw}"));
    }
    Ok(set)
}

/// 自动化任务持久化仓库（`<data_dir>/automations.json`，1:1 对齐 JVM `Automation.kt` & `AutomationRoutes.kt`）。
#[derive(Clone)]
pub struct AutomationStore {
    file_path: PathBuf,
    tasks: Arc<Mutex<Vec<AutomationTask>>>,
    execution_errors: Arc<Mutex<HashMap<String, String>>>,
}

impl AutomationStore {
    pub fn open(file_path: impl Into<PathBuf>) -> Self {
        let file_path = file_path.into();
        let list: Vec<AutomationTask> = fs::read_to_string(&file_path)
            .ok()
            .and_then(|s| serde_json::from_str(&s).ok())
            .unwrap_or_default();
        Self {
            file_path,
            tasks: Arc::new(Mutex::new(list)),
            execution_errors: Arc::new(Mutex::new(HashMap::new())),
        }
    }

    pub fn list(&self) -> Vec<AutomationTask> {
        self.tasks.lock().expect("automation lock poisoned").clone()
    }

    pub fn get(&self, id: &str) -> Option<AutomationTask> {
        self.tasks
            .lock()
            .expect("automation lock poisoned")
            .iter()
            .find(|t| t.id == id)
            .cloned()
    }

    pub fn create_with_bindings(
        &self,
        mut task: AutomationTask,
        overrides: serde_json::Value,
    ) -> Result<&'static str, String> {
        if task.id.trim().is_empty() {
            task.id = Uuid::new_v4().to_string();
        }
        if !overrides.is_null() && overrides != serde_json::json!({}) {
            task.binding_overrides = overrides;
        }
        self.upsert(task)?;
        Ok("CREATED")
    }

    pub fn upsert(&self, mut task: AutomationTask) -> Result<AutomationTask, String> {
        let now = now_epoch_ms();
        if task.created_at == 0 {
            task.created_at = now;
        }
        task.updated_at = now;
        task.next_fire_at = compute_next_fire(&task, now)?;

        let mut guard = self.tasks.lock().expect("automation lock poisoned");
        if let Some(existing) = guard.iter_mut().find(|t| t.id == task.id) {
            *existing = task.clone();
        } else {
            guard.push(task.clone());
        }
        persist(&self.file_path, &guard)?;
        Ok(task)
    }

    pub fn copy_task(&self, id: &str, new_title: &str) -> Result<bool, String> {
        let Some(mut task) = self.get(id) else {
            return Ok(false);
        };
        let now = now_epoch_ms();
        task.id = Uuid::new_v4().to_string();
        task.title = if new_title.trim().is_empty() {
            format!("{}（副本）", task.title)
        } else {
            new_title.trim().to_string()
        };
        task.created_at = now;
        task.updated_at = now;
        task.enabled = false;
        task.next_fire_at = None;
        task.last_run_at = None;
        task.run_count = 0;
        self.upsert(task)?;
        Ok(true)
    }

    pub fn set_scope(&self, id: &str, anchor_type: &str, anchor_id: &str) -> Result<&'static str, String> {
        let mut guard = self.tasks.lock().expect("automation lock poisoned");
        let Some(task) = guard.iter_mut().find(|t| t.id == id) else {
            return Ok("MISSING_TASK");
        };
        task.anchor_type = anchor_type.to_string();
        task.anchor_id = anchor_id.to_string();
        task.updated_at = now_epoch_ms();
        persist(&self.file_path, &guard)?;
        Ok("APPLIED")
    }

    pub fn patch_binding_field(
        &self,
        id: &str,
        field_name: &str,
        values: Option<serde_json::Value>,
    ) -> Result<bool, String> {
        let mut guard = self.tasks.lock().expect("automation lock poisoned");
        let Some(task) = guard.iter_mut().find(|t| t.id == id) else {
            return Ok(false);
        };
        if !task.binding_overrides.is_object() {
            task.binding_overrides = serde_json::json!({ "fields": {} });
        }
        let root = task.binding_overrides.as_object_mut().unwrap();
        if !root.get("fields").is_some_and(serde_json::Value::is_object) {
            root.insert("fields".to_string(), serde_json::json!({}));
        }
        if let Some(fields) = root.get_mut("fields").and_then(serde_json::Value::as_object_mut) {
            match values {
                Some(v) => {
                    // JVM sends `values: SessionConfig?`; extract `values[fieldName]` if present, else store value directly.
                    let extracted = v
                        .as_object()
                        .and_then(|m| m.get(field_name).cloned())
                        .unwrap_or(v);
                    fields.insert(field_name.to_string(), extracted);
                }
                None => {
                    fields.remove(field_name);
                }
            }
        }
        task.updated_at = now_epoch_ms();
        persist(&self.file_path, &guard)?;
        Ok(true)
    }

    pub fn delete(&self, id: &str) -> Result<bool, String> {
        let mut guard = self.tasks.lock().expect("automation lock poisoned");
        let before = guard.len();
        guard.retain(|t| t.id != id);
        if guard.len() != before {
            persist(&self.file_path, &guard)?;
            return Ok(true);
        }
        Ok(false)
    }

    pub fn claim_due(&self, now_ms: i64) -> Vec<AutomationTask> {
        let mut guard = self.tasks.lock().expect("automation lock poisoned");
        let mut due = Vec::new();
        let mut dirty = false;

        for task in guard.iter_mut() {
            if !task.enabled {
                continue;
            }
            if let Some(max) = task.max_runs {
                if max > 0 && task.run_count >= max {
                    task.enabled = false;
                    task.next_fire_at = None;
                    dirty = true;
                    continue;
                }
            }
            let Some(next) = task.next_fire_at else {
                continue;
            };
            if next <= now_ms {
                task.last_run_at = Some(now_ms);
                task.run_count += 1;
                let reached_limit = task.max_runs.is_some_and(|m| m > 0 && task.run_count >= m);
                if reached_limit {
                    task.enabled = false;
                    task.next_fire_at = None;
                } else {
                    task.next_fire_at = if task.recurring {
                        compute_next_fire(task, now_ms).ok().flatten()
                    } else {
                        None
                    };
                }
                due.push(task.clone());
                dirty = true;
            }
        }
        if dirty {
            let _ = persist(&self.file_path, &guard);
        }
        due
    }

    pub fn record_outcome(&self, id: &str, session_id: Option<&str>, error: Option<String>) {
        let mut guard = self.tasks.lock().expect("automation lock poisoned");
        if let Some(task) = guard.iter_mut().find(|t| t.id == id) {
            task.last_run_at = Some(now_epoch_ms());
            if error.is_some() {
                task.consecutive_misses += 1;
            } else {
                task.consecutive_misses = 0;
            }
            let _ = persist(&self.file_path, &guard);
        }
        if let Some(sid) = session_id {
            let mut errs = self.execution_errors.lock().expect("auto err lock poisoned");
            match error {
                Some(e) => {
                    errs.insert(sid.to_string(), e);
                }
                None => {
                    errs.remove(sid);
                }
            }
        }
    }

    pub fn execution_error(&self, session_id: &str) -> Option<String> {
        self.execution_errors
            .lock()
            .expect("auto err lock poisoned")
            .get(session_id)
            .cloned()
    }
}

fn compute_next_fire(task: &AutomationTask, from_ms: i64) -> Result<Option<i64>, String> {
    if !task.enabled {
        return Ok(None);
    }
    let mut earliest: Option<i64> = None;
    for trigger in &task.triggers {
        let cand = match trigger {
            AutomationTrigger::At { instant } => (*instant > from_ms).then_some(*instant),
            AutomationTrigger::After { delay_seconds } => {
                let sec = (*delay_seconds).max(1);
                Some(from_ms + sec * 1000)
            }
            AutomationTrigger::Every { interval_seconds } => {
                let sec = (*interval_seconds).max(10);
                Some(from_ms + sec * 1000)
            }
            AutomationTrigger::Cron { expression, .. } => {
                let expr = CronExpr::parse(expression)?;
                expr.next_match_ms(from_ms)
            }
            AutomationTrigger::Daily { time, .. } => {
                if let Some((h, m)) = parse_hh_mm(time) {
                    let expr = CronExpr::parse(&format!("{m} {h} * * *"))?;
                    expr.next_match_ms(from_ms)
                } else {
                    None
                }
            }
            AutomationTrigger::Weekly { time, weekdays, .. } => {
                if let Some((h, m)) = parse_hh_mm(time) {
                    if weekdays.is_empty() {
                        None
                    } else {
                        // ISO 1=Mon..7=Sun -> Vixie 0=Sun..6=Sat
                        let days: Vec<String> = weekdays
                            .iter()
                            .map(|d| (d % 7).to_string())
                            .collect();
                        let expr = CronExpr::parse(&format!("{m} {h} * * {}", days.join(",")))?;
                        expr.next_match_ms(from_ms)
                    }
                } else {
                    None
                }
            }
            AutomationTrigger::Rounds { .. } => None,
        };
        if let Some(ts) = cand {
            earliest = Some(earliest.map_or(ts, |e| e.min(ts)));
        }
    }
    Ok(earliest)
}

fn parse_hh_mm(raw: &str) -> Option<(u32, u32)> {
    let (h, m) = raw.trim().split_once(':')?;
    let hh: u32 = h.trim().parse().ok()?;
    let mm: u32 = m.trim().parse().ok()?;
    (hh <= 23 && mm <= 59).then_some((hh, mm))
}

fn persist(path: &Path, tasks: &[AutomationTask]) -> Result<(), String> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent).map_err(|e| e.to_string())?;
    }
    let json = serde_json::to_string_pretty(tasks).map_err(|e| e.to_string())?;
    fs::write(path, json).map_err(|e| e.to_string())
}

fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}
