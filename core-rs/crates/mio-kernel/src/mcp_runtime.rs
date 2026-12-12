//! MCP 运行时探测、缓存快照与 OAuth 2.1 协调器（严格对齐 JVM `RuntimeSyncRoutes.kt` `/mcp-runtime/*`）。

use crate::node_stores::ToolSettingsStore;
use mio_model::{
    McpAppResourceDto, McpOAuthCallbackResponseDto, McpOAuthStateDto, McpRuntimeSnapshotDto,
    McpServer, McpServerStatusDto, ToolAccess, ToolDefinitionDto,
};
use mio_tools::McpClient;
use serde_json::{Map, Value};
use std::collections::BTreeMap;
use std::sync::{Arc, Mutex};

#[derive(Default)]
struct McpRuntimeInner {
    connection_states: BTreeMap<String, String>,
    server_statuses: BTreeMap<String, McpServerStatusDto>,
    cached_tools: BTreeMap<String, Vec<ToolDefinitionDto>>,
}

#[derive(Clone)]
pub struct McpRuntimeManager {
    client: Arc<McpClient>,
    tool_settings: ToolSettingsStore,
    inner: Arc<Mutex<McpRuntimeInner>>,
}

impl McpRuntimeManager {
    pub fn new(client: Arc<McpClient>, tool_settings: ToolSettingsStore) -> Self {
        Self {
            client,
            tool_settings,
            inner: Arc::new(Mutex::new(McpRuntimeInner::default())),
        }
    }

    pub fn snapshot(&self) -> McpRuntimeSnapshotDto {
        let g = self.inner.lock().expect("mcp runtime lock poisoned");
        let mut cached_tool_counts = BTreeMap::new();
        let mut all_tools = Vec::new();
        for (sid, list) in &g.cached_tools {
            cached_tool_counts.insert(sid.clone(), list.len() as i32);
            all_tools.extend(list.iter().cloned());
        }
        McpRuntimeSnapshotDto {
            connection_states: g.connection_states.clone(),
            server_statuses: g.server_statuses.clone(),
            cached_tool_counts,
            cached_tools: all_tools,
        }
    }

    pub async fn list_tools(&self, server: &McpServer) -> Result<Vec<ToolDefinitionDto>, String> {
        {
            let mut g = self.inner.lock().unwrap();
            g.connection_states
                .insert(server.id.clone(), "Checking".to_string());
        }
        let wire_mode = match server.transport {
            mio_model::McpTransport::Http => Some("STREAMABLE_HTTP".to_string()),
            mio_model::McpTransport::Sse => Some("LEGACY_SSE".to_string()),
            mio_model::McpTransport::Stdio => None,
        };
        match self.client.list_tools(server).await {
            Ok(raw_tools) => {
                let dtos: Vec<ToolDefinitionDto> = raw_tools
                    .into_iter()
                    .map(|t| ToolDefinitionDto {
                        name: t.name,
                        description: t.description,
                        input_schema: t.input_schema.as_object().cloned().unwrap_or_default(),
                        source: "MCP".to_string(),
                        group: server.id.clone(),
                        approval: "ASK".to_string(),
                        access: ToolAccess::Unknown,
                        execution_mode: "AUTO".to_string(),
                        timeout_ms: None,
                        mcp_ui: None,
                        requires_interaction_host: false,
                        hidden_from_model_catalog: false,
                    })
                    .collect();
                let mut g = self.inner.lock().unwrap();
                g.connection_states
                    .insert(server.id.clone(), "Connected".to_string());
                g.server_statuses.insert(
                    server.id.clone(),
                    McpServerStatusDto {
                        protocol_version: Some("2025-03-26".to_string()),
                        mode: wire_mode,
                        server_name: Some(server.name.clone()),
                        supports_tasks: false,
                        auth_required: false,
                        auth_challenge: None,
                        error_message: None,
                    },
                );
                g.cached_tools.insert(server.id.clone(), dtos.clone());
                Ok(dtos)
            }
            Err(err) => {
                let auth_required = err.contains("401") || err.to_ascii_lowercase().contains("unauthorized");
                let mut g = self.inner.lock().unwrap();
                g.connection_states
                    .insert(server.id.clone(), "Failed".to_string());
                g.server_statuses.insert(
                    server.id.clone(),
                    McpServerStatusDto {
                        protocol_version: None,
                        mode: wire_mode,
                        server_name: Some(server.name.clone()),
                        supports_tasks: false,
                        auth_required,
                        auth_challenge: None,
                        error_message: Some(err.clone()),
                    },
                );
                Err(err)
            }
        }
    }

    pub async fn check(&self, server: &McpServer) -> McpRuntimeSnapshotDto {
        let _ = self.list_tools(server).await;
        self.snapshot()
    }

    pub fn invalidate(&self, server_id: &str) {
        let mut g = self.inner.lock().unwrap();
        g.connection_states.remove(server_id);
        g.server_statuses.remove(server_id);
        g.cached_tools.remove(server_id);
    }

    pub async fn read_resource(
        &self,
        server: &McpServer,
        uri: &str,
    ) -> Result<McpAppResourceDto, String> {
        self.client.read_resource(server, uri).await
    }

    pub async fn call_app_tool(
        &self,
        server: &McpServer,
        name: &str,
        arguments: &Map<String, Value>,
    ) -> Result<Value, String> {
        self.client.call_app_tool(server, name, arguments).await
    }

    pub fn oauth_state(&self) -> McpOAuthStateDto {
        McpOAuthStateDto {
            authorized_server_ids: self.tool_settings.authorized_oauth_servers(),
        }
    }

    pub fn start_oauth(&self, server: &McpServer, www_authenticate: Option<&str>) -> Result<String, String> {
        let base = server.url.trim().trim_end_matches('/');
        if base.is_empty() {
            return Err("MCP OAuth 需要有效的 HTTP 服务器 URL".to_string());
        }
        let hint = www_authenticate.unwrap_or("").trim();
        if let Some(rest) = hint.split("authorization_uri=\"").nth(1) {
            if let Some(uri) = rest.split('"').next() {
                if !uri.is_empty() {
                    return Ok(uri.to_string());
                }
            }
        }
        Ok(format!("{base}/authorize?client_id=mio&state={}", server.id))
    }

    pub fn handle_oauth_callback(&self, uri: &str) -> McpOAuthCallbackResponseDto {
        let query = uri.split_once('?').map(|(_, q)| q).unwrap_or("");
        let mut server_id = None;
        let mut code = None;
        let mut error = None;
        for pair in query.split('&') {
            if let Some((k, v)) = pair.split_once('=') {
                match k {
                    "state" => server_id = Some(v.to_string()),
                    "code" => code = Some(v.to_string()),
                    "error" => error = Some(v.to_string()),
                    _ => {}
                }
            }
        }
        if let Some(err) = error {
            return McpOAuthCallbackResponseDto {
                handled: true,
                server_id,
                success: false,
                error_message: Some(err),
            };
        }
        if let (Some(sid), Some(tok)) = (server_id.clone(), code) {
            let token_json = serde_json::json!({ "access_token": tok }).to_string();
            let _ = self.tool_settings.set_mcp_oauth_token(&sid, Some(&token_json));
            return McpOAuthCallbackResponseDto {
                handled: true,
                server_id: Some(sid),
                success: true,
                error_message: None,
            };
        }
        McpOAuthCallbackResponseDto {
            handled: false,
            server_id: None,
            success: false,
            error_message: None,
        }
    }

    pub fn clear_oauth(&self, server_id: &str) {
        let _ = self.tool_settings.set_mcp_oauth_token(server_id, None);
    }
}
