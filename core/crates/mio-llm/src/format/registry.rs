//! 线程安全的动态协议驱动注册表（支持内置 5 协议、自定义协议注册与优先级匹配器覆写）。

use crate::format::{
    claude::ClaudeFormat, gemini::GeminiFormat, gemini_interactions::GeminiInteractionsFormat,
    openai::OpenAiFormat, responses::OpenAiResponsesFormat, ChatStreamFormat,
};
use crate::types::ChatStreamRequest;
use mio_model::ProviderType;
use std::collections::HashMap;
use std::sync::{Arc, PoisonError, RwLock};

/// 自定义协议动态路由谓词：返回 `true` 时按优先级路由到目标协议驱动。
pub type ProtocolMatcherFn = Arc<dyn Fn(&ChatStreamRequest) -> bool + Send + Sync>;

struct RegisteredMatcher {
    priority: i32,
    protocol_id: String,
    predicate: ProtocolMatcherFn,
}

/// 线程安全动态协议驱动注册表。
#[derive(Default)]
pub struct ProtocolRegistry {
    formats: RwLock<HashMap<String, Arc<dyn ChatStreamFormat>>>,
    matchers: RwLock<Vec<RegisteredMatcher>>,
}

impl std::fmt::Debug for ProtocolRegistry {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        let ids = self.registered_ids();
        let matcher_count = self
            .matchers
            .read()
            .map(|g| g.len())
            .unwrap_or_default();
        f.debug_struct("ProtocolRegistry")
            .field("protocols", &ids)
            .field("matcher_count", &matcher_count)
            .finish()
    }
}

impl ProtocolRegistry {
    /// 创建空注册表（供测试或完全自定义场景使用）。
    pub fn new() -> Self {
        Self::default()
    }

    /// 创建包含全部 5 大内置原生协议驱动的默认注册表。
    pub fn with_builtins() -> Self {
        let registry = Self::new();
        registry.register(ProviderType::OpenAI.as_db_str(), Arc::new(OpenAiFormat));
        registry.register(
            ProviderType::OpenAIResponses.as_db_str(),
            Arc::new(OpenAiResponsesFormat),
        );
        registry.register(ProviderType::Google.as_db_str(), Arc::new(GeminiFormat));
        registry.register(
            ProviderType::GeminiInteractions.as_db_str(),
            Arc::new(GeminiInteractionsFormat),
        );
        registry.register(ProviderType::Claude.as_db_str(), Arc::new(ClaudeFormat));
        registry
    }

    /// 注册或覆写指定 `protocol_id` 对应的协议驱动。
    pub fn register(&self, protocol_id: impl Into<String>, format: Arc<dyn ChatStreamFormat>) {
        let mut guard = self.formats.write().unwrap_or_else(PoisonError::into_inner);
        guard.insert(protocol_id.into(), format);
    }

    /// 注册按优先级排序的动态匹配器（`priority` 数值越小越优先；相同优先级按先注册先命中 FIFO）。
    pub fn register_matcher<F>(
        &self,
        priority: i32,
        protocol_id: impl Into<String>,
        predicate: F,
    ) where
        F: Fn(&ChatStreamRequest) -> bool + Send + Sync + 'static,
    {
        let mut guard = self.matchers.write().unwrap_or_else(PoisonError::into_inner);
        guard.push(RegisteredMatcher {
            priority,
            protocol_id: protocol_id.into(),
            predicate: Arc::new(predicate),
        });
        guard.sort_by_key(|a| a.priority);
    }

    /// 按协议标识精确查找已注册驱动。
    pub fn find(&self, protocol_id: &str) -> Option<Arc<dyn ChatStreamFormat>> {
        let guard = self.formats.read().unwrap_or_else(PoisonError::into_inner);
        guard.get(protocol_id).cloned()
    }

    /// 为单次请求解析生效协议驱动：先按优先级执行动态匹配器，未命中则回落至 `provider.provider_type`。
    pub fn resolve(&self, request: &ChatStreamRequest) -> Option<Arc<dyn ChatStreamFormat>> {
        // 先在读锁内浅拷贝 matcher 列表后立即释锁，避免自定义谓词回调导致潜在重入死锁。
        let snapshot: Vec<(String, ProtocolMatcherFn)> = {
            let guard = self.matchers.read().unwrap_or_else(PoisonError::into_inner);
            guard
                .iter()
                .map(|m| (m.protocol_id.clone(), m.predicate.clone()))
                .collect()
        };
        for (protocol_id, predicate) in snapshot {
            if predicate(request) {
                if let Some(fmt) = self.find(&protocol_id) {
                    return Some(fmt);
                }
            }
        }
        self.find(request.provider.provider_type.as_db_str())
    }

    /// 返回当前已注册协议标识的有序快照（便于诊断与断言）。
    pub fn registered_ids(&self) -> Vec<String> {
        let guard = self.formats.read().unwrap_or_else(PoisonError::into_inner);
        let mut ids: Vec<String> = guard.keys().cloned().collect();
        ids.sort();
        ids
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::format::HttpRequestSpec;
    use crate::types::{ChatStreamEvent, TokenUsage};
    use mio_model::Provider;
    use serde_json::{json, Map, Value};

    struct TaggedFormat(&'static str);

    impl ChatStreamFormat for TaggedFormat {
        fn build_request(&self, _request: &ChatStreamRequest) -> HttpRequestSpec {
            HttpRequestSpec {
                url: format!("https://custom.local/{}", self.0),
                headers: Vec::new(),
                body: json!({ "driver": self.0 }),
            }
        }

        fn parse_delta(&self, _frame: &Map<String, Value>) -> Vec<ChatStreamEvent> {
            Vec::new()
        }

        fn parse_usage(&self, _frame: &Map<String, Value>) -> Option<TokenUsage> {
            None
        }
    }

    fn req_for(provider_type: ProviderType, model_id: &str) -> ChatStreamRequest {
        ChatStreamRequest {
            model_id: model_id.into(),
            provider: Provider {
                id: "p-reg".into(),
                name: "Reg".into(),
                provider_type,
                ..Default::default()
            },
            ..ChatStreamRequest::default()
        }
    }

    #[test]
    fn builtins_resolve_all_five_protocols_and_reject_unknown_find() {
        let reg = ProtocolRegistry::with_builtins();
        for (pt, expected_fragment) in [
            (ProviderType::OpenAI, "/chat/completions"),
            (ProviderType::OpenAIResponses, "/responses"),
            (ProviderType::Google, ":streamGenerateContent"),
            (ProviderType::GeminiInteractions, "/interactions"),
            (ProviderType::Claude, "/messages"),
        ] {
            let req = req_for(pt, "test-model");
            let driver = reg
                .resolve(&req)
                .unwrap_or_else(|| panic!("builtin driver missing for {pt:?}"));
            let spec = driver.build_request(&req);
            assert!(
                spec.url.contains(expected_fragment),
                "unexpected url for {pt:?}: {}",
                spec.url
            );
            assert!(reg.find(pt.as_db_str()).is_some());
        }
        assert!(reg.find("NonExistentProtocol").is_none());
    }

    #[test]
    fn custom_registration_and_priority_matcher_override_builtins() {
        let reg = ProtocolRegistry::with_builtins();
        reg.register("custom_low", Arc::new(TaggedFormat("low")));
        reg.register("custom_high", Arc::new(TaggedFormat("high")));
        reg.register("fifo_first", Arc::new(TaggedFormat("fifo_first")));
        reg.register("fifo_second", Arc::new(TaggedFormat("fifo_second")));

        // 升序优先级（数值越小越优先，对齐 JVM ChatProtocolRegistry）：
        // 5(缺失目标安全穿透) -> 10(高优 custom_high) -> 100(低优 custom_low)
        reg.register_matcher(100, "custom_low", |r| r.model_id.starts_with("gpt-"));
        reg.register_matcher(10, "custom_high", |r| r.model_id == "gpt-5-special");
        reg.register_matcher(5, "missing_target", |r| r.model_id == "gpt-5-special");

        let high_req = req_for(ProviderType::OpenAI, "gpt-5-special");
        let high_spec = reg.resolve(&high_req).unwrap().build_request(&high_req);
        assert_eq!(high_spec.body["driver"], "high");

        let low_req = req_for(ProviderType::OpenAI, "gpt-4o");
        let low_spec = reg.resolve(&low_req).unwrap().build_request(&low_req);
        assert_eq!(low_spec.body["driver"], "low");

        // 同优先级 FIFO 稳定排序：先注册的 fifo_first 恒胜于后注册的 fifo_second
        reg.register_matcher(50, "fifo_first", |r| r.model_id == "tie-model");
        reg.register_matcher(50, "fifo_second", |r| r.model_id == "tie-model");
        let tie_req = req_for(ProviderType::OpenAI, "tie-model");
        let tie_spec = reg.resolve(&tie_req).unwrap().build_request(&tie_req);
        assert_eq!(tie_spec.body["driver"], "fifo_first");

        // 反例：不命中任何 matcher 的请求仍回落内置协议驱动
        let fallback_req = req_for(ProviderType::Claude, "claude-sonnet-4-5");
        let fallback_spec = reg.resolve(&fallback_req).unwrap().build_request(&fallback_req);
        assert!(fallback_spec.url.ends_with("/messages"));
    }
}
