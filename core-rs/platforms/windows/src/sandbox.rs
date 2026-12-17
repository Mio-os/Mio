//! Windows OS 级受限执行沙箱（免管理员权限，纯 Win32 原生实现）：
//! 1. 通过 `SetNamedSecurityInfoW` 给 `sandbox_root`（含继承子项）标记低完整性级别 `S:(ML;OICI;NW;;;LW)`；
//! 2. 通过 `CreateRestrictedToken(DISABLE_MAX_PRIVILEGE)` + `SetTokenInformation(TokenIntegrityLevel, S-1-16-4096)`
//!    构造低完整性受限主令牌，剥离所有特权；
//! 3. 通过 `CreateProcessAsUserW(..., CREATE_SUSPENDED)` 挂载 `ChildJobGuard` 作业对象后放行，
//!    Windows 内核强制执行 `NO_WRITE_UP`：子进程仅可写入 `sandbox_root`，对桌面/文档/其他盘符与注册表的写入
//!    全部由内核直接拦截返回 `Access Denied`，同时剥离高敏凭据环境变量并在取消时整树强杀。

#[cfg(target_os = "windows")]
mod imp {
    use crate::appcontainer::imp as ac_imp;
    use crate::job::ChildJobGuard;
    use async_trait::async_trait;
    use mio_tools::{
        verify_contained_cwd, SandboxChildHandle, SandboxError, SandboxExecSpec, SandboxExecutor,
        SandboxSpawned, SENSITIVE_ENV_VARS,
    };
    use std::collections::BTreeMap;
    use std::ffi::c_void;
    use std::os::windows::io::FromRawHandle;
    use std::path::Path;
    use std::sync::{Arc, Mutex, OnceLock};
    use tokio::io::{AsyncRead, AsyncWrite};
    use windows::core::{BOOL, PCWSTR, PWSTR};
    use windows::Win32::Foundation::{
        CloseHandle, LocalFree, SetHandleInformation, HANDLE, HANDLE_FLAGS, HANDLE_FLAG_INHERIT,
        HLOCAL,
    };
    use windows::Win32::Security::Authorization::{
        ConvertStringSecurityDescriptorToSecurityDescriptorW, ConvertStringSidToSidW,
        SetNamedSecurityInfoW, SDDL_REVISION_1, SE_FILE_OBJECT,
    };
    use windows::Win32::Security::{
        CreateRestrictedToken, GetSecurityDescriptorSacl, SetTokenInformation,
        TokenIntegrityLevel, DISABLE_MAX_PRIVILEGE, LABEL_SECURITY_INFORMATION,
        PSECURITY_DESCRIPTOR, PSID, SECURITY_ATTRIBUTES, SID_AND_ATTRIBUTES, TOKEN_ADJUST_DEFAULT,
        TOKEN_ASSIGN_PRIMARY, TOKEN_DUPLICATE, TOKEN_MANDATORY_LABEL, TOKEN_QUERY,
    };
    use windows::Win32::System::Pipes::CreatePipe;
    use windows::Win32::System::Threading::{
        CreateProcessAsUserW, GetCurrentProcess, GetExitCodeProcess, OpenProcessToken,
        ResumeThread, TerminateProcess, WaitForSingleObject, CREATE_NO_WINDOW, CREATE_SUSPENDED,
        CREATE_UNICODE_ENVIRONMENT, INFINITE, PROCESS_INFORMATION, STARTF_USESTDHANDLES,
        STARTUPINFOW,
    };

    const SE_GROUP_INTEGRITY: u32 = 0x0000_0020;
    const LOW_INTEGRITY_SID_STR: &str = "S-1-16-4096";
    const LOW_INTEGRITY_DIR_SDDL: &str = "S:(ML;OICI;NW;;;LW)";

    fn to_wide_null(s: &str) -> Vec<u16> {
        s.encode_utf16().chain(std::iter::once(0)).collect()
    }

    fn detect_windows_shell() -> &'static str {
        static SHELL: OnceLock<&'static str> = OnceLock::new();
        SHELL.get_or_init(|| {
            if let Ok(path_var) = std::env::var("PATH") {
                for dir in std::env::split_paths(&path_var) {
                    if dir.join("pwsh.exe").is_file() {
                        return "pwsh.exe";
                    }
                }
            }
            "powershell.exe"
        })
    }

    /// 把 `sandbox_root` 及其后代标记为 Low Integrity，以便低完整性受限进程可写该目录（而外部目录维持 Medium/High 禁写）。
    fn label_directory_low_integrity(dir: &Path) -> Result<(), String> {
        let sddl_w = to_wide_null(LOW_INTEGRITY_DIR_SDDL);
        let path_str = dir.to_string_lossy();
        // 去掉 std::fs::canonicalize 产生的 `\\?\` 扩展前缀，避免部分 Win32 ACL 路径解析不认前缀。
        let clean_path = path_str.strip_prefix(r"\\?\").unwrap_or(&path_str);
        let path_w = to_wide_null(clean_path);

        unsafe {
            let mut sd = PSECURITY_DESCRIPTOR::default();
            ConvertStringSecurityDescriptorToSecurityDescriptorW(
                PCWSTR(sddl_w.as_ptr()),
                SDDL_REVISION_1,
                &mut sd,
                None,
            )
            .map_err(|e| format!("构造低完整性 SDDL 失败：{e}"))?;

            let mut sacl_present = BOOL(0);
            let mut sacl = std::ptr::null_mut();
            let mut sacl_defaulted = BOOL(0);
            let sacl_res = GetSecurityDescriptorSacl(
                sd,
                &mut sacl_present,
                &mut sacl,
                &mut sacl_defaulted,
            );
            if let Err(e) = sacl_res {
                let _ = LocalFree(Some(HLOCAL(sd.0)));
                return Err(format!("读取低完整性 SACL 失败：{e}"));
            }

            let err = SetNamedSecurityInfoW(
                PCWSTR(path_w.as_ptr()),
                SE_FILE_OBJECT,
                LABEL_SECURITY_INFORMATION,
                None,
                None,
                None,
                Some(sacl),
            );
            let _ = LocalFree(Some(HLOCAL(sd.0)));
            if err.is_err() {
                return Err(format!(
                    "为沙箱目录设置低完整性标签失败（{}）：{err:?}",
                    clean_path
                ));
            }
        }
        Ok(())
    }

    /// 构造剥离全部特权的低完整性受限主令牌（免管理员权限）。
    fn create_low_integrity_token() -> Result<HANDLE, String> {
        unsafe {
            let mut current_token = HANDLE::default();
            OpenProcessToken(
                GetCurrentProcess(),
                TOKEN_DUPLICATE | TOKEN_QUERY | TOKEN_ADJUST_DEFAULT | TOKEN_ASSIGN_PRIMARY,
                &mut current_token,
            )
            .map_err(|e| format!("打开当前进程令牌失败：{e}"))?;

            let mut restricted = HANDLE::default();
            let res = CreateRestrictedToken(
                current_token,
                DISABLE_MAX_PRIVILEGE,
                None,
                None,
                None,
                &mut restricted,
            );
            let _ = CloseHandle(current_token);
            if let Err(e) = res {
                return Err(format!("创建受限令牌失败：{e}"));
            }

            let sid_w = to_wide_null(LOW_INTEGRITY_SID_STR);
            let mut low_sid = PSID::default();
            if let Err(e) = ConvertStringSidToSidW(PCWSTR(sid_w.as_ptr()), &mut low_sid) {
                let _ = CloseHandle(restricted);
                return Err(format!("解析低完整性 SID 失败：{e}"));
            }

            let tml = TOKEN_MANDATORY_LABEL {
                Label: SID_AND_ATTRIBUTES {
                    Sid: low_sid,
                    Attributes: SE_GROUP_INTEGRITY,
                },
            };
            let set_res = SetTokenInformation(
                restricted,
                TokenIntegrityLevel,
                (&tml as *const TOKEN_MANDATORY_LABEL).cast::<c_void>(),
                std::mem::size_of::<TOKEN_MANDATORY_LABEL>() as u32,
            );
            let _ = LocalFree(Some(HLOCAL(low_sid.0)));
            if let Err(e) = set_res {
                let _ = CloseHandle(restricted);
                return Err(format!("降级令牌完整性级别失败：{e}"));
            }
            Ok(restricted)
        }
    }

    /// 构造清洗敏感凭据后的 UTF-16 排序环境块。
    fn build_scrubbed_env_block(
        sandbox_root: &Path,
        extra_env: &BTreeMap<String, String>,
        sandbox_tag: &str,
        ac_sid: Option<&ac_imp::AppContainerSid>,
    ) -> Vec<u16> {
        let mut entries: BTreeMap<String, (String, String)> = BTreeMap::new();
        for (k, v) in std::env::vars() {
            if SENSITIVE_ENV_VARS
                .iter()
                .any(|s| s.eq_ignore_ascii_case(&k))
            {
                continue;
            }
            entries.insert(k.to_ascii_uppercase(), (k, v));
        }

        let tmp_dir = sandbox_root.join(".mio-sandbox-tmp");
        let _ = std::fs::create_dir_all(&tmp_dir);
        let _ = label_directory_low_integrity(&tmp_dir);
        if let Some(sid) = ac_sid {
            let _ = ac_imp::grant_directory_to_appcontainer(&tmp_dir, sid);
        }
        let clean_root = sandbox_root
            .to_string_lossy()
            .strip_prefix(r"\\?\")
            .unwrap_or(&sandbox_root.to_string_lossy())
            .to_string();
        let clean_tmp = tmp_dir
            .to_string_lossy()
            .strip_prefix(r"\\?\")
            .unwrap_or(&tmp_dir.to_string_lossy())
            .to_string();

        for (k, v) in [
            ("TEMP".to_string(), clean_tmp.clone()),
            ("TMP".to_string(), clean_tmp),
            ("MIO_SANDBOX_ROOT".to_string(), clean_root),
            ("MIO_SANDBOX".to_string(), sandbox_tag.to_string()),
        ] {
            entries.insert(k.to_ascii_uppercase(), (k, v));
        }

        for (k, v) in extra_env {
            if SENSITIVE_ENV_VARS
                .iter()
                .any(|s| s.eq_ignore_ascii_case(k))
            {
                continue;
            }
            entries.insert(k.to_ascii_uppercase(), (k.clone(), v.clone()));
        }

        let mut block: Vec<u16> = Vec::new();
        for (_, (k, v)) in entries {
            block.extend(k.encode_utf16());
            block.push(b'=' as u16);
            block.extend(v.encode_utf16());
            block.push(0);
        }
        block.push(0);
        block
    }

    fn create_inheritable_pipe(child_reads: bool) -> Result<(HANDLE, HANDLE), String> {
        unsafe {
            let sa = SECURITY_ATTRIBUTES {
                nLength: std::mem::size_of::<SECURITY_ATTRIBUTES>() as u32,
                lpSecurityDescriptor: std::ptr::null_mut(),
                bInheritHandle: BOOL(1),
            };
            let mut r = HANDLE::default();
            let mut w = HANDLE::default();
            CreatePipe(&mut r, &mut w, Some(&sa), 0)
                .map_err(|e| format!("创建匿名管道失败：{e}"))?;
            // 仅子进程端可继承，父进程端立即清除继承位，避免 EOF 悬挂
            let parent_end = if child_reads { w } else { r };
            if let Err(e) = SetHandleInformation(parent_end, HANDLE_FLAG_INHERIT.0, HANDLE_FLAGS(0))
            {
                let _ = CloseHandle(r);
                let _ = CloseHandle(w);
                return Err(format!("清除管道父端继承位失败：{e}"));
            }
            Ok((r, w))
        }
    }

    struct RawHandleGuard(HANDLE);
    unsafe impl Send for RawHandleGuard {}
    unsafe impl Sync for RawHandleGuard {}
    impl Drop for RawHandleGuard {
        fn drop(&mut self) {
            unsafe {
                if !self.0.is_invalid() && !self.0 .0.is_null() {
                    let _ = CloseHandle(self.0);
                }
            }
        }
    }

    struct WindowsSandboxedChild {
        process: Arc<RawHandleGuard>,
        job: Mutex<Option<ChildJobGuard>>,
    }

    #[async_trait]
    impl SandboxChildHandle for WindowsSandboxedChild {
        async fn wait(&self) -> Result<i32, String> {
            let proc_guard = Arc::clone(&self.process);
            tokio::task::spawn_blocking(move || unsafe {
                WaitForSingleObject(proc_guard.0, INFINITE);
                let mut code: u32 = 1;
                if GetExitCodeProcess(proc_guard.0, &mut code).is_ok() {
                    Ok(code as i32)
                } else {
                    Ok(-1)
                }
            })
            .await
            .map_err(|e| format!("等待受限子进程退出中断：{e}"))?
        }

        async fn kill(&self) -> Result<(), String> {
            // 先释放 Job Object（KILL_ON_JOB_CLOSE），令 Windows 内核同步整树强杀主进程及所有后代进程。
            if let Ok(mut g) = self.job.lock() {
                g.take();
            }
            unsafe {
                let _ = TerminateProcess(self.process.0, 1);
            }
            let proc_guard = Arc::clone(&self.process);
            let _ = tokio::task::spawn_blocking(move || unsafe {
                WaitForSingleObject(proc_guard.0, 2_000);
            })
            .await;
            Ok(())
        }
    }

    /// Windows 原生 OS 沙箱执行器：
    /// 优先采用真 **AppContainer** 能力隔离（免管理员、默认拒绝沙箱外读写与网络）；
    /// 仅当旧版/精简系统不支持 AppContainer Profile 时自动回落至 Low-IL 受限令牌。
    #[derive(Debug, Default, Clone)]
    pub struct WindowsSandboxExecutor {
        prefer_appcontainer: bool,
        profile_index: Option<std::path::PathBuf>,
    }

    impl WindowsSandboxExecutor {
        pub fn new() -> Self {
            Self {
                prefer_appcontainer: ac_imp::is_appcontainer_available(),
                profile_index: None,
            }
        }

        pub fn with_data_dir(data_dir: std::path::PathBuf) -> Self {
            let index = data_dir.join("appcontainer-roots.txt");
            let prefer = ac_imp::is_appcontainer_available();
            if prefer {
                let _ = ac_imp::prune_orphan_appcontainer_profiles(&index);
            }
            Self {
                prefer_appcontainer: prefer,
                profile_index: Some(index),
            }
        }

        /// 测试/降级辅助：显式构造仅 Low-IL 模式的执行器（用于验证 `allow_network=false` Fail-Closed）。
        #[cfg(test)]
        pub fn new_low_il_only_for_test() -> Self {
            Self {
                prefer_appcontainer: false,
                profile_index: None,
            }
        }
    }

    #[async_trait]
    impl SandboxExecutor for WindowsSandboxExecutor {
        fn backend_name(&self) -> &str {
            if self.prefer_appcontainer {
                "windows-appcontainer"
            } else {
                "windows-low-il"
            }
        }

        fn is_ready(&self) -> bool {
            true
        }

        fn shell_summary(&self) -> Option<String> {
            let mode = if self.prefer_appcontainer {
                "AppContainer 内核级读写+网络能力隔离"
            } else {
                "Low-IL 内核级沙箱隔离"
            };
            if detect_windows_shell().eq_ignore_ascii_case("pwsh.exe") {
                Some(format!("在工作区执行终端命令（当前环境：Windows PowerShell 7 / pwsh，支持 {mode}；读写/搜索文件优先用 workenv_read_file/grep/glob/edit_file/apply_patch；支持前台限时等待与超时自动转后台并返回 process_id）。"))
            } else {
                Some(format!("在工作区执行终端命令（当前环境：Windows PowerShell 5.1，不支持 &&/|| 串联，多条命令请用 ; 分隔并结合 $?/$LASTEXITCODE；支持 {mode}；读写/搜索文件优先用 workenv_read_file/grep/glob/edit_file/apply_patch；支持前台限时等待与超时自动转后台并返回 process_id）。"))
            }
        }

        async fn spawn_sandboxed(
            &self,
            spec: &SandboxExecSpec,
        ) -> Result<SandboxSpawned, SandboxError> {
            let (root_canon, cwd_canon) = verify_contained_cwd(&spec.sandbox_root, &spec.cwd)?;

            let cwd_str = cwd_canon.to_string_lossy();
            let clean_cwd = cwd_str.strip_prefix(r"\\?\").unwrap_or(&cwd_str);
            let cwd_escaped = clean_cwd.replace('\'', "''");
            let shell = detect_windows_shell();
            let wrapped = format!(
                "$ProgressPreference='SilentlyContinue'; [Console]::InputEncoding=[System.Text.Encoding]::UTF8; [Console]::OutputEncoding=[System.Text.Encoding]::UTF8; $OutputEncoding=[System.Text.Encoding]::UTF8; try {{ Set-Location -LiteralPath '{cwd_escaped}' -ErrorAction Stop }} catch {{ try {{ New-PSDrive -Name MioSbx -PSProvider FileSystem -Root '{cwd_escaped}' -ErrorAction Stop | Out-Null; Set-Location 'MioSbx:\\' -ErrorAction SilentlyContinue }} catch {{}} }}; {}",
                spec.command
            );
            // 用 UTF-16LE Base64 `-EncodedCommand` 传给 PowerShell，彻底杜绝命令行引号转义注入！
            use base64::Engine;
            let utf16_bytes: Vec<u8> = wrapped
                .encode_utf16()
                .flat_map(|u| u.to_le_bytes())
                .collect();
            let encoded = base64::engine::general_purpose::STANDARD.encode(utf16_bytes);
            let cmdline = format!("{shell} -NoProfile -NonInteractive -EncodedCommand {encoded}");

            let (stdin_r, stdin_w) =
                create_inheritable_pipe(true).map_err(SandboxError::LaunchFailed)?;
            let (stdout_r, stdout_w) = match create_inheritable_pipe(false) {
                Ok(p) => p,
                Err(e) => {
                    unsafe {
                        let _ = CloseHandle(stdin_r);
                        let _ = CloseHandle(stdin_w);
                    }
                    return Err(SandboxError::LaunchFailed(e));
                }
            };
            let (stderr_r, stderr_w) = match create_inheritable_pipe(false) {
                Ok(p) => p,
                Err(e) => {
                    unsafe {
                        let _ = CloseHandle(stdin_r);
                        let _ = CloseHandle(stdin_w);
                        let _ = CloseHandle(stdout_r);
                        let _ = CloseHandle(stdout_w);
                    }
                    return Err(SandboxError::LaunchFailed(e));
                }
            };

            let spawn_low_il = || -> Result<PROCESS_INFORMATION, String> {
                label_directory_low_integrity(&root_canon).and_then(|()| {
                    let token = create_low_integrity_token()?;
                    let env_block = build_scrubbed_env_block(
                        &root_canon,
                        &spec.extra_env,
                        "windows_low_il",
                        None,
                    );
                    let mut cmdline_w = to_wide_null(&cmdline);
                    let cwd_str = cwd_canon.to_string_lossy();
                    let clean_cwd = cwd_str.strip_prefix(r"\\?\").unwrap_or(&cwd_str);
                    let cwd_w = to_wide_null(clean_cwd);
                    let si = STARTUPINFOW {
                        cb: std::mem::size_of::<STARTUPINFOW>() as u32,
                        dwFlags: STARTF_USESTDHANDLES,
                        hStdInput: stdin_r,
                        hStdOutput: stdout_w,
                        hStdError: stderr_w,
                        ..Default::default()
                    };
                    let mut pi = PROCESS_INFORMATION::default();
                    let r = unsafe {
                        CreateProcessAsUserW(
                            Some(token),
                            PCWSTR::null(),
                            Some(PWSTR(cmdline_w.as_mut_ptr())),
                            None,
                            None,
                            true,
                            CREATE_NO_WINDOW | CREATE_UNICODE_ENVIRONMENT | CREATE_SUSPENDED,
                            Some(env_block.as_ptr().cast::<c_void>()),
                            PCWSTR(cwd_w.as_ptr()),
                            &si,
                            &mut pi,
                        )
                    };
                    unsafe {
                        let _ = CloseHandle(token);
                    }
                    r.map(|()| pi)
                        .map_err(|e| format!("CreateProcessAsUserW 启动受限进程失败：{e}"))
                })
            };

            let spawn_res: Result<PROCESS_INFORMATION, String> = if self.prefer_appcontainer {
                match ac_imp::ensure_appcontainer_sid_for_root(&root_canon) {
                    Ok(ac_sid) => {
                        let grant_res =
                            ac_imp::grant_directory_to_appcontainer(&root_canon, &ac_sid);
                        let _ = label_directory_low_integrity(&root_canon);
                        match grant_res {
                            Ok(()) => {
                                if let Some(ref idx) = self.profile_index {
                                    ac_imp::record_appcontainer_root(idx, &root_canon);
                                }
                                let env_block = build_scrubbed_env_block(
                                    &root_canon,
                                    &spec.extra_env,
                                    "windows_appcontainer",
                                    Some(&ac_sid),
                                );
                                ac_imp::spawn_in_appcontainer(
                                    &ac_sid,
                                    &cmdline,
                                    &cwd_canon,
                                    &env_block,
                                    spec.allow_network,
                                    stdin_r,
                                    stdout_w,
                                    stderr_w,
                                )
                            }
                            Err(e) if spec.allow_network => spawn_low_il().map_err(|low_e| {
                                format!("AppContainer 授权失败（{e}），且 Low-IL 回退失败（{low_e}）")
                            }),
                            Err(e) => Err(e),
                        }
                    }
                    Err(e) if spec.allow_network => spawn_low_il().map_err(|low_e| {
                        format!("AppContainer 初始化失败（{e}），且 Low-IL 回退失败（{low_e}）")
                    }),
                    Err(e) => Err(e),
                }
            } else if spec.allow_network {
                spawn_low_il()
            } else {
                Err(
                    "Windows AppContainer 不可用，Low-IL 无法提供内核级断网隔离（Fail-Closed 已拒绝 sandboxNetwork=deny）。"
                        .to_string(),
                )
            };

            // 无论成败立即关闭子进程侧管道句柄
            unsafe {
                let _ = CloseHandle(stdin_r);
                let _ = CloseHandle(stdout_w);
                let _ = CloseHandle(stderr_w);
            }

            let pi = match spawn_res {
                Ok(pi) => pi,
                Err(e) => {
                    unsafe {
                        let _ = CloseHandle(stdin_w);
                        let _ = CloseHandle(stdout_r);
                        let _ = CloseHandle(stderr_r);
                    }
                    return Err(SandboxError::LaunchFailed(e));
                }
            };

            let job = ChildJobGuard::attach_pid_strict(pi.dwProcessId);
            unsafe {
                let _ = ResumeThread(pi.hThread);
                let _ = CloseHandle(pi.hThread);
            }

            let stdin_file = unsafe { std::fs::File::from_raw_handle(stdin_w.0) };
            let stdout_file = unsafe { std::fs::File::from_raw_handle(stdout_r.0) };
            let stderr_file = unsafe { std::fs::File::from_raw_handle(stderr_r.0) };

            Ok(SandboxSpawned {
                stdin: Some(Box::new(tokio::fs::File::from_std(stdin_file))
                    as Box<dyn AsyncWrite + Unpin + Send>),
                stdout: Some(Box::new(tokio::fs::File::from_std(stdout_file))
                    as Box<dyn AsyncRead + Unpin + Send>),
                stderr: Some(Box::new(tokio::fs::File::from_std(stderr_file))
                    as Box<dyn AsyncRead + Unpin + Send>),
                handle: Box::new(WindowsSandboxedChild {
                    process: Arc::new(RawHandleGuard(pi.hProcess)),
                    job: Mutex::new(job),
                }),
            })
        }
    }
}

#[cfg(target_os = "windows")]
pub use imp::WindowsSandboxExecutor;

#[cfg(test)]
mod tests {
    #[cfg(target_os = "windows")]
    use super::*;
    #[cfg(target_os = "windows")]
    use mio_tools::{ProcessManager, ProcessStatus, SandboxExecSpec, SandboxExecutor};
    #[cfg(target_os = "windows")]
    use std::collections::BTreeMap;
    #[cfg(target_os = "windows")]
    use std::sync::Arc;

    #[cfg(target_os = "windows")]
    #[tokio::test]
    async fn windows_low_il_fallback_fails_closed_when_network_denied() {
        let base = std::env::temp_dir().join(format!("mio_win_lowil_{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&base).unwrap();
        let exec = WindowsSandboxExecutor::new_low_il_only_for_test();
        let spec = SandboxExecSpec {
            command: "echo hi".into(),
            sandbox_root: base.clone(),
            cwd: base.clone(),
            allow_network: false,
            extra_env: BTreeMap::new(),
            workenv_id: None,
        };
        let err = exec.spawn_sandboxed(&spec).await.err().expect("Low-IL must reject allow_network=false");
        assert!(err.to_string().contains("Fail-Closed"), "unexpected err: {err}");
        let _ = std::fs::remove_dir_all(&base);
    }

    #[cfg(target_os = "windows")]
    #[tokio::test]
    async fn windows_appcontainer_sandbox_blocks_both_outside_write_and_outside_read() {
        let base = std::env::temp_dir().join(format!("mio_win_sbx_{}", uuid::Uuid::new_v4()));
        let sandbox_root = base.join("sandbox");
        let outside_dir = base.join("outside_secret");
        std::fs::create_dir_all(&sandbox_root).unwrap();
        std::fs::create_dir_all(&outside_dir).unwrap();
        let secret_file = outside_dir.join("ssh_key.txt");
        std::fs::write(&secret_file, "TOP-SECRET-KEY-999").unwrap();

        let executor: Arc<dyn SandboxExecutor> = Arc::new(WindowsSandboxExecutor::new());
        let backend = executor.backend_name().to_string();
        assert_eq!(backend, "windows-appcontainer");
        assert!(executor.is_ready());
        let pm = ProcessManager::with_sandbox_executor(Some(executor));

        // 1. 沙箱内允许相对路径读写（含 PowerShell 自身 cmdlet + .NET API），环境变量标明 windows_appcontainer，且敏感密钥已剥离
        std::env::set_var("OPENAI_API_KEY", "sk-should-not-leak-in-sandbox");
        let ok_spec = SandboxExecSpec {
            sandbox_root: sandbox_root.clone(),
            cwd: sandbox_root.clone(),
            command: "Set-Content -Path 'inside.txt' -Value 'hello-appcontainer'; $txt = Get-Content -Path 'inside.txt' -Raw; Write-Output \"SANDBOX=$env:MIO_SANDBOX READ=$($txt.Trim()) KEY=$env:OPENAI_API_KEY\"".to_string(),
            workenv_id: None,
            allow_network: false,
            extra_env: BTreeMap::new(),
        };
        let (_id, status, out) = pm
            .spawn_sandboxed_exec("s1", &ok_spec, 20, false)
            .await
            .expect("sandboxed command inside root must succeed");
        assert_eq!(status, ProcessStatus::Exited(0), "stdout/stderr: {out}");
        assert!(out.contains("SANDBOX=windows_appcontainer"), "out={out}");
        assert!(out.contains("READ=hello-appcontainer"), "out={out}");
        assert!(
            !out.contains("sk-should-not-leak-in-sandbox"),
            "sensitive env leaked: {out}"
        );

        // 2. 沙箱外禁止写入：内核必须硬拒绝！
        let escape_target = outside_dir.join("pwned.txt");
        let write_spec = SandboxExecSpec {
            sandbox_root: sandbox_root.clone(),
            cwd: sandbox_root.clone(),
            command: format!(
                "try {{ [System.IO.File]::WriteAllText('{}', 'escaped'); exit 0 }} catch {{ Write-Output $_.Exception.Message; exit 42 }}",
                escape_target.display().to_string().replace('\'', "''")
            ),
            workenv_id: None,
            allow_network: false,
            extra_env: BTreeMap::new(),
        };
        let (_id2, status2, out2) = pm
            .spawn_sandboxed_exec("s1", &write_spec, 20, false)
            .await
            .expect("spawn write escape probe");
        assert_eq!(
            status2,
            ProcessStatus::Exited(42),
            "AppContainer must block write outside sandbox_root; out={out2}"
        );
        assert!(!escape_target.exists());

        // 3. 沙箱外禁止读取（相对 Low-IL 的核心跃升）：内核必须连偷读也直接拒绝！
        let read_spec = SandboxExecSpec {
            sandbox_root: sandbox_root.clone(),
            cwd: sandbox_root.clone(),
            command: format!(
                "try {{ $s = [System.IO.File]::ReadAllText('{}'); Write-Output \"LEAK=$s\"; exit 0 }} catch {{ Write-Output $_.Exception.Message; exit 43 }}",
                secret_file.display().to_string().replace('\'', "''")
            ),
            workenv_id: None,
            allow_network: false,
            extra_env: BTreeMap::new(),
        };
        let (_id3, status3, out3) = pm
            .spawn_sandboxed_exec("s1", &read_spec, 20, false)
            .await
            .expect("spawn read escape probe");
        assert_eq!(
            status3,
            ProcessStatus::Exited(43),
            "AppContainer must block reading secrets outside sandbox_root; out={out3}"
        );
        assert!(!out3.contains("TOP-SECRET-KEY-999"), "secret leaked: {out3}");

        if let Ok(canon) = std::fs::canonicalize(&sandbox_root) {
            crate::appcontainer::imp::delete_appcontainer_profile_for_root(&canon);
        }
        let _ = std::fs::remove_dir_all(&base);
    }
}
