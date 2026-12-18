#![no_main]

use libfuzzer_sys::fuzz_target;
use mio_prompt::{validate_regex_pattern, MacroContext, MacroEngine};

fuzz_target!(|data: &[u8]| {
    if let Ok(input) = std::str::from_utf8(data) {
        let mut engine = MacroEngine::new(MacroContext::default());
        let _ = engine.apply(input);
        let _ = validate_regex_pattern(input);
    }
});
