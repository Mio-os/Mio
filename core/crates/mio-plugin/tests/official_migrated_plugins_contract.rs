use mio_plugin::{
    classify_risk, read_agent_plugin_from_dir, validate_manifest, validate_url_permission,
    PluginInvokeOptions, PluginStore, QuickJsPluginRuntime,
};
use serde_json::{json, Map};
use std::collections::{BTreeMap, HashSet};
use std::io::Read;
use std::path::{Path, PathBuf};
use zip::ZipArchive;

fn repo_root() -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR"))
        .parent()
        .and_then(Path::parent)
        .and_then(Path::parent)
        .expect("repo root")
        .to_path_buf()
}

fn collect_dir_files(root: &Path) -> BTreeMap<String, Vec<u8>> {
    fn walk(base: &Path, cur: &Path, out: &mut BTreeMap<String, Vec<u8>>) {
        let mut entries: Vec<_> = std::fs::read_dir(cur)
            .expect("read_dir")
            .map(|e| e.expect("entry").path())
            .collect();
        entries.sort();
        for p in entries {
            if p.is_dir() {
                walk(base, &p, out);
            } else if p.is_file() {
                let rel = p
                    .strip_prefix(base)
                    .expect("strip_prefix")
                    .to_string_lossy()
                    .replace('\\', "/");
                out.insert(rel, std::fs::read(&p).expect("read file"));
            }
        }
    }
    let mut map = BTreeMap::new();
    walk(root, root, &mut map);
    map
}

fn collect_zip_files(zip_bytes: &[u8]) -> BTreeMap<String, Vec<u8>> {
    let mut archive = ZipArchive::new(std::io::Cursor::new(zip_bytes)).expect("open zip");
    let mut map = BTreeMap::new();
    for i in 0..archive.len() {
        let mut f = archive.by_index(i).expect("zip entry");
        if f.is_dir() {
            continue;
        }
        let name = f.name().expect("zip entry name").into_owned();
        let mut buf = Vec::new();
        f.read_to_end(&mut buf).expect("read zip entry");
        map.insert(name, buf);
    }
    map
}

fn expect_business_err(label: &str, res: Result<String, String>, expected_substr: &str) {
    let err = res.expect_err(&format!("{label} must return Err"));
    for forbidden in ["SyntaxError", "ReferenceError", "TypeError", "不存在"] {
        assert!(
            !err.contains(forbidden),
            "{label} hit JS/runtime failure ({forbidden}) instead of business validation: {err}"
        );
    }
    assert!(
        err.contains(expected_substr),
        "{label} error did not contain {expected_substr:?}; actual={err:?}"
    );
}

#[tokio::test]
async fn t4_migrated_niche_plugins_stage_install_and_execute_in_quickjs() {
    let plugins_dir = repo_root().join("examples").join("plugins");
    let cases = [
        (
            "moegirl",
            vec!["moegirl_search", "moegirl_page", "moegirl_sections"],
            "https://moegirl.icu/api.php",
        ),
        (
            "hanime",
            vec!["hanime_search", "hanime_details"],
            "https://hanime1.me/search",
        ),
        (
            "vercel_gateway",
            vec!["vercel_search", "vercel_fetch"],
            "https://ai-gateway.vercel.sh/v1/chat/completions",
        ),
    ];

    let tmp_root = std::env::temp_dir().join(format!(
        "mio_t4_migrated_plugins_{}",
        uuid::Uuid::new_v4()
    ));
    let store = PluginStore::open(tmp_root.join("plugins"));
    let runtime = QuickJsPluginRuntime::standalone(tmp_root.join("runtime"));
    let mut existing_tools = HashSet::new();
    let mut installed_dirs: BTreeMap<&str, (PathBuf, String, Vec<String>)> = BTreeMap::new();

    for (id, expected_tools, allowed_url) in cases {
        let dir = plugins_dir.join(id);
        let zip_path = plugins_dir.join(format!("{id}.zip"));
        assert!(dir.is_dir(), "missing plugin dir: {}", dir.display());
        assert!(zip_path.is_file(), "missing plugin zip: {}", zip_path.display());

        // 1. Source directory vs .zip byte-for-byte parity.
        let zip_bytes = std::fs::read(&zip_path).expect("read zip");
        let dir_files = collect_dir_files(&dir);
        let zip_files = collect_zip_files(&zip_bytes);
        assert_eq!(
            dir_files, zip_files,
            "{id}.zip must match directory files byte-for-byte"
        );

        // 2. Strict Agent Plugins 1.0.0 manifest + minimal scoped http:<host> permissions.
        let (dir_manifest, _) = read_agent_plugin_from_dir(&dir)
            .unwrap_or_else(|e| panic!("read_agent_plugin_from_dir({id}) failed: {e}"));
        validate_manifest(&dir_manifest)
            .unwrap_or_else(|e| panic!("validate_manifest({id}) failed: {e}"));
        assert_eq!(dir_manifest.id, id);
        let risk = classify_risk(&dir_manifest);
        assert!(
            !risk.requires_second_confirm,
            "migrated plugin {id} should use scoped http:<host> permissions without high-risk second confirm"
        );
        assert!(
            !dir_manifest.permissions.iter().any(|p| p == "http"),
            "migrated plugin {id} must not request wildcard http permission"
        );
        let actual_tools: Vec<&str> = dir_manifest.tools.iter().map(|t| t.name.as_str()).collect();
        assert_eq!(actual_tools, expected_tools, "tool list mismatch for {id}");

        // 3. SSRF & cross-host permission boundary enforcement.
        assert!(
            validate_url_permission(&dir_manifest.permissions, "http", allowed_url, &["http", "https"]).is_ok(),
            "{id} should allow declared host {allowed_url}"
        );
        assert!(
            validate_url_permission(
                &dir_manifest.permissions,
                "http",
                "https://evil.example.com/pwn",
                &["http", "https"],
            )
            .is_err(),
            "{id} must reject undeclared external host"
        );
        assert!(
            validate_url_permission(
                &dir_manifest.permissions,
                "http",
                "http://127.0.0.1:8080/internal",
                &["http", "https"],
            )
            .is_err(),
            "{id} must reject loopback SSRF target"
        );

        // 4. Secret settings assertions (hanime.cookie, vercel_gateway.api_key & model).
        if id == "hanime" {
            let cookie = dir_manifest
                .settings
                .iter()
                .find(|s| s.get("key").and_then(|v| v.as_str()) == Some("cookie"))
                .expect("hanime must declare cookie setting");
            assert_eq!(
                cookie.get("type").and_then(|v| v.as_str()),
                Some("secret"),
                "hanime.cookie must be type=secret"
            );
        } else if id == "vercel_gateway" {
            let api_key = dir_manifest
                .settings
                .iter()
                .find(|s| s.get("key").and_then(|v| v.as_str()) == Some("api_key"))
                .expect("vercel_gateway must declare api_key setting");
            assert_eq!(
                api_key.get("type").and_then(|v| v.as_str()),
                Some("secret"),
                "vercel_gateway.api_key must be type=secret"
            );
            assert_eq!(
                api_key.get("required").and_then(|v| v.as_bool()),
                Some(true),
                "vercel_gateway.api_key must be required=true"
            );
            let model = dir_manifest
                .settings
                .iter()
                .find(|s| s.get("key").and_then(|v| v.as_str()) == Some("model"))
                .expect("vercel_gateway must declare configurable model setting");
            let default_model = model
                .get("default")
                .and_then(|v| v.as_str())
                .expect("vercel_gateway.model must have default");
            assert!(
                !default_model.to_lowercase().contains("deepseek"),
                "vercel_gateway default model must not hardcode deepseek, got {default_model}"
            );
        }

        // 5. Real PluginStore ZIP stage + install.
        let staged = store
            .stage_zip(&zip_bytes)
            .unwrap_or_else(|e| panic!("stage_zip({id}.zip) failed: {e}"));
        let installed = store
            .install_from_staging(Path::new(&staged.staging_path), Some(false), &existing_tools, true)
            .unwrap_or_else(|e| panic!("install_from_staging({id}) failed: {e}"));
        assert_eq!(
            installed.manifest.as_ref().map(|m| m.id.as_str()),
            Some(id)
        );
        for t in &expected_tools {
            existing_tools.insert((*t).to_string());
        }
        installed_dirs.insert(
            id,
            (
                PathBuf::from(installed.dir_path),
                dir_manifest.entry.clone(),
                dir_manifest.permissions.clone(),
            ),
        );
    }

    // 6. Real QuickJsPluginRuntime business-validation & mio.config.all() execution assertions.
    //    (Kills SyntaxError, ReferenceError, missing export, and broken mio.config bridge.)
    let (mg_dir, mg_entry, mg_perms) = &installed_dirs["moegirl"];
    let mg_opts = PluginInvokeOptions::basic("moegirl", mg_perms.clone());
    expect_business_err(
        "moegirl_search empty",
        runtime
            .invoke_handler_with_options(mg_dir, mg_entry, "moegirl_search", &Map::new(), &json!({}), &mg_opts)
            .await,
        "未提供搜索关键词",
    );
    let mut neg_page = Map::new();
    neg_page.insert("pageid".into(), json!(-5));
    expect_business_err(
        "moegirl_page negative pageid",
        runtime
            .invoke_handler_with_options(mg_dir, mg_entry, "moegirl_page", &neg_page, &json!({}), &mg_opts)
            .await,
        "请提供 pageid 或 title",
    );
    expect_business_err(
        "moegirl_sections empty",
        runtime
            .invoke_handler_with_options(mg_dir, mg_entry, "moegirl_sections", &Map::new(), &json!({}), &mg_opts)
            .await,
        "section_titles 或 template_names",
    );

    let (hn_dir, hn_entry, hn_perms) = &installed_dirs["hanime"];
    let hn_opts = PluginInvokeOptions::basic("hanime", hn_perms.clone());
    expect_business_err(
        "hanime_details empty",
        runtime
            .invoke_handler_with_options(hn_dir, hn_entry, "hanime_details", &Map::new(), &json!({}), &hn_opts)
            .await,
        "缺少参数 video",
    );
    let mut bad_vid = Map::new();
    bad_vid.insert("video".into(), json!("not-a-valid-video-id"));
    expect_business_err(
        "hanime_details invalid video",
        runtime
            .invoke_handler_with_options(hn_dir, hn_entry, "hanime_details", &bad_vid, &json!({}), &hn_opts)
            .await,
        "无法识别视频 ID",
    );

    let (vg_dir, vg_entry, vg_perms) = &installed_dirs["vercel_gateway"];
    let vg_opts = PluginInvokeOptions::basic("vercel_gateway", vg_perms.clone());
    expect_business_err(
        "vercel_search empty",
        runtime
            .invoke_handler_with_options(vg_dir, vg_entry, "vercel_search", &Map::new(), &json!({}), &vg_opts)
            .await,
        "1–128 个字符",
    );
    let mut valid_q = Map::new();
    valid_q.insert("query".into(), json!("rust async"));
    expect_business_err(
        "vercel_search unconfigured via mio.config.all()",
        runtime
            .invoke_handler_with_options(vg_dir, vg_entry, "vercel_search", &valid_q, &json!({}), &vg_opts)
            .await,
        "保存 API Key",
    );
    let mut bad_url = Map::new();
    bad_url.insert("url".into(), json!("https://user:pass@example.com/"));
    expect_business_err(
        "vercel_fetch credential url",
        runtime
            .invoke_handler_with_options(vg_dir, vg_entry, "vercel_fetch", &bad_url, &json!({}), &vg_opts)
            .await,
        "无账号密码的 HTTP(S) 网址",
    );
    let mut valid_url = Map::new();
    valid_url.insert("url".into(), json!("https://example.com/docs"));
    expect_business_err(
        "vercel_fetch unconfigured via mio.config.all()",
        runtime
            .invoke_handler_with_options(vg_dir, vg_entry, "vercel_fetch", &valid_url, &json!({}), &vg_opts)
            .await,
        "保存 API Key",
    );

    let _ = std::fs::remove_dir_all(&tmp_root);
}
