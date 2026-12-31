use chrono::{DateTime, FixedOffset, Local, Utc};
use rand::Rng;
use regex::Regex;
use std::collections::{BTreeMap, BTreeSet, HashMap};
use std::sync::LazyLock;

static MACRO_REMAINING_RE: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r"\{\{\s*([a-zA-Z_][a-zA-Z0-9_-]*)(?:\s*::[^{}]*)?\s*\}\}").unwrap()
});
static LEGACY_TRIM_RE: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"[ \t]*\r?\n?[ \t]*\{\{trim\}\}[ \t]*\r?\n?[ \t]*").unwrap());
static UTC_OFFSET_RE: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"^UTC([+-]\d+)$").unwrap());

/// 单次 `MacroEngine::apply` 输出字节预算上限（2 MiB，防止嵌套宏 / `addvar` 指数膨胀炸弹触发 OOM）。
const MAX_MACRO_OUTPUT_BYTES: usize = 2 * 1024 * 1024;

fn push_str_budgeted(out: &mut String, seg: &str, budget: &mut usize) -> bool {
    if *budget == 0 {
        return false;
    }
    if seg.len() <= *budget {
        out.push_str(seg);
        *budget -= seg.len();
        true
    } else {
        let mut end = *budget;
        while end > 0 && !seg.is_char_boundary(end) {
            end -= 1;
        }
        out.push_str(&seg[..end]);
        *budget = 0;
        false
    }
}

#[derive(Debug, Clone)]
pub struct MacroChatMessage {
    pub role: String,
    pub content: String,
}

/// 宏求值上下文（对齐 JVM `TavernMacroResolver` + `MacroEnv`）。
#[derive(Debug, Clone)]
pub struct MacroContext {
    pub char_name: String,
    pub user_name: String,
    pub persona: String,
    pub description: String,
    pub personality: String,
    pub scenario: String,
    pub mes_examples_raw: String,
    pub model: String,
    pub input: String,
    pub max_context: i32,
    pub max_response: i32,
    pub chat_id: String,
    pub tool_names: BTreeSet<String>,
    pub extra_macros: BTreeMap<String, String>,
    pub now_millis: Option<i64>,
    pub chat_messages: Vec<MacroChatMessage>,
    pub local_vars: HashMap<String, String>,
    pub global_vars: HashMap<String, String>,
}

impl Default for MacroContext {
    fn default() -> Self {
        Self {
            char_name: String::new(),
            user_name: "User".to_string(),
            persona: String::new(),
            description: String::new(),
            personality: String::new(),
            scenario: String::new(),
            mes_examples_raw: String::new(),
            model: String::new(),
            input: String::new(),
            max_context: crate::DEFAULT_CONTEXT_WINDOW_TOKENS,
            max_response: 4096,
            chat_id: String::new(),
            tool_names: BTreeSet::new(),
            extra_macros: BTreeMap::new(),
            now_millis: None,
            chat_messages: Vec::new(),
            local_vars: HashMap::new(),
            global_vars: HashMap::new(),
        }
    }
}

/// 纯 Rust 递归宏引擎：支持 ST 核心/时间/聊天/变量/条件/骰子/工具门禁 `{{hasTool::name}}` 与动态扩展宏。
pub struct MacroEngine {
    pub ctx: MacroContext,
}

impl MacroEngine {
    pub fn new(mut ctx: MacroContext) -> Self {
        // 统一将 tool_names 规范为小写，实现大小写不敏感的 {{hasTool::name}}
        ctx.tool_names = ctx
            .tool_names
            .into_iter()
            .map(|t| t.trim().to_ascii_lowercase())
            .filter(|t| !t.is_empty())
            .collect();
        // 统一 extra_macros 键为小写副本以便查找
        let lowered: BTreeMap<String, String> = ctx
            .extra_macros
            .iter()
            .map(|(k, v)| (k.to_ascii_lowercase(), v.clone()))
            .collect();
        ctx.extra_macros = lowered;
        Self { ctx }
    }

    pub fn feed_chat(&mut self, messages: Vec<MacroChatMessage>) {
        self.ctx.chat_messages = messages;
    }

    /// 求值字符串中的全部 `{{...}}` 宏（支持嵌套宏、跨消息变量表与后置 `{{trim}}` 吞换行，内置 2 MiB 输出预算防膨胀炸弹）。
    pub fn apply(&mut self, text: &str) -> String {
        if !text.contains("{{") {
            return text.to_string();
        }
        let mut budget = MAX_MACRO_OUTPUT_BYTES.max(text.len());
        let evaluated = self.eval_str(text, 0, &mut budget);
        if evaluated.contains("{{trim}}") {
            LEGACY_TRIM_RE.replace_all(&evaluated, "").into_owned()
        } else {
            evaluated
        }
    }

    /// 扫描未解析的残留宏名（供调试/测试校验）。
    pub fn find_unresolved(text: &str) -> Vec<String> {
        let mut set = BTreeSet::new();
        for cap in MACRO_REMAINING_RE.captures_iter(text) {
            if let Some(m) = cap.get(1) {
                set.insert(m.as_str().to_string());
            }
        }
        set.into_iter().collect()
    }

    fn eval_str(&mut self, input: &str, depth: usize, budget: &mut usize) -> String {
        if *budget == 0 {
            return String::new();
        }
        if depth > 16 || !input.contains("{{") || !input.contains("}}") {
            let mut clipped = String::with_capacity(input.len().min(*budget));
            push_str_budgeted(&mut clipped, input, budget);
            return clipped;
        }
        let matching_closes = compute_matching_closes(input);
        if matching_closes.is_empty() {
            let mut clipped = String::with_capacity(input.len().min(*budget));
            push_str_budgeted(&mut clipped, input, budget);
            return clipped;
        }
        let bytes = input.as_bytes();
        let mut out = String::with_capacity(input.len().min(*budget));
        let mut i = 0;

        while i < bytes.len() && *budget > 0 {
            if i + 1 < bytes.len() && bytes[i] == b'{' && bytes[i + 1] == b'{' {
                if let Some(&close_pos) = matching_closes.get(&i) {
                    let inner = &input[i + 2..close_pos];
                    let trimmed = inner.trim();

                    // 支持块级 {{if cond}}...{{else}}...{{/if}}
                    if let Some(cond_raw) = strip_if_header(trimmed) {
                        if let Some((block_end, then_branch, else_branch)) =
                            parse_if_block(input, close_pos + 2, &matching_closes)
                        {
                            let mut cond_budget = *budget;
                            let cond_val = self.eval_str(cond_raw, depth + 1, &mut cond_budget);
                            let chosen = if is_truthy(&cond_val) {
                                then_branch
                            } else {
                                else_branch.unwrap_or("")
                            };
                            let rendered = self.eval_str(chosen, depth + 1, budget);
                            out.push_str(&rendered);
                            i = block_end;
                            continue;
                        }
                    }

                    // 惰性求值行内 {{if::cond::then::else}}：按顶层 `::` 切分后仅求值命中分支，避免未命中分支触发副作用（如 setvar）
                    if let Some((cond_raw, then_raw, else_raw)) = split_inline_if_lazy(trimmed) {
                        let mut cond_budget = *budget;
                        let cond_val = self.eval_str(cond_raw, depth + 1, &mut cond_budget);
                        let chosen = if is_truthy(&cond_val) {
                            then_raw
                        } else {
                            else_raw.unwrap_or("")
                        };
                        let rendered = self.eval_str(chosen, depth + 1, budget);
                        out.push_str(&rendered);
                        i = close_pos + 2;
                        continue;
                    }

                    // 先递归求值内部嵌套宏（如 {{if::{{hasTool::todo_write}}::...}}）
                    let resolved_inner = if inner.contains("{{") {
                        let mut inner_budget = (*budget).min(crate::macro_vars::MAX_VAR_VALUE_BYTES * 2);
                        self.eval_str(inner, depth + 1, &mut inner_budget)
                    } else {
                        inner.to_string()
                    };
                    if let Some(replaced) = self.eval_single_macro(&resolved_inner, i) {
                        push_str_budgeted(&mut out, &replaced, budget);
                    } else {
                        push_str_budgeted(&mut out, "{{", budget);
                        push_str_budgeted(&mut out, &resolved_inner, budget);
                        push_str_budgeted(&mut out, "}}", budget);
                    }
                    i = close_pos + 2;
                    continue;
                }
            }
            let ch = input[i..].chars().next().unwrap();
            let ch_len = ch.len_utf8();
            if ch_len > *budget {
                *budget = 0;
                break;
            }
            out.push(ch);
            *budget -= ch_len;
            i += ch_len;
        }
        out
    }

    fn eval_single_macro(&mut self, raw: &str, offset: usize) -> Option<String> {
        let trimmed = raw.trim();
        if trimmed.is_empty() {
            return None;
        }
        if trimmed.starts_with("//") {
            return Some(String::new());
        }

        // 支持 `name::arg1::arg2` 与 `roll 1d20` / `space 3` 两种常见形态
        let (name_raw, args): (&str, Vec<&str>) = if let Some((head, rest)) = trimmed.split_once("::")
        {
            (head.trim(), rest.split("::").collect())
        } else if let Some((head, rest)) = trimmed.split_once(char::is_whitespace) {
            let h = head.trim();
            if matches!(
                h.to_ascii_lowercase().as_str(),
                "roll" | "space" | "newline" | "comment" | "reverse"
            ) {
                (h, vec![rest.trim()])
            } else {
                (trimmed, Vec::new())
            }
        } else {
            (trimmed, Vec::new())
        };

        let name = name_raw.to_ascii_lowercase();
        if let crate::macro_vars::VarMacroResult::Handled(res) = crate::macro_vars::eval_var_macro(
            &name,
            &args,
            &mut self.ctx.local_vars,
            &mut self.ctx.global_vars,
        ) {
            return res;
        }
        match name.as_str() {
            // ── 角色 / 用户 / 模型 / 环境宏 ──
            "char" => Some(self.ctx.char_name.clone()),
            "user" => Some(self.ctx.user_name.clone()),
            "persona" => Some(self.ctx.persona.clone()),
            "description" => Some(self.ctx.description.clone()),
            "personality" => Some(self.ctx.personality.clone()),
            "scenario" => Some(self.ctx.scenario.clone()),
            "mesexamplesraw" | "mes_examples" | "mesexamples" => {
                Some(self.ctx.mes_examples_raw.clone())
            }
            "model" => Some(self.ctx.model.clone()),
            "input" => Some(self.ctx.input.clone()),
            "maxcontext" | "maxcontexttokens" => Some(self.ctx.max_context.to_string()),
            "maxresponse" | "maxresponsetokens" => Some(self.ctx.max_response.to_string()),
            "maxprompt" | "maxprompttokens" => {
                Some((self.ctx.max_context - self.ctx.max_response).to_string())
            }

            // ── 核心控制与工具门禁宏 ──
            "noop" | "comment" | "banned" => Some(String::new()),
            "trim" => Some("{{trim}}".to_string()),
            "space" => {
                let n = args
                    .first()
                    .and_then(|s| s.trim().parse::<usize>().ok())
                    .unwrap_or(1)
                    .min(1024);
                Some(" ".repeat(n))
            }
            "newline" => {
                let n = args
                    .first()
                    .and_then(|s| s.trim().parse::<usize>().ok())
                    .unwrap_or(1)
                    .min(1024);
                Some("\n".repeat(n))
            }
            "reverse" => {
                let s = args.first().copied().unwrap_or("");
                Some(s.chars().rev().collect())
            }
            "hastool" | "hastoolname" => {
                let tool = args.first().copied().unwrap_or("").trim().to_ascii_lowercase();
                if !tool.is_empty() && self.ctx.tool_names.contains(&tool) {
                    Some("true".to_string())
                } else {
                    Some(String::new())
                }
            }
            "if" if !args.is_empty() => {
                let cond = args[0];
                let then_v = args.get(1).copied().unwrap_or("");
                let else_v = args.get(2).copied().unwrap_or("");
                if is_truthy(cond) {
                    Some(then_v.to_string())
                } else {
                    Some(else_v.to_string())
                }
            }
            "roll" => {
                let formula = args.first().copied().unwrap_or("").trim();
                Some(roll_dice(formula))
            }
            "random" => {
                let items = split_random_list(&args);
                if items.is_empty() {
                    Some(String::new())
                } else {
                    let idx = rand::rng().random_range(0..items.len());
                    Some(items[idx].clone())
                }
            }
            "pick" => {
                let items = split_random_list(&args);
                if items.is_empty() {
                    Some(String::new())
                } else {
                    let seed = deterministic_hash(&format!("{}:{}", self.ctx.chat_id, offset));
                    let idx = (seed as usize) % items.len();
                    Some(items[idx].clone())
                }
            }

            // ── 聊天历史宏 ──
            "lastmessage" => Some(
                self.ctx
                    .chat_messages
                    .last()
                    .map(|m| m.content.clone())
                    .unwrap_or_default(),
            ),
            "lastmessageid" => Some(if self.ctx.chat_messages.is_empty() {
                String::new()
            } else {
                (self.ctx.chat_messages.len() - 1).to_string()
            }),
            "lastusermessage" => Some(
                self.ctx
                    .chat_messages
                    .iter()
                    .rev()
                    .find(|m| m.role == "user")
                    .map(|m| m.content.clone())
                    .unwrap_or_default(),
            ),
            "lastcharmessage" => Some(
                self.ctx
                    .chat_messages
                    .iter()
                    .rev()
                    .find(|m| m.role == "assistant")
                    .map(|m| m.content.clone())
                    .unwrap_or_default(),
            ),
            "allchatrange" => Some(if self.ctx.chat_messages.is_empty() {
                String::new()
            } else {
                format!("0-{}", self.ctx.chat_messages.len() - 1)
            }),

            // ── 时间宏 ──
            "time" => Some(format_time(self.ctx.now_millis, args.first().copied())),
            "date" => Some(format_local(self.ctx.now_millis, "%B %-d, %Y")),
            "weekday" => Some(format_local(self.ctx.now_millis, "%A")),
            "isotime" => Some(format_local(self.ctx.now_millis, "%H:%M")),
            "isodate" => Some(format_local(self.ctx.now_millis, "%Y-%m-%d")),

            // ── 动态扩展宏（记忆 / 画像 / 技能 / 工作区环境 / 插件注册宏）──
            other => {
                if let Some(val) = self.ctx.extra_macros.get(other) {
                    Some(val.clone())
                } else if matches!(
                    other,
                    "memory_global"
                        | "memory_workspace"
                        | "profile_global"
                        | "profile_workspace"
                        | "executionenvironment"
                        | "project_instructions"
                        | "skill"
                        | "skills"
                        | "story_memory"
                        | "knowledge_retrieval"
                ) {
                    // 已注册但当前为空的内置槽位宏自动塌空，不泄漏字面花括号
                    Some(String::new())
                } else {
                    None
                }
            }
        }
    }
}

// 单趟 O(N) 栈匹配最内层平衡的 `{{ ... }}` 闭合坐标：外层多余的未闭合 `{{` 保留为字面量，仅合法的最内层 `{{...}}` 展开，彻底杜绝未闭合 `{{` 导致 O(N^2) 回扫。
fn compute_matching_closes(s: &str) -> HashMap<usize, usize> {
    let bytes = s.as_bytes();
    let mut stack: Vec<Option<usize>> = Vec::new(); // Some(open_pos) = `{{`, None = 单花括号 `{`
    let mut matches: HashMap<usize, usize> = HashMap::new();
    let mut i = 0usize;
    while i < bytes.len() {
        if i + 1 < bytes.len() && bytes[i] == b'{' && bytes[i + 1] == b'{' {
            stack.push(Some(i));
            i += 2;
        } else if bytes[i] == b'{' {
            stack.push(None);
            i += 1;
        } else if bytes[i] == b'}' {
            let mut run = 0usize;
            while i + run < bytes.len() && bytes[i + run] == b'}' {
                run += 1;
            }
            let mut rem = run;
            while rem > 0 {
                match stack.last().copied() {
                    Some(Some(open_pos)) if rem >= 2 => {
                        stack.pop();
                        matches.insert(open_pos, i);
                        i += 2;
                        rem -= 2;
                    }
                    Some(None) if rem == 1 || rem >= 3 => {
                        stack.pop();
                        i += 1;
                        rem -= 1;
                    }
                    Some(None) if rem >= 2 => {
                        stack.pop();
                    }
                    _ => {
                        i += rem;
                        rem = 0;
                    }
                }
            }
        } else {
            i += 1;
        }
    }
    matches
}

fn strip_if_header(trimmed: &str) -> Option<&str> {
    let bytes = trimmed.as_bytes();
    if bytes.len() < 3 || !bytes[..2].eq_ignore_ascii_case(b"if") {
        return None;
    }
    let rest = &trimmed[2..];
    let first = rest.chars().next()?;
    if first.is_whitespace() {
        let cond = rest.trim();
        if cond.starts_with("::") {
            return None;
        }
        Some(cond)
    } else {
        None
    }
}

fn parse_if_block<'a>(
    input: &'a str,
    after_open: usize,
    matching_closes: &HashMap<usize, usize>,
) -> Option<(usize, &'a str, Option<&'a str>)> {
    let bytes = input.as_bytes();
    let mut i = after_open;
    let mut nesting = 1usize;
    let mut else_pos: Option<(usize, usize)> = None;

    while i + 1 < bytes.len() {
        if bytes[i] != b'{' || bytes[i + 1] != b'{' {
            i += 1;
            continue;
        }
        let Some(&close) = matching_closes.get(&i) else {
            i += 1;
            continue;
        };
        let tag = input[i + 2..close].trim();
        let lower = tag.to_ascii_lowercase();
        if strip_if_header(tag).is_some() {
            nesting += 1;
        } else if lower == "else" && nesting == 1 && else_pos.is_none() {
            else_pos = Some((i, close + 2));
        } else if lower == "/if" {
            nesting -= 1;
            if nesting == 0 {
                return match else_pos {
                    Some((e_start, e_end)) => Some((
                        close + 2,
                        &input[after_open..e_start],
                        Some(&input[e_end..i]),
                    )),
                    None => Some((close + 2, &input[after_open..i], None)),
                };
            }
        }
        i = close + 2;
    }
    None
}

fn is_truthy(val: &str) -> bool {
    let t = val.trim();
    !t.is_empty()
        && !t.eq_ignore_ascii_case("false")
        && !t.eq_ignore_ascii_case("off")
        && t != "0"
}

fn split_random_list(args: &[&str]) -> Vec<String> {
    if args.len() == 1 {
        let single = args[0];
        if single.contains("::") {
            return single.split("::").map(|s| s.trim().to_string()).collect();
        }
        return single
            .replace("\\,", "\u{FFFD}COMMA\u{FFFD}")
            .split(',')
            .map(|s| s.trim().replace("\u{FFFD}COMMA\u{FFFD}", ","))
            .filter(|s| !s.is_empty())
            .collect();
    }
    args.iter().map(|s| s.trim().to_string()).collect()
}

fn roll_dice(formula: &str) -> String {
    let f = formula.trim().to_ascii_lowercase();
    if f.is_empty() {
        return String::new();
    }
    let normalized = if f.chars().all(|c| c.is_ascii_digit()) {
        format!("1d{f}")
    } else {
        f
    };
    let Some((count_s, rest)) = normalized.split_once('d') else {
        return String::new();
    };
    let count: u32 = if count_s.is_empty() {
        1
    } else {
        match count_s.parse() {
            Ok(v) if (1..=100).contains(&v) => v,
            _ => return String::new(),
        }
    };
    let (sides_s, modifier): (&str, i64) = if let Some((s, m)) = rest.split_once('+') {
        (s, m.parse().unwrap_or(0))
    } else if let Some((s, m)) = rest.split_once('-') {
        (s, m.parse::<i64>().map(i64::saturating_neg).unwrap_or(0))
    } else {
        (rest, 0)
    };
    let Ok(sides) = sides_s.parse::<u32>() else {
        return String::new();
    };
    if !(1..=10_000).contains(&sides) {
        return String::new();
    }
    let mut rng = rand::rng();
    let mut total: i64 = modifier;
    for _ in 0..count {
        total = total.saturating_add(rng.random_range(1..=sides) as i64);
    }
    total.to_string()
}

fn deterministic_hash(s: &str) -> u64 {
    let mut hash: u64 = 14695981039346656037;
    for b in s.as_bytes() {
        hash ^= *b as u64;
        hash = hash.wrapping_mul(1099511628211);
    }
    hash
}

fn format_local(now_millis: Option<i64>, fmt: &str) -> String {
    let dt: DateTime<Local> = match now_millis {
        Some(ms) => DateTime::from_timestamp_millis(ms)
            .map(|u| u.with_timezone(&Local))
            .unwrap_or_else(Local::now),
        None => Local::now(),
    };
    dt.format(fmt).to_string()
}

fn format_time(now_millis: Option<i64>, offset_arg: Option<&str>) -> String {
    let parsed_offset = offset_arg
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .and_then(|spec| UTC_OFFSET_RE.captures(spec))
        .and_then(|cap| cap[1].parse::<i32>().ok())
        .and_then(|hours| hours.checked_mul(3600))
        .and_then(FixedOffset::east_opt);
    if let Some(offset) = parsed_offset {
        let utc = now_millis
            .and_then(DateTime::<Utc>::from_timestamp_millis)
            .unwrap_or_else(Utc::now);
        return utc.with_timezone(&offset).format("%-I:%M %p").to_string();
    }
    format_local(now_millis, "%-I:%M %p")
}

/// 顶层 `::` 惰性切分器：专用于 `{{if::cond::then::else}}`，尊重嵌套 `{{...}}` 深度，
/// 仅识别以 `if::` 开头的行内条件宏，确保未命中分支完全不被求值。
fn split_inline_if_lazy(trimmed: &str) -> Option<(&str, &str, Option<&str>)> {
    let bytes = trimmed.as_bytes();
    if bytes.len() < 4 || !bytes[..2].eq_ignore_ascii_case(b"if") {
        return None;
    }
    let rest = trimmed[2..].trim_start().strip_prefix("::")?;
    let rbytes = rest.as_bytes();
    let nested_closes = if rest.contains("{{") && rest.contains("}}") {
        Some(compute_matching_closes(rest))
    } else {
        None
    };
    let mut splits: Vec<usize> = Vec::new();
    let mut i = 0usize;
    while i + 1 < rbytes.len() {
        if rbytes[i] == b'{' && rbytes[i + 1] == b'{' {
            if let Some(&close) = nested_closes.as_ref().and_then(|m| m.get(&i)) {
                i = close + 2;
                continue;
            }
            i += 2;
            continue;
        }
        if rbytes[i] == b':' && rbytes[i + 1] == b':' {
            splits.push(i);
            i += 2;
            continue;
        }
        i += 1;
    }
    match splits.as_slice() {
        [] => None,
        [s1] => Some((&rest[..*s1], &rest[*s1 + 2..], None)),
        [s1, s2, ..] => Some((&rest[..*s1], &rest[*s1 + 2..*s2], Some(&rest[*s2 + 2..]))),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn exponential_addvar_and_output_amplification_stay_strictly_bounded() {
        let mut engine = MacroEngine::new(MacroContext::default());
        let seed = "A".repeat(4096);
        let mut bomb = format!("{{{{setvar::x::{seed}}}}}");
        // 30 次自倍增在无上限下会膨胀到 4096 * 2^30 = 4 TiB
        for _ in 0..30 {
            bomb.push_str("{{addvar::x::{{getvar::x}}}}");
        }
        // 再尝试把变量重复输出 20 次（20 * 256 KiB = 5 MiB > 2 MiB 输出上限）
        for _ in 0..20 {
            bomb.push_str("{{getvar::x}}");
        }
        let out = engine.apply(&bomb);
        assert!(
            engine.ctx.local_vars.get("x").map(|v| v.len()).unwrap_or(0)
                <= crate::macro_vars::MAX_VAR_VALUE_BYTES
        );
        assert!(out.len() <= MAX_MACRO_OUTPUT_BYTES);
    }

    #[test]
    fn macro_var_entry_count_is_bounded_and_existing_keys_remain_updatable() {
        let mut engine = MacroEngine::new(MacroContext::default());
        let mut script = String::new();
        for i in 0..(crate::macro_vars::MAX_VAR_ENTRIES + 50) {
            script.push_str(&format!("{{{{setvar::k{i}::v{i}}}}}"));
        }
        script.push_str("{{setvar::k0::updated}}{{getvar::k0}}");
        let out = engine.apply(&script);
        assert_eq!(engine.ctx.local_vars.len(), crate::macro_vars::MAX_VAR_ENTRIES);
        assert_eq!(out, "updated");
    }

    #[test]
    fn innermost_balanced_macro_expands_inside_excess_open_braces() {
        let ctx = MacroContext {
            char_name: "Mio".to_string(),
            ..MacroContext::default()
        };
        let mut engine = MacroEngine::new(ctx);
        assert_eq!(engine.apply("{{{{char}}}"), "{{Mio}");
    }

    #[test]
    fn ten_thousand_unclosed_double_braces_completes_in_linear_time() {
        let ctx = MacroContext {
            char_name: "Mio".to_string(),
            ..MacroContext::default()
        };
        let mut engine = MacroEngine::new(ctx);
        let input = format!("{}{}", "{{".repeat(10_000), "{{char}}");
        let start = std::time::Instant::now();
        let out = engine.apply(&input);
        let elapsed = start.elapsed();
        assert!(
            elapsed < std::time::Duration::from_millis(500),
            "expected linear time (< 500ms), took {elapsed:?}"
        );
        assert!(out.ends_with("Mio"));
    }
}
