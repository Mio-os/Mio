//! 跨平台无头冷启动幂等播种（1:1 对齐 JVM `HeadlessBootstrap.kt` + `BuiltinPresetSeeder.kt`）。
//!
//! - 提供商表为空时写入 4 个标准服务商骨架（Claude / OpenAI / Gemini / DeepSeek）；
//! - 3 套内置预设按 ID 幂等写入（仅缺失时补齐，绝不覆盖用户已编辑内容）；
//! - 助手表为空时写入默认助手 `a1`（「默认助手」）。

use mio_db::MioDb;
use mio_model::{Assistant, Provider, ProviderKind, ProviderType, DEFAULT_ASSISTANT_ID};
use mio_prompt::builtin_seed_presets;

pub fn seed_builtin_defaults(db: &MioDb) {
    // 1. 提供商表为空时播种默认服务商骨架
    if let Ok(existing) = db.list_providers() {
        if existing.is_empty() {
            for provider in builtin_providers() {
                if let Err(e) = db.upsert_provider(&provider) {
                    tracing::warn!(provider_id = %provider.id, error = %e, "播种默认提供商失败");
                }
            }
        }
    }

    // 2. 3 套内置预设幂等补齐（缺失才写，不覆盖用户修改）
    for preset in builtin_seed_presets() {
        match db.get_preset(&preset.id) {
            Ok(None) => {
                if let Err(e) = db.upsert_preset(&preset) {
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

fn builtin_providers() -> Vec<Provider> {
    vec![
        Provider {
            id: "p2".to_string(),
            name: "Claude".to_string(),
            provider_type: ProviderType::Claude,
            base_url: ProviderType::Claude.default_base_url().to_string(),
            api_key: String::new(),
            path: ProviderType::Claude.default_path().to_string(),
            enabled: true,
            kind: ProviderKind::Model,
            thinking_passback: true,
        },
        Provider {
            id: "p1".to_string(),
            name: "OpenAI".to_string(),
            provider_type: ProviderType::OpenAI,
            base_url: ProviderType::OpenAI.default_base_url().to_string(),
            api_key: String::new(),
            path: ProviderType::OpenAI.default_path().to_string(),
            enabled: true,
            kind: ProviderKind::Model,
            thinking_passback: true,
        },
        Provider {
            id: "p3".to_string(),
            name: "Gemini".to_string(),
            provider_type: ProviderType::Google,
            base_url: ProviderType::Google.default_base_url().to_string(),
            api_key: String::new(),
            path: ProviderType::Google.default_path().to_string(),
            enabled: false,
            kind: ProviderKind::Model,
            thinking_passback: true,
        },
        Provider {
            id: "p4".to_string(),
            name: "DeepSeek".to_string(),
            provider_type: ProviderType::OpenAI,
            base_url: "https://api.deepseek.com".to_string(),
            api_key: String::new(),
            path: ProviderType::OpenAI.default_path().to_string(),
            enabled: true,
            kind: ProviderKind::Model,
            thinking_passback: true,
        },
    ]
}
