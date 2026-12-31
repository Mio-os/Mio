//! 官方 **Skills over MCP (`SEP-2640` / `io.modelcontextprotocol/skills`)** 协议实现：
//! - `skills/list`：分页列举远端 MCP 技能元数据（`uri` / `frontmatter` / 文件清单 `sha256`）；
//! - `skills/get`：按 `uri` 精准读取单个远端技能；
//! - `resources/directory/read`：列举远端技能或资源目录直接子项；
//! - `resources/read` + SHA-256 完整性校验：拉取远端 `SKILL.md` / 附属参考文件并强校验哈希防篡改。

use crate::mcp::{McpCallOptions, McpClient, McpRpcError};
use mio_model::{
    McpDirectoryEntryDto, McpReadSkillFileResponseDto, McpServer, McpSkillEntryDto,
    McpSkillFileEntryDto, McpSkillListResultDto,
};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};

impl McpClient {
    pub async fn list_skills_with_options(
        &self,
        server: &McpServer,
        cursor: Option<&str>,
        opts: &McpCallOptions,
    ) -> Result<McpSkillListResultDto, McpRpcError> {
        let params = match cursor.map(str::trim).filter(|s| !s.is_empty()) {
            Some(c) => json!({ "cursor": c }),
            None => json!({}),
        };
        let resp = self.rpc(server, "skills/list", params, opts).await?;
        let skills = resp
            .get("skills")
            .and_then(Value::as_array)
            .map(|arr| arr.iter().filter_map(parse_skill_entry).collect())
            .unwrap_or_default();
        let next_cursor = resp
            .get("nextCursor")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned);
        Ok(McpSkillListResultDto {
            skills,
            next_cursor,
        })
    }

    pub async fn get_skill_with_options(
        &self,
        server: &McpServer,
        uri: &str,
        opts: &McpCallOptions,
    ) -> Result<McpSkillEntryDto, McpRpcError> {
        let resp = self
            .rpc(server, "skills/get", json!({ "uri": uri }), opts)
            .await?;
        let target = resp.get("skill").unwrap_or(&resp);
        parse_skill_entry(target)
            .ok_or_else(|| McpRpcError::plain(format!("MCP skills/get 返回格式缺少有效 uri：{uri}")))
    }

    pub async fn read_directory_with_options(
        &self,
        server: &McpServer,
        uri: &str,
        opts: &McpCallOptions,
    ) -> Result<Vec<McpDirectoryEntryDto>, McpRpcError> {
        let resp = self
            .rpc(
                server,
                "resources/directory/read",
                json!({ "uri": uri }),
                opts,
            )
            .await?;
        let arr = resp
            .get("entries")
            .or_else(|| resp.get("resources"))
            .and_then(Value::as_array)
            .cloned()
            .unwrap_or_default();
        let mut out = Vec::with_capacity(arr.len());
        for item in arr {
            let Some(obj) = item.as_object() else {
                continue;
            };
            let Some(entry_uri) = obj.get("uri").and_then(Value::as_str) else {
                continue;
            };
            let name = obj
                .get("name")
                .and_then(Value::as_str)
                .map(ToOwned::to_owned)
                .unwrap_or_else(|| {
                    entry_uri
                        .trim_end_matches('/')
                        .rsplit('/')
                        .next()
                        .unwrap_or(entry_uri)
                        .to_string()
                });
            let is_directory = obj
                .get("isDirectory")
                .or_else(|| obj.get("directory"))
                .and_then(Value::as_bool)
                .unwrap_or_else(|| {
                    obj.get("type")
                        .and_then(Value::as_str)
                        .is_some_and(|t| t.eq_ignore_ascii_case("directory"))
                        || entry_uri.ends_with('/')
                });
            out.push(McpDirectoryEntryDto {
                uri: entry_uri.to_string(),
                name,
                is_directory,
                size: obj.get("size").and_then(Value::as_u64),
                mime_type: obj
                    .get("mimeType")
                    .and_then(Value::as_str)
                    .map(ToOwned::to_owned),
            });
        }
        Ok(out)
    }

    /// 通过 `resources/read` 拉取远端技能文件内容，并在声明了 `expected_sha256` 时强制校验完整性（防中间篡改）。
    pub async fn read_skill_file_verified_with_options(
        &self,
        server: &McpServer,
        uri: &str,
        expected_sha256: Option<&str>,
        opts: &McpCallOptions,
    ) -> Result<McpReadSkillFileResponseDto, McpRpcError> {
        let res = self.read_resource_with_options(server, uri, opts).await?;
        if res.html.len() > crate::skills::MAX_SKILL_TEXT_BYTES {
            return Err(McpRpcError::plain(format!(
                "远端 MCP 技能文件体积超过 {} 字节上限（2 MiB），已拒绝加载：{}",
                crate::skills::MAX_SKILL_TEXT_BYTES,
                uri
            )));
        }
        let mut hasher = Sha256::new();
        hasher.update(res.html.as_bytes());
        let actual_sha = format!("{:x}", hasher.finalize());

        let verified = match expected_sha256
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            Some(expected) => {
                let norm_expected = expected
                    .strip_prefix("sha256:")
                    .unwrap_or(expected)
                    .to_ascii_lowercase();
                if norm_expected != actual_sha {
                    return Err(McpRpcError::plain(format!(
                        "SEP-2640 技能文件 SHA-256 校验失败（{}）：期望 {}，实际 {}，已拒绝加载。",
                        uri, norm_expected, actual_sha
                    )));
                }
                true
            }
            None => false,
        };

        Ok(McpReadSkillFileResponseDto {
            uri: uri.to_string(),
            text: res.html,
            sha256: actual_sha,
            verified,
        })
    }
}

fn parse_skill_entry(val: &Value) -> Option<McpSkillEntryDto> {
    let obj = val.as_object()?;
    let uri = obj.get("uri").and_then(Value::as_str)?.trim().to_string();
    if uri.is_empty() {
        return None;
    }
    let frontmatter = obj
        .get("frontmatter")
        .cloned()
        .unwrap_or_else(|| json!({}));
    let name = obj
        .get("name")
        .and_then(Value::as_str)
        .or_else(|| frontmatter.get("name").and_then(Value::as_str))
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned)
        .unwrap_or_else(|| {
            uri.trim_end_matches('/')
                .rsplit('/')
                .next()
                .unwrap_or(&uri)
                .to_string()
        });
    let description = obj
        .get("description")
        .and_then(Value::as_str)
        .or_else(|| frontmatter.get("description").and_then(Value::as_str))
        .unwrap_or("")
        .to_string();
    let files = obj
        .get("files")
        .or_else(|| obj.get("manifest"))
        .and_then(Value::as_array)
        .map(|arr| {
            arr.iter()
                .filter_map(|f| {
                    let fo = f.as_object()?;
                    let path = fo.get("path").and_then(Value::as_str)?.trim().to_string();
                    if path.is_empty() {
                        return None;
                    }
                    Some(McpSkillFileEntryDto {
                        path,
                        sha256: fo
                            .get("sha256")
                            .or_else(|| fo.get("digest"))
                            .and_then(Value::as_str)
                            .map(ToOwned::to_owned),
                        size: fo.get("size").and_then(Value::as_u64),
                        mime_type: fo
                            .get("mimeType")
                            .and_then(Value::as_str)
                            .map(ToOwned::to_owned),
                    })
                })
                .collect()
        })
        .unwrap_or_default();

    Some(McpSkillEntryDto {
        uri,
        name,
        description,
        frontmatter,
        files,
    })
}
