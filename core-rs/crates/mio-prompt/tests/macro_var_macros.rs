use mio_model::{PresetEntry, TavernPreset};
use mio_prompt::{
    ChatHistoryLine, MacroContext, MacroEngine, PipelineCard, PipelineConfig, PromptBuilder,
};

fn new_engine() -> MacroEngine {
    MacroEngine::new(MacroContext {
        char_name: "Mio".into(),
        user_name: "Alice".into(),
        ..MacroContext::default()
    })
}

fn preset_entry(
    idx: i32,
    id: &str,
    role: &str,
    content: &str,
    marker: bool,
    depth: Option<i32>,
) -> PresetEntry {
    PresetEntry {
        entry_index: idx,
        identifier: id.into(),
        name: id.into(),
        enabled: true,
        role: role.into(),
        content: content.into(),
        injection_position: depth.map(|_| 1),
        injection_depth: depth,
        injection_order: depth.map(|_| 10),
        system_prompt: depth.is_none(),
        marker,
        forbid_overrides: false,
        mounted: true,
    }
}

#[test]
fn local_variable_macros_and_aliases_positive_paths() {
    let mut eng = new_engine();

    // setvar / getvar / hasvar / varexists
    assert_eq!(eng.apply("{{hasvar::mood}}|{{varexists::mood}}"), "false|false");
    assert_eq!(eng.apply("{{setvar::mood::happy}}"), "");
    assert_eq!(eng.apply("{{getvar::mood}}"), "happy");
    assert_eq!(eng.apply("{{hasvar::mood}}|{{varexists::mood}}"), "true|true");

    // 空字符串值键仍视为存在（按 key existence 判定，不看值）
    assert_eq!(eng.apply("{{setvar::empty::}}"), "");
    assert_eq!(eng.apply("{{getvar::empty}}"), "");
    assert_eq!(eng.apply("{{hasvar::empty}}|{{varexists::empty}}"), "true|true");

    // incvar / decvar：缺失变量从 0 起步
    assert_eq!(eng.apply("{{incvar::counter}}"), "1");
    assert_eq!(eng.apply("{{incvar::counter}}"), "2");
    assert_eq!(eng.apply("{{decvar::counter}}"), "1");
    assert_eq!(eng.apply("{{getvar::counter}}"), "1");
    assert_eq!(eng.apply("{{decvar::neg}}"), "-1");
    assert_eq!(eng.apply("{{decvar::neg}}"), "-2");

    // deletevar / flushvar 删除键并返回空串
    assert_eq!(eng.apply("{{deletevar::mood}}"), "");
    assert_eq!(eng.apply("{{hasvar::mood}}|{{getvar::mood}}"), "false|");
    assert_eq!(eng.apply("{{flushvar::empty}}"), "");
    assert_eq!(eng.apply("{{varexists::empty}}|{{getvar::empty}}"), "false|");
    // 删除不存在的键安全无副作用
    assert_eq!(eng.apply("{{deletevar::never_existed}}{{flushvar::never_existed}}"), "");
}

#[test]
fn extreme_time_utc_offset_and_roll_dice_modifiers_never_overflow_panic() {
    let mut eng = MacroEngine::new(MacroContext {
        now_millis: Some(1_700_000_000_000),
        ..MacroContext::default()
    });
    // 反例：极端 UTC 偏移（hours * 3600 超出 i32 范围）不得触发算术溢出 panic，应安全回退本地时间
    let t_big = eng.apply("{{time::UTC+1000000}}");
    assert!(!t_big.is_empty());
    let t_neg = eng.apply("{{time::UTC-1000000}}");
    assert!(!t_neg.is_empty());

    // 反例：i64::MAX 修正值掷骰子不得触发加法溢出 panic
    let r_max = eng.apply("{{roll::1d6+9223372036854775807}}");
    assert_eq!(r_max, i64::MAX.to_string());
    let r_min = eng.apply("{{roll::1d6-9223372036854775807}}");
    assert!(!r_min.is_empty());
}

#[test]
fn global_variable_macros_and_aliases_positive_paths() {
    let mut eng = new_engine();

    assert_eq!(
        eng.apply("{{hasglobalvar::g}}|{{globalvarexists::g}}"),
        "false|false"
    );
    assert_eq!(eng.apply("{{setglobalvar::g::hello}}"), "");
    assert_eq!(eng.apply("{{getglobalvar::g}}"), "hello");
    assert_eq!(
        eng.apply("{{hasglobalvar::g}}|{{globalvarexists::g}}"),
        "true|true"
    );

    // 全局空值键存在性
    assert_eq!(eng.apply("{{setglobalvar::gempty::}}"), "");
    assert_eq!(
        eng.apply("{{hasglobalvar::gempty}}|{{globalvarexists::gempty}}|{{getglobalvar::gempty}}"),
        "true|true|"
    );

    // addglobalvar / incglobalvar / decglobalvar
    assert_eq!(eng.apply("{{addglobalvar::g::!}}"), "");
    assert_eq!(eng.apply("{{getglobalvar::g}}"), "hello!");
    assert_eq!(eng.apply("{{incglobalvar::gn}}"), "1");
    assert_eq!(eng.apply("{{incglobalvar::gn}}"), "2");
    assert_eq!(eng.apply("{{decglobalvar::gn}}"), "1");
    assert_eq!(eng.apply("{{decglobalvar::gneg}}"), "-1");
    assert_eq!(eng.apply("{{addglobalvar::gn::4.5}}"), "");
    assert_eq!(eng.apply("{{getglobalvar::gn}}"), "5.5");

    // deleteglobalvar / flushglobalvar
    assert_eq!(eng.apply("{{deleteglobalvar::g}}"), "");
    assert_eq!(
        eng.apply("{{hasglobalvar::g}}|{{getglobalvar::g}}"),
        "false|"
    );
    assert_eq!(eng.apply("{{flushglobalvar::gempty}}"), "");
    assert_eq!(eng.apply("{{globalvarexists::gempty}}"), "false");
    assert_eq!(
        eng.apply("{{deleteglobalvar::missing}}{{flushglobalvar::missing}}"),
        ""
    );
}

#[test]
fn add_inc_dec_semantics_match_kotlin_numeric_json_array_and_string_concat() {
    let mut eng = new_engine();

    // 1) 数值相加（含缺失起算、浮点、负数、空串加 0、数值读出归一化）
    assert_eq!(eng.apply("{{addvar::n::10}}{{getvar::n}}"), "10");
    assert_eq!(eng.apply("{{addvar::n::2.5}}{{getvar::n}}"), "12.5");
    assert_eq!(eng.apply("{{addvar::n::-12.5}}{{getvar::n}}"), "0");
    assert_eq!(eng.apply("{{setvar::padded::007}}{{getvar::padded}}"), "7");
    assert_eq!(eng.apply("{{setvar::negz::-0}}{{getvar::negz}}"), "0");
    assert_eq!(eng.apply("{{setvar::num::10}}{{addvar::num::}}{{getvar::num}}"), "10");

    // Infinity + -Infinity = NaN -> 不覆写旧值且返回空串（对齐 MacroVariables.kt:80）
    assert_eq!(eng.apply("{{setvar::inf::Infinity}}"), "");
    assert_eq!(eng.apply("{{addvar::inf::-Infinity}}"), "");
    assert_eq!(eng.apply("{{getvar::inf}}"), "Infinity");

    // 2) JSON 数组 push（局部 + 全局 + inc/dec 推数值 + addvar 推字符串）
    assert_eq!(eng.apply("{{setvar::arr::[]}}"), "");
    assert_eq!(eng.apply("{{addvar::arr::first}}"), "");
    assert_eq!(eng.apply("{{getvar::arr}}"), r#"["first"]"#);
    assert_eq!(eng.apply("{{addvar::arr::42}}"), "");
    assert_eq!(eng.apply("{{getvar::arr}}"), r#"["first","42"]"#);
    assert_eq!(eng.apply("{{incvar::arr}}"), r#"["first","42",1]"#);
    assert_eq!(eng.apply("{{decvar::arr}}"), r#"["first","42",1,-1]"#);

    assert_eq!(eng.apply("{{setglobalvar::garr::[1.0, \"a\", true, null]}}"), "");
    assert_eq!(eng.apply("{{addglobalvar::garr::tail}}"), "");
    assert_eq!(
        eng.apply("{{getglobalvar::garr}}"),
        r#"[1,"a",true,null,"tail"]"#
    );
    assert_eq!(
        eng.apply("{{incglobalvar::garr}}"),
        r#"[1,"a",true,null,"tail",1]"#
    );

    // JSON 对象与残缺 JSON 不是数组 -> 走字符串拼接（同时覆盖单花括号 `}` 紧邻宏闭合 `}}` 的边界）
    assert_eq!(eng.apply(r#"{{setvar::obj::{"a":1}}}{{addvar::obj::!}}{{getvar::obj}}"#), r#"{"a":1}!"#);
    assert_eq!(eng.apply(r#"{{setvar::nested::{"a":{"b":1}}}}{{getvar::nested}}"#), r#"{"a":{"b":1}}"#);
    assert_eq!(eng.apply("{{setvar::broken::[1,2}}{{addvar::broken::x}}{{getvar::broken}}"), "[1,2x");
    assert_eq!(eng.apply("{{setvar::unclosed_brace::{abc}}{{getvar::unclosed_brace}}"), "{abc");

    // 3) 字符串拼接（含非数字 inc/dec、0 视作 falsy 拼接、缺失变量拼接、数字 + 非数字拼接）
    assert_eq!(eng.apply("{{setvar::bad::xx}}"), "");
    assert_eq!(eng.apply("{{incvar::bad}}"), "xx1");
    assert_eq!(eng.apply("{{decvar::bad}}"), "xx1-1");
    assert_eq!(eng.apply("{{getvar::bad}}"), "xx1-1");

    assert_eq!(eng.apply("{{setvar::zero::0}}{{addvar::zero::abc}}{{getvar::zero}}"), "abc");
    assert_eq!(eng.apply("{{setvar::five::5}}{{addvar::five::abc}}{{getvar::five}}"), "5abc");
    assert_eq!(eng.apply("{{addvar::fresh::head}}{{getvar::fresh}}"), "head");
}

#[test]
fn replays_kotlin_macro_golden_variable_sequence_verbatim() {
    let mut eng = new_engine();
    let steps = [
        ("{{setvar::name::Alice}}", ""),
        ("{{getvar::name}}", "Alice"),
        ("{{addvar::name:: Smith}}", ""),
        ("{{getvar::name}}", "AliceSmith"),
        ("{{setvar::name::  Bob  }}{{getvar::name}}", "Bob"),
        ("{{incvar::n}}", "1"),
        ("{{incvar::n}}", "2"),
        ("{{decvar::n}}", "1"),
        ("{{getvar::n}}", "1"),
        ("{{setvar::bad::xx}}", ""),
        ("{{incvar::bad}}", "xx1"),
        ("{{getvar::bad}}", "xx1"),
        ("{{decvar::bad}}", "xx1-1"),
        ("{{getvar::bad}}", "xx1-1"),
        ("{{deletevar::n}}", ""),
        ("{{getvar::n}}", ""),
        ("{{setglobalvar::g:: v }}", ""),
        ("{{getglobalvar::g}}", "v"),
        ("{{addglobalvar::g::+}}", ""),
        ("{{getglobalvar::g}}", "v+"),
        ("{{incglobalvar::gn}}", "1"),
        ("{{incglobalvar::gn}}", "2"),
        ("{{decglobalvar::gn}}", "1"),
        ("{{getglobalvar::gn}}", "1"),
        ("{{setglobalvar::sbad::zz}}", ""),
        ("{{incglobalvar::sbad}}", "zz1"),
        ("{{getglobalvar::sbad}}", "zz1"),
        ("{{deleteglobalvar::gn}}", ""),
        ("{{getglobalvar::gn}}", ""),
        ("{{getvar::missing}}", ""),
        ("{{addvar::fresh::head}}", ""),
        ("{{getvar::fresh}}", "head"),
    ];
    for (input, expected) in steps {
        assert_eq!(eng.apply(input), expected, "step input: {input}");
    }
    assert_eq!(eng.ctx.local_vars.get("name").map(String::as_str), Some("Bob"));
    assert_eq!(eng.ctx.local_vars.get("bad").map(String::as_str), Some("xx1-1"));
    assert_eq!(eng.ctx.local_vars.get("fresh").map(String::as_str), Some("head"));
    assert!(!eng.ctx.local_vars.contains_key("n"));
    assert_eq!(eng.ctx.global_vars.get("g").map(String::as_str), Some("v+"));
    assert_eq!(eng.ctx.global_vars.get("sbad").map(String::as_str), Some("zz1"));
    assert!(!eng.ctx.global_vars.contains_key("gn"));
}

#[test]
fn whitespace_trimming_case_insensitivity_and_nested_macros() {
    let mut eng = new_engine();

    assert_eq!(eng.apply("{{SETVAR::  spaced  ::  v +  }}{{GeTvAr:: spaced }}"), "v +");
    assert_eq!(eng.apply("{{HasVar:: spaced }}|{{VarExists:: spaced }}"), "true|true");
    assert_eq!(eng.apply("{{INCVAR::c}}{{DECVAR::c}}{{DELETEVAR::spaced}}{{HASVAR::spaced}}"), "10false");
    assert_eq!(
        eng.apply("{{SetGlobalVar:: G :: 10 }}{{AddGlobalVar:: G :: 5 }}{{IncGlobalVar:: G }}|{{DecGlobalVar:: G }}|{{GlobalVarExists:: G }}{{FlushGlobalVar:: G }}{{HasGlobalVar:: G }}"),
        "16|15|truefalse"
    );

    // 嵌套变量名 + 嵌套值求值（对齐 macro_engine_golden.json:71）
    assert_eq!(
        eng.apply("Result: {{setvar::addvname::test}}{{addvar::{{getvar::addvname}}::{{setvar::test::5}}{{getvar::test}}}}{{getvar::test}}"),
        "Result: 10"
    );

    // 值内含 `::` 时经由变量复制不静默截断
    eng.ctx.local_vars.insert("colon".into(), "std::string".into());
    assert_eq!(
        eng.apply("{{setvar::copied::{{getvar::colon}}}}{{getvar::copied}}"),
        "std::string"
    );
}

#[test]
fn negative_empty_variable_names_and_missing_args_do_not_mutate() {
    let mut eng = new_engine();

    // 空变量名与纯空白变量名：不写入 map，返回安全空值 / false
    assert_eq!(eng.apply("{{setvar::::foo}}"), "");
    assert_eq!(eng.apply("{{setvar::   ::foo}}"), "");
    assert_eq!(eng.apply("{{addvar::::1}}"), "");
    assert_eq!(eng.apply("{{incvar::}}"), "");
    assert_eq!(eng.apply("{{incvar::   }}"), "");
    assert_eq!(eng.apply("{{decvar::}}"), "");
    assert_eq!(eng.apply("{{getvar::}}"), "");
    assert_eq!(eng.apply("{{hasvar::}}"), "false");
    assert_eq!(eng.apply("{{varexists::}}"), "false");
    assert_eq!(eng.apply("{{deletevar::}}"), "");
    assert_eq!(eng.apply("{{flushvar::}}"), "");

    assert_eq!(eng.apply("{{setglobalvar::::foo}}"), "");
    assert_eq!(eng.apply("{{setglobalvar::   ::foo}}"), "");
    assert_eq!(eng.apply("{{addglobalvar::::1}}"), "");
    assert_eq!(eng.apply("{{incglobalvar::}}"), "");
    assert_eq!(eng.apply("{{decglobalvar::}}"), "");
    assert_eq!(eng.apply("{{getglobalvar::}}"), "");
    assert_eq!(eng.apply("{{hasglobalvar::}}"), "false");
    assert_eq!(eng.apply("{{globalvarexists::}}"), "false");
    assert_eq!(eng.apply("{{deleteglobalvar::}}"), "");
    assert_eq!(eng.apply("{{flushglobalvar::}}"), "");

    assert!(eng.ctx.local_vars.is_empty(), "local_vars leaked: {:?}", eng.ctx.local_vars);
    assert!(eng.ctx.global_vars.is_empty(), "global_vars leaked: {:?}", eng.ctx.global_vars);

    // 缺少必填参数：保留原文且不污染变量表（对齐 macro_golden.json:373）
    assert_eq!(eng.apply("{{setvar::only}}|{{getvar::only}}"), "{{setvar::only}}|");
    assert_eq!(eng.apply("{{addvar::only}}"), "{{addvar::only}}");
    assert_eq!(eng.apply("{{setglobalvar::only}}"), "{{setglobalvar::only}}");
    assert_eq!(eng.apply("{{addglobalvar::only}}"), "{{addglobalvar::only}}");
    assert_eq!(eng.apply("{{incvar}}|{{decvar}}|{{getvar}}|{{hasvar}}|{{deletevar}}"), "{{incvar}}|{{decvar}}|{{getvar}}|{{hasvar}}|{{deletevar}}");
    assert!(eng.ctx.local_vars.is_empty());
    assert!(eng.ctx.global_vars.is_empty());
}

#[test]
fn negative_lazy_if_untaken_branches_never_fire_variable_side_effects() {
    let mut eng = new_engine();
    eng.apply("{{setvar::keep::alive}}{{setglobalvar::gkeep::solid}}");

    // 行内 if 假分支不执行副作用
    assert_eq!(eng.apply("{{if::false::{{incvar::n}}::ok}}"), "ok");
    assert_eq!(eng.apply("{{if::0::{{decvar::n}}::zero}}"), "zero");
    assert_eq!(eng.apply("{{if::off::{{incvar::n}}::off}}"), "off");
    assert_eq!(eng.apply("{{if::::{{incvar::n}}::empty}}"), "empty");
    // if 与 :: 间带空白同样走惰性切分
    assert_eq!(eng.apply("{{if ::false::{{incvar::n}}::ok}}"), "ok");
    // 行内 if 真分支跳过 else 副作用
    assert_eq!(eng.apply("{{if::true::ok::{{decvar::n}}{{deletevar::keep}}{{setglobalvar::leak::1}}}}"), "ok");
    // 行内 if 假分支含多种局部/全局副作用均不触发
    assert_eq!(
        eng.apply("{{if::false::{{deletevar::keep}}{{flushvar::keep}}{{addvar::keep::bad}}{{setglobalvar::leak::1}}{{incglobalvar::gn}}{{decglobalvar::gn}}{{deleteglobalvar::gkeep}}::safe}}"),
        "safe"
    );
    // 嵌套行内 if 在未命中分支内不触发副作用
    assert_eq!(eng.apply("{{if::false::{{if::true::{{incvar::n}}::x}}::ok}}"), "ok");
    // 块级 if 未命中分支不触发副作用
    assert_eq!(
        eng.apply("{{if {{hasvar::missing}}}}{{incvar::n}}{{deletevar::keep}}{{setglobalvar::leak::1}}{{else}}fallback{{/if}}"),
        "fallback"
    );
    // 块级 if 内嵌行内 if 时外层 else 匹配正确
    assert_eq!(
        eng.apply("{{if 0}}{{if::1::{{incvar::n}}}}{{if ::1::{{incglobalvar::gn}}}}{{else}}outer{{/if}}"),
        "outer"
    );

    assert!(!eng.ctx.local_vars.contains_key("n"));
    assert_eq!(eng.ctx.local_vars.get("keep").map(String::as_str), Some("alive"));
    assert!(!eng.ctx.global_vars.contains_key("leak"));
    assert!(!eng.ctx.global_vars.contains_key("gn"));
    assert_eq!(eng.ctx.global_vars.get("gkeep").map(String::as_str), Some("solid"));

    // 正例对照：命中分支正常执行副作用
    assert_eq!(
        eng.apply("{{if::{{hasvar::keep}}::{{incvar::taken}}::{{incvar::untaken}}}}"),
        "1"
    );
    assert_eq!(eng.ctx.local_vars.get("taken").map(String::as_str), Some("1"));
    assert!(!eng.ctx.local_vars.contains_key("untaken"));
}

#[test]
fn negative_local_and_global_namespaces_are_strictly_isolated() {
    let mut eng = new_engine();

    eng.apply("{{setvar::x::1}}{{setglobalvar::y::2}}");
    assert_eq!(eng.apply("{{getvar::x}}|{{getglobalvar::x}}|{{hasglobalvar::x}}|{{globalvarexists::x}}"), "1||false|false");
    assert_eq!(eng.apply("{{getglobalvar::y}}|{{getvar::y}}|{{hasvar::y}}|{{varexists::y}}"), "2||false|false");

    // 同名键在局部与全局各自独立读写删
    eng.apply("{{setvar::same::10}}{{setglobalvar::same::100}}");
    assert_eq!(eng.apply("{{incvar::same}}|{{decglobalvar::same}}"), "11|99");
    assert_eq!(eng.apply("{{deletevar::same}}{{hasvar::same}}|{{hasglobalvar::same}}|{{getglobalvar::same}}"), "false|true|99");
    assert_eq!(eng.apply("{{setvar::same::loc}}{{deleteglobalvar::same}}{{hasvar::same}}|{{getvar::same}}|{{hasglobalvar::same}}"), "true|loc|false");
}

#[test]
fn find_unresolved_detects_both_bare_and_argumented_macros() {
    // 反例：未解析的带参宏与裸宏均必须被抓出，不能漏报
    assert_eq!(
        MacroEngine::find_unresolved("ok {{unknown::a::b}} and {{missing_macro}} done"),
        vec!["missing_macro".to_string(), "unknown".to_string()]
    );
    // 正例：干净文本与普通 JSON 大括号不误报
    assert!(MacroEngine::find_unresolved(r#"plain {"a": {"b": 1}}"#).is_empty());
}

#[test]
fn end_to_end_prompt_builder_expands_all_variable_macros_with_zero_leaks() {
    let preset = TavernPreset {
        id: "var-e2e".into(),
        name: "VarE2E".into(),
        squash_system_messages: true,
        entries: vec![
            preset_entry(
                0,
                "main",
                "system",
                concat!(
                    "Init {{char}}/{{user}}.",
                    "{{setvar::step::1}}{{addvar::step::2}}",
                    "{{setvar::tags::[\"core\"]}}{{addvar::tags::rust}}",
                    "{{setvar::temp::dropme}}{{setvar::temp2::dropme2}}",
                    "{{setglobalvar::gcount::10}}{{addglobalvar::gcount::5}}",
                    "{{setglobalvar::gtemp::bye}}{{setglobalvar::gtemp2::bye2}}",
                    "{{if::false::{{incvar::never}}{{setglobalvar::gleak::bad}}::}}",
                    " step={{incvar::step}} dec={{decvar::step}}",
                    " has={{hasvar::temp}}/{{varexists::temp2}}",
                    " g={{incglobalvar::gcount}}/{{decglobalvar::gcount}}",
                    " ghas={{hasglobalvar::gtemp}}/{{globalvarexists::gtemp2}}"
                ),
                false,
                None,
            ),
            preset_entry(
                1,
                "charDescription",
                "system",
                concat!(
                    "{{deletevar::temp}}{{flushvar::temp2}}",
                    "{{deleteglobalvar::gtemp}}{{flushglobalvar::gtemp2}}",
                    "tags={{getvar::tags}}",
                    " afterDel={{hasvar::temp}}/{{varexists::temp2}}",
                    " afterGDel={{hasglobalvar::gtemp}}/{{globalvarexists::gtemp2}}",
                    " gval={{getglobalvar::gcount}}",
                    " never={{hasvar::never}}/{{hasglobalvar::gleak}}"
                ),
                false,
                None,
            ),
            preset_entry(2, "chatHistory", "system", "", true, None),
            preset_entry(
                3,
                "reminder",
                "system",
                "final step={{getvar::step}} global={{getglobalvar::gcount}}",
                false,
                Some(1),
            ),
        ],
    };

    let card = PipelineCard {
        name: "Mio".into(),
        ..PipelineCard::default()
    };
    let history = vec![
        ChatHistoryLine {
            role: "user".into(),
            content: "Hello Mio".into(),
            ..ChatHistoryLine::default()
        },
        ChatHistoryLine {
            role: "assistant".into(),
            content: "Hi Alice".into(),
            ..ChatHistoryLine::default()
        },
        ChatHistoryLine {
            role: "user".into(),
            content: "Next turn".into(),
            ..ChatHistoryLine::default()
        },
    ];
    let cfg = PipelineConfig {
        user_name: "Alice".into(),
        ..PipelineConfig::default()
    };

    let res = PromptBuilder::build(&card, Some(&preset), &history, &cfg);
    assert!(
        res.unresolved.is_empty(),
        "unexpected unresolved macros: {:?}",
        res.unresolved
    );
    for msg in &res.messages {
        assert!(
            !msg.content.contains("{{") && !msg.content.contains("}}"),
            "leaked literal macro braces in slot {}: {}",
            msg.slot,
            msg.content
        );
    }

    assert_eq!(res.messages[0].role, "system");
    assert!(
        res.messages[0].content.contains(
            "Init Mio/Alice. step=4 dec=3 has=true/true g=16/15 ghas=true/true"
        ),
        "unexpected main content: {}",
        res.messages[0].content
    );
    assert!(
        res.messages[0].content.contains(
            r#"tags=["core","rust"] afterDel=false/false afterGDel=false/false gval=15 never=false/false"#
        ),
        "unexpected desc content: {}",
        res.messages[0].content
    );
    assert_eq!(res.messages[3].role, "system");
    assert_eq!(res.messages[3].content, "final step=3 global=15");
}
