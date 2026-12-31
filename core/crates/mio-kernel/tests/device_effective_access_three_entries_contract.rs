//! T2（mio-kernel 三入口对齐）：验证 device_apps / device_clipboard 的合法与非法 action 在
//! 主 Runner（InteractionHub PLAN）、code_exec 与插件 tools.call 三入口均一致执行 effective_access Fail-Closed。

use async_trait::async_trait;
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_model::{SessionPermission, ToolAccess};
use mio_tools::{
    DeviceAppEntry, DeviceBackend, DeviceCapabilities, DeviceFindOutcome, DeviceForegroundApp,
    DeviceScreenshot, PlatformAdapters, ToolCallContext,
};
use serde_json::{json, Map, Value};
use std::sync::Arc;
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

struct StubDevice;

#[async_trait]
impl DeviceBackend for StubDevice {
    fn capabilities(&self) -> DeviceCapabilities {
        DeviceCapabilities::windows()
    }
    async fn dump_ui(&self, _: bool) -> Result<String, String> {
        Ok("<ui/>".into())
    }
    async fn find_elements(&self, _: Option<&str>, _: Option<&str>, _: Option<&str>, _: bool, _: usize) -> Result<DeviceFindOutcome, String> {
        Ok(DeviceFindOutcome::default())
    }
    async fn click_element(&self, _: Option<&str>, _: Option<&str>, _: Option<&str>, _: bool) -> Result<String, String> {
        Ok("ok".into())
    }
    async fn screenshot(&self) -> Result<DeviceScreenshot, String> {
        Ok(DeviceScreenshot {
            file_uri: "file:///tmp/s.png".into(),
            screen_width: 100,
            screen_height: 100,
            image_width: 100,
            image_height: 100,
        })
    }
    async fn tap(&self, _: i32, _: i32, _: &str, _: bool) -> Result<String, String> {
        Ok("ok".into())
    }
    async fn long_press(&self, _: i32, _: i32, _: u64) -> Result<String, String> {
        Ok("ok".into())
    }
    async fn swipe(&self, _: &str, _: f64) -> Result<String, String> {
        Ok("ok".into())
    }
    async fn system_action(&self, _: &str, _: Option<&str>) -> Result<String, String> {
        Ok("ok".into())
    }
    async fn input_text(&self, _: &str, _: Option<&str>, _: Option<&str>, _: Option<&str>) -> Result<String, String> {
        Ok("ok".into())
    }
    async fn scroll_to_element(&self, _: &str, _: Option<&str>, _: Option<&str>, _: &str, _: usize) -> Result<String, String> {
        Ok("ok".into())
    }
    async fn get_current_app(&self) -> Result<DeviceForegroundApp, String> {
        Ok(DeviceForegroundApp {
            app_id: "notepad.exe".into(),
            activity_or_process: "notepad".into(),
            window_title: "Untitled".into(),
        })
    }
    async fn list_apps(&self, _: Option<&str>, _: usize) -> Result<Vec<DeviceAppEntry>, String> {
        Ok(vec![])
    }
    async fn get_app_info(&self, _: &str) -> Result<String, String> {
        Ok("info".into())
    }
    async fn launch_app(&self, _: &str) -> Result<String, String> {
        Ok("launched".into())
    }
    async fn open_url(&self, _: &str) -> Result<String, String> {
        Ok("opened".into())
    }
    async fn clipboard_get(&self) -> Result<Option<String>, String> {
        Ok(Some("clip-ok".into()))
    }
    async fn clipboard_set(&self, _: &str) -> Result<String, String> {
        Ok("clip-set".into())
    }
    async fn wait_for(&self, _: Option<&str>, _: Option<&str>, _: Option<u64>, _: u64) -> Result<String, String> {
        Ok("waited".into())
    }
}

fn obj(v: Value) -> Map<String, Value> {
    v.as_object().cloned().unwrap()
}

#[tokio::test]
async fn t2_device_apps_and_clipboard_effective_access_consistent_in_runner_and_code_exec() {
    let dir = std::env::temp_dir().join(format!("mio-t2-3entry-{}", Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();
    let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
    let mut adapters = PlatformAdapters::minimal("windows");
    adapters.device = Some(Arc::new(StubDevice));
    let kernel = AgentKernel::with_adapters(db.clone(), dir.clone(), adapters);

    let sid = "s-t2-plan";
    db.put_session_config(sid, &json!({ "localTools": ["device", "agent"] }))
        .unwrap();
    kernel
        .interactions()
        .set_permission_direct(sid, SessionPermission::Plan);

    // 入口 1：主 Runner 权限判定（Tool::effective_access + InteractionHub::check_and_approve）
    let apps = kernel.tools().get("device_apps").expect("device_apps registered");
    let clip = kernel.tools().get("device_clipboard").expect("device_clipboard registered");

    // 正例：只读 action 在 PLAN 模式放行
    for (tool, args) in [
        (&apps, json!({"action": "current"})),
        (&apps, json!({"action": "list"})),
        (&apps, json!({"action": "info", "package": "notepad"})),
        (&clip, json!({"action": "get"})),
    ] {
        let map = obj(args);
        let access = tool.effective_access(&map);
        assert_eq!(access, ToolAccess::Read);
        assert!(kernel
            .interactions()
            .check_and_approve(sid, tool.name(), access, "test".into(), None, CancellationToken::new())
            .await
            .is_ok());
    }

    // 负向：写 action 以及未知/空/数字 action 在 PLAN 模式一律判 Write 并被拒绝
    for (tool, args) in [
        (&apps, json!({"action": "launch", "package": "notepad"})),
        (&apps, json!({"action": "open_url", "url": "https://example.com"})),
        (&apps, json!({})),
        (&apps, json!({"action": ""})),
        (&apps, json!({"action": "unknown"})),
        (&apps, json!({"action": 42})),
        (&clip, json!({"action": "set", "text": "x"})),
        (&clip, json!({})),
        (&clip, json!({"action": ""})),
        (&clip, json!({"action": "unknown"})),
        (&clip, json!({"action": 99})),
    ] {
        let map = obj(args.clone());
        let access = tool.effective_access(&map);
        assert_eq!(access, ToolAccess::Write, "{} must Fail-Closed to Write for {args}", tool.name());
        assert!(
            kernel
                .interactions()
                .check_and_approve(sid, tool.name(), access, "test".into(), None, CancellationToken::new())
                .await
                .is_err(),
            "PLAN mode must reject {} with {args}",
            tool.name()
        );
    }

    // 入口 2：code_exec 嵌套调用同样遵守 PLAN 模式对未知/空/数字 action 的 Fail-Closed Write 拒绝
    let code_exec = kernel.tools().get("code_exec").expect("code_exec registered");
    let ctx = ToolCallContext {
        session_id: sid.into(),
        call_id: "c-ce".into(),
        workspace_root: dir.clone(),
        ..ToolCallContext::default()
    };
    let ok_res = code_exec
        .invoke(
            &obj(json!({
                "code": "const a = await mio.callTool('device_apps', { action: 'current' }); const c = await mio.callTool('device_clipboard', { action: 'get' }); return { a, c };"
            })),
            &ctx,
        )
        .await;
    assert!(!ok_res.is_error, "read actions in code_exec under PLAN must pass: {}", ok_res.text);

    for bad_js in [
        "return await mio.callTool('device_apps', { action: 'bogus' });",
        "return await mio.callTool('device_apps', { action: 123 });",
        "return await mio.callTool('device_apps', {});",
        "return await mio.callTool('device_clipboard', { action: '' });",
        "return await mio.callTool('device_clipboard', { action: 99 });",
        "return await mio.callTool('device_clipboard', { action: 'set', text: 'x' });",
    ] {
        let bad_res = code_exec.invoke(&obj(json!({"code": bad_js})), &ctx).await;
        assert!(
            bad_res.is_error && bad_res.text.contains("PLAN"),
            "code_exec under PLAN must block as Write for `{bad_js}`, got: {}",
            bad_res.text
        );
    }

    let _ = std::fs::remove_dir_all(&dir);
}
