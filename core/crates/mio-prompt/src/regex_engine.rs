use fancy_regex::{Regex as FancyRegex, RegexBuilder as FancyRegexBuilder};
use mio_model::{RegexPlacement, RegexScope, RegexScript};
use regex::Regex;
use std::collections::HashSet;
use std::sync::LazyLock;

const REGEX_BACKTRACK_LIMIT: usize = 100_000;
const REGEX_DELEGATE_SIZE_LIMIT_BYTES: usize = 4 * 1024 * 1024;

static GROUP_REF_RE: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"\$(\d+)|\$<([^>]+)>").unwrap());
static MATCH_PH_RE: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"(?i)\{\{match\}\}").unwrap());

const JS_MISSING_FLAGS: &str = "xXUAJ";
const VALID_FLAGS: &str = "gmixXsuUAJ";

pub const WHY_COMPILE_FAIL: &str = "正则编译失败";
pub const WHY_NO_MATCH: &str = "无匹配";
pub const WHY_BUDGET_OUTPUT: &str = "输出超限";

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RegexApplied {
    pub name: String,
    pub ok: bool,
    pub why: Option<String>,
    pub scope: Option<RegexScope>,
    pub placements: Vec<String>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RegexRunResult {
    pub text: String,
    pub applied: Vec<RegexApplied>,
    pub degraded: bool,
}

#[derive(Debug, Clone, Copy)]
pub struct RegexRunBudget {
    pub max_input_chars: usize,
    pub max_output_chars: usize,
}

impl Default for RegexRunBudget {
    fn default() -> Self {
        Self {
            max_input_chars: 256_000,
            max_output_chars: 512_000,
        }
    }
}

struct CompiledRegex {
    rx: FancyRegex,
    global: bool,
}

/// 纯显示正则引擎（基于 `fancy-regex`：普通模式自动走线性时间 DFA，含前瞻/后顾/回引用自动走回溯）。
pub struct RegexEngine;

impl RegexEngine {
    pub fn run<F>(
        text: &str,
        scripts: &[RegexScript],
        placements: Option<&[RegexPlacement]>,
        depth: Option<i32>,
        budget: Option<RegexRunBudget>,
        mut macro_eval: Option<F>,
    ) -> RegexRunResult
    where
        F: FnMut(&str) -> String,
    {
        let mut applied = Vec::new();
        let mut current = text.to_string();
        let mut degraded = false;

        for s in scripts {
            if s.disabled {
                continue;
            }
            if let Some(wanted) = placements {
                if !wanted.is_empty() && !s.placement.iter().any(|p| wanted.contains(p)) {
                    continue;
                }
            }
            if let Some(d) = depth {
                if let Some(min_d) = s.min_depth {
                    if d < min_d {
                        continue;
                    }
                }
                if let Some(max_d) = s.max_depth {
                    if d > max_d {
                        continue;
                    }
                }
            }
            if let Some(b) = budget {
                if current.chars().count() > b.max_input_chars {
                    degraded = true;
                    applied.push(RegexApplied {
                        name: s.name.clone(),
                        ok: false,
                        why: Some("输入超长".to_string()),
                        scope: None,
                        placements: Vec::new(),
                    });
                    break;
                }
            }

            if current.is_empty() {
                applied.push(RegexApplied {
                    name: s.name.clone(),
                    ok: false,
                    why: Some(WHY_NO_MATCH.to_string()),
                    scope: None,
                    placements: Vec::new(),
                });
                continue;
            }

            let Some(compiled) = parse_pattern(&s.find_regex) else {
                applied.push(RegexApplied {
                    name: s.name.clone(),
                    ok: false,
                    why: Some(WHY_COMPILE_FAIL.to_string()),
                    scope: None,
                    placements: Vec::new(),
                });
                continue;
            };

            let max_out = budget.map(|b| b.max_output_chars);
            let after = match apply_matches(&current, &compiled, s, max_out, &mut macro_eval) {
                Ok(v) => v,
                Err(err) => {
                    if err == WHY_BUDGET_OUTPUT {
                        degraded = true;
                    }
                    applied.push(RegexApplied {
                        name: s.name.clone(),
                        ok: false,
                        why: Some(err),
                        scope: None,
                        placements: Vec::new(),
                    });
                    continue;
                }
            };

            if let Some(b) = budget {
                if after.chars().count() > b.max_output_chars {
                    degraded = true;
                    applied.push(RegexApplied {
                        name: s.name.clone(),
                        ok: false,
                        why: Some(WHY_BUDGET_OUTPUT.to_string()),
                        scope: None,
                        placements: Vec::new(),
                    });
                    continue;
                }
            }

            if after != current {
                current = after;
                applied.push(RegexApplied {
                    name: s.name.clone(),
                    ok: true,
                    why: None,
                    scope: Some(s.scope),
                    placements: s
                        .placement
                        .iter()
                        .map(|p| p.display_name().to_string())
                        .collect(),
                });
            } else {
                applied.push(RegexApplied {
                    name: s.name.clone(),
                    ok: false,
                    why: Some(WHY_NO_MATCH.to_string()),
                    scope: None,
                    placements: Vec::new(),
                });
            }
        }

        RegexRunResult {
            text: current,
            applied,
            degraded,
        }
    }
}

/// 校验显示正则表达式合法性（与 `parse_pattern` 同源，支持 `/pattern/flags` 与裸模式）。
pub fn validate_regex_pattern(pat: &str) -> Result<(), String> {
    compile_pattern(pat).map(|_| ())
}

/// 复刻 ST `regexFromString`：支持 `/pattern/flags` 与裸模式。
fn parse_pattern(pat: &str) -> Option<CompiledRegex> {
    compile_pattern(pat).ok()
}

fn compile_pattern(pat: &str) -> Result<CompiledRegex, String> {
    if pat.trim().is_empty() {
        return Err("查找正则不能为空".to_string());
    }

    if let Some(rest) = pat.strip_prefix('/') {
        if let Some(last_slash) = rest.rfind('/') {
            let body = &rest[..last_slash];
            let flags = &rest[last_slash + 1..];
            if flags.chars().all(|c| c.is_ascii_alphabetic()) {
                if body.is_empty() {
                    return Err("正则表达式内容不能为空".to_string());
                }
                if !flags.is_empty() {
                    validate_regex_flags(flags)?;
                }
                let mut inline = String::new();
                if flags.contains('i') {
                    inline.push('i');
                }
                if flags.contains('s') {
                    inline.push('s');
                }
                if flags.contains('m') {
                    inline.push('m');
                }
                let final_pat = if inline.is_empty() {
                    body.to_string()
                } else {
                    format!("(?{inline}){body}")
                };
                let rx = FancyRegexBuilder::new(&final_pat)
                    .backtrack_limit(REGEX_BACKTRACK_LIMIT)
                    .delegate_size_limit(REGEX_DELEGATE_SIZE_LIMIT_BYTES)
                    .build()
                    .map_err(|e| format!("正则表达式语法错误：{e}"))?;
                return Ok(CompiledRegex {
                    rx,
                    global: flags.contains('g'),
                });
            }
        }
    }

    let rx = FancyRegexBuilder::new(pat)
        .backtrack_limit(REGEX_BACKTRACK_LIMIT)
        .delegate_size_limit(REGEX_DELEGATE_SIZE_LIMIT_BYTES)
        .build()
        .map_err(|e| format!("正则表达式语法错误：{e}"))?;
    Ok(CompiledRegex { rx, global: false })
}

fn validate_regex_flags(flags: &str) -> Result<(), String> {
    let mut seen = HashSet::new();
    for ch in flags.chars() {
        if !VALID_FLAGS.contains(ch) || JS_MISSING_FLAGS.contains(ch) {
            return Err(format!(
                "正则修饰符无效：不支持的标志「{ch}」（仅支持 g、i、m、s、u）"
            ));
        }
        if !seen.insert(ch) {
            return Err(format!("正则修饰符重复：「{ch}」"));
        }
    }
    Ok(())
}

fn push_bounded(out: &mut String, out_chars: &mut usize, seg: &str, max_out: Option<usize>) -> Result<(), String> {
    let added = seg.chars().count();
    let next = out_chars.saturating_add(added);
    if let Some(limit) = max_out {
        if next > limit {
            return Err(WHY_BUDGET_OUTPUT.to_string());
        }
    }
    out.push_str(seg);
    *out_chars = next;
    Ok(())
}

fn apply_matches<F>(
    text: &str,
    compiled: &CompiledRegex,
    script: &RegexScript,
    max_output_chars: Option<usize>,
    macro_eval: &mut Option<F>,
) -> Result<String, String>
where
    F: FnMut(&str) -> String,
{
    if !compiled.global {
        let Some(caps) = compiled.rx.captures(text).map_err(|e| e.to_string())? else {
            return Ok(text.to_string());
        };
        let Some(m) = caps.get(0) else {
            return Ok(text.to_string());
        };
        let rep = build_replacement(script, &caps, macro_eval);
        let mut out = String::with_capacity(text.len().min(64 * 1024));
        let mut out_chars = 0usize;
        push_bounded(&mut out, &mut out_chars, &text[..m.start()], max_output_chars)?;
        push_bounded(&mut out, &mut out_chars, &rep, max_output_chars)?;
        push_bounded(&mut out, &mut out_chars, &text[m.end()..], max_output_chars)?;
        return Ok(out);
    }

    let mut out = String::with_capacity(text.len().min(64 * 1024));
    let mut out_chars = 0usize;
    let mut last = 0usize;
    for cap_res in compiled.rx.captures_iter(text) {
        let caps = cap_res.map_err(|e| e.to_string())?;
        let Some(m) = caps.get(0) else {
            continue;
        };
        push_bounded(&mut out, &mut out_chars, &text[last..m.start()], max_output_chars)?;
        let rep = build_replacement(script, &caps, macro_eval);
        push_bounded(&mut out, &mut out_chars, &rep, max_output_chars)?;
        last = m.end();
    }
    push_bounded(&mut out, &mut out_chars, &text[last..], max_output_chars)?;
    Ok(out)
}

fn build_replacement<F>(
    script: &RegexScript,
    caps: &fancy_regex::Captures<'_>,
    macro_eval: &mut Option<F>,
) -> String
where
    F: FnMut(&str) -> String,
{
    let template = MATCH_PH_RE.replace_all(&script.replace_string, "$0");
    let mut out = String::with_capacity(template.len());
    let mut last = 0usize;

    for m in GROUP_REF_RE.captures_iter(&template) {
        let full = m.get(0).unwrap();
        out.push_str(&template[last..full.start()]);
        let raw_val = if let Some(num_match) = m.get(1) {
            num_match
                .as_str()
                .parse::<usize>()
                .ok()
                .and_then(|idx| caps.get(idx))
                .map(|g| g.as_str())
        } else if let Some(name_match) = m.get(2) {
            caps.name(name_match.as_str()).map(|g| g.as_str())
        } else {
            None
        };
        if let Some(val) = raw_val {
            out.push_str(&filter_string(val, &script.trim_strings, macro_eval));
        }
        last = full.end();
    }
    out.push_str(&template[last..]);

    if let Some(eval) = macro_eval.as_mut() {
        eval(&out)
    } else {
        out
    }
}

fn filter_string<F>(raw: &str, trims: &[String], macro_eval: &mut Option<F>) -> String
where
    F: FnMut(&str) -> String,
{
    let mut out = raw.to_string();
    for t in trims {
        let needle = match macro_eval.as_mut() {
            Some(eval) => eval(t),
            None => t.clone(),
        };
        if !needle.is_empty() {
            out = out.replace(&needle, "");
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn validate_regex_pattern_accepts_valid_boundaries() {
        assert!(validate_regex_pattern(r"/<think>[\s\S]*?<\/think>/gi").is_ok());
        assert!(validate_regex_pattern(r"\d+").is_ok());
        assert!(validate_regex_pattern(r"/foo/gimsu").is_ok());
        assert!(validate_regex_pattern(r"/bar/").is_ok());
    }

    #[test]
    fn validate_regex_pattern_rejects_invalid_syntax_and_flags() {
        for bad in ["", "   ", "[unclosed(", "/[unclosed(/g", "/abc/z", "/abc/gg", "//"] {
            let err = validate_regex_pattern(bad)
                .expect_err(&format!("expected error for invalid regex {bad:?}"));
            assert!(!err.is_empty());
        }
    }

    fn sample_script(id: &str, find_regex: &str, replace_string: String) -> RegexScript {
        RegexScript {
            id: id.into(),
            name: id.into(),
            owner_assistant_id: None,
            group_id: None,
            scope: RegexScope::Global,
            find_regex: find_regex.into(),
            replace_string,
            trim_strings: Vec::new(),
            placement: Vec::new(),
            disabled: false,
            min_depth: None,
            max_depth: None,
            sort_order: 0,
        }
    }

    #[test]
    fn global_regex_amplification_aborts_immediately_at_output_budget() {
        let script = sample_script("amp", "/a/g", "X".repeat(200));
        let input = "a".repeat(2000);
        let budget = RegexRunBudget {
            max_input_chars: 10_000,
            max_output_chars: 1000,
        };
        let res = RegexEngine::run::<fn(&str) -> String>(&input, &[script], None, None, Some(budget), None);
        assert!(res.degraded);
        assert_eq!(res.text, input);
        assert_eq!(res.applied.len(), 1);
        assert_eq!(res.applied[0].why.as_deref(), Some(WHY_BUDGET_OUTPUT));
    }

    #[test]
    fn catastrophic_backtracking_regex_fails_closed_within_backtrack_limit() {
        // 使用回引用强制 fancy-regex 走回溯引擎并触发超限保护
        let script = sample_script("redos", r"/^(a+)+\1$/", "hit".into());
        let input = format!("{}!", "a".repeat(40));
        let res = RegexEngine::run::<fn(&str) -> String>(&input, &[script], None, None, Some(RegexRunBudget::default()), None);
        assert_eq!(res.text, input);
        assert_eq!(res.applied.len(), 1);
        assert!(!res.applied[0].ok);
    }
}
