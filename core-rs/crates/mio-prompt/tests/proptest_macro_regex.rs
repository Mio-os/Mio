use mio_model::{RegexPlacement, RegexScope, RegexScript};
use mio_prompt::{validate_regex_pattern, MacroContext, MacroEngine, RegexEngine, RegexRunBudget};
use proptest::prelude::*;

/// 独立预言机：严格按 SillyTavern `variables.js` (`getVariable`) 与 JVM `MacroVariables.kt` 契约计算期望输出：
/// - 空白串原样返回空串；
/// - 合法 ECMAScript 数值字面量（十进制 / 科学计数法 / `0x` / `0b` / `0o` / `Infinity`）归一化为 `Number(v).toString(10)`（如 `"-0"` → `"0"`、`"007"` → `"7"`）；
/// - 其余非数值字符串原样保真返回。
fn expected_st_getvar_output(raw_val: &str) -> String {
    let trimmed = raw_val.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    let Some(num) = parse_js_numeric_literal(trimmed) else {
        return trimmed.to_string();
    };
    format_ecmascript_number(num)
}

fn parse_js_numeric_literal(s: &str) -> Option<f64> {
    let (sign, body) = if let Some(rest) = s.strip_prefix('+') {
        (1.0, rest)
    } else if let Some(rest) = s.strip_prefix('-') {
        (-1.0, rest)
    } else {
        (1.0, s)
    };
    if body == "Infinity" {
        return Some(sign * f64::INFINITY);
    }
    if body.len() >= 2 && body.as_bytes()[0] == b'0' {
        let base = match body.as_bytes()[1] {
            b'x' | b'X' => Some(16),
            b'b' | b'B' => Some(2),
            b'o' | b'O' => Some(8),
            _ => None,
        };
        if let Some(radix) = base {
            let digits = &body[2..];
            if digits.is_empty() || !digits.chars().all(|c| c.is_digit(radix)) {
                return None;
            }
            if let Ok(v) = u128::from_str_radix(digits, radix) {
                return Some(sign * (v as f64));
            }
            let mut acc = 0.0f64;
            let bf = radix as f64;
            for ch in digits.chars() {
                acc = acc * bf + ch.to_digit(radix).unwrap_or(0) as f64;
            }
            return Some(sign * acc);
        }
    }
    if body.is_empty() {
        return None;
    }
    let (mantissa, exp) = match body.find(['e', 'E']) {
        Some(idx) => (&body[..idx], Some(&body[idx + 1..])),
        None => (body, None),
    };
    if let Some(exp_str) = exp {
        let exp_digits = exp_str
            .strip_prefix('+')
            .or_else(|| exp_str.strip_prefix('-'))
            .unwrap_or(exp_str);
        if exp_digits.is_empty() || !exp_digits.bytes().all(|b| b.is_ascii_digit()) {
            return None;
        }
    }
    let mantissa_ok = if let Some((int_part, frac_part)) = mantissa.split_once('.') {
        !(int_part.is_empty() && frac_part.is_empty())
            && int_part.bytes().all(|b| b.is_ascii_digit())
            && frac_part.bytes().all(|b| b.is_ascii_digit())
    } else {
        !mantissa.is_empty() && mantissa.bytes().all(|b| b.is_ascii_digit())
    };
    if !mantissa_ok {
        return None;
    }
    body.parse::<f64>().ok().map(|v| sign * v)
}

fn format_ecmascript_number(value: f64) -> String {
    if value.is_nan() {
        return "NaN".to_string();
    }
    if value == f64::INFINITY {
        return "Infinity".to_string();
    }
    if value == f64::NEG_INFINITY {
        return "-Infinity".to_string();
    }
    if value == 0.0 {
        return "0".to_string();
    }
    let abs = value.abs();
    let sci = format!("{abs:e}");
    let Some((mantissa, exp_str)) = sci.split_once('e') else {
        return value.to_string();
    };
    let Ok(exp10) = exp_str.parse::<i32>() else {
        return value.to_string();
    };
    let digits_raw: String = mantissa.chars().filter(|&c| c != '.').collect();
    let trimmed = digits_raw.trim_end_matches('0');
    let digits = if trimmed.is_empty() { "0" } else { trimmed };
    let k = digits.len() as i32;
    let n = exp10 + 1;
    let body = if k <= n && n <= 21 {
        format!("{digits}{}", "0".repeat((n - k) as usize))
    } else if 0 < n && n <= 21 {
        let split = n as usize;
        format!("{}.{}", &digits[..split], &digits[split..])
    } else if -6 < n && n <= 0 {
        format!("0.{}{digits}", "0".repeat((-n) as usize))
    } else {
        let suffix = if n > 0 {
            format!("+{}", n - 1)
        } else {
            format!("{}", n - 1)
        };
        if k == 1 {
            format!("{digits}e{suffix}")
        } else {
            format!("{}.{}e{suffix}", &digits[..1], &digits[1..])
        }
    };
    if value.is_sign_negative() {
        format!("-{body}")
    } else {
        body
    }
}

#[test]
fn macro_setvar_getvar_st_numeric_coercion_and_non_numeric_roundtrip() {
    let mut engine = MacroEngine::new(MacroContext::default());
    // ST/JVM 数值字符串归一化契约（含 -0、前导零、进制字面量与科学计数法）
    for (raw, expected) in [
        ("-0", "0"),
        ("007", "7"),
        ("0x1A", "26"),
        ("0b101", "5"),
        ("0o17", "15"),
        ("1e3", "1000"),
    ] {
        let expr = format!("{{{{setvar::a::{raw}}}}}{{{{getvar::a}}}}");
        assert_eq!(engine.apply(&expr), expected, "numeric literal {raw:?}");
    }
    // 反例：非数值字符串原样无损回环（绝不误吞负号/前导零）
    for raw in ["-0x", "abc-0", "007a", "-", "hello -0 world", ""] {
        let expr = format!("{{{{setvar::b::{raw}}}}}{{{{getvar::b}}}}");
        assert_eq!(engine.apply(&expr), raw.trim(), "non-numeric literal {raw:?}");
    }
}

proptest! {
    #[test]
    fn macro_engine_never_panics_on_arbitrary_input(
        input in "(.|\\n){0,256}",
        user_name in "[a-zA-Z0-9_ ]{0,24}",
        char_name in "[a-zA-Z0-9_ ]{0,24}",
    ) {
        let ctx = MacroContext {
            user_name,
            char_name,
            ..MacroContext::default()
        };
        let mut engine = MacroEngine::new(ctx);
        let output = engine.apply(&input);
        prop_assert!(output.len() <= input.len().saturating_mul(64).saturating_add(4096));
    }

    #[test]
    fn macro_setvar_getvar_roundtrip_preserves_alphanumeric_value(
        key in "[a-zA-Z][a-zA-Z0-9_]{0,16}",
        val in "[a-zA-Z0-9 _\\-]{0,40}",
    ) {
        let mut engine = MacroEngine::new(MacroContext::default());
        let expr = format!("{{{{setvar::{key}::{val}}}}}{{{{getvar::{key}}}}}");
        let out = engine.apply(&expr);
        prop_assert_eq!(out, expected_st_getvar_output(&val));
    }

    #[test]
    fn regex_validation_and_execution_never_panic_and_respect_budget(
        pattern in ".{0,64}",
        text in ".{0,128}",
    ) {
        let _ = validate_regex_pattern(&pattern);
        let script = RegexScript {
            id: "prop-rx".to_string(),
            name: "prop".to_string(),
            owner_assistant_id: None,
            group_id: None,
            scope: RegexScope::Global,
            find_regex: pattern,
            replace_string: "X".to_string(),
            trim_strings: vec![],
            placement: vec![RegexPlacement::AiOutput],
            disabled: false,
            min_depth: None,
            max_depth: None,
            sort_order: 0,
        };
        let budget = RegexRunBudget {
            max_input_chars: 1024,
            max_output_chars: 2048,
        };
        let res = RegexEngine::run::<fn(&str) -> String>(
            &text,
            &[script],
            Some(&[RegexPlacement::AiOutput]),
            Some(0),
            Some(budget),
            None,
        );
        prop_assert!(res.text.chars().count() <= budget.max_output_chars + text.chars().count());
    }
}
