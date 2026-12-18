#![no_main]

use libfuzzer_sys::fuzz_target;
use mio_model::{ChatMessage, SessionConfig};

fuzz_target!(|data: &[u8]| {
    let _ = serde_json::from_slice::<ChatMessage>(data);
    let _ = serde_json::from_slice::<SessionConfig>(data);
});
