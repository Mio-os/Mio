//! Windows 原生 DPAPI（Data Protection API）用户态密钥封装：
//! 用当前 Windows 登录账户凭据透明保护本地 AES 主密钥，零额外密码弹窗。

#[cfg(target_os = "windows")]
pub fn protect_bytes(plain: &[u8]) -> Result<Vec<u8>, String> {
    use windows::Win32::Foundation::{LocalFree, HLOCAL};
    use windows::Win32::Security::Cryptography::{
        CryptProtectData, CRYPTPROTECT_UI_FORBIDDEN, CRYPT_INTEGER_BLOB,
    };

    if plain.is_empty() {
        return Ok(Vec::new());
    }
    let input = CRYPT_INTEGER_BLOB {
        cbData: u32::try_from(plain.len()).map_err(|_| "DPAPI input too large".to_string())?,
        pbData: plain.as_ptr() as *mut u8,
    };
    let mut output = CRYPT_INTEGER_BLOB::default();
    // SAFETY: input 指向有效切片内存；output 由系统 LocalAlloc 分配，随后立即拷贝并 LocalFree。
    unsafe {
        CryptProtectData(
            &input,
            None,
            None,
            None,
            None,
            CRYPTPROTECT_UI_FORBIDDEN,
            &mut output,
        )
        .map_err(|e| format!("Windows DPAPI CryptProtectData failed: {e}"))?;
        let result = if output.pbData.is_null() || output.cbData == 0 {
            Vec::new()
        } else {
            let len = output.cbData as usize;
            let slice = std::slice::from_raw_parts(output.pbData, len);
            let copied = slice.to_vec();
            // 释放前以 volatile 覆写清零系统分配的明文缓冲，防主密钥残留在堆内存
            for i in 0..len {
                std::ptr::write_volatile(output.pbData.add(i), 0);
            }
            copied
        };
        if !output.pbData.is_null() {
            let _ = LocalFree(Some(HLOCAL(output.pbData as _)));
        }
        Ok(result)
    }
}

#[cfg(target_os = "windows")]
pub fn unprotect_bytes(blob: &[u8]) -> Result<Vec<u8>, String> {
    use windows::Win32::Foundation::{LocalFree, HLOCAL};
    use windows::Win32::Security::Cryptography::{
        CryptUnprotectData, CRYPTPROTECT_UI_FORBIDDEN, CRYPT_INTEGER_BLOB,
    };

    if blob.is_empty() {
        return Ok(Vec::new());
    }
    let input = CRYPT_INTEGER_BLOB {
        cbData: u32::try_from(blob.len()).map_err(|_| "DPAPI blob too large".to_string())?,
        pbData: blob.as_ptr() as *mut u8,
    };
    let mut output = CRYPT_INTEGER_BLOB::default();
    // SAFETY: input 指向有效密文切片；output 解密缓冲由系统分配，读取后立刻释放。
    unsafe {
        CryptUnprotectData(
            &input,
            None,
            None,
            None,
            None,
            CRYPTPROTECT_UI_FORBIDDEN,
            &mut output,
        )
        .map_err(|e| format!("Windows DPAPI CryptUnprotectData failed: {e}"))?;
        let result = if output.pbData.is_null() || output.cbData == 0 {
            Vec::new()
        } else {
            let len = output.cbData as usize;
            let slice = std::slice::from_raw_parts(output.pbData, len);
            let copied = slice.to_vec();
            // 释放前以 volatile 覆写清零系统分配的明文缓冲，防主密钥残留在堆内存
            for i in 0..len {
                std::ptr::write_volatile(output.pbData.add(i), 0);
            }
            copied
        };
        if !output.pbData.is_null() {
            let _ = LocalFree(Some(HLOCAL(output.pbData as _)));
        }
        Ok(result)
    }
}

#[cfg(not(target_os = "windows"))]
pub fn protect_bytes(_plain: &[u8]) -> Result<Vec<u8>, String> {
    Err("Windows DPAPI 仅在 Windows 平台可用".to_string())
}

#[cfg(not(target_os = "windows"))]
pub fn unprotect_bytes(_blob: &[u8]) -> Result<Vec<u8>, String> {
    Err("Windows DPAPI 仅在 Windows 平台可用".to_string())
}
