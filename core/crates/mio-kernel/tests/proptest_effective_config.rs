use mio_kernel::EffectiveSessionConfig;
use proptest::prelude::*;
use serde_json::{json, Map, Value};

fn small_config_map() -> impl Strategy<Value = Map<String, Value>> {
    prop::collection::btree_map(
        prop_oneof![
            Just("modelId".to_string()),
            Just("providerId".to_string()),
            Just("workspaceId".to_string()),
            Just("sandboxMode".to_string()),
            Just("temperature".to_string()),
        ],
        prop_oneof![
            Just(Value::Null),
            "[a-zA-Z0-9_\\-]{1,16}".prop_map(Value::String),
            (0i64..100i64).prop_map(|n| json!(n)),
            any::<bool>().prop_map(Value::Bool),
        ],
        0..6,
    )
    .prop_map(|m| m.into_iter().collect::<Map<String, Value>>())
}

proptest! {
    #[test]
    fn explicit_null_overlay_always_inherits_global(
        global_map in small_config_map(),
        key in prop_oneof![Just("modelId"), Just("providerId"), Just("workspaceId")],
        val in "[a-z]{2,12}",
    ) {
        let mut g = global_map;
        g.insert(key.to_string(), Value::String(val.clone()));
        let overlay = json!({ key: Value::Null });
        let merged = EffectiveSessionConfig::merge(Value::Object(g), Some(&overlay));
        prop_assert_eq!(merged.get(key), Some(&Value::String(val)));
    }

    #[test]
    fn empty_overlay_is_strict_identity(global_map in small_config_map()) {
        let g = Value::Object(global_map);
        let mut merged = EffectiveSessionConfig::merge(g.clone(), None);
        let before = merged.as_value().clone();
        merged.apply_overlay(&json!({}));
        prop_assert_eq!(merged.as_value(), &before);
        prop_assert_eq!(merged.as_value(), &g);
    }

    #[test]
    fn overlay_merge_is_associative(
        g in small_config_map(),
        a in small_config_map(),
        b in small_config_map(),
    ) {
        // merge(merge(g, a), b) == merge(g, merge(a, b)) for non-null keys
        let mut left = EffectiveSessionConfig::merge(Value::Object(g.clone()), Some(&Value::Object(a.clone())));
        left.apply_overlay(&Value::Object(b.clone()));

        let combined_ab = EffectiveSessionConfig::merge(Value::Object(a), Some(&Value::Object(b)));
        let right = EffectiveSessionConfig::merge(Value::Object(g), Some(combined_ab.as_value()));

        for k in ["modelId", "providerId", "workspaceId", "sandboxMode", "temperature"] {
            let lv = left.get(k).filter(|v| !v.is_null());
            let rv = right.get(k).filter(|v| !v.is_null());
            prop_assert_eq!(lv, rv);
        }
    }
}
