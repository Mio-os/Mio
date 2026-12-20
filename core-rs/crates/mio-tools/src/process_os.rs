//! 受管进程内部状态、RAII 强杀守卫、OS Shell 构造与环境摘要辅助（与 `process.rs` 协作）。

use crate::process::{
    ProcessStatus, MAX_RUNNING_PROCESSES_GLOBAL, MAX_RUNNING_PROCESSES_PER_SESSION,
};
use crate::sandbox::{SandboxError, SandboxSpawned};
use std::collections::HashMap;
use std::future::Future;
use std::sync::atomic::AtomicBool;
use std::sync::{Arc, Mutex};
use tokio::io::{AsyncRead, AsyncReadExt};
use tokio::process::Command;
use tokio::sync::Notify;
use tokio::task::JoinHandle;
use tokio_util::sync::CancellationToken;

pub(crate) const MAX_LOG_BYTES: usize = 4 * 1024 * 1024;
pub(crate) const MAX_FINISHED_PROCESSES_PER_SESSION: usize = 30;

/// 流式 UTF-8 解码器：跨管道/网络分块缓存尾部 1..=3 字节未完整多字节序列，杜绝中文/Emoji 跨块被误替换为 U+FFFD。
#[derive(Default)]
pub(crate) struct Utf8StreamDecoder {
    pending: Vec<u8>,
}

impl Utf8StreamDecoder {
    pub(crate) fn push(&mut self, bytes: &[u8]) -> String {
        if bytes.is_empty() {
            return String::new();
        }
        let combined: Vec<u8>;
        let slice: &[u8] = if self.pending.is_empty() {
            bytes
        } else {
            combined = [&self.pending[..], bytes].concat();
            self.pending.clear();
            &combined
        };
        let mut out = String::new();
        let mut rest = slice;
        while !rest.is_empty() {
            match std::str::from_utf8(rest) {
                Ok(valid) => {
                    out.push_str(valid);
                    break;
                }
                Err(err) => {
                    let valid_up_to = err.valid_up_to();
                    if valid_up_to > 0 {
                        if let Ok(valid) = std::str::from_utf8(&rest[..valid_up_to]) {
                            out.push_str(valid);
                        }
                    }
                    match err.error_len() {
                        Some(invalid_len) => {
                            out.push('\u{FFFD}');
                            rest = &rest[valid_up_to + invalid_len..];
                        }
                        None => {
                            self.pending.extend_from_slice(&rest[valid_up_to..]);
                            break;
                        }
                    }
                }
            }
        }
        out
    }

    pub(crate) fn finish(&mut self) -> String {
        if self.pending.is_empty() {
            return String::new();
        }
        let s = String::from_utf8_lossy(&self.pending).into_owned();
        self.pending.clear();
        s
    }
}

/// 进程输出环形缓冲区：用单调递增 `base_offset` 记录累计被淘汰字节数，确保超过 4 MiB 后增量轮询偏移永不卡死。
#[derive(Default)]
pub(crate) struct OutputBuffer {
    pub(crate) text: String,
    pub(crate) base_offset: usize,
}

#[derive(Default)]
pub(crate) struct ProcessMapState {
    pub(crate) processes: HashMap<String, Arc<ManagedProcess>>,
    pub(crate) reserved_global: usize,
    pub(crate) reserved_by_session: HashMap<String, usize>,
}

impl ProcessMapState {
    pub(crate) fn check_capacity(&self, session_id: &str) -> Result<(), String> {
        let mut global_running = self.reserved_global;
        let mut session_running = self
            .reserved_by_session
            .get(session_id)
            .copied()
            .unwrap_or(0);
        for proc in self.processes.values() {
            if *proc.status.lock().unwrap() == ProcessStatus::Running {
                global_running += 1;
                if proc.session_id == session_id {
                    session_running += 1;
                }
            }
        }
        if session_running >= MAX_RUNNING_PROCESSES_PER_SESSION {
            return Err(format!(
                "当前会话运行中的后台进程已达上限（{session_running}/{MAX_RUNNING_PROCESSES_PER_SESSION}），请先用 workenv_process 停止旧进程。"
            ));
        }
        if global_running >= MAX_RUNNING_PROCESSES_GLOBAL {
            return Err(format!(
                "节点运行中的后台进程已达全局上限（{global_running}/{MAX_RUNNING_PROCESSES_GLOBAL}），请先停止不需要的进程。"
            ));
        }
        Ok(())
    }

    fn release_reservation(&mut self, session_id: &str) {
        self.reserved_global = self.reserved_global.saturating_sub(1);
        if let Some(cnt) = self.reserved_by_session.get_mut(session_id) {
            *cnt = cnt.saturating_sub(1);
            if *cnt == 0 {
                self.reserved_by_session.remove(session_id);
            }
        }
    }
}

/// 原子容量槽位 RAII 守卫：在 spawn 前持锁预占槽位，若启动失败、取消或 Future 被 Drop 自动归还，彻底消除容量检查 TOCTOU。
pub(crate) struct CapacitySlotGuard {
    state: Arc<Mutex<ProcessMapState>>,
    session_id: String,
    armed: bool,
}

impl CapacitySlotGuard {
    pub(crate) fn reserve(
        state: &Arc<Mutex<ProcessMapState>>,
        session_id: &str,
    ) -> Result<Self, String> {
        let mut guard = state.lock().expect("process map lock poisoned");
        guard.check_capacity(session_id)?;
        guard.reserved_global += 1;
        *guard
            .reserved_by_session
            .entry(session_id.to_string())
            .or_insert(0) += 1;
        Ok(Self {
            state: Arc::clone(state),
            session_id: session_id.to_string(),
            armed: true,
        })
    }

    pub(crate) fn commit_under_lock(mut self, state: &mut ProcessMapState) {
        if self.armed {
            state.release_reservation(&self.session_id);
            self.armed = false;
        }
    }
}

impl Drop for CapacitySlotGuard {
    fn drop(&mut self) {
        if self.armed {
            if let Ok(mut guard) = self.state.lock() {
                guard.release_reservation(&self.session_id);
            }
            self.armed = false;
        }
    }
}

pub(crate) struct ManagedProcess {
    pub(crate) id: String,
    pub(crate) session_id: String,
    pub(crate) command: String,
    pub(crate) started_at: i64,
    pub(crate) finished_at: Mutex<Option<i64>>,
    pub(crate) status: Mutex<ProcessStatus>,
    /// 是否已正式进入后台托管态（严格在 `status` 锁内读写，保证与退出回调线性化，杜绝重复/漏发回执）。
    pub(crate) backgrounded: AtomicBool,
    /// `daemon = true` 静默守护进程标记：仅回填工具卡与后台作业中心，不主动唤醒空闲会话。
    pub(crate) silent: bool,
    pub(crate) output: Mutex<OutputBuffer>,
    pub(crate) stdin_tx: Mutex<Option<tokio::sync::mpsc::Sender<Vec<u8>>>>,
    pub(crate) kill_tx: Mutex<Option<tokio::sync::oneshot::Sender<()>>>,
    pub(crate) done_notify: Arc<Notify>,
}

impl ManagedProcess {
    pub(crate) fn append_output(&self, chunk: &str) {
        let mut guard = self.output.lock().expect("proc output lock poisoned");
        guard.text.push_str(chunk);
        if guard.text.len() > MAX_LOG_BYTES {
            let cut = guard.text.len() - MAX_LOG_BYTES;
            let mut safe_cut = cut;
            while safe_cut < guard.text.len() && !guard.text.is_char_boundary(safe_cut) {
                safe_cut += 1;
            }
            guard.text.drain(..safe_cut);
            guard.base_offset = guard.base_offset.saturating_add(safe_cut);
        }
    }

    pub(crate) fn output_end_offset(&self) -> usize {
        let guard = self.output.lock().expect("proc output lock poisoned");
        guard.base_offset.saturating_add(guard.text.len())
    }

    pub(crate) fn full_output_clone(&self) -> String {
        self.output
            .lock()
            .expect("proc output lock poisoned")
            .text
            .clone()
    }

    pub(crate) fn snapshot_tail(&self, max_chars: usize) -> String {
        let guard = self.output.lock().expect("proc output lock poisoned");
        let total = guard.text.chars().count();
        if total <= max_chars {
            guard.text.clone()
        } else {
            guard.text.chars().skip(total - max_chars).collect()
        }
    }

    pub(crate) fn read_slice(&self, offset: usize, limit: usize) -> (String, usize) {
        let guard = self.output.lock().expect("proc output lock poisoned");
        let base = guard.base_offset;
        let len = guard.text.len();
        let rel_start = offset.saturating_sub(base).min(len);
        let mut rel_end = rel_start.saturating_add(limit).min(len);
        while rel_end < len && !guard.text.is_char_boundary(rel_end) {
            rel_end += 1;
        }
        let mut safe_start = rel_start;
        while safe_start < rel_end && !guard.text.is_char_boundary(safe_start) {
            safe_start += 1;
        }
        (
            guard.text[safe_start..rel_end].to_string(),
            base.saturating_add(rel_end),
        )
    }
}

pub(crate) fn spawn_pipe_reader<R>(
    mut reader: R,
    managed: Arc<ManagedProcess>,
) -> JoinHandle<()>
where
    R: AsyncRead + Unpin + Send + 'static,
{
    tokio::spawn(async move {
        let mut buf = [0u8; 4096];
        let mut decoder = Utf8StreamDecoder::default();
        while let Ok(n) = reader.read(&mut buf).await {
            if n == 0 {
                break;
            }
            let text = decoder.push(&buf[..n]);
            if !text.is_empty() {
                managed.append_output(&text);
            }
        }
        let tail = decoder.finish();
        if !tail.is_empty() {
            managed.append_output(&tail);
        }
    })
}

pub(crate) fn trigger_managed_kill(proc: &ManagedProcess) -> bool {
    if !matches!(*proc.status.lock().unwrap(), ProcessStatus::Running) {
        return false;
    }
    if let Some(tx) = proc.kill_tx.lock().unwrap().take() {
        let _ = tx.send(());
        true
    } else {
        false
    }
}

/// 前台等待作用域守卫：
/// - 仅在命令自然退出或达到 `wait_seconds` 健康晋升后台时显式 `.disarm()`；
/// - 若前台等待 Future 被取消或被外部（如外层超时）强行 drop，`Drop` 自动触发整树强杀，杜绝孤儿进程泄漏。
pub(crate) struct ForegroundKillGuard {
    managed: Option<Arc<ManagedProcess>>,
}

impl ForegroundKillGuard {
    pub(crate) fn new(managed: Arc<ManagedProcess>) -> Self {
        Self {
            managed: Some(managed),
        }
    }

    pub(crate) fn disarm(&mut self) {
        self.managed = None;
    }

    pub(crate) fn trigger_kill_now(&mut self) {
        if let Some(m) = self.managed.take() {
            trigger_managed_kill(&m);
        }
    }
}

impl Drop for ForegroundKillGuard {
    fn drop(&mut self) {
        self.trigger_kill_now();
    }
}

pub(crate) async fn spawn_via_executor<F>(
    fut: F,
    cancel: Option<&CancellationToken>,
) -> Result<SandboxSpawned, String>
where
    F: Future<Output = Result<SandboxSpawned, SandboxError>>,
{
    if cancel.is_some_and(CancellationToken::is_cancelled) {
        return Err("命令执行已取消。".to_string());
    }
    let spawned = match cancel {
        Some(tok) => {
            tokio::select! {
                biased;
                _ = tok.cancelled() => return Err("命令执行已取消。".to_string()),
                res = fut => res.map_err(|e| e.to_string())?,
            }
        }
        None => fut.await.map_err(|e| e.to_string())?,
    };
    if cancel.is_some_and(CancellationToken::is_cancelled) {
        let _ = spawned.handle.kill().await;
        return Err("命令执行已取消。".to_string());
    }
    Ok(spawned)
}

pub(crate) fn prune_finished_processes(
    map: &mut HashMap<String, Arc<ManagedProcess>>,
    session_id: &str,
) {
    let mut finished: Vec<(String, i64)> = map
        .iter()
        .filter(|(_, p)| {
            p.session_id == session_id
                && !matches!(*p.status.lock().unwrap(), ProcessStatus::Running)
        })
        .map(|(id, p)| (id.clone(), p.started_at))
        .collect();
    if finished.len() <= MAX_FINISHED_PROCESSES_PER_SESSION {
        return;
    }
    finished.sort_by_key(|(_, ts)| *ts);
    let drop_n = finished.len() - MAX_FINISHED_PROCESSES_PER_SESSION;
    for (id, _) in finished.into_iter().take(drop_n) {
        map.remove(&id);
    }
}

#[cfg(target_os = "windows")]
pub(crate) struct ResolvedWindowsShell {
    pub(crate) exe_path: String,
    pub(crate) is_pwsh: bool,
}

/// 解析可信绝对路径的 PowerShell 可执行文件，避免 `Command::new("powershell.exe")` 从当前工作目录被恶意二进制劫持。
#[cfg(target_os = "windows")]
pub(crate) fn detect_windows_shell() -> &'static ResolvedWindowsShell {
    use std::sync::OnceLock;
    static SHELL: OnceLock<ResolvedWindowsShell> = OnceLock::new();
    SHELL.get_or_init(|| {
        if let Some(pf) = std::env::var_os("ProgramFiles") {
            let candidate = std::path::PathBuf::from(pf)
                .join("PowerShell")
                .join("7")
                .join("pwsh.exe");
            if candidate.is_file() {
                return ResolvedWindowsShell {
                    exe_path: candidate.to_string_lossy().into_owned(),
                    is_pwsh: true,
                };
            }
        }
        if let Ok(path_var) = std::env::var("PATH") {
            for dir in std::env::split_paths(&path_var) {
                if !dir.is_absolute() {
                    continue;
                }
                let candidate = dir.join("pwsh.exe");
                if candidate.is_file() {
                    return ResolvedWindowsShell {
                        exe_path: candidate.to_string_lossy().into_owned(),
                        is_pwsh: true,
                    };
                }
            }
        }
        if let Some(sys_root) = std::env::var_os("SystemRoot") {
            let win_ps = std::path::PathBuf::from(sys_root)
                .join("System32")
                .join("WindowsPowerShell")
                .join("v1.0")
                .join("powershell.exe");
            if win_ps.is_file() {
                return ResolvedWindowsShell {
                    exe_path: win_ps.to_string_lossy().into_owned(),
                    is_pwsh: false,
                };
            }
        }
        ResolvedWindowsShell {
            exe_path: "powershell.exe".to_string(),
            is_pwsh: false,
        }
    })
}

pub(crate) fn build_os_shell(command: &str) -> Command {
    #[cfg(target_os = "windows")]
    {
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        let shell = &detect_windows_shell().exe_path;
        // 统一强制 UTF-8 控制台编码，杜绝简体中文 Windows 下回显 GBK 乱码。
        let wrapped = format!(
            "$ProgressPreference='SilentlyContinue'; [Console]::InputEncoding=[System.Text.Encoding]::UTF8; [Console]::OutputEncoding=[System.Text.Encoding]::UTF8; $OutputEncoding=[System.Text.Encoding]::UTF8; {command}"
        );
        let mut cmd = Command::new(shell);
        cmd.args(["-NoProfile", "-NonInteractive", "-Command", &wrapped]);
        cmd.creation_flags(CREATE_NO_WINDOW);
        cmd
    }
    #[cfg(not(target_os = "windows"))]
    {
        let mut cmd = Command::new("sh");
        cmd.args(["-c", command]);
        #[cfg(unix)]
        {
            // 独立进程组（PGID = 子进程 PID），便于取消/强杀时整树回收子孙进程。
            cmd.process_group(0);
        }
        cmd
    }
}

/// 按当前宿主 OS 与实际检测到的 Shell 生成简洁、零冗余的工具环境说明（优先听平台插头自报）。
pub fn shell_runtime_summary() -> String {
    #[cfg(target_os = "windows")]
    {
        if detect_windows_shell().is_pwsh {
            "在工作区执行终端命令（当前环境：Windows PowerShell 7 / pwsh；读写/搜索文件优先用 workenv_read_file/grep/glob/edit_file/apply_patch；支持前台限时等待与超时自动转后台并返回 process_id）。".to_string()
        } else {
            "在工作区执行终端命令（当前环境：Windows PowerShell 5.1，不支持 &&/|| 串联，多条命令请用 ; 分隔并结合 $?/$LASTEXITCODE；读写/搜索文件优先用 workenv_read_file/grep/glob/edit_file/apply_patch；支持前台限时等待与超时自动转后台并返回 process_id）。".to_string()
        }
    }
    #[cfg(not(target_os = "windows"))]
    {
        "在工作区执行终端命令（当前环境：POSIX sh；读写/搜索文件优先用 workenv_read_file/grep/glob/edit_file/apply_patch；支持前台限时等待与超时自动转后台并返回 process_id）。".to_string()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn utf8_stream_decoder_preserves_multibyte_chars_across_arbitrary_splits() {
        let sample = "你好世界，这是跨管道分块的UTF-8测试🚀🔥End";
        let raw = sample.as_bytes();
        // 逐字节切分（最极端分块），绝不允许产生 U+FFFD 乱码
        let mut dec = Utf8StreamDecoder::default();
        let mut rebuilt = String::new();
        for b in raw {
            rebuilt.push_str(&dec.push(&[*b]));
        }
        rebuilt.push_str(&dec.finish());
        assert_eq!(rebuilt, sample);
        assert!(!rebuilt.contains('\u{FFFD}'));

        // 反例：真实非法字节与 EOF 残缺字节应转 U+FFFD 且不卡死后续合法字符
        let mut bad = Utf8StreamDecoder::default();
        let p1 = bad.push(&[0xFF, b'A', 0xE4]);
        let p2 = bad.finish();
        assert_eq!(p1, "\u{FFFD}A");
        assert_eq!(p2, "\u{FFFD}");
    }

    #[test]
    fn managed_process_ring_buffer_tracks_monotonic_base_offset_past_4mib() {
        let proc = ManagedProcess {
            id: "proc_ring".into(),
            session_id: "s1".into(),
            command: "echo".into(),
            started_at: 0,
            finished_at: Mutex::new(None),
            status: Mutex::new(ProcessStatus::Running),
            backgrounded: AtomicBool::new(false),
            silent: false,
            output: Mutex::new(OutputBuffer::default()),
            stdin_tx: Mutex::new(None),
            kill_tx: Mutex::new(None),
            done_notify: Arc::new(Notify::new()),
        };

        // 灌满整整 4 MiB
        let block = "a".repeat(64 * 1024);
        for _ in 0..64 {
            proc.append_output(&block);
        }
        assert_eq!(proc.output_end_offset(), MAX_LOG_BYTES);

        // 轮询指针刚好走到 4 MiB 边界，继续写入新日志（含多字节中文）
        let mut offset = MAX_LOG_BYTES;
        let tail_msg = "AFTER_4MIB:你好Mio_2026\n";
        proc.append_output(tail_msg);

        let (chunk, next) = proc.read_slice(offset, 8000);
        assert_eq!(chunk, tail_msg, "polling past 4 MiB must never stall at empty slice");
        assert_eq!(next, MAX_LOG_BYTES + tail_msg.len());
        offset = next;

        // 再次写入一批并继续单调增量读取
        let second_msg = "SECOND_BATCH_OK\n";
        proc.append_output(second_msg);
        let (chunk2, next2) = proc.read_slice(offset, 8000);
        assert_eq!(chunk2, second_msg);
        assert_eq!(next2, MAX_LOG_BYTES + tail_msg.len() + second_msg.len());

        // 过期旧偏移（offset=0）应平滑跳到当前保留窗口起点，不越界不 panic
        let (stale_chunk, stale_next) = proc.read_slice(0, 16);
        assert_eq!(stale_chunk.len(), 16);
        assert!(stale_next > 16);
    }
}
