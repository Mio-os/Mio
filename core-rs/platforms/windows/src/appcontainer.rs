//! Windows AppContainer 能力隔离沙箱（Win10/11 免管理员权限，默认拒绝一切沙箱外读写与网络）：
//! - 使用 `CreateAppContainerProfile` / `DeriveAppContainerSidFromAppContainerName` 获取专属容器 SID；
//! - 仅对目标 `sandbox_root`（及其 `.mio-sandbox-tmp`）授予该容器 SID 的 `FILE_ALL_ACCESS` ACL，
//!   对工作区之外的用户目录（如 `%USERPROFILE%\.ssh`、文档、桌面等）从内核层**同时拦截读与写**；
//! - `allow_network == false` 时不附带任何网络能力 SID（内核强制断网）；`allow_network == true` 时附带 `internetClient`；
//! - 经 `STARTUPINFOEXW` + `PROC_THREAD_ATTRIBUTE_SECURITY_CAPABILITIES` + `CREATE_SUSPENDED` 启动并绑定 `ChildJobGuard`。

#[cfg(target_os = "windows")]
pub mod imp {
    use std::ffi::c_void;
    use std::path::Path;
    use windows::core::{PCWSTR, PWSTR};
    use windows::Win32::Foundation::{
        CloseHandle, LocalFree, ERROR_ALREADY_EXISTS, HANDLE, HLOCAL,
    };
    use windows::Win32::Security::Authorization::{
        ConvertStringSidToSidW, GetNamedSecurityInfoW, SetEntriesInAclW, SetNamedSecurityInfoW,
        EXPLICIT_ACCESS_W, GRANT_ACCESS, REVOKE_ACCESS, SE_FILE_OBJECT, TRUSTEE_IS_SID,
        TRUSTEE_IS_UNKNOWN, TRUSTEE_W,
    };
    use windows::Win32::Security::Isolation::{
        CreateAppContainerProfile, DeleteAppContainerProfile,
        DeriveAppContainerSidFromAppContainerName,
    };
    use windows::Win32::Security::{
        FreeSid, ACL, DACL_SECURITY_INFORMATION, PSID, PSECURITY_DESCRIPTOR, SECURITY_CAPABILITIES,
        SID_AND_ATTRIBUTES, SUB_CONTAINERS_AND_OBJECTS_INHERIT,
    };
    use windows::Win32::Storage::FileSystem::FILE_ALL_ACCESS;
    use windows::Win32::System::Threading::{
        CreateProcessW, DeleteProcThreadAttributeList, InitializeProcThreadAttributeList,
        UpdateProcThreadAttribute, CREATE_NO_WINDOW, CREATE_SUSPENDED, CREATE_UNICODE_ENVIRONMENT,
        EXTENDED_STARTUPINFO_PRESENT, LPPROC_THREAD_ATTRIBUTE_LIST, PROCESS_INFORMATION,
        PROC_THREAD_ATTRIBUTE_SECURITY_CAPABILITIES, STARTF_USESTDHANDLES, STARTUPINFOEXW,
        STARTUPINFOW,
    };

    const APPCONTAINER_PROFILE_NAME: &str = "Mio.Agent.Sandbox.v1";
    const APPCONTAINER_DISPLAY_NAME: &str = "Mio Agent Sandbox";
    const APPCONTAINER_DESCRIPTION: &str =
        "Isolated capability-based workspace sandbox for Mio Agent shell execution";
    const SE_GROUP_ENABLED: u32 = 0x0000_0004;
    const CAP_INTERNET_CLIENT_SID: &str = "S-1-15-3-1";
    const CAP_PRIVATE_NETWORK_SID: &str = "S-1-15-3-3";

    fn to_wide_null(s: &str) -> Vec<u16> {
        s.encode_utf16().chain(std::iter::once(0)).collect()
    }

    fn clean_win_path(p: &Path) -> String {
        let s = p.to_string_lossy();
        s.strip_prefix(r"\\?\").unwrap_or(&s).to_string()
    }

    /// 持有由 `CreateAppContainerProfile` 或 `DeriveAppContainerSidFromAppContainerName` 分配的 SID（Drop 自动释放）。
    pub struct AppContainerSid {
        sid: PSID,
    }

    unsafe impl Send for AppContainerSid {}
    unsafe impl Sync for AppContainerSid {}

    impl Drop for AppContainerSid {
        fn drop(&mut self) {
            unsafe {
                if !self.sid.0.is_null() {
                    let _ = FreeSid(self.sid);
                }
            }
        }
    }

    fn fnv1a_64(bytes: &[u8], seed: u64) -> u64 {
        let mut h = seed;
        for &b in bytes {
            h ^= b as u64;
            h = h.wrapping_mul(0x0000_0100_0000_01b3);
        }
        h
    }

    /// 按工作区规范化路径生成唯一且稳定的 AppContainer Profile 名，彻底隔离不同工作区的 ACL 权限域。
    pub fn profile_name_for_root(dir: &Path) -> String {
        let norm = clean_win_path(dir).to_ascii_lowercase().replace('/', "\\");
        let h1 = fnv1a_64(norm.as_bytes(), 0xcbf2_9ce4_8422_2325);
        let h2 = fnv1a_64(norm.as_bytes(), 0x8422_2325_cbf2_9ce4);
        format!("Mio.Agent.Sbx.{h1:016x}{:08x}", (h2 & 0xffff_ffff) as u32)
    }

    fn ensure_appcontainer_sid_named(profile_name: &str) -> Result<AppContainerSid, String> {
        let name_w = to_wide_null(profile_name);
        let disp_w = to_wide_null(APPCONTAINER_DISPLAY_NAME);
        let desc_w = to_wide_null(APPCONTAINER_DESCRIPTION);
        unsafe {
            match CreateAppContainerProfile(
                PCWSTR(name_w.as_ptr()),
                PCWSTR(disp_w.as_ptr()),
                PCWSTR(desc_w.as_ptr()),
                None,
            ) {
                Ok(sid) => Ok(AppContainerSid { sid }),
                Err(e) => {
                    let already_exists =
                        e.code() == windows::core::HRESULT::from_win32(ERROR_ALREADY_EXISTS.0);
                    if already_exists {
                        DeriveAppContainerSidFromAppContainerName(PCWSTR(name_w.as_ptr()))
                            .map(|sid| AppContainerSid { sid })
                            .map_err(|de| format!("派生 AppContainer SID 失败：{de}"))
                    } else {
                        Err(format!("创建 AppContainer Profile 失败：{e}"))
                    }
                }
            }
        }
    }

    /// 获取或创建幂等的 Mio AppContainer 探测 Profile SID（非管理员即可执行）。
    pub fn ensure_appcontainer_sid() -> Result<AppContainerSid, String> {
        ensure_appcontainer_sid_named(APPCONTAINER_PROFILE_NAME)
    }

    /// 获取或创建与目标工作区根目录一对一绑定的独立 AppContainer SID，防止跨工作区越权读写。
    pub fn ensure_appcontainer_sid_for_root(dir: &Path) -> Result<AppContainerSid, String> {
        let name = profile_name_for_root(dir);
        ensure_appcontainer_sid_named(&name)
    }

    /// 删除指定工作区对应的临时 AppContainer Profile（供测试清理与孤儿回收使用）。
    pub fn delete_appcontainer_profile_for_root(dir: &Path) {
        let name_w = to_wide_null(&profile_name_for_root(dir));
        unsafe {
            let _ = DeleteAppContainerProfile(PCWSTR(name_w.as_ptr()));
        }
    }

    /// 撤销目录 DACL 上的指定 AppContainer SID 授权条目，防止删 Profile 后遗留孤儿 SID。
    pub fn revoke_directory_appcontainer_acl(
        dir: &Path,
        ac: &AppContainerSid,
    ) -> Result<(), String> {
        if !dir.exists() {
            return Ok(());
        }
        let clean = clean_win_path(dir);
        let path_w = to_wide_null(&clean);
        unsafe {
            let mut old_dacl: *mut ACL = std::ptr::null_mut();
            let mut sd = PSECURITY_DESCRIPTOR::default();
            let get_err = GetNamedSecurityInfoW(
                PCWSTR(path_w.as_ptr()),
                SE_FILE_OBJECT,
                DACL_SECURITY_INFORMATION,
                None,
                None,
                Some(&mut old_dacl),
                None,
                &mut sd,
            );
            if get_err.is_err() {
                return Err(format!("读取目录 DACL 失败（{clean}）：{get_err:?}"));
            }
            let ea = EXPLICIT_ACCESS_W {
                grfAccessPermissions: 0,
                grfAccessMode: REVOKE_ACCESS,
                grfInheritance: SUB_CONTAINERS_AND_OBJECTS_INHERIT,
                Trustee: TRUSTEE_W {
                    pMultipleTrustee: std::ptr::null_mut(),
                    MultipleTrusteeOperation: Default::default(),
                    TrusteeForm: TRUSTEE_IS_SID,
                    TrusteeType: TRUSTEE_IS_UNKNOWN,
                    ptstrName: PWSTR(ac.sid.0.cast::<u16>()),
                },
            };
            let mut new_dacl: *mut ACL = std::ptr::null_mut();
            let acl_err = SetEntriesInAclW(Some(&[ea]), Some(old_dacl), &mut new_dacl);
            if acl_err.is_err() {
                let _ = LocalFree(Some(HLOCAL(sd.0)));
                return Err(format!("撤销 AppContainer ACL 失败（{clean}）：{acl_err:?}"));
            }
            let set_err = SetNamedSecurityInfoW(
                PCWSTR(path_w.as_ptr()),
                SE_FILE_OBJECT,
                DACL_SECURITY_INFORMATION,
                None,
                None,
                Some(new_dacl),
                None,
            );
            let _ = LocalFree(Some(HLOCAL(new_dacl.cast::<c_void>())));
            let _ = LocalFree(Some(HLOCAL(sd.0)));
            if set_err.is_err() {
                return Err(format!("写回撤销后的 DACL 失败（{clean}）：{set_err:?}"));
            }
        }
        Ok(())
    }

    /// 完整清理工作区绑定的 AppContainer SID ACL 与 Windows Profile。
    pub fn cleanup_appcontainer_for_root(dir: &Path) {
        let name = profile_name_for_root(dir);
        let name_w = to_wide_null(&name);
        if let Ok(sid) =
            unsafe { DeriveAppContainerSidFromAppContainerName(PCWSTR(name_w.as_ptr())) }
        {
            if !sid.0.is_null() {
                let ac = AppContainerSid { sid };
                let _ = revoke_directory_appcontainer_acl(dir, &ac);
                let _ = revoke_directory_appcontainer_acl(&dir.join(".mio-sandbox-tmp"), &ac);
            }
        }
        delete_appcontainer_profile_for_root(dir);
    }

    /// 记录曾经授予过 AppContainer 权限的目录，供下次启动自动回收已删除临时/worktree 目录对应的孤儿 Profile。
    pub fn record_appcontainer_root(index_file: &Path, dir: &Path) {
        let mut list: Vec<String> = std::fs::read_to_string(index_file)
            .ok()
            .map(|s| {
                s.lines()
                    .map(str::trim)
                    .filter(|l| !l.is_empty())
                    .map(ToOwned::to_owned)
                    .collect()
            })
            .unwrap_or_default();
        let norm = clean_win_path(dir);
        if !list.iter().any(|p| p.eq_ignore_ascii_case(&norm)) {
            list.push(norm);
            if list.len() > 256 {
                let overflow = list.len() - 256;
                for old in list.drain(..overflow) {
                    let p = Path::new(&old);
                    if !p.exists() {
                        cleanup_appcontainer_for_root(p);
                    }
                }
            }
            if let Some(parent) = index_file.parent() {
                let _ = std::fs::create_dir_all(parent);
            }
            let _ = std::fs::write(index_file, list.join("\n"));
        }
    }

    /// 启动时自动回收已不存在目录的孤儿 AppContainer Profile（防止 Windows 长期运行后 Profile 泄漏）。
    pub fn prune_orphan_appcontainer_profiles(index_file: &Path) -> usize {
        let list: Vec<String> = std::fs::read_to_string(index_file)
            .ok()
            .map(|s| {
                s.lines()
                    .map(str::trim)
                    .filter(|l| !l.is_empty())
                    .map(ToOwned::to_owned)
                    .collect()
            })
            .unwrap_or_default();
        if list.is_empty() {
            return 0;
        }
        let mut kept = Vec::with_capacity(list.len());
        let mut pruned = 0usize;
        for entry in list {
            let p = Path::new(&entry);
            if p.exists() {
                kept.push(entry);
            } else {
                cleanup_appcontainer_for_root(p);
                pruned += 1;
            }
        }
        if pruned > 0 {
            let _ = std::fs::write(index_file, kept.join("\n"));
        }
        pruned
    }

    /// 探测当前 Windows 主机是否支持 AppContainer 沙箱。
    pub fn is_appcontainer_available() -> bool {
        ensure_appcontainer_sid().is_ok()
    }

    /// 仅为 `sandbox_root`（含子目录与文件继承）授予 AppContainer SID 读写权限，外部路径维持默认拒绝。
    pub fn grant_directory_to_appcontainer(
        dir: &Path,
        ac: &AppContainerSid,
    ) -> Result<(), String> {
        let clean = clean_win_path(dir);
        let path_w = to_wide_null(&clean);
        unsafe {
            let mut old_dacl: *mut ACL = std::ptr::null_mut();
            let mut sd = PSECURITY_DESCRIPTOR::default();
            let get_err = GetNamedSecurityInfoW(
                PCWSTR(path_w.as_ptr()),
                SE_FILE_OBJECT,
                DACL_SECURITY_INFORMATION,
                None,
                None,
                Some(&mut old_dacl),
                None,
                &mut sd,
            );
            if get_err.is_err() {
                return Err(format!("读取沙箱目录 DACL 失败（{clean}）：{get_err:?}"));
            }

            let ea = EXPLICIT_ACCESS_W {
                grfAccessPermissions: FILE_ALL_ACCESS.0,
                grfAccessMode: GRANT_ACCESS,
                grfInheritance: SUB_CONTAINERS_AND_OBJECTS_INHERIT,
                Trustee: TRUSTEE_W {
                    pMultipleTrustee: std::ptr::null_mut(),
                    MultipleTrusteeOperation: Default::default(),
                    TrusteeForm: TRUSTEE_IS_SID,
                    TrusteeType: TRUSTEE_IS_UNKNOWN,
                    ptstrName: PWSTR(ac.sid.0.cast::<u16>()),
                },
            };

            let mut new_dacl: *mut ACL = std::ptr::null_mut();
            let acl_err = SetEntriesInAclW(Some(&[ea]), Some(old_dacl), &mut new_dacl);
            if acl_err.is_err() {
                let _ = LocalFree(Some(HLOCAL(sd.0)));
                return Err(format!("合并 AppContainer ACL 失败（{clean}）：{acl_err:?}"));
            }

            let set_err = SetNamedSecurityInfoW(
                PCWSTR(path_w.as_ptr()),
                SE_FILE_OBJECT,
                DACL_SECURITY_INFORMATION,
                None,
                None,
                Some(new_dacl),
                None,
            );
            let _ = LocalFree(Some(HLOCAL(new_dacl.cast::<c_void>())));
            let _ = LocalFree(Some(HLOCAL(sd.0)));
            if set_err.is_err() {
                return Err(format!(
                    "为沙箱目录授予 AppContainer 权限失败（{clean}）：{set_err:?}"
                ));
            }
        }
        Ok(())
    }

    struct LocalSidGuard(PSID);
    impl Drop for LocalSidGuard {
        fn drop(&mut self) {
            unsafe {
                if !self.0 .0.is_null() {
                    let _ = LocalFree(Some(HLOCAL(self.0 .0)));
                }
            }
        }
    }

    fn parse_cap_sid(s: &str) -> Result<LocalSidGuard, String> {
        let w = to_wide_null(s);
        let mut sid = PSID::default();
        unsafe {
            ConvertStringSidToSidW(PCWSTR(w.as_ptr()), &mut sid)
                .map_err(|e| format!("解析能力 SID({s}) 失败：{e}"))?;
        }
        Ok(LocalSidGuard(sid))
    }

    /// 以 `CREATE_SUSPENDED` 在 AppContainer 中拉起受限子进程，调用方负责绑定 Job Object 后 `ResumeThread`。
    #[allow(clippy::too_many_arguments)]
    pub fn spawn_in_appcontainer(
        ac: &AppContainerSid,
        cmdline: &str,
        cwd: &Path,
        env_block: &[u16],
        allow_network: bool,
        stdin_r: HANDLE,
        stdout_w: HANDLE,
        stderr_w: HANDLE,
    ) -> Result<PROCESS_INFORMATION, String> {
        let mut cap_guards: Vec<LocalSidGuard> = Vec::new();
        let mut cap_attrs: Vec<SID_AND_ATTRIBUTES> = Vec::new();
        if allow_network {
            for s in [CAP_INTERNET_CLIENT_SID, CAP_PRIVATE_NETWORK_SID] {
                let g = parse_cap_sid(s)?;
                cap_attrs.push(SID_AND_ATTRIBUTES {
                    Sid: g.0,
                    Attributes: SE_GROUP_ENABLED,
                });
                cap_guards.push(g);
            }
        }

        let mut sec_caps = SECURITY_CAPABILITIES {
            AppContainerSid: ac.sid,
            Capabilities: if cap_attrs.is_empty() {
                std::ptr::null_mut()
            } else {
                cap_attrs.as_mut_ptr()
            },
            CapabilityCount: cap_attrs.len() as u32,
            Reserved: 0,
        };

        let mut cmdline_w = to_wide_null(cmdline);
        let cwd_clean = clean_win_path(cwd);
        let cwd_w = to_wide_null(&cwd_clean);

        unsafe {
            let mut attr_size: usize = 0;
            let _ = InitializeProcThreadAttributeList(None, 1, None, &mut attr_size);
            if attr_size == 0 {
                return Err("获取 ProcThreadAttributeList 大小失败".to_string());
            }
            let mut attr_buf: Vec<u8> = vec![0u8; attr_size];
            let attr_list = LPPROC_THREAD_ATTRIBUTE_LIST(attr_buf.as_mut_ptr().cast::<c_void>());
            InitializeProcThreadAttributeList(Some(attr_list), 1, None, &mut attr_size)
                .map_err(|e| format!("初始化 ProcThreadAttributeList 失败：{e}"))?;

            let upd = UpdateProcThreadAttribute(
                attr_list,
                0,
                PROC_THREAD_ATTRIBUTE_SECURITY_CAPABILITIES as usize,
                Some((&mut sec_caps as *mut SECURITY_CAPABILITIES).cast::<c_void>()),
                std::mem::size_of::<SECURITY_CAPABILITIES>(),
                None,
                None,
            );
            if let Err(e) = upd {
                DeleteProcThreadAttributeList(attr_list);
                return Err(format!("挂载 AppContainer 属性失败：{e}"));
            }

            let si_ex = STARTUPINFOEXW {
                StartupInfo: STARTUPINFOW {
                    cb: std::mem::size_of::<STARTUPINFOEXW>() as u32,
                    dwFlags: STARTF_USESTDHANDLES,
                    hStdInput: stdin_r,
                    hStdOutput: stdout_w,
                    hStdError: stderr_w,
                    ..Default::default()
                },
                lpAttributeList: attr_list,
            };

            let mut pi = PROCESS_INFORMATION::default();
            let res = CreateProcessW(
                PCWSTR::null(),
                Some(PWSTR(cmdline_w.as_mut_ptr())),
                None,
                None,
                true,
                EXTENDED_STARTUPINFO_PRESENT
                    | CREATE_NO_WINDOW
                    | CREATE_UNICODE_ENVIRONMENT
                    | CREATE_SUSPENDED,
                Some(env_block.as_ptr().cast::<c_void>()),
                PCWSTR(cwd_w.as_ptr()),
                &si_ex.StartupInfo,
                &mut pi,
            );
            DeleteProcThreadAttributeList(attr_list);
            drop(cap_guards);

            match res {
                Ok(()) => Ok(pi),
                Err(e) => {
                    if !pi.hProcess.is_invalid() && !pi.hProcess.0.is_null() {
                        let _ = CloseHandle(pi.hProcess);
                    }
                    if !pi.hThread.is_invalid() && !pi.hThread.0.is_null() {
                        let _ = CloseHandle(pi.hThread);
                    }
                    Err(format!("CreateProcessW(AppContainer) 启动失败：{e}"))
                }
            }
        }
    }
}
