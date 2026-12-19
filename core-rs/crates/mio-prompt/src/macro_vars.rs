use serde_json::Value;
use std::borrow::Cow;
use std::collections::HashMap;

pub(crate) const MAX_VAR_VALUE_BYTES: usize = 256 * 1024;
pub(crate) const MAX_VAR_ENTRIES: usize = 512;

fn truncate_utf8_bytes(s: &str, max_bytes: usize) -> &str {
    if s.len() <= max_bytes {
        return s;
    }
    let mut end = max_bytes;
    while end > 0 && !s.is_char_boundary(end) {
        end -= 1;
    }
    &s[..end]
}

fn store_bounded(store: &mut HashMap<String, String>, key: &str, value: String) -> String {
    let bounded = if value.len() > MAX_VAR_VALUE_BYTES {
        truncate_utf8_bytes(&value, MAX_VAR_VALUE_BYTES).to_string()
    } else {
        value
    };
    if store.contains_key(key) || store.len() < MAX_VAR_ENTRIES {
        store.insert(key.to_string(), bounded.clone());
    }
    bounded
}

/// 变量宏派发结果：区分“不是变量宏”与“是变量宏但可能因缺参保原文”。
pub(crate) enum VarMacroResult {
    NotVarMacro,
    Handled(Option<String>),
}

enum VarVal {
    Str(String),
    Num(f64),
}

enum AddInput<'a> {
    Str(&'a str),
    Num(f64),
}

/// 按 ST `MacroRegistry` + `VariableMacros.kt` 语义分派全部 14 个变量宏及 4 个别名。
pub(crate) fn eval_var_macro(
    name: &str,
    args: &[&str],
    local_vars: &mut HashMap<String, String>,
    global_vars: &mut HashMap<String, String>,
) -> VarMacroResult {
    match name {
        // ── 局部变量宏 ──
        "setvar" => VarMacroResult::Handled(exec_set(local_vars, args)),
        "getvar" => VarMacroResult::Handled(exec_get(local_vars, args)),
        "addvar" => VarMacroResult::Handled(exec_add(local_vars, args)),
        "incvar" => VarMacroResult::Handled(exec_inc(local_vars, args)),
        "decvar" => VarMacroResult::Handled(exec_dec(local_vars, args)),
        "hasvar" | "varexists" => VarMacroResult::Handled(exec_has(local_vars, args)),
        "deletevar" | "flushvar" => VarMacroResult::Handled(exec_delete(local_vars, args)),

        // ── 全局变量宏 ──
        "setglobalvar" => VarMacroResult::Handled(exec_set(global_vars, args)),
        "getglobalvar" => VarMacroResult::Handled(exec_get(global_vars, args)),
        "addglobalvar" => VarMacroResult::Handled(exec_add(global_vars, args)),
        "incglobalvar" => VarMacroResult::Handled(exec_inc(global_vars, args)),
        "decglobalvar" => VarMacroResult::Handled(exec_dec(global_vars, args)),
        "hasglobalvar" | "globalvarexists" => VarMacroResult::Handled(exec_has(global_vars, args)),
        "deleteglobalvar" | "flushglobalvar" => {
            VarMacroResult::Handled(exec_delete(global_vars, args))
        }

        _ => VarMacroResult::NotVarMacro,
    }
}

fn exec_set(store: &mut HashMap<String, String>, args: &[&str]) -> Option<String> {
    if args.len() < 2 {
        return None;
    }
    let key = js_trim(args[0]);
    if !key.is_empty() {
        let joined = join_value_args(args);
        let value = js_trim(&joined);
        store_bounded(store, key, value.to_string());
    }
    Some(String::new())
}

fn exec_get(store: &HashMap<String, String>, args: &[&str]) -> Option<String> {
    if args.is_empty() {
        return None;
    }
    let key = js_trim(args[0]);
    Some(var_get(store, key))
}

fn exec_add(store: &mut HashMap<String, String>, args: &[&str]) -> Option<String> {
    if args.len() < 2 {
        return None;
    }
    let key = js_trim(args[0]);
    if !key.is_empty() {
        let joined = join_value_args(args);
        let value = js_trim(&joined);
        var_add_impl(store, key, AddInput::Str(value));
    }
    Some(String::new())
}

fn exec_inc(store: &mut HashMap<String, String>, args: &[&str]) -> Option<String> {
    if args.is_empty() {
        return None;
    }
    let key = js_trim(args[0]);
    if key.is_empty() {
        return Some(String::new());
    }
    Some(var_add_impl(store, key, AddInput::Num(1.0)))
}

fn exec_dec(store: &mut HashMap<String, String>, args: &[&str]) -> Option<String> {
    if args.is_empty() {
        return None;
    }
    let key = js_trim(args[0]);
    if key.is_empty() {
        return Some(String::new());
    }
    Some(var_add_impl(store, key, AddInput::Num(-1.0)))
}

fn exec_has(store: &HashMap<String, String>, args: &[&str]) -> Option<String> {
    if args.is_empty() {
        return None;
    }
    let key = js_trim(args[0]);
    let exists = !key.is_empty() && store.contains_key(key);
    Some(if exists { "true" } else { "false" }.to_string())
}

fn exec_delete(store: &mut HashMap<String, String>, args: &[&str]) -> Option<String> {
    if args.is_empty() {
        return None;
    }
    let key = js_trim(args[0]);
    if !key.is_empty() {
        store.remove(key);
    }
    Some(String::new())
}

fn join_value_args<'a>(args: &[&'a str]) -> Cow<'a, str> {
    if args.len() == 2 {
        Cow::Borrowed(args[1])
    } else {
        Cow::Owned(args[1..].join("::"))
    }
}

/// ST `getVariable`：缺失 → `""`；纯空白字符串原样返回；数值串转为 `Num` 再经 `js_number_to_string` 归一。
fn var_get(store: &HashMap<String, String>, name: &str) -> String {
    if name.is_empty() {
        return String::new();
    }
    match var_get_typed(store, name) {
        VarVal::Str(s) => s,
        VarVal::Num(n) => js_number_to_string(n),
    }
}

fn var_get_typed(store: &HashMap<String, String>, name: &str) -> VarVal {
    let Some(v) = store.get(name) else {
        return VarVal::Str(String::new());
    };
    if js_trim(v).is_empty() {
        return VarVal::Str(v.clone());
    }
    let num = js_to_number(v);
    if num.is_nan() {
        VarVal::Str(v.clone())
    } else {
        VarVal::Num(num)
    }
}

/// 1:1 对齐 `MacroVariables.kt#MapVariableStore.add`：
/// 1. `current = get(name) || 0`
/// 2. 现值为合法 JSON 数组串 → push 元素后以紧凑 JSON 存回并返回
/// 3. 任一侧 `jsToNumber` 为 `NaN` → 字符串拼接 `${current || ''}${value}`
/// 4. 双数值相加；若和为 `NaN` 则不写入并返回 `""`
fn var_add_impl(store: &mut HashMap<String, String>, name: &str, input: AddInput<'_>) -> String {
    if name.is_empty() {
        return String::new();
    }
    let got = var_get_typed(store, name);
    let current = if var_truthy(&got) {
        got
    } else {
        VarVal::Num(0.0)
    };

    if let VarVal::Str(ref s) = current {
        if let Ok(Value::Array(mut arr)) = serde_json::from_str::<Value>(s) {
            let elem = match input {
                AddInput::Str(v) => Value::String(v.to_string()),
                AddInput::Num(n) => serde_json::Number::from_f64(n)
                    .map(Value::Number)
                    .unwrap_or(Value::Null),
            };
            arr.push(elem);
            let serialized = json_stringify_value(&Value::Array(arr));
            if serialized.len() > MAX_VAR_VALUE_BYTES {
                return s.clone();
            }
            return store_bounded(store, name, serialized);
        }
    }

    let inc_num = match input {
        AddInput::Str(v) => js_to_number(v),
        AddInput::Num(n) => n,
    };
    let cur_num = match &current {
        VarVal::Num(n) => *n,
        VarVal::Str(s) => js_to_number(s),
    };

    if inc_num.is_nan() || cur_num.is_nan() {
        let prefix = if var_truthy(&current) {
            var_to_string(&current)
        } else {
            String::new()
        };
        let suffix = match input {
            AddInput::Str(v) => v.to_string(),
            AddInput::Num(n) => js_number_to_string(n),
        };
        let combined = if prefix.len() >= MAX_VAR_VALUE_BYTES {
            prefix
        } else {
            let avail = MAX_VAR_VALUE_BYTES - prefix.len();
            format!("{prefix}{}", truncate_utf8_bytes(&suffix, avail))
        };
        return store_bounded(store, name, combined);
    }

    let new_value = cur_num + inc_num;
    if new_value.is_nan() {
        return String::new();
    }
    let formatted = js_number_to_string(new_value);
    store_bounded(store, name, formatted)
}

fn var_truthy(val: &VarVal) -> bool {
    match val {
        VarVal::Str(s) => !s.is_empty(),
        VarVal::Num(n) => *n != 0.0 && !n.is_nan(),
    }
}

fn var_to_string(val: &VarVal) -> String {
    match val {
        VarVal::Str(s) => s.clone(),
        VarVal::Num(n) => js_number_to_string(*n),
    }
}

/// JS `String.prototype.trim`（覆盖 Unicode 空白、NBSP 与 BOM）。
pub(crate) fn js_trim(s: &str) -> &str {
    s.trim_matches(|c: char| c.is_whitespace() || c == '\u{00A0}' || c == '\u{FEFF}')
}

/// JS `Number(str)`（1:1 对齐 `MacroCoercion.kt#jsToNumber`）。
pub(crate) fn js_to_number(value: &str) -> f64 {
    let s = js_trim(value);
    if s.is_empty() {
        return 0.0;
    }
    let (sign, body) = if let Some(rest) = s.strip_prefix('+') {
        (1.0, rest)
    } else if let Some(rest) = s.strip_prefix('-') {
        (-1.0, rest)
    } else {
        (1.0, s)
    };
    if body == "Infinity" {
        return sign * f64::INFINITY;
    }
    let radix = if body.len() >= 2 && body.as_bytes()[0] == b'0' {
        match body.as_bytes()[1] {
            b'x' | b'X' => Some(16),
            b'b' | b'B' => Some(2),
            b'o' | b'O' => Some(8),
            _ => None,
        }
    } else {
        None
    };
    if let Some(base) = radix {
        let digits = &body[2..];
        if digits.is_empty() || !digits.chars().all(|c| c.is_digit(base)) {
            return f64::NAN;
        }
        if let Ok(v) = u128::from_str_radix(digits, base) {
            return sign * (v as f64);
        }
        let mut acc = 0.0f64;
        let bf = base as f64;
        for ch in digits.chars() {
            let d = ch.to_digit(base).unwrap_or(0) as f64;
            acc = acc * bf + d;
        }
        return sign * acc;
    }
    if !is_js_decimal(body) {
        return f64::NAN;
    }
    body.parse::<f64>().map(|v| sign * v).unwrap_or(f64::NAN)
}

fn is_js_decimal(body: &str) -> bool {
    if body.is_empty() {
        return false;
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
            return false;
        }
    }
    if let Some((int_part, frac_part)) = mantissa.split_once('.') {
        if int_part.is_empty() && frac_part.is_empty() {
            return false;
        }
        int_part.bytes().all(|b| b.is_ascii_digit())
            && frac_part.bytes().all(|b| b.is_ascii_digit())
    } else {
        !mantissa.is_empty() && mantissa.bytes().all(|b| b.is_ascii_digit())
    }
}

/// ECMAScript `Number.prototype.toString(10)`（1:1 对齐 `MacroCoercion.kt#jsToString`）。
pub(crate) fn js_number_to_string(value: f64) -> String {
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

/// 紧凑 `JSON.stringify`：数字统一走 `js_number_to_string`（避免 `1.0` 写成 `1.0` 而非 `1`）。
fn json_stringify_value(val: &Value) -> String {
    match val {
        Value::Null => "null".to_string(),
        Value::Bool(b) => if *b { "true" } else { "false" }.to_string(),
        Value::Number(num) => {
            if let Some(i) = num.as_i64() {
                i.to_string()
            } else if let Some(u) = num.as_u64() {
                u.to_string()
            } else if let Some(f) = num.as_f64() {
                js_number_to_string(f)
            } else {
                num.to_string()
            }
        }
        Value::String(s) => serde_json::to_string(s).unwrap_or_else(|_| "\"\"".to_string()),
        Value::Array(items) => {
            let parts: Vec<String> = items.iter().map(json_stringify_value).collect();
            format!("[{}]", parts.join(","))
        }
        Value::Object(map) => {
            let parts: Vec<String> = map
                .iter()
                .map(|(k, v)| {
                    let ks = serde_json::to_string(k).unwrap_or_else(|_| "\"\"".to_string());
                    format!("{ks}:{}", json_stringify_value(v))
                })
                .collect();
            format!("{{{}}}", parts.join(","))
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn js_to_number_matches_ecmascript_and_kotlin_coercion() {
        assert_eq!(js_to_number("5"), 5.0);
        assert_eq!(js_to_number("  5.5  "), 5.5);
        assert_eq!(js_to_number("\u{00A0}5\u{FEFF}"), 5.0);
        assert_eq!(js_to_number(".5"), 0.5);
        assert_eq!(js_to_number("5."), 5.0);
        assert_eq!(js_to_number("1e3"), 1000.0);
        assert_eq!(js_to_number("-7"), -7.0);
        assert_eq!(js_to_number("+7"), 7.0);
        assert_eq!(js_to_number(""), 0.0);
        assert_eq!(js_to_number("   "), 0.0);
        assert_eq!(js_to_number("0x1A"), 26.0);
        assert_eq!(js_to_number("0b101"), 5.0);
        assert_eq!(js_to_number("0o17"), 15.0);
        assert_eq!(js_to_number("Infinity"), f64::INFINITY);
        assert_eq!(js_to_number("-Infinity"), f64::NEG_INFINITY);
        // 反例：非 JS 数值字面量一律 NaN
        for bad in [
            "abc", "1d", "1f", "0x", "0xZ", "0x1p3", "1e", "1_000", "1 2", "infinity", "inf",
            "NaN", ".", "+", "-",
        ] {
            assert!(js_to_number(bad).is_nan(), "expected NaN for {bad:?}");
        }
    }

    #[test]
    fn js_number_to_string_matches_ecmascript() {
        assert_eq!(js_number_to_string(5.0), "5");
        assert_eq!(js_number_to_string(100.0), "100");
        assert_eq!(js_number_to_string(1.234e7), "12340000");
        assert_eq!(js_number_to_string(0.001), "0.001");
        assert_eq!(js_number_to_string(1e-6), "0.000001");
        assert_eq!(js_number_to_string(1e-7), "1e-7");
        assert_eq!(js_number_to_string(1e20), "100000000000000000000");
        assert_eq!(js_number_to_string(1e21), "1e+21");
        assert_eq!(js_number_to_string(0.0), "0");
        assert_eq!(js_number_to_string(-0.0), "0");
        assert_eq!(js_number_to_string(-3.25), "-3.25");
        assert_eq!(js_number_to_string(f64::NAN), "NaN");
        assert_eq!(js_number_to_string(f64::INFINITY), "Infinity");
        assert_eq!(js_number_to_string(f64::NEG_INFINITY), "-Infinity");
    }
}
