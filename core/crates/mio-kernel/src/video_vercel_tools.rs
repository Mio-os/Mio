//! 视频生成公共工具（归属 `media` 组：`media_generate_video`，异步任务轮询已统一并入 `job_output`）。

use crate::creation_profiles::CreationProfileStore;
use async_trait::async_trait;
use mio_db::MioDb;
use mio_llm::ToolDefinition;
use mio_model::{ToolAccess, VideoSubmitDto};
use mio_tools::{Tool, ToolCallContext, ToolRegistry, ToolResult};
use serde_json::{json, Map, Value};
use std::sync::Arc;

pub fn register_video_tools(
    registry: &mut ToolRegistry,
    db: MioDb,
    creation_profiles: CreationProfileStore,
) {
    registry.register(Arc::new(GenerateVideoTool {
        db,
        profiles: creation_profiles,
    }));
}

struct GenerateVideoTool {
    db: MioDb,
    profiles: CreationProfileStore,
}

#[async_trait]
impl Tool for GenerateVideoTool {
    fn name(&self) -> &str {
        "media_generate_video"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "使用本次运行绑定的视频配置生成视频，始终后台执行，提交后返回任务 ID（完成后自动推送结果回执，可用 job_output 查看）。".into(),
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
            operation: format!("media_generate_video:{}", ctx.call_id),
            arguments: None,
            offer: None,
        };
        match self.profiles.submit_video_task(req) {
            Ok(task) => ToolResult::ok(format!(
                "✅ 已提交后台视频生成任务（完成后系统会自动推送结果回执，无需循环轮询；如需提前查看状态可用 job_output）。\ntask_id: {}\nprofile: {}\nphase: {}",
                task.id, task.profile_name, task.phase
            ))
            .with_background_job(task.id),
            Err(err) => ToolResult::err(format!("提交视频任务失败：{err}")),
        }
    }
}
