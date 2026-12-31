//! Windows 作业对象守卫（`JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE | JOB_OBJECT_LIMIT_BREAKAWAY_OK`）：
//! 绑定托管子进程（如无头 Chrome）后，即便宿主进程被 `TerminateProcess` 强杀或异常崩溃，
//! Windows 内核也会立即关闭作业句柄并整树回收子进程，从根源消灭孤儿僵尸 Chrome 长期锁死 `browser_profile/lockfile`。

#[cfg(target_os = "windows")]
mod imp {
    use std::ffi::c_void;
    use windows::Win32::Foundation::{CloseHandle, HANDLE};
    use windows::Win32::System::JobObjects::{
        AssignProcessToJobObject, CreateJobObjectW, JobObjectExtendedLimitInformation,
        SetInformationJobObject, JOBOBJECT_EXTENDED_LIMIT_INFORMATION,
        JOB_OBJECT_LIMIT, JOB_OBJECT_LIMIT_BREAKAWAY_OK, JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE,
    };
    use windows::Win32::System::Threading::{
        OpenProcess, PROCESS_SET_QUOTA, PROCESS_TERMINATE,
    };

    pub struct ChildJobGuard {
        handle: HANDLE,
    }

    // Win32 HANDLE 本身线程安全，仅在 Drop 时 CloseHandle
    unsafe impl Send for ChildJobGuard {}
    unsafe impl Sync for ChildJobGuard {}

    impl ChildJobGuard {
        /// 创建作业对象并将指定子进程绑定入内；设置 `BREAKAWAY_OK` 兼容 Chromium 嵌套沙箱。
        pub fn attach_pid(pid: u32) -> Option<Self> {
            Self::attach_pid_with_flags(
                pid,
                JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE | JOB_OBJECT_LIMIT_BREAKAWAY_OK,
            )
        }

        /// 严格作业对象绑定（不含 `BREAKAWAY_OK`），供沙箱执行器防止子进程逃逸出作业树。
        pub fn attach_pid_strict(pid: u32) -> Option<Self> {
            Self::attach_pid_with_flags(pid, JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE)
        }

        /// 使用已持有的进程句柄进行严格作业对象绑定（不含 `BREAKAWAY_OK`），零 PID 竞态，失败时返回明确错误。
        pub fn attach_handle_strict(process_handle: HANDLE) -> Result<Self, String> {
            if process_handle.is_invalid() || process_handle.0.is_null() {
                return Err("无效的进程句柄，无法绑定作业对象".to_string());
            }
            unsafe {
                let job = CreateJobObjectW(None, None)
                    .map_err(|e| format!("CreateJobObjectW 失败：{e}"))?;
                let mut info = JOBOBJECT_EXTENDED_LIMIT_INFORMATION::default();
                info.BasicLimitInformation.LimitFlags = JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE;
                if let Err(e) = SetInformationJobObject(
                    job,
                    JobObjectExtendedLimitInformation,
                    (&info as *const JOBOBJECT_EXTENDED_LIMIT_INFORMATION).cast::<c_void>(),
                    std::mem::size_of::<JOBOBJECT_EXTENDED_LIMIT_INFORMATION>() as u32,
                ) {
                    let _ = CloseHandle(job);
                    return Err(format!("SetInformationJobObject 失败：{e}"));
                }
                if let Err(e) = AssignProcessToJobObject(job, process_handle) {
                    let _ = CloseHandle(job);
                    return Err(format!("AssignProcessToJobObject 失败：{e}"));
                }
                Ok(Self { handle: job })
            }
        }

        fn attach_pid_with_flags(pid: u32, flags: JOB_OBJECT_LIMIT) -> Option<Self> {
            unsafe {
                let job = CreateJobObjectW(None, None).ok()?;
                let mut info = JOBOBJECT_EXTENDED_LIMIT_INFORMATION::default();
                info.BasicLimitInformation.LimitFlags = flags;
                let set_ok = SetInformationJobObject(
                    job,
                    JobObjectExtendedLimitInformation,
                    (&info as *const JOBOBJECT_EXTENDED_LIMIT_INFORMATION).cast::<c_void>(),
                    std::mem::size_of::<JOBOBJECT_EXTENDED_LIMIT_INFORMATION>() as u32,
                )
                .is_ok();
                if !set_ok {
                    let _ = CloseHandle(job);
                    return None;
                }
                let Ok(proc_handle) = OpenProcess(PROCESS_SET_QUOTA | PROCESS_TERMINATE, false, pid)
                else {
                    let _ = CloseHandle(job);
                    return None;
                };
                let assigned = AssignProcessToJobObject(job, proc_handle).is_ok();
                let _ = CloseHandle(proc_handle);
                if !assigned {
                    let _ = CloseHandle(job);
                    return None;
                }
                Some(Self { handle: job })
            }
        }
    }

    impl Drop for ChildJobGuard {
        fn drop(&mut self) {
            unsafe {
                let _ = CloseHandle(self.handle);
            }
        }
    }
}

#[cfg(not(target_os = "windows"))]
mod imp {
    pub struct ChildJobGuard;

    impl ChildJobGuard {
        pub fn attach_pid(_pid: u32) -> Option<Self> {
            None
        }

        pub fn attach_pid_strict(_pid: u32) -> Option<Self> {
            None
        }
    }
}

pub use imp::ChildJobGuard;

#[cfg(all(test, target_os = "windows"))]
mod tests {
    use super::*;
    use std::process::{Command, Stdio};

    #[test]
    fn dropping_job_guard_terminates_bound_child_process() {
        let mut child = Command::new("cmd.exe")
            .args(["/C", "ping -n 30 127.0.0.1 >nul"])
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .spawn()
            .expect("spawn cmd");
        let guard = ChildJobGuard::attach_pid(child.id()).expect("attach job");
        drop(guard);
        std::thread::sleep(std::time::Duration::from_millis(250));
        let exited = child.try_wait().expect("try_wait").is_some();
        if !exited {
            let _ = child.kill();
            let _ = child.wait();
        }
        assert!(exited, "ChildJobGuard drop must terminate bound child");
    }

    #[test]
    fn attach_handle_strict_binds_valid_handle_and_rejects_null_handle() {
        use std::os::windows::io::AsRawHandle;
        use windows::Win32::Foundation::HANDLE;

        assert!(
            ChildJobGuard::attach_handle_strict(HANDLE::default()).is_err(),
            "null handle must fail closed"
        );

        let mut child = Command::new("cmd.exe")
            .args(["/C", "ping -n 30 127.0.0.1 >nul"])
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .spawn()
            .expect("spawn cmd");
        let handle = HANDLE(child.as_raw_handle());
        let guard = ChildJobGuard::attach_handle_strict(handle).expect("attach handle strict");
        drop(guard);
        std::thread::sleep(std::time::Duration::from_millis(250));
        let exited = child.try_wait().expect("try_wait").is_some();
        if !exited {
            let _ = child.kill();
            let _ = child.wait();
        }
        assert!(exited, "strict handle-bound ChildJobGuard drop must terminate child");
    }
}
