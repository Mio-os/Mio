pub mod chat;
pub mod flow;
pub mod knowledge;
pub mod ops;
pub mod part_patch;
pub mod prompt;
pub mod protocol;
pub mod provider;
pub mod tools;

pub use chat::*;
pub use flow::*;
pub use knowledge::*;
pub use ops::*;
pub use part_patch::*;
pub use prompt::*;
pub use protocol::*;
pub use provider::*;
pub use tools::*;

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn heartbeat_envelope_matches_kotlin_wire_shape() {
        let env = ServerEventEnvelope {
            seq: 0,
            timestamp_ms: 1700000000000,
            event: ServerEvent::Heartbeat {
                server_time_ms: 1700000000000,
                resumed: true,
            },
        };
        let v: serde_json::Value = serde_json::to_value(&env).unwrap();
        assert_eq!(v["seq"], 0);
        assert_eq!(v["timestampMs"], 1700000000000_i64);
        assert_eq!(v["event"]["type"], "heartbeat");
        assert_eq!(v["event"]["serverTimeMs"], 1700000000000_i64);
        assert_eq!(v["event"]["resumed"], true);
    }

    #[test]
    fn message_part_variants_match_kotlin_serial_names() {
        let part = ChatMessagePart::Tool {
            name: "read_file".to_string(),
            content: "ok".to_string(),
            arguments: "{\"path\":\"a.txt\"}".to_string(),
            running: false,
            tool_call_id: Some("call_1".to_string()),
        };
        let v: serde_json::Value = serde_json::to_value(&part).unwrap();
        assert_eq!(v["type"], "tool");
        assert_eq!(v["toolCallId"], "call_1");
        let roundtrip: ChatMessagePart = serde_json::from_value(v).unwrap();
        assert_eq!(roundtrip, part);
    }
}
