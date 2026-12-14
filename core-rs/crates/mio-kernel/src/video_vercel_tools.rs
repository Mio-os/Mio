//! 视频生成与 Vercel AI Gateway 公共工具组（1:1 对齐 JVM `VideoGenerationTools.kt` & `VercelTools.kt`）：
//! - `video_generation` 组：`generate_video`、`get_video_task`
//! - `vercel_gateway` 组：`vercel_deepseek_search`、`vercel_deepseek_fetch`

use crate::creation_profiles::CreationProfileStore;
use crate::node_helpers::vercel_gateway_query;
use crate::node_stores::ToolSettingsStore;
use async_trait::async_trait;
use mio_db::MioDb;
use mio_llm::{LlmClient, ToolDefinition};
use mio_model::{ToolAccess, VideoSubmitDto};
use mio_tools::{Tool, ToolCallContext, ToolRegistry, ToolResult};
use serde_json::{json, Map, Value};
use std::sync::Arc;

pub fn register_video_and_vercel_tools(
    registry: &mut ToolRegistry,
    db: MioDb,
    creation_profiles: CreationProfileStore,
    tool_settings: ToolSettingsStore,
    llm: LlmClient,
) {
    registry.register(Arc::new(GenerateVideoTool {
        db,
        profiles: creation_profiles.clone(),
    }));
    registry.register(Arc::new(GetVideoTaskTool {
        profiles: creation_profiles,
    }));
    registry.register(Arc::new(VercelDeepseekSearchTool {
        settings: tool_settings.clone(),
        llm: llm.clone(),
    }));
    registry.register(Arc::new(VercelDeepseekFetchTool {
        settings: tool_settings,
        llm,
    }));
}

// ── video_generation 组（2 件）────────────────────────────────────────────────

struct GenerateVideoTool {
    db: MioDb,
    profiles: CreationProfileStore,
}

#[async_trait]
impl Tool for GenerateVideoTool {
    fn name(&self) -> &str {
        "generate_video"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Change
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "使用本次运行绑定的视频配置生成视频，始终后台执行，提交后返回任务 ID。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "prompt": {
                        "type": "string",
                        "description": "视频画面描述提示词"
                    },
                    "profile_id": {
                        "type": "string",
                        "description": "可选视频配置 ID；省略时使用会话或全局绑定的 videoProfileId"
                    }
                },
                "required": ["prompt"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        if ctx.session_id.trim().is_empty() {
            return ToolResult::err("视频工具需要会话身份。");
        }
        let Some(prompt) = args
            .get("prompt")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        else {
            return ToolResult::err("请填写 prompt。");
        };

        let explicit_profile = args
            .get("profile_id")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned);

        let bound_profile = if explicit_profile.is_some() {
            explicit_profile
        } else {
            let db = self.db.clone();
            let sid = ctx.session_id.clone();
            db.run_blocking(move |d| {
                let sess_cfg = d.get_session_config(&sid).ok().flatten();
                let global_cfg = d.get_global_config().ok();
                let pick = |v: Option<&Value>| -> Option<String> {
                    v.and_then(|c| c.get("videoProfileId"))
                        .and_then(Value::as_str)
                        .map(str::trim)
                        .filter(|s| !s.is_empty())
                        .map(ToOwned::to_owned)
                };
                Ok(pick(sess_cfg.as_ref()).or_else(|| pick(global_cfg.as_ref())))
            })
            .await
            .ok()
            .flatten()
        };

        let profile_id = bound_profile.or_else(|| {
            self.profiles
                .list_video_profiles()
                .into_iter()
                .find_map(|p| {
                    p.get("id")
                        .and_then(Value::as_str)
                        .map(str::trim)
                        .filter(|s| !s.is_empty())
                        .map(ToOwned::to_owned)
                })
        });

        let Some(profile_id) = profile_id else {
            return ToolResult::err("当前会话与全局尚未配置视频生成方案（videoProfileId），请先在设置中新建并绑定视频配置。");
        };

        let req = VideoSubmitDto {
            profile_id,
            prompt: prompt.to_string(),
            owner: format!("session:{}", ctx.session_id),
            operation: format!("generate_video:{}", ctx.call_id),
            arguments: None,
            offer: None,
        };
        match self.profiles.submit_video_task(req) {
            Ok(task) => ToolResult::ok(format!(
                "✅ 已提交后台视频生成任务。\ntask_id: {}\nprofile: {}\nphase: {}\n可使用 get_video_task(task_id=\"{}\") 查询进度。",
                task.id, task.profile_name, task.phase, task.id
            )),
            Err(err) => ToolResult::err(format!("提交视频任务失败：{err}")),
        }
    }
}

struct GetVideoTaskTool {
    profiles: CreationProfileStore,
}

#[async_trait]
impl Tool for GetVideoTaskTool {
    fn name(&self) -> &str {
        "get_video_task"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "查询本会话视频任务状态与结果，已保存的作品返回本地引用。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "task_id": {
                        "type": "string",
                        "description": "视频任务 ID"
                    }
                },
                "required": ["task_id"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        if ctx.session_id.trim().is_empty() {
            return ToolResult::err("视频工具需要会话身份。");
        }
        let Some(task_id) = args
            .get("task_id")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        else {
            return ToolResult::err("请填写 task_id。");
        };
        let owner = format!("session:{}", ctx.session_id);
        let Some(task) = self.profiles.find_video_task(task_id, &owner) else {
            return ToolResult::err(format!("未找到本会话的视频任务：{task_id}"));
        };
        ToolResult::ok(format!(
            "视频任务 {}\n状态：{}\n配置：{}\n提示词：{}\n详情：{}",
            task.id, task.phase, task.profile_name, task.prompt, task.detail
        ))
    }
}

// ── vercel_gateway 组（2 件）──────────────────────────────────────────────────

const MAX_QUERY_CHARS: usize = 128;
const MAX_URL_CHARS: usize = 8192;

struct VercelDeepseekSearchTool {
    settings: ToolSettingsStore,
    llm: LlmClient,
}

#[async_trait]
impl Tool for VercelDeepseekSearchTool {
    fn name(&self) -> &str {
        "vercel_deepseek_search"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "通过 Vercel AI Gateway 使用 DeepSeek 搜索公开网页，返回整理后的结果及可用来源。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "query": {
                        "type": "string",
                        "minLength": 1,
                        "maxLength": MAX_QUERY_CHARS
                    }
                },
                "required": ["query"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(q) = args
            .get("query")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty() && s.chars().count() <= MAX_QUERY_CHARS)
        else {
            return ToolResult::err("请输入 1–128 个字符的搜索词。");
        };
        let key = self.settings.get().vercel_gateway_api_key;
        let res = vercel_gateway_query(&self.llm.traced_http(), &key, Some(q), None).await;
        format_vercel_result("vercel_deepseek_search", "query", q, res)
    }
}

struct VercelDeepseekFetchTool {
    settings: ToolSettingsStore,
    llm: LlmClient,
}

#[async_trait]
impl Tool for VercelDeepseekFetchTool {
    fn name(&self) -> &str {
        "vercel_deepseek_fetch"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "通过 Vercel AI Gateway 使用 DeepSeek 读取已知网址，返回网页内容摘要。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "url": {
                        "type": "string",
                        "minLength": 1,
                        "maxLength": MAX_URL_CHARS
                    }
                },
                "required": ["url"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(raw) = args
            .get("url")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| {
                !s.is_empty()
                    && s.len() <= MAX_URL_CHARS
                    && (s.starts_with("https://") || s.starts_with("http://"))
                    && !s.contains('@')
            })
        else {
            return ToolResult::err("请输入带主机名且无账号密码的 HTTP(S) 网址。");
        };
        let key = self.settings.get().vercel_gateway_api_key;
        let res = vercel_gateway_query(&self.llm.traced_http(), &key, None, Some(raw)).await;
        format_vercel_result("vercel_deepseek_fetch", "url", raw, res)
    }
}

fn format_vercel_result(
    tool_name: &str,
    field: &str,
    value: &str,
    res: mio_model::VercelGatewayResponseDto,
) -> ToolResult {
    if !res.ok {
        let msg = match res.failure.as_deref() {
            Some("NOT_CONFIGURED") => "请先在 Vercel AI Gateway 工具设置中保存 API Key。",
            Some("AUTHENTICATION") => "Vercel AI Gateway API Key 无效。",
            Some("ACCESS") => "当前 Vercel 账户没有访问此模型或工具的权限。",
            Some("BUDGET") => "Vercel AI Gateway 余额不足或预算已用尽。",
            Some("RATE_LIMIT") => "Vercel AI Gateway 请求限流，请稍后重试。",
            Some("NETWORK") => "Vercel AI Gateway 连接失败或超时。",
            Some("UPSTREAM") => "Vercel AI Gateway 或 DeepSeek 暂时无法完成请求。",
            Some("UNCONFIRMED_EXECUTION") => "Vercel AI Gateway 回执缺少 DeepSeek 工具执行证据。",
            _ => "Vercel AI Gateway 返回的内容不可用。",
        };
        return ToolResult::err(msg);
    }
    let mut out = format!("{tool_name}\n{field} = {value}\n\n{}", res.text);
    if !res.source_urls.is_empty() {
        out.push_str("\n\n来源\n");
        out.push_str(&res.source_urls.join("\n"));
    }
    ToolResult::ok(out)
}
