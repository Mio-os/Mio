//! 跨平台无头冷启动幂等播种（1:1 对齐 JVM `HeadlessBootstrap.kt` + `BuiltinPresetSeeder.kt`）。
//!
//! - 提供商表为空时写入 4 个标准服务商骨架（Claude / OpenAI / Gemini / DeepSeek）；
//! - 3 套内置预设按 ID 幂等写入（仅缺失时补齐，绝不覆盖用户已编辑内容）；
//! - 助手表为空时写入默认助手 `a1`（「默认助手」）。

use mio_db::MioDb;
use mio_model::{provider_catalog, Assistant, DEFAULT_ASSISTANT_ID};
use mio_prompt::builtin_seed_presets;

pub fn seed_builtin_defaults(db: &MioDb) {
    // 1. 提供商表为空时播种默认服务商骨架（单源来自编译期 provider_catalog.json）
    if let Ok(existing) = db.list_providers() {
        if existing.is_empty() {
            for provider in provider_catalog::bootstrap_seed_providers() {
                if let Err(e) = db.upsert_provider(&provider) {
                    tracing::warn!(provider_id = %provider.id, error = %e, "播种默认提供商失败");
                }
            }
        }
    }

    // 2. 3 套内置预设按固定顺序（builtin_default / builtin_zcode / builtin_memory）+ 单调递增 created_at 幂等补齐，
    //    确保 ORDER BY created_at ASC, name ASC 列表顺序与 JVM 100% 一致且不覆盖用户已编辑内容。
    let seed_base_ms = crate::runner::now_epoch_ms();
    for (idx, preset) in builtin_seed_presets().into_iter().enumerate() {
        match db.get_preset(&preset.id) {
            Ok(None) => {
                let ts = seed_base_ms.saturating_add(idx as i64);
                if let Err(e) = db.upsert_preset_at(&preset, ts) {
                    tracing::warn!(preset_id = %preset.id, error = %e, "播种内置预设失败");
                }
            }
            Ok(Some(_)) => {}
            Err(e) => {
                tracing::warn!(preset_id = %preset.id, error = %e, "检查内置预设失败");
            }
        }
    }

    // 3. 助手表为空时播种默认助手
    if let Ok(existing) = db.list_assistants() {
        if existing.is_empty() {
            let default_assistant = Assistant {
                id: DEFAULT_ASSISTANT_ID.to_string(),
                name: "默认助手".to_string(),
                avatar: "默".to_string(),
                description: String::new(),
                personality: String::new(),
                scenario: String::new(),
                first_message: String::new(),
                mes_examples: String::new(),
                alternate_greetings: Vec::new(),
            };
            if let Err(e) = db.upsert_assistant(&default_assistant) {
                tracing::warn!(error = %e, "播种默认助手失败");
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::seed_builtin_defaults;
    use mio_db::MioDb;
    use mio_model::{
        provider_catalog, ProviderType, BUILTIN_PRESET_ID, MEMORY_PRESET_ID, ZCODE_PRESET_ID,
    };

    #[test]
    fn seed_builtin_defaults_seeds_providers_matching_catalog_1_to_1_and_is_idempotent() {
        let db = MioDb::open_in_memory().unwrap();
        seed_builtin_defaults(&db);

        let seeded = db.list_providers().unwrap();
        let expected = provider_catalog::bootstrap_seed_providers();
        assert_eq!(seeded, expected);

        let ids: Vec<&str> = seeded.iter().map(|p| p.id.as_str()).collect();
        assert_eq!(ids, vec!["p2", "p1", "p3", "p4"]);
        let enabled: Vec<bool> = seeded.iter().map(|p| p.enabled).collect();
        assert_eq!(enabled, vec![true, true, false, true]);
        let types: Vec<ProviderType> = seeded.iter().map(|p| p.provider_type).collect();
        assert_eq!(
            types,
            vec![
                ProviderType::Claude,
                ProviderType::OpenAI,
                ProviderType::Google,
                ProviderType::OpenAI,
            ]
        );
        for (provider, tpl_id) in seeded.iter().zip(["claude", "openai_chat", "google", "deepseek"]) {
            assert_eq!(
                Some(provider.base_url.as_str()),
                provider_catalog::find_provider_template_base_url(tpl_id)
            );
            assert_eq!(
                provider.path,
                provider_catalog::protocol_default_path(provider.provider_type)
            );
            assert_eq!(provider.protocol_config, "");
        }

        // 反例/幂等：已有提供商时重复播种绝不覆盖用户修改或重复插行
        let mut edited = db.get_provider("p4").unwrap().unwrap();
        edited.name = "自定义 DeepSeek".to_string();
        edited.enabled = false;
        edited.protocol_config = r#"{"presetId":"deepseek_chat"}"#.to_string();
        db.upsert_provider(&edited).unwrap();
        seed_builtin_defaults(&db);

        let after = db.list_providers().unwrap();
        assert_eq!(after.len(), 4);
        let p4 = db.get_provider("p4").unwrap().unwrap();
        assert_eq!(p4.name, "自定义 DeepSeek");
        assert!(!p4.enabled);
        assert_eq!(p4.protocol_config, r#"{"presetId":"deepseek_chat"}"#);
    }

    #[test]
    fn seed_builtin_defaults_orders_presets_deterministically_matching_jvm() {
        let db = MioDb::open_in_memory().unwrap();
        seed_builtin_defaults(&db);
        let ids: Vec<String> = db
            .list_presets()
            .unwrap()
            .into_iter()
            .map(|p| p.id)
            .collect();
        assert_eq!(
            ids,
            vec![
                BUILTIN_PRESET_ID.to_string(),
                ZCODE_PRESET_ID.to_string(),
                MEMORY_PRESET_ID.to_string(),
            ]
        );

        // 反例/幂等：重复播种不覆盖用户修改也不打乱顺序
        let mut edited = db.get_preset(BUILTIN_PRESET_ID).unwrap().unwrap();
        edited.name = "自定义默认预设".to_string();
        db.upsert_preset(&edited).unwrap();
        seed_builtin_defaults(&db);
        let after = db.list_presets().unwrap();
        assert_eq!(after[0].id, BUILTIN_PRESET_ID);
        assert_eq!(after[0].name, "自定义默认预设");
    }
}
