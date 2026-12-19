//! Cloudflare R2 S3v4 预签名校验、对象上传与加密凭据仓库（1:1 对齐 JVM `R2Client.kt` 与 `MediaRepositoryImpl.kt`）。

use chrono::{DateTime, Utc};
use hmac::{Hmac, Mac};
use mio_db::ApiKeyCipher;
use mio_llm::{TracedHttpClient, WireLogObserver};
use mio_model::MediaSettingsDto;
use reqwest::Client;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::BTreeMap;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::Duration;

type HmacSha256 = Hmac<Sha256>;

/// R2 单对象读取硬字节上限（64 MiB，防恶意/异常超大对象撑爆内存）。
pub const MAX_R2_OBJECT_BYTES: usize = 64 * 1024 * 1024;

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
struct PersistedR2State {
    #[serde(default)]
    cloud_output: bool,
    #[serde(default)]
    r2_endpoint: String,
    #[serde(default)]
    r2_bucket: String,
    #[serde(default)]
    access_key_enc: String,
    #[serde(default)]
    secret_enc: String,
}

impl PersistedR2State {
    fn to_dto(&self) -> MediaSettingsDto {
        let connected = !self.r2_bucket.trim().is_empty()
            && !self.r2_endpoint.trim().is_empty()
            && !self.access_key_enc.is_empty()
            && !self.secret_enc.is_empty();
        MediaSettingsDto {
            cloud_output: self.cloud_output,
            r2_endpoint: self.r2_endpoint.clone(),
            r2_bucket: self.r2_bucket.clone(),
            connected,
        }
    }
}

/// 1:1 对齐 JVM `R2Signer` 的 AWS4-HMAC-SHA256 预签名器。
#[derive(Debug, Clone)]
pub struct R2Signer {
    pub host: String,
    pub bucket: String,
    access_key: String,
    secret: String,
}

impl R2Signer {
    pub fn new(host: &str, bucket: &str, access_key: &str, secret: &str) -> Result<Self, String> {
        let host_lc = host.trim().to_ascii_lowercase();
        if host_lc.is_empty() {
            return Err("请输入 R2 S3 API Endpoint".to_string());
        }
        if !is_valid_r2_host(&host_lc) {
            return Err(
                "R2 Endpoint 格式不合法，请填写包含 32 位 Account ID 的 *.r2.cloudflarestorage.com 地址"
                    .to_string(),
            );
        }
        let b = bucket.trim();
        if !is_valid_bucket(b) {
            return Err("R2 桶名称无效".to_string());
        }
        let ak = access_key.trim();
        let sk = secret.trim();
        if ak.is_empty() || sk.is_empty() {
            return Err("请填写 R2 S3 密钥".to_string());
        }
        Ok(Self {
            host: host_lc,
            bucket: b.to_string(),
            access_key: ak.to_string(),
            secret: sk.to_string(),
        })
    }

    pub fn sign(
        &self,
        method: &str,
        key: &str,
        ttl_seconds: u64,
        headers: &BTreeMap<String, String>,
        query: &BTreeMap<String, String>,
        now: DateTime<Utc>,
    ) -> String {
        let path = if key.is_empty() {
            format!("/{}", self.bucket)
        } else {
            let encoded_key = key
                .split('/')
                .map(aws_percent_encode)
                .collect::<Vec<_>>()
                .join("/");
            format!("/{}/{encoded_key}", self.bucket)
        };
        let timestamp = now.format("%Y%m%dT%H%M%SZ").to_string();
        let date = &timestamp[..8];
        let scope = format!("{date}/auto/s3/aws4_request");

        let mut signed: BTreeMap<String, String> = headers
            .iter()
            .map(|(k, v)| (k.to_ascii_lowercase(), v.clone()))
            .collect();
        signed.insert("host".to_string(), self.host.clone());
        let signed_headers = signed.keys().cloned().collect::<Vec<_>>().join(";");
        let mut canonical_headers = String::new();
        for (k, v) in &signed {
            canonical_headers.push_str(k);
            canonical_headers.push(':');
            canonical_headers.push_str(v);
            canonical_headers.push('\n');
        }

        let mut params = query.clone();
        params.insert("X-Amz-Algorithm".to_string(), "AWS4-HMAC-SHA256".to_string());
        params.insert(
            "X-Amz-Credential".to_string(),
            format!("{}/{scope}", self.access_key),
        );
        params.insert("X-Amz-Date".to_string(), timestamp.clone());
        params.insert("X-Amz-Expires".to_string(), ttl_seconds.to_string());
        params.insert("X-Amz-SignedHeaders".to_string(), signed_headers.clone());

        let mut encoded_pairs: Vec<(String, String)> = params
            .iter()
            .map(|(k, v)| (aws_percent_encode(k), aws_percent_encode(v)))
            .collect();
        encoded_pairs.sort_by(|a, b| a.0.cmp(&b.0));
        let canonical_query = encoded_pairs
            .iter()
            .map(|(k, v)| format!("{k}={v}"))
            .collect::<Vec<_>>()
            .join("&");

        let canonical = format!(
            "{method}\n{path}\n{canonical_query}\n{canonical_headers}\n{signed_headers}\nUNSIGNED-PAYLOAD"
        );
        let digest = sha256_hex(canonical.as_bytes());
        let material = format!("AWS4-HMAC-SHA256\n{timestamp}\n{scope}\n{digest}");
        let k_date = hmac_sha256(format!("AWS4{}", self.secret).as_bytes(), date.as_bytes());
        let k_region = hmac_sha256(&k_date, b"auto");
        let k_service = hmac_sha256(&k_region, b"s3");
        let k_signing = hmac_sha256(&k_service, b"aws4_request");
        let signature = hex_lower(&hmac_sha256(&k_signing, material.as_bytes()));
        format!(
            "https://{}{path}?{canonical_query}&X-Amz-Signature={signature}",
            self.host
        )
    }
}

/// 规范化并校验 R2 S3 API Endpoint（对齐 JVM `parseR2EndpointHost`：自动补 `https://`，允许末尾 `/<桶名>`）。
pub fn parse_r2_endpoint_host(endpoint: &str, bucket: &str) -> Result<String, String> {
    let trimmed = endpoint.trim();
    if trimmed.is_empty() {
        return Err("请输入 R2 S3 API Endpoint".to_string());
    }
    let with_scheme = if trimmed.contains("://") {
        trimmed.to_string()
    } else {
        format!("https://{trimmed}")
    };
    let parsed = reqwest::Url::parse(&with_scheme)
        .map_err(|_| "R2 Endpoint 格式无效".to_string())?;
    if !parsed.scheme().eq_ignore_ascii_case("https") {
        return Err("R2 Endpoint 必须使用 https://".to_string());
    }
    if !parsed.username().is_empty()
        || parsed.password().is_some()
        || parsed.port().is_some()
        || parsed.query().is_some()
        || parsed.fragment().is_some()
    {
        return Err("R2 Endpoint 不能包含端口或查询参数".to_string());
    }
    let host = parsed
        .host_str()
        .map(str::to_ascii_lowercase)
        .unwrap_or_default();
    if host.is_empty() {
        return Err("请输入 R2 S3 API Endpoint".to_string());
    }
    let path = parsed.path().trim_matches('/');
    if !path.is_empty() && path != bucket.trim() {
        return Err(format!("Endpoint 路径 /{path} 与桶名 {} 不一致", bucket.trim()));
    }
    Ok(host)
}

#[derive(Clone)]
pub struct R2MediaStore {
    settings_file: PathBuf,
    cipher: ApiKeyCipher,
    http: TracedHttpClient,
    state: Arc<Mutex<PersistedR2State>>,
    /// 仅单测注入：重定向 S3 请求目标地址到本机 Mock 服务端（生产恒为 `None`）。
    test_override_origin: Arc<Mutex<Option<String>>>,
}

impl R2MediaStore {
    pub fn open(media_root: &Path, cipher: ApiKeyCipher) -> Self {
        let settings_file = media_root.join("r2_settings.json");
        let loaded: PersistedR2State =
            crate::node_stores::read_json_bounded(&settings_file, 1024 * 1024).unwrap_or_default();
        let http = TracedHttpClient::from_client(
            Client::builder()
                .redirect(reqwest::redirect::Policy::none())
                .connect_timeout(Duration::from_secs(15))
                .timeout(Duration::from_secs(30))
                .build()
                .expect("failed to build R2 HTTP client"),
        );
        Self {
            settings_file,
            cipher,
            http,
            state: Arc::new(Mutex::new(loaded)),
            test_override_origin: Arc::new(Mutex::new(None)),
        }
    }

    pub fn with_wire_observer(mut self, observer: Option<WireLogObserver>) -> Self {
        self.http = self.http.with_observer(observer);
        self
    }

    pub fn set_test_override_origin(&self, origin: Option<String>) {
        *self.test_override_origin.lock().expect("r2 override lock") = origin;
    }

    pub fn settings(&self) -> MediaSettingsDto {
        self.state.lock().expect("r2 state lock").to_dto()
    }

    pub async fn connect_r2(
        &self,
        endpoint: &str,
        bucket: &str,
        access_key: &str,
        secret: &str,
    ) -> Result<MediaSettingsDto, String> {
        let b = bucket.trim();
        let host = parse_r2_endpoint_host(endpoint, b)?;
        let signer = R2Signer::new(&host, b, access_key, secret)?;
        self.check_bucket(&signer).await?;

        let enc_ak = self.cipher.try_encrypt(access_key.trim())?;
        let enc_sk = self.cipher.try_encrypt(secret.trim())?;
        let dto = {
            let mut g = self.state.lock().expect("r2 state lock");
            let mut next = g.clone();
            next.r2_endpoint = format!("https://{host}");
            next.r2_bucket = b.to_string();
            next.access_key_enc = enc_ak;
            next.secret_enc = enc_sk;
            self.persist_locked(&next)?;
            *g = next;
            g.to_dto()
        };
        Ok(dto)
    }

    pub async fn test_connection(&self) -> Result<(), String> {
        let signer = self.active_signer()?;
        self.check_bucket(&signer).await
    }

    pub fn set_cloud_output(&self, enabled: bool) -> Result<MediaSettingsDto, String> {
        if enabled {
            let _ = self.active_signer()?;
        }
        let mut g = self.state.lock().expect("r2 state lock");
        let mut next = g.clone();
        next.cloud_output = enabled;
        self.persist_locked(&next)?;
        *g = next;
        Ok(g.to_dto())
    }

    pub async fn put_if_absent_when_enabled(
        &self,
        key: &str,
        bytes: &[u8],
        mime: &str,
    ) -> Result<bool, String> {
        let enabled = self.state.lock().expect("r2 state lock").cloud_output;
        if !enabled {
            return Ok(false);
        }
        let signer = self.active_signer()?;
        let mut headers = BTreeMap::new();
        headers.insert("content-type".to_string(), mime.to_string());
        headers.insert("if-none-match".to_string(), "*".to_string());
        let url = self.rewrite_for_test(signer.sign("PUT", key, 300, &headers, &BTreeMap::new(), Utc::now()));
        let resp = self
            .http
            .put(&url)
            .header("Content-Type", mime)
            .header("If-None-Match", "*")
            .body(bytes.to_vec())
            .send()
            .await
            .map_err(|e| format!("R2 请求连接失败：{e}"))?;
        let code = resp.status().as_u16();
        if (200..300).contains(&code) || code == 412 {
            Ok(true)
        } else {
            Err(format!("R2 上传失败（HTTP {code}）"))
        }
    }

    pub async fn delete_object(&self, key: &str) -> Result<bool, String> {
        let k = key.trim();
        if k.is_empty() {
            return Ok(false);
        }
        let Ok(signer) = self.active_signer() else {
            return Ok(false);
        };
        let url = self.rewrite_for_test(signer.sign(
            "DELETE",
            k,
            60,
            &BTreeMap::new(),
            &BTreeMap::new(),
            Utc::now(),
        ));
        let resp = self
            .http
            .delete(&url)
            .send()
            .await
            .map_err(|e| format!("R2 删除请求失败：{e}"))?;
        let code = resp.status().as_u16();
        if (200..300).contains(&code) || code == 404 {
            Ok(true)
        } else {
            Err(format!("R2 删除对象失败（HTTP {code}）"))
        }
    }

    pub async fn get_object(&self, key: &str) -> Result<Vec<u8>, String> {
        self.get_object_with_limit(key, MAX_R2_OBJECT_BYTES).await
    }

    pub(crate) async fn get_object_with_limit(
        &self,
        key: &str,
        max_bytes: usize,
    ) -> Result<Vec<u8>, String> {
        let k = key.trim();
        if k.is_empty() {
            return Err("R2 对象键为空".to_string());
        }
        let signer = self.active_signer()?;
        let url = self.rewrite_for_test(signer.sign(
            "GET",
            k,
            120,
            &BTreeMap::new(),
            &BTreeMap::new(),
            Utc::now(),
        ));
        let mut resp = self
            .http
            .get(&url)
            .send()
            .await
            .map_err(|e| format!("R2 读取请求失败：{e}"))?;
        if !resp.status().is_success() {
            return Err(format!("R2 读取对象失败（HTTP {}）", resp.status().as_u16()));
        }
        if let Some(cl) = resp
            .headers()
            .get(reqwest::header::CONTENT_LENGTH)
            .and_then(|v| v.to_str().ok())
            .and_then(|s| s.trim().parse::<u64>().ok())
        {
            if cl > max_bytes as u64 {
                return Err(format!(
                    "R2 对象体积超出安全上限（{} 字节 > {} 字节）",
                    cl, max_bytes
                ));
            }
        }
        let mut out = Vec::new();
        while let Some(chunk) = resp
            .chunk()
            .await
            .map_err(|e| format!("读取 R2 响应体失败：{e}"))?
        {
            if out.len().saturating_add(chunk.len()) > max_bytes {
                return Err(format!(
                    "R2 对象流式读取超出安全上限（最大 {} 字节）",
                    max_bytes
                ));
            }
            out.extend_from_slice(&chunk);
        }
        Ok(out)
    }

    fn active_signer(&self) -> Result<R2Signer, String> {
        let g = self.state.lock().expect("r2 state lock").clone();
        if g.r2_bucket.trim().is_empty() || g.r2_endpoint.trim().is_empty() {
            return Err("请先连接 Cloudflare R2".to_string());
        }
        let host = parse_r2_endpoint_host(&g.r2_endpoint, &g.r2_bucket)?;
        let ak = self.cipher.decrypt(&g.access_key_enc);
        let sk = self.cipher.decrypt(&g.secret_enc);
        R2Signer::new(&host, &g.r2_bucket, &ak, &sk)
    }

    async fn check_bucket(&self, signer: &R2Signer) -> Result<(), String> {
        let mut query = BTreeMap::new();
        query.insert("list-type".to_string(), "2".to_string());
        query.insert("max-keys".to_string(), "1".to_string());
        let url = self.rewrite_for_test(signer.sign("GET", "", 60, &BTreeMap::new(), &query, Utc::now()));
        let resp = self
            .http
            .get(&url)
            .send()
            .await
            .map_err(|e| format!("R2 请求连接失败：{e}"))?;
        match resp.status().as_u16() {
            200..=299 => Ok(()),
            403 => Err("R2 鉴权失败（HTTP 403），请检查密钥与桶权限".to_string()),
            404 => Err("R2 桶不存在（HTTP 404），请检查桶名".to_string()),
            code => Err(format!("R2 桶连接失败（HTTP {code}）")),
        }
    }

    fn rewrite_for_test(&self, signed_url: String) -> String {
        let ov = self.test_override_origin.lock().expect("r2 override lock").clone();
        let Some(origin) = ov else {
            return signed_url;
        };
        if let Ok(parsed) = reqwest::Url::parse(&signed_url) {
            let q = parsed
                .query()
                .map(|s| format!("?{s}"))
                .unwrap_or_default();
            return format!("{}{}{q}", origin.trim_end_matches('/'), parsed.path());
        }
        signed_url
    }

    fn persist_locked(&self, state: &PersistedR2State) -> Result<(), String> {
        crate::creation_workers::atomic_write_json(&self.settings_file, state)
    }
}

fn is_valid_r2_host(host: &str) -> bool {
    let suffix = ".r2.cloudflarestorage.com";
    let Some(prefix) = host.strip_suffix(suffix) else {
        return false;
    };
    let (acct, region_ok) = match prefix.split_once('.') {
        Some((a, reg)) => (a, matches!(reg, "eu" | "fedramp" | "us")),
        None => (prefix, true),
    };
    region_ok && acct.len() == 32 && acct.bytes().all(|b| matches!(b, b'0'..=b'9' | b'a'..=b'f'))
}

fn is_valid_bucket(bucket: &str) -> bool {
    let bytes = bucket.as_bytes();
    if bytes.len() < 3 || bytes.len() > 63 {
        return false;
    }
    let is_alnum = |b: u8| matches!(b, b'a'..=b'z' | b'0'..=b'9');
    is_alnum(bytes[0])
        && is_alnum(bytes[bytes.len() - 1])
        && bytes.iter().all(|&b| is_alnum(b) || b == b'-')
}

fn aws_percent_encode(input: &str) -> String {
    const HEX: &[u8; 16] = b"0123456789ABCDEF";
    let mut out = String::with_capacity(input.len());
    for &b in input.as_bytes() {
        if matches!(b, b'a'..=b'z' | b'A'..=b'Z' | b'0'..=b'9' | b'-' | b'.' | b'_' | b'~') {
            out.push(b as char);
        } else {
            out.push('%');
            out.push(HEX[(b >> 4) as usize] as char);
            out.push(HEX[(b & 0x0f) as usize] as char);
        }
    }
    out
}

fn hmac_sha256(key: &[u8], data: &[u8]) -> Vec<u8> {
    let mut mac = HmacSha256::new_from_slice(key).expect("HMAC key");
    mac.update(data);
    mac.finalize().into_bytes().to_vec()
}

fn sha256_hex(data: &[u8]) -> String {
    let mut h = Sha256::new();
    h.update(data);
    hex_lower(&h.finalize())
}

fn hex_lower(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use chrono::TimeZone;

    #[test]
    fn r2_endpoint_validation_and_s3v4_signature_match_jvm() {
        let host = parse_r2_endpoint_host(
            "0123456789abcdef0123456789abcdef.r2.cloudflarestorage.com/mio-media",
            "mio-media",
        )
        .unwrap();
        assert_eq!(host, "0123456789abcdef0123456789abcdef.r2.cloudflarestorage.com");
        assert!(parse_r2_endpoint_host("http://0123456789abcdef0123456789abcdef.r2.cloudflarestorage.com", "mio-media").is_err());

        let signer = R2Signer::new(&host, "mio-media", "AKIAEXAMPLE", "SECRETEXAMPLE").unwrap();
        let mut query = BTreeMap::new();
        query.insert("list-type".into(), "2".into());
        query.insert("max-keys".into(), "1".into());
        let ts = Utc.with_ymd_and_hms(2026, 4, 1, 12, 0, 0).unwrap();
        let url = signer.sign("GET", "", 60, &BTreeMap::new(), &query, ts);
        assert!(url.starts_with("https://0123456789abcdef0123456789abcdef.r2.cloudflarestorage.com/mio-media?"));
        assert!(url.contains("X-Amz-Algorithm=AWS4-HMAC-SHA256"));
        assert!(url.contains("X-Amz-Date=20260401T120000Z"));
        assert!(url.contains("&X-Amz-Signature="));
    }

    #[test]
    fn r2_signer_distinguishes_empty_endpoint_from_invalid_endpoint_format() {
        // 反例 1：空值提示「请输入 R2 S3 API Endpoint」
        let empty_err = R2Signer::new("   ", "mio-media", "AKIA", "SECRET").unwrap_err();
        assert_eq!(empty_err, "请输入 R2 S3 API Endpoint");

        // 反例 2：格式不合法（缺少 32 位 Account ID）严禁复用空值提示
        let invalid_host = parse_r2_endpoint_host("https://example.r2.cloudflarestorage.com", "mio-media").unwrap();
        let format_err = R2Signer::new(&invalid_host, "mio-media", "AKIA", "SECRET").unwrap_err();
        assert_ne!(format_err, "请输入 R2 S3 API Endpoint");
        assert!(
            format_err.contains("32 位 Account ID") && format_err.contains("r2.cloudflarestorage.com"),
            "unexpected format error: {format_err}"
        );

        // 反例 3：非 Cloudflare 域名同样给出格式不合法提示
        let foreign_err = R2Signer::new("evil.example.com", "mio-media", "AKIA", "SECRET").unwrap_err();
        assert!(foreign_err.contains("格式不合法"));

        // 正例边界：带区域后缀的合法 32 位 hex Account ID 应通过
        let eu_signer = R2Signer::new(
            "0123456789abcdef0123456789abcdef.eu.r2.cloudflarestorage.com",
            "mio-media",
            "AKIA",
            "SECRET",
        );
        assert!(eu_signer.is_ok());
    }

    #[tokio::test]
    async fn r2_get_object_enforces_streaming_byte_cap_and_non_panicking_cipher() {
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        use tokio::net::TcpListener;

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let server = tokio::spawn(async move {
            for _ in 0..4 {
                let Ok((mut sock, _)) = listener.accept().await else {
                    break;
                };
                let mut req_buf = [0u8; 2048];
                let n = sock.read(&mut req_buf).await.unwrap_or(0);
                let req_str = String::from_utf8_lossy(&req_buf[..n]);
                let first_line = req_str.lines().next().unwrap_or("");
                let resp = if first_line.contains("/mio-media/big") {
                    let body = vec![b'X'; 512];
                    let mut raw = format!(
                        "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                        body.len()
                    )
                    .into_bytes();
                    raw.extend_from_slice(&body);
                    raw
                } else if first_line.contains("/mio-media/small") {
                    let body = b"ok-bytes";
                    let mut raw = format!(
                        "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                        body.len()
                    )
                    .into_bytes();
                    raw.extend_from_slice(body);
                    raw
                } else {
                    b"HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nOK"
                        .to_vec()
                };
                let _ = sock.write_all(&resp).await;
            }
        });

        let dir = std::env::temp_dir().join(format!("mio-r2-cap-{}", uuid::Uuid::new_v4()));
        let store = R2MediaStore::open(&dir, ApiKeyCipher::in_memory());
        store.set_test_override_origin(Some(format!("http://{addr}")));
        store
            .connect_r2(
                "0123456789abcdef0123456789abcdef.r2.cloudflarestorage.com",
                "mio-media",
                "AKIA_TEST",
                "SECRET_TEST",
            )
            .await
            .unwrap();

        let small = store.get_object_with_limit("small", 128).await.unwrap();
        assert_eq!(small, b"ok-bytes");

        let err = store
            .get_object_with_limit("big", 128)
            .await
            .expect_err("oversized object must be rejected by bounded cap");
        assert!(err.contains("上限"), "unexpected err: {err}");

        // 反例：cipher 无法持久化主密钥时 connect_r2 必须返回 Err 而不是 panic
        let blocker = std::env::temp_dir().join(format!("mio-r2-block-{}", uuid::Uuid::new_v4()));
        std::fs::write(&blocker, b"not-a-dir").unwrap();
        let broken_store = R2MediaStore::open(&dir, ApiKeyCipher::open(blocker.clone(), None));
        broken_store.set_test_override_origin(Some(format!("http://{addr}")));
        let cipher_err = broken_store
            .connect_r2(
                "0123456789abcdef0123456789abcdef.r2.cloudflarestorage.com",
                "mio-media",
                "AKIA_TEST",
                "SECRET_TEST",
            )
            .await
            .expect_err("cipher failure must return Err cleanly");
        assert!(!cipher_err.is_empty());

        server.abort();
        let _ = std::fs::remove_dir_all(&dir);
        let _ = std::fs::remove_file(&blocker);
    }

    #[test]
    fn set_cloud_output_preserves_memory_state_when_disk_persist_fails() {
        let blocker = std::env::temp_dir().join(format!("mio-r2-ro-{}", uuid::Uuid::new_v4()));
        std::fs::write(&blocker, b"file-blocks-dir").unwrap();
        let store = R2MediaStore::open(&blocker, ApiKeyCipher::in_memory());
        {
            let mut g = store.state.lock().unwrap();
            g.r2_endpoint =
                "https://0123456789abcdef0123456789abcdef.r2.cloudflarestorage.com".into();
            g.r2_bucket = "mio-media".into();
            g.access_key_enc = "AKIA".into();
            g.secret_enc = "SECRET".into();
            g.cloud_output = false;
        }
        assert!(
            store.set_cloud_output(true).is_err(),
            "persist failure must return Err"
        );
        assert!(
            !store.settings().cloud_output,
            "failed persist must NOT mutate in-memory cloud_output"
        );
        let _ = std::fs::remove_file(&blocker);
    }
}
