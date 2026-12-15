//! MCP 运行时探测、缓存快照与 OAuth 2.1 协调器（严格对齐 JVM `RuntimeSyncRoutes.kt` `/mcp-runtime/*`）。

use crate::mcp_oauth::{
    build_authorize_url, discover_metadata, exchange_code, generate_pkce, register_client,
    resolve_fresh_access_token, PendingOAuthSession,
};
use crate::node_stores::ToolSettingsStore;
use mio_llm::{TracedHttpClient, WireLogObserver};
use mio_model::{
    McpAppResourceDto, McpOAuthCallbackResponseDto, McpOAuthStateDto, McpRuntimeSnapshotDto,
    McpServer, McpServerStatusDto, ToolAccess, ToolDefinitionDto,
};
use mio_tools::{McpCallOptions, McpClient, ToolResult};
use serde_json::{Map, Value};
use std::collections::{BTreeMap, HashMap};
use std::sync::{Arc, Mutex};
use std::time::Duration;

#[derive(Default)]
struct McpRuntimeInner {
    connection_states: BTreeMap<String, String>,
    server_statuses: BTreeMap<String, McpServerStatusDto>,
    cached_tools: BTreeMap<String, Vec<ToolDefinitionDto>>,
    cached_skills: BTreeMap<String, Vec<mio_model::McpSkillEntryDto>>,
    cached_servers: BTreeMap<String, McpServer>,
}

#[derive(Clone)]
pub struct McpRuntimeManager {
    client: Arc<McpClient>,
    http: TracedHttpClient,
    tool_settings: ToolSettingsStore,
    inner: Arc<Mutex<McpRuntimeInner>>,
    pending_oauth: Arc<Mutex<HashMap<String, PendingOAuthSession>>>,
}

impl McpRuntimeManager {
    pub fn new(client: Arc<McpClient>, tool_settings: ToolSettingsStore) -> Self {
        let http = TracedHttpClient::from_client(
            reqwest::Client::builder()
                .connect_timeout(Duration::from_secs(15))
                .timeout(Duration::from_secs(20))
                .build()
                .expect("failed to build MCP OAuth HTTP client"),
        );
        Self {
            client,
            http,
            tool_settings,
            inner: Arc::new(Mutex::new(McpRuntimeInner::default())),
            pending_oauth: Arc::new(Mutex::new(HashMap::new())),
        }
    }

    pub fn with_wire_observer(mut self, observer: Option<WireLogObserver>) -> Self {
        self.http = self.http.with_observer(observer);
        self
    }

    async fn call_options_for(&self, server_id: &str) -> McpCallOptions {
        let settings = self.tool_settings.get();
        let is_long = settings
            .mcp_long_task_server_ids
            .iter()
            .any(|id| id == server_id);
        let timeout = Some(if is_long {
            Duration::from_secs(300)
        } else {
            Duration::from_secs(120)
        });
        let bearer_token = if let Some(raw_tok) = settings.mcp_o_auth_tokens.get(server_id) {
            if let Some((access, maybe_updated)) =
                resolve_fresh_access_token(&self.http, raw_tok).await
            {
                if let Some(updated_json) = maybe_updated {
                    let _ = self
                        .tool_settings
                        .set_mcp_oauth_token(server_id, Some(&updated_json));
                }
                Some(access)
            } else {
                None
            }
        } else {
            None
        };
        McpCallOptions {
            bearer_token,
            timeout,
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
        let opts = self.call_options_for(&server.id).await;
        match self.client.list_tools_with_options(server, &opts).await {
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
                {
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
                    g.cached_servers.insert(server.id.clone(), server.clone());
                }
                // 自动尝试探测 SEP-2640 skills/list（不支持该扩展的旧 MCP 服务静默忽略）
                if let Ok(skill_page) = self
                    .client
                    .list_skills_with_options(server, None, &opts)
                    .await
                {
                    if let Ok(mut g) = self.inner.lock() {
                        g.cached_skills
                            .insert(server.id.clone(), skill_page.skills);
                    }
                }
                Ok(dtos)
            }
            Err(rpc_err) => {
                let auth_required = rpc_err.status == Some(401)
                    || rpc_err.www_authenticate.is_some()
                    || rpc_err.message.contains("401")
                    || rpc_err.message.to_ascii_lowercase().contains("unauthorized");
                let mut g = self.inner.lock().unwrap();
                g.connection_states
                    .insert(server.id.clone(), "Failed".to_string());
                g.cached_tools.remove(&server.id);
                g.server_statuses.insert(
                    server.id.clone(),
                    McpServerStatusDto {
                        protocol_version: None,
                        mode: wire_mode,
                        server_name: Some(server.name.clone()),
                        supports_tasks: false,
                        auth_required,
                        auth_challenge: rpc_err.www_authenticate.clone(),
                        error_message: Some(rpc_err.message.clone()),
                    },
                );
                Err(rpc_err.message)
            }
        }
    }

    pub async fn check(&self, server: &McpServer) -> McpRuntimeSnapshotDto {
        let _ = self.list_tools(server).await;
        self.snapshot()
    }

    pub fn invalidate(&self, server_id: &str) {
        self.client.invalidate_session(server_id);
        let mut g = self.inner.lock().unwrap();
        g.connection_states.remove(server_id);
        g.server_statuses.remove(server_id);
        g.cached_tools.remove(server_id);
        g.cached_skills.remove(server_id);
        g.cached_servers.remove(server_id);
    }

    pub fn cached_skills_all(&self) -> Vec<(String, mio_model::McpSkillEntryDto)> {
        let g = self.inner.lock().expect("mcp runtime lock poisoned");
        let mut out = Vec::new();
        for (sid, list) in &g.cached_skills {
            for item in list {
                out.push((sid.clone(), item.clone()));
            }
        }
        out
    }

    pub fn cached_server(&self, server_id: &str) -> Option<McpServer> {
        self.inner
            .lock()
            .ok()
            .and_then(|g| g.cached_servers.get(server_id).cloned())
    }

    pub async fn list_skills(
        &self,
        server: &McpServer,
        cursor: Option<&str>,
    ) -> Result<mio_model::McpSkillListResultDto, String> {
        let opts = self.call_options_for(&server.id).await;
        let res = self
            .client
            .list_skills_with_options(server, cursor, &opts)
            .await
            .map_err(String::from)?;
        if let Ok(mut g) = self.inner.lock() {
            g.cached_servers.insert(server.id.clone(), server.clone());
            if cursor.is_none() {
                g.cached_skills
                    .insert(server.id.clone(), res.skills.clone());
            } else {
                g.cached_skills
                    .entry(server.id.clone())
                    .or_default()
                    .extend(res.skills.clone());
            }
        }
        Ok(res)
    }

    pub async fn get_skill(
        &self,
        server: &McpServer,
        uri: &str,
    ) -> Result<mio_model::McpSkillEntryDto, String> {
        let opts = self.call_options_for(&server.id).await;
        let entry = self
            .client
            .get_skill_with_options(server, uri, &opts)
            .await
            .map_err(String::from)?;
        if let Ok(mut g) = self.inner.lock() {
            g.cached_servers.insert(server.id.clone(), server.clone());
        }
        Ok(entry)
    }

    pub async fn read_directory(
        &self,
        server: &McpServer,
        uri: &str,
    ) -> Result<Vec<mio_model::McpDirectoryEntryDto>, String> {
        let opts = self.call_options_for(&server.id).await;
        self.client
            .read_directory_with_options(server, uri, &opts)
            .await
            .map_err(Into::into)
    }

    pub async fn read_skill_file_verified(
        &self,
        server: &McpServer,
        uri: &str,
        expected_sha256: Option<&str>,
    ) -> Result<mio_model::McpReadSkillFileResponseDto, String> {
        let opts = self.call_options_for(&server.id).await;
        self.client
            .read_skill_file_verified_with_options(server, uri, expected_sha256, &opts)
            .await
            .map_err(Into::into)
    }

    pub async fn read_resource(
        &self,
        server: &McpServer,
        uri: &str,
    ) -> Result<McpAppResourceDto, String> {
        let opts = self.call_options_for(&server.id).await;
        self.client
            .read_resource_with_options(server, uri, &opts)
            .await
            .map_err(Into::into)
    }

    pub async fn list_prompts(
        &self,
        server: &McpServer,
    ) -> Result<Vec<mio_model::McpPromptDto>, String> {
        let opts = self.call_options_for(&server.id).await;
        self.client
            .list_prompts_with_options(server, &opts)
            .await
            .map_err(Into::into)
    }

    pub async fn get_prompt(
        &self,
        server: &McpServer,
        name: &str,
        arguments: &BTreeMap<String, String>,
    ) -> Result<mio_model::McpGetPromptResultDto, String> {
        let opts = self.call_options_for(&server.id).await;
        self.client
            .get_prompt_with_options(server, name, arguments, &opts)
            .await
            .map_err(Into::into)
    }

    pub async fn list_resources(
        &self,
        server: &McpServer,
    ) -> Result<Vec<mio_model::McpResourceEntryDto>, String> {
        let opts = self.call_options_for(&server.id).await;
        self.client
            .list_resources_with_options(server, &opts)
            .await
            .map_err(Into::into)
    }

    pub async fn call_app_tool(
        &self,
        server: &McpServer,
        name: &str,
        arguments: &Map<String, Value>,
    ) -> Result<Value, String> {
        let opts = self.call_options_for(&server.id).await;
        self.client
            .call_app_tool_with_options(server, name, arguments, &opts)
            .await
            .map_err(Into::into)
    }

    /// 供 Agent 主循环执行 MCP 工具：正确解析 `isError` 标志并自动注入 OAuth Bearer 与长时任务超时。
    pub async fn call_tool(
        &self,
        server: &McpServer,
        name: &str,
        arguments: &Map<String, Value>,
    ) -> Result<ToolResult, String> {
        let opts = self.call_options_for(&server.id).await;
        self.client
            .call_tool_with_options(server, name, arguments, &opts)
            .await
            .map_err(Into::into)
    }

    pub fn oauth_state(&self) -> McpOAuthStateDto {
        McpOAuthStateDto {
            authorized_server_ids: self.tool_settings.authorized_oauth_servers(),
        }
    }

    /// RFC 9728 / RFC 8414 元数据发现 + RFC 7591 动态客户端注册 + PKCE S256 授权 URL 生成。
    pub async fn start_oauth(
        &self,
        server: &McpServer,
        www_authenticate: Option<&str>,
    ) -> Result<String, String> {
        let base = server.url.trim().trim_end_matches('/');
        if base.is_empty() {
            return Err("MCP OAuth 需要有效的 HTTP 服务器 URL".to_string());
        }
        let meta = discover_metadata(&self.http, base, www_authenticate).await?;
        let client_id = if let Some(ref reg_url) = meta.registration_endpoint {
            register_client(&self.http, reg_url).await?
        } else {
            "mio".to_string()
        };
        let pkce = generate_pkce();
        let authorize_url = build_authorize_url(&meta, &client_id, &pkce)?;
        self.pending_oauth.lock().unwrap().insert(
            pkce.state.clone(),
            PendingOAuthSession {
                server_id: server.id.clone(),
                token_endpoint: meta.token_endpoint,
                client_id,
                code_verifier: pkce.verifier,
                resource: meta.resource,
            },
        );
        Ok(authorize_url)
    }

    /// 处理 OAuth 回调：校验 PKCE `state`，向 `token_endpoint` 换取真实 `access_token` 并加密落盘。
    pub async fn handle_oauth_callback(&self, uri: &str) -> McpOAuthCallbackResponseDto {
        let Ok(parsed) = reqwest::Url::parse(uri) else {
            return McpOAuthCallbackResponseDto {
                handled: false,
                server_id: None,
                success: false,
                error_message: Some("无效的 OAuth 回调 URI".to_string()),
            };
        };
        if !parsed.scheme().eq_ignore_ascii_case("mio")
            || !parsed
                .host_str()
                .is_some_and(|h| h.eq_ignore_ascii_case("mcp-oauth"))
        {
            return McpOAuthCallbackResponseDto {
                handled: false,
                server_id: None,
                success: false,
                error_message: None,
            };
        }
        let mut state_param = None;
        let mut code_param = None;
        let mut err_param = None;
        let mut err_desc = None;
        for (k, v) in parsed.query_pairs() {
            match k.as_ref() {
                "state" => state_param = Some(v.into_owned()),
                "code" => code_param = Some(v.into_owned()),
                "error" => err_param = Some(v.into_owned()),
                "error_description" => err_desc = Some(v.into_owned()),
                _ => {}
            }
        }
        let pending = state_param
            .as_deref()
            .and_then(|st| self.pending_oauth.lock().unwrap().remove(st));
        if let Some(err) = err_param {
            let msg = err_desc
                .filter(|s| !s.trim().is_empty())
                .unwrap_or(err);
            return McpOAuthCallbackResponseDto {
                handled: true,
                server_id: pending.map(|p| p.server_id),
                success: false,
                error_message: Some(msg),
            };
        }
        let Some(session) = pending else {
            return McpOAuthCallbackResponseDto {
                handled: true,
                server_id: None,
                success: false,
                error_message: Some("OAuth state 无效或已过期，请重新发起授权".to_string()),
            };
        };
        let Some(code) = code_param.filter(|s| !s.trim().is_empty()) else {
            return McpOAuthCallbackResponseDto {
                handled: true,
                server_id: Some(session.server_id),
                success: false,
                error_message: Some("OAuth 回调缺少授权码 code".to_string()),
            };
        };
        match exchange_code(&self.http, &session, &code).await {
            Ok(token_val) => {
                let token_json = serde_json::to_string(&token_val).unwrap_or_default();
                let _ = self
                    .tool_settings
                    .set_mcp_oauth_token(&session.server_id, Some(&token_json));
                McpOAuthCallbackResponseDto {
                    handled: true,
                    server_id: Some(session.server_id),
                    success: true,
                    error_message: None,
                }
            }
            Err(e) => McpOAuthCallbackResponseDto {
                handled: true,
                server_id: Some(session.server_id),
                success: false,
                error_message: Some(e),
            },
        }
    }

    pub fn clear_oauth(&self, server_id: &str) {
        self.client.invalidate_session(server_id);
        let _ = self.tool_settings.set_mcp_oauth_token(server_id, None);
    }
}
