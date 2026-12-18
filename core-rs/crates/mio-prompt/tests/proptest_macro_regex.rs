use mio_model::{RegexPlacement, RegexScope, RegexScript};
use mio_prompt::{validate_regex_pattern, MacroContext, MacroEngine, RegexEngine, RegexRunBudget};
use proptest::prelude::*;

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
        prop_assert_eq!(out, val.trim());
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
