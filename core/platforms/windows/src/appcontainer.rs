//! Windows AppContainer 能力隔离沙箱（Win10/11 免管理员权限，默认拒绝一切沙箱外读写与网络）：
//! - 使用 `CreateAppContainerProfile` / `DeriveAppContainerSidFromAppContainerName` 获取专属容器 SID；
//! - 仅对目标 `sandbox_root` 及宿主侧隔离临时目录授予该容器 SID 的 `FILE_ALL_ACCESS` ACL（句柄级无重解析点跟踪），
//!   对工作区之外的用户目录（如 `%USERPROFILE%\.ssh`、文档、桌面等）从内核层**同时拦截读与写**；
//! - `allow_network == false` 时不附带任何网络能力 SID（内核强制断网）；`allow_network == true` 时仅附带 `internetClient`；
//! - 经指针按 `usize` 对齐的 `STARTUPINFOEXW` + `PROC_THREAD_ATTRIBUTE_SECURITY_CAPABILITIES` + `PROC_THREAD_ATTRIBUTE_HANDLE_LIST`
//!   + `CREATE_SUSPENDED` 启动并严格绑定 `ChildJobGuard`。

#[cfg(target_os = "windows")]
pub mod imp {
    use std::ffi::c_void;
    use std::path::{Path, PathBuf};
    use std::sync::Mutex;
    use windows::core::{PCWSTR, PWSTR};
    use windows::Win32::Foundation::{
        CloseHandle, LocalFree, ERROR_ALREADY_EXISTS, HANDLE, HLOCAL,
    };
    use windows::Win32::Security::Authorization::{
        ConvertStringSidToSidW, GetSecurityInfo, SetEntriesInAclW, SetSecurityInfo,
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
    use windows::Win32::Storage::FileSystem::{
        CreateFileW, GetFileInformationByHandle, BY_HANDLE_FILE_INFORMATION, FILE_ALL_ACCESS,
        FILE_ATTRIBUTE_DIRECTORY, FILE_ATTRIBUTE_REPARSE_POINT, FILE_FLAG_BACKUP_SEMANTICS,
        FILE_FLAG_OPEN_REPARSE_POINT, FILE_READ_ATTRIBUTES, FILE_SHARE_DELETE, FILE_SHARE_READ,
        FILE_SHARE_WRITE, OPEN_EXISTING, READ_CONTROL, WRITE_DAC,
    };
    use windows::Win32::System::Threading::{
        CreateProcessW, DeleteProcThreadAttributeList, InitializeProcThreadAttributeList,
        UpdateProcThreadAttribute, CREATE_NO_WINDOW, CREATE_SUSPENDED, CREATE_UNICODE_ENVIRONMENT,
        EXTENDED_STARTUPINFO_PRESENT, LPPROC_THREAD_ATTRIBUTE_LIST, PROCESS_INFORMATION,
        PROC_THREAD_ATTRIBUTE_HANDLE_LIST, PROC_THREAD_ATTRIBUTE_SECURITY_CAPABILITIES,
        STARTF_USESTDHANDLES, STARTUPINFOEXW, STARTUPINFOW,
    };

    const APPCONTAINER_PROFILE_NAME: &str = "Mio.Agent.Sandbox.v1";
    const APPCONTAINER_DISPLAY_NAME: &str = "Mio Agent Sandbox";
    const APPCONTAINER_DESCRIPTION: &str =
        "Isolated capability-based workspace sandbox for Mio Agent shell execution";
    const SE_GROUP_ENABLED: u32 = 0x0000_0004;
    const CAP_INTERNET_CLIENT_SID: &str = "S-1-15-3-1";

    static PROFILE_INDEX_LOCK: Mutex<()> = Mutex::new(());
    static PROFILE_API_LOCK: Mutex<()> = Mutex::new(());

    /// Win32 内核句柄 RAII 守卫（Drop 自动 `CloseHandle`）。
    pub(crate) struct OwnedHandle(pub(crate) HANDLE);

    unsafe impl Send for OwnedHandle {}
    unsafe impl Sync for OwnedHandle {}

    impl Drop for OwnedHandle {
        fn drop(&mut self) {
            unsafe {
                if !self.0.is_invalid() && !self.0 .0.is_null() {
                    let _ = CloseHandle(self.0);
                }
            }
        }
    }

    /// 指针按 `usize` 对齐的 `LPPROC_THREAD_ATTRIBUTE_LIST` RAII 封装。
    pub(crate) struct ProcThreadAttrList {
        _buf: Vec<usize>,
        list: LPPROC_THREAD_ATTRIBUTE_LIST,
    }

    impl ProcThreadAttrList {
        pub(crate) fn new(attr_count: u32) -> Result<Self, String> {
            unsafe {
                let mut attr_size: usize = 0;
                let _ = InitializeProcThreadAttributeList(None, attr_count, None, &mut attr_size);
                if attr_size == 0 {
                    return Err("获取 ProcThreadAttributeList 大小失败".to_string());
                }
                let word_count = attr_size.div_ceil(std::mem::size_of::<usize>());
                let mut buf: Vec<usize> = vec![0usize; word_count];
                let list = LPPROC_THREAD_ATTRIBUTE_LIST(buf.as_mut_ptr().cast::<c_void>());
                InitializeProcThreadAttributeList(Some(list), attr_count, None, &mut attr_size)
                    .map_err(|e| format!("初始化 ProcThreadAttributeList 失败：{e}"))?;
                Ok(Self { _buf: buf, list })
            }
        }

        pub(crate) fn update(
            &mut self,
            attribute: usize,
            value: *mut c_void,
            size: usize,
        ) -> Result<(), String> {
            unsafe {
                UpdateProcThreadAttribute(self.list, 0, attribute, Some(value), size, None, None)
                    .map_err(|e| format!("更新 ProcThreadAttribute(0x{attribute:x}) 失败：{e}"))
            }
        }

        pub(crate) fn as_raw(&self) -> LPPROC_THREAD_ATTRIBUTE_LIST {
            self.list
        }
    }

    impl Drop for ProcThreadAttrList {
        fn drop(&mut self) {
            unsafe {
                DeleteProcThreadAttributeList(self.list);
            }
        }
    }

    /// 以句柄方式打开目录并强制拒绝任何重解析点（符号链接 / NTFS Junction / 挂载点），彻底消除 ACL/SACL 路径跟随竞态。
    pub(crate) fn open_dir_no_reparse(dir: &Path, desired_access: u32) -> Result<OwnedHandle, String> {
        let clean = clean_win_path(dir);
        let path_w = to_wide_null(&clean);
        unsafe {
            let handle = CreateFileW(
                PCWSTR(path_w.as_ptr()),
                desired_access | FILE_READ_ATTRIBUTES.0,
                FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE,
                None,
                OPEN_EXISTING,
                FILE_FLAG_BACKUP_SEMANTICS | FILE_FLAG_OPEN_REPARSE_POINT,
                None,
            )
            .map_err(|e| format!("打开目录句柄失败（{clean}）：{e}"))?;
            let guard = OwnedHandle(handle);
            let mut info = BY_HANDLE_FILE_INFORMATION::default();
            GetFileInformationByHandle(guard.0, &mut info)
                .map_err(|e| format!("查询目录属性失败（{clean}）：{e}"))?;
            if (info.dwFileAttributes & FILE_ATTRIBUTE_REPARSE_POINT.0) != 0 {
                return Err(format!(
                    "拒绝向重解析点/符号链接/目录联接授予或修改沙箱权限：{clean}"
                ));
            }
            if (info.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY.0) == 0 {
                return Err(format!("目标路径不是目录：{clean}"));
            }
            Ok(guard)
        }
    }

    /// 返回位于 `sandbox_root` 外部的宿主专属沙箱临时目录（`%LOCALAPPDATA%\MioSandboxTmp\<profile>`）。
    pub fn sandbox_temp_dir_for_root(dir: &Path) -> PathBuf {
        let base = std::env::var_os("LOCALAPPDATA")
            .filter(|v| !v.is_empty())
            .map(PathBuf::from)
            .unwrap_or_else(std::env::temp_dir);
        base.join("MioSandboxTmp").join(profile_name_for_root(dir))
    }

    fn path_is_inside_or_equal(candidate: &Path, root: &Path) -> bool {
        let c = clean_win_path(candidate)
            .to_ascii_lowercase()
            .replace('/', "\\");
        let r = clean_win_path(root)
            .to_ascii_lowercase()
            .replace('/', "\\");
        let c_trim = c.trim_end_matches('\\');
        let r_trim = r.trim_end_matches('\\');
        c_trim == r_trim
            || (c_trim.len() > r_trim.len()
                && c_trim.starts_with(r_trim)
                && c_trim.as_bytes().get(r_trim.len()) == Some(&b'\\'))
    }

    /// 创建并校验位于 `sandbox_root` 之外、且非重解析点的宿主专属沙箱临时目录。
    pub fn ensure_host_sandbox_temp_dir(sandbox_root: &Path) -> Result<PathBuf, String> {
        let tmp_dir = sandbox_temp_dir_for_root(sandbox_root);
        let parent = tmp_dir
            .parent()
            .ok_or_else(|| "无法解析沙箱临时目录父路径".to_string())?;
        if let Err(e) = std::fs::create_dir_all(parent) {
            if e.kind() != std::io::ErrorKind::AlreadyExists {
                return Err(format!(
                    "创建宿主沙箱临时父目录失败（{}）：{e}",
                    parent.display()
                ));
            }
        }
        let _ = open_dir_no_reparse(parent, FILE_READ_ATTRIBUTES.0)?;
        if let Err(e) = std::fs::create_dir(&tmp_dir) {
            if e.kind() != std::io::ErrorKind::AlreadyExists {
                return Err(format!(
                    "创建宿主沙箱临时目录失败（{}）：{e}",
                    tmp_dir.display()
                ));
            }
        }
        let _ = open_dir_no_reparse(&tmp_dir, FILE_READ_ATTRIBUTES.0)?;
        let tmp_canon = std::fs::canonicalize(&tmp_dir)
            .map_err(|e| format!("规范化沙箱临时目录失败（{}）：{e}", tmp_dir.display()))?;
        if path_is_inside_or_equal(&tmp_canon, sandbox_root) {
            return Err(format!(
                "宿主沙箱临时目录（{}）不得位于不可信工作区内部（{}）",
                tmp_canon.display(),
                sandbox_root.display()
            ));
        }
        Ok(tmp_canon)
    }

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
        let _api_guard = PROFILE_API_LOCK
            .lock()
            .unwrap_or_else(|e| e.into_inner());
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
        let _api_guard = PROFILE_API_LOCK
            .lock()
            .unwrap_or_else(|e| e.into_inner());
        let name_w = to_wide_null(&profile_name_for_root(dir));
        unsafe {
            let _ = DeleteAppContainerProfile(PCWSTR(name_w.as_ptr()));
        }
    }

    /// 撤销目录 DACL 上的指定 AppContainer SID 授权条目（句柄级无重解析点跟随），防止删 Profile 后遗留孤儿 SID。
    pub fn revoke_directory_appcontainer_acl(
        dir: &Path,
        ac: &AppContainerSid,
    ) -> Result<(), String> {
        if !dir.exists() {
            return Ok(());
        }
        let clean = clean_win_path(dir);
        let handle = open_dir_no_reparse(dir, READ_CONTROL.0 | WRITE_DAC.0)?;
        unsafe {
            let mut old_dacl: *mut ACL = std::ptr::null_mut();
            let mut sd = PSECURITY_DESCRIPTOR::default();
            let get_err = GetSecurityInfo(
                handle.0,
                SE_FILE_OBJECT,
                DACL_SECURITY_INFORMATION,
                None,
                None,
                Some(&mut old_dacl),
                None,
                Some(&mut sd),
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
            let set_err = SetSecurityInfo(
                handle.0,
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

    /// 完整清理工作区绑定的 AppContainer SID ACL、宿主侧沙箱临时目录与 Windows Profile。
    pub fn cleanup_appcontainer_for_root(dir: &Path) {
        let name = profile_name_for_root(dir);
        let name_w = to_wide_null(&name);
        let host_tmp = sandbox_temp_dir_for_root(dir);
        if let Ok(sid) =
            unsafe { DeriveAppContainerSidFromAppContainerName(PCWSTR(name_w.as_ptr())) }
        {
            if !sid.0.is_null() {
                let ac = AppContainerSid { sid };
                let _ = revoke_directory_appcontainer_acl(dir, &ac);
                let _ = revoke_directory_appcontainer_acl(&host_tmp, &ac);
            }
        }
        if host_tmp.exists() && open_dir_no_reparse(&host_tmp, FILE_READ_ATTRIBUTES.0).is_ok() {
            let _ = std::fs::remove_dir_all(&host_tmp);
        }
        delete_appcontainer_profile_for_root(dir);
    }

    /// 记录曾经授予过 AppContainer 权限的目录，供下次启动自动回收已删除临时/worktree 目录对应的孤儿 Profile。
    pub fn record_appcontainer_root(index_file: &Path, dir: &Path) {
        let _guard = PROFILE_INDEX_LOCK
            .lock()
            .unwrap_or_else(|e| e.into_inner());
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
        let _guard = PROFILE_INDEX_LOCK
            .lock()
            .unwrap_or_else(|e| e.into_inner());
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

    /// 仅为非重解析点目录（含子目录与文件继承）经句柄级 `SetSecurityInfo` 授予 AppContainer SID 读写权限，外部路径维持默认拒绝。
    pub fn grant_directory_to_appcontainer(
        dir: &Path,
        ac: &AppContainerSid,
    ) -> Result<(), String> {
        let clean = clean_win_path(dir);
        let handle = open_dir_no_reparse(dir, READ_CONTROL.0 | WRITE_DAC.0)?;
        unsafe {
            let mut old_dacl: *mut ACL = std::ptr::null_mut();
            let mut sd = PSECURITY_DESCRIPTOR::default();
            let get_err = GetSecurityInfo(
                handle.0,
                SE_FILE_OBJECT,
                DACL_SECURITY_INFORMATION,
                None,
                None,
                Some(&mut old_dacl),
                None,
                Some(&mut sd),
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

            let set_err = SetSecurityInfo(
                handle.0,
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
            // 仅授予公网出站能力 internetClient，禁止附带 privateNetworkClientServer (S-1-15-3-3) 以防横向访问内网/本机服务
            let g = parse_cap_sid(CAP_INTERNET_CLIENT_SID)?;
            cap_attrs.push(SID_AND_ATTRIBUTES {
                Sid: g.0,
                Attributes: SE_GROUP_ENABLED,
            });
            cap_guards.push(g);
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

        let mut inherit_handles: [HANDLE; 3] = [stdin_r, stdout_w, stderr_w];
        let mut cmdline_w = to_wide_null(cmdline);
        let cwd_clean = clean_win_path(cwd);
        let cwd_w = to_wide_null(&cwd_clean);

        let mut attr_list = ProcThreadAttrList::new(2)?;
        attr_list.update(
            PROC_THREAD_ATTRIBUTE_SECURITY_CAPABILITIES as usize,
            (&mut sec_caps as *mut SECURITY_CAPABILITIES).cast::<c_void>(),
            std::mem::size_of::<SECURITY_CAPABILITIES>(),
        )?;
        attr_list.update(
            PROC_THREAD_ATTRIBUTE_HANDLE_LIST as usize,
            inherit_handles.as_mut_ptr().cast::<c_void>(),
            std::mem::size_of_val(&inherit_handles),
        )?;

        unsafe {
            let si_ex = STARTUPINFOEXW {
                StartupInfo: STARTUPINFOW {
                    cb: std::mem::size_of::<STARTUPINFOEXW>() as u32,
                    dwFlags: STARTF_USESTDHANDLES,
                    hStdInput: stdin_r,
                    hStdOutput: stdout_w,
                    hStdError: stderr_w,
                    ..Default::default()
                },
                lpAttributeList: attr_list.as_raw(),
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
            drop(attr_list);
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
