import { getShellCapabilities } from "./capabilities";

export interface SidecarSessionInfo {
  baseUrl: string;
  token: string;
  port: number;
  nodeId: string;
  name: string;
  protocolVersion: number;
  stateFile: string;
  binaryPath: string;
  dataDir: string;
}

export interface SidecarStatus {
  running: boolean;
  available: boolean;
  binaryPath: string | null;
  info: SidecarSessionInfo | null;
  recentLogs: string[];
}

export const LOCAL_SIDECAR_NODE_ID = "local-rust-sidecar";

/** 查询 Tauri 本机托管的 `mio-server-rs` Sidecar 状态与二进制探测结果。 */
export async function getLocalSidecarStatus(): Promise<SidecarStatus> {
  if (!getShellCapabilities().sidecarSupported) {
    return {
      running: false,
      available: false,
      binaryPath: null,
      info: null,
      recentLogs: [],
    };
  }
  const { invoke } = await import("@tauri-apps/api/core");
  return invoke<SidecarStatus>("sidecar_status");
}

/** 拉起（或复用）本机 `mio-server-rs` Sidecar，完成 `MIO_READY` 握手后返回连接信息。 */
export async function startLocalSidecar(): Promise<SidecarSessionInfo> {
  if (!getShellCapabilities().sidecarSupported) {
    throw new Error("当前在浏览器预览模式中，仅 Tauri 桌面客户端支持启动本机 Rust 内核");
  }
  const { invoke } = await import("@tauri-apps/api/core");
  return invoke<SidecarSessionInfo>("sidecar_start");
}

/** 优雅停止本机 `mio-server-rs` Sidecar 进程。 */
export async function stopLocalSidecar(): Promise<void> {
  if (!getShellCapabilities().sidecarSupported) return;
  const { invoke } = await import("@tauri-apps/api/core");
  await invoke("sidecar_stop");
}
