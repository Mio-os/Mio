//! 跨平台 `provider.api_key` AES-256-GCM 落盘编解码器：
//! - 密文格式 `enc:v1:<standard-base64(iv12 || ciphertext || gcm_tag16)>`，与 JVM `LocalFileAesKeyCipher` 及 Android `KeystoreApiKeyCipher` 100% 字节级互通；
//! - 明文历史库记录（不含 `enc:v1:` 前缀）自动透传兼容，零破坏迁移；
//! - 主密钥持久化：Windows 通过注入的 `KeyProtector`（DPAPI）加密落盘为 `master.key.dpapi`，同时无缝兼容读取 JVM 既有的 `api_key.key`。

use aes_gcm::aead::{Aead, KeyInit};
use aes_gcm::{Aes256Gcm, Nonce};
use base64::engine::general_purpose::STANDARD;
use base64::Engine;
use rand::RngCore;
use std::fs;
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};

const MAX_KEY_FILE_BYTES: u64 = 64 * 1024;

fn read_key_file_bounded(path: &Path) -> Option<Vec<u8>> {
    let file = fs::File::open(path).ok()?;
    let mut buf = Vec::new();
    file.take(MAX_KEY_FILE_BYTES + 1).read_to_end(&mut buf).ok()?;
    if buf.len() as u64 > MAX_KEY_FILE_BYTES {
        return None;
    }
    Some(buf)
}

/// 原子创建新主密钥文件，绝不覆写已存在的目标文件（跨进程/跨实例并发首启防主密钥静默覆写）。
/// 返回 `Ok(true)` 表示本次成功创建；`Ok(false)` 表示目标已由并发竞争者先一步落盘，调用方应重读胜出密钥。
fn write_key_file_create_new(
    path: &Path,
    bytes: &[u8],
    restrict_owner_only: bool,
) -> Result<bool, String> {
    let parent = path.parent().ok_or_else(|| "invalid key path".to_string())?;
    let name = path.file_name().and_then(|s| s.to_str()).unwrap_or("key");
    let tmp = parent.join(format!("{name}.{}.tmp", uuid::Uuid::new_v4()));
    let write_res = (|| -> std::io::Result<()> {
        let mut opts = fs::OpenOptions::new();
        opts.create_new(true).write(true);
        #[cfg(unix)]
        if restrict_owner_only {
            use std::os::unix::fs::OpenOptionsExt;
            opts.mode(0o600);
        }
        #[cfg(not(unix))]
        let _ = restrict_owner_only;
        let mut f = opts.open(&tmp)?;
        f.write_all(bytes)?;
        f.sync_all()
    })();
    if let Err(e) = write_res {
        let _ = fs::remove_file(&tmp);
        return Err(format!("persist cipher key failed: {e}"));
    }
    match fs::hard_link(&tmp, path) {
        Ok(()) => {
            let _ = fs::remove_file(&tmp);
            Ok(true)
        }
        Err(e) if e.kind() == std::io::ErrorKind::AlreadyExists => {
            let _ = fs::remove_file(&tmp);
            Ok(false)
        }
        Err(_) => {
            // 极少数不支持硬链接的文件系统回退为 create_new(true) 直写，依然绝不覆盖既有文件
            let _ = fs::remove_file(&tmp);
            let mut opts = fs::OpenOptions::new();
            opts.create_new(true).write(true);
            #[cfg(unix)]
            if restrict_owner_only {
                use std::os::unix::fs::OpenOptionsExt;
                opts.mode(0o600);
            }
            match opts.open(path) {
                Ok(mut f) => {
                    f.write_all(bytes)
                        .and_then(|_| f.sync_all())
                        .map_err(|e| format!("persist cipher key failed: {e}"))?;
                    Ok(true)
                }
                Err(e) if e.kind() == std::io::ErrorKind::AlreadyExists => Ok(false),
                Err(e) => Err(format!("create cipher key failed: {e}")),
            }
        }
    }
}

fn write_key_file_atomic(path: &Path, bytes: &[u8], restrict_owner_only: bool) -> Result<(), String> {
    let parent = path.parent().ok_or_else(|| "invalid key path".to_string())?;
    let name = path.file_name().and_then(|s| s.to_str()).unwrap_or("key");
    let tmp = parent.join(format!("{name}.{}.tmp", uuid::Uuid::new_v4()));
    let write_res = (|| -> std::io::Result<()> {
        let mut opts = fs::OpenOptions::new();
        opts.create_new(true).write(true);
        #[cfg(unix)]
        if restrict_owner_only {
            use std::os::unix::fs::OpenOptionsExt;
            opts.mode(0o600);
        }
        #[cfg(not(unix))]
        let _ = restrict_owner_only;
        let mut f = opts.open(&tmp)?;
        f.write_all(bytes)?;
        f.sync_all()
    })();
    if let Err(e) = write_res {
        let _ = fs::remove_file(&tmp);
        return Err(format!("persist cipher key failed: {e}"));
    }
    if let Err(e) = fs::rename(&tmp, path) {
        let _ = fs::remove_file(&tmp);
        return Err(format!("rename cipher key failed: {e}"));
    }
    Ok(())
}

const PREFIX: &str = "enc:v1:";
const IV_LEN: usize = 12;
const KEY_LEN: usize = 32;
const RAW_KEY_FILE: &str = "api_key.key";
const JVM_PROVIDER_KEY_SUBDIR: &str = "keys";
const JVM_PROVIDER_KEY_FILE: &str = "provider-api.key";
const DPAPI_KEY_FILE: &str = "master.key.dpapi";

/// 平台级主密钥保护插槽（Windows 由 `mio-platform-windows` 用 DPAPI 实现；Android 由 `mio-platform-android`
/// 通过 `encrypt_field`/`decrypt_field` 直连 Keystore `mio.provider.api_key.v1`，与 JVM `KeystoreApiKeyCipher`
/// 100% 字节级互通；Linux/macOS 可选接 Keyring 或回退 0600 文件）。
pub trait KeyProtector: Send + Sync {
    fn protect(&self, plain: &[u8]) -> Result<Vec<u8>, String>;
    fn unprotect(&self, protected: &[u8]) -> Result<Vec<u8>, String>;

    /// 可选直加字段密文钩子：返回 `Some(Ok("enc:v1:..."))` 时绕过本地 AES 主密钥文件，直接由平台硬件密钥库加密。
    fn encrypt_field(&self, _plain: &str) -> Option<Result<String, String>> {
        None
    }

    /// 可选直解字段密文钩子：返回 `Some(Ok(plain))` 时直接由平台硬件密钥库解密。
    fn decrypt_field(&self, _stored: &str) -> Option<Result<String, String>> {
        None
    }
}

#[derive(Clone)]
pub struct ApiKeyCipher {
    inner: Arc<Mutex<CipherState>>,
}

struct CipherState {
    key_dir: Option<PathBuf>,
    protector: Option<Arc<dyn KeyProtector>>,
    cached_key: Option<[u8; KEY_LEN]>,
}

impl ApiKeyCipher {
    pub fn open(key_dir: PathBuf, protector: Option<Arc<dyn KeyProtector>>) -> Self {
        Self {
            inner: Arc::new(Mutex::new(CipherState {
                key_dir: Some(key_dir),
                protector,
                cached_key: None,
            })),
        }
    }

    pub fn in_memory() -> Self {
        let mut key = [0u8; KEY_LEN];
        rand::rng().fill_bytes(&mut key);
        Self::from_raw_key(key)
    }

    pub fn from_raw_key(key: [u8; KEY_LEN]) -> Self {
        Self {
            inner: Arc::new(Mutex::new(CipherState {
                key_dir: None,
                protector: None,
                cached_key: Some(key),
            })),
        }
    }

    pub fn try_encrypt(&self, plain: &str) -> Result<String, String> {
        if plain.is_empty() || plain.starts_with(PREFIX) {
            return Ok(plain.to_string());
        }
        if let Some(prot) = self.protector_clone() {
            if let Some(res) = prot.encrypt_field(plain) {
                return res;
            }
        }
        let key = self.load_or_create_key()?;
        let cipher = Aes256Gcm::new_from_slice(&key).map_err(|e| format!("初始化主密钥失败：{e}"))?;
        let mut iv = [0u8; IV_LEN];
        rand::rng().fill_bytes(&mut iv);
        let ct = cipher
            .encrypt(Nonce::from_slice(&iv), plain.as_bytes())
            .map_err(|e| format!("AES-256-GCM 加密失败：{e}"))?;
        let mut combined = Vec::with_capacity(IV_LEN + ct.len());
        combined.extend_from_slice(&iv);
        combined.extend_from_slice(&ct);
        Ok(format!("{PREFIX}{}", STANDARD.encode(combined)))
    }

    pub fn decrypt(&self, stored: &str) -> String {
        if stored.is_empty() || !stored.starts_with(PREFIX) {
            return stored.to_string();
        }
        if let Some(prot) = self.protector_clone() {
            if let Some(res) = prot.decrypt_field(stored) {
                return res.unwrap_or_default();
            }
        }
        let Ok(raw) = STANDARD.decode(&stored[PREFIX.len()..]) else {
            return String::new();
        };
        if raw.len() <= IV_LEN {
            return String::new();
        }
        let Ok(Some(key)) = self.load_existing_key() else {
            return String::new();
        };
        let Ok(cipher) = Aes256Gcm::new_from_slice(&key) else {
            return String::new();
        };
        let (iv, ct) = raw.split_at(IV_LEN);
        match cipher.decrypt(Nonce::from_slice(iv), ct) {
            Ok(bytes) => String::from_utf8(bytes).unwrap_or_default(),
            Err(_) => String::new(),
        }
    }

    fn protector_clone(&self) -> Option<Arc<dyn KeyProtector>> {
        self.inner.lock().ok().and_then(|st| st.protector.clone())
    }

    fn load_existing_key(&self) -> Result<Option<[u8; KEY_LEN]>, String> {
        let mut st = self.inner.lock().map_err(|_| "cipher lock poisoned")?;
        if let Some(k) = st.cached_key {
            return Ok(Some(k));
        }
        let Some(dir) = st.key_dir.clone() else {
            return Ok(None);
        };
        // 1. 优先兼容同目录既有 JVM `keys/provider-api.key` 与历史 `api_key.key`（保障 JVM <-> Rust 同库无损互切）
        let raw_candidates = [
            dir.join(JVM_PROVIDER_KEY_SUBDIR).join(JVM_PROVIDER_KEY_FILE),
            dir.join(RAW_KEY_FILE),
        ];
        for raw_path in raw_candidates {
            if let Some(mut bytes) = read_key_file_bounded(&raw_path) {
                if bytes.len() == KEY_LEN {
                    let mut key = [0u8; KEY_LEN];
                    key.copy_from_slice(&bytes);
                    bytes.fill(0);
                    if let Some(ref prot) = st.protector {
                        let dpapi_path = dir.join(DPAPI_KEY_FILE);
                        if !dpapi_path.is_file() {
                            if let Ok(blob) = prot.protect(&key) {
                                let _ = write_key_file_atomic(&dpapi_path, &blob, true);
                            }
                        }
                    }
                    st.cached_key = Some(key);
                    return Ok(Some(key));
                }
            }
        }
        // 2. 其次读取 DPAPI 保护主密钥 `master.key.dpapi`
        let dpapi_path = dir.join(DPAPI_KEY_FILE);
        if let (Some(ref prot), Some(blob)) = (&st.protector, read_key_file_bounded(&dpapi_path)) {
            if let Ok(mut plain) = prot.unprotect(&blob) {
                if plain.len() == KEY_LEN {
                    let mut key = [0u8; KEY_LEN];
                    key.copy_from_slice(&plain);
                    plain.fill(0);
                    st.cached_key = Some(key);
                    return Ok(Some(key));
                }
                plain.fill(0);
            }
        }
        Ok(None)
    }

    fn load_or_create_key(&self) -> Result<[u8; KEY_LEN], String> {
        if let Some(existing) = self.load_existing_key()? {
            return Ok(existing);
        }
        let mut st = self.inner.lock().map_err(|_| "cipher lock poisoned")?;
        if let Some(k) = st.cached_key {
            return Ok(k);
        }
        if let Some(ref dir) = st.key_dir {
            // 若磁盘已存在非空主密钥文件却无法解密/读取（如切换 OS 用户致 DPAPI 失败或文件受损），
            // 绝不静默生成新密钥覆盖旧文件，防止历史加密 API Key 永久不可恢复。
            for existing_path in [
                dir.join(DPAPI_KEY_FILE),
                dir.join(JVM_PROVIDER_KEY_SUBDIR).join(JVM_PROVIDER_KEY_FILE),
                dir.join(RAW_KEY_FILE),
            ] {
                if existing_path
                    .metadata()
                    .map(|m| m.is_file() && m.len() > 0)
                    .unwrap_or(false)
                {
                    return Err(format!(
                        "检测到既有主密钥文件 {} 但无法读取或解密，已拒绝覆盖以保护历史密文。",
                        existing_path.display()
                    ));
                }
            }
        }
        let mut key = [0u8; KEY_LEN];
        rand::rng().fill_bytes(&mut key);
        let mut raced_existing = false;
        if let Some(ref dir) = st.key_dir {
            fs::create_dir_all(dir)
                .map_err(|e| format!("create cipher key dir failed: {e}"))?;
            let mut saved_protected = false;
            if let Some(ref prot) = st.protector {
                if let Ok(blob) = prot.protect(&key) {
                    match write_key_file_create_new(&dir.join(DPAPI_KEY_FILE), &blob, true) {
                        Ok(true) => saved_protected = true,
                        Ok(false) => {
                            raced_existing = true;
                            saved_protected = true;
                        }
                        Err(_) => {}
                    }
                }
            }
            if !saved_protected {
                let raw_path = dir.join(RAW_KEY_FILE);
                if !write_key_file_create_new(&raw_path, &key, true)? {
                    raced_existing = true;
                }
            }
        }
        if raced_existing {
            drop(st);
            if let Some(existing) = self.load_existing_key()? {
                return Ok(existing);
            }
            return Err("检测到并发创建的主密钥文件但无法读取，已拒绝覆盖。".to_string());
        }
        st.cached_key = Some(key);
        Ok(key)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    struct XorTestProtector;
    impl KeyProtector for XorTestProtector {
        fn protect(&self, plain: &[u8]) -> Result<Vec<u8>, String> {
            Ok(plain.iter().map(|b| b ^ 0xA5).collect())
        }
        fn unprotect(&self, protected: &[u8]) -> Result<Vec<u8>, String> {
            Ok(protected.iter().map(|b| b ^ 0xA5).collect())
        }
    }

    #[test]
    fn enc_v1_roundtrip_and_plaintext_compat_and_protected_vault() {
        let dir = std::env::temp_dir().join(format!("mio-cipher-{}", uuid::Uuid::new_v4()));
        let cipher = ApiKeyCipher::open(dir.clone(), Some(Arc::new(XorTestProtector)));

        // 明文旧记录透传
        assert_eq!(cipher.decrypt("sk-legacy-plain"), "sk-legacy-plain");
        assert_eq!(cipher.try_encrypt("").unwrap(), "");

        // 加密落盘并校验主密钥仅以保护形态存在
        let enc = cipher.try_encrypt("sk-live-secret-999").unwrap();
        assert!(enc.starts_with("enc:v1:"));
        assert_ne!(enc, "sk-live-secret-999");
        assert!(dir.join(DPAPI_KEY_FILE).is_file());
        assert!(!dir.join(RAW_KEY_FILE).exists());

        // 重建实例验证可解回原文
        let reopened = ApiKeyCipher::open(dir.clone(), Some(Arc::new(XorTestProtector)));
        assert_eq!(reopened.decrypt(&enc), "sk-live-secret-999");

        // 密文格式校验：base64(12B IV + len(plain) + 16B GCM tag)
        let raw = STANDARD.decode(&enc[PREFIX.len()..]).unwrap();
        assert_eq!(raw.len(), 12 + "sk-live-secret-999".len() + 16);

        let _ = fs::remove_dir_all(&dir);
    }

    struct DirectFieldProtector;
    impl KeyProtector for DirectFieldProtector {
        fn protect(&self, plain: &[u8]) -> Result<Vec<u8>, String> {
            Ok(plain.to_vec())
        }
        fn unprotect(&self, protected: &[u8]) -> Result<Vec<u8>, String> {
            Ok(protected.to_vec())
        }
        fn encrypt_field(&self, plain: &str) -> Option<Result<String, String>> {
            Some(Ok(format!("{PREFIX}{}", STANDARD.encode(plain.as_bytes()))))
        }
        fn decrypt_field(&self, stored: &str) -> Option<Result<String, String>> {
            let rest = stored.strip_prefix(PREFIX)?;
            let raw = STANDARD.decode(rest).ok()?;
            Some(String::from_utf8(raw).map_err(|e| e.to_string()))
        }
    }

    #[test]
    fn direct_field_protector_bypasses_local_key_files() {
        let dir = std::env::temp_dir().join(format!("mio-direct-cipher-{}", uuid::Uuid::new_v4()));
        let cipher = ApiKeyCipher::open(dir.clone(), Some(Arc::new(DirectFieldProtector)));
        let enc = cipher.try_encrypt("sk-android-shared").unwrap();
        assert!(enc.starts_with(PREFIX));
        assert_eq!(cipher.decrypt(&enc), "sk-android-shared");
        assert_eq!(cipher.decrypt("sk-plain"), "sk-plain");
        assert!(!dir.exists(), "direct field cipher must not create local key files");
    }

    #[test]
    fn load_or_create_key_errors_when_key_cannot_be_persisted() {
        let blocker = std::env::temp_dir().join(format!("mio-cipher-file-{}", uuid::Uuid::new_v4()));
        fs::write(&blocker, b"not-a-directory").unwrap();
        let cipher = ApiKeyCipher::open(blocker.clone(), None);
        let res = cipher.try_encrypt("sk-should-fail");
        assert!(res.is_err(), "must fail instead of returning ephemeral in-memory key");
        let _ = fs::remove_file(&blocker);
    }

    #[test]
    fn loads_jvm_provider_api_key_and_rejects_corrupt_length() {
        let dir = std::env::temp_dir().join(format!("mio-jvm-key-{}", uuid::Uuid::new_v4()));
        let jvm_key_path = dir.join("keys").join("provider-api.key");
        fs::create_dir_all(jvm_key_path.parent().unwrap()).unwrap();

        // 1. 正例：读取 JVM `keys/provider-api.key` 并解回用同密钥加密的 `enc:v1:` 密文
        let mut raw_key = [0u8; KEY_LEN];
        for (idx, byte) in raw_key.iter_mut().enumerate() {
            *byte = (idx as u8).wrapping_mul(7).wrapping_add(3);
        }
        fs::write(&jvm_key_path, raw_key).unwrap();
        let jvm_cipher = ApiKeyCipher::from_raw_key(raw_key);
        let enc = jvm_cipher.try_encrypt("vck_jvm_to_rust_99").unwrap();

        let rust_cipher = ApiKeyCipher::open(dir.clone(), Some(Arc::new(XorTestProtector)));
        assert_eq!(rust_cipher.decrypt(&enc), "vck_jvm_to_rust_99");
        assert!(dir.join(DPAPI_KEY_FILE).is_file(), "should mirror JVM key into protected blob");

        // 2. 反例：密钥文件长度损坏（16B）且无其他有效密钥时解密必须返回空串
        let bad_dir = std::env::temp_dir().join(format!("mio-jvm-bad-key-{}", uuid::Uuid::new_v4()));
        let bad_key_path = bad_dir.join("keys").join("provider-api.key");
        fs::create_dir_all(bad_key_path.parent().unwrap()).unwrap();
        fs::write(&bad_key_path, [1u8; 16]).unwrap();
        let bad_cipher = ApiKeyCipher::open(bad_dir.clone(), None);
        assert_eq!(bad_cipher.decrypt(&enc), "");

        let _ = fs::remove_dir_all(&dir);
        let _ = fs::remove_dir_all(&bad_dir);
    }

    struct FailingUnprotectProtector;
    impl KeyProtector for FailingUnprotectProtector {
        fn protect(&self, plain: &[u8]) -> Result<Vec<u8>, String> {
            Ok(plain.to_vec())
        }
        fn unprotect(&self, _protected: &[u8]) -> Result<Vec<u8>, String> {
            Err("DPAPI user mismatch".to_string())
        }
    }

    #[test]
    fn load_or_create_key_refuses_to_overwrite_unreadable_existing_master_key() {
        let dir = std::env::temp_dir().join(format!("mio-dpapi-preserve-{}", uuid::Uuid::new_v4()));
        fs::create_dir_all(&dir).unwrap();
        let dpapi_path = dir.join(DPAPI_KEY_FILE);
        let original_blob = b"precious-dpapi-blob-from-other-session";
        fs::write(&dpapi_path, original_blob).unwrap();

        let cipher = ApiKeyCipher::open(dir.clone(), Some(Arc::new(FailingUnprotectProtector)));
        let err = cipher
            .try_encrypt("sk-new-key")
            .expect_err("must refuse to clobber existing unreadable dpapi key");
        assert!(err.contains("已拒绝覆盖"), "err={err}");
        assert_eq!(
            fs::read(&dpapi_path).unwrap(),
            original_blob,
            "existing master.key.dpapi must remain untouched"
        );
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn concurrent_separate_cipher_instances_converge_on_single_master_key() {
        let dir = std::env::temp_dir().join(format!("mio-cipher-race-{}", uuid::Uuid::new_v4()));
        let barrier = Arc::new(std::sync::Barrier::new(2));
        let d1 = dir.clone();
        let d2 = dir.clone();
        let b1 = barrier.clone();
        let b2 = barrier.clone();
        let t1 = std::thread::spawn(move || {
            let c = ApiKeyCipher::open(d1, Some(Arc::new(XorTestProtector)));
            b1.wait();
            c.try_encrypt("secret-from-db").unwrap()
        });
        let t2 = std::thread::spawn(move || {
            let c = ApiKeyCipher::open(d2, Some(Arc::new(XorTestProtector)));
            b2.wait();
            c.try_encrypt("secret-from-auth").unwrap()
        });
        let ct1 = t1.join().unwrap();
        let ct2 = t2.join().unwrap();
        let fresh = ApiKeyCipher::open(dir.clone(), Some(Arc::new(XorTestProtector)));
        assert_eq!(fresh.decrypt(&ct1), "secret-from-db");
        assert_eq!(fresh.decrypt(&ct2), "secret-from-auth");
        let _ = fs::remove_dir_all(&dir);
    }
}
