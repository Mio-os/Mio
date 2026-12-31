//! MCP 运行时探测、缓存快照与 OAuth 2.1 协调器（严格对齐 JVM `RuntimeSyncRoutes.kt` `/mcp-runtime/*`）。

use crate::mcp_oauth::{
    build_authorize_url, discover_metadata, exchange_code, force_refresh_access_token,
    generate_pkce, register_client, resolve_fresh_access_token, PendingOAuthSession,
    PENDING_OAUTH_TTL_MS,
};
use crate::node_stores::ToolSettingsStore;
use crate::runner::now_epoch_ms;
use mio_llm::{TracedHttpClient, WireLogObserver};
use mio_model::{
    McpAppResourceDto, McpOAuthCallbackResponseDto, McpOAuthStateDto, McpRuntimeSnapshotDto,
    McpServer, McpServerStatusDto, ToolAccess, ToolDefinitionDto,
};
use mio_tools::{McpCallOptions, McpClient, McpRpcError, ToolResult};
use serde_json::{Map, Value};
use std::collections::{BTreeMap, HashMap};
use std::sync::{Arc, Mutex};
use std::time::Duration;

const MAX_PENDING_OAUTH_SESSIONS: usize = 64;
const MAX_MCP_SKILLS_TOTAL: usize = 500;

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
                .redirect(reqwest::redirect::Policy::none())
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
            cancel: None,
        }
    }

    async fn try_refresh_after_401(&self, server_id: &str) -> Option<McpCallOptions> {
        let settings = self.tool_settings.get();
        let raw_tok = settings.mcp_o_auth_tokens.get(server_id)?;
        let (access, maybe_updated) = force_refresh_access_token(&self.http, raw_tok).await?;
        if let Some(updated_json) = maybe_updated {
            let _ = self
                .tool_settings
                .set_mcp_oauth_token(server_id, Some(&updated_json));
        }
        self.client.invalidate_session(server_id);
        let is_long = settings.mcp_long_task_server_ids.iter().any(|id| id == server_id);
        Some(McpCallOptions {
            bearer_token: Some(access),
            timeout: Some(Duration::from_secs(if is_long { 300 } else { 120 })),
            cancel: None,
        })
    }

    fn prune_expired_pending_oauth(&self) {
        let cutoff = now_epoch_ms().saturating_sub(PENDING_OAUTH_TTL_MS);
        if let Ok(mut guard) = self.pending_oauth.lock() {
            guard.retain(|_, s| s.created_at_ms >= cutoff);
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

    async fn call_with_401_retry<T, F, Fut>(&self, server_id: &str, mut op: F) -> Result<T, McpRpcError>
    where
        F: FnMut(McpCallOptions) -> Fut,
        Fut: std::future::Future<Output = Result<T, McpRpcError>>,
    {
        let opts = self.call_options_for(server_id).await;
        match op(opts).await {
            Err(e) if e.status == Some(401) => {
                if let Some(refreshed) = self.try_refresh_after_401(server_id).await {
                    op(refreshed).await
                } else {
                    Err(e)
                }
            }
            other => other,
        }
    }

    pub async fn list_tools(&self, server: &McpServer) -> Result<Vec<ToolDefinitionDto>, McpRpcError> {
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
        let mut effective_opts = self.call_options_for(&server.id).await;
        let list_res = match self.client.list_tools_with_options(server, &effective_opts).await {
            Err(e) if e.status == Some(401) => {
                if let Some(refreshed) = self.try_refresh_after_401(&server.id).await {
                    effective_opts = refreshed;
                    self.client
                        .list_tools_with_options(server, &effective_opts)
                        .await
                } else {
                    Err(e)
                }
            }
            other => other,
        };
        match list_res {
            Ok(raw_tools) => {
                let negotiated = self.client.negotiated_status(&server.id);
                let dtos: Vec<ToolDefinitionDto> = raw_tools
                    .into_iter()
                    .map(|t| ToolDefinitionDto {
                        name: t.name,
                        description: t.description,
                        input_schema: t.input_schema.as_object().cloned().unwrap_or_default(),
                        source: "MCP".to_string(),
                        group: server.id.clone(),
                        approval: if t.access == ToolAccess::Read {
                            "ALLOW".to_string()
                        } else {
                            "ASK".to_string()
                        },
                        access: t.access,
                        execution_mode: "AUTO".to_string(),
                        timeout_ms: None,
                        mcp_ui: t.mcp_ui,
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
                            protocol_version: negotiated
                                .as_ref()
                                .map(|n| n.protocol_version.clone())
                                .or_else(|| Some("2025-11-25".to_string())),
                            mode: negotiated
                                .as_ref()
                                .map(|n| n.mode.clone())
                                .or(wire_mode),
                            server_name: negotiated
                                .as_ref()
                                .and_then(|n| n.server_name.clone())
                                .or_else(|| Some(server.name.clone())),
                            supports_tasks: negotiated.as_ref().is_some_and(|n| n.supports_tasks),
                            auth_required: false,
                            auth_challenge: None,
                            error_message: None,
                        },
                    );
                    g.cached_tools.insert(server.id.clone(), dtos.clone());
                    g.cached_servers.insert(server.id.clone(), server.clone());
                }
                // 自动尝试探测 SEP-2640 skills/list（分页拉取，最多 10 页 / 500 条；旧 MCP 静默忽略）
                const MAX_MCP_SKILL_PAGES: usize = 10;
                let mut all_skills = Vec::new();
                let mut seen_cursors = std::collections::HashSet::new();
                let mut cursor: Option<String> = None;
                let mut got_any_page = false;
                for _ in 0..MAX_MCP_SKILL_PAGES {
                    let Ok(skill_page) = self
                        .client
                        .list_skills_with_options(server, cursor.as_deref(), &effective_opts)
                        .await
                    else {
                        break;
                    };
                    got_any_page = true;
                    for skill in skill_page.skills {
                        if all_skills.len() >= MAX_MCP_SKILLS_TOTAL {
                            break;
                        }
                        all_skills.push(skill);
                    }
                    if all_skills.len() >= MAX_MCP_SKILLS_TOTAL {
                        break;
                    }
                    let Some(next) = skill_page
                        .next_cursor
                        .map(|c| c.trim().to_string())
                        .filter(|c| !c.is_empty())
                    else {
                        break;
                    };
                    if !seen_cursors.insert(next.clone()) {
                        break;
                    }
                    cursor = Some(next);
                }
                if let Ok(mut g) = self.inner.lock() {
                    if got_any_page {
                        g.cached_skills.insert(server.id.clone(), all_skills);
                    } else {
                        // 若服务不再支持 skills/list 或拉取失败，清理历史陈旧缓存防幽灵技能残留
                        g.cached_skills.remove(&server.id);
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
                g.cached_skills.remove(&server.id);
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
                Err(rpc_err)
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
    ) -> Result<mio_model::McpSkillListResultDto, McpRpcError> {
        let res = self
            .call_with_401_retry(&server.id, |opts| async move {
                self.client
                    .list_skills_with_options(server, cursor, &opts)
                    .await
            })
            .await?;
        if let Ok(mut g) = self.inner.lock() {
            g.cached_servers.insert(server.id.clone(), server.clone());
            if cursor.is_none() {
                let mut capped = res.skills.clone();
                capped.truncate(MAX_MCP_SKILLS_TOTAL);
                g.cached_skills.insert(server.id.clone(), capped);
            } else {
                let entry = g.cached_skills.entry(server.id.clone()).or_default();
                for skill in &res.skills {
                    if let Some(pos) = entry.iter().position(|e| e.uri == skill.uri) {
                        entry[pos] = skill.clone();
                    } else if entry.len() < MAX_MCP_SKILLS_TOTAL {
                        entry.push(skill.clone());
                    }
                }
            }
        }
        Ok(res)
    }

    pub async fn get_skill(
        &self,
        server: &McpServer,
        uri: &str,
    ) -> Result<mio_model::McpSkillEntryDto, McpRpcError> {
        let entry = self
            .call_with_401_retry(&server.id, |opts| async move {
                self.client.get_skill_with_options(server, uri, &opts).await
            })
            .await?;
        if let Ok(mut g) = self.inner.lock() {
            g.cached_servers.insert(server.id.clone(), server.clone());
        }
        Ok(entry)
    }

    pub async fn read_directory(
        &self,
        server: &McpServer,
        uri: &str,
    ) -> Result<Vec<mio_model::McpDirectoryEntryDto>, McpRpcError> {
        self.call_with_401_retry(&server.id, |opts| async move {
            self.client
                .read_directory_with_options(server, uri, &opts)
                .await
        })
        .await
    }

    pub async fn read_skill_file_verified(
        &self,
        server: &McpServer,
        uri: &str,
        expected_sha256: Option<&str>,
    ) -> Result<mio_model::McpReadSkillFileResponseDto, McpRpcError> {
        self.call_with_401_retry(&server.id, |opts| async move {
            self.client
                .read_skill_file_verified_with_options(server, uri, expected_sha256, &opts)
                .await
        })
        .await
    }

    pub async fn read_resource(
        &self,
        server: &McpServer,
        uri: &str,
    ) -> Result<McpAppResourceDto, McpRpcError> {
        self.call_with_401_retry(&server.id, |opts| async move {
            self.client
                .read_resource_with_options(server, uri, &opts)
                .await
        })
        .await
    }

    pub async fn list_prompts(
        &self,
        server: &McpServer,
    ) -> Result<Vec<mio_model::McpPromptDto>, McpRpcError> {
        self.call_with_401_retry(&server.id, |opts| async move {
            self.client.list_prompts_with_options(server, &opts).await
        })
        .await
    }

    pub async fn get_prompt(
        &self,
        server: &McpServer,
        name: &str,
        arguments: &BTreeMap<String, String>,
    ) -> Result<mio_model::McpGetPromptResultDto, McpRpcError> {
        self.call_with_401_retry(&server.id, |opts| async move {
            self.client
                .get_prompt_with_options(server, name, arguments, &opts)
                .await
        })
        .await
    }

    pub async fn list_resources(
        &self,
        server: &McpServer,
    ) -> Result<Vec<mio_model::McpResourceEntryDto>, McpRpcError> {
        self.call_with_401_retry(&server.id, |opts| async move {
            self.client.list_resources_with_options(server, &opts).await
        })
        .await
    }

    pub async fn call_app_tool(
        &self,
        server: &McpServer,
        name: &str,
        arguments: &Map<String, Value>,
    ) -> Result<Value, McpRpcError> {
        self.call_with_401_retry(&server.id, |opts| async move {
            self.client
                .call_app_tool_with_options(server, name, arguments, &opts)
                .await
        })
        .await
    }

    /// 供 Agent 主循环执行 MCP 工具：解析多模态结果、401 刷新重试一次、自动轮询 MCP Tasks，
    /// 并在工具声明了 `_meta.ui` 时同步产出 `ChatMessagePart::McpApp`。
    pub async fn call_tool(
        &self,
        server: &McpServer,
        name: &str,
        arguments: &Map<String, Value>,
    ) -> Result<ToolResult, String> {
        self.call_tool_with_ui(server, name, arguments, None, None)
            .await
    }

    pub async fn call_tool_with_ui(
        &self,
        server: &McpServer,
        name: &str,
        arguments: &Map<String, Value>,
        mcp_ui: Option<&mio_model::McpAppUiMeta>,
        cancel: Option<tokio_util::sync::CancellationToken>,
    ) -> Result<ToolResult, String> {
        let mut opts = self.call_options_for(&server.id).await;
        opts.cancel = cancel.clone();
        let raw = match self
            .client
            .call_tool_raw_with_options(server, name, arguments, &opts)
            .await
        {
            Ok(v) => v,
            Err(e) if e.status == Some(401) => {
                if let Some(mut refreshed) = self.try_refresh_after_401(&server.id).await {
                    refreshed.cancel = cancel;
                    self.client
                        .call_tool_raw_with_options(server, name, arguments, &refreshed)
                        .await
                        .map_err(String::from)?
                } else {
                    return Err(e.into());
                }
            }
            Err(e) => return Err(e.into()),
        };
        let mut res = mio_tools::parse_tool_call_result(&raw);
        if let Some(ui) = mcp_ui {
            if let Some(part) = mio_tools::build_mcp_app_part(&server.id, name, ui, arguments, &raw)
            {
                res = res.with_mcp_app(part);
            }
        }
        Ok(res)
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
        let base = mio_llm::validate_http_url(&server.url, "MCP 服务 URL")?;
        self.prune_expired_pending_oauth();
        let meta = discover_metadata(&self.http, &base, www_authenticate).await?;
        let client_id = if let Some(ref reg_url) = meta.registration_endpoint {
            register_client(&self.http, reg_url, Some(&base)).await?
        } else {
            "mio".to_string()
        };
        let pkce = generate_pkce();
        let authorize_url = build_authorize_url(&meta, &client_id, &pkce)?;
        {
            let mut guard = self.pending_oauth.lock().unwrap();
            if guard.len() >= MAX_PENDING_OAUTH_SESSIONS {
                if let Some(oldest_key) = guard
                    .iter()
                    .min_by_key(|(_, s)| s.created_at_ms)
                    .map(|(k, _)| k.clone())
                {
                    guard.remove(&oldest_key);
                }
            }
            guard.insert(
                pkce.state.clone(),
                PendingOAuthSession {
                    server_id: server.id.clone(),
                    token_endpoint: meta.token_endpoint,
                    client_id,
                    code_verifier: pkce.verifier,
                    resource: meta.resource,
                    created_at_ms: now_epoch_ms(),
                },
            );
        }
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
        self.prune_expired_pending_oauth();
        let pending = state_param
            .as_deref()
            .and_then(|st| self.pending_oauth.lock().unwrap().remove(st))
            .filter(|s| now_epoch_ms().saturating_sub(s.created_at_ms) <= PENDING_OAUTH_TTL_MS);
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
                if let Err(err) = self
                    .tool_settings
                    .set_mcp_oauth_token(&session.server_id, Some(&token_json))
                {
                    return McpOAuthCallbackResponseDto {
                        handled: true,
                        server_id: Some(session.server_id),
                        success: false,
                        error_message: Some(format!("保存 OAuth 令牌失败：{err}")),
                    };
                }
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

    #[cfg(test)]
    pub(crate) fn insert_cached_for_test(
        &self,
        server: McpServer,
        tools: Vec<ToolDefinitionDto>,
    ) {
        let mut g = self.inner.lock().expect("mcp runtime lock poisoned");
        g.cached_tools.insert(server.id.clone(), tools);
        g.cached_servers.insert(server.id.clone(), server);
    }

    #[cfg(test)]
    pub(crate) fn insert_cached_skills_for_test(
        &self,
        server_id: &str,
        skills: Vec<mio_model::McpSkillEntryDto>,
    ) {
        let mut g = self.inner.lock().expect("mcp runtime lock poisoned");
        g.cached_skills.insert(server_id.to_string(), skills);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    use tokio::net::TcpListener;

    async fn read_http_req(stream: &mut tokio::net::TcpStream) -> Value {
        let mut buf = Vec::new();
        let mut tmp = [0u8; 4096];
        let mut header_end = None;
        let mut content_len = 0usize;
        for _ in 0..50 {
            match tokio::time::timeout(Duration::from_millis(500), stream.read(&mut tmp)).await {
                Ok(Ok(0)) => break,
                Ok(Ok(n)) => {
                    buf.extend_from_slice(&tmp[..n]);
                    if header_end.is_none() {
                        if let Some(pos) = buf.windows(4).position(|w| w == b"\r\n\r\n") {
                            header_end = Some(pos + 4);
                            for line in String::from_utf8_lossy(&buf[..pos]).lines() {
                                if let Some((k, v)) = line.split_once(':') {
                                    if k.trim().eq_ignore_ascii_case("content-length") {
                                        content_len = v.trim().parse().unwrap_or(0);
                                    }
                                }
                            }
                        }
                    }
                    if let Some(he) = header_end {
                        if buf.len() >= he + content_len {
                            return serde_json::from_slice(&buf[he..he + content_len])
                                .unwrap_or(Value::Null);
                        }
                    }
                }
                _ => break,
            }
        }
        Value::Null
    }

    #[tokio::test]
    async fn list_tools_paginates_skills_list_and_stops_on_repeated_cursor() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let seen_cursors = Arc::new(Mutex::new(Vec::<Option<String>>::new()));
        let seen_c = Arc::clone(&seen_cursors);
        tokio::spawn(async move {
            while let Ok((mut stream, _)) = listener.accept().await {
                let seen_c = Arc::clone(&seen_c);
                tokio::spawn(async move {
                    let req = read_http_req(&mut stream).await;
                    let id = req.get("id").cloned().unwrap_or(serde_json::json!(1));
                    let method = req.get("method").and_then(Value::as_str).unwrap_or("");
                    let result = match method {
                        "initialize" => serde_json::json!({
                            "protocolVersion": "2025-11-25",
                            "capabilities": {},
                            "serverInfo": { "name": "mock-mcp", "version": "1.0" }
                        }),
                        "tools/list" => serde_json::json!({ "tools": [] }),
                        "skills/list" => {
                            let cur = req
                                .get("params")
                                .and_then(|p| p.get("cursor"))
                                .and_then(Value::as_str)
                                .map(ToOwned::to_owned);
                            seen_c.lock().unwrap().push(cur.clone());
                            match cur.as_deref() {
                                None => serde_json::json!({
                                    "skills": [{ "uri": "skill://mcp/m1/one", "name": "one", "description": "first" }],
                                    "nextCursor": "c2"
                                }),
                                Some("c2") => serde_json::json!({
                                    "skills": [{ "uri": "skill://mcp/m1/two", "name": "two", "description": "second" }],
                                    "nextCursor": "c2"
                                }),
                                _ => serde_json::json!({ "skills": [] }),
                            }
                        }
                        _ => serde_json::json!({}),
                    };
                    let body = serde_json::json!({ "jsonrpc": "2.0", "id": id, "result": result })
                        .to_string();
                    let resp = format!(
                        "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                        body.len(),
                        body
                    );
                    let _ = stream.write_all(resp.as_bytes()).await;
                });
            }
        });

        let dir = std::env::temp_dir().join(format!("mio-mcp-page-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let mgr = McpRuntimeManager::new(
            Arc::new(McpClient::new()),
            ToolSettingsStore::open(&dir),
        );
        let srv = McpServer {
            id: "m1".into(),
            name: "m1".into(),
            transport: mio_model::McpTransport::Http,
            url: format!("http://{addr}/mcp"),
            command: String::new(),
            args: Vec::new(),
            headers_json: String::new(),
            enabled: true,
        };
        mgr.list_tools(&srv).await.unwrap();
        let names: Vec<String> = mgr
            .cached_skills_all()
            .into_iter()
            .map(|(_, e)| e.name)
            .collect();
        assert_eq!(names, vec!["one", "two"]);
        assert_eq!(
            seen_cursors.lock().unwrap().clone(),
            vec![None, Some("c2".to_string())]
        );
        let _ = std::fs::remove_dir_all(&dir);
    }
}
